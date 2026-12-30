package io.github.lampatorsherov.openide.tools.go

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Rectangle
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

private val traceColors = mapOf(
    "Running" to JBColor(0xB0E4D7, 0x20665D), "Runnable" to JBColor(0xBACFFF, 0x345891),
    "Waiting" to JBColor(0xF9DDA9, 0x815323), "Idle" to JBColor(0xE2E6EC, 0x404550),
    "Syscall" to JBColor(0xE2C2F6, 0x70438A), "STW" to JBColor(0xFFB4B1, 0x973E45),
    "GC" to JBColor(0xF7C1D8, 0x823760), "Task" to JBColor(0xBCDFFF, 0x235F83),
    "Region" to JBColor(0xC8DDA2, 0x4B672C)
)
private val grid = JBColor(0xE2E6EB, 0x42454C)
private val ink = JBColor(0x18202B, 0xF7F9FA)
private val selection = JBColor(0x3064CE, 0x8AB4FF)

internal fun traceText(raw: String) = raw.take(300).replace('<', '‹').replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')

internal fun traceRangeText(range: LongRange) =
    "Range  +" + range.first + " … +" + range.last + " ns  ·  " + (range.last - range.first) + " ns"

internal fun traceSpanText(label: String, span: GoTraceSpan): String {
    val event = span.event
    val duration = span.duration?.let { "$it ns" } ?: "Duration unknown"
    val actor = if (event.goroutine >= 0 && event.goroutine != span.goroutine) " · by G" + event.goroutine else ""
    val start = if (span.knownStart) "+" + span.start + " ns" else "Start unknown"
    return "$label · $duration · " + traceText(span.title) + " · $start$actor"
}

internal class GoTraceChart(
    private val length: Long,
    private val rows: List<GoTraceRow>,
    private val select: (String, GoTraceSpan) -> Unit,
    private val openSource: () -> Unit,
    private val range: (LongRange?) -> Unit
) : JPanel() {
    private val rowHeight get() = maxOf(JBUI.scale(24), getFontMetrics(font).height + JBUI.scale(6))
    private val tick get() = JBUI.scale(122)
    private var chartWidth = 0
    private val eventCursor = GoTraceCursor(rows)
    private val selectedRow get() = eventCursor.row
    private val selectedIndex get() = eventCursor.index
    private var anchor = -1
    private var interval: LongRange? = null
    private val labels = object : JPanel() {
        override fun getPreferredSize() = Dimension(JBUI.scale(114), rows.size * rowHeight)
        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            visibleRows(g) { row, y ->
                g.color = if (row == selectedRow) selection else foreground
                g.drawString(rows[row].label.take(32), JBUI.scale(6), y + baseline(g))
                g.color = grid
                g.drawLine(0, y + rowHeight - 1, width, y + rowHeight - 1)
            }
        }
        override fun getToolTipText(event: MouseEvent) = rows.getOrNull(event.y / rowHeight)?.label
    }
    private val ruler = object : JPanel() {
        override fun getPreferredSize() = Dimension(this@GoTraceChart.preferredSize.width, rowHeight)
        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            g.color = foreground
            ticks(g) { x ->
                g.drawLine(x, height - JBUI.scale(5), x, height)
                g.drawString(goTraceRulerText(time(x), time(tick)), x + JBUI.scale(4), baseline(g))
            }
        }
    }
    val pane = JBScrollPane(this).apply {
        setRowHeaderView(labels)
        setColumnHeaderView(ruler)
        verticalScrollBar.unitIncrement = rowHeight
        horizontalScrollBar.unitIncrement = tick / 2
    }

    init {
        name = "Go trace timeline"
        getAccessibleContext().accessibleName = name
        isFocusable = true
        ToolTipManager.sharedInstance().registerComponent(this)
        ToolTipManager.sharedInstance().registerComponent(labels)
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                requestFocusInWindow()
                anchor = e.x
                eventCursor.clearRange()
                setRange(null)
                repaint()
            }
            override fun mouseDragged(e: MouseEvent) {
                if (anchor < 0 || kotlin.math.abs(e.x - anchor) < JBUI.scale(3)) return
                val left = time(minOf(e.x, anchor))
                val right = time(maxOf(e.x, anchor))
                setRange((left..right).takeIf { right > left })
                scrollRectToVisible(Rectangle(e.x, e.y, 1, 1))
                repaint()
            }
            override fun mouseReleased(e: MouseEvent) {
                if (anchor < 0 || !SwingUtilities.isLeftMouseButton(e)) return
                anchor = -1
                if (interval != null) return
                val row = e.y / rowHeight
                val index = hit(row, e.x) ?: return
                eventCursor.pick(row, index)
                publish(null, false)
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
        for ((key, step) in listOf("LEFT" to -1, "RIGHT" to 1)) {
            goChartKey(key) { publish(eventCursor.horizontal(step, false), true) }
            goChartKey("shift $key") { publish(eventCursor.horizontal(step, true), true) }
        }
        for ((key, step) in listOf("UP" to -1, "DOWN" to 1)) {
            goChartKey(key) { eventCursor.vertical(step); publish(null, true) }
        }
        goChartKey("ENTER") { if (eventCursor.span != null) openSource() }
        goChartControls({ zoom(2.0) }, { zoom(0.5) }, { zoom(0.0) })
        getAccessibleContext().accessibleDescription = "Arrows select intervals. Shift+Left or Right measures a range."
    }

    override fun getPreferredSize() = Dimension(maxOf(chartWidth, parent?.width ?: 1), rowHeight * rows.size)
    private fun baseline(g: Graphics) = (rowHeight - g.fontMetrics.height) / 2 + g.fontMetrics.ascent
    private fun pixel(value: Long) = (width * (value.toDouble() / maxOf(1L, length))).toInt()
    private fun time(x: Int) = (x.coerceIn(0, width).toDouble() / maxOf(1, width) * length).toLong().coerceAtMost(length)

    fun zoom(factor: Double) {
        val viewport = pane.viewport
        val visible = viewport.extentSize.width.coerceAtLeast(1)
        val focus = interval
        val selected = eventCursor.span
        val center = when {
            focus != null && factor > 1 -> focus.first + (focus.last - focus.first) / 2
            isFocusOwner && selected != null -> selected.start
            else -> time(viewport.viewPosition.x + visible / 2)
        }
        val size = when {
            factor == 0.0 -> 0
            focus != null && factor > 1 -> (length.toDouble() / (focus.last - focus.first) * visible).toInt()
            else -> (width * factor).toInt()
        }
        chartWidth = if (size <= visible) 0 else size.coerceAtMost(16_000_000)
        eventCursor.clearRange()
        if (focus != null) setRange(null)
        revalidate()
        ruler.revalidate()
        SwingUtilities.invokeLater {
            if (isShowing) {
                val pos = viewport.viewPosition
                pos.x = (pixel(center) - visible / 2).coerceIn(0, maxOf(0, width - visible))
                viewport.viewPosition = pos
                ruler.repaint()
                repaint()
            }
        }
    }

    private fun setRange(value: LongRange?) {
        interval = value
        range(value)
        val span = eventCursor.span
        getAccessibleContext().accessibleDescription = when {
            value != null -> traceRangeText(value)
            span != null -> traceSpanText(rows[selectedRow].label, span)
            else -> "Arrows select intervals. Shift+Left or Right measures a range."
        }
    }

    private fun publish(value: LongRange?, reveal: Boolean) {
        val span = eventCursor.span ?: return
        select(rows[selectedRow].label, span)
        setRange(value)
        if (reveal) {
            val x = pixel(span.start).coerceAtMost(maxOf(0, width - 3))
            scrollRectToVisible(Rectangle(x, selectedRow * rowHeight, 3, rowHeight))
        }
        labels.repaint()
        repaint()
    }

    private fun hit(row: Int, x: Int): Int? {
        val track = rows.getOrNull(row) ?: return null
        // At subpixel density prefer the last start within the pixel. Arrow keys
        // step through the original events, including those sharing a pixel.
        var low = 0
        var high = track.spans.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (pixel(track.spans[mid].start) <= x) low = mid + 1 else high = mid
        }
        val span = track.spans.getOrNull(low - 1) ?: return null
        return (low - 1).takeIf { x <= pixel(span.end ?: length) }
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val row = event.y / rowHeight
        val index = hit(row, event.x) ?: return null
        val span = rows[row].spans[index]
        return rows[row].label + " · " + traceText(span.title) + " · " +
            (span.duration?.let { "$it ns" } ?: "Duration unknown")
    }

    private inline fun visibleRows(g: Graphics, draw: (Int, Int) -> Unit) {
        val clip = g.clipBounds
        for (i in maxOf(0, clip.y / rowHeight)..minOf(rows.lastIndex, (clip.y + clip.height) / rowHeight))
            draw(i, i * rowHeight)
    }

    private inline fun ticks(g: Graphics, draw: (Int) -> Unit) {
        val clip = g.clipBounds
        for (x in maxOf(0, clip.x / tick * tick) until (clip.x + clip.width) step tick) draw(x)
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val clip = g.clipBounds
        val right = clip.x + clip.width
        g.color = grid
        ticks(g) { g.drawLine(it, clip.y, it, clip.y + clip.height) }
        visibleRows(g) { row, y ->
            g.color = grid
            g.drawLine(clip.x, y + rowHeight - 1, right, y + rowHeight - 1)
            val lane = rows[row]
            var i = lane.firstVisible(time(clip.x))
            while (i < lane.spans.size) {
                val span = lane.spans[i]
                val x = pixel(span.start)
                if (x >= right) break
                val end = pixel(span.end ?: length)
                if (end <= x) {
                    // Collapse a dense run with the same pixel bound in logarithmic time.
                    val next = lane.firstVisible(time(x + 1))
                    if (next > i + 1) { i = next - 1; continue }
                }
                drawSpan(g, span, x, end, y)
                i++
            }
            if (row == selectedRow) {
                val span = lane.spans[selectedIndex]
                val x = pixel(span.start).coerceAtMost(maxOf(0, width - 3))
                g.color = selection
                g.drawRect(x, y, maxOf(2, pixel(span.end ?: length) - x), rowHeight - 2)
            }
        }
        interval?.let {
            val left = pixel(it.first)
            val w = pixel(it.last) - left
            g.color = Color(selection.red, selection.green, selection.blue, 48)
            g.fillRect(left, clip.y, w, clip.height)
            g.color = selection
            g.drawLine(left, clip.y, left, clip.y + clip.height)
            g.drawLine(left + w, clip.y, left + w, clip.y + clip.height)
        }
        goChartFocus(g)
    }

    private fun drawSpan(g: Graphics, span: GoTraceSpan, x: Int, end: Int, y: Int) {
        val w = maxOf(1, end - x)
        val h = rowHeight - JBUI.scale(4)
        val top = y + JBUI.scale(2)
        g.color = traceColors[span.state] ?: grid
        g.fillRect(x, top, w, h)
        g.color = ink
        if (span.duration == null) {
            val start = maxOf(x, g.clipBounds.x)
            val stop = minOf(x + w, g.clipBounds.x + g.clipBounds.width)
            for (p in start until stop step JBUI.scale(6)) g.drawLine(p, top, p, top + 1)
        }
        if (w < JBUI.scale(34)) return
        val left = maxOf(x, g.clipBounds.x)
        val text = (if (span.duration == null) "? " else "") + traceText(span.title)
        if (g.fontMetrics.stringWidth(text) + JBUI.scale(8) <= x + w - left)
            g.drawString(text, left + JBUI.scale(4), y + baseline(g))
    }
}
