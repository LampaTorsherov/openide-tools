package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.*

/** A draft of native Go content entries. Go modules are manifests, not new JVM
 * modules. Attach adds an existing directory to a selected Go content model. */
internal class GoContentRootsEditor(private val project: Project) : JPanel(BorderLayout()) {
    private data class Root(val owner: Module, val url: String, val excludes: Set<String>, val sources: Set<String>)
    private data class Row(val root: Root, val exclude: String? = null) {
        private fun display(url: String): String = VirtualFileManager.getInstance().findFileByUrl(url)?.let { file ->
            runCatching { goDisplayNativePath(file.toNioPath()) }.getOrNull()
        } ?: goDisplayText(VfsUtilCore.urlToPath(url), escapeBackslash = false)
        override fun toString() = if (exclude == null) "${root.owner.name}: ${display(root.url)}" else "    Excluded: ${display(exclude)}"
    }
    private fun owners() = if (isDedicatedGoProject(project)) ModuleManager.getInstance(project).modules.toList() else emptyList()
    private fun current() = owners().flatMap { module -> ModuleRootManager.getInstance(module).contentEntries.map { entry ->
        Root(module, entry.url, entry.excludeFolders.map { it.url }.toSet(), entry.sourceFolders.map { it.url }.toSet())
    } }.toSet()
    private var baseline = emptySet<Root>()
    private val draft = linkedSetOf<Root>()
    private val attached = mutableSetOf<Pair<Module, String>>()
    private var baselineOwners = emptySet<Module>()
    private val rows = DefaultListModel<Row>()
    private val list = JBList(rows).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = object : com.intellij.ui.ColoredListCellRenderer<Row>() {
            override fun customizeCellRenderer(list: JList<out Row>, value: Row?, index: Int, selected: Boolean, hasFocus: Boolean) {
                if (value == null) return
                icon = if (value.exclude == null) GoIcons.MODULE else null
                val url = value.exclude ?: value.root.url
                val name = if (value.exclude == null) VfsUtilCore.urlToPath(url).trimEnd('/').substringAfterLast('/') else url.removePrefix(value.root.url.trimEnd('/') + "/")
                append((if (value.exclude == null) "" else "    Excluded: ") + goDisplayText(name.ifBlank { VfsUtilCore.urlToPath(url) }), com.intellij.ui.SimpleTextAttributes.REGULAR_ATTRIBUTES)
                append(" — ${value}", com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
    }
    init {
        list.accessibleContext.accessibleName = "Go content roots and exclusions"
        add(ToolbarDecorator.createDecorator(list)
            .setAddActionName("Add content root")
            .setRemoveActionName("Remove selected content root or exclusion")
            .setAddAction { if (isDedicatedGoProject(project)) addRoot(false) }
            .setAddActionUpdater { isDedicatedGoProject(project) }
            .setRemoveAction { if (canRemove()) remove() }
            .setRemoveActionUpdater { canRemove() }
            .disableUpDownActions()
            .setPreferredSize(JBUI.size(480, 92))
            .setMinimumSize(java.awt.Dimension(JBUI.scale(120), maxOf(JBUI.scale(92), list.getFontMetrics(list.font).height * 3 + JBUI.scale(12))))
            .createPanel(), BorderLayout.CENTER)
        val exclude = JButton("Exclude directory…").apply { addActionListener { if (canExclude()) exclude() } }
        fun updateActions() {
            exclude.isEnabled = canExclude()
            exclude.toolTipText = if (exclude.isEnabled) "Exclude a directory below this root" else "Select a content root in a dedicated Go project"
        }
        list.addListSelectionListener { updateActions() }
        updateActions()
        add(GoActionPanel().apply { add(exclude) }, BorderLayout.SOUTH)
    }
    private fun canExclude() = isDedicatedGoProject(project) && list.selectedValue?.let { it.exclude == null } == true
    private fun canRemove() = isDedicatedGoProject(project) && list.selectedValue?.let { it.exclude != null || draft.size > 1 || baseline.isEmpty() } == true
    fun reset() { attached.clear(); baselineOwners = owners().toSet(); baseline = current(); draft.clear(); draft.addAll(baseline); render() }
    /** Advance the baseline without replaying a change over concurrent/native edits.
     * Retain the requested roots only when each owner is exactly old or exactly requested. */
    fun reloadAfterFailure(): String {
        val priorOwners = baselineOwners
        val before = baseline
        val requested = draft.toSet()
        val priorAttached = attached.toSet()
        reset()
        if (priorOwners != baselineOwners || !goCanRetryRoots(baselineOwners, before, requested, baseline) { it.owner }) {
            return "Root models changed independently. Actual roots reloaded. Review changes before applying again."
        }
        if (requested == baseline) return "All requested roots are present."
        draft.clear()
        draft.addAll(requested)
        attached.addAll(priorAttached.filter { (owner, url) -> requested.any { it.owner == owner && it.url == url } && baseline.none { it.owner == owner && it.url == url } })
        render()
        return "Uncommitted root changes remain in the draft. Review them before retrying or reset the draft."
    }
    fun isModified() = draft != baseline
    private fun render(select: Pair<Root, String?>? = list.selectedValue?.let { it.root to it.exclude }) {
        rows.clear()
        for (root in draft.sortedWith(compareBy({ it.owner.name }, { it.url }))) {
            rows.addElement(Row(root)); root.excludes.sorted().forEach { rows.addElement(Row(root, it)) }
        }
        if (select != null) {
            val index = (0 until rows.size()).firstOrNull { i -> rows.getElementAt(i).let { it.root.owner == select.first.owner && it.root.url == select.first.url && it.exclude == select.second } }
            if (index != null) { list.selectedIndex = index; list.ensureIndexIsVisible(index) }
        }
    }
    private fun chooseDirectory(title: String, initial: VirtualFile? = project.basePath?.let {
        com.intellij.openapi.vfs.LocalFileSystem.getInstance().findFileByPath(it.replace(java.io.File.separatorChar, '/'))
    }): VirtualFile? = FileChooser.chooseFile(
        FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle(title), project, initial)
        ?.takeIf { it.isValid && it.isDirectory && it.isInLocalFileSystem && goAbsoluteHostPath(it.path) != null }
    private fun report(message: String) = Messages.showErrorDialog(project, message, "Go Content Roots")
    fun addRoot(requireManifest: Boolean) {
        val modules = owners()
        if (modules.isEmpty()) { report("Content roots can be edited only in a dedicated Go project."); return }
        val owner = modules.singleOrNull() ?: run {
            val names = modules.map { it.name }
            val chosen = JOptionPane.showInputDialog(this, "Choose the Go content model", "Go Content Roots",
                JOptionPane.PLAIN_MESSAGE, null, names.toTypedArray(), null) as? String ?: return
            modules.singleOrNull { it.name == chosen } ?: return
        }
        val directory = chooseDirectory(if (requireManifest) "Attach existing Go module" else "Choose content root") ?: return
        if (requireManifest && directory.findChild("go.mod")?.isDirectory != false) { report("Select a directory containing go.mod."); return }
        if (draft.any { it.url == directory.url }) { report("This content root already exists."); return }
        if (requireManifest) attached.add(owner to directory.url)
        draft.add(baseline.singleOrNull { it.owner == owner && it.url == directory.url } ?: Root(owner, directory.url, emptySet(), emptySet())); render()
    }
    private fun exclude() {
        val root = list.selectedValue?.root ?: run { report("Select a content root first."); return }
        val file = VirtualFileManager.getInstance().findFileByUrl(root.url) ?: run { report("The content root is unavailable."); return }
        val child = chooseDirectory("Choose directory to exclude", file) ?: return
        if (!VfsUtilCore.isAncestor(file, child, true)) { report("Choose a directory below the selected content root."); return }
        draft.remove(root); draft.add(root.copy(excludes = root.excludes + child.url)); render(root to null)
    }
    private fun remove() {
        if (!canRemove()) return
        val row = list.selectedValue ?: return
        if (row.exclude == null && Messages.showYesNoDialog(project, "Remove this content root and its root metadata from the project? No files will be deleted.",
                "Remove Go Content Root", Messages.getQuestionIcon()) != Messages.YES) return
        draft.remove(row.root)
        if (row.exclude == null) attached.remove(row.root.owner to row.root.url)
        if (row.exclude != null) draft.add(row.root.copy(excludes = row.root.excludes - row.exclude))
        render()
    }
    fun preflight() {
        if (!isModified()) return
        if (draft.isEmpty() && baseline.isNotEmpty()) throw ConfigurationException("Keep at least one Go content root. The project cannot resolve an explicitly empty root set.")
        if (owners().toSet() != baselineOwners || current() != baseline) throw ConfigurationException("Native content roots changed; reload settings.")
        for (root in draft) {
            val old = baseline.singleOrNull { it.owner == root.owner && it.url == root.url }
            val file = VirtualFileManager.getInstance().findFileByUrl(root.url)
            if (old == null && (file == null || !file.isValid || !file.isDirectory || !file.isInLocalFileSystem))
                throw ConfigurationException("A newly selected content root is unavailable.")
            if ((root.owner to root.url) in attached && file?.findChild("go.mod")?.let { it.isValid && !it.isDirectory } != true)
                throw ConfigurationException("An attached module no longer contains go.mod.")
            for (url in root.excludes - old?.excludes.orEmpty()) {
                val child = VirtualFileManager.getInstance().findFileByUrl(url)
                if (file == null || child == null || !child.isValid || !child.isDirectory || !VfsUtilCore.isAncestor(file, child, true))
                    throw ConfigurationException("A newly selected excluded directory is unavailable or outside its root.")
            }
        }
    }
    internal class CommitFailure(val committed: Int, val total: Int, val observed: String, cause: Exception) :
        RuntimeException("Content-root commit failed", cause)

    /** Stage all affected native models before committing any. */
    internal class Staged(private val models: Map<Module, ModifiableRootModel>, private val preflight: () -> Unit, private val observation: () -> String = { "no root changes" }) {
        private val committed = mutableSetOf<Module>()
        fun commit() {
            try {
                WriteAction.run<RuntimeException> {
                    preflight()
                    for ((module, model) in models) { model.commit(); committed.add(module) }
                }
            } catch (e: Exception) {
                throw CommitFailure(committed.size, models.size, runCatching { observation() }.getOrDefault("unavailable"), e)
            } finally { dispose() }
        }
        fun dispose() {
            models.filterKeys { it !in committed }.values.forEach { model -> if (!model.isDisposed) runCatching { model.dispose() } }
        }
    }
    fun stage(): Staged {
        val staged = linkedMapOf<Module, ModifiableRootModel>()
        if (!isModified()) return Staged(staged, {})
        try {
            WriteAction.run<RuntimeException> {
                preflight()
                for (module in baselineOwners) {
                    val old = baseline.filter { it.owner == module }.associateBy { it.url }
                    val next = draft.filter { it.owner == module }.associateBy { it.url }
                    if (old == next) continue
                    val model = ModuleRootManager.getInstance(module).modifiableModel
                    staged[module] = model
                    for (entry in model.contentEntries) if (entry.url !in next) model.removeContentEntry(entry)
                    for ((url, root) in next) {
                        val entry = model.contentEntries.singleOrNull { it.url == url } ?: model.addContentEntry(url)
                        entry.excludeFolders.filter { it.url !in root.excludes }.forEach { entry.removeExcludeFolder(it) }
                        val existing = entry.excludeFolders.map { it.url }.toSet()
                        (root.excludes - existing).forEach { entry.addExcludeFolder(it) }
                    }
                }
            }
            return Staged(staged, ::preflight) {
                val actual = current()
                staged.keys.mapIndexed { index, module ->
                    val a = actual.filter { it.owner == module }.toSet()
                    val b = baseline.filter { it.owner == module }.toSet()
                    val d = draft.filter { it.owner == module }.toSet()
                    "model #${index + 1}=${goCommitObservation(b, d, a)}"
                }.joinToString(", ")
            }
        } catch (_: Exception) {
            Staged(staged, {}).dispose()
            throw ConfigurationException("Cannot stage native content roots. No root changes were committed.")
        }
    }
}
