package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

object GoModuleActionChecks {
    @JvmStatic fun main(args: Array<String>) {
        val module = Path.of("module").toAbsolutePath().normalize().resolve("go.mod")
        check(goModuleManifestTarget(module, false) && !goModuleManifestTarget(module, true))
        check(goModuleManifestTarget(module.resolveSibling("go.work"), true))
        check(!goModuleManifestTarget(Path.of("go.mod"), false))
        check(!goModuleManifestTarget(module.resolveSibling("go.sum"), false))
        check(GoModuleOperation.entries.map { it.arguments } == listOf(listOf("mod", "download"), listOf("mod", "tidy"),
            listOf("mod", "verify"), listOf("mod", "vendor"), listOf("work", "sync"), listOf("work", "vendor"), listOf("mod", "graph"), listOf("mod", "graph")))
        check(GoModuleOperation.entries.filter { it.workspace }.toSet() == setOf(GoModuleOperation.WORK_SYNC, GoModuleOperation.WORK_VENDOR, GoModuleOperation.WORK_GRAPH))
        check(goModuleVersionOperand("example.invalid/module/v2", "v2.1.0") == "example.invalid/module/v2@v2.1.0")
        check(goModuleVersionOperand("example.invalid/module", "v0.0.0-20240101010101-0123456789ab") != null)
        check(goModuleVersionOperand("example.invalid/module", "v2.0.0+incompatible") != null)
        for (invalid in listOf("-flag", "module@other", "../local", "bad path", "a\\b", "a\n")) check(goModuleVersionOperand(invalid, "v1.0.0") == null)
        for (invalid in listOf("latest", "none", "v1", "v1.0.0@other", "v1.0.0 -flag", "v1.0.0\n")) check(goModuleVersionOperand("example.invalid/module", invalid) == null)
        check(goModuleActionFlagsAllowed(emptyList(), true))
        check(goModuleActionFlagsAllowed(listOf("-mod=vendor"), false))
        check(!goModuleActionFlagsAllowed(listOf("-mod=vendor"), true))
        check(!goModuleActionFlagsAllowed(listOf("--mod", "vendor"), true))
        check(!goModuleActionFlagsAllowed(listOf("-modfile=/tmp/other.mod"), false))
        check(!goModuleActionFlagsAllowed(listOf("--modfile", "other.mod"), true))
        check(goModuleActionFlagsAllowed(listOf("-mod=readonly", "-tags=dev"), true))
        println("Go module action policy checks PASS")
    }
}
