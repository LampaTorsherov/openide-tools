package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

internal data class GoListedModule(val path: String, val version: String, val dir: String, val main: Boolean = false,
                                   val replacement: GoListedModule? = null, val indirect: Boolean = false, val goVersion: String = "")
internal data class GoDependencyRoot(val label: String, val directory: Path, val standard: Boolean = false,
                                     val vendored: Boolean = false)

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
