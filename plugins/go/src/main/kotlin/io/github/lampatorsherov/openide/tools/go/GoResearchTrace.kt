package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong

/** Temporary opt-in probe. Never log configuration values, source text or protocol payloads. */
internal object GoResearchTrace {
    private val log = Logger.getInstance("openide.go.research.probe")
    private val root = System.getenv("GO_TOOLS_PROBE_ROOT")?.let { runCatching { Path.of(it).toAbsolutePath().normalize() }.getOrNull() }
    private val seq = AtomicLong()
    private val ids = AtomicLong()
    private val started = System.nanoTime()
    private val generation = Key.create<Long>("go.research.probe.generation")
    private val revision = Key.create<Long>("go.research.probe.config.observed")
    private val paths = linkedMapOf<Any, Int>()
    fun enabled(project: Project?): Boolean {
        if (root == null || project == null || project.isDisposed) return false
        val path = project.basePath?.let { runCatching { Path.of(it).toAbsolutePath().normalize() }.getOrNull() } ?: return false
        if (!path.startsWith(root)) return false
        val relative = root.relativize(path)
        if (relative.toString().isEmpty()) return false
        val first = relative.getName(0).toString()
        return first == "dbg" || first == "go-dev36-acceptance" || first.startsWith("go-probe-")
    }
    fun id(): Long = ids.incrementAndGet()
    fun objectId(obj: Any?) = obj?.let { System.identityHashCode(it).toUInt().toString(16) } ?: "none"
    fun event(project: Project?, name: String, fields: String = "") {
        if (!enabled(project)) return
        val n = seq.incrementAndGet()
        if (n > 12000) {
            if (n == 12001L) log.info("GO-PROBE limit=12000; remaining events omitted")
            return
        }
        val app = ApplicationManager.getApplication()
        log.info("GO-PROBE seq=$n us=${(System.nanoTime()-started)/1000} project=${objectId(project)} " +
            "configObserved=${project?.getUserData(revision) ?: 0} publishedGeneration=${project?.getUserData(generation) ?: 0} " +
            "edt=${app.isDispatchThread} write=${app.isWriteAccessAllowed} thread=${Thread.currentThread().id} event=$name ${fields.take(3500)}")
    }
    fun configuration(project: Project, reason: String) {
        if (!enabled(project)) return
        synchronized(this) { project.putUserData(revision, (project.getUserData(revision) ?: 0L) + 1) }
        event(project, "config.observed", "reason=$reason")
    }
    fun published(project: Project, ticket: Long) {
        if (enabled(project)) project.putUserData(generation, ticket)
    }
    // Stable aliases within this process, not hashes of paths. Only fixed fixture component names are emitted.
    @Synchronized fun path(value: String?): String {
        if (value == null) return "none"
        val p = runCatching { Path.of(value).normalize() }.getOrNull()
        val identity: Any = p ?: value
        val alias = if (paths.size >= 1024 && identity !in paths) "overflow" else "p${paths.getOrPut(identity) { paths.size + 1 }}"
        val known = setOf("dbg", "go-dev36-acceptance", "project", "a", "b", "outside", "shared", "vendor", "src", "go.mod", "go.work", "go.sum", "go.work.sum", "main.go", "outside.go", "dep.go", "shared.go", "main_test.go", "sub", "sub.go")
        val relative = if (p != null && root != null && p.isAbsolute && p.startsWith(root)) root.relativize(p) else null
        val label = relative?.joinToString("/") { if (it.toString() in known) it.toString() else "_" } ?: "_"
        return "$alias:$label:abs=${p?.isAbsolute == true}"
    }
    fun uri(value: String?): String {
        if (value == null) return "none"
        val u = runCatching { URI(value) }.getOrNull() ?: return "invalid"
        val p = runCatching { Path.of(u) }.getOrNull()
        return "file=${u.scheme == "file"}:authority=${!u.authority.isNullOrEmpty()}:native=${path(p?.toString())}"
    }
    fun mark(project: Project?, file: com.intellij.openapi.vfs.VirtualFile?) =
        if (enabled(project)) path(file?.path) else "disabled"
    fun version(value: String?): String = value?.takeIf { it.matches(Regex("(?:go)?[0-9]+(?:\\.[0-9]+){1,2}(?:(?:rc|beta)[0-9]+)?")) } ?: "other"
    fun token(value: String): String = if (value in setOf("namespace","type","class","enum","interface","struct","typeParameter","parameter","variable","property","enumMember","event","function","method","macro","keyword","modifier","comment","string","number","regexp","operator","decorator","label","declaration","definition","readonly","static","deprecated","abstract","async","modification","documentation","defaultLibrary","builtin","default","local","pointer","array","slice","map","chan","interface","struct","signature","typeParam")) value else "other"
    fun key(value: String?): String = value?.takeIf { it.matches(Regex("[A-Z0-9_]{1,100}")) && (it.startsWith("OPENIDE_GO_") || it.startsWith("DEFAULT_") || it in setOf("TEXT","BAD_CHARACTER")) }?.take(100) ?: "other"
}
