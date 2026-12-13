package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import com.intellij.openapi.editor.event.*
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.openapi.actionSystem.MouseShortcut
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.util.Alarm
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.Position
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.InputEvent
import java.util.concurrent.Semaphore

/** Go-only Ctrl-hover display adapter. Never consumes input, replaces click
 * navigation, starts gopls or resolves by text. */
internal class GoCtrlHover(private val editor: Editor, parent: Disposable) : Disposable {
    private val app = ApplicationManager.getApplication()
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
    private val doc = editor.document
    private val component = editor.contentComponent
    private var offset = -1
    private var held = false
    private var closed = false
    private var running = false
    private var ready = false
    @Volatile private var generation = 0L
    private var current: Request? = null
    private var highlighter: RangeHighlighter? = null
    private var definitionPopup: JBPopup? = null
    private data class Request(val span: GoHoverSpan, val stamp: Long, val position: Position, val generation: Long, val revision: Long)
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
            if (modifierMask(e.keyCode) != 0) {
                held = matches(e.modifiersEx); update()
            }
        }
        override fun keyReleased(e: KeyEvent) {
            val released = modifierMask(e.keyCode)
            if (released != 0) {
                held = matches(e.modifiersEx and released.inv()); update()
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
    private fun modifierMask(key: Int) = when (key) {
        KeyEvent.VK_CONTROL -> InputEvent.CTRL_DOWN_MASK
        KeyEvent.VK_META -> InputEvent.META_DOWN_MASK
        KeyEvent.VK_SHIFT -> InputEvent.SHIFT_DOWN_MASK
        KeyEvent.VK_ALT -> InputEvent.ALT_DOWN_MASK
        KeyEvent.VK_ALT_GRAPH -> InputEvent.ALT_GRAPH_DOWN_MASK
        else -> 0
    }
    private fun matches(mask: Int): Boolean {
        val modifiers = goNavigationModifiers(mask)
        if (modifiers == 0) return false
        return KeymapManager.getInstance().activeKeymap.getShortcuts("GotoDeclaration")
            .filterIsInstance<MouseShortcut>().any {
                it.button in 1..3 && it.clickCount == 1 && goNavigationModifiers(it.modifiers) == modifiers
            }
    }
    private fun clear() {
        val popup = definitionPopup
        definitionPopup = null
        popup?.cancel()
        highlighter?.dispose(); highlighter = null
    }
    private fun valid(request: Request, client: LspClient): Boolean {
        val project = editor.project ?: return false
        return active() && held && current == request && generation == request.generation && doc.modificationStamp == request.stamp &&
            project.getService(GoVisionRevision::class.java).value == request.revision && goSessionCurrent(project, client)
    }
    private fun showDefinition(request: Request, text: String) {
        // Native label/popup colors and padding; no text-area chrome or raw HTML
        // from the server. Keep the compact signature distinct from full docs.
        val font = editor.colorsScheme.getFont(EditorFontType.PLAIN)
        val gc = component.graphicsConfiguration
        val screenWidth = if (gc == null) component.width else gc.bounds.width - java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc).let { it.left + it.right }
        val screenHeight = if (gc == null) component.height else gc.bounds.height - java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc).let { it.top + it.bottom }
        val area = JBTextArea().apply {
            isFocusable = false; isEditable = false; isOpaque = false
            this.font = font
            foreground = javax.swing.UIManager.getColor("Label.foreground") ?: foreground
            border = JBUI.Borders.empty(8, 12)
            val metrics = getFontMetrics(font)
            val wrapped = goWrapDefinition(text, (screenWidth - JBUI.scale(64)).coerceAtLeast(1), metrics::stringWidth)
            val limit = ((screenHeight - JBUI.scale(64)) / metrics.height.coerceAtLeast(1)).coerceAtLeast(1)
            val lines = wrapped.lines()
            this.text = if (lines.size <= limit) wrapped else (lines.take((limit - 1).coerceAtLeast(0)) + "…").joinToString("\n")
        }
        val popup = JBPopupFactory.getInstance().createComponentPopupBuilder(area, null)
            // The editor's own mouse/focus listeners cancel this hint. Do not
            // let popup outside-click handling consume the navigation gesture.
            .setFocusable(false).setRequestFocus(false).setCancelOnClickOutside(false).createPopup()
        val old = definitionPopup
        definitionPopup = null
        old?.cancel()
        definitionPopup = popup
        val point = editor.offsetToXY(request.span.start)
        point.translate(0, editor.lineHeight + 3)
        popup.show(RelativePoint(component, point))
    }
    fun reset() { held = false; offset = -1; invalidate() }
    fun projectChanged(revision: Long) {
        if (current?.let { it.revision != revision } == true) { invalidate(); update() }
    }
    private fun invalidate() { generation++; current = null; ready = false; alarm.cancelAllRequests(); clear() }
    private fun active() = !closed && !editor.isDisposed && editor.project?.isDisposed == false && component.isShowing && component.isFocusOwner
    private fun update() {
        val span = if (held && active()) goHoverSpan(doc.charsSequence, offset) else null
        if (span == null) { invalidate(); return }
        if (current?.let { it.span == span && it.stamp == doc.modificationStamp && it.revision == editor.project?.getService(GoVisionRevision::class.java)?.value } == true) return
        invalidate()
        val line = doc.getLineNumber(span.start)
        current = Request(span, doc.modificationStamp, Position(line, span.start - doc.getLineStartOffset(line)), generation, editor.project?.getService(GoVisionRevision::class.java)?.value ?: return)
        alarm.addRequest({ ready = true; launch() }, 120)
    }
    private fun launch() {
        if (running || !ready || !active() || !held) return
        val request = current ?: return
        val project = editor.project ?: return
        val file = FileDocumentManager.getInstance().getFile(doc) ?: return
        ready = false; running = true
        app.executeOnPooledThread {
            try {
                if (permits.tryAcquire()) {
                    try {
                        if (!project.isDisposed && file.isValid && doc.modificationStamp == request.stamp) {
                            val runningClient = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                                .singleOrNull { it.state.toString().equals("Running", true) }
                            if (runningClient != null) {
                                val id = runningClient.getDocumentIdentifier(file)
                                val result = runningClient.sendRequestSync(1200) { it.textDocumentService.definition(DefinitionParams(id, request.position)) }
                                val raw = result?.let { if (it.isLeft) it.left.map { loc -> GoVisionQueries.Target(loc.uri, loc.range.start.line, loc.range.start.character) }
                                    else it.right.map { loc -> GoVisionQueries.Target(loc.targetUri, loc.targetSelectionRange.start.line, loc.targetSelectionRange.start.character) } }
                                val navigable = raw?.takeIf { it.isNotEmpty() }?.let { GoTargetResolver(runningClient).resolve(it) } != null
                                val declaration = if (!navigable && generation == request.generation)
                                    goFunctionSymbolAt(runningClient, file, request.position, 800) else null
                                if ((navigable || declaration != null) && generation == request.generation) {
                                    // Publish the already-confirmed underline before requesting hover.
                                    app.invokeLater {
                                        if (valid(request, runningClient)) {
                                            clear()
                                            val attributes = editor.colorsScheme.getAttributes(EditorColors.REFERENCE_HYPERLINK_COLOR)
                                            if (attributes != null) highlighter = editor.markupModel.addRangeHighlighter(request.span.start, request.span.end,
                                                HighlighterLayer.LAST, attributes, HighlighterTargetArea.EXACT_RANGE)
                                        }
                                    }
                                    val hover = runningClient.sendRequestSync(1200) { it.textDocumentService.hover(HoverParams(id, request.position)) }
                                    val contents = hover?.contents
                                    val value = contents?.let { c ->
                                        if (c.isRight) c.right.value else {
                                            c.left.firstOrNull { it.isRight && it.right.language == "go" }?.right?.value
                                                ?: c.left.firstNotNullOfOrNull { part ->
                                                    (if (part.isLeft) part.left else part.right.value).takeIf { it.isNotBlank() }
                                                }
                                        }
                                    }
                                    val brief = value?.let(::goBriefDefinition) ?: declaration?.let { symbol ->
                                        // For the SDK documentation pseudo-package, the
                                        // server-confirmed source declaration itself is a
                                        // useful presentation even when hover is unavailable.
                                        val source = if (isGoBuiltinSource(project, file)) ReadAction.computeBlocking<String?, RuntimeException> {
                                            val line = symbol.selectionRange.start.line
                                            if (doc.modificationStamp != request.stamp || line !in 0 until doc.lineCount) null
                                            else doc.charsSequence.subSequence(doc.getLineStartOffset(line),
                                                minOf(doc.getLineEndOffset(line), doc.getLineStartOffset(line) + 512)).toString()
                                        } else null
                                        source?.let(::goBriefDefinition) ?: symbol.detail?.let(::goBriefDefinition)
                                    }
                                    if (brief != null) app.invokeLater {
                                        if (valid(request, runningClient)) showDefinition(request, brief)
                                    }
                                }
                            }
                        }
                    } finally { permits.release() }
                }
            } catch (_: ProcessCanceledException) { /* Stale visual result. */ }
            catch (_: Exception) { /* Leave ordinary navigation untouched. */ }
            finally {
                app.invokeLater {
                    running = false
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
