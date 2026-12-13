package io.github.lampatorsherov.openide.tools.go

import com.google.gson.Gson
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import java.util.Locale

/** Only explicitly shared flags/exclusions are saved here. Local environment and SDK never enter this file. */
@Service(Service.Level.PROJECT)
@State(name = "GoToolsSharedConfiguration", storages = [Storage("goTools.xml")])
internal class GoSharedConfiguration : PersistentStateComponent<GoSharedConfiguration.Data> {
    class Data { var json: String = "" }
    @Volatile private var data = Data()
    override fun getState(): Data = data
    override fun loadState(state: Data) { data = state }
    fun replace(json: String) { data = Data().apply { this.json = json } }
}

internal enum class GoStoredLayer(val label: String) {
    APPLICATION("Application defaults"), PROJECT_LOCAL("Project-local settings"), PROJECT_SHARED("Shared project settings")
}
internal enum class GoStoredLayerProblem(val label: String) {
    MALFORMED("Invalid JSON or field type"), UNSUPPORTED("Unknown or unsupported settings format")
}
internal class GoStoredLayerFailure(val layer: GoStoredLayer, val raw: String, val problem: GoStoredLayerProblem) :
    IllegalArgumentException("${layer.label}: ${problem.label}")

internal fun readGoStoredLayer(layer: GoStoredLayer, raw: String): GoConfigurationLayer {
    val fields = try { ProbeSettings.parseObject(raw) } catch (_: IllegalArgumentException) {
        throw GoStoredLayerFailure(layer, raw, GoStoredLayerProblem.MALFORMED)
    }
    val shared = layer == GoStoredLayer.PROJECT_SHARED
    if (!fields.keys.all { it in goAllowedLayerFields(shared) })
        throw GoStoredLayerFailure(layer, raw, GoStoredLayerProblem.UNSUPPORTED)
    return try { decodeGoConfigurationLayer(raw, shared) } catch (_: IllegalArgumentException) {
        throw GoStoredLayerFailure(layer, raw, GoStoredLayerProblem.MALFORMED)
    }
}
private fun goAllowedLayerFields(shared: Boolean) = setOf("dependencyMode", "resolutionFlags", "buildFlags", "excludedRoots") +
    if (shared) emptySet() else setOf("env", "unsetEnv", "toolchain")

internal fun decodeGoConfigurationLayer(json: String, shared: Boolean = false): GoConfigurationLayer {
    val fields = ProbeSettings.parseObject(json)
    val allowed = goAllowedLayerFields(shared)
    require(fields.keys.all { it in allowed }) { "Unknown or local-only Go configuration field" }
    fun string(key: String) = fields[key]?.let { require(it is String); it }
    fun strings(key: String): List<String>? = fields[key]?.let { value ->
        require(value is List<*>); value.map { require(it is String); it }
    }
    val env = linkedMapOf<String, String?>()
    fields["env"]?.let { value ->
        require(value is Map<*, *>)
        value.forEach { (key, entry) -> require(key is String && entry is String); env[key] = entry }
    }
    strings("unsetEnv").orEmpty().forEach { require(it !in env) { "Conflicting env/unsetEnv entries" }; env[it] = null }
    return GoConfigurationLayer(env, string("toolchain"), string("dependencyMode")?.let { GoDependencyMode.valueOf(it.uppercase(Locale.ROOT)) },
        strings("resolutionFlags"), strings("buildFlags"), strings("excludedRoots"))
}
internal fun encodeGoConfigurationLayer(layer: GoConfigurationLayer, shared: Boolean = false): String {
    require(!shared || layer.environment.isEmpty() && layer.toolchain == null) { "Shared Go settings cannot contain environment or toolchain policy" }
    val fields = linkedMapOf<String, Any>()
    if (layer.environment.isNotEmpty()) {
        fields["env"] = layer.environment.filterValues { it != null }
        fields["unsetEnv"] = layer.environment.filterValues { it == null }.keys
    }
    layer.toolchain?.let { fields["toolchain"] = it }
    layer.dependencyMode?.let { fields["dependencyMode"] = it.name.lowercase(Locale.ROOT) }
    layer.resolutionFlags?.let { fields["resolutionFlags"] = it }
    layer.buildFlags?.let { fields["buildFlags"] = it }
    layer.excludedRoots?.let { fields["excludedRoots"] = it }
    return if (fields.isEmpty()) "" else Gson().toJson(fields)
}
