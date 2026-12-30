package io.github.lampatorsherov.openide.tools.go

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

object GoPprofChecks {
    @JvmStatic fun main(args: Array<String>) {
        analysis()
        if (args.isEmpty()) println("B4.4 flame occurrence and zoom bounds PASS")
        fun field(id: Int, bytes: ByteArray) = byteArrayOf((id * 8 + 2).toByte(), bytes.size.toByte()) + bytes
        val head = field(1, byteArrayOf(8, 1, 16, 2)) + field(6, byteArrayOf()) +
            field(6, "cpu".toByteArray()) + field(6, "nanoseconds".toByteArray())
        val sample = field(2, byteArrayOf(8, 1, 16, 42))
        val loc = field(4, byteArrayOf(8, 1))
        val raw = head + sample + loc
        val gz = ByteArrayOutputStream().also { GZIPOutputStream(it).use { stream -> stream.write(raw) } }.toByteArray()
        history(raw, gz)
        for (bytes in listOf(raw, gz)) {
            val result = GoPprof.parse(bytes)
            check(result.bytes.contentEquals(bytes) && result.metrics.single() == GoProfileMetric("cpu", "nanoseconds", 42))
            check(result.samples.single().stack.single() == 1L)
        }
        check(GoPprof.parse(head).samples.isEmpty())
        val packed = field(2, byteArrayOf(10, 2, 1, 1, 18, 1, 5))
        check(GoPprof.parse(head + packed + loc).samples.single().stack.contentEquals(longArrayOf(1, 1)))
        val repeated = head + loc + ByteArrayOutputStream().apply { repeat(8192) { write(sample) } }.toByteArray()
        var calls = 0
        check(runCatching { GoPprof.parse(repeated) { if (++calls == 5) throw InterruptedException() } }
            .exceptionOrNull() is InterruptedException)
        val huge = field(2, byteArrayOf(16) + ByteArray(8) { -1 } + byteArrayOf(127))
        for (bad in listOf(head + sample, raw + loc, head + field(2, byteArrayOf()), raw + huge,
                raw + byteArrayOf(50, 127), raw + byteArrayOf(112, 6), gz.copyOf(gz.size - 1),
                ByteArray(20) { -1 }, byteArrayOf(), "not a profile".toByteArray())) {
            check(runCatching { GoPprof.parse(bad) }.isFailure)
        }
        check(runCatching { GoPprof.parse(gz) { throw InterruptedException() } }.exceptionOrNull() is InterruptedException)
        for (flag in listOf("--cpuprofile=x", "-test.memprofile", "-outputdir=x", "-test.trace=x",
                "--test.blockprofile=x", "-mutexprofile=x", "-coverprofile=x", "-o=x", "-fuzz=x")) {
            check(runCatching { validateGoProfileFlags(listOf(flag)) }.isFailure)
        }
        validateGoProfileFlags(listOf("-benchmem", "-benchtime=1s", "-race", "-timeout=3m"))
        if (args.isEmpty()) println("Go pprof binary profiles and flags PASS")
        else {
            cli(Path.of(args.single()))
            println("Go pprof real CPU, memory, block, mutex and goroutine profiles PASS")
        }
    }

    private fun history(raw: ByteArray, gz: ByteArray) {
        val dir = Files.createTempDirectory("Go history Ω ")
        try {
            val root = dir.resolve("project")
            val store = GoProfileStore(root)
            val flag = GoApplicationProfile("--profile")
            val output = dir.resolve("app.pprof")
            check(flag.arguments(listOf("a b"), output) == listOf("--profile=$output", "a b"))
            check(runCatching { flag.arguments(listOf("-profile=x"), output) }.isFailure)
            for (bad in listOf("", "cpuprofile", "--", "-out=foo", "-cpuprofile other"))
                check(runCatching { GoApplicationProfile(bad) }.isFailure)
            val original = GoPprof.parse(gz)
            check(runCatching { store.save("canceled", original) { throw InterruptedException() } }.isFailure)
            check(store.list().isEmpty())
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            val saved = try {
                (1..8).map { i ->
                    pool.submit<GoProfileEntry> { GoProfileStore(root).save("Capture $i", original) }
                }.map { it.get(10, TimeUnit.SECONDS) }
            } finally { pool.shutdownNow() }
            val reopened = GoProfileStore(root)
            check(reopened.list().toSet() == saved.toSet() && saved.map { it.id }.distinct().size == 8)
            val first = saved.first().id
            val copy = reopened.read(first)
            check(copy.bytes.contentEquals(gz))
            exportGoProfile(output, copy)
            check(runCatching { exportGoProfile(output, GoPprof.parse(raw)) }.isFailure)
            check(Files.readAllBytes(output).contentEquals(gz))
            val path = root.resolve("$first.gopprof")
            Files.write(path, Files.readAllBytes(path).also { it[it.lastIndex] = 0x7f })
            check(runCatching { reopened.read(first) }.isFailure)
            reopened.delete(first)
            check(Files.notExists(path) && Files.exists(output))
            check(runCatching { reopened.read(first) }.isFailure)
            val input = dir.resolve("oversized")
            Files.newByteChannel(input, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use {
                it.position(32L * 1024 * 1024)
                it.write(java.nio.ByteBuffer.wrap(byteArrayOf(1)))
            }
            check(runCatching { GoPprof.read(input) }.isFailure)
            repeat(25) { reopened.save("Capture", original) }
            check(runCatching { reopened.save("Full", original) }.isFailure && reopened.list().size == 32)
            val foreign = dir.resolve("foreign")
            Files.write(foreign, raw)
            if (runCatching { Files.createSymbolicLink(path, foreign) }.isSuccess) {
                check(runCatching { reopened.read(first) }.isFailure && runCatching { reopened.delete(first) }.isFailure)
                check(Files.readAllBytes(foreign).contentEquals(raw))
            }
        } finally { dir.toFile().deleteRecursively() }
    }

    // Go may sample a goroutine without a stack. The CLI includes its weight
    // in the total but has no function row for our synthetic [no stack] node.
    private fun namedLeaf(profile: GoPprof, costs: GoProfileAnalysis): GoProfileCost {
        val noStack = profile.samples.filter { it.stack.isEmpty() }.sumOf { it.values[0] }
        check((costs.hot.singleOrNull { it.name == "[no stack]" }?.flat ?: 0L) == noStack)
        check(costs.hot.sumOf { it.flat } == profile.metrics.first().total)
        val symbols = profile.functions.values.mapTo(hashSetOf()) { it.name }
        return costs.hot.first { it.flat != 0L && it.name in symbols }
    }

    private fun analysis() {
        val functions = mapOf(1L to GoProfileFunction("entry", "demo/main.go", 2),
            2L to GoProfileFunction("visit", "demo/file.go", 4), 3L to GoProfileFunction("inline", "demo/file.go", 6))
        val locations = mapOf(
            1L to GoProfileLocation(1, 0, listOf(GoProfileFrame(1, 3, 0))),
            2L to GoProfileLocation(1, 0, listOf(GoProfileFrame(2, 5, 0))),
            3L to GoProfileLocation(1, 0, listOf(GoProfileFrame(3, 7, 0), GoProfileFrame(2, 9, 0))),
            4L to GoProfileLocation(1, 17, emptyList()))
        fun fixture(vararg samples: GoProfileSample) = GoPprof(byteArrayOf(),
            listOf(GoProfileMetric("cpu", "nanoseconds", 10), GoProfileMetric("delta", "bytes", -1)),
            samples.toList(), locations, functions, 0, "cpu")
        val partial = fixture(GoProfileSample(longArrayOf(), longArrayOf(7, 0)),
            GoProfileSample(longArrayOf(2, 1), longArrayOf(3, -1)))
        val partialCosts = GoProfileAnalysis.build(partial, 0)
        check(partialCosts.hot.first().name == "[no stack]" && namedLeaf(partial, partialCosts).name == "visit")
        val profile = fixture(GoProfileSample(longArrayOf(3, 2, 1), longArrayOf(6, -4)),
            GoProfileSample(longArrayOf(2, 1), longArrayOf(3, 3)), GoProfileSample(longArrayOf(4), longArrayOf(1, 0)))
        fun compareSample(name: String, unit: String, index: Long, value: Long) = GoPprof(byteArrayOf(),
            listOf(GoProfileMetric(name, unit, value)), listOf(GoProfileSample(longArrayOf(index), longArrayOf(value))),
            locations, functions, 0, name)
        val before = compareSample("cpu", "nanoseconds", 2, 8)
        val metric = compatibleGoMetrics(before, profile).single()
        val diff = compareGoProfiles(before, profile, metric)
        check(diff.single { it.name == "visit" }.let { it.flat == -5L && it.cumulative == 1L })
        check(diff.single { it.name == "inline" }.flat == 6L)
        check(compareGoProfiles(profile, before, compatibleGoMetrics(profile, before).single()).single { it.name == "inline" }.flat == -6L)
        check(compatibleGoMetrics(before, compareSample("cpu", "seconds", 1, 0)).isEmpty())
        check(compatibleGoMetrics(before, compareSample("wall", "nanoseconds", 1, 0)).isEmpty())
        val max = compareSample("cpu", "nanoseconds", 2, Long.MAX_VALUE)
        val neg = compareSample("cpu", "nanoseconds", 2, -1)
        check(runCatching { compareGoProfiles(neg, max, metric) }.exceptionOrNull() is ArithmeticException)
        check(runCatching { compareGoProfiles(before, profile, metric) { throw InterruptedException() } }.isFailure)
        val result = GoProfileAnalysis.build(profile, 0)
        check(result.hot.sumOf { it.flat } == 10L && result.depth == 4)
        val visit = result.hot.single { it.name == "visit" }
        check(visit.cumulative == 9L && visit.flat == 3L && visit.site == GoProfileSite("demo/file.go", 5))
        val outer = result.root.children.getValue("entry").children.getValue("visit")
        check(outer.cumulative == 9L && outer.flat == 3L)
        val inner = outer.children.getValue("visit")
        check(inner.cumulative == 6L && inner.children.getValue("inline").flat == 6L)
        check(result.hot.single { it.name.startsWith("[location") }.site == null)
        val flame = goFlameRows(result.root)
        check(flame.size == 5 && flame[1].first().right == 0.9 && flame.last().single().right == 0.6)
        check(goFlameRows(inner).last().single().right == 1.0)
        val base = flame.first().single()
        val entry = requireNotNull(base.firstChild)
        val recursive = requireNotNull(entry.firstChild)
        val deeper = requireNotNull(recursive.firstChild)
        check(recursive.cost === outer && deeper.cost === inner && deeper.parent === recursive)
        check(deeper.level == 3 && deeper.firstChild?.cost?.flat == 6L)
        val adjacent = requireNotNull(entry.neighbor(flame, base, 1))
        check(adjacent.neighbor(flame, base, -1) === entry && adjacent.neighbor(flame, base, 1) == null)
        check(entry.neighbor(flame, entry, 1) == null && recursive.neighbor(flame, entry, -1) == null)
        check(goFlameRows(GoProfileCost("empty")).isEmpty())
        val crowded = GoProfileCost("crowded")
        repeat(2000) { i ->
            crowded.add(i, 1L, false, null)
            crowded.children[i.toString()] = GoProfileCost(i.toString(), crowded).apply { add(i, 1L, true, null) }
        }
        val bars = goFlameRows(crowded)
        check(bars[1][0].neighbor(bars, bars[0].single(), 1) === bars[1][1])

        val signed = GoProfileAnalysis.build(profile, 1)
        check(signed.signed && signed.root.mass == 7.0 && signed.root.cumulative == -1L)
        check(GoProfileAnalysis.build(fixture(), 0).hot.isEmpty())
        fun one(value: Long) = GoProfileSample(longArrayOf(1), longArrayOf(value))
        check(runCatching { GoProfileAnalysis.build(fixture(one(Long.MAX_VALUE), one(1)), 0) }.exceptionOrNull() is ArithmeticException)
        val deep = fixture(GoProfileSample(LongArray(1025) { 2L }, longArrayOf(1)))
        check(runCatching { GoProfileAnalysis.build(deep, 0) }.isFailure)
        check(runCatching { GoProfileAnalysis.build(profile, 0) { throw InterruptedException() } }.exceptionOrNull() is InterruptedException)
        val dir = Path.of("fixture").toAbsolutePath()
        fun context(path: Path) = GoResolutionContext(path, null, setOf(path), null, emptyList(), emptyList(),
            mainPackages = mapOf("demo" to path), mainSourceFiles = mapOf(path to setOf("work_test.go")))
        val snapshot = GoProjectSnapshot(mapOf(dir to context(dir)))
        val source = dir.resolve("work_test.go")
        check(goProfileSource(snapshot, source.toString()) == source)
        check(goProfileSource(snapshot, "demo/work_test.go") == source)
        check(goProfileSource(snapshot, "../demo/work_test.go") == null)
        check(goProfileSource(snapshot, "work_test.go") == null)
        val sdk = dir.resolve("sdk")
        val sdkSource = sdk.resolve("src/runtime/proc.go")
        val withSdk = GoProjectSnapshot(mapOf(dir to context(dir).copy(toolchain = GoEffectiveToolchain("go1.27.5", sdk, "local"))))
        check(goProfileSource(withSdk, sdkSource.toString()) == sdkSource)
        check(goProfileSource(snapshot, sdkSource.toString()) == null)
        check(goProfileSource(snapshot.stale(), source.toString()) == null)
        check(goProfileSource(snapshot.copy(contexts = snapshot.contexts + (dir.parent to context(dir.parent))), "demo/work_test.go") == null)
    }

    private fun cli(go: Path) {
        val root = Files.createTempDirectory("Go profile Ω ").toRealPath()
        try {
            fun run(vararg args: String): String {
                val log = root.resolve("cli.log")
                val builder = ProcessBuilder(listOf(go.toString()) + args).directory(root.toFile())
                    .redirectErrorStream(true).redirectOutput(log.toFile())
                builder.environment().putAll(mapOf("GOWORK" to "off", "GOFLAGS" to "", "GOTOOLCHAIN" to "local"))
                val process = builder.start()
                try {
                    check(process.waitFor(150, TimeUnit.SECONDS) && process.exitValue() == 0) { Files.readString(log).take(2000) }
                    return Files.readString(log)
                } finally { if (process.isAlive) process.destroyForcibly() }
            }
            Files.writeString(root.resolve("go.mod"), "module example.invalid/fixture\n\ngo 1.23\n")
            Files.writeString(root.resolve("work_test.go"), """
                package fixture
                import ("testing"; "runtime/pprof"; "os")
                var sink []byte
                func BenchmarkWork(b *testing.B) {
                    for i := 0; i < b.N; i++ { sink = make([]byte, 1024) }
                }
                func TestStack(t *testing.T) { capture(t, 3) }
                func capture(t *testing.T, depth int) {
                    if depth > 0 { capture(t, depth-1); return }
                    f, err := os.Create("stack.pb.gz")
                    if err != nil { t.Fatal(err) }
                    defer f.Close()
                    if err := pprof.Lookup("goroutine").WriteTo(f, 0); err != nil { t.Fatal(err) }
                }
            """.trimIndent())
            val sentinel = Files.writeString(root.resolve("fixture.test" + GoHost.current().executableSuffix), "user")
            val stage = GoBuildArtifact.create(root, "", GoHost.current().executableSuffix)
            stage.use {
                val flags = GoProfileKind.entries.map { it.option(stage.directory) }
                val log = run("test", "-json", "-bench=^BenchmarkWork$", "-benchtime=300ms", "-o", stage.file.toString(), *flags.toTypedArray(), ".")
                check("BenchmarkWork" in log && Files.readString(sentinel) == "user")
                val binary = stage.fresh()
                for (kind in GoProfileKind.entries) {
                    val path = kind.output(stage.directory)
                    val result = GoPprof.read(path)
                    check(result.metrics.any { it.name == kind.metric })
                    for ((i, metric) in result.metrics.withIndex()) {
                        val view = GoProfileAnalysis.build(result, i)
                        check(view.hot.sumOf { it.flat } == metric.total && view.root.cumulative == metric.total)
                    }
                    if (kind == GoProfileKind.MEMORY) check(result.metrics.size == 4 && result.samples.isNotEmpty())
                    val top = run("tool", "pprof", "-top", "-sample_index=" + kind.metric, binary.toString(), path.toString())
                    check("Type: " + kind.metric in top)
                }
                val goroutines = GoPprof.read(root.resolve("stack.pb.gz"))
                val top = run("tool", "pprof", "-top", "-nodecount=0", "-nodefraction=0", binary.toString(), root.resolve("stack.pb.gz").toString())
                val costs = GoProfileAnalysis.build(goroutines, 0)
                val leaf = namedLeaf(goroutines, costs)
                val topLeaf = top.lineSequence().map { it.trim().split(Regex("""\s+""")) }.single { it.getOrNull(5) == leaf.name }
                check(topLeaf[0].toLong() == leaf.flat && topLeaf[3].toLong() == leaf.cumulative)
                for (symbol in listOf("capture", "TestStack", "runtime/pprof.writeGoroutine")) {
                    val name = if ('/' in symbol) symbol else "example.invalid/fixture.$symbol"
                    val row = costs.hot.single { it.name == name }
                    val cells = top.lineSequence().map { it.trim().split(Regex("""\s+""")) }.single { it.getOrNull(5) == name }
                    check(cells[0].toLong() == row.flat && cells[3].toLong() == row.cumulative)
                }
                check(goFlameRows(costs.root).flatten().count { it.cost.name.endsWith(".capture") } >= 4)
                check(goroutines.metrics.single().name == "goroutine" && goroutines.functions.values.any { it.name.endsWith(".TestStack") })
            }
            check(!Files.exists(stage.directory))
        } finally { Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) } }
    }
}
