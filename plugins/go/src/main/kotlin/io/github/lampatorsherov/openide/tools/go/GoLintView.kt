package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.wm.IdeFrame
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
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
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import java.io.IOException
import java.nio.file.Path
import javax.swing.*
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

internal const val GO_LINT = "golangci-lint"

class GoLintWindow : ToolWindowFactory, DumbAware {
    override fun shouldBeAvailable(project: Project) = false
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) = Unit
}

class GoLintAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    private fun selected(e: AnActionEvent): VirtualFile? {
        val project = e.project ?: return null
        if (!GoLintSettings.get().state.active || !traceAllowed(project) ||
            !isLocalProject(project) || !isDedicatedGoProject(project)) return null
        if (e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.size?.let { it != 1 } == true) return null
        return e.getData(CommonDataKeys.VIRTUAL_FILE)?.takeIf { it.isValid && it.isInLocalFileSystem &&
            (it.isDirectory || isGoTextMateSource(it)) && ProjectFileIndex.getInstance(project).isInContent(it) }
    }
    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = selected(e) != null }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = selected(e) ?: return
        val dir = (if (file.isDirectory) file else file.parent)?.goCoveragePath() ?: return
        showGoLint(project, listOf(GoLintTarget(dir, false)))
    }
}

internal fun showGoLint(project: Project, targets: List<GoLintTarget>, automatic: Boolean = false) {
    if (targets.isEmpty()) return
    if (targets.size > 64) {
        Messages.showInfoMessage(project, "Select up to 64 modules per run.", GO_LINT)
        return
    }
    val window = ToolWindowManager.getInstance(project).getToolWindow(GO_LINT) ?: return
    val session = project.getService(GoLintSession::class.java)
    val pane = session.pane ?: GoLintView(project, session).also {
        val content = ContentFactory.getInstance().createContent(it, "Results", false)
        content.isCloseable = true
        content.setDisposer(it)
        window.contentManager.addContent(content)
        session.pane = it
    }
    window.setAvailable(true, null)
    if (!automatic) window.show()
    pane.start(targets, automatic)
}

internal fun lintLabel(value: String) = goDisplayText(value, false).replace('<', '‹')
private data class Finding(val batch: GoLintBatch, val row: GoLintRow) {
    val issue get() = row.issue
    val module get() = batch.report.module
    val path get() = row.path?.let { batch.target.dir.relativize(it).toString() } ?: issue.file
}
private class LintModel : AbstractTableModel() {
    private val columns = listOf("Rule", "Message", "Severity", "Source", "Module", "Status")
    var rows = emptyList<Finding>()
        set(value) { field = value; fireTableDataChanged() }
    override fun getRowCount() = rows.size
    override fun getColumnCount() = columns.size
    override fun getColumnName(i: Int) = columns[i]
    override fun getValueAt(row: Int, col: Int): String = rows[row].let {
        lintLabel(when (col) {
            0 -> it.issue.rule
            1 -> it.issue.message
            2 -> it.issue.severity.ifBlank { "Unspecified" }
            3 -> it.path + ":" + it.issue.line + if (it.issue.column > 0) ":${it.issue.column}" else ""
            4 -> it.module.fileName.toString()
            else -> when {
                it.batch.stale -> "Stale"
                it.row.location == null -> "Report only"
                it.row.location.exact -> "Current"
                else -> "Lines"
            }
        })
    }
}

internal class GoLintView(private val project: Project, private val session: GoLintSession) : JPanel(BorderLayout()), Disposable {
    @Volatile private var ticket = 0
    @Volatile private var disposed = false
    private val app = ApplicationManager.getApplication()
    private val results = GoLintResults()
    private val mapped = mutableMapOf<Path, VirtualFile>()
    private val editor = GoLintEditor(project, this, ::reveal)
    private var targets = emptyList<GoLintTarget>()
    private var failures = emptyMap<GoLintTarget, String>()
    private var findings = emptyList<Finding>()
    private var adjusting = false
    private var checking = java.util.concurrent.ConcurrentHashMap.newKeySet<Path>()
    private val documents = FileDocumentManager.getInstance()
    private val status = JBLabel().apply { name = "Go lint summary" }
    private val details = JComboBox<String>().apply {
        name = "Go lint target details"
        prototypeDisplayValue = "Target"
        isVisible = false
    }
    private val choices = mutableMapOf<JComboBox<String>, List<String>>()
    private val caption = JBLabel().apply { name = "Go lint context" }
    private val search = JBTextField(16).apply { name = "Go lint search"; emptyText.text = "Search issues" }
    private val files = JComboBox<String>().apply { name = "Go lint files"; prototypeDisplayValue = "long_filename.go" }
    private val modules = JComboBox<String>().apply { name = "Go lint modules"; prototypeDisplayValue = "All modules    " }
    private val rules = JComboBox<String>().apply { name = "Go lint rules"; prototypeDisplayValue = "All rules    " }
    private val levels = JComboBox<String>().apply { name = "Go lint severities"; prototypeDisplayValue = "All severities" }
    private val filters = listOf(modules, files, rules, levels)
    private val rerun = JButton("Rerun")
    private val stop = JButton("Stop").apply { isEnabled = false }
    private val open = JButton("Go to Source")
    private val fix = JButton("Preview Fix…").apply {
        isEnabled = false
        toolTipText = "Available for a single verified replacement in a saved file"
    }
    private val model = LintModel()
    private val table = object : JBTable(model) {
        override fun getToolTipText(event: MouseEvent): String? {
            val row = rowAtPoint(event.point)
            val col = columnAtPoint(event.point)
            if (row < 0 || col < 0) return null
            val result = this@GoLintView.model.rows[convertRowIndexToModel(row)]
            if (convertColumnIndexToModel(col) == 3) return lintLabel(result.issue.file)
            if (convertColumnIndexToModel(col) == 4) return lintLabel(result.module.toString())
            return getValueAt(row, col).toString()
        }
    }.apply {
        name = "Go lint results"
        autoCreateRowSorter = true
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        setDefaultRenderer(Any::class.java, object : DefaultTableCellRenderer() {
            init { putClientProperty("html.disable", true) }
        })
        listOf(140, 410, 95, 195, 155, 94).forEachIndexed { i, w -> columnModel.getColumn(i).preferredWidth = JBUI.scale(w) }
    }
    val busy get() = stop.isEnabled
    var started = 0
        private set
    var completed = 0
        private set
    var lastOutputOverrides = 0
        private set
    var lastVersion = ""
        private set
    val lastReport get() = results.batches.lastOrNull()?.report
    fun checkedText(path: Path) = results.batches.lastOrNull()?.sources?.get(path)?.text

    init {
        border = JBUI.Borders.empty(4)
        add(JPanel(BorderLayout()).apply {
            add(GoActionPanel().apply { add(rerun); add(stop); add(open); add(fix); add(status) }, BorderLayout.NORTH)
            add(GoActionPanel().apply { add(search); filters.forEach { add(it) } }, BorderLayout.CENTER)
            add(JPanel(BorderLayout()).apply {
                add(details, BorderLayout.WEST)
                add(caption, BorderLayout.CENTER)
            }, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        add(JBScrollPane(table), BorderLayout.CENTER)
        open.isEnabled = false
        rerun.addActionListener { start(targets) }
        stop.addActionListener { session.stop(); cancel("Canceled") }
        search.onLintEdit { filter() }
        filters.forEach { it.addActionListener { filter() } }
        open.addActionListener { navigate() }
        table.selectionModel.addListSelectionListener { enableSelection() }
        fix.addActionListener {
            val finding = selected() ?: return@addActionListener
            val batch = finding.batch
            val file = mapped[finding.row.path] ?: return@addActionListener
            val version = ticket
            previewLintFix(project, session, batch, finding.row, file,
                { !disposed && version == ticket && !busy && results.batches.any { it === batch && !it.stale } },
                { status.text = "Cannot apply or save fix. Check the source and rerun." })
        }
        table.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && table.rowAtPoint(e.point) >= 0) navigate()
            }
        })
        table.registerKeyboardAction({ navigate() }, KeyStroke.getKeyStroke("ENTER"), WHEN_FOCUSED)
        app.messageBus.connect(this).subscribe(ApplicationActivationListener.TOPIC, object : ApplicationActivationListener {
            override fun applicationActivated(ideFrame: IdeFrame) {
                if (ideFrame.project !== project || disposed || !traceAllowed(project)) return
                val inputs = results.batches.filterNot { it.stale }.flatMap { it.inputs.entries }.distinct()
                if (inputs.isEmpty()) return
                val version = ticket
                app.executeOnPooledThread {
                    val changes = inputs.filter { (path, stamp) -> !disposed && version == ticket && lintStamp(path) != stamp }
                    if (changes.isNotEmpty()) app.invokeLater { if (version == ticket) changed(changes.map { it.key }.toSet()) }
                }
            }
        })
        app.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun before(events: List<VFileEvent>) {
                val old = events.asSequence().filter { it is VFileMoveEvent ||
                    it is VFilePropertyChangeEvent && it.propertyName == VirtualFile.PROP_NAME }
                    .mapNotNull { it.file?.goCoveragePath() }.toSet()
                if (old.isNotEmpty()) changed(old)
            }
            override fun after(events: List<VFileEvent>) {
                val paths = events.flatMap { listOfNotNull(goAbsoluteHostPath(it.path), it.file?.goCoveragePath()) }.toSet()
                if (paths.isNotEmpty()) changed(paths)
            }
        })
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                documents.getFile(event.document)?.goCoveragePath()?.let { changed(setOf(it)) }
            }
        }, this)
    }

    override fun dispose() {
        disposed = true
        ticket++
        session.stop()
        editor.dispose()
        if (session.pane === this) session.pane = null
    }

    fun changed(paths: Set<Path>?) {
        if (!app.isDispatchThread) {
            val version = ticket
            app.invokeLater { if (version == ticket) changed(paths) }
            return
        }
        if (disposed) return
        val affected = results.batches.filter { !it.stale && (paths == null || paths.any(it::affected)) }.map { it.target }.toSet()
        val running = stop.isEnabled && (paths == null || paths.any { it in checking || lintRelevant(it, targets) })
        if (affected.isEmpty() && !running) return
        results.invalidate { it.target in affected }
        refresh()
        if (running) cancel("Inputs changed. Rerun.")
    }

    private fun cancel(reason: String) {
        ticket++
        stop.isEnabled = false
        rerun.isEnabled = targets.isNotEmpty() && GoLintSettings.get().state.active && traceAllowed(project)
        enableSelection()
        status.text = lintLabel(reason)
        session.drain()
    }

    fun clear(reason: String = "Settings changed. Run again.") {
        results.clear()
        failures = emptyMap()
        refresh()
        cancel(reason)
    }

    fun start(scopes: List<GoLintTarget>, automatic: Boolean = false) {
        val settings = GoLintSettings.get()
        val options = settings.state
        if (disposed || !options.active || !traceAllowed(project)) return
        val pending = lintDirty(scopes, options, results.batches)
        if (pending.isNotEmpty()) {
            if (automatic) return
            if (Messages.showYesNoDialog(project, "Save modified sources and configuration before checking?",
                    GO_LINT, Messages.getQuestionIcon()) != Messages.YES) return
            session.save(pending)
            if (pending.any(documents::isDocumentUnsaved)) { cancel("Could not save modified files."); return }
        }
        if (!automatic) session.manual(scopes)
        started++
        targets = scopes
        val observed = java.util.concurrent.ConcurrentHashMap.newKeySet<Path>()
        checking = observed
        val version = ++ticket
        search.text = ""
        rerun.isEnabled = false
        stop.isEnabled = true
        enableSelection()
        status.text = if (scopes.first().module) "Checking modules…" else "Checking package…"
        details.isVisible = false
        caption.text = lintLabel(scopes.joinToString { it.dir.toString() })
        object : GoRecordingTask(project, "Run golangci-lint", { !disposed && ticket == version && settings.state === options }) {
            private val runs = mutableListOf<GoLintRun>()
            private val errors = linkedMapOf<GoLintTarget, String>()
            private var outputOverrides = 0
            private var toolVersion = ""
            override fun collect(check: () -> Unit) = synchronized(session.processLock) {
                check()
                val tool = resolveGoLint(options.executable, options.verified, check)
                toolVersion = tool.release
                outputOverrides = tool.outputs.size
                val cfg = GoSettings.projectConfiguration(project)
                val sdk = GoToolchain.invocation(cfg, checkCanceled = check) ?: throw GoLintFailure("Configure a Go SDK first.")
                var remaining = 10000
                var bytes = 32 * 1024 * 1024
                for (scope in scopes) {
                    check()
                    try {
                        val run = collectGoLint(project, scope, options, tool, sdk, observed::addAll, check)
                        remaining -= run.batch.rows.size
                        bytes -= run.batch.sources.values.sumOf { it.text.length }
                        if (remaining < 0 || bytes < 0) throw GoLintFailure("Result limit exceeded. Select fewer modules.")
                        runs.add(run)
                    } catch (e: GoLintFailure) {
                        if (e.unavailable) throw e
                        errors[scope] = e.message.orEmpty()
                    } catch (_: IOException) {
                        errors[scope] = "Cannot read module inputs or report."
                    }
                }
                runs.removeIf { run ->
                    check()
                    val changed = run.batch.inputs.any { (path, stamp) -> lintStamp(path) != stamp } ||
                        run.batch.stamps.any { (path, stamp) -> check(); lintStamp(path) != stamp }
                    if (changed) errors[run.batch.target] = "Inputs changed. Rerun."
                    changed
                }
                if (GoSettings.projectConfiguration(project) != cfg) throw GoLintFailure("Go settings changed. Run again.")
                check()
            }
            override fun onSuccess() {
                if (!active()) return
                completed++
                lastVersion = toolVersion
                lastOutputOverrides = outputOverrides
                finish(runs)
            }
            private fun finish(collected: List<GoLintRun> = emptyList()) {
                stop.isEnabled = false
                rerun.isEnabled = true
                publish(collected, errors)
                session.drain()
            }
            override fun onCancel() { if (version == ticket) cancel("Canceled") }
            override fun onThrowable(error: Throwable) {
                if (disposed || version != ticket) return
                val failure = error as? GoLintFailure
                val message = failure?.message ?: "Cannot run check. Check the SDK, configuration and local files."
                if (failure?.unavailable == true && settings.state === options) {
                    settings.publish(options.copy(enabled = false, verified = "", onSave = false), message)
                    clear(message)
                } else {
                    scopes.forEach { errors[it] = message }
                    finish()
                }
            }
        }.queue()
    }

    internal fun publish(runs: List<GoLintRun>, errors: Map<GoLintTarget, String>) {
        for (run in runs) {
            results.replace(run.batch)
            mapped.putAll(run.files)
        }
        errors.keys.forEach(results::failed)
        failures = errors
        refresh()
    }

    private fun refresh() {
        val batches = results.batches
        mapped.keys.retainAll(batches.flatMap { it.sources.keys }.toSet())
        editor.replace(batches, mapped)
        findings = batches.flatMap { batch -> batch.rows.map { Finding(batch, it) } }
        adjusting = true
        fun fill(combo: JComboBox<String>, label: String, values: List<String>) {
            val sorted = values.distinct().sorted()
            choices[combo] = sorted
            val labels = sorted.map {
                val leaf = if (combo === modules || combo === files) goAbsoluteHostPath(it)?.fileName?.toString() else null
                lintLabel(if (leaf == null) it.ifBlank { "Unspecified" } else "$leaf  ·  $it")
            }
            combo.model = DefaultComboBoxModel((listOf(label) + labels).toTypedArray())
        }
        fill(modules, "All modules", findings.map { it.module.toString() })
        fill(files, "All files", findings.map { it.issue.file })
        fill(rules, "All rules", findings.map { it.issue.rule })
        fill(levels, "All severities", findings.map { it.issue.severity })
        adjusting = false
        val contexts = failures.map { (target, message) -> "${target.dir} · $message" } + batches.map {
            val report = it.report
            val config = report.config
            val label = if (it.externalConfig) "External config" else "Config"
            val controls = report.arguments.filter { arg -> arg.startsWith("--enable-only=") || arg.startsWith("--concurrency=") }
            val source = when {
                config != null -> "File takes priority"
                controls.isEmpty() -> "CLI defaults"
                else -> "IDE defaults · " + controls.joinToString(" ")
            }
            "${it.target.dir} · ${report.go} · $source · $label: ${config ?: "None"}" + (report.workspace?.let { work -> " · $work" } ?: "")
        }
        val names = failures.keys.map { "Failed · ${it.dir.fileName}" } + batches.map {
            (if (it.stale) "Stale" else "${it.rows.size} issues") + " · ${it.target.dir.fileName}"
        }
        details.actionListeners.forEach { details.removeActionListener(it) }
        details.model = DefaultComboBoxModel(names.map(::lintLabel).toTypedArray())
        details.prototypeDisplayValue = "Failed · example module"
        details.isVisible = names.size > 1
        fun describe() {
            caption.text = lintLabel(contexts.getOrNull(details.selectedIndex).orEmpty())
            caption.toolTipText = caption.text
        }
        details.addActionListener { describe() }
        describe()
        filter()
    }

    private fun filter() {
        if (adjusting) return
        // Index lookup in a Swing combo can scan the model. Resolve once per filter change.
        val (module, file, rule, level) = filters.map { choices[it]?.getOrNull(it.selectedIndex - 1) }
        val query = search.text.trim()
        model.rows = findings.filter {
            (module == null || module == it.module.toString()) && (file == null || file == it.issue.file) &&
                (rule == null || rule == it.issue.rule) && (level == null || level == it.issue.severity) &&
                (query.isEmpty() || it.issue.matches(query))
        }
        if (stop.isEnabled) return
        val stale = results.batches.count { it.stale }
        status.text = listOfNotNull(if (failures.isNotEmpty()) "${failures.size} failed" else null,
            if (stale > 0) "$stale stale" else null,
            if (findings.any { it.issue.rule == "typecheck" }) "Package errors" else null,
            if (findings.size == 1 && model.rowCount == 1) "1 issue" else if (findings.isNotEmpty()) "${model.rowCount} of ${findings.size} issues" else if (failures.isEmpty() && stale == 0) "No issues" else null
        ).joinToString(" · ")
    }

    private fun reveal(row: GoLintRow) {
        if (disposed || !traceAllowed(project)) return
        adjusting = true
        filters.forEach { it.selectedIndex = 0 }
        search.text = ""
        adjusting = false
        filter()
        val i = model.rows.indexOfFirst { !it.batch.stale && it.row == row }
        if (i < 0) return
        ToolWindowManager.getInstance(project).getToolWindow(GO_LINT)?.show()
        val view = table.convertRowIndexToView(i)
        table.setRowSelectionInterval(view, view)
        table.scrollRectToVisible(table.getCellRect(view, 0, true))
    }

    private fun enableSelection() {
        val selected = selected()
        open.isEnabled = selected != null && !selected.batch.stale && selected.row.location != null
        fix.isEnabled = open.isEnabled && !busy && selected?.row?.change != null
    }

    private fun selected() = table.selectedRow.takeIf { it >= 0 }?.let { model.rows.getOrNull(table.convertRowIndexToModel(it)) }

    private fun navigate() {
        val finding = selected() ?: return
        val batch = finding.batch
        val path = finding.row.path ?: return
        val site = finding.row.location ?: return
        val file = mapped[path] ?: return
        if (batch.stale) return
        val version = ticket
        object : GoRecordingTask(project, "Check golangci-lint source", { ticket == version && !disposed }) {
            private var valid = false
            override fun collect(check: () -> Unit) {
                valid = lintStamp(path) == batch.stamps[path] && batch.inputs.all { (key, stamp) -> lintStamp(key) == stamp } &&
                    ReadAction.computeBlocking<Boolean, RuntimeException> {
                        file.isValid && file.goCoveragePath() == path && ProjectFileIndex.getInstance(project).isInContent(file) &&
                            documents.getDocument(file)?.immutableCharSequence?.let { batch.sources[path]?.text?.contentEquals(it) } == true
                    }
            }
            override fun onSuccess() {
                if (!active() || results.batches.none { it === batch }) return
                if (!valid) changed(setOf(path)) else OpenFileDescriptor(project, file, site.start).navigate(true)
            }
            override fun onThrowable(error: Throwable) { if (version == ticket) status.text = "Source unavailable" }
        }.queue()
    }
}
