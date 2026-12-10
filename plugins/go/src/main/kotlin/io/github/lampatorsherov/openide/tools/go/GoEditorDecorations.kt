package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.util.Alarm
import java.awt.Font
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener

/** Separate gutter lifecycle. No polling, second server or PSI analysis. */
class GoEditorDecorations : EditorFactoryListener {
    override fun editorCreated(event: EditorFactoryEvent) {
        ApplicationManager.getApplication().invokeLater {
            if (!event.editor.isDisposed) install(event.editor)
        }
    }
    override fun editorReleased(event: EditorFactoryEvent) {
        event.editor.getUserData(stateKey)?.let { Disposer.dispose(it) }
        event.editor.putUserData(stateKey, null)
    }
    companion object {
        private val stateKey = Key.create<State>("openide.go.editor.decorations")
        private val engine = GoCodeVision()
        private fun install(editor: Editor) {
            if (editor.isDisposed || editor.project?.isDisposed != false) return
            if (FileDocumentManager.getInstance().getFile(editor.document)?.extension != "go") return
            val state = editor.getUserData(stateKey) ?: State(editor).also {
                val owner = ApplicationManager.getApplication().getService(GoDecorationLifetime::class.java)
                Disposer.register(owner, it)
                editor.putUserData(stateKey, it)
            }
            state.schedule(true)
        }
        internal fun refresh(project: Project) {
            ApplicationManager.getApplication().invokeLater {
                if (!project.isDisposed) EditorFactory.getInstance().allEditors.filter { it.project === project }.forEach(::install)
            }
        }
    }
    private class State(private val editor: Editor) : Disposable {
        private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
        private var closed = false
        private var running = false
        private var pending = false
        private var lastView: GoCodeVision.View? = null
        private val literalMarkers = ArrayList<RangeHighlighter>()
        private val scroll = VisibleAreaListener { event ->
            // Horizontal scrolling and layout-only changes need not query gopls.
            if (event.oldRectangle?.y != event.newRectangle.y || event.oldRectangle?.height != event.newRectangle.height) schedule(false)
        }
        private val visibility = HierarchyListener { event ->
            if ((event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong()) != 0L) {
                if (editor.contentComponent.isShowing) schedule(true)
                else {
                    alarm.cancelAllRequests()
                    engine.clearRelations(editor)
                    lastView = null
                }
            }
        }
        init {
            editor.contentComponent.addHierarchyListener(visibility)
            editor.scrollingModel.addVisibleAreaListener(scroll)
            editor.document.addDocumentListener(object : DocumentListener {
                override fun documentChanged(event: DocumentEvent) {
                    ApplicationManager.getApplication().invokeLater { if (!closed) schedule(false) }
                }
            }, this)
        }
        fun schedule(force: Boolean) {
            if (closed || editor.isDisposed || editor.project?.isDisposed != false || !editor.contentComponent.isShowing) return
            val view = engine.captureRelations(editor)
            if (!force && view == lastView) return
            lastView = view
            if (!ProbeSettings.enabled("markers")) engine.clearRelations(editor)
            alarm.cancelAllRequests()
            alarm.addRequest({
                if (closed || editor.isDisposed || editor.project?.isDisposed != false || !editor.contentComponent.isShowing) return@addRequest
                refreshLiteralStyles(editor, view, literalMarkers)
                if (ProbeSettings.enabled("markers")) {
                    if (running) { pending = true; return@addRequest }
                    running = true
                    ApplicationManager.getApplication().executeOnPooledThread {
                        try { if (!editor.isDisposed && editor.project?.isDisposed == false) engine.refreshRelations(editor, view) }
                        finally {
                            ApplicationManager.getApplication().invokeLater {
                                running = false
                                if (pending && !closed) { pending = false; schedule(true) }
                            }
                        }
                    }
                }
            }, 250)
        }
        override fun dispose() {
            closed = true
            if (!editor.isDisposed) {
                editor.contentComponent.removeHierarchyListener(visibility)
                editor.scrollingModel.removeVisibleAreaListener(scroll)
                engine.clearRelations(editor)
                literalMarkers.filter { it.isValid }.forEach { editor.markupModel.removeHighlighter(it) }
            }
            literalMarkers.clear()
            editor.putUserData(stateKey, null)
        }
    }
}

@Service(Service.Level.APP)
class GoDecorationLifetime : Disposable {
    override fun dispose() = Unit
}

/** Reuse the editor's existing lexical tokens. ERASE_MARKER removes the lower
 * syntax style before applying the Go color key; Font.PLAIN alone is additive.
 * No new lexer, semantic request, full-file scan or global color-scheme change. */
private fun refreshLiteralStyles(editor: Editor, view: GoCodeVision.View, old: MutableList<RangeHighlighter>) {
    val ex = editor as? EditorEx ?: return
    val doc = editor.document
    if (doc.modificationStamp != view.stamp || doc.textLength == 0) return
    val markup = editor.markupModel
    old.filter { it.isValid }.forEach { markup.removeHighlighter(it) }; old.clear()
    val first = doc.getLineStartOffset(view.first.coerceIn(0, doc.lineCount - 1))
    val last = doc.getLineEndOffset(view.last.coerceIn(0, doc.lineCount - 1))
    val iterator = ex.highlighter.createIterator(first)
    val text = doc.immutableCharSequence
    var budget = 2000
    while (!iterator.atEnd() && iterator.start < last && budget-- > 0) {
        val start = iterator.start; val end = iterator.end
        if (start >= 0 && end > start && end <= text.length && (iterator.textAttributes.fontType and Font.ITALIC) != 0) {
            val scope = iterator.tokenType.toString()
            val keys = iterator.textAttributesKeys
            val number = keys.any { it == DefaultLanguageHighlighterColors.NUMBER } || "constant.numeric" in scope
            val boolean = (end - start == 4 || end - start == 5) &&
                (text.subSequence(start, end).toString() in setOf("true", "false")) &&
                ("constant.language" in scope || "constant.other" in scope || keys.any { it == DefaultLanguageHighlighterColors.CONSTANT || it == DefaultLanguageHighlighterColors.KEYWORD })
            val key = when { number -> GoColors.NUMBER; boolean -> GoColors.PREDECLARED_CONSTANT; else -> null }
            if (key != null) {
                val attributes = editor.colorsScheme.getAttributes(key)
                if (attributes != null && (attributes.fontType and Font.ITALIC) == 0) {
                    old.add(markup.addRangeHighlighter(start, end, HighlighterLayer.ADDITIONAL_SYNTAX - 1, TextAttributes.ERASE_MARKER, HighlighterTargetArea.EXACT_RANGE))
                    old.add(markup.addRangeHighlighter(start, end, HighlighterLayer.ADDITIONAL_SYNTAX + 1, attributes, HighlighterTargetArea.EXACT_RANGE))
                }
            }
        }
        iterator.advance()
    }
}
