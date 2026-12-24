package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.event.HierarchyEvent
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicLong
import javax.swing.*

private class TraceFrames(span: GoTraceSpan?) : AbstractListModel<Int>(), ComboBoxModel<Int> {
    private val transition = span?.event?.transitionStack.orEmpty()
    private val stack = span?.distinctEventStack.orEmpty()
    private var selected = if (size > 0) 0 else -1
    override fun getSize() = transition.size + stack.size
    override fun getElementAt(index: Int) = index
    override fun getSelectedItem() = selected.takeIf { it >= 0 }
    override fun setSelectedItem(item: Any?) {
        selected = item as? Int ?: -1
        fireContentsChanged(this, -1, -1)
    }
    fun frame(index: Int = selected) = transition.getOrNull(index) ?: stack.getOrNull(index - transition.size)
    fun text(index: Int): String {
        val frame = frame(index) ?: return "No stack"
        val source = frame.file.substringAfterLast('/').substringAfterLast('\\')
        val prefix = if (transition.isEmpty() || stack.isEmpty()) "" else if (index < transition.size) "Target · " else "Event · "
        return prefix + traceText(frame.function) + "  ·  " + traceText(source) + ":" + frame.line
    }
}

internal class GoTraceBrowser(
    private val project: Project, private val title: String, private val trace: GoTrace, summary: JComponent, save: JButton
) : JPanel(BorderLayout()), Disposable {
    private val app = ApplicationManager.getApplication()
    private val version = AtomicLong()
    private var navigation = 0L
    @Volatile private var closed = false
    private var model: GoTraceTimeline? = null
    private var chart: GoTraceChart? = null
    private var dirty = true
    private val layout = CardLayout()
    private val cards = JPanel(layout)
    private val timeline = JPanel(BorderLayout())
    private val view = JComboBox(arrayOf("Timeline", "Summary"))
    private val state = JComboBox(arrayOf("All states", "Running", "Runnable", "Waiting", "Syscall", "Idle", "GC", "STW", "Task", "Region"))
    private val id = JBTextField(5)
    private val details = JBLabel()
    private val frames = JComboBox(TraceFrames(null))
    private val open = JButton("Go to Source")
    private val zoomIn = JButton("+")
    private val zoomOut = JButton("−")
    private val fit = JButton("Fit")
    private var description = ""

    init {
        border = JBUI.Borders.empty(2, 4)
        view.name = "Go trace views"
        id.name = "Go trace goroutine"
        id.emptyText.text = "All"
        id.toolTipText = "Enter a goroutine ID and press Enter. Clear the field for all goroutines."
        state.name = "Go trace state"
        frames.name = "Go trace stack"
        details.name = "Go trace details"
        details.putClientProperty("html.disable", true)
        zoomIn.toolTipText = "Zoom in or zoom to the selected time range"
        zoomOut.toolTipText = "Zoom out"
        fit.toolTipText = "Fit the entire recording"
        for (c in listOf(view, id, state, frames)) c.accessibleContext.accessibleName = c.name
        frames.prototypeDisplayValue = -1
        frames.renderer = object : DefaultListCellRenderer() {
            init { putClientProperty("html.disable", true) }
            override fun getListCellRendererComponent(list: JList<*>, value: Any?, index: Int, selected: Boolean, focus: Boolean): Component {
                val text = if (value == -1) "Frame 0000000000" else (frames.model as TraceFrames).text(value as? Int ?: -1)
                return super.getListCellRendererComponent(list, text, index, selected, focus)
            }
        }
        frames.addActionListener {
            navigation++
            updateFrame()
            details.text = description
        }
        open.addActionListener {
            val frame = (frames.model as TraceFrames).frame() ?: return@addActionListener
            val generation = version.get()
            val request = ++navigation
            navigateGoProfileSource(project, GoProfileSite(frame.file, frame.line), model?.recordedMillis ?: 0L,
                details, { current(generation) }, { navigation == request && isShowing })
        }
        val controls = JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(3), 0)).apply {
            add(JBLabel("G").apply { labelFor = id })
            add(id)
            add(state)
            add(zoomOut)
            add(zoomIn)
            add(fit)
        }
        add(JPanel(BorderLayout(JBUI.scale(3), 0)).apply {
            add(view, BorderLayout.WEST)
            add(controls, BorderLayout.CENTER)
            add(JPanel(BorderLayout(JBUI.scale(3), 0)).apply {
                add(profileSelector(), BorderLayout.CENTER)
                add(save, BorderLayout.EAST)
            }, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        val footer = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            add(details, BorderLayout.CENTER)
            add(JPanel(BorderLayout(JBUI.scale(3), 0)).apply {
                add(frames, BorderLayout.CENTER)
                add(open, BorderLayout.EAST)
            }, BorderLayout.EAST)
        }
        cards.add(timeline, "Timeline")
        cards.add(summary, "Summary")
        add(cards, BorderLayout.CENTER)
        add(footer, BorderLayout.SOUTH)
        view.addActionListener {
            val active = view.selectedIndex == 0
            controls.isVisible = active
            footer.isVisible = active
            layout.show(cards, view.selectedItem.toString())
        }
        zoomIn.addActionListener { chart?.zoom(2.0) }
        zoomOut.addActionListener { chart?.zoom(0.5) }
        fit.addActionListener { chart?.zoom(0.0) }
        id.addActionListener { request() }
        state.addActionListener { request() }
        timeline.addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (!timeline.isShowing) version.incrementAndGet()
                else if (dirty) request()
            }
        }
        select(null, null)
    }

    private fun profileSelector() = JComboBox(arrayOf<Any>("Profile…", *GoTraceProfile.entries.toTypedArray())).apply {
        name = "Go trace profiles"
        accessibleContext.accessibleName = name
        toolTipText = "Open a profile of the entire trace. The selected range only measures time."
        prototypeDisplayValue = "Profile…"
        addActionListener {
            val kind = selectedItem as? GoTraceProfile ?: return@addActionListener
            selectedIndex = 0
            isEnabled = false
            derive(kind, this)
        }
    }

    private fun derive(kind: GoTraceProfile, selector: JComboBox<*>) {
        val label = "$kind · ${trace.id.toString().take(8)} · $title"
        object : GoRecordingTask(project, "Profile Entire Go Trace · $kind", { !closed }) {
            private var result: GoPprof? = null
            private var saved = false

            override fun collect(check: () -> Unit) {
                val sdk = traceSdk(project, check) ?: throw GoTraceFailure(GoTraceProblem.SDK)
                val data = trace.profile(kind, sdk, Path.of(requireNotNull(project.basePath)), check)
                check()
                saved = rememberGoProfile(project, label, data, check)
                result = data
            }

            override fun onSuccess() {
                if (active()) result?.let { showGoProfile(project, label, it, saved) }
            }

            override fun onThrowable(error: Throwable) {
                if (active()) Messages.showErrorDialog(project,
                    (error as? GoTraceFailure)?.problem?.message ?: "Cannot decode this profile. Check the Go SDK and profile limits.",
                    "Go Trace · $kind")
            }

            override fun onFinished() {
                super.onFinished()
                if (!closed) selector.isEnabled = true
            }
        }.queue()
    }

    override fun dispose() {
        closed = true
        version.incrementAndGet()
    }

    private fun current(generation: Long) = !closed && generation == version.get() && !project.isDisposed

    private fun select(label: String?, span: GoTraceSpan?) {
        navigation++
        val event = span?.event
        description = if (span == null || event == null) "Select a span or drag a time range" else {
            val duration = span.duration?.let { "$it ns" } ?: "Duration unknown"
            val actor = if (event.goroutine >= 0 && event.goroutine != span.goroutine) " · by G" + event.goroutine else ""
            val start = if (span.knownStart) "+" + span.start + " ns" else "Start unknown"
            "$label · " + traceText(span.title) + " · $duration · $start$actor"
        }
        details.text = description
        details.toolTipText = description + if (event == null) "" else " · " + traceText(event.details)
        frames.model = TraceFrames(span)
        frames.isEnabled = frames.itemCount > 0
        frames.isVisible = span != null
        open.isVisible = span != null
        updateFrame()
    }

    private fun updateFrame() {
        val frame = (frames.model as TraceFrames).frame()
        open.isEnabled = frame != null && frame.line > 0 && frame.file.endsWith(".go")
        frames.toolTipText = frame?.let { traceText(it.function) + " · " + traceText(it.file) + ":" + it.line }
    }

    private fun display(component: JComponent) {
        timeline.removeAll()
        timeline.add(component, BorderLayout.CENTER)
        timeline.revalidate()
        timeline.repaint()
    }

    private fun request() {
        val generation = version.incrementAndGet()
        dirty = true
        if (!timeline.isShowing || closed) return
        val raw = id.text.trim().removePrefix("G")
        val goroutine = raw.toLongOrNull()?.takeIf { it >= 0 }
        val kind = state.selectedItem.toString().takeIf { state.selectedIndex > 0 }
        chart = null
        select(null, null)
        if (raw.isNotEmpty() && goroutine == null) {
            display(JBLabel("Enter a nonnegative goroutine ID or clear the field.", SwingConstants.CENTER))
            return
        }
        display(JBLabel("Indexing trace…", SwingConstants.CENTER))
        val cached = model
        app.executeOnPooledThread {
            fun checkpoint() { if (!current(generation)) throw CancellationException() }
            try {
                val index = cached ?: GoTraceTimeline.build(trace.events, ::checkpoint)
                val filtered = index.filter(goroutine, kind, ::checkpoint)
                app.invokeLater {
                    if (current(generation) && TrustedProjects.isProjectTrusted(project)) {
                        model = index
                        dirty = false
                        if (filtered.isEmpty()) display(JBLabel("No intervals match these filters.", SwingConstants.CENTER))
                        else {
                            val next = GoTraceChart(index.length, filtered, ::select) { range ->
                                details.text = if (range == null) description else
                                    "Range  +" + range.first + " … +" + range.last + " ns  ·  " + (range.last - range.first) + " ns"
                                details.toolTipText = details.text
                            }
                            chart = next
                            display(next.pane)
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Superseded filter, hidden content or disposed tab.
            } catch (_: IllegalArgumentException) {
                app.invokeLater {
                    if (current(generation)) display(JBLabel("Unsupported event sequence. Summary and Save trace are available.", SwingConstants.CENTER))
                }
            }
        }
    }
}
