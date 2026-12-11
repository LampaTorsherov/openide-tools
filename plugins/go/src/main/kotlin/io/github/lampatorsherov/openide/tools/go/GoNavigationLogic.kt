package io.github.lampatorsherov.openide.tools.go

/** Pure UI/protocol helpers. No source parsing or symbol inference. */
internal data class GoNavigationPosition(val line: Int, val column: Int)

internal fun isGoDeclarationPosition(sameFile: Boolean, query: GoNavigationPosition, start: GoNavigationPosition): Boolean =
    sameFile && query == start

/** gopls's ordinary Markdown hover starts with a Go code fence. Legacy plain
 * text and MarkedString responses have no fence. Never render remote HTML/links. */
internal fun goBriefDefinition(value: String): String? {
    val text = value.replace("\r\n", "\n").trim()
    if (text.isEmpty()) return null
    val lines = text.lines()
    val first = lines.first()
    val body = if (first.startsWith("```")) {
        lines.drop(1).takeWhile { !it.trimStart().startsWith("```") }
    } else {
        lines.takeWhile { it.isNotBlank() }
    }
    val safe = body.map { line -> line.replace('\t', ' ').filter { !it.isISOControl() } }
        .filter { it.isNotBlank() }
    if (safe.isEmpty()) return null
    val result = safe.take(8).map { if (it.length > 120) it.take(119) + "…" else it }.toMutableList()
    if (safe.size > 8) result.add("…")
    return result.joinToString("\n")
}
