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
@Suppress("UnstableApiUsage")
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
        private val members = JBTextArea(3, 32).apply { lineWrap = false }
        private val validation = JBTextArea(2, 32).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            foreground = com.intellij.ui.JBColor.RED
            isVisible = false
        }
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
            kind.addActionListener { update(); clearValidation() }; update()
        }
        private var revalidatePlan: (() -> Unit)? = null
        private fun clearValidation() { validation.text = ""; validation.isVisible = false }
        private fun inputChanged() { clearValidation(); revalidatePlan?.invoke() }
        override fun setupUI(builder: Panel) {
            builder.row("Project type:") { cell(kind).align(AlignX.FILL).resizableColumn().validationRequestor { validate: () -> Unit ->
                revalidatePlan = validate
            }.validationOnInput { null }.validationOnApply {
                try { prepareCreation(context.project); clearValidation(); null }
                catch (e: WizardInputException) {
                    validation.text = e.description
                    validation.isVisible = true
                    // This is a whole-plan check, not an error on an unrelated button.
                    // The inline message has no floating component anchor that can disappear.
                    error(validation.text)
                }
            } }
            val moduleRow = builder.row("Module path:") { cell(modulePath).align(AlignX.FILL).resizableColumn() }
            val directiveRow = builder.row("Go directive:") { cell(directive) }
            val workspaceRow = builder.row("Workspace members:") {
                cell(goRowsScroll(members)).align(AlignX.FILL).resizableColumn()
                    .comment("Existing module directories, one absolute path per line.")
            }
            val sampleRow = builder.row { cell(sample) }
            builder.row("Go SDK:") { cell(fields.sdk).align(AlignX.FILL) }
            builder.row("Toolchain policy:") { cell(fields.toolchain).align(AlignX.FILL).comment(GO_TOOLCHAIN_HELP) }
            builder.row { cell(javax.swing.JButton("Advanced Go settings…").apply { addActionListener { editAdvanced(); inputChanged() } }) }
            builder.row { cell(validation).align(AlignX.FILL) }
            fun updateRows() {
                moduleRow.visible(selectedKind() == GoProjectKind.MODULE)
                sampleRow.visible(selectedKind() == GoProjectKind.MODULE)
                directiveRow.visible(selectedKind() != GoProjectKind.EMPTY)
                workspaceRow.visible(selectedKind() == GoProjectKind.WORKSPACE)
            }
            kind.addActionListener { updateRows(); inputChanged() }; updateRows()
            val listener = object : javax.swing.event.DocumentListener {
                override fun insertUpdate(e: javax.swing.event.DocumentEvent) = inputChanged()
                override fun removeUpdate(e: javax.swing.event.DocumentEvent) = inputChanged()
                override fun changedUpdate(e: javax.swing.event.DocumentEvent) = inputChanged()
            }
            listOf(modulePath.document, directive.document, members.document).forEach { it.addDocumentListener(listener) }
            sample.addActionListener { inputChanged() }
            fields.sdk.onChanged(::inputChanged)
            fields.toolchain.onChanged(::inputChanged)
            base.nameProperty.afterChange { inputChanged() }
            base.pathProperty.afterChange { inputChanged() }
        }
        /** A private secondary draft. Cancel cannot mutate the wizard's choices. */
        private fun editAdvanced() {
            val initial = try { fields.read(validateEffective = false) } catch (e: GoDraftValidation) {
                com.intellij.openapi.ui.Messages.showErrorDialog(context.project, "${e.page}: ${e.message}", "Go Project")
                goFocusDraftField(e); return
            } catch (e: IllegalArgumentException) {
                com.intellij.openapi.ui.Messages.showErrorDialog(context.project, e.message ?: "Invalid Go project settings.", "Go Project"); return
            }
            val secondary = GoProjectDraftFields(context.project)
            secondary.reset(initial)
            try {
                val dialog = object : com.intellij.openapi.ui.DialogWrapper(context.project) {
                    var draftResult: GoProjectCoreDraft? = null
                    private lateinit var pages: JTabbedPane
                    init { title = "Advanced Go Project Settings"; init() }
                    override fun createCenterPanel(): javax.swing.JComponent = JTabbedPane().apply {
                        pages = this
                        addTab("Project", goFormScroll(GoForm().apply { field("Go SDK", secondary.sdk); field("Toolchain policy", secondary.toolchain); finish() }))
                        addTab("Workspace", goFormScroll(secondary.workspacePage()))
                        addTab("Dependencies", goFormScroll(secondary.dependenciesPage()))
                        addTab("Build", goFormScroll(secondary.buildPage()))
                        addTab("Environment", goFormScroll(GoForm().apply {
                            full(secondary.environmentPage()); heading("Additional gopls semantic options (JSON)")
                            full(goRowsScroll(secondary.advanced)); finish()
                        }))
                        addTab("Tools", goFormScroll(GoForm().apply { full(GoComment("Delve (optional)")); full(secondary.delve); finish() }))
                        preferredSize = com.intellij.util.ui.JBUI.size(590, 320)
                    }
                    override fun doOKAction() {
                        draftResult = try { secondary.read() } catch (e: GoDraftValidation) {
                            val page = if (e.page == "SDKs") "Tools" else e.page
                            val index = pages.indexOfTab(page)
                            if (index >= 0) pages.selectedIndex = index
                            goFocusDraftField(e); setErrorText("${e.page}: ${e.message}"); return
                        } catch (e: IllegalArgumentException) {
                            setErrorText(e.message ?: "Invalid advanced Go project settings."); return
                        }
                        super.doOKAction()
                    }
                }
                if (dialog.showAndGet()) fields.reset(requireNotNull(dialog.draftResult))
            } finally { secondary.dispose() }
        }
        private class WizardInputException(val description: String) : ConfigurationException(description)
        private fun prepareCreation(project: Project?): GoCreationPlan {
            val draft = try { fields.read() } catch (e: GoDraftValidation) {
                throw WizardInputException("${e.page}: ${e.message}")
            } catch (e: IllegalArgumentException) {
                throw WizardInputException(e.message ?: "Invalid Go project configuration.")
            }
            val type = selectedKind()
            val path = if (type == GoProjectKind.MODULE) goNewModulePath(modulePath.text, base.name)
                ?: throw WizardInputException("Invalid Go module path.") else ""
            val explicit = directive.text.trim()
            if (type != GoProjectKind.EMPTY && explicit.isNotEmpty() && !goDirectiveValid(explicit, type))
                throw WizardInputException("Invalid Go directive.")
            val memberPaths = if (type == GoProjectKind.WORKSPACE) members.text.lineSequence().filter { it.isNotBlank() }.map {
                goAbsoluteHostPath(it) ?: throw WizardInputException("Workspace member must be an absolute local path.")
            }.toList() else emptyList()
            val addSample = sample.isSelected && type == GoProjectKind.MODULE
            val location = try { Path.of(base.path).resolve(base.name).toString() } catch (_: Exception) {
                throw WizardInputException("Invalid project location.")
            }
            val configuration = resolveGoConfiguration(draft.selection.ifBlank { ProbeSettings.goSelection() }, ProbeSettings.applicationCoreLayer(), draft.shared, draft.local)
            var plan: GoCreationPlan? = null
            var failure: String? = null
            val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                try {
                    // Validate target before even the isolated local SDK check.
                    goCreationDirectory(location)
                    val invocation = requireNotNull(GoToolchain.invocation(configuration)) { "Cannot resolve installed Go SDK" }
                    val home = requireNotNull(resolveGoSdkHome(Path.of(invocation.executable), goAbsoluteHostPath(invocation.environment["GOROOT"]), GoHost.current().executableSuffix)) {
                        "Cannot validate installed Go SDK"
                    }
                    val version = requireNotNull(SdkType.findInstance(GoSdkType::class.java).getVersionString(home.toString())) { "Cannot determine installed Go SDK version" }
                    plan = goPlanCreation(location, type, path, explicit, memberPaths, addSample, home, version, draft)
                    ProgressManager.checkCanceled()
                } catch (e: IllegalArgumentException) { failure = e.message ?: "Invalid creation plan" }
                  catch (_: java.io.IOException) { failure = "Cannot read local Go project or workspace member metadata." }
            }, "Validate Go project", true, project)
            if (!completed) throw com.intellij.openapi.progress.ProcessCanceledException()
            return plan ?: throw WizardInputException(failure ?: "Cannot validate Go project creation.")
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
            publishModule(project, module)
            fields.dispose()
        }

        // Pinned 263 bridge preserves the wizard-owned model and its single commit.
        @Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
        private fun publishModule(project: Project, module: GoModuleBuilder) {
            checkNotNull(setupProjectFromBuilder(project, module)) { "Go module creation failed" }
        }
    }
}
