package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonStreamParser
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal enum class GoResolutionStatus { NOT_RESOLVED, RESOLVING, RESOLVED, PARTIAL, FAILED, STALE }
internal data class GoEffectiveToolchain(val version: String, val root: Path?, val policy: String)
internal data class GoResolvedDependency(val module: GoListedModule, val source: GoSourceKind?, val root: Path?,
                                         val packages: Set<String> = emptySet(), val packageDirectories: Map<String, Path> = emptyMap())
internal data class GoWorkspaceUse(val diskPath: String, val root: Path)
internal data class GoWorkspaceReplacement(val oldPath: String, val oldVersion: String, val newPath: String, val newVersion: String)
private data class GoWorkspaceObservation(val uses: List<GoWorkspaceUse>, val replacements: List<GoWorkspaceReplacement>) {
    val members: Set<Path> get() = uses.map { it.root }.toSet()
}
internal data class GoResolutionContext(val key: Path, val workspace: Path?, val members: Set<Path>,
    val toolchain: GoEffectiveToolchain?, val dependencies: List<GoResolvedDependency>,
    val errors: List<String> = emptyList(), val status: GoResolutionStatus = GoResolutionStatus.RESOLVED,
    val completeBuildList: Boolean = true, val mainModules: List<GoListedModule> = emptyList(),
    val effectiveEnvironment: Map<String, String> = emptyMap(), val vendorMetadata: List<GoVendorEntry> = emptyList(),
    val vendorActive: Boolean = false, val diagnostics: List<GoQueryDiagnostic> = emptyList(),
    val workspaceUses: List<GoWorkspaceUse> = emptyList(), val workspaceReplacements: List<GoWorkspaceReplacement> = emptyList(),
    val environmentInputs: Map<String, GoEnvironmentInput> = emptyMap(),
    val mainPackages: Map<String, Path> = emptyMap(), val mainPackageNames: Map<Path, Set<String>> = emptyMap(),
    val mainTestPackages: Set<String> = emptySet(), val mainSourceFiles: Map<Path, Set<String>> = emptyMap(),
    val dependencySourceFiles: Map<Path, Set<String>> = emptyMap()) {
    val editableRoots: Set<Path> get() = members + dependencies.filter { it.source == GoSourceKind.LOCAL }.mapNotNull { it.root }
}
internal enum class GoNativeProjectionStatus { NOT_APPLIED, CURRENT, STALE, FAILED }

internal data class GoProjectSnapshot(val contexts: Map<Path, GoResolutionContext> = emptyMap(),
    val status: GoResolutionStatus = GoResolutionStatus.NOT_RESOLVED, val watchedRoots: Set<Path> = emptySet(),
    val manifests: Set<Path> = emptySet(), val failure: String? = null,
    val diagnosticReport: GoDiagnosticReport = GoDiagnosticReport(emptyList(), 0),
    val nativeProjection: GoNativeProjectionStatus = GoNativeProjectionStatus.NOT_APPLIED,
    val recoveryRoots: Set<Path> = emptySet()) {
    val workspaceRoots: Set<Path> get() = contexts.values.flatMap { it.members }.toSet()
    val currentContexts get() = contexts.values.filter { it.status != GoResolutionStatus.STALE && it.status != GoResolutionStatus.FAILED }
    fun owner(file: Path): Path? = workspaceRoots.filter { file.startsWith(it) }.maxByOrNull { it.nameCount }
    fun stale() = copy(status = GoResolutionStatus.STALE, nativeProjection = GoNativeProjectionStatus.STALE, contexts = contexts.mapValues { (_, v) -> v.copy(status = GoResolutionStatus.STALE) })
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
private fun objects(output: String, allowEmpty: Boolean = false): List<JsonObject> {
    if (output.isBlank()) {
        if (allowEmpty) return emptyList()
        throw com.google.gson.JsonSyntaxException("Missing Go metadata")
    }
    return JsonStreamParser(output).asSequence().map {
        if (!it.isJsonObject) throw com.google.gson.JsonSyntaxException("Expected Go metadata object")
        it.asJsonObject
    }.toList()
}
internal fun decodeGoModule(json: JsonObject): GoListedModule = GoListedModule(json.string("Path"), json.string("Version"), json.string("Dir"),
    json.bool("Main"), json.getAsJsonObject("Replace")?.let(::decodeGoModule), json.bool("Indirect"), json.string("GoVersion"))

/** In explicit GOPATH mode there are no module manifests to discover. */
internal fun discoverGoContexts(roots: Collection<Path>, excludes: Collection<Path>, modulesOff: Boolean = false,
                                checkCanceled: () -> Unit): Set<Path> {
    val found = linkedSetOf<Path>()
    val excluded = excludes.map(::goPath)
    val eligibleRoots = roots.map(::goPath).distinct().filter { root ->
        checkCanceled()
        root.parent != null && Files.isDirectory(root) && excluded.none { root.startsWith(it) }
    }
    if (modulesOff) return eligibleRoots.toSet()
    var visited = 0
    for (root in eligibleRoots) {
        checkCanceled()
        generateSequence(root) { it.parent }.takeWhile { candidate -> excluded.none { candidate.startsWith(it) } }
            .firstOrNull { Files.isRegularFile(it.resolve("go.mod")) }?.let { found.add(it) }
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCanceled()
                if (++visited > 100_000) throw GoQueryFailure("Go project discovery exceeded the directory limit.", diagnostic = GoQueryDiagnostic(dir, GoQueryOperation.OTHER, GoQueryCause.LIMIT))
                if (dir != root && (goIgnoredRelativeDirectory(root.relativize(dir)) || excluded.any { dir.startsWith(it) } ||
                        Files.isDirectory(dir.resolve("cache/download")))) return FileVisitResult.SKIP_SUBTREE
                if (Files.isRegularFile(dir.resolve("go.mod")) || Files.isRegularFile(dir.resolve("go.work"))) found.add(dir)
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult {
                checkCanceled(); throw GoQueryFailure("Go project directory could not be read.", diagnostic = GoQueryDiagnostic(file, GoQueryOperation.OTHER, GoQueryCause.DISCOVERY))
            }
        })
    }
    if (found.isEmpty()) found.addAll(eligibleRoots)
    return found
}

internal class GoQueryFailure(message: String, val vendorListUnavailable: Boolean = false,
                              val diagnostic: GoQueryDiagnostic? = null,
                              val facts: List<GoQueryDiagnostic> = listOfNotNull(diagnostic)) : RuntimeException(message)
internal fun interface GoQueryRunner { fun run(directory: Path, arguments: List<String>): String }

/** An explicit GOPATH project is a subtree of src. Never promote src, a path-list
 * entry, or a discovered ancestor into a recursive package query. */
internal fun goPathProject(dir: Path, environment: Map<String, String>): Boolean {
    if (environment["GO111MODULE"] != "off" || dir.parent == null) return false
    return environment["GOPATH"].orEmpty().split(java.io.File.pathSeparator).any { value ->
        val path = absolutePath(value) ?: return@any false
        val src = goPath(path.resolve("src"))
        src.parent != null && dir != src && dir.startsWith(src)
    }
}

/** Resolves the selected graph using the Go executable, never a competing MVS implementation. */
internal class GoWorkspaceResolver(private val runner: GoQueryRunner, private val flags: List<String>, private val checkCanceled: () -> Unit) {
    private var diagnosticCollector = GoDiagnosticCollector()
    private data class Effective(val module: Path?, val work: Path?, val toolchain: GoEffectiveToolchain, val cache: Path?, val environment: Map<String, String>)
    private fun effective(dir: Path): Effective {
        val keys = listOf("GOMOD", "GOWORK", "GO111MODULE", "GOROOT", "GOVERSION", "GOTOOLCHAIN", "GOMODCACHE", "GOPATH", "GOCACHE",
            "GOOS", "GOARCH", "GOAMD64", "GOARM", "GOARM64", "GO386", "GOMIPS", "GOMIPS64", "GOPPC64", "GORISCV64", "GOWASM",
            "GOEXPERIMENT", "CGO_ENABLED", "CC", "CXX", "CGO_CFLAGS", "CGO_CPPFLAGS", "CGO_CXXFLAGS", "CGO_LDFLAGS", "GOFLAGS",
            "GOPROXY", "GOPRIVATE", "GONOPROXY", "GOSUMDB", "GONOSUMDB", "GOINSECURE", "GOVCS", "GOENV")
        val json = JsonParser.parseString(runner.run(dir, listOf("env", "-json") + keys)).asJsonObject
        val gomod = json.string("GOMOD")
        val module = if (goModuleGraphAbsent(gomod, "")) null else absolutePath(gomod)?.parent
        return Effective(module, absolutePath(json.string("GOWORK")), GoEffectiveToolchain(json.string("GOVERSION"), absolutePath(json.string("GOROOT")), json.string("GOTOOLCHAIN")), absolutePath(json.string("GOMODCACHE")), keys.filter { json.has(it) && !json.get(it).isJsonNull }.associateWith { json.string(it) })
    }
    private fun workspaceObservation(dir: Path, work: Path): GoWorkspaceObservation {
        val json = JsonParser.parseString(runner.run(dir, listOf("work", "edit", "-json", work.toString()))).asJsonObject
        val uses = json.objects("Use").map { entry ->
            val raw = entry.string("DiskPath")
            GoWorkspaceUse(raw, goPath(requireNotNull(work.parent).resolve(raw)))
        }
        val replacements = json.objects("Replace").map { entry ->
            val old = entry.getAsJsonObject("Old"); val new = entry.getAsJsonObject("New")
            GoWorkspaceReplacement(old.string("Path"), old.string("Version"), new.string("Path"), new.string("Version"))
        }
        return GoWorkspaceObservation(uses, replacements)
    }

    fun resolve(seeds: Set<Path>, contentRoots: Collection<Path> = seeds, beforeWorkspaceRead: (Path) -> Unit = {}): GoProjectSnapshot {
        diagnosticCollector = GoDiagnosticCollector()
        val results = linkedMapOf<Path, GoResolutionContext>()
        val watch = seeds.toMutableSet()
        val manifests = linkedSetOf<Path>()
        val handled = hashSetOf<Path>()
        val knownWork = mutableMapOf<Path, GoWorkspaceObservation>()
        for (dir in seeds.sortedBy { it.toString() }) {
            checkCanceled()
            if (dir in handled) continue
            var eff: Effective? = null
            var key = dir
            var members = setOf(dir)
            try {
                eff = effective(dir)
                // A missing ancestor go.work is a precise probe/event identity,
                // never a directory subscription or a recursive discovery root.
                if (eff.environment["GO111MODULE"] != "off" && eff.environment["GOWORK"] != "off")
                    manifests.addAll(goWorkspaceLookupManifests(dir))
                val work = eff.work
                val moduleRoot = eff.module
                if (work != null) {
                    manifests.add(work); manifests.add(work.resolveSibling(work.fileName.toString() + ".sum"))
                    manifests.add(requireNotNull(work.parent).resolve("vendor/modules.txt"))
                    val actualMembers = knownWork.getOrPut(work) {
                        beforeWorkspaceRead(work)
                        workspaceObservation(dir, work)
                    }.members
                    watch.addAll(actualMembers)
                    // A nested module outside use is not silently treated as a workspace member.
                    // Go's actual environment decides whether commands can run there.
                    if (moduleRoot == null || moduleRoot in actualMembers) {
                        key = work; members = actualMembers
                        if (key in results) { handled.addAll(members); continue }
                    } else {
                        key = moduleRoot
                        members = setOf(moduleRoot)
                        val fact = GoQueryDiagnostic(moduleRoot, GoQueryOperation.ENV, GoQueryCause.MANIFEST,
                            parameters = GoCauseParameters(subtype = GoCauseSubtype.WORKSPACE_MEMBER))
                        val retained = listOf(fact).filter { diagnosticCollector.record(key, it) }
                        results[key] = GoResolutionContext(key, work, members, eff.toolchain, emptyList(),
                            listOf("Module is outside the active workspace. Add it with go work use or select GOWORK=off."), GoResolutionStatus.FAILED, false, diagnostics = retained)
                        if (work !in results && actualMembers.isNotEmpty()) {
                            val workspace = resolveContext(work, eff, actualMembers)
                            results[work] = workspace; handled.addAll(actualMembers)
                            watch.addAll(workspace.dependencies.filter { it.source == GoSourceKind.LOCAL }.mapNotNull { it.root })
                        }
                        continue
                    }
                } else if (moduleRoot != null) {
                    key = moduleRoot; members = setOf(moduleRoot)
                } else if (goPathProject(dir, eff.environment) && contentRoots.any { goPath(it) == dir }) {
                    results[dir] = resolveContext(dir, eff, setOf(dir), goPathMode = true)
                    continue
                } else {
                    results[key] = GoResolutionContext(key, null, emptySet(), eff.toolchain, emptyList(), effectiveEnvironment = eff.environment)
                    continue
                }
                watch.addAll(members)
                handled.addAll(members)
                results[key] = resolveContext(key, eff, members)
                watch.addAll(results.getValue(key).dependencies.filter { it.source == GoSourceKind.LOCAL }.mapNotNull { it.root })
            } catch (e: GoQueryFailure) {
                val facts = e.facts.ifEmpty { listOf(GoQueryDiagnostic(dir, GoQueryOperation.OTHER, GoQueryCause.UNKNOWN)) }
                val retained = facts.filter { diagnosticCollector.record(key, it) }
                results[key] = GoResolutionContext(key, eff?.work, members, eff?.toolchain, emptyList(), listOf("Go resolution failed."), GoResolutionStatus.FAILED, false, diagnostics = retained)
            } catch (e: java.io.IOException) {
                val fact = GoQueryDiagnostic(dir, GoQueryOperation.OTHER, GoQueryCause.DISCOVERY)
                results[key] = GoResolutionContext(key, eff?.work, members, eff?.toolchain, emptyList(), listOf("Go metadata could not be read."), GoResolutionStatus.FAILED, false,
                    diagnostics = listOf(fact).filter { diagnosticCollector.record(key, it) })
            } catch (e: com.google.gson.JsonParseException) {
                val fact = GoQueryDiagnostic(dir, GoQueryOperation.OTHER, GoQueryCause.PROTOCOL)
                results[key] = GoResolutionContext(key, eff?.work, members, eff?.toolchain, emptyList(), listOf("Invalid JSON returned by Go."), GoResolutionStatus.FAILED, false,
                    diagnostics = listOf(fact).filter { diagnosticCollector.record(key, it) })
            }
        }
        for ((key, context) in results.toMap()) {
            val work = context.workspace?.let(knownWork::get) ?: continue
            results[key] = context.copy(workspaceUses = work.uses, workspaceReplacements = work.replacements)
        }
        for (context in results.values) {
            if (context.effectiveEnvironment["GO111MODULE"] == "off") continue
            for (member in context.members) {
                manifests.add(member.resolve("go.mod")); manifests.add(member.resolve("go.sum"))
            }
            for (dependency in context.dependencies.filter { it.source == GoSourceKind.LOCAL }) {
                val root = dependency.root ?: absolutePath((dependency.module.replacement ?: dependency.module).dir) ?: continue
                manifests.add(root.resolve("go.mod")); manifests.add(root.resolve("go.sum"))
            }
            if (context.vendorActive) (context.workspace?.parent ?: context.key).resolve("vendor").let(watch::add)
        }
        // A disabled or inactive go.work-only directory is not an extra independent module.
        if (results.values.any { it.members.isNotEmpty() }) results.entries.removeIf { (_, c) -> c.workspace == null && c.members.isEmpty() && c.status == GoResolutionStatus.RESOLVED }
        val statuses = results.values.map { it.status }
        val status = when {
            statuses.all { it == GoResolutionStatus.RESOLVED } -> GoResolutionStatus.RESOLVED
            statuses.all { it == GoResolutionStatus.FAILED } -> GoResolutionStatus.FAILED
            else -> GoResolutionStatus.PARTIAL
        }
        return GoProjectSnapshot(results.toMap(), status, goRecursiveWatchRoots(watch), manifests.toSet(), diagnosticReport = diagnosticCollector.report())
    }

    private fun resolveContext(key: Path, eff: Effective, members: Set<Path>, goPathMode: Boolean = false): GoResolutionContext {
        val errors = mutableListOf<String>()
        val diagnostics = mutableListOf<GoQueryDiagnostic>()
        fun recordFacts(facts: List<GoQueryDiagnostic>) {
            // Errors are only a status marker; typed facts own the detailed observation.
            if (errors.isEmpty()) errors.add("Go resolution contains failed observations.")
            facts.filter { diagnosticCollector.record(key, it) }.forEach(diagnostics::add)
        }
        fun record(e: GoQueryFailure, member: Path, operation: GoQueryOperation) {
            recordFacts(e.facts.ifEmpty { listOf(GoQueryDiagnostic(member, operation, GoQueryCause.UNKNOWN)) })
        }
        val packages = mutableListOf<JsonObject>()
        val vendorRoot = (eff.work?.parent ?: key).resolve("vendor")
        // Never ask Go to recursively enumerate the entire volume because an
        // ancestor happens to contain a go.mod or a workspace uses the root.
        val queryMembers = members.filter { it.parent != null }
        if (queryMembers.size != members.size) recordFacts(listOf(
            GoQueryDiagnostic(key, GoQueryOperation.PACKAGE_LIST, GoQueryCause.LIMIT)))
        for (member in queryMembers) {
            checkCanceled()
            if (!goPathMode && !Files.isRegularFile(member.resolve("go.mod"))) {
                recordFacts(listOf(GoQueryDiagnostic(member, GoQueryOperation.PACKAGE_LIST, GoQueryCause.MISSING_MODULE,
                    parameters = GoCauseParameters(subtype = GoCauseSubtype.WORKSPACE_MANIFEST))))
                continue
            }
            try {
                // Limit JSON fields, but keep the test import graph and the actual Go-selected source locations.
                packages.addAll(objects(runner.run(member, listOf("list", "-deps", "-test", "-json=Dir,ImportPath,Name,Module,Standard,DepOnly,ForTest,Match,GoFiles,CgoFiles,TestGoFiles,XTestGoFiles") + goFlagsFor(GoCommandIntent.PACKAGE_LIST, flags) + "./..."), allowEmpty = true))
            } catch (e: GoQueryFailure) { record(e, member, GoQueryOperation.PACKAGE_LIST) }
        }
        var vendor = !goPathMode && packages.any { p -> absolutePath(p.string("Dir"))?.startsWith(vendorRoot) == true }
        val modules = linkedMapOf<Pair<String, String>, GoListedModule>()
        val mainModules = linkedMapOf<String, GoListedModule>()
        var complete = false
        if (!goPathMode && !vendor && queryMembers.isNotEmpty()) {
            try {
                // -tags/-race etc are not module-list flags. Preserve only applicable options.
                val moduleFlags = goFlagsFor(GoCommandIntent.MODULE_LIST, flags)
                for (module in objects(runner.run(queryMembers.first(), listOf("list", "-m", "-json") + moduleFlags + "all")).map(::decodeGoModule)) {
                    if (module.main) mainModules[module.dir] = module else modules[module.path to module.version] = module
                }
                complete = true
            } catch (e: GoQueryFailure) {
                if (e.vendorListUnavailable) vendor = true else record(e, queryMembers.first(), GoQueryOperation.MODULE_LIST)
            }
        }
        if (vendor && queryMembers.isNotEmpty()) {
            // Go permits listing main modules even when the complete module build list is unavailable.
            try {
                val moduleFlags = goFlagsFor(GoCommandIntent.MODULE_LIST, flags)
                objects(runner.run(queryMembers.first(), listOf("list", "-m", "-json") + moduleFlags)).map(::decodeGoModule)
                    .filter { it.main }.forEach { mainModules[it.dir] = it }
            } catch (e: GoQueryFailure) { record(e, queryMembers.first(), GoQueryOperation.MODULE_LIST) }
        }
        if (vendor && !Files.isRegularFile(vendorRoot.resolve("modules.txt"))) recordFacts(listOf(
            GoQueryDiagnostic(vendorRoot, GoQueryOperation.OTHER, GoQueryCause.VENDOR, parameters = GoCauseParameters(subtype = GoCauseSubtype.VENDOR_METADATA))))
        val vendorMetadata = if (vendor && Files.isRegularFile(vendorRoot.resolve("modules.txt"))) readGoVendorMetadata(vendorRoot.resolve("modules.txt")) else emptyList()
        // Workspace vendor may list multiple requested versions. Only headers with packages describe selected sources.
        for (entry in vendorMetadata.filter { it.packages.isNotEmpty() }) {
            val module = entry.module
            modules[module.path to module.version] = module
        }
        val mainPackages = linkedMapOf<String, Path>()
        val mainPackageNames = linkedMapOf<Path, MutableSet<String>>()
        val mainTestPackages = linkedSetOf<String>()
        val mainSourceFiles = linkedMapOf<Path, MutableSet<String>>()
        val dependencySourceFiles = linkedMapOf<Path, MutableSet<String>>()
        fun collectSources(p: JsonObject, directory: Path, fields: List<String>, target: MutableMap<Path, MutableSet<String>>) {
            for (field in fields) {
                p.get(field)?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { value ->
                    if (value.isJsonPrimitive && value.asJsonPrimitive.isString)
                        target.getOrPut(directory) { linkedSetOf() }.add(value.asString)
                }
            }
        }
        val groups = packages.mapNotNull { p ->
            val module = p.getAsJsonObject("Module")?.let(::decodeGoModule)
            if (goPathMode) {
                val dir = absolutePath(p.string("Dir")) ?: return@mapNotNull null
                if (module != null || p.bool("Standard") || p.bool("DepOnly") || !dir.startsWith(key) ||
                    p.get("Match")?.takeIf { it.isJsonArray }?.asJsonArray?.any() != true) return@mapNotNull null
            } else if (module == null) return@mapNotNull null
            if (goPathMode || module?.main == true) {
                if (module != null) mainModules[module.dir] = module
                val name = p.string("ImportPath")
                // Exclude synthetic test variants; only actual package identities observed by Go.
                if (name.isNotBlank() && " [" !in name && p.string("ForTest").isEmpty() && (!name.endsWith(".test") || p.get("Match")?.takeIf { it.isJsonArray }?.asJsonArray?.size()?.let { it > 0 } == true))
                    absolutePath(p.string("Dir"))?.let { directory ->
                        mainPackages[name] = directory
                        collectSources(p, directory, listOf("GoFiles", "CgoFiles", "TestGoFiles", "XTestGoFiles"), mainSourceFiles)
                        if (listOf("TestGoFiles", "XTestGoFiles").any { p.get(it)?.takeIf { value -> value.isJsonArray }?.asJsonArray?.size()?.let { size -> size > 0 } == true }) mainTestPackages.add(name)
                        val declaredName = p.string("Name")
                        if (goPackageNameValid(declaredName)) mainPackageNames.getOrPut(directory) { linkedSetOf() }.add(declaredName)
                    }
                null
            } else {
                if (p.string("ForTest").isEmpty() && " [" !in p.string("ImportPath")) {
                    absolutePath(p.string("Dir"))?.let { collectSources(p, it, listOf("GoFiles", "CgoFiles"), dependencySourceFiles) }
                }
                requireNotNull(module) to p
            }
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
        return GoResolutionContext(key, eff.work, members, eff.toolchain, deps, errors.toList(), status, complete, mainModules.values.toList(), eff.environment, vendorMetadata, vendor, diagnostics.toList(), mainPackages = mainPackages.toMap(), mainPackageNames = mainPackageNames.mapValues { it.value.toSet() }, mainTestPackages = mainTestPackages.toSet(), mainSourceFiles = mainSourceFiles.mapValues { it.value.toSet() },
            dependencySourceFiles = dependencySourceFiles.mapValues { it.value.toSet() })
    }
}

/** The generated vendor manifest is metadata only. Never use it to decide whether vendor mode is active. */
internal data class GoVendorEntry(val module: GoListedModule, val packages: Set<String>, val explicit: Boolean)
internal fun readGoVendorMetadata(file: Path): List<GoVendorEntry> {
    if (Files.size(file) > 8 * 1024 * 1024) throw GoQueryFailure("Vendor metadata exceeds the size limit.", diagnostic = GoQueryDiagnostic(file.parent, GoQueryOperation.OTHER, GoQueryCause.OUTPUT_LIMIT))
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
internal fun retainStaleGoContexts(next: GoProjectSnapshot, previous: GoProjectSnapshot): GoProjectSnapshot {
    val contexts = next.contexts.mapValues { (key, context) ->
        val old = previous.contexts[key]
        if (context.status == GoResolutionStatus.FAILED && old != null && old.members == context.members &&
            old.status in setOf(GoResolutionStatus.RESOLVED, GoResolutionStatus.PARTIAL, GoResolutionStatus.STALE))
            context.copy(dependencies = old.dependencies, status = GoResolutionStatus.STALE, completeBuildList = false)
        else context
    }
    // Do not turn a missing external replacement into a recursive discovery root.
    // Its previous physical identity (and lexical alias, if known) survives only
    // while the same unresolved context retains that dependency.
    val recovery = contexts.values.filter { it.status == GoResolutionStatus.STALE || it.status == GoResolutionStatus.PARTIAL }
        .flatMap { context -> context.dependencies.filter { it.source == GoSourceKind.LOCAL }.flatMap { dep ->
            listOfNotNull(dep.root, runCatching { Path.of(requireNotNull(dep.module.replacement).dir)
                .takeIf { it.isAbsolute }?.normalize() }.getOrNull())
        } }.toSet()
    return next.copy(contexts = contexts, recoveryRoots = recovery)
}

/** Platform libraries are project-wide; preserve actual context identity in the snapshot.
 * Include only current physical sources. Labels are stable and cannot collide across roots. */
internal fun goProjectionBindings(snapshot: GoProjectSnapshot, configuredHome: Path?,
                                  checkCanceled: () -> Unit = {}): List<GoProjectionBinding> {
    val roots = mutableListOf<GoProjectionBinding>()
    for (context in snapshot.contexts.values.filter { it.status != GoResolutionStatus.STALE }) {
        val tool = context.toolchain ?: continue
        val path = tool.root?.resolve("src") ?: continue
        roots.add(GoProjectionBinding(context.key, GoSourceKind.STANDARD, null,
            GoDependencyRoot("Go ${tool.version} standard library", path, standard = true)))
    }
    if (roots.isEmpty() && configuredHome != null) roots.add(configuredSdkBinding(configuredHome))
    for (context in snapshot.currentContexts) {
        for (dep in context.dependencies) {
            checkCanceled()
            val path = dep.root?.takeIf { it.parent != null } ?: continue
            val kind = dep.source ?: continue
            val m = dep.module
            val name = m.path + m.version.takeIf(String::isNotBlank)?.let { "@$it" }.orEmpty()
            val label = when (kind) {
                GoSourceKind.VENDOR -> "$name [vendor]"
                GoSourceKind.LOCAL -> "$name [local]"
                else -> name + m.replacement?.let { " => ${it.path}@${it.version}" }.orEmpty()
            }
            roots.add(GoProjectionBinding(context.key, kind, m, GoDependencyRoot(label, path, vendored = kind == GoSourceKind.VENDOR), context.workspace))
        }
        // Go reports native directories. Preserve the first match in this context
        // even if a later module uses a different spelling for the same path.
        if (context.members.isEmpty()) continue
        val byDirectory = HashMap<Path, GoListedModule>()
        for (module in context.mainModules) {
            checkCanceled()
            val directory = goAbsoluteHostPath(module.dir)?.normalize() ?: continue
            byDirectory.putIfAbsent(directory, module)
        }
        for (member in context.members) {
            checkCanceled()
            if (member.parent == null) continue
            val module = byDirectory[member.normalize()]
            roots.add(GoProjectionBinding(context.key, GoSourceKind.WORKSPACE, module,
                GoDependencyRoot((module?.path ?: member.fileName.toString()) + " [workspace]", member), context.workspace))
        }
    }
    return roots
}

private fun configuredSdkBinding(home: Path) = GoProjectionBinding(null, GoSourceKind.STANDARD, null,
    GoDependencyRoot("Configured Go SDK sources (effective toolchain unresolved)", home.resolve("src"), standard = true))

/** Prepared once per observation. A registry-only SDK change can replace the
 * provisional root without matching workspace members again. */
internal class GoLibraryPlan private constructor(private val bindings: List<GoProjectionBinding>,
                                                private val home: Path?) {
    val presentations = goLibraryPresentations(bindings)
    private val effectiveSdk = bindings.any { it.source == GoSourceKind.STANDARD && it.context != null }

    fun forSdk(current: Path?): GoLibraryPlan {
        if (current == home || effectiveSdk) return this
        val roots = bindings.filterNot { it.source == GoSourceKind.STANDARD && it.context == null }
        return GoLibraryPlan(listOfNotNull(current?.let(::configuredSdkBinding)) + roots, current)
    }

    companion object {
        fun prepare(snapshot: GoProjectSnapshot, home: Path?, checkCanceled: () -> Unit = {}) =
            GoLibraryPlan(goProjectionBindings(snapshot, home, checkCanceled), home)

        // An invalidated graph retains no effective library bindings.
        val empty = GoLibraryPlan(emptyList(), null)
    }
}

internal fun projectedRoots(snapshot: GoProjectSnapshot, configuredHome: Path?): List<GoDependencyRoot> {
    return goLibraryPresentations(goProjectionBindings(snapshot, configuredHome)).map { it.root }
}
