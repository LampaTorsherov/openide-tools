package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

/** EDT-owned scheduling state. One task at a time; superseded results never commit. */
internal class GoLibrarySyncState {
    data class Ticket(val generation: Long, val explicit: Boolean)
    private var generation = 0L
    private var pending: Boolean? = null
    var active: Ticket? = null
        private set
    val hasPending get() = pending != null

    fun request(explicit: Boolean) {
        generation++
        // If a manual refresh was superseded by a manifest event, preserve the
        // user's explicit request instead of turning it into an automatic task.
        pending = explicit || pending == true || active?.explicit == true
    }
    fun invalidate() { generation++; pending = null }
    fun begin(): Ticket? {
        if (active != null) return null
        val explicit = pending ?: return null
        pending = null
        return Ticket(generation, explicit).also { active = it }
    }
    fun current(ticket: Ticket) = active == ticket && generation == ticket.generation
    fun finish(ticket: Ticket) { if (active == ticket) active = null }
}

/** Only manifest events in the project's known workspace/local module directories. */
internal fun isGoLibrarySyncPath(path: Path, roots: Collection<Path>): Boolean {
    val name = path.fileName?.toString() ?: return false
    if (name !in setOf("go.mod", "go.sum", "go.work", "go.work.sum", "modules.txt")) return false
    if (name == "modules.txt" && path.parent?.fileName?.toString() != "vendor") return false
    return roots.any { root ->
        path.startsWith(root) && root.relativize(path).none { it.toString() == ".git" || it.toString() == ".idea" } &&
            (name == "modules.txt" || root.relativize(path).none { it.toString() == "vendor" })
    }
}
