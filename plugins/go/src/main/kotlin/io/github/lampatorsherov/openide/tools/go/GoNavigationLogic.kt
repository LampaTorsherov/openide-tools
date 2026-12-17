package io.github.lampatorsherov.openide.tools.go

/** Pure UI/protocol helpers. No source parsing or symbol inference. */
internal data class GoNavigationPosition(val line: Int, val column: Int)

internal fun isGoDeclarationPosition(sameFile: Boolean, query: GoNavigationPosition, start: GoNavigationPosition): Boolean =
    sameFile && query == start

/** gopls's ordinary Markdown hover starts with a Go code fence. Legacy plain
 * text and MarkedString responses have no fence. Never render remote HTML/links. */
internal fun goBriefDefinition(value: String): String? {
    val text = value.replace("\r\n", "\n").trim()
    if (text.isEmpty()) return null
    val lines = text.lines()
    val first = lines.first()
    val body = if (first.startsWith("```")) {
        lines.drop(1).takeWhile { !it.trimStart().startsWith("```") }
    } else {
        lines.takeWhile { it.isNotBlank() }
    }
    val safe = body.map { line -> line.replace('\t', ' ').filter { !it.isISOControl() } }
        .filter { it.isNotBlank() }
    if (safe.isEmpty()) return null
    val result = safe.take(8).map { if (it.length > 120) it.take(if (it[118].isHighSurrogate()) 118 else 119) + "…" else it }.toMutableList()
    if (safe.size > 8) result.add("…")
    return result.joinToString("\n")
}

/** A self-definition is not required for a bodyless function: gopls can return
 * a non-Go implementation, or no location at all. Only a server symbol's
 * exact identifier selection is accepted as an alternative. */
internal fun goNeedsFunctionDeclarationFallback(hasDefinition: Boolean, nonGoTarget: Boolean): Boolean =
    !hasDefinition || nonGoTarget

/** Wrap at code point boundaries, preserving all characters. */
internal fun goWrapDefinition(text: String, maxWidth: Int, measure: (String) -> Int): String = text.lines().joinToString("\n") { line ->
    buildString {
        var start = 0
        var end = 0
        while (end < line.length) {
            val next = end + Character.charCount(line.codePointAt(end))
            if (end > start && measure(line.substring(start, next)) > maxWidth) {
                append(line.substring(start, end)); append('\n'); start = end
            }
            end = next
        }
        append(line.substring(start))
    }
}

/** Shortcut masks may use legacy or extended AWT keyboard bits. Ignore mouse buttons. */
@Suppress("DEPRECATION")
internal fun goNavigationModifiers(mask: Int): Int {
    var result = 0
    for ((old, extended) in listOf(
        java.awt.event.InputEvent.CTRL_MASK to java.awt.event.InputEvent.CTRL_DOWN_MASK,
        java.awt.event.InputEvent.META_MASK to java.awt.event.InputEvent.META_DOWN_MASK,
        java.awt.event.InputEvent.SHIFT_MASK to java.awt.event.InputEvent.SHIFT_DOWN_MASK,
        java.awt.event.InputEvent.ALT_MASK to java.awt.event.InputEvent.ALT_DOWN_MASK,
        java.awt.event.InputEvent.ALT_GRAPH_MASK to java.awt.event.InputEvent.ALT_GRAPH_DOWN_MASK
    )) if (mask and (old or extended) != 0) result = result or extended
    return result
}

/** A queued or running explicit navigation can be cancelled before the RPC
 * starts or while the platform's cancellable wait is in progress. Completing
 * the wait keeps its result valid until the originating context changes. */
internal class GoNavigationRequest {
    @Volatile private var cancelled = false
    private var pending = true
    private var cancelWait: (() -> Unit)? = null
    val current: Boolean get() = !cancelled

    @Synchronized fun attach(cancel: () -> Unit): Boolean {
        if (cancelled || !pending) return false
        cancelWait = cancel
        return true
    }

    @Synchronized fun complete() {
        pending = false
        cancelWait = null
    }

    fun cancel(onlyPending: Boolean = false) {
        val callback = synchronized(this) {
            if (cancelled || (onlyPending && !pending)) return
            cancelled = true
            pending = false
            cancelWait.also { cancelWait = null }
        }
        callback?.invoke()
    }
}
