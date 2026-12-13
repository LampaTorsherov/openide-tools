package io.github.lampatorsherov.openide.tools.go

/** Lossless, restartable lexical classification only. gopls owns validation and semantics. */
internal enum class ManifestKind { SPACE, COMMENT, DIRECTIVE, PATH, VERSION, CHECKSUM, PUNCTUATION }
internal data class ManifestToken(val kind: ManifestKind, val end: Int)
internal object GoManifestLex {
    private val directives = setOf("module", "go", "toolchain", "require", "replace", "exclude", "retract", "use", "tool", "godebug", "ignore")
    private val version = Regex("(?:v[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][0-9A-Za-z.+-]+)?(?:/go\\.mod)?|[0-9]+(?:\\.[0-9]+)+(?:[A-Za-z0-9.+-]*)|go[0-9]+(?:\\.[0-9]+)+(?:[A-Za-z0-9.+-]*))")
    fun next(s: CharSequence, start: Int, limit: Int): ManifestToken {
        require(start < limit)
        var end = start + 1
        val c = s[start]
        fun arrow(i: Int) = i + 1 < limit && s[i] == '=' && s[i + 1] == '>'
        fun comment(i: Int) = i + 1 < limit && s[i] == '/' && s[i + 1] == '/'
        val kind = when {
            c.isWhitespace() -> { while (end < limit && s[end].isWhitespace()) end++; ManifestKind.SPACE }
            comment(start) -> { while (end < limit && s[end] !in "\r\n") end++; ManifestKind.COMMENT }
            s.subSequence(start, minOf(limit, start + 3)).toString() == "h1:" -> {
                while (end < limit && !s[end].isWhitespace()) end++
                ManifestKind.CHECKSUM
            }
            arrow(start) -> { end++; ManifestKind.PUNCTUATION }
            c in "()[]," -> ManifestKind.PUNCTUATION
            c == '"' || c == '`' -> {
                while (end < limit && s[end] !in "\r\n") {
                    val ch = s[end++]
                    if (ch == c) break
                    if (c == '"' && ch == '\\' && end < limit && s[end] !in "\r\n") end++
                }
                ManifestKind.PATH
            }
            else -> {
                while (end < limit && !s[end].isWhitespace() && s[end] !in "()[],\"`" && !arrow(end) && !comment(end)) end++
                val word = s.subSequence(start, end).toString()
                when {
                    word.startsWith("h1:") -> ManifestKind.CHECKSUM
                    word in directives && firstOnLine(s, start) -> ManifestKind.DIRECTIVE
                    version.matches(word) -> ManifestKind.VERSION
                    else -> ManifestKind.PATH
                }
            }
        }
        return ManifestToken(kind, end)
    }
    private fun firstOnLine(s: CharSequence, offset: Int): Boolean {
        var i = offset - 1
        while (i >= 0 && s[i] in " \t") i--
        return i < 0 || s[i] in "\r\n"
    }
}
