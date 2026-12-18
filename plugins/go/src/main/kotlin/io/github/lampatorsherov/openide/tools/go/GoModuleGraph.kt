package io.github.lampatorsherov.openide.tools.go

/** Requirement edges, not the selected MVS build list. Keep the entire versioned
 * identity (including go/toolchain pseudo-modules) and every directed edge. */
internal class GoGraphLimitException : IllegalArgumentException("Go module diagram limit exceeded")

internal data class GoGraphEdge(val from: String, val to: String)

internal data class GoModuleGraph(
    val roots: Set<String>,
    val nodes: Set<String>,
    val edges: Set<GoGraphEdge>
) {
    fun direct(): GoModuleGraph {
        val visible = edges.filterTo(linkedSetOf()) { it.from in roots }
        return GoModuleGraph(roots, roots + visible.map { it.to }, visible)
    }
}

internal fun parseGoModuleGraph(output: String, mainModules: String, check: () -> Unit = {}): GoModuleGraph {
    fun valid(value: String) = value.isNotBlank() && value.length <= 2048 &&
        value.none { it.isWhitespace() || it.isISOControl() }
    val roots = linkedSetOf<String>()
    val nodes = linkedSetOf<String>()
    val edges = linkedSetOf<GoGraphEdge>()
    fun bounded() {
        if (nodes.size > 2000 || edges.size > 12000) throw GoGraphLimitException()
    }
    for (line in mainModules.lineSequence()) {
        check()
        val root = line.trim()
        if (root.isEmpty()) continue
        require(valid(root) && '@' !in root) { "Invalid Go main module identity." }
        roots.add(root); nodes.add(root); bounded()
    }
    require(roots.isNotEmpty()) { "Go returned no main modules for the selected context." }
    for (line in output.lineSequence()) {
        check()
        if (line.isBlank()) continue
        val parts = line.trim().split(Regex("\\s+"), limit = 3)
        require(parts.size == 2 && parts.all(::valid)) { "Invalid Go module graph output." }
        nodes.addAll(parts)
        edges.add(GoGraphEdge(parts[0], parts[1]))
        bounded()
    }
    return GoModuleGraph(roots.toSet(), nodes.toSet(), edges.toSet())
}
