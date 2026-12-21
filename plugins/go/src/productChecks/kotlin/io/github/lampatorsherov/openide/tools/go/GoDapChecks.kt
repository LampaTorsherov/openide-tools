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
                        for (command in listOf("initialize", "attach", "configurationDone", "evaluate", "disconnect")) {
                            val request = readGoDap(input)
                            check(request.text("command") == command)
                            val args = request.getAsJsonObject("arguments")
                            if (command == "attach") {
                                check(args.text("mode") == "remote")
                                writeGoDap(output, dapObject("type" to "event", "event" to "initialized"))
                            }
                            if (command == "configurationDone") writeGoDap(output,
                                dapObject("type" to "event", "event" to "stopped", "body" to mapOf("threadId" to 7)))
                            if (command == "disconnect") check(!args.get("terminateDebuggee").asBoolean)
                            writeGoDap(output, dapObject("type" to "response", "request_seq" to request.number("seq"),
                                "command" to command, "success" to (command != "evaluate"), "message" to "private fixture diagnostic"))
                        }
                    }
                    done.complete(Unit)
                } catch (e: Throwable) { done.completeExceptionally(e) }
            }
            val stopped = java.util.concurrent.CompletableFuture<Int>()
            GoDap { name, body -> if (name == "stopped") stopped.complete(body.number("threadId")) }.use { dap ->
                dap.connect(server.localPort)
                dap.initialize(true, dapObject("mode" to "remote"))
                dap.request("configurationDone")
                check(stopped.get(3, TimeUnit.SECONDS) == 7)
                val failure = runCatching { dap.request("evaluate") }.exceptionOrNull()
                check(failure is GoDapRejected && failure.message == "Delve rejected evaluate")
                dap.disconnect(false)
            }
            done.get(5, TimeUnit.SECONDS)
        }
    }

    @JvmStatic fun main(args: Array<String>) {
        transport()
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
        check(runCatching { goDebugCompile(true, emptyList(), Path.of("out"), listOf("./...")) }.isFailure)
        check(runCatching { goDebugTestArgs(listOf("-fuzz=x"), emptyList()) }.isFailure)
        println("Go DAP framing and debug selection PASS")
        val dlv = System.getenv("GO_CHECK_REAL_DLV") ?: return
        val go = checkNotNull(System.getenv("GO_CHECK_EXECUTABLE"))
        val dir = Files.createTempDirectory("Go DAP fixture ")
        try {
            Files.writeString(dir.resolve("go.mod"), "module example.test/debug\n\ngo 1.24\n")
            for (test in listOf(false, true)) {
                val file = dir.resolve(if (test) "probe_test.go" else "main.go")
                val entry = if (test) "import \"testing\"\nfunc TestOnly(t *testing.T) {" else "import \"fmt\"\nfunc main() {"
                val print = if (test) "println(x)" else "fmt.Println(x)"
                val extra = if (test) "func TestWrong(t *testing.T) { t.Fatal() }" else ""
                Files.writeString(file, "package main\n$entry\n x := 41\n x++\n $print\n}\n$extra\n")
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
                    dap.local(dlv, dir, System.getenv())
                    val argv = if (test) goDebugTestArgs(listOf("-run=^TestOnly$"), emptyList()) else emptyList()
                    dap.initialize(false, goDapLaunch(binary, dir, argv))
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
                    dap.request("next", dapObject("threadId" to thread))
                    await("stopped")
                    check(frame().number("line") == 6)
                    dap.request("continue", dapObject("threadId" to thread))
                    check(await("exited").number("exitCode") == 0)
                    await("terminated")
                    dap.disconnect(true)
                }
                println("Go real Delve DAP ${if (test) "test" else "main"} PASS")
            }
        } finally { dir.toFile().deleteRecursively() }
    }
}
