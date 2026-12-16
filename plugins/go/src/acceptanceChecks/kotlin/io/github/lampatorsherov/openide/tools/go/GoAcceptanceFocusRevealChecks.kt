package io.github.lampatorsherov.openide.tools.go

import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.FocusTraversalPolicy
import java.awt.Point
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

/** Real focus events and pointer input against the production reveal helper,
 * without the IDE. H17: an already reachable row must not move on press;
 * keyboard traversal must still reveal a row or button in nested viewports. */
internal object GoAcceptanceFocusRevealChecks {
    @JvmStatic fun main(args: Array<String>) = run()

    fun run() {
        lateinit var frame: JFrame
        lateinit var form: JPanel
        lateinit var outer: JScrollPane
        lateinit var inner: JScrollPane
        lateinit var list: JList<String>
        lateinit var header: JToggleButton
        lateinit var bottom: JButton
        lateinit var reveal: GoFormFocusReveal
        val rows = mutableListOf<Int>()
        var actions = 0
        SwingUtilities.invokeAndWait {
            frame = JFrame("Nested form focus fixture")
            header = JToggleButton("Details").apply {
                setBounds(10, 10, 110, 30)
                addActionListener { actions++ }
            }
            list = JList(Array(12) { "SDK $it" }).apply {
                fixedCellHeight = 24
                addMouseListener(object : MouseAdapter() {
                    override fun mousePressed(e: MouseEvent) { rows.add(locationToIndex(e.point)) }
                    override fun mouseReleased(e: MouseEvent) { rows.add(locationToIndex(e.point)) }
                })
            }
            inner = JScrollPane(list).apply { setBounds(10, 100, 220, 120) }
            bottom = JButton("Bottom").apply { setBounds(10, 600, 110, 30) }
            form = JPanel(null).apply {
                preferredSize = Dimension(250, 660)
                add(header); add(inner); add(bottom)
            }
            outer = JScrollPane(form)
            frame.contentPane = outer
            val order = listOf<Component>(header, list, bottom)
            frame.focusTraversalPolicy = object : FocusTraversalPolicy() {
                override fun getComponentAfter(a: Container, c: Component) = order[(order.indexOf(c) + 1) % order.size]
                override fun getComponentBefore(a: Container, c: Component) = order[(order.indexOf(c) + order.size - 1) % order.size]
                override fun getFirstComponent(a: Container) = order.first()
                override fun getLastComponent(a: Container) = order.last()
                override fun getDefaultComponent(a: Container) = order.first()
            }
            reveal = GoFormFocusReveal(form) { true }
            reveal.attach()
            frame.setSize(300, 240); frame.setLocation(100, 100); frame.isVisible = true; frame.validate()
            header.requestFocusInWindow()
        }
        val robot = Robot().apply { autoDelay = 50 }
        fun awaitFocus(target: JComponent) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (true) {
                robot.waitForIdle()
                var focused = false
                SwingUtilities.invokeAndWait { focused = target.isFocusOwner }
                if (focused) return
                check(System.nanoTime() < deadline) { "Focus did not reach ${target.javaClass.simpleName}" }
                Thread.sleep(25)
            }
        }
        fun tab(backward: Boolean = false) {
            if (backward) robot.keyPress(KeyEvent.VK_SHIFT)
            try { robot.keyPress(KeyEvent.VK_TAB); robot.keyRelease(KeyEvent.VK_TAB) }
            finally { if (backward) robot.keyRelease(KeyEvent.VK_SHIFT) }
        }
        fun click(point: Point) {
            robot.mouseMove(point.x, point.y)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            // Deliberately drain focus/layout before release, reproducing the H17 race.
            robot.waitForIdle()
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            robot.waitForIdle()
        }
        try {
            awaitFocus(header)
            robot.waitForIdle()
            var rowPoint = Point()
            var before = Point()
            SwingUtilities.invokeAndWait {
                outer.viewport.viewPosition = Point(0, 150)
                inner.viewport.viewPosition = Point(0, 0)
            }
            robot.waitForIdle()
            SwingUtilities.invokeAndWait {
                before = outer.viewport.viewPosition
                check(before.y == 150) { "Fixture page position changed before click: $before" }
                val cell = list.getCellBounds(3, 3).intersection(list.visibleRect)
                check(!cell.isEmpty && !list.visibleRect.contains(list.getCellBounds(0, 0)))
                rowPoint = list.locationOnScreen.let { Point(it.x + cell.x + cell.width / 2, it.y + cell.y + cell.height / 2) }
            }
            click(rowPoint); awaitFocus(list)
            var headerPoint = Point()
            SwingUtilities.invokeAndWait {
                check(rows == listOf(3, 3) && list.selectedIndex == 3) { "Row moved during click: $rows" }
                check(outer.viewport.viewPosition == before) { "Mouse focus moved outer viewport" }
                outer.viewport.viewPosition = Point(0, 25)
            }
            robot.waitForIdle()
            SwingUtilities.invokeAndWait {
                val visible = header.visibleRect
                check(visible.height in 1 until header.height) { "Details fixture must be partially clipped: $visible" }
                headerPoint = header.locationOnScreen.let { Point(it.x + visible.x + visible.width / 2, it.y + visible.y + visible.height / 2) }
            }
            click(headerPoint); awaitFocus(header)
            SwingUtilities.invokeAndWait {
                check(actions == 1 && header.isSelected && outer.viewport.viewPosition.y == 25) { "Mouse focus moved the partially visible Details button or lost its action" }
                list.selectedIndex = 10
                inner.viewport.viewPosition = Point(0, 0)
                check(list.getCellBounds(10, 10).intersection(list.visibleRect).isEmpty)
            }
            tab(); awaitFocus(list)
            SwingUtilities.invokeAndWait {
                check(list.selectedIndex == 10 && list.visibleRect.contains(list.getCellBounds(10, 10))) { "Keyboard focus did not reveal selected row" }
            }
            tab(); awaitFocus(bottom)
            SwingUtilities.invokeAndWait {
                check(bottom.visibleRect.contains(java.awt.Rectangle(0, 0, bottom.width, bottom.height))) { "Keyboard focus did not reveal bottom button" }
            }
            tab(backward = true); awaitFocus(list)
            SwingUtilities.invokeAndWait {
                check(list.selectedIndex == 10 && list.visibleRect.contains(list.getCellBounds(10, 10))) { "Reverse traversal lost selected row" }
            }
            println("Go form focus reveal self-check PASS")
        } finally {
            SwingUtilities.invokeAndWait { reveal.detach(); frame.dispose() }
        }
    }
}
