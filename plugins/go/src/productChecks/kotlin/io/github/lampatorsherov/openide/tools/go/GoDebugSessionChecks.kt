package io.github.lampatorsherov.openide.tools.go

import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object GoDebugSessionChecks {
    fun run() {
        val opts = GoDebugOptions(stopOnEntry = true, globals = true, hideSystem = true, registers = false,
            stackDepth = 12, stringBytes = 777, pprofLabels = listOf("worker", "queue"))
        check(GoDebugOptions.read { opts.fields().getValue(it) } == opts)
        check(GoDebugOptions.read { "" } == GoDebugOptions())
        check(runCatching { GoDebugOptions(stackDepth = 0) }.isFailure)
        check(runCatching { GoDebugOptions(stringBytes = 65537) }.isFailure)
        val pid = if (ProcessHandle.current().pid() == 42L) 43 else 42
        val args = goAttachArgs(pid)
        check(args == dapObject("mode" to "local", "processId" to pid))
        check(runCatching { goAttachArgs(0) }.isFailure)
        check(runCatching { goAttachArgs(ProcessHandle.current().pid().toInt()) }.isFailure)
        check(goAttachArgs(null) == dapObject("mode" to "remote"))
        opts.configure(args)
        for (target in listOf(args, goAttachArgs(null), dapObject("mode" to "exec"), dapObject("mode" to "core"))) {
            opts.configure(target)
            check(target.getAsJsonArray("showPprofLabels").map { it.asString } == opts.pprofLabels)
        }
        check(goPprofLabelKeys("*") == listOf("*"))
        for (bad in listOf("*,worker", "a,a", "a,,b", "a\nb", "a".repeat(129), (1..17).joinToString(","))) {
            check(runCatching { goPprofLabelKeys(bad) }.isFailure)
            check(GoDebugOptions.read { if (it == "debug.pprofLabels") bad else "" }.pprofLabels.isEmpty())
        }
        check(args.supports("stopOnEntry") && args.supports("showGlobalVariables") && args.supports("hideSystemGoroutines"))
        check(!args.supports("showRegisters") && args.number("stackTraceDepth") == 12 && args.number("maxStringLen") == 777)
        val core = dapObject("mode" to "core")
        GoDebugOptions().configure(core)
        check(!core.has("showPprofLabels"))
        check(core.supports("stopOnEntry") && core.supports("showRegisters"))
        check(goSelectedThread(listOf(dapObject("id" to 1), dapObject("id" to 17, "name" to "* worker")), 1) == 17)

        val dir = Files.createTempDirectory("Go source mappings ")
        try {
            val inner = Files.createDirectory(dir.resolve("inner"))
            val parent = GoSourceMapping(dir.toString(), "/src")
            val child = GoSourceMapping(inner.toString(), "/src/app")
            val rows = goSourceMappings(listOf(child, parent))
            args.addSourceMappings(rows)
            check(args.items("substitutePath").map { it.text("to") } == listOf("/src/app", "/src"))
            check(args.items("substitutePath").first().text("from") == inner.toString().replace('\\', '/'))
            check(goSourceMappings(listOf(GoSourceMapping("", ""))).isEmpty())
            for (invalid in listOf(listOf(parent, child), listOf(child, child), listOf(parent.copy(to = "")),
                listOf(child, parent.copy(to = "/src/app")), listOf(parent.copy(from = "relative"))))
                check(runCatching { goSourceMappings(invalid) }.isFailure)
            check(runCatching { args.addSourceMappings(listOf(child.copy(from = dir.resolve("absent").toString()))) }.isFailure)
        } finally { dir.toFile().deleteRecursively() }

        check(goDebugHover("v.поле.x()", 7) == GoHoverSpan(0, 8))
        check(goDebugHover("a().x", 4) == null && goDebugHover("a[i].x", 5) == null)
        check(goDebugHover("call fn()", 6) == GoHoverSpan(5, 7))
        check(goInlineNames("p.x = x + 1 // y", GoIndent.State.CODE) == mapOf("p" to 0, "x" to 6))
        check(goInlineNames("hidden */ v = \"s\"", GoIndent.State.BLOCK) == mapOf("v" to 10))
        check(goInlineNames("x".repeat(4097), GoIndent.State.CODE).isEmpty())
        check(goDebugTestArgs(listOf("-fuzz=^FuzzRead$/seed#1", "-fuzztime=10s", "-count=2"), listOf("a b")) ==
            listOf("-test.run=^FuzzRead$/^seed#1$", "-test.count=2", "a b"))
        for (invalid in listOf("", ".*", "TestOnly", "FuzzRead/.*", "FuzzRead|TestOther", "FuzzRead/a/b"))
            check(runCatching { goDebugCorpusPattern(invalid) }.isFailure)
        val input = GoProcessInput()
        val closed = CompletableFuture<String>()
        input.write("до ".toByteArray())
        input.connect(object : ByteArrayOutputStream() {
            override fun close() { closed.complete(toByteArray().decodeToString()) }
        })
        input.write("старта\n".toByteArray())
        input.close()
        check(closed.get(3, TimeUnit.SECONDS) == "до старта\n")
        check(runCatching { input.write(1) }.isFailure)
        val full = GoProcessInput()
        repeat(64) { full.write(1) }
        check(runCatching { full.write(2) }.isFailure)
        full.abort()
        check(runCatching { full.write(3) }.isFailure)
        connectionLoss(false)
        connectionLoss(true)
        println("Go DAP attach, cancellation, console and editor checks PASS")
    }

    private fun connectionLoss(cancel: Boolean) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val disconnected = CompletableFuture<Unit>()
            GoDap { event, _ -> if (event == "disconnected") disconnected.complete(Unit) }.use { dap ->
                dap.connect(server.localPort)
                server.accept().use { peer ->
                    peer.soTimeout = 4000
                    val done = CompletableFuture<Throwable?>()
                    Thread.ofVirtual().start {
                        done.complete(runCatching { dap.request("threads", seconds = 30) }.exceptionOrNull())
                    }
                    check(readGoDap(peer.getInputStream()).text("command") == "threads")
                    if (cancel) dap.cancel() else peer.shutdownOutput()
                    check(done.get(4, TimeUnit.SECONDS) != null)
                    disconnected.get(4, TimeUnit.SECONDS)
                    check(runCatching { dap.request("threads") }.isFailure)
                    check(!dap.disconnect(false))
                }
            }
        }
    }
}
