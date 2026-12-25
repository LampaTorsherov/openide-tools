package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel

private class LintPreview(project: Project, private val row: GoLintRow) : DialogWrapper(project) {
    init {
        title = "Preview golangci-lint Fix"
        setOKButtonText("Apply and Recheck")
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        val edit = requireNotNull(row.change)
        add(JBLabel(lintLabel("${row.issue.rule} · ${row.path}:${row.issue.line}")))
        for ((label, value) in listOf("Before" to edit.before, "After" to edit.after)) {
            add(JBLabel(label))
            add(JBScrollPane(JBTextArea(value, 3, 64).apply {
                name = "Go lint $label"
                isEditable = false
                lineWrap = true
            }))
        }
        add(JBLabel("Apply one change, save this file and check its package."))
    }
}

/** Perform disk checks off the EDT both before opening the modal preview and after confirmation. */
internal fun previewLintFix(project: Project, session: GoLintSession, batch: GoLintBatch, row: GoLintRow,
                            file: VirtualFile, current: () -> Boolean, fail: () -> Unit) {
    val path = row.path ?: return
    val source = batch.sources[path] ?: return
    val edit = row.change ?: return
    val docs = FileDocumentManager.getInstance()
    var original: Document? = null
    var version = -1L
    fun verify(apply: Boolean) {
        object : GoRecordingTask(project, "Verify golangci-lint suggestion", current) {
            private var verified: Document? = null
            private var stamp = -1L
            override fun collect(check: () -> Unit) {
                if (batch.inputs.any { (p, expected) -> check(); lintStamp(p) != expected }) return
                val expected = batch.stamps[path] ?: return
                if (lintStamp(path) != expected) return
                val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(expected.size.toInt() + 1) }
                if (bytes.size.toLong() != expected.size || lintStamp(path) != expected) return
                val disk = GoLintSource(bytes)
                if (disk.text != source.text || disk.change(row.issue) != edit) return
                verified = ReadAction.computeBlocking<Document?, RuntimeException> {
                    if (!file.isValid || file.goCoveragePath() != path || !file.isWritable ||
                        !ProjectFileIndex.getInstance(project).isInContent(file)) return@computeBlocking null
                    docs.getDocument(file)?.also { stamp = it.modificationStamp }
                }
            }
            override fun onSuccess() {
                if (!active()) return
                val doc = verified ?: return fail()
                fun valid() = active() && file.isValid && file.isWritable && file.goCoveragePath() == path &&
                    docs.getFile(doc) == file && !docs.isDocumentUnsaved(doc) && doc.modificationStamp == stamp &&
                    source.text.contentEquals(doc.immutableCharSequence) &&
                    lintDirty(listOf(batch.target), GoLintSettings.get().state, listOf(batch)).isEmpty()
                if (!valid()) return fail()
                if (!apply) {
                    original = doc
                    version = stamp
                    if (LintPreview(project, row).showAndGet() && active()) verify(true)
                    return
                }
                if (doc !== original || stamp != version) return fail()
                var changed = false
                WriteCommandAction.runWriteCommandAction(project, "Apply golangci-lint fix", null, Runnable {
                    if (valid()) {
                        doc.replaceString(edit.start, edit.end, edit.replacement)
                        changed = true
                    }
                })
                if (!changed) return fail()
                session.save(listOf(doc))
                if (docs.isDocumentUnsaved(doc)) return fail()
                session.saved(file, recheck = true)
            }
            override fun onThrowable(error: Throwable) { if (current()) fail() }
        }.queue()
    }
    verify(false)
}
