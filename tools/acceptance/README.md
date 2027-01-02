# Go Tools automated acceptance

For [dev.109](../../docs/SMOKE_TEST.md#dev109-b10) use `integration` for 80 Integration scenarios or `dark` for all 126 scenarios on Dark 1.0. Use the corresponding `integration-wait` or `dark-wait` to collect the result without a new dispatch. Both require the matching Build and a single partial job. Keep the final six-profile evidence separate.

The [B9 matrix](../../docs/B9_MATRIX.md) uses short scenario references. Run `python3 -B -m unittest discover -s tools/acceptance` from the repository root to check original R28 links, Native aliases and current registry coverage. A reference alone cannot establish a product result.

Use the [current procedure](../../docs/SMOKE_TEST.md) for GitHub Actions and [status](../../docs/STATUS.md) for results. The [work plan](../../docs/PLAN.md) lists proposed changes to validation. Use the [three inputs from Build](../../docs/SMOKE_TEST.md#b23-one-build-zip) for every GUI and platform dispatch.

## Evidence and ownership

| Layer | What to inspect |
|---|---|
| Build and Host | Automatic on push and PR. Build compiles the test companion against the pinned OpenIDE SDK before upload. Independent Linux and Windows toolchain, filesystem, environment and process checks. |
| Native | Manual `goNativeChecks` on the exact SDK and test framework. Check JUnit, fixture identity, exit status and [native validator](native_ci.py). |
| GUI | Manual, isolated Linux Xvfb/Openbox. Fresh config, system, home, project, plugins and logs. The separate acceptance plugin uses friend paths. Keep test hooks and engineering actions out of Go Tools. |
| Registry | [cases.json](cases.json) defines executable cases. At dev.63 each of six profiles has 80 Integration including I51/I52 and 46 UI. There are 10 Native cases, 136 unique cases and 766 executions. |
| Reconciliation | [run_ide.py](run_ide.py) collects observations, [report.py](report.py) checks evidence, [matrix.py](matrix.py) compares profiles and [final_r28.py](final_r28.py) reconciles Build, Native, GUI and the platform check on the selected revision. |
| Original scope | The [R28 plan](../../docs/R28_ACCEPTANCE_PLAN.md) is hash-pinned by [r28_coverage.py](r28_coverage.py) and [r28_plan.json](r28_plan.json). Keep its bytes unchanged. Document revised behavior in [requirements](../../docs/REQUIREMENTS.md). |

Keep `go-candidate.json` at the root of every GUI report and under each Linux cold-start case. The launcher records the hash before extraction. Seed, tabs and empty share one installation per case. For offline matrix validation supply `--candidate` with the manifest from `plugin-build-reports`. Host and Native are source checks.

Use `profile=partial` for a suite, scale and theme. Case IDs identify observations inside that suite. Only `profile=matrix` provides final GUI evidence. Missing, duplicated, stale or failed results, invalid screenshots, inconsistent traces, skipped required work or infrastructure errors block final acceptance. Conditional [lint branches](../../docs/SMOKE_TEST.md#golangci-lint-l3) need separate reporting.

Current CI fixtures use Go 1.27.5, secondary Go 1.26.0, gopls v0.25.0 and Delve 1.27.2. Preserve the actual versions in reports. Only the disposable OpenIDE IC-263.7307.200.5 agreement is authorized. Never modify personal profiles. Keep secrets, dumps, binary traces, raw profiles and environment values out of reports.

## B8 execution and debugging

Use the [B8 checks](../../docs/SMOKE_TEST.md#b8-execution-and-debugging). Keep I31 file traces, I44 gutter phases, the I50 confirmation and cancellation screenshots with its single exit, I62 named-file stop and I70 CLI comparison. U25 accepts selected test files and rejects a mixed source and test selection. The single-module cold sequence checks local RunManager state across JVMs. Keep debugger payloads private.

## B7 refactoring and generation

For I20 failures retain the hierarchy-controls or b7-failure JSON and screenshot. The B7 snapshot distinguishes the editor texts, caller save state and disk match at capture time. Use [the B7 procedure](../../docs/SMOKE_TEST.md#b7-refactoring-and-generation). [Shared inputs](refactoring_fixtures.py) extend the disposable navigation module. Host uses CLI byte offsets and I20 uses UTF-16. Check the run ID, selection and negative control, the actual route, the two edited buffers and the preview hash. Keep missing menu observations, command-only replies and failed lookups separate from successful edits. Compare Host reports independently of the GUI verdict. The product never starts the Host CLI probes.

## B6.4 project context

Keep execution-traces/I19-editor-inlay-lifecycle-b64.json with all, scheme, restored, control and cleared PNGs. The expected positions derive from independent markers in editor_fixtures.py. Inspect the label text in the protocol record and the visible positions in the captures. Check the original parameter and signature reports too.

Keep execution-traces/I20-editor-relation-navigation-b64.json with base, tag, os, arch, cgo and return PNGs. The six cases use the isolated navigation project. The IDE closes each target before the next change and restores the original project draft. The launcher verifies every source byte after shutdown. Preserve existing B6.1 and B6.2 reports. Keep raw environment values and absolute SDK paths out of these records.

## B6.3 editing and templates

Keep the original I11 evidence plus execution-traces/I11-editor-completion-b63.json. The validator binds comments, block, raw, scratch, scope, postfix and inserted PNGs to that run. It checks exact expansion texts, scratch isolation, the ordinary completion control in both states, postfix labels and the inserted expression. Inspect the scope screenshot for both [visual indicators](../../docs/SMOKE_TEST.md#b63-editing-and-templates). The symbol and viewport checks alone cannot establish their visibility.

The disposable editor uses r28_completion.go and restores it at the existing fixture boundary. Only the project option is temporarily changed. Retain failure evidence before investigating template context, settings reconciliation or native insertion.

## B6.2 native hierarchies

[I20](../../docs/SMOKE_TEST.md#b62-native-hierarchies) reuses navigation-probe. Retain execution-traces/I20-editor-relation-navigation-b62.json and the callers, callees, expanded, subtypes, supertypes and revised screenshots. Each digest belongs to the same run. Keep the existing B6.1 trace and screenshots as well.

The validator derives UTF-16 offsets from the fixture. B62Branch and B62Target have equal lengths so the edit preserves the call-site offset and all declarations. Check the new target even when the offset stays fixed. Reject missing responses, wrong edges, unchanged revisions, replaced screenshots and failed restoration. The launcher checks fixture bytes on disk after the IDE exits.

## B6.1 native navigation

[Navigation inputs](navigation_fixtures.py) are created for Integration and all-suite runs beside the shared module. Only navigation-probe is added to the disposable trusted project paths. The dependency remains outside the project. The launcher compares all registered input files byte for byte after IDE completion.

Keep the existing I20 report and `execution-traces/I20-editor-relation-navigation-b61.json`. The validator recomputes the ordered source and destination offsets in UTF-16 and checks the eight screenshot digests. A failure can leave a progress trace and desktop screenshot for diagnosis. Neither substitutes for complete [I20 observations](../../docs/SMOKE_TEST.md#b61-native-navigation).

## B5.4 lint controls

Host requires the policy checks even without a tool. For a live run, preserve the B5.4 controls record with the catalog size, govet choice, CPU limit, file precedence and fmt flags. A missing live comparison or a controls skip cannot satisfy provisioned CI.

For [U45](../../docs/SMOKE_TEST.md#b54-lint-controls), retain the selection and workspace screenshots with their trace digests. The two profiles must report the same catalog size. The defaults must match the two expected flags and filePriority must be true. A missing executable has no selection evidence. Keep the independent U46 result for the confirmed edit cycle.

## B5.3 editor diagnostics

Review [U42–U44](../../docs/SMOKE_TEST.md#b53-editor-diagnostics) under `gopls-problems-quick-fix-cancel-and-undo`. All three traces must agree on the rule, default and family. In `execution-traces/U44-gopls-settings-options.json` inspect `diagnostic` for the editor offset, action, exact document snapshots and Problems counts. The counts for `assign` must be 1 before, 1 after Escape, 0 after applying and 1 after Undo. A cleared view loses the control warning and fails the IDE case.

Keep the five `screenshots/U44-gopls-settings-<label>-observed.png` files with labels `rule`, `problem`, `fix`, `applied` and `undo`. The report verifies each SHA-256 against its trace. Check the actual images for focus, selection and clipping. The separate profile without Problems runs only its existing lint checks.

## B5.2 live lint

Linux UI and all-suite jobs use --lint-ci on the runner and report validator. The Host jobs and Linux UI jobs acquire the latest stable upstream golangci-lint in a private runner directory. The installer publishes GO_LINT_RELEASE, GO_CHECK_GOLANGCI_LINT and the executable directory for that job. Ordinary local checks still accept unavailable and unsupported outcomes.

The second IDE launch uses another profile and the same Build ZIP. Only that profile disables com.intellij.problemsView. Its U01, U45 and U46 evidence is under without-problems. The validator rereads both sets of raw evidence and compares the actual release, output options, run IDs, host, theme, scale and candidate. The Linux matrix rejects missing or reused second runs. See [B5.2](../../docs/SMOKE_TEST.md#b52-live-lint) for the required results.

## B5.1 native save

The regular Integration and all-suite runner needs Git on PATH. It creates save-probe beside the original project, stages only the five offline fixture files and adds that path to disposable trust. UI-only and cold-start launches do not need this repository. See [I13](../../docs/SMOKE_TEST.md#b51-native-save).

Keep I13-editor-imports-editor.json and the existing screenshots. When Save All Undo requires confirmation, retain execution-traces/I13-editor-imports-undo-confirmation-click.json alongside the saveUndo observation in the save trace. The companion writes I13-editor-imports-save.json after restoring settings and closing the extra project. The runner independently verifies the five final files, original index, unborn branch and empty remote list before writing I13-editor-imports-repository.json. Both records must match the run ID. Keep logs/idea.log for the unchanged native format outcome. The validator checks the handler and the next workflow check between the run-specific commitFormat markers. A partial -save-progress.json is diagnostic only. The live runner prints a known commit stage from a matching failed run without echoing source text or exceptions. Do not upload the Git directory or IDE settings.

## B4.4 chart keyboard navigation

[I76 and I78](../../docs/SMOKE_TEST.md#b44-chart-keyboard-navigation) send keys to the focused chart and verify that Tab moves focus. Keep the flame selection screenshot and source evidence. I78 additionally requires the lane, empty filter and range captures with matching digests. Check the range length against its endpoints. The chart captures wait for unobstructed hit targets without changing notification settings. I77 continues to check actual recordings.

## B4.3 compact settings

Keep the [selected entries and compact tabs](../../docs/SMOKE_TEST.md#b43-compact-settings) with the primary geometry captures. The supplemental U02 and U03 PNGs cannot replace missing layout pairs. U02 records the fixture key and masking decision without paths or environment values. U23 checks the selected text. U42 records the disabled and loaded group states and compact summary checks. U43 compares the accessible description with the resolved rule. Inspect the original advisories after schema loading.

## B4.2 wizard validation

[U11](../../docs/SMOKE_TEST.md#b42-wizard-validation) requires eight rejected plans, eight matching geometry records and sixteen captures. Each geometry file must match the run ID, case and layout in the project trace. Check the actual focus owner, selected line, accessible description, visible rectangle, last text line and Git hit target before sending the correction. The corrected capture follows removal of stale feedback and re-enabling Create. Compare files and registrations around both steps and again after cancellation.

## B4.1 wizard geometry

Keep the five [U09 main page captures](../../docs/SMOKE_TEST.md#b41-wizard-sdk-controls) and Advanced output together. Each main geometry file records the run ID, dialog size, named control rectangles, visible rectangles, natural dimensions, hit tests and the final policy line. Only the location length and explicit SDK state are recorded for the draft paths. The validator checks the original viewport and compact sizes against the requested scale. Advanced reachability alone cannot satisfy U09.

## B3.5 paths and manifests

Keep U33 h13.json, creation click traces, the path chooser and both cancellation images. Its temporary descriptors exercise the local storage key without reopening or moving the active project. I39 requires module-actions.json, stop-download.json and physical navigation traces for the workspace and selected version. Only the stopped process receives the isolated loopback proxy. Preserve the other Go environment settings. Follow the [evidence table](../../docs/SMOKE_TEST.md#b35-paths-and-manifests) for the two Host logs and partial suites.

## B3.4 isolation evidence

For I29 and I54 keep any *-graph-failure.json alongside the phase traces. Compare the disk and VFS sizes and package revisions after the vendor move or go.work rewrite. A graph failure trace cannot replace a completed observation.

Integration jobs attempt Go 1.26.12 first. The exact stage of native_ci.py verifies the executable at its own GOROOT with local toolchain policy before exporting GO_ACCEPTANCE_EXACT_HOME. The regular secondary and primary installations follow. The IDE fixture stays offline. No SDK acquisition occurs in the plugin.

For [I24 and I29](../../docs/SMOKE_TEST.md#b34-module-and-sdk-isolation), keep the run ID and all `*-b34*.json` files together. The validator compares each aggregate row to its individual observation and cross-checks the ten I29 console traces. An absent exact SDK produces NOT_RUN for I24 after the existing diagnostic check. A substituted SDK fails. Keep the original 1.26.0 evidence separate.

## B1.1 Linux observations

The [targeted run](../../docs/SMOKE_TEST.md#b11-rapid-trust-changes) uses a disposable copy of `trust_gate.py` outside project roots. A JVM file lock holds the first successful linker return or the first gopls serve invocation. Only the companion releases the lock. The helper forwards tool queries and uses the configured gopls executable. No separate language server is added. The PID identifies the held launcher, not the IDE or an attached program.

Preserve the original case records. The Linux report additionally requires the matching B1.1 traces through `trust_fixtures.py`. A pass from an earlier runner cannot certify these phases. Other desktop lanes retain their existing checks.

## R28-G lessons

The owner selected one Linux amd64 GUI matrix and independent Linux/Windows Host jobs. Additional desktop runs are for specific investigations. Do not infer Windows or macOS GUI results from Host checks.

Read the active-case record, raw trace, IDE log, screenshot and thread dump before assigning a failure to production. Distinguish infrastructure (IDE never reached), harness/precondition (gesture not delivered or wrong object), native platform semantics, and actual product defect (correct action delivered under valid preconditions but contract failed). A green rerun alone does not establish a fix. Use the same exact baseline and a minimal fixture, retain failed evidence, add a focused regression if possible. Do not blanket-retry interactions, extend test deadlines to hide races, disable working features, synthesize success, or modify production to satisfy a brittle harness. If evidence is insufficient, instrument the disputed boundary rather than guess. The following signatures are worth checking first:

| Symptom / observed case | Diagnostic / durable correction |
|---|---|
| U19: tree selection changed but Apply touched the original Run Configuration | Native editor replacement is asynchronous. Wait for old editor detachment, new component identity and actual selected model; verify original unchanged and copied bindings saved. Not a fixed-duration sleep. |
| I25: Build click opens the adjacent run selector | Toolbar position moves when Current File becomes the chosen configuration. Require real selection text, stable hit target before and after pointer motion, and actual event delivery; prove one process and exit code. |
| U15: SDK row never selected, or press/release differ | Record active window, loading overlay, exact row hit and screen/local event coordinates, list origin and all viewport offsets. Reveal the exact row through every ancestor viewport, not only ensureIndexIsVisible on the list. Keep one physical click for each genuine selection; for selection retention assert the selected model and disabled Remove directly rather than clicking again. Press/release mismatch on the redundant click in G.13 was observed; its cause was not proven. |
| U10: workspace replace times out with modal preview still open | Check actual active native dialog and unobstructed stable button after pointer motion, record press, release and ActionEvent. Prove resulting manifest/resolver state separately. Never bypass confirmation via a programmatic action. |
| Modal opener records press=1, release=0, action=1 | A synchronous button delegate may open a nested modal loop before a later component MouseListener gets release. Use scoped AWT pre-dispatch observation of the exact target and independent ActionEvent, then verify the actual dialog transition. Never infer or synthesize the missing event. |
| I17: correct Ctrl-hover event but no underline or popup | Observe real symbol offset, modifier, focus, inlays and viewport changes. Code Vision can insert rows after a correct pointer move (44px observed). Wait for the expected actual decorations before hovering; check the target remains stable. Capture screenshot while the fixture and modifier are still active, before cleanup; observe underline and popup separately. |
| I12: format Undo works, standalone Redo unavailable | Native async formatter uses undo-transparent writes; a previous user edit and formatting may form one history operation. Accept exact Redo with or without formatting, not only one platform implementation. Require full restoration of user text, ordinary typing Undo/Redo, correct formatting and repeat format. Do not rewrite UndoManager or claim data loss based solely on formatting differences. |
| G.12: FileNotFoundError for progress.json during U02 although artifact contains it | Producer must publish complete JSON via same-directory ATOMIC_MOVE; consumer reads directly and catches only missing snapshot, without extending idle budget. Invalid/unreadable/foreign/backwards markers remain errors. No is_file-then-read check. Keep completed case results and capture active-case evidence before stopping a stalled lane. |
| SDK/APT download failure before IDE, Windows setup-go EEXIST | This is infrastructure / CI setup, not an IDE case failure. Cache immutable verified SDK archives and exact tool fixtures by host/arch/version/digest, not theme/DPI/commit. Extract fresh IDE each run, save validated dependencies before tests, retain signed APT checks and install from the cached packages. Windows tool-cache is owned by setup-go: never restore a competing cache there. Warm the cache before dispatching parallel profiles; do not cache product outputs, IDE state or test results. |

- For U10 read the removal preview in one Swing dispatch. A second dispatch tied to the previous modal state can wait for the dialog it must confirm. Confirm the input and resulting workspace state independently.
- For I51/I52 preserve the seed, restored-tab and empty-editor JVM observations. Check the JPS model, persisted files, client identity and cleanup. Diagnose a missed transition before changing a timeout.
- On IC-263.7307.200.5 the native-only `goNativeSdkLogScope` in GoNativeAuditTest handles the missing `group.Console.TableResult.ColumnsList.Popup.text` key from `messages.DataGridBundle` only with `com.intellij.database.run.ui.columns.ColumnsListCustomizableGroupProvider.registerGroups` on the stack. Keep it visible in test diagnostics. Restore the framework processor after the fixture. Do not broaden this exception.
- For a failed job retain the original archive and logs. An infrastructure rerun should use the same revision. Missing or cancelled jobs stay visible. Check state and focus before adjusting a fixture. Do not change production to accommodate an undelivered gesture.

## Validation commands

See [SMOKE_TEST](../../docs/SMOKE_TEST.md) for `gh workflow run`, download and final validation. `profile=partial` allows selected suite, scale and theme combinations; `profile=matrix` runs all 6. The existing runner remains the source of truth for actual arguments and case registry. Run the Python validator tests from the repository root.

```sh
python3 -B -m unittest discover -s tools/acceptance -p 'test_*.py' -v
```

Passing Python tests does not establish exact SDK compilation or actual GUI behavior. On a failure inspect the raw report/log before rerunning; preserve screenshots and trace evidence. For an infrastructure retry prefer the same failed-job run. New product changes need focused regression tests only, and one final full matrix on the candidate. The owner need not manually repeat automated cases.
