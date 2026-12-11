package io.github.lampatorsherov.openide.tools.go

/** Match the compiler diagnostic and gopls's targeted import-delete action,
 * never infer unused packages from spelling or usages counters. */
internal fun goUnusedImportPath(code: String?, source: String?, message: String): String? {
    if (source != "compiler" || code != "UnusedImport") return null
    // go/types uses "and not used" (alias before that phrase); some
    // gopls/toolchain versions instead report "but not used" and a suffix alias.
    val match = Regex("""^"([^"\\]+)" imported(?: as ([\p{L}\p{N}_]+|\.))? (?:and|but) not used(?: as ([\p{L}\p{N}_]+|\.))?$""").matchEntire(message) ?: return null
    val aliases = match.groupValues.drop(2).filter { it.isNotEmpty() }
    return match.groupValues[1].takeIf { it != "C" && "_" !in aliases && aliases.size <= 1 }
}

/** gopls import fixes in some releases match the older compiler wording.
 * Only normalize an already compiler-confirmed unused-import diagnostic. */
internal fun goImportFixDiagnosticMessage(code: String?, source: String?, message: String): String? {
    val path = goUnusedImportPath(code, source, message) ?: return null
    val alias = Regex(""" imported as ([\p{L}\p{N}_.]+) (?:and|but) not used$""").find(message)?.groupValues?.get(1)
        ?: Regex(""" not used as ([\p{L}\p{N}_.]+)$""").find(message)?.groupValues?.get(1)
    return "\"$path\" imported but not used" + (alias?.let { " as $it" } ?: "")
}

internal fun goDeleteImportAction(title: String, path: String): Boolean {
    if (path == "C") return false
    val match = Regex("""^Delete import: +(?:([\p{L}\p{N}_.]+) +)?"([^"\\]+)"$""").matchEntire(title) ?: return false
    return match.groupValues[1] != "_" && match.groupValues[2] == path
}

/** EDT-only state. Automatic changes never rearm an unarmed document, and
 * Undo/Redo explicitly disarm. The bounded chain permits multiple imports to
 * be removed, one server-versioned action at a time. */
internal class GoAutoImportState {
    private var stamp = Long.MIN_VALUE
    private var origin = -1
    private var remaining = 0
    private var attempted = false
    private var blocked = false

    fun userEdit(version: Long, offset: Int, eligible: Boolean) {
        stamp = version; origin = offset; remaining = if (eligible) 16 else 0
        attempted = false; blocked = false
    }
    fun automaticEdit(version: Long, offset: Int, oldLength: Int, newLength: Int) {
        stamp = version
        if (offset + oldLength <= origin) origin += newLength - oldLength else remaining = 0
        attempted = false; blocked = false
    }
    fun block(version: Long) { if (stamp == version) blocked = true }
    fun accepts(version: Long, endOffset: Int): Boolean =
        stamp == version && remaining > 0 && !blocked && !attempted && endOffset < origin
    fun begin(version: Long, endOffset: Int): Boolean {
        if (!accepts(version, endOffset)) return false
        attempted = true; remaining--
        return true
    }
    /** Re-arm only the same unblocked edit, never a new document/undo. The
     * bounded budget also limits failed requests, not just successful edits. */
    fun retry(version: Long): Boolean {
        if (!current(version) || remaining <= 0) return false
        attempted = false
        return true
    }
    fun current(version: Long): Boolean = stamp == version && !blocked && attempted
}
