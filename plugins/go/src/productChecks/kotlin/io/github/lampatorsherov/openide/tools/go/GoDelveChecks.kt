package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

object GoDelveChecks {
    @JvmStatic fun main(args: Array<String>) {
        check(goDelveSelection("app", "project", "run") == "run")
        check(goDelveSelection("app", "project") == "project")
        check(goDelveSelection("app") == "app")
        check(goDelveSelection("") == "")
        val old = GoProjectConfiguration()
        val diff = goConfigurationDiff(old, old.copy(delveSelection = "optional"), true, true)
        check(!diff.needsResolution && !diff.semantic && !diff.build && !diff.autoSync)
        check(validateGoDelve(null).availability == GoDelveAvailability.MISSING)
        check(validateGoDelve("relative/dlv").availability == GoDelveAvailability.INVALID_PATH)
        val dir = Files.createTempDirectory("go-delve-check-fixture-")
        try {
            check(validateGoDelve(dir.resolve("missing").toString()).availability == GoDelveAvailability.INVALID_PATH)
            // Use an actual executable fixture, not an installed debugger or a network dependency.
            // On POSIX a script is executable; Windows runs the host-independent checks only.
            if (GoHost.current() != GoHost.WINDOWS) {
                fun script(name: String, body: String): Path = Files.writeString(dir.resolve(name), "#!/bin/sh\n$body\n").also {
                    check(it.toFile().setExecutable(true))
                }
                val valid = script("valid", "printf 'Delve Debugger\\nVersion: 1.2.3\\n'")
                val invalid = script("invalid", "printf 'wrong tool\\n'")
                val broken = script("broken", "exit 7")
                val overflow = script("overflow", "i=0; while [ \$i -lt 900 ]; do printf '1234567890\\n'; i=\$((i+1)); done")
                check(validateGoDelve(valid.toString()).availability == GoDelveAvailability.AVAILABLE)
                check(validateGoDelve(invalid.toString()).availability == GoDelveAvailability.INVALID_RESPONSE)
                check(validateGoDelve(broken.toString()).availability == GoDelveAvailability.NONZERO_EXIT)
                check(validateGoDelve(overflow.toString()).availability == GoDelveAvailability.OUTPUT_LIMIT)
                check(runCatching { validateGoDelve(valid.toString()) { error("cancel") } }.isFailure)
                println("Go Delve POSIX executable fixtures PASS (not real dlv)")
            }
        } finally { dir.toFile().deleteRecursively() }
        println("Go Delve selection, optional availability and no lifecycle invalidation checks PASS")
    }
}
