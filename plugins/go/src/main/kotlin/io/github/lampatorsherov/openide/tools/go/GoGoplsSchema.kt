package io.github.lampatorsherov.openide.tools.go

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class GoGoplsChoice(val value: String, val doc: String, val default: String, val status: String)
internal data class GoGoplsOption(val name: String, val type: String, val default: String, val doc: String,
                                 val group: String, val status: String, val deprecated: String,
                                 val values: List<GoGoplsChoice>, val keys: List<GoGoplsChoice>)
internal enum class GoAnalyzerSource(val label: String) {
    GO("Go Analysis"), STATICCHECK("Staticcheck"), MODERNIZE("Modernize"), GOPLS("gopls"), OTHER("Other");

    companion object {
        // Metadata only. Never fetch the URL or infer a rule family from its name.
        fun fromUrl(url: String): GoAnalyzerSource {
            val passes = "https://pkg.go.dev/golang.org/x/tools/go/analysis/passes/"
            return when {
                url.startsWith("https://staticcheck.dev/") -> STATICCHECK
                url.substringBefore('#').substringBefore('?') == passes + "modernize" -> MODERNIZE
                url.startsWith(passes) -> GO
                url.startsWith("https://pkg.go.dev/golang.org/x/tools/gopls/") -> GOPLS
                else -> OTHER
            }
        }
    }
}

internal data class GoGoplsAnalyzer(val name: String, val default: Boolean, val doc: String, val url: String) {
    val source = GoAnalyzerSource.fromUrl(url)
}

internal enum class GoAnalyzerState(val label: String) {
    ALL("All"), ENABLED("Enabled"), DISABLED("Disabled"), OVERRIDDEN("Overridden")
}

internal data class GoAnalyzerRow(val rule: GoGoplsAnalyzer, val override: Boolean?, val enabled: Boolean, val origin: String) {
    fun summary(): String {
        val choice = when (override) { true -> "On"; false -> "Off"; null -> "Inherit" }
        val effective = if (enabled) "On" else "Off"
        return listOf(rule.name, "Override  $choice", "Effective  $effective", "From  $origin", "Source  " + rule.source.label).joinToString("  ·  ")
    }

    fun matches(query: String, source: GoAnalyzerSource?, state: GoAnalyzerState): Boolean =
        (source == null || rule.source == source) &&
        when (state) {
            GoAnalyzerState.ALL -> true
            GoAnalyzerState.ENABLED -> enabled
            GoAnalyzerState.DISABLED -> !enabled
            GoAnalyzerState.OVERRIDDEN -> override != null
        } && (query.isBlank() || rule.name.contains(query, true) || rule.doc.contains(query, true))
}
internal data class GoGoplsFeature(val name: String, val default: Boolean, val doc: String, val status: String,
                                  val fileType: String, val title: String)
internal data class GoGoplsSchema(val options: Map<String, GoGoplsOption>, val analyzers: List<GoGoplsAnalyzer>,
                                 val hints: List<GoGoplsFeature>, val lenses: List<GoGoplsFeature>)

private const val SCHEMA_LIMIT = 4 * 1024 * 1024

// Reject ambiguous JSON before editing. A normal Gson tree silently keeps the last duplicate.
internal fun strictObject(text: String): JsonObject {
    JsonReader(StringReader(text)).use { reader ->
        reader.strictness = Strictness.STRICT
        reader.nestingLimit = 64
        fun visit() {
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    val names = mutableSetOf<String>()
                    reader.beginObject()
                    while (reader.hasNext()) { require(names.add(reader.nextName())); visit() }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    while (reader.hasNext()) visit()
                    reader.endArray()
                }
                else -> reader.skipValue()
            }
        }
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        visit()
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }
    return JsonParser.parseString(text).asJsonObject
}

private fun JsonObject.string(key: String): String {
    val value = get(key) ?: return ""
    require(value.isJsonPrimitive && value.asJsonPrimitive.isString)
    return value.asString
}

private fun JsonObject.entriesOf(key: String): List<JsonObject> {
    val items = get(key)?.takeUnless(JsonElement::isJsonNull)?.asJsonArray ?: return emptyList()
    require(items.size() <= 4096)
    return items.map { it.asJsonObject }
}

private fun JsonObject.id(field: String = "Name"): String = string(field).also { name ->
    require(name.length in 1..160 && name.none { it.isWhitespace() || it.isISOControl() || it == '<' })
}

internal fun parseGoGoplsSchema(text: String): GoGoplsSchema {
    require(text.length <= SCHEMA_LIMIT)
    val root = strictObject(text)
    fun JsonObject.choices(key: String, field: String) = entriesOf(key).map {
        GoGoplsChoice(it.string(field), it.string("Doc"), it.string("Default"), it.string("Status"))
    }
    val options = root.getAsJsonObject("Options").entriesOf("User").map { option ->
        GoGoplsOption(option.id(), option.string("Type").also { require(it.isNotBlank()) },
            option.string("Default"), option.string("Doc"), option.string("Hierarchy"), option.string("Status"),
            option.string("DeprecationMessage"), option.choices("EnumValues", "Value"),
            option.get("EnumKeys")?.takeUnless(JsonElement::isJsonNull)?.asJsonObject?.choices("Keys", "Name").orEmpty())
    }
    val byName = options.associateBy { it.name }
    require(byName.size == options.size && byName["analyses"]?.type == "map[string]bool")
    fun JsonObject.defaultEnabled(): Boolean {
        val flag = requireNotNull(getAsJsonPrimitive("Default"))
        require(flag.isBoolean)
        return flag.asBoolean
    }
    fun features(group: String, key: String) = root.entriesOf(group).map {
        GoGoplsFeature(it.id(key), it.defaultEnabled(), it.string("Doc"), it.string("Status"),
            it.string("FileType"), it.string("Title"))
    }
    val analyzers = root.entriesOf("Analyzers").map {
        GoGoplsAnalyzer(it.id(), it.defaultEnabled(), it.string("Doc"), it.string("URL"))
    }
    require(analyzers.isNotEmpty() && analyzers.distinctBy { it.name }.size == analyzers.size)
    return GoGoplsSchema(byName, analyzers.sortedBy { it.name.lowercase() },
        features("Hints", "Name"), features("Lenses", "Lens"))
}

internal data class GoGoplsSnapshot(val path: Path, val stamp: GoSdkFileStamp, val schema: GoGoplsSchema)

/** Per settings view. Recheck the file even when the path string has not changed. */
internal fun loadGoGoplsSchema(path: Path, inherited: Map<String, String>, cached: GoGoplsSnapshot?,
                               checkCanceled: () -> Unit): GoGoplsSnapshot {
    checkCanceled()
    require(path.isAbsolute)
    val stamp = requireNotNull(goSdkFileStamp(path))
    if (cached != null && cached.path == path && cached.stamp == stamp) return cached
    val process = ProcessBuilder(path.toString(), "api-json").directory(path.parent.toFile()).apply {
        environment().apply { clear(); putAll(inherited) }
        redirectError(ProcessBuilder.Redirect.DISCARD)
    }.start()
    try {
        val overflow = AtomicBoolean()
        val output = FutureTask {
            process.inputStream.use { it.readNBytes(SCHEMA_LIMIT + 1) }.also { overflow.set(it.size > SCHEMA_LIMIT) }
        }
        Thread.startVirtualThread(output)
        val exit = goWaitBounded(process, Duration.ofSeconds(6), overflow::get, checkCanceled)
        require(exit.limit == null && exit.exitCode == 0)
        val bytes = output.get(2, TimeUnit.SECONDS)
        require(bytes.size <= SCHEMA_LIMIT)
        checkCanceled()
        val schema = parseGoGoplsSchema(bytes.decodeToString(throwOnInvalidSequence = true))
        checkCanceled()
        require(goSdkFileStamp(path) == stamp)
        return GoGoplsSnapshot(path, stamp, schema)
    } finally { goStopBoundedProcess(process) }
}

/** A projection of the Advanced draft. Never serialize the full catalog or server defaults. */
internal class GoAnalyzerDraft(private val original: String) {
    private val source = if (original.isBlank()) JsonObject() else strictObject(original)
    private val initial = source.getAsJsonObject("analyses")?.entrySet()?.associate { (name, value) ->
        require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean)
        name to value.asBoolean
    }.orEmpty()
    private val initialStaticcheck = source.get("staticcheck")?.let {
        require(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean)
        it.asBoolean
    }
    var staticcheck = initialStaticcheck
        private set
    private val overrides = initial.toMutableMap()

    // Merge levels per key first, as in GoSettings.configuration. An individual rule
    // always wins over a group setting, including one set at the more specific level.
    fun resolve(rule: GoGoplsAnalyzer, application: GoAnalyzerDraft? = null): GoAnalyzerRow {
        val local = get(rule.name)
        val inherited = application?.get(rule.name)
        val group = if (rule.source == GoAnalyzerSource.STATICCHECK) staticcheck ?: application?.staticcheck else null
        val scope = if (application == null) "Application" else "Project"
        val origin = when {
            local != null -> scope
            inherited != null -> "Application"
            group != null -> (if (staticcheck != null) scope else "Application") + " · Staticcheck"
            else -> "Server"
        }
        return GoAnalyzerRow(rule, local, local ?: inherited ?: group ?: rule.default, origin)
    }

    fun editStaticcheck(value: Boolean?): String {
        staticcheck = value
        return render()
    }

    operator fun get(name: String): Boolean? = overrides[name]
    fun edit(name: String, value: Boolean?): String {
        if (value == null) overrides.remove(name) else overrides[name] = value
        return render()
    }
    private fun render(): String {
        if (overrides == initial && staticcheck == initialStaticcheck) return original
        val updated = source.deepCopy()
        if (staticcheck == null) updated.remove("staticcheck") else updated.addProperty("staticcheck", staticcheck)
        if (overrides == initial) return serialize(updated)
        if (overrides.isEmpty()) updated.remove("analyses")
        else updated.add("analyses", JsonObject().apply { overrides.forEach { (k, v) -> addProperty(k, v) } })
        return serialize(updated)
    }
    private fun serialize(updated: JsonObject): String =
        if (updated.size() == 0) "" else GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(updated)
}
