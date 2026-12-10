package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonParser
import com.google.gson.JsonElement
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.platform.lsp.api.LspClientManager
import java.awt.BorderLayout
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBScrollPane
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
    private val go = JBTextField(40)
    private val gopls = JBTextField(40)
    private val dlv = JBTextField(40)
    private val local = JBTextField(40)
    private val strict = JBCheckBox("Use stricter gofumpt formatting")
    private val tokens = JBCheckBox("Semantic highlighting")
    private val markers = JBCheckBox("Interface implementation gutter markers")
    private val hintDescriptions = linkedMapOf(
        "assignVariableTypes" to ("Inferred variable types" to "Show inferred types of variables declared with :=."),
        "compositeLiteralFields" to ("Composite literal fields" to "Show field names in unkeyed composite literals."),
        "compositeLiteralTypes" to ("Composite literal types" to "Show types omitted from nested composite literals."),
        "constantValues" to ("Constant values" to "Show evaluated constant values."),
        "functionTypeParameters" to ("Generic type arguments" to "Show inferred function type arguments."),
        "ignoredError" to ("Ignored errors" to "Show hints for ignored error results."),
        "parameterNames" to ("Parameter names" to "Show parameter names at call sites."),
        "rangeVariableTypes" to ("Range variable types" to "Show inferred types of range variables.")
    )
    private val hints = ProbeSettings.hintKeys.associateWith { key -> JBCheckBox(hintDescriptions.getValue(key).first).apply { toolTipText = hintDescriptions.getValue(key).second } }
    private val advanced = JBTextArea(8, 40)
    private val status = JLabel(" ")
    private var generation = 0
    override fun getDisplayName() = "Go"
    override fun createComponent(): JComponent = GoForm().apply {
        full(JLabel("Toolchain"))
        field("Go executable", executablePicker(go))
        field("gopls executable", executablePicker(gopls))
        field("Delve executable", executablePicker(dlv))
        full(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0)).apply {
            add(JButton("Detect missing tools").apply { addActionListener { detect(true) } })
            add(JButton("Installation help").apply { addActionListener { installationHelp() } })
        })
        full(status)
        full(JSeparator()); full(JLabel("Editor and formatting"))
        full(withGoHelp(strict, "Use gopls's gofumpt formatter instead of standard gofmt."))
        field("Local import prefixes", local, "Comma-separated import prefixes grouped separately by organize imports.")
        full(withGoHelp(tokens, "Use semantic token classifications returned by gopls."))
        full(JSeparator()); full(JLabel("Gutter navigation"))
        full(withGoHelp(markers, "Show Go interface and method relationships, independently of usage counts and inlay hints."))
        full(JSeparator()); full(JLabel("Code Vision"))
        full(JLabel("Configure Go usages and implementations in Editor > Inlay Hints > Code Vision."))
        full(JSeparator()); full(JLabel("Inlay hints"))
        hints.forEach { (key, box) -> full(withGoHelp(box, hintDescriptions.getValue(key).second)) }
        full(JSeparator()); full(JLabel("Advanced gopls settings (JSON)"))
        full(JBScrollPane(advanced)); full(JLabel("Explicit JSON overrides the controls above. Apply restarts gopls, not the IDE."))
        finish(); reset()
    }
    private fun detect(explicit: Boolean) {
        val ticket = ++generation
        val fields = listOf(go, gopls, dlv)
        val initial = fields.map { it.text.trim() }
        if (explicit) status.text = "Detecting…"
        ApplicationManager.getApplication().executeOnPooledThread {
            if (explicit) GoToolchain.clear()
            val names = listOf("go", "gopls", "dlv")
            val found = names.mapIndexed { i, name -> GoToolchain.resolve(name, initial[i]) }
            ApplicationManager.getApplication().invokeLater {
                if (ticket == generation) {
                    fields.forEachIndexed { i, field -> if (field.text.trim() == initial[i] && initial[i].isBlank()) found[i]?.let { field.text = it } }
                    status.text = if (found.all { it != null }) "All tools detected" else "Missing or invalid: " + names.filterIndexed { i, _ -> found[i] == null }.joinToString(", ")
                }
            }
        }
    }
    override fun isModified() = go.text.trim() != ProbeSettings.get("go") || gopls.text.trim() != configuredGopls().orEmpty() ||
        dlv.text.trim() != ProbeSettings.get("dlv") || local.text.trim() != ProbeSettings.get("local") ||
        strict.isSelected != ProbeSettings.enabled("gofumpt") || tokens.isSelected != ProbeSettings.enabled("semanticTokens") ||
        markers.isSelected != ProbeSettings.enabled("markers") ||
        hints.any { (key, box) -> box.isSelected != ProbeSettings.hintEnabled(key) } || advanced.text.trim() != ProbeSettings.get("advanced")
    override fun reset() {
        go.text = ProbeSettings.get("go"); gopls.text = configuredGopls().orEmpty(); dlv.text = ProbeSettings.get("dlv")
        local.text = ProbeSettings.get("local"); strict.isSelected = ProbeSettings.enabled("gofumpt")
        tokens.isSelected = ProbeSettings.enabled("semanticTokens"); markers.isSelected = ProbeSettings.enabled("markers")
        hints.forEach { (key, box) -> box.isSelected = ProbeSettings.hintEnabled(key) }
        advanced.text = ProbeSettings.get("advanced"); detect(false)
    }
    override fun apply() {
        try { ProbeSettings.parseObject(advanced.text) } catch (e: Exception) { throw ConfigurationException("Invalid gopls JSON: ${e.message}") }
        for (field in listOf(go, gopls, dlv)) if (field.text.isNotBlank() && !validLocalToolPath(field.text.trim()))
            throw ConfigurationException("Tool paths must be absolute local paths")
        val oldPaths = listOf(ProbeSettings.get("go"), configuredGopls().orEmpty(), ProbeSettings.get("dlv"))
        val oldConfig = ProbeSettings.configuration()
        val oldMarkers = ProbeSettings.enabled("markers")
        ProbeSettings.put("go", go.text.trim()); setConfiguredGopls(gopls.text.trim()); ProbeSettings.put("dlv", dlv.text.trim())
        ProbeSettings.put("local", local.text.trim()); ProbeSettings.put("gofumpt", strict.isSelected.toString())
        ProbeSettings.put("semanticTokens", tokens.isSelected.toString()); ProbeSettings.put("markers", markers.isSelected.toString())
        hints.forEach { (key, box) -> ProbeSettings.put("hint.$key", box.isSelected.toString()) }
        ProbeSettings.put("advanced", advanced.text.trim())
        val pathsChanged = oldPaths != listOf(ProbeSettings.get("go"), configuredGopls().orEmpty(), ProbeSettings.get("dlv"))
        val serverChanged = oldConfig != ProbeSettings.configuration() || oldPaths.take(2) != listOf(ProbeSettings.get("go"), configuredGopls().orEmpty())
        if (pathsChanged) GoToolchain.clear()
        // The global tool selection is also the SDK selection for dedicated Go projects.
        // Resolve once off EDT, then apply only if the selected path has not changed.
        val selected = ProbeSettings.get("go")
        if (oldPaths[0] != selected) ApplicationManager.getApplication().executeOnPooledThread {
            val home = discoverGoSdkHome() ?: return@executeOnPooledThread
            ApplicationManager.getApplication().invokeLater {
                if (ProbeSettings.get("go") == selected) {
                    WriteAction.run<RuntimeException> {
                        ProjectManager.getInstance().openProjects.forEach { project ->
                            if (!project.isDisposed) attachGoSdk(project, home)
                        }
                    }
                    ProjectManager.getInstance().openProjects.forEach { project ->
                        if (!project.isDisposed && isDedicatedGoProject(project)) reconcileGoLspRoots(project)
                    }
                }
            }
        }
        ProjectManager.getInstance().openProjects.forEach { if (!it.isDisposed) {
            if (oldMarkers != markers.isSelected || serverChanged) GoEditorDecorations.refresh(it)
            if (serverChanged) LspClientManager.getInstance(it).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java)
        } }
    }
    override fun disposeUIResources() { generation++ }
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
