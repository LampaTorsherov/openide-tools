package io.github.lampatorsherov.openide.tools.remote

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.ui.Messages

class RemotePlatformProbe : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val loader = javaClass.classLoader
        val checks = listOf(
            "EEL" to "com.intellij.platform.eel.EelApi",
            "Machine resolver" to "com.intellij.platform.eel.provider.EelMachineResolver",
            "IJent API" to "com.intellij.platform.ijent.IjentApi",
            "IJent deployer" to "com.intellij.platform.ijent.IjentDeployer",
            "IJent NIO" to "com.intellij.platform.ijent.community.impl.nio.IjentNioFileSystemProvider"
        )
        val report = buildString {
            appendLine("Build: ${ApplicationInfo.getInstance().build.asString()}")
            appendLine("Plugin loaded; public API: ${com.intellij.platform.eel.EelApi::class.java.name}")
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
        Messages.showInfoMessage(e.project, report, "Remote Tools: Platform Probe")
    }
}
