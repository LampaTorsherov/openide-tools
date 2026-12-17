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
