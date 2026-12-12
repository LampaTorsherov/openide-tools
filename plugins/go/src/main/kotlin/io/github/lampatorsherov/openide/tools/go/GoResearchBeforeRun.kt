package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.BeforeRunTask
import com.intellij.execution.BeforeRunTaskProvider
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.util.Key

/** Explicitly selected, inert before-run task for a named disposable configuration only. */
class GoResearchBeforeRunProvider : BeforeRunTaskProvider<GoResearchBeforeRunProvider.Task>() {
    class Task : BeforeRunTask<Task>(ID)
    companion object {
        private val ID = Key.create<Task>("GoTools.Research.BeforeRun")
        private fun eligible(config: RunConfiguration) = GoResearchTrace.enabled(config.project) &&
            config.name == "Research Probe" && config.type.id == "OpenIDEGoBuild"
    }
    override fun getId() = ID
    override fun getName() = "Research Probe: record before-run callback"
    override fun createTask(runConfiguration: RunConfiguration): Task? = if (eligible(runConfiguration)) Task() else null
    override fun executeTask(context: DataContext, configuration: RunConfiguration, environment: ExecutionEnvironment, task: Task): Boolean {
        if (eligible(configuration)) GoResearchTrace.event(configuration.project, "native.beforeRun.execute", "enabled=${task.isEnabled}")
        return true
    }
}
