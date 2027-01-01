package io.github.lampatorsherov.openide.tools.go

import com.intellij.navigation.ItemPresentation
import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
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
internal data class GoSyntheticLibrary(val presentation: GoLibraryPresentation, val root: VirtualFile) :
    SyntheticLibrary(root.url, null), ItemPresentation {
    // The indexer can format a retained descriptor after VFS shutdown.
    // Use the immutable projection path and never stringify the VirtualFile.
    override fun toString(): String = "GoSyntheticLibrary(" + presentation.root.directory + ")"

    // VFS may invalidate a root before the asynchronous resolver publishes its
    // next graph. Platform consumers can also retain an earlier library object.
    override fun getSourceRoots(): Collection<VirtualFile> =
        if (root.isValid && root.isDirectory) listOf(root) else emptyList()
    override fun getPresentableText(): String = presentation.label
    override fun getLocationString(): String = goDisplayNativePath(presentation.root.directory)
    override fun getIcon(unused: Boolean): Icon = when (presentation.source) {
        GoSourceKind.STANDARD -> GoIcons.SDK
        GoSourceKind.WORKSPACE -> GoIcons.WORK
        GoSourceKind.VENDOR -> GoIcons.VENDOR
        GoSourceKind.LOCAL -> GoIcons.LOCAL
        GoSourceKind.CACHE -> GoIcons.DEPENDENCY
    }
}

internal class GoLibraryUpdate(private val previous: List<GoSyntheticLibrary>, val libraries: List<GoSyntheticLibrary>) {
    val change = goProjectionChange(previous.associate { it.root to it.presentation },
        libraries.associate { it.root to it.presentation })

    // A moved directory can remain valid but no longer own the observed URL.
    private val urls = libraries.map { it.root.url }
    fun current(published: List<GoSyntheticLibrary>): Boolean = previous === published && libraries.indices.all { index ->
        val root = libraries[index].root
        root.isValid && root.isDirectory && root.url == urls[index]
    }
}

@Service(Service.Level.PROJECT)
internal class GoLibraryProjection(private val project: Project) {
    @Volatile private var publishedLibraries: List<GoSyntheticLibrary> = emptyList()

    // Filter at read time as well as publication: a VFS deletion listener may
    // query libraries before our resolver receives the invalidation event.
    val libraries: List<GoSyntheticLibrary>
        get() {
            val current = publishedLibraries
            return if (current.all { it.root.isValid && it.root.isDirectory }) current
            else current.filter { it.root.isValid && it.root.isDirectory }
        }

    /** The resolver refreshes directories before taking this read action.
     * SDK attachment can also project an already prepared set of bindings. */
    fun prepare(roots: List<GoLibraryPresentation>, checkCanceled: () -> Unit = {}): GoLibraryUpdate =
        ReadAction.computeBlocking<GoLibraryUpdate, RuntimeException> { matchRoots(roots, checkCanceled) }

    private fun matchRoots(roots: List<GoLibraryPresentation>, checkCanceled: () -> Unit): GoLibraryUpdate {
        val content = ModuleManager.getInstance(project).modules.flatMap { ModuleRootManager.getInstance(it).contentRoots.toList() }
        val next = roots.mapNotNull { presentation ->
            checkCanceled()
            val root = presentation.root
            val file = LocalFileSystem.getInstance().findFileByNioFile(root.directory)?.takeIf { it.isValid && it.isDirectory } ?: return@mapNotNull null
            // Vendor has a dependency identity even when its physical source already belongs to project content.
            // Reuse the same VirtualFile roots and native index; do not generate copies or module entries.
            if (content.any { VfsUtilCore.isAncestor(file, it, false) ||
                    !root.vendored && VfsUtilCore.isAncestor(it, file, false) }) return@mapNotNull null
            GoSyntheticLibrary(presentation, file)
        }.groupBy { it.root.url }.values.map { aliases ->
            val primary = aliases.first()
            if (aliases.size == 1) primary else primary.copy(presentation = primary.presentation.copy(
                bindings = aliases.flatMap { it.presentation.bindings }.toSet()))
        }
        // Keep invalid old roots for removal notifications.
        return GoLibraryUpdate(publishedLibraries, next)
    }

    fun isCurrent(update: GoLibraryUpdate) = update.current(publishedLibraries)

    /** Only final validation, installation and notifications require write access. */
    fun publish(update: GoLibraryUpdate) {
        val old = publishedLibraries
        check(update.current(old)) { "Go library roots changed before publication" }
        if (update.change == GoProjectionChange.NONE) return
        val next = update.libraries
        publishedLibraries = next
        if (update.change == GoProjectionChange.PRESENTATION) {
            // No indexing event for a label/order change. Redraw after the write action.
            ApplicationManager.getApplication().invokeLater {
                if (!project.isDisposed) ProjectView.getInstance(project).refresh()
            }
            return
        }
        AdditionalLibraryRootsListener.fireAdditionalLibraryChanged(project, "Go External Libraries",
            old.map { it.root }, next.map { it.root }, "Go Tools project resolution")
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
