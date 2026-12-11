package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.platform.lsp.api.LspClientManager
import org.eclipse.lsp4j.ImplementationParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.ReferenceContext
import org.eclipse.lsp4j.ReferenceParams

/** Manual proof of same-session relation counts and native popup navigation, not a background Code Vision provider. */
class GoRelationsProbe : DumbAwareAction() {
    private data class Target(val kind: String, val target: GoVisionQueries.Target) {
        override fun toString() = "$kind — $target"
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        if (file.extension != "go") return
        val offset = editor.caretModel.offset
        val doc = editor.document
        val stamp = doc.modificationStamp
        val revision = project.getService(GoVisionRevision::class.java).value
        val line = doc.getLineNumber(offset)
        val position = Position(line, offset - doc.getLineStartOffset(line))
        object : Task.Backgroundable(project, "Go relation probe", true) {
            private val targets = ArrayList<Target>()
            private var session: com.intellij.platform.lsp.api.LspClient? = null
            private var summary = "No running gopls session"
            override fun run(indicator: ProgressIndicator) {
                val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                    .singleOrNull { it.state.toString().equals("Running", true) } ?: return
                session = client
                val resolver = GoTargetResolver(client)
                val id = client.getDocumentIdentifier(file)
                val refs = client.sendRequestSync(5000) { it.textDocumentService.references(ReferenceParams(id, position, ReferenceContext(false))) }
                indicator.checkCanceled()
                val impls = client.sendRequestSync(5000) { it.textDocumentService.implementation(ImplementationParams(id, position)) }
                fun add(kind: String, uri: String, pos: Position) {
                    indicator.checkCanceled()
                    resolver.resolve(listOf(GoVisionQueries.Target(uri, pos.line, pos.character)))?.singleOrNull()
                        ?.let { targets.add(Target(kind, it)) }
                }
                refs?.forEach { add("Usage", it.uri, it.range.start) }
                if (impls != null) {
                    if (impls.isLeft) impls.left.forEach { add("Implementation/interface", it.uri, it.range.start) }
                    else impls.right.forEach { add("Implementation/interface", it.targetUri, it.targetSelectionRange.start) }
                }
                summary = "${refs?.size?.toString() ?: "?"} usages · ${impls?.let { if (it.isLeft) it.left.size else it.right.size }?.toString() ?: "?"} implementations/interfaces · ${targets.size} resolved"
            }
            override fun onSuccess() {
                val client = session
                fun current() = !project.isDisposed && !editor.isDisposed && doc.modificationStamp == stamp &&
                    project.getService(GoVisionRevision::class.java).value == revision && client?.let { goSessionCurrent(project, it) } == true
                if (!current()) return
                if (targets.isEmpty()) { Messages.showInfoMessage(project, summary, "Go relation probe"); return }
                JBPopupFactory.getInstance().createPopupChooserBuilder(targets.distinct())
                    .setTitle(summary)
                    .setItemChosenCallback { target ->
                        if (client != null) goNavigateTarget(project, editor, client, target.target, ::current)
                    }.createPopup().showInBestPositionFor(editor)
            }
            override fun onThrowable(error: Throwable) {
                if (!project.isDisposed) Messages.showErrorDialog(project, error.javaClass.name, "Go relation probe")
            }
        }.queue()
    }
}
