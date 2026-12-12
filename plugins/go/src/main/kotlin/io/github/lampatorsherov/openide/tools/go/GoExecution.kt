package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.ExecutionException
import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionResult
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.Executor
import com.intellij.execution.RunManager
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.execution.configurations.*
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.PathMacroManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SettingsEditor
import com.intellij.execution.ui.RunConfigurationFragmentedEditor
import com.intellij.execution.ui.SettingsEditorFragment
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.util.execution.ParametersListUtil
import javax.swing.*
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBCheckBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import java.awt.CardLayout
import java.nio.file.Files
import java.nio.file.Path
import org.jdom.Element

class GoCommandType : ConfigurationTypeBase("OpenIDEGoCommand", "Go Tool", "Explicit Go CLI command", NotNullLazyValue.createValue { GoIcons.TOOL }) {
    init { addFactory(GoExecutionFactory(this, GoExecutionKind.TOOL)) }
}
class GoBuildType : ConfigurationTypeBase("OpenIDEGoBuild", "Go Build", "Build or run a Go package", NotNullLazyValue.createValue { GoIcons.BUILD }) {
    init { addFactory(GoExecutionFactory(this, GoExecutionKind.BUILD)) }
}
class GoTestType : ConfigurationTypeBase("OpenIDEGoTest", "Go Test", "Execute Go tests, benchmarks or fuzz targets", NotNullLazyValue.createValue { GoIcons.TEST }) {
    init { addFactory(GoExecutionFactory(this, GoExecutionKind.TEST)) }
}
private class GoExecutionFactory(type: ConfigurationType, private val kind: GoExecutionKind) : ConfigurationFactory(type) {
    override fun getId() = type.id
    override fun createTemplateConfiguration(project: Project): RunConfiguration = GoExecutionConfiguration(project, this, name, kind)
    override fun createConfiguration(name: String?, template: RunConfiguration): RunConfiguration =
        (super.createConfiguration(name, template) as GoExecutionConfiguration).also {
            it.assignNewLocalId()
            if (kind != GoExecutionKind.TOOL && it.target.isBlank() && !it.shareIntent) it.target = "."
        }
    override fun getOptionsClass(): Class<out com.intellij.openapi.components.BaseState> = LocatableRunConfigurationOptions::class.java
}

/** The editor and hammer work on detached copies. Local values are immutable and
 * not included in portable XML; a non-secret revision allows native dirty detection. */
internal class GoExecutionConfiguration(project: Project, factory: ConfigurationFactory, name: String, internal val kind: GoExecutionKind) :
    LocatableConfigurationBase<LocatableRunConfigurationOptions>(project, factory, name) {
    private val test get() = kind == GoExecutionKind.TEST
    private val tool get() = kind == GoExecutionKind.TOOL
    override fun suggestedName(): String {
        val title = if (tool) "Go Tool" else if (test) "Go Test" else "Go Build"
        return if (!shareIntent || tool || target.isBlank() || target == "." || target == "./...") title else "$title: $target"
    }
    fun isBuildConfiguration() = kind == GoExecutionKind.BUILD
    var targetKind = if (test) GoTargetKind.DIRECTORY else GoTargetKind.PACKAGE
    var target = if (tool) "" else "."
    var directory = ""
    var flags = ""
    var arguments = ""
    var runtimeDirectory = ""
    var output = ""
    var outputKind = GoOutputKind.FILE
    var replaceOutput = false
    fun buildIntent() = GoBuildIntent(targetKind, target, directory, flags, output, outputKind, replaceOutput)
    fun applyBuildIntent(intent: GoBuildIntent) {
        targetKind = intent.targetKind; target = intent.target; directory = intent.directory
        flags = intent.flags; output = intent.output; outputKind = intent.outputKind; replaceOutput = intent.replaceOutput
    }
    var buildOnly = false
    var testMode = GoTestMode.TEST
    var pattern = ""
    var includeTests = false
    var fuzzTime = ""
    var shareIntent = false
    var local = GoRunLocalState()
        private set
    var localId = newGoRunLocalId()
        private set
    private var localRevision = newGoRunLocalId()
    private var boundOwner: String? = null
    var loadedFromStorage = false
        private set
    var localDirty = false
        private set
    val localBindingMatched get() = boundOwner != null
    private fun ownerKey() = "${factory?.id}:$name"
    fun localOwnerChanged() = boundOwner != null && boundOwner != ownerKey()
    fun assignNewLocalId() {
        localId = newGoRunLocalId(); localRevision = newGoRunLocalId(); boundOwner = null
        loadedFromStorage = false; localDirty = true
    }
    fun clearAmbiguousLocalIdentity() {
        local = GoRunLocalState(); if (!shareIntent) restoreIntent(emptyMap()); assignNewLocalId()
    }
    fun editLocal(next: GoRunLocalState) {
        if (next != local) { local = next; localRevision = newGoRunLocalId(); localDirty = true }
    }
    private fun intentFields() = mapOf("goTarget" to target, "goDirectory" to directory, "goFlags" to flags,
        "goArguments" to arguments, "goRuntimeDirectory" to runtimeDirectory, "goOutput" to output,
        "goPattern" to pattern, "goFuzzTime" to fuzzTime)
    private fun restoreIntent(values: Map<String, String>) {
        target = values["goTarget"].orEmpty(); directory = values["goDirectory"].orEmpty()
        flags = values["goFlags"].orEmpty(); arguments = values["goArguments"].orEmpty()
        runtimeDirectory = values["goRuntimeDirectory"].orEmpty(); output = values["goOutput"].orEmpty()
        pattern = values["goPattern"].orEmpty(); fuzzTime = values["goFuzzTime"].orEmpty()
    }
    fun captureIntent(next: GoRunLocalState) = editLocal(next.copy(privateIntent = if (shareIntent) emptyMap() else intentFields()))
    fun persistLocal() {
        // Publication must not change the XML revision after serialization.
        local = local.copy(privateIntent = if (shareIntent) emptyMap() else intentFields())
        val owner = ownerKey()
        ProbeSettings.localProjectPut(project, "run.local.$localId", encodeGoRunLocal(owner, localRevision, local))
        boundOwner = owner; localDirty = false; loadedFromStorage = true
    }
    fun localRemoval(): Pair<String, String>? {
        val owner = boundOwner ?: return null
        val key = "run.local.$localId"
        val raw = ProbeSettings.localProjectGet(project, key)
        return if (decodeGoRunLocal(owner, localRevision, raw) != null) key to raw else null
    }
    override fun onConfigurationCopied() { assignNewLocalId() }
    override fun clone(): RunConfiguration = (super.clone() as GoExecutionConfiguration).also { it.loadedFromStorage = false }
    override fun readExternal(element: Element) {
        super.readExternal(element)
        target = element.getAttributeValue("goTarget") ?: target
        targetKind = element.getAttributeValue("goTargetKind")?.let { runCatching { GoTargetKind.valueOf(it) }.getOrNull() }
            ?: if (test && target != ".") GoTargetKind.PACKAGE else targetKind
        directory = element.getAttributeValue("goDirectory").orEmpty()
        flags = element.getAttributeValue("goFlags").orEmpty()
        arguments = element.getAttributeValue("goArguments").orEmpty()
        runtimeDirectory = element.getAttributeValue("goRuntimeDirectory").orEmpty()
        output = element.getAttributeValue("goOutput").orEmpty()
        outputKind = element.getAttributeValue("goOutputKind")?.let { runCatching { GoOutputKind.valueOf(it) }.getOrNull() } ?: GoOutputKind.FILE
        replaceOutput = element.getAttributeValue("goReplaceOutput") == "true"
        buildOnly = element.getAttributeValue("goBuildOnly") == "true"
        testMode = element.getAttributeValue("goTestMode")?.let { runCatching { GoTestMode.valueOf(it) }.getOrNull() } ?: GoTestMode.TEST
        pattern = element.getAttributeValue("goPattern").orEmpty()
        includeTests = element.getAttributeValue("goIncludeTests") == "true"
        fuzzTime = element.getAttributeValue("goFuzzTime").orEmpty()
        localId = validGoRunLocalId(element.getAttributeValue("goLocalId")) ?: newGoRunLocalId()
        localRevision = validGoRunLocalId(element.getAttributeValue("goLocalRevision")) ?: newGoRunLocalId()
        val bound = decodeGoRunLocal(ownerKey(), localRevision, ProbeSettings.localProjectGet(project, "run.local.$localId"))
        local = bound ?: GoRunLocalState()
        shareIntent = element.getAttributeValue("goShareIntent") == "true"
        if (element.getAttributeValue("goShareIntent") == "false") restoreIntent(local.privateIntent)
        boundOwner = if (bound != null) ownerKey() else null
        loadedFromStorage = true; localDirty = false
    }
    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("goTargetKind", targetKind.name)
        element.setAttribute("goShareIntent", shareIntent.toString())
        for ((key, value) in intentFields()) if (shareIntent) element.setAttribute(key, value) else element.removeAttribute(key)
        element.setAttribute("goBuildOnly", buildOnly.toString())
        element.setAttribute("goOutputKind", outputKind.name)
        element.setAttribute("goReplaceOutput", replaceOutput.toString())
        element.setAttribute("goTestMode", testMode.name)
        element.setAttribute("goIncludeTests", includeTests.toString())
        element.setAttribute("goLocalId", localId); element.setAttribute("goLocalRevision", localRevision)
        element.removeAttribute("goEnvironmentId"); element.removeAttribute("goEnvironment")
    }

    /** Local checks only: no Go execution, environment mutation or discovery. */
    fun validateFields() {
        val targets = if (!tool && targetKind == GoTargetKind.DIRECTORY) listOf(target) else goParseRunArguments(target)
        validateGoTargetArguments(kind, targets)
        if (!tool) {
            val extra = goParseRunArguments(flags)
            require(extra.all { it.startsWith('-') && it != "--" && it != "-" }) { "Use Go flags in -name=value form" }
            validateGoRunFlags(kind, extra)
            if (test) {
                require(targetKind != GoTargetKind.FILES) { "Select a package and an explicit test pattern; automatic file filtering is unavailable" }
                goTestOptions(testMode, pattern, includeTests, fuzzTime)
                validateGoRunFlags(kind, goParseRunArguments(arguments))
            }
            if (testMode == GoTestMode.FUZZ && test || output.isNotBlank() && (test || outputKind == GoOutputKind.FILE) || !test && !buildOnly) {
                if (targetKind == GoTargetKind.PACKAGE) require(goSinglePackageTarget(targets)) { "This mode needs a single package" }
                if (test) require(targetKind == GoTargetKind.PACKAGE) { "Fuzzing and retained test output need one explicit package" }
            }
        }
        validateGoEnvironment(local.environment, GoHost.current()); validateGoEnvironment(local.runtimeEnvironment, GoHost.current())
        require(local.environment.keys.none { GoHost.current().key(it) == "GOTOOLCHAIN" }) { "Use the toolchain policy field" }
        require(local.delveSelection.isBlank() || validLocalToolPath(local.delveSelection)) { "Invalid local Delve path" }
        require(local.policy.isEmpty() || local.policy == "inherit" || goToolchainPolicyValid(local.policy)) { "Invalid Go toolchain policy" }
        require(local.selection.isEmpty() || validLocalToolPath(local.selection)) { "Invalid local Go executable" }
        listOf(directory, runtimeDirectory, output).forEach { if (it.isNotBlank()) require('\u0000' !in it) { "Invalid path" } }
    }
    override fun checkConfiguration() {
        try { validateFields() } catch (e: IllegalArgumentException) { throw RuntimeConfigurationError(e.message ?: "Invalid Go configuration") }
    }
    override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = GoRunEditor(this)
    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? {
        if (executor.id != "Run") return null
        val frozen = clone() as GoExecutionConfiguration
        return object : CommandLineState(environment) {
            override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
                if (!test) return super.execute(executor, runner)
                val process = startProcess()
                val properties = SMTRunnerConsoleProperties(this@GoExecutionConfiguration, "Go", executor)
                properties.setIdBasedTestTree(true)
                val console = SMTestRunnerConnectionUtil.createAndAttachConsole("Go", process, properties)
                return DefaultExecutionResult(console, process)
            }
            override fun startProcess(): ProcessHandler {
                if (!TrustedProjects.isProjectTrusted(project)) throw ExecutionException("Trust the project first")
                return GoNativeExecution(project) { checkCanceled -> frozen.preparePlan(checkCanceled = checkCanceled) }.also { ProcessTerminatedListener.attach(it) }
            }
        }
    }

    fun preparePlan(inherit: GoNativeInvocationPlan? = null, checkCanceled: () -> Unit = {}): GoNativeInvocationPlan {
        validateFields()
        require(isLocalProject(project)) { "Go execution is currently local-only" }
        val base = requireNotNull(goAbsoluteHostPath(project.basePath)) { "No absolute host project root" }
        val snapshot = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot
        val members = snapshot?.currentContexts?.flatMap { it.members }.orEmpty().distinct()
        val compileIntent = buildIntent()
        val values = if (!tool && compileIntent.targetKind == GoTargetKind.DIRECTORY) listOf(goExpandRunPath(project, compileIntent.target)) else goExpandRunArguments(project, compileIntent.target)
        validateGoTargetArguments(kind, values)
        val explicit = goExpandRunPath(project, compileIntent.directory)
        val resolved = if (tool) {
            val cwd = if (inherit != null && explicit.isBlank()) inherit.cwd
                else if (explicit.isBlank() && values.first() in setOf("version", "env", "help", "tool") && members.isEmpty()) base
                else if (explicit.isBlank() && values.first() == "work" && Files.isRegularFile(base.resolve("go.work"))) base
                else goRunDirectory(base, explicit, members)
            GoRunTarget(cwd, values)
        } else goRunTarget(base, explicit, members, compileIntent.targetKind, values, test, buildOnly)
        val projectConfig = ProbeSettings.projectConfiguration(project)
        val config = projectConfig.copy(selection = local.selection.ifBlank { projectConfig.selection },
            toolchain = when (local.policy) { "" -> projectConfig.toolchain; "inherit" -> null; else -> local.policy })
        val invocation = inherit?.invocation ?: requireNotNull(GoToolchain.invocation(config, local.environment, checkCanceled)) { "Go not found; configure a Go SDK" }
        val selectedFlags = if (tool) emptyList() else invocation.flags(if (test) GoCommandIntent.TEST else GoCommandIntent.BUILD) + goExpandRunArguments(project, compileIntent.flags)
        if (!tool) validateGoCompileFlags(kind, selectedFlags)
        val runtimeCwd = if (!tool && !test && !buildOnly && runtimeDirectory.isNotBlank())
            resolved.cwd.resolve(goExpandRunPath(project, runtimeDirectory)).normalize() else resolved.cwd
        require(Files.isDirectory(runtimeCwd)) { "Runtime working directory does not exist" }
        val testOptions = if (test) goTestOptions(testMode, pattern, includeTests, fuzzTime) else emptyList()
        val argv = if (tool) emptyList() else goExpandRunArguments(project, arguments)
        if (test) validateGoRunFlags(kind, argv)
        val runtimeEnv = mergeGoRunEnvironment(invocation.environment, GoToolchain.expandParent(local.runtimeEnvironment, invocation.environment))
        return GoNativeInvocationPlan(kind, invocation, resolved.cwd, resolved.arguments, selectedFlags, argv,
            runAfterBuild = !test && !tool && !buildOnly, runtimeCwd = runtimeCwd, runtimeEnvironment = runtimeEnv,
            output = if (tool) "" else goExpandRunPath(project, compileIntent.output), testOptions = testOptions, benchmarkMode = test && testMode == GoTestMode.BENCHMARK,
            delveSelection = goDelveSelection(projectConfig.delveSelection, run = local.delveSelection), outputKind = compileIntent.outputKind, replaceOutput = compileIntent.replaceOutput)
    }
}

/** JetBrains parser preserves quoted empty arguments. Expand path macros after
 * tokenization so a macro containing spaces remains a single argument. */
internal fun goParseRunArguments(text: String): List<String> {
    require('\u0000' !in text) { "Invalid argument" }
    var quoted = false
    var i = 0
    while (i < text.length) {
        if (text[i] == '\\' && i + 1 < text.length && text[i + 1] == '"') i++
        else if (text[i] == '"') quoted = !quoted
        i++
    }
    require(!quoted) { "Unclosed double quote" }
    return ParametersListUtil.parse(text)
}
internal fun goExpandRunPath(project: Project, text: String): String = PathMacroManager.getInstance(project).expandPath(text) ?: text
internal fun goExpandRunArguments(project: Project, text: String): List<String> = goParseRunArguments(text).map { goExpandRunPath(project, it) }

private class GoRunEditor(configuration: GoExecutionConfiguration) : RunConfigurationFragmentedEditor<GoExecutionConfiguration>(configuration) {
    private val runProject = configuration.project
    private val kind = configuration.kind
    private val goFragments = linkedMapOf<String, SettingsEditorFragment<GoExecutionConfiguration, JComponent>>()
    private fun visible(id: String) = goFragments.getValue(id).isSelected
    private val tool = kind == GoExecutionKind.TOOL
    private val test = kind == GoExecutionKind.TEST
    private val targetKind = JComboBox(if (test) arrayOf(GoTargetKind.PACKAGE, GoTargetKind.DIRECTORY) else GoTargetKind.entries.toTypedArray())
    private val target = JBTextField(34)
    private val targetPicker = JButton("Choose…")
    private val targetDirectory = TextFieldWithBrowseButton()
    private val targetCards = JPanel(CardLayout())
    private val directory = TextFieldWithBrowseButton()
    private val flags = JBTextField(34)
    private val args = JBTextField(34)
    private val output = JBTextField(34)
    private val outputKind = JComboBox(GoOutputKind.entries.toTypedArray())
    private val replaceOutput = JBCheckBox("Allow replacement of existing regular output files")
    private val run = JBCheckBox("Run after build", true)
    private val runtimeDirectory = TextFieldWithBrowseButton()
    private val sdk = GoSdkSelection(runProject)
    private val delve = GoDelveEditor(runProject) { ProbeSettings.delveSelection(runProject) }
    private val policy = JBTextField(34).apply { emptyText.text = "Inherit project policy" }
    private val environment = GoEnvironmentEditor { GoHost.current().key(it) != "GOTOOLCHAIN" }
    private val runtimeEnvironment = GoEnvironmentEditor { true }
    private val testMode = JComboBox(GoTestMode.entries.toTypedArray())
    private val pattern = JBTextField(34)
    private val includeTests = JBCheckBox("Include regular tests in benchmark run")
    private val fuzzTime = JBTextField(20)
    private val share = JBCheckBox("Share portable target, paths, flags and arguments (no secrets)")
    private fun refreshControls() {
        val dir = !tool && targetKind.selectedItem == GoTargetKind.DIRECTORY
        (targetCards.layout as CardLayout).show(targetCards, if (dir) "directory" else "text")
        targetPicker.isVisible = !tool && !dir
        val enabled = run.isSelected
        runtimeDirectory.isEnabled = enabled; runtimeDirectory.textField.isEnabled = enabled
        args.isEnabled = tool || test || enabled
        val mode = testMode.selectedItem
        includeTests.isEnabled = mode == GoTestMode.BENCHMARK
        fuzzTime.isEnabled = mode == GoTestMode.FUZZ
    }
    override fun resetEditorFrom(s: GoExecutionConfiguration) {
        targetKind.selectedItem = s.targetKind
        target.text = if (s.targetKind == GoTargetKind.DIRECTORY && !tool) "" else s.target
        targetDirectory.text = if (s.targetKind == GoTargetKind.DIRECTORY && !tool) s.target else "."
        directory.text = s.directory; flags.text = s.flags; args.text = s.arguments; output.text = s.output
        outputKind.selectedItem = s.outputKind
        replaceOutput.isSelected = s.replaceOutput
        runtimeDirectory.text = s.runtimeDirectory; run.isSelected = !s.buildOnly
        sdk.selection = s.local.selection; policy.text = s.local.policy; delve.selection = s.local.delveSelection
        environment.reset(s.local.environment); runtimeEnvironment.reset(s.local.runtimeEnvironment)
        testMode.selectedItem = s.testMode; pattern.text = s.pattern; includeTests.isSelected = s.includeTests; fuzzTime.text = s.fuzzTime
        share.isSelected = s.shareIntent
        super.resetEditorFrom(s)
        refreshControls()
    }
    override fun applyEditorTo(s: GoExecutionConfiguration) {
        try {
            getFragments() // native lazy fragment construction
            // Read/validate all visible Go fields before changing the configuration.
            val compileEnv = if (visible("go.environment")) environment.read().toMap() else emptyMap()
            val runtimeEnv = if (!tool && !test && visible("go.runtime")) runtimeEnvironment.read().toMap() else emptyMap()
            val localDraft = GoRunLocalState(if (visible("go.sdk")) sdk.selection else "",
                if (visible("go.sdk")) policy.text.trim() else "", compileEnv, runtimeEnv,
                delveSelection = if (visible("go.sdk")) delve.selection else "")
            s.targetKind = targetKind.selectedItem as GoTargetKind
            s.target = if (!tool && s.targetKind == GoTargetKind.DIRECTORY) targetDirectory.text else target.text.trim()
            s.directory = directory.text
            s.flags = if (!tool && visible("go.build")) flags.text else ""
            s.output = if (!tool && visible("go.build")) output.text else ""
            s.outputKind = if (!tool && visible("go.build")) outputKind.selectedItem as GoOutputKind else GoOutputKind.FILE
            s.replaceOutput = !tool && visible("go.build") && s.output.isNotBlank() && replaceOutput.isSelected
            s.arguments = if (test || !tool && visible("go.runtime")) args.text else ""
            s.runtimeDirectory = if (!tool && !test && visible("go.runtime")) runtimeDirectory.text else ""
            s.buildOnly = !tool && !test && visible("go.runtime") && !run.isSelected
            s.testMode = testMode.selectedItem as GoTestMode; s.pattern = pattern.text; s.includeTests = includeTests.isSelected; s.fuzzTime = fuzzTime.text
            s.shareIntent = share.isSelected
            s.captureIntent(localDraft)
            super.applyEditorTo(s)
        } catch (e: IllegalArgumentException) { throw ConfigurationException(e.message ?: "Invalid Go execution settings") }
    }
    private data class PackageChoice(val name: String, val cwd: Path, val context: Path) {
        override fun toString() = "$name — ${goDisplayNativePath(context)}"
    }
    private fun chooseTarget() {
        if (targetKind.selectedItem == GoTargetKind.FILES) {
            val descriptor = com.intellij.openapi.fileChooser.FileChooserDescriptor(true, false, false, false, false, true)
                .withTitle("Choose Go source files")
            val files = com.intellij.openapi.fileChooser.FileChooser.chooseFiles(descriptor, runProject, null)
            if (files.isEmpty()) return
            if (files.any { !it.isInLocalFileSystem || it.isDirectory || it.extension != "go" || it.name.endsWith("_test.go") } ||
                files.map { it.parent }.distinct().size != 1) {
                com.intellij.openapi.ui.Messages.showErrorDialog(runProject, "Select non-test Go source files from one local directory.", "Go Target")
                return
            }
            val paths = files.mapNotNull { runCatching { it.toNioPath().toString() }.getOrNull() }
            if (paths.size == files.size) target.text = ParametersListUtil.join(paths)
            return
        }
        val snapshot = runProject.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot
        val choices = snapshot?.currentContexts.orEmpty().flatMap { context ->
            context.mainPackages.map { (name, dir) -> PackageChoice(name, dir, context.key) }
        }.distinct().sortedWith(compareBy({ it.name }, { it.context.toString() }, { it.cwd.toString() }))
        if (choices.isEmpty()) {
            com.intellij.openapi.ui.Messages.showInfoMessage(runProject, "No package identities have been observed yet. Enter an import path or refresh Go dependencies.", "Go Target")
            return
        }
        com.intellij.openapi.ui.popup.JBPopupFactory.getInstance().createPopupChooserBuilder(choices)
            .setTitle("Packages observed by Go").setNamerForFiltering { it.toString() }
            .setItemChosenCallback { choice -> target.text = ParametersListUtil.join(listOf(choice.name)); directory.text = choice.cwd.toString() }
            .createPopup().showUnderneathOf(targetPicker)
    }
    override fun createRunFragments(): List<SettingsEditorFragment<GoExecutionConfiguration, *>> {
        fun fragment(id: String, name: String, required: Boolean = false,
                     selected: (GoExecutionConfiguration) -> Boolean = { true }, body: GoForm.() -> Unit) {
            val panel: JComponent = GoForm().apply(body)
            val fragment = SettingsEditorFragment<GoExecutionConfiguration, JComponent>(id, name, "Go", panel,
                { _, _ -> }, { _, _ -> }, { required || selected(it) })
            if (required) { fragment.setRemovable(false); fragment.setCanBeHidden(false) }
            goFragments[id] = fragment
        }
        directory.addBrowseFolderListener(runProject, FileChooserDescriptorFactory.createSingleFolderDescriptor())
        targetDirectory.addBrowseFolderListener(runProject, FileChooserDescriptorFactory.createSingleFolderDescriptor())
        runtimeDirectory.addBrowseFolderListener(runProject, FileChooserDescriptorFactory.createSingleFolderDescriptor())
        targetCards.add(JPanel(java.awt.BorderLayout()).apply {
            add(target, java.awt.BorderLayout.CENTER); add(targetPicker, java.awt.BorderLayout.EAST)
        }, "text"); targetCards.add(targetDirectory, "directory")
        targetPicker.addActionListener { chooseTarget() }
        target.emptyText.text = if (tool) "Example: version or mod tidy" else "Import path, pattern or quoted source files"
        fragment("go.target", "Go target", required = true) {
        if (!tool) field("Target kind", targetKind, "Package, native directory, or same-directory Go source files. Test file scope requires an explicit package and pattern.")
        field(if (tool) "Go command" else "Target", targetCards, if (tool) "Arguments after go; no shell" else "Directory means a single build package or recursive tests.")
        field("Working directory", directory, "Empty requires a unique observed module, or an exact project-root manifest.")
        }
        fragment("go.sdk", "SDK and tools", selected = { it.local.selection.isNotBlank() || it.local.policy.isNotBlank() || it.local.delveSelection.isNotBlank() }) {
        field("SDK override", sdk, "Empty inherits the project SDK")
        field("Delve override (optional)", delve, "Empty inherits the project tool. IDE debugging is planned; ordinary execution does not require Delve.")
        field("Toolchain policy", policy, "Empty inherits; inherit resets the project override to the native Go policy")
        }
        fragment("go.environment", "Environment variables", selected = { it.local.environment.isNotEmpty() }) {
        field("Compile / tool environment", environment, "Absent = inherit; Value may be empty; Unset removes the variable. Local only.")
        }
        if (!tool) {
            fragment("go.build", "Build options", selected = { it.flags.isNotBlank() || it.output.isNotBlank() || it.outputKind != GoOutputKind.FILE || it.replaceOutput }) {
            field("Go flags", flags, "Use -name=value; output and test-mode flags have typed owners.")
            field("Output kind", outputKind, "File or existing directory. Go chooses artifact names for directory output.")
            field("Output path", output, "Empty uses native build-only output or an owned temporary binary.")
            full(withGoHelp(replaceOutput, "Explicit opt-in. Compile into staging first; replace only unchanged regular output files after success, using an atomic move."))
            }
            if (test) {
                fragment("go.test", "Test options", required = true) {
                field("Test mode", testMode); field("Pattern", pattern, "Go test, benchmark or fuzz pattern")
                full(includeTests); field("Fuzz duration", fuzzTime, "Optional Go duration or iteration count")
                field("Test binary arguments", args, "Arguments after -args; mode-owned flags cannot be repeated")
                }
            } else {
                fragment("go.runtime", "Run after build and runtime options", required = true) {
                full(run); field("Runtime working directory", runtimeDirectory, "Empty uses compile working directory")
                field("Program arguments", args, "Double quotes preserve spaces and empty arguments")
                field("Runtime environment", runtimeEnvironment, "Overrides the compile environment for the binary only; local only")
                }
            }
        }
        fragment("go.share", "Sharing", required = true) {
        full(share)
        full(JBLabel("SDK and environment always stay local. Share only portable, non-secret values. Keep secrets out of configuration names and CLI output."))
        }
        targetKind.addActionListener { refreshControls() }; run.addActionListener { refreshControls() }; testMode.addActionListener { refreshControls() }
        refreshControls()
        return goFragments.values.toList() + createLogGroupFragment()
    }
}
/** Executes a transient build-only configuration, never mutating the selected Run configuration. */
class GoBuildAction : DumbAwareAction() {
    // Last observed states only, for the explicit Build UI diagnostic. No listener or polling.
    @Volatile internal var toolbarContext: String = "not updated"
        private set
    @Volatile internal var menuContext: String = "not updated"
        private set

    private fun contextProject(e: AnActionEvent): Project? {
        e.project?.let { return it }
        // Header/menu updates may have no focused editor. Never choose between open projects.
        if (!e.isFromActionToolbar && !e.isFromMainMenu) return null
        return ProjectManager.getInstance().openProjects.singleOrNull()
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val project = contextProject(e)
        val enabled = project != null && isDedicatedGoProject(project)
        e.presentation.isEnabledAndVisible = enabled
        e.presentation.icon = AllIcons.Actions.Compile
        if (e.isFromActionToolbar || e.isFromMainMenu) {
            val state = when {
                project == null -> "no unambiguous project"
                !enabled -> "not a dedicated Go project"
                e.project == null -> "single-project fallback; visible"
                else -> "event project; visible"
            }
            if (e.isFromActionToolbar) toolbarContext = state
            if (e.isFromMainMenu) menuContext = state
        }
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = contextProject(e) ?: return
        if (!isDedicatedGoProject(project)) return
        val manager = RunManager.getInstance(project)
        val factory = ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java).configurationFactories.first()
        val selected = (manager.selectedConfiguration?.configuration as? GoExecutionConfiguration)?.takeIf { it.isBuildConfiguration() }
        val settings = manager.createConfiguration("Go Build", factory)
        val configuration = settings.configuration as GoExecutionConfiguration
        if (selected != null) {
            if (runCatching { selected.validateFields() }.isFailure) {
                NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                    .createNotification("Correct the selected Go Build configuration first.", NotificationType.WARNING).notify(project)
                return
            }
            configuration.applyBuildIntent(selected.buildIntent())
            configuration.editLocal(selected.local)
            configuration.beforeRunTasks = selected.beforeRunTasks.map { it.clone() }
        } else {
            val members = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot?.currentContexts
                ?.flatMap { it.members }?.distinct().orEmpty()
            val context = when {
                members.size == 1 -> members.single()
                members.size > 1 -> JOptionPane.showInputDialog(null, "Choose a Go module to build", "Go Build",
                    JOptionPane.PLAIN_MESSAGE, null, members.sortedBy(Path::toString).toTypedArray(), members.first()) as? Path ?: return
                else -> goAbsoluteHostPath(project.basePath)?.takeIf { base ->
                    com.intellij.openapi.vfs.LocalFileSystem.getInstance().findFileByNioFile(base)?.findChild("go.mod") != null
                }
            }
            if (context == null) {
                NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                    .createNotification("Choose a valid Go Build configuration or a unique module context.", NotificationType.WARNING).notify(project)
                return
            }
            configuration.applyBuildIntent(GoBuildIntent(GoTargetKind.PACKAGE, "./...", context.toString(), "", "", GoOutputKind.FILE, false))
            configuration.editLocal(GoRunLocalState())
        }
        configuration.buildOnly = true
        configuration.arguments = ""; configuration.runtimeDirectory = ""
        configuration.captureIntent(configuration.local)
        ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance())
    }
}
