package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.*
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

internal const val GO_OPT = "Go Optimizations"

class GoOptimizationWindow : ToolWindowFactory {
    override fun shouldBeAvailable(project: Project) = false
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) = Unit
}

class GoOptimizeAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    private fun selected(e: AnActionEvent): VirtualFile? {
        val project = e.project ?: return null
        if (!traceAllowed(project) || !isLocalProject(project) || !isDedicatedGoProject(project)) return null
        if (e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.size?.let { it != 1 } == true) return null
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return null
        return file.takeIf { it.isValid && it.isInLocalFileSystem && (it.isDirectory || isGoTextMateSource(it)) &&
            ProjectFileIndex.getInstance(project).isInContent(it) }
    }
    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = selected(e) != null }
    override fun actionPerformed(e: AnActionEvent) {
        val file = selected(e) ?: return
        val project = e.project ?: return
        val directory = (if (file.isDirectory) file else file.parent)?.goCoveragePath() ?: return
        val window = ToolWindowManager.getInstance(project).getToolWindow(GO_OPT) ?: return
        val pane = GoOptimizationView(project, directory, file.name.takeUnless { file.isDirectory })
        val title = goDisplayText(directory.fileName.toString()).replace('<', '‹')
        val content = ContentFactory.getInstance().createContent(pane, title, false)
        content.setDisposer(pane)
        content.isCloseable = true
        window.setAvailable(true, null)
        window.contentManager.addContent(content)
        window.contentManager.setSelectedContent(content)
        window.show()
        pane.analyze()
    }
}

internal fun invalidateGoOptimizations(project: Project) {
    val manager = project.getServiceIfCreated(ToolWindowManager::class.java) ?: return
    ApplicationManager.getApplication().invokeLater {
        if (!project.isDisposed) manager.getToolWindow(GO_OPT)?.contentManager?.contents?.forEach {
            (it.component as? GoOptimizationView)?.invalidateResult()
        }
    }
}

private const val INLINE_VIEW = "Inlining"
private const val OUTPUT_VIEW = "Compiler output"

private class GoOptimizationView(private val project: Project, private val directory: Path, private val selected: String?) :
    JPanel(BorderLayout()), Disposable {
    private val app = ApplicationManager.getApplication()
    private val documents = FileDocumentManager.getInstance()
    private val status = JBLabel().apply { putClientProperty("html.disable", true) }
    private val caption = JBLabel().apply { putClientProperty("html.disable", true) }
    private val search = JBTextField(11).apply {
        name = "Go optimization search"
        emptyText.text = "Search decisions"
    }
    private val files = JComboBox<String>().apply {
        name = "Go optimization files"
        prototypeDisplayValue = "long_filename.go"
    }
    private val table = grid("Go escape decisions")
    private val flow = grid("Go escape flow")
    private val raw = JTextArea().apply { isEditable = false }
    private val view = JComboBox(arrayOf("Escape", INLINE_VIEW, OUTPUT_VIEW))
    private val cards = CardLayout()
    private val results = JPanel(cards)
    private val run = JButton("Rerun")
    private val stop = JButton("Stop")
    private val open = JButton("Go to Source")
    private var visibleRows = emptyList<GoOptDecision>()
    private var steps = emptyList<GoOptStep>()
    private var config: GoProjectConfiguration? = null
    @Volatile private var result: GoOptResult? = null
    @Volatile private var version = 0L
    @Volatile private var filter = 0L
    private var navigation = 0L
    private var disposed = false
    private var stale = false
    private val watched = watchGoRecording(project) { invalidateLater() }

    private fun grid(label: String): JBTable = object : JBTable() {
        override fun getToolTipText(event: MouseEvent): String? {
            val row = rowAtPoint(event.point)
            val col = columnAtPoint(event.point)
            if (row < 0 || col < 0) return null
            return getValueAt(row, col)?.toString()?.take(2048)?.replace('<', '‹')
        }
    }.apply {
        name = label
        toolTipText = label
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        setDefaultRenderer(Any::class.java, object : DefaultTableCellRenderer() {
            init { putClientProperty("html.disable", true) }
        })
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && rowAtPoint(e.point) >= 0) {
                    if (e.source === table && steps.isNotEmpty()) flow.setRowSelectionInterval(0, 0)
                    navigate()
                }
            }
        })
    }

    private fun model(labels: List<String>, count: Int, cell: (Int, Int) -> String) = object : AbstractTableModel() {
        override fun getRowCount() = count
        override fun getColumnCount() = labels.size
        override fun getColumnName(column: Int) = labels[column]
        override fun getValueAt(row: Int, column: Int) = cell(row, column)
    }

    init {
        border = JBUI.Borders.empty(4)
        // A single toolbar leaves room for both tables at 200% in a bottom-docked window.
        val controls = JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(2), 0)).apply {
            add(view)
            add(JPanel(CardLayout()).apply {
                add(run, "idle")
                add(stop, "running")
                stop.isEnabled = false
                stop.addPropertyChangeListener("enabled") {
                    (layout as CardLayout).show(this, if (stop.isEnabled) "running" else "idle")
                }
            })
            add(open)
            add(files)
        }
        add(JPanel(BorderLayout()).apply {
            add(controls, BorderLayout.WEST)
            add(search)
        }, BorderLayout.NORTH)
        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, JBScrollPane(table), JBScrollPane(flow)).apply {
            resizeWeight = 0.55
            leftComponent.minimumSize = JBUI.size(90, 30)
            rightComponent.minimumSize = JBUI.size(90, 30)
        }
        results.add(split, "decisions")
        results.add(JBScrollPane(raw), "output")
        add(results)
        add(JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
            add(status, BorderLayout.WEST)
            add(caption)
        }, BorderLayout.SOUTH)
        status.addPropertyChangeListener("text") { status.toolTipText = status.text }
        run.addActionListener { analyze() }
        stop.addActionListener { cancel("Stopped") }
        open.addActionListener { navigate() }
        files.addActionListener { refresh() }
        search.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = refresh()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = refresh()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = refresh()
        })
        table.selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) details() }
        flow.selectionModel.addListSelectionListener { navigation++; enableSource() }
        view.addActionListener {
            val output = view.selectedItem == OUTPUT_VIEW
            cards.show(results, if (output) "output" else "decisions")
            files.isEnabled = !output
            search.isEnabled = !output
            filter++
            navigation++
            open.isEnabled = false
            if (!output) {
                display(emptyList())
                refresh()
            }
        }
        app.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                if (events.any { affects(goAbsoluteHostPath(it.path)) || affects(it.file?.goCoveragePath()) })
                    invalidateLater()
            }
        })
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (affects(documents.getFile(event.document)?.goCoveragePath())) {
                    if (app.isDispatchThread) invalidateResult() else invalidateLater()
                }
            }
        }, this)
    }

    // A queued save event from a previous snapshot must not cancel the next build.
    private fun invalidateLater() {
        val ticket = version
        app.invokeLater { if (version == ticket) invalidateResult() }
    }

    private fun affects(path: Path?): Boolean {
        if (path == null) return false
        return path == directory || (path.parent == directory && path.toString().endsWith(".go")) ||
            result?.inputs?.containsKey(path) == true ||
            (path.fileName?.toString() in setOf("go.mod", "go.work", "go.sum", "go.work.sum") &&
                path.parent?.let { directory.startsWith(it) } == true)
    }

    override fun dispose() {
        disposed = true
        version++
        filter++
        watched.disconnect()
        result = null
    }

    private fun cancel(message: String) {
        version++
        stop.isEnabled = false
        run.isEnabled = true
        open.isEnabled = false
        status.text = message
    }

    fun invalidateResult() {
        if (disposed || stale || (result == null && !stop.isEnabled)) return
        stale = true
        cancel("Outdated build inputs · Rerun to navigate")
    }

    fun analyze() {
        if (disposed || !traceAllowed(project)) return
        val pending = documents.unsavedDocuments.filter { affects(documents.getFile(it)?.goCoveragePath()) }
        if (pending.isNotEmpty()) {
            if (Messages.showYesNoDialog(project, "Save modified package files before building?", GO_OPT,
                    Messages.getQuestionIcon()) != Messages.YES) { cancel("Save sources before building"); return }
            pending.forEach { documents.saveDocument(it) }
            if (pending.any { documents.isDocumentUnsaved(it) }) { cancel("Could not save package files"); return }
        }
        val ticket = ++version
        stale = false
        result = null
        filter++
        run.isEnabled = false
        stop.isEnabled = true
        open.isEnabled = false
        caption.text = goDisplayText(directory.fileName.toString()).replace('<', '‹')
        caption.toolTipText = caption.text
        files.removeAllItems()
        search.text = ""
        raw.text = ""
        display(emptyList())
        if (view.selectedItem == OUTPUT_VIEW) view.selectedIndex = 0
        status.text = "Resolving and compiling package…"
        object : GoRecordingTask(project, "Analyze Go Optimizations", { version == ticket }) {
            private var data: GoOptResult? = null
            private lateinit var settings: GoProjectConfiguration
            override fun collect(check: () -> Unit) {
                val valid = ReadAction.computeBlocking<Boolean, RuntimeException> {
                    val file = LocalFileSystem.getInstance().findFileByNioFile(directory)
                    file != null && file.isValid && ProjectFileIndex.getInstance(project).isInContent(file)
                }
                if (!valid) throw GoOptFailure("Select a directory inside the project")
                settings = GoSettings.projectConfiguration(project)
                val sdk = GoToolchain.invocation(settings, checkCanceled = check) ?: throw GoOptFailure("Configure a Go SDK first")
                data = analyzeGoPackage(sdk, directory, selected, check = check)
                check()
                if (GoSettings.projectConfiguration(project) != settings) throw GoOptFailure("Settings changed. Run again.")
            }
            override fun onSuccess() {
                if (!active()) return
                val value = requireNotNull(data)
                config = settings
                stop.isEnabled = false
                run.isEnabled = true
                caption.text = "${value.pkg} · ${value.version} · ${value.platform} · -m=2"
                caption.toolTipText = caption.text
                raw.text = value.output.take(65536) + if (value.output.length > 65536) "\n… (preview truncated)" else ""
                raw.caretPosition = 0
                files.addItem("All files")
                value.sources.map { it.fileName.toString() }.sorted().forEach { files.addItem(it.replace('<', '‹')) }
                result = value
                refresh()
            }
            override fun onCancel() { if (ticket == version) cancel("Canceled") }
            override fun onThrowable(error: Throwable) {
                if (ticket != version) return
                val failure = error as? GoOptFailure
                cancel(failure?.message ?: "Cannot analyze package. Check SDK, flags and local files.")
                raw.text = failure?.output.orEmpty()
                raw.caretPosition = 0
                if (raw.text.isNotBlank()) view.selectedItem = OUTPUT_VIEW
            }
        }.queue()
    }

    private fun refresh() {
        val data = result ?: return
        if (view.selectedItem == OUTPUT_VIEW) return
        val ticket = ++filter
        val inlining = view.selectedItem == INLINE_VIEW
        val decisions = if (inlining) data.inlining.rows else data.rows
        val query = search.text.trim()
        val file = files.selectedItem.takeIf { files.selectedIndex > 0 }
        navigation++
        open.isEnabled = false
        app.executeOnPooledThread {
            val matches = mutableListOf<GoOptDecision>()
            var calls = 0
            for (row in decisions) {
                if (ticket != filter) return@executeOnPooledThread
                if (file != null && file != row.site.file?.fileName?.toString()?.replace('<', '‹')) continue
                if (query.isNotEmpty() && !row.matches(query)) continue
                matches.add(row)
                if (row is GoInline && row.kind == GoInlineKind.CALL) calls++
            }
            val count = "${matches.size} of ${decisions.size} decisions" + when {
                !inlining -> ""
                calls == 1 -> " · 1 inlined call"
                else -> " · $calls inlined calls"
            }
            app.invokeLater {
                if (ticket != filter || disposed) return@invokeLater
                display(matches)
                if (!stale) status.text = when {
                    !data.mapped -> "Line directives detected · Source navigation disabled"
                    !data.hasLog -> "$count · Text only, no structured log"
                    decisions.isEmpty() -> "No ${if (inlining) "inlining" else "escape"} decisions reported for this package"
                    else -> count
                }
            }
        }
    }

    private fun display(rows: List<GoOptDecision>) {
        visibleRows = rows
        val inlining = view.selectedItem == INLINE_VIEW
        table.name = if (inlining) "Go inlining decisions" else "Go escape decisions"
        flow.name = if (inlining) "Go inlining details" else "Go escape flow"
        val labels = if (inlining) listOf("Decision", "Source", "Function") else listOf("Decision", "Source", "Compiler message")
        table.model = model(labels, rows.size) { i, col ->
            val row = rows[i]
            when (col) {
                0 -> row.label
                1 -> row.site.label()
                else -> if (row is GoInline) row.symbol ?: "Not reported" else row.message
            }
        }
        table.columnModel.getColumn(0).preferredWidth = JBUI.scale(115)
        table.columnModel.getColumn(1).preferredWidth = JBUI.scale(100)
        table.columnModel.getColumn(2).preferredWidth = JBUI.scale(140)
        if (rows.isNotEmpty()) table.setRowSelectionInterval(0, 0) else details()
    }

    private fun details() {
        steps = when (val row = visibleRows.getOrNull(table.selectedRow)) {
            null -> emptyList()
            is GoEscape -> listOf(GoOptStep(row.site, row.message)) + row.flow
            is GoInline -> result?.inlining?.details(row).orEmpty()
        }
        val heading = if (view.selectedItem == INLINE_VIEW) "Inlining details" else "Escape flow"
        flow.model = model(listOf("Location", heading), steps.size) { i, col ->
            if (col == 0) steps[i].site.label() else steps[i].message
        }
        flow.columnModel.getColumn(0).preferredWidth = JBUI.scale(100)
        flow.columnModel.getColumn(1).preferredWidth = JBUI.scale(200)
        if (steps.isNotEmpty()) flow.setRowSelectionInterval(0, 0)
        navigation++
        enableSource()
    }

    private fun enableSource() {
        val site = steps.getOrNull(flow.selectedRow)?.site
        open.isEnabled = !stale && view.selectedItem != OUTPUT_VIEW && result?.mapped == true &&
            site?.file != null && site.line > 0 && site.column > 0
    }

    private fun navigate() {
        val data = result ?: return
        val site = steps.getOrNull(flow.selectedRow)?.site ?: return
        val path = site.file ?: return
        if (!open.isEnabled || !traceAllowed(project)) return
        val request = ++navigation
        val ticket = version
        val settings = config
        status.text = "Checking source…"
        object : GoRecordingTask(project, "Check Go optimization source", { ticket == version }) {
            private var target: GoCoverageSourceStamp? = null
            private var offset: Int? = null
            private var changed = false
            override fun collect(check: () -> Unit) {
                val bytes = data.source(site, check)
                if (bytes == null || GoSettings.projectConfiguration(project) != settings) {
                    changed = true
                    return
                }
                val file = LocalFileSystem.getInstance().findFileByNioFile(path) ?: return
                val text = ReadAction.computeBlocking<CharSequence?, RuntimeException> {
                    if (!ProjectFileIndex.getInstance(project).isInContent(file)) return@computeBlocking null
                    val stamp = GoCoverageSourceStamp(file, file.modificationStamp)
                    val doc = documents.getDocument(file) ?: return@computeBlocking null
                    if (!stamp.current(path)) return@computeBlocking null
                    target = stamp
                    doc.immutableCharSequence
                } ?: return
                offset = goOptOffset(bytes, text, site.line, site.column)
            }
            override fun onSuccess() {
                if (!active() || request != navigation) return
                val stamp = target
                val pos = offset
                if (changed) invalidateResult()
                else if (pos == null || stamp == null || !stamp.current(path)) status.text = "Source position unavailable or ambiguous"
                else {
                    status.text = site.label()
                    OpenFileDescriptor(project, stamp.file, pos).navigate(true)
                }
            }
            override fun onThrowable(error: Throwable) {
                if (active() && request == navigation) invalidateResult()
            }
        }.queue()
    }
}
