package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ProjectManagerListener
import com.intellij.openapi.util.Key
import java.io.OutputStream
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal data class GoInheritedCompileContext(val invocation: GoInvocation, val cwd: Path?)

/** A fully resolved launch, constructed only for an explicit execution. */
internal data class GoNativeInvocationPlan(
    val kind: GoExecutionKind, val invocation: GoInvocation, val cwd: Path,
    val targets: List<String>, val flags: List<String> = emptyList(), val arguments: List<String> = emptyList(),
    val runAfterBuild: Boolean = false, val runtimeCwd: Path = cwd, val runtimeEnvironment: Map<String, String> = invocation.environment,
    val output: String = "", val testOptions: List<String> = emptyList(), val benchmarkMode: Boolean = false,
    val delveSelection: String = "", val outputKind: GoOutputKind = GoOutputKind.FILE, val replaceOutput: Boolean = false,
    val replacementConsent: String = "", val pickedPackage: GoPickedPackage? = null,
    val renewReplacementConsent: ((String) -> Unit)? = null,
    val testTuning: List<String> = emptyList(), val testShards: List<GoTestShard> = emptyList(),
    val coveragePolicy: GoCoveragePolicy = GoCoveragePolicy(),
    val testFiles: List<Path> = emptyList(), val coverageDirectories: List<Path> = emptyList(), val replayCorpus: Boolean = false,
) {
    fun command(argv: List<String>, directory: Path = cwd, env: Map<String, String> = invocation.environment) =
        GeneralCommandLine(argv).withWorkDirectory(directory.toString())
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE).withEnvironment(env)
    fun go(args: List<String>): GeneralCommandLine {
        val intent = if (kind == GoExecutionKind.TOOL) GoCommandIntent.TOOL else when (args.firstOrNull()) {
            "env" -> GoCommandIntent.ENV
            "test" -> GoCommandIntent.TEST
            "list" -> GoCommandIntent.PACKAGE_LIST
            "build" -> GoCommandIntent.BUILD
            else -> GoCommandIntent.TOOL
        }
        val resolved = invocation.command(intent, cwd, args)
        return command(resolved.argv, resolved.cwd, resolved.environment)
    }
    fun compile(artifact: Path?): GeneralCommandLine = go(buildList {
        add(if (kind == GoExecutionKind.TEST) "test" else "build")
        if (kind == GoExecutionKind.TEST) add("-json")
        addAll(flags); addAll(testOptions)
        if (artifact != null) { add("-o"); add(artifact.toString()) }
        addAll(targets)
        if (kind == GoExecutionKind.TEST && arguments.isNotEmpty()) { add("-args"); addAll(arguments) }
    })
}

/** One console/Stop/Rerun lifecycle with native child handlers. No process wrapper,
 * no shell, and no user-removable compile task. Only the worker creates processes.
 * Cancellation closes the phase gate and kills an active or concurrently installed child. */
internal class GoNativeExecution(private val project: Project, private val debug: GoDebugProcess? = null,
                                 private val coverage: Boolean = false, coverageBuild: Boolean = false,
                                 private val profiling: GoProfileCapture? = null,
                                 private val prepare: (() -> Unit) -> GoNativeInvocationPlan) : ProcessHandler() {
    private val app = ApplicationManager.getApplication()
    private val coverageInput = if (coverageBuild) GoProcessInput() else null
    private var lifecycle: com.intellij.util.messages.MessageBusConnection? = null
    private val pending = ArrayDeque<GoNativeInvocationPlan>()
    private val applicationCapture = when (profiling) {
        is GoApplicationProfile -> profiling
        is GoTraceCapture -> profiling.application
        else -> null
    }
    private var expectedProfiles = 0
    private val parts = mutableListOf<GoCoveragePart>()
    private var coverageExit: Int? = null
    @Volatile var coverageResult: GoCoverageResult? = null
        private set
    @Volatile var testDirectories: Map<String, Path> = emptyMap()
        private set
    private val gate = GoExecutionGate()
    private val active = AtomicReference<ProcessHandler?>()
    private val finished = AtomicBoolean()
    private val started = AtomicBoolean()
    private val userStopped = AtomicBoolean()
    @Volatile private var artifact: GoBuildArtifact? = null
    @Volatile private var inputAllowed = false
    @Volatile private var toolCommand = false
    @Volatile private var consoleRelativeRoot: Path? = null
    @Volatile var testPackages: Map<String, GoPickedPackage> = emptyMap()
        private set
    @Volatile var testCountExplicit = false
        private set
    @Volatile var testCwd: Path? = null
        private set
    @Volatile var testSourceDiscoveryMillis: Long = 0
        private set
    @Volatile var testSources: Map<String, Map<String, GoTestSource>> = emptyMap()
        private set
    private val completed = java.util.concurrent.ConcurrentHashMap.newKeySet<GoTestIdentity>()
    private val failures = java.util.concurrent.ConcurrentHashMap.newKeySet<GoTestIdentity>()
    private val passed = java.util.concurrent.ConcurrentHashMap.newKeySet<GoTestIdentity>()
    private val infrastructure = AtomicBoolean()
    private var testStream = 0
    private fun recordTest(identity: GoTestIdentity, action: String) {
        if (action == "infrastructure") infrastructure.set(true)
        else {
            completed.add(identity)
            if (action == "fail") failures.add(identity)
            if (action == "pass") passed.add(identity)
        }
    }
    fun selectedTests(selection: GoTestIdentity? = null): List<GoTestIdentity> {
        if (!isProcessTerminated || userStopped.get() || infrastructure.get()) return emptyList()
        if (selection != null) return listOf(selection).filter { it.pkg in testPackages && it in completed }
        if (failures.any { it.pkg !in testPackages }) return emptyList()
        return goFailedTestSelection(failures)
    }
    val consoleFilter = GoConsoleFilter(project) { consoleRelativeRoot }
    private fun worker(action: () -> Unit) { app.executeOnPooledThread { action() } }
    private fun allowed() = !gate.isStopped() && !project.isDisposed && TrustedProjects.isProjectTrusted(project)

    override fun startNotify() {
        if (!started.compareAndSet(false, true)) return
        // Bind before start listeners can publish this handler. The stop gate
        // stays closed even if trust returns before the worker resumes.
        if (debug != null) debug.startLifecycle() else watchExecutionLifecycle()
        super.startNotify()
        worker {
            attempt {
                if (!allowed()) { finish(1); return@attempt }
                if (debug?.direct != null) {
                    finish(debug.runDirect(::allowed))
                    return@attempt
                }
                // The CLI resolves its own actual environment on this run. Recheck
                // external IDE graph inputs independently without blocking execution.
                project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.checkExternalInputs()
                val plan = prepare { if (!allowed()) throw java.util.concurrent.CancellationException("Go execution canceled") }
                if (profiling != null) {
                    if (applicationCapture != null) {
                        require(plan.kind == GoExecutionKind.BUILD && plan.runAfterBuild) { "Select a runnable Go application" }
                    } else require(plan.kind == GoExecutionKind.TEST && goSinglePackageTarget(plan.targets) && plan.testShards.isEmpty()) {
                        "Select one Go test package or selected files"
                    }
                    if (plan.output.isNotBlank()) notifyTextAvailable(
                        "Go capture uses a private binary. Configured output is unchanged.\n", ProcessOutputTypes.SYSTEM)
                }
                if (debug != null) {
                    require(plan.runAfterBuild || plan.kind == GoExecutionKind.TEST && goSinglePackageTarget(plan.targets) &&
                        plan.testShards.isEmpty()) { "Select one runnable Go package for Debug" }
                    debug.resolve(plan.delveSelection, plan.invocation.environment, ::allowed)
                }
                // Keep one stable relative source base for the entire console.
                // Multi-package test and distinct runtime directories are ambiguous.
                consoleRelativeRoot = when {
                    plan.kind == GoExecutionKind.TEST -> plan.cwd.takeIf {
                        plan.targets == listOf(".") || (plan.pickedPackage?.directory == it.toString() && plan.targets.size == 1)
                    }
                    plan.kind == GoExecutionKind.BUILD -> plan.cwd.takeIf { !plan.runAfterBuild || it == plan.runtimeCwd }
                    else -> null
                }
                if (plan.kind == GoExecutionKind.TOOL) {
                    toolCommand = true
                    launch(plan.go(plan.targets), input = true) { exit ->
                        // A started command may have changed persistent Go inputs
                        // even if it exits nonzero or is stopped. Invalidation is
                        // independent of automatic refresh (GOENV may be unwatched).
                        if (goToolMayMutate(plan.targets) && !project.isDisposed)
                            project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.settingsChanged()
                        finish(exit)
                    }
                } else if (coverage) startCoverage(plan) else preflight(plan)
            }
        }
    }

    private fun watchExecutionLifecycle() {
        lifecycle = watchGoRecording(project) {
            if (!isProcessTerminated && !isProcessTerminating) destroyProcess()
        }
    }

    private fun startCoverage(plan: GoNativeInvocationPlan) {
        require(plan.runAfterBuild || plan.kind == GoExecutionKind.TEST) { "Select runnable Go Build or Go Test for Coverage" }
        if (plan.replayCorpus) notifyTextAvailable(
            "Go Coverage replays the selected seed corpus and saved inputs. Go cannot combine -fuzz and -coverprofile.\n",
            ProcessOutputTypes.SYSTEM)
        if (plan.output.isNotBlank()) notifyTextAvailable(
            "Coverage uses private output. The configured output is unchanged.\n", ProcessOutputTypes.SYSTEM)
        when {
            plan.testShards.isNotEmpty() -> for (shard in plan.testShards) {
                pending.addLast(plan.copy(cwd = goAbsoluteHostPath(shard.workingDirectory) ?: plan.cwd, pickedPackage = shard.pkg,
                    targets = listOf(shard.pkg.name), testOptions = plan.testOptions + "-run=${shard.pattern}",
                    testShards = emptyList()))
            }
            plan.coverageDirectories.isNotEmpty() -> plan.coverageDirectories.forEach { pending.addLast(plan.copy(cwd = it)) }
            else -> pending.addLast(plan)
        }
        expectedProfiles = pending.size
        preflight(pending.removeFirst())
    }

    /** Query the actual effective GOFLAGS (including GOENV). Never publish its
     * potentially sensitive value to console/logs. Normal Go policy remains intact. */
    private fun preflight(plan: GoNativeInvocationPlan) {
        val flags = StringBuilder()
        val diagnostic = StringBuilder()
        var overflow = false
        launch(plan.go(listOf("env", "-json", "GOFLAGS", "GOOS", "GOARCH", "GOHOSTOS", "GOHOSTARCH", "GOWORK", "GOVERSION")), capture = { text, type ->
            if (type == ProcessOutputTypes.STDOUT) synchronized(flags) {
                if (text.length > 65536 - flags.length) overflow = true else flags.append(text)
            } else if (type == ProcessOutputTypes.STDERR) appendPreflightDiagnostic(diagnostic, text)
        }) { exit ->
            if (!allowed()) { finish(1); return@launch }
            if (exit != 0) { fail(preflightFailure("Go environment preflight", plan.cwd, GoQueryOperation.ENV, diagnostic, exit), exit); return@launch }
            val effective = synchronized(flags) {
                require(!overflow) { "GOFLAGS exceeds validation limit" }
                com.google.gson.JsonParser.parseString(flags.toString()).asJsonObject
            }
            fun field(key: String) = effective.get(key)?.asString ?: throw IllegalArgumentException("Go environment preflight returned incomplete data")
            val effectiveFlags = goEffectiveFlagList(field("GOFLAGS")) + plan.flags
            validateGoCompileFlags(plan.kind, effectiveFlags)
            if (profiling is GoTraceCapture && applicationCapture != null) validateGoProfileFlags(effectiveFlags)
            else if (profiling != null && applicationCapture == null) validateGoProfileFlags(effectiveFlags + plan.arguments + plan.testOptions)
            validateGoTestTuning(plan.testTuning, effectiveFlags + plan.arguments)
            testCountExplicit = testCountExplicit || (effectiveFlags + plan.testOptions + plan.arguments).any { it.startsWith("-") && goFlagName(it) in setOf("count", "test.count") }
            if (debug != null) require(effectiveFlags.none { goFlagName(it) == "gcflags" }) {
                "Debug owns -gcflags. Remove conflicting compiler flags."
            }
            if (plan.runAfterBuild || debug != null) validateGoExecutableBuildMode(effectiveFlags)
            val platform = GoCompilePlatform(field("GOOS"), field("GOARCH"), field("GOHOSTOS"), field("GOHOSTARCH"))
            require(!plan.runAfterBuild && debug == null && !coverage && profiling == null || platform.launchCompatible) {
                "Go target ${platform.os}/${platform.arch} does not match the Go host ${platform.hostOs}/${platform.hostArch}; use build-only for cross-compilation"
            }
            val picked = plan.pickedPackage
            val options = if (coverage) GoCoverageOptions.resolve(plan.kind == GoExecutionKind.TEST,
                field("GOVERSION"), effectiveFlags, plan.arguments, plan.coveragePolicy) else null
            if (options == null && picked == null && plan.kind != GoExecutionKind.TEST) compile(plan, platform)
            else verifyPickedPackage(plan, platform, picked, field("GOWORK"), options)
        }
    }

    /** Explicit Run only. Ask the same Go toolchain/environment for the selected
     * package location. Do not infer identity from cached workspace observations. */
    private fun verifyPickedPackage(plan: GoNativeInvocationPlan, platform: GoCompilePlatform, picked: GoPickedPackage?, workspace: String, options: GoCoverageOptions?) {
        val json = StringBuilder()
        val diagnostic = StringBuilder()
        var overflow = false
        // Explicit execution only. For recursive/multi-package tests, ask Go for
        // the same target set, not the IDE's potentially differently configured graph.
        val inspect = options != null || plan.testFiles.isNotEmpty()
        val limit = if (inspect) 16 * 1024 * 1024 else if (plan.kind == GoExecutionKind.TEST) 2 * 1024 * 1024 else 65536
        val listFlags = if (inspect) goCoverageListFlags(plan.kind == GoExecutionKind.TEST, !options?.packages.isNullOrEmpty() || plan.coveragePolicy.scope != GoCoverageScope.TESTED)
            else listOf("-find", if (plan.kind == GoExecutionKind.TEST) "-json=ImportPath,Dir,TestGoFiles,XTestGoFiles" else "-json=ImportPath,Dir")
        launch(plan.go(listOf("list") + listFlags + plan.invocation.flags(GoCommandIntent.PACKAGE_LIST) + plan.targets), capture = { text, type ->
            if (type == ProcessOutputTypes.STDOUT) synchronized(json) {
                if (text.length > limit - json.length) overflow = true else if (!overflow) json.append(text)
            } else if (type == ProcessOutputTypes.STDERR) appendPreflightDiagnostic(diagnostic, text)
        }) { exit ->
            if (!allowed()) { finish(1); return@launch }
            val strict = inspect || profiling != null || debug != null || picked != null || plan.testShards.isNotEmpty()
            if (exit != 0 && strict) { fail(preflightFailure("Cannot verify the selected Go package(s)", plan.cwd, GoQueryOperation.PACKAGE_LIST, diagnostic, exit), exit); return@launch }
            val listed = synchronized(json) {
                if (overflow || exit != 0) emptyList() else runCatching {
                    val max = if (inspect) 16384 else 256
                    com.google.gson.JsonStreamParser(json.toString()).asSequence().take(max + 1).map { it.asJsonObject }.toList()
                        .takeIf { it.size <= max }.orEmpty()
                }.getOrDefault(emptyList())
            }
            val data = if (inspect) listed.filter { it.goDirectTarget() } else listed
            require(!inspect || data.isNotEmpty()) { "No Go packages matched or the package list exceeded the coverage limit" }
            val entries = data.mapNotNull { item -> runCatching {
                val identity = GoPickedPackage(item.get("ImportPath").asString, item.get("Dir").asString,
                    workspace.takeUnless { w -> w == "off" }.orEmpty())
                val files = listOf("TestGoFiles", "XTestGoFiles").flatMap { key ->
                    item.get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { v -> v.isJsonPrimitive }?.asString }.orEmpty()
                }
                identity to files
            }.getOrNull() }
            val unique = entries.groupBy { it.first.name }.mapNotNull { (name, values) ->
                values.singleOrNull()?.let { name to it }
            }.toMap()
            val identity = entries.singleOrNull()?.first
            if (profiling != null) require(data.size == 1 && identity != null) { "Select one resolved Go package" }
            require(picked == null || (data.size == entries.size && identity != null && picked.matches(identity.name, identity.directory, workspace))) {
                "The selected Go package directory or workspace changed; select it again in Run settings"
            }
            require(plan.testShards.isEmpty() || (data.size == entries.size && entries.size == plan.testShards.size && plan.testShards.all { shard -> unique[shard.pkg.name]?.first?.let {
                shard.pkg.matches(it.name, it.directory, workspace)
            } == true })) { "A selected test package directory or workspace changed; run the original configuration again" }
            val actual = if (plan.testFiles.isEmpty()) plan else plan.copy(targets = goTestFileTargets(data.single(), plan.testFiles))
            if (plan.kind == GoExecutionKind.TEST) {
                if (debug != null) {
                    require(identity != null && data.size == 1) { "Debug requires one resolved Go test package" }
                    compile(actual.copy(runtimeCwd = Path.of(identity.directory)), platform)
                    return@launch
                }
                val packages = unique.filterKeys { it != "command-line-arguments" }
                require(!coverage || packages.keys.none { it in testPackages }) { "Ambiguous Go package across coverage runs" }
                testPackages = testPackages + packages.mapValues { it.value.first }
                testDirectories = testDirectories + packages.mapValues { plan.cwd }
                if (testCwd == null) testCwd = plan.cwd
                // Navigation is optional and bounded across the entire run, not
                // per package. Rerun identities do not depend on gopls availability.
                val startedAt = System.nanoTime()
                val time = GoTestSourceBudget(startedAt)
                var budget = 64
                val sources = linkedMapOf<String, Map<String, GoTestSource>>()
                for ((name, item) in packages) {
                    if (!allowed()) { finish(1); return@launch }
                    val files = item.second.distinct().filter { name ->
                        plan.testFiles.isEmpty() || plan.testFiles.any { it.fileName.toString() == name }
                    }
                    if (files.isEmpty() || files.size > budget) continue
                    if (time.remainingMillis() == 0) break
                    budget -= files.size
                    sources[name] = runCatching { goCollectTestSources(project, item.first, files, time, ::allowed) }.getOrDefault(emptyMap())
                }
                testSourceDiscoveryMillis = (System.nanoTime() - startedAt) / 1_000_000L
                if (!allowed()) { finish(1); return@launch }
                testSources = testSources + sources
            }
            if (options != null) {
                val selected = plan.coveragePolicy.select(listed, plan.testFiles.isNotEmpty())
                val scoped = if (selected.isEmpty()) options else options.copy(packages = selected)
                val request = if (selected.isEmpty()) actual else actual.copy(flags = actual.flags + ("-coverpkg=" + selected.joinToString(",")))
                val inputs = GoCoverageInputs.capture(listed, plan.cwd, workspace, scoped.packages.isNotEmpty(), ::checkCoverage)
                if (plan.runAfterBuild && scoped.packages.isNotEmpty() && identity?.name !in scoped.packages) {
                    val main = requireNotNull(identity) { "Choose one Go application for Coverage" }
                    resolveCoveragePackages(request, platform, scoped, inputs, main.name)
                } else compileCoverage(request, platform, scoped, inputs)
            } else if (plan.testShards.isEmpty()) compile(actual, platform) else runTestShards(plan, 0, 0)
        }
    }

    private fun checkCoverage() {
        if (!allowed()) throw java.util.concurrent.CancellationException()
    }

    /** Go 1.27 can omit registration entirely when -coverpkg excludes main. Ask Go to
     * expand patterns, add main only for registration, then filter it out in textfmt. */
    private fun resolveCoveragePackages(plan: GoNativeInvocationPlan, platform: GoCompilePlatform,
                                        options: GoCoverageOptions, inputs: GoCoverageInputs, main: String) {
        val output = StringBuilder()
        val diagnostic = StringBuilder()
        var overflow = false
        val args = listOf("list", "-find", "-f={{.ImportPath}}") +
            plan.invocation.flags(GoCommandIntent.PACKAGE_LIST) + options.packages
        launch(plan.go(args), capture = { text, type ->
            if (type == ProcessOutputTypes.STDOUT) synchronized(output) {
                if (text.length > 1024 * 1024 - output.length) overflow = true else output.append(text)
            } else if (type == ProcessOutputTypes.STDERR) appendPreflightDiagnostic(diagnostic, text)
        }) { exit ->
            checkCoverage()
            if (exit != 0) {
                fail(preflightFailure("Cannot resolve -coverpkg", plan.cwd, GoQueryOperation.PACKAGE_LIST, diagnostic, exit), exit)
                return@launch
            }
            val selected = synchronized(output) {
                require(!overflow) { "Too many Go coverage packages" }
                output.lines().filter { it.isNotBlank() }.distinct()
            }
            val scope = options.buildScope(plan.flags, main, selected)
            compileCoverage(plan.copy(flags = scope.flags), platform, options, inputs, scope.filter)
        }
    }

    private fun compileCoverage(plan: GoNativeInvocationPlan, platform: GoCompilePlatform, options: GoCoverageOptions,
                                inputs: GoCoverageInputs, filter: List<String> = emptyList()) {
        checkCoverage()
        val owned = GoBuildArtifact.create(plan.cwd, "", platform.executableSuffix)
        artifact = owned
        val collection = GoCoverageCollection(owned.directory, options.mode)
        if (plan.kind == GoExecutionKind.TEST) {
            val child = plan.copy(flags = plan.flags + collection.testFlags)
            launch(child.compile(null), test = true, benchmarkMode = plan.benchmarkMode, input = true,
                filePackage = testPackages.keys.singleOrNull()?.takeIf { plan.testFiles.isNotEmpty() }) { exit ->
                if (exit != 0 && coverageExit == null) coverageExit = exit
                collectCoverage(inputs, collection, options.mode, exit == 0 && !infrastructure.get())
            }
            return
        }
        val child = plan.copy(flags = plan.flags + collection.buildFlags)
        launch(child.compile(owned.file)) { exit ->
            if (exit != 0) { finish(exit); return@launch }
            checkCoverage()
            val binary = owned.fresh()
            require(goRunnableArtifact(binary)) { "Go Coverage requires a runnable application" }
            val environment = mergeGoRunEnvironment(plan.runtimeEnvironment, collection.applicationEnvironment())
            val command = plan.command(listOf(binary.toString()) + plan.arguments, plan.runtimeCwd, environment)
            launch(command, input = true) { programExit ->
                coverageExit = programExit
                coverageInput?.abort()
                checkCoverage()
                launch(plan.go(collection.textFormat(filter))) { converted ->
                    collectCoverage(inputs, collection, options.mode, programExit == 0, converted == 0)
                }
            }
        }
    }

    private fun collectCoverage(inputs: GoCoverageInputs, collection: GoCoverageCollection, mode: GoCoverageMode,
                                complete: Boolean, converted: Boolean = true) {
        checkCoverage()
        val part = try {
            if (converted) inputs.collect(collection, mode, complete, ::checkCoverage) else null
        } catch (e: java.util.concurrent.CancellationException) { throw e }
        catch (_: Exception) { null }
        if (part != null) parts.add(part)
        else notifyTextAvailable("Go Coverage: missing or invalid profile for this target.\n", ProcessOutputTypes.STDERR)
        if (pending.isNotEmpty()) {
            artifact?.close()
            artifact = null
            checkCoverage()
            preflight(pending.removeFirst())
            return
        }
        val result = GoCoverageResult(parts.toList(), expectedProfiles)
        checkCoverage()
        if (!gate.reserve { coverageResult = result; true }) { finish(1); return }
        notifyTextAvailable(result.summary() + "\n", ProcessOutputTypes.SYSTEM)
        finish(coverageExit ?: 0)
    }

    /** Exact per-package patterns, one console and cancellation gate, one
     * Before Launch lifecycle. A failed test in one package must not skip the next. */
    private fun runTestShards(plan: GoNativeInvocationPlan, index: Int, result: Int) {
        if (!allowed()) { finish(1); return }
        if (index == plan.testShards.size) { finish(result); return }
        val shard = plan.testShards[index]
        val child = plan.copy(targets = listOf(shard.pkg.name), testOptions = plan.testOptions + "-run=${shard.pattern}", testShards = emptyList())
        launch(child.compile(null), test = true, input = true) { exit ->
            runTestShards(plan, index + 1, if (result != 0) result else exit)
        }
    }

    private fun appendPreflightDiagnostic(target: StringBuilder, text: String) = synchronized(target) {
        target.append(text.take((65536 - target.length).coerceAtLeast(0)))
        Unit
    }
    private fun preflightFailure(label: String, cwd: Path, operation: GoQueryOperation, stderr: StringBuilder, exit: Int): String {
        val facts = synchronized(stderr) {
            goExtractQueryDiagnostics(cwd, operation, stderr.toString(), exit, complete = stderr.length < 65536)
        }
        val collector = GoDiagnosticCollector()
        facts.forEach { collector.record(null, it) }
        return "$label (exit $exit): ${collector.report().summary}"
    }

    private fun profile(plan: GoNativeInvocationPlan, platform: GoCompilePlatform, capture: GoProfileCapture) {
        val owned = GoBuildArtifact.create(plan.cwd, "", platform.executableSuffix)
        artifact = owned
        val kind = capture as? GoProfileKind
        val file = when (capture) {
            is GoProfileKind -> capture.output(owned.directory)
            is GoApplicationProfile -> owned.directory.resolve("application.pprof")
            is GoTraceCapture -> owned.directory.resolve("execution.trace")
        }
        fun complete(source: String, exit: Int) {
            if (capture is GoTraceCapture) completeTrace(plan, file, source, exit)
            else completeProfile(file, kind, source, exit)
        }
        if (applicationCapture == null) {
            val option = kind?.option(owned.directory) ?: "-trace=$file"
            val request = plan.copy(testOptions = plan.testOptions + option)
            val pkg = testPackages.keys.singleOrNull()
            launch(request.compile(owned.file), test = true, benchmarkMode = plan.benchmarkMode, input = true,
                filePackage = pkg.takeIf { plan.testFiles.isNotEmpty() }) { exit -> complete(pkg ?: "Go Test", exit) }
        } else {
            val args = applicationCapture.arguments(plan.arguments, file)
            launch(plan.compile(owned.file)) { exit ->
                if (exit != 0 || !allowed()) { finish(if (exit == 0) 1 else exit); return@launch }
                val binary = owned.fresh()
                require(goRunnableArtifact(binary)) { "Select a runnable Go application" }
                launch(plan.command(listOf(binary.toString()) + args, plan.runtimeCwd, plan.runtimeEnvironment),
                    input = true) { code -> complete(plan.cwd.fileName?.toString() ?: "Go Build", code) }
            }
        }
    }

    private fun checkActive() { if (!allowed()) throw java.util.concurrent.CancellationException() }

    private fun completeTrace(plan: GoNativeInvocationPlan, file: Path, source: String, exit: Int) {
        val result = try {
            GoTrace.read(file, plan.invocation, plan.cwd, ::checkActive)
        } catch (e: java.util.concurrent.CancellationException) { throw e }
        catch (_: Exception) {
            fail("Go trace unavailable. Check that the program writes a regular trace file up to 16 MiB.", exit)
            return
        }
        if (!gate.reserve { allowed() }) { finish(1); return }
        val title = source + if (exit == 0) "" else " (exit $exit)"
        val saved = rememberGoTrace(project, title, result, ::checkActive)
        notifyTextAvailable("Go trace: " + result.summary + ". See Go Trace.\n", ProcessOutputTypes.SYSTEM)
        app.invokeLater { if (allowed()) showGoTrace(project, title, result, saved) }
        finish(exit)
    }

    private fun completeProfile(file: Path, kind: GoProfileKind?, source: String, exit: Int) {
        if (!allowed()) { finish(1); return }
        val result = try {
            GoPprof.read(file, ::checkActive).also { profile ->
                require(kind == null || profile.metrics.any { it.name == kind.metric })
            }
        } catch (e: java.util.concurrent.CancellationException) { throw e }
        catch (_: Exception) {
            fail("Go profiling: missing, invalid or oversized profile. Check the program output.", if (exit == 0) 1 else exit)
            return
        }
        val label = kind?.toString() ?: "Application"
        val title = "$label · $source" + if (exit == 0) "" else " (exit $exit)"
        if (!gate.reserve { allowed() }) { finish(1); return }
        val saved = rememberGoProfile(project, title, result, ::checkActive)
        notifyTextAvailable("Go profiling: $label, ${result.samples.size} sample records. See Go Profiles.\n", ProcessOutputTypes.SYSTEM)
        app.invokeLater { if (allowed()) showGoProfile(project, title, result, saved) }
        finish(exit)
    }

    private fun compile(plan: GoNativeInvocationPlan, platform: GoCompilePlatform) {
        if (!allowed()) { finish(1); return }
        if (profiling != null) { profile(plan, platform, profiling); return }
        if (debug != null) {
            val owned = GoBuildArtifact.create(plan.cwd, "", platform.executableSuffix)
            artifact = owned
            val test = plan.kind == GoExecutionKind.TEST
            val args = if (test) goDebugTestArgs(plan.testOptions, plan.arguments) else plan.arguments
            if (test && plan.testOptions.any { goFlagName(it) == "fuzz" })
                notifyTextAvailable("Debug replays the seed corpus and saved inputs only. Use Run for fuzzing.\n", ProcessOutputTypes.SYSTEM)
            launch(plan.go(goDebugCompile(test, plan.flags, owned.file, plan.targets, plan.testFiles))) { exit ->
                if (exit != 0 || !allowed()) { finish(if (exit == 0) 1 else exit); return@launch }
                val binary = owned.fresh()
                require(goRunnableArtifact(binary)) { "Debug requires a runnable Go executable" }
                finish(debug.runBinary(binary, plan.runtimeCwd, args, plan.runtimeEnvironment, ::allowed))
            }
            return
        }
        if (plan.runAfterBuild || plan.output.isNotBlank()) {
            val suffix = if (plan.kind == GoExecutionKind.TEST) ".test${platform.executableSuffix}" else platform.executableSuffix
            artifact = GoBuildArtifact.create(plan.cwd, plan.output, suffix, plan.outputKind, plan.replaceOutput, plan.replacementConsent) {
                if (!allowed()) throw java.util.concurrent.CancellationException("Go execution canceled")
            }
        }
        val owned = artifact
        launch(plan.compile(owned?.file), test = plan.kind == GoExecutionKind.TEST, benchmarkMode = plan.benchmarkMode, input = plan.kind == GoExecutionKind.TEST, filePackage = testPackages.keys.singleOrNull()?.takeIf { plan.testFiles.isNotEmpty() }) { exit ->
            if (exit != 0 || !allowed()) { finish(if (exit == 0) 1 else exit); return@launch }
            if (plan.runAfterBuild) {
                val binary = owned?.fresh()
                require(binary != null && goRunnableArtifact(binary)) { "Go did not build a runnable executable; select a main package or use build-only" }
            }
            // Reserve the publication phase separately from the child process. Stop
            // before reservation wins; once reserved, completed moves are retained.
            if (!gate.reserve { !project.isDisposed && TrustedProjects.isProjectTrusted(project) }) { finish(1); return@launch }
            if (owned?.output != null) notifyTextAvailable("Publishing Go output…\n", ProcessOutputTypes.SYSTEM)
            val published = owned?.publishAll {
                if (!allowed()) throw java.util.concurrent.CancellationException("Go execution canceled")
            }
            if (!allowed()) {
                if (owned?.output != null && !published.isNullOrEmpty()) notifyTextAvailable("Go execution stopped after output publication; published files were retained.\n", ProcessOutputTypes.STDERR)
                finish(1); return@launch
            }
            owned?.renewedConsent?.let { plan.renewReplacementConsent?.invoke(it) }
            if (plan.runAfterBuild) {
                val executable = requireNotNull(published).single()
                launch(plan.command(listOf(executable.toString()) + plan.arguments, plan.runtimeCwd, plan.runtimeEnvironment),
                    input = true, done = ::finish)
            } else finish(exit)
        }
    }

    private fun launch(command: GeneralCommandLine, test: Boolean = false, benchmarkMode: Boolean = false, input: Boolean = false,
                       filePackage: String? = null, capture: ((String, Key<*>) -> Unit)? = null, done: (Int) -> Unit) {
        if (!allowed() || !gate.reserve()) { finish(1); return }
        val child = try {
            if (test) GoTestProcess(command, benchmarkMode, userStopped::get, ::recordTest, "${++testStream}:", filePackage) else ProcessHandlerFactory.getInstance().createColoredProcessHandler(command)
        } catch (_: Exception) {
            fail("Cannot start Go execution phase. Check executable, host compatibility and working directory."); return
        }
        child.addProcessListener(object : ProcessListener {
            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                if (capture == null) notifyTextAvailable(event.text, outputType) else capture(event.text, outputType)
            }
            override fun processTerminated(event: ProcessEvent) {
                (child as? GoTestProcess)?.finishEvents(when {
                    userStopped.get() -> GoTestTerminalReason.USER_STOP
                    event.exitCode != 0 -> GoTestTerminalReason.PROCESS_FAILURE
                    else -> GoTestTerminalReason.EOF
                })
                if (!active.compareAndSet(child, null)) return
                inputAllowed = false
                worker { attempt { done(event.exitCode) } }
            }
        })
        // Attach the listener before exposing the handler to Stop. The phase
        // reservation is the linearization point; if Stop wins before it no
        // child is created. If creation was already reserved, immediately cancel
        // the created handler, never advance to another phase.
        inputAllowed = input
        check(active.compareAndSet(null, child)) { "Concurrent Go phases" }
        try {
            if (input && coverageInput != null) coverageInput.connect(requireNotNull(child.processInput))
            child.startNotify()
            if (!allowed() && !child.isProcessTerminated) child.destroyProcess()
        } catch (_: Exception) {
            gate.stop()
            if (active.compareAndSet(child, null)) {
                runCatching { child.destroyProcess() }
                // Native startup failed: do not advance or publish output. Wait
                // for this owned child before removing its staging directory.
                if (runCatching { child.waitFor(5000) }.getOrDefault(false)) fail("Go execution phase could not start")
                else {
                    notifyTextAvailable("Go execution phase could not start; temporary output retained because termination was not confirmed.\n", ProcessOutputTypes.STDERR)
                    artifact?.abandonStaging()
                    artifact = null
                    finish(1)
                }
            }
        }
    }

    private fun attempt(action: () -> Unit) {
        if (finished.get()) return
        try { action() }
        catch (_: java.util.concurrent.CancellationException) { fail("Go execution canceled") }
        catch (_: java.nio.file.InvalidPathException) { fail("Invalid local execution path") }
        catch (e: IllegalArgumentException) { fail(e.message ?: "Invalid Go execution configuration") }
        catch (_: Exception) { fail("Go execution failed while preparing a local phase") }
    }
    private fun fail(message: String, code: Int = 1) {
        notifyTextAvailable("$message\n", ProcessOutputTypes.STDERR)
        finish(code)
    }
    private fun finish(code: Int) {
        if (!finished.compareAndSet(false, true)) return
        inputAllowed = false
        debug?.endLifecycle()
        lifecycle?.disconnect()
        coverageInput?.abort()
        if (coverage && coverageResult == null) {
            if (parts.isNotEmpty() && allowed()) {
                val partial = GoCoverageResult(parts.toList(), expectedProfiles)
                if (gate.reserve { coverageResult = partial; true })
                    notifyTextAvailable(partial.summary() + "\n", ProcessOutputTypes.SYSTEM)
            }
            if (coverageResult == null) notifyTextAvailable(
                "Go Coverage: no complete result for this run.\n", ProcessOutputTypes.SYSTEM)
        }
        try { artifact?.close() }
        catch (_: Exception) { notifyTextAvailable("Could not completely remove the IDE-owned Go temporary artifact.\n", ProcessOutputTypes.STDERR) }
        finally {
            try {
                if (!userStopped.get() && !infrastructure.get() && !project.isDisposed && completed.isNotEmpty()) {
                    val packages = testPackages
                    val sources = testSources
                    val results = completed.asSequence().filter { identity ->
                        '/' !in identity.name && identity.pkg in packages
                    }.associateWith { identity ->
                        when (identity) {
                            in failures -> GoRunTestResult.FAILED
                            in passed -> GoRunTestResult.PASSED
                            else -> null
                        }
                    }
                    if (results.isNotEmpty()) app.invokeLater {
                        if (!project.isDisposed && !userStopped.get() && TrustedProjects.isProjectTrusted(project))
                            project.getService(GoRunTestState::class.java).publish(packages, sources, results)
                    }
                }
            } finally {
                // A successfully exiting child can race Stop. A cancelled tool
                // must never report success to its Before Launch parent.
                val exit = coverageExit ?: code
                notifyProcessTerminated(if (exit == 0 && userStopped.get()) 1 else exit)
            }
        }
    }
    override fun destroyProcessImpl() {
        userStopped.set(true)
        gate.stop()
        debug?.cancel()
        coverageInput?.abort()
        active.get()?.let { child ->
            // A running Go Tool can launch its own binary without another
            // plugin phase. On revocation, pass Stop to the native handler
            // in this callback. The platform owns process-tree termination.
            if (toolCommand && !project.isDisposed && !TrustedProjects.isProjectTrusted(project)) {
                child.destroyProcess()
            } else worker { child.destroyProcess() }
        }
    }
    override fun detachProcessImpl() = destroyProcessImpl()
    override fun detachIsDefault() = false
    override fun getProcessInput(): OutputStream? =
        if (debug != null) debug.stdin else coverageInput ?: if (inputAllowed) active.get()?.processInput else null
}

// Collection, import, profile derivation and history share the same cancellation events.
internal fun watchGoRecording(owner: Project, cancel: () -> Unit): com.intellij.util.messages.MessageBusConnection {
    val connection = ApplicationManager.getApplication().messageBus.connect()
    fun stop(project: Project) { if (owner === project) cancel() }
    connection.subscribe(TrustedProjectsListener.TOPIC, object : TrustedProjectsListener {
        override fun onProjectUntrusted(project: Project) = stop(project)
    })
    connection.subscribe(ProjectManager.TOPIC, object : ProjectManagerListener {
        override fun projectClosing(project: Project) = stop(project)
    })
    return connection
}
