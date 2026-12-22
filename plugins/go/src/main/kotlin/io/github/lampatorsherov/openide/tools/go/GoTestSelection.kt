package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonElement
import java.util.Base64

/** One monotonic budget across all packages. Package reloads can occupy most of
 * it on the first document. Never give the next file a fresh deadline. */
internal class GoTestSourceBudget(private val start: Long = System.nanoTime()) {
    fun remainingMillis(now: Long = System.nanoTime()): Int =
        ((1_500_000_000L - (now - start)) / 1_000_000L).coerceIn(0L, 1500L).toInt()
}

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

/** A rerun scope is machine-local: each package is re-identified by Go before
 * launching any of the selected branches. Never share a pattern across packages. */
internal data class GoTestShard(val pkg: GoPickedPackage, val names: List<String>, val workingDirectory: String? = null) {
    init { require(workingDirectory == null || goAbsoluteHostPath(workingDirectory) != null) { "Invalid Go test working directory" } }
    val pattern: String get() = requireNotNull(goExactTestPattern(names)) { "Invalid selected test names" }
}

internal fun goTestShards(selection: Collection<GoTestIdentity>, packages: Map<String, GoPickedPackage>): List<GoTestShard>? {
    if (selection.isEmpty() || selection.size > 256) return null
    val groups = selection.groupBy { it.pkg }.toSortedMap()
    if (groups.size > 64) return null
    return groups.map { (name, tests) ->
        val pkg = packages[name]?.takeIf { it.name == name } ?: return null
        val names = tests.map { it.name }.distinct().sorted()
        if (goExactTestPattern(names) == null) return null
        GoTestShard(pkg, names)
    }
}

internal fun validateGoTestShards(shards: List<GoTestShard>, targets: List<String>, pattern: String) {
    if (shards.isEmpty()) return
    require(shards.size <= 64 && shards.sumOf { it.names.size } <= 256 &&
        shards.map { it.pkg.name }.distinct().size == shards.size && targets == shards.map { it.pkg.name } && pattern.isBlank()) {
        "Selected tests no longer match their packages; clear the per-package selection or restore the targets"
    }
    shards.forEach { require(goSinglePackageTarget(listOf(it.pkg.name))); it.pattern }
}

/** gopls appends source metadata to CodeLens command arguments and strips it
 * again before dispatch (server/code_lens.go and server/command.go). Keep the
 * typed run_tests payload separate from that envelope. */
internal data class GoTestLensSelection(val uri: String, val mode: GoTestMode, val names: List<String>)

internal fun goDecodeTestLens(arguments: List<JsonElement>): GoTestLensSelection? {
    if (arguments.size !in 1..2) return null
    if (arguments.size == 2) {
        val metadata = arguments[1].takeIf { it.isJsonObject }?.asJsonObject ?: return null
        if (metadata.entrySet().none { (key, value) ->
                key == "source" && value.isJsonPrimitive && value.asJsonPrimitive.isString && value.asString.isNotEmpty()
            }) return null
    }
    val payload = arguments[0].takeIf { it.isJsonObject }?.asJsonObject ?: return null
    fun strings(value: JsonElement): List<String>? {
        if (value.isJsonNull) return emptyList()
        if (!value.isJsonArray || value.asJsonArray.any { !it.isJsonPrimitive || !it.asJsonPrimitive.isString }) return null
        return value.asJsonArray.map { it.asString }
    }
    var uri: String? = null
    var tests = emptyList<String>()
    var benchmarks = emptyList<String>()
    for ((key, value) in payload.entrySet()) when (key) {
        "URI" -> uri = value.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        "Tests" -> tests = strings(value) ?: return null
        "Benchmarks" -> benchmarks = strings(value) ?: return null
    }
    val fileUri = uri?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        tests.isNotEmpty() && benchmarks.isEmpty() -> GoTestLensSelection(fileUri, GoTestMode.TEST, tests)
        benchmarks.isNotEmpty() && tests.isEmpty() -> GoTestLensSelection(fileUri, GoTestMode.BENCHMARK, benchmarks)
        else -> null
    }?.takeIf { goExactTestPattern(it.names) != null }
}
