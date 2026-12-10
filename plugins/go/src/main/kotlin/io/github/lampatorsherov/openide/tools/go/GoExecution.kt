package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.ExecutionException
import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionResult
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.Executor
import com.intellij.execution.configurations.*
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.util.execution.ParametersListUtil
import javax.swing.*
import java.awt.GridLayout
import java.nio.file.Files
import java.nio.file.Path
import org.jdom.Element

class GoCommandType : ConfigurationTypeBase("OpenIDEGoCommand", "Go Tool", "Explicit Go module, workspace and tool commands", NotNullLazyValue.createValue { AllIcons.Nodes.Console }) {
    init { addFactory(GoExecutionFactory(this, false, true)) }
}
class GoBuildType : ConfigurationTypeBase("OpenIDEGoBuild", "Go Build", "Build or run a Go package", NotNullLazyValue.createValue { AllIcons.Nodes.Console }) {
    init { addFactory(GoExecutionFactory(this, false)) }
}
class GoTestType : ConfigurationTypeBase("OpenIDEGoTest", "Go Test", "Execute Go tests or benchmarks", NotNullLazyValue.createValue { AllIcons.Nodes.Console }) {
    init { addFactory(GoExecutionFactory(this, true)) }
}
private class GoExecutionFactory(type: ConfigurationType, private val test: Boolean, private val tool: Boolean = false) : ConfigurationFactory(type) {
    override fun getId() = if (tool) "OpenIDEGoCommand" else if (test) "OpenIDEGoTest" else "OpenIDEGoBuild"
    override fun createTemplateConfiguration(project: Project): RunConfiguration = GoExecutionConfiguration(project, this, if (tool) "Go Tool" else if (test) "Go Test" else "Go Build", test, tool)
    override fun getOptionsClass(): Class<out com.intellij.openapi.components.BaseState> = RunConfigurationOptions::class.java
}
private class GoExecutionConfiguration(project: Project, factory: ConfigurationFactory, name: String, private val test: Boolean, private val tool: Boolean) :
    RunConfigurationBase<RunConfigurationOptions>(project, factory, name) {
    var target = if (tool) "mod tidy" else if (test) "./..." else "."
    var directory = ""
    var flags = ""
    var arguments = ""
    var environmentText = ""
    var buildOnly = false
    override fun readExternal(element: Element) {
        super.readExternal(element)
        target = element.getAttributeValue("goTarget") ?: target
        directory = element.getAttributeValue("goDirectory").orEmpty()
        flags = element.getAttributeValue("goFlags").orEmpty()
        arguments = element.getAttributeValue("goArguments").orEmpty()
        environmentText = element.getAttributeValue("goEnvironment").orEmpty()
        buildOnly = element.getAttributeValue("goBuildOnly") == "true"
    }
    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("goTarget", target); element.setAttribute("goDirectory", directory)
        element.setAttribute("goFlags", flags); element.setAttribute("goArguments", arguments)
        element.setAttribute("goEnvironment", environmentText); element.setAttribute("goBuildOnly", buildOnly.toString())
    }
    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = object : SettingsEditor<GoExecutionConfiguration>() {
        private val target = JTextField(); private val dir = JTextField(); private val flags = JTextField(); private val args = JTextField()
        private val env = JTextArea(5, 40); private val build = JCheckBox("Build only (do not execute)")
        override fun resetEditorFrom(s: GoExecutionConfiguration) {
            target.text = s.target; dir.text = s.directory; flags.text = s.flags; args.text = s.arguments; env.text = s.environmentText; build.isSelected = s.buildOnly
        }
        override fun applyEditorTo(s: GoExecutionConfiguration) {
            s.target = target.text.trim(); s.directory = dir.text.trim(); s.flags = flags.text; s.arguments = args.text; s.environmentText = env.text; s.buildOnly = build.isSelected
        }
        override fun createEditor(): JComponent = JPanel(GridLayout(0, 1, 0, 4)).apply {
            add(JLabel(if (tool) "Command after go (e.g. mod tidy, work sync, generate ./...)" else "Package or file list (quoted arguments supported)")); add(target)
            add(JLabel("Working directory (blank: project root)")); add(dir)
            if (!tool) { add(JLabel("Go tool arguments (e.g. -tags=integration)")); add(flags)
            add(JLabel(if (test) "Test binary arguments (after -args)" else "Program arguments")); add(args) }
            add(JLabel("Environment overrides (KEY=VALUE, one per line)")); add(JScrollPane(env))
            if (!test && !tool) add(build)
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
                val go = GoToolchain.go() ?: throw ExecutionException("Go not found. Configure its path in Settings > Go.")
                val root = project.basePath ?: throw ExecutionException("No local project root")
                if (root.startsWith("//") || root.startsWith("\\\\")) throw ExecutionException("Remote execution is not implemented")
                val cwd = try { Path.of(root).resolve(directory.ifBlank { "." }).normalize() } catch (_: Exception) { throw ExecutionException("Invalid working directory") }
                if (!Files.isDirectory(cwd)) throw ExecutionException("Working directory does not exist")
                val targets = ParametersListUtil.parse(target)
                if (targets.isEmpty() || (!tool && targets.any { it.startsWith("-") })) throw ExecutionException("Enter package paths or Go files, not flags")
                val options = ProbeSettings.configuration(project)
                val buildFlags = (options["buildFlags"] as? List<*>)?.filterIsInstance<String>().orEmpty()
                val env = GoToolchain.environment(options)
                for (line in environmentText.lineSequence().filter { it.isNotBlank() }) {
                    val eq = line.indexOf('='); if (eq <= 0 || !line.substring(0, eq).matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) throw ExecutionException("Invalid environment entry")
                    env[line.substring(0, eq)] = line.substring(eq + 1)
                }
                val params = mutableListOf(go)
                if (tool) {
                    if (targets.first() !in setOf("mod", "work", "get", "generate", "vet", "list", "env", "tool", "version", "clean"))
                        throw ExecutionException("Unsupported Go Tool command")
                    params.addAll(targets)
                    val commandLine = GeneralCommandLine(params).withWorkDirectory(cwd.toString()).withEnvironment(env)
                    return ProcessHandlerFactory.getInstance().createColoredProcessHandler(commandLine).also { ProcessTerminatedListener.attach(it) }
                }
                params.add(if (test) "test" else if (buildOnly) "build" else "run")
                if (test) params.add("-json")
                params.addAll(buildFlags); params.addAll(ParametersListUtil.parse(flags)); params.addAll(targets)
                val programArgs = ParametersListUtil.parse(arguments)
                if (test && programArgs.isNotEmpty()) params.add("-args")
                if (!buildOnly || test) params.addAll(programArgs)
                val commandLine = GeneralCommandLine(params).withWorkDirectory(cwd.toString()).withEnvironment(env)
                return (if (test) GoTestProcess(commandLine) else ProcessHandlerFactory.getInstance().createColoredProcessHandler(commandLine)).also { ProcessTerminatedListener.attach(it) }
            }
        }
    }
}
