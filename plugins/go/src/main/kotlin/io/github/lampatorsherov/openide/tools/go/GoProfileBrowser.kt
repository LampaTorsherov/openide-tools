package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Component
import java.awt.event.ActionEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.text.NumberFormat
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicLong
import javax.swing.*
import javax.swing.event.TreeModelListener
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.tree.DefaultTreeCellRenderer
import javax.swing.tree.TreeModel
import javax.swing.tree.TreePath

private class GoProfileTreeModel(private val analysis: GoProfileAnalysis, check: () -> Unit) : TreeModel {
    private val children = hashMapOf<GoProfileCost, List<GoProfileCost>>()
    private fun items(node: Any) = children[node as GoProfileCost].orEmpty()
    init {
        val pending = ArrayDeque<GoProfileCost>()
        pending.add(analysis.root)
        var visited = 0
        while (pending.isNotEmpty()) {
            if (++visited % 512 == 0) check()
            val node = pending.removeLast()
            if (node.children.isEmpty()) continue
            val order = node.children.values.sortedByDescending { it.mass }
            children[node] = order
            pending.addAll(order)
        }
    }
    override fun getRoot() = analysis.root
    override fun getChild(parent: Any, index: Int) = items(parent)[index]
    override fun getChildCount(parent: Any) = items(parent).size
    override fun getIndexOfChild(parent: Any, child: Any) = items(parent).indexOf(child)
    override fun isLeaf(node: Any) = items(node).isEmpty()
    override fun addTreeModelListener(l: TreeModelListener) = Unit
    override fun removeTreeModelListener(l: TreeModelListener) = Unit
    override fun valueForPathChanged(path: TreePath, value: Any) = Unit
}

private class GoHotTableModel(val analysis: GoProfileAnalysis) : AbstractTableModel() {
    private val columns = listOf("Function", "Flat", "Flat %", "Cum", "Cum %", "Source")
    override fun getColumnName(column: Int) = columns[column]
    override fun getColumnCount() = columns.size
    override fun getRowCount() = analysis.hot.size
    override fun getColumnClass(columnIndex: Int): Class<*> = when (columnIndex) {
        1, 3 -> Long::class.javaObjectType
        2, 4 -> Double::class.javaObjectType
        else -> String::class.java
    }
    override fun getValueAt(row: Int, column: Int): Any {
        val cost = analysis.hot[row]
        return when (column) {
            0 -> cost.name
            1 -> cost.flat
            2 -> cost.flat * 100.0 / analysis.root.mass
            3 -> cost.cumulative
            4 -> cost.cumulative * 100.0 / analysis.root.mass
            else -> cost.site?.let { "${it.file.substringAfterLast('/').substringAfterLast('\\')}:${it.line}" } ?: ""
        }
    }
}

internal class GoProfileBrowser(
    private val project: Project, private val profile: GoPprof, summary: JComponent, save: JButton
) : JPanel(BorderLayout(0, JBUI.scale(4))), Disposable {
    private val generation = AtomicLong()
    private val app = ApplicationManager.getApplication()
    private val number = NumberFormat.getIntegerInstance()
    private val views = arrayOf("Hot Spots", "Call Tree", "Flame Graph", "Summary")
    private val selector = JComboBox(views)
    private val cardLayout = CardLayout()
    private val cards = JPanel(cardLayout)
    private val pages = Array(3) { JPanel(BorderLayout()) }
    private val zoom = JPanel(BorderLayout())
    private val metric = JComboBox(profile.metrics.map { "${it.name}  ·  ${it.unit}".replace('<', '‹').take(100) }.toTypedArray())
    private val total = JBLabel()
    private val status = JBLabel()
    private val open = JButton("Go to Source")
    private var selected: GoProfileCost? = null
    private var activeRow: (() -> GoProfileCost?)? = null
    private var navigation = 0L
    @Volatile private var closed = false

    init {
        border = JBUI.Borders.empty(2, 5)
        name = "Go profile browser"
        metric.name = "Go profile metric"
        metric.accessibleContext.accessibleName = metric.name
        metric.selectedIndex = profile.metrics.indexOfFirst { it.name == profile.defaultMetric }.coerceAtLeast(0)
        metric.addActionListener { rebuild() }
        total.putClientProperty("html.disable", true)
        status.putClientProperty("html.disable", true)
        open.addActionListener { navigate() }
        // A short bottom tool window at 200% must still leave room for the data.
        selector.name = "Go profile views"
        selector.accessibleContext.accessibleName = selector.name
        metric.prototypeDisplayValue = "alloc_objects  ·  count"
        fun controls(first: JComponent, second: JComponent) = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            add(first, BorderLayout.WEST)
            add(second, BorderLayout.CENTER)
        }
        add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            add(controls(selector, metric), BorderLayout.WEST)
            add(total, BorderLayout.CENTER)
            add(controls(open, save), BorderLayout.EAST)
        }, BorderLayout.NORTH)
        pages.forEachIndexed { index, page -> cards.add(page, views[index]) }
        cards.add(summary, views.last())
        selector.addActionListener {
            cardLayout.show(cards, views[selector.selectedIndex])
            select(activeRow?.invoke())
        }
        add(cards, BorderLayout.CENTER)
        add(JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            add(status, BorderLayout.CENTER)
            add(zoom, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
        rebuild()
    }

    override fun dispose() {
        closed = true
        generation.incrementAndGet()
    }

    private fun current(version: Long) = !closed && generation.get() == version && !project.isDisposed

    private fun message(text: String) {
        zoom.removeAll()
        pages.forEach { replace(it, JBLabel(text, SwingConstants.CENTER)) }
    }

    private fun replace(panel: JPanel, content: JComponent) {
        panel.removeAll()
        panel.add(content, BorderLayout.CENTER)
        panel.revalidate()
        panel.repaint()
    }

    private fun rebuild() {
        val version = generation.incrementAndGet()
        val index = metric.selectedIndex
        val choice = profile.metrics[index]
        total.text = "Total  ${number.format(choice.total)} ${choice.unit}     ·     ${number.format(profile.samples.size)} sample records"
        activeRow = null
        select(null)
        message("Computing call paths…")
        app.executeOnPooledThread {
            fun checkpoint() { if (!current(version)) throw CancellationException() }
            try {
                val analysis = GoProfileAnalysis.build(profile, index, ::checkpoint)
                val rows = goFlameRows(analysis.root, ::checkpoint)
                val treeModel = GoProfileTreeModel(analysis, ::checkpoint)
                app.invokeLater {
                    if (current(version)) {
                        if (rows.isEmpty()) message("No nonzero samples for this metric")
                        else installViews(analysis, rows, treeModel)
                    }
                }
            } catch (_: CancellationException) {
                // A newer metric or closing the result tab supersedes this work.
            } catch (_: ArithmeticException) {
                app.invokeLater { if (current(version)) message("Cost overflow. Choose another metric.") }
            } catch (_: IllegalArgumentException) {
                app.invokeLater { if (current(version)) message("Profile exceeds the call path display limits.") }
            }
        }
    }

    private fun select(cost: GoProfileCost?) {
        navigation++
        selected = cost
        zoom.isVisible = selector.selectedIndex == 2 && activeRow != null
        open.isEnabled = cost?.site != null
        status.text = when {
            selector.selectedIndex == 3 -> "Recorded sample totals"
            cost == null -> "Flat is time or weight in this function. Cum includes callees."
            else -> "Flat ${number.format(cost.flat)}    Cum ${number.format(cost.cumulative)}    ·    " +
                (if (selector.selectedIndex == 2) profile.metrics[metric.selectedIndex].unit + "    ·    " + cost.name + "    ·    " else "") +
                (cost.site?.let { "${it.file.takeLast(250)}:${it.line}" } ?: "No unique source location")
        }
        status.toolTipText = status.text.takeIf { selector.selectedIndex == 2 && cost != null }
    }

    private fun installViews(analysis: GoProfileAnalysis, rows: List<List<GoFlameBar>>, model: GoProfileTreeModel) {
        val table = JBTable(GoHotTableModel(analysis))
        table.name = "Go Hot Spots"
        table.autoCreateRowSorter = true
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        table.setDefaultRenderer(String::class.java, object : DefaultTableCellRenderer() {
            init { putClientProperty("html.disable", true) }
        })
        table.setDefaultRenderer(Double::class.javaObjectType, object : DefaultTableCellRenderer() {
            init { horizontalAlignment = SwingConstants.RIGHT }
            override fun setValue(value: Any?) { text = "%.2f%%".format(value) }
        })
        table.setDefaultRenderer(Long::class.javaObjectType, object : DefaultTableCellRenderer() {
            init { horizontalAlignment = SwingConstants.RIGHT }
            override fun setValue(value: Any?) { text = number.format(value) }
        })
        listOf(360, 110, 82, 110, 82, 180).forEachIndexed { column, size ->
            table.columnModel.getColumn(column).preferredWidth = JBUI.scale(size)
        }
        fun hotSelection() = table.selectedRow.takeIf { it >= 0 }?.let { analysis.hot[table.convertRowIndexToModel(it)] }
        table.selectionModel.addListSelectionListener { if (selector.selectedIndex == 0) select(hotSelection()) }
        table.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && table.rowAtPoint(e.point) >= 0) navigate()
            }
        })
        val tree = Tree(model)
        tree.name = "Go Call Tree"
        tree.cellRenderer = object : DefaultTreeCellRenderer() {
            init { putClientProperty("html.disable", true) }
            override fun getTreeCellRendererComponent(t: JTree, value: Any, selected: Boolean, expanded: Boolean,
                leaf: Boolean, row: Int, focused: Boolean): Component {
                val cost = value as GoProfileCost
                val label = "${cost.name}     Cum ${number.format(cost.cumulative)}     Flat ${number.format(cost.flat)}"
                return super.getTreeCellRendererComponent(t, label, selected, expanded, leaf, row, focused)
            }
        }
        tree.addTreeSelectionListener { if (selector.selectedIndex == 1) select(tree.lastSelectedPathComponent as? GoProfileCost) }
        tree.expandRow(0)
        for (view in listOf<JComponent>(tree, table)) {
            view.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "openGoProfileSource")
            view.actionMap.put("openGoProfileSource", object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent) = navigate()
            })
        }
        val flame = GoProfileFlame(rows, analysis, ::select, ::navigate)
        replace(pages[0], JBScrollPane(table))
        replace(pages[1], JBScrollPane(tree))
        replace(pages[2], JBScrollPane(flame))
        replace(zoom, flame.controls())
        activeRow = {
            when (selector.selectedIndex) {
                0 -> hotSelection()
                1 -> tree.lastSelectedPathComponent as? GoProfileCost
                2 -> flame.selectedCost()
                else -> null
            }
        }
        if (analysis.signed) total.text += "    ·    % of absolute weight"
        table.setRowSelectionInterval(0, 0)
        select(activeRow?.invoke())
    }

    private fun navigate() {
        val site = selected?.site ?: return
        if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
        val version = generation.get()
        val request = ++navigation
        navigateGoProfileSource(project, site, profile.origin?.recordedMillis ?: (profile.timeNanos / 1_000_000L), status, { current(version) }, { request == navigation })
    }
}

/** Shared with Go Trace. Only the EDT reads the current Swing selection. */
internal fun navigateGoProfileSource(project: Project, site: GoProfileSite, cutoff: Long, status: JBLabel,
                                     current: () -> Boolean, selected: () -> Boolean) {
    if (site.line < 1 || !current() || !TrustedProjects.isProjectTrusted(project)) return
    val app = ApplicationManager.getApplication()
    val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: run {
        status.text = "Source unavailable in the current Go project"
        return
    }
    val snapshot = sync.snapshot
    status.text = "Checking source…"
    app.executeOnPooledThread {
        var reason = "Source unavailable or ambiguous in the current Go project"
        val path = goProfileSource(snapshot, site.file)
        val target = try {
            if (path == null || !current()) null else {
                val file = LocalFileSystem.getInstance().findFileByNioFile(path)
                reason = "Source was edited, is unavailable or no longer contains this line"
                if (file == null || !file.isValid || file.length > 16L * 1024 * 1024 ||
                    !Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
                    path.toRealPath() != path ||
                    cutoff > 0 && Files.getLastModifiedTime(path).toMillis() > cutoff) null
                else ReadAction.computeBlocking<GoCoverageSourceStamp?, RuntimeException> {
                    val stamp = GoCoverageSourceStamp(file, file.modificationStamp)
                    val document = FileDocumentManager.getInstance().getDocument(file)
                    stamp.takeIf { document != null && site.line <= document.lineCount && stamp.current(path) }
                }
            }
        } catch (_: java.io.IOException) { null }
        app.invokeLater {
            if (current() && selected() && TrustedProjects.isProjectTrusted(project)) {
                if (target == null || path == null || !target.file.isValid || sync.snapshot !== snapshot ||
                    !sync.packagesCurrent() || !target.current(path)) status.text = reason
                else {
                    status.text = "${site.file.takeLast(250)}:${site.line}    ·    Source revision unverified"
                    OpenFileDescriptor(project, target.file, site.line - 1, 0).navigate(true)
                }
            }
        }
    }
}
