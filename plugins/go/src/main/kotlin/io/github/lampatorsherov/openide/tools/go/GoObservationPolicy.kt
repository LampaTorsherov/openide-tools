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
