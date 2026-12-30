package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.*
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.nio.file.Path
import java.util.concurrent.CancellationException
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.AbstractTableModel

@Service
@State(name = "GoToolsLint", storages = [Storage("goToolsLint.xml", roamingType = RoamingType.DISABLED)])
internal class GoLintSettings : PersistentStateComponent<GoLintOptions> {
    @Volatile private var options = GoLintOptions()
    @Volatile var reason = ""
        private set
    override fun getState() = options
    override fun loadState(state: GoLintOptions) { options = state }
    fun publish(next: GoLintOptions, problem: String = "") {
        reason = problem
        options = next
        ProjectManager.getInstance().openProjects.forEach { it.getServiceIfCreated(GoLintSession::class.java)?.clear() }
    }
    companion object {
        fun get() = ApplicationManager.getApplication().getService(GoLintSettings::class.java)
    }
}

internal fun resolveGoLint(path: String, expected: String?, check: () -> Unit): GoLintTool {
    val parent = GoToolchain.parentEnvironment()
    val executable = GoToolchain.resolve("golangci-lint", path, parent)?.let(Path::of)
        ?: throw GoLintFailure("golangci-lint not found. Choose an executable or check your Go tools path.", true)
    if (expected != null && expected != lintIdentity(executable))
        throw GoLintFailure("The executable changed. Check it again in Settings → Go → golangci-lint.", true)
    return try {
        probeGoLint(executable, parent, check)
    } catch (e: GoLintFailure) {
        throw GoLintFailure(e.message ?: "Cannot verify golangci-lint.", true)
    }
}

internal fun JBTextField.onLintEdit(edit: () -> Unit) {
    document.addDocumentListener(object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent) = edit()
        override fun removeUpdate(e: DocumentEvent) = edit()
        override fun changedUpdate(e: DocumentEvent) = edit()
    })
}

/** IDE defaults only apply to unconfigured targets. No lookup on page open or reset. */
internal class GoLintDefaults {
    private val cpus = JBTextField().apply {
        name = "Go lint CPUs"
        emptyText.text = "Auto"
    }
    private val search = JBTextField().apply { name = "Go lint filter" }
    private val load = JButton("Load linters")
    private val clear = JButton("Clear selection")
    private val message = GoComment().apply { name = "Go lint capabilities" }
    private val summary = GoComment().apply { name = "Go lint selection" }
    private val selected = sortedSetOf<String>()
    private var catalog = emptyList<String>()
    private var rows = emptyList<String>()
    private var active = false
    private var loading = false
    private var flags: Set<String>? = null
    @Volatile private var generation = 0

    private val model = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = 2
        override fun getColumnName(column: Int) = if (column == 0) "Use" else "Linter"
        override fun getColumnClass(columnIndex: Int): Class<*> =
            if (columnIndex == 0) Boolean::class.javaObjectType else String::class.java
        override fun getValueAt(row: Int, column: Int): Any = if (column == 0) rows[row] in selected else rows[row]
        override fun isCellEditable(row: Int, column: Int) = column == 0 && active && !loading &&
            (rows[row] in selected || rows[row] in catalog)
        override fun setValueAt(value: Any?, row: Int, column: Int) {
            if (!isCellEditable(row, column) || value !is Boolean) return
            if (value) selected.add(rows[row]) else selected.remove(rows[row])
            fireTableCellUpdated(row, column)
            update()
        }
    }
    private val table = JBTable(model).apply {
        name = "Go lint rules"
        getAccessibleContext().accessibleName = "golangci-lint rules"
        tableHeader.reorderingAllowed = false
        columnModel.getColumn(0).maxWidth = JBUI.scale(68)
        fillsViewportHeight = true
        putClientProperty("terminateEditOnFocusLost", true)
    }

    init {
        search.onLintEdit { filter() }
        clear.addActionListener { selected.clear(); filter() }
        update()
    }

    fun addTo(form: GoForm, request: () -> Unit) {
        load.addActionListener { request() }
        with(form) {
            heading("Defaults without a configuration file")
            full(GoComment("Auto gives each package’s configuration file priority. Explicit file ignores these defaults. No config always uses them."))
            field("CPUs", cpus, "Leave blank for the CLI default.")
            full(GoComment("Leave CPUs blank for automatic concurrency. Select one or more linters to run only those. An empty selection uses CLI defaults."))
            full(GoActionPanel().apply { add(load); add(clear) })
            full(message)
            field("Filter linters", search)
            full(JBScrollPane(table).apply { preferredSize = JBUI.size(320, 160) })
            full(summary)
        }
    }

    private fun filter() {
        val query = search.text.trim()
        rows = (catalog + selected).distinct().sorted().filter { it.contains(query, true) }
        model.fireTableDataChanged()
        update()
    }

    private fun update() {
        load.isEnabled = active && !loading
        clear.isEnabled = active && !loading && selected.isNotEmpty()
        cpus.isEnabled = active && (flags?.contains("concurrency") != false || cpus.text.isNotEmpty())
        search.isEnabled = active && (rows.isNotEmpty() || search.text.isNotEmpty())
        table.isEnabled = active && !loading
        summary.text = if (selected.isEmpty()) "CLI default linters" else "Only selected · " + selected.joinToString(", ")
        summary.revalidate()
    }

    fun activate(value: Boolean) {
        if (!value && loading) invalidate()
        active = value
        update()
    }

    fun invalidate() {
        generation++
        loading = false
        catalog = emptyList()
        flags = null
        message.text = "Load linters from the verified executable. Formatting stays with gopls."
        filter()
    }

    fun reset(options: GoLintOptions) {
        invalidate()
        cpus.text = if (options.concurrency == 0) "" else options.concurrency.toString()
        selected.clear()
        if (options.only.isNotEmpty()) selected.addAll(options.only.split(','))
        search.text = ""
        filter()
    }

    fun draft(base: GoLintOptions): GoLintOptions {
        val value = cpus.text.trim()
        val number = if (value.isEmpty()) 0 else value.toIntOrNull()?.takeIf { it in 1..LINT_MAX_CPUS } ?: -1
        val limit = if (!active && number < 0) GoLintSettings.get().state.concurrency else number
        return base.copy(only = selected.joinToString(","), concurrency = limit)
    }

    fun validate(next: GoLintOptions) {
        if (next.concurrency !in 0..LINT_MAX_CPUS)
            throw ConfigurationException("Choose 1 to $LINT_MAX_CPUS CPUs or leave the field blank.")
        if (!active) return
        if (catalog.isNotEmpty() && !catalog.containsAll(selected))
            throw ConfigurationException("Some selected linters are missing. Clear the selection and choose available linters.")
        try {
            lintFallback(next, flags ?: setOf("enable-only", "concurrency"), null)
        } catch (e: GoLintFailure) {
            throw ConfigurationException(e.message.orEmpty())
        }
    }

    fun load(path: String, identity: String) {
        if (!active || loading || identity.isBlank()) return
        val ticket = ++generation
        loading = true
        update()
        message.text = "Reading installed linters…"
        val app = ApplicationManager.getApplication()
        val modality = ModalityState.current()
        app.executeOnPooledThread(Runnable {
            fun current() { if (ticket != generation) throw CancellationException() }
            val result = try {
                val tool = resolveGoLint(path, identity, ::current)
                tool.runFlags to lintCatalog(tool, GoToolchain.parentEnvironment(), ::current)
            } catch (_: CancellationException) { return@Runnable }
            catch (e: Exception) {
                val error = if (e is GoLintFailure) e.message.orEmpty() else "Cannot read linters. Check the executable."
                app.invokeLater({
                    if (ticket == generation) {
                        invalidate()
                        message.text = error
                    }
                }, modality)
                return@Runnable
            }
            app.invokeLater({
                if (ticket == generation) {
                    val (supported, info) = result
                    flags = supported
                    loading = false
                    catalog = info.names
                    val cpu = if ("concurrency" in supported) "CPU limit available" else "No CPU limit flag"
                    val rules = if (catalog.isEmpty()) "No --enable-only flag" else "${catalog.size} linters"
                    val fmt = listOfNotNull("--diff".takeIf { info.diff }, "--stdin".takeIf { info.stdin })
                        .joinToString(" ").ifEmpty { "no preview flags" }
                    message.text = "$rules · $cpu · fmt $fmt. Formatting stays with gopls."
                    filter()
                }
            }, modality)
        })
    }
}

class GoLintConfigurable : Configurable {
    private val executable = JBTextField().apply {
        name = "Go lint executable"
        emptyText.text = "Auto"
    }
    private val config = ComboBox(GoLintConfig.entries.toTypedArray()).apply { name = "Go lint config" }
    private val file = JBTextField().apply { name = "Go lint file" }
    private val defaults = GoLintDefaults()
    private val enabled = JBCheckBox("Enable golangci-lint")
    private val save = JBCheckBox("Check package after saving Go files").apply { isEnabled = false }
    private val detect = JButton("Check executable")
    private val status = GoComment().apply { name = "Go lint status" }
    private var binaryPicker: GoBrowsePicker? = null
    private var filePicker: GoBrowsePicker? = null
    private var verified = ""
    @Volatile private var generation = 0

    init {
        enabled.addItemListener {
            updateDefaults()
            save.isEnabled = enabled.isSelected && enabled.isEnabled
            if (!save.isEnabled) save.isSelected = false
        }
        executable.onLintEdit { invalidateCheck() }
        detect.addActionListener { probe() }
        config.addActionListener {
            filePicker?.isEnabled = config.selectedItem == GoLintConfig.FILE
            updateDefaults()
        }
        invalidateCheck()
    }

    private fun updateDefaults() {
        defaults.activate(enabled.isEnabled && enabled.isSelected && config.selectedItem != GoLintConfig.FILE)
    }

    override fun getDisplayName() = "golangci-lint"
    override fun createComponent(): JComponent = goFormScroll(GoForm().apply {
        heading("Local tool")
        full(GoComment("Check an installed executable before enabling checks. Go Tools never installs or updates it."))
        field("Executable", executablePicker(executable).also { binaryPicker = it }, "Leave empty for Auto. An explicit path takes priority.")
        action(detect)
        full(status)
        full(enabled)
        full(save)
        full(GoComment("Wait for formatting and imports. Skip packages with unsaved inputs."))
        heading("Configuration")
        field("Use configuration", config, "Auto follows the linter’s search from the selected package directory.")
        field("Config file", GoBrowsePicker(file, null, FileChooserDescriptor(true, false, false, false, false, false)
            .withTitle("Choose golangci-lint configuration")).also { filePicker = it }, "Absolute path for Explicit file")
        defaults.addTo(this) { defaults.load(executable.text.trim(), verified) }
        full(GoComment("Run golangci-lint from the editor or Project view. A selected Go file checks its entire package. Preview individual fixes in Results when available."))
    })

    private fun invalidateCheck() {
        generation++
        defaults.invalidate()
        verified = ""
        enabled.isEnabled = false
        enabled.isSelected = false
        detect.isEnabled = true
        status.text = "Executable not checked."
    }

    private fun probe() {
        val path = executable.text.trim()
        val selected = enabled.isSelected
        val onSave = save.isSelected
        invalidateCheck()
        val ticket = generation
        detect.isEnabled = false
        status.text = "Checking executable…"
        val app = ApplicationManager.getApplication()
        val modality = ModalityState.current()
        app.executeOnPooledThread(Runnable {
            var identity = ""
            val message = try {
                val tool = resolveGoLint(path, null) { if (ticket != generation) throw CancellationException() }
                identity = tool.identity
                goDisplayText(tool.version.substringBefore(" built with "), false) + "\n" + goDisplayText(tool.path.toString(), false)
            } catch (_: CancellationException) { return@Runnable }
            catch (e: GoLintFailure) { e.message.orEmpty() }
            catch (_: Exception) { "Cannot check golangci-lint. Check the executable and permissions." }
            app.invokeLater({
                if (ticket == generation) {
                    verified = identity
                    enabled.isEnabled = verified.isNotEmpty()
                    enabled.isSelected = selected && enabled.isEnabled
                    save.isSelected = save.isEnabled && onSave
                    detect.isEnabled = true
                    status.text = message
                    status.revalidate()
                }
            }, modality)
        })
    }

    override fun reset() {
        val saved = GoLintSettings.get().state
        executable.text = saved.executable
        invalidateCheck()
        verified = saved.verified
        enabled.isEnabled = verified.isNotBlank()
        enabled.isSelected = saved.active
        save.isSelected = saved.active && saved.onSave
        status.text = GoLintSettings.get().reason.ifEmpty {
            if (enabled.isEnabled) "Previously verified. Checked again on each run." else "Executable not checked."
        }
        config.selectedItem = saved.config
        file.text = saved.file
        filePicker?.isEnabled = saved.config == GoLintConfig.FILE
        defaults.reset(saved)
        updateDefaults()
    }

    private fun draft() = defaults.draft(GoLintOptions(enabled.isSelected, executable.text.trim(), config.selectedItem as GoLintConfig,
        file.text.trim(), verified, save.isSelected && enabled.isSelected))
    override fun isModified() = draft() != GoLintSettings.get().state
    override fun apply() {
        if (isModified) {
            val next = draft()
            defaults.validate(next)
            GoLintSettings.get().publish(next)
        }
    }
    override fun disposeUIResources() {
        generation++
        defaults.invalidate()
        binaryPicker?.let(::goDisposeBrowsePicker)
        filePicker?.let(::goDisposeBrowsePicker)
        binaryPicker = null
        filePicker = null
    }
}
