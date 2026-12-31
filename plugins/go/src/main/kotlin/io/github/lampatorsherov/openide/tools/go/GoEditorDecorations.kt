package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.codeVision.CodeVisionEntry
import com.intellij.codeInsight.codeVision.CodeVisionHost
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.RangeMarker
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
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
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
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
        event.editor.getUserData(stateKey)?.let {
            Disposer.dispose(it)
            event.editor.putUserData(stateKey, null)
        }
    }
    companion object {
        private val stateKey = Key.create<State>("openide.go.editor.decorations")
        private val permits = Semaphore(2, true)
        private val log = Logger.getInstance(GoEditorDecorations::class.java)
        private fun supported(editor: Editor): Boolean = !editor.isDisposed && editor.project?.isDisposed == false &&
            FileDocumentManager.getInstance().getFile(editor.document)?.let { isGoTextMateSource(it) } == true
        private fun install(editor: Editor): State? {
            if (!supported(editor)) return null
            editor.project?.getService(GoVisionRevision::class.java)
            return editor.getUserData(stateKey) ?: State(editor).also { state ->
                goWarmDocumentIndent(editor.document)
                Disposer.register(ApplicationManager.getApplication().getService(GoDecorationLifetime::class.java), state)
                editor.putUserData(stateKey, state)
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
                val state = editor.getUserData(stateKey)
                if (state != null && !supported(editor)) {
                    Disposer.dispose(state)
                    invalidate(project, GoLensKind.entries)
                } else install(editor)?.changed(false, discardTargets)
            }
        }
        /** Native Run from Context consumes the same already published LSP
         * declaration snapshot. Never query gopls from an action update. */
        internal fun runSelection(editor: Editor, offset: Int): GoRunSelection? =
            if (supported(editor)) editor.getUserData(stateKey)?.runSelection(offset) else null

        internal fun testResultsChanged(project: Project, files: Set<String>) {
            if (!project.isDisposed) EditorFactory.getInstance().allEditors.filter { it.project === project }.forEach { editor ->
                if (FileDocumentManager.getInstance().getFile(editor.document)?.url in files) editor.getUserData(stateKey)?.refreshRunIcons()
            }
        }
        internal fun refresh(project: Project) {
            if (!project.isDisposed) project.getService(GoVisionRevision::class.java).changed()
            ApplicationManager.getApplication().invokeLater {
                if (!project.isDisposed) EditorFactory.getInstance().allEditors.filter { it.project === project }.forEach { editor ->
                    install(editor)?.let { it.changed(true); it.resumeAutoImports() }
                }
            }
        }
        internal fun entries(editor: Editor, view: GoCodeVision.View, kind: GoLensKind): List<Pair<TextRange, CodeVisionEntry>> {
            if (!supported(editor)) return emptyList()
            val state = editor.getUserData(stateKey)
            if (state?.cached(view, kind) == null) {
                ApplicationManager.getApplication().invokeLater { if (!editor.isDisposed) install(editor)?.request(view, kind) }
            }
            // A viewport change may reuse a valid snapshot. A semantic revision
            // change must not display old counts as if they were current.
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
        private val ctrlHover = GoCtrlHover(editor, this)
        private val autoImports = GoAutoImports(editor, this)
        fun resetAutoImports() = autoImports.reset()
        fun resumeAutoImports() = autoImports.resume()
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
        private val pending = linkedSetOf<GoLensKind>()
        private data class AnchoredHit(val hit: GoVisionQueries.Hit, val range: RangeMarker, val text: String, val prefix: String)
        private data class Display(val result: GoVisionQueries.Result, val hits: List<AnchoredHit>)
        private class Marker(val highlighter: RangeHighlighter, val text: String, val prefix: String, var hit: GoVisionQueries.Hit,
                             var result: GoVisionQueries.Result)
        @Volatile private var displays: Map<GoLensKind, Display> = emptyMap()
        private val markers = ArrayList<Marker>()
        private val runMarkers = ArrayList<RangeHighlighter>()
        private var runView: GoCodeVision.View? = null
        @Volatile private var runSnapshot: GoRunMarkersSnapshot? = null
        private var runPending = false
        private var runRetried = false
        private val scroll = VisibleAreaListener { event ->
            if (event.oldRectangle?.y != event.newRectangle.y || event.oldRectangle?.height != event.newRectangle.height) changed(false)
        }
        private val visibility = HierarchyListener { event ->
            if ((event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong()) != 0L) {
                if (editor.contentComponent.isShowing) changed(true)
                else {
                    goCancelDeclaration(editor)
                    goCancelPendingTarget(editor)
                    generation++
                    alarm.cancelAllRequests(); pending.clear(); ready = false
                    view = null; cache = emptyMap(); clearDisplays(); clearMarkers(); clearRunMarkers(); runPending = false
                }
            }
        }
        private val navigationFocus = object : FocusAdapter() {
            override fun focusLost(e: FocusEvent) { goCancelDeclaration(editor, onlyPending = true) }
        }
        init {
            editor.contentComponent.addFocusListener(navigationFocus)
            editor.caretModel.addCaretListener(object : CaretListener {
                override fun caretPositionChanged(event: CaretEvent) {
                    goCancelDeclaration(editor)
                    goCancelPendingTarget(editor)
                }
            }, this)
            editor.contentComponent.addHierarchyListener(visibility)
            editor.scrollingModel.addVisibleAreaListener(scroll)
            editor.document.addDocumentListener(object : DocumentListener {
                override fun documentChanged(event: DocumentEvent) {
                    goCancelDeclaration(editor)
                    goCancelPendingTarget(editor)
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
            return com.intellij.openapi.application.ReadAction.computeBlocking<List<Pair<TextRange, CodeVisionEntry>>, RuntimeException> {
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
            val semanticChange = view?.sameSource(current) != true
            if (semanticChange || discardTargets) {
                goCancelDeclaration(editor)
                goCancelPendingTarget(editor)
            }
            view = current.copy(first = (current.first - 16).coerceAtLeast(0), last = current.last + 16); generation++; cache = emptyMap(); pending.clear()
            if (force || discardTargets || semanticChange) clearDisplays()
            if (force || discardTargets || semanticChange || !GoSettings.enabled("markers")) clearMarkers()
            else pruneMarkers()
            if (GoSettings.enabled("markers")) pending.add(GoLensKind.IMPLEMENTATIONS)
            if (force || discardTargets || semanticChange) { clearRunMarkers(); runRetried = false }
            runPending = runView?.sameSource(current) != true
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
            if (!active() || running || !ready || (pending.isEmpty() && !runPending)) return
            val requested = view ?: return
            val kinds = pending.toSet(); pending.clear()
            val queryRun = runPending; runPending = false
            val ticket = generation
            val previous = cache
            val revision = editor.project?.getService(GoVisionRevision::class.java) ?: return
            running = true; runningGeneration = ticket; runningKinds = kinds
            ApplicationManager.getApplication().executeOnPooledThread {
                var acquired = false
                var result: Map<GoLensKind, GoVisionQueries.Result> = emptyMap()
                var runs = GoRunMarkersQuery()
                fun current() = !closed && !editor.isDisposed && generation == ticket && revision.value == requested.revision && editor.document.modificationStamp == requested.stamp
                try {
                    // Wait only on a pooled worker, not a platform read action or EDT.
                    while (current() && !acquired) acquired = permits.tryAcquire(150, TimeUnit.MILLISECONDS)
                    if (acquired && current()) {
                        if (queryRun) runs = goQueryRunMarkers(editor, requested)
                        if (current() && kinds.isNotEmpty()) result = GoVisionQueries.query(editor, requested, kinds, previous, ::current)
                    }
                } catch (_: ProcessCanceledException) {
                    // A later actual editor/server event may retry a cancelled request.
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } catch (e: Exception) {
                    log.warn("Go Code Vision request failed (${e.javaClass.simpleName})")
                } finally {
                    if (acquired) permits.release()
                    ApplicationManager.getApplication().invokeLater {
                        running = false; runningKinds = emptySet()
                        if (active() && generation == ticket && revision.value == requested.revision && view == requested && editor.document.modificationStamp == requested.stamp) {
                            // No timed retries: failed attempts never become zero counts.
                            val attempts = kinds.associateWith { result[it] ?: GoVisionQueries.Result(requested, null, emptyList()) }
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
                            attempts[GoLensKind.IMPLEMENTATIONS]?.takeIf { it.client != null }?.let(::publishMarkers)
                            if (queryRun) {
                                clearRunMarkers()
                                runs.snapshot?.let(::publishRunMarkers)
                                if (runs.retryable) {
                                    // One bounded retry for a transient RPC failure,
                                    // never a periodic poll or a cached empty result.
                                    if (!runRetried) {
                                        runRetried = true
                                        runPending = true
                                        schedule()
                                    }
                                } else runView = requested
                            }
                            editor.project?.let { invalidate(it, kinds) }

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
            if (!GoSettings.enabled("markers") || editor.isDisposed || result.client == null) { clearMarkers(); return }
            val project = editor.project ?: return
            pruneMarkers()
            val remaining = markers.toMutableList()
            val next = ArrayList<Marker>()
            for (hit in result.hits) {
                if (hit.targets.any { it.source?.current() != true }) continue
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
                            goCancelDeclaration(editor)
                            goCancelPendingTarget(editor)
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
        private fun clearRunMarkers() {
            if (!editor.isDisposed) runMarkers.filter { it.isValid }.forEach { editor.markupModel.removeHighlighter(it) }
            runMarkers.clear(); runView = null; runSnapshot = null
        }
        fun runSelection(offset: Int): GoRunSelection? {
            val snapshot = runSnapshot ?: return null
            val project = editor.project ?: return null
            val document = editor.document
            if (closed || editor.isDisposed || project.isDisposed ||
                offset !in 0..document.textLength || document.modificationStamp != snapshot.view.stamp ||
                project.getService(GoVisionRevision::class.java).value != snapshot.view.revision ||
                !goSessionCurrent(project, snapshot.client) ||
                FileDocumentManager.getInstance().getFile(document) != snapshot.file) return null
            val line = document.getLineNumber(offset)
            val symbol = snapshot.symbols.singleOrNull { it.position.line == line } ?: return null
            val start = goUtf16Offset(symbol.position.line, symbol.position.character, document.lineCount,
                document::getLineStartOffset, document::getLineEndOffset) ?: return null
            if (!GoDecorationAnchor.matches(document.charsSequence, start, symbol.name) ||
                goContextTarget(project, snapshot.file, symbol.mode != null, requireSource = true) != snapshot.target ||
                runSnapshot !== snapshot) return null
            return GoRunSelection(snapshot.target, symbol.mode != null, symbol.mode ?: GoTestMode.TEST,
                listOfNotNull(symbol.name.takeIf { symbol.mode != null }))
        }
        fun refreshRunIcons() {
            val snapshot = runSnapshot ?: return
            if (!active() || !snapshot.view.sameSource(GoCodeVision.capture(editor))) return
            val project = editor.project ?: return
            if (!goSessionCurrent(project, snapshot.client) ||
                goContextTarget(project, snapshot.file, snapshot.file.name.endsWith("_test.go"), requireSource = true) != snapshot.target) return
            // Refresh only the presentation of a still-current semantic snapshot.
            // No new CodeLens/documentSymbol query on completion of a test.
            clearRunMarkers()
            publishRunMarkers(snapshot)
            runView = snapshot.view
        }
        private fun publishRunMarkers(snapshot: GoRunMarkersSnapshot) {
            val project = editor.project ?: return
            if (!goSessionCurrent(project, snapshot.client) ||
                goContextTarget(project, snapshot.file, snapshot.file.name.endsWith("_test.go"), requireSource = true) != snapshot.target) return
            runSnapshot = snapshot
            val document = editor.document
            for (symbol in snapshot.symbols) {
                val pos = symbol.position
                val offset = goUtf16Offset(pos.line, pos.character, document.lineCount, document::getLineStartOffset, document::getLineEndOffset) ?: continue
                if (!GoDecorationAnchor.matches(document.charsSequence, offset, symbol.name)) continue
                val highlighter = editor.markupModel.addRangeHighlighter(offset, offset + symbol.name.length,
                    HighlighterLayer.ADDITIONAL_SYNTAX, null as TextAttributes?, HighlighterTargetArea.EXACT_RANGE)
                val title = when (symbol.mode) {
                    GoTestMode.TEST -> "Run ${symbol.name}"
                    GoTestMode.BENCHMARK -> "Run benchmark ${symbol.name}"
                    else -> "Run Go application"
                }
                val state = if (symbol.mode == GoTestMode.TEST)
                    project.getService(GoRunTestState::class.java).result(snapshot.target, snapshot.file, symbol.name, snapshot.fingerprint) else null
                val icon = when (state) {
                    GoRunTestResult.PASSED -> AllIcons.RunConfigurations.TestState.Green2
                    GoRunTestResult.FAILED -> AllIcons.RunConfigurations.TestState.Red2
                    else -> AllIcons.RunConfigurations.TestState.Run
                }
                fun currentTarget(): GoContextPackage? {
                    if (!active() || project.isDisposed || !highlighter.isValid ||
                        !snapshot.view.sameSource(GoCodeVision.capture(editor)) || !goSessionCurrent(project, snapshot.client) ||
                        FileDocumentManager.getInstance().getFile(editor.document) != snapshot.file) return null
                    return goContextTarget(project, snapshot.file, symbol.mode != null, requireSource = true)
                        ?.takeIf { it == snapshot.target }
                }
                fun action(label: String, icon: javax.swing.Icon, executor: () -> com.intellij.execution.Executor?) =
                    object : DumbAwareAction(label, null, icon) {
                    init { templatePresentation.setText(label, false) } // Go identifiers can contain literal underscores.
                    override fun getActionUpdateThread() = ActionUpdateThread.EDT
                    override fun update(e: AnActionEvent) { e.presentation.isEnabled = currentTarget() != null }
                    override fun actionPerformed(e: AnActionEvent) {
                        val target = currentTarget()
                        if (target == null) { goTargetsOutdated(project, editor); return }
                        goRunContextPackage(project, target, symbol.mode != null, symbol.mode ?: GoTestMode.TEST,
                            listOfNotNull(symbol.name.takeIf { symbol.mode != null }), reuse = true, executor = executor() ?: return)
                    }
                }
                // The native editor owns hit testing and the ActionPopupMenu. A null
                // click action plus a non-null group requests its left-click popup.
                highlighter.gutterIconRenderer = object : GutterIconRenderer(), DumbAware {
                    private val actions = DefaultActionGroup(
                        action(title, AllIcons.RunConfigurations.TestState.Run) {
                            com.intellij.execution.executors.DefaultRunExecutor.getRunExecutorInstance()
                        },
                        action(title.replaceFirst("Run", "Debug"), AllIcons.Actions.StartDebugger) {
                            com.intellij.execution.executors.DefaultDebugExecutor.getDebugExecutorInstance()
                        },
                        action("$title with Coverage", AllIcons.Toolwindows.ToolWindowCoverage, ::goCoverageExecutor)
                    )
                    override fun getIcon() = icon
                    override fun getTooltipText() = title
                    override fun getAlignment() = GutterIconRenderer.Alignment.CENTER
                    override fun isNavigateAction() = true
                    override fun getPopupMenuActions() = actions
                    override fun equals(other: Any?) = this === other
                    override fun hashCode() = System.identityHashCode(this)
                }
                runMarkers.add(highlighter)
            }
        }
        override fun dispose() {
            goCancelDeclaration(editor)
            goCancelPendingTarget(editor)
            closed = true; generation++; cache = emptyMap(); pending.clear(); clearDisplays()
            if (!editor.isDisposed) {
                editor.contentComponent.removeFocusListener(navigationFocus)
                editor.contentComponent.removeHierarchyListener(visibility)
                editor.scrollingModel.removeVisibleAreaListener(scroll)
                clearMarkers()
            }
            clearRunMarkers()
            editor.putUserData(stateKey, null)
        }
    }
}

@Service(Service.Level.APP)
class GoDecorationLifetime : Disposable {
    override fun dispose() = Unit
}
