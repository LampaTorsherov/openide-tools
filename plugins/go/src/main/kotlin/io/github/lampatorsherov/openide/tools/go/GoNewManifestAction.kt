package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.LangDataKeys
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.WindowManager
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

open class GoNewManifestAction(private val workspace: Boolean = false) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    private val filename get() = if (workspace) "go.work" else "go.mod"
    private fun allowed(project: Project, dir: VirtualFile) = !project.isDisposed && TrustedProjects.isProjectTrusted(project) && dir.isValid && dir.isDirectory &&
        dir.isInLocalFileSystem && dir.isWritable && ProjectFileIndex.getInstance(project).isInContent(dir) && dir.findChild(filename) == null
    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible = project != null && isLocalProject(project) && isGoProject(project) &&
            e.getData(LangDataKeys.IDE_VIEW)?.directories.orEmpty().any { allowed(project, it.virtualFile) }
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val view = e.getData(LangDataKeys.IDE_VIEW) ?: return
        val directory = view.getOrChooseDirectory() ?: return
        val dir = directory.virtualFile
        if (!allowed(project, dir)) return
        // Bind native prompts to the originating UI or this project's own frame.
        // A project-only Messages call can use the platform's most recently
        // focused window, which need not belong to this action's project.
        val contextComponent = e.getData(PlatformDataKeys.CONTEXT_COMPONENT)
        fun prompt(message: String, title: String, initial: String): String? {
            if (project.isDisposed) return null
            val owner = contextComponent?.takeIf { it.isShowing }
                ?: WindowManager.getInstance().getFrame(project)?.takeIf { it.isShowing }
            return if (owner != null) Messages.showInputDialog(owner, message, title, null, initial, null)
                else Messages.showInputDialog(project, message, title, null, initial, null)
        }
        val module = if (workspace) "" else {
            val input = prompt("Module path (no workspace membership will be changed)", "New Go Module", dir.name) ?: return
            goNewModulePath(input, "") ?: run { Messages.showErrorDialog(project, "Invalid module path", "New Go Module"); return }
        }
        val directive = prompt("Go directive (empty uses the installed SDK version)",
            if (workspace) "New Go Workspace File" else "New Go Module", "") ?: return
        val kind = if (workspace) GoProjectKind.WORKSPACE else GoProjectKind.MODULE
        val configuration = runCatching { GoSettings.projectConfiguration(project) }.getOrNull() ?: return
        object : Task.Backgroundable(project, "Validate $filename creation", true) {
            private var content: String? = null
            private var error = "Invalid Go directive or SDK"
            override fun run(indicator: ProgressIndicator) {
                if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
                val path = goAbsoluteHostPath(dir.path) ?: return
                if (Files.exists(path.resolve(filename), NOFOLLOW_LINKS)) { error = "$filename already exists"; return }
                val explicit = directive.trim()
                val value = if (explicit.isNotEmpty()) explicit else {
                    val invocation = GoToolchain.invocation(configuration, checkCanceled = indicator::checkCanceled) ?: return
                    if (!TrustedProjects.isProjectTrusted(project)) return
                    val home = resolveGoSdkHome(Path.of(invocation.executable), null, GoHost.current().executableSuffix) ?: return
                    SdkType.findInstance(GoSdkType::class.java).getVersionString(home.toString())?.let(::goSdkDirective) ?: return
                }
                if (!goDirectiveValid(value, kind)) return
                content = if (workspace) goWorkspaceManifest(value, emptyList()) else goModuleManifest(module, value)
            }
            override fun onSuccess() {
                if (project.isDisposed) return
                val text = content ?: run { Messages.showErrorDialog(project, error, "Create $filename"); return }
                if (!directory.isValid || !allowed(project, dir)) return
                try {
                    WriteCommandAction.runWriteCommandAction(project, "Create $filename", null, Runnable {
                        check(!project.isDisposed && TrustedProjects.isProjectTrusted(project))
                        if (dir.findChild(filename) != null) throw IllegalStateException("File already exists")
                        val child = dir.createChildData(this, filename)
                        try { child.setBinaryContent(text.toByteArray(Charsets.UTF_8)) }
                        catch (failure: Exception) { runCatching { child.delete(this) }; throw failure }
                    })
                    directory.findFile(filename)?.let { view.selectElement(it) }
                } catch (_: Exception) {
                    Messages.showErrorDialog(project, "Could not create $filename. Check the directory; an incomplete new file may remain. Existing files were not intentionally overwritten.", "Create $filename")
                }
            }
        }.queue()
    }
}
class GoNewModuleManifestAction : GoNewManifestAction(false)
class GoNewWorkspaceManifestAction : GoNewManifestAction(true)
