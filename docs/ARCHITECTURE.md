# Architecture — current boundaries

Target: exact OpenIDE IC-263.7307.200.5, Java 25. Kotlin/JVM, Gradle monorepo. Separate plugin ZIPs: Go Tools (`io.github.lampatorsherov.go.tools`) and Remote Tools (`io.github.lampatorsherov.openide.tools.remote`). The [requirements](REQUIREMENTS.md) are product targets, [STATUS](STATUS.md) records execution evidence, and [R29](R29_CORRECTION_PLAN.md) records completed corrections. Earlier design/candidate descriptions are in [architecture history](history/ARCHITECTURE-through-R28.md).

## Project and toolchain

Dedicated Go project/module/SDK model; native opening/creation and Project Trust. No mixed Go/JVM project model, global Java disable or independent Go semantic index. Do not disturb non-Go projects. The effective Go CLI environment owns module/workspace/build-list/vendor/local-replace resolution; SDK roots and dependency library roots use native platform projection. The project configuration and effective observed state are separate contracts. Detached draft ownership and Apply/Cancel preserve transactional intent; do not mutate global Go env or real files implicitly.

Bounded discovery of installed Go, gopls and optional Delve, with explicit manual overrides. Configured and effective toolchain may differ; represent that distinction. Normal configured Go network/proxy/VCS/checksum/toolchain behavior is preserved. Event-driven synchronization is default-on in trusted projects with a disable switch. Observe actual content/module/local replacement/vendor trees only, never automatic volume roots or potential ancestor directories. External manifests and missing replacements are exact path probes on IDE activation and Go execution, using the existing coalesced scheduler; no extra watcher service, polling or unconditional Go queries. External workspace manifests do not grant LSP an arbitrary parent tree. SDK projection is independent of failed dependency metadata. No public plugin-managed network services or automatic tool installation.

GoLibrarySynchronizer may be created by a worker while the UI thread requests the same service. Its constructor subscribes to changes without acquiring a project model read lock. The first nonempty VFS callback or the callback before a roots change captures the content and exclusion baseline. Resolution still reads current roots at start and checks them again before publishing.

## Editor and lifecycle

One native platform LSP client for gopls, sole Go semantic authority. TextMate/lexical helpers supply non-semantic highlighting and editing; theme-aware semantic attributes and manifest highlighting use native color settings. Code Vision, relations, navigation, hover, imports and supported actions reuse that session. Work is bounded, revision-aware and cancellable; do not publish stale counts/targets or fake unknown results. Preserve narrowly scoped native compatibility boundaries identified in [API_AUDIT](API_AUDIT.md); no speculative timers, repeated synthetic events or duplicate indexing. Do not infer platform feature absence solely from missing plugin code.

## gopls settings

Analyzers and gopls share one GoGoplsCatalog per settings dialog. A visible page owns at most one pending worker. Recheck the executable stamp off the EDT on return. Refresh forces a read. An unsaved executable change requires explicit Refresh. Hiding the owning page or disposing the dialog cancels its job. Project reads require trust. No separate gopls session, startup scan or polling.

GoGoplsSettings projects the current application controls and Advanced JSON or the project Environment draft. The application controls own formatting, semantic highlighting and their known hints. A new server hint can live in Advanced without shadowing those controls. Project options merge per key. GoSettings.combineOptions provides the same merge for preview and publication. Effective JSON includes the draft's package resolution flags, while portable settings exclude flags, environment, SDK and tool paths. The existing settings transaction triggers reconciliation after Apply.

GoAnalyzerDraft edits explicit `analyses` entries and the optional `staticcheck` boolean in the current Advanced JSON or project Environment draft. Inherit removes a key. Returning to the original overrides restores the original text. Table edits may reformat JSON. An invalid or ambiguous draft disables table edits without rewriting the text. No server defaults are persisted.

Resolve project and application values per key. A named override wins over the Staticcheck group. Use the server default for remaining rules. Resolve before filtering. The project view requires trust and reads the saved application draft. On load or Refresh it snapshots the active descriptor's observed diagnostic levels by source. [G2](API_AUDIT.md#gopls-g2) describes the metadata boundary.

## Explicit module maintenance

Manifest-context operations use the existing one-shot native Go execution profile, with exact active manifest/workspace preflight and saved project SDK/environment. Version discovery is an explicit bounded Go CLI query, followed by user selection and exact `go get`; never a separate proxy client, automatic upgrade or vendor/replacement override. Current dependency observations provide source/manifest navigation only, not a new graph resolver. `go mod graph` supplies actual edges for an ephemeral native editor diagram (F17); `go list -m` supplies active roots. JGraphX is presentation-only; the existing bounded CLI path and exact current observation navigation remain authoritative. No broadened watcher scope or project-root traversal.

## Execution

Native RunManager Build/Run/Test/Go Tool configurations, Go execution plans with argument lists (not shell concatenation), effective working directory and environment, native console and SM test event tree. Before Launch uses a one-shot profile with the same execution engine. The SM locator resolves nested test events to an unambiguous current parent declaration. Failed-test selection preserves package and subtest identity across shards. Local execution is independent of Remote Tools. Portable/shared vs local configuration state must not leak machine paths or sensitive environment. Coverage runs on the same execution path. Profiling and tracing use this runner too. Remote execution remains deferred.

### Compiler optimizations

[Opt O1](API_AUDIT.md#opt-o1) takes an explicit editor or Project View selection. GoToolchain and GoInvocation supply the project configuration. A background task queries go env and go list before building exactly one package into a private GoBuildArtifact. The compiler writes separate versioned JSON files there. Only package-scoped flags are added. The same lifecycle as trace collection stops child processes and discards late results. The staged artifact is removed without publication.

[Opt O2](API_AUDIT.md#opt-o2) joins compiler declaration records and text diagnostics while the private logs are available. The finished result carries separate escape and inlining rows and indexes declarations and nested locations. Mode changes filter that same snapshot without starting a process. Filter generations prevent a late result from replacing the active view. Only explicit inlined calls in the visible rows count toward the call total.

[O3](API_AUDIT.md#opt-o3) requests assembly only when selected. The build reuses the package resolver and staging boundary. A completed listing belongs to the originating tab and snapshot. An index maps each source line to all its instructions, including instructions emitted in other symbols. Selecting another mode cancels an active assembly request. Source changes, settings changes, tab disposal, trust loss and project closing invalidate pending work.

The UI renders decisions and ordered flow locations from the completed snapshot. Per-tab generations separate reruns, filters and navigation. A source jump checks the settings, file digests, membership, document content and VFS stamp. It converts one-based UTF-8 byte columns to UTF-16 document offsets. No project edits or inspections are generated.

### Go Trace

Trace Go reuses the native configuration snapshot, package preflight, private build artifact and Stop gate. Tests supply a private `-trace` path. Applications receive one explicit flag before the original argument list. Import and capture share the [bounded SDK adapter](API_AUDIT.md#go-trace-t1). It snapshots regular files without following a final symlink, invokes the selected Go executable on a private copy and drains both pipes in parallel. Cancellation is checked during SDK execution and before publication. Project shutdown and trust loss cancel collection. Each tab owns the bytes and event model for its lifetime. Export creates a new file. No web server is started.

[Whole-trace profiles](API_AUDIT.md#go-trace-t3) pass a fixed SDK option and a snapshot to the same adapter. GoPprof decodes binary stdout after a successful exit. The trace UUID, kind and first Sync timestamp stay with the profile in memory and on disk. A matching kind is required before matching name and unit. Navigation retains the recording time cutoff. A standalone pprof carries no trusted trace association.

GoTraceStore uses system/go-tools/traces/<project location hash>. It shares archive publication, checked reads and the history panel with GoProfileStore. The two quotas are independent. Only successfully decoded recordings enter history. Reopening retains the trace UUID and never inserts another record. An invalid archive can be removed. Profile generation, import and history tasks observe trust loss and project closing, even if trust returns before the next checkpoint. Tab disposal also cancels outstanding derivation.

The [timeline](API_AUDIT.md#go-trace-t2) stores relative nanoseconds and references to original events. Transitions close the preceding state on the same resource. Open boundaries and left-censored states retain unknown duration. Rows contain ordered, non-overlapping spans. The painter binary-searches visible bounds, skips subpixel runs and retains individual events for keyboard selection. A filter change or hidden or disposed tab invalidates pending work. A completed index is reused within its tab. Summary and byte export remain usable if an event sequence cannot be indexed.

### Go profiling

GoProfileRunner accepts local Go Test configurations with a single package or selected test files. The process worker rechecks resolved package identity, host compatibility and effective flags, including GOFLAGS and binary arguments. GoNativeExecution keeps the JSON test stream and uses GoBuildArtifact for a fresh binary and one profile. Stop, close and trust revocation share the collection lifecycle gate. A canceled run cannot publish a later result. Regular Run, Debug and Coverage do not request sampling.

GoPprof reads raw or gzip profile.proto data without executing profile content. Bounded input, inflated size, strings, records, fields, stack depth and metric counts limit decoding. The decoder accepts packed and unpacked IDs and values, checks references and sums signed counters with checked arithmetic. It preserves leaf-first stacks, inline frames, function names and source references. Summary displays all metric totals. Save writes the original bytes to a new file, preserving labels and unknown fields. Closing a tab drops its session data.

### Go profile management

Profile Go also accepts runnable Go Build configurations with an explicit output flag. Its value follows local or shared run intent. Only the profiled binary receives the flag and private path. The native process handler owns compilation, runtime environment, console input, cancellation and staging. A finished readable profile preserves the process exit code. Stop discards unfinished collection.

GoProfileStore writes one UUID archive per successful capture or import under system/go-tools/profiles/<project location hash>. A short metadata header and a SHA-256 digest accompany the original bytes. Background work stages each archive separately. Serialized admission and rename enforce 32 entries and 128 MiB per project without eviction. Opening checks size, digest and binary structure. The history panel reads on demand and drops results superseded by newer operations or disposal. Exports use CREATE_NEW. Deletion operates on one checked archive.

Comparison pairs only unique name/unit matches. It aggregates each profile independently, joins by function name and subtracts baseline from current with checked arithmetic. Unresolved location IDs and anonymous function IDs remain separate between profiles. The table reports raw costs including functions present only on one side.

### Go profile visualization

GoProfileAnalysis projects one metric at a time into function totals and a root-first tree. A recursive sample contributes once to a function's cumulative cost and once per distinct calling context. Its flat weight belongs to the leaf. Long additions are checked for overflow. Missing stacks and unsymbolized locations remain visible. Rendering bounds are 1,024 expanded frames per sample, 150,000 path nodes and eight million visits. Summary and Save remain available when a view exceeds a bound.

`goFlameRows` projects the same tree into normalized intervals, leaving gaps for exclusive weight. Zoom rescales existing intervals. Signed measurements use absolute weight for rectangle width and signed values for costs. A background generation per tab guards publication. Navigation uses observed Go sources, unique import paths or absolute SDK paths. It checks document state, file timestamps when recorded, model identity and line bounds. Profile data cannot validate a source revision on its own.

### Go Coverage

C1 consumes only Go-generated text profiles. Each collection owns a fresh staging directory under the execution plan's temporary area. Go Test writes its profile alongside JSON output. Go Build instruments the binary, only the child receives GOCOVERDIR, and covdata textfmt converts its raw directory. Keep main instrumented. Apply package selection at conversion when necessary. The caller owns cleanup, cancellation, process status and completeness. Never substitute an older profile.

C2 uses the platform Coverage executor. The worker preflights the effective Go environment and package graph, including GOFLAGS, before each independent target. Directory runs split at known module roots. Reruns retain the original executor, module working directories and exact per-package selections. Named-file tests include active Go and cgo sources and only the requested test files. Map command-line-arguments back to the verified package for the SM tree.

Each handler owns its queue, input stream, staging areas and immutable result. Stop, project closing and trust revocation close the phase gate. Test failures allow later shards to run. Keep the first nonzero test exit and the actual application exit even when conversion fails. A failed, missing, stale or incompatible part prevents aggregation. The console can still show individual profile totals. Capture the original profile bytes before releasing staging.

Preserve original names, Go byte ranges, NumStmt and counts. Use go list package membership from the selected snapshot, including active replacement and vendor files. Only absolute and explicitly relative paths use filesystem identity. Never search by basename. Resolve each path uniquely before reading source. Translate valid UTF-8 byte boundaries to LF-normalized UTF-16 offsets. Function ranges come from the existing language service. Use intersecting blocks for function totals, group by source metadata for other levels and sum statement weights. A zero denominator has no percentage. Line status uses half-open ranges independently of statement totals.

Duplicate ranges in one profile combine by bitwise OR for set or checked addition for count and atomic. A merge requires complete reports of the same mode, resolved files and verified revisions. Disjoint files form a union. Shared files require identical physical and package identity, SHA-256, range set and statement weights. Keep incompatible suites separate. Reject malformed or unterminated records, empty profiles, invalid offsets and numeric overflow. Bound input to 64 MiB, 500,000 records and 65,536 characters per record. A syntactically valid prefix cannot prove completeness.

Register one native suite per run with data or explicit import. Each suite owns a UUID-named archive in system/coverage/go-tools beneath a project-specific directory. Store the original Go text for each part, a SHA-256 digest, origin, working directory, completeness, expected part count, file identities and revision evidence. The archive is closed before registration. Store no source text or process environment. Bound a suite to 256 parts, 128 MiB of profile bytes and 32 MiB of metadata. The platform persists the list. Reopening does not launch Go. No Coverage and Remove preserve files. Only a separate confirmed action deletes an owned copy.

The worker compares source digests before compilation and after execution. Keep stale data out of current totals. An import records local digests for invalidation and remains unverified. Only allow individual display. Read local project content through the VFS with document and revision checks. Import resolves against the current package snapshot. Raw directories use configured Go covdata textfmt. Original export needs no current sources. Combined export and HTML require verified compatible inputs. Comparison also requires identical file sets. Recheck all inputs before each operation.

Keep one projection for the selected bundle. Generation checks prevent a delayed completion from replacing newer results. The native manager controls selection and visibility. Resolve compatible Go blocks before mapping to ProjectData. Display filters and statement levels affect presentation only. Use bounded document symbol requests from the existing gopls session. Match UTF-16 ranges to Go block offsets. The editor, Project View and Coverage view share that projection. Document and VFS changes invalidate old content. Closing a tab, revoking trust or replacing the selection releases the projection.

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
