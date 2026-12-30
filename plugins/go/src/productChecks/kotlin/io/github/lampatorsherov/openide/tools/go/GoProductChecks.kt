package io.github.lampatorsherov.openide.tools.go

/** Runs without an IDE project, via Gradle goProductChecks. */
object GoProductChecks {
    @JvmStatic fun main(args: Array<String>) {
        GoIndentChecks.main(emptyArray())
        GoRefactoringChecks.run()
        GoAuditPureChecks.main(emptyArray())
        GoAuditRegressionChecks.main(emptyArray())
        GoDecorationChecks.main(emptyArray())
        GoSdkHomeChecks.main(emptyArray())
        GoFoundationChecks.main(emptyArray())
        GoChoiceFieldChecks.main(emptyArray())
        GoRunUiChecks.main(emptyArray())
        GoSettingsUiChecks.main(emptyArray())
        GoGoplsSchemaChecks.main(emptyArray())
        GoLintChecks.main(emptyArray())
        GoDelveChecks.main(emptyArray())
        GoDapChecks.main(emptyArray())
        GoVisualChecks.main(emptyArray())
        GoExecutionChecks.main(emptyArray())
        GoExecutionDxChecks.main(emptyArray())
        GoModuleActionChecks.main(emptyArray())
        GoLifecycleChecks.main(emptyArray())
        GoLibraryManifestChecks.main(emptyArray())
        GoLibrarySyncChecks.main(emptyArray())
        GoWorkspaceChecks.main(emptyArray())
        GoCoverageChecks.main(emptyArray())
        GoPprofChecks.main(emptyArray())
        GoTraceChecks.main(emptyArray())
        GoOptimizationChecks.main(emptyArray())
        GoHoverChecks.main(emptyArray())
        GoEditorParityChecks.main(emptyArray())
        GoInlayResponseChecks.main(emptyArray())
        GoNewProjectChecks.main(emptyArray())
        GoTargetAndFileChecks.main(emptyArray())
        GoTemplateRegistrationChecks.main(emptyArray())
        val messages = mutableListOf<String>()
        val observed = mutableListOf<Pair<GoTestIdentity, String>>()
        val events = GoTestEvents(messages::add, observed = { identity, action -> observed.add(identity to action) })
        val stream = """{"Action":"start","Package":"p"}
{"Action":"run","Package":"p","Test":"TestX"}
{"Action":"run","Package":"p","Test":"TestX/child"}
{"Action":"output","Package":"p","Test":"TestX/child","Output":"x[|]'\n"}
{"Action":"fail","Package":"p","Test":"TestX/child","Elapsed":0.125}
{"Action":"fail","Package":"p","Test":"TestX","Elapsed":0.2}
{"Action":"fail","Package":"p","Elapsed":0.21}
"""
        stream.chunked(7).forEach(events::accept)
        check(messages.count { it.startsWith("##teamcity[testStarted ") } == 2)
        check(messages.any { "name='TestX' nodeId='test:1' parentNodeId='pkg:p'" in it })
        check(messages.any { "name='child' nodeId='test:2' parentNodeId='test:1'" in it })
        check(messages.count { it.startsWith("##teamcity[testFailed ") } == 2)
        check(messages.any { "duration='125'" in it })
        check(messages.any { "x|[|||]|'|n" in it })
        check(messages.count { it.startsWith("##teamcity[testSuiteFinished ") } == 1)
        check(messages.none { "Package/build failure" in it })
        check(observed == listOf(GoTestIdentity("p", "TestX/child") to "fail", GoTestIdentity("p", "TestX") to "fail"))
        check(messages.any { "locationHint='${GoTestIdentity("p", "TestX/child").url()}'" in it })
        val build = mutableListOf<String>()
        val buildEvents = GoTestEvents(build::add)
        buildEvents.accept("{\"Action\":\"build-fail\",\"ImportPath\":\"p [p.test]\"}\n")
        check(build.none { it.startsWith("##teamcity[testStarted ") })
        check(build.any { "status='ERROR'" in it })
        buildEvents.accept("{\"Action\":\"start\",\"Package\":\"p\"}\n")
        buildEvents.accept("{\"Action\":\"fail\",\"Package\":\"p\",\"FailedBuild\":\"p [p.test]\"}\n")
        check(build.count { it.startsWith("##teamcity[testFailed ") } == 1)
        check(build.count { it.startsWith("##teamcity[testSuiteStarted ") } == 1)
        val nested = mutableListOf<String>()
        val nestedEvents = GoTestEvents(nested::add)
        val names = listOf("TestParallel", "TestParallel/a", "TestParallel/b", "TestParallel/a/deep")
        names.forEach { nestedEvents.accept("{\"Action\":\"run\",\"Package\":\"p\",\"Test\":\"$it\"}\n") }
        listOf("TestParallel/b", "TestParallel/a/deep", "TestParallel/a", "TestParallel").forEach {
            nestedEvents.accept("{\"Action\":\"pass\",\"Package\":\"p\",\"Test\":\"$it\"}\n")
        }
        check(nested.any { "name='deep' nodeId='test:4' parentNodeId='test:2'" in it })
        check(nested.any { "name='b' nodeId='test:3' parentNodeId='test:1'" in it })
        check(nested.count { it.startsWith("##teamcity[testFinished ") } == 4)
        val slash = mutableListOf<String>()
        val slashEvents = GoTestEvents(slash::add)
        listOf("TestSlash", "TestSlash/a/b").forEach { slashEvents.accept("{\"Action\":\"run\",\"Package\":\"p\",\"Test\":\"$it\"}\n") }
        listOf("TestSlash/a/b", "TestSlash").forEach { slashEvents.accept("{\"Action\":\"pass\",\"Package\":\"p\",\"Test\":\"$it\"}\n") }
        check(slash.any { "name='a/b' nodeId='test:2' parentNodeId='test:1'" in it })
        check(slash.count { it.startsWith("##teamcity[testStarted ") } == 2)
        val benchmark = mutableListOf<String>()
        val benchEvents = GoTestEvents(benchmark::add, benchmarkMode = true)
        listOf("{\"Action\":\"start\",\"Package\":\"p\"}",
            "{\"Action\":\"run\",\"Package\":\"p\",\"Test\":\"BenchmarkValue\"}",
            "{\"Action\":\"output\",\"Package\":\"p\",\"Test\":\"BenchmarkValue\",\"Output\":\"BenchmarkValue-5  1  350 ns/op\\n\"}",
            "{\"Action\":\"pass\",\"Package\":\"p\"}").forEach { benchEvents.accept(it + "\n") }
        check(benchmark.none { it.startsWith("##teamcity[testStarted ") || it.startsWith("##teamcity[testFinished ") })
        check(benchmark.any { "350 ns/op" in it })
        check(benchmark.count { it.startsWith("##teamcity[testSuiteFinished ") } == 1)
        println("Go product adapter checks PASS")
    }
}
