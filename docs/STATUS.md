# Status

2026-12-10 — user confirmed P2a formatting fix works; earlier 9/10 semantic checks passed in own project. Pure Go startup still discovers/indexes JVMs. GoLand-like scope v2 approved with offline-friendly (not network isolation), autodiscovery/manual path overrides, no extra background load. go-codelens-ls dropped.

| Item | Status | Evidence / limitation |
|---|---|---|
| Target | Known | IC-263.7307.200.5, a827d8b3eb8f5, JBR 25 |
| Binary inventory | Completed | 1517 JARs; no reported scan errors |
| P1 | Scoped PASS | CI run 48326475169 reported green; both plugin actions installed and returned visible APIs |
| P2a | Reported PASS 10/10 | dev.3 semantic checks, dev.4 formatting confirmed; no clean-profile test recorded |
| JVM lifecycle | OPEN | User reports JDK search and indexing. No project-specific veto proved |
| Engineering Go dev.5 | Source candidate | settings, same-session LSP queries, manual relation popup, tool/fixture/DAP diagnostic and native RunConfiguration; exact compile and real runtime pending |
| Engineering Remote dev.2 | Source candidate | existing local/WSL EEL environment probe and signatures; real SSH integration not implemented |
| SDK audit | Authored | CI artifact before compilation; exact target API output pending |
| Native Code Vision provider, native Test Runner, XDebugger bridge | OPEN | Direct protocol and API probes do not prove these UI integrations |
| Full remote provider | OPEN | No authoritative SSH project root or agent/transport proven |
| Exact OpenIDE source revision | Not retrieved | Public repository unreachable from maintainer environment |
| Current repository | Not fetched | Patch checked against retained dev.4 source archive, not live dev branch. Unapplied prior documentation-only patch intentionally superseded |

Prior CI failure: run 48490943302, commit 74b6813cf64ab5958780b149a7983f4faa5139c7; obsolete TrustedProjects package/method fixed in dev.3. Formatting failure showed import optimization but unchanged code; native exclusive formatting selection fix accepted in dev.4. No need to reapply previous patches.

Next: one engineering-probe run and SDK audit artifact; decide which features are directly supported vs need adapter vs blocked. Then implement large feature release in maintainable increments with CI, not as a claim of untested full parity. Remote gate before asserting remote support.

## Engineering runtime acceptance — 2026-12-10

Supersedes dev.5 candidate statuses above. Go runtime evidence received, Remote deferred. Native gopls semantics/relations and navigation, native Run Configuration, Go tool discovery, build/test and Delve DAP are scoped PASS. Automatic Code Vision, Test Runner and XDebugger frontend still to implement. Strict formatting/inlay hints failed with all three probe options false at initialization; semantic tokens inconclusive. dev.6 source correction makes defaults enabled unless explicitly disabled, reports session vs saved options; no proof of server acceptance yet. JavaSDK/JAVA_MODULE still attached, absence of visible indexing in this run is not proof of isolation. Exact SDK audit received; see API_AUDIT.md for concrete gates. Proceed with Go-first feature release, no separate Remote test requested; retain diagnostics under demand, not background polling. No large release claimed built or accepted. Baseline retained dev.5 archive, live dev branch could not be fetched (DNS).

## Final Go engineering acceptance — dev.6 (2026-12-10)

User checklist: 8/11 PASS. gofumpt, parameter hints, type hints, semantic tokens, completion, whole-file formatting, manual relations and native Run configuration passed. Numeric literals italic (FAIL); both auto and generic project opening still discover/index JDK (FAIL). Additional defects: Enter does not insert indentation; an intentional `declared and not used` error appears in Problems but is merely grey in editor. User observed JDK 21 discovered on C: at startup under Analyzing Project.

Report `openide-go-engineering-11565655326832307482.txt`: exact build, one running client; saved and session config match with gofumpt, semantic tokens and both hints true, one workspace configuration call; 3 returned inlays. References total 5, currentFile=0 remains unexplained; two forward implementation targets and one each for reverse value/pointer relations. Eight document symbols; full-document formatting response 0 edits is not a failure if already formatted. Build, run argv, test/subtest, DAP breakpoint/variables/step/disconnect repeated PASS. Go 1.27.3, gopls 0.24.0, Delve 1.27.2. Native Run probe only executes go version; native SM test tree and XDebugger UI are not yet implemented.

Project snapshot: JavaSDK / JAVA_MODULE. The final project model is Go-only, including CGO toolchain, no mixed Go/JVM support. Dedicated Go opener/module/SDK before startup, confirmed migration for existing projects; no global flags or registry modifications. Complete suppression of global JDK discovery/indexing remains unproved.

Engineering user audit closed. Feature release gate: address editor defects and project model, implement approved UI/toolchain/execution scope on the retained single gopls session. Remote postponed. No additional standalone probe request. This is a documentation consolidation, not compiled source changes or a completed large feature release.


## Go 0.2.0-dev.1 feature source candidate

Baseline: retained dev.6 source + user-applied `openide-tools-dev6-audit.patch`; GitHub live dev branch not retrievable (DNS). Source changes are functional candidates, not another probe. Remote plugin bytes unchanged. No binary built in maintainer environment (exact SDK unavailable). CI runs `goProductChecks` along with existing check/build tasks.

| Feature | State |
|---|---|
| Go project model | Fresh go.mod/go.work opener + Go SDK and module; exact lifecycle and SDK attachment acceptance pending. Existing .idea is not migrated. No proof of stopping global JDK discovery/indexing. |
| Settings/tool discovery | Implemented source: Go settings, manual/detected executable paths, explicit version checks, eight hint flags, JSON defaults and project override, restart. Missing gopls notification once per project; no automatic installation. |
| Editor | Native existing gopls session preserved; module manifests added; candidate number/error mapping and conservative Enter indentation. Full color scheme and lexer/editor parity open. |
| Code Vision | Native provider backed by existing documentSymbol/references and native inheritance-marker support. Viewport, 24 symbol cap, 1.5 s budget, 2 concurrent providers, short per-editor cache. Runtime and cross-file invalidation/marker direction not proved. |
| Build/Run/Go Tool | Persistent native configurations; local package/file run/build, explicit Go CLI commands, arguments/env/cwd. No remote or debug executor yet. |
| Test | Go test -json adapter and native SM console candidate; package grouping and slash-qualified subtest names, not a fully nested test tree. Rerun-specific, gutter, coverage and autotest UI remain open. |
| Debug | Existing disposable Delve DAP probe remains; no XDebugger frontend in this candidate. |
| Remaining scope | Profiling/coverage, full GoLand-style pages, menu/action and editor parity, full refactoring UI, migration, multiple SDKs, GOPATH and workspace UI remain open. Requirements are not deleted. |

Local validation: standalone Kotlin indentation checks passed; dependency-free Go fixture build and tests checked separately. Full adapter test task and Kotlin/IDE integration require CI target SDK. Do not equate source/patch checks with compile, plugin installation or runtime acceptance.

## Go 0.2.0-dev.2 — compilation correction

CI log `logs_131150445726.zip`: dev.1 failed in Go compileKotlin, nine error messages; Remote compileKotlin completed. Missing Test Runner classpath (four errors), nullable HighlightSeverity, nullable SDK, Kotlin property override, explicit ModuleManager getter and missing ProjectUtilKt extension import. dev.2 declares the existing Test Runner plugin in Gradle and plugin.xml and corrects signatures without removing functionality. Patch baseline is retained dev.1 source ZIP; no exact SDK compile or runtime acceptance performed locally.

## Go 0.2.0-dev.3 — standalone check runtime correction

CI log `logs_131154626877.zip`: both plugins compiled, Go test classes compiled and searchable options generation completed. Remote `buildPlugin` completed. Go `goProductChecks` failed before assertions with `NoClassDefFoundError: kotlin/jvm/internal/Intrinsics`. The project deliberately disables automatic Kotlin stdlib dependencies; standalone JavaExec lacks the IDE launcher runtime. Add testRuntimeOnly Kotlin stdlib and the target SDK Gson JAR (used by GoTestEvents), without adding production dependencies or disabling tests. No product implementation changes. Full CI and IDE acceptance still pending; baseline reconstructed from retained dev.1 ZIP plus dev.2 patch.

## Go 0.2.0-dev.4 — standalone check source-set correction

CI log `logs_131157098620.zip`: both plugins compiled against the exact SDK; Go searchable options generated; `goProductChecks` reported both indentation and product adapter checks PASS. The ordinary `:go-tools:test` then failed because the two main-entry check classes under `src/test` were not framework-discoverable tests. Move the unchanged checks into an associated `productChecks` compilation with its own runtime-only Kotlin stdlib and SDK Gson; keep `check` dependent on their JavaExec task and preserve normal test discovery. No product implementation or Remote changes. Full Gradle execution and runtime acceptance pending.

## Go 0.2.0-dev.5 — standalone check compile classpath correction

CI log `logs_131160018468.zip`: both production Kotlin compilations succeeded; ordinary Go test is NO-SOURCE. `compileProductChecksKotlin` failed with missing Kotlin built-ins (`kotlin.Any`, `JvmStatic`, `check`). Automatic stdlib dependencies are disabled in gradle.properties. Change the dedicated compilation dependencies from runtimeOnly to implementation, preserving their isolation from the main plugin and the mandatory check task. No production or workflow changes. Full Gradle execution remains pending.

## Go 0.2.0-dev.5 — product acceptance (2026-12-10)

User reports successful CI and 36/41 PASS, 5 FAIL, no skips. Fresh dedicated Go project opens/reopens, user reports Go SDK/module and no observed JDK discovery/indexing; UI has `[go-tools]` and no startup lag. These observations do not prove global JVM service isolation. All runtime checks for normal Go Build/Run/Test/Tool, persisted configurations, basic editor, hints, formatting, usages, forward interface navigation, offline use and responsiveness passed. Failed numeric styling (also true/false italic), reverse interface navigation, method markers, Build-only (no hammer), and subtest hierarchy (flat slash-qualified siblings). Additional defects: error foreground red but no underline, occasional usages popup displacement, empty detected tool paths, no picker/copyable install help, Go under Other, scroll and raw gopls names, stretched Run Configuration fields. Native test tree and failures work; Hide Passed Tests was initially active. Navigation from test nodes to source not confirmed.

## Go 0.2.0-dev.6 — focused UX and adapter correction candidate

Fresh project model, LSP initialization and normal run/test behavior retained; Remote Tools and CI (including disabled SDK audit) unchanged. Root settings placement, compact forms with automatic tool path filling, Windows native executable picker, explicit copyable installation help, descriptive inlay controls, editor-local color keys, GENERIC_ERROR mapping and click-anchored popup. Supplemental type/method relationship gutter based on bounded same-session implementation queries sharing the existing Code Vision pass; existing native interface-to-implementation marker kept. This supplemental gutter currently depends on platform Code Vision being enabled; runtime coverage and cache behavior not yet verified. Build Go Project action attempts toolbar/menu/Ctrl+F9 integration and executes a transient build-only configuration using the selected target or ./...; native Run console, not a complete Build Tool Window integration or Rebuild. Test nodes use the nearest observed parent and relative label; regression checks cover nesting, interleaving and literal slash names. No new Go analyzer. Full SDK compile and user acceptance pending; XDebugger, coverage, profiling, migration, full GoLand-style settings and other approved scope remain open.

## Go 0.2.0-dev.7 — SDK attachment correction candidate

Report `openide-go-engineering-9787037388079749233.txt` (product dev.5): one `OPENIDE_GO_MODULE`, no project SDK and no module SDK; previous UI acceptance of SDK attachment is superseded by this diagnostic. Single running gopls client, matched saved/session configuration, Go/gopls/Delve versions and build/run/test/DAP checks PASS; fixture semantic assertions skipped. Exact cause of missing SDK is not established by the report. Attach a validated selected SDK after the fresh module model is committed, reconcile once after reopening already dedicated Go projects and on tool settings apply; modules inherit the project SDK. No Java project migration, no polling, no global JVM flags, no process discovery. Standard library roots are still not registered; native SDK compile and runtime acceptance pending.


## Go 0.2.0-dev.7 acceptance / dev.8 corrections

User reported 18 PASS, 5 FAIL, one unchecked (Ctrl+F9), out of 24. SDK attachment and absence of observed JDK search/indexing accepted by user; no claim of global JVM service isolation. All six settings checks passed. Error underline, Color Scheme page, usages popup positioning, both type-navigation directions, compact Run Configuration, nested subtests, failed tests and responsiveness passed. Numeric/boolean italics, both-way method gutter, hammer and build-only failed. Screenshot shows concrete methods and reverse type markers but not consistent interface-method markers; user observed a possible delayed marker after changing hints. Additional defects: go.mod DTD icon, generic configuration icons and Unnamed, detached descriptions, coupling of supplemental gutter to usages, desired Ctrl-hover and debug execution. A build-error screenshot shows two synthetic failure nodes for a single package/build failure.

Dev.8 source candidate: independent editor-lifecycle gutter updates on visible region/document/config/server changes, shared bounded request permit and short symbol cache, no polling or second LSP. Hierarchical symbols requested; prioritize interface methods in relation pass. Candidate lexical style reset is per visible editor, uses existing tokens, preserves user-selected italic Go keys and does not change shared theme defaults. Contextual help, file/type icons, suggested names, Run menu fallback and new Run toolbar action-group candidate. Go test build events no longer create their own test package node; package terminal failure still produces one synthetic node. Exact build/runtime not yet verified. Ctrl-hover, native Debug executor/XDebugger frontend, full Build Tool Window/Rebuild, coverage and profiling remain open. No repeat of engineering audit required; Remote and CI unchanged.


## Go 0.2.0-dev.9 — compile correction

Dev.8 CI log `logs_131242439916.zip`: nine cascading Kotlin errors in `GoLspIntegration.kt` at the attempted `getClientCapabilities()` override, not separate product failures. Use the non-final `createInitializeParams()` method recorded in the target SDK signature audit and modify only the document-symbol hierarchy flag on the inherited initialization parameters. Dev.8 feature changes remain intact. CI and Remote Tools unchanged; exact Kotlin compilation and runtime are pending.

## Go 0.2.0-dev.10 — regression recovery

Dev.9 CI passed, but product acceptance stopped after typing latency, disappearing usages and broken execution UI. dev.10 is a candidate correction, not accepted. Restore execution first; independently verify both native Go Code Vision groups and gutter, typing latency and paired-brace Enter. Exact SDK and runtime pending. No new Remote work.

## Go 0.2.0-dev.11 — compile correction

CI log `logs_131267189430.zip`: `:go-tools:compileKotlin` failed at `GoEditorColors.kt:24:32` and `:29:40` because `SyntaxHighlighterFactory.getSyntaxHighlighter(...)` returns `SyntaxHighlighter?`. Use a null-safe optional lexical probe, retaining default-key normalization without a highlighter. No changes to execution, Code Vision, tests, CI or Remote Tools. Exact SDK compilation and dev.10 regression acceptance remain pending.


## Go 0.2.0-dev.11 acceptance / dev.12 corrections

The user submitted the prior dev.9 form after installing the dev.11 compile correction: 29 PASS, 2 FAIL, no skips. All six configuration/appearance checks, four editor checks, eleven Code Vision/gutter checks, five execution checks and three stability checks passed. Build toolbar and Run menu failed; Ctrl+F9 and build without running passed. User reports good responsiveness, convenient paired-brace Enter, correct literal colors. New issues: Ctrl+/ comments start at column zero and subsequent indentation is lost; inlays/gutter blink during typing. Screenshot confirms the column-zero layout, not the precise source of all inlay flicker.

Dev.12 candidate: use the installed SDK descriptor's `com.intellij.multiLangCommenter` EP (the existing TextMate provider also uses it), with a Go-only native `IndentedCommenter` implementation. The exact IndentedCommenter signature still needs SDK compilation. Preserve Code Vision display snapshots via bounded document range markers while refreshing, drop invalid/renamed anchors, block stale navigation and reuse matching gutter highlighters. Actual native parameter/type inlay flicker is not proven fixed; no change to LSP inlay customization. Change Build action placement using `editRunConfigurations` anchor seen in the SDK audit and the upstream MainToolbarCenter group, and add Tools fallback; toolbar/menu visibility is unverified. No changes to working Go color handling, Run/Test execution, project model, CI or Remote. Full Debug, coverage, profiling, Ctrl-hover, Build Tool Window, Rebuild and the remaining approved scope remain open.

Backlog addition approved by user: proper `go.mod` / `go.sum` highlighting and expandable `go.sum` child under `go.mod` in Project View. Deferred from this corrective patch; see REQUIREMENTS.


## Go 0.2.0-dev.12 acceptance / dev.13 Build placement candidate

User reports 21/23 PASS, no skips. All four comment checks, all eight editor stability checks (including native inlays), all five regressions, Tools Build, Ctrl+F9, build-only and normal Run passed. Only toolbar hammer and Run-menu placement failed. Preserve dev.12 editor behavior. Existing Build action was present in Tools, so its execution is accepted; repeated alternate group placements do not prove the actual header layout or context. dev.13 uses an upstream-documented relative MainToolbarRight placement, independent RunMenu append and unambiguous single-project context fallback for toolbar/menu only. Exact compilation and placement pending. If still absent, use the new manual Build UI Diagnostics instead of another full API audit. CI/Remote unchanged.

New observation: stdlib files open without expected highlighting or Reader Mode; user reports external-file write protection only. Confirm SDK source-root registration, library classification and LSP handling separately. GOROOT/src, relevant dependency roots (not all GOMODCACHE), normal semantic/syntax highlighting, native Reader Mode and no disk permission changes are backlog. Local replace sources remain editable. Previously approved mod/sum highlighting and nesting, Debug and other outstanding features remain deferred; no implementation claimed here.


### Go 0.2.0-dev.13 diagnostic / dev.14 candidate

The user supplied `openide-go-build-ui-58320957776964539.txt` from IC-263.7307.200.5. Dedicated Go project and Build registration are true. Last toolbar update: not updated. Last main-menu update: event project; visible. The registered MainToolbarRight and RunMenu contain the action, but the only reported visible run-control toolbar is NavBarToolbar (RunConfiguration, Run, Debug, Coverage, Stop, separator, SearchEverywhere, SettingsEntryPoint). The registered ToolbarRunGroup contains RunConfiguration, RunnerActions, Stop. This supports a placement failure, not a proven missing-context failure. Register before RunConfiguration in ToolbarRunGroup; keep alternative header registration. RunMenu entry is moved to the beginning; actual menu visibility is not established by the last-update field. The manual report now includes NavBarToolBar and NavBarToolBarOthers. No duplicate direct registration in the parent NavBarToolBar. Source candidate only; CI and runtime acceptance pending. User waived pre-release backward compatibility; no intentional functional regressions. Preserve dev.12 accepted behavior. GOROOT library roots, external dependencies and Reader Mode remain open.

### Go 0.2.0-dev.14 acceptance / dev.15 library and editor candidate

User confirmed the visible toolbar hammer and closed the defect. User compared GoLand 2026.3 documentation and explicitly requested no extra hammer in Run/Debug Configurations. dev.14 is the stable baseline; no Build UI changes in dev.15. Delve/XDebugger and Remote excluded.

| Feature | dev.15 state |
|---|---|
| SDK / Reader Mode | `GOROOT/src` registered as native class/source roots; earlier SDKs reconciled. Native Reader Mode is expected through library classification, without global settings or permission changes; runtime pending. |
| Dependencies | Explicit refresh of downloaded build-list modules, native per-module libraries; versioned replace supported, local replace excluded. No automatic refresh or vendor-mode support; query errors retain previous roots. |
| Library highlighting and navigation | Native LSP routing includes registered roots without adding them to gopls initialization workspace folders. One-session lifecycle and actual library highlighting are not runtime verified. Windows unresolved `/C:/` path fallback added; Ctrl-hover on ordinary project files has no dedicated fix yet. |
| Manifests | Four exact file-name associations, restartable lexical highlighting and flat PSI, native suffix nesting rules; native UI pending. |
| Semantic colors | More configurable gopls categories, original color keys retained. Not full GoLand semantic parity, no rainbow symbol identity engine. |

Local validation: standalone Kotlin checks for manifest lexer, semantic mapping and dependency root selection passed; prior SDK-home, decoration-anchor and indentation checks also passed. Full product runner could not be compiled locally because the installed Kotlin compiler jar lacks Gson JsonParser; the exact SDK supplies Gson in CI. Exact OpenIDE 263.7307.200.5 SDK download host failed DNS resolution; Java 21 and Kotlin 1.9 available, no Gradle/Java 25/exact SDK. Target compilation, CI ZIP and runtime acceptance not completed. No release/merge or binary claim.
