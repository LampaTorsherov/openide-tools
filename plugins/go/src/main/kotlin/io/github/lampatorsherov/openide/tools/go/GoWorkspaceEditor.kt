package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import java.awt.FlowLayout
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.swing.*

/** Explicit operations on a saved manifest; Go edits a private copy and native
 * WriteCommandAction publishes it only if the live file is still unchanged. */
internal class GoWorkspaceEditor(private val project: Project) : JPanel(FlowLayout(FlowLayout.LEFT)) {
    private var contexts = emptyList<GoResolutionContext>()
    private var busy = false
    init {
        add(JLabel("Edit saved go.work:"))
        for ((label, kind) in listOf("Add use…" to GoWorkspaceEditKind.USE, "Drop use…" to GoWorkspaceEditKind.DROP_USE,
            "Add replace…" to GoWorkspaceEditKind.REPLACE, "Drop replace…" to GoWorkspaceEditKind.DROP_REPLACE)) {
            add(JButton(label).apply { addActionListener { edit(kind) } })
        }
    }
    fun observe(snapshot: GoProjectSnapshot) { contexts = snapshot.currentContexts.filter { it.workspace != null }.distinctBy { it.workspace } }
    private fun report(message: String) = Messages.showErrorDialog(project, message, "Go Workspace")
    private fun choose(prompt: String, choices: List<String>): String? {
        if (choices.isEmpty()) { report("No saved workspace entries are available. Refresh the saved configuration first."); return null }
        return if (choices.size == 1) choices.single() else JOptionPane.showInputDialog(this, prompt, "Go Workspace", JOptionPane.PLAIN_MESSAGE,
            null, choices.toTypedArray(), null) as? String
    }
    private fun input(prompt: String) = Messages.showInputDialog(project, prompt, "Go Workspace", null)
    private fun versioned(path: String, version: String) = if (version.isBlank()) path else "$path@$version"
    private fun edit(kind: GoWorkspaceEditKind) {
        if (busy || project.isDisposed) return
        if (!isDedicatedGoProject(project) || !TrustedProjects.isProjectTrusted(project)) { report("A trusted dedicated Go project is required."); return }
        val selected = choose("Choose saved workspace", contexts.mapNotNull { it.workspace?.toString() }) ?: return
        val context = contexts.firstOrNull { it.workspace?.toString() == selected } ?: return
        val path = context.workspace ?: return
        val cwd = path.parent ?: return
        val file = LocalFileSystem.getInstance().findFileByNioFile(path) ?: run { report("Workspace file is unavailable."); return }
        val documents = FileDocumentManager.getInstance()
        fun unsaved() = documents.getCachedDocument(file)?.let { documents.isDocumentUnsaved(it) } == true
        if (!file.isValid || !file.isWritable || unsaved()) { report("Save the workspace document and make it writable before editing."); return }
        val operand = when (kind) {
            GoWorkspaceEditKind.USE -> input("Module directory (relative to go.work or absolute)")
            GoWorkspaceEditKind.DROP_USE -> choose("Choose original use path", context.workspaceUses.map { it.diskPath })
            GoWorkspaceEditKind.REPLACE -> input("Old module path[@version]")
            GoWorkspaceEditKind.DROP_REPLACE -> choose("Choose replacement", context.workspaceReplacements.map { versioned(it.oldPath, it.oldVersion) })
        } ?: return
        val replacement = if (kind == GoWorkspaceEditKind.REPLACE) input("New module path@version or local directory") ?: return else null
        val operation = GoWorkspaceEdit(kind, operand, replacement)
        if (runCatching { operation.arguments(path) }.isFailure) { report("Invalid workspace operation."); return }
        if (Messages.showYesNoDialog(project, "Apply this explicit operation to the saved go.work? Unsaved Project Structure settings are not used.",
                "Edit Go Workspace", Messages.getQuestionIcon()) != Messages.YES) return
        val config = runCatching { ProbeSettings.projectConfiguration(project) }.getOrNull() ?: return
        val stamp = file.modificationStamp
        busy = true
        object : Task.Backgroundable(project, "Edit Go Workspace", true) {
            private var original: ByteArray? = null
            private var changed: ByteArray? = null
            override fun run(indicator: ProgressIndicator) {
                val invocation = GoToolchain.invocation(config) ?: return
                if (!TrustedProjects.isProjectTrusted(project) || !Files.isRegularFile(path) || Files.size(path) > 1024 * 1024) return
                val before = Files.readAllBytes(path)
                original = before
                val tmp = Files.createTempDirectory("go-work-edit-")
                try {
                    val staged = tmp.resolve("go.work")
                    Files.write(staged, before)
                    val process = ProcessBuilder(listOf(invocation.executable) + operation.arguments(staged))
                        .directory(cwd.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .apply { environment().clear(); environment().putAll(invocation.environment) }.start()
                    try {
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
                        while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                            indicator.checkCanceled()
                            if (project.isDisposed || !TrustedProjects.isProjectTrusted(project) || System.nanoTime() >= deadline) return
                        }
                        if (process.exitValue() == 0 && Files.size(staged) <= 1024 * 1024) changed = Files.readAllBytes(staged)
                    } finally {
                        if (process.isAlive) {
                            process.descendants().use { it.forEach { child -> child.destroyForcibly() } }
                            process.destroyForcibly(); process.waitFor(1, TimeUnit.SECONDS)
                        }
                    }
                } finally { tmp.toFile().deleteRecursively() }
            }
            override fun onSuccess() {
                if (project.isDisposed) return
                val before = original; val after = changed
                if (before == null || after == null) { report("Go rejected the operation or could not complete it. The original manifest was not changed."); return }
                if (before.contentEquals(after)) return
                try {
                    WriteCommandAction.runWriteCommandAction(project, "Edit Go Workspace", null, Runnable {
                        check(TrustedProjects.isProjectTrusted(project) && file.isValid && file.isWritable && !unsaved() && file.modificationStamp == stamp)
                        check(Files.size(path) == before.size.toLong() && Files.readAllBytes(path).contentEquals(before))
                        file.setBinaryContent(after)
                    })
                    // Native VFS event plus explicit user refresh through the existing owner.
                    project.getService(GoLibrarySynchronizer::class.java).request(explicit = true)
                } catch (_: Exception) { report("Workspace changed while the operation was running or could not be written. Reload the actual file before retrying.") }
            }
            override fun onFinished() { busy = false }
        }.queue()
    }
}
