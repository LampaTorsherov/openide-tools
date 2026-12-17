package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.*

/** Explicit operations on a saved manifest; Go edits a private copy and native
 * WriteCommandAction publishes it only if the live file is still unchanged. */
internal class GoWorkspaceEditor(private val project: Project) : JPanel(java.awt.BorderLayout()), GoWidthAware {
    companion object {
        private val editingWorkspaces = mutableSetOf<Path>()
    }
    private var contexts = emptyList<GoResolutionContext>()
    private var selectedEntry: GoObservationKey? = null
    private val active = JComboBox<Path>()
    private val status = GoComment()
    private val addUse = JButton("Add use…")
    private val addReplace = JButton("Add replace…")
    private val remove = JButton("Remove selected")
    private var busy = false
    private var observationsReady = false
    fun observationsPublished() { observationsReady = true; updateActions() }
    override fun preferredAtWidth(width: Int): java.awt.Dimension = (components.firstOrNull() as? GoForm)?.preferredAtWidth(width) ?: preferredSize
    private fun setBusy(value: Boolean) { busy = value; updateActions() }
    private fun current() = contexts.firstOrNull { it.workspace == active.selectedItem }
    private fun selectedOperation(): GoWorkspaceEdit? {
        val context = current() ?: return null
        val key = selectedEntry ?: return null
        if (key.context != context.key || key.subject.firstOrNull() != context.workspace) return null
        return when (key.kind) {
            "workspace-use" -> context.workspaceUses.singleOrNull { it.diskPath == key.subject.getOrNull(1) }
                ?.let { GoWorkspaceEdit(GoWorkspaceEditKind.DROP_USE, it.diskPath) }
            "workspace-replace" -> context.workspaceReplacements.singleOrNull { it.oldPath == key.subject.getOrNull(1) && it.oldVersion == key.subject.getOrNull(2) }
                ?.let { GoWorkspaceEdit(GoWorkspaceEditKind.DROP_REPLACE, versioned(it.oldPath, it.oldVersion)) }
            else -> null
        }
    }
    private fun updateActions() {
        val enabled = observationsReady && !busy && !project.isDisposed && isDedicatedGoProject(project) && TrustedProjects.isProjectTrusted(project) && current() != null
        active.isEnabled = !busy && contexts.isNotEmpty()
        active.toolTipText = (active.selectedItem as? Path)?.let(::goDisplayNativePath)
        addUse.isEnabled = enabled; addReplace.isEnabled = enabled; remove.isEnabled = enabled && selectedOperation() != null
        status.text = when {
            busy -> "Editing saved workspace…"
            project.isDisposed || !isDedicatedGoProject(project) || !TrustedProjects.isProjectTrusted(project) -> "Workspace edits require a trusted local Go project."
            current() == null -> "No current go.work observed. Select a workspace or refresh saved configuration."
            !observationsReady -> "Updating saved workspace observations…"
            else -> "Changes to saved go.work are previewed before writing; unsaved Settings are not used."
        }
    }
    fun selectEntry(key: GoObservationKey?) {
        selectedEntry = key
        val path = key?.subject?.firstOrNull() as? Path
        if (path != null && contexts.any { it.workspace == path }) active.selectedItem = path
        updateActions()
    }
    private data class WorkspaceIdentity(val real: Path, val key: Any?, val created: java.nio.file.attribute.FileTime)
    private fun workspaceIdentity(path: Path): WorkspaceIdentity {
        val real = path.toRealPath()
        val attrs = Files.readAttributes(real, java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
        require(attrs.isRegularFile)
        return WorkspaceIdentity(real, attrs.fileKey(), attrs.creationTime())
    }
    private fun confirmPreview(path: Path, changes: String, before: ByteArray, after: ByteArray): Boolean {
        val dialog = object : com.intellij.openapi.ui.DialogWrapper(this@GoWorkspaceEditor, true) {
            init { title = "Edit Go Workspace"; init() }
            override fun createCenterPanel(): JComponent = JPanel(java.awt.BorderLayout()).apply {
                add(GoComment("Apply the following Go-generated changes to ${goDisplayNativePath(path)}? Unsaved Project Structure settings are not used."), java.awt.BorderLayout.NORTH)
                val factory = com.intellij.diff.DiffContentFactory.getInstance()
                val panel = com.intellij.diff.DiffManager.getInstance().createRequestPanel(project, disposable, null)
                panel.setRequest(com.intellij.diff.requests.SimpleDiffRequest("Saved go.work changes",
                    factory.create(project, before.toString(Charsets.UTF_8)), factory.create(project, after.toString(Charsets.UTF_8)), "Before", "After"))
                add(panel.component.apply { preferredSize = com.intellij.util.ui.JBUI.size(720, 420) }, java.awt.BorderLayout.CENTER)
                add(goRowsScroll(JTextArea(changes, 3, 40).apply { isEditable = false; lineWrap = true; caretPosition = 0 }), java.awt.BorderLayout.SOUTH)
            }
        }
        return dialog.showAndGet()
    }
    private fun bounded(file: Path): ByteArray? = Files.newInputStream(file).use { it.readNBytes(1024 * 1024 + 1) }.takeIf { it.size <= 1024 * 1024 }
    init {
        active.renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int, selected: Boolean, focus: Boolean): java.awt.Component {
                super.getListCellRendererComponent(list, value, index, selected, focus)
                putClientProperty("html.disable", true)
                val path = value as? Path
                text = path?.let {
                    val name = it.parent?.fileName?.toString()?.let { parent -> "$parent/${it.fileName}" } ?: it.toString()
                    if (contexts.count { ctx -> ctx.workspace?.parent?.fileName == it.parent?.fileName } > 1) goDisplayNativePath(it) else name
                } ?: "No workspace"
                toolTipText = path?.let(::goDisplayNativePath)
                return this
            }
        }
        active.prototypeDisplayValue = Path.of("go.work")
        active.addActionListener { updateActions() }
        addUse.addActionListener { edit(GoWorkspaceEditKind.USE) }
        addReplace.addActionListener { edit(GoWorkspaceEditKind.REPLACE) }
        remove.addActionListener { selectedOperation()?.let { edit(it.kind, it) } }
        add(GoForm().apply {
            field("Saved workspace", active)
            full(status)
            full(GoActionPanel().apply { add(addUse); add(addReplace); add(remove) })
            finish()
        }, java.awt.BorderLayout.CENTER)
        updateActions()
    }
    fun observe(snapshot: GoProjectSnapshot) {
        val prior = active.selectedItem
        observationsReady = false; selectedEntry = null
        contexts = snapshot.currentContexts.filter { it.workspace != null && it.status in setOf(GoResolutionStatus.RESOLVED, GoResolutionStatus.PARTIAL) }.distinctBy { it.workspace }
        active.model = DefaultComboBoxModel(contexts.mapNotNull { it.workspace }.toTypedArray())
        if (contexts.any { it.workspace == prior }) active.selectedItem = prior
        updateActions()
    }
    private fun report(message: String) = Messages.showErrorDialog(project, message, "Go Workspace")
    private fun versioned(path: String, version: String) = if (version.isBlank()) path else "$path@$version"
    private fun directoryField(field: JTextField): JComponent = com.intellij.openapi.ui.TextFieldWithBrowseButton(field).apply {
        addBrowseFolderListener(project, com.intellij.openapi.fileChooser.FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle("Choose local module directory"))
    }
    private fun operationForm(kind: GoWorkspaceEditKind, path: Path): GoWorkspaceEdit? {
        val old = com.intellij.ui.components.JBTextField(28)
        val oldVersion = com.intellij.ui.components.JBTextField(18)
        val directory = com.intellij.ui.components.JBTextField(28)
        val newModule = com.intellij.ui.components.JBTextField(28)
        val newVersion = com.intellij.ui.components.JBTextField(18)
        val type = JComboBox(arrayOf("Local directory", "Module version"))
        val local = directoryField(directory)
        val module = GoForm().apply { field("New module", newModule); field("New version", newVersion); finish() }
        module.isVisible = false
        type.addActionListener { local.isVisible = type.selectedIndex == 0; module.isVisible = type.selectedIndex == 1 }
        fun operation(): GoWorkspaceEdit = if (kind == GoWorkspaceEditKind.USE) GoWorkspaceEdit(kind, directory.text)
            else GoWorkspaceEdit(kind, versioned(old.text.trim(), oldVersion.text.trim()),
                if (type.selectedIndex == 0) directory.text else versioned(newModule.text.trim(), newVersion.text.trim()))
        val form = GoForm().apply {
            full(GoComment("Saved workspace: ${goDisplayNativePath(path)}"))
            if (kind == GoWorkspaceEditKind.USE) field("Module directory", local, "Relative to go.work or absolute.")
            else {
                field("Old module", old); field("Old version", oldVersion, "Blank applies to all versions.")
                field("Replacement", type); full(local); full(module)
            }
            finish()
        }
        val dialog = object : com.intellij.openapi.ui.DialogWrapper(this@GoWorkspaceEditor, true) {
            init { title = if (kind == GoWorkspaceEditKind.USE) "Add Workspace Module" else "Add Workspace Replacement"; init() }
            override fun createCenterPanel(): JComponent = form
            override fun getPreferredFocusedComponent(): JComponent = if (kind == GoWorkspaceEditKind.USE) directory else old
            override fun doValidate(): com.intellij.openapi.ui.ValidationInfo? {
                if (kind == GoWorkspaceEditKind.REPLACE && old.text.isBlank()) return com.intellij.openapi.ui.ValidationInfo("Enter the old module path.", old)
                if (kind == GoWorkspaceEditKind.REPLACE && type.selectedIndex == 1 && (newModule.text.isBlank() || newVersion.text.isBlank()))
                    return com.intellij.openapi.ui.ValidationInfo("Enter a replacement module and version.", newModule)
                if ((kind == GoWorkspaceEditKind.USE || type.selectedIndex == 0) && directory.text.isBlank()) return com.intellij.openapi.ui.ValidationInfo("Choose or enter a directory.", directory)
                if (runCatching { operation().arguments(path) }.isFailure) return com.intellij.openapi.ui.ValidationInfo("Invalid workspace operation.")
                return null
            }
        }
        return if (dialog.showAndGet()) operation() else null
    }
    private fun edit(kind: GoWorkspaceEditKind, selected: GoWorkspaceEdit? = null) {
        if (busy || !observationsReady || project.isDisposed) return
        if (!isDedicatedGoProject(project) || !TrustedProjects.isProjectTrusted(project)) { report("A trusted dedicated Go project is required."); return }
        val context = current() ?: return
        val path = context.workspace ?: return
        val cwd = path.parent ?: return
        val file = LocalFileSystem.getInstance().findFileByNioFile(path) ?: run { report("Workspace file is unavailable."); return }
        val documents = FileDocumentManager.getInstance()
        fun unsaved() = documents.getCachedDocument(file)?.let { documents.isDocumentUnsaved(it) } == true
        if (!file.isValid || !file.isWritable || unsaved()) { report("Save the workspace document and make it writable before editing."); return }
        // An external edit/reload may have changed disk bytes without the cached VFS
        // stamp being up to date yet. Establish the baseline after refreshing, not
        // before, or the later safety refresh rejects an otherwise unchanged file.
        var confirmedBytes: ByteArray? = null
        var confirmedStamp: Long? = null
        val readCompleted = com.intellij.openapi.progress.ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
            com.intellij.openapi.progress.ProgressManager.checkCanceled()
            checkGoProjectToolTrust(project)
            file.refresh(false, false)
            if (file.isValid) {
                val beforeRead = file.modificationStamp
                val bytes = runCatching { bounded(path) }.getOrNull()
                if (bytes != null && file.isValid && file.modificationStamp == beforeRead) {
                    confirmedBytes = bytes
                    confirmedStamp = beforeRead
                }
            }
        }, "Read saved Go workspace", true, project)
        val originalBytes = confirmedBytes
        val stamp = confirmedStamp
        if (!readCompleted || project.isDisposed) return
        if (originalBytes == null || stamp == null || !file.isValid || unsaved() || file.modificationStamp != stamp) {
            report("Cannot read the unchanged workspace. Refresh before retrying."); return
        }
        val operation = selected ?: operationForm(kind, path) ?: return
        val operand = operation.operand
        if (runCatching { operation.arguments(path) }.isFailure) { report("Invalid workspace operation."); return }
        val expectedReplacement = context.workspaceReplacements.singleOrNull { versioned(it.oldPath, it.oldVersion) == operand }
        val config = runCatching { GoSettings.projectConfiguration(project) }.getOrNull() ?: return
        if (!observationsReady || current() != context || !file.isValid || unsaved() || file.modificationStamp != stamp) { report("Workspace changed; refresh before retrying."); return }
        setBusy(true)
        object : Task.Modal(project, "Edit Go Workspace", true) {
            private var original: ByteArray? = null
            private var changed: ByteArray? = null
            private var preview: String = ""
            private var identity: WorkspaceIdentity? = null
            private var reservation: Path? = null
            // Fixed stage descriptions only: never copy tool stderr or private environment values.
            private var failure = "Go workspace operation could not start."
            override fun run(indicator: ProgressIndicator) {
                if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
                failure = "The configured Go toolchain could not be resolved."
                val invocation = GoToolchain.invocation(config, checkCanceled = { indicator.checkCanceled(); checkGoProjectToolTrust(project) }) ?: return
                failure = "The saved workspace is unavailable or changed. Refresh before retrying."
                if (!TrustedProjects.isProjectTrusted(project) || !Files.isRegularFile(path)) return
                val captured = workspaceIdentity(path)
                synchronized(editingWorkspaces) {
                    if (!editingWorkspaces.add(captured.real)) { failure = "Another workspace edit is already in progress."; return }
                    reservation = captured.real
                }
                val before = bounded(path) ?: return
                if (workspaceIdentity(path) != captured) return
                identity = captured
                if (!before.contentEquals(originalBytes)) return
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
                            val result = goWaitBounded(process, java.time.Duration.ofSeconds(30), {
                                if (stdout == ProcessBuilder.Redirect.DISCARD) false else
                                    stdout.file()?.toPath()?.let { Files.size(it) > 1024 * 1024 } ?: false
                            }, { indicator.checkCanceled(); checkGoProjectToolTrust(project) })
                            return result.exitCode == 0 && result.limit == null
                        } finally { goStopBoundedProcess(process) }
                    }
                    fun observeStaged(): com.google.gson.JsonObject? {
                        val json = tmp.resolve("work.json")
                        if (!execute(listOf("work", "edit", "-json", staged.toString()), ProcessBuilder.Redirect.to(json.toFile()))) return null
                        return com.google.gson.JsonParser.parseString((bounded(json) ?: return null).toString(Charsets.UTF_8)).asJsonObject
                    }
                    fun field(obj: com.google.gson.JsonObject, key: String) = obj.get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                    fun entries(observation: com.google.gson.JsonObject): Set<String> = buildSet {
                        observation.get("Use")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { add("use " + field(it.asJsonObject, "DiskPath")) }
                        observation.get("Replace")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach {
                            val old = it.asJsonObject.getAsJsonObject("Old"); val new = it.asJsonObject.getAsJsonObject("New")
                            add("replace " + versioned(field(old, "Path"), field(old, "Version")) + " => " + versioned(field(new, "Path"), field(new, "Version")))
                        }
                    }
                    failure = "Go could not read the staged workspace manifest."
                    val observation = observeStaged() ?: return
                    if (kind == GoWorkspaceEditKind.DROP_USE || kind == GoWorkspaceEditKind.DROP_REPLACE || kind == GoWorkspaceEditKind.REPLACE) {
                        val valid = if (kind == GoWorkspaceEditKind.DROP_USE) {
                            observation.get("Use")?.takeIf { it.isJsonArray }?.asJsonArray?.any { field(it.asJsonObject, "DiskPath") == operand } == true
                        } else {
                            val mappings = observation.get("Replace")?.takeIf { it.isJsonArray }?.asJsonArray?.filter {
                                val old = it.asJsonObject.getAsJsonObject("Old")
                                versioned(field(old, "Path"), field(old, "Version")) == operand
                            }.orEmpty()
                            if (expectedReplacement == null) kind == GoWorkspaceEditKind.REPLACE && mappings.isEmpty()
                            else mappings.size == 1 && mappings.single().asJsonObject.getAsJsonObject("New").let { new ->
                                field(new, "Path") == expectedReplacement.newPath && field(new, "Version") == expectedReplacement.newVersion
                            }
                        }
                        if (!valid) { failure = "The selected workspace entry has changed. Refresh before retrying."; return }
                    }
                    failure = "Go rejected the staged workspace edit or exceeded its execution limit."
                    if (!execute(operation.arguments(staged), ProcessBuilder.Redirect.DISCARD)) return
                    failure = "Go could not read the edited workspace manifest."
                    val after = bounded(staged) ?: return
                    val afterObservation = observeStaged() ?: return
                    val beforeEntries = entries(observation); val afterEntries = entries(afterObservation)
                    preview = ((beforeEntries - afterEntries).sorted().map { "− " + goDisplayText(it) } +
                        (afterEntries - beforeEntries).sorted().map { "+ " + goDisplayText(it) }).joinToString("\n")
                    if (preview.isBlank()) preview = "No use/replace changes (Go may normalize formatting)."
                    indicator.checkCanceled()
                    // Refresh outside EDT/write lock, then compare actual bytes. Publication
                    // checks the original VFS stamp and dirty state again under write access.
                    failure = "The workspace changed while preparing the preview. Refresh before retrying."
                    file.refresh(false, false)
                    if (!file.isValid || file.modificationStamp != stamp || workspaceIdentity(path) != captured || bounded(path)?.contentEquals(before) != true) return
                    changed = after
                } finally { tmp.toFile().deleteRecursively() }
            }
            override fun onSuccess() {
                if (project.isDisposed) return
                val before = original; val after = changed
                if (before == null || after == null) { report("$failure The original manifest was not changed."); return }
                if (before.contentEquals(after)) return
                if (!confirmPreview(path, preview, before, after)) return
                if (project.isDisposed) return
                var verified = false
                val completed = com.intellij.openapi.progress.ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                    verified = runCatching {
                        com.intellij.openapi.progress.ProgressManager.checkCanceled()
                        checkGoProjectToolTrust(project)
                        file.refresh(false, false)
                        workspaceIdentity(path) == identity && bounded(path)?.contentEquals(before) == true && workspaceIdentity(path) == identity
                    }.getOrDefault(false)
                }, "Verify saved Go workspace", true, project)
                if (!completed || !verified) { report("Workspace changed after preview; refresh and retry. No changes were published."); return }
                try {
                    // Publish through the native text document, not a binary VFS
                    // replacement (which can reload the editor and invalidate Undo).
                    // The Go command and preview still operate on the exact bytes.
                    fun text(bytes: ByteArray): String = com.intellij.openapi.util.text.StringUtil.convertLineSeparators(
                        file.charset.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString())
                    val originalText = text(before)
                    val changedText = text(after)
                    val document = requireNotNull(documents.getDocument(file)) { "Workspace text document unavailable" }
                    WriteCommandAction.runWriteCommandAction(project, "Edit Go Workspace", null, Runnable {
                        check(TrustedProjects.isProjectTrusted(project) && file.isValid && file.isWritable && !unsaved() && file.modificationStamp == stamp)
                        check(document.isWritable && document.text == originalText)
                        document.setText(changedText)
                        // Save with the file's native encoding and line separator.
                        // A save must not turn this into an external document reload.
                        documents.saveDocument(document)
                        check(!documents.isDocumentUnsaved(document))
                    })
                    // Native VFS event plus explicit user refresh through the existing owner.
                    project.getService(GoLibrarySynchronizer::class.java).request(explicit = true)
                } catch (_: Exception) { report("Workspace changed while the operation was running or could not be written. Reload the actual file before retrying.") }
            }
            override fun onFinished() {
                reservation?.let { synchronized(editingWorkspaces) { editingWorkspaces.remove(it) } }
                setBusy(false)
            }
        }.queue()
    }
}
