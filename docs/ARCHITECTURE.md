# Architecture — current boundaries

Target: exact OpenIDE IC-263.7307.200.5, Java 25. Kotlin/JVM, Gradle monorepo. Separate plugin ZIPs: Go Tools (`io.github.lampatorsherov.go.tools`) and Remote Tools (`io.github.lampatorsherov.openide.tools.remote`). The [requirements](REQUIREMENTS.md) are product targets, [STATUS](STATUS.md) records execution evidence, and [R29](R29_CORRECTION_PLAN.md) records completed corrections. See the [work plan](PLAN.md) for proposed changes. One Go Tools ZIP is intended for both OpenIDE and IntelliJ IDEA OSS 263. Track [product evidence](B9_MATRIX.md) separately for each IDE, including conditional registrations and native behavior.

## Project and toolchain

Dedicated Go project/module/SDK model; native opening/creation and Project Trust. No mixed Go/JVM project model, global Java disable or independent Go semantic index. Do not disturb non-Go projects. The effective Go CLI environment owns module/workspace/build-list/vendor/local-replace resolution; SDK roots and dependency library roots use native platform projection. The project configuration and effective observed state are separate contracts. Detached draft ownership and Apply/Cancel preserve transactional intent; do not mutate global Go env or real files implicitly.

Bounded discovery of installed Go, gopls, optional Delve and optional golangci-lint, with explicit manual overrides. Configured and effective toolchain may differ; represent that distinction. Normal configured Go network/proxy/VCS/checksum/toolchain behavior is preserved. Event-driven synchronization is default-on in trusted projects with a disable switch. Observe actual content/module/local replacement/vendor trees only, never automatic volume roots or potential ancestor directories. External manifests and missing replacements are exact path probes on IDE activation and Go execution, using the existing coalesced scheduler; no extra watcher service, polling or unconditional Go queries. Directory events use both sides of a move or rename within the same editable roots as source files. A change invalidates the package revision even with automatic sync off. The background probe compares SHA-256 for a regular Go-selected external workspace file of at most 1 MiB. Other exact inputs retain metadata checks. The resolution worker samples the selected file before go work edit and after resolution to detect concurrent edits. External workspace manifests do not grant LSP an arbitrary parent tree. SDK projection is independent of failed dependency metadata. No public plugin-managed network services or automatic tool installation.

GoLibrarySynchronizer may be created by a worker while the UI thread requests the same service. Its constructor subscribes to changes without acquiring a project model read lock. The first nonempty VFS callback or the callback before a roots change captures the content and exclusion baseline. Resolution still reads current roots at start and checks them again before publishing.

SDK reconciliation uses one project ticket per selection. The EDT commits the native SDK, publishes the provisional library roots and asks the synchronizer to queue resolution. Each step checks ticket ownership. An accepted refresh can defer replacement for an explicit SDK with a valid home or hold the trust-restoration barrier. Failure or cancellation releases the matching attachment immediately. A committed native write survives a later library failure. See [B1.2](API_AUDIT.md#sdk-attachment).

### Workspace library publication

The resolver indexes absolute normalized main module directories separately for each current context. The first module at a directory wins. It retains the member path for the library root and the directory name for an unmatched member. Matching costs one pass over the modules and one lookup per eligible member. Presentation sorting, VFS checks and native indexing have separate costs.

A GoLibraryPlan carries bindings and presentations from resolution through VFS discovery and publication. A configured SDK is provisional until Go reports an effective toolchain. SDK reconciliation reuses settled bindings. Invalidation drops the stale plan. The background task prepares the native change under read access after targeted VFS refresh. A superseded native set can be matched again against the live VFS before the write. Publication validates request ownership, the prior library list and each candidate's current URL and validity before replacement. Label-only changes still redraw the view without firing a physical roots event.

### Toolchain diagnostics

The resolver and preflight share [GoDiagnostics.kt](../plugins/go/src/main/kotlin/io/github/lampatorsherov/openide/tools/go/GoDiagnostics.kt). Only complete version tokens and the exact local flag enter the typed cause. The workspace context, required version, running version and local flag distinguish causes. Matching facts retain each member and operation as ordered occurrences. Raw stderr stays out of the report. This parser does not choose an SDK, compare versions or change the environment.

### Service process deadlines

`goWaitBounded` starts the monotonic wait budget after closing stdin. Each wait requests at most 50 ms or the remaining time, whichever is shorter. On wakeup, cancellation takes precedence over output overflow, then expiry, then the exit code. At equality the budget is exhausted. The OS may wake a waiter late. Launch, final stream joins and process cleanup have separate lifetimes. This budget never limits a running user program or debug session.

## Editor and lifecycle

One native platform LSP client for gopls, sole Go semantic authority. TextMate/lexical helpers supply non-semantic highlighting and editing; theme-aware semantic attributes and manifest highlighting use native color settings. Code Vision, relations, navigation, hover, imports and supported actions reuse that session. Work is bounded, revision-aware and cancellable; do not publish stale counts/targets or fake unknown results. Preserve narrowly scoped native compatibility boundaries identified in [API_AUDIT](API_AUDIT.md); no speculative timers, repeated synthetic events or duplicate indexing. Do not infer platform feature absence solely from missing plugin code.

## Refactoring preview

The editor requests a range once from its existing client. A user choice may resolve an action once or request Rename. Only the explicit preview owns these returned edits. It never forwards a command. Normal intentions, Generate, Rename shortcuts and workspace callbacks keep their native owner.

Capture the active editor, selection, caret, client, project epoch and open documents before the request. Resolve URIs and validate UTF-16 offsets off the UI thread. Check the entire set again after the dialog under the write lock. A single named command applies descending ranges and provides global Undo for multiple documents. Cancel closes the preview before any write. Unexpected write failures trigger restoration in reverse order and propagate with any rollback errors. No explicit saves or VFS creation. See [limits](API_AUDIT.md#b7-refactoring-and-generation).

## Explicit GOPATH projects

When the launch environment disables module mode, discovery starts from eligible content roots and skips manifest traversal. A package query requires the effective Go environment to report GO111MODULE=off and the canonical project directory to be a strict descendant of a GOPATH src entry. The selected project is the query and watch boundary. Do not promote a GOPATH entry, its src root, a sibling or a discovered ancestor. Keep module-mode bootstrap hints separate from GOPATH sessions. Module-less directories outside this scope retain their previous behavior.

## Editing scope

The editor can use lexical Go behavior in a mapped .go scratch. The project source predicate excludes scratches even when their file type is TextMate. No external folder is added for a scratch. The same document prefix used by Enter protects template expansion inside raw strings and comments. The IDE owns template variables, Tab traversal, undo and scratch creation. Project postfix choices come from the active gopls client.

## Native hierarchies

The IDE owns hierarchy actions, expansion and view lifetime. Go Tools relies on the project gopls session. The acceptance companion checks a finite set of protocol edges independently of what the IDE displays. It records the self-call once, checks the terminal function and prepares a fresh root after an editor change. No hierarchy index, background traversal or extra language server is installed.

## Navigation ownership

The IDE owns type navigation, file structure and Search Everywhere. Go declaration, usage and implementation targets share the current gopls session and validated local file coordinates. Changing the selected editor cancels the old request and invalidates delayed target opening even if both editors remain visible. A canceled or unanswered reference query cannot supply a count. The [I20 project](SMOKE_TEST.md#b61-native-navigation) exercises these paths separately from the shared editor fixture.

## gopls settings

Analyzers and gopls share one GoGoplsCatalog per settings dialog. A visible page owns at most one pending worker. Recheck the executable stamp off the EDT on return. Refresh forces a read. An unsaved executable change requires explicit Refresh. Hiding the owning page or disposing the dialog cancels its job. Project reads require trust. No separate gopls session, startup scan or polling.

GoGoplsSettings projects the current application controls and Advanced JSON or the project Environment draft. The application controls own formatting, semantic highlighting and their known hints. A new server hint can live in Advanced without shadowing those controls. Project options merge per key. GoSettings.combineOptions provides the same merge for preview and publication. Effective JSON includes the draft's package resolution flags, while portable settings exclude flags, environment, SDK and tool paths. The existing settings transaction triggers reconciliation after Apply.

GoAnalyzerDraft edits explicit `analyses` entries and the optional `staticcheck` boolean in the current Advanced JSON or project Environment draft. Inherit removes a key. Returning to the original overrides restores the original text. Table edits may reformat JSON. An invalid or ambiguous draft disables table edits without rewriting the text. No server defaults are persisted.

Resolve project and application values per key. A named override wins over the Staticcheck group. Use the server default for remaining rules. Resolve before filtering. The project view requires trust and reads the saved application draft. On load or Refresh it snapshots the active descriptor's observed diagnostic levels by source. [G2](API_AUDIT.md#gopls-g2) describes the metadata boundary.

## Lint defaults

GoLintDefaults holds an unpublished draft on the application settings page. Loading rules requires a verified executable and an enabled draft. A background task rechecks the executable and reads bounded help output in a temporary directory. Reset, disposal and a changed executable invalidate pending replies. Opening the page only restores saved selections.

For each check, resolve the configuration in the target directory before composing arguments. A file wins as a unit. With no file, add only the selected defaults supported by the installed CLI. Apply the same decision to manual checks, saved packages and rechecks. The results caption reports the source. [B5.4](API_AUDIT.md#b54-lint-controls) leaves editor formatting and fix ownership unchanged.

## Editor warning lifecycle

The analyzer catalog identifies each gopls rule and its default. Application and project drafts determine the effective setting. The active descriptor records observed severity by diagnostic source. That history survives a fix in the same session. [U44](SMOKE_TEST.md#b53-editor-diagnostics) checks the current document, editor highlighting and Problems rows together, with a second warning to detect a cleared view. The IDE owns navigation, the gopls action and Undo. The optional lint service remains disabled during this check.

## Optional lint

GoLintSettings owns the local executable and opt-in. Checks run through the configured Go environment with automatic CLI fixes disabled. A manual run takes priority. A completed save can queue one package check after native save actions, with dirty inputs excluded. Stale findings lose their editor markers. The Problems integration is optional.

GoLintFix accepts a verified single replacement after preview and confirmation, saves the file and schedules a recheck. Preserve Undo and keep diagnostic-only findings navigable. The [CLI contract](API_AUDIT.md#golangci-lint-l3) and [branch evidence](SMOKE_TEST.md#golangci-lint-l3) distinguish this path from unavailable tools.

The [B5.2 runner](SMOKE_TEST.md#b52-live-lint) installs the current CLI only inside GitHub jobs. The plugin keeps its existing opt-in policy. The result view counts started and completed checks separately and exposes the source snapshot already retained for navigation. Both save and lint checks use the same native Actions on Save controls in the acceptance companion.

## Machine-local project paths

The default native filesystem supplies the absolute project descriptor. Local settings use the VFS anchor and the remaining path components. Normalized aliases of one logical descriptor keep the same SDK choice. A copy or move to a distinct descriptor starts without that local choice and can inherit application defaults. A symlink shares a choice only when the VFS resolves the same logical binding. The old location retains its own key. Neither physical file equivalence nor a generic provider scheme identifies a project.

## Explicit module maintenance

Download, Verify, Tidy, both Vendor actions and Workspace Sync show a native confirmation with the command, escaped path and potential impact. Cancel returns before saving documents or constructing an execution. The action rechecks the target after confirmation. The running Go Tool invalidates package observations after any exit of a potentially writing command, including Verify, failure and Stop. Automatic refresh still follows project policy. Stop provides no rollback.

Manifest-context operations use the existing one-shot native Go execution profile, with exact active manifest/workspace preflight and saved project SDK/environment. Version discovery is an explicit bounded Go CLI query, followed by user selection and exact `go get`; never a separate proxy client, automatic upgrade or vendor/replacement override. Current dependency observations provide source/manifest navigation only, not a new graph resolver. `go mod graph` supplies actual edges for an ephemeral native editor diagram (F17); `go list -m` supplies active roots. JGraphX is presentation-only; the existing bounded CLI path and exact current observation navigation remain authoritative. No broadened watcher scope or project-root traversal.

## Execution

Native RunManager Build/Run/Test/Go Tool configurations, Go execution plans with argument lists (not shell concatenation), effective working directory and environment, native console and SM test event tree. Before Launch uses a one-shot profile with the same execution engine. The first start or refusal for that exact execution environment settles the decision. Cancellation and project disposal can still veto success. The startup subscription ends before the native progress dialog waits for the child. Only a completed, successful command in a live trusted project allows the parent to continue. [Startup checks](SMOKE_TEST.md#b14-before-launch-startup) cover the two phases separately. The SM locator resolves nested test events to an unambiguous current parent declaration. Failed-test selection preserves package and subtest identity across shards. Local execution is independent of Remote Tools. Portable/shared vs local configuration state must not leak machine paths or sensitive environment. For Files, the test input is the active package sources and explicitly selected test files. Package includes the complete package. Run generates fuzz inputs, while Debug and Coverage replay existing inputs. Coverage runs on the same execution path. Profiling and tracing use this runner too. Remote execution remains deferred.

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

### Native save and commit checks

Go Tools exposes formatting and import optimization through the existing gopls integration. The platform owns save scheduling, Undo, directory formatting and VCS checks. The separate opt-in lint listener remains independent. When native pre-commit formatting leaves the document intact, I13 checks the workflow evidence and records this outcome. The import stage carries the observed body through unchanged. The product never reapplies formatting to enforce a test result.

The I13 companion opens a second fresh module in its own frame through the same GoProjectOpenProcessor import task as an ordinary fresh root. Only the runner creates and trusts this temporary path. The companion disables automatic unused import removal while observing platform actions, restores application settings and closes its project in cleanup. File observations run off the EDT. The companion awaits the platform save queue and compares the next clean save with the previous snapshot. The runner then checks the working files and Git index outside the IDE.

### Chart selection

The flame projection links each occurrence to its parent and first child during background construction. A horizontal move uses the row index and checks the zoom ancestor by identity. Selection survives pixel rounding, including frames too narrow to draw at the current scale.

GoTraceCursor stores lane and event indices. Vertical moves use a binary search for the original time on each lane, choosing the closest interval across gaps. Horizontal moves preserve SDK order and reset the time reference. Shift extends from the initial event. An unfinished event contributes only its recorded start. The range measures time and can drive zoom. Derived profiles still cover the entire recording.

Both charts install focused Swing key bindings, expose the selection as an accessible description and paint a focus outline inside the visible area. Enter and the toolbar use the same guarded source navigation.

### Go Coverage

C1 consumes only Go-generated text profiles. Each collection owns a fresh staging directory under the execution plan's temporary area. Go Test writes its profile alongside JSON output. Go Build instruments the binary, only the child receives GOCOVERDIR, and covdata textfmt converts its raw directory. Keep main instrumented. Apply package selection at conversion when necessary. The caller owns cleanup, cancellation, process status and completeness. Never substitute an older profile.

C2 uses the platform Coverage executor. The worker preflights the effective Go environment and package graph, including GOFLAGS, before each independent target. Directory runs split at known module roots. Reruns retain the original executor, module working directories and exact per-package selections. Named-file tests include active Go and cgo sources and only the requested test files. Map command-line-arguments back to the verified package for the SM tree.

Each handler owns its queue, input stream, staging areas and immutable result. Stop, project closing and trust revocation close the phase gate. Test failures allow later shards to run. Keep the first nonzero test exit and the actual application exit even when conversion fails. A failed, missing, stale or incompatible part prevents aggregation. The console can still show individual profile totals. Capture the original profile bytes before releasing staging.

Preserve original names, Go byte ranges, NumStmt and counts. Use go list package membership from the selected snapshot, including active replacement and vendor files. Only absolute and explicitly relative paths use filesystem identity. Never search by basename. Resolve each path uniquely before reading source. Translate valid UTF-8 byte boundaries to LF-normalized UTF-16 offsets. Function ranges come from the existing language service. Use intersecting blocks for function totals, group by source metadata for other levels and sum statement weights. A zero denominator has no percentage. Line status uses half-open ranges independently of statement totals.

Duplicate ranges in one profile combine by bitwise OR for set or checked addition for count and atomic. A merge requires complete reports of the same mode, resolved files and verified revisions. Disjoint files form a union. Shared files require identical physical and package identity, SHA-256, range set and statement weights. Keep incompatible suites separate. Reject malformed or unterminated records, empty profiles, invalid offsets and numeric overflow. Bound input to 64 MiB, 500,000 records and 65,536 characters per record. A syntactically valid prefix cannot prove completeness.

Register one native suite per run with data or explicit import. Each suite owns a UUID-named archive in system/coverage/go-tools beneath a project-specific directory. Store the original Go text for each part, a SHA-256 digest, origin, working directory, completeness, expected part count, file identities and revision evidence. The archive is closed before registration. Store no source text or process environment. Bound a suite to 256 parts, 128 MiB of profile bytes and 32 MiB of metadata. The platform persists the list. Reopening does not launch Go. No Coverage and Remove preserve files. Only a separate confirmed action deletes an owned copy.

The worker compares source digests before compilation and after execution. Keep stale data out of current totals. An import records local digests for invalidation and remains unverified. Only allow individual display. Read local project content through the VFS with document and revision checks. Import resolves against the current package snapshot. Raw directories use configured Go covdata textfmt. Original export needs no current sources. Combined export and HTML require verified compatible inputs. Comparison also requires identical file sets. Recheck all inputs before each operation.

Keep one projection for the selected bundle. Generation checks prevent a delayed completion from replacing newer results. The native manager controls selection and visibility. Resolve compatible Go blocks before mapping to ProjectData. Display filters and statement levels affect presentation only. Use bounded document symbol requests from the existing gopls session. Match UTF-16 ranges to Go block offsets. The editor, Project View and Coverage view share that projection. Document and VFS changes invalidate old content. Closing a tab, revoking trust or replacing the selection releases the projection.

### Test files and editor execution

The first package query supplies active Go and cgo sources and eligible test files. Files expands the selection once for Run, Coverage and Debug. The package probe placeholder must never reach the compiler in named-file mode. A missing test helper remains a compiler error. Native SM reruns retain the file list and use anchored component patterns. Debug compiles privately and replays the selected corpus.

Navigation uses the current graph, with an explicit choice for multiple targets. Example markers combine document symbols with test metadata on the same gopls client. Only explicit confirmation of a saved directive can start the single-line generator. Existing Go Tool runs own the process and cancellation. No editor timer runs commands.

### Debug

The standard Debug executor selects GoDebugRunner. A frozen configuration keeps Before Launch, project trust, tool selection, effective Go environment, target validation and native cancellation. GoNativeExecution compiles to private staging with `go build` or `go test -c`. Debug skips output publication. Only a fresh runnable native artifact can reach Delve. The test binary receives translated `-test.*` options and runs from the resolved package directory. The explicit binary and attach action supplies a transient profile without storing machine-specific fields.

GoDebugProcess bridges XDebugger to one DAP session. A dedicated reader completes the single outstanding request and dispatches events. The worker serializes commands and breakpoint replacement per source. Frame and variable references belong to one suspension. A new stop invalidates old requests. Frames use VFS source positions. Delve owns path substitution, conditions, evaluation and goroutine state. The adapter limits frames to 8 MiB, queues at most 1024 commands, and enforces request deadlines. There is no idle polling. Project closing, loss of trust and Stop wake the session worker.

Local launch uses a private `dlv dap --listen=127.0.0.1:0` process. Stop requests termination for launched binaries and detachment for attached targets. Remote attach connects to a user-provided loopback port, without a local debugger or plugin-managed SSH. Remote server lifecycle depends on its launch mode. Remote Tools remains independent.

Function and instruction breakpoints are project breakpoints. The worker replaces each changed DAP family as a complete list, including empty lists, and matches stops by family and DAP ID. Two native default breakpoints represent the Delve exception filters. Filter updates wait for a suspension if Delve is running. A capability mismatch leaves an unsupported breakpoint unbound.

Data breakpoints use the selected paused frame and dataBreakpointInfo. The session owns the verified list. No data IDs are written to XDebugger XML. Applying edits from an obsolete suspension is rejected. Mute on resume amends watchpoint conditions to false until an unmuted resume. Set Value uses the original variable container and name, rejects obsolete contexts and requests a view rebuild on the EDT if the same suspension remains active.

Register values come from the selected frame's Registers scope. The session negotiates memory references and gates memory and disassembly on separate adapter capabilities. Expanding Memory requests 256 bytes plus one byte of lookahead through an opaque variable handle. The next request begins at the lookahead byte. The disassembly dialog requests 32 instructions at a time, anchored at the frame PC or a selected address. It discards stale results and closes on resume or stop. All DAP calls stay on the session worker.

Core mode opens two distinct, readable local files through a transient profile. The adapter launches in core mode with stopOnEntry. The process skips breakpoint setup, blocks execution, mutation and command evaluation, and disconnects without terminating a target. It prefers Delve's selected goroutine when available. Ordinary watches, source substitution and frame inspection share the live session path.

Optional pprof label keys are frozen with the session. Only Delve assembles thread names. The IDE continues to select goroutines by ID and frames by their suspension-local identifiers.

Debug preferences use the existing application draft and are frozen for each session. The direct target can override Stop on entry. The local picker only enumerates processes on demand, shows PID and executable basename, and retains a start instant when available to detect PID reuse. Target details and ordered mapping pairs remain transient. Delve applies first-match prefix substitution both ways. The worker checks only the local directories.

A process handler exposes a stable input stream before compilation for local exec only. A bounded queue feeds a single virtual thread writing to the private adapter's stdin. DAP framing uses the socket separately. Closing input drains accepted blocks and sends EOF. Cancellation discards pending input. Trust loss and project close cover preparation and compilation. Stop wakes an idle session, cancels startup waits and shortens an outstanding request to at most one further second. Disconnect uses a separate deadline when the transport is usable. There is no automatic reconnect.

Hover uses a bounded lexical range and the document's existing lexical state cache. XDebugger evaluates the selection in the chosen Delve frame. Inline positions are limited to unshadowed direct Locals children with matching evaluate names on the paused line. No extra evaluation, document writes, semantic index or editor polling. Debug maps an exact fuzz target and optional case to an anchored test run in the existing private test executable. Normal Run keeps Go's fuzz engine.

### Run gutter and test state

The editor derives main, test and benchmark targets from the existing gopls session and current package membership. Native gutter menus and Run from Context share the verified selection. Matching configurations can be reused. Editor rendering and shortcut lookup perform no filesystem or RPC work.

Execution collects optional declaration locations for up to 64 test files with one shared 1.5 s RPC budget. An unavailable location does not block the test process. A completed top-level result invalidates the previous icon for that test in the exact package and workspace. Only a verified current source can provide a replacement. The bounded workspace store retains up to 4096 entries keyed by package, directory, workspace, file URL and declaration. The SHA-256 fingerprint covers saved declaration-file contents. It does not cover every package input. SM history remains independent.

## Forms and presentation

Build and Environment use the same selected-entry view as other observations. Only simple GOOS, GOARCH and CGO_ENABLED tokens are displayed verbatim. The row contains the masked presentation before selection, filtering or copying. A warning opening Dependencies selects the first diagnostic on initial publication and leaves later selections alone. The bounded text starts with the reason.

Application settings keep one scrollable tab row. Analyzers derives its visible summary and accessible description from the selected resolved row after selection, filtering and editing. Source identifies the analyzer family. From identifies the layer or group controlling its effective state. The summary is independent of the description and its observed severity.

New Project validates active draft inputs in field order. Directory, SDK and member metadata checks run in the progress task. GoCreationProblem carries a field and an optional nonblank member index across that boundary. The wizard maps the index to the displayed line and supplies the actual focus target to ValidationInfo. Name and Location belong to the native wizard, so a destination conflict uses a shared focusable explanation. Each edit restores the prior accessible description and invalidates queued focus work. Create rechecks the plan in setupProject before handing it to the builder.

The New Project grid measures a GoWizardCell before allocating its final column. The cell requests 220 scaled pixels or the control minimum if larger. It recomputes height from the assigned width on resize. The existing GoValueAction uses native metrics to place the buttons. GoComment measures wrapped policy and workspace help in that same column. Only the main wizard uses the adapter.

Native settings/wizard/fragments, Go-specific project pages and draft/observation state. GoForm focus ownership: nearest showing form handles non-temporary keyboard traversal FOCUS_GAINED, revealing selected row/cell/caret or normal control through nested viewports. Mouse/programmatic focus must not move pointer targets; explicit validation navigation may reveal fields. H17.2: unfocused comment/advanced JSON text updates do not scroll an unrelated control off screen; focused editing retains caret reveal. No special DPI branch. Target and Output selectors reserve space for their longest label and use the full row when stacked.

## Acceptance and delivery

Separate opt-in companion plugin (`acceptanceChecks` with friend paths) and native/product fixtures; none belongs in production. Python runner owns disposable state, timeout/process cleanup and report validation; companion owns actual IDE actions and AWT/Swing evidence. Native/GUI are manually dispatched, Build/host automated. No independent GoLand installation/license required. See [runner](../tools/acceptance/README.md) and [smoke procedure](SMOKE_TEST.md). Build checks both production distributions for descriptor and action integrity and screens Go Tools for known test and engineering class names. See [remaining verification gaps](STATUS.md#open-findings).

CI compiles/packages on the exact vendor SDK. API presence, source checks, compile, packaging, host, native and real IDE runtime are distinct evidence. Back compat is not considered until explicitly reinstated; do not preserve old formats or IDs solely for migration. Exact SDK and platform boundaries, safety and accepted functional contracts are not relaxed. No release/merge without owner approval.

## Remote Tools

Independent early-stage EEL/NIO/SSH/WSL research; no actual remote project implementation asserted. SSH first, WSL separately. No local mirror substitute or proprietary dependencies. Deferred until the Go feature release; separate from R29.
