package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.hint.HintManager
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.PrepareRenameParams
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.RenameParams
import org.eclipse.lsp4j.TextEdit
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.awt.BorderLayout
import java.awt.GridLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.text.DefaultHighlighter

internal fun CodeAction.goRoute() = goEditRoute(disabled != null, edit != null, command != null, data != null)

internal fun goSelectionActions(client: LspClient, file: VirtualFile, range: Range,
                                kinds: List<String>): List<CodeAction> {
    val context = CodeActionContext(emptyList()).apply { only = kinds }
    val params = CodeActionParams(client.getDocumentIdentifier(file), range, context)
    val response = client.sendRequestSync(5000) { server ->
        normalizeGoListResponse(server.textDocumentService.codeAction(params))
    }
    return requireNotNull(response).filter { it.isRight }.map { it.right }
}

internal fun goResolvedAction(client: LspClient, action: CodeAction): CodeAction? = when (action.goRoute()) {
    GoEditRoute.DIRECT -> action
    GoEditRoute.RESOLVE -> client.sendRequestSync(5000) { it.textDocumentService.resolveCodeAction(action) }
        ?.takeIf { it.kind == action.kind && it.title == action.title }
    else -> null
}

private data class OpenGoFile(val file: VirtualFile, val document: Document, val url: String,
                              val stamp: Long, val fileStamp: Long, val version: Int) {
    fun current(client: LspClient, checkOpen: Boolean = true): Boolean {
        val project = client.project
        return isGoTextMateSource(file) && file.url == url && file.isWritable && file.modificationStamp == fileStamp &&
            document.isWritable && document.modificationStamp == stamp && client.getDocumentVersion(document) == version &&
            FileDocumentManager.getInstance().getCachedDocument(file) === document &&
            (!checkOpen || FileEditorManager.getInstance(project).isFileOpen(file)) && ProjectFileIndex.getInstance(project).isInContent(file) &&
            client.descriptor.isSupportedFile(file) && document.getRangeGuard(0, document.textLength) == null
    }
}

private class GoChange(val source: OpenGoFile, val before: String, val after: String, val edits: List<GoImportTextEdit>)

/** Worker only. Never drop a resource operation or the command half of an action. */
private fun planChanges(client: LspClient, open: List<OpenGoFile>, edit: WorkspaceEdit,
                        checkpoint: () -> Unit): List<GoChange>? {
    if (!edit.changes.isNullOrEmpty() || !edit.changeAnnotations.isNullOrEmpty()) return null
    val changes = edit.documentChanges ?: return null
    if (changes.size !in 1..32) return null
    val seen = hashSetOf<Document>()
    var budget = 2_000_000
    return changes.map { change ->
        checkpoint()
        if (!change.isLeft) return null
        val patch = change.left
        val id = patch.textDocument
        val file = client.descriptor.findFileByUri(id.uri) ?: return null
        val target = open.singleOrNull { it.file == file } ?: return null
        if (!goUriNamesFile(client, id.uri, file)) return null
        if (id.version != target.version || !seen.add(target.document) || patch.edits.size !in 1..64) return null
        val original = ReadAction.computeBlocking<String?, RuntimeException> {
            if (target.current(client, checkOpen = false) && target.document.textLength <= minOf(budget, 1_000_000))
                target.document.text else null
        } ?: return null
        val edits = patch.edits.map { raw ->
            val item: Any = raw
            val value = if (item is Either<*, *> && item.isLeft) item.left else item
            if (value !is TextEdit || value.javaClass != TextEdit::class.java) return null
            fun offset(pos: Position) = goImportOffset(original, pos.line, pos.character)
            GoImportTextEdit(offset(value.range.start) ?: return null, offset(value.range.end) ?: return null, value.newText)
        }
        val result = goRefactoringText(original, edits) ?: return null
        budget -= original.length + result.length
        if (budget < 0) return null
        GoChange(target, original, result, edits.sortedByDescending { it.start })
    }
}

private class GoReviewDialog(project: Project, private val operation: String, changes: List<GoChange>) : DialogWrapper(project) {
    private val files = JBList(changes.map { it.source.file.path }).apply {
        name = "Go affected files"
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        visibleRowCount = minOf(changes.size, 5)
    }
    private val views = listOf("Before", "After").map { label ->
        JBTextArea("", 16, 36).apply { isEditable = false; name = "Go $label" }
    }
    init {
        title = "Preview Go Changes"
        setOKButtonText("Apply")
        files.addListSelectionListener {
            val row = changes.getOrNull(files.selectedIndex) ?: return@addListSelectionListener
            val offset = row.edits.last().start
            views.forEachIndexed { index, view ->
                view.highlighter.removeAllHighlights()
                view.text = if (index == 0) row.before else row.after
                val marker = DefaultHighlighter.DefaultHighlightPainter(view.selectionColor.let {
                    java.awt.Color(it.red, it.green, it.blue, 96)
                })
                var delta = 0
                for (edit in row.edits.asReversed()) {
                    val start = edit.start + delta
                    val end = if (index == 0) edit.end else start + edit.text.length
                    if (end > start) view.highlighter.addHighlight(start, end, marker)
                    if (index == 1) delta += edit.text.length - (edit.end - edit.start)
                }
                view.caretPosition = offset
            }
        }
        files.selectedIndex = 0
        init()
    }
    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, 6)).apply {
        add(JBLabel("Apply to ${files.model.size} open file(s) · $operation"), BorderLayout.NORTH)
        add(JBScrollPane(files), BorderLayout.CENTER)
        add(JPanel(GridLayout(1, 2, 6, 0)).apply {
            for (view in views) add(JPanel(BorderLayout()).apply {
                add(JBLabel(view.name), BorderLayout.NORTH)
                add(JBScrollPane(view), BorderLayout.CENTER)
            })
        }, BorderLayout.SOUTH)
    }
    override fun getPreferredFocusedComponent(): JComponent = files
}

private class GoActionChoice(project: Project, labels: List<String>) : DialogWrapper(project) {
    val choices = JBList(labels).apply {
        name = "Go refactorings"
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        selectedIndex = 0
        visibleRowCount = minOf(labels.size, 12)
    }
    init { title = "Go Refactoring"; setOKButtonText("Preview"); init() }
    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, 6)).apply {
        add(JBScrollPane(choices), BorderLayout.CENTER)
        add(JBLabel("Open all affected Go files first. Command-only actions stay in the IDE."), BorderLayout.SOUTH)
    }
    override fun getPreferredFocusedComponent(): JComponent = choices
}

private val previewTicket = Key.create<Any>("openide.go.preview")

class GoPreviewRefactoringAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val project = e.project
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        e.presentation.isEnabledAndVisible = project != null && !project.isDisposed && TrustedProjects.isProjectTrusted(project) &&
            file != null && isGoTextMateSource(file) && file.isWritable && ProjectFileIndex.getInstance(project).isInContent(file) &&
            e.getData(CommonDataKeys.EDITOR)?.isViewer == false
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        if (!traceAllowed(project) || editor.isDisposed || editor.isViewer || editor.project !== project ||
            editor.caretModel.caretCount != 1) return
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { goSessionCurrent(project, it) } ?: return hint(editor, "Wait for gopls to start.")
        if (client.initializeResult?.capabilities?.positionEncoding?.let { it != "utf-16" } == true) return
        val manager = FileEditorManager.getInstance(project)
        val docs = FileDocumentManager.getInstance()
        val open = manager.openFiles.filter(::isGoTextMateSource).mapNotNull { file ->
            val doc = docs.getCachedDocument(file) ?: return@mapNotNull null
            OpenGoFile(file, doc, file.url, doc.modificationStamp, file.modificationStamp, client.getDocumentVersion(doc))
        }
        val source = open.singleOrNull { it.document === editor.document } ?: return
        val revision = project.getService(GoVisionRevision::class.java)
        val epoch = revision.value
        val start = editor.selectionModel.selectionStart
        val end = editor.selectionModel.selectionEnd
        val caret = editor.caretModel.offset
        fun position(offset: Int): Position {
            val line = editor.document.getLineNumber(offset)
            return Position(line, offset - editor.document.getLineStartOffset(line))
        }
        val range = Range(position(start), position(end))
        val ticket = Any()
        editor.putUserData(previewTicket, ticket)
        fun live() = traceAllowed(project) && !editor.isDisposed && editor.getUserData(previewTicket) === ticket &&
            revision.value == epoch && goSessionCurrent(project, client)
        fun selectionCurrent() = live() && manager.selectedTextEditor === editor && !editor.isViewer &&
            editor.caretModel.caretCount == 1 && editor.caretModel.offset == caret &&
            editor.selectionModel.selectionStart == start && editor.selectionModel.selectionEnd == end && source.current(client)
        if (!selectionCurrent()) return
        fun stale() = hint(editor, "Go files or selection changed. Request a new preview.")
        fun preview(choice: CodeAction?, requestedName: String?) {
            if (!selectionCurrent()) return stale()
            val targetProject = project
            val label = choice?.title ?: "Rename to $requestedName"
            object : GoRecordingTask(project, "Prepare Go changes", ::live) {
                private var plan: List<GoChange>? = null
                override fun collect(check: () -> Unit) {
                    val edit = if (choice == null) {
                        val params = RenameParams().apply {
                            textDocument = client.getDocumentIdentifier(source.file)
                            position = range.start
                            this.newName = requireNotNull(requestedName)
                        }
                        client.sendRequestSync(8000) { it.textDocumentService.rename(params) }
                    } else goResolvedAction(client, choice)?.takeIf { it.goRoute() == GoEditRoute.DIRECT }?.edit
                    check()
                    if (edit != null) plan = planChanges(client, open, edit, check)
                }
                override fun onThrowable(error: Throwable) = hint(editor, "gopls could not prepare this refactoring.")
                override fun onSuccess() {
                    if (!selectionCurrent()) return stale()
                    val changes = plan ?: return hint(editor, "No safe text preview. Check conflicts and open all affected Go files. File operations and commands require native support.")
                    if (!changes.all { it.source.current(client) }) return stale()
                    if (!GoReviewDialog(targetProject, label, changes).showAndGet()) return
                    if (!selectionCurrent() || !active()) return stale()
                    var applied = false
                    val command = WriteCommandAction.writeCommandAction(targetProject).withName(label)
                    if (changes.size > 1) command.withGlobalUndo()
                    command.run<RuntimeException> {
                        if (selectionCurrent()) applied = goCommitRefactoring(changes,
                            { it.source.current(client) && it.before.contentEquals(it.source.document.immutableCharSequence) },
                            { row -> row.edits.forEach { row.source.document.replaceString(it.start, it.end, it.text) } },
                            { row -> if (row.source.document.text != row.before) row.source.document.setText(row.before) })
                    }
                    if (!applied) stale()
                }
            }.queue()
        }
        object : GoRecordingTask(project, "Find Go refactorings", ::live) {
            private var choices = emptyList<CodeAction>()
            private var rename = false
            override fun collect(check: () -> Unit) {
                choices = goSelectionActions(client, source.file, range, listOf("refactor", "source.addTest")).filter {
                    (it.kind?.startsWith("refactor.") == true || it.kind == "source.addTest") &&
                        it.title.length in 1..240 && !it.title.trimStart().startsWith("<") &&
                        it.goRoute() in setOf(GoEditRoute.DIRECT, GoEditRoute.RESOLVE)
                }.take(64)
                check()
                if (start == end && client.initializeResult?.capabilities?.renameProvider?.let { it.isRight && it.right.prepareProvider == true } == true) {
                    val params = PrepareRenameParams().apply {
                        textDocument = client.getDocumentIdentifier(source.file)
                        position = range.start
                    }
                    rename = client.sendRequestSync(4000) { it.textDocumentService.prepareRename(params) } != null
                }
            }
            override fun onThrowable(error: Throwable) = hint(editor, "Could not query gopls for this selection.")
            override fun onSuccess() {
                if (!selectionCurrent()) return stale()
                val labels = choices.map { it.title } + if (rename) listOf("Rename symbol…") else emptyList()
                if (labels.isEmpty()) return hint(editor, "No previewable Go refactoring here. Check Alt+Enter for native actions.")
                val dialog = GoActionChoice(client.project, labels)
                if (!dialog.showAndGet() || !selectionCurrent() || !active()) return
                val index = dialog.choices.selectedIndex
                if (index !in labels.indices) return
                val choice = choices.getOrNull(index)
                val name = if (choice == null) Messages.showInputDialog(client.project, "New symbol name:", "Go Rename", null, "", null)
                    ?.trim()?.takeIf { it.length in 1..256 } ?: return else null
                if (active()) preview(choice, name)
            }
        }.queue()
    }

    private fun hint(editor: Editor, text: String) {
        if (!editor.isDisposed) HintManager.getInstance().showInformationHint(editor, text)
    }
}
