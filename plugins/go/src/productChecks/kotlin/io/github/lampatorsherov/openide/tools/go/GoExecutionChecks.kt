package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Pure execution policy plus opt-in actual Go CLI fixtures, not a native IDE test. */
object GoExecutionChecks {
    private fun beforeLaunchStart() {
        val handler = Any()
        val refused = GoStartDecision<Any>()
        check(refused.finish(null) && !refused.finish(handler))
        check(refused.await({}, { false }) == null)

        val started = GoStartDecision<Any>()
        check(started.finish(handler) && !started.finish(null) && !started.finish(Any()))
        check(started.await({}, { false }) === handler)
        check(started.await({}, { true }) == null)
        val cancel = java.util.concurrent.CancellationException()
        check(runCatching { started.await({ throw cancel }, { false }) }.exceptionOrNull() === cancel)

        val absent = GoStartDecision<Any>()
        var checks = 0
        check(absent.await({ checks++ }, { checks == 2 }) == null && checks == 2)
        check(!absent.finish(handler))
        val canceled = GoStartDecision<Any>()
        check(runCatching { canceled.await({ throw cancel }, { false }) }.exceptionOrNull() === cancel)
        check(!canceled.finish(handler))
        val delayed = GoStartDecision<Any>()
        check(delayed.await({ delayed.finish(handler) }, { false }) === handler)
        println("Go Before Launch startup decision checks PASS")
    }

    @JvmStatic fun main(args: Array<String>) {
        beforeLaunchStart()
        check(goBeforeRunSelection(listOf("A", "B"), "B") == 1)
        check(goBeforeRunSelection(listOf("B", "A"), "B") == 0)
        check(goBeforeRunSelection(listOf("A"), "B") == -1)
        check(goBeforeRunSelection(listOf("A"), "") == -1)
        check(goBeforeRunSelection(listOf("B", "B"), "B") == -1)
        check(goBeforeRunSelection(emptyList(), "B") == -1)
        val root = Files.createTempDirectory("go-execution-check-").toRealPath()
        try {
            val module = Files.createDirectories(root.resolve("module space"))
            val other = Files.createDirectories(root.resolve("other"))
            Files.writeString(module.resolve("go.mod"), "module example.test/execution\n\ngo 1.18\n")
            val a = Files.writeString(module.resolve("a.go"), "package main\n")
            val b = Files.writeString(module.resolve("b.go"), "package main\n")
            val test = Files.writeString(module.resolve("a_test.go"), "package main\n")
            val otherFile = Files.writeString(other.resolve("x.go"), "package main\n")
            val picked = GoPickedPackage("example.test/execution", module.toString(), "")
            check(picked.matches("example.test/execution", module.toString(), ""))
            check(picked.matches("example.test/execution", module.toString(), "off"))
            check(!picked.matches("example.test/execution", other.toString(), ""))
            check(!picked.matches("other", module.toString(), ""))
            val workspace = Files.writeString(root.resolve("go.work"), "go 1.18\n")
            check(!picked.matches("example.test/execution", module.toString(), workspace.toString()))
            val bound = picked.copy(workspace = workspace.toString())
            check(bound.matches("example.test/execution", module.toString(), workspace.toString()))
            check(!bound.matches("example.test/execution", module.toString(), "off"))
            Files.delete(workspace)

            fun fails(action: () -> Unit) = check(runCatching(action).isFailure)
            check(goRunDirectory(root, "", listOf(module, module)) == module.toRealPath())
            fails { goRunDirectory(root, "", emptyList()) }
            fails { goRunDirectory(root, "", listOf(module, other)) }
            check(goRunDirectory(root, module.toString(), listOf(module, other)) == module)
            check(goRunDirectory(module, "", emptyList()) == module)
            check(goRunTarget(root, "", emptyList(), GoTargetKind.DIRECTORY, listOf(module.toString()), false, false).arguments == listOf("."))
            check(goRunTarget(root, "", emptyList(), GoTargetKind.DIRECTORY, listOf(module.toString()), true, false).arguments == listOf("./..."))
            check(goRunTarget(root, "", listOf(module), GoTargetKind.PACKAGE, listOf("./..."), false, true).arguments == listOf("./..."))
            fails { goRunTarget(root, "", listOf(module), GoTargetKind.PACKAGE, listOf("./..."), false, false) }
            fails { goRunTarget(root, "", listOf(module), GoTargetKind.PACKAGE, listOf("a", "b"), false, false) }
            check(goRunTarget(root, "", listOf(module), GoTargetKind.FILES, listOf(a.toString(), b.toString()), false, false).cwd == module.toRealPath())
            fails { goRunTarget(root, "", listOf(module), GoTargetKind.FILES, listOf(a.toString(), otherFile.toString()), false, false) }
            fails { goRunTarget(root, "", listOf(module), GoTargetKind.FILES, listOf(a.toString(), a.toString()), false, false) }
            check(goRunTarget(root, "", listOf(module), GoTargetKind.FILES, listOf(test.toString()), true, false).arguments == listOf(test.toString()))
            fails { goRunTarget(root, "", listOf(module), GoTargetKind.FILES, listOf(a.toString()), true, false) }
            // GT-R05: both the launch planner and the editor preview use this resolver.
            val absent = root.resolve("does-not-exist").toString()
            check(goPreparationDirectory(root, "", listOf(module), GoTargetKind.FILES, listOf(module.resolve("generated.go").toString())) == module)
            fails { goPreparationDirectory(root, "", emptyList(), GoTargetKind.DIRECTORY, listOf(absent)) }
            validateGoExecutableBuildMode(listOf("-buildmode=pie"))
            fails { validateGoExecutableBuildMode(listOf("-buildmode=archive")) }
            val archive = Files.writeString(root.resolve("archive"), "!<arch>\n")
            archive.toFile().setExecutable(true)
            check(!goRunnableArtifact(archive))
            check(!goRunBaseApplies(GoTargetKind.FILES, listOf(a.toString(), b.toString())))
            check(!goRunBaseApplies(GoTargetKind.DIRECTORY, listOf(module.toString())))
            check(goRunBaseApplies(GoTargetKind.FILES, listOf(a.toString(), "b.go")))
            check(goRunBaseApplies(GoTargetKind.PACKAGE, listOf("example.test/execution")))
            check(goResolveRunTarget(GoExecutionKind.BUILD, root, absent, emptyList(), GoTargetKind.FILES, listOf(a.toString()), false).cwd == module)
            check(goResolveRunTarget(GoExecutionKind.TEST, root, absent, emptyList(), GoTargetKind.DIRECTORY, listOf(module.toString()), false).cwd == module)
            check(goResolveRunTarget(GoExecutionKind.BUILD, root, module.toString(), emptyList(), GoTargetKind.FILES, listOf("a.go", b.toString()), false).cwd == module)
            check(goResolveRunTarget(GoExecutionKind.BUILD, root, "", emptyList(), GoTargetKind.DIRECTORY, listOf("module space"), false).cwd == module)
            fails { goResolveRunTarget(GoExecutionKind.BUILD, root, absent, emptyList(), GoTargetKind.FILES, listOf("a.go"), false) }
            check(goResolveRunTarget(GoExecutionKind.TOOL, root, "", emptyList(), GoTargetKind.PACKAGE, listOf("version"), false).cwd == root)
            check(goResolveRunTarget(GoExecutionKind.TOOL, root, "", listOf(module, other), GoTargetKind.PACKAGE, listOf("version"), false).cwd == root)
            check(goResolveRunTarget(GoExecutionKind.TOOL, root, other.toString(), listOf(module, other), GoTargetKind.PACKAGE, listOf("version"), false).cwd == other)
            fails { goRunDirectory(root, "", listOf(root.resolve("missing"))) }
            check(GoCompilePlatform("linux", "amd64", "linux", "amd64").launchCompatible)
            check(!GoCompilePlatform("linux", "arm64", "linux", "amd64").launchCompatible)
            check(!GoCompilePlatform("windows", "amd64", "linux", "amd64").launchCompatible)
            check(GoCompilePlatform("windows", "amd64", "linux", "amd64").executableSuffix == ".exe")
            check(goResolveRunTarget(GoExecutionKind.TOOL, root, "", emptyList(), GoTargetKind.PACKAGE, listOf("mod", "tidy"), false, module).cwd == module)
            validateGoTargetArguments(GoExecutionKind.TOOL, listOf("env", "-w", "NAME=value"))
            validateGoTargetArguments(GoExecutionKind.TOOL, listOf("run", ".", ""))
            fails { validateGoTargetArguments(GoExecutionKind.TOOL, listOf("-C", ".", "version")) }
            fails { validateGoTargetArguments(GoExecutionKind.BUILD, listOf(".", "-v")) }
            check(goTestOptions(GoTestMode.TEST, "", false, "").isEmpty())
            check(goTestOptions(GoTestMode.BENCHMARK, "Bench", false, "") == listOf("-bench=Bench", "-run=^$"))
            check(goTestOptions(GoTestMode.BENCHMARK, "Bench", true, "") == listOf("-bench=Bench"))
            check(goTestOptions(GoTestMode.FUZZ, "FuzzX", false, "1x") == listOf("-fuzz=FuzzX", "-fuzztime=1x"))
            fails { goTestOptions(GoTestMode.FUZZ, "", false, "") }
            for (flag in listOf("-o", "--o=x", "-C=x", "--", "package")) fails { validateGoCompileFlags(GoExecutionKind.BUILD, listOf(flag)) }
            for (flag in listOf("-run=X", "-bench=X", "-test.run=X", "-args", "-json", "-c", "-exec=x")) fails { validateGoCompileFlags(GoExecutionKind.TEST, listOf(flag)) }
            validateGoCompileFlags(GoExecutionKind.TEST, listOf("-count=1", "-tags=dev"))
            validateGoRunOverrides(GoExecutionKind.BUILD, listOf("-ldflags=-s", "-future-flag=x"))
            for (flag in listOf("-overlay=x", "-race", "-modfile=x", "-compiler=gc", "-trimpath"))
                fails { GoProjectConfiguration(buildFlags = listOf(flag)) }
            for (flag in listOf("-mod=mod", "-tags=dev", "-overlay=x", "-race", "-run=X"))
                fails { validateGoRunOverrides(GoExecutionKind.BUILD, listOf(flag)) }
            check(goEffectiveFlagList("-tags=foo '-ldflags=-X main.x=y'\n") == listOf("-tags=foo", "-ldflags=-X main.x=y"))
            fails { validateGoCompileFlags(GoExecutionKind.TEST, goEffectiveFlagList("'-run=Foo Bar'")) }
            fails { goEffectiveFlagList("'unclosed") }
            check(mergeGoRunEnvironment(mapOf("Path" to "old", "X" to "x"), mapOf("PATH" to "", "x" to null), GoHost.WINDOWS) == mapOf("PATH" to ""))
            check(mergeGoRunEnvironment(mapOf("x" to "x"), mapOf("X" to ""), GoHost.UNIX) == mapOf("x" to "x", "X" to ""))
            check(goToolMayMutate(listOf("mod", "tidy")) && goToolMayMutate(listOf("env", "-w", "X=y")))
            check(!goToolMayMutate(listOf("version")) && !goToolMayMutate(listOf("mod", "graph")))
            check(goToolMayMutate(listOf("env", "-u", "GOPRIVATE")))
            check(!goToolMayMutate(listOf("env", "GOPRIVATE")))
            check(!goToolMayMutate(listOf("list", "./...")))
            check(goToolMayMutate(listOf("list", "-mod=mod", "./...")))
            val gate = GoExecutionGate()
            check(!gate.reserve { false }); check(gate.reserve()); gate.stop(); check(!gate.reserve() && gate.isStopped())
            var invoked = false
            check(!gate.reserve { invoked = true; true } && !invoked)
            val retained = root.resolve("retained")
            val stale = Files.writeString(root.resolve("stale"), "must not change")
            fails { GoBuildArtifact.create(root, stale.toString(), "") }
            check(Files.readString(stale) == "must not change")
            GoBuildArtifact.create(root, retained.toString(), "").use { owned ->
                fails { GoBuildArtifact.create(root, retained.toString(), "") }
                fails { owned.fresh() }
                Files.writeString(owned.file, "fresh")
                check(owned.publish() == retained.toRealPath())
            }
            check(Files.readString(retained) == "fresh")
            val first = GoBuildArtifact.create(root, "", "")
            val second = GoBuildArtifact.create(root, "", "")
            check(first.directory != second.directory)
            first.close(); second.close()
            check(!Files.exists(first.directory) && !Files.exists(second.directory))
            val race = root.resolve("race")
            GoBuildArtifact.create(root, race.toString(), "").use { owned ->
                Files.writeString(owned.file, "fresh")
                Files.writeString(race, "external")
                fails { owned.publish() }
                check(Files.readString(race) == "external")
            }
            val outputDir = Files.createDirectory(root.resolve("output directory"))
            val keep = Files.writeString(outputDir.resolve("keep"), "user file")
            GoBuildArtifact.create(root, outputDir.toString(), "", GoOutputKind.DIRECTORY).use { owned ->
                fails { GoBuildArtifact.create(root, outputDir.toString(), "", GoOutputKind.DIRECTORY) }
                fails { GoBuildArtifact.create(root, outputDir.resolve("child").toString(), "") }
                Files.writeString(owned.file.resolve("a"), "first")
                Files.writeString(owned.file.resolve("b"), "second")
                fails { owned.fresh() }
                check(owned.publishAll().map { it.fileName.toString() } == listOf("a", "b"))
            }
            check(Files.readString(keep) == "user file" && Files.readString(outputDir.resolve("a")) == "first")
            GoBuildArtifact.create(root, outputDir.toString(), "", GoOutputKind.DIRECTORY).use { owned ->
                Files.writeString(owned.file.resolve("a"), "overwrite forbidden")
                Files.writeString(owned.file.resolve("c"), "must not publish")
                fails { owned.publishAll() }
                check(!Files.exists(outputDir.resolve("c")))
            }
            check(Files.readString(outputDir.resolve("a")) == "first")
            GoBuildArtifact.create(root, outputDir.toString(), "", GoOutputKind.DIRECTORY).use { owned ->
                check(owned.publishAll().isEmpty()) // library-only native build into directory
            }
            // FA-D04: cancellation inside the second staged file's digest,
            // after the first atomic move. Keep the approved old second file.
            val canceledDir = Files.createDirectory(root.resolve("canceled-output"))
            val firstOutput = Files.writeString(canceledDir.resolve("a"), "old-a")
            val secondOutput = Files.writeString(canceledDir.resolve("b"), "old-b")
            val canceledApproval = requireNotNull(goOutputApproval(canceledDir.toString(), GoOutputKind.DIRECTORY)?.consent)
            GoBuildArtifact.create(root, canceledDir.toString(), "", GoOutputKind.DIRECTORY, true, canceledApproval).use { owned ->
                Files.writeString(owned.file.resolve("a"), "new-a")
                Files.write(owned.file.resolve("b"), ByteArray(1024 * 1024) { 42 })
                var afterFirst = 0
                val error = runCatching { owned.publishAll {
                    if (!Files.exists(owned.file.resolve("a")) && ++afterFirst == 8)
                        throw java.util.concurrent.CancellationException("fixture stop")
                } }.exceptionOrNull()
                check(error is IllegalArgumentException && error.cause is java.util.concurrent.CancellationException)
                check(Files.readString(firstOutput) == "new-a" && Files.readString(secondOutput) == "old-b")
                check(Files.size(owned.file.resolve("b")) == 1024L * 1024 && owned.renewedConsent == null)
            }
            println("FA-D04 cancellation during partial output publication PASS")
            // RA-D01: a machine-local approval is tied to the physical directory,
            // not an alias spelling. Check both before and during compilation.
            val firstParent = Files.createDirectory(root.resolve("approval-a"))
            val secondParent = Files.createDirectory(root.resolve("approval-b"))
            val originalA = Files.writeString(firstParent.resolve("app"), "a")
            val originalB = Files.writeString(secondParent.resolve("app"), "b")
            val alias = root.resolve("approval-alias")
            if (runCatching { Files.createSymbolicLink(alias, firstParent) }.isSuccess) {
                try {
                    val request = alias.resolve("app").toString()
                    val consent = requireNotNull(goOutputApproval(request, GoOutputKind.FILE)?.consent)
                    check(goOutputApproval(originalA.toString(), GoOutputKind.FILE)?.consent == consent)
                    GoBuildArtifact.create(root, request, "", replace = true, consent = consent).use { owned ->
                        Files.writeString(owned.file, "must not replace")
                        Files.delete(alias); Files.createSymbolicLink(alias, secondParent)
                        fails { owned.publish() }
                    }
                    fails { GoBuildArtifact.create(root, request, "", replace = true, consent = consent).close() }
                    check(Files.readString(originalA) == "a" && Files.readString(originalB) == "b")
                    println("Go output approval symlink retarget regression PASS")
                } finally { Files.deleteIfExists(alias) }
            } else println("Go output approval symlink fixture NOT_RUN (symbolic link unavailable)")
            val directoryConsent = requireNotNull(goOutputApproval(firstParent.toString(), GoOutputKind.DIRECTORY)?.consent)
            Files.writeString(firstParent.resolve("new"), "external")
            fails { GoBuildArtifact.create(root, firstParent.toString(), "", GoOutputKind.DIRECTORY, replace = true, consent = directoryConsent).close() }
            check(Files.readString(firstParent.resolve("new")) == "external")
            // TA-D01: a replaced file (including same length and restored mtime)
            // is not the previously approved object. Directory mode has the same rule.
            val approvedFile = Files.writeString(root.resolve("approved.bin"), "first")
            val approval = requireNotNull(goOutputApproval(approvedFile.toString(), GoOutputKind.FILE)?.consent)
            val oldTime = Files.getLastModifiedTime(approvedFile)
            Files.writeString(approvedFile, "other"); Files.setLastModifiedTime(approvedFile, oldTime)
            fails { GoBuildArtifact.create(root, approvedFile.toString(), "", replace = true, consent = approval).close() }
            check(Files.readString(approvedFile) == "other")
            val approvedDir = Files.createDirectory(root.resolve("approved-dir"))
            val entry = Files.writeString(approvedDir.resolve("app"), "first")
            val dirApproval = requireNotNull(goOutputApproval(approvedDir.toString(), GoOutputKind.DIRECTORY)?.consent)
            Files.delete(entry); Files.writeString(entry, "unrelated")
            fails { GoBuildArtifact.create(root, approvedDir.toString(), "", GoOutputKind.DIRECTORY, true, dirApproval).close() }
            check(Files.readString(entry) == "unrelated")
            var renewed = requireNotNull(goOutputApproval(approvedFile.toString(), GoOutputKind.FILE)?.consent)
            repeat(2) { pass ->
                GoBuildArtifact.create(root, approvedFile.toString(), "", replace = true, consent = renewed).use { owned ->
                    Files.writeString(owned.file, "built-$pass"); owned.publish()
                    renewed = owned.renewedConsent ?: run {
                        // Fail closed on a provider that cannot preserve identity.
                        check(renewed != goOutputApproval(approvedFile.toString(), GoOutputKind.FILE)?.consent)
                        println("Go output identity renewal requires reconfirmation on this filesystem")
                        requireNotNull(goOutputApproval(approvedFile.toString(), GoOutputKind.FILE)?.consent)
                    }
                }
                check(renewed == goOutputApproval(approvedFile.toString(), GoOutputKind.FILE)?.consent)
            }
            val keepApproved = Files.writeString(approvedDir.resolve("keep"), "before")
            GoBuildArtifact.create(root, approvedDir.toString(), "", GoOutputKind.DIRECTORY, true, goOutputApproval(approvedDir.toString(), GoOutputKind.DIRECTORY)?.consent).use { owned ->
                Files.writeString(owned.file.resolve("app"), "fresh")
                Files.writeString(keepApproved, "external")
                owned.publishAll()
                check(owned.renewedConsent != goOutputApproval(approvedDir.toString(), GoOutputKind.DIRECTORY)?.consent)
            }
            println("Go output object consent and owned renewal regression PASS")
            val foreignDirectory = Files.createDirectory(root.resolve("foreign-staging"))
            for (mode in GoOutputKind.values()) {
                val target = if (mode == GoOutputKind.FILE) root.resolve("staging-target") else Files.createDirectory(root.resolve("staging-target-dir"))
                GoBuildArtifact.create(root, target.toString(), "", mode).use { owned ->
                    val originalStage = if (mode == GoOutputKind.FILE) owned.directory else owned.file
                    val relocated = root.resolve("old-stage-${mode.name}")
                    val foreignFile = Files.writeString(foreignDirectory.resolve(if (mode == GoOutputKind.FILE) owned.file.fileName.toString() else "program"), "foreign")
                    Files.move(originalStage, relocated)
                    try {
                        if (runCatching { Files.createSymbolicLink(originalStage, foreignDirectory) }.isSuccess) {
                            fails { owned.publishAll() }
                            check(Files.readString(foreignFile) == "foreign")
                            check(if (mode == GoOutputKind.FILE) !Files.exists(target) else !Files.exists(target.resolve("program")))
                        } else println("Go staging symlink fixture NOT_RUN (symbolic link unavailable)")
                    } finally { Files.deleteIfExists(originalStage); Files.move(relocated, originalStage) }
                }
            }
            println("Go staging identity checks complete")
            val permanent = Files.writeString(root.resolve("repeat.bin"), "old binary")
            fails { GoBuildArtifact.create(root, permanent.toString(), "", replace = true).close() }
            fails { GoBuildArtifact.create(root, permanent.toString(), "") }
            GoBuildArtifact.create(root, permanent.toString(), "", replace = true, consent = goOutputApproval(permanent.toString(), GoOutputKind.FILE)?.consent).use { owned ->
                Files.writeString(owned.file, "failed compile output")
                // No successful compile => no publication.
            }
            check(Files.readString(permanent) == "old binary")
            GoBuildArtifact.create(root, permanent.toString(), "", replace = true, consent = goOutputApproval(permanent.toString(), GoOutputKind.FILE)?.consent).use { owned ->
                Files.writeString(owned.file, "fresh binary")
                check(owned.publish() == permanent)
            }
            check(Files.readString(permanent) == "fresh binary")
            GoBuildArtifact.create(root, permanent.toString(), "", replace = true, consent = goOutputApproval(permanent.toString(), GoOutputKind.FILE)?.consent).use { owned ->
                Files.writeString(owned.file, "stale build")
                Files.writeString(permanent, "externally changed output")
                fails { owned.publish() }
            }
            check(Files.readString(permanent) == "externally changed output")
            GoBuildArtifact.create(root, outputDir.toString(), "", GoOutputKind.DIRECTORY, replace = true, consent = goOutputApproval(outputDir.toString(), GoOutputKind.DIRECTORY)?.consent).use { owned ->
                Files.writeString(owned.file.resolve("a"), "new a")
                Files.writeString(owned.file.resolve("c"), "new c")
                check(owned.publishAll().map { it.fileName.toString() } == listOf("a", "c"))
            }
            check(Files.readString(outputDir.resolve("a")) == "new a" && Files.readString(keep) == "user file")
            val intent = GoBuildIntent(GoTargetKind.PACKAGE, "./...", module.toString(), "-tags=dev", outputDir.toString(), GoOutputKind.DIRECTORY, true)
            check(intent.copy() == intent && intent.outputKind == GoOutputKind.DIRECTORY && intent.replaceOutput)
            val xml = checkNotNull(GoExecutionChecks::class.java.classLoader.getResourceAsStream("META-INF/plugin.xml")).use {
                javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
                    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                }.newDocumentBuilder().parse(it)
            }
            fun elements(tag: String) = xml.getElementsByTagName(tag).let { nodes -> (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element } }
            check(elements("configurationType").map { it.getAttribute("implementation").substringAfterLast('.') }.toSet() == setOf("GoBuildType", "GoTestType", "GoCommandType"))
            for (id in listOf("GoSwitchTestSource", "GoGenerateDirective")) {
                val action = elements("action").single { it.getAttribute("id") == "OpenIDETools.$id" }
                check(action.getAttribute("class").endsWith("." + id + "Action"))
                check(action.getElementsByTagName("add-to-group").item(0).attributes.getNamedItem("group-id").nodeValue == "EditorPopupMenu")
            }
            check(elements("depends").any { it.textContent == "com.intellij.modules.coverage" })
            check(elements("coverageEngine").single().getAttribute("implementation").endsWith(".GoCoverageEngine"))
            check(elements("coverageRunner").single().getAttribute("implementation").endsWith(".GoCoverageDataRunner"))
            for (direction in listOf("Next", "Previous")) {
                check(elements("action").single { it.getAttribute("id") == "OpenIDETools.Go${direction}UncoveredBlock" }
                    .getAttribute("class").endsWith(".Go${direction}UncoveredBlock"))
            }
            check(elements("programRunner").count { it.getAttribute("implementation").endsWith(".GoCoverageRunner") } == 1)
            for (id in listOf("GoCoveragePackage", "GoCoverageTests", "GoCoverageFiles")) {
                val action = elements("action").single { it.getAttribute("id") == "OpenIDETools.$id" }
                val groups = action.getElementsByTagName("add-to-group")
                check((0 until groups.length).map { groups.item(it).attributes.getNamedItem("group-id").nodeValue }.toSet() ==
                    setOf("EditorPopupMenu", "ProjectViewPopupMenu"))
            }
            check(elements("stepsBeforeRunProvider").count { it.getAttribute("implementation").endsWith(".GoBeforeRunTaskProvider") } == 1)
            check(elements("listener").count { it.getAttribute("class").endsWith(".GoRunLocalListener") && it.getAttribute("topic") == "com.intellij.execution.RunManagerListener" } == 1)
            val projectConfigurable = elements("projectConfigurable").single { it.getAttribute("id") == "openide.tools.go.project" }
            check(projectConfigurable.getAttribute("provider").endsWith(".GoProjectConfigurableProvider"))
            check(!projectConfigurable.hasAttribute("instance") && !projectConfigurable.hasAttribute("parentId") && projectConfigurable.getAttribute("groupId") == "root")
            check(elements("applicationConfigurable").any { it.getAttribute("id") == "openide.tools.go" })
            println("Go execution targets, flags, environment, phase gate, owned output and registration checks PASS")
            System.getenv("GO_EXECUTION_CHECK_GO")?.takeIf(String::isNotBlank)?.let { actualGo(it, module, root) }
        } finally { root.toFile().deleteRecursively() }
    }

    private fun actualGo(go: String, module: Path, root: Path) {
        Files.writeString(module.resolve("a.go"), """package main
import ("fmt"; "os")
func main(){ dir,_:=os.Getwd(); v,ok:=os.LookupEnv("CHECK_EMPTY"); _,gone:=os.LookupEnv("CHECK_UNSET"); fmt.Printf("%s|%q|%q:%t|%t",dir,os.Args[1:],v,ok,gone); os.Exit(7) }
""")
        Files.writeString(module.resolve("a_test.go"), """package main
import "testing"
func TestValue(t *testing.T) {}
func BenchmarkValue(b *testing.B) { for i:=0;i<b.N;i++ {} }
func FuzzValue(f *testing.F) { f.Add("seed"); f.Fuzz(func(t *testing.T,s string){}) }
""")
        fun command(argv: List<String>, cwd: Path = module, extra: Map<String, String?> = emptyMap()): Pair<Int, String> {
            val log = Files.createTempFile(root, "command-", ".log")
            val p = ProcessBuilder(argv).directory(cwd.toFile()).redirectErrorStream(true).redirectOutput(log.toFile())
            p.environment().putAll(mapOf("GOTOOLCHAIN" to "local", "GOENV" to "off", "GOWORK" to "off", "GOPROXY" to "off", "GOSUMDB" to "off", "GOFLAGS" to ""))
            extra.forEach { (k, v) -> if (v == null) p.environment().remove(k) else p.environment()[k] = v }
            val process = p.start()
            try {
                check(process.waitFor(120, TimeUnit.SECONDS)) { "fixture command timed out" }
                return process.exitValue() to Files.readString(log)
            } finally { if (process.isAlive) process.destroyForcibly(); Files.deleteIfExists(log) }
        }
        val suffix = GoHost.current().executableSuffix
        GoBuildArtifact.create(module, "", suffix).use { owned ->
            check(command(listOf(go, "build", "-o", owned.file.toString(), ".")).first == 0)
            val binary = owned.publish()
            val (code, text) = command(listOf(binary.toString(), "with space", ""), root, mapOf("CHECK_EMPTY" to "", "CHECK_UNSET" to null))
            check(code == 7 && text.contains("[\"with space\" \"\"]|\"\":true|false")) { "runtime argv/environment/exit fixture failed" }
            check(Files.isSameFile(Path.of(text.substringBefore('|')), root)) { "Runtime working directory mismatch" }
        }
        println("Real Go build + owned executable, separate cwd, quoted/empty argv, env, exit status PASS")
        val (testExit, testOutput) = command(listOf(go, "test", "-json", "-run=TestValue", "."))
        check(testExit == 0 && "\"Test\":\"TestValue\"" in testOutput)
        val (benchExit, benchOutput) = command(listOf(go, "test", "-json", "-run=^$", "-bench=BenchmarkValue", "-benchtime=1x", "."))
        check(benchExit == 0 && "BenchmarkValue" in benchOutput && "\"Test\":\"TestValue\"" !in benchOutput)
        GoBuildArtifact.create(module, "", suffix).use { owned ->
            check(command(listOf(go) + goDebugCompile(true, emptyList(), owned.file, listOf("."))).first == 0)
            val argv = goDebugTestArgs(goTestOptions(GoTestMode.FUZZ, "FuzzValue/seed#0", false, "1x"), listOf("-test.v"))
            val (exit, output) = command(listOf(owned.fresh().toString()) + argv)
            check(exit == 0 && "PASS: FuzzValue/seed#0" in output && "TestValue" !in output && "fuzz:" !in output)
        }
        println("Real Go debug corpus replay PASS")
        val (fuzzExit, fuzzOutput) = command(listOf(go, "test", "-json", "-fuzz=FuzzValue", "-fuzztime=1x", "-parallel=1", "."))
        check(fuzzExit == 0 && "FuzzValue" in fuzzOutput)
        GoBuildArtifact.create(module, root.resolve("retained-test$suffix").toString(), ".test$suffix").use { owned ->
            check(command(listOf(go, "test", "-json", "-run=TestValue", "-o", owned.file.toString(), ".")).first == 0)
            check(Files.isRegularFile(owned.publish()))
        }
        println("Real Go test JSON, benchmark exclusion, bounded fuzz, retained test binary PASS")
        val library = Files.createDirectories(module.resolve("library"))
        Files.writeString(library.resolve("library.go"), "package library\nfunc Value() int { return 1 }\n")
        check(command(listOf(go, "build", "./...")).first == 0)
        println("Real Go native build-only package pattern (main and library) PASS")
        val secondMain = Files.createDirectories(module.resolve("worker"))
        Files.writeString(secondMain.resolve("main.go"), "package main\nfunc main(){}\n")
        val outputs = Files.createDirectory(root.resolve("multi output"))
        GoBuildArtifact.create(module, outputs.toString(), suffix, GoOutputKind.DIRECTORY).use { owned ->
            check(command(listOf(go, "build", "-o", owned.file.toString(), "./...")).first == 0)
            val published = owned.publishAll()
            check(published.map { it.fileName.toString() }.toSet() == setOf("execution$suffix", "worker$suffix"))
        }
        val retainedTests = Files.createDirectory(root.resolve("test output"))
        GoBuildArtifact.create(module, retainedTests.toString(), suffix, GoOutputKind.DIRECTORY).use { owned ->
            check(command(listOf(go, "test", "-json", "-run=TestValue", "-o", owned.file.toString(), ".")).first == 0)
            check(Files.isRegularFile(owned.publish()))
        }
        println("Real Go directory output for multi-package build and retained test binary PASS")
        fun platform(overrides: Map<String, String>): GoCompilePlatform {
            val (exit, output) = command(listOf(go, "env", "GOOS", "GOARCH", "GOHOSTOS", "GOHOSTARCH"), extra = overrides)
            val values = output.trim().lines()
            check(exit == 0 && values.size == 4)
            return GoCompilePlatform(values[0], values[1], values[2], values[3])
        }
        val native = platform(emptyMap())
        check(native.launchCompatible)
        val otherOS = if (native.os == "windows") "linux" else "windows"
        val target = mapOf("GOOS" to otherOS, "GOARCH" to "amd64", "CGO_ENABLED" to "0")
        val foreign = platform(target)
        check(foreign == GoCompilePlatform(otherOS, "amd64", native.os, native.arch) && !foreign.launchCompatible)
        GoBuildArtifact.create(module, root.resolve("foreign" + foreign.executableSuffix).toString(), foreign.executableSuffix).use { owned ->
            check(command(listOf(go, "build", "-o", owned.file.toString(), "."), extra = target).first == 0)
            val magic = if (otherOS == "windows") byteArrayOf(77, 90) else byteArrayOf(127, 69, 76, 70)
            check(Files.newInputStream(owned.publish()).use { it.readNBytes(magic.size) }.contentEquals(magic))
        }
        println("B3.5 native=" + native.os + "/" + native.arch + " build-only=$otherOS/amd64 PASS")
        val cross = if (native.arch == "arm64") "amd64" else "arm64"
        GoBuildArtifact.create(module, root.resolve("cross.a").toString(), ".a").use { owned ->
            check(command(listOf(go, "build", "-o", owned.file.toString(), "./library"), extra = mapOf("GOOS" to "linux", "GOARCH" to cross, "CGO_ENABLED" to "0")).first == 0)
            check(Files.isRegularFile(owned.publish()))
        }
        println("Real Go build-only cross target library artifact PASS")
        val broken = Files.writeString(module.resolve("broken.go"), "package main\nINVALID!\n")
        GoBuildArtifact.create(module, root.resolve("failed$suffix").toString(), suffix).use { owned ->
            check(command(listOf(go, "build", "-o", owned.file.toString(), ".")).first != 0)
            check(!Files.exists(owned.file) && !Files.exists(owned.output))
        }
        // Both launches own live processes concurrently. A third build fails in the
        // same directory and cannot acquire a sibling's staging or publish an old file.
        val prior = root.resolve("previous$suffix")
        check(command(listOf(go, "build", "-o", prior.toString(), "a.go")).first == 0)
        val approved = requireNotNull(goOutputApproval(prior.toString(), GoOutputKind.FILE)).consent
        GoBuildArtifact.create(module, prior.toString(), suffix, replace = true, consent = approved).use { failed ->
            check(runCatching {
                GoBuildArtifact.create(module, prior.toString(), suffix, replace = true, consent = approved).close()
            }.isFailure)
            java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor().use { pool ->
                val ready = java.util.concurrent.CyclicBarrier(3)
                val launches = (1..2).map { id ->
                    pool.submit<Path> {
                        GoBuildArtifact.create(module, "", suffix).use { owned ->
                            ready.await(30, TimeUnit.SECONDS)
                            check(command(listOf(go, "build", "-o", owned.file.toString(), "a.go")).first == 0)
                            val (code, output) = command(listOf(owned.fresh().toString(), "run-$id"))
                            check(code == 7 && "[\"run-$id\"]" in output)
                            owned.directory
                        }
                    }
                }
                ready.await(30, TimeUnit.SECONDS)
                check(command(listOf(go, "build", "-o", failed.file.toString(), ".")).first != 0)
                check(runCatching { failed.fresh() }.isFailure)
                val stages = launches.map { it.get(250, TimeUnit.SECONDS) }
                check(stages.distinct().size == 2 && stages.all { it != failed.directory && !Files.exists(it) })
            }
        }
        check(goOutputApproval(prior.toString(), GoOutputKind.FILE)?.consent == approved)
        println("B8 Go parallel builds and stale output isolation PASS")
        Files.delete(broken)
        println("Real Go failed compile publishes no persistent artifact PASS")
    }
}
