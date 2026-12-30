package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException

object GoGoplsSchemaChecks {
    private fun layers() {
        val raw = """  {"staticcheck":false, "analyses":{"S1002":true,"future":false},"other":"ok"}  """
        val app = GoAnalyzerDraft(raw)
        val local = GoAnalyzerDraft("")
        val rule = GoGoplsAnalyzer("S1002", false, "Compare booleans", "https://staticcheck.dev/docs/checks/#S1002")
        val second = rule.copy(name = "SA4000", default = true)
        val assign = rule.copy(name = "assign", url = "https://pkg.go.dev/golang.org/x/tools/go/analysis/passes/assign", default = true)
        check(local.resolve(rule, app) == GoAnalyzerRow(rule, null, true, "Application"))
        check(local.resolve(second, app) == GoAnalyzerRow(second, null, false, "Application · Staticcheck"))
        check(local.resolve(assign, app).enabled)
        check(local.editStaticcheck(true).contains("true"))
        check(local.resolve(second, app) == GoAnalyzerRow(second, null, true, "Project · Staticcheck"))
        local.edit("S1002", false)
        val row = local.resolve(rule, app)
        check(row == GoAnalyzerRow(rule, false, false, "Project"))
        check(row.summary() == "S1002  ·  Override  Off  ·  Effective  Off  ·  From  Project  ·  Source  Staticcheck")
        check(local.resolve(second, app).summary() ==
            "SA4000  ·  Override  Inherit  ·  Effective  On  ·  From  Project · Staticcheck  ·  Source  Staticcheck")
        check(row.matches("BOOLEANS", GoAnalyzerSource.STATICCHECK, GoAnalyzerState.DISABLED))
        check(row.matches("s10", null, GoAnalyzerState.OVERRIDDEN))
        check(!row.matches("", null, GoAnalyzerState.ENABLED))
        check(!row.matches("", GoAnalyzerSource.MODERNIZE, GoAnalyzerState.ALL))
        local.edit("S1002", null)
        check(!local.resolve(rule, app).matches("", null, GoAnalyzerState.OVERRIDDEN))
        check(local.editStaticcheck(null) == "")
        local.editStaticcheck(false)
        check(local.resolve(rule, app).enabled)
        val changed = JsonParser.parseString(app.editStaticcheck(null)).asJsonObject
        check(!changed.has("staticcheck") && !changed["analyses"].asJsonObject["future"].asBoolean && changed["other"].asString == "ok")
        check(app.resolve(second).origin == "Server" && app.resolve(second).enabled)
        check(app.editStaticcheck(false) == raw)
        check(runCatching { GoAnalyzerDraft("""{"staticcheck":"false"}""") }.isFailure)
        check(GoAnalyzerSource.fromUrl("https://staticcheck.dev.example.org/check") == GoAnalyzerSource.OTHER)
        check(GoAnalyzerSource.fromUrl("https://pkg.go.dev/golang.org/x/tools/go/analysis/passes/modernize#hdr-Analyzer_any") == GoAnalyzerSource.MODERNIZE)
        println("Go gopls analyzer inheritance, sources and state filters PASS")
    }

    private fun typed() {
        val good = goOptionsObject("""{"diagnosticsDelay":"1m0.25s","analysisProgressReporting":false,"diagnosticsTrigger":"Save","directoryFilters":["-gen","+gen/a"],"annotations":{"bounds":false}}""")
        checkGoOptions(good, false)
        for (bad in listOf("""{"diagnosticsDelay":"-1s"}""", """{"diagnosticsDelay":"9999999999h"}""",
            """{"diagnosticsDelay":1}""", """{"diagnosticsTrigger":"Always"}""", """{"memoryLimit":-1}""",
            """{"fileWatcher":"poll"}""", """{"codelenses":{"run_govulncheck":true}}""", """{"env":{}}""",
            """{"vulncheck":"Imports"}""", """{"annotations":{"nil":"false"}}""", """{"hints":true}""",
            """{"directoryFilters":["node"]}""", """{"staticcheck":true,"staticcheck":false}""")) {
            check(runCatching { checkGoOptions(goOptionsObject(bad), true) }.isFailure)
        }
        val local = goOptionsObject("""{"gofumpt":true,"hints":{"parameterNames":false}}""")
        checkGoOptions(local, true)
        check(runCatching { checkGoOptions(local, false) }.isFailure)
        val dir = Files.createTempDirectory("gopls-settings-")
        val target = dir.resolve("settings.json")
        try {
            exportGoOptions(target, goOptionJson.toJson(good))
            check(runCatching { exportGoOptions(target, "{}") }.isFailure)
            check(goOptionsObject(readGoOptions(target)) == good)
            Files.write(target, ByteArray(GO_OPTIONS_LIMIT + 1))
            check(runCatching { readGoOptions(target) }.isFailure)
        } finally { Files.deleteIfExists(target); Files.deleteIfExists(dir) }
        println("Go gopls typed options, policy and JSON exchange PASS")
    }

    private fun catalogOptions(schema: GoGoplsSchema) {
        val options = schema.optionRows().associateBy { it.id }
        var draft = goOptionsObject("")
        for ((key, input) in mapOf("diagnosticsTrigger" to "\"Save\"", "diagnosticsDelay" to "750ms",
            "annotations.escape" to "false", "annotations.nil" to "true", "analysisProgressReporting" to "false",
            "directoryFilters" to "-node_modules\n+node_modules/site", "memoryLimit" to "512",
            "hints.parameterNames" to "true", "codelenses.generate" to "false", "semanticTokenTypes" to """{"string":false}""")) {
            val row = options.getValue(key)
            draft = row.edit(draft, if (row.type == "map[string]bool") goOptionsObject(input) else row.parse(input))
        }
        checkGoOptions(draft, true, schema, importing = true)
        check(options.getValue("annotations.escape").edit(draft, null).getAsJsonObject("annotations").size() == 1)
        check(options.getValue("codelenses.run_govulncheck").reason != null)
        check(options.getValue("env").reason != null)
        for (input in listOf("""{"matcher":"unknown"}""", """{"bad":true}""", """{"annotations":{"bad":true}}"""))
            check(runCatching { checkGoOptions(goOptionsObject(input), true, schema, importing = true) }.isFailure)
    }

    @JvmStatic fun main(args: Array<String>) {
        if (args.isNotEmpty()) return cli()
        layers()
        typed()
        val sample = """{"Options":{"User":[{"Name":"analyses","Type":"map[string]bool","EnumKeys":null},
            {"Name":"mode","Type":"enum","Hierarchy":"ui","EnumValues":[{"Value":"x"}]}]},
            "Analyzers":[{"Name":"futureCheck","Default":false,"Doc":"description","URL":"link"},{"Name":"abc","Default":true}]}"""
        val schema = parseGoGoplsSchema(sample)
        check(schema.options.getValue("mode").values.single().value == "x")
        check(schema.analyzers.map { it.name } == listOf("abc", "futureCheck"))
        check(schema.analyzers.first().default && !schema.analyzers.last().default)
        for (invalid in listOf("{}", sample.dropLast(1), sample + "{}", sample.replace("futureCheck", "abc"),
            sample.replace("false", "\"false\""), sample.replace("map[string]bool", "bool"),
            sample.replace("false", "true,\"Default\":false"), sample.replace("mode", "analyses"))) {
            check(runCatching { parseGoGoplsSchema(invalid) }.isFailure)
        }
        val raw = """  {"analyses":{"old":true},"nested":{"n":[2,"Go"]},"staticcheck":false}  """
        val draft = GoAnalyzerDraft(raw)
        check(draft["old"] == true && draft["abc"] == null)
        val changed = JsonParser.parseString(draft.edit("abc", false)).asJsonObject
        check(!changed["staticcheck"].asBoolean && changed["nested"] == JsonParser.parseString(raw).asJsonObject["nested"])
        check(changed["analyses"].asJsonObject["old"].asBoolean && !changed["analyses"].asJsonObject["abc"].asBoolean)
        check(draft.edit("abc", null) == raw)
        check(!JsonParser.parseString(draft.edit("old", null)).asJsonObject.has("analyses"))
        check(GoAnalyzerDraft("""{"analyses":{"abc":true}}""").edit("abc", null).isEmpty())
        for (invalid in listOf("[", """{"analyses":true}""", """{"analyses":{"a":1}}""", """{"a":1,"a":2}""")) {
            check(runCatching { GoAnalyzerDraft(invalid) }.isFailure)
        }
        println("Go gopls schema and analyzer drafts PASS")
    }

    private fun cli() {
        val path = Path.of(requireNotNull(System.getenv("GO_CHECK_GOPLS")))
        val env = System.getenv()
        val snapshot = loadGoGoplsSchema(path, env, null) {}
        val catalog = snapshot.schema
        catalogOptions(catalog)
        check(catalog.options.keys.containsAll(listOf("staticcheck", "diagnosticsTrigger", "analyses", "hints")))
        check(catalog.hints.any { it.name == "parameterNames" } && catalog.lenses.any { it.name == "test" })
        val families = catalog.analyzers.associate { it.name to it.source }
        check(families["any"] == GoAnalyzerSource.MODERNIZE && families["assign"] == GoAnalyzerSource.GO)
        check(families["unusedparams"] == GoAnalyzerSource.GOPLS && families["S1002"] == GoAnalyzerSource.STATICCHECK)
        val keys = catalog.options.getValue("analyses").keys.associate { it.value.trim('"') to it.default.toBooleanStrict() }
        check(keys.isNotEmpty() && keys == catalog.analyzers.associate { it.name to it.default })
        check(catalog.analyzers.single { it.name == "assign" }.doc.isNotBlank())
        check(loadGoGoplsSchema(path, env, snapshot) {} === snapshot)
        check(loadGoGoplsSchema(path, env, snapshot.copy(stamp = snapshot.stamp.copy(size = 0))) {} !== snapshot)
        var calls = 0
        check(runCatching {
            loadGoGoplsSchema(path, env, null) { if (++calls == 2) throw CancellationException() }
        }.exceptionOrNull() is CancellationException)
        val missing = path.resolveSibling("missing-gopls-fixture")
        check(!Files.exists(missing) && runCatching { loadGoGoplsSchema(missing, env, snapshot) {} }.isFailure)
        println("Go gopls CLI schema, defaults, invalidation and cancellation PASS")
    }
}
