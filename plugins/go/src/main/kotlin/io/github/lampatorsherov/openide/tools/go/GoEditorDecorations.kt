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
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.RangeMarker
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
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
        private val inlayLog = Logger.getInstance("openide.go.lsp.recovery")
        private fun supported(editor: Editor): Boolean = !editor.isDisposed && editor.project?.isDisposed == false &&
            FileDocumentManager.getInstance().getFile(editor.document)?.extension == "go"
        private fun install(editor: Editor): State? {
            if (!supported(editor)) return null
            editor.project?.getService(GoVisionRevision::class.java)
            return editor.getUserData(stateKey) ?: State(editor).also { state ->
                Disposer.register(ApplicationManager.getApplication().getService(GoDecorationLifetime::class.java), state)
                editor.putUserData(stateKey, state)
                try { GoEditorColors.install(editor) } catch (e: ProcessCanceledException) { throw e } catch (e: Exception) { log.warn("Cannot apply Go editor color defaults", e) }
                state.changed(true)
            }
        }
        internal fun importDiagnostic(project: Project, document: com.intellij.openapi.editor.Document,
                                      diagnostic: org.eclipse.lsp4j.Diagnostic, message: String, endOffset: Int, stamp: Long) {
            ApplicationManager.getApplication().invokeLater {
                if (!project.isDisposed && document.modificationStamp == stamp) {
                    EditorFactory.getInstance().allEditors.filter { it.project === project && it.document === document &&
                        !it.isDisposed }.forEach { editor ->
                        editor.getUserData(stateKey)?.offerImport(diagnostic, message, stamp, endOffset)
                    }
                }
            }
        }
        internal fun resetAutoImports(project: Project) {
            if (!project.isDisposed) EditorFactory.getInstance().allEditors.filter { it.project === project }.forEach { editor ->
                editor.getUserData(stateKey)?.resetAutoImports()
            }
        }
        internal fun projectChanged(project: Project, discardTargets: Boolean = false) {
            if (!project.isDisposed) EditorFactory.getInstance().allEditors.filter { it.project === project }.forEach { editor ->
                install(editor)?.changed(false, discardTargets)
            }
        }
        internal fun refresh(project: Project) {
            if (!project.isDisposed) project.getService(GoVisionRevision::class.java).changed()
            ApplicationManager.getApplication().invokeLater {
                if (!project.isDisposed) EditorFactory.getInstance().allEditors.filter { it.project === project }.forEach { editor ->
                    install(editor)?.changed(true)
                }
            }
        }
        internal fun entries(editor: Editor, view: GoCodeVision.View, kind: GoLensKind): List<Pair<TextRange, CodeVisionEntry>> {
            if (!supported(editor)) return emptyList()
            val state = editor.getUserData(stateKey)
            if (state?.cached(view, kind) == null) {
                ApplicationManager.getApplication().invokeLater { if (!editor.isDisposed) install(editor)?.request(view, kind) }
            }
            // Never replace a valid visible snapshot with an empty list just because
            // the document changed. Anchors follow edits; stale targets cannot navigate.
            return state?.displayEntries(kind).orEmpty()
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
        private var inlayRefreshPending = false
        private var removedHintAnchors: List<Inlay<*>> = emptyList()
        private val ctrlHover = GoCtrlHover(editor, this)
        private val autoImports = GoAutoImports(editor, this)
        fun resetAutoImports() = autoImports.reset()
        fun offerImport(diagnostic: org.eclipse.lsp4j.Diagnostic, message: String, stamp: Long, endOffset: Int) = autoImports.offer(diagnostic, message, stamp, endOffset)
        @Volatile private var closed = false
        @Volatile private var generation = 0L
        @Volatile private var cache: Map<GoLensKind, GoVisionQueries.Result> = emptyMap()
        private var view: GoCodeVision.View? = null
        private var running = false
        private var runningGeneration = -1L
        private var runningKinds = emptySet<GoLensKind>()
        private var ready = false
        private var invalidatePending = false
        private val unavailableRetries = mutableMapOf<GoLensKind, Int>()
        private val pending = linkedSetOf<GoLensKind>()
        private data class AnchoredHit(val hit: GoVisionQueries.Hit, val range: RangeMarker, val text: String, val prefix: String)
        private data class Display(val result: GoVisionQueries.Result, val hits: List<AnchoredHit>)
        private class Marker(val highlighter: RangeHighlighter, val text: String, val prefix: String, var hit: GoVisionQueries.Hit,
                             var result: GoVisionQueries.Result)
        @Volatile private var displays: Map<GoLensKind, Display> = emptyMap()
        private val markers = ArrayList<Marker>()
        private val scroll = VisibleAreaListener { event ->
            if (event.oldRectangle?.y != event.newRectangle.y || event.oldRectangle?.height != event.newRectangle.height) changed(false)
        }
        private val visibility = HierarchyListener { event ->
            if ((event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong()) != 0L) {
                if (editor.contentComponent.isShowing) changed(true)
                else {
                    generation++
                    alarm.cancelAllRequests(); pending.clear(); ready = false
                    view = null; cache = emptyMap(); unavailableRetries.clear(); clearDisplays(); clearMarkers()
                }
            }
        }
        init {
            editor.contentComponent.addHierarchyListener(visibility)
            editor.scrollingModel.addVisibleAreaListener(scroll)
            editor.document.addDocumentListener(object : DocumentListener {
                override fun beforeDocumentChange(event: DocumentEvent) {
                    removedHintAnchors = emptyList()
                    inlayRefreshPending = false
                    if (ApplicationManager.getApplication().isDispatchThread && active() && event.oldLength > 0 &&
                        editor.project?.let(::isDedicatedGoProject) == true && ProbeSettings.hintKeys.any(ProbeSettings::hintEnabled)) {
                        val end = event.offset + event.oldLength
                        val inline = editor.inlayModel.getInlineElementsInRange(event.offset, end)
                        // Capture only native LSP inline hints whose anchor is actually deleted.
                        // Do not dispose Code Vision, debugger or other plugin inlays, or hints on an adjacent line.
                        removedHintAnchors = inline.filter { hint ->
                            val renderer = hint.renderer.javaClass.name
                            if (inlayLog.isDebugEnabled) inlayLog.debug("Go deleted-range inline renderer=$renderer")
                            goDeletedLspHint(renderer, hint.offset, event.offset, end) && event.oldFragment.any { !it.isWhitespace() }
                        }
                        inlayRefreshPending = removedHintAnchors.isNotEmpty() ||
                            event.oldFragment.any { it == '(' || it == ')' }
                    }
                }
                override fun documentChanged(event: DocumentEvent) {
                    if (ApplicationManager.getApplication().isDispatchThread) {
                        val affected = inlayRefreshPending
                        inlayRefreshPending = false
                        val removed = removedHintAnchors
                        removedHintAnchors = emptyList()
                        if (removed.isNotEmpty()) {
                            // Run after the document notification, when the inlay model has moved its anchors.
                            val stamp = editor.document.modificationStamp
                            ApplicationManager.getApplication().invokeLater {
                                if (!closed && !editor.isDisposed && editor.document.modificationStamp == stamp) {
                                    val valid = removed.filter { it.isValid }
                                    valid.forEach { Disposer.dispose(it) }
                                    inlayLog.debug("Go deleted-range native LSP inlays cleared=${valid.size}")
                                }
                            }
                        }
                        if (affected) editor.project?.getService(GoLspResultRecovery::class.java)?.edited(editor)
                    }
                    autoImports.edited(event)
                    val app = ApplicationManager.getApplication()
                    app.invokeLater { if (!closed) changed(false) }
                }
            }, this)
        }
        private fun active() = !closed && !editor.isDisposed && editor.project?.isDisposed == false && editor.contentComponent.isShowing
        fun cached(view: GoCodeVision.View, kind: GoLensKind): GoVisionQueries.Result? = cache[kind]?.takeIf { it.view.covers(view) }
        // Bounded lexical identity check only; declarations themselves come from gopls.
        private fun anchorOffset(range: RangeMarker, text: String, prefix: String): Int? {
            if (!range.isValid) return null
            val start = range.startOffset
            val end = range.endOffset
            return start.takeIf { start >= 0 && end <= editor.document.textLength && end - start == text.length &&
                GoDecorationAnchor.matches(editor.document.charsSequence, start, text) &&
                GoDecorationAnchor.prefixAt(editor.document.charsSequence, start) == prefix }
        }
        fun displayEntries(kind: GoLensKind): List<Pair<TextRange, CodeVisionEntry>> {
            val snapshot = displays[kind] ?: return emptyList()
            return com.intellij.openapi.application.ReadAction.compute<List<Pair<TextRange, CodeVisionEntry>>, RuntimeException> {
                if (closed || editor.isDisposed) emptyList() else GoVisionQueries.entries(editor, kind, snapshot.result,
                    snapshot.hits.mapNotNull { anchor ->
                        anchorOffset(anchor.range, anchor.text, anchor.prefix)?.let { anchor.hit to it }
                    })
            }
        }
        private fun clearDisplay(kind: GoLensKind) {
            val old = displays[kind] ?: return
            displays = displays - kind
            old.hits.forEach { it.range.dispose() }
        }
        private fun clearDisplays() {
            val old = displays; displays = emptyMap()
            old.values.forEach { display -> display.hits.forEach { it.range.dispose() } }
        }
        private fun publishDisplay(kind: GoLensKind, result: GoVisionQueries.Result) {
            val document = editor.document
            val anchors = result.hits.mapNotNull { hit ->
                val text = GoDecorationAnchor.textAt(document.charsSequence, hit.offset) ?: return@mapNotNull null
                val prefix = GoDecorationAnchor.prefixAt(document.charsSequence, hit.offset) ?: return@mapNotNull null
                AnchoredHit(hit, document.createRangeMarker(hit.offset, hit.offset + text.length), text, prefix)
            }
            val previous = displays[kind]
            displays = displays + (kind to Display(result, anchors))
            previous?.hits?.forEach { it.range.dispose() }
        }
        fun changed(force: Boolean, discardTargets: Boolean = false) {
            if (force) ctrlHover.reset()
            if (!active()) return
            val current = GoCodeVision.capture(editor)
            ctrlHover.projectChanged(current.revision)
            if (!force && !discardTargets && view?.covers(current) == true) return
            view = current.copy(first = (current.first - 16).coerceAtLeast(0), last = current.last + 16); generation++; cache = emptyMap(); pending.clear(); unavailableRetries.clear()
            if (force || discardTargets) clearDisplays()
            if (force || discardTargets || !ProbeSettings.enabled("markers")) clearMarkers()
            else pruneMarkers()
            if (ProbeSettings.enabled("markers")) pending.add(GoLensKind.IMPLEMENTATIONS)
            invalidatePending = true
            if (discardTargets) editor.project?.let { invalidate(it, GoLensKind.entries) }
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
        private fun schedule(delay: Int = 350) {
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
            }, delay)
        }
        private fun drain() {
            if (!active() || running || !ready || pending.isEmpty()) return
            val requested = view ?: return
            val kinds = pending.toSet(); pending.clear()
            val ticket = generation
            val previous = cache
            val revision = editor.project?.getService(GoVisionRevision::class.java) ?: return
            running = true; runningGeneration = ticket; runningKinds = kinds
            ApplicationManager.getApplication().executeOnPooledThread {
                var acquired = false
                var result: Map<GoLensKind, GoVisionQueries.Result> = emptyMap()
                fun current() = !closed && !editor.isDisposed && generation == ticket && revision.value == requested.revision && editor.document.modificationStamp == requested.stamp
                try {
                    // Wait only on a pooled worker, not a platform read action or EDT.
                    while (current() && !acquired) acquired = permits.tryAcquire(150, TimeUnit.MILLISECONDS)
                    if (acquired && current()) result = GoVisionQueries.query(editor, requested, kinds, previous, ::current)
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
                        if (active() && generation == ticket && revision.value == requested.revision && view == requested && editor.document.modificationStamp == requested.stamp) {
                            // Failed attempts get bounded retries; never publish them as zero counts.
                            val attempts = kinds.associateWith { result[it] ?: GoVisionQueries.Result(requested, null, emptyList(), unavailable = true) }
                            attempts.forEach { (kind, snapshot) ->
                                if (snapshot.client != null) publishDisplay(kind, snapshot)
                                else {
                                    // Do not leave an old count or gutter pointing at deleted sources.
                                    clearDisplay(kind)
                                    if (kind == GoLensKind.IMPLEMENTATIONS) clearMarkers()
                                }
                            }
                            cache = cache + attempts
                            pending.addAll(attempts.filterValues { it.remaining.isNotEmpty() }.keys)
                            val retry = attempts.filter { (kind, snapshot) -> snapshot.unavailable &&
                                (unavailableRetries[kind] ?: 0) < GO_TARGET_RETRIES }.keys
                            retry.forEach { unavailableRetries[it] = (unavailableRetries[it] ?: 0) + 1 }
                            cache = cache - retry
                            pending.addAll(retry)
                            attempts[GoLensKind.IMPLEMENTATIONS]?.takeIf { it.client != null }?.let(::publishMarkers)
                            editor.project?.let { invalidate(it, kinds) }
                            if (retry.isNotEmpty() || attempts.values.any { it.remaining.isNotEmpty() && it.remaining.all { decl -> decl.attempt > 0 } }) {
                                schedule(600)
                            }
                        }
                        drain()
                    }
                }
            }
        }
        private fun removeMarker(marker: Marker) {
            if (!editor.isDisposed && marker.highlighter.isValid) editor.markupModel.removeHighlighter(marker.highlighter)
        }
        private fun clearMarkers() {
            markers.forEach(::removeMarker); markers.clear()
        }
        private fun pruneMarkers() {
            val iterator = markers.iterator()
            while (iterator.hasNext()) {
                val marker = iterator.next()
                if (anchorOffset(marker.highlighter, marker.text, marker.prefix) == null) { removeMarker(marker); iterator.remove() }
            }
        }
        private fun publishMarkers(result: GoVisionQueries.Result) {
            if (!ProbeSettings.enabled("markers") || editor.isDisposed || result.client == null) { clearMarkers(); return }
            val project = editor.project ?: return
            pruneMarkers()
            val remaining = markers.toMutableList()
            val next = ArrayList<Marker>()
            for (hit in result.hits) {
                val text = GoDecorationAnchor.textAt(editor.document.charsSequence, hit.offset) ?: continue
                val prefix = GoDecorationAnchor.prefixAt(editor.document.charsSequence, hit.offset) ?: continue
                val existing = remaining.firstOrNull { it.highlighter.startOffset == hit.offset &&
                    it.text == text && it.prefix == prefix && it.hit.forward == hit.forward }
                if (existing != null) {
                    // Keep the installed highlighter/renderer. Only replace its semantic snapshot.
                    remaining.remove(existing); existing.hit = hit; existing.result = result; next.add(existing)
                    continue
                }
                val highlighter = editor.markupModel.addRangeHighlighter(hit.offset, hit.offset + text.length,
                    HighlighterLayer.ADDITIONAL_SYNTAX, null as TextAttributes?, HighlighterTargetArea.EXACT_RANGE)
                val marker = Marker(highlighter, text, prefix, hit, result)
                highlighter.gutterIconRenderer = object : GutterIconRenderer() {
                    override fun getIcon() = if (marker.hit.forward) AllIcons.Gutter.ImplementedMethod else AllIcons.Gutter.ImplementingMethod
                    override fun getTooltipText() = if (marker.hit.forward) "Go implementations (${marker.hit.targets.size})" else "Implemented Go interfaces (${marker.hit.targets.size})"
                    override fun isNavigateAction() = true
                    override fun getClickAction() = object : DumbAwareAction() {
                        override fun actionPerformed(e: AnActionEvent) {
                            val snapshot = marker.result
                            val client = snapshot.client ?: return
                            if (!GoVisionQueries.isCurrent(project, editor, snapshot) || !marker.highlighter.isValid) {
                                goTargetsOutdated(project, editor); return
                            }
                            val current = marker.hit
                            GoVisionQueries.showTargets(project, editor, client, current.targets, if (current.forward) "Go implementations" else "Implemented Go interfaces", e.inputEvent as? MouseEvent, marker.highlighter.startOffset) { GoVisionQueries.isCurrent(project, editor, snapshot) }
                        }
                    }
                    override fun equals(other: Any?) = this === other
                    override fun hashCode() = System.identityHashCode(this)
                }
                next.add(marker)
            }
            remaining.forEach(::removeMarker)
            markers.clear(); markers.addAll(next)
        }
        override fun dispose() {
            closed = true; generation++; cache = emptyMap(); pending.clear(); unavailableRetries.clear(); clearDisplays()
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
