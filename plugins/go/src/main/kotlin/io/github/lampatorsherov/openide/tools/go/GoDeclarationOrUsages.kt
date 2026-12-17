package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.hint.HintManager
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.Task
import com.intellij.openapi.util.Key
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.ui.awt.RelativePoint
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.ReferenceContext
import org.eclipse.lsp4j.ReferenceParams
import java.awt.event.MouseEvent

/** Narrow override of the existing action ID: no new keymap or mouse listener.
 * Resolve one concrete local Go definition through the existing guarded target path.
 * Delegate other targets to the platform; only a server-confirmed self-definition takes the references branch. */
class GoDeclarationOrUsages : GotoDeclarationAction() {
    private fun native(e: AnActionEvent) = super.actionPerformed(e)

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return native(e)
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return native(e)
        val doc = editor.document
        val file = FileDocumentManager.getInstance().getFile(doc) ?: return native(e)
        if (!isGoTextMateSource(file) || editor.isDisposed || project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return native(e)
        goCancelPendingTarget(editor)
        goCancelDeclaration(editor)
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) } ?: return native(e)
        val mouse = (e.inputEvent as? MouseEvent)?.takeIf { e.place == ActionPlaces.MOUSE_SHORTCUT }
        val caret = editor.caretModel.offset
        val offset = if (mouse != null) editor.logicalPositionToOffset(
            editor.xyToLogicalPosition(RelativePoint(mouse).getPoint(editor.contentComponent))) else caret
        // Keyboard navigation also works with the caret just after an identifier.
        val span = goHoverSpan(doc.charsSequence, offset)
            ?: (if (mouse == null) goHoverSpan(doc.charsSequence, offset - 1)?.takeIf { it.end == offset } else null)
            ?: return native(e)
        val request = GoNavigationRequest()
        editor.putUserData(goDeclarationRequestKey, request)
        val line = doc.getLineNumber(span.start)
        val pos = Position(line, span.start - doc.getLineStartOffset(line))
        val query = GoNavigationPosition(pos.line, pos.character)
        val stamp = doc.modificationStamp
        val revision = project.getService(GoVisionRevision::class.java)
        val epoch = revision.value
        val hadFocus = editor.contentComponent.isFocusOwner
        val name = doc.charsSequence.subSequence(span.start, span.end).toString()
        fun live() = !project.isDisposed && !editor.isDisposed && isGoTextMateSource(file) && TrustedProjects.isProjectTrusted(project) && editor.contentComponent.isShowing &&
            FileEditorManager.getInstance(project).selectedTextEditor === editor &&
            doc.modificationStamp == stamp && editor.caretModel.offset == caret && request.current && editor.getUserData(goDeclarationRequestKey) === request &&
            (!hadFocus || editor.contentComponent.isFocusOwner)
        fun sameSession() = goSessionCurrent(project, client)
        fun targetsCurrent() = !project.isDisposed && !editor.isDisposed && isGoTextMateSource(file) && TrustedProjects.isProjectTrusted(project) &&
            doc.modificationStamp == stamp && revision.value == epoch && request.current && editor.getUserData(goDeclarationRequestKey) === request && sameSession()
        object : Task.Backgroundable(project, "Go declaration or usages", true) {
            private var declaration = false
            private var builtin = false
            private var staleTargets = false
            private var targets: List<GoVisionQueries.Target>? = null
            private var directDefinition: GoVisionQueries.Target? = null
            override fun run(indicator: ProgressIndicator) {
                if (!request.attach(indicator::cancel)) return
                try {
                    if (!targetsCurrent()) return
                    val id = client.getDocumentIdentifier(file)
                    val definitions = client.sendRequestSync(2500) { it.textDocumentService.definition(DefinitionParams(id, pos)) }
                    indicator.checkCanceled()
                    fun self(uri: String, start: Position): Boolean = isGoDeclarationPosition(
                        goUriNamesFile(client, uri, file),
                        query, GoNavigationPosition(start.line, start.character))
                    declaration = definitions?.let { result ->
                        if (result.isLeft) result.left.size == 1 && result.left.any { self(it.uri, it.range.start) }
                        else result.right.size == 1 && result.right.any { self(it.targetUri, it.targetSelectionRange.start) }
                    } == true
                    val hasDefinition = definitions?.let { if (it.isLeft) it.left.isNotEmpty() else it.right.isNotEmpty() } == true
                    val nonGoTarget = definitions?.let { result ->
                        if (result.isLeft) result.left.any { !it.uri.endsWith(".go", true) }
                        else result.right.any { !it.targetUri.endsWith(".go", true) }
                    } == true
                    builtin = isGoBuiltinSource(project, file)
                    if (!declaration && (builtin || goNeedsFunctionDeclarationFallback(hasDefinition, nonGoTarget)) && doc.modificationStamp == stamp) {
                        declaration = goFunctionSymbolAt(client, file, pos, 1200) != null
                    }
                    indicator.checkCanceled()
                    if (!targetsCurrent()) return
                    if (!declaration) {
                        val raw = definitions?.let { result ->
                            if (result.isLeft) result.left.singleOrNull()?.let { GoVisionQueries.Target(it.uri, it.range.start.line, it.range.start.character) }
                            else result.right.singleOrNull()?.let { GoVisionQueries.Target(it.targetUri, it.targetSelectionRange.start.line, it.targetSelectionRange.start.character) }
                        }
                        if (raw != null && raw.uri.endsWith(".go", true)) {
                            directDefinition = GoTargetResolver(client).resolve(listOf(raw))?.singleOrNull()
                            staleTargets = directDefinition == null
                        }
                        return
                    }
                    // gopls does not support universe references. Do not query the
                    // documentation pseudo-package as if it represented actual usages.
                    if (builtin) return
                    val refs = client.sendRequestSync(5000) { it.textDocumentService.references(ReferenceParams(id, pos, ReferenceContext(false))) }
                    indicator.checkCanceled()
                    val raw = refs?.filterNot { self(it.uri, it.range.start) }
                        ?.map { GoVisionQueries.Target(it.uri, it.range.start.line, it.range.start.character) }
                    targets = raw?.let { GoTargetResolver(client).resolve(it) }
                    staleTargets = raw != null && targets == null
                } finally {
                    request.complete()
                }
            }
            override fun onSuccess() {
                if (!live()) return
                if (!targetsCurrent()) { HintManager.getInstance().showInformationHint(editor, "Go source changed; retry navigation"); return }
                if (!declaration) {
                    val target = directDefinition
                    if (target != null) goNavigateTarget(project, editor, client, target, ::targetsCurrent)
                    else if (staleTargets) goTargetsOutdated(project, editor)
                    else native(e)
                    return
                }
                val usages = targets
                when {
                    builtin && usages.isNullOrEmpty() -> HintManager.getInstance().showInformationHint(editor, "Built-in usages are not supported by gopls")
                    staleTargets -> goTargetsOutdated(project, editor)
                    usages == null -> HintManager.getInstance().showErrorHint(editor, "Go usages unavailable")
                    usages.isEmpty() -> HintManager.getInstance().showInformationHint(editor, "No usages found")
                    usages.size == 1 -> goNavigateTarget(project, editor, client, usages.single(), ::targetsCurrent)
                    else -> GoVisionQueries.showTargets(project, editor, client, usages, "Usages of $name (${usages.size})", mouse, span.start, ::targetsCurrent)
                }
            }
            override fun onThrowable(error: Throwable) {
                if (error is ProcessCanceledException || !live()) return
                if (!targetsCurrent()) { goTargetsOutdated(project, editor); return }
                if (declaration) HintManager.getInstance().showErrorHint(editor, "Go usages unavailable") else native(e)
            }
        }.queue()
    }
}

internal val goDeclarationRequestKey = Key.create<GoNavigationRequest>("openide.go.navigation.request")

internal fun goCancelDeclaration(editor: Editor, onlyPending: Boolean = false) {
    editor.getUserData(goDeclarationRequestKey)?.cancel(onlyPending)
    if (!onlyPending) editor.putUserData(goDeclarationRequestKey, null)
}
