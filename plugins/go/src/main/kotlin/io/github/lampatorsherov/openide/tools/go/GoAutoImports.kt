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
 * only mutation is a versioned, single-document gopls Delete import quick fix.
 * No full organize-imports pass, no RPC in a highlighting pass or on EDT. */
internal class GoAutoImports(private val editor: Editor, parent: Disposable) {
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, parent)
    private val document = editor.document
    private val state = GoAutoImportState()
    private var applying = false
    private var running = false
    private data class Candidate(val diagnostic: Diagnostic, val path: String, val stamp: Long, val end: Int)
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
            pending = Candidate(diagnostic, path, stamp, endOffset)
            schedule()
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
        if (!ReadAction.compute<Boolean, RuntimeException> { ProjectFileIndex.getInstance(project).isInContent(file) }) { pending = null; return }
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
                            reason = "no matching versioned quick fix"
                            val id = client.getDocumentIdentifier(file)
                            fun sameDocument(uri: String?): Boolean = goUriNamesFile(client, uri, file)
                            val pathLog = Logger.getInstance("openide.go.lsp.paths")
                            if (pathLog.isDebugEnabled && file.isInLocalFileSystem &&
                                goLocalTargetPath(id.uri, com.intellij.openapi.util.SystemInfo.isWindows) != null) {
                                pathLog.debug("Go import request URI=${id.uri}; editor=${file.path}")
                            }
                            fun matchingAction(diagnostic: Diagnostic): org.eclipse.lsp4j.CodeAction? {
                                val context = CodeActionContext(listOf(diagnostic)).apply { only = listOf("quickfix") }
                                val params = CodeActionParams(id, diagnostic.range, context)
                                val actions = client.sendRequestSync(3000) { it.textDocumentService.codeAction(params) }
                                LOG.debug("Auto import code actions received: ${actions?.size ?: -1}")
                                if (LOG.isDebugEnabled) actions.orEmpty().filter { it.isRight }.map { it.right }.filter {
                                    goDeleteImportAction(it.title, candidate.path)
                                }.forEach { action ->
                                    val change = action.edit?.documentChanges?.singleOrNull()?.takeIf { it.isLeft }?.left
                                    LOG.debug("Auto import targeted action: kind=${action.kind == "quickfix"}, command=${action.command != null}, " +
                                        "sameUri=${sameDocument(change?.textDocument?.uri)}, rawUriEqual=${change?.textDocument?.uri == id.uri}, version=${change?.textDocument?.version}, expectedVersion=$version, " +
                                        "diagnostics=${action.diagnostics?.size ?: 0}, diagnosticMatch=${action.diagnostics.orEmpty().any { it.range == diagnostic.range && it.message == diagnostic.message }}, " +
                                        "disabled=${action.disabled != null}, mapChanges=${action.edit?.changes?.size ?: 0}, documentChanges=${action.edit?.documentChanges?.size ?: 0}, edits=${change?.edits?.size ?: 0}")
                                }
                                return actions.orEmpty().filter { it.isRight }.map { it.right }.filter { action ->
                                    action.kind == "quickfix" && action.disabled == null && action.command == null &&
                                        goDeleteImportAction(action.title, candidate.path) &&
                                        action.diagnostics.orEmpty().any { it.range == diagnostic.range && it.message == diagnostic.message } &&
                                        action.edit?.let { edit ->
                                            edit.changes.isNullOrEmpty() && edit.documentChanges?.singleOrNull()?.let { change ->
                                                change.isLeft && sameDocument(change.left.textDocument.uri) &&
                                                    change.left.textDocument.version == version && change.left.edits.isNotEmpty()
                                            } == true
                                        } == true
                                }.singleOrNull()
                            }
                            val action = matchingAction(candidate.diagnostic)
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
                                plannedEdits = if (converted.size == rawEdits.size) goValidateImportEdits(documentText, converted, origin) else null
                                reason = "invalid or empty versioned edit ranges"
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
                                    LOG.debug("Auto import applied ${fix.size} versioned edits")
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
