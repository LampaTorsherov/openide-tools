package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.BeforeRunTask
import com.intellij.execution.BeforeRunTaskProvider
import com.intellij.execution.RunManager
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.execution.ui.RunContentManager
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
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
        val handler = GoNativeExecution(parent.project) { checkCanceled -> tool.preparePlan(if (inherit) frozenParent.prepareInheritedContext(tool.directory.isBlank(), checkCanceled) else null, checkCanceled) }
        var success = false
        val run = Runnable {
            handler.startNotify()
            try {
                // Process wait is cancellable even if a child never produces output.
                while (!handler.waitFor(100)) ProgressManager.checkCanceled()
                ProgressManager.checkCanceled()
                success = handler.exitCode == 0
            } finally {
                if (!handler.isProcessTerminated) handler.destroyProcess()
            }
        }
        val app = ApplicationManager.getApplication()
        var completed = false
        val modal = Runnable {
            if (parent.project.isDisposed) return@Runnable
            val console = TextConsoleBuilderFactory.getInstance().createBuilder(parent.project).console
            console.attachToProcess(handler)
            val descriptor = RunContentDescriptor(console, handler, console.component, "Go Command Before Launch")
            RunContentManager.getInstance(parent.project).showRunContent(env.executor, descriptor)
            completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(run, "Go Command Before Launch", true, parent.project)
        }
        if (app.isDispatchThread) modal.run() else app.invokeAndWait(modal)
        if (completed && !success && !parent.project.isDisposed) {
            NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                .createNotification("Go Command before launch failed. See its Run console for output.", NotificationType.ERROR).notify(parent.project)
        }
        ProgressManager.checkCanceled()
        return completed && success && !parent.project.isDisposed && com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(parent.project)
    }
}
