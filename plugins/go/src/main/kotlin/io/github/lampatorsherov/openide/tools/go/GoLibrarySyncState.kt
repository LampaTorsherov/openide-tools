package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

internal fun goAutoLibrariesEnabled(saved: String): Boolean = saved != "false"

/** EDT-owned scheduling state. One task at a time; superseded results never commit. */
internal class GoLibrarySyncState {
    data class Ticket(val generation: Long, val explicit: Boolean)
    private var generation = 0L
    val researchGeneration get() = generation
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

/** Structural vendor events must be recognized even before a vendor root is resolved.
 * Do not interpret nested directories inside vendored packages as independent vendor roots. */
internal fun isGoVendorDirectoryEvent(path: Path, roots: Collection<Path>): Boolean =
    path.fileName?.toString() == "vendor" && roots.any { root ->
        path.startsWith(root) && path != root && root.relativize(path).toList().dropLast(1).none {
            it.toString() in setOf("vendor", ".git", ".idea", ".hg", ".svn", "node_modules")
        }
    }

/** Only public command names, not flag values, paths or inherited environment. */
internal fun goQueryCommandName(args: List<String>): String = when (args.firstOrNull()) {
    "env" -> "env"
    "work" -> "work edit"
    "list" -> when (args.getOrNull(1)) {
        "-m" -> "list -m"
        "-deps" -> "list -deps"
        else -> "list"
    }
    else -> "query"
}

/** Fixed categories; stderr can contain authenticated URLs or source paths. */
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
        "no such host" in text || "connection refused" in text || "connection reset by peer" in text || "i/o timeout" in text || "context deadline exceeded" in text || "proxyconnect" in text -> "network or proxy connectivity error"
        "module lookup disabled by goproxy=off" in text -> "module lookup disabled by GOPROXY=off"
        "no required module provides package" in text -> "required module does not provide an imported package"
        "go.mod file not found" in text || "cannot find main module" in text -> "module not found"
        else -> "module resolution failed"
    }
}

/** Reconstruct known Go diagnostics from a bounded allowlist, not a best-effort
 * regex redaction of arbitrary stderr (which may contain secrets in paths/headers).
 * Import identifiers must be plain module/package paths, never URLs or userinfo. */
internal fun goQueryFailureDetail(stderr: String): String {
    val text = stderr.take(65536)
    val kind = goQueryFailureKind(text)
    val version = Regex("(?:go\\.(?:mod|work)|module) requires go >= ([0-9]+(?:\\.[0-9]+){1,2})(?: \\(running go ([0-9]+(?:\\.[0-9]+){1,2})(?:; GOTOOLCHAIN=(local))?\\))?").find(text)
    if (version != null) {
        val required = version.groupValues[1]
        val running = version.groupValues[2]
        return "Go manifest requires go >= $required" +
            (if (running.isNotEmpty()) "; running Go $running" else "") +
            (if (version.groupValues[3] == "local") " (GOTOOLCHAIN=local)" else "")
    }
    // Recognize a package only in the compiler's fixed diagnostic grammar.
    val missing = Regex("no required module provides package [\"']?([A-Za-z0-9][A-Za-z0-9._~+/-]{0,255})(?=[\"';:\\s]|$)").find(text)
    val disabled = "module lookup disabled by goproxy=off" in text.lowercase(java.util.Locale.ROOT)
    if (missing != null || disabled) {
        val name = missing?.groupValues?.get(1)?.takeUnless { it.contains("//") || it.endsWith("/") || it.contains(":") }
        return listOfNotNull(name?.let { "no required module provides package $it" },
            "module lookup disabled by GOPROXY=off".takeIf { disabled }).ifEmpty { listOf(kind) }.joinToString("; ")
    }
    val statuses = Regex("\\b(?:401 Unauthorized|403 Forbidden|407 Proxy Authentication Required|404 Not Found|410 Gone|429 Too Many Requests|500 Internal Server Error|502 Bad Gateway|503 Service Unavailable|504 Gateway Timeout)\\b", RegexOption.IGNORE_CASE)
        .findAll(text).map { it.value.lowercase(java.util.Locale.ROOT) }.distinct().toList()
    val tls = listOf("certificate signed by unknown authority", "certificate has expired", "certificate is not valid for").firstOrNull { it in text.lowercase(java.util.Locale.ROOT) }
    val network = listOf("no such host", "connection refused", "i/o timeout", "context deadline exceeded", "connection reset by peer").firstOrNull { it in text.lowercase(java.util.Locale.ROOT) }
    return (listOf(kind) + statuses + listOfNotNull(tls, network)).distinct().joinToString(": ")
}

/** Only commands which can change the selected module graph. A check for
 * upgrades does not mutate it and must not schedule an extra Go query. */
internal fun goCommandChangesLibraries(command: String): Boolean = command in setOf(
    "gopls.tidy", "gopls.vendor", "gopls.upgrade_dependency", "gopls.add_dependency",
    "gopls.remove_dependency", "gopls.go_get_package", "gopls.go_get_module", "gopls.update_go_sum"
)
