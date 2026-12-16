package io.github.lampatorsherov.openide.tools.go

import java.awt.AWTEvent
import java.awt.Component
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.FocusEvent
import javax.swing.*
import javax.swing.text.JTextComponent

/** Focus reveal is a keyboard-traversal operation, not a side effect of every
 * focus change. A mouse press must not move its own hit target (or another
 * pending target). Use the actual FocusEvent cause, not pointer heuristics or
 * a delayed focusOwner property callback. Explicit error navigation is separate. */
internal class GoFormFocusReveal(private val form: JComponent, private val owns: (JComponent) -> Boolean) {
    private val listener = AWTEventListener { event ->
        if (event !is FocusEvent || event.id != FocusEvent.FOCUS_GAINED || event.isTemporary ||
            !goTraversalFocus(event.cause)) return@AWTEventListener
        val owner = event.component as? JComponent ?: return@AWTEventListener
        if (!form.isShowing || !owner.isShowing || !SwingUtilities.isDescendingFrom(owner, form) || !owns(owner))
            return@AWTEventListener
        val target = generateSequence(owner as Component) { it.parent }.takeWhile { it !== form }
            .filterIsInstance<JComboBox<*>>().firstOrNull() ?: owner
        // The focus event is already dispatched on EDT. Do not enqueue a reveal
        // that could run after a subsequent pointer press or page transition.
        goRevealFocusedControl(target)
    }

    fun attach() { Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.FOCUS_EVENT_MASK) }
    fun detach() { Toolkit.getDefaultToolkit().removeAWTEventListener(listener) }
}

internal fun goTraversalFocus(cause: FocusEvent.Cause): Boolean = when (cause) {
    FocusEvent.Cause.TRAVERSAL, FocusEvent.Cause.TRAVERSAL_FORWARD, FocusEvent.Cause.TRAVERSAL_BACKWARD,
    FocusEvent.Cause.TRAVERSAL_UP, FocusEvent.Cause.TRAVERSAL_DOWN -> true
    else -> false
}

/** Reveal the active row/cell/caret, then only its exposed portion through
 * each enclosing viewport. Never demand that an entire scrolling list/table
 * fit inside its parent form. The inner-to-outer walk does not move selection. */
internal fun goRevealFocusedControl(target: JComponent) {
    val viewports = generateSequence(target.parent) { it.parent }.filterIsInstance<JViewport>().toList()
    val origin = viewports.firstOrNull()?.let { SwingUtilities.convertPoint(it, Point(0, 0), target) } ?: Point()
    val bounds = Rectangle(0, 0, target.width, target.height)
    var region = (when (target) {
        is JList<*> -> {
            val row = target.leadSelectionIndex.takeIf { it in 0 until target.model.size }
                ?: target.locationToIndex(origin).takeIf { it in 0 until target.model.size }
            row?.let { target.getCellBounds(it, it) }
        }
        is JTable -> {
            val row = target.selectionModel.leadSelectionIndex.takeIf { it in 0 until target.rowCount }
                ?: target.rowAtPoint(origin).takeIf { it in 0 until target.rowCount }
            val column = target.columnModel.selectionModel.leadSelectionIndex.takeIf { it in 0 until target.columnCount }
                ?: target.columnAtPoint(origin).takeIf { it in 0 until target.columnCount }
            if (row != null && column != null) target.getCellRect(row, column, true) else null
        }
        is JTextComponent -> if (target is JTextField) null else target.modelToView2D(target.caretPosition)?.bounds
        else -> null
    } ?: bounds).intersection(bounds)
    if (region.isEmpty) return
    var source: Component = target
    for (viewport in viewports) {
        val area = SwingUtilities.convertRectangle(source, region, viewport)
        val extent = Rectangle(0, 0, viewport.extentSize.width, viewport.extentSize.height)
        if (extent.isEmpty) return
        if (!extent.contains(area)) viewport.scrollRectToVisible(area)
        region = SwingUtilities.convertRectangle(source, region, viewport).intersection(extent)
        if (region.isEmpty) return
        source = viewport
    }
}
