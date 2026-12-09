package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.ui.Messages

class GoPlatformProbe : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val loader = javaClass.classLoader
        val checks = listOf(
            "Native LSP" to "com.intellij.platform.lsp.api.LspIntegrationProvider",
            "CodeLens" to "com.intellij.platform.lsp.api.customization.LspCodeLensCustomizer",
            "Command customization" to "com.intellij.platform.lsp.api.customization.LspCommandsCustomizer"
        )
        val report = buildString {
            appendLine("Build: ${ApplicationInfo.getInstance().build.asString()}")
            appendLine("Plugin loaded; public API: ${com.intellij.platform.lsp.api.LspIntegrationProvider::class.java.name}")
            appendLine()
            for ((label, name) in checks) {
                val status = try {
                    Class.forName(name, false, loader)
                    "visible"
                } catch (_: ClassNotFoundException) {
                    "not visible"
                } catch (error: LinkageError) {
                    "linkage error: ${error.javaClass.simpleName}"
                }
                appendLine("$label: $status")
            }
            append("Class visibility only; no server or SSH connection started.")
        }
        Messages.showInfoMessage(e.project, report, "Go Tools: Platform Probe")
    }
}
