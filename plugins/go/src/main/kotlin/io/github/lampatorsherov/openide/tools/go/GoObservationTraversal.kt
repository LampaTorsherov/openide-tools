package io.github.lampatorsherov.openide.tools.go

import java.awt.KeyboardFocusManager
import javax.swing.JComponent

/** Read-only observation controls are part of the surrounding form traversal.
 * Do not change editable JTable/JTextArea behavior elsewhere in the IDE. */
internal fun goObservationTraversalKeys(component: JComponent) {
    val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    for (direction in listOf(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS)) {
        component.setFocusTraversalKeys(direction, manager.getDefaultFocusTraversalKeys(direction))
    }
}
