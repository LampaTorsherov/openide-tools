package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Bounded allowlist only. Never print raw DAP data, IDs, paths or goroutine names. */
internal fun goCheckCapabilities(target: String, caps: JsonObject) {
    val fields = listOf("ConfigurationDoneRequest", "ConditionalBreakpoints", "LogPoints",
        "FunctionBreakpoints", "InstructionBreakpoints", "DataBreakpoints", "SetVariable", "EvaluateForHovers")
    check(caps.supports("supportsConfigurationDoneRequest"))
    println("Go Delve $target " + fields.joinToString(" ") { "$it=" + caps.supports("supports$it") })
}

/** Real Delve only. Only children and binaries owned by this invocation are eligible. */
internal class GoLiveChecks(private val dlv: String, private val root: Path) {
    private val source = root.resolve("main.go")
    private val binary = root.resolve("live.exe")
    private val windows = System.getProperty("os.name").startsWith("Windows")
    private fun line(label: String) = Files.readAllLines(source).withIndex().single { it.value.endsWith("// $label") }.index + 1

    fun run(go: String) {
        Files.copy(Path.of("testdata/live/main.go"), source)
        val build = ProcessBuilder(listOf(go) + goDebugCompile(false, emptyList(), binary, listOf(".")))
            .directory(root.toFile()).inheritIO().start()
        try { check(build.waitFor(120, TimeUnit.SECONDS) && build.exitValue() == 0) }
        finally { goStopBoundedProcess(build) }
        adapterLoss()
        controls()
        watch()
        exceptions()
        attach()
        remote()
        pauseAndStop()
        if (windows) {
            println("Go real Delve Windows watchpoint exclusion PASS")
        } else {
            snapshot(go)
            println("Go real Delve Linux watchpoint and core PASS")
        }
    }

    private class Events : AutoCloseable {
        private val queue = LinkedBlockingQueue<Pair<String, JsonObject>>()
        val client = GoDap { name, body -> queue.offer(name to body) }
        val output = StringBuilder()
        fun await(name: String): JsonObject {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (true) {
                val (event, body) = checkNotNull(queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) { "Missing $name" }
                if (event == "output") {
                    output.append(body.text("output"))
                    if (name == "ready" && "D5 ready" in output) return body
                }
                if (event == name) return body
                check(event !in setOf("exited", "terminated", "stopped", "disconnected")) { "Expected $name, got $event" }
            }
        }
        fun stop(reason: String? = null): Int {
            val event = await("stopped")
            check(reason == null || event.text("reason") == reason) { "Expected $reason, got ${event.text("reason")}" }
            return event.number("threadId")
        }
        fun exit(success: Boolean = true) {
            val event = await("exited")
            check(event.has("exitCode") && (event.number("exitCode") == 0) == success)
            await("terminated")
        }
        override fun close() = client.close()
    }

    private fun Events.launch(mode: String, options: GoDebugOptions = GoDebugOptions()): JsonObject {
        client.local(dlv, root, System.getenv())
        return client.initialize(false, goDapLaunch(binary, root, listOf(mode)), options).also { goCheckCapabilities("exec-$mode", it) }
    }

    private fun GoDap.frames(thread: Int) = request("stackTrace", dapObject("threadId" to thread, "levels" to 32)).items("stackFrames")
    private fun GoDap.move(thread: Int, command: String = "continue") = request(command, dapObject("threadId" to thread))
    // Match the IDE's VFS paths and the forward slashes in Go debug information.
    private fun Path.dapPath() = toString().replace(fileSystem.separator, "/")

    private fun GoDap.points(vararg points: JsonObject, file: Path = source) {
        val result = request("setBreakpoints", dapObject("source" to mapOf("path" to file.dapPath()),
            "breakpoints" to points)).items("breakpoints")
        check(result.size == points.size && result.all { it.supports("verified") }) { "Unverified source breakpoint" }
    }
    private fun point(label: String) = dapObject("line" to line(label))
    private fun GoDap.code(command: String, vararg specs: JsonObject) {
        val result = request(command, dapObject("breakpoints" to specs)).items("breakpoints")
        check(result.size == specs.size && result.all { it.supports("verified") }) { "Failed $command" }
    }

    private fun controls() = Events().use { events ->
        val dap = events.client
        events.launch("flow", GoDebugOptions(stopOnEntry = true, globals = true, registers = false, pprofLabels = listOf("b8")))
        dap.points(point("call"))
        dap.request("configurationDone")
        dap.move(events.stop("entry"))
        val thread = events.stop("breakpoint")
        val first = dap.frames(thread).first()
        check(first.number("line") == line("call"))
        val scopes = dap.request("scopes", dapObject("frameId" to first.number("id"))).items("scopes")
        check(scopes.any { it.text("name").startsWith("Globals") } && scopes.none { it.text("name") == "Registers" })
        val worker = dap.request("threads").items("threads").first { it.number("id") != thread &&
            dap.frames(it.number("id")).any { frame -> frame.text("name") == "main.worker" } }
        check(worker.number("id") > 0 && "B8-worker" in worker.text("name"))
        println("Go real Delve pprof label PASS")
        dap.points(point("finish").apply { addProperty("logMessage", "D5-log={Watched}") })
        dap.move(thread, "stepIn")
        val frames = dap.frames(events.stop("step"))
        check(frames.first().text("name") == "main.increment" && frames[1].text("name") == "main.main")
        for ((index, expr) in listOf("n", "x").withIndex()) {
            check(dap.request("evaluate", dapObject("frameId" to frames[index].number("id"), "expression" to expr,
                "context" to "watch")).text("result") == "41")
        }
        dap.move(thread, "stepOut")
        check(dap.frames(events.stop("step")).first().text("name") == "main.main")
        dap.move(thread)
        events.exit()
        check("D5-log=45" in events.output)
        println("Go real Delve frames, steps and logpoint PASS")
    }

    private fun watch() = Events().use { events ->
        val dap = events.client
        val caps = events.launch("flow")
        check(caps.supports("supportsDataBreakpoints") == !windows)
        dap.code("setFunctionBreakpoints", goCodeSpec(false, "main.increment", "false"))
        dap.points(point("call"))
        dap.request("configurationDone")
        val thread = events.stop("breakpoint")
        val frame = dap.frames(thread).first()
        val pc = frame.text("instructionPointerReference")
        val invalid = dap.request("setInstructionBreakpoints",
            dapObject("breakpoints" to listOf(goCodeSpec(true, "invalid", ""))))
        check(!invalid.items("breakpoints").single().supports("verified"))
        val next = dap.disassemble(pc, 0)[1].address
        dap.code("setInstructionBreakpoints", goCodeSpec(true, next, ""))
        dap.points(point("write1"))
        dap.move(thread)
        val hit = dap.frames(events.stop("instruction breakpoint")).first()
        check(goInstructionAddress(hit.text("instructionPointerReference")) == next)
        dap.code("setInstructionBreakpoints")
        dap.move(thread)
        val before = dap.frames(events.stop("breakpoint")).first()
        check(before.number("line") == line("write1"))
        dap.code("setFunctionBreakpoints")
        dap.points()
        if (!windows) {
            val watches = listOf(requireNotNull(dap.watchpoint(before.number("id"), "Watched", "write")))
            check(dap.installWatchpoints(watches) == watches)
            dap.move(thread)
            fun expectWrite(value: Int) {
                val frameId = dap.frames(events.stop("data breakpoint")).first().number("id")
                val actual = dap.request("evaluate", dapObject("frameId" to frameId, "expression" to "Watched")).text("result")
                check(actual == value.toString()) { "Expected Watched=$value, got $actual" }
            }
            expectWrite(42)
            check(dap.installWatchpoints(watches, muted = true) == watches)
            dap.points(point("write3"))
            dap.move(thread)
            check(dap.frames(events.stop("breakpoint")).first().number("line") == line("write3"))
            dap.points()
            check(dap.installWatchpoints(watches) == watches)
            dap.move(thread)
            expectWrite(44)
            dap.installWatchpoints(emptyList())
        }
        dap.move(thread)
        events.exit()
        println("Go real Delve instruction and platform watchpoint PASS")
    }

    private fun exceptions() {
        for ((mode, filter) in mapOf("panic" to GO_PANIC, "fatal" to GO_THROW)) {
            for (enabled in listOf(true, false)) Events().use { events ->
                val caps = events.launch(mode, GoDebugOptions(stopOnEntry = true))
                val dap = events.client
                fun select(id: String) {
                    val filters = goExceptionFilters(caps, setOf(id))
                    check(filters == listOf(id))
                    dap.request("setExceptionBreakpoints", dapObject("filters" to filters))
                }
                select(filter)
                dap.request("configurationDone")
                val thread = events.stop("entry")
                if (!enabled) select(if (filter == GO_THROW) GO_PANIC else GO_THROW)
                dap.move(thread)
                if (enabled) {
                    val stop = events.await("stopped")
                    check(stop.text("reason") == "exception" && stop.text("description") == if (mode == "panic") "panic" else "fatal error")
                    dap.move(stop.number("threadId"))
                }
                events.exit(false)
            }
        }
        println("Go real Delve panic and fatal filters PASS")
    }

    // Generate only this disposable program's dump. Do not inherit CI secrets,
    // modify host crash handling or put private dumps under a report directory.
    private fun snapshot(goCompiler: String) {
        val fixture = Path.of("testdata/core.go").toAbsolutePath()
        val app = root.resolve("snapshot")
        val dump = root.resolve("snapshot.core")
        val line = Files.readAllLines(fixture).withIndex().single { it.value.trim() == "<-wait" }.index + 1
        val script = Files.writeString(root.resolve("capture.dlv"),
            "break $fixture:$line\ncontinue\ndump snapshot.core\nexit\n")
        val build = ProcessBuilder(goCompiler, "build", "-buildvcs=false", "-gcflags=all=-N -l", "-o", app.toString(),
            fixture.toString()).directory(root.toFile()).inheritIO().start()
        try { check(build.waitFor(120, TimeUnit.SECONDS) && build.exitValue() == 0) }
        finally { goStopBoundedProcess(build) }
        val capture = ProcessBuilder(dlv, "exec", "--allow-non-terminal-interactive", "--init=" + script, app.toString())
            .directory(root.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).apply {
                environment().apply { clear(); put("HOME", root.toString()); put("GOMAXPROCS", "2") }
            }.start()
        try {
            capture.outputStream.close()
            check(capture.waitFor(90, TimeUnit.SECONDS) && capture.exitValue() == 0 && Files.size(dump) > 0) {
                "Unable to capture Linux Delve core"
            }
            GoCoreChecks.main(arrayOf(dlv, app.toString(), dump.toString()))
        } finally {
            goStopBoundedProcess(capture)
            Files.deleteIfExists(dump)
        }
    }

    private fun attach() {
        // Under Linux Yama the adapter must be the target's parent. Replace the launcher
        // with dlv, keeping the same PID and the default system tracing policy.
        val commands = if (windows) listOf(dlv, "dap", "--listen=127.0.0.1:0") else
            listOf("bash", "-c", """"$1" hold & exec "$2" dap --listen=127.0.0.1:0""", "d5", binary.toString(), dlv)
        val server = ProcessBuilder(commands).directory(root.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        var target: ProcessHandle? = null
        try {
            val started = CompletableFuture<Int>()
            val separate = if (windows) ProcessBuilder(binary.toString(), "hold").directory(root.toFile()).start() else null
            target = separate?.toHandle()
            Thread.ofVirtual().start {
                try {
                    val reader = server.inputReader()
                    val lines = listOf(reader.readLine(), (separate?.inputReader() ?: reader).readLine())
                    check("D5 ready" in lines)
                    started.complete(lines.single { it.startsWith("DAP server listening at: 127.0.0.1:") }.substringAfterLast(':').toInt())
                    reader.transferTo(java.io.Writer.nullWriter())
                } catch (failure: Exception) { started.completeExceptionally(failure) }
            }
            val port = started.get(12, TimeUnit.SECONDS)
            val owned = separate?.toHandle() ?: server.children().use { children ->
                children.filter { it.info().command().map { path -> Files.isSameFile(Path.of(path), binary) }.orElse(false) }
                    .toList().single()
            }
            target = owned
            check(owned.isAlive)
            Events().use { events ->
                val dap = events.client
                dap.connect(port)
                dap.initialize(true, goAttachArgs(Math.toIntExact(owned.pid())), GoDebugOptions(stopOnEntry = true))
                    .also { goCheckCapabilities("local", it) }
                dap.request("configurationDone")
                events.stop("entry")
                check(dap.request("threads").items("threads").isNotEmpty())
                check(dap.disconnect(false))
            }
            check(owned.isAlive) { "Detach killed the attached target" }
        } finally {
            target?.destroyForcibly()
            goStopBoundedProcess(server)
        }
        println("Go real Delve PID detach PASS")
    }

    private fun remote() {
        val copy = Files.createDirectories(root.resolve("client/src"))
        val local = Files.copy(source, copy.resolve("main.go"))
        val mappings = goSourceMappings(listOf(GoSourceMapping(copy.dapPath(), root.dapPath()),
            GoSourceMapping(copy.parent.dapPath(), root.parent.dapPath())))
        val server = ProcessBuilder(dlv, "exec", "--headless", "--accept-multiclient", "--listen=127.0.0.1:0",
            binary.toString(), "--", "flow").directory(root.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            val port = goCheckServerPort(server, "API")
            repeat(2) { index ->
                Events().use { events ->
                    val dap = events.client
                    dap.connect(port)
                    dap.initialize(true, goAttachArgs(null).apply { addSourceMappings(mappings) },
                        GoDebugOptions(stopOnEntry = index == 1)).also { goCheckCapabilities("remote", it) }
                    if (index == 0) dap.points(point("call"), file = local)
                    dap.request("configurationDone")
                    val reported = events.stop(if (index == 0) "breakpoint" else "entry")
                    val thread = goSelectedThread(dap.request("threads").items("threads"), reported)
                    val frame = dap.frames(thread).first()
                    check(frame.number("line") == line("call"))
                    check(Path.of(frame.getAsJsonObject("source").text("path")) == local)
                    if (index == 1) dap.points(file = local)
                    check(dap.disconnect(index == 1))
                }
            }
        } finally { goStopBoundedProcess(server) }
        println("Go real Delve headless reconnect and paths PASS")
    }

    private fun pauseAndStop() {
        val server = ProcessBuilder(dlv, "dap", "--listen=127.0.0.1:0").directory(root.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            Events().use { events ->
                val dap = events.client
                dap.connect(goCheckServerPort(server, "DAP"))
                dap.initialize(false, goDapLaunch(binary, root, listOf("hold")))
                dap.request("configurationDone")
                events.await("ready")
                dap.request("pause", dapObject("threadId" to 1))
                events.stop("pause")
                check(dap.disconnect(true))
            }
        } finally { goStopBoundedProcess(server) }
        println("Go real Delve pause and stop PASS")
    }

    private fun adapterLoss() {
        val adapter = ProcessBuilder(dlv, "dap", "--listen=127.0.0.1:0").directory(root.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            Events().use { events ->
                events.client.connect(goCheckServerPort(adapter, "DAP"))
                events.client.request("initialize", dapObject("adapterID" to "go", "pathFormat" to "path",
                    "linesStartAt1" to true, "columnsStartAt1" to true))
                goStopBoundedProcess(adapter)
                events.await("disconnected")
                check(!events.client.disconnect(false))
            }
        } finally { goStopBoundedProcess(adapter) }
        println("Go real Delve adapter loss PASS")
    }
}
