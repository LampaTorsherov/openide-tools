package io.github.lampatorsherov.openide.tools.go

/** Small lexical editor rule, intentionally not a Go parser or formatter. */
internal object GoIndent {
    // Pending delimiter/escape states make checkpoints safe even in the middle
    // of a two-character token. No lookahead past the requested offset.
    enum class State { CODE, SLASH, RAW, QUOTE, QUOTE_ESCAPE, RUNE, RUNE_ESCAPE, BLOCK, BLOCK_STAR, LINE }
    fun step(state: State, c: Char): State = when (state) {
        State.CODE -> when (c) {
            '/' -> State.SLASH
            '`' -> State.RAW
            '"' -> State.QUOTE
            '\'' -> State.RUNE
            else -> State.CODE
        }
        State.SLASH -> when (c) { '/' -> State.LINE; '*' -> State.BLOCK; else -> step(State.CODE, c) }
        State.RAW -> if (c == '`') State.CODE else state
        State.QUOTE -> when (c) { '\\' -> State.QUOTE_ESCAPE; '"', '\n' -> State.CODE; else -> state }
        State.RUNE -> when (c) { '\\' -> State.RUNE_ESCAPE; '\'', '\n' -> State.CODE; else -> state }
        State.QUOTE_ESCAPE -> if (c == '\n') State.CODE else State.QUOTE
        State.RUNE_ESCAPE -> if (c == '\n') State.CODE else State.RUNE
        State.BLOCK -> if (c == '*') State.BLOCK_STAR else state
        State.BLOCK_STAR -> when (c) { '/' -> State.CODE; '*' -> state; else -> State.BLOCK }
        State.LINE -> if (c == '\n') State.CODE else state
    }
    fun inRawOrComment(text: CharSequence, end: Int, includeLineComment: Boolean = false): Boolean =
        isProtected(GoIndentPrefix().stateAt(text, end), includeLineComment)

    fun isProtected(state: State?, includeLineComment: Boolean = false): Boolean = when (state) {
        State.CODE, State.SLASH -> false
        State.LINE -> includeLineComment
        else -> true // unknown, raw, quoted or block comment
    }
    fun splitBlock(previous: String, suffix: String, state: State? = GoIndentPrefix().stateAt(previous, previous.length)): Pair<String, String>? {
        val code = previous.trimEnd()
        if (!code.endsWith("{") || !suffix.trimStart().startsWith("}") || isProtected(state, true)) return null
        val base = previous.takeWhile { it == ' ' || it == '\t' }
        return (base + '\t') to base
    }
    /** Native Enter/Backspace query: no PSI, no document mutation. */
    fun nativeLineIndent(text: CharSequence, previousStart: Int, previousEnd: Int, lineStart: Int, offset: Int, lineEnd: Int,
                         prefix: GoIndentPrefix = GoIndentPrefix()): String? {
        if (previousStart < 0 || previousStart > previousEnd || previousEnd >= lineStart ||
            lineStart > offset || offset > lineEnd || lineEnd > text.length ||
            previousEnd - previousStart > 65536 || lineEnd - lineStart > 65536) return null
        val state = prefix.stateAt(text, previousEnd)
        if (text.subSequence(lineStart, offset).any { it != ' ' && it != '\t' } || isProtected(state)) return null
        return afterEnter(text.subSequence(previousStart, previousEnd).toString(), text.subSequence(offset, lineEnd).toString(), state)
    }
    fun afterEnter(previous: String, suffix: String, state: State? = GoIndentPrefix().stateAt(previous, previous.length)): String {
        val base = previous.takeWhile { it == ' ' || it == '\t' }
        val code = previous.trimEnd()
        if (isProtected(state, true)) return base
        if (suffix.trimStart().startsWith("}") || suffix.trimStart().startsWith(")")) return base
        return if (code.endsWith("{") || code.endsWith("(") || code.endsWith("[")) base + '\t' else base
    }
}

/** Document-owned sparse lexical prefix cache. Edits invalidate only the suffix.
 * Each request scans at most 256 Ki UTF-16 units. Unknown state leaves indentation
 * to the host; subsequent requests can continue from retained checkpoints. */
internal class GoIndentPrefix {
    private val checkpoints = java.util.TreeMap<Int, GoIndent.State>().apply { put(0, GoIndent.State.CODE) }
    /** Warm a bounded prefix off the UI thread, then merge only for the same document revision. */
    fun warm(text: CharSequence, end: Int, canceled: () -> Boolean = { false }) {
        val limit = end.coerceIn(0, text.length)
        var cursor = 0
        while (cursor < limit && !canceled()) {
            cursor += minOf(262144, limit - cursor)
            stateAt(text, cursor)
        }
    }
    @Synchronized fun fork(): GoIndentPrefix = GoIndentPrefix().also { it.checkpoints.putAll(checkpoints) }
    fun mergeFrom(other: GoIndentPrefix) {
        val copy = synchronized(other) { java.util.TreeMap(other.checkpoints) }
        synchronized(this) {
            checkpoints.putAll(copy)
            while (checkpoints.size > 4096) checkpoints.remove(checkpoints.higherKey(0))
        }
    }
    @Synchronized fun invalidate(offset: Int) { checkpoints.tailMap(offset.coerceAtLeast(0), false).clear() }
    @Synchronized fun stateAt(text: CharSequence, end: Int): GoIndent.State? {
        if (end !in 0..text.length) return null
        val entry = checkpoints.floorEntry(end)
        var cursor = entry.key
        var state = entry.value
        val limit = cursor + minOf(end - cursor, 262144)
        while (cursor < limit) {
            state = GoIndent.step(state, text[cursor++])
            if (cursor % 4096 == 0) {
                checkpoints[cursor] = state
                // Keep bounded memory; preserve the origin and most recent scan.
                if (checkpoints.size > 4096) checkpoints.remove(checkpoints.higherKey(0))
            }
        }
        return state.takeIf { cursor == end }
    }
}

/** Expand statement/declaration snippets only at the first token of a line. */
internal fun goTemplatePosition(text: CharSequence, offset: Int, prefix: GoIndentPrefix): Boolean {
    if (offset !in 0..text.length) return false
    var i = offset
    while (i > 0 && text[i - 1] != '\n') {
        if (offset - i >= 65536 || text[i - 1] !in " \t") return false
        i--
    }
    return prefix.stateAt(text, offset) == GoIndent.State.CODE
}
