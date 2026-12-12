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
internal class GoEnvironmentEditor(private val accepts: (String) -> Boolean) : JPanel(BorderLayout()) {
    private var values: Map<String, String?> = emptyMap()
    private val summary = JBTextField().apply { isEditable = false }
    init {
        add(summary, BorderLayout.CENTER)
        add(JButton("Edit…").apply { addActionListener { edit() } }, BorderLayout.EAST)
        updateSummary()
    }
    private fun updateSummary() {
        // Text changes also notify the platform SettingsEditor watcher. Do not expose values.
        summary.text = "${values.count { it.value != null }} set, ${values.count { it.value == null }} unset; other variables inherit"
    }
    fun reset(env: Map<String, String?>) { values = env.filterKeys(accepts).toMap(); updateSummary() }
    fun editing() = false
    fun read(): Map<String, String?> = goEnvironmentEdits(values.mapNotNull { (k, v) -> v?.let { k to it } }.toMap(),
        values.filterValues { it == null }.keys, GoHost.current(), accepts)
    private fun edit() {
        val native = com.intellij.execution.configuration.EnvironmentVariablesComponent()
        native.setEnvs(values.mapNotNull { (k, v) -> v?.let { k to it } }.toMap())
        native.setPassParentEnvs(true)
        val rows = DefaultTableModel(arrayOf("Unset variable"), 0)
        values.filterValues { it == null }.keys.forEach { rows.addRow(arrayOf(it)) }
        val table = JBTable(rows)
        val form = GoForm().apply {
            field("Set variables", native, "Use the native environment editor; empty is a value. Keep parent environment enabled.")
            field("Unset variables", JPanel(BorderLayout()).apply {
                add(JBScrollPane(table).apply { preferredSize = com.intellij.util.ui.JBUI.size(440, 100) }, BorderLayout.CENTER)
                add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                    add(JButton("+").apply { addActionListener { rows.addRow(arrayOf("")) } })
                    add(JButton("−").apply { addActionListener {
                        table.cellEditor?.cancelCellEditing()
                        table.selectedRows.sortedDescending().forEach { rows.removeRow(table.convertRowIndexToModel(it)) }
                    } })
                }, BorderLayout.SOUTH)
            }, "These names are removed from the inherited environment. All other names inherit.")
        }
        val dialog = object : com.intellij.openapi.ui.DialogWrapper(this@GoEnvironmentEditor, true) {
            private var next: Map<String, String?>? = null
            init { title = "Environment Overrides"; init() }
            override fun createCenterPanel(): JComponent = form
            override fun doOKAction() {
                try {
                    require(native.envFilePaths.isEmpty()) { "Environment files are not part of this configuration; enter explicit local overrides." }
                    require(native.isPassParentEnvs) { "Keep parent environment enabled; use Unset for individual variables." }
                    require(!table.isEditing || table.cellEditor.stopCellEditing()) { "Finish editing the unset name" }
                    next = goEnvironmentEdits(native.envs, (0 until rows.rowCount).map { rows.getValueAt(it, 0).toString() }, GoHost.current(), accepts)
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

/** One variable owner. An empty value is not inheritance. Suggested values are
 * editable, so new Go targets/experiments need no plugin whitelist. */
internal class GoTypedEnvironmentField(private val key: String, suggestions: List<String> = emptyList()) : JPanel(BorderLayout(6, 0)) {
    private var originalKey = key
    private val mode = JComboBox(arrayOf("Inherit", "Value", "Unset"))
    private val value = JComboBox(suggestions.toTypedArray()).apply { isEditable = true }
    init {
        add(mode, BorderLayout.WEST); add(value, BorderLayout.CENTER)
        mode.addActionListener { value.isEnabled = mode.selectedIndex == 1 }
        value.isEnabled = false
    }
    fun reset(env: Map<String, String?>) {
        val entry = env.entries.firstOrNull { GoHost.current().key(it.key) == key }
        originalKey = entry?.key ?: key
        mode.selectedIndex = if (entry == null) 0 else if (entry.value == null) 2 else 1
        value.selectedItem = entry?.value.orEmpty()
        value.isEnabled = mode.selectedIndex == 1
    }
    fun read(): Map<String, String?> = when (mode.selectedIndex) {
        0 -> emptyMap()
        2 -> mapOf(originalKey to null)
        else -> mapOf(originalKey to value.editor.item?.toString().orEmpty())
    }
}

/** Same launcher selection in wizard and project structure. Detection only updates the draft.
 * The native registry is read-only here; registration requires explicit Create or SDKs Add/Apply. */
internal class GoSdkSelection(private val project: Project?) : JPanel(BorderLayout()) {
    private val selectionField = JBTextField(36).apply { emptyText.text = "Inherit application default" }
    private val status = JBLabel(" ")
    var selection: String
        get() = selectionField.text
        set(value) { selectionField.text = value; status.text = " " }
    init {
        add(selectionField, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
            add(JButton("+").apply { addActionListener {
                val folder = com.intellij.openapi.fileChooser.FileChooser.chooseFile(
                    com.intellij.openapi.fileChooser.FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("Choose Go SDK directory"), project, null)
                folder?.takeIf { it.isInLocalFileSystem }?.let { goAbsoluteHostPath(it.path) }
                    ?.resolve("bin/go${GoHost.current().executableSuffix}")?.let { selection = it.toString() }
            } })
            add(JButton("Registered…").apply { addActionListener {
                val sdks = ProjectJdkTable.getInstance().allJdks.filter { it.sdkType is GoSdkType && it.homePath != null }
                choose(sdks.mapNotNull { sdk -> goAbsoluteHostPath(sdk.homePath)?.resolve("bin/go${GoHost.current().executableSuffix}")?.toString() })
            } })
            add(JButton("Detect…").apply { addActionListener { detect() } })
            add(JButton("Inherit").apply { addActionListener { selection = "" } })
        }, BorderLayout.SOUTH)
        add(status, BorderLayout.NORTH)
    }
    private fun choose(paths: List<String>) {
        if (paths.isEmpty()) { status.text = "No installed Go SDK candidates"; return }
        val selected = JOptionPane.showInputDialog(this, "Choose an installed Go launcher", "Go SDK",
            JOptionPane.PLAIN_MESSAGE, null, paths.toTypedArray(), paths.first()) as? String ?: return
        selection = selected
    }
    private fun detect() {
        var paths = emptyList<String>()
        val completed = com.intellij.openapi.progress.ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
            paths = goSdkLaunchers(GoToolchain.parentEnvironment()).filter {
                com.intellij.openapi.progress.ProgressManager.checkCanceled()
                validateGoSdkLauncher(it, GoToolchain.parentEnvironment(), checkCanceled = { com.intellij.openapi.progress.ProgressManager.checkCanceled() }).home != null
            }.map(Path::toString)
        }, "Detect installed Go SDKs", true, project)
        if (completed) choose(paths) else status.text = "Detection canceled"
    }

    fun dispose() = Unit
}

/** Shared project draft controls. They never start resolution or save on editing. */
internal class GoProjectDraftFields(project: Project?) {
    val sdk = GoSdkSelection(project)
    val delve = GoDelveEditor(project) { ProbeSettings.delveSelection() }
    val toolchain = JBTextField(32).apply { emptyText.text = "Inherit lower layer; use inherit to reset to Go default" }
    val autoSync = JBCheckBox("Automatically refresh Go dependencies")
    val dependencyMode = JComboBox(arrayOf("Inherit", "Auto", "Vendor", "Readonly", "Mod"))
    val sharedDependencyMode = JComboBox(arrayOf("Inherit", "Auto", "Vendor", "Readonly", "Mod"))
    val resolutionFlags = JBTextArea(4, 36)
    val buildFlags = JBTextArea(4, 36)
    val overrideResolutionFlags = JBCheckBox("Override resolution flags (one argument per line)")
    val overrideBuildFlags = JBCheckBox("Override build-only flags (one argument per line)")
    private val typedBuild = linkedMapOf(
        "GOOS" to GoTypedEnvironmentField("GOOS"), "GOARCH" to GoTypedEnvironmentField("GOARCH"),
        "CGO_ENABLED" to GoTypedEnvironmentField("CGO_ENABLED", listOf("1", "0")),
        "CC" to GoTypedEnvironmentField("CC"), "CXX" to GoTypedEnvironmentField("CXX"),
        "GOEXPERIMENT" to GoTypedEnvironmentField("GOEXPERIMENT"))
    private val tags = JBTextField(32)
    private val overrideTags = JBCheckBox("Set -tags explicitly in the resolution override")
    val buildEnv = GoEnvironmentEditor { GoHost.current().key(it) in GO_BUILD_ENV && GoHost.current().key(it) !in typedBuild }
    val workEnv = GoTypedEnvironmentField("GOWORK", listOf("auto", "off"))
    val environment = GoEnvironmentEditor { GoHost.current().key(it) !in GO_BUILD_ENV + setOf("GOWORK", "GOTOOLCHAIN") }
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
    private fun readFlags(text: String, previous: List<String>?): List<String> =
        if (previous != null && text == previous.joinToString("\n")) previous
        else if (text.isEmpty()) emptyList() else text.split('\n')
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
    fun readLocal(): GoConfigurationLayer = baseline.local.copy(environment = environment.read() + buildEnv.read() + workEnv.read() + typedBuild.values.flatMap { it.read().entries }.associate { it.key to it.value },
            toolchain = toolchain.text.trim().ifBlank { null },
            dependencyMode = GoDependencyMode.entries.getOrNull(dependencyMode.selectedIndex - 1),
            resolutionFlags = readResolution(),
            buildFlags = if (overrideBuildFlags.isSelected) readFlags(buildFlags.text, baseline.local.buildFlags) else null)
    fun read(): GoProjectCoreDraft {
        val local = readLocal()
        val draft = baseline.copy(selection = sdk.selection, delveSelection = delve.selection, local = local, autoSync = autoSync.isSelected, advanced = advanced.text.trim(),
            shared = baseline.shared.copy(dependencyMode = GoDependencyMode.entries.getOrNull(sharedDependencyMode.selectedIndex - 1)))
        resolveGoConfiguration(draft.selection.ifBlank { ProbeSettings.get("go") }, ProbeSettings.applicationCoreLayer(), draft.shared, draft.local)
        require(draft.delveSelection.isBlank() || validLocalToolPath(draft.delveSelection)) { "Invalid local Delve path" }
        ProbeSettings.semanticObject(draft.advanced)
        return draft
    }
    fun projectPage() = GoForm().apply { field("Go SDK / launcher", sdk); field("Toolchain policy", toolchain); field("Delve executable (optional)", delve, "Empty inherits application settings. Missing Delve does not prevent Run."); finish() }
    fun workspacePage() = GoForm().apply { field("GOWORK", workEnv, "Inherit, unset, auto/off, or explicit local workspace path."); finish() }
    fun dependenciesPage() = GoForm().apply {
        field("Local dependency mode", dependencyMode)
        field("Shared dependency mode", sharedDependencyMode, "Explicit project-file setting. Local overrides take precedence.")
        full(autoSync); finish()
    }
    fun buildPage() = GoForm().apply {
        typedBuild.forEach { (key, control) -> field(key, control) }
        full(JBLabel("Additional target tuning and CGO flags")); full(buildEnv)
        full(overrideResolutionFlags); full(overrideTags); field("Build tags", tags, "Applied only when overriding resolution flags.")
        full(JBScrollPane(resolutionFlags)); full(overrideBuildFlags); full(JBScrollPane(buildFlags))
        full(JBLabel("Go applies GOFLAGS first; explicit command flags take precedence. Target values are not host restrictions.")); finish()
    }
    fun environmentPage() = GoForm().apply {
        full(JBLabel("Local overrides only. No row = inherit; Unset removes the key; empty Value is explicit.")); full(environment)
        full(JBLabel("Values may contain secrets. Machine-local storage is not an encrypted vault.")); finish()
    }
    fun applicationPage() = GoForm().apply {
        field("Default toolchain policy", toolchain)
        field("Default dependency mode", dependencyMode)
        full(JLabel("Default GOWORK override")); full(workEnv)
        full(JLabel("Default build environment and flags")); full(buildPage())
        full(environmentPage()); finish()
    }
    fun dispose() = sdk.dispose()
}
