package io.github.lampatorsherov.openide.tools.go

internal fun goVisionSnapshotCurrent(stamp: Long, revision: Long, currentStamp: Long, currentRevision: Long): Boolean =
    stamp == currentStamp && revision == currentRevision

/** One owner per project. LSP shutdown can finish after a replacement initialized.
 * Serialize the ownership change and revision bump together. Refresh only queues UI work. */
internal class GoVisionSessions(private val refresh: () -> Unit) {
    // The project must not retain a descriptor, client or server process.
    class Token
    private var owner: Token? = null

    @Synchronized fun initialized(session: Token) {
        owner = session
        refresh()
    }

    @Synchronized fun stopped(session: Token) {
        if (owner !== session) return
        owner = null
        refresh()
    }
}

/** Text identity of a server-provided declaration anchor. Not a symbol resolver. */
internal object GoDecorationAnchor {
    private fun part(cp: Int) = cp == '_'.code || Character.isLetterOrDigit(cp)
    fun textAt(text: CharSequence, start: Int): String? {
        if (start !in text.indices || !part(Character.codePointAt(text, start))) return null
        if (start > 0 && part(Character.codePointBefore(text, start))) return null
        var end = start
        while (end < text.length) {
            val cp = Character.codePointAt(text, end)
            if (!part(cp)) break
            end += Character.charCount(cp)
        }
        return text.subSequence(start, end).toString()
    }
    /** Bound the identity check to the current declaration line. A new comment
     * prefix invalidates an old anchor even if the identifier is unchanged. */
    fun prefixAt(text: CharSequence, start: Int): String? {
        if (start !in text.indices) return null
        var line = start
        while (line > 0 && text[line - 1] != '\n') {
            if (start - line >= 512) return null
            line--
        }
        return text.subSequence(line, start).toString().trimStart(' ', '\t')
    }
    fun matches(text: CharSequence, start: Int, expected: String): Boolean {
        if (expected.isEmpty() || start !in text.indices || expected.length > text.length - start) return false
        if (start > 0 && part(Character.codePointBefore(text, start))) return false
        val end = start + expected.length
        if (end < text.length && part(Character.codePointAt(text, end))) return false
        return expected.indices.all { text[start + it] == expected[it] }
    }
}
