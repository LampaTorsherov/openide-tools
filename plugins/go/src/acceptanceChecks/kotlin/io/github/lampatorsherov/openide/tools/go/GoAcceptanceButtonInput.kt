package io.github.lampatorsherov.openide.tools.go

import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.ActionListener
import java.awt.event.MouseEvent
import javax.swing.AbstractButton
import javax.swing.SwingUtilities

/** EDT-confined, scoped observation of real input before Swing delegates it.
 * BasicButtonListener can fire an action from mouseReleased which enters a
 * nested modal event loop before subsequently installed MouseListeners run.
 * Observe the dispatched event, not completion of those listeners. */
internal class GoAcceptanceButtonInput(private val button: AbstractButton) : AutoCloseable {
    private val observed = mutableListOf<String>()
    val events: List<String> get() = observed.toList()
    val pressed: Int get() = observed.count { it == "press" }
    val released: Int get() = observed.count { it == "release" }
    val actions: Int get() = observed.count { it == "action" }
    val complete: Boolean get() = observed == listOf("press", "release", "action")
    private val mouse = AWTEventListener { event ->
        if (event is MouseEvent && event.source === button && event.button == MouseEvent.BUTTON1 && button.contains(event.point)) {
            when (event.id) {
                MouseEvent.MOUSE_PRESSED -> observed.add("press")
                MouseEvent.MOUSE_RELEASED -> observed.add("release")
            }
        }
    }
    private val action = ActionListener { observed.add("action") }

    init {
        check(SwingUtilities.isEventDispatchThread())
        Toolkit.getDefaultToolkit().addAWTEventListener(mouse, AWTEvent.MOUSE_EVENT_MASK)
        button.addActionListener(action)
    }

    override fun close() {
        check(SwingUtilities.isEventDispatchThread())
        Toolkit.getDefaultToolkit().removeAWTEventListener(mouse)
        button.removeActionListener(action)
    }
}
