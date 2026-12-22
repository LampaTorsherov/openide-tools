package io.github.lampatorsherov.openide.tools.go

import com.intellij.coverage.*
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessEvent
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import org.eclipse.lsp4j.DocumentSymbol
import org.eclipse.lsp4j.DocumentSymbolParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.SymbolKind
import com.intellij.openapi.application.PathManager
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal class GoCoverageSourceStamp(val file: VirtualFile, val stamp: Long) {
    fun current(path: Path): Boolean {
        if (file.modificationStamp != stamp || file.goCoveragePath() != path) return false
        val manager = FileDocumentManager.getInstance()
        return manager.getCachedDocument(file)?.let { !manager.isDocumentUnsaved(it) } != false
    }
}

internal class GoCoverageSnapshot(
    val view: GoCoveragePresentation,
    val sources: Map<Path, GoCoverageSourceStamp>,
    val bundle: CoverageSuitesBundle,
    val filter: GoCoverageFilter,
) {
    val projection = GoCoverageProjection(view)
    fun current(file: VirtualFile?): GoCoverageFileView? {
        val path = file?.goCoveragePath() ?: return null
        return view.files[path]?.takeIf { sources[path]?.current(path) == true }
    }
}

/** Resolve ranges with the existing gopls session. Never infer functions from Go source text. */
private fun coverageFunctions(project: Project, source: VirtualFile, bytes: ByteArray, timeout: Int): List<GoCoverageFunction> {
    val client = goRunningClient(project) ?: return emptyList()
    val identifier = client.getDocumentIdentifier(source)
    val symbols = client.sendRequestSync(timeout) {
        it.textDocumentService.documentSymbol(DocumentSymbolParams(identifier))
    } ?: return emptyList()
    if (!goSessionCurrent(project, client)) return emptyList()
    val text = bytes.decodeToString(throwOnInvalidSequence = true).replace("\r\n", "\n")
    val starts = mutableListOf(0)
    text.forEachIndexed { index, ch -> if (ch == '\n') starts.add(index + 1) }
    fun offset(pos: Position): Int? {
        val start = starts.getOrNull(pos.line) ?: return null
        val end = starts.getOrNull(pos.line + 1)?.minus(1) ?: text.length
        return if (pos.character in 0..end - start) start + pos.character else null
    }
    val result = mutableListOf<GoCoverageFunction>()
    fun visit(symbol: DocumentSymbol) {
        if (symbol.kind == SymbolKind.Function || symbol.kind == SymbolKind.Method) {
            val name = symbol.name
            val start = offset(symbol.range.start)
            val end = offset(symbol.range.end)
            val id = offset(symbol.selectionRange.start)
            if (start != null && end != null && id != null) result.add(GoCoverageFunction(name, start, end, id))
        }
        symbol.children.orEmpty().forEach(::visit)
    }
    symbols.forEach { if (it.isRight) visit(it.right) }
    return result
}

/** One active Go bundle per project, as required by CoverageDataManager. All GUI transitions run on EDT. */
@Service(Service.Level.PROJECT)
internal class GoCoverageDisplay(private val project: Project) : CoverageAnnotator, Disposable {
    private val app = ApplicationManager.getApplication()
    private val generation = AtomicLong()
    private val selection = AtomicLong()
    val store = GoCoverageStore(PathManager.getSystemDir().resolve("coverage").resolve("go-tools").resolve(project.locationHash))
    @Volatile private var active: CoverageSuitesBundle? = null
    @Volatile private var disposed = false
    private val manager get() = CoverageDataManager.getInstance(project)
    fun shown(bundle: CoverageSuitesBundle?): GoCoverageSnapshot? = active?.takeIf { bundle == null || it === bundle }?.goSnapshot()
    private fun allowed() = !disposed && !project.isDisposed &&
        TrustedProjects.isProjectTrusted(project)

    init {
        val connection = app.messageBus.connect(this)
        connection.subscribe(TrustedProjectsListener.TOPIC, object : TrustedProjectsListener {
            override fun onProjectUntrusted(project: Project) {
                if (project !== this@GoCoverageDisplay.project) return
                generation.incrementAndGet()
                app.invokeLater { if (!disposed && !project.isDisposed) active?.let(manager::closeSuitesBundle) }
            }
        })
        connection.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                val bundle = active ?: return
                val view = bundle.goSnapshot()?.view ?: return
                if (events.any { event ->
                    val path = goAbsoluteHostPath(event.path)
                    path in view.files || path in view.directoryStats || event.file?.goCoveragePath() in view.files
                }) invalidate(bundle)
            }
        })
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                val bundle = active ?: return
                val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
                if (file.goCoveragePath() in (bundle.goSnapshot()?.view?.files ?: return)) invalidate(bundle)
            }
        }, this)
    }

    private val updating = ConcurrentHashMap.newKeySet<CoverageSuitesBundle>()
    private fun invalidate(bundle: CoverageSuitesBundle) {
        if (!updating.add(bundle)) return
        app.invokeLater {
            updating.remove(bundle)
            if (active !== bundle || disposed || project.isDisposed) return@invokeLater
            val old = bundle.goSnapshot() ?: return@invokeLater
            val valid = old.sources.filter { (path, stamp) -> stamp.current(path) }
            if (valid.size == old.sources.size) return@invokeLater
            refresh()
        }
    }

    fun refresh() {
        val bundle = active ?: return
        if (!allowed()) return
        val next = CoverageSuitesBundle(bundle.suites)
        next.setShouldActivateToolWindow(false)
        manager.chooseSuitesBundle(next)
    }

    fun attach(handler: GoNativeExecution, config: GoExecutionConfiguration) {
        val ticket = generation.incrementAndGet()
        handler.addProcessListener(object : ProcessListener {
            override fun processTerminated(event: ProcessEvent) {
                handler.removeProcessListener(this)
                val result = handler.coverageResult ?: return
                if (result.parts.isEmpty()) return
                app.executeOnPooledThread {
                    if (!allowed()) return@executeOnPooledThread
                    try { register(config.name, result, ticket) }
                    catch (_: Exception) { warn("Cannot save the Go coverage report. See the run console for totals.") }
                }
            }
        })
    }

    fun register(name: String, result: GoCoverageResult, ticket: Long? = null) {
        val imported = result.imported
        require(imported == (ticket == null))
        val title = when {
            imported -> "$name (imported, unverified)"
            result.merged == null -> "$name (partial)"
            else -> name
        }
        val path = store.save(result)
        if (!allowed()) { store.delete(path); return }
        val suite = try {
            requireNotNull(manager.addCoverageSuite(title, DefaultCoverageFileProvider(path), emptyArray(),
                System.currentTimeMillis(), null, CoverageRunner.getInstance(GoCoverageDataRunner::class.java), false, false))
        } catch (failure: Exception) {
            store.delete(path)
            throw failure
        }
        app.invokeLater {
            if (!allowed() || suite !in manager.suites) return@invokeLater
            if (imported) manager.chooseSuitesBundle(CoverageSuitesBundle(suite))
            else if (ticket == generation.get() && CoverageOptionsProvider.getInstance(project).optionToReplace != CoverageOptionsProvider.IGNORE_SUITE)
                manager.coverageGathered(suite)
        }
    }

    private fun warn(message: String) {
        if (allowed()) NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
            .createNotification("Go Coverage", message, NotificationType.WARNING).notify(project)
    }

    override fun onSuiteChosen(newSuite: CoverageSuitesBundle?) {
        val previous = newSuite ?: active ?: return
        if (active !== previous) return
        selection.incrementAndGet()
        active = null
        previous.suites.filterIsInstance<GoVisualSuite>().forEach {
            it.snapshot = null
            it.setCoverageData(null)
        }
    }

    override fun renewCoverageData(suite: CoverageSuitesBundle, dataManager: CoverageDataManager) {
        if (disposed || project.isDisposed) return
        active = suite
        val ticket = selection.incrementAndGet()
        fun current() = allowed() && selection.get() == ticket && active === suite
        app.executeOnPooledThread {
            if (!current()) return@executeOnPooledThread
            val snapshot = try {
                val reader = GoCoverageReader(project, ::current)
                val results = suite.suites.map { store.load(Path.of(it.coverageDataFileName), reader::read) }
                val imported = results.singleOrNull()?.imported == true
                val single = results.singleOrNull()?.parts?.singleOrNull()
                val report = single?.report ?: results.map { requireNotNull(it.merged) }.reduce(GoCoverageReport::merge)
                val filter = GoCoverageSettings.get().state.filter()
                val files = linkedMapOf<Path, GoCoverageFileView>()
                val stamps = linkedMapOf<Path, GoCoverageSourceStamp>()
                val budget = GoTestSourceBudget()
                var skipped = report.unresolved.size
                for ((path, model) in report.files) {
                    if (!current()) return@executeOnPooledThread
                    val stamp = reader.stamps.getValue(path)
                    val bytes = reader.read(path)
                    if (model.revision == GoCoverageRevision.STALE || !imported && model.revision == GoCoverageRevision.UNVERIFIED ||
                        bytes == null || !stamp.current(path) ||
                        goCoverageFingerprint(bytes) != model.fingerprint || path.fileName.toString().endsWith("_test.go")) {
                        skipped++
                        continue
                    }
                    if (filter.excluded(model.source, bytes)) continue
                    val timeout = budget.remainingMillis()
                    val symbols = if (timeout == 0) emptyList() else runCatching {
                        coverageFunctions(project, stamp.file, bytes, minOf(500, timeout))
                    }.getOrDefault(emptyList())
                    if (!stamp.current(path)) { skipped++; continue }
                    files[path] = GoCoverageFileView(model, report.mode, symbols, imported)
                    stamps[path] = stamp
                }
                if (current() && skipped > 0) warn("$skipped stale, modified or unresolved Go sources omitted.")
                if (files.isEmpty()) null else GoCoverageSnapshot(GoCoveragePresentation(files), stamps, suite, filter)
            } catch (_: Exception) { null }
            app.invokeLater {
                if (!current()) return@invokeLater
                if (snapshot == null) {
                    dataManager.coverageDataCalculationFailed(suite)
                    dataManager.closeSuitesBundle(suite)
                    warn("No matching Go sources or incompatible reports. Check filters and revisions, or show one report at a time.")
                    return@invokeLater
                }
                val primary = suite.suites.first() as GoVisualSuite
                primary.snapshot = snapshot
                suite.setCoverageData(snapshot.projection.data)
                if (suite.suites.size == 1) primary.setCoverageData(snapshot.projection.data)
                dataManager.coverageDataCalculated(suite)
                dataManager.triggerPresentationUpdate()
                if (snapshot.sources.any { (path, stamp) -> !stamp.current(path) }) invalidate(suite)
            }
        }
    }

    override fun getFileCoverageInformationString(project: Project, file: VirtualFile, currentSuite: CoverageSuitesBundle,
                                                  manager: CoverageDataManager): String? {
        val view = currentSuite.goSnapshot() ?: return null
        if (file.name == "go.mod") return view.view.modules[file.parent?.goCoveragePath()]?.coverageSum()?.display()
        return view.current(file)?.stats?.display()
    }

    override fun getDirCoverageInformationString(project: Project, directory: VirtualFile, currentSuite: CoverageSuitesBundle,
                                                 manager: CoverageDataManager): String? {
        val view = currentSuite.goSnapshot()?.view ?: return null
        val path = directory.goCoveragePath() ?: return null
        val total = view.directoryStats[path]?.display() ?: return null
        val pkg = view.packages[path]?.coverageSum()?.display()
        return if (pkg != null && pkg != total) "$total · package $pkg" else total
    }

    override fun dispose() {
        disposed = true
        generation.incrementAndGet()
        active = null
        selection.incrementAndGet()
    }
}

internal fun Collection<GoCoverageFileView>.coverageSum() = fold(GoCoverageStats.EMPTY) { sum, file -> sum + file.stats }

/** Bind only local Go files in trusted project content, with a bounded read budget. */
internal class GoCoverageReader(private val project: Project, private val current: () -> Boolean) {
    val stamps = linkedMapOf<Path, GoCoverageSourceStamp>()
    private var bytesLeft = 512L * 1024 * 1024
    fun read(path: Path): ByteArray? {
        check(current())
        if (!path.fileName.toString().endsWith(".go")) return null
        val file = LocalFileSystem.getInstance().findFileByNioFile(path) ?: return null
        val stamp = stamps.getOrPut(path) { GoCoverageSourceStamp(file, file.modificationStamp) }
        if (!stamp.current(path) || !ReadAction.computeBlocking<Boolean, RuntimeException> {
                !project.isDisposed && ProjectFileIndex.getInstance(project).isInContent(file)
            }) return null
        if (file.length > 16L * 1024 * 1024) return null
        val bytes = try { file.contentsToByteArray() } catch (_: java.io.IOException) { return null }
        bytesLeft -= bytes.size
        require(bytesLeft >= 0)
        return bytes.takeIf { stamp.current(path) }
    }
}
