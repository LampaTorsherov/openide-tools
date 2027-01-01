package io.github.lampatorsherov.openide.tools.go

import java.awt.Component
import java.awt.Container
import java.awt.Rectangle
import javax.swing.*
import javax.swing.text.JTextComponent

/** Test-only, EDT-confined. Check the actual layout; viewport clipping is legal
 * only if the clipped axis can be scrolled. Do not treat hidden tabs or renderer
 * components as controls. This is not a pixel-comparison test. */
internal object GoAcceptanceGeometry {
    data class Node(val id: String, val parent: String?, val type: String, val text: String?, val enabled: Boolean,
                    val focusable: Boolean, val accessibleName: String?, val bounds: List<Int>,
                    val visibleBounds: List<Int>, val labelTarget: String?,
                    val preferred: List<Int>, val minimum: List<Int>, val scrollRanges: List<Int>?)
    data class Snapshot(val width: Int, val height: Int, val lookAndFeel: String, val focusOwner: String?,
                        val nodes: List<Node>, val violations: List<String>, val advisories: List<String>)

    fun descendants(root: Component): Sequence<Component> = sequence {
        yield(root)
        if (root is Container) for (child in root.components) yieldAll(descendants(child))
    }

    /** JTable renderers are reused. Measure the current cell before another
     * prepareRenderer call can replace its contents. Only the table receives input. */
    fun checkboxPoint(renderer: Component, cell: Rectangle): java.awt.Point {
        renderer.setBounds(0, 0, cell.width, cell.height)
        descendants(renderer).filterIsInstance<Container>().forEach { it.doLayout() }
        val box = descendants(renderer).filterIsInstance<JCheckBox>().single { it.isVisible }
        check(box.isEnabled && box.width > 0 && box.height > 0)
        val point = SwingUtilities.convertPoint(box, minOf(box.width, box.height) / 2, box.height / 2, renderer)
        point.translate(cell.x, cell.y)
        check(cell.contains(point))
        return point
    }

    /** A tree shortcut applies to the selection, which can include other files. */
    fun soleSelectedRow(tree: JTree, row: Int): Boolean =
        tree.isEnabled && !tree.isEditing && row in 0 until tree.rowCount &&
            tree.selectionCount == 1 && tree.leadSelectionRow == row && tree.isRowSelected(row) &&
            tree.getRowBounds(row)?.intersects(tree.visibleRect) == true

    private fun control(c: Component) = c is AbstractButton || c is JComboBox<*> ||
        c is JTextComponent && (c.isEditable || c.isFocusable || c.text.isNotBlank()) || c is JList<*> || c is JTable
    private fun rect(r: Rectangle) = listOf(r.x, r.y, r.width, r.height)
    private fun contains(outer: Rectangle, inner: Rectangle, tolerance: Int = 1): Boolean =
        inner.x >= outer.x - tolerance && inner.y >= outer.y - tolerance &&
            inner.x.toLong() + inner.width <= outer.x.toLong() + outer.width + tolerance &&
            inner.y.toLong() + inner.height <= outer.y.toLong() + outer.height + tolerance

    /** A scrollbar policy alone does not establish reachability. Verify the
     * actual model, extent and target coordinates in the view. A table/text
     * area larger than its viewport is intentionally readable in pieces. */
    private fun axisReachable(start: Int, length: Int, extent: Int, bar: JScrollBar?): Boolean {
        if (bar == null || !bar.isEnabled || extent <= 0) return false
        val min = bar.minimum.toLong()
        val max = bar.maximum.toLong() - bar.visibleAmount
        return max > min && start.toLong() >= min - 1 && start.toLong() + length <= max + extent + 1
    }

    /** Geometry of a child can extend beyond a scroll viewport, not beyond an
     * ordinary parent. After reaching a viewport, test the viewport itself
     * against its ancestors. Never scroll controls as a side effect of capture. */
    private fun clipping(c: Component, root: Component): String? {
        var child = c
        var area = Rectangle(0, 0, c.width, c.height)
        while (child !== root) {
            val parent = child.parent ?: return "detached from root"
            area.translate(child.x, child.y)
            val outer = Rectangle(0, 0, parent.width, parent.height)
            if (parent is JViewport && parent.view === child) {
                val scroll = parent.parent as? JScrollPane
                val xClipped = area.x < -1 || area.x.toLong() + area.width > outer.width + 1L
                val yClipped = area.y < -1 || area.y.toLong() + area.height > outer.height + 1L
                // A component larger than its own view is not reachable even
                // with scrollbars. An off-screen but in-view child is reachable.
                if (!contains(Rectangle(child.x, child.y, child.width, child.height), area))
                    return "outside scroll view"
                if (xClipped && (scroll == null || scroll.horizontalScrollBarPolicy == ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER))
                    return "horizontal clipping without scrolling"
                if (yClipped && (scroll == null || scroll.verticalScrollBarPolicy == ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER))
                    return "vertical clipping without scrolling"
                if (outer.width <= 0 || outer.height <= 0) return "empty viewport"
                val viewPosition = parent.viewPosition
                if (xClipped && !axisReachable(area.x + viewPosition.x, area.width, outer.width, scroll?.horizontalScrollBar))
                    return "horizontal clipping outside actual scroll range"
                if (yClipped && !axisReachable(area.y + viewPosition.y, area.height, outer.height, scroll?.verticalScrollBar))
                    return "vertical clipping outside actual scroll range"
                area = outer
            } else if (!contains(outer, area)) return "clipped by ${parent.javaClass.simpleName}"
            child = parent
        }
        return null
    }

    /** A usable point must hit the actual control or its child, not an overlapping sibling.
     * This tests the Swing hierarchy after scrolling; external modal windows are checked by the caller. */
    fun hitTarget(root: Component, target: JComponent, localPoint: java.awt.Point? = null): Boolean {
        if (!target.isShowing || !target.isEnabled || root !is Container) return false
        val rect = target.visibleRect
        if (rect.width < minOf(8, target.width) || rect.height < minOf(8, target.height) || rect.isEmpty) return false
        // IDE glass pane is installed even when no overlay is active and may be
        // returned by generic AWT hit testing. Inspect the layered content, but
        // still reject a real covering child of the glass pane (or a foreign glass pane).
        val pane = (root as? RootPaneContainer)?.rootPane
        val scope = pane?.layeredPane ?: root
        val atTarget = localPoint ?: java.awt.Point(rect.x + rect.width / 2, rect.y + rect.height / 2)
        if (!rect.contains(atTarget)) return false
        val point = SwingUtilities.convertPoint(target, atTarget, scope)
        val glass = pane?.glassPane
        if (glass is Container && glass.isShowing) {
            val at = SwingUtilities.convertPoint(scope, point, glass)
            val cover = SwingUtilities.getDeepestComponentAt(glass, at.x, at.y)
            if (cover != null && (cover !== glass || glass.javaClass.name != "com.intellij.openapi.wm.impl.IdeGlassPaneImpl")) return false
        }
        val hit = SwingUtilities.getDeepestComponentAt(scope, point.x, point.y) ?: return false
        return hit === target || SwingUtilities.isDescendingFrom(hit, target)
    }

    /** Product form fields/actions, not nested Swing implementation children or platform chrome. */
    fun semanticTargets(root: Component): List<JComponent> = descendants(root).filterIsInstance<JComponent>().filter { c ->
        c.isShowing && c.isEnabled && (c is JButton || c is JCheckBox || c is JToggleButton ||
            c is JTextField && c.isEditable || c is JComboBox<*>) &&
            generateSequence(c.parent) { it.parent }.any { it.javaClass.simpleName in setOf("GoForm", "GoValueAction", "GoAdaptivePair", "GoActionPanel") } &&
            generateSequence(c.parent) { it.parent }.none { it is JComboBox<*> || it is JTable || it is JScrollBar }
    }.toList()

    fun reveal(target: JComponent, region: Rectangle = Rectangle(0, 0, target.width, target.height)) {
        // Propagate the requested region through every viewport, not merely the
        // inner list/table scroll pane. Recompute coordinates after each scroll.
        target.scrollRectToVisible(Rectangle(region))
        for (viewport in generateSequence(target.parent) { it.parent }.filterIsInstance<JViewport>()) {
            val view = viewport.view as? JComponent ?: continue
            val area = SwingUtilities.convertRectangle(target, region, view)
            view.scrollRectToVisible(area)
        }
    }

    // Darcula replaces the two Swing scroll arrows with a single overflow
    // menu. A zero-sized delegate is dormant only while its actual replacement
    // is enabled, fully visible and receives the hit on this same tab strip.
    private fun replacedTabArrow(root: Component, c: Component): Boolean {
        val tabs = c.parent as? JTabbedPane ?: return false
        if (tabs.tabLayoutPolicy != JTabbedPane.SCROLL_TAB_LAYOUT || c.width != 0 || c.height != 0 ||
            c.isFocusable || c.javaClass.name != "javax.swing.plaf.basic.BasicTabbedPaneUI\$ScrollableTabButton") return false
        val menu = tabs.components.filterIsInstance<AbstractButton>().singleOrNull {
            it.javaClass.simpleName == "ShowHiddenTabsButton" && it.isShowing && it.isEnabled
        } ?: return false
        return menu.visibleRect == Rectangle(0, 0, menu.width, menu.height) && hitTarget(root, menu)
    }

    fun inspect(root: Component): Snapshot {
        check(SwingUtilities.isEventDispatchThread())
        val all = descendants(root).filter { it.isShowing }.toList()
        val ids = all.withIndex().associate { it.value to "c${it.index}" }
        val violations = mutableListOf<String>()
        val advisories = mutableListOf<String>()
        val nodes = all.map { c ->
            val name = ids.getValue(c)
            val bounds = if (c === root) Rectangle(0, 0, c.width, c.height)
                else SwingUtilities.convertRectangle(c.parent, c.bounds, root)
            val visible = if (c is JComponent) SwingUtilities.convertRectangle(c, c.visibleRect, root) else bounds
            val text = when (c) {
                is JLabel -> c.text
                is AbstractButton -> c.text
                else -> null // Never capture editable values or environment text.
            }?.take(256)
            val labelTarget = (c as? JLabel)?.labelFor
            val key = "$name ${c.javaClass.simpleName} ${text.orEmpty()}"
            if (control(c) && c.isEnabled) {
                if (replacedTabArrow(root, c)) advisories.add("$key: native tab overflow menu active")
                else if (c.width <= 0 || c.height <= 0) violations.add("$key: no usable area")
                else clipping(c, root)?.let { violations.add("$key: $it") }
                if ((c is JTextField && c.isEditable || c is JComboBox<*>) && c.width < 40)
                    advisories.add("$key: input width ${c.width} < 40 logical px")
            }
            if (text != null && text.isNotBlank() && !text.startsWith("<html", ignoreCase = true) && c.width + 2 < c.preferredSize.width)
                advisories.add("$key: text preferred width ${c.preferredSize.width}, actual ${c.width}")
            if (labelTarget != null && c.isEnabled && (!labelTarget.isShowing || !labelTarget.isEnabled))
                advisories.add("$key: label target hidden or disabled")
            val preferred = c.preferredSize
            val minimum = c.minimumSize
            val scroll = (c as? JScrollPane)?.let { pane ->
                listOf(pane.horizontalScrollBar, pane.verticalScrollBar).flatMap { bar ->
                    listOf(bar.minimum, bar.maximum, bar.visibleAmount, bar.value)
                }
            }
            // Known product secondary actions must retain their native width.
            if (c is JButton && text in setOf("+", "−", "-") && c.width > c.height * 2)
                (if (generateSequence(c.parent) { it.parent }.any { it.javaClass.simpleName == "GoForm" }) violations else advisories).add("$key: text add/remove action occupies more than two action slots")
            if (c is JButton && text in setOf("Edit…", "Choose…") && c.width > preferred.width * 1.5) {
                val productForm = generateSequence(c.parent) { it.parent }.any { it.javaClass.simpleName == "GoForm" }
                (if (productForm) violations else advisories).add("$key: secondary action stretched beyond natural width")
            }
            if (c.javaClass.simpleName == "GoSettingsHost") {
                val viewport = generateSequence(c.parent) { it.parent }.filterIsInstance<JViewport>().firstOrNull()
                if (viewport != null && viewport.extentSize.width > 0 && c.width > viewport.extentSize.width + 2)
                    violations.add("$key: settings host width ${c.width} exceeds enclosing viewport ${viewport.extentSize.width}")
            }
            if (c.javaClass.simpleName == "GoForm") {
                val viewport = generateSequence(c.parent) { it.parent }.filterIsInstance<JViewport>().firstOrNull()
                if (viewport != null && c.width > viewport.extentSize.width + 2)
                    (if (viewport.extentSize.width >= minimum.width && viewport.extentSize.width > 0) violations else advisories).add("$key: form width ${c.width} exceeds viewport ${viewport.extentSize.width} (minimum ${minimum.width})")
            }
            Node(name, c.parent?.let(ids::get), c.javaClass.name, text, c.isEnabled, c.isFocusable,
                runCatching { c.accessibleContext?.accessibleName?.take(256) }.getOrNull(),
                rect(bounds), rect(visible), labelTarget?.let(ids::get), listOf(preferred.width, preferred.height),
                listOf(minimum.width, minimum.height), scroll)
        }
        // Sibling overlap is advisory: custom layered controls can deliberately
        // overlap. Scroll views, tabs and descendants are not compared as peers.
        for ((parent, children) in all.filter { control(it) && it.isEnabled }.groupBy { it.parent }) {
            if (parent is JLayeredPane || parent is JViewport) continue
            for (i in children.indices) for (j in i + 1 until children.size) {
                val a = children[i]; val b = children[j]
                val overlap = a.bounds.intersection(b.bounds)
                if (overlap.width > 2 && overlap.height > 2)
                    (if (parent is JPanel && (parent.layout is java.awt.GridBagLayout || parent.layout is java.awt.FlowLayout || parent.layout is BoxLayout || parent.layout is java.awt.BorderLayout)) violations else advisories)
                        .add("${ids[a]} overlaps ${ids[b]} by ${overlap.width}x${overlap.height}")
            }
        }
        return Snapshot(root.width, root.height, UIManager.getLookAndFeel().name,
            java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner?.let(ids::get),
            nodes, violations.distinct(), advisories.distinct())
    }
}
