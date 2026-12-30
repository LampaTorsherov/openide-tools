package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

/** A context action consumes observed Go metadata, never derives an import path
 * from a directory name. Ambiguous workspace contexts must be selected explicitly. */
internal data class GoContextPackage(val importPath: String, val directory: Path, val context: Path,
                                     val workspace: Path?, val packageNames: Set<String>, val hasTests: Boolean)

internal fun goContextPackage(directory: Path, candidates: Iterable<GoContextPackage>, application: Boolean): GoContextPackage? {
    val matches = candidates.filter { it.directory == directory }.distinct()
    val selected = matches.singleOrNull() ?: return null
    return selected.takeIf { if (application) it.packageNames == setOf("main") else it.hasTests }
}

/** Source membership comes from the current go list graph. Stem matches only affect ordering. */
internal fun goTestCounterparts(current: String, active: Set<String>): List<String> {
    if (current !in active || !current.endsWith(".go")) return emptyList()
    val test = current.endsWith("_test.go")
    val mate = if (test) current.removeSuffix("_test.go") + ".go" else current.removeSuffix(".go") + "_test.go"
    return active.filter { it.endsWith(".go") && it.endsWith("_test.go") != test &&
        '/' !in it && '\\' !in it && it.none(Char::isISOControl) }
        .sortedWith(compareBy<String> { it != mate }.thenBy { it })
}

internal fun isGoDirective(line: String) = line.startsWith("//go:generate ") || line.startsWith("//go:generate\t")

/** Go matches -run against the entire trimmed directive, before processing aliases.
 * A filtered-out -command could turn an alias into an unrelated program on PATH. */
internal fun goGenerateArgs(text: String, line: Int, file: String): List<String> {
    require(file.endsWith(".go") && file.none { it == '/' || it == '\\' || it.isISOControl() })
    val lines = text.lineSequence()
    // Go bytes.TrimSpace includes NEL and excludes the ASCII file separators.
    fun trimmed(value: String) = value.trimEnd { it == '\u0085' || (it.isWhitespace() && it !in '\u001c'..'\u001f') }
    val selected = trimmed(requireNotNull(lines.elementAtOrNull(line)))
    require(isGoDirective(selected) && selected.length <= 2048 && selected.none { it.isISOControl() && it != '\t' })
    var matches = 0
    for ((index, raw) in lines.withIndex()) {
        if (!isGoDirective(raw)) continue
        if (trimmed(raw) == selected) matches++
        if (index <= line) {
            val command = raw.removePrefix("//go:generate").trimStart().substringBefore(' ').substringBefore('\t')
            require(command.isNotEmpty() && command != "-command" && '"' !in command && '$' !in command) {
                "Use Go Tool for aliases or computed generator names"
            }
        }
    }
    require(matches == 1) { "Go cannot select just one copy of a repeated directive" }
    val pattern = buildString {
        append('^')
        for (ch in selected) {
            if (ch in "\\.+*?()|[]{}^$") append('\\')
            append(ch)
        }
        append('$')
    }
    return listOf("generate", "-run=$pattern", "./$file")
}
