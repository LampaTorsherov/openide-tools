package io.github.lampatorsherov.openide.tools.go

import java.awt.BorderLayout
import javax.swing.JComboBox
import javax.swing.JPanel
import javax.swing.JTextField

/** Two native controls, side-by-side when they fit and stacked otherwise.
 * Measure and lay out using the same width policy. The containing form owns
 * scrolling; no control is removed or recreated on resize. */
internal class GoAdaptivePair(private val first: javax.swing.JComponent, private val second: javax.swing.JComponent,
                              private val gap: () -> Int = { 6 }, private val minimumSecond: () -> Int = { 96 },
                              private val firstColumn: () -> Int = { 0 }, private val alwaysStack: () -> Boolean = { false }) : JPanel() {
    private fun firstWidth() = maxOf(first.preferredSize.width, firstColumn())
    private fun stacked(available: Int) = alwaysStack() || available < firstWidth() + gap() + maxOf(minimumSecond(), second.minimumSize.width)
    init {
        isOpaque = false
        layout = object : java.awt.LayoutManager {
            override fun addLayoutComponent(name: String?, comp: java.awt.Component?) = Unit
            override fun removeLayoutComponent(comp: java.awt.Component?) = Unit
            override fun preferredLayoutSize(parent: java.awt.Container): java.awt.Dimension {
                val a = first.preferredSize; val b = second.preferredSize
                if (!second.isVisible) return a
                if (!first.isVisible) return b
                val natural = firstWidth() + gap() + b.width
                val available = width.takeIf { it > 0 } ?: natural
                return if (stacked(available)) java.awt.Dimension(maxOf(a.width, b.width), a.height + gap() + b.height)
                    else java.awt.Dimension(natural, maxOf(a.height, b.height))
            }
            override fun minimumLayoutSize(parent: java.awt.Container): java.awt.Dimension {
                val a = first.minimumSize; val b = second.minimumSize
                if (!second.isVisible) return a
                if (!first.isVisible) return b
                return java.awt.Dimension(maxOf(a.width, b.width, minimumSecond()), preferredLayoutSize(parent).height)
            }
            override fun layoutContainer(parent: java.awt.Container) {
                val available = parent.width.coerceAtLeast(0)
                if (!second.isVisible) { first.setBounds(0, 0, available, first.preferredSize.height); return }
                if (!first.isVisible) { second.setBounds(0, 0, available, second.preferredSize.height); return }
                val a = first.preferredSize.height; val b = second.preferredSize.height
                if (stacked(available)) {
                    first.setBounds(0, 0, available, a)
                    second.setBounds(0, a + gap(), available, b)
                } else {
                    val left = firstWidth()
                    first.setBounds(0, 0, left, a)
                    second.setBounds(left + gap(), 0, (available - left - gap()).coerceAtLeast(0), b)
                }
            }
        }
        add(first); add(second)
        addComponentListener(object : java.awt.event.ComponentAdapter() {
            private var lastWidth = -1
            override fun componentResized(e: java.awt.event.ComponentEvent) {
                if (width != lastWidth) { lastWidth = width; revalidate() }
            }
        })
    }
}

/** Keep the selector non-editable: the target Swing LAF can have a null UI
 * editor during pack/layout of editable combos. A separate native text field
 * preserves arbitrary values without relying on ComboBoxEditor state. */
internal class GoTypedEnvironmentField(private val key: String, suggestions: List<String> = emptyList(),
                                       selectSuggestions: Boolean = false) : JPanel(BorderLayout(6, 0)) {
    private var originalKey = key
    private val choices = if (selectSuggestions) suggestions.distinct() else emptyList()
    private val mode = JComboBox(arrayOf("Inherit", "Value", "Unset"))
    private val preset = JComboBox((choices + "Custom…").toTypedArray())
    private val value = JTextField(20).apply {
        if (suggestions.isNotEmpty()) toolTipText = "Examples: ${suggestions.joinToString(", ")}"
        accessibleContext.accessibleName = "$key value"
    }
    init {
        mode.accessibleContext.accessibleName = "$key input mode"
        preset.accessibleContext.accessibleName = "$key preset"
        val input: javax.swing.JComponent = if (choices.isEmpty()) value else GoAdaptivePair(preset, value)
        add(GoAdaptivePair(mode, input), BorderLayout.CENTER)
        preset.selectedIndex = choices.size
        mode.addActionListener { updateControls() }
        preset.addActionListener { updateControls() }
        updateControls()
    }
    private fun updateControls() {
        preset.isEnabled = mode.selectedIndex == 1
        value.isVisible = choices.isEmpty() || preset.selectedIndex == choices.size
        value.isEnabled = mode.selectedIndex == 1 && value.isVisible
        revalidate(); repaint()
    }
    fun reset(env: Map<String, String?>) {
        val entry = env.entries.firstOrNull { GoHost.current().key(it.key) == key }
        originalKey = entry?.key ?: key
        mode.selectedIndex = if (entry == null) 0 else if (entry.value == null) 2 else 1
        value.text = entry?.value.orEmpty()
        preset.selectedIndex = choices.indexOf(entry?.value).takeIf { it >= 0 } ?: choices.size
        updateControls()
    }
    fun read(): Map<String, String?> = when (mode.selectedIndex) {
        0 -> emptyMap()
        2 -> mapOf(originalKey to null)
        else -> mapOf(originalKey to (choices.getOrNull(preset.selectedIndex) ?: value.text))
    }
}

internal const val GO_TOOLCHAIN_HELP = "Inherit lower layer, reset to Go default, or select a Go toolchain policy. Use Custom for a version or other explicit policy."
internal class GoToolchainField : JPanel(BorderLayout(6, 0)) {
    private val policies = listOf("", "inherit", "local", "auto", "path")
    private val mode = JComboBox(arrayOf("Inherit lower layer", "Go default", "local", "auto", "path", "Custom…"))
    private val custom = JTextField(16).apply {
        toolTipText = "For example: go1.27.5+auto"
        accessibleContext.accessibleName = "Custom Go toolchain policy"
    }
    init {
        toolTipText = GO_TOOLCHAIN_HELP
        mode.toolTipText = GO_TOOLCHAIN_HELP
        mode.accessibleContext.accessibleName = "Go toolchain policy"
        add(GoAdaptivePair(mode, custom), BorderLayout.CENTER)
        mode.addActionListener { updateCustom() }
        updateCustom()
    }
    private fun updateCustom() {
        val active = mode.selectedIndex == policies.size
        custom.isEnabled = active
        custom.isVisible = active
        revalidate()
        repaint()
    }
    fun onChanged(callback: () -> Unit) {
        mode.addActionListener { callback() }
        custom.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = callback()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = callback()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = callback()
        })
    }
    var text: String
        get() = policies.getOrNull(mode.selectedIndex) ?: custom.text.trim().also {
            require(it.isNotBlank() && (it == "inherit" || goToolchainPolicyValid(it))) { "Enter a valid custom Go toolchain policy" }
        }
        set(value) {
            val index = policies.indexOf(value)
            custom.text = if (index < 0) value else ""
            mode.selectedIndex = if (index < 0) policies.size else index
            updateCustom()
        }
}
