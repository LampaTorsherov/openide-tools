package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.datatransfer.StringSelection
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import javax.swing.*

/** Natural-height controls; let the enclosing IDE settings dialog own scrolling. */
internal class GoForm : JPanel(GridBagLayout()) {
    private var row = 0
    init { border = JBUI.Borders.empty(8) }
    fun field(label: String, control: JComponent, help: String? = null) {
        val caption = JBLabel(label).apply { labelFor = control; toolTipText = help }
        add(if (help == null) caption else withGoHelp(caption, help), GridBagConstraints().apply {
            gridx = 0; gridy = row; anchor = GridBagConstraints.NORTHWEST; insets = JBUI.insets(5, 0, 5, 12)
        })
        add(control, GridBagConstraints().apply {
            gridx = 1; gridy = row++; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL
            anchor = GridBagConstraints.NORTHWEST; insets = JBUI.insets(3, 0, 3, 0)
        })
        if (help != null) control.toolTipText = help
    }
    fun full(control: JComponent) {
        add(control, GridBagConstraints().apply {
            gridx = 0; gridy = row++; gridwidth = 2; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL
            anchor = GridBagConstraints.NORTHWEST; insets = JBUI.insets(3, 0)
        })
    }
    fun finish() { add(JPanel().apply { isOpaque = false }, GridBagConstraints().apply { gridx = 0; gridy = row; gridwidth = 2; weighty = 1.0; fill = GridBagConstraints.VERTICAL }) }
}

/** Keep each help affordance attached to its own control. */
internal fun withGoHelp(control: JComponent, help: String): JComponent = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
    isOpaque = false
    control.toolTipText = help
    add(control)
    add(JBLabel("?").apply {
        toolTipText = help
        foreground = UIManager.getColor("Label.foreground")
        accessibleContext.accessibleName = "Help: $help"
    })
}

/** Native chooser writes into the same field used by reset/apply. */
internal fun executablePicker(field: JTextField, project: Project? = null): JComponent =
    TextFieldWithBrowseButton(field).apply {
        addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleLocalFileDescriptor().withTitle("Choose executable"))
    }

internal fun installationHelp() {
    val form = GoForm()
    form.full(JBLabel("Install Go using your approved distribution. No downloads are started here."))
    for ((name, command) in listOf("gopls" to "go install golang.org/x/tools/gopls@latest",
        "Delve (optional)" to "go install github.com/go-delve/delve/cmd/dlv@latest")) {
        val text = JBTextField(command, 40).apply { isEditable = false }
        form.field(name, JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            add(text, BorderLayout.CENTER)
            add(JButton("Copy").apply { addActionListener { CopyPasteManager.getInstance().setContents(StringSelection(command)) } }, BorderLayout.EAST)
        })
    }
    object : com.intellij.openapi.ui.DialogWrapper(null as Project?) {
        init { title = "Go installation help"; init() }
        override fun createCenterPanel(): JComponent = form
        override fun createActions(): Array<Action> = arrayOf(getOKAction())
    }.show()
}
