package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

object GoDapChecks {
    private fun transport() {
        val loopback = java.net.InetAddress.getByName("127.0.0.1")
        java.net.ServerSocket(0, 1, loopback).use { server ->
            val done = java.util.concurrent.CompletableFuture<Unit>()
            Thread.ofVirtual().start {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream()
                        val output = socket.getOutputStream()
                        for (command in listOf("initialize", "attach", "configurationDone", "evaluate", "setVariable",
                                "dataBreakpointInfo", "setDataBreakpoints", "setDataBreakpoints", "readMemory", "disassemble", "disconnect")) {
                            val request = readGoDap(input)
                            check(request.text("command") == command)
                            val args = request.getAsJsonObject("arguments")
                            if (command == "initialize") check(args.supports("supportsMemoryReferences"))
                            if (command == "attach") {
                                check(args.supports("showRegisters"))
                                check(args.text("mode") == "remote")
                                writeGoDap(output, dapObject("type" to "event", "event" to "initialized"))
                            }
                            if (command == "configurationDone") writeGoDap(output,
                                dapObject("type" to "event", "event" to "stopped", "body" to mapOf("threadId" to 7)))
                            val result = when (command) {
                                "readMemory" -> {
                                    check(args == dapObject("memoryReference" to "opaque", "offset" to 256, "count" to 257))
                                    dapObject("address" to "0xff", "data" to "QQD/", "unreadableBytes" to 254)
                                }
                                "disassemble" -> {
                                    check(args == dapObject("memoryReference" to "0xff", "instructionOffset" to -8, "instructionCount" to 32))
                                    dapObject("instructions" to listOf(
                                        dapObject("address" to "0x0", "instruction" to "invalid instruction"),
                                        dapObject("address" to "0xff", "instruction" to "NOP", "instructionBytes" to "90",
                                            "location" to mapOf("path" to "/tmp/main.go"), "line" to 5),
                                        dapObject("address" to "0x100", "instruction" to "RET"),
                                        dapObject("address" to "0xffffffffffffffff", "instruction" to "invalid instruction")))
                                }
                                "setVariable" -> {
                                    check(args == dapObject("variablesReference" to 17, "name" to "Count", "value" to "60"))
                                    dapObject("value" to "60")
                                }
                                "dataBreakpointInfo" -> {
                                    check(args.number("frameId") == 123 && args.text("name") == "x")
                                    dapObject("dataId" to "opaque", "accessTypes" to listOf("write"), "canPersist" to false)
                                }
                                "setDataBreakpoints" -> {
                                    val points = args.items("breakpoints")
                                    if (points.isNotEmpty()) check(points.single() == dapObject("accessType" to "write", "dataId" to "opaque"))
                                    dapObject("breakpoints" to points.map { dapObject("verified" to true) })
                                }
                                else -> JsonObject()
                            }
                            if (command == "disconnect") check(!args.get("terminateDebuggee").asBoolean)
                            writeGoDap(output, dapObject("type" to "response", "request_seq" to request.number("seq"),
                                "command" to command, "success" to (command != "evaluate"), "body" to result, "message" to "private fixture diagnostic"))
                        }
                    }
                    done.complete(Unit)
                } catch (e: Throwable) { done.completeExceptionally(e) }
            }
            val stopped = java.util.concurrent.CompletableFuture<Int>()
            GoDap { name, body -> if (name == "stopped") stopped.complete(body.number("threadId")) }.use { dap ->
                dap.connect(server.localPort)
                dap.initialize(true, goAttachArgs(null))
                dap.request("configurationDone")
                check(stopped.get(3, TimeUnit.SECONDS) == 7)
                val failure = runCatching { dap.request("evaluate") }.exceptionOrNull()
                check(failure is GoDapRejected && failure.message == "Delve rejected evaluate")
                dap.assign(17, "Count", "60")
                val point = requireNotNull(dap.watchpoint(123, "x", "write"))
                check(dap.installWatchpoints(listOf(point)).single() === point)
                check(point.spec(true).text("condition") == "false" && !point.spec(false).has("condition"))
                check(dap.installWatchpoints(emptyList()).isEmpty())
                val page = dap.readMemory("opaque", 256)
                check(!page.more && page.rows.single().let { it.first == "0xff" && it.second.startsWith("41 00 ff") && it.second.endsWith("|A..|") })
                val rows = dap.disassemble("0xff", -8)
                check(rows.size == 2 && rows.first().bytes == "90" && rows.last().source == "main.go:5")
                dap.cancel()
                check(dap.disconnect(false))
            }
            done.get(5, TimeUnit.SECONDS)
        }
    }

    @JvmStatic fun main(args: Array<String>) {
        transport()
        GoDebugSessionChecks.run()
        fun page(n: Int) = goMemoryPage(dapObject("address" to "0xff",
            "data" to java.util.Base64.getEncoder().encodeToString(ByteArray(n))))
        check(page(257).more && page(257).rows.size == 16 && page(257).rows.last().first == "0x1ef")
        check(!page(256).more && page(0).rows.isEmpty())
        check(runCatching { page(258) }.exceptionOrNull() is GoDapRejected)
        check(runCatching { goMemoryPage(dapObject("data" to "!")) }.exceptionOrNull() is GoDapRejected)
        check(runCatching { goInstructions(JsonObject()) }.exceptionOrNull() is GoDapRejected)
        check(goSelectedThread(listOf(dapObject("id" to 9)), 1) == 9)
        check(goCoreExpression("len(sample)") && !goCoreExpression("  call foo()") && !goCoreExpression("dlv\tconfig"))
        val probe = Files.createTempFile("go-core-test", ".bin")
        try {
            check(runCatching { goCoreLaunch(probe, probe) }.isFailure)
            check(runCatching { goCoreLaunch(probe, probe.resolveSibling("missing-core")) }.isFailure)
        } finally { Files.delete(probe) }
        println("Go DAP registers, memory, disassembly and core guards PASS")
        check(goInstructionAddress("0X00ff") == "0xff" && goInstructionAddress("255") == "0xff")
        for (invalid in listOf("-1", "0", "0x", "0x8000000000000000", "addr", "0x1+2"))
            check(goInstructionAddress(invalid) == null)
        check(goCodeSpec(false, "main.main", "ok") == dapObject("name" to "main.main", "condition" to "ok"))
        check(goCodeSpec(true, "0xff", "") == dapObject("instructionReference" to "0xff"))
        val filters = dapObject("exceptionBreakpointFilters" to listOf(GO_THROW, GO_PANIC, "other").map {
            dapObject("filter" to it, "default" to true)
        })
        check(goExceptionFilters(filters, setOf(GO_THROW)) == listOf(GO_THROW, "other"))
        check(goExceptionFilters(JsonObject(), setOf(GO_PANIC)).isEmpty())
        println("Go DAP advanced breakpoints and assignment PASS")
        val message = dapObject("text" to "中文 · Привет")
        val bytes = ByteArrayOutputStream().apply { repeat(2) { writeGoDap(this, message) } }.toByteArray()
        val input = bytes.inputStream()
        repeat(2) { check(readGoDap(input) == message) }
        for (bad in listOf("", "Content-Length: -1", "Content-Length: 99999999", "Content-Length: 1\r\nContent-Length: 1",
                "Content-Length: 20", "x".repeat(4097))) {
            check(runCatching { readGoDap("$bad\r\n\r\n{}".byteInputStream()) }.isFailure)
        }
        check(goDebugTestArgs(listOf("-run=^TestOnly$", "-count=2", "-timeout=3s"), listOf("a b")) ==
            listOf("-test.run=^TestOnly$", "-test.count=2", "-test.timeout=3s", "a b"))
        val selectedTest = Path.of("pick_test.go").toAbsolutePath()
        val pickedFiles = listOf(selectedTest.resolveSibling("source.go").toString(), selectedTest.toString())
        fun compileSelected(files: List<String>) = goDebugCompile(true, emptyList(), Path.of("out"), files, listOf(selectedTest))
        check(compileSelected(pickedFiles).takeLast(2) == pickedFiles)
        for (bad in listOf(listOf("."), pickedFiles + selectedTest.toString(),
            pickedFiles + selectedTest.resolveSibling("extra_test.go").toString(), pickedFiles + "other.go")) {
            check(runCatching { compileSelected(bad) }.isFailure)
        }
        check(runCatching { goDebugCompile(true, emptyList(), Path.of("out"), listOf("./...")) }.isFailure)
        check(runCatching { goDebugTestArgs(listOf("-fuzz=x"), emptyList()) }.isFailure)
        println("Go DAP framing and debug selection PASS")
        val dlv = System.getenv("GO_CHECK_REAL_DLV") ?: return
        val go = checkNotNull(System.getenv("GO_CHECK_EXECUTABLE"))
        val live = Files.createTempDirectory("D5 live ")
        try {
            Files.writeString(live.resolve("go.mod"), "module example.test/live\n\ngo 1.24\n")
            GoLiveChecks(dlv, live).run(go)
        } finally { check(live.toFile().deleteRecursively()) }
        val dir = Files.createTempDirectory("Go DAP fixture ")
        try {
            Files.writeString(dir.resolve("go.mod"), "module example.test/debug\n\ngo 1.24\n")
            for (test in listOf(false, true)) {
                val file = dir.resolve(if (test) "probe_test.go" else "main.go")
                val entry = if (test) "import \"testing\"\nfunc TestOnly(t *testing.T) {" else "import \"fmt\"\nfunc main() {"
                val print = if (test) "println(x)" else """fmt.Println(x)
 var answer string
 if _, err := fmt.Scanln(&answer); err != nil || answer != "stdin-ok" { panic("missing console input") }"""
                val extra = if (test) "func TestWrong(t *testing.T) { t.Fatal() }" else ""
                // Force a read of the debugger-edited slot. Even -N can fold x++ into a store of 42.
                Files.writeString(file, "package main\n$entry\n x := 41; p := &x\n (*p)++\n $print\n}\n$extra\n")
                val binary = dir.resolve("debug.exe")
                val command = listOf(go) + goDebugCompile(test, emptyList(), binary, listOf("."))
                val process = ProcessBuilder(command).directory(dir.toFile()).inheritIO().start()
                try { check(process.waitFor(120, TimeUnit.SECONDS) && process.exitValue() == 0) }
                finally { goStopBoundedProcess(process) }
                val events = LinkedBlockingQueue<Pair<String, JsonObject>>()
                GoDap { name, body -> events.offer(name to body) }.use { dap ->
                    fun await(name: String): JsonObject {
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                        while (true) {
                            val event = checkNotNull(events.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) { "Missing $name" }
                            if (event.first == name) return event.second
                            check(event.first !in listOf("terminated", "disconnected", "exited", "stopped")) { "Expected $name, got ${event.first}" }
                        }
                    }
                    val stdin = if (test) null else GoProcessInput()
                    dap.local(dlv, dir, System.getenv(), stdin)
                    val argv = if (test) goDebugTestArgs(listOf("-run=^TestOnly$"), emptyList()) else emptyList()
                    val caps = dap.initialize(false, goDapLaunch(binary, dir, argv))
                    goCheckCapabilities(if (test) "test" else "binary", caps)
                    check(caps.supports("supportsSetVariable") && caps.supports("supportsFunctionBreakpoints"))
                    val defaults = goExceptionFilters(caps, setOf(GO_PANIC, GO_THROW))
                    check(defaults.toSet() == setOf(GO_PANIC, GO_THROW))
                    dap.request("setExceptionBreakpoints", dapObject("filters" to defaults))
                    val bp = dap.request("setBreakpoints", dapObject("source" to mapOf("path" to file.toString()),
                        "breakpoints" to listOf(mapOf("line" to 5, "condition" to "x == 41"))))
                    check(bp.items("breakpoints").single().get("verified").asBoolean)
                    dap.request("configurationDone")
                    val thread = await("stopped").number("threadId")
                    check(dap.request("threads").items("threads").any { it.number("id") == thread })
                    fun frame() = dap.request("stackTrace", dapObject("threadId" to thread)).items("stackFrames").first()
                    val first = frame()
                    check(first.number("line") == 5)
                    val id = first.number("id")
                    val scope = dap.request("scopes", dapObject("frameId" to id)).items("scopes").first()
                    val vars = dap.request("variables", dapObject("variablesReference" to scope.number("variablesReference")))
                    check(vars.items("variables").any { it.text("name") == "x" && it.text("value") == "41" })
                    check(dap.request("evaluate", dapObject("frameId" to id, "expression" to "x + 1")).text("result") == "42")
                    dap.assign(scope.number("variablesReference"), "x", "60")
                    check(dap.request("evaluate", dapObject("frameId" to id, "expression" to "x")).text("result") == "60")
                    dap.request("next", dapObject("threadId" to thread))
                    await("stopped")
                    val second = frame()
                    check(second.number("line") == 6)
                    val actual = dap.request("evaluate", dapObject("frameId" to second.number("id"), "expression" to "x")).text("result")
                    check(actual == "61") { "Expected x=61 after setVariable and next in ${file.fileName}, got $actual" }
                    dap.request("continue", dapObject("threadId" to thread))
                    stdin?.write("stdin-ok\n".toByteArray())
                    stdin?.close()
                    check(await("exited").number("exitCode") == 0)
                    await("terminated")
                    dap.disconnect(true)
                }
                println("Go real Delve DAP ${if (test) "test" else "main"} PASS")
            }
        } finally { dir.toFile().deleteRecursively() }
    }
}

/** Explicit local check with the disposable crash fixture documented in SMOKE_TEST. */
object GoCoreChecks {
    @JvmStatic fun main(args: Array<String>) {
        val binary = Path.of(args[1])
        val launch = goCoreLaunch(binary, Path.of(args[2]))
        check(launch.text("mode") == "core" && launch.supports("stopOnEntry"))
        val entry = java.util.concurrent.CompletableFuture<Int>()
        GoDap { event, body -> if (event == "stopped") entry.complete(body.number("threadId")) }.use { dap ->
            dap.local(args[0], binary.parent, System.getenv())
            val caps = dap.initialize(false, launch)
            goCheckCapabilities("core", caps)
            check(caps.supports("supportsReadMemoryRequest") && caps.supports("supportsDisassembleRequest"))
            dap.request("configurationDone")
            val threads = dap.request("threads").items("threads")
            val selected = goSelectedThread(threads, entry.get(10, TimeUnit.SECONDS))
            check(threads.any { it.number("id") == selected })
            val frame = threads.firstNotNullOf { thread ->
                dap.request("stackTrace", dapObject("threadId" to thread.number("id"), "levels" to 64))
                    .items("stackFrames").find { it.text("name") == "main.hold" }
            }
            val pc = requireNotNull(goInstructionAddress(frame.text("instructionPointerReference")))
            check(dap.disassemble(pc, -8).any { it.address == pc && it.bytes.isNotBlank() })
            val scopes = dap.request("scopes", dapObject("frameId" to frame.number("id"))).items("scopes")
            fun variables(scope: String) = dap.request("variables", dapObject("variablesReference" to
                scopes.single { it.text("name") == scope }.number("variablesReference"))).items("variables")
            check(variables("Registers").any { it.text("name").isNotBlank() && it.text("value").isNotBlank() })
            val sample = variables("Locals").single { it.text("name") == "sample" }
            val page = dap.readMemory(sample.text("memoryReference"), 0)
            check(!page.more && page.rows.map { it.second.substringAfter('|').substringBefore('|') }.joinToString("") == "Go D3 live memory")
            val locals = variables("Locals")
            for (name in listOf("box", "ptr", "array", "table", "dynamic")) {
                val ref = locals.single { it.text("name") == name }.number("variablesReference")
                check(ref > 0 && dap.request("variables", dapObject("variablesReference" to ref)).items("variables").isNotEmpty()) {
                    "No children for $name"
                }
            }
            for ((expr, expected) in mapOf("ptr.Number" to "41", "array[1]" to "42", "table[\"key\"]" to "17")) {
                val result = dap.request("evaluate", dapObject("frameId" to frame.number("id"), "expression" to expr, "context" to "watch"))
                check(result.text("result") == expected) { "Core evaluation of $expr" }
            }
            val ref = locals.single { it.text("name") == "page" }.text("memoryReference")
            for ((i, byte) in listOf("41", "42", "43").withIndex()) {
                val chunk = dap.readMemory(ref, i * GO_MEMORY_PAGE)
                check(chunk.more == (i < 2) && chunk.rows.size == (if (i < 2) 16 else 1) && chunk.rows.first().second.startsWith("$byte "))
            }
            check(dap.disassemble(pc, 0).first().address == pc)
            val source = Path.of(frame.getAsJsonObject("source").text("path"))
            check(dap.disconnect(false))
            reconnect(args, source)
            println("Go DAP core, registers, PC and memory PASS (${threads.size} goroutines)")
        }
    }

    private fun reconnect(args: Array<String>, source: Path) {
        val root = Files.createTempDirectory("D5 source ")
        try {
            val local = Files.createDirectories(root.resolve("mapped"))
            val mappings = goSourceMappings(listOf(GoSourceMapping(local.toString(), source.parent.toString()),
                GoSourceMapping(root.toString(), source.parent.parent.toString())))
            val server = ProcessBuilder(args[0], "core", "--headless", "--accept-multiclient", "--listen=127.0.0.1:0",
                args[1], args[2]).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            try {
                val port = goCheckServerPort(server, "API")
                repeat(2) {
                    val stop = java.util.concurrent.CompletableFuture<Unit>()
                    GoDap { name, _ -> if (name == "stopped") stop.complete(Unit) }.use { dap ->
                        dap.connect(port)
                        dap.initialize(true, goAttachArgs(null).apply { addSourceMappings(mappings) },
                            GoDebugOptions(stopOnEntry = true, registers = false, stackDepth = 32))
                        dap.request("configurationDone")
                        stop.get(10, TimeUnit.SECONDS)
                        val threads = dap.request("threads").items("threads")
                        val frame = threads.firstNotNullOf { thread ->
                            dap.request("stackTrace", dapObject("threadId" to thread.number("id"))).items("stackFrames")
                                .find { it.text("name") == "main.hold" }
                        }
                        check(Path.of(frame.getAsJsonObject("source").text("path")) == local.resolve("core.go"))
                        val scopes = dap.request("scopes", dapObject("frameId" to frame.number("id"))).items("scopes")
                        check(scopes.none { it.text("name") == "Registers" })
                        dap.cancel()
                        check(dap.disconnect(false))
                    }
                }
            } finally { goStopBoundedProcess(server) }
        } finally { check(root.toFile().deleteRecursively()) }
    }
}

internal fun goCheckServerPort(server: Process, kind: String): Int {
    val port = java.util.concurrent.CompletableFuture<Int>()
    Thread.ofVirtual().start {
        try {
            val reader = server.inputReader()
            val line = requireNotNull(reader.readLine())
            check(line.startsWith("$kind server listening at: 127.0.0.1:"))
            port.complete(line.substringAfterLast(':').toInt())
            reader.transferTo(java.io.Writer.nullWriter())
        } catch (failure: Exception) { port.completeExceptionally(failure) }
    }
    return port.get(10, TimeUnit.SECONDS)
}
