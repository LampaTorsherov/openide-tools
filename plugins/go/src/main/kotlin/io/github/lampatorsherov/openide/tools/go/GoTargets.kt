package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.hint.HintManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import java.nio.file.Files
import java.nio.file.Path

internal data class GoTargetSource(val file: VirtualFile, val url: String, val fileStamp: Long, val documentStamp: Long?) {
    fun current(): Boolean {
        if (!file.isValid || file.isDirectory || file.url != url || file.modificationStamp != fileStamp) return false
        val manager = FileDocumentManager.getInstance()
        val document = manager.getCachedDocument(file)
        return if (documentStamp != null) document == null || document.modificationStamp == documentStamp
            else document == null || !manager.isDocumentUnsaved(document)
    }
}

/** Pooled worker only. One filesystem check per URI per batch, no VFS refresh under read access. */
internal class GoTargetResolver(private val client: LspClient) {
    private val sources = HashMap<String, GoTargetSource?>()
    private fun source(uri: String): GoTargetSource? {
        if (sources.containsKey(uri)) return sources[uri]
        val resolved = resolve(uri)
        sources[uri] = resolved
        return resolved
    }
    private fun resolve(uri: String): GoTargetSource? {
        val project = client.project
        if (project.isDisposed) return null
        val rawPath = goLocalTargetPath(uri, SystemInfo.isWindows) ?: return null
        val path = try { Path.of(rawPath).normalize() } catch (_: java.nio.file.InvalidPathException) { return null }
        if (!path.isAbsolute) return null
        if (!Files.isRegularFile(path)) return null
        val file = client.descriptor.findFileByUri(uri)?.takeIf { it.isValid }
            ?: LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) ?: return null
        return ReadAction.computeBlocking<GoTargetSource?, RuntimeException> {
            if (!file.isValid || file.isDirectory || !file.isInLocalFileSystem) null else {
                val document = FileDocumentManager.getInstance().getCachedDocument(file)
                GoTargetSource(file, file.url, file.modificationStamp, document?.modificationStamp)
            }
        }
    }
    fun resolve(targets: List<GoVisionQueries.Target>?): List<GoVisionQueries.Target>? =
        goResolveComplete(targets) { target ->
            com.intellij.openapi.progress.ProgressManager.checkCanceled()
            val source = source(target.uri) ?: return@goResolveComplete null
            if (target.line < 0 || target.column < 0) return@goResolveComplete null
            // If already open, reject impossible coordinates now; unopened files
            // are checked against the actual document before a jump.
            val valid = ReadAction.computeBlocking<Boolean, RuntimeException> {
                val doc = FileDocumentManager.getInstance().getCachedDocument(source.file)
                source.current() && (doc == null || goTargetPositionValid(target.line, target.column, doc.lineCount) {
                    doc.getLineEndOffset(it) - doc.getLineStartOffset(it)
                })
            }
            if (valid) target.copy(source = source) else null
        }?.distinctBy { Triple(it.source!!.file.url, it.line, it.column) }
}

/** Pooled callers only. Resolve against the editor's VirtualFile, not two
 * serialized URI strings. Local provider paths including Windows UNC, no POSIX authority rewriting. */
internal fun goUriNamesFile(client: LspClient, uri: String?, file: VirtualFile): Boolean {
    if (uri == null || !file.isValid || !file.isInLocalFileSystem || file.isDirectory) return false
    val windows = SystemInfo.isWindows
    val actual = file.path
    return goSameLocalTargetPath(uri, actual, windows) { left, right ->
        val resolved = client.descriptor.findFileByUri(uri)
        resolved == file || runCatching { Files.isSameFile(Path.of(left), Path.of(right)) }.getOrDefault(false)
    }
}

internal fun goSessionRunning(project: Project, client: LspClient): Boolean = !project.isDisposed &&
    com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project) &&
    (client.descriptor as? GoLspDescriptor)?.trustRevoked == false &&
    client.state.toString().equals("Running", true)

internal fun goSessionCurrent(project: Project, client: LspClient): Boolean = goSessionRunning(project, client) &&
    LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).any { it === client }

internal fun goTargetsOutdated(project: Project, editor: Editor) {
    if (project.isDisposed || editor.isDisposed) return
    HintManager.getInstance().showInformationHint(editor, "Go results changed; retry navigation")
    project.getService(GoVisionRevision::class.java).changed()
}

private val goTargetTicket = Key.create<Any>("openide.go.target.ticket")

internal fun goCancelPendingTarget(editor: Editor) {
    if (editor.getUserData(goTargetTicket) != null) editor.putUserData(goTargetTicket, null)
}

internal fun goBeginPendingTarget(editor: Editor): Any = Any().also { editor.putUserData(goTargetTicket, it) }
internal fun goPendingTargetCurrent(editor: Editor, ticket: Any): Boolean = editor.getUserData(goTargetTicket) === ticket

/** Both direct jumps and popup selection use the same validated snapshot.
 * Do not synchronously load an unopened target document on the UI thread. */
internal fun goNavigateTarget(project: Project, editor: Editor, client: LspClient,
                              target: GoVisionQueries.Target, current: () -> Boolean) {
    if (project.isDisposed || editor.isDisposed || FileEditorManager.getInstance(project).selectedTextEditor !== editor) return
    val ticket = goBeginPendingTarget(editor)
    val source = target.source
    if (!current() || !goSessionCurrent(project, client) || source?.current() != true) {
        goTargetsOutdated(project, editor); return
    }
    val file = source.file
    val caret = editor.caretModel.offset
    val manager = FileDocumentManager.getInstance()
    fun finish(document: Document?) {
        if (project.isDisposed || editor.isDisposed || !goPendingTargetCurrent(editor, ticket) ||
            editor.caretModel.offset != caret || !editor.contentComponent.isShowing ||
            FileEditorManager.getInstance(project).selectedTextEditor !== editor) return
        if (document == null || !current() || !goSessionCurrent(project, client) || !source.current() ||
            !goTargetPositionValid(target.line, target.column, document.lineCount) {
                document.getLineEndOffset(it) - document.getLineStartOffset(it)
            }) {
            goTargetsOutdated(project, editor); return
        }
        goCancelPendingTarget(editor)
        OpenFileDescriptor(project, file, target.line, target.column).navigate(true)
    }
    val cached = manager.getCachedDocument(file)
    if (cached != null) { finish(cached); return }
    val app = ApplicationManager.getApplication()
    app.executeOnPooledThread {
        val document = ReadAction.computeBlocking<Document?, RuntimeException> {
            if (project.isDisposed || !file.isValid || !source.current()) null else manager.getDocument(file)
        }
        app.invokeLater { finish(document) }
    }
}
