package io.github.lampatorsherov.openide.tools.go

import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.progress.ProcessCanceledException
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

internal const val GO_PROFILES = "Go Profiles"

class GoProfileWindow : ToolWindowFactory, DumbAware {
    override fun shouldBeAvailable(project: Project) = false
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) = Unit
}

internal fun showGoProfile(project: Project, title: String, result: GoPprof, saved: Boolean = true) {
    if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
    val window = ToolWindowManager.getInstance(project).getToolWindow(GO_PROFILES) ?: return
    val table = JBTable(object : AbstractTableModel() {
        override fun getColumnCount() = 3
        override fun getRowCount() = result.metrics.size
        override fun getColumnName(column: Int) = listOf("Sample type", "Total", "Unit")[column]
        override fun getColumnClass(columnIndex: Int) = if (columnIndex == 1) Long::class.javaObjectType else String::class.java
        override fun getValueAt(row: Int, column: Int): Any {
            val metric = result.metrics[row]
            return when (column) {
                0 -> metric.name
                1 -> metric.total
                else -> metric.unit
            }
        }
    })
    // Profile strings are data, never Swing HTML.
    table.setDefaultRenderer(String::class.java, object : javax.swing.table.DefaultTableCellRenderer() {
        init { putClientProperty("html.disable", true) }
    })
    val summary = if (result.samples.isEmpty()) "No samples recorded. Try a longer run or check for contention."
        else "${result.samples.size} sample records    ·    ${result.functions.size} functions    ·    ${result.locations.size} locations"
    table.name = "Go profile totals"
    val totals = JPanel(BorderLayout()).apply {
        add(JBLabel(summary), BorderLayout.NORTH)
        add(JBScrollPane(table), BorderLayout.CENTER)
    }
    val save = JButton("Save pprof…").apply {
        addActionListener {
            if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return@addActionListener
            val descriptor = FileSaverDescriptor("Save Go Profile", "Choose a new file", "pprof")
            val target = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
                .save("profile.pprof")?.file?.toPath() ?: return@addActionListener
            object : Task.Backgroundable(project, "Save Go Profile", false) {
                override fun run(indicator: ProgressIndicator) {
                    if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
                    exportGoProfile(target, result)
                    LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target)
                }
                override fun onThrowable(error: Throwable) {
                    if (!project.isDisposed) Messages.showErrorDialog(project, "Choose a new writable file. Existing files are preserved.", "Save Go Profile")
                }
            }.queue()
        }
    }
    val pane = GoProfileBrowser(project, result, totals, save)
    val content = ContentFactory.getInstance().createContent(pane, title.replace('<', '‹').take(120), false)
    content.setDisposer(pane)
    content.isCloseable = true
    window.setAvailable(true, null)
    window.contentManager.addContent(content)
    window.contentManager.setSelectedContent(content)
    window.show()
    if (!saved) Messages.showWarningDialog(project,
        "History is full or unavailable. Use Save pprof before closing this tab. Manage copies in Run → Go Profile History.",
        "Go Profile Not Saved")
}

internal fun importGoProfile(project: Project, file: Path) {
    object : Task.Backgroundable(project, "Import Go pprof Profile", true) {
        private var result: GoPprof? = null
        private var saved = false
        override fun run(indicator: ProgressIndicator) {
            fun checkpoint() {
                indicator.checkCanceled()
                if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) throw ProcessCanceledException()
            }
            val data = GoPprof.read(file, ::checkpoint)
            saved = rememberGoProfile(project, file.fileName.toString(), data, ::checkpoint)
            result = data
        }
        override fun onSuccess() {
            result?.let { showGoProfile(project, file.fileName.toString(), it, saved) }
        }
        override fun onThrowable(error: Throwable) {
            if (!project.isDisposed) Messages.showErrorDialog(project,
                "Cannot read this profile. Choose a valid binary pprof file, raw or gzip (32 MiB input, 64 MiB decoded).",
                "Import Go pprof Profile")
        }
    }.queue()
}

class GoImportProfile : DumbAwareAction("Import Go pprof Profile…", null, AllIcons.Actions.MenuOpen) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible = project != null && isLocalProject(project) &&
            isDedicatedGoProject(project) && TrustedProjects.isProjectTrusted(project)
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val descriptor = FileChooserDescriptor(true, false, false, false, false, false).withTitle("Import Go pprof Profile")
        val file = FileChooser.chooseFile(descriptor, project, null) ?: return
        if (file.isInLocalFileSystem) importGoProfile(project, file.toNioPath())
    }
}
