package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

internal enum class GoTargetKind(val title: String) {
    PACKAGE("Package"), DIRECTORY("Directory"), FILES("Files");
    override fun toString() = title
}
internal enum class GoTestMode(val title: String) {
    TEST("Test"), BENCHMARK("Benchmark"), FUZZ("Fuzz");
    override fun toString() = title
}
internal enum class GoExecutionKind { BUILD, TEST, TOOL }
internal data class GoRunTarget(val cwd: Path, val arguments: List<String>)

/** A package selected from an observed Go context. Stored only in local Run state. */
internal data class GoPickedPackage(val name: String, val directory: String, val workspace: String) {
    init {
        require(name.isNotBlank() && '\u0000' !in name && goAbsoluteHostPath(directory) != null &&
            (workspace.isEmpty() || goAbsoluteHostPath(workspace) != null)) { "Invalid selected Go package identity" }
    }
    fun matches(actualName: String, actualDirectory: String, actualWorkspace: String): Boolean {
        fun same(a: String, b: String): Boolean = runCatching {
            Files.isSameFile(requireNotNull(goAbsoluteHostPath(a)), requireNotNull(goAbsoluteHostPath(b)))
        }.getOrDefault(false)
        return name == actualName && same(directory, actualDirectory) &&
            if (workspace.isEmpty()) actualWorkspace.isEmpty() || actualWorkspace == "off" else same(workspace, actualWorkspace)
    }
}

/** A missing or ambiguous tool must never implicitly select the first remaining command. */
internal fun goBeforeRunSelection(ids: List<String>, saved: String): Int {
    if (saved.isBlank()) return -1
    val index = ids.indexOf(saved)
    return if (index >= 0 && ids.lastIndexOf(saved) == index) index else -1
}

/** No package identity guessed from a directory name. A cwd is explicit, an observed
 * unique module, or an exact project-root manifest. Go still resolves the target. */
internal fun goRunDirectory(base: Path, explicit: String, members: Collection<Path>): Path {
    if (explicit.isNotBlank()) return base.resolve(explicit).normalize().also {
        require(Files.isDirectory(it)) { "Working directory does not exist" }
    }
    val roots = members.map {
        require(Files.isDirectory(it)) { "Observed Go module is unavailable; refresh or choose a working directory" }
        it.toRealPath()
    }.distinct()
    if (roots.size == 1) return roots.single()
    require(roots.isEmpty() && Files.isRegularFile(base.resolve("go.mod"))) {
        "Choose a working directory: there is no unique Go module context"
    }
    return base
}

/** An absolute native target does not consume the optional relative base. */
internal fun goRunBaseApplies(kind: GoTargetKind, values: List<String>): Boolean =
    kind == GoTargetKind.PACKAGE || values.isEmpty() || values.any { !runCatching { Path.of(it).isAbsolute }.getOrDefault(false) }

internal fun goRunTemplateKey(kind: GoExecutionKind) = "run.template.${kind.name}"
internal fun goRunTemplateOwner(kind: GoExecutionKind) = "template:${kind.name}"

internal fun goResolveRunTarget(kind: GoExecutionKind, base: Path, explicit: String, members: Collection<Path>,
                                targetKind: GoTargetKind, values: List<String>, buildOnly: Boolean, inheritedCwd: Path? = null): GoRunTarget {
    validateGoTargetArguments(kind, values)
    if (kind != GoExecutionKind.TOOL) return goRunTarget(base, explicit, members, targetKind, values, kind == GoExecutionKind.TEST, buildOnly)
    val cwd = if (inheritedCwd != null && explicit.isBlank()) inheritedCwd
        else if (explicit.isBlank() && values.first() in setOf("version", "env", "help", "tool")) base
        else if (explicit.isBlank() && values.first() == "work" && Files.isRegularFile(base.resolve("go.work"))) base
        else goRunDirectory(base, explicit, members)
    return GoRunTarget(cwd, values)
}

internal fun goRunTarget(base: Path, directory: String, members: Collection<Path>, kind: GoTargetKind,
                         values: List<String>, test: Boolean, buildOnly: Boolean): GoRunTarget {
    require(values.isNotEmpty() && values.all { it.isNotBlank() && !it.startsWith('-') && '\u0000' !in it }) {
        "Enter a Go target, not command flags"
    }
    val multiple = test || buildOnly
    return when (kind) {
        GoTargetKind.PACKAGE -> {
            require(multiple || values.size == 1 && values.none { "..." in it || it in setOf("all", "std", "cmd") }) {
                "Run after build needs one package, not a package pattern"
            }
            GoRunTarget(goRunDirectory(base, directory, members), values)
        }
        GoTargetKind.DIRECTORY -> {
            require(values.size == 1) { "Select one directory" }
            val root = if (!goRunBaseApplies(kind, values) || directory.isBlank()) base else goRunDirectory(base, directory, members)
            val cwd = root.resolve(values.single()).normalize()
            require(Files.isDirectory(cwd)) { "Target directory does not exist" }
            GoRunTarget(cwd, listOf(if (test) "./..." else "."))
        }
        GoTargetKind.FILES -> {
            val root = if (!goRunBaseApplies(kind, values)) base
                else goRunDirectory(base, directory, members)
            val files = values.map { root.resolve(it).normalize() }
            require(files.all { Files.isRegularFile(it) && it.fileName.toString().endsWith(".go") && it.fileName.toString().endsWith("_test.go") == test }) {
                if (test) "Select existing Go test files" else "Select existing non-test Go source files"
            }
            val parents = files.map { it.parent.toRealPath() }.distinct()
            require(parents.size == 1 && files.map { it.toRealPath() }.distinct().size == files.size) {
                "Go files must be distinct and in the same directory"
            }
            GoRunTarget(parents.single(), files.map { parents.single().resolve(it.fileName).toString() })
        }
    }
}

/** A preparatory tool inherits a working directory, not the parent's source
 * file existence checks. A missing directory cannot be inherited as cwd. */
internal fun goPreparationDirectory(base: Path, explicit: String, members: Collection<Path>, kind: GoTargetKind, values: List<String>): Path {
    if (kind == GoTargetKind.PACKAGE) return goRunDirectory(base, explicit, members)
    require(values.isNotEmpty()) { "Enter the parent target or specify Working directory for the Go Command" }
    val root = if (!goRunBaseApplies(kind, values) || kind == GoTargetKind.DIRECTORY && explicit.isBlank()) base else goRunDirectory(base, explicit, members)
    val directories = if (kind == GoTargetKind.DIRECTORY) values.map { root.resolve(it).normalize() }
        else values.map { root.resolve(it).normalize().parent }
    val cwd = directories.distinct().singleOrNull()
    require(cwd != null && Files.isDirectory(cwd)) { "Parent target directory is not available yet; specify Working directory for the preparatory Go Command" }
    return cwd.toRealPath()
}

/** Tool accepts explicit options and empty operands after its subcommand.
 * Typed build/test targets do not accept command flags. */
internal fun validateGoTargetArguments(kind: GoExecutionKind, values: List<String>) {
    require(values.isNotEmpty() && values.first().isNotBlank() && !values.first().startsWith('-') && values.none { '\u0000' in it }) {
        "Enter a Go target or subcommand; use Working directory instead of a leading -C"
    }
    if (kind != GoExecutionKind.TOOL) require(values.all { it.isNotBlank() && !it.startsWith('-') }) { "Enter targets, not command flags" }
}

internal fun goFlagName(value: String): String = value.substringBefore('=').removePrefix("--").removePrefix("-")

/** These switches have a typed owner, including when injected by a project layer or GOFLAGS. */
internal fun validateGoRunFlags(kind: GoExecutionKind, flags: List<String>) {
    val reserved = when (kind) {
        GoExecutionKind.BUILD -> setOf("o", "C", "args", "run", "bench", "fuzz", "fuzztime", "c", "exec", "test.run", "test.bench", "test.fuzz", "test.fuzztime")
        GoExecutionKind.TEST -> setOf("o", "C", "run", "bench", "fuzz", "fuzztime", "json", "args", "c", "exec", "test.run", "test.bench", "test.fuzz", "test.fuzztime")
        GoExecutionKind.TOOL -> emptySet()
    }
    require(flags.none { it.startsWith('-') && goFlagName(it) in reserved }) {
        "A Go flag conflicts with an execution-owned option (directory, output or test mode)"
    }
}

/** Explicit per-run flags must not change the resolved project graph. GOFLAGS
 * is still interpreted by Go; explicit project flags retain native precedence. */
internal val goResolutionFlagNames = setOf("mod", "tags", "modfile", "overlay", "compiler", "race", "msan", "asan", "trimpath")
internal fun validateGoRunOverrides(kind: GoExecutionKind, flags: List<String>) {
    validateGoCompileFlags(kind, flags)
    if (kind == GoExecutionKind.TOOL) return
    require(flags.none { goFlagName(it) in goResolutionFlagNames }) { "Set resolution flags in Go Project Structure → Build, not per-run flags" }
}

/** The run-after-build mode owns executable intent; libraries remain build-only. */
internal fun validateGoExecutableBuildMode(flags: List<String>) {
    val mode = flags.lastOrNull { goFlagName(it) == "buildmode" }?.substringAfter('=', "") ?: "default"
    require(mode in setOf("default", "exe", "pie")) { "Go build mode '$mode' is not a runnable program; use build-only" }
}
internal fun goRunnableArtifact(path: Path): Boolean {
    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !Files.isExecutable(path)) return false
    // Default build of a non-main package can produce a Go archive even when
    // the output filename is .exe. Never execute an archive as a program.
    val magic = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(8) }
    return magic.size >= 4 && !magic.contentEquals("!<arch>\n".toByteArray(Charsets.US_ASCII)) &&
        !magic.contentEquals("!<thin>\n".toByteArray(Charsets.US_ASCII))
}

/** After -args the test binary owns its own options, not go build. */
internal fun validateGoTestBinaryArguments(flags: List<String>) {
    val owned = setOf("test.run", "test.bench", "test.fuzz", "test.fuzztime")
    require(flags.none { it.startsWith('-') && goFlagName(it) in owned }) { "Test binary argument conflicts with the selected test mode" }
}

internal fun validateGoCompileFlags(kind: GoExecutionKind, flags: List<String>) {
    require(flags.all { it.startsWith('-') && goFlagName(it).isNotBlank() && goFlagName(it).none(Char::isWhitespace) && '\u0000' !in it }) { "Use Go flags in -name=value form" }
    validateGoRunFlags(kind, flags)
}

internal fun goTestOptions(mode: GoTestMode, pattern: String, includeTests: Boolean, fuzzTime: String): List<String> {
    require('\u0000' !in pattern && '\u0000' !in fuzzTime) { "Invalid test option" }
    return when (mode) {
        GoTestMode.TEST -> if (pattern.isBlank()) emptyList() else listOf("-run=$pattern")
        GoTestMode.BENCHMARK -> {
            require(pattern.isNotBlank()) { "Enter a benchmark pattern" }
            listOf("-bench=$pattern") + if (includeTests) emptyList() else listOf("-run=^$")
        }
        GoTestMode.FUZZ -> {
            require(pattern.isNotBlank()) { "Enter a fuzz target pattern" }
            listOf("-fuzz=$pattern") + if (fuzzTime.isBlank()) emptyList() else listOf("-fuzztime=$fuzzTime")
        }
    }
}

/** Artifact intent is explicit: native build-only output, a fresh file, or
 * Go-named outputs in an existing directory. Staging is always IDE-owned. */
internal enum class GoOutputKind(val title: String) {
    FILE("File"), DIRECTORY("Directory");
    override fun toString() = title
}
internal data class GoCompilePlatform(val os: String, val arch: String, val hostOs: String, val hostArch: String) {
    init { require(listOf(os, arch, hostOs, hostArch).all { it.matches(Regex("[a-z0-9_]+")) }) { "Go returned an invalid target platform" } }
    // Conservative native-launch policy: match the platform of the running Go toolchain.
    val launchCompatible get() = os == hostOs && arch == hostArch
    val executableSuffix get() = if (os == "windows") ".exe" else ""
}
private data class GoOutputDirectoryIdentity(val path: Path, val key: String?, val created: java.nio.file.attribute.FileTime)
private fun goOutputDirectoryIdentity(path: Path): GoOutputDirectoryIdentity {
    val real = path.toRealPath()
    val attributes = Files.readAttributes(real, java.nio.file.attribute.BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    require(attributes.isDirectory) { "Output parent must be an existing directory" }
    val key = attributes.fileKey()?.toString()
    return GoOutputDirectoryIdentity(real, key, if (key == null) attributes.creationTime() else java.nio.file.attribute.FileTime.fromMillis(0))
}
private fun goOutputDestination(path: Path, kind: GoOutputKind): Path = if (kind == GoOutputKind.DIRECTORY) path.toRealPath()
    else goOutputDirectoryIdentity(requireNotNull(path.parent)).path.resolve(path.fileName)

/** Machine-local approval; no filesystem access from XML serialization or EDT. */
internal data class GoOutputApproval(val destination: Path, val consent: String)
internal fun goOutputApproval(path: String, kind: GoOutputKind, checkCanceled: () -> Unit = {}): GoOutputApproval? = runCatching {
    val absolute = requireNotNull(goAbsoluteHostPath(path))
    val destination = goOutputDestination(absolute, kind)
    val parent = goOutputDirectoryIdentity(if (kind == GoOutputKind.DIRECTORY) destination else destination.parent)
    // Some providers (notably Windows) do not expose fileKey. Creation time is
    // a conservative additional identity, not a cross-process compare-and-swap.
    require(parent.key != null || parent.created.toMillis() > 0) { "Output directory identity is unavailable" }
    val entries = goOutputEntries(destination, kind, checkCanceled)
    require(goOutputDestination(absolute, kind) == destination &&
        goOutputDirectoryIdentity(if (kind == GoOutputKind.DIRECTORY) destination else destination.parent) == parent)
    goOutputApproval(destination, kind, parent, entries, checkCanceled)
}.onFailure { if (it is java.util.concurrent.CancellationException) throw it }.getOrNull()
private fun goOutputEntries(destination: Path, kind: GoOutputKind, checkCanceled: () -> Unit = {}): Map<Path, GoOutputStamp> =
    if (kind == GoOutputKind.FILE) goOutputStamp(destination, checkCanceled)?.let { mapOf(destination to it) }.orEmpty()
    else Files.list(destination).use { paths ->
        val entries = paths.peek { checkCanceled() }.limit(16385).toList()
        require(entries.size <= 16384) { "Select a smaller dedicated output directory" }
        entries.mapNotNull { path -> checkCanceled(); goOutputStamp(path, checkCanceled)?.let { path to it } }.toMap()
    }
private fun goOutputApproval(destination: Path, kind: GoOutputKind, parent: GoOutputDirectoryIdentity,
                             entries: Map<Path, GoOutputStamp>, checkCanceled: () -> Unit = {}): GoOutputApproval {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    fun field(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array()); digest.update(bytes)
    }
    field(kind.name); field(destination.toString()); field(parent.key.orEmpty()); field(parent.created.toString())
    for ((path, stamp) in entries.entries.filter { kind == GoOutputKind.FILE || it.value.regular }.sortedBy { it.key.fileName.toString() }) {
        checkCanceled()
        field(path.fileName.toString()); field(stamp.regular.toString()); field(stamp.key.orEmpty())
        field(stamp.size.toString()); field(stamp.modified.toString()); field(stamp.created.toString()); field(stamp.digest.orEmpty())
    }
    checkCanceled()
    return GoOutputApproval(destination, "v3:" + java.util.HexFormat.of().formatHex(digest.digest()))
}
/** One compile-side intent shared by a normal run and the detached hammer. */
internal data class GoBuildIntent(val targetKind: GoTargetKind, val target: String, val directory: String,
                                  val flags: String, val output: String, val outputKind: GoOutputKind, val replaceOutput: Boolean)

private data class GoOutputStamp(val regular: Boolean, val key: String?, val size: Long, val modified: java.nio.file.attribute.FileTime,
                                 val created: java.nio.file.attribute.FileTime, val digest: String?)
private fun goOutputStamp(path: Path, checkCanceled: () -> Unit = {}): GoOutputStamp? = try {
    checkCanceled()
    val a = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    val digest = if (a.isRegularFile) {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { checkCanceled(); val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
        }
        val after = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        require(after.isRegularFile && after.fileKey() == a.fileKey() && after.size() == a.size() &&
            after.lastModifiedTime() == a.lastModifiedTime() && after.creationTime() == a.creationTime()) { "Output changed while reading" }
        java.util.HexFormat.of().formatHex(hash.digest())
    } else null
    GoOutputStamp(a.isRegularFile, a.fileKey()?.toString(), a.size(), a.lastModifiedTime(), a.creationTime(), digest)
} catch (_: java.nio.file.NoSuchFileException) { null }

internal class GoBuildArtifact private constructor(val directory: Path, val file: Path, val output: Path?,
                                                  private val kind: GoOutputKind, private val replace: Boolean,
                                                  private val original: Map<Path, GoOutputStamp>, private val parentIdentity: GoOutputDirectoryIdentity?,
                                                  private val requested: Path?) : AutoCloseable {
    private val stagingIdentity = goOutputDirectoryIdentity(directory)
    private val resultIdentity = if (kind == GoOutputKind.DIRECTORY) goOutputDirectoryIdentity(file) else null
    private fun checkStaging() {
        require((stagingIdentity.key != null || stagingIdentity.created.toMillis() > 0) &&
            (resultIdentity == null || resultIdentity.key != null || resultIdentity.created.toMillis() > 0) &&
            goOutputDirectoryIdentity(directory) == stagingIdentity &&
            (resultIdentity == null || goOutputDirectoryIdentity(file) == resultIdentity)) {
            "Go staging directory changed; output publication refused"
        }
    }
    private fun checkDestination() {
        val destination = output ?: return
        require(goOutputDestination(requireNotNull(requested), kind) == destination &&
            goOutputDirectoryIdentity(if (kind == GoOutputKind.DIRECTORY) destination else destination.parent) == parentIdentity) {
            "Go output destination changed during compilation; confirm the destination again"
        }
    }
    private fun freshFiles(checkCanceled: () -> Unit = {}): List<Path> {
        checkCanceled()
        checkStaging()
        return if (kind == GoOutputKind.FILE) {
            require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) { "Go did not produce a fresh single-file artifact" }
            listOf(file)
        } else Files.list(file).use { stream ->
            stream.peek { checkCanceled() }.limit(16385).sorted().toList().also { files ->
                require(files.size <= 16384) { "Select a smaller dedicated output directory" }
                require(files.all { checkCanceled(); Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }) { "Go output directory contains unexpected entries" }
            }
        }
    }
    var renewedConsent: String? = null
        private set
    fun fresh(): Path = freshFiles().singleOrNull() ?: throw IllegalArgumentException("Expected exactly one fresh Go artifact")
    fun publish(): Path {
        fresh()
        return publishAll().single()
    }
    fun publishAll(checkCanceled: () -> Unit = {}): List<Path> {
        checkCanceled()
        renewedConsent = null
        val files = freshFiles(checkCanceled)
        val destination = output ?: return files
        checkDestination()
        val pairs = files.map { it to if (kind == GoOutputKind.DIRECTORY) destination.resolve(it.fileName) else destination }
        fun checkTarget(target: Path): GoOutputStamp? {
            checkCanceled()
            val actual = if (replace) goOutputStamp(target, checkCanceled) else {
                require(!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) { "Go output already exists" }; null
            }
            val expected = original[target]
            require(if (replace) actual == expected && (actual == null || actual.regular) else actual == null) {
                "Go output exists, is not a regular file, or changed during compilation; no conflicting file was replaced"
            }
            return actual
        }
        pairs.forEach { (_, target) -> checkTarget(target) }
        val published = mutableListOf<Path>()
        val expectedAfter = original.toMutableMap()
        var canRenew = true
        for ((source, target) in pairs) {
            try {
                checkStaging()
                val sourceStamp = if (replace) goOutputStamp(source, checkCanceled) else null
                checkDestination()
                val existing = checkTarget(target)
                // No delete-then-move and no non-atomic fallback for replacing a
                // user file. Unsupported providers fail and retain the old file.
                checkStaging()
                require(Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) && (!replace || sourceStamp?.regular == true)) { "Go staging artifact changed" }
                checkStaging()
                checkCanceled()
                published.add(if (existing == null) Files.move(source, target) else
                    Files.move(source, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING))
                if (sourceStamp != null) {
                    // Some filesystems change metadata during a move. Renew only
                    // when the result can still be attributed to our source.
                    val actual = try { goOutputStamp(target, checkCanceled) }
                    catch (e: java.util.concurrent.CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (actual != null && actual.regular && actual.digest == sourceStamp.digest && actual.size == sourceStamp.size &&
                        (if (sourceStamp.key != null) actual.key == sourceStamp.key else actual.key == null && actual.created == sourceStamp.created)) {
                        expectedAfter[target] = actual
                    } else canRenew = false
                }
            }
            catch (e: Exception) {
                // No deletion/rollback of outputs that another process might now use.
                throw IllegalArgumentException(if (published.isEmpty()) "Cannot publish Go output" else
                    "Go output publication was partial (${published.size} files retained); no executable was launched", e)
            }
        }
        // Only the exact previously approved entries and artifacts we just moved
        // participate in renewal. Never resample unrelated files into a grant.
        if (replace && canRenew) {
            try {
                renewedConsent = goOutputApproval(destination, kind, requireNotNull(parentIdentity), expectedAfter, checkCanceled).consent
            } catch (e: java.util.concurrent.CancellationException) {
                throw IllegalArgumentException("Go output publication stopped (${published.size} files retained); no executable was launched", e)
            }
        }
        return published
    }
    /** A native child of uncertain lifetime may still write staging, but cannot publish. */
    fun abandonStaging() { output?.let { synchronized(outputs) { outputs.remove(it) } } }
    override fun close() {
        try {
            // No symlink following. Only the unique staging directory, never the user output directory.
            if (runCatching { checkStaging() }.isSuccess) Files.walk(directory).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        } finally { output?.let { synchronized(outputs) { outputs.remove(it) } } }
    }
    companion object {
        private val outputs = mutableSetOf<Path>()
        fun create(cwd: Path, explicit: String, suffix: String, kind: GoOutputKind = GoOutputKind.FILE,
                   replace: Boolean = false, consent: String? = null, checkCanceled: () -> Unit = {}): GoBuildArtifact {
            val effectiveKind = if (explicit.isBlank()) GoOutputKind.FILE else kind
            val requested = explicit.takeIf(String::isNotBlank)?.let { cwd.resolve(it).toAbsolutePath() }
            val output = requested?.let { goOutputDestination(it, effectiveKind) }
            val parentIdentity = output?.let { goOutputDirectoryIdentity(if (effectiveKind == GoOutputKind.DIRECTORY) it else it.parent) }
            if (replace) require(requested != null && consent?.startsWith("v3:") == true && parentIdentity != null &&
                (parentIdentity.key != null || parentIdentity.created.toMillis() > 0)) { "Confirm the existing Go output again" }
            if (output != null) synchronized(outputs) {
                require(outputs.none { it.startsWith(output) || output.startsWith(it) }) { "Another Go execution owns an overlapping output path" }
                outputs.add(output)
            }
            var staging: Path? = null
            var createdStagingIdentity: GoOutputDirectoryIdentity? = null
            try {
                val original = if (output != null && replace) goOutputEntries(output, effectiveKind, checkCanceled) else emptyMap()
                if (output != null && effectiveKind == GoOutputKind.FILE) {
                    require(if (replace) original[output]?.regular != false else !Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
                        "Output already exists; choose a fresh file or explicitly allow replacement of a regular file"
                    }
                }
                if (replace) require(goOutputApproval(requireNotNull(output), effectiveKind, requireNotNull(parentIdentity), original, checkCanceled).consent == consent) {
                    "Go output destination or existing files changed; confirm replacement again"
                }
                checkCanceled()
                val directory = if (output == null) Files.createTempDirectory("openide-go-")
                    else Files.createTempDirectory(if (effectiveKind == GoOutputKind.DIRECTORY) output else output.parent, ".openide-go-")
                staging = directory
                createdStagingIdentity = goOutputDirectoryIdentity(directory)
                val file = if (effectiveKind == GoOutputKind.DIRECTORY) Files.createDirectory(directory.resolve("result"))
                    else directory.resolve("program$suffix")
                return GoBuildArtifact(directory, file, output, effectiveKind, replace, original.toMap(), parentIdentity, requested).also { it.checkStaging(); it.checkDestination() }
            } catch (e: Exception) {
                staging?.let { path -> runCatching {
                    if (createdStagingIdentity != null && goOutputDirectoryIdentity(path) == createdStagingIdentity) {
                        Files.deleteIfExists(path.resolve("result")); Files.deleteIfExists(path)
                    }
                } }
                output?.let { synchronized(outputs) { outputs.remove(it) } }
                throw e
            }
        }
    }
}

/** The first native startup event wins. A refusal is terminal even when a
 * late start arrives before the waiting worker next runs. */
internal class GoStartDecision<T : Any> {
    private val ready = java.util.concurrent.CountDownLatch(1)
    private var started: T? = null

    @Synchronized fun finish(value: T?): Boolean {
        if (ready.count == 0L) return false
        started = value
        ready.countDown()
        return true
    }

    fun await(checkCanceled: () -> Unit, closed: () -> Boolean): T? {
        try {
            while (!ready.await(100, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                checkCanceled()
                if (closed()) return null
            }
            checkCanceled()
            return if (closed()) null else started
        } finally {
            // Seal an unanswered request on cancellation, interruption or close.
            finish(null)
        }
    }
}

/** Linearization point for a phase launch; Stop prevents every later reservation. */
internal class GoExecutionGate {
    private var stopped = false
    @Synchronized fun reserve(permit: () -> Boolean = { true }): Boolean = !stopped && permit()
    @Synchronized fun stop() { stopped = true }
    @Synchronized fun isStopped(): Boolean = stopped
}

/** GOFLAGS is Go's whitespace-separated flag list, with optional whole-token
 * single/double quoting and no escapes. It is not shell argv. */
internal fun goEffectiveFlagList(text: String): List<String> {
    val result = mutableListOf<String>()
    val separators = setOf(' ', '\t', '\r', '\n')
    var i = 0
    while (i < text.length) {
        if (text[i] in separators) { i++; continue }
        val quote = text[i].takeIf { it == '\'' || it == '"' }
        val start = if (quote == null) i else ++i
        while (i < text.length && (if (quote == null) text[i] !in separators else text[i] != quote)) i++
        require(quote == null || i < text.length) { "Malformed GOFLAGS quoting" }
        result.add(text.substring(start, i))
        if (quote != null) i++
    }
    require(result.all { it.startsWith('-') && goFlagName(it).isNotBlank() }) { "GOFLAGS must contain flags" }
    return result
}

internal fun goToolMayMutate(arguments: List<String>): Boolean = when (arguments.firstOrNull()) {
    "mod" -> arguments.getOrNull(1) !in setOf("graph", "why", "help")
    "work" -> when (arguments.getOrNull(1)) {
        "help" -> false
        "edit" -> {
            val rest = arguments.drop(2)
            val read = rest.filter { it in setOf("-json", "-print") }
            !(read.size == 1 && rest.filterNot { it in read }.let { tail -> tail.size <= 1 && tail.none { it.startsWith('-') } })
        }
        else -> true
    }
    "env" -> arguments.drop(1).any { it in setOf("-w", "-u") || it.startsWith("-w=") || it.startsWith("-u=") }
    // Ordinary package inspection is not an explicit graph edit. Manifest
    // changes discovered by VFS still invalidate; an explicit -mod=mod can write.
    "list" -> arguments.drop(1).let { rest ->
        rest.any { it == "-mod=mod" || it == "--mod=mod" } ||
            rest.zipWithNext().any { (flag, value) -> flag in setOf("-mod", "--mod") && value == "mod" }
    }
    "get", "generate", "clean", "install", "build", "run", "test", "fix", "fmt", "tool", "vet" -> true
    else -> false
}

internal fun mergeGoRunEnvironment(base: Map<String, String>, overrides: Map<String, String?>,
                                   host: GoHost = GoHost.current()): Map<String, String> {
    validateGoEnvironment(overrides, host)
    val result = base.entries.associateTo(linkedMapOf()) { host.key(it.key) to it.value }
    for ((key, value) in overrides) {
        if (value == null) result.remove(host.key(key)) else result[host.key(key)] = value
    }
    return result
}

internal fun goSinglePackageTarget(values: List<String>): Boolean = values.size == 1 &&
    values.none { "..." in it || it in setOf("all", "std", "cmd") }

/** Typed options have one owner. Leave raw arguments intact, but reject a
 * second spelling of a typed option even in GOFLAGS or the test-binary argv. */
internal fun goTestTuning(count: String, timeout: String): List<String> = buildList {
    if (count.isNotBlank()) {
        require(count.matches(Regex("[0-9]+")) && count.toIntOrNull()?.let { it > 0 } == true) { "Test count must be a positive integer" }
        add("-count=${count.toInt()}")
    }
    if (timeout.isNotBlank()) {
        require(goTestDurationValid(timeout)) { "Test timeout must be a nonnegative Go duration (e.g. 30s, 2m, 1h30m or 0)" }
        add("-timeout=$timeout")
    }
}

private fun goTestDurationValid(value: String): Boolean {
    if (value == "0") return true
    if (value.length > 128) return false
    val component = Regex("([0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(ns|us|µs|μs|ms|s|m|h)")
    val units = mapOf("ns" to 1L, "us" to 1000L, "µs" to 1000L, "μs" to 1000L, "ms" to 1000000L,
        "s" to 1000000000L, "m" to 60000000000L, "h" to 3600000000000L)
    var cursor = 0
    var total = java.math.BigDecimal.ZERO
    for (part in component.findAll(value)) {
        if (part.range.first != cursor) return false
        cursor = part.range.last + 1
        total += part.groupValues[1].toBigDecimal() * requireNotNull(units[part.groupValues[2]]).toBigDecimal()
    }
    return cursor == value.length && cursor != 0 && total <= Long.MAX_VALUE.toBigDecimal()
}

internal fun validateGoTestTuning(tuning: List<String>, raw: List<String>) {
    val owned = tuning.map { goFlagName(it) }.toSet()
    require(raw.none { it.startsWith('-') && goFlagName(it).removePrefix("test.") in owned }) {
        "Count or timeout is set twice; use either the typed test option or the raw/GOFLAGS option"
    }
}
