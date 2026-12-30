package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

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

/** Only real module/content/vendor directories can own a recursive watch.
 * Never register a volume root, even if a manifest happens to be there. */
internal fun goRecursiveWatchRoots(roots: Collection<Path>): Set<Path> = roots.asSequence()
    .map { it.toAbsolutePath().normalize() }
    .filter { it.parent != null && Files.isDirectory(it) }
    .mapNotNull { path -> runCatching { path.toRealPath() }.getOrNull() }
    .filter { it.parent != null }.toSet()

/** Potential ancestor workspaces and missing replacements are exact file
 * identities, not directory subscriptions. Probe only uncovered inputs. */
internal fun goExternalProbePaths(manifests: Collection<Path>, recoveryRoots: Collection<Path>,
                                  recursiveRoots: Collection<Path>): Set<Path> =
    (manifests + recoveryRoots.flatMap { listOf(it.resolve("go.mod"), it.resolve("go.sum")) })
        .filter { path -> recursiveRoots.none { path.startsWith(it) } }.toSet()

internal data class GoInputStamp(val modified: FileTime, val created: FileTime, val size: Long,
                                 val fileKey: String?, val regular: Boolean, val directory: Boolean,
                                 val workDigest: String? = null)

internal const val GO_WORK_PROBE_LIMIT = 1024 * 1024

/** Bound the stream too, in case a file grows after stat. Keep the attributes
 * when a manifest is oversized, unreadable or changing under the probe. */
private fun goWorkDigest(path: Path, size: Long): String? {
    if (size !in 0L..GO_WORK_PROBE_LIMIT.toLong()) return null
    return try {
        val bytes = Files.newInputStream(path).use { it.readNBytes(GO_WORK_PROBE_LIMIT + 1) }
        if (bytes.size.toLong() != size) null
        else java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
    } catch (_: java.io.IOException) { null }
    catch (_: SecurityException) { null }
}

/** Off EDT, exact paths only. Potential ancestors and recovery files stay
 * metadata-only. Null represents an absent/unreadable attribute record. */
internal fun goInputStamp(path: Path, activeWork: Boolean): GoInputStamp? = try {
    val a = Files.readAttributes(path, BasicFileAttributes::class.java)
    GoInputStamp(a.lastModifiedTime(), a.creationTime(), a.size(), a.fileKey()?.toString(), a.isRegularFile, a.isDirectory,
        if (activeWork && a.isRegularFile) goWorkDigest(path, a.size()) else null)
} catch (_: java.io.IOException) { null }
catch (_: SecurityException) { null }

internal fun goInputStamps(paths: Collection<Path>, activeWork: Set<Path> = emptySet()): Map<Path, GoInputStamp?> =
    paths.associateWith { path -> goInputStamp(path, path in activeWork) }

/** Vendor next to an external workspace is a specific subtree, not permission
 * to classify arbitrary siblings of that workspace as project inputs. */
internal fun isGoWorkspaceVendorEvent(path: Path, roots: Collection<Path>, directory: Boolean): Boolean =
    roots.any { root -> path.startsWith(root) && (directory || path.fileName?.toString()?.endsWith(".go") == true || path == root.resolve("modules.txt")) }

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

/** A whole package may move without a separate event for any child file.
 * Use the old path in before and the new path in after, including local replacements. */
internal fun isGoEditableDirectoryEvent(path: Path, roots: Collection<Path>, excludes: Collection<Path>): Boolean =
    excludes.none { path.startsWith(it) } && roots.any { root ->
        root.parent != null && path.startsWith(root) && !goIgnoredRelativeDirectory(root.relativize(path))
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

/** Only commands which can change the selected module graph. A check for
 * upgrades does not mutate it and must not schedule an extra Go query. */
internal fun goCommandChangesLibraries(command: String): Boolean = command in setOf(
    "gopls.tidy", "gopls.vendor", "gopls.upgrade_dependency", "gopls.add_dependency",
    "gopls.remove_dependency", "gopls.go_get_package", "gopls.go_get_module", "gopls.update_go_sum"
)
