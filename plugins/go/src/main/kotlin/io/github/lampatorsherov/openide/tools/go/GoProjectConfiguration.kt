package io.github.lampatorsherov.openide.tools.go

import java.io.File
import java.nio.file.Path
import java.util.UUID

/** Persisted intent. No effective state is written back into this model. */
internal enum class GoDependencyMode(val flag: String?) { AUTO(null), VENDOR("vendor"), READONLY("readonly"), MOD("mod") }
internal enum class GoEnvironmentOrigin(val label: String) {
    APPLICATION("application defaults"), PROJECT_SHARED("shared project"), PROJECT_LOCAL("local project"),
    RUN("run override"), PARENT("native parent"), LAUNCHER("selected launcher"), UNKNOWN("Go default / GOENV / unknown")
}
internal enum class GoConfigurationField { ENVIRONMENT, TOOLCHAIN, RESOLUTION_FLAGS, BUILD_FLAGS, FLAG_CONFLICT }
internal class GoConfigurationValidation(val field: GoConfigurationField, message: String,
    val origin: GoEnvironmentOrigin? = null, val key: String? = null, cause: Throwable? = null) : IllegalArgumentException(message, cause)
private fun goConfigRequire(condition: Boolean, field: GoConfigurationField, message: String) {
    if (!condition) throw GoConfigurationValidation(field, message)
}
internal data class GoEnvironmentInput(val origin: GoEnvironmentOrigin, val unset: Boolean = false)

internal data class GoProjectConfiguration(
    val selection: String = "",
    val environment: Map<String, String?> = emptyMap(),
    val toolchain: String? = null,
    val dependencyMode: GoDependencyMode = GoDependencyMode.AUTO,
    val resolutionFlags: List<String> = emptyList(),
    val buildFlags: List<String> = emptyList(),
    val excludedRoots: List<String> = emptyList(),
    val delveSelection: String = "",
    val environmentInputs: Map<String, GoEnvironmentInput> = emptyMap(),
) {
    init {
        goConfigRequire(environment.keys.all(::goEnvironmentKeyValid), GoConfigurationField.ENVIRONMENT, "Invalid environment variable name")
        goConfigRequire(environment.values.none { it?.contains('\u0000') == true }, GoConfigurationField.ENVIRONMENT, "Invalid environment value")
        goConfigRequire(environment.keys.none { GoHost.current().key(it) == "GOTOOLCHAIN" }, GoConfigurationField.TOOLCHAIN, "Use the toolchain policy, not an environment override for GOTOOLCHAIN")
        goConfigRequire(toolchain == null || goToolchainPolicyValid(toolchain), GoConfigurationField.TOOLCHAIN, "Invalid Go toolchain policy")
        try { validateGoCompileFlags(GoExecutionKind.BUILD, resolutionFlags) }
        catch (e: IllegalArgumentException) { throw GoConfigurationValidation(GoConfigurationField.RESOLUTION_FLAGS, e.message ?: "Invalid resolution flags", cause = e) }
        try { validateGoCompileFlags(GoExecutionKind.BUILD, buildFlags) }
        catch (e: IllegalArgumentException) { throw GoConfigurationValidation(GoConfigurationField.BUILD_FLAGS, e.message ?: "Invalid build flags", cause = e) }
        goConfigRequire(resolutionFlags.none { goFlagName(it) == "mod" }, GoConfigurationField.RESOLUTION_FLAGS, "Use dependency mode for -mod")
        goConfigRequire(buildFlags.none { goFlagName(it) == "mod" }, GoConfigurationField.BUILD_FLAGS, "Use dependency mode for -mod")
        goConfigRequire(resolutionFlags.map(::goFlagName).distinct().size == resolutionFlags.size, GoConfigurationField.RESOLUTION_FLAGS, "Duplicate resolution flag")
        goConfigRequire(buildFlags.none { goFlagName(it) == "tags" }, GoConfigurationField.BUILD_FLAGS, "Use the dedicated build tags field")
        // Only flags that affect package resolution are allowed here. Build-only flags belong to buildFlags.
        goConfigRequire(resolutionFlags.all { it.startsWith("-tags=") || it.startsWith("-modfile=") || it.startsWith("-overlay=") || it.startsWith("-compiler=") || it in setOf("-race", "-race=true", "-race=false", "-msan", "-asan", "-trimpath") }, GoConfigurationField.RESOLUTION_FLAGS, "Use package resolution flags in -name=value form")
        goConfigRequire(buildFlags.none { goFlagName(it) in resolutionFlags.map(::goFlagName) }, GoConfigurationField.FLAG_CONFLICT, "Resolution flags have a separate owner")
        goConfigRequire(buildFlags.none { goFlagName(it) in goResolutionFlagNames }, GoConfigurationField.BUILD_FLAGS, "Use resolution flags for package graph options")
    }
    val packageFlags: List<String> get() = resolutionFlags + listOfNotNull(dependencyMode.flag?.let { "-mod=$it" })
}

/** Overrides are stored separately from resolved values. Null map values mean explicitly unset. */
internal data class GoConfigurationLayer(
    val environment: Map<String, String?> = emptyMap(),
    val toolchain: String? = null, // null = inherit lower layer; "inherit" = remove the project override
    val dependencyMode: GoDependencyMode? = null,
    val resolutionFlags: List<String>? = null,
    val buildFlags: List<String>? = null,
    val excludedRoots: List<String>? = null,
)
internal fun resolveGoConfiguration(selection: String, defaults: GoConfigurationLayer, shared: GoConfigurationLayer,
                                    local: GoConfigurationLayer, windows: Boolean = System.getProperty("os.name").startsWith("Windows", true)): GoProjectConfiguration {
    if (shared.environment.isNotEmpty()) throw GoConfigurationValidation(GoConfigurationField.ENVIRONMENT, "Environment is machine-local", GoEnvironmentOrigin.PROJECT_SHARED)
    if (shared.toolchain != null) throw GoConfigurationValidation(GoConfigurationField.TOOLCHAIN, "Toolchain policy is machine-local", GoEnvironmentOrigin.PROJECT_SHARED)
    val env = linkedMapOf<String, String?>()
    val inputs = linkedMapOf<String, GoEnvironmentInput>()
    val host = if (windows) GoHost.WINDOWS else GoHost.UNIX
    for ((layer, origin) in listOf(defaults to GoEnvironmentOrigin.APPLICATION, shared to GoEnvironmentOrigin.PROJECT_SHARED,
        local to GoEnvironmentOrigin.PROJECT_LOCAL)) {
        if (layer.toolchain?.let { it != "inherit" && !goToolchainPolicyValid(it) } == true)
            throw GoConfigurationValidation(GoConfigurationField.TOOLCHAIN, "Invalid Go toolchain policy", origin)
        val seen = hashSetOf<String>()
        for ((key, value) in layer.environment) {
            val normalized = host.key(key)
            if (!goEnvironmentKeyValid(key) || value?.contains('\u0000') == true || !seen.add(normalized))
                throw GoConfigurationValidation(GoConfigurationField.ENVIRONMENT, "Invalid or duplicate environment entry", origin, normalized)
            if (normalized == "GOTOOLCHAIN") throw GoConfigurationValidation(GoConfigurationField.TOOLCHAIN, "Use the toolchain policy, not an environment override for GOTOOLCHAIN", origin)
            env[host.key(key)] = value
            inputs[host.key(key)] = GoEnvironmentInput(origin, value == null)
        }
    }
    val policy = local.toolchain ?: defaults.toolchain
    if (policy != null && policy != "inherit") inputs["GOTOOLCHAIN"] = GoEnvironmentInput(
        if (local.toolchain != null) GoEnvironmentOrigin.PROJECT_LOCAL else GoEnvironmentOrigin.APPLICATION)
    val resolutionOrigin = when { local.resolutionFlags != null -> GoEnvironmentOrigin.PROJECT_LOCAL; shared.resolutionFlags != null -> GoEnvironmentOrigin.PROJECT_SHARED; else -> GoEnvironmentOrigin.APPLICATION }
    val buildOrigin = when { local.buildFlags != null -> GoEnvironmentOrigin.PROJECT_LOCAL; shared.buildFlags != null -> GoEnvironmentOrigin.PROJECT_SHARED; else -> GoEnvironmentOrigin.APPLICATION }
    return try { GoProjectConfiguration(selection, env, policy?.takeUnless { it == "inherit" },
        local.dependencyMode ?: shared.dependencyMode ?: defaults.dependencyMode ?: GoDependencyMode.AUTO,
        local.resolutionFlags ?: shared.resolutionFlags ?: defaults.resolutionFlags.orEmpty(),
        local.buildFlags ?: shared.buildFlags ?: defaults.buildFlags.orEmpty(),
        local.excludedRoots ?: shared.excludedRoots ?: defaults.excludedRoots.orEmpty(), environmentInputs = inputs.toMap()) }
    catch (e: GoConfigurationValidation) {
        val field = if (e.field == GoConfigurationField.FLAG_CONFLICT) {
            if (resolutionOrigin == GoEnvironmentOrigin.PROJECT_LOCAL && buildOrigin != GoEnvironmentOrigin.PROJECT_LOCAL) GoConfigurationField.RESOLUTION_FLAGS else GoConfigurationField.BUILD_FLAGS
        } else e.field
        val origin = when (field) { GoConfigurationField.RESOLUTION_FLAGS -> resolutionOrigin; GoConfigurationField.BUILD_FLAGS -> buildOrigin; else -> e.origin }
        throw GoConfigurationValidation(field, e.message ?: "Invalid Go configuration", origin, e.key, e)
    }
}

/** Full child environment, independent of the platform's implicit parent merging. */
internal fun goProcessEnvironment(config: GoProjectConfiguration, executable: String?,
    overrides: Map<String, String?> = emptyMap(), inherited: Map<String, String> = System.getenv(),
    windows: Boolean = System.getProperty("os.name").startsWith("Windows", true)): Map<String, String> {
    val result = linkedMapOf<String, String>()
    val host = if (windows) GoHost.WINDOWS else GoHost.UNIX
    validateGoEnvironment(config.environment, host)
    validateGoEnvironment(overrides, host)
    fun key(name: String) = host.key(name)
    inherited.forEach { (k, v) -> result[key(k)] = v }
    fun put(k: String, v: String?) { if (v == null) result.remove(key(k)) else result[key(k)] = v }
    config.environment.forEach(::put)
    config.toolchain?.let { put("GOTOOLCHAIN", it) }
    overrides.forEach(::put)
    // gopls invokes "go" by name. Its selected launcher must agree with direct Go invocations.
    if (executable != null) {
        val bin = Path.of(executable).parent?.toString()
        if (bin != null) {
            val path = result[key("PATH")]
            val separator = if (windows) ";" else File.pathSeparator
            // Keep the remaining PATH verbatim (including relative/empty entries).
            // Only avoid prefixing a directory that is already first.
            val first = path?.substringBefore(separator)?.let { if (windows) it.removeSurrounding("\"") else it }
            if (first != bin) put("PATH", if (path.isNullOrEmpty()) bin else "$bin$separator$path")
        }
    }
    return result
}

/** These origins describe inputs, not inferred provenance of equal observed Go values. */
internal fun goInvocationInputs(config: GoProjectConfiguration, inherited: Map<String, String>, overrides: Map<String, String?>,
                                host: GoHost = GoHost.current()): Map<String, GoEnvironmentInput> = buildMap {
    inherited.keys.forEach { put(host.key(it), GoEnvironmentInput(GoEnvironmentOrigin.PARENT)) }
    putAll(config.environmentInputs)
    config.environment.forEach { (key, value) ->
        if (host.key(key) !in config.environmentInputs) put(host.key(key), GoEnvironmentInput(GoEnvironmentOrigin.PROJECT_LOCAL, value == null))
    }
    overrides.forEach { (key, value) -> put(host.key(key), GoEnvironmentInput(GoEnvironmentOrigin.RUN, value == null)) }
    put("PATH", GoEnvironmentInput(GoEnvironmentOrigin.LAUNCHER))
}

internal enum class GoCommandIntent { ENV, WORK_EDIT, MODULE_LIST, PACKAGE_LIST, LSP, BUILD, RUN, TEST, TOOL }

internal fun goFlagsFor(intent: GoCommandIntent, packageFlags: List<String>, buildFlags: List<String> = emptyList()): List<String> =
    when (intent) {
        GoCommandIntent.ENV, GoCommandIntent.WORK_EDIT, GoCommandIntent.TOOL -> emptyList()
        GoCommandIntent.MODULE_LIST -> packageFlags.filter { it.startsWith("-mod=") || it.startsWith("-modfile=") }
        GoCommandIntent.PACKAGE_LIST, GoCommandIntent.LSP -> packageFlags
        GoCommandIntent.BUILD, GoCommandIntent.RUN, GoCommandIntent.TEST -> packageFlags + buildFlags
    }

internal data class GoInvocation(val executable: String, val environment: Map<String, String>,
                                 val packageFlags: List<String>, val buildFlags: List<String>,
                                 val environmentInputs: Map<String, GoEnvironmentInput> = emptyMap()) {
    fun flags(intent: GoCommandIntent): List<String> = goFlagsFor(intent, packageFlags, buildFlags)
    /** Args are assembled by the command owner; do not append flags a second time. */
    fun command(intent: GoCommandIntent, cwd: Path, args: List<String>, context: Path = cwd): GoCommandInvocation =
        GoCommandInvocation(intent, executable, cwd, context, args.toList(), environment)
}
internal data class GoCommandInvocation(val intent: GoCommandIntent, val executable: String, val cwd: Path,
    val context: Path, val arguments: List<String>, val environment: Map<String, String>) {
    val argv: List<String> get() = listOf(executable) + arguments
}

/** Classify the effective intent, never a resolved snapshot or observation generation. */
internal data class GoConfigurationDiff(val launcher: Boolean, val resolution: Boolean, val build: Boolean,
                                        val semantic: Boolean, val autoSync: Boolean, val provenance: Boolean = false) {
    val needsResolution: Boolean get() = launcher || resolution
}
internal fun goConfigurationDiff(old: GoProjectConfiguration, next: GoProjectConfiguration,
                                oldAuto: Boolean, nextAuto: Boolean, semanticChanged: Boolean = false): GoConfigurationDiff =
    GoConfigurationDiff(old.selection != next.selection || old.environment != next.environment || old.toolchain != next.toolchain,
        old.packageFlags != next.packageFlags || old.excludedRoots != next.excludedRoots,
        old.buildFlags != next.buildFlags, semanticChanged, oldAuto != nextAuto, old.environmentInputs != next.environmentInputs)

/** Never remove a surviving owner or a newer local storage revision. */
internal fun goRunStorageMayRemove(active: Boolean, expected: String, current: String): Boolean =
    !active && expected.isNotEmpty() && expected == current

/** Detached project-local draft; observations are deliberately absent. */
internal data class GoProjectCoreDraft(val selection: String, val autoSync: Boolean,
                                      val local: GoConfigurationLayer, val shared: GoConfigurationLayer,
                                      val advanced: String, val delveSelection: String = "")

/** Observed state, not assumptions based on whether a native commit returned. */
internal fun <T> goCommitObservation(before: T, requested: T, actual: T): String = when (actual) {
    before -> "unchanged"
    requested -> "requested"
    else -> "other"
}

internal fun <M, R> goCanRetryRoots(owners: Set<M>, before: Set<R>, requested: Set<R>, actual: Set<R>,
                                   owner: (R) -> M): Boolean {
    val old = before.groupBy(owner)
    val next = requested.groupBy(owner)
    val now = actual.groupBy(owner)
    return owners.all { module ->
        val observed = now[module].orEmpty().toSet()
        observed == old[module].orEmpty().toSet() || observed == next[module].orEmpty().toSet()
    }
}

internal fun goProjectCommitObservation(before: GoProjectCoreDraft, requested: GoProjectCoreDraft, actual: GoProjectCoreDraft): String = listOf(
    "SDK" to goCommitObservation(before.selection, requested.selection, actual.selection),
    "Delve" to goCommitObservation(before.delveSelection, requested.delveSelection, actual.delveSelection),
    "auto-sync" to goCommitObservation(before.autoSync, requested.autoSync, actual.autoSync),
    "shared" to goCommitObservation(before.shared, requested.shared, actual.shared),
    "local" to goCommitObservation(before.local, requested.local, actual.local),
    "semantic" to goCommitObservation(before.advanced, requested.advanced, actual.advanced)
).joinToString(", ") { (key, state) -> "$key=$state" }

/** Local values never enter the run XML. Immutable maps are replaced, not edited in-place. */
internal data class GoRunLocalState(val selection: String = "", val policy: String = "",
                                   val environment: Map<String, String?> = emptyMap(),
                                   val runtimeEnvironment: Map<String, String?> = emptyMap(),
                                   val privateIntent: Map<String, String> = emptyMap(), val delveSelection: String = "",
                                   val replacementConsent: String = "", val pickedPackage: GoPickedPackage? = null,
                                   val testShards: List<GoTestShard> = emptyList())

/** Cache only the latest editor draft; no secret-derived hashes are written into XML. */
internal class GoRunDraftRevision {
    private data class Draft(val base: String, val state: GoRunLocalState, val reset: Boolean)
    private var previous: Draft? = null
    private var token = ""
    fun revision(base: String, state: GoRunLocalState, reset: Boolean): String {
        val next = Draft(base, state, reset)
        if (previous != next) { previous = next; token = newGoRunLocalId() }
        return token
    }
}

internal fun newGoRunLocalId(): String = UUID.randomUUID().toString()
internal fun validGoRunLocalId(id: String?): String? = id?.takeIf {
    runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false)
}
internal fun goRunTemplateState(local: GoRunLocalState): GoRunLocalState = local.copy(replacementConsent = "", testShards = emptyList())
internal fun goRunLocalBindingMatches(owner: String, revision: String, storedOwner: String?, storedRevision: String?): Boolean =
    owner == storedOwner && revision == storedRevision
