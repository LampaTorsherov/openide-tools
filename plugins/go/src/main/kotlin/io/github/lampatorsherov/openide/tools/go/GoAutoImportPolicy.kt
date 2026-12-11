package io.github.lampatorsherov.openide.tools.go

/** Match the compiler diagnostic and gopls's targeted import-delete action,
 * never infer unused packages from spelling or usages counters. */
internal fun goUnusedImportPath(code: String?, source: String?, message: String): String? {
    if (source != "compiler" || code != "UnusedImport") return null
    // go/types uses "and not used" (alias before that phrase); some
    // gopls/toolchain versions instead report "but not used" and a suffix alias.
    val match = Regex("""^"([^"\\]+)" imported(?: as ([\p{L}\p{N}_]+|\.))? (?:and|but) not used(?: as ([\p{L}\p{N}_]+|\.))?$""").matchEntire(message) ?: return null
    val aliases = match.groupValues.drop(2).filter { it.isNotEmpty() }
    return match.groupValues[1].takeIf { it != "C" && "_" !in aliases && aliases.size <= 1 }
}

/** gopls import fixes in some releases match the older compiler wording.
 * Only normalize an already compiler-confirmed unused-import diagnostic. */
internal fun goImportFixDiagnosticMessage(code: String?, source: String?, message: String): String? {
    val path = goUnusedImportPath(code, source, message) ?: return null
    val alias = Regex(""" imported as ([\p{L}\p{N}_.]+) (?:and|but) not used$""").find(message)?.groupValues?.get(1)
        ?: Regex(""" not used as ([\p{L}\p{N}_.]+)$""").find(message)?.groupValues?.get(1)
    return "\"$path\" imported but not used" + (alias?.let { " as $it" } ?: "")
}

internal fun goDeleteImportAction(title: String, path: String): Boolean {
    if (path == "C") return false
    val match = Regex("""^Delete import: +(?:([\p{L}\p{N}_.]+) +)?"([^"\\]+)"$""").matchEntire(title) ?: return false
    return match.groupValues[1] != "_" && match.groupValues[2] == path
}

/** EDT-only state. Automatic changes never rearm an unarmed document, and
 * Undo/Redo explicitly disarm. The bounded chain permits multiple imports to
 * be removed, one server-versioned action at a time. */
internal class GoAutoImportState {
    private var stamp = Long.MIN_VALUE
    private var origin = -1
    private var remaining = 0
    private var attempted = false
    private var blocked = false

    fun userEdit(version: Long, offset: Int, eligible: Boolean) {
        stamp = version; origin = offset; remaining = if (eligible) 16 else 0
        attempted = false; blocked = false
    }
    fun automaticEdit(version: Long, offset: Int, oldLength: Int, newLength: Int) {
        stamp = version
        if (offset + oldLength <= origin) origin += newLength - oldLength else remaining = 0
        attempted = false; blocked = false
    }
    fun block(version: Long) { if (stamp == version) blocked = true }
    fun accepts(version: Long, endOffset: Int): Boolean =
        stamp == version && remaining > 0 && !blocked && !attempted && endOffset < origin
    fun begin(version: Long, endOffset: Int): Boolean {
        if (!accepts(version, endOffset)) return false
        attempted = true; remaining--
        return true
    }
    /** Re-arm only the same unblocked edit, never a new document/undo. The
     * bounded budget also limits failed requests, not just successful edits. */
    fun retry(version: Long): Boolean {
        if (!current(version) || remaining <= 0) return false
        attempted = false
        return true
    }
    fun editOrigin(version: Long): Int? = origin.takeIf { current(version) }
    fun current(version: Long): Boolean = stamp == version && !blocked && attempted
}

/** Validated edits from gopls, using the LSP UTF-16 position encoding and the
 * IDE's LF-normalized document. Never clamp a malformed server position. */
internal data class GoImportTextEdit(val start: Int, val end: Int, val text: String)
internal fun goImportOffset(text: String, line: Int, column: Int): Int? {
    if (line < 0 || column < 0) return null
    var start = 0
    repeat(line) { start = text.indexOf('\n', start).takeIf { it >= 0 }?.plus(1) ?: return null }
    val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
    if (column > end - start) return null
    val offset = start + column
    if (offset > start && offset < end && text[offset].isLowSurrogate() && text[offset - 1].isHighSurrogate()) return null
    return offset
}
internal fun goValidateImportEdits(text: String, edits: List<GoImportTextEdit>, origin: Int): List<GoImportTextEdit>? {
    if (edits.isEmpty() || edits.size > 64 || origin !in 0..text.length) return null
    val sorted = edits.sortedByDescending { it.start }
    var boundary = origin
    var previousStart = -1
    for (edit in sorted) {
        if (edit.start < 0 || edit.end < edit.start || edit.end > boundary || edit.start == previousStart || '\r' in edit.text) return null
        if (edit.text.length > 65536) return null
        boundary = edit.start
        previousStart = edit.start
    }
    if (sorted.all { text.substring(it.start, it.end) == it.text }) return null
    return sorted
}

/** Restrict the editor-side recovery to LSP inline renderers owned by the platform.
 * Unknown renderer implementations are logged but not touched. */
internal fun goDeletedLspHint(renderer: String, offset: Int, start: Int, end: Int): Boolean =
    start >= 0 && offset >= start && offset < end && renderer.startsWith("com.intellij.platform.lsp.") &&
        renderer.substringAfterLast('.').contains("Inlay", ignoreCase = true) &&
        !renderer.substringAfterLast('.').contains("Color", ignoreCase = true)
