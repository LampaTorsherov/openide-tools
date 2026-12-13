package io.github.lampatorsherov.openide.tools.go

/** Streaming regressions, executed with the existing Gson dependency. */
object GoAuditRegressionChecks {
    @JvmStatic fun main(args: Array<String>) {
        val failures = mutableListOf<String>()
        fun test(id: String, assertion: () -> Boolean) { if (!assertion()) failures.add(id) }
        test("GT-R10") {
            val events = mutableListOf<String>()
            val adapter = GoTestEvents({ events.add(it) })
            adapter.accept("""{"Action":"start","Package":"p"}""" + "\n")
            adapter.accept("""{"Action":"run","Package":"p","Test":"TestX"}""" + "\n")
            adapter.accept("""{"Action":"fail","Package":"p"}""" + "\n")
            val finished = events.indexOfFirst { "testFinished " in it && "name='TestX'" in it }
            val suite = events.indexOfFirst { "testSuiteFinished " in it }
            finished >= 0 && suite > finished
        }
        test("GT-R11") {
            val events = mutableListOf<String>()
            val adapter = GoTestEvents({ events.add(it) })
            adapter.accept("x".repeat(1_048_577))
            adapter.accept("""{"Action":"run","Package":"p","Test":"DiscardMe"}""" + "\n")
            adapter.accept("""{"Action":"run","Package":"p","Test":"KeepMe"}""" + "\n")
            events.none { "DiscardMe" in it } &&
                events.count { "testStarted " in it && "KeepMe" in it } == 1 &&
                events.count { "WARNING" in it } == 1
        }
        test("GT-R10 final record and EOF") {
            val events = mutableListOf<String>()
            val adapter = GoTestEvents(events::add)
            adapter.accept("""{"Action":"run","Package":"p","Test":"TestX"}""")
            adapter.finish(); adapter.finish()
            events.count { "testStarted " in it } == 1 && events.count { "testFailed " in it } == 1 &&
                events.count { "testFinished " in it } == 1 && events.count { "testSuiteFinished " in it } == 1
        }
        test("RA-R05 Stop is not a new assertion failure") {
            val messages = mutableListOf<String>()
            val adapter = GoTestEvents(messages::add)
            adapter.accept("""{"Action":"run","Package":"p","Test":"Failed"}""" + "\n")
            adapter.accept("""{"Action":"fail","Package":"p","Test":"Failed"}""" + "\n")
            adapter.accept("""{"Action":"run","Package":"p","Test":"Running"}""" + "\n")
            adapter.finish(GoTestTerminalReason.USER_STOP)
            adapter.finish(GoTestTerminalReason.PROCESS_FAILURE)
            messages.count { "testFailed " in it } == 1 && messages.any { "testIgnored " in it && "Running" in it } &&
                messages.count { "testFinished " in it } == 2 && messages.count { "testSuiteFinished " in it } == 1
        }
        test("RA-R05 infrastructure failure") {
            val messages = mutableListOf<String>()
            val adapter = GoTestEvents(messages::add)
            adapter.accept("""{"Action":"run","Package":"p","Test":"Running"}""" + "\n")
            adapter.finish(GoTestTerminalReason.PROCESS_FAILURE)
            messages.any { "testFailed " in it && "infrastructure" in it } && messages.any { "status='ERROR'" in it }
        }
        check(failures.isEmpty()) { "Go audit stream regressions: " + failures.joinToString() }
        println("Go audit stream regression checks PASS")
    }
}
