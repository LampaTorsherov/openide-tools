package io.github.lampatorsherov.openide.tools.go

internal fun goVisionRelevantName(name: String): Boolean =
    name.endsWith(".go", ignoreCase = true) || name in setOf("go.mod", "go.sum", "go.work", "go.work.sum")

/** A finite batch always makes progress, even if a single request consumes
 * the time budget. Null responses are attempts, never fabricated zero counts. */
internal fun goVisionBatch(size: Int, limit: Int = 32, budgetMs: Long = 1500,
                           clock: () -> Long = System::nanoTime, attempt: (Int, Int) -> Boolean): Int {
    require(size >= 0 && limit > 0 && budgetMs > 0)
    val start = clock()
    var done = 0
    while (done < size && done < limit) {
        val remaining = budgetMs - (clock() - start) / 1_000_000L
        if (done > 0 && remaining <= 0) break
        if (!attempt(done, remaining.coerceIn(1, 400).toInt())) break
        done++
    }
    return done
}
