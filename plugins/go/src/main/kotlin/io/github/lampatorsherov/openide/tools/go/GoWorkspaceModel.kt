package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonStreamParser
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal enum class GoSourceKind { CACHE, VENDOR, LOCAL, WORKSPACE, STANDARD }
internal enum class GoResolutionStatus { NOT_RESOLVED, RESOLVING, RESOLVED, PARTIAL, FAILED, STALE }
internal data class GoEffectiveToolchain(val version: String, val root: Path?, val policy: String)
internal data class GoResolvedDependency(val module: GoListedModule, val source: GoSourceKind?, val root: Path?,
                                         val packages: Set<String> = emptySet(), val packageDirectories: Map<String, Path> = emptyMap())
internal data class GoResolutionContext(val key: Path, val workspace: Path?, val members: Set<Path>,
    val toolchain: GoEffectiveToolchain?, val dependencies: List<GoResolvedDependency>,
    val errors: List<String> = emptyList(), val status: GoResolutionStatus = GoResolutionStatus.RESOLVED,
    val completeBuildList: Boolean = true, val mainModules: List<GoListedModule> = emptyList(),
    val effectiveEnvironment: Map<String, String> = emptyMap(), val vendorMetadata: List<GoVendorEntry> = emptyList(),
    val vendorActive: Boolean = false) {
    val editableRoots: Set<Path> get() = members + dependencies.filter { it.source == GoSourceKind.LOCAL }.mapNotNull { it.root }
}
internal data class GoProjectSnapshot(val contexts: Map<Path, GoResolutionContext> = emptyMap(),
    val status: GoResolutionStatus = GoResolutionStatus.NOT_RESOLVED, val watchedRoots: Set<Path> = emptySet(),
    val manifests: Set<Path> = emptySet(), val failure: String? = null) {
    val workspaceRoots: Set<Path> get() = contexts.values.flatMap { it.members }.toSet()
    val currentContexts get() = contexts.values.filter { it.status != GoResolutionStatus.STALE && it.status != GoResolutionStatus.FAILED }
    fun owner(file: Path): Path? = workspaceRoots.filter { file.startsWith(it) }.maxByOrNull { it.nameCount }
    fun stale() = copy(status = GoResolutionStatus.STALE, contexts = contexts.mapValues { (_, v) -> v.copy(status = GoResolutionStatus.STALE) })
}

/** Immutable semantic inputs to a session, independent of the platform library tree.
 * Ignore progress and diagnostic wording. Failed/stale contexts are not active graphs.
 * No fingerprint is logged: effective environment can contain credentials. */
internal data class GoLspContextState(
    val workspace: Path?, val members: Set<Path>, val toolchain: GoEffectiveToolchain?,
    val available: Boolean, val partial: Boolean, val vendor: Boolean,
    val dependencies: Set<GoResolvedDependency>, val mainModules: Set<GoListedModule>,
    val environment: Map<String, String>, val completeBuildList: Boolean,
)
internal fun GoProjectSnapshot.lspContextState(): Map<Path, GoLspContextState> = contexts.mapValues { (_, c) ->
    val available = c.status == GoResolutionStatus.RESOLVED || c.status == GoResolutionStatus.PARTIAL
    GoLspContextState(c.workspace, c.members, c.toolchain, available, c.status == GoResolutionStatus.PARTIAL,
        available && c.vendorActive, if (available) c.dependencies.toSet() else emptySet(),
        if (available) c.mainModules.toSet() else emptySet(), c.effectiveEnvironment, available && c.completeBuildList)
}

internal fun goPath(path: Path): Path = runCatching { path.toRealPath() }.getOrElse { path.toAbsolutePath().normalize() }
private fun absolutePath(value: String): Path? = runCatching {
    Path.of(value).takeIf { it.isAbsolute && value.isNotBlank() }?.let(::goPath)
}.getOrNull()
private fun JsonObject.string(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
private fun JsonObject.bool(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asBoolean == true
private fun JsonObject.objects(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asJsonObject }.orEmpty()
private fun objects(output: String) = JsonStreamParser(output).asSequence().map { it.asJsonObject }.toList()
internal fun decodeGoModule(json: JsonObject): GoListedModule = GoListedModule(json.string("Path"), json.string("Version"), json.string("Dir"),
    json.bool("Main"), json.getAsJsonObject("Replace")?.let(::decodeGoModule), json.bool("Indirect"), json.string("GoVersion"))

/** Bounded discovery of project manifests only. Parent search stops at the nearest module. */
internal fun discoverGoContexts(roots: Collection<Path>, excludes: Collection<Path>, checkCanceled: () -> Unit): Set<Path> {
    val found = linkedSetOf<Path>()
    val excluded = excludes.map(::goPath)
    val skipped = setOf(".git", ".idea", ".hg", ".svn", "vendor", "node_modules")
    var visited = 0
    for (root in roots.map(::goPath).distinct()) {
        checkCanceled()
        if (!Files.isDirectory(root) || excluded.any { root.startsWith(it) }) continue
        generateSequence(root) { it.parent }.firstOrNull { Files.isRegularFile(it.resolve("go.mod")) }?.let { found.add(it) }
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCanceled()
                if (++visited > 100_000) throw GoQueryFailure("Go project discovery exceeded the directory limit.")
                if (dir != root && (dir.fileName.toString() in skipped || excluded.any { dir.startsWith(it) } ||
                        (dir.fileName.toString() == "mod" && dir.parent?.fileName?.toString() == "pkg") ||
                        Files.isDirectory(dir.resolve("cache/download")))) return FileVisitResult.SKIP_SUBTREE
                if (Files.isRegularFile(dir.resolve("go.mod")) || Files.isRegularFile(dir.resolve("go.work"))) found.add(dir)
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult {
                checkCanceled(); throw GoQueryFailure("Go project directory could not be read.")
            }
        })
    }
    if (found.isEmpty()) found.addAll(roots.map(::goPath).filter(Files::isDirectory))
    return found
}

internal class GoQueryFailure(message: String, val vendorListUnavailable: Boolean = false) : RuntimeException(message)
internal fun interface GoQueryRunner { fun run(directory: Path, arguments: List<String>): String }

/** Resolves the selected graph using the Go executable, never a competing MVS implementation. */
internal class GoWorkspaceResolver(private val runner: GoQueryRunner, private val flags: List<String>, private val checkCanceled: () -> Unit) {
    private data class Effective(val module: Path?, val work: Path?, val toolchain: GoEffectiveToolchain, val cache: Path?, val environment: Map<String, String>)
    private fun effective(dir: Path): Effective {
        val keys = listOf("GOMOD", "GOWORK", "GOROOT", "GOVERSION", "GOTOOLCHAIN", "GOMODCACHE", "GOPATH", "GOCACHE",
            "GOOS", "GOARCH", "GOAMD64", "GOARM", "GOARM64", "GO386", "GOMIPS", "GOMIPS64", "GOPPC64", "GORISCV64", "GOWASM",
            "GOEXPERIMENT", "CGO_ENABLED", "CC", "CXX", "CGO_CFLAGS", "CGO_CPPFLAGS", "CGO_CXXFLAGS", "CGO_LDFLAGS", "GOFLAGS",
            "GOPROXY", "GOPRIVATE", "GONOPROXY", "GOSUMDB", "GONOSUMDB", "GOINSECURE", "GOVCS")
        val json = JsonParser.parseString(runner.run(dir, listOf("env", "-json") + keys)).asJsonObject
        val gomod = json.string("GOMOD")
        val module = if (goModuleGraphAbsent(gomod, "")) null else absolutePath(gomod)?.parent
        return Effective(module, absolutePath(json.string("GOWORK")), GoEffectiveToolchain(json.string("GOVERSION"), absolutePath(json.string("GOROOT")), json.string("GOTOOLCHAIN")), absolutePath(json.string("GOMODCACHE")), keys.associateWith { json.string(it) })
    }
    private fun workspaceMembers(dir: Path, work: Path): Set<Path> = JsonParser.parseString(
        runner.run(dir, listOf("work", "edit", "-json", work.toString()))).asJsonObject.objects("Use")
        .map { goPath(requireNotNull(work.parent).resolve(it.string("DiskPath"))) }.toSet()

    fun resolve(seeds: Set<Path>): GoProjectSnapshot {
        val results = linkedMapOf<Path, GoResolutionContext>()
        val watch = seeds.toMutableSet()
        val manifests = linkedSetOf<Path>()
        val handled = hashSetOf<Path>()
        val knownWork = mutableMapOf<Path, Set<Path>>()
        for (dir in seeds.sortedBy { it.toString() }) {
            checkCanceled()
            if (dir in handled) continue
            var eff: Effective? = null
            var key = dir
            var members = setOf(dir)
            try {
                eff = effective(dir)
                val work = eff.work
                val moduleRoot = eff.module
                if (work != null) {
                    manifests.add(work); manifests.add(work.resolveSibling(work.fileName.toString() + ".sum")); watch.add(requireNotNull(work.parent))
                    val actualMembers = knownWork.getOrPut(work) { workspaceMembers(dir, work) }
                    watch.addAll(actualMembers)
                    // A nested module outside use is not silently treated as a workspace member.
                    // Go's actual environment decides whether commands can run there.
                    if (moduleRoot == null || moduleRoot in actualMembers) {
                        key = work; members = actualMembers
                        if (key in results) { handled.addAll(members); continue }
                    } else {
                        key = moduleRoot
                        members = setOf(moduleRoot)
                        results[key] = GoResolutionContext(key, work, members, eff.toolchain, emptyList(),
                            listOf("Module is outside the active workspace. Add it with go work use or select GOWORK=off."), GoResolutionStatus.FAILED, false)
                        if (work !in results && actualMembers.isNotEmpty()) {
                            val workspace = resolveContext(work, eff, actualMembers)
                            results[work] = workspace; handled.addAll(actualMembers)
                            watch.addAll(workspace.dependencies.mapNotNull { it.root })
                        }
                        continue
                    }
                } else if (moduleRoot != null) {
                    key = moduleRoot; members = setOf(moduleRoot)
                } else {
                    results[key] = GoResolutionContext(key, null, emptySet(), eff.toolchain, emptyList(), effectiveEnvironment = eff.environment)
                    continue
                }
                watch.addAll(members)
                handled.addAll(members)
                results[key] = resolveContext(key, eff, members)
                watch.addAll(results.getValue(key).dependencies.mapNotNull { dep -> dep.root ?: absolutePath((dep.module.replacement ?: dep.module).dir) })
            } catch (e: GoQueryFailure) {
                results[key] = GoResolutionContext(key, eff?.work, members, eff?.toolchain, emptyList(), listOf(e.message.orEmpty()), GoResolutionStatus.FAILED, false)
            } catch (e: java.io.IOException) {
                results[key] = GoResolutionContext(key, eff?.work, members, eff?.toolchain, emptyList(), listOf("Go metadata could not be read."), GoResolutionStatus.FAILED, false)
            } catch (e: com.google.gson.JsonParseException) {
                results[key] = GoResolutionContext(key, eff?.work, members, eff?.toolchain, emptyList(), listOf("Invalid JSON returned by Go."), GoResolutionStatus.FAILED, false)
            }
        }
        for (context in results.values) for (member in context.members) {
            manifests.add(member.resolve("go.mod")); manifests.add(member.resolve("go.sum"))
        }
        // A disabled or inactive go.work-only directory is not an extra independent module.
        if (results.values.any { it.members.isNotEmpty() }) results.entries.removeIf { (_, c) -> c.workspace == null && c.members.isEmpty() && c.status == GoResolutionStatus.RESOLVED }
        val statuses = results.values.map { it.status }
        val status = when {
            statuses.all { it == GoResolutionStatus.RESOLVED } -> GoResolutionStatus.RESOLVED
            statuses.all { it == GoResolutionStatus.FAILED } -> GoResolutionStatus.FAILED
            else -> GoResolutionStatus.PARTIAL
        }
        return GoProjectSnapshot(results.toMap(), status, watch.toSet(), manifests.toSet())
    }

    private fun resolveContext(key: Path, eff: Effective, members: Set<Path>): GoResolutionContext {
        val errors = mutableListOf<String>()
        val packages = mutableListOf<JsonObject>()
        val vendorRoot = (eff.work?.parent ?: key).resolve("vendor")
        for (member in members) {
            checkCanceled()
            if (!Files.isRegularFile(member.resolve("go.mod"))) { errors.add("Workspace member is missing go.mod: ${member.fileName}"); continue }
            try {
                // Limit JSON fields, but keep the test import graph and the actual Go-selected source locations.
                packages.addAll(objects(runner.run(member, listOf("list", "-deps", "-test", "-json=Dir,ImportPath,Module,Standard") + flags + "./...")))
            } catch (e: GoQueryFailure) { errors.add(e.message.orEmpty()) }
        }
        var vendor = packages.any { p -> absolutePath(p.string("Dir"))?.startsWith(vendorRoot) == true }
        val modules = linkedMapOf<Pair<String, String>, GoListedModule>()
        val mainModules = linkedMapOf<String, GoListedModule>()
        var complete = false
        if (!vendor && members.isNotEmpty()) {
            try {
                // -tags/-race etc are not module-list flags. Preserve only applicable options.
                val moduleFlags = flags.filter { it.startsWith("-mod=") || it.startsWith("-modfile=") }
                for (module in objects(runner.run(members.first(), listOf("list", "-m", "-json") + moduleFlags + "all")).map(::decodeGoModule)) {
                    if (module.main) mainModules[module.dir] = module else modules[module.path to module.version] = module
                }
                complete = true
            } catch (e: GoQueryFailure) {
                if (e.vendorListUnavailable) vendor = true else errors.add(e.message.orEmpty())
            }
        }
        if (vendor && members.isNotEmpty()) {
            // Go permits listing main modules even when the complete module build list is unavailable.
            try {
                val moduleFlags = flags.filter { it.startsWith("-mod=") || it.startsWith("-modfile=") }
                objects(runner.run(members.first(), listOf("list", "-m", "-json") + moduleFlags)).map(::decodeGoModule)
                    .filter { it.main }.forEach { mainModules[it.dir] = it }
            } catch (e: GoQueryFailure) { errors.add(e.message.orEmpty()) }
        }
        if (vendor && !Files.isRegularFile(vendorRoot.resolve("modules.txt"))) errors.add("Selected vendor metadata is missing.")
        val vendorMetadata = if (vendor && Files.isRegularFile(vendorRoot.resolve("modules.txt"))) readGoVendorMetadata(vendorRoot.resolve("modules.txt")) else emptyList()
        // Workspace vendor may list multiple requested versions. Only headers with packages describe selected sources.
        for (entry in vendorMetadata.filter { it.packages.isNotEmpty() }) {
            val module = entry.module
            modules[module.path to module.version] = module
        }
        val groups = packages.mapNotNull { p ->
            val module = p.getAsJsonObject("Module")?.let(::decodeGoModule) ?: return@mapNotNull null
            if (module.main) { mainModules[module.dir] = module; null } else module to p
        }.groupBy { it.first.path to it.first.version }
        for ((id, entries) in groups) {
            val module = entries.first().first
            // Package metadata is authoritative about physical sources; retain indirect marker from build list.
            val listed = modules[id]
            modules[id] = module.copy(indirect = listed?.indirect ?: module.indirect)
        }
        val deps = modules.map { (id, module) ->
            val entries = groups[id].orEmpty()
            val source = module.replacement ?: module
            val sourceDir = absolutePath(source.dir)
            val vendored = if (vendor) runCatching { vendorRoot.resolve(module.path).normalize() }.getOrNull()
                ?.takeIf { it.startsWith(vendorRoot) && Files.isDirectory(it) }?.let(::goPath) else null
            val root = if (vendor) vendored else sourceDir?.takeIf(Files::isDirectory)
            // A vendor entry may contain no package selected by this context; preserve metadata without pretending a source is loaded.
            val kind = when {
                vendor -> GoSourceKind.VENDOR
                module.replacement != null && source.version.isBlank() -> GoSourceKind.LOCAL
                root != null && eff.cache?.let { root.startsWith(it) } == true -> GoSourceKind.CACHE
                else -> null
            }
            val packageDirs = entries.mapNotNull { (_, p) -> absolutePath(p.string("Dir"))?.let { p.string("ImportPath").substringBefore(" [") to it } }.toMap()
            GoResolvedDependency(module, kind, root, packageDirs.keys, packageDirs)
        }
        val status = if (errors.isEmpty()) GoResolutionStatus.RESOLVED else if (packages.isNotEmpty() || complete || deps.isNotEmpty()) GoResolutionStatus.PARTIAL else GoResolutionStatus.FAILED
        return GoResolutionContext(key, eff.work, members, eff.toolchain, deps, errors.toList(), status, complete, mainModules.values.toList(), eff.environment, vendorMetadata, vendor)
    }
}

/** The generated vendor manifest is metadata only. Never use it to decide whether vendor mode is active. */
internal data class GoVendorEntry(val module: GoListedModule, val packages: Set<String>, val explicit: Boolean)
internal fun readGoVendorMetadata(file: Path): List<GoVendorEntry> {
    if (Files.size(file) > 8 * 1024 * 1024) throw GoQueryFailure("Vendor metadata exceeds the size limit.")
    val entries = mutableListOf<GoVendorEntry>()
    var current: GoListedModule? = null
    var packages = linkedSetOf<String>()
    var explicit = false
    fun finish() { current?.let { entries.add(GoVendorEntry(it, packages.toSet(), explicit)) }; current = null; packages = linkedSetOf(); explicit = false }
    for (line in Files.readAllLines(file)) {
        if (line.startsWith("# ")) {
            finish()
            val sides = line.substring(2).split(" => ", limit = 2)
            val original = sides[0].trim().split(Regex("\\s+"), limit = 2)
            if (original.size != 2 || !original[1].startsWith("v")) continue
            val replacement = sides.getOrNull(1)?.trim()?.let { target ->
                val fields = target.split(Regex("\\s+")); if (fields.size == 2 && fields[1].startsWith("v")) GoListedModule(fields[0], fields[1], "")
                else GoListedModule(target, "", "")
            }
            current = GoListedModule(original[0], original[1], "", replacement = replacement)
        } else if (line.startsWith("## ")) {
            if (current != null) explicit = line.substring(3).split(';').any { it.trim() == "explicit" }
        } else if (current != null && line.isNotBlank() && !line.startsWith("#")) packages.add(line.trim())
    }
    finish()
    return entries
}

/** Retain failed observations only by the same context identity. Stale data is not routed as current. */
internal fun retainStaleGoContexts(next: GoProjectSnapshot, previous: GoProjectSnapshot): GoProjectSnapshot = next.copy(
    contexts = next.contexts.mapValues { (key, context) ->
        val old = previous.contexts[key]
        if (context.status == GoResolutionStatus.FAILED && old != null && old.members == context.members)
            context.copy(dependencies = old.dependencies, status = GoResolutionStatus.STALE, completeBuildList = false)
        else context
    }
)

/** Platform libraries are project-wide; preserve actual context identity in the snapshot.
 * Include only current physical sources. Labels are stable and cannot collide across roots. */
internal fun projectedRoots(snapshot: GoProjectSnapshot, configuredHome: Path?): List<GoDependencyRoot> {
    val roots = mutableListOf<GoDependencyRoot>()
    val effective = snapshot.contexts.values.filter { it.status != GoResolutionStatus.STALE }.mapNotNull { it.toolchain?.let { tool -> tool.root?.resolve("src")?.let { path -> tool.version to path } } }.distinct()
    for ((version, path) in effective) roots.add(GoDependencyRoot("Go $version standard library", path, standard = true))
    if (effective.isEmpty() && configuredHome != null) roots.add(GoDependencyRoot("Configured Go SDK sources (effective toolchain unresolved)", configuredHome.resolve("src"), standard = true))
    for (context in snapshot.currentContexts) {
        for (dep in context.dependencies) {
            val path = dep.root ?: continue
            val kind = dep.source ?: continue
            val m = dep.module
            val name = m.path + m.version.takeIf(String::isNotBlank)?.let { "@$it" }.orEmpty()
            val label = when (kind) {
                GoSourceKind.VENDOR -> "$name [vendor]"
                GoSourceKind.LOCAL -> "$name [local]"
                else -> name + m.replacement?.let { " => ${it.path}@${it.version}" }.orEmpty()
            }
            roots.add(GoDependencyRoot(label, path, vendored = kind == GoSourceKind.VENDOR))
        }
        context.members.forEach { roots.add(GoDependencyRoot("Workspace module ${it.fileName}", it)) }
    }
    val unique = roots.distinctBy { it.directory }.sortedWith(compareBy({ it.label }, { it.directory.toString() }))
    val duplicates = unique.groupingBy { it.label }.eachCount()
    return unique.map { if (duplicates.getValue(it.label) == 1) it else it.copy(label = "${it.label} [${it.directory}]") }
}
