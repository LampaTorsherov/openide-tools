package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.nio.file.Path

/** Pure checks for context selection and native console position parsing. */
object GoExecutionDxChecks {
    @JvmStatic fun main(args: Array<String>) {
        val root = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize()
        val dir = root.resolve("app space")
        val active = setOf("z.go", "a.go", "z_test.go", "a_test.go", "inactive.txt")
        check(goTestCounterparts("z.go", active) == listOf("z_test.go", "a_test.go"))
        check(goTestCounterparts("z_test.go", active) == listOf("z.go", "a.go"))
        check(goTestCounterparts("off.go", active).isEmpty())
        val command = "//go:generate go run ./build.go a+b"
        check(goGenerateArgs("package p\n$command\n", 1, "foo.go") ==
            listOf("generate", "-run=^//go:generate go run \\./build\\.go a\\+b$", "./foo.go"))
        for (bad in listOf(" $command", "$command\n$command  ", "//go:generate -command go false", "//go:generate ")) {
            check(runCatching { goGenerateArgs(bad, 0, "foo.go") }.isFailure)
        }
        check(runCatching { goGenerateArgs("//go:generate -command go false\n$command", 1, "foo.go") }.isFailure)
        val reply = com.google.gson.JsonParser.parseString("""{"Packages":[{"TestFiles":[{"URI":"file:///a_test.go",
            "Tests":[{"Name":"Example_b8","Loc":{"uri":"file:///a_test.go","range":{"start":{"line":3}}}},
                     {"Name":"Example_wrong","Loc":{"uri":"file:///b_test.go","range":{"start":{"line":4}}}},
                     {"Name":"Example_b8/sub"},{"Name":"TestFoo"}]}]}]}""")
        check(goPackageExamples(reply) { it == "file:///a_test.go" } == setOf("Example_b8" to 3))
        check(goPackageExamples(reply) { false }.isEmpty())
        check(goPackageExamples(JsonNull.INSTANCE) { true }.isEmpty())
        val lib = root.resolve("lib")
        val app = GoContextPackage("example.invalid/app", dir, dir, null, setOf("main"), true)
        val library = GoContextPackage("example.invalid/lib", lib, lib, null, setOf("lib"), false)
        check(goContextPackage(dir, listOf(app, library), true) == app)
        check(goContextPackage(dir, listOf(app, library), false) == app)
        check(goContextPackage(lib, listOf(app, library), true) == null)
        check(goContextPackage(lib, listOf(app, library), false) == null)
        check(goContextPackage(lib, listOf(library.copy(hasTests = true)), false) != null)
        check(goContextPackage(dir, listOf(app, app), true) == app)
        check(goContextPackage(dir, listOf(app, app.copy(context = root, workspace = root.resolve("go.work"))), true) == null)
        check(goContextPackage(root, listOf(app), false) == null)
        check(goContextPackage(dir, listOf(app.copy(packageNames = setOf("main", "lib"))), true) == null)

        fun position(line: String, path: String, row: Int, column: Int, stack: Boolean = false): GoConsolePosition {
            val result = requireNotNull(goConsolePosition(line)) { line }
            check(result.path == path && result.line == row && result.column == column && result.stack == stack) { result }
            check(line.substring(result.start, result.end).startsWith("$path:${row + 1}"))
            return result
        }
        val relative = position("./main.go:7:2: undefined: missing\n", "./main.go", 6, 1)
        check(goConsolePath(relative, dir) == dir.resolve("main.go"))
        check(goConsolePath(relative, null) == null)
        val absolute = dir.resolve("main.go").toString()
        val stack = position("\t$absolute:20 +0x42\n", absolute, 19, 0, true)
        check(goConsolePath(stack, null) == dir.resolve("main.go"))
        val test = position("    foo_test.go:12: bad value\r\n", "foo_test.go", 11, 0)
        check(goConsolePath(test, dir) == dir.resolve("foo_test.go"))
        position("C:\\work space\\main.go:4:9: error", "C:\\work space\\main.go", 3, 8)
        val trimmed = position("\texample.invalid/app/main.go:21 +0xab", "example.invalid/app/main.go", 20, 0, true)
        check(goConsolePath(trimmed, dir) == null)
        for (invalid in listOf("LOG: started", "main.go:0:2: error", "main.go:1:0: error", "main.go:99999999999999: error",
            "file:///tmp/main.go:1:2: error", "main.go:2:3 no colon", "main.go:2", "main.txt:2: bad"))
            check(goConsolePosition(invalid) == null) { invalid }
        check(goConsoleUtf16Column("a界😀b", 0) == 0)
        check(goConsoleUtf16Column("a界😀b", 4) == 2)
        check(goConsoleUtf16Column("a界😀b", 8) == 4)
        check(goConsoleUtf16Column("a界😀b", 2) == null)
        check(goConsoleUtf16Column("a界😀b", 100) == null)
        // A 400 ms package reload must fit. A subsequent file gets only the remainder.
        val budget = GoTestSourceBudget(0L)
        check(budget.remainingMillis(0L) == 1500)
        check(budget.remainingMillis(400_000_000L) == 1100)
        check(budget.remainingMillis(1_498_900_000L) == 1)
        check(budget.remainingMillis(1_499_000_001L) == 0)
        check(budget.remainingMillis(1_500_000_000L) == 0)
        check(budget.remainingMillis(1_600_000_000L) == 0)
        val first = GoTestIdentity("example.invalid/app", "TestA/a+b.[x]|q")
        val second = GoTestIdentity("example.invalid/app", "TestB/child")
        check(GoTestIdentity.fromUrl(first.url()) == first)
        check(GoTestIdentity.fromUrl("gotest://invalid") == null)
        check(GoTestIdentity.fromUrl("file:///tmp/test.go") == null)
        check(goExactTestPattern(listOf(first.name, second.name)) == "^TestA$/^a\\+b\\.\\[x\\]\\|q$|^TestB$/^child$")
        check(goExactTestPattern(listOf("TestA/child")) == "^TestA$/^child$")
        check(goExactTestPattern(emptyList()) == null)
        check(goExactTestPattern(listOf("TestA\n")) == null)
        check(goFailedTestSelection(listOf(first, second, first.copy(name = "TestA"), first)) == listOf(first, second))
        check(goFailedTestSelection(listOf(first, first.copy(pkg = "other", name = "TestA"))).size == 2)
        val pkgA = GoPickedPackage(first.pkg, dir.toString(), "")
        val pkgB = GoPickedPackage("example.invalid/other", lib.toString(), "")
        val other = GoTestIdentity(pkgB.name, "TestB/child")
        val packages = mapOf(pkgA.name to pkgA, pkgB.name to pkgB)
        val shards = requireNotNull(goTestShards(listOf(first, other), packages))
        check(shards.map { it.pkg } == listOf(pkgA, pkgB))
        check(shards[0].pattern == goExactTestPattern(listOf(first.name)))
        check(shards[1].pattern == "^TestB$/^child$")
        validateGoTestShards(shards, listOf(pkgA.name, pkgB.name), "")
        check(runCatching { validateGoTestShards(shards, listOf(pkgA.name), "") }.isFailure)
        check(runCatching { validateGoTestShards(shards, listOf(pkgA.name, pkgB.name), "TestA") }.isFailure)
        check(goTestShards(listOf(first, other), mapOf(pkgA.name to pkgA)) == null)
        check(goTestTuning("", "").isEmpty())
        check(goTestTuning("08", "1h30m0.5s") == listOf("-count=8", "-timeout=1h30m0.5s"))
        check(goTestTuning("1", "0") == listOf("-count=1", "-timeout=0"))
        check(goTestTuning("", ".5µs") == listOf("-timeout=.5µs"))
        for (invalid in listOf("-1", "0", "two", "2147483648")) check(runCatching { goTestTuning(invalid, "") }.isFailure)
        for (invalid in listOf("-1s", "5", "1d", "1s garbage", "999999999999999999h")) check(runCatching { goTestTuning("", invalid) }.isFailure)
        val tuning = goTestTuning("2", "30s")
        validateGoTestTuning(tuning, listOf("-v", "-ldflags=-s"))
        for (flag in listOf("-count=2", "--count=3", "-test.count=4", "-timeout=1m", "-test.timeout", "--test.timeout=1s"))
            check(runCatching { validateGoTestTuning(tuning, listOf(flag)) }.isFailure)
        check(GoProjectConfiguration(resolutionFlags = listOf("-race=false")).packageFlags == listOf("-race=false"))
        check(runCatching { GoProjectConfiguration(resolutionFlags = listOf("-race", "-race=false")) }.isFailure)
        check(runCatching { validateGoRunOverrides(GoExecutionKind.TEST, listOf("-race=false")) }.isFailure)
        // Actual gopls v0.25.0 I44 response: command payload + source metadata.
        fun obj(vararg values: Pair<String, JsonElement>) = JsonObject().apply { values.forEach { (key, value) -> add(key, value) } }
        fun array(vararg values: String) = JsonArray().apply { values.forEach { add(JsonPrimitive(it)) } }
        val uri = "file:///tmp/project/main_test.go"
        val payload = obj("URI" to JsonPrimitive(uri), "Tests" to array("TestAcceptance"), "Benchmarks" to JsonNull.INSTANCE)
        val metadata = obj("source" to JsonPrimitive("codelens"))
        val expected = GoTestLensSelection(uri, GoTestMode.TEST, listOf("TestAcceptance"))
        check(goDecodeTestLens(listOf(payload, metadata)) == expected)
        check(goDecodeTestLens(listOf(payload)) == expected) // ordinary command, not a CodeLens
        val benchmark = obj("URI" to JsonPrimitive(uri), "Tests" to JsonNull.INSTANCE, "Benchmarks" to array("BenchmarkA", "BenchmarkB"))
        check(goDecodeTestLens(listOf(benchmark, metadata)) == GoTestLensSelection(uri, GoTestMode.BENCHMARK, listOf("BenchmarkA", "BenchmarkB")))
        for (invalid in listOf(emptyList(), listOf(metadata), listOf(payload, payload), listOf(payload, metadata, metadata),
            listOf(payload, JsonNull.INSTANCE), listOf(payload, obj("source" to JsonPrimitive(1))),
            listOf(payload, obj("source" to JsonPrimitive(""))), listOf(metadata, payload),
            listOf(obj("URI" to JsonPrimitive(uri), "Tests" to JsonPrimitive("TestAcceptance")), metadata),
            listOf(obj("URI" to JsonPrimitive(uri), "Tests" to array("TestA"), "Benchmarks" to array("BenchmarkA")), metadata),
            listOf(obj("Tests" to array("TestA")), metadata))) check(goDecodeTestLens(invalid) == null)
        println("GoExecutionDxChecks: PASS")
    }
}
