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
internal class GoWorkspaceEditor(private val project: Project) : JPanel(java.awt.BorderLayout()) {
    private var contexts = emptyList<GoResolutionContext>()
    private var busy = false
    init {
        add(JLabel("Edit saved go.work:"), java.awt.BorderLayout.NORTH)
        add(GoActionPanel().apply {
        for ((label, kind) in listOf("Add use…" to GoWorkspaceEditKind.USE, "Drop use…" to GoWorkspaceEditKind.DROP_USE,
            "Add replace…" to GoWorkspaceEditKind.REPLACE, "Drop replace…" to GoWorkspaceEditKind.DROP_REPLACE)) {
            add(JButton(label).apply { addActionListener { edit(kind) } })
        }
        }, java.awt.BorderLayout.CENTER)
    }
    fun observe(snapshot: GoProjectSnapshot) {
        contexts = snapshot.currentContexts.filter { it.workspace != null }.distinctBy { it.workspace }
        val enabled = !project.isDisposed && isDedicatedGoProject(project) && TrustedProjects.isProjectTrusted(project) && contexts.isNotEmpty()
        components.filterIsInstance<GoActionPanel>().flatMap { it.components.toList() }.forEach {
            it.isEnabled = enabled
            (it as? JComponent)?.toolTipText = if (enabled) null else "Requires a trusted dedicated Go project and an observed workspace"
        }
    }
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
        val stamp = file.modificationStamp
        val operand = when (kind) {
            GoWorkspaceEditKind.USE -> input("Module directory (relative to go.work or absolute)")
            GoWorkspaceEditKind.DROP_USE -> choose("Choose original use path", context.workspaceUses.map { it.diskPath })
            GoWorkspaceEditKind.REPLACE -> input("Old module path[@version]")
            GoWorkspaceEditKind.DROP_REPLACE -> choose("Choose replacement", context.workspaceReplacements.map { versioned(it.oldPath, it.oldVersion) })
        } ?: return
        val replacement = if (kind == GoWorkspaceEditKind.REPLACE) input("New module path@version or local directory") ?: return else null
        val operation = GoWorkspaceEdit(kind, operand, replacement)
        if (runCatching { operation.arguments(path) }.isFailure) { report("Invalid workspace operation."); return }
        val oldReplacement = if (kind == GoWorkspaceEditKind.DROP_REPLACE) context.workspaceReplacements.singleOrNull { versioned(it.oldPath, it.oldVersion) == operand }?.let { versioned(it.newPath, it.newVersion) } else null
        if (Messages.showYesNoDialog(project, "Apply $kind $operand${(replacement ?: oldReplacement)?.let { " → $it" }.orEmpty()} to ${goDisplayNativePath(path)}? Unsaved Project Structure settings are not used.",
                "Edit Go Workspace", Messages.getQuestionIcon()) != Messages.YES) return
        val config = runCatching { ProbeSettings.projectConfiguration(project) }.getOrNull() ?: return
        if (!file.isValid || unsaved() || file.modificationStamp != stamp) { report("Workspace changed; refresh before retrying."); return }
        busy = true
        object : Task.Backgroundable(project, "Edit Go Workspace", true) {
            private var original: ByteArray? = null
            private var changed: ByteArray? = null
            override fun run(indicator: ProgressIndicator) {
                if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
                val invocation = GoToolchain.invocation(config, checkCanceled = indicator::checkCanceled) ?: return
                if (!TrustedProjects.isProjectTrusted(project) || !Files.isRegularFile(path)) return
                fun bounded(file: Path): ByteArray? = Files.newInputStream(file).use { it.readNBytes(1024 * 1024 + 1) }.takeIf { it.size <= 1024 * 1024 }
                val before = bounded(path) ?: return
                original = before
                val tmp = Files.createTempDirectory("go-work-edit-")
                try {
                    val staged = tmp.resolve("go.work")
                    Files.write(staged, before)
                    fun execute(args: List<String>, stdout: ProcessBuilder.Redirect): Boolean {
                        indicator.checkCanceled()
                        if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return false
                        val process = ProcessBuilder(listOf(invocation.executable) + args)
                            .directory(cwd.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(stdout)
                            .apply { environment().clear(); environment().putAll(invocation.environment) }.start()
                        try {
                            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
                            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                                indicator.checkCanceled()
                                if (project.isDisposed || !TrustedProjects.isProjectTrusted(project) || System.nanoTime() >= deadline) return false
                            }
                            return process.exitValue() == 0
                        } finally {
                            if (process.isAlive) {
                                process.descendants().use { it.forEach { child -> child.destroyForcibly() } }
                                process.destroyForcibly(); process.waitFor(1, TimeUnit.SECONDS)
                            }
                        }
                    }
                    if (kind == GoWorkspaceEditKind.DROP_USE || kind == GoWorkspaceEditKind.DROP_REPLACE) {
                        val json = tmp.resolve("work.json")
                        if (!execute(listOf("work", "edit", "-json", staged.toString()), ProcessBuilder.Redirect.to(json.toFile()))) return
                        val observation = com.google.gson.JsonParser.parseString((bounded(json) ?: return).toString(Charsets.UTF_8)).asJsonObject
                        fun field(obj: com.google.gson.JsonObject, key: String) = obj.get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                        val valid = if (kind == GoWorkspaceEditKind.DROP_USE) {
                            observation.get("Use")?.takeIf { it.isJsonArray }?.asJsonArray?.any { field(it.asJsonObject, "DiskPath") == operand } == true
                        } else {
                            val expected = context.workspaceReplacements.singleOrNull { versioned(it.oldPath, it.oldVersion) == operand } ?: return
                            observation.get("Replace")?.takeIf { it.isJsonArray }?.asJsonArray?.any {
                                val old = it.asJsonObject.getAsJsonObject("Old"); val new = it.asJsonObject.getAsJsonObject("New")
                                field(old, "Path") == expected.oldPath && field(old, "Version") == expected.oldVersion &&
                                    field(new, "Path") == expected.newPath && field(new, "Version") == expected.newVersion
                            } == true
                        }
                        if (!valid) return
                    }
                    if (!execute(operation.arguments(staged), ProcessBuilder.Redirect.DISCARD)) return
                    val after = bounded(staged) ?: return
                    indicator.checkCanceled()
                    // Refresh outside EDT/write lock, then compare actual bytes. Publication
                    // checks the original VFS stamp and dirty state again under write access.
                    file.refresh(false, false)
                    if (file.modificationStamp != stamp || bounded(path)?.contentEquals(before) != true) return
                    changed = after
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
