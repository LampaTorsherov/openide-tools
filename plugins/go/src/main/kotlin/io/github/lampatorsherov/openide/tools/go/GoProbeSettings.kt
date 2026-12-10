package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.options.Configurable
import javax.swing.*
import java.awt.GridLayout

/** Temporary settings page; no tool installation, project scanning or network I/O. */
internal object ProbeSettings {
    private const val PREFIX = "openide.tools.go.probe."
    fun get(key: String) = PropertiesComponent.getInstance().getValue(PREFIX + key).orEmpty()
    // This is an engineering build: exercise the opt-in editor features on
    // a fresh profile without depending on the tester visiting Settings.
    // Preserve explicit false values; product defaults are decided separately.
    fun enabled(key: String) = get(key).ifBlank { "true" } == "true"
    fun put(key: String, value: String) = PropertiesComponent.getInstance().setValue(PREFIX + key, value)
    fun configuration(): Map<String, Any> = mapOf(
        "gofumpt" to enabled("gofumpt"),
        "semanticTokens" to enabled("semanticTokens"),
        "hints" to mapOf("parameterNames" to enabled("hints"), "assignVariableTypes" to enabled("hints")),
        "vulncheck" to "Off",
        "linksInHover" to false,
        "importShortcut" to "Definition",
        "codelenses" to mapOf("upgrade_dependency" to false, "run_govulncheck" to false)
    )
}

class GoProbeConfigurable : Configurable {
    private val go = JTextField(40)
    private val dlv = JTextField(40)
    private val strict = JCheckBox("gofumpt")
    private val hints = JCheckBox("Parameter and variable type hints")
    private val tokens = JCheckBox("Semantic tokens (experimental)")
    override fun getDisplayName() = "Go Tools Probe"
    override fun createComponent(): JComponent = JPanel(GridLayout(0, 1, 0, 5)).apply {
        add(JLabel("Go executable (blank: autodetect for tool probe)")); add(go)
        add(JLabel("Delve executable (blank: autodetect for tool probe)")); add(dlv)
        add(strict); add(hints); add(tokens)
        add(JLabel("Apply, then restart OpenIDE to test gopls settings."))
        add(JLabel("Engineering defaults: all three editor options enabled unless explicitly disabled."))
        add(JLabel("gopls path: Tools > Go Tools: Configure gopls (unchanged)."))
        reset()
    }
    override fun isModified() = go.text.trim() != ProbeSettings.get("go") ||
        dlv.text.trim() != ProbeSettings.get("dlv") || strict.isSelected != ProbeSettings.enabled("gofumpt") ||
        hints.isSelected != ProbeSettings.enabled("hints") || tokens.isSelected != ProbeSettings.enabled("semanticTokens")
    override fun reset() {
        go.text = ProbeSettings.get("go"); dlv.text = ProbeSettings.get("dlv")
        strict.isSelected = ProbeSettings.enabled("gofumpt")
        hints.isSelected = ProbeSettings.enabled("hints")
        tokens.isSelected = ProbeSettings.enabled("semanticTokens")
    }
    override fun apply() {
        ProbeSettings.put("go", go.text.trim()); ProbeSettings.put("dlv", dlv.text.trim())
        ProbeSettings.put("gofumpt", strict.isSelected.toString())
        ProbeSettings.put("hints", hints.isSelected.toString()); ProbeSettings.put("semanticTokens", tokens.isSelected.toString())
    }
    override fun disposeUIResources() = Unit
}
