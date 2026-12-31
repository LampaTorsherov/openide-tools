package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonParser
import com.google.gson.JsonElement
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBScrollPane
import javax.swing.*

internal object GoSettings {
    private const val PREFIX = "openide.tools.go."
    fun get(key: String) = PropertiesComponent.getInstance().getValue(PREFIX + key).orEmpty()
    fun enabled(key: String) = get(key).ifBlank { "true" } == "true"
    fun put(key: String, value: String) = PropertiesComponent.getInstance().setValue(PREFIX + key, value)
    fun projectGet(project: Project, key: String) = PropertiesComponent.getInstance(project).getValue(PREFIX + key).orEmpty()
    fun projectPut(project: Project, key: String, value: String) = PropertiesComponent.getInstance(project).setValue(PREFIX + key, value)
    // Machine-local choices, not workspace.xml/.idea: a checkout must not opt in to
    // background tool execution or select an executable on this machine.
    private data class LocalBinding(val anchor: com.intellij.openapi.vfs.VirtualFile, val tail: List<String>,
                                    val path: java.nio.file.Path)
    private fun localBinding(path: java.nio.file.Path): LocalBinding? {
        val fs = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
        val tail = ArrayDeque<String>()
        var ancestor: java.nio.file.Path? = path.normalize()
        while (ancestor != null) {
            val candidate = ancestor
            val file = fs.findFileByNioFile(candidate)
            if (file != null && file.isValid && file.isInLocalFileSystem) {
                val bound = runCatching { file.toNioPath() }.getOrNull() ?: return null
                return LocalBinding(file, tail.toList(), tail.fold(bound) { parent, name -> parent.resolve(name) })
            }
            candidate.fileName?.toString()?.let(tail::addFirst)
            ancestor = candidate.parent
        }
        return null
    }
    private val identityLock = Any()
    private fun localProjectKey(project: Project, key: String, bind: Boolean = false): String? {
        if (project.isDefault || project.isDisposed) return null
        val descriptor = project.projectFile
        if (descriptor != null && !descriptor.isInLocalFileSystem) return null
        val path = descriptor?.let { runCatching { it.toNioPath() }.getOrNull() }
            ?: goAbsoluteHostPath(project.projectFilePath) ?: return null
        return localDescriptorKey(path, key, bind)
    }
    internal fun localDescriptorKey(path: java.nio.file.Path, key: String, bind: Boolean = false): String? {
        // Reject foreign providers before asking the local VFS to interpret the path.
        if (!goNativeDescriptor(path)) return null
        val current = localBinding(path) ?: return null
        val identity = goLocalProjectIdentityPath(current.path) ?: return null
        // The native path hash selects a small candidate bucket, not the identity.
        // In particular Windows Path equality alone is insufficient on a case-
        // sensitive directory. Resolve candidates through the native VFS and
        // compare actual logical bindings. No realpath/global case folding.
        val bucket = PREFIX + "project-local.alias.v1." + current.path.fileSystem.provider().scheme + "." + current.path.normalize().hashCode()
        val props = PropertiesComponent.getInstance()
        val chosen = synchronized(identityLock) {
            val entries = runCatching {
                JsonParser.parseString(props.getValue(bucket).orEmpty()).asJsonArray.map { it.asString }
            }.getOrDefault(emptyList())
            val existing = entries.firstOrNull { stored ->
                val candidate = goAbsoluteHostPath(stored)?.let(::localBinding)
                candidate != null && candidate.anchor == current.anchor && candidate.tail == current.tail
            }
            if (existing != null) goLocalProjectIdentity(existing) ?: identity
            else {
                if (bind && current.path.toString() !in entries) {
                    props.setValue(bucket, com.google.gson.Gson().toJson(entries + current.path.toString()))
                }
                identity
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(chosen.toByteArray(StandardCharsets.UTF_8))
        return PREFIX + "project-local.v2." + HexFormat.of().formatHex(digest) + "." + key
    }
    fun hasLocalProjectIdentity(project: Project): Boolean = localProjectKey(project, "run.template") != null
    fun localProjectGet(project: Project, key: String) = localProjectKey(project, key)?.let {
        PropertiesComponent.getInstance().getValue(it)
    }.orEmpty()
    fun localProjectPut(project: Project, key: String, value: String) {
        val storageKey = requireNotNull(localProjectKey(project, key, bind = true)) { "No local project descriptor identity" }
        PropertiesComponent.getInstance().setValue(storageKey, value)
    }
    fun localProjectRemove(project: Project, key: String, expected: String) {
        val storageKey = localProjectKey(project, key) ?: return
        val props = PropertiesComponent.getInstance()
        if (props.getValue(storageKey) == expected) props.unsetValue(storageKey)
    }
    fun goSelection(project: Project? = null): String = project?.let { localProjectGet(it, "go") }.orEmpty().ifBlank { get("go") }
    fun delveSelection(project: Project? = null, run: String = "") = goDelveSelection(get("dlv"), project?.let { localProjectGet(it, "dlv") }.orEmpty(), run)
    fun autoUnusedImports() = get("autoUnusedImports") == "true"
    fun autoLibraries(project: Project) = goAutoLibrariesEnabled(localProjectGet(project, "autoLibraries"))
    val hintKeys = goEditorHints
    fun hintEnabled(key: String): Boolean = get("hint.$key").ifBlank {
        if (key == "parameterNames" || key == "assignVariableTypes") enabled("hints").toString() else "false"
    } == "true"
    fun parseObject(value: String): Map<String, Any> {
        if (value.isBlank()) return emptyMap()
        val json = try { JsonParser.parseString(value) } catch (e: com.google.gson.JsonParseException) {
            throw IllegalArgumentException("Invalid JSON syntax", e)
        }
        require(json.isJsonObject) { "Expected a JSON object" }
        return decodeObject(json.asJsonObject)
    }
    private fun decodeObject(json: com.google.gson.JsonObject): Map<String, Any> {
        fun decode(v: JsonElement): Any = when {
            v.isJsonObject -> v.asJsonObject.entrySet().associate { it.key to decode(it.value) }
            v.isJsonArray -> v.asJsonArray.map(::decode)
            v.isJsonPrimitive -> v.asJsonPrimitive.let { if (it.isBoolean) it.asBoolean else if (it.isNumber) it.asBigDecimal else it.asString }
            else -> throw IllegalArgumentException("Null settings are not supported; omit the key to inherit")
        }
        return json.entrySet().associate { it.key to decode(it.value) }
    }
    fun applicationCoreLayer() = readGoStoredLayer(GoStoredLayer.APPLICATION, get("core.local"))
    fun localCoreLayer(project: Project) = readGoStoredLayer(GoStoredLayer.PROJECT_LOCAL, localProjectGet(project, "core.local"))
    fun sharedCoreLayer(project: Project) = readGoStoredLayer(GoStoredLayer.PROJECT_SHARED, project.getService(GoSharedConfiguration::class.java).getState().json)

    /** Explicit recovery only; never silently replace a malformed value during reading/reset. */
    fun resetStoredLayer(failure: GoStoredLayerFailure, project: Project? = null): Int {
        when (failure.layer) {
            GoStoredLayer.APPLICATION -> {
                require(project == null && get("core.local") == failure.raw) { "Stored settings changed; reopen Go Settings." }
                put("core.local", "")
            }
            GoStoredLayer.PROJECT_LOCAL -> {
                require(project != null && !project.isDisposed && localProjectGet(project, "core.local") == failure.raw) { "Stored settings changed; reopen Project Structure." }
                localProjectPut(project, "core.local", "")
            }
            GoStoredLayer.PROJECT_SHARED -> {
                require(project != null && !project.isDisposed) { "Project was closed." }
                val storage = project.getService(GoSharedConfiguration::class.java)
                require(storage.getState().json == failure.raw) { "Stored settings changed; reopen Project Structure." }
                storage.replace("")
            }
        }
        val affected = if (project != null) listOf(project) else ProjectManager.getInstance().openProjects.toList()
        var failed = 0
        for (p in affected.filter { !it.isDisposed && isGoProject(it) }) {
            try {
                reconcileProjectCore(p, GoConfigurationDiff(true, true, true, true, false, true))
            } catch (_: Exception) {
                failed++
                markReconciliationPending(p)
                // The reset is already committed. No raw settings or exception text in diagnostics.
                com.intellij.openapi.diagnostic.Logger.getInstance(GoSettings::class.java).warn("Go settings recovery: project reconciliation failed")
            }
        }
        return failed
    }
    fun projectConfiguration(project: Project? = null): GoProjectConfiguration = resolveGoConfiguration(goSelection(project),
        applicationCoreLayer(), project?.let(::sharedCoreLayer) ?: GoConfigurationLayer(), project?.let(::localCoreLayer) ?: GoConfigurationLayer()).copy(delveSelection = delveSelection(project))

    fun coreDraft(project: Project): GoProjectCoreDraft = GoProjectCoreDraft(
        localProjectGet(project, "go"), autoLibraries(project), localCoreLayer(project), sharedCoreLayer(project),
        localProjectGet(project, "advanced"), localProjectGet(project, "dlv"))

    /** Builder owns a brand-new project. Persist intent before publishing its roots or files;
     * normal lifecycle events reconcile after the native root commit. */
    fun initializeProjectCore(project: Project, draft: GoProjectCoreDraft) {
        resolveGoConfiguration(draft.selection.ifBlank { get("go") }, applicationCoreLayer(), draft.shared, draft.local)
        semanticObject(draft.advanced, project = true)
        require(draft.delveSelection.isBlank() || validLocalToolPath(draft.delveSelection)) { "Invalid local Delve path" }
        val local = encodeGoConfigurationLayer(draft.local)
        val shared = encodeGoConfigurationLayer(draft.shared, shared = true)
        localProjectPut(project, "go", draft.selection)
        localProjectPut(project, "dlv", draft.delveSelection)
        localProjectPut(project, "core.local", local)
        localProjectPut(project, "autoLibraries", draft.autoSync.toString())
        localProjectPut(project, "advanced", draft.advanced)
        project.getService(GoSharedConfiguration::class.java).replace(shared)
    }

    /** Prevalidate plugin-owned values before staging or writing native/global stores. */
    fun validateProjectCore(project: Project, draft: GoProjectCoreDraft, baseline: GoProjectCoreDraft) {
        require(coreDraft(project) == baseline) { "Go project configuration changed; reload settings before applying" }
        if (draft == baseline) return
        require(draft.selection.isBlank() || validLocalToolPath(draft.selection)) { "Invalid local Go executable" }
        require(draft.delveSelection.isBlank() || validLocalToolPath(draft.delveSelection)) { "Invalid local Delve path" }
        resolveGoConfiguration(draft.selection.ifBlank { get("go") }, applicationCoreLayer(), draft.shared, draft.local)
        encodeGoConfigurationLayer(draft.local)
        encodeGoConfigurationLayer(draft.shared, shared = true)
        semanticObject(draft.advanced, project = true)
        if (draft.copy(shared = baseline.shared) != baseline) requireNotNull(localProjectKey(project, "go")) { "No local project descriptor identity" }
    }
    fun applyProjectCore(project: Project, draft: GoProjectCoreDraft, baseline: GoProjectCoreDraft,
                         publish: Boolean = true): GoConfigurationDiff {
        validateProjectCore(project, draft, baseline)
        if (draft == baseline) return GoConfigurationDiff(false, false, false, false, false)
        val old = runCatching { projectConfiguration(project) }.getOrNull()
        val selection = draft.selection.ifBlank { get("go") }
        val next = resolveGoConfiguration(selection, applicationCoreLayer(), draft.shared, draft.local)
        require(draft.selection.isBlank() || validLocalToolPath(draft.selection)) { "Invalid local Go executable" }
        require(draft.delveSelection.isBlank() || validLocalToolPath(draft.delveSelection)) { "Invalid local Delve path" }
        val localJson = encodeGoConfigurationLayer(draft.local)
        val sharedJson = encodeGoConfigurationLayer(draft.shared, shared = true)
        val semanticChanged = runCatching { semanticObject(baseline.advanced) }.getOrNull() != semanticObject(draft.advanced, project = true)
        val diff = old?.let { goConfigurationDiff(it, next, baseline.autoSync, draft.autoSync, semanticChanged) }
            ?: GoConfigurationDiff(true, true, true, true, baseline.autoSync != draft.autoSync, true)
        val writes = linkedMapOf<String, String>()
        if (draft.selection != baseline.selection) writes["go"] = draft.selection
        if (draft.delveSelection != baseline.delveSelection) writes["dlv"] = draft.delveSelection
        if (draft.local != baseline.local) writes["core.local"] = localJson
        if (draft.autoSync != baseline.autoSync) writes["autoLibraries"] = draft.autoSync.toString()
        if (draft.advanced != baseline.advanced) writes["advanced"] = draft.advanced
        val properties = PropertiesComponent.getInstance()
        val previous = writes.keys.associate { key ->
            val storageKey = requireNotNull(localProjectKey(project, key)) { "No local project descriptor identity" }
            storageKey to properties.getValue(storageKey)
        }
        val shared = project.getService(GoSharedConfiguration::class.java)
        val previousShared = shared.getState().json
        val attempted = linkedMapOf<String, String>()
        var sharedAttempted = false
        try {
            writes.forEach { (key, value) ->
                val storageKey = requireNotNull(localProjectKey(project, key))
                require(properties.getValue(storageKey) == previous[storageKey]) { "Go settings changed during Apply" }
                attempted[storageKey] = value
                localProjectPut(project, key, value)
            }
            if (draft.shared != baseline.shared) {
                require(shared.getState().json == previousShared) { "Shared Go settings changed during Apply" }
                sharedAttempted = true
                shared.replace(sharedJson)
            }
        } catch (failure: Exception) {
            attempted.entries.reversed().forEach { (key, written) -> runCatching {
                if (properties.getValue(key) == written) {
                    val value = previous[key]
                    if (value == null) properties.unsetValue(key) else properties.setValue(key, value)
                }
            }.onFailure { failure.addSuppressed(it) } }
            runCatching {
                if (sharedAttempted && shared.getState().json == sharedJson) shared.replace(previousShared)
            }.onFailure { failure.addSuppressed(it) }
            if (previous.any { (key, value) -> properties.getValue(key) != value } || shared.getState().json != previousShared) {
                runCatching {
                    GoToolchain.clear()
                    if (isDedicatedGoProject(project)) refreshGoSdk(project, restart = true)
                    project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION)
                }.onFailure { failure.addSuppressed(it) }
            }
            throw failure
        }
        if (publish) reconcileProjectCore(project, diff)
        return diff
    }
    /** Same fail-closed routing policy for recovery and regular application Apply.
     * Do not launch an automatic retry from the error handler. */
    fun markReconciliationPending(project: Project) {
        runCatching { project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.settingsChanged(scheduleRefresh = false) }
        runCatching { project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION) }
    }
    fun reconcileProjectCore(project: Project, diff: GoConfigurationDiff) {
        if (diff.needsResolution || diff.build) invalidateGoOptimizations(project)
        if (diff.needsResolution || diff.build) project.getServiceIfCreated(GoLintSession::class.java)?.invalidate()
        if (diff.provenance && !diff.launcher) project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.refreshInputOrigins()
        if (diff.launcher) {
            GoToolchain.clear()
            if (isDedicatedGoProject(project)) refreshGoSdk(project, restart = true)
            else project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION)
        } else if (diff.needsResolution || diff.autoSync || diff.semantic) {
            if (diff.semantic || diff.resolution)
                project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION)
            if ((diff.resolution || diff.autoSync) && isDedicatedGoProject(project))
                project.getService(GoLibrarySynchronizer::class.java).settingsChanged(invalidateObservation = diff.resolution)
        }
    }
    fun semanticObject(text: String, project: Boolean = false, schema: GoGoplsSchema? = null): Map<String, Any> {
        val obj = goOptionsObject(text)
        checkGoOptions(obj, project, schema)
        return decodeObject(obj)
    }
    fun configuration(project: Project? = null): Map<String, Any> {
        val editor = mapOf("gofumpt" to enabled("gofumpt"), "semanticTokens" to enabled("semanticTokens"),
            "hints" to hintKeys.associateWith(::hintEnabled), "local" to get("local"))
        val application = runCatching { semanticObject(get("advanced")) }.getOrDefault(emptyMap())
        val local = project?.let { runCatching { semanticObject(localProjectGet(it, "advanced"), true) }.getOrDefault(emptyMap()) }
        return combineOptions(enabled("moduleActions"), editor, application, local.orEmpty())
    }

    fun combineOptions(modules: Boolean, vararg layers: Map<String, Any>): Map<String, Any> {
        val base = linkedMapOf<String, Any>(
            "vulncheck" to "Off", "linksInHover" to false, "importShortcut" to "Definition",
            "codelenses" to mapOf("test" to true, "tidy" to modules, "vendor" to modules,
                "upgrade_dependency" to modules, "run_govulncheck" to false, "vulncheck" to false))
        // Advanced parameters are explicit user settings. Deep-merge map values to preserve unrelated defaults.
        fun merge(into: MutableMap<String, Any>, other: Map<String, Any>) {
            other.forEach { (key, value) ->
                val existing = into[key]
                if (existing is Map<*, *> && value is Map<*, *>) {
                    fun checkedMap(map: Map<*, *>): Map<String, Any> = map.entries.associate { (k, v) ->
                        requireNotNull(k as? String) to requireNotNull(v)
                    }
                    val nested = checkedMap(existing).toMutableMap()
                    merge(nested, checkedMap(value)); into[key] = nested
                } else into[key] = value
            }
        }
        layers.forEach { merge(base, it) }
        return base
    }
}

class GoSettingsConfigurable : com.intellij.openapi.options.SearchableConfigurable {
    private var view: GoSettingsView? = null
    private var component: JComponent? = null
    override fun getId() = "openide.tools.go"
    override fun getDisplayName() = "Go"
    override fun createComponent(): JComponent {
        component?.let { return it }
        val next = GoSettingsView()
        view = next
        return try { next.createComponent().also { component = it } }
        catch (e: Throwable) { disposeUIResources(); throw e }
    }
    override fun enableSearch(option: String?): Runnable? = if (goSettingsSection(option.orEmpty()) == null) null
        else Runnable { view?.enableSearch(option)?.run() }
    override fun isModified() = view?.isModified() == true
    override fun reset() { view?.reset() }
    override fun apply() { view?.apply() }
    override fun disposeUIResources() {
        val old = view; view = null; component = null; old?.disposeUIResources()
    }
}

/** A fresh draft and component lifetime for each opened settings card. */
private class GoSettingsView : com.intellij.openapi.options.SearchableConfigurable {
    override fun getId() = "openide.tools.go"
    private var sections: JTabbedPane? = null
    private fun focusError(error: GoDraftValidation) {
        sections?.let { tabs -> (0 until tabs.tabCount).firstOrNull { SwingUtilities.isDescendingFrom(error.field, tabs.getComponentAt(it)) }?.let { tabs.selectedIndex = it } }
        if (error.field === advanced) advanced.reveal()
        goFocusDraftField(error)
    }
    override fun enableSearch(option: String?): Runnable? {
        val section = goSettingsSection(option.orEmpty()) ?: return null
        return Runnable {
            sections?.let { tabs -> (0 until tabs.tabCount).firstOrNull { tabs.getTitleAt(it) == section }?.let { tabs.selectedIndex = it } }
            if (section == "Advanced") advanced.reveal()
        }
    }
    private val defaults = GoProjectDraftFields(null)
    private val recovery = GoSettingsRecovery()
    private var settingsRoot: JPanel? = null
    private var defaultBaseline = GoConfigurationLayer()
    private var globalBaseline = emptyMap<String, String>()
    private val go = JBTextField(40)
    private val sdkPreview = GoSdkPreview(null) {
        val draft = defaults.readLocal()
        val effective = resolveGoConfiguration(go.text.trim(), draft, GoConfigurationLayer(), GoConfigurationLayer())
        goSdkPreviewInput(null, go.text.trim(), draft.toolchain.orEmpty(), configurationDraft = effective)
    }
    private val gopls = JBTextField(40)
    private val delve = GoDelveEditor(null) { "" }
    private val entry = JBCheckBox("Stop on entry")
    private val globals = JBCheckBox("Show package globals")
    private val hideSystem = JBCheckBox("Hide system goroutines")
    private val registers = JBCheckBox("Show registers")
    private val depth = JBTextField(8)
    private val stringBytes = JBTextField(8)
    private val pprofLabels = JBTextField(24)
    private val goPicker = executablePicker(go)
    private val goplsPicker = executablePicker(gopls)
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
    private val hints = GoSettings.hintKeys.associateWith { key -> JBCheckBox(hintDescriptions.getValue(key).first).apply { toolTipText = hintDescriptions.getValue(key).second } }
    private val advanced = GoAdvancedJson()
    private val catalog = GoGoplsCatalog(executable = gopls)
    private val analyzers = GoGoplsAnalyzers(advanced, catalog)
    private val options = GoGoplsSettings(advanced, catalog,
        editor = { mapOf("gofumpt" to strict.isSelected, "semanticTokens" to tokens.isSelected,
            "local" to local.text.trim(), "hints" to hints.mapValues { it.value.isSelected }) },
        setEditor = { values ->
            strict.isSelected = values["gofumpt"]?.asBoolean ?: true
            tokens.isSelected = values["semanticTokens"]?.asBoolean ?: true
            local.text = values["local"]?.asString.orEmpty()
            hints.forEach { (key, box) ->
                box.isSelected = values.getAsJsonObject("hints")?.get(key)?.asBoolean
                    ?: (key == "parameterNames" || key == "assignVariableTypes")
            }
        }, modules = { moduleActions.isSelected },
        build = { resolveGoConfiguration(go.text.trim(), defaults.readLocal(), GoConfigurationLayer(), GoConfigurationLayer()).packageFlags })
    private val status = JLabel(" ")
    private var generation = 0
    init {
        val listener = object : javax.swing.event.DocumentListener {
            private fun changed() { generation++; status.text = "Use Detect to validate installed tools."; sdkPreview.refresh() }
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = changed()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = changed()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = changed()
        }
        listOf(go, gopls).forEach { it.document.addDocumentListener(listener) }
        defaults.toolchain.onChanged { sdkPreview.refresh() }; defaults.onEnvironmentChanged { sdkPreview.refresh() }
    }
    override fun getDisplayName() = "Go"
    override fun createComponent(): JComponent {
        val root = GoSettingsHost { com.intellij.util.ui.JBUI.size(760, 560) }.also { settingsRoot = it }
        reset()
        if (recovery.active) return root
        val tabs = JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT).also { sections = it }
        fun page(name: String, content: GoForm.() -> Unit) {
            tabs.addTab(name, goFormScroll(GoForm().apply { content(); finish() }))
        }
        page("Tools") {
        heading("Local tools")
        field("Go executable", goPicker)
        full(sdkPreview.component)
        field("gopls executable", goplsPicker)
        full(GoActionPanel().apply {
            add(JButton("Detect Go and gopls").apply { addActionListener { detect(true) } })
            add(JButton("Installation help").apply { addActionListener { installationHelp(this) } })
        })
        full(status)
        heading("Optional tools — Delve"); full(delve)
        heading("Debugger")
        full(GoComment("Changes apply to the next Delve session. You can override Stop on entry when attaching."))
        full(entry)
        full(globals)
        full(hideSystem)
        full(registers)
        field("Stack depth", depth, "1–4096 frames")
        field("String limit", stringBytes, "1–65536 bytes per string")
        field("pprof labels", pprofLabels, "Goroutine names can expose label values. Enter keys separated by commas, * for all, or leave blank.")
        heading("Application defaults")
        field("Default toolchain policy", defaults.toolchain)
        field("Default dependency mode", defaults.dependencyMode)
        full(defaults.workspacePage())
        full(GoComment("Project overrides take precedence."))
        }
        page("Build") { full(defaults.buildPage()) }
        page("Environment") { full(defaults.environmentPage()) }
        page("Editor") {
        heading("Editor and formatting")
        full(withGoHelp(strict, "Use gopls's gofumpt formatter instead of standard gofmt."))
        full(withGoHelp(tokens, "Use semantic token classifications returned by gopls."))
        heading("Imports")
        field("Local import prefixes", local, "Comma-separated import prefixes grouped separately by organize imports.")
        full(withGoHelp(autoUnusedImports, "Opt in to remove compiler-confirmed unused imports after editing code. Uses a validated versioned gopls organize-imports edit; skips other known errors and Undo/Redo."))
        heading("Go Modules")
        full(withGoHelp(moduleActions, "Show gopls Tidy, Vendor and Check upgrades commands. Commands run on click. Vulnerability actions and automatic scans are disabled by default."))
        heading("Gutter navigation")
        full(withGoHelp(markers, "Show Go interface and method relationships, independently of usage counts and inlay hints."))
        heading("Code Vision")
        full(GoComment("Configure Go usages and implementations in Editor > Inlay Hints > Code Vision."))
        heading("Formatting actions")
        full(GoComment("Reformat Code and Optimize Imports use gopls. Configure their automatic execution in Tools > Actions on Save."))
        }
        page("Inlay hints") {
        full(GoComment("These categories configure gopls. The IDE renders the returned hints; Code Vision counts have separate native settings."))
        hints.forEach { (key, box) -> full(withGoHelp(box, hintDescriptions.getValue(key).second)) }
        }
        tabs.addTab("Analyzers", goFormScroll(analyzers))
        tabs.addTab("gopls", goFormScroll(options))
        page("Advanced") { full(advanced.disclosure(alwaysOpen = true)) }
        root.add(tabs, java.awt.BorderLayout.CENTER)
        return root
    }
    private fun detect(explicit: Boolean) {
        val ticket = ++generation
        val fields = listOf(go, gopls)
        val initial = fields.map { it.text.trim() }
        if (explicit) { status.text = "Detecting…"; GoToolchain.clear() }
        ApplicationManager.getApplication().executeOnPooledThread {
            val names = listOf("go", "gopls")
            val found = names.mapIndexed { i, name ->
                GoToolchain.resolve(name, initial[i])
            }
            SwingUtilities.invokeLater {
                if (settingsRoot != null && ticket == generation && fields.map { it.text.trim() } == initial) {
                    fields.forEachIndexed { i, field -> if (explicit && field.text.trim() == initial[i] && initial[i].isBlank()) found[i]?.let { field.text = it } }
                    status.text = if (found.all { it != null }) "Go and gopls detected" else "Missing or invalid: " + names.filterIndexed { i, _ -> found[i] == null }.joinToString(", ")
                }
            }
        }
    }
    private fun storedFields(): Map<String, String> = linkedMapOf(
        "go" to GoSettings.get("go"), "gopls" to configuredGopls().orEmpty(), "dlv" to GoSettings.get("dlv"),
        "local" to GoSettings.get("local"), "advanced" to GoSettings.get("advanced"),
        "gofumpt" to GoSettings.enabled("gofumpt").toString(), "semanticTokens" to GoSettings.enabled("semanticTokens").toString(),
        "markers" to GoSettings.enabled("markers").toString(), "moduleActions" to GoSettings.enabled("moduleActions").toString(),
        "autoUnusedImports" to GoSettings.autoUnusedImports().toString()
    ) + GoDebugOptions.read(GoSettings::get).fields() + hints.keys.associate { "hint.$it" to GoSettings.hintEnabled(it).toString() }
    private fun editedFields(): Map<String, String> = linkedMapOf(
        "go" to go.text.trim(), "gopls" to gopls.text.trim(), "dlv" to delve.selection,
        "local" to local.text.trim(), "advanced" to advanced.text,
        "gofumpt" to strict.isSelected.toString(), "semanticTokens" to tokens.isSelected.toString(),
        "markers" to markers.isSelected.toString(), "moduleActions" to moduleActions.isSelected.toString(),
        "autoUnusedImports" to autoUnusedImports.isSelected.toString()
    ) + mapOf("debug.entry" to entry.isSelected.toString(), "debug.globals" to globals.isSelected.toString(),
        "debug.hideSystem" to hideSystem.isSelected.toString(), "debug.registers" to registers.isSelected.toString(),
        "debug.depth" to depth.text.trim(), "debug.stringBytes" to stringBytes.text.trim(),
        "debug.pprofLabels" to pprofLabels.text.trim()) + hints.map { (key, box) -> "hint.$key" to box.isSelected.toString() }.toMap()
    override fun isModified() = if (recovery.active) recovery.modified else defaults.editing() || runCatching { defaults.readLocal() != defaultBaseline }.getOrDefault(true) || editedFields() != globalBaseline
    override fun reset() {
        generation++
        if (recovery.active) { recovery.resetDraft(); return }
        defaultBaseline = try { GoSettings.applicationCoreLayer() } catch (e: GoStoredLayerFailure) {
            recovery.showFailure(e)
            settingsRoot?.apply { removeAll(); add(recovery, java.awt.BorderLayout.CENTER); revalidate(); repaint() }
            return
        }
        globalBaseline = storedFields()
        entry.isSelected = globalBaseline.getValue("debug.entry").toBoolean()
        globals.isSelected = globalBaseline.getValue("debug.globals").toBoolean()
        hideSystem.isSelected = globalBaseline.getValue("debug.hideSystem").toBoolean()
        registers.isSelected = globalBaseline.getValue("debug.registers").toBoolean()
        depth.text = globalBaseline.getValue("debug.depth")
        stringBytes.text = globalBaseline.getValue("debug.stringBytes")
        pprofLabels.text = globalBaseline.getValue("debug.pprofLabels")
        defaults.reset(GoProjectCoreDraft("", true, defaultBaseline, GoConfigurationLayer(), ""))
        go.text = GoSettings.get("go"); gopls.text = configuredGopls().orEmpty(); delve.selection = GoSettings.get("dlv")
        local.text = GoSettings.get("local"); strict.isSelected = GoSettings.enabled("gofumpt")
        tokens.isSelected = GoSettings.enabled("semanticTokens"); markers.isSelected = GoSettings.enabled("markers")
        moduleActions.isSelected = GoSettings.enabled("moduleActions")
        autoUnusedImports.isSelected = GoSettings.autoUnusedImports()
        hints.forEach { (key, box) -> box.isSelected = GoSettings.hintEnabled(key) }
        advanced.resetRaw(GoSettings.get("advanced")); status.text = "Use Detect to validate installed tools."
        analyzers.reset(); options.reset()
    }
    override fun apply() {
        if (recovery.active) { recovery.apply(); return }
        analyzers.finishEdit()
        val current = storedFields()
        val edited = editedFields()
        val delta = edited.filter { (key, value) -> globalBaseline[key] != value }
        if (delta.any { (key, value) -> current[key] != globalBaseline[key] && current[key] != value })
            throw ConfigurationException("The same application settings changed elsewhere; reload settings.")
        val desired = current + delta
        val currentDefaults = GoSettings.applicationCoreLayer()
        val editedDefaults = try { defaults.readLocal() } catch (e: GoDraftValidation) {
            focusError(e); throw ConfigurationException("${e.page}: ${e.message}")
        } catch (e: IllegalArgumentException) {
            throw ConfigurationException(e.message ?: "Invalid application Go defaults.")
        }
        if (editedDefaults != defaultBaseline && currentDefaults != defaultBaseline && currentDefaults != editedDefaults)
            throw ConfigurationException("Application defaults changed; reload settings.")
        val nextDefaults = if (editedDefaults == defaultBaseline) currentDefaults else editedDefaults
        val selectedGo = desired.getValue("go")
        val selectedGopls = desired.getValue("gopls")
        try {
            if (desired.getValue("debug.depth").toIntOrNull() !in 1..4096)
                throw GoDraftValidation("Debugger", depth, IllegalArgumentException("Enter a stack depth from 1 to 4096"))
            if (desired.getValue("debug.stringBytes").toIntOrNull() !in 1..65536)
                throw GoDraftValidation("Debugger", stringBytes, IllegalArgumentException("Enter a string limit from 1 to 65536 bytes"))
            try { goPprofLabelKeys(desired.getValue("debug.pprofLabels")) }
            catch (e: IllegalArgumentException) { throw GoDraftValidation("Debugger", pprofLabels, e) }
            try { GoSettings.semanticObject(desired.getValue("advanced"), schema = catalog.schema()) }
            catch (e: IllegalArgumentException) { throw GoDraftValidation("Environment", advanced, e) }
            for ((key, field) in listOf("go" to go, "gopls" to gopls, "dlv" to delve)) if (desired.getValue(key).isNotBlank() && !validLocalToolPath(desired.getValue(key)))
                throw GoDraftValidation("Local tools", field, IllegalArgumentException("Tool paths must be absolute local paths"))
            resolveGoConfiguration(selectedGo, nextDefaults, GoConfigurationLayer(), GoConfigurationLayer())
        } catch (e: GoConfigurationValidation) {
            val error = defaults.validation(e); focusError(error); throw ConfigurationException("${error.page}: ${error.message}")
        } catch (e: GoDraftValidation) {
            focusError(e); throw ConfigurationException("${e.page}: ${e.message}")
        } catch (e: IllegalArgumentException) { throw ConfigurationException(e.message ?: "Invalid application Go defaults.") }
        val checkGo = selectedGo.isNotBlank() || nextDefaults.environment.any { (key, value) -> GoHost.current().key(key) == "GOROOT" && value != null }
        if (checkGo || selectedGopls.isNotBlank()) {
            var failure: String? = null
            val completed = com.intellij.openapi.progress.ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                try {
                    val inherited = GoToolchain.parentEnvironment()
                    val check = { com.intellij.openapi.progress.ProgressManager.checkCanceled() }
                    if (checkGo && GoToolchain.invocation(resolveGoConfiguration(selectedGo, nextDefaults,
                            GoConfigurationLayer(), GoConfigurationLayer()), checkCanceled = check) == null)
                        failure = "The configured Go SDK could not be validated."
                    else if (selectedGopls.isNotBlank() && validateLocalVersionCommand(requireNotNull(goAbsoluteHostPath(selectedGopls)), inherited, check) {
                            it.lineSequence().any { line -> line.trimStart().startsWith("golang.org/x/tools/gopls ") || line.trim() == "golang.org/x/tools/gopls" }
                        } != null) failure = "The configured gopls executable did not pass its local version check."
                } catch (_: IllegalArgumentException) { failure = "Invalid local Go SDK or conflicting GOROOT." }
                  catch (_: java.io.IOException) { failure = "Local tool validation failed." }
            }, "Validate local Go tools", true, null)
            if (!completed || failure != null) throw ConfigurationException(failure ?: "Local tool validation canceled.")
        }
        if (GoSettings.applicationCoreLayer() != currentDefaults || storedFields() != current || editedFields() != edited) throw ConfigurationException("Application settings changed; reload settings.")
        val defaultJson = encodeGoConfigurationLayer(nextDefaults)
        val openProjects = ProjectManager.getInstance().openProjects.filter { !it.isDisposed && isGoProject(it) }
        val plannedDrafts = linkedMapOf<Project, GoProjectCoreDraft>()
        val previousProjects = openProjects.associateWith { project ->
            try {
                val draft = GoSettings.coreDraft(project)
                plannedDrafts[project] = draft
                resolveGoConfiguration(draft.selection.ifBlank { selectedGo }, nextDefaults, draft.shared, draft.local)
            } catch (e: GoConfigurationValidation) {
                val error = defaults.validation(e)
                if (e.origin == GoEnvironmentOrigin.APPLICATION) focusError(error)
                throw ConfigurationException("Application defaults conflict with project ${goDisplayText(project.name)} — ${error.page}: ${error.message}")
            } catch (_: IllegalArgumentException) {
                throw ConfigurationException("Application defaults conflict with project ${goDisplayText(project.name)}. Check its Go settings first.")
            }
            runCatching { GoSettings.projectConfiguration(project) }.getOrNull()
        }
        val oldPaths = listOf(GoSettings.get("go"), configuredGopls().orEmpty())
        val oldConfig = GoSettings.configuration()
        val oldMarkers = GoSettings.enabled("markers")
        val oldAutoUnusedImports = GoSettings.autoUnusedImports()
        // The modal validation above may dispatch events. No further modal loop is
        // entered between this immutable plan check and plugin-owned writes.
        if (GoSettings.applicationCoreLayer() != currentDefaults || storedFields() != current ||
            plannedDrafts.any { (project, draft) -> !project.isDisposed && runCatching { GoSettings.coreDraft(project) }.getOrNull() != draft } ||
            ProjectManager.getInstance().openProjects.any { !it.isDisposed && isGoProject(it) && it !in plannedDrafts })
            throw ConfigurationException("Go settings or open projects changed; reload settings before applying.")
        val writes = delta + if (nextDefaults != currentDefaults) mapOf("core.local" to defaultJson) else emptyMap()
        fun readRaw(key: String) = if (key == "gopls") configuredGopls().orEmpty() else GoSettings.get(key)
        fun writeRaw(key: String, value: String) { if (key == "gopls") setConfiguredGopls(value) else GoSettings.put(key, value) }
        val rawBefore = writes.keys.associateWith(::readRaw)
        var writeFailed = false
        try { writes.forEach { (key, value) -> writeRaw(key, value) } } catch (_: Exception) {
            writeFailed = true
            // Best-effort rollback of only the writes owned by this Apply.
            // Never replace a newer independently written value.
            rawBefore.forEach { (key, value) -> if (readRaw(key) == writes[key]) runCatching { writeRaw(key, value) } }
        }
        val changedKeys = writes.keys.filter { readRaw(it) != rawBefore[it] }
        val pathsChanged = oldPaths != listOf(GoSettings.get("go"), configuredGopls().orEmpty())
        if (pathsChanged) GoToolchain.clear()
        val otherServerChanged = oldConfig != GoSettings.configuration() || oldPaths[1] != configuredGopls().orEmpty()
        val reconciliationFailures = mutableListOf<String>()
        previousProjects.forEach { (project, previous) ->
            if (project.isDisposed || !isGoProject(project)) return@forEach
            try {
                val diff = if (previous == null) GoConfigurationDiff(true, true, true, true, false) else
                    goConfigurationDiff(previous, GoSettings.projectConfiguration(project), true, true, otherServerChanged)
                val sdkChanged = diff.launcher
                if (sdkChanged) invalidateGoOptimizations(project)
                if (sdkChanged) project.getServiceIfCreated(GoLintSession::class.java)?.invalidate()
                if (oldAutoUnusedImports != GoSettings.autoUnusedImports()) GoEditorDecorations.resetAutoImports(project)
                if (oldMarkers != GoSettings.enabled("markers") || otherServerChanged || sdkChanged) GoEditorDecorations.refresh(project)
                if (sdkChanged && isDedicatedGoProject(project)) refreshGoSdk(project, restart = true)
                else GoSettings.reconcileProjectCore(project, diff)
            } catch (_: Exception) {
                reconciliationFailures.add(goDisplayText(project.name))
                // Fail closed on stale routing and continue with other projects.
                GoSettings.markReconciliationPending(project)
            }
        }
        reset()
        if (writeFailed || reconciliationFailures.isNotEmpty()) {
            val writesStatus = if (writeFailed) "Application settings write failed; ${changedKeys.size} field(s) differ from the original values after rollback. " else "Application settings were saved. "
            val projectStatus = if (reconciliationFailures.isEmpty()) "" else "Reconciliation failed in ${reconciliationFailures.size} project(s): ${reconciliationFailures.joinToString(limit = 5)}. "
            throw ConfigurationException(writesStatus + projectStatus + "The settings draft was reloaded from stored values.")
        }
    }
    override fun disposeUIResources() {
        generation++; sections = null; settingsRoot = null
        defaults.dispose(); analyzers.dispose(); options.dispose(); advanced.dispose(); delve.disposeUi()
        goDisposeBrowsePicker(goPicker); goDisposeBrowsePicker(goplsPicker)
        recovery.clear()
    }
}
