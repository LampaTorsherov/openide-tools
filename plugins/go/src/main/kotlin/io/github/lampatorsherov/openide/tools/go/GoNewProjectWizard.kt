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
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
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
        private val modulePath = JBTextField(20).apply { emptyText.text = "Project name" }
        private val directive = JBTextField(20).apply { emptyText.text = "From selected SDK" }
        private val members = JBTextArea(3, 20).apply { lineWrap = false }
        private val validation = GoComment().apply {
            isVisible = false
            isFocusable = true
            foreground = com.intellij.ui.JBColor.RED
            accessibleContext.accessibleName = "Go project error"
            val keyboard = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
            for (direction in listOf(java.awt.KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS,
                    java.awt.KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS)) {
                setFocusTraversalKeys(direction, keyboard.getDefaultFocusTraversalKeys(direction))
            }
        }
        // Keep the validator registered even when its inline text is collapsed.
        private val feedback = GoWizardCell(JPanel(BorderLayout()).apply {
            isOpaque = false
            add(validation, BorderLayout.CENTER)
        }, JBUI::scale)
        private val advanced = JButton("Advanced Go settings…").apply { addActionListener { editAdvanced() } }
        private var problem: GoCreationProblem? = null
        private var restoreDescription: (() -> Unit)? = null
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
        private var revalidatePlan: (() -> Unit)? = null
        private fun clearValidation() {
            if (problem == null) return
            problem = null
            restoreDescription?.invoke()
            restoreDescription = null
            validation.isVisible = false
            validation.text = ""
            feedback.revalidate()
        }

        private fun showProblem(issue: GoCreationProblem): ValidationInfo {
            clearValidation()
            problem = issue
            val target: JComponent = when (issue.field) {
                GoCreationField.MODULE_PATH -> modulePath
                GoCreationField.DIRECTIVE -> directive
                GoCreationField.MEMBERS -> members
                GoCreationField.SAMPLE -> sample
                GoCreationField.SDK -> fields.sdk.focusTarget
                GoCreationField.TOOLCHAIN -> fields.toolchain.focusTarget
                GoCreationField.ADVANCED -> advanced
                // The native wizard owns Name and Location. Neither alone is wrong.
                GoCreationField.DESTINATION -> validation
            }
            val line = issue.memberIndex?.let { index ->
                members.text.lineSequence().withIndex().filter { it.value.isNotBlank() }.elementAtOrNull(index)?.index
            }
            val message = if (line == null) issue.message else "Line " + (line + 1) + ". " + issue.message
            val accessible = target.accessibleContext
            val prior = accessible.accessibleDescription
            accessible.accessibleDescription = message
            restoreDescription = { accessible.accessibleDescription = prior }
            validation.text = message
            validation.caretPosition = 0
            validation.isVisible = true
            feedback.revalidate()
            SwingUtilities.invokeLater {
                if (problem !== issue || !target.isShowing || !target.isEnabled) return@invokeLater
                if (line != null) {
                    val start = members.getLineStartOffset(line)
                    members.select(start, start + members.text.lineSequence().elementAt(line).length)
                }
                target.requestFocusInWindow()
                goRevealFocusedControl(target)
                feedback.scrollRectToVisible(SwingUtilities.convertRectangle(validation.parent, validation.bounds, feedback))
            }
            return ValidationInfo(message, target)
        }

        private fun inputChanged() { clearValidation(); revalidatePlan?.invoke() }
        private fun valueCell(component: JComponent) = GoWizardCell(component, JBUI::scale)

        private fun withHelp(field: JComponent, text: String) =
            valueCell(GoAdaptivePair(field, GoComment(text), gap = { JBUI.scale(4) }, alwaysStack = { true }))

        override fun setupUI(builder: Panel) {
            kind.accessibleContext.accessibleName = "Project type"
            modulePath.accessibleContext.accessibleName = "Module path"
            builder.row("Project type:") { cell(valueCell(kind)).align(AlignX.FILL).resizableColumn() }
            val moduleRow = builder.row("Module path:") { cell(valueCell(modulePath)).align(AlignX.FILL).resizableColumn() }
            val directiveRow = builder.row("Go directive:") { cell(directive) }
            val workspaceRow = builder.row("Workspace members:") {
                cell(withHelp(goRowsScroll(members), "Existing module directories, one absolute path per line."))
                    .align(AlignX.FILL).resizableColumn()
            }
            val sampleRow = builder.row { cell(sample) }
            builder.row {
                cell(feedback).align(AlignX.FILL).resizableColumn().validationRequestor { validate: () -> Unit ->
                    revalidatePlan = validate
                }.validationOnInput { null }.validationOnApply {
                    try { prepareCreation(context.project); clearValidation(); null }
                    catch (e: GoCreationProblem) { showProblem(e) }
                }
            }
            builder.row("Go SDK:") {
                cell(GoWizardCell(fields.sdk, JBUI::scale) { fields.sdk.focusTarget.preferredSize.width })
                    .align(AlignX.FILL).resizableColumn()
            }
            builder.row("Toolchain policy:") {
                cell(withHelp(fields.toolchain, GO_TOOLCHAIN_HELP)).align(AlignX.FILL).resizableColumn()
            }
            builder.row { cell(advanced) }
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
                if (dialog.showAndGet()) { fields.reset(requireNotNull(dialog.draftResult)); inputChanged() }
            } finally { secondary.dispose() }
        }
        private fun prepareCreation(project: Project?): GoCreationPlan {
            val type = selectedKind()
            val inputs = goCreationInputs(type, base.name, modulePath.text, directive.text, members.text)
            val addSample = sample.isSelected && type == GoProjectKind.MODULE
            val location = try { Path.of(base.path).resolve(base.name).toString() }
                catch (_: java.nio.file.InvalidPathException) {
                    throw GoCreationProblem(GoCreationField.DESTINATION, "Choose a valid project name and location.")
                }
            val draft = try { fields.read() } catch (e: GoDraftValidation) {
                val field = when (e.field) {
                    fields.sdk -> GoCreationField.SDK
                    fields.toolchain -> GoCreationField.TOOLCHAIN
                    else -> GoCreationField.ADVANCED
                }
                throw GoCreationProblem(field, e.page + ". " + (e.message ?: "Invalid Go settings."))
            } catch (e: IllegalArgumentException) {
                throw GoCreationProblem(GoCreationField.ADVANCED, e.message ?: "Invalid Go project configuration.")
            }
            val configuration = goCreationCheck(GoCreationField.ADVANCED) {
                resolveGoConfiguration(draft.selection.ifBlank { GoSettings.goSelection() },
                    GoSettings.applicationCoreLayer(), draft.shared, draft.local)
            }
            var plan: GoCreationPlan? = null
            var failure: GoCreationProblem? = null
            val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                try {
                    // Validate the destination before even the isolated local SDK check.
                    goCreationDirectory(location)
                    val (home, version) = goCreationCheck(GoCreationField.SDK) {
                        val invocation = requireNotNull(GoToolchain.invocation(configuration)) { "Cannot resolve installed Go SDK" }
                        val sdk = requireNotNull(resolveGoSdkHome(Path.of(invocation.executable),
                            goAbsoluteHostPath(invocation.environment["GOROOT"]), GoHost.current().executableSuffix)) {
                            "Cannot validate installed Go SDK"
                        }
                        sdk to requireNotNull(SdkType.findInstance(GoSdkType::class.java).getVersionString(sdk.toString())) {
                            "Cannot determine installed Go SDK version"
                        }
                    }
                    plan = goPlanCreation(location, type, inputs.module, inputs.directive, inputs.members, addSample, home, version, draft)
                    ProgressManager.checkCanceled()
                } catch (e: GoCreationProblem) { failure = e }
            }, "Validate Go project", true, project)
            if (!completed) throw com.intellij.openapi.progress.ProcessCanceledException()
            return plan ?: throw checkNotNull(failure)
        }
        override fun setupProject(project: Project) {
            // Native metadata may have changed after validation; check again before publishing.
            val options = try { prepareCreation(project) } catch (e: GoCreationProblem) { throw ConfigurationException(e.message) }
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
        private fun publishModule(project: Project, module: GoModuleBuilder) {
            checkNotNull(setupProjectFromBuilder(project, module)) { "Go module creation failed" }
        }
    }
}
