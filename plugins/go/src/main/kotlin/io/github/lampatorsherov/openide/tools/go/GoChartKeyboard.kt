package io.github.lampatorsherov.openide.tools.go

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.Graphics
import java.awt.event.ActionEvent
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import javax.swing.AbstractAction
import javax.swing.JComponent
import javax.swing.KeyStroke

/** Keep bindings local to the focused chart. In particular, leave Tab to Swing. */
internal fun JComponent.goChartKey(key: String, action: () -> Unit) {
    getInputMap(JComponent.WHEN_FOCUSED).put(requireNotNull(KeyStroke.getKeyStroke(key)), key)
    actionMap.put(key, object : AbstractAction() {
        override fun actionPerformed(event: ActionEvent) = action()
    })
}

internal fun JComponent.goChartControls(zoomIn: () -> Unit, zoomOut: () -> Unit, reset: () -> Unit) {
    for (key in listOf("PLUS", "shift EQUALS", "EQUALS", "ADD")) goChartKey(key, zoomIn)
    for (key in listOf("MINUS", "SUBTRACT")) goChartKey(key, zoomOut)
    for (key in listOf("0", "NUMPAD0")) goChartKey(key, reset)
    addFocusListener(object : FocusAdapter() {
        override fun focusGained(e: FocusEvent) = repaint()
        override fun focusLost(e: FocusEvent) = repaint()
    })
}

internal fun JComponent.goChartFocus(g: Graphics) {
    if (!isFocusOwner) return
    val box = visibleRect
    g.color = JBColor(0x004BA4, 0x9FD5FF)
    repeat(JBUI.scale(2)) {
        g.drawRect(box.x, box.y, box.width - 1, box.height - 1)
        box.grow(-1, -1)
    }
}
