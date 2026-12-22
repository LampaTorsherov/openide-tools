package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path
import java.util.Locale

/** All offsets below are LF-normalized UTF-16 offsets. Only the CLI parser handles byte columns. */
internal data class GoCoverageFunction(val name: String, val start: Int, val end: Int, val identifier: Int)
internal data class GoCoverageFunctionRow(val function: GoCoverageFunction, val stats: GoCoverageStats)

internal fun GoCoverageStats.display(): String? = percent?.let {
    String.format(Locale.ROOT, "%.1f%% (%d/%d)", it, covered, total)
}

internal class GoCoverageFileView(val file: GoCoverageFile, val mode: GoCoverageMode, functions: List<GoCoverageFunction>,
                                  imported: Boolean = false) {
    init {
        require((file.revision == GoCoverageRevision.VERIFIED || imported && file.revision == GoCoverageRevision.UNVERIFIED) && !file.source.file.fileName.toString().endsWith("_test.go"))
    }
    val path = file.source.file
    val stats = file.blocks.statistics()
    val lines = GoCoverageLines(file.blocks)
    val lastLine = file.blocks.keys.maxOfOrNull { it.end.line - if (it.end.column == 1) 1 else 0 } ?: 0
    private val byStart = file.blocks.entries.filter { it.key.start < it.key.end }.sortedBy { it.key.start }
    val missed = byStart.filter { it.value.count == 0L }.map { file.offsets.getValue(it.key.start) }.distinct()
    val rows: List<GoCoverageFunctionRow>

    init {
        // Sweep both endpoints once. Ranges can overlap and methods may be nested in a type.
        val starts = byStart.map { file.offsets.getValue(it.key.start) to it.value }
        val ends = byStart.map { file.offsets.getValue(it.key.end) to it.value }.sortedBy { it.first }
        fun prefix(entries: List<Pair<Int, GoCoverageHits>>) = entries.runningFold(GoCoverageStats.EMPTY) { sum, (_, hits) ->
            sum + GoCoverageStats(if (hits.count > 0) hits.statements.toLong() else 0L, hits.statements.toLong())
        }
        val started = prefix(starts)
        val ended = prefix(ends)
        fun before(entries: List<Pair<Int, GoCoverageHits>>, offset: Int): Int {
            var low = 0
            var high = entries.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (entries[mid].first < offset) low = mid + 1 else high = mid
            }
            return low
        }
        rows = functions.distinct().sortedBy { it.start }.mapNotNull { function ->
            if (function.start < 0 || function.identifier !in function.start until function.end || function.name.isBlank())
                return@mapNotNull null
            val all = started[before(starts, function.end)]
            val previous = ended[before(ends, function.start + 1)]
            GoCoverageFunctionRow(function, GoCoverageStats(all.covered - previous.covered, all.total - previous.total))
        }
    }

    /** Counts belong to blocks. Adding overlapping counters would invent a line execution count. */
    fun detail(line: Int): String? {
        val state = when (lines[line]) {
            GoCoverageLine.FULL -> "Full"
            GoCoverageLine.PARTIAL -> "Partial"
            GoCoverageLine.UNCOVERED -> "Uncovered"
            null -> return null
        }
        val blocks = byStart.filter { (range, _) ->
            range.start.line <= line && (range.end.line > line || range.end.line == line && range.end.column > 1)
        }
        val covered = blocks.count { it.value.count != 0L }
        return buildString {
            append("$state · $covered/${blocks.size} blocks")
            if (mode != GoCoverageMode.SET) {
                for ((range, hits) in blocks.take(12))
                    append("\n${range.start.line}.${range.start.column}–${range.end.line}.${range.end.column}   ${hits.count} hits")
                if (blocks.size > 12) append("\n…")
            }
        }
    }
}

internal data class GoCoverageMiss(val path: Path, val offset: Int)

/** A single precomputed index supplies directory decorations and the Coverage tree. */
internal class GoCoveragePresentation(val files: Map<Path, GoCoverageFileView>) {
    val directoryStats = linkedMapOf<Path, GoCoverageStats>()
    val modules = files.values.groupBy { it.file.source.module }
    val packages = files.values.groupBy { it.path.parent }
    val misses = files.toSortedMap().flatMap { (path, file) -> file.missed.map { GoCoverageMiss(path, it) } }
    val total = files.values.fold(GoCoverageStats.EMPTY) { sum, file -> sum + file.stats }

    init {
        for ((path, file) in files) {
            require(file.path == path)
            var directory = path.parent
            while (directory != null) {
                directoryStats[directory] = (directoryStats[directory] ?: GoCoverageStats.EMPTY) + file.stats
                directory = directory.parent
            }
        }
    }

    fun next(path: Path?, caret: Int, forward: Boolean): GoCoverageMiss? {
        if (misses.isEmpty()) return null
        if (path == null) return if (forward) misses.first() else misses.last()
        val index = misses.binarySearch(GoCoverageMiss(path, caret), compareBy({ it.path }, { it.offset }))
        val position = if (index >= 0) index + if (forward) 1 else -1
            else -index - 1 - if (forward) 0 else 1
        return misses[Math.floorMod(position, misses.size)]
    }
}
