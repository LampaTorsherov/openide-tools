# Architecture

## R28-H.2.1 workspace observation boundary

The Go resolver records exact possible go.work identities along its query directories' ancestor chains whenever effective workspace mode is not off. A missing file is still an observation input, never a resolved workspace. Active context and build list remain solely Go CLI results. The existing library synchronizer supplements its recursive roots with flat watches of candidate manifest parents not already covered, while matching exact manifest events through its existing VFS subscription and debounce. These new flat roots are not recursive discovery/event roots; no additional watcher service, polling or unconditional Go query is introduced. Actual platform behavior remains CI_PENDING.

## R28-H.17.1 form focus ownership

Only the nearest showing GoForm handles a non-temporary keyboard traversal FOCUS_GAINED event. The listener is attached/detached with the form; it performs no deferred scrolling on mouse/programmatic focus. The active row/cell/caret or ordinary control is revealed through nested viewports from inner to outer, propagating only the exposed region. Explicit invalid-draft navigation opts into the same reveal helper. Selection and native pointer/keyboard dispatch remain native. No new timer or platform-private API; target runtime pending.

## Acceptance isolation

The opt-in acceptance compilation is a separate companion plugin with a declared dependency on Go Tools, compiled with friend paths to assert existing internal services. It is not shipped with Go Tools and adds no test hooks or network server to production. A host Python launcher owns disposable state, timeout/process cleanup and report validation; the companion owns real IDE actions, assertions and AWT/Swing evidence. Native platform fixtures remain independently optional. See `tools/acceptance/README.md`.

## dev.36.2.4 — CI and ownership changes

The host matrix runs the same native CLI and executable-fixture checks on two Go versions. The product job uses one vendor SDK and the existing separate plugin distributions. Verification and diagnostic data stay outside both distributions. Routine jobs compare Kotlin warnings to the per-file visibility allowances and the single project-opening compatibility call. The manual diagnostics option adds target API inspection, serialization and compatibility checks.

Detached SDK instances have an identity ledger. A successful native addition transfers ownership even if rollback later removes the registration. On a partial root commit, the observed settings become the new baseline. A retry retains the requested roots only when every module still represents its own previous or requested state. The Before Launch editor binds immutable IDs at display time and checks the current registry again before changing a task.

## dev.36.2.3 corrective contracts

The installed SDK directory is distinct from a launcher file identity. The SDK registry preflights the selected home and compares canonical directories; ordinary discovery remains PATH/GOROOT-only and never registers. A successful package query may yield zero packages; required module-list metadata is still mandatory. Structural source-file VFS events under editable roots share the existing resolver scheduler; normal text content edits do not add a synchronization trigger. No second index, watcher, timer or resolver is introduced. TextMate continues to own Go lexing; a narrow highlighter delegate maps known literal scope attributes onto the same user-configurable keys as gopls semantic tokens. Project configuration and effective observation remain separate views of the same draft/snapshot contracts.


## dev.36.2.2 — corrective boundaries

Project Structure keeps one Configurable and one draft across seven native-style navigation pages. Observations are typed rows; selected detail is read-only. Wizard advanced settings operate on a separate draft. The last confirmed routing-root hint is machine-local, size bounded and tied to local topology/metadata and structural inputs; it is not an authoritative resolver or semantic index. Fixed native descriptor roots still require replacement for a genuine routing change. Go TextMate indent queries reuse the existing lexical GoIndent rule with no PSI mutation; other TextMate files retain their native provider.


Exact target OpenIDE 263.7307.200.5, Kotlin/JVM 25, Gradle monorepo. Plugin IDs `io.github.lampatorsherov.go.tools` (Go Tools, dev.35 onward) and `io.github.lampatorsherov.openide.tools.remote`; independent install and versions. Accepted engineering baseline: Go 0.1.0-dev.6 (scoped runtime evidence), Remote 0.1.0-dev.2 (not installed for engineering acceptance). P2a dev.4 formatting and semantic acceptance confirmed by user.

## Go Tools

- Native IntelliJ UI, project/SDK and language integration; one native LSP client for gopls, sole language semantic source. Delve DAP and Go toolchain supply debug/build/test/profile information. No go-codelens-ls, additional type checker, custom semantic index or custom analysis. Code Vision/gutter must reuse references/implementation from that session; lazy, cancellation and revision-aware. LSP4IJ is not an editor dependency; DAP frontend reuse remains an independent option.
- Project Model & Lifecycle: recognize Go project early, use a dedicated Go-only project/module/SDK model; do not support mixed Go/JVM models, do not interfere with unrelated JVM projects. SDK and module setup before unnecessary JVM work where supported; no global plugin disable. Actual isolation requires proof of platform hooks. Generic no-JDK metadata fixture is diagnostic only.
- Toolchain and config: discover installed tools in target environment with manual override, no plugin-managed auto-install. Project environment inherited/overridden explicitly, no imposed network restrictions. Normal Go toolchain/gopls network operations are permitted for event-driven dependency synchronization (target default on, trusted projects, project off switch), module resolution and toolchain selection. No cache-only mode. Explicit maintenance actions for tidy/upgrades/vendor; no independent public service requests or public vulnerability database features. Vulnerability actions and scans default off; corporate database only with explicit configuration and opt-in, no public fallback. Go settings, Editor settings and native actions share config state.
- Execution: native Run Manager, Test Runner, XDebugger, console and coverage. Path/URI/process context is environment aware, not tied to local Windows. No monolithic abstraction until remote gate establishes API. Existing dev.4 LSP remains local-only, starts in trusted projects using explicit local executable.

Engineering probe: application-scoped temporary Settings page passes a limited gopls configuration at initialization/through workspace configuration, still needs restart; manual gopls path remains. Existing formatter override retained; forced GOTOOLCHAIN override removed. On-demand LSP query against existing client; manual native popup proves relation UI path. LocalToolProbe executes only its own generated fixtures and a small diagnostic DAP sequence on loopback; not the final execution or debug frontend. Native Run Probe runs only `go version`. No new routine indexing/background tasks. Actual Code Vision provider, test tree and XDebugger integration still pending; The engineering CI produced an exact API audit; routine CI no longer runs it.

## Remote Tools

Investigate EEL descriptor/provider and NIO/VFS native project integration first, use available agent only if independently usable/licensed. SSH and WSL different connection strategies; prefer native split mode if fully available. Current probe inspects existing local or WSL project environment on explicit user action; no new SSH provider/agent deployment implementation. Actual SSH root, file updates, execution, terminal/Git and reconnect must be separately demonstrated. No mirror fallback without user decision.

## Delivery

CI uses exact vendor SDK and sidecar checksum; pin independently observed digest when possible. Compile/package both plugins. The targeted SDK audit runs on diagnostic requests or a failed build after SDK acquisition. Native runtime smoke, protocol proof, static signatures and source checks separate. No claim beyond evidence. No merge or release publication without user approval.

## Final engineering gate (dev.6)

Go-first feature development, Remote deferred. The working native gopls settings, full-document formatting, inlays and semantic highlighting are retained. Native inheritance-marker and semantic-token color customization signatures are in the exact SDK audit; actual automatic Code Vision and markers remain implementation work. Native Run Probe and Delve DAP prove separate layers, not a production runner/test tree/debugger. Dedicated project opening must initialize its model before Java-specific setup; existing Java-backed project conversion requires explicit consent and must preserve user files. Do not promise complete elimination of global JVM work without fresh startup evidence. No further standalone user probe rounds required; verify implementation through feature acceptance and CI.


## Go 0.2.0-dev.1 implementation slice

The first product candidate introduces the local Go-only model, settings/tool discovery, LSP editor adapters and native execution/test adapter. Existing LSP integration is retained; no new semantic engine, index, polling or second server. Fresh project model owns module/SDK roots without Java SDK; global platform Java jobs are not intercepted. Existing project migration and remote environment abstraction are deferred. User-specified environment and Go commands are preserved. UI and execution are separate from discovery; explicit Detect checks versions off the UI thread. Code Vision work is capped and uses the platform's pass rather than a scheduler. `GoIndent` is deliberately conservative; it does not attempt full parsing/formatting and declines inside raw strings/block comments, large prefixes and multi-caret use. Test events use tool output, not source inference. Native debugger and profiling/coverage UI remain separate pending implementation.

Dev.6 UX correction: preserve native LSP and Go project opener; root settings and compact forms share existing state. Supplemental relation gutter reuses the bounded Code Vision documentSymbol/implementation pass and publishes editor-local markup on EDT, without a new server/index. Native forward interface marker retained. Go Build action uses a transient native run configuration (build-only), without modifying saved configurations. Go test event adapter uses active parent identities from Go JSON names, not separate source analysis.

## dev.10 correction: editor and execution lifecycle

Separate native usage and implementation Code Vision providers consume cached editor-scoped results. Event-driven pooled computation uses one worker per editor and a global concurrency bound, shares the relation results with gutter, and never waits on the EDT or in a native highlighting read action. No per-keystroke literal markup. Candidate editor-local color scheme normalization runs at editor creation; semantic built-ins are classified by gopls tokens. Run configuration options match LocatableConfigurationBase. Preserve the platform's LSP initialization capabilities.

### Editor scheduling after dev.30

Use actual document, VFS, editor focus/caret/selection/lookup and server lifecycle events. One debounce per subsystem is for coalescing, not recovery. An unsuccessful unchanged snapshot is not a reason to schedule another attempt. Preserve explicit cancellation, version/identity checks, bounded background concurrency and finite continuation of unprocessed Code Vision declarations. Native LSP owns file synchronization and highlighting; target resolution is read-only and does not fabricate file events. A verified deferred import plan is reused rather than issuing another RPC. Any compatibility recovery must be narrow, evidenced, and independently removable. Dev.33 removes the dev.29 orphan-inlay recovery and leaves native inlay ownership with the platform. Automatic imports use a single server organize-imports action, admitted only when a syntactic safety check proves removal of diagnosed unused imports and unchanged retained import identities and source body. This is edit validation, not a local semantic engine.

### Native inlay compatibility (dev.34)

The Go descriptor uses the pinned platform's internal Lsp4jServerWrapperCreator hook, forwarding LanguageServer and TextDocumentService through standard Java interface proxies to the same original instance (including default methods). Only the successful inlayHint result is normalized from null to an empty list; failures and cancellation are propagated. This occurs before the platform cache distinguishes full and failed results. Native cache, scheduling, rendering and ownership remain authoritative. No independent session or external process. Keep the adapter independently removable when the upstream client distinguishes valid null from missing/failed requests.


### Workspace stabilization (dev.36.1.1)

Configuration remains distinct from observed state. In addition to physical routing and workspace roots, each LSP descriptor captures the semantic resolution state: member set, toolchain, active vendor mode, resolved dependencies and package paths, availability and effective environment. Compare only published changes, not progress or diagnostic wording. Reconcile through the existing native restart path on a changed session input, including recovery from a failed graph with identical routing roots. The original single-flight resolver owns publication and cancellation. Vendor root creation/copy and old/new rename/move paths use the existing VFS debounce. Synthetic library projection includes vendored dependencies inside content without new persistent module roots or custom indexes; exact native indexing/Reader Mode behavior is a runtime gate. Stage timings contain only numeric durations and fixed command categories; errors expose allowlisted facts, not raw stderr or environment.


## dev.36.2 Foundation checkpoint

`GoHostEnvironment` owns host path spelling, environment-key comparison, bounded SDK candidate sources and GOENV location. `GoSdkHome` separates filesystem shape from actual local `go version` validation. The validation-only environment prevents implicit toolchain download and does not change ordinary command policy. `GoProjectConfiguration`/`GoConfigurationLayer` remain persisted intent; `GoProjectCoreDraft` and `GoConfigurationDiff` stage existing project Settings changes separately from observations. `GoCommandIntent` selects flags for current consumers without yet representing the complete context/cwd/argv plan. `GoProjectionBinding` retains context/module/source associations before native root deduplication; `GoQueryDiagnostic` records typed process failure occurrences while preserving current safe display. These are incremental contracts, not completion of W16/W20. Native environment/provider identity, transactional staging, observation subscription and lifecycle coordination remain open; see STATUS.

### dev.36.2 lifecycle candidate

`GoLifecycleCoordinator` (project service, EDT state) is the sole product caller of native start/stop. Native editor callbacks are demand signals, never retained starters. SDK attachment, configuration diffs, terminal sync observations and content/trust changes reconcile the same immutable session intent; pooled discovery results are generation-checked. `GoLifecycleState` owns desired/pending/applied intent. Native manager still owns client/process/document lifetime and native manual controls; `clientAdded` acknowledges actual descriptor registration, not server initialization. Explicit existing-client SDK replacement waits for attachment and first terminal resolver observation when automatic sync is enabled; first demand starts with known local roots. The manager has no cancellable start receipt; silent drop/dedup and manual-control races need exact native acceptance. No polling or fabricated events.

Actual workspace contexts select initialize folders; routing additionally includes base, current editable and projected roots, collapsing contained coverage. `GoLibrarySynchronizer` retains separate settled vs in-flight observation, and owns resolution task cancellation, not LSP processes. Physical library diff emits native roots change; presentation-only redraws ProjectView; session intent excludes labels/build-only flags. Exact IDE behavior, initial/SDK start counts, external-only editor demand, trust and provider identity are pending.

### dev.36.2 Project UX checkpoint

`GoNewProjectPolicy` builds a write-free creation plan, consumed by the existing optional Java wizard/builder. `GoProjectDraftFields` is shared with `GoProjectConfigurable`; the latter presents one baseline/draft and observes the existing synchronizer on EDT. Observations cannot overwrite the draft. Explicit Refresh reads saved settings. `GoSdkRegistryEditor` stages table changes and preflights open project references, then attempts compensating rollback if core Apply fails; this is not an ACID cross-store commit. The builder attempts cleanup of only newly created, unchanged VFS files on failure; platform metadata is outside its ownership. `GoNewManifestAction` creates one manifest in the chosen directory without changing workspace membership. Existing lifecycle owner stays responsible for LSP reconciliation. The GT corrective candidate adds conditional Settings registration, stable observation identity (including cross-page selection), and typed field/layer routing for validation; native behavior is an acceptance gate. Earlier W15/W16 details and remaining gates are tracked in STATUS.


### dev.36.2 Execution checkpoint

`GoExecutionPlan` is the pure target/flag/artifact/phase contract; `GoNativeInvocationPlan` binds it to the existing Go invocation and JetBrains command line. The RunManager owns run configs/console/ordinary before tasks. `GoNativeExecution` owns one launch lifecycle with a worker, native active child, stop gate, and fresh artifact. A normal Build first validates effective GOFLAGS, then compiles and only starts a successfully produced runnable artifact. Runtime env/cwd/argv do not alter project intent. Tool runs the explicitly entered Go command; known mutation completion requests the existing synchronizer, not LSP restart. Test retains native JSON + SM; benchmark output without individual terminal events stays package-level output. Explicit output is a fresh single file staged in an owned temp directory in its parent; existing output and concurrent same-path ownership are rejected. No broad deletion or implicit overwrite. Exact native race and platform behavior remains a gate.

Run editor drafts hold immutable local state; `GoRunLocalListener` commits instances on RunManager publication, not `writeExternal`. Native templates have a separate publication path: only Apply to the live RunManager template stores its project/kind-local state, with a default-project application-local namespace and revision binding on native template reload. Detached editor snapshots and serialization do not publish; template copies drop replacement consent and get fresh instance identity. Non-secret UUID/revision and owner bind local data; share opt-in controls text intent. `onConfigurationCopied` creates a new logical identity while ordinary clone retains draft identity. `GoBeforeRunTaskProvider` references a Go Tool by ID with optional inherited parent compile environment/context and a native cancellable progress gate. No hidden compilation task or automatic install; output integration, local identity/deletion and cross-store/native lifecycle gaps remain open.


### Visual Integration checkpoint: presentation and diagnostics

`GoPresentation` is a pure presentation adapter: input physical targets and context anchors -> row labels/details/filter text, never the inverse. The existing native chooser receives `TargetRow` carrying the original target; session and document stamps remain the navigation gate. Native provider path spelling retained for location, control/bidi and POSIX backslash escaped for display. Windows file URI decoding recognizes share syntax, not arbitrary POSIX URI authorities. No new semantic authority. `GoProjectionBinding` keeps context and workspace identities, module/source/physical root; `GoLibraryPresentation` groups by physical identity. VFS dedup retains the union of bindings. Native SyntheticLibrary and `ProjectView.refresh()` remain publication owner; compare physical membership independently of labels/bindings.

`GoDiagnosticCollector` keys typed command-cause observations by context, code and safe parameters. Unknown/unqualified facts keep member/operation/exit identity. Budgets: 256 groups, 1024 retained command-cause occurrences, omitted count, first two groups/500 characters in summary. Stderr sample is bounded and explicitly incomplete when truncated; no raw output or arbitrary extracted package names in automatic report. Existing synchronizer is sole publication owner, current notification has structural repeat/expiry policy; detail and settings actions read current observations, do not launch a new query. No automated fixes.

R27 disposition (implementation scope, not runtime acceptance):

| Surface | Disposition |
|---|---|
| New project wizard and module type | W15 three modes preserved; Go project icon; native callbacks unchanged |
| Global settings / Project Structure | W16 shared draft preserved; Go settings/SDKs, normal Configure gopls separated from engineering menu; observed dependency details expanded |
| New file/test/module/workspace actions and templates | Native chooser and actions retained, role icons; Go template display names; no new associations |
| Tree, nesting, tabs, Recent Files | Existing manifest nesting, file icon provider guarded by observed actual type, native precedence not tested |
| SDKs and libraries | SDK icon and registry renderer; native provider and ItemPresentation, grouped logical bindings, physical roots separate |
| Run configurations, Before launch, hammer/toolbar | W18 types and native execution unchanged, semantic config icons; native Compile hammer/Run/Stop preserved, no new gutter run actions |
| Code Vision, relations and navigation | Existing one-owner/same-session gopls queries, collection-wide chooser presentation; native gutter icons remain |
| Inlay hints | Native support and successful-null adapter unchanged |
| Colors, hover, completion | Native Go-specific scheme keys/resources, semantic-only preview; existing Ctrl-hover/native LSP hover/completion unchanged |
| Formatting, imports, Undo, diagnostics/quick fixes | Existing native LSP and opt-in unused-import path unchanged |
| Manifest code lenses/commands | Existing gopls commands and network/trust policy unchanged |
| Build/test console and test tree | Native Run console/SM, W18 preserved |
| LSP widget, help/dialogs | Existing widget, normal configure path; native installation help with copy only, Go/gopls not Delve |
| Progress/errors/engineering diagnostics | Existing tasks; typed resolution observations and owned notification, engineering actions segregated; remaining explicit report audit open |
| Reader mode, Java action delegation, unrelated platform UI | No changes; existing native policy and Java guards preserved |

No new runtime dependency, no probe base or research action introduced. The actual native UI acceptance remains a separate gate.

### dev.36.2 integration additions

Delve is optional configured intent at application/project/run layers, not a component of LSP identity or an automatic install action. Its explicit local version check is separate from debugger integration. Project-local identity v2 uses the native project descriptor plus host filesystem URI; alias/case equivalence remains a target gate. Project Structure content roots use native staged root models; explicit workspace operations run Go against a private copy and publish guarded native file edits. Native store commits are not ACID. Execution output directory mode retains Go-produced filenames in a unique staging area and publishes only absent destinations, reporting partial publication without deleting user artifacts.


### dev.36.2 implementation follow-up

`GoToolchain` obtains native GUI parent environment off EDT and validates SDK launchers before automatic selection; `GoInvocation.command` produces one command record consumed by resolution and native execution. Input provenance is separate from effective Go observations; it is not guessed from value equality. Application defaults, project draft and run override retain separate owners. Local project identity uses bound local VFS plus provider path, not arbitrary path rewriting. Root models are staged before writes; native stores are not ACID. `GoLifecycleCoordinator` consumes native project editor events and real vendor structural changes; no new polling/semantic engine. `GoRunLocalListener` guards delayed deletion by active ID and exact persisted revision; Before launch uses an ordinary native console. Dependencies use bounded pages over the existing observation rather than silently dropping later rows.

## dev.36.2.1 corrective contracts

Discovery and use do not register SDKs. Explicit Create and staged SDK registry Apply are registration owners; dedicated projects may use a validated launcher with no native SDK entry while the existing library projection exposes configured/effective sources. Structural import has no Go subprocess before trust. Local property identity uses the platform VFS binding and a provider-path candidate bucket; actual equivalence remains a native gate. Local `GoLocalSessionSeed` is bounded manifest topology and input metadata only: it is not a dependency graph. A complete matching initial observation may confirm a native descriptor once; later real changes remain coordinator inputs. Nested Go discovery reuses the platform filename index; no Java SDK mutation in non-dedicated projects.

`GoBuildIntent` is shared by ordinary compilation and the hammer action. Explicit output replacement is opt-in. Existing regular destinations are observed before compilation, rechecked before publication and atomically replaced when the host provider supports it; no delete-first fallback. Directory publication can be partial and never launches an old binary after failure. The phase gate prevents a new phase reservation after Stop; a concurrently reserved native handler is canceled as soon as it becomes available. Unconfirmed termination on native startup failure retains private staging, not user output. These are source contracts; native platform behavior requires CI and IDE acceptance.
