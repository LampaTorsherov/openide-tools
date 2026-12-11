package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.project.Project
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Local, bounded discovery. No subprocess, recursive traversal, installation or polling. */
internal object GoToolchain {
    private val windows = System.getProperty("os.name").startsWith("Windows", true)
    private val suffix = if (windows) ".exe" else ""
    private data class Cached(val path: String?)
    private val cache = ConcurrentHashMap<String, Cached>()
    private fun path(s: String?): Path? = try {
        s?.trim()?.removeSurrounding("\"")?.takeIf { it.isNotBlank() && !it.startsWith("//") && !it.startsWith("\\\\") }
            ?.let(Path::of)?.takeIf { it.isAbsolute }?.normalize()
    } catch (_: Exception) { null }
    private fun usable(p: Path?): Boolean = p != null && Files.isRegularFile(p) && Files.isExecutable(p)
    private fun dirs(s: String?) = s.orEmpty().split(File.pathSeparator).mapNotNull(::path)
    private fun goEnvFile(): Map<String, String> {
        val explicit = System.getenv("GOENV")
        if (explicit == "off") return emptyMap()
        val default = if (windows) path(System.getenv("APPDATA"))?.resolve("go/env")
        else (path(System.getenv("XDG_CONFIG_HOME")) ?: path(System.getProperty("user.home"))?.resolve(".config"))?.resolve("go/env")
        val file = path(explicit) ?: default ?: return emptyMap()
        return try {
            if (!Files.isRegularFile(file) || Files.size(file) > 65536) emptyMap()
            else Files.readAllLines(file).mapNotNull { line ->
                val eq = line.indexOf('='); if (eq <= 0) null else line.substring(0, eq) to line.substring(eq + 1)
            }.toMap()
        } catch (_: Exception) { emptyMap() }
    }
    fun go(project: Project? = null) = resolve("go", ProbeSettings.goSelection(project))
    fun gopls() = resolve("gopls", configuredGopls().orEmpty())
    fun delve() = resolve("dlv", ProbeSettings.get("dlv"))
    fun clear() = cache.clear()
    fun environment(settings: Map<String, Any>, selection: String = ProbeSettings.goSelection()): MutableMap<String, String> {
        val env = (settings["env"] as? Map<*, *>)?.entries?.filter { it.key is String && it.value is String }
            ?.associate { it.key as String to it.value as String }.orEmpty().toMutableMap()
        // A selected executable should be the first go found by gopls. Never change global Go settings.
        if (env.keys.none { it.equals("PATH", windows) }) {
            path(resolve("go", selection))?.parent?.let { bin ->
                val inherited = System.getenv("PATH").orEmpty()
                if (selection.isNotBlank() || bin !in dirs(inherited)) env["PATH"] = bin.toString() + File.pathSeparator + inherited
            }
        }
        return env
    }
    /** Only the explicit Detect button runs version commands. */
    fun describe(name: String, executable: String?): String {
        if (executable == null) return "$name: not found"
        val version = runCatching {
            val dir = Files.createTempDirectory("go-tool-version-")
            val output = dir.resolve("version.txt")
            try {
                val process = ProcessBuilder(executable, "version").directory(dir.toFile()).redirectErrorStream(true).redirectOutput(output.toFile()).start()
                try {
                    if (!process.waitFor(4, TimeUnit.SECONDS)) "version check timed out"
                    else if (process.exitValue() != 0) "version check failed (${process.exitValue()})"
                    else Files.newInputStream(output).use { it.readNBytes(8192).toString(Charsets.UTF_8) }.lineSequence().firstOrNull { it.isNotBlank() }?.take(200).orEmpty()
                } finally {
                    if (process.isAlive) {
                        process.descendants().use { it.forEach { child -> child.destroyForcibly() } }
                        process.destroyForcibly(); process.waitFor(1, TimeUnit.SECONDS)
                    }
                }
            } finally { runCatching { Files.deleteIfExists(output); Files.deleteIfExists(dir) } }
        }.getOrElse { "version unavailable" }
        return "$name: $executable — $version"
    }
    fun goRoot(project: Project? = null): Path? = goRootForSelection(ProbeSettings.goSelection(project))
    fun goRootForSelection(selection: String): Path? {
        val env = path(System.getenv("GOROOT"))
        val binary = path(resolve("go", selection)) ?: return null
        return resolveGoSdkHome(binary, env, suffix)
    }
    fun resolve(name: String, override: String): String? {
        val key = "$name\u0000$override"
        return cache.computeIfAbsent(key) {
            val manual = path(override)
            if (override.isNotBlank()) return@computeIfAbsent Cached(manual?.takeIf(::usable)?.toString())
            val env = goEnvFile()
            fun setting(key: String) = System.getenv(key)?.takeIf { it.isNotBlank() } ?: env[key]
            val extra = if (name == "go") listOfNotNull(
                path(setting("GOROOT"))?.resolve("bin"), path(System.getenv("ProgramFiles"))?.resolve("Go/bin"),
                path(System.getenv("LOCALAPPDATA"))?.resolve("Programs/Go/bin"), path("C:/Go/bin"), path("/usr/local/go/bin"))
            else listOfNotNull(path(setting("GOBIN")), path(System.getProperty("user.home"))?.resolve("go/bin")) +
                dirs(setting("GOPATH")).map { it.resolve("bin") }
            Cached((dirs(System.getenv("PATH")) + extra).distinct().firstNotNullOfOrNull { it.resolve(name + suffix).takeIf(::usable) }?.toString())
        }.path
    }
}
