package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat

internal enum class GoRunTestResult { PASSED, FAILED }

private const val MAX_STATE_ENTRIES = 4096
private const val MAX_STATE_SOURCE = 1024 * 1024

/** Capture saved source identity on the existing pooled semantic/execution
 * worker. Never hash an unsaved overlay or perform filesystem I/O on EDT. */
internal fun goRunSourceFingerprint(file: VirtualFile): String? {
    val source = ReadAction.computeBlocking<GoTargetSource?, RuntimeException> {
        val documents = FileDocumentManager.getInstance()
        val document = documents.getCachedDocument(file)
        if (!isGoTextMateSource(file) || !file.isInLocalFileSystem ||
            document?.let(documents::isDocumentUnsaved) == true || file.length > MAX_STATE_SOURCE) null
        else GoTargetSource(file, file.url, file.modificationStamp, document?.modificationStamp)
    } ?: return null
    val digest = try {
        val bytes = Files.newInputStream(file.toNioPath()).use { it.readNBytes(MAX_STATE_SOURCE + 1) }
        if (bytes.size > MAX_STATE_SOURCE) return null
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    } catch (_: java.io.IOException) { return null }
    return ReadAction.computeBlocking<String?, RuntimeException> {
        val documents = FileDocumentManager.getInstance()
        digest.takeIf { source.current() && isGoTextMateSource(file) &&
            documents.getCachedDocument(file)?.let(documents::isDocumentUnsaved) != true }
    }
}

/** Scoped last-result presentation. SM continues to own its native test
 * history; its import-path/name URL is insufficient for this editor cache.
 * Store only bounded, local workspace metadata, never source contents. */
@Service(Service.Level.PROJECT)
@State(name = "GoToolsRunTestState", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
internal class GoRunTestState(private val project: Project) : PersistentStateComponent<GoRunTestState.Data> {
    class Data {
        var entries: MutableList<Row> = mutableListOf()
    }
    class Row {
        var pkg: String = ""
        var directory: String = ""
        var workspace: String = ""
        var fileUrl: String = ""
        var name: String = ""
        var fingerprint: String = ""
        var result: String = ""
    }
    private data class Key(val pkg: GoPickedPackage, val fileUrl: String, val name: String)
    private data class Entry(val fingerprint: String, val result: GoRunTestResult)
    // Persistence may request a snapshot off EDT. Never expose mutable live state.
    @Volatile private var entries: Map<Key, Entry> = emptyMap()

    override fun getState(): Data = Data().also { state ->
        state.entries = entries.map { (key, entry) ->
            Row().also {
                it.pkg = key.pkg.name; it.directory = key.pkg.directory; it.workspace = key.pkg.workspace
                it.fileUrl = key.fileUrl; it.name = key.name; it.fingerprint = entry.fingerprint; it.result = entry.result.name
            }
        }.toMutableList()
    }

    override fun loadState(state: Data) {
        val next = linkedMapOf<Key, Entry>()
        for (row in state.entries.takeLast(MAX_STATE_ENTRIES)) {
            if (!row.fileUrl.startsWith("file://") || row.name.isBlank() || '/' in row.name ||
                row.fingerprint.length != 64 || row.fingerprint.any { it !in '0'..'9' && it !in 'a'..'f' }) continue
            val pkg = runCatching { GoPickedPackage(row.pkg, row.directory, row.workspace) }.getOrNull() ?: continue
            val result = GoRunTestResult.entries.firstOrNull { it.name == row.result } ?: continue
            next[Key(pkg, row.fileUrl, row.name)] = Entry(row.fingerprint, result)
        }
        entries = next.toMap()
    }

    fun result(target: GoContextPackage, file: VirtualFile, name: String, fingerprint: String?): GoRunTestResult? {
        if (fingerprint == null) return null
        val pkg = GoPickedPackage(target.importPath, target.directory.toString(), target.workspace?.toString().orEmpty())
        return entries[Key(pkg, file.url, name)]?.takeIf { it.fingerprint == fingerprint }?.result
    }

    /** Called only on EDT, after the owning native process terminates. */
    fun publish(packages: Map<String, GoPickedPackage>, sources: Map<String, Map<String, GoTestSource>>,
                results: Map<GoTestIdentity, GoRunTestResult?>) {
        ApplicationManager.getApplication().assertIsDispatchThread()
        if (project.isDisposed) return
        val next = LinkedHashMap(entries)
        val changed = hashSetOf<String>()
        // A completed test supersedes its previous icon even when gopls cannot
        // supply a fresh anchor, or the declaration moved to another file.
        // Only a verified current source below may install a new icon.
        next.keys.removeIf { key ->
            val selected = packages[key.pkg.name] == key.pkg &&
                GoTestIdentity(key.pkg.name, key.name) in results
            if (selected) changed.add(key.fileUrl)
            selected
        }
        for ((identity, outcome) in results) {
            if ('/' in identity.name) continue
            val pkg = packages[identity.pkg] ?: continue
            val test = sources[identity.pkg]?.get(identity.name) ?: continue
            val source = test.source
            if (!source.current() || !isGoTextMateSource(source.file)) continue
            val key = Key(pkg, source.url, identity.name)
            val fingerprint = test.fingerprint
            if (outcome != null && fingerprint != null) next[key] = Entry(fingerprint, outcome)
            changed.add(source.url)
        }
        while (next.size > MAX_STATE_ENTRIES) {
            val key = next.keys.first()
            next.remove(key)
            changed.add(key.fileUrl)
        }
        if (changed.isNotEmpty()) {
            entries = next.toMap()
            GoEditorDecorations.testResultsChanged(project, changed)
        }
    }
}
