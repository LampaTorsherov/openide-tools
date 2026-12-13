package io.github.lampatorsherov.openide.tools.go

import java.awt.Dimension
import javax.swing.*

/** Tests the assertion engine itself on real Swing windows (not a mock IDE). */
object GoAcceptanceGeometryChecks {
    @JvmStatic fun main(args: Array<String>) {
        SwingUtilities.invokeAndWait {
            val window = JFrame("Geometry assertion self-test")
            try {
                val clipped = JPanel(null).apply { add(JButton("Clipped").apply { setBounds(250, 20, 120, 32) }) }
                window.contentPane = clipped
                window.setSize(300, 240); window.isVisible = true; window.validate()
                check(GoAcceptanceGeometry.inspect(clipped).violations.any { "Clipped" in it }) { "Ordinary clipping was missed" }
                val content = JPanel(null).apply {
                    preferredSize = Dimension(600, 400)
                    add(JButton("Reachable").apply { setBounds(480, 300, 100, 32) })
                }
                val pane = JScrollPane(content)
                window.contentPane = pane; window.validate()
                check(GoAcceptanceGeometry.inspect(pane).violations.none { "Reachable" in it }) { "Scrollable control was reported as clipped" }
                pane.horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
                window.validate()
                check(GoAcceptanceGeometry.inspect(pane).violations.any { "Reachable" in it && "horizontal" in it }) { "Disabled horizontal scrolling was missed" }
                val empty = JPanel(null).apply { add(JButton("Empty").apply { setBounds(0, 0, 0, 20) }) }
                window.contentPane = empty; window.validate()
                check(GoAcceptanceGeometry.inspect(empty).violations.any { "Empty" in it && "no usable area" in it })
            } finally { window.dispose() }
        }
        println("Go acceptance geometry self-check PASS")
    }
}
