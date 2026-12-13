package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.nio.file.Path
import javax.swing.*
import javax.swing.table.DefaultTableModel

internal val GO_BUILD_ENV = setOf("GOOS", "GOARCH", "GOAMD64", "GOARM", "GOARM64", "GO386", "GOMIPS", "GOMIPS64",
    "GOPPC64", "GORISCV64", "GOWASM", "GOEXPERIMENT", "CGO_ENABLED", "CC", "CXX", "CGO_CFLAGS", "CGO_CPPFLAGS", "CGO_CXXFLAGS", "CGO_LDFLAGS")

/** Native editor for Set values, explicit Unset list, absence = inherit.
 * Values remain masked outside the explicitly opened native editor. */
internal class GoEnvironmentEditor(private val project: Project?, private val accepts: (String) -> Boolean) : JPanel(BorderLayout()) {
    private var values: Map<String, String?> = emptyMap()
    private val summary = JBTextField().apply { isEditable = false }
    init {
        add(GoAdaptivePair(JButton("Edit…").apply { addActionListener { edit() } }, summary, alwaysStack = { true }), BorderLayout.CENTER)
        updateSummary()
    }
    private fun updateSummary() {
        // Text changes also notify the platform SettingsEditor watcher. Do not expose values.
        summary.text = "${values.count { it.value != null }} set, ${values.count { it.value == null }} unset; other variables inherit"
    }
    fun reset(env: Map<String, String?>) { values = env.filterKeys(accepts).toMap(); updateSummary() }
    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        fun update(component: java.awt.Component) { component.isEnabled = enabled; if (component is java.awt.Container) component.components.forEach(::update) }
        components.forEach(::update)
    }
    fun savedDraft(): Map<String, String?> = values.toMap()
    fun editing() = false
    fun read(): Map<String, String?> = goEnvironmentEdits(values.mapNotNull { (k, v) -> v?.let { k to it } }.toMap(),
        values.filterValues { it == null }.keys, GoHost.current(), accepts)
    private fun edit() {
        val rows = object : DefaultTableModel(arrayOf("Variable", "Operation", "Value"), 0) {
            override fun isCellEditable(row: Int, column: Int) = column != 2 || getValueAt(row, 1) == "Set"
            override fun setValueAt(value: Any?, row: Int, column: Int) {
                super.setValueAt(value, row, column)
                if (column == 1 && value == "Unset") super.setValueAt("", row, 2)
            }
        }
        values.forEach { (name, value) -> rows.addRow(arrayOf(name, if (value == null) "Unset" else "Set", value.orEmpty())) }
        val table = JBTable(rows).apply {
            putClientProperty("terminateEditOnFocusLost", true)
            setDefaultRenderer(Any::class.java, object : javax.swing.table.DefaultTableCellRenderer() {
                override fun getTableCellRendererComponent(table: JTable, value: Any?, selected: Boolean, focus: Boolean, row: Int, column: Int): java.awt.Component {
                    putClientProperty("html.disable", true)
                    return super.getTableCellRendererComponent(table, value, selected, focus, row, column)
                }
            })
            columnModel.getColumn(1).cellEditor = DefaultCellEditor(JComboBox(arrayOf("Set", "Unset")))
        }
        val form = GoForm().apply {
            full(GoComment("Set supplies an explicit value (including empty); Unset removes a variable. Other variables inherit from the preceding configuration layer (or host when no override exists). Runtime overrides inherit the effective compile environment."))
            full(JBScrollPane(table).apply { preferredSize = com.intellij.util.ui.JBUI.size(440, 200); minimumSize = java.awt.Dimension(com.intellij.util.ui.JBUI.scale(160), table.rowHeight * 3 + table.tableHeader.preferredSize.height + com.intellij.util.ui.JBUI.scale(8)) })
            full(GoActionPanel().apply {
                add(JButton("+").apply { accessibleContext.accessibleName = "Add environment variable"; addActionListener {
                    if (table.isEditing && !table.cellEditor.stopCellEditing()) return@addActionListener
                    rows.addRow(arrayOf("", "Set", ""))
                    val row = table.convertRowIndexToView(rows.rowCount - 1)
                    table.setRowSelectionInterval(row, row); table.editCellAt(row, 0); table.editorComponent?.requestFocusInWindow()
                } })
                add(JButton("−").apply { accessibleContext.accessibleName = "Remove selected environment variables"; addActionListener {
                    table.cellEditor?.cancelCellEditing()
                    table.selectedRows.map(table::convertRowIndexToModel).sortedDescending().forEach(rows::removeRow)
                } })
            })
            finish()
        }
        val dialog = object : com.intellij.openapi.ui.DialogWrapper(this@GoEnvironmentEditor, true) {
            private var next: Map<String, String?>? = null
            init { title = "Environment Overrides"; init() }
            override fun createCenterPanel(): JComponent = goFormScroll(form)
            override fun doOKAction() {
                try {
                    require(!table.isEditing || table.cellEditor.stopCellEditing()) { "Finish editing the environment variable" }
                    val entries = (0 until rows.rowCount).map { row ->
                        rows.getValueAt(row, 0).toString() to if (rows.getValueAt(row, 1) == "Set") rows.getValueAt(row, 2).toString() else null
                    }
                    next = goEnvironmentRows(entries, GoHost.current(), accepts)
                } catch (e: IllegalArgumentException) {
                    setErrorText(e.message ?: "Invalid environment overrides")
                    return
                }
                super.doOKAction()
            }
            fun result() = next
        }
        if (dialog.showAndGet()) {
            val next = requireNotNull(dialog.result())
            if (next != values) {
                values = next
                // Even a same-size value change must signal a native editor change.
                summary.text = ""
                updateSummary()
            }
        }
    }
}

/** Same launcher selection in wizard and project structure. Detection only updates the draft.
 * The native registry is read-only here; registration requires explicit Create or SDKs Add/Apply. */
internal class GoSdkSelection(private val project: Project?, private val inheritLabel: String = "Inherit application default") : JPanel(BorderLayout()) {
    private data class Choice(val launcher: String, val label: String) { override fun toString() = label }
    private val selector = JComboBox<Choice>().apply {
        maximumRowCount = 12
        prototypeDisplayValue = Choice("", "Go SDK 1.27.5 (configured)")
        renderer = object : com.intellij.ui.ColoredListCellRenderer<Choice>() {
            override fun customizeCellRenderer(list: JList<out Choice>, value: Choice?, index: Int, selected: Boolean, hasFocus: Boolean) {
                if (value == null) return
                if (value.launcher.isNotEmpty()) icon = GoIcons.SDK
                append(value.label, com.intellij.ui.SimpleTextAttributes.REGULAR_ATTRIBUTES)
                if (value.launcher.isNotEmpty()) append("  ${goDisplayText(value.launcher, escapeBackslash = false)}", com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
    }
    private var discovered = emptyList<String>()
    private var registryDraft: List<Pair<String, String>>? = null
    fun useRegistryDraft(entries: List<Pair<String, String>>) { registryDraft = entries; reload(selection) }
    private var lastSdkDirectory: com.intellij.openapi.vfs.VirtualFile? = null
    var selection: String
        get() = (selector.selectedItem as? Choice)?.launcher.orEmpty()
        set(value) { reload(value) }
    private fun reload(value: String) {
        val choices = linkedMapOf("" to Choice("", inheritLabel))
        val registrations = registryDraft ?: ProjectJdkTable.getInstance().allJdks.filter { it.sdkType is GoSdkType }.mapNotNull { sdk ->
            goAbsoluteHostPath(sdk.homePath)?.resolve("bin/go${GoHost.current().executableSuffix}")?.toString()?.let { it to sdk.name }
        }
        registrations.forEach { (launcher, label) -> choices[launcher] = Choice(launcher, label) }
        for (launcher in discovered) choices.putIfAbsent(launcher, Choice(launcher, "Detected SDK"))
        if (value.isNotEmpty()) choices.putIfAbsent(value, Choice(value, "Local SDK"))
        val repeated = choices.values.filter { it.launcher.isNotEmpty() }.groupBy { it.label }
        for (group in repeated.values.filter { it.size > 1 }) {
            for ((index, choice) in group.sortedBy { it.launcher }.withIndex()) {
                val home = goAbsoluteHostPath(choice.launcher)?.parent?.parent
                val label = home?.fileName?.toString()?.let { goDisplayText(it) } ?: choice.label
                choices[choice.launcher] = choice.copy(label = "[${index + 1}] $label — ${choice.label}")
            }
        }
        selector.model = DefaultComboBoxModel(choices.values.toTypedArray())
        selector.selectedItem = choices.getValue(value)
        selector.toolTipText = value.ifEmpty { inheritLabel }
    }
    init {
        selector.addActionListener { selector.toolTipText = selection.ifEmpty { inheritLabel } }
        add(selector, BorderLayout.NORTH)
        add(GoActionPanel().apply {
            add(JButton("+").apply {
                toolTipText = "Select installed Go SDK directory"
                addActionListener {
                    val initial = lastSdkDirectory?.takeIf { it.isValid } ?: goAbsoluteHostPath(selection)?.parent?.parent?.let {
                        com.intellij.openapi.vfs.LocalFileSystem.getInstance().findFileByNioFile(it)
                    }
                    val folder = com.intellij.openapi.fileChooser.FileChooser.chooseFile(
                        com.intellij.openapi.fileChooser.FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("Choose Go SDK directory"), project, initial)
                    if (folder != null) lastSdkDirectory = folder
                    folder?.takeIf { it.isInLocalFileSystem }?.let { goAbsoluteHostPath(it.path) }
                        ?.resolve("bin/go${GoHost.current().executableSuffix}")?.let { selection = it.toString() }
                }
            })
            add(JButton("Detect…").apply { addActionListener { detect() } })
        }, BorderLayout.CENTER)
        reload("")
    }
    private fun detect() {
        var paths = emptyList<String>()
        val initial = selection
        val completed = com.intellij.openapi.progress.ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
            val env = GoToolchain.parentEnvironment()
            paths = goSdkLaunchers(env).filter {
                com.intellij.openapi.progress.ProgressManager.checkCanceled()
                validateGoSdkLauncher(it, env, checkCanceled = { com.intellij.openapi.progress.ProgressManager.checkCanceled(); checkGoProjectToolTrust(project) }).home != null
            }.map(Path::toString)
        }, "Detect installed Go SDKs", true, project)
        if (!completed) return
        if (paths.isEmpty()) { com.intellij.openapi.ui.Messages.showInfoMessage(project, "No valid Go SDK found through PATH or GOROOT.", "Go SDKs"); return }
        discovered = paths
        reload(initial)
        selector.showPopup()
    }
    fun onChanged(callback: () -> Unit) { selector.addActionListener { callback() } }
    fun dispose() = Unit
}

internal class GoDraftValidation(val page: String, val field: JComponent, cause: IllegalArgumentException) :
    IllegalArgumentException(cause.message ?: "Invalid Go settings", cause)

/** Navigate after the owning dialog has selected the page. Never focus a hidden child. */
internal fun goFocusDraftField(error: GoDraftValidation) {
    javax.swing.SwingUtilities.invokeLater {
        fun descendants(component: java.awt.Component): Sequence<java.awt.Component> = sequence {
            if (!component.isShowing || !component.isEnabled) return@sequence
            yield(component)
            if (component is java.awt.Container) for (child in component.components) yieldAll(descendants(child))
        }
        val field = error.field
        if (field.isShowing) {
            field.scrollRectToVisible(java.awt.Rectangle(0, 0, field.width, field.height))
            val candidates = descendants(field).filter { it.isFocusable }.toList()
            val target = candidates.firstOrNull { it is javax.swing.text.JTextComponent && it.isEditable }
                ?: candidates.firstOrNull { it is JComboBox<*> || it is JTable || it is JList<*> || it is AbstractButton }
                ?: candidates.firstOrNull { it is javax.swing.text.JTextComponent } ?: field
            if (target is JComponent) target.scrollRectToVisible(java.awt.Rectangle(0, 0, target.width, target.height))
            target.requestFocusInWindow()
        }
    }
}

/** Shared project draft controls. They never start resolution or save on editing. */
internal class GoProjectDraftFields(project: Project?) {
    val sdk = GoSdkSelection(project)
    val delve = GoDelveEditor(project) { ProbeSettings.delveSelection() }
    val toolchain = GoToolchainField()
    val autoSync = JBCheckBox("Automatic dependency refresh")
    val dependencyMode = JComboBox(arrayOf("Inherit", "Auto", "Vendor", "Readonly", "Mod"))
    val sharedDependencyMode = JComboBox(arrayOf("Inherit", "Auto", "Vendor", "Readonly", "Mod"))
    val resolutionFlags = JBTextArea(4, 36)
    val buildFlags = JBTextArea(4, 36)
    val overrideResolutionFlags = JBCheckBox("Override resolution flags")
    val overrideBuildFlags = JBCheckBox("Override build-only flags")
    private val typedBuild = linkedMapOf(
        "GOOS" to GoTypedEnvironmentField("GOOS", listOf("linux", "windows", "darwin", "freebsd", "android", "ios", "js", "wasip1"), true),
        "GOARCH" to GoTypedEnvironmentField("GOARCH", listOf("amd64", "arm64", "386", "arm", "riscv64", "ppc64le", "s390x", "wasm"), true),
        "CGO_ENABLED" to GoTypedEnvironmentField("CGO_ENABLED", listOf("1", "0"), true),
        "CC" to GoTypedEnvironmentField("CC"), "CXX" to GoTypedEnvironmentField("CXX"),
        "GOEXPERIMENT" to GoTypedEnvironmentField("GOEXPERIMENT"))
    private val tags = JBTextField(32)
    private val overrideTags = JBCheckBox("Override build tags")
    val buildEnv = GoEnvironmentEditor(project) { GoHost.current().key(it) in GO_BUILD_ENV && GoHost.current().key(it) !in typedBuild }
    val workEnv = GoTypedEnvironmentField("GOWORK", listOf("auto", "off"))
    val environment = GoEnvironmentEditor(project) { GoHost.current().key(it) !in GO_BUILD_ENV + setOf("GOWORK", "GOTOOLCHAIN") }
    val advanced = JBTextArea(5, 36)
    private var baseline = GoProjectCoreDraft("", true, GoConfigurationLayer(), GoConfigurationLayer(), "")
    init {
        overrideResolutionFlags.addActionListener { updateFlagControls() }
        overrideTags.addActionListener { updateFlagControls() }
        overrideBuildFlags.addActionListener { updateFlagControls() }
        updateFlagControls()
    }
    private fun updateFlagControls() {
        overrideTags.isEnabled = overrideResolutionFlags.isSelected
        tags.isEnabled = overrideResolutionFlags.isSelected && overrideTags.isSelected
        resolutionFlags.isEnabled = overrideResolutionFlags.isSelected
        buildFlags.isEnabled = overrideBuildFlags.isSelected
    }
    fun reset(draft: GoProjectCoreDraft) {
        baseline = draft
        delve.selection = draft.delveSelection
        sdk.selection = draft.selection; toolchain.text = draft.local.toolchain.orEmpty(); autoSync.isSelected = draft.autoSync
        dependencyMode.selectedIndex = draft.local.dependencyMode?.let { it.ordinal + 1 } ?: 0
        sharedDependencyMode.selectedIndex = draft.shared.dependencyMode?.let { it.ordinal + 1 } ?: 0
        val rawResolution = draft.local.resolutionFlags.orEmpty()
        val tagFlag = rawResolution.singleOrNull { it.startsWith("-tags=") }
        overrideTags.isSelected = tagFlag != null; tags.text = tagFlag?.substringAfter('=').orEmpty()
        resolutionFlags.text = rawResolution.filterNot { it == tagFlag }.joinToString("\n")
        buildFlags.text = draft.local.buildFlags.orEmpty().joinToString("\n")
        overrideResolutionFlags.isSelected = draft.local.resolutionFlags != null
        overrideBuildFlags.isSelected = draft.local.buildFlags != null
        buildEnv.reset(draft.local.environment); workEnv.reset(draft.local.environment); environment.reset(draft.local.environment)
        typedBuild.values.forEach { it.reset(draft.local.environment) }
        advanced.text = draft.advanced
        updateFlagControls()
    }
    private fun readFlags(text: String, previous: List<String>?): List<String> {
        val rows = if (previous != null && text == previous.joinToString("\n")) previous else text.lines()
        rows.forEachIndexed { index, flag ->
            if (flag.isNotBlank()) try { validateGoCompileFlags(GoExecutionKind.BUILD, listOf(flag)) }
            catch (e: IllegalArgumentException) { throw IllegalArgumentException("Go flags, line ${index + 1}: ${e.message}", e) }
        }
        return rows.filterNot(String::isBlank)
    }
    fun editing() = environment.editing() || buildEnv.editing()
    private fun readResolution(): List<String>? {
        if (!overrideResolutionFlags.isSelected) return null
        val old = baseline.local.resolutionFlags
        val raw = readFlags(resolutionFlags.text, old?.filterNot { it.startsWith("-tags=") })
        require(raw.none { goFlagName(it) == "tags" }) { "Use the dedicated tags field" }
        val tag = if (overrideTags.isSelected) "-tags=${tags.text}" else null
        // Preserve the original ordering when nothing changed.
        if (old != null && old.filterNot { it.startsWith("-tags=") } == raw && old.singleOrNull { it.startsWith("-tags=") } == tag) return old
        return listOfNotNull(tag) + raw
    }
    private fun <T> checked(page: String, field: JComponent, read: () -> T): T = try { read() }
        catch (e: GoDraftValidation) { throw e }
        catch (e: IllegalArgumentException) { throw GoDraftValidation(page, field, e) }
    fun readLocal(): GoConfigurationLayer = baseline.local.copy(
        environment = checked("Environment", environment) { environment.read() } +
            checked("Build", buildEnv) { buildEnv.read() + typedBuild.values.flatMap { it.read().entries }.associate { it.key to it.value } } +
            checked("Workspace", workEnv) { workEnv.read() },
        toolchain = checked("Project", toolchain) { toolchain.text.trim().ifBlank { null } },
        dependencyMode = GoDependencyMode.entries.getOrNull(dependencyMode.selectedIndex - 1),
        resolutionFlags = checked("Build", resolutionFlags) { readResolution() },
        buildFlags = checked("Build", buildFlags) { if (overrideBuildFlags.isSelected) readFlags(buildFlags.text, baseline.local.buildFlags) else null })
    fun validation(e: GoConfigurationValidation): GoDraftValidation {
        val (page, field) = when (e.field) {
            GoConfigurationField.TOOLCHAIN -> "Project" to toolchain
            GoConfigurationField.RESOLUTION_FLAGS -> "Build" to if (overrideResolutionFlags.isSelected) resolutionFlags else overrideResolutionFlags
            GoConfigurationField.BUILD_FLAGS, GoConfigurationField.FLAG_CONFLICT -> "Build" to if (overrideBuildFlags.isSelected) buildFlags else overrideBuildFlags
            GoConfigurationField.ENVIRONMENT -> when (e.key) {
                "GOWORK" -> "Workspace" to workEnv
                in GO_BUILD_ENV -> "Build" to (typedBuild[e.key] ?: buildEnv)
                else -> "Environment" to environment
            }
        }
        val origin = e.origin?.let { " (${it.label})" }.orEmpty()
        return GoDraftValidation(page, field, IllegalArgumentException((e.message ?: "Invalid Go configuration") + origin, e))
    }
    fun read(validateEffective: Boolean = true): GoProjectCoreDraft {
        val local = readLocal()
        val draft = baseline.copy(selection = sdk.selection, delveSelection = delve.selection, local = local, autoSync = autoSync.isSelected, advanced = advanced.text.trim(),
            shared = baseline.shared.copy(dependencyMode = GoDependencyMode.entries.getOrNull(sharedDependencyMode.selectedIndex - 1)))
        if (!validateEffective) return draft
        try { resolveGoConfiguration(draft.selection.ifBlank { ProbeSettings.get("go") }, ProbeSettings.applicationCoreLayer(), draft.shared, draft.local) }
        catch (e: GoConfigurationValidation) { throw validation(e) }
        checked("Project", sdk) { require(draft.selection.isBlank() || validLocalToolPath(draft.selection)) { "Invalid local Go executable" } }
        checked("SDKs", delve) { require(draft.delveSelection.isBlank() || validLocalToolPath(draft.delveSelection)) { "Invalid local Delve path" } }
        checked("Environment", advanced) { ProbeSettings.semanticObject(draft.advanced) }
        return draft
    }
    fun projectPage() = GoForm().apply { field("Go SDK:", sdk); field("Toolchain policy:", toolchain); full(GoComment("Delve (optional). Empty inherits application settings. Missing Delve does not prevent Run.")); full(delve); finish() }
    fun workspacePage() = GoForm().apply { field("GOWORK", workEnv, "Inherit, unset, auto/off, or explicit local workspace path."); finish() }
    fun dependenciesPage() = GoForm().apply {
        field("Local dependency mode", dependencyMode)
        field("Shared dependency mode", sharedDependencyMode, "Explicit project-file setting. Local overrides take precedence.")
        full(autoSync); finish()
    }
    fun buildPage() = GoForm().apply {
        typedBuild.forEach { (key, control) -> field(key, control) }
        heading("Additional target tuning and CGO flags"); full(buildEnv)
        full(GoComment("Enter one argument per line in each flags editor."))
        full(overrideResolutionFlags); full(overrideTags); field("Build tags", tags, "Applied only when overriding resolution flags.")
        full(goRowsScroll(resolutionFlags)); full(overrideBuildFlags); full(goRowsScroll(buildFlags))
        full(GoComment("Go applies GOFLAGS first; explicit command flags take precedence. Target values are not host restrictions.")); finish()
    }
    fun environmentPage() = GoForm().apply {
        full(GoComment("Local overrides only. No row = inherit; Unset removes the key; empty Value is explicit.")); full(environment)
        full(GoComment("Values may contain secrets. Machine-local storage is not an encrypted vault.")); finish()
    }
    fun applicationPage() = GoForm().apply {
        field("Default toolchain policy", toolchain)
        field("Default dependency mode", dependencyMode)
        field("GOWORK", workEnv)
        heading("Build defaults"); full(buildPage())
        full(environmentPage()); finish()
    }
    fun dispose() = sdk.dispose()
}
