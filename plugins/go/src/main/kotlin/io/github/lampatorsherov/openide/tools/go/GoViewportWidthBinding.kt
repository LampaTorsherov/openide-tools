package io.github.lampatorsherov.openide.tools.go

import java.awt.Component
import javax.swing.JComponent
import javax.swing.JViewport
import javax.swing.SwingUtilities
import javax.swing.event.ChangeListener

/** Width-dependent children can change their preferred height/width without
 * changing their actual bounds. Invalidate the enclosing layout's cached
 * measurements on a real viewport-width change, even if the native panel
 * still assigns the previous width to the child. EDT only. */
internal class GoViewportWidthBinding(private val component: JComponent) {
    private var viewport: JViewport? = null
    private var measuredWidth = -1
    private val listener = ChangeListener { widthChanged() }

    fun attach() {
        detach()
        viewport = generateSequence(component.parent) { it.parent }
            .filterIsInstance<JViewport>().firstOrNull()
        viewport?.addChangeListener(listener)
        widthChanged()
    }

    fun detach() {
        viewport?.removeChangeListener(listener)
        viewport = null
        measuredWidth = -1
    }

    private fun widthChanged() {
        val current = viewport ?: return
        val width = current.extentSize.width
        if (width <= 0 || width == measuredWidth) return
        measuredWidth = width
        // The viewport can notify from inside ScrollPaneLayout. Do not
        // invalidate a layout which is still computing its own cache.
        SwingUtilities.invokeLater {
            if (viewport !== current) return@invokeLater
            var child: Component? = component
            while (child != null && child !== current) {
                // Explicitly visit every parent: Component.invalidate() does
                // not propagate through an already-invalid intermediate panel.
                child.invalidate()
                child = child.parent
            }
            if (child === current) current.revalidate()
        }
    }
}
