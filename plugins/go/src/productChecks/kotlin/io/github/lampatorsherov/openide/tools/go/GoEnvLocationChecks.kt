package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** CP03-T: compare our bounded pre-discovery location with the actual installed Go.
 * Every subprocess uses disposable config roots; never reads/writes the user's GOENV. */
internal object GoEnvLocationChecks {
    @JvmStatic fun main(args: Array<String>) = verify(Path.of(args.single()))

    fun verify(executable: Path) {
        check(executable.isAbsolute && goUsableExecutable(executable))
        val host = GoHost.current()
        val root = Files.createTempDirectory("go-env-location-")
        try {
            val home = Files.createDirectories(root.resolve("home with spaces"))
            val config = Files.createDirectories(root.resolve("config with spaces"))
            val appData = Files.createDirectories(root.resolve("app data"))
            val base = mapOf("HOME" to home.toString(), "APPDATA" to appData.toString())
            val cases = linkedMapOf(
                "default" to base,
                "empty" to base + ("GOENV" to ""),
                "config-override" to base + ("XDG_CONFIG_HOME" to config.toString()),
                "explicit-absolute" to base + ("GOENV" to root.resolve("explicit env").toString()),
                "explicit-relative" to base + ("GOENV" to "relative env"),
                "off" to base + ("GOENV" to "off")
            )
            val fixtureProxy = "https://r28-cp03.invalid"
            val stdout = root.resolve("stdout.txt")
            val stderr = root.resolve("stderr.txt")
            val inherited = System.getenv().filterKeys { key ->
                val name = host.key(key)
                !name.startsWith("GO") && name !in setOf("HOME", "APPDATA", "XDG_CONFIG_HOME")
            }
            for ((label, values) in cases) {
                val expected = goEnvFileLocation(host, values::get)
                // Check the location without a custom precedence implementation. Go itself
                // reads a real fixture file, whose GOPROXY value distinguishes it from off.
                val path = expected?.let { root.resolve(Path.of(it)).normalize() }
                check(path == null || path.startsWith(root))
                if (path != null) {
                    Files.createDirectories(path.parent)
                    Files.writeString(path, "GOPROXY=$fixtureProxy\n")
                }
                val builder = ProcessBuilder(executable.toString(), "env", "GOENV", "GOPROXY")
                    .directory(root.toFile()).redirectOutput(stdout.toFile()).redirectError(stderr.toFile())
                builder.environment().apply {
                    clear()
                    putAll(inherited)
                    putAll(values)
                    putAll(mapOf("GOTOOLCHAIN" to "local", "GOWORK" to "off", "GOSUMDB" to "off"))
                }
                val result = goWaitBounded(builder.start(), Duration.ofSeconds(10),
                    { Files.size(stdout) + Files.size(stderr) > 8192 }, {})
                check(result.exitCode == 0 && result.limit == null) { "CP03-T $label: Go env failed ($result)" }
                val observed = Files.readAllLines(stdout)
                check(observed.size == 2) { "CP03-T $label: unexpected Go env output" }
                if (expected == null) {
                    check(observed[0] in setOf("", "off") && observed[1] != fixtureProxy) { "CP03-T $label: GOENV not disabled" }
                } else {
                    check(observed[0].isNotEmpty() && Path.of(observed[0]) == Path.of(expected) && observed[1] == fixtureProxy) {
                        "CP03-T $label: location or real config read differs"
                    }
                }
                println("R28 CP03-T $label PASS")
            }
        } finally {
            check(root.toFile().deleteRecursively()) { "CP03-T fixture cleanup failed" }
        }
        println("R28 CP03-T authoritative GOENV PASS")
    }
}
