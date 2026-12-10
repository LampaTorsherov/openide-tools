package io.github.lampatorsherov.openide.tools.remote

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.Messages
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.platform.eel.provider.toEelApi
import com.intellij.platform.eel.provider.asEelPath
import com.intellij.platform.eel.spawnProcess
import com.intellij.platform.eel.provider.utils.readAllBytes
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path

/** On-demand inspection of the already-open environment, never provisions an arbitrary SSH host. */
class RemoteEngineeringProbe : DumbAwareAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val base = project.basePath ?: return
        if (Messages.showYesNoDialog(project,
                "Inspect the current project's environment and run a read-only OS version command? " +
                    "For WSL the platform may initialize its existing environment agent. No SSH host will be contacted by this action.",
                "Remote Tools Engineering Probe", null) != Messages.YES) return
        object : Task.Backgroundable(project, "Remote Tools Engineering Probe", true) {
            private var report: Path? = null
            override fun run(indicator: ProgressIndicator) {
                val out = StringBuilder("Remote Engineering Probe dev.2\nBuild: ${ApplicationInfo.getInstance().build.asString()}\n")
                out.appendLine("API visibility (not a remote connection):")
                for (name in listOf(
                    "com.intellij.platform.eel.EelApi",
                    "com.intellij.platform.eel.EelDescriptor",
                    "com.intellij.platform.eel.provider.EelMachineResolver",
                    "com.intellij.platform.eel.provider.EelEnvironmentInitializer",
                    "com.intellij.platform.eel.tcp.TcpEelMachine",
                    "com.intellij.platform.eel.tcp.TcpEelEnvironmentInitializer",
                    "com.intellij.platform.ijent.IjentDeployer",
                    "com.intellij.platform.ijent.spi.IjentConnectionStrategy",
                    "com.intellij.platform.ijent.spi.IjentSessionProvider",
                    "com.intellij.platform.ijent.community.impl.nio.IjentNioFileSystemProvider"
                )) {
                    indicator.checkCanceled()
                    try {
                        val c = Class.forName(name, false, javaClass.classLoader)
                        out.appendLine("$name: visible")
                        c.declaredMethods.filter { java.lang.reflect.Modifier.isPublic(it.modifiers) }.map { it.toGenericString() }.sorted().forEach { out.appendLine("  $it") }
                    } catch (x: Exception) { out.appendLine("$name: ${x.javaClass.simpleName}") }
                    catch (x: LinkageError) { out.appendLine("$name: ${x.javaClass.simpleName}") }
                }
                indicator.checkCanceled()
                try {
                    val normalized = base.replace('\\', '/')
                    val wsl = normalized.startsWith("//wsl$/", true) || normalized.startsWith("//wsl.localhost/", true)
                    val unc = normalized.startsWith("//")
                    if (unc && !wsl) {
                        out.appendLine("SKIP environment execution: unknown routed/UNC root")
                    } else runBlocking {
                        withTimeout(12_000) {
                            val root = Path.of(base)
                            val descriptor = project.getEelDescriptor()
                            val eel = descriptor.toEelApi()
                            out.appendLine("Descriptor implementation: ${descriptor.javaClass.name}")
                            out.appendLine("EEL implementation: ${eel.javaClass.name}")
                            out.appendLine("Platform implementation: ${eel.platform.javaClass.name}")
                            out.appendLine("Root NIO directory: ${Files.isDirectory(root)}")
                            val targetRoot = root.asEelPath()
                            out.appendLine("Path mapping: ${targetRoot.javaClass.name}")
                            val windows = !wsl && System.getProperty("os.name").startsWith("Windows", true)
                            val executable = if (windows) Path.of(requireNotNull(System.getenv("SystemRoot")), "System32", "cmd.exe").toString() else "/bin/uname"
                            val args = if (windows) arrayOf("/d", "/c", "ver") else arrayOf("-s")
                            val builder = eel.exec.spawnProcess(executable).workingDirectory(targetRoot)
                            val proc = if (windows) builder.args(args[0], args[1], args[2]).eelIt() else builder.args(args[0]).eelIt()
                            val exit = proc.exitCode.await()
                            val result = proc.stdout.readAllBytes().toString(Charsets.UTF_8).trim().take(200)
                            out.appendLine("EEL execution: exit=$exit; stdout=$result")
                        }
                    }
                } catch (x: com.intellij.openapi.progress.ProcessCanceledException) { throw x }
                catch (x: Exception) { out.appendLine("Environment probe: ${x.javaClass.name}") }
                catch (x: LinkageError) { out.appendLine("Environment probe: ${x.javaClass.name}") }
                out.appendLine("SSH provider registration, native remote root, external file events, PTY/Git and reconnect are still UNPROVEN.")
                report = Files.createTempFile("openide-remote-engineering-", ".txt")
                Files.writeString(report!!, out.toString())
            }
            override fun onSuccess() {
                if (!project.isDisposed) Messages.showInfoMessage(project,
                    "Send this report to the maintainer:\n${report}", "Remote Tools Engineering Probe")
            }
            override fun onThrowable(error: Throwable) {
                if (!project.isDisposed) Messages.showErrorDialog(project, error.javaClass.name, "Remote Tools Engineering Probe")
            }
        }.queue()
    }
}
