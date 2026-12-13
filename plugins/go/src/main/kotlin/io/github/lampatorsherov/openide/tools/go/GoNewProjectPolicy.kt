package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

/** Conservative input validation, not a package resolver. */
internal fun goNewModulePath(input: String, projectName: String): String? {
    val path = input.trim().ifEmpty { projectName.trim() }
    return path.takeIf { it.isNotEmpty() && it.split('/').all { part ->
        part.matches(Regex("[A-Za-z0-9_~.-]+")) && !part.startsWith('.') && !part.endsWith('.') &&
            !Regex("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])").matches(part.substringBefore('.')) &&
            !Regex(".*~[0-9]+").matches(part.substringBefore('.'))
    } }
}

internal enum class GoProjectKind(val title: String) {
    MODULE("Go Module"), WORKSPACE("Go Workspace"), EMPTY("Empty Go Project");
    override fun toString() = title
}

internal fun goSdkDirective(sdkVersion: String): String? {
    val version = Regex("""^go(1)\.(\d+)(?:\.(\d+))?((?:rc|beta)\d+)?$""").matchEntire(sdkVersion.trim()) ?: return null
    val minor = version.groupValues[2].toIntOrNull()?.takeIf { it >= 11 } ?: return null
    val patch = version.groupValues[3]
    val suffix = version.groupValues[4]
    return "1.$minor" + if (minor >= 21 && patch.isNotEmpty() && suffix.isEmpty()) ".$patch" else ""
}

internal fun goDirectiveValid(value: String, kind: GoProjectKind): Boolean {
    val match = Regex("""1\.(0|[1-9][0-9]*)(?:(?:\.(0|[1-9][0-9]*))|(?:(?:rc|beta)[1-9][0-9]*))?""").matchEntire(value) ?: return false
    val minor = match.groupValues[1].toIntOrNull() ?: return false
    return minor >= if (kind == GoProjectKind.WORKSPACE) 18 else 11
}

/** Go version ordering: before 1.21 a missing patch is the initial release;
 * from 1.21 a language version precedes beta, rc and the first release. */
internal fun compareGoDirectives(left: String, right: String): Int {
    fun key(value: String): List<java.math.BigInteger> {
        val match = requireNotNull(Regex("""1\.([0-9]+)(?:\.([0-9]+))?(?:(beta|rc)([0-9]+))?""").matchEntire(value)) { "Invalid Go directive" }
        val minor = match.groupValues[1].toBigInteger()
        val patch = match.groupValues[2]
        val stage = when (match.groupValues[3]) {
            "beta" -> 1; "rc" -> 2
            else -> if (patch.isEmpty() && minor >= java.math.BigInteger.valueOf(21)) 0 else 3
        }
        return listOf(minor, patch.ifEmpty { "0" }.toBigInteger(), stage.toBigInteger(), match.groupValues[4].ifEmpty { "0" }.toBigInteger())
    }
    val a = key(left); val b = key(right)
    return a.zip(b).firstNotNullOfOrNull { (x, y) -> x.compareTo(y).takeIf { it != 0 } } ?: 0
}

/** Read only the top-level go directive of an existing local manifest. Go still
 * owns full syntax/semantic validation. No dependency query or file modification. */
internal fun goModuleMinimumVersion(file: Path): String {
    val text = Files.newInputStream(file).use { it.readNBytes(1024 * 1024 + 1) }
    require(text.size <= 1024 * 1024) { "Workspace member manifest exceeds local validation limit" }
    val source = text.toString(Charsets.UTF_8)
    val directives = mutableListOf<String>()
    var depth = 0
    var offset = 0
    while (offset < source.length) {
        val token = GoManifestLex.next(source, offset, source.length)
        val value = source.substring(offset, token.end)
        if (token.kind == ManifestKind.PUNCTUATION) {
            if (value == "(") depth++ else if (value == ")") depth--
        }
        if (depth == 0 && token.kind == ManifestKind.DIRECTIVE && value == "go") {
            val line = source.substring(token.end).substringBefore('\n').substringBefore("//").trim()
            require(goDirectiveValid(line, GoProjectKind.MODULE)) { "Invalid Go directive in workspace member" }
            directives.add(line)
        }
        offset = token.end
    }
    require(directives.size <= 1) { "Duplicate Go directive in workspace member" }
    return directives.singleOrNull() ?: "1.16" // Go's default for a module without a go line
}

internal fun goNewModuleManifest(path: String, sdkVersion: String): String? =
    goSdkDirective(sdkVersion)?.let { goModuleManifest(path, it) }

internal fun goModuleManifest(path: String, directive: String): String? {
    if (goNewModulePath(path, "") != path || !goDirectiveValid(directive, GoProjectKind.MODULE)) return null
    return "module $path\n\ngo $directive\n"
}

/** Go interpreted string literal (not a shell argument). Preserve literal POSIX backslashes. */
internal fun goManifestQuote(value: String): String = buildString {
    append('"')
    for (c in value) when (c) {
        '"', '\\' -> { append('\\'); append(c) }
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (c.code < 32 || c.code == 127) append("\\u%04x".format(c.code)) else append(c)
    }
    append('"')
}

internal fun goManifestPath(path: Path): String = if (path.fileSystem.separator == "\\") path.toString().replace('\\', '/') else path.toString()

internal fun goWorkspaceManifest(directive: String, members: List<Path>): String {
    require(goDirectiveValid(directive, GoProjectKind.WORKSPACE)) { "Invalid workspace Go directive" }
    return buildString {
        append("go $directive\n")
        if (members.isNotEmpty()) {
            append("\nuse (\n")
            members.forEach { append("\t${goManifestQuote(goManifestPath(it))}\n") }
            append(")\n")
        }
    }
}

internal data class GoCreationPlan(val directory: Path, val kind: GoProjectKind, val sdkHome: Path,
                                   val sdkVersion: String, val configuration: GoProjectCoreDraft,
                                   val files: Map<String, String>)

/** File and collision preflight must run off EDT. No mutation or SDK registration here. */
internal fun goCreationDirectory(value: String): Path {
    require(!Regex("%[^%]+%|\\$\\{[^}]+}|\\$[A-Za-z_][A-Za-z0-9_]*\\$").containsMatchIn(value)) { "Unresolved path macro" }
    val path = requireNotNull(goAbsoluteHostPath(value)) { "Choose an absolute local project location" }.normalize()
    require(path.parent != null) { "Choose a project directory, not a filesystem root" }
    if (Files.exists(path, NOFOLLOW_LINKS)) require(Files.isDirectory(path) && Files.isWritable(path)) { "Project directory is not writable" }
    else {
        val parent = generateSequence(path.parent) { it.parent }.firstOrNull { Files.exists(it, NOFOLLOW_LINKS) }
        require(parent != null && Files.isDirectory(parent) && Files.isWritable(parent)) { "Project parent is not writable" }
    }
    return path
}

internal fun goPlanCreation(location: String, kind: GoProjectKind, modulePath: String, explicitDirective: String,
                            members: List<Path>, sample: Boolean, sdkHome: Path, sdkVersion: String,
                            configuration: GoProjectCoreDraft): GoCreationPlan {
    val directory = goCreationDirectory(location)
    require(listOf("go.mod", "go.work").none { Files.exists(directory.resolve(it), NOFOLLOW_LINKS) }) {
        "Existing Go manifest; open this project instead of reinitializing it"
    }
    val files = linkedMapOf<String, String>()
    if (kind != GoProjectKind.EMPTY) {
        val directive = explicitDirective.ifBlank { goSdkDirective(sdkVersion).orEmpty() }
        require(goDirectiveValid(directive, kind)) { "Invalid Go directive for this project kind" }
        when (kind) {
            GoProjectKind.MODULE -> {
                files["go.mod"] = requireNotNull(goModuleManifest(modulePath, directive)) { "Invalid Go module path" }
                if (sample) files["main.go"] = GO_PROJECT_SAMPLE
            }
            GoProjectKind.WORKSPACE -> {
                require(members.all { it.isAbsolute && Files.isRegularFile(it.resolve("go.mod")) }) { "Every workspace member must be an existing Go module directory" }
                val distinct = mutableListOf<Path>()
                members.forEach { member ->
                    val normalized = member.normalize()
                    require(distinct.none { goSameHostFile(it, normalized) }) { "Duplicate workspace member" }
                    val minimum = goModuleMinimumVersion(normalized.resolve("go.mod"))
                    require(compareGoDirectives(directive, minimum) >= 0) {
                        "Workspace Go directive is lower than a member's required Go $minimum"
                    }
                    distinct.add(normalized)
                }
                files["go.work"] = goWorkspaceManifest(directive, distinct.map { member ->
                    if (directory.root == member.root) directory.relativize(member).let { if (it.toString().isEmpty()) Path.of(".") else if (it.toString().startsWith(".." + java.io.File.separator) || it.toString() == "..") it else Path.of(".").resolve(it) }
                    else member
                })
            }
            GoProjectKind.EMPTY -> Unit
        }
    }
    require(files.keys.none { Files.exists(directory.resolve(it), NOFOLLOW_LINKS) }) { "A planned file already exists" }
    return GoCreationPlan(directory, kind, sdkHome, sdkVersion, configuration, files.toMap())
}

internal const val GO_PROJECT_SAMPLE = "package main\n\nimport \"fmt\"\n\nfunc main() {\n\tfmt.Println(\"Hello, Go!\")\n}\n"

/** A single explicit manifest operation. The original DiskPath is not re-derived. */
internal enum class GoWorkspaceEditKind(val flag: String) {
    USE("-use"), DROP_USE("-dropuse"), REPLACE("-replace"), DROP_REPLACE("-dropreplace")
}
internal data class GoWorkspaceEdit(val kind: GoWorkspaceEditKind, val operand: String, val replacement: String? = null) {
    fun arguments(manifest: Path): List<String> {
        require(operand.isNotBlank() && '\u0000' !in operand)
        require((kind == GoWorkspaceEditKind.REPLACE) == (replacement != null))
        if (kind == GoWorkspaceEditKind.REPLACE || kind == GoWorkspaceEditKind.DROP_REPLACE) require('=' !in operand)
        if (replacement != null) require(replacement.isNotBlank() && '\u0000' !in replacement)
        return listOf("work", "edit", "${kind.flag}=$operand${replacement?.let { "=$it" }.orEmpty()}", manifest.toString())
    }
}
