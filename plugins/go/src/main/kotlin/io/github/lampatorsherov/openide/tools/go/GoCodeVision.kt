package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.codeVision.CodeVisionAnchorKind
import com.intellij.codeInsight.codeVision.CodeVisionEntry
import com.intellij.codeInsight.codeVision.CodeVisionProvider
import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering
import com.intellij.codeInsight.codeVision.settings.CodeVisionGroupSettingProvider
import com.intellij.codeInsight.codeVision.ui.model.ClickableTextCodeVisionEntry
import com.intellij.openapi.editor.Editor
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
import java.util.concurrent.Semaphore

/** Viewport-bound, no index and no independent scheduler. A timeout is not zero usages. */
class GoCodeVision : CodeVisionProvider<GoCodeVision.View>, DumbAware {
    data class View(val first: Int, val last: Int, val stamp: Long)
    private data class Cache(val view: View, val client: LspClient, val until: Long, val entries: List<Pair<TextRange, CodeVisionEntry>>)
    private data class Target(val uri: String, val line: Int, val column: Int) {
        override fun toString() = "${uri.substringAfterLast('/')}:${line + 1}:${column + 1}"
    }
    private val permits = Semaphore(2)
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
    override fun computeForEditor(editor: Editor, uiData: View): List<Pair<TextRange, CodeVisionEntry>> {
        val project = editor.project ?: return emptyList()
        if (!ProbeSettings.enabled("vision") || editor.isDisposed || project.isDisposed) return emptyList()
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return emptyList()
        if (file.extension != "go") return emptyList()
        val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull { it.state.toString().equals("Running", true) } ?: return emptyList()
        val now = System.nanoTime()
        editor.getUserData(cacheKey)?.takeIf { it.client === client && it.view == uiData && now < it.until }?.let { return it.entries }
        if (!permits.tryAcquire()) return emptyList()
        try {
        val document = editor.document
        if (document.modificationStamp != uiData.stamp) return emptyList()
        val id = client.getDocumentIdentifier(file)
        val symbols = client.sendRequestSync(500) { it.textDocumentService.documentSymbol(DocumentSymbolParams(id)) } ?: return emptyList()
        val positions = ArrayList<Position>()
        val eligible = setOf(SymbolKind.Function, SymbolKind.Method, SymbolKind.Interface, SymbolKind.Struct,
            SymbolKind.Class, SymbolKind.Variable, SymbolKind.Constant, SymbolKind.Field, SymbolKind.Property)
        fun add(kind: SymbolKind, pos: Position) {
            if (kind in eligible && pos.line in uiData.first..uiData.last) positions.add(pos)
        }
        fun visit(symbol: DocumentSymbol) { add(symbol.kind, symbol.selectionRange.start); symbol.children.orEmpty().forEach(::visit) }
        for (symbol in symbols) if (symbol.isRight) visit(symbol.right) else add(symbol.left.kind, symbol.left.location.range.start)
        val deadline = now + 1_500_000_000L
        val result = ArrayList<Pair<TextRange, CodeVisionEntry>>()
        for (pos in positions.distinctBy { it.line to it.character }.sortedBy { it.line }.take(24)) {
            ProgressManager.checkCanceled()
            if (document.modificationStamp != uiData.stamp || editor.isDisposed) return emptyList()
            val remaining = ((deadline - System.nanoTime()) / 1_000_000).coerceAtMost(400).toInt()
            if (remaining <= 0) break
            val refs = client.sendRequestSync(remaining) { it.textDocumentService.references(ReferenceParams(id, pos, ReferenceContext(false))) } ?: continue
            if (pos.line !in 0 until document.lineCount) continue
            val start = document.getLineStartOffset(pos.line)
            val offset = (start + pos.character).coerceAtMost(document.getLineEndOffset(pos.line))
            val targets = refs.map { Target(it.uri, it.range.start.line, it.range.start.character) }.distinct()
            val text = "${targets.size} usage${if (targets.size == 1) "" else "s"}"
            val entry = ClickableTextCodeVisionEntry(text, this.id, { _, ed ->
                if (!project.isDisposed && !ed.isDisposed && ed.document.modificationStamp == uiData.stamp && targets.isNotEmpty()) {
                    JBPopupFactory.getInstance().createPopupChooserBuilder(targets).setTitle(text)
                        .setItemChosenCallback { target -> client.descriptor.findFileByUri(target.uri)?.let { f ->
                            if (f.isValid && !project.isDisposed) OpenFileDescriptor(project, f, target.line, target.column).navigate(true)
                        } }.createPopup().showInBestPositionFor(ed)
                }
            }, null, text, text, emptyList())
            result.add(TextRange(offset, offset) to entry)
        }
        if (document.modificationStamp != uiData.stamp) return emptyList()
        editor.putUserData(cacheKey, Cache(uiData, client, System.nanoTime() + 3_000_000_000L, result))
        return result
        } finally { permits.release() }
    }
}
class GoCodeVisionGroup : CodeVisionGroupSettingProvider {
    override val groupId = "openide.go.usages"
    override val groupName = "Go usages"
}
