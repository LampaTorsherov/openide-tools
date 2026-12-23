package io.github.lampatorsherov.openide.tools.go

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Rectangle
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.Scrollable
import javax.swing.SwingUtilities
import javax.swing.SwingConstants.CENTER
import javax.swing.SwingConstants.LEFT
import javax.swing.ToolTipManager

/** The root sits at the bottom. Horizontal position is a share of the samples,
 * not elapsed time. Focusing a frame rescales its existing subtree intervals. */
internal class GoProfileFlame(
    private val rows: List<List<GoFlameBar>>,
    private val analysis: GoProfileAnalysis,
    private val select: (GoProfileCost) -> Unit,
    private val open: () -> Unit
) : JPanel(), Scrollable {
    private val rowHeight get() = maxOf(JBUI.scale(23), getFontMetrics(font).height + JBUI.scale(4))
    private var focusBar = rows.first().first()
    private var base = 0
    private var last = rows.lastIndex
    private var selected = focusBar.cost
    private val back = JButton("Zoom out")
    private val reset = JButton("Reset")
    private val palette = listOf(
        JBColor(0xF5A776, 0x984E37), JBColor(0xF8C57C, 0x875723), JBColor(0xF59C88, 0x9E4240),
        JBColor(0xEED18B, 0x79601F), JBColor(0xF4B29D, 0x854856), JBColor(0xE9A167, 0x8B512E)
    )
    private val ink = JBColor(0x29211D, 0xFFF7E9)

    init {
        name = "Go Flame Graph"
        isFocusable = true
        addHierarchyListener {
            if (isShowing && it.changeFlags and java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) scrollToRoot()
        }
        getAccessibleContext().accessibleName = name
        ToolTipManager.sharedInstance().registerComponent(this)
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val hit = hit(e) ?: return
                requestFocusInWindow()
                selected = hit.second.cost
                select(selected)
                if (e.clickCount == 2) open()
                repaint()
            }
        })
        getInputMap(WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke("ENTER"), "open")
        actionMap.put("open", object : javax.swing.AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) = open()
        })
        back.addActionListener { focus(focusBar.cost.parent ?: return@addActionListener) }
        reset.addActionListener { focus(analysis.root) }
        back.isEnabled = false
        reset.isEnabled = false
    }

    fun controls() = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEADING, JBUI.scale(3), 0)).apply {
        add(JButton("Zoom to selection").apply { addActionListener { focus(selected) } })
        add(back)
        add(reset)
    }

    fun selectedCost() = selected

    private fun scrollToRoot() {
        SwingUtilities.invokeLater {
            if (isShowing) scrollRectToVisible(Rectangle(0, maxOf(0, height - rowHeight), 1, rowHeight))
        }
    }

    private fun focus(cost: GoProfileCost) {
        val level = generateSequence(cost) { it.parent }.count() - 1
        val bar = rows[level].firstOrNull { it.cost === cost } ?: return
        if (bar.left >= bar.right) return
        base = level
        focusBar = bar
        selected = cost
        last = base
        while (last < rows.lastIndex && firstVisible(rows[last + 1], bar.left)?.let { it.left < bar.right } == true) last++
        back.isEnabled = base != 0
        reset.isEnabled = base != 0
        select(cost)
        revalidate()
        repaint()
        scrollToRoot()
    }

    private fun firstIndex(row: List<GoFlameBar>, x: Double): Int {
        var low = 0
        var high = row.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (row[mid].right <= x) low = mid + 1 else high = mid
        }
        return low
    }

    private fun firstVisible(row: List<GoFlameBar>, x: Double) = row.getOrNull(firstIndex(row, x))

    private fun hit(event: MouseEvent): Pair<Int, GoFlameBar>? {
        if (width <= 0) return null
        val level = base + (height - 1 - event.y) / rowHeight
        if (level !in base..last) return null
        val x = focusBar.left + (event.x + 0.5) / width * (focusBar.right - focusBar.left)
        val bar = firstVisible(rows[level], x) ?: return null
        return if (bar.left <= x && x < bar.right) level to bar else null
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val cost = hit(event)?.second?.cost ?: return null
        return "Total ${cost.cumulative} · Self ${cost.flat} ${analysis.metric.unit}  —  ${cost.name}"
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val rh = rowHeight
        val metrics = g.fontMetrics
        val clip = g.clipBounds
        val scale = width / (focusBar.right - focusBar.left)
        for (level in base..last) {
            val y = height - (level - base + 1) * rh
            if (y + rh <= clip.y || y >= clip.y + clip.height) continue
            val row = rows[level]
            for (i in firstIndex(row, focusBar.left) until row.size) {
                val bar = row[i]
                if (bar.left >= focusBar.right) break
                val left = ((bar.left - focusBar.left) * scale).toInt()
                val right = ((bar.right - focusBar.left) * scale).toInt()
                val w = right - left
                if (w <= 0) continue
                val cost = bar.cost
                g.color = when {
                    cost === analysis.root -> JBColor(0xCCD8E7, 0x42566F)
                    cost.cumulative < 0 -> JBColor(0x99D4DA, 0x21646B)
                    else -> palette[Math.floorMod(cost.name.hashCode(), palette.size)]
                }
                g.fillRect(left, y, maxOf(w - 1, 1), rh - 1)
                if (cost === selected) {
                    g.color = JBColor(0x004BA4, 0x9FD5FF)
                    g.drawRect(left, y, maxOf(0, w - 2), rh - 2)
                }
                if (w > JBUI.scale(28)) {
                    g.color = ink
                    val text = javax.swing.SwingUtilities.layoutCompoundLabel(this, metrics, cost.name, null,
                        CENTER, LEFT, CENTER, LEFT, Rectangle(0, 0, w - JBUI.scale(10), rh), Rectangle(), Rectangle(), 0)
                    g.drawString(text, left + JBUI.scale(5), y + (rh + metrics.ascent - metrics.descent) / 2)
                }
            }
        }
    }

    override fun getPreferredSize() = Dimension(JBUI.scale(500), (last - base + 1) * rowHeight)
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() = (parent?.height ?: 0) >= preferredSize.height
    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = rowHeight
    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = maxOf(rowHeight, visibleRect.height - rowHeight)
}
