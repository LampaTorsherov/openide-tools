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

/** FlowLayout measures the same wrapping it performs; a narrow row must not
 * clip its later buttons. Revalidate on actual width changes, not a timer. */
private fun goActionSize(target: Container, requestedWidth: Int, hgap: Int, vgap: Int): Dimension = synchronized(target.treeLock) {
        val insets = target.insets
        val available = (requestedWidth - insets.left - insets.right - 2 * hgap).coerceAtLeast(1)
        var width = 0; var height = 0; var lineWidth = 0; var lineHeight = 0
        for (c in target.components.filter { it.isVisible }) {
            val size = c.preferredSize
            if (lineWidth > 0 && lineWidth + hgap + size.width > available) {
                width = maxOf(width, lineWidth); height += lineHeight + vgap
                lineWidth = 0; lineHeight = 0
            }
            lineWidth += (if (lineWidth > 0) hgap else 0) + size.width
            lineHeight = maxOf(lineHeight, size.height)
        }
        Dimension(maxOf(width, lineWidth) + insets.left + insets.right + 2 * hgap,
            height + lineHeight + insets.top + insets.bottom + 2 * vgap)
    }
internal class GoActionPanel : JPanel(object : FlowLayout(FlowLayout.LEFT, JBUI.scale(4), JBUI.scale(2)) {
    override fun preferredLayoutSize(target: Container): Dimension = if (target.width > 0) goActionSize(target, target.width, hgap, vgap) else super.preferredLayoutSize(target)
    override fun minimumLayoutSize(target: Container): Dimension {
        val preferred = preferredLayoutSize(target)
        return Dimension((target.components.filter { it.isVisible }.maxOfOrNull { it.preferredSize.width } ?: 0) + 2 * hgap + target.insets.left + target.insets.right, preferred.height)
    }
}), GoWidthAware {
    override fun preferredAtWidth(width: Int): Dimension {
        val flow = layout as FlowLayout
        return goActionSize(this, width, flow.hgap, flow.vgap)
    }
    override fun updateUI() {
        super.updateUI()
        (layout as? FlowLayout)?.let { it.hgap = JBUI.scale(4); it.vgap = JBUI.scale(2) }
        revalidate()
    }
    init {
        isOpaque = false
        addComponentListener(object : java.awt.event.ComponentAdapter() {
            private var lastWidth = -1
            override fun componentResized(e: java.awt.event.ComponentEvent) {
                if (width != lastWidth) { lastWidth = width; revalidate() }
            }
        })
    }
}

/** A minimum expressed in rows, recalculated from the active font and LAF. */
internal fun goRowsScroll(area: JTextArea): JComponent = object : com.intellij.ui.components.JBScrollPane(area) {
    override fun getMinimumSize(): Dimension = super.getMinimumSize().apply {
        height = maxOf(height, area.getFontMetrics(area.font).height * area.rows + area.insets.top + area.insets.bottom + insets.top + insets.bottom + horizontalScrollBar.preferredSize.height)
    }
}
internal fun goFormScroll(form: JComponent): JComponent = com.intellij.ui.components.JBScrollPane(form).apply {
    border = JBUI.Borders.empty(); horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED
}

/** Plain-text wrapping comments. No HTML interpretation of paths or diagnostics. */
internal class GoComment(text: String = "") : com.intellij.ui.components.JBTextArea(text), GoWidthAware {
    init {
        isEditable = false; isFocusable = false; isOpaque = false
        lineWrap = true; wrapStyleWord = true; border = JBUI.Borders.empty()
        updateCommentStyle()
        addComponentListener(object : java.awt.event.ComponentAdapter() {
            private var lastWidth = -1
            override fun componentResized(e: java.awt.event.ComponentEvent) {
                if (width != lastWidth) { lastWidth = width; revalidate() }
            }
        })
    }
    private fun updateCommentStyle() {
        font = UIManager.getFont("Label.font") ?: font
        foreground = UIManager.getColor("Label.foreground") ?: foreground
        border = JBUI.Borders.empty()
    }
    override fun updateUI() {
        super.updateUI()
        updateCommentStyle()
        revalidate()
    }
    override fun getPreferredSize(): Dimension = preferredAtWidth(width.takeIf { it > 0 } ?: JBUI.scale(360))
    override fun preferredAtWidth(width: Int): Dimension {
        val available = width.coerceAtLeast(1)
        val root = (ui as? javax.swing.plaf.TextUI)?.getRootView(this) ?: return super.getPreferredSize()
        root.setSize(available.toFloat(), Float.MAX_VALUE)
        return Dimension(available, maxOf(getFontMetrics(font).height, kotlin.math.ceil(root.getPreferredSpan(javax.swing.text.View.Y_AXIS).toDouble()).toInt()))
    }
    override fun getMinimumSize(): Dimension = Dimension(JBUI.scale(80), preferredSize.height)
}

/** Natural-height controls; let the enclosing IDE settings dialog own scrolling. */
internal class GoForm : JPanel(), Scrollable, GoWidthAware {
    private fun rows() = components.filter { it.isVisible }
    private fun naturalWidth() = (rows().maxOfOrNull { it.preferredSize.width } ?: 0) + insets.left + insets.right
    private fun minimumWidth() = (rows().maxOfOrNull { it.minimumSize.width } ?: 0) + insets.left + insets.right
    override fun preferredAtWidth(width: Int): Dimension {
        val inner = (width - insets.left - insets.right).coerceAtLeast(0)
        return Dimension(width, insets.top + insets.bottom + rows().sumOf { goPreferredAtWidth(it, inner).height + JBUI.scale(6) })
    }
    override fun getPreferredSize(): Dimension {
        val available = (parent as? JViewport)?.width?.takeIf { it > 0 } ?: width.takeIf { it > 0 } ?: naturalWidth()
        return preferredAtWidth(maxOf(available, minimumWidth()))
    }
    override fun getMinimumSize(): Dimension = preferredAtWidth(minimumWidth())
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableTracksViewportWidth() = (parent as? JViewport)?.width?.let { it >= minimumWidth() } ?: true
    override fun getScrollableTracksViewportHeight() = false
    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = JBUI.scale(16)
    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) =
        (if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width).coerceAtLeast(JBUI.scale(16))
    init {
        border = JBUI.Borders.empty(8)
        layout = object : LayoutManager {
            override fun addLayoutComponent(name: String?, comp: Component?) = Unit
            override fun removeLayoutComponent(comp: Component?) = Unit
            override fun preferredLayoutSize(parent: Container) = this@GoForm.preferredSize
            override fun minimumLayoutSize(parent: Container) = this@GoForm.minimumSize
            override fun layoutContainer(parent: Container) {
                val inner = (parent.width - insets.left - insets.right).coerceAtLeast(0)
                var y = insets.top + JBUI.scale(3)
                for (component in rows()) {
                    val height = goPreferredAtWidth(component, inner).height
                    component.setBounds(insets.left, y, inner, height)
                    y += height + JBUI.scale(6)
                }
            }
        }
        addComponentListener(object : java.awt.event.ComponentAdapter() {
            private var lastWidth = -1
            override fun componentResized(e: java.awt.event.ComponentEvent) {
                if (width != lastWidth) { lastWidth = width; revalidate() }
            }
        })
    }
    fun field(label: String, control: JComponent, help: String? = null) {
        fun focusTarget(component: Component): JComponent? {
            if (!component.isVisible || !component.isEnabled) return null
            return when (component) {
            is JTextField, is JTextArea, is JComboBox<*> -> component as JComponent
            is Container -> component.components.filter { it.isVisible && it.isEnabled }.firstNotNullOfOrNull(::focusTarget)
            else -> null
            }
        }
        val caption = JBLabel(label).apply { toolTipText = help }
        fun updateTarget() {
            val target = focusTarget(control)
            if (target != null && target.accessibleContext?.accessibleName.isNullOrBlank()) target.accessibleContext?.accessibleName = label
            caption.labelFor = target
        }
        val watched = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Component, Boolean>())
        fun watch(component: Component) {
            if (!watched.add(component)) return
            component.addComponentListener(object : java.awt.event.ComponentAdapter() {
                override fun componentShown(e: java.awt.event.ComponentEvent) = updateTarget()
                override fun componentHidden(e: java.awt.event.ComponentEvent) = updateTarget()
            })
            component.addPropertyChangeListener("enabled") { updateTarget() }
            if (component is Container) {
                component.components.forEach(::watch)
                component.addContainerListener(object : java.awt.event.ContainerAdapter() {
                    override fun componentAdded(e: java.awt.event.ContainerEvent) { watch(e.child); updateTarget() }
                    override fun componentRemoved(e: java.awt.event.ContainerEvent) = updateTarget()
                })
            }
        }
        watch(control); updateTarget()
        val labelControl = if (help == null) caption else withGoHelp(caption, help)
        full(GoAdaptivePair(labelControl, control, gap = { JBUI.scale(12) }, minimumSecond = { JBUI.scale(120) },
            firstColumn = { JBUI.scale(160) }, alwaysStack = { control is GoSdkSelection || caption.preferredSize.width > JBUI.scale(160) }))
        if (help != null) control.toolTipText = help
    }
    fun full(control: JComponent) { add(control) }
    fun heading(text: String) {
        full(JBLabel(text).apply { font = font.deriveFont(Font.BOLD); border = JBUI.Borders.empty(8, 0, 0, 0) })
    }
    fun action(control: JComponent) = full(GoActionPanel().apply { add(control) })
    fun finish() { /* Rows are naturally aligned to the top by the form layout. */ }
}

/** Keep each help affordance attached to its own control. */
internal fun withGoHelp(control: JComponent, help: String): JComponent = GoActionPanel().apply {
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

internal fun installationHelp(owner: JComponent) {
    val form = GoForm()
    form.full(GoComment("Install Go using your approved distribution. No downloads are started here."))
    for ((name, command) in listOf("gopls" to "go install golang.org/x/tools/gopls@latest",
        "Delve (optional)" to "go install github.com/go-delve/delve/cmd/dlv@latest")) {
        val text = JBTextField(command, 40).apply { isEditable = false }
        form.field(name, JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            add(text, BorderLayout.CENTER)
            add(JButton("Copy").apply { addActionListener { CopyPasteManager.getInstance().setContents(StringSelection(command)) } }, BorderLayout.EAST)
        })
    }
    object : com.intellij.openapi.ui.DialogWrapper(owner, true) {
        init { title = "Go installation help"; init() }
        override fun createCenterPanel(): JComponent = form
        override fun createActions(): Array<Action> = arrayOf(getOKAction())
    }.show()
}

/** Read-only observation view. Paths and diagnostic values remain data, never HTML.
 * Selection is preserved when the observation is unchanged or the row survives. */
internal data class GoObservationRow(val cells: List<String>, val detail: String = "", val fullCells: Map<Int, String> = emptyMap(), val identity: GoObservationKey, val lazyDetail: (() -> String)? = null, val rawPaths: Map<Int, String> = emptyMap(), val detailPaths: Map<String, String> = emptyMap())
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
        columnSelectionAllowed = true
        columnModel.selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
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
    private val copyPath = JButton("Copy path").apply { isEnabled = false }
    private fun selectedPath(): String? = table.selectedColumn.takeIf { it >= 0 }?.let { selected()?.rawPaths?.get(table.convertColumnIndexToModel(it)) }
    private val copyDetailPath = JButton("Copy detail path…").apply { isEnabled = false }
    private fun updateCopy() {
        copyPath.isEnabled = selectedPath() != null
        copyDetailPath.isEnabled = selected()?.detailPaths?.isNotEmpty() == true
    }
    private val detail = com.intellij.ui.components.JBTextArea(4, 40).apply {
        isEditable = false; lineWrap = true; wrapStyleWord = true
    }
    init {
        val scroll = com.intellij.ui.components.JBScrollPane(table)
        table.selectionModel.addListSelectionListener { updateCopy() }
        table.columnModel.selectionModel.addListSelectionListener { updateCopy() }
        copyPath.addActionListener { selectedPath()?.let { CopyPasteManager.getInstance().setContents(StringSelection(it)) } }
        copyDetailPath.addActionListener {
            val paths = selected()?.detailPaths.orEmpty()
            val key = if (paths.size == 1) paths.keys.single() else JOptionPane.showInputDialog(this,
                "Select path to copy", "Go observation", JOptionPane.PLAIN_MESSAGE, null, paths.keys.toTypedArray(), null) as? String
            paths[key]?.let { CopyPasteManager.getInstance().setContents(StringSelection(it)) }
        }
        add(GoActionPanel().apply { add(copyPath); if (details) add(copyDetailPath) }, BorderLayout.SOUTH)
        if (details) {
            add(JTabbedPane().apply {
                addTab("Entries", scroll)
                addTab("Selected entry", goRowsScroll(detail))
            }, BorderLayout.CENTER)
            table.selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) updateDetails() }
        } else add(scroll, BorderLayout.CENTER)
    }
    private fun selected() = table.selectedRow.takeIf { it >= 0 }?.let { rows.getOrNull(table.convertRowIndexToModel(it)) }
    private fun updateDetails() {
        val next = selected()?.let { (it.cells.mapIndexed { index, value -> it.fullCells[index] ?: value } + (it.lazyDetail?.invoke() ?: it.detail)).filter(String::isNotBlank).joinToString("\n").let { text -> if (text.length > 32768) text.take(32768) + "\n… additional details omitted" else text } }.orEmpty()
        if (detail.text != next) { detail.text = next; detail.caretPosition = 0 }
    }
    fun selectedIdentity(): GoObservationKey? = selected()?.identity?.takeIf { key ->
        goUniqueObservationIndex(rows, key) { it.identity } >= 0
    }
    fun replace(next: List<GoObservationRow>, preserve: Boolean = true) {
        if (rows == next && preserve) return
        require(next.all { it.cells.size == model.getColumnCount() })
        val prior = if (preserve) selectedIdentity() else null
        rows = next.toList(); model.changed()
        val index = goUniqueObservationIndex(rows, prior) { it.identity }
        val view = if (index >= 0) table.convertRowIndexToView(index) else -1
        if (view >= 0) table.setRowSelectionInterval(view, view) else table.clearSelection()
        updateDetails()
        updateCopy()
    }
}

/** The damaged raw layer is kept in memory only for compare-before-reset.
 * Cancel/Reset do not write it; Apply requires explicit selection. */
internal class GoSettingsRecovery(private val project: Project? = null) : JPanel(BorderLayout()) {
    private var failure: GoStoredLayerFailure? = null
    private val explanation = GoComment()
    private val resetLayer = JCheckBox("Reset selected layer")
    val active: Boolean get() = failure != null || completed
    private var completed = false
    val modified: Boolean get() = failure != null && resetLayer.isSelected
    init {
        add(goFormScroll(GoForm().apply {
            heading("Go settings recovery")
            full(explanation)
            full(resetLayer)
            action(JButton("Copy diagnostic").apply { addActionListener {
                val current = failure ?: return@addActionListener
                CopyPasteManager.getInstance().setContents(StringSelection("${current.layer.label}: ${current.problem.label}"))
            } })
            finish()
        }), BorderLayout.CENTER)
    }
    fun showFailure(next: GoStoredLayerFailure) {
        completed = false; failure = next
        explanation.text = "${next.layer.label}: ${next.problem.label}. Stored data is unchanged. " +
            "To discard only this layer, select Reset and Apply. Cancel leaves it intact. Reopen settings after recovery. " +
            "The diagnostic does not include stored values."
        val applicationOnly = next.layer == GoStoredLayer.APPLICATION && project != null
        if (applicationOnly) explanation.text = "Application defaults must be recovered in global Go Settings. Close this dialog and open Go Settings."
        resetLayer.isEnabled = !applicationOnly; resetLayer.isSelected = false
    }
    fun resetDraft() { resetLayer.isSelected = false }
    fun clear() { failure = null; completed = false; resetLayer.isSelected = false }
    fun apply() {
        val current = failure ?: return
        if (!resetLayer.isSelected) return
        val failed = try { ProbeSettings.resetStoredLayer(current, project) }
        catch (e: IllegalArgumentException) { throw com.intellij.openapi.options.ConfigurationException(e.message ?: "Cannot reset stored settings") }
        completed = true; failure = null; resetLayer.isSelected = false; resetLayer.isEnabled = false
        explanation.text = "The selected layer was reset. Close and reopen Go settings to edit the current configuration." +
            if (failed > 0) " Reconciliation failed in $failed project(s); reopen those projects before using Go tools." else ""
    }
}
