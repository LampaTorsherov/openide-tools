package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.*
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import java.nio.file.Path
import java.util.concurrent.CancellationException
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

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

class GoLintConfigurable : Configurable {
    private val executable = JBTextField().apply {
        name = "Go lint executable"
        emptyText.text = "Auto"
    }
    private val config = ComboBox(GoLintConfig.entries.toTypedArray()).apply { name = "Go lint config" }
    private val file = JBTextField().apply { name = "Go lint file" }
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
            save.isEnabled = enabled.isSelected && enabled.isEnabled
            if (!save.isEnabled) save.isSelected = false
        }
        executable.onLintEdit { invalidateCheck() }
        detect.addActionListener { probe() }
        config.addActionListener { filePicker?.isEnabled = config.selectedItem == GoLintConfig.FILE }
        invalidateCheck()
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
        full(GoComment("Run golangci-lint from the editor or Project view. A selected Go file checks its entire package. Preview individual fixes in Results when available."))
    })

    private fun invalidateCheck() {
        generation++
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
    }

    private fun draft() = GoLintOptions(enabled.isSelected, executable.text.trim(), config.selectedItem as GoLintConfig,
        file.text.trim(), verified, save.isSelected && enabled.isSelected)
    override fun isModified() = draft() != GoLintSettings.get().state
    override fun apply() {
        if (isModified) GoLintSettings.get().publish(draft())
    }
    override fun disposeUIResources() {
        generation++
        binaryPicker?.let(::goDisposeBrowsePicker)
        filePicker?.let(::goDisposeBrowsePicker)
        binaryPicker = null
        filePicker = null
    }
}
