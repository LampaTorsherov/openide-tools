package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupEvent
import com.intellij.codeInsight.lookup.LookupListener
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.SelectionEvent
import com.intellij.openapi.editor.event.SelectionListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.openapi.command.WriteCommandAction
import org.eclipse.lsp4j.TextEdit
import com.intellij.util.Alarm
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.util.concurrent.Semaphore
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent

/** Conservative opt-in automatic removal. Diagnostics initiate the work; the
 * only mutation is a versioned, single-document organize-imports edit proven
 * to delete only compiler-confirmed unused imports. No RPC on EDT. */
internal class GoAutoImports(private val editor: Editor, parent: Disposable) {
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, parent)
    private val document = editor.document
    private val state = GoAutoImportState()
    private var applying = false
    private var running = false
    private data class Candidate(val stamp: Long, var end: Int, val diagnostics: MutableMap<String, Diagnostic>)
    private var pending: Candidate? = null
    private var ready: (() -> Boolean)? = null
    private val app get() = ApplicationManager.getApplication()

    private fun eligible(project: Project): Boolean = !editor.isDisposed && !project.isDisposed &&
        !editor.isViewer && document.isWritable && ProbeSettings.autoUnusedImports() && TrustedProjects.isProjectTrusted(project)
    private fun active(project: Project): Boolean = eligible(project) && editor.contentComponent.isShowing &&
        editor.contentComponent.isFocusOwner && editor.caretModel.caretCount == 1
    private var waitingLookup: Lookup? = null
    private val lookupListener = object : LookupListener {
        override fun lookupCanceled(event: LookupEvent) { lookupClosed() }
        override fun itemSelected(event: LookupEvent) { lookupClosed() }
    }
    private fun stopWatchingLookup() {
        waitingLookup?.removeLookupListener(lookupListener)
        waitingLookup = null
    }
    private fun lookupClosed() {
        stopWatchingLookup()
        // Completion events can occur inside the insertion command. The normal
        // coalesced edit path will invalidate any plan affected by that command.
        resume()
    }
    private fun editorBusy(end: Int): Boolean {
        val lookup = LookupManager.getActiveLookup(editor)
        if (lookup !== waitingLookup) {
            stopWatchingLookup()
            waitingLookup = lookup
            lookup?.addLookupListener(lookupListener)
        }
        return lookup != null || editor.selectionModel.hasSelection() || editor.caretModel.offset <= end
    }
    private val focus = object : FocusAdapter() {
        override fun focusGained(e: FocusEvent) { resume() }
    }
    init {
        editor.contentComponent.addFocusListener(focus)
        Disposer.register(parent, Disposable {
            editor.contentComponent.removeFocusListener(focus)
            stopWatchingLookup()
        })
        editor.caretModel.addCaretListener(object : CaretListener {
            override fun caretPositionChanged(event: CaretEvent) { resume() }
            override fun caretRemoved(event: CaretEvent) { resume() }
        }, parent)
        editor.selectionModel.addSelectionListener(object : SelectionListener {
            override fun selectionChanged(e: SelectionEvent) { resume() }
        }, parent)
    }

    fun reset() {
        stopWatchingLookup()
        alarm.cancelAllRequests(); pending = null; ready = null
        state.userEdit(document.modificationStamp, -1, false)
    }

    fun edited(event: DocumentEvent) {
        // All user editor commands and undo/redo run on EDT. A non-EDT change
        // cannot arm the feature; its document stamp invalidates any queued work.
        if (!app.isDispatchThread) return
        alarm.cancelAllRequests(); pending = null; ready = null
        if (applying) {
            state.automaticEdit(document.modificationStamp, event.offset, event.oldLength, event.newLength)
            return
        }
        val project = editor.project ?: return
        if (!ProbeSettings.autoUnusedImports()) { state.userEdit(document.modificationStamp, -1, false); return }
        val undo = if (!project.isDisposed) UndoManager.getInstance(project) else null
        val eligible = active(project) && undo != null && !undo.isUndoInProgress && !undo.isRedoInProgress &&
            CommandProcessor.getInstance().currentCommand != null
        state.userEdit(document.modificationStamp, event.offset, eligible)
        LOG.debug("Auto import edit armed=$eligible")
    }

    fun offer(diagnostic: Diagnostic, message: String, stamp: Long, endOffset: Int) {
        val project = editor.project ?: return
        if (!eligible(project) || document.modificationStamp != stamp || diagnostic.severity != DiagnosticSeverity.Error) {
            LOG.debug("Auto import diagnostic skipped: enabled=${ProbeSettings.autoUnusedImports()}, currentStamp=${document.modificationStamp == stamp}, eligible=${eligible(project)}")
            return
        }
        val code = diagnostic.code?.let { if (it.isLeft) it.left else null }
        val path = goUnusedImportPath(code, diagnostic.source, message)
        if (path == null) {
            LOG.debug("Auto import diagnostic blocked by non-unused error (compiler=${diagnostic.source == "compiler"}, unusedCode=${code == "UnusedImport"})")
            // Avoid automatic edits while another compiler/parser error is known
            // for this document snapshot. Preserve all explicit quick fixes.
            state.block(stamp); alarm.cancelAllRequests(); pending = null; ready = null
            return
        }
        LOG.debug("Auto import received compiler-confirmed unused diagnostic")
        if (!state.accepts(stamp, endOffset)) { LOG.debug("Auto import diagnostic not armed for this document stamp"); return }
        if (pending == null) {
            pending = Candidate(stamp, endOffset, linkedMapOf(path to diagnostic))
            schedule()
        } else {
            pending?.takeIf { it.stamp == stamp }?.let { candidate ->
                if (candidate.diagnostics.size >= 4096 && path !in candidate.diagnostics) {
                    state.block(stamp); alarm.cancelAllRequests(); pending = null
                    return
                }
                candidate.end = maxOf(candidate.end, endOffset)
                candidate.diagnostics[path] = diagnostic
            }
        }
    }

    // A real editor/server event may resume a deferred candidate. No retry timer.
    fun resume() {
        if ((pending != null || ready != null) && !running && editor.project?.let(::eligible) == true) schedule()
    }

    private fun schedule() {
        alarm.cancelAllRequests()
        alarm.addRequest({ if (!running) start() }, 1000)
    }

    private fun start() {
        // A verified edit can wait for an actual focus/caret event without another RPC.
        ready?.let { apply ->
            if (apply()) ready = null
            return
        }
        val candidate = pending ?: return
        val project = editor.project ?: return
        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        if (!eligible(project) || document.modificationStamp != candidate.stamp || !file.isValid || !file.isWritable ||
            !state.accepts(candidate.stamp, candidate.end)) { pending = null; return }
        // Losing focus (including IDE autosave on window switch) must not consume
        // an otherwise valid edit. Resume on focus, not by polling the editor.
        if (!active(project)) return
        if (editorBusy(candidate.end)) return
        if (!ReadAction.computeBlocking<Boolean, RuntimeException> { ProjectFileIndex.getInstance(project).isInContent(file) }) { pending = null; return }
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) }
        if (client == null) return
        pending = null
        val encoding = client.initializeResult?.capabilities?.positionEncoding
        if (encoding != null && encoding != "utf-16") { LOG.debug("Auto import skipped: unsupported position encoding"); return }
        val version = client.getDocumentVersion(document)
        if (!state.begin(candidate.stamp, candidate.end)) return
        val origin = state.editOrigin(candidate.stamp) ?: return
        if (document.textLength > 2_000_000) { LOG.debug("Auto import skipped: document too large"); return }
        val documentText = document.text
        running = true
        app.executeOnPooledThread {
            var plannedEdits: List<GoImportTextEdit>? = null
            var reason = "request not admitted"
            fun snapshotValid() = !project.isDisposed && !editor.isDisposed && document.modificationStamp == candidate.stamp &&
                client.state.toString().equals("Running", true) && client.getDocumentVersion(document) == version
            try {
                if (permits.tryAcquire()) {
                    try {
                        if (snapshotValid()) {
                            reason = "no matching versioned organize-imports edit"
                            val id = client.getDocumentIdentifier(file)
                            val diagnostics = candidate.diagnostics.values.toList()
                            val context = CodeActionContext(diagnostics).apply { only = listOf("source.organizeImports") }
                            val params = CodeActionParams(id, diagnostics.first().range, context)
                            val actions = client.sendRequestSync(3000) { server ->
                                server.textDocumentService.codeAction(params).thenApply { result -> result.orEmpty() }
                            }
                            LOG.debug("Auto import organize actions received: ${actions?.size ?: -1}")
                            val action = actions.orEmpty().filter { it.isRight }.map { it.right }.filter { action ->
                                action.kind == "source.organizeImports" && action.disabled == null && action.command == null &&
                                    action.edit?.let { edit ->
                                        edit.changes.isNullOrEmpty() && edit.documentChanges?.singleOrNull()?.let { change ->
                                            change.isLeft && goUriNamesFile(client, change.left.textDocument.uri, file) &&
                                                change.left.textDocument.version == version && change.left.edits.isNotEmpty()
                                        } == true
                                    } == true
                            }.singleOrNull()
                            if (action != null && snapshotValid()) {
                                val rawEdits = action.edit.documentChanges.single().left.edits
                                val converted = rawEdits.mapNotNull { item ->
                                    // LSP4J variants use either TextEdit directly or a union with annotated edits.
                                    val raw: Any = item
                                    val edit = when (raw) {
                                        is TextEdit -> raw
                                        is Either<*, *> -> if (raw.isLeft) raw.left as? TextEdit else null
                                        else -> null
                                    } ?: return@mapNotNull null
                                    val start = goImportOffset(documentText, edit.range.start.line, edit.range.start.character) ?: return@mapNotNull null
                                    val end = goImportOffset(documentText, edit.range.end.line, edit.range.end.character) ?: return@mapNotNull null
                                    GoImportTextEdit(start, end, edit.newText.replace("\r\n", "\n"))
                                }
                                plannedEdits = if (converted.size == rawEdits.size) goValidateOrganizeImportEdits(documentText, converted, origin, candidate.diagnostics.keys) else null
                                reason = "organize edit changes more than confirmed unused imports or unsupported import layout"
                                LOG.debug("Auto import validated edit count=${plannedEdits?.size ?: 0}")
                            }
                        }
                    } finally { permits.release() }
                }
            } catch (_: com.intellij.openapi.progress.ProcessCanceledException) {
                reason = "request cancelled"
            } catch (_: Exception) {
                reason = "request failed"
            } finally {
                app.invokeLater {
                    running = false
                    if (editor.isDisposed || project.isDisposed) return@invokeLater
                    val fix = plannedEdits
                    if (fix != null && snapshotValid() && state.current(candidate.stamp)) {
                        ready = apply@{
                            if (!eligible(project) || !snapshotValid() || !state.current(candidate.stamp) ||
                                !file.isValid || !file.isWritable ||
                                LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).none { it === client }) return@apply true
                            if (!active(project) || editorBusy(candidate.end)) return@apply false
                            WriteCommandAction.runWriteCommandAction(project, "Remove unused Go import", null, Runnable {
                                if (!snapshotValid() || !state.current(candidate.stamp) || !active(project) || !file.isWritable || !document.isWritable) return@Runnable
                                applying = true
                                try {
                                    // All edits were checked against this exact snapshot; reverse order preserves offsets.
                                    for (edit in fix) document.replaceString(edit.start, edit.end, edit.text)
                                    LOG.debug("Auto import applied ${fix.size} versioned organize edits")
                                } finally { applying = false }
                            })
                            true
                        }
                        // Attempt immediately; a busy editor retains the plan until a genuine event.
                        if (ready?.invoke() == true) ready = null
                    } else {
                        LOG.debug("Auto import deletion skipped: ${if (fix != null) "editor or document changed" else reason}")
                    }
                    if (pending != null && ready == null) resume()
                }
            }
        }
    }

    private companion object {
        val permits = Semaphore(2, true)
        val LOG = Logger.getInstance("openide.go.imports.auto")
    }
}
