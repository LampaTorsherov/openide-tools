package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

internal data class GoListedModule(val path: String, val version: String, val dir: String, val main: Boolean = false,
                                   val replacement: GoListedModule? = null, val indirect: Boolean = false, val goVersion: String = "")
internal data class GoDependencyRoot(val label: String, val directory: Path, val standard: Boolean = false,
                                     val vendored: Boolean = false)

/** Resolve only downloaded, versioned modules from the effective module cache. Never a local replace. */
internal fun selectGoDependencyRoots(modules: List<GoListedModule>, cache: Path, project: Path? = null): List<GoDependencyRoot> {
    val realCache = runCatching { cache.toRealPath() }.getOrNull() ?: return emptyList()
    val realProject = project?.let { runCatching { it.toRealPath() }.getOrNull() }
    return modules.mapNotNull { module ->
        if (module.main || module.version.isBlank() || module.path.isBlank()) return@mapNotNull null
        val source = module.replacement ?: module
        if (source.version.isBlank() || source.dir.isBlank()) return@mapNotNull null
        val dir = runCatching { Path.of(source.dir).toRealPath() }.getOrNull() ?: return@mapNotNull null
        if (dir == realCache || !dir.startsWith(realCache) || !Files.isDirectory(dir)) return@mapNotNull null
        if (realProject != null && (dir.startsWith(realProject) || realProject.startsWith(dir))) return@mapNotNull null
        val label = "${module.path}@${module.version}" + if (module.replacement != null) " => ${source.path}@${source.version}" else ""
        GoDependencyRoot(label, dir)
    }.distinctBy { it.directory }.sortedBy { it.label }
}

/** Keep all context-specific identities even when several share a single native root.
 * Path equality is the provider's identity; callers supply observed physical paths. */
internal enum class GoSourceKind { CACHE, VENDOR, LOCAL, WORKSPACE, STANDARD }
internal data class GoProjectionBinding(val context: Path?, val source: GoSourceKind,
                                        val module: GoListedModule?, val root: GoDependencyRoot, val workspace: Path? = null)
internal data class GoProjectionIdentity(val bindings: Map<Path, Set<GoProjectionBinding>>) {
    val physicalRoots: Set<Path> get() = bindings.keys
    fun samePhysicalRoots(other: GoProjectionIdentity): Boolean = physicalRoots == other.physicalRoots
    companion object {
        fun of(bindings: List<GoProjectionBinding>) = GoProjectionIdentity(
            bindings.groupBy { it.root.directory }.mapValues { (_, entries) -> entries.toSet() })
    }
}
