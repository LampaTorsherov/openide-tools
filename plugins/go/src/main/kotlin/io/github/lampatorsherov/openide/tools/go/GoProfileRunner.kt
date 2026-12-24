package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.Executor
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.runners.AsyncProgramRunner
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.executeState
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowId
import org.jetbrains.concurrency.Promise
import org.jetbrains.concurrency.resolvedPromise
import javax.swing.Icon

internal const val GO_PROFILE_ID = "OpenIDEGoProfile"

internal const val GO_TRACE_ID = "OpenIDEGoTrace"

internal fun GoExecutionConfiguration.supportsGoProfile() = supportsGoCapture(applicationProfileFlag)
internal fun GoExecutionConfiguration.supportsGoTrace() = supportsGoCapture(applicationTraceFlag)

private fun GoExecutionConfiguration.supportsGoCapture(flag: String): Boolean {
    when (kind) {
        GoExecutionKind.TOOL -> return false
        GoExecutionKind.BUILD -> if (buildOnly || !GoApplicationProfile.valid(flag)) return false
        GoExecutionKind.TEST -> if (testMode == GoTestMode.FUZZ || local.testShards.isNotEmpty()) return false
    }
    return when (targetKind) {
        GoTargetKind.PACKAGE -> runCatching { goSinglePackageTarget(goParseRunArguments(target)) }.getOrDefault(false)
        GoTargetKind.FILES -> target.isNotBlank()
        GoTargetKind.DIRECTORY -> false
    }
}

open class GoProfileExecutor : Executor() {
    override fun getId() = GO_PROFILE_ID
    override fun getContextActionId() = "OpenIDETools.GoProfileContext"
    override fun getToolWindowId() = ToolWindowId.RUN
    override fun getToolWindowIcon(): Icon = AllIcons.Toolwindows.ToolWindowRun
    override fun getIcon(): Icon = AllIcons.Actions.Profile
    override fun getDisabledIcon(): Icon? = null
    override fun getHelpId(): String? = null
    override fun getActionName() = "Profile Go"
    override fun getDescription() = "Collect pprof from a test, benchmark or application with an output flag"
    override fun getStartActionText() = actionName
    override fun getStartActionText(configurationName: String) = "Profile '$configurationName' with Go"
    override fun isApplicable(project: Project) = isLocalProject(project) && isDedicatedGoProject(project)
}

class GoTraceExecutor : GoProfileExecutor() {
    override fun getId() = GO_TRACE_ID
    override fun getContextActionId() = "OpenIDETools.GoTraceContext"
    override fun getIcon(): Icon = AllIcons.Actions.ShowAsTree
    override fun getActionName() = "Trace Go"
    override fun getDescription() = "Collect a Go execution trace from a test, benchmark or application"
    override fun getStartActionText(configurationName: String) = "Trace '$configurationName' with Go"
}

class GoProfileRunner : AsyncProgramRunner<RunnerSettings>() {
    override fun getRunnerId() = "OpenIDEGoProfileRunner"
    override fun canRun(executorId: String, profile: RunProfile) = profile is GoExecutionConfiguration && when (executorId) {
        GO_PROFILE_ID -> profile.supportsGoProfile()
        GO_TRACE_ID -> profile.supportsGoTrace()
        else -> false
    }

    override fun execute(environment: ExecutionEnvironment, state: RunProfileState): Promise<RunContentDescriptor?> =
        resolvedPromise(executeState(state, environment, this))
}
