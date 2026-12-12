package io.github.lampatorsherov.openide.tools.go

/** Small lexical editor rule, intentionally not a Go parser or formatter. */
internal object GoIndent {
    fun inRawOrComment(text: CharSequence, end: Int): Boolean {
        // Bounded lexical state check; for long prefixes decline auto-indentation conservatively.
        if (end > 65536) return true
        var i = 0
        var state = 0 // 0 code, 1 raw, 2 quote, 3 rune, 4 block comment, 5 line comment
        while (i < end) {
            val c = text[i]; val next = if (i + 1 < end) text[i + 1] else '\u0000'
            when (state) {
                0 -> when {
                    c == '`' -> state = 1
                    c == '"' -> state = 2
                    c == '\'' -> state = 3
                    c == '/' && next == '*' -> { state = 4; i++ }
                    c == '/' && next == '/' -> { state = 5; i++ }
                }
                1 -> if (c == '`') state = 0
                2, 3 -> if (c == '\\') i++ else if ((state == 2 && c == '"') || (state == 3 && c == '\'') || c == '\n') state = 0
                4 -> if (c == '*' && next == '/') { state = 0; i++ }
                5 -> if (c == '\n') state = 0
            }
            i++
        }
        return state in 1..4
    }
    // After an Enter between auto-paired braces, the closer may still occupy
    // the caret line. Split it once; leave a real tab on the new body line.
    fun splitBlock(previous: String, suffix: String): Pair<String, String>? {
        val code = previous.trimEnd()
        if (!code.endsWith("{") || !suffix.trimStart().startsWith("}")) return null
        if (code.contains('`') || code.contains('"') || code.contains('\'') || code.contains("//") || code.contains("/*")) return null
        val base = previous.takeWhile { it == ' ' || it == '\t' }
        return (base + '\t') to base
    }
    /** Native Enter/Backspace query: no PSI, no document mutation. */
    fun nativeLineIndent(text: CharSequence, previousStart: Int, previousEnd: Int, lineStart: Int, offset: Int, lineEnd: Int): String? {
        if (previousStart < 0 || previousStart > previousEnd || previousEnd >= lineStart ||
            lineStart > offset || offset > lineEnd || lineEnd > text.length) return null
        if (text.subSequence(lineStart, offset).any { it != ' ' && it != '\t' } || inRawOrComment(text, previousEnd)) return null
        return afterEnter(text.subSequence(previousStart, previousEnd).toString(), text.subSequence(offset, lineEnd).toString())
    }
    fun afterEnter(previous: String, suffix: String): String {
        val base = previous.takeWhile { it == ' ' || it == '\t' }
        val code = previous.trimEnd()
        // Conservative: don't infer nesting on lines with a quote/comment marker.
        if (code.contains('`') || code.contains('"') || code.contains('\'') || code.contains("//") || code.contains("/*")) return base
        if (suffix.trimStart().startsWith("}") || suffix.trimStart().startsWith(")")) return base
        return if (code.endsWith("{") || code.endsWith("(") || code.endsWith("[")) base + '\t' else base
    }
}
