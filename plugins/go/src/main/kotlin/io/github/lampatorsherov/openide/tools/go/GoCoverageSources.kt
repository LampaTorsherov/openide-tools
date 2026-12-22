package io.github.lampatorsherov.openide.tools.go

import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

internal data class GoCoverageSource(
    val file: Path,
    val importPath: String,
    val module: Path,
    val workspace: Path?,
)

/** Index only files reported by go list with the selected build flags. Never open a path from a report. */
internal class GoCoverageSources {
    private val byImport = mutableMapOf<String, MutableSet<GoCoverageSource>>()
    private val byFile = mutableMapOf<Path, MutableSet<GoCoverageSource>>()

    private fun add(source: GoCoverageSource) {
        byImport.getOrPut("${source.importPath}/${source.file.fileName}") { linkedSetOf() }.add(source)
        byFile.getOrPut(source.file) { linkedSetOf() }.add(source)
    }

    constructor(sources: Collection<GoCoverageSource>) { sources.forEach(::add) }

    constructor(snapshot: GoProjectSnapshot) {
        for (context in snapshot.currentContexts) {
            fun add(pkg: String, directory: Path, module: Path, names: Set<String>) {
                for (name in names) {
                    if (!name.endsWith(".go") || name.endsWith("_test.go") || '/' in name || '\\' in name) continue
                    this.add(GoCoverageSource(directory.resolve(name), pkg, module, context.workspace))
                }
            }
            for ((pkg, dir) in context.mainPackages) {
                val module = context.members.filter { dir.startsWith(it) }.maxByOrNull { it.nameCount } ?: continue
                add(pkg, dir, module, context.mainSourceFiles[dir].orEmpty())
            }
            for (dep in context.dependencies) {
                val module = dep.root ?: continue
                for ((pkg, dir) in dep.packageDirectories) {
                    add(pkg, dir, module, context.dependencySourceFiles[dir].orEmpty())
                }
            }
        }
    }

    fun resolve(raw: String, directory: Path? = null): GoCoverageSource? {
        val key = if (GoHost.current() == GoHost.WINDOWS) raw.replace('\\', '/') else raw
        val path = try { Path.of(key) } catch (_: InvalidPathException) { return null }
        // Like cmd/cover, only absolute and explicitly relative names are filesystem paths.
        // An unknown import must not accidentally pick up a file beneath the working directory.
        val file = when {
            path.isAbsolute -> path
            key.startsWith("./") || key.startsWith("../") ->
                directory?.takeIf { it.isAbsolute }?.resolve(path) ?: return null
            else -> return byImport[key]?.singleOrNull()
        }
        return byFile[file.normalize()]?.singleOrNull()
    }
}

internal fun goCoverageFingerprint(bytes: ByteArray): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

/** One pass over strict UTF-8. IDE document offsets count UTF-16 code units after EOL normalization. */
internal fun goCoverageOffsets(bytes: ByteArray, positions: Collection<GoCoveragePosition>): Map<GoCoveragePosition, Int> {
    val text = bytes.decodeToString(throwOnInvalidSequence = true)
    var offset = 0
    var line = 1
    var column = 1
    var removed = 0
    return positions.toSortedSet().associateWith { target ->
        while (line < target.line || (line == target.line && column < target.column)) {
            require(offset < text.length) { "Go coverage position outside source" }
            val cp = text.codePointAt(offset)
            offset += Character.charCount(cp)
            if (cp == 10) {
                line++
                column = 1
            } else if (cp == 13 && text.getOrNull(offset) == '\n') {
                offset++
                removed++
                line++
                column = 1
            } else {
                column += when {
                    cp <= 0x7f -> 1
                    cp <= 0x7ff -> 2
                    cp <= 0xffff -> 3
                    else -> 4
                }
            }
        }
        require(line == target.line && column == target.column) { "Invalid Go coverage byte column" }
        offset - removed
    }
}

internal enum class GoCoverageRevision { VERIFIED, UNVERIFIED, STALE }

internal data class GoCoverageFile(
    val source: GoCoverageSource,
    val blocks: GoCoverageBlocks,
    val fingerprint: String,
    val revision: GoCoverageRevision,
    val offsets: Map<GoCoveragePosition, Int>,
)

/** Keep unresolved names and stale files visible to callers, outside current-source totals. */
internal class GoCoverageReport private constructor(
    val mode: GoCoverageMode,
    val files: Map<Path, GoCoverageFile>,
    val unresolved: Set<String>,
    val complete: Boolean,
) {
    val statistics get() = files.values.filter { it.revision != GoCoverageRevision.STALE }
        .fold(GoCoverageStats.EMPTY) { sum, file -> sum + file.blocks.statistics() }

    /** Group by file, directory, package, module or workspace using the same weighted totals. */
    fun <K> groupBy(key: (GoCoverageSource) -> K): Map<K, GoCoverageStats> =
        files.values.asSequence().filter { it.revision != GoCoverageRevision.STALE }
            .groupingBy { key(it.source) }.fold(GoCoverageStats.EMPTY) { sum, file -> sum + file.blocks.statistics() }

    fun validateCompatible(other: GoCoverageReport) {
        require(mode == other.mode) { "Different Go coverage modes" }
        require(complete && other.complete && unresolved.isEmpty() && other.unresolved.isEmpty())
        require((files.values.asSequence() + other.files.values).all { it.revision == GoCoverageRevision.VERIFIED }) {
            "Only verified Go coverage sources can be combined or compared"
        }
        for ((path, file) in other.files) {
            val previous = files[path] ?: continue
            require(previous.source == file.source && previous.fingerprint == file.fingerprint) { "Different Go coverage sources" }
            require(previous.blocks.keys == file.blocks.keys) { "Different Go coverage block ranges" }
            require(previous.blocks.all { (range, hits) -> hits.statements == file.blocks.getValue(range).statements }) {
                "Different statement counts for the same Go block"
            }
        }
    }

    fun merge(other: GoCoverageReport): GoCoverageReport {
        validateCompatible(other)
        val result = files.toMutableMap()
        for ((path, file) in other.files) {
            val previous = result[path]
            result[path] = if (previous == null) file else previous.copy(blocks = previous.blocks.mapValues { (range, hits) ->
                hits.combine(file.blocks.getValue(range), mode)
            })
        }
        return GoCoverageReport(mode, result, emptySet(), true)
    }

    companion object {
        /** expected contains pre-run fingerprints. An import without provenance stays unverified. */
        fun bind(
            profile: GoCoverageProfile,
            sources: GoCoverageSources,
            directory: Path?,
            expected: Map<Path, String>,
            complete: Boolean,
            unknown: Set<Path> = emptySet(),
            readSource: (Path) -> ByteArray?,
        ): GoCoverageReport {
            val files = linkedMapOf<Path, GoCoverageFile>()
            val unresolved = linkedSetOf<String>()
            for ((raw, blocks) in profile.files) {
                val source = sources.resolve(raw, directory)
                val bytes = source?.let { readSource(it.file) }
                if (source == null || bytes == null) {
                    unresolved.add(raw)
                    continue
                }
                require(source.file !in files) { "Duplicate Go coverage file identity" }
                val fingerprint = goCoverageFingerprint(bytes)
                val revision = when (expected[source.file]) {
                    null -> GoCoverageRevision.UNVERIFIED
                    fingerprint -> if (source.file in unknown) GoCoverageRevision.UNVERIFIED else GoCoverageRevision.VERIFIED
                    else -> GoCoverageRevision.STALE
                }
                val offsets = if (revision == GoCoverageRevision.STALE) emptyMap()
                    else goCoverageOffsets(bytes, blocks.keys.flatMap { listOf(it.start, it.end) })
                files[source.file] = GoCoverageFile(source, blocks, fingerprint, revision, offsets)
            }
            return GoCoverageReport(profile.mode, files, unresolved, complete)
        }
    }
}
