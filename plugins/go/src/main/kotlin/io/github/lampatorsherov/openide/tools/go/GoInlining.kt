package io.github.lampatorsherov.openide.tools.go

internal enum class GoInlineKind(val label: String) {
    CAN("Can inline"), CANNOT("Cannot inline"), CALL("Inlined call"), REFUSED("Call refused")
}

internal data class GoInline(
    val kind: GoInlineKind, override val site: GoOptSite, val symbol: String?, override val message: String,
    val cost: Int? = null, val budget: Int? = null
) : GoOptDecision {
    override val label get() = kind.label
    // The rendered body of a caller can mention many unrelated callees.
    private val summary = if (kind == GoInlineKind.CAN) message.substringBefore(" as: ") else message
    override fun matches(query: String) = label.contains(query, true) ||
        symbol?.contains(query, true) == true || summary.contains(query, true)
}

internal class GoInlining(
    val rows: List<GoInline>,
    private val declarations: Map<String, GoOptSite>,
    private val contexts: Map<GoOptSite, List<GoOptStep>>
) {
    fun declaration(row: GoInline): GoOptSite? =
        if (row.kind == GoInlineKind.CALL) declarations[row.symbol] else null

    fun details(row: GoInline): List<GoOptStep> = buildList {
        val site = row.site
        if (row.cost != null) {
            val budget = row.budget?.let { " · Budget $it" }.orEmpty()
            add(GoOptStep(site, "Cost ${row.cost}$budget"))
        }
        add(GoOptStep(site, row.message.ifBlank { row.label }))
        declaration(row)?.let { add(GoOptStep(it, "Declaration · ${row.symbol}")) }
        if (row.kind == GoInlineKind.CALL || row.kind == GoInlineKind.REFUSED)
            addAll(contexts[site].orEmpty())
    }
}

// logopt v0 identifies eligibility by position, without a symbol. Match one record
// per text decision. Several instantiations can have the same position AND cost.
internal class GoInlineReader {
    private val pending = linkedMapOf<GoInline, Int>()
    private val named = mutableListOf<GoInline>()
    private val chains = linkedMapOf<GoOptSite, MutableSet<List<GoOptSite>>>()
    private val costPattern = Regex("""cost: (\d+)""")
    private val excess = Regex("""cost (\d+) exceeds budget (\d+)""")
    private val score = Regex(""" with score -?\d+$""")

    private fun decision(kind: GoInlineKind, site: GoOptSite, message: String): GoInline {
        val over = excess.find(message)?.groupValues
        val cost = over?.get(1) ?: costPattern.matchEntire(message)?.groupValues?.get(1)
        return GoInline(kind, site, null, message, cost?.toIntOrNull(), over?.get(2)?.toIntOrNull())
    }

    fun diagnostic(site: GoOptSite, code: String, message: String, steps: List<GoOptStep>) {
        // Only the leading inlineLoc sequence belongs to this diagnostic. Later
        // sequences belong to individual escape-flow locations.
        if (steps.firstOrNull()?.message == "inlineLoc") {
            val chain = steps.takeWhile { it.message == "inlineLoc" }.map { it.site }
            chains.getOrPut(site) { linkedSetOf() }.add(chain)
        }
        val kind = when (code) {
            "canInlineFunction" -> GoInlineKind.CAN
            "cannotInlineFunction" -> GoInlineKind.CANNOT
            "cannotInlineCall" -> GoInlineKind.REFUSED
            else -> return
        }
        val row = decision(kind, site, message)
        pending[row] = (pending[row] ?: 0) + 1
    }

    fun text(site: GoOptSite, message: String, count: () -> Unit) {
        if (message.startsWith("inlining call to ")) {
            val symbol = message.removePrefix("inlining call to ").replace(score, "")
            if (symbol.isBlank()) return
            count()
            named.add(GoInline(GoInlineKind.CALL, site, symbol, message))
            return
        }
        val symbol: String
        val key: GoInline
        when {
            message.startsWith("can inline ") -> {
                val detail = message.removePrefix("can inline ")
                symbol = detail.substringBefore(" with cost ")
                val cost = detail.substringAfter(" with cost ", "").substringBefore(' ').toIntOrNull()
                key = decision(GoInlineKind.CAN, site, cost?.let { "cost: $it" }.orEmpty())
            }
            message.startsWith("cannot inline ") -> {
                val detail = message.removePrefix("cannot inline ")
                symbol = detail.substringBefore(": ")
                // Recursive call diagnostics have a distinct cannotInlineCall record.
                if (" into " in symbol) return
                key = decision(GoInlineKind.CANNOT, site, detail.substringAfter(": ", ""))
            }
            else -> return
        }
        if (symbol.isBlank()) return
        val matches = pending[key] ?: 0
        when (matches) {
            0 -> count()
            1 -> pending.remove(key)
            else -> pending[key] = matches - 1
        }
        named.add(key.copy(symbol = symbol, message = message))
    }

    fun finish(hasImports: Boolean): GoInlining {
        val rows = named.toMutableList()
        pending.forEach { (row, n) -> repeat(n) { rows.add(row) } }
        // Keep compiler order within a location. Equal outer positions can be
        // nested calls or siblings. They do not prove a parent/child relation.
        rows.sortWith(compareBy({ it.site.file }, { it.site.line }, { it.site.column }))
        val declarations = rows.filter { it.kind == GoInlineKind.CAN && it.symbol != null }
            .groupBy { requireNotNull(it.symbol) }.mapNotNull { (name, candidates) ->
                // v.F can refer to a value method or a function in an imported package.
                if (hasImports && '.' in name.substringBefore('[') && !name.startsWith("(*")) return@mapNotNull null
                candidates.map { it.site }.distinct().singleOrNull()?.let { name to it }
            }.toMap()
        val contexts = mutableMapOf<GoOptSite, MutableList<GoOptStep>>()
        for ((site, calls) in rows.filter { it.kind == GoInlineKind.CALL }.groupBy { it.site }) {
            if (calls.size > 1) contexts[site] = calls.mapIndexedTo(mutableListOf()) { index, call ->
                GoOptStep(site, "Same site #${index + 1} · ${call.symbol}")
            }
        }
        chains.forEach { (site, paths) ->
            val steps = contexts.getOrPut(site) { mutableListOf() }
            paths.forEachIndexed { index, path ->
                path.forEachIndexed { depth, location ->
                    steps.add(GoOptStep(location, "Inline context ${index + 1} · depth ${depth + 1}"))
                }
            }
        }
        return GoInlining(rows, declarations, contexts)
    }
}
