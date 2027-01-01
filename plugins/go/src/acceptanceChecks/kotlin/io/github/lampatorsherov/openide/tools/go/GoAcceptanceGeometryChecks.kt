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
                val saveBox = JCheckBox("Reformat code").apply { preferredSize = Dimension(148, 48) }
                val renderer = JPanel(java.awt.BorderLayout()).apply {
                    add(JPanel(java.awt.BorderLayout()).apply { add(saveBox) }, java.awt.BorderLayout.WEST)
                }
                val saveCell = java.awt.Rectangle(395, 166, 1184, 108)
                for (inset in listOf(8, 16, 8)) {
                    renderer.border = BorderFactory.createEmptyBorder(10, inset, 50, 0)
                    val target = GoAcceptanceGeometry.checkboxPoint(renderer, saveCell)
                    check(java.awt.Rectangle(saveCell.x + inset, saveCell.y + 10, 148, 48).contains(target))
                    check(!saveBox.isSelected)
                }
                val files = JTree(arrayOf("message.go", "mode.go"))
                window.contentPane = files; window.validate()
                files.setSelectionRow(0)
                check(GoAcceptanceGeometry.soleSelectedRow(files, 0))
                check(!GoAcceptanceGeometry.soleSelectedRow(files, 1))
                files.addSelectionRow(1)
                check(!GoAcceptanceGeometry.soleSelectedRow(files, 1))
                files.clearSelection()
                check(!GoAcceptanceGeometry.soleSelectedRow(files, 0))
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
                checkTabOverflow(window)
            } finally { window.dispose() }
        }
        checkNestedRowReveal()
        checkVisualQuality()
        checkViewportWidthBinding()
        checkModalRecovery()
        checkDelayedOfferBoundary()
        check(GoAcceptanceModalGuard.matchesUndoPrompt("Undo", "<html>Undo last operation?</html>", null))
        check(GoAcceptanceModalGuard.matchesUndoPrompt("Undo", "Undo Move parameter right?", "Move parameter right"))
        check(!GoAcceptanceModalGuard.matchesUndoPrompt("Undo", "Undo Move parameter right?", null))
        check(!GoAcceptanceModalGuard.matchesUndoPrompt("Undo", "Undo another command?", "Move parameter right"))
        check(!GoAcceptanceModalGuard.matchesUndoPrompt("Redo", "Undo last operation?", null))
        GoAcceptanceButtonInputChecks.run()
        GoAcceptanceFocusRevealChecks.run()
        println("Go acceptance geometry self-check PASS")
    }

    private fun checkTabOverflow(window: JFrame) {
        val tabs = JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT)
        tabs.setUI(javax.swing.plaf.basic.BasicTabbedPaneUI())
        repeat(8) { tabs.addTab("Page $it", JPanel()) }
        window.contentPane = tabs
        window.validate()
        val arrow = tabs.components.filterIsInstance<AbstractButton>().first { it.isShowing && it.isEnabled }
        arrow.setBounds(0, 0, 0, 0)
        fun missing() = GoAcceptanceGeometry.inspect(tabs).violations.any {
            "ScrollableTabButton" in it && "no usable area" in it
        }
        check(missing())
        class ShowHiddenTabsButton : JButton(), javax.swing.plaf.UIResource
        val menu = ShowHiddenTabsButton()
        tabs.add(menu)
        menu.setBounds(tabs.width - 36, 0, 32, 24)
        tabs.setComponentZOrder(menu, 0)
        check(!missing())
        menu.isEnabled = false
        check(missing())
    }

    /** An SDK row can be in its own viewport but hidden by the page viewport. */
    private fun checkNestedRowReveal() {
        SwingUtilities.invokeAndWait {
            val window = JFrame("Nested SDK row fixture")
            try {
                val list = JList(Array(12) { "SDK $it" }).apply { fixedCellHeight = 24 }
                val inner = JScrollPane(list).apply { setBounds(10, 40, 220, 100) }
                val body = JPanel(null).apply { preferredSize = Dimension(250, 650); add(inner) }
                val outer = JScrollPane(body)
                window.contentPane = outer; window.setSize(300, 240); window.isVisible = true; window.validate()
                for (row in listOf(0, 9)) {
                    outer.viewport.viewPosition = java.awt.Point(0, 350)
                    list.ensureIndexIsVisible(row)
                    val cell = requireNotNull(list.getCellBounds(row, row))
                    check(cell.intersection(list.visibleRect).isEmpty) { "Nested clipping fixture is not hidden" }
                    GoAcceptanceGeometry.reveal(list, cell)
                    val visible = cell.intersection(list.visibleRect)
                    check(!visible.isEmpty) { "Nested row remained hidden" }
                    val point = java.awt.Point(visible.x + visible.width / 2, visible.y + visible.height / 2)
                    check(list.locationToIndex(point) == row && GoAcceptanceGeometry.hitTarget(window, list, point)) {
                        "Revealed nested row is not a usable hit target"
                    }
                    check(list.isSelectionEmpty) { "Reveal must not select a row" }
                }
            } finally { window.dispose() }
        }
    }

    /** Positive and independent negative controls for contrast, alignment and row density. */
    private fun checkVisualQuality() {
        SwingUtilities.invokeAndWait {
            val window = JFrame("Visual quality assertion fixture")
            class GoForm : JPanel(null)
            try {
                val form = GoForm().apply { background = java.awt.Color.WHITE; isOpaque = true }
                val labels = listOf("First", "Second").map { title -> JLabel(title).apply {
                    foreground = java.awt.Color.BLACK; setBounds(5, 5, 75, 24)
                } }
                for ((i, label) in labels.withIndex()) {
                    val field = JTextField().apply { setBounds(90, 5, 100, 24) }
                    label.labelFor = field
                    form.add(JPanel(null).apply { isOpaque = false; setBounds(0, i * 36, 220, 30); add(label); add(field) })
                }
                window.contentPane = form; window.setSize(300, 240); window.isVisible = true; window.validate()
                val initial = GoAcceptanceVisualQuality.inspect(window, 1.0)
                check(initial.violations.isEmpty() && initial.contrast.size == 2 && initial.alignment.size == 1 && initial.density.size == 1)
                labels[1].foreground = java.awt.Color(240, 240, 240)
                labels[1].setLocation(10, 5) // still side-by-side, not stacked
                form.components[1].setLocation(0, 58)
                val failed = GoAcceptanceVisualQuality.inspect(window, 1.0).violations
                check(failed.any { "contrast" in it } && failed.any { "misalignment" in it } && failed.any { "spacing" in it }) { failed.toString() }
            } finally { window.dispose() }
        }
    }

    /** A caption alone, a stale receipt and a still-visible offer must all fail. */
    private fun checkDelayedOfferBoundary() {
        SwingUtilities.invokeAndWait {
            val owner = JFrame("Boundary fixture")
            val dialog = JDialog(owner, "Offer", true)
            val later = JButton("Не сейчас")
            val other = JDialog(owner, "Unrelated", false)
            val key = "go.acceptance.upgrade.declined"
            try {
                dialog.contentPane.add(later)
                dialog.pack()
                val baseline = GoAcceptanceModalGuard.visibleWindows()
                val inspect = java.util.concurrent.FutureTask(java.util.concurrent.Callable {
                    try {
                        val dialogs = GoAcceptanceModalGuard.newDialogs(baseline)
                        val offer = checkNotNull(GoAcceptanceModalGuard.pendingOffer(dialogs))
                        check(offer.first === dialog && offer.second === later)
                        check(GoAcceptanceModalGuard.pendingOffer(dialogs + other) == null)
                        later.putClientProperty(key, dialog)
                        check(!GoAcceptanceModalGuard.declineComplete(offer))
                        offer
                    } finally {
                        dialog.dispose()
                    }
                })
                SwingUtilities.invokeLater(inspect)
                dialog.isVisible = true
                check(inspect.isDone)
                val offer = inspect.get()
                later.putClientProperty(key, null)
                check(!GoAcceptanceModalGuard.declineComplete(offer))
                later.putClientProperty(key, other)
                check(!GoAcceptanceModalGuard.declineComplete(offer))
                later.putClientProperty(key, dialog)
                check(GoAcceptanceModalGuard.declineComplete(offer))
                check(GoAcceptanceModalGuard.newDialogs(baseline).isEmpty())
            } finally { dialog.dispose(); other.dispose(); owner.dispose() }
        }
    }

    /** Reproduce the actual U06 stack: a stuck armed press fires on focus loss.
     * Recovery must neither invoke the action nor dispose a pre-existing window. */
    private fun checkModalRecovery() {
        SwingUtilities.invokeAndWait {
            val window = JFrame("Modal recovery fixture")
            val owner = JDialog(window, "Existing owner", false)
            val nested = JDialog(owner, "Late child", false)
            val hidden = JDialog(owner, "Reused hidden window", false)
            try {
                window.setSize(300, 240); window.isVisible = true
                owner.setSize(200, 150); owner.isVisible = true
                val baseline = GoAcceptanceModalGuard.visibleWindows()
                val button = JButton("Edit").apply { setUI(javax.swing.plaf.basic.BasicButtonUI()) }
                var actions = 0
                button.addActionListener { actions++ }
                fun press() { button.model.isArmed = true; button.model.isPressed = true }
                fun loseFocus() {
                    val event = java.awt.event.FocusEvent(button, java.awt.event.FocusEvent.FOCUS_LOST)
                    button.focusListeners.forEach { it.focusLost(event) }
                }
                press(); loseFocus()
                check(actions == 1) { "Negative control did not reproduce action on focus loss" }
                press(); GoAcceptanceModalGuard.disarm(button); loseFocus()
                check(actions == 1 && !button.model.isArmed && !button.model.isPressed) { "Recovery fired the abandoned Edit" }
                nested.contentPane.add(button)
                nested.setSize(140, 100); nested.isVisible = true
                hidden.setSize(140, 100); hidden.isVisible = true
                check(GoAcceptanceModalGuard.newDialogs(baseline).toSet() == setOf(nested, hidden)) { "Hidden/reopened dialog was not discovered" }
                press()
                GoAcceptanceModalGuard.closeNewDialogs(baseline)
                loseFocus()
                check(actions == 1 && owner.isShowing && GoAcceptanceModalGuard.newDialogs(baseline).isEmpty()) { "Recovery leaked a child, fired an action or closed its owner" }
                val pending = GoAcceptanceModalLaunch { actions++ }
                pending.cancelUnstarted()
                pending.run() // The platform may deliver the already canceled invocation later.
                check(pending.task.isCancelled && actions == 1) { "Canceled modal opener ran after recovery" }
                val running = GoAcceptanceModalLaunch { actions++ }
                running.run(); running.cancelUnstarted()
                check(running.task.isDone && !running.task.isCancelled && actions == 2) { "Completed modal invocation was canceled" }
            } finally { hidden.dispose(); nested.dispose(); owner.dispose(); window.dispose() }
        }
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
