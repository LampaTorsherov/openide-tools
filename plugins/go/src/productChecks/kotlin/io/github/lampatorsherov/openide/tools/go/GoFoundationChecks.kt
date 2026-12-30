package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

/** Host filesystem and configuration contracts. No target SDK or Go download required. */
object GoFoundationChecks {
    private fun nativeDescriptors(dir: Path, host: GoHost) {
        val windows = host == GoHost.WINDOWS
        val project = Files.createDirectory(dir.resolve("Проект #1 %"))
        val descriptor = Files.writeString(project.resolve("Case.ipr"), "project")
        val alternate = project.resolve("case.ipr")
        val caseSensitive = !Files.exists(alternate)
        if (caseSensitive) Files.copy(descriptor, alternate)
        val copy = Files.copy(descriptor, Files.createDirectory(dir.resolve("Копия")).resolve("Case.ipr"))
        val original = requireNotNull(goLocalProjectIdentityPath(descriptor))
        check(goLocalProjectIdentityPath(project.resolve("./unused/../Case.ipr")) == original)
        check(goLocalProjectIdentityPath(copy) != original && !Files.isSameFile(copy, descriptor))
        val uri = descriptor.toUri().toASCIIString()
        check(Path.of(requireNotNull(goLocalTargetPath(uri, windows))) == descriptor)
        check(goSameLocalTargetPath(uri, descriptor.toString(), windows))
        check(!goSameLocalTargetPath(uri, copy.toString(), windows))
        if (windows) check(goSameLocalTargetPath(requireNotNull(goCanonicalWindowsPathUri(descriptor.toString())), descriptor.toString(), true))
        if (caseSensitive) check(goLocalProjectIdentityPath(alternate) != original)
        else check(Files.isSameFile(descriptor, alternate))
        for (foreign in listOf("ssh://host/project.ipr", "vscode-remote://host/project.ipr", "jar:$uri!/Case.ipr", "$uri#fragment", "$uri?query"))
            check(!goSameLocalTargetPath(foreign, descriptor.toString(), windows) { _, _ -> error("foreign lookup") })
        java.nio.file.FileSystems.newFileSystem(dir.resolve("provider.zip"), mapOf("create" to "true")).use { fs ->
            check(goLocalProjectIdentityPath(fs.getPath("/Case.ipr")) == null)
        }
        val link = dir.resolve("Alias")
        val linked = try { Files.createSymbolicLink(link, project); true }
            catch (e: java.io.IOException) { if (!windows) throw e else false }
            catch (_: UnsupportedOperationException) { false }
        if (linked) try {
            val alias = link.resolve("Case.ipr")
            check(Files.isSameFile(alias, descriptor) && goLocalProjectIdentityPath(alias) != original)
            check(goSameLocalTargetPath(uri, alias.toString(), windows) { x, y -> Files.isSameFile(Path.of(x), Path.of(y)) })
        } finally { Files.delete(link) }
        val moved = Files.move(project, dir.resolve("Перенос")).resolve("Case.ipr")
        check(!Files.exists(descriptor) && Files.readString(moved) == "project" && goLocalProjectIdentityPath(moved) != original)
        val defaults = mapOf("HOME" to dir.toString(), "APPDATA" to dir.toString())
        check(goEnvFileLocation(host, (defaults + ("GOENV" to ""))::get) == goEnvFileLocation(host, defaults::get))
        check(goEnvFileLocation(host, (defaults + ("GOENV" to "off"))::get) == null)
        check(goHostPathEntries(host.pathSeparator.toString(), host).isEmpty())
        println("B3.5 host=$host caseSensitive=$caseSensitive symlink=$linked UNC=lexical")
        println("B3.5 native paths, providers and environment PASS")
    }

    @JvmStatic fun main(args: Array<String>) {
        val host = GoHost.current()
        for (valid in listOf("auto", "path", "local", "local+auto", "local+path", "go1.27.5", "go1.27rc1+path", "go1.27.5-custom+auto"))
            check(goToolchainPolicyValid(valid)) { valid }
        for (invalid in listOf("", "inherit", "go1.027.5", "go1.27.5+wrong", "go1.27.5+auto+path", "../go1.27", "go1.27.5-", "go1.27.5 "))
            check(!goToolchainPolicyValid(invalid)) { invalid }
        check(goEnvironmentEdits(mapOf("EMPTY" to "", "VALUE" to "secret"), listOf("UNSET"), host) { true } ==
            mapOf("EMPTY" to "", "VALUE" to "secret", "UNSET" to null))
        check(runCatching { goEnvironmentEdits(mapOf("X" to ""), listOf("X"), host) { true } }.isFailure)
        check(runCatching { goEnvironmentEdits(mapOf("Path" to ""), listOf("PATH"), GoHost.WINDOWS) { true } }.isFailure)
        check(runCatching { goEnvironmentEdits(mapOf("OWNED" to ""), emptyList(), host) { false } }.isFailure)
        check(goEnvironmentRows(listOf("EMPTY" to "", "UNSET" to null, "SPACE" to " x "), host) { true } ==
            mapOf("EMPTY" to "", "UNSET" to null, "SPACE" to " x "))
        check(runCatching { goEnvironmentRows(listOf("X" to "a", "X" to "b"), host) { true } }.isFailure)
        check(runCatching { goEnvironmentRows(listOf("Path" to "a", "PATH" to null), GoHost.WINDOWS) { true } }.isFailure)
        check(goCommitObservation("A", "B", "A") == "unchanged")
        check(goCommitObservation("A", "B", "B") == "requested")
        check(goCommitObservation("A", "B", "C") == "other")
        val owners = setOf("A", "B")
        val priorRoots = setOf("A1", "B1")
        val nextRoots = setOf("A2", "B2")
        check(goCanRetryRoots(owners, priorRoots, nextRoots, setOf("A2", "B1")) { it.take(1) })
        check(!goCanRetryRoots(owners, priorRoots, nextRoots, setOf("A2", "B3")) { it.take(1) })
        check(goCanRetryRoots(owners, priorRoots, emptySet(), setOf("A1")) { it.take(1) })
        val dir = Files.createTempDirectory("go-foundation-")
        try {
            fun launcher(name: String): Path {
                val root = Files.createDirectories(dir.resolve(name))
                Files.createDirectories(root.resolve("src"))
                val bin = Files.createDirectories(root.resolve("bin"))
                return Files.createFile(bin.resolve("go${host.executableSuffix}")).also { it.toFile().setExecutable(true) }
            }
            if (args.isEmpty()) nativeDescriptors(dir, host)
            val a = launcher("SDK с пробелами")
            val b = launcher("Other SDK")
            val hidden = launcher("Not discovered")
            val path = a.parent.toString() + host.pathSeparator + a.parent
            check(goSdkLaunchers(mapOf("PATH" to path, "GOROOT" to b.parent.parent.toString())) == listOf(a, b))
            check(goSdkLaunchers(mapOf("PATH" to "", "GOPATH" to hidden.parent.parent.toString(),
                "GOBIN" to hidden.parent.toString(), "GOMODCACHE" to hidden.parent.parent.toString(),
                "GOTOOLCHAIN" to "go1.27.5", "GOENV" to dir.resolve("env").toString())).isEmpty())
            val tried = mutableListOf<Path>()
            fun validate(candidate: Path): GoSdkValidation {
                tried.add(candidate)
                return if (candidate == b) GoSdkValidation(b.parent.parent) else GoSdkValidation(null, GoSdkValidationFailure.NONZERO_EXIT)
            }
            check(chooseValidatedGoLauncher("", listOf(a, b, hidden), ::validate) == b && tried == listOf(a, b))
            tried.clear()
            check(chooseValidatedGoLauncher(a.toString(), listOf(b), ::validate) == null && tried == listOf(a))
            check(!goSdkRootConflict(a, a.parent.parent.toString(), host.executableSuffix))
            check(goSdkRootConflict(a, b.parent.parent.toString(), host.executableSuffix))
            check(goSdkRootConflict(a, "relative", host.executableSuffix))
            check(goSameHostFile(a, a.parent.resolve("../bin").resolve(a.fileName)))
            check(!goSameHostFile(a, b))
            check(goSdkFileStamp(a) != null && goSdkFileStamp(dir.resolve("missing")) == null)
            check(goLocalProjectIdentityPath(dir.resolve("a/../project.ipr")) == goLocalProjectIdentityPath(dir.resolve("project.ipr")))
            check(goSdkLaunchers(mapOf("GOROOT" to b.parent.parent.toString())) == listOf(b))
            check(goAbsoluteHostPath("relative/go") == null)
            check(goAbsoluteHostPath(a.toString()) == a)
            check(Path.of(a.toUri()) == a)
            check(goLocalProjectIdentity(null) == null && goLocalProjectIdentity("relative") == null)
            check(goLocalProjectIdentity(a.toString()) != goLocalProjectIdentity(b.toString()))
            if (host != GoHost.WINDOWS) {
                val literal = Files.createFile(dir.resolve("a\\b.go"))
                check(goAbsoluteHostPath(literal.toString()) == literal)
                check(Path.of(literal.toUri()) == literal)
                check(goSameLocalTargetPath(literal.toUri().toASCIIString(), literal.toString(), false))
                check(goLocalProjectIdentity(literal.toString()) != goLocalProjectIdentity(dir.resolve("a/b.go").toString()))
                val link = dir.resolve("SDK alias")
                if (runCatching { Files.createSymbolicLink(link, a.parent.parent) }.isSuccess) {
                    check(goAbsoluteHostPath(link.toString()) == link)
                    check(goSdkLaunchers(mapOf("PATH" to a.parent.toString() + host.pathSeparator + link.resolve("bin"))) == listOf(a))
                }
            } else {
                // Lexical URI/UNC only; no connection to a real share in this check.
                val unc = Path.of("\\\\server\\share\\a b.go")
                check(goAbsoluteHostPath(unc.toString()) == unc)
                check(goSameLocalTargetPath("file://server/share/a%20b.go", unc.toString(), true))
                check(!goSameLocalTargetPath("file://other/share/a%20b.go", unc.toString(), true))
                check(Path.of(java.net.URI("file://server/share/a%20b.go")) == unc)
            }
            fun location(h: GoHost, env: Map<String, String>) = goEnvFileLocation(h, env::get)
            check(location(GoHost.WINDOWS, mapOf("APPDATA" to "C:/Users/Test/AppData/Roaming")) == "C:/Users/Test/AppData/Roaming/go/env")
            check(location(GoHost.MACOS, mapOf("HOME" to "/Users/Test", "XDG_CONFIG_HOME" to "/ignored")) == "/Users/Test/Library/Application Support/go/env")
            check(location(GoHost.UNIX, mapOf("HOME" to "/home/test")) == "/home/test/.config/go/env")
            check(location(GoHost.UNIX, mapOf("XDG_CONFIG_HOME" to "/config")) == "/config/go/env")
            check(location(GoHost.UNIX, mapOf("GOENV" to "off", "HOME" to "/home/test")) == null)
            check(location(GoHost.UNIX, mapOf("GOENV" to "relative/env", "HOME" to "/home/test")) == "relative/env")
            check(location(GoHost.MACOS, emptyMap()) == null)
            val defaults = GoConfigurationLayer(mapOf("Path" to "default", "DROP" to "x"), "auto")
            val local = GoConfigurationLayer(mapOf("PATH" to "local", "DROP" to null, "EMPTY" to ""), "inherit")
            val config = resolveGoConfiguration(a.toString(), defaults, GoConfigurationLayer(), local, windows = true)
            check(config.environment == mapOf("PATH" to "local", "DROP" to null, "EMPTY" to "") && config.toolchain == null)
            val inherited = mapOf("Path" to "parent", "Drop" to "parent", "GOTOOLCHAIN" to "auto", "GOPROXY" to "https://private.invalid")
            val origins = goInvocationInputs(config, inherited, mapOf("PaTh" to "run", "GOPROXY" to null), GoHost.WINDOWS)
            check(origins["PATH"]?.origin == GoEnvironmentOrigin.LAUNCHER)
            check(origins["DROP"] == GoEnvironmentInput(GoEnvironmentOrigin.PROJECT_LOCAL, true))
            check(origins["EMPTY"] == GoEnvironmentInput(GoEnvironmentOrigin.PROJECT_LOCAL))
            check(origins["GOPROXY"] == GoEnvironmentInput(GoEnvironmentOrigin.RUN, true))
            check(origins["GOTOOLCHAIN"]?.origin == GoEnvironmentOrigin.PARENT)
            check("private.invalid" !in origins.toString())
            check(goRunStorageMayRemove(false, "owner/rev", "owner/rev"))
            check(!goRunStorageMayRemove(true, "owner/rev", "owner/rev"))
            check(!goRunStorageMayRemove(false, "owner/rev", "owner/newrev"))
            check(!goRunStorageMayRemove(false, "", ""))
            val child = goProcessEnvironment(config, null, mapOf("pAtH" to "run", "arbitrary-key" to "ok"), inherited, windows = true)
            check(child["PATH"] == "run" && "DROP" !in child && child["EMPTY"] == "" && child["ARBITRARY-KEY"] == "ok")
            check(child["GOTOOLCHAIN"] == "auto" && child["GOPROXY"] == inherited["GOPROXY"])
            check(runCatching { goProcessEnvironment(config, null, mapOf("path" to "x", "PATH" to "y"), inherited, windows = true) }.isFailure)
            check(runCatching { goProcessEnvironment(config, null, mapOf("INVALID=KEY" to "x"), inherited) }.isFailure)
            check(runCatching { goProcessEnvironment(config, null, mapOf("OK" to "a\u0000b"), inherited) }.isFailure)
            val posix = resolveGoConfiguration("", defaults, GoConfigurationLayer(), local, windows = false)
            check(posix.environment["Path"] == "default" && posix.environment["PATH"] == "local")
            val actualParent = a.parent.toString()
            val originalPath = "relative${host.pathSeparator}${host.pathSeparator}/other"
            val prefixed = goProcessEnvironment(GoProjectConfiguration(), a.toString(), inherited = mapOf("PATH" to originalPath))
            check(prefixed["PATH"] == "$actualParent${host.pathSeparator}$originalPath")
            val flags = GoProjectConfiguration(resolutionFlags = listOf("-tags=integration", "-modfile=other.mod"),
                dependencyMode = GoDependencyMode.READONLY, buildFlags = listOf("-ldflags=-s"))
            val invocation = GoInvocation(a.toString(), emptyMap(), flags.packageFlags, flags.buildFlags)
            check(invocation.flags(GoCommandIntent.MODULE_LIST) == listOf("-modfile=other.mod", "-mod=readonly"))
            check(invocation.flags(GoCommandIntent.PACKAGE_LIST) == flags.packageFlags)
            check(invocation.flags(GoCommandIntent.LSP) == flags.packageFlags)
            check(invocation.flags(GoCommandIntent.BUILD) == flags.packageFlags + flags.buildFlags)
            val command = invocation.command(GoCommandIntent.TOOL, dir, listOf("run", "", "a b"), a.parent)
            check(command.intent == GoCommandIntent.TOOL && command.cwd == dir && command.context == a.parent)
            check(command.argv == listOf(a.toString(), "run", "", "a b"))
            check(runCatching { GoProjectConfiguration(resolutionFlags = listOf("-tags=a", "-tags=b")) }.isFailure)
            check(runCatching { GoProjectConfiguration(buildFlags = listOf("--mod=mod")) }.isFailure)
            check(runCatching { GoProjectConfiguration(buildFlags = listOf("-tags=x")) }.isFailure)
            check(runCatching { GoProjectConfiguration(resolutionFlags = listOf("-race"), buildFlags = listOf("-race")) }.isFailure)
            for (intent in listOf(GoCommandIntent.ENV, GoCommandIntent.WORK_EDIT, GoCommandIntent.TOOL)) check(invocation.flags(intent).isEmpty())
            val build = goConfigurationDiff(flags, flags.copy(buildFlags = emptyList()), true, true)
            check(build.build && !build.needsResolution && !build.autoSync)
            check(goConfigurationDiff(flags, flags.copy(selection = b.toString()), true, true).launcher)
            check(goConfigurationDiff(flags, flags.copy(excludedRoots = listOf("tmp")), true, true).resolution)
            check(goConfigurationDiff(flags, flags, true, false).autoSync)
            check(!goConfigurationDiff(flags, flags, true, true).needsResolution)
            val semantic = goConfigurationDiff(flags, flags, true, true, semanticChanged = true)
            check(semantic.semantic && !semantic.needsResolution)
            check(validateGoSdkLauncher(dir.resolve("missing")).failure == GoSdkValidationFailure.INVALID_LAYOUT)
            check(validateGoSdkLauncher(a).failure != null) // executable-shaped fixture is not Go
            val root = GoDependencyRoot("example.com/a@v1", a.parent)
            val binding = GoProjectionBinding(dir.resolve("m1"), GoSourceKind.CACHE, GoListedModule("example.com/a", "v1", ""), root)
            val other = binding.copy(context = dir.resolve("m2"), module = GoListedModule("example.com/b", "v2", ""))
            val one = GoProjectionIdentity.of(listOf(binding))
            val two = GoProjectionIdentity.of(listOf(binding, other))
            check(one != two && one.samePhysicalRoots(two) && two.bindings.getValue(a.parent).size == 2)
            check(!two.samePhysicalRoots(GoProjectionIdentity.of(listOf(binding, other.copy(root = root.copy(directory = b.parent))))))
            val diagnostic = goExtractQueryDiagnostics(dir, goQueryOperation(listOf("list", "-deps")), "401 Unauthorized https://user:secret@example.invalid", 1).single()
            check(diagnostic.operation == GoQueryOperation.PACKAGE_LIST && diagnostic.cause == GoQueryCause.ACCESS && diagnostic.exitCode == 1)
            check("secret" !in diagnostic.toString())
            println("Go Foundation filesystem/environment/invocation/projection/diagnostic checks PASS")
        } finally { dir.toFile().deleteRecursively() }
        if (args.isNotEmpty()) {
            val executable = Path.of(args.single())
            val validation = validateGoSdkLauncher(executable, System.getenv() + mapOf("GOTOOLCHAIN" to "go1.999.999+auto"))
            check(validation.failure == null && validation.home != null) { "Installed local Go validation failed: ${validation.failure}" }
            check(validateLocalVersionCommand(executable, System.getenv()) { it.startsWith("go version go") } == null)
            check(validateLocalVersionCommand(executable, System.getenv()) { it.startsWith("golang.org/x/tools/gopls") } == GoSdkValidationFailure.INVALID_VERSION)
            println("Go Foundation real local SDK and explicit tool validation PASS")
            GoEnvLocationChecks.verify(executable)
        }
    }
}
