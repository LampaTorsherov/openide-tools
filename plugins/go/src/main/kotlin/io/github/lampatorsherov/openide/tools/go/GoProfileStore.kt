package io.github.lampatorsherov.openide.tools.go

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.security.MessageDigest
import java.util.UUID

internal data class GoProfileEntry(val id: UUID, val title: String, val saved: Long, val size: Long,
                                 val origin: GoTraceOrigin? = null)

/** A single bounded archive per capture. The UUID is the only input to path resolution.
 * No external filename, command line or environment is used for reopening or removal. */
internal sealed class GoRecordingStore(private val root: Path, private val suffix: String, private val limit: Int) {
    companion object {
        private val publication = Any()
        // A zero length introduces a trace origin, since an empty pprof is never valid.
        // Ordinary pprof archives keep their original payload and digest.
        private fun digest(entry: GoProfileEntry, bytes: ByteArray) = MessageDigest.getInstance("SHA-256").run {
            entry.origin?.let {
                update(it.id.toString().toByteArray())
                update(it.kind.flag.toByteArray())
                update(it.recordedMillis.toString().toByteArray())
            }
            digest(bytes)
        }
    }

    private fun path(id: UUID) = root.resolve("$id$suffix")
    private fun checked(id: UUID): Path {
        val file = path(id)
        require(Files.isDirectory(root, NOFOLLOW_LINKS) && Files.isRegularFile(file, NOFOLLOW_LINKS))
        return file
    }

    private fun DataInputStream.header(id: UUID): GoProfileEntry {
        val saved = readLong()
        val title = readUTF()
        val length = readInt()
        val origin = if (length != 0) null else {
            require(this@GoRecordingStore is GoProfileStore)
            GoTraceOrigin(UUID(readLong(), readLong()), GoTraceProfile.valueOf(readUTF()), readLong())
        }
        val size = if (origin != null) readInt() else length
        require(title.length <= 120 && size in 1..limit)
        return GoProfileEntry(id, title, saved, size.toLong(), origin)
    }

    fun list(): List<GoProfileEntry> = synchronized(publication) {
        if (Files.notExists(root, NOFOLLOW_LINKS)) return@synchronized emptyList()
        require(Files.isDirectory(root, NOFOLLOW_LINKS))
        val entries = mutableListOf<GoProfileEntry>()
        Files.newDirectoryStream(root, "*$suffix").use { files ->
            for (file in files) {
                val id = runCatching { UUID.fromString(file.fileName.toString().removeSuffix(suffix)) }.getOrNull() ?: continue
                if (path(id) != file || !Files.isRegularFile(file, NOFOLLOW_LINKS)) continue
                val entry = try {
                    DataInputStream(Files.newInputStream(file, NOFOLLOW_LINKS).buffered()).use { it.header(id) }
                } catch (_: java.io.IOException) { null } catch (_: IllegalArgumentException) { null }
                val actual = Files.size(file)
                entries.add(entry?.takeIf { actual in it.size..it.size + 512 }
                    ?: GoProfileEntry(id, "[Unreadable recording]", 0, actual))
                require(entries.size <= 1024)
            }
        }
        entries.sortedByDescending { it.saved }
    }

    protected fun store(id: UUID, title: String, bytes: ByteArray, origin: GoTraceOrigin?, check: () -> Unit): GoProfileEntry {
        check()
        require(bytes.size in 1..limit)
        val entry = GoProfileEntry(id, title.replace('<', '‹').take(120), System.currentTimeMillis(), bytes.size.toLong(), origin)
        Files.createDirectories(root)
        require(Files.isDirectory(root, NOFOLLOW_LINKS))
        val temp = Files.createTempFile(root, "capture-", ".tmp")
        try {
            DataOutputStream(Files.newOutputStream(temp, NOFOLLOW_LINKS).buffered()).use {
                it.writeLong(entry.saved)
                it.writeUTF(entry.title)
                if (origin != null) {
                    it.writeInt(0)
                    it.writeLong(origin.id.mostSignificantBits)
                    it.writeLong(origin.id.leastSignificantBits)
                    it.writeUTF(origin.kind.name)
                    it.writeLong(origin.recordedMillis)
                }
                it.writeInt(bytes.size)
                it.write(digest(entry, bytes))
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

    protected fun load(id: UUID, check: () -> Unit): Pair<GoProfileEntry, ByteArray> {
        check()
        val file = checked(id)
        require(Files.size(file) in 1..(limit + 512).toLong())
        return DataInputStream(Files.newInputStream(file, NOFOLLOW_LINKS).buffered()).use { input ->
            val entry = input.header(id)
            val hash = ByteArray(32).also { input.readFully(it) }
            val data = ByteArray(entry.size.toInt())
            for (offset in data.indices step 65536) {
                check()
                input.readFully(data, offset, minOf(65536, data.size - offset))
            }
            require(input.read() == -1 && hash.contentEquals(digest(entry, data)))
            check()
            entry to data
        }
    }

    fun delete(id: UUID) = synchronized(publication) { Files.delete(checked(id)) }
}

internal class GoProfileStore(root: Path) : GoRecordingStore(root, ".gopprof", 32 * 1024 * 1024) {
    fun save(title: String, profile: GoPprof, check: () -> Unit = {}) =
        store(UUID.randomUUID(), title, profile.bytes, profile.origin, check)

    fun read(id: UUID, check: () -> Unit = {}): GoPprof {
        val (entry, bytes) = load(id, check)
        val profile = GoPprof.parse(bytes, check)
        return entry.origin?.let { profile.withOrigin(it) } ?: profile
    }
}

internal class GoTraceStore(root: Path) : GoRecordingStore(root, ".gotrace", 16 * 1024 * 1024) {
    fun save(title: String, trace: GoTrace, check: () -> Unit = {}): GoProfileEntry {
        require(trace.problem == null)
        return store(trace.id, title, trace.bytes, null, check)
    }

    fun read(id: UUID, check: () -> Unit = {}) = load(id, check).second
}

internal fun exportGoProfile(target: Path, profile: GoPprof) = exportGoRecording(target, profile.bytes)

internal fun exportGoRecording(target: Path, bytes: ByteArray) {
    val stream = Files.newOutputStream(target, CREATE_NEW)
    try { stream.use { it.write(bytes) } }
    catch (failure: Throwable) {
        Files.deleteIfExists(target)
        throw failure
    }
}

internal data class GoProfilePair(val name: String, val unit: String, val before: Int, val after: Int) {
    override fun toString() = "$name · $unit".replace('<', '‹')
}

internal fun compatibleGoMetrics(before: GoPprof, after: GoPprof): List<GoProfilePair> {
    if (before.origin?.kind != after.origin?.kind) return emptyList()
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
