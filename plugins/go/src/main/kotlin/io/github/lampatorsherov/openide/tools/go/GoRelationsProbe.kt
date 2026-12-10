package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClientManager
import org.eclipse.lsp4j.ImplementationParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.ReferenceContext
import org.eclipse.lsp4j.ReferenceParams

/** Manual proof of same-session relation counts and native popup navigation, not a background Code Vision provider. */
class GoRelationsProbe : DumbAwareAction() {
    private data class Target(val kind: String, val file: VirtualFile, val line: Int, val column: Int) {
        override fun toString() = "$kind — ${file.name}:${line + 1}:${column + 1}"
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        if (file.extension != "go") return
        val offset = editor.caretModel.offset
        val doc = editor.document
        val stamp = doc.modificationStamp
        val line = doc.getLineNumber(offset)
        val position = Position(line, offset - doc.getLineStartOffset(line))
        object : Task.Backgroundable(project, "Go relation probe", true) {
            private val targets = ArrayList<Target>()
            private var summary = "No running gopls session"
            override fun run(indicator: ProgressIndicator) {
                val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                    .singleOrNull { it.state.toString().equals("Running", true) } ?: return
                val id = client.getDocumentIdentifier(file)
                val refs = client.sendRequestSync(5000) { it.textDocumentService.references(ReferenceParams(id, position, ReferenceContext(false))) }
                indicator.checkCanceled()
                val impls = client.sendRequestSync(5000) { it.textDocumentService.implementation(ImplementationParams(id, position)) }
                fun add(kind: String, uri: String, pos: Position) {
                    indicator.checkCanceled()
                    client.descriptor.findFileByUri(uri)?.let { targets.add(Target(kind, it, pos.line, pos.character)) }
                }
                refs?.forEach { add("Usage", it.uri, it.range.start) }
                if (impls != null) {
                    if (impls.isLeft) impls.left.forEach { add("Implementation/interface", it.uri, it.range.start) }
                    else impls.right.forEach { add("Implementation/interface", it.targetUri, it.targetSelectionRange.start) }
                }
                summary = "${refs?.size?.toString() ?: "?"} usages · ${impls?.let { if (it.isLeft) it.left.size else it.right.size }?.toString() ?: "?"} implementations/interfaces · ${targets.size} resolved"
            }
            override fun onSuccess() {
                if (project.isDisposed || editor.isDisposed || doc.modificationStamp != stamp) return
                if (targets.isEmpty()) { Messages.showInfoMessage(project, summary, "Go relation probe"); return }
                JBPopupFactory.getInstance().createPopupChooserBuilder(targets.distinct())
                    .setTitle(summary)
                    .setItemChosenCallback { target ->
                        if (target.file.isValid && !project.isDisposed) OpenFileDescriptor(project, target.file, target.line, target.column).navigate(true)
                    }.createPopup().showInBestPositionFor(editor)
            }
            override fun onThrowable(error: Throwable) {
                if (!project.isDisposed) Messages.showErrorDialog(project, error.javaClass.name, "Go relation probe")
            }
        }.queue()
    }
}
