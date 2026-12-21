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
    private val initialized = CompletableFuture<Unit>()

    fun local(executable: String, directory: Path, environment: Map<String, String>) {
        val process = ProcessBuilder(executable, "dap", "--listen=127.0.0.1:0").apply {
            directory(directory.toFile())
            environment().apply { clear(); putAll(environment) }
            redirectError(ProcessBuilder.Redirect.DISCARD)
        }.start()
        child = process
        val banner = CompletableFuture<Int>()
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

    fun initialize(attach: Boolean, args: JsonObject): JsonObject {
        args.addProperty("showRegisters", true)
        val capabilities = request("initialize", dapObject("adapterID" to "go", "clientID" to "OpenIDE",
            "linesStartAt1" to true, "columnsStartAt1" to true, "pathFormat" to "path",
            "supportsVariableType" to true, "supportsVariablePaging" to true, "supportsMemoryReferences" to true))
        request(if (attach) "attach" else "launch", args, 30)
        initialized.get(5, TimeUnit.SECONDS)
        return capabilities
    }

    fun disconnect(terminate: Boolean) {
        try { request("disconnect", dapObject("terminateDebuggee" to terminate), 3) }
        finally { close() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        child?.let { if (!it.waitFor(2, TimeUnit.SECONDS)) goStopBoundedProcess(it) }
    }
}

internal fun goDebugCompile(test: Boolean, flags: List<String>, binary: Path, targets: List<String>): List<String> {
    require(!test || goSinglePackageTarget(targets)) { "Debug one test package at a time" }
    return (if (test) listOf("test", "-c") else listOf("build")) + flags +
        listOf("-gcflags=all=-N -l", "-o", binary.toString()) + targets
}

internal fun goDebugTestArgs(options: List<String>, arguments: List<String>): List<String> =
    options.map {
        require(goFlagName(it) in setOf("run", "bench", "count", "timeout")) { "Unsupported test option for Debug" }
        "-test." + it.removePrefix("-")
    } + arguments

internal fun goDapLaunch(binary: Path, cwd: Path, arguments: List<String>) = dapObject(
    "mode" to "exec", "program" to binary.toString(), "args" to arguments,
    "cwd" to cwd.toString(), "outputMode" to "remote")
