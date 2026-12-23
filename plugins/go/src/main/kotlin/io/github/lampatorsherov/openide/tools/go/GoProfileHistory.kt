package io.github.lampatorsherov.openide.tools.go

import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.CancellationException
import javax.swing.*
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

internal fun goProfileStore(project: Project) = GoProfileStore(
    PathManager.getSystemDir().resolve("go-tools").resolve("profiles").resolve(project.locationHash))

internal fun rememberGoProfile(project: Project, title: String, result: GoPprof, check: () -> Unit): Boolean {
    try {
        goProfileStore(project).save(title, result, check)
        return true
    } catch (e: ProcessCanceledException) { throw e }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { return false }
}

class GoProfileHistoryAction : DumbAwareAction("Go Profile History", null, AllIcons.Actions.Profile) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible = project != null && isLocalProject(project) &&
            isDedicatedGoProject(project) && TrustedProjects.isProjectTrusted(project)
    }

    override fun actionPerformed(e: AnActionEvent) { e.project?.let { showGoProfileHistory(it) } }
}

internal fun showGoProfileHistory(project: Project) {
    if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
    val window = ToolWindowManager.getInstance(project).getToolWindow(GO_PROFILES) ?: return
    val manager = window.contentManager
    val content = manager.contents.firstOrNull { it.component is GoProfileHistory } ?: run {
        val history = GoProfileHistory(project)
        ContentFactory.getInstance().createContent(history, "History", false).apply {
            isCloseable = true
            setDisposer(history)
            window.setAvailable(true, null)
            manager.addContent(this)
        }
    }
    manager.setSelectedContent(content)
    window.show()
    (content.component as GoProfileHistory).refresh()
}

private class GoProfileHistory(private val project: Project) : JPanel(BorderLayout()), Disposable {
    private val info = JBLabel()
    private val controls = JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(3), 0))
    private val table = JBTable()
    private var entries = emptyList<GoProfileEntry>()
    private var baseline: GoProfileEntry? = null
    @Volatile private var generation = 0L

    init {
        name = "Go profile history"
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        table.setDefaultRenderer(String::class.java, object : DefaultTableCellRenderer() {
            init { putClientProperty("html.disable", true) }
        })
        info.putClientProperty("html.disable", true)
        border = JBUI.Borders.empty(3)
        add(controls, BorderLayout.NORTH)
        add(JBScrollPane(table), BorderLayout.CENTER)
        add(info, BorderLayout.SOUTH)
    }

    override fun dispose() { generation++ }

    private fun button(label: String, action: () -> Unit) {
        controls.add(JButton(label).apply { addActionListener { action() } })
    }

    private fun task(label: String, work: GoProfileStore.(() -> Unit) -> (() -> Unit)) {
        val token = ++generation
        fun current() = token == generation && !project.isDisposed && TrustedProjects.isProjectTrusted(project)
        if (!current()) return
        info.text = "$label…"
        object : Task.Backgroundable(project, label, true) {
            private var publish: (() -> Unit)? = null
            override fun run(indicator: ProgressIndicator) {
                fun checkpoint() {
                    indicator.checkCanceled()
                    if (!current()) throw ProcessCanceledException()
                }
                checkpoint()
                publish = goProfileStore(project).work(::checkpoint)
            }
            override fun onSuccess() { if (current()) publish?.invoke() }
            override fun onCancel() { if (current()) info.text = "Canceled" }
            override fun onThrowable(error: Throwable) {
                if (current()) info.text = when (error) {
                    is ArithmeticException -> "Cost overflow. Choose another metric."
                    is java.nio.file.FileAlreadyExistsException -> "Choose a new file. Existing files are preserved."
                    else -> "Cannot complete the operation. Check the file or profile limits and refresh history."
                }
            }
        }.queue()
    }

    fun refresh() = task("Load profile history") {
        val results = list()
        return@task { history(results) }
    }

    private fun selected(): GoProfileEntry? = table.selectedRow.takeIf { it >= 0 }?.let {
        entries.getOrNull(table.convertRowIndexToModel(it))
    }

    private fun history(results: List<GoProfileEntry>) {
        entries = results
        if (baseline !in results) baseline = null
        controls.removeAll()
        table.name = "Go profile records"
        table.autoCreateRowSorter = false
        table.rowSorter = null
        val dates = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        table.model = object : AbstractTableModel() {
            private val labels = listOf("Profile", "Saved", "Bytes")
            override fun getColumnName(column: Int) = labels[column]
            override fun getColumnCount() = labels.size
            override fun getRowCount() = results.size
            override fun getValueAt(row: Int, column: Int): Any = results[row].let {
                when (column) { 0 -> it.title; 1 -> dates.format(Date(it.saved)); else -> it.size }
            }
        }
        if (results.isNotEmpty()) table.setRowSelectionInterval(0, 0)
        fun status() {
            info.text = baseline?.let { "Baseline · ${it.title} · ${dates.format(Date(it.saved))}    Select another profile to compare." }
                ?: "${entries.size}/32 profiles    ·    ${entries.sumOf { it.size } / 1024} KiB of 128 MiB    ·    Only IDE copies are managed here."
        }
        button("Open") {
            val item = selected() ?: return@button
            task("Open profile") { check ->
                val data = read(item.id, check)
                return@task { status(); showGoProfile(project, item.title, data) }
            }
        }
        button("Set baseline") { baseline = selected(); status() }
        button("Compare") {
            val a = baseline
            val b = selected()
            if (a == null || b == null || a == b) info.text = "Set a baseline and select a different profile."
            else compare(a, b, null)
        }
        button("Export") {
            val item = selected() ?: return@button
            val descriptor = FileSaverDescriptor("Export Go Profile", "Choose a new file", "pprof")
            val file = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
                .save("profile.pprof")?.file?.toPath() ?: return@button
            task("Export profile") { check ->
                val data = read(item.id, check)
                check()
                exportGoProfile(file, data)
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file)
                return@task { info.text = "Exported ${file.fileName}" }
            }
        }
        button("Delete") {
            val item = selected() ?: return@button
            if (Messages.showYesNoDialog(project, "Delete this profile from history? Open tabs and original files are preserved.",
                    "Delete Go Profile", Messages.getWarningIcon()) != Messages.YES) return@button
            task("Delete profile") { check ->
                check()
                delete(item.id)
                val updated = list()
                return@task { history(updated) }
            }
        }
        button("Refresh") { refresh() }
        status()
        revalidate()
        repaint()
    }

    private fun compare(a: GoProfileEntry, b: GoProfileEntry, requested: GoProfilePair?) {
        task("Compare profiles") { check ->
            val old = read(a.id, check)
            val new = read(b.id, check)
            val metrics = compatibleGoMetrics(old, new)
            val metric = requested ?: metrics.firstOrNull { it.name == new.defaultMetric } ?: metrics.firstOrNull()
            if (metric == null) return@task { info.text = "No unambiguous sample type and unit in common." }
            val rows = compareGoProfiles(old, new, metric, check)
            return@task {
                controls.removeAll()
                button("History") { refresh() }
                val choice = JComboBox(metrics.toTypedArray())
                choice.selectedItem = metric
                choice.accessibleContext.accessibleName = "Comparison metric"
                choice.addActionListener {
                    // A canceled or failed query must never label the old values with a new unit.
                    table.model = javax.swing.table.DefaultTableModel()
                    compare(a, b, choice.selectedItem as GoProfilePair)
                }
                controls.add(choice)
                controls.add(JBLabel("Δ = current − baseline"))
                table.name = "Go profile comparison"
                table.model = object : AbstractTableModel() {
                    private val labels = listOf("Function", "Base flat", "Flat", "Δ flat", "Base cum", "Cum", "Δ cum")
                    override fun getColumnName(column: Int) = labels[column]
                    override fun getColumnCount() = labels.size
                    override fun getRowCount() = rows.size
                    override fun getColumnClass(column: Int) = if (column == 0) String::class.java else Long::class.javaObjectType
                    override fun getValueAt(row: Int, column: Int): Any = rows[row].let {
                        when (column) {
                            0 -> it.name
                            1 -> it.oldFlat
                            2 -> it.newFlat
                            3 -> it.flat
                            4 -> it.oldCum
                            5 -> it.newCum
                            else -> it.cumulative
                        }
                    }
                }
                table.autoCreateRowSorter = true
                table.columnModel.getColumn(0).preferredWidth = JBUI.scale(270)
                val header = table.tableHeader
                for (column in 1 until table.columnCount) {
                    val width = header.getFontMetrics(header.font).stringWidth(table.getColumnName(column))
                    table.columnModel.getColumn(column).minWidth = width + JBUI.scale(16)
                }
                val time = DateFormat.getTimeInstance(DateFormat.MEDIUM)
                fun caption(entry: GoProfileEntry) = "${entry.title} (${time.format(Date(entry.saved))})"
                info.text = "Baseline · ${caption(a)}    Current · ${caption(b)}    Raw values, no time normalization"
                revalidate()
                repaint()
            }
        }
    }
}
