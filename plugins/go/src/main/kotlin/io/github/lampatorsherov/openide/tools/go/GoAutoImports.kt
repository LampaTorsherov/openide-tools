package io.github.lampatorsherov.openide.tools.go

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
    private data class Candidate(val diagnostic: Diagnostic, val path: String, val stamp: Long, val end: Int, val retry: Int = 0)
    private var pending: Candidate? = null
    private val app get() = ApplicationManager.getApplication()

    private fun eligible(project: Project): Boolean = !editor.isDisposed && !project.isDisposed &&
        !editor.isViewer && document.isWritable && ProbeSettings.autoUnusedImports() && TrustedProjects.isProjectTrusted(project)
    private fun active(project: Project): Boolean = eligible(project) && editor.contentComponent.isShowing &&
        editor.contentComponent.isFocusOwner && editor.caretModel.caretCount == 1
    private val focus = object : FocusAdapter() {
        override fun focusGained(e: FocusEvent) { if (pending != null) schedule() }
    }
    init {
        editor.contentComponent.addFocusListener(focus)
        Disposer.register(parent, Disposable { editor.contentComponent.removeFocusListener(focus) })
    }

    fun reset() {
        alarm.cancelAllRequests(); pending = null
        state.userEdit(document.modificationStamp, -1, false)
    }

    fun edited(event: DocumentEvent) {
        // All user editor commands and undo/redo run on EDT. A non-EDT change
        // cannot arm the feature; its document stamp invalidates any queued work.
        if (!app.isDispatchThread) return
        alarm.cancelAllRequests(); pending = null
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
            state.block(stamp); alarm.cancelAllRequests(); pending = null
            return
        }
        LOG.debug("Auto import received compiler-confirmed unused diagnostic")
        if (!state.accepts(stamp, endOffset)) { LOG.debug("Auto import diagnostic not armed for this document stamp"); return }
        if (pending == null) {
            pending = Candidate(diagnostic, path, stamp, endOffset)
            schedule()
        }
    }

    private fun schedule(delay: Int = 1000) {
        alarm.cancelAllRequests()
        alarm.addRequest({ if (!running) start() }, delay)
    }

    private fun retry(candidate: Candidate, reason: String, started: Boolean) {
        // Retry only transient failures of the same edit; a newer diagnostic/edit
        // wins. Never retry an Undo, another compiler error, or a stale document.
        LOG.debug("Auto import deletion deferred: $reason")
        if (pending != null || candidate.retry >= 4 || document.modificationStamp != candidate.stamp) return
        if (started && !state.retry(candidate.stamp)) return
        if (!state.accepts(candidate.stamp, candidate.end)) return
        pending = candidate.copy(retry = candidate.retry + 1)
        val project = editor.project ?: return
        if (active(project)) schedule(700)
    }

    private fun start() {
        val candidate = pending ?: return
        val project = editor.project ?: return
        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        if (!eligible(project) || document.modificationStamp != candidate.stamp || !file.isValid || !file.isWritable ||
            !state.accepts(candidate.stamp, candidate.end)) { pending = null; return }
        // Losing focus (including IDE autosave on window switch) must not consume
        // an otherwise valid edit. Resume on focus, not by polling the editor.
        if (!active(project)) return
        pending = null
        if (editor.selectionModel.hasSelection() || LookupManager.getActiveLookup(editor) != null ||
            editor.caretModel.offset <= candidate.end) { retry(candidate, "editor busy", false); return }
        if (!ReadAction.compute<Boolean, RuntimeException> { ProjectFileIndex.getInstance(project).isInContent(file) }) return
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) }
        if (client == null) { retry(candidate, "server not ready", false); return }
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
                                        "sameUri=${change?.textDocument?.uri == id.uri}, version=${change?.textDocument?.version}, expectedVersion=$version, " +
                                        "diagnostics=${action.diagnostics?.size ?: 0}, edits=${change?.edits?.size ?: 0}")
                                }
                                return actions.orEmpty().filter { it.isRight }.map { it.right }.filter { action ->
                                    action.kind == "quickfix" && action.disabled == null && action.command == null &&
                                        goDeleteImportAction(action.title, candidate.path) &&
                                        action.diagnostics.orEmpty().any { it.range == diagnostic.range && it.message == diagnostic.message } &&
                                        action.edit?.let { edit ->
                                            edit.changes.isNullOrEmpty() && edit.documentChanges?.singleOrNull()?.let { change ->
                                                change.isLeft && change.left.textDocument.uri == id.uri &&
                                                    change.left.textDocument.version == version && change.left.edits.isNotEmpty()
                                            } == true
                                        } == true
                                }.singleOrNull()
                            }
                            val original = candidate.diagnostic
                            val code = original.code?.let { if (it.isLeft) it.left else null }
                            // Only rewrite a plain-text compiler diagnostic. Preserve markup diagnostics unchanged.
                            val originalText = original.message?.let { if (it.isLeft) it.left else null }
                            val normalized = originalText?.let { goImportFixDiagnosticMessage(code, original.source, it) }
                            val action = matchingAction(original) ?: if (snapshotValid() && normalized != null && normalized != originalText) {
                                // Older gopls versions match the diagnostic wording in their import-fix provider.
                                // Still require a targeted, versioned edit computed by the server, not a local deletion.
                                val compatible = Diagnostic().apply {
                                    range = original.range; message = Either.forLeft(normalized); severity = original.severity
                                    this.source = original.source; setCode(original.code)
                                }
                                matchingAction(compatible)
                            } else null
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
                    val canApply = fix != null && active(project) && !editor.selectionModel.hasSelection() && LookupManager.getActiveLookup(editor) == null &&
                        snapshotValid() && file.isValid && file.isWritable &&
                        editor.caretModel.offset > candidate.end && state.current(candidate.stamp) &&
                        LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).any { it === client }
                    if (canApply && fix != null) {
                        WriteCommandAction.runWriteCommandAction(project, "Remove unused Go import", null, Runnable {
                            if (!snapshotValid() || !state.current(candidate.stamp) || !active(project) || !file.isWritable || !document.isWritable) return@Runnable
                            applying = true
                            try {
                                // All edits were checked against this exact snapshot; reverse order preserves offsets.
                                for (edit in fix) document.replaceString(edit.start, edit.end, edit.text)
                                LOG.debug("Auto import applied ${fix.size} versioned edits")
                            } finally { applying = false }
                        })
                    } else {
                        retry(candidate, if (fix != null) "editor or project changed" else reason, true)
                    }
                    if (pending != null && active(project)) schedule()
                }
            }
        }
    }

    private companion object {
        val permits = Semaphore(2, true)
        val LOG = Logger.getInstance("openide.go.imports.auto")
    }
}
