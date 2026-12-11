package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

internal fun goAutoLibrariesEnabled(saved: String): Boolean = saved != "false"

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

/** SDK discovery is a separate outcome from resolving the module graph. In particular,
 * a failed graph query must not discard a valid GOROOT published before it. */
internal class GoLibraryResolution<T> {
    var sdkHome: Path? = null
        private set
    var snapshot: T? = null
        private set

    fun query(resolve: ((Path) -> Unit) -> T) {
        sdkHome = null
        snapshot = null
        snapshot = resolve { sdkHome = it }
    }
}

/** Go reports the platform null device when module mode is on but no module exists.
 * A workspace still provides a module graph even if GOMOD is empty or the null device. */
internal fun goModuleGraphAbsent(gomod: String, gowork: String): Boolean =
    (gowork.isBlank() || gowork == "off") &&
        (gomod.isBlank() || gomod == "/dev/null" || gomod.equals("NUL", ignoreCase = true))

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

/** Fixed categories only; stderr can contain authenticated URLs or source paths. */
internal fun goQueryFailureKind(stderr: String): String {
    val text = stderr.lowercase(java.util.Locale.ROOT)
    return when {
        "inconsistent vendoring" in text || "can't compute 'all' using the vendor directory" in text || "cannot compute 'all' using the vendor directory" in text -> "vendor mode or inconsistent vendor metadata"
        "missing go.sum entry" in text -> "missing go.sum entry"
        "errors parsing go.mod" in text || "errors parsing go.work" in text || "unknown directive" in text -> "invalid module or workspace manifest"
        "requires go" in text || "toolchain not available" in text -> "toolchain version or availability"
        "401 unauthorized" in text || "403 forbidden" in text || "407 proxy authentication" in text || "authentication failed" in text -> "repository or proxy authentication/access failure"
        "checksum mismatch" in text || "security error" in text || "verifying module" in text -> "module checksum verification failed"
        "certificate" in text || "x509" in text -> "TLS certificate error"
        "no such host" in text || "connection refused" in text || "i/o timeout" in text || "context deadline exceeded" in text || "proxyconnect" in text -> "network or proxy connectivity error"
        "go.mod file not found" in text || "cannot find main module" in text -> "module not found"
        else -> "module resolution failed"
    }
}

/** Only commands which can change the selected module graph. A check for
 * upgrades does not mutate it and must not schedule an extra Go query. */
internal fun goCommandChangesLibraries(command: String): Boolean = command in setOf(
    "gopls.tidy", "gopls.vendor", "gopls.upgrade_dependency", "gopls.add_dependency",
    "gopls.remove_dependency", "gopls.go_get_package", "gopls.go_get_module", "gopls.update_go_sum"
)
