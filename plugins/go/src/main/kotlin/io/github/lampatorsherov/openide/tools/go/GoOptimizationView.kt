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
import com.intellij.openapi.fileEditor.FileEditorManager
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

private const val ASSEMBLY_VIEW = "Assembly"
private class AssemblyChoices(private val entries: List<String>) : AbstractListModel<String>(), ComboBoxModel<String> {
    private var selected = entries.firstOrNull()
    override fun getSize() = entries.size
    override fun getElementAt(index: Int) = entries.getOrNull(index)
    override fun getSelectedItem() = selected
    override fun setSelectedItem(item: Any?) {
        if (item != selected) {
            selected = item as? String
            fireContentsChanged(this, -1, -1)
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
    private val assembly = grid("Go assembly listing")
    private val symbols = JComboBox<String>().apply {
        name = "Go assembly symbols"
        prototypeDisplayValue = "All instructions"
        isVisible = false
        renderer = object : DefaultListCellRenderer() {
            init { putClientProperty("html.disable", true) }
        }
    }
    private val caret = JButton("At caret").apply {
        isVisible = false
        isEnabled = false
        toolTipText = "Show instructions for the current editor line in every symbol"
    }
    private var listing: GoAssembly? = null
    private var fromCall: GoInline? = null
    private var lineFilter: GoOptSite? = null
    private var assembling = false
    private var assemblyMode = false
    private var otherQuery = ""
    private var assemblyRows = emptyList<GoAsmRow>()
    private val raw = JTextArea().apply { isEditable = false }
    private val view = JComboBox(arrayOf("Escape", INLINE_VIEW, ASSEMBLY_VIEW, OUTPUT_VIEW))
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
            add(symbols)
            add(caret)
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
        results.add(JBScrollPane(assembly), "assembly")
        symbols.addActionListener { clearLine(); if (assemblyMode) refresh() }
        caret.addActionListener { atCaret() }
        assembly.selectionModel.addListSelectionListener { navigation++; enableSource() }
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
        view.addActionListener { showMode() }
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
        listing = null
        result = null
    }

    private fun cancel(message: String) {
        version++
        assembling = false
        caret.isEnabled = false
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
        listing = null
        fromCall = null
        otherQuery = ""
        clearLine()
        symbols.model = AssemblyChoices(emptyList())
        caret.isEnabled = false
        displayAssembly(emptyList())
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
                updateCaption(value)
                raw.text = value.output.take(65536) + if (value.output.length > 65536) "\n… (preview truncated)" else ""
                raw.caretPosition = 0
                files.addItem("All files")
                value.sources.map { it.fileName.toString() }.sorted().forEach { files.addItem(it.replace('<', '‹')) }
                result = value
                if (assemblyMode) loadAssembly(value) else refresh()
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
        if (assemblyMode) {
            listing?.let(::selectAssembly)
            return
        }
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

    private fun updateCaption(value: GoOptResult) {
        val flags = if (assemblyMode) "-S" else "-m=2"
        caption.text = "${value.pkg} · ${value.version} · ${value.platform} · $flags"
        caption.toolTipText = caption.text
    }

    private fun showMode() {
        val output = view.selectedItem == OUTPUT_VIEW
        val asm = view.selectedItem == ASSEMBLY_VIEW
        if (!asm && assembling) cancel("Assembly canceled")
        val previous = visibleRows.getOrNull(table.selectedRow) as? GoInline
        fromCall = previous?.takeIf { asm && it.kind == GoInlineKind.CALL }
        cards.show(results, when { output -> "output"; asm -> "assembly"; else -> "decisions" })
        files.isVisible = !asm
        files.isEnabled = !output
        symbols.isVisible = asm
        caret.isVisible = asm
        search.emptyText.text = if (asm) "Search assembly" else "Search decisions"
        search.isEnabled = !output
        if (asm != assemblyMode) {
            val old = search.text
            assemblyMode = asm
            search.text = otherQuery
            otherQuery = old
        }
        filter++
        navigation++
        open.isEnabled = false
        result?.let(::updateCaption)
        if (output) return
        if (asm) {
            val data = result ?: return
            if (listing == null && !stale) loadAssembly(data)
            else { focusCall(data); refresh() }
        } else {
            display(emptyList())
            refresh()
        }
    }

    private fun loadAssembly(data: GoOptResult) {
        if (assembling || stale || disposed || !traceAllowed(project)) return
        val settings = config ?: return
        val ticket = ++version
        assembling = true
        stop.isEnabled = true
        run.isEnabled = false
        caret.isEnabled = false
        status.text = "Compiling assembly with -S…"
        object : GoRecordingTask(project, "Compile Go assembly", { version == ticket }) {
            private lateinit var value: GoAssembly
            private lateinit var options: List<String>
            override fun collect(check: () -> Unit) {
                if (GoSettings.projectConfiguration(project) != settings) throw GoAssemblyStale()
                val sdk = GoToolchain.invocation(settings, checkCanceled = check) ?: throw GoAssemblyStale()
                value = assembleGoPackage(data, sdk, check = check)
                options = GoAsmKind.entries.map { it.label } + value.symbols.keys
                check()
                if (GoSettings.projectConfiguration(project) != settings) throw GoAssemblyStale()
            }
            override fun onSuccess() {
                if (!active()) return
                assembling = false
                stop.isEnabled = false
                run.isEnabled = true
                listing = value
                caret.isEnabled = data.mapped
                symbols.model = AssemblyChoices(options)
                focusCall(data)
                refresh()
            }
            override fun onCancel() { if (ticket == version) cancel("Assembly canceled") }
            override fun onThrowable(error: Throwable) {
                if (ticket != version) return
                if (error is GoAssemblyStale) invalidateResult()
                else cancel((error as? GoOptFailure)?.message ?: "Assembly unavailable · Rerun analysis")
            }
        }.queue()
    }

    // Only use recorded line associations. Inlined bodies need not have their own symbol or CALL.
    private fun focusCall(data: GoOptResult) {
        val call = fromCall ?: return
        fromCall = null
        val asm = listing ?: return
        if (!data.mapped) return
        clearLine()
        search.text = ""
        symbols.selectedIndex = 0
        val at = call.site.copy(column = 1)
        val rows = asm.lines[at].orEmpty()
        if (rows.isNotEmpty()) {
            lineFilter = at
        } else {
            val declaration = data.inlining.declaration(call)?.copy(column = 1)
            if (declaration != null && declaration in asm.lines) {
                lineFilter = declaration
            }
        }
        caret.text = if (lineFilter == null) "At caret" else "All lines"
    }

    private fun atCaret() {
        if (lineFilter != null) {
            symbols.selectedIndex = 0
            clearLine()
            refresh()
            return
        }
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        val path = editor?.let { documents.getFile(it.document)?.goCoveragePath() }
        if (editor == null || path == null || result?.sources?.contains(path) != true) {
            status.text = "Place the caret in a source file of this package"
            return
        }
        val line = editor.document.getLineNumber(editor.caretModel.offset) + 1
        checkSource(GoOptSite(path, line, 1), true)
    }

    private fun clearLine() {
        lineFilter = null
        caret.text = "At caret"
    }

    private fun selectAssembly(asm: GoAssembly) {
        val selection = symbols.selectedItem as? String ?: return
        val category = GoAsmKind.entries.firstOrNull { it.label == selection }
        val kind = category ?: GoAsmKind.CODE
        val symbol = selection.takeIf { category == null }
        symbols.toolTipText = symbol?.replace('<', '‹')
        val at = lineFilter
        val query = search.text.trim()
        val ticket = ++filter
        navigation++
        open.isEnabled = false
        app.executeOnPooledThread {
            val matches = try {
                asm.select(kind, symbol, at, query) {
                    if (ticket != filter) throw java.util.concurrent.CancellationException()
                }
            } catch (_: java.util.concurrent.CancellationException) { return@executeOnPooledThread }
            app.invokeLater {
                if (ticket != filter || disposed) return@invokeLater
                displayAssembly(matches, kind)
                if (!stale) {
                    val location = at?.let { " · ${it.file?.fileName}:${it.line}" }.orEmpty()
                    status.text = when {
                        result?.mapped == false -> "Line directives detected · Source navigation disabled"
                        matches.isEmpty() -> "No matching ${kind.label.lowercase()}$location"
                        matches.size == 1 -> "1 ${kind.label.lowercase().removeSuffix("s")}$location"
                        else -> "${matches.size} ${kind.label.lowercase()}$location"
                    }
                }
            }
        }
    }

    private fun displayAssembly(rows: List<GoAsmRow>, kind: GoAsmKind = GoAsmKind.CODE) {
        assemblyRows = rows
        val labels = listOf("Symbol", if (kind == GoAsmKind.RELOCATION) "Byte+size" else "Offset",
            if (kind == GoAsmKind.CODE) "Instruction" else "Kind", "Operands", "Source")
        assembly.model = model(labels, rows.size) { i, col ->
            val row = rows[i]
            when (col) {
                0 -> row.symbol
                1 -> row.offset
                2 -> row.op
                3 -> row.operands
                else -> row.source
            }
        }
        listOf(160, 70, 90, 205, 105).forEachIndexed { column, size ->
            assembly.columnModel.getColumn(column).preferredWidth = JBUI.scale(size)
        }
        if (rows.isNotEmpty()) {
            assembly.setRowSelectionInterval(0, 0)
            assembly.scrollRectToVisible(assembly.getCellRect(0, 0, true))
        }
        enableSource()
    }

    private fun selectedSite() = if (assemblyMode) assemblyRows.getOrNull(assembly.selectedRow)?.site
        else steps.getOrNull(flow.selectedRow)?.site

    private fun enableSource() {
        val site = selectedSite()
        open.isEnabled = !stale && view.selectedItem != OUTPUT_VIEW && result?.mapped == true &&
            site?.file != null && site.line > 0 && site.column > 0
    }

    private fun navigate() {
        if (open.isEnabled) selectedSite()?.let { checkSource(it, false) }
    }

    private fun checkSource(site: GoOptSite, reverse: Boolean) {
        val data = result ?: return
        val path = site.file ?: return
        if (stale || !traceAllowed(project)) return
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
                else if (reverse) {
                    symbols.selectedIndex = 0
                    search.text = ""
                    lineFilter = site
                    caret.text = "All lines"
                    refresh()
                } else {
                    status.text = if (assemblyMode) "${path.fileName}:${site.line}" else site.label()
                    OpenFileDescriptor(project, stamp.file, pos).navigate(true)
                }
            }
            override fun onThrowable(error: Throwable) {
                if (active() && request == navigation) invalidateResult()
            }
        }.queue()
    }
}
