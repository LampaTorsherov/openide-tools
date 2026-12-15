package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.util.Alarm
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal const val GO_LIBRARY_PREFIX = "[Go Tools] "
private const val MAX_OUTPUT = 32L * 1024 * 1024
private const val SYNC_DELAY_MS = 850
private val SYNC_LOG = Logger.getInstance("openide.go.libraries.sync")

/** Explicit refresh is always available, even when automatic tool execution is disabled. */
class GoRefreshLibrariesAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val p = e.project
        val visible = p != null && isLocalProject(p) && isDedicatedGoProject(p)
        e.presentation.isEnabledAndVisible = visible
        e.presentation.isEnabled = p?.let { visible && TrustedProjects.isProjectTrusted(it) } == true
    }
    override fun actionPerformed(e: AnActionEvent) {
        val p = e.project ?: return
        if (!isLocalProject(p) || !isDedicatedGoProject(p) || !TrustedProjects.isProjectTrusted(p)) return
        p.getService(GoLibrarySynchronizer::class.java).request(true)
    }
}


/**
 * Project lifetime, single-flight. Never change Go environment values to impose a network mode.
 * Automatic Go queries default on for trusted projects and respect the configured environment.
 * VFS events observe saved/external changes (not keystrokes or an independent cache scan).
 */
@Service(Service.Level.PROJECT)
internal class GoLibrarySynchronizer(private val project: Project) : Disposable {
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
    private val state = GoLibrarySyncState()
    private val app get() = ApplicationManager.getApplication()
    private val base = project.basePath?.let { Path.of(it).toAbsolutePath().normalize() }
    @Volatile private var closed = false
    @Volatile private var indicator: ProgressIndicator? = null
    @Volatile private var watch = setOfNotNull(base)
    @Volatile private var currentTicket: GoLibrarySyncState.Ticket? = null
    private var settled = GoProjectSnapshot()
    private val packageRevision = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var observedPackageRevision = -1L
    fun packagesCurrent(): Boolean = observedPackageRevision == packageRevision.get()
    private val observers = linkedSetOf<(GoProjectSnapshot) -> Unit>()
    @Volatile var snapshot = settled
        private set(value) {
            field = value
            // Observations are published on EDT, never used to edit persisted intent.
            observers.toList().forEach { listener ->
                // A failed/detached view must not interrupt resolution publication.
                runCatching { listener(value) }.onFailure { SYNC_LOG.warn("Go observation view update failed: ${it.javaClass.simpleName}") }
            }
        }
    fun observe(listener: (GoProjectSnapshot) -> Unit): () -> Unit {
        check(app.isDispatchThread)
        observers.add(listener)
        listener(snapshot)
        return { observers.remove(listener) }
    }
    private fun withCurrentInputs(observation: GoProjectSnapshot): GoProjectSnapshot {
        val inputs = runCatching { ProbeSettings.projectConfiguration(project).environmentInputs }.getOrNull() ?: return observation
        return observation.copy(contexts = observation.contexts.mapValues { (_, c) ->
            val merged = c.environmentInputs.filterValues { it.origin !in setOf(GoEnvironmentOrigin.APPLICATION, GoEnvironmentOrigin.PROJECT_LOCAL, GoEnvironmentOrigin.PROJECT_SHARED) }.toMutableMap()
            inputs.forEach { (key, value) -> if (merged[key]?.origin != GoEnvironmentOrigin.LAUNCHER) merged[key] = value }
            c.copy(environmentInputs = merged.toMap())
        })
    }
    fun refreshInputOrigins() {
        if (closed || project.isDisposed) return
        settled = withCurrentInputs(settled)
        snapshot = withCurrentInputs(snapshot)
    }
    private fun publishObservation(next: GoProjectSnapshot) {
        if (next.status in setOf(GoResolutionStatus.FAILED, GoResolutionStatus.STALE, GoResolutionStatus.PARTIAL)) {
            runCatching { ProbeSettings.localProjectRemove(project, GO_ROUTING_HINT_KEY, ProbeSettings.localProjectGet(project, GO_ROUTING_HINT_KEY)) }
        }
        settled = if (next.status == GoResolutionStatus.STALE || next.status == GoResolutionStatus.FAILED) next else withCurrentInputs(next); snapshot = settled
    }
    @Volatile private var configuredHome: Path? = null
    fun observedPresentations(observation: GoProjectSnapshot) = goLibraryPresentations(goProjectionBindings(observation, configuredHome))
    private var requests = emptySet<LocalFileSystem.WatchRequest>()
    private var watchedExternal = emptySet<String>()
    private var watchedFlat = emptySet<String>()
    private var contentSignature = contentRoots()
    // Last resolver's configured/cache exclusions. Native excludes are read separately.
    @Volatile private var observationExcludes = emptySet<Path>()

    /** Project settings and future Project Structure consume the snapshot, never change the launcher from it. */
    fun configuredSdkChanged(home: Path?) {
        configuredHome = home
        if (closed || project.isDisposed) return
        // Show the configured SDK provisionally until the first effective toolchain query.
        try {
            WriteAction.run<RuntimeException> {
                project.getService(GoLibraryProjection::class.java).removeGeneratedModuleLibraries()
                applyGoLibraries(project, goLibraryPresentations(goProjectionBindings(snapshot, configuredHome)))
            }
        } catch (e: Exception) {
            settled = settled.copy(nativeProjection = GoNativeProjectionStatus.FAILED)
            snapshot = snapshot.copy(nativeProjection = GoNativeProjectionStatus.FAILED)
            throw e
        }
    }

    private fun contentRoots(): Pair<Set<Path>, Set<Path>> = ReadAction.computeBlocking<Pair<Set<Path>, Set<Path>>, RuntimeException> {
        val models = ModuleManager.getInstance(project).modules.map { ModuleRootManager.getInstance(it) }
        val roots = models.flatMap { it.contentRoots.toList() }.mapNotNull { runCatching { it.toNioPath().toAbsolutePath().normalize() }.getOrNull() }.toSet()
        val excluded = models.flatMap { it.excludeRoots.toList() }.mapNotNull { runCatching { it.toNioPath().toAbsolutePath().normalize() }.getOrNull() }.toSet()
        (roots.ifEmpty { setOfNotNull(base) }) to excluded
    }

    private val noticePolicy = GoResolutionNoticePolicy()
    private var currentNotice: Notification? = null

    private fun expireNotice() { currentNotice?.expire(); currentNotice = null }
    private fun publishNotice(observation: GoProjectSnapshot, explicit: Boolean) {
        if (!eligible()) return
        val report = observation.diagnosticReport
        val projectionFailed = observation.nativeProjection == GoNativeProjectionStatus.FAILED
        val success = observation.status == GoResolutionStatus.RESOLVED && !projectionFailed && report.groups.isEmpty() && report.omitted == 0
        val key = GoResolutionNoticeKey("${observation.status.name}:${observation.nativeProjection.name}", report, observation.contexts.mapValues { it.value.status.name })
        when (noticePolicy.update(key, success, explicit)) {
            GoNoticeDecision.KEEP -> return
            GoNoticeDecision.EXPIRE -> { expireNotice(); return }
            else -> expireNotice()
        }
        val text = if (projectionFailed) "Go resolution ${observation.status.name.lowercase()}, but publication of IDE libraries or watchers failed. Refresh to retry." else if (success) "Refreshed ${observation.contexts.size} Go resolution contexts." else
            "Go resolution ${observation.status.name.lowercase()}: ${report.summary.ifBlank { "resolution unavailable; see details" }}."
        val notice = NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
            .createNotification(com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(text),
                if (success) NotificationType.INFORMATION else NotificationType.WARNING)
        if (!success) {
            notice.addAction(NotificationAction.createSimple("Show details") {
                if (eligible()) showGoProjectStructure(project, "Dependencies")
            })
            notice.addAction(NotificationAction.createSimple("Go settings") {
                if (eligible()) {
                    val causes = snapshot.diagnosticReport.groups.map { it.key.cause }.toSet()
                    val page = when {
                        GoQueryCause.CONFIGURATION in causes -> "Project"
                        GoQueryCause.START in causes || GoQueryCause.TOOLCHAIN in causes -> "SDKs"
                        causes.any { it in setOf(GoQueryCause.ACCESS, GoQueryCause.PROXY_OFF, GoQueryCause.HTTP, GoQueryCause.TLS, GoQueryCause.CONNECTIVITY, GoQueryCause.CHECKSUM) } -> "Environment"
                        GoQueryCause.MANIFEST in causes -> "Workspace"
                        GoQueryCause.MISSING_MODULE in causes -> "Modules"
                        else -> "Dependencies"
                    }
                    showGoProjectStructure(project, page)
                }
            })
        }
        currentNotice = notice
        notice.notify(project)
    }
    private fun singleReport(dir: Path, cause: GoQueryCause): GoDiagnosticReport = GoDiagnosticCollector().apply {
        record(null, GoQueryDiagnostic(dir, GoQueryOperation.OTHER, cause))
    }.report()

    init {
        // A fresh project can be opened in safe mode and trusted after startup.
        app.messageBus.connect(this).subscribe(TrustedProjectsListener.TOPIC, object : TrustedProjectsListener {
            override fun onProjectTrusted(project: Project) {
                if (project === this@GoLibrarySynchronizer.project) app.invokeLater {
                    if (!closed && !project.isDisposed && TrustedProjects.isProjectTrusted(project)) refreshGoSdk(project, restart = false)
                }
            }
            override fun onProjectUntrusted(project: Project) {
                if (project === this@GoLibrarySynchronizer.project) settingsChanged(scheduleRefresh = false)
            }
        })
        project.messageBus.connect(this).subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
            override fun rootsChanged(event: ModuleRootEvent) {
                if (closed || project.isDisposed) return
                val next = contentRoots()
                if (contentSignature != next) {
                    contentSignature = next
                    settingsChanged()
                    project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONTENT_ROOTS)
                }
            }
        })
        project.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            // Before catches the old path of a renamed/moved manifest; after catches the new one.
            override fun before(events: List<VFileEvent>) = changed(events.filter { it is VFileDeleteEvent || it is VFileMoveEvent || it is VFilePropertyChangeEvent && it.propertyName == "name" })
            override fun after(events: List<VFileEvent>) = changed(events)
        })
    }
    private fun changed(events: List<VFileEvent>) {
        if (closed || project.isDisposed) return
        val contextRoots = contentSignature.first + snapshot.workspaceRoots + snapshot.contexts.values.mapNotNull { it.workspace?.parent }
        val sourceRoots = contentSignature.first + snapshot.contexts.values.flatMap { it.editableRoots }
        val excludes = contentSignature.second + observationExcludes
        if (events.any { event -> event is VFileContentChangeEvent && event.fileSystem is LocalFileSystem &&
                goAbsoluteHostPath(event.path)?.normalize()?.let { isGoSourceStructureEvent(it, sourceRoots, excludes) } == true }) {
            // File content events are saved/refreshed VFS changes, not editor keystrokes.
            // An arbitrary body edit need not resolve dependencies or restart gopls.
            val wasCurrent = packagesCurrent()
            packageRevision.incrementAndGet()
            if (wasCurrent) app.invokeLater { if (!closed && !project.isDisposed && !packagesCurrent()) snapshot = snapshot }
        }
        if (events.any { event -> runCatching {
            if (event.fileSystem !is com.intellij.openapi.vfs.LocalFileSystem) return@runCatching false
            val path = goAbsoluteHostPath(event.path)?.normalize() ?: return@runCatching false
            val renamedOrMoved = event is VFileMoveEvent || event is VFilePropertyChangeEvent && event.propertyName == "name"
            val paths = if (renamedOrMoved) listOfNotNull(path, event.file?.takeIf { it.isValid }?.let { Path.of(it.path).toAbsolutePath().normalize() }).distinct() else listOf(path)
            val directoryEvent = event is VFileCreateEvent && event.isDirectory ||
                event is VFileCopyEvent && event.file.isDirectory ||
                event.file?.isDirectory == true && (event is VFileMoveEvent || event is VFileDeleteEvent || event is VFilePropertyChangeEvent && event.propertyName == "name")
            // Exact manifest paths also cover custom GOWORK names. Directory removal/move may
            // remove a complete module without an individual manifest event.
            paths.any candidate@{ candidate ->
                if (candidate in snapshot.manifests || isGoReplacementRecoveryEvent(candidate, directoryEvent, snapshot.recoveryRoots)) return@candidate true
                if (excludes.any { candidate.startsWith(it) }) return@candidate false
                isGoLibrarySyncPath(candidate, watch) ||
                    (event is VFileCreateEvent || event is VFileCopyEvent || event is VFileDeleteEvent || renamedOrMoved) &&
                        (isGoVendorStructureEvent(candidate, contextRoots, directoryEvent) ||
                            !directoryEvent && isGoSourceStructureEvent(candidate, sourceRoots, excludes)) || directoryEvent && (
                    isGoVendorDirectoryEvent(candidate, contextRoots) || watch.any { it.startsWith(candidate) } ||
                    (event is VFileCreateEvent || event is VFileCopyEvent || event is VFileDeleteEvent || renamedOrMoved) && contentSignature.first.any { root ->
                        candidate.startsWith(root) && !goIgnoredRelativeDirectory(root.relativize(candidate))
                    })
            }
        }.getOrDefault(false) }) {
            packageRevision.incrementAndGet()
            // Preserve the last settled graph during automatic refresh. With
            // automatic refresh disabled, invalidate without spawning Go.
            if (ProbeSettings.autoLibraries(project)) request(false) else settingsChanged()
        }
    }
    private fun eligible() = !closed && !project.isDisposed && base != null && isLocalProject(project) &&
        isDedicatedGoProject(project) && TrustedProjects.isProjectTrusted(project)

    fun canRefreshPackages(): Boolean = eligible()
    fun packageRefreshPending(): Boolean = state.hasPending || state.active != null

    /** The picker may cancel only a refresh it started, not unrelated project
     * work or a request superseded by another user action or manifest change. */
    fun requestPickerRefresh(): (() -> Unit)? {
        check(app.isDispatchThread)
        if (!eligible()) return null
        val owned = !packageRefreshPending()
        request(explicit = true)
        if (!owned) return null
        val revision = state.revision
        return cancel@{
            if (closed || project.isDisposed || !state.cancelOwned(revision)) return@cancel
            currentTicket = null; indicator?.cancel(); alarm.cancelAllRequests()
            snapshot = settled
            project.getServiceIfCreated(GoLifecycleCoordinator::class.java)?.resolutionSettled()
        }
    }

    fun request(explicit: Boolean = false) {
        if (!app.isDispatchThread) { app.invokeLater { request(explicit) }; return }
        if (!eligible() || (!explicit && !ProbeSettings.autoLibraries(project))) return
        state.request(explicit)
        SYNC_LOG.debug("Library refresh queued")
        currentTicket = null
        indicator?.cancel()
        schedule()
    }
    /** Settings changes invalidate work even if automatic refresh is now disabled. */
    fun settingsChanged(scheduleRefresh: Boolean = true, invalidateObservation: Boolean = true) {
        if (!app.isDispatchThread) { app.invokeLater { settingsChanged(scheduleRefresh, invalidateObservation) }; return }
        if (closed || project.isDisposed) return
        if (!eligible()) { expireNotice(); noticePolicy.clear() }
        if (!invalidateObservation && scheduleRefresh) {
            if (ProbeSettings.autoLibraries(project)) {
                if (!state.hasExplicit) request(false)
            } else {
                val cancel = state.disableAutomatic()
                if (cancel) { currentTicket = null; indicator?.cancel() }
                if (!state.hasExplicit) {
                    snapshot = settled
                    alarm.cancelAllRequests()
                    project.getServiceIfCreated(GoLifecycleCoordinator::class.java)?.resolutionSettled()
                }
            }
            return
        }
        val explicit = state.hasExplicit && scheduleRefresh
        if (invalidateObservation) packageRevision.incrementAndGet()
        state.invalidate()
        if (invalidateObservation) publishObservation(settled.stale())
        else snapshot = settled
        currentTicket = null
        indicator?.cancel()
        alarm.cancelAllRequests()
        if (scheduleRefresh) {
            if (explicit || ProbeSettings.autoLibraries(project)) request(explicit)
            else project.getServiceIfCreated(GoLifecycleCoordinator::class.java)?.resolutionSettled()
        }
    }
    private fun schedule() {
        alarm.cancelAllRequests()
        if (!closed && state.active == null && state.hasPending) alarm.addRequest({ start() }, SYNC_DELAY_MS)
    }
    private fun start() {
        if (!eligible()) { state.invalidate(); return }
        val ticket = state.begin() ?: return
        if (!ticket.explicit && !ProbeSettings.autoLibraries(project)) {
            state.finish(ticket)
            snapshot = settled
            project.getServiceIfCreated(GoLifecycleCoordinator::class.java)?.resolutionSettled()
            return
        }
        val dir = requireNotNull(base)
        val config = runCatching { ProbeSettings.projectConfiguration(project) }.getOrElse {
            state.finish(ticket)
            publishObservation(settled.stale().copy(failure = "Invalid Go project configuration", diagnosticReport = singleReport(dir, GoQueryCause.CONFIGURATION)))
            publishNotice(snapshot, ticket.explicit)
            project.getService(GoLifecycleCoordinator::class.java).resolutionSettled()
            return
        }
        val (content, platformExcludes) = contentRoots()
        currentTicket = ticket
        val previous = settled
        val packageTicket = packageRevision.get()
        snapshot = previous.copy(status = GoResolutionStatus.RESOLVING)
        object : Task.Backgroundable(project, "Refresh Go External Libraries", true) {
            private var resolved: GoProjectSnapshot? = null
            private var resolvedExcludes = emptySet<Path>()
            private var resolvedFlatWatch = emptySet<Path>()
            private var failure = "Go project resolution failed."
            private var failureReport = singleReport(dir, GoQueryCause.UNKNOWN)
            private var reported = false
            override fun run(progress: ProgressIndicator) {
                indicator = progress
                val started = System.nanoTime()
                var discoveryMs = 0L
                var resolutionMs = 0L
                var vfsMs = 0L
                var commandCount = 0
                var commandMs = 0L
                val commandTimings = linkedMapOf<String, Long>()
                try {
                    if (closed || currentTicket != ticket || project.isDisposed || !TrustedProjects.isProjectTrusted(project)) throw ProcessCanceledException()
                    progress.checkCanceled()
                    val check = { progress.checkCanceled(); checkGoProjectToolTrust(project) }
                    val invocation = GoToolchain.invocation(config, checkCanceled = check) ?: throw GoQueryFailure("Go executable not found. Check the selected SDK.", diagnostic = GoQueryDiagnostic(dir, GoQueryOperation.ENV, GoQueryCause.START))
                    val env = invocation.environment
                    val configuredExcludes = config.excludedRoots.map { dir.resolve(it).normalize() }
                    val cacheExcludes = listOf("GOMODCACHE", "GOCACHE", "GOROOT").mapNotNull { env[it]?.takeIf(String::isNotBlank)?.let { path -> runCatching { Path.of(path) }.getOrNull() } } +
                        env["GOPATH"].orEmpty().split(java.io.File.pathSeparator).filter(String::isNotBlank).mapNotNull { runCatching { Path.of(it).resolve("pkg/mod") }.getOrNull() }
                    var stage = System.nanoTime()
                    resolvedExcludes = (configuredExcludes + cacheExcludes).toSet()
                    val seeds = discoverGoContexts(content, platformExcludes + resolvedExcludes, progress::checkCanceled)
                    discoveryMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stage)
                    stage = System.nanoTime()
                    val resolver = GoWorkspaceResolver(GoQueryRunner { cwd, args ->
                        val commandStart = System.nanoTime()
                        commandCount++
                        try {
                            val intent = when (goQueryOperation(args)) {
                                GoQueryOperation.ENV -> GoCommandIntent.ENV
                                GoQueryOperation.WORK_EDIT -> GoCommandIntent.WORK_EDIT
                                GoQueryOperation.MODULE_LIST -> GoCommandIntent.MODULE_LIST
                                GoQueryOperation.PACKAGE_LIST, GoQueryOperation.LIST -> GoCommandIntent.PACKAGE_LIST
                                GoQueryOperation.OTHER -> GoCommandIntent.TOOL
                            }
                            val command = invocation.command(intent, cwd, args)
                            runGo(command.executable, command.cwd, command.environment, command.arguments, check)
                        }
                        finally {
                            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - commandStart)
                            commandMs += elapsed
                            val kind = goQueryCommandName(args)
                            commandTimings[kind] = (commandTimings[kind] ?: 0L) + elapsed
                        }
                    }, invocation.packageFlags, check)
                    val queried = resolver.resolve(seeds)
                    val result = queried.copy(contexts = queried.contexts.mapValues { (_, context) ->
                        context.copy(environmentInputs = invocation.environmentInputs.filter { (key, value) -> key in context.effectiveEnvironment || value.unset })
                    })
                    resolutionMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stage)
                    stage = System.nanoTime()
                    val merged = retainStaleGoContexts(result, previous)
                    val recursiveWatch = content + merged.watchedRoots + setOf(dir)
                    val flatWatch = goFlatManifestWatchRoots(merged.manifests, recursiveWatch) +
                        goFlatRecoveryWatchRoots(merged.recoveryRoots, recursiveWatch)
                    val paths = projectedRoots(merged, null).map { it.directory } + merged.workspaceRoots + merged.watchedRoots + flatWatch
                    // Resolve physical VFS roots off EDT and outside the write action.
                    for (path in paths.distinct()) {
                        progress.checkCanceled()
                        val fs = LocalFileSystem.getInstance()
                        if (Files.isDirectory(path) && fs.findFileByNioFile(path)?.let { it.isValid && it.isDirectory } != true)
                            fs.refreshAndFindFileByNioFile(path)
                    }
                    vfsMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stage)
                    resolvedFlatWatch = flatWatch
                    resolved = merged
                } catch (e: ProcessCanceledException) { throw e }
                catch (e: Exception) {
                    progress.checkCanceled()
                    if (e is GoQueryFailure) {
                        failureReport = GoDiagnosticCollector().apply {
                            e.facts.ifEmpty { listOf(GoQueryDiagnostic(dir, GoQueryOperation.OTHER, GoQueryCause.UNKNOWN)) }.forEach { record(null, it) }
                        }.report()
                    } else if (e is GoSdkRootConflictException) failureReport = GoDiagnosticCollector().apply {
                        record(null, GoQueryDiagnostic(dir, GoQueryOperation.ENV, GoQueryCause.CONFIGURATION,
                            parameters = GoCauseParameters(subtype = GoCauseSubtype.GOROOT_CONFLICT)))
                    }.report()
                    else failureReport = singleReport(dir, if (e is java.io.IOException) GoQueryCause.DISCOVERY else if (e is IllegalArgumentException) GoQueryCause.CONFIGURATION else GoQueryCause.UNKNOWN)
                }
                finally {
                    indicator = null
                    SYNC_LOG.info("Go resolution timing: total=${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)}ms, " +
                        "discovery=${discoveryMs}ms, resolution=${resolutionMs}ms, commands=$commandCount/${commandMs}ms, " +
                        "vfs=${vfsMs}ms, candidate=${resolved?.status ?: "none"}, commandMs=$commandTimings")
                }
            }
            private fun isCurrent() = eligible() && state.current(ticket) &&
                runCatching { !goConfigurationDiff(config, ProbeSettings.projectConfiguration(project), false, false).needsResolution }.getOrDefault(false) &&
                contentRoots() == (content to platformExcludes) && (ticket.explicit || ProbeSettings.autoLibraries(project))

            override fun onSuccess() {
                if (!isCurrent()) return
                val result = resolved
                val observation = result ?: previous.stale().copy(failure = failure, diagnosticReport = failureReport)
                val publicationStarted = System.nanoTime()
                val projection = try {
                    if (result != null) {
                        val nextWatch = content + result.watchedRoots + setOf(dir)
                        updateWatchers(nextWatch, resolvedFlatWatch)
                        watch = nextWatch
                    }
                    WriteAction.compute<Boolean, RuntimeException> {
                        applyGoLibraries(project, goLibraryPresentations(goProjectionBindings(observation, configuredHome)))
                    }
                    GoNativeProjectionStatus.CURRENT
                } catch (e: Exception) {
                    SYNC_LOG.warn("Go native projection failed: ${e.javaClass.simpleName}")
                    GoNativeProjectionStatus.FAILED
                }
                if (!isCurrent()) return
                // A successfully queried graph remains available even when native
                // publication fails. Do not report a complete refresh in that case.
                if (result != null) {
                    observationExcludes = resolvedExcludes
                    observedPackageRevision = packageTicket
                }
                val published = observation.copy(nativeProjection = projection)
                publishObservation(published)
                reported = true
                project.getService(GoLifecycleCoordinator::class.java).resolutionSettled()
                SYNC_LOG.info("Go resolution published: contexts=${published.contexts.size}, projection=$projection, publication=${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - publicationStarted)}ms")
                publishNotice(published, ticket.explicit)
            }
            override fun onCancel() {
                if (isCurrent()) {
                    // Cancellation is not a new graph observation. Keep the prior
                    // observation (possibly already stale after a config edit).
                    reported = true
                    snapshot = settled
                    project.getService(GoLifecycleCoordinator::class.java).resolutionSettled()
                }
            }
            override fun onFinished() {
                // Terminal paths with no publication must not leave the UI in
                // RESOLVING or an SDK transition waiting for a discarded result.
                if (!reported && state.current(ticket) && eligible()) {
                    snapshot = settled
                    project.getService(GoLifecycleCoordinator::class.java).resolutionSettled()
                }
                state.finish(ticket)
                if (currentTicket == ticket) currentTicket = null
                if (!closed && !project.isDisposed) { schedule(); snapshot = snapshot }
            }
        }.queue()
    }
    private fun updateWatchers(roots: Set<Path>, flatRoots: Set<Path>) {
        val fs = LocalFileSystem.getInstance()
        val external = roots.filter { path -> contentSignature.first.none { path.startsWith(it) } }.map { it.toString() }.toSet()
        // Negative ancestor candidates survive a workspace -> module transition.
        // Do not add their parent directories to `watch` (the recursive event filter).
        val flat = flatRoots.map { it.toString() }.toSet()
        if (external == watchedExternal && flat == watchedFlat) return
        requests = fs.replaceWatchedRoots(requests, external, flat)
        watchedExternal = external
        watchedFlat = flat
    }
    override fun dispose() {
        observers.clear()
        expireNotice(); noticePolicy.clear()
        closed = true; currentTicket = null; indicator?.cancel()
        LocalFileSystem.getInstance().removeWatchedRoots(requests)
        requests = emptySet()
    }
}

private fun runGo(go: String, dir: Path, env: Map<String, String>, args: List<String>, checkCanceled: () -> Unit): String {
    val command = goQueryCommandName(args)
    val operation = goQueryOperation(args)
    val prefix = "Go $command"
    val output = Files.createTempFile("openide-go-modules-", ".json")
    try {
        val builder = ProcessBuilder(listOf(go) + args).directory(dir.toFile())
            .redirectOutput(output.toFile())
        builder.environment().clear()
        builder.environment().putAll(env)
        checkCanceled()
        val process = try { builder.start() } catch (_: java.io.IOException) {
            throw GoQueryFailure("$prefix could not start. Check the selected executable and working directory.",
                diagnostic = GoQueryDiagnostic(dir, operation, GoQueryCause.START))
        }
        // Drain stderr concurrently so the Go process cannot block on a full pipe.
        // Keep only a fixed-size sample in memory; never write raw stderr to logs or disk.
        val sample = java.io.ByteArrayOutputStream()
        val errorBytes = java.util.concurrent.atomic.AtomicLong()
        val drain = Thread.ofVirtual().start {
            try {
                process.errorStream.use { stream ->
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        errorBytes.addAndGet(count.toLong())
                        synchronized(sample) {
                            val keep = minOf(count, 65536 - sample.size())
                            if (keep > 0) sample.write(buffer, 0, keep)
                        }
                    }
                }
            } catch (_: java.io.IOException) { /* Process stopped or stream closed. */ }
        }
        try {
            val result = goWaitBounded(process, java.time.Duration.ofMinutes(2),
                { Files.size(output) > MAX_OUTPUT || errorBytes.get() > MAX_OUTPUT }, checkCanceled)
            if (result.limit != null) throw GoQueryFailure("$prefix exceeded the time or output limit.",
                diagnostic = GoQueryDiagnostic(dir, operation, if (result.limit == GoBoundedLimit.OUTPUT) GoQueryCause.OUTPUT_LIMIT else GoQueryCause.LIMIT))
            drain.join(1000)
            checkCanceled()
            if (Files.size(output) > MAX_OUTPUT || errorBytes.get() > MAX_OUTPUT)
                throw GoQueryFailure("$prefix exceeded the output limit.",
                    diagnostic = GoQueryDiagnostic(dir, operation, GoQueryCause.OUTPUT_LIMIT, process.exitValue()))
            if (process.exitValue() != 0) {
                // Extract only known diagnostics from bounded stderr; never expose arbitrary raw data.
                val stderr = synchronized(sample) { sample.toString(Charsets.UTF_8) }
                val complete = !drain.isAlive && synchronized(sample) { errorBytes.get() == sample.size().toLong() }
                val facts = goExtractQueryDiagnostics(dir, operation, stderr, process.exitValue()) +
                    listOfNotNull(GoQueryDiagnostic(dir, operation, GoQueryCause.UNKNOWN, process.exitValue(),
                        GoCauseParameters(subtype = GoCauseSubtype.SAMPLE_INCOMPLETE)).takeUnless { complete })
                val vendorUnavailable = goExpectedVendorFallback(args, stderr, complete)
                throw GoQueryFailure("$prefix exited with code ${process.exitValue()}.", vendorUnavailable, facts = facts)
            }
            return Files.readString(output)
        } finally {
            try { goStopBoundedProcess(process) } finally {
                runCatching { process.errorStream.close() }; drain.interrupt()
            }
        }
    } finally { runCatching { Files.deleteIfExists(output) } }
}

/** Publish the in-memory projection. No cache or external root is serialized into an iml. */
private fun applyGoLibraries(project: Project, roots: List<GoLibraryPresentation>): Boolean =
    project.getService(GoLibraryProjection::class.java).publish(roots)
