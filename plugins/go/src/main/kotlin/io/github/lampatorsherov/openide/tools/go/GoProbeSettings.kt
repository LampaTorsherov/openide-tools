package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonParser
import com.google.gson.JsonElement
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.Messages
import com.intellij.platform.lsp.api.LspClientManager
import java.awt.BorderLayout
import java.awt.GridLayout
import javax.swing.*

internal object ProbeSettings {
    private const val PREFIX = "openide.tools.go.probe."
    fun get(key: String) = PropertiesComponent.getInstance().getValue(PREFIX + key).orEmpty()
    fun enabled(key: String) = get(key).ifBlank { "true" } == "true"
    fun put(key: String, value: String) = PropertiesComponent.getInstance().setValue(PREFIX + key, value)
    fun projectGet(project: Project, key: String) = PropertiesComponent.getInstance(project).getValue(PREFIX + key).orEmpty()
    fun projectPut(project: Project, key: String, value: String) = PropertiesComponent.getInstance(project).setValue(PREFIX + key, value)
    val hintKeys = listOf("assignVariableTypes", "compositeLiteralFields", "compositeLiteralTypes", "constantValues",
        "functionTypeParameters", "ignoredError", "parameterNames", "rangeVariableTypes")
    fun hintEnabled(key: String): Boolean = get("hint.$key").ifBlank {
        if (key == "parameterNames" || key == "assignVariableTypes") enabled("hints").toString() else "false"
    } == "true"
    @Suppress("UNCHECKED_CAST")
    fun parseObject(value: String): Map<String, Any> {
        if (value.isBlank()) return emptyMap()
        val json = JsonParser.parseString(value)
        require(json.isJsonObject) { "Expected a JSON object" }
        fun decode(v: JsonElement): Any = when {
            v.isJsonObject -> v.asJsonObject.entrySet().associate { it.key to decode(it.value) }
            v.isJsonArray -> v.asJsonArray.map(::decode)
            v.isJsonPrimitive -> v.asJsonPrimitive.let { if (it.isBoolean) it.asBoolean else if (it.isNumber) it.asBigDecimal else it.asString }
            else -> throw IllegalArgumentException("Null settings are not supported; omit the key to inherit")
        }
        return decode(json) as Map<String, Any>
    }
    fun configuration(project: Project? = null): Map<String, Any> {
        val base = linkedMapOf<String, Any>(
            "gofumpt" to enabled("gofumpt"), "semanticTokens" to enabled("semanticTokens"),
            "hints" to hintKeys.associateWith(::hintEnabled), "local" to get("local"),
            "vulncheck" to "Off", "linksInHover" to false, "importShortcut" to "Definition",
            "codelenses" to mapOf("upgrade_dependency" to false, "run_govulncheck" to false, "vulncheck" to false))
        // Advanced parameters are explicit user settings. Deep-merge map values to preserve unrelated defaults.
        fun merge(into: MutableMap<String, Any>, other: Map<String, Any>) {
            other.forEach { (key, value) ->
                val existing = into[key]
                if (existing is Map<*, *> && value is Map<*, *>) {
                    val nested = (existing as Map<String, Any>).toMutableMap()
                    merge(nested, value as Map<String, Any>); into[key] = nested
                } else into[key] = value
            }
        }
        merge(base, runCatching { parseObject(get("advanced")) }.getOrDefault(emptyMap()))
        if (project != null) merge(base, runCatching { parseObject(projectGet(project, "advanced")) }.getOrDefault(emptyMap()))
        return base
    }
}

class GoProbeConfigurable : Configurable {
    private val go = JTextField(45)
    private val gopls = JTextField(45)
    private val dlv = JTextField(45)
    private val local = JTextField(45)
    private val strict = JCheckBox("gofumpt")
    private val tokens = JCheckBox("Semantic highlighting")
    private val markers = JCheckBox("Interface implementation gutter markers")
    private val vision = JCheckBox("Usages Code Vision (bounded background requests)")
    private val hints = ProbeSettings.hintKeys.associateWith { JCheckBox(it) }
    private val advanced = JTextArea(8, 50)
    override fun getDisplayName() = "Go"
    override fun createComponent(): JComponent = JPanel(BorderLayout(0, 8)).apply {
        val fields = JPanel(GridLayout(0, 1, 0, 4))
        fun field(label: String, input: JTextField) { fields.add(JLabel(label)); fields.add(input) }
        field("Go executable (blank: autodetect)", go)
        field("gopls executable (blank: autodetect)", gopls)
        field("Delve executable (blank: autodetect)", dlv)
        fields.add(JButton("Detect installed tools (saved paths)").apply { addActionListener {
            ApplicationManager.getApplication().executeOnPooledThread {
                GoToolchain.clear()
                val text = "${GoToolchain.describe("Go", GoToolchain.go())}\n${GoToolchain.describe("gopls", GoToolchain.gopls())}\n${GoToolchain.describe("Delve", GoToolchain.delve())}\n\nInstall missing tools yourself:\ngo install golang.org/x/tools/gopls@latest\ngo install github.com/go-delve/delve/cmd/dlv@latest"
                ApplicationManager.getApplication().invokeLater { Messages.showInfoMessage(text, "Go Toolchain") }
            }
        } })
        fields.add(strict); field("Local import prefixes", local); fields.add(tokens); fields.add(markers); fields.add(vision)
        hints.values.forEach(fields::add)
        fields.add(JLabel("Changes restart the existing gopls session. No tools are installed automatically."))
        val bottom = JPanel(BorderLayout()).apply {
            add(JLabel("Advanced gopls settings (JSON; explicit overrides)"), BorderLayout.NORTH)
            add(JScrollPane(advanced), BorderLayout.CENTER)
        }
        add(JScrollPane(JPanel(BorderLayout(0, 8)).apply { add(fields, BorderLayout.NORTH); add(bottom, BorderLayout.CENTER) }), BorderLayout.CENTER)
        reset()
    }
    override fun isModified() = go.text.trim() != ProbeSettings.get("go") || gopls.text.trim() != configuredGopls().orEmpty() ||
        dlv.text.trim() != ProbeSettings.get("dlv") || local.text.trim() != ProbeSettings.get("local") ||
        strict.isSelected != ProbeSettings.enabled("gofumpt") || tokens.isSelected != ProbeSettings.enabled("semanticTokens") ||
        markers.isSelected != ProbeSettings.enabled("markers") || vision.isSelected != ProbeSettings.enabled("vision") ||
        hints.any { (key, box) -> box.isSelected != ProbeSettings.hintEnabled(key) } || advanced.text.trim() != ProbeSettings.get("advanced")
    override fun reset() {
        go.text = ProbeSettings.get("go"); gopls.text = configuredGopls().orEmpty(); dlv.text = ProbeSettings.get("dlv")
        local.text = ProbeSettings.get("local"); strict.isSelected = ProbeSettings.enabled("gofumpt")
        tokens.isSelected = ProbeSettings.enabled("semanticTokens"); markers.isSelected = ProbeSettings.enabled("markers")
        vision.isSelected = ProbeSettings.enabled("vision"); hints.forEach { (key, box) -> box.isSelected = ProbeSettings.hintEnabled(key) }
        advanced.text = ProbeSettings.get("advanced")
    }
    override fun apply() {
        try { ProbeSettings.parseObject(advanced.text) } catch (e: Exception) { throw ConfigurationException("Invalid gopls JSON: ${e.message}") }
        for (field in listOf(go, gopls, dlv)) if (field.text.isNotBlank() && !validLocalToolPath(field.text.trim()))
            throw ConfigurationException("Tool paths must be absolute local paths")
        ProbeSettings.put("go", go.text.trim()); setConfiguredGopls(gopls.text.trim()); ProbeSettings.put("dlv", dlv.text.trim())
        ProbeSettings.put("local", local.text.trim()); ProbeSettings.put("gofumpt", strict.isSelected.toString())
        ProbeSettings.put("semanticTokens", tokens.isSelected.toString()); ProbeSettings.put("markers", markers.isSelected.toString())
        ProbeSettings.put("vision", vision.isSelected.toString()); hints.forEach { (key, box) -> ProbeSettings.put("hint.$key", box.isSelected.toString()) }
        ProbeSettings.put("advanced", advanced.text.trim()); GoToolchain.clear()
        ProjectManager.getInstance().openProjects.forEach { if (!it.isDisposed) LspClientManager.getInstance(it).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java) }
    }
    override fun disposeUIResources() = Unit
}

class GoProjectConfigurable(private val project: Project) : Configurable {
    private val json = JTextArea(12, 50)
    override fun getDisplayName() = "Project gopls"
    override fun createComponent(): JComponent = JPanel(BorderLayout(0, 6)).apply {
        add(JLabel("Project-local gopls JSON: env, buildFlags, analyses, workspace and other settings"), BorderLayout.NORTH)
        add(JScrollPane(json), BorderLayout.CENTER); reset()
    }
    override fun isModified() = json.text.trim() != ProbeSettings.projectGet(project, "advanced")
    override fun reset() { json.text = ProbeSettings.projectGet(project, "advanced") }
    override fun apply() {
        try { ProbeSettings.parseObject(json.text) } catch (e: Exception) { throw ConfigurationException("Invalid gopls JSON: ${e.message}") }
        ProbeSettings.projectPut(project, "advanced", json.text.trim())
        LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java)
    }
}
