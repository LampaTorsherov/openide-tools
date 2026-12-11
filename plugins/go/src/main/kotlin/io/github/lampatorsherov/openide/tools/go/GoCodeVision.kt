package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.codeVision.CodeVisionAnchorKind
import com.intellij.codeInsight.codeVision.CodeVisionEntry
import com.intellij.codeInsight.codeVision.CodeVisionProvider
import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering
import com.intellij.codeInsight.codeVision.settings.CodeVisionGroupSettingProvider
import com.intellij.codeInsight.codeVision.ui.model.ClickableTextCodeVisionEntry
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.TextRange
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.ui.awt.RelativePoint
import org.eclipse.lsp4j.*
import java.awt.Point
import java.awt.event.MouseEvent

internal enum class GoLensKind(val providerId: String) {
    USAGES("openide.go.usages"), IMPLEMENTATIONS("openide.go.implementations")
}

/** Native Code Vision is only a cache consumer. Never wait for gopls in a
 * platform highlighting/read-action pass. The editor lifecycle owns the worker. */
open class GoCodeVision(private val implementations: Boolean = false) : CodeVisionProvider<GoCodeVision.View>, DumbAware {
    data class View(val first: Int, val last: Int, val stamp: Long, val revision: Long) {
        fun covers(other: View) = stamp == other.stamp && revision == other.revision && first <= other.first && last >= other.last
    }
    private val kind get() = if (implementations) GoLensKind.IMPLEMENTATIONS else GoLensKind.USAGES
    override val id get() = kind.providerId
    override val name get() = if (implementations) "Go implementations" else "Go usages"
    override val groupId get() = kind.providerId
    override val relativeOrderings: List<CodeVisionRelativeOrdering> = emptyList()
    override val defaultAnchor = CodeVisionAnchorKind.Top
    override fun precomputeOnUiThread(editor: Editor): View = capture(editor)
    override fun computeForEditor(editor: Editor, uiData: View): List<Pair<TextRange, CodeVisionEntry>> =
        GoEditorDecorations.entries(editor, uiData, kind)
    companion object {
        internal fun capture(editor: Editor): View {
            val area = editor.scrollingModel.visibleArea
            val first = editor.xyToLogicalPosition(Point(area.x, area.y)).line.coerceAtLeast(0)
            val last = editor.xyToLogicalPosition(Point(area.x, area.y + area.height)).line.coerceAtLeast(first)
            // A small stable viewport bucket prevents re-querying merely because
            // Code Vision itself has changed the height of a few editor lines.
            return View(first / 16 * 16, (last / 16 + 1) * 16 - 1, editor.document.modificationStamp,
                if (FileDocumentManager.getInstance().getFile(editor.document)?.extension == "go")
                    editor.project?.getService(GoVisionRevision::class.java)?.value ?: 0L else 0L)
        }
    }
}
class GoImplementationsVision : GoCodeVision(true)
class GoCodeVisionGroup : CodeVisionGroupSettingProvider {
    override val groupId = GoLensKind.USAGES.providerId
    override val groupName = "Go usages"
}
class GoImplementationsVisionGroup : CodeVisionGroupSettingProvider {
    override val groupId = GoLensKind.IMPLEMENTATIONS.providerId
    override val groupName = "Go implementations"
}

internal object GoVisionQueries {
    data class Target(val uri: String, val line: Int, val column: Int, val source: GoTargetSource? = null) {
        override fun toString() = "${source?.file?.name ?: uri.substringAfterLast('/')}:${line + 1}:${column + 1}"
    }
    data class Hit(val offset: Int, val line: Int, val forward: Boolean, val targets: List<Target>)
    data class Result(val view: GoCodeVision.View, val client: LspClient?, val hits: List<Hit>,
                      val remaining: List<Declaration> = emptyList(), val unavailable: Boolean = false)
    data class Declaration(val position: Position, val relation: Boolean, val forward: Boolean, val attempt: Int = 0)

    fun showTargets(project: Project, editor: Editor, client: LspClient, targets: List<Target>, title: String, mouse: MouseEvent?, offset: Int, current: () -> Boolean = { true }) {
        if (targets.isEmpty() || editor.isDisposed || project.isDisposed) return
        if (!current() || !goSessionCurrent(project, client) || targets.any { it.source?.current() != true }) {
            goTargetsOutdated(project, editor); return
        }
        val popup = JBPopupFactory.getInstance().createPopupChooserBuilder(targets).setTitle(title)
            .setItemChosenCallback { target -> goNavigateTarget(project, editor, client, target, current) }.createPopup()
        if (mouse != null) popup.show(RelativePoint(mouse))
        else popup.show(RelativePoint(editor.contentComponent, editor.offsetToXY(offset.coerceIn(0, editor.document.textLength))))
    }

    fun isCurrent(project: Project, editor: Editor, result: Result): Boolean =
        !project.isDisposed && !editor.isDisposed && editor.document.modificationStamp == result.view.stamp &&
            project.getService(GoVisionRevision::class.java).value == result.view.revision &&
            result.client?.let { goSessionCurrent(project, it) } == true

    fun entries(editor: Editor, kind: GoLensKind, result: Result, positions: List<Pair<Hit, Int>>): List<Pair<TextRange, CodeVisionEntry>> {
        val project = editor.project ?: return emptyList()
        val client = result.client ?: return emptyList()
        if (editor.isDisposed || project.isDisposed) return emptyList()
        return positions.map { (hit, offset) ->
            val count = hit.targets.size
            val title = when {
                kind == GoLensKind.USAGES -> "$count usage${if (count == 1) "" else "s"}"
                hit.forward -> "$count implementation${if (count == 1) "" else "s"}"
                else -> "$count interface${if (count == 1) "" else "s"}"
            }
            val entry = ClickableTextCodeVisionEntry(title, kind.providerId, { mouse, ed ->
                if (!isCurrent(project, ed, result)) goTargetsOutdated(project, ed)
                else showTargets(project, ed, client, hit.targets, title, mouse, offset) { isCurrent(project, ed, result) }
            }, null, title, if (isCurrent(project, editor, result)) title else "$title (updating)", emptyList())
            TextRange(offset, offset) to entry
        }
    }

    /** Called only by the pooled editor worker, outside EDT and platform read actions.
     * Missing/time-limited responses are not converted into zero-count hints. */
    fun query(editor: Editor, view: GoCodeVision.View, kinds: Set<GoLensKind>, previous: Map<GoLensKind, Result>, current: () -> Boolean): Map<GoLensKind, Result> {
        fun empty(client: LspClient? = null) = kinds.associateWith { Result(view, client, emptyList()) }
        val project = editor.project ?: return empty()
        if (!current() || project.isDisposed) return empty()
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return empty()
        if (file.extension != "go") return empty()
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) } ?: return empty()
        val resolver = GoTargetResolver(client)
        val document = editor.document
        val builtinSource = isGoBuiltinSource(project, file)
        val identifier = client.getDocumentIdentifier(file)
        val continued = previous.filterValues { it.client === client && it.view == view && it.remaining.isNotEmpty() }
        val symbols = if (kinds.all { it in continued }) emptyList() else client.sendRequestSync(500) { it.textDocumentService.documentSymbol(DocumentSymbolParams(identifier)) }
        val positions = ArrayList<Declaration>()
        val typeKinds = setOf(SymbolKind.Interface, SymbolKind.Struct, SymbolKind.Class, SymbolKind.Enum,
            SymbolKind.Number, SymbolKind.String, SymbolKind.Boolean, SymbolKind.Array, SymbolKind.Object)
        val members = setOf(SymbolKind.Method, SymbolKind.Function, SymbolKind.Field, SymbolKind.Property)
        val eligible = typeKinds + members + setOf(SymbolKind.Variable, SymbolKind.Constant)
        fun add(kind: SymbolKind, pos: Position, interfaceMember: Boolean) {
            if (kind in eligible && pos.line in view.first..view.last) {
                positions.add(Declaration(pos, kind in typeKinds || kind == SymbolKind.Method || interfaceMember,
                    kind == SymbolKind.Interface || interfaceMember))
            }
        }
        fun visit(symbol: DocumentSymbol, parentInterface: Boolean = false) {
            add(symbol.kind, symbol.selectionRange.start, parentInterface && symbol.kind in members)
            symbol.children.orEmpty().forEach { visit(it, symbol.kind == SymbolKind.Interface) }
        }
        val interfaces = symbols.orEmpty().filter { it.isLeft && it.left.kind == SymbolKind.Interface }.map { it.left.name }.toSet()
        for (symbol in symbols.orEmpty()) if (symbol.isRight) visit(symbol.right) else {
            val info = symbol.left
            val member = info.kind in members && info.containerName in interfaces
            add(info.kind, info.location.range.start, member)
        }
        val ordered = positions.distinctBy { it.position.line to it.position.character }.sortedWith(compareBy<Declaration> { it.position.line }.thenBy { it.position.character })
        val output = LinkedHashMap<GoLensKind, Result>()
        // Independent budgets: relation queries must never starve usage hints.
        for (kind in listOf(GoLensKind.USAGES, GoLensKind.IMPLEMENTATIONS).filter { it in kinds }) {
            val prior = continued[kind]
            if (prior == null && symbols == null) {
                output[kind] = Result(view, null, emptyList(), unavailable = true)
                continue
            }
            val hits = ArrayList<Hit>(prior?.hits.orEmpty())
            val declarations = prior?.remaining ?: when {
                kind == GoLensKind.USAGES -> if (builtinSource) emptyList() else ordered
                else -> ordered.filter { it.relation }.sortedWith(compareBy<Declaration> { !it.forward }.thenBy { it.position.line })
            }
            val retry = ArrayList<Declaration>()
            val done = goVisionBatch(declarations.size) { index, timeout ->
                if (!current() || editor.isDisposed || document.modificationStamp != view.stamp) return@goVisionBatch false
                val declaration = declarations[index]
                val pos = declaration.position
                val targets = if (kind == GoLensKind.USAGES) {
                    client.sendRequestSync(timeout) { it.textDocumentService.references(ReferenceParams(identifier, pos, ReferenceContext(false))) }
                        ?.map { Target(it.uri, it.range.start.line, it.range.start.character) }?.distinct()
                } else {
                    client.sendRequestSync(timeout) { it.textDocumentService.implementation(ImplementationParams(identifier, pos)) }?.let { impls ->
                        val locations = if (impls.isLeft) impls.left.map { Target(it.uri, it.range.start.line, it.range.start.character) }
                        else impls.right.map { Target(it.targetUri, it.targetSelectionRange.start.line, it.targetSelectionRange.start.character) }
                        locations.distinct()
                    }
                }
                val resolved = targets?.let(resolver::resolve)
                // A stale or incomplete server response is not a zero count.
                // Retry only failed declarations, after the remaining fresh work.
                if (resolved == null && declaration.attempt < GO_TARGET_RETRIES && current()) {
                    retry.add(declaration.copy(attempt = declaration.attempt + 1))
                }
                if (resolved != null && current() && (kind == GoLensKind.USAGES || resolved.isNotEmpty())) {
                    val offset = com.intellij.openapi.application.ReadAction.compute<Int?, RuntimeException> {
                        if (document.modificationStamp != view.stamp || !goTargetPositionValid(pos.line, pos.character, document.lineCount) {
                                document.getLineEndOffset(it) - document.getLineStartOffset(it)
                            }) null else document.getLineStartOffset(pos.line) + pos.character
                    }
                    if (offset != null) hits.add(Hit(offset, pos.line, declaration.forward, resolved))
                }
                true
            }
            if (!current()) return empty()
            output[kind] = Result(view, client, hits, declarations.drop(done) + retry)
        }
        return output
    }
}
