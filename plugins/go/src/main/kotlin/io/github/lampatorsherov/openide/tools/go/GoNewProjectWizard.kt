package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.util.projectWizard.WizardContext
import com.intellij.ide.wizard.AbstractNewProjectWizardStep
import com.intellij.ide.wizard.NewProjectWizardBaseData.Companion.baseData
import com.intellij.ide.wizard.NewProjectWizardStep
import com.intellij.ide.wizard.language.LanguageGeneratorNewProjectWizard
import com.intellij.ide.wizard.setupProjectFromBuilder
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.bindSelected
import java.nio.file.Path

/** Single-screen language wizard. The platform supplies Name, Location and Git. */
@Suppress("UnstableApiUsage", "INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
class GoNewProjectWizard : LanguageGeneratorNewProjectWizard {
    override val name = "Go"
    override val icon = GoIcons.MODULE
    override val ordinal = 100
    override fun isEnabled(context: WizardContext) = context.isCreatingNewProject
    override fun createStep(parent: NewProjectWizardStep): NewProjectWizardStep = Step(parent)

    private class Step(parent: NewProjectWizardStep) : AbstractNewProjectWizardStep(parent) {
        private val base = requireNotNull(parent.baseData)
        private val executable = JBTextField(32).apply { emptyText.text = "Inherit default Go executable" }
        private val modulePath = JBTextField(32).apply { emptyText.text = "Project name" }
        private val sample = propertyGraph.property(true)

        override fun setupUI(builder: Panel) {
            builder.row("Go executable:") {
                cell(executablePicker(executable, context.project)).align(AlignX.FILL)
                    .comment("Select an installed Go executable, or inherit the application default.")
                    .validationOnApply {
                        if (GoToolchain.goRootForSelection(executable.text.trim().ifBlank { ProbeSettings.goSelection() }) == null)
                            error("Select an installed Go executable with a valid GOROOT.") else null
                    }
            }
            builder.row("Module path:") {
                cell(modulePath).align(AlignX.FILL)
                    .validationOnApply {
                        if (goNewModulePath(modulePath.text, base.name) == null)
                            error("Enter a valid Go module path (for example example.org/myapp).") else null
                    }
            }
            builder.row { checkBox("Add sample code").bindSelected(sample) }
        }

        override fun setupProject(project: Project) {
            GoResearchTrace.event(project, "wizard.setup.enter")
            val path = goNewModulePath(modulePath.text, base.name)
                ?: throw ConfigurationException("Invalid Go module path.")
            val selection = executable.text.trim()
            var home: Path? = null
            var version: String? = null
            val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                home = discoverSelectedGoSdkHome(selection.ifBlank { ProbeSettings.goSelection() })
                version = home?.let { SdkType.findInstance(GoSdkType::class.java).getVersionString(it.toString()) }
            }, "Detect Go SDK", true, project)
            if (!completed) throw com.intellij.openapi.progress.ProcessCanceledException()
            val root = home ?: throw ConfigurationException("Cannot resolve installed Go SDK.")
            val sdkVersion = version ?: throw ConfigurationException("Cannot determine Go SDK version.")
            val manifest = goNewModuleManifest(path, sdkVersion)
                ?: throw ConfigurationException("Unsupported Go SDK version for module creation.")
            val dir = Path.of(base.path).resolve(base.name)
            val module = GoModuleBuilder().apply {
                name = base.name
                contentEntryPath = dir.toString()
                moduleFilePath = dir.resolve(".idea").resolve("go-tools.iml").toString()
                prepare(selection, root, sdkVersion, manifest, sample.get())
            }
            checkNotNull(setupProjectFromBuilder(project, module)) { "Go module creation failed" }
            GoResearchTrace.event(project, "wizard.setup.exit")
        }
    }
}
