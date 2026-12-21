package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.ide.trustedProjects.TrustedProjects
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
                                 private val prepare: (() -> Unit) -> GoNativeInvocationPlan) : ProcessHandler() {
    private val app = ApplicationManager.getApplication()
    private val gate = GoExecutionGate()
    private val active = AtomicReference<ProcessHandler?>()
    private val finished = AtomicBoolean()
    private val started = AtomicBoolean()
    private val userStopped = AtomicBoolean()
    @Volatile private var artifact: GoBuildArtifact? = null
    @Volatile private var inputAllowed = false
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
        super.startNotify()
        worker {
            attempt {
                debug?.startLifecycle()
                if (!allowed()) { finish(1); return@attempt }
                if (debug?.direct != null) {
                    finish(debug.runDirect(::allowed))
                    return@attempt
                }
                // The CLI resolves its own actual environment on this run. Recheck
                // external IDE graph inputs independently without blocking execution.
                project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.checkExternalInputs()
                val plan = prepare { if (!allowed()) throw java.util.concurrent.CancellationException("Go execution canceled") }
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
                    launch(plan.go(plan.targets), input = true) { exit ->
                        // A started command may have changed persistent Go inputs
                        // even if it exits nonzero or is stopped. Invalidation is
                        // independent of automatic refresh (GOENV may be unwatched).
                        if (goToolMayMutate(plan.targets) && !project.isDisposed)
                            project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.settingsChanged()
                        finish(exit)
                    }
                } else preflight(plan)
            }
        }
    }

    /** Query the actual effective GOFLAGS (including GOENV). Never publish its
     * potentially sensitive value to console/logs. Normal Go policy remains intact. */
    private fun preflight(plan: GoNativeInvocationPlan) {
        val flags = StringBuilder()
        val diagnostic = StringBuilder()
        var overflow = false
        launch(plan.go(listOf("env", "-json", "GOFLAGS", "GOOS", "GOARCH", "GOHOSTOS", "GOHOSTARCH", "GOWORK")), capture = { text, type ->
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
            validateGoTestTuning(plan.testTuning, effectiveFlags + plan.arguments)
            testCountExplicit = (effectiveFlags + plan.testOptions + plan.arguments).any { it.startsWith("-") && goFlagName(it) in setOf("count", "test.count") }
            if (debug != null) require(effectiveFlags.none { goFlagName(it) == "gcflags" }) {
                "Debug owns -gcflags. Remove conflicting compiler flags."
            }
            if (plan.runAfterBuild || debug != null) validateGoExecutableBuildMode(effectiveFlags)
            val platform = GoCompilePlatform(field("GOOS"), field("GOARCH"), field("GOHOSTOS"), field("GOHOSTARCH"))
            require(!plan.runAfterBuild && debug == null || platform.launchCompatible) {
                "Go target ${platform.os}/${platform.arch} does not match the Go host ${platform.hostOs}/${platform.hostArch}; use build-only for cross-compilation"
            }
            val picked = plan.pickedPackage
            if (picked == null && plan.kind != GoExecutionKind.TEST) compile(plan, platform)
            else verifyPickedPackage(plan, platform, picked, field("GOWORK"))
        }
    }

    /** Explicit Run only. Ask the same Go toolchain/environment for the selected
     * package location. Do not infer identity from cached workspace observations. */
    private fun verifyPickedPackage(plan: GoNativeInvocationPlan, platform: GoCompilePlatform, picked: GoPickedPackage?, workspace: String) {
        val json = StringBuilder()
        val diagnostic = StringBuilder()
        var overflow = false
        // Explicit execution only. For recursive/multi-package tests, ask Go for
        // the same target set, not the IDE's potentially differently configured graph.
        val limit = if (plan.kind == GoExecutionKind.TEST) 2 * 1024 * 1024 else 65536
        launch(plan.go(listOf("list", "-find", if (plan.kind == GoExecutionKind.TEST) "-json=ImportPath,Dir,TestGoFiles,XTestGoFiles" else "-json=ImportPath,Dir") + plan.invocation.flags(GoCommandIntent.PACKAGE_LIST) + plan.targets), capture = { text, type ->
            if (type == ProcessOutputTypes.STDOUT) synchronized(json) {
                if (text.length > limit - json.length) overflow = true else if (!overflow) json.append(text)
            } else if (type == ProcessOutputTypes.STDERR) appendPreflightDiagnostic(diagnostic, text)
        }) { exit ->
            if (!allowed()) { finish(1); return@launch }
            val strict = debug != null || picked != null || plan.testShards.isNotEmpty()
            if (exit != 0 && strict) { fail(preflightFailure("Cannot verify the selected Go package(s)", plan.cwd, GoQueryOperation.PACKAGE_LIST, diagnostic, exit), exit); return@launch }
            val data = synchronized(json) {
                if (overflow || exit != 0) emptyList() else runCatching {
                    com.google.gson.JsonStreamParser(json.toString()).asSequence().take(257).map { it.asJsonObject }.toList()
                        .takeIf { it.size <= 256 }.orEmpty()
                }.getOrDefault(emptyList())
            }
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
            require(picked == null || (data.size == entries.size && identity != null && picked.matches(identity.name, identity.directory, workspace))) {
                "The selected Go package directory or workspace changed; select it again in Run settings"
            }
            require(plan.testShards.isEmpty() || (data.size == entries.size && entries.size == plan.testShards.size && plan.testShards.all { shard -> unique[shard.pkg.name]?.first?.let {
                shard.pkg.matches(it.name, it.directory, workspace)
            } == true })) { "A selected test package directory or workspace changed; run the original configuration again" }
            if (plan.kind == GoExecutionKind.TEST) {
                if (debug != null) {
                    require(identity != null && data.size == 1) { "Debug requires one resolved Go test package" }
                    compile(plan.copy(runtimeCwd = Path.of(identity.directory)), platform)
                    return@launch
                }
                val packages = unique.filterKeys { it != "command-line-arguments" }
                testPackages = packages.mapValues { it.value.first }
                testCwd = plan.cwd
                // Navigation is optional and bounded across the entire run, not
                // per package. Rerun identities do not depend on gopls availability.
                val startedAt = System.nanoTime()
                val time = GoTestSourceBudget(startedAt)
                var budget = 64
                val sources = linkedMapOf<String, Map<String, GoTestSource>>()
                for ((name, item) in packages) {
                    if (!allowed()) { finish(1); return@launch }
                    val files = item.second.distinct()
                    if (files.isEmpty() || files.size > budget) continue
                    if (time.remainingMillis() == 0) break
                    budget -= files.size
                    sources[name] = runCatching { goCollectTestSources(project, item.first, files, time, ::allowed) }.getOrDefault(emptyMap())
                }
                testSourceDiscoveryMillis = (System.nanoTime() - startedAt) / 1_000_000L
                if (!allowed()) { finish(1); return@launch }
                testSources = sources.toMap()
            }
            if (plan.testShards.isEmpty()) compile(plan, platform) else runTestShards(plan, 0, 0)
        }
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
        val facts = synchronized(stderr) { goExtractQueryDiagnostics(cwd, operation, stderr.toString(), exit) }
        val collector = GoDiagnosticCollector()
        facts.forEach { collector.record(null, it) }
        return "$label (exit $exit): ${collector.report().summary}"
    }

    private fun compile(plan: GoNativeInvocationPlan, platform: GoCompilePlatform) {
        if (!allowed()) { finish(1); return }
        if (debug != null) {
            val owned = GoBuildArtifact.create(plan.cwd, "", platform.executableSuffix)
            artifact = owned
            val test = plan.kind == GoExecutionKind.TEST
            val args = if (test) goDebugTestArgs(plan.testOptions, plan.arguments) else plan.arguments
            if (test && plan.testOptions.any { goFlagName(it) == "fuzz" })
                notifyTextAvailable("Debug replays the seed corpus and saved inputs only. Use Run for fuzzing.\n", ProcessOutputTypes.SYSTEM)
            launch(plan.go(goDebugCompile(test, plan.flags, owned.file, plan.targets))) { exit ->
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
        launch(plan.compile(owned?.file), test = plan.kind == GoExecutionKind.TEST, benchmarkMode = plan.benchmarkMode, input = plan.kind == GoExecutionKind.TEST) { exit ->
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
                       capture: ((String, Key<*>) -> Unit)? = null, done: (Int) -> Unit) {
        if (!allowed() || !gate.reserve()) { finish(1); return }
        val child = try {
            if (test) GoTestProcess(command, benchmarkMode, userStopped::get, ::recordTest, "${++testStream}:") else ProcessHandlerFactory.getInstance().createColoredProcessHandler(command)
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
            } finally { notifyProcessTerminated(code) }
        }
    }
    override fun destroyProcessImpl() {
        userStopped.set(true)
        gate.stop()
        debug?.cancel()
        active.get()?.let { child -> worker { child.destroyProcess() } }
    }
    override fun detachProcessImpl() = destroyProcessImpl()
    override fun detachIsDefault() = false
    override fun getProcessInput(): OutputStream? =
        if (debug != null) debug.stdin else if (inputAllowed) active.get()?.processInput else null
}
