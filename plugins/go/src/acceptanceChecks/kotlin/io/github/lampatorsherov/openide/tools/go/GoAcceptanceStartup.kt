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
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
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
    private val failures = mutableListOf<String>()
    private var activeCase = "startup"
    private var activeDialog: Dialog? = null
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
                    case("I08-tool") { execute(GoExecutionKind.TOOL) }
                    case("I09-before-launch") { beforeLaunch() }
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
        var error: String? = null
        try {
            action()
        } catch (e: Throwable) {
            error = e.stackTraceToString()
            failures.add(id)
            // Screen evidence is still useful if the EDT is blocked.
            runCatching { screenshot("$id-desktop-failure", null) }
            runCatching { capture("$id-failure", activeDialog ?: edt { mainWindow() }, checkGeometry = false) }
        } finally {
            val dialog = activeDialog
            activeDialog = null
            if (dialog != null) runCatching { edt { if (dialog.isShowing) dialog.dispose() } }
            writeJson(cases.resolve("$id.json"), mapOf("runId" to runId, "id" to id, "status" to if (error == null) "PASS" else "FAIL",
                "seconds" to (System.nanoTime() - start) / 1e9, "error" to error))
            println("GO ACCEPTANCE ${if (error == null) "PASS" else "FAIL"} $id")
        }
        return error == null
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
        val metadata = edt {
            mapOf("runId" to runId, "build" to ApplicationInfo.getInstance().build.asStringWithoutProductCode(),
                "java" to System.getProperty("java.version"), "go" to go, "gopls" to gopls,
                "laf" to UIManager.getLookAndFeel().name,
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

    private fun gopls() {
        val file = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve("project/main.go")))
        edt { OpenFileDescriptor(project, file).navigate(true) }
        await("source opened", 60) { edt { FileEditorManager.getInstance(project).openFiles.contains(file) } }
        await("gopls initialized", 150) { edt {
            LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                .count { it.initializeResult != null } == 1
        } }
        val state = edt {
            val clients = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
            check(clients.size == 1) { "Expected one registered Go LSP client; got ${clients.size}" }
            val result = requireNotNull(clients.single().initializeResult)
            mapOf("clients" to clients.size, "serverName" to result.serverInfo?.name, "serverVersion" to result.serverInfo?.version)
        }
        writeJson(traces.resolve("$activeCase.json"), state)
        screenshot("$activeCase-editor", null)
    }

    private fun factory(kind: GoExecutionKind): ConfigurationFactory = when (kind) {
        GoExecutionKind.BUILD -> ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java)
        GoExecutionKind.TEST -> ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java)
        GoExecutionKind.TOOL -> ConfigurationTypeUtil.findConfigurationType(GoCommandType::class.java)
    }.configurationFactories.single()

    /** Real RunManager + ProgramRunner, not direct CLI or GoNativeExecution substitution. */
    private fun execute(kind: GoExecutionKind, buildOnly: Boolean = false, before: GoBeforeRunTask? = null) {
        val directory = root.resolve("project")
        val executable = root.resolve("build-output")
        val marker = directory.resolve(if (kind == GoExecutionKind.TEST) "test-marker.txt" else "run-marker.txt")
        Files.deleteIfExists(marker)
        if (buildOnly) Files.deleteIfExists(executable)
        val name = "Acceptance $activeCase"
        val settings = edt {
            val manager = RunManager.getInstance(project)
            manager.createConfiguration(name, factory(kind)).also { s ->
                val cfg = s.configuration as GoExecutionConfiguration
                cfg.target = if (kind == GoExecutionKind.TOOL) "version" else "."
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
            screenshot("$activeCase-completed", null)
        } finally {
            writeJson(traces.resolve("$activeCase.json"), mapOf("kind" to kind.name, "exitCode" to exit.get(),
                "buildOnly" to buildOnly, "handler" to handler.get()?.javaClass?.name,
                "beforeLaunchRequested" to (before != null), "preparationMarkerPresent" to Files.isRegularFile(directory.resolve("prepare-marker.txt")),
                "executionMarkerPresent" to Files.isRegularFile(marker),
                "consolePrefix" to synchronized(console) { console.toString() }))
            handler.get()?.takeUnless { it.isProcessTerminated }?.let { edt { it.destroyProcess() } }
            connection.disconnect()
            edt { RunManager.getInstance(project).removeConfiguration(settings) }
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

    private fun projectStructure() {
        val pages = listOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "SDKs")
        val configuration = edt { GoProjectConfigurable(project) }
        withSettings(configuration, "GoTools.ProjectStructure", { dialog -> navigation(dialog, pages) != null }) { dialog ->
            val nav = edt { requireNotNull(navigation(dialog, pages)) }
            val allProblems = mutableListOf<String>()
            for ((step, size) in sizes.withIndex()) {
                val (width, height) = size
                resize(dialog, width, height)
                for ((i, page) in pages.withIndex()) {
                    // Real pointer event in the actual native modal window.
                    val point = edt {
                        nav.ensureIndexIsVisible(i)
                        val bounds = requireNotNull(nav.getCellBounds(i, i))
                        nav.locationOnScreen.let { java.awt.Point(it.x + bounds.x + bounds.width / 2, it.y + bounds.y + bounds.height / 2) }
                    }
                    robot.mouseMove(point.x, point.y)
                    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                    await("select $page", 5) { edt { nav.selectedIndex == i } }
                    allProblems.addAll(captureTabs("$activeCase-step$step-$width-$height-$page", dialog))
                }
            }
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
        withSettings(configuration, "GoTools.Acceptance.Settings", { dialog ->
            find<JCheckBox>(dialog) { it.text == "Semantic highlighting" }.isNotEmpty()
        }) { dialog ->
            val errors = mutableListOf<String>()
            for ((step, size) in sizes.withIndex()) {
                val (width, height) = size
                resize(dialog, width, height); errors.addAll(captureTabs("$activeCase-step$step-$width-$height", dialog))
            }
            val saved = ProbeSettings.enabled("semanticTokens")
            edt {
                val box = find<JCheckBox>(dialog) { it.text == "Semantic highlighting" }.single()
                box.doClick(); check(configuration.isModified())
                configuration.reset(); check(!configuration.isModified() && box.isSelected == saved)
            }
            check(ProbeSettings.enabled("semanticTokens") == saved)
            check(errors.isEmpty()) { errors.joinToString("\n") }
        }
    }

    /** Actual production Run SettingsEditor mounted in a real window. The
     * native RunManager modal shell itself is not claimed by this fixture. */
    private fun runEditor(kind: GoExecutionKind) {
        val go = requireNotNull(GoToolchain.resolve("go", ""))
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
                resize(dialog, width, height); errors.addAll(captureTabs("$activeCase-step$step-$width-$height", dialog))
            }
            edt {
                editor.applyTo(cfg); cfg.checkConfiguration()
                if (kind != GoExecutionKind.TOOL) check(cfg.flags == "-v") { "Build options lost the per-run flag" }
            }
            check(errors.isEmpty()) { errors.joinToString("\n") }
        } finally { edt { dialog.dispose(); Disposer.dispose(editor) }; activeDialog = null }
    }

    private fun withSettings(config: com.intellij.openapi.options.Configurable, key: String, match: (Dialog) -> Boolean, test: (Dialog) -> Unit) {
        val existing = edt { Window.getWindows().toSet() }
        val result = FutureTask(Callable { ShowSettingsUtil.getInstance().editConfigurable(project, key, config, true) })
        SwingUtilities.invokeLater(result)
        var dialog: Dialog? = null
        await("native settings dialog $key", 45) {
            dialog = edt { Window.getWindows().filterIsInstance<Dialog>().singleOrNull { it !in existing && it.isShowing && match(it) } }
            dialog != null
        }
        val owned = requireNotNull(dialog)
        activeDialog = owned
        test(owned)
        val cancel = edt { find<AbstractButton>(owned) { it.text?.replace("&", "")?.trim() == "Cancel" }.singleOrNull() }
        click(checkNotNull(cancel) { "Native Cancel button not found" })
        check(!result.get(30, TimeUnit.SECONDS)) { "Cancel unexpectedly applied the dialog" }
        activeDialog = null
    }

    private fun navigation(root: Component, pages: List<String>): JList<*>? = find<JList<*>>(root) { list ->
        (0 until list.model.size).map { list.model.getElementAt(it).toString() } == pages
    }.singleOrNull()

    private inline fun <reified T : Component> find(root: Component, noinline predicate: (T) -> Boolean): List<T> =
        GoAcceptanceGeometry.descendants(root).filterIsInstance<T>().filter { it.isShowing && predicate(it) }.toList()

    private fun awaitUnobstructed(component: Component, label: String) {
        await("unobstructed test window for $label", 10) { edt {
            val window = (component as? Window) ?: SwingUtilities.getWindowAncestor(component)
            val owners = generateSequence(window) { it.owner }.toSet()
            Window.getWindows().filterIsInstance<Dialog>().none { it.isShowing && it.isModal && it !in owners }
        } }
    }

    private fun click(button: AbstractButton) {
        awaitUnobstructed(button, button.text ?: "button")
        val point = edt {
            check(button.isShowing && button.isEnabled) { "Button not available: ${button.text}" }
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
        edt { dialog.size = Dimension(width, height); dialog.setLocationRelativeTo(mainWindow()); dialog.validate() }
        robot.waitForIdle()
        edt { dialog.validate() }
    }

    private fun captureTabs(label: String, dialog: Dialog): List<String> {
        val problems = mutableListOf<String>()
        val content = (dialog as? JDialog)?.contentPane ?: dialog
        problems.addAll(capture("$label-main", content, true))
        val tabs = edt { find<JTabbedPane>(content) { it.tabCount > 1 } }
        for ((index, tab) in tabs.withIndex()) {
            val original = edt { tab.selectedIndex }
            try {
                for (i in 0 until edt { tab.tabCount }) {
                    if (!edt { tab.isShowing && tab.isEnabledAt(i) }) continue
                    edt { tab.selectedIndex = i; dialog.validate() }
                    robot.waitForIdle()
                    problems.addAll(capture("$label-tab$index-$i", content, true))
                }
            } finally { edt { tab.selectedIndex = original; dialog.validate() } }
        }
        return problems
    }

    private fun capture(label: String, component: Component, checkGeometry: Boolean): List<String> {
        if (checkGeometry) awaitUnobstructed(component, label)
        val snapshot = edt { GoAcceptanceGeometry.inspect(component) }
        writeJson(geometry.resolve("$label.json"), snapshot)
        screenshot(label, edt { ((component as? Window) ?: SwingUtilities.getWindowAncestor(component))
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

    private fun <T> edt(action: () -> T): T {
        check(!SwingUtilities.isEventDispatchThread())
        val task = FutureTask(Callable(action))
        SwingUtilities.invokeLater(task)
        return task.get(30, TimeUnit.SECONDS)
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
