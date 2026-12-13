package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

/** Filesystem-only SDK selection regression checks. No process or network access. */
object GoSdkHomeChecks {
    @JvmStatic fun main(args: Array<String>) {
        ownership()
        val dir = Files.createTempDirectory("go-sdk-home-check-")
        try {
            val suffix = if (System.getProperty("os.name").startsWith("Windows", true)) ".exe" else ""
            fun install(root: Path, sources: Boolean = true): Path {
                Files.createDirectories(root.resolve("bin"))
                if (sources) Files.createDirectories(root.resolve("src"))
                val binary = Files.createFile(root.resolve("bin/go$suffix"))
                binary.toFile().setExecutable(true)
                return binary
            }
            val selected = install(dir.resolve("Go SDK"))
            val other = install(dir.resolve("Other Go"))
            val incomplete = install(dir.resolve("Incomplete Go"), false)
            check(resolveGoSdkHome(selected, other.parent.parent, suffix)?.let { Files.isSameFile(it, selected.parent.parent) } == true)
            check(resolveGoSdkHome(other, selected.parent.parent, suffix)?.let { Files.isSameFile(it, other.parent.parent) } == true)
            check(goSameSdkHome(selected.parent.parent, selected.parent.parent.resolve(".")))
            check(!goSameSdkHome(selected.parent.parent, other.parent.parent))
            val alias = dir.resolve("alias")
            if (runCatching { Files.createSymbolicLink(alias, selected.parent.parent); true }.getOrDefault(false)) {
                check(goSameSdkHome(alias, selected.parent.parent))
                check(!goSameSdkHome(alias, other.parent.parent))
            }
            check(resolveGoSdkHome(incomplete, other.parent.parent, suffix) == null)
            check(resolveGoSdkHome(dir.resolve("missing/go$suffix"), other.parent.parent, suffix) == null)
            println("Go SDK home checks PASS")
        } finally { dir.toFile().deleteRecursively() }
    }

    private fun ownership() {
        data class Copy(val name: String = "Go")
        val detached = GoStagedOwnership<Copy>()
        val live = Copy()
        val unused = Copy()
        val rejected = Copy()
        val wrapped = Copy()
        val disposed = Copy()
        val uncertain = Copy()
        listOf(live, unused, rejected, wrapped, uncertain).forEach { detached.track(it) }
        val mark = detached.track(disposed)
        detached.submit(live, { error("no lookup on success") }) {}
        check(runCatching { detached.submit(rejected, { false }) { error("rejected") } }.isFailure)
        check(runCatching { detached.submit(wrapped, { true }) { error("already published") } }.isFailure)
        check(runCatching { detached.submit(uncertain, { error("lookup") }) { error("publish") } }.isFailure)
        check(runCatching { detached.submit(disposed, { false }) { mark(); error("disposed by platform") } }.isFailure)
        val released = mutableListOf<Copy>()
        repeat(2) { detached.close { released.add(it) } }
        check(released.size == 2 && released.any { it === unused } && released.any { it === rejected })
    }
}
