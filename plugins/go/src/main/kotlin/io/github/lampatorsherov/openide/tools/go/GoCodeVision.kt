package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.codeVision.CodeVisionAnchorKind
import com.intellij.codeInsight.codeVision.CodeVisionEntry
import com.intellij.codeInsight.codeVision.CodeVisionProvider
import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering
import com.intellij.codeInsight.codeVision.settings.CodeVisionGroupSettingProvider
import com.intellij.codeInsight.codeVision.ui.model.ClickableTextCodeVisionEntry
import com.intellij.openapi.editor.Editor
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import java.awt.event.MouseEvent
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import org.eclipse.lsp4j.*
import java.awt.Point
import com.intellij.ui.awt.RelativePoint
import java.util.concurrent.Semaphore

/** Viewport-bound, no index and no independent scheduler. A timeout is not zero usages. */
class GoCodeVision : CodeVisionProvider<GoCodeVision.View>, DumbAware {
    data class View(val first: Int, val last: Int, val stamp: Long)
    private data class Cache(val view: View, val client: LspClient, val usages: Boolean, val markers: Boolean, val until: Long, val entries: List<Pair<TextRange, CodeVisionEntry>>)
    private data class Target(val uri: String, val line: Int, val column: Int) {
        override fun toString() = "${uri.substringAfterLast('/')}:${line + 1}:${column + 1}"
    }
    private data class Relation(val line: Int, val forward: Boolean, val targets: List<Target>)
    private data class Declaration(val position: Position, val relation: Boolean, val forward: Boolean)
    private val markersKey = Key.create<List<RangeHighlighter>>("openide.go.relation.gutter")
    private val latestViewKey = Key.create<View>("openide.go.relation.view")
    companion object {
        private val permits = Semaphore(2)
        private data class Symbols(val stamp: Long, val client: LspClient, val until: Long, val values: List<org.eclipse.lsp4j.jsonrpc.messages.Either<SymbolInformation, DocumentSymbol>>)
        private val symbolsKey = Key.create<Symbols>("openide.go.document.symbols")
    }
    private fun showTargets(project: Project, editor: Editor, client: LspClient, targets: List<Target>, title: String, mouse: MouseEvent?, offset: Int) {
        if (targets.isEmpty() || editor.isDisposed || project.isDisposed) return
        val popup = JBPopupFactory.getInstance().createPopupChooserBuilder(targets).setTitle(title)
            .setItemChosenCallback { target -> client.descriptor.findFileByUri(target.uri)?.let { f ->
                if (f.isValid && !project.isDisposed) OpenFileDescriptor(project, f, target.line, target.column).navigate(true)
            } }.createPopup()
        if (mouse != null) popup.show(RelativePoint(mouse))
        else popup.show(RelativePoint(editor.contentComponent, editor.offsetToXY(offset.coerceIn(0, editor.document.textLength))))
    }
    private fun publishMarkers(editor: Editor, view: View, client: LspClient?, relations: List<Relation>) {
        ApplicationManager.getApplication().invokeLater {
            val project = editor.project ?: return@invokeLater
            if (editor.isDisposed || project.isDisposed || editor.document.modificationStamp != view.stamp || editor.getUserData(latestViewKey) != view) return@invokeLater
            val markup = editor.markupModel
            editor.getUserData(markersKey).orEmpty().filter { it.isValid }.forEach { markup.removeHighlighter(it) }
            val current = if (client == null || !ProbeSettings.enabled("markers")) emptyList() else relations.filter { it.line in 0 until editor.document.lineCount }.map { relation ->
                val highlighter = markup.addLineHighlighter(relation.line, HighlighterLayer.ADDITIONAL_SYNTAX, null as com.intellij.openapi.editor.markup.TextAttributes?)
                highlighter.gutterIconRenderer = object : GutterIconRenderer() {
                    override fun getIcon() = if (relation.forward) AllIcons.Gutter.ImplementedMethod else AllIcons.Gutter.ImplementingMethod
                    override fun getTooltipText() = if (relation.forward) "Go implementations (${relation.targets.size})" else "Implemented Go interfaces (${relation.targets.size})"
                    override fun isNavigateAction() = true
                    override fun getClickAction() = object : DumbAwareAction() {
                        override fun actionPerformed(e: AnActionEvent) {
                            if (editor.isDisposed || editor.document.modificationStamp != view.stamp) return
                            showTargets(project, editor, client, relation.targets, if (relation.forward) "Go implementations" else "Implemented Go interfaces", e.inputEvent as? MouseEvent, editor.document.getLineStartOffset(relation.line))
                        }
                    }
                    override fun equals(other: Any?) = this === other
                    override fun hashCode() = System.identityHashCode(this)
                }
                highlighter
            }
            editor.putUserData(markersKey, current)
        }
    }
    private val cacheKey = Key.create<Cache>("openide.go.usage.vision.cache")
    override val id = "openide.go.usages"
    override val name = "Go usages"
    override val groupId = "openide.go.usages"
    override val relativeOrderings: List<CodeVisionRelativeOrdering> = emptyList()
    override val defaultAnchor = CodeVisionAnchorKind.Top
    override fun precomputeOnUiThread(editor: Editor): View {
        val area = editor.scrollingModel.visibleArea
        return View(editor.xyToLogicalPosition(Point(area.x, area.y)).line,
            editor.xyToLogicalPosition(Point(area.x, area.y + area.height)).line, editor.document.modificationStamp)
    }
    internal fun captureRelations(editor: Editor): View = precomputeOnUiThread(editor).also { editor.putUserData(latestViewKey, it) }
    internal fun clearRelations(editor: Editor) {
        if (editor.isDisposed) return
        editor.putUserData(cacheKey, null)
        editor.putUserData(latestViewKey, null)
        editor.getUserData(markersKey).orEmpty().filter { it.isValid }.forEach { editor.markupModel.removeHighlighter(it) }
        editor.putUserData(markersKey, null)
    }
    internal fun refreshRelations(editor: Editor, view: View) {
        compute(editor, view, false, ProbeSettings.enabled("markers"))
    }
    override fun computeForEditor(editor: Editor, uiData: View): List<Pair<TextRange, CodeVisionEntry>> =
        compute(editor, uiData, ProbeSettings.enabled("vision"), false)
    private fun compute(editor: Editor, uiData: View, showUsages: Boolean, showRelations: Boolean): List<Pair<TextRange, CodeVisionEntry>> {
        val project = editor.project ?: return emptyList()
        if (editor.isDisposed || project.isDisposed) return emptyList()
        if (!showUsages && !showRelations) return emptyList()
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return emptyList()
        if (file.extension != "go") return emptyList()
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) } ?: run { if (showRelations) publishMarkers(editor, uiData, null, emptyList()); return emptyList() }
        val now = System.nanoTime()
        editor.getUserData(cacheKey)?.takeIf { it.client === client && it.view == uiData && it.usages == showUsages && it.markers == showRelations && now < it.until }?.let { return it.entries }
        if (!permits.tryAcquire()) return emptyList()
        try {
        val document = editor.document
        if (document.modificationStamp != uiData.stamp) return emptyList()
        val id = client.getDocumentIdentifier(file)
        val symbols = editor.getUserData(symbolsKey)?.takeIf { it.client === client && it.stamp == uiData.stamp && now < it.until }?.values
            ?: client.sendRequestSync(500) { it.textDocumentService.documentSymbol(DocumentSymbolParams(id)) }?.also {
                if (document.modificationStamp == uiData.stamp) editor.putUserData(symbolsKey, Symbols(uiData.stamp, client, System.nanoTime() + 1_000_000_000L, it))
            } ?: run { if (showRelations) publishMarkers(editor, uiData, null, emptyList()); return emptyList() }
        val positions = ArrayList<Declaration>()
        val eligible = setOf(SymbolKind.Function, SymbolKind.Method, SymbolKind.Interface, SymbolKind.Struct,
            SymbolKind.Class, SymbolKind.Variable, SymbolKind.Constant, SymbolKind.Field, SymbolKind.Property)
        val typeKinds = setOf(SymbolKind.Struct, SymbolKind.Class, SymbolKind.Enum, SymbolKind.Number, SymbolKind.String, SymbolKind.Boolean, SymbolKind.Array, SymbolKind.Object)
        fun add(kind: SymbolKind, pos: Position, interfaceMember: Boolean) {
            if ((kind in eligible || kind in typeKinds) && pos.line in uiData.first..uiData.last) {
                positions.add(Declaration(pos, kind in typeKinds || kind == SymbolKind.Method || interfaceMember, interfaceMember))
            }
        }
        fun visit(symbol: DocumentSymbol, parentInterface: Boolean = false) {
            add(symbol.kind, symbol.selectionRange.start, parentInterface && symbol.kind in setOf(SymbolKind.Method, SymbolKind.Function, SymbolKind.Field, SymbolKind.Property))
            symbol.children.orEmpty().forEach { visit(it, symbol.kind == SymbolKind.Interface) }
        }
        val interfaces = symbols.filter { it.isLeft && it.left.kind == SymbolKind.Interface }.map { it.left.name }.toSet()
        for (symbol in symbols) if (symbol.isRight) visit(symbol.right) else {
            val info = symbol.left
            val member = info.kind in setOf(SymbolKind.Method, SymbolKind.Function, SymbolKind.Field, SymbolKind.Property) && info.containerName in interfaces
            add(info.kind, info.location.range.start, member)
        }
        val deadline = now + 1_500_000_000L
        val result = ArrayList<Pair<TextRange, CodeVisionEntry>>()
        val relations = ArrayList<Relation>()
        for (declaration in positions.asSequence().filter { showUsages || it.relation }.distinctBy { it.position.line to it.position.character }.sortedWith(compareBy<Declaration> { !showRelations || !it.forward }.thenBy { it.position.line }).take(24)) {
            val pos = declaration.position
            ProgressManager.checkCanceled()
            if (document.modificationStamp != uiData.stamp || editor.isDisposed) return emptyList()
            fun remaining() = ((deadline - System.nanoTime()) / 1_000_000).coerceAtMost(400).toInt()
            if (remaining() <= 0) break
            if (showRelations && declaration.relation) {
                val impls = client.sendRequestSync(remaining().coerceAtLeast(1)) { it.textDocumentService.implementation(ImplementationParams(id, pos)) }
                val targets = if (impls == null) emptyList() else if (impls.isLeft) impls.left.map { Target(it.uri, it.range.start.line, it.range.start.character) } else impls.right.map { Target(it.targetUri, it.targetSelectionRange.start.line, it.targetSelectionRange.start.character) }
                if (targets.isNotEmpty()) relations.add(Relation(pos.line, declaration.forward, targets.distinct()))
            }
            if (!showUsages || remaining() <= 0) continue
            val refs = client.sendRequestSync(remaining().coerceAtLeast(1)) { it.textDocumentService.references(ReferenceParams(id, pos, ReferenceContext(false))) } ?: continue
            if (pos.line !in 0 until document.lineCount) continue
            val start = document.getLineStartOffset(pos.line)
            val offset = (start + pos.character).coerceAtMost(document.getLineEndOffset(pos.line))
            val targets = refs.map { Target(it.uri, it.range.start.line, it.range.start.character) }.distinct()
            val text = "${targets.size} usage${if (targets.size == 1) "" else "s"}"
            val entry = ClickableTextCodeVisionEntry(text, this.id, { mouse, ed ->
                if (!project.isDisposed && !ed.isDisposed && ed.document.modificationStamp == uiData.stamp && targets.isNotEmpty()) {
                    showTargets(project, ed, client, targets, text, mouse, offset)
                }
            }, null, text, text, emptyList())
            result.add(TextRange(offset, offset) to entry)
        }
        if (document.modificationStamp != uiData.stamp) return emptyList()
        if (showRelations) publishMarkers(editor, uiData, client, relations)
        editor.putUserData(cacheKey, Cache(uiData, client, showUsages, showRelations, System.nanoTime() + 3_000_000_000L, result))
        return result
        } finally { permits.release() }
    }
}
class GoCodeVisionGroup : CodeVisionGroupSettingProvider {
    override val groupId = "openide.go.usages"
    override val groupName = "Go usages"
}
