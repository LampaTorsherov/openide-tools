package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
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
import com.intellij.openapi.diagnostic.Logger
import com.intellij.lang.annotation.HighlightSeverity
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import org.eclipse.lsp4j.SymbolKind
import org.eclipse.lsp4j.ConfigurationItem
import java.util.concurrent.atomic.AtomicInteger
import java.nio.file.InvalidPathException
import java.nio.file.Path

private const val GOPLS_PATH_KEY = "openide.tools.go.gopls.path"

// Machine-specific executable path; never take an executable path from a checkout.
internal fun configuredGopls(): String? =
    PropertiesComponent.getInstance().getValue(GOPLS_PATH_KEY)?.takeIf { it.isNotBlank() }

internal fun setConfiguredGopls(value: String) {
    val props = PropertiesComponent.getInstance()
    if (value.isBlank()) props.unsetValue(GOPLS_PATH_KEY) else props.setValue(GOPLS_PATH_KEY, value)
}
internal fun validLocalToolPath(value: String): Boolean = try {
    Path.of(value).isAbsolute && !value.startsWith("//") && !value.startsWith("\\\\")
} catch (_: InvalidPathException) { false }

// Local roots only. Remote/WSL need an environment-aware implementation.
internal fun isLocalProject(project: Project): Boolean {
    val path = project.basePath ?: return false
    return !path.startsWith("//") && !path.startsWith("\\\\")
}

private fun isGoFile(file: VirtualFile): Boolean =
    file.isValid && !file.isDirectory && file.isInLocalFileSystem && (file.extension == "go" || file.name in setOf("go.mod", "go.sum", "go.work", "go.work.sum"))

private val GO_DIAGNOSTIC_LOG = Logger.getInstance("openide.go.diagnostics.range")
private val MISSING_GO = Key.create<Boolean>("openide.go.missing.selected.go")
private val MISSING_GOPLS = Key.create<Boolean>("openide.go.missing.gopls")
internal fun isGoProject(project: Project): Boolean = ReadAction.compute<Boolean, RuntimeException> {
    if (project.isDisposed) return@compute false
    if (ModuleManager.getInstance(project).modules.any { ModuleType.get(it).id == GO_MODULE }) return@compute true
    val root = project.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it.replace('\\', '/')) } ?: return@compute false
    root.findChild("go.mod") != null || root.findChild("go.work") != null
}
class GoLspIntegrationProvider : LspIntegrationProvider {
    override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem =
        object : LspClientWidgetItem(lspClient, currentFile, GoIcons.TOOL, GoProbeConfigurable::class.java) {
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
        if (GoResearchTrace.enabled(project)) GoResearchTrace.event(project, "lsp.fileOpened", "file=${GoResearchTrace.mark(project, file)} go=${isGoFile(file)}")
        if (!isGoFile(file) || !isLocalProject(project) || !TrustedProjects.isProjectTrusted(project) || !isGoProject(project)) return
        if (GoToolchain.go(project) == null) {
            if (project.getUserData(MISSING_GO) != true) {
                project.putUserData(MISSING_GO, true)
                NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                    .createNotification("Selected Go executable not found. Check Settings > Go > Project Go settings or the application Go executable.", NotificationType.WARNING).notify(project)
            }
            return
        }
        if (runCatching { ProbeSettings.projectConfiguration(project) }.isFailure) {
            if (project.getUserData(MISSING_GO) != true) {
                project.putUserData(MISSING_GO, true)
                NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                    .createNotification("Invalid Go project configuration.", NotificationType.WARNING).notify(project)
            }
            return
        }
        project.putUserData(MISSING_GO, null)
        val executable = GoToolchain.gopls()
        if (executable == null) {
            if (project.getUserData(MISSING_GOPLS) != true) {
                project.putUserData(MISSING_GOPLS, true)
                NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
                    .createNotification("gopls not found. Configure its path in Settings > Go, or install it yourself: go install golang.org/x/tools/gopls@latest", NotificationType.WARNING).notify(project)
            }
            return
        }
        project.putUserData(MISSING_GOPLS, null)
        val descriptor = GoLspDescriptor(project, executable)
        GoResearchTrace.event(project, "lsp.start.request", "descriptor=${descriptor.researchId}")
        clientStarter.ensureClientStarted(descriptor)
    }
}

/** IDE routing roots and actual Go workspace roots are distinct. Never add stdlib/deps to workspaceFolders. */
private data class GoLspRoots(val workspace: List<VirtualFile>, val routing: List<VirtualFile>,
                              val contexts: Map<java.nio.file.Path, GoLspContextState>)
private fun goLspRoots(project: Project): GoLspRoots = ReadAction.compute<GoLspRoots, RuntimeException> {
    val base = project.getBaseDirectories().toList()
    val snapshot = if (isDedicatedGoProject(project)) project.getService(GoLibrarySynchronizer::class.java).snapshot else null
    val resolved = snapshot?.workspaceRoots.orEmpty().mapNotNull { LocalFileSystem.getInstance().findFileByNioFile(it) }
    val workspace = (resolved + base.filter { root -> resolved.none { com.intellij.openapi.vfs.VfsUtilCore.isAncestor(root, it, false) } })
        .filter { it.isValid }.distinctBy { it.url }.ifEmpty { base }
    val libraries = if (isDedicatedGoProject(project)) project.getService(GoLibraryProjection::class.java).libraries.map { it.root } else emptyList()
    // An in-project vendor root already covered by a workspace folder needs no extra routing root.
    val external = libraries.filter { library -> workspace.none { com.intellij.openapi.vfs.VfsUtilCore.isAncestor(it, library, false) } }
    GoLspRoots(workspace, (workspace + external).filter { it.isValid }.distinctBy { it.url }.sortedBy { it.url }, snapshot?.lspContextState().orEmpty())
}

/** Root changes are explicit model events, not a second language server or periodic restart. */
internal fun reconcileGoLspRoots(project: Project, researchReason: String = "unspecified") {
    if (project.isDisposed || project.isDefault) return
    val manager = LspClientManager.getInstance(project)
    val clients = manager.getClients(GoLspIntegrationProvider::class.java)
    if (clients.isEmpty()) { GoResearchTrace.event(project, "lsp.reconcile.empty", "reason=$researchReason"); return }
    val next = goLspRoots(project)
    val roots = next.routing.map { it.url }.toSet()
    val workspaceUrls = next.workspace.map { it.url }.toSet()
    if (GoResearchTrace.enabled(project)) {
        clients.forEach { client ->
            val descriptor = client.descriptor as? GoLspDescriptor
            GoResearchTrace.event(project, "lsp.reconcile", "reason=$researchReason clients=${clients.size} descriptor=${descriptor?.researchId} " +
                "routingChanged=${client.descriptor.roots.map { it.url }.toSet() != roots} workspaceChanged=${descriptor?.workspaceUrls != workspaceUrls} contextChanged=${descriptor?.contextState != next.contexts}")
        }
    }
    if (clients.size != 1 || clients.any { it.descriptor.roots.map { root -> root.url }.toSet() != roots ||
            (it.descriptor as? GoLspDescriptor)?.let { descriptor ->
                descriptor.workspaceUrls != workspaceUrls || descriptor.contextState != next.contexts
            } != false }) {
        // A changed package graph may need a fresh gopls View even when VFS roots are identical.
        // The descriptor captures the new graph on restart; an unchanged Refresh cannot restart it again.
        project.getService(GoVisionRevision::class.java).changed(discardTargets = true)
        GoResearchTrace.event(project, "lsp.restart.request", "reason=$researchReason")
        manager.stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java)
    }
}

internal class GoLspDescriptor private constructor(project: Project, private val executable: String, private val goRoots: GoLspRoots) :
    LspClientDescriptor(project, "gopls", *goRoots.routing.toTypedArray()), Lsp4jServerWrapperCreator {
    constructor(project: Project, executable: String) : this(project, executable, goLspRoots(project))

    internal val researchId = GoResearchTrace.id()
    private val researchAttempts = AtomicInteger()
    private val researchMappings = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    init {
        if (GoResearchTrace.enabled(project)) GoResearchTrace.event(project, "lsp.descriptor", "descriptor=$researchId workspace=${goRoots.workspace.joinToString(",") { GoResearchTrace.path(it.path) }} routing=${goRoots.routing.joinToString(",") { GoResearchTrace.path(it.path) }} contexts=${goRoots.contexts.size}")
    }
    internal val workspaceUrls = goRoots.workspace.map { it.url }.toSet()
    internal val contextState = goRoots.contexts

    // Internal connector hook in the pinned SDK; isolate the temporary adapter.
    override fun wrapLsp4jServer(lsp4jServer: LanguageServer): LanguageServer = wrapGoInlayServer(lsp4jServer)

    @Suppress("DEPRECATION")
    override fun createInitializeParams(): InitializeParams = super.createInitializeParams().apply {
        val folders = goRoots.workspace.map { WorkspaceFolder(getFileUri(it), it.name) }
        workspaceFolders = folders
        rootUri = goRoots.workspace.singleOrNull()?.let { getFileUri(it) }
        rootPath = goRoots.workspace.singleOrNull()?.path
        if (GoResearchTrace.enabled(project)) GoResearchTrace.event(project, "lsp.initialize.params", "descriptor=$researchId folders=${folders.joinToString(",") { GoResearchTrace.uri(it.uri) }} rootUri=${GoResearchTrace.uri(rootUri)} rootPath=${GoResearchTrace.path(rootPath)}")
    }
    override fun isSupportedFile(file: VirtualFile): Boolean = isGoFile(file)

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

    private val invocation = requireNotNull(GoToolchain.invocation(ProbeSettings.projectConfiguration(project))) { "Go executable unavailable" }
    internal val probeConfiguration = ProbeSettings.configuration(project) + mapOf("buildFlags" to invocation.packageFlags)
    internal val configurationRequests = AtomicInteger()

    override val lspServerListener = object : com.intellij.platform.lsp.api.LspServerListener {
        override fun serverInitialized(params: org.eclipse.lsp4j.InitializeResult) {
            GoResearchTrace.event(project, "lsp.initialized", "descriptor=$researchId lastCommandAttempt=${researchAttempts.get()}")
            GoEditorDecorations.refresh(project)
        }
        override fun serverStopped(shutdownNormally: Boolean) {
            GoResearchTrace.event(project, "lsp.stopped", "descriptor=$researchId lastCommandAttempt=${researchAttempts.get()} normal=$shutdownNormally")
            GoEditorDecorations.refresh(project)
        }
    }

    override val lspCustomization: LspCustomization = object : LspCustomization() {
        override val commandsCustomizer = object : LspCommandsSupport() {
            override fun executeCommand(lspClient: LspClient, contextFile: VirtualFile, command: Command) {
                if (!goCommandChangesLibraries(command.command)) {
                    super.executeCommand(lspClient, contextFile, command)
                    return
                }
                // gopls edits open manifests through WorkspaceEdit; Go CLI reads disk.
                // Save only previously clean module documents for explicit go.mod actions.
                val documents = FileDocumentManager.getInstance()
                val cleanManifests = if (contextFile.name == "go.mod") {
                    listOfNotNull(contextFile, contextFile.parent?.findChild("go.sum"))
                        .mapNotNull(documents::getCachedDocument)
                        .filterNot(documents::isDocumentUnsaved)
                } else emptyList()
                // Preserve the platform's request dispatch and arguments. Attach
                // a completion hook to the same future, not a second invocation.
                lspClient.sendNotification { server ->
                    server.workspaceService.executeCommand(ExecuteCommandParams(command.command, command.arguments))
                        .whenComplete { _, error ->
                            if (error == null) ApplicationManager.getApplication().invokeLater {
                                if (!project.isDisposed && TrustedProjects.isProjectTrusted(project) && ProbeSettings.autoLibraries(project)) {
                                    if (LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java).any { it === lspClient }) {
                                        for (document in cleanManifests) {
                                            if (documents.getFile(document)?.isValid == true && documents.isDocumentUnsaved(document))
                                                documents.saveDocument(document)
                                        }
                                    }
                                    project.getService(GoLibrarySynchronizer::class.java).request(false)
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
                lspClient, file, if (file.extension == "go") false else ideCanOptimizeImportsInThisFileItself
            )
        }
        override val inheritanceMarkersCustomizer = object : LspInheritanceMarkersSupport() {
            override fun shouldAskServerForMarkers(file: VirtualFile) = false
            override fun isMethodLikeSymbol(kind: SymbolKind) = false
            override fun isClassLikeSymbol(kind: SymbolKind) = kind == SymbolKind.Interface
        }
        override val diagnosticsCustomizer = object : LspDiagnosticsSupport() {
            override fun createAnnotation(holder: AnnotationHolder, diagnostic: Diagnostic, textRange: TextRange, quickFixes: List<IntentionAction>) {
                // Diagnostic evidence only when this debug category is explicitly enabled.
                // No paths, source text, message, arguments or project data in the trace.
                if (GO_DIAGNOSTIC_LOG.isDebugEnabled) {
                    val start = diagnostic.range.start
                    val end = diagnostic.range.end
                    val document = com.intellij.psi.PsiDocumentManager.getInstance(project).getDocument(holder.currentAnnotationSession.file)
                    val expectedStart = document?.let { goUtf16Offset(start.line, start.character, it.lineCount, it::getLineStartOffset, it::getLineEndOffset) }
                    val expectedEnd = document?.let { goUtf16Offset(end.line, end.character, it.lineCount, it::getLineStartOffset, it::getLineEndOffset) }
                    val matches = expectedStart == textRange.startOffset && expectedEnd == textRange.endOffset
                    GO_DIAGNOSTIC_LOG.debug("Go diagnostic LSP range ${start.line}:${start.character}-${end.line}:${end.character}; editor offsets ${textRange.startOffset}-${textRange.endOffset}; expected UTF-16 offsets $expectedStart-$expectedEnd; matches=$matches")
                }
                super.createAnnotation(holder, diagnostic, textRange, quickFixes)
                if (ProbeSettings.autoUnusedImports() && diagnostic.severity == DiagnosticSeverity.Error) {
                    Logger.getInstance("openide.go.imports.auto").debug("Auto import annotation hook received an error")
                    val psiFile = holder.currentAnnotationSession.file
                    if (psiFile.virtualFile?.extension == "go") {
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
                isGoFile(file) && (probeConfiguration["hints"] as? Map<*, *>)?.values?.any { it == true } == true
        }
        override val semanticTokensCustomizer: LspSemanticTokensSupport = object : LspSemanticTokensSupport() {
            @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
            override fun getTextAttributesKey(tokenType: String, tokenModifiers: List<String>): TextAttributesKey? {
                val key = goSemanticKind(tokenType, tokenModifiers)?.let(GoColors.semantic::get)
                    ?: super.getTextAttributesKey(tokenType, tokenModifiers)
                if (GoResearchTrace.enabled(project)) {
                    val mapping = "type=${GoResearchTrace.token(tokenType)} modifiers=${tokenModifiers.map(GoResearchTrace::token).sorted()} key=${GoResearchTrace.key(key?.externalName)}"
                    if (researchMappings.size < 128 && researchMappings.add(mapping)) GoResearchTrace.event(project, "semantic.mapping", "descriptor=$researchId $mapping")
                }
                return key
            }
            override fun shouldAskServerForSemanticTokens(file: PsiFile): Boolean =
                probeConfiguration["semanticTokens"] == true && file.virtualFile?.let { isGoFile(it) && it.extension == "go" } == true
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

    override fun createInitializationOptions(): Any = probeConfiguration

    override fun getWorkspaceConfiguration(item: ConfigurationItem): Any {
        configurationRequests.incrementAndGet()
        val section = item.section.orEmpty()
        return when {
            section.isEmpty() || section == "gopls" -> probeConfiguration
            section.startsWith("gopls.") -> {
                var value: Any? = probeConfiguration
                for (key in section.removePrefix("gopls.").split('.')) value = (value as? Map<*, *>)?.get(key)
                value ?: emptyMap<String, Any>()
            }
            else -> emptyMap<String, Any>()
        }
    }

    override fun createCommandLine(): GeneralCommandLine {
        if (GoResearchTrace.enabled(project)) GoResearchTrace.event(project, "lsp.commandLine", "descriptor=$researchId attempt=${researchAttempts.incrementAndGet()} cwd=${GoResearchTrace.path(project.basePath)} gowork=${when (invocation.environment["GOWORK"]) { null -> "unset"; "off" -> "off"; "" -> "empty"; else -> "explicit" }}")
        return GeneralCommandLine(executable, "serve")
            .withWorkDirectory(requireNotNull(project.basePath))
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
            .withEnvironment(invocation.environment)
    }
}

/** Temporary native configuration action for the focused P2a acceptance test. */
class ConfigureGoplsAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val input = Messages.showInputDialog(
            e.project,
            "Absolute path to the installed gopls executable. Leave empty to autodetect. " +
                "This setting applies to trusted local projects. Settings apply to the current session on restart.",
            "Go Tools: Configure gopls",
            null,
            configuredGopls().orEmpty(),
            null
        ) ?: return
        val value = input.trim().removeSurrounding("\"")
        val properties = PropertiesComponent.getInstance()
        if (value.isEmpty()) {
            properties.unsetValue(GOPLS_PATH_KEY)
        } else {
            val path = try {
                Path.of(value)
            } catch (_: InvalidPathException) {
                null
            }
            if (path == null || !path.isAbsolute || value.startsWith("\\\\") || value.startsWith("//")) {
                Messages.showErrorDialog(e.project, "Enter an absolute local executable path.", "Go Tools")
                return
            }
            properties.setValue(GOPLS_PATH_KEY, path.normalize().toString())
        }
        GoToolchain.clear()
        e.project?.let { GoResearchTrace.configuration(it, "configure_gopls"); GoResearchTrace.event(it, "lsp.restart.request", "reason=configure_gopls"); com.intellij.platform.lsp.api.LspClientManager.getInstance(it).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java) }
    }
}
