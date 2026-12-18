# Architecture — current boundaries

Target: exact OpenIDE IC-263.7307.200.5, Java 25. Kotlin/JVM, Gradle monorepo. Separate plugin ZIPs: Go Tools (`io.github.lampatorsherov.go.tools`) and Remote Tools (`io.github.lampatorsherov.openide.tools.remote`). The [requirements](REQUIREMENTS.md) are product targets, [STATUS](STATUS.md) records execution evidence, and [R29](R29_CORRECTION_PLAN.md) records open changes. Earlier design/candidate descriptions are in [architecture history](history/ARCHITECTURE-through-R28.md).

## Project and toolchain

Dedicated Go project/module/SDK model; native opening/creation and Project Trust. No mixed Go/JVM project model, global Java disable or independent Go semantic index. Do not disturb non-Go projects. The effective Go CLI environment owns module/workspace/build-list/vendor/local-replace resolution; SDK roots and dependency library roots use native platform projection. The project configuration and effective observed state are separate contracts. Detached draft ownership and Apply/Cancel preserve transactional intent; do not mutate global Go env or real files implicitly.

Bounded discovery of installed Go, gopls and optional Delve, with explicit manual overrides. Configured and effective toolchain may differ; represent that distinction. Normal configured Go network/proxy/VCS/checksum/toolchain behavior is preserved. Event-driven synchronization is default-on in trusted projects with a disable switch. Observe actual content/module/local replacement/vendor trees only, never automatic volume roots or potential ancestor directories. External manifests and missing replacements are exact path probes on IDE activation and Go execution, using the existing coalesced scheduler; no extra watcher service, polling or unconditional Go queries. External workspace manifests do not grant LSP an arbitrary parent tree. SDK projection is independent of failed dependency metadata. No public plugin-managed network services or automatic tool installation.

## Editor and lifecycle

One native platform LSP client for gopls, sole Go semantic authority. TextMate/lexical helpers supply non-semantic highlighting and editing; theme-aware semantic attributes and manifest highlighting use native color settings. Code Vision, relations, navigation, hover, imports and supported actions reuse that session. Work is bounded, revision-aware and cancellable; do not publish stale counts/targets or fake unknown results. Preserve narrowly scoped native compatibility boundaries identified in [API_AUDIT](API_AUDIT.md); no speculative timers, repeated synthetic events or duplicate indexing. Do not infer platform feature absence solely from missing plugin code.

## Explicit module maintenance

Manifest-context operations use the existing one-shot native Go execution profile, with exact active manifest/workspace preflight and saved project SDK/environment. Version discovery is an explicit bounded Go CLI query, followed by user selection and exact `go get`; never a separate proxy client, automatic upgrade or vendor/replacement override. Current dependency observations provide source/manifest navigation only, not a new graph resolver. `go mod graph` supplies actual edges for an ephemeral native editor diagram (F17); `go list -m` supplies active roots. JGraphX is presentation-only; the existing bounded CLI path and exact current observation navigation remain authoritative. No broadened watcher scope or project-root traversal.

## Execution

Native RunManager Build/Run/Test/Go Tool configurations, Go execution plans with argument lists (not shell concatenation), effective working directory and environment, native console and SM test event tree. Before Launch and normal execution share the existing engine; lifecycle correctness is an R29 item. Local execution is independent of Remote Tools. Portable/shared vs local configuration state must not leak machine paths or sensitive environment. Delve discovery/configuration is present; native debugger implementation, coverage/profiling/trace and remote execution are not delivered in this cycle.

## Forms and presentation

Native settings/wizard/fragments, Go-specific project pages and draft/observation state. GoForm focus ownership (H17.1): nearest showing form handles non-temporary keyboard traversal FOCUS_GAINED, revealing selected row/cell/caret or normal control through nested viewports. Mouse/programmatic focus must not move pointer targets; explicit validation navigation may reveal fields. H17.2: unfocused comment/advanced JSON text updates do not scroll an unrelated control off screen; focused editing retains caret reveal. No special DPI branch. UI consolidation is planned, not implemented yet; native dense layout and minimal clicks are the R29 target.

## Acceptance and delivery

Separate opt-in companion plugin (`acceptanceChecks` with friend paths) and native/product fixtures; none belongs in production. Python runner owns disposable state, timeout/process cleanup and report validation; companion owns actual IDE actions and AWT/Swing evidence. Native/GUI are manually dispatched, Build/host automated. No independent GoLand installation/license required. See [runner](../tools/acceptance/README.md) and [smoke procedure](SMOKE_TEST.md). R29.1a removes obsolete production engineering probes; existing regression assertions remain.

CI compiles/packages on the exact vendor SDK. API presence, source checks, compile, packaging, host, native and real IDE runtime are distinct evidence. Back compat is not considered until explicitly reinstated; do not preserve old formats or IDs solely for migration. Exact SDK and platform boundaries, safety and accepted functional contracts are not relaxed. No release/merge without owner approval.

## Remote Tools

Independent early-stage EEL/NIO/SSH/WSL research; no actual remote project implementation asserted. SSH first, WSL separately. No local mirror substitute or proprietary dependencies. Deferred until the Go feature release; separate from R29.

### Run gutter (R29.Final.1 candidate)

Run markers continue to consume the single gopls semantic session and current exact package/file membership. Native editor renders and dispatches its action group; the Run action revalidates the snapshot and invokes the existing native execution configuration path. Matching selected/unique configurations are reused without changing user options. A bounded EDT-owned session presentation cache consumes only terminal native test events with existing source anchors and exact package/workspace/file identity. It refreshes affected current editor snapshots without semantic RPC, leaves SM history untouched and invalidates on source change. No custom popup, second semantic frontend, runner or watcher. Exact target acceptance pending.

### Run gutter (R29.Final.4.5 candidate)

Native configuration producers share the verified current editor marker snapshot and configuration intent. The last-result presentation cache is project workspace state, bounded and keyed by exact package/workspace/file/test identity plus SHA-256 of saved declaration-file contents. Existing workers compute the digest; no disk reads or LSP requests from shortcut lookup or rendering. SM remains independent. This is historical presentation, not an assertion that changed package inputs would pass. Exact SDK and reopen evidence pending.
