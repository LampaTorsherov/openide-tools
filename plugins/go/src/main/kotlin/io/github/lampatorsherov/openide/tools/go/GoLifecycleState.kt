package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

/** Session identity, not a notification, process id or sync generation. Never log this value. */
internal class GoLifecycleState<T> {
    enum class Action { NONE, WAIT, START, STOP, REPLACE }
    var desired: T? = null
        private set
    var pending: T? = null
        private set
    var applied: List<T> = emptyList()
        private set

    private var serial = 0L
    private var stopping = false
    private var restartAfterStop = false
    /** Read-only acknowledgement; a registered client alone is not a settled session. */
    fun reconciled(intent: T): Boolean = !stopping && pending == null && desired == intent && applied == listOf(intent)

    fun submitted(intent: T): Long { check(pending == null); pending = intent; return ++serial }
    /** Completion is for the native request, not proof of client registration. */
    fun completed(ticket: Long): Boolean {
        if (ticket != serial || pending == null) return false
        pending = null
        return true
    }
    fun stopSubmitted(replace: Boolean) { stopping = true; restartAfterStop = replace }
    fun stopCompleted(actualEmpty: Boolean): Boolean {
        if (!stopping || !actualEmpty) return false
        stopping = false
        val restart = restartAfterStop
        restartAfterStop = false
        return restart
    }
    fun invalidate() { serial++; stopping = false; restartAfterStop = false; desired = null; pending = null; applied = emptyList() }
    fun decide(next: T?, actual: List<T>, demand: Boolean, allowStart: Boolean = true, deferReplacement: Boolean = false): Action {
        desired = next
        applied = actual.toList()
        // A native start is asynchronous. Do not send a second explicit start while
        // it is in flight; on native Job completion reconcile actual registration.
        if (pending != null || stopping) {
            if (stopping && next != null && demand && allowStart) restartAfterStop = true
            return Action.WAIT
        }
        if (next == null) return if (actual.isEmpty()) Action.NONE else Action.STOP
        if (actual.size == 1 && actual.single() == next) return Action.NONE
        if (deferReplacement && actual.isNotEmpty()) return Action.WAIT
        if (actual.isNotEmpty()) return if (demand) Action.REPLACE else Action.STOP
        return if (demand && allowStart) Action.START else Action.NONE
    }
}

/** A workspace inside project content may use its parent folder. An external
 * go.work does not grant the LSP client/server a directory tree: its actual
 * members discover the workspace via the normal Go environment. */
internal data class GoFolderContext(val key: Path, val workspace: Path?, val members: Set<Path>)
internal fun goWorkspaceFolders(base: Set<Path>, contexts: Collection<GoFolderContext>): Set<Path> {
    val content = base.filter { it.parent != null }.toSet()
    val folders = contexts.flatMap { c ->
        if (c.workspace != null && c.key == c.workspace) {
            val parent = c.workspace.parent
            if (parent != null && content.any { parent.startsWith(it) }) listOf(parent)
            else c.members.toList()
        } else c.members.ifEmpty { setOf(c.key) }.toList()
    }.filter { it.parent != null }.toSet()
    if (folders.isEmpty()) return content
    return folders + content.filter { root -> folders.none { it.startsWith(root) || root.startsWith(it) } }
}

internal enum class GoProjectionChange { NONE, PRESENTATION, PHYSICAL }
internal fun <R, M> goProjectionChange(old: Map<R, M>, next: Map<R, M>): GoProjectionChange = when {
    old.keys != next.keys -> GoProjectionChange.PHYSICAL
    old != next -> GoProjectionChange.PRESENTATION
    else -> GoProjectionChange.NONE
}

internal enum class GoSdkStep { WRITE, LIBRARIES, REFRESH }

/** Each EDT completion owns just one attachment. Background reconciliation
 * (startup or registry change) must not defer an existing client's replacement. */
internal class GoSdkTransition {
    private enum class Phase { BACKGROUND, ATTACH, RESOLVE }
    private var epoch = 0L
    private var phase: Phase? = null
    val trust = GoTrustRestoreBarrier()
    val deferReplacement get() = phase == Phase.ATTACH || phase == Phase.RESOLVE

    fun begin(explicit: Boolean): Long {
        // Replacing a pending refresh supersedes its trust-restoration wait.
        // A late resolver terminal event must not release the new attachment.
        if (trust.waiting) trust.begin(true)
        phase = if (explicit) Phase.ATTACH else Phase.BACKGROUND
        return ++epoch
    }
    fun current(ticket: Long) = epoch == ticket && (phase == Phase.ATTACH || phase == Phase.BACKGROUND)

    fun attached(ticket: Long, resolve: Boolean, hasHome: Boolean = true): Boolean {
        if (!current(ticket)) return false
        phase = if (phase == Phase.ATTACH && resolve && hasHome) Phase.RESOLVE else null
        trust.attached(resolve)
        return true
    }

    /** Native writes can synchronously notify listeners and start a newer
     * transition. Recheck ownership before each subsequent side effect. */
    fun commit(ticket: Long, hasHome: Boolean, write: () -> Unit, publish: () -> Unit,
               refresh: () -> Boolean, completed: (GoSdkStep?) -> Unit) {
        if (!current(ticket)) return
        fun <T> runStep(step: GoSdkStep, operation: () -> T): T = try {
            operation()
        } catch (failure: Throwable) {
            // Release this attachment even on cancellation. Never turn a
            // failed operation into a wait for a nonexistent resolver.
            if (attached(ticket, resolve = false)) completed(step)
            throw failure
        }
        runStep(GoSdkStep.WRITE, write)
        if (!current(ticket)) return
        runStep(GoSdkStep.LIBRARIES, publish)
        if (!current(ticket)) return
        val queued = runStep(GoSdkStep.REFRESH, refresh)
        if (attached(ticket, queued, hasHome)) completed(null)
    }

    fun settled() {
        if (phase == Phase.RESOLVE) phase = null
        trust.settled()
    }
    fun invalidate() { epoch++; phase = null; trust.clear() }
}

/** On re-trust of an already open dedicated project, wait for the SDK and
 * current graph rather than starting an obsolete descriptor and replacing it.
 * A canceled/failed terminal resolution releases the barrier as well. */
internal class GoTrustRestoreBarrier {
    private enum class Phase { ATTACH, RESOLVE }
    private var phase: Phase? = null
    val waiting get() = phase != null
    fun begin(enabled: Boolean) { phase = if (enabled) Phase.ATTACH else null }
    fun attached(resolve: Boolean) { if (phase == Phase.ATTACH) phase = if (resolve) Phase.RESOLVE else null }
    fun settled() { if (phase == Phase.RESOLVE) phase = null }
    fun clear() { phase = null }
}
