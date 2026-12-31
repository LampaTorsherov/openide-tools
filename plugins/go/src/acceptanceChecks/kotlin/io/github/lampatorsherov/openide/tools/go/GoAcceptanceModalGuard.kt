package io.github.lampatorsherov.openide.tools.go

import java.awt.Component
import java.awt.Dialog
import java.awt.Window
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import javax.swing.AbstractButton
import javax.swing.JButton
import javax.swing.SwingUtilities

/** Test-only failure recovery. Confined to EDT; never used by product UI. */
internal object GoAcceptanceModalGuard {
    fun visibleWindows(): Set<Window> {
        check(SwingUtilities.isEventDispatchThread())
        return Window.getWindows().filter { it.isShowing }.toSet()
    }

    fun newDialogs(existing: Set<Window>): List<Dialog> = visibleWindows().filterIsInstance<Dialog>().filter { it !in existing }

    // Only the bootstrap can authorize a decline. A matching caption merely
    // identifies a candidate for synchronization, never permission to click.
    fun pendingOffer(dialogs: List<Dialog>): Pair<Dialog, JButton>? {
        check(SwingUtilities.isEventDispatchThread())
        val dialog = dialogs.singleOrNull()?.takeIf { it.isShowing && it.isModal } ?: return null
        val later = GoAcceptanceGeometry.descendants(dialog).filterIsInstance<JButton>()
            .singleOrNull { it.isShowing && it.text?.trim() == "Не сейчас" } ?: return null
        return dialog to later
    }

    fun declineComplete(offer: Pair<Dialog, JButton>): Boolean {
        check(SwingUtilities.isEventDispatchThread())
        val (dialog, button) = offer
        return !dialog.isShowing && button.getClientProperty("go.acceptance.upgrade.declined") === dialog
    }

    // Only for the new, owned modal from one fixture Undo shortcut.
    fun matchesUndoPrompt(title: String?, messages: String, command: String?): Boolean {
        if (title != "Undo") return false
        val prompts = messages.split(" | ").map {
            it.replace(Regex("<[^>]+>"), " ").replace(Regex("""\s+"""), " ").trim()
        }
        return prompts.any { it == "Undo last operation?" || (command != null && it == "Undo $command?") }
    }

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
