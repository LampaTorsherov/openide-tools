package io.github.lampatorsherov.openide.tools.go

import java.awt.Component
import java.awt.Dialog
import java.awt.Window
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import javax.swing.AbstractButton
import javax.swing.SwingUtilities

/** Test-only failure recovery. Confined to EDT; never used by product UI. */
internal object GoAcceptanceModalGuard {
    fun visibleWindows(): Set<Window> {
        check(SwingUtilities.isEventDispatchThread())
        return Window.getWindows().filter { it.isShowing }.toSet()
    }

    fun newDialogs(existing: Set<Window>): List<Dialog> = visibleWindows().filterIsInstance<Dialog>().filter { it !in existing }

    fun disarm(button: AbstractButton) {
        check(SwingUtilities.isEventDispatchThread())
        // DefaultButtonModel fires an action when an armed press is released.
        // Unarm first: BasicButtonListener.focusLost releases the press too.
        button.model.isArmed = false
        button.model.isPressed = false
    }

    fun disarmButtons(root: Component) {
        GoAcceptanceGeometry.descendants(root).filterIsInstance<AbstractButton>().forEach(::disarm)
    }

    fun closeNewDialogs(existing: Set<Window>) {
        val dialogs = newDialogs(existing).sortedByDescending { generateSequence(it.owner) { owner -> owner.owner }.count() }
        // Disarm every closing window before any child or parent loses focus.
        dialogs.forEach(::disarmButtons)
        dialogs.forEach { it.dispose() }
    }
}

/** A queued invocation may be canceled, but a running modal invocation must
 * unwind normally. Both transitions are serialized on the UI event queue. */
internal class GoAcceptanceModalLaunch<T>(action: () -> T) : Runnable {
    val task = FutureTask(Callable(action))
    private var started = false

    override fun run() {
        check(SwingUtilities.isEventDispatchThread())
        started = true
        task.run()
    }

    fun cancelUnstarted() {
        check(SwingUtilities.isEventDispatchThread())
        if (!started) task.cancel(false)
    }
}
