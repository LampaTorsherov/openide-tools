package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

internal enum class GoCoverageMode { SET, COUNT, ATOMIC }

/** Go token positions are one-based. The end of a block is exclusive. */
internal data class GoCoveragePosition(val line: Int, val column: Int) : Comparable<GoCoveragePosition> {
    init { require(line > 0 && column > 0) }
    override fun compareTo(other: GoCoveragePosition): Int =
        if (line == other.line) column.compareTo(other.column) else line.compareTo(other.line)
}

internal data class GoCoverageRange(val start: GoCoveragePosition, val end: GoCoveragePosition) {
    init { require(start <= end) }
}

internal data class GoCoverageHits(val statements: Int, val count: Long) {
    init { require(statements >= 0 && count >= 0) }

    fun combine(other: GoCoverageHits, mode: GoCoverageMode): GoCoverageHits {
        require(statements == other.statements) { "Different statement counts for the same Go block" }
        return copy(count = when (mode) {
            GoCoverageMode.SET -> count or other.count
            else -> Math.addExact(count, other.count)
        })
    }
}

internal typealias GoCoverageBlocks = Map<GoCoverageRange, GoCoverageHits>

internal data class GoCoverageStats(val covered: Long, val total: Long) {
    val percent: Double? get() = if (total == 0L) null else covered * 100.0 / total

    operator fun plus(other: GoCoverageStats) =
        GoCoverageStats(Math.addExact(covered, other.covered), Math.addExact(total, other.total))

    companion object { val EMPTY = GoCoverageStats(0, 0) }
}

/** Function ranges come from the existing language service. Use Go cover -func overlap semantics. */
internal fun GoCoverageBlocks.statistics(function: GoCoverageRange? = null): GoCoverageStats {
    var covered = 0L
    var total = 0L
    for ((range, hits) in this) {
        if (function != null && (range.start >= function.end || range.end <= function.start)) continue
        total += hits.statements
        if (hits.count > 0) covered += hits.statements
    }
    return GoCoverageStats(covered, total)
}

internal enum class GoCoverageLine { FULL, PARTIAL, UNCOVERED }

/** Sparse sweep. Never expand an untrusted end line into a list of individual lines. */
internal class GoCoverageLines(blocks: GoCoverageBlocks) {
    private val changes = java.util.TreeMap<Int, GoCoverageLine?>()

    init {
        val events = sortedMapOf<Int, IntArray>()
        for ((range, hits) in blocks) {
            if (range.start == range.end) continue
            val index = if (hits.count > 0) 0 else 1
            events.getOrPut(range.start.line) { IntArray(2) }[index]++
            val last = range.end.line - if (range.end.column == 1) 1 else 0
            if (last < Int.MAX_VALUE) events.getOrPut(last + 1) { IntArray(2) }[index]--
        }
        var run = 0
        var missed = 0
        for ((line, delta) in events) {
            run += delta[0]
            missed += delta[1]
            changes[line] = when {
                run > 0 && missed > 0 -> GoCoverageLine.PARTIAL
                run > 0 -> GoCoverageLine.FULL
                missed > 0 -> GoCoverageLine.UNCOVERED
                else -> null
            }
        }
    }

    operator fun get(line: Int): GoCoverageLine? = changes.floorEntry(line)?.value
}

internal class GoCoverageProfile private constructor(
    val mode: GoCoverageMode,
    val files: Map<String, GoCoverageBlocks>,
) {
    val statistics get() = files.values.fold(GoCoverageStats.EMPTY) { sum, blocks -> sum + blocks.statistics() }

    companion object {
        private const val MAX_BYTES = 64 * 1024 * 1024
        private const val MAX_RECORDS = 500_000
        private val record = Regex("""(.+):([0-9]+)\.([0-9]+),([0-9]+)\.([0-9]+) ([0-9]+) ([0-9]+)""")

        fun read(path: Path, checkCanceled: () -> Unit = {}): GoCoverageProfile =
            parse(bytes(path, checkCanceled).decodeToString(throwOnInvalidSequence = true), checkCanceled)

        fun bytes(path: Path, checkCanceled: () -> Unit = {}): ByteArray {
            checkCanceled()
            val bytes = Files.newInputStream(path, java.nio.file.LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
            require(bytes.size <= MAX_BYTES) { "Go coverage profile exceeds size limit" }
            return bytes
        }

        fun parse(text: String, checkCanceled: () -> Unit = {}): GoCoverageProfile {
            require(text.length <= MAX_BYTES && text.endsWith('\n') && '\u0000' !in text) {
                "Empty, oversized or incomplete Go coverage profile"
            }
            val lines = text.lineSequence().iterator()
            val header = lines.next()
            val mode = GoCoverageMode.entries.singleOrNull { header == "mode: ${it.name.lowercase()}" }
                ?: error("Invalid Go coverage mode")
            val files = linkedMapOf<String, MutableMap<GoCoverageRange, GoCoverageHits>>()
            for ((index, line) in lines.withIndex()) {
                if (line.isEmpty() && !lines.hasNext()) break
                if (index % 1024 == 0) checkCanceled()
                require(index < MAX_RECORDS && line.length <= 65536) { "Go coverage record limit exceeded" }
                val fields = record.matchEntire(line)?.groupValues ?: error("Invalid Go coverage record at line ${index + 2}")
                require(fields[1].isNotBlank())
                val range = GoCoverageRange(GoCoveragePosition(fields[2].toInt(), fields[3].toInt()),
                    GoCoveragePosition(fields[4].toInt(), fields[5].toInt()))
                val hits = GoCoverageHits(fields[6].toInt(), fields[7].toLong())
                // Go emits a zero-width block for an empty function.
                require(range.start < range.end || hits.statements == 0)
                require(mode != GoCoverageMode.SET || hits.count <= 1)
                val blocks = files.getOrPut(fields[1]) { linkedMapOf() }
                blocks[range] = blocks[range]?.combine(hits, mode) ?: hits
            }
            require(files.isNotEmpty()) { "No Go coverage records" }
            return GoCoverageProfile(mode, files)
        }
    }
}
