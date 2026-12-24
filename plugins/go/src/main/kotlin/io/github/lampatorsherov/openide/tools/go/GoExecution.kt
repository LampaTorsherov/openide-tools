package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.ExecutionException
import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionResult
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.Executor
import com.intellij.execution.RunManager
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.execution.configurations.*
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.PathMacroManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SettingsEditor
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.RunConfigurationFragmentedEditor
import com.intellij.execution.ui.SettingsEditorFragment
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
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
            it.replaceOutput = false; it.editLocal(goRunTemplateState(it.local)); it.assignNewLocalId()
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
    var testCount = ""
    var testTimeout = ""
    var includeTests = false
    var fuzzTime = ""
    var profileKind = GoProfileKind.CPU
    var applicationProfileFlag = ""
    var applicationTraceFlag = ""
    var coveragePolicy: GoCoveragePolicy? = null
    var shareIntent = false
    var local = GoRunLocalState()
        private set
    var localId = newGoRunLocalId()
        private set
    private var localRevision = newGoRunLocalId()
    private var boundOwner: String? = null
    private var localBindingIssue: String? = null
    private fun requireLocalBinding() {
        require(localBindingIssue == null) { requireNotNull(localBindingIssue) }
    }
    fun hasLocalBindingIssue() = localBindingIssue != null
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
        localBindingIssue = "Ambiguous local Go configuration. Review its settings and explicitly Apply to reset its local binding."
    }
    fun editLocal(next: GoRunLocalState) {
        if (next != local) { local = next; localRevision = newGoRunLocalId(); localDirty = true }
    }
    private fun intentFields() = mapOf("goTarget" to target, "goDirectory" to directory, "goFlags" to flags,
        "goApplicationProfileFlag" to applicationProfileFlag, "goApplicationTraceFlag" to applicationTraceFlag,
        "goArguments" to arguments, "goRuntimeDirectory" to runtimeDirectory, "goOutput" to output,
        "goPattern" to pattern, "goFuzzTime" to fuzzTime, "goTestCount" to testCount, "goTestTimeout" to testTimeout,
        "goCoverage" to coveragePolicy?.encode().orEmpty())
    private fun restoreIntent(values: Map<String, String>) {
        coveragePolicy = GoCoveragePolicy.decode(values["goCoverage"])
        target = values["goTarget"].orEmpty(); directory = values["goDirectory"].orEmpty()
        applicationProfileFlag = values["goApplicationProfileFlag"].orEmpty()
        applicationTraceFlag = values["goApplicationTraceFlag"].orEmpty()
        flags = values["goFlags"].orEmpty(); arguments = values["goArguments"].orEmpty()
        runtimeDirectory = values["goRuntimeDirectory"].orEmpty(); output = values["goOutput"].orEmpty()
        pattern = values["goPattern"].orEmpty(); fuzzTime = values["goFuzzTime"].orEmpty()
        testCount = values["goTestCount"].orEmpty(); testTimeout = values["goTestTimeout"].orEmpty()
    }
    fun captureIntent(next: GoRunLocalState, resetMissingBinding: Boolean = false) {
        if (resetMissingBinding && localBindingIssue != null) { localBindingIssue = null; localRevision = newGoRunLocalId(); localDirty = true }
        requireLocalBinding()
        editLocal(next.copy(privateIntent = if (shareIntent) emptyMap() else intentFields()))
    }
    /** A native snapshot can be manufactured from the template rather than cloned from
     * this instance. Carry the edited instance's binding, never the temporary object's ID.
     * Revision is an opaque editor-issued token, shared by preview and actual Apply. */
    fun captureEditorIntent(source: GoExecutionConfiguration, next: GoRunLocalState, resetMissingBinding: Boolean,
                            revisionFor: (String, GoRunLocalState, Boolean) -> String) {
        val draft = next.copy(privateIntent = if (shareIntent) emptyMap() else intentFields())
        val reset = resetMissingBinding && source.localBindingIssue != null
        require(source.localBindingIssue == null || reset) { "Review the Go configuration and select Reset local binding in Configuration contents." }
        val changed = reset || draft != source.local
        val revision = if (changed) revisionFor(source.localRevision, draft, reset) else source.localRevision
        localId = source.localId
        localRevision = revision
        boundOwner = source.boundOwner
        localBindingIssue = if (reset) null else source.localBindingIssue
        localDirty = source.localDirty || changed
        local = draft
    }
    fun persistLocal() {
        // Do not turn a missing/corrupt binding into inherited defaults on a model event.
        if (hasLocalBindingIssue()) return
        // Publication must not change the XML revision after serialization.
        local = local.copy(privateIntent = if (shareIntent) emptyMap() else intentFields())
        val owner = ownerKey()
        GoSettings.localProjectPut(project, "run.local.$localId", encodeGoRunLocal(owner, localRevision, local))
        boundOwner = owner; localDirty = false; loadedFromStorage = true
    }
    /** Only an editor Apply to the live RunManager template may call this. */
    fun persistTemplateLocal() {
        replaceOutput = false
        captureIntent(goRunTemplateState(local))
        val key = goRunTemplateKey(kind)
        val raw = encodeGoRunLocal(goRunTemplateOwner(kind), localRevision, local)
        if (project.isDefault) GoSettings.put(key, raw) else GoSettings.localProjectPut(project, key, raw)
        localDirty = false; loadedFromStorage = true; boundOwner = null
    }
    fun localRemoval(): Pair<String, String>? {
        val owner = boundOwner ?: return null
        val key = "run.local.$localId"
        val raw = GoSettings.localProjectGet(project, key)
        return if (decodeGoRunLocal(owner, localRevision, raw) != null) key to raw else null
    }
    override fun onConfigurationCopied() {
        replaceOutput = false; editLocal(local.copy(replacementConsent = "")); assignNewLocalId()
    }
    override fun clone(): RunConfiguration = (super.clone() as GoExecutionConfiguration).also { it.loadedFromStorage = false }
    override fun readExternal(element: Element) {
        super.readExternal(element)
        coveragePolicy = GoCoveragePolicy.decode(element.getAttributeValue("goCoverage"))
        target = element.getAttributeValue("goTarget") ?: target
        targetKind = element.getAttributeValue("goTargetKind")?.let { runCatching { GoTargetKind.valueOf(it) }.getOrNull() }
            ?: if (test && target != ".") GoTargetKind.PACKAGE else targetKind
        directory = element.getAttributeValue("goDirectory").orEmpty()
        flags = element.getAttributeValue("goFlags").orEmpty()
        applicationProfileFlag = element.getAttributeValue("goApplicationProfileFlag").orEmpty()
        applicationTraceFlag = element.getAttributeValue("goApplicationTraceFlag").orEmpty()
        arguments = element.getAttributeValue("goArguments").orEmpty()
        runtimeDirectory = element.getAttributeValue("goRuntimeDirectory").orEmpty()
        output = element.getAttributeValue("goOutput").orEmpty()
        outputKind = element.getAttributeValue("goOutputKind")?.let { runCatching { GoOutputKind.valueOf(it) }.getOrNull() } ?: GoOutputKind.FILE
        replaceOutput = false // Legacy shared replacement permission is intentionally not restored.
        buildOnly = element.getAttributeValue("goBuildOnly") == "true"
        profileKind = GoProfileKind.entries.find { it.name == element.getAttributeValue("goProfileKind") } ?: GoProfileKind.CPU
        testMode = element.getAttributeValue("goTestMode")?.let { runCatching { GoTestMode.valueOf(it) }.getOrNull() } ?: GoTestMode.TEST
        pattern = element.getAttributeValue("goPattern").orEmpty()
        testCount = element.getAttributeValue("goTestCount").orEmpty(); testTimeout = element.getAttributeValue("goTestTimeout").orEmpty()
        includeTests = element.getAttributeValue("goIncludeTests") == "true"
        fuzzTime = element.getAttributeValue("goFuzzTime").orEmpty()
        localId = validGoRunLocalId(element.getAttributeValue("goLocalId")) ?: newGoRunLocalId()
        localRevision = validGoRunLocalId(element.getAttributeValue("goLocalRevision")) ?: newGoRunLocalId()
        val template = element.getAttributeValue("default") == "true"
        val raw = if (template) {
            val key = goRunTemplateKey(kind)
            if (project.isDefault) GoSettings.get(key) else GoSettings.localProjectGet(project, key)
        } else GoSettings.localProjectGet(project, "run.local.$localId")
        val bound = if (template) decodeGoRunLocal(goRunTemplateOwner(kind), localRevision, raw)?.let(::goRunTemplateState)
            else decodeGoRunLocal(ownerKey(), localRevision, raw)
        val required = element.getAttributeValue("goLocalRequired") == "true" ||
            !template && element.getAttributeValue("goShareIntent") == "false" && element.getAttributeValue("goLocalId") != null
        localBindingIssue = if (bound == null && (required || raw.isNotBlank())) {
            val reason = if (raw.isBlank()) "missing" else "invalid or out of date"
            "The local Go configuration is $reason. Review the settings and explicitly Apply to reset the local binding."
        } else null
        local = bound ?: GoRunLocalState()
        shareIntent = element.getAttributeValue("goShareIntent") == "true"
        if (element.getAttributeValue("goShareIntent") == "false") restoreIntent(local.privateIntent)
        replaceOutput = local.replacementConsent.startsWith("v3:")
        boundOwner = if (bound != null && !template) ownerKey() else null
        loadedFromStorage = true; localDirty = false
    }
    override fun writeExternal(element: Element) {
        super.writeExternal(element)
        element.setAttribute("goTargetKind", targetKind.name)
        element.setAttribute("goShareIntent", shareIntent.toString())
        for ((key, value) in intentFields()) if (shareIntent) element.setAttribute(key, value) else element.removeAttribute(key)
        element.setAttribute("goBuildOnly", buildOnly.toString())
        element.setAttribute("goOutputKind", outputKind.name)
        element.removeAttribute("goReplaceOutput")
        if (test) element.setAttribute("goProfileKind", profileKind.name)
        element.setAttribute("goTestMode", testMode.name)
        element.setAttribute("goIncludeTests", includeTests.toString())
        element.setAttribute("goLocalId", localId); element.setAttribute("goLocalRevision", localRevision)
        element.setAttribute("goLocalRequired", (hasLocalBindingIssue() || local != GoRunLocalState()).toString())
        element.removeAttribute("goEnvironmentId"); element.removeAttribute("goEnvironment")
    }

    /** Local checks only: no Go execution, environment mutation or discovery. */
    fun validateFields(allowEmptyTemplateTarget: Boolean = false) {
        requireLocalBinding()
        val targets = if (!tool && targetKind == GoTargetKind.DIRECTORY) listOf(target) else goParseRunArguments(target)
        val emptyTarget = allowEmptyTemplateTarget && target.isBlank()
        if (!emptyTarget) validateGoTargetArguments(kind, targets)
        if (!tool) {
            val extra = goParseRunArguments(flags)
            require(extra.all { it.startsWith('-') && it != "--" && it != "-" }) { "Use Go flags in -name=value form" }
            validateGoRunOverrides(kind, extra)
            if (test) {
                if (!emptyTarget && targetKind == GoTargetKind.FILES) {
                    require(targets.all { it.endsWith("_test.go") }) { "Select only _test.go files from one package" }
                }
                goTestOptions(testMode, pattern, includeTests, fuzzTime)
                val binaryArgs = goParseRunArguments(arguments)
                validateGoTestBinaryArguments(binaryArgs)
                validateGoTestTuning(goTestTuning(testCount, testTimeout), extra + binaryArgs)
                if (local.testShards.isNotEmpty()) {
                    require(testMode == GoTestMode.TEST && targetKind == GoTargetKind.PACKAGE && output.isBlank() && !shareIntent && local.pickedPackage == null) {
                        "Per-package test selections require local Go Test mode, package targets and no retained output"
                    }
                    validateGoTestShards(local.testShards, targets, pattern)
                }
            }
            if (testMode == GoTestMode.FUZZ && test || output.isNotBlank() && (test || outputKind == GoOutputKind.FILE) || !test && !buildOnly) {
                if (!emptyTarget && targetKind == GoTargetKind.PACKAGE) require(goSinglePackageTarget(targets)) { "This mode needs a single package" }
                if (test) require(targetKind != GoTargetKind.DIRECTORY) { "Fuzzing and retained test output need one explicit package" }
            }
        }
        validateGoEnvironment(local.environment, GoHost.current())
        if (!test && !tool && !buildOnly) {
            goParseRunArguments(arguments)
            validateGoEnvironment(local.runtimeEnvironment, GoHost.current())
        }
        require(local.environment.keys.none { GoHost.current().key(it) == "GOTOOLCHAIN" }) { "Use the toolchain policy field" }
        require(local.delveSelection.isBlank() || validLocalToolPath(local.delveSelection)) { "Invalid local Delve path" }
        require(local.policy.isEmpty() || local.policy == "inherit" || goToolchainPolicyValid(local.policy)) { "Invalid Go toolchain policy" }
        require(local.selection.isEmpty() || validLocalToolPath(local.selection)) { "Invalid local Go executable" }
        (listOf(directory, output) + if (!tool && !test && !buildOnly) listOf(runtimeDirectory) else emptyList()).forEach { if (it.isNotBlank()) require('\u0000' !in it) { "Invalid path" } }
    }
    override fun checkConfiguration() {
        try { validateFields() } catch (e: IllegalArgumentException) { throw RuntimeConfigurationError(e.message ?: "Invalid Go configuration") }
    }
    override fun getConfigurationEditor(): SettingsEditor<GoExecutionConfiguration> = GoRunEditor(this)
    // Detached hammer runs can renew only the saved configuration that supplied
    // their original grant. This reference is never serialized.
    private var replacementOrigin: GoExecutionConfiguration? = null
    fun inheritReplacementOrigin(source: GoExecutionConfiguration) { replacementOrigin = source.clone() as GoExecutionConfiguration }
    private fun renewPublishedConsent(next: String) {
        val expected = this
        val app = com.intellij.openapi.application.ApplicationManager.getApplication()
        app.invokeLater {
            if (project.isDisposed) return@invokeLater
            val live = RunManager.getInstance(project).allSettings.mapNotNull { it.configuration as? GoExecutionConfiguration }
                .singleOrNull { it.localId == expected.localId } ?: return@invokeLater
            if (live.localRevision != expected.localRevision || live.local != expected.local || live.ownerKey() != expected.ownerKey() ||
                live.localDirty || live.hasLocalBindingIssue() || live.buildIntent() != expected.buildIntent() || !live.replaceOutput) return@invokeLater
            val key = "run.local.${live.localId}"
            if (decodeGoRunLocal(live.ownerKey(), live.localRevision, GoSettings.localProjectGet(project, key)) != live.local) return@invokeLater
            val updated = live.local.copy(replacementConsent = next)
            // Same XML revision: the user's intent did not change. Only the exact
            // local approval advances after successful publication.
            runCatching { GoSettings.localProjectPut(project, key, encodeGoRunLocal(live.ownerKey(), live.localRevision, updated)) }
                .onSuccess { live.local = updated }
        }
    }
    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState? {
        if (executor.id == "Debug" && supportsGoDebug()) return GoDebugState(clone() as GoExecutionConfiguration)
        val coverage = executor.id == com.intellij.coverage.CoverageExecutor.EXECUTOR_ID && supportsGoCoverage()
        val profile = executor.id == GO_PROFILE_ID && supportsGoProfile()
        val trace = executor.id == GO_TRACE_ID && supportsGoTrace()
        if (!coverage && !profile && !trace && executor.id != "Run") return null
        val frozen = clone() as GoExecutionConfiguration
        val renewal = replacementOrigin ?: frozen
        return object : CommandLineState(environment) {
            override fun execute(executor: Executor, runner: ProgramRunner<*>): ExecutionResult {
                if (!test) {
                    val result = super.execute(executor, runner)
                    val process = result.processHandler as? GoNativeExecution
                    if (process != null) (result.executionConsole as? ConsoleView)?.addMessageFilter(process.consoleFilter)
                    return result
                }
                val process = startProcess()
                val properties = GoTestConsoleProperties(frozen, executor, process)
                properties.setIdBasedTestTree(true)
                properties.addStackTraceFilter(process.consoleFilter)
                val console = SMTestRunnerConnectionUtil.createAndAttachConsole("Go", process, properties)
                console.addMessageFilter(process.consoleFilter)
                val sm = console as? com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
                val result = DefaultExecutionResult(console, process)
                val rerun = properties.createRerunFailedTestsAction(console)
                if (sm != null) rerun.setModelProvider { sm.resultsViewer }
                if (sm != null) result.setRestartActions(rerun, properties.selectedAction(sm)) else result.setRestartActions(rerun)
                return result
            }
            override fun startProcess(): GoNativeExecution {
                if (!TrustedProjects.isProjectTrusted(project)) throw ExecutionException("Trust the project first")
                return GoNativeExecution(project, coverage = coverage, coverageBuild = coverage && !test,
                    profiling = when {
                        trace -> GoTraceCapture(if (test) null else GoApplicationProfile(frozen.applicationTraceFlag))
                        !profile -> null
                        test -> frozen.profileKind
                        else -> GoApplicationProfile(frozen.applicationProfileFlag)
                    }) { checkCanceled ->
                    frozen.preparePlan(checkCanceled = checkCanceled, coverage = coverage).copy(renewReplacementConsent = renewal::renewPublishedConsent)
                }.also {
                    ProcessTerminatedListener.attach(it)
                    if (coverage) project.getService(GoCoverageDisplay::class.java).attach(it, frozen)
                }
            }
        }
    }

    private fun compileInvocation(checkCanceled: () -> Unit): GoInvocation {
        requireLocalBinding()
        checkCanceled()
        checkGoProjectToolTrust(project)
        val projectConfig = GoSettings.projectConfiguration(project)
        val config = projectConfig.copy(selection = local.selection.ifBlank { projectConfig.selection },
            toolchain = when (local.policy) { "" -> projectConfig.toolchain; "inherit" -> null; else -> local.policy })
        return requireNotNull(GoToolchain.invocation(config, local.environment) { checkCanceled(); checkGoProjectToolTrust(project) }) { "Go not found; configure a Go SDK" }
    }
    fun prepareInheritedContext(needCwd: Boolean, checkCanceled: () -> Unit): GoInheritedCompileContext {
        requireLocalBinding()
        val cwd = if (!needCwd) null else {
            val base = requireNotNull(goAbsoluteHostPath(project.basePath)) { "No absolute host project root" }
            val members = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot?.currentContexts?.flatMap { it.members }.orEmpty().distinct()
            val values = if (!tool && targetKind == GoTargetKind.DIRECTORY) listOf(goExpandRunPath(project, target)) else goExpandRunArguments(project, target)
            val explicit = goExpandRunPath(project, directory)
            if (!tool) goPreparationDirectory(base, explicit, members, targetKind, values)
            else goResolveRunTarget(kind, base, explicit, members, targetKind, values, buildOnly).cwd
        }
        return GoInheritedCompileContext(compileInvocation(checkCanceled), cwd)
    }
    fun preparePlan(inherit: GoInheritedCompileContext? = null, coverage: Boolean = false, checkCanceled: () -> Unit = {}): GoNativeInvocationPlan {
        validateFields()
        require(isLocalProject(project)) { "Go execution is currently local-only" }
        val base = requireNotNull(goAbsoluteHostPath(project.basePath)) { "No absolute host project root" }
        val snapshot = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot
        val members = snapshot?.currentContexts?.flatMap { it.members }.orEmpty().distinct()
        val compileIntent = buildIntent()
        val values = if (!tool && compileIntent.targetKind == GoTargetKind.DIRECTORY) listOf(goExpandRunPath(project, compileIntent.target)) else goExpandRunArguments(project, compileIntent.target)
        val explicit = goExpandRunPath(project, compileIntent.directory)
        val resolved = goResolveRunTarget(kind, base, explicit, members, compileIntent.targetKind, values, buildOnly, inherit?.cwd)
        val picked = local.pickedPackage
        require(picked == null || !tool && targetKind == GoTargetKind.PACKAGE && resolved.arguments == listOf(picked.name)) {
            "Selected Go package no longer matches the target; review the target in Run settings"
        }
        val projectConfig = GoSettings.projectConfiguration(project)
        val invocation = inherit?.invocation ?: compileInvocation(checkCanceled)
        val runFlags = if (tool) emptyList() else goExpandRunArguments(project, compileIntent.flags)
        if (!tool) validateGoRunOverrides(kind, runFlags)
        val selectedFlags = if (tool) emptyList() else invocation.flags(if (test) GoCommandIntent.TEST else GoCommandIntent.BUILD) + runFlags
        if (!tool) validateGoCompileFlags(kind, selectedFlags)
        val runtimeCwd = if (!tool && !test && !buildOnly && runtimeDirectory.isNotBlank())
            resolved.cwd.resolve(goExpandRunPath(project, runtimeDirectory)).normalize() else resolved.cwd
        require(Files.isDirectory(runtimeCwd)) { "Runtime working directory does not exist" }
        val tuning = if (test) goTestTuning(testCount, testTimeout) else emptyList()
        val testOptions = when {
            !test -> emptyList()
            coverage && testMode == GoTestMode.FUZZ -> listOf("-run=" + goCoverageCorpusPattern(pattern)) + tuning
            else -> goTestOptions(testMode, pattern, includeTests, fuzzTime) + tuning
        }
        val argv = if (tool || !test && buildOnly) emptyList() else goExpandRunArguments(project, arguments)
        if (test) {
            validateGoTestBinaryArguments(argv)
            validateGoTestTuning(tuning, selectedFlags + argv)
            validateGoTestShards(local.testShards, resolved.arguments, pattern)
        }
        val runtimeEnv = if (!tool && !test && !buildOnly) mergeGoRunEnvironment(invocation.environment, GoToolchain.expandParent(local.runtimeEnvironment, invocation.environment)) else invocation.environment
        val testFiles = if (test && targetKind == GoTargetKind.FILES) resolved.arguments.map { Path.of(it) } else emptyList()
        val directories = if (coverage && test && targetKind == GoTargetKind.DIRECTORY)
            goCoverageDirectories(resolved.cwd.toRealPath(), members) else emptyList()
        return GoNativeInvocationPlan(kind, invocation, resolved.cwd, if (testFiles.isEmpty()) resolved.arguments else listOf("."), selectedFlags, argv,
            coveragePolicy = if (coverage) coveragePolicy ?: GoCoverageSettings.policy() else GoCoveragePolicy(),
            testFiles = testFiles, coverageDirectories = directories, replayCorpus = coverage && test && testMode == GoTestMode.FUZZ,
            runAfterBuild = !test && !tool && !buildOnly, runtimeCwd = runtimeCwd, runtimeEnvironment = runtimeEnv,
            output = if (tool) "" else goExpandRunPath(project, compileIntent.output), testOptions = testOptions, benchmarkMode = test && testMode == GoTestMode.BENCHMARK,
            delveSelection = goDelveSelection(projectConfig.delveSelection, run = local.delveSelection), outputKind = compileIntent.outputKind, replaceOutput = compileIntent.replaceOutput,
            replacementConsent = local.replacementConsent, pickedPackage = picked, testTuning = tuning, testShards = if (test) local.testShards else emptyList())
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
    private val original = configuration
    private val draftRevision = GoRunDraftRevision()
    private val runProject = configuration.project
    private fun ownedDirectoryField(): TextFieldWithBrowseButton = object : TextFieldWithBrowseButton(null as java.awt.event.ActionListener?, this) {
        init {
            val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor()
            addBrowseFolderListener(runProject, descriptor, com.intellij.openapi.ui.TextComponentAccessor.TEXT_FIELD_WHOLE_TEXT)
            installPathCompletion(descriptor, this@GoRunEditor)
        }
    }
    private fun isLiveTemplate(s: GoExecutionConfiguration): Boolean = s === original &&
        !runProject.isDisposed && s.factory?.let { factory ->
            RunManager.getInstanceIfCreated(runProject)?.getConfigurationTemplate(factory)?.configuration === s
        } == true
    private val editingTemplate by lazy { isLiveTemplate(original) }
    private val kind = configuration.kind
    private val profileFlag = JBTextField(22).apply { accessibleContext.accessibleName = "Application profile flag" }
    private val traceFlag = JBTextField(22).apply { accessibleContext.accessibleName = "Application trace flag" }
    private val profileKind = JComboBox(GoProfileKind.entries.toTypedArray())
    private val coverageFields = GoCoverageFields()
    private val goFragments = linkedMapOf<String, SettingsEditorFragment<GoExecutionConfiguration, JComponent>>()
    private fun visible(id: String) = goFragments.getValue(id).isSelected
    private val tool = kind == GoExecutionKind.TOOL
    private val test = kind == GoExecutionKind.TEST
    private val targetKind = JComboBox(GoTargetKind.entries.toTypedArray())
    private val target = JBTextField(34).apply { accessibleContext.accessibleName = if (tool) "Go command input" else "Go target input" }
    private val targetPicker = JButton("Choose…")
    private val targetDirectory = ownedDirectoryField().apply { textField.accessibleContext.accessibleName = "Go target directory" }
    private val targetCards = JPanel(CardLayout())
    private val directory = ownedDirectoryField()
    private var pickedPackage: GoPickedPackage? = null
    private val pickedPackageStatus = GoComment().apply { isVisible = false }
    private fun setPickedPackage(value: GoPickedPackage?) {
        pickedPackage = value
        pickedPackageStatus.isVisible = value != null
        pickedPackageStatus.text = if (value == null) "" else "Observed package identity will be checked at execution."
    }
    private val resolvedDirectory = JBTextField(20).apply {
        isEditable = false
        isOpaque = false
        border = com.intellij.util.ui.JBUI.Borders.empty()
        accessibleContext.accessibleName = "Resolved working directory"
    }
    private var cwdRevision = 0L
    private var cwdBusy = false
    private var cwdDisposed = false
    private var cwdPending = false
    private var cwdUnsubscribe: (() -> Unit)? = null
    private val cwdTimer = Timer(180) { resolveDirectoryPreview() }.apply { isRepeats = false }
    private fun previewValues(): List<String> = if (!tool && targetKind.selectedItem == GoTargetKind.DIRECTORY)
        listOf(goExpandRunPath(runProject, targetDirectory.text)) else goExpandRunArguments(runProject, target.text.trim())
    private fun refreshDirectoryPreview() {
        if (cwdDisposed || runProject.isDisposed) return
        val applies = tool || goRunBaseApplies(targetKind.selectedItem as GoTargetKind, runCatching { previewValues() }.getOrDefault(emptyList()))
        directory.isEnabled = applies; directory.textField.isEnabled = applies
        cwdRevision++; cwdPending = true
        resolvedDirectory.text = "Resolving…"
        cwdTimer.restart()
    }
    private fun resolveDirectoryPreview() {
        if (cwdDisposed || runProject.isDisposed || cwdBusy || !cwdPending) return
        cwdPending = false
        val revision = cwdRevision
        val base = goAbsoluteHostPath(runProject.basePath)
        val values = runCatching { previewValues() }.getOrNull()
        if (base == null || values == null) { resolvedDirectory.text = "No valid local target"; return }
        val explicit = goExpandRunPath(runProject, directory.text)
        val members = runProject.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot?.currentContexts?.flatMap { it.members }.orEmpty().distinct()
        val mode = targetKind.selectedItem as GoTargetKind
        val buildOnly = !tool && !test && goFragments["go.runtime"]?.isSelected == true && !run.isSelected
        cwdBusy = true
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = try { goResolveRunTarget(kind, base, explicit, members, mode, values, buildOnly).cwd.toString() }
                catch (_: IllegalArgumentException) { "Unresolved — check target and working directory" }
                catch (_: java.io.IOException) { "Unresolved — target is unavailable" }
                catch (_: SecurityException) { "Unresolved — target is inaccessible" }
            SwingUtilities.invokeLater {
                cwdBusy = false
                if (!cwdDisposed && !runProject.isDisposed) {
                    if (revision == cwdRevision) { resolvedDirectory.text = result; resolvedDirectory.caretPosition = 0 }
                    if (cwdPending) cwdTimer.restart()
                }
            }
        }
    }
    private val flags = JBTextField(34).apply { accessibleContext.accessibleName = "Go flags" }
    private val args = JBTextField(34).apply { accessibleContext.accessibleName = if (test) "Test binary arguments" else "Program arguments" }
    private val output = JBTextField(34).apply { accessibleContext.accessibleName = "Go output path" }
    private val outputKind = JComboBox(GoOutputKind.entries.toTypedArray())
    private val replaceOutput = JBCheckBox("Replace existing output files")
    private var replacementConsent = ""
    private fun clearReplacementConsent() { replacementConsent = ""; replaceOutput.isSelected = false }
    private fun confirmReplacement() {
        if (!replaceOutput.isSelected) { clearReplacementConsent(); return }
        val base = goAbsoluteHostPath(runProject.basePath)
        val values = runCatching { previewValues() }.getOrNull()
        val explicit = goExpandRunPath(runProject, directory.text)
        val mode = targetKind.selectedItem as GoTargetKind
        val outputText = goExpandRunPath(runProject, output.text)
        val outputMode = outputKind.selectedItem as GoOutputKind
        val members = runProject.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot?.currentContexts?.flatMap { it.members }.orEmpty().distinct()
        val buildOnly = !test && !run.isSelected
        clearReplacementConsent()
        if (base == null || values == null || outputText.isBlank()) return
        var approval: GoOutputApproval? = null
        val completed = com.intellij.openapi.progress.ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
            approval = runCatching {
                val cwd = goResolveRunTarget(kind, base, explicit, members, mode, values, buildOnly).cwd
                val requested = cwd.resolve(outputText).toAbsolutePath()
                goOutputApproval(requested.toString(), outputMode) { com.intellij.openapi.progress.ProgressManager.checkCanceled() }
            }.getOrNull()
        }, "Resolve Go output destination", true, runProject)
        val candidate = approval
        if (!completed || runProject.isDisposed) return
        if (candidate == null) {
            com.intellij.openapi.ui.Messages.showErrorDialog(runProject, "Cannot resolve the output destination. Check the target, working directory and output path.", "Go Output")
            return
        }
        if (com.intellij.openapi.ui.Messages.showYesNoDialog(runProject,
                "Allow replacement of existing regular files at ${goDisplayNativePath(candidate.destination)}? Consent applies to the current file contents. Changes require new consent.",
                "Confirm Go Output Replacement", com.intellij.openapi.ui.Messages.getQuestionIcon()) == com.intellij.openapi.ui.Messages.YES) {
            replacementConsent = candidate.consent; replaceOutput.isSelected = true
        }
    }
    private val run = JBCheckBox("Run after build", true)
    private val runtimeDirectory = ownedDirectoryField()
    private val sdk = GoSdkSelection(runProject, "Inherit project SDK")
    private val delve = GoDelveEditor(runProject) { GoSettings.delveSelection(runProject) }
    private val policy = GoToolchainField(com.intellij.util.ui.JBUI::scale)
    private val environment = GoEnvironmentEditor(runProject) { GoHost.current().key(it) != "GOTOOLCHAIN" }
    private val sdkPreview = GoSdkPreview(runProject) {
        val selected = if (goFragments["go.sdk"]?.isSelected == true) sdk.selection else ""
        val override = if (goFragments["go.sdk"]?.isSelected == true) runCatching { policy.text }.getOrNull() else ""
        goSdkPreviewInput(runProject, selected, override, run = true,
            runEnvironment = if (goFragments["go.environment"]?.isSelected == true) environment.savedDraft() else emptyMap())
    }
    private val runtimeEnvironment = GoEnvironmentEditor(runProject) { true }
    private val testMode = JComboBox(GoTestMode.entries.toTypedArray())
    private val pattern = JBTextField(34).apply { accessibleContext.accessibleName = "Go test pattern" }
    private val testPicker = JButton("Choose…").apply { accessibleContext.accessibleName = "Choose Go test functions" }
    private val testCount = JBTextField(8).apply { emptyText.text = "Go default"; accessibleContext.accessibleName = "Test count" }
    private val testTimeout = JBTextField(12).apply { emptyText.text = "Go default"; accessibleContext.accessibleName = "Test timeout" }
    private var testShards = emptyList<GoTestShard>()
    private val shardSummary = GoComment().apply { isVisible = false }
    private val clearShards = JButton("Clear per-package test selection").apply { isVisible = false }
    private fun setTestShards(value: List<GoTestShard>) {
        testShards = value
        shardSummary.text = value.joinToString("\n") { "${it.pkg.name}: ${it.names.joinToString(", ")}" }
        shardSummary.isVisible = value.isNotEmpty(); clearShards.isVisible = value.isNotEmpty()
        pattern.isEnabled = value.isEmpty(); testPicker.isEnabled = value.isEmpty()
    }
    private val includeTests = JBCheckBox("Include regular tests")
    private val fuzzTime = JBTextField(20)
    private val share = JBCheckBox("Include portable target and arguments")
    private val bindingWarning = GoComment("Local settings are unavailable. Review SDK, environment and target before resetting the local binding.")
    private val resetBinding = JBCheckBox("Reset local binding")
    init {
        output.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) { clearReplacementConsent() }
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) { clearReplacementConsent() }
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) { clearReplacementConsent() }
        })
        outputKind.addActionListener { clearReplacementConsent() }
        targetKind.addActionListener { clearReplacementConsent(); setPickedPackage(null) }
        replaceOutput.addActionListener { confirmReplacement() }
        // Sharing changes both portable XML and the private local intent. Do
        // not rely solely on the recursive native component watcher, especially
        // for the editor manufactured for a newly copied configuration.
        share.addActionListener { fireEditorStateChanged() }
        testPicker.addActionListener { chooseTestFunctions() }
        clearShards.addActionListener { setTestShards(emptyList()); refreshControls(); fireEditorStateChanged() }
        val cwdChanges = object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) { clearReplacementConsent(); setPickedPackage(null); refreshDirectoryPreview() }
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) { clearReplacementConsent(); setPickedPackage(null); refreshDirectoryPreview() }
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) { clearReplacementConsent(); setPickedPackage(null); refreshDirectoryPreview() }
        }
        listOf(target, targetDirectory.textField, directory.textField).forEach { it.document.addDocumentListener(cwdChanges) }
        Disposer.register(this, Disposable { cwdDisposed = true; cwdTimer.stop(); cwdUnsubscribe?.invoke(); cwdUnsubscribe = null; delve.disposeUi() })
    }
    private fun refreshControls() {
        val dir = !tool && targetKind.selectedItem == GoTargetKind.DIRECTORY
        (targetCards.layout as CardLayout).show(targetCards, if (dir) "directory" else "text")
        targetPicker.isVisible = !tool && !dir
        val enabled = run.isSelected
        runtimeDirectory.isEnabled = enabled; runtimeDirectory.textField.isEnabled = enabled
        runtimeEnvironment.isEnabled = enabled
        runtimeDirectory.isVisible = enabled
        runtimeEnvironment.isVisible = enabled
        args.isVisible = tool || test || enabled
        args.isEnabled = tool || test || enabled
        val mode = testMode.selectedItem
        testPicker.isEnabled = testShards.isEmpty() && mode != GoTestMode.FUZZ && targetKind.selectedItem == GoTargetKind.PACKAGE
        pattern.isEnabled = testShards.isEmpty()
        includeTests.isEnabled = mode == GoTestMode.BENCHMARK
        includeTests.isVisible = includeTests.isEnabled
        fuzzTime.isEnabled = mode == GoTestMode.FUZZ
        fuzzTime.isVisible = fuzzTime.isEnabled
        replaceOutput.isEnabled = !editingTemplate
        refreshDirectoryPreview()
    }
    override fun resetEditorFrom(s: GoExecutionConfiguration) {
        targetKind.selectedItem = s.targetKind
        target.text = if (s.targetKind == GoTargetKind.DIRECTORY && !tool) "" else s.target
        targetDirectory.text = if (s.targetKind == GoTargetKind.DIRECTORY && !tool) s.target else "."
        directory.text = s.directory; flags.text = s.flags; args.text = s.arguments; output.text = s.output
        outputKind.selectedItem = s.outputKind
        replacementConsent = s.local.replacementConsent.takeIf { it.startsWith("v3:") }.orEmpty()
        replaceOutput.isSelected = s.replaceOutput && replacementConsent.isNotBlank()
        runtimeDirectory.text = s.runtimeDirectory; run.isSelected = !s.buildOnly
        sdk.selection = s.local.selection; policy.text = s.local.policy; delve.selection = s.local.delveSelection
        environment.reset(s.local.environment); runtimeEnvironment.reset(s.local.runtimeEnvironment)
        testMode.selectedItem = s.testMode; pattern.text = s.pattern; includeTests.isSelected = s.includeTests; fuzzTime.text = s.fuzzTime
        testCount.text = s.testCount; testTimeout.text = s.testTimeout; setTestShards(s.local.testShards)
        profileFlag.text = s.applicationProfileFlag
        traceFlag.text = s.applicationTraceFlag
        profileKind.selectedItem = s.profileKind
        if (!tool) coverageFields.reset(s.coveragePolicy ?: GoCoverageSettings.policy())
        share.isSelected = s.shareIntent
        bindingWarning.isVisible = s.hasLocalBindingIssue(); resetBinding.isVisible = s.hasLocalBindingIssue(); resetBinding.isSelected = false
        super.resetEditorFrom(s)
        setPickedPackage(s.local.pickedPackage)
        refreshControls(); sdkPreview.refresh()
    }
    override fun applyEditorTo(s: GoExecutionConfiguration) {
        try {
            getFragments() // native lazy fragment construction
            require(!original.hasLocalBindingIssue() || resetBinding.isSelected) { "Review the Go configuration and select Reset local binding in Configuration contents." }
            // Read/validate all visible Go fields before changing the configuration.
            val compileEnv = if (visible("go.environment")) environment.read().toMap() else emptyMap()
            val runtimeEnv = if (!tool && !test && visible("go.runtimeDetails")) {
                if (run.isSelected) runtimeEnvironment.read().toMap() else runtimeEnvironment.savedDraft()
            } else emptyMap()
            if (test || !tool && run.isSelected) goParseRunArguments(args.text)
            val localDraft = GoRunLocalState(if (visible("go.sdk")) sdk.selection else "",
                if (visible("go.sdk")) policy.text.trim() else "", compileEnv, runtimeEnv,
                delveSelection = if (visible("go.debugger")) delve.selection else "", pickedPackage = pickedPackage, testShards = testShards)
            val nextOutput = if (!tool && visible("go.build")) output.text else ""
            val nextOutputKind = if (!tool && visible("go.build")) outputKind.selectedItem as GoOutputKind else GoOutputKind.FILE
            val templateApply = isLiveTemplate(s)
            if (templateApply && !runProject.isDefault) require(GoSettings.hasLocalProjectIdentity(runProject)) { "No local project descriptor identity for Go templates" }
            val nextReplace = !templateApply && !editingTemplate && !tool && visible("go.build") && nextOutput.isNotBlank() && replaceOutput.isSelected
            val consent = if (nextReplace) replacementConsent.also {
                require(it.startsWith("v3:")) { "Confirm the resolved output destination before allowing replacement." }
            } else ""
            fun populate(s: GoExecutionConfiguration) {
                s.targetKind = targetKind.selectedItem as GoTargetKind
                s.target = if (!tool && s.targetKind == GoTargetKind.DIRECTORY) targetDirectory.text else target.text.trim()
                s.directory = directory.text
                s.flags = if (!tool && visible("go.build")) flags.text else ""
                s.output = nextOutput
                s.outputKind = nextOutputKind
                s.replaceOutput = nextReplace
                s.arguments = if (test || !tool && visible("go.runtime")) args.text else ""
                s.runtimeDirectory = if (!tool && !test && visible("go.runtimeDetails")) runtimeDirectory.text else ""
                s.buildOnly = !tool && !test && visible("go.runtime") && !run.isSelected
                s.testMode = testMode.selectedItem as GoTestMode; s.pattern = pattern.text; s.includeTests = includeTests.isSelected; s.fuzzTime = fuzzTime.text
                s.testCount = testCount.text.trim(); s.testTimeout = testTimeout.text.trim()
                if (test) {
                    val tuning = goTestTuning(s.testCount, s.testTimeout)
                    validateGoTestTuning(tuning, goParseRunArguments(s.flags) + goParseRunArguments(s.arguments))
                    if (testShards.isNotEmpty()) {
                        require(s.testMode == GoTestMode.TEST && s.targetKind == GoTargetKind.PACKAGE && s.output.isBlank() && !share.isSelected && pickedPackage == null) {
                            "Clear the per-package test selection before changing its execution mode or sharing"
                        }
                        validateGoTestShards(testShards, goParseRunArguments(s.target), s.pattern)
                    }
                }
                s.applicationProfileFlag = if (!test && !tool && visible("go.profiling")) profileFlag.text.trim() else ""
                s.applicationTraceFlag = if (!test && !tool && visible("go.tracing")) traceFlag.text.trim() else ""
                if (s.applicationProfileFlag.isNotEmpty()) GoApplicationProfile(s.applicationProfileFlag)
                if (s.applicationTraceFlag.isNotEmpty()) GoApplicationProfile(s.applicationTraceFlag)
                s.profileKind = if (test && visible("go.profiling")) profileKind.selectedItem as GoProfileKind else GoProfileKind.CPU
                s.coveragePolicy = if (!tool && visible("go.coverage")) coverageFields.value() else null
                s.shareIntent = share.isSelected
                s.captureEditorIntent(original, localDraft.copy(replacementConsent = consent), resetBinding.isSelected, draftRevision::revision)
            }
            // The live template has a separate local store. Validate a detached
            // draft before touching either the live intent or that store. Empty
            // template targets are legitimate defaults, not executable targets.
            if (editingTemplate || templateApply) {
                val candidate = s.clone() as GoExecutionConfiguration
                populate(candidate)
                candidate.validateFields(allowEmptyTemplateTarget = true)
            }
            super.applyEditorTo(s)
            populate(s)
            if (templateApply && isLiveTemplate(s)) s.persistTemplateLocal()
        } catch (e: IllegalArgumentException) { throw ConfigurationException(e.message ?: "Invalid Go execution settings") }
    }
    private fun chooseTestFunctions() {
        val mode = testMode.selectedItem as GoTestMode
        if (mode == GoTestMode.FUZZ || targetKind.selectedItem != GoTargetKind.PACKAGE || testShards.isNotEmpty()) return
        val values = runCatching { previewValues() }.getOrNull() ?: return
        val cwd = goExpandRunPath(runProject, directory.text)
        val chosen = goChooseTestFunctions(runProject, testPicker, values, cwd, pickedPackage, mode) ?: return
        target.text = ParametersListUtil.join(listOf(chosen.pkg.name))
        if (directory.text.isBlank()) directory.text = chosen.pkg.directory
        setPickedPackage(chosen.pkg)
        pattern.text = chosen.pattern
        fireEditorStateChanged()
    }
    private fun chooseTarget() {
        if (targetKind.selectedItem == GoTargetKind.FILES) {
            val descriptor = com.intellij.openapi.fileChooser.FileChooserDescriptor(true, false, false, false, false, true)
                .withTitle("Choose Go source files")
            val files = com.intellij.openapi.fileChooser.FileChooser.chooseFiles(descriptor, runProject, null)
            if (files.isEmpty()) return
            if (files.any { !it.isInLocalFileSystem || it.isDirectory || it.extension != "go" || it.name.endsWith("_test.go") != test } ||
                files.map { it.parent }.distinct().size != 1) {
                com.intellij.openapi.ui.Messages.showErrorDialog(runProject, if (test) "Select _test.go files from one local directory." else "Select non-test Go source files from one local directory.", "Go Target")
                return
            }
            val paths = files.mapNotNull { runCatching { it.toNioPath().toString() }.getOrNull() }
            if (paths.size == files.size) target.text = ParametersListUtil.join(paths)
            return
        }
        val synchronizer = runProject.getServiceIfCreated(GoLibrarySynchronizer::class.java)
        val choice = GoPackagePicker(runProject, targetPicker, synchronizer) { candidate ->
            val previous = goExpandRunPath(runProject, directory.text)
            previous.isBlank() || previous == candidate.cwd.toString() ||
                com.intellij.openapi.ui.Messages.showYesNoDialog(runProject,
                    "Use the selected package's observed working directory ${goDisplayNativePath(candidate.cwd)} instead of the current one?",
                    "Choose Go Package Context", com.intellij.openapi.ui.Messages.getQuestionIcon()) == com.intellij.openapi.ui.Messages.YES
        }.choose() ?: return
        target.text = ParametersListUtil.join(listOf(choice.name)); directory.text = choice.cwd.toString()
        setPickedPackage(GoPickedPackage(choice.name, choice.cwd.toString(), choice.workspace?.toString().orEmpty()))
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
        // The native combo preferred width can elide Directory at fractional scale.
        // Leave room for the arrow and padding inline, use the row when stacked.
        fun pathField(selector: JComboBox<*>, value: JComponent) = GoAdaptivePair(selector, value,
            gap = { com.intellij.util.ui.JBUI.scale(6) },
            minimumSecond = { com.intellij.util.ui.JBUI.scale(140) },
            firstColumn = {
                val metrics = selector.getFontMetrics(selector.font)
                (0 until selector.itemCount).maxOf { metrics.stringWidth(selector.getItemAt(it).toString()) } +
                    com.intellij.util.ui.JBUI.scale(52)
            })
        targetCards.add(GoValueAction(target, targetPicker, com.intellij.util.ui.JBUI::scale), "text"); targetCards.add(targetDirectory, "directory")
        targetPicker.addActionListener { chooseTarget() }
        target.emptyText.text = if (tool) "Example: version or mod tidy" else "Import path, pattern or quoted source files"
        fragment("go.target", "Go target", required = true) {
            if (tool) field("Go command", targetCards, "Arguments after go; no shell")
            else field("Target", pathField(targetKind, targetCards),
                if (test) "Directory runs recursive tests. Files includes selected _test.go files and active package sources."
                else "Directory builds one package. Files builds non-test sources in one directory.")
            field("Working directory", directory, "Compile directory for packages; base for relative directory or file targets.")
            field("Resolved directory", resolvedDirectory, "Actual Go command directory and base for relative output.")
            if (!tool) full(pickedPackageStatus)
        }
        if (!tool) {
            // Primary execution controls precede optional machine-local tools.
            if (test) {
                fragment("go.test", "Test options", required = true) {
                    field("Test mode", testMode); field("Pattern", GoValueAction(pattern, testPicker, com.intellij.util.ui.JBUI::scale), "Choose observed functions or enter a Go test, benchmark or fuzz pattern.")
                    full(shardSummary); full(clearShards)
                    field("Count", testCount, "Empty inherits Go defaults; a positive integer repeats each test.")
                    field("Timeout", testTimeout, "Go duration, e.g. 2m. 0 disables the timeout. Empty inherits.")
                    full(GoComment("Race detector follows Project Structure → Build to keep package resolution consistent."))
                    full(includeTests); field("Fuzz duration", fuzzTime, "Run generates inputs for this duration or count. Debug replays seeds and saved inputs only. Use a Fuzz name or FuzzName/case.")
                    field("Test binary arguments", args, "Arguments after -args; mode-owned flags cannot be repeated")
                }
            } else {
                fragment("go.runtime", "Run after build and runtime options", required = true) {
                    full(run); field("Program arguments", args, "Double quotes preserve spaces and empty arguments")
                }
            }
            if (test) fragment("go.profiling", "Go Profiling", selected = { it.profileKind != GoProfileKind.CPU }) {
                field("Profile type", profileKind, "Profile one package or selected test files. Default is CPU.")
            } else fragment("go.profiling", "Go Profiling", selected = { it.applicationProfileFlag.isNotEmpty() }) {
                field("Application profile flag", profileFlag, "Example: -cpuprofile. Profile Go passes -flag=path to a program that writes binary pprof.")
            }
            if (!test) fragment("go.tracing", "Go Tracing", selected = { it.applicationTraceFlag.isNotEmpty() }) {
                field("Application trace flag", traceFlag, "Example: -trace. Trace Go passes -flag=path to a program that writes runtime/trace data.")
            }
            fragment("go.coverage", "Go Coverage", selected = { it.coveragePolicy != null }) { coverageFields.addTo(this) }
            fragment("go.build", "Build options", selected = { it.flags.isNotBlank() || it.output.isNotBlank() || it.outputKind != GoOutputKind.FILE || it.replaceOutput }) {
                field("Go flags", flags, "Use -name=value. Set resolution flags in Go Project Structure.")
                field("Output", pathField(outputKind, output),
                    "Empty uses native build-only output or an owned temporary binary.")
                full(withGoHelp(replaceOutput, "Local consent applies to the confirmed destination and unchanged regular files. Target or output changes require confirmation again."))
            }
            if (!test) fragment("go.runtimeDetails", "Runtime directory and environment", selected = { it.runtimeDirectory.isNotBlank() || it.local.runtimeEnvironment.isNotEmpty() }) {
                field("Runtime directory", runtimeDirectory, "Empty uses compile working directory")
                field("Runtime environment", runtimeEnvironment, "Local overrides for the binary only")
            }
        }
        fragment("go.effectiveSdk", "Effective Go SDK", required = true) { full(sdkPreview.component) }
        fragment("go.sdk", "SDK and toolchain overrides", selected = { it.local.selection.isNotBlank() || it.local.policy.isNotBlank() }) {
            field("SDK override", sdk, "Empty inherits the project SDK")
            field("Toolchain policy", policy, GO_TOOLCHAIN_HELP)
        }
        fragment("go.environment", "Environment variables", selected = { it.local.environment.isNotEmpty() }) {
            field("Compile / tool environment", environment, "Absent = inherit; Value may be empty; Unset removes the variable. Local only.")
        }
        fragment("go.debugger", "Debugger / Delve", selected = { it.local.delveSelection.isNotBlank() }) { full(delve) }
        fragment("go.share", "Configuration contents", required = true) {
            full(withGoHelp(share, "Off: target, paths, flags and arguments are stored on this machine only. On: include them in the configuration XML. The IDE's Store as project file option controls the XML location. SDK, environment and replacement approval always stay local. Never put secrets in exported fields or names."))
            full(bindingWarning); full(resetBinding)
        }
        sdk.onChanged { sdkPreview.refresh() }; policy.onChanged { sdkPreview.refresh() }
        environment.addChangeListener { sdkPreview.refresh() }
        environment.addHierarchyListener { if (it.changeFlags and java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) sdkPreview.refresh() }
        // Native fragment selection changes the effective override even when its draft survives.
        sdk.addHierarchyListener { if (it.changeFlags and java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) sdkPreview.refresh() }
        if (cwdUnsubscribe == null) cwdUnsubscribe = runProject.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.observe { refreshDirectoryPreview() }
        targetKind.addActionListener { refreshControls() }; run.addActionListener { clearReplacementConsent(); refreshControls() }; testMode.addActionListener { refreshControls() }
        refreshControls()
        return goFragments.values.toList() + createLogGroupFragment()
    }
}
/** Executes a transient build-only configuration, never mutating the selected Run configuration. */
class GoBuildAction : DumbAwareAction() {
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
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = contextProject(e) ?: return
        if (!isDedicatedGoProject(project)) return
        val manager = RunManager.getInstance(project)
        val factory = ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java).configurationFactories.first()
        val selected = (manager.selectedConfiguration?.configuration as? GoExecutionConfiguration)?.takeIf { it.isBuildConfiguration() }
        val settings = manager.createConfiguration("Go Build", factory)
        val configuration = settings.configuration as GoExecutionConfiguration
        if (selected?.hasLocalBindingIssue() == true || configuration.hasLocalBindingIssue()) {
            NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                .createNotification("Review the missing local Go settings before building.", NotificationType.WARNING).notify(project)
            return
        }
        if (selected != null) {
            configuration.applyBuildIntent(selected.buildIntent())
            configuration.editLocal(selected.local)
            configuration.inheritReplacementOrigin(selected)
            configuration.buildOnly = true
            if (runCatching { configuration.validateFields() }.isFailure) {
                NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                    .createNotification("Correct the selected Go Build configuration first.", NotificationType.WARNING).notify(project)
                return
            }
            configuration.beforeRunTasks = selected.beforeRunTasks.map { it.clone() }
        } else {
            val members = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot?.currentContexts
                ?.flatMap { it.members }?.distinct().orEmpty()
            val context = when {
                members.size == 1 -> members.single()
                members.size > 1 -> JOptionPane.showInputDialog(e.getData(com.intellij.openapi.actionSystem.PlatformDataKeys.CONTEXT_COMPONENT) ?: java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow, "Choose a Go module to build", "Go Build",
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
