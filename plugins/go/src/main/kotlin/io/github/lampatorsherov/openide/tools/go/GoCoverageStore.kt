package io.github.lampatorsherov.openide.tools.go

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One owned file per native suite. Never store source text, environment or run arguments.
 * The original Go bytes are independent of current source availability and display filters. */
internal class GoCoverageStore(private val root: Path) {
    private val id = Regex("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.gocover")
    private val limit = 128 * 1024 * 1024

    private fun checked(path: Path): Path {
        require(path.parent == root && id.matches(path.fileName.toString()) &&
            Files.isDirectory(root, NOFOLLOW_LINKS) && Files.isRegularFile(path, NOFOLLOW_LINKS))
        return path
    }

    fun delete(path: Path) = Files.delete(checked(path))

    fun save(result: GoCoverageResult): Path {
        require(result.parts.size in 1..256 && result.expected >= result.parts.size)
        require(result.parts.sumOf { it.bytes.size.toLong() } <= limit)
        Files.createDirectories(root)
        require(Files.isDirectory(root, NOFOLLOW_LINKS))
        val path = root.resolve("${UUID.randomUUID()}.gocover")
        val stream = Files.newOutputStream(path, CREATE_NEW)
        try {
            ZipOutputStream(stream.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("sources"))
                val data = DataOutputStream(zip)
                data.writeBoolean(result.imported)
                data.writeInt(result.expected)
                data.writeInt(result.parts.size)
                for (part in result.parts) {
                    data.writeUTF(goCoverageFingerprint(part.bytes))
                    data.writeUTF(part.cwd.toString())
                    data.writeBoolean(part.report.complete)
                    require(part.report.files.size <= 50000)
                    data.writeInt(part.report.files.size)
                    for ((file, model) in part.report.files) {
                        data.writeUTF(file.toString())
                        data.writeUTF(model.source.importPath)
                        data.writeUTF(model.source.module.toString())
                        data.writeUTF(model.source.workspace?.toString().orEmpty())
                        data.writeUTF(if (model.revision == GoCoverageRevision.STALE) "stale" else model.fingerprint)
                        data.writeBoolean(model.revision == GoCoverageRevision.UNVERIFIED)
                    }
                    require(data.size() <= 32 * 1024 * 1024)
                }
                result.parts.forEachIndexed { index, part ->
                    zip.putNextEntry(ZipEntry("$index.out"))
                    zip.write(part.bytes)
                }
            }
            return path
        } catch (failure: Throwable) {
            Files.deleteIfExists(path)
            throw failure
        }
    }

    private fun entry(zip: ZipInputStream, name: String, max: Int): ByteArray {
        require(zip.nextEntry?.name == name)
        return zip.readNBytes(max + 1).also { require(it.size <= max) }
    }

    /** Source reads are gated by the caller's project index, never authorized by the archive. */
    fun load(path: Path, read: (Path) -> ByteArray?): GoCoverageResult =
        ZipInputStream(Files.newInputStream(checked(path), NOFOLLOW_LINKS).buffered()).use { zip ->
            val data = DataInputStream(entry(zip, "sources", 32 * 1024 * 1024).inputStream())
            val imported = data.readBoolean()
            val expected = data.readInt()
            val count = data.readInt()
            require(count in 1..256 && expected >= count)
            var remaining = limit
            val parts = List(count) { index ->
                val digest = data.readUTF()
                val cwd = Path.of(data.readUTF())
                val complete = data.readBoolean()
                val hashes = linkedMapOf<Path, String>()
                val unknown = mutableSetOf<Path>()
                val size = data.readInt()
                require(size in 0..50000)
                val sources = List(size) {
                    val file = Path.of(data.readUTF())
                    require(file.isAbsolute && file.normalize() == file && file.fileName.toString().endsWith(".go"))
                    val source = GoCoverageSource(file, data.readUTF(), Path.of(data.readUTF()), goAbsoluteHostPath(data.readUTF()))
                    hashes[file] = data.readUTF()
                    if (data.readBoolean() || imported) unknown.add(file)
                    source
                }
                val bytes = entry(zip, "$index.out", minOf(remaining, 64 * 1024 * 1024))
                require(goCoverageFingerprint(bytes) == digest)
                remaining -= bytes.size
                val profile = GoCoverageProfile.parse(bytes.decodeToString(throwOnInvalidSequence = true))
                val report = GoCoverageReport.bind(profile, GoCoverageSources(sources), cwd, hashes, complete, unknown, read)
                GoCoveragePart(profile, report, bytes, cwd)
            }
            require(data.read() == -1 && zip.nextEntry == null)
            GoCoverageResult(parts, expected, imported)
        }
}

internal fun GoCoverageReport.export(): String = buildString {
    require(complete && unresolved.isEmpty() && files.isNotEmpty())
    appendLine("mode: ${mode.name.lowercase()}")
    for ((path, file) in files.toSortedMap()) {
        require(file.revision == GoCoverageRevision.VERIFIED && path.isAbsolute && path.toString().none { it == '\n' || it == '\r' })
        for ((range, hits) in file.blocks) {
            appendLine("$path:${range.start.line}.${range.start.column},${range.end.line}.${range.end.column} ${hits.statements} ${hits.count}")
        }
    }
}

internal data class GoCoverageDelta(val points: Double, val missed: List<Pair<Path, GoCoverageRange>>)

internal fun GoCoverageReport.compareToRun(newer: GoCoverageReport): GoCoverageDelta {
    require(files.keys == newer.files.keys && files.isNotEmpty())
    validateCompatible(newer) // comparison must not add hit counters
    val change = requireNotNull(newer.statistics.percent) - requireNotNull(statistics.percent)
    return GoCoverageDelta(change, buildList {
        for ((path, file) in files.toSortedMap()) {
            val current = newer.files.getValue(path).blocks
            for ((range, hits) in file.blocks) {
                if (hits.count > 0 && current.getValue(range).count == 0L) add(path to range)
            }
        }
    })
}
