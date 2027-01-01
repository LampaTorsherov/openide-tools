package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ide.TrustedFiles
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspIntegrationProvider
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.lsWidget.LspClientWidgetItem
import com.google.gson.JsonParser
import com.intellij.platform.lsp.api.LspClientDescriptor
import com.intellij.platform.lsp.impl.connector.Lsp4jServerWrapperCreator
import org.eclipse.lsp4j.services.LanguageServer
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.openapi.project.BaseProjectDirectories.Companion.getBaseDirectories
import org.eclipse.lsp4j.InitializeParams
import org.eclipse.lsp4j.WorkspaceFolder
import com.intellij.platform.lsp.api.customization.LspCommandsSupport
import com.intellij.platform.lsp.api.customization.LspOptimizeImportsSupport
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.ExecuteCommandParams
import com.intellij.platform.lsp.api.customization.LspCustomization
import com.intellij.platform.lsp.api.customization.LspFormattingCustomizer
import com.intellij.platform.lsp.api.customization.LspFormattingSupport
import com.intellij.platform.lsp.api.customization.LspInlayHintSupport
import com.intellij.platform.lsp.api.customization.LspSemanticTokensSupport
import com.intellij.psi.PsiFile
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.platform.lsp.api.customization.LspInheritanceMarkersSupport
import com.intellij.platform.lsp.api.customization.LspDiagnosticsSupport
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.openapi.util.TextRange
import com.intellij.lang.annotation.HighlightSeverity
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.SymbolKind
import org.eclipse.lsp4j.ConfigurationItem
import java.util.concurrent.atomic.AtomicInteger
import java.nio.file.Path

private const val GOPLS_PATH_KEY = "openide.tools.go.gopls.path"

// Machine-specific executable path; never take an executable path from a checkout.
internal fun configuredGopls(): String? =
    PropertiesComponent.getInstance().getValue(GOPLS_PATH_KEY)?.takeIf { it.isNotBlank() }

internal fun setConfiguredGopls(value: String) {
    val props = PropertiesComponent.getInstance()
    if (value.isBlank()) props.unsetValue(GOPLS_PATH_KEY) else props.setValue(GOPLS_PATH_KEY, value)
}
internal fun validLocalToolPath(value: String): Boolean = goAbsoluteHostPath(value) != null

// A host-accessible UNC/mount is local. The existing VFS/Go execution checks
// determine actual availability; a textual prefix is not a remote provider.
internal fun isLocalProject(project: Project): Boolean {
    if (project.isDisposed || project.isDefault) return false
    val base = goAbsoluteHostPath(project.basePath) ?: return false
    if (project.projectFile?.isInLocalFileSystem == false) return false
    return LocalFileSystem.getInstance().findFileByNioFile(base)?.let { it.isValid && it.isDirectory && it.isInLocalFileSystem } == true
}

/** Go source adapter for editor actions, not a generic filename override.
 * Do not intercept a different language explicitly associated with .go files. */
internal fun isGoTextMateSource(file: VirtualFile): Boolean =
    file.isValid && !file.isDirectory && file.isInLocalFileSystem && file.extension == "go" &&
        file.fileType.javaClass.name == "org.jetbrains.plugins.textmate.TextMateFileType" &&
        !com.intellij.ide.scratch.ScratchUtil.isScratch(file)

internal fun isGoFile(file: VirtualFile): Boolean =
    isGoTextMateSource(file) || (file.isValid && !file.isDirectory && file.isInLocalFileSystem &&
        file.fileType === GoManifestFileType && file.name in setOf("go.mod", "go.sum", "go.work", "go.work.sum"))

internal fun isGoProject(project: Project): Boolean = ReadAction.computeBlocking<Boolean, RuntimeException> {
    if (project.isDisposed) return@computeBlocking false
    if (ModuleManager.getInstance(project).modules.any { ModuleType.get(it).id == GO_MODULE }) return@computeBlocking true
    val root = goAbsoluteHostPath(project.basePath)?.let { LocalFileSystem.getInstance().findFileByNioFile(it) } ?: return@computeBlocking false
    if (root.findChild("go.mod") != null || root.findChild("go.work") != null) return@computeBlocking true
    // Existing ordinary/mixed projects keep their native model. Use the platform
    // filename index for nested Go manifests, not a second index/tree traversal.
    nestedGoManifestDirectories(project).isNotEmpty()
}

/** Also works for opened nested Go files before the platform index is ready.
 * Only project-content roots are candidates; don't attach arbitrary external files. */
private fun nestedGoManifestDirectories(project: Project): Set<VirtualFile> {
    val index = ProjectFileIndex.getInstance(project)
    fun manifest(file: VirtualFile) = file.isValid && !file.isDirectory && file.isInLocalFileSystem && index.isInContent(file) &&
        generateSequence(file.parent) { it.parent }.takeWhile { index.isInContent(it) }
            .none { it.name in setOf(".git", ".idea", "vendor", "node_modules") }
    val result = linkedSetOf<VirtualFile>()
    if (!DumbService.isDumb(project)) {
        val scope = GlobalSearchScope.projectScope(project)
        for (name in listOf("go.mod", "go.work")) {
            try {
                FilenameIndex.getVirtualFilesByName(name, scope).filter(::manifest).mapNotNullTo(result) { it.parent }
            } catch (_: com.intellij.openapi.project.IndexNotReadyException) { /* editor ancestry below */ }
        }
    }
    for (file in com.intellij.openapi.fileEditor.FileEditorManager.getInstance(project).openFiles) {
        if (!isGoFile(file) || !index.isInContent(file)) continue
        generateSequence(file.parent) { it.parent }.takeWhile { index.isInContent(it) }.firstOrNull { dir ->
            listOfNotNull(dir.findChild("go.mod"), dir.findChild("go.work")).any(::manifest)
        }?.let(result::add)
    }
    return result
}
class GoLspIntegrationProvider : LspIntegrationProvider {
    override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem =
        object : LspClientWidgetItem(lspClient, currentFile, GoIcons.TOOL, GoSettingsConfigurable::class.java) {
            override val versionPostfix: String
                get() {
                    val raw = lspClient.initializeResult?.serverInfo?.version.orEmpty()
                    if (raw.isBlank()) return ""
                    val version = if (raw.trimStart().startsWith("{")) runCatching {
                        val info = JsonParser.parseString(raw).asJsonObject
                        info.getAsJsonObject("Main")?.get("Version")?.asString?.takeIf { it.isNotBlank() }
                    }.getOrNull() ?: "(version unavailable)" else raw.take(80)
                    return " $version"
                }
        }

    override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
        if (!isGoFile(file) || !isLocalProject(project) || !TrustedProjects.isProjectTrusted(project) || !isGoProject(project)) return
        // The native callback is a demand signal. Do not retain clientStarter past this call.
        project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.DEMAND)
    }
}

internal enum class GoLspProblem { GO_UNAVAILABLE, GOPLS_UNAVAILABLE, CONFIGURATION, GOROOT_CONFLICT }
internal const val GO_ROUTING_HINT_KEY = "routingHint.v2"
internal data class GoDesiredSession(val descriptor: GoLspDescriptor?, val problem: GoLspProblem? = null,
                                     val routingHintUpdate: String? = null, val usedRoutingHint: Boolean = false)

/** Build one immutable descriptor from a single configuration/observation read.
 * Do not notify from a background computation that may already be superseded. */
internal fun desiredGoDescriptor(project: Project, captureBootstrap: Boolean = false, captureHint: Boolean = false): GoDesiredSession {
    val config = runCatching { GoSettings.projectConfiguration(project) }.getOrNull()
        ?: return GoDesiredSession(null, GoLspProblem.CONFIGURATION)
    val invocation = try { GoToolchain.invocation(config) } catch (_: GoSdkRootConflictException) {
        return GoDesiredSession(null, GoLspProblem.GOROOT_CONFLICT)
    } ?: return GoDesiredSession(null, GoLspProblem.GO_UNAVAILABLE)
    val executable = GoToolchain.gopls() ?: return GoDesiredSession(null, GoLspProblem.GOPLS_UNAVAILABLE)
    val semantic = GoSettings.configuration(project) + mapOf("buildFlags" to invocation.flags(GoCommandIntent.LSP))
    val home = resolveGoSdkHome(Path.of(invocation.executable), goAbsoluteHostPath(invocation.environment["GOROOT"]), GoHost.current().executableSuffix)
    // A configured SDK root already known locally need not wait for the full graph query.
    val fs = LocalFileSystem.getInstance()
    home?.resolve("src")?.let { if (fs.findFileByNioFile(it)?.isValid != true) fs.refreshAndFindFileByNioFile(it) }
    val snapshot = if (isDedicatedGoProject(project)) project.getService(GoLibrarySynchronizer::class.java).snapshot else null
    val seed = if (snapshot?.contexts.orEmpty().isEmpty() || captureBootstrap || captureHint) {
        // Index + opened-file ancestry, never a second recursive discovery pass.
        val (directories, excludes) = ReadAction.computeBlocking<Pair<Set<Path>, Set<Path>>, RuntimeException> {
            val roots = project.getBaseDirectories().filter { it.isValid && it.isInLocalFileSystem }
            val modules = ModuleManager.getInstance(project).modules.map { com.intellij.openapi.roots.ModuleRootManager.getInstance(it) }
            fun paths(files: Collection<VirtualFile>) = files.mapNotNull { runCatching { it.toNioPath() }.getOrNull() }.toSet()
            val dirs = paths(roots + nestedGoManifestDirectories(project))
            val excluded = paths(modules.flatMap { it.excludeRoots.toList() }) + config.excludedRoots.mapNotNull { value ->
                runCatching { Path.of(requireNotNull(project.basePath)).resolve(value).normalize() }.getOrNull()
            }
            dirs to excluded
        }
        // Modfile/overlay can change actual metadata. Do not acknowledge an
        // inferred graph for those invocations; the resolver remains authoritative.
        val flags = runCatching { invocation.packageFlags + goEffectiveFlagList(invocation.environment["GOFLAGS"].orEmpty()) }.getOrNull()
        if (flags == null || flags.any { it == "-modfile" || it == "-overlay" || it.startsWith("-modfile=") || it.startsWith("-overlay=") }) null
        else goLocalSessionSeed(directories, invocation.environment, home, excludes) {
            if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) throw com.intellij.openapi.progress.ProcessCanceledException()
        }
    } else null
    // Refresh only known local topology, not a recursive project or dependency scan.
    seed?.members?.filter { it.parent != null }?.forEach { path -> if (fs.findFileByNioFile(path)?.isValid != true) fs.refreshAndFindFileByNioFile(path) }
    seed?.contexts?.mapNotNull { it.workspace }?.distinct()?.forEach { path -> if (fs.findFileByNioFile(path)?.isValid != true) fs.refreshAndFindFileByNioFile(path) }
    val checkCanceled = {
        if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) throw com.intellij.openapi.progress.ProcessCanceledException()
    }
    val canUseHint = snapshot != null && snapshot.contexts.isEmpty() &&
        snapshot.status in setOf(GoResolutionStatus.NOT_RESOLVED, GoResolutionStatus.RESOLVING) && GoSettings.autoLibraries(project)
    val hinted = if (canUseHint) goDecodeRoutingHint(GoSettings.localProjectGet(project, GO_ROUTING_HINT_KEY), seed, invocation, checkCanceled).orEmpty() else emptySet()
    // Only roots from the last successful observation, after local validation. A
    // missed/invalid VFS root invalidates the entire hint, not part of the graph.
    val hintFiles = hinted.mapNotNull { path ->
        checkCanceled()
        (fs.findFileByNioFile(path) ?: fs.refreshAndFindFileByNioFile(path))?.takeIf { it.isValid && it.isDirectory }
    }.takeIf { it.size == hinted.size }.orEmpty()
    val roots = goLspRoots(project, home, snapshot, seed, hintFiles)
    if (roots.routing.isEmpty()) return GoDesiredSession(null, GoLspProblem.CONFIGURATION)
    val hintUpdate = if (captureHint && snapshot != null && snapshot.status == GoResolutionStatus.RESOLVED) {
        if (goInitialObservationConfirms(seed, seed, roots.contexts)) {
            val paths = roots.routing.mapNotNull { runCatching { goPath(it.toNioPath()) }.getOrNull() }.toSet()
            if (paths.size == roots.routing.size) goEncodeRoutingHint(seed, invocation, paths, checkCanceled).orEmpty() else ""
        } else ""
    } else if (captureHint && snapshot?.status in setOf(GoResolutionStatus.FAILED, GoResolutionStatus.STALE, GoResolutionStatus.PARTIAL)) "" else null
    return GoDesiredSession(GoLspDescriptor(project, executable, roots, invocation, semantic, seed), routingHintUpdate = hintUpdate, usedRoutingHint = hintFiles.isNotEmpty())
}

/** IDE routing roots and actual Go workspace roots are distinct. Never add stdlib/deps to workspaceFolders. */
internal data class GoLspRoots(val workspace: List<VirtualFile>, val routing: List<VirtualFile>,
                              val contexts: Map<Path, GoLspContextState>, val manifests: Set<Path>)
private fun goLspRoots(project: Project, configuredHome: Path?, snapshot: GoProjectSnapshot?, seed: GoLocalSessionSeed?, hinted: List<VirtualFile> = emptyList()): GoLspRoots = ReadAction.computeBlocking<GoLspRoots, RuntimeException> {
    val base = project.getBaseDirectories().filter { it.isValid && it.isInLocalFileSystem && it.parent != null }
    val dedicated = isDedicatedGoProject(project)
    val fs = LocalFileSystem.getInstance()
    val basePaths = base.mapNotNull { runCatching { it.toNioPath() }.getOrNull() }.toSet()
    val current = snapshot?.currentContexts.orEmpty()
    // Failed out-of-use modules still have an independent local folder, but stale external roots do not route.
    val folders = current.map { GoFolderContext(it.key, it.workspace, it.members) } +
        snapshot?.contexts.orEmpty().values.filter { it.status == GoResolutionStatus.FAILED && (it.key == it.workspace || basePaths.any { root -> it.key.startsWith(root) || root.startsWith(it.key) }) }
            .map { GoFolderContext(it.key, it.workspace, it.members) }
    val bootstrap = seed?.takeIf { snapshot?.contexts.orEmpty().isEmpty() }
    val selectedFolders = folders.ifEmpty { bootstrap?.contexts.orEmpty().toList() }
    val workspace = goWorkspaceFolders(basePaths, selectedFolders).mapNotNull { fs.findFileByNioFile(it) }
        .filter { it.isValid && it.isDirectory }.distinctBy { it.url }.sortedBy { it.url }.ifEmpty { base.sortedBy { it.url } }
    val libraries = if (dedicated) projectedRoots(snapshot ?: GoProjectSnapshot(), configuredHome)
        .mapNotNull { fs.findFileByNioFile(it.directory) } else emptyList()
    val candidates = (workspace + base + libraries + hinted + current.flatMap { it.editableRoots }.mapNotNull { fs.findFileByNioFile(it) } +
        bootstrap?.members.orEmpty().mapNotNull { fs.findFileByNioFile(it) })
        .filter { it.isValid && it.isDirectory && it.parent != null }.toSet()
    // A contained member/library is already covered by its ancestor routing root.
    // Workspace folders remain independent of this coverage reduction.
    val routing = candidates.filter { root -> generateSequence(root.parent) { it.parent }.none { it in candidates } }.sortedBy { it.url }
    val manifests = selectedFolders.mapNotNull { it.workspace }.flatMap { work ->
        listOf(work, work.resolveSibling(work.fileName.toString() + ".sum"))
    }.toSet()
    return@computeBlocking GoLspRoots(workspace, routing, snapshot?.lspContextState().orEmpty(), manifests)
}

/** No build-only flags, labels, generation, or process id in this equality. */
internal data class GoLspIntent(val executable: String, val workingDirectory: String, val goExecutable: String,
    val environment: Map<String, String>, val semantic: Map<String, Any>, val workspace: Set<VirtualFile>,
    val routing: Set<VirtualFile>, val contexts: Map<Path, GoLspContextState>, val manifests: Set<Path>)

internal class GoLspDescriptor(project: Project, private val executable: String, private val goRoots: GoLspRoots,
    private val invocation: GoInvocation, internal val serverConfiguration: Map<String, Any>,
    internal val bootstrap: GoLocalSessionSeed? = null) :
    LspClientDescriptor(project, "gopls", *goRoots.routing.toTypedArray()), Lsp4jServerWrapperCreator {
    @Volatile internal var trustRevoked = false
        private set
    internal fun revokeTrust() { trustRevoked = true }

    private val workingDirectory = requireNotNull(project.basePath)
    internal val intent = GoLspIntent(executable, workingDirectory, invocation.executable, invocation.environment, serverConfiguration,
        goRoots.workspace.toSet(), goRoots.routing.toSet(), goRoots.contexts, goRoots.manifests)

    // Session-local metadata only. Never retain messages, files, PSI or documents.
    private val observed = mutableMapOf<String, MutableSet<DiagnosticSeverity>>()
    private fun recordSeverity(diagnostic: Diagnostic) {
        val name = diagnostic.source ?: return
        val severity = diagnostic.severity ?: return
        if (name.length !in 1..160 || name.any { !it.isLetterOrDigit() && it !in "._-" }) return
        synchronized(observed) {
            if (observed.size < 4096 || name in observed) observed.getOrPut(name) { mutableSetOf() }.add(severity)
        }
    }

    internal fun analyzerSeverities(): Map<String, String> = synchronized(observed) {
        observed.mapValues { (_, values) -> values.sorted().joinToString { it.name } }
    }

    // Internal connector hook in the pinned SDK; isolate the temporary adapter.
    override fun wrapLsp4jServer(lsp4jServer: LanguageServer): LanguageServer = wrapGoInlayServer(lsp4jServer)

    @Suppress("DEPRECATION")
    override fun createInitializeParams(): InitializeParams = super.createInitializeParams().apply {
        workspaceFolders = goRoots.workspace.map { WorkspaceFolder(getFileUri(it), it.name) }
        rootUri = goRoots.workspace.singleOrNull()?.let { getFileUri(it) }
        rootPath = goRoots.workspace.singleOrNull()?.path
    }
    @Suppress("UnstableApiUsage")
    override fun isSupportedFile(file: VirtualFile): Boolean = !trustRevoked && isGoFile(file) && TrustedFiles.isTrusted(file, project) &&
        (goRoots.routing.any { root -> root.isValid && com.intellij.openapi.vfs.VfsUtilCore.isAncestor(root, file, true) } ||
            goAbsoluteHostPath(file.path)?.normalize() in goRoots.manifests)

    override fun getLanguageId(file: VirtualFile): String = if (file.extension == "go") "go" else file.name

    // Use the server's canonical drive-URI spelling for the whole local session,
    // not just for individual quick fixes. Keep platform routing for other files.
    override fun getFileUri(file: VirtualFile): String {
        val raw = super.getFileUri(file)
        if (!com.intellij.openapi.util.SystemInfo.isWindows || !file.isInLocalFileSystem ||
            goLocalTargetPath(raw, true) == null) return raw
        return goCanonicalWindowsPathUri(file.path) ?: raw
    }

    // Keep platform URI decoding and navigation; normalize only an unresolved local Windows drive path.
    override fun findLocalFileByPath(path: String): VirtualFile? =
        super.findLocalFileByPath(path) ?: if (com.intellij.openapi.util.SystemInfo.isWindows &&
            path.length >= 4 && path[0] == '/' && path[1].isLetter() && path[2] == ':' && path[3] == '/') {
            super.findLocalFileByPath(path.substring(1))
        } else null

    internal val configurationRequests = AtomicInteger()

    override val lspServerListener = object : com.intellij.platform.lsp.api.LspServerListener {
        private val session = GoVisionSessions.Token()

        override fun serverInitialized(params: org.eclipse.lsp4j.InitializeResult) {
            if (!project.isDisposed) project.getService(GoVisionRevision::class.java).sessions.initialized(session)
        }
        override fun serverStopped(shutdownNormally: Boolean) {
            if (!project.isDisposed) project.getServiceIfCreated(GoVisionRevision::class.java)?.sessions?.stopped(session)
        }
    }

    override val lspCustomization: LspCustomization = object : LspCustomization() {
        override val commandsCustomizer = object : LspCommandsSupport() {
            override fun executeCommand(lspClient: LspClient, contextFile: VirtualFile, command: Command) {
                if (command.command == "gopls.run_tests") {
                    goExecuteTestLens(project, lspClient, contextFile, command)
                    return
                }
                if (!goCommandChangesLibraries(command.command)) {
                    super.executeCommand(lspClient, contextFile, command)
                    return
                }
                // Workspace edits can race with typing. Only the user/host owns document saves.
                // Preserve the platform's request dispatch and arguments. Attach
                // a completion hook to the same future, not a second invocation.
                lspClient.sendNotification { server ->
                    server.workspaceService.executeCommand(ExecuteCommandParams(command.command, command.arguments))
                        .whenComplete { _, error ->
                            if (error == null) ApplicationManager.getApplication().invokeLater {
                                if (!project.isDisposed && TrustedProjects.isProjectTrusted(project) &&
                                    LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).any { it === lspClient }) {
                                    val documents = FileDocumentManager.getInstance()
                                    val dirty = listOfNotNull(contextFile, contextFile.parent?.findChild("go.sum"))
                                        .any { documents.getCachedDocument(it)?.let(documents::isDocumentUnsaved) == true }
                                    if (dirty) {
                                        com.intellij.notification.NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                                            .createNotification("Go manifest changes are unsaved. Save the document when ready to refresh dependencies.",
                                                com.intellij.notification.NotificationType.INFORMATION).notify(project)
                                    } else if (GoSettings.autoLibraries(project)) {
                                        project.getService(GoLibrarySynchronizer::class.java).request(false)
                                    }
                                }
                            }
                        }
                }
            }
        }
        override val optimizeImportsCustomizer = object : LspOptimizeImportsSupport() {
            override fun shouldOptimizeImportsInThisFileExclusivelyByServer(
                lspClient: LspClient, file: VirtualFile, ideCanOptimizeImportsInThisFileItself: Boolean
            ): Boolean = super.shouldOptimizeImportsInThisFileExclusivelyByServer(
                lspClient, file, if (isGoTextMateSource(file)) false else ideCanOptimizeImportsInThisFileItself
            )
        }
        override val inheritanceMarkersCustomizer = object : LspInheritanceMarkersSupport() {
            override fun shouldAskServerForMarkers(file: VirtualFile) = false
            override fun isMethodLikeSymbol(kind: SymbolKind) = false
            override fun isClassLikeSymbol(kind: SymbolKind) = kind == SymbolKind.Interface
        }
        override val diagnosticsCustomizer = object : LspDiagnosticsSupport() {
            override fun createAnnotation(holder: AnnotationHolder, diagnostic: Diagnostic, textRange: TextRange, quickFixes: List<IntentionAction>) {
                super.createAnnotation(holder, diagnostic, textRange, quickFixes)
                recordSeverity(diagnostic)
                if (GoSettings.autoUnusedImports() && diagnostic.severity == DiagnosticSeverity.Error) {
                    val psiFile = holder.currentAnnotationSession.file
                    if (psiFile.virtualFile?.let(::isGoTextMateSource) == true) {
                        com.intellij.psi.PsiDocumentManager.getInstance(project).getDocument(psiFile)?.let { document ->
                            val message = diagnostic.message?.let { if (it.isLeft) it.left else it.right.value }.orEmpty()
                            GoEditorDecorations.importDiagnostic(project, document, diagnostic, message, textRange.endOffset, document.modificationStamp)
                        }
                    }
                }
            }
            override fun getHighlightSeverity(diagnostic: Diagnostic): HighlightSeverity? =
                if (diagnostic.severity == DiagnosticSeverity.Error) HighlightSeverity.ERROR else super.getHighlightSeverity(diagnostic)
            override fun getSpecialHighlightType(diagnostic: Diagnostic): ProblemHighlightType? =
                if (diagnostic.severity == DiagnosticSeverity.Error) ProblemHighlightType.GENERIC_ERROR else super.getSpecialHighlightType(diagnostic)
        }
        override val inlayHintCustomizer: LspInlayHintSupport = object : LspInlayHintSupport() {
            @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
            override fun shouldAskServerForInlayHints(file: VirtualFile): Boolean =
                isGoTextMateSource(file) && (serverConfiguration["hints"] as? Map<*, *>)?.values?.any { it == true } == true
        }
        override val semanticTokensCustomizer: LspSemanticTokensSupport = object : LspSemanticTokensSupport() {
            @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
            override fun getTextAttributesKey(tokenType: String, tokenModifiers: List<String>): TextAttributesKey? =
                goSemanticKind(tokenType, tokenModifiers)?.let(GoColors.semantic::get)
                    ?: super.getTextAttributesKey(tokenType, tokenModifiers)
            override fun shouldAskServerForSemanticTokens(psiFile: PsiFile): Boolean =
                serverConfiguration["semanticTokens"] == true && psiFile.virtualFile?.let { isGoFile(it) && it.extension == "go" } == true
        }
        override val formattingCustomizer: LspFormattingCustomizer = object : LspFormattingSupport() {
            // Go has a canonical formatter. Prefer gopls even when the file's
            // generic language support exposes another formatting provider.
            // Upstream API dump exposes the two boolean parameters but not their names.
            @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
            override fun shouldFormatThisFileExclusivelyByServer(
                file: VirtualFile, flag1: Boolean, flag2: Boolean
            ): Boolean = isGoFile(file)
        }
    }

    override fun createInitializationOptions(): Any = serverConfiguration

    override fun getWorkspaceConfiguration(item: ConfigurationItem): Any {
        configurationRequests.incrementAndGet()
        val section = item.section.orEmpty()
        return when {
            section.isEmpty() || section == "gopls" -> serverConfiguration
            section.startsWith("gopls.") -> {
                var value: Any? = serverConfiguration
                for (key in section.removePrefix("gopls.").split('.')) value = (value as? Map<*, *>)?.get(key)
                value ?: emptyMap<String, Any>()
            }
            else -> emptyMap<String, Any>()
        }
    }

    override fun createCommandLine(): GeneralCommandLine =
        GeneralCommandLine(executable, "serve")
            .withWorkDirectory(workingDirectory)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
            .withEnvironment(invocation.environment)
}

/** Same owner and validation as Settings > Go. */
class ConfigureGoplsAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
    override fun actionPerformed(e: AnActionEvent) {
        com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(e.project, GoSettingsConfigurable::class.java)
    }
}
