package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

internal enum class GoFileIconKind { FILE, TEST, MODULE, SUM, WORK, WORK_SUM }
internal fun goFileIconKind(name: String): GoFileIconKind? = when (name) {
    "go.mod" -> GoFileIconKind.MODULE
    "go.sum" -> GoFileIconKind.SUM
    "go.work" -> GoFileIconKind.WORK
    "go.work.sum" -> GoFileIconKind.WORK_SUM
    else -> when {
        name.endsWith("_test.go") -> GoFileIconKind.TEST
        name.endsWith(".go") -> GoFileIconKind.FILE
        else -> null
    }
}

/** Display only. Never feed an escaped label back to NIO or the protocol. */
internal fun goDisplayText(text: String, escapeBackslash: Boolean = true): String = buildString {
    for (c in text) when {
        c == '\\' && escapeBackslash -> append("\\\\")
        c.isISOControl() || c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069' || c == '\u200e' || c == '\u200f' || c == '\u061c' ->
            append("\\u" + c.code.toString(16).padStart(4, '0'))
        else -> append(c)
    }
}
internal fun goDisplayNativePath(path: Path): String = goDisplayText(path.toString(), path.fileSystem.separator != "\\")
internal fun goDisplayRelative(path: Path): String = path.joinToString("/") { goDisplayText(it.toString()) }
/** Short context names, expanding collisions to native paths. */
internal fun goContextLabels(paths: Collection<Path>): Map<Path, String> {
    val initial = paths.distinct().associateWith { path ->
        if (path.fileName?.toString() == "go.work") "${path.parent?.fileName ?: path.parent}/go.work"
        else path.fileName?.toString() ?: path.toString()
    }.mapValues { goDisplayText(it.value) }
    val counts = initial.values.groupingBy { it }.eachCount()
    val expanded = initial.mapValues { (path, label) -> if (counts.getValue(label) == 1) label else goDisplayNativePath(path) }
    return if (expanded.values.toSet().size == expanded.size) expanded
        else expanded.keys.sortedBy(Path::toString).mapIndexed { i, path -> path to "[${i + 1}] ${goDisplayNativePath(path)}" }.toMap()
}
internal data class GoPresentationAnchor(val root: Path, val label: String, val external: Boolean)
internal data class GoTargetPresentationInput(val identity: String, val path: Path?, val line: Int, val column: Int)
internal data class GoTargetPresentation(val label: String, val detail: String) {
    val filter get() = "$label $detail"
}

/** Collection-wide disambiguation, no filesystem access, preserves original row order. */
internal fun goTargetPresentations(inputs: List<GoTargetPresentationInput>, anchors: List<GoPresentationAnchor>): List<GoTargetPresentation> {
    val rows = inputs.map { input ->
        val path = input.path
        val candidates = anchors.filter { path != null && path.startsWith(it.root) }
        val project = candidates.filterNot { it.external }.minByOrNull { it.root.nameCount }
        val nearest = candidates.filter { it.external }.maxOfOrNull { it.root.nameCount }
        val external = candidates.filter { it.external && it.root.nameCount == nearest }.distinct().singleOrNull()
        val anchor = project ?: external
        val detail = path?.let(::goDisplayNativePath) ?: "Unresolved native path"
        val position = ":${input.line + 1}:${input.column + 1}"
        val label = if (path == null || anchor == null) "$detail$position" else {
            val relative = goDisplayRelative(anchor.root.relativize(path))
            val prefix = goDisplayText(anchor.label)
            listOf(prefix, relative).filter(String::isNotEmpty).joinToString("/") + position + if (anchor.external) " [external]" else ""
        }
        GoTargetPresentation(label, detail)
    }
    val counts = rows.groupingBy { it.label }.eachCount()
    val expanded = rows.map { row -> if (counts.getValue(row.label) == 1) row else
        row.copy(label = "${row.label} — ${row.detail}") }
    val collisions = expanded.indices.groupBy { expanded[it].label }
    val ordinals = collisions.values.filter { it.size > 1 }.flatMap { group ->
        group.sortedWith(compareBy({ inputs[it].identity }, { inputs[it].line }, { inputs[it].column }))
            .mapIndexed { i, index -> index to i + 1 }
    }.toMap()
    val numbered = expanded.mapIndexed { i, row -> ordinals[i]?.let { row.copy(label = "${row.label} [$it]") } ?: row }
    if (numbered.map { it.label }.toSet().size == numbered.size) return numbered
    // Even a literal name containing a disambiguation suffix cannot shadow another row.
    val order = inputs.indices.sortedWith(compareBy({ inputs[it].identity }, { inputs[it].line }, { inputs[it].column }))
        .mapIndexed { rank, index -> index to rank + 1 }.toMap()
    return numbered.mapIndexed { i, row -> row.copy(label = "[${order.getValue(i)}] ${row.label}") }
}

internal data class GoLibraryPresentation(val root: GoDependencyRoot, val source: GoSourceKind,
                                          val bindings: Set<GoProjectionBinding>) {
    val label get() = root.label
}

/** Group by observed provider-native physical identity, never by label or version. */
internal fun goLibraryPresentations(bindings: List<GoProjectionBinding>): List<GoLibraryPresentation> {
    val priority = listOf(GoSourceKind.STANDARD, GoSourceKind.WORKSPACE, GoSourceKind.VENDOR, GoSourceKind.LOCAL, GoSourceKind.CACHE)
    val groups = GoProjectionIdentity.of(bindings).bindings
    val entries = groups.map { (directory, all) ->
        val primary = all.sortedWith(compareBy({ priority.indexOf(it.source) }, { it.root.label }, { it.context?.toString().orEmpty() })).first()
        val aliases = all.map { Triple(it.source, it.module, it.root.label) }.distinct().size - 1
        val workspaceVendor = primary.source == GoSourceKind.VENDOR && all.any { it.workspace != null && it.context == it.workspace }
        val label = goDisplayText(primary.root.label).let { if (workspaceVendor) it.replace(" [vendor]", " [vendor: workspace]") else it } +
            if (aliases > 0) " (+$aliases aliases)" else ""
        GoLibraryPresentation(GoDependencyRoot(label, directory, all.any { it.root.standard }, all.any { it.root.vendored }), primary.source, all)
    }
    val counts = entries.groupingBy { it.label }.eachCount()
    val qualified = entries.map { entry ->
        if (counts.getValue(entry.label) == 1) entry else {
            val contexts = entry.bindings.mapNotNull { it.context }.distinct()
            val owner = contexts.singleOrNull()?.let { context -> if (entry.bindings.any { it.workspace == context }) context.parent else context }
            val qualifier = goDisplayText(owner?.fileName?.toString() ?: entry.root.directory.fileName?.toString().orEmpty())
            val label = if (entry.source == GoSourceKind.VENDOR && entry.label.endsWith(" [vendor]"))
                entry.label.removeSuffix(" [vendor]") + " [vendor: $qualifier]" else "${entry.label} [$qualifier]"
            entry.copy(root = entry.root.copy(label = label))
        }
    }
    val remaining = qualified.groupingBy { it.label }.eachCount()
    return qualified.map { if (remaining.getValue(it.label) == 1) it else it.copy(root = it.root.copy(label = "${it.label} [${goDisplayNativePath(it.root.directory)}]")) }
        .sortedWith(compareBy({ it.label }, { it.root.directory.toString() }))
}

/** The native details view displays one bounded page without truncating the observation. */
/** Match a unique logical object, never an arbitrary duplicate or rendered value. */
internal data class GoObservationKey(val kind: String, val context: Path?, val subject: List<Any?> = emptyList())
internal fun <T> goUniqueObservationIndex(items: List<T>, key: GoObservationKey?, identity: (T) -> GoObservationKey): Int {
    if (key == null) return -1
    var found = -1
    for ((index, item) in items.withIndex()) if (identity(item) == key) {
        if (found >= 0) return -1
        found = index
    }
    return found
}
internal data class GoObservationPage<T>(val index: Int, val count: Int, val items: List<T>)
internal fun <T> goObservationPage(items: List<T>, requested: Int, pageSize: Int): GoObservationPage<T> {
    require(pageSize > 0)
    val count = if (items.isEmpty()) 1 else (items.size - 1) / pageSize + 1
    val index = requested.coerceIn(0, count - 1)
    val start = index * pageSize
    return GoObservationPage(index, count, items.subList(start, start + minOf(pageSize, items.size - start)))
}
