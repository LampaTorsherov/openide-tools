package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

/** Local SDK selection, process deadlines and child cleanup. No network access. */
object GoSdkHomeChecks {
    @JvmStatic fun main(args: Array<String>) {
        if (args.firstOrNull() == "bounded-child") {
            when (args.getOrNull(1)) {
                "eof" -> { check(System.`in`.read() == -1); print("EOF") }
                "overflow" -> print("x".repeat(16384))
                "hang" -> Thread.sleep(30_000)
                "error" -> kotlin.system.exitProcess(7)
                "spawn" -> {
                    val marker = Path.of(args[2]); val ready = marker.resolveSibling("descendant-ready")
                    val javaBin = Path.of(System.getProperty("java.home"), "bin", "java${GoHost.current().executableSuffix}")
                    val child = ProcessBuilder(javaBin.toString(), "-cp", System.getProperty("java.class.path"),
                        GoSdkHomeChecks::class.java.name, "bounded-child", "descendant", marker.toString())
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                    val deadline = System.nanoTime() + 5_000_000_000L
                    while (!Files.exists(ready) && child.isAlive && System.nanoTime() < deadline) Thread.sleep(25)
                    check(Files.exists(ready)); Thread.sleep(250)
                }
                "descendant" -> {
                    val marker = Path.of(args[2]); Files.createFile(marker.resolveSibling("descendant-ready"))
                    Thread.sleep(2000); Files.createFile(marker)
                }
                else -> error("Unknown fixture")
            }
            return
        }
        ownership()
        boundedDeadline()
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
            boundedProcesses(dir)
            println("Go SDK home checks PASS")
        } finally { dir.toFile().deleteRecursively() }
    }

    private fun boundedDeadline() {
        val timeout = GoBoundedExit(limit = GoBoundedLimit.TIME)
        val overflow = GoBoundedExit(limit = GoBoundedLimit.OUTPUT)
        val slice = 50_000_000L
        val budget = slice + 7
        // Cross the signed nanoTime boundary during the first wait.
        val origin = Long.MAX_VALUE - 10
        val canceled = java.util.concurrent.CancellationException()
        fun finish(at: Long, code: Int? = 7, cancel: Boolean = false, over: Boolean = false): GoBoundedExit {
            var now = origin
            val waits = mutableListOf<Long>()
            val result = goAwaitBoundedExit(java.time.Duration.ofNanos(budget), { now },
                checkCanceled = { if (cancel && waits.size == 2) throw canceled },
                outputExceeded = { over && waits.size == 2 },
                observe = { if (waits.size == 1) now += 4 }) { nanos ->
                waits.add(nanos)
                when (waits.size) {
                    1 -> { now += slice; null }
                    2 -> { now = origin + at; code }
                    else -> error("Unexpected wait beyond the deadline")
                }
            }
            check(waits == listOf(slice, 3L)) { "Unexpected wait requests: $waits" }
            return result
        }
        check(finish(budget - 1) == GoBoundedExit(exitCode = 7))
        check(finish(budget, code = 0) == timeout)
        check(finish(budget + 1) == timeout)
        check(finish(budget, code = null) == timeout)
        check(finish(budget - 1, over = true) == overflow)
        check(finish(budget, code = null, over = true) == overflow)
        check(runCatching { finish(budget - 1, cancel = true) }.exceptionOrNull() === canceled)
        check(runCatching { finish(budget, cancel = true, over = true) }.exceptionOrNull() === canceled)

        fun noWait(nanos: Long, over: Boolean = false): GoBoundedExit {
            var now = 0L
            return goAwaitBoundedExit(java.time.Duration.ofNanos(nanos), { now }, {}, { over }, { now++ }) {
                error("No wait allowed after expiry or overflow")
            }
        }
        check(noWait(0) == timeout)
        check(noWait(1) == timeout)
        check(noWait(slice, over = true) == overflow)
        println("Go bounded process deadline regression PASS")
    }

    private fun boundedProcesses(dir: Path) {
        val javaBin = Path.of(System.getProperty("java.home"), "bin", "java${GoHost.current().executableSuffix}")
        val output = dir.resolve("bounded.txt")
        fun launch(mode: String): Process = ProcessBuilder(javaBin.toString(), "-cp", System.getProperty("java.class.path"),
            GoSdkHomeChecks::class.java.name, "bounded-child", mode, dir.resolve("descendant-marker").toString()).redirectOutput(output.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        fun run(mode: String, timeout: java.time.Duration = java.time.Duration.ofSeconds(10), checkCanceled: () -> Unit = {}): GoBoundedExit {
            val process = launch(mode)
            return try { goWaitBounded(process, timeout, { Files.size(output) > 8192 }, checkCanceled) }
            finally { goStopBoundedProcess(process); check(!process.isAlive) }
        }
        check(run("eof").exitCode == 0 && Files.readString(output) == "EOF")
        check(run("error").exitCode == 7)
        check(run("spawn").exitCode == 0)
        Thread.sleep(2200)
        check(Files.exists(dir.resolve("descendant-ready")) && !Files.exists(dir.resolve("descendant-marker")))
        println("Go bounded process descendant cleanup regression PASS")
        check(run("overflow").limit == GoBoundedLimit.OUTPUT)
        check(run("hang", java.time.Duration.ofMillis(250)).limit == GoBoundedLimit.TIME)
        check(runCatching { run("hang", checkCanceled = { error("cancel") }) }.exceptionOrNull()?.message == "cancel")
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
