package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.project.Project
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.util.EnvironmentUtil
import java.nio.file.Files
import java.nio.file.Path
import java.util.LinkedHashMap

/** A project-origin check must be repeated at the actual spawn boundary. */
internal fun checkGoProjectToolTrust(project: Project?) {
    if (project != null && !project.isDefault && (project.isDisposed || !com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)))
        throw com.intellij.openapi.progress.ProcessCanceledException()
}

/** Local, bounded discovery and background SDK validation. No recursive traversal, installation or polling. */
internal object GoToolchain {
    private val host = GoHost.current()
    private val suffix = host.executableSuffix
    private data class ValidationKey(val stamp: GoSdkFileStamp, val environmentDigest: String)
    private val validated = object : LinkedHashMap<Path, ValidationKey>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Path, ValidationKey>?): Boolean = size > 128
    }
    private fun environmentDigest(inherited: Map<String, String>): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun field(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array()); digest.update(bytes)
        }
        inherited.toSortedMap().forEach { (key, value) -> field(key); field(value) }
        return java.util.HexFormat.of().formatHex(digest.digest())
    }
    // Same parent environment as native GeneralCommandLine CONSOLE; may block, so
    // callers must use background work. Never start a shell ourselves.
    fun parentEnvironment(): Map<String, String> = EnvironmentUtil.getEnvironmentMap()
    private fun checkedSdk(binary: Path, inherited: Map<String, String>, checkCanceled: () -> Unit): GoSdkValidation {
        checkCanceled()
        val stamp = goSdkFileStamp(binary) ?: return GoSdkValidation(null, GoSdkValidationFailure.INVALID_LAYOUT)
        val home = resolveGoSdkHome(binary, null, suffix) ?: return GoSdkValidation(null, GoSdkValidationFailure.INVALID_LAYOUT)
        val key = ValidationKey(stamp, environmentDigest(inherited))
        if (synchronized(validated) { validated[binary] == key }) return GoSdkValidation(home)
        val result = validateGoSdkLauncher(binary, inherited, checkCanceled)
        if (result.home != null && goSdkFileStamp(binary) == stamp) synchronized(validated) { validated[binary] = key }
        return result
    }
    private fun selectSdk(explicit: String, inherited: Map<String, String>, checkCanceled: () -> Unit): String? {
        check(!ApplicationManager.getApplication().isDispatchThread) { "SDK validation must run in background" }
        val candidates = if (explicit.isNotEmpty()) emptyList() else goSdkLaunchers(inherited, host)
        return chooseValidatedGoLauncher(explicit, candidates) { checkedSdk(it, inherited, checkCanceled) }?.toString()
    }
    /** Native parent reference syntax ($NAME$), not shell interpolation. Null
     * remains an explicit unset; expand only at execution, not persistence. */
    fun expandParent(overrides: Map<String, String?>, parent: Map<String, String>): Map<String, String?> {
        val values = overrides.filterValues { it != null }.mapValues { requireNotNull(it.value) }.toMutableMap()
        EnvironmentUtil.inlineParentOccurrences(values, parent)
        return overrides.mapValues { (key, value) -> if (value == null) null else values[key] }
    }
    private fun path(s: String?) = goAbsoluteHostPath(s)
    private fun usable(p: Path?) = goUsableExecutable(p)
    private fun dirs(s: String?) = goHostPathEntries(s, host)
    private fun goEnvFile(environment: (String) -> String?): Map<String, String> {
        val file = path(goEnvFileLocation(host, environment)) ?: return emptyMap()
        return try {
            if (!Files.isRegularFile(file) || Files.size(file) > 65536) emptyMap()
            else Files.newInputStream(file).use { it.readNBytes(65537) }.takeIf { it.size <= 65536 }
                ?.toString(Charsets.UTF_8)?.lineSequence()?.mapNotNull { line ->
                    val eq = line.indexOf('='); if (eq <= 0) null else line.substring(0, eq) to line.substring(eq + 1)
                }?.toMap().orEmpty()
        } catch (_: Exception) { emptyMap() }
    }
    fun go(project: Project? = null) = runCatching { invocation(ProbeSettings.projectConfiguration(project)) { ProgressManager.checkCanceled(); checkGoProjectToolTrust(project) }?.executable }.getOrNull()
    fun gopls() = resolve("gopls", configuredGopls().orEmpty())
    fun delve(project: Project? = null, override: String = "") = resolve("dlv", ProbeSettings.delveSelection(project, override))
    fun clear() { synchronized(validated) { validated.clear() } }
    fun invocation(config: GoProjectConfiguration, overrides: Map<String, String?> = emptyMap(),
                   checkCanceled: () -> Unit = { ProgressManager.checkCanceled() }): GoInvocation? {
        val inherited = parentEnvironment()
        val expandedConfig = config.copy(environment = expandParent(config.environment, inherited))
        val projectEnv = goProcessEnvironment(expandedConfig, null, inherited = inherited)
        val expanded = expandParent(overrides, projectEnv)
        val env = goProcessEnvironment(expandedConfig, null, expanded, inherited)
        val discovery = inherited.filterKeys { host.key(it) != "GOROOT" }.toMutableMap()
        env["GOROOT"]?.let { discovery["GOROOT"] = it }
        val executable = selectSdk(config.selection, discovery, checkCanceled) ?: return null
        if (goSdkRootConflict(Path.of(executable), env["GOROOT"], suffix)) throw GoSdkRootConflictException()
        return GoInvocation(executable, goProcessEnvironment(expandedConfig, executable, expanded, inherited), config.packageFlags, config.buildFlags,
            goInvocationInputs(config, inherited, overrides, host))
    }
    fun goRoot(project: Project? = null): Path? = runCatching { configuredHome(ProbeSettings.projectConfiguration(project)) }.getOrNull()
    fun configuredHome(config: GoProjectConfiguration, checkCanceled: () -> Unit = { ProgressManager.checkCanceled() }): Path? {
        val invocation = invocation(config, checkCanceled = checkCanceled) ?: return null
        return resolveGoSdkHome(Path.of(invocation.executable), path(invocation.environment["GOROOT"]), suffix)
    }
    fun goRootForSelection(selection: String): Path? {
        return configuredHome(ProbeSettings.projectConfiguration().copy(selection = selection))
    }
    fun validateSelection(selection: String, checkCanceled: () -> Unit = {}): GoSdkValidation {
        val inherited = parentEnvironment()
        val candidate = selectSdk(selection, inherited, checkCanceled)
            ?: return GoSdkValidation(null, GoSdkValidationFailure.INVALID_LAYOUT)
        return checkedSdk(Path.of(candidate), inherited, checkCanceled)
    }
    fun resolve(name: String, override: String, inherited: Map<String, String> = parentEnvironment()): String? {
        if (name == "go") return selectSdk(override, inherited) { ProgressManager.checkCanceled() }
        // SDK discovery never consults GOENV, toolchain caches or guessed install paths.
        if (override.isNotBlank()) return path(override)?.takeIf(::usable)?.toString()
        // gopls/Delve are separate tools, not SDKs. Retain their bounded discovery.
        fun settingEnv(key: String) = inherited.entries.firstOrNull { host.key(it.key) == host.key(key) }?.value
        return run {
            val env = goEnvFile(::settingEnv)
            fun setting(key: String) = settingEnv(key)?.takeIf { it.isNotBlank() } ?: env[key]
            val extra = listOfNotNull(path(setting("GOBIN")), path(System.getProperty("user.home"))?.resolve("go/bin")) +
                dirs(setting("GOPATH")).map { it.resolve("bin") }
            (dirs(settingEnv("PATH")) + extra).distinct().firstNotNullOfOrNull { it.resolve(name + suffix).takeIf(::usable) }?.toString()
        }
    }
}
