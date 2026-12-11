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
                if (events.any { (it is VFileDeleteEvent || it is VFileMoveEvent ||
                        it is VFilePropertyChangeEvent && it.propertyName == "name") && it.file?.let(::relevant) == true }) changed()
            }
            override fun after(events: List<VFileEvent>) {
                if (events.any { event ->
                        (event !is VFilePropertyChangeEvent || event.propertyName == "name") &&
                            event.file?.let(::relevant) == true
                    }) changed()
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

    fun changed() {
        if (closed || project.isDisposed) return
        epoch.incrementAndGet()
        if (queued.compareAndSet(false, true)) ApplicationManager.getApplication().invokeLater {
            queued.set(false)
            if (!closed && !project.isDisposed) GoEditorDecorations.projectChanged(project)
        }
    }

    override fun dispose() { closed = true; epoch.incrementAndGet() }
}
