package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Pure checks always run; real Go fixtures are opt-in, use only a local Go installation. */
object GoWorkspaceChecks {
    @JvmStatic fun main(args: Array<String>) {
        // Discovery deliberately uses real filesystem identities. The host temp path may be an alias
        // (e.g. /var on macOS, a junction or short spelling on Windows).
        val temp = Files.createTempDirectory("go-workspace-check-").toRealPath()
        try {
            val sdk = temp.resolve("sdk/bin/go${GoHost.current().executableSuffix}")
            val config = resolveGoConfiguration(sdk.toString(), GoConfigurationLayer(mapOf("GOPROXY" to "https://proxy.invalid", "DROP" to "x"), "auto"),
                GoConfigurationLayer(dependencyMode = GoDependencyMode.READONLY, resolutionFlags = listOf("-tags=integration")),
                GoConfigurationLayer(mapOf("DROP" to null, "EMPTY" to ""), "inherit", GoDependencyMode.VENDOR, buildFlags = listOf("-ldflags=-s")))
            check(config.toolchain == null && config.packageFlags == listOf("-tags=integration", "-mod=vendor"))
            check(config.buildFlags == listOf("-ldflags=-s"))
            val env = goProcessEnvironment(config, sdk.toString(), mapOf("GOPROXY" to "file:///proxy"), mapOf("PATH" to "/old/bin", "GOTOOLCHAIN" to "local", "DROP" to "parent"), false)
            check(env["GOTOOLCHAIN"] == "local" && env["GOPROXY"] == "file:///proxy" && "DROP" !in env && env["EMPTY"] == "")
            check(env["PATH"] == "${sdk.parent}${java.io.File.pathSeparator}/old/bin")
            check(runCatching { GoProjectConfiguration(environment = mapOf("GOTOOLCHAIN" to "auto")) }.isFailure)
            check(runCatching { GoProjectConfiguration(resolutionFlags = listOf("-ldflags=-s")) }.isFailure)
            check(runCatching { resolveGoConfiguration("", GoConfigurationLayer(), GoConfigurationLayer(mapOf("SECRET" to "x")), GoConfigurationLayer()) }.isFailure)
            val root = Files.createDirectories(temp.resolve("project"))
            val a = Files.createDirectories(root.resolve("a")); val b = Files.createDirectories(root.resolve("b")); val nested = Files.createDirectories(a.resolve("nested"))
            val vendor = Files.createDirectories(a.resolve("vendor/example.com/b")); val skip = Files.createDirectories(root.resolve(".git/other"))
            val outside = Files.createDirectories(temp.resolve("external module"))
            for (p in listOf(a,b,nested,vendor,skip,outside)) Files.writeString(p.resolve("go.mod"), "module example.com/${p.fileName}\ngo 1.23.0\n")
            fun checkDiscovery(roots: Set<Path>, excluded: Set<Path>, expected: Set<Path>) {
                val actual = discoverGoContexts(roots, excluded) {}
                check(actual == expected) { "Discovery mismatch: expected=$expected, actual=$actual" }
            }
            checkDiscovery(setOf(root), emptySet(), setOf(a,b,nested))
            checkDiscovery(setOf(nested), emptySet(), setOf(nested))
            checkDiscovery(setOf(root), setOf(b), setOf(a,nested))
            checkDiscovery(setOf(root), setOf(root), emptySet())
            val empty = Files.createDirectory(temp.resolve("empty-context"))
            checkDiscovery(setOf(empty), setOf(empty), emptySet())
            checkDiscovery(setOf(empty), emptySet(), setOf(empty))
            checkDiscovery(setOf(temp.root), emptySet(), emptySet())
            // Exercise a different spelling of the same physical root where the host permits links.
            val alias = temp.resolve("project alias")
            if (runCatching { Files.createSymbolicLink(alias, root) }.isSuccess) {
                try {
                    checkDiscovery(setOf(alias), emptySet(), setOf(a,b,nested))
                    checkDiscovery(setOf(root, alias), setOf(alias.resolve("b")), setOf(a,nested))
                    println("Go workspace discovery through filesystem alias PASS")
                } finally { Files.delete(alias) }
            } else {
                println("Go workspace alias fixture NOT_RUN (symbolic link unavailable)")
            }
            Files.writeString(a.resolve("vendor/modules.txt"), "# example.com/lib v1.2.3 => ../external module\n## explicit; go 1.23.0\nexample.com/lib\n# example.com/lib => ../external module\n")
            val listed = readGoVendorMetadata(a.resolve("vendor/modules.txt")).single().module
            check(listed.path == "example.com/lib" && listed.version == "v1.2.3" && listed.replacement?.path == "../external module")
            val effective = GoEffectiveToolchain("go1.27.5", temp.resolve("toolchain"), "auto")
            val localDep = GoResolvedDependency(GoListedModule("example.com/lib", "v1.0.0", "", replacement = GoListedModule("../external", "", outside.toString())), GoSourceKind.LOCAL, outside)
            val ctx = GoResolutionContext(a, null, setOf(a), effective, listOf(localDep))
            val old = GoProjectSnapshot(mapOf(a to ctx), GoResolutionStatus.RESOLVED)
            val failed = GoProjectSnapshot(mapOf(a to ctx.copy(dependencies = emptyList(), status = GoResolutionStatus.FAILED, errors = listOf("TLS"))), GoResolutionStatus.FAILED)
            val stale = retainStaleGoContexts(failed, old)
            check(stale.contexts[a]?.status == GoResolutionStatus.STALE && stale.contexts[a]?.dependencies == listOf(localDep))
            check(projectedRoots(stale, null).none { it.directory == outside })
            check(stale.recoveryRoots == setOf(outside))
            check(goExternalProbePaths(stale.manifests, stale.recoveryRoots, stale.watchedRoots).contains(outside.resolve("go.mod")))
            check(retainStaleGoContexts(failed, failed).contexts[a]?.status == GoResolutionStatus.FAILED)
            check(retainStaleGoContexts(failed, failed).recoveryRoots.isEmpty())
            check(retainStaleGoContexts(failed, stale).recoveryRoots == setOf(outside))
            check(retainStaleGoContexts(old, stale).recoveryRoots.isEmpty())
            check(retainStaleGoContexts(GoProjectSnapshot(), stale).recoveryRoots.isEmpty())
            check(projectedRoots(old, temp.resolve("configured")).any { it.standard && it.directory == effective.root?.resolve("src") })
            check(projectedRoots(old, temp.resolve("configured")).none { it.directory.startsWith(temp.resolve("configured")) })
            check(old.owner(a.resolve("nested/x.go")) == a)
            // No restart for progress/diagnostic wording, reordered dependencies or identical refresh.
            check(old.lspContextState() == old.copy(status = GoResolutionStatus.RESOLVING).lspContextState())
            check(old.lspContextState() == old.copy(contexts = mapOf(a to ctx.copy(errors = listOf("changed wording")))).lspContextState())
            check(old.lspContextState() != stale.lspContextState())
            val vendorDep = localDep.copy(source = GoSourceKind.VENDOR, root = a.resolve("vendor/example.com/lib"))
            val vendorContext = ctx.copy(dependencies = listOf(vendorDep), vendorActive = true, completeBuildList = false)
            val vendorSnapshot = old.copy(contexts = mapOf(a to vendorContext))
            check(vendorSnapshot.workspaceRoots == old.workspaceRoots)
            check(vendorSnapshot.lspContextState() != old.lspContextState())
            check(projectedRoots(vendorSnapshot, null).any { it.vendored && it.directory == vendorDep.root && "[vendor]" in it.label })
            val recovered = retainStaleGoContexts(vendorSnapshot, stale)
            check(recovered.lspContextState() == vendorSnapshot.lspContextState())
            check(recovered.lspContextState() != stale.lspContextState())
            check(recovered.lspContextState() == recovered.copy().lspContextState())
            val second = vendorDep.copy(root = b.resolve("vendor/example.com/lib"))
            val two = vendorSnapshot.copy(contexts = mapOf(a to vendorContext, b to vendorContext.copy(key = b, members = setOf(b), dependencies = listOf(second))))
            val vendorRoots = projectedRoots(two, null).filter { it.vendored }
            check(vendorRoots.size == 2 && vendorRoots.map { it.label }.toSet().size == 2)
            check(two.lspContextState() == two.copy(contexts = two.contexts.entries.reversed().associate { it.key to it.value }).lspContextState())
            check(retainStaleGoContexts(GoProjectSnapshot(), old).contexts.isEmpty())
            check(goExtractQueryDiagnostics(temp, GoQueryOperation.MODULE_LIST, "407 Proxy Authentication Required", 1).single().cause == GoQueryCause.ACCESS)
            check(goExtractQueryDiagnostics(temp, GoQueryOperation.MODULE_LIST, "checksum mismatch", 1).single().cause == GoQueryCause.CHECKSUM)
            val home = Files.createDirectories(temp.resolve("path-mode"))
            val sourceRoot = Files.createDirectories(home.resolve("src"))
            val selected = Files.createDirectories(sourceRoot.resolve("example.invalid/p"))
            val settings = mapOf("GO111MODULE" to "off", "GOPATH" to listOf(temp.toString(), home.toString()).joinToString(java.io.File.pathSeparator))
            check(goPathProject(selected, settings))
            check(!goPathProject(home, settings) && !goPathProject(sourceRoot, settings))
            check(!goPathProject(home.resolve("src-other"), settings))
            check(!goPathProject(selected, settings - "GO111MODULE"))
            check(!goPathProject(selected, settings + ("GO111MODULE" to "on")))
            check(goLocalSessionSeed(setOf(selected), settings, sdk) == null)
            Files.writeString(sourceRoot.resolve("go.mod"), "module example.invalid/ancestor\ngo 1.23.0\n")
            check(discoverGoContexts(listOf(selected), emptyList(), modulesOff = true) {} == setOf(selected))
            check(discoverGoContexts(listOf(selected), listOf(selected), modulesOff = true) {}.isEmpty())

            val probe = GoWorkspaceResolver(GoQueryRunner { _, arguments ->
                check(arguments.first() == "env")
                com.google.gson.Gson().toJson(settings)
            }, emptyList()) {}
            check(probe.resolve(setOf(selected), listOf(selected.resolve("child"))).contexts.getValue(selected).members.isEmpty())

            val serializer = com.google.gson.Gson()
            fun row(dir: Path, name: String, dep: Boolean) = serializer.toJson(mapOf(
                "Dir" to dir.toString(), "Name" to "probe", "ImportPath" to name, "Match" to listOf("./..."),
                "GoFiles" to listOf("p.go"), "DepOnly" to dep))
            val selectedGraph = GoWorkspaceResolver(GoQueryRunner { cwd, arguments ->
                check(cwd == selected)
                when (arguments.first()) {
                    "env" -> serializer.toJson(settings)
                    "list" -> {
                        check("-m" !in arguments && arguments.last() == "./..." && "-tags=probe" in arguments)
                        listOf(row(selected, "example.invalid/p", false),
                            row(selected.resolve("vendor/q"), "q", true),
                            row(sourceRoot.resolve("other"), "other", false)).joinToString("\n")
                    }
                    else -> error("Unexpected GOPATH query")
                }
            }, listOf("-tags=probe")) {}.resolve(setOf(selected))
            val selectedContext = selectedGraph.contexts.getValue(selected)
            check(selectedContext.status == GoResolutionStatus.RESOLVED && selectedContext.mainModules.isEmpty())
            check(selectedContext.mainPackages == mapOf("example.invalid/p" to selected))
            check(selectedContext.mainSourceFiles == mapOf(selected to setOf("p.go")))
            check(selectedGraph.manifests.isEmpty() && selectedGraph.watchedRoots == setOf(selected))

            println("Go workspace core checks PASS")
        } finally { temp.toFile().deleteRecursively() }
        if (args.isNotEmpty()) realGo(args.single())
    }

    private fun realGo(executable: String) {
        val temp = Files.createTempDirectory("go-local-fixtures-").toRealPath()
        val env = System.getenv().toMutableMap().apply {
            put("GOTOOLCHAIN", "local"); put("GOPROXY", "off"); put("GOSUMDB", "off"); put("GOENV", "off"); put("GOWORK", "off")
            put("GOMODCACHE", temp.resolve("cache").toString()); put("GOFLAGS", "")
        }
        fun command(dir: Path, args: List<String>, overrides: Map<String, String> = emptyMap()): String {
            val out = Files.createTempFile(temp, "stdout", ".txt"); val err = Files.createTempFile(temp, "stderr", ".txt")
            try {
                val builder = ProcessBuilder(listOf(executable) + args).directory(dir.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile())
                builder.environment().clear(); builder.environment().putAll(env + overrides)
                val p = builder.start()
                try {
                    check(p.waitFor(90, TimeUnit.SECONDS)) { "Go fixture timeout" }
                    if (p.exitValue() != 0) {
                        val stderr = Files.readString(err)
                        val facts = goExtractQueryDiagnostics(dir, goQueryOperation(args), stderr, p.exitValue())
                        throw GoQueryFailure("Go ${args.first()}: ${facts.joinToString { it.cause.label }}",
                            goExpectedVendorFallback(args, stderr, true), facts = facts)
                    }
                    return Files.readString(out)
                } finally { if (p.isAlive) p.destroyForcibly() }
            } finally { Files.deleteIfExists(out); Files.deleteIfExists(err) }
        }
        fun create(dir: Path, module: String, src: String, extra: String = ""): Path {
            Files.createDirectories(dir)
            Files.writeString(dir.resolve("go.mod"), "module $module\ngo 1.23.0\n$extra")
            Files.writeString(dir.resolve("main.go"), src)
            return goPath(dir)
        }
        try {
            val pathHome = Files.createDirectories(temp.resolve("path-home"))
            val pathProject = Files.createDirectories(pathHome.resolve("src/example.invalid/legacy"))
            val pathEnv = mapOf("GO111MODULE" to "off", "GOPATH" to pathHome.toString(), "CGO_ENABLED" to "0")
            Files.writeString(pathProject.resolve("legacy.go"), "package legacy\n")
            Files.writeString(pathProject.resolve("extra.go"), "//go:build b64\n\npackage legacy\n")
            Files.writeString(pathProject.resolve("legacy_test.go"), "package legacy\n")
            val otherPackage = Files.createDirectories(pathHome.resolve("src/example.invalid/other"))
            Files.writeString(otherPackage.resolve("other.go"), "package other\n")
            Files.writeString(pathProject.resolve("native.go"), "package legacy\nimport \"C\"\nvar Native C.int\n")
            for (tag in listOf(false, true)) {
                val flags = if (tag) listOf("-tags=b64") else emptyList()
                val graph = GoWorkspaceResolver(GoQueryRunner { cwd, args ->
                    check(cwd == pathProject && "-m" !in args)
                    command(cwd, args, pathEnv)
                }, flags) {}.resolve(setOf(pathProject))
                val context = graph.contexts.getValue(pathProject)
                check(context.status == GoResolutionStatus.RESOLVED && context.mainModules.isEmpty() && !context.completeBuildList)
                check(context.mainPackages == mapOf("example.invalid/legacy" to pathProject))
                check(context.mainTestPackages == setOf("example.invalid/legacy"))
                val included = setOf("legacy.go", "legacy_test.go") + if (tag) setOf("extra.go") else emptySet()
                check(context.mainSourceFiles == mapOf(pathProject to included))
                check(graph.watchedRoots == setOf(pathProject) && graph.workspaceRoots == setOf(pathProject))
                check(context.toolchain?.version == command(pathProject, listOf("env", "GOVERSION"), pathEnv).trim())
            }
            val nativeEnv = pathEnv - "CGO_ENABLED"
            if (command(pathProject, listOf("env", "CGO_ENABLED"), nativeEnv).trim() == "1") {
                val graph = GoWorkspaceResolver(GoQueryRunner { cwd, args ->
                    command(cwd, args, nativeEnv)
                }, emptyList()) {}.resolve(setOf(pathProject))
                val context = graph.contexts.getValue(pathProject)
                check(context.status == GoResolutionStatus.RESOLVED && context.effectiveEnvironment["CGO_ENABLED"] == "1")
                check(context.mainSourceFiles.getValue(pathProject) == setOf("legacy.go", "legacy_test.go", "native.go"))
                command(pathProject, listOf("build", "."), nativeEnv)
                println("B6.4 native cgo library build PASS")
            } else println("B6.4 native cgo library build unavailable (go env CGO_ENABLED != 1)")

            println("B6.4 GOPATH project selection and build tags PASS")

            // Use the two IDE fixture versions with the real host Go executable.
            val incompatible = create(temp.resolve("too-new"), "example.invalid/too-new", "package fixture\n")
            val modFile = incompatible.resolve("go.mod")
            val compatible = Files.readString(modFile)
            val running = command(incompatible, listOf("env", "GOVERSION")).trim().removePrefix("go")
            for (required in listOf("1.99rc2", "1.99beta1", "1.99.0")) {
                Files.writeString(modFile, compatible.replace("go 1.23.0", "go $required"))
                try {
                    command(incompatible, listOf("list", "-m"))
                    error("Expected the local Go toolchain to reject go $required")
                } catch (failure: GoQueryFailure) {
                    check(failure.facts.any { it.cause == GoQueryCause.TOOLCHAIN &&
                        it.parameters == GoCauseParameters(required, running, true) }) {
                        "Incomplete toolchain diagnostic for go $required"
                    }
                }
            }
            Files.writeString(modFile, compatible)
            check(command(incompatible, listOf("list", "-m")).trim() == "example.invalid/too-new")
            println("B3.1 real Go toolchain diagnostics and recovery PASS")

            // Model the I32 transition with the real Go CLI; the exact absent
            // workspace identity must remain observable after deleting it.
            val ancestor = Files.createDirectory(temp.resolve("ancestor-lookup"))
            val child = create(ancestor.resolve("child"), "example.com/lookup", "package lookup\n")
            val sibling = create(ancestor.resolve("sibling"), "example.com/sibling", "package sibling\n")
            val work = ancestor.resolve("go.work")
            val workText = "go 1.23.0\nuse (\n ./child\n ./sibling\n)\n"
            fun lookup(mode: String) = GoWorkspaceResolver(GoQueryRunner { cwd, args ->
                command(cwd, args, mapOf("GOWORK" to mode))
            }, emptyList()) {}.resolve(setOf(child))
            fun moduleOnly() {
                val snapshot = lookup("")
                check(snapshot.status == GoResolutionStatus.RESOLVED && snapshot.contexts.keys == setOf(child))
                check(work in snapshot.manifests)
                check(work in goExternalProbePaths(snapshot.manifests, snapshot.recoveryRoots, snapshot.watchedRoots))
                check(ancestor !in snapshot.watchedRoots && sibling.resolve("go.work") !in snapshot.manifests)
            }
            moduleOnly()
            Files.writeString(work, workText)
            val auto = lookup("")
            check(auto.contexts.getValue(work).members == setOf(child, sibling))
            check(work in auto.manifests && ancestor !in auto.watchedRoots)
            check(auto.watchedRoots == setOf(child, sibling))
            check(work in goExternalProbePaths(auto.manifests, auto.recoveryRoots, auto.watchedRoots))
            check(ancestor.root !in auto.watchedRoots)
            check(work !in lookup("off").manifests)
            Files.delete(work)
            moduleOnly()
            Files.writeString(work, workText)
            check(lookup("").contexts.getValue(work).members == setOf(child, sibling))
            Files.delete(work)
            println("R28 I32 real Go ancestor workspace lookup identity PASS")
            val empty = goPath(Files.createDirectories(temp.resolve("empty")))
            Files.writeString(empty.resolve("go.mod"), "module example.com/empty\ngo 1.23.0\n")
            fun emptySnapshot() = GoWorkspaceResolver(GoQueryRunner { cwd, args -> command(cwd, args) }, emptyList()) {}.resolve(setOf(empty))
            val noPackages = emptySnapshot()
            check(noPackages.status == GoResolutionStatus.RESOLVED && noPackages.contexts.getValue(empty).mainPackages.isEmpty())
            check(noPackages.contexts.getValue(empty).completeBuildList && noPackages.contexts.getValue(empty).mainModules.single().path == "example.com/empty")
            // An empty successful package stream is legal; a missing module list
            // or non-object metadata is not evidence of a resolved context.
            fun corruptSnapshot(operation: String, replacement: String) = GoWorkspaceResolver(GoQueryRunner { cwd, args ->
                if (goQueryCommandName(args) == operation) replacement else command(cwd, args)
            }, emptyList()) {}.resolve(setOf(empty))
            check(corruptSnapshot("list -m", "").status == GoResolutionStatus.FAILED)
            check(corruptSnapshot("list -deps", "[]").status == GoResolutionStatus.FAILED)
            Files.writeString(empty.resolve("main.go"), "package main\nfunc main() {}\n")
            val withPackage = emptySnapshot().contexts.getValue(empty)
            check(withPackage.mainPackages.containsKey("example.com/empty"))
            check(withPackage.mainPackageNames[empty] == setOf("main"))
            check(withPackage.mainTestPackages.isEmpty())
            Files.writeString(empty.resolve("main_test.go"), "package main\nimport \"testing\"\nfunc TestMainPackage(t *testing.T) {}\n")
            check(emptySnapshot().contexts.getValue(empty).mainTestPackages == setOf("example.com/empty"))
            Files.delete(empty.resolve("main_test.go"))
            Files.delete(empty.resolve("main.go"))
            check(emptySnapshot().status == GoResolutionStatus.RESOLVED && emptySnapshot().contexts.getValue(empty).mainPackages.isEmpty())
            val external = create(temp.resolve("external"), "example.com/lib", "package lib\nconst X = 1\n")
            val project = Files.createDirectories(temp.resolve("project"))
            val a = create(project.resolve("a"), "example.com/a", "package a\nimport \"example.com/lib\"\nvar _ = lib.X\n", "require example.com/lib v1.0.0\nreplace example.com/lib => ../../external\n")
            val b = create(project.resolve("b"), "example.com/b", "package b\nimport \"example.com/lib\"\nvar _ = lib.X\n", "require example.com/lib v1.1.0\nreplace example.com/lib => ../../external\n")
            fun resolve(overrides: Map<String, String> = emptyMap(), flags: List<String> = emptyList()): GoProjectSnapshot =
                GoWorkspaceResolver(GoQueryRunner { cwd, args -> command(cwd,args,overrides) }, flags) {}.resolve(discoverGoContexts(setOf(project), emptyList()) {})
            val independent = resolve()
            check(independent.status == GoResolutionStatus.RESOLVED) { independent.contexts.toString() }
            check(independent.contexts.size == 2)
            check(independent.contexts[a]?.dependencies?.single()?.module?.version == "v1.0.0")
            check(independent.contexts[b]?.dependencies?.single()?.module?.version == "v1.1.0")
            check(independent.contexts[a]?.dependencies?.single()?.root == external)
            check(independent.contexts[a]?.dependencies?.single()?.source == GoSourceKind.LOCAL)
            val library = "example.com/lib/main.go"
            check(GoCoverageSources(independent).resolve(library)?.file == external.resolve("main.go"))
            command(a, listOf("mod", "vendor")); command(b, listOf("mod", "vendor"))
            val vendored = resolve()
            check(vendored.status == GoResolutionStatus.RESOLVED) { vendored.contexts.toString() }
            check(vendored.contexts[a]?.dependencies?.single()?.root == a.resolve("vendor/example.com/lib"))
            check(vendored.contexts[b]?.dependencies?.single()?.source == GoSourceKind.VENDOR)
            check(!vendored.contexts.getValue(a).completeBuildList)
            check(vendored.contexts.getValue(a).vendorActive && vendored.contexts.getValue(b).vendorActive)
            check(GoCoverageSources(vendored).resolve(library) == null)
            check(GoCoverageSources(vendored).resolve(a.resolve("vendor/$library").toString())?.file == a.resolve("vendor/$library"))
            check(vendored.lspContextState() != independent.lspContextState())
            check(projectedRoots(vendored, null).count { it.vendored } == 2)
            val disabledVendor = a.resolve(".vendor-disabled")
            Files.move(a.resolve("vendor"), disabledVendor)
            val withoutVendor = resolve()
            check(withoutVendor.contexts.getValue(a).dependencies.single().root == external)
            check(withoutVendor.contexts.getValue(b).vendorActive)
            check(withoutVendor.lspContextState() != vendored.lspContextState())
            Files.move(disabledVendor, a.resolve("vendor"))
            check(resolve().lspContextState() == vendored.lspContextState())
            val forced = resolve(flags = listOf("-mod=mod"))
            check(forced.contexts[a]?.dependencies?.single()?.root == external)
            command(project, listOf("work", "init", "./a", "./b"), mapOf("GOWORK" to ""))
            val workFile = project.resolve("go.work")
            val active = mapOf("GOWORK" to workFile.toString())
            val workspace = resolve(active)
            check(workspace.status == GoResolutionStatus.RESOLVED) { workspace.contexts.toString() }
            check(workspace.contexts.size == 1 && workspace.contexts[workFile]?.members == setOf(a,b))
            check(workspace.contexts.getValue(workFile).workspaceUses.map { it.root }.toSet() == setOf(a,b))
            check(workspace.contexts.getValue(workFile).workspaceUses.all { it.diskPath.isNotEmpty() })
            val coverage = GoCoverageSources(workspace)
            check(coverage.resolve("example.com/b/main.go") == GoCoverageSource(b.resolve("main.go"), "example.com/b", b, workFile))
            check(coverage.resolve(library)?.file == external.resolve("main.go"))
            check(workspace.contexts[workFile]?.dependencies?.single()?.module?.version == "v1.1.0")
            command(project, listOf("work", "vendor"), active)
            val workspaceVendor = resolve(active)
            check(workspaceVendor.status == GoResolutionStatus.RESOLVED) { workspaceVendor.contexts.toString() }
            check(workspaceVendor.contexts[workFile]?.dependencies?.single()?.root == project.resolve("vendor/example.com/lib"))
            check(workspaceVendor.contexts[workFile]?.dependencies?.single()?.module?.version == "v1.1.0")
            check(workspaceVendor.contexts.getValue(workFile).vendorActive)
            check(GoCoverageSources(workspaceVendor).resolve(library)?.file == project.resolve("vendor/$library"))
            println("Go coverage replace and workspace vendor checks PASS")
            check(workspaceVendor.lspContextState() != workspace.lspContextState())
            check(projectedRoots(workspaceVendor, null).filter { it.vendored }.single().directory == project.resolve("vendor/example.com/lib"))
            check(workspaceVendor.contexts[workFile]?.vendorMetadata?.map { it.module.version }?.toSet() == setOf("v1.0.0", "v1.1.0"))
            check(resolve().contexts.size == 2) // GOWORK=off, module vendor remains independently active
            // A broken independent module does not erase the healthy context.
            Files.writeString(b.resolve("go.mod"), "not a manifest\n")
            val partial = resolve()
            check(partial.contexts[a]?.status == GoResolutionStatus.RESOLVED)
            check(partial.contexts[b]?.status == GoResolutionStatus.FAILED || partial.contexts[b]?.status == GoResolutionStatus.PARTIAL)
            println("Real local Go multi-module, replace, module vendor, workspace vendor and failure isolation checks PASS")
        } finally { temp.toFile().deleteRecursively() }
    }
}
