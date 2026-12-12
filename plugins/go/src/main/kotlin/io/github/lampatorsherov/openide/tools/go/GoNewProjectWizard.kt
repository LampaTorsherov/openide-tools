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
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import java.nio.file.Path
import javax.swing.JComboBox
import javax.swing.JTabbedPane

/** Native Name, Location and Git; one language entry, three project kinds. */
@Suppress("UnstableApiUsage", "INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
class GoNewProjectWizard : LanguageGeneratorNewProjectWizard {
    override val name = "Go"
    override val icon = GoIcons.PROJECT
    override val ordinal = 100
    override fun isEnabled(context: WizardContext) = context.isCreatingNewProject
    override fun createStep(parent: NewProjectWizardStep): NewProjectWizardStep = Step(parent)

    private class Step(parent: NewProjectWizardStep) : AbstractNewProjectWizardStep(parent) {
        private val base = requireNotNull(parent.baseData)
        private val fields = GoProjectDraftFields(context.project)
        private val kind = JComboBox(GoProjectKind.entries.toTypedArray())
        private val modulePath = JBTextField(32).apply { emptyText.text = "Project name" }
        private val directive = JBTextField(20).apply { emptyText.text = "From selected SDK" }
        private val members = JBTextArea(3, 32)
        private val sample = JBCheckBox("Add sample main.go", true)
        private fun selectedKind() = kind.selectedItem as GoProjectKind
        init {
            fields.reset(GoProjectCoreDraft("", true, GoConfigurationLayer(), GoConfigurationLayer(), ""))
            fun update() {
                modulePath.isEnabled = selectedKind() == GoProjectKind.MODULE
                sample.isEnabled = modulePath.isEnabled
                directive.isEnabled = selectedKind() != GoProjectKind.EMPTY
                members.isEnabled = selectedKind() == GoProjectKind.WORKSPACE
            }
            kind.addActionListener { update() }; update()
        }
        override fun setupUI(builder: Panel) {
            builder.row("Project type:") { cell(kind).align(AlignX.FILL) }
            builder.row("Module path:") { cell(modulePath).align(AlignX.FILL).validationOnApply {
                if (selectedKind() == GoProjectKind.MODULE && goNewModulePath(modulePath.text, base.name) == null)
                    error("Enter a valid Go module path") else null
            } }
            builder.row("Go directive:") { cell(directive).validationOnApply {
                if (selectedKind() != GoProjectKind.EMPTY && directive.text.isNotBlank() && !goDirectiveValid(directive.text.trim(), selectedKind()))
                    error("Invalid Go directive for this project type") else null
            } }
            builder.row("Workspace members:") { cell(JBScrollPane(members)).align(AlignX.FILL).comment("Optional existing module directories, one absolute path per line.") }
            builder.row { cell(sample) }
            builder.row("Go SDK:") { cell(fields.sdk).align(AlignX.FILL) }
            builder.row("Toolchain policy:") { cell(fields.toolchain).align(AlignX.FILL).comment(GO_TOOLCHAIN_HELP) }
            builder.row {
                cell(javax.swing.JButton("Advanced Go settings…").apply { addActionListener { editAdvanced() } }).validationOnApply {
                    try { prepareCreation(context.project); null }
                    catch (e: ConfigurationException) { error(e.message ?: "Invalid Go creation plan") }
                }
            }
        }
        /** A private secondary draft. Cancel cannot mutate the wizard's choices. */
        private fun editAdvanced() {
            val initial = try { fields.read() } catch (_: IllegalArgumentException) {
                com.intellij.openapi.ui.Messages.showErrorDialog(context.project, "Check SDK and toolchain values first.", "Go Project"); return
            }
            val secondary = GoProjectDraftFields(context.project)
            secondary.reset(initial)
            try {
                val dialog = object : com.intellij.openapi.ui.DialogWrapper(context.project) {
                    var draftResult: GoProjectCoreDraft? = null
                    init { title = "Advanced Go Project Settings"; init() }
                    override fun createCenterPanel(): javax.swing.JComponent = JTabbedPane().apply {
                        addTab("Workspace", secondary.workspacePage())
                        addTab("Dependencies", secondary.dependenciesPage())
                        addTab("Build", JBScrollPane(secondary.buildPage()))
                        addTab("Environment", secondary.environmentPage())
                        addTab("Tools", GoForm().apply { field("Delve (optional):", secondary.delve); finish() })
                        preferredSize = com.intellij.util.ui.JBUI.size(620, 420)
                    }
                    override fun doOKAction() {
                        draftResult = try { secondary.read() } catch (_: IllegalArgumentException) {
                            setErrorText("Invalid advanced Go project settings."); return
                        }
                        super.doOKAction()
                    }
                }
                if (dialog.showAndGet()) fields.reset(requireNotNull(dialog.draftResult))
            } finally { secondary.dispose() }
        }
        private fun prepareCreation(project: Project?): GoCreationPlan {
            val draft = try { fields.read() } catch (_: IllegalArgumentException) {
                throw ConfigurationException("Invalid Go project configuration.")
            }
            val type = selectedKind()
            val path = if (type == GoProjectKind.MODULE) goNewModulePath(modulePath.text, base.name)
                ?: throw ConfigurationException("Invalid Go module path.") else ""
            val explicit = directive.text.trim()
            val memberPaths = if (type == GoProjectKind.WORKSPACE) members.text.lineSequence().filter { it.isNotBlank() }.map {
                goAbsoluteHostPath(it) ?: throw ConfigurationException("Workspace member must be an absolute local path.")
            }.toList() else emptyList()
            val addSample = sample.isSelected && type == GoProjectKind.MODULE
            val location = try { Path.of(base.path).resolve(base.name).toString() } catch (_: Exception) {
                throw ConfigurationException("Invalid project location.")
            }
            val configuration = resolveGoConfiguration(draft.selection.ifBlank { ProbeSettings.goSelection() }, ProbeSettings.applicationCoreLayer(), draft.shared, draft.local)
            var plan: GoCreationPlan? = null
            var failure: String? = null
            val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                try {
                    // Validate target before even the isolated local SDK check.
                    goCreationDirectory(location)
                    val invocation = requireNotNull(GoToolchain.invocation(configuration)) { "Cannot resolve installed Go SDK" }
                    val home = requireNotNull(validateGoSdkLauncher(Path.of(invocation.executable), invocation.environment) { ProgressManager.checkCanceled() }.home) {
                        "Cannot validate installed Go SDK"
                    }
                    val version = requireNotNull(SdkType.findInstance(GoSdkType::class.java).getVersionString(home.toString())) { "Cannot determine installed Go SDK version" }
                    plan = goPlanCreation(location, type, path, explicit, memberPaths, addSample, home, version, draft)
                    ProgressManager.checkCanceled()
                } catch (e: IllegalArgumentException) { failure = e.message ?: "Invalid creation plan" }
                  catch (_: java.io.IOException) { failure = "Cannot read local Go project or workspace member metadata." }
            }, "Validate Go project", true, project)
            if (!completed) throw com.intellij.openapi.progress.ProcessCanceledException()
            return plan ?: throw ConfigurationException(failure ?: "Cannot validate Go project creation.")
        }
        override fun setupProject(project: Project) {
            // Native metadata may have changed after validation; check again before publishing.
            val options = prepareCreation(project)
            val module = GoModuleBuilder().apply {
                name = base.name
                contentEntryPath = options.directory.toString()
                moduleFilePath = options.directory.resolve(".idea").resolve("go-tools.iml").toString()
                prepare(options)
            }
            checkNotNull(setupProjectFromBuilder(project, module)) { "Go module creation failed" }
            fields.dispose()
        }
    }
}
