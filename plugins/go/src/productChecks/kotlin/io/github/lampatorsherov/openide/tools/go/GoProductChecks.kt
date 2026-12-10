package io.github.lampatorsherov.openide.tools.go

/** Runs without an IDE project, via Gradle goProductChecks. */
object GoProductChecks {
    @JvmStatic fun main(args: Array<String>) {
        GoIndentChecks.main(emptyArray())
        val messages = mutableListOf<String>()
        val events = GoTestEvents(messages::add)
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
        check(messages.count { it.startsWith("##teamcity[testFailed ") } == 2)
        check(messages.any { "duration='125'" in it })
        check(messages.any { "x|[|||]|'|n" in it })
        check(messages.count { it.startsWith("##teamcity[testSuiteFinished ") } == 1)
        check(messages.none { "Package/build failure" in it })
        val build = mutableListOf<String>()
        GoTestEvents(build::add).accept("{\"Action\":\"build-fail\",\"ImportPath\":\"p\"}\n")
        check(build.any { it.startsWith("##teamcity[testFailed ") })
        println("Go product adapter checks PASS")
    }
}
