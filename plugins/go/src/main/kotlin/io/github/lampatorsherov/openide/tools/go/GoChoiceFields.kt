package io.github.lampatorsherov.openide.tools.go

import java.awt.BorderLayout
import javax.swing.JComboBox
import javax.swing.JPanel
import javax.swing.JTextField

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
        add(mode, BorderLayout.WEST)
        add(JPanel(BorderLayout(6, 0)).apply {
            if (choices.isNotEmpty()) add(preset, BorderLayout.WEST)
            add(value, BorderLayout.CENTER)
        }, BorderLayout.CENTER)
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
        add(mode, BorderLayout.WEST); add(custom, BorderLayout.CENTER)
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
