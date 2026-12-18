package io.github.lampatorsherov.openide.tools.go

import com.mxgraph.model.mxCell
import com.mxgraph.swing.mxGraphComponent
import java.awt.Rectangle
import java.awt.image.BufferedImage
import javax.swing.JComponent

/** I39's small fixture must fit in full. An attached canvas and a correct
 * requirement model alone also pass when the editor only paints its grid. */
internal data class GoAcceptanceDiagram(
    val cells: Map<String, Rectangle>,
    val edge: Rectangle,
    val viewport: Rectangle,
    val scale: Double
) {
    companion object {
        /** EDT only. Translate graph-control coordinates into Robot screen coordinates. */
        fun inspect(panel: JComponent, expected: GoModuleGraph, required: GoGraphEdge): GoAcceptanceDiagram? {
            val canvas = GoAcceptanceGeometry.descendants(panel).filterIsInstance<mxGraphComponent>()
                .singleOrNull { it.isShowing && it.name == "Go Module Graph Canvas" } ?: return null
            val control = canvas.graphControl
            if (!control.isShowing) return null
            val origin = control.locationOnScreen
            val viewport = Rectangle(canvas.viewport.locationOnScreen, canvas.viewport.extentSize)
            val graph = canvas.graph
            val cells = linkedMapOf<String, Rectangle>()
            for (vertex in graph.getChildVertices(graph.defaultParent)) {
                val state = graph.view.getState(vertex) ?: return null
                val id = (vertex as mxCell).value as String
                val box = state.rectangle
                if (canvas.getCellAt(box.centerX.toInt(), box.centerY.toInt()) !== vertex) return null
                box.translate(origin.x, origin.y)
                if (!viewport.contains(box)) return null
                cells[id] = box
            }
            if (cells.keys != expected.nodes) return null
            val edges = graph.getChildEdges(graph.defaultParent)
            if (edges.size != expected.edges.size) return null
            val link = edges.singleOrNull {
                val from = graph.model.getTerminal(it, true) as? mxCell
                val to = graph.model.getTerminal(it, false) as? mxCell
                from?.value == required.from && to?.value == required.to
            } ?: return null
            val state = graph.view.getState(link) ?: return null
            // Sample the longest exposed segment of the required dependency.
            val segment = (1 until state.absolutePointCount).map { i ->
                val a = state.getAbsolutePoint(i - 1)
                val b = state.getAbsolutePoint(i)
                val x = origin.x + ((a.x + b.x) / 2).toInt()
                val y = origin.y + ((a.y + b.y) / 2).toInt()
                Math.hypot(a.x - b.x, a.y - b.y) to Rectangle(x - 3, y - 3, 7, 7)
            }.filter { (_, sample) -> viewport.contains(sample) && cells.values.none { it.intersects(sample) } }
                .maxByOrNull { it.first } ?: return null
            return GoAcceptanceDiagram(cells, segment.second, viewport, graph.view.scale)
        }
    }

    /** Count rows with visible text inside each box, ignoring outlines and
     * the lower contrast of the grid. A single dark pixel also survives
     * a zoom that leaves a module name only four pixels tall. */
    fun labelRows(image: BufferedImage): Map<String, Int> = cells.mapValues { (_, box) ->
        (box.y + 3 until box.y + box.height - 3).count { y ->
            contrast(image, box.x + 3, y, box.width - 6, 1) >= 50
        }
    }

    fun edgePainted(image: BufferedImage) = contrast(image, edge.x, edge.y, edge.width, edge.height) >= 30

    private fun contrast(image: BufferedImage, x: Int, y: Int, width: Int, height: Int): Int {
        var low = 255
        var high = 0
        for (row in y until y + height) for (column in x until x + width) {
            val rgb = image.getRGB(column - viewport.x, row - viewport.y)
            val light = ((rgb shr 16 and 255) + (rgb shr 8 and 255) * 2 + (rgb and 255)) / 4
            low = minOf(low, light)
            high = maxOf(high, light)
        }
        return high - low
    }
}
