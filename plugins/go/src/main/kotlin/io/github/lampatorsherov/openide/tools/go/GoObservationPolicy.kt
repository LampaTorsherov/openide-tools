package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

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

internal data class GoObservationRow(val cells: List<String>, val detail: String = "", val fullCells: Map<Int, String> = emptyMap(), val identity: GoObservationKey, val lazyDetail: (() -> String)? = null, val rawPaths: Map<Int, String> = emptyMap(), val detailPaths: Map<String, String> = emptyMap())

/** Only these simple build tokens may be displayed. Mask before constructing a row. */
internal fun goObservedEnvironmentValue(key: String, value: String?): String = when {
    value == null -> "Unknown"
    key in setOf("GOOS", "GOARCH", "CGO_ENABLED") && value.matches(Regex("[A-Za-z0-9_]+")) -> value
    else -> "Observed (masked)"
}

/** Use presentation data only. Keep the reason ahead of paths and bounded occurrence lists. */
internal fun GoObservationRow.selectedText(): String {
    val lines = when (identity.kind) {
        "environment" -> listOf(cells[1], "Effective  " + cells[2], "Input  " + cells[3], "Context  " + (fullCells[0] ?: cells[0]))
        "diagnostic" -> listOf(cells[1], "Context  " + (fullCells[3] ?: cells[3]))
        else -> cells.mapIndexed { index, value -> fullCells[index] ?: value }
    }
    val text = (lines + (lazyDetail?.invoke() ?: detail)).filter(String::isNotBlank).joinToString("\n")
    return if (text.length > 32768) text.take(32768) + "\n… additional details omitted" else text
}

/** Filter raw and visible paths without evaluating potentially expensive details. */
internal fun goFilterObservations(input: List<GoObservationRow>, query: String, column: Int = -1,
                                  ascending: Boolean = true, canceled: () -> Boolean = { false }): List<GoObservationRow> {
    val needle = query.trim()
    if (needle.isEmpty() && column < 0 && !canceled()) return input
    val matching = input.asSequence().takeWhile { !canceled() }.filter { row ->
        needle.isEmpty() || (row.cells.asSequence() + row.fullCells.values.asSequence() + row.rawPaths.values.asSequence() + row.detailPaths.values.asSequence())
            .any { it.contains(needle, ignoreCase = true) }
    }.toList()
    return if (column < 0 || canceled()) matching else matching.sortedWith(Comparator { a, b ->
        val compare = a.cells[column].compareTo(b.cells[column], ignoreCase = true)
        if (ascending) compare else -compare
    })
}
