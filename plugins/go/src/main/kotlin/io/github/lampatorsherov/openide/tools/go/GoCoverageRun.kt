package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.Locale

/** All flag sources have been tokenized already, with GOFLAGS first. Never echo their values. */
internal data class GoCoverageOptions(val mode: GoCoverageMode, val packages: List<String>) {
    /** Some toolchains skip counter registration if main is missing from -coverpkg. */
    fun buildScope(flags: List<String>, main: String, selected: List<String>): GoCoverageBuildScope {
        require(selected.isNotEmpty()) { "No packages matched -coverpkg" }
        if (main in selected) return GoCoverageBuildScope(flags, emptyList())
        val expanded = "-coverpkg=" + (packages + main).joinToString(",")
        return GoCoverageBuildScope(flags.filterNot { goFlagName(it) == "coverpkg" } + expanded, selected)
    }

    companion object {
        fun resolve(test: Boolean, version: String, flags: List<String>, arguments: List<String>,
                    policy: GoCoveragePolicy = GoCoveragePolicy()): GoCoverageOptions {
            if (!test) {
                val match = Regex("""(?:^|\s)go(\d+)\.(\d+)""").find(version)
                require(match != null && (match.groupValues[1].toInt() > 1 ||
                    match.groupValues[1] == "1" && match.groupValues[2].toInt() >= 20)) {
                    "Go Build with Coverage requires Go 1.20 or newer"
                }
            }
            val owned = setOf("cover", "covermode", "coverprofile", "gocoverdir", "outputdir")
            require(flags.none { goFlagName(it).removePrefix("test.") in owned } &&
                (!test || arguments.none { it.startsWith('-') && goFlagName(it).removePrefix("test.") in owned + "coverpkg" })) {
                "Run with Coverage owns coverage mode, data directory and profile. Check Go flags, GOFLAGS and test arguments."
            }
            require(flags.none { goFlagName(it) in setOf("test.coverpkg", "overlay", "n") }) {
                "Coverage needs real source files and normal execution. Remove -overlay, -n or -test.coverpkg."
            }
            val selection = flags.filter { goFlagName(it) == "coverpkg" }
            val patterns = selection.singleOrNull()?.substringAfter('=', "")?.split(',').orEmpty()
            require(selection.size <= 1 && patterns.all { it.isNotBlank() && !it.startsWith('-') && !it.startsWith('@') }) {
                "Specify one -coverpkg=pattern,... in Go flags or GOFLAGS"
            }
            val race = flags.lastOrNull { goFlagName(it) == "race" }?.substringAfter('=', "true")
            val mode = when (race) {
                null, "0", "false", "False", "FALSE", "f", "F" -> GoCoverageMode.SET
                "1", "true", "True", "TRUE", "t", "T" -> GoCoverageMode.ATOMIC
                else -> throw IllegalArgumentException("Invalid -race value for Coverage")
            }
            require(policy.scope == GoCoverageScope.TESTED || selection.isEmpty()) {
                "Choose a coverage scope or supply -coverpkg in flags, not both"
            }
            require(mode != GoCoverageMode.ATOMIC || policy.mode == null || policy.mode == GoCoverageMode.ATOMIC) {
                "Use Auto or Atomic coverage with -race"
            }
            return GoCoverageOptions(policy.mode ?: mode, patterns)
        }
    }
}

internal data class GoCoverageBuildScope(val flags: List<String>, val filter: List<String>)

/** Keep package selection with Go, including relative patterns, build tags and active workspace. */
internal fun goCoverageListFlags(test: Boolean, dependencies: Boolean): List<String> = buildList {
    if (!test || dependencies) add("-deps")
    if (test && dependencies) add("-test")
    add("-json=ImportPath,Dir,Module,ForTest,DepOnly,Match,GoFiles,CgoFiles,TestGoFiles,XTestGoFiles")
}

internal fun JsonObject.goNames(field: String): List<String> =
    getAsJsonArray(field)?.map { it.asString }.orEmpty()

internal fun JsonObject.goDirectTarget(): Boolean =
    get("DepOnly")?.asBoolean != true && !has("ForTest") && goNames("Match").isNotEmpty()

/** Named-file mode keeps all active production files and only the requested tests. */
internal fun goTestFileTargets(listed: JsonObject, files: List<Path>): List<String> {
    val directory = Path.of(listed.get("Dir").asString).toRealPath()
    val tests = (listed.goNames("TestGoFiles") + listed.goNames("XTestGoFiles")).map { directory.resolve(it) }.toSet()
    require(files.isNotEmpty() && files.distinct().size == files.size && files.all { it in tests }) {
        "Selected Go test files must belong to one active package. Check build tags and file names."
    }
    val production = listed.goNames("GoFiles") + listed.goNames("CgoFiles")
    return production.map { directory.resolve(it).toString() } + files.map { it.toString() }
}

/** A directory above several modules cannot be passed blindly to go test ./... . */
internal fun goCoverageDirectories(root: Path, members: Collection<Path>): List<Path> {
    require(root.parent != null) { "Choose a Go directory below the filesystem root" }
    val modules = members.filter { it.startsWith(root) }.distinct().sorted()
    val targets = if (modules.isEmpty() || members.any { root.startsWith(it) } || Files.isRegularFile(root.resolve("go.mod")))
        (listOf(root) + modules).distinct() else modules
    require(targets.size <= 64) { "Select at most 64 modules for Coverage" }
    return targets
}

/** Use the actual execution's go list graph, never a basename search or an import supplied by the profile. */
internal class GoCoverageInputs private constructor(
    private val sources: GoCoverageSources,
    private val fingerprints: Map<Path, String>,
    private val cwd: Path,
) {
    companion object {
        private const val MAX_FILE = 16 * 1024 * 1024
        private fun source(path: Path): ByteArray? {
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
            return Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(MAX_FILE + 1) }.takeIf { it.size <= MAX_FILE }
        }

        fun capture(packages: List<JsonObject>, cwd: Path, work: String, includeDependencies: Boolean,
                    checkCanceled: () -> Unit): GoCoverageInputs {
            val workspace = goAbsoluteHostPath(work)
            val index = linkedSetOf<GoCoverageSource>()
            val hashes = linkedMapOf<Path, String>()
            var bytes = 0L
            for (pkg in packages) {
                checkCanceled()
                if (pkg.has("ForTest")) continue
                val module = pkg.getAsJsonObject("Module")
                if (!includeDependencies && !pkg.goDirectTarget() && module?.get("Main")?.asBoolean != true) continue
                val directory = goAbsoluteHostPath(pkg.get("Dir")?.asString) ?: continue
                val root = goAbsoluteHostPath(module?.get("Dir")?.asString) ?: directory
                val name = pkg.get("ImportPath")?.asString ?: continue
                for (file in pkg.goNames("GoFiles") + pkg.goNames("CgoFiles")) {
                    if ('/' in file || '\\' in file || !file.endsWith(".go") || file.endsWith("_test.go")) continue
                    checkCanceled()
                    val path = directory.resolve(file)
                    index.add(GoCoverageSource(path, name, root, workspace))
                    if (path in hashes) continue
                    val content = source(path) ?: continue
                    bytes += content.size
                    require(bytes <= 256L * 1024 * 1024 && hashes.size < 50000) { "Select a smaller Go coverage scope" }
                    hashes[path] = goCoverageFingerprint(content)
                }
            }
            return GoCoverageInputs(GoCoverageSources(index), hashes, cwd)
        }
    }

    fun collect(collection: GoCoverageCollection, mode: GoCoverageMode, complete: Boolean,
                checkCanceled: () -> Unit): GoCoveragePart {
        checkCanceled()
        require(Files.isRegularFile(collection.profile, NOFOLLOW_LINKS))
        val bytes = GoCoverageProfile.bytes(collection.profile, checkCanceled)
        val profile = GoCoverageProfile.parse(bytes.decodeToString(throwOnInvalidSequence = true), checkCanceled)
        require(profile.mode == mode)
        val report = GoCoverageReport.bind(profile, sources, cwd, fingerprints, complete) {
            checkCanceled()
            source(it)
        }
        return GoCoveragePart(profile, report, bytes, cwd)
    }
}

internal data class GoCoveragePart(val profile: GoCoverageProfile, val report: GoCoverageReport, val bytes: ByteArray, val cwd: Path)

/** Immutable result scoped to a single process handler. Never reuse a previous run on an empty result. */
internal class GoCoverageResult(val parts: List<GoCoveragePart>, val expected: Int, val imported: Boolean = false) {
    val merged: GoCoverageReport? = if (imported || parts.size != expected || parts.isEmpty() ||
        parts.any { !it.report.complete || it.report.unresolved.isNotEmpty() ||
            it.report.files.values.any { file -> file.revision != GoCoverageRevision.VERIFIED } }) null
    else try {
        parts.map { it.report }.reduce(GoCoverageReport::merge)
    } catch (_: IllegalArgumentException) { null } catch (_: ArithmeticException) { null }

    fun summary(): String {
        fun describe(stats: GoCoverageStats) = stats.percent?.let {
            String.format(Locale.ROOT, "%d/%d statements (%.1f%%)", stats.covered, stats.total, it)
        } ?: "no measured statements"
        if (parts.isEmpty()) return "Go Coverage: no fresh profile."
        if (merged != null) return "Go Coverage: ${describe(merged.statistics)}."
        val details = parts.mapIndexed { i, part ->
            val report = part.report
            val uncertain = report.files.values.count { it.revision != GoCoverageRevision.VERIFIED }
            "Profile ${i + 1}: ${describe(part.profile.statistics)}, ${report.unresolved.size} unresolved, $uncertain changed or unverified."
        }
        return "Go Coverage: ${parts.size}/$expected profiles. Incomplete or incompatible data kept separate.\n" + details.joinToString("\n")
    }
}
