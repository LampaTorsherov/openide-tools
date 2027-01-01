# Requirements

OpenIDE 2026.3 IC-263.7307.200.5, source a827d8b3eb8f5, Java 25. GoLand 2026.3 is the reference for Go workflows. These requirements define the approved scope. See [status](STATUS.md) for evidence and the [work plan](PLAN.md) for remaining changes.

## Native platform behavior

Go Tools follows the platform across all integrations. Both an observed native behavior and a later platform correction are acceptable. Confirm native execution and check the plugin's responsibilities independently. Protect user changes and document the specific variants allowed in each affected scenario.

## Go Tools compatibility before release

Before Go Tools v1.0.0, remove any logging or trace output added solely to diagnose or verify acceptance scenarios from the shipped plugin, regardless of log level. Preserve normal product diagnostics, including DEBUG and TRACE. Keep acceptance-specific diagnostics in the test companion or CI runner. Verify the [actual release ZIP](SMOKE_TEST.md#go-tools-release-logging) before approval.

Keep the pinned OpenIDE build and acceptance contract. IntelliJ IDEA OSS on platform 263 is the only additional target. Verify the same Go Tools ZIP on both products without a paid Go plugin. Record exact builds, artifact SHA-256 and [static and runtime results](SMOKE_TEST.md#jetbrains-platform-check) before declaring support. Preserve the native Coverage integration, existing Java action and wizard registrations and the current build range. This scope leaves Remote Tools unchanged.

## Go Tools: required product behavior

| Area | Target |
|---|---|
| Project model | Open/create Go project and Go module, go.mod/go.work/go.sum/go.work.sum, multi-module/root/main, GOPATH legacy, vendor, build constraints, cgo, SDK/dependency roots and Project Trust. Dedicated Go-only model; Go with CGO/C/C++ is supported at the Go toolchain boundary; no mixed Go/JVM project model. Native New Project/File and Go-specific project settings; hide the generic JVM Project Structure and module-settings actions only in dedicated Go projects. Preserve Go SDK configuration and Go-specific content-root controls. |
| JVM isolation | Pure Go should not discover/configure/index JDKs, start JVM-specific analysis/servers/import/framework activities unnecessarily. Determine context early; do not interfere with ordinary non-Go projects or common platform services. No special mixed Go/JVM behavior. Exact prevention is a feasibility gate; never globally unload Java or hide work as a substitute for stopping it. |
| Editor | Go files and module manifests; lexical highlighting, semantic tokens, matching, comments, indentation, folding, structure, selection, breadcrumbs/sticky lines, live/file/postfix templates, Go scratch files, completion/auto-import, parameter info, documentation, standard editing actions. Templates and lightweight lexical UI allowed; no independent semantic engine. |
| Navigation | Definition/type definition, usages, implementations in both directions, symbols, Search Everywhere, hierarchy, file structure, source and dependency navigation; test navigation and extra hierarchy where supported. |
| Code Vision | Native clickable usage counts and interface/method relations, gutter, actual navigation. Only gopls requests via existing session; do not use go-codelens-ls. Counters computed lazily, scoped to visible declarations, cancellable/bounded and revision-aware; unknown is not zero. |
| Hints | UI for all supported gopls inlay categories; semantic highlighting and formatting controls. |
| Formatting | gopls gofmt/gofumpt, organize imports and local prefix groups, whole file/project, on save and via native pre-commit checks. A confirmed native pre-commit reformat may leave the input unchanged. Selection formatting requires server support. No independent formatter. |
| Refactoring/generate | gopls rename, extract/inline, supported move/parameter operations, code actions and interactive forms; interface stubs, missing methods, tests, fill struct/switch, struct tags, string/if transformations, return fixes, templates, go generate. Safe WorkspaceEdit with preview/undo as appropriate. Do not invent missing semantic transformations. |
| Diagnostics | All local gopls analyses including available go vet/Staticcheck, individual controls, quick fixes, problems window, compiler/modernization hints. Project-wide inspections/profiles/scopes only where server/platform supports them. No own analyses. |
| Modules | Native UI/actions for explicit go mod/work/init/tidy/download/verify/vendor/sync/get, dependency versions, local cache and source navigation, graph via Go toolchain; internal proxy and corp Git normal use. Automatic dependency synchronization and resolution via the configured Go toolchain are enabled by default in trusted projects, with a project-level off switch. Tidy, version checks/upgrades and vendor changes are explicit actions; no independent public package/version services. |
| Build/Run | Native RunConfiguration and Run Manager, Go Build, Run, Go Test and Go Tool (remote execution follows Remote Tools), package/directory/files/binary, argv/env/cwd/tags/output, before launch, compound/share/persistence, gutter/context, console/error hyperlinks, cancellation and restart. Never start stale binary after build failure. |
| Testing | go test -json native test tree, subtests, duration, rerun failed/individual, navigation, benchmarks/fuzz/examples/race, autotest optional, coverage import/display/report. No framework-specific semantic heuristics. |
| Debug | Delve DAP, XDebugger native UI, launch/attach/test/precompiled/remote, breakpoints/conditions, threads/goroutines, stack, variables/watches/evaluate, step/continue/pause/stop, path mapping. Logpoints/data/function/instruction breakpoints, registers, disassembly/core dumps only if supported. |
| Optimization | Go toolchain/compiler/gopls output: pprof CPU/memory/allocation/goroutine/block/mutex, tests/benchmarks, application profiling when supported, call tree/flame graph/hotspots/source, escape/inlining/assembly, Go trace. No own analyzer or covert application instrumentation. |
| Settings | Root Go section like GoLand: GOROOT, GOPATH, Go Modules, Build Tags, Imports, gopls, Debugger, Project Model. Native Editor Code Style/Color Scheme/Inlay Hints/Code Vision/Inspections/Live Templates/Postfix/Gutter; Actions on Save, Run/Debug settings. Native menu actions in File/New, Code, Navigate, Refactor, Build, Run, Tools, Analyze, Git/commit, Help diagnostics, search/keymap/localization. |
| gopls UI | Typed version-aware settings for build/env/workspace/directory filters/templates/formatting/completion/diagnostics/analyzers/annotations/documentation/hints/semantic tokens/codelenses/navigation/advanced/experimental; effective configuration, defaults, import/export, advanced JSON, apply or restart only server where required; single source of truth. |
| golangci-lint | Optional installed Go tool with a dedicated Go settings section. Off by default. Require explicit local enablement and an available executable. Discovery never enables execution. No version pin in the plugin or CI. Absence, loss or unsupported capabilities disable only this integration. Keep other settings, gopls and all normal workflows available. |
| Tool discovery | Go SDK, gopls, dlv, golangci-lint: bounded auto-discovery from PATH, known installation directories, GOROOT/GOBIN/GOPATH (effective go env when useful), per environment, cached and invalidatable. Explicit manual path override always available, validate/version, rescan button, clear missing-tool status with optional user-triggered install command/button; no automatic installation or recursive disk scan. Missing Delve must not break editing. |
| Future remote compatibility | Go local independent of Remote Tools. On remote project use target paths, SDK, tools, processes and LSP/DAP; no local global debug file or local Go requirement. |

## Offline operation and network policy

- Honor system and project environment, including GOPROXY, GOSUMDB, GOTOOLCHAIN, GOPRIVATE, GONOPROXY, GONOSUMDB, GOVCS, GOMODCACHE, GOCACHE, GOWORK, GOENV, GOFLAGS, GOOS/GOARCH/GOAMD64/CGO_ENABLED/CC/CXX and build flags. Never silently force values or mutate global go env. No Strict Offline/Private/System network modes, sandbox, egress filtering or TLS bypass.
- Normal Go toolchain/gopls network activity for project work is allowed, including automatic `go env`, `go list`, module resolution/download, proxy/VCS/checksum requests and toolchain selection/download under the existing Go environment. Default-on event-driven dependency synchronization in trusted projects; keep a project-level disable switch and manual Refresh. No separate cache-only synchronization or forced offline environment. Explicit dependency maintenance (tidy, version checks/upgrades, vendor) uses the configured toolchain.
- No independent plugin requests to public services, telemetry, online learning/playground/AI/cloud completion, clipboard surveillance, plugin-managed automatic SDK/tool installation, external latest-version checks or public vulnerability database features. Disable built-in vulnerability scan actions and background scans by default; any supported vulnerability integration is explicit opt-in with a deliberately configured corporate database, never a public fallback. Do not equate clicking a command with permission to query a public vulnerability database. Go module/toolchain traffic is not prohibited merely because the configured endpoint is public. Plugin does not promise to sandbox arbitrary user code, manually invoked Go tools, advanced user overrides or other platform plugins.
- Airgap with existing local tools and dependencies must remain responsive. Avoid background retries and timeouts, duplicate analyses/indexes/processes/watchers, gratuitous polling and startup scans. Use platform events and shared infrastructure, lazy work, cancellation, bounded caches, no I/O on EDT. Measure CPU/memory/idle/startup and background processes before release.

## Exclusions and feasibility decisions

No mixed Go/JVM project model or independent C/C++ semantic engine. No go-codelens-ls, custom Go type checker/semantic PSI engine/index, custom DFA/nil/resource/duplication/complexity/framework analysis, independent Go formatter or debugger. No unsupported Safe Delete, Extract Interface, complete Change Signature or arbitrary semantic Move/Copy, constructor/getter/setter/mock generation or JSON-to-Go by independent analysis; only if an approved server/tool supplies it. No structural search semantics, smart-step/reverse debug, Go runtime trace renderer or custom field-layout optimizer unless supported by existing tools; no proprietary components. Reuse platform Git/Diff/Merge/Local History/Terminal/Docker/SQL/HTTP where installed, other languages and infrastructure plugins; do not duplicate them. Experimental APIs and unsupported server features must be probed; mark omissions explicitly rather than faking parity.

## Remote Tools · deferred until the Go Tools release

Independent distribution. The initial target is a Windows amd64 client and Linux amd64 SSH host. WSL follows separately.

SSH first, WSL second; native open/recent project and connection settings, remote source authoritative, no required full checkout. System OpenSSH/config and key/agent/password where supported, explicit host-key trust/verification, no plaintext credentials, no secret logging. User-consented unprivileged agent delivery if necessary, pinned/checksummed offline, no root or external listener by default. FS CRUD, move/rename, external changes, permissions, symlinks, Unicode/case, safe dirty-buffer conflicts, native project/indexing/editor, remote execution/PTy/Git/port forwarding, cancellation/reconnect/isolation; no silent replay. Prefer EEL/NIO/agent or native open split mode; if unavailable, stop and disclose options; a local mirror is not an accepted substitute. Remote independent of Go.

## Accepted behavior

### Editor and project view

- Use normal, theme-aware styles for numeric and boolean constants by default. Classify built-ins by semantic tokens. Do not change global color settings. Keep compiler errors visible in the editor and Problems, including errors tagged unnecessary. Preserve other severities.
- Enter respects local indentation, places paired closing braces on a separate line and preserves raw strings. Keep typing free of synchronous RPC and corrective highlighting loops.
- Keep usage and implementation counts independently configurable. The gutter uses the same gopls results and remains independent of Code Vision visibility. Anchor the popup to the triggering entry and support both directions of type and method navigation.
- **I12 · Redo.** The IDE owns formatter history. After undoing a grouped edit, Redo must restore the exact user input. Both `WITH_FORMATTING` and `WITHOUT_FORMATTING` are valid. Verify ordinary typing history and repeat formatting separately. Do not force either outcome. Workspace edits in U10 and confirmed lint fixes have their own acceptance criteria.
- Highlight manifest directives, module paths, versions, checksums, comments and punctuation with configurable theme-aware attributes. Nest sibling go.sum under go.mod and, where supported, go.work.sum under go.work. Keep both files searchable and editable at their original paths.
- Register SDK sources and only relevant dependencies. Use platform Reader Mode and write protection for library sources. Preserve local replacements as editable files. Do not change filesystem permissions. Verify highlighting and navigation separately from SDK attachment.

### Project, tooling and execution

- In dedicated Go projects avoid Java SDK attachment and Java module roots on open and reopen. Measure global JDK discovery and indexing separately. Do not disable Java globally or silently alter registry flags.
- Make discovered tool paths editable. Provide a native chooser, copyable help, scrollable controls and descriptive labels. Delve can be selected and checked explicitly. Local Debug needs Delve. Attach to an existing DAP server needs that server. Missing Delve must leave Run, tests and gopls usable.
- Preserve the native Build placement, Tools action, Ctrl+F9 and build-only behavior. No duplicate hammer or global toolbar reset. Keep compact run controls and the nested native test tree, including interleaved and slash-containing subtest names.
- **C18-09 · Files.** Include active package sources and only the selected test files from one directory. Select a helper test file explicitly when needed. Use Package for the whole package.
- Probe external candidate manifest paths at activation, execution or refresh. Never infer recursive watch permission from a discovered manifest. Keep LSP workspace folders within project and actual module trees. No additional watcher, polling, volume-root traversal or arbitrary ancestor observation.
- Retain the two accepted W3/W4 warning checks for GoLifecycleCoordinator in tools/ci/check_build.py. Review new warnings independently. The original R28 G03/W03 and G04/W04 workspace scenarios remain in scope.

## Acceptance and maintenance

Maintain code, tests, CI and documentation together. Use GitHub CI/CD for product validation. Distinguish static inventory, build, host checks, runtime and visual observations. [Acceptance procedure](SMOKE_TEST.md) and [runner](../tools/acceptance/README.md) define the checks. Keep the [original requirements](R28_ACCEPTANCE_PLAN.md) byte-identical for the runner. Apply current owner decisions when interpreting earlier expectations.

Backward compatibility stays out of scope until the owner explicitly says «да, учитывай бэк компат». No migration or alias solely for old keys, IDs, formats or APIs. Preserve accepted behavior, exact SDK requirements, supported environments and safety boundaries.
