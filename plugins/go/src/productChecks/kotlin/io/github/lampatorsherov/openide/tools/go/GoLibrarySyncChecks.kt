package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

object GoLibrarySyncChecks {
    @JvmStatic fun main(args: Array<String>) {
        val vendorRoot = java.nio.file.Path.of("project").toAbsolutePath()
        check(isGoVendorStructureEvent(vendorRoot.resolve("vendor/example.org/lib/main.go"), listOf(vendorRoot), false))
        check(isGoVendorStructureEvent(vendorRoot.resolve("vendor/example.org/lib"), listOf(vendorRoot), true))
        check(!isGoVendorStructureEvent(vendorRoot.resolve("vendor/example.org/lib/README"), listOf(vendorRoot), false))
        check(!isGoVendorStructureEvent(vendorRoot.resolve(".git/vendor/lib/main.go"), listOf(vendorRoot), false))
        check(!isGoVendorStructureEvent(vendorRoot.resolve("src/main.go"), listOf(vendorRoot), false))
        val external = vendorRoot.resolveSibling("external")
        val excluded = vendorRoot.resolve("excluded")
        val sources = listOf(vendorRoot, external)
        for (path in listOf(vendorRoot.resolve("main.go"), external.resolve("lib_test.go")))
            check(isGoSourceStructureEvent(path, sources, listOf(excluded)))
        for (path in listOf(vendorRoot.resolve("vendor/lib/main.go"), vendorRoot.resolve(".idea/main.go"),
            excluded.resolve("main.go"), vendorRoot.resolve("README"), vendorRoot.resolve("_ignored.go"),
            vendorRoot.resolveSibling("cache").resolve("main.go")))
            check(!isGoSourceStructureEvent(path, sources, listOf(excluded)))

        for (name in listOf("pkg/mod/example.org/module/main.go", "cache/download/main.go", "node_modules/a/main.go"))
            check(!isGoSourceStructureEvent(vendorRoot.resolve(name), sources, emptyList()))
        check(!isGoLibrarySyncPath(vendorRoot.resolve("pkg/mod/example.org/module/go.mod"), sources))
        check(!isGoVendorStructureEvent(vendorRoot.resolve("cache/download/vendor/a.go"), sources, false))
        check(isGoLibrarySyncPath(vendorRoot.resolve("vendor/modules.txt"), sources))
        check(isGoSourceStructureEvent(vendorRoot.resolve("pkg/main.go"), sources, emptyList()))
        check(goAutoLibrariesEnabled(""))
        check(goAutoLibrariesEnabled("true"))
        check(!goAutoLibrariesEnabled("false"))
        check(goQueryFailureKind("go: inconsistent vendoring in secret/project") == "vendor mode or inconsistent vendor metadata")
        check(goQueryFailureKind("https://user:secret@example.invalid: 401 Unauthorized") == "repository or proxy authentication/access failure")
        check(goQueryFailureKind("go: x509: certificate signed by unknown authority") == "TLS certificate error")
        check(goQueryFailureKind("go: errors parsing go.mod") == "invalid module or workspace manifest")
        check(goQueryFailureKind("arbitrary secret") == "module resolution failed")
        check(goQueryFailureDetail("go: go.mod requires go >= 1.27.5 (running go 1.26.12; GOTOOLCHAIN=local)") ==
            "Go manifest requires go >= 1.27.5; running Go 1.26.12 (GOTOOLCHAIN=local)")
        check(goQueryFailureDetail("go: example.test/a imports example.test/dep: no required module provides package example.test/dep; to add it:") ==
            "no required module provides package example.test/dep")
        check(goQueryFailureDetail("go: example.test/dep@v1.0.0: module lookup disabled by GOPROXY=off") == "module lookup disabled by GOPROXY=off")
        val auth = goQueryFailureDetail("Get https://user:secret@example.invalid/a?token=secret: 407 Proxy Authentication Required")
        check("407" in auth && "secret" !in auth && "example.invalid" !in auth)
        check("certificate signed by unknown authority" in goQueryFailureDetail("Get https://secret.invalid: x509: certificate signed by unknown authority"))
        check("i/o timeout" in goQueryFailureDetail("dial tcp 10.1.2.3: i/o timeout"))
        check(goQueryFailureDetail("arbitrary secret") == "module resolution failed")
        check(goQueryCommandName(listOf("list", "-deps", "-modfile=/secret/path")) == "list -deps")
        check(goQueryCommandName(listOf("unknown-secret")) == "query")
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
        val ancestor = checkNotNull(root.parent)
        val ancestorWork = ancestor.resolve("go.work")
        val candidates = goWorkspaceLookupManifests(root)
        check(candidates == generateSequence(root) { it.parent }.map { it.resolve("go.work") }.toSet())
        check(ancestorWork in candidates)
        check(ancestor.resolve("unrelated/go.work") !in candidates)
        check(!isGoLibrarySyncPath(ancestor.resolve("unrelated/go.mod"), listOf(root)))
        val afterDeletion = goFlatManifestWatchRoots(candidates, listOf(root))
        check(ancestor in afterDeletion && root !in afterDeletion)
        check(goFlatManifestWatchRoots(candidates, listOf(root, ancestor)) == afterDeletion - setOf(ancestor))
        check(goFlatManifestWatchRoots(emptySet(), listOf(root)).isEmpty())
        for (name in listOf("go.mod", "go.sum", "go.work", "go.work.sum", "nested/go.mod", "vendor/modules.txt")) {
            check(isGoLibrarySyncPath(root.resolve(name), roots)) { name }
        }
        check(isGoLibrarySyncPath(local.resolve("go.mod"), roots))
        for (name in listOf("main.go", "other.txt", "modules.txt", "vendor/dependency/go.mod", ".git/go.mod", ".idea/go.work")) {
            check(!isGoLibrarySyncPath(root.resolve(name), roots)) { name }
        }
        for (name in listOf("vendor", "a/vendor", "a/nested/vendor"))
            check(isGoVendorDirectoryEvent(root.resolve(name), roots)) { name }
        for (name in listOf(".vendor-disabled", "vendor/nested/vendor", ".git/vendor", ".idea/vendor", "node_modules/vendor", "a/vendor/modules.txt"))
            check(!isGoVendorDirectoryEvent(root.resolve(name), roots)) { name }
        check(isGoVendorDirectoryEvent(local.resolve("vendor"), roots))
        check(!isGoVendorDirectoryEvent(root.resolveSibling("other").resolve("vendor"), roots))
        check(!isGoLibrarySyncPath(root.resolveSibling("project-other").resolve("go.mod"), roots))
        for (command in listOf("tidy", "vendor", "upgrade_dependency", "add_dependency", "remove_dependency", "go_get_package", "go_get_module", "update_go_sum"))
            check(goCommandChangesLibraries("gopls.$command"))
        check(!goCommandChangesLibraries("gopls.check_upgrades"))
        check(!goCommandChangesLibraries("gopls.run_govulncheck"))
        check(!goCommandChangesLibraries("other.tidy"))
        println("Go library sync scheduling and event filters PASS")
    }
}
