package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.ExecutionException
import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionResult
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.Executor
import com.intellij.execution.RunManager
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.execution.configurations.*
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessAdapter
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.util.execution.ParametersListUtil
import javax.swing.*
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBCheckBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import java.nio.file.Files
import java.nio.file.Path
import org.jdom.Element

class GoCommandType : ConfigurationTypeBase("OpenIDEGoCommand", "Go Tool", "Explicit Go module, workspace and tool commands", NotNullLazyValue.createValue { GoIcons.TOOL }) {
    init { addFactory(GoExecutionFactory(this, false, true)) }
}
class GoBuildType : ConfigurationTypeBase("OpenIDEGoBuild", "Go Build", "Build or run a Go package", NotNullLazyValue.createValue { GoIcons.BUILD }) {
    init { addFactory(GoExecutionFactory(this, false)) }
}
class GoTestType : ConfigurationTypeBase("OpenIDEGoTest", "Go Test", "Execute Go tests or benchmarks", NotNullLazyValue.createValue { GoIcons.TEST }) {
    init { addFactory(GoExecutionFactory(this, true)) }
}
private class GoExecutionFactory(type: ConfigurationType, private val test: Boolean, private val tool: Boolean = false) : ConfigurationFactory(type) {
    override fun getId() = if (tool) "OpenIDEGoCommand" else if (test) "OpenIDEGoTest" else "OpenIDEGoBuild"
    override fun createTemplateConfiguration(project: Project): RunConfiguration = GoExecutionConfiguration(project, this, if (tool) "Go Tool" else if (test) "Go Test" else "Go Build", test, tool)
    override fun getOptionsClass(): Class<out com.intellij.openapi.components.BaseState> = LocatableRunConfigurationOptions::class.java
}
private class GoExecutionConfiguration(project: Project, factory: ConfigurationFactory, name: String, private val test: Boolean, private val tool: Boolean) :
    LocatableConfigurationBase<LocatableRunConfigurationOptions>(project, factory, name) {
    override fun suggestedName(): String {
        val kind = if (tool) "Go Tool" else if (test) "Go Test" else "Go Build"
        val selected = target.orEmpty()
        return if (selected.isBlank() || selected == "." || selected == "./...") kind else "$kind: $selected"
    }
    fun isBuildConfiguration() = !test && !tool
    var target = if (tool) "mod tidy" else if (test) "./..." else "."
    var directory = ""
    var flags = ""
    var arguments = ""
    private var environmentId = java.util.UUID.randomUUID().toString()
    var environmentText = ""
    fun researchEnvironmentId() = environmentId
    var buildOnly = false
    override fun readExternal(element: Element) {
        super.readExternal(element)
        target = element.getAttributeValue("goTarget") ?: target
        directory = element.getAttributeValue("goDirectory").orEmpty()
        flags = element.getAttributeValue("goFlags").orEmpty()
        arguments = element.getAttributeValue("goArguments").orEmpty()
        environmentId = element.getAttributeValue("goEnvironmentId") ?: environmentId
        environmentText = ProbeSettings.localProjectGet(project, "run.env.$environmentId")
        buildOnly = element.getAttributeValue("goBuildOnly") == "true"
    }
    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("goTarget", target); element.setAttribute("goDirectory", directory)
        element.setAttribute("goFlags", flags); element.setAttribute("goArguments", arguments)
        element.setAttribute("goEnvironmentId", environmentId); element.removeAttribute("goEnvironment")
        ProbeSettings.localProjectPut(project, "run.env.$environmentId", environmentText)
        element.setAttribute("goBuildOnly", buildOnly.toString())
    }
    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = object : SettingsEditor<GoExecutionConfiguration>() {
        private val target = JBTextField(30); private val dir = TextFieldWithBrowseButton(); private val flags = JBTextField(30); private val args = JBTextField(30)
        private val env = JBTextArea(4, 30); private val build = JBCheckBox("Build only (do not execute)")
        override fun resetEditorFrom(s: GoExecutionConfiguration) {
            target.text = s.target; dir.text = s.directory; flags.text = s.flags; args.text = s.arguments; env.text = s.environmentText; build.isSelected = s.buildOnly
        }
        override fun applyEditorTo(s: GoExecutionConfiguration) {
            s.target = target.text.trim(); s.directory = dir.text.trim(); s.flags = flags.text; s.arguments = args.text; s.environmentText = env.text; s.buildOnly = build.isSelected
        }
        override fun createEditor(): JComponent = GoForm().apply {
            dir.addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleFolderDescriptor())
            field(if (tool) "Command" else "Package / files", target,
                if (tool) "For example: mod tidy, work sync, generate ./..." else "Package path or quoted list of Go files.")
            field("Working directory", dir, "Empty uses the single resolved module, or the project root.")
            if (!tool) {
                field("Go tool arguments", flags, "For example: -tags=integration")
                field(if (test) "Test binary arguments" else "Program arguments", args)
            }
            field("Environment overrides", JBScrollPane(env), "One KEY=VALUE entry per line.")
            if (!test && !tool) full(build)
            finish()
        }
    }
    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? {
        // Debug is intentionally not advertised by this command-line runner.
        if (executor.id != "Run") return null
        return object : CommandLineState(environment) {
            override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
                if (!test) return super.execute(executor, runner)
                val process = startProcess()
                val properties = SMTRunnerConsoleProperties(this@GoExecutionConfiguration, "Go", executor)
                properties.setIdBasedTestTree(true)
                val console = SMTestRunnerConnectionUtil.createAndAttachConsole("Go", process, properties)
                return DefaultExecutionResult(console, process)
            }
            override fun startProcess(): ProcessHandler {
                if (!TrustedProjects.isProjectTrusted(project)) throw ExecutionException("Trust the project first")
                val root = project.basePath ?: throw ExecutionException("No local project root")
                if (root.startsWith("//") || root.startsWith("\\\\")) throw ExecutionException("Remote execution is not implemented")
                val base = Path.of(root)
                val members = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot?.currentContexts?.flatMap { it.members }?.distinct().orEmpty()
                val cwd = try {
                    if (directory.isNotBlank()) base.resolve(directory).normalize()
                    else if (tool) base
                    else members.singleOrNull() ?: base
                } catch (_: Exception) { throw ExecutionException("Invalid working directory") }
                if (!Files.isDirectory(cwd)) throw ExecutionException("Working directory does not exist")
                val targets = ParametersListUtil.parse(target)
                if (targets.isEmpty() || (!tool && targets.any { it.startsWith("-") })) throw ExecutionException("Enter package paths or Go files, not flags")
                val overrides = linkedMapOf<String, String?>()
                for (line in environmentText.lineSequence().filter { it.isNotBlank() }) {
                    val eq = line.indexOf('='); if (eq <= 0 || !line.substring(0, eq).matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) throw ExecutionException("Invalid environment entry")
                    overrides[line.substring(0, eq)] = line.substring(eq + 1)
                }
                val invocation = try { GoToolchain.invocation(ProbeSettings.projectConfiguration(project), overrides) }
                    catch (_: IllegalArgumentException) { throw ExecutionException("Invalid Go project configuration") }
                    ?: throw ExecutionException("Go not found. Configure its path in Settings > Go.")
                val researchProcess = if (GoResearchTrace.enabled(project)) GoResearchTrace.id() else 0L
                fun observe(handler: ProcessHandler): ProcessHandler {
                    if (researchProcess != 0L) handler.addProcessListener(object : ProcessAdapter() {
                        override fun startNotified(event: ProcessEvent) { GoResearchTrace.event(project, "execution.started", "process=$researchProcess") }
                        override fun processWillTerminate(event: ProcessEvent, willBeDestroyed: Boolean) { GoResearchTrace.event(project, "execution.willTerminate", "process=$researchProcess destroy=$willBeDestroyed") }
                        override fun processTerminated(event: ProcessEvent) { GoResearchTrace.event(project, "execution.terminated", "process=$researchProcess exit=${event.exitCode}") }
                    })
                    return handler
                }
                if (researchProcess != 0L) GoResearchTrace.event(project, "execution.plan", "process=$researchProcess tool=$tool test=$test buildOnly=$buildOnly cwd=${GoResearchTrace.path(cwd.toString())}")
                val go = invocation.executable
                val env = invocation.environment
                val params = mutableListOf(go)
                if (tool) {
                    if (targets.first() !in setOf("mod", "work", "get", "generate", "vet", "list", "env", "tool", "version", "clean"))
                        throw ExecutionException("Unsupported Go Tool command")
                    params.addAll(targets)
                    val commandLine = GeneralCommandLine(params).withWorkDirectory(cwd.toString()).withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE).withEnvironment(env)
                    return observe(ProcessHandlerFactory.getInstance().createColoredProcessHandler(commandLine)).also { handler ->
                        ProcessTerminatedListener.attach(handler)
                        if (targets.first() in setOf("mod", "work", "get")) handler.addProcessListener(object : ProcessAdapter() {
                            override fun processTerminated(event: ProcessEvent) {
                                if (!project.isDisposed) project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.request()
                            }
                        })
                    }
                }
                params.add(if (test) "test" else if (buildOnly) "build" else "run")
                if (test) params.add("-json")
                params.addAll(invocation.packageFlags); params.addAll(invocation.buildFlags); params.addAll(ParametersListUtil.parse(flags)); params.addAll(targets)
                val programArgs = ParametersListUtil.parse(arguments)
                if (test && programArgs.isNotEmpty()) params.add("-args")
                if (!buildOnly || test) params.addAll(programArgs)
                val commandLine = GeneralCommandLine(params).withWorkDirectory(cwd.toString()).withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE).withEnvironment(env)
                return observe(if (test) GoTestProcess(commandLine) else ProcessHandlerFactory.getInstance().createColoredProcessHandler(commandLine)).also { ProcessTerminatedListener.attach(it) }
            }
        }
    }
}

/** Executes a transient build-only configuration, never mutating the selected Run configuration. */
class GoBuildAction : DumbAwareAction() {
    // Last observed states only, for the explicit Build UI diagnostic. No listener or polling.
    @Volatile internal var toolbarContext: String = "not updated"
        private set
    @Volatile internal var menuContext: String = "not updated"
        private set

    private fun contextProject(e: AnActionEvent): Project? {
        e.project?.let { return it }
        // Header/menu updates may have no focused editor. Never choose between open projects.
        if (!e.isFromActionToolbar && !e.isFromMainMenu) return null
        return ProjectManager.getInstance().openProjects.singleOrNull()
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val project = contextProject(e)
        val enabled = project != null && isDedicatedGoProject(project)
        e.presentation.isEnabledAndVisible = enabled
        e.presentation.icon = AllIcons.Actions.Compile
        if (e.isFromActionToolbar || e.isFromMainMenu) {
            val state = when {
                project == null -> "no unambiguous project"
                !enabled -> "not a dedicated Go project"
                e.project == null -> "single-project fallback; visible"
                else -> "event project; visible"
            }
            if (e.isFromActionToolbar) toolbarContext = state
            if (e.isFromMainMenu) menuContext = state
        }
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = contextProject(e) ?: return
        if (!isDedicatedGoProject(project)) return
        val manager = RunManager.getInstance(project)
        val factory = ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java).configurationFactories.first()
        val selected = (manager.selectedConfiguration?.configuration as? GoExecutionConfiguration)?.takeIf { it.isBuildConfiguration() }
        val settings = manager.createConfiguration("Go Build", factory)
        val configuration = settings.configuration as GoExecutionConfiguration
        configuration.target = selected?.target ?: "./..."
        configuration.directory = selected?.directory.orEmpty()
        configuration.flags = selected?.flags.orEmpty()
        configuration.environmentText = selected?.environmentText.orEmpty()
        configuration.buildOnly = true
        ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance())
    }
}

/** Scratch instances only. Never clone or serialize an existing user/template configuration. */
internal fun researchRunConfiguration(project: Project) {
    if (!GoResearchTrace.enabled(project)) return
    val factory = ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java).configurationFactories.first()
    val dummy = GoExecutionConfiguration(project, factory, "Research dummy", false, false)
    val ids = linkedSetOf(dummy.researchEnvironmentId())
    try {
        dummy.environmentText = "GO_PROBE_DUMMY=one"
        val cloned = dummy.clone() as GoExecutionConfiguration
        ids.add(cloned.researchEnvironmentId())
        GoResearchTrace.event(project, "native.run.clone", "sameLocalId=${dummy.researchEnvironmentId() == cloned.researchEnvironmentId()} copiedEnv=${cloned.environmentText == dummy.environmentText}")
        val xml = Element("configuration")
        dummy.writeExternal(xml)
        GoResearchTrace.event(project, "native.run.serialize", "localWrite=${ProbeSettings.localProjectGet(project, "run.env.${dummy.researchEnvironmentId()}") == dummy.environmentText} xmlEnv=${xml.getAttribute("goEnvironment") != null}")
        @Suppress("UNCHECKED_CAST")
        val editor = dummy.getConfigurationEditor() as SettingsEditor<GoExecutionConfiguration>
        try {
            editor.component
            editor.resetFrom(dummy)
            editor.applyTo(cloned)
            GoResearchTrace.event(project, "native.run.editor", "resetApply=${cloned.environmentText == dummy.environmentText}")
        } finally { com.intellij.openapi.util.Disposer.dispose(editor) }
        val expected = mapOf("GO_PROBE_EMPTY" to "", "GO_PROBE_VALUE" to "one;two")
        val nativeEnv = com.intellij.execution.configuration.EnvironmentVariablesComponent(project)
        nativeEnv.setEnvs(expected)
        nativeEnv.setPassParentEnvs(false)
        GoResearchTrace.event(project, "native.env", "exact=${nativeEnv.getEnvs() == expected} passParent=${nativeEnv.isPassParentEnvs()}")
        val fragmented = object : com.intellij.execution.ui.RunConfigurationFragmentedEditor<GoExecutionConfiguration>(dummy) {
            override fun createRunFragments(): List<com.intellij.execution.ui.SettingsEditorFragment<GoExecutionConfiguration, *>> = listOf(
                com.intellij.execution.ui.SettingsEditorFragment<GoExecutionConfiguration, JBTextField>(
                    "go.research.target", "Dummy target", "Research", JBTextField(20),
                    { config, field -> field.text = config.target }, { config, field -> config.target = field.text }, { true })
            )
        }
        try {
            dummy.target = "./..."
            fragmented.component
            fragmented.resetFrom(dummy)
            cloned.target = "."
            fragmented.applyTo(cloned)
            GoResearchTrace.event(project, "native.run.fragments", "resetApply=${cloned.target == dummy.target}")
        } finally { com.intellij.openapi.util.Disposer.dispose(fragmented) }
    } catch (e: com.intellij.openapi.progress.ProcessCanceledException) { throw e }
    catch (e: Exception) { GoResearchTrace.event(project, "native.run.failure", "type=${e.javaClass.name}") }
    finally { ids.forEach { ProbeSettings.researchUnsetRunEnvironment(project, it) } }
}
