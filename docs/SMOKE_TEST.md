# Current smoke and acceptance procedure

[golangci-lint L1–L3](STATUS.md#golangci-lint-final) closed on dev.63 after [gopls G1–G3](STATUS.md#gopls-final), [Opt](STATUS.md#opt-final) and [Trace](STATUS.md#trace-final). Retain the following regression checks for the [pre-release audit](HANDOFF.md#go-tools-pre-release-audit).

## JetBrains Platform check

Before release, run [check_go_platform.py](../tools/ci/check_go_platform.py) on the actual inner Go Tools distribution. Keep the existing Build, Host and [full OpenIDE acceptance](#full-candidate-checks). Use JDK 25 on PATH, a local JetBrains Plugin Verifier CLI all-in-one JAR (tested with 1.411) and complete unpacked Linux distributions of the pinned OpenIDE and IntelliJ IDEA OSS (IC). Record their origins and hashes. The reports path must be new.

```bash
python3 -B tools/ci/check_go_platform.py \
  --plugin "$GO_TOOLS_ZIP" --verifier "$VERIFIER_JAR" \
  --openide "$OPENIDE_HOME" --idea "$IDEA_OSS_HOME" \
  --reports "build/platform-$(git rev-parse --short HEAD)-$(date +%s)"
```

1. Archive summary.json, logs and individual reports even on failure. Require matching build identities, the packaged build range, required modules, TextMate and a positive verdict for every target. A stripped installation or missing report leaves verification open. Review optional dependencies and all API findings. Check the [known dev.63 limits](API_AUDIT.md#jetbrains-platform-263). The command runs offline and never launches an IDE.
2. Install the same SHA-256 in separate clean, authorized profiles on the exact builds. No paid Go plugin, trial, copied platform modules or personal profiles. Record plugin enablement and startup logs. Check ordinary Java projects for unwanted project conversion, SDK changes and action overrides. Verify new and existing Go projects, SDK detection, project structure, settings, trust, indexing and reopen.
3. Check actual .go ownership, manifests, a single gopls session, diagnostics, completion, navigation, Code Vision, editor actions and clean shutdown. Exercise Run, test tree and reruns, Delve, [Coverage](#go-coverage-c5), pprof, Trace, Opt, gopls settings and optional lint. Verify native Coverage and the Go project wizard on both hosts. Check for duplicate actions and views.
4. Map the [92 scenarios](R28_ACCEPTANCE_PLAN.md) and subsequent regressions to each product. Record pass, failure, missing evidence and genuinely host-specific cases separately. Require equivalent Go behavior for parity. Record IDEA OSS results independently of OpenIDE.

## golangci-lint L3

- Preserve [L1](#golangci-lint-l1), [L2](#golangci-lint-l2), U42–U45, I51/I52 and I76–I80. Host must exercise disabled and missing tools. With a compatible local CLI, also compare a module using a local replacement with network resolution disabled in the fixture. Check structured changes against an independent CLI report and verify a clean rerun. Record a distinct diagnostic-only outcome for tools without matching edits.
- Native checks reset and disabled state, no pending save while disabled, a 10,000-row table, filtering by its last file, clearing and disposal. Product checks reject malformed and ambiguous suggestions, stale lines and invalid byte offsets.
- U46 opens the settings page and checks the default and restored state. With the tool available, save with a dirty sibling, then save a burst and expect one background check. Verify that the tool window stays hidden until requested. Check the recorded CLI position and anonymized arguments. For a verified suggestion, cancel once, then confirm, observe a clean recheck and undo once. Verify manual priority, Stop and disabling with work pending. Require matching screenshot hashes for the applicable branches. Keep missing or unsupported tools explicit.
- Run [full candidate checks](#full-candidate-checks) on the same dev commit for all jobs. Distinguish live optional CLI results from explicit skips in the reports.

## golangci-lint L2

- Retain [L1](#golangci-lint-l1). In both Host jobs check UTF-8 coordinates, LF and CRLF, supplementary characters, spaces, relative paths, escapes and native path identity. With a compatible local CLI compare a test package and two nested workspace modules to separate CLI runs. Check errcheck and dupl, an empty module load failure, duplicate suppression and scoped replacement. The log validator requires workspace evidence only for a live comparison.
- U45 still runs without a linter. With a usable CLI check editor and Problems counts, reverse navigation, reopen, stale state and a clean rerun. Confirm the native gopls diagnostic survives disabling lint. Select three go.work members in the dialog. Two must produce distinct findings and the empty one must fail separately. Filter the results, navigate over a tab, Cyrillic and a supplementary character in CRLF text, then edit one module and verify the other remains published. Require both results and workspace screenshots.
- On a manual check, edit a resolved config, go.mod and go.work, switch SDK and close Results during collection. Confirm stale markers disappear without a new process. Check a module with Problems disabled.

## golangci-lint L1

- Run product checks and both Host jobs. Require exactly one pure lint result from the shared suite and one disabled and unavailable result from cliGoLintChecks. The CLI comparison uses GO_CHECK_GOLANGCI_LINT or an executable on PATH. Distinguish unavailable and unsupported CLI skips from a successful comparison. Never install a version for this check.
- Compare the plugin result to a separate CLI run in a disposable module. Check Auto in nested directories and the home directory, explicit and ignored configs, malformed config, clean and failing packages, //nolint, tags, tests, go.work, executable replacement, limits and cancellation. Verify the source, config and existing text and JSON files remain unchanged with fixes configured.
- Native checks that an unverified path disables opt-in and Reset discards the draft. U45 opens the registered page, checks a missing executable, Cancel, config mode changes, Apply and reopen. When available, verify the executable, change its path, check it again, opt in, run, stop, rerun, filter an errcheck finding, navigate and disable. Require the live result screenshot only for this branch. A skipped comparison is recorded separately.
- Recalculate totals after each registry change.

## gopls G3

- Require the typed settings, policy and JSON exchange marker in both Host and product checks. Exercise booleans, enums, durations, integer limits, ordered lists, token maps, per-key inheritance, protected options, duplicate keys and file size and overwrite rejection. Use the installed gopls in Host checks.
- Validate the combined Host log from `gradle -p tools/go-checks --rerun-tasks check` with `python tools/ci/check_build.py host host-gradle.log` using the [Build workflow](../.github/workflows/build.yml) fixtures. Expect three gopls results from `:run` and one from `:cliGoGoplsSchemaChecks`. Reject missing and duplicate results.
- U44 opens the gopls page and edits diagnostic trigger and delay, analysis progress and an annotation. Add a semantic token override. Check that export excludes the environment. Reset, reject a mixed import containing a vulnerability setting without partial writes, reimport the exported settings and cancel a completion change. Merge project JSON and verify the effective draft retains unrelated options and disabled vulnerability actions.
- Require assign and unreachable warnings in the initial session. After saving the project override, require a new configured descriptor reporting unreachable without assign. Confirm restoration of the application and project settings. Validate the run-bound trace and three screenshots. Use synthetic fixtures only.
- Keep U02, U03, U14, U20, U21, U29, U32, U34, U36, U42 and U43. Project Structure now has nine pages and application settings have eight tabs. Check compact navigation, the last SDKs page, Advanced ownership and cancellation. Run the [full collector](#full-candidate-checks) on one candidate SHA.

## gopls G2

- Require the analyzer inheritance, sources and state filters marker in Go product checks. Retain the Host schema checks and both Native layout and settings tests.
- U43 filters all four families in the CI fixture and checks Enabled, Disabled and Overridden. Save Staticcheck Off with S1002 On globally. Verify inheritance, switch the project group, save project S1002 Off and SA4000 On, then check the merged configuration and unchanged application settings.
- Trigger SA4000 on an integer self-comparison in the editor. Reopen the project table, require the observed Warning and remove the override. Cancel and verify both layers. Restore the fixture. Require the three dialog screenshots and the run-bound layers trace with source counts, row transitions, severity and restoration.
- Retain U02, U03, U14, U20, U29 and U36 for navigation and settings. The project dialog has eight pages, with Analyzers between Environment and SDKs.

## gopls G1

- On both Hosts run cliGoGoplsSchemaChecks with GO_CHECK_GOPLS pointing to the existing CI gopls fixture. Compare analyzer names and defaults against the independently emitted analyses enum keys. Check executable replacement, cancellation, missing binary, malformed metadata, new analyzer IDs and JSON round trips. GoProductChecks includes the pure tests.
- U42 opens Settings → Go → Analyzers with the real local gopls. Require the catalog and filtered override screenshots, a smaller nonempty filtered set and the observed Off → On → Inherit → On → Reset → Off sequence. Save, reopen, change to On, cancel and confirm restoration of the fixture. The validator checks the run ID, counts, states and publication results.
- Retain U03, U21, U32, U34 and U36. Verify in Native that an undisplayed settings panel does not load the catalog and that Undo restores the previous JSON in one operation. Check a missing executable, invalid Advanced draft, changed path, Refresh and disposal during a probe. No raw JSON, user paths or tool logs in analyzer evidence.
- Run targeted checks during G1 and G2. Full acceptance is scheduled at the end of G3.

## Opt O3

- GoOptimizationChecks exercises unbound positions, Windows drives, metadata separation, a 35,000-row index, limits and cancellation. cliGoOptimizationChecks checks -S and go tool objdump independently, inlined code, a real call and changed flags, sources and package membership on each Host.
- I79 compares Escape, a return flow step, a call site and its declaration with -m=2. Check exact CRLF and Unicode editor offsets, a filtered call count and invalidation before rerunning after an edit.
- I80 stops the first assembly request, requests it again and selects main.Use. Compare the offset of CALL main.Force with -S. Check the body line of inlined Small and no CALL to Small. Jump to the source line and back to the full ordered list of associated offsets. The report binds the disposable package's CLI arguments, observed offsets and screenshot digests to the run ID. Keep I51, I52 and I76–I78 in the matrix.
- Also check a tab close, target switch and project close during compilation. Verify unchanged startup and idle behavior, a local module with no network access, and editor responsiveness during a large listing. Use the [full candidate procedure](#full-candidate-checks) on one SHA for final acceptance.

## Opt O2

- GoOptimizationChecks covers equal-cost instantiations, ambiguous names, costs, optional score and explicit call counts. cliGoOptimizationChecks compares positions and decisions with a separate -m=2 build, including an unused function, noinline, an over-budget function, imported calls, receivers, generic instances, nested calls and a changed package.
- Build once. Switch Escape → Inlining → Compiler output → Inlining and check that the package is built once. Search by function, filter by file, check zero matches and compare the call count with the visible Inlined call rows. Check both the call and Declaration offsets after non-ASCII text on CRLF. Inspect the nested locations in an inlined heap escape. Confirm a source edit blocks navigation, then rerun and verify that the count changes.

## Opt O1

- Run GoOptimizationChecks for byte-to-document positions and flags, then cliGoOptimizationChecks with Go 1.27.5 on both hosts. Check CLI parity, a library with a build tag, a main package that would write a marker if launched, repeated builds, independent concurrent targets, malformed headers, limits, timeout and cancellation cleanup.
- In the editor and Project View invoke Analyze Go Optimizations. On a CRLF source with Unicode before a local variable, verify the decision and a related return location against the CLI. Check file filtering, search, no matching rows, compiler output and a clean rerun. At 200% in a standard bottom window, confirm both tables have room for the header and at least two rows. Verify that Stop replaces Rerun during a build. Check an unsaved edit, refusing save, a new build tag, a test-only source, an excluded file and a compiler error.
- Stop during compilation, close a tab, revoke trust and close the project in separate runs. Require no late rows, orphaned process or published program. Keep I51, I52 and I76–I78.

## Go Trace T3

- Run Host GoTraceChecks for four SDK profiles, empty network data, stderr isolation, output limits, nonzero exit, cancellation, private copy removal, comparison and history. A second JVM reads the persisted trace and profile origins. The fixture checks full, concurrent and damaged history.
- I77 uses native test, benchmark, failing test and application configurations. Require observed trace arguments, event counts, test exit 1, Stop, child exit, staging removal and unchanged tab and record counts after Stop. I78 imports a CLI trace, selects a region and channel wait, checks line 9 and a stale source, opens history, reopens the same record, compares all four profiles with independent CLI output and checks byte export and deletion through storage. Inspect the screenshots and verify the evidence against the same run ID. I41 and U28 check the recording listeners on actual trust revocation and project close.
- During final review, exercise the Save and Export choosers, both answers to Delete, a full history and an unreadable copy. Restart the IDE, compare two profiles of one kind and try a different kind. Check that selecting a range does not change totals. Revoke trust or close the project while deriving a large profile and confirm cleanup and no new result.
- Once the candidate is on dev, run `bash tools/acceptance/r29-final-6-ci.sh run` from that checkout. Retain the Build and both Host results and validate all six GUI profiles and Native on one SHA. Keep I51, I52 and I76. See the collector instructions below.

## Go Trace T2

- Run GoTraceChecks for nested regions, wakeup attribution, open boundaries, filtering, 100,000 transitions and cancellation. The CLI fixture cross-checks the channel wait and named region against the same file decoded independently by the selected SDK.
- Trace a test with a task, nested regions, channel receive, another goroutine closing the channel and runtime.GC. Check GC and STW rows, a Running to Waiting transition, the wakeup and a source frame. Verify exact line navigation, refusal after a source edit and disabled navigation without a stack.
- Try zoom, Fit, range measurement, rapid state changes, the G filter, arrow keys and scrolling in a dense trace. Switch tabs while indexing and close one. Check that the selected trace alone updates and Summary and Save remain available. Repeat at 200% in both themes.

## Go Trace T1

- Run GoTraceChecks with the pinned Go SDK. Check concurrent test-file and benchmark recording, a failing test, an application flag with spaced arguments, reimport and no-overwrite export. Check escaped strings, malformed streams, both stack kinds, conflicts, truncation, unsupported versions and cancellation.
- In the IDE run Trace Go on one package and selected files. Compare Before Launch, environment, cwd, SM output and exit with Run. Check that the Build flag stays local by default, that the app receives its original arguments and that configured output stays untouched. Check that an existing -test.trace in GOFLAGS is rejected.
- Import the trace and compare counts with the SDK. Export to a new file and compare bytes. Stop a waiting test, close the project and revoke trust during collection in separate runs. Check child exit, staging removal and absence of an unfinished tab. Repeat with an incompatible SDK and verify original-byte export.

## Go profiling P3

- Run GoPprofChecks for parallel saves, reopen, digest failure, cancellation, input and history limits, explicit application flags, duplicate rejection, signed costs, missing functions, incompatible units and overflow.
- I76 runs a Go Build app implementing -snapshot. Verify a native BUILD trace, unmodified arguments and private output. In history compare its goroutine profile against the recursive test snapshot. Require takeSnapshot cumulative costs 1 then 0, delta −1, and both history and comparison screenshots. Reopen through the panel, export through the store and remove the IDE copy. Compare exported and imported bytes after deletion.
- At Final, restart the project, reopen Run → Go Profile History, export to a new file and check overwrite refusal. Confirm and cancel deletion separately. Check incompatible comparisons, changed metric, concurrent runs, stopped apps, an app that ignores the flag, limits and a read-only history location. Retain the P1 and P2 checks.

## Go profiling P2

- GoPprofChecks exercises recursion, inline order, signed samples, empty and missing frames, overflow, depth, cancellation, source resolution and zoom geometry. Compare real function totals against go tool pprof and check all metric totals across CPU, memory, block and mutex samples.
- I76 also imports a real goroutine snapshot with four recursive frames. Require Hot Spots flat 0 and cumulative 1 for takeSnapshot, four distinct tree levels with cost 1, visible flame bars and navigation to the exact TestProfileStack source line. Check the viewport includes the selected table row and recursive tree frame and has room for two flame levels. Retain the hot, tree, flame and source screenshots. Close this temporary result before the Stop check.
- At Final, inspect sorting, metric switches, keyboard navigation, zoom and reset, zero samples, stale and unsaved sources, missing SDK files, theme changes and closing a tab during computation.

## Go profiling P1

- Build checks raw and gzip inputs, packed and unpacked records, malformed references, overflow, cancellation and flag conflicts. The Host task cliGoPprofChecks creates four profiles and a goroutine snapshot using Go. Check the sample types with go tool pprof, preserve the pre-existing binary and remove staging.
- I76 runs CPU on BenchmarkChoose, memory on TestFirst and imports a block profile produced by the CLI. Require two successful native execution traces, three observed metric tables and matching screenshots. Stop TestWait and verify the child exits, private staging disappears and no fourth tab opens.
- In the full run inspect Modify options, the selected type after reopening the configuration, Run menu import and Save pprof. Compare saved bytes after import. Exercise Files, empty samples, malformed input, conflicting GOFLAGS, rejection of multiple packages, concurrent runs, trust revocation and project close.

## W1–W2 wizard and import

- I02 requires exactly one native module. The SDK task checks exercise the default, new and reused frame policies with both file-open flag values and both outcomes of the first check. Require the caller's hooks in order, one initializer on success and none after a veto.
- I03 verifies workspace resolution. I51/I52 verify saved Go registration and reopening across JVMs. Check fresh folder, go.mod and go.work entry points.
- U09, U11–U14, U26–U28 and U31 cover cancellation, invalid plans, empty projects, modules, workspaces, samples, SDK and Git choices. Verify the resulting single native module, root and SDK.

## dev.51 startup regression

In the heavy native mixed-project fixture the project service must be absent at first. While the test holds a write action, a pooled worker must obtain GoLibrarySynchronizer within five seconds. Verify the same instance is registered and continue the existing mixed-module checks. The bounded wait releases the write action on failure. Never wait for a worker inside a production write action.

Run I51 and I52 on Light 100% and Dark 200% using the cold phases below. Retain the original timeouts and the model, editor, gopls and coverage checks.

## R30 cold start

Run I51 and I52 on Dark 200% with the matching companion. Each case must pass `seed`, `tabs` and `empty` in three fresh JVMs. Check these files under each phase in `cold-starts/` before diagnosing a failure.

- `cold-model.json` records the native module list immediately before waiting and after synchronization. Require exactly one `go-tools` module of type `OPENIDE_GO_MODULE` after JPS, including the two-context fixture.
- `cold-storage.json` records the registry and module file state after each exit and before each reopen. A missing registration, extra entry or wrong type fails the case.
- `cold-observation.json` must retain the dedicated model, trusted project, resolved contexts and current packages. Require one gopls start for restored editors, none with empty editors and no survivor on exit. I51 must preserve the same actual coverage archive across JVMs.

The final gate uses one SHA for Build, both hosts, Native and the six GUI profiles. Keep the original failed run for comparison.

## Go Coverage C5

To reproduce the earlier Final.1 diagnostic run, use Native plus all Integration/UI cases at Dark 100%. Require 10/10 and 116/116. Check the real I72 first suite at 2/5 before combining, I74 user cancellation plus process and staging cleanup, U25 Package/Directory/Files and Coverage versus Debug eligibility, and both U41 chooser selections plus cancel/confirm deletion. A partial run never replaces the full matrix.

Build and both Host jobs require bounded-profile/cancellation and real race test/build atomic markers (the latter Host only, with a working C compiler on PATH). Comparison must accept compatible large counts without addition; merging still rejects overflow.

| Case | Required observations |
|---|---|
| I70 / I71 | Native Coverage executor, all three modes; IDE archive equals independent CLI profile by block/count; 2/5 Test and 3/5 Build. Ignore policy saves without activation. |
| I72 | Add/replace individual suites, combined 3/5, compare 0 pp with one new miss, original/merged text reread and HTML, remove preserves the archive, delete removes only IDE copy. |
| I73 | Actual editor markers, partial/uncovered, file statistics and visible Coverage window; stale edit removes markers without deleting profile. |
| I74 | 5/5, 0/5, failed incomplete profile, conflict/compile failure/Stop with unchanged history; Stop requires exit 1, 137 or 143 with explicit user Stop, cancellation and no-complete-result diagnostics, plus child exit and private staging removal. Other negative cases still require exit 1. |
| I75 | Benchmark and corpus, two simultaneous requests with distinct archives; newest stays active when older completes. |
| U39 | Registered Go Coverage settings, cancel/apply and persisted defaults. |
| U40 | Real native suite chooser, single and multiple selection, No Coverage preserves reports. |
| U41 | Real file chooser import of text and raw counter directory; deletion confirmation/cancel and source preservation. |
| Native | Suite factory, registry, persisted metadata, portable/private coverage configuration round trip. |
| Cold single module | Actual saved result in seed JVM; identical archive digest/name/counts across both restarts; explicit selection in tabs phase, no activation or editor demand in empty phase. |

Historical Coverage gate on dev.47 used 706 = 696 GUI + 10 Native, all on the same SHA. Each GUI profile has 75 Integration and 41 UI. All 650 D5 executions remain mandatory. Inspect the raw coverage traces and screenshots, not only the totals.

The automated cases above do not replace the remaining operator observations below: physical Coverage launch entry points, marker click/popover detail, colors and both navigation actions, every toolbar/context-menu affordance, all scope and policy permutations, trust/close/abnormal exit, live large-project responsiveness and every export/error path. Include these observations during Final; do not mark them as already demonstrated by host or compilation evidence.

## Go Coverage C4

Build and Host require the history, settings, filters, export and comparison marker. Host also checks original and combined profiles through Go cover -func and -html in all three modes. The named-file regression exercises current package, module and workspace with command-line-arguments.

At Final check each workflow separately on the same revision.

1. Run two compatible coverage configurations. Reopen the project and check both reports under Run → Manage Coverage Reports and Ctrl+Alt+F6. Show individually and together, then use No Coverage. Inspect all three views and saved files. Check Remove, cancel deletion, confirm deletion and verify that only the chosen IDE copy disappears.
2. Exercise Ask, Ignore (including an empty selection), Replace, Add and activation on/off. Verify mode override persistence, removing the override, private and shared configurations, -race conflicts and every package scope. Change masks, generated-file exclusion and thresholds and check that original bytes and test exits are unchanged.
3. Import coverage.out and GOCOVERDIR from Run and Coverage. Check unresolved paths, missing tools and unverified labels. Export originals after source edits, multi-part originals, a combined profile and HTML. Reread text with Go, check Unicode, CRLF and spaces, and verify that existing destinations and imported files survive.
4. Compare compatible runs in both orders. Check the percentage-point delta, new misses, navigation and no regressions. Try changed files, different modes and scopes, invalid archives, partial runs, untrusted projects, concurrent completion and cancellation. Verify explicit warnings and no false combined totals.

## Go Coverage C3

Require the visualization marker in Host and Build. The plugin build also runs goCoverageProjectionTest against the pinned SDK data classes. Compare lines 1, 2, 3 and 4 with Partial, Full, no marker and Uncovered and verify gutter keys 0, 1 and 3. Check statement totals independently of line status.

At Final use Dark 100% and Light 200% in the joint matrix.

- Launch both Go Test and Go Build, compare CLI totals, project content, module manifest, nested package and file decorations. Use a Unicode source with CRLF, multiple blocks on one line, duplicate filenames and an uncovered package. Check absence of test-file stripes.
- Click each marker type. Inspect block detail with set and atomic profiles, the scheme color editor and Hide Coverage. Navigate two missed blocks on the same line and across files in both directions.
- Verify module, package, file and gopls function rows, sorting, speed search, flattening, hiding full coverage, single-click navigation and selecting an opened editor. Repeat without gopls and check that file totals remain usable.
- Edit, rename and delete measured files, change theme, close the tab, rerun and revoke trust. Check that obsolete results and markers disappear, unrelated files keep their own totals, and older parallel runs cannot replace a newer result.

## Go Coverage C2

During development require the execution marker in cliGoCoverageChecks. Verify selected files, a nested subtest, benchmark, corpus replay, a failed test, package selection, two modules with identical basenames, private cleanup and stdin with exit 7. Check the descriptor and command policy in both host and plugin builds.

At Final run these IDE checks together with C3–C5 on one revision.

- Check executor eligibility and the gutter, Run menu, widget, editor and Project View. Exercise Before Launch, configuration reuse, selected SDK, environment, cwd and arguments.
- Run a Go Test package, recursive multi-module Directory, one and several test files, subtests, failed and selected reruns, benchmark, corpus, race, tags and -coverpkg. Compare fresh profile statements with Go. Preserve the SM tree.
- Run main, Package and Files with Go Build. Verify input, output, nonzero exit, -coverpkg excluding main, concurrent runs and no change to configured output. Check conflicting GOFLAGS and arguments.
- Stop during compile and execution, restart, close the project and revoke trust. Verify cleanup, no stale result, partial-data diagnostics and ordinary Run, Test and Debug behavior.

## Go Coverage C1

Coverage has one acceptance run after C5. During C1–C5 keep targeted tests and automatic Build and Host jobs. At Final, verify Build, both Host jobs, Native and all six Linux GUI profiles on one revision. Require the profile and source checks in both plugin and host logs. Host additionally requires cliGoCoverageChecks and the replace and workspace vendor checks. For each of set, count and atomic verify Go Test JSON and Go Build with GOCOVERDIR, covdata percent, filtered textfmt and cover -func. Packages must contribute 2/3 and 0/1, total 2/4 (50.0%). Check a single partial Unicode line in a CRLF source, a disabled build tag, duplicate basenames, paths with spaces and exact host path mapping. Preserve all D5 host checks. C1 has no new IDE action or GUI case.

## D5 baseline for Coverage Final

Within the full matrix, retain the D5 Dark 1.0 checks (107 executions) and 8 Native checks alongside the new Coverage scenarios. Check the I50 ambiguous trace for exit 1, no program marker and `no unique Go module context` in the console. Inspect the I61/I62 breakpoint and step images for the actual debug source. Require U02 to show current modules and toolchains without a manual refresh.

Target OpenIDE IC-263.7307.200.5 / Java 25. The current baseline and evidence are in [STATUS](STATUS.md); the R29 changes and acceptance criteria are in [R29](R29_CORRECTION_PLAN.md). Old per-candidate recipes are historical: [history](history/README.md).

## CI lanes

| Workflow | Trigger | Evidence |
|---|---|---|
| `build.yml` | push, PR, manual | Product/plugin ZIPs, compiler/verification reports, independent Linux/Windows host checks |
| `native-tests.yml` | manual | `go-native-report`: native fixture JUnit and Gradle logs |
| `integration-tests.yml` | manual | `go-integration-report-<suite>-scale-<scale>-<theme>` with case results, traces, geometry, screenshots, logs and JUnit; `go-matrix-report` for full matrix |
| `native-desktop-acceptance.yml` | manual, experimental | Windows desktop observations; not required for Linux matrix or a substitute for it |

`dev` is the current default branch. The owner has authorized the exact CI OpenIDE agreement via `GO_ACCEPTANCE_AGREEMENT_BUILD=263.7307.200.5`; review and obtain explicit authorization again before changing build. No actual user profile is modified. See [runner](../tools/acceptance/README.md).

## Targeted runs

```sh
gh workflow run integration-tests.yml --ref dev -f profile=partial -f suite=all -f scale=2.0 -f theme=both
```

`suite=all|integration|ui`, `scale=1.0|1.5|2.0|all`, `theme=dark|light|both`. Partial selects the Cartesian product; defaults are all/dark/1.0. UI-only Light 200% is `-f suite=ui -f scale=2.0 -f theme=light`. There is no single-case workflow selection. A partial run never certifies the final matrix, even with six profiles.

## Delve acceptance

Build/host installs Delve 1.27.2 only on the CI hosts. Require the real main and test DAP checks on Linux and Windows, including actual variables, assignment from 41 to 60, a step to 61 and normal exit. The Native suite checks runner eligibility, breakpoint registration, XML property round trips, default filters and the data breakpoint and disassembly actions. GUI integration uses the same pinned adapter. A denied debugger launch fails the check. Preserve the runner and IDE logs.

For a focused run use `profile=partial`, `suite=all`, Dark 100%. Check the Debug items in I44/I50, the eligibility and unchanged configuration in U25, and both I61/I62. Each of the latter must stop on line 5 with x=41, step to line 6 with x=42, expose at least one execution stack, resume and write 42 with exit 0. I62 includes a failing unselected test. Inspect `execution-traces/I6*-delve.json` and the breakpoint, step and completed screenshots.

D2 adds I63. Require a conditional stop on line 5, modification through the Locals child modifier, a step to line 6 with x=61, a function stop in main.finish on line 9, a marker containing 61 and exit 0. Check the function screenshot and trace. The previous scenarios still require 42.

D3 extends I63 on Linux amd64. Before assignment require a read-only RIP and a read-only Memory row for the five fixture bytes `47 6f 20 44 33`. The real Run action must open Go Disassembly with a marked instruction at RIP, nonempty machine bytes and instruction text. Check the disassembly screenshot, `pcMatchesRegister`, `memoryHex` and `readOnly`. Missing D3 evidence fails I63. The test records only synthetic bytes and a comparison result.

D4 keeps the same case count. U25 must accept a single Fuzz seed, preserve the configuration, reject a broad fuzz regex and reject directory Debug. The host checks run the selected seed with a real Go test binary. Real Delve main requires console input after Continue to exit successfully. Preserve the existing live test, assignment and exit checks. A noDebug pipe check cannot satisfy the live gate.

### D5 automated checks

The two Build host jobs run the fixture in `tools/go-checks/testdata/live`. Check step into/out and caller and worker stacks, conditional function and instruction breakpoints, a live logpoint, filter toggles for panic and fatal errors, detach from a self-owned process, pause, stop and adapter loss. A local headless multi-client server must preserve a paused target across a disconnect and return the mapped source on both connections. Linux uses a parent adapter for PID attach without changing the system tracing policy. Require watchpoint hits, mute, restore and removal on Linux amd64. On Windows require absence of the capability. The collector rejects host evidence from the other OS.

On Linux, the host suite asks Delve to capture a private core of the disposable target with a clean environment. Require frame and child expansion, watch expressions, three memory pages, disassembly, register visibility and two mapped connections. Clean up after failure as well as success. Never upload the dump.

U03 checks invalid numeric limits and draft reset. I63 now also requires inline pointer placement and hover range selection with a negative string control. Use the following additional evidence in the partial run.

| Case | Required observation |
|---|---|
| I64 | BenchmarkDebug runs once. The unrelated failing test stays excluded. |
| I65 / I66 | The selected seed or saved corpus entry records its exact test name. Unexpected inputs fail. |
| I67 | UTF-8 input sent on start and at the second stop, followed by EOF, matches the file written by the program. |
| I68 | Run to Cursor skips line 6 and stops at line 7 with 44. |
| I69 | Stop while waiting for input. Require the running screenshot, exit 1, child death and removal of the owned directory. |

Each case requires two native evaluations, source positions, stack count, program output marker, exit status, screenshots and a run-bound trace. The fixture uses the IDE process input stream. It does not exercise physical console typing. The local headless test does not exercise external port forwarding.

### Disposable core fixture

The opt-in `checkGoCore` task uses an existing local dump. It is separate from the mandatory live launch checks. On an isolated Linux amd64 host with Go, Delve, Gradle and qemu-x86_64 installed, run the following from the repository root. The fixture intentionally aborts inside QEMU. Use a private temporary directory with local crash handling. Never upload dumps or run this against user data.

```bash
(
  set -eu
  umask 077
  dir=$(mktemp -d)
  trap 'rm -rf -- "$dir"' EXIT
  go build -buildvcs=false -gcflags='all=-N -l' -o "$dir/app" tools/go-checks/testdata/core.go
  qemu=$(command -v qemu-x86_64)
  (cd "$dir" && ulimit -c 262144 && env -i GOTRACEBACK=crash GOMAXPROCS=2 "$qemu" ./app) || test "$?" -eq 134
  set -- "$dir"/qemu*.core
  test "$#" -eq 1 && test -s "$1" || exit 1
  gradle -p tools/go-checks checkGoCore "-Pdlv=$(command -v dlv)" "-PcoreBinary=$dir/app" "-PcoreFile=$1"
)
```

Require a stop, a valid goroutine, a main.hold frame, register values, instruction bytes at the PC and the expected 17 bytes. The dump stays outside the repository.

### D5 runtime checks

Use this broader checklist for remaining end-to-end validation, including the external tunnel, project closure and trust changes. A host protocol result alone cannot establish GUI behavior.

Use a disposable project.

- Set and reset the debugger controls. Verify invalid numeric limits block Apply. Check Stop on entry with and without Go frames, stack limits, long strings, globals, register visibility and system goroutines. Change settings while paused and verify that the active session keeps its original options.
- In a local main reading two lines, send Unicode before launch and after a stop. Check output, EOF and cancellation with blocked input. Confirm there is no Debug stdin for PID, forwarded or core targets.
- Expand Locals and compare inline values on the paused line with Evaluate and hover for an identifier and a selector. Check strings, comments, shadowing, editing, Set Value, switching frames and resume. Check that hovering over a call does not execute it.
- Debug one Fuzz seed and a saved failure by name. Check that unrelated tests and mutation workers never start. Run must still fuzz. Debug a benchmark separately.
- Test manual and selected PID, an exited process, a reused PID when a start time is available, unavailable port, a forwarded multi-client server, a detached paused target and a reconnect by user action. Verify breakpoints and frame paths with nested rules. Reject shadowed mappings, incomplete pairs and missing local roots.
- Close the project or withdraw trust during build, startup and a pause. Stop during a stalled request, kill the adapter and drop a forwarded connection. Confirm private output cleanup, a single termination, no automatic reconnect and no leaked targets or credentials.

- Open a matching binary and core through the target dialog. Inspect a frame with mapped source. Check that Resume, Step, Run to Cursor, Set Value, data breakpoints and call/dlv evaluation cannot change the snapshot. Stop and reopen. Check same-file, missing, unreadable and incompatible inputs.
- Inspect a long byte slice across a 256-byte boundary and an empty or unavailable value. Try disassembly paging, Current PC and an invalid address. Verify actions disappear without the capability or a suspended frame. Resume or stop while an inspection is queued and check for stale UI.

- Add and remove function and instruction points. Check a false condition, a valid hit and an invalid address. Disable the last breakpoint of each kind and confirm the set clears.
- On Linux amd64 watch writes to an addressable integer. Verify a hit, mute and restore while paused, remove the point, then verify the next write continues. Check rejection of an unsupported target and absence of the action on Windows Delve without data support.
- Run a disposable target with an unrecovered panic and one with a runtime fatal throw. Toggle each filter independently before launch and while paused. Check the exception stop and exit behavior separately.
- Verify a rejected assignment leaves the session usable, a valid nested-field edit updates Variables and Watches, and an obsolete node cannot modify a later suspension.

Other runtime checks in a disposable project:

1. Set a missing run-local Delve path. Confirm Debug reports the failure and Run still executes. Clear the override, set a conditional breakpoint, mute and restore it, expand locals, evaluate a watch and stop during execution. Check that the adapter and private binary disappear.
2. Launch a debug binary with arguments and a separate working directory. Attach to a disposable local Go process and confirm Stop detaches. Check a multi-client headless server through a trusted forwarded port with different source roots. Verify source navigation and the remote process state after disconnect.

## Full candidate checks

[Final.6.1 passed on `2755517`](STATUS.md). The commands below are for a new candidate or an independent review of its evidence. Use the actual extracted directory name. The standalone Final.6.1 collector produced `r29-final-6-1-2755517`, while the repository collector uses the `r29-final-6-` prefix.

Check the U10 remove entry and preview traces for a physical press, release and action. The diff must precede the manifest change. Verify Undo/Redo and the final workspace state. Inspect startup logs for JreHiDpiUtil and I31 for truncated LSP responses during shutdown.

The Linux GUI build retries once after 60 seconds only for Maven Central HTTP 429 resolving the Go plugin compile classpath. Review `gradle-429.log` if present and the final `gradle.log`. No scenario is retried.

From the exact candidate checkout, push the commit to `dev` and run the [collector](../tools/acceptance/r29-final-6-ci.sh) once. It requires Bash, git, authenticated gh and zip. Python 3 enables local reconciliation. Use `DEST` to override the default Termux directory `~/home/Download`.

```bash
bash tools/acceptance/r29-final-6-ci.sh run
```

Build runs on push. The script starts Native and one `integration-tests.yml` run with `profile=matrix`. It waits for the full six-profile job and collects the Build, Native and GUI runs matching the commit. The matrix runs Linux amd64 Dark/Light at 100%, 150% and 200% with at most two GUI jobs in parallel.

- Use `wait` to resume after interruption without dispatching anything.
- Use `download` for completed runs only. Both modes accept an optional commit after the mode. An incomplete archive can be useful for diagnosing failures.
- If the automatic Build is missing, dispatch `gh workflow run build.yml --ref dev` while the branch still points to the candidate.
- To dispatch manually, use `gh workflow run native-tests.yml --ref dev` and `gh workflow run integration-tests.yml --ref dev -f profile=matrix`, then use `wait`.

## Verify evidence

The archive has one `<workflow>/run-<id>/` per selected workflow. Each contains `run.json`, the workflow log when available and named artifact directories. Build includes the installable distribution under `go-tools/`. Preserve failed archives. For an infrastructure retry prefer a rerun of the failed jobs on the same SHA.

If local reconciliation was skipped, extract the ZIP and run the existing validator from the matching checkout. Set REPORTS to the directory containing build, native-tests and integration-tests.

```bash
REPORTS="r29-final-6-$(git rev-parse --short=7 HEAD)"
python3 -B tools/acceptance/final_r28.py --reports "$REPORTS" --revision "$(git rev-parse HEAD)" --output "$REPORTS/r29-final-summary.json"
```

Require `success=true` and `validatedPass=766`. The current registry has 136 unique scenarios. Each profile runs 80 integration and 46 UI cases. Six profiles produce 756 executions, plus 10 Native. The validator checks workflow identity, build logs, raw JUnit, case evidence and matrix totals. A skipped gate or mixed SHA cannot pass.

## Visual review

For each profile open `integration-tests/run-<id>/go-integration-report-all-scale-<scale>-<theme>/screenshots/`. Compare controls, focus, clipping, popup placement and selection. Check the matching `execution-traces/`, `geometry/` and `logs/idea.log` in the same artifact.

| Area | Screenshot names or patterns |
|---|---|
| Debug | `I63-delve-assignment-{breakpoint,disassembly,step,function,completed}.png`, `I61-delve-main-{breakpoint,step,completed}.png`, `I62-delve-test-{breakpoint,step,completed}.png`, `U25-run-capability-boundary-test-options.png` |
| Main Run | `I50-native-run-context-selection-main-gutter.png`, `I50-native-run-context-selection-main-popup.png` |
| Tests | `I44-native-test-result-tree-test-{neutral,pass,fail}-gutter.png`, `I44-native-test-result-tree-test-neutral-popup.png`, `I44-native-test-result-tree-{pass,fail}-tree.png` |
| Benchmark | `I44-native-test-result-tree-benchmark-{gutter,popup}.png` |
| Graph | `I39-workspace-mvs-replacement-{GoModGraph,GoWorkGraph}-{diagram,direct,fit,zoom-out,before-search,search}.png` |
| Forms | `U02-project-structure-registered-*`, `U03-global-settings-*`, `U04-run-build-native-*`, `U05-run-test-native-expanded-main-top.png`, `U08-populated-project-*`, `U15-*`, `U36-*` |

Check I04 bootstrap and modal cleanup, I44 declaration discovery and I58 write access. Verify that Find Next restores 1.0x and selects the dependency at v1.0.0 for the module and v1.2.0 for the workspace fixture. Compare with the [R29 results](R29_CORRECTION_PLAN.md) before recording the outcome. Install only the production Go Tools ZIP in a disposable profile for any additional smoke check.
