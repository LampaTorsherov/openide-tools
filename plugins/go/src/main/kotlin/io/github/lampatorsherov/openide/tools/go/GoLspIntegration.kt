package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.configurations.GeneralCommandLine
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
import org.eclipse.lsp4j.ConfigurationItem
import java.util.concurrent.atomic.AtomicInteger
import java.nio.file.InvalidPathException
import java.nio.file.Path

private const val GOPLS_PATH_KEY = "openide.tools.go.gopls.path"

// Machine-specific executable path; never take an executable path from a checkout.
internal fun configuredGopls(): String? =
    PropertiesComponent.getInstance().getValue(GOPLS_PATH_KEY)?.takeIf { it.isNotBlank() }

// P2a deliberately supports local roots only. Remote/WSL need an environment-aware implementation.
private fun isLocalProject(project: Project): Boolean {
    val path = project.basePath ?: return false
    return !path.startsWith("//") && !path.startsWith("\\\\")
}

private fun isGoFile(file: VirtualFile): Boolean =
    file.isValid && !file.isDirectory && file.isInLocalFileSystem && file.extension == "go"

class GoLspIntegrationProvider : LspIntegrationProvider {
    override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
        if (!isGoFile(file) || !isLocalProject(project) || !TrustedProjects.isProjectTrusted(project)) return
        val executable = configuredGopls() ?: return
        clientStarter.ensureClientStarted(GoLspDescriptor(project, executable))
    }
}

internal class GoLspDescriptor(project: Project, private val executable: String) :
    ProjectWideLspClientDescriptor(project, "gopls") {
    override fun isSupportedFile(file: VirtualFile): Boolean = isGoFile(file)

    override fun getLanguageId(file: VirtualFile): String = "go"

    internal val probeConfiguration = ProbeSettings.configuration()
    internal val configurationRequests = AtomicInteger()

    override val lspCustomization: LspCustomization = object : LspCustomization() {
        override val inlayHintCustomizer: LspInlayHintSupport = object : LspInlayHintSupport() {
            @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
            override fun shouldAskServerForInlayHints(file: VirtualFile): Boolean =
                isGoFile(file) && (probeConfiguration["hints"] as? Map<*, *>)?.values?.any { it == true } == true
        }
        override val semanticTokensCustomizer: LspSemanticTokensSupport = object : LspSemanticTokensSupport() {
            @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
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

    override fun createInitializationOptions(): Any = probeConfiguration

    override fun getWorkspaceConfiguration(item: ConfigurationItem): Any {
        configurationRequests.incrementAndGet()
        val section = item.section.orEmpty()
        return when {
            section.isEmpty() || section == "gopls" -> probeConfiguration
            section.startsWith("gopls.") -> probeConfiguration[section.removePrefix("gopls.")] ?: emptyMap<String, Any>()
            else -> emptyMap<String, Any>()
        }
    }

    override fun createCommandLine(): GeneralCommandLine =
        GeneralCommandLine(executable, "serve")
            .withWorkDirectory(requireNotNull(project.basePath))
}

/** Temporary native configuration action for the focused P2a acceptance test. */
class ConfigureGoplsAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val input = Messages.showInputDialog(
            e.project,
            "Absolute path to the installed gopls executable. Leave empty to disable. " +
                "This setting applies to trusted local projects. Restart OpenIDE after changing it.",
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
        Messages.showInfoMessage(e.project, "Restart OpenIDE to apply the change.", "Go Tools")
    }
}
