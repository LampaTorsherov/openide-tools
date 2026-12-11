package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.event.*
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.util.Alarm
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.Position
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.InputEvent
import java.util.concurrent.Semaphore

/** Go-only visual fallback for missing native Ctrl-hover. Never consumes input,
 * replaces navigation, opens documentation, starts gopls or resolves by text. */
internal class GoCtrlHover(private val editor: Editor, parent: Disposable) : Disposable {
    private val app = ApplicationManager.getApplication()
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
    private val doc = editor.document
    private val component = editor.contentComponent
    private val modifier = if (SystemInfo.isMac) InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK
    private val modifierKey = if (SystemInfo.isMac) KeyEvent.VK_META else KeyEvent.VK_CONTROL
    private var offset = -1
    private var held = false
    private var closed = false
    private var running = false
    private var ready = false
    private var generation = 0L
    private var current: Request? = null
    private var highlighter: RangeHighlighter? = null
    private data class Request(val span: GoHoverSpan, val stamp: Long, val position: Position, val generation: Long)
    private val motion = object : EditorMouseMotionListener {
        override fun mouseMoved(e: EditorMouseEvent) {
            offset = if (e.area == EditorMouseEventArea.EDITING_AREA && e.isOverText && e.collapsedFoldRegion == null && e.inlay == null) e.offset else -1
            held = matches(e.mouseEvent.modifiersEx)
            update()
        }
        override fun mouseDragged(e: EditorMouseEvent) { reset() }
    }
    private val mouse = object : EditorMouseListener {
        override fun mouseExited(e: EditorMouseEvent) { reset() }
        override fun mousePressed(e: EditorMouseEvent) { reset() }
    }
    private val keys = object : KeyAdapter() {
        override fun keyPressed(e: KeyEvent) {
            if (e.keyCode == modifierKey || e.keyCode in listOf(KeyEvent.VK_ALT, KeyEvent.VK_SHIFT, KeyEvent.VK_META, KeyEvent.VK_CONTROL)) {
                held = matches(e.modifiersEx); update()
            }
        }
        override fun keyReleased(e: KeyEvent) {
            if (e.keyCode == modifierKey) { held = false; update() }
            else if (e.keyCode in listOf(KeyEvent.VK_ALT, KeyEvent.VK_SHIFT, KeyEvent.VK_META, KeyEvent.VK_CONTROL)) {
                held = matches(e.modifiersEx); update()
            }
        }
    }
    private val focus = object : FocusAdapter() { override fun focusLost(e: FocusEvent) { reset() } }
    private val scroll = VisibleAreaListener { reset() }
    init {
        Disposer.register(parent, this)
        editor.addEditorMouseMotionListener(motion)
        editor.addEditorMouseListener(mouse)
        component.addKeyListener(keys)
        component.addFocusListener(focus)
        editor.scrollingModel.addVisibleAreaListener(scroll)
        doc.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (app.isDispatchThread) reset() else app.invokeLater { if (!closed) reset() }
            }
        }, this)
    }
    private fun matches(mask: Int) = mask and (InputEvent.CTRL_DOWN_MASK or InputEvent.META_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK or InputEvent.ALT_DOWN_MASK or InputEvent.ALT_GRAPH_DOWN_MASK) == modifier
    private fun clear() { highlighter?.dispose(); highlighter = null }
    fun reset() { held = false; offset = -1; invalidate() }
    private fun invalidate() { generation++; current = null; ready = false; alarm.cancelAllRequests(); clear() }
    private fun active() = !closed && !editor.isDisposed && editor.project?.isDisposed == false && component.isShowing && component.isFocusOwner
    private fun update() {
        val span = if (held && active()) goHoverSpan(doc.charsSequence, offset) else null
        if (span == null) { invalidate(); return }
        if (current?.let { it.span == span && it.stamp == doc.modificationStamp } == true) return
        invalidate()
        val line = doc.getLineNumber(span.start)
        current = Request(span, doc.modificationStamp, Position(line, span.start - doc.getLineStartOffset(line)), generation)
        alarm.addRequest({ ready = true; launch() }, 120)
    }
    private fun launch() {
        if (running || !ready || !active() || !held) return
        val request = current ?: return
        val project = editor.project ?: return
        val file = FileDocumentManager.getInstance().getFile(doc) ?: return
        ready = false; running = true
        app.executeOnPooledThread {
            var client: LspClient? = null
            var navigable = false
            try {
                if (permits.tryAcquire()) {
                    try {
                        if (!project.isDisposed && file.isValid && doc.modificationStamp == request.stamp) {
                            client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                                .singleOrNull { it.state.toString().equals("Running", true) }
                            val runningClient = client
                            if (runningClient != null) {
                                val id = runningClient.getDocumentIdentifier(file)
                                val result = runningClient.sendRequestSync(1200) { it.textDocumentService.definition(DefinitionParams(id, request.position)) }
                                navigable = result?.let { if (it.isLeft) it.left.isNotEmpty() else it.right.isNotEmpty() } == true
                            }
                        }
                    } finally { permits.release() }
                }
            } catch (_: ProcessCanceledException) { /* Stale visual result. */ }
            catch (_: Exception) { /* Leave ordinary navigation untouched. */ }
            finally {
                app.invokeLater {
                    running = false
                    if (active() && held && current == request && generation == request.generation && doc.modificationStamp == request.stamp &&
                        navigable && client?.state?.toString()?.equals("Running", true) == true &&
                        LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).any { it === client }) {
                        clear()
                        val attributes = editor.colorsScheme.getAttributes(EditorColors.REFERENCE_HYPERLINK_COLOR)
                        if (attributes != null) highlighter = editor.markupModel.addRangeHighlighter(request.span.start, request.span.end,
                            HighlighterLayer.LAST, attributes, HighlighterTargetArea.EXACT_RANGE)
                    }
                    if (ready) launch()
                }
            }
        }
    }
    override fun dispose() {
        closed = true; invalidate()
        component.removeKeyListener(keys)
        component.removeFocusListener(focus)
        if (!editor.isDisposed) {
            editor.removeEditorMouseMotionListener(motion)
            editor.removeEditorMouseListener(mouse)
            editor.scrollingModel.removeVisibleAreaListener(scroll)
        }
    }
    private companion object { val permits = Semaphore(2) }
}
