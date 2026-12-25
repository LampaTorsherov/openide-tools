package io.github.lampatorsherov.openide.tools.go

import java.util.Locale

internal val goSettingsOptions = linkedMapOf(
    "Tools" to listOf("Go executable", "gopls executable", "SDK", "Delve", "Debugger", "Stop on entry",
        "Show package globals", "Hide system goroutines", "Show registers", "Stack depth", "String limit", "Installation help", "Default toolchain policy", "Default dependency mode", "GOWORK"),
    "Build" to listOf("Build defaults", "GOOS", "GOARCH", "CGO_ENABLED", "Build tags", "Resolution flags", "Build-only flags", "Additional build environment"),
    "Environment" to listOf("Environment variables", "Local overrides"),
    "Editor" to listOf("Use stricter gofumpt formatting", "Semantic highlighting", "Local import prefixes", "Optimize unused imports on the fly", "Show module maintenance actions in go.mod", "Interface implementation gutter markers", "Code Vision"),
    "Inlay hints" to listOf("Inlay hints", "Inferred variable types", "Composite literal fields", "Composite literal types", "Constant values", "Generic type arguments", "Ignored errors", "Parameter names", "Range variable types"),
    "Analyzers" to listOf("gopls analyzers", "analyses", "Warnings", "Diagnostics", "Analyzer overrides", "Staticcheck", "Go Analysis", "Modernize"),
    "gopls" to listOf("gopls settings", "diagnosticsTrigger", "diagnosticsDelay", "analysisProgressReporting",
        "annotations", "compiler annotations", "directoryFilters", "templateExtensions", "completion", "symbolMatcher",
        "navigation", "hoverKind", "semanticTokenTypes", "codelenses", "Effective JSON", "Import JSON", "Export JSON"),
    "Advanced" to listOf("Advanced gopls JSON", "Additional semantic options")
)
internal fun goSettingsSection(query: String): String? {
    if (query.trim().equals("gopls", ignoreCase = true)) return "gopls"
    val words = query.lowercase(Locale.ROOT).trim().split(Regex("\\s+")).filter { it.length > 1 }
    if (words.isEmpty()) return null
    val scores = goSettingsOptions.mapValues { (section, labels) ->
        val candidates = (labels + section).flatMap { it.lowercase(Locale.ROOT).split(Regex("[^a-z0-9_]+")) }
        words.map { word -> when { word in candidates -> 2; candidates.any { it.startsWith(word) } -> 1; else -> 0 } }.sum()
    }
    return scores.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key
}
