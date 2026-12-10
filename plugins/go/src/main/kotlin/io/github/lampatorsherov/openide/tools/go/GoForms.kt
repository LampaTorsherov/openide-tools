package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.datatransfer.StringSelection
import java.io.File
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

/** AWT FileDialog uses the OS file picker (including Windows Explorer). */
internal fun executablePicker(field: JTextField): JComponent = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
    add(field, BorderLayout.CENTER)
    add(JButton("…").apply {
        toolTipText = "Browse for executable"
        addActionListener {
            val owner = SwingUtilities.getWindowAncestor(field)
            val dialog = when (owner) {
                is Dialog -> FileDialog(owner, "Choose executable", FileDialog.LOAD)
                is Frame -> FileDialog(owner, "Choose executable", FileDialog.LOAD)
                else -> FileDialog(null as Frame?, "Choose executable", FileDialog.LOAD)
            }
            try {
                val previous = File(field.text)
                if (previous.isAbsolute) { dialog.directory = previous.parent; dialog.file = previous.name }
                dialog.isVisible = true
                dialog.file?.let { field.text = File(dialog.directory, it).absolutePath }
            } finally { dialog.dispose() }
        }
    }, BorderLayout.EAST)
}

internal fun installationHelp() {
    val form = GoForm()
    form.full(JBLabel("Install Go using your approved distribution. No downloads are started here."))
    for ((name, command) in listOf("gopls" to "go install golang.org/x/tools/gopls@latest", "Delve" to "go install github.com/go-delve/delve/cmd/dlv@latest")) {
        val text = JBTextField(command, 40).apply { isEditable = false }
        form.field(name, JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            add(text, BorderLayout.CENTER)
            add(JButton("Copy").apply { addActionListener { CopyPasteManager.getInstance().setContents(StringSelection(command)) } }, BorderLayout.EAST)
        })
    }
    JOptionPane.showMessageDialog(null, form, "Go installation help", JOptionPane.PLAIN_MESSAGE)
}
