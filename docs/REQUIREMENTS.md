# Requirements — approved scope v2

Target: open-source OpenIDE 2026.3 IC-263.7307.200.5, source a827d8b3eb8f5, Java 25. Windows amd64 client, Linux amd64 SSH target; WSL is an additional environment, never required for SSH. Two independently installable plugins. GoLand 2026.3 is the functional/DX reference, not a closed implementation dependency. Historical design proposals are superseded by this document wherever decisions changed. The completed corrective scope is [R29](R29_CORRECTION_PLAN.md); target scope is not an implementation claim. User approved the full v2 scope with corrections on 2026-12-10.

## Go Tools compatibility before release

Keep the pinned OpenIDE build and acceptance contract. IntelliJ IDEA OSS on platform 263 is the only additional target. Verify the same Go Tools ZIP on both products without a paid Go plugin. Record exact builds, artifact SHA-256 and [static and runtime results](SMOKE_TEST.md#jetbrains-platform-check) before declaring support. Preserve the native Coverage integration, existing Java action and wizard registrations and the current build range. This scope leaves Remote Tools unchanged.

## Go Tools: required product behavior

| Area | Target |
|---|---|
| Project model | Open/create Go project and Go module, go.mod/go.work/go.sum/go.work.sum, multi-module/root/main, GOPATH legacy, vendor, build constraints, cgo, SDK/dependency roots and Project Trust. Dedicated Go-only model; Go with CGO/C/C++ is supported at the Go toolchain boundary; no mixed Go/JVM project model. Native New Project/File and Go-specific project settings; hide the generic JVM Project Structure and module-settings actions only in dedicated Go projects (dev.26 feedback). Preserve access to Go SDK configuration and plan Go-specific content-root controls. |
| JVM isolation | Pure Go should not discover/configure/index JDKs, start JVM-specific analysis/servers/import/framework activities unnecessarily. Determine context early; do not interfere with ordinary non-Go projects or common platform services. No special mixed Go/JVM behavior. Exact prevention is a feasibility gate; never globally unload Java or hide work as a substitute for stopping it. |
| Editor | Go files and module manifests; lexical highlighting, semantic tokens, matching, comments, indentation, folding, structure, selection, breadcrumbs/sticky lines, live/file/postfix templates, Go scratch files, completion/auto-import, parameter info, documentation, standard editing actions. Templates and lightweight lexical UI allowed; no independent semantic engine. |
| Navigation | Definition/type definition, usages, implementations in both directions, symbols, Search Everywhere, hierarchy, file structure, source and dependency navigation; test navigation and extra hierarchy where supported. |
| Code Vision | Native clickable usage counts and interface/method relations, gutter, actual navigation. Only gopls requests via existing session; do not use go-codelens-ls. Counters computed lazily, scoped to visible declarations, cancellable/bounded and revision-aware; unknown is not zero. |
| Hints | UI for all supported gopls inlay categories; semantic highlighting and formatting controls. |
| Formatting | gopls gofmt/gofumpt, organize imports and local prefix groups, whole file/project, on save/before commit; selection formatting only if server supports it. No independent formatter. |
| Refactoring/generate | gopls rename, extract/inline, supported move/parameter operations, code actions and interactive forms; interface stubs, missing methods, tests, fill struct/switch, struct tags, string/if transformations, return fixes, templates, go generate. Safe WorkspaceEdit with preview/undo as appropriate. Do not invent missing semantic transformations. |
| Diagnostics | All local gopls analyses including available go vet/Staticcheck, individual controls, quick fixes, problems window, compiler/modernization hints. Project-wide inspections/profiles/scopes only where server/platform supports them. No own analyses. |
| Modules | Native UI/actions for explicit go mod/work/init/tidy/download/verify/vendor/sync/get, dependency versions, local cache and source navigation, graph via Go toolchain; internal proxy and corp Git normal use. Automatic dependency synchronization and resolution via the configured Go toolchain are enabled by default in trusted projects, with a project-level off switch. Tidy, version checks/upgrades and vendor changes are explicit actions; no independent public package/version services. |
| Build/Run | Native RunConfiguration and Run Manager, Go Build/Run/Test/Remote, package/directory/files/binary, argv/env/cwd/tags/output, before launch, compound/share/persistence, gutter/context, console/error hyperlinks, cancellation and restart. Never start stale binary after build failure. |
| Testing | go test -json native test tree, subtests, duration, rerun failed/individual, navigation, benchmarks/fuzz/examples/race, autotest optional, coverage import/display/report. No framework-specific semantic heuristics. |
| Debug | Delve DAP, XDebugger native UI, launch/attach/test/precompiled/remote, breakpoints/conditions, threads/goroutines, stack, variables/watches/evaluate, step/continue/pause/stop, path mapping. Logpoints/data/function/instruction breakpoints, registers, disassembly/core dumps only if supported. |
| Optimization | Go toolchain/compiler/gopls output: pprof CPU/memory/allocation/goroutine/block/mutex, tests/benchmarks, application profiling when supported, call tree/flame graph/hotspots/source, escape/inlining/assembly, Go trace. No own analyzer or covert application instrumentation. |
| Settings | Root Go section like GoLand: GOROOT, GOPATH, Go Modules, Build Tags, Imports, gopls, Debugger, Project Model. Native Editor Code Style/Color Scheme/Inlay Hints/Code Vision/Inspections/Live Templates/Postfix/Gutter; Actions on Save, Run/Debug settings. Native menu actions in File/New, Code, Navigate, Refactor, Build, Run, Tools, Analyze, Git/commit, Help diagnostics, search/keymap/localization. |
| gopls UI | Typed version-aware settings for build/env/workspace/directory filters/templates/formatting/completion/diagnostics/analyzers/annotations/documentation/hints/semantic tokens/codelenses/navigation/advanced/experimental; effective configuration, defaults, import/export, advanced JSON, apply or restart only server where required; single source of truth. |
| golangci-lint | Optional installed Go tool with a dedicated Go settings section. Off by default. Require explicit local enablement and an available executable. Discovery never enables execution. No version pin in the plugin or CI. Absence, loss or unsupported capabilities disable only this integration. Keep other settings, gopls and all normal workflows available. |
| Tool discovery | Go SDK, gopls, dlv, golangci-lint: bounded auto-discovery from PATH, known installation directories, GOROOT/GOBIN/GOPATH (effective go env when useful), per environment, cached and invalidatable. Explicit manual path override always available, validate/version, rescan button, clear missing-tool status with optional user-triggered install command/button; no automatic installation or recursive disk scan. Missing Delve must not break editing. |
| Remote compatibility | Go local independent of Remote Tools. On remote project use target paths, SDK, tools, processes and LSP/DAP; no local global debug file or local Go requirement. |

## Offline-friendly, not a firewall

- Honor system and project environment, including GOPROXY, GOSUMDB, GOTOOLCHAIN, GOPRIVATE, GONOPROXY, GONOSUMDB, GOVCS, GOMODCACHE, GOCACHE, GOWORK, GOENV, GOFLAGS, GOOS/GOARCH/GOAMD64/CGO_ENABLED/CC/CXX and build flags. Never silently force values or mutate global go env. No Strict Offline/Private/System network modes, sandbox, egress filtering or TLS bypass.
- Policy clarification (user, 2026-12-11): normal Go toolchain/gopls network activity for project work is allowed, including automatic `go env`, `go list`, module resolution/download, proxy/VCS/checksum requests and toolchain selection/download under the existing Go environment. Default-on event-driven dependency synchronization in trusted projects; keep a project-level disable switch and manual Refresh. No separate cache-only synchronization or forced offline environment. Explicit dependency maintenance (tidy, version checks/upgrades, vendor) uses the configured toolchain.
- No independent plugin requests to public services, telemetry, online learning/playground/AI/cloud completion, clipboard surveillance, plugin-managed automatic SDK/tool installation, external latest-version checks or public vulnerability database features. Disable built-in vulnerability scan actions and background scans by default; any supported vulnerability integration is explicit opt-in with a deliberately configured corporate database, never a public fallback. Do not equate clicking a command with permission to query a public vulnerability database. Go module/toolchain traffic is not prohibited merely because the configured endpoint is public. Plugin does not promise to sandbox arbitrary user code, manually invoked Go tools, advanced user overrides or other platform plugins.
- Airgap with existing local tools and dependencies must remain responsive. Avoid background retries and timeouts, duplicate analyses/indexes/processes/watchers, gratuitous polling and startup scans. Use platform events and shared infrastructure, lazy work, cancellation, bounded caches, no I/O on EDT. Measure CPU/memory/idle/startup and background processes before release.

## Exclusions and feasibility decisions

No mixed Go/JVM project model or independent C/C++ semantic engine. No go-codelens-ls, custom Go type checker/semantic PSI engine/index, custom DFA/nil/resource/duplication/complexity/framework analysis, independent Go formatter or debugger. No unsupported Safe Delete, Extract Interface, complete Change Signature or arbitrary semantic Move/Copy, constructor/getter/setter/mock generation or JSON-to-Go by independent analysis; only if an approved server/tool supplies it. No structural search semantics, smart-step/reverse debug, Go runtime trace renderer or custom field-layout optimizer unless supported by existing tools; no proprietary components. Reuse platform Git/Diff/Merge/Local History/Terminal/Docker/SQL/HTTP where installed, other languages and infrastructure plugins; do not duplicate them. Experimental APIs and unsupported server features must be probed; mark omissions explicitly rather than faking parity.

## Remote Tools

SSH first, WSL second; native open/recent project and connection settings, remote source authoritative, no required full checkout. System OpenSSH/config and key/agent/password where supported, explicit host-key trust/verification, no plaintext credentials, no secret logging. User-consented unprivileged agent delivery if necessary, pinned/checksummed offline, no root or external listener by default. FS CRUD, move/rename, external changes, permissions, symlinks, Unicode/case, safe dirty-buffer conflicts, native project/indexing/editor, remote execution/PTy/Git/port forwarding, cancellation/reconnect/isolation; no silent replay. Prefer EEL/NIO/agent or native open split mode; if unavailable, stop and disclose options; a local mirror is not an accepted substitute. Remote independent of Go.

## Editor acceptance additions (dev.6)

- Numeric literals use a normal, theme-aware Go color attribute by default; do not mutate global editor color settings.
- Enter inserts the appropriate local Go indentation (including nested blocks and existing indentation), using a lightweight lexical editor mechanism, not a second semantic engine. Preserve raw-string content and existing gopls whole-file formatting.
- Editor diagnostics retain server severity: a compiler error tagged unnecessary must still be visibly an error in the editor and Problems; do not promote actual hints or warnings.
- Fresh dedicated Go project opening and reopening must not attach Java SDK/module roots. Record actual JDK discovery and indexing separately from model state. Full project-scoped suppression of global JVM activities is not yet demonstrated; do not silently change registry flags or disable Java globally.

## Acceptance

User installs artifacts and tests real IDE only. Maintainer owns code/CI/tests/fixes and current docs. Approved scope is a target, not a claim of implementation. Gate uncertain platform APIs before release, report what is observed vs compiled vs proposed. See STATUS and SMOKE_TEST.

Product acceptance UX refinements: discovered executable paths are visibly populated and editable, system browse dialog, copyable installation help, top-level Go settings with usable scroll and descriptive labels/help. No automatic installs. Numeric and predeclared boolean constants normal font by default; diagnostics preserve severity and display error underline. Popup anchors to triggering Code Vision entry; type and method relations both directions. Compact run configuration UI, explicit build action, and native nested test tree (including interleaving and slash-containing subtest names). No new semantic engine or additional LSP process.

## Acceptance follow-up (dev.10)

Usages and implementation counts must be separately configurable in native Inlay Hints / Code Vision; gutter remains independent and uses the same gopls results. No typing-path corrective highlighter loop or synchronous RPC. Enter between paired braces must create an indented body and move the closing brace to its own line. No loss of run configuration functionality. Built-in styles are driven by semantic tokens, not spelling alone.


## Go module metadata UX backlog (dev.12)

- Add native theme-aware lexical highlighting and configurable Go color attributes for `go.mod` and `go.sum`. Distinguish directives, module paths, versions, checksum fields, comments and punctuation where applicable. Keep gopls authoritative for diagnostics and semantics; no duplicate dependency analysis.
- In Project View, nest sibling `go.sum` under `go.mod` as an expandable child, matching GoLand. Both files remain directly editable/searchable; no actual filesystem move. Handle missing siblings and multiple modules independently. Apply analogous `go.work.sum` under `go.work` if the platform permits, as a consistency refinement.
- Not implemented in dev.12; schedule with the Go editor and project-view UX work.


### Library-source UX (backlog, dev.12 observation)

- Register SDK source roots and represent only relevant external dependencies, not all GOMODCACHE. Library sources have normal Go syntax/semantic highlighting and navigation where gopls supports it, native Reader Mode by default and platform write protection. Do not change filesystem permissions or make local replace sources read-only. Distinguish source classification from SDK attachment; neither proves gopls highlighting without runtime verification.
- Build hammer defect closed by user on dev.14; preserve accepted placement, Tools action, Ctrl+F9 and build-only. No extra hammer in Run/Debug Configurations. No global user toolbar reset.


Pre-release compatibility decision (reaffirmed 2026-12-16): **backward compatibility is not considered until the owner explicitly says «да, учитывай бэк компат».** No migration, legacy key/ID/format, alias or deprecated API obligation. Remove historical scaffolding that exists solely for compatibility. Accepted functional behavior must not regress; this does not relax the exact SDK target, supported environments or offline/security constraints.

### dev.36.2 integration clarification (user decision)

Optional Delve remains configured in application/project/wizard/run structures and can be manually selected, detected and explicitly checked. Missing/unusable Delve never blocks ordinary Run or LSP. Installation help suggests the user-run command; no auto-install. The subsequent Delve integration uses XDebugger. Local Debug needs a usable Delve. A connection to an existing external DAP session needs the server instead. The graphical R28 campaign passed at 52bc406; see STATUS for actual evidence limits. W21 and the original R28 plan are historical target contracts, not claims of complete coverage or release acceptance.

- Filesystem scope: automatically discovered manifests never authorize recursive observation of their arbitrary parent directories or a volume root. Keep Go workspace lookup semantics, probe external candidate paths on activation/execution/refresh, and restrict LSP workspace folders to project and actual module trees. No extra watcher, periodic polling or volume-root recursive Go query.
