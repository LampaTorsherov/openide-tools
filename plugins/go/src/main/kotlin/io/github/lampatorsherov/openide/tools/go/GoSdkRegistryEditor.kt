package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.Messages
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.nio.file.Path
import javax.swing.*

/** A narrow Go-only delta, never a clone or apply of the global SDK model. */
internal class GoSdkRegistryEditor(private val project: Project, private val selection: GoSdkSelection) : JPanel(BorderLayout()) {
    private data class Entry(val sdk: Sdk?, val name: String, val home: String, val version: String?) {
        override fun toString() = "$name — $home" + if (sdk == null) " (pending Add)" else ""
    }
    private val table get() = ProjectJdkTable.getInstance(project)
    private fun current() = table.allJdks.filter { it.sdkType is GoSdkType }.map { Entry(it, it.name, it.homePath.orEmpty(), it.versionString) }
    private var baseline = emptyList<Entry>()
    private val entries = DefaultListModel<Entry>()
    private val list = object : JBList<Entry>(entries) {
        override fun getScrollableTracksViewportWidth() = true
        override fun getToolTipText(event: java.awt.event.MouseEvent): String? {
            val index = locationToIndex(event.point)
            if (index < 0 || getCellBounds(index, index)?.contains(event.point) != true) return null
            return "<html>" + goDisplayText(model.getElementAt(index).home, escapeBackslash = false)
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</html>"
        }
    }.apply { toolTipText = "SDK home" }
    init {
        list.cellRenderer = object : com.intellij.ui.ColoredListCellRenderer<Entry>() {
            override fun customizeCellRenderer(list: JList<out Entry>, value: Entry?, index: Int, selected: Boolean, hasFocus: Boolean) {
                if (value == null) return
                icon = GoIcons.SDK
                append(goDisplayText(value.name), com.intellij.ui.SimpleTextAttributes.REGULAR_ATTRIBUTES)
                value.version?.let { append(" · ${goDisplayText(it)}", com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES) }
                if (value.sdk == null) append(" (pending Add)", com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
        list.accessibleContext.accessibleName = "Registered Go SDKs"
        val registryPanel = ToolbarDecorator.createDecorator(list)
            .setAddActionName("Add Go SDK")
            .setRemoveActionName("Remove selected Go SDKs")
            .setAddAction { addSdk() }
            .setRemoveAction { removeSelected() }
            .setRemoveActionUpdater { removableSelection() }
            .disableUpDownActions()
            .setPreferredSize(JBUI.size(480, 108))
            .setMinimumSize(java.awt.Dimension(JBUI.scale(120), maxOf(JBUI.scale(108), list.getFontMetrics(list.font).height * 3 + JBUI.scale(12))))
            .createPanel()
        add(registryPanel, BorderLayout.CENTER)
        add(GoComment("Registered Go SDKs (changes apply on OK / Apply)"), BorderLayout.NORTH)
        val use = JButton("Use selected").apply {
            addActionListener { list.selectedValuesList.singleOrNull()?.let(::launcher)?.let { selection.selection = it } }
        }
        val selectedHome = object : com.intellij.ui.components.JBTextField(20) {
            override fun scrollRectToVisible(aRect: java.awt.Rectangle) { if (isFocusOwner) super.scrollRectToVisible(aRect) }
        }.apply {
            isEditable = false; accessibleContext.accessibleName = "Selected SDK home"
            emptyText.text = "Select an SDK"
        }
        fun updateUse() {
            val home = list.selectedValuesList.singleOrNull()?.home.orEmpty()
            if (selectedHome.text != home) { selectedHome.text = home; selectedHome.caretPosition = 0 }
            selectedHome.toolTipText = "<html>" + goDisplayText(home, escapeBackslash = false).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</html>"
            val chosen = list.selectedValue?.let(::launcher)
            use.isEnabled = list.selectedIndices.size == 1 && chosen != null && chosen != selection.selection
            use.toolTipText = if (use.isEnabled) "Use this SDK for the project" else "Select a different Go SDK"
        }
        // The native toolbar may retain a presentation calculated for the previous
        // selection (notably when the same dialog page is reopened). Request a
        // normal action update, never force-enable a guarded Remove action.
        var updateQueued = false
        fun updateActions() {
            updateUse()
            if (updateQueued) return
            updateQueued = true
            SwingUtilities.invokeLater {
                updateQueued = false
                if (registryPanel.isShowing) {
                    fun visit(component: java.awt.Component) {
                        if (component is ActionToolbar) component.updateActionsAsync()
                        if (component is java.awt.Container) component.components.forEach(::visit)
                    }
                    visit(registryPanel)
                }
            }
        }
        list.addListSelectionListener { updateActions() }
        selection.onChanged { updateActions() }
        updateUse()
        add(GoValueAction(selectedHome, use, JBUI::scale), BorderLayout.SOUTH)
    }
    /** Read-only reason codes also used by the acceptance companion; do not
     * expose configured paths or local values in diagnostic output. */
    internal fun removalBlockers(): List<String> {
        val chosen = list.selectedValuesList
        if (chosen.isEmpty()) return listOf("no-selection")
        return chosen.flatMap { entry ->
            val draft = if (launcher(entry) == selection.selection) listOf("draft-launcher") else emptyList()
            draft + referenceReasons(entry, selection.selection)
        }.distinct()
    }
    private fun removableSelection(): Boolean = removalBlockers().isEmpty()
    private fun removeSelected() {
        if (!removableSelection()) return
        val removing = list.selectedValuesList
        if (removing.any { referenced(it, selection.selection) }) {
            Messages.showInfoMessage(project, "A selected Go SDK is referenced by an open project or configured launcher. Switch and apply that selection first.", "Go SDKs")
            return
        }
        val index = list.selectedIndex
        list.selectedIndices.sortedDescending().forEach { entries.remove(it) }
        if (entries.size() > 0) list.selectedIndex = minOf(index, entries.size() - 1)
        updateSelectionDraft()
    }
    private fun draft() = (0 until entries.size()).map(entries::getElementAt)
    private fun launcher(entry: Entry) = goAbsoluteHostPath(entry.home)?.resolve("bin/go${GoHost.current().executableSuffix}")?.toString()
    private fun updateSelectionDraft() = selection.useRegistryDraft(draft().mapNotNull { e -> launcher(e)?.let { it to (e.name + if (e.sdk == null) " (pending Add)" else "") } })
    fun reset() {
        val previous = list.selectedValuesList.map { it.home }.toSet()
        baseline = current(); entries.clear(); baseline.forEach(entries::addElement)
        list.selectedIndices = baseline.indices.filter { baseline[it].home in previous }.toIntArray()
        updateSelectionDraft()
    }
    fun isModified() = draft() != baseline
    private var lastSdkDirectory: com.intellij.openapi.vfs.VirtualFile? = null
    private fun addSdk() {
        val initial = lastSdkDirectory?.takeIf { it.isValid } ?: (list.selectedValue ?: draft().firstOrNull())?.home?.let {
            com.intellij.openapi.vfs.LocalFileSystem.getInstance().findFileByPath(it.replace(java.io.File.separatorChar, '/'))
        }
        val file = FileChooser.chooseFile(FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("Choose Go SDK directory"), project, initial) ?: return
        lastSdkDirectory = file
        val selectedHome = goAbsoluteHostPath(file.path)?.takeIf { file.isInLocalFileSystem } ?: return
        val launcher = selectedHome.resolve("bin/go${GoHost.current().executableSuffix}")
        val existingHomes = draft().mapNotNull { goAbsoluteHostPath(it.home) }
        var candidate: Entry? = null
        var duplicate = false
        val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
            val home = validateGoSdkLauncher(launcher, GoToolchain.parentEnvironment(), checkCanceled = { ProgressManager.checkCanceled(); checkGoProjectToolTrust(project) }).home ?: return@Runnable
            // The chosen directory must actually identify the validated launcher.
            if (!goSameSdkHome(selectedHome, home)) return@Runnable
            duplicate = existingHomes.any { goSameSdkHome(it, home) }
            if (duplicate) return@Runnable
            val version = SdkType.findInstance(GoSdkType::class.java).getVersionString(home.toString())
            candidate = Entry(null, "Go ${version ?: home}", home.toString(), version)
        }, "Validate Go SDK", true, project)
        if (!completed) return
        val entry = candidate ?: run {
            Messages.showErrorDialog(project, if (duplicate) "This SDK is already in the draft" else "Invalid installed Go SDK", "Go SDKs"); return
        }
        entries.addElement(entry)
        list.selectedIndex = entries.size() - 1
        list.ensureIndexIsVisible(list.selectedIndex)
        updateSelectionDraft()
    }
    private fun removed() = baseline.filter { it !in draft() }
    private fun referenced(entry: Entry, draftSelection: String): Boolean = referenceReasons(entry, draftSelection).isNotEmpty()
    private fun referenceReasons(entry: Entry, draftSelection: String): List<String> {
        val sdk = entry.sdk ?: return emptyList()
        val home = goAbsoluteHostPath(entry.home)?.normalize() ?: return listOf("invalid-home")
        val launcher = home.resolve("bin/go${GoHost.current().executableSuffix}")
        val fs = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
        val bound = fs.findFileByNioFile(launcher)
        fun matches(value: String): Boolean = goAbsoluteHostPath(value)?.normalize()?.let { candidate ->
            val file = fs.findFileByNioFile(candidate)
            if (bound != null && file != null) bound == file else candidate == launcher
        } == true
        return buildList {
            if (matches(draftSelection)) add("draft-launcher")
            if (matches(GoSettings.get("go"))) add("application-launcher")
            for (p in ProjectManager.getInstance().openProjects.filterNot { it.isDisposed }) {
                val prefix = if (p === project) "current-project" else "other-project"
                if (ProjectRootManager.getInstance(p).projectSdk == sdk) add("$prefix-sdk")
                if (ModuleManager.getInstance(p).modules.any { ModuleRootManager.getInstance(it).sdk == sdk }) add("$prefix-module-sdk")
                if (matches(GoSettings.localProjectGet(p, "go"))) add("$prefix-launcher")
            }
        }.distinct()
    }
    fun preflight(draftSelection: String) {
        if (!isModified()) return
        if (current() != baseline) throw ConfigurationException("SDK registry changed; reload settings before applying.")
        if (removed().any { referenced(it, draftSelection) }) throw ConfigurationException("A removed Go SDK is referenced by an open project or configured launcher. Switch and apply that selection first.")
        val staged = draft()
        if (staged.any { it.sdk == null }) {
            var valid = false
            val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                val inherited = GoToolchain.parentEnvironment()
                val homes = staged.filter { it.sdk != null }.mapNotNull { goAbsoluteHostPath(it.home) }.toMutableList()
                valid = staged.filter { it.sdk == null }.all { entry ->
                    ProgressManager.checkCanceled()
                    val home = goAbsoluteHostPath(entry.home) ?: return@all false
                    val result = validateGoSdkLauncher(home.resolve("bin/go${GoHost.current().executableSuffix}"), inherited) { ProgressManager.checkCanceled(); checkGoProjectToolTrust(project) }
                    if (result.home == null || !goSameSdkHome(home, result.home) || homes.any { goSameSdkHome(it, home) } ||
                        SdkType.findInstance(GoSdkType::class.java).getVersionString(home.toString()) != entry.version) false
                    else { homes.add(home); true }
                }
            }, "Revalidate Go SDK additions", true, project)
            if (!completed || !valid) throw ConfigurationException("A pending Go SDK is unavailable, invalid or duplicates another registration.")
            if (current() != baseline || draft() != staged) throw ConfigurationException("SDK registry or draft changed; reload settings before applying.")
        }
        if (removed().isNotEmpty() && Messages.showYesNoDialog(project,
                "Remove these Go SDK registrations? Closed projects may still refer to them. No SDK files will be deleted.",
                "Remove Go SDKs", Messages.getQuestionIcon()) != Messages.YES) throw ConfigurationException("SDK removal canceled.")
    }
    /** Prepare detached native SDK instances before modifying any registry/store. */
    fun stage(draftSelection: String): Staged {
        if (!isModified()) return Staged(emptyList(), emptyList(), emptyMap(), GoStagedOwnership<Sdk>()) { true }
        val expected = baseline.toList()
        val removals = removed().map { requireNotNull(it.sdk) }
        val additions = mutableListOf<Sdk>()
        val backups = java.util.IdentityHashMap<Sdk, Sdk>()
        val detached = GoStagedOwnership<Sdk>()
        fun track(sdk: Sdk): Sdk {
            val markDisposed = detached.track(sdk)
            if (sdk is Disposable) Disposer.register(sdk, Disposable { markDisposed() })
            return sdk
        }
        try {
            WriteAction.run<RuntimeException> {
                require(current() == expected && removed().none { referenced(it, draftSelection) })
                for (original in removals) {
                    val copy = original.clone()
                    check(copy !== original)
                    backups[original] = track(copy)
                }
                val reserved = table.allJdks.mapTo(mutableSetOf()) { it.name }
                for (entry in draft().filter { it.sdk == null }) {
                    val name = generateSequence(1) { it + 1 }.map { if (it == 1) entry.name else "${entry.name} ($it)" }.first(reserved::add)
                    val sdk = track(table.createSdk(name, SdkType.findInstance(GoSdkType::class.java)))
                    additions.add(sdk)
                    sdk.sdkModificator.apply { homePath = entry.home; versionString = entry.version; commitChanges() }
                }
            }
        } catch (_: Exception) {
            detached.close(::disposeDetached)
            throw ConfigurationException("Cannot stage Go SDK registrations. No registry changes were requested.")
        }
        return Staged(additions, removals, backups, detached) {
            current() == expected && removed().none { referenced(it, draftSelection) } && additions.none { table.findJdk(it.name) != null }
        }
    }
    private fun disposeDetached(sdk: Sdk) {
        if (sdk !is Disposable) return
        try {
            Disposer.dispose(sdk)
        } catch (e: Exception) {
            Logger.getInstance("openide.go.sdk").warn("Detached SDK cleanup failed (${e.javaClass.simpleName})")
        }
    }
    internal inner class Staged(private val additions: List<Sdk>, private val removals: List<Sdk>,
                                private val backups: Map<Sdk, Sdk>, private val detached: GoStagedOwnership<Sdk>,
                                private val unchanged: () -> Boolean) {
        private val attemptedAdds = mutableListOf<Sdk>()
        private val attemptedRemovals = mutableListOf<Sdk>()
        private fun publish(sdk: Sdk) {
            val name = sdk.name
            detached.submit(sdk, { contains(sdk) || table.findJdk(name) != null }) { table.addJdk(sdk) }
        }
        private fun contains(sdk: Sdk) = table.allJdks.any { it === sdk }
        private fun registration(sdk: Sdk): String = when {
            contains(sdk) -> "registered"
            table.findJdk(sdk.name) != null -> "other registration"
            else -> "absent"
        }
        fun observation(): String = (additions.mapIndexed { i, sdk -> "add #${i + 1}=${registration(sdk)}" } +
            removals.mapIndexed { i, sdk -> "remove #${i + 1}=${if (contains(backups.getValue(sdk))) "restored from staged copy" else registration(sdk)}" }).joinToString(", ").ifEmpty { "no SDK delta" }
        fun restore() {
            WriteAction.run<RuntimeException> {
                attemptedAdds.asReversed().forEach { if (contains(it)) runCatching { table.removeJdk(it) } }
                attemptedRemovals.forEach { if (!contains(it) && table.findJdk(it.name) == null) {
                    val backup = backups.getValue(it)
                    runCatching { publish(backup) }
                } }
            }
        }
        fun dispose() = detached.close(::disposeDetached)
        fun commit() {
            try {
                WriteAction.run<RuntimeException> {
                    require(unchanged()) { "SDK registry changed" }
                    additions.forEach { attemptedAdds.add(it); publish(it) }
                    removals.forEach { attemptedRemovals.add(it); table.removeJdk(it) }
                }
            } catch (_: Exception) {
                runCatching { restore() }
                throw ConfigurationException("Go SDK registry update failed. Observed delta: ${observation()}. Reload actual values.")
            }
        }
    }
}
