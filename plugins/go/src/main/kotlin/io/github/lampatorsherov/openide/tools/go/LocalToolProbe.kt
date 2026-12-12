package io.github.lampatorsherov.openide.tools.go

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.intellij.openapi.progress.ProgressIndicator
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Explicit, local, disposable fixture only. Not a production execution or DAP implementation. */
internal object LocalToolProbe {
    private val gson = Gson()
    private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
    private val suffix = if (windows) ".exe" else ""
    private data class Tool(val path: Path?, val source: String)
    private data class Result(val exit: Int?, val output: String)

    private fun path(value: String?) = goAbsoluteHostPath(value)
    private fun usable(p: Path?): Boolean = p != null && Files.isRegularFile(p) && Files.isExecutable(p)
    private fun discover(name: String, explicit: String?, extra: List<Path>): Tool {
        if (!explicit.isNullOrBlank()) {
            val p = path(explicit)
            return Tool(p?.takeIf(::usable), "manual override${if (usable(p)) "" else " invalid"}")
        }
        val parent = GoToolchain.parentEnvironment().entries.associate { GoHost.current().key(it.key) to it.value }
        val dirs = goHostPathEntries(parent["PATH"])
        val found = (dirs + extra).distinct().firstNotNullOfOrNull { dir -> dir.resolve(name + suffix).takeIf(::usable) }
        return Tool(found, if (found != null) "PATH or known tool directory" else "not found")
    }
    private fun kill(p: Process) {
        p.descendants().use { children -> children.forEach { it.destroyForcibly() } }
        if (p.isAlive) p.destroyForcibly()
        p.waitFor(2, TimeUnit.SECONDS)
    }
    private fun boundedOutput(file: Path): String = Files.newInputStream(file).use { it.readNBytes(1024 * 1024).toString(StandardCharsets.UTF_8) }
    private fun command(exe: Path, args: List<String>, dir: Path, indicator: ProgressIndicator, timeoutSeconds: Long = 15): Result {
        val output = Files.createTempFile(dir, "tool-", ".txt")
        val process = ProcessBuilder(listOf(exe.toString()) + args).directory(dir.toFile())
            .redirectErrorStream(true).redirectOutput(output.toFile()).apply {
                environment().clear(); environment().putAll(GoToolchain.parentEnvironment())
            }.start()
        try {
            process.outputStream.close()
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                indicator.checkCanceled()
                if (System.nanoTime() >= end) return Result(null, "TIMEOUT")
            }
            return Result(process.exitValue(), boundedOutput(output))
        } finally { kill(process); Files.deleteIfExists(output) }
    }

    fun run(indicator: ProgressIndicator): String = buildString {
        val dir = Files.createTempDirectory("openide-go-probe-")
        try {
            val explicit = ProbeSettings.get("go")
            val selected = GoToolchain.resolve("go", explicit)?.let(Path::of)
            val go = Tool(selected, if (explicit.isNotBlank()) "manual override" else if (selected != null) "PATH or GOROOT" else "not found")
            appendLine("Go: ${go.source}")
            val bins = mutableListOf<Path>()
            val parent = GoToolchain.parentEnvironment().entries.associate { GoHost.current().key(it.key) to it.value }
            path(parent["GOBIN"])?.let(bins::add)
            goHostPathEntries(parent["GOPATH"]).map { it.resolve("bin") }.let(bins::addAll)
            path(System.getProperty("user.home"))?.resolve("go/bin")?.let(bins::add)
            if (go.path != null) {
                val version = command(go.path, listOf("version"), dir, indicator)
                appendLine("Go version response recognized: ${version.output.lineSequence().any { it.startsWith("go version ") }}; exit=${version.exit}")
                val env = command(go.path, listOf("env", "GOBIN", "GOPATH"), dir, indicator)
                if (env.exit == 0) {
                    val lines = env.output.lines()
                    path(lines.getOrNull(0)?.trim())?.let(bins::add)
                    lines.getOrNull(1)?.split(java.io.File.pathSeparator)?.mapNotNull { path(it.trim())?.resolve("bin") }?.let(bins::addAll)
                }
            }
            val gopls = discover("gopls", configuredGopls(), bins)
            val dlv = discover("dlv", ProbeSettings.get("dlv"), bins)
            appendLine("gopls: ${gopls.source}")
            gopls.path?.let { val r = command(it, listOf("version"), dir, indicator); appendLine("gopls version response recognized: ${r.output.lineSequence().any { line -> line.contains("gopls") }}; exit=${r.exit}") }
            appendLine("Delve: ${dlv.source}")
            dlv.path?.let { val r = command(it, listOf("version"), dir, indicator); appendLine("Delve version response recognized: ${r.output.lineSequence().any { line -> line.startsWith("Version:") }}; exit=${r.exit}") }
            if (go.path == null) { appendLine("SKIP build/test/DAP: Go missing"); return@buildString }
            // Fixed file-list build/test: no user source, no module graph/dependency download.
            val source = dir.resolve("main.go")
            val test = dir.resolve("main_test.go")
            val exe = dir.resolve("probe" + suffix)
            Files.writeString(source, "package main\nimport \"os\"\nfunc main(){\n x:=41\n x++\n if x!=42 { panic(\"bad\") }\n if len(os.Args)==3 && os.Args[1]==\"a b\" && os.Args[2]==\"\" { println(\"argv-ok\") }\n}\n")
            Files.writeString(test, "package main\nimport \"testing\"\nfunc TestProbe(t *testing.T){ t.Run(\"child\",func(t *testing.T){}) }\n")
            val build = command(go.path, listOf("build", "-gcflags=all=-N -l", "-o", exe.toString(), "main.go"), dir, indicator, 60)
            appendLine("Build: exit=${build.exit}; binary=${Files.isRegularFile(exe)}")
            if (build.exit == 0 && Files.isRegularFile(exe)) {
                val run = command(exe, listOf("a b", ""), dir, indicator)
                appendLine("Run: exit=${run.exit}; argv preserved=${run.output.contains("argv-ok")}")
            }
            val tests = command(go.path, listOf("test", "-json", "-count=1", "main.go", "main_test.go"), dir, indicator, 60)
            val events = tests.output.lineSequence().mapNotNull { line ->
                try { gson.fromJson(line, JsonObject::class.java) } catch (_: Exception) { null }
            }.toList()
            val passed = events.filter { it.get("Action")?.asString == "pass" }.mapNotNull { it.get("Test")?.asString }
            appendLine("go test -json: exit=${tests.exit}; test=${"TestProbe" in passed}; subtest=${"TestProbe/child" in passed}")
            if (build.exit == 0 && Files.isRegularFile(exe) && dlv.path != null) {
                section(this, "Delve DAP protocol (not XDebugger UI)") { dap(dlv.path, dir, exe, source, indicator) }
            } else appendLine("SKIP DAP: Delve or debug binary unavailable")
            appendLine("No installations or changes to Go environment were requested; no production project executed.")
        } catch (e: com.intellij.openapi.progress.ProcessCanceledException) { throw e }
        catch (e: Exception) { appendLine("Tool probe failure: ${e.javaClass.simpleName}; stage above is last completed") }
        finally {
            Files.walk(dir).use { files -> files.sorted(Comparator.reverseOrder()).forEach { try { Files.deleteIfExists(it) } catch (_: Exception) {} } }
        }
    }

    private fun dap(dlv: Path, dir: Path, exe: Path, source: Path, indicator: ProgressIndicator): String = buildString {
        val log = dir.resolve("dap-output.txt")
        val process = ProcessBuilder(dlv.toString(), "dap", "--listen=127.0.0.1:0").directory(dir.toFile())
            .redirectErrorStream(true).redirectOutput(log.toFile()).apply {
                environment().clear(); environment().putAll(GoToolchain.parentEnvironment())
            }.start()
        try {
            process.outputStream.close()
            val listening = Regex("DAP server listening at: 127\\.0\\.0\\.1:(\\d+)")
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var port: Int? = null
            while (port == null && process.isAlive && System.nanoTime() < end) {
                indicator.checkCanceled()
                port = listening.find(boundedOutput(log))?.groupValues?.get(1)?.toIntOrNull()
                if (port == null) Thread.sleep(100)
            }
            if (port == null) { appendLine("FAIL: no loopback DAP listener"); return@buildString }
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 3000)
                socket.soTimeout = 1000
                val peer = DapPeer(socket, indicator)
                val init = peer.request("initialize", mapOf("adapterID" to "go", "linesStartAt1" to true, "columnsStartAt1" to true, "pathFormat" to "path"))
                appendLine("Initialize: PASS; capabilities advertised=${init.has("body")}")
                val launch = peer.send("launch", mapOf("mode" to "exec", "program" to exe.toString(), "cwd" to dir.toString(), "stopOnEntry" to false))
                peer.awaitEvent("initialized", launch)
                val bp = peer.request("setBreakpoints", mapOf("source" to mapOf("path" to source.toString()), "breakpoints" to listOf(mapOf("line" to 5))))
                val verified = bp.getAsJsonObject("body").getAsJsonArray("breakpoints").get(0).asJsonObject.get("verified").asBoolean
                appendLine("Breakpoint verified: $verified")
                peer.request("configurationDone", emptyMap())
                peer.response(launch)
                val stopped = peer.awaitEvent("stopped").getAsJsonObject("body")
                appendLine("Stopped event received; breakpoint=${stopped.get("reason")?.asString == "breakpoint"}")
                val tid = stopped.get("threadId").asInt
                val threads = peer.request("threads", emptyMap()).getAsJsonObject("body").getAsJsonArray("threads")
                val frames = peer.request("stackTrace", mapOf("threadId" to tid, "levels" to 10)).getAsJsonObject("body").getAsJsonArray("stackFrames")
                val frame = frames.get(0).asJsonObject.get("id").asInt
                val scopes = peer.request("scopes", mapOf("frameId" to frame)).getAsJsonObject("body").getAsJsonArray("scopes")
                val ref = scopes.get(0).asJsonObject.get("variablesReference").asInt
                val vars = peer.request("variables", mapOf("variablesReference" to ref)).getAsJsonObject("body").getAsJsonArray("variables")
                val evaluated = peer.request("evaluate", mapOf("expression" to "x", "frameId" to frame, "context" to "watch")).getAsJsonObject("body").get("result").asString
                appendLine("threads=${threads.size()}; frames=${frames.size()}; scopes=${scopes.size()}; variables=${vars.size()}; x equals expected fixture value=${evaluated == "41"}")
                peer.request("next", mapOf("threadId" to tid)); peer.awaitEvent("stopped")
                appendLine("Step over: PASS")
                peer.request("disconnect", mapOf("terminateDebuggee" to true))
                appendLine("Disconnect: PASS")
            }
        } catch (e: com.intellij.openapi.progress.ProcessCanceledException) { throw e }
        catch (e: Exception) { appendLine("DAP failure: ${e.javaClass.simpleName}; stage above is last completed") }
        finally { kill(process) }
    }
}

/** Tiny diagnostic peer, only the fixed requests above; no IDE debugger implementation. */
private class DapPeer(private val socket: Socket, private val indicator: ProgressIndicator) {
    private val input = BufferedInputStream(socket.getInputStream())
    private val output = socket.getOutputStream()
    private val gson = Gson()
    private val pending = ArrayList<JsonObject>()
    private var seq = 0
    private val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(35)
    fun send(command: String, args: Map<String, Any>): Int {
        val id = ++seq
        val bytes = gson.toJson(mapOf("seq" to id, "type" to "request", "command" to command, "arguments" to args)).toByteArray(StandardCharsets.UTF_8)
        output.write("Content-Length: ${bytes.size}\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)); output.write(bytes); output.flush()
        return id
    }
    fun request(command: String, args: Map<String, Any>) = response(send(command, args))
    fun response(id: Int): JsonObject = take { it.get("type")?.asString == "response" && it.get("request_seq")?.asInt == id }.also {
        check(it.get("success")?.asBoolean == true) { "DAP request $id failed" }
    }
    fun awaitEvent(name: String, launch: Int? = null): JsonObject = take {
        if (launch != null && it.get("type")?.asString == "response" && it.get("request_seq")?.asInt == launch) {
            check(it.get("success")?.asBoolean == true) { "DAP launch failed" }
        }
        it.get("type")?.asString == "event" && it.get("event")?.asString == name
    }
    private fun take(match: (JsonObject) -> Boolean): JsonObject {
        val index = pending.indexOfFirst(match)
        if (index >= 0) return pending.removeAt(index)
        while (pending.size < 256) {
            indicator.checkCanceled()
            val message = read()
            if (match(message)) return message
            pending.add(message)
        }
        error("Too many DAP messages")
    }
    private fun byte(): Int {
        while (System.nanoTime() < deadline) {
            indicator.checkCanceled()
            try { return input.read().also { check(it >= 0) { "DAP EOF" } } }
            catch (_: java.net.SocketTimeoutException) { }
        }
        error("DAP timeout")
    }
    private fun read(): JsonObject {
        val header = ByteArrayOutputStream()
        var tail = 0
        while (header.size() < 8192) {
            val b = byte(); header.write(b); tail = (tail shl 8) or b
            if (tail == 0x0d0a0d0a) break
        }
        require(tail == 0x0d0a0d0a) { "DAP header too large" }
        val n = Regex("(?im)^Content-Length: *(\\d+)\\r?$").find(header.toString(StandardCharsets.US_ASCII))?.groupValues?.get(1)?.toIntOrNull() ?: error("Invalid DAP header")
        require(n in 1..(2 * 1024 * 1024))
        val body = ByteArray(n) { byte().toByte() }
        return gson.fromJson(body.toString(StandardCharsets.UTF_8), JsonObject::class.java)
    }
}
