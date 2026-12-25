package io.github.lampatorsherov.openide.tools.go

import com.google.gson.GsonBuilder
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.evaluation.EvaluationMode
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.frame.XCompositeNode
import com.intellij.xdebugger.frame.XDebuggerTreeNodeHyperlink
import com.intellij.xdebugger.frame.XValueContainer
import com.intellij.xdebugger.frame.XValueChildrenList
import com.intellij.xdebugger.frame.XValueModifier
import com.intellij.xdebugger.frame.XFullValueEvaluator
import com.intellij.xdebugger.frame.XValue
import com.intellij.xdebugger.frame.XValueNode
import com.intellij.xdebugger.frame.XValuePlace
import com.intellij.xdebugger.frame.presentation.XValuePresentation
import com.intellij.codeInsight.lookup.LookupEx
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.codeInsight.codeVision.ui.model.ClickableTextCodeVisionEntry
import com.intellij.codeInsight.codeVision.ui.model.CodeVisionListData
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.execution.ExecutionListener
import com.intellij.execution.ExecutionManager
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.openapi.util.Key
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.backend.workspace.WorkspaceModel
import com.intellij.platform.backend.workspace.impl.WorkspaceModelInternal
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.platform.lsp.api.LspClientManagerListener
import java.awt.Component
import java.awt.Dialog
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.*

/** Separate test plugin, no hooks in Go Tools. It runs only in an explicitly
 * provisioned disposable profile, never against a user's project or IDE. */
class GoAcceptanceStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        val root = System.getProperty("go.acceptance.root")?.let { Path.of(it) } ?: return
        val base = project.basePath?.let { Path.of(it).toAbsolutePath().normalize() } ?: return
        if (base != root.resolve("project").toAbsolutePath().normalize() || !started.compareAndSet(false, true)) return
        ApplicationManager.getApplication().executeOnPooledThread { GoAcceptanceSuite(project, root).run() }
    }
    companion object { private val started = AtomicBoolean() }
}

private class GoAcceptanceSuite(private val project: Project, private val root: Path) {
    private val output = root.resolve("report")
    private val runId = root.fileName.toString()
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val suite = System.getProperty("go.acceptance.suite", "all")
    private val requestedTheme = System.getProperty("go.acceptance.theme", "dark")
    private var themePrepared = false
    private val failures = mutableListOf<String>()
    private var activeCase = "startup"
    private var editorFixtureRestorationFailed = false
    private var editorSessionUnavailable = false
    private var progressSequence = 0L
    private var activeDialog: Dialog? = null
    private val modalLaunches = mutableListOf<GoAcceptanceModalLaunch<*>>()

    /** Keep ownership of non-modal invocations even if discovery of their window times out. */
    private fun <T> postModal(action: () -> T): FutureTask<T> {
        val launch = GoAcceptanceModalLaunch(action)
        modalLaunches.add(launch)
        ApplicationManager.getApplication().invokeLater(launch, ModalityState.nonModal())
        return launch.task
    }

    private fun visibleWindows(): Set<Window> = ui { GoAcceptanceModalGuard.visibleWindows() }

    /** Failure recovery only. Never let a queued opener or orphaned child modal
     * leak into the next case's VFS/model work. All waits are bounded. */
    private fun recoverWindows(existing: Set<Window>) {
        ui {
            modalLaunches.forEach { it.cancelUnstarted() }
            GoAcceptanceModalGuard.closeNewDialogs(existing)
        }
        awaitNonModal()
        check(ui { GoAcceptanceModalGuard.newDialogs(existing).isEmpty() }) { "Acceptance modal survived recovery" }
        check(modalLaunches.all { it.task.isDone }) { "Acceptance dialog invocation survived recovery" }
    }

    private fun verifyCaseDialogs(baseline: Set<Window>) {
        fun describe(dialogs: List<Dialog>) = dialogs.map {
            "${it.javaClass.name}(title=${it.title.orEmpty()}, modal=${it.modalityType}, bounds=${it.bounds})"
        }
        val offer = ui {
            val dialogs = GoAcceptanceModalGuard.newDialogs(baseline)
            if (dialogs.isEmpty()) return@ui null
            checkNotNull(GoAcceptanceModalGuard.pendingOffer(dialogs)) {
                "Acceptance case left open dialogs: ${describe(dialogs)}"
            }
        } ?: return
        // The delayed offer can open between the last non-modal dispatch
        // and this case boundary. Never dismiss it or replay the scenario.
        await("bootstrap decline and closure of the exact promotion dialog", 3) {
            ui { GoAcceptanceModalGuard.declineComplete(offer) }
        }
        ui {
            val remaining = GoAcceptanceModalGuard.newDialogs(baseline)
            check(remaining.isEmpty()) { "Acceptance case left open dialogs: ${describe(remaining)}" }
        }
        println("GO ACCEPTANCE $activeCase observed bootstrap promotion decline and closure")
    }

    private fun awaitNonModal() {
        val barrier = FutureTask(Callable { Unit })
        ApplicationManager.getApplication().invokeLater(barrier, ModalityState.nonModal())
        try { barrier.get(30, TimeUnit.SECONDS) } finally { if (!barrier.isDone) barrier.cancel(false) }
    }
    private val screens = output.resolve("screenshots")
    private val geometry = output.resolve("geometry")
    private val traces = output.resolve("execution-traces")
    private val cases = output.resolve("cases")
    private val robot by lazy { Robot().apply { autoDelay = 30 } }

    fun run() {
        // Avoid even test UI/setting writes unless the exact sandbox is active.
        try {
            for (p in listOf(output, screens, geometry, traces, cases)) Files.createDirectories(p)
            System.getProperty("go.acceptance.cold.phase")?.let { phase ->
                coldStart(phase, requireNotNull(System.getProperty("go.acceptance.cold.topology")))
                return
            }
            writeJson(output.resolve("started.json"), mapOf("runId" to runId, "suite" to suite, "phase" to "project-activity"))
            if (suite == "all" || suite == "integration") {
                if (case("I01-environment", ::environment)) {
                    case("I02-import-sdk", ::importSdk)
                    case("I03-workspace", ::workspace)
                    case("I04-gopls", ::gopls)
                    case("I05-build") { execute(GoExecutionKind.BUILD, buildOnly = true) }
                    case("I06-run") { execute(GoExecutionKind.BUILD) }
                    case("I07-test") { execute(GoExecutionKind.TEST) }
                    case("I08-tool", ::toolInvalidation)
                    case("I09-before-launch") { beforeLaunch() }
                    case("I10-editor-navigation", ::editorNavigation)
                    case("I11-editor-completion", ::editorCompletion)
                    case("I12-editor-formatting", ::editorFormatting)
                    case("I13-editor-imports") { editorImports(automatic = false) }
                    case("I14-editor-auto-imports") { editorImports(automatic = true) }
                    case("I15-editor-relations", ::editorRelations)
                    case("I16-editor-semantic-colors", ::editorSemanticColors)
                    case("I17-editor-hover", ::editorHover)
                    case("I18-editor-import-completion", ::editorImportCompletion)
                    case("I19-editor-inlay-lifecycle", ::editorInlayLifecycle)
                    case("I20-editor-relation-navigation", ::editorRelationNavigation)
                    case("I21-unchanged-refresh", ::unchangedRefresh)
                    case("I22-runtime-arguments-exit", ::runtimeArgumentsExit)
                    case("I23-empty-module-transition", ::emptyModuleTransition)
                    case("I24-incompatible-manifest-recovery", ::incompatibleManifestRecovery)
                    case("I25-toolbar-build", ::toolbarBuild)
                    case("I26-failed-build-old-artifact", ::failedBuildPreservesArtifact)
                    case("I27-external-editor-workspace-change", ::externalEditorWorkspaceChange)
                    case("I28-root-manifest-recovery", ::rootManifestRecovery)
                    case("I29-independent-module-isolation", ::independentModuleIsolation)
                    case("I30-build-targets", ::buildTargets)
                    case("I31-test-modes", ::testModes)
                    case("I32-above-root-workspace", ::aboveRootWorkspace)
                    case("I33-recursive-test-targets", ::recursiveTestTargets)
                    case("I34-run-overrides-and-conflicts", ::runOverridesAndConflicts)
                    case("I35-native-runtime-stop", ::nativeRuntimeStop)
                    case("I36-before-launch-failure-gates-parent", ::beforeLaunchFailureGatesParent)
                    case("I37-native-lifecycle-restart", ::nativeLifecycleRestart)
                    case("I38-local-proxy-vendor-modes", ::localProxyAndVendorModes)
                    case("I39-workspace-mvs-replacement", ::workspaceMvsAndVersionedReplacement)
                    case("I40-compile-cancel-output-ownership", ::compileCancellationAndOutputOwnership)
                    case("I41-native-trust-lifecycle", ::trustLifecycle)
                    case("I42-native-content-root-transitions", ::nativeContentRootTransitions)
                    case("I43-local-http-diagnostics", ::localHttpDiagnostics)
                    case("I44-native-test-result-tree", ::nativeTestResultTree)
                    case("I45-native-lsp-process-identity", ::nativeLspProcessIdentity)
                    case("I46-local-replacement-aliases", ::localReplacementAliases)
                    case("I47-before-launch-order", ::beforeLaunchOrder)
                    case("I48-effective-stdlib-navigation", ::effectiveStdlibNavigation)
                    case("I49-transport-checksum-diagnostics", ::transportAndChecksumDiagnostics)
                    case("I50-native-run-context-selection", ::nativeRunContextSelection)
                    case("I53-configured-effective-toolchain", ::configuredEffectiveToolchain)
                    case("I54-active-workspace-outside-use", ::activeWorkspaceOutsideUse)
                    case("I55-slow-proxy-cancellation", ::slowProxyCancellation)
                    case("I56-native-goenv-build-test-flags", ::nativeGoenvBuildTestFlags)
                    case("I57-before-launch-cancel", ::beforeLaunchCancelGatesParent)
                    case("I58-same-line-usages", ::sameLineUsages)
                    case("I59-custom-semantic-scheme", ::customSemanticScheme)
                    case("I60-sdk-library-editor", ::sdkLibraryEditor)
                    case("I61-delve-main") { debugGo(false) }
                    case("I62-delve-test") { debugGo(true) }
                    case("I63-delve-assignment") { debugGo(false, advanced = true) }
                    case("I64-delve-benchmark") { debugGo(true, scenario = "benchmark") }
                    case("I65-delve-seed") { debugGo(true, scenario = "seed") }
                    case("I66-delve-corpus") { debugGo(true, scenario = "corpus") }
                    case("I67-delve-stdin") { debugGo(false, scenario = "stdin") }
                    case("I68-delve-cursor") { debugGo(false, scenario = "cursor") }
                    case("I69-delve-stop") { debugGo(false, scenario = "stop") }
                    case("I70-coverage-test-modes") { coverageModes(false) }
                    case("I71-coverage-build-modes") { coverageModes(true) }
                    case("I72-coverage-history-reports", ::coverageHistory)
                    case("I73-coverage-editor", ::coverageEditor)
                    case("I74-coverage-failure-stop", ::coverageFailure)
                    case("I75-coverage-parallel-special", ::coverageParallelSpecial)
                    case("I76-go-profiling", ::profiling)
                    case("I77-go-trace", ::traceCapture)
                    case("I78-trace-analysis", ::traceAnalysis)
                    case("I79-go-optimizations") { optimizations(false) }
                    case("I80-go-assembly") { optimizations(true) }
                }
            }
            if (suite == "all" || suite == "ui") {
                if (case("U01-environment", ::environment)) {
                    case("U02-project-structure", ::projectStructure)
                    case("U03-global-settings", ::globalSettings)
                    case("U04-run-build") { runEditor(GoExecutionKind.BUILD) }
                    case("U05-run-test") { runEditor(GoExecutionKind.TEST) }
                    case("U06-run-tool") { runEditor(GoExecutionKind.TOOL) }
                    case("U07-settings-apply-cancel", ::applyCancel)
                    case("U23-resolution-notifications", ::resolutionNotificationActions)
                    case("U08-populated-project", ::populatedProject)
                    case("U09-new-project-wizard", ::newProjectWizard)
                    case("U10-workspace-replace-undo", ::workspaceReplaceUndo)
                    case("U11-wizard-invalid-plans", ::wizardInvalidPlans)
                    case("U12-wizard-create-module") { wizardCreate(GoProjectKind.MODULE) }
                    case("U13-wizard-create-workspace") { wizardCreate(GoProjectKind.WORKSPACE) }
                    case("U14-wizard-create-empty") { wizardCreate(GoProjectKind.EMPTY) }
                    case("U15-sdk-registry-switch", ::sdkRegistrySwitch)
                    case("U16-run-build-options") { runOptionalFragments(GoExecutionKind.BUILD) }
                    case("U17-run-test-options") { runOptionalFragments(GoExecutionKind.TEST) }
                    case("U18-run-tool-options") { runOptionalFragments(GoExecutionKind.TOOL) }
                    case("U19-run-local-bindings", ::runLocalBindings)
                    case("U20-project-keyboard", ::projectKeyboard)
                    case("U21-global-keyboard", ::globalKeyboard)
                    case("U22-run-keyboard", ::runKeyboard)
                    case("U24-native-icon-sheet", ::nativeIconSheet)
                    case("U25-run-capability-boundary", ::runCapabilityBoundary)
                    case("U26-wizard-module-no-sample") { wizardCreate(GoProjectKind.MODULE, sample = false) }
                    case("U27-wizard-empty-workspace") { wizardCreate(GoProjectKind.WORKSPACE, populated = false) }
                    case("U28-wizard-configured-git-module") { wizardCreate(GoProjectKind.MODULE, configuredGit = true) }
                    case("U29-project-multi-page-apply", ::projectMultiPageApply)
                    case("U30-settings-concurrent-draft", ::settingsConflictAndDisposal)
                    case("U31-wizard-git-no-sample") { wizardCreate(GoProjectKind.MODULE, sample = false, git = true) }
                    case("U32-configure-gopls-action", ::configureGoplsAction)
                    case("U33-native-manifest-actions", ::nativeManifestActions)
                    case("U34-advanced-owned-settings", ::advancedOwnedSettingsRejection)
                    case("U35-sdk-disk-chooser", ::sdkDiskChooser)
                    case("U36-project-semantic-and-local-environment", ::projectSemanticAndLocalEnvironment)
                    case("U37-before-launch-task-editor", ::beforeLaunchTaskEditor)
                    case("U38-live-theme-switch", ::liveThemeSwitch)
                    case("U39-coverage-settings", ::coverageSettings)
                    case("U40-coverage-chooser", ::coverageChooser)
                    case("U41-coverage-import-delete", ::coverageImportDelete)
                    case("U42-gopls-analyzers", ::goplsAnalyzers)
                    case("U43-project-analyzers", ::projectAnalyzers)
                    case("U44-gopls-settings", ::typedGoplsSettings)
                    case("U45-lint-settings", ::lintSettings)
                    case("U46-lint-save", ::lintSave)
                }
            }
        } catch (e: Throwable) {
            writeJson(output.resolve("harness-error.json"), mapOf("message" to e.stackTraceToString()))
            // A harness error is not an executed case. The runner/report treat it separately.
        } finally {
            writeJson(output.resolve("finished.json"), mapOf("runId" to runId, "suite" to suite, "failed" to failures))
        }
    }

    // A cached model can look ready several seconds before the platform applies
    // modules.xml and .iml. Observe that transition on the suite worker, outside
    // read actions and the EDT. Never request a reimport or a replacement client.
    private fun awaitColdModel(phase: String, topology: String) {
        val trace = linkedMapOf<String, Any>("runId" to runId, "phase" to phase, "topology" to topology)
        fun record(label: String) {
            trace[label] = edt { coldModules() }
            writeJson(output.resolve("cold-model.json"), trace)
        }
        check(!SwingUtilities.isEventDispatchThread())
        record("beforeJps")
        progress("wait", "cold JPS synchronization")
        kotlinx.coroutines.runBlocking {
            // IC-263 may return after its own one-minute watchdog. Fail the
            // observation first so timeout cannot be mistaken for readiness.
            kotlinx.coroutines.withTimeout(55_000L) {
                (WorkspaceModel.getInstance(project) as WorkspaceModelInternal).awaitSynchronizationWithJpsModel()
            }
        }
        record("afterJps")
        check(edt { isDedicatedGoProject(project) }) { "Go module missing after JPS synchronization: $trace" }
        progress("ready", "cold JPS synchronization")
    }

    private fun coldModules() = com.intellij.openapi.module.ModuleManager.getInstance(project).modules.map {
        mapOf("name" to it.name, "type" to com.intellij.openapi.module.ModuleType.get(it).id)
    }

    /** A separate JVM is launched for each phase. Only the seed is allowed to
     * open editors. The two observations exercise the native restored state,
     * then native close/disposal and ordinary application exit. */
    private fun coldStart(phase: String, topology: String) {
        val startedAt = System.nanoTime()
        val base = root.resolve("project").toRealPath()
        val expected = when (topology) {
            "single" -> setOf(base)
            "multi" -> setOf(base, base.resolve("cold-member"))
            else -> error("Unknown cold fixture topology")
        }
        check(phase in setOf("seed", "tabs", "empty"))
        check(System.getProperty("os.name").startsWith("Linux"))
        activeCase = "cold-$topology-$phase"
        val marker = output.resolve("cold-observation.json")
        val manager = FileEditorManager.getInstance(project)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val native = LspClientManager.getInstance(project)
        val application = ApplicationManager.getApplication()
        val wrapper = root.resolve("cold-bin/gopls")
        val launchLog = root.resolve("cold-serve.log")
        fun starts(): List<Long> = Files.readAllLines(launchLog).map { it.toLong() }
        fun relative(path: Path): String = base.relativize(path.toRealPath()).toString().ifEmpty { "." }
        // WelcomeScreenFileSystem can report isInLocalFileSystem=true even
        // though its LightVirtualFile has no NIO mapping. Use the actual host
        // LocalFileSystem identity, not that advisory flag. Unexpected physical
        // tabs still participate in the exact editor-set assertion.
        fun isPhysicalEditor(file: VirtualFile): Boolean = file.fileSystem === LocalFileSystem.getInstance()
        fun localEditors(): List<VirtualFile> = manager.openFiles.filter(::isPhysicalEditor)
        fun tabs(): List<String> = localEditors().map { relative(it.toNioPath()) }.sorted()
        val expectedTabs = expected.map { relative(it.resolve("main.go")) }.sorted()
        fun modelReady(): Boolean {
            val snapshot = sync.snapshot
            return project.isInitialized && isDedicatedGoProject(project) &&
                !sync.packageRefreshPending() && sync.packagesCurrent() &&
                snapshot.status == GoResolutionStatus.RESOLVED && snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                snapshot.contexts.keys == expected && snapshot.contexts.values.all {
                    it.workspace == null && it.members == setOf(it.key) && it.toolchain?.version == "go1.27.5"
                }
        }
        fun checkModel() = check(modelReady()) { "Cold model changed after synchronization: ${coldModules()}" }
        try {
            environment()
            check(Path.of(requireNotNull(GoToolchain.gopls())) == wrapper)
            awaitColdModel(phase, topology)
            await("cold dedicated model and exact resolved contexts", 180) { edt { modelReady() } }
            if (phase == "seed") {
                for (dir in expected.sorted()) edt {
                    val source = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir.resolve("main.go")))
                    OpenFileDescriptor(project, source).navigate(true)
                }
            }
            val demand = phase != "empty"
            await("native restored editor set", 90) { edt { tabs() == if (demand) expectedTabs else emptyList<String>() } }
            if (demand) awaitEditorSession()
            // Single-module cold probe also persists an actual Go result through
            // the same workspace and the same three independent JVMs.
            var coverageProof: Map<String, Any>? = null
            if (topology == "single") {
                val coverageManager = com.intellij.coverage.CoverageDataManager.getInstance(project)
                if (phase == "seed") {
                    edt { com.intellij.coverage.CoverageOptionsProvider.getInstance(project)
                        .setOptionsToReplace(com.intellij.coverage.CoverageOptionsProvider.IGNORE_SUITE) }
                    val prior = edt { goSuites().toSet() }
                    check(prior.isEmpty())
                    execute(GoExecutionKind.TEST, traceLabel = "cold-coverage", coverage = true, customize = { cfg ->
                        cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "."; cfg.pattern = "^TestAcceptance$"
                        cfg.coveragePolicy = GoCoveragePolicy(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
                    })
                    awaitGoSuite(prior, "Acceptance cold-coverage")
                }
                val report = edt { goSuites().single() }
                val saved = Path.of(report.coverageDataFileName)
                val model = requireNotNull(coverageLoad(report).merged)
                check(model.statistics.covered > 0 && model.statistics.total >= model.statistics.covered)
                check(edt { coverageManager.activeSuites().none { it.contains(report) } })
                val shown = if (phase == "tabs") {
                    val snapshot = coverageShow(report)
                    check(snapshot.view.total == model.statistics)
                    edt { coverageManager.closeSuitesBundle(snapshot.bundle) }
                    true
                } else false
                coverageProof = mapOf("name" to report.presentableName, "file" to saved.fileName.toString(),
                    "sha" to goCoverageFingerprint(Files.readAllBytes(saved)), "covered" to model.statistics.covered,
                    "total" to model.statistics.total, "shown" to shown)
            }
            // No synthetic demand, restart, or resolver request in either observed JVM.
            // Capture a bounded post-settlement interval; the wrapper records even
            // short-lived serve launches that would escape a process census.
            val client = edt { native.getClients(GoLspIntegrationProvider::class.java).singleOrNull() }
            val processIds = starts()
            check(if (demand) client != null && processIds.isNotEmpty() else client == null && processIds.isEmpty())
            if (phase == "tabs") check(processIds.size == 1) { "Unexpected cold serve starts: $processIds" }
            val stable = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            do {
                check(edt {
                    checkModel()
                    tabs() == (if (demand) expectedTabs else emptyList<String>()) &&
                        native.getClients(GoLspIntegrationProvider::class.java) == listOfNotNull(client) &&
                        (client == null || project.getService(GoLifecycleCoordinator::class.java).isReconciled(client))
                })
                check(starts() == processIds)
                Thread.sleep(100)
            } while (System.nanoTime() < stable)
            val live = processIds.filter { ProcessHandle.of(it).map { p -> p.isAlive }.orElse(false) }
            check(live.size == if (demand) 1 else 0)
            val folders = edt {
                val descriptor = client?.descriptor as? GoLspDescriptor
                if (descriptor != null) {
                    // Physical tabs must be supported; native non-local editors
                    // must not be routed into the Go LSP session.
                    check(manager.openFiles.all { descriptor.isSupportedFile(it) == isPhysicalEditor(it) })
                    check(descriptor.intent.workspace.map { it.toNioPath().toRealPath() }.toSet() == expected)
                }
                descriptor?.intent?.workspace?.map { relative(it.toNioPath()) }?.sorted().orEmpty()
            }
            val proof = edt {
                checkModel()
                mapOf(
                    "runId" to runId, "phase" to phase, "topology" to topology,
                    "idePid" to ProcessHandle.current().pid(), "tabs" to tabs(),
                    "contexts" to sync.snapshot.contexts.keys.map(::relative).sorted(),
                    "folders" to folders, "clients" to native.getClients(GoLspIntegrationProvider::class.java).size,
                    "initialized" to (client?.initializeResult != null), "serveStarts" to processIds,
                    "serveLive" to live, "status" to sync.snapshot.status.name,
                    "projection" to sync.snapshot.nativeProjection.name, "packagesCurrent" to sync.packagesCurrent(),
                    "dedicated" to isDedicatedGoProject(project), "trusted" to TrustedProjects.isProjectTrusted(project),
                    "routingHintPresent" to GoSettings.localProjectGet(project, GO_ROUTING_HINT_KEY).isNotBlank(),
                    "stableSeconds" to 3
                )
            }
            screenshot("$activeCase-observed", null)
            edt {
                if (phase == "tabs") {
                    localEditors().forEach { manager.closeFile(it) }
                    check(tabs().isEmpty())
                }
                check(isDedicatedGoProject(project)) { "Go module missing before save: ${coldModules()}" }
                project.save()
                check(com.intellij.openapi.project.ProjectManager.getInstance().closeAndDispose(project))
            }
            check(project.isDisposed)
            // Closing the project, rather than killing the JVM, must release its
            // server. Keep a direct process handle check independent of the client.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            while (processIds.any { ProcessHandle.of(it).map { p -> p.isAlive }.orElse(false) } && System.nanoTime() < deadline) Thread.sleep(100)
            check(processIds.none { ProcessHandle.of(it).map { p -> p.isAlive }.orElse(false) }) { "gopls survived project disposal" }
            check(starts() == processIds) { "New gopls launch during project close" }
            writeJson(marker, proof + listOfNotNull(coverageProof?.let { "coverage" to it }).toMap() + mapOf("projectDisposed" to project.isDisposed,
                "serveAfterClose" to emptyList<Long>(), "seconds" to (System.nanoTime() - startedAt) / 1e9))
            // Exit via the platform, allowing application-local routing state and
            // editor state to be persisted. The runner requires normal exit.
            application.invokeLater { application.exit(true, true, false) }
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-failure", null) }
            writeJson(output.resolve("cold-error.json"), mapOf("runId" to runId, "phase" to phase, "error" to e.stackTraceToString()))
        }
    }

    private fun case(id: String, action: () -> Unit): Boolean {
        activeCase = id
        val start = System.nanoTime()
        println("GO ACCEPTANCE START $id")
        progress("start", id)
        var failure: Throwable? = null
        var recoveryFailure: Throwable? = null
        var existing: Set<Window>? = null
        check(modalLaunches.isEmpty()) { "Previous case did not release its modal invocations" }
        try {
            val baseline = visibleWindows()
            existing = baseline
            action()
            // A Swing window disappearing is not necessarily the end of its
            // platform modal invocation. Observe non-modal dispatch before the next UI case.
            if (id.startsWith("U")) awaitNonModal()
            verifyCaseDialogs(baseline)
            check(modalLaunches.all { it.task.isDone }) { "Acceptance case left pending dialog invocations" }
        } catch (e: Throwable) {
            failure = e
            // Capture before changing focus or disposing a possibly obstructing window.
            runCatching { screenshot("$id-desktop-failure", null) }
            runCatching { capture("$id-failure", activeDialog ?: ui { mainWindow() }, checkGeometry = false) }
            try {
                recoverWindows(checkNotNull(existing) { "No case window baseline" })
            } catch (cleanup: Throwable) {
                e.addSuppressed(cleanup)
                recoveryFailure = cleanup
                runCatching { screenshot("$id-recovery-failure", null) }
            }
        } finally {
            activeDialog = null
            modalLaunches.clear()
            if (failure != null) failures.add(id)
            writeJson(cases.resolve("$id.json"), mapOf("runId" to runId, "id" to id, "status" to if (failure == null) "PASS" else "FAIL",
                "seconds" to (System.nanoTime() - start) / 1e9, "error" to failure?.stackTraceToString()))
            println("GO ACCEPTANCE ${if (failure == null) "PASS" else "FAIL"} $id")
            progress("complete", id)
        }
        // If isolation cannot be restored, stop the suite with a recorded case failure
        // and a harness error instead of entering a synchronous VFS wait behind a modal.
        recoveryFailure?.let { throw IllegalStateException("Cannot safely continue after $id", it) }
        check(!editorFixtureRestorationFailed) { "Cannot safely continue after $id: fixture restoration failed" }
        check(!editorSessionUnavailable) { "Cannot safely continue after $id: shared editor session unavailable" }
        return failure == null
    }

    private fun environment() {
        check(suite in setOf("all", "integration", "ui"))
        check(Runtime.version().feature() == 25) { "Expected Java 25" }
        check(!GraphicsEnvironment.isHeadless()) { "IDE is headless" }
        check(Files.isRegularFile(root.resolve("fixture.marker"))) { "Missing disposable fixture marker" }
        check(Path.of(requireNotNull(project.basePath)).toRealPath() == root.resolve("project").toRealPath())
        for ((actual, expected) in listOf(PathManager.getConfigPath() to "config", PathManager.getSystemPath() to "system",
            PathManager.getPluginsPath() to "plugins", PathManager.getLogPath() to "logs")) {
            check(Path.of(actual).toAbsolutePath().normalize() == root.resolve(expected).toAbsolutePath().normalize()) {
                "IDE profile mismatch: $expected"
            }
        }
        check(ApplicationInfo.getInstance().build.asStringWithoutProductCode() == "263.7307.200.5") { "Wrong IDE build" }
        check(TrustedProjects.isProjectTrusted(project)) { "Fixture is not trusted" }
        val go = requireNotNull(GoToolchain.resolve("go", "")) { "Go is not discoverable" }
        val gopls = requireNotNull(GoToolchain.gopls()) { "gopls is not discoverable" }
        await("visible IDE frame", 90) { edt { runCatching { mainWindow() }.isSuccess } }
        if (!themePrepared) {
            edt {
                check(requestedTheme in setOf("light", "dark"))
                val laf = com.intellij.ide.ui.LafManager.getInstance()
                laf.setAutodetect(false)
                val target = requireNotNull(if (requestedTheme == "dark") laf.defaultDarkLaf else laf.defaultLightLaf)
                if (laf.currentUIThemeLookAndFeel?.id != target.id) {
                    laf.setCurrentUIThemeLookAndFeel(target)
                    laf.updateUI()
                }
            }
            robot.waitForIdle()
            themePrepared = true
        }
        val metadata = edt {
            val theme = requireNotNull(com.intellij.ide.ui.LafManager.getInstance().currentUIThemeLookAndFeel)
            check(theme.isDark == (requestedTheme == "dark")) { "Requested theme was not applied: ${theme.name}" }
            mapOf("runId" to runId, "build" to ApplicationInfo.getInstance().build.asStringWithoutProductCode(),
                "java" to System.getProperty("java.version"), "go" to go, "gopls" to gopls,
                "laf" to UIManager.getLookAndFeel().name, "themeName" to theme.name, "themeId" to theme.id,
                "themeDark" to theme.isDark, "themeRequested" to requestedTheme, "fixture" to "single-module-editor-project-sdk-run-focus-v9",
                "os" to System.getProperty("os.name"), "arch" to System.getProperty("os.arch"),
                "actualUiScale" to com.intellij.util.ui.JBUI.scale(100) / 100.0,
                "screen" to GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds.toString(),
                "transform" to GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.defaultTransform.toString(),
                "uiScaleRequested" to System.getProperty("ide.ui.scale", "default"))
        }
        writeJson(output.resolve("ide-environment.json"), metadata)
        await("visible IDE frame", 90) { edt { runCatching { mainWindow() }.isSuccess } }
        screenshot("$activeCase-started", null)
    }

    private fun importSdk() {
        await("dedicated Go module import", 90) { isDedicatedGoProject(project) }
        val module = edt { com.intellij.openapi.module.ModuleManager.getInstance(project).modules.single() }
        kotlinx.coroutines.runBlocking { checkGoImportTask(project, module, root.resolve("project")) }
        // Fresh imports may intentionally leave the SDK registry empty; verify
        // the actual project resolution, not an invented required registration.
        val configuration = GoSettings.projectConfiguration(project)
        val invocation = requireNotNull(GoToolchain.invocation(configuration)) { "No effective Go SDK" }
        writeJson(traces.resolve("$activeCase.json"), mapOf("project" to project.name,
            "effectiveGo" to invocation.executable, "dedicated" to true))
    }

    private fun workspace() {
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        await("resolved workspace and published IDE libraries", 180) {
            val s = sync.snapshot
            s.status == GoResolutionStatus.RESOLVED && s.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                sync.packagesCurrent() && s.workspaceRoots.any { it == root.resolve("project").toRealPath() }
        }
        val s = sync.snapshot
        check(s.contexts.values.any { it.mainPackages.containsKey("example.invalid/acceptance") }) { "Fixture package absent" }
        writeJson(traces.resolve("$activeCase.json"), mapOf("graph" to s.status.name,
            "projection" to s.nativeProjection.name, "packagesCurrent" to sync.packagesCurrent(),
            "modules" to s.workspaceRoots.map(Path::toString)))
    }

    private fun openGoSource(): VirtualFile {
        val file = edt {
            requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve("project/main.go"))).also {
                OpenFileDescriptor(project, it).navigate(true)
            }
        }
        await("source opened and selected", 60) { edt {
            val manager = FileEditorManager.getInstance(project)
            manager.openFiles.contains(file) && manager.selectedFiles.contains(file) && manager.selectedTextEditor != null
        } }
        return file
    }

    /** Observe the client and its initialization result in the same EDT operation. */
    private fun gopls() {
        openGoSource()
        var state: Map<String, Any?>? = null
        await("gopls initialized and native startup/indexing complete", 150) {
            state = edt {
                if (!project.isInitialized || !com.intellij.openapi.startup.StartupManager.getInstance(project).postStartupActivityPassed() ||
                    com.intellij.openapi.project.DumbService.isDumb(project)) return@edt null
                val clients = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                val client = clients.singleOrNull() ?: return@edt null
                val result = client.initializeResult ?: return@edt null
                if (!goSessionCurrent(project, client)) return@edt null
                mapOf("clients" to clients.size, "serverName" to result.serverInfo?.name, "serverVersion" to result.serverInfo?.version)
            }
            state != null
        }
        // An initialized language server can precede native scanning/indexing;
        // let the associated modal progress dispatch unwind before the case guard.
        awaitNonModal()
        writeJson(traces.resolve("$activeCase.json"), requireNotNull(state))
        screenshot("$activeCase-editor", null)
    }

    /** Actual editor navigation through the registered Go declaration action and its LSP session. */
    private fun editorNavigation() {
        val file = openGoSource()
        val editor = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor) }
        val expected = edt {
            val text = editor.document.text
            val declaration = text.indexOf("func value()") + "func ".length
            val call = text.indexOf("fmt.Println(value())") + "fmt.Println(".length
            check(declaration >= 5 && call >= 12)
            editor.caretModel.moveToOffset(call + 1)
            editor.contentComponent.requestFocusInWindow()
            declaration
        }
        await("source editor focus", 10) { edt { editor.contentComponent.isFocusOwner } }
        val action = edt { requireNotNull(ActionManager.getInstance().getAction("GotoDeclaration")) }
        check(action is GoDeclarationOrUsages) { "Registered Go navigation action was replaced by ${action.javaClass.name}" }
        val beforeOffset = edt { editor.caretModel.offset }
        val documentStamp = edt { editor.document.modificationStamp }
        val position = edt { org.eclipse.lsp4j.Position(editor.document.getLineNumber(beforeOffset),
            beforeOffset - editor.document.getLineStartOffset(editor.document.getLineNumber(beforeOffset))) }
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val revision = project.getService(GoVisionRevision::class.java)
        val lifecycle = project.getService(GoLifecycleCoordinator::class.java)
        // I08/I09 leave real resolver work in flight. A client can be initialized
        // while the coordinator is preparing to replace it. Observe readiness,
        // not an assumed delay or a previously successful initialization check.
        fun candidate(): Triple<LspClient, GoProjectSnapshot, Long>? {
            val snapshot = sync.snapshot
            if (sync.packageRefreshPending() || !sync.packagesCurrent() ||
                snapshot.status != GoResolutionStatus.RESOLVED || snapshot.nativeProjection != GoNativeProjectionStatus.CURRENT) return null
            val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).singleOrNull() ?: return null
            if (client.initializeResult == null || !lifecycle.isReconciled(client)) return null
            return Triple(client, snapshot, revision.value)
        }
        fun current(observed: Triple<LspClient, GoProjectSnapshot, Long>): Boolean {
            val now = candidate() ?: return false
            return now.first === observed.first && now.second === observed.second && now.third == observed.third
        }
        var attempts = 0
        var dispatched = false
        screenshot("$activeCase-editor", null)
        try {
            // Reuse the initialization budget for a current session. Only the
            // diagnostic preflight may repeat on replacement; never retry the action.
            await("settled workspace and current gopls for navigation", 150) {
                val observed = edt { candidate() } ?: return@await false
                val client = observed.first
                val result = client.initializeResult ?: return@await false
                attempts++
                val definitions = try {
                    client.sendRequestSync(2500) { it.textDocumentService.definition(org.eclipse.lsp4j.DefinitionParams(client.getDocumentIdentifier(file), position)) }
                } catch (e: Exception) {
                    if (e is InterruptedException || edt { current(observed) }) throw e
                    return@await false // Discard only a request to a superseded session.
                }
                writeJson(traces.resolve("$activeCase.json"), mapOf("clients" to 1,
                    "serverName" to result.serverInfo?.name, "serverVersion" to result.serverInfo?.version))
                writeJson(traces.resolve("$activeCase-definition-before.json"), mapOf("runId" to runId, "action" to action.javaClass.name,
                    "caret" to beforeOffset, "expected" to expected, "definition" to definitions?.toString(), "preflightAttempts" to attempts))
                edt {
                    if (!current(observed)) return@edt false
                    check(!editor.isDisposed && file.isValid && editor.document.modificationStamp == documentStamp &&
                        editor.caretModel.offset == beforeOffset) { "Source editor changed before navigation" }
                    if (!editor.contentComponent.isFocusOwner) return@edt false
                    // The platform declaration implementation requires a supported, cacheable DataContext.
                    val context = DataManager.getInstance().getDataContext(editor.contentComponent)
                    check(context.getData(CommonDataKeys.PROJECT) === project)
                    check(context.getData(CommonDataKeys.EDITOR) === editor)
                    check(context.getData(CommonDataKeys.VIRTUAL_FILE) == file)
                    if (!current(observed)) return@edt false
                    check(!dispatched) { "Navigation action must be invoked once" }
                    dispatched = true
                    action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
                    true
                }
            }
            check(dispatched)
            await("gopls declaration navigation to value", 30) { edt {
                val selected = FileEditorManager.getInstance(project).selectedTextEditor
                selected != null && FileEditorManager.getInstance(project).selectedFiles.contains(file) &&
                    selected.caretModel.offset in expected until expected + "value".length
            } }
        } finally {
            val observation = ui { mapOf("runId" to runId, "actualOffset" to FileEditorManager.getInstance(project).selectedTextEditor?.caretModel?.offset,
                "expectedOffset" to expected, "sourceFocus" to editor.contentComponent.isFocusOwner,
                "selectedFiles" to FileEditorManager.getInstance(project).selectedFiles.map { it.path },
                "preflightAttempts" to attempts, "actionDispatched" to dispatched) }
            writeJson(traces.resolve("$activeCase-navigation-observed.json"), observation)
        }
        writeJson(traces.resolve("$activeCase-navigation.json"), mapOf("runId" to runId, "declarationOffset" to expected,
            "actualOffset" to edt { FileEditorManager.getInstance(project).selectedTextEditor?.caretModel?.offset }))
        screenshot("$activeCase-declaration", null)
    }

    /** Real editor operations, isolated in valid disposable files. All original
     * build/run/test cases finish before these fixtures are edited. Restore the
     * original source on every path; a failing case cannot poison U08 or later cases. */
    private fun withEditorFixture(name: String, action: (VirtualFile, Editor, String) -> Unit) {
        val path = root.resolve("project").resolve(name)
        val original = Files.readString(path)
        val file = edt {
            requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)).also {
                OpenFileDescriptor(project, it).navigate(true)
            }
        }
        await("selected $name", 30) { edt {
            val manager = FileEditorManager.getInstance(project)
            manager.selectedFiles.contains(file) && manager.selectedTextEditor?.let {
                FileDocumentManager.getInstance().getFile(it.document) == file
            } == true
        } }
        val editor = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor) }
        val existingPopups = edt { editorPopups(editor).toSet() }
        try {
            edt {
                check(editor.document.text == original)
                editor.contentComponent.requestFocusInWindow()
            }
            await("editor focus for $name", 10) { edt { editor.contentComponent.isFocusOwner } }
            prepareEditorFixtureSession("before")
            action(file, editor, original)
        } finally {
            // Escape the lookup through its native owner, before moving focus.
            // Fail closed rather than let broken source or an outstanding editor
            // invocation contaminate the remainder of the suite.
            editorFixtureRestorationFailed = true
            edt {
                LookupManager.getActiveLookup(editor)?.hideLookup(true)
                editorPopups(editor).filter { it !in existingPopups }.forEach { it.cancel() }
                check(editorPopups(editor).all { it in existingPopups }) { "Fixture editor popup survived cleanup: $name" }
                if (!editor.isDisposed) {
                    if (editor.document.text != original) {
                        WriteCommandAction.runWriteCommandAction(project, Runnable { editor.document.setText(original) })
                    }
                    FileDocumentManager.getInstance().saveDocument(editor.document)
                }
                FileEditorManager.getInstance(project).closeFile(file)
            }
            awaitNonModal()
            check(Files.readString(path) == original) { "Fixture restoration failed: $name" }
            // Saving a source file invalidates package observations by design,
            // without scheduling a dependency refresh for arbitrary body edits.
            // Normalize only at the fixture boundary, never inside a product assertion.
            if (!editorSessionUnavailable) prepareEditorFixtureSession("after")
            editorFixtureRestorationFailed = false
        }
    }

    /** Fixture setup/teardown only. An explicit refresh is allowed for our own
     * saved source edits, not to rescue an assertion about automatic refresh. */
    private fun prepareEditorFixtureSession(phase: String) {
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        var requested = false
        try {
            await("$phase fixture package observations", 150) { edt {
                if (sync.packageRefreshPending()) false else {
                    val snapshot = sync.snapshot
                    if (!sync.packagesCurrent() && !requested && snapshot.status == GoResolutionStatus.RESOLVED &&
                        snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT) {
                        requested = true
                        sync.request(explicit = true)
                        false
                    } else sync.packagesCurrent() && snapshot.status == GoResolutionStatus.RESOLVED &&
                        snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT
                }
            } }
            writeJson(traces.resolve("$activeCase-fixture-session-$phase.json"), mapOf("runId" to runId,
                "explicitFixtureRefresh" to requested, "packagesCurrent" to sync.packagesCurrent()))
            // At teardown the just-closed file may be the last demand; I10's
            // project editor normally remains open, but do not require a new
            // client solely for teardown if there are no Go editors left.
            if (phase == "before" || edt { FileEditorManager.getInstance(project).openFiles.any { isGoFile(it) } })
                awaitEditorSession()
        } catch (e: Throwable) {
            editorSessionUnavailable = true
            recordEditorSessionFailure(sync, phase)
            throw e
        }
    }

    private fun recordEditorSessionFailure(sync: GoLibrarySynchronizer, phase: String) {
        runCatching {
            val observed = edt {
                val clients = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                val client = clients.singleOrNull()
                mapOf("runId" to runId, "phase" to phase, "status" to sync.snapshot.status.name,
                    "projection" to sync.snapshot.nativeProjection.name, "packagesCurrent" to sync.packagesCurrent(),
                    "refreshPending" to sync.packageRefreshPending(), "clientCount" to clients.size,
                    "clientState" to client?.state?.toString(), "initialized" to (client?.initializeResult != null),
                    "reconciled" to (client != null && project.getService(GoLifecycleCoordinator::class.java).isReconciled(client)))
            }
            writeJson(traces.resolve("$activeCase-session-failure-$phase.json"), observed)
            println("GO ACCEPTANCE SESSION FAILURE $activeCase $observed")
        }
    }

    private fun awaitEditorSession() {
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val lifecycle = project.getService(GoLifecycleCoordinator::class.java)
        try {
            await("reconciled gopls for editor operation", 150) { edt {
                val snapshot = sync.snapshot
                val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).singleOrNull()
                !sync.packageRefreshPending() && sync.packagesCurrent() &&
                    snapshot.status == GoResolutionStatus.RESOLVED && snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    client?.initializeResult != null && lifecycle.isReconciled(client)
            } }
        } catch (e: Throwable) {
            editorSessionUnavailable = true
            recordEditorSessionFailure(sync, "reconciled")
            throw e
        }
    }

    /** Actual native client registrations, not estimates from final identity or PID.
     * Observe only Go clients of this project and detach the listener on every path. */
    @Suppress("UnstableApiUsage")
    private class NativeClientEvents(manager: LspClientManager) : AutoCloseable {
        private val owner = Disposer.newDisposable("Go acceptance native client events")
        private val events = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, LspClient>>()
        init {
            manager.addListener(object : LspClientManagerListener {
                override fun clientAdded(lspClient: LspClient) {
                    if (lspClient.descriptor is GoLspDescriptor) events.add("added" to lspClient)
                }
                override fun clientRemoved(lspClient: LspClient) {
                    if (lspClient.descriptor is GoLspDescriptor) events.add("removed" to lspClient)
                }
            }, owner, false)
        }
        fun snapshot() = events.toList()
        override fun close() { Disposer.dispose(owner) }
    }

    /** Exercise the native manager's explicit restart API once, preserving editor
     * demand. This is not a physical status-widget click or a process PID count. */
    private fun restartObserved(file: VirtualFile, call: Int, declaration: Int, length: Int, widgetRestart: Boolean = false, afterDispatch: (() -> Unit)? = null): Map<String, Any> {
        val manager = LspClientManager.getInstance(project)
        val lifecycle = project.getService(GoLifecycleCoordinator::class.java)
        val editors = FileEditorManager.getInstance(project)
        val provider = GoLspIntegrationProvider::class.java
        val old = edt { manager.getClients(provider).single() }
        val openBefore = edt { editors.openFiles.toList() }
        check(file in openBefore)
        val outsideContent = edt { !ProjectFileIndex.getInstance(project).isInContent(file) }
        check(outsideContent == widgetRestart) { "Unexpected project-content scope for restart fixture" }
        val events = edt { NativeClientEvents(manager) }
        var route = "not-dispatched"
        try {
            edt {
                check(lifecycle.isReconciled(old))
                if (widgetRestart) {
                    // The provider-wide restart scans only project content. The native
                    // current-file widget action restarts the actual client/descriptor,
                    // including a routed external file. Invoke that action once, not
                    // an internal manager method or an invented editor-demand event.
                    val editor = requireNotNull(editors.selectedTextEditor)
                    check(FileDocumentManager.getInstance().getFile(editor.document) == file)
                    check(old.descriptor.isSupportedFile(file))
                    // Use the public action factory: New UI exposes inline actions on
                    // the presentation, Classic UI exposes them as group children.
                    val widgetAction = GoLspIntegrationProvider().createWidgetItem(old, file).createWidgetAction()
                    val candidates = if (widgetAction is DefaultActionGroup) {
                        widgetAction.getChildren(null).toList()
                    } else {
                        widgetAction.templatePresentation.getClientProperty(ActionUtil.INLINE_ACTIONS).orEmpty()
                    }
                    val action = candidates.single { it.javaClass.simpleName == "RestartLspClientAction" }
                    val context = DataManager.getInstance().getDataContext(editor.contentComponent)
                    route = "widget:${action.javaClass.simpleName}"
                    action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
                } else {
                    route = "provider:stopAndRestartClientsIfNeeded"
                    manager.stopAndRestartClientsIfNeeded(provider)
                }
            }
            afterDispatch?.invoke()
            await("explicit native restart reconciled", 150) { edt {
                val now = manager.getClients(provider).singleOrNull()
                now != null && now !== old && now.initializeResult != null && lifecycle.isReconciled(now) &&
                    events.snapshot().any { it.first == "removed" && it.second === old } &&
                    events.snapshot().any { it.first == "added" && it.second === now }
            } }
            await("editor preserved across native restart", 15) { edt {
                editors.openFiles.toSet() == openBefore.toSet() && editors.selectedFiles.contains(file)
            } }
            val editor = edt { requireNotNull(editors.selectedTextEditor).also {
                check(FileDocumentManager.getInstance().getFile(it.document) == file)
                it.caretModel.moveToOffset(call + 1)
                it.contentComponent.requestFocusInWindow()
            } }
            await("restart editor focus", 15) { edt { editor.contentComponent.isFocusOwner } }
            editorAction("GotoDeclaration", file, editor)
            await("native navigation after explicit restart", 30) { edt {
                editors.selectedFiles.contains(file) && (editors.selectedTextEditor?.caretModel?.offset ?: -1) in declaration until declaration + length
            } }
            return edt {
                val now = manager.getClients(provider).single()
                val observed = events.snapshot()
                val added = observed.filter { it.first == "added" }
                val removed = observed.filter { it.first == "removed" }
                check(now !== old && lifecycle.isReconciled(now) && added.size == 1 && added.single().second === now &&
                    removed.size == 1 && removed.single().second === old) { "Unexpected native restart registrations: ${observed.map { it.first }}" }
                val caret = requireNotNull(editors.selectedTextEditor).caretModel.offset
                check(caret in declaration until declaration + length && editors.openFiles.toSet() == openBefore.toSet())
                mapOf("route" to route, "outsideContent" to outsideContent,
                    "added" to added.size, "removed" to removed.size, "differentClient" to (now !== old),
                    "initialized" to (now.initializeResult != null), "reconciled" to lifecycle.isReconciled(now),
                    "sameOpenFiles" to (editors.openFiles.toSet() == openBefore.toSet()), "caret" to caret, "declaration" to declaration)
            }
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-native-restart-failure", null) }
            writeJson(traces.resolve("$activeCase-native-restart-failure.json"), mapOf("runId" to runId,
                "route" to route, "outsideContent" to outsideContent,
                "events" to events.snapshot().map { it.first }, "clients" to edt { manager.getClients(provider).size }))
            throw e
        } finally { edt { events.close() } }
    }

    /** A burst of actual resolver and lifecycle requests must converge without
     * replacing an equivalent live client; then one explicit restart must work. */
    private fun nativeLifecycleRestart() {
        val file = openGoSource()
        awaitEditorSession()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val lifecycle = project.getService(GoLifecycleCoordinator::class.java)
        val manager = LspClientManager.getInstance(project)
        val provider = GoLspIntegrationProvider::class.java
        val events = edt { NativeClientEvents(manager) }
        val rootEvents = java.util.concurrent.atomic.AtomicInteger()
        val connection = project.messageBus.connect()
        val transitions = mutableListOf<String>()
        var unsubscribe: (() -> Unit)? = null
        val burst = try {
            connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
                override fun rootsChanged(event: ModuleRootEvent) { rootEvents.incrementAndGet() }
            })
            val client = edt { manager.getClients(provider).single() }
            val before = edt {
                unsubscribe = sync.observe { transitions.add(it.status.name) }
                transitions.clear()
                sync.snapshot.also {
                    repeat(8) {
                        sync.request(explicit = true)
                        lifecycle.request(GoLifecycleReason.DEMAND)
                    }
                    check(sync.packageRefreshPending())
                }
            }
            await("burst resolver settlement", 180) { edt {
                !sync.packageRefreshPending() && sync.packagesCurrent() && sync.snapshot !== before &&
                    sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    "RESOLVING" in transitions && transitions.lastOrNull() == "RESOLVED"
            } }
            awaitEditorSession()
            edt {
                check(manager.getClients(provider).single() === client && lifecycle.isReconciled(client))
                check(events.snapshot().isEmpty() && rootEvents.get() == 0)
                mapOf("requests" to 8, "transitions" to transitions.toList(), "sameClient" to true,
                    "nativeEvents" to events.snapshot().map { it.first }, "rootEvents" to rootEvents.get(),
                    "current" to sync.packagesCurrent())
            }
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-burst-failure", null) }
            writeJson(traces.resolve("$activeCase-burst-failure.json"), edt {
                mapOf("runId" to runId, "transitions" to transitions.toList(),
                    "nativeEvents" to events.snapshot().map { it.first }, "rootEvents" to rootEvents.get(),
                    "status" to sync.snapshot.status.name, "refreshPending" to sync.packageRefreshPending(),
                    "clients" to manager.getClients(provider).size)
            })
            throw e
        } finally {
            edt { unsubscribe?.invoke(); events.close() }
            connection.disconnect()
        }
        writeJson(traces.resolve("$activeCase-burst.json"), mapOf("runId" to runId, "burst" to burst))
        val (call, target) = edt {
            val text = requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor).document.text
            val call = text.indexOf("fmt.Println(value())") + "fmt.Println(".length
            val target = text.indexOf("func value()") + "func ".length
            check(call >= 12 && target >= 5)
            call to target
        }
        val startupPath = root.resolve("project/r29_restart_test.go")
        check(!Files.exists(startupPath))
        var startupFile: VirtualFile? = null
        try {
            var phase = emptyList<String>()
            val restart = restartObserved(file, call, target, "value".length, afterDispatch = {
                phase = edt { manager.getClients(provider).map { "${it.state}:initialized=${it.initializeResult != null}" } }
                Files.writeString(startupPath, "package main\nimport \"testing\"\nfunc TestR29Restart(t *testing.T) {}\n")
                startupFile = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(startupPath)) }
                writeJson(traces.resolve("$activeCase-startup-file.json"), mapOf("runId" to runId,
                    "phaseBeforeCreation" to phase, "file" to startupPath.toString()))
            })
            awaitEditorSession()
            clickRunGutter(requireNotNull(startupFile), "TestR29Restart", "Run TestR29Restart", "startup-test", launch = false)
            writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "burst" to burst,
                "restart" to restart, "startupMarker" to true, "phaseBeforeCreation" to phase))
            screenshot("$activeCase-completed", null)
        } finally {
            edt { startupFile?.let { FileEditorManager.getInstance(project).closeFile(it) } }
            Files.deleteIfExists(startupPath)
            edt { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(startupPath.parent)?.refresh(false, false) }
            openGoSource()
        }
    }

    /** L19-04: require both actual refreshes to resolve, without replacing the
     * live session, changing native roots or relying on a delay. */
    private fun unchangedRefresh() {
        openGoSource()
        awaitEditorSession()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val lifecycle = project.getService(GoLifecycleCoordinator::class.java)
        val manager = LspClientManager.getInstance(project)
        val nativeEvents = edt { NativeClientEvents(manager) }
        val rootEvents = java.util.concurrent.atomic.AtomicInteger()
        val connection = project.messageBus.connect()
        val phases = mutableListOf<Map<String, Any>>()
        var unsubscribe: (() -> Unit)? = null
        try {
            connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
                override fun rootsChanged(event: ModuleRootEvent) { rootEvents.incrementAndGet() }
            })
            val client = edt { manager.getClients(GoLspIntegrationProvider::class.java).single() }
            val transitions = mutableListOf<String>()
            edt { unsubscribe = sync.observe { transitions.add(it.status.name) } }
            repeat(2) { index ->
                val before = edt {
                    check(lifecycle.isReconciled(client) && !sync.packageRefreshPending())
                    transitions.clear()
                    sync.snapshot.also {
                        sync.request(explicit = true)
                        check(sync.packageRefreshPending()) { "Explicit refresh not queued" }
                    }
                }
                await("unchanged refresh ${index + 1} actually resolved", 180) { edt {
                    !sync.packageRefreshPending() && sync.packagesCurrent() &&
                        "RESOLVING" in transitions && sync.snapshot.status == GoResolutionStatus.RESOLVED &&
                        sync.snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT && sync.snapshot !== before
                } }
                awaitEditorSession()
                phases.add(edt {
                    val same = manager.getClients(GoLspIntegrationProvider::class.java).singleOrNull() === client
                    check(same && lifecycle.isReconciled(client)) { "Unchanged refresh replaced gopls" }
                    check(nativeEvents.snapshot().isEmpty()) { "Unchanged refresh registered or removed a native client" }
                    check(rootEvents.get() == 0) { "Unchanged refresh published a native root event" }
                    mapOf("refresh" to index + 1, "transitions" to transitions.toList(), "sameClient" to same,
                        "nativeEvents" to nativeEvents.snapshot().map { it.first }, "rootEvents" to rootEvents.get(), "current" to sync.packagesCurrent(),
                        "projection" to sync.snapshot.nativeProjection.name)
                })
            }
            writeJson(traces.resolve("$activeCase-r28-f.json"), mapOf("runId" to runId, "phases" to phases))
            screenshot("$activeCase-completed", null)
        } finally {
            edt { unsubscribe?.invoke(); nativeEvents.close() }
            connection.disconnect()
        }
    }

    /** The input is a real editor document mutation, not a gopls edit injected
     * into the result. The subsequent action must make the observed change. */
    private fun editFixture(editor: Editor, before: String, after: String, caretAfter: String) {
        edt {
            check(editor.document.text == before && before != after)
            val offset = after.indexOf(caretAfter)
            check(offset >= 0)
            // Preserve a precise edit origin, especially for the auto-import
            // policy which intentionally rejects edits before the import section.
            val start = before.commonPrefixWith(after).length
            val suffix = before.substring(start).commonSuffixWith(after.substring(start)).length
            WriteCommandAction.runWriteCommandAction(project, Runnable {
                editor.document.replaceString(start, before.length - suffix, after.substring(start, after.length - suffix))
            })
            check(editor.document.text == after)
            editor.caretModel.moveToOffset(offset + caretAfter.length)
            editor.selectionModel.removeSelection()
            editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
            editor.contentComponent.requestFocusInWindow()
        }
    }

    /** Same cacheable, selected-editor DataContext as the proven I10 action.
     * Physical mode uses the active native keymap; each action is dispatched once. */
    private fun editorAction(id: String, file: VirtualFile, editor: Editor, requireHistoryAvailable: Boolean = true,
                             physical: Boolean = false) {
        await("editor focus before $id", 10) { edt { editor.contentComponent.isFocusOwner } }
        val historyAction = id == IdeActions.ACTION_UNDO || id == IdeActions.ACTION_REDO
        if (physical || historyAction || id == "ReformatCode") {
            if (historyAction && requireHistoryAvailable) await("native $id available for the selected FileEditor", 10) { edt {
                val selected = FileEditorManager.getInstance(project).selectedEditor as? com.intellij.openapi.fileEditor.TextEditor
                val undo = com.intellij.openapi.command.undo.UndoManager.getInstance(project)
                selected?.editor === editor && editor.contentComponent.isFocusOwner &&
                    (if (id == IdeActions.ACTION_UNDO) undo.isUndoAvailable(selected) else undo.isRedoAvailable(selected))
            } }
            val shortcut = edt {
                check(!editor.isDisposed && file.isValid && FileDocumentManager.getInstance().getFile(editor.document) == file)
                com.intellij.openapi.keymap.KeymapManager.getInstance().activeKeymap.getShortcuts(id)
                    .filterIsInstance<com.intellij.openapi.actionSystem.KeyboardShortcut>()
                    .firstOrNull { it.secondKeyStroke == null && it.firstKeyStroke.keyCode != 0 && !it.firstKeyStroke.isOnKeyRelease }
                    ?: error("No single-stroke keyboard shortcut for $id")
            }
            val stroke = shortcut.firstKeyStroke
            val mask = goNavigationModifiers(stroke.modifiers)
            val keys = listOf(InputEvent.CTRL_DOWN_MASK to java.awt.event.KeyEvent.VK_CONTROL,
                InputEvent.META_DOWN_MASK to java.awt.event.KeyEvent.VK_META,
                InputEvent.SHIFT_DOWN_MASK to java.awt.event.KeyEvent.VK_SHIFT,
                InputEvent.ALT_DOWN_MASK to java.awt.event.KeyEvent.VK_ALT,
                InputEvent.ALT_GRAPH_DOWN_MASK to java.awt.event.KeyEvent.VK_ALT_GRAPH)
                .filter { mask and it.first != 0 }.map { it.second }
            try {
                keys.forEach(robot::keyPress)
                try { robot.keyPress(stroke.keyCode) } finally { robot.keyRelease(stroke.keyCode) }
            } finally { keys.asReversed().forEach(robot::keyRelease) }
            robot.waitForIdle()
            return
        }
        edt {
            check(!editor.isDisposed && file.isValid && editor.contentComponent.isFocusOwner)
            val context = DataManager.getInstance().getDataContext(editor.contentComponent)
            check(context.getData(CommonDataKeys.PROJECT) === project)
            check(context.getData(CommonDataKeys.EDITOR) === editor)
            check(context.getData(CommonDataKeys.VIRTUAL_FILE) == file)
            val action = requireNotNull(ActionManager.getInstance().getAction(id)) { "Missing native action: $id" }
            action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
        }
    }

    private fun editorCompletion() = withEditorFixture("r28_completion.go") { file, editor, original ->
        val proof = observeFieldCompletion(file, editor, original, "r28CompletionValue().R28Al", activeCase)
        writeJson(traces.resolve("$activeCase-editor.json"), proof + ("runId" to runId))
    }

    /** The same native completion/keyboard insertion path works for a content or external editor. */
    private fun observeFieldCompletion(file: VirtualFile, editor: Editor, original: String, prefix: String,
                                       traceStem: String): Map<String, Any> {
        val input = original.replace("return 0", "return $prefix")
        val expected = input.replace(prefix, prefix + "pha")
        editFixture(editor, original, input, prefix)
        editorAction("CodeCompletion", file, editor)
        var items = emptyList<String>()
        await("native completion popup with both cross-file Go fields", 30) { edt {
            val lookup = LookupManager.getActiveLookup(editor) ?: return@edt false
            items = lookup.items.map { it.lookupString }
            lookup.isCompletion && lookup.component.isShowing && items.containsAll(listOf("R28Alpha", "R28Alpine"))
        } }
        edt {
            val lookup = LookupManager.getActiveLookup(editor) as LookupEx
            val item = lookup.items.first { it.lookupString == "R28Alpha" }
            lookup.setCurrentItem(item)
            check(lookup.currentItem === item)
        }
        screenshot("$traceStem-lookup", null)
        // Accept through the real keyboard path, including the native insertion handler.
        try { robot.keyPress(java.awt.event.KeyEvent.VK_ENTER) }
        finally { robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER) }
        await("completion inserted selected field", 30) { edt {
            LookupManager.getActiveLookup(editor) == null && editor.document.text == expected
        } }
        val actual = edt { editor.document.text }
        screenshot("$traceStem-inserted", null)
        return mapOf("action" to "CodeCompletion", "items" to items, "before" to input, "after" to actual)
    }

    private fun editorFormatting() = withEditorFixture("r28_format.go") { file, editor, original ->
        val input = "package main\n\nfunc r28Format( )int{\n  return   42\n}\n"
        val expected = "package main\n\nfunc r28Format() int {\n\treturn 42\n}\n"
        check(original == input) { "Formatting fixture must begin unformatted on disk" }
        val changes = java.util.concurrent.ConcurrentLinkedQueue<Map<String, Any?>>()
        val scope = Disposer.newDisposable("R28 formatting observation")
        fun observe(phase: String): Map<String, Any?> {
            val selected = FileEditorManager.getInstance(project).selectedEditor as? com.intellij.openapi.fileEditor.TextEditor
            val undo = com.intellij.openapi.command.undo.UndoManager.getInstance(project)
            val processor = com.intellij.openapi.command.CommandProcessor.getInstance()
            return mapOf("phase" to phase, "text" to editor.document.text,
                "selected" to (selected?.editor === editor), "focused" to editor.contentComponent.isFocusOwner,
                "undoAvailable" to (selected != null && undo.isUndoAvailable(selected)),
                "redoAvailable" to (selected != null && undo.isRedoAvailable(selected)),
                "command" to processor.currentCommandName,
                "undoTransparent" to processor.isUndoTransparentActionInProgress,
                "undoInProgress" to undo.isUndoInProgress, "redoInProgress" to undo.isRedoInProgress)
        }
        try {
            edt {
                val bus = ApplicationManager.getApplication().messageBus.connect(scope)
                bus.subscribe(com.intellij.openapi.command.CommandListener.TOPIC, object : com.intellij.openapi.command.CommandListener {
                    override fun commandStarted(event: com.intellij.openapi.command.CommandEvent) {
                        changes.add(mapOf("phase" to "commandStarted", "command" to event.commandName,
                            "documentStamp" to editor.document.modificationStamp))
                    }
                    override fun commandFinished(event: com.intellij.openapi.command.CommandEvent) {
                        changes.add(mapOf("phase" to "commandFinished", "command" to event.commandName,
                            "documentStamp" to editor.document.modificationStamp))
                    }
                })
                bus.subscribe(com.intellij.openapi.vfs.VirtualFileManager.VFS_CHANGES, object : com.intellij.openapi.vfs.newvfs.BulkFileListener {
                    override fun after(events: List<com.intellij.openapi.vfs.newvfs.events.VFileEvent>) {
                        events.filter { it.file == file }.forEach { changes.add(mapOf("phase" to "vfsEvent",
                            "type" to it.javaClass.simpleName, "fromRefresh" to it.isFromRefresh,
                            "documentStamp" to editor.document.modificationStamp)) }
                    }
                })
                editor.document.addDocumentListener(object : com.intellij.openapi.editor.event.DocumentListener {
                    override fun documentChanged(event: com.intellij.openapi.editor.event.DocumentEvent) {
                        val processor = com.intellij.openapi.command.CommandProcessor.getInstance()
                        changes.add(mapOf("phase" to "documentChanged", "stamp" to event.document.modificationStamp,
                            "text" to event.document.text, "command" to processor.currentCommandName,
                            "hasCommand" to (processor.currentCommand != null),
                            "commandProjectMatches" to (processor.currentCommandProject === project),
                            "undoTransparent" to processor.isUndoTransparentActionInProgress,
                            "edt" to ApplicationManager.getApplication().isDispatchThread,
                            // Observe the actual writer, including asynchronous native LSP publication.
                            // Only this disposable fixture is observed; no arbitrary document data.
                            "writerStack" to Thread.currentThread().stackTrace.take(64).map { it.toString() }))
                    }
                }, scope)
            }
            // The input is created before IDE startup. Do not introduce a
            // preceding WriteCommandAction which the native asynchronous formatter
            // can merge into its undo group. Verify a fresh history explicitly.
            edt {
                check(editor.document.text == input)
                val selected = FileEditorManager.getInstance(project).selectedEditor as? com.intellij.openapi.fileEditor.TextEditor
                val undo = com.intellij.openapi.command.undo.UndoManager.getInstance(project)
                check(selected?.editor === editor && !undo.isUndoAvailable(selected) && !undo.isRedoAvailable(selected)) {
                    "Formatting fixture has pre-existing editor undo history"
                }
                editor.caretModel.moveToOffset(input.indexOf("42") + 2)
            }
            check(Files.readString(root.resolve("project/r28_format.go")) == input)
            changes.add(edt { observe("beforeFormat") })
            screenshot("$activeCase-before", null)
            editorAction("ReformatCode", file, editor)
            await("native whole-file Go formatting", 30) { edt { editor.document.text == expected } }
            val formatted = edt { editor.document.text }
            changes.add(edt { observe("afterFormat") })
            screenshot("$activeCase-after", null)
            editorAction(IdeActions.ACTION_UNDO, file, editor)
            await("Undo restores exact unformatted document", 15) { edt { editor.document.text == input } }
            val undone = edt { editor.document.text }
            changes.add(edt { observe("afterUndo") })
            // Native formatting can be a standalone history step or transparent.
            // Neither mode may lose the user's actual edits.
            val freshBefore = edt { observe("beforeRedo") }
            changes.add(freshBefore)
            editorAction(IdeActions.ACTION_REDO, file, editor, requireHistoryAvailable = false)
            await("standalone formatting Redo result", 15) { edt {
                editor.document.text == formatted || editor.document.text == input
            } }
            val fresh = edt { observe("afterRedo") }
            changes.add(fresh)
            check(fresh["selected"] == true && fresh["focused"] == true)
            val freshRedoText = fresh["text"] as String
            check(freshRedoText == formatted || freshRedoText == input) {
                "Unexpected standalone formatting Redo: $fresh"
            }
            if (freshRedoText == formatted) {
                editorAction(IdeActions.ACTION_UNDO, file, editor)
                await("restore input for typing controls", 15) { edt { editor.document.text == input } }
            }

            // Mandatory in both branches: real typing must survive native history.
            val controlInput = input.replace("42", "142")
            val controlFormatted = expected.replace("42", "142")
            val controls = linkedMapOf<String, Any?>()
            fun control(phase: String): String {
                val state = edt { observe(phase) }
                changes.add(state)
                check(state["selected"] == true && state["focused"] == true)
                controls[phase] = state["text"]
                return state["text"] as String
            }
            edt {
                check(editor.document.text == input && editor.contentComponent.isFocusOwner)
                editor.selectionModel.removeSelection()
                editor.caretModel.moveToOffset(input.indexOf("42"))
            }
            try { robot.keyPress(java.awt.event.KeyEvent.VK_1) }
            finally { robot.keyRelease(java.awt.event.KeyEvent.VK_1) }
            robot.waitForIdle()
            await("real typed edit", 10) { edt { editor.document.text == controlInput } }
            check(control("controlTyped") == controlInput)
            editorAction(IdeActions.ACTION_UNDO, file, editor)
            await("Undo typed edit", 15) { edt { editor.document.text == input } }
            check(control("controlTypedUndo") == input)
            editorAction(IdeActions.ACTION_REDO, file, editor)
            await("Redo typed edit", 15) { edt { editor.document.text == controlInput } }
            check(control("controlTypedRedo") == controlInput)
            editorAction("ReformatCode", file, editor)
            await("format after real edit", 30) { edt { editor.document.text == controlFormatted } }
            check(control("controlFormat") == controlFormatted)
            editorAction(IdeActions.ACTION_UNDO, file, editor)
            await("Undo format after real edit", 15) { edt {
                editor.document.text == controlInput || editor.document.text == input
            } }
            val undoText = control("controlFormatUndo")
            val grouped = undoText == input
            check(grouped || undoText == controlInput)
            val beforeRedo = edt { observe("controlBeforeRedo") }
            changes.add(beforeRedo)
            val redoAvailable = beforeRedo["redoAvailable"] == true
            check(!grouped || redoAvailable) { "Grouped Undo must retain the user's edit in Redo history" }
            editorAction(IdeActions.ACTION_REDO, file, editor, requireHistoryAvailable = grouped || redoAvailable)
            await("Redo after format and real edit", 15) { edt {
                editor.document.text == controlFormatted || editor.document.text == controlInput
            } }
            val restored = control("controlFormatRedo")
            val afterRedo = edt { observe("controlAfterRedo") }
            changes.add(afterRedo)
            check(restored == controlFormatted || restored == controlInput) {
                "Redo must restore exact user text, with or without formatting"
            }
            if (restored != controlFormatted) {
                editorAction("ReformatCode", file, editor)
                await("reformat after typing Redo", 30) { edt { editor.document.text == controlFormatted } }
            }
            check(control("controlFinal") == controlFormatted)
            writeJson(traces.resolve("$activeCase-editor.json"), mapOf("runId" to runId,
                "action" to "ReformatCode", "before" to input, "after" to formatted, "undo" to undone,
                "redo" to freshRedoText, "freshBeforeRedo" to freshBefore, "freshAfterRedo" to fresh,
                "redoBehavior" to (if (restored == controlFormatted) "WITH_FORMATTING" else "WITHOUT_FORMATTING"),
                "controlBeforeRedo" to beforeRedo, "controlAfterRedo" to afterRedo, "controls" to controls))
        } finally {
            try {
                changes.add(edt { observe("final") })
                writeJson(traces.resolve("$activeCase-undo-diagnostic.json"), mapOf("runId" to runId, "events" to changes.toList()))
            } finally { edt { Disposer.dispose(scope) } }
        }
    }

    private fun editorImports(automatic: Boolean) {
        val old = edt { GoSettings.get("autoUnusedImports") }
        val name = if (automatic) "r28_auto_imports.go" else "r28_imports.go"
        try {
            edt {
                GoSettings.put("autoUnusedImports", automatic.toString())
                GoEditorDecorations.resetAutoImports(project)
            }
            withEditorFixture(name) { file, editor, original ->
                val input = original.replace("os.Args", "42")
                // The initial edit is a separate command. Its exact source must
                // survive the import-only Undo, including the still-unused import.
                editFixture(editor, original, input, "fmt.Sprint(42)")
                if (!automatic) editorAction("OptimizeImports", file, editor)
                await("${if (automatic) "automatic" else "explicit"} unused import removal", 30) { edt {
                    val text = editor.document.text
                    "\"os\"" !in text && "\"fmt\"" in text && text.substringAfter("\nfunc ") == input.substringAfter("\nfunc ")
                } }
                val optimized = edt { editor.document.text }
                screenshot("$activeCase-optimized", null)
                editorAction(IdeActions.ACTION_UNDO, file, editor)
                await("first Undo restores imports without undoing source edit", 15) { edt { editor.document.text == input } }
                val undone = edt { editor.document.text }
                screenshot("$activeCase-undo", null)
                writeJson(traces.resolve("$activeCase-editor.json"), mapOf("runId" to runId,
                    "action" to if (automatic) "automatic-unused-imports" else "OptimizeImports",
                    "before" to input, "after" to optimized, "undo" to undone))
            }
        } finally {
            edt {
                GoSettings.put("autoUnusedImports", old)
                GoEditorDecorations.resetAutoImports(project)
            }
        }
    }

    /** Observe actual installed inlays and gutter highlighters, not calls to
     * computeCodeVision or GoVisionQueries that would bypass native rendering.
     * CodeVisionListData is a pinned-SDK internal observation confined to CI. */
    private fun editorRelations() = withEditorFixture("r28_relations.go") { _, editor, text ->
        val checks = listOf(
            Triple("func r28Used", "openide.go.usages", "2 usages"),
            Triple("type R28Contract", "openide.go.implementations", "1 implementation"),
            Triple("type R28Implementation", "openide.go.implementations", "1 interface")
        )
        val observed = mutableListOf<Map<String, Any?>>()
        for ((anchor, provider, title) in checks) {
            val offset = text.indexOf(anchor) + anchor.indexOf(' ') + 1
            check(offset >= 5)
            val line = edt {
                editor.caretModel.moveToOffset(offset)
                editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
                editor.document.getLineNumber(offset)
            }
            var proof: Map<String, Any?>? = null
            await("published native Code Vision and gutter for $anchor", 60) { edt {
                val inlays = editor.inlayModel.getBlockElementsInRange(0, editor.document.textLength) +
                    editor.inlayModel.getAfterLineEndElementsInRange(0, editor.document.textLength)
                val lens = inlays.asSequence().filter { it.isValid && editor.document.getLineNumber(it.offset) == line }
                    .filter { it.bounds?.intersects(editor.scrollingModel.visibleArea) == true }
                    .mapNotNull { it.getUserData(CodeVisionListData.KEY) }
                    .flatMap { it.visibleLens.asSequence() }.filterIsInstance<ClickableTextCodeVisionEntry>()
                    .firstOrNull { it.providerId == provider && it.text == title } ?: return@edt false
                val gutter = if (provider == "openide.go.implementations") {
                    val expected = if (anchor == "type R28Contract") "Go implementations (1)" else "Implemented Go interfaces (1)"
                    editor.markupModel.allHighlighters.asSequence().filter { it.isValid && it.startOffset == offset }
                        .mapNotNull { it.gutterIconRenderer }.firstOrNull { it.tooltipText == expected && it.clickAction != null }
                        ?.tooltipText ?: return@edt false
                } else ""
                proof = mapOf("anchor" to anchor, "provider" to lens.providerId, "title" to lens.text, "gutter" to gutter,
                    "line" to line, "offset" to offset)
                true
            } }
            observed.add(requireNotNull(proof))
            screenshot("$activeCase-${observed.size}", null)
        }
        writeJson(traces.resolve("$activeCase-editor.json"), mapOf("runId" to runId, "observations" to observed))
    }

    /** Observe actual installed document/editor markup and the native lexer. A
     * server token response or a color-scheme descriptor alone is not rendering. */
    private fun editorSemanticColors() = withEditorFixture("r28_colors.go") { _, editor, text ->
        data class ColorProbe(val symbol: String, val kind: GoSemanticKind, val lexical: Boolean = false, val reference: Boolean = false)
        val probes = listOf(ColorProbe("r28ColorConstant", GoSemanticKind.CONSTANT),
            ColorProbe("r28ColorVariable", GoSemanticKind.VARIABLE),
            ColorProbe("12345", GoSemanticKind.NUMBER, true),
            ColorProbe("true", GoSemanticKind.PREDECLARED_CONSTANT, true),
            ColorProbe("false", GoSemanticKind.PREDECLARED_CONSTANT, true),
            ColorProbe("r28ColorConstant", GoSemanticKind.CONSTANT, reference = true),
            ColorProbe("r28ColorVariable", GoSemanticKind.VARIABLE, reference = true))
        check(GoSettings.enabled("semanticTokens")) { "Fresh fixture must enable semantic tokens" }
        val observations = mutableListOf<Map<String, Any?>>()
        for (probe in probes) {
            val start = if (probe.reference) text.lastIndexOf(probe.symbol) else text.indexOf(probe.symbol)
            val end = start + probe.symbol.length
            check(start >= 0)
            edt {
                editor.caretModel.moveToOffset(start)
                editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
            }
            var proof: Map<String, Any?>? = null
            await("installed Go color for ${probe.symbol}", 60) { edt {
                val key = GoColors.semantic.getValue(probe.kind)
                val scheme = requireNotNull(editor.colorsScheme.getAttributes(key))
                val actual = if (probe.lexical) {
                    val iterator = (editor as com.intellij.openapi.editor.ex.EditorEx).highlighter.createIterator(start)
                    if (iterator.atEnd() || iterator.start > start || iterator.end < end) return@edt false
                    iterator.textAttributes
                } else {
                    val model = com.intellij.openapi.editor.impl.DocumentMarkupModel.forDocument(editor.document, project, false)
                    val installed = editor.markupModel.allHighlighters.toList() + model?.allHighlighters.orEmpty().toList()
                    val highlighter = installed.firstOrNull { it.isValid && it.startOffset == start && it.endOffset == end && it.textAttributesKey == key }
                        ?: return@edt false
                    highlighter.getTextAttributes(editor.colorsScheme) ?: return@edt false
                }
                val foreground = actual.foregroundColor ?: return@edt false
                val expectedForeground = scheme.foregroundColor ?: return@edt false
                if (foreground != expectedForeground || actual.fontType != scheme.fontType) return@edt false
                check(actual.fontType and java.awt.Font.ITALIC == 0) { "Default Go ${probe.symbol} is italic" }
                proof = mapOf("symbol" to probe.symbol, "start" to start, "end" to end,
                    "key" to key.externalName, "source" to if (probe.lexical) "lexer" else "installed-markup",
                    "fontType" to actual.fontType, "foreground" to foreground.rgb, "schemeForeground" to expectedForeground.rgb)
                true
            } }
            observations.add(requireNotNull(proof))
        }
        screenshot("$activeCase-colors", null)
        writeJson(traces.resolve("$activeCase-editor.json"), mapOf("runId" to runId,
            "scheme" to edt { editor.colorsScheme.name }, "observations" to observations))
    }

    private fun editorPopups(editor: Editor): List<com.intellij.openapi.ui.popup.JBPopup> {
        val factory = com.intellij.openapi.ui.popup.JBPopupFactory.getInstance()
        // Popup implementations may associate the owner with a containing
        // component rather than the content pane. Never operate on pre-existing popups.
        val owners = listOfNotNull(editor.contentComponent, editor.component,
            SwingUtilities.getWindowAncestor(editor.contentComponent)).distinct()
        return owners.flatMap { factory.getChildPopups(it) }.distinct().filter { it.isVisible && !it.isDisposed }
    }

    /** Test the real modifier/mouse path and actual compact definition popup,
     * then observe dismissal and removal of the installed hyperlink. */
    private fun editorHover() = withEditorFixture("r28_hover.go") { file, editor, text ->
        observeModifierHover(editor, text, "r28HoverTarget", "r28HoverProbe", activeCase)
        val comment = "R29 documentation explains the returned value."
        val documented = text.replace("func r28HoverTarget", "// $comment\nfunc r28HoverTarget")
        editFixture(editor, text, documented, "r28HoverTarget")
        edt {
            editor.caretModel.moveToOffset(documented.lastIndexOf("r28HoverTarget") + 1)
            editor.contentComponent.requestFocusInWindow()
            FileDocumentManager.getInstance().saveDocument(editor.document)
        }
        prepareEditorFixtureSession("documentation")
        val existing = edt { editorPopups(editor).toSet() }
        try {
            editorAction("QuickJavaDoc", file, editor, physical = true)
            var rendered = ""
            await("native Quick Documentation body", 30) { edt {
                rendered = visibleHtmlPanes().map { it.document.getText(0, it.document.length) }
                    .firstOrNull { it.contains(comment) && it.contains("r28HoverTarget") }.orEmpty()
                rendered.isNotEmpty()
            } }
            screenshot("$activeCase-native-documentation", null)
            writeJson(traces.resolve("$activeCase-r29-documentation.json"), mapOf("runId" to runId, "rendered" to rendered))
        } finally {
            edt { editorPopups(editor).filter { it !in existing }.forEach { it.cancel() } }
        }
    }

    private fun visibleHtmlPanes(): List<JEditorPane> = Window.getWindows().filter { it.isShowing }
        .flatMap { find<JEditorPane>(it) { pane -> pane.document is javax.swing.text.html.HTMLDocument } }

    private fun escapeEditorHint() {
        try { robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE) }
        finally { robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE) }
        robot.waitForIdle()
    }

    private fun observeModifierHover(editor: Editor, text: String, symbol: String, probeAnchor: String,
                                     traceStem: String): Map<String, Any?> {
        val start = text.lastIndexOf(symbol)
        val end = start + symbol.length
        check(start > text.indexOf(symbol))
        val (keys, mask) = edt {
            val shortcut = com.intellij.openapi.keymap.KeymapManager.getInstance().activeKeymap.getShortcuts("GotoDeclaration")
                .filterIsInstance<com.intellij.openapi.actionSystem.MouseShortcut>()
                .firstOrNull { it.button == 1 && it.clickCount == 1 && goNavigationModifiers(it.modifiers) != 0 }
                ?: error("Fixture keymap has no modifier-click declaration shortcut")
            val mask = goNavigationModifiers(shortcut.modifiers)
            listOf(InputEvent.CTRL_DOWN_MASK to java.awt.event.KeyEvent.VK_CONTROL,
                InputEvent.META_DOWN_MASK to java.awt.event.KeyEvent.VK_META,
                InputEvent.SHIFT_DOWN_MASK to java.awt.event.KeyEvent.VK_SHIFT,
                InputEvent.ALT_DOWN_MASK to java.awt.event.KeyEvent.VK_ALT,
                InputEvent.ALT_GRAPH_DOWN_MASK to java.awt.event.KeyEvent.VK_ALT_GRAPH)
                .filter { mask and it.first != 0 }.map { it.second }.also { check(it.isNotEmpty()) } to mask
        }
        edt {
            editor.caretModel.moveToOffset(start + 1)
            editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
            editor.contentComponent.requestFocusInWindow()
        }
        val component = editor.contentComponent
        // The native top Code Vision inlays occupy editor rows. A correct
        // mouse event dispatched before their publication can be invalidated
        // when the declaration and call move under the stationary pointer.
        val usageAnchors = listOf(text.indexOf(symbol) to "1 usage",
            text.indexOf(probeAnchor) to "0 usages")
        val expectedLenses = usageAnchors.map { it.second }
        fun installedUsageLenses(): List<String> {
            val inlays = editor.inlayModel.getBlockElementsInRange(0, editor.document.textLength) +
                editor.inlayModel.getAfterLineEndElementsInRange(0, editor.document.textLength)
            return usageAnchors.mapNotNull { (offset, title) ->
                val line = editor.document.getLineNumber(offset)
                inlays.asSequence().filter { it.isValid && editor.document.getLineNumber(it.offset) == line }
                    .filter { it.bounds?.intersects(editor.scrollingModel.visibleArea) == true }
                    .mapNotNull { it.getUserData(CodeVisionListData.KEY) }
                    .flatMap { it.visibleLens.asSequence() }.filterIsInstance<ClickableTextCodeVisionEntry>()
                    .firstOrNull { it.providerId == "openide.go.usages" && it.text == title }?.text
            }
        }
        // All coordinates are editor/Swing user coordinates; never multiply
        // them by the requested UI scale. Verify the actual hit and recipient.
        fun anchor(): java.awt.Point? {
            if (editor.isDisposed || !component.isFocusOwner) return null
            val window = SwingUtilities.getWindowAncestor(component) ?: return null
            if (!window.isActive) return null
            val p = editor.offsetToXY(start + 1)
            val next = editor.offsetToXY(start + 2)
            p.translate(maxOf(1, (next.x - p.x) / 2), editor.lineHeight / 2)
            if (!editor.scrollingModel.visibleArea.contains(p) ||
                !GoAcceptanceGeometry.hitTarget(window, component, p)) return null
            SwingUtilities.convertPointToScreen(p, component)
            return p
        }
        val existing = edt { editorPopups(editor).toSet() }
        fun underlines() = editor.markupModel.allHighlighters.filter { it.isValid && it.startOffset == start && it.endOffset == end &&
            it.layer == com.intellij.openapi.editor.markup.HighlighterLayer.LAST &&
            it.getTextAttributes(editor.colorsScheme) == editor.colorsScheme.getAttributes(com.intellij.openapi.editor.colors.EditorColors.REFERENCE_HYPERLINK_COLOR) }
        fun definitions() = editorPopups(editor).filter { it !in existing }.flatMap { find<JTextArea>(it.content) { area ->
            area.text.contains("func $symbol() int")
        } }.distinct()
        var shown: Map<String, Any?>? = null
        val events = mutableListOf<Map<String, Any?>>()
        var received = false
        var sawUnderline = false
        var sawDefinition = false
        var point: java.awt.Point? = null
        var lensesBeforeHover = emptyList<String>()
        var last: Map<String, Any?> = emptyMap()
        fun record(event: Map<String, Any?>) {
            if (events.size < 128) events.add(event + ("nanoTime" to System.nanoTime()))
        }
        val motion = object : com.intellij.openapi.editor.event.EditorMouseMotionListener {
            override fun mouseMoved(e: com.intellij.openapi.editor.event.EditorMouseEvent) {
                val m = e.mouseEvent
                val correct = e.area == com.intellij.openapi.editor.event.EditorMouseEventArea.EDITING_AREA &&
                    e.isOverText && e.collapsedFoldRegion == null && e.inlay == null &&
                    e.offset in start until end && goNavigationModifiers(m.modifiersEx) == mask
                if (correct) received = true
                record(mapOf("event" to "move", "offset" to e.offset, "area" to e.area.toString(),
                    "overText" to e.isOverText, "inlay" to (e.inlay != null), "folded" to (e.collapsedFoldRegion != null),
                    "modifiers" to m.modifiersEx, "screen" to listOf(m.xOnScreen, m.yOnScreen), "targetHit" to correct))
            }
        }
        val focus = object : java.awt.event.FocusAdapter() {
            override fun focusLost(e: java.awt.event.FocusEvent) { record(mapOf("event" to "focusLost")) }
            override fun focusGained(e: java.awt.event.FocusEvent) { record(mapOf("event" to "focusGained")) }
        }
        val scroll = com.intellij.openapi.editor.event.VisibleAreaListener {
            val r = editor.scrollingModel.visibleArea
            record(mapOf("event" to "visibleArea", "bounds" to listOf(r.x, r.y, r.width, r.height)))
        }
        fun observe(): Map<String, Any?> {
            val links = underlines()
            val popups = definitions()
            if (links.isNotEmpty()) sawUnderline = true
            if (popups.isNotEmpty()) sawDefinition = true
            return mapOf("focus" to component.isFocusOwner, "anchor" to anchor()?.let { listOf(it.x, it.y) },
                "pointer" to java.awt.MouseInfo.getPointerInfo()?.location?.let { listOf(it.x, it.y) },
                "targetReceived" to received, "underlineCount" to links.size,
                "visibleUsageLenses" to installedUsageLenses(),
                "definitions" to popups.map { it.text })
        }
        fun diagnostic() = edt {
            mapOf("runId" to runId, "target" to point?.let { listOf(it.x, it.y) }, "keys" to keys,
                "expectedModifiers" to mask, "start" to start, "end" to end, "received" to received,
                "sawUnderline" to sawUnderline, "sawDefinition" to sawDefinition,
                "lastWhileHeld" to last, "usageLensesBeforeHover" to lensesBeforeHover, "events" to events.toList())
        }
        edt {
            editor.addEditorMouseMotionListener(motion)
            component.addFocusListener(focus)
            editor.scrollingModel.addVisibleAreaListener(scroll)
        }
        try {
            try {
                // Wait for real installed decorations, as in I15, rather
                // than a guessed delay or disabling Code Vision in this case.
                await("published native Code Vision in hover fixture", 60) { edt {
                    installedUsageLenses() == expectedLenses
                } }
                var previous: java.awt.Point? = null
                await("stable visible focused hover anchor", 10) { edt {
                    val current = anchor()
                    val stable = current != null && current == previous && installedUsageLenses() == expectedLenses
                    previous = current
                    stable
                } }
                // Park without modifiers and flush the real move before
                // pressing the key. Revalidate after layout/pointer changes.
                await("parked pointer and stable hover anchor", 10) {
                    val candidate = edt { anchor()?.let { it to java.awt.Point(it.x, it.y + editor.lineHeight) } }
                        ?: return@await false
                    robot.mouseMove(candidate.second.x, candidate.second.y)
                    robot.waitForIdle()
                    val stable = edt { anchor() == candidate.first &&
                        java.awt.MouseInfo.getPointerInfo()?.location == candidate.second && installedUsageLenses() == expectedLenses }
                    if (stable) point = candidate.first
                    stable
                }
                val aimed = requireNotNull(point)
                keys.forEach { robot.keyPress(it) }
                robot.waitForIdle()
                edt {
                    lensesBeforeHover = installedUsageLenses()
                    check(anchor() == aimed && lensesBeforeHover == expectedLenses) {
                        "Hover anchor or native Code Vision changed after modifier press"
                    }
                }
                robot.mouseMove(aimed.x, aimed.y)
                robot.waitForIdle()
                await("Ctrl-hover native underline and definition", 30) { edt {
                    last = observe()
                    if (!received || anchor() != aimed ||
                        java.awt.MouseInfo.getPointerInfo()?.location != aimed ||
                        installedUsageLenses() != expectedLenses) return@edt false
                    val popup = definitions().singleOrNull() ?: return@edt false
                    val highlighter = underlines().firstOrNull() ?: return@edt false
                    shown = mapOf("start" to highlighter.startOffset, "end" to highlighter.endOffset, "signature" to popup.text)
                    true
                } }
                screenshot("$traceStem-hover", null)
            } catch (failure: Throwable) {
                // Capture BEFORE modifier release and fixture cleanup: the
                // generic case-level screenshot sees the reopened main.go.
                runCatching { edt { last = observe() } }.onFailure { failure.addSuppressed(it) }
                runCatching { screenshot("$traceStem-while-active-failure", null) }.onFailure { failure.addSuppressed(it) }
                throw failure
            } finally {
                keys.asReversed().forEach { robot.keyRelease(it) }
            }
            await("modifier release clears definition and hyperlink", 15) { edt { underlines().isEmpty() && definitions().isEmpty() } }
            val remaining = edt { mapOf("remainingHyperlinks" to underlines().size, "remainingDefinitions" to definitions().size) }
            screenshot("$traceStem-dismissed", null)
            val proof = requireNotNull(shown) + remaining + mapOf("keys" to keys, "usageLensesBeforeHover" to lensesBeforeHover)
            writeJson(traces.resolve("$traceStem-editor.json"), proof + ("runId" to runId))
            return proof
        } finally {
            try {
                writeJson(traces.resolve("$traceStem-input-diagnostic.json"), diagnostic())
            } finally {
                edt {
                    editor.removeEditorMouseMotionListener(motion)
                    component.removeFocusListener(focus)
                    editor.scrollingModel.removeVisibleAreaListener(scroll)
                    editorPopups(editor).filter { it !in existing }.forEach { it.cancel() }
                }
            }
        }
    }

    /** Unimported standard-library member completion; the native insertion must
     * apply the additional import edit, not just insert the selected identifier. */
    private fun editorImportCompletion() = withEditorFixture("r28_import_completion.go") { file, editor, original ->
        val prefix = "http.StatusTe"
        val input = original.replace("return 0", "return $prefix")
        val completed = input.replace(prefix, "http.StatusTeapot")
        val expected = setOf(completed.replace("package main\n", "package main\n\nimport \"net/http\"\n"),
            completed.replace("package main\n", "package main\n\nimport (\n\t\"net/http\"\n)\n"))
        editFixture(editor, original, input, prefix)
        editorAction("CodeCompletion", file, editor)
        var items = emptyList<String>()
        await("native unimported http member completion", 45) { edt {
            val lookup = LookupManager.getActiveLookup(editor) ?: return@edt false
            items = lookup.items.map { it.lookupString }
            lookup.isCompletion && lookup.component.isShowing && items.containsAll(listOf("StatusTeapot", "StatusTemporaryRedirect"))
        } }
        edt {
            val lookup = LookupManager.getActiveLookup(editor) as LookupEx
            val item = lookup.items.first { it.lookupString == "StatusTeapot" }
            lookup.setCurrentItem(item)
            check(lookup.currentItem === item)
        }
        screenshot("$activeCase-lookup", null)
        try { robot.keyPress(java.awt.event.KeyEvent.VK_ENTER) }
        finally { robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER) }
        await("completion inserted member and net/http import", 30) { edt {
            LookupManager.getActiveLookup(editor) == null && editor.document.text in expected
        } }
        screenshot("$activeCase-inserted", null)
        writeJson(traces.resolve("$activeCase-editor.json"), mapOf("runId" to runId, "action" to "CodeCompletion",
            "items" to items, "before" to input, "after" to edt { editor.document.text }))
    }

    /** No direct server hint request and no renderer mutation. Observe native
     * inline elements after editing one call, then all calls, then restoring. */
    private fun editorInlayLifecycle() = withEditorFixture("r28_hints.go") { file, editor, original ->
        check(GoSettings.hintEnabled("parameterNames")) { "Fresh fixture must enable parameter hints" }
        val first = "r28HintPair(17, 29)"
        val second = "r28HintPair(31, 43)"
        val reduced = original.replace(first, "0")
        val empty = reduced.replace(second, "0")
        fun offsets(text: String, vararg values: String): List<Int> = values.map { text.indexOf(it).also { i -> check(i >= 0) } }.sorted()
        fun current(): List<Int> = editor.inlayModel.getInlineElementsInRange(0, editor.document.textLength)
            .filter { it.isValid && it.getUserData(CodeVisionListData.KEY) == null }.map { it.offset }.sorted()
        val phases = mutableListOf<Map<String, Any?>>()
        fun observe(name: String, text: String, expected: List<Int>) {
            await("native parameter hints $name", 45) { edt { editor.document.text == text && current() == expected } }
            val proof = edt { mapOf("phase" to name, "source" to editor.document.text, "offsets" to current()) }
            phases.add(proof)
            screenshot("$activeCase-$name", null)
        }
        observe("initial", original, offsets(original, "17", "29", "31", "43"))
        editFixture(editor, original, reduced, "return 0")
        observe("one-removed", reduced, offsets(reduced, "31", "43"))
        editFixture(editor, reduced, empty, "return 0")
        observe("all-removed", empty, emptyList())
        editFixture(editor, empty, original, first)
        observe("restored", original, offsets(original, "17", "29", "31", "43"))
        writeJson(traces.resolve("$activeCase-editor.json"), mapOf("runId" to runId, "phases" to phases))
        val signatures = mutableListOf<Map<String, String>>()
        try {
            for ((argument, name) in listOf("17" to "left", "29" to "right")) {
                edt {
                    editor.caretModel.moveToOffset(original.indexOf(argument) + 1)
                    editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
                    editor.contentComponent.requestFocusInWindow()
                }
                editorAction("ParameterInfo", file, editor, physical = true)
                var rendered = ""
                await("native Parameter Info active $name", 30) { edt {
                    rendered = visibleHtmlPanes().firstNotNullOfOrNull { pane ->
                        val document = pane.document as javax.swing.text.html.HTMLDocument
                        val value = document.getText(0, document.length)
                        val start = value.indexOf(name)
                        val inactive = value.indexOf(if (name == "left") "right" else "left")
                        value.takeIf { start >= 0 && inactive >= 0 &&
                            javax.swing.text.StyleConstants.isBold(document.getCharacterElement(start).attributes) &&
                            !javax.swing.text.StyleConstants.isBold(document.getCharacterElement(inactive).attributes) }
                    }.orEmpty()
                    rendered.isNotEmpty()
                } }
                signatures.add(mapOf("active" to name, "rendered" to rendered))
                screenshot("$activeCase-native-parameter-$name", null)
                escapeEditorHint()
            }
        } finally { escapeEditorHint() }
        writeJson(traces.resolve("$activeCase-r29-signature.json"), mapOf("runId" to runId, "parameters" to signatures))
    }

    /** Invoke only the click handler of a currently installed native lens or
     * gutter renderer. This verifies handler -> chooser -> guarded navigation,
     * not the platform's pixel-level click dispatch. */
    private fun editorRelationNavigation() = withEditorFixture("r28_relations.go") { file, editor, text ->
        val observed = mutableListOf<Map<String, Any?>>()
        fun navigate(label: String, source: String, title: String, targets: List<Int>, targetLength: Int, lens: Boolean) {
            val offset = text.indexOf(source) + source.indexOf(' ') + 1
            check(offset >= 5 && targets.all { it >= 0 })
            val line = edt {
                editor.caretModel.moveToOffset(offset)
                editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
                editor.contentComponent.requestFocusInWindow()
                editor.document.getLineNumber(offset)
            }
            await("editor focus before $label", 10) { edt { editor.contentComponent.isFocusOwner } }
            val existing = edt { editorPopups(editor).toSet() }
            var dispatched = false
            try {
                await("installed navigation control $label", 60) { edt {
                    check(!dispatched)
                    if (lens) {
                        val inlays = editor.inlayModel.getBlockElementsInRange(0, editor.document.textLength) +
                            editor.inlayModel.getAfterLineEndElementsInRange(0, editor.document.textLength)
                        val entry = inlays.asSequence().filter { it.isValid && editor.document.getLineNumber(it.offset) == line &&
                            it.bounds?.intersects(editor.scrollingModel.visibleArea) == true }
                            .mapNotNull { it.getUserData(CodeVisionListData.KEY) }.flatMap { it.visibleLens.asSequence() }
                            .filterIsInstance<ClickableTextCodeVisionEntry>().firstOrNull { it.providerId == "openide.go.usages" && it.text == title }
                            ?: return@edt false
                        dispatched = true
                        entry.onClick(editor)
                    } else {
                        val marker = editor.markupModel.allHighlighters.asSequence().filter { it.isValid && it.startOffset == offset }
                            .mapNotNull { it.gutterIconRenderer }.firstOrNull { it.tooltipText == title } ?: return@edt false
                        val action = marker.clickAction ?: return@edt false
                        val context = DataManager.getInstance().getDataContext(editor.contentComponent)
                        check(context.getData(CommonDataKeys.EDITOR) === editor && context.getData(CommonDataKeys.VIRTUAL_FILE) == file)
                        dispatched = true
                        action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
                    }
                    true
                } }
                check(dispatched)
                var chooser: JList<*>? = null
                await("visible native target chooser $label", 15) { edt {
                    chooser = editorPopups(editor).filter { it !in existing }.flatMap { find<JList<*>>(it.content) { list ->
                        list.model.size == targets.size
                    } }.singleOrNull()
                    chooser != null
                } }
                val list = requireNotNull(chooser)
                val rowCount = edt { list.model.size }
                edt { list.selectedIndex = 0; list.requestFocusInWindow() }
                await("native chooser focus $label", 10) { edt { list.isShowing && list.isFocusOwner && list.selectedIndex == 0 } }
                screenshot("$activeCase-$label-chooser", null)
                try { robot.keyPress(java.awt.event.KeyEvent.VK_ENTER) }
                finally { robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER) }
                await("native target navigation $label", 30) { edt {
                    val manager = FileEditorManager.getInstance(project)
                    !list.isShowing && manager.selectedTextEditor === editor && manager.selectedFiles.contains(file) &&
                        targets.any { editor.caretModel.offset in it until it + targetLength }
                } }
                observed.add(mapOf("kind" to label, "sourceOffset" to offset, "rows" to rowCount,
                    "actualOffset" to edt { editor.caretModel.offset }, "file" to file.name))
                screenshot("$activeCase-$label-target", null)
            } finally {
                edt { editorPopups(editor).filter { it !in existing }.forEach { it.cancel() } }
                await("target chooser closed $label", 10) { edt { editorPopups(editor).all { it in existing } } }
            }
        }
        val call = text.indexOf("return r28Used()") + "return ".length
        val otherCall = text.lastIndexOf("r28Used()")
        navigate("usages", "func r28Used", "2 usages", listOf(call, otherCall), "r28Used".length, true)
        navigate("forward", "type R28Contract", "Go implementations (1)",
            listOf(text.indexOf("type R28Implementation") + "type ".length), "R28Implementation".length, false)
        navigate("reverse", "type R28Implementation", "Implemented Go interfaces (1)",
            listOf(text.indexOf("type R28Contract") + "type ".length), "R28Contract".length, false)
        writeJson(traces.resolve("$activeCase-editor.json"), mapOf("runId" to runId, "observations" to observed))
    }

    /** Both references share a line; selecting each native row must navigate to its own column. */
    private fun sameLineUsages() = withEditorFixture("r28_relations.go") { file, editor, text ->
        val declaration = text.indexOf("func r28Used") + 5
        val first = text.indexOf("return r28Used()") + 7
        val targets = listOf(first, text.lastIndexOf("r28Used()"))
        val rows = mutableListOf<Map<String, Any>>()
        for (target in targets) {
            val line = edt {
                editor.caretModel.moveToOffset(declaration)
                editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
                editor.contentComponent.requestFocusInWindow()
                editor.document.getLineNumber(declaration)
            }
            await("usage source focus", 10) { edt { editor.contentComponent.isFocusOwner } }
            val existing = edt { editorPopups(editor).toSet() }
            try {
                await("installed two-usages lens", 60) { edt {
                    val entry = (editor.inlayModel.getBlockElementsInRange(0, editor.document.textLength) +
                        editor.inlayModel.getAfterLineEndElementsInRange(0, editor.document.textLength))
                        .asSequence().filter { it.isValid && editor.document.getLineNumber(it.offset) == line &&
                            it.bounds?.intersects(editor.scrollingModel.visibleArea) == true }
                        .mapNotNull { it.getUserData(CodeVisionListData.KEY) }.flatMap { it.visibleLens.asSequence() }
                        .filterIsInstance<ClickableTextCodeVisionEntry>()
                        .firstOrNull { it.providerId == "openide.go.usages" && it.text == "2 usages" } ?: return@edt false
                    entry.onClick(editor); true
                } }
                var chooser: JList<*>? = null
                await("native two-row usage chooser", 15) { edt {
                    chooser = editorPopups(editor).filter { it !in existing }.flatMap { find<JList<*>>(it.content) { l -> l.model.size == 2 } }.singleOrNull()
                    chooser != null
                } }
                val list = requireNotNull(chooser)
                val expected = edt { targets.map { pos ->
                    val row = editor.document.getLineNumber(pos)
                    "r28_relations.go:${row + 1}:${pos - editor.document.getLineStartOffset(row) + 1}"
                } }
                val labels = edt {
                    @Suppress("UNCHECKED_CAST")
                    val typed = list as JList<Any>
                    (0 until typed.model.size).map { i ->
                        val component = typed.cellRenderer.getListCellRendererComponent(typed, typed.model.getElementAt(i), i, false, false)
                        check(component is com.intellij.ui.SimpleColoredComponent)
                        component.getCharSequence(true).toString()
                    }
                }
                check(labels.distinct().size == 2 && expected.all { label -> labels.count { it.contains(label) } == 1 }) { "Wrong rendered usage labels: $labels" }
                val selected = labels.indexOfFirst { it.contains(expected[targets.indexOf(target)]) }
                edt { list.selectedIndex = selected; list.requestFocusInWindow() }
                await("selected native usage row", 10) { edt { list.isShowing && list.isFocusOwner && list.selectedIndex == selected } }
                val phase = "row-${targets.indexOf(target)}"
                screenshot("$activeCase-$phase-chooser", null)
                try { robot.keyPress(java.awt.event.KeyEvent.VK_ENTER) }
                finally { robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER) }
                await("exact usage column", 30) { edt {
                    !list.isShowing && FileEditorManager.getInstance(project).selectedTextEditor === editor &&
                        FileDocumentManager.getInstance().getFile(editor.document) == file && editor.caretModel.offset == target
                } }
                rows.add(mapOf("labels" to labels, "selected" to selected, "caret" to edt { editor.caretModel.offset }))
                screenshot("$activeCase-$phase-target", null)
            } finally {
                edt { editorPopups(editor).filter { it !in existing }.forEach { it.cancel() } }
                await("usage chooser closed", 10) { edt { editorPopups(editor).all { it in existing } } }
            }
        }
        writeJson(traces.resolve("$activeCase-h16.json"), mapOf("runId" to runId, "rows" to rows))
        fun selectDeclaration() = edt {
            editor.caretModel.moveToOffset(declaration + 1)
            editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
            editor.contentComponent.requestFocusInWindow()
        }
        selectDeclaration()
        val cancelled = edt {
            val context = DataManager.getInstance().getDataContext(editor.contentComponent)
            val action = requireNotNull(ActionManager.getInstance().getAction("GotoDeclaration"))
            check(context.getData(CommonDataKeys.EDITOR) === editor && context.getData(CommonDataKeys.VIRTUAL_FILE) == file)
            val prior = editor.getUserData(goDeclarationRequestKey)
            action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
            val request = requireNotNull(editor.getUserData(goDeclarationRequestKey))
            check(request !== prior)
            // Change the actual editor caret before onSuccess can publish on EDT.
            editor.caretModel.moveToOffset(0)
            check(!request.current && editor.getUserData(goDeclarationRequestKey) == null)
            request
        }
        val cancelDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        do {
            check(edt { !cancelled.current && editor.caretModel.offset == 0 &&
                FileEditorManager.getInstance(project).selectedTextEditor === editor && editorPopups(editor).none { it.isVisible } })
            Thread.sleep(100)
        } while (System.nanoTime() < cancelDeadline)
        writeJson(traces.resolve("$activeCase-navigation-cancellation.json"), mapOf("runId" to runId,
            "cancelledByCaret" to !cancelled.current, "lateNavigation" to false))
        selectDeclaration()
        editorAction("ShowUsages", file, editor)
        try {
            await("native Show Usages result table", 30) { edt {
                Window.getWindows().filter { it.isShowing }.flatMap { find<JTable>(it) { t -> t.rowCount > 0 } }
                    .any { table -> (0 until table.rowCount).any { row ->
                        (0 until table.columnCount).any { col ->
                            val value = table.getValueAt(row, col)
                            val renderer = table.getCellRenderer(row, col).getTableCellRendererComponent(table, value, false, false, row, col)
                            val label = GoAcceptanceGeometry.descendants(renderer).mapNotNull { component ->
                                when (component) {
                                    is com.intellij.ui.SimpleColoredComponent -> component.getCharSequence(true).toString()
                                    is JLabel -> component.text
                                    else -> null
                                }
                            }.joinToString(" ")
                            label.contains("r28Used") || value.toString().contains("r28Used")
                        }
                    } }
            } }
            screenshot("$activeCase-native-show-usages", null)
        } finally { escapeEditorHint() }
        selectDeclaration()
        val toolWindow = com.intellij.openapi.wm.ToolWindowManager.getInstance(project)
        fun nativeUsageView(): com.intellij.usages.UsageView? {
            val content = toolWindow.getToolWindow("Find")?.contentManager?.selectedContent?.component ?: return null
            return (listOf(content) + GoAcceptanceGeometry.descendants(content).filterIsInstance<JTree>().toList())
                .firstNotNullOfOrNull { DataManager.getInstance().getDataContext(it).getData(com.intellij.usages.UsageView.USAGE_VIEW_KEY) }
        }
        val previous = edt { nativeUsageView() }
        var selected: com.intellij.usages.UsageView? = null
        var offsets = emptyList<Int>()
        try {
            editorAction("FindUsages", file, editor)
            await("native Find Usages with both same-line ranges", 45) { edt {
                val view = nativeUsageView() ?: return@edt false
                if (view === previous || view.isSearchInProgress || !view.component.isShowing) return@edt false
                selected = view
                offsets = view.usages.filterIsInstance<com.intellij.usages.UsageInfoAdapter>()
                    .flatMap { it.mergedInfos.asList() }.filter { it.virtualFile == file }
                    .map { it.navigationOffset }.distinct().sorted()
                offsets.containsAll(targets)
            } }
            screenshot("$activeCase-native-find-usages", null)
            val view = requireNotNull(selected)
            val usage = edt { view.usages.filterIsInstance<com.intellij.usages.UsageInfoAdapter>().first {
                it.mergedInfos.asList().any { info -> info.virtualFile == file && info.navigationOffset in targets }
            } }
            edt { view.excludeUsages(arrayOf<com.intellij.usages.Usage>(usage)) }
            await("native excluded usage", 10) { edt { usage in view.excludedUsages } }
            screenshot("$activeCase-native-usage-excluded", null)
            edt { view.includeUsages(arrayOf<com.intellij.usages.Usage>(usage)) }
            await("native included usage", 10) { edt { usage !in view.excludedUsages } }
            check(edt {
                view.usages.filterIsInstance<com.intellij.usages.UsageInfoAdapter>().flatMap { it.mergedInfos.asList() }
                    .filter { it.virtualFile == file }.map { it.navigationOffset }.containsAll(targets)
            })
            // The native tree groups usages by file. Record actual displayed
            // paths rather than inferring grouping from the flat Usage set.
            var groupedPaths = emptyList<List<String>>()
            await("native grouped usage tree", 15) { edt {
                val tree = find<JTree>(view.component) { it.isShowing && it.accessibleContext.accessibleName == "Usages" }.singleOrNull()
                    ?: return@edt false
                groupedPaths = (0 until tree.rowCount).mapNotNull { row -> tree.getPathForRow(row)?.path?.map { it.toString() } }
                groupedPaths.any { path -> path.size >= 3 && path.dropLast(1).any { it.contains(file.name) } }
            } }
            val changed = text + "\nfunc r29ThirdUse() int { return r28Used() }\n"
            val third = changed.lastIndexOf("r28Used()")
            var rerunOffsets = emptyList<Int>()
            try {
                editFixture(editor, text, changed, "func r28Used")
                edt { FileDocumentManager.getInstance().saveDocument(editor.document) }
                prepareEditorFixtureSession("usages-rerun")
                // Observe the existing semantic lens before clicking Rerun:
                // the LSP change has reached the server, not just the editor.
                await("three current usages before native rerun", 60) { edt {
                    val line = editor.document.getLineNumber(declaration)
                    (editor.inlayModel.getBlockElementsInRange(0, editor.document.textLength) +
                        editor.inlayModel.getAfterLineEndElementsInRange(0, editor.document.textLength))
                        .filter { it.isValid && editor.document.getLineNumber(it.offset) == line }
                        .mapNotNull { it.getUserData(CodeVisionListData.KEY) }
                        .any { data -> data.visibleLens.filterIsInstance<ClickableTextCodeVisionEntry>()
                            .any { it.providerId == "openide.go.usages" && it.text == "3 usages" } }
                } }
                val am = ActionManager.getInstance()
                fun rerunButton() = find<com.intellij.openapi.actionSystem.impl.ActionButton>(view.component) {
                    it.isShowing && it.isEnabled && am.getId(it.action) == "UsageView.Rerun"
                }.singleOrNull()
                await("enabled native Rerun Search toolbar action", 15) { edt { rerunButton() != null } }
                screenshot("$activeCase-native-rerun-before", null)
                clickComponent(edt { requireNotNull(rerunButton()) })
                await("native rerun contains the newly added reference", 45) { edt {
                    val current = nativeUsageView() ?: return@edt false
                    if (current === previous || current.isSearchInProgress || !current.component.isShowing) return@edt false
                    rerunOffsets = current.usages.filterIsInstance<com.intellij.usages.UsageInfoAdapter>()
                        .flatMap { it.mergedInfos.asList() }.filter { it.virtualFile == file }
                        .map { it.navigationOffset }.distinct().sorted()
                    rerunOffsets.containsAll(targets + third)
                } }
                screenshot("$activeCase-native-rerun-after", null)
            } catch (failure: Throwable) {
                runCatching { screenshot("$activeCase-native-rerun-failure", null) }
                runCatching { writeJson(traces.resolve("$activeCase-native-rerun-failure.json"),
                    mapOf("runId" to runId, "before" to offsets, "after" to rerunOffsets, "expectedNewOffset" to third)) }
                throw failure
            } finally {
                edt { nativeUsageView()?.takeIf { it !== previous && it !== view }?.close() }
                if (edt { editor.document.text == changed }) {
                    editFixture(editor, changed, text, "func r28Used")
                    edt { FileDocumentManager.getInstance().saveDocument(editor.document) }
                    prepareEditorFixtureSession("usages-rerun-restored")
                }
            }
            writeJson(traces.resolve("$activeCase-r29-usages.json"), mapOf("runId" to runId, "nativeOffsets" to offsets,
                "excludeInclude" to true, "groupedPaths" to groupedPaths, "rerunOffsets" to rerunOffsets, "newReference" to third))
        } finally { edt { (selected ?: nativeUsageView()?.takeIf { it !== previous })?.close() } }
        // The global adapters must leave other actual file types alone, even
        // if a user explicitly associates a .go filename with another language.
        // PlainText is a TextMate fallback, not an effective override of a known grammar.
        val typeManager = com.intellij.openapi.fileTypes.FileTypeManager.getInstance()
        val plainType = com.intellij.openapi.fileTypes.PlainTextFileType.INSTANCE
        val jsonType = typeManager.getFileTypeByExtension("json")
        check(jsonType.name == "JSON") { "Native JSON file type is required: ${jsonType.name}" }
        val foreignEvidence = mutableListOf<Map<String, Any?>>()
        for ((filename, content) in listOf("r29_foreign.txt" to "plain text",
            "r29_foreign.json" to """{"foreign": true}""",
            "r29_foreign_association.go" to """{"foreign": true}""")) {
            val foreignPath = root.resolve("project").resolve(filename)
            val custom = filename.endsWith(".go")
            val matcher = com.intellij.openapi.fileTypes.ExactFileNameMatcher(filename)
            check(!Files.exists(foreignPath))
            Files.writeString(foreignPath, content)
            var foreign: VirtualFile? = null
            val originalType = if (custom) edt { typeManager.getFileTypeByFileName(filename) } else null
            var associated = false
            try {
                if (custom) edt {
                    check(originalType !== jsonType) { "Fixture already associated with JSON: $filename" }
                    com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                        typeManager.associate(jsonType, matcher)
                        associated = true
                    }
                    check(typeManager.getFileTypeByFileName(filename) === jsonType) {
                        "Explicit association was not registered for $filename"
                    }
                }
                foreign = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(foreignPath)).also {
                    OpenFileDescriptor(project, it).navigate(true)
                } }
                val foreignFile = requireNotNull(foreign)
                await("foreign editor selected $filename", 15) { edt {
                    FileEditorManager.getInstance(project).selectedTextEditor?.let { FileDocumentManager.getInstance().getFile(it.document) } == foreignFile
                } }
                val other = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor).also {
                    val expectedType = if (filename.endsWith(".txt")) plainType else jsonType
                    val actualType = foreignFile.fileType
                    check(actualType === expectedType) {
                        "$filename: actual=${actualType.name}, expected=${expectedType.name}, " +
                            "registered=${typeManager.getFileTypeByFileName(filename).name}"
                    }
                    check(!isGoFile(foreignFile) && !isGoTextMateSource(foreignFile)) {
                        "Go adapter accepted foreign file $filename (${actualType.name})"
                    }
                    it.caretModel.moveToOffset(it.document.textLength); it.contentComponent.requestFocusInWindow()
                } }
                await("foreign editor focus $filename", 10) { edt { other.contentComponent.isFocusOwner } }
                edt {
                    check(other.document.text == content && other.caretModel.offset == content.length)
                    check(!other.isDisposed && FileDocumentManager.getInstance().getFile(other.document) == foreignFile)
                }
                try {
                    try { robot.keyPress(java.awt.event.KeyEvent.VK_ENTER) }
                    finally { robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER) }
                    robot.waitForIdle()
                    await("native Enter in foreign editor $filename", 10) { edt { other.document.text == "$content\n" } }
                } catch (failure: Throwable) {
                    runCatching {
                        writeJson(traces.resolve("$activeCase-foreign-enter-failure.json"), edt {
                            mapOf("runId" to runId, "file" to filename, "type" to foreignFile.fileType.name,
                                "expected" to "$content\n", "actual" to other.document.text,
                                "caret" to other.caretModel.offset, "focus" to other.contentComponent.isFocusOwner)
                        })
                        screenshot("$activeCase-foreign-enter-failure", null)
                    }
                    throw failure
                }
                edt {
                    check(LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                        .none { it.descriptor.isSupportedFile(foreignFile) })
                    check(GoEditorDecorations.runSelection(other, other.caretModel.offset) == null)
                    for (id in listOf("OpenIDETools.GoRunPackage", "OpenIDETools.GoTestPackage",
                        "OpenIDETools.GoDependencyVersions", "OpenIDETools.GoModTidy")) {
                        val action = requireNotNull(ActionManager.getInstance().getAction(id))
                        val context = DataManager.getInstance().getDataContext(other.contentComponent)
                        val event = AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
                        action.update(event)
                        check(!event.presentation.isEnabled || !event.presentation.isVisible) { "$id accepted foreign editor $filename" }
                    }
                    check(other.inlayModel.getBlockElementsInRange(0, other.document.textLength).none {
                        it.getUserData(CodeVisionListData.KEY)?.visibleLens?.any { entry -> entry.providerId.startsWith("openide.go.") } == true
                    })
                    check(other.markupModel.allHighlighters.none { it.isValid && it.gutterIconRenderer?.tooltipText?.startsWith("Run ") == true })
                }
                foreignEvidence.add(mapOf("file" to filename, "type" to edt { foreignFile.fileType.name }, "nativeEnter" to true, "goDecorations" to false))
                screenshot("$activeCase-foreign-${if (custom) "association" else if (filename.endsWith(".txt")) "plain" else "json"}", null)
            } finally {
                try {
                    edt {
                        try {
                            foreign?.let { foreignFile ->
                                FileDocumentManager.getInstance().getCachedDocument(foreignFile)?.let { document ->
                                    WriteCommandAction.runWriteCommandAction(project, Runnable { document.setText(content) })
                                    FileDocumentManager.getInstance().saveDocument(document)
                                }
                                FileEditorManager.getInstance(project).closeFile(foreignFile)
                            }
                        } finally {
                            if (associated) {
                                com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                                    typeManager.removeAssociation(jsonType, matcher)
                                }
                                check(typeManager.getFileTypeByFileName(filename) === originalType) {
                                    "File type not restored for $filename"
                                }
                            }
                        }
                        OpenFileDescriptor(project, file).navigate(true)
                    }
                } finally {
                    Files.deleteIfExists(foreignPath)
                    edt { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(foreignPath.parent)?.refresh(false, false) }
                }
            }
        }
        writeJson(traces.resolve("$activeCase-foreign.json"), mapOf("runId" to runId, "files" to foreignEvidence))
    }

    /** Change the native global scheme, not individual editor markup. The same open editor must follow it. */
    private fun customSemanticScheme() = withEditorFixture("r28_colors.go") { file, editor, text ->
        val manager = com.intellij.openapi.editor.colors.EditorColorsManager.getInstance()
        val original = edt { manager.globalScheme }
        val key = GoColors.semantic.getValue(GoSemanticKind.CONSTANT)
        val offset = text.indexOf("r28ColorConstant")
        val phases = mutableListOf<Map<String, Any>>()
        val color = java.awt.Color(0x67, 0x92, 0xB7)
        val baseline = edt { requireNotNull(editor.colorsScheme.getAttributes(key)).clone() }
        val custom = edt {
            (original.clone() as com.intellij.openapi.editor.colors.EditorColorsScheme).apply {
                name = "R28 acceptance custom"
                setAttributes(key, baseline.clone().apply { fontType = java.awt.Font.ITALIC; foregroundColor = color })
            }
        }
        fun observe(phase: String, expected: com.intellij.openapi.editor.markup.TextAttributes) {
            await("installed semantic scheme $phase", 60) { edt {
                val markup = com.intellij.openapi.editor.impl.DocumentMarkupModel.forDocument(editor.document, project, false)
                val installed = editor.markupModel.allHighlighters.toList() + markup?.allHighlighters.orEmpty().toList()
                val attributes = installed.firstOrNull { it.isValid && it.startOffset == offset &&
                    it.endOffset == offset + "r28ColorConstant".length && it.textAttributesKey == key }?.getTextAttributes(editor.colorsScheme)
                    ?: return@edt false
                val scheme = editor.colorsScheme.getAttributes(key) ?: return@edt false
                if (attributes.fontType != expected.fontType || attributes.foregroundColor != expected.foregroundColor ||
                    scheme.fontType != expected.fontType || scheme.foregroundColor != expected.foregroundColor) return@edt false
                check(FileEditorManager.getInstance(project).selectedTextEditor === editor && FileDocumentManager.getInstance().getFile(editor.document) == file)
                phases.add(mapOf("phase" to phase, "font" to attributes.fontType, "rgb" to requireNotNull(attributes.foregroundColor).rgb,
                    "schemeFont" to scheme.fontType, "schemeRgb" to requireNotNull(scheme.foregroundColor).rgb))
                true
            } }
            screenshot("$activeCase-$phase", null)
        }
        try {
            check(baseline.fontType and java.awt.Font.ITALIC == 0)
            edt { editor.caretModel.moveToOffset(offset); editor.scrollingModel.scrollToCaret(ScrollType.CENTER) }
            observe("baseline", baseline)
            edt { manager.setGlobalScheme(custom) }
            observe("custom", baseline.clone().apply { fontType = java.awt.Font.ITALIC; foregroundColor = color })
        } finally {
            edt { manager.setGlobalScheme(original) }
            observe("restored", baseline)
        }
        writeJson(traces.resolve("$activeCase-h16.json"), mapOf("runId" to runId, "phases" to phases))
    }

    /** Observe the real SDK editor opened by navigation and the native External Libraries tree. */
    private fun sdkLibraryEditor() {
        val source = openGoSource(); awaitEditorSession()
        val manager = FileEditorManager.getInstance(project)
        val opened = edt { manager.openFiles.toSet() }
        val sdk = edt { requireNotNull(project.getService(GoLibrarySynchronizer::class.java).snapshot.contexts.getValue(root.resolve("project").toRealPath()).toolchain) }
        val sdkRoot = requireNotNull(sdk.root).toRealPath()
        val path = sdkRoot.resolve("src/fmt/print.go").toRealPath()
        val bytes = Files.readAllBytes(path)
        val posix = Files.getFileAttributeView(path, java.nio.file.attribute.PosixFileAttributeView::class.java)
        val permissions = posix?.readAttributes()?.permissions()
        val writable = Files.isWritable(path)
        val target = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)) }
        val window = edt { requireNotNull(com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow("Project")) }
        val wasVisible = edt { window.isVisible }
        try {
            val editor = edt { requireNotNull(manager.selectedTextEditor).also {
                val call = it.document.text.lastIndexOf("fmt.Println(value())"); check(call >= 0)
                it.caretModel.moveToOffset(call + 5)
                it.contentComponent.requestFocusInWindow()
            } }
            editorAction("GotoDeclaration", source, editor)
            val declaration = Files.readString(path).indexOf("func Println(") + 5
            check(declaration >= 5)
            await("native SDK declaration editor", 30) { edt {
                manager.selectedTextEditor?.let { FileDocumentManager.getInstance().getFile(it.document) == target &&
                    it.caretModel.offset in declaration until declaration + "Println".length } == true
            } }
            val proof = edt {
                val selected = requireNotNull(manager.selectedTextEditor)
                val index = ProjectFileIndex.getInstance(project)
                check(index.isInLibrarySource(target) && !index.isInContent(target))
                val token = (selected as com.intellij.openapi.editor.ex.EditorEx).highlighter.createIterator(declaration - 5)
                check(!token.atEnd() && token.start == declaration - 5 && token.end == declaration - 1)
                val scope = (token.tokenType as? org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType)?.scope
                    ?: error("SDK Go editor has no native TextMate token")
                val scopes = generateSequence(scope) { it.parent }.mapNotNull { it.scopeName?.toString() }.toList()
                check(scopes.contains("source.go") && scopes.any { it.startsWith("keyword.") || it.startsWith("storage.") })
                mapOf("target" to sdkRoot.relativize(path).toString().replace('\\', '/'), "declaration" to declaration,
                    "caret" to selected.caretModel.offset, "librarySource" to index.isInLibrarySource(target),
                    "projectContent" to index.isInContent(target), "lexerScopes" to scopes)
            }
            screenshot("$activeCase-editor", null)
            val view = com.intellij.ide.projectView.ProjectView.getInstance(project)
            edt { window.show(); view.select(null, target, false) }
            var treePath: List<String> = emptyList()
            await("native External Libraries selected SDK file", 30) { edt {
                val tree = view.currentProjectViewPane?.tree ?: return@edt false
                val selected = tree.selectionPath ?: return@edt false
                treePath = selected.path.map { it.toString() }
                tree.isShowing && treePath.any { it.contains("External Libraries") } && treePath.last().contains("print.go")
            } }
            screenshot("$activeCase-library-tree", null)
            check(Files.readAllBytes(path).contentEquals(bytes) && posix?.readAttributes()?.permissions() == permissions && Files.isWritable(path) == writable)
            writeJson(traces.resolve("$activeCase-h16.json"), proof + mapOf("runId" to runId, "treePath" to treePath, "unchanged" to true))
        } finally {
            edt { if (!wasVisible) window.hide(); manager.openFiles.filter { it !in opened }.forEach { manager.closeFile(it) } }
            openGoSource(); awaitEditorSession()
        }
    }

    /** Exercise both native themes in the existing JVM, including the actual open editor and icon renderer. */
    private fun liveThemeSwitch() = withEditorFixture("r28_colors.go") { file, editor, _ ->
        val laf = com.intellij.ide.ui.LafManager.getInstance()
        val colors = com.intellij.openapi.editor.colors.EditorColorsManager.getInstance()
        val original = edt { requireNotNull(laf.currentUIThemeLookAndFeel) }
        val originalScheme = edt { colors.globalScheme }
        val phases = mutableListOf<Map<String, Any>>()
        fun observe(phase: String, dark: Boolean) {
            robot.waitForIdle()
            val row = edt {
                val actual = requireNotNull(laf.currentUIThemeLookAndFeel)
                check(actual.isDark == dark && FileEditorManager.getInstance(project).selectedTextEditor === editor &&
                    FileDocumentManager.getInstance().getFile(editor.document) == file)
                val icon = GoIcons.FILE
                val image = java.awt.image.BufferedImage(icon.iconWidth, icon.iconHeight, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                val g = image.createGraphics()
                try { icon.paintIcon(editor.contentComponent, g, 0, 0) } finally { g.dispose() }
                val ink = (0 until image.height).sumOf { y -> (0 until image.width).count { x -> image.getRGB(x, y) ushr 24 != 0 } }
                check(ink > 0)
                mapOf("phase" to phase, "dark" to actual.isDark, "id" to actual.id,
                    "background" to requireNotNull(UIManager.getColor("Panel.background")).rgb,
                    "editorBackground" to editor.colorsScheme.defaultBackground.rgb, "iconInk" to ink)
            }
            phases.add(row)
            screenshot("$activeCase-$phase", null)
        }
        try {
            for (dark in listOf(false, true)) {
                edt {
                    val target = requireNotNull(if (dark) laf.defaultDarkLaf else laf.defaultLightLaf)
                    laf.setCurrentUIThemeLookAndFeel(target); laf.updateUI()
                }
                observe(if (dark) "dark" else "light", dark)
            }
            check(phases[0]["id"] != phases[1]["id"] && phases[0]["background"] != phases[1]["background"] &&
                phases[0]["editorBackground"] != phases[1]["editorBackground"])
        } finally {
            edt { laf.setCurrentUIThemeLookAndFeel(original); laf.updateUI(); colors.setGlobalScheme(originalScheme) }
            observe("restored", original.isDark)
            check(edt { colors.globalScheme === originalScheme })
        }
        writeJson(traces.resolve("$activeCase-h16.json"), mapOf("runId" to runId, "phases" to phases, "originalDark" to original.isDark))
    }

    /** Observe the actual XDebugger children and invoke the same modifier used by Set Value. */
    private fun assignDebugLocal(session: XDebugSession): Map<String, Any> {
        fun child(container: XValueContainer, name: String?): XValue {
            val result = java.util.concurrent.CompletableFuture<XValue>()
            container.computeChildren(object : XCompositeNode {
                override fun isObsolete() = result.isDone
                override fun addChildren(children: XValueChildrenList, last: Boolean) {
                    for (i in 0 until children.size()) {
                        if (name == null || children.getName(i)?.trim() == name) result.complete(children.getValue(i))
                    }
                    if (last && !result.isDone) setErrorMessage("No debugger child $name")
                }
                @Deprecated("Required by XCompositeNode. Use the overload with addNextChildren.")
                override fun tooManyChildren(remaining: Int) = setErrorMessage("Unexpected paging in assignment fixture")
                override fun setAlreadySorted(alreadySorted: Boolean) = Unit
                override fun setErrorMessage(errorMessage: String) {
                    result.completeExceptionally(IllegalStateException(errorMessage))
                }
                override fun setErrorMessage(errorMessage: String, link: XDebuggerTreeNodeHyperlink?) = setErrorMessage(errorMessage)
                override fun setMessage(message: String, icon: Icon?, attributes: com.intellij.ui.SimpleTextAttributes,
                                        link: XDebuggerTreeNodeHyperlink?) = setErrorMessage(message)
            })
            return result.get(15, TimeUnit.SECONDS)
        }
        fun text(value: XValue): String {
            val result = java.util.concurrent.CompletableFuture<String>()
            value.computePresentation(object : XValueNode {
                override fun isObsolete() = result.isDone
                override fun setFullValueEvaluator(fullValueEvaluator: XFullValueEvaluator) = Unit
                override fun setPresentation(icon: Icon?, type: String?, text: String, hasChildren: Boolean) {
                    result.complete(text)
                }
                override fun setPresentation(icon: Icon?, presentation: XValuePresentation, hasChildren: Boolean) {
                    result.completeExceptionally(IllegalStateException("Unexpected Go presentation"))
                }
            }, XValuePlace.TREE)
            return result.get(15, TimeUnit.SECONDS)
        }
        val frame = edt { requireNotNull(session.currentStackFrame) }
        val locals = child(frame, "Locals")
        val pointer = child(locals, "p")
        edt {
            val editor = requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor)
            val document = editor.document
            var inlineOffset = -1
            pointer.computeInlineDebuggerData(object : com.intellij.xdebugger.frame.XInlineDebuggerDataCallback() {
                override fun computed(position: com.intellij.xdebugger.XSourcePosition) { inlineOffset = position.offset }
            })
            check(inlineOffset > 0 && inlineOffset == document.text.indexOf("(*p)++") + 2)
            val offset = document.text.indexOf("x := 41")
            check(offset >= 0)
            val evaluator = requireNotNull(frame.evaluator)
            val range = requireNotNull(evaluator.getExpressionRangeAtOffset(project, document, offset, false))
            check(document.getText(range) == "x")
            check(evaluator.getExpressionRangeAtOffset(project, document, document.text.indexOf("Go D3"), false) == null)
        }
        val register = child(child(frame, "Registers"), "rip")
        val pc = requireNotNull(text(register).removePrefix("0x").toLongOrNull(16))
        check(pc > 0 && register.modifier == null)
        val memory = child(child(child(locals, "sample"), "Memory"), null)
        val row = text(memory)
        check(memory.modifier == null && row.startsWith("47 6f 20 44 33 ") && row.endsWith("|Go D3|"))
        val existing = visibleWindows()
        val task = postModal {
            val action = requireNotNull(ActionManager.getInstance().getAction("OpenIDETools.GoDisassembly"))
            val data = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
            val event = AnActionEvent.createEvent(action, data, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
            action.update(event)
            check(event.presentation.isEnabledAndVisible)
            action.actionPerformed(event)
        }
        try {
            val dialog = awaitDialog("Go Disassembly", existing)
            activeDialog = dialog
            await("instruction matching RIP", 15) { ui {
                find<JTable>(dialog) { it.isShowing && it.columnCount == 5 }.any { table ->
                    (0 until table.rowCount).any { i ->
                        table.getValueAt(i, 0) == "→" && table.getValueAt(i, 1) == "0x" + pc.toString(16) &&
                            table.getValueAt(i, 2).toString().isNotBlank() && table.getValueAt(i, 3).toString().isNotBlank()
                    }
                }
            } }
            robot.waitForIdle()
            screenshot("$activeCase-disassembly", null)
            click(dialogButton(dialog, "Close"))
            task.get(15, TimeUnit.SECONDS)
            awaitNonModal()
        } catch (failure: Throwable) {
            runCatching { recoverWindows(existing) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        } finally { activeDialog = null }
        val variable = child(locals, "x")
        val applied = java.util.concurrent.CompletableFuture<Unit>()
        edt {
            val modifier = requireNotNull(variable.modifier)
            check(modifier.initialValueEditorText == "41")
            val value = XDebuggerUtil.getInstance().createExpression("60", null, null, EvaluationMode.EXPRESSION)
            modifier.setValue(value, object : XValueModifier.XModificationCallback {
                override fun valueModified() { applied.complete(Unit) }
                override fun errorOccurred(errorMessage: String) { applied.completeExceptionally(IllegalStateException(errorMessage)) }
            })
        }
        applied.get(15, TimeUnit.SECONDS)
        return mapOf("pcMatchesRegister" to true, "memoryHex" to row.substringBefore("  "), "readOnly" to true,
            "inlinePointer" to true, "hoverRange" to true)
    }

    private fun debugGo(test: Boolean, advanced: Boolean = false, scenario: String = "basic") {
        val dir = Files.createDirectory(root.resolve("project").resolve("debug" + activeCase.take(3).lowercase()))
        val source = dir.resolve(if (test) "debug_test.go" else "main.go")
        val marker = dir.resolve("debug-result.txt")
        val kind = if (test) GoExecutionKind.TEST else GoExecutionKind.BUILD
        val benchmark = scenario == "benchmark"
        val fuzz = scenario == "seed" || scenario == "corpus"
        val input = scenario == "stdin"
        val cursor = scenario == "cursor"
        val stop = scenario == "stop"
        var child: ProcessHandle? = null
        var staging: Path? = null
        val imports = if (test) "; \"testing\"" else if (input) "; \"io\"" else ""
        val entry = when {
            benchmark -> "BenchmarkDebug(b *testing.B) { if b.N != 1 { b.Fatal() }"
            fuzz -> """FuzzDebug(f *testing.F) { f.Add("seed"); f.Add("excluded"); f.Fuzz(func(t *testing.T, data string) { if data != "${scenario}" { t.Fatal() }"""
            test -> "TestDebug(t *testing.T) {"
            else -> "main() {"
        }
        if (scenario == "corpus") {
            val corpus = Files.createDirectories(dir.resolve("testdata/fuzz/FuzzDebug"))
            Files.writeString(corpus.resolve("saved"), "go test fuzz v1\nstring(\"corpus\")\n")
        }
        val negative = if (test) "func TestUnselected(t *testing.T) { t.Fatal() }" else if (advanced) "func finish() { println(61) }" else ""
        val sample = if (advanced) "; sample := []byte(\"Go D3\"); p := &x" else ""
        val operation = if (advanced) "(*p)++" else "x++"
        val finish = when {
            advanced -> "; finish(); println(len(sample))"
            fuzz -> " })"
            stop -> """; if os.WriteFile("ready.tmp", []byte(strconv.Itoa(os.Getpid())), 0600) != nil || os.Rename("ready.tmp", "ready") != nil { panic("ready") }; os.Stdin.Read(make([]byte, 1)); panic("unexpected input")"""
            else -> ""
        }
        val prefix = when {
            benchmark -> "b.Name() +"
            fuzz -> "t.Name() +"
            input -> "string(data) +"
            stop -> "\"stop\" +"
            cursor -> "\"cursor\" +"
            else -> ""
        }
        val prelude = when {
            input -> "data, readErr := io.ReadAll(os.Stdin); if readErr != nil { panic(readErr) }\n                "
            cursor -> "x += 2\n                "
            else -> ""
        }
        val expected = when { advanced -> "61"; cursor -> "44"; else -> "42" }
        val expectedMarker = when (scenario) {
            "benchmark" -> "BenchmarkDebug42"
            "seed" -> "FuzzDebug/seed#042"
            "corpus" -> "FuzzDebug/saved42"
            "stdin" -> "до\nпосле\n42"
            "stop" -> "stop42"
            "cursor" -> "cursor44"
            else -> expected
        }
        Files.writeString(source, """
            package main
            import ("os"; "strconv"$imports)
            func $entry
                x := 41$sample
                $operation
                ${prelude}err := os.WriteFile("debug-result.txt", []byte($prefix strconv.Itoa(x)), 0600)
                if err != nil { panic(err) }$finish
            }
            $negative
        """.trimIndent() + "\n")
        val file = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source))
        val manager = XDebuggerManager.getInstance(project)
        val util = XDebuggerUtil.getInstance()
        val breakpoint = edt {
            val type = requireNotNull(util.findBreakpointType(GoLineBreakpointType::class.java))
            check(type.canPutAt(file, 4, project))
            com.intellij.openapi.application.WriteAction.compute<XLineBreakpoint<*>, RuntimeException> {
                manager.breakpointManager.addLineBreakpoint(type, file.url, 4, null).also {
                    it.conditionExpression = util.createExpression("x == 41", null, null, EvaluationMode.EXPRESSION)
                }
            }
        }
        var function: com.intellij.xdebugger.breakpoints.XBreakpoint<GoTargetProperties>? = null
        try {
            if (advanced) edt {
                val type = requireNotNull(util.findBreakpointType(GoFunctionBreakpointType::class.java))
                com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                    function = manager.breakpointManager.addBreakpoint(type, GoTargetProperties().apply { target = "main.finish" })
                }
            }
            val lines = mutableListOf<Int>()
            val values = mutableListOf<String>()
            var stacks = 0
            var inspection = emptyMap<String, Any>()
            execute(kind, debug = true, expectedExit = if (stop) 1 else 0, customize = { cfg ->
                cfg.targetKind = GoTargetKind.PACKAGE
                cfg.directory = dir.toString()
                when {
                    benchmark -> {
                        cfg.testMode = GoTestMode.BENCHMARK
                        cfg.pattern = "^BenchmarkDebug$"
                        cfg.includeTests = false
                        cfg.arguments = "-test.benchtime=1x"
                    }
                    fuzz -> {
                        cfg.testMode = GoTestMode.FUZZ
                        cfg.pattern = if (scenario == "seed") "FuzzDebug/seed#0" else "FuzzDebug/saved"
                    }
                    test -> cfg.pattern = "^TestDebug$"
                }
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, onStarted = { handler ->
                val pipe = if (input) requireNotNull(handler.processInput) else null
                pipe?.write("до\n".toByteArray())
                fun stopped(line: Int): XDebugSession {
                    await("Delve suspended on line $line", 120) {
                        check(!handler.isProcessTerminated) { "Debug process exited before line $line" }
                        edt { manager.debugSessions.any { session ->
                            session.debugProcess.processHandler === handler && session.isSuspended &&
                                session.currentStackFrame?.sourcePosition?.let { it.file == file && it.line + 1 == line } == true
                        } }
                    }
                    val session = edt { manager.debugSessions.single { it.debugProcess.processHandler === handler } }
                    val frame = edt { requireNotNull(session.currentStackFrame) }
                    lines.add(requireNotNull(frame.sourcePosition).line + 1)
                    val value = java.util.concurrent.CompletableFuture<String>()
                    requireNotNull(frame.evaluator).evaluate("x", object : XDebuggerEvaluator.XEvaluationCallback {
                        override fun errorOccurred(errorMessage: String) { value.completeExceptionally(IllegalStateException(errorMessage)) }
                        override fun evaluated(result: XValue) {
                            result.computePresentation(object : XValueNode {
                                override fun isObsolete() = false
                                override fun setFullValueEvaluator(fullValueEvaluator: XFullValueEvaluator) = Unit
                                override fun setPresentation(icon: Icon?, type: String?, text: String, hasChildren: Boolean) {
                                    value.complete(text)
                                }
                                override fun setPresentation(icon: Icon?, presentation: XValuePresentation, hasChildren: Boolean) {
                                    value.completeExceptionally(IllegalStateException("Unexpected Go presentation"))
                                }
                            }, XValuePlace.TREE)
                        }
                    }, frame.sourcePosition)
                    values.add(value.get(15, TimeUnit.SECONDS))
                    // Frame evaluation can complete before asynchronous editor navigation.
                    await("Delve source editor for line $line", 15) { edt {
                        val editors = FileEditorManager.getInstance(project)
                        editors.selectedFiles.contains(file) && editors.selectedTextEditor?.contentComponent?.isShowing == true &&
                            session.isSuspended && session.currentStackFrame?.sourcePosition?.let {
                                it.file == file && it.line + 1 == line
                            } == true
                    } }
                    robot.waitForIdle()
                    screenshot("$activeCase-${if (line == 5) "breakpoint" else "step"}", null)
                    return session
                }
                val session = stopped(5)
                stacks = edt { requireNotNull(session.suspendContext).executionStacks.size }
                check(stacks > 0)
                if (advanced) inspection = assignDebugLocal(session)
                edt {
                    if (cursor) session.runToPosition(requireNotNull(util.createPosition(file, 6)), false)
                    else session.stepOver(false)
                }
                check(stopped(if (cursor) 7 else 6) === session && values == listOf("41", expected))
                pipe?.use { it.write("после\n".toByteArray()) }
                edt { session.resume() }
                if (stop) {
                    val ready = dir.resolve("ready")
                    await("Debug target waiting on stdin", 15) { Files.isRegularFile(ready) || handler.isProcessTerminated }
                    check(!handler.isProcessTerminated && handler.processInput != null)
                    val pid = Files.readString(ready).toLong()
                    val process = ProcessHandle.current().descendants().use { stream ->
                        stream.filter { it.pid() == pid }.findFirst().orElseThrow()
                    }
                    val binary = Path.of(process.info().command().orElseThrow()).toRealPath()
                    check(process.isAlive && binary.parent.fileName.toString().startsWith("openide-go-"))
                    child = process
                    staging = binary.parent
                    screenshot("$activeCase-running", null)
                    edt { handler.destroyProcess() }
                }
                if (advanced) {
                    await("native function breakpoint in main.finish", 30) {
                        check(!handler.isProcessTerminated) { "Did not stop in main.finish" }
                        edt { session.isSuspended && session.currentStackFrame?.sourcePosition?.let {
                            it.file == file && it.line == 8
                        } == true }
                    }
                    lines.add(edt { requireNotNull(session.currentStackFrame?.sourcePosition).line + 1 })
                    robot.waitForIdle()
                    screenshot("$activeCase-function", null)
                    edt { session.resume() }
                }
            }, verify = { exit, _ ->
                val result = Files.readString(marker)
                check(result == expectedMarker)
                if (stop) {
                    val target = requireNotNull(child)
                    await("Debug child exit", 15) { !target.isAlive }
                    check(Files.notExists(requireNotNull(staging)))
                    inspection = mapOf("childExited" to !target.isAlive, "stagingRemoved" to true)
                }
                writeJson(traces.resolve("$activeCase-delve.json"), mapOf("runId" to runId, "kind" to kind.name,
                    "file" to file.name, "lines" to lines, "values" to values, "stacks" to stacks,
                    "marker" to result, "exitCode" to exit) + inspection)
            })
        } finally {
            child?.takeIf { it.isAlive }?.let { it.destroyForcibly(); it.onExit().get(15, TimeUnit.SECONDS) }
            edt {
                com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                    function?.let { manager.breakpointManager.removeBreakpoint(it) }
                    manager.breakpointManager.removeBreakpoint(breakpoint)
                }
                FileEditorManager.getInstance(project).closeFile(file)
            }
            check(dir.toFile().deleteRecursively()) { "Could not remove debug fixture $dir" }
            requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir.parent)).refresh(false, true)
        }
        // Directory deletion queues an automatic refresh while the old graph still reads RESOLVED.
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        await("debug fixture removal reconciled", 180) { edt {
            !file.isValid && !sync.packageRefreshPending() && sync.packagesCurrent() &&
                sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT
        } }
    }


    private fun goSuites() = com.intellij.coverage.CoverageDataManager.getInstance(project).suites.filterIsInstance<GoVisualSuite>()

    private fun awaitGoSuite(previous: Set<GoVisualSuite>, title: String): GoVisualSuite {
        var found: GoVisualSuite? = null
        await("saved coverage $title", 30) {
            found = edt { goSuites().singleOrNull { it !in previous && it.presentableName.startsWith(title) } }
            found != null
        }
        return requireNotNull(found)
    }

    private fun <T> coverageFixture(body: (Path) -> T): T {
        // Never allow a previous case's package observation to satisfy this run.
        val dir = root.resolve("project/coveragefixture${activeCase.take(3).lowercase()}").toRealPathOrNew()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val fs = LocalFileSystem.getInstance()
        val manager = com.intellij.coverage.CoverageDataManager.getInstance(project)
        val options = com.intellij.coverage.CoverageOptionsProvider.getInstance(project)
        val settings = GoCoverageSettings.get()
        val original = settings.state.copy()
        val policy = edt { options.optionToReplace }
        val activation = edt { options.activateViewOnRun() }
        val previous = edt { goSuites().toSet() }
        check(previous.isEmpty())
        val source = dir.resolve("calc.go")
        val text = "package main\nfunc Choose(v bool) int { if v { return 1 }; return 2 }\nfunc Never() int { return 3 }\n"
        val opt = if (activeCase.startsWith("I79") || activeCase.startsWith("I80")) """
            func Keep() *int { /*Ж🚀*/ number := 1; return &number }
            func Leak(p *int) *int { return p }
            func Read(p *int) int { return *p }
            func Small(n int) int { return n+1 }
            //go:noinline
            func Force(n int) int { return n+1 }
            func Use(n int) int {
                /*Ж🚀*/ x := Small(n)
                return Force(x) + x
            }
        """.trimIndent() + "\n" else ""
        Files.write(source, (text + opt).replace("\n", "\r\n").toByteArray())
        Files.writeString(dir.resolve("main.go"), "package main\nfunc main() { Choose(true) }\n")
        Files.writeString(dir.resolve("calc_test.go"), """
            package main
            import ("testing"; "os"; "time"; "fmt"${if (activeCase.startsWith("I76")) "; \"runtime/pprof\"" else ""})
            func TestFirst(t *testing.T) { Choose(true) }
            func TestSecond(t *testing.T) { Choose(false) }
            func TestAll(t *testing.T) { main(); Choose(false); Never() }
            func TestNone(t *testing.T) {}
            func TestBroken(t *testing.T) { Choose(true); t.Fatal("coverage fixture failure") }
            func TestWait(t *testing.T) {
                if err := os.WriteFile("waiting", []byte(fmt.Sprint(os.Getpid())), 0600); err != nil { t.Fatal(err) }
                time.Sleep(time.Minute)
            }
            func TestSlow(t *testing.T) {
                if err := os.WriteFile("slow", []byte("ready"), 0600); err != nil { t.Fatal(err) }
                for i:=0; i<600; i++ {
                    if _, err := os.Stat("release"); err == nil { Choose(false); return }
                    time.Sleep(100*time.Millisecond)
                }
                t.Fatal("no release")
            }
            func BenchmarkChoose(b *testing.B) { for i:=0; i<b.N; i++ { Choose(true) } }
            func FuzzChoose(f *testing.F) { f.Add(true); f.Fuzz(func(t *testing.T, v bool) { Choose(v) }) }
        """.trimIndent() + "\n" + if (activeCase.startsWith("I76")) """
            func TestProfileStack(t *testing.T) { takeSnapshot(t, 3) }
            func takeSnapshot(t *testing.T, depth int) {
                if depth > 0 { takeSnapshot(t, depth-1); return }
                f, err := os.Create("goroutine.pprof")
                if err != nil { t.Fatal(err) }
                defer f.Close()
                if err := pprof.Lookup("goroutine").WriteTo(f, 0); err != nil { t.Fatal(err) }
            }
        """.trimIndent() + "\n" else "")
        if (activeCase.startsWith("I77")) Files.writeString(dir.resolve("calc_test.go"),
            Files.readString(dir.resolve("calc_test.go")).replace("import (", "import (\"runtime\"; \"strings\"; \"path/filepath\"; ") + """
                func init() {
                    // Bound scheduler noise from testing.B's forced GC on small runners.
                    runtime.GOMAXPROCS(1)
                    var flags []string
                    for _, arg := range os.Args[1:] {
                        switch arg {
                        case "-test.run=^TestFirst$", "-test.run=^TestBroken$", "-test.run=^TestWait$", "-test.bench=^BenchmarkChoose$":
                            flags = append(flags, arg)
                        default:
                            if strings.HasPrefix(arg, "-test.trace=") && filepath.Base(arg)=="execution.trace" {
                                flags = append(flags, "-test.trace=<private>")
                            }
                        }
                    }
                    if err := os.WriteFile("observed", []byte(strings.Join(flags, "\n")), 0600); err != nil { panic(err) }
                }
            """.trimIndent())
        if (activeCase.startsWith("I78")) Files.writeString(dir.resolve("calc_test.go"), """
            package main
            import ("context"; "testing"; "runtime"; "runtime/trace"; "time")
            func TestTrace(t *testing.T) {
                ctx, task := trace.NewTask(context.Background(), "task")
                defer task.End()
                trace.WithRegion(ctx, "blocked", func() {
                    done := make(chan struct{})
                    go func(){ time.Sleep(15*time.Millisecond); close(done) }()
                    <-done
                })
                runtime.GC()
            }
            func init() { runtime.GOMAXPROCS(1) }
        """.trimIndent())
        try {
            edt {
                options.setOptionsToReplace(com.intellij.coverage.CoverageOptionsProvider.REPLACE_SUITE)
                options.setActivateViewOnRun(true)
                settings.loadState(GoCoverageDefaults())
            }
            // A parent refresh may leave a newly created package's children unloaded.
            val names = setOf("calc.go", "main.go", "calc_test.go")
            val files = names.associateWith { name -> requireNotNull(fs.refreshAndFindFileByNioFile(dir.resolve(name))) }
            await("coverage package, sources and project index current", 90) { edt {
                val snapshot = sync.snapshot
                val index = ProjectFileIndex.getInstance(project)
                !sync.packageRefreshPending() && sync.packagesCurrent() &&
                    snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    snapshot.currentContexts.any { context ->
                        context.mainPackages["example.invalid/acceptance/${dir.fileName}"] == dir &&
                            context.mainSourceFiles[dir] == names
                    } && files.all { (name, file) -> file.goCoveragePath() == dir.resolve(name) && index.isInContent(file) }
            } }
            val reader = GoCoverageReader(project) { !project.isDisposed && TrustedProjects.isProjectTrusted(project) }
            for (name in names) {
                val path = dir.resolve(name)
                check(Files.readAllBytes(path).contentEquals(reader.read(path))) { "Coverage fixture VFS mismatch: $name" }
            }
            return body(dir)
        } finally {
            edt {
                manager.activeSuites().filter { it.suites.any { suite -> suite is GoVisualSuite } }.forEach(manager::closeSuitesBundle)
                goSuites().filter { it !in previous }.forEach(manager::unregisterCoverageSuite)
                settings.loadState(original)
                options.setOptionsToReplace(policy)
                options.setActivateViewOnRun(activation)
                FileEditorManager.getInstance(project).openFiles.filter { it.goCoveragePath()?.startsWith(dir) == true }
                    .forEach { FileEditorManager.getInstance(project).closeFile(it) }
            }
            check(dir.toFile().deleteRecursively()) { "Could not remove coverage fixture $dir" }
            requireNotNull(fs.refreshAndFindFileByNioFile(dir.parent)).refresh(false, true)
            await("coverage package removal reconciled", 90) { edt {
                !sync.packageRefreshPending() && sync.packagesCurrent() && fs.findFileByNioFile(dir) == null &&
                    sync.snapshot.currentContexts.none { dir in it.mainPackages.values || dir in it.mainSourceFiles }
            } }
        }
    }

    private fun Path.toRealPathOrNew(): Path {
        check(!Files.exists(this))
        return Files.createDirectory(this).toRealPath()
    }

    private fun coverageRun(dir: Path, label: String, kind: GoExecutionKind = GoExecutionKind.TEST,
                            pattern: String = "^TestFirst$", mode: GoCoverageMode = GoCoverageMode.SET,
                            flags: String = "", expectedExit: Int = 0, onStarted: ((ProcessHandler) -> Unit)? = null,
                            configure: (GoExecutionConfiguration) -> Unit = {}): GoVisualSuite {
        val previous = edt { goSuites().toSet() }
        var process: GoNativeExecution? = null
        val title = "Acceptance $activeCase-$label"
        execute(kind, traceLabel = "$activeCase-$label", expectedExit = expectedExit, coverage = true,
            onStarted = { handler -> process = handler as GoNativeExecution; onStarted?.invoke(handler) },
            customize = { cfg ->
                cfg.target = "."; cfg.targetKind = GoTargetKind.PACKAGE; cfg.directory = dir.toString()
                cfg.pattern = pattern; cfg.flags = flags; cfg.coveragePolicy = GoCoveragePolicy(mode)
                configure(cfg)
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { _, console ->
                val result = requireNotNull(process?.coverageResult)
                check(result.parts.isNotEmpty() && result.parts.all { it.profile.mode == mode })
                check("Go Coverage:" in console)
                if (kind == GoExecutionKind.TEST && expectedExit == 0 && pattern == "^TestFirst$") {
                    check(process.selectedTests(GoTestIdentity("example.invalid/acceptance/${dir.fileName}", "TestFirst")).isNotEmpty())
                }
            })
        return awaitGoSuite(previous, title)
    }

    private fun coverageLoad(suite: GoVisualSuite): GoCoverageResult =
        project.getService(GoCoverageDisplay::class.java).store.load(Path.of(suite.coverageDataFileName)) {
            if (Files.isRegularFile(it)) Files.readAllBytes(it) else null
        }

    private fun coverageShow(vararg suites: GoVisualSuite): GoCoverageSnapshot {
        val manager = com.intellij.coverage.CoverageDataManager.getInstance(project)
        val bundle = edt { com.intellij.coverage.CoverageSuitesBundle(suites.map<GoVisualSuite, com.intellij.coverage.CoverageSuite> { it }.toTypedArray())
            .also(manager::chooseSuitesBundle) }
        await("native Coverage view ready", 30) { edt {
            bundle.goSnapshot() != null && com.intellij.coverage.view.CoverageViewManager.getInstance(project).getView(bundle) != null
        } }
        return requireNotNull(bundle.goSnapshot())
    }

    private fun coverageCli(dir: Path, args: List<String>): String {
        val invocation = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project)))
        return runGo(invocation.executable, dir, invocation.environment, args) {
            check(!project.isDisposed && TrustedProjects.isProjectTrusted(project))
        }
    }

    private fun coverageEvidence(observed: Map<String, Any>) {
        writeJson(traces.resolve("$activeCase-coverage.json"), observed + ("runId" to runId))
        screenshot("$activeCase-observed", null)
    }

    private fun profileViews(dir: Path, window: com.intellij.openapi.wm.ToolWindow): Map<String, Any> {
        val file = dir.resolve("calc_test.go")
        val expected = Files.readAllLines(file).indexOfFirst { it.contains("func TestProfileStack(") } + 1
        check(expected > 0)
        val before = edt { window.contentManager.contents.toSet() }
        val stack = dir.resolve("goroutine.pprof")
        coverageCli(dir, listOf("test", "-count=1", "-run=^TestProfileStack$", "."))
        edt { importGoProfile(project, stack) }
        fun component() = requireNotNull(window.contentManager.selectedContent).component
        fun selector() = find<JComboBox<*>>(component()) { it.name == "Go profile views" }.single()
        fun hot() = find<JTable>(component()) { it.isShowing && it.name == "Go Hot Spots" }.singleOrNull()
        fun choose(label: String) = edt { selector().selectedItem = label }
        await("goroutine hot spots", 30) { edt {
            window.contentManager.selectedContent !in before && hot()?.let { it.rowCount > 0 && it.visibleRect.height >= it.rowHeight } == true
        } }
        val costs = edt {
            val table = requireNotNull(hot())
            val recursive = (0 until table.rowCount).single { table.getValueAt(it, 0).toString().endsWith(".takeSnapshot") }
            val row = (0 until table.rowCount).single { table.getValueAt(it, 0).toString().endsWith(".TestProfileStack") }
            table.setRowSelectionInterval(row, row)
            table.scrollRectToVisible(table.getCellRect(row, 0, true))
            listOf(table.getValueAt(recursive, 1) as Long, table.getValueAt(recursive, 3) as Long)
        }
        check(costs == listOf(0L, 1L))
        await("selected profile row visible", 10) { edt {
            hot()?.let { it.visibleRect.intersects(it.getCellRect(it.selectedRow, 0, true)) } == true
        } }
        screenshot("$activeCase-hot-observed", null)
        choose("Call Tree")
        val recursion = edt {
            val tree = find<JTree>(component()) { it.isShowing && it.name == "Go Call Tree" }.single()
            var row = 0
            var count = 0
            while (row < tree.rowCount && row < 256) {
                val node = tree.getPathForRow(row).lastPathComponent as GoProfileCost
                if (node.name.endsWith(".takeSnapshot")) {
                    check(node.cumulative == 1L)
                    tree.setSelectionRow(row)
                    count++
                }
                tree.expandRow(row++)
            }
            tree.scrollRowToVisible(tree.leadSelectionRow)
            count
        }
        check(recursion == 4)
        await("recursive frame visible", 10) { edt {
            find<JTree>(component()) { it.isShowing && it.name == "Go Call Tree" }.singleOrNull()?.let { tree ->
                tree.getRowBounds(tree.leadSelectionRow)?.intersects(tree.visibleRect) == true
            } == true
        } }
        screenshot("$activeCase-tree-observed", null)
        choose("Flame Graph")
        await("flame graph shown", 15) { edt {
            find<GoProfileFlame>(component()) {
                it.isShowing && it.visibleRect.width > 0 && it.visibleRect.height >= com.intellij.util.ui.JBUI.scale(46)
            }.size == 1
        } }
        screenshot("$activeCase-flame-observed", null)
        choose("Hot Spots")
        edt { find<JButton>(component()) { it.text == "Go to Source" && it.isEnabled }.single().doClick(0) }
        var actual = 0
        await("profile source line", 20) { edt {
            val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return@edt false
            if (editor.virtualFile?.goCoveragePath() != file) return@edt false
            actual = editor.caretModel.logicalPosition.line + 1
            actual == expected
        } }
        screenshot("$activeCase-source-observed", null)
        edt {
            val manager = window.contentManager
            manager.contents.filter { it !in before }.forEach { manager.removeContent(it, true) }
        }
        return mapOf("costs" to costs, "recursiveFrames" to recursion, "expectedLine" to expected, "actualLine" to actual)
    }

    private fun profileManagement(dir: Path, window: com.intellij.openapi.wm.ToolWindow): Map<String, Any> {
        val store = goProfileStore(project)
        val before = store.list()
        check(before.size == 4)
        val source = dir.resolve("goroutine.pprof")
        val imported = before.single { it.title == source.fileName.toString() }
        val app = Files.createDirectory(dir.resolve("profileapp"))
        Files.writeString(app.resolve("main.go"), """
            package main
            import ("flag"; "os"; "runtime/pprof"; "fmt")
            func main() {
                name := flag.String("snapshot", "", "")
                flag.Parse()
                if flag.Arg(0) != "one value" { panic("argument") }
                f, err := os.Create(*name)
                if err != nil { panic(err) }
                if err := pprof.Lookup("goroutine").WriteTo(f, 0); err != nil { panic(err) }
                if err := f.Close(); err != nil { panic(err) }
                fmt.Println("APPLICATION_PPROF_OK")
            }
        """.trimIndent())
        val previous = edt { window.contentManager.contents.toSet() }
        val output = app.resolve("must-not-publish")
        execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-application", profile = true,
            customize = { cfg ->
                cfg.directory = app.toString()
                cfg.arguments = "\"one value\""
                cfg.output = output.toString()
                check(!cfg.supportsGoProfile())
                cfg.applicationProfileFlag = "-snapshot"
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
                check(cfg.supportsGoProfile())
                val xml = org.jdom.Element("configuration")
                cfg.writeExternal(xml)
                check(xml.getAttributeValue("goApplicationProfileFlag") == null)
                check(cfg.local.privateIntent["goApplicationProfileFlag"] == "-snapshot")
            }, verify = { _, console -> check("APPLICATION_PPROF_OK" in console && "Go profiling: Application," in console) })
        check(Files.notExists(output))
        await("application profile published", 20) { edt {
            window.contentManager.contents.any { it !in previous && it.displayName.startsWith("Application") }
        } }
        val saved = store.list().single { it !in before }
        check(store.read(saved.id).metrics.single().name == "goroutine")
        fun component() = requireNotNull(window.contentManager.selectedContent).component
        fun records() = find<JTable>(component()) { it.isShowing && it.name == "Go profile records" }.singleOrNull()
        fun select(title: String) {
            val table = requireNotNull(records())
            val row = (0 until table.rowCount).single { table.getValueAt(it, 0) == title }
            table.setRowSelectionInterval(row, row)
            table.scrollRectToVisible(table.getCellRect(row, 0, true))
        }
        fun click(label: String) = find<JButton>(component()) { it.isShowing && it.text == label }.single().doClick(0)
        edt { showGoProfileHistory(project) }
        await("profile history available", 20) { edt { records()?.rowCount == 5 } }
        edt { select(imported.title); click("Set baseline"); select(saved.title) }
        screenshot("$activeCase-history-observed", null)
        edt { click("Compare") }
        fun comparison() = find<JTable>(component()) { it.isShowing && it.name == "Go profile comparison" }.singleOrNull()
        await("profile delta", 20) { edt { comparison()?.rowCount?.let { it > 0 } == true } }
        val delta = edt {
            val table = requireNotNull(comparison())
            val row = (0 until table.rowCount).single { table.getValueAt(it, 0).toString().endsWith(".takeSnapshot") }
            table.setRowSelectionInterval(row, row)
            table.scrollRectToVisible(table.getCellRect(row, 0, true))
            (4..6).map { table.getValueAt(row, it) as Long }
        }
        check(delta == listOf(1L, 0L, -1L))
        screenshot("$activeCase-comparison-observed", null)
        edt { click("History") }
        await("profile history restored", 20) { edt { records()?.rowCount == 5 } }
        edt { select(imported.title); click("Open") }
        await("reopened profile", 20) { edt { window.contentManager.selectedContent?.displayName == imported.title } }
        val target = dir.resolve("profile-export.pprof")
        exportGoProfile(target, goProfileStore(project).read(imported.id))
        check(Files.mismatch(source, target) == -1L)
        store.delete(imported.id)
        check(store.list().none { it.id == imported.id } && Files.mismatch(source, target) == -1L)
        return mapOf("delta" to delta, "exportMatches" to true, "sourcePreserved" to true, "privateOutput" to true,
            "remaining" to store.list().size)
    }

    private fun traceShot(label: String): String {
        val name = "$activeCase-$label-observed"
        screenshot(name, null)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(screens.resolve("$name.png")))
        return java.util.HexFormat.of().formatHex(digest)
    }

    private fun traceCapture() = coverageFixture { dir ->
        val window = edt { requireNotNull(com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow(GO_TRACE)) }
        val store = goTraceStore(project)
        val original = edt { window.contentManager.contents.toSet() }
        val before = store.list()
        val runs = linkedMapOf<String, Any>()
        val seen = before.map { it.id }.toMutableSet()
        val shots = linkedMapOf<String, String>()
        fun observe(label: String) {
            val entry = store.list().single { it.id !in seen }
            seen.add(entry.id)
            val key = entry.id.toString().take(8)
            await("trace $label published", 30) { edt {
                val tab = window.contentManager.selectedContent ?: return@edt false
                tab.displayName.startsWith(key) && find<GoTraceChart>(tab.component) { it.isShowing && it.width > 0 }.size == 1
            } }
            val events = edt {
                val pane = requireNotNull(window.contentManager.selectedContent).component
                find<JComboBox<*>>(pane) { it.name == "Go trace views" }.single().selectedItem = "Summary"
                val table = find<JTable>(pane) { it.name == "Go trace events" }.single()
                (0 until table.rowCount).associate { table.getValueAt(it, 0).toString() to table.getValueAt(it, 1) as Int }
            }
            check(events.getOrDefault("Sync", 0) >= 2 && events.getOrDefault("StateTransition", 0) > 0)
            runs[label] = mapOf("events" to events, "command" to Files.readAllLines(dir.resolve("observed")))
            Files.delete(dir.resolve("observed"))
            shots[label] = traceShot(label)
        }
        try {
            for ((label, pattern) in listOf("test" to "^TestFirst$", "benchmark" to "^BenchmarkChoose$", "failure" to "^TestBroken$")) {
                execute(GoExecutionKind.TEST, traceLabel = "$activeCase-$label", tracing = true,
                    expectedExit = if (label == "failure") 1 else 0, customize = { cfg ->
                        cfg.targetKind = GoTargetKind.PACKAGE
                        cfg.directory = dir.toString()
                        cfg.pattern = pattern
                        if (label == "benchmark") {
                            cfg.testMode = GoTestMode.BENCHMARK
                            cfg.flags = "-benchtime=10x"
                        }
                        cfg.captureIntent(cfg.local, resetMissingBinding = true)
                        check(cfg.supportsGoTrace())
                    }, verify = { _, console -> check("See Go Trace." in console) })
                observe(label)
            }
            val app = Files.createDirectory(dir.resolve("traceapp"))
            Files.writeString(app.resolve("main.go"), """
                package main
                import ("flag"; "os"; "runtime/trace"; "path/filepath")
                func main() {
                    out := flag.String("record", "", "")
                    flag.Parse()
                    if flag.Arg(0)!="one value" || filepath.Base(*out)!="execution.trace" { panic("argv") }
                    f, err := os.Create(*out); if err != nil { panic(err) }
                    if err := trace.Start(f); err != nil { panic(err) }
                    trace.Stop()
                    if err := f.Close(); err != nil { panic(err) }
                    if err := os.WriteFile("../observed", []byte("-record=<private>\n"+flag.Arg(0)), 0600); err != nil { panic(err) }
                }
            """.trimIndent())
            val output = app.resolve("must-not-publish")
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-application", tracing = true, customize = { cfg ->
                cfg.directory = app.toString()
                cfg.arguments = "\"one value\""
                cfg.output = output.toString()
                check(!cfg.supportsGoTrace())
                cfg.applicationTraceFlag = "-record"
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
                check(cfg.supportsGoTrace())
            }, verify = { _, console -> check("See Go Trace." in console) })
            check(Files.notExists(output))
            observe("application")
            var child: ProcessHandle? = null
            var stage: Path? = null
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-stop", tracing = true, expectedExit = null,
                customize = { cfg ->
                    cfg.targetKind = GoTargetKind.PACKAGE
                    cfg.directory = dir.toString()
                    cfg.pattern = "^TestWait$"
                    cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, onStarted = { handler ->
                    val marker = dir.resolve("waiting")
                    await("traced test running", 60) {
                        val pid = if (Files.isRegularFile(marker)) Files.readString(marker).trim().toLongOrNull() else null
                        child = pid?.let { ProcessHandle.of(it).orElse(null) }
                        child?.isAlive == true
                    }
                    stage = Files.list(Path.of(System.getProperty("java.io.tmpdir"))).use { dirs -> dirs.filter {
                        it.fileName.toString().startsWith("openide-go-") && Files.isRegularFile(it.resolve("execution.trace"))
                    }.toList().single() }
                    edt { handler.destroyProcess() }
                }, verify = { _, console -> check("Go test execution stopped by user" in console && "See Go Trace." !in console) })
            await("traced child and staging removed", 30) {
                !requireNotNull(child).isAlive && Files.notExists(requireNotNull(stage))
            }
            val tabs = edt { window.contentManager.contentCount - original.size }
            val copies = store.list().size - before.size
            check(tabs == 4 && copies == 4)
            writeJson(traces.resolve("$activeCase-trace.json"), mapOf("runId" to runId, "runs" to runs, "shots" to shots,
                "stopCommand" to Files.readAllLines(dir.resolve("observed")), "childExited" to !requireNotNull(child).isAlive,
                "stagingRemoved" to Files.notExists(requireNotNull(stage)), "tabs" to tabs, "copies" to copies))
        } finally {
            edt {
                window.contentManager.contents.filter { it !in original }.forEach { window.contentManager.removeContent(it, true) }
                if (original.isEmpty()) window.hide()
            }
        }
    }

    private fun optimizations(assembly: Boolean) = coverageFixture { dir ->
        val file = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(dir.resolve("calc.go")))
        val window = edt { requireNotNull(com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow(GO_OPT)) }
        val sdk = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project)))
        val flag = if (assembly) "-S" else "-m=2"
        val args = listOf("build", "-gcflags=example.invalid/acceptance/${dir.fileName}=$flag", "-o", "control.bin", ".")
        val log = dir.resolve("control.txt")
        val process = ProcessBuilder(listOf(sdk.executable) + args).directory(dir.toFile()).redirectErrorStream(true)
            .redirectOutput(log.toFile()).apply { environment().apply { clear(); putAll(sdk.environment) } }.start()
        try { check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) }
        finally { goStopBoundedProcess(process) }
        check(Files.size(log) <= 8 * 1024 * 1024)
        val control = Files.readAllLines(log)
        Files.delete(log)
        Files.delete(dir.resolve("control.bin"))
        val shots = linkedMapOf<String, String>()
        val positions = linkedMapOf<String, Int>()
        val evidence = linkedMapOf<String, Any>("runId" to runId, "shots" to shots, "command" to args, "positions" to positions)
        val before = edt { window.contentManager.contents.toSet() }
        fun pane() = requireNotNull(window.contentManager.selectedContent).component
        fun grid(name: String) = find<JTable>(pane()) { it.name == name }.single()
        fun button(name: String) = find<JButton>(pane()) { it.text == name }.single()
        fun mode(value: String) {
            find<JComboBox<*>>(pane()) { it.itemCount > 0 && it.getItemAt(0) == "Escape" }.single().selectedItem = value
        }
        fun search() = find<JTextField>(pane()) { it.name == "Go optimization search" }.single()
        fun calls(n: Int) = find<JLabel>(pane()) { it.text?.contains("· $n inlined call") == true }.isNotEmpty()
        fun goto(label: String, expected: String) {
            edt { check(button("Go to Source").isEnabled); button("Go to Source").doClick(0) }
            await("opt goto $label", 20) { edt {
                val ed = FileEditorManager.getInstance(project).selectedTextEditor ?: return@edt false
                val offset = ed.caretModel.offset
                if (ed.virtualFile != file || offset != ed.document.text.indexOf(expected)) return@edt false
                positions[label] = offset
                true
            } }
        }
        fun choose(table: JTable, index: Int) {
            table.setRowSelectionInterval(index, index)
            table.scrollRectToVisible(table.getCellRect(index, 0, true))
        }
        try {
            edt {
                val action = requireNotNull(ActionManager.getInstance().getAction("OpenIDETools.GoOptimize"))
                val data = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project)
                    .add(CommonDataKeys.VIRTUAL_FILE, file).build()
                action.actionPerformed(AnActionEvent.createEvent(action, data, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
            }
            await("escape decisions", 90) { edt {
                find<JTable>(pane()) { it.name == "Go escape decisions" && it.rowCount >= 4 }.isNotEmpty()
            } }
            if (!assembly) {
                val left = "Go inlining decisions"
                val right = "Go inlining details"
                val escape = edt {
                    val table = grid("Go escape decisions")
                    val index = (0 until table.rowCount).single { table.getValueAt(it, 2) == "number escapes to heap" }
                    choose(table, index)
                    table.getValueAt(index, 1).toString()
                }
                check(control.any { "$escape: number escapes to heap" in it })
                shots["escape"] = traceShot("escape")
                goto("escape", "number :=")
                val step = edt {
                    val table = grid("Go escape flow")
                    val index = (0 until table.rowCount).single { "from return &number" in table.getValueAt(it, 1).toString() }
                    choose(table, index)
                    table.getValueAt(index, 0).toString()
                }
                check(control.any { "from return &number" in it && it.endsWith(step) })
                goto("return", "return &number")
                edt { mode("Inlining") }
                await("inlining count", 20) { edt { grid(left).rowCount > 5 && calls(2) } }
                edt {
                    check((0 until grid(left).rowCount).any {
                        grid(left).getValueAt(it, 0) == "Cannot inline" && grid(left).getValueAt(it, 2) == "Force"
                    })
                    search().text = "Small"
                }
                await("inlining filter", 20) { edt { grid(left).rowCount == 2 && calls(1) } }
                val call = edt {
                    val table = grid(left)
                    val index = (0 until table.rowCount).single { table.getValueAt(it, 0) == "Inlined call" }
                    choose(table, index)
                    table.getValueAt(index, 1).toString()
                }
                check(control.single { it.endsWith("inlining call to Small") }.contains("$call:"))
                shots["inlining"] = traceShot("inlining")
                goto("call", "(n)\n")
                val declaration = edt {
                    val table = grid(right)
                    val index = (0 until table.rowCount).single { table.getValueAt(it, 1) == "Declaration · Small" }
                    choose(table, index)
                    table.getValueAt(index, 0).toString()
                }
                check(control.any { "$declaration: can inline Small" in it })
                goto("declaration", "Small(n int)")
                evidence["locations"] = listOf(escape, step, call, declaration)
                evidence["cliCalls"] = control.count { ": inlining call to " in it }
                edt {
                    val doc = requireNotNull(FileDocumentManager.getInstance().getDocument(file))
                    val off = doc.text.indexOf("Small(n)\n")
                    check(off > 0)
                    WriteCommandAction.runWriteCommandAction(project, Runnable { doc.replaceString(off, off+5, "Force") })
                    check(!button("Go to Source").isEnabled)
                    FileDocumentManager.getInstance().saveDocument(doc)
                    button("Rerun").doClick(0)
                }
                await("updated inlining count", 90) { edt { grid(left).rowCount > 5 && calls(1) } }
                evidence["rerun"] = true
            } else {
                val name = "main.Use"
                val body = control.dropWhile { !it.startsWith("$name STEXT ") }.drop(1).takeWhile { it.startsWith("\t") }
                val cli = body.single { "\tCALL\tmain.Force(SB)" in it }
                check("calc.go:12)" in cli && body.none { "\tCALL\tmain.Small(SB)" in it })
                val offset = cli.trimStart().substringBefore(' ')
                fun listing() = grid("Go assembly listing")
                edt {
                    mode("Assembly")
                    button("Stop").doClick(0)
                    check(listing().rowCount == 0)
                    mode("Escape")
                    mode("Assembly")
                }
                await("assembly index", 100) { edt { listing().rowCount > 0 } }
                edt { find<JComboBox<*>>(pane()) { it.name == "Go assembly symbols" }.single().selectedItem = name }
                await("assembly symbol", 20) { edt {
                    val t = listing()
                    t.rowCount > 1 && (0 until t.rowCount).all { t.getValueAt(it, 0) == name }
                } }
                edt {
                    val t = listing()
                    check((0 until t.rowCount).none { t.getValueAt(it, 3) == "main.Small(SB)" })
                    check((0 until t.rowCount).any { t.getValueAt(it, 4) == "calc.go:7" })
                    search().text = "Force(SB)"
                }
                await("assembly call", 20) { edt { listing().rowCount == 1 } }
                val observed = edt {
                    val t = listing()
                    check(t.getValueAt(0, 1) == offset && t.getValueAt(0, 2) == "CALL" && t.getValueAt(0, 4) == "calc.go:12")
                    (0..4).map { t.getValueAt(0, it).toString() }
                }
                shots["assembly"] = traceShot("assembly")
                goto("instruction", "    return Force")
                edt { button("At caret").doClick(0) }
                await("source line instructions", 20) { edt {
                    val t = listing()
                    t.rowCount > 1 && (0 until t.rowCount).all { t.getValueAt(it, 4) == "calc.go:12" }
                } }
                val offsets = edt { val t = listing(); (0 until t.rowCount).map { t.getValueAt(it, 1).toString() } }
                val expected = body.filter { "calc.go:12)\t" in it && "\tPCDATA\t" !in it && "\tFUNCDATA\t" !in it }
                    .map { it.trimStart().substringBefore(' ') }
                check(offsets == expected)
                shots["line"] = traceShot("line")
                evidence.putAll(mapOf("call" to observed, "cliOffset" to offset, "offsets" to offsets,
                    "cliOffsets" to expected, "stopped" to true, "inlineBodyLine" to 7))
            }
            writeJson(traces.resolve("$activeCase-opt.json"), evidence)
        } finally {
            edt {
                window.contentManager.contents.filterNot { it in before }.forEach { window.contentManager.removeContent(it, true) }
                if (before.isEmpty()) window.hide()
            }
        }
    }

    private fun traceAnalysis() = coverageFixture { dir ->
        val manager = com.intellij.openapi.wm.ToolWindowManager.getInstance(project)
        val window = edt { requireNotNull(manager.getToolWindow(GO_TRACE)) }
        val profiles = edt { requireNotNull(manager.getToolWindow(GO_PROFILES)) }
        val original = edt { listOf(window, profiles).associateWith { it.contentManager.contents.toSet() } }
        val store = goTraceStore(project)
        val prior = store.list()
        val shots = linkedMapOf<String, String>()
        val sdk = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project)))
        val file = dir.resolve("calc_test.go")
        val source = dir.resolve("control.trace")
        val args = listOf("test", "-run=^TestTrace$", "-trace=control.trace", "-o", "control.test", ".")
        coverageCli(dir, args)
        val reference = GoTrace.read(source, sdk, dir)
        val model = GoTraceTimeline.build(reference.events)
        val region = model.filter(null, "Region").flatMap { it.spans }.single { it.title == "blocked" }
        val waits = model.filter(region.goroutine, "Waiting").single().spans
        val index = waits.indexOfFirst { span ->
            span.title.contains("chan receive") && span.event.transitionStack.any { it.file.endsWith("calc_test.go") && it.line == 9 }
        }
        check(index >= 0 && model.recordedMillis > 0)
        fun pane() = requireNotNull(window.contentManager.selectedContent).component
        fun chart() = find<GoTraceChart>(pane()) { it.isShowing && it.width > 0 }.singleOrNull()
        fun combo(name: String) = find<JComboBox<*>>(pane()) { it.name == "Go trace $name" }.single()
        fun click(label: String) = find<JButton>(pane()) { it.isShowing && it.text == label && it.isEnabled }.single().doClick(0)
        fun details() = find<JLabel>(pane()) { it.name == "Go trace details" }.single().text
        fun select(state: String, position: Int) {
            val previous = edt {
                val old = chart()
                val id = find<JTextField>(pane()) { it.name == "Go trace goroutine" }.single()
                id.text = region.goroutine.toString()
                combo("state").selectedItem = "Running"
                combo("state").selectedItem = state
                old
            }
            await("filtered $state", 20) { edt { chart()?.let { it !== previous } == true } }
            edt {
                val c = requireNotNull(chart())
                repeat(position + 1) { c.actionMap.get("RIGHT").actionPerformed(java.awt.event.ActionEvent(c, 0, "RIGHT")) }
            }
        }
        try {
            edt { importGoTrace(project, source) }
            await("imported trace", 40) { edt { window.contentManager.selectedContent != null && chart() != null } }
            val item = store.list().single { it !in prior }
            check(store.read(item.id).contentEquals(reference.bytes))
            val width = edt { requireNotNull(chart()).width.also { click("+") } }
            await("trace zoom", 10) { edt { (chart()?.width ?: 0) > width } }
            edt { click("Fit") }
            select("Region", 0)
            check(edt { "blocked" in details() })
            shots["region"] = traceShot("region")
            select("Waiting", index)
            val wait = waits[index]
            edt {
                check("chan receive" in details() && "${wait.duration} ns" in details())
                val stack = combo("stack")
                stack.selectedIndex = wait.event.transitionStack.indexOfFirst { it.file.endsWith("calc_test.go") && it.line == 9 }
                click("Go to Source")
            }
            var line = 0
            await("trace source line", 20) { edt {
                val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return@edt false
                line = editor.caretModel.logicalPosition.line + 1
                editor.virtualFile?.goCoveragePath() == file && line == 9
            } }
            shots["source"] = traceShot("source")
            Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(model.recordedMillis + 60_000))
            edt { click("Go to Source") }
            await("newer trace source rejected", 20) { edt { details().startsWith("Source was edited") } }
            shots["stale"] = traceShot("stale")
            edt { showGoProfileHistory(project, trace = true) }
            fun records() = find<JTable>(pane()) { it.name == "Go trace records" && it.isShowing }.singleOrNull()
            await("trace history", 20) { edt { records()?.rowCount == prior.size + 1 } }
            edt {
                val table = requireNotNull(records())
                val row = (0 until table.rowCount).single { table.getValueAt(it, 0).toString().startsWith(item.id.toString().take(8)) }
                table.setRowSelectionInterval(row, row)
            }
            shots["history"] = traceShot("history")
            edt { click("Open") }
            await("trace reopened", 40) { edt {
                window.contentManager.contentCount == original.getValue(window).size + 3 && chart() != null
            } }
            check(store.list().size == prior.size + 1)
            val observed = linkedMapOf<String, Any>()
            val copies = goProfileStore(project)
            val results = linkedMapOf<GoTraceProfile, GoPprof>()
            for (kind in GoTraceProfile.entries) {
                val flag = kind.flag
                val command = listOf("tool", "trace", "-pprof=$flag", source.fileName.toString())
                val target = dir.resolve("$flag.pb")
                val process = ProcessBuilder(listOf(sdk.executable) + command).directory(dir.toFile())
                    .redirectOutput(target.toFile()).apply { environment().apply { clear(); putAll(sdk.environment) } }.start()
                try { check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0) }
                finally { goStopBoundedProcess(process) }
                val cli = GoPprof.read(target)
                edt { window.show() }
                await("trace selector $flag", 20) { edt { chart() != null && combo("profiles").isEnabled } }
                edt { combo("profiles").selectedItem = kind }
                fun selected() = requireNotNull(profiles.contentManager.selectedContent).component
                await("derived $flag", 40) { edt {
                    profiles.contentManager.selectedContent?.let {
                        it.displayName.startsWith(kind.toString()) && it.component.isShowing
                    } == true
                } }
                val entry = copies.list().single { it.origin?.id == item.id && it.origin.kind == kind }
                val data = copies.read(entry.id)
                check(data.metrics == cli.metrics && data.samples.size == cli.samples.size)
                results[kind] = data
                val totals = edt {
                    find<JComboBox<*>>(selected()) { it.name == "Go profile views" }.single().selectedItem = "Summary"
                    val table = find<JTable>(selected()) { it.name == "Go profile totals" }.single()
                    (0 until table.rowCount).map { row -> (0..2).map { table.getValueAt(row, it) } }
                }
                check(totals == cli.metrics.map { listOf(it.name, it.total, it.unit) })
                observed[flag] = mapOf("command" to command, "totals" to totals, "samples" to data.samples.size,
                    "cli" to cli.metrics.map { listOf(it.name, it.total, it.unit) }, "traceId" to entry.origin?.id.toString())
                shots[flag] = traceShot(flag)
            }
            val sync = results.getValue(GoTraceProfile.SYNC)
            val incompatible = compatibleGoMetrics(sync, results.getValue(GoTraceProfile.SCHED)).isEmpty()
            check(incompatible)
            val target = dir.resolve("export.trace")
            exportGoRecording(target, goTraceStore(project).read(item.id))
            store.delete(item.id)
            check(store.list() == prior && Files.mismatch(source, target) == -1L)
            writeJson(traces.resolve("$activeCase-trace.json"), mapOf("runId" to runId, "shots" to shots, "command" to args,
                "traceId" to item.id.toString(), "profiles" to observed, "incompatible" to incompatible,
                "region" to region.title, "wait" to wait.title, "duration" to wait.duration, "line" to line,
                "stale" to true, "reopened" to true, "deletedCopy" to (store.list() == prior), "exportMatches" to (Files.mismatch(source, target) == -1L)))
        } finally {
            edt {
                for ((tool, initial) in original) {
                    tool.contentManager.contents.filter { it !in initial }.forEach { tool.contentManager.removeContent(it, true) }
                    if (initial.isEmpty()) tool.hide()
                }
            }
        }
    }

    private fun profiling() = coverageFixture { dir ->
        val window = edt { requireNotNull(com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow(GO_PROFILES)) }
        val original = edt { window.contentManager.contents.toSet() }
        val rows = linkedMapOf<String, List<String>>()
        fun observe(label: String, expected: String) {
            await("Go Profiles tab $label", 30) { edt {
                val manager = window.contentManager
                val selected = manager.selectedContent ?: return@edt false
                if (manager.contentCount != original.size + rows.size + 1 || selected in original) return@edt false
                val selector = find<JComboBox<*>>(selected.component) { it.name == "Go profile views" }.singleOrNull() ?: return@edt false
                selector.selectedItem = "Summary"
                val table = find<JTable>(selected.component) { it.isShowing && it.name == "Go profile totals" }.singleOrNull() ?: return@edt false
                val names = (0 until table.rowCount).map { table.getValueAt(it, 0).toString() }
                if (expected !in names) return@edt false
                rows[label] = names
                true
            } }
            screenshot("$activeCase-$label-observed", null)
        }
        try {
            for (kind in listOf(GoProfileKind.CPU, GoProfileKind.MEMORY)) {
                val benchmark = kind == GoProfileKind.CPU
                execute(GoExecutionKind.TEST, traceLabel = "$activeCase-${kind.name}", profile = true,
                    customize = { cfg ->
                        cfg.targetKind = GoTargetKind.PACKAGE
                        cfg.directory = dir.toString()
                        cfg.target = "."
                        cfg.profileKind = kind
                        cfg.testMode = if (benchmark) GoTestMode.BENCHMARK else GoTestMode.TEST
                        cfg.pattern = if (benchmark) "^BenchmarkChoose$" else "^TestFirst$"
                        cfg.flags = if (benchmark) "-benchtime=250ms" else ""
                        cfg.captureIntent(cfg.local, resetMissingBinding = true)
                        check(cfg.supportsGoProfile())
                        val xml = org.jdom.Element("configuration")
                        cfg.writeExternal(xml)
                        check(xml.getAttributeValue("goProfileKind") == kind.name)
                    }, verify = { _, console -> check("Go profiling: $kind," in console) })
                observe(kind.name, kind.metric)
            }
            GoBuildArtifact.create(dir, "", "").use { stage ->
                val path = GoProfileKind.BLOCK.output(stage.directory)
                coverageCli(dir, listOf("test", "-run=^TestFirst$", "-o", stage.file.toString(), "-blockprofile=$path", "."))
                edt { importGoProfile(project, path) }
                observe("import", "delay")
            }
            val views = profileViews(dir, window)
            var child: ProcessHandle? = null
            var stage: Path? = null
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-stop", profile = true, expectedExit = null,
                customize = { cfg ->
                    cfg.targetKind = GoTargetKind.PACKAGE
                    cfg.directory = dir.toString()
                    cfg.target = "."
                    cfg.pattern = "^TestWait$"
                    cfg.profileKind = GoProfileKind.CPU
                    cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, onStarted = { handler ->
                    val marker = dir.resolve("waiting")
                    await("profiled test running", 60) {
                        val pid = if (Files.isRegularFile(marker)) Files.readString(marker).trim().toLongOrNull() else null
                        child = pid?.let { ProcessHandle.of(it).orElse(null) }
                        child?.isAlive == true
                    }
                    val temp = Path.of(System.getProperty("java.io.tmpdir"))
                    stage = Files.list(temp).use { dirs -> dirs.filter {
                        it.fileName.toString().startsWith("openide-go-") && Files.isRegularFile(GoProfileKind.CPU.output(it))
                    }.toList().single() }
                    edt { handler.destroyProcess() }
                }, verify = { _, console ->
                    check("Go test execution stopped by user" in console && "See Go Profiles." !in console)
                })
            await("profiled child and staging removed", 30) {
                !requireNotNull(child).isAlive && Files.notExists(requireNotNull(stage))
            }
            check(edt { window.contentManager.contentCount == original.size + rows.size && goSuites().isEmpty() })
            val stoppedTabs = edt { window.contentManager.contentCount - original.size }
            val management = profileManagement(dir, window)
            writeJson(traces.resolve("$activeCase-pprof.json"), mapOf("runId" to runId, "metrics" to rows, "views" to views,
                "childExited" to !requireNotNull(child).isAlive, "stagingRemoved" to Files.notExists(requireNotNull(stage)),
                "tabCountAfterStop" to stoppedTabs, "management" to management))
        } finally {
            edt {
                val manager = window.contentManager
                manager.contents.filter { it !in original }.forEach { manager.removeContent(it, true) }
                if (original.isEmpty()) window.hide()
            }
        }
    }

    private fun coverageModes(build: Boolean) = coverageFixture { dir ->
        val options = com.intellij.coverage.CoverageOptionsProvider.getInstance(project)
        edt { options.setOptionsToReplace(com.intellij.coverage.CoverageOptionsProvider.IGNORE_SUITE) }
        val rows = GoCoverageMode.entries.map { mode ->
            val kind = if (build) GoExecutionKind.BUILD else GoExecutionKind.TEST
            val suite = coverageRun(dir, mode.name, kind, mode = mode)
            val actual = requireNotNull(coverageLoad(suite).merged)
            val reference = root.resolve("$activeCase-$mode-cli.out")
            if (build) {
                val stage = Files.createTempDirectory(root, "cov-cli-")
                try {
                    val binary = stage.resolve("app")
                    val raw = Files.createDirectory(stage.resolve("raw"))
                    coverageCli(dir, listOf("build", "-cover", "-covermode=${mode.name.lowercase()}", "-o", binary.toString(), "."))
                    val child = ProcessBuilder(binary.toString()).directory(dir.toFile()).apply { environment()["GOCOVERDIR"] = raw.toString() }.start()
                    try { check(child.waitFor(20, TimeUnit.SECONDS) && child.exitValue() == 0) }
                    finally { if (child.isAlive) child.destroyForcibly() }
                    coverageCli(dir, goCoverageTextFormat(raw, reference))
                } finally { stage.toFile().deleteRecursively() }
            } else coverageCli(dir, listOf("test", "-count=1", "-run=^TestFirst$", "-covermode=${mode.name.lowercase()}", "-coverprofile=$reference", "."))
            val expected = GoCoverageProfile.read(reference)
            val profile = coverageLoad(suite).parts.single().profile
            check(profile.files == expected.files && profile.mode == mode)
            check(actual.statistics == GoCoverageStats(if (build) 3 else 2, 5))
            check(edt { project.getService(GoCoverageDisplay::class.java).shown(null) == null })
            mapOf("mode" to mode.name, "covered" to actual.statistics.covered, "total" to actual.statistics.total,
                "referenceCovered" to expected.statistics.covered, "referenceTotal" to expected.statistics.total,
                "blocks" to expected.files.values.sumOf { it.size }, "sha" to goCoverageFingerprint(coverageLoad(suite).parts.single().bytes))
        }
        coverageEvidence(mapOf("kind" to if (build) "BUILD" else "TEST", "runs" to rows, "ignored" to edt { goSuites().size }))
    }

    private fun coverageHistory() = coverageFixture { dir ->
        val opts = com.intellij.coverage.CoverageOptionsProvider.getInstance(project)
        val manager = com.intellij.coverage.CoverageDataManager.getInstance(project)
        val first = coverageRun(dir, "first")
        await("first report applied", 30) { edt {
            project.getService(GoCoverageDisplay::class.java).shown(null)?.let {
                it.bundle.contains(first) && it.view.total == GoCoverageStats(2, 5)
            } == true
        } }
        edt { opts.setOptionsToReplace(com.intellij.coverage.CoverageOptionsProvider.ADD_SUITE) }
        val second = coverageRun(dir, "second", pattern = "^TestSecond$")
        await("added suite union", 30) { edt {
            project.getService(GoCoverageDisplay::class.java).shown(null)?.let { it.bundle.suites.size == 2 && it.view.total.covered == 3L } == true
        } }
        val reports = listOf(first, second).map { requireNotNull(coverageLoad(it).merged) }
        check(reports.all { it.statistics == GoCoverageStats(2, 5) })
        val combined = reports.first().merge(reports.last())
        check(combined.statistics == GoCoverageStats(3, 5))
        val delta = reports.first().compareToRun(reports.last())
        check(delta.points == 0.0 && delta.missed.size == 1)
        val files = listOf(first, second).map { Path.of(it.coverageDataFileName) }
        val hashes = files.map { goCoverageFingerprint(Files.readAllBytes(it)) }
        val job = GoReportJob(project, com.intellij.openapi.progress.EmptyProgressIndicator())
        val original = root.resolve("$activeCase-original.out")
        val merged = root.resolve("$activeCase-merged.out")
        val html = root.resolve("$activeCase.html")
        job.write(original, job.load(first).parts.single().bytes)
        job.write(merged, combined.export().toByteArray())
        job.html(combined, html)
        check("60.0%" in coverageCli(dir, listOf("tool", "cover", "-func=$merged")))
        check("40.0%" in coverageCli(dir, listOf("tool", "cover", "-func=$original")))
        check("Choose" in Files.readString(html))
        job.importProfile(original, dir)
        val imported = awaitGoSuite(setOf(first, second), original.fileName.toString())
        await("import shown individually", 30) { edt { project.getService(GoCoverageDisplay::class.java).shown(null)?.bundle?.contains(imported) == true } }
        check(coverageLoad(imported).imported && coverageLoad(imported).merged == null)
        val rawPath = Path.of(imported.coverageDataFileName)
        edt { manager.activeSuites().filter { it.contains(imported) }.forEach(manager::closeSuitesBundle) }
        check(Files.exists(rawPath) && edt { imported in goSuites() })
        edt { manager.unregisterCoverageSuite(imported) }
        check(Files.exists(rawPath) && Files.exists(original) && edt { imported !in goSuites() })
        job.display.store.delete(rawPath)
        check(!Files.exists(rawPath) && Files.exists(original))
        check(files.zip(hashes).all { (path, hash) -> goCoverageFingerprint(Files.readAllBytes(path)) == hash })
        coverageShow(first, second)
        coverageEvidence(mapOf("individual" to reports.map { it.statistics.covered }, "combined" to combined.statistics.covered, "total" to combined.statistics.total,
            "points" to delta.points, "newMisses" to delta.missed.size, "originalSha" to goCoverageFingerprint(Files.readAllBytes(original)),
            "mergedSha" to goCoverageFingerprint(Files.readAllBytes(merged)), "htmlBytes" to Files.size(html),
            "registered" to edt { goSuites().size }, "removedPreserved" to Files.exists(original), "deletedCopy" to !Files.exists(rawPath)))
    }

    private fun coverageEditor() = coverageFixture { dir ->
        val file = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir.resolve("calc.go"))).also {
            OpenFileDescriptor(project, it).navigate(true)
        } }
        awaitEditorSession()
        val suite = coverageRun(dir, "editor")
        val snapshot = coverageShow(suite)
        val path = file.toNioPath()
        val expected = snapshot.projection.markers.getValue(path)
        val editor = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor) }
        fun markerLines() = editor.markupModel.allHighlighters.filter {
            it.isValid && it.lineMarkerRenderer is com.intellij.coverage.CoverageLineMarkerRenderer
        }.map { editor.document.getLineNumber(it.startOffset) }.sorted()
        await("actual editor coverage markers", 30) { edt { markerLines() == expected.keys.toList() } }
        check(expected.values.any { it.status == com.intellij.rt.coverage.data.LineCoverage.PARTIAL.toInt() })
        check(expected.values.any { it.status == com.intellij.rt.coverage.data.LineCoverage.NONE.toInt() })
        val fileStats = edt { project.getService(GoCoverageDisplay::class.java).getFileCoverageInformationString(project, file, snapshot.bundle,
            com.intellij.coverage.CoverageDataManager.getInstance(project)) }
        check(fileStats == "50.0% (2/4)")
        val view = edt { requireNotNull(com.intellij.coverage.view.CoverageViewManager.getInstance(project).getView(snapshot.bundle)) }
        val visible = edt { view.isShowing }
        check(visible)
        screenshot("$activeCase-markers", null)
        val old = edt { editor.document.text }
        edt { WriteCommandAction.runWriteCommandAction(project) { editor.document.insertString(0, "// stale\n") } }
        await("stale editor stripes removed", 30) { edt { markerLines().isEmpty() } }
        val stale = edt { project.getService(GoCoverageDisplay::class.java).shown(null)?.current(file) == null }
        check(stale)
        edt { WriteCommandAction.runWriteCommandAction(project) { editor.document.setText(old) }; FileDocumentManager.getInstance().saveDocument(editor.document) }
        // Restoring LF text may change CRLF on disk. The original profile must remain available either way.
        val raw = project.getService(GoCoverageDisplay::class.java).store.load(Path.of(suite.coverageDataFileName)) { null }
        coverageEvidence(mapOf("lines" to expected.keys.toList(), "statuses" to expected.values.map { it.status },
            "fileStats" to requireNotNull(fileStats), "viewVisible" to visible, "staleHidden" to stale,
            "savedProfiles" to raw.parts.size))
    }

    private fun coverageFailure() = coverageFixture { dir ->
        val options = com.intellij.coverage.CoverageOptionsProvider.getInstance(project)
        val first = coverageRun(dir, "initial", pattern = "^TestAll$")
        check(coverageLoad(first).merged?.statistics == GoCoverageStats(5, 5))
        val zero = coverageRun(dir, "zero", pattern = "^TestNone$")
        check(coverageLoad(zero).merged?.statistics == GoCoverageStats(0, 5))
        val failed = coverageRun(dir, "failed", pattern = "^TestBroken$", expectedExit = 1)
        val incomplete = coverageLoad(failed)
        check(incomplete.merged == null && !incomplete.parts.single().report.complete)
        edt { options.setOptionsToReplace(com.intellij.coverage.CoverageOptionsProvider.IGNORE_SUITE) }
        val before = edt { goSuites().toSet() }
        fun staging() = Files.list(Path.of(System.getProperty("java.io.tmpdir"))).use { paths ->
            paths.filter { it.fileName.toString().startsWith("openide-go-") && Files.isDirectory(it) }.toList().toSet()
        }
        val initialStaging = staging()
        var stoppedPid: Long? = null
        var stopStaging = emptySet<Path>()
        fun negative(label: String, pattern: String, flags: String, stop: Boolean) {
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-$label", expectedExit = if (stop) null else 1, coverage = true,
                customize = { cfg ->
                    cfg.target = "."; cfg.targetKind = GoTargetKind.PACKAGE; cfg.directory = dir.toString()
                    cfg.pattern = pattern; cfg.flags = flags; cfg.coveragePolicy = GoCoveragePolicy()
                    cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, onStarted = { handler ->
                    if (stop) {
                        val marker = dir.resolve("waiting")
                        await("coverage test entered", 60) {
                            stoppedPid = if (Files.isRegularFile(marker)) Files.readString(marker).trim().toLongOrNull() else null
                            stoppedPid?.let { ProcessHandle.of(it).map { child -> child.isAlive }.orElse(false) } == true
                        }
                        stopStaging = staging() - initialStaging
                        check(stopStaging.any { stage -> Files.list(stage).use { paths ->
                            paths.anyMatch { it.fileName.toString().startsWith("coverage-") }
                        } })
                        edt { handler.destroyProcess() }
                    }
                }, verify = { exit, console ->
                    if (stop) {
                        // Go may propagate the signal exit from the child instead of the runner's cancellation code.
                        check(exit in setOf(1, 137, 143)) { "Unexpected Stop exit $exit" }
                        check("Go test execution stopped by user" in console && "Go execution canceled" in console &&
                            "Go Coverage: no complete result for this run." in console)
                    }
                })
            check(edt { goSuites().toSet() } == before)
        }
        negative("conflict", "^TestFirst$", "-covermode=count", false)
        val invalid = dir.resolve("broken.go")
        Files.writeString(invalid, "package main\nfunc broken( {")
        edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)).refresh(false, true) }
        try { negative("compile", "^TestFirst$", "", false) }
        finally {
            Files.delete(invalid)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir)).refresh(false, true) }
        }
        negative("stop", "^TestWait$", "", true)
        val pid = requireNotNull(stoppedPid)
        await("stopped coverage child and private staging removed", 30) {
            ProcessHandle.of(pid).map { !it.isAlive }.orElse(true) && stopStaging.all { Files.notExists(it) }
        }
        check(staging() == initialStaging)
        coverageEvidence(mapOf("full" to coverageLoad(first).parts.single().profile.statistics.covered,
            "zero" to coverageLoad(zero).parts.single().profile.statistics.covered,
            "total" to 5, "partialExit" to 1, "completeParts" to incomplete.parts.count { it.report.complete },
            "unchangedHistory" to edt { goSuites().toSet() == before }, "stopEntered" to Files.exists(dir.resolve("waiting")),
            "childExited" to ProcessHandle.of(pid).map { !it.isAlive }.orElse(true),
            "stagingRemoved" to stopStaging.all { Files.notExists(it) }))
    }


    private fun coverageParallelSpecial() = coverageFixture { dir ->
        val benchmark = coverageRun(dir, "benchmark", pattern = "^BenchmarkChoose$", mode = GoCoverageMode.COUNT,
            flags = "-benchtime=1x") { it.testMode = GoTestMode.BENCHMARK }
        val corpus = coverageRun(dir, "corpus", pattern = "FuzzChoose/seed#0") { it.testMode = GoTestMode.FUZZ }
        val benchmarkStats = requireNotNull(coverageLoad(benchmark).merged).statistics
        val corpusStats = requireNotNull(coverageLoad(corpus).merged).statistics
        check(benchmarkStats == GoCoverageStats(2, 5) && corpusStats == GoCoverageStats(2, 5))
        var newest: GoVisualSuite? = null
        val older = coverageRun(dir, "slow", pattern = "^TestSlow$", onStarted = {
            await("older Go test waiting", 60) { Files.exists(dir.resolve("slow")) }
            newest = coverageRun(dir, "newest", pattern = "^TestAll$")
            await("newest coverage shown while old test is waiting", 30) { edt {
                project.getService(GoCoverageDisplay::class.java).shown(null)?.bundle?.contains(requireNotNull(newest)) == true
            } }
            Files.writeString(dir.resolve("release"), "go")
        })
        val newSuite = requireNotNull(newest)
        check(coverageLoad(older).merged?.statistics == GoCoverageStats(2, 5))
        check(coverageLoad(newSuite).merged?.statistics == GoCoverageStats(5, 5))
        val active = edt { project.getService(GoCoverageDisplay::class.java).shown(null)?.bundle?.suites?.singleOrNull() }
        val activeLatest = active == newSuite
        check(activeLatest)
        coverageEvidence(mapOf("benchmark" to benchmarkStats.covered, "corpus" to corpusStats.covered,
            "older" to requireNotNull(coverageLoad(older).merged).statistics.covered,
            "latest" to requireNotNull(coverageLoad(newSuite).merged).statistics.covered,
            "total" to 5, "distinct" to listOf(benchmark, corpus, older, newSuite).map { it.coverageDataFileName }.distinct().size,
            "activeLatest" to activeLatest))
    }

    private fun coverageSettings() {
        val original = GoCoverageSettings.get().state.copy()
        val draft = original.copy(policy = GoCoveragePolicy(GoCoverageMode.COUNT, GoCoverageScope.CUSTOM, "./...").encode(), high = 90, low = 40)
        try {
            fun edit(accept: Boolean) {
                withSettings(GoCoverageConfigurable(), "GoTools.Coverage", {
                    find<JComboBox<*>>(it) { box -> (0 until box.itemCount).map { i -> box.getItemAt(i).toString() } == listOf("Auto", "Set", "Count", "Atomic") }.isNotEmpty()
                }, accept = accept) { dialog ->
                    ui {
                        find<JComboBox<*>>(dialog) { it.itemCount == 4 && it.getItemAt(0) == "Auto" }.single().selectedItem = "Count"
                        find<JComboBox<*>>(dialog) { it.itemCount == 5 && it.getItemAt(0) == GoCoverageScope.TESTED }.single().selectedItem = GoCoverageScope.CUSTOM
                        fun set(name: String, value: String) {
                            find<JTextField>(dialog) { it.accessibleContext.accessibleName == name }.single().text = value
                        }
                        set("Custom -coverpkg", "./...")
                        set("High coverage from (%)", "90")
                        set("Low coverage below (%)", "40")
                    }
                    screenshot("$activeCase-${if (accept) "apply" else "cancel"}", null)
                    check(GoCoverageSettings.get().state == original)
                }
                check(GoCoverageSettings.get().state == if (accept) draft else original)
            }
            edit(false); edit(true)
            withRegisteredSettings("Coverage", { dialog ->
                find<JComboBox<*>>(dialog) { it.itemCount == 4 && it.getItemAt(0) == "Auto" }.isNotEmpty()
            }, open = { ShowSettingsUtil.getInstance().showSettingsDialog(project, GoCoverageConfigurable::class.java) }) { dialog ->
                check(ui { find<JComboBox<*>>(dialog) { it.itemCount == 4 && it.getItemAt(0) == "Auto" }.single().selectedItem == "Count" })
                screenshot("$activeCase-registered", null)
            }
            coverageEvidence(mapOf("policy" to GoCoverageSettings.get().state.policy,
                "high" to GoCoverageSettings.get().state.high, "low" to GoCoverageSettings.get().state.low,
                "registered" to true))
        } finally { edt { GoCoverageSettings.get().loadState(original) } }
    }


    private fun coverageChooser() = coverageFixture { dir ->
        val options = com.intellij.coverage.CoverageOptionsProvider.getInstance(project)
        val manager = com.intellij.coverage.CoverageDataManager.getInstance(project)
        edt { options.setOptionsToReplace(com.intellij.coverage.CoverageOptionsProvider.IGNORE_SUITE) }
        val first = coverageRun(dir, "chooser-first")
        val second = coverageRun(dir, "chooser-second", pattern = "^TestSecond$")
        fun open(): Pair<Dialog, FutureTask<Unit>> {
            val existing = visibleWindows()
            val task = postModal {
                val action = requireNotNull(ActionManager.getInstance().getAction("SwitchCoverage"))
                val event = AnActionEvent.createEvent(action, SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build(),
                    null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
                action.actionPerformed(event)
            }
            return awaitDialog("Choose Coverage Suite to Display", existing) to task
        }
        val (dialog, task) = open()
        val tree = ui { find<com.intellij.ui.CheckboxTree>(dialog) { true }.single() }
        val rows = ui {
            (0 until tree.rowCount).mapNotNull { row ->
                val node = tree.getPathForRow(row)?.lastPathComponent as? com.intellij.ui.CheckedTreeNode ?: return@mapNotNull null
                (node.userObject as? GoVisualSuite)?.let { it to tree.getPathForRow(row) }
            }
        }
        check(rows.map { it.first }.toSet() == setOf(first, second))
        for ((_, path) in rows) {
            val point = ui {
                tree.scrollPathToVisible(path)
                val bounds = requireNotNull(tree.getPathBounds(path))
                java.awt.Point(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2).also {
                    SwingUtilities.convertPointToScreen(it, tree)
                }
            }
            robot.mouseMove(point.x, point.y)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            robot.waitForIdle()
            check(ui { tree.selectionPath == path })
            val node = path.lastPathComponent as com.intellij.ui.CheckedTreeNode
            if (!ui { node.isChecked }) {
                robot.keyPress(java.awt.event.KeyEvent.VK_SPACE); robot.keyRelease(java.awt.event.KeyEvent.VK_SPACE)
                robot.waitForIdle()
            }
            check(ui { node.isChecked })
        }
        screenshot("$activeCase-selected", null)
        click(dialogButton(dialog, "Show Selected"))
        task.get(30, TimeUnit.SECONDS)
        await("chooser combined native suite", 30) { edt {
            project.getService(GoCoverageDisplay::class.java).shown(null)?.let {
                it.bundle.suites.toSet() == setOf(first, second) && it.view.total == GoCoverageStats(3, 5)
            } == true
        } }
        screenshot("$activeCase-combined", null)
        val (close, closeTask) = open()
        val button = ui { find<AbstractButton>(close) { it.text.replace("&", "").trim() == "No Coverage" }.single() }
        click(button)
        closeTask.get(30, TimeUnit.SECONDS)
        await("No Coverage closed native bundle", 20) { edt { manager.activeSuites().none { it.contains(first) || it.contains(second) } } }
        coverageEvidence(mapOf("rows" to rows.size, "selected" to 2, "combined" to 3, "total" to 5,
            "hidden" to edt { manager.activeSuites().none { it.contains(first) || it.contains(second) } },
            "retained" to listOf(first, second).count { Files.isRegularFile(Path.of(it.coverageDataFileName)) }))
    }


    private fun coverageImportDelete() = coverageFixture { dir ->
        val options = com.intellij.coverage.CoverageOptionsProvider.getInstance(project)
        val manager = com.intellij.coverage.CoverageDataManager.getInstance(project)
        edt { options.setOptionsToReplace(com.intellij.coverage.CoverageOptionsProvider.IGNORE_SUITE) }
        val original = root.resolve("$activeCase-coverage.out")
        coverageCli(dir, listOf("test", "-count=1", "-run=^TestFirst$", "-coverprofile=$original", "."))
        val hash = goCoverageFingerprint(Files.readAllBytes(original))
        fun dispatch(id: String): FutureTask<Unit> = postModal {
            val action = requireNotNull(ActionManager.getInstance().getAction(id))
            val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
            action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
        }
        fun importPath(path: Path): GoVisualSuite {
            val before = edt { goSuites().toSet() }
            val existing = visibleWindows()
            // The Go subprocess created this entry outside the project tree.
            check(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)?.goCoveragePath() == path)
            val task = dispatch("OpenIDETools.GoImportCoverage")
            // The location can initially be empty. Wait for actual tree content, not a loading placeholder.
            fun location(dialog: Dialog) = find<JTextField>(dialog) { it.isEditable && it.isEnabled }.singleOrNull()
            fun resolved(node: javax.swing.tree.TreePath): Path? {
                val nio = com.intellij.openapi.fileChooser.universal.NioFileSystemTree.getNioPath(node)
                val vfs = com.intellij.openapi.fileChooser.ex.FileSystemTreeImpl.getVirtualFile(node)
                return goAbsoluteHostPath(nio?.toString() ?: vfs?.path)
            }
            val chooser = awaitDialog("Import Go Coverage Profile or GOCOVERDIR", existing) { dialog ->
                val tree = find<JTree>(dialog) { true }.singleOrNull() ?: return@awaitDialog false
                location(dialog) != null && (tree.selectionPath?.let(::resolved) != null ||
                    (1 until tree.rowCount).any { row -> tree.getPathForRow(row)?.let(::resolved) != null })
            }
            val field = ui { requireNotNull(location(chooser)) }
            val tree = ui { find<JTree>(chooser) { true }.single() }
            ui { field.requestFocusInWindow(); field.text = path.toString() }
            await("native report chooser selected ${path.fileName}", 15) { ui {
                val selection = tree.selectionPaths?.singleOrNull() ?: return@ui false
                val ok = dialogButtonOnEdt(chooser, "OK") ?: return@ui false
                resolved(selection) == path && ok.isEnabled && GoAcceptanceGeometry.hitTarget(chooser, ok)
            } }
            screenshot("$activeCase-${path.fileName}-chooser", null)
            click(dialogButton(chooser, "OK"))
            task.get(30, TimeUnit.SECONDS)
            val suite = awaitGoSuite(before, path.fileName.toString())
            await("import selected", 30) { edt { project.getService(GoCoverageDisplay::class.java).shown(null)?.bundle?.contains(suite) == true } }
            return suite
        }
        val text = importPath(original)
        check(coverageLoad(text).imported && coverageLoad(text).parts.single().profile.statistics == GoCoverageStats(2, 5))
        val stage = Files.createTempDirectory(root, "cov-import-")
        val binary = stage.resolve("app")
        val raw = Files.createDirectory(stage.resolve("raw"))
        coverageCli(dir, listOf("build", "-cover", "-o", binary.toString(), "."))
        val child = ProcessBuilder(binary.toString()).directory(dir.toFile()).apply { environment()["GOCOVERDIR"] = raw.toString() }.start()
        try { check(child.waitFor(20, TimeUnit.SECONDS) && child.exitValue() == 0) }
        finally { if (child.isAlive) child.destroyForcibly() }
        val rawSuite = importPath(raw)
        check(coverageLoad(rawSuite).imported && coverageLoad(rawSuite).parts.single().profile.statistics == GoCoverageStats(3, 5))
        val saved = Path.of(rawSuite.coverageDataFileName)
        fun delete(confirm: Boolean) {
            val existing = visibleWindows()
            val task = dispatch("OpenIDETools.GoDeleteCoverage")
            val picker = awaitDialog("Delete Go Coverage Report from Disk", existing)
            val list = ui { find<JList<*>>(picker) { it.model.size == 2 }.single() }
            val name = ui { (0 until list.model.size).map { list.model.getElementAt(it).toString() }
                .single { it.endsWith(rawSuite.presentableName) } }
            clickListValue(list, name)
            click(dialogButton(picker, "Select"))
            val confirmation = awaitDialog("Delete Go Coverage Report", existing)
            screenshot("$activeCase-delete-${if (confirm) "yes" else "no"}", null)
            click(dialogButton(confirmation, if (confirm) "Yes" else "No"))
            task.get(30, TimeUnit.SECONDS)
            if (confirm) await("owned report deleted", 30) { !Files.exists(saved) && edt { rawSuite !in goSuites() } }
            else check(Files.isRegularFile(saved) && edt { rawSuite in goSuites() })
        }
        delete(false); delete(true)
        check(Files.isDirectory(raw) && Files.list(raw).use { it.count() } >= 2 && goCoverageFingerprint(Files.readAllBytes(original)) == hash)
        coverageEvidence(mapOf("text" to coverageLoad(text).parts.single().profile.statistics.covered,
            "raw" to 3, "total" to 5, "retainedTextSha" to hash,
            "rawFiles" to Files.list(raw).use { it.count() }, "deletedCopy" to !Files.exists(saved),
            "registered" to edt { manager.suites.filterIsInstance<GoVisualSuite>().size }))
    }

    private fun factory(kind: GoExecutionKind): ConfigurationFactory = when (kind) {
        GoExecutionKind.BUILD -> ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java)
        GoExecutionKind.TEST -> ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java)
        GoExecutionKind.TOOL -> ConfigurationTypeUtil.findConfigurationType(GoCommandType::class.java)
    }.configurationFactories.single()

    /** Real RunManager + ProgramRunner, not direct CLI or GoNativeExecution substitution. */
    private fun execute(kind: GoExecutionKind, buildOnly: Boolean = false, before: GoBeforeRunTask? = null,
                        toolCommand: String = "version", traceLabel: String = activeCase,
                        expectedExit: Int? = 0, onStarted: ((ProcessHandler) -> Unit)? = null, beforeTasks: List<GoBeforeRunTask> = listOfNotNull(before), customize: ((GoExecutionConfiguration) -> Unit)? = null,
                        expectedConsoleMarker: String? = null, debug: Boolean = false, coverage: Boolean = false, profile: Boolean = false, tracing: Boolean = false, verify: ((Int, String) -> Unit)? = null) {
        val directory = root.resolve("project")
        val executable = root.resolve("build-output")
        val marker = directory.resolve(if (kind == GoExecutionKind.TEST) "test-marker.txt" else "run-marker.txt")
        Files.deleteIfExists(marker)
        if (buildOnly) Files.deleteIfExists(executable)
        val name = "Acceptance $traceLabel"
        val settings = edt {
            val manager = RunManager.getInstance(project)
            manager.createConfiguration(name, factory(kind)).also { s ->
                val cfg = s.configuration as GoExecutionConfiguration
                cfg.target = if (kind == GoExecutionKind.TOOL) toolCommand else "."
                cfg.targetKind = if (kind == GoExecutionKind.TEST) GoTargetKind.DIRECTORY else GoTargetKind.PACKAGE
                cfg.directory = directory.toString()
                cfg.buildOnly = buildOnly
                if (buildOnly) cfg.output = executable.toString()
                cfg.beforeRunTasks = beforeTasks
                if (before != null) cfg.arguments = "require-prepared"
                if (customize == null) cfg.captureIntent(cfg.local, resetMissingBinding = true) else customize(cfg)
                cfg.checkConfiguration()
                manager.addConfiguration(s)
                if (before != null) check(cfg.beforeRunTasks.any { it is GoBeforeRunTask && it.isEnabled && it.toolId == before.toolId }) {
                    "Before Launch task lost during native registration"
                }
                if (beforeTasks.isNotEmpty()) check(cfg.beforeRunTasks.filterIsInstance<GoBeforeRunTask>().map { it.toolId to it.isEnabled } == beforeTasks.map { it.toolId to it.isEnabled })
                manager.selectedConfiguration = s
            }
        }
        val handler = AtomicReference<ProcessHandler?>()
        val exit = AtomicReference<Int?>()
        val console = StringBuilder()
        val connection = project.messageBus.connect()
        try {
            connection.subscribe(ExecutionManager.EXECUTION_TOPIC, object : ExecutionListener {
                // ExecutionManager calls startNotify between processStarting and processStarted.
                // A failed preflight can print its only diagnostic inside that interval.
                private val observed = AtomicReference<ProcessHandler?>()
                override fun processStarting(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                    if (env.runProfile.name == name) observe(processHandler)
                }
                override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                    if (env.runProfile.name != name) return
                    observe(processHandler) // Already-started descriptors skip processStarting.
                    handler.set(processHandler)
                }
                private fun observe(processHandler: ProcessHandler) {
                    if (!observed.compareAndSet(null, processHandler)) return
                    processHandler.addProcessListener(object : ProcessListener {
                        override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                            synchronized(console) { console.append(event.text.take((65536 - console.length).coerceAtLeast(0))) }
                        }
                    })
                }
                override fun processTerminated(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler, exitCode: Int) {
                    if (env.runProfile.name == name) { handler.set(processHandler); exit.set(exitCode) }
                }
            })
            edt {
                val executor = when {
                    tracing -> requireNotNull(com.intellij.execution.ExecutorRegistry.getInstance().getExecutorById(GO_TRACE_ID))
                    profile -> requireNotNull(com.intellij.execution.ExecutorRegistry.getInstance().getExecutorById(GO_PROFILE_ID))
                    coverage -> requireNotNull(goCoverageExecutor())
                    debug -> com.intellij.execution.executors.DefaultDebugExecutor.getDebugExecutorInstance()
                    else -> DefaultRunExecutor.getRunExecutorInstance()
                }
                ProgramRunnerUtil.executeConfiguration(settings, executor)
            }
            if (onStarted != null) {
                await("$kind started", 30) { handler.get() != null }
                onStarted(requireNotNull(handler.get()))
            }
            await("$kind terminated", 180) { exit.get() != null }
            val observedExit = requireNotNull(exit.get())
            check(handler.get() != null && (if (expectedExit == null) observedExit != 0 else observedExit == expectedExit)) {
                "$kind failed: exit=$observedExit, expected=${expectedExit ?: "nonzero"}"
            }
            if (expectedConsoleMarker != null) await("$kind console marker", 10) { synchronized(console) { expectedConsoleMarker in console } }
            if (verify != null) verify(requireNotNull(exit.get()), synchronized(console) { console.toString() })
            else if (buildOnly) {
                check(Files.isRegularFile(executable) && Files.size(executable) > 0) { "Build output missing" }
                check(!Files.exists(marker)) { "Build-only executed program" }
            } else if (kind != GoExecutionKind.TOOL) {
                val expected = if (kind == GoExecutionKind.TEST) "GO_ACCEPTANCE_TEST" else "GO_ACCEPTANCE_RUN"
                check(Files.readString(marker) == expected) { "Native $kind did not produce expected fixture output" }
            }
            screenshot("$traceLabel-completed", null)
        } catch (e: Throwable) {
            runCatching { screenshot("$traceLabel-execution-failure", null) }
            throw e
        } finally {
            val testRun = (handler.get() as? GoNativeExecution)?.takeIf { kind == GoExecutionKind.TEST }
            writeJson(traces.resolve("$traceLabel.json"), mapOf("runId" to runId, "kind" to kind.name, "exitCode" to exit.get(),
                "testSourceDiscoveryMillis" to testRun?.testSourceDiscoveryMillis,
                "testDeclarationCounts" to testRun?.testSources?.mapValues { it.value.size },
                "buildOnly" to buildOnly, "handler" to handler.get()?.javaClass?.name,
                "beforeLaunchRequested" to beforeTasks.isNotEmpty(), "preparationMarkerPresent" to Files.isRegularFile(directory.resolve("prepare-marker.txt")),
                "executionMarkerPresent" to Files.isRegularFile(marker),
                "consolePrefix" to synchronized(console) {
                    if (!tracing) console.toString()
                    else listOf("See Go Trace.", "Go test execution stopped by user").filter { it in console }.joinToString(" ")
                }) + if (coverage) mapOf("coverage" to true) else emptyMap())
            try {
                handler.get()?.takeUnless { it.isProcessTerminated }?.let { running ->
                    edt { running.destroyProcess() }
                    check(running.waitFor(15000)) { "Native execution did not terminate during fixture cleanup" }
                }
            } finally { connection.disconnect() }
            edt { RunManager.getInstance(project).removeConfiguration(settings) }
        }
    }

    /** C18-04/07/08: actual child exit, separate cwd, native argument parser
     * and run-local environment. No shell is used and no project settings change. */
    private fun runtimeArgumentsExit() {
        awaitEditorSession()
        check(System.getenv("GO_R28_DROP") == "parent-drop" && System.getenv("GO_R28_EMPTY") == "parent-empty" &&
            System.getenv("GO_R28_RUNTIME") == "parent-runtime") { "Missing runtime override negative controls" }
        val directory = root.resolve("r28 runtime Ω")
        Files.createDirectory(directory)
        val proof = directory.resolve("runtime-proof.json")
        val baseline = edt { GoSettings.coreDraft(project) }
        val baselineClient = edt { LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).single() }
        try {
            execute(GoExecutionKind.BUILD, expectedExit = 7, customize = { cfg ->
                cfg.arguments = "--r28-exit \"two words\" \"\" semi;colon Ω"
                cfg.runtimeDirectory = directory.toString()
                cfg.captureIntent(cfg.local.copy(runtimeEnvironment = mapOf("GO_R28_RUNTIME" to "runtime-canary",
                    "GO_R28_EMPTY" to "", "GO_R28_DROP" to null)), resetMissingBinding = true)
            }, verify = { exit, console ->
                check(!Files.exists(root.resolve("project/run-marker.txt"))) { "Unexpected normal main branch" }
                val observed = com.google.gson.JsonParser.parseString(Files.readString(proof)).asJsonObject
                val cwd = Path.of(observed.get("cwd").asString).toRealPath()
                val argv = observed.getAsJsonArray("args").map { it.asString }
                check(cwd == directory.toRealPath())
                check(argv == listOf("two words", "", "semi;colon", "Ω")) { "Unexpected argv: $argv" }
                check(observed.get("value").asString == "runtime-canary" && observed.get("emptyPresent").asBoolean &&
                    observed.get("emptyValue").asString.isEmpty() && !observed.get("dropPresent").asBoolean)
                check("R28_RUNTIME_STDOUT" in console) { "Missing child stdout" }
                check(edt { GoSettings.coreDraft(project) == baseline }) { "Run changed project intent" }
                awaitEditorSession()
                val sameClient = edt { LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).singleOrNull() === baselineClient }
                check(sameClient) { "Run-local overrides replaced editor gopls" }
                writeJson(traces.resolve("$activeCase-r28-f.json"), mapOf("runId" to runId, "exit" to exit,
                    "cwd" to cwd.toString(), "expectedCwd" to directory.toRealPath().toString(), "args" to argv,
                    "parentDrop" to requireNotNull(System.getenv("GO_R28_DROP")), "parentEmpty" to requireNotNull(System.getenv("GO_R28_EMPTY")),
                    "parentValue" to requireNotNull(System.getenv("GO_R28_RUNTIME")), "value" to observed.get("value").asString, "emptyPresent" to observed.get("emptyPresent").asBoolean,
                    "emptyValue" to observed.get("emptyValue").asString, "dropPresent" to observed.get("dropPresent").asBoolean,
                    "stdout" to console.contains("R28_RUNTIME_STDOUT"), "sameClient" to sameClient, "projectUnchanged" to true))
            })
        } finally {
            Files.deleteIfExists(proof)
            Files.deleteIfExists(directory)
        }
    }

    /** G01/G02/G09: discover an empty nested module, add/delete its first
     * package and remove/restore the manifest using only actual VFS events. */
    private fun emptyModuleTransition() {
        val base = root.resolve("project").toRealPath()
        val directory = base.resolve("r28-empty-module")
        val manifest = directory.resolve("go.mod")
        val source = directory.resolve("first.go")
        val moduleName = "example.invalid/r28-empty"
        val manifestText = "module $moduleName\n\ngo 1.23.0\n"
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        check(GoSettings.autoLibraries(project))
        awaitEditorSession()
        check(!Files.exists(directory))
        val phases = mutableListOf<Map<String, Any>>()
        fun refresh() = edt {
            requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true)
        }
        fun observe(name: String, present: Boolean, packages: Set<String>) {
            await("automatic empty module transition $name", 180) { edt {
                val graph = sync.snapshot
                val nested = graph.contexts[directory]
                !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                    graph.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    graph.contexts[base]?.mainPackages?.containsKey("example.invalid/acceptance") == true &&
                    (if (present) nested != null && nested.status == GoResolutionStatus.RESOLVED &&
                        nested.mainModules.singleOrNull()?.path == moduleName && nested.mainPackages.keys == packages
                    else nested == null)
            } }
            phases.add(edt {
                val graph = sync.snapshot
                val nested = graph.contexts[directory]
                mapOf("phase" to name, "present" to (nested != null), "packages" to nested?.mainPackages?.keys.orEmpty().sorted(),
                    "primaryPresent" to (graph.contexts[base]?.mainPackages?.containsKey("example.invalid/acceptance") == true),
                    "projection" to graph.nativeProjection.name, "status" to graph.status.name)
            })
        }
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(directory)
            Files.writeString(manifest, manifestText)
            refresh(); observe("empty", true, emptySet())
            Files.writeString(source, "package first\nfunc Value() int { return 7 }\n")
            refresh(); observe("first-file", true, setOf(moduleName))
            Files.delete(source)
            refresh(); observe("last-file-removed", true, emptySet())
            Files.delete(manifest)
            refresh(); observe("manifest-removed", false, emptySet())
            Files.writeString(manifest, manifestText)
            refresh(); observe("manifest-restored", true, emptySet())
        } finally {
            Files.deleteIfExists(source); Files.deleteIfExists(manifest); Files.deleteIfExists(directory)
            refresh(); observe("cleanup", false, emptySet())
            awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-f.json"), mapOf("runId" to runId, "phases" to phases))
        screenshot("$activeCase-completed", null)
    }

    /** G01: root manifest removal/recovery is not the nested-empty-module case. */
    private fun rootManifestRecovery() {
        val base = root.resolve("project").toRealPath()
        val manifest = base.resolve("go.mod")
        val original = Files.readAllBytes(manifest)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        openGoSource(); awaitEditorSession()
        val phases = mutableListOf<Map<String, Any>>()
        fun refresh() = edt {
            requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true)
        }
        fun observe(phase: String, present: Boolean, prior: GoProjectSnapshot? = null) {
            await("root manifest $phase", 180) { edt {
                val graph = sync.snapshot
                val context = graph.contexts[base]
                graph !== prior && !sync.packageRefreshPending() && sync.packagesCurrent() &&
                    graph.status == GoResolutionStatus.RESOLVED && graph.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    (if (present) graph.owner(base.resolve("main.go")) == base && context != null && context.mainPackages.containsKey("example.invalid/acceptance") &&
                        context.mainPackages["example.invalid/acceptance/prepare"] == base.resolve("prepare")
                    else graph.workspaceRoots.isEmpty() && graph.contexts.values.all { it.mainPackages.isEmpty() })
            } }
            phases.add(edt {
                val graph = sync.snapshot
                mapOf("phase" to phase, "rootOwned" to (graph.owner(base.resolve("main.go")) == base),
                    "packages" to graph.contexts.values.flatMap { it.mainPackages.keys }.distinct().sorted(),
                    "status" to graph.status.name, "projection" to graph.nativeProjection.name,
                    "current" to sync.packagesCurrent(), "manifestPresent" to Files.isRegularFile(manifest))
            })
        }
        editorFixtureRestorationFailed = true
        try {
            observe("before", true)
            val prior = sync.snapshot
            Files.delete(manifest); refresh(); observe("removed", false, prior)
        } finally {
            val prior = sync.snapshot
            Files.write(manifest, original); refresh(); observe("restored", true, prior)
            check(Files.readAllBytes(manifest).contentEquals(original))
            openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        // Actual native execution after restoration, in both root and subdirectory.
        val builds = mutableListOf<Map<String, Any>>()
        for ((label, cwd) in listOf("root" to base, "subdir" to base.resolve("prepare"))) {
            execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-$label", customize = { cfg ->
                cfg.directory = cwd.toString()
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, _ ->
                val size = Files.size(root.resolve("build-output"))
                val ran = Files.exists(base.resolve("run-marker.txt")) || Files.exists(base.resolve("prepare/prepare-marker.txt"))
                check(size > 64 && !ran)
                builds.add(mapOf("phase" to label, "exit" to exit, "size" to size, "runtimeMarker" to ran))
            })
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases, "builds" to builds,
            "restoredBytes" to Files.readAllBytes(manifest).contentEquals(original)))
        screenshot("$activeCase-completed", null)
    }

    /** G02: real independent contexts survive a broken sibling and a directory move. */
    private fun independentModuleIsolation() {
        val base = root.resolve("project").toRealPath()
        val first = base.resolve("r28-independent-a")
        val second = base.resolve("r28-independent-b")
        val moved = base.resolve("r28-independent-moved")
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        openGoSource(); awaitEditorSession()
        val phases = mutableListOf<Map<String, Any>>()
        val moduleA = "example.invalid/r28-independent-a"
        val moduleB = "example.invalid/r28-independent-b"
        var primaryBuild: Map<String, Any>? = null
        fun module(dir: Path, name: String) {
            Files.createDirectory(dir)
            Files.writeString(dir.resolve("go.mod"), "module $name\n\ngo 1.23.0\n")
            Files.writeString(dir.resolve("value.go"), "package independent\nfunc Value() int { return 7 }\n")
        }
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun observe(phase: String, a: Path?, b: Path?, failed: Boolean) {
            await("independent modules $phase", 180) { edt {
                val graph = sync.snapshot
                val primary = graph.contexts[base]
                val ca = a?.let { graph.contexts[it] }
                val cb = b?.let { graph.contexts[it] }
                !sync.packageRefreshPending() && sync.packagesCurrent() && primary?.status == GoResolutionStatus.RESOLVED &&
                    primary.mainPackages["example.invalid/acceptance"] == base &&
                    graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.status == (if (failed) GoResolutionStatus.PARTIAL else GoResolutionStatus.RESOLVED) &&
                    graph.contexts.keys == setOfNotNull(base, a, b) && graph.contexts.values.all { it.workspace == null } &&
                    (a == null || ca?.status == GoResolutionStatus.RESOLVED && ca.mainPackages[moduleA] == a && graph.owner(a.resolve("value.go")) == a) &&
                    (b == null || (if (failed) cb?.status in setOf(GoResolutionStatus.FAILED, GoResolutionStatus.STALE) && graph.diagnosticReport.groups.any { it.key.cause == GoQueryCause.TOOLCHAIN } else cb?.status == GoResolutionStatus.RESOLVED && cb.mainPackages[moduleB] == b) &&
                        graph.owner(b.resolve("value.go")) == b)
            } }
            phases.add(edt {
                val graph = sync.snapshot
                mapOf("phase" to phase, "status" to graph.status.name, "contexts" to graph.contexts.mapKeys { it.key.fileName.toString() }.mapValues { it.value.status.name },
                    "primaryPackage" to requireNotNull(graph.contexts[base]).mainPackages.containsKey("example.invalid/acceptance"),
                    "workspaces" to graph.contexts.values.count { it.workspace != null },
                    "toolchainFailure" to graph.diagnosticReport.groups.any { it.key.cause == GoQueryCause.TOOLCHAIN },
                    "owners" to listOfNotNull(a, b).associate { it.fileName.toString() to graph.owner(it.resolve("value.go"))?.fileName?.toString() })
            })
        }
        fun remove(dir: Path) {
            Files.deleteIfExists(dir.resolve("value.go")); Files.deleteIfExists(dir.resolve("go.mod")); Files.deleteIfExists(dir)
        }
        check(listOf(first, second, moved).none { Files.exists(it) })
        editorFixtureRestorationFailed = true
        try {
            module(first, moduleA); module(second, moduleB); refresh(); observe("added", first, second, false)
            Files.writeString(second.resolve("go.mod"), "module $moduleB\n\ngo 1.99.0\n")
            refresh(); observe("failed", first, second, true)
            execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-primary", verify = { exit, _ ->
                val size = Files.size(root.resolve("build-output"))
                val ran = Files.exists(base.resolve("run-marker.txt"))
                check(size > 64 && !ran && sync.snapshot.status == GoResolutionStatus.PARTIAL)
                primaryBuild = mapOf("exit" to exit, "size" to size, "runtimeMarker" to ran, "graph" to sync.snapshot.status.name)
            })
            Files.writeString(second.resolve("go.mod"), "module $moduleB\n\ngo 1.23.0\n")
            refresh(); observe("recovered", first, second, false)
            Files.move(first, moved); refresh(); observe("moved", moved, second, false)
        } finally {
            listOf(first, second, moved).forEach(::remove)
            refresh(); observe("cleanup", null, null, false)
            openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases, "primaryBuild" to requireNotNull(primaryBuild)))
        screenshot("$activeCase-completed", null)
    }

    /** G03/L19-07: Go itself resolves an ancestor go.work, not a guessed root. */
    private fun aboveRootWorkspace() {
        val base = root.resolve("project").toRealPath()
        val ancestor = base.parent
        val work = ancestor.resolve("go.work")
        val member = ancestor.resolve("r28-external-demand")
        val source = member.resolve("source.go")
        val manifest = "go 1.23.0\n\nuse (\n ./project\n ./r28-external-demand\n)\n"
        val baseline = GoSettings.coreDraft(project)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        openGoSource(); awaitEditorSession()
        check(System.getenv("GOWORK") == "off" && GoSettings.autoLibraries(project))
        check(!Files.exists(work) && !Files.exists(member))
        val phases = mutableListOf<Map<String, Any>>()
        fun refresh() = edt {
            val fs = LocalFileSystem.getInstance()
            requireNotNull(fs.refreshAndFindFileByNioFile(ancestor)).refresh(false, false)
            fs.findFileByNioFile(work)?.refresh(false, false)
        }
        fun policy(value: String) = edt {
            val old = GoSettings.coreDraft(project)
            val next = old.copy(local = old.local.copy(environment = old.local.environment + ("GOWORK" to value)))
            if (next != old) GoSettings.applyProjectCore(project, next, old)
        }
        fun observe(phase: String, active: Boolean, onDisk: Boolean, goWork: String, prior: GoProjectSnapshot? = null) {
            try {
                await("ancestor workspace $phase", 180) { edt {
                    val graph = sync.snapshot
                    val expectedKey = if (active) work else base
                    val context = graph.contexts[expectedKey]
                    graph !== prior && !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                        graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.contexts.keys == setOf(expectedKey) && context != null &&
                        context.workspace == (if (active) work else null) && context.members == (if (active) setOf(base, member) else setOf(base)) &&
                        context.effectiveEnvironment["GOWORK"].orEmpty() == goWork &&
                        context.mainPackages["example.invalid/acceptance"] == base &&
                        (if (active) context.mainPackages["example.invalid/r28-ancestor-member"] == member else !context.mainPackages.containsKey("example.invalid/r28-ancestor-member"))
                } }
            } catch (failure: Exception) {
                val state = edt {
                    val graph = sync.snapshot
                    mapOf("runId" to runId, "phase" to phase, "status" to graph.status.name,
                        "pending" to sync.packageRefreshPending(), "current" to sync.packagesCurrent(),
                        "projection" to graph.nativeProjection.name, "lookupTracked" to (work in graph.manifests),
                        "manifestPresent" to Files.isRegularFile(work),
                        "vfsPresent" to (LocalFileSystem.getInstance().findFileByNioFile(work)?.isValid == true),
                        "workspaceActive" to (work in graph.contexts),
                        "externalPackage" to graph.contexts.values.any { "example.invalid/r28-ancestor-member" in it.mainPackages })
                }
                writeJson(traces.resolve("$activeCase-$phase-failure.json"), state)
                throw failure
            }
            if (active && phase in setOf("auto", "restored")) {
                awaitEditorSession()
                edt {
                    val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).single()
                    val descriptor = client.descriptor as GoLspDescriptor
                    check(descriptor.intent.workspace.map { it.toNioPath().toRealPath() }.toSet() == setOf(base, member))
                    check(descriptor.intent.routing.none { it.toNioPath().normalize().let { path -> path == ancestor || path.parent == null } })
                }
            }
            phases.add(edt {
                val graph = sync.snapshot
                val context = graph.contexts.values.single()
                check(Files.isRegularFile(work) == onDisk)
                check(ancestor !in graph.watchedRoots && ancestor.root !in graph.watchedRoots)
                mapOf("phase" to phase, "workspace" to (context.workspace == work), "members" to context.members.map { it.fileName.toString() }.sorted(),
                    "effective" to context.effectiveEnvironment["GOWORK"].orEmpty().let { if (it == work.toString()) "ANCESTOR" else it },
                    "manifestPresent" to Files.isRegularFile(work), "projection" to graph.nativeProjection.name,
                    "externalPackage" to context.mainPackages.containsKey("example.invalid/r28-ancestor-member"),
                    "lookupTracked" to (work in graph.manifests))
            })
            writeJson(traces.resolve("$activeCase-$phase-observed.json"), mapOf("runId" to runId, "observation" to phases.last()))
            check(phases.last()["lookupTracked"] == (goWork != "off")) { "Unexpected ancestor lookup identity in $phase" }
        }
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(member)
            Files.writeString(member.resolve("go.mod"), "module example.invalid/r28-ancestor-member\n\ngo 1.23.0\n")
            Files.writeString(source, "package ancestor\nfunc Value() int { return 7 }\n")
            Files.writeString(work, manifest); refresh()
            policy("off"); observe("off", false, true, "off")
            val beforeAuto = sync.snapshot
            policy(""); observe("auto", true, true, work.toString(), beforeAuto)
            val beforeExplicit = sync.snapshot
            policy(work.toString()); observe("explicit", true, true, work.toString(), beforeExplicit)
            val beforeAutoAgain = sync.snapshot
            policy(""); observe("auto-again", true, true, work.toString(), beforeAutoAgain)
            val beforeDelete = sync.snapshot
            // Simulate the external-input check used on IDE activation. No
            // recursive ancestor refresh or explicit Go refresh is requested.
            Files.delete(work); edt { sync.checkExternalInputs() }; observe("deleted", false, false, "", beforeDelete)
            val beforeRestore = sync.snapshot
            Files.writeString(work, manifest); edt { sync.checkExternalInputs() }; observe("restored", true, true, work.toString(), beforeRestore)
            val beforeOff = sync.snapshot
            policy("off"); observe("off-again", false, true, "off", beforeOff)
        } finally {
            Files.deleteIfExists(work); Files.deleteIfExists(source); Files.deleteIfExists(member.resolve("go.mod")); Files.deleteIfExists(member)
            refresh()
            edt {
                val saved = GoSettings.coreDraft(project)
                if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved)
            }
            observe("cleanup", false, false, "off")
            openGoSource(); awaitEditorSession()
            check(GoSettings.coreDraft(project) == baseline)
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases,
            "projectRestored" to (GoSettings.coreDraft(project) == baseline)))
        screenshot("$activeCase-completed", null)
    }

    /** G05/G07: independent module versions, workspace MVS, replacement and vendor routing. */
    private fun workspaceMvsAndVersionedReplacement() {
        val base = root.resolve("project").toRealPath()
        val scratch = root.resolve("r28-mvs-fixture")
        val a = base.resolve("r28-mvs-a")
        val b = base.resolve("r28-mvs-b")
        val work = base.resolve("go.work")
        val workSum = base.resolve("go.work.sum")
        val workspaceVendor = base.resolve("vendor")
        val heldWorkspaceVendor = scratch.resolve("held-workspace-vendor")
        val memberVendorFiles = linkedMapOf<Path, ByteArray>()
        val allMarkers = listOf("R28_MVS_0", "R28_MVS_1", "R28_MVS_2", "R28_MEMBER_A", "R28_MEMBER_B", "R28_WORK_VENDOR")
        val module = "example.invalid/r28-mvs-dep"
        val versions = listOf("v1.0.0", "v1.1.0", "v1.2.0")
        val proxy = scratch.resolve("proxy")
        val cache = scratch.resolve("cache")
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val baseline = GoSettings.coreDraft(project)
        val phases = mutableListOf<Map<String, Any>>()
        val executions = mutableListOf<Map<String, Any>>()
        val navigations = mutableListOf<Map<String, Any>>()
        val manifest = "go 1.23.0\nuse (\n .\n ./r28-mvs-a\n ./r28-mvs-b\n)\n"
        val replace = "replace $module v1.1.0 => $module v1.2.0\n"
        val sums = listOf("v+YtrP1KKMO9A9NLcT8atW5fsZE8JJHqy2L7NJQ62NU=", "dB14t/kHpoSuXSbHOPRJVie57uJABIxFBb39rfL5pg4=", "1Ab61kRIPUotuTRO5JlDMHZLbSZXwTbReZXryf2skb4=")
        val sum = versions.zip(sums).joinToString("") { (v, h) ->
            "$module $v h1:$h\n$module $v/go.mod h1:AW/qN4/08BacL7byqq5N78c/OPJE67s0KBnPkFlPkfg=\n"
        }
        check(listOf(scratch, a, b, work, workSum, workspaceVendor).none { Files.exists(it) })
        openGoSource(); awaitEditorSession()
        check(GoSettings.autoLibraries(project))
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun configure(policy: String) = edt {
            val old = GoSettings.coreDraft(project)
            val next = old.copy(local = old.local.copy(dependencyMode = GoDependencyMode.AUTO, environment = old.local.environment + mapOf(
                "GOPROXY" to proxy.toUri().toString(), "GOMODCACHE" to cache.toString(), "GOSUMDB" to "off", "GONOPROXY" to "none", "GOWORK" to policy)))
            if (next != old) GoSettings.applyProjectCore(project, next, old)
        }
        fun memberVendorsPreserved() = memberVendorFiles.size == 4 && memberVendorFiles.all { (file, bytes) ->
            Files.isRegularFile(file) && Files.readAllBytes(file).contentEquals(bytes)
        }
        fun vendorMarker(dir: Path, index: Int, vendorScope: String) = when (vendorScope) {
            "MEMBER" -> if (dir == a) "R28_MEMBER_A" else "R28_MEMBER_B"
            "WORKSPACE" -> "R28_WORK_VENDOR"
            else -> "R28_MVS_$index"
        }
        fun observation(graph: GoProjectSnapshot, phase: String, active: Boolean, ia: Int, ib: Int, replacement: Boolean,
                        vendorScope: String, retainMemberVendors: Boolean): Map<String, Any>? {
            if (graph.status != GoResolutionStatus.RESOLVED || graph.nativeProjection != GoNativeProjectionStatus.CURRENT) return null
            if (graph.contexts.keys != (if (active) setOf(work) else setOf(base, a, b))) return null
            val vendor = vendorScope != "NONE"
            if (Files.isDirectory(workspaceVendor) != (vendorScope == "WORKSPACE")) return null
            if (retainMemberVendors) {
                if (!memberVendorsPreserved()) return null
            } else if (listOf(a, b).any { Files.exists(it.resolve("vendor")) }) return null
            val bindings = mutableListOf<Map<String, Any>>()
            for ((dir, index) in listOf(a to ia, b to ib)) {
                val context = graph.contexts[if (active) work else dir] ?: return null
                if (context.status != GoResolutionStatus.RESOLVED || context.completeBuildList == vendor || context.vendorActive != vendor ||
                    context.members != (if (active) setOf(base, a, b) else setOf(dir)) ||
                    context.workspace != (if (active) work else null) || context.effectiveEnvironment["GOMODCACHE"] != cache.toString()) return null
                val dep = context.dependencies.singleOrNull { it.module.path == module } ?: return null
                val selected = if (replacement) versions[1] else versions[index]
                val physical = when (vendorScope) {
                    "MEMBER" -> dir.resolve("vendor/$module")
                    "WORKSPACE" -> workspaceVendor.resolve(module)
                    else -> cache.resolve("$module@${versions[index]}")
                }
                val source = if (vendor) GoSourceKind.VENDOR else GoSourceKind.CACHE
                if (vendor && context.vendorMetadata.count { it.module.path == module && it.module.version == selected && module in it.packages } != 1) return null
                val repl = dep.module.replacement
                if (dep.module.version != selected || dep.source != source || dep.root != physical ||
                    dep.packageDirectories[module] != physical || (if (replacement) repl == null || repl.path != module || repl.version != versions[2] else repl != null)) return null
                val replacements = context.workspaceReplacements.filter { it.oldPath == module }
                if (replacement) {
                    if (replacements.size != 1 || replacements.single() != GoWorkspaceReplacement(module, versions[1], module, versions[2])) return null
                } else if (replacements.isNotEmpty()) return null
                bindings.add(mapOf("consumer" to dir.fileName.toString(), "selected" to dep.module.version,
                    "replacement" to repl?.version.orEmpty(), "physicalVersion" to versions[index],
                    "source" to requireNotNull(dep.source).name, "rootMatches" to (dep.root == physical && dep.packageDirectories[module] == physical)))
            }
            return mapOf("phase" to phase, "workspace" to active, "contexts" to graph.contexts.size,
                "status" to graph.status.name, "projection" to graph.nativeProjection.name, "bindings" to bindings,
                "vendorScope" to vendorScope, "completeBuildList" to !vendor, "memberVendorsPreserved" to retainMemberVendors,
                "workspaceVendorPresent" to Files.isDirectory(workspaceVendor))
        }
        // Open only the consumer; the dependency editor must be opened by the
        // actual registered declaration action, not by the test. Close fixture
        // editors before changing the next physical source on disk.
        fun navigateDependency(phase: String, dir: Path, index: Int, vendorScope: String) {
            val fs = LocalFileSystem.getInstance()
            val manager = FileEditorManager.getInstance(project)
            val source = edt { requireNotNull(fs.refreshAndFindFileByNioFile(dir.resolve("main.go"))) }
            val targetPath = when (vendorScope) {
                "MEMBER" -> dir.resolve("vendor/$module/dep.go")
                "WORKSPACE" -> workspaceVendor.resolve("$module/dep.go")
                else -> cache.resolve("$module@${versions[index]}/dep.go")
            }.toRealPath()
            val target = edt { requireNotNull(fs.refreshAndFindFileByNioFile(targetPath)) }
            val label = "$phase-${dir.fileName.toString().substringAfterLast('-')}"
            val expected = vendorMarker(dir, index, vendorScope)
            val fixtureRoot = root.toRealPath()
            val consumerPath = fixtureRoot.relativize(dir.resolve("main.go").toRealPath()).toString().replace('\\', '/')
            val targetText = Files.readString(targetPath)
            val declaration = targetText.indexOf("func Value()") + "func ".length
            check(declaration >= "func ".length && expected in targetText)
            val previouslyOpen = edt { manager.openFiles.toSet() }
            check(target !in previouslyOpen && source !in previouslyOpen) { "Dependency editor already open: $label" }
            try {
                edt { OpenFileDescriptor(project, source).navigate(true) }
                await("MVS consumer selected $label", 30) { edt {
                    manager.selectedTextEditor?.let { FileDocumentManager.getInstance().getFile(it.document) == source } == true
                } }
                awaitEditorSession()
                val editor = edt {
                    requireNotNull(manager.selectedTextEditor).also {
                        val offset = it.document.text.indexOf("dep.Value()") + "dep.".length
                        check(offset >= "dep.".length && FileDocumentManager.getInstance().getFile(it.document) == source)
                        it.caretModel.moveToOffset(offset + 1)
                        it.contentComponent.requestFocusInWindow()
                    }
                }
                check(edt { ActionManager.getInstance().getAction("GotoDeclaration") is GoDeclarationOrUsages })
                editorAction("GotoDeclaration", source, editor, physical = true)
                await("MVS physical declaration $label", 30) { edt {
                    val selected = manager.selectedTextEditor
                    selected != null && FileDocumentManager.getInstance().getFile(selected.document) == target &&
                        selected.caretModel.offset in declaration until declaration + "Value".length
                } }
                val (actualPath, caret, libraryLabel) = edt {
                    val selected = requireNotNull(manager.selectedTextEditor)
                    val actual = requireNotNull(FileDocumentManager.getInstance().getFile(selected.document))
                    check(actual == target && selected.document.text == targetText && target in manager.openFiles)
                    val projection = project.getService(GoLibraryProjection::class.java).libraries
                    val related = projection.filter { library -> library.presentation.bindings.any { it.module?.path == module } }
                    val expectedCount = if (vendorScope == "MEMBER") 2 else 1
                    check(related.size == expectedCount && related.map { it.root.url }.distinct().size == expectedCount && related.map { it.getPresentableText() }.distinct().size == expectedCount)
                    val library = related.single { it.root == target.parent }
                    val qualifier = if (vendorScope == "WORKSPACE") " [vendor: workspace]" else if (vendorScope == "MEMBER") " [vendor]" else ""
                    check(library.getPresentableText() == "$module@${versions[index]}$qualifier")
                    check(ProjectFileIndex.getInstance(project).isInLibrarySource(target))
                    Triple(actual.path, selected.caretModel.offset, requireNotNull(library.getPresentableText()))
                }
                val row = mapOf("phase" to label, "action" to "GotoDeclaration", "consumer" to consumerPath,
                    "target" to fixtureRoot.relativize(Path.of(actualPath).toRealPath()).toString().replace('\\', '/'),
                    "caret" to caret, "declaration" to declaration, "marker" to expected, "libraryLabel" to libraryLabel)
                navigations.add(row)
                writeJson(traces.resolve("$activeCase-$label-navigation.json"), mapOf("runId" to runId, "observation" to row))
                screenshot("$activeCase-$label-navigation", null)
            } catch (failure: Throwable) {
                runCatching { screenshot("$activeCase-$label-navigation-failure", null) }
                runCatching { writeJson(traces.resolve("$activeCase-$label-navigation-failure.json"), edt {
                    mapOf("runId" to runId, "expectedTarget" to target.path,
                        "selectedFiles" to manager.selectedFiles.map { it.path },
                        "caret" to manager.selectedTextEditor?.caretModel?.offset)
                }) }
                throw failure
            } finally {
                edt { manager.openFiles.filter { it !in previouslyOpen }.forEach { manager.closeFile(it) } }
            }
        }
        fun observe(phase: String, active: Boolean, ia: Int, ib: Int, replacement: Boolean, prior: GoProjectSnapshot,
                    vendorScope: String = "NONE", retainMemberVendors: Boolean = false) {
            await("MVS $phase", 180) { edt {
                val graph = sync.snapshot
                graph !== prior && !sync.packageRefreshPending() && sync.packagesCurrent() && observation(graph, phase, active, ia, ib, replacement, vendorScope, retainMemberVendors) != null
            } }
            val row = edt { requireNotNull(observation(sync.snapshot, phase, active, ia, ib, replacement, vendorScope, retainMemberVendors)) }
            phases.add(row)
            writeJson(traces.resolve("$activeCase-$phase-observed.json"), mapOf("runId" to runId, "observation" to row))
            for ((dir, index) in listOf(a to ia, b to ib)) {
                val expected = vendorMarker(dir, index, vendorScope)
                val label = "$phase-${dir.fileName.toString().substringAfterLast('-')}"
                execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-$label", customize = { cfg ->
                    cfg.directory = dir.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, verify = { exit, console ->
                    check(exit == 0 && expected in console && allMarkers.filter { it != expected }.none { it in console })
                    executions.add(mapOf("phase" to label, "exit" to exit, "marker" to expected))
                })
                if (phase in setOf("independent-vendor", "workspace-ignores-member-vendors", "workspace-vendor", "independent-vendors-restored"))
                    navigateDependency(phase, dir, index, vendorScope)
            }
        }
        // The CLI prepares a disposable vendor tree outside the observed project.
        // A single real directory move publishes it; only the IDE's own VFS listener
        // may trigger graph reconciliation after publication.
        fun prepareVendor(dir: Path, workspace: Boolean, staging: Path, marker: String, original: String) {
            val invocation = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project)))
            val log = traces.resolve("$activeCase-${staging.fileName}-fixture.log")
            val process = ProcessBuilder(invocation.executable, if (workspace) "work" else "mod", "vendor", "-o", staging.toString())
                .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).apply {
                    environment().clear(); environment().putAll(invocation.environment)
                    environment()["GOWORK"] = if (workspace) work.toString() else "off"
                    environment()["GOPROXY"] = "off"
                }.start()
            if (!process.waitFor(90, TimeUnit.SECONDS)) { process.destroyForcibly(); error("Vendor fixture command timed out") }
            check(process.exitValue() == 0 && Files.isRegularFile(staging.resolve("modules.txt"))) { "Failed to create vendor fixture: $log" }
            val source = staging.resolve("$module/dep.go")
            val text = Files.readString(source)
            check(original in text)
            Files.writeString(source, text.replace(original, marker))
        }
        // Exercise the new native actions on the same isolated local proxy;
        // never modify the primary project module or rely on public services.
        val maintenance = mutableListOf<Map<String, Any?>>()
        var maintenancePrimary: Map<Path, ByteArray?> = emptyMap()
        fun runMaintenance(id: String, path: Path, name: String, expectedExit: Int = 0,
                           marker: String? = null, selectVersion: Boolean = false) {
            val exit = AtomicReference<Int?>()
            val handler = AtomicReference<ProcessHandler?>()
            val console = StringBuilder()
            val connection = project.messageBus.connect()
            val existing = visibleWindows()
            val runSettings = edt { RunManager.getInstance(project).allSettings.toSet() }
            val openBefore = edt { FileEditorManager.getInstance(project).openFiles.toSet() }
            try {
                connection.subscribe(ExecutionManager.EXECUTION_TOPIC, object : ExecutionListener {
                    override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                        if (env.runProfile !is GoOneShotToolProfile || env.runProfile.name != name) return
                        handler.set(processHandler)
                        processHandler.addProcessListener(object : ProcessListener {
                            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                                synchronized(console) { console.append(event.text.take((65536 - console.length).coerceAtLeast(0))) }
                            }
                        })
                    }
                    override fun processTerminated(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler, exitCode: Int) {
                        if (env.runProfile is GoOneShotToolProfile && env.runProfile.name == name) {
                            handler.set(processHandler); exit.set(exitCode)
                        }
                    }
                })
                val invokeAction = {
                    val action = requireNotNull(ActionManager.getInstance().getAction("OpenIDETools.$id"))
                    val file = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(path))
                    val data = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project)
                        .add(CommonDataKeys.VIRTUAL_FILE, file).build()
                    val event = AnActionEvent.createEvent(action, data, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
                    action.update(event)
                    check(event.presentation.isEnabledAndVisible) { "Missing module maintenance action $id" }
                    action.actionPerformed(event)
                }
                if (selectVersion) {
                    val file = edt { requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(path)).also {
                        OpenFileDescriptor(project, it).navigate(true)
                    } }
                    await("module manifest editor selected", 15) { edt {
                        FileEditorManager.getInstance(project).selectedTextEditor?.let { FileDocumentManager.getInstance().getFile(it.document) } == file
                    } }
                    val editor = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor).also {
                        it.caretModel.moveToOffset(0); it.scrollingModel.scrollToCaret(ScrollType.CENTER)
                        it.contentComponent.requestFocusInWindow()
                    } }
                    await("module manifest editor focused", 10) { edt { editor.contentComponent.isFocusOwner } }
                    val point = edt {
                        val component = editor.contentComponent
                        val p = editor.offsetToXY(0)
                        p.x += 8; p.y += editor.lineHeight / 2
                        check(component.visibleRect.contains(p))
                        SwingUtilities.convertPointToScreen(p, component)
                        p
                    }
                    val beforeItems = edt { Window.getWindows().filter { it.isShowing }.flatMap { find<JMenuItem>(it) { true } }.toSet() }
                    fun menuItem(label: String) = (Window.getWindows().filter { it.isShowing }.flatMap { find<JMenuItem>(it) { it.isShowing } } +
                        MenuSelectionManager.defaultManager().selectedPath.filterIsInstance<JPopupMenu>().flatMap { find<JMenuItem>(it) { it.isShowing } })
                        .distinct().singleOrNull { it !in beforeItems && it.text == label && it.isEnabled }
                    robot.mouseMove(point.x, point.y)
                    robot.mousePress(InputEvent.BUTTON3_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON3_DOWN_MASK)
                    robot.waitForIdle()
                    await("native Go Modules editor popup", 15) { edt { menuItem("Go Modules") != null } }
                    val submenu = edt { requireNotNull(menuItem("Go Modules")) }
                    val hover = edt { submenu.locationOnScreen.also { it.translate(submenu.width / 2, submenu.height / 2) } }
                    robot.mouseMove(hover.x, hover.y)
                    await("native Change Dependency Version submenu", 15) { edt { menuItem("Change Dependency Version…") != null } }
                    screenshot("$activeCase-$id-editor-popup", null)
                    clickComponent(edt { requireNotNull(menuItem("Change Dependency Version…")) })
                    fun select(title: String, value: String, button: String, seconds: Long = 30) {
                        val dialog = awaitDialog(title, existing, seconds)
                        activeDialog = dialog
                        val choices = ui { find<JList<*>>(dialog) { list ->
                            list.isShowing && (0 until list.model.size).any { list.model.getElementAt(it).toString() == value }
                        }.single() }
                        clickListValue(choices, value)
                        val confirm = ui { requireNotNull(dialogButtonOnEdt(dialog, button)) }
                        await("$title enabled confirmation", 10) { ui { confirm.isEnabled } }
                        screenshot("$activeCase-$id-${if (button == "Check Versions") "dependency" else "version"}", null)
                        click(confirm)
                    }
                    select("Choose Go Dependency", "$module  ${versions[0]}", "Check Versions")
                    select("Change $module (${versions[0]})", versions[2], "Run Go Get", 150)
                    awaitNonModal()
                    activeDialog = null
                } else edt(invokeAction)
                await("module maintenance $id terminated", 180) { exit.get() != null }
                check(handler.get() is GoNativeExecution && exit.get() == expectedExit) { "$id failed: ${exit.get()}" }
                if (marker != null) await("module maintenance $id console marker", 10) { synchronized(console) { marker in console } }
                check(edt { RunManager.getInstance(project).allSettings.toSet() == runSettings }) { "Maintenance persisted a Run Configuration" }
            } catch (failure: Throwable) {
                runCatching { screenshot("$activeCase-$id-failure", null) }
                runCatching { recoverWindows(existing) }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            } finally {
                maintenance.add(mapOf("id" to id, "profile" to name, "exit" to exit.get(),
                    "handler" to handler.get()?.javaClass?.name, "consoleMarker" to marker?.let { synchronized(console) { it in console } }))
                writeJson(traces.resolve("$activeCase-module-actions.json"), mapOf("runId" to runId, "actions" to maintenance))
                try {
                    handler.get()?.takeUnless { it.isProcessTerminated }?.let { running ->
                        edt { running.destroyProcess() }; check(running.waitFor(15000))
                    }
                } finally {
                    connection.disconnect(); activeDialog = null
                    if (selectVersion) edt {
                        val editors = FileEditorManager.getInstance(project)
                        editors.openFiles.filter { it !in openBefore }.forEach(editors::closeFile)
                    }
                }
            }
        }
        fun runGraph(id: String, path: Path, source: String, dependency: String) {
            val manager = FileEditorManager.getInstance(project)
            val openBefore = edt { manager.openFiles.toSet() }
            val runSettings = edt { RunManager.getInstance(project).allSettings.toSet() }
            val launched = AtomicBoolean(false)
            val connection = project.messageBus.connect()
            try {
                connection.subscribe(ExecutionManager.EXECUTION_TOPIC, object : ExecutionListener {
                    override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                        if (env.runProfile is GoOneShotToolProfile) launched.set(true)
                    }
                })
                edt {
                    val action = requireNotNull(ActionManager.getInstance().getAction("OpenIDETools.$id"))
                    val file = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(path))
                    val event = AnActionEvent.createEvent(action, SimpleDataContext.builder()
                        .add(CommonDataKeys.PROJECT, project).add(CommonDataKeys.VIRTUAL_FILE, file).build(),
                        null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
                    action.update(event)
                    check(event.presentation.isEnabledAndVisible)
                    action.actionPerformed(event)
                }
                await("$id visual dependency graph", 180) { edt {
                    val editor = manager.selectedEditor as? GoModuleGraphEditor
                    val graph = editor?.data
                    editor != null && graph != null && GoGraphEdge(source, dependency) in graph.edges &&
                        find<JComponent>(editor.getComponent()) { it.name == "Go Module Graph Canvas" && it.isShowing }.size == 1
                } }
                val editor = edt { requireNotNull(manager.selectedEditor as? GoModuleGraphEditor) }
                val initial = edt { requireNotNull(editor.data) }
                check(source in initial.roots && dependency in initial.nodes)
                fun diagramButton(text: String) = find<com.intellij.openapi.actionSystem.impl.ActionButton>(editor.getComponent()) {
                    it.action.templatePresentation.text == text && it.isShowing && it.isEnabled
                }.singleOrNull()
                fun canvas() = find<com.mxgraph.swing.mxGraphComponent>(editor.getComponent()) { true }.singleOrNull()
                fun captureDiagram(suffix: String, expected: GoModuleGraph, zoomedOut: Boolean = false,
                                   selected: String? = null) {
                    val label = "$activeCase-$id-$suffix"
                    var observed: GoAcceptanceDiagram? = null
                    var rows = emptyMap<String, Int>()
                    var state = emptyMap<String, Any?>()
                    try {
                        await("$id $suffix visible module labels and dependency edge", 15) {
                            val sample = ui {
                                val view = canvas() ?: return@ui null
                                val graph = view.graph
                                val transform = graph.view
                                val cell = graph.selectionCell as? com.mxgraph.model.mxCell
                                val box = cell?.let { graph.view.getState(it)?.rectangle }
                                val visible = view.graphControl.visibleRect
                                val scale = transform.scale
                                // Capture raw geometry even if an offscreen node prevents inspection.
                                state = mapOf("scale" to scale, "dx" to transform.translate.x, "dy" to transform.translate.y,
                                    "visible" to visible.toString(), "bounds" to graph.graphBounds.rectangle.toString(),
                                    "selected" to cell?.value?.toString(), "selectionBounds" to box?.toString())
                                if (diagramButton("Fit Content") == null) return@ui null
                                if (zoomedOut && scale !in 0.75..0.89) return@ui null
                                if (selected != null && (cell?.value != selected || scale != 1.0 ||
                                        box == null || !visible.contains(box))) return@ui null
                                GoAcceptanceDiagram.inspect(editor.getComponent(), expected, GoGraphEdge(source, dependency))
                            } ?: return@await false
                            observed = sample
                            val image = robot.createScreenCapture(sample.viewport)
                            rows = sample.labelRows(image)
                            // At the deliberate zoom-out the glyphs shrink with the graph.
                            val minimumRows = if (zoomedOut) 8 else 10
                            (zoomedOut || sample.scale >= 0.9) && rows.values.all { it >= minimumRows } && sample.edgePainted(image)
                        }
                    } finally {
                        screenshot(label, null)
                        writeJson(traces.resolve("$label.json"), mapOf("runId" to runId,
                            "viewport" to observed?.viewport?.toString(), "scale" to observed?.scale, "labelRows" to rows,
                            "view" to state, "expectedSelection" to selected,
                            "edge" to observed?.edge?.toString(), "nodes" to observed?.cells?.mapValues { it.value.toString() }))
                    }
                }
                captureDiagram("diagram", initial)
                val toggle = edt { find<JCheckBox>(editor.getComponent()) { it.text == "Direct only" && it.isShowing }.single() }
                clickComponent(toggle)
                await("$id direct requirements", 30) { edt {
                    toggle.isSelected && editor.data == initial.direct()
                } }
                captureDiagram("direct", initial.direct())
                clickComponent(toggle)
                await("$id all requirements", 30) { edt { !toggle.isSelected && editor.data == initial } }
                fun zoomOut(suffix: String) {
                    await("$id zoom ready", 15) { edt {
                        val view = canvas() ?: return@edt false
                        view.viewport.width > 0 && view.graph.view.scale >= 0.9 && diagramButton("Zoom Out") != null
                    } }
                    clickComponent(edt { requireNotNull(diagramButton("Zoom Out")) })
                    captureDiagram(suffix, initial, zoomedOut = true)
                }
                // Ensure Fit changes the scale even when the opening view already fit.
                zoomOut("zoom-out")
                clickComponent(edt { requireNotNull(diagramButton("Fit Content")) })
                captureDiagram("fit", initial)
                zoomOut("before-search")
                val next = ui {
                    find<JTextField>(editor.getComponent()) { it.isEditable }.single().text = dependency
                    find<JButton>(editor.getComponent()) { it.text == "Find Next" }.single()
                }
                clickComponent(next)
                captureDiagram("search", initial, selected = dependency)
                check(!launched.get() && edt { RunManager.getInstance(project).allSettings.toSet() == runSettings }) {
                    "Graph created a native console execution or Run Configuration"
                }
                maintenance.add(mapOf("id" to id, "view" to "diagram", "roots" to initial.roots,
                    "nodes" to initial.nodes.size, "edges" to initial.edges.size, "observedEdge" to true))
            } finally {
                connection.disconnect()
                edt { manager.openFiles.filter { it !in openBefore && it is GoModuleGraphFile }.forEach(manager::closeFile) }
                writeJson(traces.resolve("$activeCase-module-actions.json"), mapOf("runId" to runId, "actions" to maintenance))
            }
        }
        fun awaitIndependentVersions(first: String, second: String) {
            await("module maintenance independent graph", 180) { edt {
                val current = sync.snapshot
                sync.packagesCurrent() && !sync.packageRefreshPending() && current.status == GoResolutionStatus.RESOLVED &&
                    current.contexts[a]?.let { c -> !c.vendorActive && c.dependencies.singleOrNull { it.module.path == module }?.module?.version == first } == true &&
                    current.contexts[b]?.let { c -> !c.vendorActive && c.dependencies.singleOrNull { it.module.path == module }?.module?.version == second } == true
            } }
        }
        editorFixtureRestorationFailed = true
        try {
            val versionDir = Files.createDirectories(proxy.resolve("$module/@v"))
            Files.createDirectories(cache)
            val dependencyManifest = "module $module\n\ngo 1.23.0\n"
            Files.writeString(versionDir.resolve("list"), versions.joinToString("\n", postfix = "\n"))
            for ((i, v) in versions.withIndex()) {
                Files.writeString(versionDir.resolve("$v.mod"), dependencyManifest)
                Files.writeString(versionDir.resolve("$v.info"), "{\"Version\":\"$v\",\"Time\":\"2024-01-01T00:00:00Z\"}")
                java.util.zip.ZipOutputStream(Files.newOutputStream(versionDir.resolve("$v.zip"))).use { zip ->
                    for ((name, text) in listOf("go.mod" to dependencyManifest, "dep.go" to "package dep\nfunc Value() string { return \"R28_MVS_$i\" }\n")) {
                        zip.putNextEntry(java.util.zip.ZipEntry("$module@$v/$name")); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry()
                    }
                }
            }
            configure("off")
            val before = sync.snapshot
            for ((dir, i) in listOf(a to 0, b to 1)) {
                val pending = Files.createDirectory(scratch.resolve(dir.fileName))
                Files.writeString(pending.resolve("go.mod"), "module example.invalid/${dir.fileName}\n\ngo 1.23.0\n\nrequire $module ${versions[i]}\n")
                Files.writeString(pending.resolve("go.sum"), sum)
                Files.writeString(pending.resolve("main.go"), "package main\nimport (\"fmt\"; dep \"$module\")\nfunc main(){fmt.Println(dep.Value())}\n")
                Files.move(pending, dir)
            }
            refresh(); observe("independent", false, 0, 1, false, before)
            val independent = sync.snapshot
            Files.writeString(work, manifest); refresh(); configure("auto")
            observe("workspace", true, 1, 1, false, independent)
            val selected = sync.snapshot
            Files.writeString(work, manifest + replace); refresh()
            observe("replacement", true, 2, 2, true, selected)
            val replaced = sync.snapshot
            Files.writeString(work, manifest); refresh()
            observe("drop-replacement", true, 1, 1, false, replaced)
            val restored = sync.snapshot
            Files.delete(work); Files.deleteIfExists(workSum); refresh()
            observe("independent-restored", false, 0, 1, false, restored)
            // Independently generated module vendors survive all workspace phases.
            // Go must ignore them when a workspace is active, even without a workspace vendor.
            val pendingA = scratch.resolve("pending-member-a-vendor")
            val pendingB = scratch.resolve("pending-member-b-vendor")
            prepareVendor(a, false, pendingA, "R28_MEMBER_A", "R28_MVS_0")
            prepareVendor(b, false, pendingB, "R28_MEMBER_B", "R28_MVS_1")
            val independentCache = sync.snapshot
            for ((pending, dir) in listOf(pendingA to a, pendingB to b)) {
                val target = dir.resolve("vendor")
                Files.move(pending, target)
                for (file in listOf(target.resolve("modules.txt"), target.resolve("$module/dep.go")))
                    memberVendorFiles[file] = Files.readAllBytes(file)
            }
            refresh(); observe("independent-vendor", false, 0, 1, false, independentCache, "MEMBER", true)
            val separateVendors = sync.snapshot
            Files.writeString(work, manifest); refresh()
            observe("workspace-ignores-member-vendors", true, 1, 1, false, separateVendors, "NONE", true)
            val workspaceCache = sync.snapshot
            prepareVendor(base, true, heldWorkspaceVendor, "R28_WORK_VENDOR", "R28_MVS_1")
            Files.move(heldWorkspaceVendor, workspaceVendor); refresh()
            observe("workspace-vendor", true, 1, 1, false, workspaceCache, "WORKSPACE", true)
            val vendoredWorkspace = sync.snapshot
            Files.move(workspaceVendor, heldWorkspaceVendor); refresh()
            observe("workspace-vendor-removed", true, 1, 1, false, vendoredWorkspace, "NONE", true)
            val unvendoredWorkspace = sync.snapshot
            Files.move(heldWorkspaceVendor, workspaceVendor); refresh()
            observe("workspace-vendor-restored", true, 1, 1, false, unvendoredWorkspace, "WORKSPACE", true)
            val restoredWorkspace = sync.snapshot
            Files.move(workspaceVendor, heldWorkspaceVendor)
            Files.delete(work); Files.deleteIfExists(workSum); refresh()
            observe("independent-vendors-restored", false, 0, 1, false, restoredWorkspace, "MEMBER", true)
            check(memberVendorsPreserved())
            check(Files.readString(a.resolve("go.mod")).contains("require $module v1.0.0") && Files.readString(b.resolve("go.mod")).contains("require $module v1.1.0"))
            maintenancePrimary = listOf(base.resolve("go.mod"), base.resolve("go.sum")).associateWith { path ->
                path.takeIf { Files.isRegularFile(it) }?.let(Files::readAllBytes)
            }
            val unchangedB = Files.readAllBytes(b.resolve("go.mod"))
            check(a.resolve("vendor").toFile().deleteRecursively() && b.resolve("vendor").toFile().deleteRecursively())
            refresh(); awaitIndependentVersions(versions[0], versions[1])
            val mod = a.resolve("go.mod")
            runMaintenance("GoModDownload", mod, "Download Go Dependencies")
            runMaintenance("GoModVerify", mod, "Verify Go Dependencies", marker = "all modules verified")
            runGraph("GoModGraph", mod, "example.invalid/${a.fileName}", "$module@${versions[0]}")
            runMaintenance("GoModTidy", mod, "Tidy Go Module")
            awaitIndependentVersions(versions[0], versions[1])
            runMaintenance("GoDependencyVersions", mod, "Go Get: $module@${versions[2]}", selectVersion = true)
            check(Files.readString(mod).contains("require $module ${versions[2]}") && Files.readAllBytes(b.resolve("go.mod")).contentEquals(unchangedB))
            awaitIndependentVersions(versions[2], versions[1])
            // Resolve the dependency observation action by its real context and
            // module identity. Check the actual editor destination, not a path label.
            val manager = FileEditorManager.getInstance(project)
            val previouslyOpen = edt { manager.openFiles.toSet() }
            val target = cache.resolve("$module@${versions[2]}/go.mod").toRealPath()
            try {
                edt {
                    val snapshot = sync.snapshot
                    val actions = goDependencyNavigationActions(project, GoObservationKey("dependency", a, listOf(module)), snapshot)
                    actions.single { it.first == "Open dependency go.mod" }.second()
                }
                await("dependency observation opened selected manifest", 30) { edt {
                    manager.selectedFiles.any { goSameHostFile(it.toNioPath(), target) }
                } }
                screenshot("$activeCase-dependency-manifest", null)
                val view = com.intellij.ide.projectView.ProjectView.getInstance(project)
                val window = edt { requireNotNull(com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow("Project")) }
                val wasVisible = edt { window.isVisible }
                try {
                    edt {
                        window.show()
                        val snapshot = sync.snapshot
                        goDependencyNavigationActions(project, GoObservationKey("dependency", a, listOf(module)), snapshot)
                            .single { it.first == "Show dependency sources" }.second()
                    }
                    await("dependency observation selected actual source root", 30) { edt {
                        val tree = view.currentProjectViewPane?.tree ?: return@edt false
                        val selection = tree.selectionPath ?: return@edt false
                        val selected = DataManager.getInstance().getDataContext(tree).getData(CommonDataKeys.VIRTUAL_FILE)
                        tree.isShowing && selection.path.any { it.toString().contains("External Libraries") } &&
                            selected?.isDirectory == true && goSameHostFile(selected.toNioPath(), target.parent)
                    } }
                    screenshot("$activeCase-dependency-source-tree", null)
                } finally { edt { if (!wasVisible) window.hide() } }
            } finally { edt { manager.openFiles.filter { it !in previouslyOpen }.forEach { manager.closeFile(it) } } }
            runMaintenance("GoModVendor", mod, "Vendor Go Module")
            check(Files.readString(a.resolve("vendor/modules.txt")).contains("$module ${versions[2]}"))
            // This workspace intentionally excludes the primary project module.
            Files.writeString(work, "go 1.23.0\nuse (\n ./r28-mvs-a\n ./r28-mvs-b\n)\n")
            refresh()
            runMaintenance("GoModVendor", mod, "Vendor Go Module", expectedExit = 1, marker = "Use Vendor Go Workspace")
            runMaintenance("GoWorkSync", work, "Sync Go Workspace")
            check(Files.readString(b.resolve("go.mod")).contains("require $module ${versions[2]}"))
            runGraph("GoWorkGraph", work, "example.invalid/${b.fileName}", "$module@${versions[2]}")
            runMaintenance("GoWorkVendor", work, "Vendor Go Workspace")
            check(Files.readString(workspaceVendor.resolve("modules.txt")).contains("$module ${versions[2]}"))
            check(maintenancePrimary.all { (path, bytes) -> if (bytes == null) !Files.exists(path) else Files.readAllBytes(path).contentEquals(bytes) }) {
                "Module maintenance unexpectedly modified primary project manifests"
            }
            writeJson(traces.resolve("$activeCase-module-actions.json"), mapOf("runId" to runId, "actions" to maintenance,
                "selectedVersion" to versions[2], "dependencyManifestOpened" to true, "workspaceSynced" to true, "primaryUnchanged" to true))
        } catch (failure: Throwable) {
            runCatching { screenshot("$activeCase-before-cleanup-failure", null) }
            runCatching { writeJson(traces.resolve("$activeCase-before-cleanup-failure.json"), mapOf("runId" to runId,
                "completedPhases" to phases, "executions" to executions, "status" to sync.snapshot.status.name,
                "contexts" to sync.snapshot.contexts.mapKeys { it.key.fileName.toString() }.mapValues { it.value.status.name })) }
            throw failure
        } finally {
            Files.deleteIfExists(work); Files.deleteIfExists(workSum)
            check(workspaceVendor.toFile().deleteRecursively())
            check(a.toFile().deleteRecursively() && b.toFile().deleteRecursively())
            // On failure preserve fixture isolation even if a maintenance regression touched the primary module.
            maintenancePrimary.forEach { (path, bytes) ->
                if (bytes == null) Files.deleteIfExists(path)
                else if (!Files.isRegularFile(path) || !Files.readAllBytes(path).contentEquals(bytes)) Files.write(path, bytes)
            }
            refresh()
            edt { val saved = GoSettings.coreDraft(project); if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved) }
            await("MVS fixture cleanup", 180) { edt {
                val graph = sync.snapshot
                !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                    graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.contexts.keys == setOf(base) && GoSettings.coreDraft(project) == baseline
            } }
            openGoSource(); awaitEditorSession(); editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases, "executions" to executions,
            "navigations" to navigations, "projectRestored" to (GoSettings.coreDraft(project) == baseline), "fixturesRemoved" to listOf(a,b,work,workSum,workspaceVendor).none { Files.exists(it) }))
        screenshot("$activeCase-completed", null)
    }

    private fun localProxyAndVendorModes() {
        val base = root.resolve("project").toRealPath()
        val scratch = root.resolve("r28-proxy-fixture")
        val consumer = base.resolve("r28-proxy-consumer")
        val module = "example.invalid/r28-proxy-dep"
        val version = "v1.0.0"
        val cache = scratch.resolve("cache")
        val emptyCache = scratch.resolve("offline-cache")
        val proxy = scratch.resolve("proxy")
        val proxyUrl = proxy.toUri().toString()
        val vendor = consumer.resolve("vendor")
        val primaryVendor = base.resolve("vendor")
        val held = scratch.resolve("held-vendor")
        val sum = "$module $version h1:1Mi1udKOaYIgYIplRIob2/6PfnJoxNbiNqv4PzFgack=\n" +
            "$module $version/go.mod h1:IwZk7QtEg2gcKptW9aOsdTvOTn6bANxoqhNYeJXU+FQ=\n"
        val marker = consumer.resolve("result.txt")
        val baseline = GoSettings.coreDraft(project)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val phases = mutableListOf<Map<String, Any>>()
        val executions = mutableListOf<Map<String, Any>>()
        var offlineMiss: Map<String, Any>? = null
        var vendorFailure: Map<String, Any>? = null
        var coldCache: Map<String, Boolean>? = null
        check(!Files.exists(scratch) && !Files.exists(consumer) && !Files.exists(primaryVendor))
        openGoSource(); awaitEditorSession()
        check(GoSettings.autoLibraries(project))
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun configure(mode: GoDependencyMode, proxyValue: String, cachePath: Path) = edt {
            val old = GoSettings.coreDraft(project)
            val next = old.copy(local = old.local.copy(dependencyMode = mode, environment = old.local.environment + mapOf(
                "GOPROXY" to proxyValue, "GOMODCACHE" to cachePath.toString(), "GOSUMDB" to "off", "GONOPROXY" to "none", "GOWORK" to "off")))
            if (next != old) GoSettings.applyProjectCore(project, next, old)
        }
        fun archivePresent(cachePath: Path) = Files.isRegularFile(cachePath.resolve("cache/download/$module/@v/$version.zip"))
        fun observe(phase: String, mode: GoDependencyMode, proxyValue: String, cachePath: Path, source: GoSourceKind,
                    prior: GoProjectSnapshot?) {
            val expectedRoot = if (source == GoSourceKind.VENDOR) vendor.resolve(module) else cachePath.resolve("$module@$version")
            val cacheExpected = cachePath == cache
            await("file proxy / vendor $phase", 180) { edt {
                val graph = sync.snapshot
                val context = graph.contexts[consumer]
                val dep = context?.dependencies?.singleOrNull { it.module.path == module && it.module.version == version }
                graph !== prior && !sync.packageRefreshPending() && sync.packagesCurrent() &&
                    graph.status == GoResolutionStatus.RESOLVED && graph.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    context != null && context.status == GoResolutionStatus.RESOLVED &&
                    context.effectiveEnvironment["GOPROXY"] == proxyValue && context.effectiveEnvironment["GOMODCACHE"] == cachePath.toString() &&
                    context.vendorActive == (source == GoSourceKind.VENDOR) &&
                    dep != null && dep.source == source && dep.root == expectedRoot && dep.packageDirectories[module] == expectedRoot &&
                    graph.contexts[base]?.status == GoResolutionStatus.RESOLVED && archivePresent(cachePath) == cacheExpected
            } }
            phases.add(edt {
                val graph = sync.snapshot
                val context = graph.contexts.getValue(consumer)
                val dep = context.dependencies.single { it.module.path == module }
                check(GoSettings.projectConfiguration(project).dependencyMode == mode)
                check(Files.readString(consumer.resolve("go.sum")) == sum)
                mapOf("phase" to phase, "mode" to mode.name, "proxy" to (if (context.effectiveEnvironment["GOPROXY"] == proxyUrl) "FILE" else context.effectiveEnvironment.getValue("GOPROXY")),
                    "cache" to cachePath.fileName.toString(), "archivePresent" to archivePresent(cachePath),
                    "source" to requireNotNull(dep.source).name, "version" to dep.module.version,
                    "rootMatches" to (dep.root == expectedRoot && dep.packageDirectories[module] == expectedRoot),
                    "vendorActive" to context.vendorActive, "vendorPresent" to Files.isDirectory(vendor),
                    "status" to graph.status.name, "projection" to graph.nativeProjection.name)
            })
            writeJson(traces.resolve("$activeCase-$phase-observed.json"), mapOf("runId" to runId, "observation" to phases.last()))
        }
        fun runConsumer(phase: String, expected: String) {
            Files.deleteIfExists(marker)
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-$phase", customize = { cfg ->
                cfg.directory = consumer.toString()
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, console ->
                val result = Files.readString(marker)
                check(result == expected && expected in console) { "Unexpected dependency selected in $phase: $result" }
                executions.add(mapOf("phase" to phase, "exit" to exit, "marker" to result))
            })
        }
        editorFixtureRestorationFailed = true
        try {
            val versionDir = Files.createDirectories(proxy.resolve("$module/@v"))
            Files.createDirectories(cache); Files.createDirectories(emptyCache)
            val dependencyManifest = "module $module\n\ngo 1.23.0\n"
            val dependencySource = "package dep\nfunc Value() string { return \"R28_PROXY_CACHE\" }\n"
            Files.writeString(versionDir.resolve("list"), "$version\n")
            Files.writeString(versionDir.resolve("$version.mod"), dependencyManifest)
            Files.writeString(versionDir.resolve("$version.info"), "{\"Version\":\"$version\",\"Time\":\"2024-01-01T00:00:00Z\"}")
            java.util.zip.ZipOutputStream(Files.newOutputStream(versionDir.resolve("$version.zip"))).use { zip ->
                for ((name, text) in listOf("go.mod" to dependencyManifest, "dep.go" to dependencySource)) {
                    zip.putNextEntry(java.util.zip.ZipEntry("$module@$version/$name")); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry()
                }
            }
            val initialCache = mapOf("archivePresent" to archivePresent(cache), "modulePresent" to Files.exists(cache.resolve("$module@$version")))
            check(initialCache.values.none { it })
            coldCache = initialCache
            configure(GoDependencyMode.MOD, proxyUrl, cache)
            val pending = Files.createDirectory(scratch.resolve("consumer"))
            Files.writeString(pending.resolve("go.mod"), "module example.invalid/r28-proxy-consumer\n\ngo 1.23.0\n\nrequire $module $version\n")
            Files.writeString(pending.resolve("go.sum"), sum)
            Files.writeString(pending.resolve("main.go"), """package main
                import ("fmt"; "os"; dep "$module")
                func main(){v:=dep.Value(); if err:=os.WriteFile("result.txt",[]byte(v),0600);err!=nil{panic(err)};fmt.Println(v)}
                """.trimIndent() + "\n")
            val before = sync.snapshot
            Files.move(pending, consumer); refresh()
            observe("proxy-mod", GoDependencyMode.MOD, proxyUrl, cache, GoSourceKind.CACHE, before)
            runConsumer("proxy-mod", "R28_PROXY_CACHE")
            val cached = sync.snapshot
            configure(GoDependencyMode.READONLY, "off", cache)
            observe("offline-readonly", GoDependencyMode.READONLY, "off", cache, GoSourceKind.CACHE, cached)
            runConsumer("offline-readonly", "R28_PROXY_CACHE")
            // Prepare vendor by the real CLI, then give its copy a distinct canary.
            // No CLI result is used as the evidence of the IDE's selected source.
            val invocation = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project)))
            val log = traces.resolve("$activeCase-vendor-fixture.log")
            val process = ProcessBuilder(invocation.executable, "mod", "vendor").directory(consumer.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile()).apply { environment().clear(); environment().putAll(invocation.environment) }.start()
            if (!process.waitFor(90, TimeUnit.SECONDS)) { process.destroyForcibly(); error("Vendor fixture command timed out") }
            check(process.exitValue() == 0 && Files.isRegularFile(vendor.resolve("modules.txt")))
            val vendorSource = vendor.resolve("$module/dep.go")
            check(Files.readString(vendorSource) == dependencySource)
            Files.writeString(vendorSource, dependencySource.replace("R28_PROXY_CACHE", "R28_PROXY_VENDOR"))
            // Global VENDOR mode applies to both modules. Provide valid empty
            // metadata for the dependency-free primary fixture, so the case isolates
            // the consumer rather than testing absent metadata in the primary.
            Files.createDirectory(primaryVendor)
            Files.writeString(primaryVendor.resolve("modules.txt"), "")
            val readonly = sync.snapshot
            configure(GoDependencyMode.VENDOR, "off", emptyCache); refresh()
            observe("vendor-empty-cache", GoDependencyMode.VENDOR, "off", emptyCache, GoSourceKind.VENDOR, readonly)
            runConsumer("vendor-empty-cache", "R28_PROXY_VENDOR")
            val explicitVendor = sync.snapshot
            configure(GoDependencyMode.AUTO, "off", emptyCache)
            observe("auto-vendor", GoDependencyMode.AUTO, "off", emptyCache, GoSourceKind.VENDOR, explicitVendor)
            val automatic = sync.snapshot
            configure(GoDependencyMode.READONLY, "off", emptyCache)
            await("readonly offline miss despite vendor on disk", 180) { edt {
                val graph = sync.snapshot
                graph !== automatic && !sync.packageRefreshPending() && sync.packagesCurrent() &&
                    graph.status == GoResolutionStatus.PARTIAL && graph.contexts[base]?.status == GoResolutionStatus.RESOLVED &&
                    graph.contexts[consumer]?.status in setOf(GoResolutionStatus.FAILED, GoResolutionStatus.PARTIAL, GoResolutionStatus.STALE) &&
                    graph.diagnosticReport.groups.any { it.key.cause == GoQueryCause.PROXY_OFF && it.occurrences.any { fact -> fact.exitCode != null && fact.exitCode != 0 } }
            } }
            val failure = edt {
                val graph = sync.snapshot
                check(Files.isDirectory(vendor) && !archivePresent(emptyCache))
                mapOf("status" to graph.status.name, "primaryStatus" to graph.contexts.getValue(base).status.name,
                    "consumerStatus" to graph.contexts.getValue(consumer).status.name, "vendorPresent" to Files.isDirectory(vendor),
                    "archivePresent" to archivePresent(emptyCache), "cause" to graph.diagnosticReport.groups.first { it.key.cause == GoQueryCause.PROXY_OFF }.key.cause.name,
                    "exitCodes" to graph.diagnosticReport.groups.filter { it.key.cause == GoQueryCause.PROXY_OFF }.flatMap { it.occurrences.mapNotNull { fact -> fact.exitCode } })
            }
            offlineMiss = failure
            writeJson(traces.resolve("$activeCase-readonly-miss.json"), mapOf("runId" to runId, "observation" to failure))
            val failed = sync.snapshot
            configure(GoDependencyMode.AUTO, "off", emptyCache)
            observe("auto-recovered", GoDependencyMode.AUTO, "off", emptyCache, GoSourceKind.VENDOR, failed)
            runConsumer("auto-recovered", "R28_PROXY_VENDOR")
            val recovered = sync.snapshot
            configure(GoDependencyMode.MOD, "off", cache)
            observe("mod-bypass", GoDependencyMode.MOD, "off", cache, GoSourceKind.CACHE, recovered)
            runConsumer("mod-bypass", "R28_PROXY_CACHE")
            val bypass = sync.snapshot
            configure(GoDependencyMode.AUTO, "off", cache)
            observe("auto-existing", GoDependencyMode.AUTO, "off", cache, GoSourceKind.VENDOR, bypass)
            val existing = sync.snapshot
            Files.move(vendor, held); refresh()
            observe("auto-renamed", GoDependencyMode.AUTO, "off", cache, GoSourceKind.CACHE, existing)
            runConsumer("auto-renamed", "R28_PROXY_CACHE")
            val renamed = sync.snapshot
            Files.move(held, vendor); refresh()
            observe("auto-restored", GoDependencyMode.AUTO, "off", cache, GoSourceKind.VENDOR, renamed)
            runConsumer("auto-restored", "R28_PROXY_VENDOR")
            // A present but inconsistent vendor manifest must not silently
            // select the usable cache. Only real VFS changes trigger resolution.
            val metadata = vendor.resolve("modules.txt")
            val validMetadata = Files.readString(metadata)
            val validSource = Files.readString(vendorSource)
            val manifestText = Files.readString(consumer.resolve("go.mod"))
            val invalidMetadata = ""
            check(validMetadata.isNotBlank() && "## explicit" in validMetadata && archivePresent(cache))
            val beforeInvalid = sync.snapshot
            Files.writeString(metadata, invalidMetadata); refresh()
            fun inconsistentGroups(graph: GoProjectSnapshot) = graph.diagnosticReport.groups.filter {
                it.key.context == consumer && it.key.cause == GoQueryCause.VENDOR &&
                    it.key.parameters.subtype == GoCauseSubtype.VENDOR_INCONSISTENT
            }
            await("inconsistent vendor isolated", 180) { edt {
                val graph = sync.snapshot
                graph !== beforeInvalid && !sync.packageRefreshPending() && sync.packagesCurrent() &&
                    graph.status == GoResolutionStatus.PARTIAL && graph.contexts[base]?.status == GoResolutionStatus.RESOLVED &&
                    graph.contexts[consumer]?.status in setOf(GoResolutionStatus.FAILED, GoResolutionStatus.PARTIAL, GoResolutionStatus.STALE) &&
                    inconsistentGroups(graph).any { it.occurrences.any { fact -> fact.exitCode != null && fact.exitCode != 0 } }
            } }
            val invalidGraph = sync.snapshot
            val failureObservation = edt {
                val graph = sync.snapshot
                val groups = inconsistentGroups(graph)
                check(groups.isNotEmpty())
                mapOf("status" to graph.status.name, "primaryStatus" to graph.contexts.getValue(base).status.name,
                    "consumerStatus" to graph.contexts.getValue(consumer).status.name,
                    "cause" to groups.first().key.cause.name, "subtype" to requireNotNull(groups.first().key.parameters.subtype).name,
                    "exitCodes" to groups.flatMap { it.occurrences.mapNotNull { fact -> fact.exitCode } },
                    "cachePresent" to archivePresent(cache), "vendorPresent" to Files.isDirectory(vendor),
                    "metadataUnchanged" to (Files.readString(metadata) == invalidMetadata),
                    "sourceUnchanged" to (Files.readString(vendorSource) == validSource))
            }
            Files.deleteIfExists(marker)
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-inconsistent-vendor", expectedExit = null, customize = { cfg ->
                cfg.directory = consumer.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, console ->
                check(exit != 0 && "inconsistent vendoring" in console && !Files.exists(marker))
                check("R28_PROXY_CACHE" !in console && "R28_PROXY_VENDOR" !in console)
                val filesUnchanged = Files.readString(metadata) == invalidMetadata && Files.readString(vendorSource) == validSource &&
                    Files.readString(consumer.resolve("go.mod")) == manifestText && Files.readString(consumer.resolve("go.sum")) == sum
                check(filesUnchanged) { "Failed build changed dependency files" }
                vendorFailure = failureObservation + mapOf("runExit" to exit, "runtimeMarker" to Files.exists(marker), "filesUnchanged" to filesUnchanged)
            })
            writeJson(traces.resolve("$activeCase-inconsistent-vendor-observed.json"), mapOf("runId" to runId, "observation" to requireNotNull(vendorFailure)))
            Files.writeString(metadata, validMetadata); refresh()
            observe("auto-metadata-repaired", GoDependencyMode.AUTO, "off", cache, GoSourceKind.VENDOR, invalidGraph)
            runConsumer("auto-metadata-repaired", "R28_PROXY_VENDOR")
            val repaired = sync.snapshot
            check(vendor.toFile().deleteRecursively() && !Files.exists(vendor)); refresh()
            observe("auto-deleted", GoDependencyMode.AUTO, "off", cache, GoSourceKind.CACHE, repaired)
            runConsumer("auto-deleted", "R28_PROXY_CACHE")
            // Prepare a new vendor tree using the Go CLI, outside observed roots;
            // publish once by a real directory creation/move, not by Refresh action.
            val fresh = scratch.resolve("fresh-vendor")
            val freshInvocation = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project)))
            val freshLog = traces.resolve("$activeCase-fresh-vendor-fixture.log")
            val freshProcess = ProcessBuilder(freshInvocation.executable, "mod", "vendor", "-o", fresh.toString())
                .directory(consumer.toFile()).redirectErrorStream(true).redirectOutput(freshLog.toFile()).apply {
                    environment().clear(); environment().putAll(freshInvocation.environment)
                }.start()
            if (!freshProcess.waitFor(90, TimeUnit.SECONDS)) { freshProcess.destroyForcibly(); error("Fresh vendor fixture command timed out") }
            check(freshProcess.exitValue() == 0 && Files.readString(fresh.resolve("modules.txt")) == validMetadata)
            val freshSource = fresh.resolve("$module/dep.go")
            check(Files.readString(freshSource) == dependencySource)
            Files.writeString(freshSource, validSource)
            val deleted = sync.snapshot
            Files.move(fresh, vendor); refresh()
            observe("auto-recreated", GoDependencyMode.AUTO, "off", cache, GoSourceKind.VENDOR, deleted)
            runConsumer("auto-recreated", "R28_PROXY_VENDOR")
        } catch (failure: Throwable) {
            runCatching { screenshot("$activeCase-before-cleanup-failure", null) }
            runCatching {
                val state = edt {
                    val graph = sync.snapshot
                    mapOf("runId" to runId, "lastCompleted" to phases.lastOrNull()?.get("phase"),
                        "status" to graph.status.name, "projection" to graph.nativeProjection.name,
                        "pending" to sync.packageRefreshPending(), "current" to sync.packagesCurrent(),
                        "contexts" to graph.contexts.mapKeys { it.key.fileName.toString() }.mapValues { it.value.status.name },
                        "causes" to graph.diagnosticReport.groups.map { it.key.cause.name })
                }
                writeJson(traces.resolve("$activeCase-before-cleanup-failure.json"), state)
            }
            throw failure
        } finally {
            check(consumer.toFile().deleteRecursively()) { "Could not remove proxy consumer fixture" }
            Files.deleteIfExists(primaryVendor.resolve("modules.txt")); Files.deleteIfExists(primaryVendor)
            refresh()
            edt {
                val saved = GoSettings.coreDraft(project)
                if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved)
            }
            await("proxy fixture cleanup", 180) { edt {
                val graph = sync.snapshot
                !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                    graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.contexts.keys == setOf(base) &&
                    GoSettings.coreDraft(project) == baseline
            } }
            openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases, "executions" to executions,
            "offlineMiss" to requireNotNull(offlineMiss), "vendorFailure" to requireNotNull(vendorFailure), "coldCache" to requireNotNull(coldCache), "projectRestored" to (GoSettings.coreDraft(project) == baseline),
            "consumerRemoved" to !Files.exists(consumer)))
        screenshot("$activeCase-completed", null)
    }

    /** C18-03/CP05: actual package/file/library/multi-package and foreign target builds. */
    private fun buildTargets() {
        val base = root.resolve("project").toRealPath()
        val outputFile = root.resolve("build-output")
        val library = base.resolve("r28-build-library")
        val targetOs = if (System.getProperty("os.name").startsWith("Linux")) "windows" else "linux"
        val foreign = root.resolve(if (targetOs == "windows") "r28-foreign.exe" else "r28-foreign")
        val foreignEnvironment = mapOf("GOOS" to targetOs, "GOARCH" to "amd64", "CGO_ENABLED" to "0")
        val phases = mutableListOf<Map<String, Any>>()
        check(!Files.exists(library) && !Files.exists(foreign))
        Files.createDirectory(library)
        Files.writeString(library.resolve("library.go"), "package library\nfunc Value() int { return 7 }\n")
        val originalDraft = edt { GoSettings.coreDraft(project) }
        fun build(label: String, target: String, targetKind: GoTargetKind, output: Path?, cross: Boolean = false) {
            execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-$label", customize = { cfg ->
                cfg.target = target; cfg.targetKind = targetKind; cfg.output = output?.toString().orEmpty()
                cfg.captureIntent(if (cross) cfg.local.copy(environment = foreignEnvironment) else cfg.local, resetMissingBinding = true)
            }, verify = { exit, _ ->
                val bytes = output?.let { Files.readAllBytes(it) }
                check(!Files.exists(base.resolve("run-marker.txt")))
                if (bytes != null) check(bytes.size > 64)
                if (cross) check(bytes != null && (if (targetOs == "windows") bytes.take(2).map { it.toInt() and 255 } == listOf(77, 90)
                    else bytes.take(4).map { it.toInt() and 255 } == listOf(127, 69, 76, 70))) { "Foreign output has wrong executable header" }
                phases.add(mapOf("phase" to label, "exit" to exit, "size" to (bytes?.size ?: 0),
                    "magic" to bytes?.take(4)?.joinToString("") { "%02x".format(it.toInt() and 255) }.orEmpty(),
                    "runtimeMarker" to Files.exists(base.resolve("run-marker.txt"))))
            })
        }
        editorFixtureRestorationFailed = true
        try {
            build("file", "main.go", GoTargetKind.FILES, outputFile)
            build("library", "./r28-build-library", GoTargetKind.PACKAGE, null)
            build("multiple", "./...", GoTargetKind.PACKAGE, null)
            // No Windows desktop lane is needed: the output is built, not executed.
            run {
                build("cross", ".", GoTargetKind.PACKAGE, foreign, cross = true)
                execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-cross-rejected", expectedExit = 1, customize = { cfg ->
                    cfg.captureIntent(cfg.local.copy(environment = foreignEnvironment), resetMissingBinding = true)
                }, verify = { exit, console ->
                    check("use build-only for cross-compilation" in console && !Files.exists(base.resolve("run-marker.txt")))
                    phases.add(mapOf("phase" to "cross-rejected", "exit" to exit, "diagnostic" to console.contains("use build-only for cross-compilation"), "runtimeMarker" to Files.exists(base.resolve("run-marker.txt"))))
                })
            }
            check(edt { GoSettings.coreDraft(project) == originalDraft })
        } finally {
            Files.deleteIfExists(library.resolve("library.go")); Files.deleteIfExists(library); Files.deleteIfExists(outputFile); Files.deleteIfExists(foreign)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("build-targets-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases, "targetOS" to targetOs, "projectUnchanged" to (edt { GoSettings.coreDraft(project) } == originalDraft)))
        screenshot("$activeCase-completed", null)
    }

    /** C18-09/10a: whole-package pattern, real benchmark and retained test executable. */
    private fun testModes() {
        val base = root.resolve("project").toRealPath()
        val artifact = root.resolve("r28-retained.test")
        val marker = base.resolve("test-marker.txt")
        val benchmark = base.resolve("r28_benchmark_test.go")
        val fuzzMarker = base.resolve("r28-fuzz-marker.txt")
        val phases = mutableListOf<Map<String, Any>>()
        check(!Files.exists(benchmark) && !Files.exists(artifact) && !Files.exists(fuzzMarker))
        Files.writeString(benchmark, "package main\nimport (\n \"os\"\n \"testing\"\n)\nfunc BenchmarkR28(b *testing.B) { for i := 0; i < b.N; i++ { if value() != 42 { b.Fatal(\"wrong value\") } }; if err := os.WriteFile(\"test-marker.txt\", []byte(\"R28_BENCH\"), 0600); err != nil { b.Fatal(err) } }\n")
        Files.writeString(benchmark, "func FuzzR28(f *testing.F) { f.Add(\"seed\"); f.Fuzz(func(t *testing.T, data string) { if value() != 42 { t.Fatal(\"wrong value\") }; if err := os.WriteFile(\"r28-fuzz-marker.txt\", []byte(\"R28_FUZZ\"), 0600); err != nil { t.Fatal(err) } }) }\n", java.nio.file.StandardOpenOption.APPEND)
        editorFixtureRestorationFailed = true
        try {
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-pattern", customize = { cfg ->
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "."; cfg.pattern = "^TestAcceptance$/^nested$"; cfg.flags = "-count=1"
                cfg.output = artifact.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, console ->
                val bytes = Files.readAllBytes(artifact)
                check(bytes.size > 64)
                val magic = bytes.take(4).joinToString("") { "%02x".format(it.toInt() and 255) }
                check(if (System.getProperty("os.name").startsWith("Windows")) magic.startsWith("4d5a") else if (System.getProperty("os.name").startsWith("Linux")) magic == "7f454c46" else magic in setOf("cffaedfe", "feedfacf", "cafebabe"))
                val text = Files.readString(marker)
                check(text == "GO_ACCEPTANCE_TEST" && "testStarted name='TestAcceptance'" in console && "testStarted name='nested'" in console && "testFinished name='nested'" in console && "##teamcity[testFailed" !in console)
                phases.add(mapOf("phase" to "pattern", "exit" to exit, "marker" to text, "size" to bytes.size, "magic" to magic, "parentEvent" to console.contains("testStarted name='TestAcceptance'"),
                    "nestedEvent" to console.contains("testStarted name='nested'"), "nestedFinished" to console.contains("testFinished name='nested'"), "failureEvent" to console.contains("##teamcity[testFailed")))
            })
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-benchmark", customize = { cfg ->
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "."; cfg.testMode = GoTestMode.BENCHMARK
                cfg.pattern = "^BenchmarkR28$"; cfg.flags = "-count=1 -benchtime=1x"; cfg.includeTests = false
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, console ->
                val text = Files.readString(marker)
                check(text == "R28_BENCH" && "BenchmarkR28" in console && "ns/op" in console && "testStarted name='TestAcceptance'" !in console && "##teamcity[testFailed" !in console)
                phases.add(mapOf("phase" to "benchmark", "exit" to exit, "marker" to text, "measurement" to ("BenchmarkR28" in console && "ns/op" in console),
                    "regularTestEvent" to console.contains("testStarted name='TestAcceptance'"), "failureEvent" to console.contains("##teamcity[testFailed")))
            })
            check(!Files.exists(fuzzMarker)) { "Benchmark unexpectedly executed the fuzz target" }
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-fuzz", customize = { cfg ->
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "."; cfg.testMode = GoTestMode.FUZZ
                cfg.pattern = "^FuzzR28$"; cfg.fuzzTime = "2x"; cfg.flags = "-count=1 -parallel=1"
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, console ->
                val text = Files.readString(fuzzMarker)
                check(text == "R28_FUZZ" && "FuzzR28" in console && "fuzz:" in console && "##teamcity[testFailed" !in console)
                phases.add(mapOf("phase" to "fuzz", "exit" to exit, "marker" to text, "fuzzOutput" to ("FuzzR28" in console && "fuzz:" in console),
                    "failureEvent" to console.contains("##teamcity[testFailed")))
            })
        } finally {
            Files.deleteIfExists(benchmark); Files.deleteIfExists(artifact); Files.deleteIfExists(marker); Files.deleteIfExists(fuzzMarker)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("test-modes-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        nativeTestTuning()
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases))
        screenshot("$activeCase-completed", null)
    }

    /** F08: prove typed options and project Race with actual native test
     * processes. Build constraints are evaluated by Go, not the IDE model. */
    private fun nativeTestTuning() {
        val base = root.resolve("project").toRealPath()
        val fixture = base.resolve("r29-test-tuning")
        val proof = fixture.resolve("tuning-proof.txt")
        val baseline = edt { GoSettings.coreDraft(project) }
        val effectiveFlags = edt { GoSettings.projectConfiguration(project).resolutionFlags }
        // The accepted full desktop matrix is Linux x64. Keep Count/Timeout
        // coverage on other desktop hosts without assuming a C toolchain there.
        val raceHost = System.getProperty("os.name").startsWith("Linux", true) &&
            System.getProperty("os.arch") in setOf("amd64", "x86_64")
        val phases = mutableListOf<Map<String, Any>>()
        check(!Files.exists(fixture, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        Files.createDirectory(fixture)
        editorFixtureRestorationFailed = true
        try {
            Files.writeString(fixture.resolve("tuning_test.go"), """
                package tuning
                import ("fmt"; "os"; "testing"; "time")
                func TestR29Tuning(t *testing.T) {
                    deadline, ok := t.Deadline()
                    remaining := time.Until(deadline)
                    if !ok || remaining < 25*time.Second || remaining > 30*time.Second {
                        t.Fatalf("unexpected test deadline: %v, %v", remaining, ok)
                    }
                    f, err := os.OpenFile("tuning-proof.txt", os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0600)
                    if err != nil { t.Fatal(err) }
                    _, err = fmt.Fprintf(f, "%t\n", raceEnabled)
                    if closeErr := f.Close(); closeErr != nil { t.Fatal(closeErr) }
                    if err != nil { t.Fatal(err) }
                }
            """.trimIndent() + "\n")
            Files.writeString(fixture.resolve("race_on_test.go"),
                "//go:build race\n\npackage tuning\nconst raceEnabled = true\n")
            Files.writeString(fixture.resolve("race_off_test.go"),
                "//go:build !race\n\npackage tuning\nconst raceEnabled = false\n")
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            fun configure(race: Boolean) {
                val flags = effectiveFlags.filterNot { goFlagName(it) == "race" } + if (race) "-race" else "-race=false"
                val env = if (raceHost) baseline.local.environment + ("CGO_ENABLED" to "1") else baseline.local.environment
                val draft = baseline.copy(local = baseline.local.copy(resolutionFlags = flags, environment = env))
                edt {
                    val old = GoSettings.coreDraft(project)
                    if (old != draft) GoSettings.applyProjectCore(project, draft, old)
                    check(GoSettings.projectConfiguration(project).resolutionFlags == flags)
                }
                prepareEditorFixtureSession("test-tuning-$race")
                openGoSource(); awaitEditorSession()
            }
            fun options(cfg: GoExecutionConfiguration) {
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "./r29-test-tuning"
                cfg.pattern = "^TestR29Tuning$"; cfg.flags = ""; cfg.arguments = ""
                cfg.testCount = "2"; cfg.testTimeout = "30s"
            }
            for (race in if (raceHost) listOf(false, true) else listOf(false)) {
                configure(race)
                Files.deleteIfExists(proof)
                execute(GoExecutionKind.TEST, traceLabel = "$activeCase-tuning-$race", customize = { cfg ->
                    options(cfg); cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, verify = { exit, console ->
                    val rows = Files.readAllLines(proof)
                    check(rows == List(2) { race.toString() }) { "Wrong actual count or race build constraint: $rows" }
                    check(Regex("testStarted name='TestR29Tuning'").findAll(console).count() == 2 &&
                        Regex("testFinished name='TestR29Tuning'").findAll(console).count() == 2 &&
                        "##teamcity[testFailed" !in console) { "Incorrect repeated native test events" }
                    phases.add(mapOf("phase" to "typed", "exit" to exit, "count" to rows.size,
                        "timeout" to "30s", "race" to race, "actualBuildTags" to rows))
                })
            }
            // Effective GOFLAGS is checked only after the actual toolchain
            // preflight. Both typed owners must reject a duplicate there.
            Files.deleteIfExists(proof)
            for (flag in listOf("-count=3", "-timeout=45s")) {
                execute(GoExecutionKind.TEST, traceLabel = "$activeCase-tuning-conflict-${goFlagName(flag)}",
                    expectedExit = 1, expectedConsoleMarker = "Count or timeout is set twice", customize = { cfg ->
                        options(cfg)
                        cfg.captureIntent(cfg.local.copy(environment = cfg.local.environment + ("GOFLAGS" to flag)),
                            resetMissingBinding = true)
                    }, verify = { exit, console ->
                        check("Count or timeout is set twice" in console && !Files.exists(proof))
                        phases.add(mapOf("phase" to "effective-conflict", "flag" to flag, "exit" to exit, "childRan" to false))
                    })
            }
        } finally {
            try { check(fixture.toFile().deleteRecursively()) }
            finally {
                edt {
                    val current = GoSettings.coreDraft(project)
                    if (current != baseline) GoSettings.applyProjectCore(project, baseline, current)
                    requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true)
                }
            }
            prepareEditorFixtureSession("test-tuning-cleanup"); openGoSource(); awaitEditorSession()
            check(edt { GoSettings.coreDraft(project) == baseline })
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r29-native-tuning.json"), mapOf("runId" to runId, "phases" to phases,
            "raceScope" to if (raceHost) "Linux x64: enabled and disabled" else "disabled only: C toolchain not assumed",
            "settingsRestored" to true, "fixtureRemoved" to !Files.exists(fixture)))
    }

    /** C18-09: the native directory target runs ./...; a package target
     * runs only the selected package. The test must compile adjacent source. */
    private fun recursiveTestTargets() {
        val base = root.resolve("project").toRealPath()
        val child = base.resolve("r28-recursive")
        val source = child.resolve("value.go")
        val test = child.resolve("value_test.go")
        val marker = child.resolve("child-marker.txt")
        val rootMarker = base.resolve("test-marker.txt")
        check(!Files.exists(child))
        val phases = mutableListOf<Map<String, Any>>()
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(child)
            Files.writeString(source, "package recursive\nfunc Value() int { return 73 }\n")
            Files.writeString(test, "package recursive\nimport (\n \"os\"\n \"testing\"\n)\nfunc TestR28Adjacent(t *testing.T) { if Value() != 73 { t.Fatal(\"adjacent source missing\") }; if err := os.WriteFile(\"child-marker.txt\", []byte(\"R28_ADJACENT_73\"), 0600); err != nil { t.Fatal(err) } }\n")
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("recursive-test-setup"); openGoSource(); awaitEditorSession()
            fun runTarget(label: String, kind: GoTargetKind, target: String, expectRoot: Boolean, expectChild: Boolean) {
                Files.deleteIfExists(marker); Files.deleteIfExists(rootMarker)
                execute(GoExecutionKind.TEST, traceLabel = "$activeCase-$label", customize = { cfg ->
                    cfg.targetKind = kind; cfg.target = target; cfg.flags = "-count=1"
                    cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, verify = { exit, console ->
                    val rootText = if (Files.exists(rootMarker)) Files.readString(rootMarker) else ""
                    val childText = if (Files.exists(marker)) Files.readString(marker) else ""
                    val rootEvent = "testFinished name='TestAcceptance'" in console
                    val childEvent = "testFinished name='TestR28Adjacent'" in console
                    check(rootText == (if (expectRoot) "GO_ACCEPTANCE_TEST" else "") &&
                        childText == (if (expectChild) "R28_ADJACENT_73" else "") && rootEvent == expectRoot && childEvent == expectChild &&
                        "##teamcity[testFailed" !in console) { "Unexpected test scope: $label" }
                    phases.add(mapOf("phase" to label, "exit" to exit, "rootMarker" to rootText, "childMarker" to childText,
                        "rootFinished" to rootEvent, "childFinished" to childEvent, "failureEvent" to console.contains("##teamcity[testFailed")))
                })
            }
            runTarget("root-package", GoTargetKind.PACKAGE, ".", true, false)
            runTarget("child-package", GoTargetKind.PACKAGE, "./r28-recursive", false, true)
            runTarget("recursive-directory", GoTargetKind.DIRECTORY, ".", true, true)
            runTarget("child-directory", GoTargetKind.DIRECTORY, "r28-recursive", false, true)
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-active-failure", null) }; throw e
        } finally {
            Files.deleteIfExists(marker); Files.deleteIfExists(rootMarker); Files.deleteIfExists(test); Files.deleteIfExists(source); Files.deleteIfExists(child)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("recursive-test-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases))
        screenshot("$activeCase-completed", null)
    }

    /** C18-07/08: actual child built by the secondary Go SDK with a run-local
     * linker flag, native macro and parent environment reference. Reject owned
     * flags before execution and again in real GOFLAGS preflight. */
    private fun runOverridesAndConflicts() {
        val base = root.resolve("project").toRealPath()
        val fixture = base.resolve("r28-run-overrides")
        val source = fixture.resolve("main.go")
        val proof = fixture.resolve("override-proof.json")
        val forbidden = fixture.resolve("forbidden-output")
        val secondary = Path.of(requireNotNull(System.getenv("GO_ACCEPTANCE_SECONDARY_HOME"))).toRealPath()
        val launcher = secondary.resolve("bin/go${GoHost.current().executableSuffix}")
        check(Files.isExecutable(launcher) && Files.readAllLines(secondary.resolve("VERSION")).first() == "go1.26.0")
        check(System.getenv("GO_R28_RUNTIME") == "parent-runtime" && !Files.exists(fixture))
        val phases = mutableListOf<Map<String, Any>>()
        val rejected = linkedMapOf<String, String>()
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(fixture)
            Files.writeString(source, """
                package main
                import ("encoding/json"; "os"; "runtime"; "fmt")
                var r28Value = "default"
                func main() {
                    cwd, err := os.Getwd(); if err != nil { panic(err) }
                    data, err := json.Marshal(map[string]any{"version":runtime.Version(), "value":r28Value, "cwd":cwd, "args":os.Args[1:], "parent":os.Getenv("GO_R28_RUNTIME"), "policy":os.Getenv("GOTOOLCHAIN")}); if err != nil { panic(err) }
                    if err := os.WriteFile("override-proof.json", data, 0600); err != nil { panic(err) }; fmt.Println("R28_OVERRIDE_CHILD")
                }
            """.trimIndent() + "\n")
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("run-overrides-setup"); openGoSource(); awaitEditorSession()
            val baseline = edt { GoSettings.coreDraft(project) }
            val sync = project.getService(GoLibrarySynchronizer::class.java)
            val graph = sync.snapshot
            val client = edt { LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).single() }
            val events = edt { NativeClientEvents(LspClientManager.getInstance(project)) }
            fun unchanged(phase: String): Boolean {
                awaitEditorSession()
                return edt {
                    val configurationSame = GoSettings.coreDraft(project) == baseline
                    val graphSame = sync.snapshot.status == graph.status && sync.snapshot.nativeProjection == graph.nativeProjection &&
                        sync.snapshot.lspContextState() == graph.lspContextState()
                    val clientSame = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).singleOrNull() === client
                    val nativeEvents = events.snapshot().map { it.first }
                    writeJson(traces.resolve("$activeCase-$phase-isolation.json"), mapOf("runId" to runId,
                        "configurationSame" to configurationSame, "graphSame" to graphSame, "snapshotIdentitySame" to (sync.snapshot === graph),
                        "clientSame" to clientSame, "events" to nativeEvents))
                    configurationSame && graphSame && clientSame && nativeEvents.isEmpty()
                }
            }
            try {
                execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-secondary", expectedConsoleMarker = "R28_OVERRIDE_CHILD", customize = { cfg ->
                    cfg.target = "./r28-run-overrides"; cfg.flags = "-ldflags=-X=main.r28Value=run-override"
                    cfg.runtimeDirectory = fixture.toString()
                    cfg.arguments = "\"\$PROJECT_DIR\$\" \"say \\\"hi\\\"\" literal\\backslash"
                    cfg.captureIntent(cfg.local.copy(selection = launcher.toString(), policy = "go1.26.0",
                        runtimeEnvironment = mapOf("GO_R28_RUNTIME" to "prefix-\$GO_R28_RUNTIME\$")), resetMissingBinding = true)
                }, verify = { exit, console ->
                    val observed = com.google.gson.JsonParser.parseString(Files.readString(proof)).asJsonObject
                    val argv = observed.getAsJsonArray("args").map { it.asString }
                    val version = observed.get("version").asString
                    val value = observed.get("value").asString
                    val parent = observed.get("parent").asString
                    val policy = observed.get("policy").asString
                    val cwd = Path.of(observed.get("cwd").asString).toRealPath()
                    check(version == "go1.26.0" && value == "run-override" && parent == "prefix-parent-runtime" && policy == "go1.26.0" && cwd == fixture.toRealPath())
                    check(argv.size == 3 && Path.of(argv[0]).toRealPath() == base && argv.drop(1) == listOf("say \"hi\"", "literal\\backslash")) { "Unexpected actual argv: $argv" }
                    check("R28_OVERRIDE_CHILD" in console) { "Missing native child stdout" }
                    val isolated = unchanged("secondary")
                    check(isolated) { "Run override changed project configuration, semantic graph or LSP client" }
                    phases.add(mapOf("phase" to "secondary", "exit" to exit, "version" to version, "value" to value, "parent" to parent,
                        "policy" to policy, "cwd" to cwd.toString(), "project" to base.toString(), "args" to argv, "stdout" to console.contains("R28_OVERRIDE_CHILD"), "unchanged" to isolated))
                })
                Files.delete(proof)
                execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-goflags-conflict", expectedExit = 1, expectedConsoleMarker = "conflicts with an execution-owned option", customize = { cfg ->
                    cfg.target = "./r28-run-overrides"; cfg.runtimeDirectory = fixture.toString()
                    cfg.captureIntent(cfg.local.copy(environment = mapOf("GOFLAGS" to "-o=$forbidden")), resetMissingBinding = true)
                }, verify = { exit, console ->
                    val isolated = unchanged("goflags-conflict")
                    check("conflicts with an execution-owned option" in console && !Files.exists(proof) && !Files.exists(forbidden) && isolated) { "GOFLAGS conflict did not gate the native build" }
                    phases.add(mapOf("phase" to "goflags-conflict", "exit" to exit, "diagnostic" to console.contains("conflicts with an execution-owned option"),
                        "childMarker" to Files.exists(proof), "forbiddenOutput" to Files.exists(forbidden), "unchanged" to isolated))
                })
                fun reject(label: String, kind: GoExecutionKind, fragment: String, edit: (GoExecutionConfiguration) -> Unit) {
                    val message = edt {
                        val cfg = RunManager.getInstance(project).createConfiguration("R28 invalid $label", factory(kind)).configuration as GoExecutionConfiguration
                        cfg.target = "."; cfg.directory = base.toString(); edit(cfg)
                        cfg.captureIntent(cfg.local, resetMissingBinding = true)
                        try { cfg.checkConfiguration(); error("Invalid native configuration accepted: $label") }
                        catch (e: com.intellij.execution.configurations.RuntimeConfigurationError) { requireNotNull(e.localizedMessage) }
                    }
                    check(fragment in message) { "Unexpected diagnostic for $label: $message" }
                    rejected[label] = message
                }
                reject("empty-target", GoExecutionKind.BUILD, "Enter a Go target") { it.target = "" }
                reject("owned-output", GoExecutionKind.BUILD, "conflicts with an execution-owned option") { it.flags = "-o=forbidden" }
                reject("resolution-flags", GoExecutionKind.BUILD, "Set resolution flags") { it.flags = "-tags=forbidden" }
                reject("test-files", GoExecutionKind.TEST, "Select only _test.go files") { it.targetKind = GoTargetKind.FILES; it.target = "main.go" }
                reject("owned-test-mode", GoExecutionKind.TEST, "conflicts with an execution-owned option") { it.flags = "-run=TestAcceptance" }
                check(unchanged("rejections"))
            } finally { edt { events.close() } }
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-active-failure", null) }; throw e
        } finally {
            Files.deleteIfExists(proof); Files.deleteIfExists(forbidden); Files.deleteIfExists(source); Files.deleteIfExists(fixture)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("run-overrides-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), mapOf("runId" to runId, "phases" to phases, "rejected" to rejected))
        screenshot("$activeCase-completed", null)
    }

    /** C18-05/06: stop the actual native RunManager process while its
     * compiled child is alive. Require exit, child death and temp cleanup. */
    private fun nativeRuntimeStop() {
        val base = root.resolve("project").toRealPath()
        val fixture = base.resolve("r28-runtime-stop")
        val source = fixture.resolve("main.go")
        val proof = fixture.resolve("started.json")
        val temporary = fixture.resolve("started.tmp")
        check(!Files.exists(fixture))
        var child: ProcessHandle? = null
        var binary: Path? = null
        var result: Map<String, Any>? = null
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(fixture)
            Files.writeString(source, """
                package main
                import ("encoding/json"; "os"; "time"; "fmt")
                func main() {
                    exe, err := os.Executable(); if err != nil { panic(err) }
                    data, err := json.Marshal(map[string]any{"pid":os.Getpid(), "exe":exe}); if err != nil { panic(err) }
                    fmt.Println("R28_STOP_CHILD_STARTED")
                    if err := os.WriteFile("started.tmp", data, 0600); err != nil { panic(err) }; if err := os.Rename("started.tmp", "started.json"); err != nil { panic(err) }
                    for { time.Sleep(time.Second) }
                }
            """.trimIndent() + "\n")
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("runtime-stop-setup"); openGoSource(); awaitEditorSession()
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-stop", expectedExit = null, onStarted = { handler ->
                await("real compiled child ready for Stop", 120) { Files.isRegularFile(proof) || handler.isProcessTerminated }
                check(!handler.isProcessTerminated && Files.isRegularFile(proof)) { "Child never reached runtime" }
                val observed = com.google.gson.JsonParser.parseString(Files.readString(proof)).asJsonObject
                val pid = observed.get("pid").asLong
                val executable = Path.of(observed.get("exe").asString).toRealPath()
                val process = ProcessHandle.of(pid).orElseThrow()
                check(process.isAlive && Files.isRegularFile(executable) && executable.parent.fileName.toString().startsWith("openide-go-"))
                check(process.info().command().map { Path.of(it).toRealPath() == executable }.orElse(false)) { "PID is not the compiled fixture child" }
                child = process; binary = executable
                screenshot("$activeCase-running", null)
                edt { handler.destroyProcess() }
            }, customize = { cfg ->
                cfg.target = "./r28-runtime-stop"; cfg.runtimeDirectory = fixture.toString()
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, _ ->
                val process = requireNotNull(child); val executable = requireNotNull(binary)
                await("stopped child no longer alive", 15) { !process.isAlive }
                check(!Files.exists(executable) && !Files.exists(executable.parent)) { "IDE-owned runtime staging was not removed" }
                result = mapOf("exit" to exit, "pid" to process.pid(), "aliveBeforeStop" to true, "aliveAfterStop" to process.isAlive,
                    "executable" to executable.toString(), "executableAfterStop" to Files.exists(executable), "stagingAfterStop" to Files.exists(executable.parent))
            })
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-active-failure", null) }; throw e
        } finally {
            // Fail the case if the native Stop leaked a child, but do not leak the
            // test-owned process into subsequent cases or delete arbitrary paths.
            child?.takeIf { it.isAlive }?.let { leaked -> leaked.destroyForcibly(); leaked.onExit().get(15, TimeUnit.SECONDS) }
            Files.deleteIfExists(proof); Files.deleteIfExists(temporary); Files.deleteIfExists(source); Files.deleteIfExists(fixture)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("runtime-stop-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-h.json"), requireNotNull(result) + ("runId" to runId))
        screenshot("$activeCase-completed", null)
    }

    /** G12/D26-01/L19-06: actual Go command failure under local policy,
     * exact structured cause, and automatic recovery after restoring bytes. */
    private fun incompatibleManifestRecovery() {
        val base = root.resolve("project").toRealPath()
        val manifest = base.resolve("go.mod")
        val original = Files.readString(manifest)
        val incompatible = original.replace("go 1.23.0", "go 1.99.0")
        check(original != incompatible && System.getenv("GOTOOLCHAIN") == "local" && System.getenv("GOPROXY") == "off")
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        check(GoSettings.autoLibraries(project))
        val source = openGoSource()
        awaitEditorSession()
        fun semanticMarkupReady() = edt {
            val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return@edt false
            if (FileDocumentManager.getInstance().getFile(editor.document) != source) return@edt false
            val start = editor.document.text.indexOf("func value()") + "func ".length
            if (start < "func ".length) return@edt false
            val key = GoColors.semantic.getValue(GoSemanticKind.FUNCTION_DECLARATION)
            val model = com.intellij.openapi.editor.impl.DocumentMarkupModel.forDocument(editor.document, project, false)
            (editor.markupModel.allHighlighters.toList() + model?.allHighlighters.orEmpty().toList()).any {
                it.isValid && it.startOffset == start && it.endOffset == start + "value".length && it.textAttributesKey == key
            }
        }
        await("semantic markup before incompatible manifest", 60) { semanticMarkupReady() }
        fun replace(text: String) {
            Files.writeString(manifest, text)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(manifest)).refresh(false, false) }
        }
        var failure: Map<String, Any>? = null
        editorFixtureRestorationFailed = true
        try {
            replace(incompatible)
            await("real incompatible local toolchain diagnostic", 180) { edt {
                val graph = sync.snapshot
                if (sync.packageRefreshPending() || graph.status !in setOf(GoResolutionStatus.FAILED, GoResolutionStatus.PARTIAL, GoResolutionStatus.STALE)) return@edt false
                val group = graph.diagnosticReport.groups.firstOrNull { it.key.cause == GoQueryCause.TOOLCHAIN &&
                    it.key.parameters.requiredGo == "1.99.0" && it.key.parameters.runningGo == "1.27.5" && it.key.parameters.localToolchain &&
                    it.occurrences.any { occurrence -> occurrence.exitCode != null && occurrence.exitCode != 0 } } ?: return@edt false
                failure = mapOf("status" to graph.status.name, "cause" to group.key.cause.name,
                    "required" to requireNotNull(group.key.parameters.requiredGo), "running" to requireNotNull(group.key.parameters.runningGo),
                    "local" to group.key.parameters.localToolchain, "exitCodes" to group.occurrences.mapNotNull { it.exitCode })
                true
            } }
            screenshot("$activeCase-failed-resolution", null)
        } finally {
            replace(original)
            awaitEditorSession()
            check(Files.readString(manifest) == original)
            await("semantic markup after restoring compatible manifest", 60) { semanticMarkupReady() }
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-r28-f.json"), mapOf("runId" to runId, "failure" to requireNotNull(failure),
            "restored" to (Files.readString(manifest) == original), "status" to sync.snapshot.status.name,
            "projection" to sync.snapshot.nativeProjection.name, "current" to sync.packagesCurrent()))
        screenshot("$activeCase-completed", null)
    }

    /** C18-13: the visible native hammer executes a detached build-only profile.
     * Observe the executed profile and process instead of calling preparePlan. */
    private fun toolbarBuild() {
        openGoSource()
        awaitEditorSession()
        val manager = RunManager.getInstance(project)
        val prior = edt { manager.selectedConfiguration }
        val baseline = edt { manager.allSettings.toSet() }
        val directory = root.resolve("project").toRealPath()
        val outputFile = root.resolve("r28-hammer-output" + GoHost.current().executableSuffix)
        val marker = directory.resolve("run-marker.txt")
        Files.deleteIfExists(marker)
        check(!Files.exists(outputFile))
        val selected = edt {
            manager.createConfiguration("R28 hammer source", factory(GoExecutionKind.BUILD)).also { settings ->
                val cfg = settings.configuration as GoExecutionConfiguration
                cfg.target = "."; cfg.directory = directory.toString(); cfg.output = outputFile.toString()
                cfg.buildOnly = false; cfg.arguments = "r28-must-not-run"
                cfg.beforeRunTasks = emptyList()
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
                manager.addConfiguration(settings); manager.selectedConfiguration = settings
            }
        }
        val original = selected.configuration as GoExecutionConfiguration
        val before = edt { com.intellij.openapi.util.JDOMUtil.writeElement(runXml(original)) }
        val beforeLocal = edt { original.local }
        val exits = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        val executed = java.util.concurrent.ConcurrentLinkedQueue<GoExecutionConfiguration>()
        val handlers = java.util.concurrent.ConcurrentLinkedQueue<ProcessHandler>()
        val connection = project.messageBus.connect()
        val settings = com.intellij.ide.ui.UISettings.getInstance()
        val toolbarWasVisible = edt { settings.showMainToolbar }
        try {
            connection.subscribe(ExecutionManager.EXECUTION_TOPIC, object : ExecutionListener {
                override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                    val cfg = env.runProfile as? GoExecutionConfiguration ?: return
                    if (cfg.name != "Go Build") return
                    executed.add(cfg); handlers.add(processHandler)
                }
                override fun processTerminated(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler, exitCode: Int) {
                    if (env.runProfile is GoExecutionConfiguration && env.runProfile.name == "Go Build") exits.add(exitCode)
                }
            })
            val actionManager = ActionManager.getInstance()
            val action = requireNotNull(actionManager.getAction("OpenIDETools.GoBuild"))
            check(action is GoBuildAction)
            fun buildButtons() = find<com.intellij.openapi.actionSystem.impl.ActionButton>(mainWindow()) { button ->
                button.isShowing && actionManager.getId(button.action) in setOf("OpenIDETools.GoBuild", "CompileDirty", "CompileProject", "Compile")
            }
            // RunManager selection precedes its native toolbar presentation. The
            // wider selected-config selector can move the adjacent hammer while
            // the Robot is preparing to click (7090667 screenshot evidence).
            fun selectionRendered(): Boolean {
                val selectors = find<JComponent>(mainWindow()) {
                    it.javaClass.name == "com.intellij.execution.ui.RedesignedRunConfigurationSelectorButton"
                }
                return if (selectors.isNotEmpty()) {
                    selectors.singleOrNull()?.accessibleContext?.accessibleName?.startsWith("${selected.name},") == true
                } else {
                    find<com.intellij.openapi.actionSystem.impl.ActionButton>(mainWindow()) {
                        it.accessibleContext.accessibleName == "Run '${selected.name}'"
                    }.size == 1
                }
            }
            fun hammerPoint(button: com.intellij.openapi.actionSystem.impl.ActionButton): java.awt.Point? {
                if (!button.isEnabled || !selectionRendered() || buildButtons().singleOrNull() !== button || button.action !== action ||
                    !GoAcceptanceGeometry.hitTarget(mainWindow(), button)) return null
                val rect = button.visibleRect
                val p = button.locationOnScreen
                return java.awt.Point(p.x + rect.x + rect.width / 2, p.y + rect.y + rect.height / 2)
            }
            try {
                edt { if (!toolbarWasVisible) { settings.showMainToolbar = true; settings.fireUISettingsChanged() } }
                var previous: java.awt.Point? = null
                await("single visible enabled native Go hammer with rendered selection", 30) { ui {
                    val current = buildButtons().singleOrNull()?.let { hammerPoint(it) }
                    val stable = current != null && current == previous
                    previous = current
                    stable
                } }
            } catch (failure: Throwable) {
                val state = ui { mapOf("dedicated" to isDedicatedGoProject(project), "toolbarWasVisible" to toolbarWasVisible,
                    "groups" to listOf("ToolbarRunGroup", "MainToolbarRight", "RunToolbarMainActionGroup").associateWith { id ->
                        val group = actionManager.getAction(id)
                        if (group is com.intellij.openapi.actionSystem.DefaultActionGroup) group.getChildren(null).map { actionManager.getId(it) } else listOf(group?.javaClass?.name)
                    },
                    "buttons" to find<com.intellij.openapi.actionSystem.impl.ActionButton>(mainWindow()) { true }.map {
                        mapOf("id" to actionManager.getId(it.action), "enabled" to it.isEnabled, "showing" to it.isShowing, "visible" to it.isVisible) }) }
                writeJson(traces.resolve("$activeCase-toolbar-diagnostic.json"), state)
                throw failure
            }
            val ids = ui { buildButtons().map { actionManager.getId(it.action) } }
            screenshot("$activeCase-toolbar", null)
            val button = ui { buildButtons().single() }
            awaitUnobstructed(button, "native Go hammer")
            val presses = java.util.concurrent.atomic.AtomicInteger()
            val listener = object : java.awt.event.MouseAdapter() {
                override fun mousePressed(e: java.awt.event.MouseEvent) {
                    if (e.button == java.awt.event.MouseEvent.BUTTON1) presses.incrementAndGet()
                }
            }
            ui { button.addMouseListener(listener) }
            try {
                // Recheck geometry after moving the pointer. Never retry a click:
                // the one physical press must actually reach the native hammer.
                await("pointer on current rendered Go hammer", 10) {
                    val point = ui { hammerPoint(button) } ?: return@await false
                    robot.mouseMove(point.x, point.y)
                    robot.waitForIdle()
                    ui { hammerPoint(button) == point && java.awt.MouseInfo.getPointerInfo()?.location == point }
                }
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                robot.waitForIdle()
                check(presses.get() == 1) { "Physical press did not reach the native Go hammer" }
                await("transient hammer build terminated", 180) { exits.isNotEmpty() }
            } finally {
                ui { button.removeMouseListener(listener) }
                writeJson(traces.resolve("$activeCase-click-diagnostic.json"), mapOf("runId" to runId,
                    "pressesOnHammer" to presses.get(), "renderedSelection" to ui { selectionRendered() },
                    "started" to executed.size, "exitCodes" to exits.toList()))
            }
            val profile = requireNotNull(executed.singleOrNull()) { "Hammer started multiple or no builds" }
            check(exits.toList() == listOf(0) && handlers.size == 1)
            check(profile !== original && profile.buildOnly && profile.arguments.isEmpty() && profile.runtimeDirectory.isEmpty())
            check(profile.buildIntent() == original.buildIntent() && Files.isRegularFile(outputFile) && Files.size(outputFile) > 0)
            check(!Files.exists(marker)) { "Hammer executed the selected Run configuration" }
            val unchanged = edt { com.intellij.openapi.util.JDOMUtil.writeElement(runXml(original)) == before && original.local == beforeLocal && !original.buildOnly &&
                manager.allSettings.toSet() == baseline + selected }
            check(unchanged) { "Hammer mutated the saved Run configuration or added a persistent configuration" }
            writeJson(traces.resolve("$activeCase-r28-f2.json"), mapOf("runId" to runId, "toolbarActions" to ids,
                "exitCodes" to exits.toList(), "processes" to handlers.size, "detached" to (profile !== original),
                "buildOnly" to profile.buildOnly, "runtimeArguments" to profile.arguments, "runtimeDirectory" to profile.runtimeDirectory,
                "targetPreserved" to (profile.buildIntent() == original.buildIntent()), "outputBytes" to Files.size(outputFile),
                "runMarkerPresent" to Files.exists(marker), "originalUnchanged" to unchanged))
            screenshot("$activeCase-completed", null)
        } finally {
            connection.disconnect()
            edt {
                handlers.filterNot { it.isProcessTerminated }.forEach { it.destroyProcess() }
                manager.removeConfiguration(selected)
                manager.selectedConfiguration = prior?.takeIf { it in manager.allSettings }
                if (settings.showMainToolbar != toolbarWasVisible) {
                    settings.showMainToolbar = toolbarWasVisible; settings.fireUISettingsChanged()
                }
            }
            await("hammer process cleanup", 30) { handlers.all { it.isProcessTerminated } }
            Files.deleteIfExists(outputFile)
            Files.deleteIfExists(marker)
        }
    }

    /** C18-05: first build a real runnable artifact, then attempt a build+run
     * with explicitly approved replacement but a genuine compiler error. */
    private fun failedBuildPreservesArtifact() {
        val fixture = root.resolve("r28-broken-build")
        val outputFile = root.resolve("r28-old-artifact" + GoHost.current().executableSuffix)
        val bad = fixture.resolve("broken.go")
        val marker = root.resolve("project/run-marker.txt")
        check(!Files.exists(fixture) && !Files.exists(outputFile))
        fun hash(path: Path) = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        editorFixtureRestorationFailed = true
        try {
            execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-seed", customize = { cfg ->
                cfg.output = outputFile.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { _, _ -> check(Files.isRegularFile(outputFile) && Files.size(outputFile) > 0 && !Files.exists(marker)) })
            val before = hash(outputFile)
            val consent = requireNotNull(goOutputApproval(outputFile.toString(), GoOutputKind.FILE)?.consent)
            Files.createDirectory(fixture)
            Files.writeString(bad, "package main\nfunc main() { r28UndefinedCompileSymbol() }\n")
            execute(GoExecutionKind.BUILD, customize = { cfg ->
                cfg.targetKind = GoTargetKind.FILES; cfg.target = "\"${bad}\""
                cfg.output = outputFile.toString(); cfg.replaceOutput = true
                cfg.captureIntent(cfg.local.copy(replacementConsent = consent), resetMissingBinding = true)
            }, expectedExit = 1, verify = { exit, console ->
                check("undefined: r28UndefinedCompileSymbol" in console) { "No actual compiler error: $console" }
                val after = hash(outputFile)
                check(before == after && !Files.exists(marker) && !Files.exists(fixture.resolve("run-marker.txt"))) { "Failed build changed or executed the old artifact" }
                writeJson(traces.resolve("$activeCase-r28-f2.json"), mapOf("runId" to runId, "exit" to exit,
                    "beforeSha256" to before, "afterSha256" to after, "compilerError" to "undefined: r28UndefinedCompileSymbol",
                    "runMarkerPresent" to (Files.exists(marker) || Files.exists(fixture.resolve("run-marker.txt"))), "replacementApproved" to true))
            })
        } finally {
            Files.deleteIfExists(bad); Files.deleteIfExists(fixture.resolve("run-marker.txt")); Files.deleteIfExists(fixture); Files.deleteIfExists(outputFile); Files.deleteIfExists(marker)
            editorFixtureRestorationFailed = false
        }
    }

    /** L19-08: the only open Go file belongs to an actual external workspace
     * member. Changing the workspace must reconcile a new native client while
     * the external editor remains open, then navigate using its actual context. */
    private fun externalEditorWorkspaceChange() {
        val base = root.resolve("project").toRealPath()
        val work = base.resolve("go.work")
        val member = root.toRealPath().resolve("r28-external-demand")
        val extra = root.toRealPath().resolve("r28-external-extra")
        val source = member.resolve("source.go")
        val text = "package demand\n\nfunc r28ExternalTarget() int { return 7 }\nfunc use() int { return r28ExternalTarget() }\n" +
            "func r28ExternalCompletionProbe() int { return 0 }\n"
        val target = text.indexOf("r28ExternalTarget")
        val call = text.lastIndexOf("r28ExternalTarget")
        check(!Files.exists(work) && !Files.exists(member) && !Files.exists(extra))
        openGoSource(); awaitEditorSession()
        check(GoSettings.autoLibraries(project))
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val baseline = GoSettings.coreDraft(project)
        val draft = baseline.copy(selection = "", local = baseline.local.copy(environment = baseline.local.environment + ("GOWORK" to work.toString())))
        val editorManager = FileEditorManager.getInstance(project)
        val lifecycle = project.getService(GoLifecycleCoordinator::class.java)
        val clients = LspClientManager.getInstance(project)
        var external: VirtualFile? = null
        fun refresh() = edt {
            val fs = LocalFileSystem.getInstance()
            requireNotNull(fs.refreshAndFindFileByNioFile(base)).refresh(false, true)
            fs.findFileByNioFile(work)?.refresh(false, false)
        }
        fun observe(members: Set<Path>) = await("workspace member set $members", 180) { edt {
            val graph = sync.snapshot
            !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.currentContexts.singleOrNull { it.workspace == work }?.members == members
        } }
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(member); Files.createDirectory(extra)
            Files.writeString(member.resolve("go.mod"), "module example.invalid/r28-demand\n\ngo 1.23.0\n")
            Files.writeString(source, text)
            Files.writeString(member.resolve("fields.go"), "package demand\n\ntype externalRecord struct { R28Alpha, R28Alpine int }\n" +
                "func externalValue() externalRecord { return externalRecord{42, 43} }\n")
            Files.writeString(extra.resolve("go.mod"), "module example.invalid/r28-extra\n\ngo 1.23.0\n")
            Files.writeString(extra.resolve("extra.go"), "package extra\nfunc Value() int { return 3 }\n")
            Files.writeString(work, "go 1.23.0\nuse (\n .\n ../r28-external-demand\n)\n")
            refresh()
            edt { GoSettings.applyProjectCore(project, draft, baseline); sync.request(explicit = true) }
            observe(setOf(base, member)); awaitEditorSession()
            val file = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source)) }
            external = file
            edt {
                editorManager.openFiles.forEach { editorManager.closeFile(it) }
                OpenFileDescriptor(project, file).navigate(true)
            }
            await("external-only source editor", 30) { edt {
                editorManager.openFiles.toList() == listOf(file) && editorManager.selectedTextEditor?.let { FileDocumentManager.getInstance().getFile(it.document) == file } == true
            } }
            awaitEditorSession()
            val old = edt { clients.getClients(GoLspIntegrationProvider::class.java).single() }
            Files.writeString(work, "go 1.23.0\nuse (\n .\n ../r28-external-demand\n ../r28-external-extra\n)\n")
            refresh(); observe(setOf(base, member, extra))
            await("new reconciled native session with external-only demand", 150) { edt {
                val now = clients.getClients(GoLspIntegrationProvider::class.java).singleOrNull()
                now != null && now !== old && now.initializeResult != null && lifecycle.isReconciled(now) && editorManager.openFiles.toList() == listOf(file)
            } }
            val editor = edt { requireNotNull(editorManager.selectedTextEditor).also { it.caretModel.moveToOffset(call + 1); it.contentComponent.requestFocusInWindow() } }
            await("external editor focus", 15) { edt { editor.contentComponent.isFocusOwner } }
            editorAction("GotoDeclaration", file, editor)
            await("external declaration navigation", 30) { edt {
                editorManager.selectedFiles.contains(file) && (editorManager.selectedTextEditor?.caretModel?.offset ?: -1) in target until target + "r28ExternalTarget".length
            } }
            val proof = edt {
                mapOf("runId" to runId, "openFiles" to editorManager.openFiles.map { it.name }, "outsideProject" to !source.startsWith(base),
                    "membersBefore" to 2, "membersAfter" to requireNotNull(sync.snapshot.currentContexts.singleOrNull { it.workspace == work }).members.size,
                    "newClient" to (clients.getClients(GoLspIntegrationProvider::class.java).single() !== old),
                    "caret" to requireNotNull(editorManager.selectedTextEditor).caretModel.offset, "declaration" to target,
                    "current" to sync.packagesCurrent())
            }
            writeJson(traces.resolve("$activeCase-automatic.json"), proof)
            screenshot("$activeCase-automatic", null)
            val restart = restartObserved(file, call, target, "r28ExternalTarget".length, widgetRestart = true)
            writeJson(traces.resolve("$activeCase-native-restart.json"), restart + ("runId" to runId))
            val primary = edt { requireNotNull(requireNotNull(sync.snapshot.currentContexts.single { it.workspace == work }.toolchain).root) }
            val secondary = Path.of(requireNotNull(System.getenv("GO_ACCEPTANCE_SECONDARY_HOME"))).toRealPath()
            check(primary != secondary && Files.readAllLines(primary.resolve("VERSION")).first() == "go1.27.5" &&
                Files.readAllLines(secondary.resolve("VERSION")).first() == "go1.26.0")
            val secondaryDraft = draft.copy(selection = secondary.resolve("bin/go${GoHost.current().executableSuffix}").toString())
            val provider = GoLspIntegrationProvider::class.java
            val sdkPhases = mutableListOf<Map<String, Any>>()
            fun switchSdk(phase: String, next: GoProjectCoreDraft, expectedHome: Path, version: String) {
                val previous = edt { clients.getClients(provider).single() }
                val events = edt { NativeClientEvents(clients) }
                try {
                    // Publish the real project configuration once. No editor-open,
                    // explicit refresh or restart request compensates for SDK changes.
                    edt { GoSettings.applyProjectCore(project, next, GoSettings.coreDraft(project)) }
                    await("external-only SDK switch $phase", 180) { edt {
                        val context = sync.snapshot.currentContexts.singleOrNull { it.workspace == work } ?: return@edt false
                        val toolchain = context.toolchain ?: return@edt false
                        val now = clients.getClients(provider).singleOrNull()
                        !sync.packageRefreshPending() && sync.packagesCurrent() && sync.snapshot.status == GoResolutionStatus.RESOLVED &&
                            sync.snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT && toolchain.root == expectedHome &&
                            toolchain.version == version && context.members == setOf(base, member, extra) &&
                            now != null && now !== previous && now.initializeResult != null && lifecycle.isReconciled(now) &&
                            editorManager.openFiles.toList() == listOf(file) && editorManager.selectedFiles.contains(file) &&
                            events.snapshot().any { it.first == "removed" && it.second === previous } &&
                            events.snapshot().any { it.first == "added" && it.second === now }
                    } }
                    val ed = edt { requireNotNull(editorManager.selectedTextEditor).also {
                        check(FileDocumentManager.getInstance().getFile(it.document) == file)
                        it.caretModel.moveToOffset(call + 1); it.contentComponent.requestFocusInWindow()
                    } }
                    editorAction("GotoDeclaration", file, ed)
                    await("external declaration after SDK switch $phase", 30) { edt {
                        editorManager.selectedTextEditor === ed && ed.caretModel.offset in target until target + "r28ExternalTarget".length
                    } }
                    sdkPhases.add(edt {
                        val now = clients.getClients(provider).single()
                        val observed = events.snapshot()
                        val added = observed.filter { it.first == "added" }; val removed = observed.filter { it.first == "removed" }
                        val effective = requireNotNull(sync.snapshot.currentContexts.single { it.workspace == work }.toolchain)
                        check(added.size == 1 && added.single().second === now && removed.size == 1 && removed.single().second === previous)
                        check(now !== previous && now.initializeResult != null && lifecycle.isReconciled(now) && sync.packagesCurrent())
                        check(editorManager.openFiles.toList() == listOf(file) && !ProjectFileIndex.getInstance(project).isInContent(file))
                        mapOf("phase" to phase, "root" to effective.root.toString(), "version" to effective.version,
                            "events" to observed.map { it.first }, "openFiles" to editorManager.openFiles.map { it.name },
                            "outsideContent" to !ProjectFileIndex.getInstance(project).isInContent(file), "caret" to ed.caretModel.offset,
                            "initialized" to (now.initializeResult != null), "reconciled" to lifecycle.isReconciled(now),
                            "current" to sync.packagesCurrent(), "differentClient" to (now !== previous))
                    })
                    screenshot("$activeCase-sdk-$phase", null)
                    writeJson(traces.resolve("$activeCase-sdk-phases.json"), mapOf("runId" to runId, "phases" to sdkPhases.toList()))
                } finally {
                    try { writeJson(traces.resolve("$activeCase-sdk-$phase-diagnostic.json"), edt {
                        mapOf("runId" to runId, "events" to events.snapshot().map { it.first }, "clients" to clients.getClients(provider).size,
                            "graph" to sync.snapshot.status.name, "effective" to sync.snapshot.currentContexts.map { it.toolchain?.version },
                            "openFiles" to editorManager.openFiles.map { it.path })
                    }) } finally { edt { events.close() } }
                }
            }
            switchSdk("secondary", secondaryDraft, secondary, "go1.26.0")
            switchSdk("restored", draft, primary, "go1.27.5")
            val currentEditor = edt { requireNotNull(editorManager.selectedTextEditor).also {
                check(FileDocumentManager.getInstance().getFile(it.document) == file && it.document.text == text &&
                    !it.isViewer && it.document.isWritable)
            } }
            val hover = observeModifierHover(currentEditor, text, "r28ExternalTarget", "func use", "$activeCase-external")
            val completion = observeFieldCompletion(file, currentEditor, text, "externalValue().R28Al", "$activeCase-external")
            val finalState = edt {
                val client = clients.getClients(provider).single()
                check(editorManager.openFiles.toList() == listOf(file) && editorManager.selectedTextEditor === currentEditor && lifecycle.isReconciled(client))
                mapOf("openFiles" to editorManager.openFiles.map { it.name }, "outsideContent" to !ProjectFileIndex.getInstance(project).isInContent(file),
                    "reconciled" to lifecycle.isReconciled(client))
            }
            writeJson(traces.resolve("$activeCase-r28-f2.json"), proof + mapOf("restart" to restart,
                "sdkChanges" to sdkPhases, "primaryRoot" to primary.toString(), "hover" to hover, "completion" to completion, "finalState" to finalState))
            screenshot("$activeCase-completed", null)
        } catch (failure: Throwable) {
            runCatching { screenshot("$activeCase-before-cleanup-failure", null) }.onFailure { failure.addSuppressed(it) }
            throw failure
        } finally {
            edt {
                external?.let { file ->
                    editorManager.selectedTextEditor?.takeIf { FileDocumentManager.getInstance().getFile(it.document) == file }?.let { editor ->
                        LookupManager.getActiveLookup(editor)?.hideLookup(true)
                        editorPopups(editor).forEach { it.cancel() }
                        if (!editor.isDisposed && editor.document.text != text) {
                            WriteCommandAction.runWriteCommandAction(project, Runnable { editor.document.setText(text) })
                            FileDocumentManager.getInstance().saveDocument(editor.document)
                        }
                    }
                    editorManager.closeFile(file)
                }
            }
            Files.deleteIfExists(work)
            member.toFile().deleteRecursively(); extra.toFile().deleteRecursively()
            refresh()
            edt {
                val saved = GoSettings.coreDraft(project)
                if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved)
                sync.settingsChanged(scheduleRefresh = false)
                sync.request(explicit = true)
            }
            openGoSource(); awaitEditorSession()
            check(GoSettings.coreDraft(project) == baseline && sync.snapshot.currentContexts.none { it.workspace == work || member in it.members || extra in it.members })
            check(!Files.exists(work) && !Files.exists(member) && !Files.exists(extra))
            editorFixtureRestorationFailed = false
        }
    }

    /** D26-05/08: actual resolver warning and its registered native actions.
     * Observe the project-specific notification, not a synthetic notification. */
    private fun resolutionNotificationActions() {
        openGoSource(); awaitEditorSession()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val manifest = root.resolve("project/go.mod")
        val original = Files.readString(manifest)
        val incompatible = original.replace("go 1.23.0", "go 1.99.0")
        check(original != incompatible && GoSettings.autoLibraries(project))
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val received = java.util.concurrent.ConcurrentLinkedQueue<com.intellij.notification.Notification>()
        val connection = project.messageBus.connect()
        connection.subscribe(com.intellij.notification.Notifications.TOPIC, object : com.intellij.notification.Notifications {
            override fun notify(notification: com.intellij.notification.Notification) { received.add(notification) }
        })
        fun notices() = received.filter {
                it.groupId == "Go Tools" && it.type == com.intellij.notification.NotificationType.WARNING &&
                    !it.isExpired && it.content.startsWith("Go resolution ")
            }
        fun replace(text: String) {
            Files.writeString(manifest, text)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(manifest)).refresh(false, false) }
        }
        val old = edt { notices().toSet() }
        val originalWindows = visibleWindows()
        var first: com.intellij.notification.Notification? = null
        var second: com.intellij.notification.Notification? = null
        var unsubscribe: (() -> Unit)? = null
        val transitions = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val seen = mutableListOf<Map<String, Any>>()
        editorFixtureRestorationFailed = true
        try {
            replace(incompatible)
            await("actual toolchain resolution warning", 180) { edt {
                val graph = sync.snapshot
                first = notices().singleOrNull { it !in old && it.actions.map { action -> action.templatePresentation.text } == listOf("Show details", "Go settings") }
                first != null && !sync.packageRefreshPending() && graph.diagnosticReport.groups.any { it.key.cause == GoQueryCause.TOOLCHAIN }
            } }
            val warning = requireNotNull(first)
            val baseline = edt { sync.snapshot }
            unsubscribe = edt { sync.observe { transitions.add(it.status.name) } }
            for ((actionName, page) in listOf("Show details" to "Dependencies", "Go settings" to "SDKs")) {
                val existing = visibleWindows()
                val action = edt { warning.actions.single { it.templatePresentation.text == actionName } }
                await("smart project before notification $actionName", 30) { edt { !com.intellij.openapi.project.DumbService.isDumb(project) } }
                val task = postModal {
                    val frame = requireNotNull(com.intellij.openapi.wm.WindowManager.getInstance().getFrame(project))
                    val context = DataManager.getInstance().getDataContext(frame)
                    check(context.getData(CommonDataKeys.PROJECT) === project) { "Notification action has no project context" }
                    check(!warning.isExpired) { "Notification expired before $actionName" }
                    val notificationContext = com.intellij.openapi.actionSystem.CustomizedDataContext.withSnapshot(context) { sink ->
                        sink.set(com.intellij.notification.Notification.KEY, warning)
                    }
                    check(notificationContext.getData(com.intellij.notification.Notification.KEY) === warning)
                    com.intellij.notification.Notification.fire(warning, action, notificationContext)
                }
                var dialog: Dialog? = null
                await("native notification $actionName opens $page", 30) {
                    if (task.isDone) task.get()
                    ui {
                        dialog = GoAcceptanceModalGuard.newDialogs(existing).singleOrNull { navigation(it, pages) != null }
                        dialog?.let { navigation(it, pages)?.selectedValue == page } == true
                    }
                }
                val opened = requireNotNull(dialog)
                activeDialog = opened
                screenshot("$activeCase-${if (page == "SDKs") "settings" else "details"}", ui { Rectangle(opened.locationOnScreen, opened.size) })
                val selected = ui { navigation(opened, pages)?.selectedValue.toString() }
                click(ui { requireNotNull(dialogButtonOnEdt(opened, "Cancel") ?: dialogButtonOnEdt(opened, "Close")) })
                task.get(30, TimeUnit.SECONDS)
                awaitNonModal()
                val unchanged = edt { sync.snapshot === baseline && !sync.packageRefreshPending() }
                check(unchanged && "RESOLVING" !in transitions) { "Notification navigation invoked Go resolution" }
                seen.add(mapOf("action" to actionName, "page" to selected, "sameSnapshot" to unchanged))
            }
            edt { warning.expire() }
            await("native warning dismissed", 10) { edt { warning.isExpired && warning !in notices() } }
            edt { sync.request(explicit = true) }
            await("same failure after explicit Refresh creates a new native warning", 180) { edt {
                second = notices().singleOrNull { it !in old && it !== warning && it.actions.map { a -> a.templatePresentation.text } == listOf("Show details", "Go settings") }
                second != null && !sync.packageRefreshPending()
            } }
        } finally {
            try {
                recoverWindows(originalWindows)
                unsubscribe?.let { edt { it() } }
                replace(original)
                awaitEditorSession()
                check(Files.readString(manifest) == original)
                editorFixtureRestorationFailed = false
            } finally { connection.disconnect() }
        }
        val firstWarning = requireNotNull(first)
        val secondWarning = requireNotNull(second)
        await("failed-resolution warning expires on recovery", 15) { edt { secondWarning.isExpired && secondWarning !in notices() } }
        writeJson(traces.resolve("$activeCase-r28-f2.json"), mapOf("runId" to runId, "actions" to seen,
            "firstExpired" to firstWarning.isExpired, "distinctManualWarning" to (firstWarning !== secondWarning),
            "recoveryExpired" to secondWarning.isExpired, "recovered" to (sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.packagesCurrent())))
        screenshot("$activeCase-recovered", null)
    }

    /** I21-04/P17-01: render the real IconLoader resources with the active
     * theme. This supplies visual-review evidence, never automatic V approval. */
    private fun nativeIconSheet() {
        val icons = linkedMapOf("goFile" to GoIcons.FILE, "goTestFile" to GoIcons.TEST_FILE, "goModule" to GoIcons.MODULE,
            "goSum" to GoIcons.SUM, "goWorkspace" to GoIcons.WORK, "goWorkspaceSum" to GoIcons.WORK_SUM,
            "goProject" to GoIcons.PROJECT, "goSdk" to GoIcons.SDK, "goDependency" to GoIcons.DEPENDENCY,
            "goVendor" to GoIcons.VENDOR, "goLocalReplace" to GoIcons.LOCAL, "goBuild" to GoIcons.BUILD,
            "goTest" to GoIcons.TEST, "goTool" to GoIcons.TOOL)
        val names = linkedMapOf("source.go" to "goFile", "source_test.go" to "goTestFile", "go.mod" to "goModule",
            "go.sum" to "goSum", "go.work" to "goWorkspace", "go.work.sum" to "goWorkspaceSum")
        val fixture = root.resolve("r28-icon-files")
        check(!Files.exists(fixture)); Files.createDirectory(fixture)
        val observed = linkedMapOf<String, String>()
        val rows = mutableListOf<Map<String, Any>>()
        var dialog: JDialog? = null
        try {
            for (name in names.keys + "unrelated.txt") Files.writeString(fixture.resolve(name), "")
            edt {
                val provider = GoFileIconProvider()
                for ((name, expected) in names) {
                    val file = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(fixture.resolve(name)))
                    val actual = provider.getIcon(file, 0, project)
                    check(actual === icons.getValue(expected)) { "Wrong icon for native file type $name: ${file.fileType.name}" }
                    observed[name] = icons.entries.single { it.value === actual }.key
                }
                val unrelated = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(fixture.resolve("unrelated.txt")))
                check(provider.getIcon(unrelated, 0, project) == null)
                observed["unrelated.txt"] = "none"
            }
            ui {
                val panel = JPanel(java.awt.GridLayout(0, 2, 12, 6)).apply { border = javax.swing.BorderFactory.createEmptyBorder(12, 12, 12, 12) }
                for ((name, icon) in icons) {
                    val label = JLabel(name, icon, SwingConstants.LEADING)
                    val w = icon.iconWidth; val h = icon.iconHeight
                    check(w in 1..128 && h in 1..128)
                    val image = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                    val graphics = image.createGraphics()
                    try { icon.paintIcon(label, graphics, 0, 0) } finally { graphics.dispose() }
                    val ink = (0 until h).sumOf { y -> (0 until w).count { x -> image.getRGB(x, y) ushr 24 != 0 } }
                    check(ink > 0) { "Icon $name painted no visible pixels" }
                    rows.add(mapOf("name" to name, "width" to w, "height" to h, "ink" to ink))
                    panel.add(label)
                }
                dialog = JDialog(mainWindow(), "Go icon review", Dialog.ModalityType.MODELESS).apply {
                    contentPane = panel; pack(); setLocationRelativeTo(mainWindow()); isVisible = true
                }
            }
            val window = requireNotNull(dialog)
            await("native icon gallery visible", 10) { ui { window.isShowing } }
            robot.waitForIdle()
            screenshot("$activeCase-icons", ui { Rectangle(window.locationOnScreen, window.size) })
            writeJson(traces.resolve("$activeCase-r28-f2.json"), mapOf("runId" to runId, "icons" to rows, "fileIcons" to observed,
                "visualApproval" to false))
        } finally {
            ui { dialog?.dispose() }
            fixture.toFile().deleteRecursively()
        }
    }

    /** C18-10b/14: inspect the native Test editor with all Go-owned options
     * visible. Unsupported capabilities must not masquerade as real controls. */
    private fun runCapabilityBoundary() {
        val manager = RunManager.getInstance(project)
        val go = requireNotNull(GoToolchain.resolve("go", ""))
        val name = "R28 capability boundary"
        val settings = edt {
            runFixture(GoExecutionKind.TEST, name, go).also { s ->
                val cfg = s.configuration as GoExecutionConfiguration
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "."; cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }
        }
        val cfg = settings.configuration as GoExecutionConfiguration
        val original = edt { com.intellij.openapi.util.JDOMUtil.writeElement(runXml(cfg)) }
        var proof: Map<String, Any>? = null
        try {
            withR28RunShell(name) { dialog ->
                val data = ui {
                    val target = find<JComboBox<*>>(dialog) { it.itemCount > 0 && it.getItemAt(0) is GoTargetKind }.single()
                    val mode = find<JComboBox<*>>(dialog) { it.itemCount > 0 && it.getItemAt(0) is GoTestMode }.single()
                    val targets = (0 until target.itemCount).map { (target.getItemAt(it) as GoTargetKind).name }
                    val modes = (0 until mode.itemCount).map { (mode.getItemAt(it) as GoTestMode).name }
                    check(targets == listOf("PACKAGE", "DIRECTORY", "FILES") && modes == listOf("TEST", "BENCHMARK", "FUZZ")) {
                        "Unexpected Go Test options: targets=$targets modes=$modes"
                    }
                    val labels = GoAcceptanceGeometry.descendants(dialog).filter { it.isShowing }.mapNotNull { c ->
                        when (c) { is JLabel -> c.text; is AbstractButton -> c.text; else -> null }
                    }.filter { it.isNotBlank() }
                    val forbidden = labels.filter { it.trim().lowercase(java.util.Locale.ROOT).trimEnd(':') in setOf(
                        "custom test working directory", "runtime directory", "runtime environment", "gocheck", "stdin", "pty", "emulate terminal", "run with debugger") }.toList()
                    check(forbidden.isEmpty()) { "Unsupported Test controls: $forbidden" }
                    val delve = find<GoDelveEditor>(dialog) { true }.single()
                    check(delve.isShowing) { "Delve local tool option disappeared" }
                    mapOf("targets" to targets, "modes" to modes, "unsupportedControls" to forbidden, "delveVisible" to delve.isShowing)
                }
                val debugRunner = com.intellij.execution.runners.ProgramRunner.getRunner("Debug", cfg)
                check(debugRunner is GoDebugRunner)
                val fuzz = (cfg.clone() as GoExecutionConfiguration).apply { testMode = GoTestMode.FUZZ }
                val recursive = (cfg.clone() as GoExecutionConfiguration).apply { targetKind = GoTargetKind.DIRECTORY }
                fuzz.pattern = ".*"
                val rejectsFuzzPattern = !debugRunner.canRun("Debug", fuzz)
                fuzz.pattern = "FuzzR28/seed#0"
                val debugCorpus = debugRunner.canRun("Debug", fuzz) &&
                    goDebugTestArgs(goTestOptions(fuzz.testMode, fuzz.pattern, false, "1x"), emptyList()) ==
                        listOf("-test.run=^FuzzR28$/^seed#0$")
                val rejectsDirectory = !debugRunner.canRun("Debug", recursive)
                val files = (cfg.clone() as GoExecutionConfiguration).apply {
                    targetKind = GoTargetKind.FILES
                    target = "main_test.go"
                }
                val coverage = requireNotNull(goCoverageExecutor())
                val fileCoverage = com.intellij.execution.runners.ProgramRunner.getRunner(coverage.id, files) is GoCoverageRunner
                val rejectsFileDebug = !debugRunner.canRun("Debug", files)
                check(rejectsFuzzPattern && debugCorpus && rejectsDirectory && fileCoverage && rejectsFileDebug)
                proof = data + mapOf("fileCoverage" to fileCoverage, "rejectsFileDebug" to rejectsFileDebug,
                    "debugRunner" to true, "rejectsFuzzPattern" to rejectsFuzzPattern, "debugCorpus" to debugCorpus, "rejectsDirectory" to rejectsDirectory)
                screenshot("$activeCase-test-options", null)
            }
            val unchanged = edt { com.intellij.openapi.util.JDOMUtil.writeElement(runXml(cfg)) == original }
            check(unchanged)
            writeJson(traces.resolve("$activeCase-r28-f2.json"), requireNotNull(proof) + mapOf("runId" to runId, "originalUnchanged" to unchanged))
        } finally { edt { manager.removeConfiguration(settings) } }
    }

    /** FA-D02: native Go Tool changes a disposable GOENV outside all project
     * content roots. Disabled auto-sync still invalidates the resolved graph. */
    private fun toolInvalidation() {
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val envFile = root.resolve("go-env")
        check(System.getenv("GOENV") == envFile.toString() && !envFile.startsWith(root.resolve("project")))
        val original = edt { GoSettings.coreDraft(project) }
        fun auto(enabled: Boolean) = edt {
            val saved = GoSettings.coreDraft(project)
            GoSettings.applyProjectCore(project, saved.copy(autoSync = enabled), saved)
        }
        fun current() = sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.packagesCurrent()
        fun observed() = sync.snapshot.contexts.values.single { c ->
            c.mainPackages.containsKey("example.invalid/acceptance")
        }.effectiveEnvironment["GOPRIVATE"]
        val transitions = mutableListOf<String>()
        var unsubscribe: (() -> Unit)? = null
        try {
            await("resolved graph before Go Tool", 180) { current() }
            auto(false)
            unsubscribe = edt { sync.observe { transitions.add(it.status.name) } }
            val beforeVersion = sync.snapshot
            execute(GoExecutionKind.TOOL)
            check(edt { sync.snapshot === beforeVersion && sync.packagesCurrent() }) { "Read-only Tool invalidated the graph" }
            val initial = observed()
            val changed = "example.invalid/fa-fixture"
            check(initial != changed)
            execute(GoExecutionKind.TOOL, toolCommand = "env -w GOPRIVATE=$changed", traceLabel = "$activeCase-write")
            await("stale graph after GOENV write with auto-sync off", 20) {
                sync.snapshot.status == GoResolutionStatus.STALE && !sync.packagesCurrent()
            }
            check(Files.readString(envFile).contains("GOPRIVATE=$changed"))
            // Negative observation across the resolver debounce, not a delayed
            // success criterion. No automatic RESOLVING state is allowed.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (System.nanoTime() < deadline) {
                check(edt { sync.snapshot.status == GoResolutionStatus.STALE && "RESOLVING" !in transitions }) {
                    "Automatic refresh started despite disabled auto-sync"
                }
                Thread.sleep(100)
            }
            edt { sync.request(explicit = true) }
            await("explicit refresh sees updated GOENV", 180) { current() && observed() == changed }
            auto(true)
            await("settled graph with auto-sync enabled", 180) { current() }
            execute(GoExecutionKind.TOOL, toolCommand = "env -u GOPRIVATE", traceLabel = "$activeCase-unset")
            await("automatic refresh sees removed GOENV override", 180) { current() && observed() == initial }
            writeJson(traces.resolve("$activeCase-invalidation.json"), mapOf("transitions" to edt { transitions.toList() },
                "disabledInvalidation" to true, "explicitRefresh" to true, "automaticRefresh" to true, "readOnlyUnchanged" to true))
        } finally {
            edt { unsubscribe?.invoke() }
            Files.deleteIfExists(envFile) // Only the disposable fixture's GOENV.
            auto(original.autoSync)
        }
    }

    private fun beforeLaunch() {
        val marker = root.resolve("project/prepare-marker.txt")
        Files.deleteIfExists(marker)
        val tool = edt {
            val manager = RunManager.getInstance(project)
            manager.createConfiguration("Acceptance preparation tool", factory(GoExecutionKind.TOOL)).also { settings ->
                val cfg = settings.configuration as GoExecutionConfiguration
                cfg.target = "run ./prepare"
                cfg.directory = "" // Must inherit the parent compile cwd.
                cfg.beforeRunTasks = emptyList()
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
                manager.addConfiguration(settings)
            }
        }
        try {
            val task = edt { GoBeforeRunTask().apply {
                toolId = (tool.configuration as GoExecutionConfiguration).localId
                inheritParent = true; isEnabled = true
            } }
            execute(GoExecutionKind.BUILD, before = task)
            check(Files.readString(marker) == "GO_ACCEPTANCE_PREPARED") { "Preparation marker missing" }
        } finally { edt { RunManager.getInstance(project).removeConfiguration(tool) } }
    }

    /** C18-05/06: block a real compiler invocation at a deterministic fixture
     * barrier, run competing native configurations, then Stop the original.
     * The Go helper is built by the plugin and forwards every other tool call. */
    private fun compileCancellationAndOutputOwnership() {
        openGoSource(); awaitEditorSession()
        val area = root.resolve("r28-compile-gate")
        val helperSource = area.resolve("gate.go")
        val suffix = GoHost.current().executableSuffix
        val helper = area.resolve("gate$suffix")
        val outputFile = area.resolve("original$suffix")
        val separate = area.resolve("separate$suffix")
        val signal = area.resolve("compiler.json")
        val started = mutableListOf<Map<String, Any>>()
        val marker = root.resolve("project/run-marker.txt")
        var child: ProcessHandle? = null
        fun sha(path: Path) = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        fun staging() = Files.list(area).use { paths -> paths.filter { it.fileName.toString().startsWith(".openide-go-") }.sorted().toList() }
        check(!Files.exists(area)); Files.createDirectory(area)
        editorFixtureRestorationFailed = true
        try {
            Files.writeString(helperSource, """
                package main
                import ("encoding/json"; "os"; "os/exec"; "path/filepath"; "strings"; "time")
                func main() {
                    args := os.Args[1:]; if len(args)==0 { os.Exit(91) }
                    if strings.TrimSuffix(filepath.Base(args[0]), ".exe") == "compile" && os.Getenv("TOOLEXEC_IMPORTPATH") == "example.invalid/acceptance" && len(args)>1 && args[1]!="-V=full" {
                        data, err := json.Marshal(map[string]any{"pid":os.Getpid(), "tool":args[0], "importPath":os.Getenv("TOOLEXEC_IMPORTPATH")}); if err!=nil { panic(err) }
                        p:=os.Getenv("R28_GATE_SIGNAL"); if err=os.WriteFile(p+".tmp",data,0600);err!=nil{panic(err)};if err=os.Rename(p+".tmp",p);err!=nil{panic(err)}
                        for { time.Sleep(time.Second) }
                    }
                    cmd:=exec.Command(args[0],args[1:]...);cmd.Stdin=os.Stdin;cmd.Stdout=os.Stdout;cmd.Stderr=os.Stderr
                    if err:=cmd.Run();err!=nil{if e,ok:=err.(*exec.ExitError);ok{os.Exit(e.ExitCode())};os.Exit(92)}
                }
            """.trimIndent() + "\n")
            execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-helper", customize = { cfg ->
                cfg.targetKind = GoTargetKind.FILES; cfg.target = "\"$helperSource\""; cfg.output = helper.toString()
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { _, _ -> check(Files.isRegularFile(helper) && goRunnableArtifact(helper)) })
            execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-seed", customize = { cfg ->
                cfg.output = outputFile.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { _, _ -> check(Files.isRegularFile(outputFile) && !Files.exists(marker)) })
            val before = sha(outputFile)
            val consent = requireNotNull(goOutputApproval(outputFile.toString(), GoOutputKind.FILE)?.consent)
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-cancel", expectedExit = null, customize = { cfg ->
                cfg.output = outputFile.toString(); cfg.replaceOutput = true
                cfg.flags = "-a \"-toolexec=$helper\""
                cfg.captureIntent(cfg.local.copy(environment = cfg.local.environment + ("R28_GATE_SIGNAL" to signal.toString()), replacementConsent = consent), resetMissingBinding = true)
            }, onStarted = { handler ->
                await("actual compiler reached cancellation gate", 180) { Files.isRegularFile(signal) || handler.isProcessTerminated }
                check(!handler.isProcessTerminated && Files.isRegularFile(signal))
                val observed = com.google.gson.JsonParser.parseString(Files.readString(signal)).asJsonObject
                val pid = observed.get("pid").asLong
                val tool = Path.of(observed.get("tool").asString)
                check(tool.fileName.toString().removeSuffix(".exe") == "compile" && observed.get("importPath").asString == "example.invalid/acceptance")
                val process = ProcessHandle.of(pid).orElseThrow()
                check(process.isAlive && process.info().command().map { Path.of(it).toRealPath() == helper.toRealPath() }.orElse(false))
                child = process
                val stage = staging().single()
                check(sha(outputFile) == before && !Files.exists(marker))
                // Same output must fail before it can create a competing artifact.
                execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-overlap", expectedExit = null, customize = { cfg ->
                    cfg.output = outputFile.toString(); cfg.replaceOutput = true
                    cfg.captureIntent(cfg.local.copy(replacementConsent = consent), resetMissingBinding = true)
                }, verify = { exit, console ->
                    check("Another Go execution owns an overlapping output path" in console && sha(outputFile) == before && staging() == listOf(stage))
                    started.add(mapOf("phase" to "overlap", "exit" to exit, "originalSha" to sha(outputFile), "stagingCount" to staging().size))
                })
                // A separate destination must be usable while the first is blocked.
                execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-separate", customize = { cfg ->
                    cfg.output = separate.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, verify = { exit, _ ->
                    check(process.isAlive && !handler.isProcessTerminated && Files.isRegularFile(separate) && goRunnableArtifact(separate) && staging() == listOf(stage))
                    started.add(mapOf("phase" to "separate", "exit" to exit, "sha" to sha(separate), "gateAlive" to process.isAlive, "stagingCount" to staging().size))
                })
                screenshot("$activeCase-blocked", null)
                edt { handler.destroyProcess() }
            }, verify = { exit, _ ->
                val process = requireNotNull(child)
                await("compiler gate process stopped", 15) { !process.isAlive }
                check(staging().isEmpty() && sha(outputFile) == before && !Files.exists(marker))
                started.add(mapOf("phase" to "cancel", "exit" to exit, "pid" to process.pid(), "gateAlive" to process.isAlive,
                    "originalSha" to sha(outputFile), "stagingCount" to staging().size, "runtimeMarker" to Files.exists(marker)))
            })
            // A previously leased destination must be reusable with fresh consent.
            execute(GoExecutionKind.BUILD, buildOnly = true, traceLabel = "$activeCase-rerun", customize = { cfg ->
                cfg.output = outputFile.toString(); cfg.replaceOutput = true
                cfg.captureIntent(cfg.local.copy(replacementConsent = requireNotNull(goOutputApproval(outputFile.toString(), GoOutputKind.FILE)?.consent)), resetMissingBinding = true)
            }, verify = { exit, _ ->
                check(Files.isRegularFile(outputFile) && goRunnableArtifact(outputFile) && staging().isEmpty())
                started.add(mapOf("phase" to "rerun", "exit" to exit, "sha" to sha(outputFile), "stagingCount" to staging().size))
            })
            writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "seedSha" to before, "phases" to started))
            screenshot("$activeCase-completed", null)
        } finally {
            child?.takeIf { it.isAlive }?.let { it.destroyForcibly(); it.onExit().get(15, TimeUnit.SECONDS) }
            check(area.toFile().deleteRecursively())
            editorFixtureRestorationFailed = false
        }
    }

    /** L19/D26: explicit native trust transitions fence resolution and editor
     * demand; neither a synthetic stop nor a forced restart rescues the test. */
    private fun trustLifecycle() {
        val file = openGoSource(); awaitEditorSession()
        val manager = LspClientManager.getInstance(project)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val lifecycle = project.getService(GoLifecycleCoordinator::class.java)
        val events = edt { NativeClientEvents(manager) }
        val old = edt { manager.getClients(GoLspIntegrationProvider::class.java).single() }
        val baseline = edt { GoSettings.coreDraft(project) }
        val transitions = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val unsubscribe = edt { sync.observe { transitions.add(it.status.name) } }
        editorFixtureRestorationFailed = true
        try {
            val revoked = AtomicBoolean()
            val recording = watchGoRecording(project) { revoked.set(true) }
            try {
                edt { TrustedProjects.setProjectTrusted(project, false) }
                check(revoked.get()) { "Go recording missed trust revocation" }
            } finally { recording.disconnect() }
            await("trust revoked; actual native client removed", 90) { edt {
                !TrustedProjects.isProjectTrusted(project) && !sync.canRefreshPackages() && !sync.packageRefreshPending() &&
                    manager.getClients(GoLspIntegrationProvider::class.java).isEmpty() && events.snapshot().any { it.first == "removed" && it.second === old }
            } }
            edt {
                transitions.clear()
                sync.request(explicit = true)
                lifecycle.request(GoLifecycleReason.DEMAND)
                check(sync.requestPickerRefresh() == null && !sync.packageRefreshPending())
            }
            awaitNonModal()
            val blocked = edt {
                check(!TrustedProjects.isProjectTrusted(project) && !sync.canRefreshPackages() && !sync.packageRefreshPending() &&
                    manager.getClients(GoLspIntegrationProvider::class.java).isEmpty() && transitions.isEmpty() &&
                    events.snapshot() == listOf("removed" to old) && GoSettings.coreDraft(project) == baseline)
                mapOf("trusted" to TrustedProjects.isProjectTrusted(project), "refreshAllowed" to sync.canRefreshPackages(),
                    "pending" to sync.packageRefreshPending(), "clients" to manager.getClients(GoLspIntegrationProvider::class.java).size,
                    "events" to events.snapshot().map { it.first }, "transitions" to transitions.toList(), "editorRetained" to FileEditorManager.getInstance(project).openFiles.contains(file))
            }
            screenshot("$activeCase-untrusted", null)
            edt { TrustedProjects.setProjectTrusted(project, true) }
            awaitEditorSession()
            val restored = edt {
                val current = manager.getClients(GoLspIntegrationProvider::class.java).single()
                writeJson(traces.resolve("$activeCase-trust-events.json"), mapOf("runId" to runId,
                    "events" to events.snapshot().map { it.first }, "sameOld" to (current === old), "reconciled" to lifecycle.isReconciled(current)))
                check(current !== old && events.snapshot() == listOf("removed" to old, "added" to current) && lifecycle.isReconciled(current)) { "Unexpected trust restoration client sequence: ${events.snapshot().map { it.first }}" }
                check(FileEditorManager.getInstance(project).openFiles.contains(file) && GoSettings.coreDraft(project) == baseline)
                mapOf("trusted" to TrustedProjects.isProjectTrusted(project), "refreshAllowed" to sync.canRefreshPackages(),
                    "clients" to manager.getClients(GoLspIntegrationProvider::class.java).size, "events" to events.snapshot().map { it.first },
                    "status" to sync.snapshot.status.name, "projection" to sync.snapshot.nativeProjection.name,
                    "editorRetained" to FileEditorManager.getInstance(project).openFiles.contains(file))
            }
            writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "blocked" to blocked, "restored" to restored))
            screenshot("$activeCase-completed", null)
        } finally {
            edt { unsubscribe(); events.close(); if (!TrustedProjects.isProjectTrusted(project)) TrustedProjects.setProjectTrusted(project, true) }
            awaitEditorSession(); editorFixtureRestorationFailed = false
        }
    }

    /** G02/G09/P16-05: observe actual native root events, not synthetic
     * resolver inputs. This tests the model boundary, not the chooser UI. */
    private fun nativeContentRootTransitions() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val external = root.resolve("r28-attached-root")
        val nested = base.resolve("r28-excluded-root")
        val owner = edt { com.intellij.openapi.module.ModuleManager.getInstance(project).modules.single() }
        val roots = com.intellij.openapi.roots.ModuleRootManager.getInstance(owner)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val connection = project.messageBus.connect()
        val rootEvents = java.util.concurrent.atomic.AtomicInteger()
        val observed = mutableListOf<Map<String, Any>>()
        val oldRoots = edt { roots.contentRoots.map { it.url }.toSet() }
        val oldExcludes = edt { roots.excludeRoots.map { it.url }.toSet() }
        check(!Files.exists(external) && !Files.exists(nested))
        fun edit(change: (com.intellij.openapi.roots.ModifiableRootModel) -> Unit) = edt {
            com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                val model = roots.modifiableModel
                var committed = false
                try { change(model); model.commit(); committed = true } finally { if (!committed) model.dispose() }
            }
        }
        fun observe(phase: String, expected: Set<Path>, attached: Boolean, excluded: Boolean) {
            await("native roots and Go context $phase", 180) { edt {
                val graph = sync.snapshot
                !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                    graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.contexts.keys == expected &&
                    roots.contentRoots.any { it.path == external.toString().replace('\\', '/') } == attached &&
                    roots.excludeRoots.any { it.path == nested.toString().replace('\\', '/') } == excluded
            } }
            observed.add(edt { mapOf("phase" to phase, "contexts" to sync.snapshot.contexts.keys.map { it.fileName.toString() }.sorted(),
                "content" to roots.contentRoots.map { it.name }.sorted(), "excluded" to roots.excludeRoots.any { it.path == nested.toString().replace('\\', '/') },
                "events" to rootEvents.get(), "projection" to sync.snapshot.nativeProjection.name) })
        }
        editorFixtureRestorationFailed = true
        try {
            connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener { override fun rootsChanged(event: ModuleRootEvent) { rootEvents.incrementAndGet() } })
            for ((dir, module) in listOf(external to "attached", nested to "excluded")) {
                Files.createDirectory(dir); Files.writeString(dir.resolve("go.mod"), "module example.invalid/r28-$module\n\ngo 1.23.0\n")
                Files.writeString(dir.resolve("main.go"), "package main\nfunc main(){}\n")
            }
            val ext = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(external)) }
            val inside = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(nested)) }
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            observe("discovered", setOf(base, nested), false, false)
            edit { it.addContentEntry(ext.url) }
            observe("attached", setOf(base, nested, external), true, false)
            edit { model -> model.contentEntries.single { it.url == goRootUrl(base) }.addExcludeFolder(inside.url) }
            observe("excluded", setOf(base, external), true, true)
            edit { model -> val entry = model.contentEntries.single { it.url == goRootUrl(base) }; entry.removeExcludeFolder(entry.excludeFolders.single { it.url == inside.url }) }
            observe("included", setOf(base, nested, external), true, false)
            edit { model -> model.removeContentEntry(model.contentEntries.single { it.url == ext.url }) }
            observe("detached", setOf(base, nested), false, false)
            check(edt { roots.contentRoots.map { it.url }.toSet() == oldRoots && roots.excludeRoots.map { it.url }.toSet() == oldExcludes })
            check(listOf(external, nested).all { Files.isRegularFile(it.resolve("go.mod")) && Files.isRegularFile(it.resolve("main.go")) })
            writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "phases" to observed, "filesPreserved" to true))
            screenshot("$activeCase-completed", null)
        } finally {
            connection.disconnect()
            edit { model ->
                model.contentEntries.filter { it.url !in oldRoots }.forEach(model::removeContentEntry)
                model.contentEntries.forEach { entry -> entry.excludeFolders.filter { it.url !in oldExcludes }.forEach(entry::removeExcludeFolder) }
            }
            check(external.toFile().deleteRecursively() && nested.toFile().deleteRecursively())
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("native-roots-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
    }

    /** D26/G13: real localhost HTTP failures in two independent contexts;
     * same-cause dedup, changed-cause replacement, explicit repeat and recovery.
     * No public network, no artificial diagnostic injection. */
    private fun localHttpDiagnostics() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val area = root.resolve("r28-http-fixture")
        val dirs = listOf(base.resolve("r28-http-a"), base.resolve("r28-http-b"))
        val module = "example.invalid/r28-http-dep"
        val canary = "R28_HTTP_BODY_DO_NOT_PUBLISH_92"
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val baseline = edt { GoSettings.coreDraft(project) }
        val notices = java.util.concurrent.ConcurrentLinkedQueue<com.intellij.notification.Notification>()
        val requests = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        val failureCode = java.util.concurrent.atomic.AtomicInteger(401)
        val stopping = AtomicBoolean(false)
        val serverFailure = AtomicReference<Throwable?>()
        val server = java.net.ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
        val thread = Thread.ofVirtual().start {
            try {
                while (!stopping.get()) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                        val line = reader.readLine() ?: return@use
                        var headerCount = 0
                        while (true) { val header = reader.readLine() ?: break; if (header.isEmpty()) break; check(++headerCount < 128) }
                        check(line.startsWith("GET /")) { "Unexpected local proxy request" }
                        val code = failureCode.get()
                        requests.add(code)
                        val reason = if (code == 401) "Unauthorized" else "Service Unavailable"
                        val payload = canary.toByteArray(Charsets.UTF_8)
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 $code $reason\r\nContent-Type: text/plain\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)); write(payload); flush()
                        }
                    }
                }
            } catch (e: Throwable) { if (!stopping.get()) serverFailure.set(e) }
        }
        val connection = project.messageBus.connect()
        val observations = mutableListOf<Map<String, Any>>()
        val proxy = "http://127.0.0.1:${server.localPort}"
        fun live() = notices.filter { it.groupId == "Go Tools" && it.type == com.intellij.notification.NotificationType.WARNING && !it.isExpired && it.content.startsWith("Go resolution ") }
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun observe(phase: String, code: Int, prior: GoProjectSnapshot?, priorRequests: Int, sameNotice: com.intellij.notification.Notification? = null): com.intellij.notification.Notification {
            val cause = if (code == 401) GoQueryCause.ACCESS else GoQueryCause.HTTP
            await("actual local HTTP $phase", 180) { edt {
                serverFailure.get()?.let { throw IllegalStateException("Local proxy fixture failed", it) }
                val graph = sync.snapshot
                graph !== prior && !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.PARTIAL &&
                    graph.contexts[base]?.status == GoResolutionStatus.RESOLVED && dirs.all { dir -> graph.diagnosticReport.groups.any { it.key.context == dir && it.key.cause == cause && it.key.parameters.httpStatus == code } } &&
                    requests.size > priorRequests && live().size == 1 && "HTTP $code" in live().single().content
            } }
            return edt {
                val graph = sync.snapshot
                val relevant = graph.diagnosticReport.groups.filter { it.key.cause == cause && it.key.parameters.httpStatus == code }
                check(relevant.map { it.key.context }.toSet() == dirs.toSet() && relevant.all { group -> group.occurrences.isNotEmpty() && group.occurrences.all { it.exitCode != null && it.exitCode != 0 } })
                val notice = live().single()
                writeJson(traces.resolve("$activeCase-$phase-diagnostics.json"), mapOf("runId" to runId,
                    "scopes" to graph.contexts.mapKeys { it.key.fileName.toString() }.mapValues { it.value.status.name },
                    "groups" to relevant.map { group -> mapOf("context" to group.key.context?.fileName?.toString(),
                        "cause" to group.key.cause.name, "http" to group.key.parameters.httpStatus,
                        "operations" to group.occurrences.map { it.operation.name to it.exitCode }) },
                    "noticeReused" to (notice === sameNotice)))
                check(sameNotice == null || notice === sameNotice) { "Unchanged diagnostic replaced native notification" }
                check(canary !in graph.diagnosticReport.toString() && canary !in notice.content)
                observations.add(mapOf("phase" to phase, "http" to code, "cause" to cause.name, "requests" to requests.size,
                    "contexts" to relevant.map { requireNotNull(it.key.context).fileName.toString() }.sorted(),
                    "occurrences" to relevant.map { group -> group.occurrences.map { item -> mapOf("operation" to item.operation.name, "exit" to requireNotNull(item.exitCode)) } },
                    "mainStatus" to graph.contexts.getValue(base).status.name, "status" to graph.status.name,
                    "notice" to notice.content, "sameNotice" to (notice === sameNotice)))
                notice
            }
        }
        editorFixtureRestorationFailed = true
        try {
            check(!Files.exists(area) && dirs.none { Files.exists(it) }); Files.createDirectory(area)
            connection.subscribe(com.intellij.notification.Notifications.TOPIC, object : com.intellij.notification.Notifications {
                override fun notify(notification: com.intellij.notification.Notification) { notices.add(notification) }
            })
            // Prepare config before exposing the new manifests to automatic refresh.
            edt {
                val next = baseline.copy(local = baseline.local.copy(dependencyMode = GoDependencyMode.MOD,
                    environment = baseline.local.environment + mapOf("GOPROXY" to proxy, "GOSUMDB" to "off", "GONOPROXY" to "none", "GOWORK" to "off", "GOMODCACHE" to area.resolve("cache").toString())))
                GoSettings.applyProjectCore(project, next, baseline)
            }
            awaitEditorSession()
            val before = sync.snapshot
            for ((i, dir) in dirs.withIndex()) {
                val pending = Files.createDirectory(area.resolve("consumer-$i"))
                Files.writeString(pending.resolve("go.mod"), "module example.invalid/r28-http-$i\n\ngo 1.23.0\n\nrequire $module v1.0.0\n")
                Files.writeString(pending.resolve("main.go"), "package main\nimport _ \"$module\"\nfunc main(){}\n")
                Files.move(pending, dir)
            }
            refresh()
            val first = observe("automatic-401", 401, before, 0)
            val prior = sync.snapshot; val n = requests.size
            // Rewrite only a comment in the real manifest to request a new VFS resolution with unchanged failure.
            Files.writeString(dirs.first().resolve("go.mod"), "\n// r28 repeat\n", java.nio.file.StandardOpenOption.APPEND); refresh()
            observe("automatic-repeat", 401, prior, n, first)
            failureCode.set(503)
            val prior2 = sync.snapshot; val n2 = requests.size
            Files.writeString(dirs.first().resolve("go.mod"), "\n// r28 changed failure\n", java.nio.file.StandardOpenOption.APPEND); refresh()
            val changed = observe("automatic-503", 503, prior2, n2)
            check(changed !== first && edt { first.isExpired })
            val prior3 = sync.snapshot; val n3 = requests.size
            edt { sync.request(explicit = true) }
            val manual = observe("manual-503", 503, prior3, n3)
            check(manual !== changed && edt { changed.isExpired })
            screenshot("$activeCase-warning", null)
            check(dirs.all { it.toFile().deleteRecursively() }); refresh()
            await("local diagnostic recovery", 180) { edt { !sync.packageRefreshPending() && sync.packagesCurrent() && sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.snapshot.contexts.keys == setOf(base) && live().isEmpty() && manual.isExpired } }
            writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "phases" to observations, "expired" to listOf(first.isExpired, changed.isExpired, manual.isExpired),
                "recovered" to sync.snapshot.status.name, "remainingWarnings" to edt { live().size }))
            screenshot("$activeCase-completed", null)
        } finally {
            try {
                dirs.forEach { check(it.toFile().deleteRecursively()) }; refresh()
                edt { val old = GoSettings.coreDraft(project); if (old != baseline) GoSettings.applyProjectCore(project, baseline, old) }
                awaitEditorSession(); check(area.toFile().deleteRecursively()); editorFixtureRestorationFailed = false
            } finally { connection.disconnect(); stopping.set(true); server.close(); thread.join(5000); check(!thread.isAlive) }
        }
    }

    /** P16-03/05: a live draft must never overwrite a newer committed
     * configuration; also verify the disposed configurable can be recreated. */
    private fun settingsConflictAndDisposal() {
        openGoSource(); awaitEditorSession()
        val baseline = edt { GoSettings.coreDraft(project) }
        val concurrent = baseline.copy(local = baseline.local.copy(buildFlags = listOf("-v")))
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val manager = LspClientManager.getInstance(project)
        val client = edt { manager.getClients(GoLspIntegrationProvider::class.java).single() }
        val graph = edt { sync.snapshot }
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val config = edt { GoProjectConfigurable(project) }
        var rejection = ""
        editorFixtureRestorationFailed = true
        try {
            withSettings(config, "GoTools.ProjectStructure", { navigation(it, pages) != null }) { dialog ->
                edt { requireNotNull(navigation(dialog, pages)).selectedIndex = pages.indexOf("Dependencies") }
                val toggle = edt { find<JCheckBox>(dialog) { it.text == "Automatic dependency refresh" }.single() }
                click(toggle)
                await("stale dialog owns a real modified draft", 10) { edt { config.isModified() && toggle.isSelected != baseline.autoSync } }
                edt { GoSettings.applyProjectCore(project, concurrent, baseline) }
                check(edt { config.isModified() && GoSettings.coreDraft(project) == concurrent })
                // Direct Configurable.apply avoids opening a nested platform error dialog.
                // It is the same transactional production entry used by native Apply.
                rejection = edt {
                    try { config.apply(); error("A stale draft overwrote concurrent settings") }
                    catch (e: com.intellij.openapi.options.ConfigurationException) { e.localizedMessage.orEmpty() }
                }
                check("Project configuration changed" in rejection && "reload" in rejection.lowercase())
                check(edt { GoSettings.coreDraft(project) == concurrent && sync.snapshot === graph && manager.getClients(GoLspIntegrationProvider::class.java).singleOrNull() === client })
                screenshot("$activeCase-conflict", null)
            }
            val reopened = edt { GoProjectConfigurable(project) }
            withSettings(reopened, "GoTools.ProjectStructure", { navigation(it, pages) != null }) { dialog ->
                awaitProjectObservations(dialog, graph)
                edt { requireNotNull(navigation(dialog, pages)).selectedIndex = pages.indexOf("Build") }
                val flags = edt { find<JTextArea>(dialog) { it.accessibleContext.accessibleName == "Build-only flags (one argument per line)" }.single().text }
                check(flags == "-v" && edt { !reopened.isModified() })
                writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "rejection" to rejection, "reopenedFlags" to flags,
                    "autoSync" to edt { GoSettings.coreDraft(project).autoSync }, "sameGraph" to (sync.snapshot === graph),
                    "sameClient" to edt { manager.getClients(GoLspIntegrationProvider::class.java).singleOrNull() === client }, "reopenedModified" to edt { reopened.isModified() }))
                screenshot("$activeCase-completed", null)
            }
        } finally {
            edt { val saved = GoSettings.coreDraft(project); if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved) }
            awaitEditorSession(); editorFixtureRestorationFailed = false
        }
    }

    /** Read actual native SM runner nodes, including a deliberate failing subtest. */
    private fun nativeTestResultTree() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val testFile = base.resolve("r28_result_tree_test.go")
        val manager = com.intellij.execution.ui.RunContentManager.getInstance(project)
        val multiDir = base.resolve("r29-test-dx")
        val rootPackage = "example.invalid/acceptance"
        val nestedPackage = "$rootPackage/r29-test-dx"
        val dx = mutableListOf<Map<String, Any>>()
        val observations = mutableListOf<Map<String, Any>>()
        check(!Files.exists(testFile) && !Files.exists(multiDir))
        // Observe the actual published action and its native child process. Do
        // not call a test-only rerun helper or manufacture a selection.
        fun runPublished(label: String, expectedExit: Int, expected: Set<GoTestIdentity>, absent: Set<GoTestIdentity> = emptySet(),
                         expectedMode: GoTestMode = GoTestMode.TEST, repeat: Boolean = false,
                         dispatch: () -> Unit) {
            val runs = RunManager.getInstance(project)
            val previous = edt { runs.selectedConfiguration }
            val prior = edt { runs.allSettings.mapNotNull { (it.configuration as? GoExecutionConfiguration)?.localId }.toSet() }
            val exit = AtomicReference<Int?>()
            val handler = AtomicReference<ProcessHandler?>()
            val launched = AtomicReference<GoExecutionConfiguration?>()
            val connection = project.messageBus.connect()
            var settings: com.intellij.execution.RunnerAndConfigurationSettings? = null
            fun matches(env: ExecutionEnvironment) = (env.runProfile as? GoExecutionConfiguration)
                ?.takeIf { it.kind == GoExecutionKind.TEST && it.localId !in prior }
            try {
                connection.subscribe(ExecutionManager.EXECUTION_TOPIC, object : ExecutionListener {
                    override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                        val cfg = matches(env) ?: return
                        launched.set(cfg); handler.set(processHandler)
                    }
                    override fun processTerminated(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler, exitCode: Int) {
                        if (matches(env) != null) { handler.set(processHandler); exit.set(exitCode) }
                    }
                })
                dispatch()
                await("$label native execution terminated", 180) { exit.get() != null }
                val cfg = requireNotNull(launched.get())
                settings = edt { runs.tempConfigurationsList.single { (it.configuration as? GoExecutionConfiguration)?.localId == cfg.localId } }
                val process = handler.get() as GoNativeExecution
                check(exit.get() == expectedExit && cfg.testMode == expectedMode)
                check(expected.all { process.selectedTests(it) == listOf(it) }) { "$label missing selected test(s): $expected" }
                check(absent.all { process.selectedTests(it).isEmpty() }) { "$label executed unrelated test(s)" }
                check(process.selectedTests().toSet() == if (expectedExit == 0) emptySet() else expected)
                if (expected.map { it.pkg }.distinct().size > 1) {
                    check(cfg.local.testShards.flatMap { shard -> shard.names.map { GoTestIdentity(shard.pkg.name, it) } }.toSet() == expected)
                    check(cfg.pattern.isBlank() && cfg.testCount == "1" && cfg.testTimeout == "30s")
                }
                if (repeat) {
                    exit.set(null); launched.set(null); handler.set(null)
                    dispatch()
                    await("$label repeated native execution terminated", 180) { exit.get() != null }
                    check(exit.get() == expectedExit && launched.get()?.localId == cfg.localId)
                    check(edt { runs.allSettings.mapNotNull { (it.configuration as? GoExecutionConfiguration)?.localId }.filter { it !in prior } == listOf(cfg.localId) })
                    check(expected.all { (handler.get() as GoNativeExecution).selectedTests(it) == listOf(it) })
                }
                dx.add(mapOf("phase" to label, "exit" to expectedExit, "selection" to expected.map { it.url() }.sorted(),
                    "excluded" to absent.map { it.url() }.sorted(), "mode" to expectedMode.name, "reused" to repeat))
            } finally {
                handler.get()?.takeUnless { it.isProcessTerminated }?.let { running ->
                    edt { running.destroyProcess() }; check(running.waitFor(15000))
                }
                connection.disconnect()
                edt { settings?.let { runs.removeConfiguration(it) }; runs.selectedConfiguration = previous }
            }
        }
        fun invoke(action: com.intellij.openapi.actionSystem.AnAction, component: JComponent) {
            val context = DataManager.getInstance().getDataContext(component)
            val event = AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
            action.update(event)
            check(event.presentation.isEnabled) { "Disabled published test action: ${action.templatePresentation.text}" }
            action.actionPerformed(event)
        }
        fun observe(label: String, pattern: String, expectedExit: Int, expectedName: String, childName: String) {
            val expectedFile = if (expectedExit == 0) base.resolve("main_test.go") else testFile
            val expectedLine = Files.readAllLines(expectedFile).indexOfFirst { it.startsWith("func $expectedName(") }
            check(expectedLine >= 0)
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-$label", expectedExit = expectedExit, customize = { cfg ->
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "."; cfg.pattern = pattern; cfg.flags = "-count=1"
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, _ ->
                var result: Map<String, Any>? = null
                await("native SM test tree $label", 30) { edt {
                    val descriptor = manager.allDescriptors.singleOrNull { it.displayName == "Acceptance $activeCase-$label" } ?: return@edt false
                    val console = descriptor.executionConsole as? com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView ?: return@edt false
                    val rootNode = console.resultsViewer.root
                    val pkg = rootNode.children.singleOrNull { it.name == "example.invalid/acceptance" } ?: return@edt false
                    val parent = pkg.children.singleOrNull { it.name == expectedName } ?: return@edt false
                    val child = parent.children.singleOrNull { it.name == childName } ?: return@edt false
                    if (listOf(rootNode, pkg, parent, child).any { it.isInProgress }) return@edt false
                    check(pkg.children.size == 1 && parent.children.size == 1 && child.children.isEmpty())
                    val testIdentity = GoTestIdentity(pkg.name, "$expectedName/$childName")
                    check(GoTestIdentity.fromUrl(child.locationUrl) == testIdentity)
                    check(GoTestIdentity.fromUrl(parent.locationUrl) == GoTestIdentity(pkg.name, expectedName))
                    val handler = descriptor.processHandler as? GoNativeExecution ?: error("Expected native Go test handler")
                    check(handler.selectedTests(testIdentity) == listOf(testIdentity))
                    check(handler.selectedTests() == if (expectedExit == 0) emptyList() else listOf(testIdentity))
                    val declarations = handler.testSources[pkg.name]
                    val testSource = requireNotNull(declarations?.get(expectedName)) {
                        "Missing declaration anchor for $expectedName after ${handler.testSourceDiscoveryMillis} ms, " +
                            "packageKnown=${pkg.name in handler.testPackages}, declarations=${declarations?.keys}"
                    }
                    check(testSource.source.current() && testSource.source.file.toNioPath() == expectedFile &&
                        testSource.line == expectedLine && testSource.column == 5) { "Incorrect declaration anchor for $expectedName: $testSource" }
                    val location = child.getLocation(project, com.intellij.psi.search.GlobalSearchScope.allScope(project))
                    val destination = requireNotNull(location?.openFileDescriptor) { "Native SM location missing for $testIdentity" }
                    check(destination.file.toNioPath() == expectedFile && destination.line == expectedLine && destination.column == 5)
                    check(listOf(pkg, parent, child).all { it.isPassed == (expectedExit == 0) && it.isDefect == (expectedExit != 0) })
                    result = mapOf("phase" to label, "exit" to exit, "console" to console.javaClass.name,
                        "package" to pkg.name, "test" to parent.name, "subtest" to child.name,
                        "passed" to child.isPassed, "defect" to child.isDefect,
                        "packagePassed" to pkg.isPassed, "testPassed" to parent.isPassed,
                        "children" to listOf(pkg.children.size, parent.children.size, child.children.size))
                    true
                } }
                observations.add(requireNotNull(result))
                screenshot("$activeCase-$label-tree", null)
                if (expectedExit != 0) {
                    val identity = GoTestIdentity(rootPackage, "$expectedName/$childName")
                    runPublished("selected-subtest", expectedExit, setOf(identity)) {
                        val descriptor = edt { manager.allDescriptors.single { it.displayName == "Acceptance $activeCase-$label" } }
                        val console = descriptor.executionConsole as com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
                        val node = edt { console.resultsViewer.root.children.single().children.single().children.single() }
                        edt { console.resultsViewer.selectAndNotify(node) }
                        await("native selected test node", 15) { edt { console.resultsViewer.treeView?.selectedTest === node } }
                        edt { invoke(descriptor.restartActions.single { it.templatePresentation.text == "Run Selected Go Test" }, descriptor.component) }
                    }
                }
            })
        }
        editorFixtureRestorationFailed = true
        try {
            // Establish a working gopls session on an existing test before adding an
            // external file. gopls registers workspace watches after initial loading;
            // writing the fixture during that window tests startup, not live addition.
            // Use the actually installed editor gutter, not a synthetic action.
            val mainTest = edt { requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(base.resolve("main_test.go"))).also {
                OpenFileDescriptor(project, it).navigate(true)
            } }
            prepareEditorFixtureSession("test-gutter")
            awaitEditorSession()
            runPublished("gutter-test", 0, setOf(GoTestIdentity(rootPackage, "TestAcceptance/nested"))) {
                try {
                    clickRunGutter(mainTest, "TestAcceptance", "Run TestAcceptance", "test")
                } catch (failure: Throwable) {
                    // Observe the actual failed editor before fixture cleanup selects main.go.
                    // These read-only requests are diagnostic only; never retry the assertion.
                    runCatching { screenshot("$activeCase-gutter-before-cleanup", null) }
                    runCatching {
                        val state = edt {
                            val editors = FileEditorManager.getInstance(project)
                            val editor = editors.selectedTextEditor
                            val sync = project.getService(GoLibrarySynchronizer::class.java)
                            mapOf("selected" to editors.selectedFiles.map { it.path },
                                "document" to editor?.let { FileDocumentManager.getInstance().getFile(it.document)?.path },
                                "showing" to editor?.contentComponent?.isShowing,
                                "gutter" to editor?.markupModel?.allHighlighters?.filter { it.isValid }?.mapNotNull { it.gutterIconRenderer?.tooltipText },
                                "packagesCurrent" to sync.packagesCurrent(), "status" to sync.snapshot.status.name,
                                "target" to goContextTarget(project, mainTest, true, requireSource = true)?.toString(),
                                "contexts" to sync.snapshot.currentContexts.map { context ->
                                    mapOf("key" to context.key.toString(), "testPackages" to context.mainTestPackages.sorted(),
                                        "sourceFiles" to context.mainSourceFiles.entries.associate { it.key.toString() to it.value.sorted() })
                                })
                        }
                        val client = goRunningClient(project)
                        val identifier = client?.getDocumentIdentifier(mainTest)
                        val symbols = if (client != null && identifier != null) runCatching {
                            client.sendRequestSync(2500) { it.textDocumentService.documentSymbol(org.eclipse.lsp4j.DocumentSymbolParams(identifier)) }
                                ?.take(32)?.map { it.toString() }
                        }.fold({ it }, { listOf(it.toString()) }) else null
                        val lenses = if (client != null && identifier != null) runCatching {
                            client.sendRequestSync(2500) { it.textDocumentService.codeLens(org.eclipse.lsp4j.CodeLensParams(identifier)) }
                                ?.take(32)?.map { it.toString() }
                        }.fold({ it }, { listOf(it.toString()) }) else null
                        writeJson(traces.resolve("$activeCase-gutter-failure.json"), mapOf("runId" to runId,
                            "state" to state, "clientState" to client?.state?.toString(), "uri" to identifier?.uri,
                            "symbols" to symbols, "lenses" to lenses, "completedPhases" to dx))
                    }
                    throw failure
                }
            }
            // Keep the real on-disk creation and VFS refresh: the fresh test must
            // become runnable through the existing workspace, not a synthetic event.
            Files.writeString(testFile, """package main
import ("testing"; "os")
func TestR28TreeFailure(t *testing.T) { t.Run("failure", func(t *testing.T) { t.Fatal("R28 deliberate test failure") }) }
func TestR29GutterFresh(t *testing.T) { t.Run("nested", func(t *testing.T) {}) }
func BenchmarkR29Gutter(b *testing.B) {
    b.StopTimer()
    if err := os.WriteFile("benchmark-marker.txt", []byte("R29_BENCHMARK"), 0600); err != nil { b.Fatal(err) }
    b.StartTimer()
    for i := 0; i < b.N; i++ {}
}
func r29NotRunnable() {}
""")
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            observe("pass", "^TestAcceptance$", 0, "TestAcceptance", "nested")
            observe("fail", "^TestR28TreeFailure$", 1, "TestR28TreeFailure", "failure")
            val fixtureTest = edt { requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(testFile)).also {
                OpenFileDescriptor(project, it).navigate(true)
            } }
            prepareEditorFixtureSession("gutter-fixture")
            awaitEditorSession()
            val icons = com.intellij.icons.AllIcons.RunConfigurations.TestState.Run
            var attempts = 0
            runPublished("gutter-fresh", 0, setOf(GoTestIdentity(rootPackage, "TestR29GutterFresh/nested")), repeat = true) {
                val first = attempts++ == 0
                clickRunGutter(fixtureTest, "TestR29GutterFresh", "Run TestR29GutterFresh",
                    if (first) "test-neutral" else "test-pass",
                    if (first) icons else com.intellij.icons.AllIcons.RunConfigurations.TestState.Green2)
            }
            runPublished("gutter-fail", 1, setOf(GoTestIdentity(rootPackage, "TestR28TreeFailure/failure"))) {
                clickRunGutter(fixtureTest, "TestR28TreeFailure", "Run TestR28TreeFailure", "test-failure-run")
            }
            clickRunGutter(fixtureTest, "TestR28TreeFailure", "Run TestR28TreeFailure", "test-fail",
                com.intellij.icons.AllIcons.RunConfigurations.TestState.Red2, launch = false)
            // The native executor shortcut must resolve the same exact test
            // from the published semantic snapshot, not run the previously selected config.
            runPublished("native-context-shortcut", 0, setOf(GoTestIdentity(rootPackage, "TestR29GutterFresh/nested"))) {
                val editor = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor).also {
                    check(FileDocumentManager.getInstance().getFile(it.document) == fixtureTest)
                    it.caretModel.moveToOffset(it.document.text.indexOf("func TestR29GutterFresh(") + 6)
                    it.scrollingModel.scrollToCaret(ScrollType.CENTER)
                    it.contentComponent.requestFocusInWindow()
                } }
                editorAction("RunClass", fixtureTest, editor, physical = true)
            }
            // Round-trip the native persistent component's detached state and
            // check that package, file and fingerprint are part of lookup identity.
            val fingerprint = requireNotNull(goRunSourceFingerprint(fixtureTest))
            edt {
                val target = requireNotNull(goContextTarget(project, fixtureTest, true, requireSource = true))
                val stored = project.getService(GoRunTestState::class.java)
                val restored = GoRunTestState(project).also { it.loadState(stored.getState()) }
                check(restored.result(target, fixtureTest, "TestR29GutterFresh", fingerprint) == GoRunTestResult.PASSED)
                check(restored.result(target, fixtureTest, "TestR28TreeFailure", fingerprint) == GoRunTestResult.FAILED)
                check(restored.result(target, mainTest, "TestR29GutterFresh", fingerprint) == null)
                check(restored.result(target, fixtureTest, "TestR29GutterFresh", null) == null)
                check(restored.result(target, fixtureTest, "TestR29GutterFresh", "0".repeat(64)) == null)
                // A missing anchor after a completed rerun invalidates only
                // the executed identity in the exact workspace and package.
                val pkg = GoPickedPackage(target.importPath, target.directory.toString(), target.workspace?.toString().orEmpty())
                val outcome = mapOf(GoTestIdentity(pkg.name, "TestR29GutterFresh") to GoRunTestResult.FAILED)
                restored.publish(mapOf(pkg.name to pkg.copy(directory = multiDir.toString())), emptyMap(), outcome)
                check(restored.result(target, fixtureTest, "TestR29GutterFresh", fingerprint) == GoRunTestResult.PASSED)
                restored.publish(mapOf(pkg.name to pkg), emptyMap(), outcome)
                check(restored.result(target, fixtureTest, "TestR29GutterFresh", fingerprint) == null)
                check(restored.result(target, fixtureTest, "TestR28TreeFailure", fingerprint) == GoRunTestResult.FAILED)
                check(stored.result(target, fixtureTest, "TestR29GutterFresh", fingerprint) == GoRunTestResult.PASSED)
            }
            Files.deleteIfExists(base.resolve("benchmark-marker.txt"))
            runPublished("gutter-benchmark", 0, emptySet(), expectedMode = GoTestMode.BENCHMARK) {
                clickRunGutter(fixtureTest, "BenchmarkR29Gutter", "Run benchmark BenchmarkR29Gutter", "benchmark", icons)
            }
            check(Files.readString(base.resolve("benchmark-marker.txt")) == "R29_BENCHMARK")
            edt {
                val editor = requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor)
                check(FileDocumentManager.getInstance().getFile(editor.document) == fixtureTest)
                val offset = editor.document.text.indexOf("func r29NotRunnable(") + 5
                check(offset >= 5)
                check(editor.markupModel.allHighlighters.none { it.isValid && it.startOffset == offset &&
                    it.gutterIconRenderer?.tooltipText?.startsWith("Run ") == true })
            }
            exerciseNativeTestFunctions(base, rootPackage)
            // Same test names across packages, opposite failing branches.
            Files.createDirectory(multiDir)
            Files.writeString(multiDir.resolve("dx_test.go"), """package dx
import "testing"
func TestR29Left(t *testing.T) { t.Run("branch", func(t *testing.T) {}) }
func TestR29Right(t *testing.T) { t.Run("branch", func(t *testing.T) { t.Fatal("right") }) }
""")
            Files.writeString(testFile, Files.readString(testFile) + "func TestR29Left(t *testing.T) { t.Run(\"branch\", func(t *testing.T) { t.Fatal(\"left\") }) }\nfunc TestR29Right(t *testing.T) { t.Run(\"branch\", func(t *testing.T) {}) }\n")
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            val expected = setOf(GoTestIdentity(rootPackage, "TestR29Left/branch"), GoTestIdentity(nestedPackage, "TestR29Right/branch"))
            val absent = setOf(GoTestIdentity(rootPackage, "TestR29Right/branch"), GoTestIdentity(nestedPackage, "TestR29Left/branch"))
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-multi", expectedExit = 1, customize = { cfg ->
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "$rootPackage $nestedPackage"; cfg.pattern = "^TestR29(Left|Right)$"
                cfg.testCount = "1"; cfg.testTimeout = "30s"; cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { _, _ ->
                val descriptor = edt { manager.allDescriptors.single { it.displayName == "Acceptance $activeCase-multi" } }
                val process = descriptor.processHandler as GoNativeExecution
                check(process.selectedTests().toSet() == expected && absent.all { process.selectedTests(it) == listOf(it) })
                runPublished("failed-multi-package", 1, expected, absent) {
                    edt { invoke(descriptor.restartActions.filterIsInstance<com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction>().single(), descriptor.component) }
                }
            })
            writeJson(traces.resolve("$activeCase-dx.json"), mapOf("runId" to runId, "phases" to dx))
            writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "phases" to observations))
            screenshot("$activeCase-completed", null)
        } finally {
            Files.deleteIfExists(testFile)
            Files.deleteIfExists(base.resolve("benchmark-marker.txt"))
            if (Files.exists(multiDir)) check(multiDir.toFile().deleteRecursively())
            Files.deleteIfExists(base.resolve("test-marker.txt"))
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("test-tree-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
    }

    /** Observe the actual OS process in addition to the native LSP registration. */
    private fun nativeLspProcessIdentity() {
        val file = openGoSource(); awaitEditorSession()
        val binary = Path.of(requireNotNull(GoToolchain.gopls())).toRealPath()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val manager = LspClientManager.getInstance(project)
        val events = edt { NativeClientEvents(manager) }
        // The IDE's native launcher can use a separate process mediator. On
        // this isolated Linux runner identify only the exact pinned fixture
        // executable and serve argv, including a /proc fallback when JBR does
        // not expose a ProcessHandle.Info command. Never count unrelated gopls.
        fun processes(): List<ProcessHandle> = ProcessHandle.allProcesses().use { all -> all.filter { p ->
            if (!p.isAlive) return@filter false
            val proc = Path.of("/proc", p.pid().toString())
            val info = p.info()
            val sameBinary = info.command().map { command ->
                runCatching { Files.isSameFile(Path.of(command), binary) }.getOrDefault(false)
            }.orElse(false) || runCatching { Files.isSameFile(proc.resolve("exe"), binary) }.getOrDefault(false)
            if (!sameBinary) return@filter false
            info.arguments().orElse(emptyArray()).firstOrNull() == "serve" || runCatching {
                Files.readString(proc.resolve("cmdline")).split('\u0000').getOrNull(1) == "serve"
            }.getOrDefault(false)
        }.toList() }
        fun census(phase: String) {
            val descendants = ProcessHandle.current().descendants().use { all -> all.map { it.pid() }.toList().toSet() }
            writeJson(traces.resolve("$activeCase-$phase-processes.json"), mapOf("runId" to runId,
                "idePid" to ProcessHandle.current().pid(), "servePids" to processes().map { p ->
                    mapOf("pid" to p.pid(), "descendant" to (p.pid() in descendants), "parent" to p.parent().map { it.pid() }.orElse(-1L)) }))
        }
        try {
            try { await("one native gopls process", 30) { processes().size == 1 } } finally { census("initial") }
            val old = processes().single()
            val client = edt { manager.getClients(GoLspIntegrationProvider::class.java).single() }
            val refreshes = mutableListOf<Long>()
            repeat(2) {
                val previous = edt { sync.snapshot.also { sync.request(explicit = true) } }
                await("process-preserving Refresh ${it + 1}", 180) { edt { sync.snapshot !== previous && !sync.packageRefreshPending() && sync.packagesCurrent() } }
                awaitEditorSession()
                check(processes().map { it.pid() } == listOf(old.pid()) && old.isAlive)
                check(edt { manager.getClients(GoLspIntegrationProvider::class.java).single() === client && events.snapshot().isEmpty() })
                refreshes.add(processes().single().pid())
            }
            val text = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor).document.text }
            val call = text.indexOf("fmt.Println(value())") + "fmt.Println(".length
            val target = text.indexOf("func value()") + "func ".length
            check(call >= 12 && target >= 5)
            val restart = restartObserved(file, call, target, "value".length)
            await("old gopls exited and one replacement process remains", 30) { !old.isAlive && processes().size == 1 && processes().single().pid() != old.pid() }
            val next = processes().single()
            census("restarted")
            val nativeEvents = edt { events.snapshot().map { it.first } }
            check(nativeEvents == listOf("removed", "added"))
            writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "oldPid" to old.pid(), "refreshPids" to refreshes,
                "newPid" to next.pid(), "oldAlive" to old.isAlive, "newAlive" to next.isAlive, "processCount" to processes().size,
                "nativeEvents" to nativeEvents, "restart" to restart))
            screenshot("$activeCase-completed", null)
        } finally { edt { events.close() } }
    }

    /** G08/D25-06: two actual replacement paths, one physical external root. */
    private fun localReplacementAliases() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val scratch = root.resolve("r28-local-alias")
        val dep = scratch.resolve("dep")
        val alias = scratch.resolve("alias")
        val held = scratch.resolve("held")
        val a = base.resolve("r28-alias-a")
        val b = base.resolve("r28-alias-b")
        val module = "example.invalid/r28-local-dep"
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val baseline = edt { GoSettings.coreDraft(project) }
        val phases = mutableListOf<Map<String, Any>>()
        val runs = mutableListOf<Map<String, Any>>()
        check(listOf(scratch, a, b).none { Files.exists(it) })
        fun refresh(previousLibraries: List<GoSyntheticLibrary> = emptyList()) = edt {
            requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(scratch)).refresh(false, true)
            requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true)
            // Exercise the invalidation window before waiting for a settled graph.
            // Even retained library handles must never advertise an invalid root.
            check(previousLibraries.all { lib -> lib.getSourceRoots().all { it.isValid && it.isDirectory } })
            check(project.getService(GoLibraryProjection::class.java).libraries.all { it.root.isValid })
            check(GoAdditionalLibraries().getAdditionalProjectLibraries(project).all { lib -> lib.sourceRoots.all { it.isValid } })
        }
        fun source(marker: String) = "package dep\nfunc Value() string { return \"$marker\" }\n"
        fun observe(phase: String, previous: GoProjectSnapshot, marker: String?) {
            await("local replacement $phase", 180) { edt {
                val graph = sync.snapshot
                if (graph === previous || sync.packageRefreshPending() || !sync.packagesCurrent() || graph.contexts.keys != setOf(base,a,b) || graph.contexts[base]?.status != GoResolutionStatus.RESOLVED) return@edt false
                if (marker == null) graph.status == GoResolutionStatus.PARTIAL && listOf(a,b).all { graph.contexts[it]?.status != GoResolutionStatus.RESOLVED }
                else graph.status == GoResolutionStatus.RESOLVED && graph.nativeProjection == GoNativeProjectionStatus.CURRENT && listOf(a,b).all { dir ->
                    graph.contexts[dir]?.dependencies?.singleOrNull { it.module.path == module }?.let { d ->
                        d.source == GoSourceKind.LOCAL && d.root == dep.toRealPath() && d.packageDirectories[module] == dep.toRealPath()
                    } == true
                }
            } }
            val row = edt {
                val graph = sync.snapshot
                val libraries = project.getService(GoLibraryProjection::class.java).libraries.filter { it.presentation.bindings.any { binding -> binding.module?.path == module } }
                val contexts = libraries.flatMap { it.presentation.bindings.mapNotNull { binding -> binding.context?.fileName?.toString() } }.distinct().sorted()
                if (marker != null) {
                    check(libraries.size == 1 && contexts == listOf(a.fileName.toString(),b.fileName.toString()))
                    check(libraries.single().root.toNioPath().toRealPath() == dep.toRealPath())
                }
                mapOf("phase" to phase, "status" to graph.status.name, "primary" to graph.contexts.getValue(base).status.name,
                    "libraryCount" to libraries.size, "bindings" to contexts,
                    "contextStates" to listOf(a,b).map { graph.contexts.getValue(it).status.name })
            }
            phases.add(row)
            if (marker != null) for (dir in listOf(a,b)) {
                val label = "$phase-${dir.fileName.toString().last()}"
                execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-$label", customize = { cfg ->
                    cfg.directory = dir.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, verify = { exit, console ->
                    check(marker in console && listOf("R28_LOCAL_FIRST", "R28_LOCAL_CHANGED").filter { it != marker }.none { it in console })
                    runs.add(mapOf("phase" to label, "exit" to exit, "marker" to marker))
                })
            }
            writeJson(traces.resolve("$activeCase-$phase-observed.json"), mapOf("runId" to runId, "observation" to row))
        }
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectories(dep)
            Files.writeString(dep.resolve("go.mod"), "module $module\n\ngo 1.23.0\n")
            Files.writeString(dep.resolve("dep.go"), source("R28_LOCAL_FIRST"))
            Files.createSymbolicLink(alias, dep.fileName)
            check(Files.isSameFile(dep, alias))
            edt {
                val next = baseline.copy(local = baseline.local.copy(dependencyMode = GoDependencyMode.MOD,
                    environment = baseline.local.environment + mapOf("GOWORK" to "off", "GOPROXY" to "off")))
                GoSettings.applyProjectCore(project, next, baseline)
            }
            awaitEditorSession()
            val before = sync.snapshot
            for ((dir, replacement) in listOf(a to a.relativize(dep).toString(), b to alias.toString())) {
                val staging = Files.createDirectory(scratch.resolve(dir.fileName))
                Files.writeString(staging.resolve("go.mod"), "module example.invalid/${dir.fileName}\n\ngo 1.23.0\n\nrequire $module v0.0.0\nreplace $module => \"$replacement\"\n")
                Files.writeString(staging.resolve("main.go"), "package main\nimport (\"fmt\"; dep \"$module\")\nfunc main(){fmt.Println(dep.Value())}\n")
                Files.move(staging, dir)
            }
            refresh(); observe("aliased", before, "R28_LOCAL_FIRST")
            val first = sync.snapshot
            val retained = edt { project.getService(GoLibraryProjection::class.java).libraries.filter { lib ->
                lib.presentation.bindings.any { it.module?.path == module }
            } }
            check(retained.size == 1)
            // Move the real replacement away, leaving both the relative and alias routes broken.
            Files.move(dep, held); refresh(retained); observe("missing", first, null)
            val missing = sync.snapshot
            Files.writeString(held.resolve("dep.go"), source("R28_LOCAL_CHANGED"))
            Files.move(held, dep); edt { sync.checkExternalInputs() }; observe("restored", missing, "R28_LOCAL_CHANGED")
            writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "phases" to phases, "executions" to runs, "samePhysical" to Files.isSameFile(dep, alias)))
            screenshot("$activeCase-completed", null)
        } finally {
            Files.deleteIfExists(alias)
            check(a.toFile().deleteRecursively() && b.toFile().deleteRecursively() && scratch.toFile().deleteRecursively())
            edt {
                requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true)
                val current = GoSettings.coreDraft(project); if (current != baseline) GoSettings.applyProjectCore(project, baseline, current)
            }
            awaitEditorSession(); editorFixtureRestorationFailed = false
        }
    }

    /** Real Before Launch order (including disabled task), then reverse order. */
    private fun beforeLaunchOrder() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val area = base.resolve("r28-before-order")
        val marker = area.resolve("order.txt")
        val manager = RunManager.getInstance(project)
        check(!Files.exists(area))
        val tools = mutableListOf<com.intellij.execution.RunnerAndConfigurationSettings>()
        val observations = mutableListOf<Map<String, Any>>()
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(area)
            Files.writeString(area.resolve("main.go"), """
                package main
                import "os"
                func main() {
                    if len(os.Args)!=2 { panic("missing task argument") }
                    f,e:=os.OpenFile("r28-before-order/order.txt",os.O_CREATE|os.O_APPEND|os.O_WRONLY,0600);if e!=nil{panic(e)}
                    if _,e=f.WriteString(os.Args[1]+"\n");e!=nil{panic(e)};if e=f.Close();e!=nil{panic(e)}
                }
            """.trimIndent() + "\n")
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("before-order-setup"); openGoSource(); awaitEditorSession()
            for (name in listOf("A","B","disabled")) {
                tools.add(edt {
                    manager.createConfiguration("Acceptance $activeCase tool $name", factory(GoExecutionKind.TOOL)).also { setting ->
                        val cfg = setting.configuration as GoExecutionConfiguration
                        cfg.target = "run ./r28-before-order $name"; cfg.directory = ""; cfg.beforeRunTasks = emptyList()
                        cfg.captureIntent(cfg.local, resetMissingBinding = true); cfg.checkConfiguration(); manager.addConfiguration(setting)
                    }
                })
            }
            fun task(index: Int, enabled: Boolean) = GoBeforeRunTask().apply {
                toolId = (tools[index].configuration as GoExecutionConfiguration).localId; inheritParent = true; isEnabled = enabled
            }
            for ((phase, indexes) in listOf("forward" to listOf(0,2,1), "reversed" to listOf(1,2,0))) {
                Files.deleteIfExists(marker)
                val expected = indexes.filter { it != 2 }.map { if (it == 0) "A" else "B" }
                val tasks = edt { indexes.map { task(it, it != 2) } }
                execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-$phase", beforeTasks = tasks,
                    verify = { exit, _ ->
                        val actualOrder = Files.readAllLines(marker)
                        val parentMarker = Files.readString(base.resolve("run-marker.txt"))
                        writeJson(traces.resolve("$activeCase-$phase-order.json"), mapOf("runId" to runId,
                            "actual" to actualOrder, "expected" to expected, "taskEnabled" to tasks.map { it.isEnabled },
                            "exit" to exit, "parentMarker" to parentMarker))
                        check(exit == 0 && actualOrder == expected && parentMarker == "GO_ACCEPTANCE_RUN") { "Unexpected Before Launch order: $actualOrder; expected $expected" }
                        // The native provider gates the parent on the actual tool exit. Its Run tabs
                        // are presentation artifacts and can be reused or removed; their retained
                        // descriptor identities are not a reliable record of task execution.
                        observations.add(mapOf("phase" to phase, "exit" to exit, "order" to actualOrder,
                            "enabled" to tasks.count { it.isEnabled }, "disabled" to tasks.count { !it.isEnabled },
                            "parentMarker" to parentMarker))
                    })
            }
            writeJson(traces.resolve("$activeCase-batch.json"), mapOf("runId" to runId, "phases" to observations))
            screenshot("$activeCase-completed", null)
        } finally {
            edt { tools.forEach(manager::removeConfiguration) }
            check(area.toFile().deleteRecursively())
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("before-order-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
    }

    /** C18-11: the actual native before-launch provider executes a failing Go
     * command. The platform must report processNotStarted for the parent;
     * neither a successful tool exit nor a parent start is accepted. */
    private fun beforeLaunchFailureGatesParent() = beforeLaunchGate(cancel = false)
    private fun beforeLaunchCancelGatesParent() = beforeLaunchGate(cancel = true)

    /** Observe the native parent start decision after a real preparation process.
     * Cancel uses the actual modal progress action, not an injected exception. */
    private fun beforeLaunchGate(cancel: Boolean) {
        val base = root.resolve("project").toRealPath()
        val fixture = base.resolve(if (cancel) "r28-before-cancel" else "r28-before-failure")
        val source = fixture.resolve("main.go")
        val marker = fixture.resolve("tool-marker.txt")
        val parentMarker = base.resolve("run-marker.txt")
        val name = "Acceptance $activeCase"
        val toolName = "$name tool"
        val manager = RunManager.getInstance(project)
        val content = com.intellij.execution.ui.RunContentManager.getInstance(project)
        val executor = DefaultRunExecutor.getRunExecutorInstance()
        val oldContents = edt { content.allDescriptors.toSet() }
        val scheduled = java.util.concurrent.atomic.AtomicInteger()
        val blocked = java.util.concurrent.atomic.AtomicInteger()
        val started = java.util.concurrent.atomic.AtomicInteger()
        val parentHandler = AtomicReference<ProcessHandler?>()
        var toolChild: ProcessHandle? = null
        val existingWindows = visibleWindows()
        val existingCancel = if (cancel) ui { Window.getWindows().flatMap { preparationCancelButtons(it) }.toSet() } else emptySet()
        check(!Files.exists(fixture))
        val connection = project.messageBus.connect()
        val notices = java.util.concurrent.ConcurrentLinkedQueue<com.intellij.notification.Notification>()
        connection.subscribe(com.intellij.notification.Notifications.TOPIC, object : com.intellij.notification.Notifications {
            override fun notify(notification: com.intellij.notification.Notification) {
                if (notification.groupId == "Go Tools" && notification.content == "Go Command before launch failed. See its Run console for output.") notices.add(notification)
            }
        })
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(fixture)
            Files.writeString(source, if (cancel) """
                package main
                import ("fmt"; "os"; "time")
                func main() {
                    if err := os.WriteFile("r28-before-cancel/started.tmp", []byte(fmt.Sprint(os.Getpid())), 0600); err != nil { panic(err) }
                    if err := os.Rename("r28-before-cancel/started.tmp", "r28-before-cancel/tool-marker.txt"); err != nil { panic(err) }
                    for { time.Sleep(time.Second) }
                }
            """.trimIndent() + "\n" else """
                package main
                import "os"
                func main() {
                    if err := os.WriteFile("r28-before-failure/tool-marker.txt", []byte("R28_BEFORE_FAILED_23"), 0600); err != nil { panic(err) }
                    os.Exit(23)
                }
            """.trimIndent() + "\n")
            Files.deleteIfExists(parentMarker)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("before-failure-setup"); openGoSource(); awaitEditorSession()
            val settings = edt {
                val tool = manager.createConfiguration(toolName, factory(GoExecutionKind.TOOL)).also { setting ->
                    val cfg = setting.configuration as GoExecutionConfiguration
                    cfg.target = "run ./${fixture.fileName}"; cfg.directory = ""; cfg.beforeRunTasks = emptyList()
                    cfg.captureIntent(cfg.local, resetMissingBinding = true); cfg.checkConfiguration()
                    manager.addConfiguration(setting)
                }
                manager.createConfiguration(name, factory(GoExecutionKind.BUILD)).also { setting ->
                    val cfg = setting.configuration as GoExecutionConfiguration
                    cfg.target = "."; cfg.targetKind = GoTargetKind.PACKAGE; cfg.directory = base.toString()
                    cfg.beforeRunTasks = listOf(GoBeforeRunTask().apply {
                        toolId = (tool.configuration as GoExecutionConfiguration).localId; inheritParent = true; isEnabled = true
                    })
                    cfg.captureIntent(cfg.local, resetMissingBinding = true); cfg.checkConfiguration()
                    manager.addConfiguration(setting)
                    check(cfg.beforeRunTasks.singleOrNull()?.let { it is GoBeforeRunTask && it.isEnabled && it.inheritParent && it.toolId == (tool.configuration as GoExecutionConfiguration).localId } == true)
                    manager.selectedConfiguration = setting
                }
            }
            val toolStarted = java.util.concurrent.atomic.AtomicReference<ProcessHandler?>()
            val toolStartCount = java.util.concurrent.atomic.AtomicInteger()
            connection.subscribe(ExecutionManager.EXECUTION_TOPIC, object : ExecutionListener {
                override fun processStartScheduled(executorId: String, env: ExecutionEnvironment) {
                    if (env.runProfile.name == name) scheduled.incrementAndGet()
                }
                override fun processNotStarted(executorId: String, env: ExecutionEnvironment) {
                    if (env.runProfile.name == name) blocked.incrementAndGet()
                }
                override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                    if (env.runProfile.name == name) { started.incrementAndGet(); parentHandler.set(processHandler) }
                    if (env.runProfile.name == "Go Command Before Launch") { toolStarted.set(processHandler); toolStartCount.incrementAndGet() }
                }
            })
            check(!Files.exists(marker) && !Files.exists(parentMarker)) { "Preparation ran while editing configuration" }
            // Native preparation may show a lightweight modal progress overlay;
            // queue execution without blocking the suite on its own progress UI.
            if (cancel) {
                postModal { ProgramRunnerUtil.executeConfiguration(settings, executor) }
                await("real Before Launch child reached cancellation barrier", 120) { Files.isRegularFile(marker) }
                val pid = Files.readString(marker).toLong()
                val child = ProcessHandle.of(pid).orElseThrow()
                check(child.isAlive && child.info().command().orElse("").let { command ->
                    val name = Path.of(command).fileName.toString()
                    name == "r28-before-cancel" || name == "r28-before-cancel.exe"
                } && !Files.exists(parentMarker))
                toolChild = child
                // H.15.2 proved the progress UI can live inside the existing
                // IDE frame. Observe the actual titled component and Cancel.
                val (progress, cancelButton) = awaitPreparationProgress(existingWindows, existingCancel)
                screenshot("$activeCase-running", ui { Rectangle(progress.locationOnScreen, progress.size) })
                click(cancelButton, allowGlassTarget = true)
                await("native preparation progress closes after Cancel", 30) { ui { !progress.isShowing && !cancelButton.isShowing } }
            } else edt { ProgramRunnerUtil.executeConfiguration(settings, executor) }
            await("native parent start decision after preparation", 180) { blocked.get() > 0 || started.get() > 0 }
            awaitNonModal()
            val toolContents = edt { content.allDescriptors.filter { it !in oldContents && it.displayName == "Go Command Before Launch" } }
            val handler = requireNotNull(toolContents.single().processHandler)
            check(toolStartCount.get() == 1 && toolStarted.get() === handler) { "Before Launch did not publish its child through the native execution lifecycle" }
            if (cancel) await("cancelled preparation and real child terminate", 30) { handler.isProcessTerminated && requireNotNull(toolChild).isAlive.not() }
            val observedExit = requireNotNull(handler.exitCode)
            val observedMarker = Files.readString(marker)
            val parentRan = Files.exists(parentMarker)
            val evidence = mapOf("runId" to runId, "scheduled" to scheduled.get(), "blocked" to blocked.get(),
                "started" to started.get(), "toolDescriptors" to toolContents.size, "toolExit" to observedExit,
                "toolHandler" to handler.javaClass.name, "toolTerminated" to handler.isProcessTerminated,
                "toolMarker" to observedMarker, "parentMarker" to parentRan)
            if (cancel) {
                val child = requireNotNull(toolChild)
                val cancelled = evidence + mapOf("childPid" to child.pid(), "childAliveBeforeCancel" to true,
                    "childAliveAfterCancel" to child.isAlive, "cancelledThrough" to "native-progress-Cancel")
                writeJson(traces.resolve("$activeCase-cancel-observed.json"), cancelled)
                check(scheduled.get() == 1 && blocked.get() == 1 && started.get() == 0 && handler.isProcessTerminated &&
                    observedExit != 0 && observedMarker == child.pid().toString() && !child.isAlive && !parentRan) { "Before Launch Cancel failed to gate its parent: $cancelled" }
            } else {
                writeJson(traces.resolve("$activeCase-r28-h.json"), evidence)
                check(scheduled.get() == 1 && blocked.get() == 1 && started.get() == 0 && handler.isProcessTerminated &&
                    observedExit == 1 && observedMarker == "R28_BEFORE_FAILED_23" && !parentRan) { "Before Launch failed to gate its parent: $evidence" }
            }
            screenshot("$activeCase-completed", null)
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-active-failure", null) }; throw e
        } finally {
            connection.disconnect()
            if (cancel) {
                // Recover a failed modal or leaked fixture process without counting it as a pass.
                runCatching { recoverWindows(existingWindows) }
                edt { content.allDescriptors.filter { it !in oldContents && it.displayName == "Go Command Before Launch" }
                    .mapNotNull { it.processHandler }.filterNot { it.isProcessTerminated }.forEach { it.destroyProcess() } }
                toolChild?.takeIf { it.isAlive }?.let { it.destroyForcibly(); it.onExit().get(15, TimeUnit.SECONDS) }
                val handlers = edt { content.allDescriptors.filter { it !in oldContents && it.displayName == "Go Command Before Launch" }.mapNotNull { it.processHandler } }
                check(handlers.all { it.isProcessTerminated || it.waitFor(15000) })
            }
            parentHandler.get()?.takeUnless { it.isProcessTerminated }?.let { handler ->
                edt { handler.destroyProcess() }; check(handler.waitFor(15000)) { "Unexpected parent did not terminate" }
            }
            edt {
                notices.forEach { it.expire() }
                manager.allSettings.filter { it.name == name || it.name == toolName }.forEach { manager.removeConfiguration(it) }
                content.allDescriptors.filter { it !in oldContents && it.displayName == "Go Command Before Launch" }.forEach {
                    check(it.processHandler?.isProcessTerminated == true) { "Preparation process still active" }
                    content.removeRunContent(executor, it)
                }
            }
            Files.deleteIfExists(marker); Files.deleteIfExists(parentMarker); Files.deleteIfExists(source)
            if (cancel) Files.deleteIfExists(fixture.resolve("started.tmp"))
            Files.deleteIfExists(fixture)
            edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
            prepareEditorFixtureSession("before-failure-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        if (cancel) {
            writeJson(traces.resolve("$activeCase-h15.json"), mapOf("runId" to runId,
                "fixtureRemoved" to !Files.exists(fixture), "toolRemoved" to edt { manager.allSettings.none { it.name == name || it.name == toolName } },
                "childDead" to (toolChild?.isAlive == false), "parentMarkerAbsent" to !Files.exists(parentMarker)))
        }
    }

    private fun awaitProjectObservations(dialog: Dialog, expected: GoProjectSnapshot) {
        val context = expected.contexts.values.single { c -> c.mainModules.any { it.path == "example.invalid/acceptance" } }
        val toolchain = requireNotNull(context.toolchain)
        val version = toolchain.version
        val sdkRoot = goDisplayNativePath(requireNotNull(toolchain.root))
        // Inspect the actual JTable models attached to this modal dialog. Hidden
        // tabs are included here; captureTabs subsequently displays each view.
        await("resolved module and effective toolchain in modal Settings", 30) { edt {
            val components = GoAcceptanceGeometry.descendants(dialog).toList()
            val tables = components.filterIsInstance<JTable>()
            val synchronizer = project.getService(GoLibrarySynchronizer::class.java)
            if (synchronizer.snapshot.status != GoResolutionStatus.RESOLVED || !synchronizer.packagesCurrent() ||
                synchronizer.snapshot.nativeProjection != GoNativeProjectionStatus.CURRENT ||
                components.filterIsInstance<JLabel>().any { it.isVisible && it.text.orEmpty().let { text ->
                    text == "Updating observations…" || text.startsWith("Observation update failed")
                } }) return@edt false
            fun table(vararg columns: String) = tables.singleOrNull { t ->
                (0 until t.columnCount).map(t::getColumnName) == columns.toList()
            }
            fun contains(t: JTable?, predicate: (JTable, Int) -> Boolean) =
                t != null && (0 until t.rowCount).any { predicate(t, it) }
            contains(table("Module", "Go", "Context", "Status")) { t, r ->
                t.getValueAt(r, 0) == "example.invalid/acceptance" && t.getValueAt(r, 3) == "RESOLVED"
            } && contains(table("Context", "Version", "Status", "GOROOT")) { t, r ->
                t.getValueAt(r, 1) == version && t.getValueAt(r, 2) == "RESOLVED" && t.getValueAt(r, 3) == sdkRoot
            }
        } }
    }

    private fun projectStructure() {
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val expected = java.util.concurrent.atomic.AtomicReference<GoProjectSnapshot>()
        await("resolved graph before opening Settings", 180) { edt {
            val graph = sync.snapshot
            val ready = !sync.packageRefreshPending() && sync.packagesCurrent() &&
                graph.status == GoResolutionStatus.RESOLVED && graph.nativeProjection == GoNativeProjectionStatus.CURRENT
            if (ready) expected.set(graph)
            ready
        } }
        val configuration = edt { GoProjectConfigurable(project) }
        withSettings(configuration, "GoTools.ProjectStructure", { dialog -> navigation(dialog, pages) != null }) { dialog ->
            awaitProjectObservations(dialog, requireNotNull(expected.get()))
            val nav = edt { requireNotNull(navigation(dialog, pages)) }
            val allProblems = mutableListOf<String>()
            for ((step, size) in sizes.withIndex()) {
                val (width, height) = size
                resize(dialog, width, height)
                for ((i, page) in pages.withIndex()) {
                    // Real pointer event in the actual native modal window.
                    ui { nav.ensureIndexIsVisible(i); dialog.validate() }
                    robot.waitForIdle()
                    val point = edt {
                        val bounds = requireNotNull(nav.getCellBounds(i, i))
                        val visible = bounds.intersection(nav.visibleRect)
                        check(visible.height == bounds.height && visible.width == bounds.width && visible.width > 0) { "Navigation row $page is not reachable after scrolling" }
                        nav.locationOnScreen.let { java.awt.Point(it.x + visible.x + visible.width / 2, it.y + visible.y + visible.height / 2) }
                    }
                    robot.mouseMove(point.x, point.y)
                    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                    await("select $page", 5) { edt { nav.selectedIndex == i } }
                    val label = "$activeCase-step$step-$width-$height-$page"
                    fun checkCompactPage() {
                        if (edt { nav.layoutOrientation == JList.HORIZONTAL_WRAP }) {
                            allProblems.addAll(edt {
                                find<JViewport>(dialog) { it.view?.javaClass?.simpleName == "GoForm" }.mapNotNull { viewport ->
                                    val extent = viewport.extentSize.width
                                    val viewWidth = viewport.view.width
                                    if (extent > 0 && viewWidth <= extent + 2) null
                                    else "$label: compact navigation leaves a horizontally overflowing page ($viewWidth / $extent)"
                                }
                            })
                        }
                    }
                    allProblems.addAll(captureTabs(label, dialog))
                    checkCompactPage()
                    val details = edt { find<JToggleButton>(dialog) { it.text == "Go to observations" }.singleOrNull() }
                    if (details != null) {
                        click(details)
                        allProblems.addAll(captureTabs("$label-details", dialog))
                        checkCompactPage()
                        click(details)
                    }
                }
            }
            edt { nav.selectedIndex = pages.indexOf("Workspace") }
            check(edt { find<JButton>(dialog) { it.text == "Add use…" }.single().isEnabled.not() }) { "Unexpected workspace in no-go.work fixture" }
            check(edt { find<JTextArea>(dialog) { it.text.contains("No current go.work observed") }.isNotEmpty() }) { "Missing workspace explanation" }
            // Native settings draft/reset: change a real checkbox; reset must
            // restore the saved draft without publishing a change.
            edt { nav.selectedIndex = pages.indexOf("Dependencies") }
            val box = edt { find<JCheckBox>(dialog) { it.text == "Automatic dependency refresh" }.single() }
            val saved = GoSettings.autoLibraries(project)
            edt { box.doClick(); check(configuration.isModified()) { "Checkbox did not modify draft" }; configuration.reset() }
            check(edt { !configuration.isModified() && box.isSelected == saved }) { "Reset did not restore saved draft" }
            check(GoSettings.autoLibraries(project) == saved) { "Draft leaked into project settings" }
            val savedCore = edt { GoSettings.coreDraft(project) }
            clickListValue(nav, "Build")
            val overrideFlags = ui { find<JCheckBox>(dialog) { it.text == "Override resolution flags" }.single() }
            fun raceControls() = find<JComboBox<*>>(dialog) { it.itemCount == 3 && it.getItemAt(0) == "Go default / GOFLAGS" }
            val originallyOverridden = ui { overrideFlags.isSelected }
            check(originallyOverridden == (savedCore.local.resolutionFlags != null))
            check(ui { raceControls().size == (if (originallyOverridden) 1 else 0) })
            if (!originallyOverridden) click(overrideFlags)
            await("enabled Race detector after resolution override", 10) { ui {
                overrideFlags.isSelected && raceControls().singleOrNull()?.isEnabled == true
            } }
            val race = ui { raceControls().single() }
            val originalRace = ui { race.selectedIndex }
            ui { GoAcceptanceGeometry.reveal(race); race.selectedIndex = if (originalRace == 1) 2 else 1 }
            check(edt { configuration.isModified() && GoSettings.coreDraft(project) == savedCore })
            screenshot("$activeCase-race-draft", null)
            edt { configuration.reset() }
            await("Race draft restored with resolution override", 10) { ui {
                !configuration.isModified() && overrideFlags.isSelected == originallyOverridden &&
                    (if (originallyOverridden) raceControls().singleOrNull()?.selectedIndex == originalRace
                    else raceControls().isEmpty())
            } }
            check(GoSettings.coreDraft(project) == savedCore)
            check(allProblems.isEmpty()) { allProblems.joinToString("\n") }
        }
        // Reopening the same Configurable must create a fresh view and publish its own snapshot.
        val reopened = configuration
        withSettings(reopened, "GoTools.ProjectStructure", { dialog -> navigation(dialog, pages) != null }) { dialog ->
            awaitProjectObservations(dialog, sync.snapshot)
        }
        withRegisteredSettings("Go Project Structure", { dialog -> navigation(dialog, pages) != null }) { dialog ->
            awaitProjectObservations(dialog, sync.snapshot)
            val nav = edt { requireNotNull(navigation(dialog, pages)) }
            for ((i, page) in pages.withIndex()) {
                edt { nav.selectedIndex = i }
                val problems = captureTabs("$activeCase-registered-$page", dialog)
                check(problems.isEmpty()) { problems.joinToString("\n") }
                val details = edt { find<JToggleButton>(dialog) { it.text == "Go to observations" }.singleOrNull() }
                if (details != null) {
                    click(details)
                    val detailProblems = captureTabs("$activeCase-registered-$page-details", dialog)
                    check(detailProblems.isEmpty()) { detailProblems.joinToString("\n") }
                    click(details)
                }
            }
        }
        observationFixture()
    }

    /** Real offline multi-module graph, local replacement, workspace vendor and native SDK registry.
     * Added after the original single-module UI tests; no production observations are injected. */
    private fun populatedProject() {
        val base = root.resolve("project")
        val member = base.resolve("member")
        val extra = root.resolve("extra-module")
        val dependency = root.resolve("local-dependency")
        val manifest = base.resolve("go.work")
        fun module(path: Path, name: String, source: String, suffix: String = "") {
            Files.createDirectories(path)
            Files.writeString(path.resolve("go.mod"), "module $name\n\ngo 1.23.0\n$suffix")
            Files.writeString(path.resolve("main.go"), source)
        }
        module(dependency, "example.invalid/dependency", "package dependency\nfunc Value() int { return 7 }\n")
        module(extra, "example.invalid/extra", "package extra\n")
        module(member, "example.invalid/member", "package member\nimport \"example.invalid/dependency\"\nfunc Value() int { return dependency.Value() }\n",
            "\nrequire example.invalid/dependency v0.0.0\nreplace example.invalid/dependency => ../../local-dependency\n")
        Files.writeString(manifest, "go 1.23.0\n\nuse (\n\t.\n\t./member\n)\n")
        val original = Files.readAllBytes(manifest)
        val baseline = GoSettings.coreDraft(project)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val go = requireNotNull(GoToolchain.resolve("go", ""))
        val home = requireNotNull(GoToolchain.configuredHome(GoSettings.projectConfiguration(project)))
        val sdkTable = com.intellij.openapi.projectRoots.ProjectJdkTable.getInstance(project)
        val sdk = edt {
            var entry: com.intellij.openapi.projectRoots.Sdk? = null
            com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                val type = com.intellij.openapi.projectRoots.SdkType.findInstance(GoSdkType::class.java)
                entry = sdkTable.createSdk("FA installed Go SDK", type).apply {
                    sdkModificator.apply { homePath = home.toString(); versionString = requireNotNull(type.getVersionString(home.toString())); commitChanges() }
                    sdkTable.addJdk(this)
                }
            }
            requireNotNull(entry)
        }
        fun current(vendor: Boolean, extraMember: Boolean = false): Boolean = sync.snapshot.let { snapshot ->
            snapshot.status == GoResolutionStatus.RESOLVED && snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT && sync.packagesCurrent() &&
                snapshot.currentContexts.any { c -> c.workspace == manifest && c.vendorActive == vendor &&
                    c.mainModules.map { it.path }.containsAll(listOf("example.invalid/acceptance", "example.invalid/member")) &&
                    (!extraMember || c.mainModules.any { it.path == "example.invalid/extra" }) &&
                    c.dependencies.any { it.module.path == "example.invalid/dependency" && it.source == if (vendor) GoSourceKind.VENDOR else GoSourceKind.LOCAL } }
        }
        fun refresh() {
            val expectedBytes = Files.readAllBytes(manifest)
            // Keep the entire synchronous VFS lookup/refresh inside the bounded,
            // modality-aware test dispatcher; a pooled-thread lookup can wait forever
            // for a VFS event that cannot be published behind a leaked modal.
            edt {
                val file = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(manifest))
                val parent = requireNotNull(file.parent)
                // A cached VirtualFile is not evidence that external writes are visible.
                parent.refresh(false, false)
                file.refresh(false, false)
                check(file.contentsToByteArray().contentEquals(expectedBytes)) { "Fixture VFS manifest is stale" }
                sync.settingsChanged(scheduleRefresh = false)
                sync.request(explicit = true)
            }
        }
        try {
            // CLI fixture creation only; production discovery and projection remain the subject of assertions.
            val log = traces.resolve("$activeCase-vendor-fixture.log")
            val process = ProcessBuilder(go, "work", "vendor").directory(base.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).apply {
                environment()["GOWORK"] = manifest.toString()
            }.start()
            if (!process.waitFor(90, TimeUnit.SECONDS)) { process.destroyForcibly(); error("Timed out preparing offline workspace vendor fixture") }
            check(process.exitValue() == 0 && Files.isRegularFile(base.resolve("vendor/modules.txt"))) { "Failed to create workspace vendor fixture: $log" }
            val draft = baseline.copy(selection = "", local = baseline.local.copy(environment = baseline.local.environment + ("GOWORK" to manifest.toString())))
            edt { GoSettings.applyProjectCore(project, draft, baseline) }
            refresh()
            await("resolved multi-module vendor workspace", 180) { current(true) }
            val vendorDir = base.resolve("vendor")
            val heldVendor = root.resolve("saved-workspace-vendor")
            Files.move(vendorDir, heldVendor)
            refresh()
            await("local replacement after removing workspace vendor", 180) { current(false) }
            Files.move(heldVendor, vendorDir)
            refresh()
            await("restored vendor workspace", 180) { current(true) }
            val configuration = edt { GoProjectConfigurable(project) }
            withSettings(configuration, "GoTools.ProjectStructure", { navigation(it, pages) != null }) { dialog ->
                val nav = edt { requireNotNull(navigation(dialog, pages)) }
                fun page(name: String) { edt { nav.setSelectedValue(name, true) } }
                fun table(vararg columns: String): JTable = find<JTable>(dialog) { t ->
                    (0 until t.columnCount).map(t::getColumnName) == columns.toList()
                }.single()
                page("Modules")
                click(edt { find<JToggleButton>(dialog) { it.text == "Go to observations" }.single() })
                await("both real modules in modal table", 30) { edt {
                    val t = table("Module", "Go", "Context", "Status")
                    (0 until t.rowCount).map { t.getValueAt(it, 0) }.containsAll(listOf("example.invalid/acceptance", "example.invalid/member"))
                } }
                val moduleGeometry = captureTabs("$activeCase-modules", dialog)
                check(moduleGeometry.isEmpty()) { moduleGeometry.joinToString("\n") }
                page("Dependencies")
                click(edt { find<JToggleButton>(dialog) { it.text == "Go to observations" }.single() })
                await("actual vendored dependency row", 30) { edt {
                    val t = table("Kind", "Module / item", "Version", "Context")
                    (0 until t.rowCount).any { t.getValueAt(it, 0) == "VENDOR" && t.getValueAt(it, 1) == "example.invalid/dependency" }
                } }
                val dependencyGeometry = captureTabs("$activeCase-dependencies", dialog)
                check(dependencyGeometry.isEmpty()) { dependencyGeometry.joinToString("\n") }
                page("SDKs")
                val registered = edt { find<JList<*>>(dialog) { it.accessibleContext.accessibleName == "Registered Go SDKs" }.single() }
                val use = edt { find<JButton>(dialog) { it.text == "Use selected" }.single() }
                edt { registered.clearSelection(); check(!use.isEnabled); check(registered.model.size > 0); registered.selectedIndex = (0 until registered.model.size).single { registered.model.getElementAt(it).toString().startsWith("${sdk.name} — ") } }
                // Registration is an actual installed SDK, not a fabricated observation row.
                await("SDK selection action", 15) { edt { use.isEnabled } }
                click(use)
                check(edt { configuration.isModified() }) { "Use selected did not update draft" }
                check(GoSettings.coreDraft(project) == draft) { "SDK draft leaked before Apply" }
                check(captureTabs("$activeCase-sdks", dialog).isEmpty())
                edt { configuration.reset() }
                page("Workspace")
                val add = edt { find<JButton>(dialog) { it.text == "Add use…" }.single() }
                val remove = edt { find<JButton>(dialog) { it.text == "Remove selected" }.single() }
                await("workspace table ready", 30) { edt {
                    val t = table("Kind", "Entry", "Location / replacement")
                    add.isEnabled && (0 until t.rowCount).count { t.getValueAt(it, 0) == "Use" } >= 2
                } }
                edt { table("Kind", "Entry", "Location / replacement").clearSelection(); check(!remove.isEnabled) }
                check(captureTabs("$activeCase-workspace", dialog).isEmpty())
                fun addPreview(): Dialog {
                    val existing = visibleWindows()
                    click(add)
                    val form = awaitDialog("Add Workspace Module", existing)
                    edt { find<JTextField>(form) { it.isEditable }.single().text = extra.toString() }
                    click(dialogButton(form, "OK"))
                    await("workspace add form closed", 15) { edt { !form.isShowing } }
                    return awaitWorkspacePreview(existing)
                }
                // Vendor must be absent while adding/removing workspace members or Go will reject stale vendor metadata.
                Files.move(vendorDir, heldVendor)
                refresh()
                await("workspace ready without vendor", 180) { current(false) && edt { add.isEnabled } }
                var preview = addPreview()
                screenshot("$activeCase-preview-cancel", edt { Rectangle(preview.locationOnScreen, preview.size) })
                clickWorkspacePreview(preview, "Cancel", "cancel")
                await("workspace edit canceled", 20) { edt { !preview.isShowing && add.isEnabled } }
                check(Files.readAllBytes(manifest).contentEquals(original)) { "Cancel changed saved go.work" }
                preview = addPreview()
                val external = original + "\n// FA external edit\n".toByteArray()
                Files.write(manifest, external)
                clickWorkspacePreview(preview, "OK", "conflict")
                val conflict = awaitDialog("Go Workspace", setOf(dialog), 45)
                check(edt { dialogMessages(conflict).contains("Workspace changed after preview") }) { "Expected optimistic publication conflict, not another workspace error" }
                click(dialogButton(conflict, "OK"))
                await("workspace conflict dismissed and operation finished", 15) { edt {
                    !conflict.isShowing && find<JTextArea>(dialog) { it.text == "Editing saved workspace…" }.isEmpty()
                } }
                check(Files.readAllBytes(manifest).contentEquals(external)) { "Concurrent edit was overwritten" }
                Files.write(manifest, original)
                refresh()
                await("workspace ready after conflict", 180) { current(false) && edt { add.isEnabled } }
                preview = addPreview()
                clickWorkspacePreview(preview, "OK", "add")
                await("workspace add preview closed", 30) { ui { !preview.isShowing } }
                await("workspace module actually published", 180) { current(false, true) }
                await("new workspace use row", 30) { edt {
                    val t = table("Kind", "Entry", "Location / replacement")
                    val row = (0 until t.rowCount).firstOrNull { t.getValueAt(it, 0) == "Use" && t.getValueAt(it, 2) == goDisplayNativePath(extra) }
                    if (row != null) t.setRowSelectionInterval(row, row)
                    row != null && remove.isEnabled
                } }
                val existing = visibleWindows()
                click(remove)
                val drop = awaitWorkspacePreview(existing)
                clickWorkspacePreview(drop, "OK", "remove")
                await("workspace remove preview closed", 30) { ui { !drop.isShowing } }
                await("selected workspace use removed", 180) { current(false) && sync.snapshot.currentContexts.none { c -> c.mainModules.any { it.path == "example.invalid/extra" } } }
                check(!Files.readString(manifest).contains("extra-module"))
            }
            check(GoSettings.coreDraft(project) == draft) { "Canceled Settings published SDK selection" }
            writeJson(traces.resolve("$activeCase-fixture.json"), mapOf("runId" to runId, "modules" to listOf("example.invalid/acceptance", "example.invalid/member"),
                "vendorTransition" to true, "registeredSdk" to sdk.name, "cancel" to true, "conflict" to true, "addAndRemoveUse" to true))
        } finally {
            edt {
                val saved = GoSettings.coreDraft(project)
                if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved)
                com.intellij.openapi.application.WriteAction.run<RuntimeException> { sdkTable.removeJdk(sdk) }
            }
        }
    }

    /** A separate offline dependency with two local implementations. The earlier
     * U08 result is not used as proof, and its manifest/vendor state is restored. */
    private fun workspaceReplaceUndo() {
        val base = root.resolve("project")
        val manifest = base.resolve("go.work")
        val previous = if (Files.exists(manifest)) Files.readAllBytes(manifest) else null
        val vendor = base.resolve("vendor")
        val held = root.resolve("r28-c-held-vendor")
        val member = root.resolve("r28-c-member")
        val originalRoot = root.resolve("r28-c-original")
        val alternateRoot = root.resolve("r28-c-alternate")
        val dependency = "example.invalid/r28-replacement"
        val replacement = "../r28-c-alternate"
        val baseline = GoSettings.coreDraft(project)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val usePaths = (listOf(".") + listOf("./member").filter { Files.isRegularFile(base.resolve("member/go.mod")) } + "../r28-c-member").sorted()
        val initial = "go 1.23.0\n\nuse (\n" + usePaths.joinToString("") { "\t$it\n" } + ")\n"
        val added = initial + "\nreplace $dependency => $replacement\n"
        val phases = linkedMapOf<String, Map<String, Any>>()
        val previewClicks = linkedMapOf<String, Map<String, Any>>()
        var file: VirtualFile? = null
        var editor: Editor? = null
        fun module(dir: Path, name: String, source: String, extra: String = "") {
            Files.createDirectory(dir)
            Files.writeString(dir.resolve("go.mod"), "module $name\n\ngo 1.23.0\n$extra")
            Files.writeString(dir.resolve("source.go"), source)
        }
        fun context(): GoResolutionContext? = sync.snapshot.let { snapshot ->
            if (snapshot.nativeProjection != GoNativeProjectionStatus.CURRENT || !sync.packagesCurrent()) null
            else snapshot.currentContexts.singleOrNull { it.workspace == manifest && it.key == manifest &&
                it.status == GoResolutionStatus.RESOLVED && !it.vendorActive && member in it.members }
        }
        fun matchingContext(alternate: Boolean): GoResolutionContext? {
            val c = context() ?: return null
            val dep = c.dependencies.singleOrNull { it.module.path == dependency } ?: return null
            val correct = dep.source == GoSourceKind.LOCAL && dep.root == (if (alternate) alternateRoot else originalRoot) &&
                c.workspaceReplacements.filter { it.oldPath == dependency }.let { entries ->
                    if (alternate) entries.singleOrNull()?.let { it.oldVersion.isBlank() && it.newVersion.isBlank() && it.newPath == replacement } == true
                    else entries.isEmpty()
                }
            return c.takeIf { correct }
        }
        fun record(phase: String, expected: String, alternate: Boolean) {
            await("$phase workspace bytes and resolver", 180) {
                val text = Files.readString(manifest)
                if (text != expected) return@await false
                val c = matchingContext(alternate) ?: return@await false
                val observed = c.dependencies.single { it.module.path == dependency }
                // Record the same immutable observation which satisfied the assertion.
                phases[phase] = mapOf("text" to text, "dependencyRoot" to requireNotNull(observed.root).fileName.toString(),
                    "source" to observed.source.toString(), "replacementCount" to c.workspaceReplacements.count { it.oldPath == dependency })
                true
            }
        }
        fun changeThroughSettings(remove: Boolean, cancel: Boolean = false) {
            val configuration = edt { GoProjectConfigurable(project) }
            withSettings(configuration, "GoTools.ProjectStructure", { navigation(it, pages) != null }) { dialog ->
                edt { requireNotNull(navigation(dialog, pages)).setSelectedValue("Workspace", true) }
                val add = ui { find<JButton>(dialog) { it.text == "Add replace…" }.single() }
                val drop = ui { find<JButton>(dialog) { it.text == "Remove selected" }.single() }
                await("workspace replacement actions", 30) { edt {
                    if (!add.isEnabled) return@edt false
                    val t = find<JTable>(dialog) { table -> (0 until table.columnCount).map(table::getColumnName) == listOf("Kind", "Entry", "Location / replacement") }.single()
                    if (remove) {
                        val row = (0 until t.rowCount).singleOrNull { t.getValueAt(it, 0) == "Replace" && t.getValueAt(it, 1).toString().trim() == dependency }
                        if (row == null) return@edt false
                        t.setRowSelectionInterval(row, row)
                        drop.isEnabled
                    } else true
                } }
                val phase = if (remove) "remove" else if (cancel) "cancel" else "replace"
                val existing = visibleWindows()
                if (remove) clickWorkspaceButton(dialog, drop, "Remove selected", phase, "entry") else {
                    clickWorkspaceButton(dialog, add, "Add replace…", phase, "entry")
                    val form = awaitDialog("Add Workspace Replacement", existing)
                    ui {
                        textFieldForLabel(form, "Old module").text = dependency
                        textFieldForLabel(form, "Old version").text = ""
                        val local = find<com.intellij.openapi.ui.TextFieldWithBrowseButton>(form) { true }.single()
                        local.text = replacement
                    }
                    clickWorkspaceButton(form, dialogButton(form, "OK"), "OK", phase, "form")
                    await("replacement form closed", 15) { ui { !form.isShowing } }
                }
                val preview = awaitWorkspacePreview(existing)
                check(Files.readString(manifest) == if (remove) added else initial) { "Workspace changed before preview confirmation" }
                screenshot("$activeCase-$phase-preview", ui { Rectangle(preview.locationOnScreen, preview.size) })
                previewClicks[phase] = clickWorkspacePreview(preview, if (cancel) "Cancel" else "OK", phase)
                await("replacement operation finished", 30) { ui { !preview.isShowing && find<JTextArea>(dialog) { it.text == "Editing saved workspace…" }.isEmpty() } }
                if (cancel) check(Files.readString(manifest) == initial)
            }
        }
        try {
            module(originalRoot, dependency, "package replacement\nfunc Value() int { return 1 }\n")
            module(alternateRoot, dependency, "package replacement\nfunc Value() int { return 2 }\n")
            module(member, "example.invalid/r28-member", "package member\nimport \"$dependency\"\nfunc Value() int { return replacement.Value() }\n",
                "\nrequire $dependency v0.0.0\nreplace $dependency => ../r28-c-original\n")
            if (Files.exists(vendor)) Files.move(vendor, held)
            Files.writeString(manifest, initial)
            val draft = baseline.copy(autoSync = true, selection = "", local = baseline.local.copy(environment = baseline.local.environment + ("GOWORK" to manifest.toString())))
            edt {
                val fs = LocalFileSystem.getInstance()
                val parent = requireNotNull(fs.refreshAndFindFileByNioFile(base))
                parent.refresh(false, true)
                file = requireNotNull(fs.refreshAndFindFileByNioFile(manifest))
                file.refresh(false, false)
                GoSettings.applyProjectCore(project, draft, baseline)
                sync.request(explicit = true)
            }
            record("before", initial, false)
            changeThroughSettings(remove = false, cancel = true)
            record("cancel", initial, false)
            // Open the real manifest editor before the native write command, so the
            // document/VFS integration and editor-scoped Undo are both exercised.
            edt { OpenFileDescriptor(project, requireNotNull(file)).navigate(true) }
            await("workspace editor selected", 30) { edt {
                FileEditorManager.getInstance(project).selectedTextEditor?.let { FileDocumentManager.getInstance().getFile(it.document) == file } == true
            } }
            val opened = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor) }
            editor = opened
            changeThroughSettings(remove = false)
            record("replace", added, true)
            fun undoOrRedo(action: String, phase: String, expected: String, alternate: Boolean) {
                await("manifest editor synchronized before $action", 30) { edt {
                    opened.document.text == Files.readString(manifest) && !FileDocumentManager.getInstance().isDocumentUnsaved(opened.document)
                } }
                edt { OpenFileDescriptor(project, requireNotNull(file)).navigate(true); opened.contentComponent.requestFocusInWindow() }
                editorAction(action, requireNotNull(file), opened)
                await("native $action changed manifest document", 30) { edt { opened.document.text == expected } }
                edt { FileDocumentManager.getInstance().saveDocument(opened.document) }
                record(phase, expected, alternate)
                screenshot("$activeCase-$phase", null)
            }
            undoOrRedo(IdeActions.ACTION_UNDO, "undo", initial, false)
            undoOrRedo(IdeActions.ACTION_REDO, "redo", added, true)
            changeThroughSettings(remove = true)
            record("remove", initial, false)
            check(GoSettings.coreDraft(project) == draft) { "Workspace operation changed project draft" }
        } finally {
            editorFixtureRestorationFailed = true
            edt {
                editor?.let { if (!it.isDisposed) {
                    // Do not save an unexpected dirty buffer back over fixture restoration.
                    val docs = FileDocumentManager.getInstance()
                    if (docs.isDocumentUnsaved(it.document)) docs.reloadFromDisk(it.document, project)
                } }
                file?.let { FileEditorManager.getInstance(project).closeFile(it) }
            }
            if (previous == null) Files.deleteIfExists(manifest) else Files.write(manifest, previous)
            if (Files.exists(held)) Files.move(held, vendor)
            edt {
                val fs = LocalFileSystem.getInstance()
                requireNotNull(fs.refreshAndFindFileByNioFile(base)).refresh(false, false)
                fs.findFileByNioFile(manifest)?.refresh(false, false)
                val saved = GoSettings.coreDraft(project)
                if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved)
                sync.settingsChanged(scheduleRefresh = false)
                sync.request(explicit = true)
            }
            check(if (previous == null) !Files.exists(manifest) else Files.readAllBytes(manifest).contentEquals(previous))
            check(GoSettings.coreDraft(project) == baseline && !Files.exists(held))
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-project.json"), mapOf("runId" to runId, "phases" to phases, "uses" to usePaths, "previewClicks" to previewClicks))
    }

    /** Use the labels' actual associated editor, not traversal order. The fallback
     * matches the same visible row if a platform DSL label does not set labelFor. */
    private fun textFieldForLabel(root: Component, name: String): JTextField {
        val label = find<JLabel>(root) { it.text?.trim()?.removeSuffix(":") == name }.single()
        val bound = label.labelFor?.let { component ->
            if (component is JTextField) component else find<JTextField>(component) { it.isEditable }.singleOrNull()
        }
        if (bound != null && bound.isShowing && bound.isEditable) return bound
        val row = label.locationOnScreen.y + label.height / 2
        return find<JTextField>(root) { field -> field.isEditable && field.locationOnScreen.y.let { row in it until it + field.height } &&
            field.locationOnScreen.x >= label.locationOnScreen.x + label.width }.single()
    }

    private fun dialogMessages(dialog: Dialog): String = GoAcceptanceGeometry.descendants(dialog).filter { it.isShowing }.mapNotNull { c ->
        when (c) { is JLabel -> c.text; is JTextArea -> c.text; is javax.swing.JEditorPane -> c.text; else -> null }
    }.filter { it.isNotBlank() }.joinToString(" | ")

    /** The diff dialog may be visible before the window manager has activated or
     * positioned it. Observe a stable native target, then deliver exactly one click. */
    private fun clickWorkspacePreview(preview: Dialog, text: String, phase: String): Map<String, Any> =
        clickWorkspaceButton(preview, dialogButton(preview, text), text, phase, "preview")

    /** Settings entry actions and replacement forms need the same physical
     * readiness/delivery checks as the final preview. A visible dialog alone
     * does not establish that it has become the active input target. */
    private fun clickWorkspaceButton(preview: Dialog, button: AbstractButton, text: String, phase: String, role: String): Map<String, Any> {
        // Failure evidence must be captured while the native dialog is still
        // alive. Distinguish AWT readiness, clipping and Robot coordinates.
        var lastRejection = "not inspected"
        var lastTarget: java.awt.Point? = null
        var lastPointer: java.awt.Point? = null
        var lastWindowPointer: java.awt.Point? = null
        fun target(): java.awt.Point? {
            lastRejection = when {
                !preview.isShowing -> "dialog not showing"
                !preview.isActive -> "dialog not active"
                settingsLoading(preview) -> "loading overlay"
                dialogButtonOnEdt(preview, text) !== button -> "button replaced or missing"
                !button.isEnabled -> "button disabled"
                !GoAcceptanceGeometry.hitTarget(preview, button) -> "button hit target obstructed"
                else -> ""
            }
            if (lastRejection.isNotEmpty()) return null
            val rect = button.visibleRect
            val origin = button.locationOnScreen
            val point = java.awt.Point(origin.x + rect.x + rect.width / 2, origin.y + rect.y + rect.height / 2)
            lastTarget = point
            if (GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.none { device ->
                    device.defaultConfiguration.bounds.contains(point) }) {
                lastRejection = "target outside all screens"
                return null
            }
            return point
        }
        var aimed: java.awt.Point? = null
        val input = ui { GoAcceptanceButtonInput(button) }
        try {
            awaitUnobstructed(button, "workspace $phase $role $text")
            ui { GoAcceptanceGeometry.reveal(button) }
            robot.waitForIdle()
            // AWT focus and Swing hit-testing alone do not prove the native
            // window under the pointer is the dialog. Modal progress teardown
            // and WM placement can still be in flight. Observe the actual peer
            // via Window.getMousePosition, without raising/moving the dialog.
            var previous: Pair<java.awt.Point, Rectangle>? = null
            await("active stable workspace $phase $role $text", 10) {
                val point = ui { target() } ?: run { previous = null; return@await false }
                robot.mouseMove(point.x, point.y)
                robot.waitForIdle()
                val stable = ui {
                    val current = target()
                    lastPointer = java.awt.MouseInfo.getPointerInfo()?.location
                    lastWindowPointer = preview.mousePosition
                    val origin = if (preview.isShowing) preview.locationOnScreen else null
                    val nativePoint = lastWindowPointer
                    val nativeTarget = if (origin != null && nativePoint != null)
                        java.awt.Point(origin.x + nativePoint.x, origin.y + nativePoint.y) else null
                    if (current != null && current != point) lastRejection = "target moved"
                    else if (current == point && lastPointer != point) lastRejection = "pointer did not reach target"
                    else if (current == point && nativeTarget != point) lastRejection = "native dialog not under pointer"
                    if (current == point && lastPointer == point && nativeTarget == point)
                        point to Rectangle(preview.bounds) else null
                }
                val ready = stable != null && stable == previous
                previous = stable
                if (ready) aimed = point
                ready
            }
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            robot.waitForIdle()
            check(ui { input.complete }) { "Physical workspace $phase $role click did not activate $text" }
        } catch (failure: Throwable) {
            runCatching { capture("$activeCase-$phase-$role-dialog-failure", preview, false) }
            runCatching { screenshot("$activeCase-$phase-$role-desktop-failure", null) }
            throw failure
        } finally {
            val diagnostic = ui {
                input.close()
                fun rect(r: Rectangle) = listOf(r.x, r.y, r.width, r.height)
                fun point(p: java.awt.Point?) = p?.let { listOf(it.x, it.y) }.orEmpty()
                mapOf("runId" to runId, "phase" to phase, "button" to text,
                    "aimed" to (aimed != null), "point" to (aimed?.let { listOf(it.x, it.y) } ?: emptyList<Int>()),
                    "observation" to "AWT_PRE_DISPATCH", "events" to input.events,
                    "pressed" to input.pressed, "released" to input.released, "actions" to input.actions,
                    "previewShowing" to preview.isShowing, "previewActive" to preview.isActive,
                    "lastRejection" to lastRejection, "lastTarget" to point(lastTarget), "lastPointer" to point(lastPointer),
                    "lastWindowPointer" to point(lastWindowPointer),
                    "dialogBounds" to rect(preview.bounds), "ownerBounds" to (preview.owner?.bounds?.let(::rect).orEmpty()),
                    "buttonBounds" to rect(button.bounds), "buttonVisibleRect" to rect(button.visibleRect),
                    "buttonEnabled" to button.isEnabled, "ownerShowing" to (preview.owner?.isShowing == true),
                    "screens" to GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { rect(it.defaultConfiguration.bounds) })
            }
            writeJson(traces.resolve("$activeCase-$phase-$role-click.json"), diagnostic)
        }
        return ui { mapOf("button" to text, "aimed" to (aimed != null), "pressed" to input.pressed, "released" to input.released) }
    }

    private fun awaitWorkspacePreview(existing: Set<Window>): Dialog {
        var result: Dialog? = null
        // A new modal can open between edt's two dispatches and defer the lookup
        // until that same dialog closes. Inspect Swing directly as in awaitDialog.
        await("workspace edit preview or rejection", 90) { ui {
            val dialogs = Window.getWindows().filterIsInstance<Dialog>().filter { it !in existing && it.isShowing && it.isModal }
            val rejection = dialogs.singleOrNull { it.title == "Go Workspace" }
            if (rejection != null) {
                error("Workspace edit rejected before preview: ${dialogMessages(rejection)}")
            }
            result = dialogs.singleOrNull { it.title == "Edit Go Workspace" && dialogButtonOnEdt(it, "OK") != null }
            result != null
        } }
        return requireNotNull(result)
    }

    private fun dialogButtonOnEdt(dialog: Dialog, text: String): AbstractButton? =
        find<AbstractButton>(dialog) { it.text?.replace("&", "")?.trim() == text }.singleOrNull()

    private fun dialogButton(dialog: Dialog, text: String): AbstractButton = ui {
        requireNotNull(dialogButtonOnEdt(dialog, text)) { "Missing native $text button" }
    }

    private fun awaitDialog(title: String, existing: Set<Window>, seconds: Long = 30, ready: (Dialog) -> Boolean = { true }): Dialog {
        var result: Dialog? = null
        await("modal $title", seconds) {
            result = ui { Window.getWindows().filterIsInstance<Dialog>().singleOrNull { it !in existing && it.isShowing && it.isModal && it.title == title && ready(it) } }
            result != null
        }
        return requireNotNull(result)
    }

    private fun preparationCancelButtons(root: Component): List<AbstractButton> =
        find<AbstractButton>(root) { it.text?.replace("&", "")?.trim() == "Cancel" }

    /** Native progress can be a lightweight overlay inside an existing IDE frame.
     * Identify the new Cancel by component identity and its smallest titled
     * ancestor, not the creation or modality of an AWT Window. */
    private fun awaitPreparationProgress(existing: Set<Window>, existingCancel: Set<AbstractButton>): Pair<Component, AbstractButton> {
        val title = "Go Command Before Launch"
        var result: Pair<Component, AbstractButton>? = null
        try {
            await("native $title progress and Cancel", 30) {
                result = ui {
                    Window.getWindows().filter { it.isShowing }.flatMap { window ->
                        preparationCancelButtons(window).filter { it !in existingCancel && it.isEnabled }.mapNotNull { button ->
                            val scope = generateSequence(button.parent) { it.parent }.firstOrNull { ancestor ->
                                ancestor !== window && find<JLabel>(ancestor) { it.text?.trim() == title }.isNotEmpty() &&
                                    preparationCancelButtons(ancestor).singleOrNull() === button
                            } ?: window.takeIf { it !in existing && (it as? Dialog)?.title == title &&
                                preparationCancelButtons(it).singleOrNull() === button }
                            scope?.let { it to button }
                        }
                    }.singleOrNull()
                }
                result != null
            }
        } catch (e: Throwable) {
            // Capture window structure before failure recovery destroys it.
            // Restrict textual diagnostics to this fixture's title and Cancel.
            runCatching {
                val windows = ui { Window.getWindows().filter { it.isShowing }.map { window ->
                    mapOf("type" to window.javaClass.name, "preexisting" to (window in existing),
                        "dialogTitleMatches" to ((window as? Dialog)?.title == title),
                        "dialogModal" to ((window as? Dialog)?.isModal),
                        "titleLabels" to find<JLabel>(window) { it.text?.trim() == title }.size,
                        "accessibleTitles" to find<JComponent>(window) { it.accessibleContext?.accessibleName?.trim() == title }.size,
                        "cancelButtons" to preparationCancelButtons(window).size,
                        "newCancelAncestors" to preparationCancelButtons(window).filter { it !in existingCancel }.map { button ->
                            generateSequence(button.parent) { it.parent }.map { it.javaClass.name }.toList()
                        })
                } }
                writeJson(traces.resolve("$activeCase-progress-discovery-failure.json"), mapOf("runId" to runId, "windows" to windows))
            }
            throw e
        }
        return requireNotNull(result)
    }

    /** Shared registered native New Project shell; no direct invocation of GoModuleBuilder. */
    private fun withNativeWizard(test: (Dialog, JComboBox<*>) -> Unit) {
        val existing = ui { Window.getWindows().filter { it.isShowing }.toSet() }
        val action = ui { requireNotNull(ActionManager.getInstance().getAction("NewProject")) }
        val task = postModal {
            val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
            action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
        }
        var wizard: Dialog? = null
        try {
            await("native New Project wizard with Go language", 45) {
                wizard = ui { Window.getWindows().filterIsInstance<Dialog>().singleOrNull { window ->
                    window !in existing && window.isShowing && window.isModal && (window.title == "New Project" || window.title == "New project")
                } }
                wizard != null
            }
            val dialog = requireNotNull(wizard)
            activeDialog = dialog
            fun kinds() = find<JComboBox<*>>(dialog) { it.itemCount == GoProjectKind.entries.size && it.getItemAt(0) is GoProjectKind }.singleOrNull()
            ui {
                if (kinds() == null) {
                    // Match the native renderer, not the implementation's model class or toString alone.
                    @Suppress("UNCHECKED_CAST")
                    val choices = find<JList<*>>(dialog) { true }.flatMap { raw ->
                        val list = raw as JList<Any?>
                        (0 until list.model.size).mapNotNull { index ->
                            val value = list.model.getElementAt(index)
                            val rendered = list.cellRenderer.getListCellRendererComponent(list, value, index, false, false)
                            val label = when (rendered) {
                                is com.intellij.ui.SimpleColoredComponent -> rendered.toString()
                                is JLabel -> rendered.text
                                else -> rendered.accessibleContext?.accessibleName
                            }
                            if (label == "Go" || value?.toString() == "Go") list to index else null
                        }
                    }
                    check(choices.size == 1) { "Cannot uniquely locate Go in native wizard language list" }
                    choices.single().let { (list, index) -> list.selectedIndex = index; list.ensureIndexIsVisible(index) }
                }
            }
            await("Go wizard fields", 20) { ui { kinds() != null } }
            val kind = ui { requireNotNull(kinds()) }
            test(dialog, kind)
            task.get(30, TimeUnit.SECONDS)
            await("native wizard closed", 15) { ui { !dialog.isShowing } }
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-wizard-desktop-failure", null) }
            runCatching { wizard?.let { capture("$activeCase-wizard-failure", it, false) } }
            runCatching { recoverWindows(existing) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        } finally {
            activeDialog = null
        }
    }

    /** Exercise Go-specific controls and Cancel without creating a project. */
    private fun newProjectWizard() {
        val before = Files.list(root.resolve("project")).use { stream -> stream.map(Path::toString).sorted().toList() }
        withNativeWizard { dialog, kind ->
            fun select(value: GoProjectKind) { ui { kind.selectedItem = value; dialog.validate() }; robot.waitForIdle() }
            select(GoProjectKind.MODULE)
            val sample = ui { find<JCheckBox>(dialog) { it.text == "Add sample main.go" }.single() }
            check(ui { sample.isEnabled })
            screenshot("$activeCase-module", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
            select(GoProjectKind.WORKSPACE)
            check(ui { !sample.isShowing })
            screenshot("$activeCase-workspace", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
            select(GoProjectKind.EMPTY)
            check(ui { !sample.isShowing })
            val beforeAdvanced = visibleWindows()
            click(ui { find<JButton>(dialog) { it.text == "Advanced Go settings…" }.single() })
            val advanced = awaitDialog("Advanced Go Project Settings", beforeAdvanced)
            val tabs = ui { find<JTabbedPane>(advanced) { it.tabCount == 6 }.single() }
            ui { tabs.selectedIndex = 3 }
            check(captureTabs("$activeCase-advanced", advanced).isEmpty())
            ui {
                tabs.selectedIndex = tabs.indexOfTab("Environment")
                find<JTextArea>(advanced) { it.accessibleContext.accessibleName == "Advanced gopls JSON" }.single().text = "["
            }
            click(dialogButton(advanced, "OK"))
            await("wizard rejects invalid advanced JSON", 15) { ui {
                advanced.isShowing && GoAcceptanceGeometry.descendants(advanced).any { c ->
                    c.isShowing && ((c as? JLabel)?.text ?: (c as? JTextArea)?.text.orEmpty()).contains("Environment:")
                }
            } }
            click(dialogButton(advanced, "Cancel"))
            await("wizard advanced cancel", 15) { ui { !advanced.isShowing && kind.selectedItem == GoProjectKind.EMPTY } }
            click(dialogButton(dialog, "Cancel"))
        }
        check(Files.list(root.resolve("project")).use { stream -> stream.map(Path::toString).sorted().toList() } == before) { "Canceled wizard changed fixture project entries" }
    }

    private fun wizardInputs(dialog: Dialog, kind: JComboBox<*>, value: GoProjectKind, parent: Path, name: String,
                             module: String = "example.invalid/r28-created", directive: String = "1.23.0", members: List<Path> = emptyList(), sample: Boolean = true) {
        ui {
            kind.selectedItem = value
            dialog.validate()
            textFieldForLabel(dialog, "Name").text = name
            textFieldForLabel(dialog, "Location").text = parent.toString()
            find<JCheckBox>(dialog) { it.text == "Create Git repository" }.singleOrNull()?.isSelected = false
            if (value == GoProjectKind.MODULE) {
                textFieldForLabel(dialog, "Module path").text = module
                find<JCheckBox>(dialog) { it.text == "Add sample main.go" }.single().isSelected = sample
            }
            if (value != GoProjectKind.EMPTY) textFieldForLabel(dialog, "Go directive").text = directive
            if (value == GoProjectKind.WORKSPACE) {
                find<JTextArea>(dialog) { it.isEditable && it.rows == 3 }.single().text = members.joinToString("\n")
            }
            dialog.validate()
        }
        robot.waitForIdle()
        check(ui { textFieldForLabel(dialog, "Name").text == name && textFieldForLabel(dialog, "Location").text == parent.toString() }) {
            "Native wizard rewrote the fixture destination"
        }
    }

    /** The product must reject the plan through Create, not a direct policy call.
     * Compare actual file trees and SDK/project registrations around each rejection. */
    private fun wizardInvalidPlans() {
        val parent = root.resolve("r28-wizard")
        Files.createDirectories(parent)
        val collision = parent.resolve("collision")
        Files.createDirectory(collision)
        val protected = "module example.invalid/r28-protected\n\ngo 1.23.0\n"
        Files.writeString(collision.resolve("go.mod"), protected)
        val sampleCollision = parent.resolve("sample-collision")
        Files.createDirectory(sampleCollision)
        Files.writeString(sampleCollision.resolve("main.go"), "package main\n// existing user file\n")
        val member = parent.resolve("member")
        Files.createDirectory(member)
        Files.writeString(member.resolve("go.mod"), "module example.invalid/r28-wizard-member\n\ngo 1.23.0\n")
        Files.writeString(member.resolve("member.go"), "package member\nfunc Value() int { return 7 }\n")
        val expected = listOf(
            Triple("invalid-module", GoProjectKind.MODULE, "Invalid Go module path."),
            Triple("invalid-directive", GoProjectKind.MODULE, "Invalid Go directive."),
            Triple("relative-member", GoProjectKind.WORKSPACE, "Workspace member must be an absolute local path."),
            Triple("missing-member", GoProjectKind.WORKSPACE, "Every workspace member must be an existing Go module directory"),
            Triple("duplicate-member", GoProjectKind.WORKSPACE, "Duplicate workspace member"),
            Triple("lower-directive", GoProjectKind.WORKSPACE, "Workspace Go directive is lower than a member's required Go 1.23.0"),
            Triple("collision", GoProjectKind.MODULE, "Existing Go manifest; open this project instead of reinitializing it"),
            Triple("sample-collision", GoProjectKind.MODULE, "A planned file already exists")
        )
        val manager = com.intellij.openapi.project.ProjectManager.getInstance()
        val table = com.intellij.openapi.projectRoots.ProjectJdkTable.getInstance(project)
        val sdkBaseline = edt { table.allJdks.toSet() }
        val projects = edt { manager.openProjects.toSet() }
        val saved = GoSettings.coreDraft(project)
        val results = linkedMapOf<String, Any>()
        fun tree(): Map<String, String> = Files.walk(parent).use { paths ->
            paths.filter { it != parent }.toList().associate { path ->
                parent.relativize(path).toString().replace(java.io.File.separatorChar, '/') to
                    if (Files.isDirectory(path)) "directory" else java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(path))
            }
        }
        val before = tree()
        val settings = edt { com.intellij.ide.GeneralSettings.getInstance() }
        val priorMode = edt { settings.confirmOpenNewProject }
        try {
            edt { settings.confirmOpenNewProject = com.intellij.ide.GeneralSettings.OPEN_PROJECT_NEW_WINDOW }
            withNativeWizard { dialog, kind ->
                for ((name, value, message) in expected) {
                    val members = when (name) {
                        "relative-member" -> listOf(Path.of("relative-module"))
                        "missing-member" -> listOf(parent.resolve("not-a-module"))
                        "duplicate-member" -> listOf(member, member.resolve("."))
                        "lower-directive" -> listOf(member)
                        else -> emptyList()
                    }
                    wizardInputs(dialog, kind, value, parent, name,
                        module = if (name == "invalid-module") "bad module path" else "example.invalid/r28-created",
                        directive = when (name) { "invalid-directive" -> "nonsense"; "lower-directive" -> "1.22.0"; else -> "1.23.0" }, members = members)
                    click(dialogButton(dialog, "Create"))
                    await("native wizard rejects $name", 45) { ui { dialog.isShowing && dialogMessages(dialog).contains(message) } }
                    screenshot("$activeCase-$name", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
                    check(tree() == before) { "Rejected wizard plan changed the destination tree: $name" }
                    check(edt { manager.openProjects.toSet() == projects && table.allJdks.toSet() == sdkBaseline }) { "Rejected wizard plan published a project or SDK: $name" }
                    check(GoSettings.coreDraft(project) == saved)
                    results[name] = mapOf("message" to ui { dialogMessages(dialog) }, "tree" to tree(),
                        "projects" to edt { manager.openProjects.size }, "sdks" to edt { table.allJdks.size })
                }
                click(dialogButton(dialog, "Cancel"))
            }
        } finally {
            editorFixtureRestorationFailed = true
            edt { settings.confirmOpenNewProject = priorMode }
            awaitNonModal()
            check(edt { !project.isDisposed && manager.openProjects.toSet() == projects && table.allJdks.toSet() == sdkBaseline }) {
                "A rejected wizard plan leaked a project or SDK; aborting remaining cases"
            }
            check(GoSettings.coreDraft(project) == saved)
            editorFixtureRestorationFailed = false
        }
        check(tree() == before)
        writeJson(traces.resolve("$activeCase-project.json"), mapOf("runId" to runId, "baselineTree" to before,
            "baselineProjects" to projects.size, "baselineSdks" to sdkBaseline.size, "plans" to results, "afterCancel" to tree()))
    }

    /** A successful native Create must actually publish files, a dedicated Go
     * module, native content root and SDK. New windows are required to keep the
     * suite's original project alive. Close only the newly created fixture. */
    /** Commit the actual secondary wizard draft through its native dialogs. Field input
     * uses the Swing controls/table model, not GoSettings or the creation builder. */
    private fun configureWizard(dialog: Dialog, launcher: String, proxy: String) {
        val existing = visibleWindows()
        click(ui { find<JButton>(dialog) { it.text == "Advanced Go settings…" }.single() })
        val advanced = awaitDialog("Advanced Go Project Settings", existing)
        val tabs = ui { find<JTabbedPane>(advanced) { it.tabCount == 6 }.single() }
        ui {
            tabs.selectedIndex = tabs.indexOfTab("Project")
            find<GoSdkSelection>(advanced) { true }.single().selection = launcher
            find<GoToolchainField>(advanced) { true }.single().text = "local"
            tabs.selectedIndex = tabs.indexOfTab("Dependencies")
            advanced.validate()
            val modes = find<JComboBox<*>>(advanced) { it.itemCount == 5 && it.getItemAt(0) == "Inherit" }
            check(modes.size == 2)
            // Identify local/shared by the actual associated label or row, not order.
            fun mode(label: String): JComboBox<*> {
                val l = find<JLabel>(advanced) { it.text?.trim()?.removeSuffix(":") == label }.single()
                return (l.labelFor as? JComboBox<*>)?.takeIf { it in modes } ?: modes.single { box ->
                    val y = l.locationOnScreen.y + l.height / 2
                    y in box.locationOnScreen.y until box.locationOnScreen.y + box.height
                }
            }
            mode("Local dependency mode").selectedItem = "Mod"
            mode("Shared dependency mode").selectedItem = "Readonly"
            tabs.selectedIndex = tabs.indexOfTab("Environment")
        }
        val beforeEnv = visibleWindows()
        click(ui { find<JButton>(advanced) { it.accessibleContext.accessibleName == "Edit environment overrides" }.single() })
        val env = awaitDialog("Environment Overrides", beforeEnv)
        ui {
            val table = find<JTable>(env) { it.columnCount == 3 && it.getColumnName(0) == "Variable" }.single()
            val model = table.model as javax.swing.table.DefaultTableModel
            check((0 until model.rowCount).none { model.getValueAt(it, 0) == "GOPROXY" })
            model.addRow(arrayOf("GOPROXY", "Set", proxy))
        }
        click(dialogButton(env, "OK"))
        await("wizard environment committed", 15) { ui { !env.isShowing && find<GoEnvironmentEditor>(advanced) { true }.singleOrNull()?.savedDraft()?.get("GOPROXY") == proxy } }
        click(dialogButton(advanced, "OK"))
        await("wizard advanced configuration committed", 15) { ui {
            !advanced.isShowing && find<GoSdkSelection>(dialog) { true }.singleOrNull()?.selection == launcher &&
                find<GoToolchainField>(dialog) { true }.singleOrNull()?.text == "local"
        } }
    }

    private fun wizardCreate(kind: GoProjectKind, sample: Boolean = true, populated: Boolean = true,
                             configuredGit: Boolean = false, git: Boolean = configuredGit) {
        // The native New Project shell restricts Name to Latin characters,
        // digits, underscores, hyphens and dots. Exercise the Unicode/space
        // destination through Location instead of an invalid project name.
        val parent = root.resolve("r28-wizard").let { if (configuredGit) it.resolve("Git Ω") else it }
        Files.createDirectories(parent)
        val name = "create-${kind.name.lowercase(java.util.Locale.ROOT)}" + when {
            configuredGit -> "-configured"
            git && !sample -> "-git-no-sample"
            kind == GoProjectKind.MODULE && !sample -> "-no-sample"
            kind == GoProjectKind.WORKSPACE && !populated -> "-empty"
            else -> ""
        }
        val target = parent.resolve(name)
        check(!Files.exists(target)) { "Wizard target is not fresh: $name" }
        val member = parent.resolve("member")
        if (kind == GoProjectKind.WORKSPACE && populated && !Files.exists(member)) {
            Files.createDirectory(member)
            Files.writeString(member.resolve("go.mod"), "module example.invalid/r28-wizard-member\n\ngo 1.23.0\n")
            Files.writeString(member.resolve("member.go"), "package member\nfunc Value() int { return 7 }\n")
        }
        val members = if (kind == GoProjectKind.WORKSPACE && populated) listOf(member) else emptyList()
        val memberBefore = members.associateWith { Files.readString(it.resolve("go.mod")) }
        val manager = com.intellij.openapi.project.ProjectManager.getInstance()
        val table = com.intellij.openapi.projectRoots.ProjectJdkTable.getInstance(project)
        val rootManager = com.intellij.openapi.roots.ProjectRootManager.getInstance(project)
        val settings = edt { com.intellij.ide.GeneralSettings.getInstance() }
        val priorMode = edt { settings.confirmOpenNewProject }
        val knownProjects = edt { manager.openProjects.toSet() }
        val knownSdks = edt { table.allJdks.toSet() }
        val priorSdk = edt { rootManager.projectSdk }
        val priorDraft = GoSettings.coreDraft(project)
        val expectedSdk = requireNotNull(GoToolchain.configuredHome(GoSettings.projectConfiguration(project)))
        val launcher = expectedSdk.resolve("bin/go${GoHost.current().executableSuffix}").toString()
        val proxy = if (configuredGit) Files.createDirectories(parent.resolve("offline-proxy")).toUri().toASCIIString() else ""
        fun created(): Project? = manager.openProjects.singleOrNull { !it.isDisposed && it.basePath?.let { p -> Path.of(p).normalize() == target } == true }
        val expectedFiles = when (kind) {
            GoProjectKind.MODULE -> mapOf("go.mod" to "module example.invalid/r28-created\n\ngo 1.23.0\n",
                "main.go" to "package main\n\nimport \"fmt\"\n\nfunc main() {\n\tfmt.Println(\"Hello, Go!\")\n}\n").filterKeys { sample || it != "main.go" }
            GoProjectKind.WORKSPACE -> mapOf("go.work" to if (populated) "go 1.23.0\n\nuse (\n\t\"../member\"\n)\n" else "go 1.23.0\n")
            GoProjectKind.EMPTY -> emptyMap()
        }
        fun publishedFiles(): Map<String, String> = Files.walk(target).use { paths ->
            paths.filter { file ->
                val relative = target.relativize(file)
                Files.isRegularFile(file) && relative.none { it.toString() in setOf(".idea", ".git") } &&
                    (file.fileName.toString().endsWith(".go") || file.fileName.toString() in setOf("go.mod", "go.sum", "go.work", "go.work.sum"))
            }.toList().associate { file -> target.relativize(file).toString().replace('\\', '/') to Files.readString(file) }
        }
        var proof: Map<String, Any?>? = null
        // The native editor/workspace state is saved by the platform. Do not
        // close a newly opened project while its startup activities are still
        // running; a visible editor and a ready gopls are not that barrier.
        fun awaitProjectStartup(p: Project) {
            await("native startup and smart mode for ${p.name}", 60) { edt {
                p.isInitialized && com.intellij.openapi.startup.StartupManager.getInstance(p).postStartupActivityPassed() &&
                    !com.intellij.openapi.project.DumbService.isDumb(p)
            } }
        }
        try {
            edt { settings.confirmOpenNewProject = com.intellij.ide.GeneralSettings.OPEN_PROJECT_NEW_WINDOW }
            withNativeWizard { dialog, combo ->
                wizardInputs(dialog, combo, kind, parent, name, members = members, sample = sample)
                if (configuredGit) configureWizard(dialog, launcher, proxy)
                if (git) {
                    val gitBox = ui { find<JCheckBox>(dialog) { it.text == "Create Git repository" }.single() }
                    check(!ui { gitBox.isSelected })
                    click(gitBox)
                    await("wizard Git requested", 10) { ui { gitBox.isSelected } }
                }
                screenshot("$activeCase-plan", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
                click(dialogButton(dialog, "Create"))
                await("wizard creates actual $name project", 90) { edt { created() != null } }
                await("wizard closed after creation", 30) { ui { !dialog.isShowing } }
            }
            val opened = edt { requireNotNull(created()) }
            if (configuredGit) edt {
                val sampleFile = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target.resolve("main.go")))
                OpenFileDescriptor(opened, sampleFile).navigate(true)
            }
            await("dedicated native Go project roots and SDK for $name", 90) { edt {
                if (!isDedicatedGoProject(opened)) return@edt false
                val modules = com.intellij.openapi.module.ModuleManager.getInstance(opened).modules
                if (modules.size != 1) return@edt false
                val roots = com.intellij.openapi.roots.ModuleRootManager.getInstance(modules.single())
                val sdk = com.intellij.openapi.roots.ProjectRootManager.getInstance(opened).projectSdk
                roots.contentRoots.any { it.path.replace('\\', '/') == target.toString().replace('\\', '/') } && roots.isSdkInherited &&
                    sdk?.sdkType is GoSdkType && goAbsoluteHostPath(sdk.homePath)?.normalize() == expectedSdk.normalize()
            } }
            check(publishedFiles() == expectedFiles) { "Native wizard published incorrect files: $name" }
            val resolution = if (kind == GoProjectKind.EMPTY || kind == GoProjectKind.MODULE && !sample || kind == GoProjectKind.WORKSPACE && !populated) {
                check(TrustedProjects.isProjectTrusted(opened)) { "New fixture project is not trusted" }
                val sync = opened.getService(GoLibrarySynchronizer::class.java)
                if (kind == GoProjectKind.WORKSPACE) edt {
                    // The lane's inherited GOWORK=off deliberately isolates normal fixtures.
                    // Activate the new empty workfile explicitly after verifying the wizard output.
                    val saved = GoSettings.coreDraft(opened)
                    GoSettings.applyProjectCore(opened, saved.copy(local = saved.local.copy(environment = saved.local.environment + ("GOWORK" to ""))), saved)
                }
                await("settled empty project observations $name", 180) { edt {
                    val graph = sync.snapshot
                    !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                        graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.diagnosticReport.groups.isEmpty() &&
                        graph.contexts.values.all { it.mainPackages.isEmpty() } &&
                        (if (kind == GoProjectKind.MODULE) graph.workspaceRoots == setOf(target) && graph.contexts.values.singleOrNull()?.mainModules?.singleOrNull()?.path == "example.invalid/r28-created"
                         else graph.workspaceRoots.isEmpty() && (kind != GoProjectKind.WORKSPACE || graph.contexts.values.singleOrNull()?.workspace == target.resolve("go.work")))
                } }
                edt {
                    val graph = sync.snapshot
                    mapOf("status" to graph.status.name, "projection" to graph.nativeProjection.name,
                        "packages" to graph.contexts.values.flatMap { it.mainPackages.keys }, "diagnostics" to graph.diagnosticReport.groups.size,
                        "members" to graph.workspaceRoots.size, "activeWorkspace" to graph.contexts.values.any { it.workspace == target.resolve("go.work") })
                }
            } else null
            val gitHead = if (git) {
                await("native Git repository initialized", 45) {
                    Files.isRegularFile(target.resolve(".git/HEAD")) && Files.isRegularFile(target.resolve(".git/config")) &&
                        Files.isDirectory(target.resolve(".git/objects"))
                }
                Files.readString(target.resolve(".git/HEAD")).trim().also {
                    check(it.startsWith("ref: refs/heads/") && it.length > "ref: refs/heads/".length)
                }
            } else null
            val configured = if (configuredGit) {
                val sync = opened.getService(GoLibrarySynchronizer::class.java)
                // SDK validation may run Go; never invoke it from the EDT.
                val invocation = requireNotNull(GoToolchain.invocation(edt { GoSettings.projectConfiguration(opened) }))
                val gitObjects = Files.isDirectory(target.resolve(".git/objects"))
                var observation: Map<String, Any?>? = null
                await("configured new project graph and current gopls", 180) { edt {
                    val graph = sync.snapshot
                    val context = graph.contexts.values.singleOrNull() ?: return@edt false
                    val client = LspClientManager.getInstance(opened).getClients(GoLspIntegrationProvider::class.java).singleOrNull() ?: return@edt false
                    val initialized = client.initializeResult ?: return@edt false
                    val editor = FileEditorManager.getInstance(opened).selectedTextEditor ?: return@edt false
                    if (sync.packageRefreshPending() || !sync.packagesCurrent() || graph.status != GoResolutionStatus.RESOLVED ||
                        graph.nativeProjection != GoNativeProjectionStatus.CURRENT || !goSessionCurrent(opened, client) ||
                        !opened.getService(GoLifecycleCoordinator::class.java).isReconciled(client) || !context.mainPackages.containsKey("example.invalid/r28-created") || !graph.diagnosticReport.groups.isEmpty()) return@edt false
                    val selectedFile = FileEditorManager.getInstance(opened).selectedFiles.singleOrNull { it.path.replace('\\', '/') == target.resolve("main.go").toString().replace('\\', '/') } ?: return@edt false
                    check(!editor.isDisposed)
                    val draft = GoSettings.coreDraft(opened)
                    check(draft.selection == launcher && draft.local.toolchain == "local" && draft.local.environment["GOPROXY"] == proxy &&
                        draft.local.dependencyMode == GoDependencyMode.MOD && draft.shared.dependencyMode == GoDependencyMode.READONLY)
                    check(context.effectiveEnvironment["GOPROXY"] == proxy && context.toolchain?.policy == "local" &&
                        context.toolchain.root?.normalize() == expectedSdk.normalize())
                    check(invocation.packageFlags.contains("-mod=mod") && !invocation.packageFlags.contains("-mod=readonly"))
                    observation = mapOf("gitHead" to gitHead, "gitObjects" to gitObjects,
                        "proxy" to proxy, "observedProxy" to context.effectiveEnvironment["GOPROXY"], "launcher" to invocation.executable,
                        "toolchain" to context.toolchain.policy, "effectiveRoot" to context.toolchain.root.toString(),
                        "localMode" to draft.local.dependencyMode.name, "sharedMode" to draft.shared.dependencyMode.name,
                        "packageFlags" to invocation.packageFlags, "graph" to graph.status.name, "projection" to graph.nativeProjection.name,
                        "package" to context.mainPackages.keys.single(), "clientCount" to 1, "serverName" to initialized.serverInfo?.name,
                        "sampleFile" to selectedFile.path)
                    true
                } }
                requireNotNull(observation)
            } else null
            check(memberBefore.all { (path, text) -> Files.readString(path.resolve("go.mod")) == text }) { "Wizard modified a member manifest" }
            check(edt { manager.openProjects.toSet() == knownProjects + opened && !project.isDisposed }) { "Wizard did not isolate the new project window" }
            proof = edt {
                val module = com.intellij.openapi.module.ModuleManager.getInstance(opened).modules.single()
                val model = com.intellij.openapi.roots.ModuleRootManager.getInstance(module)
                val sdk = requireNotNull(com.intellij.openapi.roots.ProjectRootManager.getInstance(opened).projectSdk)
                val draft = GoSettings.coreDraft(opened)
                check(draft.selection == (if (configuredGit) launcher else "") && draft.autoSync) { "Wizard did not publish the requested Go draft" }
                mapOf("kind" to kind.name, "projectName" to opened.name, "directory" to target.toString(), "files" to publishedFiles(),
                    "moduleType" to com.intellij.openapi.module.ModuleType.get(module).id, "moduleCount" to 1,
                    "contentRoots" to model.contentRoots.map { it.path }, "sdkInherited" to model.isSdkInherited, "sdkType" to sdk.sdkType.name,
                    "sdkHome" to sdk.homePath, "expectedSdkHome" to expectedSdk.toString(), "sdkVersion" to sdk.versionString,
                    "autoSync" to draft.autoSync, "selection" to draft.selection, "membersBefore" to memberBefore.mapKeys { it.key.fileName.toString() },
                    "membersAfter" to members.associate { it.fileName.toString() to Files.readString(it.resolve("go.mod")) }, "resolution" to resolution, "configured" to configured)
            }
            if (git && !configuredGit) {
                val (tabs, clients) = edt { FileEditorManager.getInstance(opened).openFiles.map { it.name } to
                    LspClientManager.getInstance(opened).getClients(GoLspIntegrationProvider::class.java).size }
                check(tabs.none { it.endsWith(".go") } && clients == 0)
                proof = requireNotNull(proof) + mapOf("git" to mapOf(
                    "head" to requireNotNull(gitHead), "objects" to Files.isDirectory(target.resolve(".git/objects")),
                    "config" to Files.isRegularFile(target.resolve(".git/config")), "openTabs" to tabs, "clients" to clients))
            }
            screenshot("$activeCase-created", null)
            if (kind == GoProjectKind.EMPTY) {
                val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
                val action = requireNotNull(ActionManager.getInstance().getAction("OpenIDETools.GoProjectStructure"))
                val beforeCore = edt { GoSettings.coreDraft(opened) }
                val viewed = mutableListOf<String>()
                withRegisteredSettings("empty Go Project Structure", { navigation(it, pages) != null }, open = {
                    val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, opened).build()
                    action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
                }) { dialog ->
                    for (page in pages) {
                        ui { requireNotNull(navigation(dialog, pages)).setSelectedValue(page, true); dialog.validate() }
                        await("empty project structure $page", 15) { ui {
                            navigation(dialog, pages)?.selectedValue == page && !settingsLoading(dialog)
                        } }
                        viewed.add(page)
                        screenshot("$activeCase-structure-$page", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
                    }
                }
                val afterCore = edt { GoSettings.coreDraft(opened) }
                val graph = opened.getService(GoLibrarySynchronizer::class.java).snapshot
                check(beforeCore == afterCore && graph.status == GoResolutionStatus.RESOLVED && graph.diagnosticReport.groups.isEmpty())
                proof = requireNotNull(proof) + mapOf("emptyStructure" to mapOf("pages" to viewed,
                    "action" to "OpenIDETools.GoProjectStructure", "settingsUnchanged" to (beforeCore == afterCore),
                    "diagnostics" to graph.diagnosticReport.groups.size, "status" to graph.status.name))
            }
            if (configuredGit) {
                awaitProjectStartup(opened)
                val beforeDraft = edt { GoSettings.coreDraft(opened) }
                val runName = "R28 persisted run"
                val toolName = "R28 persisted tool"
                val canary = "R28_REOPEN_LOCAL_92"
                val toolCanary = "R28_H15_TASK_LOCAL_93"
                var savedToolId = ""
                val originalClient = edt { LspClientManager.getInstance(opened).getClients(GoLspIntegrationProvider::class.java).single() }
                edt {
                    check(FileEditorManager.getInstance(opened).selectedFiles.any {
                        it.path == target.resolve("main.go").toString().replace('\\', '/')
                    }) { "Sample editor disappeared before native save and close" }
                    val runs = RunManager.getInstance(opened)
                    runs.createConfiguration(toolName, factory(GoExecutionKind.TOOL)).also { setting ->
                        val cfg = setting.configuration as GoExecutionConfiguration
                        cfg.target = "version"; cfg.directory = ""; cfg.beforeRunTasks = emptyList()
                        cfg.captureIntent(cfg.local.copy(environment = mapOf("R28_TASK_ENV" to toolCanary)), resetMissingBinding = true)
                        runs.addConfiguration(setting); savedToolId = cfg.localId
                        check(savedToolId.isNotBlank())
                    }
                    runs.createConfiguration(runName, factory(GoExecutionKind.BUILD)).also { setting ->
                        val cfg = setting.configuration as GoExecutionConfiguration
                        cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "."; cfg.directory = target.toString(); cfg.arguments = "r28 reopen"
                        cfg.captureIntent(cfg.local.copy(environment = mapOf("R28_REOPEN_ENV" to canary)), resetMissingBinding = true)
                        cfg.beforeRunTasks = listOf(GoBeforeRunTask().apply { toolId = savedToolId; inheritParent = true; isEnabled = true })
                        runs.addConfiguration(setting); runs.selectedConfiguration = setting
                    }
                }
                // Let RunManager listeners, editor history and queued settings
                // publication finish before entering the native save-and-close.
                // No synthetic save, restore, or direct workspace.xml writes.
                awaitNonModal()
                robot.waitForIdle()
                check(!opened.isDisposed)
                fun storageEvidence(): Map<String, Any?> = runCatching {
                    val workspace = target.resolve(".idea/workspace.xml")
                    if (!Files.isRegularFile(workspace)) mapOf("exists" to false)
                    else {
                        val xml = Files.readString(workspace)
                        mapOf("exists" to true, "size" to Files.size(workspace),
                            "runName" to xml.contains(runName), "toolName" to xml.contains(toolName),
                            "sample" to xml.contains("main.go"), "runCanary" to xml.contains(canary),
                            "toolCanary" to xml.contains(toolCanary))
                    }
                }.getOrElse { mapOf("error" to it.javaClass.name) }
                fun retention(p: Project): Map<String, Boolean> {
                    val runs = RunManager.getInstance(p)
                    val cfg = runs.allSettings.singleOrNull { it.name == runName }?.configuration as? GoExecutionConfiguration
                    val tool = runs.allSettings.singleOrNull { it.name == toolName }?.configuration as? GoExecutionConfiguration
                    val task = cfg?.beforeRunTasks?.filterIsInstance<GoBeforeRunTask>()?.singleOrNull()
                    return mapOf("core" to (GoSettings.coreDraft(p) == beforeDraft),
                        "run" to (cfg != null && cfg.target == "." && cfg.directory == target.toString() && cfg.arguments == "r28 reopen"),
                        "runLocal" to (cfg != null && cfg.local.environment["R28_REOPEN_ENV"] == canary && !cfg.hasLocalBindingIssue()),
                        "tool" to (tool != null && tool.kind == GoExecutionKind.TOOL && tool.target == "version" && tool.localId == savedToolId),
                        "toolLocal" to (tool != null && tool.local.environment["R28_TASK_ENV"] == toolCanary && !tool.hasLocalBindingIssue()),
                        "task" to (cfg != null && task != null && task.toolId == savedToolId && task.inheritParent && task.isEnabled &&
                            GoBeforeRunTaskProvider().canExecuteTask(cfg, task)))
                }
                fun settingsRetained(p: Project) = retention(p).values.all { it }
                val liveRetention = edt { retention(opened) }
                check(liveRetention.values.all { it }) { "Run settings not published before native close: $liveRetention" }
                val storageBefore = storageEvidence()
                val closing = AtomicBoolean()
                val recording = watchGoRecording(opened) { closing.set(true) }
                try {
                    edt { check(manager.closeAndDispose(opened)) }
                    check(closing.get()) { "Go recording missed project close" }
                } finally { recording.disconnect() }
                check(opened.isDisposed && edt { manager.openProjects.toSet() == knownProjects })
                val storageAfter = storageEvidence()
                writeJson(traces.resolve("$activeCase-close-storage.json"), mapOf("runId" to runId,
                    "liveRetention" to liveRetention, "before" to storageBefore, "after" to storageAfter))
                fun reopen(): Project {
                    // Use the ordinary existing-project loader; do not re-import or open a file from the test.
                    val result = kotlinx.coroutines.runBlocking {
                        com.intellij.openapi.project.ex.ProjectManagerEx.getInstanceEx().openProjectAsync(target,
                            com.intellij.ide.impl.OpenProjectTask { forceOpenInNewFrame = true; runConfigurators = false })
                    }
                    return requireNotNull(result).also { check(edt { created() === it && it !== opened && isDedicatedGoProject(it) }) }
                }
                fun settled(p: Project): Boolean {
                    val sync = p.getService(GoLibrarySynchronizer::class.java)
                    return !sync.packageRefreshPending() && sync.packagesCurrent() && sync.snapshot.status == GoResolutionStatus.RESOLVED &&
                        sync.snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT
                }
                val withTabs = reopen()
                try {
                    await("reopened configured project with restored editor and native session", 180) { edt {
                        val editors = FileEditorManager.getInstance(withTabs)
                        val client = LspClientManager.getInstance(withTabs).getClients(GoLspIntegrationProvider::class.java).singleOrNull()
                        settled(withTabs) && settingsRetained(withTabs) && editors.selectedFiles.any { it.path == target.resolve("main.go").toString().replace('\\', '/') } &&
                            client != null && client !== originalClient && client.initializeResult != null && withTabs.getService(GoLifecycleCoordinator::class.java).isReconciled(client)
                    } }
                } catch (failure: Throwable) {
                    // Diagnose the actual reopened project before finally closes it.
                    runCatching {
                        val evidence = edt {
                            val editors = FileEditorManager.getInstance(withTabs)
                            val clients = LspClientManager.getInstance(withTabs).getClients(GoLspIntegrationProvider::class.java)
                            val client = clients.singleOrNull()
                            mapOf("initialized" to withTabs.isInitialized,
                                "startupPassed" to com.intellij.openapi.startup.StartupManager.getInstance(withTabs).postStartupActivityPassed(),
                                "dumb" to com.intellij.openapi.project.DumbService.isDumb(withTabs),
                                "settled" to settled(withTabs), "settingsRetained" to settingsRetained(withTabs),
                                "retention" to retention(withTabs), "storageAfterClose" to storageAfter,
                                "openFiles" to editors.openFiles.map { it.name }, "selectedFiles" to editors.selectedFiles.map { it.name },
                                "clientCount" to clients.size, "newClient" to (client != null && client !== originalClient),
                                "clientInitialized" to (client?.initializeResult != null), "reconciled" to (client != null &&
                                    withTabs.getService(GoLifecycleCoordinator::class.java).isReconciled(client)))
                        }
                        writeJson(traces.resolve("$activeCase-reopen-failure.json"), mapOf("runId" to runId, "state" to evidence))
                    }.exceptionOrNull()?.let(failure::addSuppressed)
                    runCatching {
                        val bounds = edt { requireNotNull(com.intellij.openapi.wm.WindowManager.getInstance().getFrame(withTabs)).let { Rectangle(it.locationOnScreen, it.size) } }
                        screenshot("$activeCase-reopened-project-failure", bounds)
                    }.exceptionOrNull()?.let(failure::addSuppressed)
                    throw failure
                }
                awaitProjectStartup(withTabs)
                val tabs = edt { FileEditorManager.getInstance(withTabs).openFiles.map { it.name }.sorted() }
                val taskRetainedWithTabs = edt { settingsRetained(withTabs) }
                check(tabs == listOf("main.go") && taskRetainedWithTabs)
                screenshot("$activeCase-reopened-tabs", null)
                edt {
                    val editors = FileEditorManager.getInstance(withTabs)
                    editors.openFiles.forEach { editors.closeFile(it) }
                    check(editors.openFiles.isEmpty())
                }
                awaitNonModal()
                robot.waitForIdle()
                edt { check(manager.closeAndDispose(withTabs)) }
                check(withTabs.isDisposed)
                val withoutTabs = reopen()
                awaitProjectStartup(withoutTabs)
                await("reopened configured project without restored editor demand", 180) { edt {
                    settled(withoutTabs) && settingsRetained(withoutTabs) && FileEditorManager.getInstance(withoutTabs).openFiles.isEmpty()
                } }
                // No invented open event. Observe the no-demand state through the existing startup/debounce window.
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                do {
                    check(edt { FileEditorManager.getInstance(withoutTabs).openFiles.isEmpty() && LspClientManager.getInstance(withoutTabs).getClients(GoLspIntegrationProvider::class.java).isEmpty() })
                    Thread.sleep(100)
                } while (System.nanoTime() < until)
                screenshot("$activeCase-reopened-empty", null)
                proof = requireNotNull(proof) + mapOf("reopen" to mapOf("tabs" to tabs, "noTabs" to edt { FileEditorManager.getInstance(withoutTabs).openFiles.map { it.name } },
                    "noDemandClients" to edt { LspClientManager.getInstance(withoutTabs).getClients(GoLspIntegrationProvider::class.java).size },
                    "firstDisposed" to opened.isDisposed, "secondDisposed" to withTabs.isDisposed,
                    "persistedRun" to edt { settingsRetained(withoutTabs) }, "graph" to withoutTabs.getService(GoLibrarySynchronizer::class.java).snapshot.status.name,
                    "persistedTaskWithTabs" to taskRetainedWithTabs, "persistedTaskWithoutTabs" to edt { settingsRetained(withoutTabs) }))
            }
        } finally {
            editorFixtureRestorationFailed = true
            // Recover only known fixture additions. Never close the original project.
            edt {
                settings.confirmOpenNewProject = priorMode
                created()?.let { check(manager.closeAndDispose(it)) { "Cannot close the wizard-created fixture" } }
                check(!project.isDisposed && manager.openProjects.toSet() == knownProjects) { "Wizard leaked a project or closed the original fixture" }
                com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                    if (rootManager.projectSdk != priorSdk) rootManager.projectSdk = priorSdk
                    table.allJdks.filter { it !in knownSdks }.forEach { table.removeJdk(it) }
                }
            }
            awaitNonModal()
            check(GoSettings.coreDraft(project) == priorDraft && edt { table.allJdks.toSet() == knownSdks })
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-project.json"), requireNotNull(proof) + mapOf("runId" to runId,
            "openProjectsAfterClose" to edt { manager.openProjects.size }, "baselineOpenProjects" to knownProjects.size,
            "registeredSdksAfterClose" to edt { table.allJdks.size }, "baselineRegisteredSdks" to knownSdks.size,
            "filesAfterClose" to publishedFiles()))
    }

    /** Independent populated view fixture; never substitute rows in the real project snapshot. */
    private fun observationFixture() {
        val view = edt { GoObservationTable("Module", "Context", details = true) }
        try {
            val parts = edt { GoAcceptanceGeometry.descendants(view).toList() }
            val table = parts.filterIsInstance<JTable>().single()
            val filter = parts.filterIsInstance<JTextField>().single { it.accessibleContext.accessibleName == "Filter observations" }
            val detail = parts.filterIsInstance<JTextArea>().single { it.accessibleContext.accessibleName == "Selected observation details" }
            for (size in listOf(1, 100, 101, 250)) {
                val rows = (0 until size).map { i -> GoObservationRow(listOf("example.invalid/module-${i.toString().padStart(3, '0')}", "fixture"),
                    detail = "Details for $i", identity = GoObservationKey("fixture", root, listOf(i)), rawPaths = mapOf(1 to "raw-$i")) }
                val target = rows.last()
                edt { filter.text = ""; view.replace(rows, preserve = false) }
                await("all $size observation rows", 10) { edt { table.rowCount == size } }
                edt { filter.text = target.cells[0] }
                await("filtered row", 10) { edt { table.rowCount == 1 && table.getValueAt(0, 0) == target.cells[0] } }
                edt { table.changeSelection(0, 1, false, false); check(detail.text.contains(target.detail));
                    view.replace(rows.reversed().map { if (it.identity == target.identity) it.copy(detail = "Refreshed ${it.detail}") else it }) }
                await("selection retained across refresh", 10) { edt { table.rowCount == 1 && table.selectedRow == 0 && view.selectedIdentity() == target.identity && detail.text.contains("Refreshed ${target.detail}") } }
                edt { table.changeSelection(0, 1, false, false)
                    table.actionMap.get("go.copyObservation").actionPerformed(java.awt.event.ActionEvent(table, 0, "copy")) }
                await("copy original observation path", 5) { edt {
                    com.intellij.openapi.ide.CopyPasteManager.getInstance()
                        .getContents<String>(java.awt.datatransfer.DataFlavor.stringFlavor) == "raw-${size - 1}"
                } }
                edt { filter.text = "" }
                await("restored unfiltered selection", 10) { edt { table.rowCount == size && table.selectedRow >= 0 && table.getValueAt(table.selectedRow, 0) == target.cells[0] } }
            }
            // Negative control: old rows may still be visible while the next source is
            // pending, but filtering them must not announce a fresh publication.
            val published = java.util.concurrent.atomic.AtomicInteger()
            val delayed = GoObservationRow(listOf("new-source", "fixture"), identity = GoObservationKey("fixture", root, listOf("new")))
            edt {
                view.onPublished { published.incrementAndGet() }
                view.beginObservationUpdate()
                filter.text = "module-249"
            }
            await("filtered stale rows while source pending", 10) { edt { table.rowCount == 1 && table.getValueAt(0, 0) == "example.invalid/module-249" } }
            check(published.get() == 0) { "Stale filtered rows announced a fresh observation" }
            edt { filter.text = "new-source"; view.replace(listOf(delayed)); view.observationState("") }
            await("fresh delayed observation", 10) { edt { published.get() > 0 && table.rowCount == 1 && table.getValueAt(0, 0) == "new-source" } }
        } finally { edt { view.dispose() } }
    }

    private fun applyCancel() {
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val configuration = edt { GoProjectConfigurable(project) }
        val initial = GoSettings.autoLibraries(project)
        withSettings(configuration, "GoTools.ProjectStructure", { dialog -> navigation(dialog, pages) != null }) { dialog ->
            edt { requireNotNull(navigation(dialog, pages)).selectedIndex = pages.indexOf("Dependencies") }
            val checkbox = edt { find<JCheckBox>(dialog) { it.text == "Automatic dependency refresh" }.single() }
            fun trace(stage: String) {
                writeJson(traces.resolve("$activeCase-$stage.json"), edt {
                    mapOf("checked" to checkbox.isSelected, "draftModified" to configuration.isModified(),
                        "saved" to GoSettings.autoLibraries(project), "applyEnabled" to
                            find<AbstractButton>(dialog) { it.text?.replace("&", "")?.trim() == "Apply" }.singleOrNull()?.isEnabled)
                })
            }
            fun publish(expected: Boolean) {
                // Native settings modification tracking observes real input events;
                // do not simulate Apply by directly invoking Configurable.apply().
                click(checkbox)
                try {
                    await("changed auto-sync draft", 10) { edt { checkbox.isSelected == expected && configuration.isModified() } }
                    check(GoSettings.autoLibraries(project) != expected) { "Draft was published before Apply" }
                    await("enabled Apply button", 10) { edt {
                        find<AbstractButton>(dialog) { it.text?.replace("&", "")?.trim() == "Apply" && it.isEnabled }.size == 1
                    } }
                    click(edt { find<AbstractButton>(dialog) { it.text?.replace("&", "")?.trim() == "Apply" && it.isEnabled }.single() })
                    await("persisted auto-sync setting", 30) { GoSettings.autoLibraries(project) == expected && edt { !configuration.isModified() } }
                } finally { trace("apply-$expected") }
            }
            publish(!initial)
            capture("$activeCase-applied", (dialog as? JDialog)?.contentPane ?: dialog, false)
            publish(initial)
            click(checkbox)
            await("uncommitted Cancel draft", 10) { edt { configuration.isModified() && checkbox.isSelected != initial } }
            trace("before-cancel")
            // Cancel closes the dialog without publishing this last edit.
        }
        check(GoSettings.autoLibraries(project) == initial) { "Cancel published an uncommitted draft" }
    }

    /** Apply build-only settings, then a multi-page resolution+build change, and
     * verify native Cancel/reopen/restore. Never call Configurable.apply directly. */
    private fun projectMultiPageApply() {
        openGoSource()
        awaitEditorSession()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val manager = LspClientManager.getInstance(project)
        val lifecycle = project.getService(GoLifecycleCoordinator::class.java)
        val baseline = edt { GoSettings.coreDraft(project) }
        check(baseline.local.buildFlags == null && baseline.local.dependencyMode == null &&
            edt { GoSettings.projectConfiguration(project).dependencyMode == GoDependencyMode.AUTO }) { "Unexpected acceptance fixture defaults" }
        val firstFlags = listOf("-ldflags=-s", "-v")
        val secondFlags = listOf("-ldflags=-w")
        val first = baseline.copy(local = baseline.local.copy(buildFlags = firstFlags))
        val second = baseline.copy(local = baseline.local.copy(buildFlags = secondFlags, dependencyMode = GoDependencyMode.MOD))
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val transitions = mutableListOf<String>()
        val rootEvents = java.util.concurrent.atomic.AtomicInteger()
        val connection = project.messageBus.connect()
        var unsubscribe: (() -> Unit)? = null
        val proof = linkedMapOf<String, Any?>()
        fun select(dialog: Dialog, page: String) = ui {
            requireNotNull(navigation(dialog, pages)).selectedIndex = pages.indexOf(page)
            dialog.validate()
        }
        fun flags(dialog: Dialog, wanted: List<String>?) {
            select(dialog, "Build")
            val box = ui { find<JCheckBox>(dialog) { it.text == "Override build-only flags" }.single() }
            if (ui { box.isSelected } != (wanted != null)) click(box)
            await("build-only override draft", 10) { ui { box.isSelected == (wanted != null) } }
            if (wanted != null) {
                val area = ui { find<JTextArea>(dialog) { it.accessibleContext.accessibleName == "Build-only flags (one argument per line)" }.single() }
                // The native dialog observes user activity independently of the
                // Configurable's draft. Do not rely on setText to wake Apply.
                ui { GoAcceptanceGeometry.reveal(area); area.requestFocusInWindow() }
                await("active build flags input", 10) { ui {
                    dialog.isActive && !settingsLoading(dialog) && area.isFocusOwner && area.isEditable &&
                        GoAcceptanceGeometry.hitTarget(dialog, area)
                } }
                val expected = wanted.joinToString("\n")
                fun stroke(code: Int) {
                    try { robot.keyPress(code) } finally { robot.keyRelease(code) }
                }
                try {
                    robot.keyPress(java.awt.event.KeyEvent.VK_CONTROL)
                    stroke(java.awt.event.KeyEvent.VK_A)
                } finally { robot.keyRelease(java.awt.event.KeyEvent.VK_CONTROL) }
                // All flags in this fixture are lower-case ASCII; no dependence
                // on clipboard state or synthesized Document mutations.
                for (ch in expected) {
                    val code = when (ch) {
                        '\n' -> java.awt.event.KeyEvent.VK_ENTER
                        '-' -> java.awt.event.KeyEvent.VK_MINUS
                        '=' -> java.awt.event.KeyEvent.VK_EQUALS
                        in 'a'..'z' -> java.awt.event.KeyEvent.VK_A + (ch - 'a')
                        else -> error("Unsupported build fixture input: $ch")
                    }
                    check(ui { dialog.isActive && area.isFocusOwner }) { "Build input lost focus" }
                    stroke(code)
                }
                robot.waitForIdle()
                await("physical build flags input matches exact draft", 10) { ui { area.text == expected } }
            }
        }
        fun mode(dialog: Dialog, wanted: String) {
            select(dialog, "Dependencies")
            ui {
                val label = find<JLabel>(dialog) { it.text?.trim()?.removeSuffix(":") == "Local dependency mode" }.single()
                val combo = label.labelFor as JComboBox<*>
                check(combo.isShowing)
                combo.selectedItem = wanted
                check(combo.selectedItem == wanted) { "Dependency mode draft was not selected" }
            }
        }
        fun verifyFlags(dialog: Dialog, wanted: List<String>?) {
            select(dialog, "Build")
            check(ui {
                val box = find<JCheckBox>(dialog) { it.text == "Override build-only flags" }.single()
                box.isSelected == (wanted != null) && (wanted == null || find<JTextArea>(dialog) {
                    it.accessibleContext.accessibleName == "Build-only flags (one argument per line)"
                }.single().text == wanted.joinToString("\n"))
            }) { "Reopened Build page did not reflect the committed draft" }
        }
        fun apply(dialog: Dialog, config: GoProjectConfigurable, from: GoProjectCoreDraft, to: GoProjectCoreDraft) {
            val phase = if (from == baseline) "build-only" else "combined"
            val button = dialogButton(dialog, "Apply")
            fun diagnostic() = ui {
                mapOf("runId" to runId, "phase" to phase, "modified" to config.isModified(),
                    "buttonEnabled" to button.isEnabled, "buttonShowing" to button.isShowing,
                    "active" to dialog.isActive, "loading" to settingsLoading(dialog),
                    "focus" to java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner?.javaClass?.name,
                    "savedUnchanged" to (GoSettings.coreDraft(project) == from),
                    "savedExpected" to (GoSettings.coreDraft(project) == to))
            }
            try {
                await("changed multi-page draft", 10) { edt { config.isModified() } }
                check(edt { GoSettings.coreDraft(project) == from }) { "Draft leaked before native Apply" }
                await("native Apply available", 10) { ui {
                    dialog.isActive && !settingsLoading(dialog) && button.isEnabled &&
                        GoAcceptanceGeometry.hitTarget(dialog, button)
                } }
                writeJson(traces.resolve("$activeCase-$phase-before-apply.json"), diagnostic())
                click(button)
                await("native Apply published exact combined draft", 30) { edt { GoSettings.coreDraft(project) == to && !config.isModified() } }
            } finally {
                writeJson(traces.resolve("$activeCase-$phase-after-apply.json"), diagnostic())
            }
        }
        try {
            connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
                override fun rootsChanged(event: ModuleRootEvent) { rootEvents.incrementAndGet() }
            })
            val client = edt { manager.getClients(GoLspIntegrationProvider::class.java).single() }
            val graph = edt { sync.snapshot }
            edt { unsubscribe = sync.observe { transitions.add(it.status.name) }; transitions.clear() }
            val config = edt { GoProjectConfigurable(project) }
            withSettings(config, "GoTools.ProjectStructure", { navigation(it, pages) != null }) { dialog ->
                flags(dialog, firstFlags)
                apply(dialog, config, baseline, first)
                screenshot("$activeCase-build-only", null)
            }
            val reopened = edt { GoProjectConfigurable(project) }
            withSettings(reopened, "GoTools.ProjectStructure", { navigation(it, pages) != null }) { dialog ->
                verifyFlags(dialog, firstFlags)
                proof["buildOnly"] = edt {
                    val same = manager.getClients(GoLspIntegrationProvider::class.java).singleOrNull() === client
                    check(sync.snapshot === graph && !sync.packageRefreshPending() && sync.packagesCurrent() &&
                        same && lifecycle.isReconciled(client) && rootEvents.get() == 0 && transitions.isEmpty()) { "Build-only Apply triggered graph/client/root work" }
                    mapOf("flags" to GoSettings.coreDraft(project).local.buildFlags, "sameGraph" to (sync.snapshot === graph),
                        "sameClient" to same, "rootEvents" to rootEvents.get(), "transitions" to transitions.toList())
                }
                mode(dialog, "Mod")
                flags(dialog, secondFlags)
                edt { transitions.clear() }
                apply(dialog, reopened, first, second)
                await("multi-page Apply actually reconciled package graph", 180) { edt {
                    "RESOLVING" in transitions && !sync.packageRefreshPending() && sync.packagesCurrent() &&
                        sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT
                } }
                proof["combined"] = edt {
                    val saved = GoSettings.coreDraft(project)
                    mapOf("flags" to saved.local.buildFlags, "mode" to saved.local.dependencyMode?.name,
                        "transitions" to transitions.toList(), "projection" to sync.snapshot.nativeProjection.name,
                        "graph" to sync.snapshot.status.name, "effectiveFlags" to GoSettings.projectConfiguration(project).packageFlags)
                }
                screenshot("$activeCase-combined", null)
                mode(dialog, "Inherit")
                flags(dialog, null)
                await("uncommitted second draft", 10) { edt { reopened.isModified() && GoSettings.coreDraft(project) == second } }
                screenshot("$activeCase-cancel", null)
            }
            check(edt { GoSettings.coreDraft(project) == second }) { "Cancel published a multi-page draft" }
            proof["afterCancel"] = edt { val saved = GoSettings.coreDraft(project); mapOf("flags" to saved.local.buildFlags, "mode" to saved.local.dependencyMode?.name) }
            val restore = edt { GoProjectConfigurable(project) }
            withSettings(restore, "GoTools.ProjectStructure", { navigation(it, pages) != null }, accept = true) { dialog ->
                verifyFlags(dialog, secondFlags)
                mode(dialog, "Inherit")
                flags(dialog, null)
                await("restoration draft modified", 10) { edt { restore.isModified() && GoSettings.coreDraft(project) == second } }
            }
            awaitEditorSession()
            check(edt { GoSettings.coreDraft(project) == baseline }) { "Native OK did not restore original project configuration" }
            proof["restored"] = edt { val saved = GoSettings.coreDraft(project); mapOf("flagsInherited" to (saved.local.buildFlags == null),
                "modeInherited" to (saved.local.dependencyMode == null), "graph" to sync.snapshot.status.name, "projection" to sync.snapshot.nativeProjection.name) }
            screenshot("$activeCase-restored", null)
            writeJson(traces.resolve("$activeCase-project.json"), proof + mapOf("runId" to runId))
        } catch (failure: Throwable) {
            runCatching { screenshot("$activeCase-before-cleanup-failure", null) }
            runCatching { writeJson(traces.resolve("$activeCase-partial.json"), proof + mapOf("runId" to runId, "transitions" to edt { transitions.toList() })) }
            throw failure
        } finally {
            editorFixtureRestorationFailed = true
            edt {
                unsubscribe?.invoke()
                val saved = GoSettings.coreDraft(project)
                if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved)
            }
            connection.disconnect()
            check(edt { GoSettings.coreDraft(project) == baseline })
            awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
    }

    /** Real installations provisioned by CI. Native SDK registration is fixture
     * setup; switching and protected removal are exercised in the actual Settings UI. */
    private fun sdkRegistrySwitch() {
        val primary = requireNotNull(GoToolchain.configuredHome(GoSettings.projectConfiguration(project))).toRealPath()
        val secondary = Path.of(requireNotNull(System.getenv("GO_ACCEPTANCE_SECONDARY_HOME")) {
            "CI must provision the second installed Go SDK"
        }).toRealPath()
        val homes = listOf(primary, secondary)
        val versions = listOf("go1.27.5", "go1.26.0")
        val launchers = homes.map { it.resolve("bin/go${GoHost.current().executableSuffix}").toString() }
        check(primary != secondary && homes.zip(versions).all { (home, version) ->
            Files.isExecutable(home.resolve("bin/go${GoHost.current().executableSuffix}")) &&
                Files.readAllLines(home.resolve("VERSION")).firstOrNull() == version
        }) { "Expected distinct real CI Go installations: $versions" }
        val table = com.intellij.openapi.projectRoots.ProjectJdkTable.getInstance(project)
        val type = com.intellij.openapi.projectRoots.SdkType.findInstance(GoSdkType::class.java)
        val baseline = GoSettings.coreDraft(project)
        val registrations = edt { table.allJdks.toSet() }
        val created = mutableListOf<com.intellij.openapi.projectRoots.Sdk>()
        val sdks = mutableListOf<com.intellij.openapi.projectRoots.Sdk>()
        val base = root.resolve("project").toRealPath()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val phases = mutableListOf<Map<String, Any?>>()
        val guards = linkedMapOf<String, Boolean>()
        fun observe(index: Int, phase: String) {
            await("$phase native SDK and current effective toolchain", 180) { edt {
                val contexts = sync.snapshot.currentContexts.filter { base in it.members }
                val sdk = com.intellij.openapi.roots.ProjectRootManager.getInstance(project).projectSdk
                val modules = com.intellij.openapi.module.ModuleManager.getInstance(project).modules
                GoSettings.coreDraft(project).selection == launchers[index] && sdk == sdks[index] && modules.isNotEmpty() &&
                    modules.all { com.intellij.openapi.roots.ModuleRootManager.getInstance(it).let { model -> model.isSdkInherited && model.sdk == sdk } } &&
                    sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    sync.packagesCurrent() && contexts.isNotEmpty() && contexts.all { c ->
                        c.toolchain?.let { it.root == homes[index] && it.version == versions[index] } == true
                    }
            } }
            awaitEditorSession()
            val row = edt {
                val sdk = requireNotNull(com.intellij.openapi.roots.ProjectRootManager.getInstance(project).projectSdk)
                val contexts = sync.snapshot.currentContexts.filter { base in it.members }
                val effective = requireNotNull(contexts.first().toolchain)
                val clients = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                check(contexts.all { it.toolchain == effective } && clients.single().initializeResult != null &&
                    project.getService(GoLifecycleCoordinator::class.java).isReconciled(clients.single()))
                mapOf("phase" to phase, "selection" to GoSettings.coreDraft(project).selection,
                    "nativeHome" to sdk.homePath, "nativeVersion" to sdk.versionString,
                    "effectiveHome" to effective.root.toString(), "effectiveVersion" to effective.version,
                    "clients" to clients.size, "modules" to com.intellij.openapi.module.ModuleManager.getInstance(project).modules.size)
            }
            phases.add(row)
            screenshot("$activeCase-$phase", null)
        }
        fun settings(commit: Boolean, label: String, confirmRemoval: Boolean = false, action: (Dialog, JList<*>) -> Unit) {
            val configuration = edt { GoProjectConfigurable(project) }
            val before = visibleWindows()
            withSettings(configuration, "GoTools.ProjectStructure", { navigation(it, pages) != null },
                accept = commit, afterAcceptClick = {
                    if (confirmRemoval) {
                        val confirmation = awaitDialog("Remove Go SDKs", before)
                        click(dialogButton(confirmation, "Yes"))
                    }
                }) { dialog ->
                edt { requireNotNull(navigation(dialog, pages)).setSelectedValue("SDKs", true) }
                val list = edt { find<JList<*>>(dialog) { it.accessibleContext.accessibleName == "Registered Go SDKs" }.single() }
                action(dialog, list)
                check(captureTabs("$activeCase-$label", dialog).isEmpty())
                screenshot("$activeCase-$label", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
            }
        }
        var selectionAttempt = 0
        fun select(list: JList<*>, index: Int) {
            val attempt = ++selectionAttempt
            val prefix = "${sdks[index].name} — "
            val dialog = ui { requireNotNull(SwingUtilities.getWindowAncestor(list) as? Dialog) }
            fun row(): Int? = (0 until list.model.size).filter {
                list.model.getElementAt(it).toString().startsWith(prefix)
            }.singleOrNull()
            fun target(): Pair<Int, java.awt.Point>? {
                if (!dialog.isActive || settingsLoading(dialog) || !list.isShowing || !list.isEnabled) return null
                val r = row() ?: return null
                val cell = list.getCellBounds(r, r)?.intersection(list.visibleRect) ?: return null
                if (cell.isEmpty) return null
                val local = java.awt.Point(cell.x + cell.width / 2, cell.y + cell.height / 2)
                if (list.locationToIndex(local) != r || !GoAcceptanceGeometry.hitTarget(dialog, list, local)) return null
                return r to SwingUtilities.convertPoint(list, local, dialog).let {
                    java.awt.Point(dialog.locationOnScreen.x + it.x, dialog.locationOnScreen.y + it.y)
                }
            }
            val pressed = mutableListOf<Int>()
            val released = mutableListOf<Int>()
            val selections = mutableListOf<List<Int>>()
            val mouseEvents = mutableListOf<Map<String, Any?>>()
            fun recordMouse(phase: String, e: java.awt.event.MouseEvent, rows: MutableList<Int>) {
                if (e.button != java.awt.event.MouseEvent.BUTTON1) return
                val hit = list.locationToIndex(e.point)
                rows.add(hit)
                mouseEvents.add(mapOf("phase" to phase, "row" to hit,
                    "local" to listOf(e.x, e.y), "screen" to listOf(e.xOnScreen, e.yOnScreen),
                    "origin" to list.takeIf { it.isShowing }?.locationOnScreen?.let { listOf(it.x, it.y) },
                    "targetBounds" to row()?.let { list.getCellBounds(it, it) }?.let { listOf(it.x, it.y, it.width, it.height) },
                    "viewports" to generateSequence(list.parent) { it.parent }.filterIsInstance<JViewport>().map {
                        listOf(it.viewPosition.x, it.viewPosition.y)
                    }.toList()))
            }
            val listener = object : java.awt.event.MouseAdapter() {
                override fun mousePressed(e: java.awt.event.MouseEvent) = recordMouse("press", e, pressed)
                override fun mouseReleased(e: java.awt.event.MouseEvent) = recordMouse("release", e, released)
            }
            val selectionListener = javax.swing.event.ListSelectionListener { selections.add(list.selectedIndices.toList()) }
            ui { list.addMouseListener(listener); list.addListSelectionListener(selectionListener) }
            var aimed: Pair<Int, java.awt.Point>? = null
            try {
                awaitUnobstructed(list, "SDK registry row")
                // Native Settings can still be laying out or covered after page selection.
                // Resolve the row by identity, not a stale model index or list-center hit.
                await("visible unobstructed SDK row", 10) {
                    ui {
                        row()?.let { r ->
                            list.ensureIndexIsVisible(r)
                            list.getCellBounds(r, r)?.let { GoAcceptanceGeometry.reveal(list, it) }
                        }
                    }
                    robot.waitForIdle()
                    val candidate = ui { target() } ?: return@await false
                    robot.mouseMove(candidate.second.x, candidate.second.y)
                    robot.waitForIdle()
                    val stable = ui { target() == candidate && java.awt.MouseInfo.getPointerInfo()?.location == candidate.second }
                    if (stable) aimed = candidate
                    stable
                }
                val expected = requireNotNull(aimed).first
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                robot.waitForIdle()
                check(ui { pressed == listOf(expected) && released == listOf(expected) }) {
                    "Physical SDK row click did not reach the intended row"
                }
                await("physical SDK row selected", 10) { ui {
                    val current = row()
                    current != null && list.selectedIndices.contentEquals(intArrayOf(current))
                } }
            } finally {
                val evidence = ui {
                    list.removeMouseListener(listener); list.removeListSelectionListener(selectionListener)
                    mapOf("runId" to runId, "attempt" to attempt, "sdkIndex" to index,
                        "aimedRow" to aimed?.first, "pressedRows" to pressed.toList(), "releasedRows" to released.toList(),
                        "aimedScreen" to aimed?.second?.let { listOf(it.x, it.y) }, "mouseEvents" to mouseEvents.toList(),
                        "selectionEvents" to selections.toList(), "selectedRows" to list.selectedIndices.toList(),
                        "currentRow" to row(), "dialogActive" to dialog.isActive, "loading" to settingsLoading(dialog),
                        "visibleRect" to list.visibleRect.let { listOf(it.x, it.y, it.width, it.height) },
                        "cellBounds" to row()?.let { list.getCellBounds(it, it) }?.let { listOf(it.x, it.y, it.width, it.height) },
                        "viewports" to generateSequence(list.parent) { it.parent }.filterIsInstance<JViewport>().map {
                            listOf(it.viewPosition.x, it.viewPosition.y, it.extentSize.width, it.extentSize.height)
                        }.toList())
                }
                writeJson(traces.resolve("$activeCase-row-$attempt-click.json"), evidence)
            }
        }
        fun removeControl(dialog: Dialog) = ui { find<JComponent>(dialog) {
            it.accessibleContext?.accessibleName == "Remove selected Go SDKs"
        }.single() }
        fun use(dialog: Dialog, list: JList<*>, index: Int) {
            select(list, index)
            val button = edt { find<JButton>(dialog) { it.text == "Use selected" }.single() }
            if (GoSettings.coreDraft(project).selection != launchers[index]) {
                await("selectable SDK draft", 15) { ui { button.isEnabled } }
                click(button)
            }
        }
        fun assertProtectedSelection(dialog: Dialog, list: JList<*>, index: Int, label: String) {
            val remove = removeControl(dialog)
            val prefix = "${sdks[index].name} — "
            // Assert the actual selected SDK as well as the guard. Use selected
            // must not change the row that was already physically selected.
            fun selectedAndProtected() = list.selectedValuesList.singleOrNull()?.toString()?.startsWith(prefix) == true && !remove.isEnabled
            await("reference-protected SDK $label", 15) { ui { selectedAndProtected() } }
            guards[label] = ui { selectedAndProtected() }
            check(guards.getValue(label))
        }
        fun protected(dialog: Dialog, list: JList<*>, index: Int, label: String) {
            select(list, index)
            assertProtectedSelection(dialog, list, index, label)
        }
        fun removeSecondary(dialog: Dialog, list: JList<*>) {
            select(list, 1)
            val remove = removeControl(dialog)
            try {
                await("unused SDK removable", 15) { ui { remove.isEnabled } }
            } finally {
                writeJson(traces.resolve("$activeCase-removal-diagnostic.json"), edt {
                    val registry = find<GoSdkRegistryEditor>(dialog) { true }.single()
                    mapOf("runId" to runId, "enabled" to remove.isEnabled,
                        "blockers" to registry.removalBlockers(), "rowSelected" to (list.selectedValuesList.size == 1),
                        "nativePrimary" to (com.intellij.openapi.roots.ProjectRootManager.getInstance(project).projectSdk == sdks[0]),
                        "savedPrimary" to (GoSettings.coreDraft(project).selection == launchers[0]))
                })
            }
            clickComponent(remove)
            await("secondary removed from draft only", 15) { edt {
                (0 until list.model.size).none { list.model.getElementAt(it).toString().startsWith("${sdks[1].name} — ") } &&
                    sdks[1] in table.allJdks
            } }
        }
        var afterRemoval = false
        var editorOpened = false
        try {
            edt {
                com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                    for ((i, home) in homes.withIndex()) {
                        val existing = table.allJdks.singleOrNull { it.sdkType is GoSdkType && it.homePath == home.toString() }
                        check(i == 0 || existing == null) { "Secondary SDK must be owned by this disposable fixture" }
                        sdks.add(existing ?: table.createSdk("R28 SDK ${versions[i]}", type).apply {
                            sdkModificator.apply { homePath = home.toString(); versionString = versions[i]; commitChanges() }
                            table.addJdk(this); created.add(this)
                        })
                    }
                }
            }
            openGoSource()
            editorOpened = true
            settings(true, "select-primary") { dialog, list ->
                use(dialog, list, 0)
                check(GoSettings.coreDraft(project) == baseline) { "SDK draft leaked before OK" }
            }
            observe(0, "primary")
            settings(false, "cancel-switch") { dialog, list ->
                protected(dialog, list, 0, "activePrimary")
                use(dialog, list, 1)
                // The preceding use() has already physically selected this row.
                // Verify its selection survived the button action, not a second click.
                assertProtectedSelection(dialog, list, 1, "draftSecondary")
                protected(dialog, list, 0, "stillReferencedPrimary")
            }
            guards["switchCancelled"] = GoSettings.coreDraft(project).selection == launchers[0]
            check(guards.getValue("switchCancelled"))
            settings(true, "select-secondary") { dialog, list ->
                use(dialog, list, 1)
                check(GoSettings.coreDraft(project).selection == launchers[0])
            }
            observe(1, "secondary")
            settings(true, "return-primary") { dialog, list ->
                protected(dialog, list, 1, "activeSecondary")
                use(dialog, list, 0)
            }
            observe(0, "restored-primary")
            settings(false, "cancel-removal") { dialog, list -> removeSecondary(dialog, list) }
            guards["removalCancelled"] = edt { sdks[1] in table.allJdks }
            check(guards.getValue("removalCancelled"))
            settings(true, "remove-secondary", confirmRemoval = true) { dialog, list -> removeSecondary(dialog, list) }
            await("unused SDK registration actually removed", 30) { edt { sdks[1] !in table.allJdks && sdks[0] in table.allJdks } }
            afterRemoval = Files.isExecutable(Path.of(launchers[1])) && Files.isRegularFile(secondary.resolve("VERSION"))
            check(afterRemoval) { "SDK removal deleted installed files" }
        } finally {
            try {
                try {
                    edt {
                        val saved = GoSettings.coreDraft(project)
                        if (saved != baseline) GoSettings.applyProjectCore(project, baseline, saved)
                    }
                    if (editorOpened) awaitEditorSession()
                } finally {
                    edt {
                        com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                            created.filter { it in table.allJdks }.forEach(table::removeJdk)
                        }
                        refreshGoSdk(project, restart = false, registryOnly = true)
                    }
                }
                check(edt { table.allJdks.toSet() == registrations && GoSettings.coreDraft(project) == baseline })
                if (editorOpened) awaitEditorSession()
            } catch (e: Throwable) { editorFixtureRestorationFailed = true; throw e }
        }
        writeJson(traces.resolve("$activeCase-sdk.json"), mapOf("runId" to runId, "homes" to homes.map(Path::toString),
            "versions" to versions, "launchers" to launchers, "phases" to phases, "guards" to guards,
            "removedFilesPreserved" to afterRemoval, "registryRestored" to edt { table.allJdks.toSet() == registrations }))
    }

    /** Physical editor gutter hit, followed by a real native action menu hit.
     * Renderer inspection alone is deliberately not sufficient for acceptance. */
    private fun clickRunGutter(file: com.intellij.openapi.vfs.VirtualFile, declaration: String, title: String,
                               label: String, expectedIcon: Icon? = null, launch: Boolean = true) {
        edt { OpenFileDescriptor(project, file).navigate(true) }
        await("$label selected editor", 30) { edt {
            FileEditorManager.getInstance(project).selectedTextEditor?.let { FileDocumentManager.getInstance().getFile(it.document) == file } == true
        } }
        val selected = edt {
            requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor).also { editor ->
                check(FileDocumentManager.getInstance().getFile(editor.document) == file)
                val start = editor.document.text.indexOf("func $declaration(")
                check(start >= 0)
                editor.caretModel.moveToOffset(start + 5)
                editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
                editor.contentComponent.requestFocusInWindow()
            }
        }
        val gutter = edt { selected.gutter as com.intellij.openapi.editor.ex.EditorGutterComponentEx }
        awaitUnobstructed(gutter, label)
        // A preceding native process may have activated Run. Wait for the editor
        // to actually own focus rather than just being the selected file tab.
        await("$label editor focus", 15) { edt {
            val focus = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
            FileEditorManager.getInstance(project).selectedTextEditor === selected &&
                (focus === selected.contentComponent || focus != null && SwingUtilities.isDescendingFrom(focus, selected.contentComponent))
        } }
        fun hitPoint(): java.awt.Point? {
            if (selected.isDisposed || FileEditorManager.getInstance(project).selectedTextEditor !== selected) return null
            val offset = selected.document.text.indexOf("func $declaration(") + 5
            val renderer = selected.markupModel.allHighlighters.singleOrNull { it.isValid && it.startOffset == offset &&
                it.gutterIconRenderer?.tooltipText == title }?.gutterIconRenderer ?: return null
            if (expectedIcon != null && renderer.icon != expectedIcon) return null
            check(renderer.clickAction == null && renderer.popupMenuActions != null)
            if (!gutter.isShowing) return null
            val center = gutter.getCenterPoint(renderer) ?: return null
            val window = SwingUtilities.getWindowAncestor(gutter) ?: return null
            // Use the same native hit test as the gutter, not just a highlighter
            // center. Code Vision, scrolling and hover can change the layout.
            if (gutter.getGutterRenderer(center) !== renderer || !GoAcceptanceGeometry.hitTarget(window, gutter, center)) return null
            return java.awt.Point(center).also { SwingUtilities.convertPointToScreen(it, gutter) }
        }
        var point: java.awt.Point? = null
        try {
            await("$label visible gutter marker", 60) { edt { hitPoint().also { point = it } != null } }
        } catch (failure: Throwable) {
            // Record the failing file and real renderer state before callers restore
            // fixtures. No diagnostic request or screenshot may retry the assertion.
            runCatching { screenshot("$activeCase-$label-readiness-failure", null) }
            runCatching {
                val state = edt {
                    val sync = project.getService(GoLibrarySynchronizer::class.java)
                    val markers = if (selected.isDisposed) emptyList() else selected.markupModel.allHighlighters
                        .filter { it.isValid }.mapNotNull { highlighter ->
                            val renderer = highlighter.gutterIconRenderer ?: return@mapNotNull null
                            val center = runCatching { gutter.getCenterPoint(renderer) }.getOrNull()
                            val window = SwingUtilities.getWindowAncestor(gutter)
                            mapOf("offset" to highlighter.startOffset, "tooltip" to renderer.tooltipText,
                                "expectedIcon" to (expectedIcon == null || renderer.icon == expectedIcon),
                                "center" to center?.let { listOf(it.x, it.y) },
                                "nativeHit" to center?.let { gutter.getGutterRenderer(it) === renderer },
                                "unobstructed" to (center != null && window != null && GoAcceptanceGeometry.hitTarget(window, gutter, center)))
                        }
                    mapOf("file" to file.path, "selected" to FileEditorManager.getInstance(project).selectedFiles.map { it.path },
                        "declaration" to declaration, "title" to title, "markers" to markers,
                        "showing" to gutter.isShowing, "visibleRect" to gutter.visibleRect.toString(),
                        "packagesCurrent" to sync.packagesCurrent(), "status" to sync.snapshot.status.name,
                        "target" to goContextTarget(project, file, file.name.endsWith("_test.go"), requireSource = true)?.toString())
                }
                val client = goRunningClient(project)
                val identifier = client?.getDocumentIdentifier(file)
                val symbols = if (client != null && identifier != null) runCatching {
                    client.sendRequestSync(2500) { it.textDocumentService.documentSymbol(org.eclipse.lsp4j.DocumentSymbolParams(identifier)) }
                        ?.take(32)?.map { it.toString() }
                }.fold({ it }, { listOf(it.toString()) }) else null
                val lenses = if (client != null && identifier != null && file.name.endsWith("_test.go")) runCatching {
                    client.sendRequestSync(2500) { it.textDocumentService.codeLens(org.eclipse.lsp4j.CodeLensParams(identifier)) }
                        ?.take(32)?.map { it.toString() }
                }.fold({ it }, { listOf(it.toString()) }) else null
                writeJson(traces.resolve("$activeCase-$label-readiness-failure.json"), mapOf("runId" to runId,
                    "state" to state, "clientState" to client?.state?.toString(), "uri" to identifier?.uri,
                    "symbols" to symbols, "lenses" to lenses))
            }
            throw failure
        }
        screenshot("$activeCase-$label-gutter", null)
        if (!launch) return
        val prior = edt { Window.getWindows().filter { it.isShowing }.flatMap { find<JMenuItem>(it) { true } }.toSet() }
        fun items() = (Window.getWindows().filter { it.isShowing }.flatMap { find<JMenuItem>(it) { it.isShowing } } +
            MenuSelectionManager.defaultManager().selectedPath.filterIsInstance<JPopupMenu>().flatMap { find<JMenuItem>(it) { it.isShowing } })
            .distinct().filter { it !in prior }
        // A Code Vision block can shift the line after the first native hit.
        // Observe an unchanged screen point across several event-queue turns,
        // with the mouse already there. Only the pre-click observation repeats.
        var target = requireNotNull(point)
        val events = mutableListOf<Map<String, Any?>>()
        val listener = java.awt.event.AWTEventListener { raw ->
            val event = raw as? java.awt.event.MouseEvent ?: return@AWTEventListener
            if (event.id != java.awt.event.MouseEvent.MOUSE_PRESSED && event.id != java.awt.event.MouseEvent.MOUSE_RELEASED) return@AWTEventListener
            val component = event.component ?: return@AWTEventListener
            val local = if (gutter.isShowing && component.isShowing) runCatching {
                java.awt.Point(event.xOnScreen, event.yOnScreen).also { SwingUtilities.convertPointFromScreen(it, gutter) }
            }.getOrNull() else null
            events.add(mapOf("id" to event.id, "component" to component.javaClass.name, "button" to event.button,
                "screen" to listOf(event.xOnScreen, event.yOnScreen), "local" to local?.let { listOf(it.x, it.y) },
                "renderer" to local?.takeIf { gutter.visibleRect.contains(it) }?.let {
                    runCatching { (gutter.getGutterRenderer(it) as? com.intellij.openapi.editor.markup.GutterIconRenderer)?.tooltipText }.getOrNull()
                }))
        }
        val toolkit = java.awt.Toolkit.getDefaultToolkit()
        ui { toolkit.addAWTEventListener(listener, java.awt.AWTEvent.MOUSE_EVENT_MASK) }
        try {
            var stableSince = 0L
            var previous: java.awt.Point? = null
            await("$label stable physical gutter hit", 15) {
                val current = edt { hitPoint() }
                if (current == null || current != previous || java.awt.MouseInfo.getPointerInfo()?.location != current) {
                    previous = current
                    stableSince = System.nanoTime()
                    if (current != null) robot.mouseMove(current.x, current.y)
                    robot.waitForIdle()
                    return@await false
                }
                if (System.nanoTime() - stableSince < TimeUnit.MILLISECONDS.toNanos(600)) return@await false
                if (!edt { hitPoint() == current && java.awt.MouseInfo.getPointerInfo()?.location == current }) {
                    previous = null
                    return@await false
                }
                target = current
                true
            }
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            robot.waitForIdle()
            await("$label native gutter popup", 15) { edt { items().any { it.text == title && it.isEnabled } } }
            val item = edt {
                check(items().single { it.text == title.replaceFirst("Run", "Debug") }.isEnabled)
                check(items().single { it.text == "$title with Coverage" }.isEnabled)
                items().single { it.text == title && it.isEnabled }
            }
            screenshot("$activeCase-$label-popup", null)
            clickComponent(item)
        } catch (failure: Throwable) {
            runCatching { screenshot("$activeCase-$label-click-failure", null) }
            runCatching {
                val evidence = edt {
                    mapOf("runId" to runId, "target" to listOf(target.x, target.y), "events" to events.toList(),
                        "currentPoint" to hitPoint()?.let { listOf(it.x, it.y) },
                        "focus" to java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner?.javaClass?.name,
                        "items" to items().map { mapOf("text" to it.text, "enabled" to it.isEnabled) })
                }
                writeJson(traces.resolve("$activeCase-$label-click-failure.json"), evidence)
            }
            throw failure
        } finally { ui { toolkit.removeAWTEventListener(listener) } }
    }

    /** F07/F08: use the real RunManager editor and modal chooser against the
     * established I44 package; verify the committed configuration, not callbacks. */
    private fun exerciseNativeTestFunctions(base: Path, pkg: String) {
        val manager = RunManager.getInstance(project)
        val name = "R29 native function selection"
        val go = requireNotNull(GoToolchain.resolve("go", ""))
        edt {
            runFixture(GoExecutionKind.TEST, name, go).also {
                val cfg = it.configuration as GoExecutionConfiguration
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = pkg; cfg.directory = base.toString()
                cfg.output = ""; cfg.flags = ""; cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }
        }
        val phases = mutableListOf<Map<String, Any?>>()
        fun saved() = manager.allSettings.single { it.name == name }.configuration as GoExecutionConfiguration
        try {
            withR28RunShell(name) { dialog ->
                val modes = ui { find<JComboBox<*>>(dialog) { it.itemCount > 0 && it.getItemAt(0) is GoTestMode }.single() }
                fun field(label: String) = ui { find<JTextField>(dialog) { it.accessibleContext.accessibleName == label }.single() }
                fun choose(mode: GoTestMode, value: String) {
                    ui { modes.selectedItem = mode; dialog.validate() }
                    val button = ui { find<AbstractButton>(dialog) { it.accessibleContext.accessibleName == "Choose Go test functions" }.single() }
                    val existing = visibleWindows()
                    click(button)
                    val chooser = awaitDialog("Choose Go Test Functions", existing, 30)
                    val list = ui { find<JList<*>>(chooser) { it.accessibleContext.accessibleName == "Observed Go test functions" }.single() }
                    check(ui {
                        (0 until list.model.size).map { list.model.getElementAt(it).toString() }.let { names ->
                            value in names && "r29NotRunnable" !in names &&
                                (if (mode == GoTestMode.BENCHMARK) "TestAcceptance" !in names else "BenchmarkR29Gutter" !in names)
                        }
                    })
                    clickListValue(list, value)
                    screenshot("$activeCase-chooser-${mode.name.lowercase()}", null)
                    click(dialogButton(chooser, "Choose"))
                    val expected = requireNotNull(goExactTestPattern(listOf(value)))
                    val pattern = field("Go test pattern")
                    await("native chosen ${mode.name} pattern", 15) { ui { !chooser.isShowing && pattern.text == expected } }
                    val count = field("Test count")
                    val timeout = field("Test timeout")
                    for (control in listOf(count, timeout)) {
                        clickComponent(control)
                        await("test option ${control.accessibleContext.accessibleName} focused", 10) { ui { control.isFocusOwner } }
                    }
                    ui { count.text = "2"; timeout.text = "30s" }
                    check(ui { saved().pattern != expected })
                    nativeApplyRun(dialog)
                    val snapshot = edt {
                        val cfg = saved()
                        check(cfg.testMode == mode && cfg.pattern == expected && cfg.target == pkg &&
                            cfg.testCount == "2" && cfg.testTimeout == "30s" && cfg.local.pickedPackage?.name == pkg)
                        // Validate conflicts through the production configuration
                        // boundary on detached copies, not by corrupting the saved entry.
                        for (flag in listOf("-count=3", "-test.timeout=1s")) {
                            val conflict = cfg.clone() as GoExecutionConfiguration
                            conflict.arguments = flag
                            check(runCatching { conflict.validateFields() }.isFailure) { "Accepted duplicate $flag" }
                        }
                        mapOf("mode" to mode.name, "pattern" to cfg.pattern, "count" to cfg.testCount,
                            "timeout" to cfg.testTimeout, "package" to cfg.local.pickedPackage?.name)
                    }
                    phases.add(snapshot)
                    screenshot("$activeCase-options-${mode.name.lowercase()}", null)
                }
                choose(GoTestMode.TEST, "TestR29GutterFresh")
                choose(GoTestMode.BENCHMARK, "BenchmarkR29Gutter")
            }
            writeJson(traces.resolve("$activeCase-function-chooser.json"), mapOf("runId" to runId, "phases" to phases))
        } finally { edt { manager.allSettings.filter { it.name == name }.forEach(manager::removeConfiguration) } }
    }

    /** Select a rendered row by a real click, never by assigning selectedIndex. */
    private fun clickListValue(list: JList<*>, value: String) {
        awaitUnobstructed(list, value)
        fun index() = (0 until list.model.size).single { list.model.getElementAt(it).toString() == value }
        ui { list.ensureIndexIsVisible(index()) }
        robot.waitForIdle()
        val point = ui {
            val row = index()
            val cell = requireNotNull(list.getCellBounds(row, row)).intersection(list.visibleRect)
            check(list.isShowing && list.isEnabled && cell.width > 0 && cell.height > 0)
            val center = java.awt.Point(cell.x + cell.width / 2, cell.y + cell.height / 2)
            check(list.locationToIndex(center) == row &&
                GoAcceptanceGeometry.hitTarget(requireNotNull(SwingUtilities.getWindowAncestor(list)), list, center))
            java.awt.Point(center).also { SwingUtilities.convertPointToScreen(it, list) }
        }
        robot.mouseMove(point.x, point.y)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        robot.waitForIdle()
        await("selected native list value $value", 10) { ui { list.selectedValue?.toString() == value } }
    }

    /** Test-only generic hit target for native ActionButton and DropDownLink,
     * using their accessible names (observed in the accepted FA snapshots). */
    private fun clickComponent(component: JComponent) {
        awaitUnobstructed(component, component.accessibleContext?.accessibleName ?: "native action")
        ui { GoAcceptanceGeometry.reveal(component) }
        robot.waitForIdle()
        val point = ui {
            check(component.isShowing && component.isEnabled)
            val window = requireNotNull(SwingUtilities.getWindowAncestor(component))
            check(GoAcceptanceGeometry.hitTarget(window, component)) { "Obstructed native action ${component.accessibleContext?.accessibleName}" }
            val rect = component.visibleRect
            check(rect.width > 0 && rect.height > 0)
            val p = component.locationOnScreen
            java.awt.Point(p.x + rect.x + rect.width / 2, p.y + rect.y + rect.height / 2)
        }
        robot.mouseMove(point.x, point.y)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        robot.waitForIdle()
    }

    /** Use the real native Modify options dropdown and its rendered item text,
     * never mutate SettingsEditorFragment.isSelected or call editor.applyTo. */
    private fun <T> optionRows(list: JList<T>, text: String): List<Int> = (0 until list.model.size).filter { index ->
        val value = list.model.getElementAt(index)
        val rendered = list.cellRenderer.getListCellRendererComponent(list, value, index, false, false)
        val labels = GoAcceptanceGeometry.descendants(rendered).flatMap { c -> sequenceOf(
            (c as? JLabel)?.text, (c as? JComponent)?.accessibleContext?.accessibleName, c.toString()
        ) }.filterNotNull().toList() + value.toString()
        labels.any { it.trim() == text }
    }

    private fun toggleRunOption(dialog: Dialog, name: String, expected: Boolean, visible: () -> Boolean, capturePopup: Boolean = false) {
        val link = ui { find<JComponent>(dialog) { it.accessibleContext?.accessibleName == "Modify options" && it.javaClass.name == "com.intellij.ui.components.DropDownLink" }.single() }
        check(ui { visible() != expected }) { "Unexpected initial fragment visibility: $name" }
        val priorLists = ui { Window.getWindows().filter { it.isShowing }.flatMap { find<JList<*>>(it) { true } }.toSet() }
        val priorItems = ui { Window.getWindows().filter { it.isShowing }.flatMap { find<JMenuItem>(it) { true } }.toSet() }
        val factory = com.intellij.openapi.ui.popup.JBPopupFactory.getInstance()
        fun visiblePopups() = (factory.getChildPopups(link) + factory.getChildPopups(dialog)).distinct().filter { it.isVisible && !it.isDisposed }
        val priorPopups = ui { visiblePopups().toSet() }
        fun popups() = visiblePopups().filter { it !in priorPopups }
        fun scopes(): List<Component> = (Window.getWindows().filter { it.isShowing } + popups().map { it.content }).distinct()
        fun row(): Pair<JList<*>, Int>? = scopes().flatMap { scope -> find<JList<*>>(scope) { it !in priorLists } }.distinct().flatMap { list ->
            optionRows(list, name).map { list to it }
        }.singleOrNull()
        fun menuItem() = scopes().flatMap { scope -> find<JMenuItem>(scope) { it !in priorItems && it.text == name } }.distinct().singleOrNull()
        clickComponent(link)
        await("Modify options item $name", 15) { ui { row() != null || menuItem() != null } }
        if (capturePopup) screenshot("$activeCase-modify-options", null)
        val item = ui { menuItem() }
        if (item != null) clickComponent(item) else {
            val (list, index) = ui { requireNotNull(row()) }
            ui {
                check(list.isEnabled)
                list.selectedIndex = index
                list.ensureIndexIsVisible(index)
                list.requestFocusInWindow()
            }
            await("native option row selected: $name", 10) { ui {
                val focus = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
                list.isShowing && list.selectedIndex == index && optionRows(list, name) == listOf(index) &&
                    (focus === list || focus != null && SwingUtilities.isDescendingFrom(focus, list))
            } }
            try { robot.keyPress(java.awt.event.KeyEvent.VK_ENTER) }
            finally { robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER) }
            robot.waitForIdle()
        }
        await("native fragment $name visible=$expected", 15) { ui { visible() == expected } }
        // Some native toggle menus remain open. Dismiss only an observed menu;
        // never send Escape blindly to the owning RunManager dialog.
        if (ui { row() != null || menuItem() != null || popups().isNotEmpty() }) {
            robot.keyPress(java.awt.event.KeyEvent.VK_ESCAPE); robot.keyRelease(java.awt.event.KeyEvent.VK_ESCAPE)
            robot.waitForIdle()
            await("Modify options dismissed", 10) { ui { row() == null && menuItem() == null && popups().isEmpty() } }
        }
        check(ui { dialog.isShowing }) { "Modify options dismissed the owning dialog" }
    }

    private fun <T> withR28RunShell(name: String, test: (Dialog) -> T): T {
        val manager = RunManager.getInstance(project)
        val previous = edt { manager.selectedConfiguration }
        val existing = visibleWindows()
        var shell: Dialog? = null
        try {
            await("smart project before RunManager $name", 45) { edt { !com.intellij.openapi.project.DumbService.isDumb(project) } }
            edt { manager.selectedConfiguration = manager.allSettings.single { it.name == name } }
            val action = edt { checkNotNull(ActionManager.getInstance().getAction("editRunConfigurations")) }
            val task = postModal {
                val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
                action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
            }
            await("native R28 RunManager $name", 45) {
                shell = ui { Window.getWindows().filterIsInstance<Dialog>().singleOrNull { window ->
                    window !in existing && window.isShowing && window.isModal && find<JComponent>(window) {
                        it.accessibleContext?.accessibleName == "Modify options" && it.javaClass.name == "com.intellij.ui.components.DropDownLink"
                    }.isNotEmpty() && find<JTextField>(window) { it.accessibleContext.accessibleName in setOf("Go target input", "Go target directory", "Go command input") }.isNotEmpty()
                } }; shell != null
            }
            val dialog = requireNotNull(shell)
            activeDialog = dialog
            resize(dialog, 900, 640)
            val result = test(dialog)
            val close = edt { dialogButtonOnEdt(dialog, "Close") ?: dialogButtonOnEdt(dialog, "Cancel") }
            click(requireNotNull(close))
            task.get(30, TimeUnit.SECONDS)
            check(ui { !dialog.isShowing })
            return result
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-run-shell-failure", null) }
            runCatching { recoverWindows(existing) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        } finally {
            edt { manager.selectedConfiguration = previous?.takeIf { it in manager.allSettings } }
            activeDialog = null
        }
    }

    private fun nativeApplyRun(dialog: Dialog) {
        await("native Apply enabled", 15) { edt { dialogButtonOnEdt(dialog, "Apply")?.isEnabled == true } }
        click(dialogButton(dialog, "Apply"))
        await("native Apply completed and clean", 30) { edt { dialogButtonOnEdt(dialog, "Apply")?.isEnabled == false } }
    }

    private fun runEnvironmentEvidence(values: Map<String, String?>): List<List<String?>> =
        values.toSortedMap().map { (key, value) -> listOf(key, value) }

    private fun runFixture(kind: GoExecutionKind, name: String, go: String): com.intellij.execution.RunnerAndConfigurationSettings {
        val manager = RunManager.getInstance(project)
        val entry = manager.createConfiguration(name, factory(kind))
        val cfg = entry.configuration as GoExecutionConfiguration
        cfg.targetKind = if (kind == GoExecutionKind.TEST) GoTargetKind.DIRECTORY else GoTargetKind.PACKAGE
        cfg.target = if (kind == GoExecutionKind.TOOL) "version" else "."
        cfg.directory = ""; cfg.arguments = ""; cfg.flags = ""; cfg.output = ""; cfg.runtimeDirectory = ""
        cfg.shareIntent = false; cfg.replaceOutput = false; cfg.buildOnly = false; cfg.outputKind = GoOutputKind.FILE
        cfg.testMode = GoTestMode.TEST; cfg.pattern = ""; cfg.includeTests = false; cfg.fuzzTime = ""
        if (kind != GoExecutionKind.TOOL) {
            cfg.flags = "-v"; cfg.output = "r28-output-${kind.name.lowercase()}"
        }
        if (kind == GoExecutionKind.BUILD) cfg.runtimeDirectory = "."
        cfg.captureIntent(GoRunLocalState(selection = go, policy = "local",
            environment = mapOf("GO_R28_COMPILE" to "r28-compile-canary", "GO_R28_UNSET" to null),
            runtimeEnvironment = if (kind == GoExecutionKind.BUILD) mapOf("GO_R28_RUNTIME" to "r28-runtime-canary") else emptyMap(),
            delveSelection = root.resolve("r28-missing-dlv").toString()), resetMissingBinding = true)
        manager.addConfiguration(entry)
        return entry
    }

    private fun runLocalRaw(config: GoExecutionConfiguration) = GoSettings.localProjectGet(project, "run.local.${config.localId}")

    private fun runXml(config: GoExecutionConfiguration) = org.jdom.Element("configuration").also(config::writeExternal)

    private fun runStoredState(config: GoExecutionConfiguration): Map<String, Any?> = mapOf(
        "target" to config.target, "flags" to config.flags, "output" to config.output, "outputKind" to config.outputKind.name,
        "runtimeDirectory" to config.runtimeDirectory, "sdk" to config.local.selection, "policy" to config.local.policy,
        "compile" to runEnvironmentEvidence(config.local.environment), "runtime" to runEnvironmentEvidence(config.local.runtimeEnvironment),
        "delve" to config.local.delveSelection, "share" to config.shareIntent,
        "id" to config.localId, "revision" to runXml(config).getAttributeValue("goLocalRevision"))

    private fun runOptionalFragments(kind: GoExecutionKind) {
        val manager = RunManager.getInstance(project)
        val name = "R28 options ${kind.name}"
        val go = requireNotNull(GoToolchain.resolve("go", ""))
        fun saved() = manager.allSettings.single { it.name == name }.configuration as GoExecutionConfiguration
        val options = buildList {
            if (kind != GoExecutionKind.TOOL) add("Build options")
            if (kind == GoExecutionKind.BUILD) add("Runtime directory and environment")
            add("SDK and toolchain overrides"); add("Environment variables"); add("Debugger / Delve")
        }
        val observations = linkedMapOf<String, Any?>()
        var before: Map<String, Any?> = emptyMap()
        var after: Map<String, Any?> = emptyMap()
        var afterCancel: Map<String, Any?> = emptyMap()
        fun environment(dialog: Dialog, label: String) = find<GoEnvironmentEditor>(dialog) { panel ->
            find<JButton>(panel) { it.accessibleContext.accessibleName == label }.isNotEmpty()
        }.singleOrNull()
        fun shown(dialog: Dialog, option: String): Boolean = when (option) {
            "Build options" -> find<JTextField>(dialog) { it.accessibleContext.accessibleName == "Go flags" }.size == 1
            "Runtime directory and environment" -> environment(dialog, "Edit Runtime environment") != null
            "SDK and toolchain overrides" -> find<GoSdkSelection>(dialog) { true }.size == 1
            "Environment variables" -> environment(dialog, "Edit Compile / tool environment") != null
            "Debugger / Delve" -> find<GoDelveEditor>(dialog) { true }.size == 1
            else -> error("Unknown option $option")
        }
        fun draft(dialog: Dialog, option: String): Any = when (option) {
            "Build options" -> listOf(find<JTextField>(dialog) { it.accessibleContext.accessibleName == "Go flags" }.single().text,
                find<JTextField>(dialog) { it.accessibleContext.accessibleName == "Go output path" }.single().text,
                (find<JComboBox<*>>(dialog) { it.itemCount > 0 && it.getItemAt(0) is GoOutputKind }.single().selectedItem as GoOutputKind).name)
            "Runtime directory and environment" -> listOf(textFieldForLabel(dialog, "Runtime directory").text,
                runEnvironmentEvidence(requireNotNull(environment(dialog, "Edit Runtime environment")).savedDraft()))
            "SDK and toolchain overrides" -> listOf(find<GoSdkSelection>(dialog) { true }.single().selection, find<GoToolchainField>(dialog) { true }.single().text)
            "Environment variables" -> runEnvironmentEvidence(requireNotNull(environment(dialog, "Edit Compile / tool environment")).savedDraft())
            "Debugger / Delve" -> find<GoDelveEditor>(dialog) { true }.single().selection
            else -> error("Unknown option $option")
        }
        try {
            edt { runFixture(kind, name, go) }
            await("RunManager initial local binding", 20) { edt { runLocalRaw(saved()).isNotBlank() } }
            before = edt { runStoredState(saved()) }
            val rawBefore = edt { runLocalRaw(saved()) }
            withR28RunShell(name) { dialog ->
                for ((i, option) in options.withIndex()) {
                    val initial = ui { check(shown(dialog, option)); draft(dialog, option) }
                    toggleRunOption(dialog, option, false, { shown(dialog, option) }, capturePopup = i == 0)
                    val hidden = ui { !shown(dialog, option) }
                    check(edt { runStoredState(saved()) == before && runLocalRaw(saved()) == rawBefore }) { "Removing $option published a draft" }
                    toggleRunOption(dialog, option, true, { shown(dialog, option) })
                    val restored = ui { draft(dialog, option) }
                    check(initial == restored) { "Re-enabling $option discarded the uncommitted draft" }
                    toggleRunOption(dialog, option, false, { shown(dialog, option) })
                    observations[option] = mapOf("before" to initial, "hidden" to hidden, "restored" to restored,
                        "hiddenAgain" to ui { !shown(dialog, option) })
                }
                check(options.all { option -> ui { !shown(dialog, option) } })
                val requiredVisible = ui {
                    find<JTextField>(dialog) { it.accessibleContext.accessibleName in setOf("Go target input", "Go target directory", "Go command input") }.size == 1 &&
                        find<JTextArea>(dialog) { it.accessibleContext.accessibleName == "Effective Go SDK preview" }.size == 1 &&
                        find<JCheckBox>(dialog) { it.text == "Include portable target and arguments" }.size == 1 &&
                        (kind != GoExecutionKind.BUILD || find<JCheckBox>(dialog) { it.text == "Run after build" }.size == 1) &&
                        (kind != GoExecutionKind.TEST || find<JComboBox<*>>(dialog) { it.itemCount > 0 && it.getItemAt(0) is GoTestMode }.size == 1)
                }
                check(requiredVisible) { "Removing optional fragments hid required controls" }
                observations["requiredVisible"] = requiredVisible
                check(edt { runStoredState(saved()) == before && runLocalRaw(saved()) == rawBefore })
                check(captureTabs("$activeCase-removed", dialog).isEmpty())
                screenshot("$activeCase-removed", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
                nativeApplyRun(dialog)
                after = edt { runStoredState(saved()) }
                check(edt { saved().let { it.local.selection.isEmpty() && it.local.policy.isEmpty() && it.local.environment.isEmpty() &&
                    it.local.runtimeEnvironment.isEmpty() && it.local.delveSelection.isEmpty() && it.flags.isEmpty() && it.output.isEmpty() &&
                    it.runtimeDirectory.isEmpty() && it.outputKind == GoOutputKind.FILE && !it.hasLocalBindingIssue() && it.localId == before["id"] } })
                val rawAfter = edt { runLocalRaw(saved()) }
                check(rawAfter.isNotBlank() && rawAfter != rawBefore && after["revision"] != before["revision"])
            }
            val rawAfter = edt { runLocalRaw(saved()) }
            withR28RunShell(name) { dialog ->
                check(options.all { option -> ui { !shown(dialog, option) } }) { "Cleared fragments were visible on reopen" }
                observations["reopenedHidden"] = ui { options.associateWith { !shown(dialog, it) } }
                check(captureTabs("$activeCase-reopened", dialog).isEmpty())
                screenshot("$activeCase-reopened", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
                // Reopen the applied configuration, then show again without Apply.
                // Cleared local data must not magically return from old storage.
                for (option in options) toggleRunOption(dialog, option, true, { shown(dialog, option) })
                observations["afterApplyShown"] = ui { options.associateWith { draft(dialog, it) } }
                check(edt { runStoredState(saved()) == after && runLocalRaw(saved()) == rawAfter })
                screenshot("$activeCase-before-cancel", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
            }
            afterCancel = edt { runStoredState(saved()) }
            check(afterCancel == after && edt { runLocalRaw(saved()) == rawAfter }) { "Cancel published shown fragments" }
        } finally {
            edt { manager.allSettings.filter { it.name == name }.forEach(manager::removeConfiguration) }
        }
        val localKey = "run.local.${requireNotNull(before["id"])}"
        await("Run fixture and local binding removed", 30) { edt {
            manager.allSettings.none { it.name == name } && GoSettings.localProjectGet(project, localKey).isBlank()
        } }
        writeJson(traces.resolve("$activeCase-run.json"), mapOf("runId" to runId, "kind" to kind.name, "options" to options,
            "observations" to observations, "before" to before, "after" to after, "afterCancel" to afterCancel, "fixtureRemoved" to true))
    }

    /** Real RunManager Copy and publication, followed by detached XML read and
     * actual native model removal. No fake store or direct persistLocal call. */
    private fun runLocalBindings() {
        val manager = RunManager.getInstance(project)
        val name = "R28 local binding"
        val go = requireNotNull(GoToolchain.resolve("go", ""))
        val baseline = edt { manager.allSettings.map { it.name }.toSet() }
        fun original() = manager.allSettings.single { it.name == name }.configuration as GoExecutionConfiguration
        var proof: Map<String, Any?> = emptyMap()
        try {
            edt { runFixture(GoExecutionKind.BUILD, name, go) }
            await("original local storage", 20) { edt { runLocalRaw(original()).isNotBlank() } }
            val old = edt { runStoredState(original()) }
            val oldRaw = edt { runLocalRaw(original()) }
            val privateXml = edt { com.intellij.openapi.util.JDOMUtil.writeElement(runXml(original())) }
            val originalManaged = edt { original().type.isManaged }
            var editorSwitch: Map<String, Any?> = emptyMap()
            withR28RunShell(name) { dialog ->
                val tree = ui { find<JTree>(dialog) { it.selectionPath != null }.single() }
                val selected = ui { requireNotNull(tree.selectionPath) }
                val point = ui {
                    tree.scrollPathToVisible(selected)
                    val bounds = requireNotNull(tree.getPathBounds(selected))
                    val screen = tree.locationOnScreen
                    java.awt.Point(screen.x + bounds.x + bounds.width / 2, screen.y + bounds.y + bounds.height / 2)
                }
                robot.mouseMove(point.x, point.y)
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                robot.waitForIdle()
                fun copyButton() = find<JComponent>(dialog) { it.accessibleContext?.accessibleName == "Copy Configuration" }.singleOrNull()
                try {
                    await("native Copy action enabled for selected configuration", 15) { ui {
                        tree.selectionPath == selected && !com.intellij.openapi.project.DumbService.isDumb(project) &&
                            copyButton()?.let { it.isEnabled && GoAcceptanceGeometry.hitTarget(dialog, it) } == true
                    } }
                } finally {
                    writeJson(traces.resolve("$activeCase-copy-button-diagnostic.json"), ui {
                        val button = copyButton()
                        mapOf("runId" to runId, "selection" to tree.selectionPath?.toString(),
                            "enabled" to button?.isEnabled, "managed" to originalManaged,
                            "dumb" to com.intellij.openapi.project.DumbService.isDumb(project),
                            "hitTarget" to button?.let { GoAcceptanceGeometry.hitTarget(dialog, it) })
                    })
                }
                fun showingShare() = find<JCheckBox>(dialog) { it.text == "Include portable target and arguments" }.singleOrNull()
                val sourceShare = ui { requireNotNull(showingShare()).also { check(!it.isSelected) } }
                clickComponent(ui { requireNotNull(copyButton()) })
                // Native RunConfigurable changes its tree selection before its delayed
                // right-panel replacement. A selected copy plus one visible checkbox
                // does NOT establish that the checkbox belongs to the copy.
                await("native Copy editor replaces original editor", 15) { ui {
                    tree.selectionPath != null && tree.selectionPath != selected && !sourceShare.isShowing &&
                        showingShare()?.let { it !== sourceShare && it.isShowing && it.isEnabled } == true
                } }
                val (copyNode, share) = ui { requireNotNull(tree.selectionPath).lastPathComponent to requireNotNull(showingShare()) }
                fun copyEditorCurrent() = tree.selectionPath?.lastPathComponent === copyNode &&
                    !sourceShare.isShowing && showingShare() === share && share.isShowing
                check(edt { runStoredState(original()) == old && runLocalRaw(original()) == oldRaw })
                check(ui { copyEditorCurrent() && !share.isSelected })
                click(share)
                check(ui { copyEditorCurrent() && share.isSelected }) { "Sharing edit did not reach the attached copy editor" }
                screenshot("$activeCase-sharing-draft", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
                nativeApplyRun(dialog)
                val duringApply = edt {
                    val copies = manager.allSettings.filter { it.name !in baseline && it.name != name && it.configuration is GoExecutionConfiguration }
                    mapOf("runId" to runId, "copies" to copies.size,
                        "sharing" to (copies.singleOrNull()?.configuration as? GoExecutionConfiguration)?.shareIntent,
                        "bindingPresent" to ((copies.singleOrNull()?.configuration as? GoExecutionConfiguration)?.let(::runLocalRaw)?.isNotBlank() == true),
                        "checkbox" to (showingShare()?.isSelected == true), "sourceDetached" to !sourceShare.isShowing,
                        "copyAttached" to (tree.selectionPath?.lastPathComponent === copyNode &&
                            showingShare()?.let { it !== sourceShare && it.isShowing } == true),
                        "differentEditor" to (sourceShare !== share),
                        "originalUnchanged" to (runStoredState(original()) == old && runLocalRaw(original()) == oldRaw))
                }
                writeJson(traces.resolve("$activeCase-during-apply.json"), duringApply)
                check(duringApply["copyAttached"] == true && duringApply["checkbox"] == true) { "Copied configuration is not selected with sharing enabled after Apply" }
                check(duringApply["copies"] == 1 && duringApply["sharing"] == true && duringApply["bindingPresent"] == true) {
                    "Native Apply did not publish the copied configuration's sharing and binding"
                }
                check(duringApply["originalUnchanged"] == true) { "Native Copy Apply changed the original configuration" }
                editorSwitch = duringApply - "runId"
                screenshot("$activeCase-copy", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
            }
            val copy = edt { manager.allSettings.single { it.name !in baseline && it.name != name && it.configuration is GoExecutionConfiguration } }
            val copied = copy.configuration as GoExecutionConfiguration
            val copiedState = edt { runStoredState(copied) }
            val copiedRaw = edt { runLocalRaw(copied) }
            val copyXml = edt { com.intellij.openapi.util.JDOMUtil.writeElement(runXml(copied)) }
            writeJson(traces.resolve("$activeCase-copy-diagnostic.json"), mapOf("runId" to runId,
                "differentId" to (copiedState["id"] != old["id"]), "differentRevision" to (copiedState["revision"] != old["revision"]),
                "sharing" to (copiedState["share"] == true), "bindingPresent" to copiedRaw.isNotBlank(),
                "differentBinding" to (copiedRaw != oldRaw), "bindingIssue" to edt { copied.hasLocalBindingIssue() }))
            check(copiedState["id"] != old["id"]) { "Native Copy reused the original local ID" }
            check(copiedState["share"] == true) { "Native Copy did not publish sharing intent" }
            check(copiedRaw.isNotBlank()) { "Native Copy has no persisted local binding" }
            check(copiedRaw != oldRaw) { "Native Copy reused the original raw binding" }
            check(edt { runStoredState(original()) == old && runLocalRaw(original()) == oldRaw })
            val restored = edt {
                val fresh = manager.createConfiguration(copy.name, factory(GoExecutionKind.BUILD)).configuration as GoExecutionConfiguration
                fresh.readExternal(runXml(copied))
                check(!fresh.hasLocalBindingIssue() && fresh.localBindingMatched)
                runStoredState(fresh)
            }
            check(restored == copiedState) { "Saved local values did not survive detached readExternal" }
            val stale = edt {
                val fresh = manager.createConfiguration(copy.name, factory(GoExecutionKind.BUILD)).configuration as GoExecutionConfiguration
                val xml = runXml(copied).setAttribute("goLocalRevision", newGoRunLocalId())
                fresh.readExternal(xml)
                check(fresh.hasLocalBindingIssue() && fresh.local.environment.isEmpty() && fresh.local.runtimeEnvironment.isEmpty() && fresh.local.selection.isEmpty())
                mapOf("bindingIssue" to fresh.hasLocalBindingIssue(), "compile" to runEnvironmentEvidence(fresh.local.environment),
                    "runtime" to runEnvironmentEvidence(fresh.local.runtimeEnvironment), "sdk" to fresh.local.selection, "delve" to fresh.local.delveSelection)
            }
            // Only synthetic fixture strings are written to evidence, not the contents of arbitrary local stores.
            for (xml in listOf(privateXml, copyXml)) {
                check(listOf(go, root.resolve("r28-missing-dlv").toString(), "r28-compile-canary", "r28-runtime-canary", "GO_R28_UNSET", "GO_R28_COMPILE").none { it in xml })
            }
            check("goTarget=" !in privateXml && "goTarget=" in copyXml)
            val copyKey = "run.local.${copied.localId}"
            edt { manager.removeConfiguration(copy) }
            await("native deletion removes only copied local binding", 30) { edt {
                GoSettings.localProjectGet(project, copyKey).isBlank() && runLocalRaw(original()) == oldRaw
            } }
            proof = mapOf("runId" to runId, "original" to old, "copy" to copiedState, "restored" to restored, "stale" to stale,
                "privateXml" to privateXml, "sharedXml" to copyXml, "editorSwitch" to editorSwitch,
                "copyDeleted" to edt { copy !in manager.allSettings },
                "copyStorageRemoved" to edt { GoSettings.localProjectGet(project, copyKey).isBlank() },
                "originalAfterDelete" to edt { runStoredState(original()) })
            screenshot("$activeCase-after-delete", null)
        } finally {
            edt { manager.allSettings.filter { it.name !in baseline && it.configuration is GoExecutionConfiguration }.forEach(manager::removeConfiguration) }
        }
        val initial = proof["original"] as? Map<*, *> ?: error("Missing original binding proof")
        val key = "run.local.${requireNotNull(initial["id"])}"
        await("restore RunManager fixture baseline", 30) { edt {
            manager.allSettings.map { it.name }.toSet() == baseline && GoSettings.localProjectGet(project, key).isBlank()
        } }
        writeJson(traces.resolve("$activeCase-binding.json"), proof + ("managerRestored" to true))
    }

    /** Observe actual AWT focus transitions. One initial focus request establishes
     * the starting point; neither traversal nor scrolling is simulated. */
    private fun keyboardCycle(dialog: Dialog, label: String): Map<String, Any> {
        await("native loading layer dismissed for $label", 15) { ui { !settingsLoading(dialog) } }
        val all = ui { GoAcceptanceGeometry.semanticTargets(dialog) }
        val browse = ui {
            all.mapNotNull { c ->
                val wrapper = generateSequence(c.parent) { it.parent }
                    .filterIsInstance<com.intellij.openapi.ui.TextFieldWithBrowseButton>().firstOrNull()
                if (wrapper != null && c is JButton && c.accessibleContext?.accessibleName?.endsWith("(Shift+Enter)") == true &&
                    wrapper.textField in all && wrapper.textField.isFocusable) c to wrapper.textField else null
            }
        }
        val targets = ui { all.filter { it.isFocusable && browse.none { (button, _) -> button === it } } }
        check(targets.size >= 2) { "$label: insufficient focusable product controls" }
        val descriptions = ui { targets.map { c ->
            c.javaClass.simpleName + ":" + (c.accessibleContext?.accessibleName ?: (c as? AbstractButton)?.text ?: "")
        } }
        val excluded = ui { all.filter { !it.isFocusable && browse.none { (button, _) -> button === it } }.map { it.javaClass.simpleName + ":" + (it.accessibleContext?.accessibleName ?: "") } }
        val manager = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
        fun owner() = manager.focusOwner
        fun targetIndex(c: Component): Int = targets.indexOfFirst { c === it || SwingUtilities.isDescendingFrom(c, it) }
        val start = targets.firstOrNull { it is JTextField } ?: targets.first()
        ui { GoAcceptanceGeometry.reveal(start); start.requestFocusInWindow() }
        await("initial keyboard focus $label", 10) { ui { owner()?.let { targetIndex(it) == targets.indexOf(start) } == true } }
        val anchor = ui { requireNotNull(owner()) }
        val initial = ui { targetIndex(anchor) }
        val key = java.awt.event.KeyEvent.VK_TAB
        fun cycle(backward: Boolean): List<Int> {
            val visited = mutableListOf(initial)
            val actual = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Component, Boolean>())
            actual.add(anchor)
            // Include platform chrome and internal focus delegates, but require a
            // complete cycle back to the exact initial owner, not a count threshold.
            repeat(256) {
                val before = ui { requireNotNull(owner()) }
                if (backward) robot.keyPress(java.awt.event.KeyEvent.VK_SHIFT)
                try { robot.keyPress(key); robot.keyRelease(key) }
                finally { if (backward) robot.keyRelease(java.awt.event.KeyEvent.VK_SHIFT) }
                await("${if (backward) "reverse" else "forward"} Tab transition $label", 5) { ui { owner()?.let { it !== before } == true } }
                val current = ui {
                    val focus = requireNotNull(owner())
                    check(SwingUtilities.getWindowAncestor(focus) === dialog && focus.isShowing && focus.isEnabled) { "$label: focus escaped the active dialog" }
                    focus
                }
                val reached = ui { targetIndex(current) }
                if (reached >= 0) await("$label: focused control visible/reachable: ${descriptions[reached]}", 5) { ui {
                    owner() === current && GoAcceptanceGeometry.hitTarget(dialog, targets[reached])
                } }
                if (current === anchor) {
                    val order = visited.distinct()
                    check(order.toSet() == targets.indices.toSet()) { "$label: skipped focus targets ${targets.indices.filter { it !in order }.map(descriptions::get)}" }
                    return order
                }
                check(actual.add(current)) { "$label: focus loop did not return to its starting control" }
                val index = ui { targetIndex(current) }
                if (index >= 0) {
                    if (visited.distinct().size == 1 && index != initial) {
                        screenshot("$activeCase-$label-${if (backward) "backward" else "forward"}", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
                    }
                    visited.add(index)
                }
            }
            error("$label: focus traversal exceeded 256 real Tab events")
        }
        val forward = cycle(false)
        val backward = cycle(true)
        check(backward == listOf(initial) + forward.drop(1).reversed()) { "$label: forward/reverse focus order disagrees" }
        // The native built-in Browse icon has Shift+Enter on the parent field,
        // not an independent Tab stop. Exercise every detected delegate through
        // that actual shortcut, rather than silently dropping it from coverage.
        val shortcuts = browse.map { (button, field) ->
            val before = ui {
                GoAcceptanceGeometry.reveal(field)
                check(field in targets && button.isEnabled && button.isShowing)
                field.requestFocusInWindow()
                field.text
            }
            await("$label: native Browse field focused", 10) { ui { field.isFocusOwner } }
            val existing = visibleWindows()
            val description = ui { requireNotNull(button.accessibleContext.accessibleName) }
            robot.keyPress(java.awt.event.KeyEvent.VK_SHIFT)
            try {
                robot.keyPress(java.awt.event.KeyEvent.VK_ENTER)
                robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER)
            } finally { robot.keyRelease(java.awt.event.KeyEvent.VK_SHIFT) }
            var chooser: Dialog? = null
            await("$label: Shift+Enter opens native Browse dialog", 15) { ui {
                chooser = GoAcceptanceModalGuard.newDialogs(existing).singleOrNull { it.isModal &&
                    dialogButtonOnEdt(it, "Cancel") != null && dialogButtonOnEdt(it, "OK") != null }
                chooser != null
            } }
            val opened = requireNotNull(chooser)
            screenshot("$activeCase-$label-browse-${targets.indexOf(field)}", ui { Rectangle(opened.locationOnScreen, opened.size) })
            click(dialogButton(opened, "Cancel"))
            await("$label: Browse cancelled without changing value", 15) { ui { !opened.isShowing && field.text == before && dialog.isShowing } }
            mapOf("button" to description, "fieldIndex" to targets.indexOf(field), "shortcut" to "Shift+Enter",
                "opened" to true, "cancelled" to true, "unchanged" to ui { field.text == before })
        }
        val visual = ui { GoAcceptanceVisualQuality.inspect(dialog, com.intellij.util.ui.JBUI.scale(100) / 100.0) }
        writeJson(geometry.resolve("$activeCase-$label-visual.json"), visual)
        check(visual.violations.isEmpty()) { "$label: ${visual.violations.joinToString("; ")}" }
        return mapOf("targets" to descriptions, "nonFocusable" to excluded, "anchor" to initial,
            "forward" to forward, "backward" to backward, "browseShortcuts" to shortcuts,
            "semanticTargetCount" to all.size, "visual" to visual)
    }

    private fun projectKeyboard() {
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val saved = GoSettings.autoLibraries(project)
        val config = edt { GoProjectConfigurable(project) }
        val result = linkedMapOf<String, Any>()
        withSettings(config, "GoTools.ProjectStructure", { navigation(it, pages) != null }) { dialog ->
            resize(dialog, 900, 640)
            val nav = ui { requireNotNull(navigation(dialog, pages)) }
            ui { nav.selectedIndex = 0; nav.ensureIndexIsVisible(0); nav.requestFocusInWindow() }
            await("Project navigation keyboard focus", 10) { ui { nav.isFocusOwner } }
            val order = mutableListOf(0)
            // Home/End use native JList selection. Compact wrap
            // can have several rows: its spatial arrow order is not assumed.
            robot.keyPress(java.awt.event.KeyEvent.VK_END); robot.keyRelease(java.awt.event.KeyEvent.VK_END)
            await("keyboard selects last Project page", 10) { ui { nav.selectedIndex == pages.lastIndex } }
            order.add(pages.lastIndex)
            robot.keyPress(java.awt.event.KeyEvent.VK_HOME); robot.keyRelease(java.awt.event.KeyEvent.VK_HOME)
            await("keyboard selects first Project page", 10) { ui { nav.selectedIndex == 0 } }
            order.add(0)
            result["navigation"] = order
            for (page in listOf("Project", "Build", "Environment")) {
                ui { nav.setSelectedValue(page, true); dialog.validate() }
                robot.waitForIdle()
                result[page] = keyboardCycle(dialog, page)
            }
            check(!edt { config.isModified() }) { "Keyboard traversal changed the project draft" }
        }
        check(GoSettings.autoLibraries(project) == saved)
        writeJson(traces.resolve("$activeCase-keyboard.json"), mapOf("runId" to runId, "groups" to result))
    }

    private fun globalKeyboard() {
        val config = edt { GoSettingsConfigurable() }
        val sections = listOf("Tools", "Build", "Environment", "Editor", "Inlay hints", "Analyzers", "gopls", "Advanced")
        fun tabs(dialog: Dialog) = find<JTabbedPane>(dialog) { tab -> (0 until tab.tabCount).map(tab::getTitleAt) == sections }.singleOrNull()
        val groups = linkedMapOf<String, Any>()
        withSettings(config, "GoTools.Acceptance.Settings", { tabs(it) != null }) { dialog ->
            resize(dialog, 900, 640)
            for (name in listOf("Build", "Editor", "Inlay hints")) {
                ui { requireNotNull(tabs(dialog)).selectedIndex = sections.indexOf(name); dialog.validate() }
                robot.waitForIdle()
                groups[name] = keyboardCycle(dialog, name.replace(' ', '-'))
            }
            check(!edt { config.isModified() }) { "Keyboard traversal changed global settings" }
        }
        writeJson(traces.resolve("$activeCase-keyboard.json"), mapOf("runId" to runId, "groups" to groups))
    }

    private fun runKeyboard() {
        val manager = RunManager.getInstance(project)
        val go = requireNotNull(GoToolchain.resolve("go", ""))
        val groups = linkedMapOf<String, Any>()
        for (kind in GoExecutionKind.entries) {
            val name = "R28 keyboard ${kind.name}"
            val entry = edt { runFixture(kind, name, go) }
            val config = edt { entry.configuration as GoExecutionConfiguration }
            val key = "run.local.${config.localId}"
            try {
                val before = edt { runStoredState(config) to runLocalRaw(config) }
                withR28RunShell(name) { dialog -> groups[kind.name] = keyboardCycle(dialog, kind.name) }
                check(edt {
                    val saved = manager.allSettings.single { it.name == name }.configuration as GoExecutionConfiguration
                    (runStoredState(saved) to runLocalRaw(saved)) == before
                }) { "Keyboard traversal changed saved Run settings" }
            } finally { edt { manager.allSettings.filter { it.name == name }.forEach(manager::removeConfiguration) } }
            await("keyboard Run fixture removed", 30) { edt {
                manager.allSettings.none { it.name == name } && GoSettings.localProjectGet(project, key).isBlank()
            } }
        }
        writeJson(traces.resolve("$activeCase-keyboard.json"), mapOf("runId" to runId, "groups" to groups))
    }

    private fun resizeAnalyzerDialog(dialog: Dialog) {
        // Keep the selected rule and its description in the same frame at all CI scales.
        resize(dialog, com.intellij.util.ui.JBUI.scale(930), com.intellij.util.ui.JBUI.scale(550))
    }

    private fun analyzerScreenshot(dialog: Dialog, label: String) {
        robot.waitForIdle()
        val bounds = ui {
            dialog.validate()
            val root = SwingUtilities.getRootPane(dialog) ?: error("No analyzer root pane")
            root.paintImmediately(0, 0, root.width, root.height)
            dialog.toolkit.sync()
            Rectangle(dialog.locationOnScreen, dialog.size)
        }
        screenshot("$activeCase-$label", bounds)
    }

    private fun goplsAnalyzers() {
        val baseline = edt { GoSettings.get("advanced") }
        val observed = mutableListOf<String>()
        var total = 0
        var filtered = 0
        fun open(commit: Boolean) {
            val config = edt { GoSettingsConfigurable() }
            withSettings(config, "GoTools.Acceptance.Analyzers", { dialog ->
                find<JTabbedPane>(dialog) { it.indexOfTab("Analyzers") >= 0 }.size == 1
            }, accept = commit) { dialog ->
                resizeAnalyzerDialog(dialog)
                ui { requireNotNull(config.enableSearch("gopls analyzers")).run() }
                fun table() = find<JTable>(dialog) { it.accessibleContext.accessibleName == "gopls analyzers" }.single()
                await("installed gopls analyzer catalog", 15) { ui { table().rowCount > 0 } }
                val field = ui { GoAcceptanceGeometry.descendants(dialog).filterIsInstance<GoAdvancedJson>().single() }
                val filter = ui { find<JTextField>(dialog) { it.accessibleContext.accessibleName == "Filter gopls analyzers" }.single() }
                fun row() = (0 until table().rowCount).single { table().getValueAt(it, 0) == "assign" }
                fun choose(value: String) {
                    ui {
                        val target = table()
                        val index = row()
                        target.setRowSelectionInterval(index, index)
                        check(target.editCellAt(index, 2))
                        val editor = target.editorComponent as JComboBox<*>
                        editor.selectedItem = value
                        target.cellEditor?.stopCellEditing()
                        check(target.getValueAt(index, 2) == value)
                        observed.add(target.getValueAt(index, 2).toString())
                    }
                }
                if (commit) {
                    total = ui { table().rowCount }
                    check(ui { !config.isModified() && table().getValueAt(row(), 1) == "On" })
                    analyzerScreenshot(dialog, "catalog")
                    ui { filter.text = "assign" }
                    filtered = ui { table().rowCount }
                    check(filtered in 1 until total)
                    choose("Off")
                    check(ui { config.isModified() && (GoSettings.semanticObject(field.text)["analyses"] as Map<*, *>)["assign"] == false })
                    analyzerScreenshot(dialog, "override")
                    choose("On")
                    choose("Inherit")
                    check(ui { !config.isModified() && field.text == baseline })
                    choose("On")
                    ui { config.reset() }
                    await("Reset analyzer override", 15) { ui { table().rowCount == total && !config.isModified() } }
                    ui { filter.text = "assign" }
                    choose("Off")
                    check(edt { GoSettings.get("advanced") == baseline })
                } else {
                    check(ui { table().getValueAt(row(), 2) == "Off" && !config.isModified() })
                    choose("On")
                    check(ui { config.isModified() })
                }
            }
        }
        try {
            open(true)
            val saved = edt { GoSettings.get("advanced") }
            check(edt { (GoSettings.configuration()["analyses"] as Map<*, *>)["assign"] == false })
            open(false)
            check(edt { GoSettings.get("advanced") == saved })
        } finally {
            edt {
                if (GoSettings.get("advanced") != baseline) {
                    val config = GoSettingsConfigurable()
                    try {
                        val view = config.createComponent()
                        GoAcceptanceGeometry.descendants(view).filterIsInstance<GoAdvancedJson>().single().text = baseline
                        config.apply()
                    } finally { config.disposeUIResources() }
                }
                check(GoSettings.get("advanced") == baseline)
            }
        }
        writeJson(traces.resolve("$activeCase-analyzers.json"), mapOf("runId" to runId, "count" to total,
            "filtered" to filtered, "states" to observed, "applied" to true, "cancelPreserved" to true, "restored" to true))
    }

    private fun projectAnalyzers() {
        val original = edt { GoSettings.coreDraft(project) }
        val global = edt { GoSettings.get("advanced") }
        var severity = ""
        val counts = linkedMapOf<String, Int>()
        val observations = mutableListOf<String>()
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        fun table(dialog: Dialog) = find<JTable>(dialog) { it.accessibleContext.accessibleName == "gopls analyzers" }.single()
        fun combo(dialog: Dialog, name: String) = find<JComboBox<*>>(dialog) { it.accessibleContext.accessibleName == name }.single()
        fun index(grid: JTable, name: String) = (0 until grid.rowCount).single { grid.getValueAt(it, 0) == name }
        fun checkRow(grid: JTable, name: String, expected: String) {
            val row = index(grid, name)
            val actual = (2..4).joinToString("/") { grid.getValueAt(row, it).toString() }
            check(actual == expected) { "$name: $actual vs $expected" }
            observations.add("$name/$actual")
        }
        fun setRule(grid: JTable, name: String, choice: String) {
            val row = index(grid, name)
            grid.setRowSelectionInterval(row, row)
            check(grid.editCellAt(row, 2))
            (grid.editorComponent as JComboBox<*>).selectedItem = choice
            grid.cellEditor?.stopCellEditing()
        }
        fun setApplication(text: String) {
            val config = GoSettingsConfigurable()
            try {
                val view = config.createComponent()
                GoAcceptanceGeometry.descendants(view).filterIsInstance<GoAdvancedJson>().single().text = text
                config.apply()
            } finally { config.disposeUIResources() }
        }
        fun projectPage(commit: Boolean, action: (Dialog) -> Unit) {
            val config = edt { GoProjectConfigurable(project).apply { initialPage = "Analyzers" } }
            withSettings(config, "GoTools.ProjectStructure", { navigation(it, pages) != null }, accept = commit) { dialog ->
                resizeAnalyzerDialog(dialog)
                await("project analyzer catalog", 20) { ui { table(dialog).rowCount > 0 } }
                check(!edt { config.isModified() })
                action(dialog)
                check(edt { config.isModified() })
            }
        }
        try {
            val app = edt { GoSettingsConfigurable() }
            withSettings(app, "GoTools.Acceptance.Analyzers", { dialog ->
                find<JTabbedPane>(dialog) { it.indexOfTab("Analyzers") >= 0 }.size == 1
            }, accept = true) { dialog ->
                resizeAnalyzerDialog(dialog)
                ui { requireNotNull(app.enableSearch("Staticcheck")).run() }
                await("application analyzer catalog", 20) { ui { table(dialog).rowCount > 0 } }
                ui {
                    val grid = table(dialog)
                    val source = combo(dialog, "Analyzer source")
                    val state = combo(dialog, "Analyzer state")
                    val group = combo(dialog, "Staticcheck")
                    val total = grid.rowCount
                    for (family in listOf("Go Analysis", "Modernize", "gopls", "Staticcheck")) {
                        source.selectedItem = family
                        counts[family] = grid.rowCount
                        check(grid.rowCount > 0 && (0 until grid.rowCount).all { grid.getValueAt(it, 5) == family })
                    }
                    check(counts.values.sum() == total && group.selectedItem == "Default" && !app.isModified())
                    state.selectedItem = "Enabled"
                    val enabled = grid.rowCount
                    state.selectedItem = "Disabled"
                    check(enabled in 1 until counts.getValue("Staticcheck") && grid.rowCount + enabled == counts["Staticcheck"])
                    group.selectedItem = "On"
                    check(grid.rowCount == 0)
                    group.selectedItem = "Off"
                    check(grid.rowCount == counts["Staticcheck"])
                    group.selectedItem = "Default"
                    check(!app.isModified())
                    state.selectedItem = "All"
                    group.selectedItem = "Off"
                    setRule(grid, "S1002", "On")
                    state.selectedItem = "Overridden"
                    check(grid.rowCount == 1)
                    checkRow(grid, "S1002", "On/On/Application")
                }
                analyzerScreenshot(dialog, "global")
            }
            val savedApp = edt { GoSettings.get("advanced") }
            projectPage(true) { dialog ->
                ui {
                    val grid = table(dialog)
                    val group = combo(dialog, "Staticcheck")
                    check(group.selectedItem == "Inherit")
                    checkRow(grid, "S1002", "Inherit/On/Application")
                    checkRow(grid, "SA4000", "Inherit/Off/Application · Staticcheck")
                    group.selectedItem = "On"
                    checkRow(grid, "SA4000", "Inherit/On/Project · Staticcheck")
                    group.selectedItem = "Off"
                    checkRow(grid, "S1002", "Inherit/On/Application")
                    setRule(grid, "S1002", "Off")
                    setRule(grid, "SA4000", "On")
                    combo(dialog, "Analyzer state").selectedItem = "Overridden"
                    check(grid.rowCount == 2)
                    checkRow(grid, "S1002", "Off/Off/Project")
                    checkRow(grid, "SA4000", "On/On/Project")
                }
                analyzerScreenshot(dialog, "project")
            }
            val saved = edt { GoSettings.coreDraft(project) }
            check(saved.copy(advanced = original.advanced) == original)
            check(edt { GoSettings.get("advanced") == savedApp })
            val effective = edt { GoSettings.configuration(project) }
            val rules = effective["analyses"] as Map<*, *>
            check(effective["staticcheck"] == false && rules["S1002"] == false && rules["SA4000"] == true)
            withEditorFixture("r28_format.go") { _, editor, text ->
                edt { WriteCommandAction.runWriteCommandAction(project, Runnable {
                    editor.document.setText(text + "\nfunc G2Comparison(x int) bool { return x == x }\n")
                }) }
                await("SA4000 warning in the active gopls session", 45) { edt {
                    val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).singleOrNull()
                    val server = client?.descriptor as? GoLspDescriptor
                    server?.analyzerSeverities()?.get("SA4000") == "Warning"
                } }
                projectPage(false) { dialog ->
                    ui {
                        val grid = table(dialog)
                        combo(dialog, "Analyzer state").selectedItem = "Overridden"
                        checkRow(grid, "SA4000", "On/On/Project")
                        val row = index(grid, "SA4000")
                        grid.setRowSelectionInterval(row, row)
                        val doc = find<JTextArea>(dialog) { it.accessibleContext.accessibleName == "Analyzer description" }.single()
                        severity = doc.text.substringBefore('\n').removePrefix("Observed in this gopls session: ")
                        check(severity == "Warning")
                        check(grid.visibleRect.intersects(grid.getCellRect(row, 0, true)))
                        check(doc.visibleRect.contains(4, doc.getFontMetrics(doc.font).height))
                    }
                    analyzerScreenshot(dialog, "severity")
                    ui { setRule(table(dialog), "SA4000", "Inherit") }
                    await("refilter after removing the override", 10) { ui { table(dialog).rowCount == 1 } }
                    ui {
                        combo(dialog, "Analyzer state").selectedItem = "All"
                        combo(dialog, "Staticcheck").selectedItem = "Inherit"
                        checkRow(table(dialog), "SA4000", "Inherit/Off/Application · Staticcheck")
                    }
                }
            }
            check(edt { GoSettings.coreDraft(project) == saved && GoSettings.get("advanced") == savedApp })
        } finally {
            edt {
                val now = GoSettings.coreDraft(project)
                if (now != original) GoSettings.applyProjectCore(project, original, now)
                if (GoSettings.get("advanced") != global) setApplication(global)
                check(GoSettings.coreDraft(project) == original && GoSettings.get("advanced") == global)
            }
        }
        writeJson(traces.resolve("$activeCase-layers.json"), mapOf("runId" to runId, "families" to counts,
            "rows" to observations, "severity" to severity, "cancelPreserved" to true, "restored" to true))
    }

    private fun lintWorkspace(window: com.intellij.openapi.wm.ToolWindow) {
        val rootDir = root.resolve("project").toRealPath()
        val work = rootDir.resolve("go.work")
        val members = listOf("lintone", "linttwo", "lintempty").map { rootDir.resolve(it) }
        check((members + listOf(work, rootDir.resolve("go.work.sum"))).none { Files.exists(it) })
        val baseline = edt { GoSettings.coreDraft(project) }
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val fs = LocalFileSystem.getInstance()
        val service = GoLintSettings.get()
        val lint = service.state
        fun pane() = window.contentManager.contents.single().component
        fun grid() = find<JTable>(pane()) { it.name == "Go lint results" }.single()
        fun summary() = find<JLabel>(pane()) { it.name == "Go lint summary" }.single().text
        fun ready() = find<JButton>(pane()) { it.text == "Rerun" }.single().isEnabled
        val manager = FileEditorManager.getInstance(project)
        try {
            for ((index, dir) in members.withIndex()) {
                Files.createDirectory(dir)
                Files.writeString(dir.resolve("go.mod"), "module example.invalid/${dir.fileName}\n\ngo 1.23.0\n")
                val rule = if (index == 1) "ineffassign" else "errcheck"
                Files.writeString(dir.resolve(".golangci.yml"), "version: \"2\"\nlinters:\n  default: none\n  enable: [$rule]\n")
            }
            val source = Files.writeString(members[0].resolve("one_test.go"),
                "package one\r\nimport \"os\"\r\nfunc Bad(){\r\n\t/*Ж🚀*/ os.Chdir(\".\")\r\n}\r\n")
            val other = Files.writeString(members[1].resolve("two.go"),
                "package two\nfunc Bad() int { x := 1; x = 2; return x }\n")
            Files.writeString(work, "go 1.23.0\n\nuse (\n .\n ./lintone\n ./linttwo\n ./lintempty\n)\n")
            val manifest = requireNotNull(fs.refreshAndFindFileByNioFile(work))
            val first = requireNotNull(fs.refreshAndFindFileByNioFile(source))
            val second = requireNotNull(fs.refreshAndFindFileByNioFile(other))
            edt {
                val next = baseline.copy(local = baseline.local.copy(environment = baseline.local.environment + ("GOWORK" to work.toString())))
                GoSettings.applyProjectCore(project, next, baseline)
                service.publish(lint.copy(config = GoLintConfig.AUTO))
                sync.request(explicit = true)
            }
            await("lint workspace model", 120) { edt { sync.snapshot.lintModules(work).containsAll(members) } }
            val existing = visibleWindows()
            val task = postModal {
                val action = requireNotNull(ActionManager.getInstance().getAction("OpenIDETools.GoLintModule"))
                val data = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).add(CommonDataKeys.VIRTUAL_FILE, manifest).build()
                action.actionPerformed(AnActionEvent.createEvent(action, data, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
            }
            val dialog = awaitDialog("Select Go Modules for golangci-lint", existing)
            val run = dialogButton(dialog, "Run")
            ui {
                val list = find<javax.swing.JList<*>>(dialog) { it.name == "Go lint workspace modules" }.single()
                check(list.model.size == 4)
                list.selectedIndices = (0 until list.model.size).filter { list.model.getElementAt(it).toString() != rootDir.toString() }.toIntArray()
                check(list.selectedIndices.size == 3)
                run.doClick()
            }
            task.get(30, TimeUnit.SECONDS)
            val sink = edt { requireNotNull(project.getService(GoLintProblemSink::class.java)) }
            await("two modules and one failed target", 150) { edt {
                if (!ready()) false else {
                    check(summary().contains("1 failed") && grid().rowCount == 2) {
                        summary() + " " + find<JLabel>(pane()) { it.name == "Go lint context" }.single().text
                    }
                    sink.count(first) == 1 && sink.count(second) == 1
                }
            } }
            edt {
                val filter = find<JComboBox<*>>(pane()) { it.name == "Go lint modules" }.single()
                filter.selectedIndex = 1
                check(grid().rowCount == 1 && grid().getValueAt(0, 0) == "errcheck")
                filter.selectedIndex = 2
                check(grid().rowCount == 1 && grid().getValueAt(0, 0) == "ineffassign")
                filter.selectedIndex = 0
                val row = (0 until 2).single { grid().getValueAt(it, 0) == "errcheck" }
                grid().setRowSelectionInterval(row, row)
                find<JButton>(pane()) { it.text == "Go to Source" }.single().doClick()
            }
            await("UTF-8 byte to UTF-16 navigation", 25) { edt {
                manager.selectedTextEditor?.let { it.virtualFile == first &&
                    it.caretModel.offset == it.document.text.indexOf("(\".\")") } == true
            } }
            edt {
                val editor = requireNotNull(manager.selectedTextEditor)
                WriteCommandAction.runWriteCommandAction(project, Runnable { editor.document.insertString(0, "// edit\n") })
                FileDocumentManager.getInstance().saveDocument(editor.document)
                check(summary().contains("1 stale"))
            }
            await("independent Problems after edit", 20) { edt { sink.count(first) == 0 && sink.count(second) == 1 } }
            screenshot("$activeCase-workspace", null)
        } finally {
            edt {
                manager.openFiles.filter { file -> members.any { file.goCoveragePath()?.startsWith(it) == true } }.forEach(manager::closeFile)
                service.publish(lint)
                GoSettings.applyProjectCore(project, baseline, GoSettings.coreDraft(project))
            }
            Files.deleteIfExists(work)
            Files.deleteIfExists(rootDir.resolve("go.work.sum"))
            members.forEach { if (Files.exists(it)) check(it.toFile().deleteRecursively()) }
            fs.refreshAndFindFileByNioFile(rootDir)?.refresh(false, true)
            edt { sync.request(explicit = true) }
        }
    }

    private fun lintSave() {
        val settings = GoLintSettings.get()
        val saved = settings.state
        check(!saved.active && !saved.onSave)
        val manager = FileEditorManager.getInstance(project)
        val docs = FileDocumentManager.getInstance()
        val window = edt { requireNotNull(com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow(GO_LINT)) }
        val dir = Files.createDirectory(root.resolve("project/lintsave"))
        val file = dir.resolve("save.go")
        val sibling = dir.resolve("sibling.go")
        val cfg = dir.resolve(".golangci.yml")
        val source = "package autosave\n// teh spelling\n"
        val fixed = source.replace("teh", "the")
        val evidence = mutableMapOf<String, Any>("runId" to runId)
        try {
            Files.writeString(cfg, "version: \"2\"\nlinters:\n  default: none\n  enable: [misspell]\n")
            Files.writeString(file, "package autosave\n")
            Files.writeString(sibling, "package autosave\n")
            val fs = LocalFileSystem.getInstance()
            val vf = requireNotNull(fs.refreshAndFindFileByNioFile(file))
            val other = requireNotNull(fs.refreshAndFindFileByNioFile(sibling))
            val doc = edt { requireNotNull(docs.getDocument(vf)) }
            val dirty = edt { requireNotNull(docs.getDocument(other)) }
            fun write(document: com.intellij.openapi.editor.Document, value: String, save: Boolean = true) {
                WriteCommandAction.runWriteCommandAction(project, Runnable { document.setText(value) })
                if (save) docs.saveDocument(document)
            }
            fun pane() = project.getServiceIfCreated(GoLintSession::class.java)?.pane
            edt {
                check(pane() == null)
                write(doc, source)
                check(pane() == null)
            }
            evidence["disabled"] = true
            val discovered = GoToolchain.resolve("golangci-lint", "") != null
            fun toggle(dialog: Dialog) = find<JCheckBox>(dialog) { it.text == "Check package after saving Go files" }.single()
            fun enabled(dialog: Dialog) = find<JCheckBox>(dialog) { it.text == "Enable golangci-lint" }.single()
            fun page(dialog: Dialog) = find<JCheckBox>(dialog) { it.text == "Check package after saving Go files" }.size == 1
            withSettings(edt { GoLintConfigurable() }, "GoTools.SaveLint", ::page, accept = true) { dialog ->
                ui { check(!toggle(dialog).isEnabled && !toggle(dialog).isSelected) }
                if (discovered) {
                    val button = dialogButton(dialog, "Check executable")
                    ui { button.doClick() }
                    await("check save tool", 25) { ui { button.isEnabled } }
                    ui {
                        if (enabled(dialog).isEnabled) {
                            enabled(dialog).doClick()
                            check(toggle(dialog).isEnabled && !toggle(dialog).isSelected)
                            toggle(dialog).doClick()
                        } else check(find<JTextArea>(dialog) { it.name == "Go lint status" }.single().text.startsWith("Unsupported"))
                    }
                }
                analyzerScreenshot(dialog, "save")
            }
            check(settings.state.active == settings.state.onSave)
            withSettings(edt { GoLintConfigurable() }, "GoTools.SaveLint", ::page) { dialog ->
                ui { check(toggle(dialog).isSelected == settings.state.active) }
            }
            if (!settings.state.active) {
                evidence["live"] = if (discovered) "skipped-unsupported" else "skipped-unavailable"
            } else {
                edt {
                    write(dirty, "package autosave\n// dirty\n", false)
                    write(doc, source + "\n")
                }
                val session = edt { project.getService(GoLintSession::class.java) }
                await("save debounce consumed dirty package", 15) { edt { !session.pendingSave } }
                edt {
                    check(pane() == null && docs.isDocumentUnsaved(dirty))
                    docs.saveDocument(dirty)
                    write(doc, source + "// older\n")
                    write(doc, source)
                }
                await("automatic package result", 135) { edt { pane()?.let { !it.busy && it.completed == 1 } == true } }
                val view = edt { requireNotNull(pane()) }
                fun table() = find<JTable>(view) { it.name == "Go lint results" }.single()
                fun preview() = find<JButton>(view) { it.text == "Preview Fix…" }.single()
                edt {
                    check(!window.isVisible)
                    window.show()
                }
                await("save results visible", 20) { edt {
                    window.isVisible && find<JTable>(view) { it.name == "Go lint results" }.size == 1
                } }
                edt {
                    check(table().rowCount == 1 && table().getValueAt(0, 0) == "misspell") {
                        find<JLabel>(view) { it.name == "Go lint context" }.single().text
                    }
                    evidence["arguments"] = requireNotNull(view.lastReport).arguments
                    evidence["version"] = view.lastVersion
                    evidence["runs"] = view.completed
                    val location = table().getValueAt(0, 3).toString().split(':').takeLast(2).map(String::toInt)
                    evidence["expected"] = listOf(2, 4)
                    evidence["observed"] = location
                    check(location == listOf(2, 4))
                    table().setRowSelectionInterval(0, 0)
                }
                evidence["results"] = traceShot("results")
                val hasFix = edt { preview().isEnabled }
                if (hasFix) {
                    fun openPreview(): Dialog {
                        val before = visibleWindows()
                        edt { preview().doClick() }
                        val dialog = awaitDialog("Preview golangci-lint Fix", before)
                        ui {
                            check(find<JTextArea>(dialog) { it.name == "Go lint Before" }.single().text == "// teh spelling")
                            check(find<JTextArea>(dialog) { it.name == "Go lint After" }.single().text == "// the spelling")
                        }
                        return dialog
                    }
                    val canceled = openPreview()
                    evidence["preview"] = traceShot("preview")
                    val cancel = dialogButton(canceled, "Cancel")
                    ui { cancel.doClick() }
                    await("preview dismissal", 15) { ui { !canceled.isShowing } }
                    check(Files.readString(file) == source && edt { doc.text == source && view.completed == 1 })
                    val dialog = openPreview()
                    val apply = dialogButton(dialog, "Apply and Recheck")
                    ui { apply.doClick() }
                    await("saved fix and clean recheck", 135) { edt {
                        doc.text == fixed && !docs.isDocumentUnsaved(doc) && !view.busy && view.completed == 2 &&
                            table().rowCount == 0 && find<JLabel>(view) { it.name == "Go lint summary" }.single().text == "No issues"
                    } }
                    check(Files.readString(file) == fixed)
                    edt {
                        com.intellij.openapi.fileEditor.OpenFileDescriptor(project, vf, 0).navigate(true)
                    }
                    await("saved fix undo target", 15) { edt { manager.selectedTextEditor?.document === doc } }
                    edt {
                        val editor = requireNotNull(manager.selectedEditor)
                        val undo = com.intellij.openapi.command.undo.UndoManager.getInstance(project)
                        check(undo.isUndoAvailable(editor))
                        undo.undo(editor)
                    }
                    await("one undo restores spelling", 15) { edt { doc.text == source } }
                    evidence["live"] = "preview-cancel-apply-recheck-undo"
                    evidence["rechecked"] = 2
                } else evidence["live"] = "diagnostic-only"
                edt {
                    write(doc, source + "// superseded by manual\n")
                    check(session.pendingSave)
                    find<JButton>(view) { it.text == "Rerun" }.single().doClick()
                    check(!session.pendingSave && view.busy)
                    find<JButton>(view) { it.text == "Stop" }.single().doClick()
                    check(!view.busy)
                    write(doc, source + "// cancel pending\n")
                    check(session.pendingSave)
                    settings.publish(saved)
                    check(!session.pendingSave && !view.busy && table().rowCount == 0)
                }
                evidence["manualPriority"] = true
                evidence["dirtySkipped"] = true
                evidence["pendingCanceled"] = true
            }
        } finally {
            edt {
                settings.publish(saved)
                window.contentManager.contents.forEach { window.contentManager.removeContent(it, true) }
                window.hide()
                for (path in listOf(file, sibling)) {
                    val vf = LocalFileSystem.getInstance().findFileByNioFile(path) ?: continue
                    docs.getCachedDocument(vf)?.let { if (docs.isDocumentUnsaved(it)) docs.saveDocument(it) }
                    manager.closeFile(vf)
                }
            }
            check(dir.toFile().deleteRecursively())
        }
        check(settings.state == saved)
        evidence["restored"] = true
        writeJson(traces.resolve("$activeCase-save.json"), evidence)
    }

    private fun lintSettings() {
        val service = GoLintSettings.get()
        val saved = service.state
        check(!saved.active)
        val unavailable = root.resolve("missing-lint-executable").toString()
        val discovered = GoToolchain.resolve("golangci-lint", "") != null
        var available = false
        fun path(dialog: Dialog) = find<JTextField>(dialog) { it.name == "Go lint executable" }.single()
        fun checkbox(dialog: Dialog) = find<JCheckBox>(dialog) { it.text == "Enable golangci-lint" }.single()
        fun page(dialog: Dialog) = find<JTextField>(dialog) { it.name == "Go lint executable" }.size == 1
        fun probe(dialog: Dialog) {
            val button = dialogButton(dialog, "Check executable")
            ui { button.doClick() }
            await("lint availability", 25) { ui { button.isEnabled } }
        }
        val window = edt { requireNotNull(com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow(GO_LINT)) }
        val dir = root.resolve("project/lintfixture")
        var created = false
        try {
            withRegisteredSettings(GO_LINT, ::page, open = {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, GoLintConfigurable::class.java)
            }) { dialog ->
                ui {
                    check(!checkbox(dialog).isSelected && !checkbox(dialog).isEnabled)
                    path(dialog).text = unavailable
                }
                probe(dialog)
                ui {
                    check(!checkbox(dialog).isEnabled)
                    check(find<JTextArea>(dialog) { it.name == "Go lint status" }.single().text.contains("not found"))
                }
                analyzerScreenshot(dialog, "missing")
            }
            check(service.state == saved)
            withSettings(edt { GoLintConfigurable() }, "GoTools.Lint", ::page, accept = true) { dialog ->
                ui {
                    val mode = find<JComboBox<*>>(dialog) { it.name == "Go lint config" }.single()
                    val file = find<JTextField>(dialog) { it.name == "Go lint file" }.single()
                    mode.selectedIndex = 1
                    check(file.isEnabled)
                    mode.selectedIndex = 2
                    check(!file.isEnabled)
                }
                if (discovered) {
                    probe(dialog)
                    available = ui { checkbox(dialog).isEnabled }
                    if (!available) ui {
                        check(find<JTextArea>(dialog) { it.name == "Go lint status" }.single().text.startsWith("Unsupported"))
                    }
                }
                if (available) {
                    ui {
                        check(checkbox(dialog).isEnabled && !checkbox(dialog).isSelected)
                        checkbox(dialog).doClick()
                        path(dialog).text = unavailable
                        check(!checkbox(dialog).isEnabled && !checkbox(dialog).isSelected)
                        path(dialog).text = ""
                    }
                    probe(dialog)
                    ui { checkbox(dialog).doClick(); check(checkbox(dialog).isSelected) }
                }
                check(service.state == saved)
                analyzerScreenshot(dialog, "options")
            }
            check(service.state.config == GoLintConfig.NONE && service.state.active == available)
            withSettings(edt { GoLintConfigurable() }, "GoTools.Lint", ::page) { dialog ->
                ui {
                    check(checkbox(dialog).isSelected == available)
                    check(find<JComboBox<*>>(dialog) { it.name == "Go lint config" }.single().selectedIndex == 2)
                }
            }
            if (available) {
                Files.createDirectory(dir)
                created = true
                val source = Files.writeString(dir.resolve("lint.go"), "package lintfixture\nimport \"os\"\nfunc Bad() { os.Chdir(\".\") }\n")
                val file = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source))
                val action = requireNotNull(ActionManager.getInstance().getAction("OpenIDETools.GoLint"))
                fun launch() {
                    val data = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).add(CommonDataKeys.VIRTUAL_FILE, file).build()
                    action.actionPerformed(AnActionEvent.createEvent(action, data, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
                }
                fun pane() = window.contentManager.contents.single().component
                fun grid() = find<JTable>(pane()) { it.name == "Go lint results" }.single()
                fun button(label: String) = find<JButton>(pane()) { it.text == label }.single()
                await("lint package in dedicated Go project", 45) { edt {
                    isDedicatedGoProject(project) && isGoTextMateSource(file) &&
                        com.intellij.openapi.roots.ProjectFileIndex.getInstance(project).isInContent(file)
                } }
                edt {
                    launch()
                    check(window.contentManager.contents.size == 1) { "Package action did not create a result pane" }
                }
                await("lint tool window", 15) { edt {
                    window.isVisible && window.contentManager.contents.singleOrNull()?.component?.let { panel ->
                        find<JButton>(panel) { it.text == "Stop" }.size == 1
                    } == true
                } }
                edt {
                    if (button("Rerun").isEnabled) button("Rerun").doClick()
                    check(button("Stop").isEnabled)
                    button("Stop").doClick()
                    check(grid().rowCount == 0 && button("Rerun").isEnabled && !button("Stop").isEnabled)
                    check(find<JLabel>(pane()) { it.name == "Go lint summary" }.single().text == "Canceled")
                    button("Rerun").doClick()
                }
                await("lint result", 135) { edt {
                    if (!button("Rerun").isEnabled) false else {
                        check(grid().rowCount > 0) { find<JLabel>(pane()) { it.name == "Go lint summary" }.single().text }
                        true
                    }
                } }
                edt {
                    val search = find<JTextField>(pane()) { it.name == "Go lint search" }.single()
                    search.text = "missing-rule-fixture"
                    check(grid().rowCount == 0)
                    search.text = "errcheck"
                    check(grid().rowCount == 1 && grid().getValueAt(0, 0) == "errcheck")
                    check(grid().getValueAt(0, 3).toString().startsWith("lint.go:3:"))
                    grid().setRowSelectionInterval(0, 0)
                    button("Go to Source").doClick()
                }
                await("visible lint source", 15) { edt {
                    val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return@edt false
                    val caret = editor.caretModel.logicalPosition
                    val column = grid().getValueAt(0, 3).toString().substringAfterLast(':').toInt()
                    editor.virtualFile == file && editor.contentComponent.isShowing && caret.line == 2 &&
                        caret.column + 1 == column && editor.scrollingModel.visibleArea.contains(editor.logicalPositionToXY(caret))
                } }
                robot.waitForIdle()
                edt {
                    val rootPane = requireNotNull(SwingUtilities.getRootPane(pane()))
                    rootPane.paintImmediately(0, 0, rootPane.width, rootPane.height)
                    rootPane.toolkit.sync()
                }
                screenshot("$activeCase-results", null)
                val manager = FileEditorManager.getInstance(project)
                fun gutters() = manager.selectedTextEditor?.markupModel?.allHighlighters.orEmpty()
                    .mapNotNull { it.gutterIconRenderer as? GoLintGutter }
                val sink = edt { requireNotNull(project.getService(GoLintProblemSink::class.java)) }
                await("lint in Problems and editor", 15) { edt { sink.count(file) == 1 && gutters().size == 1 } }
                edt {
                    manager.closeFile(file)
                    com.intellij.openapi.fileEditor.OpenFileDescriptor(project, file, 0).navigate(true)
                }
                await("lint on reopen", 15) { edt { gutters().size == 1 && sink.count(file) == 1 } }
                edt {
                    val search = find<JTextField>(pane()) { it.name == "Go lint search" }.single()
                    search.text = "hidden"
                    val click = gutters().single().clickAction
                    val data = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
                    click.actionPerformed(AnActionEvent.createEvent(click, data, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
                    check(grid().selectedRow == 0 && search.text.isEmpty())
                    for (name in listOf("modules", "files", "rules", "severities")) {
                        val filter = find<JComboBox<*>>(pane()) { it.name == "Go lint $name" }.single()
                        filter.selectedIndex = 1
                        check(grid().rowCount == 1 && sink.count(file) == 1)
                    }
                    val doc = requireNotNull(manager.selectedTextEditor).document
                    WriteCommandAction.runWriteCommandAction(project, Runnable { doc.setText("package lintfixture\n") })
                    check(grid().getValueAt(0, 5) == "Stale" && gutters().isEmpty())
                    FileDocumentManager.getInstance().saveDocument(doc)
                    button("Rerun").doClick()
                }
                await("clean package replaces lint findings", 90) { edt {
                    button("Rerun").isEnabled && grid().rowCount == 0 && sink.count(file) == 0 &&
                        find<JLabel>(pane()) { it.name == "Go lint summary" }.single().text == "No issues"
                } }
                val doc = edt {
                    com.intellij.openapi.fileEditor.OpenFileDescriptor(project, file, 0).navigate(true)
                    requireNotNull(FileDocumentManager.getInstance().getDocument(file))
                }
                await("active lint document", 20) { edt { manager.selectedTextEditor?.document === doc } }
                edt {
                    WriteCommandAction.runWriteCommandAction(project, Runnable {
                        doc.setText("package lintfixture\nvar _ = missingLintName\n")
                    })
                    FileDocumentManager.getInstance().saveDocument(doc)
                }
                fun nativeError() = com.intellij.openapi.editor.impl.DocumentMarkupModel.forDocument(doc, project, false)
                    ?.allHighlighters.orEmpty().any { it.isValid && it.startOffset == doc.text.indexOf("missingLintName") &&
                        it.errorStripeTooltip?.toString()?.contains("missingLintName") == true }
                await("gopls unresolved name", 60) { edt { nativeError() } }
                val client = edt {
                    val current = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).single()
                    button("Rerun").doClick()
                    current
                }
                await("typecheck and gopls diagnostics coexist", 90) { edt {
                    button("Rerun").isEnabled && grid().rowCount > 0 && nativeError() && sink.count(file) > 0
                } }
                edt {
                    val active = service.state
                    button("Rerun").doClick()
                    check(button("Stop").isEnabled)
                    service.publish(saved)
                    check(grid().rowCount == 0 && !button("Rerun").isEnabled && gutters().isEmpty())
                    check(nativeError() && LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).single() === client)
                    service.publish(active)
                    WriteCommandAction.runWriteCommandAction(project, Runnable { doc.setText("package lintfixture\n") })
                    FileDocumentManager.getInstance().saveDocument(doc)
                    manager.closeFile(file)
                }
                lintWorkspace(window)
            }
        } finally {
            edt {
                service.publish(saved)
                window.contentManager.contents.forEach { window.contentManager.removeContent(it, true) }
                window.hide()
            }
            if (created) {
                Files.deleteIfExists(dir.resolve("lint.go"))
                Files.deleteIfExists(dir)
            }
        }
        check(service.state == saved)
        writeJson(traces.resolve("$activeCase-lint.json"), mapOf("runId" to runId, "missingDisabled" to true,
            "cancelPreserved" to true, "reopened" to "NONE", "restored" to true,
            "live" to if (available) "errcheck-editor-problems-reopen-stale-clean" else if (discovered) "skipped-unsupported" else "skipped-unavailable"))
    }

    private fun typedGoplsSettings() {
        val original = edt { GoSettings.coreDraft(project) }
        val global = edt { GoSettings.get("advanced") }
        val controls = edt { GoSettings.configuration() }
        val observed = mutableListOf<String>()
        fun grid(dialog: Dialog) = find<JTable>(dialog) { it.accessibleContext.accessibleName == "gopls options" }.single()
        fun ready(dialog: Dialog) {
            resizeAnalyzerDialog(dialog)
            await("typed gopls settings", 25) { ui { grid(dialog).rowCount > 0 } }
        }
        fun select(dialog: Dialog, key: String): String = ui {
            val table = grid(dialog)
            val row = (0 until table.rowCount).single { table.getValueAt(it, 0) == key }
            table.setRowSelectionInterval(row, row)
            table.scrollRectToVisible(table.getCellRect(row, 0, true))
            table.getValueAt(row, 2).toString()
        }
        fun child(parent: Dialog, button: String, title: String, close: String, action: (Dialog) -> Unit) {
            val existing = visibleWindows()
            val opener = dialogButton(parent, button)
            ui { check(opener.isEnabled); SwingUtilities.invokeLater { opener.doClick() } }
            val dialog = awaitDialog(title, existing, 15)
            try {
                action(dialog)
                val done = dialogButton(dialog, close)
                ui { done.doClick() }
                await("close $title", 10) { ui { !dialog.isShowing } }
            } finally {
                ui { if (dialog.isShowing) dialogButtonOnEdt(dialog, "Cancel")?.doClick() }
            }
        }
        fun json(dialog: Dialog) = find<JTextArea>(dialog) { it.accessibleContext.accessibleName == "gopls JSON transfer" }.single()
        fun edit(dialog: Dialog, key: String, choice: String) {
            select(dialog, key)
            child(dialog, "Edit…", "Edit $key", "OK") { modal ->
                ui {
                    val box = find<JComboBox<*>>(modal) { it.accessibleContext.accessibleName == "gopls choice" }.singleOrNull()
                    if (box != null) box.selectedItem = choice
                    else find<JTextArea>(modal) { it.accessibleContext.accessibleName == "gopls value" }.single().text = choice
                }
            }
            val actual = select(dialog, key)
            check(actual == choice) { "$key expected $choice, got $actual" }
            observed.add("$key=$actual")
        }
        val app = edt { GoSettingsConfigurable() }
        withSettings(app, "GoTools.Acceptance.Typed", { dialog ->
            find<JTabbedPane>(dialog) { it.indexOfTab("gopls") >= 0 }.size == 1
        }) { dialog ->
            ui { requireNotNull(app.enableSearch("diagnosticsDelay")).run() }
            ready(dialog)
            edit(dialog, "diagnosticsTrigger", "Save")
            edit(dialog, "diagnosticsDelay", "250ms")
            edit(dialog, "analysisProgressReporting", "Off")
            edit(dialog, "annotations.escape", "Off")
            select(dialog, "diagnosticsTrigger")
            analyzerScreenshot(dialog, "application")
            select(dialog, "semanticTokenTypes")
            child(dialog, "Edit…", "Edit semanticTokenTypes", "OK") { modal ->
                ui {
                    requireNotNull(dialogButtonOnEdt(modal, "Add token")).doClick()
                    val table = find<JTable>(modal) { it.accessibleContext.accessibleName == "Semantic token overrides" }.single()
                    (table.editorComponent as JTextField).text = "string"
                    check(table.cellEditor.stopCellEditing())
                }
            }
            var portable = ""
            child(dialog, "Export…", "Export gopls Settings", "Close") { modal ->
                portable = ui { json(modal).text }
                val exported = goOptionsObject(portable)
                check(!exported.getAsJsonObject("semanticTokenTypes")["string"].asBoolean)
                check(exported["diagnosticsTrigger"].asString == "Save" && exported["diagnosticsDelay"].asString == "250ms")
                check(!exported.has("env") && !exported.has("buildFlags") && !exported.has("vulncheck"))
            }
            ui { check(app.isModified()); app.reset() }
            ready(dialog)
            check(!edt { app.isModified() })
            select(dialog, "vulncheck")
            check(!ui { requireNotNull(dialogButtonOnEdt(dialog, "Edit…")).isEnabled })
            child(dialog, "Import…", "Import gopls Settings", "Merge into draft") { modal ->
                ui {
                    json(modal).text = """{"diagnosticsDelay":"2s","vulncheck":"Imports"}"""
                    requireNotNull(dialogButtonOnEdt(modal, "Merge into draft")).doClick()
                    check(modal.isShowing && !app.isModified())
                    json(modal).text = portable
                }
            }
            check(select(dialog, "annotations.escape") == "Off" && select(dialog, "diagnosticsDelay") == "250ms")
            check(select(dialog, "semanticTokenTypes").contains("string"))
            edit(dialog, "usePlaceholders", "On")
        }
        check(edt { GoSettings.configuration() == controls && GoSettings.get("advanced") == global })

        fun active() = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            .singleOrNull()?.descriptor as? GoLspDescriptor
        val before = linkedMapOf<String, String>()
        val after = linkedMapOf<String, String>()
        try {
            val rules = """{"diagnosticsDelay":"100ms","diagnosticsTrigger":"Edit","analyses":{"assign":true,"unreachable":true}}"""
            edt { GoSettings.applyProjectCore(project, original.copy(advanced = rules), original) }
            withEditorFixture("r28_format.go") { _, editor, text ->
                fun sample(name: String) = edt {
                    WriteCommandAction.runWriteCommandAction(project, Runnable {
                        editor.document.setText(text + "\nfunc $name(x int) int { x = x; return x; return 3 }\n")
                    })
                }
                sample("G3Before")
                await("assign and unreachable warnings", 45) { edt {
                    val client = active() ?: return@edt false
                    if (client.serverConfiguration["diagnosticsDelay"] != "100ms") return@edt false
                    val levels = client.analyzerSeverities()
                    before.putAll(levels.filterKeys { it in setOf("assign", "unreachable") })
                    before.size == 2 && before.values.all { it == "Warning" }
                } }
                val previous = edt { active() }
                val config = edt { GoProjectConfigurable(project).apply { initialPage = "gopls" } }
                withSettings(config, "GoTools.ProjectStructure", { dialog ->
                    find<JTable>(dialog) { it.accessibleContext.accessibleName == "gopls options" }.size == 1
                }, accept = true) { dialog ->
                    ready(dialog)
                    child(dialog, "Import…", "Import gopls Settings", "Merge into draft") { modal ->
                        ui {
                            json(modal).text = """{"analyses":{"assign":false},"annotations":{"escape":false},"analysisProgressReporting":false,"hints":{"parameterNames":false}}"""
                        }
                    }
                    check(select(dialog, "annotations.escape") == "Off")
                    check(select(dialog, "diagnosticsDelay") == "100ms")
                    analyzerScreenshot(dialog, "project")
                    child(dialog, "Effective JSON", "Effective gopls JSON", "Close") { modal ->
                        val opts = ui { goOptionsObject(json(modal).text) }
                        val analyses = opts.getAsJsonObject("analyses")
                        check(analyses["unreachable"].asBoolean && !analyses["assign"].asBoolean)
                        check(!opts.getAsJsonObject("hints")["parameterNames"].asBoolean)
                        check(opts["vulncheck"].asString == "Off" && !opts.has("env") && opts.has("buildFlags"))
                        check(!opts.getAsJsonObject("codelenses")["run_govulncheck"].asBoolean)
                        analyzerScreenshot(modal, "effective")
                    }
                }
                await("new gopls configuration", 60) { edt {
                    val client = active()
                    client != null && client !== previous && client.serverConfiguration["analysisProgressReporting"] == false &&
                        (client.serverConfiguration["analyses"] as? Map<*, *>)?.get("assign") == false
                } }
                sample("G3After")
                await("unreachable warning after disabling assign", 45) { edt {
                    val levels = active()?.analyzerSeverities().orEmpty()
                    after.putAll(levels.filterKeys { it in setOf("assign", "unreachable") })
                    after["unreachable"] == "Warning"
                } }
                check("assign" !in after)
                check(edt { GoSettings.configuration() == controls && GoSettings.get("advanced") == global })
            }
        } finally {
            edt {
                val now = GoSettings.coreDraft(project)
                if (now != original) GoSettings.applyProjectCore(project, original, now)
                check(GoSettings.coreDraft(project) == original)
            }
        }
        writeJson(traces.resolve("$activeCase-options.json"), mapOf("runId" to runId, "edits" to observed,
            "before" to before, "after" to after, "cancelPreserved" to true, "restored" to true))
    }

    private fun globalSettings() {
        val configuration = edt { GoSettingsConfigurable() }
        val sections = listOf("Tools", "Build", "Environment", "Editor", "Inlay hints", "Analyzers", "gopls", "Advanced")
        fun tabs(dialog: Dialog) = find<JTabbedPane>(dialog) { tab -> (0 until tab.tabCount).map(tab::getTitleAt) == sections }.singleOrNull()
        var pickers = emptyList<GoBrowsePicker>()
        withSettings(configuration, "GoTools.Acceptance.Settings", { dialog -> tabs(dialog) != null }) { dialog ->
            pickers = edt { GoAcceptanceGeometry.descendants(dialog).filterIsInstance<GoBrowsePicker>().toList() }
            check(pickers.isNotEmpty())
            val errors = mutableListOf<String>()
            for ((step, size) in sizes.withIndex()) {
                val (width, height) = size
                resize(dialog, width, height)
                errors.addAll(captureTabs("$activeCase-step$step-$width-$height", dialog))
            }
            edt {
                requireNotNull(tabs(dialog)).selectedIndex = sections.indexOf("Tools")
                val savedDebug = GoDebugOptions.read(GoSettings::get)
                for (label in listOf("Stop on entry", "Show package globals", "Hide system goroutines", "Show registers")) {
                    val box = find<JCheckBox>(dialog) { it.text == label }.single()
                    val original = box.isSelected
                    box.doClick()
                    check(configuration.isModified())
                    configuration.reset()
                    check(!configuration.isModified() && box.isSelected == original)
                }
                for ((label, invalid) in listOf("Stack depth" to "0", "String limit" to "65537")) {
                    val field = textFieldForLabel(dialog, label)
                    val original = field.text
                    field.text = invalid
                    try { configuration.apply(); error("Accepted invalid $label") }
                    catch (failure: com.intellij.openapi.options.ConfigurationException) {
                        check("Debugger" in failure.localizedMessage.orEmpty())
                    }
                    configuration.reset()
                    check(field.text == original && !configuration.isModified())
                }
                check(GoDebugOptions.read(GoSettings::get) == savedDebug)
            }
            val saved = GoSettings.enabled("semanticTokens")
            edt {
                requireNotNull(configuration.enableSearch("semantic highlighting")).run()
                check(tabs(dialog)?.selectedIndex == sections.indexOf("Editor"))
                val box = find<JCheckBox>(dialog) { it.text == "Semantic highlighting" }.single()
                box.doClick(); check(configuration.isModified())
                configuration.reset(); check(!configuration.isModified() && box.isSelected == saved)
            }
            check(GoSettings.enabled("semanticTokens") == saved)
            val hints = linkedMapOf("assignVariableTypes" to "Inferred variable types",
                "compositeLiteralFields" to "Composite literal fields", "compositeLiteralTypes" to "Composite literal types",
                "constantValues" to "Constant values", "functionTypeParameters" to "Generic type arguments",
                "ignoredError" to "Ignored errors", "parameterNames" to "Parameter names", "rangeVariableTypes" to "Range variable types")
            check(hints.keys == GoSettings.hintKeys.toSet())
            val beforeHints = hints.keys.associateWith(GoSettings::hintEnabled)
            edt { requireNotNull(tabs(dialog)).selectedIndex = sections.indexOf("Inlay hints") }
            for ((key, label) in hints) {
                val control = ui { find<JCheckBox>(dialog) { it.text == label }.single() }
                check(ui { control.isSelected == beforeHints.getValue(key) && !control.toolTipText.isNullOrBlank() })
                clickComponent(control)
                await("draft hint $key", 10) { edt { configuration.isModified() && control.isSelected != beforeHints.getValue(key) } }
                check(GoSettings.hintEnabled(key) == beforeHints.getValue(key))
                edt { configuration.reset(); check(!configuration.isModified() && control.isSelected == beforeHints.getValue(key)) }
            }
            screenshot("$activeCase-inlay-settings", null)
            check(hints.keys.associateWith(GoSettings::hintEnabled) == beforeHints)
            check(errors.isEmpty()) { errors.joinToString("\n") }
        }
        check(edt { pickers.all { it.disposed } }) { "Global settings retained native browse components after closing" }
        withRegisteredSettings("Go", { dialog -> tabs(dialog) != null }) { dialog ->
            val tab = ui { requireNotNull(tabs(dialog)) }
            val search = ui { find<com.intellij.ui.SearchTextField>(dialog) { true }.singleOrNull() }
                ?: error("Settings search control not found")
            ui { search.text = "CGO_ENABLED" }
            // Unique Go setting, not a generic editor option shared with other plugins.
            await("registered Go search result", 15) { ui { tab.isShowing && tab.selectedIndex == sections.indexOf("Build") } }
            ui { search.text = "" }
            await("registered Settings restored after clearing search", 15) { ui {
                val current = tabs(dialog) ?: return@ui false
                if (settingsLoading(dialog)) return@ui false
                if (current.selectedIndex != 0) { current.selectedIndex = 0; return@ui false }
                GoAcceptanceGeometry.semanticTargets(dialog).any { GoAcceptanceGeometry.hitTarget(dialog, it) }
            } }
            val problems = captureTabs("$activeCase-registered", dialog)
            check(problems.isEmpty()) { problems.joinToString("\n") }
        }
        // Inspect the platform-owned pages, not another Go-specific clone of
        // their controls. Record actual rendered labels for the visual audit.
        fun labels(component: Component): List<String> = GoAcceptanceGeometry.descendants(component).mapNotNull {
            when (it) {
                is JLabel -> it.text
                is AbstractButton -> it.text
                is com.intellij.ui.SimpleColoredComponent -> it.getCharSequence(true).toString()
                else -> null
            }?.takeIf { text -> text.isNotBlank() }
        }.toList()
        fun rowLabels(tree: JTree, row: Int): List<String> {
            val path = tree.getPathForRow(row) ?: return emptyList()
            return labels(tree.cellRenderer.getTreeCellRendererComponent(tree, path.lastPathComponent,
                tree.isRowSelected(row), tree.isExpanded(row), tree.model.isLeaf(path.lastPathComponent), row, false))
        }
        fun visionRow(dialog: Dialog): Pair<JTree, Int>? {
            for (tree in find<JTree>(dialog) { true }) {
                for (row in 0 until tree.rowCount) {
                    if (rowLabels(tree, row).any { it.trim().equals("Code Vision", ignoreCase = true) }) return tree to row
                }
            }
            return null
        }
        fun nativeLabels(dialog: Dialog): List<String> {
            val values = mutableListOf<String>()
            for (component in GoAcceptanceGeometry.descendants(dialog).filter { it.isShowing }) {
                when (component) {
                    is JLabel -> component.text?.let(values::add)
                    is AbstractButton -> component.text?.let(values::add)
                    is com.intellij.ui.SimpleColoredComponent -> values.add(component.getCharSequence(true).toString())
                    is JTree -> for (row in 0 until component.rowCount) values.addAll(rowLabels(component, row))
                    is JTable -> for (row in 0 until component.rowCount) for (col in 0 until component.columnCount) {
                        values.addAll(labels(component.prepareRenderer(component.getCellRenderer(row, col), row, col)))
                    }
                }
            }
            return values.filter { it.isNotBlank() }.distinct()
        }
        fun nativePage(name: String, expected: List<String>, suffix: String, vision: Boolean = false) {
            fun hasLabels(dialog: Dialog) = nativeLabels(dialog).let { values ->
                expected.all { label -> values.any { it.contains(label, ignoreCase = true) } }
            }
            withRegisteredSettings(name, { if (vision) visionRow(it) != null else hasLabels(it) }) { dialog ->
                if (vision) {
                    // Code Vision is a category inside Inlay Hints. Opening it
                    // as a top-level Configurable left the Go page selected.
                    ui {
                        val (tree, row) = requireNotNull(visionRow(dialog))
                        val path = requireNotNull(tree.getPathForRow(row))
                        tree.expandPath(path)
                        tree.selectionPath = path
                        tree.scrollPathToVisible(path)
                    }
                }
                try {
                    await("rendered $name controls", 15) { ui { hasLabels(dialog) } }
                } finally {
                    writeJson(traces.resolve("$activeCase-$suffix.json"), mapOf("runId" to runId,
                        "page" to name, "labels" to ui { nativeLabels(dialog) }))
                    screenshot("$activeCase-$suffix", null)
                }
            }
        }
        nativePage("Inlay Hints", listOf("Go usages", "Go implementations"), "native-code-vision", vision = true)
        nativePage("Actions on Save", listOf("Reformat code", "Optimize imports"), "native-actions-on-save")
    }

    /** Native declaration routing into the observed effective SDK, not a path
     * inferred from the configured executable or a manually opened destination. */
    private fun effectiveStdlibNavigation() {
        val file = openGoSource(); awaitEditorSession()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val manager = FileEditorManager.getInstance(project)
        val opened = edt { manager.openFiles.toSet() }
        val sdk = edt { requireNotNull(sync.snapshot.contexts.getValue(root.resolve("project").toRealPath()).toolchain) }
        val sdkRoot = requireNotNull(sdk.root).toRealPath()
        val targetPath = sdkRoot.resolve("src/fmt/print.go").toRealPath()
        val targetText = Files.readString(targetPath)
        val declaration = targetText.indexOf("func Println(") + "func ".length
        check(declaration >= "func ".length)
        val target = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(targetPath)) }
        try {
            val editor = edt {
                requireNotNull(manager.selectedTextEditor).also {
                    val call = it.document.text.lastIndexOf("fmt.Println(value())")
                    check(call >= 0 && FileDocumentManager.getInstance().getFile(it.document) == file)
                    it.caretModel.moveToOffset(call + "fmt.".length + 1)
                    it.contentComponent.requestFocusInWindow()
                }
            }
            check(edt { ActionManager.getInstance().getAction("GotoDeclaration") is GoDeclarationOrUsages })
            editorAction("GotoDeclaration", file, editor)
            await("declaration in effective GOROOT", 30) { edt {
                val selected = manager.selectedTextEditor
                selected != null && FileDocumentManager.getInstance().getFile(selected.document) == target &&
                    selected.caretModel.offset in declaration until declaration + "Println".length
            } }
            val row = edt {
                val selected = requireNotNull(manager.selectedTextEditor)
                val actual = requireNotNull(FileDocumentManager.getInstance().getFile(selected.document))
                val actualPath = Path.of(actual.path).toRealPath()
                check(actualPath == targetPath && selected.document.text == targetText && actual in manager.openFiles)
                val index = ProjectFileIndex.getInstance(project)
                check(index.isInLibrarySource(actual) && !index.isInContent(actual))
                mapOf("action" to "GotoDeclaration", "target" to sdkRoot.relativize(actualPath).toString().replace('\\', '/'),
                    "version" to sdk.version, "caret" to selected.caretModel.offset, "declaration" to declaration,
                    "librarySource" to index.isInLibrarySource(actual), "projectContent" to index.isInContent(actual))
            }
            writeJson(traces.resolve("$activeCase-h13.json"), row + mapOf("runId" to runId))
            screenshot("$activeCase-completed", null)
        } finally {
            edt { manager.openFiles.filter { it !in opened }.forEach { manager.closeFile(it) } }
            openGoSource(); awaitEditorSession()
        }
    }

    /** G03/L19-07: membership is determined by the actual go.work use list,
     * not by a lexical ancestor or directory discovered under content roots. */
    private fun activeWorkspaceOutsideUse() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val work = base.resolve("go.work")
        val member = base.resolve("r28-active-member")
        val outside = base.resolve("r28-outside-use")
        val baseline = edt { GoSettings.coreDraft(project) }
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val initial = edt { sync.snapshot.contexts.keys.toSet() }
        check(initial == setOf(base) && listOf(work, member, outside, base.resolve("go.work.sum")).none { Files.exists(it) })
        val rows = mutableListOf<Map<String, Any>>()
        val executions = mutableListOf<Map<String, Any>>()
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun policy(value: String) = edt {
            val old = GoSettings.coreDraft(project)
            val next = old.copy(local = old.local.copy(dependencyMode = GoDependencyMode.READONLY,
                environment = old.local.environment + ("GOWORK" to value)))
            if (next != old) GoSettings.applyProjectCore(project, next, old)
        }
        fun writeWork(include: Boolean) {
            Files.writeString(work, "go 1.23.0\n\nuse (\n .\n ./r28-active-member\n" +
                (if (include) " ./r28-outside-use\n" else "") + ")\n")
            refresh()
        }
        fun name(p: Path): String = base.relativize(p).toString().ifEmpty { "." }
        fun observe(phase: String, active: Boolean, included: Boolean, cleanup: Boolean = false) {
            val expectedMembers = if (included) setOf(base, member, outside) else setOf(base, member)
            val keys = if (cleanup) initial else if (active) setOf(work) + (if (included) emptySet() else setOf(outside)) else setOf(base, member, outside)
            val failed = active && !included
            await("active workspace outside use $phase", 180) { edt {
                val graph = sync.snapshot
                val main = graph.contexts[if (active) work else base]
                val rejected = graph.contexts[outside]
                val facts = graph.diagnosticReport.groups.filter { it.key.parameters.subtype == GoCauseSubtype.WORKSPACE_MEMBER }
                graph.contexts.keys == keys && !sync.packageRefreshPending() && sync.packagesCurrent() && graph.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    graph.status == (if (failed) GoResolutionStatus.PARTIAL else GoResolutionStatus.RESOLVED) && main != null && main.status == GoResolutionStatus.RESOLVED &&
                    main.members == (if (active) expectedMembers else setOf(base)) && main.mainPackages["example.invalid/acceptance"] == base &&
                    (if (failed) rejected != null && rejected.workspace == work && rejected.status in setOf(GoResolutionStatus.FAILED, GoResolutionStatus.STALE) &&
                        rejected.members == setOf(outside) && !rejected.completeBuildList && outside !in main.members && facts.size == 1 && facts.single().key.context == outside
                    else facts.isEmpty() && (cleanup || if (active) main.mainPackages["example.invalid/r28-outside-use"] == outside
                    else rejected != null && rejected.status == GoResolutionStatus.RESOLVED && rejected.mainPackages["example.invalid/r28-outside-use"] == outside)) &&
                    (cleanup || graph.owner(outside.resolve("main.go")) == outside)
            } }
            rows.add(edt {
                val graph = sync.snapshot
                val main = graph.contexts.getValue(if (active) work else base)
                mapOf("phase" to phase, "contexts" to graph.contexts.keys.map(::name).sorted(), "status" to graph.status.name,
                    "workspaceMembers" to if (active) main.members.map(::name).sorted() else emptyList<String>(),
                    "outsideStatus" to (if (active && included) main.status.name else graph.contexts[outside]?.status?.name ?: "ABSENT"),
                    "outsideInWorkspace" to (active && outside in main.members), "outsideDiagnostic" to graph.diagnosticReport.groups.any { it.key.parameters.subtype == GoCauseSubtype.WORKSPACE_MEMBER },
                    "owner" to if (cleanup) "ABSENT" else name(requireNotNull(graph.owner(outside.resolve("main.go")))),
                    "projection" to graph.nativeProjection.name, "primaryResolved" to (main.status == GoResolutionStatus.RESOLVED))
            })
            writeJson(traces.resolve("$activeCase-$phase-observed.json"), mapOf("runId" to runId, "observation" to rows.last()))
            screenshot("$activeCase-$phase", null)
        }
        fun run(phase: String, directory: Path, marker: String) {
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-$phase-run", expectedConsoleMarker = marker,
                customize = { cfg -> cfg.directory = directory.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true) },
                verify = { exit, console -> check(exit == 0 && marker in console); executions.add(mapOf("phase" to phase, "exit" to exit, "marker" to marker)) })
        }
        editorFixtureRestorationFailed = true
        try {
            for ((directory, id) in listOf(member to "active-member", outside to "outside-use")) {
                Files.createDirectory(directory)
                Files.writeString(directory.resolve("go.mod"), "module example.invalid/r28-$id\n\ngo 1.23.0\n")
                Files.writeString(directory.resolve("main.go"), "package main\nimport \"fmt\"\nfunc main(){fmt.Println(\"R28_WORKSPACE_$id\")}\n")
            }
            writeWork(false); policy(work.toString()); observe("outside", true, false)
            run("outside", member, "R28_WORKSPACE_active-member")
            writeWork(true); observe("included", true, true); awaitEditorSession()
            run("included", outside, "R28_WORKSPACE_outside-use")
            writeWork(false); observe("removed", true, false)
            policy("off"); observe("off", false, false); awaitEditorSession()
            run("off", outside, "R28_WORKSPACE_outside-use")
            policy(work.toString()); observe("active-again", true, false)
        } finally {
            Files.deleteIfExists(work); Files.deleteIfExists(base.resolve("go.work.sum"))
            check(member.toFile().deleteRecursively() && outside.toFile().deleteRecursively())
            edt { val current = GoSettings.coreDraft(project); if (current != baseline) GoSettings.applyProjectCore(project, baseline, current) }
            refresh(); observe("cleanup", false, false, cleanup = true); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-h14.json"), mapOf("runId" to runId, "phases" to rows, "executions" to executions,
            "settingsRestored" to (edt { GoSettings.coreDraft(project) } == baseline), "fixtureRemoved" to listOf(work, member, outside).none { Files.exists(it) }))
        screenshot("$activeCase-completed", null)
    }

    /** L19-03/G09: hold an actual Go HTTP request open, cancel the automatic
     * generation by switching off auto-sync, and verify no late publication.
     * The proxy never supplies any module bytes and never leaves loopback. */
    private fun slowProxyCancellation() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val consumer = base.resolve("r28-slow-consumer")
        val area = root.resolve("r28-slow-fixture")
        val baseline = edt { GoSettings.coreDraft(project) }
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        check(!Files.exists(area) && !Files.exists(consumer) && baseline.autoSync)
        val server = java.net.ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
        val stopping = AtomicBoolean(false)
        val held = java.util.concurrent.CountDownLatch(1)
        val disconnected = java.util.concurrent.CountDownLatch(1)
        val reply = AtomicBoolean(false)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val firstClosedWithoutReply = AtomicBoolean(false)
        val sockets = java.util.concurrent.ConcurrentLinkedQueue<java.net.Socket>()
        val workers = java.util.concurrent.ConcurrentLinkedQueue<Thread>()
        val serverFailure = AtomicReference<Throwable?>()
        val thread = Thread.ofVirtual().start {
            try {
                while (!stopping.get()) {
                    val socket = server.accept(); sockets.add(socket)
                    workers.add(Thread.ofVirtual().start {
                        var index = 0
                        var peerClosed = false
                        try {
                            socket.use {
                                socket.soTimeout = 5000
                                // Use the raw stream, not a buffered reader that can swallow the EOF observation.
                                val input = socket.getInputStream()
                                val header = StringBuilder()
                                while (!header.endsWith("\r\n\r\n")) {
                                    val c = input.read(); if (c < 0) return@use
                                    header.append(c.toChar()); check(header.length < 16384)
                                }
                                check(header.startsWith("GET /"))
                                index = requests.incrementAndGet()
                                if (index == 1) held.countDown()
                                socket.soTimeout = 250
                                // Hold every request, including subsequent requests
                                // made by gopls; only the first predates editor demand.
                                while (!stopping.get() && !reply.get()) {
                                    try { if (input.read() == -1) { peerClosed = true; break } }
                                    catch (_: java.net.SocketTimeoutException) { }
                                }
                                if (index == 1 && peerClosed && !reply.get() && !stopping.get()) {
                                    firstClosedWithoutReply.set(true); disconnected.countDown()
                                }
                                if (reply.get() && !peerClosed && !(index == 1 && firstClosedWithoutReply.get())) {
                                    socket.getOutputStream().apply { write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)); flush() }
                                }
                            }
                        } catch (e: java.net.SocketException) {
                            // Cancellation may reset rather than gracefully close the connection.
                            if (!stopping.get() && !reply.get() && index == 1) {
                                firstClosedWithoutReply.set(true); disconnected.countDown()
                            } else if (!stopping.get() && !reply.get() && index == 0) serverFailure.compareAndSet(null, e)
                        } catch (e: Throwable) { if (!stopping.get()) serverFailure.compareAndSet(null, e) }
                        finally { sockets.remove(socket) }
                    })
                }
            } catch (e: Throwable) { if (!stopping.get()) serverFailure.compareAndSet(null, e) }
        }
        val transitions = java.util.concurrent.ConcurrentLinkedQueue<String>()
        var unsubscribe: (() -> Unit)? = null
        var firstRequests = 0
        var afterCancel = 0
        var afterManual = 0
        var earlyNavigation = false
        var earlyCaret = -1
        var earlyDeclaration = -1
        var explicitExits = emptyList<Int>()
        var beforeDemandClients = -1
        val proxy = "http://127.0.0.1:${server.localPort}"
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun auto(enabled: Boolean) = edt {
            val old = GoSettings.coreDraft(project)
            GoSettings.applyProjectCore(project, old.copy(autoSync = enabled), old)
        }
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(area)
            edt {
                val next = baseline.copy(local = baseline.local.copy(dependencyMode = GoDependencyMode.MOD,
                    environment = baseline.local.environment + mapOf("GOPROXY" to proxy, "GOSUMDB" to "off", "GONOPROXY" to "none", "GOPRIVATE" to "", "GOWORK" to "off", "GOMODCACHE" to area.resolve("cache").toString())))
                GoSettings.applyProjectCore(project, next, baseline)
            }
            awaitEditorSession()
            val lastSettled = edt { sync.snapshot }
            val pending = Files.createDirectory(area.resolve("consumer"))
            Files.writeString(pending.resolve("go.mod"), "module example.invalid/r28-slow-consumer\n\ngo 1.23.0\n\nrequire example.invalid/r28-slow-dep v1.0.0\n")
            Files.writeString(pending.resolve("main.go"), "package main\nimport _ \"example.invalid/r28-slow-dep\"\nfunc main(){}\n")
            // No source editor demand when the slow graph generation starts.
            val clients = LspClientManager.getInstance(project)
            edt {
                FileEditorManager.getInstance(project).openFiles.forEach { FileEditorManager.getInstance(project).closeFile(it) }
                // Stop the pre-existing fixture session before introducing the
                // consumer. The first held request can only be the resolver.
                clients.stopClients(GoLspIntegrationProvider::class.java)
                unsubscribe = sync.observe { transitions.add(it.status.name) }
            }
            await("no prior Go client or editor demand", 30) { edt {
                clients.getClients(GoLspIntegrationProvider::class.java).isEmpty() && FileEditorManager.getInstance(project).openFiles.none(::isGoFile)
            } }
            Files.move(pending, consumer); refresh()
            await("actual held local proxy connection", 120) { held.count == 0L && edt { sync.packageRefreshPending() && sync.snapshot.status == GoResolutionStatus.RESOLVING } }
            firstRequests = requests.get()
            beforeDemandClients = edt { clients.getClients(GoLspIntegrationProvider::class.java).size }
            check(firstRequests >= 1 && beforeDemandClients == 0 && !reply.get())
            val source = openGoSource()
            // Demand must be served even while a real resolver command is blocked.
            await("LSP demand during held Go query", 45) { edt {
                LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).singleOrNull()?.initializeResult != null
            } }
            val editor = edt { requireNotNull(FileEditorManager.getInstance(project).selectedTextEditor).also {
                val call = it.document.text.lastIndexOf("fmt.Println(value())"); check(call >= 0)
                it.caretModel.moveToOffset(call + "fmt.Println(".length + 1)
            } }
            val target = edt { editor.document.text.indexOf("func value()") + "func ".length }
            check(target >= "func ".length)
            editorAction("GotoDeclaration", source, editor)
            await("useful LSP declaration while proxy held", 30) { edt { editor.caretModel.offset in target until target + "value".length } }
            earlyNavigation = edt { sync.packageRefreshPending() } && !reply.get() && disconnected.count == 1L
            check(earlyNavigation)
            earlyCaret = edt { editor.caretModel.offset }; earlyDeclaration = target
            writeJson(traces.resolve("$activeCase-held-observed.json"), mapOf("runId" to runId, "clientsBeforeDemand" to beforeDemandClients,
                "requestsBeforeDemand" to firstRequests, "replySent" to reply.get(), "pending" to edt { sync.packageRefreshPending() },
                "caret" to earlyCaret, "declaration" to earlyDeclaration))
            screenshot("$activeCase-held", null)
            auto(false)
            await("automatic resolver cancellation closes Go socket", 30) { disconnected.count == 0L && firstClosedWithoutReply.get() && edt { !sync.packageRefreshPending() } }
            afterCancel = requests.get()
            val settled = edt { sync.snapshot }
            check(settled === lastSettled && settled.status == GoResolutionStatus.RESOLVED)
            val transitionCount = transitions.size
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (System.nanoTime() < deadline) {
                check(edt { sync.snapshot === settled && !sync.packageRefreshPending() && !sync.packagesCurrent() })
                check(transitions.size == transitionCount && !reply.get())
                Thread.sleep(100)
            }
            writeJson(traces.resolve("$activeCase-cancelled-observed.json"), mapOf("runId" to runId, "requests" to afterCancel,
                "status" to settled.status.name, "retainedPrevious" to (settled === lastSettled), "socketClosedWithoutReply" to firstClosedWithoutReply.get(), "replySent" to reply.get(),
                "pending" to edt { sync.packageRefreshPending() }, "packagesCurrent" to sync.packagesCurrent(),
                "transitionsBefore" to transitionCount, "transitionsAfter" to transitions.size))
            screenshot("$activeCase-cancelled", null)
            // Release any remaining gopls requests with a real failure; only an
            // explicit resolver refresh may publish the failed context now.
            reply.set(true)
            val before = requests.get()
            edt { sync.request(explicit = true) }
            await("explicit refresh after cancellation", 180) { edt {
                val graph = sync.snapshot
                !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.PARTIAL &&
                    graph.contexts[base]?.status == GoResolutionStatus.RESOLVED && graph.diagnosticReport.groups.any {
                        it.key.context == consumer && it.key.cause == GoQueryCause.HTTP && it.key.parameters.httpStatus == 503
                    } && requests.get() > before
            } }
            afterManual = requests.get()
            explicitExits = edt { sync.snapshot.diagnosticReport.groups.filter {
                it.key.context == consumer && it.key.cause == GoQueryCause.HTTP && it.key.parameters.httpStatus == 503
            }.flatMap { it.occurrences }.map { requireNotNull(it.exitCode) } }
            check(explicitExits.isNotEmpty() && explicitExits.all { it != 0 })
            writeJson(traces.resolve("$activeCase-explicit-observed.json"), mapOf("runId" to runId, "requests" to afterManual,
                "cause" to "HTTP", "http" to 503, "exits" to explicitExits, "status" to sync.snapshot.status.name,
                "primary" to sync.snapshot.contexts.getValue(base).status.name))
            screenshot("$activeCase-explicit", null)
            serverFailure.get()?.let { throw IllegalStateException("Slow local fixture failed", it) }
        } finally {
            try {
                reply.set(true)
                check(consumer.toFile().deleteRecursively()); refresh()
                edt { val old = GoSettings.coreDraft(project); if (old != baseline) GoSettings.applyProjectCore(project, baseline, old) }
                awaitEditorSession(); check(area.toFile().deleteRecursively())
                edt { unsubscribe?.invoke() }
                editorFixtureRestorationFailed = false
            } finally {
                stopping.set(true); server.close(); sockets.forEach { runCatching { it.close() } }; thread.join(5000)
                workers.forEach { it.join(5000) }; check(!thread.isAlive && workers.none { it.isAlive })
            }
        }
        writeJson(traces.resolve("$activeCase-h14.json"), mapOf("runId" to runId, "heldRequests" to firstRequests,
            "cancelledRequests" to afterCancel, "explicitRequests" to afterManual, "earlyNavigation" to earlyNavigation,
            "clientsBeforeDemand" to beforeDemandClients, "earlyCaret" to earlyCaret, "earlyDeclaration" to earlyDeclaration, "explicitExits" to explicitExits,
            "socketClosedWithoutReply" to firstClosedWithoutReply.get(), "stableCancelledSeconds" to 3,
            "transitions" to transitions.toList(), "explicitCause" to "HTTP", "explicitHttp" to 503,
            "settingsRestored" to (edt { GoSettings.coreDraft(project) } == baseline), "recovered" to sync.snapshot.status.name,
            "serverStopped" to (!thread.isAlive && workers.none { it.isAlive }), "fixtureRemoved" to (!Files.exists(consumer) && !Files.exists(area))))
        screenshot("$activeCase-completed", null)
    }

    /** G11/G12: real local launcher selection, real checksum-verified module
     * cache, actual Go PATH switching and native stdlib navigation. The cached
     * toolchain is acquired by CI before launching the disposable IDE. */
    private fun configuredEffectiveToolchain() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val manifest = base.resolve("go.mod")
        val original = Files.readString(manifest)
        check(original.lineSequence().none { it.startsWith("toolchain ") })
        val baseline = edt { GoSettings.coreDraft(project) }
        val primary = requireNotNull(GoToolchain.configuredHome(GoSettings.projectConfiguration(project))).toRealPath()
        val secondary = Path.of(requireNotNull(System.getenv("GO_ACCEPTANCE_SECONDARY_HOME"))).toRealPath()
        val cacheFixture = Path.of(requireNotNull(System.getenv("GO_ACCEPTANCE_TOOLCHAIN_FIXTURE"))).toRealPath()
        check(cacheFixture.startsWith(root.toRealPath())) { "Toolchain cache must be a private sandbox copy" }
        val gopath = cacheFixture.resolve("gopath")
        val modcache = gopath.resolve("pkg/mod")
        val cached = Files.list(modcache.resolve("golang.org")).use { stream ->
            stream.filter { it.fileName.toString().startsWith("toolchain@v0.0.1-go1.27.5.") && Files.isDirectory(it) }.toList().single()
        }.toRealPath()
        val suffix = GoHost.current().executableSuffix
        check(setOf(primary, secondary, cached).size == 3 && listOf(primary, secondary, cached).zip(listOf("go1.27.5", "go1.26.0", "go1.27.5")).all { (home, version) ->
            Files.isExecutable(home.resolve("bin/go$suffix")) && Files.readAllLines(home.resolve("VERSION")).first() == version
        })
        val scratch = root.resolve("r28-toolchain-path")
        val probe = base.resolve("r28-runtime-version")
        val alias = scratch.resolve("go1.27.5$suffix")
        val secondaryLauncher = secondary.resolve("bin/go$suffix").toString()
        val parentPath = requireNotNull(GoToolchain.parentEnvironment()["PATH"])
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val editors = FileEditorManager.getInstance(project)
        val table = com.intellij.openapi.projectRoots.ProjectJdkTable.getInstance(project)
        val type = com.intellij.openapi.projectRoots.SdkType.findInstance(GoSdkType::class.java)
        val initialSdks = edt { table.allJdks.toSet() }
        val initialSdk = edt { com.intellij.openapi.roots.ProjectRootManager.getInstance(project).projectSdk }
        val initialGraph = edt { sync.snapshot.contexts.keys.toSet() }
        val initialTabs = edt { editors.openFiles.toSet() }
        var registered: com.intellij.openapi.projectRoots.Sdk? = null
        val rows = mutableListOf<Map<String, Any?>>()
        val executions = mutableListOf<Map<String, Any?>>()
        val offlineSumdb = "sum.golang.org http://127.0.0.1:1"
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun navigate(phase: String, home: Path): Map<String, Any?> {
            val file = openGoSource()
            val expected = home.resolve("src/fmt/print.go").toRealPath()
            val text = Files.readString(expected)
            val declaration = text.indexOf("func Println(") + "func ".length
            check(declaration >= "func ".length)
            val target = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(expected)) }
            try {
                val editor = edt { requireNotNull(editors.selectedTextEditor).also {
                    val call = it.document.text.lastIndexOf("fmt.Println(value())")
                    check(call >= 0 && FileDocumentManager.getInstance().getFile(it.document) == file)
                    it.caretModel.moveToOffset(call + "fmt.".length + 1)
                    it.contentComponent.requestFocusInWindow()
                } }
                editorAction("GotoDeclaration", file, editor)
                await("native stdlib navigation for $phase", 30) { edt {
                    val selected = editors.selectedTextEditor
                    selected != null && FileDocumentManager.getInstance().getFile(selected.document) == target &&
                        selected.caretModel.offset in declaration until declaration + "Println".length
                } }
                return edt {
                    val selected = requireNotNull(editors.selectedTextEditor)
                    val actual = requireNotNull(FileDocumentManager.getInstance().getFile(selected.document))
                    val index = ProjectFileIndex.getInstance(project)
                    check(Path.of(actual.path).toRealPath() == expected && selected.document.text == text && index.isInLibrarySource(actual) && !index.isInContent(actual))
                    mapOf("phase" to phase, "target" to expected.toString(), "caret" to selected.caretModel.offset,
                        "declaration" to declaration, "librarySource" to index.isInLibrarySource(actual), "projectContent" to index.isInContent(actual))
                }.also { screenshot("$activeCase-$phase-navigation", null) }
            } finally {
                edt { if (target !in initialTabs) editors.closeFile(target) }
                openGoSource(); awaitEditorSession()
            }
        }
        fun observe(phase: String, policy: String, expectedPolicy: String, home: Path, version: String, withAlias: Boolean, run: Boolean) {
            val before = edt { GoSettings.coreDraft(project) }
            // Avoid inherited Go root, GOENV and proxy ambiguity. The native SDK
            // remains the selected secondary installation in all seven phases.
            val draft = before.copy(selection = secondaryLauncher, local = before.local.copy(toolchain = policy,
                dependencyMode = GoDependencyMode.READONLY, environment = before.local.environment + mapOf(
                    "GOWORK" to "off", "GOROOT" to null, "GOENV" to "off", "GOFLAGS" to "", "GOPROXY" to "off",
                    "GOSUMDB" to offlineSumdb, "GOPRIVATE" to "", "GONOSUMDB" to "", "GONOPROXY" to "none", "GOINSECURE" to "",
                    "GOPATH" to gopath.toString(), "GOMODCACHE" to modcache.toString(),
                    "PATH" to (if (withAlias) scratch.toString() + java.io.File.pathSeparator else "") + parentPath)))
            if (draft != before) edt { GoSettings.applyProjectCore(project, draft, before) }
            await("configured/effective toolchain $phase", 180) { edt {
                val graph = sync.snapshot
                val context = graph.contexts[base]
                val sdk = com.intellij.openapi.roots.ProjectRootManager.getInstance(project).projectSdk
                GoSettings.coreDraft(project) == draft && sdk != null && sdk.homePath == secondary.toString() && sdk.versionString == "go1.26.0" &&
                    graph.contexts.keys == initialGraph && graph.status == GoResolutionStatus.RESOLVED && graph.nativeProjection == GoNativeProjectionStatus.CURRENT &&
                    !sync.packageRefreshPending() && sync.packagesCurrent() && context != null && context.toolchain?.let { it.root == home && it.version == version && it.policy == expectedPolicy } == true &&
                    context.effectiveEnvironment["GOPROXY"] == "off" && context.effectiveEnvironment["GOSUMDB"] == offlineSumdb
            } }
            awaitEditorSession()
            val config = GoSettings.projectConfiguration(project)
            val invocation = requireNotNull(GoToolchain.invocation(config))
            check(invocation.executable == secondaryLauncher && GoToolchain.configuredHome(config)?.toRealPath() == secondary)
            val row = edt {
                val graph = sync.snapshot
                val context = graph.contexts.getValue(base)
                val sdk = requireNotNull(com.intellij.openapi.roots.ProjectRootManager.getInstance(project).projectSdk)
                val modules = com.intellij.openapi.module.ModuleManager.getInstance(project).modules
                check(modules.isNotEmpty() && modules.all { com.intellij.openapi.roots.ModuleRootManager.getInstance(it).let { model -> model.isSdkInherited && model.sdk == sdk } })
                val standard = goProjectionBindings(graph, secondary).filter { it.source == GoSourceKind.STANDARD }.map { it.root.directory.toString() }.toSet()
                check(standard == setOf(home.resolve("src").toString()))
                val effective = requireNotNull(context.toolchain)
                mapOf("phase" to phase, "policy" to policy, "observedPolicy" to effective.policy, "configuredLauncher" to invocation.executable,
                    "configuredHome" to sdk.homePath, "configuredVersion" to sdk.versionString, "effectiveHome" to effective.root.toString(),
                    "effectiveVersion" to effective.version, "standardRoots" to standard.sorted(), "proxy" to context.effectiveEnvironment["GOPROXY"],
                    "sumdb" to context.effectiveEnvironment["GOSUMDB"], "status" to graph.status.name, "projection" to graph.nativeProjection.name,
                    "cacheSelected" to (effective.root == cached), "aliasSelected" to (effective.root == primary), "modules" to modules.size)
            }
            val navigation = if (run) navigate(phase, home) else null
            rows.add(row + mapOf("navigation" to navigation))
            writeJson(traces.resolve("$activeCase-$phase-observed.json"), mapOf("runId" to runId, "observation" to rows.last()))
            if (run) {
                val marker = "R28_TOOLCHAIN_$version"
                execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-$phase-run", expectedConsoleMarker = marker,
                    customize = { cfg -> cfg.directory = probe.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true) },
                    verify = { exit, console ->
                        check(exit == 0 && marker in console)
                        executions.add(mapOf("phase" to phase, "exit" to exit, "marker" to marker))
                    })
            }
            screenshot("$activeCase-$phase", null)
        }
        check(!Files.exists(scratch) && !Files.exists(probe))
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(scratch)
            Files.createDirectory(probe)
            Files.writeString(probe.resolve("main.go"), "package main\nimport (\"fmt\"; \"runtime\")\nfunc main(){fmt.Println(\"R28_TOOLCHAIN_\"+runtime.Version())}\n")
            edt {
                com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                    if (table.allJdks.none { it.sdkType is GoSdkType && it.homePath == secondary.toString() }) {
                        registered = table.createSdk("R28 effective-toolchain configured SDK", type).apply {
                            sdkModificator.apply { homePath = secondary.toString(); versionString = "go1.26.0"; commitChanges() }
                            table.addJdk(this)
                        }
                    }
                }
            }
            Files.writeString(manifest, original.trimEnd() + "\n\ntoolchain go1.27.5\n")
            refresh()
            observe("inherit", "inherit", "local", secondary, "go1.26.0", false, false)
            observe("local", "local", "local", secondary, "go1.26.0", false, true)
            observe("auto-cache", "auto", "auto", cached, "go1.27.5", false, true)
            observe("version-cache", "go1.27.5", "go1.27.5", cached, "go1.27.5", false, false)
            // The real installed toolchain is a PATH candidate. It takes
            // precedence over the existing Go-managed cache, even with +path.
            Files.createSymbolicLink(alias, primary.resolve("bin/go$suffix"))
            observe("path", "path", "path", primary, "go1.27.5", true, true)
            observe("version-path", "go1.27.5+path", "go1.27.5+path", primary, "go1.27.5", true, false)
            observe("auto-path", "auto", "auto", primary, "go1.27.5", true, false)
            Files.writeString(manifest, original); refresh()
            // Manifest-only transition with the same auto policy and same
            // configured SDK. Do not explicitly request a resolver refresh.
            observe("manifest-restored", "auto", "auto", secondary, "go1.26.0", true, false)
        } finally {
            Files.writeString(manifest, original)
            Files.deleteIfExists(probe.resolve("main.go")); Files.deleteIfExists(probe)
            Files.deleteIfExists(alias); Files.deleteIfExists(scratch)
            edt {
                editors.openFiles.filter { it !in initialTabs }.forEach { editors.closeFile(it) }
                val current = GoSettings.coreDraft(project)
                if (current != baseline) GoSettings.applyProjectCore(project, baseline, current)
            }
            refresh()
            await("effective-toolchain baseline restoration", 180) { edt {
                val graph = sync.snapshot
                GoSettings.coreDraft(project) == baseline && graph.contexts.keys == initialGraph && graph.status == GoResolutionStatus.RESOLVED &&
                    graph.nativeProjection == GoNativeProjectionStatus.CURRENT && !sync.packageRefreshPending() && sync.packagesCurrent() &&
                    graph.contexts.getValue(base).toolchain?.root == primary && com.intellij.openapi.roots.ProjectRootManager.getInstance(project).projectSdk == initialSdk
            } }
            edt { registered?.let { owned -> com.intellij.openapi.application.WriteAction.run<RuntimeException> { table.removeJdk(owned) } } }
            check(edt { table.allJdks.toSet() == initialSdks })
            openGoSource(); awaitEditorSession()
            check(Files.readString(manifest) == original && !Files.exists(probe) && !Files.exists(scratch))
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-h14.json"), mapOf("runId" to runId, "phases" to rows, "executions" to executions,
            "configuredHome" to secondary.toString(), "installedHome" to primary.toString(), "cachedHome" to cached.toString(),
            "settingsRestored" to (edt { GoSettings.coreDraft(project) } == baseline), "registryRestored" to (edt { table.allJdks.toSet() } == initialSdks),
            "manifestRestored" to (Files.readString(manifest) == original), "fixtureRemoved" to (!Files.exists(probe) && !Files.exists(scratch))))
        screenshot("$activeCase-completed", null)
    }

    /** Local module transport failures. No public host, disabled certificate
     * verification, synthetic Go diagnostic or modification of the host trust store. */
    private fun transportAndChecksumDiagnostics() {
        val base = root.resolve("project").toRealPath()
        val area = root.resolve("r28-transport-fixture")
        val consumer = base.resolve("r28-transport-consumer")
        val module = "example.invalid/r28-proxy-dep"; val version = "v1.0.0"
        val goodSum = "$module $version h1:1Mi1udKOaYIgYIplRIob2/6PfnJoxNbiNqv4PzFgack=\n" +
            "$module $version/go.mod h1:IwZk7QtEg2gcKptW9aOsdTvOTn6bANxoqhNYeJXU+FQ=\n"
        val badSum = goodSum.replace("1Mi1udKOaYIgYIplRIob2/6PfnJoxNbiNqv4PzFgack=", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
        val manifest = "module example.invalid/r28-transport-consumer\n\ngo 1.23.0\n\nrequire $module $version\n"
        val proxy = area.resolve("proxy")
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val baseline = edt { GoSettings.coreDraft(project) }
        val phases = mutableListOf<Map<String, Any?>>()
        val tlsConnections = java.util.concurrent.atomic.AtomicInteger()
        val stopping = AtomicBoolean(false)
        var tlsServer: javax.net.ssl.SSLServerSocket? = null
        var serverThread: Thread? = null
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun configure(address: String, phase: String) = edt {
            val old = GoSettings.coreDraft(project)
            val next = old.copy(local = old.local.copy(dependencyMode = GoDependencyMode.READONLY,
                environment = old.local.environment + mapOf("GOPROXY" to address, "GOMODCACHE" to area.resolve("cache-$phase").toString(),
                    "GOSUMDB" to "off", "GONOPROXY" to "none", "GOPRIVATE" to "", "GOINSECURE" to "", "GOWORK" to "off")))
            if (next != old) GoSettings.applyProjectCore(project, next, old)
        }
        fun failure(phase: String, cause: GoQueryCause, subtype: GoCauseSubtype?, prior: GoProjectSnapshot, sum: String) {
            await("actual local transport failure $phase", 180) { edt {
                val graph = sync.snapshot
                graph !== prior && !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.PARTIAL &&
                    graph.contexts[base]?.status == GoResolutionStatus.RESOLVED && graph.contexts[consumer]?.status in setOf(GoResolutionStatus.FAILED, GoResolutionStatus.PARTIAL, GoResolutionStatus.STALE) &&
                    graph.diagnosticReport.groups.any { it.key.context == consumer && it.key.cause == cause && it.key.parameters.subtype == subtype }
            } }
            val row = edt {
                val graph = sync.snapshot
                val groups = graph.diagnosticReport.groups.filter { it.key.context == consumer && it.key.cause == cause && it.key.parameters.subtype == subtype }
                val exits = groups.flatMap { it.occurrences }.map { requireNotNull(it.exitCode) }
                check(exits.isNotEmpty() && exits.all { it != 0 })
                check(Files.readString(consumer.resolve("go.mod")) == manifest && Files.readString(consumer.resolve("go.sum")) == sum)
                check(graph.contexts.getValue(consumer).dependencies.none { it.module.path == module && it.root != null })
                mapOf("phase" to phase, "cause" to cause.name, "subtype" to subtype?.name.orEmpty(), "exits" to exits,
                    "consumer" to graph.contexts.getValue(consumer).status.name, "primary" to graph.contexts.getValue(base).status.name,
                    "status" to graph.status.name, "tlsConnections" to tlsConnections.get(), "manifestsPreserved" to true)
            }
            phases.add(row)
            writeJson(traces.resolve("$activeCase-$phase-observed.json"), mapOf("runId" to runId, "observation" to row))
            screenshot("$activeCase-$phase", null)
        }
        openGoSource(); awaitEditorSession()
        check(!Files.exists(area) && !Files.exists(consumer))
        editorFixtureRestorationFailed = true
        try {
            val v = Files.createDirectories(proxy.resolve("$module/@v"))
            val depManifest = "module $module\n\ngo 1.23.0\n"
            val depSource = "package dep\nfunc Value() string { return \"R28_PROXY_CACHE\" }\n"
            Files.writeString(v.resolve("list"), "$version\n")
            Files.writeString(v.resolve("$version.mod"), depManifest)
            Files.writeString(v.resolve("$version.info"), "{\"Version\":\"$version\",\"Time\":\"2024-01-01T00:00:00Z\"}")
            java.util.zip.ZipOutputStream(Files.newOutputStream(v.resolve("$version.zip"))).use { zip ->
                for ((name, text) in listOf("go.mod" to depManifest, "dep.go" to depSource)) {
                    zip.putNextEntry(java.util.zip.ZipEntry("$module@$version/$name")); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry()
                }
            }
            val pending = Files.createDirectory(area.resolve("pending"))
            Files.writeString(pending.resolve("go.mod"), manifest)
            Files.writeString(pending.resolve("go.sum"), badSum)
            Files.writeString(pending.resolve("main.go"), "package main\nimport (\"fmt\"; dep \"$module\")\nfunc main(){fmt.Println(dep.Value())}\n")
            configure(proxy.toUri().toString(), "checksum")
            val before = sync.snapshot
            Files.move(pending, consumer); refresh()
            failure("checksum", GoQueryCause.CHECKSUM, null, before, badSum)
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-checksum-run", expectedExit = null,
                expectedConsoleMarker = "checksum mismatch", customize = { cfg ->
                    cfg.directory = consumer.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
                }, verify = { exit, console -> check(exit != 0 && "R28_PROXY_CACHE" !in console && Files.readString(consumer.resolve("go.sum")) == badSum) })
            // Generate an isolated self-signed leaf with the correct IP SAN;
            // the failure must be unknown CA, not hostname mismatch.
            val keystore = area.resolve("fixture.p12")
            val password = "r28-fixture-only"
            val keytoolName = "keytool${GoHost.current().executableSuffix}"
            val keytool = listOfNotNull(System.getProperty("java.home"), System.getenv("JAVA_HOME"))
                .map { Path.of(it, "bin", keytoolName) }.first { Files.isExecutable(it) }
            val generate = ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-dname", "CN=R28 isolated fixture", "-ext", "SAN=ip:127.0.0.1", "-storetype", "PKCS12",
                "-keystore", keystore.toString(), "-storepass", password, "-keypass", password, "-noprompt")
                .redirectErrorStream(true).redirectOutput(area.resolve("keytool.log").toFile()).start()
            if (!generate.waitFor(30, TimeUnit.SECONDS)) { generate.destroyForcibly(); error("Fixture certificate creation timed out") }
            check(generate.exitValue() == 0)
            val keys = java.security.KeyStore.getInstance("PKCS12")
            Files.newInputStream(keystore).use { keys.load(it, password.toCharArray()) }
            val km = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm())
            km.init(keys, password.toCharArray())
            val tls = javax.net.ssl.SSLContext.getInstance("TLS"); tls.init(km.keyManagers, null, null)
            val server = tls.serverSocketFactory.createServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1")) as javax.net.ssl.SSLServerSocket
            tlsServer = server
            val port = server.localPort
            serverThread = Thread.ofVirtual().start {
                while (!stopping.get()) {
                    try {
                        (server.accept() as javax.net.ssl.SSLSocket).use { client ->
                            tlsConnections.incrementAndGet(); client.soTimeout = 5000
                            try { client.startHandshake() } catch (_: java.io.IOException) { /* Go must reject this untrusted certificate. */ }
                        }
                    } catch (e: java.io.IOException) { if (!stopping.get()) throw e }
                }
            }
            val checksum = sync.snapshot
            Files.writeString(consumer.resolve("go.sum"), goodSum)
            configure("https://127.0.0.1:$port", "tls"); refresh()
            failure("tls", GoQueryCause.TLS, GoCauseSubtype.UNKNOWN_CA, checksum, goodSum)
            check(tlsConnections.get() > 0)
            stopping.set(true); server.close(); requireNotNull(serverThread).join(5000); check(!requireNotNull(serverThread).isAlive)
            val untrusted = sync.snapshot
            configure("http://127.0.0.1:$port", "refused")
            failure("refused", GoQueryCause.CONNECTIVITY, GoCauseSubtype.REFUSED, untrusted, goodSum)
            val refused = sync.snapshot
            configure(proxy.toUri().toString(), "recovered")
            await("actual transport recovery", 180) { edt {
                val graph = sync.snapshot
                graph !== refused && !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                    graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.diagnosticReport.groups.isEmpty() &&
                    graph.contexts[consumer]?.dependencies?.singleOrNull { it.module.path == module }?.source == GoSourceKind.CACHE
            } }
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-recovered-run", expectedConsoleMarker = "R28_PROXY_CACHE", customize = { cfg ->
                cfg.directory = consumer.toString(); cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, console -> check(exit == 0 && "R28_PROXY_CACHE" in console && Files.readString(consumer.resolve("go.sum")) == goodSum) })
            writeJson(traces.resolve("$activeCase-h13.json"), mapOf("runId" to runId, "phases" to phases,
                "recovered" to sync.snapshot.status.name, "remainingDiagnostics" to sync.snapshot.diagnosticReport.groups.size))
            screenshot("$activeCase-completed", null)
        } finally {
            stopping.set(true); tlsServer?.close(); serverThread?.join(5000); check(serverThread?.isAlive != true)
            check(consumer.toFile().deleteRecursively()); refresh()
            edt { val old = GoSettings.coreDraft(project); if (old != baseline) GoSettings.applyProjectCore(project, baseline, old) }
            openGoSource(); awaitEditorSession(); editorFixtureRestorationFailed = false
        }
    }

    /** Real native Run against independent, outside and workspace contexts, and
     * a deliberate ambiguity which must not choose an arbitrary first member. */
    private fun nativeRunContextSelection() {
        val base = root.resolve("project").toRealPath()
        val nested = base.resolve("r28-run-context")
        val outside = root.resolve("r28-run-context-outside")
        val work = base.resolve("go.work"); val workSum = base.resolve("go.work.sum")
        val baseline = edt { GoSettings.coreDraft(project) }
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val rows = mutableListOf<Map<String, Any>>()
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun configure(policy: String) = edt {
            val old = GoSettings.coreDraft(project)
            val next = old.copy(local = old.local.copy(environment = old.local.environment + mapOf("GOWORK" to policy)))
            if (next != old) GoSettings.applyProjectCore(project, next, old)
        }
        fun settled(members: Set<Path>, workspace: Boolean) {
            await("native context selection fixture settled", 180) { edt {
                val graph = sync.snapshot
                !sync.packageRefreshPending() && sync.packagesCurrent() && graph.status == GoResolutionStatus.RESOLVED &&
                    graph.nativeProjection == GoNativeProjectionStatus.CURRENT && graph.workspaceRoots == members &&
                    graph.contexts.values.any { it.workspace != null } == workspace
            } }
        }
        fun create(dir: Path, label: String) {
            Files.createDirectory(dir)
            Files.writeString(dir.resolve("go.mod"), "module example.invalid/$label\n\ngo 1.23.0\n")
            Files.writeString(dir.resolve("main.go"), "package main\nimport (\"os\";\"fmt\")\nfunc main(){p,e:=os.Getwd();if e!=nil{panic(e)};if e=os.WriteFile(\"cwd.txt\",[]byte(p),0600);e!=nil{panic(e)};fmt.Println(\"R28_CONTEXT_$label\")}\n")
        }
        fun runTarget(phase: String, dir: Path, kind: GoTargetKind, target: String, cwd: String, expected: String) {
            val marker = dir.resolve("cwd.txt"); Files.deleteIfExists(marker)
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-$phase", expectedConsoleMarker = expected, customize = { cfg ->
                cfg.targetKind = kind; cfg.target = target; cfg.directory = cwd; cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, console ->
                val actual = Path.of(Files.readString(marker)).toRealPath()
                check(exit == 0 && expected in console && actual == dir.toRealPath())
                rows.add(mapOf("phase" to phase, "kind" to kind.name, "exit" to exit, "marker" to expected, "cwd" to root.relativize(actual).toString().replace('\\', '/')))
            })
        }
        // F02: invoke the registered context actions with real VFS selections,
        // then observe the native temporary configuration and actual child exit.
        fun runContextAction(id: String, selection: Path, dir: Path, marker: Path, kind: GoExecutionKind, gutter: Boolean = false,
                             expectedPackage: String = "example.invalid/nested") {
            Files.deleteIfExists(marker)
            val exit = AtomicReference<Int?>()
            val handler = AtomicReference<ProcessHandler?>()
            val launched = AtomicReference<GoExecutionConfiguration?>()
            val connection = project.messageBus.connect()
            val previous = edt { RunManager.getInstance(project).selectedConfiguration }
            var settings: com.intellij.execution.RunnerAndConfigurationSettings? = null
            fun matches(env: ExecutionEnvironment): GoExecutionConfiguration? = (env.runProfile as? GoExecutionConfiguration)
                ?.takeIf { it.kind == kind && it.local.pickedPackage?.directory == dir.toString() && it.target == expectedPackage }
            try {
                connection.subscribe(ExecutionManager.EXECUTION_TOPIC, object : ExecutionListener {
                    override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                        val cfg = matches(env) ?: return
                        launched.set(cfg); handler.set(processHandler)
                    }
                    override fun processTerminated(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler, exitCode: Int) {
                        if (matches(env) != null) { handler.set(processHandler); exit.set(exitCode) }
                    }
                })
                val before = edt { RunManager.getInstance(project).tempConfigurationsList.toSet() }
                if (gutter) {
                    val file = edt { requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(selection)) }
                    try {
                        clickRunGutter(file, "main", "Run Go application", "main", com.intellij.icons.AllIcons.RunConfigurations.TestState.Run)
                    } catch (failure: Throwable) {
                        runCatching { screenshot("$activeCase-main-before-cleanup", null) }
                        runCatching {
                            val state = edt {
                                val sync = project.getService(GoLibrarySynchronizer::class.java)
                                val editor = FileEditorManager.getInstance(project).selectedTextEditor
                                mapOf("document" to editor?.let { FileDocumentManager.getInstance().getFile(it.document)?.path },
                                    "showing" to editor?.contentComponent?.isShowing,
                                    "gutter" to editor?.markupModel?.allHighlighters?.filter { it.isValid }?.mapNotNull { it.gutterIconRenderer?.tooltipText },
                                    "packagesCurrent" to sync.packagesCurrent(), "status" to sync.snapshot.status.name,
                                    "target" to goContextTarget(project, file, false, requireSource = true)?.toString(),
                                    "contexts" to sync.snapshot.currentContexts.map { context ->
                                        mapOf("key" to context.key.toString(), "sourceFiles" to context.mainSourceFiles.entries.associate { it.key.toString() to it.value.sorted() },
                                            "packageNames" to context.mainPackageNames.entries.associate { it.key.toString() to it.value.sorted() })
                                    })
                            }
                            val client = goRunningClient(project)
                            val identifier = client?.getDocumentIdentifier(file)
                            val symbols = if (client != null && identifier != null) runCatching {
                                client.sendRequestSync(2500) { it.textDocumentService.documentSymbol(org.eclipse.lsp4j.DocumentSymbolParams(identifier)) }
                                    ?.take(32)?.map { it.toString() }
                            }.fold({ it }, { listOf(it.toString()) }) else null
                            writeJson(traces.resolve("$activeCase-main-gutter-failure.json"), mapOf("runId" to runId,
                                "state" to state, "clientState" to client?.state?.toString(), "uri" to identifier?.uri, "symbols" to symbols))
                        }
                        throw failure
                    }
                } else edt {
                    val file = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(selection))
                    val action = requireNotNull(ActionManager.getInstance().getAction(id))
                    val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project)
                        .add(CommonDataKeys.VIRTUAL_FILE, file).build()
                    val event = AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
                    action.update(event)
                    check(event.presentation.isEnabledAndVisible) { "Missing context action $id for $selection" }
                    action.actionPerformed(event)
                }
                await("context configuration $id", 15) { edt { RunManager.getInstance(project).tempConfigurationsList.any { it !in before } } }
                edt {
                    val manager = RunManager.getInstance(project)
                    settings = manager.tempConfigurationsList.single { it !in before }
                    val config = requireNotNull(settings).configuration as GoExecutionConfiguration
                    check(manager.selectedConfiguration === settings && config.kind == kind && !config.shareIntent)
                    check(config.directory == dir.toString() && config.target == expectedPackage &&
                        config.local.pickedPackage == GoPickedPackage(config.target, dir.toString(), ""))
                }
                await("context action $id terminated", 180) { exit.get() != null }
                check(exit.get() == 0 && launched.get() != null && Files.isRegularFile(marker))
                if (gutter) check(Files.readString(marker) == "GO_ACCEPTANCE_RUN")
                // The filter belongs to the actual handler and uses the resolved launch cwd.
                edt {
                    val process = handler.get() as GoNativeExecution
                    val relative = "./main.go:1:1: Go diagnostic"
                    val link = process.consoleFilter.applyFilter(relative, relative.length)?.firstHyperlinkInfo
                        as? com.intellij.execution.filters.FileHyperlinkInfo
                    val source = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(dir.resolve("main.go")))
                    check(link?.descriptor?.file == source)
                }
            } finally {
                handler.get()?.takeUnless { it.isProcessTerminated }?.let { running ->
                    edt { running.destroyProcess() }; check(running.waitFor(15000))
                }
                connection.disconnect()
                edt {
                    val manager = RunManager.getInstance(project)
                    settings?.let { manager.removeConfiguration(it) }
                    manager.selectedConfiguration = previous
                }
                Files.deleteIfExists(marker)
            }
        }
        openGoSource(); awaitEditorSession()
        check(listOf(nested, outside, work, workSum).none { Files.exists(it) })
        editorFixtureRestorationFailed = true
        try {
            configure("off"); settled(setOf(base), false)
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-unique-root", customize = { cfg ->
                cfg.directory = ""; cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, _ ->
                check(exit == 0 && Files.readString(base.resolve("run-marker.txt")) == "GO_ACCEPTANCE_RUN")
                rows.add(mapOf("phase" to "unique-root", "kind" to "PACKAGE", "exit" to exit, "marker" to "GO_ACCEPTANCE_RUN", "cwd" to "project"))
            })
            runContextAction("OpenIDETools.GoRunPackage", base.resolve("main.go"), base, base.resolve("run-marker.txt"),
                GoExecutionKind.BUILD, gutter = true, expectedPackage = "example.invalid/acceptance")
            create(nested, "nested"); create(outside, "outside")
            val testSource = nested.resolve("context_test.go")
            Files.writeString(testSource, "package main\nimport (\"os\";\"testing\")\nfunc TestContext(t *testing.T){if err:=os.WriteFile(\"test-context.txt\",[]byte(\"ok\"),0600);err!=nil{t.Fatal(err)}}\n")
            refresh(); settled(setOf(base, nested), false)
            runContextAction("OpenIDETools.GoRunPackage", nested, nested, nested.resolve("cwd.txt"), GoExecutionKind.BUILD)
            runContextAction("OpenIDETools.GoTestPackage", testSource, nested, nested.resolve("test-context.txt"), GoExecutionKind.TEST)
            runTarget("independent-explicit", nested, GoTargetKind.PACKAGE, ".", nested.toString(), "R28_CONTEXT_nested")
            runTarget("outside-absolute", outside, GoTargetKind.DIRECTORY, outside.toString(), "", "R28_CONTEXT_outside")
            Files.deleteIfExists(nested.resolve("cwd.txt")); Files.deleteIfExists(outside.resolve("cwd.txt"))
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-ambiguous", expectedExit = null,
                expectedConsoleMarker = "no unique Go module context", customize = { cfg -> cfg.directory = ""; cfg.captureIntent(cfg.local, resetMissingBinding = true) },
                verify = { exit, console ->
                    check(exit != 0 && "R28_CONTEXT_" !in console && !Files.exists(base.resolve("run-marker.txt")) && !Files.exists(nested.resolve("cwd.txt")) && !Files.exists(outside.resolve("cwd.txt")))
                    rows.add(mapOf("phase" to "ambiguous", "kind" to "PACKAGE", "exit" to exit, "marker" to "", "cwd" to ""))
                })
            Files.writeString(work, "go 1.23.0\nuse (\n .\n ./r28-run-context\n ../r28-run-context-outside\n)\n")
            configure("auto"); refresh(); settled(setOf(base, nested, outside), true)
            runTarget("workspace-outside", outside, GoTargetKind.PACKAGE, ".", outside.toString(), "R28_CONTEXT_outside")
            runTarget("workspace-relative", nested, GoTargetKind.DIRECTORY, "r28-run-context", "", "R28_CONTEXT_nested")
            writeJson(traces.resolve("$activeCase-h13.json"), mapOf("runId" to runId, "phases" to rows))
            screenshot("$activeCase-completed", null)
        } finally {
            val retained = edt { project.getService(GoLibraryProjection::class.java).libraries }
            Files.deleteIfExists(work); Files.deleteIfExists(workSum); check(nested.toFile().deleteRecursively() && outside.toFile().deleteRecursively()); refresh()
            edt {
                // The external workspace root is outside the project refresh.
                requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root)).refresh(false, false)
                check(retained.all { lib -> lib.getSourceRoots().all { it.isValid && it.isDirectory } })
                check(GoAdditionalLibraries().getAdditionalProjectLibraries(project).all { lib -> lib.sourceRoots.all { it.isValid } })
            }
            edt { val old = GoSettings.coreDraft(project); if (old != baseline) GoSettings.applyProjectCore(project, baseline, old) }
            openGoSource(); awaitEditorSession(); editorFixtureRestorationFailed = false
        }
    }

    /** Registered native manifest actions with a real PSI directory. Only the
     * selection provider is supplied by the harness; dialogs and writes are real. */
    private fun nativeManifestActions() {
        val base = root.resolve("project").toRealPath()
        val moduleDir = base.resolve("r28-new-manifest-module")
        val workDir = base.resolve("r28-new-manifest-work")
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val selected = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val phases = mutableListOf<Map<String, Any>>()
        val moduleId = "OpenIDETools.GoNewModuleManifest"
        val workId = "OpenIDETools.GoNewWorkspaceManifest"
        fun refresh() = edt { requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true) }
        fun event(id: String, dir: Path): Pair<com.intellij.openapi.actionSystem.AnAction, AnActionEvent> = edt {
            val vf = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir))
            val psi = requireNotNull(com.intellij.psi.PsiManager.getInstance(project).findDirectory(vf))
            val view = object : com.intellij.ide.IdeView {
                override fun getDirectories(): Array<com.intellij.psi.PsiDirectory> = arrayOf(psi)
                override fun getOrChooseDirectory(): com.intellij.psi.PsiDirectory = psi
                override fun selectElement(element: com.intellij.psi.PsiElement) { selected.add(requireNotNull((element as? com.intellij.psi.PsiFile ?: element.containingFile)?.virtualFile).name) }
            }
            val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project)
                .add(com.intellij.openapi.actionSystem.LangDataKeys.IDE_VIEW, view).build()
            val action = requireNotNull(ActionManager.getInstance().getAction(id))
            action to AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
        }
        fun available(id: String, dir: Path): Boolean {
            val (action, e) = event(id, dir)
            return edt { action.update(e); e.presentation.isEnabled && e.presentation.isVisible }
        }
        fun prompt(dialog: Dialog, text: String?, phase: String) {
            if (text != null) ui { find<JTextField>(dialog) { it.isShowing && it.isEditable }.single().text = text }
            clickWorkspacePreview(dialog, if (text == null) "Cancel" else "OK", phase)
            await("manifest prompt completed $phase", 15) { ui { !dialog.isShowing } }
        }
        fun invoke(id: String, dir: Path, values: List<String?>, phase: String) {
            check(available(id, dir))
            val (action, e) = event(id, dir)
            val existing = visibleWindows()
            val task = postModal { action.actionPerformed(e) }
            try {
                for ((i, value) in values.withIndex()) {
                    val title = if (id == moduleId) "New Go Module" else "New Go Workspace File"
                    val dialog = awaitDialog(title, existing, ready = { window -> find<JTextField>(window) { it.isShowing && it.isEditable }.size == 1 })
                    activeDialog = dialog
                    if (i == values.lastIndex) screenshot("$activeCase-$phase", null)
                    prompt(dialog, value, "$phase-$i")
                }
                task.get(30, TimeUnit.SECONDS)
                awaitNonModal()
            } catch (failure: Throwable) {
                runCatching { screenshot("$activeCase-$phase-failure", null) }
                runCatching { recoverWindows(existing) }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            } finally { activeDialog = null }
        }
        fun rootManifests(): Map<String, String> = listOf("go.mod", "go.sum", "go.work", "go.work.sum").associateWith { name ->
            val path = base.resolve(name)
            if (!Files.exists(path)) "absent" else java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)))
        }
        fun nativeModules() = edt { com.intellij.openapi.module.ModuleManager.getInstance(project).modules.toSet() }
        openGoSource(); awaitEditorSession()
        // U08 intentionally leaves the populated workspace for later UI cases.
        // Do not delete it or add the new test module to its membership. Resolve
        // the new module independently, without using the workspace vendor tree.
        val baseline = edt { GoSettings.coreDraft(project) }
        val originalManifests = rootManifests()
        val originalModules = nativeModules()
        val originalGraph = edt { sync.snapshot.contexts.mapValues { (_, c) -> c.workspace to c.members } }
        val independent = baseline.copy(local = baseline.local.copy(dependencyMode = GoDependencyMode.READONLY,
            environment = baseline.local.environment + ("GOWORK" to "off")))
        check(!Files.exists(moduleDir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) { "Unexpected existing U33 module directory: $moduleDir" }
        check(!Files.exists(workDir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) { "Unexpected existing U33 workspace directory: $workDir" }
        writeJson(traces.resolve("$activeCase-baseline.json"), mapOf("runId" to runId, "rootManifests" to originalManifests))
        var moduleOwned = false
        var workOwned = false
        var effectiveWork = ""
        var effectiveMode = ""
        editorFixtureRestorationFailed = true
        try {
            edt { if (independent != baseline) GoSettings.applyProjectCore(project, independent, baseline) }
            awaitEditorSession()
            await("manifest action independent context", 180) { edt {
                val context = sync.snapshot.contexts[base]
                !sync.packageRefreshPending() && sync.packagesCurrent() && context?.status == GoResolutionStatus.RESOLVED &&
                    context.workspace == null && context.effectiveEnvironment["GOWORK"] == "off" &&
                    GoSettings.projectConfiguration(project).dependencyMode == GoDependencyMode.READONLY
            } }
            effectiveWork = edt { sync.snapshot.contexts.getValue(base).effectiveEnvironment.getValue("GOWORK") }
            effectiveMode = edt { GoSettings.projectConfiguration(project).dependencyMode.name }
            check(rootManifests() == originalManifests) { "Independent fixture setup changed root manifests" }
            Files.createDirectory(moduleDir); moduleOwned = true
            Files.createDirectory(workDir); workOwned = true
            refresh()
            val module = moduleDir.resolve("go.mod"); val work = workDir.resolve("go.work")
            invoke(moduleId, moduleDir, listOf("example.invalid/r28-created-action", null), "cancel-module")
            check(!Files.exists(module) && selected.isEmpty()); phases.add(mapOf("phase" to "cancel-module", "exists" to false, "selected" to ""))
            invoke(moduleId, moduleDir, listOf("example.invalid/r28-created-action", "1.23.0"), "create-module")
            await("native module creation and selection", 45) { Files.isRegularFile(module) && selected.toList() == listOf("go.mod") }
            val moduleText = Files.readString(module); check(moduleText == "module example.invalid/r28-created-action\n\ngo 1.23.0\n")
            await("created manifest resolved", 180) { edt {
                val context = sync.snapshot.contexts[moduleDir]
                !sync.packageRefreshPending() && sync.packagesCurrent() && context?.status == GoResolutionStatus.RESOLVED &&
                    context.workspace == null && context.members == setOf(moduleDir) && context.effectiveEnvironment["GOWORK"] == "off"
            } }
            check(!available(moduleId, moduleDir) && Files.readString(module) == moduleText && rootManifests() == originalManifests)
            phases.add(mapOf("phase" to "create-module", "text" to moduleText, "selected" to selected.last(), "duplicateEnabled" to false,
                "resolved" to sync.snapshot.contexts.getValue(moduleDir).status.name))
            invoke(workId, workDir, listOf(null), "cancel-workspace")
            check(!Files.exists(work) && selected.toList() == listOf("go.mod")); phases.add(mapOf("phase" to "cancel-workspace", "exists" to false, "selected" to ""))
            invoke(workId, workDir, listOf("1.23.0"), "create-workspace")
            await("native workspace creation and selection", 45) { Files.isRegularFile(work) && selected.toList() == listOf("go.mod", "go.work") }
            val workText = Files.readString(work)
            check(workText == "go 1.23.0\n" && !available(workId, workDir) && !Files.exists(workDir.resolve("go.mod")))
            phases.add(mapOf("phase" to "create-workspace", "text" to workText, "selected" to selected.last(), "duplicateEnabled" to false))
            check(rootManifests() == originalManifests) { "Manifest actions changed existing root manifests" }
            check(nativeModules() == originalModules)
            screenshot("$activeCase-completed", null)
        } finally {
            // Restore both stores even if fixture removal fails. Never remove a
            // pre-existing directory; ownership begins only after create succeeds.
            try {
                val moduleRemoved = !moduleOwned || moduleDir.toFile().deleteRecursively()
                val workRemoved = !workOwned || workDir.toFile().deleteRecursively()
                refresh()
                check(moduleRemoved && workRemoved) { "Could not remove U33 fixture directories" }
            } finally {
                edt { val old = GoSettings.coreDraft(project); if (old != baseline) GoSettings.applyProjectCore(project, baseline, old) }
            }
            openGoSource(); awaitEditorSession()
            await("manifest action baseline graph restored", 180) { edt {
                sync.packagesCurrent() && !sync.packageRefreshPending() &&
                    sync.snapshot.contexts.mapValues { (_, c) -> c.workspace to c.members } == originalGraph
            } }
            check(edt { GoSettings.coreDraft(project) == baseline }) { "U33 settings were not restored" }
            check(rootManifests() == originalManifests) { "U33 changed original manifests" }
            check(nativeModules() == originalModules)
            check(!Files.exists(moduleDir) && !Files.exists(workDir))
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-h13.json"), mapOf("runId" to runId, "phases" to phases,
            "rootPreserved" to true, "nativeModulesPreserved" to true, "rootManifestsBefore" to originalManifests,
            "rootManifestsAfter" to rootManifests(), "effectiveGowork" to effectiveWork, "dependencyMode" to effectiveMode,
            "settingsRestored" to true, "graphRestored" to true, "fixtureRemoved" to true))
    }

    /** Exercise the production configurable's validation boundary from its real
     * Settings UI for every owned top-level gopls key, not just a parser test. */
    /** Real Go precedence: GOENV is consulted only when the explicit GOFLAGS
     * environment does not supply a value. The last compile-only flag wins
     * in Build, while Test gets coverage instrumentation and Tool gets no
     * synthetic flags. No new resolver or mocked Go process. */
    private fun nativeGoenvBuildTestFlags() {
        openGoSource(); awaitEditorSession()
        val base = root.resolve("project").toRealPath()
        val fixture = base.resolve("r28-h15-flags")
        val envFile = root.resolve("r28-h15-goenv")
        val baseline = edt { GoSettings.coreDraft(project) }
        val goenvFlag = "-ldflags=-X=main.r28Value=fromgoenv"
        val runEnvFlag = "-ldflags=-X=main.r28Value=fromrunenv"
        val buildFlags = listOf("-ldflags=-X=main.r28Value=fromproject", "-cover")
        val next = baseline.copy(local = baseline.local.copy(environment = baseline.local.environment +
            mapOf("GOENV" to envFile.toString(), "GOFLAGS" to null), buildFlags = buildFlags))
        val rows = mutableListOf<Map<String, Any>>()
        var intents: Map<String, List<String>> = emptyMap()
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        check(!Files.exists(fixture) && !Files.exists(envFile))
        editorFixtureRestorationFailed = true
        try {
            Files.createDirectory(fixture)
            Files.writeString(envFile, "GOFLAGS=$goenvFlag\n")
            Files.writeString(fixture.resolve("main.go"), """
                package main
                import "fmt"
                var r28Value = "default"
                func main() { fmt.Println("R28_FLAGS_VALUE=" + r28Value) }
            """.trimIndent() + "\n")
            Files.writeString(fixture.resolve("main_test.go"), """
                package main
                import ("fmt"; "testing")
                func TestR28Coverage(t *testing.T) {
                    if testing.CoverMode() != "set" { t.Fatalf("missing coverage: %q", testing.CoverMode()) }
                    fmt.Println("R28_FLAGS_COVERAGE=" + testing.CoverMode())
                }
            """.trimIndent() + "\n")
            edt {
                requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true)
                GoSettings.applyProjectCore(project, next, baseline)
            }
            prepareEditorFixtureSession("h15-flags-setup"); openGoSource(); awaitEditorSession()
            val invocation = requireNotNull(GoToolchain.invocation(edt { GoSettings.projectConfiguration(project) }))
            check(invocation.environment["GOENV"] == envFile.toString() && !invocation.environment.containsKey("GOFLAGS"))
            intents = GoCommandIntent.entries.associate { it.name to invocation.flags(it) }
            for (intent in GoCommandIntent.entries) {
                val flags = intents.getValue(intent.name)
                check(buildFlags.all { (it in flags) == (intent in setOf(GoCommandIntent.BUILD, GoCommandIntent.RUN, GoCommandIntent.TEST)) })
            }
            check(sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.packagesCurrent())
            fun tool(phase: String, expected: String, override: String?) {
                execute(GoExecutionKind.TOOL, toolCommand = "env GOFLAGS", traceLabel = "$activeCase-$phase", expectedConsoleMarker = expected,
                    customize = { cfg ->
                        if (override != null) cfg.captureIntent(cfg.local.copy(environment = mapOf("GOFLAGS" to override)), resetMissingBinding = true)
                        else cfg.captureIntent(cfg.local, resetMissingBinding = true)
                    }, verify = { exit, console ->
                        val actual = console.lineSequence().map(String::trim).filter { it == expected }.toList()
                        check(exit == 0 && actual.isNotEmpty()) { "Actual go env output did not contain $expected" }
                        rows.add(mapOf("phase" to phase, "exit" to exit, "marker" to actual.first()))
                    })
            }
            tool("goenv", goenvFlag, null)
            tool("run-env", runEnvFlag, runEnvFlag)
            execute(GoExecutionKind.BUILD, traceLabel = "$activeCase-build", expectedConsoleMarker = "R28_FLAGS_VALUE=fromproject", customize = { cfg ->
                cfg.target = "./r28-h15-flags"; cfg.runtimeDirectory = fixture.toString()
                cfg.captureIntent(cfg.local.copy(environment = mapOf("GOFLAGS" to runEnvFlag)), resetMissingBinding = true)
            }, verify = { exit, console ->
                check(exit == 0 && "R28_FLAGS_VALUE=fromproject" in console && "R28_FLAGS_VALUE=fromrunenv" !in console)
                rows.add(mapOf("phase" to "build", "exit" to exit, "marker" to "R28_FLAGS_VALUE=fromproject"))
            })
            execute(GoExecutionKind.TEST, traceLabel = "$activeCase-test", expectedConsoleMarker = "R28_FLAGS_COVERAGE=set", customize = { cfg ->
                cfg.targetKind = GoTargetKind.PACKAGE; cfg.target = "./r28-h15-flags"; cfg.pattern = "^TestR28Coverage$"
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
            }, verify = { exit, console ->
                check(exit == 0 && "R28_FLAGS_COVERAGE=set" in console)
                rows.add(mapOf("phase" to "test", "exit" to exit, "marker" to "R28_FLAGS_COVERAGE=set"))
            })
            tool("goenv-restored", goenvFlag, null)
            check(edt { GoSettings.coreDraft(project) } == next)
            check(Files.readString(envFile) == "GOFLAGS=$goenvFlag\n")
        } finally {
            check(fixture.toFile().deleteRecursively()); Files.deleteIfExists(envFile)
            edt {
                val current = GoSettings.coreDraft(project)
                if (current != baseline) GoSettings.applyProjectCore(project, baseline, current)
                requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(base)).refresh(false, true)
            }
            prepareEditorFixtureSession("h15-flags-cleanup"); openGoSource(); awaitEditorSession()
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-h15.json"), mapOf("runId" to runId, "phases" to rows, "intents" to intents,
            "settingsRestored" to (edt { GoSettings.coreDraft(project) } == baseline), "fixtureRemoved" to (!Files.exists(fixture) && !Files.exists(envFile)),
            "graph" to sync.snapshot.status.name))
        screenshot("$activeCase-completed", null)
    }

    /** Use the installed SDK folder chooser itself, not ProjectJdkTable.addJdk
     * as a substitute for the product's staged registry editor. */
    private fun sdkDiskChooser() {
        val table = com.intellij.openapi.projectRoots.ProjectJdkTable.getInstance(project)
        val baseline = edt { table.allJdks.toSet() }
        val core = edt { GoSettings.coreDraft(project) }
        val secondary = Path.of(requireNotNull(System.getenv("GO_ACCEPTANCE_SECONDARY_HOME"))).toRealPath()
        check(Files.isExecutable(secondary.resolve("bin/go${GoHost.current().executableSuffix}")))
        check(baseline.none { it.sdkType is GoSdkType && goAbsoluteHostPath(it.homePath)?.let { path -> goSameSdkHome(path, secondary) } == true })
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        val phases = mutableListOf<Map<String, Any>>()
        fun registry(dialog: Dialog) = ui { find<JList<*>>(dialog) { it.accessibleContext.accessibleName == "Registered Go SDKs" }.single() }
        fun rows(list: JList<*>) = ui { (0 until list.model.size).map { list.model.getElementAt(it).toString() } }
        fun edit(accept: Boolean, body: (Dialog, JList<*>) -> Unit) {
            val config = edt { GoProjectConfigurable(project) }
            withSettings(config, "GoTools.ProjectStructure", { navigation(it, pages) != null }, accept = accept) { dialog ->
                ui { requireNotNull(navigation(dialog, pages)).setSelectedValue("SDKs", true); dialog.validate() }
                body(dialog, registry(dialog))
            }
        }
        fun chooser(dialog: Dialog): Dialog {
            val before = visibleWindows()
            val add = ui { find<JComponent>(dialog) { it.accessibleContext?.accessibleName == "Add Go SDK" }.single() }
            clickComponent(add)
            return awaitDialog("Choose Go SDK directory", before)
        }
        fun chooseSecondary(dialog: Dialog, list: JList<*>, phase: String) {
            val before = rows(list)
            val child = chooser(dialog)
            // FileChooser is a native dialog. Use its visible location field,
            // then its real OK action. No chooser callback or registry injection.
            val field = ui { find<JTextField>(child) { it.isEditable && it.isEnabled && (it.text.startsWith("/") || goAbsoluteHostPath(it.text) != null) }.singleOrNull() }
                ?: error("Native SDK chooser has no visible absolute location field")
            val tree = ui { find<JTree>(child) { true }.single() }
            // The platform has both a VFS-backed and a Universal NIO-backed
            // chooser. The VFS decoder returns null for NioFileNode even when
            // the right directory is visibly selected. Observe either model,
            // not the location text or a guessed path from the tree labels.
            var observation = emptyMap<String, Any?>()
            ui { field.requestFocusInWindow(); field.text = secondary.toString() }
            try {
                await("SDK chooser resolved exact directory and enabled OK", 10) { ui {
                    val selection = tree.selectionPaths?.singleOrNull()
                    val nio = selection?.let {
                        com.intellij.openapi.fileChooser.universal.NioFileSystemTree.getNioPath(it)
                    }
                    val vfs = selection?.let {
                        com.intellij.openapi.fileChooser.ex.FileSystemTreeImpl.getVirtualFile(it)
                    }
                    val selected = goAbsoluteHostPath(nio?.toString() ?: vfs?.path)
                    val ok = dialogButtonOnEdt(child, "OK")
                    val enabled = ok?.isEnabled == true
                    val reachable = ok?.let { GoAcceptanceGeometry.hitTarget(child, it) } == true
                    val ready = field.text == secondary.toString() && selected == secondary && enabled && reachable
                    observation = mapOf("runId" to runId, "phase" to phase,
                        "expectedHome" to secondary.toString(), "location" to field.text,
                        "selectionCount" to tree.selectionCount,
                        "nodeType" to selection?.lastPathComponent?.javaClass?.name,
                        "nioPath" to nio?.toString(), "vfsPath" to vfs?.path,
                        "selectedHome" to selected?.toString(), "okEnabled" to enabled,
                        "okReachable" to reachable, "ready" to ready)
                    ready
                } }
            } finally {
                // Record each predicate before the outer Settings recovery
                // closes the chooser, also on timeout. No click retries.
                writeJson(traces.resolve("$activeCase-$phase-readiness.json"), observation)
            }
            screenshot("$activeCase-$phase-chooser", ui { Rectangle(child.locationOnScreen, child.size) })
            click(dialogButton(child, "OK"))
            await("staged real SDK directory", 45) { rows(list).let { it.size == before.size + 1 && it.dropLast(1) == before && it.last().contains(secondary.toString()) && it.last().endsWith("(pending Add)") } }
            check(edt { table.allJdks.toSet() } == baseline && edt { GoSettings.coreDraft(project) } == core)
            phases.add(mapOf("phase" to phase, "rowsBefore" to before.size, "rowsAfter" to rows(list).size,
                "pending" to true, "registeredBeforeApply" to false, "coreUnchanged" to true))
            screenshot("$activeCase-$phase-staged", null)
        }
        editorFixtureRestorationFailed = true
        try {
            edit(false) { dialog, list ->
                val before = rows(list)
                val child = chooser(dialog)
                screenshot("$activeCase-chooser-cancel", ui { Rectangle(child.locationOnScreen, child.size) })
                click(dialogButton(child, "Cancel"))
                await("chooser cancelled", 15) { ui { !child.isShowing } }
                check(rows(list) == before && edt { table.allJdks.toSet() } == baseline)
                phases.add(mapOf("phase" to "chooser-cancel", "rowsBefore" to before.size, "rowsAfter" to rows(list).size,
                    "pending" to false, "registeredBeforeApply" to false, "coreUnchanged" to (edt { GoSettings.coreDraft(project) } == core)))
                chooseSecondary(dialog, list, "draft-cancel")
            }
            check(edt { table.allJdks.toSet() } == baseline && edt { GoSettings.coreDraft(project) } == core)
            edit(true) { dialog, list -> chooseSecondary(dialog, list, "draft-apply") }
            val added = edt { (table.allJdks.toSet() - baseline).single() }
            check(added.sdkType is GoSdkType && goAbsoluteHostPath(added.homePath)?.let { goSameSdkHome(it, secondary) } == true &&
                added.versionString == "go1.26.0" && edt { GoSettings.coreDraft(project) } == core)
            val version = added.versionString.orEmpty()
            edit(false) { _, list ->
                check(rows(list).count { it.contains(secondary.toString()) && !it.endsWith("(pending Add)") } == 1)
                screenshot("$activeCase-reopened", null)
            }
            writeJson(traces.resolve("$activeCase-registered.json"), mapOf("runId" to runId, "home" to added.homePath,
                "expectedHome" to secondary.toString(), "version" to version, "newCount" to edt { (table.allJdks.toSet() - baseline).size },
                "existingPreserved" to edt { table.allJdks.toSet().containsAll(baseline) }, "coreUnchanged" to (edt { GoSettings.coreDraft(project) } == core)))
        } finally {
            edt { com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                table.allJdks.filter { it !in baseline && it.sdkType is GoSdkType && goAbsoluteHostPath(it.homePath)?.let { path -> goSameSdkHome(path, secondary) } == true }.forEach(table::removeJdk)
            } }
            check(edt { table.allJdks.toSet() } == baseline && edt { GoSettings.coreDraft(project) } == core)
            check(Files.isExecutable(secondary.resolve("bin/go${GoHost.current().executableSuffix}")))
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-h15.json"), mapOf("runId" to runId, "phases" to phases,
            "registryRestored" to edt { table.allJdks.toSet() == baseline }, "coreRestored" to (edt { GoSettings.coreDraft(project) } == core),
            "sdkPreserved" to Files.isExecutable(secondary.resolve("bin/go${GoHost.current().executableSuffix}"))))
        screenshot("$activeCase-completed", null)
    }

    /** A project-scoped valid semantic JSON and three environment operations
     * through real Settings and native environment table. Inspect the saved
     * owners, effective merge and the actual observed masked table. */
    private fun projectSemanticAndLocalEnvironment() {
        val baseline = edt { GoSettings.coreDraft(project) }
        val global = edt { GoSettings.get("advanced") }
        val canary = "R28_H15_PRIVATE_CANARY_94"
        val keys = listOf("R28_H15_PRIVATE", "GO_R28_EMPTY", "GO_R28_DROP")
        val json = "{\"analyses\":{\"unusedparams\":true}}"
        val edits = mapOf(keys[0] to canary, keys[1] to "", keys[2] to null)
        check(keys.none { it in baseline.local.environment })
        val desired = baseline.copy(advanced = json, local = baseline.local.copy(environment = baseline.local.environment + edits))
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")
        fun edit(accept: Boolean, body: (Dialog) -> Unit) {
            val config = edt { GoProjectConfigurable(project) }
            withSettings(config, "GoTools.ProjectStructure", { navigation(it, pages) != null }, accept = accept) { dialog ->
                ui { requireNotNull(navigation(dialog, pages)).setSelectedValue("Environment", true); dialog.validate() }
                body(dialog)
            }
        }
        fun draft(dialog: Dialog, values: Map<String, String?>, raw: String) {
            val before = visibleWindows()
            click(ui { find<JButton>(dialog) { it.accessibleContext.accessibleName == "Edit environment overrides" }.single() })
            val env = awaitDialog("Environment Overrides", before)
            ui {
                val model = find<JTable>(env) { it.columnCount == 3 && it.getColumnName(0) == "Variable" }.single().model as javax.swing.table.DefaultTableModel
                for (i in model.rowCount - 1 downTo 0) if (model.getValueAt(i, 0) in keys) model.removeRow(i)
                for ((key, value) in values) model.addRow(arrayOf(key, if (value == null) "Unset" else "Set", value.orEmpty()))
            }
            click(dialogButton(env, "OK"))
            await("local environment draft committed in editor", 15) { ui { !env.isShowing && find<GoEnvironmentEditor>(dialog) { true }.single().savedDraft().filterKeys { it in keys } == values } }
            val toggle = ui { find<JCheckBox>(dialog) { it.text == "Edit advanced gopls JSON" }.single() }
            if (!ui { toggle.isSelected }) click(toggle)
            ui { find<GoAdvancedJson>(dialog) { true }.single().text = raw }
        }
        // A timeout in the observation table must not hide a lost physical
        // Details click. Record only input/state metadata, never environment values.
        fun switchDetails(dialog: Dialog, expanded: Boolean) {
            val label = if (expanded) "Go to observations" else "Go to settings"
            val phase = if (expanded) "open-details" else "close-details"
            val button = ui { find<JToggleButton>(dialog) { it.text == label }.single() }
            val input = ui { GoAcceptanceButtonInput(button) }
            try {
                click(button)
                check(ui { input.complete && button.isSelected == expanded }) {
                    "Physical environment $label click did not navigate the page"
                }
            } finally {
                val diagnostic = ui {
                    input.close()
                    val rect = button.visibleRect
                    mapOf("runId" to runId, "phase" to phase, "events" to input.events,
                        "selected" to button.isSelected, "label" to button.text,
                        "visibleBounds" to listOf(rect.x, rect.y, rect.width, rect.height))
                }
                writeJson(traces.resolve("$activeCase-$phase-click.json"), diagnostic)
            }
        }
        var persisted: Map<String, Any?> = emptyMap()
        editorFixtureRestorationFailed = true
        try {
            edit(true) { dialog ->
                draft(dialog, edits, json)
                check(edt { GoSettings.coreDraft(project) } == baseline)
                screenshot("$activeCase-draft", null)
            }
            check(edt { GoSettings.coreDraft(project) } == desired && edt { GoSettings.get("advanced") } == global)
            val effective = edt { GoSettings.configuration(project) }
            check((effective["analyses"] as? Map<*, *>)?.get("unusedparams") == true && effective["vulncheck"] == "Off")
            val invocation = requireNotNull(GoToolchain.invocation(edt { GoSettings.projectConfiguration(project) }))
            check(invocation.environment[keys[0]] == canary && invocation.environment[keys[1]] == "" && keys[2] !in invocation.environment)
            val shared = edt { project.getService(GoSharedConfiguration::class.java).getState().json }
            check(canary !in shared && keys.none { it in shared } && edt { GoSettings.coreDraft(project).shared } == baseline.shared)
            prepareEditorFixtureSession("h15-semantic-apply"); openGoSource(); awaitEditorSession()
            // The explicit environment editor may show values; the read-only
            // summary and observations must never reveal the arbitrary canary.
            var observed: List<List<String>> = emptyList()
            edit(false) { dialog ->
                check(ui { find<GoEnvironmentEditor>(dialog) { true }.single().savedDraft().filterKeys { it in keys } == edits &&
                    find<GoAdvancedJson>(dialog) { true }.single().text == json })
                switchDetails(dialog, true)
                await("observed masked local environment", 30) { edt {
                    val table = find<JTable>(dialog) { t -> t.columnCount == 4 && (0 until t.columnCount).any { t.getColumnName(it) == "Variable" } }.singleOrNull() ?: return@edt false
                    val data = (0 until table.rowCount).map { row -> (0 until table.columnCount).map { col -> table.getValueAt(row,col).toString() } }
                    observed = data.filter { it[1] in keys }
                    observed.map { it[1] }.toSet() == keys.toSet() && observed.all { row ->
                        row[2] in setOf("Observed (masked)", "Unknown") && row[3] == ("local project" + if (row[1] == keys[2]) " (unset)" else "")
                    } && data.flatten().none { canary in it }
                } }
                screenshot("$activeCase-masked", null)
                switchDetails(dialog, false)
                draft(dialog, mapOf(keys[0] to "R28_DISCARDED"), "{}")
                screenshot("$activeCase-cancel", null)
            }
            check(edt { GoSettings.coreDraft(project) } == desired)
            persisted = mapOf("advanced" to json, "effectiveAnalysis" to true, "ownedVulncheck" to effective["vulncheck"],
                "localKeys" to keys, "set" to (invocation.environment[keys[0]] == canary), "empty" to (invocation.environment[keys[1]] == ""),
                "unset" to (keys[2] !in invocation.environment), "sharedUnchanged" to true, "globalUnchanged" to (edt { GoSettings.get("advanced") } == global),
                "maskedRows" to observed, "cancelPreserved" to true)
        } finally {
            edt { val current = GoSettings.coreDraft(project); if (current != baseline) GoSettings.applyProjectCore(project, baseline, current) }
            prepareEditorFixtureSession("h15-semantic-cleanup"); openGoSource(); awaitEditorSession()
            check(edt { GoSettings.coreDraft(project) } == baseline && edt { GoSettings.get("advanced") } == global)
            editorFixtureRestorationFailed = false
        }
        writeJson(traces.resolve("$activeCase-h15.json"), persisted + mapOf("runId" to runId, "restored" to true))
        screenshot("$activeCase-completed", null)
    }

    /** Configure the actual BeforeRunTaskProvider modal and then submit the
     * returned task to the native RunManager/runner. Cancel must preserve the
     * selected immutable tool ID; no command is run merely by editing. */
    private fun beforeLaunchTaskEditor() {
        val manager = RunManager.getInstance(project)
        val marker = root.resolve("project/prepare-marker.txt")
        Files.deleteIfExists(marker)
        val baseline = edt { manager.allSettings.toSet() }
        val names = listOf("Acceptance $activeCase prepare", "Acceptance $activeCase alternate")
        val tools = names.mapIndexed { index, name -> edt {
            manager.createConfiguration(name, factory(GoExecutionKind.TOOL)).also { setting ->
                val cfg = setting.configuration as GoExecutionConfiguration
                cfg.target = if (index == 0) "run ./prepare" else "version"
                cfg.directory = ""; cfg.beforeRunTasks = emptyList()
                cfg.captureIntent(cfg.local, resetMissingBinding = true); manager.addConfiguration(setting)
            }
        } }
        val parent = edt { manager.createConfiguration("Acceptance $activeCase draft", factory(GoExecutionKind.BUILD)).configuration as GoExecutionConfiguration }
        val provider = GoBeforeRunTaskProvider()
        val existingWindows = visibleWindows()
        val task = requireNotNull(provider.createTask(parent))
        val id = (tools[0].configuration as GoExecutionConfiguration).localId
        val alternate = (tools[1].configuration as GoExecutionConfiguration).localId
        check(id.isNotBlank() && alternate.isNotBlank() && id != alternate)
        val phases = mutableListOf<Map<String, Any>>()
        try {
            fun edit(phase: String, index: Int, inherit: Boolean, accept: Boolean) {
                val before = visibleWindows()
                val result = edt { provider.configureTask(SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build(), parent, task) }
                val dialog = awaitDialog("Go Command Before Launch", before)
                ui {
                    val combo = find<JComboBox<*>>(dialog) { box -> (0 until box.itemCount).any { box.getItemAt(it) == names[index] } }.single()
                    combo.selectedItem = names[index]
                    find<JCheckBox>(dialog) { it.text == "Inherit compile context" }.single().isSelected = inherit
                    check(combo.selectedItem == names[index])
                }
                screenshot("$activeCase-$phase", ui { Rectangle(dialog.locationOnScreen, dialog.size) })
                click(dialogButton(dialog, if (accept) "OK" else "Cancel"))
                await("Before Launch editor dialog closes $phase", 15) { ui { !dialog.isShowing } }
                check(result.blockingGet(10, TimeUnit.SECONDS) == accept)
                check(task.toolId == id && task.inheritParent && !Files.exists(marker))
                phases.add(mapOf("phase" to phase, "result" to accept, "selected" to task.toolId, "inherit" to task.inheritParent, "ranDuringEdit" to Files.exists(marker)))
            }
            edit("apply", 0, true, true)
            edit("cancel", 1, false, false)
            val restored = GoBeforeRunTask().apply { loadState(task.getState()) }
            restored.isEnabled = true
            check(restored.toolId == id && restored.inheritParent && provider.canExecuteTask(parent, restored))
            execute(GoExecutionKind.BUILD, before = restored, traceLabel = "$activeCase-execute")
            check(Files.readString(marker) == "GO_ACCEPTANCE_PREPARED")
            writeJson(traces.resolve("$activeCase-task-observed.json"), mapOf("runId" to runId, "toolId" to id, "alternateId" to alternate,
                "phases" to phases, "roundTripId" to restored.toolId, "roundTripInherit" to restored.inheritParent,
                "marker" to Files.readString(marker)))
        } finally {
            recoverWindows(existingWindows)
            edt { tools.forEach(manager::removeConfiguration) }
            Files.deleteIfExists(marker)
        }
        check(edt { manager.allSettings.toSet() == baseline })
        writeJson(traces.resolve("$activeCase-h15.json"), mapOf("runId" to runId, "managerRestored" to true, "markerRemoved" to !Files.exists(marker)))
        screenshot("$activeCase-completed", null)
    }

    private fun advancedOwnedSettingsRejection() {
        val config = edt { GoSettingsConfigurable() }
        val sections = listOf("Tools", "Build", "Environment", "Editor", "Inlay hints", "Analyzers", "gopls", "Advanced")
        val baseline = edt { GoSettings.get("advanced") }
        val defaults = edt { GoSettings.configuration(project) }
        val keys = listOf("env", "buildFlags", "PATH", "path", "hints", "semanticTokens", "gofumpt", "local", "codelenses", "vulncheck", "linksInHover", "importShortcut")
        val rejected = mutableListOf<Map<String, Any>>()
        withSettings(config, "GoTools.Acceptance.AdvancedOwnership", { dialog ->
            find<JTabbedPane>(dialog) { tab -> (0 until tab.tabCount).map(tab::getTitleAt) == sections }.size == 1
        }) { dialog ->
            edt { requireNotNull(config.enableSearch("Advanced gopls JSON")).run() }
            val field = edt { find<GoAdvancedJson>(dialog) { true }.single() }
            await("advanced JSON editor visible", 15) { ui { field.isShowing && field.isEnabled } }
            for (key in keys) {
                val error = edt {
                    field.text = "{\"$key\":true}"
                    check(config.isModified())
                    try { config.apply(); error("Owned gopls option was accepted: $key") }
                    catch (e: com.intellij.openapi.options.ConfigurationException) { e.localizedMessage.orEmpty() }
                }
                check("owned gopls settings" in error)
                check(edt { GoSettings.get("advanced") == baseline && GoSettings.configuration(project) == defaults })
                rejected.add(mapOf("key" to key, "message" to error, "persistedUnchanged" to true))
            }
            screenshot("$activeCase-rejected", null)
            edt { field.text = "{\"analyses\":{\"unusedparams\":true}}"; check(config.isModified()) }
            screenshot("$activeCase-valid-draft", null)
        }
        check(edt { GoSettings.get("advanced") == baseline && GoSettings.configuration(project) == defaults })
        writeJson(traces.resolve("$activeCase-h13.json"), mapOf("runId" to runId, "rejected" to rejected, "cancelPreserved" to true))
        screenshot("$activeCase-completed", null)
    }


    /** P16-11: exercise the real Configure gopls action, not a directly constructed configurable. */
    private fun configureGoplsAction() {
        val source = openGoSource()
        awaitEditorSession()
        val sections = listOf("Tools", "Build", "Environment", "Editor", "Inlay hints", "Analyzers", "gopls", "Advanced")
        val launcher = GoToolchain.gopls()
        val core = edt { GoSettings.coreDraft(project) }
        val manager = LspClientManager.getInstance(project)
        val provider = GoLspIntegrationProvider::class.java
        val client = edt { manager.getClients(provider).single() }
        val events = edt { NativeClientEvents(manager) }
        val action = requireNotNull(ActionManager.getInstance().getAction("OpenIDETools.ConfigureGopls"))
        check(action is ConfigureGoplsAction)
        fun tabs(dialog: Dialog) = find<JTabbedPane>(dialog) { tab -> (0 until tab.tabCount).map(tab::getTitleAt) == sections }.singleOrNull()
        var observed: List<String> = emptyList()
        try {
            withRegisteredSettings("Configure gopls", { tabs(it) != null }, open = {
                // A delayed Welcome tab can take selection while gopls initializes.
                // Bind the action to the fixture in the same EDT turn as dispatch.
                val files = FileEditorManager.getInstance(project)
                if (source !in files.selectedFiles) OpenFileDescriptor(project, source).navigate(true)
                val editor = requireNotNull(files.selectedTextEditor)
                check(FileDocumentManager.getInstance().getFile(editor.document) == source)
                val context = DataManager.getInstance().getDataContext(editor.contentComponent)
                check(context.getData(CommonDataKeys.PROJECT) === project)
                action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
            }) { dialog ->
                observed = ui { requireNotNull(tabs(dialog)).let { tab -> (0 until tab.tabCount).map(tab::getTitleAt) } }
                screenshot("$activeCase-settings", null)
            }
            awaitNonModal()
            check(GoToolchain.gopls() == launcher && edt { GoSettings.coreDraft(project) == core && manager.getClients(provider).singleOrNull() === client && events.snapshot().isEmpty() })
            writeJson(traces.resolve("$activeCase-h13.json"), mapOf("runId" to runId,
                "action" to "OpenIDETools.ConfigureGopls", "sections" to observed, "toolUnchanged" to (GoToolchain.gopls() == launcher),
                "projectUnchanged" to edt { GoSettings.coreDraft(project) == core }, "clientUnchanged" to edt { manager.getClients(provider).singleOrNull() === client },
                "events" to events.snapshot().map { it.first }))
        } finally { edt { events.close() } }
    }

    /** Native RunManager shell and independent narrow-width editor stress fixture. */
    private fun runEditor(kind: GoExecutionKind) {
        val go = requireNotNull(GoToolchain.resolve("go", ""))
        nativeRunShell(kind, go, false)
        nativeRunShell(kind, go, true)
        val (cfg, editor, dialog) = edt {
            val cfg = RunManager.getInstance(project).createConfiguration("UI $kind", factory(kind)).configuration as GoExecutionConfiguration
            cfg.target = if (kind == GoExecutionKind.TOOL) "version" else "."
            if (kind != GoExecutionKind.TOOL) cfg.flags = "-v" // Valid per-run flag; -trimpath belongs to the project resolution layer.
            // Make all supported optional compile/SDK/build fragments visible
            // using a valid, harmless fixture draft, not reflection.
            cfg.captureIntent(GoRunLocalState(selection = go, policy = "inherit",
                environment = mapOf("GO_ACCEPTANCE_UI" to "fixture")), resetMissingBinding = true)
            val editor = cfg.getConfigurationEditor()
            val dialog = JDialog(mainWindow(), "Go $kind configuration", Dialog.ModalityType.MODELESS)
            dialog.contentPane.add(com.intellij.ui.components.JBScrollPane(editor.component).apply {
                horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED
            })
            editor.resetFrom(cfg)
            dialog.pack(); dialog.setLocationRelativeTo(mainWindow()); dialog.isVisible = true
            Triple(cfg, editor, dialog)
        }
        activeDialog = dialog
        try {
            val errors = mutableListOf<String>()
            for ((step, size) in sizes.withIndex()) {
                val (width, height) = size
                resize(dialog, width, height)
                val expectedCwd = root.resolve("project").toRealPath().toString()
                await("terminal working-directory preview", 20) { edt {
                    find<JTextField>(dialog) { it.accessibleContext.accessibleName == "Resolved working directory" }
                        .singleOrNull()?.text == expectedCwd
                } }
                errors.addAll(captureTabs("$activeCase-step$step-$width-$height", dialog))
            }
            if (kind == GoExecutionKind.TOOL) {
                val edit = edt { find<JButton>(dialog) { it.accessibleContext.accessibleName == "Edit Compile / tool environment" }.single() }
                val changes = java.util.concurrent.atomic.AtomicInteger()
                edt { editor.addSettingsEditorListener { changes.incrementAndGet() } }
                fun editValue(value: String, accept: Boolean) {
                    val existing = visibleWindows()
                    try {
                        ui {
                            GoAcceptanceGeometry.reveal(edit)
                            dialog.toFront()
                            edit.requestFocusInWindow()
                        }
                        await("environment Edit keyboard focus", 10) { ui { dialog.isActive && edit.isShowing && edit.isEnabled && edit.isFocusOwner } }
                        // Observe the actual native press before releasing it. A fast
                        // Robot press/release can otherwise leave an armed JButton,
                        // whose focusLost handler fires Edit during fixture disposal.
                        robot.keyPress(java.awt.event.KeyEvent.VK_SPACE)
                        try {
                            await("environment Edit Space press", 5) { ui {
                                (edit.model.isArmed && edit.model.isPressed) ||
                                    GoAcceptanceModalGuard.newDialogs(existing).any { it.title == "Environment Overrides" }
                            } }
                        } catch (e: Throwable) {
                            ui { GoAcceptanceModalGuard.disarm(edit) }
                            throw e
                        } finally {
                            robot.keyRelease(java.awt.event.KeyEvent.VK_SPACE)
                        }
                        val window = awaitDialog("Environment Overrides", existing, 15)
                        ui {
                            val table = find<JTable>(window) { it.rowCount == 1 && it.getValueAt(0, 0) == "GO_ACCEPTANCE_UI" }.single()
                            table.setValueAt(value, 0, 2)
                        }
                        click(dialogButton(window, if (accept) "OK" else "Cancel"))
                        await("environment modal closed", 10) { ui { !window.isShowing && !edit.model.isPressed } }
                    } catch (e: Throwable) {
                        runCatching { screenshot("$activeCase-environment-${if (accept) "accept" else "cancel"}-failure", null) }
                        // Disarm before focus is moved by disposing any window. Failure
                        // cleanup must never turn a stale key press into a new Edit action.
                        ui {
                            GoAcceptanceModalGuard.disarm(edit)
                            GoAcceptanceModalGuard.closeNewDialogs(existing)
                        }
                        throw e
                    }
                }
                editValue("not committed", false)
                edt { editor.applyTo(cfg); check(cfg.local.environment["GO_ACCEPTANCE_UI"] == "fixture") }
                val before = changes.get()
                editValue("same count changed", true)
                await("native editor change event", 10) { changes.get() > before }
                edt { check(cfg.local.environment["GO_ACCEPTANCE_UI"] == "fixture") { "Draft changed saved intent before Apply" } }
            }
            edt {
                editor.applyTo(cfg); cfg.checkConfiguration()
                if (kind != GoExecutionKind.TOOL) check(cfg.flags == "-v") { "Build options lost the per-run flag" }
                else check(cfg.local.environment["GO_ACCEPTANCE_UI"] == "same count changed") { "Same-count environment edit lost" }
            }
            check(errors.isEmpty()) { errors.joinToString("\n") }
        } finally {
            edt { GoAcceptanceModalGuard.disarmButtons(dialog); dialog.dispose(); Disposer.dispose(editor) }
            activeDialog = null
        }
    }

    /** Open via the platform's registered action, not an imitation of the shell. */
    private fun nativeRunShell(kind: GoExecutionKind, go: String, expanded: Boolean) {
        val profile = if (expanded) "expanded" else "default"
        val manager = RunManager.getInstance(project)
        val previous = edt { manager.selectedConfiguration }
        val settings = edt {
            manager.createConfiguration("FA $kind $profile", factory(kind)).also { entry ->
                val cfg = entry.configuration as GoExecutionConfiguration
                cfg.target = if (kind == GoExecutionKind.TOOL) "version" else "."
                if (expanded) {
                    if (kind != GoExecutionKind.TOOL) cfg.flags = "-v"
                    cfg.captureIntent(GoRunLocalState(selection = go, policy = "inherit",
                        environment = mapOf("GO_ACCEPTANCE_UI" to "fixture"),
                        delveSelection = root.resolve("missing-dlv").toString()), resetMissingBinding = true)
                }
                manager.addConfiguration(entry)
                manager.selectedConfiguration = entry
            }
        }
        val existing = visibleWindows()
        var shell: Dialog? = null
        try {
            // Native RunManager disables its configuration editor during indexing.
            // Wait outside modality, just as withR28RunShell does.
            await("smart project before native RunManager $kind $profile", 45) { edt { !com.intellij.openapi.project.DumbService.isDumb(project) } }
            val action = edt { checkNotNull(ActionManager.getInstance().getAction("editRunConfigurations")) }
            val task = postModal {
                val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
                action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
            }
            await("native RunManager $kind $profile", 45) {
                shell = ui { Window.getWindows().filterIsInstance<Dialog>().singleOrNull { window ->
                    window !in existing && window.isShowing && window.isModal && find<JTextField>(window) {
                        it.accessibleContext.accessibleName in setOf("Go target input", "Go target directory", "Go command input")
                    }.isNotEmpty()
                } }
                shell != null
            }
            val dialog = checkNotNull(shell)
            activeDialog = dialog
            resize(dialog, 900, 640)
            val cwd = root.resolve("project").toRealPath().toString()
            await("native resolved cwd", 20) { edt {
                find<JTextField>(dialog) { it.accessibleContext.accessibleName == "Resolved working directory" }.singleOrNull()?.text == cwd
            } }
            await("native SDK preview", 20) { edt {
                find<JTextArea>(dialog) { it.accessibleContext.accessibleName == "Effective Go SDK preview" }.singleOrNull()?.text?.let {
                    "Installed candidate:" in it || "saved-project observation" in it
                } == true
            } }
            edt {
                find<JScrollPane>(dialog) { true }.forEach { it.verticalScrollBar.value = it.verticalScrollBar.minimum }
                dialog.validate()
            }
            robot.waitForIdle()
            edt {
                fun inViewport(c: JComponent): Boolean = c.visibleRect.width >= minOf(c.width, 16) && c.visibleRect.height >= minOf(c.height, 16) && c.width > 0 && c.height > 0
                val target = find<JTextField>(dialog) { it.accessibleContext.accessibleName in setOf("Go target input", "Go target directory", "Go command input") }.single()
                check(inViewport(target)) { "Primary target below first viewport" }
                if (kind != GoExecutionKind.TOOL) {
                    val selector = find<JComboBox<*>>(dialog) { it.itemCount > 0 && it.getItemAt(0) is GoTargetKind }.single()
                    val label = selector.getFontMetrics(selector.font).stringWidth(GoTargetKind.DIRECTORY.title)
                    check(inViewport(selector) && selector.width >= label + com.intellij.util.ui.JBUI.scale(44)) {
                        "Target selector too narrow for Directory: ${selector.width}, label=$label"
                    }
                }
                if (kind == GoExecutionKind.BUILD) {
                    val run = find<JCheckBox>(dialog) { it.text == "Run after build" }.single()
                    check(inViewport(run)) { "Run after build below first viewport" }
                }
                if (kind == GoExecutionKind.TEST) {
                    val modes = find<JComboBox<*>>(dialog) { it.itemCount > 0 && it.getItemAt(0) is GoTestMode }.single()
                    check(inViewport(modes)) { "Test mode below first viewport" }
                }
            }
            val errors = captureTabs("$activeCase-native-$profile", dialog)
            check(errors.isEmpty()) { errors.joinToString("\n") }
            if (kind == GoExecutionKind.BUILD && !expanded) exerciseNativePackagePicker(dialog)
            if (expanded) {
                // Exercise the real shell's transaction, not the isolated SettingsEditor.applyTo shortcut.
                val name = settings.name
                fun savedTarget(): String = (manager.allSettings.single { it.name == name }.configuration as GoExecutionConfiguration).target
                val field = edt { find<JTextField>(dialog) { it.accessibleContext.accessibleName in setOf("Go target input", "Go target directory", "Go command input") }.single() }
                val old = edt { savedTarget() }
                val next = when (kind) {
                    GoExecutionKind.BUILD -> "example.invalid/acceptance"
                    GoExecutionKind.TEST -> "./"
                    GoExecutionKind.TOOL -> "env GOMOD"
                }
                check(next != old)
                edt { field.text = next }
                await("native RunManager Apply enabled", 15) { edt { dialogButtonOnEdt(dialog, "Apply")?.isEnabled == true } }
                check(edt { savedTarget() == old }) { "Run draft published before native Apply" }
                click(dialogButton(dialog, "Apply"))
                await("native RunManager Apply saved target", 20) { edt { savedTarget() == next } }
                await("native RunManager clean after Apply", 15) { edt { dialogButtonOnEdt(dialog, "Apply")?.isEnabled == false } }
                check(edt { savedTarget() == next })
                val updated = edt { find<JTextField>(dialog) { it.accessibleContext.accessibleName in setOf("Go target input", "Go target directory", "Go command input") }.single() }
                edt { updated.text = old }
                await("native RunManager changed draft", 15) { edt { dialogButtonOnEdt(dialog, "Apply")?.isEnabled == true } }
                check(edt { savedTarget() == next && updated.text == old }) { "Second draft published before native close" }
                // SingleConfigurableEditor renames its native Cancel action to Close after Apply.
                // Either spelling must discard the second, unapplied draft; never simulate an OK.
                val discard = edt { dialogButtonOnEdt(dialog, "Close") ?: dialogButtonOnEdt(dialog, "Cancel") }
                click(requireNotNull(discard) { "Missing native Close/Cancel after Apply" })
                task.get(30, TimeUnit.SECONDS)
                check(edt { !dialog.isShowing && savedTarget() == next }) { "Native Close/Cancel overwrote applied target" }
                return
            }
            val cancel = edt { find<AbstractButton>(dialog) { it.text?.replace("&", "")?.trim() == "Cancel" }.single() }
            click(cancel)
            task.get(30, TimeUnit.SECONDS)
        } catch (e: Throwable) {
            runCatching { shell?.let { capture("$activeCase-native-$profile-failure", it, false) } }
            runCatching { screenshot("$activeCase-native-$profile-desktop-failure", null) }
            runCatching { recoverWindows(existing) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        } finally {
            edt {
                shell?.takeIf { it.isShowing }?.dispose()
                manager.allSettings.filter { it.name == settings.name && it.configuration is GoExecutionConfiguration }.forEach { manager.removeConfiguration(it) }
                manager.selectedConfiguration = previous
            }
            activeDialog = null
        }
    }

    private fun exerciseNativePackagePicker(owner: Dialog) {
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        edt { sync.settingsChanged(scheduleRefresh = false) }
        val choose = edt { find<JButton>(owner) { it.text == "Choose…" }.single().also {
            it.scrollRectToVisible(Rectangle(0, 0, it.width, it.height))
        } }
        val existing = visibleWindows()
        var modal: Dialog? = null
        try {
            click(choose)
            await("package picker modal", 15) {
                modal = ui { Window.getWindows().filterIsInstance<Dialog>().singleOrNull {
                    it !in existing && it.isShowing && it.isModal && it.title == "Choose Go Package"
                } }
                modal != null
            }
            val picker = checkNotNull(modal)
            val filter = edt { find<JTextField>(picker) { it.accessibleContext.accessibleName == "Filter packages" }.single() }
            val list = edt { find<JList<*>>(picker) { it.accessibleContext.accessibleName == "Observed Go packages" }.single() }
            val query = "example.invalid/acceptance"
            edt { filter.text = query; check(list.model.size == 0) }
            val refresh = edt { find<JButton>(picker) { it.text == "Refresh" }.single() }
            click(refresh)
            await("package refresh inside same modal", 90) { edt {
                filter.text == query && (0 until list.model.size).any { (list.model.getElementAt(it) as? GoPackageChoice)?.name == query }
            } }
            val violations = capture("$activeCase-native-package-picker", picker, true)
            check(violations.isEmpty()) { violations.joinToString("\n") }
            edt { list.selectedIndex = (0 until list.model.size).first { (list.model.getElementAt(it) as? GoPackageChoice)?.name == query } }
            val accept = edt { find<AbstractButton>(picker) { it.text?.replace("&", "")?.trim() == "Choose" }.single() }
            click(accept)
            await("selected package published to native draft", 15) { edt {
                !picker.isShowing && find<JTextField>(owner) { it.accessibleContext.accessibleName == "Go target input" }.singleOrNull()?.text == query
            } }
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-package-picker-failure", null) }
            ui { GoAcceptanceModalGuard.closeNewDialogs(existing) }
            throw e
        }
    }

    private fun withRegisteredSettings(name: String, match: (Dialog) -> Boolean,
                                       open: () -> Unit = { ShowSettingsUtil.getInstance().showSettingsDialog(project, name) },
                                       test: (Dialog) -> Unit) {
        val existing = ui { Window.getWindows().filter { it.isShowing }.toSet() }
        val result = postModal(open)
        var dialog: Dialog? = null
        try {
            await("registered Settings $name", 45) {
                if (result.isDone) result.get() // Surface a failed opener instead of waiting for a missing dialog.
                dialog = ui { Window.getWindows().filterIsInstance<Dialog>().singleOrNull { it !in existing && it.isShowing && match(it) } }
                dialog != null
            }
            val owned = requireNotNull(dialog)
            activeDialog = owned
            test(owned)
            click(dialogButton(owned, "Cancel"))
            await("registered Settings closed", 15) { ui { !owned.isShowing } }
            result.get(30, TimeUnit.SECONDS)
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-registered-settings-desktop-failure", null) }
            runCatching { dialog?.let { capture("$activeCase-registered-settings-failure", it, false) } }
            runCatching {
                // Cleanup even if the matching content never materialized. Do not retain
                // a live floating Settings window into the following acceptance case.
                recoverWindows(existing)
            }
            throw e
        } finally { activeDialog = null }
    }

    private fun withSettings(config: com.intellij.openapi.options.Configurable, key: String, match: (Dialog) -> Boolean,
                             accept: Boolean = false, afterAcceptClick: () -> Unit = {}, test: (Dialog) -> Unit) {
        val existing = visibleWindows()
        val result = postModal { ShowSettingsUtil.getInstance().editConfigurable(project, key, config, true) }
        var dialog: Dialog? = null
        try {
            await("native settings dialog $key", 45) {
                dialog = ui { Window.getWindows().filterIsInstance<Dialog>().singleOrNull { it !in existing && it.isShowing && match(it) } }
                dialog != null
            }
            val owned = requireNotNull(dialog)
            activeDialog = owned
            test(owned)
            val button = if (accept) "OK" else "Cancel"
            click(dialogButton(owned, button))
            if (accept) afterAcceptClick()
            check(result.get(30, TimeUnit.SECONDS) == accept) { "Native Settings $button returned unexpected publication state" }
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-settings-desktop-failure", null) }
            runCatching { dialog?.let { capture("$activeCase-settings-failure", it, false) } }
            // This also handles timeout before the first matching dialog is discovered.
            // Cancel an unstarted opener and unwind any child before fixture model writes.
            runCatching { recoverWindows(existing) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        } finally { activeDialog = null }
    }

    private fun navigation(root: Component, pages: List<String>): JList<*>? = find<JList<*>>(root) { list ->
        (0 until list.model.size).map { list.model.getElementAt(it).toString() } == pages
    }.singleOrNull()

    private inline fun <reified T : Component> find(root: Component, noinline predicate: (T) -> Boolean): List<T> =
        GoAcceptanceGeometry.descendants(root).filterIsInstance<T>().filter { it.isShowing && predicate(it) }.toList()

    private fun awaitUnobstructed(component: Component, label: String) {
        await("unobstructed test window for $label", 10) { ui {
            val window = (component as? Window) ?: SwingUtilities.getWindowAncestor(component)
            val owners = generateSequence(window) { it.owner }.toSet()
            Window.getWindows().filterIsInstance<Dialog>().none { it.isShowing && it.isModal && it !in owners }
        } }
    }

    private fun click(button: AbstractButton, allowGlassTarget: Boolean = false) {
        awaitUnobstructed(button, button.text ?: "button")
        ui { GoAcceptanceGeometry.reveal(button) }
        robot.waitForIdle()
        val point = ui {
            check(button.isShowing && button.isEnabled) { "Button not available: ${button.text}" }
            val window = requireNotNull(SwingUtilities.getWindowAncestor(button))
            // An intentional lightweight progress overlay can itself live on
            // the glass pane; ordinary form controls must still reject it.
            val glass = (window as? RootPaneContainer)?.glassPane
            val hitRoot = if (allowGlassTarget && glass != null && SwingUtilities.isDescendingFrom(button, glass)) glass else window
            check(GoAcceptanceGeometry.hitTarget(hitRoot, button)) { "Button hit target is obstructed: ${button.text}" }
            val rect = button.visibleRect
            check(rect.width > 0 && rect.height > 0) { "Button not visible: ${button.text}" }
            val origin = button.locationOnScreen
            val x = if (button is JCheckBox) rect.x + minOf(10, rect.width / 2) else rect.x + rect.width / 2
            java.awt.Point(origin.x + x, origin.y + rect.y + rect.height / 2)
        }
        robot.mouseMove(point.x, point.y)
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        robot.waitForIdle()
    }

    private val sizes = listOf(900 to 640, 690 to 520, 540 to 420, 900 to 640)
    private fun resize(dialog: Dialog, width: Int, height: Int) {
        ui { dialog.size = Dimension(width, height); dialog.setLocationRelativeTo(mainWindow()); dialog.validate() }
        robot.waitForIdle()
        ui { dialog.validate() }
    }

    /** The native Settings editor temporarily installs a covering LoadingLayer on search/reset.
     * This is a target-specific test observation, not a production dependency on an internal API. */
    private fun settingsLoading(dialog: Dialog): Boolean = GoAcceptanceGeometry.descendants(dialog).any {
        it.isShowing && it.javaClass.name == "com.intellij.openapi.ui.LoadingDecorator\$LoadingLayer"
    }

    private fun captureTabs(label: String, dialog: Dialog): List<String> {
        val problems = mutableListOf<String>()
        val content = (dialog as? JDialog)?.contentPane ?: dialog
        // Capture the top deliberately, not whichever viewport a previous tab
        // happened to leave selected. Also capture the bottom for scrollable forms.
        fun captureView(name: String) {
            await("native loading layer dismissed for $name", 15) { ui { !settingsLoading(dialog) } }
            val targets = ui { GoAcceptanceGeometry.semanticTargets(content) }
            val reached = mutableSetOf<JComponent>()
            fun markReached() { reached.addAll(ui { targets.filter { GoAcceptanceGeometry.hitTarget(content, it) } }) }
            val bars = ui { find<JScrollPane>(content) { true }.flatMap { listOf(it.verticalScrollBar, it.horizontalScrollBar) }
                .filter { it.isEnabled && it.maximum - it.visibleAmount > it.minimum } }
            val original = ui { bars.map { it.value } }
            try {
                ui { bars.forEach { it.value = it.minimum }; dialog.validate() }
                robot.waitForIdle()
                problems.addAll(capture("$name-top", content, true)); markReached()
                if (bars.isNotEmpty()) {
                    ui { bars.filter { it.orientation == JScrollBar.VERTICAL }.forEach { it.value = it.maximum - it.visibleAmount }; dialog.validate() }
                    robot.waitForIdle()
                    problems.addAll(capture("$name-bottom", content, true)); markReached()
                }
                for ((index, target) in targets.withIndex()) {
                    if (target in reached) continue
                    ui { GoAcceptanceGeometry.reveal(target); dialog.validate() }
                    robot.waitForIdle()
                    markReached()
                    if (target !in reached) problems.add("$name: unreachable active control #$index ${target.javaClass.simpleName}")
                    else problems.addAll(capture("$name-anchor$index", content, true))
                }
                writeJson(traces.resolve("$name-reachability.json"), mapOf("runId" to runId, "targets" to targets.size, "reached" to reached.size))
            } finally { ui { bars.zip(original).forEach { (bar, value) -> bar.value = value }; dialog.validate() } }
        }
        // Discover nested tabs only after their parent is selected. Scope each
        // recursive visit to that parent, so sibling tab groups are not revisited.
        fun visit(scope: Component, name: String) {
            val tabs = ui { find<JTabbedPane>(scope) { tab ->
                tab.tabCount > 1 && (tab === scope || generateSequence(tab.parent) { it.parent }
                    .takeWhile { it !== scope }.none { it is JTabbedPane })
            } }
            for ((index, tab) in tabs.withIndex()) {
                val original = ui { tab.selectedIndex }
                try {
                    for (i in 0 until ui { tab.tabCount }) {
                        if (!ui { tab.isShowing && tab.isEnabledAt(i) }) continue
                        val selected = ui { tab.selectedIndex = i; dialog.validate(); tab.getComponentAt(i) }
                        robot.waitForIdle()
                        val childName = "$name-tab$index-$i"
                        captureView(childName)
                        visit(selected, childName)
                    }
                } finally { ui { tab.selectedIndex = original; dialog.validate() } }
            }
        }
        captureView("$label-main")
        visit(content, label)
        return problems
    }

    private fun capture(label: String, component: Component, checkGeometry: Boolean): List<String> {
        if (checkGeometry) awaitUnobstructed(component, label)
        val snapshot = ui { GoAcceptanceGeometry.inspect(component) }
        writeJson(geometry.resolve("$label.json"), snapshot)
        screenshot(label, ui { ((component as? Window) ?: SwingUtilities.getWindowAncestor(component))
            ?.let { Rectangle(it.locationOnScreen, it.size) } })
        return if (checkGeometry) snapshot.violations.map { "$label: $it" } else emptyList()
    }

    private fun screenshot(label: String, bounds: Rectangle?) {
        val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds
        val area = bounds?.intersection(screen) ?: screen
        if (area.width > 0 && area.height > 0) ImageIO.write(robot.createScreenCapture(area), "png", screens.resolve("$label.png").toFile())
    }

    private fun mainWindow(): Window = Window.getWindows().filter { it.isShowing && it is java.awt.Frame && it.width > 300 && it.height > 200 }
        .maxByOrNull { it.width.toLong() * it.height } ?: error("No visible IDE frame")

    /** Pure Swing inspection and controls can be dispatched in a coroutine-opened
     * wizard before the platform flush queue sees its modal state. Model writes
     * remain on the application dispatcher (edt). */
    private fun <T> ui(action: () -> T): T {
        check(!SwingUtilities.isEventDispatchThread())
        val task = FutureTask(Callable(action))
        SwingUtilities.invokeLater(task)
        try { return task.get(30, TimeUnit.SECONDS) } finally { if (!task.isDone) task.cancel(false) }
    }

    private fun <T> edt(action: () -> T): T {
        check(!SwingUtilities.isEventDispatchThread())
        val task = FutureTask(Callable(action))
        // Observe the active modal state without touching PSI/VFS; then run the test
        // operation through the application dispatcher with that concrete state.
        // The native dialogs above are entered from a write-safe non-modal context.
        SwingUtilities.invokeLater {
            ApplicationManager.getApplication().invokeLater(task, ModalityState.current())
        }
        try { return task.get(30, TimeUnit.SECONDS) } finally { if (!task.isDone) task.cancel(false) }
    }
    private fun progress(phase: String, label: String) {
        writeJson(output.resolve("progress.json"), mapOf("runId" to runId, "suite" to suite, "id" to activeCase,
            "sequence" to ++progressSequence, "phase" to phase, "label" to label))
    }

    private fun await(label: String, seconds: Long, condition: () -> Boolean) {
        progress("wait", label)
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (System.nanoTime() < until) {
            check(!project.isDisposed) { "Fixture project closed while waiting for $label" }
            if (condition()) { progress("ready", label); return }
            Thread.sleep(150) // Test-only bounded observation, not product polling.
        }
        error("Timed out waiting for $label after ${seconds}s")
    }
    private fun writeJson(path: Path, value: Any) {
        val temporary = path.resolveSibling(path.fileName.toString() + ".tmp")
        Files.writeString(temporary, gson.toJson(value))
        // Publish complete records atomically. REPLACE_EXISTING alone may
        // unlink the old marker before renaming the new one on the runner.
        Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}

private fun goRootUrl(path: Path): String = com.intellij.openapi.vfs.VirtualFileManager.constructUrl("file", path.toString().replace(java.io.File.separatorChar, '/'))
