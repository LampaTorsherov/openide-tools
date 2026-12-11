package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.platform.lsp.api.customization.LspIntentionAction
import com.intellij.util.Alarm
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import java.util.concurrent.Semaphore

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
    private val app get() = ApplicationManager.getApplication()

    private fun active(project: Project): Boolean = !editor.isDisposed && !project.isDisposed &&
        editor.contentComponent.isShowing && editor.contentComponent.isFocusOwner && editor.caretModel.caretCount == 1 &&
        !editor.isViewer && document.isWritable &&
        ProbeSettings.autoUnusedImports() && TrustedProjects.isProjectTrusted(project)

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
    }

    fun offer(diagnostic: Diagnostic, message: String, stamp: Long, endOffset: Int) {
        val project = editor.project ?: return
        if (!active(project) || document.modificationStamp != stamp || diagnostic.severity != DiagnosticSeverity.Error) return
        val code = diagnostic.code?.let { if (it.isLeft) it.left else null }
        val path = goUnusedImportPath(code, diagnostic.source, message)
        if (path == null) {
            // Avoid automatic edits while another compiler/parser error is known
            // for this document snapshot. Preserve all explicit quick fixes.
            state.block(stamp); alarm.cancelAllRequests(); pending = null
            return
        }
        if (!state.accepts(stamp, endOffset)) return
        if (pending == null) {
            pending = Candidate(diagnostic, path, stamp, endOffset)
            schedule()
        }
    }

    private fun schedule() {
        alarm.cancelAllRequests()
        alarm.addRequest({ if (!running) start() }, 1000)
    }

    private fun start() {
        val candidate = pending ?: return
        pending = null
        val project = editor.project ?: return
        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        if (!active(project) || editor.selectionModel.hasSelection() || LookupManager.getActiveLookup(editor) != null ||
            document.modificationStamp != candidate.stamp || !file.isValid || !file.isWritable ||
            editor.caretModel.offset <= candidate.end || !FileDocumentManager.getInstance().isDocumentUnsaved(document) ||
            !ReadAction.compute<Boolean, RuntimeException> { ProjectFileIndex.getInstance(project).isInContent(file) } ||
            !state.begin(candidate.stamp, candidate.end)) return
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) } ?: return
        val version = client.getDocumentVersion(document)
        val revision = project.getService(GoVisionRevision::class.java)
        val epoch = revision.value
        running = true
        app.executeOnPooledThread {
            var intention: LspIntentionAction? = null
            fun snapshotValid() = !project.isDisposed && !editor.isDisposed && document.modificationStamp == candidate.stamp &&
                revision.value == epoch && client.state.toString().equals("Running", true) && client.getDocumentVersion(document) == version
            try {
                if (permits.tryAcquire()) {
                    try {
                        if (snapshotValid()) {
                            val id = client.getDocumentIdentifier(file)
                            val context = CodeActionContext(listOf(candidate.diagnostic)).apply { only = listOf("quickfix") }
                            val params = CodeActionParams(id, candidate.diagnostic.range, context)
                            val actions = client.sendRequestSync(1500) { it.textDocumentService.codeAction(params) }
                            val action = actions.orEmpty().filter { it.isRight }.map { it.right }.filter { action ->
                                action.kind == "quickfix" && action.disabled == null && action.command == null &&
                                    goDeleteImportAction(action.title, candidate.path) &&
                                    action.diagnostics.orEmpty().any { it.range == candidate.diagnostic.range && it.message == candidate.diagnostic.message } &&
                                    action.edit?.let { edit ->
                                        edit.changes.isNullOrEmpty() && edit.documentChanges?.singleOrNull()?.let { change ->
                                            change.isLeft && change.left.textDocument.uri == id.uri &&
                                                change.left.textDocument.version == version && change.left.edits.isNotEmpty()
                                        } == true
                                    } == true
                            }.singleOrNull()
                            if (action != null && snapshotValid()) {
                                val native = LspIntentionAction(client, action)
                                if (ReadAction.compute<Boolean, RuntimeException> { snapshotValid() && native.isAvailable() }) intention = native
                            }
                        }
                    } finally { permits.release() }
                }
            } catch (_: com.intellij.openapi.progress.ProcessCanceledException) {
                // No retry without another editor event.
            } catch (_: Exception) {
                // Fail closed; do not log source text, action data or credentials.
            } finally {
                app.invokeLater {
                    running = false
                    val fix = intention
                    if (fix != null && active(project) && !editor.selectionModel.hasSelection() && LookupManager.getActiveLookup(editor) == null &&
                        snapshotValid() && file.isValid && file.isWritable &&
                        editor.caretModel.offset > candidate.end && state.current(candidate.stamp) &&
                        LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).any { it === client }) {
                        CommandProcessor.getInstance().executeCommand(project, Runnable {
                            if (!snapshotValid() || !state.current(candidate.stamp) || !active(project)) return@Runnable
                            applying = true
                            try { fix.invoke(file) } finally { applying = false }
                        }, "Remove unused Go import", null, document)
                    }
                    if (pending != null && !editor.isDisposed && !project.isDisposed) schedule()
                }
            }
        }
    }

    private companion object { val permits = Semaphore(2, true) }
}
