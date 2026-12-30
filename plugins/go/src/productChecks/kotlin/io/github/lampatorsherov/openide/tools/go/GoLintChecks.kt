package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException

object GoLintChecks {
    @JvmStatic fun main(args: Array<String>) {
        if (args.isNotEmpty()) return cli(args.single())
        defaults()
        coordinates()
        suggestions()
        val row = """{"FromLinter":"errcheck","Text":"test","Pos":{"Filename":"ф.go","Line":2}}"""
        val json = """{"Issues":[$row],"Report":{}}"""
        val limits = GoLintLimits()
        check(readGoLintIssues(json, 47, limits) {}.single().column == 0)
        check(readGoLintIssues(json.replace(row, ""), 0, limits) {}.isEmpty())
        for (bad in listOf("", "{}", json.dropLast(1), json + json, json.replace(row, ""),
            json.replace("2}", "-1}"), json.replace("2}", "2.1}"), json.replace("2}", "2,\"Line\":1}"),
            json.replace("test", "a".repeat(8193)), json.replace("\"Text\"", "\"Other\""))) {
            check(runCatching { readGoLintIssues(bad, 47, limits) {} }.exceptionOrNull() is GoLintFailure)
        }
        for (code in listOf(0, 1, 3, 5)) check(runCatching { readGoLintIssues(json, code, limits) {} }.isFailure)
        check(runCatching { readGoLintIssues(json, 47, limits.copy(issues = 0)) {} }.isFailure)
        check(runCatching { readGoLintIssues(json, 47, limits) { throw CancellationException() } }.exceptionOrNull() is CancellationException)
        check(runCatching { lintOutputs("--fix\n--output.json.path") }.isFailure)
        val probe = GoLintTool(Path.of("lint"), "", "golangci-lint has version v2.9.3 built with go1.27.5", emptyList())
        check(probe.release == "2.9.3" && probe.copy(version = "golangci-lint built with go1.27.5").release == "unknown")
        check(!GoLintOptions().active && !GoLintOptions(enabled = true).active)
        println("Go lint report integrity, limits and cancellation PASS")
    }

    private fun defaults() {
        val flags = setOf("enable-only", "concurrency")
        val base = GoLintOptions()
        val custom = base.copy(only = "errcheck,govet", concurrency = 2)
        check(lintFallback(base, emptySet(), null).isEmpty())
        check(lintFallback(custom, flags, null) == listOf("--enable-only=errcheck,govet", "--concurrency=2"))
        check(lintFallback(custom, emptySet(), Path.of(".golangci.yml")).isEmpty())
        check(lintFallback(base.copy(concurrency = 1), setOf("concurrency"), null) == listOf("--concurrency=1"))
        for (bad in listOf(custom.copy(concurrency = -1), custom.copy(concurrency = LINT_MAX_CPUS + 1),
            custom.copy(only = "govet,govet"), custom.copy(only = "--fix"), custom.copy(only = "govet,"),
            custom.copy(only = "govet\n--fix"), custom.copy(only = "a".repeat(129)))) {
            check(runCatching { lintFallback(bad, flags, null) }.exceptionOrNull() is GoLintFailure)
        }
        for (flag in flags) check(runCatching { lintFallback(custom, setOf(flag), null) }.isFailure)
        val json = """[{"name":"govet","fast":true},{"name":"errcheck"}]"""
        check(lintRuleNames(json) == listOf("errcheck", "govet"))
        for (bad in listOf("[]", "{}", "[", json + json, json.replace("govet", "errcheck"),
            json.replace("govet", "--fix"), """[{"name":"a","name":"b"}]""", """[{"name":4}]""",
            (0..1024).joinToString(",", "[", "]") { """{"name":"r$it"}""" })) {
            check(runCatching { lintRuleNames(bad) }.exceptionOrNull() is GoLintFailure)
        }
        println("B5.4 lint selection, CPU limits and file priority PASS")
    }

    private fun checkDefaults(tool: GoLintTool, sdk: GoInvocation, base: GoLintOptions, dir: Path, cfg: Path, file: Path) {
        val caps = lintCatalog(tool, sdk.environment) {}
        if (caps.names.isEmpty() || "concurrency" !in tool.runFlags) {
            println("B5.4 controls SKIP (unsupported CLI capabilities)")
            return
        }
        check(caps.names.containsAll(listOf("errcheck", "govet")))
        val source = Files.readString(file)
        val config = Files.readString(cfg)
        val custom = base.copy(only = "govet", concurrency = 2)
        val own = runGoLint(custom.copy(config = GoLintConfig.NONE), tool, sdk, dir) {}
        check(own.issues.isEmpty() && own.arguments.containsAll(listOf("--no-config", "--enable-only=govet",
            "--concurrency=2", "--fix=false")))
        for (opts in listOf(custom, custom.copy(config = GoLintConfig.FILE, file = cfg.toString()))) {
            val result = runGoLint(opts, tool, sdk, dir) {}
            check(Files.isSameFile(result.config!!, cfg) && result.issues.any { it.rule == "errcheck" })
            check(result.arguments.none { it.startsWith("--enable-only") || it.startsWith("--concurrency") })
        }
        if (caps.diff) {
            // Disposable fixture only. Never pass a user's source file to a formatting command.
            val diff = dir.resolve("preview.diff")
            val process = ProcessBuilder(tool.path.toString(), "fmt", "--diff", "--no-config", "--enable=gofmt", "bad.go")
                .directory(dir.toFile()).redirectOutput(diff.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
                .apply { environment().clear(); environment().putAll(sdk.environment) }.start()
            val code = goWaitBounded(process, java.time.Duration.ofSeconds(20), { false }) {}.exitCode
            check((code == 0 || code == 1) && Files.size(diff) in 1L..65536L && Files.readString(diff).contains("@@"))
        }
        check(Files.readString(file) == source && Files.readString(cfg) == config)
        println("B5.4 controls rules=${caps.names.size} only=govet CPUs=2 fileWins=true diff=${caps.diff} stdin=${caps.stdin}")
    }

    private fun suggestions() {
        val source = GoLintSource("package demo\r\n// Ж🚀 teh test\r\n".encodeToByteArray())
        val edit = """{"Pos":24,"End":27,"NewText":"dGhl"}"""
        val row = """{"FromLinter":"misspell","Text":"fixture","SourceLines":["// Ж🚀 teh test"],"Pos":{"Filename":"x.go","Offset":24,"Line":2,"Column":11},"SuggestedFixes":[{"TextEdits":[$edit]}]}"""
        fun report(value: String) = readGoLintIssues("""{"Issues":[$value],"Report":{}}""", 47, GoLintLimits()) {}
        val issue = report(row).single()
        val change = requireNotNull(source.change(issue))
        check(change.after == "// Ж🚀 the test" && source.text.substring(change.start, change.end) == "teh")
        check(source.change(issue.copy(edit = null)) == null && !GoLintOptions().onSave)
        for (bad in listOf(row.replace(edit, "$edit,$edit"), row.replace("dGhl", "???"), row.replace("dGhl", "/w=="),
            row.replace("dGhl", "Cg=="), row.replace("teh test", "old test"), row.replace("End\":27", "End\":99"),
            row.replace("End\":27", "End\":23"), row.replace("Pos\":24", "Pos\":25"),
            row.replace(edit, """{"Filename":"outside","Pos":24,"End":27,"NewText":"dGhl"}"""))) {
            val finding = report(bad).single()
            check(source.locate(finding) != null && source.change(finding) == null)
        }
        val many = report((1..10000).joinToString(",") { row.replace("fixture", "issue$it") })
        check(many.count { it.matches("issue10000") } == 1)
        check(many.all { source.change(it) == change })
        println("Go lint structured replacement guards and 10000 issues PASS")
    }

    private fun localSaveFixture(root: Path, tool: GoLintTool, sdk: GoInvocation, options: GoLintOptions) {
        val dir = Files.createDirectory(root.resolve("save"))
        val dep = Files.createDirectory(dir.resolve("local"))
        Files.writeString(dep.resolve("go.mod"), "module fixture.test/local\n\ngo 1.22\n")
        Files.writeString(dep.resolve("lib.go"), "package local\nconst Name = 1\n")
        Files.writeString(dir.resolve("go.mod"), "module fixture.test/save\n\ngo 1.22\nrequire fixture.test/local v0.0.0\nreplace fixture.test/local => ./local\n")
        Files.writeString(dir.resolve(".golangci.yml"), "version: \"2\"\nlinters:\n  default: none\n  enable: [misspell]\n")
        val src = "package sample\r\nimport \"fixture.test/local\"\r\nvar Name = local.Name\r\n// Ж🚀 teh test\r\n"
        val file = Files.writeString(dir.resolve("save.go"), src)
        val offline = sdk.copy(environment = sdk.environment + mapOf("GOWORK" to "off", "GOPROXY" to "off", "GOSUMDB" to "off"))
        val report = runGoLint(options, tool, offline, dir) {}
        val finding = report.issues.single()
        check(finding.rule == "misspell" && Files.readString(file) == src)
        val reference = root.resolve("spelling.json")
        val process = ProcessBuilder(tool.path.toString(), "run", "--path-mode=abs", "--output.json.path=$reference", ".")
            .directory(dir.toFile()).apply { environment().putAll(offline.environment) }
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        check(goWaitBounded(process, java.time.Duration.ofSeconds(90), { false }) {}.exitCode == 1)
        val raw = Files.readString(reference)
        val referenceIssue = com.google.gson.JsonParser.parseString(raw).asJsonObject.getAsJsonArray("Issues").single().asJsonObject
        val pos = referenceIssue.getAsJsonObject("Pos")
        check(referenceIssue["FromLinter"].asString == finding.rule && referenceIssue["Text"].asString == finding.message)
        check(Path.of(pos["Filename"].asString) == file && pos["Line"].asInt == finding.line &&
            pos["Column"].asInt == finding.column && pos["Offset"].asInt == finding.byteOffset)
        check(readGoLintIssues(raw, 47, GoLintLimits()) {} == report.issues)
        println("B5.2 local replace and independent JSON PASS")
        val source = GoLintSource(src.encodeToByteArray())
        val change = source.change(finding)
        if (change != null) {
            check(source.text.replaceRange(change.start, change.end, change.replacement) == source.text.replace("teh", "the"))
            Files.writeString(file, src.replace("teh", "the"))
            check(runGoLint(options, tool, offline, dir) {}.issues.isEmpty())
            println("Go lint offline local dependency, real suggestion and clean recheck PASS")
        } else println("Go lint offline local dependency PASS, structured suggestion SKIP (diagnostic only)")
    }

    private fun coordinates() {
        val input = "head\r\n\tЖ🚀 xyz\r\nend"
        val source = GoLintSource(input.encodeToByteArray())
        val issue = GoLintIssue("rule", "warning", "", "sample.go", 2, 9, byteOffset = 14)
        check(source.locate(issue) == GoLintLocation(10, 11, 1, 5, true))
        check(source.locate(issue.copy(column = 4, byteOffset = 9)) == GoLintLocation(7, 9, 1, 2, true))
        check(source.locate(issue.copy(column = 5, byteOffset = 10)) == null)
        check(source.locate(issue.copy(byteOffset = 13)) == null)
        check(source.locate(issue.copy(column = 0, to = 3)) == GoLintLocation(5, source.text.length, 1, 0, false))
        check(source.locate(issue.copy(to = 4)) == null)
        check(GoLintSource(("//line other.go:5\n" + input).encodeToByteArray()).locate(issue.copy(column = 0)) == null)
        val file = Path.of("dir space", "ф.go").toAbsolutePath()
        val sources = setOf(file)
        check(lintSourcePath(file.toString(), sources) == file)
        check(lintSourcePath("ф.go", sources) == null)
        check(lintSourcePath(file.parent.resolve("sub/../ф.go").toString(), sources) == null)
        check(lintSourcePath(file.parent.parent.resolve("ф.go").toString(), sources) == null)
        if (GoHost.current() == GoHost.WINDOWS && file.toString().getOrNull(1) == ':') {
            check(lintSourcePath(file.toString().replaceFirstChar { it.lowercase() }, sources) == file)
            check(lintSourcePath(file.toString().replaceFirstChar { it.uppercase() }, sources) == file)
        }
        println("Go lint byte offsets, ranges and source identity PASS")
    }

    private fun modules(root: Path, tool: GoLintTool, sdk: GoInvocation, options: GoLintOptions) {
        fun module(parent: Path, name: String, rule: String): Path {
            val dir = Files.createDirectory(parent.resolve(name))
            Files.writeString(dir.resolve("go.mod"), "module fixture.test/$rule\n\ngo 1.22\n")
            val settings = if (rule == "dupl") "  settings:\n    dupl:\n      threshold: 6\n" else ""
            Files.writeString(dir.resolve(".golangci.yml"), "version: \"2\"\nlinters:\n  default: none\n  enable: [$rule]\n$settings")
            return dir
        }
        val first = module(root, "one", "errcheck")
        val second = module(first, "sub module", "dupl")
        val broken = module(root, "empty", "govet")
        val work = Files.writeString(root.resolve("go.work"), "go 1.22\n\nuse (\n ./one\n \"./one/sub module\"\n ./empty\n)\n")
        val invocation = sdk.copy(environment = sdk.environment + ("GOWORK" to work.toString()))
        val src = "package sample\r\nimport \"os\"\r\nfunc G(){\r\n\t/*Ж🚀*/ os.Chdir(\".\")\r\n}\r\n"
        val pkg = Files.createDirectory(first.resolve("pkg"))
        val test = Files.writeString(pkg.resolve("issue_test.go"), src)
        Files.writeString(second.resolve("issue.go"), src)
        Files.writeString(second.resolve("file two.go"), src.replace("G()", "F()"))
        fun compare(dir: Path, module: Boolean): GoLintBatch {
            val target = GoLintTarget(dir, module)
            val files = lintInputs(target) {}
            val control = root.resolve("control.json")
            val proc = ProcessBuilder(tool.path.toString(), "run", "--output.json.path=$control", "--path-mode=abs",
                if (module) "./..." else ".").directory(dir.toFile()).apply {
                environment().putAll(invocation.environment)
            }.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val code = goWaitBounded(proc, java.time.Duration.ofSeconds(90), { false }) {}.exitCode
            val report = runGoLint(options, tool, invocation, dir, module = module) {}
            check(code == if (report.issues.isEmpty()) 0 else 1)
            val expected = readGoLintIssues(Files.readString(control), if (code == 0) 0 else 47, GoLintLimits()) {}
            check(report.issues.toSet() == expected.toSet() && report.workspace == work)
            check(report.config == report.module.resolve(".golangci.yml"))
            return lintBatch(target, report.copy(issues = report.issues + report.issues), files,
                mapOf(work to lintStamp(work), report.config to lintStamp(report.config))) {}
        }
        val a = compare(first, true)
        check(lintInputs(a.target) {}.keys == setOf(test))
        val item = a.rows.single()
        check(item.path == test && item.issue.rule == "errcheck" && item.issue.column == 21)
        check(item.location?.start == src.replace("\r\n", "\n").indexOf("(\".\")"))
        val failed = runCatching { runGoLint(options, tool, invocation, broken, module = true) {} }.exceptionOrNull()
        check(failed is GoLintFailure && !failed.unavailable && failed.message!!.contains("load"))
        val b = compare(second, true)
        check(b.rows.isNotEmpty() && b.rows.all { it.issue.rule == "dupl" && it.issue.column == 0 &&
            it.issue.to > it.issue.from && it.location?.exact == false })
        val store = GoLintResults()
        store.replace(a)
        store.replace(b)
        store.failed(GoLintTarget(broken, true))
        check(store.batches.none { it.stale })
        store.replace(compare(pkg, false))
        check(store.batches.flatMap { it.rows }.count { it.path == test } == 1)
        store.invalidate { it.affected(test) }
        check(store.batches.filterNot { it.stale } == listOf(b))
        Files.writeString(test, "package sample\n")
        store.replace(compare(first, true))
        check(store.batches.flatMap { it.rows } == b.rows)
        store.failed(b.target)
        check(store.batches.single { it.stale }.sources.isEmpty())
        store.invalidate { it.affected(work) }
        check(store.batches.all { it.stale })
        println("Go lint workspace, module CLI equivalence, test package, partial failure and scoped replacement PASS")
    }

    private fun cli(go: String) {
        val root = Files.createTempDirectory("Go lint checks ")
        try {
            val missing = root.resolve("missing-linter")
            val dummy = GoLintTool(missing, "absent", "", emptyList())
            val env = goProcessEnvironment(GoProjectConfiguration(), go)
            val sdk = GoInvocation(go, env, emptyList(), emptyList())
            check(runCatching { runGoLint(GoLintOptions(), dummy, sdk, root) { error("Disabled tool invoked") } }
                .exceptionOrNull().let { it is GoLintFailure && !it.unavailable })
            check(runCatching { probeGoLint(missing, env) {} }.exceptionOrNull().let { it is GoLintFailure && it.unavailable })
            println("Go lint disabled and unavailable PASS")
            val host = GoHost.current()
            val binary = System.getenv("GO_CHECK_GOLANGCI_LINT")?.let(Path::of) ?:
                goHostPathEntries(System.getenv("PATH"), host).map { it.resolve("golangci-lint" + host.executableSuffix) }
                    .firstOrNull(::goUsableExecutable)
            if (binary == null) {
                println("Go lint real CLI comparison SKIP (golangci-lint unavailable)")
                return
            }
            val tool = try { probeGoLint(binary, env) {} } catch (e: GoLintFailure) {
                if (e.message?.startsWith("Unsupported") != true) throw e
                println("Go lint real CLI comparison SKIP (unsupported CLI capabilities)")
                return
            }
            check("--output.text.path=" in tool.outputs)
            println("B5.2 lint=${tool.release} config-json=true run-json=true abs=true no-fix=true outputOverrides=${tool.outputs.size}")
            val options = GoLintOptions(enabled = true, verified = tool.identity)
            val dir = Files.createDirectory(root.resolve("nested"))
            Files.writeString(root.resolve("go.mod"), "module fixture.test/lint\n\ngo 1.22\n")
            val file = dir.resolve("bad.go")
            val src = "package nested\nimport \"os\"\nfunc Bad() { os.Chdir(\".\") }\n"
            Files.writeString(file, src)
            val cfg = Files.writeString(root.resolve(".golangci.yml"), "version: \"2\"\n")
            fun run(opts: GoLintOptions = options, invocation: GoInvocation = sdk, limits: GoLintLimits = GoLintLimits()) =
                runGoLint(opts, tool, invocation, dir, limits = limits) {}
            check(runCatching { run(options.copy(verified = "replaced")) }.exceptionOrNull().let { it is GoLintFailure && it.unavailable })
            val actual = run()
            check(Files.isSameFile(actual.config!!, cfg))
            checkDefaults(tool, sdk, options, dir, cfg, file)
            val independent = dir.resolve("control.json")
            val proc = ProcessBuilder(binary.toString(), "run", "--output.json.path=$independent", "--path-mode=abs", ".")
                .directory(dir.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            check(goWaitBounded(proc, java.time.Duration.ofSeconds(90), { false }) {}.exitCode == 1)
            val ref = com.google.gson.JsonParser.parseString(Files.readString(independent)).asJsonObject.getAsJsonArray("Issues")
            check(actual.issues.isNotEmpty() && actual.issues.map { listOf(it.rule, it.message, it.file, it.line, it.column) } ==
                ref.map { it.asJsonObject }.map {
                    val pos = it.getAsJsonObject("Pos")
                    listOf(it["FromLinter"].asString, it["Text"].asString, pos["Filename"].asString, pos["Line"].asInt, pos["Column"].asInt)
                })
            val sub = dir.resolve(".golangci.yaml")
            val output = "version: \"2\"\nissues:\n  fix: true\nformatters:\n  enable: [gofmt]\noutput:\n  formats:\n    text:\n      path: sentinel.txt\n    json:\n      path: control.json\n"
            Files.writeString(sub, output)
            val sentinel = Files.writeString(dir.resolve("sentinel.txt"), "untouched")
            val original = Files.readString(independent)
            check(Files.isSameFile(run().config!!, sub))
            check(Files.readString(sentinel) == "untouched" && Files.readString(independent) == original)
            check(Files.readString(sub) == output && Files.readString(file) == src)
            check(runCatching { run(limits = GoLintLimits(json = 64)) }.isFailure)
            Files.writeString(sub, "version: [")
            check(runCatching { run() }.exceptionOrNull() is GoLintFailure)
            check(run(options.copy(config = GoLintConfig.NONE)).config == null)
            val chosen = options.copy(config = GoLintConfig.FILE, file = cfg.toString())
            Files.writeString(file, src.trimEnd() + " //nolint:errcheck\n")
            check(run(chosen).issues.isEmpty())
            Files.writeString(file, "package nested\n")
            Files.writeString(dir.resolve("tag_test.go"), "//go:build checklint\n\n$src")
            check(run(chosen).issues.isEmpty())
            check(run(chosen, sdk.copy(packageFlags = listOf("-tags=checklint"))).issues.any { it.file.endsWith("tag_test.go") })
            Files.writeString(cfg, "version: \"2\"\nrun:\n  build-tags: [fromconfig]\n")
            Files.writeString(dir.resolve("extra.go"), "//go:build fromconfig\n\n" + src.replace("Bad()", "Extra()"))
            val tags = run(chosen, sdk.copy(packageFlags = listOf("-tags=checklint")))
            check(tags.issues.map { Path.of(it.file).fileName.toString() }.toSet() == setOf("tag_test.go", "extra.go"))
            Files.delete(sub)
            Files.delete(cfg)
            val home = Files.createDirectory(root.resolve("home"))
            val homeCfg = Files.writeString(home.resolve(".golangci.yml"), "version: \"2\"\n")
            val homeEnv = env + mapOf("HOME" to home.toString(), "USERPROFILE" to home.toString(),
                "GOCACHE" to root.resolve("cache").toString(), "GOWORK" to "off")
            val fromHome = run(invocation = sdk.copy(environment = homeEnv))
            check(Files.isSameFile(fromHome.config!!, homeCfg) && fromHome.issues.isEmpty())
            val workspace = Files.writeString(root.resolve("go.work"), "go 1.22\n\nuse .\n")
            val withWork = sdk.copy(environment = env + ("GOWORK" to workspace.toString()))
            check(run(options.copy(config = GoLintConfig.NONE), withWork).workspace == workspace)
            check(runCatching { run(options.copy(config = GoLintConfig.NONE), withWork,
                GoLintLimits(stream = 1, json = 1)) }.exceptionOrNull() is GoLintFailure)
            var calls = 0
            check(runCatching { runGoLint(chosen, tool, sdk, dir) { if (++calls == 3) throw CancellationException() } }
                .exceptionOrNull() is CancellationException)
            localSaveFixture(root, tool, sdk, options)
            modules(root, tool, sdk, options)
            println("Go lint real CLI comparison and file preservation PASS")
        } finally { check(root.toFile().deleteRecursively()) }
    }
}
