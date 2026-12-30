package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.BeforeRunTask
import com.intellij.execution.BeforeRunTaskProvider
import com.intellij.execution.RunManager
import com.intellij.execution.ExecutionException
import com.intellij.execution.ExecutionListener
import com.intellij.execution.ExecutionManager
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.openapi.progress.ProcessCanceledException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.ui.components.JBCheckBox
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.ui.components.JBLabel
import org.jetbrains.concurrency.AsyncPromise
import org.jetbrains.concurrency.Promise
import javax.swing.JComboBox
import javax.swing.JComponent

private val GO_BEFORE_RUN_KEY = Key.create<GoBeforeRunTask>("OpenIDEGoCommandBeforeRun")
class GoBeforeRunTask : BeforeRunTask<GoBeforeRunTask>(GO_BEFORE_RUN_KEY), PersistentStateComponent<GoBeforeRunTask.Data> {
    class Data {
        @field:Attribute("goToolId") var toolId: String = ""
        @field:Attribute("goInheritParent") var inheritParent: Boolean = false
        @field:Attribute("enabled") var enabled: Boolean? = null
    }

    var toolId = ""
    var inheritParent = false
    override fun equals(other: Any?) = super.equals(other) && other is GoBeforeRunTask && toolId == other.toolId && inheritParent == other.inheritParent
    override fun hashCode() = 31 * (31 * super.hashCode() + toolId.hashCode()) + inheritParent.hashCode()

    // A snapshot, never a shared mutable bean between RunManager clones.
    override fun getState() = Data().also { data ->
        data.toolId = validGoRunLocalId(toolId).orEmpty()
        data.inheritParent = inheritParent
        data.enabled = isEnabled
    }

    override fun loadState(state: Data) {
        toolId = validGoRunLocalId(state.toolId).orEmpty()
        inheritParent = state.inheritParent
        state.enabled?.let { isEnabled = it }
    }
}

/** An ordinary opt-in native task. The referenced Go Tool holds its own local
 * intent, so task XML does not duplicate its commands, paths or environment. */
class GoBeforeRunTaskProvider : BeforeRunTaskProvider<GoBeforeRunTask>() {
    override fun getId() = GO_BEFORE_RUN_KEY
    override fun getName() = "Go Command"
    override fun isConfigurable() = true
    override fun createTask(runConfiguration: RunConfiguration): GoBeforeRunTask? =
        if (runConfiguration is GoExecutionConfiguration) GoBeforeRunTask() else null
    private fun tools(project: Project, parent: RunConfiguration) = RunManager.getInstance(project).allSettings
        .mapNotNull { it.configuration as? GoExecutionConfiguration }
        .filter { it.kind == GoExecutionKind.TOOL && it !== parent && it.localId != (parent as? GoExecutionConfiguration)?.localId }
    override fun configureTask(context: DataContext, configuration: RunConfiguration, task: GoBeforeRunTask): Promise<Boolean> {
        val result = AsyncPromise<Boolean>()
        val project = configuration.project
        ApplicationManager.getApplication().invokeLater(Runnable {
            if (result.isDone) return@Runnable
            try {
                result.setResult(!project.isDisposed && edit(configuration, task, result))
            } catch (_: com.intellij.openapi.progress.ProcessCanceledException) {
                result.setResult(false)
            } catch (e: Exception) {
                result.setError(e)
            }
        }, ModalityState.current())
        return result
    }

    private fun edit(parent: RunConfiguration, task: GoBeforeRunTask, result: AsyncPromise<Boolean>): Boolean {
        val project = parent.project
        val candidates = tools(project, parent)
        if (candidates.isEmpty()) {
            com.intellij.openapi.ui.Messages.showInfoMessage(project, "Create a Go Tool run configuration first.", "Go Command Before Launch")
            return false
        }
        // Capture the IDs displayed in this dialog, independent of later RunManager changes.
        val ids = candidates.map { it.localId }
        val chooser = JComboBox(candidates.map { it.name }.toTypedArray())
        val initial = goBeforeRunSelection(ids, task.toolId)
        chooser.selectedIndex = initial
        val inherit = JBCheckBox("Inherit compile context", task.inheritParent)
        val dialog = object : DialogWrapper(project) {
            init {
                title = "Go Command Before Launch"
                init()
                setOKActionEnabled(initial >= 0)
                chooser.addActionListener { setOKActionEnabled(chooser.selectedIndex >= 0) }
            }
            override fun createCenterPanel(): JComponent = GoForm().apply {
                if (initial < 0 && task.toolId.isNotBlank()) full(GoComment("The saved Go Tool is missing or ambiguous. Select a replacement."))
                field("Go Tool configuration", chooser)
                full(inherit)
                full(GoComment("Use the parent compile SDK and environment. Inherit its working directory if the Go Tool directory is empty."))
                finish()
            }
        }
        if (!dialog.showAndGet() || project.isDisposed || result.isDone) return false
        val selected = validGoRunLocalId(ids.getOrNull(chooser.selectedIndex)) ?: return false
        if (goBeforeRunSelection(tools(project, parent).map { it.localId }, selected) < 0) {
            com.intellij.openapi.ui.Messages.showErrorDialog(project, "The selected Go Tool is missing or ambiguous. Reopen the list.", "Go Command Before Launch")
            return false
        }
        task.toolId = selected
        task.inheritParent = inherit.isSelected
        return true
    }
    override fun canExecuteTask(configuration: RunConfiguration, task: GoBeforeRunTask): Boolean =
        tools(configuration.project, configuration).singleOrNull { it.localId == task.toolId }
            ?.let { runCatching { it.validateFields() }.isSuccess } == true
    override fun executeTask(context: DataContext, configuration: RunConfiguration, env: ExecutionEnvironment, task: GoBeforeRunTask): Boolean {
        ProgressManager.checkCanceled()
        // Some native dispatch paths still invoke disabled tasks. Skipping is
        // success (continue to the next task), never a canceled parent run.
        if (!task.isEnabled) return true
        val parent = configuration as? GoExecutionConfiguration ?: return false
        val tool = tools(parent.project, parent).singleOrNull { it.localId == task.toolId }?.clone() as? GoExecutionConfiguration ?: return false
        val frozenParent = parent.clone() as GoExecutionConfiguration
        val inherit = task.inheritParent
        val project = parent.project
        val profile = GoOneShotToolProfile(project, "Go Command Before Launch") { checkCanceled ->
            tool.preparePlan(if (inherit) frozenParent.prepareInheritedContext(tool.directory.isBlank(), checkCanceled) else null, checkCanceled = checkCanceled)
        }
        val app = ApplicationManager.getApplication()
        // ExecutionManager invokes providers on a pooled thread. Never wait for
        // a child run on EDT, where its native console must be constructed.
        check(!app.isDispatchThread)
        val executor = DefaultRunExecutor.getRunExecutorInstance()
        val child = ExecutionEnvironmentBuilder.createOrNull(project, executor, profile)?.build()
            ?: run {
                NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                    .createNotification("No native Run executor is available for Go Command before launch.", NotificationType.ERROR).notify(project)
                return false
            }
        return executeChild(project, profile) { GoBeforeLaunchStart(child).awaitStart() }
    }

    internal fun executeChild(project: Project, profile: GoOneShotToolProfile, start: () -> ProcessHandler?): Boolean {
        val app = ApplicationManager.getApplication()
        var success = false
        try {
            val handler = start() ?: return false
            // Show our cancellable preparation progress only after the native
            // runner has started. Its startup may itself require the EDT.
            var completed = false
            app.invokeAndWait(Runnable {
                if (project.isDisposed) return@Runnable
                completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable wait@{
                    while (!handler.waitFor(100)) {
                        ProgressManager.checkCanceled()
                        if (project.isDisposed) return@wait
                    }
                    ProgressManager.checkCanceled()
                }, profile.getName(), true, project)
            }, ModalityState.defaultModalityState())
            ProgressManager.checkCanceled()
            success = completed && handler.exitCode == 0 && !project.isDisposed &&
                com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)
            if (completed && !success && !project.isDisposed) {
                NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                    .createNotification("Go Command before launch failed. See its Run console for output.", NotificationType.ERROR).notify(project)
            }
            return success
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        } catch (_: ProcessCanceledException) {
            return false
        } finally {
            if (!success) profile.cancel() else profile.release()
        }
    }
}

/** One child, one decision. Release the subscription before showing progress,
 * including when the runner throws or the project closes during startup. */
internal class GoBeforeLaunchStart(private val child: ExecutionEnvironment) : ExecutionListener {
    val lifetime = Disposer.newDisposable("Go Command startup")
    private val decision = GoStartDecision<ProcessHandler>()

    override fun processNotStarted(executorId: String, env: ExecutionEnvironment) {
        if (env === child) decision.finish(null)
    }
    override fun processStarted(executorId: String, env: ExecutionEnvironment, processHandler: ProcessHandler) {
        if (env === child) decision.finish(processHandler)
    }

    fun awaitStart(dispatch: (ExecutionEnvironment) -> Unit = { it.runner.execute(it) },
                   checkCanceled: () -> Unit = { ProgressManager.checkCanceled() }): ProcessHandler? {
        val project = child.project
        try {
            project.messageBus.connect(lifetime).subscribe(ExecutionManager.EXECUTION_TOPIC, this)
            ApplicationManager.getApplication().invokeAndWait(Runnable {
                if (project.isDisposed) { decision.finish(null); return@Runnable }
                try { dispatch(child) }
                catch (_: ExecutionException) { decision.finish(null) }
            }, ModalityState.defaultModalityState())
            return decision.await(checkCanceled) { project.isDisposed }
        } finally {
            Disposer.dispose(lifetime)
        }
    }
}

/** A transient one-shot profile, not a RunConfiguration. ExecutionManager owns
 * the console, descriptor ID and process events; no nested Before Launch tasks
 * or persisted RunManager settings are involved. A stale console cannot rerun
 * a frozen preparation context. */
internal class GoOneShotToolProfile(private val project: Project, private val title: String, prepare: (() -> Unit) -> GoNativeInvocationPlan) : RunProfile {
    private val preparation = AtomicReference<((() -> Unit) -> GoNativeInvocationPlan)?>(prepare)
    private val canceled = AtomicBoolean()
    private val claimed = AtomicBoolean()
    private val handler = AtomicReference<GoNativeExecution?>()
    override fun getName() = title
    override fun getIcon() = GoIcons.TOOL
    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? {
        if (executor.id != "Run" || canceled.get() || !claimed.compareAndSet(false, true)) return null
        return object : CommandLineState(environment) {
            override fun execute(executor: Executor, runner: ProgramRunner<*>): com.intellij.execution.ExecutionResult {
                val result = super.execute(executor, runner)
                val process = result.processHandler as? GoNativeExecution
                if (process != null) (result.executionConsole as? com.intellij.execution.ui.ConsoleView)?.addMessageFilter(process.consoleFilter)
                return result
            }
            override fun startProcess(): ProcessHandler {
                if (canceled.get() || project.isDisposed || !com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project))
                    throw ExecutionException("Go Command preparation canceled or project not trusted")
                val process = GoNativeExecution(project) { checkCanceled ->
                    if (canceled.get()) throw java.util.concurrent.CancellationException("Go preparation canceled")
                    val plan = preparation.getAndSet(null) ?: throw java.util.concurrent.CancellationException("Go preparation no longer available")
                    plan(checkCanceled)
                }
                handler.set(process)
                if (canceled.get()) process.destroyProcess()
                ProcessTerminatedListener.attach(process)
                return process
            }
        }
    }
    fun release() { preparation.set(null); handler.set(null) }
    fun cancel() {
        canceled.set(true)
        preparation.set(null)
        handler.getAndSet(null)?.takeUnless { it.isProcessTerminated }?.destroyProcess()
    }
}
