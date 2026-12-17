package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

internal data class GoConsolePosition(val path: String, val line: Int, val column: Int, val start: Int, val end: Int, val stack: Boolean = false)

// Go compiler diagnostics, testing output, and runtime stack locations. Do not
// search arbitrary substrings or infer source paths from function/import names.
private val goDiagnosticPosition = Regex("^([ \\t]*)([^\\r\\n]+?\\.go):([0-9]+)(?::([0-9]+))?:(?:[ \\t]|$)")
private val goStackPosition = Regex("^([ \\t]+)([^\\r\\n]+?\\.go):([0-9]+)(?:[ \\t]+\\+0x[0-9a-fA-F]+)?[ \\t]*$")

internal fun goConsolePosition(line: String): GoConsolePosition? {
    if (line.length > 16384) return null
    val text = line.trimEnd('\r', '\n')
    val diagnostic = goDiagnosticPosition.find(text)
    val match = diagnostic ?: goStackPosition.find(text) ?: return null
    val path = match.groups[2] ?: return null
    if (path.value.isBlank() || path.value.any(Char::isISOControl) || "://" in path.value) return null
    val row = match.groupValues[3].toIntOrNull()?.takeIf { it > 0 } ?: return null
    val columnGroup = if (diagnostic != null) match.groups[4] else null
    val column = columnGroup?.value?.toIntOrNull()?.takeIf { it > 0 }
    if (columnGroup != null && column == null) return null
    val end = (columnGroup ?: match.groups[3] ?: return null).range.last + 1
    return GoConsolePosition(path.value, row - 1, (column ?: 1) - 1, path.range.first, end, diagnostic == null)
}

/** No guesses for package-relative output when one console contains several
 * package directories or compile/runtime working directories differ. */
internal fun goConsolePath(position: GoConsolePosition, relativeRoot: Path?): Path? = runCatching {
    val path = Path.of(position.path)
    if (path.isAbsolute) path.normalize() else if (!position.stack) relativeRoot?.resolve(path)?.normalize() else null
}.getOrNull()

/** Compiler columns are UTF-8 byte positions, not UTF-16 indices. */
internal fun goConsoleUtf16Column(line: CharSequence, byteColumn: Int): Int? {
    if (byteColumn < 0) return null
    var bytes = 0
    var offset = 0
    while (offset < line.length && bytes < byteColumn) {
        val codePoint = Character.codePointAt(line, offset)
        bytes += when { codePoint <= 0x7f -> 1; codePoint <= 0x7ff -> 2; codePoint <= 0xffff -> 3; else -> 4 }
        offset += Character.charCount(codePoint)
    }
    return offset.takeIf { bytes == byteColumn }
}
