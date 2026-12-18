> Historical snapshot through R29.Final.5.1. See [current status](../STATUS.md) and [current plan](../R29_CORRECTION_PLAN.md).

# Current status — Go Tools

Updated 2026-12-18. Active work: [R29 final corrective plan](../R29_CORRECTION_PLAN.md), R29.1a acceptance reported PASS by owner; R29.1b Build/Native/Integration passed at `a705054`, UI regressions found; R29.1b.1 UI 113/114 at `644e287`; R29.1b.2 Dark 100% all 98/98, Light 200% UI 37/38; R29.1b.3 Light 200% UI 38/38 at `ff74efa`; R29.1c `99655ac`: Build/host PASS, GUI 211/212, Native compile error; R29.1c.1 PASS; R29.2b.3 accepted at `418d7be`, R29.2c.2 reported green by owner; R29.2d reported green by owner; R29.2e Module Parity candidate CI_PENDING. Historical candidate notes and superseded instructions: [history](README.md).

## R28 baseline

| Item | Result / evidence |
|---|---|
| Revision | `52bc406b8df68635f312b8c6c803fdd0cfeea8a1` (H17.2) |
| Target | OpenIDE IC-263.7307.200.5, Java 25, Go Tools 0.2.0-dev.36.2.4 |
| Graphical acceptance | PASS, 6/6 Linux amd64 profiles, 588/588 (360 Integration + 228 UI) |
| Dark 100% primary report | PASS, 98/98; 550 screenshots available in supplied archive |
| Build and host checks | Green Build reported by owner; independent fresh Build/host artifacts not supplied for this checkpoint |
| Native | Seven registered native cases; final same-SHA report not supplied here. H16 previously passed 7/7 at `c63e006`. Do not transfer that evidence to H17.2 |
| Full executable gate | 105 unique scenarios / 595 expected executions; only 588 GUI executions independently confirmed for final SHA in supplied artifacts |
| Original R28 plan | 92 rows: 89 PARTIAL, 3 COMPLETE_DESIGN, 0 NOT_COVERED; original PASS 0, releaseAccepted false |
| Release | Not approved; R28 graphical campaign complete, no further acceptance-infrastructure cycle planned |

Evidence: `go-matrix-report.zip` → `matrix-summary.json`; `go-integration-report-all-scale-1.0-dark.zip` → `summary.json`, case/trace/screenshot artifacts and `gradle.log`. Both declare the revision above. The matrix summary reports zero failed/NOT_RUN outcomes and no infrastructure errors. Historical H17/H17.1 200% reports identify the corrected failures below. Raw fresh reports for the other five profiles and the final all-workflow reconciled report were not supplied. These are evidence limits, not known failures.

| Scale | Dark | Light |
|---|---:|---:|
| 100% | 98/98 | 98/98 |
| 150% | 98/98 | 98/98 |
| 200% | 98/98 | 98/98 |

H17 at `49b7be3` found U15 (SDK pointer target moved between press/release at 200%, both themes) and U36 (Details inaccessible in Light 200%). H17.1 replaced unconditional deferred focus scrolling with traversal-only targeted reveal; both U15 profiles passed, Light U36 remained red. H17.2 prevents non-focused `GoComment`/`GoAdvancedJson` caret-driven scrolling. The final matrix passes both scenarios; no special DPI path or relaxed click assertions. Acceptance is manual since H17.1, with partial/full profiles.

## Current functional scope and limits

- Go-only project/model, registered SDKs, workspace/vendor/local replace/module resolution, native library projection, editor/LSP features, lifecycle, native execution and nested test results are implemented and covered by the executable R28 scenarios to the extent recorded in the existing case registry.
- Remaining product gaps and UI issues are explicitly listed in R29. Full GoLand parity, all original R28 requirements, real Windows GUI and macOS support are not implied by the Linux matrix. Linux/Windows host checks are a separate lane.
- Known four production compiler warnings are pinned API exceptions, not suppressed or silently accepted on other platform builds. R29.1a removes production engineering probes, obsolete API and instrumentation, renames settings without migration and addresses the ten companion warning sites; acceptance reported green by owner (raw report not supplied). R29.1b introduces native Before Launch execution and targeted UI improvements; remaining runtime/visual obligations stay open in the R29.1b checkpoint.
- GUI Delve/XDebugger/xdbg, golangci-lint, coverage/profiling/trace and Remote Tools are later work, not R29 defects. Optional Delve discovery/configuration remains. Remote Tools is independent and experimental.
- Backward compatibility is not required until explicitly reinstated by the owner; do not retain legacy formats/IDs/keys solely for compatibility. Exact target SDK, supported environments, trust, and accepted functional contracts still apply.

## Next

1. R29.1c.1 `29cb897` Build/host PASS, Native 7/7 and Light 100% UI 38/38. Together with `99655ac` unchanged production and its other passing profiles: 219/219 across two revisions. W07/W08/W10/W11/T11 absent; I24 recovery PASS. W12/T07/U12 and remaining UI audit items have evidence limits recorded in R29.
2. R29.2a.1 `3ee7865` passed Build/host, Native 7/7, Integration 60/60 and Dark 100% UI 38/38. R29.2b.1 `b9875f8`: Build/host PASS, Native 7/7, Integration 60/60, Dark 100% UI 38/38; real gutter and Test Runner action checks remain open. R29.2b.2 removes redundant test source CodeLens queries (accepted in `418d7be`); R29.2b.3 supersedes W12 BLOCKED_PLATFORM-only policy: bounded watcher and LSP scope, external exact-path probes; PASS `418d7be`. F07/F08 and multi-package runner candidate CI_PENDING; E/F remain open; see R29 plan.

No new acceptance framework, speculative API substitutions or unapproved release. Follow [R29](../R29_CORRECTION_PLAN.md) for item IDs, priorities and completion criteria.

### R29.2c — candidate, CI_PENDING

`418d7be`: Build/host, Native 7/7, Integration 60/60 and Dark 100% UI 38/38 passed. W12 absent and I44 W09 absent; residual metadata messages in deliberate degraded fixtures. Execution DX candidate adds test/benchmark chooser, count/timeout, project race selection, package-keyed test source locations and exact multi-package rerun through one native process lifecycle. Local policy checks and real Go CLI selection check passed; target compilation and I44 action execution pending. Chooser interaction, main/benchmark gutter dispatch and physical toolbar clicks are not independently verified. F09–F17 remain open; final matrix not run.

### R29.2c.1 — gutter readiness candidate

`aae84e7`: Build/host PASS, Native 7/7, Integration 59/60, Dark 100% UI 38/38. I44 locator and selected subtest completed; timeout on published TestAcceptance gutter action, multi-package action not reached. Candidate separates RPC failure from empty results, bounded retry, graph publication invalidation, canonical file identity and pre-cleanup failure evidence. CI_PENDING; root cause of this particular timeout unconfirmed. W12=0, W09=26, no SEVERE in the primary log.

### R29.2c.2 — CodeLens envelope correction

`ad16b9e`: Build/host PASS, Native 7/7, Integration 58/60, UI 38/38. I44 raw evidence proves the valid gopls CodeLens carries an additional source-metadata argument; shared decoder now accepts that current protocol envelope and rejects malformed alternatives. I04 initialized gopls successfully but failed the open-dialog guard during initial scanning; wait for native startup/smart mode and non-modal dispatch, without weakening the guard. Root cause of the exact transient dialog is unconfirmed. GoExecutionDxChecks PASS locally; target CI_PENDING. W09=25 lines, W12=0, no SEVERE in primary log. Multi-package rerun still not reached in IDE acceptance.


### R29.2d — Editor Parity candidate

R29.2c.2 green reported by owner (fresh SHA/raw artifacts not supplied). Use platform-native LSP Find/Show Usages, Quick Documentation and Parameter Info, not another frontend. I17/I19/I58 now observe native UI, exact same-line ranges and plain-text editor isolation; grouping/filter toggles, physical clicks and other language plugins still not independently tested. Explicit Go navigation now cancels queued/in-flight requests and rejects stale chooser/document results. Pure GoHoverChecks PASS locally; pinned SDK/Java 25 and runtime CI_PENDING. Native LSP inlay provider hides its own settings by design: Go gopls categories remain in Go Settings; native Code Vision and formatting actions remain platform-owned. Next F14–F17 and final matrix.

### R29.2e — Module Parity candidate

R29.2d reported green by owner (no new SHA/raw artifacts supplied). F14 explicit module/workspace actions use the configured Go CLI and existing one-shot native execution; F15 selects versions returned by Go for a current non-replaced, non-vendored dependency, then explicitly executes exact `go get`; F16 resolves dependency observation navigation to actual paths; F17 exposes textual `go mod graph`, visual graph deferred P3. Current-snapshot, exact manifest/workspace and trust guards; no automatic mutations, new watchers or proxy clients. I39 extended on disposable local proxy; pure policy and local Go 1.23.2 CLI commands PASS, target SDK/IDE acceptance CI_PENDING. Next R29.Final: close evidence limits, audit current UI/code, update documentation and final same-SHA matrix. No release approval implied.


### R29.Final — F01 reopened / blocking

2e applied; CI running per owner, no result/SHA yet. Owner screenshot shows no main Run icon beside `func main()`; test/benchmark appearance not established. Source audit confirms direct generic Execute renderer without native Run popup and strict main symbol detail matching (causality not proven). F01 P1 reopened: actual native Run markers, applicable native menu, test state, real physical action and representative success screenshots. See current R29.Final plan. Other open evidence and final matrix remain; no release approval. R29.2c.2/2d green reported by owner, not a proof of visual gutter parity.

### R29.Final.1 — candidate (CI_PENDING)

- Received `b33d447`: Build run 50099938857 rejected a fifth Kotlin warning (`GoModuleActions.kt`, deprecated `FileEditorManager.openFile`); Gradle product/packaging tasks completed, Ubuntu/Windows host checks PASS. Native 50099940824 7/7; GUI 50099951842 Dark 100% Integration 60/60 + UI 38/38, including I39/I44/I50. No same-SHA final matrix. Replace the deprecated navigation call with existing `OpenFileDescriptor.navigate(true)`; do not extend the warning allowlist.
- F01 remains OPEN. Comparable JetBrains upstream `idea/263.7307.200` uses native `GutterIconRenderer` popup groups; `EditorGutterComponentImpl` dispatches a left click to a native `ActionPopupMenu` when click action is null and popup group non-null. Go has TextMate source, not a Go PSI parser; use this editor contract, the existing gopls declaration/CodeLens snapshot and existing RunManager/ProgramRunnerUtil/SM runner. Mark the renderer dumb-aware, use standard Run/TestState icons, guard the current source/session/graph and use only the applicable Run action. Reuse selected exact matching configuration or sole match, otherwise create a native temporary one. No fabricated Debug/Coverage or independent runner. Exact OpenIDE linkage and UX remain pending.
- Pinned gopls v0.25.0 `funcSymbol` uses `types.ExprString` for the function detail; ordinary `func()` is consistent with the existing check. Retain the strict main/package/file membership and signature gates; absence on the owner's screenshot is not yet a proven root cause. I50 captures actual symbol response, graph membership and editor state before cleanup on a main failure. No new timed retries or requests in the product.
- Test icon state uses actual terminal events of GoNativeExecution and already captured optional source anchors; bounded 4096-entry project-session cache keyed by package/directory/workspace, file URL and declaration. Changed source invalidates the entry; skip is neutral, failure dominates pass within one run; cancellation/infrastructure failure do not publish. Refresh only affected current editor snapshots without LSP RPC. Native SM persistent history remains unchanged; its URL does not encode workspace/file identity. Persistent scoped gutter history and standard executor shortcuts are not established in this candidate; do not claim full native PSI producer parity.
- Existing I44 now physically clicks test and benchmark gutter and native popup, checks real exit and exact test events, fresh/green/red states, reuse of localId, benchmark output marker and a non-runnable function. Preserve existing locator, selected subtest and multi-package checks. I50 physically runs root `main` and checks fixture marker/native configuration and filter. Success screenshot prefixes `I44-test-*`, `I44-benchmark-*`, `I50-main-*`; failure evidence `I50-main-gutter-failure.json` and `I50-main-before-cleanup.png`. Case IDs/workflows/validators unchanged. These are assertions added, not passed runtime tests. Need exact SDK Build/host, Native and Dark 100% all; final UI review, other F obligations, scoped history decision and single full six-profile matrix remain open.

### R29.Final.3 — candidate (CI_PENDING)

- Raw Final.2 `7683368`: Build/host PASS, Native 7/7, Integration 59/60, Dark 100% UI 38/38. I50 physical main gutter passed. I44 failed before the fresh-test click at marker readiness; gopls reported `no package metadata for file` for `r28_result_tree_test.go`. Fixture creation overlapped initial workspace loading; gopls 0.25.0 registers workspace watches after that load. Exact notification delivery was not captured, so the startup race is a hypothesis, not a proven product diagnosis.
- Move the existing physical `TestAcceptance` gutter execution before external fixture creation. Keep all process, native menu, test tree, fresh-file, icon and configuration assertions. Add pre-cleanup per-marker readiness screenshots and read-only LSP/graph/geometry evidence; no retry, synthetic file event, restart, new case or timeout change. No production change. Live addition in an established session is the I44 target; file creation during startup remains unverified. F01 OPEN; exact SDK and targeted CI pending; do not start the full matrix yet.

### R29.Final.2 — candidate (CI_PENDING)

- Received `c32da087f3965823ffecf91d54be215570c65799`: Build/Ubuntu/Windows host PASS (run 50109819375), Native 7/7 (50111495382), Dark 100% Integration 58/60 + UI 38/38 (50111503935). I44 and I50 timed out on the native popup after finding a marker. I44 screenshots prove two actual native popup selections and completed test runs, plus neutral/green/red icons; I50 screenshot proves actual main marker, gopls detail `func()`, resolved main package. Benchmark and main execution through physical menu remain unaccepted. F01 stays OPEN.
- Final.2 changes only acceptance: await actual editor focus; reacquire gutter center after screenshot and pointer movement, verify native `getGutterRenderer(Point)` plus unobstructed Swing point, perform exactly one physical click and require enabled native menu item and subsequent actual process as before. On failure retain actual mouse event target, renderer, focus, menu items and pre-cleanup screenshot. Focus/geometry race is a hypothesis, not a proven product defect; no production changes, new workflows, retries of the click, or relaxed assertions. Pinned comparable upstream `EditorGutterComponentEx` exposes the hit-test API; exact companion build/GUI pending. Repeat Build/host, Native and Dark 100% all; no full matrix yet.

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

### R29.Final.4.3 — effective foreign file-type acceptance (CI_PENDING, OPEN)

- Final.4.2 `fac8eda9f5993adc68b329f1d43d38b5b4e2387a`: Build/host PASS (50151067473); Light 150% all 97/98 (50151091083), only I58 failed at the actual Go file-type guard before Enter on the custom `.go` fixture. I44, U02 and U28 PASS. Dark 100% and Native for this SHA are not in the supplied archive.
- Upstream `idea/263.7307.200` `TextMateFileType.isMyFileType` explicitly treats PlainText as eligible for TextMate substitution. The recorded association was registered and removed, but cannot establish a foreign actual file type for the known `.go` grammar.
- Keep ordinary Plain Text; associate the second `.go` fixture with the installed native JSON type, assert the registered and effective types independently, keep physical Enter and absence of Go decorations, remove the exact temporary association in cleanup. No production changes or assertion relaxation. Exact SDK compilation/runtime pending; T07 and remaining Final.4 obligations stay OPEN.


- R29.Final.4.3 `4d1d145621e42ebdcc5a0169db93c9043701920e`: Build/Ubuntu/Windows host PASS (50156513139); Dark 100% 98/98 (50156529428), Light 150% 98/98 (50156538689), no failed/NOT_RUN cases or infrastructure errors. I44/I50/I58/U02/U28 PASS in both profiles. No same-SHA Native run supplied. Final.4 correction series accepted in those profiles, not full Final closure.
- R29.Final.4.4 candidate (CI_PENDING, OPEN): extend I31 with native typed Count=2/Timeout=30s, actual Go build constraint proof for Race off/on on Linux x64 and effective GOFLAGS duplicate rejection before execution. I17/I19 use the actual active-keymap keyboard shortcuts and verify native rendered documentation/signature; I19 checks active and inactive parameter styling. I58 records native grouped tree paths and physically clicks `UsageView.Rerun` after adding a third reference, checks new exact offset and restores fixture. No production changes, new cases/workflows, or acceptance relaxations. Exact SDK and GUI evidence pending. F01 remaining work, additional module/settings/language acceptance, comprehensive review and full matrix still open.

### R29.Final.4.5 — functional closure candidate (CI_PENDING, OPEN)

- Cumulative against Final.4.3 `4d1d145`; includes unaccepted Final.4.4. No intervening CI results were supplied. All added evidence is candidate evidence until the exact SDK and desktop lanes pass.
- F01: native Run from Context uses the platform configuration producer and the same current, source-verified gutter selection, not a second parser or RPC. Reuse shared configuration intent. I44 invokes the active RunClass shortcut and observes a real selected test. Persist bounded project-workspace last-result metadata keyed by package, directory, workspace, file URL and declaration name, with SHA-256 of saved declaration-file contents; no source text or unscoped SM history access. Source hashing is on existing workers, not EDT. Detached state round-trip and wrong-file/hash rejection are asserted. Actual disk persistence across project/IDE reopen is not yet demonstrated; the digest is of the declaration file, not all package/dependency inputs.
- Existing native lifecycle scenario creates a test after dispatching one explicit LSP restart, records the observed client phase and requires a marker after reconciliation, with cleanup. This is not a deterministic reproduction of the gopls initial workspace-load/watch registration race; exact lost-notification interval and production cause remain unproven.
- F14–F16: I39 opens Change Dependency Version through physical editor context menu, keeps native version chooser confirmation and checks real dependency declaration navigation, observed manifest and External Libraries selection. Observation callbacks are still directly invoked; exhaustive Project View/context menu entry acceptance remains open. Trust is revalidated before module action publication.
- T07: I58 also exercises normal JSON, effective custom JSON association and plain text; checks native Enter, LSP support rejection, disabled Go context actions and no Go run/Code Vision markers. Not exhaustive of every installed language.
- U12: existing registered Settings case also opens native Code Vision and Actions on Save pages, checks actual rendered labels and records screenshots. Automatic on-save formatting/import optimization and native settings toggles/application are not yet proven.
- F08/F09–F12: cumulative Final.4.4 tests unchanged in intent; grouping default and rerun are asserted, alternate native grouping toggles remain unverified. Targeted Dark 100%, Light 150% and Light 200% GUI plus Native and automated Build/host; final six-profile matrix and comprehensive review after closure. No new workflows, case IDs, watcher roots or periodic refresh. Exact SDK compilation/runtime and remaining physical acceptance are open.

### R29.Final.4.6 (CI_PENDING)

Increment on top of cumulative Final.4.5 (or apply cumulative 4.6 on 4d1d145). F17 visual module/workspace diagram replaces native console graph per owner request. Native editor tab, native action toolbar, version-preserving requirement graph; pinned BSD JGraphX. I39 now asserts graph editor/direct filter/fit; screenshot suffixes `GoModGraph-diagram`, `GoWorkGraph-diagram` and `-direct`. Source/CLI fixture checked; exact SDK compilation, package dependency verification, and real GUI not yet run. No claim of 1:1 GoLand visual parity or final R29 closure.

### R29.Final.4.7 (CI pending)

At `b6affc6`, Native passed 7/7. Build 50234810062 failed in both host compilations (missing graph source) and the plugin product check (escaped line separators). Dark 100% and Light 150%/200% each ran 98 cases with 97 passing, U03 timing out on the Go page and an additional I37 evidence error. I39 passed its model checks while all 12 module/workspace captures showed only the grid.

Final.4.7 corrects the host input list and product fixtures. It normalizes layout coordinates, centers the diagram after viewport layout and checks actual screen content. U03 selects the Code Vision category in Inlay Hints. I37 checks the startup marker and matches the phase against the creation trace. All three archived I37 samples validate locally. Repeat Build, Native and the same three GUI profiles on the new revision. Rendering, settings navigation and parity remain open pending inspection.

### R29.Final.4.8 (CI pending)

Final.4.7 `000ae5cd09be8e5388e2a6ebec18a9424a094755` passed Build and both host checks (50245135722), Native 7/7 (50245149842), Dark 100% (50245157522), Light 150% (50245164956) and Light 200% (50245173283). Each GUI run passed 98/98 with zero infrastructure errors. I37 and U03 passed. All 18 I39 images show nodes and edges. In the full graph, the height of the text measured by contrasting pixel rows fell from 13 to 9 to 4 as the UI scale increased. Light 200% fit the graph at 0.382x even with only four ranks.

Final.4.8 ties geometry to the drawn font, reduces rank spacing and keeps large graphs readable on open. I39 checks text, zoom, fit and search. Target SDK, graphical verification and the final six-profile run remain open.

### R29.Final.4.9 (I39 passed, I44 failed on Light 150%)

At `11578bdd1402461cf646be0db884911421da2c89`, Build and both host checks passed (50250086948), Native passed 7/7 (50250089881). Dark 100% (50250095180), Light 150% (50250099719) and Light 200% (50250104433) each passed 97/98 with no infrastructure errors. All nine module captures showed 1.0x scale and 13–14 text rows. I39 timed out on the module search after Zoom Out in all profiles. The workspace graph checks were never reached. The failure screenshot followed diagram disposal, so the exact selection and transform at timeout are unknown.

Final.4.9 computes the origin and scale together for every view change. I39 verifies the intermediate zoom and preserves transform, selection and screen evidence during search. Recheck both manifests in the three targeted profiles. Exact SDK and GUI verification pending.

At `b53282d7207fd108d8c02f2cd613b46c8f80e022`, Build and both host checks passed (50254453053), Native passed 7/7 (50254456200). Dark 100% (50254462243) and Light 200% (50254472261) passed 98/98 each. Light 150% (50254467325) passed 97/98. No infrastructure failures. I39 passed on both manifests in all three profiles. Find Next restored 1.0x and selected the expected dependency at v1.0.0 in the module and v1.2.0 in the workspace.

### R29.Final.4.10 (targeted scenarios passed, I58 logged IDE errors)

I44 reached the deliberate failing subtest but lacked the declaration of TestR28TreeFailure. The IDE logged a 350 ms GoRunnableSymbolsKt timeout during package reload at 08:20:41.276. The handler publishes a single pre-launch source map, so waiting for the SM tree cannot restore an omitted declaration. The old trace does not identify which file timed out.

Use the remaining shared 1.5 s discovery budget for each documentSymbol request. Keep the 64-file cap, session and source guards, ambiguity rejection and optional navigation. Check remaining time on the host and capture discovery duration and declaration counts in execution traces. Repeat the three targeted profiles before the final matrix. Exact SDK and GUI verification pending.

At `df7478aba9ac0d1d2074cf8ec9c7dbf28203ca6d` Build and both host jobs passed (50281097168), Native passed 7/7 (50281100694). Dark 100% (50281108290), Light 150% (50281114574) and Light 200% (50281119940) each reported 98/98. I44 found five declarations in each run. Source discovery for pass/fail took 4/202, 1/1 and 3/182 ms respectively. None of these samples crossed the old 350 ms limit. I39 passed on both manifests. The partial runs skipped the six-profile job.

### R29.Final.5 (Dark 100% I04 failed)

All three IDE logs contain two write-access failures attributed to the CI companion in I58. The original reporter accepted all cases. Replaying the revised reporter over these logs flags exactly those six events. The Light 150% JreHiDpiUtil startup diagnostic and Dark 100% status-bar VFS shutdown warning originate in platform frames. No suppression added. The four known compiler diagnostics remain. Missing gopls metadata appears during manifest and workspace transitions, not I44.

Reviewed the native Run popups (main, test, benchmark), gutter states, SM tree, workspace search, Project Structure Build, Actions on Save and test configuration samples in these profiles. U05 Light 150% truncated Directory despite free row space. Target and Output now reserve label and arrow width and fill a stacked row. A completed test also invalidates its old scoped icon when discovery cannot supply a new source. Only current declarations with a saved fingerprint can publish a replacement.

Pending target SDK and GUI checks. A detached state round-trip does not verify an IDE restart. Settings page coverage does not demonstrate automatic on-save editing. Other grouping modes, all Project View entry points and arbitrary third-party language associations remain outside the observed sample. The final six-profile run, visual review and documentation closeout are still open.

At `1a15be54328d89c55a10b3403256030894491680` Dark 100% reported 97/98, no missing cases and no infrastructure errors. I39/I44/I50/I58 and U04/U05 passed. There were no SEVERE records in the supplied idea.log. Other lanes were reported green by the owner. Only the Dark 100% archive was supplied.

### R29.Final.5.1 (CI pending)

I04 recorded one initialized gopls v0.25.0 client. The editor capture shows no offer. The subsequent desktop failure capture shows the delayed OpenIDE Pro promotion matching the dialog bounds recorded by the case guard. The bootstrap logged its decline before failure recovery completed. The two independent EDT observations raced.

The companion now waits only when one new modal has a candidate decline button. Success requires proof from the existing bootstrap on that exact button, closure of the same dialog, and a fresh empty dialog check. No change to Go Tools, gopls startup, consent controls or action selection. Target SDK and GUI checks pending.
