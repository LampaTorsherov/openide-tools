package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.execution.ExecutionException
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.ListSelectionModel
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

private fun moduleActionTarget(e: AnActionEvent, workspace: Boolean): Path? {
    val project = e.project ?: return null
    if (!isLocalProject(project) || !TrustedProjects.isProjectTrusted(project)) return null
    if (e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.size?.let { it != 1 } == true) return null
    val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return null
    val name = if (workspace) "go.work" else "go.mod"
    if (!file.isValid || !file.isInLocalFileSystem) return null
    val manifest = (if (file.isDirectory) file.findChild(name) else file)?.takeIf {
        it.isValid && it.isInLocalFileSystem && !it.isDirectory && it.name == name && it.fileType == GoManifestFileType
    } ?: return null
    val path = goAbsoluteHostPath(manifest.path)?.normalize() ?: return null
    if (!goModuleManifestTarget(path, workspace)) return null
    val snapshot = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot
    val observed = snapshot?.currentContexts.orEmpty().any { context ->
        if (workspace) context.workspace == path else context.members.any { it.resolve("go.mod") == path }
    }
    return path.takeIf { ProjectFileIndex.getInstance(project).isInContent(manifest) || observed }
}

private fun JsonObject.stringValue(name: String): String = get(name)?.takeUnless { it.isJsonNull }?.asString.orEmpty()

private data class GoModuleCommandContext(val invocation: GoInvocation, val directory: Path, val workspace: Path?) {
    fun query(args: List<String>, check: () -> Unit): JsonObject = try {
        JsonParser.parseString(runGo(invocation.executable, directory, invocation.environment, args, check)).asJsonObject
    } catch (e: GoQueryFailure) {
        // The resolver supplies fixed, sanitized descriptions, never raw stderr.
        throw IllegalArgumentException(e.message ?: "Go query failed")
    }
}

/** Re-resolve the actual Go target just before executing. No project-template
 * overrides, forced GOWORK, shell interpolation or arbitrary ancestor scans. */
private fun moduleCommandContext(project: Project, manifest: Path, workspace: Boolean, versions: Boolean,
                                 checkCanceled: () -> Unit): GoModuleCommandContext {
    val check = { checkCanceled(); checkGoProjectToolTrust(project) }
    check()
    require(isLocalProject(project) && goModuleManifestTarget(manifest, workspace) && Files.isRegularFile(manifest)) { "Go manifest is unavailable" }
    val real = manifest.toRealPath()
    val directory = requireNotNull(manifest.parent).toRealPath()
    require(workspace || directory.parent != null) { "A Go module at a filesystem root is not supported" }
    // Do not redirect a command to a symlinked manifest in another directory.
    require(real.parent == directory && real.fileName.toString() == manifest.fileName.toString()) { "The Go manifest points outside its selected directory" }
    val invocation = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project), checkCanceled = check)) { "Configure a Go SDK first" }
    val env = GoModuleCommandContext(invocation, directory, null).query(listOf("env", "-json", "GOMOD", "GOWORK", "GOFLAGS"), check)
    require(goModuleActionFlagsAllowed(invocation.packageFlags + goEffectiveFlagList(env.stringValue("GOFLAGS")), versions)) {
        "The configured modfile or vendor mode does not support this operation"
    }
    val actual = goAbsoluteHostPath(env.stringValue(if (workspace) "GOWORK" else "GOMOD"))
    require(actual != null && Files.isSameFile(real, actual)) { "The selected manifest is not active in the configured Go environment" }
    val work = goAbsoluteHostPath(env.stringValue("GOWORK"))
    val context = GoModuleCommandContext(invocation, directory, work)
    if (work != null) {
        val observation = context.query(listOf("work", "edit", "-json", work.toString()), check)
        val uses = observation.get("Use")?.takeIf { it.isJsonArray }?.asJsonArray
        require(uses == null || uses.all { entry ->
            val raw = entry.asJsonObject.stringValue("DiskPath")
            raw.isNotBlank() && goPath(requireNotNull(work.parent).resolve(raw)).parent != null
        }) { "A workspace module at a filesystem root is not supported" }
    }
    check()
    return context
}

private fun moduleNotice(project: Project, message: String) {
    if (!project.isDisposed) NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
        .createNotification(message, NotificationType.WARNING).notify(project)
}

private fun launchModuleCommand(project: Project, name: String, prepare: (() -> Unit) -> GoNativeInvocationPlan) {
    if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
    val profile = GoOneShotToolProfile(project, name, prepare)
    val environment = ExecutionEnvironmentBuilder.createOrNull(project, DefaultRunExecutor.getRunExecutorInstance(), profile)?.build()
    if (environment == null) { profile.cancel(); moduleNotice(project, "No native Run executor is available for this Go operation."); return }
    try { environment.runner.execute(environment) }
    catch (_: ExecutionException) { profile.cancel(); moduleNotice(project, "The Go operation could not start.") }
}

private fun goModuleOperationPlan(project: Project, manifest: Path, operation: GoModuleOperation, check: () -> Unit): GoNativeInvocationPlan {
    val context = moduleCommandContext(project, manifest, operation.workspace, false, check)
    require(operation != GoModuleOperation.VENDOR || context.workspace == null) { "Use Vendor Go Workspace on the active go.work, or select GOWORK=off explicitly" }
    return GoNativeInvocationPlan(GoExecutionKind.TOOL, context.invocation, context.directory, operation.arguments)
}

open class GoModuleMaintenanceAction internal constructor(private val operation: GoModuleOperation) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = moduleActionTarget(e, operation.workspace) != null }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val manifest = moduleActionTarget(e, operation.workspace) ?: return
        val confirmation = object : DialogWrapper(project) {
            init {
                title = operation.title
                init()
                setOKButtonText("Run Go Command")
            }
            override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                add(javax.swing.JLabel("go " + operation.arguments.joinToString(" ")), BorderLayout.NORTH)
                add(JBTextField(goDisplayNativePath(manifest), 48).apply {
                    isEditable = false
                    caretPosition = text.length
                }, BorderLayout.CENTER)
                add(GoComment(operation.effect), BorderLayout.SOUTH)
            }
        }
        if (!confirmation.showAndGet() || project.isDisposed || moduleActionTarget(e, operation.workspace) != manifest) return
        FileDocumentManager.getInstance().saveAllDocuments()
        launchModuleCommand(project, operation.title) { goModuleOperationPlan(project, manifest, operation, it) }
    }
}
class GoModDownloadAction : GoModuleMaintenanceAction(GoModuleOperation.DOWNLOAD)
class GoModTidyAction : GoModuleMaintenanceAction(GoModuleOperation.TIDY)
class GoModVerifyAction : GoModuleMaintenanceAction(GoModuleOperation.VERIFY)
class GoModVendorAction : GoModuleMaintenanceAction(GoModuleOperation.VENDOR)
class GoWorkSyncAction : GoModuleMaintenanceAction(GoModuleOperation.WORK_SYNC)
class GoWorkVendorAction : GoModuleMaintenanceAction(GoModuleOperation.WORK_VENDOR)
open class GoGraphAction internal constructor(private val workspace: Boolean) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = moduleActionTarget(e, workspace) != null
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val manifest = moduleActionTarget(e, workspace) ?: return
        openGoModuleGraph(project, manifest, workspace)
    }
}
class GoModGraphAction : GoGraphAction(false)
class GoWorkGraphAction : GoGraphAction(true)

internal fun loadGoModuleGraph(project: Project, manifest: Path, workspace: Boolean,
                               check: () -> Unit): GoModuleGraph {
    val context = moduleCommandContext(project, manifest, workspace, false, check)
    val graph = runGo(context.invocation.executable, context.directory, context.invocation.environment,
        listOf("mod", "graph"), check)
    // An isolated main module may have no outgoing edge. Ask Go for the active
    // main module identities rather than inferring them from edge direction.
    val roots = runGo(context.invocation.executable, context.directory, context.invocation.environment,
        listOf("list", "-m"), check)
    check()
    return parseGoModuleGraph(graph, roots, check)
}

private data class GoVersionCandidate(val module: String, val version: String, val context: Path, val workspace: Path?)

private fun versionCandidates(project: Project, manifest: Path): List<GoVersionCandidate> {
    val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: return emptyList()
    val snapshot = sync.snapshot
    if (!sync.packagesCurrent()) return emptyList()
    val context = snapshot.currentContexts.singleOrNull { it.members.any { member -> member.resolve("go.mod") == manifest } }
        ?: return emptyList()
    if (context.vendorActive || !context.completeBuildList || context.status != GoResolutionStatus.RESOLVED) return emptyList()
    return context.dependencies.mapNotNull { dependency ->
        val m = dependency.module
        if (m.main || m.replacement != null || goModuleVersionOperand(m.path, m.version) == null) null
        else GoVersionCandidate(m.path, m.version, context.key, context.workspace)
    }.distinct().sortedBy { it.module }.takeIf { sync.snapshot === snapshot && sync.packagesCurrent() }.orEmpty()
}

internal fun <T> chooseGoValue(project: Project, title: String, values: List<T>, label: (T) -> String, confirm: String,
                                  description: String = ""): T? {
    if (values.isEmpty() || project.isDisposed) return null
    val entries = values.map { it to label(it) }
    var visible = entries
    val search = JBTextField(24).apply { emptyText.text = "Filter entries" }
    val list = JBList(entries.map { it.second }).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        selectedIndex = -1
    }
    val dialog = object : DialogWrapper(project) {
        init { this.title = title; init(); setOKButtonText(confirm); setOKActionEnabled(false); list.addListSelectionListener { setOKActionEnabled(list.selectedIndex >= 0) } }
        override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                if (description.isNotBlank()) add(GoComment(description), BorderLayout.NORTH)
                add(search, BorderLayout.CENTER)
            }, BorderLayout.NORTH)
            add(JBScrollPane(list).apply { preferredSize = JBUI.size(520, 260) }, BorderLayout.CENTER)
        }
        override fun getPreferredFocusedComponent(): JComponent = search
    }
    search.document.addDocumentListener(object : DocumentListener {
        private fun update() {
            val query = search.text.trim()
            visible = entries.filter { it.second.contains(query, ignoreCase = true) }
            list.setListData(visible.map { it.second }.toTypedArray())
            list.clearSelection()
        }
        override fun insertUpdate(e: DocumentEvent) = update()
        override fun removeUpdate(e: DocumentEvent) = update()
        override fun changedUpdate(e: DocumentEvent) = update()
    })
    return if (dialog.showAndGet()) visible.getOrNull(list.selectedIndex)?.first else null
}

private fun GoModuleCommandContext.matchesWorkspace(expected: Path?): Boolean =
    if (expected == null || workspace == null) expected == workspace else Files.isSameFile(expected, workspace)

/** Version discovery is an explicit, cancellable configured-Go query. The
 * eventual go get is a separate native execution for the exact selected module. */
class GoDependencyVersionsAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val project = e.project
        val target = moduleActionTarget(e, false)
        e.presentation.isVisible = target != null
        e.presentation.isEnabled = project != null && target != null && versionCandidates(project, target).isNotEmpty()
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val manifest = moduleActionTarget(e, false) ?: return
        val selected = chooseGoValue(project, "Choose Go Dependency", versionCandidates(project, manifest),
            { "${it.module}  ${it.version}" }, "Check Versions",
            "Versions are queried using the saved Go environment for ${goDisplayNativePath(manifest)}.") ?: return
        if (selected !in versionCandidates(project, manifest)) { moduleNotice(project, "Dependency observations changed; refresh and retry."); return }
        FileDocumentManager.getInstance().saveAllDocuments()
        object : Task.Backgroundable(project, "Check Go dependency versions", true) {
            private var versions = emptyList<String>()
            private var succeeded = false
            override fun run(indicator: ProgressIndicator) {
                val check = { indicator.checkCanceled(); checkGoProjectToolTrust(project) }
                try {
                    val context = moduleCommandContext(project, manifest, false, true, check)
                    require(context.matchesWorkspace(selected.workspace))
                    val data = context.query(listOf("list", "-m", "-versions", "-json") + context.invocation.flags(GoCommandIntent.MODULE_LIST) + selected.module, check)
                    require(data.stringValue("Path") == selected.module && data.stringValue("Version") == selected.version && !data.has("Replace"))
                    versions = data.get("Versions")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asString }
                        .orEmpty().filter { goModuleVersionOperand(selected.module, it) != null && it != selected.version }.distinct().reversed()
                    succeeded = true
                } catch (e: ProcessCanceledException) { throw e }
                catch (_: Exception) { check() }
            }
            override fun onSuccess() {
                if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
                if (!succeeded) { moduleNotice(project, "Go could not check versions for the selected dependency. Verify its saved context and configured proxy."); return }
                if (versions.isEmpty()) { moduleNotice(project, "Go returned no other available versions for the selected dependency."); return }
                if (selected !in versionCandidates(project, manifest)) { moduleNotice(project, "Dependency observations changed; refresh and retry."); return }
                val version = chooseGoValue(project, "Change ${selected.module} (${selected.version})", versions, { it }, "Run Go Get",
                    "Go Get runs in ${goDisplayNativePath(manifest.parent)} and may add or change requirements and the Go directive.") ?: return
                val operand = goModuleVersionOperand(selected.module, version) ?: return
                FileDocumentManager.getInstance().saveAllDocuments()
                launchModuleCommand(project, "Go Get: $operand") { check ->
                    val context = moduleCommandContext(project, manifest, false, true, check)
                    require(context.matchesWorkspace(selected.workspace)) { "The active workspace changed; refresh before changing versions" }
                    val current = context.query(listOf("list", "-m", "-json") + context.invocation.flags(GoCommandIntent.MODULE_LIST) + selected.module, check)
                    require(current.stringValue("Path") == selected.module && current.stringValue("Version") == selected.version && !current.has("Replace")) {
                        "The selected dependency changed; refresh before changing versions"
                    }
                    GoNativeInvocationPlan(GoExecutionKind.TOOL, context.invocation, context.directory, listOf("get", operand))
                }
            }
        }.queue()
    }
}

/** Resolve row actions from the live observation, not escaped table text. The
 * modal Settings page does not itself mutate manifests or launch tools. */
internal fun goDependencyNavigationActions(project: Project, key: GoObservationKey, expected: GoProjectSnapshot): List<Pair<String, () -> Unit>> {
    if (key.kind != "dependency" || project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return emptyList()
    val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: return emptyList()
    val snapshot = sync.snapshot
    if (snapshot !== expected) return emptyList()
    val context = snapshot.currentContexts.singleOrNull { it.key == key.context } ?: return emptyList()
    val dependency = context.dependencies.singleOrNull { it.module.path == key.subject.singleOrNull() } ?: return emptyList()
    if (!sync.packagesCurrent()) return emptyList()
    fun navigate(path: Path, directory: Boolean) {
        if (project.isDisposed || !TrustedProjects.isProjectTrusted(project) || sync.snapshot !== snapshot || !sync.packagesCurrent()) {
            moduleNotice(project, "Dependency observations changed; refresh and retry."); return
        }
        val app = com.intellij.openapi.application.ApplicationManager.getApplication()
        app.executeOnPooledThread {
            if (project.isDisposed || !TrustedProjects.isProjectTrusted(project) || sync.snapshot !== snapshot || !sync.packagesCurrent()) return@executeOnPooledThread
            // Refresh only the exact observed path, never its surrounding tree.
            val fs = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
            val file = (fs.findFileByNioFile(path) ?: fs.refreshAndFindFileByNioFile(path))
                ?.takeIf { it.isValid && it.isInLocalFileSystem && it.isDirectory == directory }
            app.invokeLater({
                if (project.isDisposed || !TrustedProjects.isProjectTrusted(project) || sync.snapshot !== snapshot || !sync.packagesCurrent()) return@invokeLater
                if (file == null || !file.isValid) moduleNotice(project, "The selected dependency path is unavailable. Refresh observations.")
                else if (directory) com.intellij.ide.projectView.ProjectView.getInstance(project).select(null, file, true)
                else com.intellij.openapi.fileEditor.OpenFileDescriptor(project, file).navigate(true)
            }, com.intellij.openapi.application.ModalityState.nonModal())
        }
    }
    return buildList {
        dependency.root?.let { root ->
            add("Show dependency sources" to { navigate(root, true) })
            if (dependency.source != GoSourceKind.VENDOR) add("Open dependency go.mod" to { navigate(root.resolve("go.mod"), false) })
        }
        if (dependency.source == GoSourceKind.VENDOR) {
            val vendor = (context.workspace?.parent ?: context.key).resolve("vendor/modules.txt")
            add("Open vendor/modules.txt" to { navigate(vendor, false) })
        }
        context.workspace?.let { work -> add("Open active go.work" to { navigate(work, false) }) }
        if (context.members.isNotEmpty()) add("Open module go.mod…" to {
            val modules = context.members.sortedBy(Path::toString)
            val selected = if (modules.size == 1) modules.single() else chooseGoValue(project, "Choose Go Module", modules,
                { goDisplayNativePath(it) }, "Open")
            if (selected != null) navigate(selected.resolve("go.mod"), false)
        })
    }
}

/** Explicit editor action only. The Go tool owns argument expansion and execution. */
class GoGenerateDirectiveAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private data class Selection(val path: Path, val line: Int, val stamp: Long, val directive: String)

    private fun selection(e: AnActionEvent): Selection? {
        val project = e.project ?: return null
        if (project.isDisposed || !isLocalProject(project) || !TrustedProjects.isProjectTrusted(project)) return null
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return null
        if (editor.isDisposed || editor.project !== project || editor.caretModel.caretCount != 1) return null
        val doc = editor.document
        val file = FileDocumentManager.getInstance().getFile(doc) ?: return null
        if (!file.isValid || !file.isInLocalFileSystem || !isGoTextMateSource(file) ||
            !com.intellij.ide.TrustedFiles.isTrusted(file, project) ||
            !ProjectFileIndex.getInstance(project).isInContent(file) || doc.textLength > 2_000_000) return null
        val path = goAbsoluteHostPath(file.path)?.normalize() ?: return null
        if (path.parent?.parent == null) return null
        val line = doc.getLineNumber(editor.caretModel.offset)
        val start = doc.getLineStartOffset(line)
        val end = doc.getLineEndOffset(line)
        if (end - start !in 15..2048) return null
        val directive = doc.charsSequence.subSequence(start, end).toString()
        return Selection(path, line, doc.modificationStamp, directive).takeIf { isGoDirective(directive) }
    }

    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = selection(e) != null }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val choice = selection(e) ?: return
        val doc = e.getData(CommonDataKeys.EDITOR)?.document ?: return
        val confirmation = object : DialogWrapper(project) {
            init {
                title = "Run Go Generate Directive"
                init()
                setOKButtonText("Run Generator")
            }
            override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                add(JBTextField(goDisplayNativePath(choice.path), 60).apply { isEditable = false }, BorderLayout.NORTH)
                add(JBScrollPane(javax.swing.JTextArea(choice.directive, 4, 60).apply {
                    isEditable = false
                    lineWrap = true
                }), BorderLayout.CENTER)
                add(GoComment("This saves the file and runs project code that can change files."), BorderLayout.SOUTH)
            }
        }
        if (!confirmation.showAndGet() || selection(e) != choice) return
        FileDocumentManager.getInstance().saveDocument(doc)
        if (selection(e) != choice || FileDocumentManager.getInstance().isDocumentUnsaved(doc)) {
            moduleNotice(project, "The file changed while saving. Review the directive again.")
            return
        }
        val text = doc.immutableCharSequence
        launchModuleCommand(project, "Go Generate") { checkCanceled ->
            val check = { checkCanceled(); checkGoProjectToolTrust(project) }
            check()
            val invocation = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project), checkCanceled = check)) {
                "Configure a Go SDK first"
            }
            val file = choice.path
            require(Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS) && Files.size(file) <= 8_000_000 &&
                file.toRealPath() == file) { "Choose a local Go source without symbolic links" }
            val disk = Files.newInputStream(file).use { input ->
                val bytes = input.readNBytes(8_000_001)
                require(bytes.size <= 8_000_000) { "Go source is too large" }
                Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString().replace("\r\n", "\n")
            }
            require('\r' !in disk) { "Use LF or CRLF line endings" }
            require(disk.contentEquals(text) && doc.modificationStamp == choice.stamp &&
                TrustedProjects.isProjectTrusted(project)) { "Review the current saved Go file first" }
            val args = goGenerateArgs(disk, choice.line, file.fileName.toString())
            check()
            GoNativeInvocationPlan(GoExecutionKind.TOOL, invocation, file.parent, args)
        }
    }
}
