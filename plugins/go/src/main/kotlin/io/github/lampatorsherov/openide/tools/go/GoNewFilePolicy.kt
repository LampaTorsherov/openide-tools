package io.github.lampatorsherov.openide.tools.go

private val goKeywords = setOf("break", "default", "func", "interface", "select", "case", "defer", "go", "map", "struct",
    "chan", "else", "goto", "package", "switch", "const", "fallthrough", "if", "range", "type", "continue", "for", "import", "return", "var")

private fun goIdentifierStart(cp: Int) = cp == '_'.code || Character.isLetter(cp)
private fun goIdentifierPart(cp: Int) = goIdentifierStart(cp) || Character.isDigit(cp)
internal fun goPackageNameValid(name: String): Boolean = name.isNotEmpty() && name != "_" && name !in goKeywords &&
    goIdentifierStart(name.codePointAt(0)) && name.codePoints().allMatch(::goIdentifierPart)

/** Header-only lexical convenience for file templates; never used for navigation/analysis. */
internal fun goPackageFromHeader(text: String): String? {
    var i = if (text.startsWith('\uFEFF')) 1 else 0
    fun skipTrivia(): Boolean {
        while (i < text.length) {
            when {
                text[i].isWhitespace() -> i++
                text.startsWith("//", i) -> { i = text.indexOf('\n', i + 2).takeIf { it >= 0 } ?: text.length }
                text.startsWith("/*", i) -> {
                    val end = text.indexOf("*/", i + 2)
                    if (end < 0) return false
                    i = end + 2
                }
                else -> return true
            }
        }
        return false
    }
    if (!skipTrivia() || !text.startsWith("package", i)) return null
    i += 7
    if (i >= text.length || goIdentifierPart(text.codePointAt(i)) || !skipTrivia()) return null
    val start = i
    while (i < text.length && goIdentifierPart(text.codePointAt(i))) i += Character.charCount(text.codePointAt(i))
    return text.substring(start, i).takeIf(::goPackageNameValid)
}

internal fun goDefaultPackage(directoryName: String): String {
    val candidate = buildString { directoryName.codePoints().forEach { cp -> appendCodePoint(if (goIdentifierPart(cp)) cp else '_'.code) } }
    return candidate.takeIf(::goPackageNameValid) ?: "main"
}

/** The native template supplies .go. Never append it twice or create an ignored source. */
internal fun goNewFileBase(input: String, test: Boolean): String? {
    val name = input.trim().let { if (it.endsWith(".go", true)) it.dropLast(3) else it }
    if (name.isBlank() || name.startsWith('.') || name.startsWith('_') || name.endsWith('.') ||
        !name.codePoints().allMatch { Character.isLetterOrDigit(it) || it == '_'.code || it == '-'.code || it == '.'.code }) return null
    val reserved = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }
    val result = if (test && !name.endsWith("_test")) "${name}_test" else name
    return result.takeUnless { it.substringBefore('.').uppercase(java.util.Locale.ROOT) in reserved }
}
