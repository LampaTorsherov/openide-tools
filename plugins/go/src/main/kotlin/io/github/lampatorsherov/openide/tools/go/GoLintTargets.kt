package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import java.nio.file.Path
import javax.swing.JComponent

private fun Project.lintSnapshot() = getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot

private class LintModules(project: Project, private val modules: List<Path>) : DialogWrapper(project) {
    private val list = JBList(modules.map { lintLabel(it.toString()) }).apply {
        name = "Go lint workspace modules"
        visibleRowCount = minOf(10, modules.size)
        setSelectionInterval(0, modules.lastIndex)
        addListSelectionListener { isOKActionEnabled = !isSelectionEmpty }
    }
    init {
        title = "Select Go Modules for golangci-lint"
        setOKButtonText("Run")
        init()
    }
    override fun createCenterPanel(): JComponent = JBScrollPane(list)
    override fun getPreferredFocusedComponent(): JComponent = list
    fun selection() = list.selectedIndices.map { modules[it] }
}

class GoLintModuleAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private fun selection(e: AnActionEvent): List<VirtualFile> {
        val project = e.project ?: return emptyList()
        if (!GoLintSettings.get().state.active || !traceAllowed(project) ||
            !isLocalProject(project) || !isDedicatedGoProject(project)) return emptyList()
        val files = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList()
            ?: listOfNotNull(e.getData(CommonDataKeys.VIRTUAL_FILE))
        val index = ProjectFileIndex.getInstance(project)
        return files.takeIf { it.isNotEmpty() && it.all { file ->
            file.isValid && file.isInLocalFileSystem && index.isInContent(file) &&
                (file.isDirectory || file.name == "go.mod" || isGoTextMateSource(file) ||
                    (files.size == 1 && file.name == "go.work"))
        } }.orEmpty()
    }

    override fun update(e: AnActionEvent) {
        val files = selection(e)
        e.presentation.isEnabledAndVisible = files.isNotEmpty()
        e.presentation.text = when {
            files.singleOrNull()?.name == "go.work" -> "Run golangci-lint on Workspace…"
            files.size > 1 -> "Run golangci-lint on Selected Modules"
            else -> "Run golangci-lint on Module"
        }
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val files = selection(e)
        if (files.isEmpty()) return
        val snapshot = project.lintSnapshot()
        val work = files.singleOrNull()?.takeIf { it.name == "go.work" }?.goCoveragePath()
        val index = ProjectFileIndex.getInstance(project)
        val modules = snapshot?.lintModules(work).orEmpty().filter { root ->
            LocalFileSystem.getInstance().findFileByNioFile(root)?.let { index.isInContent(it) } == true
        }
        val roots = if (work != null) modules else files.map { file ->
            val path = file.goCoveragePath() ?: return
            snapshot?.owner(path)?.takeIf { it in modules && (file.name != "go.mod" || it == path.parent) &&
                (!file.isDirectory || file.findChild("go.mod") == null || it == path) }
        }.distinct()
        if (roots.isEmpty() || roots.any { it == null }) {
            Messages.showInfoMessage(project, "Refresh Go dependencies to resolve the selected modules.", GO_LINT)
            return
        }
        val targets = if (work != null) {
            val dialog = LintModules(project, modules)
            if (!dialog.showAndGet()) return
            dialog.selection()
        } else roots.filterNotNull()
        showGoLint(project, targets.map { GoLintTarget(it, true) })
    }
}

internal data class GoLintRun(val batch: GoLintBatch, val files: Map<Path, VirtualFile>)

internal fun collectGoLint(project: Project, target: GoLintTarget, options: GoLintOptions, tool: GoLintTool,
                           sdk: GoInvocation, checking: (Set<Path>) -> Unit, check: () -> Unit): GoLintRun {
    val dir = target.dir
    val fs = LocalFileSystem.getInstance()
    val snapshot = project.lintSnapshot()
    val owner = snapshot?.owner(dir)
    val context = snapshot?.currentContexts?.singleOrNull { owner in it.members }
    val root = ReadAction.computeBlocking<Path?, RuntimeException> {
        val file = fs.findFileByNioFile(dir) ?: return@computeBlocking null
        ProjectFileIndex.getInstance(project).getContentRootForFile(file)?.goCoveragePath()
    }
    if (root == null || dir.parent == null || !dir.toRealPath().startsWith(root.toRealPath()) ||
        target.module && (owner != dir || context == null)) throw GoLintFailure("Choose a current Go module or package inside the project.")
    val inputs = mutableMapOf<Path, GoLintStamp?>()
    var files = emptyMap<Path, GoLintStamp>()
    val report = runGoLint(options, tool, sdk, dir, context, module = target.module, beforeRun = { module, work, config ->
        val paths = listOfNotNull(module.resolve("go.mod"), module.resolve("go.sum"), work, work?.resolveSibling("go.work.sum"), config,
            config?.toRealPath(), tool.path, Path.of(sdk.executable))
        for (path in paths) inputs[path] = lintStamp(path)
        checking(inputs.keys.toSet())
        val dirty = ReadAction.computeBlocking<Boolean, RuntimeException> {
            val docs = com.intellij.openapi.fileEditor.FileDocumentManager.getInstance()
            docs.unsavedDocuments.any { docs.getFile(it)?.goCoveragePath() in inputs }
        }
        if (dirty) throw GoLintFailure("Save the active configuration and manifests before checking.")
        files = lintInputs(target, check)
    }, check = check)
    check()
    if (files != lintInputs(target, check)) throw GoLintFailure("Go sources changed. Rerun.")
    val nested = snapshot?.workspaceRoots.orEmpty().filter { it != dir && it.startsWith(dir) }.toSet()
    val batch = lintBatch(target, report, files, inputs, check).copy(nested = nested)
    val mapped = mutableMapOf<Path, VirtualFile>()
    for (path in batch.sources.keys) {
        check()
        val file = fs.findFileByNioFile(path) ?: continue
        if (ReadAction.computeBlocking<Boolean, RuntimeException> {
            file.isValid && ProjectFileIndex.getInstance(project).isInContent(file) && file.goCoveragePath() == path
        }) mapped[path] = file
    }
    return GoLintRun(batch.copy(rows = batch.rows.map { if (it.path in mapped) it else it.copy(location = null, change = null) }), mapped)
}
