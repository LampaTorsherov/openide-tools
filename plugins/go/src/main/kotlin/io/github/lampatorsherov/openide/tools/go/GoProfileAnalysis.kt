package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path
import kotlin.math.abs

internal data class GoProfileSite(val file: String, val line: Int)

/** A Hot Spots entry or one occurrence in a root-first calling context. */
internal class GoProfileCost(val name: String, val parent: GoProfileCost? = null) {
    var flat = 0L
        private set
    var cumulative = 0L
        private set
    var mass = 0.0
        private set
    var site: GoProfileSite? = null
        private set
    private var bestWeight = -1.0
    private var ownSite = false
    private var ambiguous = false
    private var lastSample = -1
    val children = linkedMapOf<String, GoProfileCost>()

    fun add(index: Int, value: Long, leaf: Boolean, source: GoProfileSite?) {
        val weight = abs(value.toDouble())
        // A recursive sample counts once per function, once per path node and once at its leaf.
        if (index != lastSample) {
            lastSample = index
            cumulative = Math.addExact(cumulative, value)
            mass += weight
        }
        if (leaf) flat = Math.addExact(flat, value)
        if (source == null || ambiguous) return
        val current = site
        if (current != null && current.file != source.file) {
            ambiguous = true
            site = null
        } else if (current == null || leaf && !ownSite || leaf == ownSite && weight > bestWeight) {
            site = source
            bestWeight = weight
            ownSite = leaf
        }
    }
}

internal class GoProfileAnalysis(
    val metric: GoProfileMetric, val root: GoProfileCost, val hot: List<GoProfileCost>,
    val signed: Boolean, val depth: Int
) {
    companion object {
        private const val MAX_DEPTH = 1024
        private const val MAX_NODES = 150_000
        private const val MAX_VISITS = 8_000_000

        fun build(profile: GoPprof, index: Int, check: () -> Unit = {}): GoProfileAnalysis {
            check()
            val metric = profile.metrics[index]
            val root = GoProfileCost("All samples")
            val hot = linkedMapOf<String, GoProfileCost>()
            var signed = false
            var maxDepth = 0
            var nodes = 0
            var visits = 0
            profile.samples.forEachIndexed { id, sample ->
                if (id % 256 == 0) check()
                val value = sample.values[index]
                if (value == 0L) return@forEachIndexed
                if (value < 0) signed = true
                root.add(id, value, false, null)
                var node = root
                var depth = 0
                fun accept(name: String, site: GoProfileSite?, leaf: Boolean) {
                    if (++visits % 1024 == 0) check()
                    require(visits <= MAX_VISITS && ++depth <= MAX_DEPTH && name.length <= 4096) {
                        "Profile stacks exceed the visualization limits"
                    }
                    val row = hot.getOrPut(name) { GoProfileCost(name) }
                    row.add(id, value, leaf, site)
                    node = node.children.getOrPut(row.name) {
                        require(++nodes <= MAX_NODES) { "Too many distinct call paths" }
                        GoProfileCost(row.name, node)
                    }
                    node.add(id, value, leaf, site)
                }
                if (sample.stack.isEmpty()) accept("[no stack]", null, true)
                for (i in sample.stack.lastIndex downTo 0) {
                    val locationId = sample.stack[i]
                    val location = profile.locations.getValue(locationId)
                    if (location.frames.isEmpty()) {
                        val address = location.address.toULong().toString(16)
                        accept("[location $locationId · 0x$address]", null, i == 0)
                    }
                    // profile.proto stores the innermost inline frame first within each location.
                    for (j in location.frames.lastIndex downTo 0) {
                        val frame = location.frames[j]
                        val function = profile.functions.getValue(frame.function)
                        val line = if (frame.line > 0) frame.line else function.startLine
                        val site = if (line in 1..Int.MAX_VALUE.toLong() && function.file.length in 1..4096)
                            GoProfileSite(function.file, line.toInt()) else null
                        accept(function.name.ifBlank { "[function ${frame.function}]" }, site, i == 0 && j == 0)
                    }
                }
                maxDepth = maxOf(maxDepth, depth)
            }
            check()
            val result = hot.values.sortedWith(compareByDescending<GoProfileCost> { abs(it.flat.toDouble()) }
                .thenByDescending { it.mass }.thenBy { it.name })
            check()
            return GoProfileAnalysis(metric, root, result, signed, maxDepth)
        }
    }
}

/** Normalized frame intervals. Signed inputs keep the sign in the cost and use
 * absolute sample mass for widths. Exclusive cost leaves a gap over its caller. */
internal class GoFlameBar(val cost: GoProfileCost, val left: Double, val right: Double,
                          val parent: GoFlameBar?, val index: Int) {
    val level: Int = (parent?.level ?: -1) + 1
    var firstChild: GoFlameBar? = null
        private set

    init { if (parent != null && parent.firstChild == null) parent.firstChild = this }

    /** Keep the actual occurrence even when adjacent bars occupy the same pixel. */
    fun neighbor(rows: List<List<GoFlameBar>>, base: GoFlameBar, step: Int): GoFlameBar? {
        if (level <= base.level) return null
        val next = rows[level].getOrNull(index + step) ?: return null
        var ancestor = next
        while (ancestor.level > base.level) ancestor = ancestor.parent ?: return null
        return next.takeIf { ancestor === base }
    }
}

internal fun goFlameRows(root: GoProfileCost, check: () -> Unit = {}): List<List<GoFlameBar>> {
    if (root.mass == 0.0) return emptyList()
    val rows = mutableListOf<List<GoFlameBar>>()
    var row = listOf(GoFlameBar(root, 0.0, 1.0, null, 0))
    var count = 0
    while (row.isNotEmpty()) {
        check()
        rows.add(row)
        val next = ArrayList<GoFlameBar>()
        for (bar in row) {
            var left = bar.left
            for (child in bar.cost.children.values) {
                if (++count % 1024 == 0) check()
                val right = minOf(bar.right, left + child.mass / root.mass)
                next.add(GoFlameBar(child, left, right, bar, next.size))
                left = right
            }
        }
        row = next
    }
    return rows
}

/** Resolve only paths observed by the current Go model. No basename guessing,
 * disk walks, or file access through a filename supplied by an imported profile. */
internal fun goProfileSource(snapshot: GoProjectSnapshot, raw: String): Path? {
    if (raw.length !in 4..4096 || !raw.endsWith(".go")) return null
    val key = if (GoHost.current() == GoHost.WINDOWS) raw.replace('\\', '/') else raw
    val path = runCatching { Path.of(key) }.getOrNull() ?: return null
    if (path.any { it.toString() == ".." || it.toString() == "." }) return null
    val file = path.fileName.toString()
    val matches = mutableSetOf<Path>()
    for (context in snapshot.currentContexts) {
        // An absolute SDK path must belong to an active, observed toolchain.
        val sdk = context.toolchain?.root?.resolve("src")
        if (sdk != null && path.isAbsolute && path.startsWith(sdk)) matches.add(path)
        fun match(pkg: String, dir: Path, sources: Map<Path, Set<String>>) {
            if (file !in sources[dir].orEmpty()) return
            val candidate = dir.resolve(file)
            if (candidate == path || key == "$pkg/$file") matches.add(candidate)
        }
        for ((pkg, dir) in context.mainPackages) match(pkg, dir, context.mainSourceFiles)
        for (dep in context.dependencies) {
            for ((pkg, dir) in dep.packageDirectories) match(pkg, dir, context.dependencySourceFiles)
        }
    }
    return matches.singleOrNull()
}
