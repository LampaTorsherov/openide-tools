package io.github.lampatorsherov.openide.tools.go

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.security.MessageDigest
import java.util.UUID

internal data class GoProfileEntry(val id: UUID, val title: String, val saved: Long, val size: Long)

/** A single bounded archive per capture. The UUID is the only input to path resolution.
 * No external filename, command line or environment is used for reopening or removal. */
internal class GoProfileStore(private val root: Path) {
    companion object {
        private val publication = Any()
        private const val LIMIT = 32 * 1024 * 1024
        private const val SUFFIX = ".gopprof"
        private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    }

    private fun path(id: UUID) = root.resolve("$id$SUFFIX")
    private fun checked(id: UUID): Path {
        val file = path(id)
        require(Files.isDirectory(root, NOFOLLOW_LINKS) && Files.isRegularFile(file, NOFOLLOW_LINKS))
        return file
    }

    private fun DataInputStream.header(id: UUID): GoProfileEntry {
        val saved = readLong()
        val title = readUTF()
        val size = readInt()
        require(title.length <= 120 && size in 1..LIMIT)
        return GoProfileEntry(id, title, saved, size.toLong())
    }

    fun list(): List<GoProfileEntry> = synchronized(publication) {
        if (Files.notExists(root, NOFOLLOW_LINKS)) return@synchronized emptyList()
        require(Files.isDirectory(root, NOFOLLOW_LINKS))
        val entries = mutableListOf<GoProfileEntry>()
        Files.newDirectoryStream(root, "*$SUFFIX").use { files ->
            for (file in files) {
                val id = runCatching { UUID.fromString(file.fileName.toString().removeSuffix(SUFFIX)) }.getOrNull() ?: continue
                if (path(id) != file || !Files.isRegularFile(file, NOFOLLOW_LINKS)) continue
                val entry = try {
                    DataInputStream(Files.newInputStream(file, NOFOLLOW_LINKS).buffered()).use { it.header(id) }
                } catch (_: java.io.IOException) { null } catch (_: IllegalArgumentException) { null }
                entries.add(entry ?: GoProfileEntry(id, "[Unreadable profile]", 0, Files.size(file)))
                require(entries.size <= 1024)
            }
        }
        entries.sortedByDescending { it.saved }
    }

    fun save(title: String, profile: GoPprof, check: () -> Unit = {}): GoProfileEntry {
        check()
        val bytes = profile.bytes
        require(bytes.size in 1..LIMIT)
        val entry = GoProfileEntry(UUID.randomUUID(), title.replace('<', '‹').take(120), System.currentTimeMillis(), bytes.size.toLong())
        Files.createDirectories(root)
        require(Files.isDirectory(root, NOFOLLOW_LINKS))
        val temp = Files.createTempFile(root, "capture-", ".tmp")
        try {
            DataOutputStream(Files.newOutputStream(temp, NOFOLLOW_LINKS).buffered()).use {
                it.writeLong(entry.saved)
                it.writeUTF(entry.title)
                it.writeInt(bytes.size)
                it.write(digest(bytes))
                for (offset in bytes.indices step 65536) {
                    check()
                    it.write(bytes, offset, minOf(65536, bytes.size - offset))
                }
            }
            synchronized(publication) {
                val entries = list()
                require(entries.size < 32 && entries.sumOf { it.size } + entry.size <= 128L * 1024 * 1024)
                check()
                Files.move(temp, path(entry.id))
            }
            return entry
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun read(id: UUID, check: () -> Unit = {}): GoPprof {
        check()
        val file = checked(id)
        require(Files.size(file) in 1..(LIMIT + 512).toLong())
        val bytes = DataInputStream(Files.newInputStream(file, NOFOLLOW_LINKS).buffered()).use { input ->
            val entry = input.header(id)
            val hash = ByteArray(32).also { input.readFully(it) }
            val data = ByteArray(entry.size.toInt())
            for (offset in data.indices step 65536) {
                check()
                input.readFully(data, offset, minOf(65536, data.size - offset))
            }
            require(input.read() == -1 && hash.contentEquals(digest(data)))
            data
        }
        return GoPprof.parse(bytes, check)
    }

    fun delete(id: UUID) = synchronized(publication) { Files.delete(checked(id)) }
}

internal fun exportGoProfile(target: Path, profile: GoPprof) {
    val stream = Files.newOutputStream(target, CREATE_NEW)
    try { stream.use { it.write(profile.bytes) } }
    catch (failure: Throwable) {
        Files.deleteIfExists(target)
        throw failure
    }
}

internal data class GoProfilePair(val name: String, val unit: String, val before: Int, val after: Int) {
    override fun toString() = "$name · $unit".replace('<', '‹')
}

internal fun compatibleGoMetrics(before: GoPprof, after: GoPprof): List<GoProfilePair> {
    fun indexes(profile: GoPprof, metric: GoProfileMetric) = profile.metrics.indices.filter {
        profile.metrics[it].name == metric.name && profile.metrics[it].unit == metric.unit
    }
    return after.metrics.mapIndexedNotNull { i, metric ->
        val old = indexes(before, metric).singleOrNull() ?: return@mapIndexedNotNull null
        if (indexes(after, metric).size != 1) null else GoProfilePair(metric.name, metric.unit, old, i)
    }
}

internal data class GoProfileDelta(val name: String, val oldFlat: Long, val newFlat: Long, val oldCum: Long, val newCum: Long) {
    val flat = Math.subtractExact(newFlat, oldFlat)
    val cumulative = Math.subtractExact(newCum, oldCum)
}

internal fun compareGoProfiles(before: GoPprof, after: GoPprof, metric: GoProfilePair,
                              check: () -> Unit = {}): List<GoProfileDelta> {
    require(metric in compatibleGoMetrics(before, after))
    fun costs(profile: GoPprof, index: Int, side: String): Map<String, GoProfileCost> {
        val rows = GoProfileAnalysis.build(profile, index, check).hot
        return rows.associateBy {
            // Profile-local location IDs and anonymous function IDs cannot identify another binary.
            if (it.name.startsWith("[location ") || it.name.startsWith("[function ")) "$side · ${it.name}" else it.name
        }
    }
    val old = costs(before, metric.before, "Baseline")
    val new = costs(after, metric.after, "Current")
    val rows = (old.keys + new.keys).mapIndexed { i, name ->
        if (i % 512 == 0) check()
        val a = old[name]
        val b = new[name]
        GoProfileDelta(name, a?.flat ?: 0L, b?.flat ?: 0L, a?.cumulative ?: 0L, b?.cumulative ?: 0L)
    }
    check()
    return rows.sortedWith(compareByDescending<GoProfileDelta> { kotlin.math.abs(it.flat.toDouble()) }
        .thenByDescending { kotlin.math.abs(it.cumulative.toDouble()) }.thenBy { it.name })
}
