package io.github.lampatorsherov.openide.tools.go

import com.intellij.coverage.CoverageExecutor
import com.intellij.execution.ExecutorRegistry
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.runners.AsyncProgramRunner
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.executeState
import com.intellij.execution.ui.RunContentDescriptor
import org.jetbrains.concurrency.Promise
import org.jetbrains.concurrency.resolvedPromise

internal fun goCoverageExecutor() = ExecutorRegistry.getInstance().getExecutorById(CoverageExecutor.EXECUTOR_ID)

internal fun GoExecutionConfiguration.supportsGoCoverage() =
    kind == GoExecutionKind.TEST || kind == GoExecutionKind.BUILD && !buildOnly

/** Use the platform executor and execution UI. Each state owns its own coverage run. */
class GoCoverageRunner : AsyncProgramRunner<RunnerSettings>() {
    override fun getRunnerId() = "OpenIDEGoCoverage"
    override fun canRun(executorId: String, profile: RunProfile) = executorId == CoverageExecutor.EXECUTOR_ID &&
        profile is GoExecutionConfiguration && profile.supportsGoCoverage()

    override fun execute(environment: ExecutionEnvironment, state: RunProfileState): Promise<RunContentDescriptor?> =
        resolvedPromise(executeState(state, environment, this))
}
