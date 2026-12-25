## Go Tools — pre-release checks (2026-12-25)

- Added a [single-ZIP platform check](docs/SMOKE_TEST.md#jetbrains-platform-check) and recorded [compatibility findings](docs/API_AUDIT.md#jetbrains-platform-263) for OpenIDE and IntelliJ IDEA OSS only. The dev.63 binary is unchanged.

## Go Tools — dev.63 · golangci-lint L3 (2026-12-25)

- Added an optional package check after saving Go files. Repeated saves coalesce, dirty packages are skipped and manual checks take priority.
- Added a preview and confirmation for a verified single replacement from the CLI. Applying it creates one undoable edit and schedules a package recheck.
- Reduced repeated document comparisons and filter lookups on large reports. Added [U46](docs/SMOKE_TEST.md#golangci-lint-l3), offline CLI comparison and Native coverage for a 10,000-row result table.
- Closed [golangci-lint L1–L3](docs/STATUS.md#golangci-lint-final) after the owner confirmed green acceptance on dev.63.

## Go Tools — dev.62 · golangci-lint L2 (2026-12-25)

- Run the local linter for a module or selected go.work members. Inspect each configuration and failure independently.
- Filter by module, file, rule and severity. Jump between the result table and editor and see verified findings in Problems when available.
- Mark affected results stale after edits and failed checks. Successful reruns replace findings in the checked scope.
- Extended [U45](docs/SMOKE_TEST.md#golangci-lint-l2) and the optional Host CLI comparison.

## Go Tools — dev.61 · golangci-lint L1 (2026-12-25)

- Added optional local golangci-lint discovery, an explicit enable switch and Auto, Explicit file and No config choices under Settings → Go → golangci-lint.
- Run a package check from the editor or Project view. Search and filter results, jump to a source location, stop or rerun the check.
- Added Host checks for report integrity and tool availability, optional CLI comparison and [U45](docs/SMOKE_TEST.md#golangci-lint-l1) for settings and package checks.

## OpenIDE Tools · License R3 (2026-12-25)

- Opened AI model training to all individuals and organizations subject to the [Anthropic and Claude exclusion](LICENSE.md#4-anthropic-and-claude). Commercial training and dataset distribution rules remain unchanged.

## Go Tools — dev.60 · gopls G3 (2026-12-25)

- Added searchable gopls options in application and project settings, including diagnostic timing, compiler annotations, completion, navigation, formatting, hints and semantic tokens.
- Preview the merged configuration, transfer validated JSON and reset draft options. Retained Build, Environment and vulnerability protections.
- Added U44 to verify settings edits, import, export and selective suppression of a real gopls warning. Updated the settings and navigation checks.
- Fixed duplicate gopls checks in the Linux and Windows Host jobs. Each required result now appears once.
- Closed [gopls G1–G3](docs/STATUS.md#gopls-final) after the owner confirmed green acceptance.

## OpenIDE Tools · Licensing (2026-12-25)

- Added Roman Bakaldin's [source-available license](LICENSE.md) to the repository and both plugin distributions. Existing third-party terms remain in effect.
- Permitted noncommercial forks under the same terms. Clarified separate commercial rights for upstream code and later contributions, paid licensing for fork sales, patent ownership and defensive termination.

## Go Tools — dev.59 · gopls G2 (2026-12-25)

- Added project analyzer overrides and a Staticcheck selector in both settings views. Filter by source and state and inspect the effective value and its origin.
- Show severity levels observed during the current gopls session in the project analyzer description.
- Added U43 for filters, inheritance, project isolation, cancellation and a real SA4000 warning. Updated navigation, geometry checks and evidence validation.

## Go Tools — dev.58 · gopls G1 (2026-12-25)

- Browse and filter the installed gopls analyzer catalog under Settings → Go → Analyzers. Read each analyzer's documentation and change its application override directly in the table.
- Share the Advanced JSON draft and its cancellation and reset behavior. Keep the editor available if schema discovery fails.
- Added real Host schema checks, Native settings assertions and U42 for the analyzer table. Updated existing settings scenarios for the new tab.

## Go Tools — dev.57 · Opt O3 (2026-12-24)

- Added on-demand Go compiler assembly, symbol and instruction search, separate directive, data symbol and relocation views and two-way source line navigation.
- Recheck package selection, build settings and inputs around the assembly build. Stop and tab disposal discard pending results.
- Added Host comparisons with -S and go tool objdump, I79 and I80, and run-bound evidence checks. The owner confirmed green acceptance and closed [Opt O1–O3](docs/STATUS.md#opt-final) on 2026-12-25. [golangci-lint](docs/GOLANGCI_LINT_PLAN.md) is planned separately.

## Go Tools — dev.56 · Opt O2 (2026-12-24)

- Added Inlining to the existing Go Optimizations window. Switching views uses the same package build.
- Separated eligibility, compiler refusals and explicit inlined calls. Added costs, budgets, nested locations, file and text filters, and guarded navigation to calls and unambiguous declarations.
- Added Linux and Windows Host checks against independent compiler diagnostics and required the new evidence in CI.

## Go Tools — dev.55 · Opt O1 (2026-12-24)

- Added Analyze Go Optimizations to editor and Project View menus for a single local Go package.
- Added an Escape view with compiler decisions, related locations, file and text filters, Stop, Rerun and guarded source navigation.
- Added cross-host CLI checks for escape analysis, warm builds, parallel targets, limits and cancellation. The permanent GUI registry update is planned for O3.

## Go Tools — dev.54 · Go Trace T3 (2026-12-24)

- Stabilized trace fixtures on small runners and removed a lossy Windows command-line path from the restart check. The plugin ZIP is unchanged.
- Added network, synchronization, system-call and scheduler profiles for whole traces in Go Profiles. History retains the source recording and kind association. Comparison checks kind, metric and unit.
- Added project-local trace history with checked reopening, original-byte export and confirmed deletion of IDE copies.
- Added I77 and I78, CLI and restart checks, and report validation for observed commands, results and screenshots. The owner closed [Trace T1–T3](docs/STATUS.md#trace-final) after the Host corrections. [Opt](docs/OPT_PLAN.md) is the next development stage.

## Go Tools — dev.53 · Go Trace T2 (2026-12-24)

- Added processor, goroutine, GC, STW, task and region timelines with state and goroutine filters, zoom and interval measurement.
- Added event details, wait reasons, stack frames and source navigation using the Go Profiles checks. Summary and original export remain available separately.
- Fixed an intermittent pprof check when a goroutine sample has no stack. The test verifies its weight and compares named functions with the CLI.

## Go Tools — dev.52 · Go Trace T1 (2026-12-23)

- Added Trace Go for a single test package, selected test files, benchmarks and applications that implement a trace output flag.
- Added local trace import, background SDK decoding, event totals and original-byte export. Unsupported data stays available for saving without displaying partial totals.

## Go Tools — dev.51 · Cold project startup (2026-12-23)

- Closed pprof P1–P3 after the owner confirmed the green dev.51 matrix. [Go Trace](docs/TRACE_PLAN.md) is planned for the next cycle.
- Fixed an IDE freeze when a background client created the library synchronizer while SDK startup requested the same service on the UI thread.
- Added a native regression check for first service access under a concurrent write action.

## Go Tools — dev.50 · Profiling P3 (2026-12-23)

- Added project-local pprof history, reopening, export to a new file, deletion and per-function comparison of matching sample types and units.
- Added explicit Go Build application profiling via a program-provided output flag. Test and application runs share the Profile Go executor.
- Extended I76 to check a real application snapshot, history, signed cost changes and lossless export.

## Go Tools — dev.49 · Profiling P2 (2026-12-23)

- Added sortable Hot Spots, Call Tree, zoomable Flame Graph and per-result metric selection. Summary and Save pprof remain available.
- Added source navigation with path, modification time and line checks. Extended I76 to check recursion, views and editor navigation.

## Go Tools — dev.48 · Profiling P1 (2026-12-23)

- Added Profile Go Test for single-package tests and benchmarks, including selected test files. CPU, memory, blocking and mutex runs keep the native test console and use private outputs.
- Added binary pprof import, sample totals and Save pprof in Go Profiles. Goroutine snapshots can be imported.
- Added cross-host profile checks and I76 for native execution, import and Stop. Full acceptance is scheduled after P3.

## Go Tools — dev.47 · Coverage Final and W1–W2 (2026-12-23)

- Closed Coverage C1–C5 after the owner confirmed the full acceptance run with R30 and W1–W2.

- Removed the redundant wizard visibility suppression. The IDE retains ownership of the module transaction.
- Moved fresh project imports to the pinned OpenProjectTask builder. Keep caller window policy, SDK callbacks and ordered checks, including veto before module creation.
- I02 now checks one native module and 12 combinations of frame policy, veto and file-open behavior.

## Go Tools — dev.46 · R30 cold start (2026-12-23)

- I51 and I52 now wait for the IDE to apply the persisted workspace model before measuring stability. Both checks verify the dedicated Go module throughout the observation.
- Record module types on both sides of synchronization and the on-disk registration across JVMs. Report the exact mismatching observation fields. No production changes.

## Go Tools — dev.46 · Coverage Final.1 candidate (2026-12-23)

- Fixed the acceptance setup for repeated coverage packages, native chooser readiness, Go Test Files eligibility and explicit Stop signal exits. Added regression checks for cancellation evidence and workflow timeout compatibility.
- Dark 100% on `fe7d3c6` passed 112/116. Native and Dark rerun pending. No production changes or registry count changes.

## Go Tools — dev.46 · Go Coverage C5 (2026-12-22)

- Added six Integration, three UI and two Native coverage cases; extend cold startup with actual saved report history across independent JVMs. Final requires 706 executions, retaining the entire Delve baseline.
- Strengthened Host evidence with real race-instrumented test/build profiles, large-profile bounds and cancellation. Fixed comparison overflow for compatible count/atomic profiles; merging still enforces overflow checks.
- No intermediate Native/GUI dispatch. Final acceptance and release are pending.

## Go Tools — dev.45 · Go Coverage C4 (2026-12-22)

- Added project coverage history, native selection and combined display, persisted original profiles and confirmed removal of the IDE copy.
- Added Go coverage mode and scope defaults, run overrides, display exclusions and visual thresholds.
- Added profile and GOCOVERDIR import, original and merged export, Go HTML generation and run comparison with navigation to newly missed blocks.
- Added local persistence and Go CLI regression checks. Joint IDE acceptance stays after C5.

## Go Tools — dev.44 · Go Coverage C3 (2026-12-22)

- Added native Coverage suites for the current Go execution, line stripes, click details, per-block navigation and Project View statement totals.
- Added the module, package, file and function hierarchy to the platform Coverage window. Use native sorting, search, filters and editor selection controls.
- Added source invalidation, private session cleanup and SDK projection checks. See [status](docs/STATUS.md) for verification. Joint acceptance stays after C5.

## Go Tools — dev.43 · Go Coverage C2 (2026-12-22)

- Added Run with Coverage for Go Test and runnable Go Build through the platform executor. Preserved Before Launch, test events, failed-test selection and application input.
- Added selected Go test files to Run and Coverage. Isolated module and rerun profiles, checked source revisions and reported statement totals in the console.
- Added execution policy and Go CLI fixtures. See [status](docs/STATUS.md) for verification. Native and GUI acceptance stays scheduled after C5.

## Go Tools — dev.42 · Go Coverage C1 (2026-12-22)

- Added shared Go Test and Go Build profile handling, statement and line statistics, UTF-8 to editor positions, source revision checks and compatible merges.
- Reused Go package metadata for selected files, replacements and vendor directories. Added Linux and Windows host checks against Go CLI and audited the target SDK.
- IDE launch, display and saved suites remain in C2–C4. See [status](docs/STATUS.md) for verification.

## Go Tools — dev.41 · Delve D5 (2026-12-21)

- Added live Delve host checks for stepping, frames, logpoints, instruction and data breakpoints, exception filters, PID detach, local multi-client headless reconnect, pause and adapter loss. Linux also captures and inspects a private core.
- Added six IDE cases I64–I69. Extended I63 with hover and inline checks and U03 with debugger draft validation. Stage totals are 115 unique cases and 650 executions for Final.
- Kept production debugger code unchanged. See [status](docs/STATUS.md) for evidence and remaining checks.

## Go Tools — dev.40 · Delve D4 (2026-12-21)

- Added local Debug console input, hover evaluation of names and selectors, inline locals on the paused line, and Delve preferences for new sessions.
- Added a PID chooser, Stop on entry and ordered source mapping pairs. Bounded cancellation during startup and outstanding requests. Extended trust and project close handling through the build phase.
- Added single-package fuzz corpus replay and updated U25, Native and host checks. See [status](docs/STATUS.md) for evidence and remaining D5 checks.

## Go Tools — dev.39 · Delve D3 (2026-12-21)

- Added read-only registers and paged hex/ASCII memory to Variables and a Go Disassembly action with frame PC, instruction bytes, source lines and address navigation.
- Added local Core dump mode with source mapping, inspection and execution guards.
- Extended I63, Native registration and DAP contract checks. Added an opt-in real core fixture. CI acceptance stays with D5. See [status](docs/STATUS.md).

## Go Tools — dev.38 · Delve D2 (2026-12-21)

- Added native function and instruction breakpoints with conditions, plus independent unrecovered panic and runtime fatal throw filters.
- Added frame-specific Go Data Breakpoints on capable Delve targets and Set Value on variable nodes. Data IDs stay in memory for the session.
- Extended the Native and host checks. Added I63 for assignment through XDebugger and a subsequent function stop. CI execution deferred to D5. See [status](docs/STATUS.md).

## Go Tools — dev.37 · Dark 100% acceptance correction (2026-12-21)

- Capture rapid preflight errors before process start. Wait for debugger source navigation, fixture removal and current package observations before opening Project Structure. Acceptance companion only. Product version unchanged.

## Go Tools — dev.37 · Delve candidate (2026-12-21)

- Added Debug to Go Build, single-package Test and Benchmark, and runnable gutter menus. Debug uses private build output, the selected SDK and the existing Before Launch lifecycle.
- Added XDebugger line breakpoints, conditions, logpoints, goroutines, frames, values, watches, evaluation, stepping, pause, resume, Run to Cursor and Stop. Added session-only binary, PID and forwarded headless attach targets with source mapping.
- Pinned CI Delve 1.27.2, extended the host and Native checks and updated U25, I44 and I50. Added I61/I62 and trace validation. The new gate requires 608 executions. [Evidence and limitations](docs/STATUS.md).

## Go Tools — R29.Final.6.1 (R29 closed, 2026-12-18)

- Verified `2755517` across Build 50316712398 (including Ubuntu and Windows), Native 50316723555 (7/7) and Integration/UI 50316729977 (588/588). Independent reconciliation passed 595/595. [Evidence, visual review and limits](docs/STATUS.md).
- All six profiles passed U10, including the removal preview. Dark 200% ran all 98 cases. Maven Central did not rate-limit this run. No release or merge decision is implied.

- Observe the U10 workspace diff and rejection dialogs directly on the Swing event thread across the modal transition. Preserve physical clicks, assertions and time limits.
- Retry the Linux GUI build once on a Maven Central HTTP 429 resolving the compile classpath. Keep the failed log and propagate the second result. No production changes.

## Go Tools — R29.Final.6 (incomplete)

- `47f57ce` passed Build, both hosts and Native 7/7. GUI had 489 passes, one U10 timeout and 98 unstarted cases due to HTTP 429.

- Final.5.1 `7005c88` passed Build, both host checks, Native 7/7 and Dark 100% 98/98. The delayed promotion appeared after I04. The CI companion and bootstrap checks passed.
- Updated installation, execution, module diagram and verification instructions. Archived the earlier R29 checkpoints and retained the original item criteria.
- Collect a single full matrix, Native and Build with the directory structure used by the existing validator. Include the Go Tools distribution and retain failed evidence. No changes to the plugins, scenarios or workflows.

## Historical checkpoints

## Go Tools — R29.Final.4.4 (CI_PENDING, OPEN)

- Final.4.3 `4d1d145`: Build/host and both targeted GUI profiles passed (196/196); same-SHA Native not supplied.
- Exercise actual typed test Count/Timeout, Race build tags in the Linux x64 native runner and duplicate effective GOFLAGS rejection; verify actual native keyboard documentation/parameter actions, grouped Find Usages tree and physical rerun after a new reference. Restore temporary state; no production changes or additional cases.

## Go Tools — R29.Final.3 (CI_PENDING)

- Final.2 `7683368`: Build/host, Native 7/7, Integration 59/60, UI 38/38; I50 physical main gutter accepted. I44 fresh test gutter missing, gopls reported no package metadata after fixture creation during initial workspace loading.
- Run the existing physical TestAcceptance gutter check before creating the external fixture. Preserve fresh-file, process, result icon and configuration reuse assertions. Capture missing-marker state and read-only LSP evidence before cleanup for every gutter readiness failure. No production changes; startup-time file addition remains unverified.

## Go Tools — R29.Final.2 (CI_PENDING)

- Final.1 Build/host and Native passed; I44/I50 popup timeouts remain. Await editor focus and current native gutter hit geometry before a single real click; retain scoped mouse and popup diagnostics on failure. No production changes or relaxed process assertions.

## Go Tools — R29.Final.1 (CI_PENDING)

- Replace deprecated module-manifest editor navigation with `OpenFileDescriptor.navigate(true)`; retain four-warning policy.
- Native editor Run popup for main, tests and benchmarks, standard icons, guarded exact RunManager configuration reuse, source-scoped session test results from actual native process events.
- Physically exercise gutter and popup in existing I44/I50, observe native process and result icons, retain failure diagnostics. Exact SDK and graphical acceptance pending; F01 remains open.

## Go Tools — R29.2e (CI_PENDING)

- Add native manifest-context Download, Tidy, Verify, Vendor, Workspace Sync/Vendor and module/workspace graph actions. Use the existing one-shot Run lifecycle with saved Go environment and exact active-manifest checks.
- Add explicit configured-Go version query and exact version selection, dependency observation manifest/source navigation, stale/replacement/vendor guards. Textual native graph, separate visual graph deferred P3.
- Extend I39 and pure host checks on the existing local proxy; target CI pending. R29.2d reported green by owner (no fresh archive/SHA). No new workflows, case IDs, or watcher roots.

## Go Tools — R29.2d (CI_PENDING)

- Cancel stale declaration/navigation requests, invalidate chooser and delayed target resolution on context changes, restrict Go editor/LSP routing to actual supported file types.
- Verify platform-native Show/Find Usages, Quick Documentation, active parameter rendering and non-Go editor behavior in existing I17/I19/I58; preserve native gopls inlay/formatting and settings ownership. No duplicate semantic frontend.
- R29.2c.2 CI green reported by owner; fresh SHA/raw archive not supplied. Native UI evidence for R29.2d pending.

## Go Tools — R29.2c.2 (CI_PENDING)

- Decode the actual gopls CodeLens source-metadata envelope in gutter, test chooser and native command handling. Add pure regression checks for the exact failed I44 response and malformed arguments.
- `ad16b9e`: Build/host, Native 7/7, UI 38/38; Integration 58/60 (I44 envelope rejection and I04 transient open dialog during scanning). Await native startup/smart mode and non-modal dispatch in I04; keep its dialog guard. Target runtime pending.

## Go Tools — R29.2c.1 (CI_PENDING)

- Recompute editor run markers when package observations settle, distinguish unavailable symbol/CodeLens RPC from empty results and allow one bounded retry. Validate CodeLens URI by local file identity. Preserve actual gutter action assertion and capture failure evidence before fixture cleanup.
- `aae84e7`: Build/host, Native 7/7, UI 38/38; Integration 59/60 (I44 gutter timeout). Multi-package rerun IDE acceptance still pending.

## Go Tools — R29.2c (CI_PENDING)

- Native test/benchmark function chooser, typed test count/timeout and project race detector selection.
- Package-keyed test declaration navigation and exact multi-package failed/selected rerun with one native console and cancellation lifecycle. Extend existing I44 and policy checks; target runtime pending.
- R29.2b.3 `418d7be` passed 105/105; W12 gone, redundant I44 W09 gone. No watcher scope changes or new acceptance cases.

## Go Tools — R29.2b.3 (CI_PENDING)

- Bound recursive watchers to actual project/module/local replacement/vendor roots; remove ancestor flat watches and external workspace-parent recursive watches. Check exact external manifest and recovery paths on activation/execution, without polling. Restrict LSP workspace and Go queries to non-volume module/content roots. Extend existing I32/I46 and policy checks. W09 redundant test navigation CodeLens fix included; no log suppression.

## Go Tools — R29.2b.2 (CI_PENDING)

- Test Runner declaration anchors now use documentSymbol only for actual Go test identities, avoiding redundant metadata-dependent CodeLens before execution. Preserve semantic gutter eligibility, source ambiguity and stale guards. Check existing I44 against old and new test source anchors.
- W12 source-level diagnosis: Linux fsnotifier strips the root slash from flat `/` registration; vendor/platform defect, not incorrect Go Tools paths. Preserve ancestor discovery and native watcher ownership; documented external fix requirement in API_AUDIT/R29. No warning suppression.
- R29.2b.1 `b9875f8`: Build/host, Native 7/7, Integration 60/60, Dark 100% UI 38/38 passed.

## Go Tools — R29.2b (CI_PENDING)

- Add native gutter actions for main/test/benchmark using current Go package metadata, gopls symbols/test CodeLens and editor revision guards. Route server test CodeLens through the same native execution engine.
- Add actual Go JSON test identities to SM Runner; bounded single-package source location and native failed/selected test rerun with exact Go slash-aware patterns and revalidated package context. Multi-package rerun and configuration selector/options remain open.
- R29.2a.1 `3ee7865` passed Build/host, Native 7/7, Integration 60/60 and Dark 100% UI 38/38. Extend I44 and pure checks; target SDK and physical action acceptance pending.

## Go Tools — R29.2a (CI_PENDING)

- Add package-level editor/Project View Run and Test actions using observed Go package and workspace identity, native temporary configurations and existing package revalidation. Collect TestGoFiles/XTestGoFiles from the current go list query.
- Add native console source hyperlinks for recognized Go diagnostics and stack locations, with conservative relative-root handling and cached source column conversion; no fake location or new runner. Extend existing I50 and product policy checks.
- R29.1c.1 `29cb897` Build/host, Native 7/7, Light 100% UI 38/38 passed. Other execution/test and editor/module parity items remain open in R29.

## Go Tools — R29.1c.1 (CI_PENDING)

- Correct stale native layout fixture constructor and strengthen workspace dialog click readiness with actual native window pointer and two stable observations in the existing readiness budget. Preserve exact single physical press/release/action requirement; no production changes.
- R29.1c at `99655ac`: Build/host PASS, GUI 211/212 (only Light 100% U10), Native compile failure, W11 absent across all profiles, I24 recovery PASS. See R29 checkpoint for evidence and outstanding work.

## Go Tools — R29.1b.1 (CI_PENDING)

- Correct compact HiDPI Project Structure layout by keeping page actions in the scroll document, preserve unified settings/observations, restore compact header. Read-only observation table/detail follow form traversal keys; restore state-based optional Run fragment visibility. Open native RunManager acceptance only after smart mode, without weakening existing checks.
- R29.1b at `a705054`: Build, host checks, Native and all 60 Integration cases passed; three UI profiles failed. Prior descriptor and disposable warnings absent. See R29 checkpoint for exact evidence and remaining issues.

## Go Tools — R29.1b (CI_PENDING)

- Use a transient RunProfile through the native execution lifecycle for Go Command Before Launch; retain ordered execution, inherited context, native console and cancellable failure gating. No manual descriptor publication.
- Keep settings and observations together in Project Structure; share refresh action, improve table density/filter/details, compact package and SDK lists with complete selected paths, open global Advanced JSON directly, clarify Run sharing and show common fragments by default.
- Use draft environment for SDK candidate preview; bind directory completion to editor disposable; retain focus/caret guards. Extend existing child-lifecycle assertions and UI policy checks. No new acceptance cases or workflow changes. Remaining open audit items and CI requirements are recorded in R29_CORRECTION_PLAN.

## Go Tools — R29.1a (CI_PENDING)

- Remove engineering probes, their menu and experimental DAP code from production; retain actual tool discovery. Clean obsolete algorithms, settings names/keys, debug telemetry and Build action instrumentation; test current contracts instead. Extend existing production package checker to reject engineering/test classes. Address ten companion compiler-warning sites. No migration, new acceptance cases or workflow changes. Remaining platform lifecycle and UI/UX work stays open in R29; target verification pending.

## Go Tools — R29 plan (documentation only)

- Establish the final two-step corrective cycle: production cleanup/platform hygiene/UI, then execution/editor/module parity. Add R29 plan; replace stale current-state and acceptance instructions with actual baseline and archive prior checkpoint logs. Reaffirm no backward compatibility until explicitly reinstated. No implementation or release in this change.

## Go Tools — R28-H.17.2 (graphical PASS at 52bc406)

- Prevent unfocused comment/advanced JSON caret updates from scrolling unrelated controls. H17.1 corrected pointer-target movement; H17.2 resolves the remaining Light 200% U36 failure. Final graphical matrix 6/6, 588/588, no failed/NOT_RUN. Build green per owner; separate final Native evidence not supplied. R28 original plan coverage and release acceptance remain distinct.

## Go Tools — R28-H.17.1 (CI_PENDING)

- Fix mouse-triggered form viewport movement; preserve keyboard focus reveal through nested scroll panes and explicit invalid-field navigation. Add real Swing regression and U36 Details click diagnostics. H.17 high-DPI U15/U36 failures remain pending target re-acceptance. Manual-only Native and graphical workflows; full matrix or selected suite/theme/scale, with the final gate reserved for full matrix. Build/host CI unchanged. Local Python 106/106 and Swing focus regression PASS.

## Go Tools — R28-H.17 (CI_PENDING)

- H.16 accepted at c63e006 (105/105). Enable full Linux Dark/Light × 100/150/200% matrix with bounded parallelism, raw artifact aggregation and same-SHA three-workflow final evidence check. 595 executions; preserve all 105 cases and original 92-case mapping. No product changes or release approval; target matrix pending.

## Go Tools — R28-H.16 (CI_PENDING)

- H.15.4 accepted at efa11fc (101/101). Add I58–I60 and U38 for exact same-line usage selection, custom semantic scheme, native GOROOT editor/External Libraries, and same-JVM theme switching. Require independent trace validation and screenshots; retain previous cases. 105 executable cases; local Python harness/desktop 104/104, target CI pending. No product changes; final matrix and visual acceptance remain open.

## Go Tools — R28-H.15.4 (CI_PENDING)

- H.15.3 observed 100/101 at f3eb8d6; I57 and both cold cases passed. U35 now reads real NIO and VFS chooser selection, preserving exact-path and native click requirements; record and independently validate per-phase readiness. Target CI pending. No product changes.

## Go Tools — R28-H.15.3 (CI_PENDING)

- H.15.2 observed 99/101 at 832be9d. I52 passed; I57 progress belongs to the existing IDE frame and U35 observed stale chooser readiness. Match the new titled progress component and await the exact resolved SDK tree selection. Preserve native clicks and all functional assertions; target CI pending.

## Go Tools — R28-H.15.2 (CI_PENDING)

- H.15.1 observed 99/101 at f37933a. I57 reached a real child but failed native progress discovery; I52 encountered WelcomeScreenFileSystem despite the advisory local flag. Match actual local VFS identity and visible native progress title/Cancel, preserve all original assertions and capture discovery diagnostics. No product changes; target CI pending.

## Go Tools — R28-H.15.1 (CI_PENDING)

- H.15 build and both host checks passed, Native 7/7; Integration/UI 94 NOT_RUN due to U37 using `isDone` on `Promise<Boolean>`. Wait for dialog closure, then require the bounded Boolean promise result. All task/editor assertions retained; no product changes. Target CI pending.

## Go Tools — R28-H.15 (CI_PENDING)

- Accepted H.14.1 at 148c6fa (96/96). Add I56–I57 and U35–U37 for real native environment/compile flags, Before Launch cancellation and task editor, SDK chooser and project semantic/local environment. Extend U14 empty Project Structure and U28 persisted Before Launch binding. Independent trace contracts; no production changes. 101 executable cases; original R28 acceptance remains open. See STATUS for residual scope and verification limits.

## Go Tools — R28-H.14.1 (CI_PENDING)

- H.14 observed 95/96 at 438eea3. I51 restored-tabs observation failed when mapping the native Welcome LightVirtualFile to NIO. Restrict exact tab observations and cleanup to physical editors, reject non-local editors in Go descriptor routing, retain real restored state and process evidence. No product changes; target CI pending.

## Go Tools — R28-H.14 (OBSERVED 95/96)

- H.13.1 accepted 91/91 on 3e2e517. Consolidate runtime/workspace acceptance: I51/I52 real separate IDE JVMs with restored/no tabs and actual process ownership/cleanup; I53 configured vs effective cached and PATH toolchains; I54 outside-use workspace isolation; I55 held real loopback request, useful editor demand, cancellation and explicit refresh. Independent run-bound evidence and CI-only Go cache fixture; no product changes. 96 unique cases; full original acceptance remains open. See STATUS for unverified and residual cases.

## Go Tools — R28-H.13.1 (OBSERVED 91/91)

- H.13 observed 90/91 at e11700f; only U33 failed at the pre-action fixture check. Preserve the existing populated UI workspace, isolate the independent module with temporary local GOWORK=off / READONLY, and require manifest fingerprints plus exact settings/graph restoration and cleanup. All prior U33 action and input assertions retained. No production changes; target CI pending.

## Go Tools — R28-H.13 (OBSERVED 90/91)

- H.12.3 accepted 84/84. Add seven acceptance scenarios covering native stdlib navigation, real local transport/checksum failures, native Run context selection, Git/no-sample wizard, Configure gopls, manifest creation/cancellation and owned advanced settings. 91 executable cases; original release acceptance remains open. No production changes.

## Go Tools — R28-H.12.3 (CI_PENDING)

- H.12.2: 83/84; both Before Launch orders pass. Reproduce late component release delivery under a synchronous modal button action, observe the real event before delegate dispatch, and verify exact press/release/action sequence for U08/U10. Add real Swing regression. No production changes.

## Go Tools — R28-H.12.2 (CI_PENDING)

- H.12.1: 82/84. Verify Before Launch order by actual tool marker and gated parent execution, not retained Run tabs. Stabilize and independently validate all eight U10 workspace input actions. No production changes.

## Go Tools — R28-H.12.1 (CI_PENDING)

- H.12 ran all 84 cases, 78 passed. Repair trust restoration convergence, repeated failed observations, external replacement recovery watches and disabled Before Launch dispatch. Strengthen run isolation and actual gopls process evidence; no original acceptance closure.

## R28-H.12 — consolidated acceptance batch (CI_PENDING)

Accepted H.10 baseline `f1aac5ccc12d44cdedfd5d0218da790efdb49990` (75/75). H.11 inconsistent vendor recovery is included in this cumulative candidate; H.11 has not separately been accepted. One CI round for the entire candidate. 47 Integration + 30 UI + 7 Native = 84 unique executable scenarios; final Linux Dark/Light × 100/150/200% = 469 executions including Native. The original 92-case plan and its hash are unchanged.

- I40: real native compiler gate via a locally built Go `-toolexec` wrapper; old output hash, overlapping output refusal, separate concurrent successful output, actual Stop and child exit, staging cleanup and reuse with fresh consent.
- I41: native trust revocation/restoration, no client or resolver requests while untrusted, retained editor and one restored reconciled client.
- I42: actual native root model attach/exclude/include/detach, root events, resolved contexts and unchanged fixture files. Model API, not root chooser or transactional failure injection.
- I43: loopback-only Go proxy HTTP 401/503 with two independent consumers; diagnostic groups, native notification repeat/change/explicit/recovery and response-body canary redaction in structured diagnostics and notifications. No public network.
- I44: actual native SM console package, passing and deliberately failing nested test nodes, not just service-message text.
- I45: actual descendant gopls process identity across two Refresh operations and explicit native restart; no OS-wide enumeration of unrelated processes.
- I46: external local replacement through relative and symlink paths, one physical library with two context bindings, missing and restored source, four native runs with distinct markers.
- I47: actual ordered native Before Launch tools, reversed order, disabled task and parent execution.
- U30: native Settings stale draft rejected on the production apply boundary after an independent committed change, then fresh dialog reads committed values.
- Strengthen I16 (constant/variable reference markup), I39 (actual native synthetic library labels, unique roots and native file-index source membership), U28 (ordinary existing-project reopen with and without restored tabs; actual local run state persists). Reopen is not a new IDE JVM. No production code changes.

Independent validators reject missing/wrong-run/invalid execution evidence. Production and source plan unchanged. No acceptance result inferred from local fixture tests. Remaining original requirements are still represented individually in `tools/acceptance/r28_plan.json`: cold separate JVM and multi-module startup, native chooser and project-root transaction failure injection, TLS/DNS/checksum/timeout and cancellation diagnostics, remaining path/provider variants, complete native UI/visual review and run/tool capability cases. No original 92-case closure or final matrix PASS claimed; do not inflate coverage by counting repeated executions.

## Go Tools — R28-H.11 (CI_PENDING)

- H.10 accepted: 75/75 on f1aac5c. Extend I38 with inconsistent vendor metadata rejection despite a usable cache, context-scoped diagnostics and failed native Run without mutation or fallback, then VFS repair, deletion and fresh recreation. No production changes. G07 coverage design complete; original release acceptance remains open.

## Go Tools — R28-H.10 (ACCEPTED at f1aac5c)

- H.9 accepted: 75/75 at 2c06624. I39 adds eight registered declaration actions with exact physical dependency file/caret and same-run proof, including both independent vendors, workspace cache/vendor and return to independent modules. No production changes.

## Go Tools — R28-H.9 (ACCEPTED at 2c06624)

- H.8 accepted: 75/75 on 7267ba0. Extend I39 with separate member vendor trees and workspace vendor activation/removal/restoration, automatic graph transitions, retained metadata/source bytes and twelve additional native executions. No production changes.

## Go Tools — R28-H.8 (ACCEPTED at 7267ba0)

- H.7 accepted: 74/74 on f224c76. Add I39 independent versions, workspace MVS and versioned replacement/removal with ten native executions and strict version/source evidence. No production changes.

## Go Tools — R28-H.7 (ACCEPTED at f224c76)

- H.6.1 accepted: 73/73 on 017e8e6. Add I38 file-proxy cold-cache, offline readonly, vendor and mode switching, VFS vendor rename/restore, typed offline failure and recovery, seven native executions with distinct source canaries. No production changes. Original plan remains open.

## Go Tools — R28-H.6.1 (ACCEPTED at 017e8e6)

- Acceptance: reuse native workspace preview input verification in U08, requiring four distinct same-run confirmation traces and closure before graph publication. H.6 I27 passed; no production changes.

## R28-H.5.2 — public widget action factory (CI_PENDING)

At `cf7d1dd9719e0edf8db479f58e369a2f3b27afb5` Build 49536210420 (both hosts) and Native 49536210291 (7/7) passed. Integration 49536210261 failed in `compileAcceptanceChecksKotlin`: `LspClientWidgetItem.createWidgetInlineActions()` is protected; all 66 IDE cases NOT_RUN. No runtime evidence for H.5.1. Use the public `LanguageServiceWidgetItem.createWidgetAction()` on the actual Go provider item, extracting New UI presentation inline actions (`ActionUtil.INLINE_ACTIONS`) or Classic UI group children, as implemented in the [pinned comparable upstream](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lang-api/src/com/intellij/platform/lang/lsWidget/LanguageServiceWidgetItem.kt). Require exactly one native Restart action, not Stop or provider-wide restart. The H.5.1 evidence contract is unchanged. No visibility suppression, reflection, or production changes. Exact vendor ABI and runtime remain CI_PENDING; 73 unique cases / 403 full matrix.

## R28-H.5.1 — distinguish provider restart from native widget restart (CI_PENDING)

Observed `c158108596aa6b96f7a99b787199ecf9d35796e4`: Build 49509607798 (both hosts), Native 49509607923 (7/7), Integration/UI 49509608706 (36/37 + 29/29). I21 and I37 passed; I27 automatic external-only workspace replacement and declaration navigation passed, but the provider-wide explicit restart yielded exactly `removed`, zero registered clients and a 150s timeout. No infrastructure failure.

The pinned comparable upstream [manager implementation](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp-impl/src/impl/LspClientManagerImpl.kt) filters `startIfNeeded` by `ProjectFileIndex.isInContent`. In contrast, the [native widget action](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp/src/api/lsWidget/LspClientWidgetItem.kt) delegates through [the widget service](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp-impl/src/impl/lsWidget/LspWidgetInternalServiceImpl.kt) to restart the concrete client with its descriptor. I27 now asserts the file is outside project content and invokes the actual current-file widget Restart action created by GoTool's provider once; I37 retains the provider-wide restart with a content file. Independent proof requires the expected route and content scope, one removal and one registration, settled initialized client, unchanged editor set, and successful native navigation. No synthetic file-open, additional demand, retries or production lifecycle changes. This is action-level, not a physical popup click. The provider-wide API is still not an external-only restart; do not make manual Stop auto-resurrect a client to compensate. Target vendor linkage and runtime still require CI; no claim that the actual user Restart is already proven. No new case count (73 unique, 403 full matrix).

## Go Tools — R28-H.5 lifecycle acceptance (CI_PENDING)

- H.4 accepted at efac5d3 (72/72). Extend I21/I27 and add I37 with actual native registrations, burst settlement and explicit restart/navigation. Production unchanged.

## Go Tools — R28-H.4 execution acceptance (ACCEPTED at efac5d3)

- H.3.1 observed 68/68 at 9b07b7c. Extend native execution acceptance with package/directory Test scope, secondary SDK/policy/flags/arguments, invalid and GOFLAGS conflict rejection, runtime Stop/cleanup, and Before Launch failure gating. Independently validate run-bound evidence; production unchanged. Original 92-case acceptance remains open.

## Go Tools — R28-H.3.1 wizard location and Settings input (ACCEPTED at 9b07b7c)

Observed `6d9627affa4122b7684df663d6a5794de4345c13`: Build 49489694614 and Native 49489694627 (7/7) passed; Integration/UI 49489694527 had 32/32 + 27/29, U28 and U29 failed, no infrastructure errors. U28's native validation tooltip rejects spaces/Unicode in Name. Keep an ASCII Name and move the Unicode/space fixture to Location; independently validate the full destination and encoded file proxy. U29's first Apply preserved graph/client and zero root events; second draft was modified but native Apply remained disabled. Replace programmatic Build text mutations with actual focused keyboard input and verify exact draft. Record before/after button and draft state, including on failure. Native activity hypothesis remains unproven until CI. No production changes, no weakened persistence/graph assertions, no retries or timeout increases.

## Go Tools — R28-H.3 wizard and Settings acceptance (CI_PENDING)

- H.2.1 accepted at 5a589c1 (66/66). Add native configured Git project creation with Unicode/space destination, persisted local/shared configuration, actual Go observations and settled gopls; add independent run-bound evidence validation. Production unchanged; initial ordering and reopen remain separate requirements.
- U29 verifies native build-only Apply with unchanged graph/client and zero root events, combined Build/Dependencies Apply and actual resolution, reopened values, uncommitted Cancel and native OK restoration. It does not measure process counts or cover all seven pages.


## Go Tools — R28-H.2.1 ancestor workspace observation (CI_PENDING)

- At 9f9e0c2 Build/hosts and Native passed, Integration 31/32 and UI 27/27. I32 alone failed on restoring a removed ancestor go.work. Preserve exact absent workspace lookup paths when Go reports workspace mode enabled, register only flat watches for manifest parents not already observed recursively, and retain the existing event-driven resolver. Add host regression and per-phase IDE evidence; no timeout increase or extra refresh request.

## Go Tools — R28-H.2 acceptance expansion (CI_PENDING)

- Add actual IDE root/independent/ancestor workspace transitions, native build and test variants, wizard no-sample/empty workspace and settled empty project checks. Validate independent phase and process evidence. Preserve the approved plan, update residual mapping; no production changes.

## Go Tools — R28-G closed / original matrix follow-up (CI_PENDING)

- Record accepted G.14 baseline 3a051d6: 319/319 executions, full Linux six-profile GUI matrix; retain Windows/Linux host checks but no redundant graphical OS matrices. Document diagnostic signatures and corrective patterns in acceptance README, linked from AGENTS. Confirm original D26-03 separately from Build logs. Add actual Go GOENV location and config-read checks for CP03-T on existing host lanes; require explicit CP03-T and D26-03 markers in CI. No production changes. Remaining original 92-case coverage is open.

## Go Tools — R28-G stabilization 14 (CI_PENDING)

- At 8f2fe4c, all six profiles finished 311/312; U15 Light/200% failed on a redundant click of the selected secondary SDK after Use selected. Verify selection retention and removal protection directly; keep strict physical-input checks for real selection actions and record per-event geometry. Remove eleven compiler warnings in the acceptance companion and the same deprecated XML call in the native companion. No production changes.

## Go Tools — R28-G stabilization 13 (CI_PENDING)

- At d7451c1, Build/hosts and Native 7/7 passed, Integration 27/27, UI 1 PASS and 24 NOT_RUN after the runner failed reading a transiently missing progress marker. Publish companion JSON atomically and tolerate missing progress snapshots without refreshing the watchdog or bypassing record validation. No product changes; U10 and the full matrix remain open.

## Go Tools — R28-G stabilization 12 (CI_PENDING)

- At c0f7d95, Build/hosts and Native 7/7 passed, IDE 51/52. U10 timed out with the diff preview still open. Stabilize the active modal button target, verify one physical press/release for cancel/replace/remove, retain action/window diagnostics and all existing state assertions. Linux dependency cache hits and Windows setup-go confirmed. No production changes.

## Go Tools — R28-G stabilization 11 (CI_PENDING)

- At 7b65d8f, I17 passed in all three dark profiles; U15 at 200% failed before the click because the outer SDK page viewport hid the list. Reveal the exact row through every viewport, retain single physical click and selection checks, record viewport evidence. Includes the independent CI dependency cache patch.

## Go Tools — R28-G CI dependency caches (CI_PENDING)

- Share verified OpenIDE download archives across Linux Build/Native/Integration and cache explicit Windows archive separately; keep fresh extraction. Cache exact Go SDKs, validated gopls executable and desktop .deb files. Explicit Gradle write policy for dev/default branch; retain existing checks and clean acceptance state. Save fixture caches before test execution, not on successful acceptance only. No production changes.

## Go Tools — R28-G stabilization 10 (CI_PENDING)

- At a66b23c, correct Ctrl-hover input was followed by a 44px target displacement during asynchronous Code Vision publication. Wait for both real visible usage lenses before a single gesture, preserve all hover/dismissal assertions and require the layout evidence. Dark/200% SDK acquisition timed out before IDE launch. No production changes.

## Go Tools — R28-G stabilization 8 (CI_PENDING)

- At ea26d70, Build/hosts and Native 7/7 passed, Integration 27/27, UI 24/25. I12 accepted WITHOUT_FORMATTING. U15 failed selecting primary after secondary. Stabilize the exact physical SDK row hit target and record mouse/selection evidence, retaining all original model and removal assertions. No production changes.

## Go Tools — R28-G stabilization 7 (CI_PENDING)

- At d70793b, Build/Windows/Linux passed, Native 7/7, Integration 26/27, UI 25/25. I25 recorded one actual hammer press and one successful build. I12 native transparent formatting still lacks standalone Redo, but typed Undo/Redo, grouped Undo, typing-only Redo and repeat formatting succeeded. Accept both native Redo modes equally, require real typing/history controls in either mode, and report WITH_FORMATTING or WITHOUT_FORMATTING as observations, not exceptions. No production changes.

## Go Tools — R28-G stabilization 6 (CI_PENDING)

- At 7090667, Build and Native 7/7 passed, UI 25/25, Integration 25/27. U19 passes with distinct editor and stored sharing proof. I12 native async formatting is undo-transparent; a single Undo after real typing reverses both operations, and grouped Redo remains unverified. Extend failure diagnostics without weakening the fresh Redo requirement. I25 screenshots show native Run selector resizing/repositioning and an open selector instead of build; wait for its rendered selection and stable hammer coordinates, recheck after pointer move, require exactly one real press on the hammer. No product changes.

## Go Tools — R28-G stabilization 5 (CI_PENDING)

- At ae5a49a, all build jobs and Native 7/7 passed; IDE 50/52. U15 passed. Wait for the actual copied editor to replace the source editor before toggling sharing; validate native Apply and independent proof. Preserve I12's mandatory fresh-history Redo assertion and add writer/command diagnostics and failure-only real-keyboard history controls. No production changes or assertion relaxation; exact target confirmation pending.

## Go Tools — R28-G CI runner policy (CI_PENDING)

- Reduce automatic host checks from six jobs to two (Linux and Windows, Go 1.27.5); remove macOS runner scheduling and legacy Go 1.23.2 host lanes. Keep the exact SDK Build, Linux Native/Integration/UI and secondary SDK fixture unchanged. Experimental native desktop workflow is Windows-only. No production changes; reduced platform/version evidence is explicit in the R28 registry.

## Go Tools — R28-G stabilization 3 (CI_PENDING)

- At 3b24a82, Build/Native 7/7 each; first IDE attempt failed on an unrelated Microsoft APT repository, retry had 11 PASS, 10 FAIL and 31 NOT_RUN. I12's Undo applied two document changes in the same command; I13–I21 exhausted the same 150s readiness wait and I22 was interrupted. Start I12 with unformatted source already on disk and no prior editor history, retaining exact format/Undo/Redo assertions. Normalize package observations explicitly at disposable editor-fixture boundaries only; source saves intentionally stale the package observation without scheduling dependency work. Record readiness predicates and fail closed if the shared baseline cannot be restored. Publish live scenario results, capture a separate dump after 90s without a checkpoint, stop after 240s, preserve completed case failures on interruption. Scope Linux desktop APT to standard signed Ubuntu sources. No production changes; target confirmation pending.

## Go Tools — R28-G stabilization 2 (CI_PENDING)

- Second lane: 47/52 IDE cases, 6/7 Native, build green. Register the existing Build action before the redesigned Run selector while preserving the classic registration; verify exactly one physical hammer. Supply the actual Notification in its action DataContext. Isolate the mixed native test in a heavy project fixture. Use active-keymap formatting with on-disk input and document history diagnostics; await the native Copy action after selecting the original tree row. Exercise built-in Browse via Shift+Enter with real chooser Cancel and unchanged-value evidence; require coverage accounting and screenshots. Redo and Copy remain unconfirmed until the next exact-SDK run.

## Go Tools — R28-G stabilization 1 (CI_PENDING)

- First expanded lane: 43/52 IDE cases, 6/7 Native, build green. Use native keyboard Undo/Redo and document-based workspace publication, reveal focused form fields, remove mixed fixture module using the native modifiable model, improve RunManager popup selection/index readiness and notification action context, enable/restore native toolbar preference in the fixture, and diagnose individual Copy/local-binding assertions. All scenarios remain enabled. Target confirmation pending.

## Go Tools — R28 acceptance expansion F2 (CI_PENDING)

- Add I25–I27 for actual native toolbar Build, failed compilation preserving the old executable, and external-editor-only workspace membership/session transition. Add U23–U25 for actual resolution notification actions/recovery, native icon evidence, and unsupported Test/Debug capability boundaries. Add a mixed-project native model guard and optional Java descriptor assertion. All 92 original requirements now have direct links, but 91 remain partial; visual approval and target acceptance remain open. No production changes.

## Go Tools — R28 acceptance reconciliation F (CI_PENDING)

- Preserve the original approved 92-case plan and map each original ID/mode to concrete check references, partial/uncovered/complete-design assessment and remaining obligations. Individual and matrix reports distinguish IDE lane success from original acceptance. Add I21–I24 for unchanged refresh, actual runtime argv/cwd/environment/exit, automatic empty module transitions and incompatible local toolchain recovery; add D26-03 deterministic diagnostic grouping negative controls. No production changes. F reconciliation complete, closure of residual coverage gaps remains open.

## Go Tools — R28 acceptance expansion E (CI_PENDING)

- Add U20–U22: physical keyboard navigation and bidirectional focus cycles for selected native Project Structure, global settings and Go RunManager forms; check actual visible controls, reverse order, unchanged drafts, solid text contrast, label alignment and scaled row spacing. Require independent evidence and screenshots. Add experimental manually dispatched Windows/macOS desktop lane with explicit verified native SDK, genuine Robot prerequisite, isolated process lifetime and OS/architecture report gates. No production changes.

## Go Tools — R28 acceptance expansion D (CI_PENDING)

- Provision distinct real Go 1.27.5 and 1.26.0 SDKs in the acceptance workflow; U15 switches through native Settings, verifies project/module SDK, current resolver and reconciled gopls, exercises reference-protected removal, Cancel and unused SDK removal without deleting installation files. U16–U18 toggle all twelve Go-owned optional fragment instances through native Modify options, verify uncommitted draft preservation, Apply clears fields and local binding values, and reopen/Cancel behavior. U19 uses native Copy and Apply, checks distinct local identities, portable XML/privacy, detached round trip and stale-revision refusal, and native model removal. Add operation-specific evidence validators and negative contracts. No product code or dependencies changed.

## Go Tools — R28 acceptance expansion C (CI_PENDING)

- Add native workspace local replacement Cancel, publish, editor Undo/Redo, selected removal and actual resolver dependency-root transitions (U10). Add eight native wizard validation/overwrite guards (U11) and actual Module, Workspace and Empty project creation (U12–U14), with dedicated native module, root and SDK assertions and isolated close. Require exact project evidence and screenshots; retain earlier cases. No product, dependency, timeout or Remote Tools changes.

## Go Tools — R28 acceptance expansions A+B (CI_PENDING)

- Extend the companion with actual editor scenarios I11–I20: completion and native insertion, formatting and Undo/Redo, explicit and automatic unused imports with exact first Undo, installed Code Vision/gutter relations, default semantic/lexical colors, modifier hover/dismissal, standard-library auto-import completion, native parameter hint removal/restoration, and installed relation handlers with chooser navigation.
- Require operation-specific evidence and add same-revision six-profile report aggregation with negative contracts for incomplete, stale, duplicate and corrupt evidence. Restore the original document, local setting and editor-owned popups after each case. No product, dependency, timeout or Remote Tools changes.

## Go Tools — FA checkpoint 5 CI correction 11 (unaccepted)

- Reflow the existing Project Structure navigation list into a scrollable top row when the sidebar would leave insufficient page width; restore the sidebar on expansion. Preserve the selection, draft, cards and listeners without changing dialog minima. Fix the remaining 2.0-scale Workspace overflow and address related narrow-page width advisories. Use the enabled label foreground for inherited environment values.
- Strengthen U02 to require entire navigation cells to be visible before actual pointer dispatch and verify compact page widths. Add native resize/selection/draft regression and independent inherited-preview contrast check. All target checks remain CI_PENDING.

## Go Tools — FA checkpoint 5 CI correction 10 (unaccepted)

- Give Project Structure navigation its own vertical viewport and scroll wrapped page actions together with editable fields or observations. Preserve the same draft, page selection, explicit refresh, details and validation navigation; never shrink a table viewport to zero to fit the dialog. Measure observations at the allocated width with a bounded native table viewport and reachable selected-entry details. Wrap the SDK registration caption instead of letting it impose a fixed minimum width.
- Use the active enabled label foreground for readable explanatory text in both themes and let the non-custom toolchain policy combo occupy its available input slot. Keep all geometry gates and real pointer navigation; verify the entire navigation row is reachable before clicking and report the full populated-page geometry failure.
- Extend the existing Native layout regression with short navigation, short Details/settings pages, repeated resize, draft preservation and readable comments. Actual target Build/Native/Integration/UI remain CI_PENDING; no dependency or version changes.

## Go Tools — FA checkpoint 5 CI correction 9 (unaccepted)

- Preserve the real Environment keyboard action and verify the native pressed state before release. On failure unarm the abandoned press before moving focus; identify newly shown dialogs, including recycled windows. Track queued native modal launches and cancel only those not entered. Close test-owned child dialogs on failure, verify non-modal dispatch and abort with recorded failure if isolation cannot be restored. Keep synchronous fixture VFS lookup inside the bounded dispatcher. No production changes or assertion/timeout relaxation.
- Extend the standalone Swing self-check with the focusLost negative control, disarmed recovery, hidden/reopened dialog discovery, child-only disposal and canceled queued opener. Keep all existing I10 and geometry checks.

## Go Tools — FA checkpoint 5 CI correction 8 (unaccepted)

- Capture the initialized native client and I04 evidence together. In I10, wait for the real resolver to finish and a single initialized running client; fence the diagnostic definition query and action dispatch against session, snapshot and editor revision changes. Preserve a single real GotoDeclaration invocation and the existing destination assertion. Expose a read-only lifecycle reconciliation observation and cover stop/start acknowledgement in the pure policy check; no product behavior changes.

## Go Tools — FA checkpoint 5 CI correction 7 (unaccepted)

- Invalidate only the enclosing layout chain on real viewport-width changes, after Swing layout completes, so native fragment hosts remeasure even when their children still have the previous bounds. Detach the listener with the form; no polling, new platform APIs or forced dialog dimensions.
- Add a standalone cached-parent shrink/reflow/expand and listener-lifecycle regression to the geometry self-check. Keep the existing U04/U05 width and reachability gates unchanged.

## Go Tools — FA checkpoint 5 CI correction 6 (unaccepted)

- Lay out the newly installed glass pane before testing obstruction and verify that the fixture actually covers the button. Preserve both the obstruction and unobstructed-hit assertions; no changes to the hit-testing engine or product code.

## Go Tools — FA checkpoint 5 CI correction 5 (unaccepted)

- Preserve the edited Run configuration's local identity and one opaque revision per current draft across native comparison snapshots and real Apply. Keep local secrets outside XML, detached validation non-publishing, and explicit missing-binding recovery.
- Resolve a single server-confirmed Go definition through the existing guarded target resolver/navigation path instead of replaying the old action context; preserve self-definition usages and native fallback for other cases.
- Fit Settings hosts to the actual enclosing viewport through native wrapper panels; distinguish an empty IDE glass pane from a genuine covering component. Observe registered Settings and wizard windows via Swing UI dispatch and unwind failed windows before the next case.
- Add snapshot identity/revision, wrapped Settings sizing and glass-pane regressions, and navigation failure evidence. Keep all existing acceptance assertions.

## Go Tools — FA checkpoint 5 CI correction 4 (unaccepted)

- Correct native acceptance action contexts, modal dispatch, nullable label inspection, loading-overlay readiness and RunManager Close after Apply; retain draft and hit-target assertions.
- Refresh the saved workspace baseline before optimistic staging, distinguish safe rejection stages, and require fresh fixture VFS/observations after conflict; preserve original publication checks and capture unexpected dialogs.

## Go Tools — FA checkpoint 5 CI correction 3 (unaccepted)

- Specify the clipboard read type in the observation copy acceptance assertion so the acceptance companion compiles; retain the exact raw-path assertion.

## Go Tools — FA checkpoint 5 CI correction 2 (unaccepted)

- Initialize Advanced JSON accessibility through the Swing getter rather than the inherited nullable field; retain the accessible name and assert it in the existing Native settings regression.

## Go Tools — FA checkpoint 5 CI correction 1 (unaccepted)

- Restore the missing Path import in Run UI product checks; remove a redundant safe call in the package picker observer. Preserve existing platform warning allowances.

## Go Tools — FA corrective checkpoint 5 (unaccepted)

- Harden test-only geometry with real hit targets, scroll reveal and run-bound per-group reachability; add negative controls and current modal observation assertions.
- Extend actual RunManager Apply/Cancel; add separate editor navigation, offline populated multi-module/SDK/workspace/vendor and native wizard scenarios (19 IDE cases total, six Native methods unchanged).
- Add native light/dark dispatch selection, validate observed scale and theme, and publish per-feature coverage with explicit NOT_COVERED entries. Preserve single default Ubuntu dark 1.0 run and the existing bootstrap/trust contract.
- Python contract checks 24/24; exact-target compilation and native/IDE execution left to CI by owner. Remaining gaps listed in STATUS; no acceptance claim.

## Go Tools — FA corrective checkpoint 4 (unaccepted)

- Separate editable Project Structure settings from contextual observations; replace paged/nested observation views with filterable, sortable master-detail tables and raw value copying.
- Bind workspace operations to the active file and selected observation, preview staged changes with the native diff panel, and retain existing trust, conflict and write-command guards.
- Group global settings into six searchable sections with one Apply/Reset draft; provide a collapsible raw semantic JSON editor with inline validation and Undo/Redo.
- Extend U02/U03 and independent observation/search policy checks. Exact-target acceptance remains pending; full workspace operation/conflict/Undo coverage remains open.

## Go Tools — FA corrective checkpoint 3 (unaccepted)

- Reorder native Run fragments around target and execution controls; use product enum labels without changing XML identifiers. Keep runtime details and Delve as separate optional fragments.
- Show a filesystem-only SDK candidate and existing saved-project toolchain observations with provenance/freshness; no automatic tool validation or SDK registration. Delve Check does not write the detected path.
- Group Build target/flag/environment controls, hide inherited flag editors, and reset initial Build scroll. Use one live, filterable, owner-bound package picker with explicit refresh, cancellation and context revalidation.
- Exercise default/expanded native RunManager profiles and stale-to-refresh picker in the IDE companion. Add independent SDK/package/enum/cancellation policy regressions. Target acceptance remains NOT_RUN.

## Go Tools — FA corrective checkpoint 2 (unaccepted)

- Use native toolbar actions for environment rows, SDK registry and content roots; keep secondary buttons at natural width and make Settings hosts follow the viewport.
- Align form labels, use actual editable focus targets and hide inapplicable controls while preserving draft values. Show inherited-layer previews without exposing arbitrary environment values or invoking tools.
- Notify native editor listeners of accepted environment changes even when summary counts are unchanged. Add independent width/visibility regressions, native focus-target checks and an actual modal environment edit scenario.
- Cumulative over checkpoint 1; exact-platform results remain pending. See STATUS for partial dispositions.

## Go Tools — FA corrective checkpoint 1 (unaccepted)

- Publish resolved Project Structure observations within the originating modal owner, guarded by current revision and owner lifetime; distinguish loading, stale and failed states.
- Invalidate workspace observations after mutating Go Tool commands even with auto-sync disabled; validate detached Run template drafts before writing; make output verification cancellation-aware and preserve environment draft values across operation changes.
- Strengthen automated evidence for populated tables, effective cwd, mutation/refresh transitions, scroll reachability, nested tabs and control-width advisories. Exact-platform acceptance remains pending; later FA UI redesign is not included.

## Go Tools — TA corrective source checkpoint (unaccepted)

## Go Tools — automated acceptance bootstrap (unaccepted)

- Add independent native and actual IDE integration/UI CI lanes, preserving the existing build and host checks.
- Build a disposable test-only companion, exercise real Go/gopls and native execution, capture geometry, screenshots, logs and JUnit/HTML/JSON evidence. Fail on missing evidence rather than treating unexecuted tests as passed.
- Initial scope and remaining automated coverage are documented in `tools/acceptance/README.md`. Exact-SDK compilation and execution await CI; no production API or dependency changes in the acceptance infrastructure.

- Bind output replacement approval to existing file identity and content, renew only for verified owned publications, validate staging directories, and preview actual Go-generated workspace changes before commit. Old v2 approvals require reconfirmation.
- Recheck settings after validation and expose separate graph, package and native-library projection states; unify failure handling and preserve causes.
- Improve Run preflight diagnostics, executable intent and preparatory cwd; make form measurement width-aware, restore scroll fallback, improve accessible controls and raw path copy, prepare observation tables off EDT.
- Track observed process descendants across parent exit, prewarm lexical prefix checkpoints locally, and accept supplementary Unicode file names. Extend existing regressions; see STATUS for unresolved native and filesystem limits.

## Go Tools — RA Windows host-check correction

- Use portable manifest path spelling in the real Go workspace edit fixture; preserve the exact DiskPath contract and add failure diagnostics. No runtime change.

## Go Tools — RA final source checkpoint (unaccepted)

- Cache lexical prefix state across edits for large Go files, preserve bounded cold-path work and share the rules with TextMate.
- Revalidate selected package identity in the actual Go execution context, request package names in resolver output and separate parent cwd inheritance from launch validation.
- Improve adaptive composed fields, form sizing and recovery from partial settings publication; retain user-controlled local-only settings and explicit tool trust.
- Add opt-in exact-platform native audit fixtures without changing the normal CI workflow. Native compilation, execution and acceptance remain open (see STATUS and SMOKE_TEST).

## Go Tools — RA corrective checkpoint 2 (unaccepted)

- Add explicit recovery for malformed or unsupported core settings layers, application Apply plan revalidation and best-effort write rollback with reconciliation reporting.
- Separate package observation invalidation from dependency graph refresh, share exclusion filters and require explicit refresh for stale package picker data.
- Separate test Stop from infrastructure failure; use a common bounded noninteractive process wait and cleanup contract with trust checks.
- Replace unsupported environment controls with explicit Set/Unset rows, expose raw path copy, align hover text and measurement, use originating modal owners and require explicit package choice when observation is ambiguous.
- Add independent regressions and native smoke cases. Four previously untouched RA cards remain open; see STATUS for partial fixes and verification limits.

## Go Tools — RA corrective checkpoint 1 (unaccepted)

- Bind output replacement approval to physical destination and directory identity; confirm the resolved output on a worker, and reserve publication separately from process launch. Reconfirm legacy approvals. Check effective GOOS/GOARCH before Run-after-build.
- Protect workspace replacement operations against stale mappings, gate project-origin SDK checks on trust, diagnose unavailable local Run bindings, and reconcile settings after partial Apply failures.
- Preserve excluded roots and invalidate observations with automatic refresh disabled. Separate inherited compile context, enforce run flag ownership, and improve package context selection.
- Give SDK selection a full-width row, shorten long options with wrapped explanations, separate observed entries and details into tabs, surface background update failure and disable busy workspace controls.
- Add output approval, execution, workspace and Unicode regression cases. Remaining RA items and native verification gates are listed in docs/STATUS.md.

## Go Tools — GT corrective candidate (unaccepted)

- Prevent implicit manifest saves and stale workspace drop operations; require trust and bind replacement consent to a local absolute output destination.
- Improve shared adaptive forms, project pages, SDK draft handling, validation, observation identities and background dependency formatting.
- Separate compile-only intent from runtime options; preserve explicit working directories; classify read-only workspace commands and real test packages; finalize interrupted test streams.
- Repair manifest checksums, quoted-condition indentation and Unicode-safe hover signatures. Add independent regression checks and stream cases. Complete remaining GT source corrections: machine-local Run templates, resolved cwd preview, stable observation identities across pages, typed field/layer validation and contextual project Settings provider. Exact target compilation and native acceptance pending.

## Go Tools 0.2.0-dev.36.2.4 — CI and platform API candidate

- CI fix 1 restores the compatible task copy for OpenIDE 263.7307.200.5, preserving caller options and hook order. Check both Kotlin and Gradle Problems warning formats.
- Bound SDK acquisition and keep Gradle reports. Run native Go CLI fixtures on Go 1.23.2 and 1.27.5 on Linux, Windows and macOS. Check compiler diagnostics and the contents of both distributions.
- Migrate Code Vision, file selection and navigation, SDK suggestions, project opening and Before Launch persistence and configuration. Keep native start receipts and wizard publication on the pinned OpenIDE API.
- Require explicit selection for missing Before Launch references. Recheck saved Go Command tasks after upgrading. Recreate a task if the IDE did not restore its reference.
- Track detached SDK ownership and refresh settings after partial root commits. Preserve safe, uncommitted changes for retry. Report LSP adapter incompatibility once per project.

## dev.36.2.3 — corrective candidate

- Preserve distinct SDK installations while rejecting actual aliases; accept empty Go package observations without accepting missing required module metadata; synchronize on source structural changes.
- Separate Build/Environment configuration and effective observations, shorten context labels, condition Wizard fields/validation by project type, use contextual file chooser locations and requested native menu ordering.
- Map known Go TextMate literal scopes to configurable Go attributes without modifying other schemes or languages; defer native file editor opening outside the write command.
- Migrate confirmed platform APIs, checked JSON map conversions, and update CI action majors. Remaining internal/deprecated boundaries and runtime gates are recorded in STATUS/API_AUDIT/SMOKE_TEST.

## dev.36.2.2 — UI and startup corrective candidate (unaccepted)

- Place Go Project Structure beside Settings; replace the seven horizontal tabs and diagnostic dumps with sidebar navigation, structured read-only observations, compact SDK selection and native help. Group secondary wizard settings in a private Cancel-safe dialog; improve Settings and Run editor shared controls.
- Reuse the last confirmed physical routing roots as a bounded, machine-local startup hint, validated against local topology, metadata and structural invocation inputs. The authoritative resolver still reconciles every real difference; no graph cache, no extra Go command, no timed retry.
- Route Go TextMate indentation through the existing conservative Go lexical rules; delegate other TextMate files to the next native provider. No TextMate bundle mutation. Native paint, menu placement, restart counts, Enter/Backspace and exact SDK CI still require proof.

## dev.36.2.1 — Corrective integration candidate (unaccepted)

- Separate SDK discovery/use from explicit registration; avoid pre-trust tool execution on import, validate staged SDK additions and explicit local tools; bind project-local aliases through native VFS.
- Use existing filename index for nested Go manifests, conservative local bootstrap confirmation to avoid unnecessary first LSP replacement, retain genuine graph/vendor invalidation. Expire LSP notices on recovery.
- Reject workspace Go directives below an existing member’s minimum before creation.
- Preserve full typed Build intent and Before launch tasks in hammer action; support explicit staged atomic replacement of regular output files; strengthen native phase cancellation and startup-failure cleanup.
- Expand standalone regression checks and corrective acceptance gates. Exact SDK CI and native acceptance remain pending.

## dev.36.2 — Implementation closure (unaccepted)

- Stage native SDK registry deltas and restoration copies before publication; observe actual state after partial Apply failures.
- Use native Run configuration fragments and native environment value editor with explicit per-key unset; preserve empty values and inheritance.
- Reconcile native LSP submission Job completion and actual removal separately, fence stale starts using native stop stamps, and avoid automatic retries of unchanged rejected requests.
- Restrict engineering reports to bounded safe metadata and expand fixed diagnostic grammar. Upstream JetBrains 263 source checked; exact OpenIDE compilation and native acceptance remain pending.

## dev.36.2 — CI fix 1 (unaccepted)

- Correct Kotlin backing-field name collisions in the Delve and SDK UI accessors.
- Use canonical workspace/execution fixture paths and physical cwd equality; add discovery alias regression and actionable mismatch diagnostics. Linux independent checks passed in CI 132447530498; target compile and Windows/macOS rerun required. No runtime scope or version change.

## dev.36.2 — Implementation follow-up (unaccepted)

- Validate automatic SDK candidates off EDT, guard conflicting GOROOT, inherit native GUI environment and parent references. Use typed invocation records, input provenance, application defaults, dedicated build controls and staged native root drafts. Validate wizard plan before setup.
- Track project-local external editor demand and real vendor structural events. Add native execution path chooser, observed main-package suggestions, Before launch console and guarded local RunManager record cleanup. Paginate dependency details and restrict engineering output. Preserve optional Delve settings and no automatic installation.
- Exact SDK CI and runtime acceptance pending; native fragments/environment parity and registry transaction/lifecycle risks remain explicit in STATUS.

## dev.36.2 — Final Integration source candidate (not accepted)

- Restore optional Delve configuration at application, project/wizard and run levels. Explicit Detect/check, manual install instructions, no Debug runner or automatic installation. Delve alone does not invalidate LSP or dependency resolution.
- Native content-root/exclusion drafts and attach-existing-module controls; explicit workspace use/dropuse/replace/dropreplace through Go against a private copy and native guarded publication. Native Apply/Cancel/Undo and races require target proof.
- Machine-local project identity v2 uses the IDE project descriptor and host provider URI, without global lowercase/backslash conversion. Old machine-local project/run values are not migrated; application/shared settings retain their stores. Native alias/move/copy behavior remains unverified. Best-effort restore of changed core properties/shared intent on write failure; no cross-store ACID claim.
- Explicit existing output directory mode with Go-named staged artifacts, no overwrite, collision checks and partial-publication reporting. Preserve native build-only defaults and separate Run stage.
- Set Go plugin version to 0.2.0-dev.36.2. Add independent host-check CI matrix (Linux/Windows/macOS, Java25, Go1.23.2) alongside unchanged exact SDK build and Remote Tools checks. Standalone and local Go fixtures are not IDE acceptance. See STATUS and SMOKE_TEST for remaining gates.

## dev.36.2 — Visual Integration checkpoint (cumulative, unreleased, incomplete)

- W17: install exact approved Proposal A SVG light/dark family (28 resources, attribution); six file roles with association guard; semantic project, SDK and library roles. Preserve native toolbar/gutter icons, manifest nesting and all existing execution/semantic owners.
- D07: remove per-editor cloned scheme; stable Go-specific keys with Default/Darcula native additional attributes, plain constants/variables and predeclared/numeric categories. Palette is approximate, not measured historical GoLand RGB. Semantic-only preview. Actual scheme switching, user overrides and TextMate interaction still unverified.
- D04/D08: collection-aware native chooser labels and filtering, original URI/stamp navigation, physical root grouping with logical bindings and semantic presentation. Windows UNC syntax handled by native-path decoder; Windows VFS acceptance pending. No presentation-only roots event. Dependency view shows bounded roots and binding details from the existing snapshot, without new resolution.
- D09: bounded typed cause grouping, safe allowlisted facts, incomplete-sample/omitted-occurrence markers, exact expected vendor fallback; owned native resolution notification and current detail/settings actions. No raw stderr in automatic diagnostic reports. Normal installation help uses native dialog, no Delve promotion, engineering diagnostics separately grouped, templates/display branding cleaned up.
- Fresh standalone checks and exact SVG/raster checks passed. Exact SDK compile, full workspace/SM checks, actual native visuals, UI precedence, accessibility and lifecycle remain open. No version bump or Remote Tools changes.

## dev.36.2 — Execution checkpoint (cumulative, unreleased, incomplete)

- W18: retain exactly three native Go types. Typed package/directory/files targets, explicit/unique context, blank Go Tool, Test/Benchmark/Fuzz, per-run local SDK/policy/environment and independent runtime cwd/argv/env. Ordinary Run after build uses a mandatory `go build` phase and a fresh owned binary, not `go run`. Typed conflict validation includes effective GOFLAGS. No forced target architecture or network policy.
- Native child-handler pipeline, explicit fresh file output policy, unique temporary ownership, stop gate, real exit propagation. Native Go Command Before launch provider references a user-created Go Tool; optional parent compile context/env. No default task. Run XML serialization is read-only; local identity/revision on actual RunManager publication; explicit opt-in for portable intent sharing. Hammer uses a transient build-only configuration.
- Actual Go 1.23.2 fixture and standalone policy/regression checks passed. Exact native compilation, RunManager persistence/copy/delete, Stop/Rerun and Before launch acceptance remain unproved. Output-directory mode, native target suggestions/chooser fragments, complete macro/environment provenance and template persistence remain open. No version bump or Remote Tools changes.

## dev.36.2 — Project UX checkpoint (cumulative, unreleased, incomplete)

- W15: three creation modes (module, workspace, empty), shared configuration draft, SDK selection and local preflight; planned manifest writes refuse existing files. New Go Module / Go Workspace File actions use the selected project directory.
- W16: Go Project Structure presents seven pages over one draft and the existing resolution snapshot. Explicit refresh uses saved intent. SDK registry additions/removals are staged with open-reference checks; environment distinguishes inherit, set-empty and unset. Go gopls action opens the existing application settings.
- Pure creation policy and local Go manifest parsing plus prior standalone checks passed. Native wizard timing, SDK/store atomicity, editable roots, workspace membership/replacement operations, full typed controls, native UI/keymap and exact target compilation remain open. No version bump or Remote Tools changes.

## dev.36.2 — Lifecycle checkpoint (cumulative, unreleased, incomplete)

- W19: project lifecycle coordinator centralizes plugin LSP start/stop and actual descriptor reconciliation, generation-guards async discovery and integrates SDK/resolver/content/trust/native editor demand. Existing-client SDK transition coalescing; no initial network/full-graph barrier. Native manager keeps process lifecycle and manual restart.
- Separate workspace folders, routing coverage and library presentation diff; no roots event for label-only changes. Preserve manual sync when automatic sync is disabled and reject superseded results. No styling changes.
- Pure policy and existing standalone checks passed; exact SDK compile and native lifecycle/routing/acceptance still pending. Foundation gaps remain. No version bump or Remote Tools changes.

## dev.36.2 — Foundation checkpoint (unreleased, incomplete)

- W20: restrict SDK candidate discovery to inherited PATH and explicit GOROOT; remove guessed SDK installation directories. Host-specific executable suffix and native path checks; separate bounded, no-toolchain-download SDK version validation for explicit detection and wizard preparation. Correct macOS GOENV location and bound the read for separate tool discovery. Preserve normal Go network/toolchain policy.
- W16: common environment validation and command-intent flag selection; detached project configuration draft with conflict detection, prevalidation and classified changes. Unchanged and build-only Apply do not restart LSP or refresh libraries; semantic-only changes use existing restart path. Preserve legacy project storage until native identity and cross-store staging are completed.
- W17/W19 groundwork: retain context-specific projection bindings before physical root deduplication; introduce typed query failure occurrences without raw stderr. Existing presentation and lifecycle remain in place.
- Not a new release. Exact SDK compile, full workspace integration, native project identity/GUI environment, complete invocation/observation ownership and acceptance remain open. Remote Tools unchanged.

## 0.2.0-dev.36.1.1 — Workspace Core Stabilization

- D01a: recognize vendor directory creation/copy and both sides of rename/move, independently of previously resolved roots. Keep existing single-flight generation and debounce; no polling or fabricated events.
- D01b: compare the published resolution context (toolchain, members, vendor selection, dependencies, availability, environment) with the running descriptor, not just projected roots. Reconcile only on meaningful publication changes; reuse the native single-client restart path when needed. Invalidate relation targets on that transition. No unchanged-refresh restart.
- D02: identify failing Go command and working context; reconstruct recognized version, missing package, disabled proxy, HTTP/TLS/connectivity causes from bounded stderr. Unknown errors retain a safe category; never log raw stderr, env, flags or authenticated URLs.
- D03: reuse known valid VFS roots rather than refreshing each path; record discovery, resolution, per-command, VFS and publication durations without project paths or secrets. Native performance not yet measured.
- D05: publish resolved vendor library roots through the existing synthetic library provider even inside content roots; preserve distinct physical copies and avoid unnecessary extra LSP routing roots. No persisted generated library entries, custom index or duplicated source files. Native overlap/indexing behavior requires runtime validation.
- User's dev.36.1 Windows evidence: SDK auto/local, independent and workspace contexts, external/local replacements, airgap failure isolation, and editor/run/test regression checklist passed. Vendor appearance/recovery and diagnostics remain open pending this patch's acceptance. D06 not reproducible after cold restart; no completion/import/inlay/Undo changes. D04/D07/R18 and W15–W17 remain UI work.
- Local pure scheduling/diagnostic and workspace checks, real Go 1.23.2 fixtures with a test-only JSON adapter, and patch replay passed. Exact OpenIDE SDK/Java 25 build and native runtime acceptance pending.

## 0.2.0-dev.35 — Go Tools identity and editor consistency

- Rename plugin to Go Tools and change plugin ID to `io.github.lampatorsherov.go.tools`; uninstall the old plugin first. No pre-release compatibility requirement. Remote Tools unchanged.
- Clear stale Code Vision and gutter snapshots on document/project revision changes and reject invalid targets and asynchronous navigation fallback after revision/session changes. Keep viewport reuse and existing event-driven debounce; no new retries or server restarts. Invalidate relation state on SDK attachment before the existing restart.
- Expand the opt-in diagnostic range trace to compare LSP UTF-16 positions with editor offsets. No unverified annotation range correction. Fix import help text only; automatic removal, Undo semantics and inlay adapter unchanged. User confirms dev.34 direct inlay adapter works.
- Exact SDK CI, packaged ZIP and in-IDE acceptance pending.

## 0.2.0-dev.34 — Normalize successful empty native inlay responses

- Runtime dev.33: automatic unused import removal works; reported delay resolved after warm-up. Direct gopls still leaves one or more orphan inlays when a nonempty hint set becomes empty. On the same plugin, the diagnostic null-to-array probe immediately clears them (gopls v0.25.0 / Go 1.27.5). No import behavior change.
- The comparable upstream 263.7307.200 inlay cache maps null through aggregateToPullResult to Failed and retains the old snapshot. Use the descriptor-specific internal Lsp4jServerWrapperCreator hook to normalize successful null results to empty lists only for textDocument/inlayHint, before the request executor. Forward every other operation and preserve errors and cancellation. No additional processes, RPCs, timers, cache invalidation or editor manipulation. Remove the adapter when upstream fixes the cache contract.
- Local future checks pass. Exact vendor SDK compilation and direct-gopls Windows acceptance pending.

## 0.2.0-dev.33 — Separate import action and native inlay defects

- Runtime RPC evidence from two v0.24.0 sessions (built with Go 1.27.5 and 1.27.3): seven `UnusedImport` Quick Fix requests return successful `null`; unrelated `UnusedVar` produces a normal versioned edit. CLI confirms `source.organizeImports` exists in v0.24.0 and v0.25.0. No new URI hypothesis. Use a single versioned organize-imports action for the automatic policy; reject additions, alias changes, reordered retained imports, removed unconfirmed imports, non-import changes, unsupported syntax and comments within imports. Preserve trust, snapshot, version, file identity, Undo and editor gates. Manual Optimize Imports unchanged.
- Both RPC sessions return correct current inlay results; all 19 successful empty responses are JSON null. Remove `GoLspResultRecovery`, its evidence service, renderer heuristics, timer and duplicate RPCs so native behavior can be independently tested. A standalone diagnostic null-to-empty-array probe may test this hypothesis; not part of the production plugin. Native hint bug is NOT fixed or accepted yet.
- Local pure Kotlin editor checks pass. Exact SDK compile and Windows runtime acceptance remain pending.

## 0.2.0-dev.32 — Canonical local Windows LSP document identity

- Dev.31 runtime: duplicate hammer fixed (one visible). Unused fmt import and orphan parameter hint still reproduce on the home Windows PC; user reports earlier import optimization worked on the work PC. No fresh dev.31 RPC or import trace supplied; shared root cause and remaining failing guard are not proven.
- Canonicalize local drive URIs in the Go descriptor to match gopls's uppercase-drive, net/url path spelling, encoding the actual VFS path exactly once. Compare Quick Fix and self-definition targets to the actual editor VirtualFile/path, with VFS and background physical identity fallback, not two serialized document identifiers. No blanket case folding or remote authority rewriting. Keep document-version, edit, trust and Undo validation unchanged.
- Add opt-in `openide.go.lsp.paths` debug category for local URI/path comparison; add Quick Fix rejection predicates and hint evidence counts to existing diagnostics. No new inlay recovery behavior, retries, timers, server restarts or invalidations. Path change may affect native hints but is not a proven hint fix.
- Pure Kotlin target/file tests pass; example URI strings independently match Go net/url. Exact SDK compilation and Windows runtime acceptance remain pending.

## 0.2.0-dev.31 — Restore LSP4J Either import

- CI run 132065352817 (dev.30, commit 85a461bd6c406198f457d2788d68aaa787b1f57b) failed at :go-tools:compileKotlin: missing Either import in GoAutoImports.kt:234 caused three unresolved references. Restore the import from dev.29; no change to behavior, retries, or validation. Remote Tools buildPlugin completed; Go product checks and packaging did not run.
- Build-only hotfix. Exact SDK compilation and dev.30 runtime acceptance remain pending.

## 0.2.0-dev.30 — Remove speculative recovery loops

- G10: remove the four automatic retry attempts and the unproven diagnostic wording rewrite. The original, compiler-confirmed diagnostic is sent once per admitted edit snapshot. Busy editors defer the candidate or the already validated edit until real focus, caret, selection, completion or server lifecycle events; no second RPC for a ready edit. Preserve local-file URI identity, exact versions, safe offsets, Undo, and single-document edit guards.
- G09: retain the evidence-correlated dev.29 orphan-inlay candidate, but remove the timed retry loop. A failed/malformed/obsolete response never authorizes disposal; a newer document edit may trigger the normal coalesced request. The shared renderer is not cleared wholesale.
- G08: remove the 1.4-second duplicate project revision, per-declaration and unavailable-result retries, and synthetic didChangeWatchedFiles from target resolution. Preserve real document/VFS/server lifecycle invalidation, finite continuation batches, target validation and stale-navigation guards. Normalize successful null list results at the protocol future so an empty result is distinct from failure. Missing/unavailable results are omitted, not converted to zero.
- G02: remove the unconditional daemon restart on server initialization; platform owns native highlighting, our decoration refresh remains tied to server lifecycle. No SDK/library/root routing changes. Leave legitimate event debounces, bounded RPC deadlines, and explicit local DAP diagnostic probe unchanged.
- Source and two autonomous Kotlin check suites verified; exact SDK CI and runtime pending. Repeat dev.29 acceptance plus cross-file creation/deletion, SDK switching, and focus/completion/Undo import scenarios. No new feature or changed network policy.

## 0.2.0-dev.29 — Log-driven build UI and editor recovery

- Dev.28 runtime: Go-only Project Structure removal accepted. New Project and New Module remain accepted. Duplicate hammer and unused imports/orphan inlays still reproduce after typing and deleting `fmt.Println("smt")`.
- Build UI report identifies `CompileDirty` plus `OpenIDETools.GoBuild` in the visible NavBarToolbar. Guard native JVM CompileDirty only in dedicated Go projects; keep the Go action and other project types unchanged.
- Import trace confirms a targeted Quick Fix with matching document version, but `sameUri=false`. Compare decoded local file identities (including Windows drive spelling), not raw URI strings; preserve all other edit validation and use no UI-thread filesystem access.
- Inlay trace identifies the shared `PresentationRenderer`. Collect prior gopls display evidence, correlate a unique position/label on affected lines, and reconcile only these candidates against the current successful server response. Distinguish a successful JSON null from transport/timeout failure; coalesce rapid edits per editor. No generic renderer-wide deletion or server restart. Association and UI recovery remain candidates pending runtime acceptance.
- Added regression checks for URI variants, hint evidence/absence policy and CompileDirty guard registration. Exact SDK compile and runtime are pending.

## 0.2.0-dev.28 — Auto-import compilation hotfix

- CI run 132036370858 (dev.27, commit b8a594ea514ff44cadb5342986c68b1eac6e22ed) failed at :go-tools:compileKotlin: GoAutoImports.kt:188:37, VAL_REASSIGNMENT. The local document snapshot named source shadowed Diagnostic.source in apply. Rename it to documentText and explicitly assign this.source. Remote Tools buildPlugin completed; Go product checks and packaging did not run.
- Build-only fix; dev.27 behavior and focused acceptance remain unchanged. Exact SDK compilation pending CI.

## 0.2.0-dev.27 — Go-only project UI and editor recovery candidate

- dev.26 user confirmed Go is under New Project, a sample project is created and generic New Module is absent. Screenshots still show an unused fmt import and an orphan parameter hint after removing a call, even in otherwise valid code. Generic JVM Project Structure exposes JDKs and two green hammers are visible. No complete dev.21–26 acceptance is established.
- G11: contextually guard ShowProjectStructureSettings and OpenModuleSettings in dedicated Go projects, preserving the original actions in other projects and Go settings. Keep the accepted ToolbarRunGroup Build action placement and remove the extra MainToolbarRight fallback; actual duplicate origin and remaining single hammer require runtime verification. No toolbar customization mutation or global Java disable.
- G10: retain compiler diagnostic, exact target, single-document versioned gopls quick fix and focus/Undo guards; apply its validated UTF-16 text edits synchronously in one platform write command instead of asynchronous intention invocation. Reject invalid, overlapping, no-op or out-of-edit-region edits and non-UTF-16 encodings. Add reason-only logging; root cause of the reported failure is still unproven.
- G09: replace ineffective whole-session cache reset with a narrowly scoped removal of platform LSP inline hints whose pre-edit anchors were inside deleted non-whitespace text. Unknown renderer classes are left alone. Optional debug-only same-session inlay response counts and renderer class names help distinguish stale server results from editor retention; no source content, automatic new server, or periodic polling.
- Pure policy and XML registration checks pass; exact SDK CI and real editor behavior remain unverified. Existing wizard, Go SDK selection, Build/Run/Test execution, navigation, Remote and debugger unchanged.

## 0.2.0-dev.26 — Diagnostic message API build hotfix

- dev.25 CI run 132022605338 failed in :go-tools:compileKotlin: OpenIDE's LSP Diagnostic.message is Either<String, MarkupContent>, not String (four compiler errors in GoAutoImports and GoLspIntegration).
- Extract diagnostic text explicitly for the existing import policy; preserve the original diagnostic for the first request. The compatibility retry only rewrites plain-text messages and wraps the replacement in Either.forLeft. Markup is not rewritten. Existing code-action and version guards are unchanged.
- Build-only hotfix; exact SDK CI and all dev.25 runtime scenarios still pending.

## 0.2.0-dev.25 — Modern Go language wizard and editor recovery (source candidate)

- dev.24 runtime: unused imports still remained after deleting the call; parameter hints persisted at unrelated positions; Go appeared under Generators with an empty first screen; generic Module remained visible in the Go project context menu.
- Register the modern language wizard, hide the legacy builder in the wizard, guard NewModule and NewModuleInGroup in dedicated Go projects. Reuse module setup, local SDK discovery and sample generation.
- Refresh the existing LSP client's cached results once after a destructive edit burst involving hints/call delimiters, instead of only refreshing the declarative drawing pass.
- Use raw diagnostic wording, retry compatible compiler-confirmed unused-import diagnostics for gopls import fixes, and validate the document version; unrelated project revisions no longer cancel file-local fixes. Add bounded retries and reason-only logging.
- Platform build and real editor behavior remain to be verified; no claim of fixed runtime root cause for stuck hints/imports.

## 0.2.0-dev.24 — Import recovery and native Go project creation (source candidate)

- dev.23 user screenshots show an orphan parameter inlay after removing a call and a retained unused `fmt` import even after reopening; SDK is visible in External Libraries. Full dev.21–23 acceptance is not established.
- G10: accept compiler unused-import wording variants; preserve pending eligible edits through autosave/focus changes; bounded retries for rejected or stale requests, no automatic edits on initial open, no weakening of versioned single-document Quick Fix/Undo checks. Category-only debug logging `openide.go.imports.auto`.
- G09: one debounced native inlay pass recomputation after deleting a range containing inline inlays. Candidate mitigation, exact runtime cause unproven; no manual disposal of platform hints or server restart.
- G02/G03/G11: extend existing Go module builder with installed executable selection, module path and optional sample, initialize go.mod, attach SDK and preserve existing manifests. Hide generic NewModule action only in dedicated Go projects when Java plugin is installed; delegate elsewhere. No new nested Go module wizard, no blanket prohibition of Java actions in other IDE dialogs.
- Pure regression checks pass; exact SDK compilation and real wizard/editor acceptance pending. Build/Run/Test, debugger, navigation and Remote Tools unchanged.

## 0.2.0-dev.23 — Fresh Go project SDK attachment (hotfix candidate)

- User reports that a clean project opened with automatic External Libraries refresh enabled lacks the SDK in External Libraries. Exact runtime root cause not yet established. Source audit: an otherwise valid effective GOROOT was discarded when dependency listing failed; startup could skip a late dedicated module model; URL-only root registration did not verify actual native roots.
- Publish validated GOROOT independently of module query success, attach missing SDK promptly under the existing ticket/settings/trust guards, preserve existing dependency roots on failed module listing, and treat no-module/no-workspace as an empty graph. Use resolved VFS source roots and check actual module SDK inheritance. Reconcile late dedicated model once on root events and resume automatic refresh when trust is granted; no generic/JVM migration, polling or environment overrides.
- Pure regression checks cover partial SDK discovery, empty graph and workspace discrimination. Full exact SDK CI and runtime acceptance pending. Template hotfix retained; no editor/Run/Test changes.

## 0.2.0-dev.22 — Native Go file template registration (hotfix candidate)

- dev.21 runtime feedback: creating an Empty Go File raises `Unknown bundled file template: OpenIDE Go Empty: go` from `FileTypeUsageCounterCollector.logCreated`, called by `CreateFileFromTemplateAction` in `GoNewFileAction.kt:97`. All three internal templates lacked explicit platform registration; register them through `com.intellij.internalFileTemplate` without changing the creation action or contents.
- Product checks verify that all three named internal templates have exactly one registration and a non-empty corresponding bundled resource. Runtime confirmation pending for Empty, Simple application and Test creation, including absence of IDE Internal Errors. Remaining dev.21 acceptance is open. No navigation or other feature changes.

## 0.2.0-dev.21 — Cross-file target correctness and native New actions (source candidate)

- dev.20 CI passed; user checklist: 39 PASS, 4 FAIL (delete usage file, delete implementation, refresh without reopening, stale counters), 2 SKIP (two cross-file navigation cases). User screenshot showed a retained `1 usage` for `file.go:4:2` and `Go usage source unavailable`; source audit confirms unvalidated target publication and separate unresolved navigation paths. Exact runtime origin of the stale server/VFS snapshot not proven.
- G08/G04: resolve local file URIs and validate existing sources before publishing complete usage/implementation counts; retain VFS identity/URL and document/file stamps; unify direct jump and popup/gutter navigation, reject stale coordinates instead of silently failing. Use bounded retries and one trailing reconciliation after changes, never periodic polling or a new gopls session. Re-notify an actually absent project file at most once per URI/epoch (128 URI cap) only when a stale server response names it. Native ordinary definition navigation remains delegated.
- G06/G11: native New Go File (Empty file, Simple application) and New Go Test File; bundled templates, bounded package header discovery off EDT, filename checks and native create/select workflow. No generated test bodies or go mod/work initialization actions yet.
- Imports on the fly was accepted; no changes to that implementation. Build/Run/Test, debugger and Remote Tools untouched. Pure target/template checks pass; target SDK build and runtime acceptance pending.

## 0.2.0-dev.20 — Editor parity (source candidate)

- dev.19 runtime acceptance: 39 PASS, 0 SKIP, 0 FAIL, no additional defects reported. Bodyless navigation, mouse keymap, module refresh and native Optimize Imports on Save accepted.
- G10/G11: opt-in compiler-confirmed unused import removal while editing; targeted versioned gopls quick fix, debounce, stale snapshot checks, bounded chain, Undo/Redo guard. Existing explicit and on-save optimization unchanged. Imports section in Go settings.
- G08: project-scoped revision invalidation for relevant document/VFS changes; bounded continuation beyond 32 declarations, stale usage/implementation selection rejection, existing shared gopls and concurrency limits retained.
- G04: reject stale explicit declaration-to-usages results; existing chooser retained. G05 range diagnostics unchanged pending concrete server range evidence.
- Standalone Kotlin checks passed; exact SDK CI and runtime acceptance pending. Build/Run/Test, debugger, Remote and network policy unchanged.

## 0.2.0-dev.19 — Navigation edge cases and module refresh (source candidate)

- dev.18 runtime navigation acceptance: 35 PASS, 1 SKIP, 0 FAIL; compact popup styling remains an issue. dev.17 feedback: slow library removal after Tidy.
- G01: schedule coalesced library refresh after successful module-changing LSP command response; save previously clean cached go.mod/go.sum documents for explicit go.mod actions before the disk-based query; retain VFS fallback and automatic-refresh off switch. Timing-only debug category `openide.go.libraries.sync`; no source/path/credential logging.
- G04: exact function/method selection from documentSymbol when definition is missing or targets non-Go implementation, with explicit builtin reference limitation and no misleading builtin zero counts. Compact escaped native label, active single-click mouse modifiers; no second navigation action.
- G10: explicitly prefer supported server organizeImports for Go source through native implicit/explicit optimization actions. On-the-fly trigger still open. G05 unchanged; no diagnostic range guess. Full native Show Usages/hover renderer parity remains open.
- Exact SDK CI and runtime acceptance pending. Build/Run/Test, debugger, Remote and network policy unchanged.

## 0.2.0-dev.18 — Declaration navigation (source candidate)

- dev.17 user confirmed Ctrl-hover checks and observed that unused private-symbol dimming recovers when compile errors are fixed; no independent unused analysis or diagnostic color change.
- Extend the existing Go-only Ctrl-hover adapter with a bounded brief definition from same-session `textDocument/hover` after successful definition resolution. Publish underline before requesting hover; dismiss the non-focusable popup on existing invalidation events. No full-documentation or network changes.
- Extend native `GotoDeclaration` action for Go source only using server-confirmed self-definition, then `textDocument/references` with `includeDeclaration=false`. Distinguish zero/one/many and unavailable results; use existing native chooser and OpenFileDescriptor. Delegate non-Go and normal definition cases to the platform implementation. No new keymap. Exact platform action registration, event dispatch and compatibility must pass CI/runtime.
- Independent display/position checks passed. G05 diagnostic ranges, G10 imports and other backlog items are unchanged.

## 0.2.0-dev.17 — Acceptance fixes (source candidate)

- Default-on automatic library refresh in trusted Go projects; preserve explicit off and manual Refresh. Disable default `run_govulncheck` lens, keep automatic vulnerability analysis and `vulncheck` lens off. No network environment override or corporate database implementation.
- Native indented line commenting in go.mod/go.work, not block comments or checksum files. Replace executable AWT dialogs with native chooser controls bound to the actual settings fields.
- Compact gopls version in the existing language-services widget, with Go settings link. A Go-only Ctrl-hover visual fallback uses existing LSP definition requests, native hyperlink attributes, debounce, single-flight and stale-result guards. No click/keymap override or new semantic engine. Declaration-to-usages and unwanted native documentation popups remain open.
- Request native daemon rehighlighting once on server initialization, as a candidate fix for already-open editors after SDK switch; actual lifecycle recovery requires runtime proof. Library query failures report exit code and safe fixed categories derived from a bounded in-memory stderr sample; retain old roots and deduplicate equivalent failures.
- Independent Kotlin checks for display spans, policy and safe error categories plus existing pure checks passed; exact SDK compile, full productChecks and runtime acceptance pending. Diagnostic range and automatic imports unchanged; Build/Run/Test, debugger, Remote and CI unchanged.

## 0.2.0-dev.16 — First parity implementation pass (source candidate)

- Project-lifetime dependency synchronizer: optional automatic refresh on open, saved/external changes to Go manifests and vendor/modules.txt, and effective settings changes; debounce, single-flight tasks, cancellation, generation validation, no-op root model reconciliation, retain previous roots on failed queries. Manual refresh remains available. No polling or imposed Go environment. Automatic tool execution is a machine-local per-project opt-in, disabled by default because Go queries may use the configured network or select a toolchain.
- Machine-local project Go executable overrides application default for SDK selection, gopls PATH (unless explicitly overridden), Run/Test/Tool and library refresh. Successful explicit/opt-in module resolution also reads actual GOROOT, GOMODCACHE, GOWORK and GOMOD via `go env -json` and reconciles the effective SDK. Global Go path changes no longer overwrite projects with an explicit project selection. Actual multi-SDK behavior requires runtime validation; environment overrides and automatic toolchain switching outside refresh are not fully reconciled yet.
- Enable gopls module maintenance Code Lens sources for tidy, vendor, upgrades and explicit govulncheck by default, with a Go Modules toggle; automatic vulnerability analysis stays off. Native Code Vision display and commands are not verified yet.
- Optional debug-only range trace for manifest error annotations, coordinates only; no speculative underline extension and no change to diagnostic severity or Ctrl-hover behavior. G04/G05 remain open; unchanged LSP root sets avoid restart but changed routing roots still use the platform restart path. Vendor graph and download-only events remain open. Cache-only automatic synchronization was subsequently removed from the required scope (see policy clarification below). No automatic import optimization added in this increment.
- Pure Kotlin sync scheduling/event filters and retained independent checks passed. Exact OpenIDE SDK, Gradle and Java 25 unavailable here; CI and runtime acceptance pending. Remote, Delve, GUI debugger and accepted Build action unchanged; execution only consumes the selected project Go path/environment.

- Documentation-only policy clarification after dev.16: normal configured Go toolchain/gopls network operations are allowed. Default-on automatic refresh in trusted projects and default-off vulnerability actions are pending implementation; no separate cache-only/download-consent feature, no public vulnerability database integration. See REQUIREMENTS and STATUS. No code or version change.

## 0.2.0-dev.15 — Libraries and manifest editor (CI green, scoped runtime feedback)

- dev.14 accepted as the stable base by the user: the main toolbar hammer works; no additional build button in Run/Debug Configurations is requested. No change to execution actions or debugger.
- Register `GOROOT/src` as SDK class/source roots; repair earlier SDKs on open and tool selection. Resolve VFS roots off EDT.
- Native External Libraries refresh (`Tools > Refresh Go External Libraries`) uses the configured Go environment and `go list -m -json all`; attach only downloaded versioned module directories, including versioned replacements, not local replacements or the entire module cache. Explicit refresh may access the configured proxy. Retain old roots on query failure; vendor mode may require a separate implementation.
- Separate IDE LSP routing roots from initialization workspace folders: retain one gopls session, include registered library sources in the IDE routing scope, and restart on actual root-set changes. Add a Windows drive-path fallback to native navigation. Library semantic highlighting, Reader Mode and Ctrl-hover remain runtime acceptance gates; no new hover implementation is claimed.
- Add manifest lexer, flat PSI, configurable theme-aware colors for `go.mod`, `go.sum`, `go.work`, `go.work.sum`, native file nesting rules, and expanded semantic token color categories. Full GoLand semantic parity (including rainbow identifiers) remains open.
- New pure checks plus existing SDK-home, decoration-anchor and indentation checks passed locally. Full Gson-dependent product runner and exact SDK compilation/packaging blocked by unavailable SDK, Gradle and Java 25; CI/runtime were not run locally; user subsequently reported green CI and runtime feedback (see STATUS). Remote plugin and CI unchanged.

## 0.2.0-dev.14 — Active navigation toolbar placement (sources)

- dev.13 runtime report shows registered Build action, no toolbar update, visible main-menu update, and an actual `NavBarToolbar` with RunConfiguration/Run/Debug/Coverage/Stop. `MainToolbarRight` contains Build in ActionManager but is not among the visible toolbars in the report. Missing project context is not the observed toolbar failure.
- Register the existing Build action before RunConfiguration in the confirmed `ToolbarRunGroup`, which upstream includes in `NavBarToolBar`. Keep MainToolbarRight support for alternative layouts, Tools/BuildMenu and Ctrl+F9. Move the Run-menu entry to its beginning for discoverability. Add navigation-toolbar groups to the existing manual diagnostic; no runtime UI mutation.
- Exact SDK CI and runtime placement still pending. No editor, execution, SDK, CI or Remote changes. Pre-release backward compatibility is not required (user decision); functional regressions remain unacceptable.

## 0.2.0-dev.13 — Build action placement (sources)

- dev.12 acceptance: 21 PASS / 2 FAIL. All comment, decoration stability and regression checks passed; Tools menu, Ctrl+F9, build-only and Run passed. Main toolbar and Run menu still absent.
- Register the existing Build action relative to SearchEverywhere in MainToolbarRight (documented upstream placement), and append it to RunMenu without a relative anchor. Keep the existing Tools/BuildMenu entries and shortcut. Handle missing header/menu project context only when there is exactly one open project; never select between projects. Existing Go-only execution guard stays intact.
- Add on-demand Build UI Diagnostics to inspect actual registered groups, visible toolbar action lists where available, and last presentation context. No startup scanning, background task, global customization reset or CI API audit.
- Source candidate only: placement in the exact OpenIDE product, the missing-context hypothesis and compilation are not yet verified. No changes to accepted editor, SDK model, test adapter or Remote Tools. Library highlighting, GOROOT roots and Reader Mode remain backlog.

## 0.2.0-dev.12 — Comment indentation and decoration stability (sources)

- dev.11 acceptance (submitted using the dev.9 form): 29 PASS / 2 FAIL; Ctrl+F9 and build-only pass, toolbar hammer and Run-menu action absent. Preserve the accepted editor colors, execution, project model, test hierarchy and independent feature settings.
- Register a Go-only native multi-language commenter with indented line comments. Do not alter global TextMate settings or replace the comment shortcut.
- Retain bounded, range-anchored Code Vision snapshots while the document is being edited; reject stale navigation, reconcile existing gutter highlighters instead of clearing them on each change. Keep the existing debounce, shared gopls session and concurrency limit. Native LSP parameter/type hints have their own lifecycle; their flicker is not yet isolated.
- Try the Run menu anchor `editRunConfigurations` and `MainToolbarCenter`; add a Tools menu fallback. No change to build execution or global toolbar customization.
- Backlog: theme-aware `go.mod`/`go.sum` highlighting and expandable nesting of `go.sum` below `go.mod` in Project View; not implemented here.
- Source-only candidate; exact SDK compilation and runtime acceptance pending. Remote and CI unchanged.

## 0.2.0-dev.11 — Nullable highlighter compile fix (sources)

- dev.10 CI failed in `GoEditorColors.kt`: the target SDK returns a nullable syntax highlighter. Guard optional lexical probing and retain normalization of default language keys even if no highlighter exists.
- No feature removal, workflow, test or Remote Tools changes. Full SDK compilation and IDE regression acceptance pending.

## 0.2.0-dev.10 — Regression recovery (sources)

- dev.9 compiled; user reported missing usage hints, nonfunctional run configurations and typing lag/flicker. Match locatable configuration options to the locatable base, preserve persisted IDs and restore native LSP capability negotiation.
- Native Code Vision usage and implementation providers have independent settings; pooled, bounded visible-editor computation publishes cached snapshots. Gutter shares relation results, without a second native relation pass. Remove the per-edit literal erase-markup pass; candidate editor-local lexical normalization and semantic built-in styles.
- Split paired braces on Enter, keeping caret at inner indentation; add pure regression checks. Toolbar placement remains a runtime candidate. No Remote Tools or CI changes.
- Exact SDK compilation and IDE acceptance pending. Theme changes may require reopening the editor; full GoLand color parity and debugger remain out of scope for this fix.

## 0.2.0-dev.9 — LSP initialization compile fix (sources)

- dev.8 CI failed in `:go-tools:compileKotlin`: `getClientCapabilities()` is not a Kotlin-overridable function on the descriptor. Customize hierarchical document symbols via `createInitializeParams()` (present, non-final in the retained target SDK audit), preserving the platform-generated capabilities.
- No feature removal, Remote Tools or CI changes. Exact SDK compilation and runtime acceptance pending.

## 0.2.0-dev.8 — Focused acceptance corrections (sources)

- dev.7 user acceptance: 18 PASS, 5 FAIL, Ctrl+F9 not checked. SDK attachment, no observed JVM startup activity, settings, error underline, popup, reverse type navigation and nested tests accepted.
- Separate gutter updates from usage Code Vision and inlay switches, reuse the same gopls session and bounded visible-editor requests; prefer hierarchical document symbols for interface members.
- Candidate literal font correction removes the lower lexical italic style before applying Go color attributes on visible numeric/boolean tokens; no global theme edits.
- Contextual help icons, distinct module/workspace and run configuration icons, suggested configuration names; build action in Run menu and candidate new-toolbar group.
- Handle Go build events separately from package test events to avoid duplicate synthetic failures. One synthetic package failure remains for test-runner reporting.
- Ctrl-hover styling and real XDebugger frontend are not part of this candidate. Full exact SDK compilation and IDE regression acceptance pending. Remote and CI unchanged.

## 0.2.0-dev.5 — Standalone check compile classpath fix (sources)

- dev.4 compiled both plugins; ordinary Gradle test has no sources. The dedicated `compileProductChecksKotlin` failed because Kotlin stdlib was declared runtime-only. Declare stdlib and SDK Gson as implementation dependencies of the check compilation so both compilation and execution have them. No production code, test assertions or CI workflow changes. Full CI pending.

## 0.2.0-dev.4 — Standalone check source-set fix (sources)

- dev.3 compiled both plugins and passed `goProductChecks` (indentation and test-event adapter). CI then failed in the ordinary `test` task: the standalone main classes are not JUnit tests.
- Move those unchanged checks to a dedicated associated Kotlin compilation; keep their test-only runtime dependencies and mandatory `check` dependency. The normal Gradle test discovery guard stays enabled. No plugin implementation or Remote Tools changes.
- Full CI and IDE acceptance still pending.

## 0.2.0-dev.3 — Standalone check runtime fix (sources)

- dev.2 compiled both plugins and Go test classes; searchable options generation completed. CI failed in `:go-tools:goProductChecks` before assertions with `NoClassDefFoundError: kotlin/jvm/internal/Intrinsics`.
- Supply Kotlin stdlib and the SDK Gson library on the test-only runtime classpath. Keep the product adapter checks enabled and leave production dependencies and Remote Tools unchanged.
- Full check/build and product runtime acceptance remain pending.

## 0.2.0-dev.2 — Go candidate compile fix (sources)

- dev.1 failed at `:go-tools:compileKotlin` in the supplied CI log; Remote Kotlin compilation completed.
- Add the existing bundled Test Runner plugin to Gradle and plugin.xml dependencies (SDK 263 separates it from the core). Preserve native SM test tree.
- Align nullable LSP diagnostic severity and module SDK, Kotlin project opener property, module model getter and OpenProjectOptions conversion import with target API.
- Extend exact SDK signature audit for project model and diagnostics; no new user-side probes. Exact compile/runtime remain pending. Remote Tools unchanged.

# Go 0.2.0-dev.1 — feature source candidate (2026-12-10)

- Dedicated Go SDK/module and fresh-root project opener, no global Java toggles; legacy `.idea` left untouched.
- Go settings: detected or explicit tool paths, user-triggered version checks, eight inlay switches, gofumpt/local imports, global and project JSON, same-session restart on apply. No automatic installs.
- Native LSP for Go and module/workspace manifests, bounded clickable usages Code Vision and inheritance markers. Numeric token/error severity mapping and conservative Enter indentation fixes.
- Persistent Go Build, Go Test and Go Tool configurations; explicit local Go commands, shared environment/build context, JSON test adapter for native SM runner.
- Diagnostics retained on demand under Tools > Go Tools Diagnostics. Remote Tools unchanged.
- Not a complete GoLand-parity release: exact compilation/runtime not yet verified; XDebugger frontend, profiling, coverage and remaining product scope open. See STATUS and SMOKE_TEST.

# Changelog

## Unreleased — research bootstrap (2026-12-09)

- Defined two independent products: Go Tools and Remote Tools (SSH first, WSL subsequently).
- Recorded target OpenIDE build and initial API candidates.
- Established repository documentation and verification workflow based on lathe-tools.
- No plugin code, compiled ZIP, runtime feature or release yet.

## 0.1.0-dev.1 — P1 sources (unbuilt)

- Audited target binary inventory; native LSP selected first.
- Added independent Go/Remote diagnostic actions, Gradle modules and CI workflow against exact SDK.
- No installation, build or functional feature verified yet.

## 0.1.0-dev.2 — Go P2a (sources)

- P1 installed and both native probe dialogs passed on IC-263.7307.200.5 (2026-12-10, user screenshots).
- Added opt-in local gopls integration using native LSP, a machine-local executable setting, project trust check and a dependency-free fixture.
- Remote Tools remains dev.1. CodeLens supplement and remote execution remain pending.
- P2a CI run 48490943302 failed to compile because the legacy TrustedProjects import/call is unavailable. Runtime not tested.

## 0.1.0-dev.3 — Go P2a compile fix (sources)

- Replace the legacy trust API with `com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(Project)`, retaining the safe-mode guard.
- Record CI failure and upstream API evidence. Corrected target compilation and runtime pending.
- Remote Tools remains dev.1.

## 0.1.0-dev.4 — Go P2a formatting fix (sources)

- Record dev.3 runtime acceptance: nine of ten checks passed as reported in the P2a conversation; formatting failed. Before/after screenshots show optimized imports but unchanged valid Go function body.
- Explicitly prefer gopls for supported local Go files via native LSP formatting customization. No extra formatter process or action. Target compilation and runtime retest pending.
- Remote Tools remains dev.1.

## Engineering Probe — Go 0.1.0-dev.5 / Remote 0.1.0-dev.2 (candidate)

- Record P2a formatting acceptance and reported JVM discovery/indexing; approved scope v2, single gopls semantics, offline-friendly without forced network policy, tool autodiscovery/manual override and no automatic installs.
- Native temporary Settings page with gofumpt, hints and semantic token switches; initialization/workspace configuration probe; remove forced GOTOOLCHAIN setting. Preserve dev.4 formatter and explicit gopls executable setting.
- On-demand report for existing LSP session, reference/implementation counts, code actions, settings, project/SDK snapshot and tool/fixture/DAP evidence. Manual relation popup and native Go Probe RunConfiguration. No new automatic Code Vision provider or native test/debug frontend.
- Remote on-demand existing local/WSL EEL descriptor/path/process proof; no actual new SSH provider. Exact SDK signatures/registrations/lifecycle bytecode CI artifact. Disposable fixture variants auto/generic for JVM startup comparison.
- Source candidate only: compile, native runtime and remote feasibility not established.

## 0.1.0-dev.6 — Go engineering follow-up (sources)

- Record dev.5 runtime evidence: direct LSP relations, native Run configuration, tool discovery, fixture build/test and Delve DAP passed; editor settings false at initialization, strict formatting and hints failed, semantic tokens inconclusive.
- Enable editor probe defaults only if unset; keep explicit false preferences, initialize form from saved values and distinguish current settings from descriptor snapshot. Explicitly gate native inlay and semantic requests by session settings.
- Correct diagnostic ProjectOpenProcessor class name and document JVM lifecycle limitations from exact SDK audit. No global registry/system-property changes. No Remote Tools source changes; remote acceptance deferred.
- CI compilation and editor retest not yet verified.

## Unreleased — final engineering acceptance

- Record dev.6 result 8/11 manual PASS and repeat protocol checks, remaining editor and JVM lifecycle defects.
- Go-only project model approved; CGO supported at toolchain boundary, no mixed JVM model; Remote deferred.
- Close standalone engineering user audit. No source or binary changes in this audit consolidation.

## Go 0.2.0-dev.6 (candidate)

- Record successful dev.5 CI and user acceptance (36/41).
- Top-level Go settings, natural-height fields, populated discovery paths, native executable file picker, copyable installation help and human-readable hints.
- Plugin-specific numeric/predeclared-constant color settings, generic error highlight, click-anchored usages popup, supplemental reverse/method gutter candidate using existing gopls.
- Compact run settings, transient build-only action and nested test event IDs (including slash names and interleaving regression checks).
- Retain Go-only project model, offline-friendly behavior, Remote Tools and CI without API audit. Exact SDK compile/runtime pending; full build window, debugger, coverage and profiling not completed.

## Go 0.2.0-dev.7 (candidate)

- Record product diagnostic: dedicated Go module exists but project/module SDK are both absent; Delve protocol checks repeated PASS.
- Register the selected local Go installation in the project SDK table, attach after module commit, and make Go modules inherit the project SDK. Reconcile once on opening an existing dedicated Go project and after applying tool settings; no migration of JVM/mixed projects or new background polling.
- Validate that the selected executable belongs to the detected SDK home; do not silently substitute an unrelated GOROOT. Add standalone SDK home checks. No GOROOT source roots or XDebugger frontend added in this fix.
- Exact SDK compile and runtime acceptance pending; Remote Tools and CI unchanged.

### R29.Final.4 — functional closure candidate (CI_PENDING, OPEN)

- Final.3 `fb1b44f`: partial 105/105; six-profile matrix 593/595 including Native. Light 150% I44 moved 22 px before any mouse event; U28 reopened without retained settings/tabs/session. All other profiles and all I50 runs passed.
- I44 observes a stable native hit with the pointer in place before one click; no click retry, forced inlay disable or direct action replacement. U28 separates native settings/tab publication from close via existing event-queue barriers and records individual live/reopened retention and read-only workspace evidence. No product persistence rewrite; exact cause of U28 is still unproven.
- F07/F08: real test/benchmark chooser, native list selection and Apply, exact pattern/package/count/timeout checks, duplicate count/timeout validation; project race selector draft/reset. Guard every scanned file (including those without matching declarations) and actual file type/trust before chooser publication.
- F09/F10/F13/T07: native UsageView include/exclude and original offsets, runtime caret cancellation of actual declaration action; verify ordinary text and custom plain-text `.go` association, restore association. Recheck type/trust on navigation and type on test source/locator.
- F14–F16: existing I39 now physically selects module/version and confirms dialogs; initial action dispatch remains programmatic. U12: eight actual gopls hint controls with physical toggle, draft/reset and no persistent leak. No new cases/workflows.
- Outstanding: F01 persistent scoped gutter state, executor shortcuts, creation during gopls initialization; F08 full race execution and flag/layout acceptance; F09/F10 grouping/rerun; F11/F12 complete native Quick Documentation/Parameter Info active parameter checks; F14–F16 remaining physical entry points/dependency navigation; T07 full cross-language/runtime isolation; U12 native Code Vision, formatting and Actions on Save. Exact SDK compilation/runtime and targeted Dark 100%/Light 150% CI pending; no claim of R29 or Final.4 closure. Final.5 and Final.6 remain subsequent obligations.

### R29.Final.4.1 — acceptance companion compile correction (CI_PENDING, OPEN)

- Final.4 `92d25c4626061aecdf1511179cbb0ead2b4b1c68`: Build and both host lanes PASS (50143828503), Native 7/7 PASS (50143848448). Dark 100% (50143855553) and Light 150% (50143863947) both failed at `:go-tools:compileAcceptanceChecksKotlin` in `GoAcceptanceStartup.kt:4229` (`Unresolved reference 'configuration'`); all 196 GUI cases NOT_RUN.
- Restore the accidentally dropped local `settings` binding in `runCapabilityBoundary`. The existing generic EDT helper returns the fixture's `RunnerAndConfigurationSettings`, used for inspection and cleanup. No production changes, acceptance assertion changes or additional cases. Rerun both targeted GUI profiles; exact companion compilation and runtime still pending. Final.4 remains OPEN.

### R29.Final.4.5 (candidate)

- Native Run from Context uses the verified gutter snapshot and existing Go execution configuration intent. Persist bounded, scoped historical test outcomes in workspace state, keyed by saved source fingerprint.
- Revalidate module action trust; extend existing native lifecycle, run, module, language isolation and registered Settings acceptance. Includes Final.4.4; exact SDK and GUI pending. Not a release or closure claim.

- R29.Final.4.6 (CI_PENDING): replace the module/workspace graph console output with a GoLand-inspired native editor diagram, pinned BSD JGraphX renderer, versioned requirement edges, native toolbar, search, navigation, direct-only filter and cancellable refresh. Extend I39 and product graph checks; exact SDK/GUI acceptance pending.

- R29.Final.4.7 (CI pending) corrects the diagram origin, centering and contrast, includes the graph parser in both host checks, and fixes the graph test inputs. I39 checks painted nodes and an edge. I37 validates the startup trace and U03 navigates through Inlay Hints.

- R29.Final.4.8 (CI pending) sizes module diagram nodes and rank gaps from the label font. Large graphs open near a main module. Find Next restores readable zoom from an overview. I39 checks label height, Zoom Out, Fit Content and search on both manifests.

- R29.Final.4.9 (CI pending) preserves the diagram origin during zoom, Actual Size and Find Next. I39 records zoomed and selected graph states before closing the editor.

- R29.Final.4.10 (CI pending) lets native test navigation use the remaining 1.5 s discovery budget when gopls reloads a package. Adds budget checks and I44 source discovery timing and counts.

- R29.Final.5 (CI pending) clears outdated gutter results after a completed test with no usable source, widens Run target and output selectors, and corrects I58 file-type writes. Reports now reject IDE errors explicitly attributed to Go Tools or the CI companion.

- R29.Final.5.1 (CI pending) coordinates the test-only case boundary with the existing OpenIDE Pro decline action. Unrelated or still-visible dialogs continue to fail acceptance.
