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

/** Explicit package-level actions in the native editor and Project View menus.
 * No RPC, process start or filesystem traversal during action updates. */
open class GoContextRunAction(private val tests: Boolean) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private fun target(e: AnActionEvent): GoContextPackage? {
        val project = e.project ?: return null
        if (!isLocalProject(project) || !TrustedProjects.isProjectTrusted(project)) return null
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return null
        if (e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.size?.let { it != 1 } == true ||
            !file.isValid || !file.isInLocalFileSystem || !ProjectFileIndex.getInstance(project).isInContent(file)) return null
        if (!file.isDirectory && !isGoTextMateSource(file)) return null
        if (!tests && file.name.endsWith("_test.go")) return null
        val directory = if (file.isDirectory) file else file.parent ?: return null
        val path = goAbsoluteHostPath(directory.path)?.normalize() ?: return null
        val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: return null
        val snapshot = sync.snapshot
        if (!sync.packagesCurrent() || snapshot.status !in setOf(GoResolutionStatus.RESOLVED, GoResolutionStatus.PARTIAL)) return null
        val candidates = snapshot.currentContexts.asSequence().filter { path in it.mainPackageNames }.flatMap { context ->
            context.mainPackages.asSequence().filter { it.value == path }.map { (name, dir) ->
                GoContextPackage(name, dir, context.key, context.workspace, context.mainPackageNames[dir].orEmpty(), name in context.mainTestPackages)
            }
        }.toList()
        return goContextPackage(path, candidates, !tests).takeIf { sync.snapshot === snapshot && sync.packagesCurrent() }
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = target(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val selected = target(e) ?: return
        val manager = RunManager.getInstance(project)
        val type = if (tests) ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java)
            else ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java)
        val title = if (tests) "Go Test" else "Go Run"
        val name = manager.suggestUniqueName("$title: ${selected.importPath}", type)
        val settings = manager.createConfiguration(name, type.configurationFactories.first())
        val config = settings.configuration as GoExecutionConfiguration
        if (config.hasLocalBindingIssue()) {
            NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                .createNotification("Review the Go configuration template before running.", NotificationType.WARNING).notify(project)
            return
        }
        config.targetKind = GoTargetKind.PACKAGE
        // The observed import path is a single argv value; Go paths cannot contain whitespace.
        config.target = selected.importPath
        config.directory = selected.directory.toString()
        config.buildOnly = false
        config.testMode = GoTestMode.TEST
        config.pattern = ""
        config.includeTests = false
        config.fuzzTime = ""
        config.output = ""
        config.outputKind = GoOutputKind.FILE
        config.replaceOutput = false
        config.shareIntent = false
        config.captureIntent(config.local.copy(replacementConsent = "", pickedPackage = GoPickedPackage(
            selected.importPath, selected.directory.toString(), selected.workspace?.toString().orEmpty())))
        if (runCatching { config.validateFields() }.isFailure) {
            NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                .createNotification("Correct the Go configuration template before running this package.", NotificationType.WARNING).notify(project)
            return
        }
        settings.storeInLocalWorkspace()
        manager.setTemporaryConfiguration(settings)
        manager.selectedConfiguration = settings
        ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance())
    }
}

class GoRunPackageAction : GoContextRunAction(false)
class GoTestPackageAction : GoContextRunAction(true)
