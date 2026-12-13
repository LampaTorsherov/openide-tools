package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

/** Configured intent only. Empty override inherits the next lower layer; an
 * explicit unavailable executable must not silently fall back to another dlv. */
internal fun goDelveSelection(application: String, project: String = "", run: String = ""): String =
    run.ifBlank { project.ifBlank { application } }

internal enum class GoDelveAvailability { MISSING, INVALID_PATH, START_FAILED, TIME_LIMIT, OUTPUT_LIMIT, NONZERO_EXIT, INVALID_RESPONSE, AVAILABLE }
internal data class GoDelveObservation(val availability: GoDelveAvailability, val executable: Path? = null)

/** Only an explicit user check invokes dlv version. No installer, project code,
 * network request by the plugin, debug session, or implicit fallback. Output is
 * bounded and not returned to logs/UI (it could contain arbitrary text). */
internal fun validateGoDelve(executable: String?, inherited: Map<String, String> = System.getenv(), checkCanceled: () -> Unit = {}): GoDelveObservation {
    if (executable.isNullOrBlank()) return GoDelveObservation(GoDelveAvailability.MISSING)
    val path = goAbsoluteHostPath(executable)
        ?: return GoDelveObservation(GoDelveAvailability.INVALID_PATH)
    fun result(status: GoDelveAvailability) = GoDelveObservation(status, path)
    if (!goUsableExecutable(path)) return result(GoDelveAvailability.INVALID_PATH)
    checkCanceled()
    val dir = try { Files.createTempDirectory("go-delve-check-") }
        catch (_: java.io.IOException) { return result(GoDelveAvailability.START_FAILED) }
    val output = dir.resolve("version.txt")
    try {
        val process = try {
            ProcessBuilder(path.toString(), "version").directory(dir.toFile()).apply {
                environment().clear(); environment().putAll(inherited)
            }.redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: java.io.IOException) { return result(GoDelveAvailability.START_FAILED) }
        try {
            val exit = goWaitBounded(process, java.time.Duration.ofSeconds(4), { Files.size(output) > 8192 }, checkCanceled)
            when (exit.limit) {
                GoBoundedLimit.OUTPUT -> return result(GoDelveAvailability.OUTPUT_LIMIT)
                GoBoundedLimit.TIME -> return result(GoDelveAvailability.TIME_LIMIT)
                null -> Unit
            }
            if (exit.exitCode != 0) return result(GoDelveAvailability.NONZERO_EXIT)
            val lines = Files.readString(output).lineSequence().toList()
            return result(if (lines.any { it.trim() == "Delve Debugger" } &&
                lines.any { it.startsWith("Version:") && it.substringAfter(':').isNotBlank() })
                GoDelveAvailability.AVAILABLE else GoDelveAvailability.INVALID_RESPONSE)
        } finally {
            goStopBoundedProcess(process)
        }
    } catch (_: java.io.IOException) { return result(GoDelveAvailability.START_FAILED) }
    finally { runCatching { Files.deleteIfExists(output); Files.deleteIfExists(dir) } }
}
