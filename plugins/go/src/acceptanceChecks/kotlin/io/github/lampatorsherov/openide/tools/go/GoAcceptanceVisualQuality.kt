package io.github.lampatorsherov.openide.tools.go

import java.awt.Color
import java.awt.Component
import javax.swing.*
import kotlin.math.pow
import kotlin.math.roundToInt

/** Test-only measurable UI quality, not a pixel-golden or subjective design oracle. */
internal object GoAcceptanceVisualQuality {
    data class Contrast(val type: String, val foreground: Int, val background: Int, val ratio: Double)
    data class Alignment(val labels: Int, val spread: Int, val tolerance: Int)
    data class Density(val rows: Int, val gaps: List<Int>, val expectedGap: Int)
    data class Snapshot(val contrast: List<Contrast>, val alignment: List<Alignment>, val density: List<Density>, val skippedContrast: Int,
                        val violations: List<String>)

    fun contrastRatio(foreground: Color, background: Color): Double {
        fun luminance(color: Color): Double {
            fun channel(value: Int): Double = (value / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
        }
        val a = luminance(foreground); val b = luminance(background)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    fun inspect(root: Component, scale: Double): Snapshot {
        check(SwingUtilities.isEventDispatchThread())
        val all = GoAcceptanceGeometry.descendants(root).filter { it.isShowing && it.isEnabled }.toList()
        fun form(c: Component) = generateSequence(c.parent) { it.parent }.firstOrNull { it.javaClass.simpleName == "GoForm" }
        val violations = mutableListOf<String>()
        val colors = mutableListOf<Contrast>()
        var skipped = 0
        for (c in all.filterIsInstance<JComponent>()) {
            val text = when {
                c.javaClass.simpleName == "GoComment" && c is JTextArea -> c.text
                c is JLabel && form(c) != null -> c.text
                c is JCheckBox && form(c) != null -> c.text
                else -> null
            } ?: continue
            if (text.isBlank()) continue
            // HTML, non-solid backgrounds and disabled text require separate visual review.
            val owner = generateSequence<Component>(c) { it.parent }.filterIsInstance<JComponent>().firstOrNull { it.isOpaque }
            val fg = c.foreground; val bg = owner?.background
            if (text.startsWith("<html", true) || fg == null || bg == null || fg.alpha != 255 || bg.alpha != 255) { skipped++; continue }
            val ratio = contrastRatio(fg, bg)
            colors.add(Contrast(c.javaClass.simpleName, fg.rgb, bg.rgb, ratio))
            if (ratio < 4.5) violations.add("${c.javaClass.simpleName}: contrast $ratio < 4.5")
        }
        val tolerance = kotlin.math.ceil(2 * scale).toInt().coerceAtLeast(2)
        val alignments = all.filterIsInstance<JLabel>().filter { it.labelFor?.let { target -> target.isShowing && target.isEnabled } == true }
            .mapNotNull { label -> form(label)?.let { it to label } }.groupBy({ it.first }, { it.second })
            .values.mapNotNull { labels ->
                // Compare only side-by-side rows in the same form; adaptive stacked
                // rows are intentional and are not compared to the wide column.
                val positions = labels.mapNotNull position@ { label ->
                    val target = label.labelFor
                    val owner = form(label) ?: return@position null
                    val a = SwingUtilities.convertRectangle(label.parent, label.bounds, owner)
                    val b = SwingUtilities.convertRectangle(target.parent, target.bounds, owner)
                    if (a.x + a.width <= b.x && a.y < b.y + b.height && b.y < a.y + a.height) a.x else null
                }
                if (positions.size < 2) null else Alignment(positions.size, positions.max() - positions.min(), tolerance)
            }
        for (a in alignments) if (a.spread > a.tolerance) violations.add("Label column misalignment ${a.spread} > ${a.tolerance}")
        val density = all.filterIsInstance<JPanel>().filter { it.javaClass.simpleName == "GoForm" }.mapNotNull { panel ->
            val rows = panel.components.filter { it.isShowing && it.height > 0 }
            if (rows.size < 2) null else Density(rows.size, rows.zipWithNext { a, b -> b.y - a.y - a.height }, (6 * scale).roundToInt())
        }
        for (row in density) if (row.gaps.any { kotlin.math.abs(it - row.expectedGap) > 1 })
            violations.add("GoForm row spacing ${row.gaps} does not match ${row.expectedGap}")
        return Snapshot(colors, alignments, density, skipped, violations)
    }
}
