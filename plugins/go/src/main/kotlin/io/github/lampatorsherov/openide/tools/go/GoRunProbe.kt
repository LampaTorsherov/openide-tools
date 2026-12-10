package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.ExecutionException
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
import javax.swing.JComponent
import javax.swing.JLabel

/** Tests native Run Manager and console without running project sources. */
class GoRunProbeType : ConfigurationTypeBase("OpenIDEGoRunProbe", "Go Probe", "Temporary Go toolchain run probe",
    NotNullLazyValue.createValue { AllIcons.Nodes.Console }) {
    init { addFactory(GoRunProbeFactory(this)) }
}
private class GoRunProbeFactory(type: ConfigurationType) : ConfigurationFactory(type) {
    override fun getId() = "OpenIDEGoRunProbe"
    override fun createTemplateConfiguration(project: Project): RunConfiguration = GoRunProbeConfiguration(project, this, "Go Probe")
    override fun getOptionsClass(): Class<out com.intellij.openapi.components.BaseState> = RunConfigurationOptions::class.java
}
private class GoRunProbeConfiguration(project: Project, factory: ConfigurationFactory, name: String) :
    RunConfigurationBase<RunConfigurationOptions>(project, factory, name) {
    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = object : SettingsEditor<GoRunProbeConfiguration>() {
        override fun resetEditorFrom(s: GoRunProbeConfiguration) = Unit
        override fun applyEditorTo(s: GoRunProbeConfiguration) = Unit
        override fun createEditor(): JComponent = JLabel("Runs go version only. Executable uses the Go Tools Probe setting or PATH.")
    }
    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState = object : CommandLineState(environment) {
        override fun startProcess(): ProcessHandler {
            if (!TrustedProjects.isProjectTrusted(project)) throw ExecutionException("Trust the project first")
            val executable = ProbeSettings.get("go").ifBlank { "go" }
            val commandLine = GeneralCommandLine(executable, "version")
            val handler = ProcessHandlerFactory.getInstance().createColoredProcessHandler(commandLine)
            ProcessTerminatedListener.attach(handler)
            return handler
        }
    }
}
