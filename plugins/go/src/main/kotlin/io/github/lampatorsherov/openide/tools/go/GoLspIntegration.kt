package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.application.ReadAction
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
import com.intellij.platform.lsp.api.ProjectWideLspClientDescriptor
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
private fun isLocalProject(project: Project): Boolean {
    val path = project.basePath ?: return false
    return !path.startsWith("//") && !path.startsWith("\\\\")
}

private fun isGoFile(file: VirtualFile): Boolean =
    file.isValid && !file.isDirectory && file.isInLocalFileSystem && (file.extension == "go" || file.name in setOf("go.mod", "go.sum", "go.work", "go.work.sum"))

private val MISSING_GOPLS = Key.create<Boolean>("openide.go.missing.gopls")
internal fun isGoProject(project: Project): Boolean = ReadAction.compute<Boolean, RuntimeException> {
    if (project.isDisposed) return@compute false
    if (ModuleManager.getInstance(project).modules.any { ModuleType.get(it).id == GO_MODULE }) return@compute true
    val root = project.basePath?.let { LocalFileSystem.getInstance().findFileByPath(it.replace('\\', '/')) } ?: return@compute false
    root.findChild("go.mod") != null || root.findChild("go.work") != null
}
class GoLspIntegrationProvider : LspIntegrationProvider {
    override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
        if (!isGoFile(file) || !isLocalProject(project) || !TrustedProjects.isProjectTrusted(project) || !isGoProject(project)) return
        val executable = GoToolchain.gopls()
        if (executable == null) {
            if (project.getUserData(MISSING_GOPLS) != true) {
                project.putUserData(MISSING_GOPLS, true)
                NotificationGroupManager.getInstance().getNotificationGroup("OpenIDE Go Tools")
                    .createNotification("gopls not found. Configure its path in Settings > Go, or install it yourself: go install golang.org/x/tools/gopls@latest", NotificationType.WARNING).notify(project)
            }
            return
        }
        project.putUserData(MISSING_GOPLS, null)
        clientStarter.ensureClientStarted(GoLspDescriptor(project, executable))
    }
}

internal class GoLspDescriptor(project: Project, private val executable: String) :
    ProjectWideLspClientDescriptor(project, "gopls") {
    override fun isSupportedFile(file: VirtualFile): Boolean = isGoFile(file)

    override fun getLanguageId(file: VirtualFile): String = if (file.extension == "go") "go" else file.name

    internal val probeConfiguration = ProbeSettings.configuration(project)
    internal val configurationRequests = AtomicInteger()

    override val lspServerListener = object : com.intellij.platform.lsp.api.LspServerListener {
        override fun serverInitialized(params: org.eclipse.lsp4j.InitializeResult) {
            GoEditorDecorations.refresh(project)
        }
        override fun serverStopped(shutdownNormally: Boolean) {
            GoEditorDecorations.refresh(project)
        }
    }

    override val lspCustomization: LspCustomization = object : LspCustomization() {
        override val inheritanceMarkersCustomizer = object : LspInheritanceMarkersSupport() {
            override fun shouldAskServerForMarkers(file: VirtualFile) = file.extension == "go" && ProbeSettings.enabled("markers")
            override fun isMethodLikeSymbol(kind: SymbolKind) = false
            override fun isClassLikeSymbol(kind: SymbolKind) = kind == SymbolKind.Interface
        }
        override val diagnosticsCustomizer = object : LspDiagnosticsSupport() {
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
            override fun getTextAttributesKey(tokenType: String, tokenModifiers: List<String>): TextAttributesKey? =
                when {
                    tokenType == "number" -> GoColors.NUMBER
                    tokenType in setOf("variable", "keyword", "macro", "property") && "defaultLibrary" in tokenModifiers && ("readonly" in tokenModifiers || "bool" in tokenModifiers) -> GoColors.PREDECLARED_CONSTANT
                    else -> super.getTextAttributesKey(tokenType, tokenModifiers)
                }
            override fun shouldAskServerForSemanticTokens(file: PsiFile): Boolean =
                probeConfiguration["semanticTokens"] == true && file.virtualFile?.let(::isGoFile) == true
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

    override fun createInitializeParams(): org.eclipse.lsp4j.InitializeParams =
        super.createInitializeParams().apply {
            // Preserve all platform capabilities and only opt into hierarchical symbols.
            val client = capabilities ?: org.eclipse.lsp4j.ClientCapabilities().also { capabilities = it }
            val document = client.textDocument ?: org.eclipse.lsp4j.TextDocumentClientCapabilities().also { client.textDocument = it }
            val symbols = document.documentSymbol ?: org.eclipse.lsp4j.DocumentSymbolCapabilities().also { document.documentSymbol = it }
            symbols.hierarchicalDocumentSymbolSupport = true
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

    override fun createCommandLine(): GeneralCommandLine =
        GeneralCommandLine(executable, "serve")
            .withWorkDirectory(requireNotNull(project.basePath))
            .withEnvironment(GoToolchain.environment(probeConfiguration))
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
        e.project?.let { com.intellij.platform.lsp.api.LspClientManager.getInstance(it).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java) }
    }
}
