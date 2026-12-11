package io.github.lampatorsherov.openide.tools.go

/** Display range only, not symbol resolution. LSP must confirm a definition. */
internal data class GoHoverSpan(val start: Int, val end: Int)
internal fun goHoverSpan(text: CharSequence, offset: Int): GoHoverSpan? {
    if (offset !in text.indices) return null
    fun part(cp: Int) = cp == '_'.code || Character.isLetterOrDigit(cp)
    var start = offset
    if (Character.isLowSurrogate(text[start]) && start > 0 && Character.isHighSurrogate(text[start - 1])) start--
    if (!part(Character.codePointAt(text, start))) return null
    var end = start + Character.charCount(Character.codePointAt(text, start))
    while (start > 0 && part(Character.codePointBefore(text, start))) {
        start -= Character.charCount(Character.codePointBefore(text, start))
        if (end - start > 512) return null
    }
    while (end < text.length && part(Character.codePointAt(text, end))) {
        end += Character.charCount(Character.codePointAt(text, end))
        if (end - start > 512) return null
    }
    val first = Character.codePointAt(text, start)
    if (first != '_'.code && !Character.isLetter(first)) return null
    return GoHoverSpan(start, end)
}
