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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** A project epoch, not a second index. Old locations become unusable immediately;
 * the existing editor debounce coalesces actual recomputation. */
@Service(Service.Level.PROJECT)
internal class GoVisionRevision(private val project: Project) : Disposable {
    val sessions = GoVisionSessions { GoEditorDecorations.refresh(project) }
    private val epoch = AtomicLong()
    private val queued = AtomicBoolean()
    @Volatile private var closed = false
    val value: Long get() = epoch.get()

    init {
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
                if (relevant(file)) changed()
            }
        }, this)
        project.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun before(events: List<VFileEvent>) {
                if (events.any { event ->
                    (event is VFileDeleteEvent || event is VFileMoveEvent ||
                        event is VFilePropertyChangeEvent && event.propertyName == "name") &&
                        event.file?.let { relevant(it) || relevantParent(it) } == true
                }) changed(discardTargets = true)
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
                }) changed(discardTargets = events.any { it is VFileCreateEvent || it is VFileCopyEvent ||
                    it is VFileMoveEvent || it is VFilePropertyChangeEvent && it.propertyName == "name" })
            }
        })
    }

    private fun relevant(file: VirtualFile): Boolean {
        if (closed || project.isDisposed || !file.isValid) return false
        if (!file.isDirectory && !goVisionRelevantName(file.name)) return false
        return ReadAction.computeBlocking<Boolean, RuntimeException> {
            !closed && !project.isDisposed && file.isValid && ProjectFileIndex.getInstance(project).isInProject(file)
        }
    }

    private fun relevantParent(file: VirtualFile): Boolean = file.parent?.let(::relevant) == true &&
        (file.isDirectory || goVisionRelevantName(file.name))

    private val discardRequested = AtomicBoolean()
    fun changed(discardTargets: Boolean = false) {
        if (closed || project.isDisposed) return
        epoch.incrementAndGet()
        if (discardTargets) discardRequested.set(true)
        if (queued.compareAndSet(false, true)) ApplicationManager.getApplication().invokeLater {
            queued.set(false)
            if (!closed && !project.isDisposed) {
                GoEditorDecorations.projectChanged(project, discardRequested.getAndSet(false))
            }
        }
    }

    override fun dispose() { closed = true; epoch.incrementAndGet() }
}
