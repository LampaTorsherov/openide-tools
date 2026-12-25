package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.actionsOnSave.impl.ActionsOnSaveManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileDocumentManagerListenerBackgroundable
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.file.Path

/** The target SDK publishes the completed write on the backgroundable topic. */
class GoLintSaveListener(private val project: Project) : FileDocumentManagerListenerBackgroundable {
    override fun afterDocumentSaved(document: Document) {
        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        if (project.isDisposed || !file.isInLocalFileSystem || file.extension != "go") return
        val settings = GoLintSettings.get().state
        if (!settings.active || !settings.onSave) return
        val session = project.getServiceIfCreated(GoLintSession::class.java)
        if (session?.saving == true) return
        val app = ApplicationManager.getApplication()
        fun enqueue() {
            if (!project.isDisposed && settings === GoLintSettings.get().state && lintSaveEligible(project, file))
                project.getService(GoLintSession::class.java).saved(file)
        }
        if (app.isDispatchThread) enqueue() else app.invokeLater { enqueue() }
    }
}

private fun lintSaveEligible(project: Project, file: VirtualFile) = traceAllowed(project) && file.isValid &&
    file.isInLocalFileSystem && isGoTextMateSource(file) && isLocalProject(project) && isDedicatedGoProject(project) &&
    ProjectFileIndex.getInstance(project).isInContent(file)

@Service(Service.Level.PROJECT)
internal class GoLintSession(private val project: Project, private val scope: CoroutineScope) : Disposable {
    var pane: GoLintView? = null
    val processLock = Any()
    @Volatile var saving = false
        private set
    private val pending = linkedMapOf<Path, VirtualFile>()
    private var debounce: Job? = null
    private var ready = false
    val pendingSave get() = pending.isNotEmpty()
    private val watcher = watchGoRecording(project) {
        ApplicationManager.getApplication().invokeLater { clear() }
    }

    fun save(documents: List<Document>) {
        saving = true
        try { documents.forEach(FileDocumentManager.getInstance()::saveDocument) }
        finally { saving = false }
    }

    fun saved(file: VirtualFile, recheck: Boolean = false) {
        val settings = GoLintSettings.get().state
        if (saving || !settings.active || !settings.onSave && !recheck || !lintSaveEligible(project, file)) return
        val dir = file.parent?.goCoveragePath()?.takeIf { it.parent != null } ?: return
        if (dir !in pending && pending.size >= 64) return
        pending[dir] = file
        debounce?.cancel()
        ready = false
        debounce = scope.launch(Dispatchers.EDT) {
            delay(350)
            if (!traceAllowed(project) || GoLintSettings.get().state !== settings) return@launch
            project.getService(ActionsOnSaveManager::class.java)?.awaitPendingActions()
            ready = true
            drain()
        }
    }

    fun drain() {
        if (!ready || pending.isEmpty() || !traceAllowed(project) || pane?.busy == true) return
        val targets = pending.mapNotNull { (dir, file) ->
            if (lintSaveEligible(project, file) && file.parent?.goCoveragePath() == dir &&
                !lintDirty(listOf(GoLintTarget(dir, false)), GoLintSettings.get().state, emptyList()).any())
                GoLintTarget(dir, false) else null
        }
        pending.clear()
        ready = false
        if (targets.isNotEmpty()) showGoLint(project, targets, automatic = true)
    }

    fun manual(targets: List<GoLintTarget>) {
        pending.keys.removeIf { dir -> targets.any { dir == it.dir || it.module && dir.startsWith(it.dir) } }
        if (pending.isEmpty()) stop()
    }
    fun stop() {
        debounce?.cancel()
        debounce = null
        pending.clear()
        ready = false
    }
    fun clear() { stop(); pane?.clear() }
    fun invalidate() { stop(); pane?.changed(null) }
    override fun dispose() { watcher.disconnect(); stop() }
}

internal fun lintRelevant(path: Path, scopes: List<GoLintTarget>): Boolean {
    val name = path.fileName?.toString() ?: return false
    val config = name in setOf("go.mod", "go.sum", "go.work", "go.work.sum") || name.startsWith(".golangci.")
    return scopes.any { it.dir.startsWith(path) || config && it.dir.startsWith(path.parent) ||
        (config || name.endsWith(".go")) && it.owns(path) }
}

internal fun lintDirty(scopes: List<GoLintTarget>, options: GoLintOptions, previous: List<GoLintBatch>): List<Document> {
    val documents = FileDocumentManager.getInstance()
    return documents.unsavedDocuments.filter { doc ->
        val path = documents.getFile(doc)?.goCoveragePath() ?: return@filter false
        lintRelevant(path, scopes) || previous.any { it.target in scopes && path in it.inputs } ||
            (options.config == GoLintConfig.FILE && path == goAbsoluteHostPath(options.file))
    }
}
