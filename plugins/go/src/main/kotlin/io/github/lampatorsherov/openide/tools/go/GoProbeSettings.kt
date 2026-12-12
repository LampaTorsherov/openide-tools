package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonParser
import com.google.gson.JsonElement
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.platform.lsp.api.LspClientManager
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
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
    // Machine-local choices, not workspace.xml/.idea: a checkout must not opt in to
    // background tool execution or select an executable on this machine.
    private fun localProjectKey(project: Project, key: String): String {
        val path = project.basePath.orEmpty().replace('\\', '/')
        val normalized = if (com.intellij.openapi.util.SystemInfo.isWindows) path.lowercase(java.util.Locale.ROOT) else path
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(StandardCharsets.UTF_8))
        return PREFIX + "project-local." + HexFormat.of().formatHex(digest) + "." + key
    }
    fun localProjectGet(project: Project, key: String) = PropertiesComponent.getInstance().getValue(localProjectKey(project, key)).orEmpty()
    fun localProjectPut(project: Project, key: String, value: String) {
        PropertiesComponent.getInstance().setValue(localProjectKey(project, key), value)
        if (key in setOf("go", "core.local", "autoLibraries", "advanced")) GoResearchTrace.configuration(project, "write_$key")
    }
    fun researchUnsetRunEnvironment(project: Project, id: String) = PropertiesComponent.getInstance().unsetValue(localProjectKey(project, "run.env.$id"))
    fun goSelection(project: Project? = null): String = project?.let { localProjectGet(it, "go") }.orEmpty().ifBlank { get("go") }
    fun autoUnusedImports() = get("autoUnusedImports") == "true"
    fun autoLibraries(project: Project) = goAutoLibrariesEnabled(localProjectGet(project, "autoLibraries"))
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
    fun applicationCoreLayer() = decodeGoConfigurationLayer(get("core.local"))
    fun localCoreLayer(project: Project) = decodeGoConfigurationLayer(localProjectGet(project, "core.local"))
    fun sharedCoreLayer(project: Project) = decodeGoConfigurationLayer(project.getService(GoSharedConfiguration::class.java).getState().json, shared = true)
    fun projectConfiguration(project: Project? = null): GoProjectConfiguration = resolveGoConfiguration(goSelection(project),
        applicationCoreLayer(), project?.let(::sharedCoreLayer) ?: GoConfigurationLayer(), project?.let(::localCoreLayer) ?: GoConfigurationLayer())

    /** Transactional entry point for the final Project Structure UI. Call on EDT after form validation. */
    fun applyProjectCore(project: Project, selected: String, auto: Boolean, local: GoConfigurationLayer, shared: GoConfigurationLayer) {
        val old = projectConfiguration(project)
        val oldAuto = autoLibraries(project)
        val selection = selected.ifBlank { get("go") }
        val next = resolveGoConfiguration(selection, applicationCoreLayer(), shared, local)
        require(selected.isBlank() || validLocalToolPath(selected)) { "Invalid local Go executable" }
        val localJson = encodeGoConfigurationLayer(local)
        val sharedJson = encodeGoConfigurationLayer(shared, shared = true)
        localProjectPut(project, "go", selected)
        localProjectPut(project, "core.local", localJson)
        localProjectPut(project, "autoLibraries", auto.toString())
        project.getService(GoSharedConfiguration::class.java).replace(sharedJson)
        if (old.selection != next.selection || old.environment != next.environment || old.toolchain != next.toolchain) {
            GoToolchain.clear()
            if (isDedicatedGoProject(project)) refreshGoSdk(project, restart = true)
            else run { GoResearchTrace.configuration(project, "core_invocation"); GoResearchTrace.event(project, "lsp.restart.request", "reason=core_invocation"); LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java) }
        } else if (old != next || oldAuto != auto) {
            if (old.packageFlags != next.packageFlags) run { GoResearchTrace.configuration(project, "core_package_flags"); GoResearchTrace.event(project, "lsp.restart.request", "reason=core_package_flags"); LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java) }
            if (isDedicatedGoProject(project)) project.getService(GoLibrarySynchronizer::class.java).settingsChanged()
        }
    }
    fun semanticObject(text: String): Map<String, Any> = parseObject(text).also {
        require("env" !in it && "buildFlags" !in it) { "env and buildFlags belong to Go Project Configuration (dev.36.1: core.local), not gopls JSON" }
    }
    fun configuration(project: Project? = null): Map<String, Any> {
        val base = linkedMapOf<String, Any>(
            "gofumpt" to enabled("gofumpt"), "semanticTokens" to enabled("semanticTokens"),
            "hints" to hintKeys.associateWith(::hintEnabled), "local" to get("local"),
            "vulncheck" to "Off", "linksInHover" to false, "importShortcut" to "Definition",
            "codelenses" to mapOf("tidy" to enabled("moduleActions"), "vendor" to enabled("moduleActions"),
                "upgrade_dependency" to enabled("moduleActions"), "run_govulncheck" to false, "vulncheck" to false))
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
        merge(base, runCatching { semanticObject(get("advanced")) }.getOrDefault(emptyMap()))
        if (project != null) merge(base, runCatching { semanticObject(localProjectGet(project, "advanced")) }.getOrDefault(emptyMap()))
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
    private val autoUnusedImports = JBCheckBox("Optimize unused imports on the fly")
    private val moduleActions = JBCheckBox("Show module maintenance actions in go.mod")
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
        full(withGoHelp(tokens, "Use semantic token classifications returned by gopls."))
        full(JSeparator()); full(JLabel("Imports"))
        field("Local import prefixes", local, "Comma-separated import prefixes grouped separately by organize imports.")
        full(withGoHelp(autoUnusedImports, "Opt in to remove compiler-confirmed unused imports after editing code. Uses a validated versioned gopls organize-imports edit; skips other known errors and Undo/Redo."))
        full(JSeparator()); full(JLabel("Go Modules"))
        full(withGoHelp(moduleActions, "Show gopls Tidy, Vendor and Check upgrades commands. Commands run on click. Vulnerability actions and automatic scans are disabled by default."))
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
        autoUnusedImports.isSelected != ProbeSettings.autoUnusedImports() ||
        strict.isSelected != ProbeSettings.enabled("gofumpt") || tokens.isSelected != ProbeSettings.enabled("semanticTokens") ||
        markers.isSelected != ProbeSettings.enabled("markers") || moduleActions.isSelected != ProbeSettings.enabled("moduleActions") ||
        hints.any { (key, box) -> box.isSelected != ProbeSettings.hintEnabled(key) } || advanced.text.trim() != ProbeSettings.get("advanced")
    override fun reset() {
        go.text = ProbeSettings.get("go"); gopls.text = configuredGopls().orEmpty(); dlv.text = ProbeSettings.get("dlv")
        local.text = ProbeSettings.get("local"); strict.isSelected = ProbeSettings.enabled("gofumpt")
        tokens.isSelected = ProbeSettings.enabled("semanticTokens"); markers.isSelected = ProbeSettings.enabled("markers")
        moduleActions.isSelected = ProbeSettings.enabled("moduleActions")
        autoUnusedImports.isSelected = ProbeSettings.autoUnusedImports()
        hints.forEach { (key, box) -> box.isSelected = ProbeSettings.hintEnabled(key) }
        advanced.text = ProbeSettings.get("advanced"); detect(false)
    }
    override fun apply() {
        try { ProbeSettings.semanticObject(advanced.text) } catch (e: Exception) { throw ConfigurationException("Invalid gopls JSON: ${e.message}") }
        for (field in listOf(go, gopls, dlv)) if (field.text.isNotBlank() && !validLocalToolPath(field.text.trim()))
            throw ConfigurationException("Tool paths must be absolute local paths")
        val oldPaths = listOf(ProbeSettings.get("go"), configuredGopls().orEmpty(), ProbeSettings.get("dlv"))
        val oldConfig = ProbeSettings.configuration()
        val oldMarkers = ProbeSettings.enabled("markers")
        val oldAutoUnusedImports = ProbeSettings.autoUnusedImports()
        ProbeSettings.put("go", go.text.trim()); setConfiguredGopls(gopls.text.trim()); ProbeSettings.put("dlv", dlv.text.trim())
        ProbeSettings.put("local", local.text.trim()); ProbeSettings.put("gofumpt", strict.isSelected.toString())
        ProbeSettings.put("semanticTokens", tokens.isSelected.toString()); ProbeSettings.put("markers", markers.isSelected.toString())
        hints.forEach { (key, box) -> ProbeSettings.put("hint.$key", box.isSelected.toString()) }
        ProbeSettings.put("advanced", advanced.text.trim())
        ProbeSettings.put("moduleActions", moduleActions.isSelected.toString())
        ProbeSettings.put("autoUnusedImports", autoUnusedImports.isSelected.toString())
        val pathsChanged = oldPaths != listOf(ProbeSettings.get("go"), configuredGopls().orEmpty(), ProbeSettings.get("dlv"))
        if (pathsChanged) GoToolchain.clear()
        val globalGoChanged = oldPaths[0] != ProbeSettings.get("go")
        val otherServerChanged = oldConfig != ProbeSettings.configuration() || oldPaths[1] != configuredGopls().orEmpty()
        ProjectManager.getInstance().openProjects.forEach { project ->
            if (project.isDisposed || !isGoProject(project)) return@forEach
            val sdkChanged = globalGoChanged && ProbeSettings.localProjectGet(project, "go").isBlank()
            if (oldAutoUnusedImports != autoUnusedImports.isSelected) GoEditorDecorations.resetAutoImports(project)
            if (oldMarkers != markers.isSelected || otherServerChanged || sdkChanged) GoEditorDecorations.refresh(project)
            if (sdkChanged && isDedicatedGoProject(project)) refreshGoSdk(project, restart = true)
            else if (otherServerChanged || sdkChanged) run { GoResearchTrace.configuration(project, "global_settings"); GoResearchTrace.event(project, "lsp.restart.request", "reason=global_settings"); LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java) }
            if (!sdkChanged && otherServerChanged && isDedicatedGoProject(project)) {
                project.getService(GoLibrarySynchronizer::class.java).settingsChanged()
            }
        }
    }
    override fun disposeUIResources() { generation++ }
}

class GoProjectConfigurable(private val project: Project) : Configurable {
    private val go = JBTextField(40)
    private val autoLibraries = JBCheckBox("Automatically refresh Go External Libraries")
    private val json = JBTextArea(12, 50)
    override fun getDisplayName() = "Project Go settings"
    override fun createComponent(): JComponent = GoForm().apply {
        field("Project Go executable", executablePicker(go, project), "Leave empty to use the application Go executable. Stored on this machine, not in the project files.")
        full(withGoHelp(autoLibraries, "Run Go module queries after opening this project and saved/external manifest changes. May use your configured proxy, VCS or toolchain downloads. Enabled by default in trusted projects; manual Refresh remains available."))
        full(JSeparator())
        full(JLabel("Project-local gopls JSON: analyses and other semantic settings (not env/buildFlags)"))
        full(JBScrollPane(json)); finish(); reset()
    }
    override fun isModified() = json.text.trim() != ProbeSettings.localProjectGet(project, "advanced") ||
        go.text.trim() != ProbeSettings.localProjectGet(project, "go") || autoLibraries.isSelected != ProbeSettings.autoLibraries(project)
    override fun reset() {
        json.text = ProbeSettings.localProjectGet(project, "advanced")
        go.text = ProbeSettings.localProjectGet(project, "go")
        autoLibraries.isSelected = ProbeSettings.autoLibraries(project)
    }
    override fun apply() {
        try { ProbeSettings.semanticObject(json.text) } catch (e: Exception) { throw ConfigurationException("Invalid gopls JSON: ${e.message}") }
        val selection = go.text.trim()
        if (selection.isNotBlank() && !validLocalToolPath(selection)) throw ConfigurationException("Go executable must be an absolute local path")
        val sdkChanged = selection != ProbeSettings.localProjectGet(project, "go")
        val configChanged = json.text.trim() != ProbeSettings.localProjectGet(project, "advanced")
        val autoChanged = autoLibraries.isSelected != ProbeSettings.autoLibraries(project)
        ProbeSettings.localProjectPut(project, "go", selection)
        ProbeSettings.localProjectPut(project, "autoLibraries", autoLibraries.isSelected.toString())
        ProbeSettings.localProjectPut(project, "advanced", json.text.trim())
        if (sdkChanged) GoToolchain.clear()
        if (sdkChanged && isDedicatedGoProject(project)) refreshGoSdk(project, restart = true)
        else if (sdkChanged || configChanged) run { GoResearchTrace.configuration(project, "project_settings"); GoResearchTrace.event(project, "lsp.restart.request", "reason=project_settings"); LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java) }
        if (!sdkChanged && (configChanged || autoChanged) && isDedicatedGoProject(project)) project.getService(GoLibrarySynchronizer::class.java).settingsChanged()
    }
}
