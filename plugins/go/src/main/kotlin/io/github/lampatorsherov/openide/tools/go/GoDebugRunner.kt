package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.runners.AsyncProgramRunner
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBTextField
import com.intellij.xdebugger.XDebugProcessStarter
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import org.jetbrains.concurrency.Promise
import org.jetbrains.concurrency.resolvedPromise
import javax.swing.JComboBox

internal fun GoExecutionConfiguration.supportsGoDebug(): Boolean = when (kind) {
    GoExecutionKind.TOOL -> false
    GoExecutionKind.BUILD -> !buildOnly
    GoExecutionKind.TEST -> targetKind == GoTargetKind.PACKAGE && testMode != GoTestMode.FUZZ &&
        local.testShards.isEmpty() && runCatching { goSinglePackageTarget(goParseRunArguments(target)) }.getOrDefault(false)
}

internal class GoDebugState(val config: GoExecutionConfiguration? = null, val direct: GoDebugTarget? = null) : RunProfileState {
    override fun execute(executor: Executor, runner: ProgramRunner<*>): Nothing =
        throw ExecutionException("Use the Go Debug runner")
}

class GoDebugRunner : AsyncProgramRunner<RunnerSettings>() {
    override fun getRunnerId() = "OpenIDEGoDelve"
    override fun canRun(executorId: String, profile: RunProfile) = executorId == DefaultDebugExecutor.EXECUTOR_ID &&
        (profile is GoDebugTarget || profile is GoExecutionConfiguration && profile.supportsGoDebug())

    override fun execute(environment: ExecutionEnvironment, state: RunProfileState): Promise<RunContentDescriptor?> {
        val project = environment.project
        if (state !is GoDebugState || project.isDisposed || !isLocalProject(project) || !TrustedProjects.isProjectTrusted(project))
            throw ExecutionException("Go Debug requires a trusted local project")
        val starter = object : XDebugProcessStarter() {
            override fun start(session: XDebugSession) = GoDebugProcess(session, state)
        }
        val result = XDebuggerManager.getInstance(project).newSessionBuilder(starter).environment(environment).startSession()
        return resolvedPromise(result.runContentDescriptor)
    }
}

internal enum class GoDebugMode(val title: String) {
    BINARY("Compiled binary"), PID("Local process"), REMOTE("Headless Delve via local port"), CORE("Core dump");
    override fun toString() = title
}

/** Session-only profile. No PID, paths, command arguments or tunnel endpoints in shared XML. */
internal class GoDebugTarget(val mode: GoDebugMode, val target: String, val cwd: String, val arguments: String,
                             val localRoot: String, val serverRoot: String, val coreFile: String = "") : RunProfile {
    override fun getName() = "Go Debug · $mode"
    override fun getIcon() = AllIcons.Actions.StartDebugger
    override fun getState(executor: Executor, environment: ExecutionEnvironment) =
        if (executor.id == DefaultDebugExecutor.EXECUTOR_ID) GoDebugState(direct = this) else null
}

class GoDebugTargetAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible = project != null && isLocalProject(project) && isGoProject(project) &&
            TrustedProjects.isProjectTrusted(project)
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!TrustedProjects.isProjectTrusted(project) || !isLocalProject(project)) return
        val dialog = GoDebugDialog(project)
        if (!dialog.showAndGet()) return
        val env = ExecutionEnvironmentBuilder.create(project, DefaultDebugExecutor.getDebugExecutorInstance(), dialog.target()).build()
        env.runner.execute(env)
    }
}

private class GoDebugDialog(project: Project) : DialogWrapper(project) {
    private val mode = JComboBox(GoDebugMode.entries.toTypedArray())
    private val binary = JBTextField(34)
    private val picker = executablePicker(binary, project)
    private val symbols = JBTextField(34)
    private val symbolsPicker = executablePicker(symbols, project)
    private val core = JBTextField(34)
    private val corePicker = GoBrowsePicker(core, project,
        com.intellij.openapi.fileChooser.FileChooserDescriptor(true, false, false, false, false, false)
            .withFileFilter { it.isInLocalFileSystem && !it.isDirectory }.withTitle("Choose core dump"))
    private val cwd = JBTextField(project.basePath.orEmpty())
    private val args = JBTextField()
    private val pid = JBTextField()
    private val port = JBTextField()
    private val local = JBTextField()
    private val server = JBTextField()
    private val selected get() = mode.selectedItem as GoDebugMode
    init {
        title = "Debug Go Binary or Attach"
        setOKButtonText("Debug")
        init()
    }
    override fun createCenterPanel() = GoForm().apply {
        field("Target", mode)
        val panels = listOf(
            GoForm().apply {
                field("Executable", picker, "Use a Go binary built with debug information.")
                field("Working directory", cwd)
                field("Arguments", args)
                finish()
            },
            GoForm().apply { field("Process ID", pid, "Stop detaches from the local process."); finish() },
            GoForm().apply {
                field("Local port", port, "Use a trusted 127.0.0.1 tunnel. Without --accept-multiclient, disconnect can end the remote program.")
                finish()
            },
            GoForm().apply {
                field("Executable", symbolsPicker, "Choose the matching Go binary with debug information.")
                field("Core dump", corePicker, "Open a trusted local dump for read-only inspection. The binary will not run.")
                finish()
            })
        val layout = java.awt.CardLayout()
        full(javax.swing.JPanel(layout).apply {
            panels.forEachIndexed { index, panel -> add(panel, index.toString()) }
            mode.addActionListener { layout.show(this, mode.selectedIndex.toString()) }
        })
        heading("Source mapping (optional)")
        field("Local source root", local)
        field("Build or remote root", server, "Delve substitutes the two prefixes in both directions.")
        finish()
    }
    override fun doValidate(): ValidationInfo? {
        if (local.text.isBlank() != server.text.isBlank()) return ValidationInfo("Enter both source roots", local)
        if (local.text.isNotBlank() && goAbsoluteHostPath(local.text) == null) return ValidationInfo("Enter an absolute local path", local)
        return when (selected) {
            GoDebugMode.PID -> if ((pid.text.trim().toIntOrNull() ?: 0) <= 0) ValidationInfo("Enter a positive process ID", pid) else null
            GoDebugMode.REMOTE -> if (port.text.trim().toIntOrNull() !in 1..65535) ValidationInfo("Enter a port from 1 to 65535", port) else null
            GoDebugMode.CORE -> when {
                goAbsoluteHostPath(symbols.text) == null -> ValidationInfo("Select the matching executable", symbols)
                goAbsoluteHostPath(core.text) == null -> ValidationInfo("Select a core dump", core)
                else -> null
            }
            GoDebugMode.BINARY -> when {
                goAbsoluteHostPath(binary.text) == null -> ValidationInfo("Select an absolute executable path", binary)
                goAbsoluteHostPath(cwd.text) == null -> ValidationInfo("Enter an absolute working directory", cwd)
                runCatching { goParseRunArguments(args.text) }.isFailure -> ValidationInfo("Check argument quoting", args)
                else -> null
            }
        }
    }
    fun target() = GoDebugTarget(selected, when (selected) {
        GoDebugMode.CORE -> symbols.text
        GoDebugMode.BINARY -> binary.text
        GoDebugMode.PID -> pid.text.trim()
        GoDebugMode.REMOTE -> port.text.trim()
    }, if (selected == GoDebugMode.BINARY) cwd.text else "", if (selected == GoDebugMode.BINARY) args.text else "",
        local.text, server.text, if (selected == GoDebugMode.CORE) core.text else "")
    override fun dispose() {
        goDisposeBrowsePicker(picker)
        goDisposeBrowsePicker(symbolsPicker)
        goDisposeBrowsePicker(corePicker)
        super.dispose()
    }
}
