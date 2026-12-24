package io.github.lampatorsherov.openide.tools.go

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.GZIPInputStream

internal sealed interface GoProfileCapture

/** Opt in only for applications that already implement a -flag=path pprof or runtime/trace writer. */
internal class GoApplicationProfile(val flag: String) : GoProfileCapture {
    init { require(valid(flag)) { "Use one application flag such as -cpuprofile, without a value" } }
    companion object {
        fun valid(value: String) = value.matches(Regex("--?[a-zA-Z][a-zA-Z0-9._-]{0,79}"))
    }

    fun arguments(original: List<String>, output: Path): List<String> {
        require(original.none { it.startsWith('-') && goFlagName(it) == goFlagName(flag) }) {
            "Remove the capture output flag from Program arguments"
        }
        return listOf("$flag=${output.toAbsolutePath()}") + original
    }
}

internal enum class GoProfileKind(private val title: String, val flag: String, val metric: String) : GoProfileCapture {
    CPU("CPU", "cpuprofile", "cpu"),
    MEMORY("Memory and allocations", "memprofile", "alloc_space"),
    BLOCK("Blocking", "blockprofile", "delay"),
    MUTEX("Mutex contention", "mutexprofile", "delay");

    override fun toString() = title
    fun output(directory: Path): Path = directory.resolve("$flag.pprof")
    fun option(directory: Path) = "-$flag=" + output(directory).toAbsolutePath()
}

internal fun validateGoProfileFlags(flags: List<String>) {
    val reserved = setOf("cpuprofile", "memprofile", "blockprofile", "mutexprofile", "trace",
        "outputdir", "coverprofile", "o", "c", "exec", "fuzz", "args", "list", "n")
    require(flags.none { it.startsWith('-') && goFlagName(it).removePrefix("test.") in reserved }) {
        "Go profiling and tracing require private outputs. Remove conflicting test, trace or profile flags, including GOFLAGS."
    }
}

// Stacks keep pprof's leaf-first location IDs and inline order. Unknown fields and
// original labels remain available for lossless export through the original bytes.
internal data class GoProfileMetric(val name: String, val unit: String, val total: Long)
internal data class GoProfileFrame(val function: Long, val line: Long, val column: Long)
internal data class GoProfileLocation(val mapping: Long, val address: Long, val frames: List<GoProfileFrame>)
internal data class GoProfileFunction(val name: String, val file: String, val startLine: Long)
internal data class GoProfileSample(val stack: LongArray, val values: LongArray)
internal class GoPprof(
    val bytes: ByteArray, val metrics: List<GoProfileMetric>, val samples: List<GoProfileSample>,
    val locations: Map<Long, GoProfileLocation>, val functions: Map<Long, GoProfileFunction>,
    val durationNanos: Long, val defaultMetric: String, val timeNanos: Long = 0,
    val origin: GoTraceOrigin? = null
) {
    fun withOrigin(source: GoTraceOrigin) = GoPprof(bytes, metrics, samples, locations, functions,
        durationNanos, "delay", timeNanos, source)

    companion object {
        private const val INPUT = 32 * 1024 * 1024
        private const val INFLATED = 64 * 1024 * 1024

        fun read(path: Path, check: () -> Unit = {}): GoPprof {
            check()
            require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) in 1..INPUT.toLong()) {
                "Choose a regular nonempty pprof file up to 32 MiB"
            }
            return parse(Files.newInputStream(path, NOFOLLOW_LINKS).use { it.bounded(INPUT, check) }, check)
        }

        fun parse(bytes: ByteArray, check: () -> Unit = {}): GoPprof {
            check()
            require(bytes.size in 2..INPUT)
            val plain = if (bytes[0] == 31.toByte() && bytes[1] == 0x8b.toByte())
                GZIPInputStream(bytes.inputStream()).use { it.bounded(INFLATED, check) }
            else bytes
            return ProfileDecoder(check).decode(ProtoFields(plain), bytes)
        }

        private fun InputStream.bounded(limit: Int, check: () -> Unit): ByteArray {
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(32768)
            while (true) {
                check()
                val count = read(buffer)
                if (count < 0) return result.toByteArray()
                require(count <= limit - result.size()) { "Go profile exceeds the size limit" }
                result.write(buffer, 0, count)
            }
        }
    }
}

/** Fixed-depth reader for the profile.proto messages emitted by Go. Each nested
 * message has its own end offset. Skip unknown fields without interpreting them. */
private class ProtoFields(private val bytes: ByteArray, private var pos: Int = 0, private val end: Int = bytes.size) {
    private var wire = -1
    private fun number(): Long {
        var result = 0L
        for (shift in 0..63 step 7) {
            require(pos < end)
            val b = bytes[pos++].toInt() and 255
            require(shift < 63 || b <= 1)
            result = result or ((b and 127).toLong() shl shift)
            if (b < 128) return result
        }
        error("Unterminated profile integer")
    }

    private fun advance(size: Long): Int {
        require(size in 0..(end - pos).toLong())
        val start = pos
        pos += size.toInt()
        return start
    }

    fun scalar(): Long { require(wire == 0); return number() }
    fun message(): ProtoFields {
        require(wire == 2)
        val start = advance(number())
        return ProtoFields(bytes, start, pos)
    }
    fun string(): String {
        val slice = message()
        require(slice.end - slice.pos <= 1024 * 1024)
        return bytes.decodeToString(slice.pos, slice.end, throwOnInvalidSequence = true)
    }
    fun repeated(accept: (Long) -> Unit) {
        if (wire == 0) accept(number()) else {
            val slice = message()
            while (slice.pos < slice.end) accept(slice.number())
        }
    }
    fun skip() {
        when (wire) {
            0 -> number()
            1 -> advance(8)
            2 -> advance(number())
            5 -> advance(4)
            else -> throw IllegalArgumentException("Invalid pprof wire type")
        }
    }
    fun fields(check: () -> Unit, visit: ProtoFields.(Int) -> Unit) {
        while (pos < end) {
            check()
            val tag = number()
            require(tag in 8..0xffffffffL)
            wire = tag.toInt() and 7
            visit((tag ushr 3).toInt())
        }
    }
}

private class ProfileDecoder(private val cancel: () -> Unit) {
    private val strings = ArrayList<String>()
    private val mappings = HashSet<Long>()
    private val locations = LinkedHashMap<Long, GoProfileLocation>()
    private val functions = LinkedHashMap<Long, LongArray>()
    private val samples = ArrayList<GoProfileSample>()
    private val types = ArrayList<LongArray>()
    private var maxString = 0L
    private var fields = 0
    private var nodes = 0
    private val tick = {
        require(++fields <= 12_000_000) { "Too many pprof fields" }
        if (fields % 1024 == 0) cancel()
    }
    private fun node() { require(++nodes <= 400_000) { "Too many pprof records" } }
    private fun ref(value: Long): Long {
        require(value >= 0)
        maxString = maxOf(maxString, value)
        return value
    }

    private fun ProtoFields.row(size: Int): LongArray {
        val row = LongArray(size)
        fields(tick) { if (it in 1..size) row[it - 1] = scalar() else skip() }
        return row
    }

    private fun sample(input: ProtoFields) {
        node()
        val stack = ArrayList<Long>()
        val values = ArrayList<Long>()
        input.fields(tick) { field ->
            when (field) {
                1 -> repeated { tick(); require(stack.size < 4096); stack.add(it) }
                2 -> repeated { require(values.size < 64); values.add(it) }
                3 -> {
                    val label = message().row(4)
                    ref(label[0]); ref(label[1]); ref(label[3])
                }
                else -> skip()
            }
        }
        samples.add(GoProfileSample(stack.toLongArray(), values.toLongArray()))
    }

    private fun location(input: ProtoFields) {
        node()
        var id = 0L
        var mapping = 0L
        var address = 0L
        val frames = ArrayList<GoProfileFrame>()
        input.fields(tick) {
            when (it) {
                1 -> id = scalar()
                2 -> mapping = scalar()
                3 -> address = scalar()
                4 -> {
                    node()
                    val line = message().row(3)
                    frames.add(GoProfileFrame(line[0], line[1], line[2]))
                }
                else -> skip()
            }
        }
        require(id != 0L && locations.put(id, GoProfileLocation(mapping, address, frames)) == null)
    }

    fun decode(input: ProtoFields, original: ByteArray): GoPprof {
        var time = 0L
        var duration = 0L
        var default = 0L
        input.fields(tick) { field ->
            when (field) {
                1, 11 -> {
                    val type = message().row(2)
                    ref(type[0]); ref(type[1])
                    if (field == 1) { require(types.size < 64); types.add(type) }
                }
                2 -> sample(message())
                3 -> {
                    node()
                    val row = message().row(6)
                    ref(row[4]); ref(row[5])
                    require(row[0] != 0L && mappings.add(row[0]))
                }
                4 -> location(message())
                5 -> {
                    node()
                    val row = message().row(5)
                    ref(row[1]); ref(row[2]); ref(row[3])
                    require(row[0] != 0L && functions.put(row[0], row) == null)
                }
                6 -> { node(); strings.add(string()) }
                7, 8, 15 -> ref(scalar())
                9 -> time = scalar()
                12 -> scalar()
                10 -> duration = scalar()
                13 -> repeated { tick(); ref(it) }
                14 -> default = ref(scalar())
                else -> skip()
            }
        }
        cancel()
        require(types.isNotEmpty() && duration >= 0 && strings.firstOrNull() == "" && maxString < strings.size)
        fun text(id: Long) = strings[id.toInt()]
        for (location in locations.values) {
            tick()
            require(location.mapping == 0L || location.mapping in mappings)
            require(location.frames.all { it.function in functions })
        }
        val totals = LongArray(types.size)
        for (sample in samples) {
            tick()
            require(sample.values.size == types.size && sample.stack.all { it in locations })
            for (i in totals.indices) totals[i] = Math.addExact(totals[i], sample.values[i])
        }
        val metrics = types.mapIndexed { i, type ->
            val name = text(type[0])
            val unit = text(type[1])
            require(name.isNotBlank() && name.length <= 256 && unit.length <= 256)
            GoProfileMetric(name, unit, totals[i])
        }
        val resolved = functions.mapValues { (_, row) ->
            tick()
            GoProfileFunction(text(row[1]), text(row[3]), row[4])
        }
        return GoPprof(original, metrics, samples, locations, resolved, duration,
            text(default).takeIf { name -> metrics.any { it.name == name } } ?: metrics.last().name, time)
    }
}
