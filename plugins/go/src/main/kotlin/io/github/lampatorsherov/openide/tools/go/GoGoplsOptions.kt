package io.github.lampatorsherov.openide.tools.go

import com.google.gson.*
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale

internal const val GO_OPTIONS_LIMIT = 512 * 1024
internal val goOptionJson = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create()
internal val goEditorOptions = setOf("gofumpt", "semanticTokens", "local", "hints")
internal val goEditorHints = listOf("assignVariableTypes", "compositeLiteralFields", "compositeLiteralTypes", "constantValues",
    "functionTypeParameters", "ignoredError", "parameterNames", "rangeVariableTypes")
private val protectedOptions = setOf("buildFlags", "env", "path", "vulncheck", "linksInHover", "importShortcut",
    "fileWatcher", "staticcheckProvided", "memoryMode")
private val protectedNames = protectedOptions.map { it.lowercase(Locale.ROOT) }.toSet()

internal fun goOptionsObject(text: String): JsonObject {
    if (text.isBlank()) return JsonObject()
    require(text.length <= GO_OPTIONS_LIMIT) { "gopls settings exceed the size limit" }
    return try { strictObject(text) } catch (_: Exception) {
        throw IllegalArgumentException("Expected one JSON object with unique keys")
    }
}

private val durationPart = Regex("""([0-9]+(?:\.[0-9]*)?|\.[0-9]+)(ns|us|µs|μs|ms|s|m|h)""")
private fun validGoDelay(value: String): Boolean {
    if (value == "0") return true
    if (value.length !in 2..96) return false
    var offset = 0
    var total = BigDecimal.ZERO
    while (offset < value.length) {
        val match = durationPart.matchAt(value, offset) ?: return false
        val factor = when (match.groupValues[2]) {
            "h" -> 3600000000000L
            "m" -> 60000000000L
            "s" -> 1000000000L
            "ms" -> 1000000L
            "ns" -> 1L
            else -> 1000L
        }
        total += match.groupValues[1].toBigDecimal() * factor.toBigDecimal()
        offset = match.range.last + 1
    }
    return total <= Long.MAX_VALUE.toBigDecimal()
}

private fun JsonElement.stringValue() = isJsonPrimitive && asJsonPrimitive.isString
private fun JsonElement.booleanValue() = isJsonPrimitive && asJsonPrimitive.isBoolean
private fun JsonElement.nonNegativeInt() = isJsonPrimitive && asJsonPrimitive.isNumber && (asString.toLongOrNull() ?: -1) >= 0
private fun JsonElement.flags() = isJsonObject && asJsonObject.entrySet().all { (key, item) ->
    key.isNotBlank() && key.length <= 160 && key.none { it.isISOControl() || it == '<' } && item.booleanValue()
}
internal fun goOptionKey(key: String): String = if (key.startsWith('"')) JsonParser.parseString(key).asString else key
private fun reservedLens(key: String) = key.contains("vuln", ignoreCase = true)

internal fun GoGoplsOption.lockReason(key: String? = null): String? = when {
    name == "env" -> "Managed in Environment. Process variables are never exported."
    name == "buildFlags" -> "Managed in Build and Dependencies. See Effective JSON for the resolved flags."
    name in setOf("analyses", "staticcheck") -> "Managed in Analyzers."
    name == "staticcheckProvided" -> "Internal server state."
    name == "memoryMode" || deprecated.isNotBlank() -> deprecated.ifBlank { "Obsolete server option." }
    name.lowercase(Locale.ROOT) in protectedNames || name == "codelenses" && key != null && reservedLens(key) ->
        "Locked by Go Tools policy."
    type !in setOf("bool", "enum", "string", "time.Duration", "int64", "int", "[]string", "map[string]bool", "map[enum]bool") ||
        type == "enum" && values.isEmpty() || type == "map[enum]bool" && key == null -> "Use Advanced JSON for this server type."
    else -> null
}

/** Enforce owned keys even when api-json is unavailable. Preserve unknown Advanced options. */
internal fun checkGoOptions(obj: JsonObject, project: Boolean, schema: GoGoplsSchema? = null, importing: Boolean = false) {
    for ((key, v) in obj.entrySet()) {
        val canonical = key.lowercase(Locale.ROOT)
        val owned = "Use the corresponding Go controls for owned gopls settings"
        require(key.isNotBlank() && key.none { it.isISOControl() || it == '<' } && key.length <= 160)
        require(canonical !in protectedNames && canonical.substringAfterLast('.') !in protectedNames) { owned }
        val additionalHints = key == "hints" && v.flags() && v.asJsonObject.keySet().none { it in goEditorHints }
        require(additionalHints || goEditorOptions.none { it.equals(key, true) && (key != it || !project) }) { owned }
        if (canonical == "codelenses") require(key == "codelenses" && v.flags() &&
            v.asJsonObject.keySet().none(::reservedLens)) { owned }
        val option = schema?.options?.get(key)
        if (importing) require(option != null && option.deprecated.isBlank()) { "Unknown or deprecated gopls option: $key" }
        val type = option?.type ?: when (key) {
            "diagnosticsDelay", "completionBudget" -> "time.Duration"
            "diagnosticsTrigger" -> "enum"
            "analysisProgressReporting", "semanticTokens", "staticcheck", "gofumpt", "expandWorkspaceToModule",
            "usePlaceholders", "experimentalPostfixCompletions", "completeFunctionCalls", "newGoFileHeader",
            "renameMovesSubpackages", "verboseOutput" -> "bool"
            "local", "linkTarget" -> "string"
            "analyses", "hints", "annotations", "semanticTokenTypes", "semanticTokenModifiers" -> "map[string]bool"
            "directoryFilters", "workspaceFiles", "templateExtensions", "standaloneTags" -> "[]string"
            "memoryLimit", "maxFileCacheBytes" -> "int64"
            else -> ""
        }
        val ok = when (type) {
            "bool" -> v.booleanValue()
            "string" -> v.stringValue()
            "int", "int64" -> v.nonNegativeInt()
            "time.Duration" -> v.stringValue() && validGoDelay(v.asString)
            "enum" -> option?.values?.any { JsonParser.parseString(it.value) == v }
                ?: (v.stringValue() && v.asString in setOf("Edit", "Save"))
            "[]string" -> v.isJsonArray && v.asJsonArray.all { it.stringValue() &&
                (key != "directoryFilters" || it.asString.firstOrNull() in listOf('+', '-')) }
            "map[string]bool", "map[enum]bool" -> v.flags()
            else -> !importing && !v.isJsonNull
        }
        require(ok) { "Invalid $key value. Expected $type" }
        if (importing && option != null && v.isJsonObject) {
            val known = when {
                key == "analyses" -> schema.analyzers.map { it.name }.toSet()
                option.keys.isNotEmpty() -> option.keys.map { goOptionKey(it.value) }.toSet()
                else -> null
            }
            require(known == null || known.containsAll(v.asJsonObject.keySet())) { "Unknown entry in $key" }
        }
    }
}

internal data class GoOptionRow(val option: GoGoplsOption, val child: String? = null, val metadata: GoGoplsChoice? = null) {
    val name = option.name
    val id = if (child == null) name else "$name.$child"
    val group = option.group.removePrefix("ui.").ifBlank { "Other" }
    val editorOwned = name in goEditorOptions && (name != "hints" || child in goEditorHints)
    val reason = option.lockReason(child)
    val type = if (child == null) option.type else "bool"
    val default = if (name == "staticcheck") "Server subset" else metadata?.default ?: option.default
    fun value(obj: JsonObject): JsonElement? = if (child == null) obj.get(name) else obj.getAsJsonObject(name)?.get(child)
    fun edit(obj: JsonObject, value: JsonElement?): JsonObject {
        require(reason == null)
        val changed = obj.deepCopy()
        val map = if (child == null) changed else changed.getAsJsonObject(name) ?: JsonObject().also { changed.add(name, it) }
        if (value == null) {
            map.remove(child ?: name)
            if (child != null && map.size() == 0) changed.remove(name)
        } else map.add(child ?: name, value)
        return changed
    }
    fun parse(text: String): JsonElement = when (type) {
        "bool" -> JsonPrimitive(text.toBooleanStrict())
        "enum" -> JsonParser.parseString(option.values.single { it.value == text }.value)
        "int", "int64" -> JsonPrimitive(requireNotNull(text.trim().toLongOrNull()) { "Enter an integer" })
        "[]string" -> JsonArray().apply { if (text.isNotEmpty()) text.lines().forEach { add(it) } }
        else -> JsonPrimitive(text)
    }
}
internal fun GoGoplsSchema.optionRows(): List<GoOptionRow> = options.values.flatMap { option ->
    if (option.type == "map[enum]bool" && option.keys.isNotEmpty())
        option.keys.map { GoOptionRow(option, goOptionKey(it.value), it) }
    else listOf(GoOptionRow(option))
}

internal fun readGoOptions(path: Path): String {
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
    val data = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(GO_OPTIONS_LIMIT + 1) }
    require(data.size <= GO_OPTIONS_LIMIT)
    return data.decodeToString(throwOnInvalidSequence = true)
}

internal fun exportGoOptions(path: Path, text: String) {
    val data = text.toByteArray()
    require(data.size <= GO_OPTIONS_LIMIT)
    Files.write(path, data, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
}
