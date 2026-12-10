package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.google.gson.JsonStreamParser
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal const val GO_LIBRARY_PREFIX = "[Go Tools] "
private val REFRESHING = Key.create<Boolean>("openide.go.dependencies.refreshing")
private const val MAX_OUTPUT = 32L * 1024 * 1024

/** Explicit refresh only: go may use the user's proxy/toolchain settings. No hidden process on project open. */
class GoRefreshLibrariesAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val p = e.project
        val visible = p != null && isDedicatedGoProject(p)
        e.presentation.isEnabledAndVisible = visible
        e.presentation.isEnabled = visible && p != null &&
            TrustedProjects.isProjectTrusted(p) && p.getUserData(REFRESHING) != true
    }
    override fun actionPerformed(e: AnActionEvent) {
        val p = e.project ?: return
        if (!isDedicatedGoProject(p) || !TrustedProjects.isProjectTrusted(p) || p.getUserData(REFRESHING) == true) return
        val base = p.basePath ?: return
        val settings = ProbeSettings.configuration(p)
        val selection = ProbeSettings.get("go")
        p.putUserData(REFRESHING, true)
        object : Task.Backgroundable(p, "Refresh Go External Libraries", true) {
            private var roots: List<GoDependencyRoot>? = null
            private var failed = false
            override fun run(indicator: ProgressIndicator) {
                try {
                    val go = GoToolchain.go() ?: error("Go executable not found")
                    val env = GoToolchain.environment(settings)
                    val dir = Path.of(base)
                    val cacheText = runGo(go, dir, env, listOf("env", "GOMODCACHE"), indicator).trim()
                    val cache = Path.of(cacheText)
                    require(cache.isAbsolute)
                    val flags = (settings["buildFlags"] as? List<*>)?.filterIsInstance<String>().orEmpty()
                    val output = runGo(go, dir, env, listOf("list", "-m", "-json") + flags + "all", indicator)
                    val parser = JsonStreamParser(output)
                    val modules = mutableListOf<GoListedModule>()
                    while (parser.hasNext()) {
                        indicator.checkCanceled()
                        modules.add(decodeModule(parser.next().asJsonObject))
                    }
                    roots = selectGoDependencyRoots(modules, cache, dir).filter { root ->
                        indicator.checkCanceled()
                        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.directory) != null
                    }
                } catch (e: ProcessCanceledException) { throw e }
                catch (_: Exception) { failed = true }
            }
            override fun onSuccess() {
                if (p.isDisposed || !TrustedProjects.isProjectTrusted(p) || !isDedicatedGoProject(p) ||
                    selection != ProbeSettings.get("go") || settings != ProbeSettings.configuration(p)) return
                val result = roots
                if (failed || result == null) {
                    notify(p, "Could not resolve Go modules. Existing library roots were retained. Check go list -m all in the project (including vendor mode).", NotificationType.WARNING)
                    return
                }
                WriteAction.run<RuntimeException> { applyGoLibraries(p, result) }
                reconcileGoLspRoots(p)
                notify(p, "Refreshed ${result.size} downloaded Go dependency roots.", NotificationType.INFORMATION)
            }
            override fun onFinished() { p.putUserData(REFRESHING, null) }
        }.queue()
    }
}

private fun notify(project: Project, text: String, kind: NotificationType) =
    NotificationGroupManager.getInstance().getNotificationGroup("OpenIDE Go Tools").createNotification(text, kind).notify(project)

private fun decodeModule(json: JsonObject): GoListedModule {
    fun str(key: String) = json.get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
    val replace = json.getAsJsonObject("Replace")?.let(::decodeModule)
    return GoListedModule(str("Path"), str("Version"), str("Dir"), json.get("Main")?.asBoolean == true, replace)
}

private fun runGo(go: String, dir: Path, env: Map<String, String>, args: List<String>, indicator: ProgressIndicator): String {
    val output = Files.createTempFile("openide-go-modules-", ".json")
    try {
        val builder = ProcessBuilder(listOf(go) + args).directory(dir.toFile())
            .redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment().putAll(env)
        val process = builder.start()
        try {
            process.outputStream.close()
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2)
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                indicator.checkCanceled()
                check(System.nanoTime() < deadline && Files.size(output) <= MAX_OUTPUT) { "Go module query limit exceeded" }
            }
            indicator.checkCanceled()
            check(process.exitValue() == 0 && Files.size(output) <= MAX_OUTPUT) { "Go module query failed" }
            return Files.readString(output)
        } finally {
            if (process.isAlive) {
                process.descendants().use { it.forEach { child -> child.destroyForcibly() } }
                process.destroyForcibly()
            }
        }
    } finally { runCatching { Files.deleteIfExists(output) } }
}

/** Native module-level libraries, owned by this plugin by reserved prefix. Preserve user libraries. */
private fun applyGoLibraries(project: Project, roots: List<GoDependencyRoot>) {
    for (module in ModuleManager.getInstance(project).modules) {
        val model = ModuleRootManager.getInstance(module).modifiableModel
        var committed = false
        try {
            val table = model.moduleLibraryTable
            val content = model.contentRoots
            val expected = roots.filter { root ->
                val file = LocalFileSystem.getInstance().findFileByNioFile(root.directory) ?: return@filter false
                content.none { com.intellij.openapi.vfs.VfsUtilCore.isAncestor(it, file, false) ||
                    com.intellij.openapi.vfs.VfsUtilCore.isAncestor(file, it, false) }
            }.associate { GO_LIBRARY_PREFIX + it.label to goRootUrl(it.directory) }
            for (library in table.libraries) {
                val name = library.name ?: continue
                if (!name.startsWith(GO_LIBRARY_PREFIX)) continue
                val url = expected[name]
                if (url == null || library.getUrls(OrderRootType.SOURCES).toList() != listOf(url) ||
                    library.getUrls(OrderRootType.CLASSES).toList() != listOf(url)) table.removeLibrary(library)
            }
            val existing = table.libraries.mapNotNull { it.name }.toSet()
            for ((name, url) in expected) {
                if (name in existing) continue
                val library = table.createLibrary(name)
                val mod = library.modifiableModel
                mod.addRoot(url, OrderRootType.SOURCES)
                mod.addRoot(url, OrderRootType.CLASSES)
                mod.commit()
            }
            model.commit(); committed = true
        } finally { if (!committed) model.dispose() }
    }
}
