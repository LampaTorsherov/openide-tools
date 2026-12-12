package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

/** Local topology only. Full resolution and effective toolchain are still Go's job. */
internal data class GoLocalStamp(val exists: Boolean, val key: Any?, val size: Long, val time: FileTime?)
internal data class GoLocalSessionSeed(val contexts: Set<GoFolderContext>, val stamps: Map<Path, GoLocalStamp>, val sdk: Path?) {
    val members: Set<Path> get() = contexts.flatMap { it.members }.toSet()
}

/** Interpret only ordinary, unambiguous use lines for bootstrap. Unknown syntax
 * returns null; the authoritative resolver may then supply a real correction. */
internal fun goLocalWorkspaceUses(file: Path): Set<Path>? = try {
    val bytes = Files.newInputStream(file).use { it.readNBytes(1024 * 1024 + 1) }
    require(bytes.size <= 1024 * 1024)
    val result = linkedSetOf<Path>()
    var block = ""
    fun operand(value: String): Path? {
        val raw = when {
            value.startsWith('"') && value.endsWith('"') && value.length >= 2 -> {
                // Match the common Go literal subset used by go work edit and our wizard.
                val body = value.substring(1, value.length - 1)
                val decoded = StringBuilder()
                var i = 0
                while (i < body.length) {
                    val c = body[i++]
                    if (c != '\\') decoded.append(c)
                    else {
                        if (i == body.length) return null
                        val escape = body[i++]
                        if (escape != '\\' && escape != '"') return null
                        decoded.append(escape)
                    }
                }
                decoded.toString()
            }
            value.startsWith('`') && value.endsWith('`') && value.length >= 2 -> value.substring(1, value.length - 1)
            value.contains('"') || value.contains('`') -> return null
            else -> value
        }
        if (raw.isEmpty() || '\u0000' in raw) return null
        return goPath(file.parent.resolve(raw))
    }
    for (line in bytes.toString(Charsets.UTF_8).lineSequence()) {
        val words = mutableListOf<String>()
        var start = 0
        while (start < line.length) {
            val token = GoManifestLex.next(line, start, line.length)
            if (token.kind == ManifestKind.COMMENT) break
            if (token.kind != ManifestKind.SPACE) words.add(line.substring(start, token.end))
            start = token.end
        }
        if (words.isEmpty()) continue
        if (block.isNotEmpty()) {
            if (words == listOf(")")) { block = ""; continue }
            if (block == "use") {
                require(words.size == 1)
                require(result.add(requireNotNull(operand(words.single()))))
            }
            continue
        }
        if (words.size == 2 && words[1] == "(") { block = words[0]; continue }
        if (words.first() == "use") {
            require(words.size == 2)
            require(result.add(requireNotNull(operand(words[1]))))
        }
    }
    require(block.isEmpty())
    result
} catch (_: IllegalArgumentException) { null } catch (_: java.io.IOException) { null }

internal fun goLocalSessionSeed(directories: Set<Path>, environment: Map<String, String>, sdk: Path?,
                                excluded: Set<Path> = emptySet(), checkCanceled: () -> Unit = {}): GoLocalSessionSeed? {
    if (directories.size > 4096) return null
    val contexts = linkedSetOf<GoFolderContext>()
    val observed = linkedSetOf<Path>()
    val uses = linkedMapOf<Path, Set<Path>>()
    val mode = environment["GOWORK"].orEmpty()
    if (mode.isNotEmpty() && mode != "auto" && mode != "off" && goAbsoluteHostPath(mode) == null) return null
    val explicit = goAbsoluteHostPath(mode)?.let(::goPath)
    for (directory in directories) {
        checkCanceled()
        val dir = goPath(directory)
        if (excluded.any { dir.startsWith(it) }) continue
        val ancestors = generateSequence(dir) { it.parent }.toList()
        val module = ancestors.firstOrNull { Files.isRegularFile(it.resolve("go.mod")) }
        val work = if (mode == "off") null else explicit ?: ancestors.firstNotNullOfOrNull {
            it.resolve("go.work").takeIf(Files::isRegularFile)
        }
        // Observe negative candidates too: creation/removal during first resolution
        // must not be mistaken for confirmation of the original local topology.
        for (ancestor in ancestors) {
            observed.add(ancestor.resolve("go.mod")); observed.add(ancestor.resolve("go.work"))
        }
        if (work != null) {
            val members = uses[work] ?: goLocalWorkspaceUses(work)?.also { uses[work] = it } ?: return null
            if (members.any { !Files.isRegularFile(it.resolve("go.mod")) }) return null
            if (module != null && module in members || module == null && (dir == work.parent || explicit != null)) {
                contexts.add(GoFolderContext(work, work, members))
                observed.add(work); observed.add(work.resolveSibling(work.fileName.toString() + ".sum"))
                observed.add(work.parent.resolve("vendor")); observed.add(work.parent.resolve("vendor/modules.txt"))
                continue
            }
        }
        if (module != null) contexts.add(GoFolderContext(module, null, setOf(module)))
    }
    for (member in contexts.flatMap { it.members }.distinct()) {
        observed.add(member.resolve("go.mod")); observed.add(member.resolve("go.sum"))
        observed.add(member.resolve("vendor")); observed.add(member.resolve("vendor/modules.txt"))
    }
    goAbsoluteHostPath(goEnvFileLocation(GoHost.current()) { environment[it] })?.let(observed::add)
    sdk?.resolve("go.env")?.let(observed::add)
    if (observed.size > 32768) return null
    val stamps = linkedMapOf<Path, GoLocalStamp>()
    for (file in observed) {
        checkCanceled()
        try {
            val attr = Files.readAttributes(file, BasicFileAttributes::class.java)
            stamps[file] = GoLocalStamp(true, attr.fileKey(), attr.size(), attr.lastModifiedTime())
        } catch (_: java.nio.file.NoSuchFileException) {
            stamps[file] = GoLocalStamp(false, null, 0, null)
        } catch (_: java.io.IOException) { return null }
    }
    return GoLocalSessionSeed(contexts, stamps, sdk?.let(::goPath))
}

/** Only a complete, matching first observation can confirm an already running
 * descriptor. Never treat a known stale/failed graph or a changed local manifest
 * as confirmation. No comparison against a fabricated empty semantic graph. */
internal fun goInitialObservationConfirms(before: GoLocalSessionSeed?, after: GoLocalSessionSeed?,
                                          contexts: Map<Path, GoLspContextState>): Boolean {
    if (before == null || before != after || before.sdk == null || contexts.isEmpty()) return false
    if (contexts.values.any { !it.available || it.partial || !it.completeBuildList || it.toolchain?.root != before.sdk }) return false
    val actual = contexts.map { (key, value) -> GoFolderContext(key, value.workspace, value.members) }.toSet()
    return actual == before.contexts
}
