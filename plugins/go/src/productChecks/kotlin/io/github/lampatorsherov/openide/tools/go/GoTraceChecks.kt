package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object GoTraceChecks {
    @JvmStatic fun main(args: Array<String>) {
        if (args.firstOrNull() == "reopen") {
            // ProcessBuilder sets the Unicode working directory directly. On Windows
            // the Java launcher can replace Ω in command-line arguments with '?'.
            check(args.size == 1)
            val root = Path.of("").toRealPath()
            check("Ω" in root.fileName.toString())
            val traces = GoTraceStore(root.resolve("history"))
            val entry = traces.list().single()
            check(traces.read(entry.id).contentEquals(Files.readAllBytes(root.resolve("copy.trace"))))
            val profiles = GoProfileStore(root.resolve("profiles"))
            check(profiles.list().map {
                val data = profiles.read(it.id)
                check(data.origin == it.origin && data.origin?.id == entry.id)
                requireNotNull(data.origin).kind
            }.toSet() == GoTraceProfile.entries.toSet())
            return
        }
        // GoProductChecks runs the pure suite once. The Host CLI task owns only SDK checks.
        if (args.isNotEmpty()) return cli(Path.of(args.single()))
        val head = "M=-1 P=-1 G=-1 Sync Time=11 N=1\n"
        val body = "M=8 P=2 G=3 StateTransition Time=12 GoID=3 Running->Waiting Reason=\"chan receive\"\n" +
            "TransitionStack=\n\tworker @ 0x1\n\t\tC:\\src dir\\main.go:123\n\nStack=\n\tcall @ 0x2\n\t\t/a.go:9\n\n" +
            "M=8 P=2 G=3 Log Time=13 Task=1 Category=\"\\\" Message=\\\"\" Message=\"\\x09\\u03a9\\U0001f600\\\\\\n\"\n"
        val tail = "M=-1 P=-1 G=-1 Sync Time=14 N=2\n"
        fun parse(s: String) = goTraceEvents(s.byteInputStream())
        val valid = head + body + tail
        val events = parse(valid)
        check(events[1].transitionStack.single() == GoTraceFrame("worker", "C:\\src dir\\main.go", 123))
        check(events[1].stack.single().line == 9 && events[1].strings.single() == "chan receive")
        check(events[2].strings == listOf("\" Message=\"", "\tΩ😀\\\n"))
        for (bad in listOf(body + tail, head + body, valid.replace("N=2", "N=4"), valid.replace("Time=13", "Time=9"),
                valid.replace("Log ", "Unknown "), valid.replace("\\x09", "\\q"), valid.replace("0x1", "x1"),
                valid.replace("Reason=", "Change="), head + "a".repeat(65537) + tail, head + tail)) {
            check(runCatching { parse(bad) }.isFailure)
        }
        check(!goSinglePackageTarget(listOf("./...")) && !goSinglePackageTarget(listOf(".", "./app")))
        for (flags in listOf("-test.trace=other", "--trace=other", "-fuzz=F", "-outputdir=x", "-exec=x", "-o=x", "-cpuprofile=x")) {
            check(runCatching { validateGoProfileFlags(goEffectiveFlagList(flags)) }.isFailure)
        }
        check(runCatching { GoApplicationProfile("-trace").arguments(listOf("--trace=x"), Path.of("out")) }.isFailure)
        timeline()
    }

    private fun timeline() {
        val events = goTraceEvents("""
            M=-1 P=-1 G=-1 Sync Time=10 N=1 Trace=11 Mono=12 Wall=2026-01-01T00:00:00Z
            M=2 P=-1 G=-1 StateTransition Time=11 ProcID=3 Undetermined->Running Reason=""
            M=2 P=3 G=7 RegionBegin Time=12 Task=1 Type="outer"
            M=2 P=3 G=7 RegionBegin Time=13 Task=1 Type="inner"
            M=2 P=3 G=7 StateTransition Time=16 GoID=7 Running->Waiting Reason="chan receive"
            M=2 P=3 G=8 StateTransition Time=25 GoID=7 Waiting->Runnable Reason=""
            M=2 P=3 G=-1 StateTransition Time=26 GoID=7 Runnable->Running Reason=""
            M=2 P=3 G=7 RegionEnd Time=29 Task=1 Type="inner"
            M=2 P=3 G=7 RegionEnd Time=30 Task=1 Type="outer"
            M=2 P=3 G=7 StateTransition Time=31 GoID=7 Running->Syscall Reason=""
            M=2 P=3 G=-1 StateTransition Time=32 ProcID=3 Running->Idle Reason=""
            M=2 P=4 G=-1 RangeActive Time=33 Name="GC concurrent mark phase" Scope=None
            M=2 P=4 G=-1 RangeEnd Time=34 Name="GC concurrent mark phase" Scope=None Attributes=[]
            M=-1 P=-1 G=-1 Sync Time=35 N=2
        """.trimIndent().plus("\n").byteInputStream())
        check(goTraceRulerText(1_000_000_001, 1) == "1.000000001 s")
        check(goTraceRulerText(1_000_001_000, 1000) == "1.000001 s")
        val duplicate = GoTraceFrame("wait", "/test.go", 9)
        events[4].stack = listOf(duplicate)
        events[4].transitionStack = listOf(duplicate.copy())
        val index = GoTraceTimeline.build(events)
        check(index.length == 25L && index.recordedMillis == 1767225600000L)
        val g = index.filter(7L, null).single { it.label == "G7" }
        check(g.spans.map { it.duration } == listOf(9L, 1L, 5L, null))
        check(g.spans[0].distinctEventStack.isEmpty() && events[4].transitionStack.single() == duplicate)
        check(g.spans[0].start == 6L && g.spans[1].event.goroutine == 8L && g.spans[1].event.stack.isEmpty())
        check(g.spans.last().state == "Syscall" && g.firstVisible(17) == 2)
        check(index.filter(8L, "Runnable").isEmpty())
        check(index.filter(7L, "Region").map { it.spans.single().duration } == listOf(18L, 16L))
        check(index.filter(null, "GC").single().spans.single().duration == null)
        check(index.rows.single { it.label == "P3" }.spans.first().duration == null)
        val large = List(100_000) { i ->
            val transition = if (i % 2 == 0) "Running->Waiting" else "Waiting->Running"
            GoTraceEvent(2, 3, 7, "StateTransition", i.toLong(), "GoID=7 $transition Reason=\"\"", listOf(""))
        }
        var rounds = 0
        check(runCatching { GoTraceTimeline.build(large) { if (++rounds == 4) throw CancellationException() } }
            .exceptionOrNull() is CancellationException)
        val many = GoTraceTimeline.build(large)
        check(many.rows.single().firstVisible(99_990) == 99_989)
        check(many.filter(7, "Waiting").single().spans.size == 50_000)
        check(runCatching { many.filter(7, "Waiting") { throw CancellationException() } }
            .exceptionOrNull() is CancellationException)
        val cursor = GoTraceCursor(many.rows)
        check(cursor.horizontal(1, false) == null && cursor.index == 0)
        check(cursor.horizontal(1, true) == 0L..2L && cursor.index == 1)
        check(cursor.horizontal(1, true) == 0L..3L && cursor.index == 2)
        check(cursor.horizontal(-1, true) == 0L..2L)
        check(cursor.horizontal(1, false) == null && cursor.horizontal(-1, true) == 1L..3L)
        cursor.pick(0, 99_999)
        check(cursor.horizontal(1, true) == null && cursor.index == 99_999)
        fun span(start: Long, end: Long) = GoTraceSpan(events.first(), start, "Task", "test", null, true).apply { finish(end) }
        val dense = GoTraceRow("markers", listOf(span(5, 5), span(5, 5), span(5, 7)))
        val lanes = GoTraceCursor(listOf(dense, GoTraceRow("gap", listOf(span(0, 2), span(9, 12))), g))
        lanes.horizontal(1, false)
        check(lanes.span === dense.spans[0])
        lanes.horizontal(1, false)
        check(lanes.span === dense.spans[1])
        lanes.vertical(1)
        check(lanes.row == 1 && lanes.index == 0)
        lanes.vertical(1)
        check(lanes.span === g.spans.first())
        lanes.pick(2, 1)
        lanes.vertical(-1)
        check(lanes.row == 1 && lanes.index == 1)
        lanes.vertical(1)
        check(lanes.span === g.spans[1])
        val empty = GoTraceCursor(index.filter(8L, "Runnable"))
        empty.vertical(1)
        check(empty.horizontal(-1, true) == null && empty.span == null)
        println("B4.4 trace lane, range and dense event selection PASS")
        println("Go trace timeline bounds, filtering, selection index and cancellation PASS")
    }

    private fun profileLimits(root: Path, trace: GoTrace, sdk: GoInvocation, run: (List<String>) -> Path) {
        // Stand in for a noisy, failing or blocked SDK only after the real CLI comparisons.
        val source = root.resolve("adapter.go")
        val binary = root.resolve("adapter" + GoHost.current().executableSuffix)
        Files.writeString(source, """
            package main
            import ("bytes"; "os"; "time")
            func main() {
                if len(os.Args)!=5 || os.Args[1]!="tool" || os.Args[2]!="trace" { os.Exit(2) }
                a, err := os.ReadFile(os.Args[4]); if err != nil { panic(err) }
                b, err := os.ReadFile("copy.trace"); if err != nil || !bytes.Equal(a,b) { panic("snapshot") }
                if err := os.WriteFile("input-path", []byte(os.Args[4]), 0600); err != nil { panic(err) }
                p, err := os.ReadFile("sync.pb"); if err != nil { panic(err) }
                switch os.Getenv("MODE") {
                case "stdout": os.Stdout.Write(make([]byte, (32<<20)+1))
                case "stderr": os.Stderr.Write(make([]byte, 65537)); os.Stdout.Write(p)
                case "fail": os.Stdout.Write(p); os.Exit(1)
                case "cancel": time.Sleep(time.Minute)
                default: os.Stderr.WriteString("diagnostic"); os.Stdout.Write(p)
                }
            }
        """.trimIndent())
        run(listOf(sdk.executable, "build", "-o", binary.toString(), source.toString()))
        val marker = root.resolve("input-path")
        for (mode in listOf("ok", "fail", "stdout", "stderr", "cancel")) {
            Files.deleteIfExists(marker)
            val fake = sdk.copy(executable = binary.toString(), environment = sdk.environment + ("MODE" to mode))
            val result = runCatching {
                trace.profile(GoTraceProfile.SYNC, fake, root) {
                    if (mode == "cancel" && Files.exists(marker) && Files.size(marker) > 0) throw CancellationException()
                }
            }
            val path = Path.of(Files.readString(marker))
            check(path.fileName.toString() == "input.trace" && Files.notExists(path.parent))
            when (mode) {
                "ok" -> check(result.getOrThrow().bytes.contentEquals(Files.readAllBytes(root.resolve("sync.pb"))))
                "cancel" -> check(result.exceptionOrNull() is CancellationException)
                "fail" -> check(result.exceptionOrNull() is GoTraceFailure)
                else -> check((result.exceptionOrNull() as? GoTraceFailure)?.problem == GoTraceProblem.LIMIT)
            }
        }
        Files.delete(source)
    }

    private fun derived(root: Path, trace: GoTrace, sdk: GoInvocation, run: (List<String>) -> Path) {
        val original = root.resolve("copy.trace")
        val history = root.resolve("history")
        val store = GoTraceStore(history)
        val profiles = GoProfileStore(root.resolve("profiles"))
        var checks = 0
        check(runCatching { store.save("cancel", trace) { if (++checks == 2) throw CancellationException() } }
            .exceptionOrNull() is CancellationException)
        check(Files.list(history).use { it.count() } == 0L)
        val saved = store.save("test", trace)
        val decoded = GoTrace.decode(saved.id, GoTraceStore(history).read(saved.id), sdk, root) {}
        check(decoded.id == trace.id && decoded.counts == trace.counts)
        val all = GoTraceProfile.entries.associateWith { kind ->
            val profile = decoded.profile(kind, sdk, root)
            val reference = root.resolve("${kind.flag}.pb")
            val process = ProcessBuilder(sdk.executable, "tool", "trace", "-pprof=${kind.flag}", original.toString())
                .directory(root.toFile()).redirectOutput(reference.toFile()).apply { environment().putAll(sdk.environment) }.start()
            try { check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0) }
            finally { goStopBoundedProcess(process) }
            val raw = Files.readAllLines(run(listOf(sdk.executable, "tool", "pprof", "-raw", reference.toString())))
            val start = raw.indexOf("Samples:")
            check(start >= 0 && raw[start + 1].trim() == "contentions/count delay/nanoseconds")
            val samples = raw.subList(start + 2, raw.indexOf("Locations")).map { line ->
                line.substringBefore(':').trim().split(Regex("\\s+")).map(String::toLong)
            }
            check(profile.samples.size == samples.size)
            check(profile.metrics == listOf(GoProfileMetric("contentions", "count", samples.sumOf { it[0] }),
                GoProfileMetric("delay", "nanoseconds", samples.sumOf { it[1] })))
            check(profile.origin?.kind == kind && profile.defaultMetric == "delay")
            val id = profiles.save(kind.flag, profile).id
            val copy = GoProfileStore(root.resolve("profiles")).read(id)
            check(copy.origin == profile.origin && copy.bytes.contentEquals(profile.bytes))
            val metric = compatibleGoMetrics(profile, copy).single { it.name == "delay" }
            check(compareGoProfiles(profile, copy, metric).all { it.flat == 0L && it.cumulative == 0L })
            check(compatibleGoMetrics(profile, GoPprof.read(reference)).isEmpty())
            copy
        }
        profileLimits(root, trace, sdk, run)
        val sync = all.getValue(GoTraceProfile.SYNC)
        check(sync.metrics.last().total > 0 && all.getValue(GoTraceProfile.NET).samples.isEmpty())
        val pair = compatibleGoMetrics(sync, sync).first()
        for (other in all.values.filter { it !== sync }) {
            check(compatibleGoMetrics(sync, other).isEmpty())
            check(runCatching { compareGoProfiles(sync, other, pair) }.isFailure)
        }
        val launcher = Path.of(System.getProperty("java.home"), "bin", "java" + GoHost.current().executableSuffix)
        run(listOf(launcher.toString(), "-cp", System.getProperty("java.class.path"), GoTraceChecks::class.java.name, "reopen"))
        checks = 0
        check(runCatching { trace.profile(GoTraceProfile.SYNC, sdk, root) { if (++checks == 3) throw CancellationException() } }
            .exceptionOrNull() is CancellationException)
        val exported = root.resolve("export.trace")
        exportGoRecording(exported, store.read(saved.id))
        val archive = history.resolve("${saved.id}.gotrace")
        Files.write(archive, Files.readAllBytes(archive).also { it[it.lastIndex] = it.last().inc() })
        check(runCatching { store.read(saved.id) }.isFailure)
        Files.write(archive, byteArrayOf(1))
        check(store.list().single().saved == 0L && runCatching { store.read(saved.id) }.isFailure)
        store.delete(saved.id)
        check(Files.mismatch(original, exported) == -1L && store.list().isEmpty())
        // Count a damaged oversized archive against the byte limit without allocating it.
        Files.newByteChannel(archive, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use {
            it.position(128L * 1024 * 1024 - 1)
            it.write(java.nio.ByteBuffer.wrap(byteArrayOf(1)))
        }
        check(runCatching { store.save("full", decoded) }.isFailure && store.list().size == 1)
        store.delete(saved.id)
        Executors.newFixedThreadPool(4).use { pool ->
            val results = (1..34).map {
                pool.submit<Boolean> {
                    val snapshot = GoTrace.read(original, sdk, root)
                    require(snapshot.problem == null)
                    try { GoTraceStore(history).save("parallel", snapshot); true }
                    catch (_: IllegalArgumentException) { false }
                }
            }
            check(results.count { it.get(60, TimeUnit.SECONDS) } == 32)
        }
        check(store.list().size == 32 && Files.list(history).use { it.count() } == 32L)
        println("Go trace net, sync, syscall, sched CLI totals, comparison, restart and history PASS")
    }

    private fun cli(go: Path) {
        val root = Files.createTempDirectory("Go trace Ω ").toRealPath()
        val sdk = GoInvocation(go.toString(), System.getenv() + mapOf("GOWORK" to "off", "GOFLAGS" to "", "GOTOOLCHAIN" to "local"),
            emptyList(), emptyList())
        fun run(args: List<String>, exit: Int = 0): Path {
            val log = Files.createTempFile(root, "cli", ".log")
            val process = ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).apply {
                environment().putAll(sdk.environment)
            }.start()
            try {
                check(process.waitFor(150, TimeUnit.SECONDS) && process.exitValue() == exit) { Files.readString(log).take(2000) }
            } finally { goStopBoundedProcess(process) }
            return log
        }
        fun read(path: Path) = GoTrace.read(path, sdk, root).also { check(it.problem == null) { it.summary }; GoTraceTimeline.build(it.events) }
        try {
            Files.writeString(root.resolve("go.mod"), "module example.invalid/traces\n\ngo 1.23\n")
            Files.writeString(root.resolve("work_test.go"), """
                package traces
                import ("context"; "time"; "runtime"; "runtime/trace"; "testing")
                // Keep runtime.GC's scheduler loop from dominating the trace on small runners.
                func init() { runtime.GOMAXPROCS(1) }
                func TestRecord(t *testing.T) {
                    ctx, task := trace.NewTask(context.Background(), "task")
                    defer task.End()
                    trace.WithRegion(ctx, "region", func(){ trace.Log(ctx, "a\"b", "Ω\n\\end") })
                    trace.WithRegion(ctx, "blocked", func(){
                        done := make(chan struct{})
                        go func(){ time.Sleep(2*time.Millisecond); close(done) }()
                        <-done
                    })
                    runtime.GC()
                }
                func TestBroken(t *testing.T) { t.Fatal("expected") }
                func BenchmarkRecord(b *testing.B) { for i:=0; i<b.N; i++ { runtime.Gosched() } }
            """.trimIndent())
            val suffix = GoHost.current().executableSuffix
            fun record(options: List<String>, exit: Int): GoTrace {
                val stage = GoBuildArtifact.create(root, "", suffix)
                val result = stage.use {
                    val file = stage.directory.resolve("execution.trace")
                    run(listOf(sdk.executable, "test", "-json", "-trace=$file", "-o", stage.file.toString()) + options, exit)
                    read(file)
                }
                check(!Files.exists(stage.directory))
                return result
            }
            val trace = Executors.newFixedThreadPool(2).use { pool ->
                val test = pool.submit<GoTrace> { record(listOf("-run=^TestRecord$", "work_test.go"), 0) }
                val bench = pool.submit<GoTrace> { record(listOf("-run=^$", "-bench=.", "-benchtime=10x", "."), 0) }
                check(bench.get().events.any { it.kind == "StateTransition" })
                test.get()
            }
            check(trace.events.any { it.kind == "Log" && it.strings == listOf("a\"b", "Ω\n\\end") && it.stack.isNotEmpty() })
            check(trace.events.any { it.kind == "RegionBegin" && it.strings.single() == "region" })
            check(trace.events.any { it.kind == "TaskBegin" && it.strings.single() == "task" })
            check(record(listOf("-run=^TestBroken$", "."), 1).events.isNotEmpty())
            val saved = root.resolve("copy.trace")
            trace.save(saved)
            check(read(saved).bytes.contentEquals(trace.bytes))
            derived(root, trace, sdk) { run(it) }
            val sdkLog = run(listOf(sdk.executable, "tool", "trace", "-d=parsed", saved.toString()))
            val headers = Files.readAllLines(sdkLog).filter { it.startsWith("M=") }
            val model = GoTraceTimeline.build(trace.events)
            fun timestamp(line: String) = line.substringAfter(" Time=").substringBefore(' ').toLong()
            val origin = timestamp(headers.first())
            val begin = headers.single { " RegionBegin " in it && "Type=\"blocked\"" in it }
            val id = begin.substringAfter(" G=").substringBefore(' ').toLong()
            val region = model.filter(id, "Region").flatMap { it.spans }.single { it.title == "blocked" }
            val end = headers.single { " RegionEnd " in it && "Type=\"blocked\"" in it }
            check(region.start == timestamp(begin) - origin && region.duration == timestamp(end) - timestamp(begin))
            val wait = headers.first { " GoID=$id Running->Waiting Reason=\"chan receive\"" in it && timestamp(it) >= timestamp(begin) }
            val wake = headers.first { " GoID=$id Waiting->Runnable " in it && timestamp(it) > timestamp(wait) }
            val row = model.rows.single { it.label == "G$id" }.spans
            val hit = row.indexOfFirst { it.start == timestamp(wait) - origin }
            check(hit >= 0 && row[hit].duration == timestamp(wake) - timestamp(wait) && row[hit + 1].state == "Runnable")
            check(row[hit].event.transitionStack.any { it.file.endsWith("work_test.go") && it.line > 0 })
            check(listOf("GC", "STW", "Task").all { kind -> model.filter(null, kind).any { r -> r.spans.any { it.duration != null } } })
            println("Go trace timeline SDK wait, wake, GC, STW and region PASS")
            check(runCatching { trace.save(saved) }.isFailure && Files.readAllBytes(saved).contentEquals(trace.bytes))
            val bad = root.resolve("bad.trace")
            fun expect(bytes: ByteArray, problem: GoTraceProblem) {
                val result = GoTrace.read(Files.write(bad, bytes), sdk, root)
                check(result.problem == problem && result.events.isEmpty() && result.bytes.contentEquals(bytes)) { result.summary }
            }
            expect(byteArrayOf(), GoTraceProblem.EMPTY)
            expect("garbage".toByteArray(), GoTraceProblem.INVALID)
            expect(trace.bytes.copyOf(100), GoTraceProblem.INCOMPLETE)
            expect(trace.bytes.clone().also { it[5] = 57; it[6] = 57 }, GoTraceProblem.UNSUPPORTED)
            check(GoTrace.read(saved, null, root).problem == GoTraceProblem.SDK)
            var checks = 0
            check(runCatching { GoTrace.read(saved, sdk, root) { if (++checks == 4) throw CancellationException() } }
                .exceptionOrNull() is CancellationException)
            Files.writeString(root.resolve("main.go"), """
                package main
                import ("flag"; "os"; "runtime/trace")
                func main() {
                    out := flag.String("record", "", "path")
                    flag.Parse()
                    if flag.Arg(0) != "two words" { panic("argv") }
                    f, err := os.Create(*out); if err != nil { panic(err) }
                    defer f.Close()
                    if err := trace.Start(f); err != nil { panic(err) }
                    trace.Stop()
                }
            """.trimIndent())
            GoBuildArtifact.create(root, "", suffix).use { stage ->
                run(listOf(sdk.executable, "build", "-o", stage.file.toString(), "main.go"))
                val file = stage.directory.resolve("app.trace")
                run(listOf(stage.fresh().toString()) + GoApplicationProfile("-record").arguments(listOf("two words"), file))
                check(read(file).events.isNotEmpty())
            }
            println("Go trace test/files, benchmark, failure, application, import/export, cancellation and diagnostics passed")
        } finally { root.toFile().deleteRecursively() }
    }
}
