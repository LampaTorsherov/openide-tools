package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

/** UI policy regressions without an IDE, Go processes or network. */
object GoRunUiChecks {
    @JvmStatic fun main(args: Array<String>) {
        check(GoTargetKind.entries.map { it.name } == listOf("PACKAGE", "DIRECTORY", "FILES"))
        check(GoTargetKind.entries.map { it.toString() } == listOf("Package", "Directory", "Files"))
        check(GoTestMode.entries.map { it.name } == listOf("TEST", "BENCHMARK", "FUZZ"))
        check(GoTestMode.entries.map { it.toString() } == listOf("Test", "Benchmark", "Fuzz"))
        check(GoOutputKind.entries.map { it.name } == listOf("FILE", "DIRECTORY"))
        check(GoOutputKind.entries.map { it.toString() } == listOf("File", "Directory"))
        val root = Files.createTempDirectory("go-ui-policy-")
        try {
            val a = root.resolve("a"); val b = root.resolve("b")
            val first = GoPackageChoice("example.invalid/shared", a, a, null)
            val second = first.copy(cwd = b, context = b)
            val workspace = first.copy(workspace = b.resolve("go.work"))
            val sorted = goSortPackageChoices((0..319).reversed().map {
                GoPackageChoice("example.invalid/p${it.toString().padStart(3, '0')}", a, a, null)
            } + listOf(first, first, second, workspace))
            check(sorted.size == 323 && sorted.first().name.endsWith("p000"))
            check(goFilterPackageChoices(sorted, "SHARED").toSet() == setOf(first, second, workspace))
            check(goFilterPackageChoices(sorted, "go.work") == listOf(workspace))
            check(goFilterPackageChoices(sorted, "p319").single().name.endsWith("p319"))
            check(goFilterPackageChoices(sorted, "no-such-package").isEmpty())
            check(goFilterPackageChoices(sorted, "") == sorted)
            val labels = goPackageChoiceLabels(sorted)
            check(listOf(first, second, workspace).map { labels.getValue(it) }.distinct().size == 3)
            check(labels.values.none { root.toString() in it.context })
            check("work: b/go.work" in labels.getValue(workspace).context)
            val host = GoHost.current()
            fun install(home: Path): Path {
                Files.createDirectories(home.resolve("src")); Files.createDirectories(home.resolve("bin"))
                Files.writeString(home.resolve("VERSION"), "go1.27.5\ntime 2026-12-01\n")
                return Files.createFile(home.resolve("bin/go${host.executableSuffix}")).also { it.toFile().setExecutable(true) }
            }
            val launcher = install(a); install(b)
            val path = mapOf("PATH" to a.resolve("bin").toString())
            check(goFindSdkCandidate("", "default", null, path, host) == GoSdkCandidate(a, "go1.27.5", "PATH", false))
            check(goFindSdkCandidate("", "default", b.toString(), emptyMap(), host) == GoSdkCandidate(b, "go1.27.5", "GOROOT", false))
            check(goFindSdkCandidate(launcher.toString(), "Run override", b.toString(), path, host)?.rootConflict == true)
            check(goFindSdkCandidate(root.resolve("missing").toString(), "Run override", null, path, host) == null)
            Files.writeString(a.resolve("VERSION"), "not a version")
            check(goFindSdkCandidate(launcher.toString(), "Run override", null, path, host)?.version == null)
        } finally { root.toFile().deleteRecursively() }
        val sync = GoLibrarySyncState()
        sync.request(true); val pending = sync.revision
        check(sync.cancelOwned(pending) && sync.begin() == null)
        sync.request(true); val active = checkNotNull(sync.begin())
        check(sync.cancelOwned(active.generation) && !sync.current(active)); sync.finish(active)
        sync.request(true); val owned = checkNotNull(sync.begin()); sync.request(false)
        check(!sync.cancelOwned(owned.generation) && sync.hasPending && !sync.current(owned))
        sync.finish(owned); check(checkNotNull(sync.begin()).explicit)
        println("Go Run UI policy checks PASS")
    }
}
