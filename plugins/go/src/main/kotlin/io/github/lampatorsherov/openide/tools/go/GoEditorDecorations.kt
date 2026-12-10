package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.codeVision.CodeVisionEntry
import com.intellij.codeInsight.codeVision.CodeVisionHost
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.util.Alarm
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseEvent
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Shared, event-driven relation/usage computation. Native providers only consume
 * snapshots. One worker per visible editor, two globally, no polling or EDT RPC. */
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
        private val permits = Semaphore(2, true)
        private val log = Logger.getInstance(GoEditorDecorations::class.java)
        private fun supported(editor: Editor): Boolean = !editor.isDisposed && editor.project?.isDisposed == false &&
            FileDocumentManager.getInstance().getFile(editor.document)?.extension == "go"
        private fun install(editor: Editor): State? {
            if (!supported(editor)) return null
            return editor.getUserData(stateKey) ?: State(editor).also { state ->
                Disposer.register(ApplicationManager.getApplication().getService(GoDecorationLifetime::class.java), state)
                editor.putUserData(stateKey, state)
                try { GoEditorColors.install(editor) } catch (e: ProcessCanceledException) { throw e } catch (e: Exception) { log.warn("Cannot apply Go editor color defaults", e) }
                state.changed(true)
            }
        }
        internal fun refresh(project: Project) {
            ApplicationManager.getApplication().invokeLater {
                if (!project.isDisposed) EditorFactory.getInstance().allEditors.filter { it.project === project }.forEach { editor ->
                    install(editor)?.changed(true)
                }
            }
        }
        internal fun entries(editor: Editor, view: GoCodeVision.View, kind: GoLensKind): List<Pair<TextRange, CodeVisionEntry>> {
            if (!supported(editor)) return emptyList()
            val state = editor.getUserData(stateKey)
            state?.cached(view, kind)?.let { return GoVisionQueries.entries(editor, kind, it) }
            ApplicationManager.getApplication().invokeLater { if (!editor.isDisposed) install(editor)?.request(view, kind) }
            return emptyList()
        }
        private fun invalidate(project: Project, kinds: Collection<GoLensKind>) {
            if (!project.isDisposed && kinds.isNotEmpty()) {
                project.getService(CodeVisionHost::class.java)?.invalidateProvider(
                    CodeVisionHost.LensInvalidateSignal(null, kinds.map { it.providerId }))
            }
        }
    }
    private class State(private val editor: Editor) : Disposable {
        private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
        @Volatile private var closed = false
        @Volatile private var generation = 0L
        @Volatile private var cache: Map<GoLensKind, GoVisionQueries.Result> = emptyMap()
        private var view: GoCodeVision.View? = null
        private var running = false
        private var runningGeneration = -1L
        private var runningKinds = emptySet<GoLensKind>()
        private var ready = false
        private var invalidatePending = false
        private val pending = linkedSetOf<GoLensKind>()
        private var published: GoVisionQueries.Result? = null
        private val markers = ArrayList<RangeHighlighter>()
        private val scroll = VisibleAreaListener { event ->
            if (event.oldRectangle?.y != event.newRectangle.y || event.oldRectangle?.height != event.newRectangle.height) changed(false)
        }
        private val visibility = HierarchyListener { event ->
            if ((event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong()) != 0L) {
                if (editor.contentComponent.isShowing) changed(true)
                else {
                    generation++
                    alarm.cancelAllRequests(); pending.clear(); ready = false
                    view = null; cache = emptyMap(); clearMarkers()
                }
            }
        }
        init {
            editor.contentComponent.addHierarchyListener(visibility)
            editor.scrollingModel.addVisibleAreaListener(scroll)
            editor.document.addDocumentListener(object : DocumentListener {
                override fun documentChanged(event: DocumentEvent) {
                    val app = ApplicationManager.getApplication()
                    app.invokeLater { if (!closed) changed(false) }
                }
            }, this)
        }
        private fun active() = !closed && !editor.isDisposed && editor.project?.isDisposed == false && editor.contentComponent.isShowing
        fun cached(view: GoCodeVision.View, kind: GoLensKind): GoVisionQueries.Result? = cache[kind]?.takeIf { it.view.covers(view) }
        fun changed(force: Boolean) {
            if (!active()) return
            val current = GoCodeVision.capture(editor)
            if (!force && view?.covers(current) == true) return
            val old = view
            view = current.copy(first = (current.first - 16).coerceAtLeast(0), last = current.last + 16); generation++; cache = emptyMap(); pending.clear()
            if (force || old?.stamp != current.stamp || !ProbeSettings.enabled("markers")) clearMarkers()
            if (ProbeSettings.enabled("markers")) pending.add(GoLensKind.IMPLEMENTATIONS)
            invalidatePending = true
            schedule()
        }
        fun request(requested: GoCodeVision.View, kind: GoLensKind) {
            if (!active()) return
            val current = GoCodeVision.capture(editor)
            if (view?.covers(current) != true) changed(false)
            if (view?.covers(requested) != true || cached(current, kind) != null) return
            if (running && runningGeneration == generation && kind in runningKinds) return
            if (pending.add(kind)) schedule()
        }
        private fun schedule() {
            ready = false
            alarm.cancelAllRequests()
            alarm.addRequest({
                if (!active()) return@addRequest
                ready = true
                if (invalidatePending) {
                    invalidatePending = false
                    editor.project?.let { invalidate(it, GoLensKind.entries) }
                }
                drain()
            }, 350)
        }
        private fun drain() {
            if (!active() || running || !ready || pending.isEmpty()) return
            val requested = view ?: return
            val kinds = pending.toSet(); pending.clear()
            val ticket = generation
            running = true; runningGeneration = ticket; runningKinds = kinds
            ApplicationManager.getApplication().executeOnPooledThread {
                var acquired = false
                var result: Map<GoLensKind, GoVisionQueries.Result> = emptyMap()
                fun current() = !closed && !editor.isDisposed && generation == ticket && editor.document.modificationStamp == requested.stamp
                try {
                    // Wait only on a pooled worker, not a platform read action or EDT.
                    while (current() && !acquired) acquired = permits.tryAcquire(150, TimeUnit.MILLISECONDS)
                    if (acquired && current()) result = GoVisionQueries.query(editor, requested, kinds, ::current)
                } catch (_: ProcessCanceledException) {
                    // A later actual editor/server event may retry a cancelled request.
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } catch (e: Exception) {
                    log.warn("Go Code Vision request failed", e)
                } finally {
                    if (acquired) permits.release()
                    ApplicationManager.getApplication().invokeLater {
                        running = false; runningKinds = emptySet()
                        if (active() && generation == ticket && view == requested && editor.document.modificationStamp == requested.stamp) {
                            // Even a failed attempt is an empty snapshot for this view, never
                            // a zero usage count. Avoid retry/invalidate loops on a timeout.
                            val attempts = kinds.associateWith { result[it] ?: GoVisionQueries.Result(requested, null, emptyList()) }
                            cache = cache + attempts
                            attempts[GoLensKind.IMPLEMENTATIONS]?.let(::publishMarkers)
                            editor.project?.let { invalidate(it, kinds) }
                        }
                        drain()
                    }
                }
            }
        }
        private fun clearMarkers() {
            if (!editor.isDisposed) markers.filter { it.isValid }.forEach { editor.markupModel.removeHighlighter(it) }
            markers.clear(); published = null
        }
        private fun publishMarkers(result: GoVisionQueries.Result) {
            if (!ProbeSettings.enabled("markers") || editor.isDisposed || result.client == null) { clearMarkers(); return }
            if (published == result) return
            clearMarkers()
            val project = editor.project ?: return
            val client = result.client
            for (hit in result.hits.filter { it.line in 0 until editor.document.lineCount }) {
                val highlighter = editor.markupModel.addLineHighlighter(hit.line, HighlighterLayer.ADDITIONAL_SYNTAX, null as TextAttributes?)
                highlighter.gutterIconRenderer = object : GutterIconRenderer() {
                    override fun getIcon() = if (hit.forward) AllIcons.Gutter.ImplementedMethod else AllIcons.Gutter.ImplementingMethod
                    override fun getTooltipText() = if (hit.forward) "Go implementations (${hit.targets.size})" else "Implemented Go interfaces (${hit.targets.size})"
                    override fun isNavigateAction() = true
                    override fun getClickAction() = object : DumbAwareAction() {
                        override fun actionPerformed(e: AnActionEvent) {
                            if (editor.isDisposed || editor.document.modificationStamp != result.view.stamp) return
                            GoVisionQueries.showTargets(project, editor, client, hit.targets, if (hit.forward) "Go implementations" else "Implemented Go interfaces", e.inputEvent as? MouseEvent, hit.offset)
                        }
                    }
                    override fun equals(other: Any?) = this === other
                    override fun hashCode() = System.identityHashCode(this)
                }
                markers.add(highlighter)
            }
            published = result
        }
        override fun dispose() {
            closed = true; generation++; cache = emptyMap(); pending.clear()
            if (!editor.isDisposed) {
                editor.contentComponent.removeHierarchyListener(visibility)
                editor.scrollingModel.removeVisibleAreaListener(scroll)
                clearMarkers()
            }
            editor.putUserData(stateKey, null)
        }
    }
}

@Service(Service.Level.APP)
class GoDecorationLifetime : Disposable {
    override fun dispose() = Unit
}
