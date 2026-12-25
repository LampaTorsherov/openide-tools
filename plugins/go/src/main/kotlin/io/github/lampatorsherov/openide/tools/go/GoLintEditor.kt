package io.github.lampatorsherov.openide.tools.go

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.colors.CodeInsightColors
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.markup.*
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Path
import javax.swing.Icon

internal interface GoLintProblemSink {
    fun replace(marks: Set<GoLintMark>)
    fun count(file: VirtualFile): Int
}

internal data class GoLintMark(val file: VirtualFile, val row: GoLintRow) {
    val site get() = requireNotNull(row.location)
    val label get() = lintLabel("$GO_LINT · ${row.issue.rule} · ${row.issue.message}")
    val error get() = row.issue.severity.equals("error", true) || row.issue.rule == "typecheck"
    val icon: Icon get() = if (error) AllIcons.General.Error else AllIcons.General.Warning
}

internal class GoLintGutter(val mark: GoLintMark, private val select: (GoLintRow) -> Unit) : GutterIconRenderer(), DumbAware {
    override fun getIcon() = mark.icon
    override fun getTooltipText() = mark.label
    override fun isNavigateAction() = true
    override fun getClickAction() = object : DumbAwareAction() {
        override fun actionPerformed(e: AnActionEvent) = select(mark.row)
    }
    override fun equals(other: Any?) = other is GoLintGutter && mark == other.mark
    override fun hashCode() = mark.hashCode()
}

/** Only our range handles are owned here. Neither the daemon nor LSP is restarted. */
internal class GoLintEditor(private val project: Project, parent: Disposable, private val select: (GoLintRow) -> Unit) {
    private val factory = EditorFactory.getInstance()
    private val installed = mutableMapOf<Editor, MutableMap<GoLintMark, RangeHighlighter>>()
    private var active = emptyMap<VirtualFile, List<GoLintMark>>()
    private var sources = emptyMap<Path, GoLintSource>()
    private var closed = false
    init {
        factory.addEditorFactoryListener(object : EditorFactoryListener {
            override fun editorCreated(event: EditorFactoryEvent) {
                val editor = event.editor
                if (editor.project == project) ApplicationManager.getApplication().invokeLater {
                    if (!closed && !project.isDisposed && !editor.isDisposed) update(editor)
                }
            }
            override fun editorReleased(event: EditorFactoryEvent) { remove(event.editor) }
        }, parent)
    }

    fun replace(batches: List<GoLintBatch>, files: Map<Path, VirtualFile>) {
        val fresh = batches.filterNot { it.stale }
        sources = fresh.flatMap { it.sources.entries }.associate { it.key to it.value }
        val documents = FileDocumentManager.getInstance()
        val verified = files.filter { (path, file) ->
            val doc = documents.getCachedDocument(file)
            file.isValid && (doc == null || sources[path]?.text?.contentEquals(doc.immutableCharSequence) == true)
        }
        val marks = fresh.flatMap { it.rows }.mapNotNull { row ->
            val file = verified[row.path] ?: return@mapNotNull null
            if (row.location == null) return@mapNotNull null
            GoLintMark(file, row)
        }.toSet()
        active = marks.groupBy { it.file }
        if (!project.isDisposed) {
            val sink = if (marks.isEmpty()) project.getServiceIfCreated(GoLintProblemSink::class.java)
                else project.getService(GoLintProblemSink::class.java)
            sink?.replace(marks)
        }
        factory.allEditors.filter { it.project == project && !it.isDisposed }.forEach(::update)
    }

    private fun remove(editor: Editor) {
        installed.remove(editor)?.values?.forEach { it.dispose() }
    }

    private fun update(editor: Editor) {
        val file = editor.virtualFile
        val marks = active[file]
        if (file == null || marks == null || sources[file.goCoveragePath()]?.text?.contentEquals(editor.document.immutableCharSequence) != true)
            return remove(editor)
        val current = installed.getOrPut(editor) { mutableMapOf() }
        for (old in current.keys - marks.toSet()) current.remove(old)?.dispose()
        for (mark in marks) {
            if (mark in current) continue
            val site = mark.site
            val key = if (mark.error) CodeInsightColors.ERRORS_ATTRIBUTES else CodeInsightColors.WARNINGS_ATTRIBUTES
            val range = editor.markupModel.addRangeHighlighter(site.start, site.end, HighlighterLayer.WARNING,
                editor.colorsScheme.getAttributes(key), if (site.exact) HighlighterTargetArea.EXACT_RANGE else HighlighterTargetArea.LINES_IN_RANGE)
            range.errorStripeTooltip = mark.label
            range.gutterIconRenderer = GoLintGutter(mark, select)
            current[mark] = range
        }
    }

    fun dispose() {
        closed = true
        installed.keys.toList().forEach(::remove)
        if (!project.isDisposed) project.getServiceIfCreated(GoLintProblemSink::class.java)?.replace(emptySet())
    }
}
