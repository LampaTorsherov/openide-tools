# Architecture — current boundaries

Target: exact OpenIDE IC-263.7307.200.5, Java 25. Kotlin/JVM, Gradle monorepo. Separate plugin ZIPs: Go Tools (`io.github.lampatorsherov.go.tools`) and Remote Tools (`io.github.lampatorsherov.openide.tools.remote`). The [requirements](REQUIREMENTS.md) are product targets, [STATUS](STATUS.md) records execution evidence, and [R29](R29_CORRECTION_PLAN.md) records completed corrections. Earlier design/candidate descriptions are in [architecture history](history/ARCHITECTURE-through-R28.md).

## Project and toolchain

Dedicated Go project/module/SDK model; native opening/creation and Project Trust. No mixed Go/JVM project model, global Java disable or independent Go semantic index. Do not disturb non-Go projects. The effective Go CLI environment owns module/workspace/build-list/vendor/local-replace resolution; SDK roots and dependency library roots use native platform projection. The project configuration and effective observed state are separate contracts. Detached draft ownership and Apply/Cancel preserve transactional intent; do not mutate global Go env or real files implicitly.

Bounded discovery of installed Go, gopls and optional Delve, with explicit manual overrides. Configured and effective toolchain may differ; represent that distinction. Normal configured Go network/proxy/VCS/checksum/toolchain behavior is preserved. Event-driven synchronization is default-on in trusted projects with a disable switch. Observe actual content/module/local replacement/vendor trees only, never automatic volume roots or potential ancestor directories. External manifests and missing replacements are exact path probes on IDE activation and Go execution, using the existing coalesced scheduler; no extra watcher service, polling or unconditional Go queries. External workspace manifests do not grant LSP an arbitrary parent tree. SDK projection is independent of failed dependency metadata. No public plugin-managed network services or automatic tool installation.

## Editor and lifecycle

One native platform LSP client for gopls, sole Go semantic authority. TextMate/lexical helpers supply non-semantic highlighting and editing; theme-aware semantic attributes and manifest highlighting use native color settings. Code Vision, relations, navigation, hover, imports and supported actions reuse that session. Work is bounded, revision-aware and cancellable; do not publish stale counts/targets or fake unknown results. Preserve narrowly scoped native compatibility boundaries identified in [API_AUDIT](API_AUDIT.md); no speculative timers, repeated synthetic events or duplicate indexing. Do not infer platform feature absence solely from missing plugin code.

## Explicit module maintenance

Manifest-context operations use the existing one-shot native Go execution profile, with exact active manifest/workspace preflight and saved project SDK/environment. Version discovery is an explicit bounded Go CLI query, followed by user selection and exact `go get`; never a separate proxy client, automatic upgrade or vendor/replacement override. Current dependency observations provide source/manifest navigation only, not a new graph resolver. `go mod graph` supplies actual edges for an ephemeral native editor diagram (F17); `go list -m` supplies active roots. JGraphX is presentation-only; the existing bounded CLI path and exact current observation navigation remain authoritative. No broadened watcher scope or project-root traversal.

## Execution

Native RunManager Build/Run/Test/Go Tool configurations, Go execution plans with argument lists (not shell concatenation), effective working directory and environment, native console and SM test event tree. Before Launch uses a one-shot profile with the same execution engine. The SM locator resolves nested test events to an unambiguous current parent declaration. Failed-test selection preserves package and subtest identity across shards. Local execution is independent of Remote Tools. Portable/shared vs local configuration state must not leak machine paths or sensitive environment. Coverage, profiling, trace and remote project execution are separate work.

### Debug

The standard Debug executor selects GoDebugRunner. A frozen configuration keeps Before Launch, project trust, tool selection, effective Go environment, target validation and native cancellation. GoNativeExecution compiles to private staging with `go build` or `go test -c`. Debug skips output publication. Only a fresh runnable native artifact can reach Delve. The test binary receives translated `-test.*` options and runs from the resolved package directory. The explicit binary and attach action supplies a transient profile without storing machine-specific fields.

GoDebugProcess bridges XDebugger to one DAP session. A dedicated reader completes the single outstanding request and dispatches events. The worker serializes commands and breakpoint replacement per source. Frame and variable references belong to one suspension. A new stop invalidates old requests. Frames use VFS source positions. Delve owns path substitution, conditions, evaluation and goroutine state. The adapter limits frames to 8 MiB, queues at most 1024 commands, and enforces request deadlines. There is no idle polling. Project closing, loss of trust and Stop wake the session worker.

Local launch uses a private `dlv dap --listen=127.0.0.1:0` process. Stop requests termination for launched binaries and detachment for attached targets. Remote attach connects to a user-provided loopback port, without a local debugger or plugin-managed SSH. Remote server lifecycle depends on its launch mode. Remote Tools remains independent.

Function and instruction breakpoints are project breakpoints. The worker replaces each changed DAP family as a complete list, including empty lists, and matches stops by family and DAP ID. Two native default breakpoints represent the Delve exception filters. Filter updates wait for a suspension if Delve is running. A capability mismatch leaves an unsupported breakpoint unbound.

Data breakpoints use the selected paused frame and dataBreakpointInfo. The session owns the verified list. No data IDs are written to XDebugger XML. Applying edits from an obsolete suspension is rejected. Mute on resume amends watchpoint conditions to false until an unmuted resume. Set Value uses the original variable container and name, rejects obsolete contexts and requests a view rebuild on the EDT if the same suspension remains active.

Register values come from the selected frame's Registers scope. The session negotiates memory references and gates memory and disassembly on separate adapter capabilities. Expanding Memory requests 256 bytes plus one byte of lookahead through an opaque variable handle. The next request begins at the lookahead byte. The disassembly dialog requests 32 instructions at a time, anchored at the frame PC or a selected address. It discards stale results and closes on resume or stop. All DAP calls stay on the session worker.

Core mode opens two distinct, readable local files through a transient profile. The adapter launches in core mode with stopOnEntry. The process skips breakpoint setup, blocks execution, mutation and command evaluation, and disconnects without terminating a target. It prefers Delve's selected goroutine when available. Ordinary watches, source substitution and frame inspection share the live session path.

Debug preferences use the existing application draft and are frozen for each session. The direct target can override Stop on entry. The local picker only enumerates processes on demand, shows PID and executable basename, and retains a start instant when available to detect PID reuse. Target details and ordered mapping pairs remain transient. Delve applies first-match prefix substitution both ways. The worker checks only the local directories.

A process handler exposes a stable input stream before compilation for local exec only. A bounded queue feeds a single virtual thread writing to the private adapter's stdin. DAP framing uses the socket separately. Closing input drains accepted blocks and sends EOF. Cancellation discards pending input. Trust loss and project close cover preparation and compilation. Stop wakes an idle session, cancels startup waits and shortens an outstanding request to at most one further second. Disconnect uses a separate deadline when the transport is usable. There is no automatic reconnect.

Hover uses a bounded lexical range and the document's existing lexical state cache. XDebugger evaluates the selection in the chosen Delve frame. Inline positions are limited to unshadowed direct Locals children with matching evaluate names on the paused line. No extra evaluation, document writes, semantic index or editor polling. Debug maps an exact fuzz target and optional case to an anchored test run in the existing private test executable. Normal Run keeps Go's fuzz engine.

### Run gutter and test state

The editor derives main, test and benchmark targets from the existing gopls session and current package membership. Native gutter menus and Run from Context share the verified selection. Matching configurations can be reused. Editor rendering and shortcut lookup perform no filesystem or RPC work.

Execution collects optional declaration locations for up to 64 test files with one shared 1.5 s RPC budget. An unavailable location does not block the test process. A completed top-level result invalidates the previous icon for that test in the exact package and workspace. Only a verified current source can provide a replacement. The bounded workspace store retains up to 4096 entries keyed by package, directory, workspace, file URL and declaration. The SHA-256 fingerprint covers saved declaration-file contents. It does not cover every package input. SM history remains independent.

## Forms and presentation

Native settings/wizard/fragments, Go-specific project pages and draft/observation state. GoForm focus ownership (H17.1): nearest showing form handles non-temporary keyboard traversal FOCUS_GAINED, revealing selected row/cell/caret or normal control through nested viewports. Mouse/programmatic focus must not move pointer targets; explicit validation navigation may reveal fields. H17.2: unfocused comment/advanced JSON text updates do not scroll an unrelated control off screen; focused editing retains caret reveal. No special DPI branch. Target and Output selectors reserve space for their longest label and use the full row when stacked.

## Acceptance and delivery

Separate opt-in companion plugin (`acceptanceChecks` with friend paths) and native/product fixtures; none belongs in production. Python runner owns disposable state, timeout/process cleanup and report validation; companion owns actual IDE actions and AWT/Swing evidence. Native/GUI are manually dispatched, Build/host automated. No independent GoLand installation/license required. See [runner](../tools/acceptance/README.md) and [smoke procedure](SMOKE_TEST.md). Build checks both production distributions for descriptor and action integrity and checks Go Tools for forbidden test and engineering classes.

CI compiles/packages on the exact vendor SDK. API presence, source checks, compile, packaging, host, native and real IDE runtime are distinct evidence. Back compat is not considered until explicitly reinstated; do not preserve old formats or IDs solely for migration. Exact SDK and platform boundaries, safety and accepted functional contracts are not relaxed. No release/merge without owner approval.

## Remote Tools

Independent early-stage EEL/NIO/SSH/WSL research; no actual remote project implementation asserted. SSH first, WSL separately. No local mirror substitute or proprietary dependencies. Deferred until the Go feature release; separate from R29.
