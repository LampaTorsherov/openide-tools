package io.github.lampatorsherov.openide.tools.go

import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.time.Duration
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

internal class GoTraceCapture(val application: GoApplicationProfile?) : GoProfileCapture

internal enum class GoTraceProblem(val message: String) {
    EMPTY("Empty trace"),
    INVALID("Invalid trace data"),
    INCOMPLETE("Incomplete trace"),
    UNSUPPORTED("Unsupported trace version or SDK output format"),
    SDK("Go SDK trace decoder unavailable"),
    LIMIT("Trace decoder resource limit reached")
}

internal enum class GoTraceProfile(val flag: String, private val description: String) {
    NET("net", "Network wait"), SYNC("sync", "Synchronization wait"),
    SYSCALL("syscall", "System calls"), SCHED("sched", "Scheduler latency");

    override fun toString() = "$description ($flag)"
}

internal data class GoTraceOrigin(val id: UUID, val kind: GoTraceProfile, val recordedMillis: Long)

internal class GoTraceFailure(val problem: GoTraceProblem) : Exception(problem.message)

internal class GoTrace private constructor(val id: UUID, val bytes: ByteArray, val events: List<GoTraceEvent>, val problem: GoTraceProblem?) {
    val counts = events.groupingBy { it.kind }.eachCount().toList().sortedByDescending { it.second }
    val summary = problem?.message ?: (events.size.toString() + " events in " +
        (events.last().time - events.first().time) + " ns")

    fun save(path: Path) = exportGoRecording(path, bytes)

    fun profile(kind: GoTraceProfile, sdk: GoInvocation, cwd: Path, check: () -> Unit = {}): GoPprof {
        require(problem == null)
        val data = runTrace(bytes, sdk, cwd, "-pprof=${kind.flag}", check) { input, _ ->
            val limit = 32 * 1024 * 1024
            input.readNBytes(limit + 1).also { if (it.size > limit) throw TraceLimit() }
        }
        check()
        val origin = GoTraceOrigin(id, kind, traceRecordedMillis(events.first()))
        return GoPprof.parse(data, check).withOrigin(origin)
    }

    companion object {
        private const val INPUT = 16 * 1024 * 1024
        private const val STDERR = 65536

        fun read(path: Path, sdk: GoInvocation?, cwd: Path, check: () -> Unit = {}): GoTrace {
            check()
            require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) <= INPUT)
            val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(INPUT + 1) }
            require(bytes.size <= INPUT)
            check()
            return decode(UUID.randomUUID(), bytes, sdk, cwd, check)
        }

        fun decode(id: UUID, bytes: ByteArray, sdk: GoInvocation?, cwd: Path, check: () -> Unit): GoTrace {
            require(bytes.size <= INPUT)
            fun problem(reason: GoTraceProblem) = GoTrace(id, bytes, emptyList(), reason)
            if (bytes.isEmpty()) return problem(GoTraceProblem.EMPTY)
            val header = String(bytes, 0, minOf(16, bytes.size), Charsets.US_ASCII)
            if (bytes.size < 16 && ("go 1.".startsWith(header) || header.startsWith("go 1.")))
                return problem(GoTraceProblem.INCOMPLETE)
            if (!header.matches(Regex("go 1\\.[0-9]{2} trace\\x00{3}"))) return problem(GoTraceProblem.INVALID)
            if (bytes.size == 16) return problem(GoTraceProblem.INCOMPLETE)
            if (sdk == null) return problem(GoTraceProblem.SDK)

            return try {
                val events = runTrace(bytes, sdk, cwd, "-d=parsed", check, ::goTraceEvents)
                GoTrace(id, bytes, events, null)
            } catch (e: GoTraceFailure) { problem(e.problem) }
        }

        // Both views consume a private copy of the exact snapshot Save writes.
        private fun <T : Any> runTrace(bytes: ByteArray, sdk: GoInvocation, cwd: Path, option: String,
                                       check: () -> Unit, decode: (InputStream, () -> Unit) -> T): T {
            fun problem(reason: GoTraceProblem): Nothing = throw GoTraceFailure(reason)
            check()
            try {
                val dir = Files.createTempDirectory("go-trace-")
                val copy = dir.resolve("input.trace")
                try {
                    Files.write(copy, bytes, CREATE_NEW)
                    check()
                    val command = sdk.command(GoCommandIntent.TOOL, cwd, listOf("tool", "trace", option, copy.toAbsolutePath().toString()))
                    val process = ProcessBuilder(command.argv).directory(command.cwd.toFile()).apply {
                        environment().apply { clear(); putAll(command.environment) }
                    }.start()
                    val stop = AtomicBoolean()
                    val overflow = AtomicBoolean()
                    val output = FutureTask {
                        try {
                            process.inputStream.use { input -> decode(input) { if (stop.get()) throw InterruptedException() } }
                        } catch (_: TraceLimit) {
                            overflow.set(true)
                            null
                        } catch (_: IllegalArgumentException) { null }
                    }
                    val errors = FutureTask {
                        process.errorStream.use { it.readNBytes(STDERR + 1) }.also { if (it.size > STDERR) overflow.set(true) }
                    }
                    try {
                        Thread.startVirtualThread(output)
                        Thread.startVirtualThread(errors)
                        val exit = goWaitBounded(process, Duration.ofSeconds(30), overflow::get, check)
                        if (exit.limit != null) problem(GoTraceProblem.LIMIT)
                        val error = errors.get(1, TimeUnit.SECONDS).toString(Charsets.UTF_8).lowercase()
                        val result = output.get(1, TimeUnit.SECONDS)
                        check()
                        if (overflow.get()) problem(GoTraceProblem.LIMIT)
                        if (exit.exitCode != 0) problem(when {
                            "full batch" in error || "eof" in error || "truncated" in error -> GoTraceProblem.INCOMPLETE
                            "unsupported" in error || "invalid debug mode" in error || "invalid value" in error ||
                                "flag provided but not defined" in error -> GoTraceProblem.UNSUPPORTED
                            "no such tool" in error || "go: " in error -> GoTraceProblem.SDK
                            else -> GoTraceProblem.INVALID
                        })
                        return result ?: problem(GoTraceProblem.UNSUPPORTED)
                    } finally {
                        stop.set(true)
                        goStopBoundedProcess(process)
                    }
                } finally {
                    Files.deleteIfExists(copy)
                    Files.deleteIfExists(dir)
                }
            } catch (_: IOException) { problem(GoTraceProblem.SDK) }
            catch (_: TimeoutException) { problem(GoTraceProblem.LIMIT) }
            catch (_: java.util.concurrent.ExecutionException) { problem(GoTraceProblem.UNSUPPORTED) }
        }
    }
}

internal data class GoTraceFrame(val function: String, val file: String, val line: Int)
internal class GoTraceEvent(val thread: Long, val processor: Long, val goroutine: Long, val kind: String,
                            val time: Long, val details: String, val strings: List<String>) {
    var stack: List<GoTraceFrame> = emptyList()
    var transitionStack: List<GoTraceFrame> = emptyList()
}

private class TraceLimit : RuntimeException()
private val traceHeader = Regex("""M=(-?\d+) P=(-?\d+) G=(-?\d+) ([A-Za-z]+) Time=(\d+) (.+)""")
private val traceSync = Regex("""N=(\d+)(?: Trace=\d+ Mono=-?\d+ Wall=\S+)?""")
private val traceState = Regex("""(GoID|ProcID)=\d+ ([A-Za-z]+)->([A-Za-z]+) Reason=""")
private val traceTask = Regex("""ID=\d+ Parent=\d+ Type=""")
private val traceRegion = Regex("""Task=\d+ Type=""")
private val traceLog = Regex("""Task=\d+ Category=""")
private val tracePc = Regex("[a-fA-F0-9]{1,16}")

// Event.String uses Go %q, not JSON. Scan escapes once, including embedded field-like text.
private fun traceStrings(kind: String, text: String): List<String> {
    var pos = 0
    fun quoted(): String = buildString {
        require(text.getOrNull(pos++) == '"')
        while (true) {
            require(pos < text.length)
            val c = text[pos++]
            if (c == '"') break
            if (c != '\\') {
                require(c >= ' ')
                append(c)
                continue
            }
            require(pos < text.length)
            when (val escape = text[pos++]) {
                '"', '\\' -> append(escape)
                'a' -> append('\u0007')
                'b' -> append('\b')
                'f' -> append('\u000c')
                'n' -> append('\n')
                'r' -> append('\r')
                't' -> append('\t')
                'v' -> append('\u000b')
                'x', 'u', 'U' -> {
                    val end = pos + when (escape) { 'x' -> 2; 'u' -> 4; else -> 8 }
                    require(end <= text.length)
                    var code = 0
                    while (pos < end) code = code * 16 + (text[pos++].digitToIntOrNull(16) ?: throw IllegalArgumentException())
                    require(Character.isValidCodePoint(code) && code !in 0xd800..0xdfff)
                    appendCodePoint(code)
                }
                else -> throw IllegalArgumentException()
            }
        }
    }
    fun prefix(pattern: Regex) {
        pos = requireNotNull(pattern.matchAt(text, 0)).value.length
    }
    fun token(value: String) {
        require(text.startsWith(value, pos))
        pos += value.length
    }
    when (kind) {
        "StateTransition" -> prefix(traceState)
        "TaskBegin", "TaskEnd" -> prefix(traceTask)
        "RegionBegin", "RegionEnd" -> prefix(traceRegion)
        "Log" -> prefix(traceLog)
        "Label" -> token("Label=")
        "Metric", "RangeBegin", "RangeActive", "RangeEnd" -> token("Name=")
        else -> throw IllegalArgumentException()
    }
    val name = quoted()
    when (kind) {
        "Log" -> {
            token(" Message=")
            val message = quoted()
            require(pos == text.length)
            return listOf(name, message)
        }
        "Label" -> token(" Resource=")
        "Metric" -> token(" Value=")
        "RangeBegin", "RangeActive", "RangeEnd" -> {
            token(" Scope=")
            if (kind == "RangeEnd") require(text.indexOf(" Attributes=[", pos) > pos && text.endsWith(']'))
        }
        else -> { require(pos == text.length); return listOf(name) }
    }
    require(pos < text.length)
    return listOf(name)
}

/** Go 1.27.5 parsed debug stream. Never return the prefix of a rejected stream. */
internal fun goTraceEvents(input: InputStream, check: () -> Unit = {}): List<GoTraceEvent> {
    val result = ArrayList<GoTraceEvent>()
    var stack: MutableList<GoTraceFrame>? = null
    var function: String? = null
    var sync = 0
    var frames = 0
    fun line(value: String) {
        val pending = function
        if (pending != null) {
            val colon = value.lastIndexOf(':')
            require(value.startsWith("\t\t") && colon >= 2)
            if (++frames > 300_000) throw TraceLimit()
            requireNotNull(stack).add(GoTraceFrame(pending, value.substring(2, colon), value.substring(colon + 1).toInt()))
            function = null
        } else if (value.startsWith('\t')) {
            val split = value.lastIndexOf(" @ 0x")
            require(stack != null && split >= 1 && tracePc.matches(value.substring(split + 5)))
            function = value.substring(1, split)
        } else if (value.isNotEmpty()) {
            require(stack == null || !stack.isNullOrEmpty())
            stack = null
            if (value == "Stack=" || value == "TransitionStack=") {
                val event = requireNotNull(result.lastOrNull())
                val target = ArrayList<GoTraceFrame>()
                if (value == "Stack=") {
                    require(event.stack.isEmpty())
                    event.stack = target
                } else {
                    require(event.kind == "StateTransition" && event.transitionStack.isEmpty())
                    event.transitionStack = target
                }
                stack = target
                return
            }
            if (result.size >= 200_000) throw TraceLimit()
            val (m, p, g, kind, timestamp, details) = requireNotNull(traceHeader.matchEntire(value)).destructured
            val time = timestamp.toLong()
            require(time >= (result.lastOrNull()?.time ?: 0L))
            val strings = if (kind == "Sync") {
                require(requireNotNull(traceSync.matchEntire(details)).groupValues[1].toInt() == ++sync)
                emptyList()
            } else traceStrings(kind, details)
            result.add(GoTraceEvent(m.toLong(), p.toLong(), g.toLong(), kind, time, details, strings))
        }
    }
    // Bound a single line before decoding UTF-8. No unbounded readLine on SDK output.
    val buffer = ByteArray(16384)
    val record = ByteArray(65536)
    var length = 0
    var total = 0
    while (true) {
        check()
        val n = input.read(buffer)
        if (n < 0) break
        total += n
        if (total > 32 * 1024 * 1024) throw TraceLimit()
        for (i in 0 until n) {
            val b = buffer[i]
            if (b == 10.toByte()) {
                line(record.decodeToString(0, length, throwOnInvalidSequence = true).removeSuffix("\r"))
                length = 0
            } else {
                if (length == record.size) throw TraceLimit()
                record[length++] = b
            }
        }
    }
    require(length == 0 && function == null && stack == null && sync >= 2 &&
        result.first().kind == "Sync" && result.last().kind == "Sync" && result.size > sync)
    return result
}
