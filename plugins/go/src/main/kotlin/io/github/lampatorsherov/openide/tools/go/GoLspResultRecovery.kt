package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.util.Alarm
import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range

/** Optional, bounded diagnostic of the actual server result after a destructive edit.
 * No more automatic whole-session cache resets (dev.25 did not cure the orphan).
 * All native hints are still provided by the existing platform LSP integration. */
@Service(Service.Level.PROJECT)
internal class GoLspResultRecovery(private val project: Project) : Disposable {
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
    private var running = false
    fun edited(editor: Editor) {
        if (!LOG.isDebugEnabled) return
        alarm.cancelAllRequests()
        alarm.addRequest({
            if (running || project.isDisposed || editor.isDisposed) return@addRequest
            val document = editor.document
            val file = FileDocumentManager.getInstance().getFile(document) ?: return@addRequest
            val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                .singleOrNull { it.state.toString().equals("Running", true) } ?: return@addRequest
            val stamp = document.modificationStamp
            val version = client.getDocumentVersion(document)
            val lastLine = document.lineCount - 1
            val range = Range(Position(0, 0), Position(lastLine, document.textLength - document.getLineStartOffset(lastLine)))
            val params = InlayHintParams(client.getDocumentIdentifier(file), range)
            running = true
            ApplicationManager.getApplication().executeOnPooledThread {
                try {
                    val result = client.sendRequestSync(2500) { it.textDocumentService.inlayHint(params) }
                    ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed && !editor.isDisposed && document.modificationStamp == stamp &&
                            client.getDocumentVersion(document) == version) {
                            val hints = editor.inlayModel.getInlineElementsInRange(0, document.textLength)
                            LOG.debug("Go inlay snapshot: serverCount=${result?.size ?: -1} (-1=null or failed request), editorCount=${hints.size}, " +
                                "renderers=${hints.map { it.renderer.javaClass.name }.distinct().joinToString()}")
                        }
                    }
                } catch (_: com.intellij.openapi.progress.ProcessCanceledException) {
                    LOG.debug("Go inlay snapshot request cancelled")
                } catch (e: Exception) {
                    LOG.debug("Go inlay snapshot request failed: ${e.javaClass.simpleName}")
                } finally {
                    ApplicationManager.getApplication().invokeLater { running = false }
                }
            }
        }, 700)
    }
    override fun dispose() = Unit
    private companion object { val LOG = Logger.getInstance("openide.go.lsp.recovery") }
}
