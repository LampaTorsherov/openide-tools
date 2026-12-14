package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

internal data class GoPackageChoice(val name: String, val cwd: Path, val context: Path, val workspace: Path?)
internal fun goSortPackageChoices(values: List<GoPackageChoice>): List<GoPackageChoice> = values.distinct().sortedWith(
    compareBy({ it.name }, { it.context.toString() }, { it.cwd.toString() }, { it.workspace?.toString().orEmpty() }))
internal fun goFilterPackageChoices(values: List<GoPackageChoice>, query: String): List<GoPackageChoice> =
    if (query.isBlank()) values else values.filter {
        it.name.contains(query, true) || it.cwd.toString().contains(query, true) || it.context.toString().contains(query, true) ||
            it.workspace?.toString()?.contains(query, true) == true
    }

internal data class GoSdkCandidate(val home: Path, val version: String?, val source: String, val rootConflict: Boolean)

/** Inspect only installed SDK layout. Never validate a launcher by executing it,
 * and never represent a candidate as an observed effective toolchain. */
internal fun goFindSdkCandidate(selection: String, source: String, root: String?, inherited: Map<String, String>,
                                host: GoHost = GoHost.current()): GoSdkCandidate? {
    val discovery = inherited.filterKeys { host.key(it) != "GOROOT" }.toMutableMap()
    root?.let { discovery["GOROOT"] = it }
    val paths = if (selection.isBlank()) goSdkLaunchers(discovery, host) else listOfNotNull(goAbsoluteHostPath(selection))
    val (launcher, home) = paths.firstNotNullOfOrNull { path ->
        if (!goUsableExecutable(path)) null else resolveGoSdkHome(path, goAbsoluteHostPath(root), host.executableSuffix)?.let { path to it }
    } ?: return null
    val version = runCatching {
        val file = home.resolve("VERSION")
        if (!Files.isRegularFile(file)) null else Files.newInputStream(file).use { it.readNBytes(256) }.toString(Charsets.UTF_8)
            .lineSequence().firstOrNull()?.trim()?.takeIf { it.matches(Regex("go[0-9][A-Za-z0-9.\\-]*")) }
    }.getOrNull()
    val origin = if (selection.isNotBlank()) source else {
        val path = inherited.entries.firstOrNull { host.key(it.key) == "PATH" }?.value
        if (goHostPathEntries(path, host).any { it.resolve("go${host.executableSuffix}") == launcher }) "PATH" else "GOROOT"
    }
    return GoSdkCandidate(home, version, origin, goSdkRootConflict(launcher, root, host.executableSuffix))
}
