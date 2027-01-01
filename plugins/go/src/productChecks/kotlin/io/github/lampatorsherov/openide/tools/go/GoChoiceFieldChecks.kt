package io.github.lampatorsherov.openide.tools.go

import java.awt.Component
import java.awt.Container
import javax.swing.JComboBox
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.SwingUtilities

/** Tests the actual shared Swing fields without loading the IDE. Native
 * Darcula/Light dialog opening remains a separate runtime acceptance check. */
object GoChoiceFieldChecks {
    private fun wizardSdk() {
        val longPath = "/SDK with spaces/" + "длинный путь/".repeat(10) + "bin/go"
        val selector = JComboBox(arrayOf("Inherit application default", longPath)).apply {
            prototypeDisplayValue = "Go SDK 1.27.5 (configured)"
        }
        val buttons = listOf(javax.swing.JButton("Add SDK…"), javax.swing.JButton("Detect…"))
        val actions = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 2)).apply { buttons.forEach { add(it) } }
        // Native 263 can give the selector a smaller minimum than preferred.
        selector.minimumSize = java.awt.Dimension(100, selector.preferredSize.height)
        val row = GoValueAction(selector, actions)
        val wizard = GoWizardCell(JPanel(java.awt.BorderLayout()).apply { add(row) })
        val compact = wizard.preferredSize
        val inline = row.preferredSize
        check(compact.width < inline.width && compact.height > inline.height)
        for (choice in 0..1) {
            selector.selectedIndex = choice
            for (width in listOf(compact.width, inline.width - 1, inline.width + 50, compact.width)) {
                wizard.setSize(width, wizard.height)
                wizard.setSize(width, wizard.preferredSize.height)
                wizard.doLayout()
                row.parent.doLayout()
                row.doLayout()
                actions.doLayout()
                check(selector.selectedIndex == choice && selector.width >= selector.minimumSize.width)
                check(selector.width >= minOf(width, selector.preferredSize.width))
                check(if (width < inline.width) actions.y >= selector.y + selector.height
                    else actions.x >= selector.x + selector.width)
                for (button in buttons) {
                    val bounds = SwingUtilities.convertRectangle(actions, button.bounds, wizard)
                    check(button.size == button.preferredSize && actions.bounds.size == actions.preferredSize)
                    check(java.awt.Rectangle(wizard.size).contains(bounds) && java.awt.Rectangle(actions.size).contains(button.bounds))
                }
                check(wizard.preferredSize.width == compact.width && row.preferredSize == inline)
            }
        }
        // A wide grid in a narrow wizard. Scrolling must not change wrapping.
        val grid = JPanel(null).apply { setSize(876, 400) }
        val viewport = javax.swing.JViewport().apply { view = grid }
        val content = object : JPanel(), GoWidthAware {
            override fun preferredAtWidth(width: Int) = java.awt.Dimension(width, if (width < 336) 204 else 140)
        }
        val cell = GoWizardCell(content, { it * 2 }) { 298 }
        grid.add(cell)
        cell.setBounds(232, 0, 604, 140)
        fun checkWidth(extent: Int, expected: Int, expectedHeight: Int) {
            viewport.setSize(extent, 300)
            cell.setSize(604, cell.preferredSize.height)
            cell.doLayout()
            check(content.width == expected && content.height == expectedHeight)
        }
        checkWidth(557, 313, 204)
        viewport.viewPosition = java.awt.Point(40, 0)
        checkWidth(557, 313, 204)
        checkWidth(490, 298, 204)
        checkWidth(876, 604, 140)
        checkWidth(557, 313, 204)
        val message = javax.swing.JTextArea()
        val feedback = GoWizardCell(message, { it * 2 })
        grid.add(feedback)
        feedback.setBounds(40, 0, 796, 34)
        feedback.doLayout()
        check(message.width == 505)
        // A selected SDK can leave room for both buttons but not the gap.
        // Match the native panel's measured lines against real FlowLayout.
        val group = object : JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 4)), GoWidthAware {
            override fun preferredAtWidth(width: Int) =
                if (width < 336) java.awt.Dimension(172, 132) else java.awt.Dimension(336, 68)
        }
        val sdkActions = listOf("Add SDK…", "Detect…").map { label ->
            javax.swing.JButton(label).apply { preferredSize = java.awt.Dimension(156, 60) }.also { group.add(it) }
        }
        val sdk = GoValueAction(selector, group, { it * 2 }) { group.preferredAtWidth(336) }
        for (width in listOf(313, 334, 335, 336, 334)) {
            sdk.size = sdk.preferredAtWidth(width)
            sdk.doLayout()
            group.doLayout()
            val (addSdk, detect) = sdkActions
            check((detect.y > addSdk.y) == (width < 336))
            check(group.height == group.preferredAtWidth(width).height)
            check(sdkActions.all { it.size == it.preferredSize && java.awt.Rectangle(group.size).contains(it.bounds) })
            check(group.x + group.width <= width && group.y + group.height <= sdk.height)
        }
        println("B4.1 wizard SDK controls narrow wide narrow PASS")
    }

    @JvmStatic fun main(args: Array<String>) {
        SwingUtilities.invokeAndWait {
            wizardSdk()
            val policy = GoToolchainField()
            val env = GoTypedEnvironmentField("GOWORK", listOf("auto", "off"))
            val panel = JPanel(java.awt.GridBagLayout()).apply { add(policy); add(env) }
            fun children(root: Component): Sequence<Component> = sequence {
                yield(root)
                if (root is Container) for (child in root.components) yieldAll(children(child))
            }
            fun layout() {
                val size = panel.preferredSize
                check(size.width > 0 && size.height > 0)
                panel.size = size
                children(panel).filterIsInstance<Container>().forEach { it.doLayout() }
                check(children(panel).filterIsInstance<JComboBox<*>>().none { it.isEditable })
            }
            for (value in listOf("", "inherit", "local", "auto", "path", "go1.27.5+auto", "go1.28rc1")) {
                policy.text = value
                layout()
                check(policy.text == value)
            }
            val policyMode = children(policy).filterIsInstance<JComboBox<*>>().single()
            val custom = children(policy).filterIsInstance<JTextField>().single()
            policyMode.selectedIndex = policyMode.itemCount - 1
            check(custom.isVisible && custom.isEnabled)
            custom.text = "go1.27.5+path"
            layout()
            check(policy.text == "go1.27.5+path")
            policyMode.selectedIndex = 0
            check(policy.text == "" && !custom.isVisible && !custom.isEnabled)
            val edits = listOf(emptyMap(), mapOf("GOWORK" to null), mapOf("GOWORK" to ""),
                mapOf("GOWORK" to "off"), mapOf("GOWORK" to "  path with spaces  "))
            for (edit in edits) {
                env.reset(edit)
                layout()
                check(env.read() == edit)
            }
            val envMode = children(env).filterIsInstance<JComboBox<*>>().single()
            val value = children(env).filterIsInstance<JTextField>().single()
            envMode.selectedIndex = 1
            value.text = ""
            check(value.isEnabled && env.read() == mapOf("GOWORK" to ""))
            envMode.selectedIndex = 2
            check(!value.isEnabled && env.read() == mapOf("GOWORK" to null))
            envMode.selectedIndex = 1
            check(value.isVisible && value.isEnabled && value.text.isEmpty())
            value.text = "draft retained"
            envMode.selectedIndex = 0
            check(env.read().isEmpty() && !value.isVisible && !value.isEnabled)
            envMode.selectedIndex = 1
            check(env.read() == mapOf("GOWORK" to "draft retained"))
            envMode.selectedIndex = 2
            check(!value.isVisible)
            envMode.selectedIndex = 1
            check(value.text == "draft retained")
            layout()
            val target = GoTypedEnvironmentField("GOARCH", listOf("amd64", "arm64"), true)
            panel.add(target)
            for (edit in listOf(emptyMap(), mapOf("GOARCH" to null), mapOf("GOARCH" to ""),
                mapOf("GOARCH" to "amd64"), mapOf("GOARCH" to "future-arch"))) {
                target.reset(edit); layout(); check(target.read() == edit)
            }
            val first = javax.swing.JLabel("A long enough label")
            val second = JTextField("value", 10)
            val pair = GoAdaptivePair(first, second)
            val wide = pair.preferredAtWidth(600)
            pair.setSize(wide); pair.doLayout()
            val narrow = pair.preferredAtWidth(100)
            check(narrow.height > wide.height)
            pair.setSize(narrow); pair.doLayout()
            check(second.y + second.height <= narrow.height)
            check(pair.preferredAtWidth(600) == wide)
            val action = javax.swing.JButton("Choose…")
            val editor = JTextField("fixture", 24)
            val compact = GoValueAction(editor, action)
            for (width in listOf(540, 150, 540)) {
                compact.size = compact.preferredAtWidth(width); compact.doLayout()
                check(action.width == action.preferredSize.width)
                check(action.x + action.width <= width)
                check(action.y + action.height <= compact.height)
                check(if (width == 150) action.y >= editor.y + editor.height else action.x >= editor.x + editor.width)
            }
            // Measure actual composed fields at narrow and wide sizes, including
            // a LAF/font update. No assertion on platform-specific pixel widths.
            policy.text = "go1.27.5+path"
            target.reset(mapOf("GOARCH" to "future-arch"))
            val originalLaf = javax.swing.UIManager.getLookAndFeel()
            try {
                for (laf in javax.swing.UIManager.getInstalledLookAndFeels().filter { it.name in setOf("Metal", "Nimbus") }) {
                    javax.swing.UIManager.setLookAndFeel(laf.className)
                    // An inherited value is readable information, not a disabled
                    // control. In particular Islands Dark's disabled color is faint.
                    javax.swing.SwingUtilities.updateComponentTreeUI(env)
                    env.reset(emptyMap())
                    val preview = children(env).filterIsInstance<javax.swing.JLabel>().single { it.text == "Go default (not observed)" }
                    check(preview.foreground.rgb == javax.swing.UIManager.getColor("Label.foreground").rgb)
                    for (field in listOf(policy, target)) {
                        javax.swing.SwingUtilities.updateComponentTreeUI(field)
                        for (width in listOf(200, 280, 540, 200)) {
                            field.setSize(width, 1000)
                            repeat(3) { children(field).filterIsInstance<Container>().forEach { it.doLayout() } }
                            val editors = children(field).filter { it.isVisible && (it is JComboBox<*> || it is JTextField) }.toList()
                            check(editors.all { it.width > 0 && it.height > 0 })
                            editors.forEach { child ->
                                val bounds = javax.swing.SwingUtilities.convertRectangle(child.parent, child.bounds, field)
                                check(bounds.x >= 0 && bounds.x + bounds.width <= width)
                                check(bounds.y >= 0 && bounds.y + bounds.height <= field.preferredSize.height)
                            }
                            check(editors.filterIsInstance<JTextField>().all { it.width >= 96 })
                        }
                    }
                }
            } finally { javax.swing.UIManager.setLookAndFeel(originalLaf) }
        }
        println("Go choice field checks PASS")
    }
}
