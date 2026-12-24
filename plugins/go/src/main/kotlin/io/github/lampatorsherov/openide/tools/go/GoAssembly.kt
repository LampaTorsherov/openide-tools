package io.github.lampatorsherov.openide.tools.go

import java.nio.file.InvalidPathException
import java.nio.file.Path

internal class GoAssemblyStale : Exception("Build inputs changed · Rerun analysis")

internal enum class GoAsmKind(val label: String) {
    CODE("Instructions"), DIRECTIVE("Directives"), RELOCATION("Relocations"), DATA("Data symbols")
}

internal data class GoAsmRow(
    val symbol: String, val offset: String, val op: String, val operands: String,
    val source: String, val site: GoOptSite?
)

internal class GoAssembly(
    val groups: Map<GoAsmKind, List<GoAsmRow>>,
    val symbols: Map<String, List<GoAsmRow>>,
    val lines: Map<GoOptSite, List<GoAsmRow>>
) {
    fun select(kind: GoAsmKind, symbol: String?, site: GoOptSite?, query: String, check: () -> Unit): List<GoAsmRow> {
        val rows = when {
            site != null -> lines[site.copy(column = 1)]
            symbol != null -> symbols[symbol]
            else -> groups[kind]
        }.orEmpty()
        if (query.isBlank()) return rows
        return rows.filter {
            check()
            it.op.contains(query, true) || it.operands.contains(query, true) || it.offset.contains(query, true) ||
                it.symbol.contains(query, true) || it.source.contains(query, true)
        }
    }
}

// Split at the final colon. Both a drive prefix and parentheses are legal in file names.
internal fun goAsmPosition(text: String): Pair<String, Int>? {
    val colon = text.lastIndexOf(':')
    if (colon < 1) return null
    val line = text.substring(colon + 1).toIntOrNull()?.takeIf { it > 0 } ?: return null
    return text.substring(0, colon) to line
}

private val asmHeader = Regex("""^(.+) (S[A-Z0-9_]+) (.*?size=\d+.*)$""")
private val asmLine = Regex("""^\s*(0x[0-9a-fA-F]+)\s+(\d+) \((.*)\)\t([^\t ]+)(?:\t(.*))?$""")
private val asmRel = Regex("""^\s*rel (\d+)\+(\d+) t=(\S+)(?: (.*))?$""")
private val directives = setOf("TEXT", "FUNCDATA", "PCDATA", "GLOBL", "DATA", "END", "PCALIGN", "WORD", "LONG", "QUAD", "BYTE")

internal fun parseGoAssembly(
    text: String, directory: Path, sources: Set<Path>, maxLine: Int = 128 * 1024,
    maxRows: Int = 100_000, check: () -> Unit = {}
): GoAssembly {
    val groups = GoAsmKind.entries.associateWith { mutableListOf<GoAsmRow>() }
    val symbols = linkedMapOf<String, MutableList<GoAsmRow>>()
    val lines = mutableMapOf<GoOptSite, MutableList<GoAsmRow>>()
    var symbol = ""
    var code = false
    var count = 0
    fun add(kind: GoAsmKind, row: GoAsmRow) {
        if (++count > maxRows) throw GoOptFailure("Assembly row limit exceeded")
        groups.getValue(kind).add(row)
        if (kind == GoAsmKind.CODE) {
            symbols.getOrPut(row.symbol) { mutableListOf() }.add(row)
            row.site?.let { lines.getOrPut(it) { mutableListOf() }.add(row) }
        }
    }
    for (line in text.lineSequence()) {
        check()
        if (line.toByteArray().size > maxLine) throw GoOptFailure("Assembly line too long")
        if (line.isBlank()) continue
        if (!line.first().isWhitespace()) {
            symbol = ""
            code = false
            val (name, type, attrs) = asmHeader.matchEntire(line)?.destructured ?: continue
            symbol = name
            code = type == "STEXT"
            if (!code) add(GoAsmKind.DATA, GoAsmRow(name, "", type, attrs, "", null))
            continue
        }
        if (symbol.isEmpty()) continue
        if (line.trimStart().startsWith("rel ")) {
            val (offset, width, type, target) = asmRel.matchEntire(line)?.destructured ?: continue
            add(GoAsmKind.RELOCATION, GoAsmRow(symbol, "$offset+$width", type, target, "", null))
            continue
        }
        // Raw hex dumps lack the decimal PC and tab-delimited operation.
        if (!code || '\t' !in line.trimStart()) continue
        val (offset, decimal, origin, op, args) = asmLine.matchEntire(line)?.destructured
            ?: throw GoOptFailure("Unsupported compiler assembly record")
        val pc = offset.substring(2).toLongOrNull(16)
        if (pc == null || pc != decimal.toLongOrNull()) throw GoOptFailure("Inconsistent assembly offset")
        val pos = goAsmPosition(origin)
        val file = pos?.first?.let {
            try { directory.resolve(it).normalize().takeIf(sources::contains) } catch (_: InvalidPathException) { null }
        }
        val site = if (pos != null && file != null) GoOptSite(file, pos.second, 1) else null
        val label = if (site != null) "${site.file?.fileName}:${site.line}" else origin
        add(if (op in directives) GoAsmKind.DIRECTIVE else GoAsmKind.CODE,
            GoAsmRow(symbol, offset, op, args, label, site))
    }
    check()
    if (count == 0 && text.lineSequence().any { it.isNotBlank() && !it.startsWith("# ") })
        throw GoOptFailure("No recognized compiler assembly records")
    return GoAssembly(groups, symbols, lines)
}
