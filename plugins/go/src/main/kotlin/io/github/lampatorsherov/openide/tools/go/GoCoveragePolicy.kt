package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import java.nio.file.FileSystems
import java.nio.file.Path

internal enum class GoCoverageScope(private val title: String) {
    TESTED("Tested packages / Go build default"), CURRENT("Current package"),
    MODULE("Module"), WORKSPACE("Workspace"), CUSTOM("Custom -coverpkg");

    override fun toString() = title
}

internal data class GoCoveragePolicy(
    val mode: GoCoverageMode? = null,
    val scope: GoCoverageScope = GoCoverageScope.TESTED,
    val patterns: String = "",
) {
    fun encode() = listOf(mode?.name ?: "AUTO", scope.name, patterns).joinToString("|")

    companion object {
        fun decode(value: String?): GoCoveragePolicy? {
            val fields = value?.takeIf(String::isNotBlank)?.split('|', limit = 3) ?: return null
            if (fields.size != 3) return null
            val mode = if (fields[0] == "AUTO") null else GoCoverageMode.entries.find { it.name == fields[0] } ?: return null
            val scope = GoCoverageScope.entries.find { it.name == fields[1] } ?: return null
            return GoCoveragePolicy(mode, scope, fields[2])
        }
    }

    fun custom(): List<String> {
        if (scope != GoCoverageScope.CUSTOM) return emptyList()
        return patterns.split(',').map(String::trim).also { list ->
            require(list.size <= 256 && patterns.length <= 8192 && list.all {
                it.isNotEmpty() && !it.startsWith('-') && !it.startsWith('@') && it.none(Char::isWhitespace)
            }) { "Enter comma-separated Go package patterns" }
        }
    }

    /** Resolve package identities only from this execution's active graph. */
    fun select(listed: List<JsonObject>, testFiles: Boolean = false): List<String> {
        val targets = listed.filter { it.goDirectTarget() }
        val direct = targets.singleOrNull()
        val named = testFiles || direct?.get("ImportPath")?.asString == "command-line-arguments"
        return when (scope) {
            GoCoverageScope.TESTED -> emptyList()
            GoCoverageScope.CUSTOM -> custom()
            GoCoverageScope.CURRENT -> if (named) listOf("command-line-arguments")
            else listOf(requireNotNull(direct?.get("ImportPath")?.asString) {
                "Current package requires a single target"
            })
            GoCoverageScope.MODULE, GoCoverageScope.WORKSPACE -> {
                val active = listed.mapNotNull { it.getAsJsonObject("Module") }.filter { it.get("Main")?.asBoolean == true }
                val modules = when {
                    scope == GoCoverageScope.WORKSPACE -> active
                    !named || testFiles -> targets.mapNotNull { it.getAsJsonObject("Module") }
                    else -> {
                        // Go omits Module for named builds. Only reachable packages can be instrumented.
                        val dir = Path.of(requireNotNull(direct).get("Dir").asString)
                        listOfNotNull(active.filter { dir.startsWith(Path.of(it.get("Dir").asString)) }
                            .maxByOrNull { Path.of(it.get("Dir").asString).nameCount })
                    }
                }
                val names = modules.map { it.get("Path").asString + "/..." }.distinct()
                require(named || names.isNotEmpty() && (scope != GoCoverageScope.MODULE || names.size == 1)) {
                    "Select a module target or choose a different coverage scope"
                }
                if (named) names + "command-line-arguments" else names
            }
        }
    }
}

internal data class GoCoverageFilter(val masks: String = "", val generated: Boolean = false,
                                      val high: Int = 80, val low: Int = 50) {
    init { require(low in 0..100 && high in low..100) { "Expected 0 ≤ low ≤ high ≤ 100" } }
    private val matchers = masks.split(';').map(String::trim).filter(String::isNotEmpty).map {
        require(it.length <= 256 && it.count { c -> c == '*' } <= 8) { "Coverage mask too complex" }
        FileSystems.getDefault().getPathMatcher("glob:$it")
    }

    fun excluded(source: GoCoverageSource, bytes: ByteArray): Boolean {
        val path = source.file
        val relative = if (path.startsWith(source.module)) source.module.relativize(path) else path.fileName
        if (matchers.any { it.matches(path.fileName) || it.matches(relative) }) return true
        if (!generated) return false
        return bytes.decodeToString().lineSequence().takeWhile { !it.trimStart().startsWith("package ") }
            .any { it.startsWith("// Code generated ") && it.endsWith(" DO NOT EDIT.") }
    }

    fun band(stats: GoCoverageStats): String {
        val value = stats.percent ?: return ""
        return when {
            value >= high -> "High"
            value >= low -> "Medium"
            else -> "Low"
        }
    }
}
