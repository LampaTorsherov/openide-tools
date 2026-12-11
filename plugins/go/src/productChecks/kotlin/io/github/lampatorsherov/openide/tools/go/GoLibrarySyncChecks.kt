package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

object GoLibrarySyncChecks {
    @JvmStatic fun main(args: Array<String>) {
        check(goAutoLibrariesEnabled(""))
        check(goAutoLibrariesEnabled("true"))
        check(!goAutoLibrariesEnabled("false"))
        check(goQueryFailureKind("go: inconsistent vendoring in secret/project") == "vendor mode or inconsistent vendor metadata")
        check(goQueryFailureKind("https://user:secret@example.invalid: 401 Unauthorized") == "repository or proxy authentication/access failure")
        check(goQueryFailureKind("go: x509: certificate signed by unknown authority") == "TLS certificate error")
        check(goQueryFailureKind("go: errors parsing go.mod") == "invalid module or workspace manifest")
        check(goQueryFailureKind("arbitrary secret") == "module resolution failed")
        val state = GoLibrarySyncState()
        check(state.begin() == null)
        state.request(false)
        state.request(false)
        val first = checkNotNull(state.begin())
        check(!first.explicit && state.current(first) && !state.hasPending)
        state.request(false)
        check(!state.current(first) && state.hasPending && state.begin() == null)
        state.request(true)
        state.finish(first)
        val manual = checkNotNull(state.begin())
        check(manual.explicit && state.current(manual))
        state.request(false)
        check(!state.current(manual))
        state.finish(manual)
        val superseding = checkNotNull(state.begin())
        check(superseding.explicit)
        state.invalidate()
        check(!state.current(superseding) && !state.hasPending)
        state.finish(superseding)
        check(state.begin() == null)
        state.request(false)
        val afterFailure = checkNotNull(state.begin())
        state.finish(afterFailure)
        check(!state.hasPending && state.begin() == null)

        // Effective SDK discovery survives a failed or empty dependency graph query.
        check(goModuleGraphAbsent("/dev/null", ""))
        check(goModuleGraphAbsent("NUL", "off"))
        check(goModuleGraphAbsent("", ""))
        check(!goModuleGraphAbsent("/dev/null", "/project/go.work"))
        check(!goModuleGraphAbsent("NUL", "C:/project/go.work"))
        check(!goModuleGraphAbsent("C:/project/go.mod", "off"))
        check(!goModuleGraphAbsent("/project/go.mod", ""))
        val sdk = Path.of("sdk").toAbsolutePath().normalize()
        val otherSdk = sdk.resolveSibling("other-sdk")
        val resolution = GoLibraryResolution<List<String>>()
        check(runCatching { resolution.query { publish -> publish(sdk); error("go list failed") } }.isFailure)
        check(resolution.sdkHome == sdk && resolution.snapshot == null)
        resolution.query { publish -> publish(otherSdk); emptyList() }
        check(resolution.sdkHome == otherSdk && resolution.snapshot == emptyList<String>())
        check(runCatching { resolution.query { error("go env failed") } }.isFailure)
        check(resolution.sdkHome == null && resolution.snapshot == null)

        val root = Path.of("project").toAbsolutePath().normalize()
        val local = root.resolveSibling("local")
        val roots = listOf(root, local)
        for (name in listOf("go.mod", "go.sum", "go.work", "go.work.sum", "nested/go.mod", "vendor/modules.txt")) {
            check(isGoLibrarySyncPath(root.resolve(name), roots)) { name }
        }
        check(isGoLibrarySyncPath(local.resolve("go.mod"), roots))
        for (name in listOf("main.go", "other.txt", "modules.txt", "vendor/dependency/go.mod", ".git/go.mod", ".idea/go.work")) {
            check(!isGoLibrarySyncPath(root.resolve(name), roots)) { name }
        }
        check(!isGoLibrarySyncPath(root.resolveSibling("project-other").resolve("go.mod"), roots))
        for (command in listOf("tidy", "vendor", "upgrade_dependency", "add_dependency", "remove_dependency", "go_get_package", "go_get_module", "update_go_sum"))
            check(goCommandChangesLibraries("gopls.$command"))
        check(!goCommandChangesLibraries("gopls.check_upgrades"))
        check(!goCommandChangesLibraries("gopls.run_govulncheck"))
        check(!goCommandChangesLibraries("other.tidy"))
        println("Go library sync scheduling and event filters PASS")
    }
}
