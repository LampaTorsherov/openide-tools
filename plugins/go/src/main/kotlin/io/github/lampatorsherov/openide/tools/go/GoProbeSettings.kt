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

internal object ProbeSettings {
    private const val PREFIX = "openide.tools.go.probe."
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
    val hintKeys = listOf("assignVariableTypes", "compositeLiteralFields", "compositeLiteralTypes", "constantValues",
        "functionTypeParameters", "ignoredError", "parameterNames", "rangeVariableTypes")
    fun hintEnabled(key: String): Boolean = get("hint.$key").ifBlank {
        if (key == "parameterNames" || key == "assignVariableTypes") enabled("hints").toString() else "false"
    } == "true"
    fun parseObject(value: String): Map<String, Any> {
        if (value.isBlank()) return emptyMap()
        val json = try { JsonParser.parseString(value) } catch (e: com.google.gson.JsonParseException) {
            throw IllegalArgumentException("Invalid JSON syntax", e)
        }
        require(json.isJsonObject) { "Expected a JSON object" }
        fun decode(v: JsonElement): Any = when {
            v.isJsonObject -> v.asJsonObject.entrySet().associate { it.key to decode(it.value) }
            v.isJsonArray -> v.asJsonArray.map(::decode)
            v.isJsonPrimitive -> v.asJsonPrimitive.let { if (it.isBoolean) it.asBoolean else if (it.isNumber) it.asBigDecimal else it.asString }
            else -> throw IllegalArgumentException("Null settings are not supported; omit the key to inherit")
        }
        return json.asJsonObject.entrySet().associate { it.key to decode(it.value) }
    }
    fun applicationCoreLayer() = decodeGoConfigurationLayer(get("core.local"))
    fun localCoreLayer(project: Project) = decodeGoConfigurationLayer(localProjectGet(project, "core.local"))
    fun sharedCoreLayer(project: Project) = decodeGoConfigurationLayer(project.getService(GoSharedConfiguration::class.java).getState().json, shared = true)
    fun projectConfiguration(project: Project? = null): GoProjectConfiguration = resolveGoConfiguration(goSelection(project),
        applicationCoreLayer(), project?.let(::sharedCoreLayer) ?: GoConfigurationLayer(), project?.let(::localCoreLayer) ?: GoConfigurationLayer()).copy(delveSelection = delveSelection(project))

    fun coreDraft(project: Project): GoProjectCoreDraft = GoProjectCoreDraft(
        localProjectGet(project, "go"), autoLibraries(project), localCoreLayer(project), sharedCoreLayer(project),
        localProjectGet(project, "advanced"), localProjectGet(project, "dlv"))

    /** Builder owns a brand-new project. Persist intent before publishing its roots or files;
     * normal lifecycle events reconcile after the native root commit. */
    fun initializeProjectCore(project: Project, draft: GoProjectCoreDraft) {
        resolveGoConfiguration(draft.selection.ifBlank { get("go") }, applicationCoreLayer(), draft.shared, draft.local)
        semanticObject(draft.advanced)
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
        semanticObject(draft.advanced)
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
        val semanticChanged = runCatching { semanticObject(baseline.advanced) }.getOrNull() != semanticObject(draft.advanced)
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
        try {
            writes.forEach { (key, value) -> localProjectPut(project, key, value) }
            if (draft.shared != baseline.shared) shared.replace(sharedJson)
        } catch (failure: Exception) {
            previous.forEach { (key, value) -> runCatching {
                if (value == null) properties.unsetValue(key) else properties.setValue(key, value)
            } }
            runCatching { shared.replace(previousShared) }
            if (previous.any { (key, value) -> properties.getValue(key) != value } || shared.getState().json != previousShared) {
                GoToolchain.clear()
                if (isDedicatedGoProject(project)) refreshGoSdk(project, restart = true)
                project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION)
            }
            throw failure
        }
        if (publish) reconcileProjectCore(project, diff)
        return diff
    }
    fun reconcileProjectCore(project: Project, diff: GoConfigurationDiff) {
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
    fun semanticObject(text: String): Map<String, Any> = parseObject(text).also {
        val owned = setOf("env", "buildFlags", "PATH", "path", "hints", "semanticTokens", "gofumpt", "local", "codelenses", "vulncheck", "linksInHover", "importShortcut")
        require(it.keys.none { key -> key in owned }) { "Use the corresponding Go controls for owned gopls settings" }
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
                    fun checkedMap(map: Map<*, *>): Map<String, Any> = map.entries.associate { (k, v) ->
                        requireNotNull(k as? String) to requireNotNull(v)
                    }
                    val nested = checkedMap(existing).toMutableMap()
                    merge(nested, checkedMap(value)); into[key] = nested
                } else into[key] = value
            }
        }
        merge(base, runCatching { semanticObject(get("advanced")) }.getOrDefault(emptyMap()))
        if (project != null) merge(base, runCatching { semanticObject(localProjectGet(project, "advanced")) }.getOrDefault(emptyMap()))
        return base
    }
}

class GoProbeConfigurable : Configurable {
    private val defaults = GoProjectDraftFields(null)
    private var defaultBaseline = GoConfigurationLayer()
    private var globalBaseline = emptyMap<String, String>()
    private val go = JBTextField(40)
    private val gopls = JBTextField(40)
    private val delve = GoDelveEditor(null) { "" }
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
    init {
        val listener = object : javax.swing.event.DocumentListener {
            private fun changed() { generation++; status.text = "Use Detect to validate installed tools." }
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = changed()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = changed()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = changed()
        }
        listOf(go, gopls).forEach { it.document.addDocumentListener(listener) }
    }
    override fun getDisplayName() = "Go"
    override fun createComponent(): JComponent = JBScrollPane(GoForm().apply {
        heading("Local tools")
        field("Go executable", executablePicker(go))
        field("gopls executable", executablePicker(gopls))
        full(GoComment("Delve executable (optional). Debug integration is planned, not implemented in this release.")); full(delve)
        full(GoActionPanel().apply {
            add(JButton("Detect Go and gopls").apply { addActionListener { detect(true) } })
            add(JButton("Installation help").apply { addActionListener { installationHelp() } })
        })
        full(status)
        heading("Application defaults (project overrides take precedence)")
        full(defaults.applicationPage())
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
        heading("Inlay hints")
        hints.forEach { (key, box) -> full(withGoHelp(box, hintDescriptions.getValue(key).second)) }
        heading("Advanced gopls settings (JSON)")
        full(goRowsScroll(advanced)); full(GoComment("Additional semantic options only; settings owned by visible controls are rejected."))
        finish(); reset()
    }).apply { border = com.intellij.util.ui.JBUI.Borders.empty(); horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER }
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
            ApplicationManager.getApplication().invokeLater {
                if (ticket == generation && fields.map { it.text.trim() } == initial) {
                    fields.forEachIndexed { i, field -> if (explicit && field.text.trim() == initial[i] && initial[i].isBlank()) found[i]?.let { field.text = it } }
                    status.text = if (found.all { it != null }) "Go and gopls detected" else "Missing or invalid: " + names.filterIndexed { i, _ -> found[i] == null }.joinToString(", ")
                }
            }
        }
    }
    private fun storedFields(): Map<String, String> = linkedMapOf(
        "go" to ProbeSettings.get("go"), "gopls" to configuredGopls().orEmpty(), "dlv" to ProbeSettings.get("dlv"),
        "local" to ProbeSettings.get("local"), "advanced" to ProbeSettings.get("advanced"),
        "gofumpt" to ProbeSettings.enabled("gofumpt").toString(), "semanticTokens" to ProbeSettings.enabled("semanticTokens").toString(),
        "markers" to ProbeSettings.enabled("markers").toString(), "moduleActions" to ProbeSettings.enabled("moduleActions").toString(),
        "autoUnusedImports" to ProbeSettings.autoUnusedImports().toString()
    ) + hints.keys.associate { "hint.$it" to ProbeSettings.hintEnabled(it).toString() }
    private fun editedFields(): Map<String, String> = linkedMapOf(
        "go" to go.text.trim(), "gopls" to gopls.text.trim(), "dlv" to delve.selection,
        "local" to local.text.trim(), "advanced" to advanced.text.trim(),
        "gofumpt" to strict.isSelected.toString(), "semanticTokens" to tokens.isSelected.toString(),
        "markers" to markers.isSelected.toString(), "moduleActions" to moduleActions.isSelected.toString(),
        "autoUnusedImports" to autoUnusedImports.isSelected.toString()
    ) + hints.map { (key, box) -> "hint.$key" to box.isSelected.toString() }.toMap()
    override fun isModified() = defaults.editing() || runCatching { defaults.readLocal() != defaultBaseline }.getOrDefault(true) || editedFields() != globalBaseline
    override fun reset() {
        generation++
        defaultBaseline = ProbeSettings.applicationCoreLayer()
        globalBaseline = storedFields()
        defaults.reset(GoProjectCoreDraft("", true, defaultBaseline, GoConfigurationLayer(), ""))
        go.text = ProbeSettings.get("go"); gopls.text = configuredGopls().orEmpty(); delve.selection = ProbeSettings.get("dlv")
        local.text = ProbeSettings.get("local"); strict.isSelected = ProbeSettings.enabled("gofumpt")
        tokens.isSelected = ProbeSettings.enabled("semanticTokens"); markers.isSelected = ProbeSettings.enabled("markers")
        moduleActions.isSelected = ProbeSettings.enabled("moduleActions")
        autoUnusedImports.isSelected = ProbeSettings.autoUnusedImports()
        hints.forEach { (key, box) -> box.isSelected = ProbeSettings.hintEnabled(key) }
        advanced.text = ProbeSettings.get("advanced"); status.text = "Use Detect to validate installed tools."
    }
    override fun apply() {
        val current = storedFields()
        val edited = editedFields()
        val delta = edited.filter { (key, value) -> globalBaseline[key] != value }
        if (delta.any { (key, value) -> current[key] != globalBaseline[key] && current[key] != value })
            throw ConfigurationException("The same application settings changed elsewhere; reload settings.")
        val desired = current + delta
        val currentDefaults = ProbeSettings.applicationCoreLayer()
        val editedDefaults = try { defaults.readLocal() } catch (e: GoDraftValidation) {
            goFocusDraftField(e); throw ConfigurationException("${e.page}: ${e.message}")
        } catch (e: IllegalArgumentException) {
            throw ConfigurationException(e.message ?: "Invalid application Go defaults.")
        }
        if (editedDefaults != defaultBaseline && currentDefaults != defaultBaseline && currentDefaults != editedDefaults)
            throw ConfigurationException("Application defaults changed; reload settings.")
        val nextDefaults = if (editedDefaults == defaultBaseline) currentDefaults else editedDefaults
        val selectedGo = desired.getValue("go")
        val selectedGopls = desired.getValue("gopls")
        try {
            try { ProbeSettings.semanticObject(desired.getValue("advanced")) }
            catch (e: IllegalArgumentException) { throw GoDraftValidation("Environment", advanced, e) }
            for ((key, field) in listOf("go" to go, "gopls" to gopls, "dlv" to delve)) if (desired.getValue(key).isNotBlank() && !validLocalToolPath(desired.getValue(key)))
                throw GoDraftValidation("Local tools", field, IllegalArgumentException("Tool paths must be absolute local paths"))
            resolveGoConfiguration(selectedGo, nextDefaults, GoConfigurationLayer(), GoConfigurationLayer())
        } catch (e: GoConfigurationValidation) {
            val error = defaults.validation(e); goFocusDraftField(error); throw ConfigurationException("${error.page}: ${error.message}")
        } catch (e: GoDraftValidation) {
            goFocusDraftField(e); throw ConfigurationException("${e.page}: ${e.message}")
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
        if (ProbeSettings.applicationCoreLayer() != currentDefaults || storedFields() != current || editedFields() != edited) throw ConfigurationException("Application settings changed; reload settings.")
        val defaultJson = encodeGoConfigurationLayer(nextDefaults)
        val openProjects = ProjectManager.getInstance().openProjects.filter { !it.isDisposed && isGoProject(it) }
        val previousProjects = openProjects.associateWith { project ->
            try {
                val draft = ProbeSettings.coreDraft(project)
                resolveGoConfiguration(draft.selection.ifBlank { selectedGo }, nextDefaults, draft.shared, draft.local)
            } catch (e: GoConfigurationValidation) {
                val error = defaults.validation(e)
                if (e.origin == GoEnvironmentOrigin.APPLICATION) goFocusDraftField(error)
                throw ConfigurationException("Application defaults conflict with project ${goDisplayText(project.name)} — ${error.page}: ${error.message}")
            } catch (_: IllegalArgumentException) {
                throw ConfigurationException("Application defaults conflict with project ${goDisplayText(project.name)}. Check its Go settings first.")
            }
            runCatching { ProbeSettings.projectConfiguration(project) }.getOrNull()
        }
        val oldPaths = listOf(ProbeSettings.get("go"), configuredGopls().orEmpty())
        val oldConfig = ProbeSettings.configuration()
        val oldMarkers = ProbeSettings.enabled("markers")
        val oldAutoUnusedImports = ProbeSettings.autoUnusedImports()
        if (nextDefaults != currentDefaults) ProbeSettings.put("core.local", defaultJson)
        delta.forEach { (key, value) -> if (key == "gopls") setConfiguredGopls(value) else ProbeSettings.put(key, value) }
        val pathsChanged = oldPaths != listOf(ProbeSettings.get("go"), configuredGopls().orEmpty())
        if (pathsChanged) GoToolchain.clear()
        val otherServerChanged = oldConfig != ProbeSettings.configuration() || oldPaths[1] != configuredGopls().orEmpty()
        previousProjects.forEach { (project, previous) ->
            if (project.isDisposed || !isGoProject(project)) return@forEach
            val diff = if (previous == null) GoConfigurationDiff(true, true, true, true, false) else
                goConfigurationDiff(previous, ProbeSettings.projectConfiguration(project), true, true, otherServerChanged)
            val sdkChanged = diff.launcher
            if (oldAutoUnusedImports != ProbeSettings.autoUnusedImports()) GoEditorDecorations.resetAutoImports(project)
            if (oldMarkers != ProbeSettings.enabled("markers") || otherServerChanged || sdkChanged) GoEditorDecorations.refresh(project)
            if (sdkChanged && isDedicatedGoProject(project)) refreshGoSdk(project, restart = true)
            else ProbeSettings.reconcileProjectCore(project, diff)
        }
        reset()
    }
    override fun disposeUIResources() { generation++; defaults.dispose() }
}
