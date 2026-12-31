package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.TrustedFiles
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.openapi.Disposable
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.platform.lsp.api.LspClientManagerListener
import com.intellij.platform.lsp.impl.LspClientManagerImpl
import kotlinx.coroutines.Job

internal enum class GoLifecycleReason { DEMAND, CONFIGURATION, SDK, SNAPSHOT, CONTENT_ROOTS, TRUST, NATIVE_ACK, OWNED_STOP_COMPLETED, CHANGED_DURING_START }

/** One owner of plugin-initiated LSP starts/stops. The native manager still owns
 * clients, process lifetime, editor synchronization, and its own manual actions.
 * EDT serializes decisions; descriptor discovery runs on a pooled thread. */
@Service(Service.Level.PROJECT)
internal class GoLifecycleCoordinator(private val project: Project) : Disposable {
    private val app get() = ApplicationManager.getApplication()
    private val provider = GoLspIntegrationProvider::class.java
    private val manager = LspClientManager.getInstance(project)
    private val state = GoLifecycleState<GoLspIntent>()
    private val sdkTransition = GoSdkTransition()
    private val trustRestore = sdkTransition.trust
    private var sdkNotice: Notification? = null
    private val log = Logger.getInstance("openide.go.lifecycle")
    private var generation = 0L
    private var reason = GoLifecycleReason.DEMAND
    private var dirty = false
    private var allowStart = false
    private var computing = false
    private var queued = false
    private var startJob: Job? = null
    private var confirmedDescriptor: GoLspDescriptor? = null
    private var confirmedIntent: GoLspIntent? = null
    private var requestStamp: Long? = null
    private var adapterUnavailable = false
    private var adapterNotice: Notification? = null
    private var demandSerial = 0L
    private var lastProblem: GoLspProblem? = null
    private var currentNotice: Notification? = null
    private fun expireNotice() { currentNotice?.expire(); currentNotice = null; lastProblem = null }
    @Volatile private var closed = false

    init {
        // Observe actual native registration/removal; the pinned 263 adapter below
        // also observes completion of the submission Job (including a drop).
        // Neither signal is inferred from a delay or server process id.
        try {
            subscribeNativeAcknowledgements()
        } catch (_: LinkageError) {
            adapterUnavailable = true
            log.warn("Native Go LSP registration listener unavailable")
        }
        app.messageBus.connect(this).subscribe(TrustedProjectsListener.TOPIC, object : TrustedProjectsListener {
            override fun onProjectTrusted(project: Project) {
                if (project === this@GoLifecycleCoordinator.project) {
                    val restore = Runnable {
                        if (closed || project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return@Runnable
                        trustRestore.begin(isDedicatedGoProject(project) && GoSettings.autoLibraries(project))
                        request(GoLifecycleReason.TRUST)
                    }
                    if (app.isDispatchThread) restore.run() else app.invokeLater(restore)
                }
            }
            override fun onProjectUntrusted(project: Project) {
                if (project !== this@GoLifecycleCoordinator.project) return
                // A revoke and a restore can share one EDT turn. Retire this
                // generation on the event, independent of later eligibility.
                val revoke = Runnable {
                    if (closed || project.isDisposed) return@Runnable
                    generation++
                    retireSession()
                }
                if (app.isDispatchThread) revoke.run() else app.invokeLater(revoke)
            }
        })
    }

    @Suppress("UnstableApiUsage")
    private fun subscribeNativeAcknowledgements() {
        manager.addListener(object : LspClientManagerListener {
            override fun clientAdded(lspClient: LspClient) {
                if (lspClient.descriptor !is GoLspDescriptor) return
                // Do not invoke the manager from its own listener or hold its locks.
                app.invokeLater {
                    if (closed || project.isDisposed) return@invokeLater
                    request(GoLifecycleReason.NATIVE_ACK)
                }
            }
            override fun clientRemoved(lspClient: LspClient) {
                if (lspClient.descriptor !is GoLspDescriptor) return
                app.invokeLater {
                    if (closed || project.isDisposed) return@invokeLater
                    val stopped = state.stopCompleted(manager.getClients(provider).isEmpty())
                    request(if (stopped) GoLifecycleReason.OWNED_STOP_COMPLETED else GoLifecycleReason.NATIVE_ACK)
                }
            }
        }, this, false)
    }

    /** Diagnostic observation on EDT; does not request, start or retain a client. */
    val waitingForSdk get() = sdkTransition.deferReplacement || trustRestore.waiting

    fun isReconciled(client: LspClient): Boolean {
        check(app.isDispatchThread)
        if (closed || project.isDisposed || dirty || queued || computing || waitingForSdk) return false
        if (manager.getClients(provider).singleOrNull() !== client || !goSessionCurrent(project, client)) return false
        val descriptor = client.descriptor as? GoLspDescriptor ?: return false
        val intent = if (descriptor === confirmedDescriptor) confirmedIntent ?: descriptor.intent else descriptor.intent
        return state.reconciled(intent)
    }

    /** Called by SDK reconciliation on EDT. Its async callbacks share this epoch. */
    fun beginSdkChange(explicit: Boolean): Long = sdkTransition.begin(explicit).also { request(GoLifecycleReason.SDK) }
    fun isCurrentSdkChange(ticket: Long): Boolean = !closed && !project.isDisposed && sdkTransition.current(ticket)
    fun skipSdkChange(ticket: Long) {
        if (sdkTransition.attached(ticket, resolve = false)) request(GoLifecycleReason.SDK)
    }

    fun commitSdkChange(ticket: Long, hasHome: Boolean, write: () -> Unit, publish: () -> Unit,
                        refresh: () -> Boolean): GoSdkStep? {
        check(app.isDispatchThread)
        if (!isCurrentSdkChange(ticket)) return null
        var completed = false
        var failed: GoSdkStep? = null
        try {
            sdkTransition.commit(ticket, hasHome, write, publish, refresh) { step ->
                completed = true
                failed = step
            }
        } catch (e: Exception) {
            if (e is com.intellij.openapi.progress.ProcessCanceledException || e is java.util.concurrent.CancellationException)
                throw e
            // A superseded callback must not overwrite the newer notification.
            val step = failed ?: return null
            if (closed || project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return null
            val message = when (step) {
                GoSdkStep.WRITE -> "Could not apply the Go SDK to the project."
                GoSdkStep.LIBRARIES -> "Go SDK applied, but IDE library publication failed."
                GoSdkStep.REFRESH -> "Go SDK applied, but dependency refresh could not be started."
            }
            clearSdkNotice()
            sdkNotice = NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                .createNotification("$message Check the SDK selection in Go Project Structure.", NotificationType.WARNING)
            sdkNotice?.notify(project)
        } finally {
            if (completed) request(GoLifecycleReason.SDK)
        }
        if (completed && failed == null) clearSdkNotice()
        return failed
    }
    private fun clearSdkNotice() { sdkNotice?.expire(); sdkNotice = null }

    fun resolutionSettled() {
        sdkTransition.settled()
        request(GoLifecycleReason.SNAPSHOT)
    }

    fun request(source: GoLifecycleReason) {
        if (closed || project.isDisposed) return
        if (!app.isDispatchThread) { app.invokeLater { request(source) }; return }
        generation++
        if (source != GoLifecycleReason.NATIVE_ACK && source != GoLifecycleReason.CHANGED_DURING_START && source != GoLifecycleReason.OWNED_STOP_COMPLETED) {
            requestStamp = if (adapterUnavailable) null else nativeStamp()
            demandSerial++
        }
        reason = source
        dirty = true
        // A callback alone must not resurrect a manually stopped server.
        allowStart = allowStart || source != GoLifecycleReason.NATIVE_ACK
        if (!queued) {
            queued = true
            app.invokeLater { queued = false; drain() }
        }
    }

    private fun eligible() = !closed && !project.isDisposed && !project.isDefault &&
        isLocalProject(project) && TrustedProjects.isProjectTrusted(project) && isGoProject(project)

    private fun retireSession() {
        dirty = false
        allowStart = false
        sdkTransition.invalidate()
        clearSdkNotice()
        state.invalidate()
        confirmedDescriptor = null; confirmedIntent = null
        startJob?.cancel()
        startJob = null
        expireNotice()
        // Cancellation plus the native stop stamp fences outstanding requests.
        val clients = manager.getClients(provider)
        clients.forEach { (it.descriptor as? GoLspDescriptor)?.revokeTrust() }
        if (clients.isNotEmpty()) state.stopSubmitted(false)
        manager.stopClients(provider)
        state.stopCompleted(manager.getClients(provider).isEmpty())
    }

    private fun drain() {
        if (closed || project.isDisposed || !dirty) return
        // Trust loss must stop existing clients even during descriptor discovery.
        if (!eligible()) {
            retireSession()
            return
        }
        if (trustRestore.waiting || computing) return
        dirty = false
        val ticket = generation
        val cause = reason
        val mayStart = allowStart
        val stamp = requestStamp
        allowStart = false
        // No tool discovery or warnings just for opening a project with no editor demand.
        if (state.pending == null && manager.getClients(provider).isEmpty() && openGoFiles().isEmpty()) { expireNotice(); return }
        val captureBootstrap = manager.getClients(provider).any { client ->
            val native = client.descriptor as? GoLspDescriptor
            native != null && native !== confirmedDescriptor && native.intent.contexts.isEmpty()
        }
        val captureHint = captureBootstrap || cause == GoLifecycleReason.SNAPSHOT || manager.getClients(provider).isEmpty()
        computing = true
        app.executeOnPooledThread {
            val result = try {
                if (eligible()) desiredGoDescriptor(project, captureBootstrap, captureHint) else GoDesiredSession(null)
            } catch (e: Exception) {
                // Do not include an exception message: configuration/env can contain credentials.
                if (!closed && !project.isDisposed) log.warn("Go lifecycle descriptor unavailable (${e.javaClass.simpleName})")
                GoDesiredSession(null, GoLspProblem.CONFIGURATION)
            }
            app.invokeLater {
                computing = false
                if (closed || project.isDisposed) return@invokeLater
                if (ticket == generation && eligible()) reconcile(result, cause, mayStart, stamp)
                else if (ticket != generation) allowStart = allowStart || mayStart
                drain()
            }
        }
    }

    @Suppress("UnstableApiUsage")
    private fun openGoFiles(): List<VirtualFile> = ReadAction.computeBlocking<List<VirtualFile>, RuntimeException> {
        val files = FileEditorManager.getInstance(project).openFiles.toList()
        files.filter { isGoFile(it) && TrustedFiles.isTrusted(it, project) }.distinct()
    }

    private fun hasDemand(descriptor: GoLspDescriptor, files: List<VirtualFile>): Boolean = ReadAction.computeBlocking<Boolean, RuntimeException> {
        files.any { descriptor.isSupportedFile(it) }
    }

    private fun reportProblem(problem: GoLspProblem?, demand: Boolean) {
        if (problem == null || !demand) { expireNotice(); return }
        if (lastProblem == problem) return
        expireNotice()
        lastProblem = problem
        val message = when (problem) {
            GoLspProblem.GO_UNAVAILABLE -> "Selected Go executable unavailable. Check Settings > Go."
            GoLspProblem.GOPLS_UNAVAILABLE -> "gopls not found. Configure its path in Settings > Go, or install it yourself."
            GoLspProblem.CONFIGURATION -> "Invalid Go project configuration. Check Settings > Go."
            GoLspProblem.GOROOT_CONFLICT -> "GOROOT does not identify the selected SDK. Check Go Project Structure > Environment and SDKs."
        }
        val notice = NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
            .createNotification(message, NotificationType.WARNING)
        notice.addAction(NotificationAction.createSimple("Go settings") {
            if (eligible()) {
                if (problem == GoLspProblem.GOPLS_UNAVAILABLE)
                    com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(project, GoSettingsConfigurable::class.java)
                else showGoProjectStructure(project, if (problem == GoLspProblem.GOROOT_CONFLICT) "Environment" else "Project")
            }
        })
        currentNotice = notice
        notice.notify(project)
    }

    private fun reconcile(result: GoDesiredSession, cause: GoLifecycleReason, mayStart: Boolean, stamp: Long?) {
        val descriptor = result.descriptor
        // The local hint is an optimization, not user configuration. A stale
        // asynchronous computation cannot write it; an unavailable store is harmless.
        result.routingHintUpdate?.let { value ->
            runCatching {
                val old = GoSettings.localProjectGet(project, GO_ROUTING_HINT_KEY)
                if (old != value) {
                    if (value.isEmpty()) GoSettings.localProjectRemove(project, GO_ROUTING_HINT_KEY, old)
                    else GoSettings.localProjectPut(project, GO_ROUTING_HINT_KEY, value)
                    log.debug("Go lifecycle: local routing hint ${if (value.isEmpty()) "cleared" else "stored"}")
                }
            }.onFailure { log.debug("Go lifecycle: local routing hint store unavailable") }
        }
        val files = openGoFiles()
        reportProblem(result.problem, files.isNotEmpty())
        val clients = manager.getClients(provider)
        val native = clients.mapNotNull { it.descriptor as? GoLspDescriptor }
        val single = native.singleOrNull()
        if (single !== confirmedDescriptor) { confirmedDescriptor = null; confirmedIntent = null }
        if (single != null && confirmedIntent == null && descriptor != null && single.intent.contexts.isEmpty() &&
            single.intent.copy(contexts = descriptor.intent.contexts) == descriptor.intent &&
            goInitialObservationConfirms(single.bootstrap, descriptor.bootstrap, descriptor.intent.contexts)) {
            // Same actual invocation, folders, routing, local inputs and complete
            // observation. Learn its graph once without restarting that client.
            confirmedDescriptor = single; confirmedIntent = descriptor.intent
            log.debug("Go lifecycle: initial observation confirmed existing native descriptor")
        }
        val actual = native.map { if (it === confirmedDescriptor) confirmedIntent ?: it.intent else it.intent }
        val demand = descriptor != null && hasDemand(descriptor, files)
        val action = state.decide(descriptor?.intent, actual, demand, mayStart, sdkTransition.deferReplacement)
        if (log.isDebugEnabled) log.debug("Go lifecycle: reason=$cause, action=$action, clients=${clients.size}, demand=$demand, routingHint=${result.usedRoutingHint}")
        if (log.isDebugEnabled && action == GoLifecycleState.Action.REPLACE && actual.size == 1 && descriptor != null) {
            val old = actual.single(); val next = descriptor.intent
            log.debug("Go lifecycle replacement: launcher=${old.executable != next.executable || old.goExecutable != next.goExecutable || old.workingDirectory != next.workingDirectory}, " +
                "environment=${old.environment != next.environment}, semantic=${old.semantic != next.semantic}, " +
                "workspace=${old.workspace != next.workspace}, routingAdded=${(next.routing - old.routing).size}, routingRemoved=${(old.routing - next.routing).size}, " +
                "contexts=${old.contexts != next.contexts}, initial=${old.contexts.isEmpty()}, bootstrapMatches=${single?.bootstrap?.let { it == descriptor.bootstrap } == true}")
        }
        if (action == GoLifecycleState.Action.REPLACE || action == GoLifecycleState.Action.STOP) {
            project.getService(GoVisionRevision::class.java).changed(discardTargets = true)
            state.stopSubmitted(action == GoLifecycleState.Action.REPLACE)
            manager.stopClients(provider)
            requestStamp = if (adapterUnavailable) null else nativeStamp() // after our own stop, before asynchronous removal
            // stop may complete synchronously, or via clientRemoved. Never submit
            // a replacement while the old native descriptor is still registered.
            if (state.stopCompleted(manager.getClients(provider).isEmpty()) && action == GoLifecycleState.Action.REPLACE)
                request(GoLifecycleReason.OWNED_STOP_COMPLETED)
        }
        if (action == GoLifecycleState.Action.START) submit(requireNotNull(descriptor), stamp)
    }

    /** Pinned 263 upstream adapter. The internal Job is the completion fence;
     * clientAdded alone cannot acknowledge deduplication/rejection/cancellation. */
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE", "UnstableApiUsage")
    private fun nativeStamp(): Long? = try {
        (manager as? LspClientManagerImpl)?.startRequestStamp()
    } catch (_: LinkageError) { null }

    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE", "UnstableApiUsage")
    private fun nativeStart(next: GoLspDescriptor, stamp: Long?): Job? {
        val impl = manager as? LspClientManagerImpl ?: error("Unsupported native LSP manager")
        return impl.ensureStarted(provider, next, requireNotNull(stamp) { "Native start stamp unavailable" })
    }

    // An incompatible manager cannot provide a stop fence or a completion receipt.
    // Avoid retrying it on every editor event. Never fall back to an untracked start.
    private fun unavailableAdapter() {
        adapterUnavailable = true
        if (adapterNotice != null || !eligible()) return
        val notice = NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
            .createNotification("Cannot start gopls. The installed IDE lacks the LSP lifecycle API required by Go Tools. " +
                "Use a plugin build compatible with this IDE.", NotificationType.WARNING)
        adapterNotice = notice
        notice.notify(project)
    }

    private fun submit(next: GoLspDescriptor, stamp: Long?) {
        if (stamp == null || adapterUnavailable) {
            unavailableAdapter()
            return
        }
        val ticket = state.submitted(next.intent)
        val requestedAt = demandSerial
        val job = try { nativeStart(next, stamp) } catch (e: Exception) {
            log.warn("Go native LSP submission unavailable (${e.javaClass.simpleName})")
            null
        } catch (e: LinkageError) {
            log.warn("Go native LSP adapter linkage unavailable (${e.javaClass.simpleName})")
            adapterUnavailable = true
            null
        }
        startJob = job
        fun finished() {
            app.invokeLater {
                if (closed || project.isDisposed || !state.completed(ticket)) return@invokeLater
                startJob = null
                // A genuinely newer desired state must be reconciled, even if its
                // request was drained while pending. A rejected unchanged start
                // is not retried just because its Job completed.
                val changed = state.desired != next.intent
                val actual = manager.getClients(provider).mapNotNull { (it.descriptor as? GoLspDescriptor)?.intent }
                if (adapterUnavailable) unavailableAdapter()
                else if (actual.isEmpty() && !changed && eligible()) log.warn("Go native LSP request completed without a registered client")
                request(if (changed || demandSerial != requestedAt) GoLifecycleReason.CHANGED_DURING_START else GoLifecycleReason.NATIVE_ACK)
            }
        }
        if (job == null) finished() else job.invokeOnCompletion { finished() }
    }

    override fun dispose() {
        closed = true
        sdkTransition.invalidate()
        startJob?.cancel()
        clearSdkNotice()
        expireNotice()
        adapterNotice?.expire()
        adapterNotice = null
    }
}

/** Both native demand sources feed the same coordinator, never a second owner. */
class GoEditorDemandListener(private val project: Project) : com.intellij.openapi.fileEditor.FileEditorManagerListener {
    override fun selectionChanged(event: com.intellij.openapi.fileEditor.FileEditorManagerEvent) {
        // In a split the old editor can stay visible. Re-selecting it must not revive a previous jump.
        val old = (event.oldEditor as? com.intellij.openapi.fileEditor.TextEditor)?.editor ?: return
        if (old.isDisposed || old.project !== project || old === (event.newEditor as? com.intellij.openapi.fileEditor.TextEditor)?.editor) return
        goCancelDeclaration(old)
        goCancelPendingTarget(old)
    }

    override fun fileOpened(source: FileEditorManager, file: VirtualFile) {
        if (source !== FileEditorManager.getInstance(project) || !isGoFile(file) ||
            !isLocalProject(project) || !TrustedProjects.isProjectTrusted(project) || !isGoProject(project)) return
        project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.DEMAND)
    }
}
