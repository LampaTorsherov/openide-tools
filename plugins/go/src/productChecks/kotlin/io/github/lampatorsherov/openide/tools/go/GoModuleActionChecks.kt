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
            listOf("mod", "verify"), listOf("mod", "vendor"), listOf("work", "sync"), listOf("work", "vendor")))
        check(GoModuleOperation.entries.all { it.effect.isNotBlank() && goToolMayMutate(it.arguments) })
        check(GoModuleOperation.entries.filter { it.workspace }.toSet() == setOf(GoModuleOperation.WORK_SYNC, GoModuleOperation.WORK_VENDOR))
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
        val graph = parseGoModuleGraph("""
            example.invalid/main example.invalid/a@v1.0.0
            example.invalid/main go@1.27.0
            example.invalid/a@v1.0.0 example.invalid/a@v1.1.0
            example.invalid/a@v1.1.0 example.invalid/a@v1.0.0
            example.invalid/main example.invalid/a@v1.0.0
        """.trimIndent(), "example.invalid/main\r\nexample.invalid/isolated\r\n")
        check(graph.roots == setOf("example.invalid/main", "example.invalid/isolated"))
        check(graph.nodes.size == 5 && graph.edges.size == 4)
        check(graph.direct().nodes.size == 4 && graph.direct().edges.size == 2)
        check("example.invalid/a@v1.1.0" !in graph.direct().nodes)
        check(parseGoModuleGraph("", "example.invalid/empty").nodes == setOf("example.invalid/empty"))
        check(runCatching { parseGoModuleGraph("one two three", "one") }.isFailure)
        check(runCatching { parseGoModuleGraph("", "") }.isFailure)
        check(runCatching { parseGoModuleGraph("one two", "one@v1.0.0") }.isFailure)
        val atLimit = (1..1999).joinToString("\n") { "root module$it" }
        check(parseGoModuleGraph(atLimit, "root").nodes.size == 2000)
        check(runCatching { parseGoModuleGraph("$atLimit\nroot extra", "root") }.exceptionOrNull() is GoGraphLimitException)
        println("Go module action policy and diagram model checks PASS")
    }
}
