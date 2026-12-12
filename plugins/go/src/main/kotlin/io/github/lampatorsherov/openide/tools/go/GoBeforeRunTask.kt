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
import org.jdom.Element
import javax.swing.JComboBox
import javax.swing.JComponent

private val GO_BEFORE_RUN_KEY = Key.create<GoBeforeRunTask>("OpenIDEGoCommandBeforeRun")
class GoBeforeRunTask : BeforeRunTask<GoBeforeRunTask>(GO_BEFORE_RUN_KEY) {
    var toolId = ""
    var inheritParent = false
    override fun equals(other: Any?) = super.equals(other) && other is GoBeforeRunTask && toolId == other.toolId && inheritParent == other.inheritParent
    override fun hashCode() = 31 * (31 * super.hashCode() + toolId.hashCode()) + inheritParent.hashCode()
    override fun readExternal(element: Element) {
        super.readExternal(element)
        toolId = validGoRunLocalId(element.getAttributeValue("goToolId")).orEmpty()
        inheritParent = element.getAttributeValue("goInheritParent") == "true"
    }
    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("goToolId", toolId)
        element.setAttribute("goInheritParent", inheritParent.toString())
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
    override fun configureTask(runConfiguration: RunConfiguration, task: GoBeforeRunTask): Boolean {
        val candidates = tools(runConfiguration.project, runConfiguration)
        if (candidates.isEmpty()) {
            com.intellij.openapi.ui.Messages.showInfoMessage(runConfiguration.project, "Create a Go Tool run configuration first.", "Go Command Before Launch")
            return false
        }
        val chooser = JComboBox(candidates.map { it.name }.toTypedArray())
        chooser.selectedIndex = candidates.indexOfFirst { it.localId == task.toolId }.coerceAtLeast(0)
        val inherit = JBCheckBox("Use parent compile SDK and environment; inherit cwd if Tool cwd is empty", task.inheritParent)
        val dialog = object : DialogWrapper(runConfiguration.project) {
            init { title = "Go Command Before Launch"; init() }
            override fun createCenterPanel(): JComponent = GoForm().apply {
                field("Go Tool configuration", chooser); full(inherit); finish()
            }
        }
        if (!dialog.showAndGet()) return false
        task.toolId = candidates[chooser.selectedIndex].localId
        task.inheritParent = inherit.isSelected
        return true
    }
    override fun canExecuteTask(configuration: RunConfiguration, task: GoBeforeRunTask): Boolean =
        tools(configuration.project, configuration).singleOrNull { it.localId == task.toolId }
            ?.let { runCatching { it.validateFields() }.isSuccess } == true
    override fun executeTask(context: DataContext, configuration: RunConfiguration, env: ExecutionEnvironment, task: GoBeforeRunTask): Boolean {
        ProgressManager.checkCanceled()
        val parent = configuration as? GoExecutionConfiguration ?: return false
        val tool = tools(parent.project, parent).singleOrNull { it.localId == task.toolId }?.clone() as? GoExecutionConfiguration ?: return false
        val frozenParent = parent.clone() as GoExecutionConfiguration
        val inherit = task.inheritParent
        val handler = GoNativeExecution(parent.project) { checkCanceled -> tool.preparePlan(if (inherit) frozenParent.preparePlan(checkCanceled = checkCanceled) else null, checkCanceled) }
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
