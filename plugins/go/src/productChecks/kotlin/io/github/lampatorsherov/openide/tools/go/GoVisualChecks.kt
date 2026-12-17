package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

object GoVisualChecks {
    @JvmStatic fun main(args: Array<String>) {
        check(goLexicalLiteralKind(listOf("constant.numeric.integer.go", "source.go")) == GoSemanticKind.NUMBER)
        check(goLexicalLiteralKind(listOf("constant.language.boolean.go", "source.go")) == GoSemanticKind.PREDECLARED_CONSTANT)
        check(goLexicalLiteralKind(listOf("constant.numeric.go", "source.python")) == null)
        check(goLexicalLiteralKind(listOf("constant.numeric.go", "source.go", "source.python")) == null)
        check(goLexicalLiteralKind(listOf("constant.numeric.go", "string.quoted.go", "source.go")) == null)
        check(goLexicalLiteralKind(listOf("variable.other.go", "source.go")) == null)
        check(goLexicalLiteralKind(listOf("constant.numeric.go", "invalid.illegal.go", "source.go")) == null)
        val many = (0..1078).toList()
        val pages = goObservationPage(many, 0, 100).count
        check(pages == 11 && (0 until pages).flatMap { goObservationPage(many, it, 100).items } == many)
        check(goObservationPage(many, 999, 100).index == 10)
        check(goObservationPage(emptyList<Int>(), -1, 100).items.isEmpty())

        fun path(vararg parts: String) = Path.of(System.getProperty("java.io.tmpdir"), "go-visual", *parts)
        val root = path("project")
        val ext = path("external")
        val labels = goContextLabels(listOf(root.resolve("a"), ext.resolve("a"), root.resolve("b"), root.resolve("go.work")))
        check(labels.getValue(root.resolve("b")) == "b")
        check(labels.getValue(root.resolve("go.work")) == "project/go.work")
        check(labels.values.toSet().size == labels.size)
        check(labels.getValue(root.resolve("a")) == goDisplayNativePath(root.resolve("a")))
        val anchors = listOf(GoPresentationAnchor(root, "", false), GoPresentationAnchor(ext, "example.org/lib@v1.0.0", true))
        val input = listOf(GoTargetPresentationInput("a", root.resolve("a/main.go"), 0, 3),
            GoTargetPresentationInput("b", root.resolve("b/main.go"), 5, 2),
            GoTargetPresentationInput("c", ext.resolve("main.go"), 2, 1),
            GoTargetPresentationInput("d", root.resolve("a/main.go"), 0, 3))
        val display = goTargetPresentations(input, anchors)
        check(display.map { it.label }.toSet().size == input.size)
        check("a/main.go:1:4" in display[0].label && "b/main.go:6:3" == display[1].label)
        check("example.org/lib@v1.0.0/main.go:3:2 [external]" == display[2].label)
        check(display[2].detail == goDisplayNativePath(ext.resolve("main.go")))
        check(goTargetPresentations(input.reversed(), anchors).reversed() == display)
        check(goDisplayText("тест\u202e\n\\foo") == "тест\\u202e\\u000a\\\\foo")
        if (root.fileSystem.separator == "/") check(goDisplayRelative(Path.of("a\\b.go")) == "a\\\\b.go")
        check(goLocalTargetPath("file:///tmp/a%5Cb.go", false) == "/tmp/a\\b.go")
        check(goLocalTargetPath("file://server/share/a%20b.go", true) == "//server/share/a b.go")
        check(goLocalTargetPath("file:////server/share/a.go", true) == "//server/share/a.go")
        check(goSameLocalTargetPath("file://server/share/a.go", "\\\\server\\share\\a.go", true))
        check(goLocalTargetPath("file://server/share/a.go", false) == null)
        check(goLocalTargetPath("file://user@server/share/a.go", true) == null)
        check(goLocalTargetPath("file:////./pipe/a.go", true) == null)
        check(goLocalTargetPath("file://server/C:/a.go", true) == null)
        check(listOf("a.go", "a_test.go", "go.mod", "go.sum", "go.work", "go.work.sum").map(::goFileIconKind) == GoFileIconKind.entries)
        check(goFileIconKind("not.go.txt") == null)
        val work = root.resolve("custom.work")
        val m1 = GoListedModule("example.org/a", "v1.0.0", ext.toString())
        val m2 = GoListedModule("example.org/b", "v1.2.0", ext.toString(), replacement = m1)
        fun binding(context: Path, source: GoSourceKind, module: GoListedModule, physical: Path, label: String, workspace: Path? = null) =
            GoProjectionBinding(context, source, module, GoDependencyRoot(label, physical, vendored = source == GoSourceKind.VENDOR), workspace)
        val a = binding(root.resolve("a"), GoSourceKind.CACHE, m1, ext, "example.org/a@v1.0.0")
        val b = binding(root.resolve("b"), GoSourceKind.LOCAL, m2, ext, "example.org/b@v1.2.0 => local")
        val v1 = binding(root.resolve("a"), GoSourceKind.VENDOR, m1, root.resolve("a/vendor/lib"), "example.org/a@v1.0.0 [vendor]")
        val v2 = binding(root.resolve("b"), GoSourceKind.VENDOR, m1, root.resolve("b/vendor/lib"), "example.org/a@v1.0.0 [vendor]")
        val v3 = binding(work, GoSourceKind.VENDOR, m1, root.resolve("vendor/lib"), "example.org/a@v1.0.0 [vendor]", work)
        val bindings = listOf(a,b,v1,v2,v3)
        val libs = goLibraryPresentations(bindings)
        check(libs.size == 4 && libs.map { it.label }.toSet().size == 4)
        check(libs.single { it.root.directory == ext }.bindings == setOf(a,b))
        check(libs.single { it.root.directory == ext }.source == GoSourceKind.LOCAL)
        check(libs.any { "[vendor: workspace]" in it.label })
        check(libs.any { "[vendor: a]" in it.label } && libs.any { "[vendor: b]" in it.label })
        check(goLibraryPresentations(bindings.reversed()) == libs)
        val before = libs.associateBy { it.root.directory }
        val renamed = libs.map { it.copy(root = it.root.copy(label = it.label + "!")) }.associateBy { it.root.directory }
        check(goProjectionChange(before, renamed) == GoProjectionChange.PRESENTATION)
        check(goProjectionChange(before, before) == GoProjectionChange.NONE)
        check(goProjectionChange(before, emptyMap()) == GoProjectionChange.PHYSICAL)
        val canary = "secret-user:secret-password@proxy.invalid/?token=secret-token"
        val raw = "go: go.mod requires go >= 1.27.2 (running go 1.23.2; GOTOOLCHAIN=local)\n" +
            "Get https://$canary: 403 Forbidden\n" + "Get https://$canary: x509: certificate signed by unknown authority"
        val extra = goExtractQueryDiagnostics(root, GoQueryOperation.MODULE_LIST,
            "go: invalid proxy URL https://secret-canary.example; network is unreachable\ngo: cannot load module reading x/go.mod: no such file or directory", 1)
        check(extra.any { it.parameters.subtype == GoCauseSubtype.PROXY_INVALID })
        check(extra.any { it.parameters.subtype == GoCauseSubtype.NETWORK_UNREACHABLE })
        check(extra.any { it.parameters.subtype == GoCauseSubtype.WORKSPACE_MANIFEST })
        check("secret-canary" !in extra.toString())
        val facts = goExtractQueryDiagnostics(root, GoQueryOperation.MODULE_LIST, raw, 1)
        check(facts.map { it.cause }.toSet() == setOf(GoQueryCause.TOOLCHAIN, GoQueryCause.ACCESS, GoQueryCause.TLS))
        check(facts.any { it.parameters.requiredGo == "1.27.2" && it.parameters.runningGo == "1.23.2" && it.parameters.localToolchain })
        val collector = GoDiagnosticCollector()
        for (f in facts) { collector.record(work, f); collector.record(work, f.copy(directory = ext, operation = GoQueryOperation.PACKAGE_LIST)) }
        collector.record(root, facts.first())
        collector.record(work, facts.first().copy(parameters = GoCauseParameters(requiredGo = "1.28.0")))
        collector.record(work, GoQueryDiagnostic(root, GoQueryOperation.ENV, GoQueryCause.UNKNOWN, 1))
        collector.record(work, GoQueryDiagnostic(root, GoQueryOperation.ENV, GoQueryCause.UNKNOWN, 2))
        val report = collector.report()
        check(report.groups.size == 7 && report.groups.sumOf { it.occurrences.size } == 10)
        check(report.summary.length <= 500 && "5 more cause groups" in report.summary)
        for (secret in listOf("secret-user", "secret-password", "secret-token", "proxy.invalid")) check(secret !in report.toString() && secret !in report.summary)
        // R28 D26-03: versions, HTTP status, TLS subtype and unresolved
        // operation are independent keys, not only broad cause labels.
        val distinctDiagnostics = listOf(
            "go: go.mod requires go >= 1.27.2 (running go 1.23.2; GOTOOLCHAIN=local)",
            "go: go.mod requires go >= 1.28.0 (running go 1.23.2; GOTOOLCHAIN=local)",
            "go: go.mod requires go >= 1.27.2 (running go 1.26.0; GOTOOLCHAIN=local)",
            "401 Unauthorized", "403 Forbidden", "407 Proxy Authentication Required", "404 Not Found", "503 Service Unavailable",
            "x509: certificate signed by unknown authority", "x509: certificate has expired", "x509: certificate is not valid for host"
        ).map { goExtractQueryDiagnostics(root, GoQueryOperation.MODULE_LIST, it, 1).single() } +
            listOf(GoQueryDiagnostic(root, GoQueryOperation.ENV, GoQueryCause.UNKNOWN, 1),
                GoQueryDiagnostic(root, GoQueryOperation.PACKAGE_LIST, GoQueryCause.UNKNOWN, 1))
        fun collectDistinct(items: List<GoQueryDiagnostic>): GoDiagnosticReport = GoDiagnosticCollector().apply {
            items.forEach { record(work, it) }
        }.report()
        val distinctReport = collectDistinct(distinctDiagnostics)
        check(distinctReport.groups.size == distinctDiagnostics.size)
        check(distinctReport.groups.all { it.occurrences.size == 1 })
        check(distinctReport == collectDistinct(distinctDiagnostics.reversed()))
        check(distinctReport.groups.count { it.key.cause == GoQueryCause.TOOLCHAIN } == 3)
        check(distinctReport.groups.count { it.key.cause == GoQueryCause.TLS } == 3)
        println("R28 D26-03 diagnostic grouping and deterministic ordering PASS")
        val bounded = GoDiagnosticCollector()
        repeat(300) { i -> bounded.record(root, GoQueryDiagnostic(root.resolve("$i"), GoQueryOperation.OTHER, GoQueryCause.UNKNOWN)) }
        check(bounded.report().groups.size == 256 && bounded.report().omitted == 44)
        repeat(1000) { bounded.record(root, GoQueryDiagnostic(root.resolve("0"), GoQueryOperation.OTHER, GoQueryCause.UNKNOWN)) }
        check(bounded.report().groups.sumOf { it.occurrences.size } == 1024 && bounded.report().omitted == 276)
        val expected = "go: can't compute 'all' using the vendor directory\n\t(Use -mod=mod or -mod=readonly to bypass.)\n"
        val cmd = listOf("list", "-m", "-json", "all")
        check(goExpectedVendorFallback(cmd, expected, true))
        check(!goExpectedVendorFallback(cmd, expected, false))
        check(!goExpectedVendorFallback(cmd, expected + "other failure", true))
        check(!goExpectedVendorFallback(listOf("list", "-deps", "all"), expected, true))
        val policy = GoResolutionNoticePolicy()
        val key = GoResolutionNoticeKey("PARTIAL", report, mapOf(root to "PARTIAL"))
        check(policy.update(key, false, false) == GoNoticeDecision.WARN)
        check(policy.update(key, false, false) == GoNoticeDecision.KEEP)
        check(policy.update(key, false, true) == GoNoticeDecision.WARN)
        check(policy.update(key.copy(scopes = mapOf(root to "RESOLVED")), false, false) == GoNoticeDecision.WARN)
        check(policy.update(key, true, false) == GoNoticeDecision.EXPIRE)
        check(policy.update(key, true, false) == GoNoticeDecision.KEEP)
        check(policy.update(key, true, true) == GoNoticeDecision.SUCCESS)
        policy.clear()
        check(policy.update(key, false, false) == GoNoticeDecision.WARN)
        println("Go visual target, physical/logical projection, diagnostic grouping/budgets and notice policy checks PASS")
        val loader = GoVisualChecks::class.java.classLoader
        val parser = DocumentBuilderFactory.newInstance().apply { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }.newDocumentBuilder()
        fun xml(name: String) = checkNotNull(loader.getResourceAsStream(name)) { name }.use { parser.parse(it) }
        val plugin = xml("META-INF/plugin.xml")
        val icons = listOf("goFile", "goTestFile", "goModule", "goSum", "goWorkspace", "goWorkspaceSum", "goProject", "goSdk", "goDependency", "goVendor", "goLocalReplace", "goBuild", "goTest", "goTool")
        for (name in icons) for (suffix in listOf("", "_dark")) check(xml("icons/$name$suffix.svg").documentElement.tagName == "svg")
        val schemes = plugin.getElementsByTagName("additionalTextAttributes")
        check(schemes.length == 2)
        for (i in 0 until schemes.length) {
            val scheme = schemes.item(i) as Element
            val defaults = xml(scheme.getAttribute("file")).documentElement
            val keys = defaults.getElementsByTagName("option")
            val names = (0 until keys.length).map { (keys.item(it) as Element).getAttribute("name") }
            check(names.count { it == "FONT_TYPE" } == 6)
            check((0 until keys.length).map { keys.item(it) as Element }.filter { it.getAttribute("name") == "FONT_TYPE" }.all { it.getAttribute("value") == "0" })
            check("OPENIDE_GO_CONSTANT" in names && "OPENIDE_GO_VARIABLE" in names)
        }
        println("Go visual resource registration and plain semantic defaults checks PASS")
    }
}
