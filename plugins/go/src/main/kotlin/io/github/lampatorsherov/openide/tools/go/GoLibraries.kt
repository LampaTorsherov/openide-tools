package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.trustedProjects.TrustedProjectsListener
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
        e.presentation.isEnabled = visible && p != null && TrustedProjects.isProjectTrusted(p)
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
    @Volatile var snapshot = GoProjectSnapshot()
        private set
    private var configuredHome: Path? = null
    private var requests = emptySet<LocalFileSystem.WatchRequest>()
    private var watchedExternal = emptySet<String>()
    private var contentSignature = contentRoots()

    /** Project settings and future Project Structure consume the snapshot, never change the launcher from it. */
    fun configuredSdkChanged(home: Path?) {
        GoResearchTrace.event(project, "sync.provisional", "sdkAvailable=${home != null}")
        configuredHome = home
        if (closed || project.isDisposed) return
        // Show the configured SDK provisionally until the first effective toolchain query.
        WriteAction.run<RuntimeException> {
            project.getService(GoLibraryProjection::class.java).removeGeneratedModuleLibraries()
            applyGoLibraries(project, projectedRoots(snapshot, configuredHome))
        }
    }

    private fun contentRoots(): Pair<Set<Path>, Set<Path>> = ReadAction.compute<Pair<Set<Path>, Set<Path>>, RuntimeException> {
        val models = ModuleManager.getInstance(project).modules.map { ModuleRootManager.getInstance(it) }
        val roots = models.flatMap { it.contentRoots.toList() }.mapNotNull { runCatching { it.toNioPath().toAbsolutePath().normalize() }.getOrNull() }.toSet()
        val excluded = models.flatMap { it.excludeRoots.toList() }.mapNotNull { runCatching { it.toNioPath().toAbsolutePath().normalize() }.getOrNull() }.toSet()
        (roots.ifEmpty { setOfNotNull(base) }) to excluded
    }

    private var lastFailure: String? = null

    init {
        // A fresh project can be opened in safe mode and trusted after startup.
        app.messageBus.connect(this).subscribe(TrustedProjectsListener.TOPIC, object : TrustedProjectsListener {
            override fun onProjectTrusted(project: Project) {
                if (project === this@GoLibrarySynchronizer.project) request()
            }
            override fun onProjectUntrusted(project: Project) {
                if (project === this@GoLibrarySynchronizer.project) settingsChanged(scheduleRefresh = false)
            }
        })
        project.messageBus.connect(this).subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
            override fun rootsChanged(event: ModuleRootEvent) {
                if (closed || project.isDisposed) return
                val next = contentRoots()
                if (contentSignature != next) { contentSignature = next; request() }
            }
        })
        project.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            // Before catches the old path of a renamed/moved manifest; after catches the new one.
            override fun before(events: List<VFileEvent>) = changed(events.filter { it is VFileDeleteEvent || it is VFileMoveEvent || it is VFilePropertyChangeEvent && it.propertyName == "name" })
            override fun after(events: List<VFileEvent>) = changed(events)
        })
    }
    private fun changed(events: List<VFileEvent>) {
        if (closed || project.isDisposed || !ProbeSettings.autoLibraries(project)) return
        val contextRoots = contentSignature.first + snapshot.workspaceRoots + snapshot.contexts.values.mapNotNull { it.workspace?.parent }
        if (events.any { event -> runCatching {
            val path = Path.of(event.path).toAbsolutePath().normalize()
            val renamedOrMoved = event is VFileMoveEvent || event is VFilePropertyChangeEvent && event.propertyName == "name"
            val paths = if (renamedOrMoved) listOfNotNull(path, event.file?.takeIf { it.isValid }?.let { Path.of(it.path).toAbsolutePath().normalize() }).distinct() else listOf(path)
            val directoryEvent = event is VFileCreateEvent && event.isDirectory ||
                event is VFileCopyEvent && event.file.isDirectory ||
                event.file?.isDirectory == true && (event is VFileMoveEvent || event is VFileDeleteEvent || event is VFilePropertyChangeEvent && event.propertyName == "name")
            // Exact manifest paths also cover custom GOWORK names. Directory removal/move may
            // remove a complete module without an individual manifest event.
            paths.any { candidate ->
                candidate in snapshot.manifests || isGoLibrarySyncPath(candidate, watch) || directoryEvent && (
                    isGoVendorDirectoryEvent(candidate, contextRoots) || watch.any { it.startsWith(candidate) } ||
                    (event is VFileCreateEvent || event is VFileCopyEvent || renamedOrMoved) && contentSignature.first.any { root ->
                        candidate.startsWith(root) && root.relativize(candidate).none { it.toString() in setOf(".git", ".idea", "vendor", "node_modules") }
                    })
            }
        }.getOrDefault(false) }) {
            GoResearchTrace.event(project, "sync.vfs", "events=${events.size}")
            request(false)
        }
    }
    private fun eligible() = !closed && !project.isDisposed && base != null && isLocalProject(project) &&
        isDedicatedGoProject(project) && TrustedProjects.isProjectTrusted(project)

    fun request(explicit: Boolean = false) {
        if (!app.isDispatchThread) { app.invokeLater { request(explicit) }; return }
        if (!eligible() || (!explicit && !ProbeSettings.autoLibraries(project))) return
        state.request(explicit)
        GoResearchTrace.event(project, "sync.request", "ticket=${state.researchGeneration} explicit=$explicit")
        SYNC_LOG.debug("Library refresh queued")
        currentTicket = null
        indicator?.cancel()
        schedule()
    }
    /** Settings changes invalidate work even if automatic refresh is now disabled. */
    fun settingsChanged(scheduleRefresh: Boolean = true) {
        if (!app.isDispatchThread) { app.invokeLater { settingsChanged(scheduleRefresh) }; return }
        if (closed || project.isDisposed) return
        state.invalidate()
        GoResearchTrace.event(project, "sync.invalidate", "ticket=${state.researchGeneration} schedule=$scheduleRefresh")
        snapshot = snapshot.stale()
        currentTicket = null
        indicator?.cancel()
        alarm.cancelAllRequests()
        if (scheduleRefresh) request(false)
    }
    private fun schedule() {
        alarm.cancelAllRequests()
        if (!closed && state.active == null && state.hasPending) alarm.addRequest({ start() }, SYNC_DELAY_MS)
    }
    private fun start() {
        if (!eligible()) { state.invalidate(); return }
        val ticket = state.begin() ?: return
        GoResearchTrace.event(project, "sync.begin", "ticket=${ticket.generation} explicit=${ticket.explicit}")
        if (!ticket.explicit && !ProbeSettings.autoLibraries(project)) { state.finish(ticket); return }
        val dir = requireNotNull(base)
        val config = runCatching { ProbeSettings.projectConfiguration(project) }.getOrElse {
            state.finish(ticket)
            snapshot = snapshot.stale().copy(failure = "Invalid Go project configuration")
            notify(project, "Invalid Go project configuration. Check project settings.", NotificationType.WARNING)
            return
        }
        val (content, platformExcludes) = contentRoots()
        currentTicket = ticket
        val previous = snapshot
        snapshot = previous.copy(status = GoResolutionStatus.RESOLVING)
        object : Task.Backgroundable(project, "Refresh Go External Libraries", true) {
            private var resolved: GoProjectSnapshot? = null
            private var failure = "Go project resolution failed."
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
                    val invocation = GoToolchain.invocation(config) ?: throw GoQueryFailure("Go executable not found. Check the selected SDK.")
                    val env = invocation.environment
                    val configuredExcludes = config.excludedRoots.map { dir.resolve(it).normalize() }
                    val cacheExcludes = listOf("GOMODCACHE", "GOCACHE", "GOROOT").mapNotNull { env[it]?.takeIf(String::isNotBlank)?.let { path -> runCatching { Path.of(path) }.getOrNull() } } +
                        env["GOPATH"].orEmpty().split(java.io.File.pathSeparator).filter(String::isNotBlank).mapNotNull { runCatching { Path.of(it).resolve("pkg/mod") }.getOrNull() }
                    var stage = System.nanoTime()
                    val seeds = discoverGoContexts(content, platformExcludes + configuredExcludes + cacheExcludes, progress::checkCanceled)
                    discoveryMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stage)
                    stage = System.nanoTime()
                    val resolver = GoWorkspaceResolver(GoQueryRunner { cwd, args ->
                        val commandStart = System.nanoTime()
                        commandCount++
                        try { runGo(invocation.executable, cwd, env, args, progress, dir) }
                        finally {
                            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - commandStart)
                            commandMs += elapsed
                            val kind = goQueryCommandName(args)
                            commandTimings[kind] = (commandTimings[kind] ?: 0L) + elapsed
                        }
                    }, invocation.packageFlags, progress::checkCanceled)
                    val result = resolver.resolve(seeds)
                    resolutionMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stage)
                    stage = System.nanoTime()
                    val merged = retainStaleGoContexts(result, previous)
                    val paths = projectedRoots(merged, null).map { it.directory } + merged.workspaceRoots + merged.watchedRoots
                    // Resolve physical VFS roots off EDT and outside the write action.
                    for (path in paths.distinct()) {
                        progress.checkCanceled()
                        val fs = LocalFileSystem.getInstance()
                        if (Files.isDirectory(path) && fs.findFileByNioFile(path)?.let { it.isValid && it.isDirectory } != true)
                            fs.refreshAndFindFileByNioFile(path)
                    }
                    vfsMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stage)
                    resolved = merged
                } catch (e: ProcessCanceledException) { throw e }
                catch (e: Exception) {
                    progress.checkCanceled()
                    if (e is GoQueryFailure) failure = e.message.orEmpty()
                    else failure = "Go project resolution failed (${e.javaClass.simpleName})."
                }
                finally {
                    indicator = null
                    SYNC_LOG.info("Go resolution timing: total=${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)}ms, " +
                        "discovery=${discoveryMs}ms, resolution=${resolutionMs}ms, commands=$commandCount/${commandMs}ms, " +
                        "vfs=${vfsMs}ms, candidate=${resolved?.status ?: "none"}, commandMs=$commandTimings")
                }
            }
            private fun isCurrent() = eligible() && state.current(ticket) &&
                runCatching { config == ProbeSettings.projectConfiguration(project) }.getOrDefault(false) &&
                contentRoots() == (content to platformExcludes) && (ticket.explicit || ProbeSettings.autoLibraries(project))

            override fun onSuccess() {
                if (!isCurrent()) { GoResearchTrace.event(project, "sync.superseded", "ticket=${ticket.generation}"); return }
                val result = resolved
                if (result == null) {
                    snapshot = previous.stale().copy(failure = failure)
                    // Stale observations stay available for diagnostics, not as current routing roots.
                    val rootsChanged = WriteAction.compute<Boolean, RuntimeException> { applyGoLibraries(project, projectedRoots(snapshot, configuredHome)) }
                    GoResearchTrace.published(project, ticket.generation)
                    if (GoResearchTrace.enabled(project)) GoResearchTrace.event(project, "sync.published", "ticket=${ticket.generation} status=${snapshot.status} physicalOrLabelChanged=$rootsChanged semanticChanged=${previous.lspContextState() != snapshot.lspContextState()}")
                    if (rootsChanged || previous.lspContextState() != snapshot.lspContextState()) reconcileGoLspRoots(project, "failed_snapshot")
                    if (ticket.explicit || lastFailure != failure) notify(project, failure + " Previous project state is stale.", NotificationType.WARNING)
                    lastFailure = failure
                    return
                }
                snapshot = result
                watch = content + result.watchedRoots + setOf(dir)
                updateWatchers(watch)
                val publicationStarted = System.nanoTime()
                val rootsChanged = WriteAction.compute<Boolean, RuntimeException> {
                    applyGoLibraries(project, projectedRoots(result, configuredHome))
                }
                GoResearchTrace.published(project, ticket.generation)
                if (GoResearchTrace.enabled(project)) {
                    GoResearchTrace.event(project, "sync.published", "ticket=${ticket.generation} status=${result.status} physicalOrLabelChanged=$rootsChanged semanticChanged=${previous.lspContextState() != result.lspContextState()} contexts=${result.contexts.size}")
                    result.contexts.values.forEach { c -> GoResearchTrace.event(project, "sync.context", "ticket=${ticket.generation} root=${GoResearchTrace.path(c.key.toString())} workspace=${GoResearchTrace.path(c.workspace?.toString())} members=${c.members.joinToString(",") { GoResearchTrace.path(it.toString()) }} version=${GoResearchTrace.version(c.toolchain?.version)} vendor=${c.vendorActive} deps=${c.dependencies.size} status=${c.status}") }
                }
                if (rootsChanged || previous.lspContextState() != result.lspContextState()) reconcileGoLspRoots(project, "resolved_snapshot")
                SYNC_LOG.info("Go resolution published: contexts=${result.contexts.size}, publication=${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - publicationStarted)}ms")
                val diagnostic = result.contexts.values.flatMap { it.errors }.distinct().joinToString("; ").take(1500)
                if (diagnostic.isNotBlank()) {
                    if (ticket.explicit || lastFailure != diagnostic) notify(project, "Go dependency resolution ${result.status.name.lowercase()}: $diagnostic", NotificationType.WARNING)
                    lastFailure = diagnostic
                } else {
                    lastFailure = null
                    if (ticket.explicit) notify(project, "Refreshed ${result.contexts.size} Go resolution contexts.", NotificationType.INFORMATION)
                }
            }
            override fun onCancel() {
                GoResearchTrace.event(project, "sync.cancel", "ticket=${ticket.generation}")
                if (state.current(ticket) && !closed) snapshot = previous.stale()
            }
            override fun onFinished() {
                GoResearchTrace.event(project, "sync.finished", "ticket=${ticket.generation}")
                state.finish(ticket)
                if (currentTicket == ticket) currentTicket = null
                if (!closed && !project.isDisposed) schedule()
            }
        }.queue()
    }
    private fun updateWatchers(roots: Set<Path>) {
        val fs = LocalFileSystem.getInstance()
        val external = roots.filter { path -> contentSignature.first.none { path.startsWith(it) } }.map { it.toString() }.toSet()
        if (external == watchedExternal) return
        requests = fs.replaceWatchedRoots(requests, external, emptyList())
        watchedExternal = external
    }
    override fun dispose() {
        closed = true; currentTicket = null; indicator?.cancel()
        LocalFileSystem.getInstance().removeWatchedRoots(requests)
        requests = emptySet()
    }
}

private fun notify(project: Project, text: String, kind: NotificationType) =
    NotificationGroupManager.getInstance().getNotificationGroup("Go Tools").createNotification(com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(text), kind).notify(project)

private fun runGo(go: String, dir: Path, env: Map<String, String>, args: List<String>, indicator: ProgressIndicator, projectRoot: Path): String {
    // Context is derived from our invocation, not untrusted stderr or a proxy URL.
    val context = if (dir.startsWith(projectRoot)) projectRoot.relativize(dir).toString().ifEmpty { "." }
        else dir.fileName?.toString().orEmpty()
    val safeContext = context.filterNot(Char::isISOControl).take(160)
    val command = goQueryCommandName(args)
    val prefix = "[$safeContext] Go $command"
    val output = Files.createTempFile("openide-go-modules-", ".json")
    try {
        val builder = ProcessBuilder(listOf(go) + args).directory(dir.toFile())
            .redirectOutput(output.toFile())
        builder.environment().clear()
        builder.environment().putAll(env)
        val process = try { builder.start() } catch (_: java.io.IOException) {
            throw GoQueryFailure("$prefix could not start. Check the selected executable and working directory.")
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
            process.outputStream.close()
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2)
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                indicator.checkCanceled()
                if (System.nanoTime() >= deadline || Files.size(output) > MAX_OUTPUT || errorBytes.get() > MAX_OUTPUT)
                    throw GoQueryFailure("$prefix exceeded the time or output limit.")
            }
            indicator.checkCanceled()
            drain.join(1000)
            indicator.checkCanceled()
            if (Files.size(output) > MAX_OUTPUT || errorBytes.get() > MAX_OUTPUT)
                throw GoQueryFailure("$prefix exceeded the output limit.")
            if (process.exitValue() != 0) {
                // Extract only known diagnostics from bounded stderr; never expose arbitrary raw data.
                val stderr = synchronized(sample) { sample.toString(Charsets.UTF_8) }
                val detail = goQueryFailureDetail(stderr)
                val vendorUnavailable = "can't compute 'all' using the vendor directory" in stderr || "cannot compute 'all' using the vendor directory" in stderr
                throw GoQueryFailure("$prefix exited with code ${process.exitValue()}: $detail. Check the command in the project terminal.", vendorUnavailable)
            }
            return Files.readString(output)
        } finally {
            if (process.isAlive) {
                process.descendants().use { it.forEach { child -> child.destroyForcibly() } }
                process.destroyForcibly()
                process.waitFor(1, TimeUnit.SECONDS)
            }
            drain.interrupt()
        }
    } finally { runCatching { Files.deleteIfExists(output) } }
}

/** Publish the in-memory projection. No cache or external root is serialized into an iml. */
private fun applyGoLibraries(project: Project, roots: List<GoDependencyRoot>): Boolean =
    project.getService(GoLibraryProjection::class.java).publish(roots)
