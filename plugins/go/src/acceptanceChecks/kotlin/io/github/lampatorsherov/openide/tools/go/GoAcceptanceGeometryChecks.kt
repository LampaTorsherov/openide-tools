package io.github.lampatorsherov.openide.tools.go

import java.awt.Dimension
import javax.swing.*

/** Tests the assertion engine itself on real Swing windows (not a mock IDE). */
object GoAcceptanceGeometryChecks {
    @JvmStatic fun main(args: Array<String>) {
        SwingUtilities.invokeAndWait {
            val window = JFrame("Geometry assertion self-test")
            try {
                val clipped = JPanel(null).apply { add(JButton("Clipped").apply { setBounds(250, 20, 120, 32) }) }
                window.contentPane = clipped
                window.setSize(300, 240); window.isVisible = true; window.validate()
                check(GoAcceptanceGeometry.inspect(clipped).violations.any { "Clipped" in it }) { "Ordinary clipping was missed" }
                val content = JPanel(null).apply {
                    preferredSize = Dimension(600, 400)
                    add(JButton("Reachable").apply { setBounds(480, 300, 100, 32) })
                }
                val pane = JScrollPane(content)
                window.contentPane = pane; window.validate()
                check(GoAcceptanceGeometry.inspect(pane).violations.none { "Reachable" in it }) { "Scrollable control was reported as clipped" }
                pane.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
                window.validate()
                check(GoAcceptanceGeometry.inspect(pane).violations.any { "Reachable" in it && "horizontal" in it }) { "Disabled horizontal scrolling was missed" }
                val actions = JPanel(null).apply {
                    add(JButton("+").apply { setBounds(5, 5, 78, 30) })
                    add(JButton("Choose…").apply { setBounds(5, 45, 280, 30) })
                }
                window.contentPane = actions; window.validate()
                val quality = GoAcceptanceGeometry.inspect(actions).advisories
                check(quality.any { "action slots" in it } && quality.any { "stretched" in it })
                class GoForm : JPanel(null)
                val productForm = GoForm().apply { add(JButton("Edit…").apply { setBounds(5, 5, 260, 30) }) }
                window.contentPane = productForm; window.validate()
                check(GoAcceptanceGeometry.inspect(productForm).violations.any { "stretched" in it })
                val hitPanel = JPanel(null)
                val hidden = JButton("Occluded").apply { setBounds(10, 10, 100, 30) }
                val overlay = JPanel().apply { setBounds(10, 10, 100, 30) }
                hitPanel.add(overlay); hitPanel.add(hidden)
                window.contentPane = hitPanel; window.validate()
                check(!GoAcceptanceGeometry.hitTarget(hitPanel, hidden)) { "Covered button was accepted" }
                overlay.isVisible = false
                check(GoAcceptanceGeometry.hitTarget(hitPanel, hidden)) { "Normal button was rejected" }
                check(GoAcceptanceGeometry.hitTarget(window, hidden)) { "Normal window hit was rejected" }
                val glass = JPanel().apply { isOpaque = false }
                window.glassPane = glass; glass.isVisible = true
                // setGlassPane invalidates the root layout; visibility alone does not give it bounds.
                window.validate()
                val coveredPoint = SwingUtilities.convertPoint(hidden, hidden.width / 2, hidden.height / 2, glass)
                check(glass.isShowing && glass.contains(coveredPoint)) { "Foreign glass pane fixture does not cover the target" }
                check(!GoAcceptanceGeometry.hitTarget(window, hidden)) { "Visible foreign glass pane was ignored" }
                glass.isVisible = false
                window.validate()
                check(GoAcceptanceGeometry.hitTarget(window, hidden)) { "Hidden glass pane blocked hit" }
                val form = GoForm().apply {
                    preferredSize = Dimension(600, 400); minimumSize = Dimension(100, 100)
                    add(JButton("+-wide").apply { text = "+"; setBounds(10, 10, 100, 30) })
                }
                val formPane = JScrollPane(form)
                window.contentPane = formPane; window.validate()
                val formProblems = GoAcceptanceGeometry.inspect(formPane).violations
                check(formProblems.any { "form width" in it } && formProblems.any { "action slots" in it })
                window.contentPane = pane; pane.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED; window.validate()
                val reachable = content.components.filterIsInstance<JButton>().single()
                GoAcceptanceGeometry.reveal(reachable)
                check(GoAcceptanceGeometry.hitTarget(pane, reachable)) { "Actual scroll reachability was not demonstrated" }
                val empty = JPanel(null).apply { add(JButton("Empty").apply { setBounds(0, 0, 0, 20) }) }
                window.contentPane = empty; window.validate()
                check(GoAcceptanceGeometry.inspect(empty).violations.any { "Empty" in it && "no usable area" in it })
            } finally { window.dispose() }
        }
        checkViewportWidthBinding()
        println("Go acceptance geometry self-check PASS")
    }

    /** The native fragment host is not Scrollable and caches child sizes.
     * Exercise the same width/height dependency through a standard Swing
     * cached layout, with no product or IDE startup needed. */
    private fun checkViewportWidthBinding() {
        lateinit var viewport: JViewport
        lateinit var wrapper: JPanel
        lateinit var form: JPanel
        lateinit var binding: GoViewportWidthBinding
        var originalListeners = 0
        SwingUtilities.invokeAndWait {
            viewport = JViewport().apply { setSize(686, 393) }
            form = object : JPanel() {
                override fun getPreferredSize(): Dimension {
                    val available = viewport.extentSize.width - 19
                    return Dimension(available, if (available < 600) 800 else 715)
                }
                override fun getMinimumSize() = Dimension(156, 100)
            }
            wrapper = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                border = BorderFactory.createEmptyBorder(0, 5, 0, 14)
                add(form)
            }
            viewport.view = wrapper
            originalListeners = viewport.changeListeners.size
            binding = GoViewportWidthBinding(form).also { it.attach() }
        }
        try {
            for (width in listOf(686, 536, 898)) {
                SwingUtilities.invokeAndWait {
                    viewport.setSize(width, 393)
                    check(form.preferredSize.width == width - 19)
                }
                // The binding schedules invalidation after the resize/layout event.
                SwingUtilities.invokeAndWait {
                    val expectedHeight = if (width - 19 < 600) 800 else 715
                    check(wrapper.preferredSize == Dimension(width, expectedHeight)) {
                        "Cached fragment host did not remeasure at $width: ${wrapper.preferredSize}"
                    }
                    viewport.doLayout(); wrapper.doLayout()
                    check(wrapper.width == width && form.width == width - 19) {
                        "Fragment width did not follow viewport: ${form.width} / $width"
                    }
                    check(form.height == expectedHeight) { "Wrapped fragment height was stale: ${form.height}" }
                }
            }
        } finally {
            SwingUtilities.invokeAndWait {
                binding.detach()
                check(viewport.changeListeners.size == originalListeners) { "Viewport listener leaked" }
            }
        }
    }
}
