package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonStreamParser
import com.intellij.ide.trustedProjects.TrustedProjects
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
import com.intellij.openapi.roots.OrderRootType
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

private data class GoLibrarySnapshot(val roots: List<GoDependencyRoot>, val watch: Set<Path>, val sdkHome: Path?)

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
    private var lastFailure: String? = null

    init {
        project.messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            // Before catches the old path of a renamed/moved manifest; after catches the new one.
            override fun before(events: List<VFileEvent>) = changed(events.filter { it is VFileMoveEvent || it is VFilePropertyChangeEvent && it.propertyName == "name" })
            override fun after(events: List<VFileEvent>) = changed(events)
        })
    }
    private fun changed(events: List<VFileEvent>) {
        if (closed || project.isDisposed || !ProbeSettings.autoLibraries(project)) return
        if (events.any { event -> runCatching { isGoLibrarySyncPath(Path.of(event.path).normalize(), watch) }.getOrDefault(false) }) request(false)
    }
    private fun eligible() = !closed && !project.isDisposed && base != null && isLocalProject(project) &&
        isDedicatedGoProject(project) && TrustedProjects.isProjectTrusted(project)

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
    fun settingsChanged(scheduleRefresh: Boolean = true) {
        if (!app.isDispatchThread) { app.invokeLater { settingsChanged(scheduleRefresh) }; return }
        if (closed || project.isDisposed) return
        state.invalidate()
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
        if (!ticket.explicit && !ProbeSettings.autoLibraries(project)) { state.finish(ticket); return }
        val dir = requireNotNull(base)
        val settings = ProbeSettings.configuration(project)
        val selection = ProbeSettings.goSelection(project)
        currentTicket = ticket
        object : Task.Backgroundable(project, "Refresh Go External Libraries", true) {
            private var snapshot: GoLibrarySnapshot? = null
            private var failure = "Go module query failed."
            override fun run(progress: ProgressIndicator) {
                indicator = progress
                try {
                    if (closed || currentTicket != ticket || project.isDisposed || !TrustedProjects.isProjectTrusted(project)) throw ProcessCanceledException()
                    progress.checkCanceled()
                    val go = GoToolchain.resolve("go", selection) ?: throw GoQueryFailure("Go executable not found. Check the selected SDK.")
                    val env = GoToolchain.environment(settings, selection)
                    val start = System.nanoTime()
                    snapshot = queryGoLibraries(go, dir, env, settings, progress)
                    SYNC_LOG.debug("Library query completed in ${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)} ms")
                } catch (e: ProcessCanceledException) { throw e }
                catch (e: Exception) {
                    progress.checkCanceled()
                    if (e is GoQueryFailure) failure = e.message.orEmpty()
                }
                finally { indicator = null }
            }
            override fun onSuccess() {
                if (!eligible() || !state.current(ticket) || selection != ProbeSettings.goSelection(project) ||
                    settings != ProbeSettings.configuration(project) || (!ticket.explicit && !ProbeSettings.autoLibraries(project))) return
                val result = snapshot
                if (result == null) {
                    if (ticket.explicit || lastFailure != failure) notify(project, "Could not resolve Go modules. Existing library roots were retained. $failure", NotificationType.WARNING)
                    lastFailure = failure
                    return
                }
                val applyStart = System.nanoTime()
                val changed = WriteAction.compute<Boolean, RuntimeException> {
                    result.sdkHome?.let { attachGoSdk(project, it) }
                    applyGoLibraries(project, result.roots)
                }
                SYNC_LOG.debug("Library model applied in ${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - applyStart)} ms; changed=$changed")
                watch = setOf(dir) + result.watch
                lastFailure = null
                // Compare actual routing roots even if only the effective GOROOT changed.
                if (changed || result.sdkHome != null) reconcileGoLspRoots(project)
                if (ticket.explicit) notify(project, "Refreshed ${result.roots.size} downloaded Go dependency roots.", NotificationType.INFORMATION)
            }
            override fun onFinished() {
                state.finish(ticket)
                if (currentTicket == ticket) currentTicket = null
                if (!closed && !project.isDisposed) schedule()
            }
        }.queue()
    }
    override fun dispose() { closed = true; currentTicket = null; indicator?.cancel() }
}

private fun queryGoLibraries(go: String, dir: Path, env: Map<String, String>, settings: Map<String, Any>, indicator: ProgressIndicator): GoLibrarySnapshot {
    val effective = JsonParser.parseString(runGo(go, dir, env, listOf("env", "-json", "GOMODCACHE", "GOROOT", "GOWORK", "GOMOD"), indicator)).asJsonObject
    fun path(key: String): Path? = effective.get(key)?.takeUnless { it.isJsonNull }?.asString?.takeIf { it.isNotBlank() && it != "off" }
        ?.let { Path.of(it).takeIf { p -> p.isAbsolute }?.normalize() }
    val cache = requireNotNull(path("GOMODCACHE"))
    // Distinguish a genuinely absent cache from an inaccessible one.
    check(Files.isDirectory(cache) || Files.notExists(cache))
    // The launcher may select a different installed toolchain through GOTOOLCHAIN.
    val home = path("GOROOT")?.takeIf { Files.isDirectory(it.resolve("src")) && (Files.isRegularFile(it.resolve("bin/go")) || Files.isRegularFile(it.resolve("bin/go.exe"))) }
    if (home != null) check(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(home.resolve("src")) != null)
    val flags = (settings["buildFlags"] as? List<*>)?.filterIsInstance<String>().orEmpty()
    val output = runGo(go, dir, env, listOf("list", "-m", "-json") + flags + "all", indicator)
    val parser = JsonStreamParser(output)
    val modules = mutableListOf<GoListedModule>()
    while (parser.hasNext()) {
        indicator.checkCanceled()
        modules.add(decodeModule(parser.next().asJsonObject))
    }
    // Missing source directories are normal for not-yet-downloaded modules.
    // A selected source root that cannot be refreshed is a failed snapshot, not an empty library.
    val roots = selectGoDependencyRoots(modules, cache, dir).onEach { root ->
        indicator.checkCanceled()
        check(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.directory) != null)
    }
    val watch = modules.mapNotNull { module ->
        val local = if (module.main) module else module.replacement?.takeIf { it.version.isBlank() }
        local?.dir?.takeIf { it.isNotBlank() }?.let { runCatching { Path.of(it).toAbsolutePath().normalize() }.getOrNull() }
    }.toSet() + listOfNotNull(path("GOWORK")?.takeIf { it.fileName.toString() == "go.work" }?.parent,
        path("GOMOD")?.takeIf { it.fileName.toString() == "go.mod" }?.parent)
    return GoLibrarySnapshot(roots, watch, home)
}

private fun notify(project: Project, text: String, kind: NotificationType) =
    NotificationGroupManager.getInstance().getNotificationGroup("OpenIDE Go Tools").createNotification(text, kind).notify(project)

private fun decodeModule(json: JsonObject): GoListedModule {
    fun str(key: String) = json.get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
    val replace = json.getAsJsonObject("Replace")?.let(::decodeModule)
    return GoListedModule(str("Path"), str("Version"), str("Dir"), json.get("Main")?.asBoolean == true, replace)
}

private class GoQueryFailure(message: String) : RuntimeException(message)

private fun runGo(go: String, dir: Path, env: Map<String, String>, args: List<String>, indicator: ProgressIndicator): String {
    val output = Files.createTempFile("openide-go-modules-", ".json")
    try {
        val builder = ProcessBuilder(listOf(go) + args).directory(dir.toFile())
            .redirectOutput(output.toFile())
        builder.environment().putAll(env)
        val process = try { builder.start() } catch (_: java.io.IOException) {
            throw GoQueryFailure("Could not start Go ${args.first()}. Check the selected executable and working directory.")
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
                    throw GoQueryFailure("Go ${args.first()} exceeded the time or output limit.")
            }
            indicator.checkCanceled()
            drain.join(1000)
            indicator.checkCanceled()
            if (Files.size(output) > MAX_OUTPUT || errorBytes.get() > MAX_OUTPUT)
                throw GoQueryFailure("Go ${args.first()} exceeded the output limit.")
            if (process.exitValue() != 0) {
                // Classify bounded stderr, never display raw paths, credentials, proxy URLs or arguments.
                val detail = synchronized(sample) { goQueryFailureKind(sample.toString(Charsets.UTF_8)) }
                throw GoQueryFailure("Go ${args.first()} exited with code ${process.exitValue()}: $detail. Check the command in the project terminal.")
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

/** Native module-level libraries, owned by this plugin by reserved prefix. Preserve user libraries. */
private fun applyGoLibraries(project: Project, roots: List<GoDependencyRoot>): Boolean {
    var anyChanged = false
    for (module in ModuleManager.getInstance(project).modules) {
        val model = ModuleRootManager.getInstance(module).modifiableModel
        var committed = false
        try {
            val table = model.moduleLibraryTable
            val content = model.contentRoots
            val expected = roots.filter { root ->
                val file = LocalFileSystem.getInstance().findFileByNioFile(root.directory) ?: return@filter false
                content.none { com.intellij.openapi.vfs.VfsUtilCore.isAncestor(it, file, false) ||
                    com.intellij.openapi.vfs.VfsUtilCore.isAncestor(file, it, false) }
            }.associate { GO_LIBRARY_PREFIX + it.label to goRootUrl(it.directory) }
            var changed = false
            for (library in table.libraries) {
                val name = library.name ?: continue
                if (!name.startsWith(GO_LIBRARY_PREFIX)) continue
                val url = expected[name]
                if (url == null || library.getUrls(OrderRootType.SOURCES).toList() != listOf(url) ||
                    library.getUrls(OrderRootType.CLASSES).toList() != listOf(url)) { table.removeLibrary(library); changed = true }
            }
            val existing = table.libraries.mapNotNull { it.name }.toSet()
            for ((name, url) in expected) {
                if (name in existing) continue
                val library = table.createLibrary(name)
                val mod = library.modifiableModel
                mod.addRoot(url, OrderRootType.SOURCES)
                mod.addRoot(url, OrderRootType.CLASSES)
                mod.commit()
                changed = true
            }
            if (changed) { model.commit(); committed = true; anyChanged = true }
        } finally { if (!committed) model.dispose() }
    }
    return anyChanged
}
