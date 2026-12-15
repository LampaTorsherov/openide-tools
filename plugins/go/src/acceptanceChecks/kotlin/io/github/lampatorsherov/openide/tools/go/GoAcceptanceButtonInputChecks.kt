package io.github.lampatorsherov.openide.tools.go

import java.awt.FlowLayout
import java.awt.Point
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.*
import javax.swing.plaf.basic.BasicButtonUI

/** Real Robot regression: the old component listener has not received release
 * while a synchronous button handler is inside its modal event loop. */
internal object GoAcceptanceButtonInputChecks {
    @JvmStatic fun main(args: Array<String>) = run()

    fun run() {
        lateinit var frame: JFrame
        lateinit var modal: JDialog
        lateinit var button: JButton
        lateinit var other: JButton
        lateinit var input: GoAcceptanceButtonInput
        var lateRelease = 0
        var point = Point()
        var wrongPoint = Point()
        val opened = CountDownLatch(1)
        val actionFinished = CountDownLatch(1)
        SwingUtilities.invokeAndWait {
            frame = JFrame("Physical modal button fixture")
            button = JButton("Open modal").apply { setUI(BasicButtonUI()) }
            other = JButton("Other")
            frame.contentPane = JPanel(FlowLayout()).apply { add(button); add(other) }
            modal = JDialog(frame, "Nested modal", true).apply {
                setSize(220, 100)
                addWindowListener(object : WindowAdapter() {
                    override fun windowOpened(e: WindowEvent) { opened.countDown() }
                })
            }
            button.addActionListener {
                modal.setLocationRelativeTo(frame)
                modal.isVisible = true
                actionFinished.countDown()
            }
            button.addMouseListener(object : MouseAdapter() {
                override fun mouseReleased(e: MouseEvent) { lateRelease++ }
            })
            frame.setSize(360, 140); frame.setLocation(100, 100); frame.isVisible = true
            input = GoAcceptanceButtonInput(button)
            point = button.locationOnScreen.let { Point(it.x + button.width / 2, it.y + button.height / 2) }
            wrongPoint = other.locationOnScreen.let { Point(it.x + other.width / 2, it.y + other.height / 2) }
        }
        val robot = Robot().apply { autoDelay = 50 }
        fun click(at: Point) {
            robot.mouseMove(at.x, at.y)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            robot.waitForIdle()
        }
        try {
            robot.waitForIdle()
            click(wrongPoint)
            SwingUtilities.invokeAndWait { check(input.events.isEmpty() && !input.complete) }
            click(point)
            check(opened.await(5, TimeUnit.SECONDS)) { "Physical action did not open its modal" }
            SwingUtilities.invokeAndWait {
                check(modal.isShowing && actionFinished.count == 1L)
                check(lateRelease == 0) { "Old listener race was not reproduced: $lateRelease" }
                check(input.complete) { "Pre-dispatch events: ${input.events}" }
                check(input.pressed == 1 && input.released == 1 && input.actions == 1)
                input.close()
                modal.dispose()
            }
            check(actionFinished.await(5, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait {
                check(lateRelease == 1) { "Old release listener did not resume after modal close" }
                check(input.complete)
            }
            println("Go acceptance modal button pre-dispatch self-check PASS")
        } finally {
            SwingUtilities.invokeAndWait { input.close(); modal.dispose(); frame.dispose() }
        }
    }
}
