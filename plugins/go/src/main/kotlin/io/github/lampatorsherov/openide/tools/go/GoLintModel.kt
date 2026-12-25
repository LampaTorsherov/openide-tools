package io.github.lampatorsherov.openide.tools.go

import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal data class GoLintTarget(val dir: Path, val module: Boolean) {
    fun owns(path: Path) = if (module) path.startsWith(dir) else path.parent == dir
}

internal fun GoProjectSnapshot.lintModules(work: Path? = null): List<Path> =
    currentContexts.filter { work == null || it.workspace == work }.flatMap { it.members }
        .filter { it.isAbsolute && it.parent != null && it == it.normalize() }.distinct().sorted()

internal data class GoLintChange(val start: Int, val end: Int, val replacement: String, val before: String, val after: String)
internal data class GoLintLocation(val start: Int, val end: Int, val line: Int, val column: Int, val exact: Boolean)

/** CLI coordinates are one-based UTF-8 byte offsets. LineRange is inclusive.
 * Keep the raw byte starts separate from the editor's LF-only UTF-16 offsets. */
internal class GoLintSource(bytes: ByteArray) {
    val text = bytes.decodeToString(throwOnInvalidSequence = true).replace("\r\n", "\n")
    private val lineCount = 1 + text.count { it == '\n' }
    private val starts = IntArray(minOf(100000, lineCount))
    private val byteStarts = IntArray(starts.size)
    private val valid = lineCount <= starts.size && '\r' !in text && !text.startsWith('\uFEFF') &&
        !text.contains("/*line ") && text.lineSequence().none { it.startsWith("//line ") }

    init {
        if (valid) {
            var next = 1
            for (i in text.indices) if (text[i] == '\n') starts[next++] = i + 1
            next = 1
            for (i in bytes.indices) if (bytes[i] == 10.toByte()) byteStarts[next++] = i + 1
        }
    }

    fun change(issue: GoLintIssue): GoLintChange? {
        val edit = issue.edit ?: return null
        val site = locate(issue)?.takeIf { it.exact && issue.byteOffset == edit.start } ?: return null
        val first = starts[site.line]
        val last = starts.getOrNull(site.line + 1)?.minus(1) ?: text.length
        if (last - first != edit.originalLine.length || !text.regionMatches(first, edit.originalLine, 0, last - first)) return null
        val length = edit.end - edit.start
        if (length !in 1..8192 || issue.column > Int.MAX_VALUE - length) return null
        val end = if (edit.originalLine.encodeToByteArray().size == edit.end - byteStarts[site.line]) last
            else locate(issue.copy(column = issue.column + length, byteOffset = edit.end))?.start ?: return null
        if (end <= site.start || end > last || text.substring(site.start, end) == edit.replacement) return null
        val after = edit.originalLine.replaceRange(site.start - first, end - first, edit.replacement)
        return GoLintChange(site.start, end, edit.replacement, edit.originalLine, after)
    }

    fun locate(issue: GoLintIssue): GoLintLocation? {
        if (!valid || issue.from < 1 || issue.to !in issue.from..starts.size || issue.line !in issue.from..issue.to) return null
        val line = issue.line - 1
        val start = starts[line]
        val end = starts.getOrNull(line + 1)?.minus(1) ?: text.length
        if (issue.column == 0 || issue.from != issue.to) {
            val last = starts.getOrNull(issue.to)?.minus(1) ?: text.length
            return GoLintLocation(starts[issue.from - 1], last, issue.from - 1, 0, false)
        }
        if (issue.byteOffset != null && issue.byteOffset.toLong() != byteStarts[line].toLong() + issue.column - 1L) return null
        var pos = start
        var col = 1
        while (pos < end && col < issue.column) {
            val cp = text.codePointAt(pos)
            col += when {
                cp < 128 -> 1
                cp < 2048 -> 2
                cp < 65536 -> 3
                else -> 4
            }
            pos += Character.charCount(cp)
        }
        if (col != issue.column || pos >= end) return null
        return GoLintLocation(pos, pos + Character.charCount(text.codePointAt(pos)), line, pos - start, true)
    }
}

internal data class GoLintStamp(val key: Any?, val size: Long, val modified: java.nio.file.attribute.FileTime)
internal fun lintStamp(path: Path): GoLintStamp? = try {
    val a = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    if (a.isRegularFile || a.isSymbolicLink) GoLintStamp(a.fileKey(), a.size(), a.lastModifiedTime()) else null
} catch (_: java.io.IOException) { null }

internal fun lintInputs(target: GoLintTarget, check: () -> Unit): Map<Path, GoLintStamp> {
    val dir = target.dir
    if (!dir.isAbsolute || dir.parent == null || dir.toRealPath().parent == null || !Files.isDirectory(dir, NOFOLLOW_LINKS))
        throw GoLintFailure("Choose a local package or module directory.")
    val files = mutableMapOf<Path, GoLintStamp>()
    var visited = 0
    Files.walkFileTree(dir, object : SimpleFileVisitor<Path>() {
        fun step() {
            check()
            if (++visited > 50000) throw GoLintFailure("Too many module inputs. Check a smaller scope.")
        }
        override fun preVisitDirectory(path: Path, attrs: BasicFileAttributes): FileVisitResult {
            step()
            if (path == dir) return FileVisitResult.CONTINUE
            val name = path.fileName.toString()
            return if (!target.module || name.startsWith(".") || name.startsWith("_") || name in setOf("vendor", "testdata") ||
                Files.exists(path.resolve("go.mod"), NOFOLLOW_LINKS)) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
        }
        override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
            step()
            if (attrs.isRegularFile && path.fileName.toString().endsWith(".go")) {
                if (files.size >= 16384) throw GoLintFailure("Too many Go files. Check a smaller scope.")
                files[path] = GoLintStamp(attrs.fileKey(), attrs.size(), attrs.lastModifiedTime())
            }
            return FileVisitResult.CONTINUE
        }
    })
    return files
}

internal fun lintSourcePath(name: String, files: Set<Path>): Path? {
    val path = goAbsoluteHostPath(name) ?: return null
    if (path != path.normalize() || path !in files) return null
    return path
}

internal data class GoLintRow(val issue: GoLintIssue, val path: Path?, val location: GoLintLocation?, val change: GoLintChange? = null)
internal data class GoLintBatch(val target: GoLintTarget, val report: GoLintReport,
                                val rows: List<GoLintRow>, val sources: Map<Path, GoLintSource>,
                                val inputs: Map<Path, GoLintStamp?>, val stale: Boolean = false,
                                val nested: Set<Path> = emptySet(), val externalConfig: Boolean = false,
                                val stamps: Map<Path, GoLintStamp> = emptyMap()) {
    fun affected(path: Path): Boolean {
        if (path in inputs || target.dir.startsWith(path)) return true
        if (nested.any { path.startsWith(it) && path != it.resolve("go.mod") }) return false
        if (!path.toString().endsWith(".go") && sources.keys.any { it.startsWith(path) }) return true
        val name = path.fileName?.toString() ?: return false
        if (name == "go.work" || name == "go.work.sum" || name == "go.mod" || name == "go.sum" || name.startsWith(".golangci."))
            return target.dir.startsWith(path.parent) || target.owns(path)
        return name.endsWith(".go") && target.owns(path)
    }

    fun outdated() = copy(stale = true, sources = emptyMap(), stamps = emptyMap())
}

internal fun lintBatch(target: GoLintTarget, report: GoLintReport, files: Map<Path, GoLintStamp>,
                       inputs: Map<Path, GoLintStamp?>, check: () -> Unit): GoLintBatch {
    val sources = mutableMapOf<Path, GoLintSource>()
    var remaining = 16 * 1024 * 1024
    val attempted = mutableSetOf<Path>()
    val unique = report.issues.groupBy { it.copy(byteOffset = null, edit = null) }
    val rows = unique.values.map { matches ->
        val issue = if (matches.all { it == matches.first() }) matches.first() else matches.first().copy(edit = null)
        check()
        val path = lintSourcePath(issue.file, files.keys)
        if (path != null && attempted.add(path)) {
            val size = files.getValue(path).size
            if (size <= minOf(remaining, 4 * 1024 * 1024)) {
                val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(size.toInt() + 1) }
                if (bytes.size.toLong() != size || lintStamp(path) != files[path]) throw GoLintFailure("Source changed. Rerun.")
                remaining -= bytes.size
                try { sources[path] = GoLintSource(bytes) } catch (_: java.nio.charset.CharacterCodingException) { /* Table only. */ }
            }
        }
        GoLintRow(issue, path, sources[path]?.locate(issue), sources[path]?.change(issue))
    }
    if (inputs.any { (path, value) -> lintStamp(path) != value }) throw GoLintFailure("Configuration changed. Rerun.")
    return GoLintBatch(target, report.copy(issues = emptyList()), rows, sources, inputs,
        stamps = files.filterKeys { it in sources },
        externalConfig = report.config?.let { !it.toRealPath().startsWith(report.module.toRealPath()) } == true)
}

/** A package run replaces only that package, even when the last report covered its whole module. */
internal class GoLintResults {
    private val entries = linkedMapOf<GoLintTarget, GoLintBatch>()
    val batches get() = entries.values.toList()
    fun clear() = entries.clear()
    fun invalidate(match: (GoLintBatch) -> Boolean) {
        entries.replaceAll { _, old -> if (!old.stale && match(old)) old.outdated() else old }
    }
    fun failed(target: GoLintTarget) {
        if (!target.module && target !in entries) {
            val owner = batches.filter { it.target.module && target.dir.startsWith(it.target.dir) }
                .maxByOrNull { it.target.dir.nameCount }
            val rows = owner?.rows?.filter { it.path?.parent == target.dir }.orEmpty()
            if (owner != null && rows.isNotEmpty()) replace(owner.outdated().copy(target = target, rows = rows))
        }
        invalidate { it.target == target || target.module && it.report.module == target.dir }
    }
    fun replace(batch: GoLintBatch) {
        val target = batch.target
        val module = batch.report.module
        if (target.module) entries.entries.removeIf { it.value.report.module == module }
        else entries.replaceAll { _, old ->
            if (old.report.module != module || !old.target.module) old else old.copy(
                rows = old.rows.filterNot { it.path?.parent == target.dir },
                stamps = old.stamps.filterKeys { it.parent != target.dir },
                sources = old.sources.filterKeys { it.parent != target.dir })
        }
        entries.remove(target)
        entries[target] = batch
        while (entries.size > 64 || entries.values.sumOf { it.rows.size } > 10000 ||
            entries.values.sumOf { b -> b.sources.values.sumOf { it.text.length } } > 32 * 1024 * 1024)
            entries.remove(entries.keys.first())
    }
}
