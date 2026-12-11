package io.github.lampatorsherov.openide.tools.go

/** Match the structured compiler diagnostic,
 * never infer unused packages from spelling or usages counters. */
internal fun goUnusedImportPath(code: String?, source: String?, message: String): String? {
    if (source != "compiler" || code != "UnusedImport") return null
    // go/types uses "and not used" (alias before that phrase); some
    // gopls/toolchain versions instead report "but not used" and a suffix alias.
    val match = Regex("""^"([^"\\]+)" imported(?: as ([\p{L}\p{N}_]+|\.))? (?:and|but) not used(?: as ([\p{L}\p{N}_]+|\.))?$""").matchEntire(message) ?: return null
    val aliases = match.groupValues.drop(2).filter { it.isNotEmpty() }
    return match.groupValues[1].takeIf { it != "C" && "_" !in aliases && aliases.size <= 1 }
}

/** EDT-only state. Automatic changes never rearm an unarmed document, and
 * Undo/Redo explicitly disarm. The bounded chain permits multiple imports to
 * be removed, one server-versioned action per snapshot. */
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

/** A deliberately restricted syntactic proof, not another Go analyzer. Accept
 * ordinary single-line import declarations and multiline groups. Unusual syntax,
 * escaped paths, comments within imports and cgo are left to explicit Optimize
 * Imports. The rest of the source must be byte-for-byte unchanged (except blank
 * lines separating the package/import section and the following declaration). */
private data class GoImportSpec(val alias: String, val path: String)
private data class GoImportSection(val prefix: String, val imports: List<GoImportSpec>, val tail: String)
private val goImportPackage = Regex("""\A(?:[\t \n]++|//[^\n]*\n|/\*[\s\S]*?\*/)*+package[\t ]+[\p{L}_][\p{L}\p{N}_]*[\t ]*\n""")
private val goImportSpec = Regex("""(?:(\.|[\p{L}_][\p{L}\p{N}_]*)[\t ]+)?"([^"\\\r\n]+)"""")
private val goImportDeclaration = Regex("""import[\t ]+(.+)""")
private fun goImportSection(text: String): GoImportSection? {
    val prefix = goImportPackage.find(text)?.value ?: return null
    var offset = prefix.length
    val imports = mutableListOf<GoImportSpec>()
    val seen = HashSet<String>()
    fun line(): String = text.substring(offset, text.indexOf('\n', offset).let { if (it < 0) text.length else it })
    fun advance() { offset = text.indexOf('\n', offset).let { if (it < 0) text.length else it + 1 } }
    fun spec(value: String): Boolean {
        val match = goImportSpec.matchEntire(value) ?: return false
        val item = GoImportSpec(match.groupValues[1], match.groupValues[2])
        if (item.path == "C" || imports.size >= 4096 || !seen.add(item.path)) return false
        imports.add(item)
        return true
    }
    while (offset < text.length) {
        val current = line().trim(' ', '\t')
        if (current.isEmpty()) { advance(); continue }
        val declaration = goImportDeclaration.matchEntire(current) ?: break
        advance()
        val value = declaration.groupValues[1]
        if (value != "(") {
            if (!spec(value)) return null
        } else {
            var closed = false
            while (offset < text.length) {
                val member = line().trim(' ', '\t'); advance()
                if (member == ")") { closed = true; break }
                if (member.isNotEmpty() && !spec(member)) return null
            }
            if (!closed) return null
        }
    }
    return GoImportSection(prefix, imports, text.substring(offset))
}
internal fun goValidateOrganizeImportEdits(
    text: String, edits: List<GoImportTextEdit>, origin: Int, confirmedUnused: Set<String>
): List<GoImportTextEdit>? {
    val sorted = goValidateImportEdits(text, edits, origin) ?: return null
    val before = goImportSection(text) ?: return null
    val afterText = sorted.fold(text) { source, edit -> source.replaceRange(edit.start, edit.end, edit.text) }
    val after = goImportSection(afterText) ?: return null
    if (before.prefix != after.prefix || before.tail != after.tail) return null
    val removed = before.imports.filter { it !in after.imports }
    if (removed.isEmpty() || removed.any { it.path !in confirmedUnused || it.alias == "_" }) return null
    if (before.imports.filterNot { it in removed } != after.imports) return null
    return sorted
}
