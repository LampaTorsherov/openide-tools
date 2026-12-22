package io.github.lampatorsherov.openide.tools.go

import com.intellij.coverage.CoverageDataManager
import com.intellij.coverage.CoverageEditorAnnotator
import com.intellij.coverage.CoverageLineMarkerRenderer
import com.intellij.coverage.CoverageSuitesBundle
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.psi.PsiFile
import com.intellij.rt.coverage.data.LineCoverage
import java.util.concurrent.atomic.AtomicLong

/** The platform owns the editor listener, scheme keys, click hint and Hide/Edit actions. */
internal class GoCoverageEditor(private val file: PsiFile, private val editor: Editor) : CoverageEditorAnnotator {
    private val request = AtomicLong()
    private val marks = ArrayList<RangeHighlighter>()
    @Volatile private var closed = false

    override fun showCoverage(suite: CoverageSuitesBundle) {
        val token = request.incrementAndGet()
        val snapshot = suite.goSnapshot() ?: return
        val source = file.virtualFile ?: return
        val path = source.goCoveragePath() ?: return
        val lines = snapshot.projection.markers[path] ?: return
        val app = ApplicationManager.getApplication()
        val entries = lines.entries.iterator()
        fun paintBatch(first: Boolean) {
            if (closed || token != request.get() || editor.isDisposed || file.project.isDisposed) return
            if (first) clear()
            if (snapshot.current(source) == null || suite !in CoverageDataManager.getInstance(file.project).activeSuites()) {
                clear()
                return
            }
            val model = editor.markupModel
            var remaining = 512
            while (remaining-- > 0 && entries.hasNext()) {
                val (line, data) = entries.next()
                if (line !in 0 until editor.document.lineCount) continue
                val marker = CoverageLineMarkerRenderer.getRenderer(line, path.toString(), lines, false, suite, { it }, { it }, false)
                val highlighter = model.addLineHighlighter(line, HighlighterLayer.SELECTION - 1, null)
                highlighter.lineMarkerRenderer = marker
                if (data.status != LineCoverage.FULL.toInt()) {
                    highlighter.setErrorStripeMarkColor(marker.getErrorStripeColor(editor))
                    highlighter.isThinErrorStripeMark = true
                }
                marks.add(highlighter)
            }
            if (entries.hasNext()) app.invokeLater { paintBatch(false) }
        }
        app.invokeLater { paintBatch(true) }
    }

    private fun clear() {
        if (!editor.isDisposed) marks.forEach { if (it.isValid) it.dispose() }
        marks.clear()
    }

    override fun hideCoverage() {
        val token = request.incrementAndGet()
        ApplicationManager.getApplication().invokeLater { if (closed || token == request.get()) clear() }
    }

    override fun dispose() {
        closed = true
        hideCoverage()
    }
}

/** Move by exact UTF-16 block offsets, including several uncovered branches on one line. */
open class GoCoverageJump(private val bundle: CoverageSuitesBundle?, private val forward: Boolean) :
    DumbAwareAction(if (forward) "Next Uncovered Go Block" else "Previous Uncovered Go Block", null,
        if (forward) AllIcons.Actions.NextOccurence else AllIcons.Actions.PreviousOccurence) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    private fun current(event: AnActionEvent): GoCoverageSnapshot? {
        val project = event.project ?: return null
        return project.getServiceIfCreated(GoCoverageDisplay::class.java)?.shown(bundle)
    }
    override fun update(e: AnActionEvent) {
        val snapshot = current(e)
        e.presentation.isEnabledAndVisible = snapshot != null && snapshot.view.misses.isNotEmpty() &&
            (bundle != null || snapshot.current(e.getData(CommonDataKeys.VIRTUAL_FILE)) != null)
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val snapshot = current(e) ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: FileEditorManager.getInstance(project).selectedTextEditor
        val file = editor?.let { FileDocumentManager.getInstance().getFile(it.document) }
        val miss = snapshot.view.next(file?.goCoveragePath(), editor?.caretModel?.offset ?: 0, forward) ?: return
        val target = snapshot.sources[miss.path]?.file ?: return
        if (snapshot.current(target) != null) OpenFileDescriptor(project, target, miss.offset).navigate(true)
    }
}

class GoNextUncoveredBlock : GoCoverageJump(null, true)
class GoPreviousUncoveredBlock : GoCoverageJump(null, false)
