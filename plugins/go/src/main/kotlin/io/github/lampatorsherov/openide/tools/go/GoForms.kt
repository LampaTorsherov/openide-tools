package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.ContextHelpLabel
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.datatransfer.StringSelection
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.project.Project
import javax.swing.*

/** Natural-height controls; let the enclosing IDE settings dialog own scrolling. */
internal class GoForm : JPanel(GridBagLayout()), Scrollable {
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() = false
    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = JBUI.scale(16)
    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) =
        (if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width).coerceAtLeast(JBUI.scale(16))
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
    fun heading(text: String) {
        full(JBLabel(text).apply { font = font.deriveFont(Font.BOLD); border = JBUI.Borders.empty(8, 0, 0, 0) })
    }
    fun action(control: JComponent) = full(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply { add(control); isOpaque = false })
    fun finish() { add(JPanel().apply { isOpaque = false }, GridBagConstraints().apply { gridx = 0; gridy = row; gridwidth = 2; weighty = 1.0; fill = GridBagConstraints.VERTICAL }) }
}

/** Keep each help affordance attached to its own control. */
internal fun withGoHelp(control: JComponent, help: String): JComponent = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
    isOpaque = false
    control.toolTipText = help
    add(control)
    add(ContextHelpLabel.create(help))
}

/** Native chooser writes into the same field used by reset/apply. */
internal fun executablePicker(field: JTextField, project: Project? = null): JComponent =
    TextFieldWithBrowseButton(field).apply {
        val descriptor = FileChooserDescriptor(true, false, false, false, false, false)
            .withFileFilter { it.isInLocalFileSystem && !it.isDirectory }
            .withTitle("Choose executable")
        addBrowseFolderListener(project, descriptor)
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

/** Read-only observation view. Paths and diagnostic values remain data, never HTML.
 * Selection is preserved when the observation is unchanged or the row survives. */
internal data class GoObservationRow(val cells: List<String>, val detail: String = "", val fullCells: Map<Int, String> = emptyMap())
internal class GoObservationTable(vararg columns: String, details: Boolean = false) : JPanel(BorderLayout(0, JBUI.scale(6))) {
    private var rows = emptyList<GoObservationRow>()
    private val model = object : javax.swing.table.AbstractTableModel() {
        override fun getColumnCount() = columns.size
        override fun getColumnName(column: Int) = columns[column]
        override fun getRowCount() = rows.size
        override fun getValueAt(rowIndex: Int, columnIndex: Int) = rows[rowIndex].cells[columnIndex]
        fun changed() = fireTableDataChanged()
    }
    private val table = com.intellij.ui.table.JBTable(model).apply {
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        emptyText.text = "No observations available"
        fillsViewportHeight = true
        columns.forEachIndexed { index, name ->
            columnModel.getColumn(index).preferredWidth = JBUI.scale(when (name) {
                "Context", "Version", "Go", "Status", "Kind" -> 95
                "Module", "Module / item", "Location / replacement", "GOROOT" -> 260
                else -> 170
            })
        }
        setDefaultRenderer(Any::class.java, object : javax.swing.table.DefaultTableCellRenderer() {
            override fun getTableCellRendererComponent(table: JTable, value: Any?, selected: Boolean, focus: Boolean, row: Int, column: Int): Component {
                putClientProperty("html.disable", true)
                val result = super.getTableCellRendererComponent(table, value, selected, focus, row, column)
                text = value?.toString().orEmpty()
                // Swing tooltip strings are HTML-capable; plain escaped value only.
                val full = row.takeIf { it >= 0 && it < table.rowCount }?.let { rows.getOrNull(table.convertRowIndexToModel(it)) }?.fullCells?.get(table.convertColumnIndexToModel(column)) ?: text
                toolTipText = "<html>" + full.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</html>"
                return result
            }
        })
    }
    private val detail = com.intellij.ui.components.JBTextArea(4, 40).apply {
        isEditable = false; lineWrap = true; wrapStyleWord = true
    }
    init {
        add(com.intellij.ui.components.JBScrollPane(table), BorderLayout.CENTER)
        if (details) {
            add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                add(JBLabel("Selected entry"), BorderLayout.NORTH)
                add(com.intellij.ui.components.JBScrollPane(detail), BorderLayout.CENTER)
            }, BorderLayout.SOUTH)
            table.selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) updateDetails() }
        }
    }
    private fun selected() = table.selectedRow.takeIf { it >= 0 }?.let { rows.getOrNull(table.convertRowIndexToModel(it)) }
    private fun updateDetails() {
        detail.text = selected()?.let { (it.cells.mapIndexed { index, value -> it.fullCells[index] ?: value } + it.detail).filter(String::isNotBlank).joinToString("\n") }.orEmpty()
        detail.caretPosition = 0
    }
    fun replace(next: List<GoObservationRow>) {
        if (rows == next) return
        require(next.all { it.cells.size == model.getColumnCount() })
        val prior = selected()
        rows = next.toList(); model.changed()
        val index = prior?.let(rows::indexOf) ?: -1
        if (index >= 0) table.setRowSelectionInterval(index, index) else table.clearSelection()
        updateDetails()
    }
}
