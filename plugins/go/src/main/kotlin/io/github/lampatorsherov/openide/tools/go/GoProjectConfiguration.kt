package io.github.lampatorsherov.openide.tools.go

import java.io.File
import java.nio.file.Path

/** Persisted intent. No effective state is written back into this model. */
internal enum class GoDependencyMode(val flag: String?) { AUTO(null), VENDOR("vendor"), READONLY("readonly"), MOD("mod") }
internal enum class GoEnvironmentOrigin(val label: String) {
    APPLICATION("application defaults"), PROJECT_SHARED("shared project"), PROJECT_LOCAL("local project"),
    RUN("run override"), PARENT("native parent"), LAUNCHER("selected launcher"), UNKNOWN("Go default / GOENV / unknown")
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
        require(environment.keys.all(::goEnvironmentKeyValid)) { "Invalid environment variable name" }
        require(environment.values.none { it?.contains('\u0000') == true }) { "Invalid environment value" }
        require(environment.keys.none { GoHost.current().key(it) == "GOTOOLCHAIN" }) { "Use the toolchain policy, not an environment override for GOTOOLCHAIN" }
        require(toolchain == null || goToolchainPolicyValid(toolchain)) { "Invalid Go toolchain policy" }
        require((resolutionFlags + buildFlags).none { goFlagName(it) == "mod" }) { "Use dependencyMode for -mod" }
        require(resolutionFlags.map(::goFlagName).distinct().size == resolutionFlags.size) { "Duplicate resolution flag" }
        require(buildFlags.none { goFlagName(it) in resolutionFlags.map(::goFlagName) + "tags" }) { "Resolution flags have a separate owner" }
        // Only flags that affect package resolution are allowed here. Build-only flags belong to buildFlags.
        require(resolutionFlags.all { it.startsWith("-tags=") || it.startsWith("-modfile=") || it.startsWith("-overlay=") || it.startsWith("-compiler=") || it in setOf("-race", "-msan", "-asan", "-trimpath") }) { "Use package resolution flags in -name=value form" }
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
    require(shared.environment.isEmpty() && shared.toolchain == null) { "Environment and toolchain policy are machine-local" }
    require(listOfNotNull(defaults.toolchain, local.toolchain).all { it == "inherit" || goToolchainPolicyValid(it) }) { "Invalid Go toolchain policy" }
    val env = linkedMapOf<String, String?>()
    val inputs = linkedMapOf<String, GoEnvironmentInput>()
    val host = if (windows) GoHost.WINDOWS else GoHost.UNIX
    for ((layer, origin) in listOf(defaults to GoEnvironmentOrigin.APPLICATION, shared to GoEnvironmentOrigin.PROJECT_SHARED,
        local to GoEnvironmentOrigin.PROJECT_LOCAL)) {
        validateGoEnvironment(layer.environment, host)
        for ((key, value) in layer.environment) {
            require(host.key(key) != "GOTOOLCHAIN") { "Use the toolchain policy, not an environment override for GOTOOLCHAIN" }
            env[host.key(key)] = value
            inputs[host.key(key)] = GoEnvironmentInput(origin, value == null)
        }
    }
    val policy = local.toolchain ?: defaults.toolchain
    if (policy != null && policy != "inherit") inputs["GOTOOLCHAIN"] = GoEnvironmentInput(
        if (local.toolchain != null) GoEnvironmentOrigin.PROJECT_LOCAL else GoEnvironmentOrigin.APPLICATION)
    return GoProjectConfiguration(selection, env, policy?.takeUnless { it == "inherit" },
        local.dependencyMode ?: shared.dependencyMode ?: defaults.dependencyMode ?: GoDependencyMode.AUTO,
        local.resolutionFlags ?: shared.resolutionFlags ?: defaults.resolutionFlags.orEmpty(),
        local.buildFlags ?: shared.buildFlags ?: defaults.buildFlags.orEmpty(),
        local.excludedRoots ?: shared.excludedRoots ?: defaults.excludedRoots.orEmpty(), environmentInputs = inputs.toMap())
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
                                        val semantic: Boolean, val autoSync: Boolean) {
    val needsResolution: Boolean get() = launcher || resolution
}
internal fun goConfigurationDiff(old: GoProjectConfiguration, next: GoProjectConfiguration,
                                oldAuto: Boolean, nextAuto: Boolean, semanticChanged: Boolean = false): GoConfigurationDiff =
    GoConfigurationDiff(old.selection != next.selection || old.environment != next.environment || old.toolchain != next.toolchain,
        old.packageFlags != next.packageFlags || old.excludedRoots != next.excludedRoots,
        old.buildFlags != next.buildFlags, semanticChanged, oldAuto != nextAuto)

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
