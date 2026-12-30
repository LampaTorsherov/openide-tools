package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path

internal fun goPprofLabelKeys(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    val keys = text.split(',').map { it.trim() }
    require(keys.size <= 16 && keys.distinct().size == keys.size && ("*" !in keys || keys.size == 1) &&
        keys.all { it.length in 1..128 && it.none(Char::isISOControl) }) {
        "Use up to 16 distinct pprof keys separated by commas, or * alone"
    }
    return keys
}

/** Immutable preferences for one session. No target paths or arguments in application settings. */
internal data class GoDebugOptions(
    val stopOnEntry: Boolean = false,
    val globals: Boolean = false,
    val hideSystem: Boolean = false,
    val registers: Boolean = true,
    val stackDepth: Int = 4096,
    val stringBytes: Int = 512,
    val pprofLabels: List<String> = emptyList(),
) {
    init {
        require(goPprofLabelKeys(pprofLabels.joinToString(",")) == pprofLabels)
        require(stackDepth in 1..4096) { "Stack depth must be between 1 and 4096" }
        require(stringBytes in 1..65536) { "String limit must be between 1 and 65536 bytes" }
    }

    fun configure(args: JsonObject) {
        args.addProperty("stopOnEntry", args.text("mode") == "core" || stopOnEntry)
        args.addProperty("showGlobalVariables", globals)
        args.addProperty("hideSystemGoroutines", hideSystem)
        args.addProperty("showRegisters", registers)
        args.addProperty("stackTraceDepth", stackDepth)
        args.addProperty("maxStringLen", stringBytes)
        if (pprofLabels.isNotEmpty()) args.add("showPprofLabels", com.google.gson.JsonArray().apply {
            pprofLabels.forEach { add(it) }
        })
    }

    fun fields() = mapOf("debug.entry" to stopOnEntry.toString(), "debug.globals" to globals.toString(),
        "debug.hideSystem" to hideSystem.toString(), "debug.registers" to registers.toString(),
        "debug.depth" to stackDepth.toString(), "debug.stringBytes" to stringBytes.toString(),
        "debug.pprofLabels" to pprofLabels.joinToString(", "))

    companion object {
        fun read(get: (String) -> String) = GoDebugOptions(
            get("debug.entry") == "true", get("debug.globals") == "true",
            get("debug.hideSystem") == "true", get("debug.registers") != "false",
            get("debug.depth").toIntOrNull()?.takeIf { it in 1..4096 } ?: 4096,
            get("debug.stringBytes").toIntOrNull()?.takeIf { it in 1..65536 } ?: 512,
            runCatching { goPprofLabelKeys(get("debug.pprofLabels")) }.getOrDefault(emptyList()))
    }
}

internal data class GoSourceMapping(val from: String, val to: String)

/** Delve applies the first matching rule in both directions. Keep user order, children before parents.
 * The server can use another OS or a module prefix from -trimpath. Do not resolve it on the client. */
internal fun goSourceMappings(rows: List<GoSourceMapping>): List<GoSourceMapping> {
    require(rows.size <= 16) { "At most 16 source mappings are supported" }
    val result = mutableListOf<GoSourceMapping>()
    for (row in rows) {
        if (row.from.isBlank() && row.to.isBlank()) continue
        require(row.from.isNotBlank() && row.to.isNotBlank()) { "Enter both source paths in each row" }
        require(listOf(row.from, row.to).all { path -> path.length <= 4096 && path.none { it.isISOControl() } }) {
            "Invalid source path"
        }
        val local = requireNotNull(goAbsoluteHostPath(row.from)) { "Enter an absolute local source root" }.normalize()
        val item = GoSourceMapping(local.toString().replace(local.fileSystem.separator, "/"), row.to)
        fun key(path: String): String {
            val normalized = path.replace('\\', '/').trimEnd('/')
            return if (normalized.getOrNull(1) == ':' || normalized.startsWith("//")) normalized.lowercase() else normalized
        }
        fun shadows(first: String, next: String) = key(next) == key(first) || key(next).startsWith(key(first) + "/")
        require(result.none { shadows(it.from, item.from) || shadows(it.to, item.to) }) {
            "Use unique paths and place more specific source mappings first"
        }
        result.add(item)
    }
    return result
}

internal fun goAttachArgs(pid: Int?): JsonObject {
    if (pid == null) return dapObject("mode" to "remote")
    require(pid > 0 && pid.toLong() != ProcessHandle.current().pid()) { "Select a different local process" }
    return dapObject("mode" to "local", "processId" to pid)
}

internal fun JsonObject.addSourceMappings(mappings: List<GoSourceMapping>) {
    if (mappings.isEmpty()) return
    require(mappings.all { Files.isDirectory(Path.of(it.from)) }) { "Check the local source directories" }
    add("substitutePath", com.google.gson.JsonArray().apply {
        for (mapping in mappings) add(dapObject("from" to mapping.from, "to" to mapping.to))
    })
}

/** Only a name or a chain of selectors. No calls, indexing, command prefixes or partial selectors. */
internal fun goDebugHover(text: CharSequence, offset: Int): GoHoverSpan? {
    val word = goHoverSpan(text, offset) ?: return null
    var start = word.start
    while (start > 0 && text[start - 1] == '.') {
        start = goHoverSpan(text, start - 2)?.start ?: return null
        if (word.end - start > 512) return null
    }
    return GoHoverSpan(start, word.end)
}

/** Match only lexical uses on this line. The displayed names and values come from Delve. */
internal fun goInlineNames(line: String, initial: GoIndent.State): Map<String, Int> {
    if (line.length > 4096) return emptyMap()
    val offsets = mutableMapOf<String, Int>()
    var state = initial
    var previous = ' '
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        if (!GoIndent.isProtected(state, true)) {
            val cp = Character.codePointAt(line, i)
            if (Character.isLetterOrDigit(cp) || cp == '_'.code) {
                val start = i
                do {
                    i += Character.charCount(Character.codePointAt(line, i))
                } while (i < line.length && (Character.isLetterOrDigit(Character.codePointAt(line, i)) || line[i] == '_'))
                if (previous != '.' && i - start <= 512 && !Character.isDigit(cp))
                    offsets.putIfAbsent(line.substring(start, i), start)
                previous = 'x'
                state = GoIndent.State.CODE
                continue
            }
            if (!ch.isWhitespace()) previous = ch
        }
        state = GoIndent.step(state, ch)
        i++
    }
    return offsets
}

/** Never translate a broad fuzz regex into a run of unrelated tests. */
internal fun goDebugCorpusPattern(pattern: String) = goCorpusPattern(pattern, "Debug")
internal fun goCoverageCorpusPattern(pattern: String) = goCorpusPattern(pattern, "Coverage")

private fun goCorpusPattern(pattern: String, action: String): String {
    val parts = pattern.split('/', limit = 3).map { it.removePrefix("^").removeSuffix("$") }
    require(pattern.length <= 512 && parts.size in 1..2 &&
        parts.first().matches(Regex("""Fuzz[\p{Lu}\p{Lt}\p{Lo}\p{Nd}_][\p{L}\p{Nd}_]*""")) &&
        (parts.size == 1 || parts.last().matches(Regex("""[A-Za-z0-9_#-]+""")))) {
        "$action needs a fuzz function name and optionally one corpus case"
    }
    return parts.joinToString("/") { "^${it}$" }
}
