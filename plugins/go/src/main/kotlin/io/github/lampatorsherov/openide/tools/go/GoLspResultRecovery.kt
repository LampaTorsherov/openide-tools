package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.util.Alarm
import org.eclipse.lsp4j.InlayHint
import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import java.util.WeakHashMap
import java.util.concurrent.Semaphore

private fun hintLabel(hint: InlayHint): String? {
    val label = hint.label ?: return null
    return (if (label.isLeft) label.left else label.right?.joinToString("") { it.value.orEmpty() })
        ?.takeIf { it.isNotBlank() && it.length <= 512 }
}
private fun hintOffset(document: Document, position: Position): Int? {
    val line = position.line
    if (line !in 0 until document.lineCount || position.character < 0) return null
    val start = document.getLineStartOffset(line)
    if (position.character > document.getLineEndOffset(line) - start) return null
    return start + position.character
}

/** Evidence from the platform's actual Go LSP display callback, not a guess
 * based on the renderer's class. Weak document keys; no source text retained. */
@Service(Service.Level.PROJECT)
internal class GoNativeHintEvidence {
    private data class Snapshot(val stamp: Long, val labels: MutableMap<Int, MutableSet<String>> = HashMap())
    private val snapshots = WeakHashMap<Document, Snapshot>()
    fun record(file: VirtualFile, hint: InlayHint) {
        val label = hintLabel(hint) ?: return
        ReadAction.compute<Unit, RuntimeException> {
            val document = FileDocumentManager.getInstance().getCachedDocument(file) ?: return@compute
            val offset = hintOffset(document, hint.position) ?: return@compute
            synchronized(snapshots) {
                val stamp = document.modificationStamp
                val entry = snapshots[document]?.takeIf { it.stamp == stamp }
                    ?: Snapshot(stamp).also { snapshots[document] = it }
                if (entry.labels.size < 4096 || offset in entry.labels) {
                    val labels = entry.labels.getOrPut(offset) { HashSet() }
                    if (labels.size < 16) labels.add(label)
                }
            }
        }
    }
    fun labels(document: Document, offset: Int): Set<String> = synchronized(snapshots) {
        snapshots[document]?.takeIf { it.stamp == document.modificationStamp }?.labels?.get(offset)?.toSet().orEmpty()
    }
}

/** Per-editor, bounded recovery of an orphan after destructive editing. The
 * native renderer remains responsible for ordinary creation and updates.
 * A candidate requires matching gopls display evidence at its old offset and
 * label, and a successful current server snapshot before it can be disposed.
 * An actual JSON null is a successful empty result; transport failure is not. */
internal class GoLspResultRecovery(private val editor: Editor, parent: Disposable) {
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, parent)
    private data class Candidate(val label: String, val renderer: Any)
    private val pending = LinkedHashMap<Inlay<*>, Candidate>()
    private var running = false
    private val document get() = editor.document
    private val app get() = ApplicationManager.getApplication()

    fun beforeEdit(event: DocumentEvent) {
        val project = editor.project ?: return
        if (project.isDisposed || editor.isDisposed || editor.isViewer || event.oldFragment.none { !it.isWhitespace() }) return
        val start = document.getLineStartOffset(document.getLineNumber(event.offset))
        val end = document.getLineEndOffset(document.getLineNumber(event.offset + event.oldLength))
        val evidence = project.getService(GoNativeHintEvidence::class.java)
        // Observe the whole affected line so successive Backspaces do not lose
        // the original association before crossing the inlay's actual anchor.
        val inlays = editor.inlayModel.getInlineElementsInRange(start, end)
        if (inlays.size > 512) return
        for (inlay in inlays) {
            if (!inlay.isValid || inlay in pending || pending.size >= 512) continue
            val renderer = inlay.renderer
            if (!goRecoverableHintRenderer(renderer.javaClass.name)) continue
            val label = evidence.labels(document, inlay.offset).singleOrNull { goHintLabelMatches(it, renderer.toString()) }
            // Ambiguous shared renderer/position is deliberately not touched.
            if (label == null || inlays.count { it.offset == inlay.offset &&
                    goRecoverableHintRenderer(it.renderer.javaClass.name) && goHintLabelMatches(label, it.renderer.toString()) } != 1) {
                LOG.debug("Go inlay recovery: unmatched or ambiguous display evidence; renderer=${renderer.javaClass.name}, " +
                    "offset=${inlay.offset}, labels=${evidence.labels(document, inlay.offset).size}, presentationLength=${renderer.toString().length}")
                continue
            }
            pending[inlay] = Candidate(label, renderer)
            LOG.debug("Go inlay recovery: matched native display evidence")
        }
    }

    fun edited() {
        pending.keys.removeIf { !it.isValid }
        if (pending.isEmpty()) return
        schedule()
    }
    private fun schedule() {
        if (editor.isDisposed || editor.project?.isDisposed != false) return
        alarm.cancelAllRequests()
        alarm.addRequest({ if (!running) start() }, 700)
    }
    private fun start() {
        val project = editor.project ?: return
        if (project.isDisposed || editor.isDisposed) return
        pending.keys.removeIf { !it.isValid }
        if (pending.isEmpty()) return
        if (document.textLength > 2_000_000) { pending.clear(); return }
        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) }
        if (client == null) { pending.clear(); return }
        val encoding = client.initializeResult?.capabilities?.positionEncoding
        if (encoding != null && encoding != "utf-16") { pending.clear(); return }
        val stamp = document.modificationStamp
        val version = client.getDocumentVersion(document)
        val lastLine = document.lineCount - 1
        if (lastLine < 0) { pending.clear(); return }
        val range = Range(Position(0, 0), Position(lastLine, document.textLength - document.getLineStartOffset(lastLine)))
        val params = InlayHintParams(client.getDocumentIdentifier(file), range)
        running = true
        app.executeOnPooledThread {
            var result: List<InlayHint>? = null
            try {
                if (permits.tryAcquire()) {
                    try {
                        // Transform only a successful protocol response. sendRequestSync
                        // itself conflates null result, timeout and server error.
                        result = client.sendRequestSync(2500) { server ->
                            server.textDocumentService.inlayHint(params).thenApply { hints: List<InlayHint>? -> hints.orEmpty() }
                        }
                    } finally { permits.release() }
                }
            } catch (_: com.intellij.openapi.progress.ProcessCanceledException) {
                LOG.debug("Go inlay recovery: request cancelled")
            } catch (e: Exception) {
                LOG.debug("Go inlay recovery: request failed: ${e.javaClass.simpleName}")
            } finally {
                app.invokeLater {
                    running = false
                    if (project.isDisposed || editor.isDisposed) return@invokeLater
                    if (document.modificationStamp != stamp) {
                        // A newer document edit is the only reason for a trailing request.
                        if (pending.isNotEmpty()) schedule()
                        return@invokeLater
                    }
                    if (client.getDocumentVersion(document) != version || !goSessionCurrent(project, client)) {
                        pending.clear(); return@invokeLater
                    }
                    val current = result
                    if (current == null) { LOG.debug("Go inlay recovery: no successful reply"); pending.clear(); return@invokeLater }
                    // If any returned coordinates are malformed, the snapshot is
                    // not authoritative. No destructive operation in this case.
                    val positions = current.mapNotNull { hint -> hintOffset(document, hint.position)?.let { it to hintLabel(hint) } }
                    if (positions.size != current.size) { pending.clear(); return@invokeLater }
                    val byOffset = positions.groupBy({ it.first }, { it.second })
                    val obsolete = pending.filter { (inlay, candidate) ->
                        inlay.isValid && inlay.renderer === candidate.renderer &&
                            goHintLabelMatches(candidate.label, inlay.renderer.toString()) &&
                            goHintAbsent(candidate.label, byOffset[inlay.offset].orEmpty())
                    }.keys.toList()
                    pending.clear()
                    obsolete.forEach { if (it.isValid) Disposer.dispose(it) }
                    LOG.debug("Go inlay recovery: successful serverCount=${current.size}, cleared=${obsolete.size}")
                }
            }
        }
    }
    private companion object {
        val LOG = Logger.getInstance("openide.go.lsp.recovery")
        val permits = Semaphore(2, true)
    }
}
