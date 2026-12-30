package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.roots.ProjectFileIndex

internal fun goContextTarget(project: com.intellij.openapi.project.Project, file: com.intellij.openapi.vfs.VirtualFile, tests: Boolean, requireSource: Boolean = false): GoContextPackage? {
    if (!isLocalProject(project) || !TrustedProjects.isProjectTrusted(project)) return null
    if (!file.isValid || !file.isInLocalFileSystem || !ProjectFileIndex.getInstance(project).isInContent(file)) return null
    if (!file.isDirectory && !isGoTextMateSource(file)) return null
    if (!tests && file.name.endsWith("_test.go")) return null
    val directory = if (file.isDirectory) file else file.parent ?: return null
    val path = goAbsoluteHostPath(directory.path)?.normalize() ?: return null
    val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: return null
    val snapshot = sync.snapshot
    if (!sync.packagesCurrent() || snapshot.status !in setOf(GoResolutionStatus.RESOLVED, GoResolutionStatus.PARTIAL)) return null
    val candidates = snapshot.currentContexts.asSequence().filter { path in it.mainPackageNames && (!requireSource || file.name in it.mainSourceFiles[path].orEmpty()) }.flatMap { context ->
        context.mainPackages.asSequence().filter { it.value == path }.map { (name, dir) ->
            GoContextPackage(name, dir, context.key, context.workspace, context.mainPackageNames[dir].orEmpty(), name in context.mainTestPackages)
        }
    }.toList()
    return goContextPackage(path, candidates, !tests).takeIf { sync.snapshot === snapshot && sync.packagesCurrent() }
}


internal fun goRunContextPackage(project: com.intellij.openapi.project.Project, selected: GoContextPackage, tests: Boolean,
                                 mode: GoTestMode = GoTestMode.TEST, functions: List<String> = emptyList(), reuse: Boolean = false,
                                 executor: com.intellij.execution.Executor = DefaultRunExecutor.getRunExecutorInstance()) {
    val manager = RunManager.getInstance(project)
    val type = if (tests) ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java)
        else ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java)
    val title = if (!tests) "Go Run" else if (mode == GoTestMode.BENCHMARK) "Go Benchmark" else "Go Test"
    val selection = GoRunSelection(selected, tests, mode, functions)
    // Reuse the selected matching configuration, or the sole exact match. Do
    // not overwrite user options or arbitrarily choose among multiple matches.
    if (reuse) {
        val matches = manager.allSettings.filter { setting ->
            (setting.configuration as? GoExecutionConfiguration)?.let(selection::matches) == true
        }
        val existing = manager.selectedConfiguration?.takeIf { it in matches } ?: matches.singleOrNull()
        if (existing != null) {
            manager.selectedConfiguration = existing
            ProgramRunnerUtil.executeConfiguration(existing, executor)
            return
        }
    }
    val name = manager.suggestUniqueName("$title: ${functions.singleOrNull() ?: selected.importPath}", type)
    val settings = manager.createConfiguration(name, type.configurationFactories.first())
    val config = settings.configuration as GoExecutionConfiguration
    if (!selection.configure(config)) {
        NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
            .createNotification("Correct the Go configuration template before running this package.", NotificationType.WARNING).notify(project)
        return
    }
    settings.storeInLocalWorkspace()
    manager.setTemporaryConfiguration(settings)
    manager.selectedConfiguration = settings
    ProgramRunnerUtil.executeConfiguration(settings, executor)
}

/** Shared configuration intent for the native gutter and context producer.
 * Neither matching nor preparing a detached template writes local storage. */
internal data class GoRunSelection(val target: GoContextPackage, val tests: Boolean, val mode: GoTestMode,
                                   val functions: List<String>) {
    private val pattern = if (functions.isEmpty()) "" else goExactTestPattern(functions)
    private val picked = GoPickedPackage(target.importPath, target.directory.toString(), target.workspace?.toString().orEmpty())
    private val kind = if (tests) GoExecutionKind.TEST else GoExecutionKind.BUILD
    val name: String
        get() {
            val title = if (!tests) "Go Run" else if (mode == GoTestMode.BENCHMARK) "Go Benchmark" else "Go Test"
            return "$title: ${functions.singleOrNull() ?: target.importPath}"
        }

    fun matches(cfg: GoExecutionConfiguration): Boolean =
        pattern != null && cfg.kind == kind && !cfg.hasLocalBindingIssue() && cfg.targetKind == GoTargetKind.PACKAGE &&
            cfg.target == target.importPath && cfg.directory == target.directory.toString() &&
            !cfg.buildOnly && !cfg.includeTests && cfg.local.pickedPackage == picked && cfg.local.testShards.isEmpty() &&
            (!tests || cfg.testMode == mode && cfg.pattern == pattern) && runCatching { cfg.validateFields() }.isSuccess

    fun configure(cfg: GoExecutionConfiguration): Boolean {
        if (pattern == null || cfg.kind != kind || cfg.hasLocalBindingIssue()) return false
        cfg.targetKind = GoTargetKind.PACKAGE
        cfg.target = target.importPath
        cfg.directory = target.directory.toString()
        cfg.buildOnly = false
        cfg.testMode = mode
        cfg.pattern = pattern
        cfg.includeTests = false
        cfg.fuzzTime = ""
        cfg.output = ""
        cfg.outputKind = GoOutputKind.FILE
        cfg.replaceOutput = false
        cfg.shareIntent = false
        cfg.captureIntent(cfg.local.copy(replacementConsent = "", testShards = emptyList(), pickedPackage = picked))
        return runCatching { cfg.validateFields() }.isSuccess
    }
}

/** Explicit package-level actions in the native editor and Project View menus. */
open class GoContextRunAction(private val tests: Boolean, private val coverage: Boolean = false) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    private fun target(e: AnActionEvent): GoContextPackage? {
        val project = e.project ?: return null
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return null
        if (e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.size?.let { it != 1 } == true) return null
        return goContextTarget(project, file, tests)
    }
    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = target(e) != null }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val selected = target(e) ?: return
        if (coverage) goRunContextPackage(project, selected, tests, reuse = true, executor = goCoverageExecutor() ?: return)
        else goRunContextPackage(project, selected, tests)
    }
}

class GoRunPackageAction : GoContextRunAction(false)
class GoTestPackageAction : GoContextRunAction(true)

class GoCoveragePackageAction : GoContextRunAction(false, true)
class GoCoverageTestsAction : GoContextRunAction(true, true)

class GoCoverageFilesAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private fun files(e: AnActionEvent): List<String>? {
        val project = e.project ?: return null
        val files = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList()
            ?: listOf(e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return null)
        if (files.size !in 1..256 || files.any { it.isDirectory || !it.name.endsWith("_test.go") } ||
            files.map { it.parent }.distinct().size != 1) return null
        val selected = files.map { goContextTarget(project, it, true, requireSource = true) ?: return null }
        if (selected.distinct().size != 1) return null
        return files.map { it.path }
    }

    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = files(e) != null }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val paths = files(e) ?: return
        val executor = goCoverageExecutor() ?: return
        val manager = RunManager.getInstance(project)
        val type = ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java)
        val name = manager.suggestUniqueName("Go Test: ${paths.first().substringAfterLast('/')}" +
            if (paths.size == 1) "" else " +${paths.size - 1}", type)
        val settings = manager.createConfiguration(name, type.configurationFactories.first())
        val config = settings.configuration as GoExecutionConfiguration
        config.targetKind = GoTargetKind.FILES
        config.target = com.intellij.util.execution.ParametersListUtil.join(paths)
        config.testMode = GoTestMode.TEST
        config.pattern = ""
        config.output = ""
        config.replaceOutput = false
        config.shareIntent = false
        config.captureIntent(config.local.copy(pickedPackage = null, testShards = emptyList(), replacementConsent = ""))
        settings.storeInLocalWorkspace()
        manager.setTemporaryConfiguration(settings)
        manager.selectedConfiguration = settings
        ProgramRunnerUtil.executeConfiguration(settings, executor)
    }
}

class GoSwitchTestSourceAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private fun candidates(project: com.intellij.openapi.project.Project, file: com.intellij.openapi.vfs.VirtualFile): List<String> {
        if (file.isDirectory) return emptyList()
        val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: return emptyList()
        val snapshot = sync.snapshot
        val target = goContextTarget(project, file, tests = true, requireSource = true) ?: return emptyList()
        val context = snapshot.currentContexts.singleOrNull { it.key == target.context } ?: return emptyList()
        if (sync.snapshot !== snapshot || !sync.packagesCurrent()) return emptyList()
        return goTestCounterparts(file.name, context.mainSourceFiles[target.directory].orEmpty())
    }

    override fun update(e: AnActionEvent) {
        val project = e.project
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        e.presentation.isEnabledAndVisible = project != null && file != null && candidates(project, file).isNotEmpty()
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val source = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val url = source.url
        val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: return
        val snapshot = sync.snapshot
        val rows = candidates(project, source)
        fun open(name: String) {
            if (project.isDisposed || !source.isValid || source.url != url || sync.snapshot !== snapshot ||
                name !in candidates(project, source)) return
            val target = source.parent?.findChild(name) ?: return
            if (goContextTarget(project, target, tests = true, requireSource = true) == null) return
            com.intellij.openapi.fileEditor.OpenFileDescriptor(project, target).navigate(true)
        }
        if (rows.size == 1) open(rows.single())
        else if (rows.isNotEmpty()) com.intellij.openapi.ui.popup.JBPopupFactory.getInstance().createPopupChooserBuilder(rows)
            .setTitle(if (source.name.endsWith("_test.go")) "Go sources" else "Go tests")
            .setItemChosenCallback { open(it) }.createPopup().showInBestPositionFor(e.dataContext)
    }
}
