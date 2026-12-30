package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** Host properties, not the GOOS/GOARCH of a build. No guessed installation locations. */
internal enum class GoHost(val pathSeparator: String, val executableSuffix: String) {
    WINDOWS(";", ".exe"), MACOS(":", ""), UNIX(":", "");
    fun key(name: String): String = if (this == WINDOWS) name.uppercase(Locale.ROOT) else name
    companion object {
        fun current(): GoHost = System.getProperty("os.name").let {
            when {
                it.startsWith("Windows", true) -> WINDOWS
                it.startsWith("Mac", true) || it.equals("Darwin", true) -> MACOS
                else -> UNIX
            }
        }
    }
}

/** Do not trim real path components, translate POSIX backslashes, or reject UNC by spelling. */
internal fun goAbsoluteHostPath(value: String?): Path? = runCatching {
    value?.takeIf { it.isNotEmpty() }?.let(Path::of)?.takeIf(Path::isAbsolute)
}.getOrNull()

internal fun goHostPathEntries(value: String?, host: GoHost = GoHost.current()): List<Path> =
    value.orEmpty().split(host.pathSeparator).mapNotNull {
        goAbsoluteHostPath(if (host == GoHost.WINDOWS) it.removeSurrounding("\"") else it)
    }

internal fun goEnvironmentKeyValid(key: String): Boolean = key.isNotEmpty() && '=' !in key && '\u0000' !in key

internal fun validateGoEnvironment(overrides: Map<String, String?>, host: GoHost) {
    require(overrides.keys.all(::goEnvironmentKeyValid)) { "Invalid environment variable name" }
    require(overrides.values.none { it?.contains('\u0000') == true }) { "Invalid environment value" }
    require(overrides.keys.map(host::key).distinct().size == overrides.size) { "Duplicate host environment key" }
}

/** GOENV lookup is for tool configuration, never a source of SDK candidates.
 * Return the location spelling; only the real host converts it to a Path. */
internal fun goEnvFileLocation(host: GoHost, env: (String) -> String?): String? {
    val explicit = env("GOENV")
    if (explicit == "off") return null
    if (!explicit.isNullOrEmpty()) return explicit
    val home = env("HOME")
    val root = when (host) {
        GoHost.WINDOWS -> env("APPDATA")?.takeIf(String::isNotEmpty)
        GoHost.MACOS -> home?.takeIf(String::isNotEmpty)?.let { "$it/Library/Application Support" }
        GoHost.UNIX -> env("XDG_CONFIG_HOME")?.takeIf(String::isNotEmpty)
            ?: home?.takeIf(String::isNotEmpty)?.let { "$it/.config" }
    }
    return root?.let { "$it/go/env" }
}

internal fun goUsableExecutable(path: Path?): Boolean = path != null && Files.isRegularFile(path) && Files.isExecutable(path)

/** Candidate enumeration is filesystem-only. Actual execution validation belongs to a
 * cancellable background operation, not a settings getter or native SDK home validator. */
internal fun goSdkLaunchers(inherited: Map<String, String>, host: GoHost = GoHost.current()): List<Path> {
    val env = inherited.entries.associate { host.key(it.key) to it.value }
    val dirs = goHostPathEntries(env[host.key("PATH")], host) +
        listOfNotNull(goAbsoluteHostPath(env[host.key("GOROOT")])?.resolve("bin"))
    val result = mutableListOf<Path>()
    for (dir in dirs) {
        val candidate = dir.resolve("go${host.executableSuffix}")
        if (goUsableExecutable(candidate) && result.none { existing ->
                existing == candidate || runCatching { existing.toRealPath() == candidate.toRealPath() }.getOrDefault(false)
            }) result.add(candidate)
    }
    return result
}

/** Native descriptor spelling, not a basename, lowercased string or physical realpath.
 * Native IDE alias/case equivalence still requires target-platform verification. */
internal fun goLocalProjectIdentity(descriptor: String?): String? = goLocalProjectIdentityPath(goAbsoluteHostPath(descriptor))

internal fun goNativeDescriptor(path: Path): Boolean =
    path.isAbsolute && path.fileSystem === java.nio.file.FileSystems.getDefault()

internal fun goLocalProjectIdentityPath(path: Path?): String? = runCatching {
    if (path == null || !goNativeDescriptor(path)) return null
    // Path.toUri() can inspect the filesystem to append a directory slash.
    // The descriptor spelling comes from the platform; avoid filesystem I/O here.
    path.fileSystem.provider().scheme + ":" + path.normalize().toString()
}.getOrNull()

/** Native Set editor plus explicit Unset rows. Absent keys inherit. */
internal fun goEnvironmentEdits(values: Map<String, String>, unset: Collection<String>, host: GoHost,
                                accepts: (String) -> Boolean): Map<String, String?> {
    return goEnvironmentRows(values.entries.map { it.key to it.value } + unset.map { it to null }, host, accepts)
}

/** Validate before collapsing rows into a map, so duplicate names cannot silently disappear. */
internal fun goEnvironmentRows(entries: List<Pair<String, String?>>, host: GoHost,
                               accepts: (String) -> Boolean): Map<String, String?> {
    val result = linkedMapOf<String, String?>()
    for ((key, value) in entries) {
        require(goEnvironmentKeyValid(key) && accepts(key)) { "Invalid variable or variable owned by another page" }
        require(result.keys.none { host.key(it) == host.key(key) }) { "Duplicate environment key" }
        result[key] = value
    }
    validateGoEnvironment(result, host)
    return result
}

/** Validate only the explicit policy syntax. Availability and version selection
 * remain the installed Go command's responsibility (no toolchain download here). */
internal fun goToolchainPolicyValid(value: String): Boolean {
    if (value == "auto" || value == "path" || value == "local") return true
    val parts = value.split('+')
    if (parts.size > 2 || parts.size == 2 && parts[1] !in setOf("auto", "path")) return false
    val minimum = parts[0]
    if (minimum == "local") return true
    if (minimum.any { it.isWhitespace() || it == '/' || it == '\\' || it == '\u0000' }) return false
    val name = minimum.substringBefore('-')
    if (!name.startsWith("go") || minimum.endsWith('-')) return false
    return Regex("""go(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:(?:\.(0|[1-9][0-9]*))|(?:[a-z]+(0|[1-9][0-9]*)))?""").matches(name)
}

/** For installed SDK/output file validation only, not logical project identity. */
internal fun goSameHostFile(first: Path, second: Path): Boolean =
    runCatching { Files.isSameFile(first, second) }.getOrDefault(false)
