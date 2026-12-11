package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.platform.lsp.api.LspClient
import com.intellij.util.Alarm
import org.eclipse.lsp4j.DidChangeWatchedFilesParams
import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.FileEvent
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** A project epoch, not a second index. Old locations become unusable immediately;
 * the existing editor debounce coalesces actual recomputation. */
@Service(Service.Level.PROJECT)
internal class GoVisionRevision(private val project: Project) : Disposable {
    private val epoch = AtomicLong()
    private val queued = AtomicBoolean()
    private val settle = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
    private val missingLock = Any()
    private var missingEpoch = -1L
    private val reportedMissing = HashSet<String>()
    @Volatile private var closed = false
    val value: Long get() = epoch.get()

    init {
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
                if (relevant(file)) changed(settleAfter = true)
            }
        }, this)
        project.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun before(events: List<VFileEvent>) {
                if (events.any { event ->
                    (event is VFileDeleteEvent || event is VFileMoveEvent ||
                        event is VFilePropertyChangeEvent && event.propertyName == "name") &&
                        event.file?.let { relevant(it) || relevantParent(it) } == true
                }) changed(settleAfter = true, discardTargets = true)
            }
            override fun after(events: List<VFileEvent>) {
                if (events.any { event ->
                    when (event) {
                        is VFileCreateEvent -> relevant(event.parent) &&
                            (event.isDirectory || goVisionRelevantName(event.childName))
                        is VFileCopyEvent -> relevant(event.newParent) &&
                            (event.file.isDirectory || goVisionRelevantName(event.newChildName))
                        is VFileDeleteEvent -> false // old membership captured in before()
                        is VFilePropertyChangeEvent -> event.propertyName == "name" &&
                            event.file.let { relevant(it) || relevantParent(it) }
                        else -> event.file?.let(::relevant) == true
                    }
                }) changed(settleAfter = true, discardTargets = events.any { it is VFileCreateEvent || it is VFileCopyEvent ||
                    it is VFileMoveEvent || it is VFilePropertyChangeEvent && it.propertyName == "name" })
            }
        })
    }

    private fun relevant(file: VirtualFile): Boolean {
        if (closed || project.isDisposed || !file.isValid) return false
        if (!file.isDirectory && !goVisionRelevantName(file.name)) return false
        return ReadAction.compute<Boolean, RuntimeException> {
            !closed && !project.isDisposed && file.isValid && ProjectFileIndex.getInstance(project).isInProject(file)
        }
    }

    private fun relevantParent(file: VirtualFile): Boolean = file.parent?.let(::relevant) == true &&
        (file.isDirectory || goVisionRelevantName(file.name))

    /** Reconcile a verified absent project file with the same gopls session.
     * Do not fabricate deletion events for inaccessible files or external roots. */
    fun reportMissing(client: LspClient, uri: String, path: Path) {
        val base = project.basePath?.let { runCatching { Path.of(it).normalize() }.getOrNull() } ?: return
        if (!path.startsWith(base) || !goVisionRelevantName(path.fileName.toString()) || !goSessionCurrent(project, client)) return
        val send = synchronized(missingLock) {
            if (missingEpoch != value) { missingEpoch = value; reportedMissing.clear() }
            reportedMissing.size < 128 && reportedMissing.add(uri)
        }
        if (send) client.sendNotification { it.workspaceService.didChangeWatchedFiles(
            DidChangeWatchedFilesParams(listOf(FileEvent(uri, FileChangeType.Deleted)))) }
    }

    private val settleRequested = AtomicBoolean()
    private val discardRequested = AtomicBoolean()
    fun changed(settleAfter: Boolean = false, discardTargets: Boolean = false) {
        if (closed || project.isDisposed) return
        epoch.incrementAndGet()
        if (settleAfter) settleRequested.set(true)
        if (discardTargets) discardRequested.set(true)
        if (queued.compareAndSet(false, true)) ApplicationManager.getApplication().invokeLater {
            queued.set(false)
            if (!closed && !project.isDisposed) {
                GoEditorDecorations.projectChanged(project, discardRequested.getAndSet(false))
                if (settleRequested.getAndSet(false)) {
                    settle.cancelAllRequests()
                    val expected = value
                    // One trailing reconciliation after the last edit/VFS event;
                    // never a periodic poll or a server restart.
                    settle.addRequest({ if (!closed && value == expected) changed() }, 1400)
                }
            }
        }
    }

    override fun dispose() { closed = true; epoch.incrementAndGet() }
}
