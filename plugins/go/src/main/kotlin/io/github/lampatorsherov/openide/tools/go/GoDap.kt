package io.github.lampatorsherov.openide.tools.go

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private val dapJson = Gson()
internal fun dapObject(vararg fields: Pair<String, Any?>): JsonObject = dapJson.toJsonTree(mapOf(*fields)).asJsonObject
internal fun JsonObject.items(name: String): List<JsonObject> = getAsJsonArray(name)?.map { it.asJsonObject }.orEmpty()
internal fun JsonObject.number(name: String) = get(name)?.asInt ?: 0
internal fun JsonObject.text(name: String) = get(name)?.asString.orEmpty()
private const val MAX_FRAME = 8 * 1024 * 1024

internal fun readGoDap(input: InputStream): JsonObject {
    val header = StringBuilder()
    while (!header.endsWith("\r\n\r\n")) {
        check(header.length < 4096) { "Oversized DAP header" }
        val byte = input.read()
        if (byte < 0) throw EOFException()
        header.append(byte.toChar())
    }
    val length = header.lines().filter { it.startsWith("Content-Length:", true) }.single()
        .substringAfter(':').trim().toInt()
    check(length in 1..MAX_FRAME)
    val bytes = input.readNBytes(length)
    if (bytes.size != length) throw EOFException()
    return JsonParser.parseString(bytes.decodeToString(throwOnInvalidSequence = true)).asJsonObject
}

internal fun writeGoDap(output: OutputStream, message: JsonObject) {
    val body = message.toString().toByteArray()
    check(body.size in 1..MAX_FRAME)
    output.write("Content-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
    output.write(body)
    output.flush()
}

internal class GoDapRejected(command: String) : IOException("Delve rejected $command")

/** One serialized request owner, one reader. Events may precede the corresponding response.
 * Never pass raw adapter errors, arguments, or variables to the IDE log. */
internal class GoDap(private val event: (String, JsonObject) -> Unit) : AutoCloseable {
    private val socket = Socket()
    private var child: Process? = null
    private var sequence = 0
    private val pending = AtomicReference<CompletableFuture<JsonObject>?>()
    private val closed = AtomicBoolean()
    private val stopping = AtomicBoolean()
    private val lost = AtomicBoolean()
    private val banner = CompletableFuture<Int>()
    private val initialized = CompletableFuture<Unit>()

    /** Keep an idle connection usable for disconnect. Bound the remaining wait for an
     * in-flight operation even if the adapter no longer reads or responds. */
    fun cancel() {
        if (!stopping.compareAndSet(false, true)) return
        banner.cancel(false)
        initialized.cancel(false)
        pending.get()?.orTimeout(1, TimeUnit.SECONDS)
    }

    fun local(executable: String, directory: Path, environment: Map<String, String>, stdin: GoProcessInput? = null) {
        check(!stopping.get())
        val process = ProcessBuilder(executable, "dap", "--listen=127.0.0.1:0").apply {
            directory(directory.toFile())
            environment().apply { clear(); putAll(environment) }
            redirectError(ProcessBuilder.Redirect.DISCARD)
        }.start()
        child = process
        stdin?.connect(process.outputStream)
        Thread.ofVirtual().name("Go Delve startup").start {
            try {
                process.inputStream.buffered().use { input ->
                    val line = StringBuilder()
                    while (true) {
                        val byte = input.read()
                        if (byte == 10) break
                        check(byte >= 0 && line.length < 256)
                        line.append(byte.toChar())
                    }
                    val match = Regex("""DAP server listening at: 127\.0\.0\.1:(\d+)""").matchEntire(line.toString().trimEnd())
                    banner.complete(checkNotNull(match).groupValues[1].toInt())
                    input.transferTo(OutputStream.nullOutputStream())
                }
            } catch (e: Exception) { banner.completeExceptionally(e) }
        }
        connect(banner.get(5, TimeUnit.SECONDS))
    }

    /** Remote headless sessions use an existing local tunnel. No remote shell or external listener. */
    fun connect(port: Int) {
        require(port in 1..65535)
        check(!stopping.get())
        socket.connect(InetSocketAddress("127.0.0.1", port), 4000)
        socket.tcpNoDelay = true
        Thread.ofVirtual().name("Go Delve DAP reader").start {
            try {
                val input = socket.getInputStream().buffered()
                while (!closed.get()) {
                    val message = readGoDap(input)
                    when (message.text("type")) {
                        "response" -> check(checkNotNull(pending.get()).complete(message))
                        "event" -> when (val name = message.text("event")) {
                            "initialized" -> initialized.complete(Unit)
                            else -> event(name, message.getAsJsonObject("body") ?: JsonObject())
                        }
                        else -> error("Unexpected DAP message")
                    }
                }
            } catch (_: Exception) {
                lost.set(true)
                pending.get()?.completeExceptionally(EOFException())
                initialized.completeExceptionally(EOFException())
                if (!closed.get()) event("disconnected", JsonObject())
            }
        }
    }

    fun request(command: String, args: JsonObject = JsonObject(), seconds: Long = 10): JsonObject {
        val reply = CompletableFuture<JsonObject>()
        check(!closed.get() && pending.compareAndSet(null, reply))
        try {
            if (lost.get()) throw EOFException()
            if (stopping.get() && command != "disconnect") throw java.util.concurrent.CancellationException()
            val seq = ++sequence
            val message = dapObject("seq" to seq, "type" to "request", "command" to command, "arguments" to args)
            // Bound writes as well as reads, including an unresponsive forwarded connection.
            val timer = reply.orTimeout(seconds, TimeUnit.SECONDS)
            timer.whenComplete { _, failure -> if (failure != null) runCatching { socket.close() } }
            writeGoDap(socket.getOutputStream(), message)
            val response = timer.get()
            check(response.number("request_seq") == seq && response.text("command") == command)
            if (response.get("success")?.asBoolean != true) throw GoDapRejected(command)
            return response.getAsJsonObject("body") ?: JsonObject()
        } finally { pending.compareAndSet(reply, null) }
    }

    fun initialize(attach: Boolean, args: JsonObject, options: GoDebugOptions = GoDebugOptions()): JsonObject {
        options.configure(args)
        val capabilities = request("initialize", dapObject("adapterID" to "go", "clientID" to "OpenIDE",
            "linesStartAt1" to true, "columnsStartAt1" to true, "pathFormat" to "path",
            "supportsVariableType" to true, "supportsVariablePaging" to true, "supportsMemoryReferences" to true))
        request(if (attach) "attach" else "launch", args, 30)
        initialized.get(5, TimeUnit.SECONDS)
        return capabilities
    }

    fun disconnect(terminate: Boolean): Boolean {
        try {
            if (!socket.isConnected || socket.isClosed || lost.get()) return false
            request("disconnect", dapObject("terminateDebuggee" to terminate), 3)
            return true
        } finally { close() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        cancel()
        runCatching { socket.close() }
        child?.let { if (!it.waitFor(2, TimeUnit.SECONDS)) goStopBoundedProcess(it) }
    }
}

internal fun goDebugCompile(test: Boolean, flags: List<String>, binary: Path, targets: List<String>,
                            testFiles: List<Path> = emptyList()): List<String> {
    if (testFiles.isEmpty()) {
        require(!test || goSinglePackageTarget(targets)) { "Debug one test package at a time" }
    } else {
        // The package probe uses ".". Never let that placeholder reach go test -c.
        val files = targets.map { Path.of(it) }
        require(test && files.distinct().size == files.size && files.all {
            it.isAbsolute && it.parent == testFiles.first().parent && it.fileName.toString().endsWith(".go")
        } && files.filter { it.fileName.toString().endsWith("_test.go") } == testFiles) {
            "Debug requires exactly the selected tests and active sources in one directory"
        }
    }
    return (if (test) listOf("test", "-c") else listOf("build")) + flags +
        listOf("-gcflags=all=-N -l", "-o", binary.toString()) + targets
}

internal fun goDebugTestArgs(options: List<String>, arguments: List<String>): List<String> =
    options.mapNotNull {
        when (goFlagName(it)) {
            "run", "bench", "count", "timeout" -> "-test." + it.removePrefix("-")
            // Debug replays the corpus in the test binary. Mutation starts independent worker processes.
            "fuzz" -> "-test.run=" + goDebugCorpusPattern(it.substringAfter('=', ""))
            "fuzztime" -> null
            else -> throw IllegalArgumentException("Unsupported test option for Debug")
        }
    } + arguments

internal fun goDapLaunch(binary: Path, cwd: Path, arguments: List<String>) = dapObject(
    "mode" to "exec", "program" to binary.toString(), "args" to arguments,
    "cwd" to cwd.toString(), "outputMode" to "remote")

/** The IDE reads ProcessHandler.processInput once when attaching its console, before compilation.
 * Only the dedicated writer touches the pipe. Never block the EDT or the DAP command worker. */
internal class GoProcessInput : OutputStream() {
    private val queue = java.util.concurrent.ArrayBlockingQueue<ByteArray>(65)
    private val end = ByteArray(0)
    private var ended = false
    private var connected = false

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    @Synchronized override fun write(b: ByteArray, off: Int, len: Int) {
        java.util.Objects.checkFromIndexSize(off, len, b.size)
        if (ended) throw IOException("Go process input closed")
        if (len == 0) return
        if (len > 8192 || queue.remainingCapacity() <= 1) throw IOException("Go process input buffer full")
        queue.add(b.copyOfRange(off, off + len))
    }

    @Synchronized fun connect(pipe: OutputStream) {
        check(!connected)
        connected = true
        Thread.ofVirtual().name("Go process input").start {
            try {
                pipe.use {
                    while (true) {
                        val bytes = queue.take()
                        if (bytes === end) break
                        it.write(bytes)
                        it.flush()
                    }
                }
            } catch (_: IOException) {
                // A target can exit or close stdin independently.
            } finally { abort() }
        }
    }

    @Synchronized override fun close() {
        if (!ended) {
            ended = true
            queue.add(end)
        }
    }

    @Synchronized fun abort() {
        ended = true
        queue.clear()
        queue.add(end)
    }
}
