package io.github.lampatorsherov.openide.tools.go

import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.components.Service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsListener
import com.intellij.openapi.roots.AdditionalLibraryRootsProvider
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.SyntheticLibrary
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import javax.swing.Icon

/** An in-memory project projection, not persisted module entries containing machine-specific cache paths. */
internal data class GoSyntheticLibrary(val label: String, val root: VirtualFile, val standard: Boolean) :
    SyntheticLibrary(root.url, null), ItemPresentation {
    override fun getSourceRoots(): Collection<VirtualFile> = listOf(root)
    override fun getPresentableText(): String = label
    override fun getLocationString(): String? = null
    override fun getIcon(unused: Boolean): Icon = GoIcons.MODULE
}

@Service(Service.Level.PROJECT)
internal class GoLibraryProjection(private val project: Project) {
    @Volatile var libraries: List<GoSyntheticLibrary> = emptyList()
        private set

    /** EDT/write access; all actual filesystem discovery/refresh happened before publication. */
    fun publish(roots: List<GoDependencyRoot>): Boolean {
        val content = ModuleManager.getInstance(project).modules.flatMap { ModuleRootManager.getInstance(it).contentRoots.toList() }
        val next = roots.mapNotNull { root ->
            val file = LocalFileSystem.getInstance().findFileByNioFile(root.directory)?.takeIf { it.isValid && it.isDirectory } ?: return@mapNotNull null
            // Vendor has a dependency identity even when its physical source already belongs to project content.
            // Reuse the same VirtualFile roots and native index; do not generate copies or module entries.
            if (content.any { VfsUtilCore.isAncestor(file, it, false) ||
                    !root.vendored && VfsUtilCore.isAncestor(it, file, false) }) return@mapNotNull null
            GoSyntheticLibrary(root.label, file, root.standard)
        }.distinctBy { it.root.url }
        val old = libraries
        if (GoResearchTrace.enabled(project)) GoResearchTrace.event(project, "projection.diff", "old=${old.size} new=${next.size} physicalChanged=${old.map { it.root.url }.toSet() != next.map { it.root.url }.toSet()} presentationOrOrderChanged=${old != next}")
        if (old == next) return false
        libraries = next
        // The single logical Go project projection changed. Publish the entire root diff once.
        AdditionalLibraryRootsListener.fireAdditionalLibraryChanged(project, "Go External Libraries",
            old.map { it.root }, next.map { it.root }, "Go Tools project resolution")
        return true
    }

    /** Discard only previously generated Go Tools entries; they are no longer part of the project model. */
    fun removeGeneratedModuleLibraries() {
        for (module in ModuleManager.getInstance(project).modules) {
            val roots = ModuleRootManager.getInstance(module)
            if (roots.orderEntries.none { it is com.intellij.openapi.roots.LibraryOrderEntry && it.library?.name?.startsWith(GO_LIBRARY_PREFIX) == true }) continue
            val model = roots.modifiableModel
            var committed = false
            try {
                val table = model.moduleLibraryTable
                val generated = table.libraries.filter { it.name?.startsWith(GO_LIBRARY_PREFIX) == true }
                generated.forEach(table::removeLibrary)
                if (generated.isNotEmpty()) { model.commit(); committed = true }
            } finally { if (!committed) model.dispose() }
        }
    }
}

class GoAdditionalLibraries : AdditionalLibraryRootsProvider() {
    override fun getAdditionalProjectLibraries(project: Project): Collection<SyntheticLibrary> =
        if (project.isDisposed) emptyList() else project.getServiceIfCreated(GoLibraryProjection::class.java)?.libraries.orEmpty()
}
