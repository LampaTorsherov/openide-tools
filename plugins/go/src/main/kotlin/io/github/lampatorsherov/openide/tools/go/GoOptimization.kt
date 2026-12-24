package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class GoOptFailure(message: String, val output: String = "") : Exception(message)

internal enum class GoEscapeKind(val label: String) {
    ESCAPE("Escapes"), MOVE("Moved to heap"), LEAK("Parameter leak"), LOCAL("Does not escape")
}

internal data class GoOptSite(val file: Path?, val line: Int, val column: Int) {
    fun label() = (file?.fileName?.toString() ?: "Unmapped") + ":$line:$column"
}

internal data class GoOptStep(val site: GoOptSite, val message: String)
internal sealed interface GoOptDecision {
    val site: GoOptSite
    val message: String
    val label: String
    fun matches(query: String): Boolean
}

internal data class GoEscape(
    val kind: GoEscapeKind, override val site: GoOptSite, override val message: String, val flow: List<GoOptStep>
) : GoOptDecision {
    override val label get() = kind.label
    override fun matches(query: String) = label.contains(query, true) || message.contains(query, true) ||
        flow.any { it.message.contains(query, true) }
}

internal class GoOptPackage(
    val sdk: GoInvocation, val directory: Path, val pkg: String, val packageId: String,
    val version: String, val os: String, val arch: String, val cgo: String, val flags: String,
    val sources: Set<Path>, val inputs: Map<Path, String?>, val imports: Boolean
) {
    fun same(other: GoOptPackage) = sdk == other.sdk && directory == other.directory && pkg == other.pkg &&
        packageId == other.packageId && version == other.version && os == other.os && arch == other.arch &&
        cgo == other.cgo && flags == other.flags && sources == other.sources && inputs == other.inputs
}

internal class GoOptResult(
    val target: GoOptPackage, val rows: List<GoEscape>, val inlining: GoInlining,
    val output: String, val hasLog: Boolean, val mapped: Boolean
) {
    val directory get() = target.directory
    val pkg get() = target.pkg
    val version get() = target.version
    val platform get() = "${target.os}/${target.arch} · CGO=${target.cgo}"
    val sources get() = target.sources
    val inputs get() = target.inputs
    fun current(check: () -> Unit): Boolean = optSnapshot(inputs.keys, check) == inputs
}

private const val MIB = 1024 * 1024
internal data class GoOptLimits(
    val timeout: Duration = Duration.ofSeconds(60), val stdout: Int = MIB, val stderr: Int = 8 * MIB,
    val json: Int = 16 * MIB, val line: Int = 128 * 1024, val files: Int = 256,
    val messages: Int = 30_000, val related: Int = 60_000
)

private fun ensureOpt(value: Boolean, reason: String = "Unexpected Go compiler output") {
    if (!value) throw GoOptFailure(reason)
}

private fun optRead(file: Path, remaining: Int): ByteArray {
    ensureOpt(Files.isRegularFile(file, NOFOLLOW_LINKS), "Expected a regular local file")
    val bytes = Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readNBytes(remaining + 1) }
    ensureOpt(bytes.size <= remaining, "Go optimization input or log byte limit exceeded")
    return bytes
}

// The compiler columns are one-based UTF-8 byte positions even in the JSON range.
// Compare the whole normalized editor text before using the UTF-16 offset.
internal fun goOptOffset(bytes: ByteArray, document: CharSequence, line: Int, column: Int): Int? {
    if (line < 1 || column < 1) return null
    val raw = bytes.decodeToString(throwOnInvalidSequence = true)
    if (raw.contains("/*line ") || raw.lineSequence().any { it.startsWith("//line ") } ||
        raw.contains("// Code generated ") || raw.startsWith('\uFEFF') || '\r' in raw.replace("\r\n", "")) return null
    val text = raw.replace("\r\n", "\n")
    if (!text.contentEquals(document)) return null
    var offset = 0
    repeat(line - 1) {
        offset = text.indexOf('\n', offset) + 1
        if (offset == 0) return null
    }
    var col = 1
    while (offset < text.length && text[offset] != '\n') {
        if (col == column) return offset
        val cp = text.codePointAt(offset)
        col += when {
            cp < 128 -> 1
            cp < 2048 -> 2
            cp < 65536 -> 3
            else -> 4
        }
        if (col > column) return null
        offset += Character.charCount(cp)
    }
    return null
}

private fun optDigest(bytes: ByteArray): String =
    java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

private fun optSnapshot(paths: Set<Path>, check: () -> Unit): Map<Path, String?> {
    var remaining = 16 * MIB
    return paths.associateWith { path ->
        check()
        if (Files.notExists(path, NOFOLLOW_LINKS)) null else {
            val bytes = optRead(path, minOf(remaining, 4 * MIB))
            remaining -= bytes.size
            optDigest(bytes)
        }
    }
}

internal fun GoOptResult.source(site: GoOptSite, check: () -> Unit): ByteArray? {
    val path = site.file ?: return null
    if (!mapped || path !in sources || !current(check)) return null
    val bytes = optRead(path, 4 * MIB)
    return bytes.takeIf { optDigest(it) == inputs[path] }
}

internal fun goOptCheckFlags(flags: List<String>) {
    val conflicts = setOf("gcflags", "o", "buildmode", "compiler", "overlay", "modfile", "toolexec",
        "asmflags", "ldflags", "gccgoflags", "work", "n", "x", "a", "C", "trimpath", "cover", "coverpkg",
        "covermode", "json", "debug-actiongraph", "debug-trace", "pkgdir", "linkshared")
    for (flag in flags) {
        val key = goFlagName(flag)
        if (key in conflicts) throw GoOptFailure("Remove -$key from Go settings or GOFLAGS for this analysis.")
    }
}

private data class OptOutput(val stdout: String, val stderr: String)

private fun optRun(command: GoCommandInvocation, limits: GoOptLimits, check: () -> Unit): OptOutput {
    check()
    val process = ProcessBuilder(command.argv).directory(command.cwd.toFile()).apply {
        environment().apply { clear(); putAll(command.environment) }
    }.start()
    val overflow = AtomicBoolean()
    fun read(stream: InputStream, limit: Int) = FutureTask {
        stream.use { it.readNBytes(limit + 1) }.also { if (it.size > limit) overflow.set(true) }
    }.also { Thread.startVirtualThread(it) }
    try {
        val out = read(process.inputStream, limits.stdout)
        val err = read(process.errorStream, limits.stderr)
        val exit = goWaitBounded(process, limits.timeout, overflow::get, check)
        if (exit.limit == GoBoundedLimit.TIME) throw GoOptFailure("Go command timed out")
        val stdout = out.get(2, TimeUnit.SECONDS)
        val stderr = err.get(2, TimeUnit.SECONDS)
        check()
        ensureOpt(!overflow.get() && exit.limit == null, "Go command output limit exceeded")
        val diagnostics = stderr.toString(Charsets.UTF_8)
        if (exit.exitCode != 0) throw GoOptFailure("Go ${command.arguments.first()} failed (exit ${exit.exitCode})",
            diagnostics.take(65536))
        return OptOutput(stdout.decodeToString(throwOnInvalidSequence = true), diagnostics)
    } finally { goStopBoundedProcess(process) }
}

private fun JsonObject.optString(key: String) = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    ?: throw GoOptFailure("Missing Go output field: $key")

private fun optObject(value: String): JsonObject = try { JsonParser.parseString(value).asJsonObject }
catch (_: RuntimeException) { throw GoOptFailure("Incompatible Go JSON output") }

private fun resolveOptPackage(
    sdk: GoInvocation, directory: Path, selected: String?, limits: GoOptLimits, check: () -> Unit
): GoOptPackage {
    check()
    val cwd = directory.toRealPath()
    ensureOpt(cwd == directory.toAbsolutePath().normalize(), "Select the real package directory instead of a link")
    ensureOpt(cwd.parent != null && directory.fileName.toString() != "...", "Select one package directory")
    ensureOpt(selected?.endsWith("_test.go") != true, "Choose a non-test Go file or its package directory")
    val buildFlags = sdk.flags(GoCommandIntent.BUILD)
    goOptCheckFlags(buildFlags)
    sdk.environment.entries.firstOrNull { GoHost.current().key(it.key) == "GOFLAGS" }?.let {
        goOptCheckFlags(goEffectiveFlagList(it.value))
    }
    fun run(intent: GoCommandIntent, args: List<String>) = optRun(sdk.command(intent, cwd, args), limits, check)
    val env = optObject(run(GoCommandIntent.ENV, listOf("env", "-json", "GOFLAGS", "GOOS", "GOARCH",
        "GOVERSION", "GOMOD", "GOWORK", "GOENV", "CGO_ENABLED")).stdout)
    goOptCheckFlags(goEffectiveFlagList(env.optString("GOFLAGS")))
    val version = env.optString("GOVERSION")
    val os = env.optString("GOOS")
    val arch = env.optString("GOARCH")
    val pkg = optObject(run(GoCommandIntent.PACKAGE_LIST,
        listOf("list", "-json=Dir,Name,ImportPath,GoFiles,CgoFiles,Imports") + sdk.packageFlags + ".").stdout)
    val name = pkg.optString("ImportPath")
    ensureOpt(Path.of(pkg.optString("Dir")).toRealPath() == cwd && name.isNotBlank() && name != "all" &&
        !name.contains("...") && name.none { it.isWhitespace() || it == '=' }, "Cannot isolate the selected Go package")
    val sources = linkedSetOf<Path>()
    for (field in listOf("GoFiles", "CgoFiles")) {
        for (f in pkg.getAsJsonArray(field) ?: continue) {
            val path = cwd.resolve(f.asString).normalize()
            ensureOpt(path.parent == cwd && path.fileName.toString() == f.asString && f.asString.endsWith(".go"))
            sources.add(path)
            ensureOpt(sources.size <= limits.files, "Too many package sources")
        }
    }
    ensureOpt(sources.isNotEmpty() && (selected == null || sources.any { it.fileName.toString() == selected }),
        "File excluded by build settings or no buildable Go source")
    val inputs = sources.toMutableSet()
    for (key in listOf("GOMOD", "GOWORK", "GOENV")) {
        val value = env.optString(key)
        if (value in listOf("", "off", "/dev/null", "NUL")) continue
        val file = goAbsoluteHostPath(value) ?: continue
        inputs.add(file)
        if (key == "GOMOD") inputs.add(file.resolveSibling("go.sum"))
        if (key == "GOWORK") inputs.add(file.resolveSibling("go.work.sum"))
    }
    val snapshot = optSnapshot(inputs, check)
    ensureOpt(sources.all { snapshot[it] != null }, "A package source disappeared")
    val packageId = if (pkg.optString("Name") == "main") "main" else name
    return GoOptPackage(sdk, cwd, name, packageId, version, os, arch, env.optString("CGO_ENABLED"),
        env.optString("GOFLAGS"), sources, snapshot, (pkg.getAsJsonArray("Imports")?.size() ?: 0) > 0)
}

private fun GoOptPackage.build(
    stage: GoBuildArtifact, flags: String, limits: GoOptLimits, check: () -> Unit
): String {
    val args = listOf("build") + sdk.flags(GoCommandIntent.BUILD) +
        listOf("-gcflags=$pkg=$flags", "-o", stage.file.toString(), ".")
    val output = optRun(sdk.command(GoCommandIntent.BUILD, directory, args), limits, check).stderr
    stage.fresh()
    check()
    return output
}

internal fun assembleGoPackage(
    result: GoOptResult, sdk: GoInvocation, limits: GoOptLimits = GoOptLimits(), check: () -> Unit = {}
): GoAssembly {
    val target = result.target
    fun verify() {
        check()
        if (sdk != target.sdk || !result.current(check) ||
            !target.same(resolveOptPackage(sdk, target.directory, null, limits, check))) throw GoAssemblyStale()
    }
    verify()
    return GoBuildArtifact.create(target.directory, "", GoHost.current().executableSuffix, checkCanceled = check).use { stage ->
        val text = target.build(stage, "-S", limits, check)
        val listing = parseGoAssembly(text, target.directory, target.sources, limits.line, check = check)
        verify()
        listing
    }
}

internal fun analyzeGoPackage(
    sdk: GoInvocation, directory: Path, selected: String? = null,
    limits: GoOptLimits = GoOptLimits(), check: () -> Unit = {}
): GoOptResult {
    val target = resolveOptPackage(sdk, directory, selected, limits, check)
    return GoBuildArtifact.create(target.directory, "", GoHost.current().executableSuffix, checkCanceled = check).use { stage ->
        val log = stage.directory.resolve("opt")
        val output = target.build(stage, "-m=2 -json=0," + log.toUri().toASCIIString(), limits, check)
        val parser = GoOptReader(target.directory, target.sources, target.packageId, target.os, target.arch,
            target.version, limits, check)
        try {
            parser.read(log, output)
        } catch (e: GoOptFailure) {
            throw GoOptFailure(e.message.orEmpty(), output.take(65536))
        } catch (_: ClassCastException) {
            throw GoOptFailure("Incompatible Go optimization log", output.take(65536))
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw GoOptFailure("Invalid UTF-8 in the optimization log", output.take(65536))
        } catch (_: IllegalStateException) {
            throw GoOptFailure("Incompatible Go optimization log", output.take(65536))
        }
        ensureOpt(optSnapshot(target.inputs.keys, check) == target.inputs, "Build inputs changed. Run again.")
        GoOptResult(target, parser.rows, parser.inline.finish(target.imports), output, parser.hasLog, parser.mapped)
    }
}

// JSON owns escape and leak explanations. Text adds the two decisions absent
// from that stream, so the same flow is never counted once per format.
internal fun goOptRelatedPath(uri: String, windows: Boolean): String? {
    // logopt.uriIfy passes C:/... as URL.Path. Go serializes this as file://C:/...
    val local = if (windows && uri.startsWith("file://") && uri.length >= 10 &&
        uri[7].isLetter() && uri.startsWith(":/", 8)) "file:///" + uri.substring(7) else uri
    return goLocalTargetPath(local, windows)
}

internal class GoOptReader(
    val cwd: Path, val sources: Set<Path>, val pkg: String, val os: String, val arch: String,
    val version: String, val limits: GoOptLimits, val check: () -> Unit
) {
    val rows = mutableListOf<GoEscape>()
    val inline = GoInlineReader()
    var hasLog = false
    var mapped = true
    private var messages = 0
    private var related = 0
    private var remaining = limits.json
    private val seen = hashSetOf<Path>()

    private fun source(raw: String): Path? {
        val path = try { cwd.resolve(raw).normalize() } catch (_: java.nio.file.InvalidPathException) { return null }
        return path.takeIf { it in sources }
    }

    private fun site(file: Path?, obj: JsonObject): GoOptSite {
        val start = obj.getAsJsonObject("range")?.getAsJsonObject("start") ?: throw GoOptFailure("Missing compiler position")
        fun number(key: String) = start.get(key)?.asString?.toIntOrNull()?.takeIf { it >= 0 }
            ?: throw GoOptFailure("Invalid compiler position")
        return GoOptSite(file, number("line"), number("character"))
    }

    private fun message() = ensureOpt(++messages <= limits.messages, "Too many compiler messages")

    private fun diagnostic(file: Path?, obj: JsonObject) {
        message()
        ensureOpt(obj.optString("source") == "go compiler")
        val info = obj.getAsJsonArray("relatedInformation")
        related += info?.size() ?: 0
        ensureOpt(related <= limits.related, "Too many related positions")
        val code = obj.optString("code")
        if (code !in setOf("escape", "leak", "canInlineFunction", "cannotInlineFunction", "cannotInlineCall") &&
            info == null) return
        val steps = info?.map {
            val item = it.asJsonObject
            val location = item.getAsJsonObject("location") ?: throw GoOptFailure("Missing compiler location")
            val path = goOptRelatedPath(location.optString("uri"), GoHost.current() == GoHost.WINDOWS)
            GoOptStep(site(path?.let(::source), location), item.optString("message"))
        }.orEmpty()
        val at = site(file, obj)
        val message = obj.optString("message")
        if (file != null) inline.diagnostic(at, code, message, steps)
        val kind = when (code) {
            "escape" -> GoEscapeKind.ESCAPE
            "leak" -> GoEscapeKind.LEAK
            else -> return
        }
        rows.add(GoEscape(kind, at, message, steps))
    }

    private fun logFile(path: Path) {
        check()
        ensureOpt(path.fileName.toString().endsWith(".json"))
        val bytes = optRead(path, remaining)
        remaining -= bytes.size
        ensureOpt(bytes.lastOrNull() == 10.toByte(), "Incomplete Go optimization log")
        val lines = bytes.decodeToString(throwOnInvalidSequence = true).lineSequence().iterator()
        fun parse(line: String): JsonObject {
            ensureOpt(line.toByteArray().size <= limits.line, "Compiler line too long")
            return optObject(line)
        }
        val header = parse(lines.next())
        ensureOpt(header.get("version")?.toString() == "0" && header.optString("package") == pkg &&
            header.optString("goos") == os && header.optString("goarch") == arch && header.optString("gc_version") == version,
            "Incompatible compiler log header")
        val file = source(header.optString("file"))
        if (file != null) ensureOpt(seen.add(file), "Ambiguous Go optimization log")
        hasLog = true
        for (line in lines) {
            check()
            if (line.isNotEmpty()) diagnostic(file, parse(line))
        }
    }

    fun read(log: Path, text: String) {
        if (Files.exists(log, NOFOLLOW_LINKS)) {
            ensureOpt(Files.isDirectory(log, NOFOLLOW_LINKS))
            Files.newDirectoryStream(log).use { dirs ->
                val dir = dirs.take(2).singleOrNull() ?: throw GoOptFailure("Expected one compiler log directory")
                ensureOpt(Files.isDirectory(dir, NOFOLLOW_LINKS))
                Files.newDirectoryStream(dir).use { files ->
                    var count = 0
                    for (file in files) {
                        ensureOpt(++count <= limits.files, "Too many compiler log files")
                        logFile(file)
                    }
                }
            }
        }
        val pattern = Regex("""^(.+?\.go):([0-9]+):([0-9]+): (.*)$""")
        for (line in text.lineSequence()) {
            check()
            ensureOpt(line.toByteArray().size <= limits.line, "Compiler line too long")
            val (path, l, c, msg) = pattern.matchEntire(line)?.destructured ?: continue
            val file = source(path) ?: continue
            val ln = l.toIntOrNull() ?: throw GoOptFailure("Invalid compiler line number")
            val col = c.toIntOrNull() ?: throw GoOptFailure("Invalid compiler column")
            val site = GoOptSite(file, ln, col)
            val kind = when {
                msg.startsWith("moved to heap: ") -> GoEscapeKind.MOVE
                msg.endsWith(" does not escape") -> GoEscapeKind.LOCAL
                else -> {
                    inline.text(site, msg, ::message)
                    continue
                }
            }
            message()
            rows.add(GoEscape(kind, site, msg, emptyList()))
        }
        // A line directive can redirect a diagnostic into another real file.
        mapped = sources.none { file ->
            check()
            val raw = optRead(file, 4 * MIB).toString(Charsets.UTF_8)
            "/*line " in raw || raw.lineSequence().any { it.startsWith("//line ") }
        }
        rows.sortWith(compareBy({ it.site.file }, { it.site.line }, { it.site.column }, { it.kind }))
    }
}
