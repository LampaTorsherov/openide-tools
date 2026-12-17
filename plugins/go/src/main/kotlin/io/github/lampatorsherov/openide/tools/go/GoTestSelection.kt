package io.github.lampatorsherov.openide.tools.go

import java.util.Base64

/** Identities from go test -json, not the presentation names in the SM tree. */
internal data class GoTestIdentity(val pkg: String, val name: String) {
    fun url(): String = "gotest://${encode(pkg)}/${encode(name)}"
    companion object {
        private fun encode(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))
        fun fromUrl(url: String?): GoTestIdentity? {
            if (url == null || !url.startsWith("gotest://") || url.length > 65536) return null
            val parts = url.removePrefix("gotest://").split('/')
            if (parts.size != 2) return null
            return runCatching {
                val (pkg, name) = parts.map { String(Base64.getUrlDecoder().decode(it), Charsets.UTF_8) }
                GoTestIdentity(pkg, name).takeIf { it.url() == url && pkg.isNotBlank() && goExactTestPattern(listOf(name)) != null }
            }.getOrNull()
        }
    }
}

/** Go splits -run on unescaped, top-level slash and alternation. Anchor each
 * component independently and keep alternatives at top level (not in a group).
 * Parent execution is inherent to Go's subtest discovery. */
internal fun goExactTestPattern(names: Collection<String>): String? {
    if (names.isEmpty() || names.size > 256 || names.any { it.isEmpty() || it.length > 4096 || it.any(Char::isISOControl) }) return null
    val special = "\\.+*?()|[]{}^$"
    return names.distinct().sorted().joinToString("|") { name ->
        name.split('/').joinToString("/") { part ->
            buildString {
                append('^')
                for (ch in part) { if (ch in special) append('\\'); append(ch) }
                append('$')
            }
        }
    }.takeIf { it.length <= 16384 }
}

/** A failing child also fails its ancestors. Running the deepest failing
 * paths runs the ancestor bodies without selecting unrelated sibling tests. */
internal fun goFailedTestSelection(failed: Collection<GoTestIdentity>): List<GoTestIdentity> {
    val unique = failed.distinct()
    return unique.groupBy { it.pkg }.values.flatMap { group ->
        val parents = HashSet<String>()
        for (test in group) {
            var end = test.name.lastIndexOf('/')
            while (end >= 0) { parents.add(test.name.substring(0, end)); end = test.name.lastIndexOf('/', end - 1) }
        }
        group.filterNot { it.name in parents }
    }
}
