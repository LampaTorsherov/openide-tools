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
internal fun goFormScroll(form: JComponent): JScrollPane = com.intellij.ui.components.JBScrollPane(form).apply {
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
        // This is enabled, readable explanatory content, not a disabled label.
        // Islands Dark's info/disabled foreground is too faint on its panel background.
        foreground = UIManager.getColor("Label.foreground") ?: foreground
        border = JBUI.Borders.empty()
    }
    override fun updateUI() {
        super.updateUI()
        updateCommentStyle()
        revalidate()
    }
    // A wrapping comment is a label, not a caret-driven editor. Swing's
    // DefaultCaret can enqueue scrollRectToVisible even on a non-focusable
    // text area when an asynchronous status update replaces its text.
    // Never let that background update move the enclosing form viewport.
    override fun scrollRectToVisible(aRect: Rectangle) = Unit
    override fun getPreferredSize(): Dimension = preferredAtWidth(width.takeIf { it > 0 } ?: JBUI.scale(360))
    override fun preferredAtWidth(width: Int): Dimension {
        val available = width.coerceAtLeast(1)
        val root = (ui as? javax.swing.plaf.TextUI)?.getRootView(this) ?: return super.getPreferredSize()
        root.setSize(available.toFloat(), Float.MAX_VALUE)
        return Dimension(available, maxOf(getFontMetrics(font).height, kotlin.math.ceil(root.getPreferredSpan(javax.swing.text.View.Y_AXIS).toDouble()).toInt()))
    }
    override fun getMinimumSize(): Dimension = Dimension(JBUI.scale(80), preferredSize.height)
}

/** Settings hosts contain their own scrollable pages. The outer IDE wrapper
 * must follow the actual viewport, not preserve the initial dialog size. */
internal class GoSettingsHost(private val initial: () -> Dimension) : JPanel(BorderLayout()), Scrollable {
    private var observedViewport: JViewport? = null
    private val viewportResize = object : java.awt.event.ComponentAdapter() {
        override fun componentResized(e: java.awt.event.ComponentEvent) { revalidate() }
    }
    private fun enclosingViewport() = generateSequence(parent) { it.parent }.filterIsInstance<JViewport>().firstOrNull()
    override fun addNotify() {
        super.addNotify()
        observedViewport = enclosingViewport()?.also { it.addComponentListener(viewportResize) }
    }
    override fun removeNotify() {
        observedViewport?.removeComponentListener(viewportResize); observedViewport = null
        super.removeNotify()
    }
    override fun getPreferredSize(): Dimension {
        var child: Component = this
        var horizontal = 0; var vertical = 0
        while (true) {
            val ancestor = child.parent ?: return initial()
            if (ancestor is JViewport) {
                val extent = ancestor.extentSize
                if (extent.width <= 0 || extent.height <= 0) return initial()
                return Dimension((extent.width - horizontal).coerceAtLeast(1), (extent.height - vertical).coerceAtLeast(1))
            }
            horizontal += ancestor.insets.left + ancestor.insets.right
            vertical += ancestor.insets.top + ancestor.insets.bottom
            child = ancestor
        }
    }
    override fun getPreferredScrollableViewportSize(): Dimension = initial()
    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() = true
    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = JBUI.scale(16)
    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) =
        (if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width).coerceAtLeast(JBUI.scale(16))
}

/** Natural-height controls; let the enclosing IDE settings dialog own scrolling. */
internal class GoForm : JPanel(), Scrollable, GoWidthAware {
    private val viewportBinding = GoViewportWidthBinding(this)
    private val focusReveal = GoFormFocusReveal(this) { owner ->
        // Only the nearest nested form owns the traversal.
        generateSequence(owner.parent) { it.parent }.filterIsInstance<GoForm>().firstOrNull() === this
    }
    override fun addNotify() {
        super.addNotify()
        viewportBinding.attach()
        focusReveal.attach()
    }
    override fun removeNotify() {
        focusReveal.detach()
        viewportBinding.detach()
        super.removeNotify()
    }
    private fun rows() = components.filter { it.isVisible }
    private fun naturalWidth() = (rows().maxOfOrNull { it.preferredSize.width } ?: 0) + insets.left + insets.right
    private fun minimumWidth() = (rows().maxOfOrNull { it.minimumSize.width } ?: 0) + insets.left + insets.right
    override fun preferredAtWidth(width: Int): Dimension {
        val inner = (width - insets.left - insets.right).coerceAtLeast(0)
        return Dimension(width, insets.top + insets.bottom + rows().sumOf { goPreferredAtWidth(it, inner).height + JBUI.scale(6) })
    }
    /** Run fragments are children of a native, non-Scrollable panel. Its preferred
     * size must not be a feedback loop from the last, wider fragment bounds.
     * Direct settings forms have a single viewport; nested GoForms are measured
     * explicitly by their outer form. */
    private fun viewportWidth(): Int? {
        var child: Component = this
        var margins = 0
        while (true) {
            val container = child.parent ?: return null
            if (container is GoForm) return null
            if (container is JViewport) return (container.extentSize.width - margins).takeIf { it > 0 }
            margins += maxOf(child.x, container.insets.left) + container.insets.right
            child = container
        }
    }
    override fun getPreferredSize(): Dimension {
        val viewport = viewportWidth()
        val available = viewport ?: width.takeIf { it > 0 } ?: naturalWidth()
        val measured = preferredAtWidth(maxOf(available, minimumWidth()))
        // Non-viewport hosts may use preferred width to pack a dialog; a nested
        // form should never demand the width left over from a previous layout.
        if (viewport == null && parent !is JViewport) measured.width = naturalWidth()
        return measured
    }
    override fun getMinimumSize(): Dimension = preferredAtWidth(minimumWidth())
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableTracksViewportWidth() = (parent as? JViewport)?.extentSize?.width?.let { it >= minimumWidth() } ?: true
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
                is JTextField -> component.takeIf { it.isEditable }
                is JTextArea -> component.takeIf { it.isEditable }
                is JComboBox<*>, is AbstractButton -> component as JComponent
                is Container -> component.components.filter { it.isVisible && it.isEnabled }.firstNotNullOfOrNull(::focusTarget)
                else -> null
            }
        }
        val caption = JBLabel(label).apply { toolTipText = help }
        fun updateTarget() {
            val target = focusTarget(control)
            if (control is GoEnvironmentEditor && target is AbstractButton) target.accessibleContext?.accessibleName = "Edit $label"
            else if (target != null && target.accessibleContext?.accessibleName.isNullOrBlank()) target.accessibleContext?.accessibleName = label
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
        val labelControl = if (help == null) caption else JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            isOpaque = false
            add(caption, BorderLayout.CENTER)
            add(ContextHelpLabel.create(help), BorderLayout.EAST)
        }
        val row = GoAdaptivePair(labelControl, control, gap = { JBUI.scale(12) }, minimumSecond = { JBUI.scale(120) },
            firstColumn = { JBUI.scale(160) }, alwaysStack = { labelControl.preferredSize.width > JBUI.scale(160) })
        row.isVisible = control.isVisible
        control.addComponentListener(object : java.awt.event.ComponentAdapter() {
            override fun componentShown(e: java.awt.event.ComponentEvent) { row.isVisible = true; revalidate() }
            override fun componentHidden(e: java.awt.event.ComponentEvent) { row.isVisible = false; revalidate() }
        })
        full(row)
        if (help != null) control.toolTipText = help
    }
    fun full(control: JComponent) {
        if (control is GoForm) control.border = JBUI.Borders.empty()
        add(control)
    }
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
internal class GoBrowsePicker(field: JTextField, project: Project?, private val descriptor: FileChooserDescriptor) :
    TextFieldWithBrowseButton(field) {
    private var completionInstalled = false
    var disposed = false
        private set
    // The superclass installs a generic completion during construction. Install
    // only the actual descriptor, when attached, owned by this disposable field.
    override fun installPathCompletion(fileChooserDescriptor: FileChooserDescriptor, parent: com.intellij.openapi.Disposable?) = Unit
    init { addBrowseFolderListener(project, descriptor, com.intellij.openapi.ui.TextComponentAccessor.TEXT_FIELD_WHOLE_TEXT) }
    override fun addNotify() {
        super.addNotify()
        if (!completionInstalled && !disposed) {
            completionInstalled = true
            super.installPathCompletion(descriptor, this)
        }
    }
    override fun dispose() { disposed = true; super.dispose() }
}

internal fun executablePicker(field: JTextField, project: Project? = null): GoBrowsePicker =
    GoBrowsePicker(field, project, FileChooserDescriptor(true, false, false, false, false, false)
        .withFileFilter { it.isInLocalFileSystem && !it.isDirectory }.withTitle("Choose executable"))

internal fun goDisposeBrowsePicker(picker: GoBrowsePicker) {
    if (!picker.disposed) com.intellij.openapi.util.Disposer.dispose(picker)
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
internal class GoObservationTable(vararg columns: String, details: Boolean = false) : JPanel(BorderLayout(0, JBUI.scale(6))), GoWidthAware {
    // Keep a useful table viewport even when the page itself needs scrolling.
    // Measure both headers and selected-entry details at the allocated width.
    override fun preferredAtWidth(width: Int): Dimension {
        val available = width.coerceAtLeast(1)
        val layout = layout as BorderLayout
        val height = listOf(BorderLayout.NORTH, BorderLayout.CENTER, BorderLayout.SOUTH).sumOf { key ->
            val child = layout.getLayoutComponent(this, key)?.takeIf { it.isVisible } ?: return@sumOf 0
            goPreferredAtWidth(child, available).height + if (key == BorderLayout.CENTER) 0 else layout.vgap
        }
        return Dimension(available, height + insets.top + insets.bottom)
    }
    override fun getMinimumSize(): Dimension = preferredAtWidth(super.getMinimumSize().width.coerceAtLeast(JBUI.scale(100)))
    override fun getPreferredSize(): Dimension = preferredAtWidth(width.takeIf { it > 0 } ?: JBUI.scale(440)).apply {
        // Packing must not inherit the last, wider allocated table width.
        width = JBUI.scale(440)
    }
    private var rows = emptyList<GoObservationRow>()
    private var source = emptyList<GoObservationRow>()
    private var selection: GoObservationKey? = null
    private var publishing = false
    private var sourceFresh = false
    private var worker: SwingWorker<List<GoObservationRow>, Void>? = null
    private val filter = com.intellij.ui.components.JBTextField(12).apply {
        emptyText.text = "Filter observations"
        accessibleContext.accessibleName = "Filter observations"
        toolTipText = "Filter entries by text or path"
    }
    private val count = JBLabel("0 entries")
    private var orderColumn = -1
    private var ascending = true
    private val selectionListeners = mutableListOf<(GoObservationKey?) -> Unit>()
    private val publishedListeners = mutableListOf<() -> Unit>()
    var rowActions: ((GoObservationKey) -> List<Pair<String, () -> Unit>>)? = null
    fun onPublished(listener: () -> Unit) { publishedListeners.add(listener) }
    fun onSelection(listener: (GoObservationKey?) -> Unit) { selectionListeners.add(listener) }
    fun dispose() { worker?.cancel(true); worker = null; selectionListeners.clear(); publishedListeners.clear(); rowActions = null }
    fun beginObservationUpdate() {
        sourceFresh = false; worker?.cancel(true); worker = null
        observationState("Updating observations…")
    }
    private fun schedule() {
        worker?.cancel(true)
        val input = source
        val query = filter.text.trim()
        val column = orderColumn
        val asc = ascending
        if (query.isEmpty() && column < 0) { worker = null; publish(input); return }
        val job = object : SwingWorker<List<GoObservationRow>, Void>() {
            override fun doInBackground(): List<GoObservationRow> {
                return goFilterObservations(input, query, column, asc) { isCancelled }
            }
            override fun done() { if (worker === this && !isCancelled) { worker = null; runCatching { get() }.onSuccess(::publish) } }
        }
        worker = job; job.execute()
    }
    private val model = object : javax.swing.table.AbstractTableModel() {
        override fun getColumnCount() = columns.size
        override fun getColumnName(column: Int) = columns[column]
        override fun getRowCount() = rows.size
        override fun getValueAt(rowIndex: Int, columnIndex: Int) = rows[rowIndex].cells[columnIndex]
        fun changed() = fireTableDataChanged()
    }
    private val table = com.intellij.ui.table.JBTable(model).apply {
        // These are read-only observations, not a spreadsheet editor. Tab
        // moves between form controls; arrow keys still navigate table cells.
        goObservationTraversalKeys(this)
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
    private val observationStatus = JBLabel().apply { isVisible = false }
    fun observationState(message: String) {
        observationStatus.text = message
        observationStatus.isVisible = message.isNotBlank()
        table.emptyText.text = message.ifBlank { "No observations available" }
    }
    private fun selectedPath(): String? = table.selectedColumn.takeIf { it >= 0 }?.let { selected()?.rawPaths?.get(table.convertColumnIndexToModel(it)) }
    private fun copy(value: String) { CopyPasteManager.getInstance().setContents(StringSelection(value)) }
    private val detail = object : com.intellij.ui.components.JBTextArea(3, 32) {
        override fun scrollRectToVisible(aRect: Rectangle) { if (isFocusOwner) super.scrollRectToVisible(aRect) }
    }.apply {
        isEditable = false; lineWrap = true; wrapStyleWord = true
        goObservationTraversalKeys(this)
        accessibleContext.accessibleName = "Selected observation details"
        text = "Select a row to see details."
    }
    private val detailPanel = JPanel(BorderLayout(0, JBUI.scale(2))).apply { isVisible = false }
    init {
        val scroll = object : com.intellij.ui.components.JBScrollPane(table) {
            override fun getPreferredSize(): Dimension {
                // The data model may have thousands of rows. The enclosing page
                // scrolls its controls, while the table scrolls its own rows.
                val native = super.getPreferredSize()
                val outer = generateSequence(parent) { it.parent }.filterIsInstance<JViewport>().firstOrNull()
                val visibleRows = ((outer?.extentSize?.height ?: 0) / table.rowHeight / 2).coerceIn(5, 14)
                native.height = maxOf(JBUI.scale(110), table.rowHeight * visibleRows + table.tableHeader.preferredSize.height +
                    insets.top + insets.bottom + horizontalScrollBar.preferredSize.height)
                return native
            }
        }
        add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                add(filter, BorderLayout.CENTER); add(count, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(observationStatus, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        filter.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = schedule()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = schedule()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = schedule()
        })
        table.tableHeader.toolTipText = "Click a column to sort"
        table.tableHeader.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) {
                val view = table.columnAtPoint(e.point); if (view < 0) return
                val column = table.convertColumnIndexToModel(view)
                ascending = if (orderColumn == column) !ascending else true
                orderColumn = column; schedule()
            }
        })
        table.selectionModel.addListSelectionListener {
            if (!it.valueIsAdjusting && !publishing) {
                selection = selected()?.identity; updateDetails(); selectionListeners.forEach { listener -> listener(selection) }
            }
        }
        val copyAction = object : AbstractAction("Copy") {
            override fun actionPerformed(e: java.awt.event.ActionEvent?) {
                val row = selected() ?: return
                copy(selectedPath() ?: table.selectedColumn.takeIf { it >= 0 }?.let { col ->
                    val i = table.convertColumnIndexToModel(col); row.fullCells[i] ?: row.cells[i]
                } ?: row.cells.joinToString("\t"))
            }
        }
        table.actionMap.put("go.copyObservation", copyAction)
        val menuMask = if (GraphicsEnvironment.isHeadless()) java.awt.event.KeyEvent.CTRL_DOWN_MASK else Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        table.inputMap.put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_C, menuMask), "go.copyObservation")
        table.addMouseListener(object : java.awt.event.MouseAdapter() {
            private fun popup(e: java.awt.event.MouseEvent) {
                if (!e.isPopupTrigger) return
                val r = table.rowAtPoint(e.point); val c = table.columnAtPoint(e.point)
                if (r < 0 || c < 0) return
                table.changeSelection(r, c, false, false)
                val row = selected() ?: return
                JPopupMenu().apply {
                    add(JMenuItem(copyAction))
                    add(JMenuItem("Copy row").apply { addActionListener { copy(row.cells.mapIndexed { i, value -> row.fullCells[i] ?: value }.joinToString("\t")) } })
                    row.detailPaths.forEach { (name, value) -> add(JMenuItem("Copy $name").apply { addActionListener { copy(value) } }) }
                    val extra = if (sourceFresh) rowActions?.invoke(row.identity).orEmpty() else emptyList()
                    if (extra.isNotEmpty()) addSeparator()
                    extra.forEach { (name, action) -> add(JMenuItem(name).apply { addActionListener { action() } }) }
                }.show(table, e.x, e.y)
            }
            override fun mousePressed(e: java.awt.event.MouseEvent) = popup(e)
            override fun mouseReleased(e: java.awt.event.MouseEvent) = popup(e)
        })
        add(scroll, BorderLayout.CENTER)
        if (details) add(detailPanel.apply {
            add(JBLabel("Selected entry"), BorderLayout.NORTH)
            add(goRowsScroll(detail), BorderLayout.CENTER)
        }, BorderLayout.SOUTH)
    }
    private fun selected() = table.selectedRow.takeIf { it >= 0 }?.let { rows.getOrNull(table.convertRowIndexToModel(it)) }
    private fun updateDetails() {
        val next = selected()?.selectedText().orEmpty()
        if (detail.text != next) { detail.text = next; detail.caretPosition = 0 }
        val visible = selected() != null && next.isNotBlank()
        if (detailPanel.isVisible != visible) { detailPanel.isVisible = visible; revalidate() }
    }
    /** Initial navigation from a resolution warning. Do not override a user selection. */
    fun showFirstDiagnostic() {
        if (selection != null || filter.text.isNotBlank()) return
        val index = rows.indexOfFirst { it.identity.kind == "diagnostic" }
        if (index < 0) return
        val view = table.convertRowIndexToView(index)
        if (view < 0) return
        table.changeSelection(view, 0, false, false)
        val selected = selection
        SwingUtilities.invokeLater {
            if (selection == selected && detailPanel.isShowing) detailPanel.scrollRectToVisible(Rectangle(detailPanel.size))
        }
    }
    fun selectedIdentity(): GoObservationKey? = selection
    private fun publish(next: List<GoObservationRow>) {
        val prior = selection
        publishing = true
        try {
            rows = next; model.changed()
            val index = goUniqueObservationIndex(rows, prior) { it.identity }
            val view = if (index >= 0) table.convertRowIndexToView(index) else -1
            if (view >= 0) table.setRowSelectionInterval(view, view) else table.clearSelection()
            count.text = "${rows.size} / ${source.size} entries"
        } finally { publishing = false }
        updateDetails(); selectionListeners.forEach { it(selected()?.identity) }; if (sourceFresh) publishedListeners.forEach { it() }
    }
    fun replace(next: List<GoObservationRow>, preserve: Boolean = true) {
        if (!preserve) selection = null
        source = next; sourceFresh = true; schedule()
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
        val failed = try { GoSettings.resetStoredLayer(current, project) }
        catch (e: IllegalArgumentException) { throw com.intellij.openapi.options.ConfigurationException(e.message ?: "Cannot reset stored settings") }
        completed = true; failure = null; resetLayer.isSelected = false; resetLayer.isEnabled = false
        explanation.text = "The selected layer was reset. Close and reopen Go settings to edit the current configuration." +
            if (failed > 0) " Reconciliation failed in $failed project(s); reopen those projects before using Go tools." else ""
    }
}
