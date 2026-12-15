package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path
import java.nio.file.Files

internal fun goAutoLibrariesEnabled(saved: String): Boolean = saved != "false"

/** EDT-owned scheduling state. One task at a time; superseded results never commit. */
internal class GoLibrarySyncState {
    data class Ticket(val generation: Long, val explicit: Boolean)
    private var generation = 0L
    private var pending: Boolean? = null
    var active: Ticket? = null
        private set
    val hasPending get() = pending != null
    val revision get() = generation
    fun cancelOwned(revision: Long): Boolean {
        if (revision != generation || (active == null && pending == null)) return false
        invalidate(); return true
    }
    val hasExplicit get() = pending == true || active?.explicit == true

    /** Toggling automatic sync is not cancellation of a user's explicit refresh. */
    fun disableAutomatic(): Boolean {
        if (hasExplicit) return false
        val cancel = active != null
        if (cancel || pending != null) invalidate()
        return cancel
    }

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

/** Shared lexical filter; explicit manifest identities are handled before this policy. */
internal val GO_IGNORED_DIRECTORIES = setOf(".git", ".idea", ".hg", ".svn", "node_modules")
internal fun goIgnoredDirectory(name: String, includeVendor: Boolean = true) =
    name in GO_IGNORED_DIRECTORIES || includeVendor && name == "vendor"
internal fun goIgnoredRelativeDirectory(path: Path, includeVendor: Boolean = true): Boolean {
    val parts = path.map { it.toString() }
    return parts.any { goIgnoredDirectory(it, includeVendor) } || parts.zipWithNext().any { (a, b) ->
        a == "pkg" && b == "mod" || a == "cache" && b == "download"
    }
}

/** Go's automatic workspace lookup can find a manifest in any parent of a
 * query directory, including one that does not exist yet. Keep exact identities,
 * never treat these parents as recursive module discovery roots. */
internal fun goWorkspaceLookupManifests(directory: Path): Set<Path> =
    generateSequence(directory.toAbsolutePath().normalize()) { it.parent }
        .map { it.resolve("go.work") }.toSet()

/** A manifest outside recursive project/resolution roots needs only a flat
 * watch of its containing directory, not of unrelated sibling trees. */
internal fun goFlatManifestWatchRoots(manifests: Collection<Path>, recursiveRoots: Collection<Path>): Set<Path> =
    manifests.mapNotNull { it.parent }.filter { parent -> recursiveRoots.none { parent.startsWith(it) } }.toSet()

/** Watch the nearest existing parent of a missing replacement, not a sibling tree.
 * If the directory exists but its manifest does not, watch the directory too. */
internal fun goFlatRecoveryWatchRoots(recoveryRoots: Collection<Path>, recursiveRoots: Collection<Path>): Set<Path> =
    recoveryRoots.flatMap { root ->
        listOfNotNull(root.takeIf { Files.isDirectory(it) }, generateSequence(root.parent) { it.parent }.firstOrNull { Files.isDirectory(it) })
    }.filter { parent -> recursiveRoots.none { parent.startsWith(it) } }.toSet()

internal fun isGoReplacementRecoveryEvent(path: Path, directory: Boolean, roots: Collection<Path>): Boolean =
    if (directory) roots.any { it.startsWith(path) }
    else path.fileName?.toString() in setOf("go.mod", "go.sum") && path.parent in roots

/** Only manifest events in the project's known workspace/local module directories. */
internal fun isGoLibrarySyncPath(path: Path, roots: Collection<Path>): Boolean {
    val name = path.fileName?.toString() ?: return false
    if (name !in setOf("go.mod", "go.sum", "go.work", "go.work.sum", "modules.txt")) return false
    if (name == "modules.txt" && path.parent?.fileName?.toString() != "vendor") return false
    return roots.any { root ->
        path.startsWith(root) && !goIgnoredRelativeDirectory(root.relativize(path), includeVendor = name != "modules.txt")
    }
}

/** Structural vendor events must be recognized even before a vendor root is resolved.
 * Do not interpret nested directories inside vendored packages as independent vendor roots. */
internal fun isGoVendorDirectoryEvent(path: Path, roots: Collection<Path>): Boolean =
    path.fileName?.toString() == "vendor" && roots.any { root ->
        path.startsWith(root) && path != root && path.parent?.let { !goIgnoredRelativeDirectory(root.relativize(it)) } == true
    }

/** Vendor restore can populate an existing vendor directory without replacing it.
 * Only real structural events under an eligible vendor root matter; content edits
 * are not a second synchronization channel. */
internal fun isGoVendorStructureEvent(path: Path, roots: Collection<Path>, directory: Boolean): Boolean {
    if (!directory && path.fileName?.toString()?.endsWith(".go") != true) return false
    return generateSequence(path) { it.parent }.any { isGoVendorDirectoryEvent(it, roots) }
}

/** A source file may change the observed package set without any manifest edit.
 * Call only for real local VFS events, including saved source content changes (not keystrokes).
 * External editable roots are supplied by the existing resolver, never cache roots.
 */
internal fun isGoSourceStructureEvent(path: Path, roots: Collection<Path>, excludes: Collection<Path>): Boolean {
    val name = path.fileName?.toString() ?: return false
    if (!name.endsWith(".go") || name.startsWith('.') || name.startsWith('_')) return false
    if (excludes.any { path.startsWith(it) }) return false
    return roots.any { root -> path.startsWith(root) && path != root &&
        path.parent?.let { !goIgnoredRelativeDirectory(root.relativize(it)) } == true }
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
internal enum class GoQueryCause(val label: String) {
    VENDOR("vendor mode or inconsistent vendor metadata"),
    SUM_ENTRY("missing go.sum entry"),
    MANIFEST("invalid module or workspace manifest"),
    TOOLCHAIN("toolchain version or availability"),
    ACCESS("repository or proxy authentication/access failure"),
    CHECKSUM("module checksum verification failed"),
    HTTP("HTTP repository/proxy failure"),
    DISCOVERY("project discovery failed"),
    PROTOCOL("invalid Go metadata"),
    CONFIGURATION("invalid Go configuration"),
    TLS("TLS certificate error"),
    CONNECTIVITY("network or proxy connectivity error"),
    PROXY_OFF("module lookup disabled by GOPROXY=off"),
    MISSING_PACKAGE("required module does not provide an imported package"),
    MISSING_MODULE("module not found"),
    UNKNOWN("module resolution failed"),
    START("process could not start"), LIMIT("time or output limit"), OUTPUT_LIMIT("output limit")
}
internal enum class GoQueryOperation { ENV, WORK_EDIT, MODULE_LIST, PACKAGE_LIST, LIST, OTHER }
internal fun goQueryOperation(args: List<String>): GoQueryOperation = when (goQueryCommandName(args)) {
    "env" -> GoQueryOperation.ENV
    "work edit" -> GoQueryOperation.WORK_EDIT
    "list -m" -> GoQueryOperation.MODULE_LIST
    "list -deps" -> GoQueryOperation.PACKAGE_LIST
    "list" -> GoQueryOperation.LIST
    else -> GoQueryOperation.OTHER
}
/** Local typed occurrence. No raw command, environment or stderr. */
internal data class GoQueryDiagnostic(val directory: Path, val operation: GoQueryOperation,
                                      val cause: GoQueryCause, val exitCode: Int? = null,
                                      val parameters: GoCauseParameters = GoCauseParameters())

internal fun goQueryCause(stderr: String): GoQueryCause {
    val text = stderr.lowercase(java.util.Locale.ROOT)
    return when {
        "inconsistent vendoring" in text || "can't compute 'all' using the vendor directory" in text || "cannot compute 'all' using the vendor directory" in text -> GoQueryCause.VENDOR
        "missing go.sum entry" in text -> GoQueryCause.SUM_ENTRY
        "errors parsing go.mod" in text || "errors parsing go.work" in text || "unknown directive" in text -> GoQueryCause.MANIFEST
        "requires go" in text || "toolchain not available" in text -> GoQueryCause.TOOLCHAIN
        "401 unauthorized" in text || "403 forbidden" in text || "407 proxy authentication" in text || "authentication failed" in text -> GoQueryCause.ACCESS
        "checksum mismatch" in text || "security error" in text || "verifying module" in text -> GoQueryCause.CHECKSUM
        "certificate" in text || "x509" in text -> GoQueryCause.TLS
        "no such host" in text || "connection refused" in text || "connection reset by peer" in text || "i/o timeout" in text || "context deadline exceeded" in text || "proxyconnect" in text -> GoQueryCause.CONNECTIVITY
        "module lookup disabled by goproxy=off" in text -> GoQueryCause.PROXY_OFF
        "no required module provides package" in text -> GoQueryCause.MISSING_PACKAGE
        "go.mod file not found" in text || "cannot find main module" in text -> GoQueryCause.MISSING_MODULE
        else -> GoQueryCause.UNKNOWN
    }
}

internal fun goQueryFailureKind(stderr: String): String = goQueryCause(stderr).label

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
