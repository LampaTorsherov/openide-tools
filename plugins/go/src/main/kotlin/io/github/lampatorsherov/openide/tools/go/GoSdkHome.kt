package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/** Installed SDK identity is a canonical directory, not inode equivalence of a
 * launcher (two installations can share hard-linked binaries). Resolve aliases
 * using the host filesystem; do not ask routed isSameFile to equate directories.
 */
internal fun goSameSdkHome(first: Path, second: Path): Boolean = first == second || runCatching {
    val a = first.toRealPath()
    val b = second.toRealPath()
    a == b || a.toFile().canonicalFile == b.toFile().canonicalFile
}.getOrDefault(false)

/** Match the selected executable to an installed SDK, not an unrelated environment GOROOT. */
internal fun resolveGoSdkHome(binary: Path, envRoot: Path?, suffix: String): Path? {
    val real = runCatching { binary.toRealPath() }.getOrDefault(binary)
    // Prefer the actual chosen installation, even when bin/go is a symlink.
    val candidates = listOfNotNull(binary.parent?.parent, real.parent?.parent, envRoot)
    return candidates.distinct().firstOrNull { root ->
        val goInRoot = root.resolve("bin/go$suffix")
        Files.isDirectory(root.resolve("src")) && Files.isRegularFile(goInRoot) && Files.isExecutable(goInRoot) &&
            runCatching { goInRoot.toRealPath() == real }.getOrDefault(false)
    }
}

/** A local validation subprocess is distinct from normal Go resolution. It must not
 * select/download an effective toolchain or read the current project's manifest. */
internal enum class GoSdkValidationFailure { INVALID_LAYOUT, START_FAILED, TIME_LIMIT, OUTPUT_LIMIT, NONZERO_EXIT, INVALID_VERSION }
internal data class GoSdkValidation(val home: Path?, val failure: GoSdkValidationFailure? = null)

internal fun validateGoSdkLauncher(binary: Path, inherited: Map<String, String> = System.getenv(),
                                   checkCanceled: () -> Unit = {}): GoSdkValidation {
    val host = GoHost.current()
    val home = resolveGoSdkHome(binary, null, host.executableSuffix)
        ?: return GoSdkValidation(null, GoSdkValidationFailure.INVALID_LAYOUT)
    val failure = validateLocalVersionCommand(binary, inherited, checkCanceled) { version ->
        version.startsWith("go version go") || version.startsWith("go version devel ")
    }
    return if (failure == null) GoSdkValidation(home) else GoSdkValidation(null, failure)
}

/** Explicit tool validation; no project cwd, normal invocation policy unchanged. */
internal fun validateLocalVersionCommand(binary: Path, inherited: Map<String, String>, checkCanceled: () -> Unit = {},
                                         accept: (String) -> Boolean): GoSdkValidationFailure? {
    if (!goUsableExecutable(binary)) return GoSdkValidationFailure.INVALID_LAYOUT
    val host = GoHost.current()
    checkCanceled()
    val dir = Files.createTempDirectory("go-tool-validate-")
    val output = dir.resolve("version.txt")
    try {
        val builder = ProcessBuilder(binary.toString(), "version").directory(dir.toFile())
            .redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
        val environment = builder.environment()
        environment.clear()
        environment.putAll(inherited.filterKeys { host.key(it) !in setOf("GOROOT", "GOENV", "GOTOOLCHAIN", "GOFLAGS", "GOWORK") })
        // Only this isolated local validation, never normal Go/LSP commands.
        environment["GOENV"] = "off"
        environment["GOTOOLCHAIN"] = "local"
        environment["GOWORK"] = "off"
        checkCanceled()
        val process = try { builder.start() } catch (_: java.io.IOException) {
            return GoSdkValidationFailure.START_FAILED
        }
        try {
            val result = goWaitBounded(process, java.time.Duration.ofSeconds(4), { Files.size(output) > 8192 }, checkCanceled)
            when (result.limit) {
                GoBoundedLimit.OUTPUT -> return GoSdkValidationFailure.OUTPUT_LIMIT
                GoBoundedLimit.TIME -> return GoSdkValidationFailure.TIME_LIMIT
                null -> Unit
            }
            if (result.exitCode != 0) return GoSdkValidationFailure.NONZERO_EXIT
            val version = Files.readString(output).trimEnd()
            return if (accept(version)) null else GoSdkValidationFailure.INVALID_VERSION
        } finally {
            goStopBoundedProcess(process)
        }
    } finally {
        runCatching { Files.deleteIfExists(output); Files.deleteIfExists(dir) }
    }
}

internal class GoSdkRootConflictException : IllegalArgumentException(
    "GOROOT does not identify the selected local Go SDK; select the matching SDK or remove the conflicting override")

/** Ordered local candidates. Validation is injected for regression tests and is
 * invoked by the background owner, never a native SDK getter on EDT. */
internal fun chooseValidatedGoLauncher(explicit: String, candidates: List<Path>,
                                       validate: (Path) -> GoSdkValidation): Path? {
    if (explicit.isNotEmpty()) return goAbsoluteHostPath(explicit)?.takeIf { validate(it).home != null }
    return candidates.firstOrNull { validate(it).home != null }
}

/** A successful check is reusable only for the same observed executable. A
 * replacement or an explicit Detect/Refresh can invalidate it. No negative cache. */
internal data class GoSdkFileStamp(val real: Path, val key: Any?, val size: Long, val modified: java.nio.file.attribute.FileTime)
internal fun goSdkFileStamp(path: Path): GoSdkFileStamp? = runCatching {
    val real = path.toRealPath()
    val attrs = Files.readAttributes(real, BasicFileAttributes::class.java)
    if (!attrs.isRegularFile || !Files.isExecutable(real)) null
    else GoSdkFileStamp(real, attrs.fileKey(), attrs.size(), attrs.lastModifiedTime())
}.getOrNull()

internal fun goSdkRootConflict(launcher: Path, configuredRoot: String?, suffix: String): Boolean {
    if (configuredRoot.isNullOrEmpty()) return false
    val root = goAbsoluteHostPath(configuredRoot) ?: return true
    return resolveGoSdkHome(launcher, root, suffix)?.let { home ->
        !goSameSdkHome(home, root)
    } ?: true
}

/** Common bounded non-interactive process contract. The caller must route/drain
 * both output streams and own the output storage. Never call on EDT. */
internal enum class GoBoundedLimit { TIME, OUTPUT }
internal data class GoBoundedExit(val exitCode: Int? = null, val limit: GoBoundedLimit? = null)
internal fun goWaitBounded(process: Process, timeout: java.time.Duration, outputExceeded: () -> Boolean,
                           checkCanceled: () -> Unit): GoBoundedExit {
    val children = linkedSetOf<ProcessHandle>()
    fun observe() {
        runCatching { process.descendants().use { descendants -> descendants.forEach { children.add(it) } } }
        // A known child may itself spawn a process after the parent has exited.
        children.toList().forEach { child ->
            if (child.isAlive) runCatching { child.descendants().use { descendants -> descendants.forEach { children.add(it) } } }
        }
        children.removeIf { !it.isAlive }
    }
    try {
        observe()
        process.outputStream.close()
        return goAwaitBoundedExit(timeout, System::nanoTime, checkCanceled, outputExceeded, ::observe) { nanos ->
            if (process.waitFor(nanos, java.util.concurrent.TimeUnit.NANOSECONDS)) process.exitValue() else null
        }
    } finally {
        observe()
        // ProcessHandle retains the process identity, not just a reusable PID.
        // Java cannot recover a child that detached before the first observation.
        children.toList().asReversed().forEach { child -> runCatching { if (child.isAlive) child.destroyForcibly() } }
        goStopBoundedProcess(process)
    }
}

/** Accept an exit only while the wait budget is open. A timed wait may wake late,
 * even when it reports success. Check cancellation and output on every wakeup. */
internal fun goAwaitBoundedExit(timeout: java.time.Duration, nanoTime: () -> Long,
                               checkCanceled: () -> Unit, outputExceeded: () -> Boolean,
                               observe: () -> Unit, waitFor: (Long) -> Int?): GoBoundedExit {
    val budget = timeout.toNanos()
    val slice = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(50)
    val started = nanoTime()
    var exitCode: Int? = null
    while (true) {
        checkCanceled()
        if (exitCode == null) observe()
        if (outputExceeded()) return GoBoundedExit(limit = GoBoundedLimit.OUTPUT)
        val elapsed = nanoTime() - started
        if (elapsed >= budget) return GoBoundedExit(limit = GoBoundedLimit.TIME)
        if (exitCode != null) return GoBoundedExit(exitCode = exitCode)
        exitCode = waitFor(minOf(slice, budget - elapsed))
    }
}

internal fun goStopBoundedProcess(process: Process) {
    if (!process.isAlive) return
    // Snapshot descendants before stopping the parent. ProcessHandle is a
    // best-effort portable API, not an OS process-group ownership guarantee.
    runCatching { process.descendants().use { descendants -> descendants.forEach { child -> runCatching { child.destroyForcibly() } } } }
    process.destroyForcibly()
    process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)
}
