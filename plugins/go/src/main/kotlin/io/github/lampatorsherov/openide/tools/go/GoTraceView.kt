package io.github.lampatorsherov.openide.tools.go

import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.table.JBTable
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.table.AbstractTableModel

internal const val GO_TRACE = "Go Trace"

class GoTraceWindow : ToolWindowFactory, DumbAware {
    override fun shouldBeAvailable(project: Project) = false
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) = Unit
}

internal fun traceAllowed(project: Project) = !project.isDisposed && TrustedProjects.isProjectTrusted(project)

internal fun traceSdk(project: Project, check: () -> Unit) =
    try { GoToolchain.invocation(GoSettings.projectConfiguration(project), checkCanceled = check) }
    catch (_: GoSdkRootConflictException) { null }

internal fun showGoTrace(project: Project, title: String, result: GoTrace, saved: Boolean = true) {
    if (!traceAllowed(project)) return
    val window = ToolWindowManager.getInstance(project).getToolWindow(GO_TRACE) ?: return
    val summary = JBLabel(result.summary + "    ·    " + result.bytes.size + " bytes")
    val save = JButton("Save trace…").apply {
        addActionListener {
            if (!traceAllowed(project)) return@addActionListener
            val descriptor = FileSaverDescriptor("Save Go Trace", "Choose a new file", "trace")
            val target = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
                .save("execution.trace")?.file?.toPath() ?: return@addActionListener
            object : Task.Backgroundable(project, "Save Go Trace", false) {
                override fun run(indicator: ProgressIndicator) {
                    if (!traceAllowed(project)) return
                    result.save(target)
                    LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target)
                }
                override fun onThrowable(error: Throwable) {
                    if (!project.isDisposed) Messages.showErrorDialog(project, "Choose a new writable file. Existing files are preserved.", "Save Go Trace")
                }
            }.queue()
        }
    }
    val pane = if (result.problem == null) {
        val totals = JPanel(BorderLayout()).apply {
            add(summary, BorderLayout.NORTH)
            val table = JBTable(object : AbstractTableModel() {
                override fun getColumnCount() = 2
                override fun getRowCount() = result.counts.size
                override fun getColumnName(column: Int) = if (column == 0) "Event" else "Count"
                override fun getColumnClass(columnIndex: Int) = if (columnIndex == 1) Int::class.javaObjectType else String::class.java
                override fun getValueAt(row: Int, column: Int): Any =
                    if (column == 0) result.counts[row].first else result.counts[row].second
            })
            table.name = "Go trace events"
            add(JBScrollPane(table), BorderLayout.CENTER)
        }
        GoTraceBrowser(project, title, result, totals, save)
    } else {
        JPanel(BorderLayout()).apply {
            add(summary, BorderLayout.NORTH)
            add(save, BorderLayout.EAST)
            add(JBLabel("No event data available. Save the original bytes before closing this tab."), BorderLayout.CENTER)
        }
    }
    val content = ContentFactory.getInstance().createContent(pane, result.id.toString().take(8) + " · " + title.replace('<', '‹').take(120), false)
    if (pane is GoTraceBrowser) content.setDisposer(pane)
    content.isCloseable = true
    window.setAvailable(true, null)
    window.contentManager.addContent(content)
    window.contentManager.setSelectedContent(content)
    window.show()
    if (!saved && result.problem == null) Messages.showWarningDialog(project,
        "History is full or unavailable. Use Save trace before closing this tab. Manage copies in Run → Go Trace History.",
        "Go Trace Not Saved")
}

internal fun importGoTrace(project: Project, file: Path) {
    object : GoRecordingTask(project, "Import Go Trace") {
        private var result: GoTrace? = null
        private var saved = false
        override fun collect(check: () -> Unit) {
            val sdk = traceSdk(project, check)
            val cwd = project.basePath?.let { Path.of(it) } ?: file.toAbsolutePath().parent
            val data = GoTrace.read(file, sdk, cwd, check)
            check()
            saved = rememberGoTrace(project, file.fileName.toString(), data, check)
            result = data
        }
        override fun onSuccess() {
            if (active()) result?.let { showGoTrace(project, file.fileName.toString(), it, saved) }
        }
        override fun onThrowable(error: Throwable) {
            if (active()) Messages.showErrorDialog(project,
                "Cannot read this trace. Choose a regular local file up to 16 MiB.", "Import Go Trace")
        }
    }.queue()
}

class GoImportTrace : DumbAwareAction("Import Go Trace…", null, AllIcons.Actions.MenuOpen) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible = project != null && isLocalProject(project) &&
            isDedicatedGoProject(project) && traceAllowed(project)
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val descriptor = FileChooserDescriptor(true, false, false, false, false, false).withTitle("Import Go Trace")
        val file = FileChooser.chooseFile(descriptor, project, null) ?: return
        if (file.isInLocalFileSystem) importGoTrace(project, file.toNioPath())
    }
}
