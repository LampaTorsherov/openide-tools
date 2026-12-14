package io.github.lampatorsherov.openide.tools.go

import com.google.gson.GsonBuilder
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
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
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
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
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
        if (project.basePath != root.resolve("project").toString() || !started.compareAndSet(false, true)) return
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
                    case("U08-populated-project", ::populatedProject)
                    case("U09-new-project-wizard", ::newProjectWizard)
                }
            }
        } catch (e: Throwable) {
            writeJson(output.resolve("harness-error.json"), mapOf("message" to e.stackTraceToString()))
            failures.add("harness")
        } finally {
            writeJson(output.resolve("finished.json"), mapOf("runId" to runId, "suite" to suite, "failed" to failures))
        }
    }

    private fun case(id: String, action: () -> Unit): Boolean {
        activeCase = id
        val start = System.nanoTime()
        println("GO ACCEPTANCE START $id")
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
            val remaining = ui { GoAcceptanceModalGuard.newDialogs(baseline).map { it.title } }
            check(remaining.isEmpty()) { "Acceptance case left open dialogs: $remaining" }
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
        }
        // If isolation cannot be restored, stop the suite with a recorded case failure
        // and a harness error instead of entering a synchronous VFS wait behind a modal.
        recoveryFailure?.let { throw IllegalStateException("Cannot safely continue after $id", it) }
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
                "themeDark" to theme.isDark, "themeRequested" to requestedTheme, "fixture" to "single-module-then-populated-v1",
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
        // Fresh imports may intentionally leave the SDK registry empty; verify
        // the actual project resolution, not an invented required registration.
        val configuration = ProbeSettings.projectConfiguration(project)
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
        await("gopls initialized", 150) {
            state = edt {
                val clients = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                val client = clients.singleOrNull() ?: return@edt null
                val result = client.initializeResult ?: return@edt null
                if (!goSessionCurrent(project, client)) return@edt null
                mapOf("clients" to clients.size, "serverName" to result.serverInfo?.name, "serverVersion" to result.serverInfo?.version)
            }
            state != null
        }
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

    private fun factory(kind: GoExecutionKind): ConfigurationFactory = when (kind) {
        GoExecutionKind.BUILD -> ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java)
        GoExecutionKind.TEST -> ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java)
        GoExecutionKind.TOOL -> ConfigurationTypeUtil.findConfigurationType(GoCommandType::class.java)
    }.configurationFactories.single()

    /** Real RunManager + ProgramRunner, not direct CLI or GoNativeExecution substitution. */
    private fun execute(kind: GoExecutionKind, buildOnly: Boolean = false, before: GoBeforeRunTask? = null,
                        toolCommand: String = "version", traceLabel: String = activeCase) {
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
                cfg.beforeRunTasks = listOfNotNull(before)
                if (before != null) cfg.arguments = "require-prepared"
                cfg.captureIntent(cfg.local, resetMissingBinding = true)
                cfg.checkConfiguration()
                manager.addConfiguration(s)
                if (before != null) check(cfg.beforeRunTasks.any { it is GoBeforeRunTask && it.isEnabled && it.toolId == before.toolId }) {
                    "Before Launch task lost during native registration"
                }
                manager.selectedConfiguration = s
            }
        }
        val handler = AtomicReference<ProcessHandler?>()
        val exit = AtomicReference<Int?>()
        val console = StringBuilder()
        val connection = project.messageBus.connect()
        try {
            connection.subscribe(ExecutionManager.EXECUTION_TOPIC, object : ExecutionListener {
                override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
                    if (env.runProfile.name != name) return
                    handler.set(processHandler)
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
            edt { ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance()) }
            await("$kind terminated", 180) { exit.get() != null }
            check(handler.get() != null && exit.get() == 0) { "$kind failed: exit=${exit.get()}" }
            if (buildOnly) {
                check(Files.isRegularFile(executable) && Files.size(executable) > 0) { "Build output missing" }
                check(!Files.exists(marker)) { "Build-only executed program" }
            } else if (kind != GoExecutionKind.TOOL) {
                val expected = if (kind == GoExecutionKind.TEST) "GO_ACCEPTANCE_TEST" else "GO_ACCEPTANCE_RUN"
                check(Files.readString(marker) == expected) { "Native $kind did not produce expected fixture output" }
            }
            screenshot("$traceLabel-completed", null)
        } finally {
            writeJson(traces.resolve("$traceLabel.json"), mapOf("kind" to kind.name, "exitCode" to exit.get(),
                "buildOnly" to buildOnly, "handler" to handler.get()?.javaClass?.name,
                "beforeLaunchRequested" to (before != null), "preparationMarkerPresent" to Files.isRegularFile(directory.resolve("prepare-marker.txt")),
                "executionMarkerPresent" to Files.isRegularFile(marker),
                "consolePrefix" to synchronized(console) { console.toString() }))
            handler.get()?.takeUnless { it.isProcessTerminated }?.let { edt { it.destroyProcess() } }
            connection.disconnect()
            edt { RunManager.getInstance(project).removeConfiguration(settings) }
        }
    }

    /** FA-D02: native Go Tool changes a disposable GOENV outside all project
     * content roots. Disabled auto-sync still invalidates the resolved graph. */
    private fun toolInvalidation() {
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val envFile = root.resolve("go-env")
        check(System.getenv("GOENV") == envFile.toString() && !envFile.startsWith(root.resolve("project")))
        val original = edt { ProbeSettings.coreDraft(project) }
        fun auto(enabled: Boolean) = edt {
            val saved = ProbeSettings.coreDraft(project)
            ProbeSettings.applyProjectCore(project, saved.copy(autoSync = enabled), saved)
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
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "SDKs")
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        await("resolved graph before opening Settings", 180) {
            sync.snapshot.status == GoResolutionStatus.RESOLVED && sync.snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT
        }
        val expected = sync.snapshot
        val configuration = edt { GoProjectConfigurable(project) }
        withSettings(configuration, "GoTools.ProjectStructure", { dialog -> navigation(dialog, pages) != null }) { dialog ->
            awaitProjectObservations(dialog, expected)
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
                    val details = edt { find<JToggleButton>(dialog) { it.text == "Details" }.singleOrNull() }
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
            val saved = ProbeSettings.autoLibraries(project)
            edt { box.doClick(); check(configuration.isModified()) { "Checkbox did not modify draft" }; configuration.reset() }
            check(edt { !configuration.isModified() && box.isSelected == saved }) { "Reset did not restore saved draft" }
            check(ProbeSettings.autoLibraries(project) == saved) { "Draft leaked into project settings" }
            check(allProblems.isEmpty()) { allProblems.joinToString("\n") }
        }
        // A newly created Configurable must publish its own snapshot, not rows
        // retained by the disposed UI from the first modal window.
        val reopened = edt { GoProjectConfigurable(project) }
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
                val details = edt { find<JToggleButton>(dialog) { it.text == "Details" }.singleOrNull() }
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
        val baseline = ProbeSettings.coreDraft(project)
        val sync = project.getService(GoLibrarySynchronizer::class.java)
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "SDKs")
        val go = requireNotNull(GoToolchain.resolve("go", ""))
        val home = requireNotNull(GoToolchain.configuredHome(ProbeSettings.projectConfiguration(project)))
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
            edt { ProbeSettings.applyProjectCore(project, draft, baseline) }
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
                click(edt { find<JToggleButton>(dialog) { it.text == "Details" }.single() })
                await("both real modules in modal table", 30) { edt {
                    val t = table("Module", "Go", "Context", "Status")
                    (0 until t.rowCount).map { t.getValueAt(it, 0) }.containsAll(listOf("example.invalid/acceptance", "example.invalid/member"))
                } }
                val moduleGeometry = captureTabs("$activeCase-modules", dialog)
                check(moduleGeometry.isEmpty()) { moduleGeometry.joinToString("\n") }
                page("Dependencies")
                click(edt { find<JToggleButton>(dialog) { it.text == "Details" }.single() })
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
                check(ProbeSettings.coreDraft(project) == draft) { "SDK draft leaked before Apply" }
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
                click(dialogButton(preview, "Cancel"))
                await("workspace edit canceled", 20) { edt { !preview.isShowing && add.isEnabled } }
                check(Files.readAllBytes(manifest).contentEquals(original)) { "Cancel changed saved go.work" }
                preview = addPreview()
                val external = original + "\n// FA external edit\n".toByteArray()
                Files.write(manifest, external)
                click(dialogButton(preview, "OK"))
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
                click(dialogButton(preview, "OK"))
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
                click(dialogButton(drop, "OK"))
                await("selected workspace use removed", 180) { current(false) && sync.snapshot.currentContexts.none { c -> c.mainModules.any { it.path == "example.invalid/extra" } } }
                check(!Files.readString(manifest).contains("extra-module"))
            }
            check(ProbeSettings.coreDraft(project) == draft) { "Canceled Settings published SDK selection" }
            writeJson(traces.resolve("$activeCase-fixture.json"), mapOf("runId" to runId, "modules" to listOf("example.invalid/acceptance", "example.invalid/member"),
                "vendorTransition" to true, "registeredSdk" to sdk.name, "cancel" to true, "conflict" to true, "addAndRemoveUse" to true))
        } finally {
            edt {
                val saved = ProbeSettings.coreDraft(project)
                if (saved != baseline) ProbeSettings.applyProjectCore(project, baseline, saved)
                com.intellij.openapi.application.WriteAction.run<RuntimeException> { sdkTable.removeJdk(sdk) }
            }
        }
    }

    private fun dialogMessages(dialog: Dialog): String = GoAcceptanceGeometry.descendants(dialog).filter { it.isShowing }.mapNotNull { c ->
        when (c) { is JLabel -> c.text; is JTextArea -> c.text; is javax.swing.JEditorPane -> c.text; else -> null }
    }.filter { it.isNotBlank() }.joinToString(" | ")

    private fun awaitWorkspacePreview(existing: Set<Window>): Dialog {
        var result: Dialog? = null
        await("workspace edit preview or rejection", 90) { edt {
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

    /** Registered native New Project shell. Exercise Go-specific controls and Cancel without opening a second project. */
    private fun newProjectWizard() {
        val existing = ui { Window.getWindows().filter { it.isShowing }.toSet() }
        val action = ui { requireNotNull(ActionManager.getInstance().getAction("NewProject")) }
        val before = Files.list(root.resolve("project")).use { stream -> stream.map(Path::toString).sorted().toList() }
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
            task.get(30, TimeUnit.SECONDS)
            await("native wizard closed", 15) { ui { !dialog.isShowing } }
            check(Files.list(root.resolve("project")).use { stream -> stream.map(Path::toString).sorted().toList() } == before) { "Canceled wizard changed fixture project entries" }
        } catch (e: Throwable) {
            runCatching { screenshot("$activeCase-wizard-desktop-failure", null) }
            runCatching { wizard?.let { capture("$activeCase-wizard-failure", it, false) } }
            runCatching { recoverWindows(existing) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        } finally {
            activeDialog = null
        }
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
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "SDKs")
        val configuration = edt { GoProjectConfigurable(project) }
        val initial = ProbeSettings.autoLibraries(project)
        withSettings(configuration, "GoTools.ProjectStructure", { dialog -> navigation(dialog, pages) != null }) { dialog ->
            edt { requireNotNull(navigation(dialog, pages)).selectedIndex = pages.indexOf("Dependencies") }
            val checkbox = edt { find<JCheckBox>(dialog) { it.text == "Automatic dependency refresh" }.single() }
            fun trace(stage: String) {
                writeJson(traces.resolve("$activeCase-$stage.json"), edt {
                    mapOf("checked" to checkbox.isSelected, "draftModified" to configuration.isModified(),
                        "saved" to ProbeSettings.autoLibraries(project), "applyEnabled" to
                            find<AbstractButton>(dialog) { it.text?.replace("&", "")?.trim() == "Apply" }.singleOrNull()?.isEnabled)
                })
            }
            fun publish(expected: Boolean) {
                // Native settings modification tracking observes real input events;
                // do not simulate Apply by directly invoking Configurable.apply().
                click(checkbox)
                try {
                    await("changed auto-sync draft", 10) { edt { checkbox.isSelected == expected && configuration.isModified() } }
                    check(ProbeSettings.autoLibraries(project) != expected) { "Draft was published before Apply" }
                    await("enabled Apply button", 10) { edt {
                        find<AbstractButton>(dialog) { it.text?.replace("&", "")?.trim() == "Apply" && it.isEnabled }.size == 1
                    } }
                    click(edt { find<AbstractButton>(dialog) { it.text?.replace("&", "")?.trim() == "Apply" && it.isEnabled }.single() })
                    await("persisted auto-sync setting", 30) { ProbeSettings.autoLibraries(project) == expected && edt { !configuration.isModified() } }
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
        check(ProbeSettings.autoLibraries(project) == initial) { "Cancel published an uncommitted draft" }
    }

    private fun globalSettings() {
        val configuration = edt { GoProbeConfigurable() }
        val sections = listOf("Tools", "Build", "Environment", "Editor", "Inlay hints", "Advanced")
        fun tabs(dialog: Dialog) = find<JTabbedPane>(dialog) { tab -> (0 until tab.tabCount).map(tab::getTitleAt) == sections }.singleOrNull()
        withSettings(configuration, "GoTools.Acceptance.Settings", { dialog -> tabs(dialog) != null }) { dialog ->
            val errors = mutableListOf<String>()
            for ((step, size) in sizes.withIndex()) {
                val (width, height) = size
                resize(dialog, width, height)
                errors.addAll(captureTabs("$activeCase-step$step-$width-$height", dialog))
            }
            val saved = ProbeSettings.enabled("semanticTokens")
            edt {
                requireNotNull(configuration.enableSearch("semantic highlighting")).run()
                check(tabs(dialog)?.selectedIndex == sections.indexOf("Editor"))
                val box = find<JCheckBox>(dialog) { it.text == "Semantic highlighting" }.single()
                box.doClick(); check(configuration.isModified())
                configuration.reset(); check(!configuration.isModified() && box.isSelected == saved)
            }
            check(ProbeSettings.enabled("semanticTokens") == saved)
            check(errors.isEmpty()) { errors.joinToString("\n") }
        }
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
        val action = edt { checkNotNull(ActionManager.getInstance().getAction("editRunConfigurations")) }
        val task = postModal {
            val context = SimpleDataContext.builder().add(CommonDataKeys.PROJECT, project).build()
            action.actionPerformed(AnActionEvent.createEvent(action, context, null, ActionPlaces.UNKNOWN, ActionUiKind.NONE, null))
        }
        var shell: Dialog? = null
        try {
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

    private fun withRegisteredSettings(name: String, match: (Dialog) -> Boolean, test: (Dialog) -> Unit) {
        val existing = ui { Window.getWindows().filter { it.isShowing }.toSet() }
        val result = postModal { ShowSettingsUtil.getInstance().showSettingsDialog(project, name) }
        var dialog: Dialog? = null
        try {
            await("registered Settings $name", 45) {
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

    private fun withSettings(config: com.intellij.openapi.options.Configurable, key: String, match: (Dialog) -> Boolean, test: (Dialog) -> Unit) {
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
            val cancel = edt { find<AbstractButton>(owned) { it.text?.replace("&", "")?.trim() == "Cancel" }.singleOrNull() }
            click(checkNotNull(cancel) { "Native Cancel button not found" })
            check(!result.get(30, TimeUnit.SECONDS)) { "Cancel unexpectedly applied the dialog" }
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

    private fun click(button: AbstractButton) {
        awaitUnobstructed(button, button.text ?: "button")
        ui { GoAcceptanceGeometry.reveal(button) }
        robot.waitForIdle()
        val point = ui {
            check(button.isShowing && button.isEnabled) { "Button not available: ${button.text}" }
            val window = requireNotNull(SwingUtilities.getWindowAncestor(button))
            check(GoAcceptanceGeometry.hitTarget(window, button)) { "Button hit target is obstructed: ${button.text}" }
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
    private fun await(label: String, seconds: Long, condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (System.nanoTime() < until) {
            check(!project.isDisposed) { "Fixture project closed while waiting for $label" }
            if (condition()) return
            Thread.sleep(150) // Test-only bounded observation, not product polling.
        }
        error("Timed out waiting for $label after ${seconds}s")
    }
    private fun writeJson(path: Path, value: Any) {
        val temporary = path.resolveSibling(path.fileName.toString() + ".tmp")
        Files.writeString(temporary, gson.toJson(value))
        Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING)
    }
}
