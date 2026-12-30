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
    GoExecutionKind.TEST ->
        (testMode != GoTestMode.FUZZ || runCatching { goDebugCorpusPattern(pattern) }.isSuccess) &&
        local.testShards.isEmpty() && runCatching {
            val values = goParseRunArguments(target)
            when (targetKind) {
                GoTargetKind.PACKAGE -> goSinglePackageTarget(values)
                GoTargetKind.FILES -> values.isNotEmpty() && values.distinct().size == values.size &&
                    values.all { !it.startsWith('-') && it.endsWith("_test.go") }
                GoTargetKind.DIRECTORY -> false
            }
        }.getOrDefault(false)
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
                             val mappings: List<GoSourceMapping>, val stopOnEntry: Boolean, val coreFile: String = "",
                             val processStart: java.time.Instant? = null) : RunProfile {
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

private data class GoProcessChoice(val id: Long, val name: String, val started: java.time.Instant?) {
    override fun toString() = "$id · $name"
}

private class GoDebugDialog(private val goProject: Project) : DialogWrapper(goProject) {
    private val mode = JComboBox(GoDebugMode.entries.toTypedArray())
    private val binary = JBTextField(34)
    private val picker = executablePicker(binary, goProject)
    private val symbols = JBTextField(34)
    private val symbolsPicker = executablePicker(symbols, goProject)
    private val core = JBTextField(34)
    private val corePicker = GoBrowsePicker(core, goProject,
        com.intellij.openapi.fileChooser.FileChooserDescriptor(true, false, false, false, false, false)
            .withFileFilter { it.isInLocalFileSystem && !it.isDirectory }.withTitle("Choose core dump"))
    private val cwd = JBTextField(goProject.basePath.orEmpty())
    private val args = JBTextField()
    private val pid = JBTextField()
    private var chosen: GoProcessChoice? = null
    private val choose = javax.swing.JButton("Choose…").apply { addActionListener { chooseProcess() } }
    private val port = JBTextField()
    private val stopOnEntry = com.intellij.ui.components.JBCheckBox("Stop on entry", GoDebugOptions.read(GoSettings::get).stopOnEntry)
    private val mappings = javax.swing.table.DefaultTableModel(arrayOf("Local source root", "Build or remote prefix"), 0)
    private val table = com.intellij.ui.table.JBTable(mappings).apply {
        putClientProperty("terminateEditOnFocusLost", true)
        preferredScrollableViewportSize = com.intellij.util.ui.JBUI.size(490, 82)
        accessibleContext.accessibleName = "Source mappings"
    }
    private fun sourceMappings(): List<GoSourceMapping> {
        fun cell(row: Int, column: Int): String {
            val view = table.convertColumnIndexToView(column)
            return if (table.editingRow == row && table.editingColumn == view) table.cellEditor.cellEditorValue.toString()
                else mappings.getValueAt(row, column).toString()
        }
        return goSourceMappings(List(mappings.rowCount) { row -> GoSourceMapping(cell(row, 0), cell(row, 1)) })
    }
    private fun chooseProcess() {
        if (goProject.isDisposed || !TrustedProjects.isProjectTrusted(goProject)) return
        val original = pid.text
        choose.isEnabled = false
        com.intellij.openapi.application.ApplicationManager.getApplication().executeOnPooledThread {
            val rows = runCatching {
                ProcessHandle.allProcesses().use { processes ->
                    processes.limit(4096).filter { it.pid() != ProcessHandle.current().pid() && it.pid() in 1..Int.MAX_VALUE.toLong() }
                        .map { process ->
                            val info = process.info()
                            val name = info.command().orElse("").substringAfterLast('/').substringAfterLast('\\')
                            GoProcessChoice(process.pid(), goDisplayText(name).take(100), info.startInstant().orElse(null))
                        }.toList().sortedBy { it.id }
                }
            }.getOrDefault(emptyList())
            javax.swing.SwingUtilities.invokeLater {
                choose.isEnabled = true
                if (!choose.isShowing || goProject.isDisposed || pid.text != original ||
                    !TrustedProjects.isProjectTrusted(goProject)) return@invokeLater
                if (rows.isEmpty()) {
                    choose.toolTipText = "Process list unavailable. Enter the PID manually."
                    return@invokeLater
                }
                com.intellij.openapi.ui.popup.JBPopupFactory.getInstance().createPopupChooserBuilder(rows)
                    .setTitle("Local processes").setNamerForFiltering { it.toString() }
                    .setItemChosenCallback {
                        chosen = it
                        pid.text = it.id.toString()
                    }.createPopup().showUnderneathOf(choose)
            }
        }
    }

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
            GoForm().apply {
                field("Process ID", GoValueAction(pid, choose, com.intellij.util.ui.JBUI::scale),
                    "Choose a local Go process or enter its PID. Stop detaches and leaves it running.")
                finish()
            },
            GoForm().apply {
                field("Local port", port, "Connect to an existing headless session via a trusted 127.0.0.1 tunnel.")
                full(GoComment("Stop can end a server-launched program. With --accept-multiclient the target keeps its running or paused state."))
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
            mode.addActionListener {
                layout.show(this, mode.selectedIndex.toString())
                stopOnEntry.isEnabled = selected != GoDebugMode.CORE
                setOKButtonText(if (selected == GoDebugMode.PID || selected == GoDebugMode.REMOTE) "Attach"
                    else if (selected == GoDebugMode.CORE) "Inspect" else "Debug")
            }
        })
        full(stopOnEntry)
        heading("Source mappings (optional)")
        full(GoComment("Put the most specific paths first. Delve maps both ways. Core dumps always open paused."))
        full(com.intellij.ui.components.JBScrollPane(table))
        full(GoActionPanel().apply {
            add(javax.swing.JButton("Add mapping").apply {
                addActionListener {
                    if (mappings.rowCount < 16 && table.cellEditor?.stopCellEditing() != false) {
                        mappings.addRow(arrayOf("", ""))
                        val row = mappings.rowCount - 1
                        table.changeSelection(row, 0, false, false)
                        table.editCellAt(row, 0)
                        table.editorComponent?.requestFocusInWindow()
                    }
                }
            })
            add(javax.swing.JButton("Remove selected").apply {
                addActionListener {
                    table.cellEditor?.cancelCellEditing()
                    table.selectedRows.reversed().forEach(mappings::removeRow)
                }
            })
        })
        finish()
    }
    override fun doOKAction() {
        if (table.cellEditor?.stopCellEditing() != false) super.doOKAction()
    }
    override fun doValidate(): ValidationInfo? {
        try { sourceMappings() }
        catch (e: IllegalArgumentException) { return ValidationInfo(e.message.orEmpty(), table) }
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
        sourceMappings(), stopOnEntry.isSelected, if (selected == GoDebugMode.CORE) core.text else "",
        chosen?.takeIf { selected == GoDebugMode.PID && pid.text.trim() == it.id.toString() }?.started)
    override fun dispose() {
        goDisposeBrowsePicker(picker)
        goDisposeBrowsePicker(symbolsPicker)
        goDisposeBrowsePicker(corePicker)
        super.dispose()
    }
}
