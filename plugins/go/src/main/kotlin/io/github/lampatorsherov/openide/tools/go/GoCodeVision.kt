package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.codeVision.CodeVisionAnchorKind
import com.intellij.codeInsight.codeVision.CodeVisionEntry
import com.intellij.codeInsight.codeVision.CodeVisionState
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
        fun sameSource(other: View) = goVisionSnapshotCurrent(stamp, revision, other.stamp, other.revision)
        fun covers(other: View) = sameSource(other) && first <= other.first && last >= other.last
    }
    private val kind get() = if (implementations) GoLensKind.IMPLEMENTATIONS else GoLensKind.USAGES
    override val id get() = kind.providerId
    override val name get() = if (implementations) "Go implementations" else "Go usages"
    override val groupId get() = kind.providerId
    override val relativeOrderings: List<CodeVisionRelativeOrdering> = emptyList()
    override val defaultAnchor = CodeVisionAnchorKind.Top
    override fun precomputeOnUiThread(editor: Editor): View = capture(editor)
    override fun computeCodeVision(editor: Editor, uiData: View): CodeVisionState =
        CodeVisionState.Ready(GoEditorDecorations.entries(editor, uiData, kind))
    companion object {
        internal fun capture(editor: Editor): View {
            val area = editor.scrollingModel.visibleArea
            val first = editor.xyToLogicalPosition(Point(area.x, area.y)).line.coerceAtLeast(0)
            val last = editor.xyToLogicalPosition(Point(area.x, area.y + area.height)).line.coerceAtLeast(first)
            // A small stable viewport bucket prevents re-querying merely because
            // Code Vision itself has changed the height of a few editor lines.
            return View(first / 16 * 16, (last / 16 + 1) * 16 - 1, editor.document.modificationStamp,
                if (FileDocumentManager.getInstance().getFile(editor.document)?.let(::isGoTextMateSource) == true)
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
    private data class TargetRow(val target: Target, val display: GoTargetPresentation)
    data class Hit(val offset: Int, val line: Int, val forward: Boolean, val targets: List<Target>)
    data class Result(val view: GoCodeVision.View, val client: LspClient?, val hits: List<Hit>,
                      val remaining: List<Declaration> = emptyList())
    data class Declaration(val position: Position, val relation: Boolean, val forward: Boolean)

    fun showTargets(project: Project, editor: Editor, client: LspClient, targets: List<Target>, title: String, mouse: MouseEvent?, offset: Int, current: () -> Boolean = { true }) {
        if (targets.isEmpty() || editor.isDisposed || project.isDisposed ||
            com.intellij.openapi.fileEditor.FileEditorManager.getInstance(project).selectedTextEditor !== editor) return
        if (!current() || !goSessionCurrent(project, client) || targets.any { it.source?.current() != true }) {
            goTargetsOutdated(project, editor); return
        }
        val anchors = com.intellij.openapi.application.ReadAction.computeBlocking<List<GoPresentationAnchor>, RuntimeException> {
            val base = project.basePath?.let(::goAbsoluteHostPath)
            val content = com.intellij.openapi.roots.ProjectRootManager.getInstance(project).contentRoots
                .mapNotNull { root -> runCatching { root.toNioPath() }.getOrNull() }
            val internal = content.map { root -> GoPresentationAnchor(root,
                if (base == root) "" else if (base != null && root.startsWith(base)) base.relativize(root).joinToString("/")
                else root.fileName?.toString().orEmpty(), false) }
            val external = project.getServiceIfCreated(GoLibraryProjection::class.java)?.libraries.orEmpty().mapNotNull { library ->
                runCatching { GoPresentationAnchor(library.root.toNioPath(), library.presentation.label, true) }.getOrNull()
            }
            internal + external
        }
        val inputs = targets.map { target -> GoTargetPresentationInput(target.source?.url ?: target.uri,
            runCatching { target.source?.file?.toNioPath() }.getOrNull(), target.line, target.column) }
        val rows = targets.zip(goTargetPresentations(inputs, anchors)) { target, display -> TargetRow(target, display) }
        val ticket = goBeginPendingTarget(editor)
        val popup = JBPopupFactory.getInstance().createPopupChooserBuilder(rows).setTitle(title)
            .setRenderer(object : com.intellij.ui.ColoredListCellRenderer<TargetRow>() {
                override fun customizeCellRenderer(list: javax.swing.JList<out TargetRow>, value: TargetRow?, index: Int, selected: Boolean, hasFocus: Boolean) {
                    if (value == null) return
                    icon = if (value.target.source?.file?.name?.endsWith("_test.go") == true) GoIcons.TEST_FILE else GoIcons.FILE
                    append(value.display.label, com.intellij.ui.SimpleTextAttributes.REGULAR_ATTRIBUTES)
                    append("  —  ${value.display.detail}", com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            })
            .setNamerForFiltering { it.display.filter }
            .setItemChosenCallback { row ->
                if (goPendingTargetCurrent(editor, ticket)) goNavigateTarget(project, editor, client, row.target, current)
            }.createPopup()
        if (mouse != null) popup.show(RelativePoint(mouse))
        else popup.show(RelativePoint(editor.contentComponent, editor.offsetToXY(offset.coerceIn(0, editor.document.textLength))))
    }

    fun isCurrent(project: Project, editor: Editor, result: Result): Boolean =
        !project.isDisposed && !editor.isDisposed && goVisionSnapshotCurrent(result.view.stamp, result.view.revision,
            editor.document.modificationStamp, project.getService(GoVisionRevision::class.java).value) &&
            result.client?.let { goSessionCurrent(project, it) } == true

    fun entries(editor: Editor, kind: GoLensKind, result: Result, positions: List<Pair<Hit, Int>>): List<Pair<TextRange, CodeVisionEntry>> {
        val project = editor.project ?: return emptyList()
        val client = result.client ?: return emptyList()
        if (!isCurrent(project, editor, result)) return emptyList()
        return positions.filter { (hit, _) -> hit.targets.all { it.source?.current() == true } }.map { (hit, offset) ->
            val count = hit.targets.size
            val title = when {
                kind == GoLensKind.USAGES -> "$count usage${if (count == 1) "" else "s"}"
                hit.forward -> "$count implementation${if (count == 1) "" else "s"}"
                else -> "$count interface${if (count == 1) "" else "s"}"
            }
            val entry = ClickableTextCodeVisionEntry(title, kind.providerId, { mouse, ed ->
                if (!isCurrent(project, ed, result)) goTargetsOutdated(project, ed)
                else {
                    goCancelDeclaration(ed)
                    goCancelPendingTarget(ed)
                    showTargets(project, ed, client, hit.targets, title, mouse, offset) { isCurrent(project, ed, result) }
                }
            }, null, title, title, emptyList())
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
        if (!isGoTextMateSource(file)) return empty()
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) } ?: return empty()
        val resolver = GoTargetResolver(client)
        val document = editor.document
        val builtinSource = isGoBuiltinSource(project, file)
        val identifier = client.getDocumentIdentifier(file)
        val continued = previous.filterValues { it.client === client && it.view == view && it.remaining.isNotEmpty() }
        val symbols = if (kinds.all { it in continued }) emptyList() else client.sendRequestSync(500) { it.textDocumentService.documentSymbol(DocumentSymbolParams(identifier)).thenApply { items -> items.orEmpty() } }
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
                output[kind] = Result(view, null, emptyList())
                continue
            }
            val hits = ArrayList<Hit>(prior?.hits.orEmpty())
            val declarations = prior?.remaining ?: when {
                kind == GoLensKind.USAGES -> if (builtinSource) emptyList() else ordered
                else -> ordered.filter { it.relation }.sortedWith(compareBy<Declaration> { !it.forward }.thenBy { it.position.line })
            }
            val done = goVisionBatch(declarations.size) { index, timeout ->
                if (!current() || editor.isDisposed || document.modificationStamp != view.stamp) return@goVisionBatch false
                val declaration = declarations[index]
                val pos = declaration.position
                val targets = if (kind == GoLensKind.USAGES) {
                    client.sendRequestSync(timeout) { server -> server.textDocumentService.references(ReferenceParams(identifier, pos, ReferenceContext(false)))
                        .thenApply { locations -> locations.orEmpty().map { Target(it.uri, it.range.start.line, it.range.start.character) }.distinct() } }
                } else {
                    client.sendRequestSync(timeout) { server -> server.textDocumentService.implementation(ImplementationParams(identifier, pos)).thenApply { impls ->
                        if (impls == null) emptyList() else {
                            val locations = if (impls.isLeft) impls.left.map { Target(it.uri, it.range.start.line, it.range.start.character) }
                            else impls.right.map { Target(it.targetUri, it.targetSelectionRange.start.line, it.targetSelectionRange.start.character) }
                            locations.distinct()
                        }
                    } }
                }
                val resolved = targets?.let(resolver::resolve)
                // A stale/incomplete result is not zero; omit this declaration until a real event.
                if (resolved != null && current() && (kind == GoLensKind.USAGES || resolved.isNotEmpty())) {
                    val offset = com.intellij.openapi.application.ReadAction.computeBlocking<Int?, RuntimeException> {
                        if (document.modificationStamp != view.stamp) null else goUtf16Offset(pos.line, pos.character,
                            document.lineCount, document::getLineStartOffset, document::getLineEndOffset)
                    }
                    if (offset != null) hits.add(Hit(offset, pos.line, declaration.forward, resolved))
                }
                true
            }
            if (!current()) return empty()
            output[kind] = Result(view, client, hits, declarations.drop(done))
        }
        return output
    }
}
