package io.github.lampatorsherov.openide.tools.go

import java.io.File
import java.nio.file.Path
import java.util.Locale

/** Persisted intent. No effective state is written back into this model. */
internal enum class GoDependencyMode(val flag: String?) { AUTO(null), VENDOR("vendor"), READONLY("readonly"), MOD("mod") }
internal data class GoProjectConfiguration(
    val selection: String = "",
    val environment: Map<String, String?> = emptyMap(),
    val toolchain: String? = null,
    val dependencyMode: GoDependencyMode = GoDependencyMode.AUTO,
    val resolutionFlags: List<String> = emptyList(),
    val buildFlags: List<String> = emptyList(),
    val excludedRoots: List<String> = emptyList(),
) {
    init {
        require(environment.keys.all { it.isNotEmpty() && '=' !in it && '\u0000' !in it }) { "Invalid environment variable name" }
        require(environment.values.none { it?.contains('\u0000') == true }) { "Invalid environment value" }
        require(environment.keys.none { it.equals("GOTOOLCHAIN", true) }) { "Use the toolchain policy, not an environment override for GOTOOLCHAIN" }
        require(toolchain == null || toolchain.isNotBlank()) { "Empty toolchain policy" }
        require(resolutionFlags.none { it == "-mod" || it.startsWith("-mod=") } && buildFlags.none { it == "-mod" || it.startsWith("-mod=") }) { "Use dependencyMode for -mod" }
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
    val env = linkedMapOf<String, String?>()
    for (layer in listOf(defaults, shared, local)) for ((key, value) in layer.environment)
        env[if (windows) key.uppercase(Locale.ROOT) else key] = value
    return GoProjectConfiguration(selection, env, (local.toolchain ?: defaults.toolchain)?.takeUnless { it == "inherit" },
        local.dependencyMode ?: shared.dependencyMode ?: defaults.dependencyMode ?: GoDependencyMode.AUTO,
        local.resolutionFlags ?: shared.resolutionFlags ?: defaults.resolutionFlags.orEmpty(),
        local.buildFlags ?: shared.buildFlags ?: defaults.buildFlags.orEmpty(),
        local.excludedRoots ?: shared.excludedRoots ?: defaults.excludedRoots.orEmpty())
}

/** Full child environment, independent of the platform's implicit parent merging. */
internal fun goProcessEnvironment(config: GoProjectConfiguration, executable: String?,
    overrides: Map<String, String?> = emptyMap(), inherited: Map<String, String> = System.getenv(),
    windows: Boolean = System.getProperty("os.name").startsWith("Windows", true)): Map<String, String> {
    val result = linkedMapOf<String, String>()
    fun key(name: String) = if (windows) name.uppercase(Locale.ROOT) else name
    inherited.forEach { (k, v) -> result[key(k)] = v }
    fun put(k: String, v: String?) { if (v == null) result.remove(key(k)) else result[key(k)] = v }
    config.environment.forEach(::put)
    config.toolchain?.let { put("GOTOOLCHAIN", it) }
    overrides.forEach(::put)
    // gopls invokes "go" by name. Its selected launcher must agree with direct Go invocations.
    if (executable != null) {
        val bin = Path.of(executable).parent?.toString()
        if (bin != null) {
            val path = result[key("PATH")].orEmpty()
            val separator = if (windows) ";" else File.pathSeparator
            val rest = path.split(separator).filter { it.isNotEmpty() && !it.trim('"').equals(bin, windows) }
            put("PATH", (listOf(bin) + rest).joinToString(separator))
        }
    }
    return result
}

internal data class GoInvocation(val executable: String, val environment: Map<String, String>,
                                 val packageFlags: List<String>, val buildFlags: List<String>)
