package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

internal enum class GoRunTestResult { PASSED, FAILED }

/** Session presentation of actual terminal Go events. SM owns persistent test
 * history; its URL contains import path/name but not workspace/source identity.
 * Do not use that unscoped history for a current editor marker. No disk I/O. */
@Service(Service.Level.PROJECT)
internal class GoRunTestState(private val project: Project) {
    private data class Key(val pkg: GoPickedPackage, val fileUrl: String, val name: String)
    private data class Entry(val source: GoTargetSource, val result: GoRunTestResult)
    private val entries = LinkedHashMap<Key, Entry>()

    fun result(target: GoContextPackage, file: VirtualFile, name: String): GoRunTestResult? {
        val pkg = GoPickedPackage(target.importPath, target.directory.toString(), target.workspace?.toString().orEmpty())
        val key = Key(pkg, file.url, name)
        val entry = entries[key] ?: return null
        if (!entry.source.current()) { entries.remove(key); return null }
        return entry.result
    }

    /** Called only on EDT, after the owning native process terminates. */
    fun publish(packages: Map<String, GoPickedPackage>, sources: Map<String, Map<String, GoTestSource>>,
                results: Map<GoTestIdentity, GoRunTestResult?>) {
        ApplicationManager.getApplication().assertIsDispatchThread()
        if (project.isDisposed) return
        val changed = hashSetOf<String>()
        for ((identity, outcome) in results) {
            if ('/' in identity.name) continue
            val pkg = packages[identity.pkg] ?: continue
            val source = sources[identity.pkg]?.get(identity.name)?.source ?: continue
            if (!source.current()) continue
            val key = Key(pkg, source.url, identity.name)
            entries.remove(key)
            if (outcome != null) entries[key] = Entry(source, outcome)
            changed.add(source.url)
        }
        while (entries.size > 4096) {
            val key = entries.keys.first()
            entries.remove(key)
            changed.add(key.fileUrl)
        }
        if (changed.isNotEmpty()) GoEditorDecorations.testResultsChanged(project, changed)
    }
}
