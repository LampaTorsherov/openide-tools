package io.github.lampatorsherov.openide.tools.go

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import com.intellij.platform.lsp.api.LspClientManager
import java.awt.event.HierarchyEvent
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.AbstractTableModel

/** Each level edits only its own Advanced draft. Resolve inheritance without writing defaults. */
internal class GoGoplsAnalyzers(private val advanced: GoAdvancedJson, private val catalog: GoGoplsCatalog) :
    JPanel(BorderLayout(0, JBUI.scale(6))) {
    private val project = catalog.project
    private val focusReveal = GoFormFocusReveal(this) { true }
    override fun addNotify() { super.addNotify(); focusReveal.attach() }
    override fun removeNotify() { focusReveal.detach(); super.removeNotify() }
    private var disposed = false
    private var draft: GoAnalyzerDraft? = null
    private var current: String? = null
    private var severities = emptyMap<String, String>()
    private var ready = false
    private var application: GoAnalyzerDraft? = null
    private var rows = emptyList<GoAnalyzerRow>()
    private fun switch(value: Boolean) = if (value) "On" else "Off"
    private val sourceFilter = JComboBox(arrayOf("All") + GoAnalyzerSource.entries.map { it.label }).apply {
        getAccessibleContext().accessibleName = "Analyzer source"
    }
    private val stateFilter = JComboBox(GoAnalyzerState.entries.map { it.label }.toTypedArray()).apply {
        getAccessibleContext().accessibleName = "Analyzer state"
        toolTipText = "Overridden shows explicit individual rules at this level."
    }
    private val staticcheck = JComboBox(arrayOf(if (project == null) "Default" else "Inherit", "On", "Off")).apply {
        getAccessibleContext().accessibleName = "Staticcheck"
        toolTipText = if (project == null) "Default uses the subset selected by gopls." else "Inherit uses the application setting."
        isEnabled = false
    }
    private val explanation = GoComment()
    private val summary = GoComment().apply {
        getAccessibleContext().accessibleName = "Selected analyzer"
    }
    private val choices = linkedMapOf("Inherit" to null, "On" to true, "Off" to false)
    private val search = JBTextField().apply {
        emptyText.text = "Filter by analyzer name or description"
        getAccessibleContext().accessibleName = "Filter gopls analyzers"
    }
    private val count = JBLabel()
    private val filters = GoActionPanel()
    private val refresh = JButton("Refresh").apply {
        toolTipText = "Read api-json from the gopls executable selected in Tools"
        addActionListener { load(true) }
    }
    private val detail = JBTextArea(4, 24).apply {
        isEditable = false; lineWrap = true; wrapStyleWord = true
        border = JBUI.Borders.empty(4)
        getAccessibleContext().accessibleName = "Analyzer description"
        goObservationTraversalKeys(this)
    }
    private val model = object : AbstractTableModel() {
        private val headers = listOf("Analyzer", "Default", "Override", "Effective", "From", "Source")
        override fun getColumnCount() = headers.size
        override fun getColumnName(column: Int) = headers[column]
        override fun getRowCount() = rows.size
        override fun isCellEditable(row: Int, column: Int) = column == 2 && draft != null
        override fun getValueAt(row: Int, column: Int): String {
            val item = rows[row]
            return when (column) {
                0 -> item.rule.name
                1 -> switch(item.rule.default)
                2 -> choices.entries.single { it.value == item.override }.key
                3 -> switch(item.enabled)
                4 -> item.origin
                else -> item.rule.source.label
            }
        }
        override fun setValueAt(value: Any?, row: Int, column: Int) {
            if (column != 2 || value !is String || value !in choices || current != advanced.text || !catalog.ready()) return
            val rule = rows[row].rule
            val level = draft ?: return
            save(level.edit(rule.name, choices[value]))
            val updated = level.resolve(rule, application)
            rows = rows.toMutableList().apply { set(row, updated) }
            fireTableRowsUpdated(row, row)
            updateSelection()
            // JTable is still committing the editor here. Refilter after it detaches.
            if (stateFilter.selectedIndex != 0) SwingUtilities.invokeLater {
                if (!disposed && ready && draft === level && isShowing) filter()
            }
        }
    }
    private val table = object : JBTable(model) {
        override fun getScrollableTracksViewportWidth() = (parent?.width ?: 0) >= preferredSize.width
    }.apply {
        getAccessibleContext().accessibleName = "gopls analyzers"
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        tableHeader.reorderingAllowed = false
        fillsViewportHeight = true
        putClientProperty("terminateEditOnFocusLost", true)
        listOf(160, 70, 90, 80, 175, 115).forEachIndexed { index, width ->
            columnModel.getColumn(index).preferredWidth = JBUI.scale(width)
        }
        columnModel.getColumn(2).cellEditor = DefaultCellEditor(JComboBox(choices.keys.toTypedArray()))
        selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) updateSelection() }
    }

    private fun updateSelection() {
        val item = rows.getOrNull(table.selectedRow)
        val text = item?.summary().orEmpty()
        summary.text = text
        table.accessibleContext.accessibleDescription = text.ifEmpty { null }
        summary.revalidate()
        val rule = item?.rule
        val reported = rule?.let { severities[it.name] }
        val prefix = if (reported == null) "" else "Observed in this gopls session: $reported\n"
        val description = prefix + rule?.doc.orEmpty().trim()
        if (detail.text != description) { detail.text = description; detail.caretPosition = 0 }
    }

    init {
        border = JBUI.Borders.empty(8)
        filters.apply {
            fun field(title: String, combo: JComboBox<String>) {
                add(JPanel(BorderLayout(JBUI.scale(5), 0)).apply {
                    isOpaque = false
                    add(JBLabel(title).apply { labelFor = combo }, BorderLayout.WEST)
                    add(combo, BorderLayout.CENTER)
                })
            }
            field("Source", sourceFilter)
            field("State", stateFilter)
            field("Staticcheck", staticcheck)
        }
        add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                add(search, BorderLayout.CENTER)
                add(refresh, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            filters.add(count)
            add(filters, BorderLayout.CENTER)
            add(summary, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        sourceFilter.addActionListener { filter() }
        stateFilter.addActionListener { filter() }
        staticcheck.addActionListener {
            if (ready && catalog.ready() && staticcheck.isEnabled && current == advanced.text) {
                finishEdit()
                draft?.let { save(it.editStaticcheck(choices[staticcheck.selectedItem])) }
                filter()
            }
        }
        add(object : JBScrollPane(table) {
            // Reserve usable rows in a short high-DPI dialog. The outer form can then
            // scroll to the description instead of collapsing the table to zero.
            override fun getPreferredSize() = Dimension(JBUI.scale(260),
                table.tableHeader.preferredSize.height + 4 * table.rowHeight + insets.top + insets.bottom +
                    if (width < table.preferredSize.width) horizontalScrollBar.preferredSize.height else 0)
        }, BorderLayout.CENTER)
        add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JBScrollPane(detail), BorderLayout.CENTER)
            add(explanation, BorderLayout.SOUTH)
        }, BorderLayout.SOUTH)
        search.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = filter()
            override fun removeUpdate(e: DocumentEvent) = filter()
            override fun changedUpdate(e: DocumentEvent) = filter()
        })
        addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (isShowing) load(false) else cancel()
            }
        }
    }

    // JViewport expands an ordinary panel to the available space above this minimum.
    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply {
        width = maxOf(filters.minimumSize.width, refresh.preferredSize.width + JBUI.scale(100)) +
            this@GoGoplsAnalyzers.insets.left + this@GoGoplsAnalyzers.insets.right
    }

    private fun save(next: String) {
        if (current == next) return
        current = next
        advanced.replaceDraft(next)
    }

    private fun filter() {
        if (!ready) return
        val level = draft ?: return
        val all = catalog.schema()?.analyzers ?: return
        table.cellEditor?.stopCellEditing()
        val selected = rows.getOrNull(table.selectedRow)?.rule?.name
        val query = search.text.trim()
        val source = GoAnalyzerSource.entries.firstOrNull { it.label == sourceFilter.selectedItem }
        val state = GoAnalyzerState.entries[stateFilter.selectedIndex]
        rows = all.map { level.resolve(it, application) }.filter { it.matches(query, source, state) }
        val group = when {
            !staticcheck.isEnabled -> "unavailable"
            level.staticcheck != null -> switch(requireNotNull(level.staticcheck))
            application?.staticcheck != null -> switch(requireNotNull(application?.staticcheck)) + " (application)"
            else -> "server defaults"
        }
        explanation.text = "Staticcheck: $group. Individual overrides take precedence. " +
            if (project == null) "Project overrides are shown in Go Project Structure." else "Changes apply only to this project."
        count.text = if (rows.size == all.size) "${all.size} analyzers" else "${rows.size} / ${all.size}"
        table.emptyText.text = "No matching analyzers"
        model.fireTableDataChanged()
        if (rows.isNotEmpty()) {
            val index = rows.indexOfFirst { it.rule.name == selected }.coerceAtLeast(0)
            table.setRowSelectionInterval(index, index)
            table.scrollRectToVisible(table.getCellRect(index, 0, true))
        } else updateSelection()
    }

    private fun message(text: String) {
        ready = false
        staticcheck.isEnabled = false
        explanation.text = ""
        table.cellEditor?.cancelCellEditing()
        count.text = ""; rows = emptyList()
        updateSelection()
        table.emptyText.text = text
        model.fireTableDataChanged()
    }

    private fun cancel() {
        catalog.cancel(this)
        refresh.isEnabled = true
    }

    fun reset() {
        cancel()
        ready = false
        table.cellEditor?.cancelCellEditing()
        draft = null; current = null; application = null
        sourceFilter.selectedIndex = 0; stateFilter.selectedIndex = 0
        search.text = ""
        if (isShowing) load(false)
    }

    private fun load(force: Boolean) {
        if (disposed) return
        cancel()
        val inherited = project?.let { GoSettings.get("advanced") }
        fun parse(text: String, local: Boolean) = runCatching { GoAnalyzerDraft(text).also { GoSettings.semanticObject(text, local) } }.getOrNull()
        application = inherited?.let { parse(it, false) }
        if (inherited != null && application == null) {
            message("Check application settings in Go → Advanced.")
            return
        }
        val raw = advanced.text
        if (current != raw) {
            draft = parse(raw, project != null)
            current = raw
        }
        if (draft == null) {
            message(if (project == null) "Check analyses and staticcheck in Advanced." else "Check gopls JSON in Environment.")
            return
        }
        message("Loading gopls analyzers…")
        refresh.isEnabled = false
        catalog.load(this, force) { error ->
            refresh.isEnabled = true
            when {
                error != null -> message(error)
                advanced.text != raw || project?.let { GoSettings.get("advanced") } != inherited -> load(false)
                else -> {
                    severities = project?.let { owner ->
                        val client = LspClientManager.getInstance(owner).getClients(GoLspIntegrationProvider::class.java).singleOrNull()
                        (client?.descriptor as? GoLspDescriptor)?.analyzerSeverities()
                    }.orEmpty()
                    staticcheck.selectedIndex = when (draft?.staticcheck) { true -> 1; false -> 2; null -> 0 }
                    staticcheck.isEnabled = catalog.schema()?.options?.get("staticcheck")?.type == "bool"
                    ready = true
                    filter()
                }
            }
        }
    }

    fun finishEdit() { table.cellEditor?.stopCellEditing() }
    fun dispose() { disposed = true; cancel(); draft = null }
}
