package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal enum class GoLintConfig(val label: String) {
    AUTO("Auto"), FILE("Explicit file"), NONE("No config");
    override fun toString() = label
}

internal data class GoLintOptions(var enabled: Boolean = false, var executable: String = "",
                                  var config: GoLintConfig = GoLintConfig.AUTO, var file: String = "",
                                  var verified: String = "", var onSave: Boolean = false,
                                  var only: String = "", var concurrency: Int = 0) {
    val active get() = enabled && verified.isNotBlank()
}

internal class GoLintFailure(message: String, val unavailable: Boolean = false) : Exception(message)
internal data class GoLintTool(val path: Path, val identity: String, val version: String, val outputs: List<String>,
                               val runFlags: Set<String> = emptySet())
internal data class GoLintIssue(val rule: String, val message: String, val severity: String,
                                val file: String, val line: Int, val column: Int,
                                val from: Int = line, val to: Int = line, val byteOffset: Int? = null, val edit: GoLintEdit? = null) {
    fun matches(query: String) = rule.contains(query, true) || message.contains(query, true) ||
        file.contains(query, true) || severity.contains(query, true)
}
internal data class GoLintReport(val config: Path?, val module: Path, val workspace: Path?, val go: String,
                                val issues: List<GoLintIssue>, val arguments: List<String> = emptyList())
internal data class GoLintLimits(val timeout: Duration = Duration.ofMinutes(2), val stream: Int = 512 * 1024,
                                 val json: Int = 8 * 1024 * 1024, val issues: Int = 10000)

private const val FINDINGS = 47
private const val WRONG_TOOL = "Unsupported golangci-lint CLI. Check the executable in Settings → Go → golangci-lint."
private const val LOST_TOOL = "golangci-lint is missing or changed. Check the executable again in Settings → Go → golangci-lint."

internal fun lintIdentity(path: Path): String {
    val stamp = goSdkFileStamp(path) ?: throw GoLintFailure(LOST_TOOL, true)
    return listOf(path, stamp.real, stamp.key, stamp.size, stamp.modified).joinToString("|")
}

private data class LintOutput(val code: Int, val out: String, val err: String)
private fun lintCommand(binary: Path, args: List<String>, cwd: Path, env: Map<String, String>,
                        limits: GoLintLimits, check: () -> Unit, report: Path? = null): LintOutput {
    val builder = ProcessBuilder(listOf(binary.toString()) + args).directory(cwd.toFile())
    builder.environment().apply { clear(); putAll(env) }
    check()
    val process = try { builder.start() } catch (_: java.io.IOException) {
        throw GoLintFailure("Cannot start ${binary.fileName}. Check the executable and working directory.", binary.fileName.toString() !in setOf("go", "go.exe"))
    }
    try {
        val over = AtomicBoolean()
        fun drain(stream: InputStream) = FutureTask {
            stream.use { it.readNBytes(limits.stream + 1) }.also { if (it.size > limits.stream) over.set(true) }
        }.also { Thread.startVirtualThread(it) }
        val stdout = drain(process.inputStream)
        val stderr = drain(process.errorStream)
        fun exceeded() = over.get() || (report != null && Files.isRegularFile(report, NOFOLLOW_LINKS) && Files.size(report) > limits.json)
        val exit = goWaitBounded(process, limits.timeout, ::exceeded, check)
        if (exit.limit == GoBoundedLimit.TIME) throw GoLintFailure("Check timed out.")
        if (exit.limit == GoBoundedLimit.OUTPUT) throw GoLintFailure("Output limit exceeded.")
        val out = stdout.get(2, TimeUnit.SECONDS)
        val err = stderr.get(2, TimeUnit.SECONDS)
        if (exceeded()) throw GoLintFailure("Output limit exceeded.")
        check()
        return LintOutput(requireNotNull(exit.exitCode), out.decodeToString(), err.decodeToString())
    } finally { goStopBoundedProcess(process) }
}

internal val GoLintTool.release: String
    get() = Regex("""\bversion\s+v?(\d+\.\d+(?:\.\d+)?)(?![\d.])""", RegexOption.IGNORE_CASE)
        .find(version.substringBefore(" built with "))?.groupValues?.get(1) ?: "unknown"

private fun lintFlags(help: String): Set<String> =
    Regex("""(?m)^\s*(?:-\w,\s+)?--([a-z0-9.-]+)(?=\s|\[|$)""").findAll(help)
        .map { it.groupValues[1] }.toSet()

internal fun lintOutputs(help: String): List<String> {
    val flags = lintFlags(help)
    if (!flags.containsAll(listOf("config", "no-config", "fix", "issues-exit-code", "path-mode", "path-prefix",
            "output.json.path", "output.text.path", "show-stats", "build-tags", "modules-download-mode")))
        throw GoLintFailure(WRONG_TOOL, true)
    // A JSON override alone leaves e.g. an existing output.formats.text.path writable.
    return flags.filter { it.startsWith("output.") && it.endsWith(".path") && it != "output.json.path" }
        .map { "--$it=" }
}

internal fun probeGoLint(path: Path, env: Map<String, String>, check: () -> Unit): GoLintTool {
    val identity = lintIdentity(path)
    val tmp = Files.createTempDirectory("go-lint-probe-")
    try {
        fun query(vararg args: String): String {
            val result = lintCommand(path, args.toList(), tmp, env, GoLintLimits(Duration.ofSeconds(6)), check)
            if (result.code != 0) throw GoLintFailure(WRONG_TOOL, true)
            return result.out
        }
        val version = query("version").lineSequence().first().take(240)
        if (!version.contains("golangci-lint") || !query("config", "path", "--help").contains("--json"))
            throw GoLintFailure(WRONG_TOOL, true)
        val runHelp = query("run", "--help")
        val outputs = lintOutputs(runHelp)
        if (lintIdentity(path) != identity) throw GoLintFailure(LOST_TOOL, true)
        return GoLintTool(path, identity, version, outputs, lintFlags(runHelp))
    } finally { Files.deleteIfExists(tmp) }
}

internal const val LINT_MAX_CPUS = 1024
private val lintName = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")

/** Only a confirmed absence of configuration permits IDE defaults. */
internal fun lintFallback(options: GoLintOptions, flags: Set<String>, config: Path?): List<String> {
    if (config != null) return emptyList()
    val args = mutableListOf<String>()
    if (options.only.isNotEmpty()) {
        if ("enable-only" !in flags) throw GoLintFailure("This CLI lacks --enable-only. Clear the IDE rule selection.")
        if (options.only.length > 8192) throw GoLintFailure("Select fewer linters.")
        val names = options.only.split(',')
        if (names.size > 1024 || names.distinct().size != names.size ||
            names.any { !lintName.matches(it) }) throw GoLintFailure("Invalid lint selection. Reload the list and select rules again.")
        args.add("--enable-only=" + options.only)
    }
    if (options.concurrency != 0) {
        if ("concurrency" !in flags) throw GoLintFailure("This CLI lacks --concurrency. Reset CPUs to 0.")
        if (options.concurrency !in 1..LINT_MAX_CPUS) throw GoLintFailure("Invalid golangci-lint CPU limit.")
        args.add("--concurrency=" + options.concurrency)
    }
    return args
}

internal fun lintRuleNames(json: String): List<String> {
    try {
        require(json.length <= 1024 * 1024)
        val root = strictObject("""{"rules":$json}""")
        require(root.size() == 1)
        val rows = root.getAsJsonArray("rules")
        require(rows.size() in 1..1024)
        val names = rows.map { it.asJsonObject.lintText("name", 128) }
        require(names.all { lintName.matches(it) } && names.toSet().size == names.size)
        return names.sorted()
    } catch (_: Exception) {
        throw GoLintFailure("Unsupported rule list. Check help linters --json with this executable.")
    }
}

internal data class GoLintCatalog(val names: List<String>, val diff: Boolean, val stdin: Boolean)

/** A user-requested lookup, isolated from the selected project and its local plugins. */
internal fun lintCatalog(tool: GoLintTool, env: Map<String, String>, check: () -> Unit): GoLintCatalog {
    val dir = Files.createTempDirectory("go-lint-catalog-")
    try {
        fun query(vararg args: String): String {
            check()
            if (lintIdentity(tool.path) != tool.identity) throw GoLintFailure(LOST_TOOL, true)
            val result = lintCommand(tool.path, args.toList(), dir, env,
                GoLintLimits(Duration.ofSeconds(6), stream = 1024 * 1024), check)
            return if (result.code == 0) result.out else ""
        }
        val names = if ("enable-only" in tool.runFlags) lintRuleNames(query("help", "linters", "--json")) else emptyList()
        val fmt = lintFlags(query("fmt", "--help"))
        if (lintIdentity(tool.path) != tool.identity) throw GoLintFailure(LOST_TOOL, true)
        return GoLintCatalog(names, "diff" in fmt, "stdin" in fmt)
    } finally { Files.deleteIfExists(dir) }
}

private fun JsonObject.lintText(key: String, max: Int): String {
    val item = get(key)
    require(item.isJsonPrimitive && item.asJsonPrimitive.isString)
    return item.asString.also { require(it.length <= max && '\u0000' !in it) }
}

internal data class GoLintEdit(val start: Int, val end: Int, val replacement: String, val originalLine: String)

/** A malformed or ambiguous suggestion must never hide the underlying finding. */
private fun JsonObject.suggestion(): GoLintEdit? = runCatching {
    val fix = getAsJsonArray("SuggestedFixes")?.singleOrNull()?.asJsonObject ?: return null
    val edit = fix.getAsJsonArray("TextEdits")?.singleOrNull()?.asJsonObject ?: return null
    if (edit.keySet() != setOf("Pos", "End", "NewText")) return null
    fun offset(key: String) = edit[key].asJsonPrimitive.run { require(isNumber); asString.toInt() }
    val start = offset("Pos")
    val end = offset("End")
    if (start < 0 || end <= start || end - start > 8192) return null
    val line = getAsJsonArray("SourceLines")?.singleOrNull()?.asJsonPrimitive ?: return null
    if (!line.isString || line.asString.length > 8192) return null
    val encoded = edit.lintText("NewText", 12288)
    val bytes = java.util.Base64.getDecoder().decode(encoded)
    if (bytes.size > 8192 || java.util.Base64.getEncoder().encodeToString(bytes) != encoded) return null
    val replacement = bytes.decodeToString(throwOnInvalidSequence = true)
    if (replacement.any { it.isISOControl() && it != '\t' }) return null
    GoLintEdit(start, end, replacement, line.asString)
}.getOrNull()

internal fun readGoLintIssues(json: String, exit: Int, limits: GoLintLimits, check: () -> Unit): List<GoLintIssue> {
    try {
        require(json.length <= limits.json)
        val root = strictObject(json)
        require(root["Report"].isJsonObject && !root.getAsJsonObject("Report").has("Error"))
        val rows = root.getAsJsonArray("Issues")
        require(rows.size() <= limits.issues && exit == if (rows.isEmpty) 0 else FINDINGS)
        return rows.map { row ->
            check()
            val item = row.asJsonObject
            val pos = item.getAsJsonObject("Pos")
            fun number(key: String, source: JsonObject = pos) = source[key].let {
                require(it.isJsonPrimitive && it.asJsonPrimitive.isNumber)
                it.asString.toInt().also { n -> require(n >= 0) }
            }
            val range = item["LineRange"]?.takeUnless { it.isJsonNull }?.asJsonObject
            val line = number("Line")
            val from = range?.let { number("From", it) } ?: line
            val to = range?.let { number("To", it) } ?: line
            require(from > 0 && to >= from)
            GoLintIssue(item.lintText("FromLinter", 256), item.lintText("Text", 8192),
                if (item.has("Severity")) item.lintText("Severity", 128) else "", pos.lintText("Filename", 8192),
                line, if (pos.has("Column")) number("Column") else 0, from, to,
                if (pos.has("Offset")) number("Offset") else null, item.suggestion()).also {
                require(it.message.isNotBlank() && it.rule.isNotBlank() && it.file.isNotBlank() && it.line > 0)
            }
        }
    } catch (e: Exception) {
        if (e is java.util.concurrent.CancellationException || e is InterruptedException) throw e
        check()
        throw GoLintFailure("Invalid or incomplete golangci-lint report (exit $exit).")
    }
}

private fun lintConfig(options: GoLintOptions, tool: GoLintTool, dir: Path, env: Map<String, String>,
                       check: () -> Unit): Path? {
    if (options.config == GoLintConfig.NONE) return null
    val explicit = if (options.config == GoLintConfig.FILE) {
        goAbsoluteHostPath(options.file)?.takeIf { Files.isRegularFile(it) }
            ?: throw GoLintFailure("Choose an existing absolute configuration file.")
    } else null
    val args = listOf("config", "path", "--json") + listOfNotNull(explicit?.let { "--config=$it" })
    val result = lintCommand(tool.path, args, dir, env, GoLintLimits(Duration.ofSeconds(15)), check)
    if (result.code != 0) throw GoLintFailure("Cannot load golangci-lint configuration. Check the selected config (exit ${result.code}).")
    val data = strictObject(result.out)
    if (data.lintText("path", 8192).isEmpty() && explicit == null) return null
    return goAbsoluteHostPath(data.lintText("absolutePath", 8192))?.takeIf {
        Files.isRegularFile(it) && (explicit == null || Files.isSameFile(it, explicit))
    } ?: throw GoLintFailure("Cannot confirm the selected configuration file.")
}

internal fun runGoLint(options: GoLintOptions, tool: GoLintTool, sdk: GoInvocation, dir: Path,
                       context: GoResolutionContext? = null, limits: GoLintLimits = GoLintLimits(),
                       module: Boolean = false, beforeRun: (Path, Path?, Path?) -> Unit = { _, _, _ -> },
                       check: () -> Unit): GoLintReport {
    if (!options.active) throw GoLintFailure("Enable golangci-lint in Go settings first.")
    fun verify() {
        check()
        if (options.verified != tool.identity || lintIdentity(tool.path) != tool.identity) throw GoLintFailure(LOST_TOOL, true)
    }
    verify()
    if (dir.parent == null || !Files.isDirectory(dir)) throw GoLintFailure("Select a Go package directory.")
    val env = sdk.environment
    val goEnv = lintCommand(Path.of(sdk.executable), listOf("env", "-json", "GOMOD", "GOWORK", "GOVERSION"),
        dir, env, GoLintLimits(Duration.ofSeconds(20)), check)
    if (goEnv.code != 0) throw GoLintFailure("Cannot resolve the Go toolchain and module for this package.")
    val info = strictObject(goEnv.out)
    val mod = goAbsoluteHostPath(info.lintText("GOMOD", 8192))?.takeIf { it.fileName.toString() == "go.mod" && Files.isRegularFile(it) }
        ?: throw GoLintFailure("Select a package in an active Go module.")
    if (module && !Files.isSameFile(mod.parent, dir)) throw GoLintFailure("The selected module root has changed.")
    val work = goAbsoluteHostPath(info.lintText("GOWORK", 8192))
    if (context != null && (context.members.none { Files.isSameFile(it, mod.parent) } ||
            (context.workspace != work && (work == null || context.workspace == null || !Files.isSameFile(work, context.workspace)))))
        throw GoLintFailure("The Go workspace has changed. Refresh the project and rerun.")
    verify()
    val config = lintConfig(options, tool, dir, env, check)
    val fallback = lintFallback(options, tool.runFlags, config)
    beforeRun(mod.parent, work, config)
    val tmp = Files.createTempDirectory("go-lint-result-")
    val report = tmp.resolve("issues.json")
    try {
        val args = buildList {
            add("run")
            add(config?.let { "--config=$it" } ?: "--no-config")
            addAll(fallback)
            addAll(tool.outputs)
            add("--output.json.path=$report")
            add("--show-stats=false")
            add("--path-mode=abs")
            add("--path-prefix=")
            add("--issues-exit-code=$FINDINGS")
            add("--fix=false")
            for (flag in sdk.packageFlags) when {
                flag.startsWith("-tags=") -> add("--build-tags=" + flag.substringAfter('=').split(',', ' ').filter(String::isNotBlank).joinToString(","))
                flag.startsWith("-mod=") -> add("--modules-download-mode=" + flag.substringAfter('='))
                else -> throw GoLintFailure("Unsupported package resolution flag for golangci-lint: -${goFlagName(flag)}")
            }
            add(if (module) "./..." else ".")
        }
        verify()
        val result = lintCommand(tool.path, args, dir, env, limits, check, report)
        verify()
        if (result.code != 0 && result.code != FINDINGS) {
            val reason = when {
                result.code == 4 -> "Check timed out"
                result.code == 5 || result.err.contains("load package", true) || result.err.contains("no go files", true) -> "Cannot load Go package"
                result.err.contains("config", true) -> "Invalid golangci-lint configuration"
                else -> "golangci-lint failed"
            }
            throw GoLintFailure("$reason (exit ${result.code})")
        }
        if (!Files.isRegularFile(report, NOFOLLOW_LINKS)) throw GoLintFailure("Missing golangci-lint report.")
        val bytes = Files.newInputStream(report, NOFOLLOW_LINKS).use { it.readNBytes(limits.json + 1) }
        if (bytes.size > limits.json) throw GoLintFailure("Report limit exceeded.")
        val issues = readGoLintIssues(bytes.decodeToString(throwOnInvalidSequence = true), result.code, limits, check)
        return GoLintReport(config, mod.parent, work, info.lintText("GOVERSION", 128), issues,
            args.filter { it in fallback || it in setOf("run", "--fix=false", "--path-mode=abs", "--no-config", ".", "./...") ||
                it.startsWith("--config=") || it.startsWith("--output.json.path=") }
                .map { if (it.startsWith("--config=") || it.startsWith("--output.json.path=")) it.substringBefore('=') + "=<path>" else it })
    } finally {
        Files.deleteIfExists(report)
        Files.deleteIfExists(tmp)
    }
}
