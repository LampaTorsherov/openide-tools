# Go Tools status

## JetBrains Platform audit

**Open on dev.63, 2026-12-25.** The owner limited the additional release target to IntelliJ IDEA OSS. Keep the existing OpenIDE baseline, native Coverage and project wizard. No second distribution is planned.

The [two-product check](SMOKE_TEST.md#jetbrains-platform-check) on the same local ZIP returned Compatible on OpenIDE and `staticPassed=false` overall. The [IDEA OSS inventory](API_AUDIT.md#jetbrains-platform-263) found all required dependencies and checked symbols. The Arch package omits `modules/module-descriptors.jar`, so IDEA OSS still needs verification on a complete build and separate runtime acceptance. All 31 CI helper tests passed locally. Continue with the [pre-release audit](HANDOFF.md#go-tools-pre-release-audit).

## golangci-lint Final

**L1–L3 closed on dev.63, 2026-12-25.** The owner confirmed green acceptance. The closing registry defines 80 integration and 46 UI cases across six Linux profiles, plus 10 Native cases, for 766 expected executions. The final CI SHA, reports and optional CLI branch outcomes were unavailable for independent verification.

Retain [U45 and U46](SMOKE_TEST.md#golangci-lint-l3), Host comparisons and the disabled and missing-tool checks. The integration remains optional and unpinned. This closure changes documentation only. Next is the [Go Tools pre-release audit](HANDOFF.md#go-tools-pre-release-audit). Release approval remains separate.

## golangci-lint L3

**dev.63, 2026-12-25.** [L1–L3](GOLANGCI_LINT_PLAN.md) are implemented. The optional save switch defaults to off. A confirmed single-line replacement creates one undoable command and rechecks the package. See the [API audit](API_AUDIT.md#golangci-lint-l3) and [acceptance procedure](SMOKE_TEST.md#golangci-lint-l3).

- Linux amd64, IC-263.7307.200.5, Java 25 and Go 1.27.5. The Go ZIP, unfiltered companion, product checks, targeted Host tasks and two Native tests passed. The CLI comparison exercised a local replacement offline, checked a real misspell suggestion in CRLF text and verified a clean rerun. A second Host invocation recorded the unavailable-tool skip. The Native table test selected the last of 10,000 files, checked the row count, cleared the model and disposed the tab.
- The first U46 run looked for a visible table while the background result window was still hidden. The test now verifies that the window stayed hidden, opens it and waits for the actual table. The live branch checks preview cancellation, confirmed application, a clean recheck and one Undo.
- Focused U01, U45 and U46 passed in Dark 100% with the CLI and Light 200% without it. Both reports validated. A temporary launcher recorded only the case ID and operation category before executing the real tool. No invocation was recorded during startup or U01. U46 issued two package checks, one for the save burst and one after applying the confirmed edit. It also verified that a manual rerun took priority and disabling canceled pending work.
- Passed 26 CI unit tests and 98 ReportTests. The owner subsequently confirmed [full acceptance](#golangci-lint-final).

## golangci-lint L2

**dev.62, 2026-12-25.** [Package, module and workspace checks](../README.md#check-a-package-with-golangci-lint) use the optional local CLI. Each selected workspace member has its own process and configuration. The table, gutter and optional Problems provider share verified positions. Document, VFS and settings events retire affected markers. [L2 audit](API_AUDIT.md#golangci-lint-l2) records the mapping rules and resource limits.

- Linux amd64, IC-263.7307.200.5, Java 25 and Go 1.27.5. The distributable ZIP and acceptance companion built. Product checks and the targeted Host run with the gopls schema and disabled or missing lint cases passed. The installed CLI fixture also passed the independent workspace comparisons. The first run exposed over-invalidation when a nested module failed. Failures are now scoped to the target.
- [U45](SMOKE_TEST.md#golangci-lint-l2) covers the existing settings and package flow plus editor and Problems publication, filters, reopen, stale state and scoped cleanup. The workspace fixture selects three members and leaves the project module unselected. The two working modules use errcheck and ineffassign. The empty module fails independently. The CLI fixture separately covers dupl ranges.
- Focused U01 and U45 passed and both reports validated. Dark 100% used the real CLI. The live test verified that disabling lint removed its markers while the unresolved-name diagnostic and the same gopls client remained. Light 200% verified settings with no CLI. Two targeted Native settings and layout tests passed.
- Passed 26 CI tests and 97 ReportTests. Windows Host and the full matrix remain for CI. The registry still expects 760 executions. Next is [L3](GOLANGCI_LINT_PLAN.md) with the full acceptance run at its end.

## golangci-lint L1

**dev.61, 2026-12-25.** [Run golangci-lint](../README.md#check-a-package-with-golangci-lint) checks one package from a trusted local Go project. The optional tool needs an explicit local opt-in and a successful capability check. [L1 audit](API_AUDIT.md#golangci-lint-l1) covers configuration, output isolation, limits, navigation and cancellation.

- Linux amd64, IC-263.7307.200.5, Java 25 and Go 1.27.5. Built the distributable plugin and unfiltered acceptance companion. Product checks passed. The Host fixture compared results with a separate golangci-lint invocation. The combined Host run of :run and both gopls and lint CLI tasks also exercised the missing-linter branch.
- The CLI probe found that an additional text output in the configuration overwrote a fixture file. With the explicit format path overrides and automatic fixes disabled, the input source, config and both pre-existing report files were preserved. Tests covered parent, nested and home configs, an explicit config, no config, combined tags, test files, //nolint, malformed config and go.work.
- [U45](SMOKE_TEST.md#golangci-lint-l1) caught a modal availability callback blocked until dialog close. Fixed it with the initiating ModalityState. The test now awaits visible controls before pressing Stop. During a parallel cold start, the tool window remained hidden for the full indexing interval. Made its factory DumbAware, matching the action and the Trace window. Native testGlobalSettingsDraftDoesNotPublish and testAdaptiveNativeFieldLayout passed.
- Passed 26 CI unit tests and 97 ReportTests. Focused U01 and U45 passed in Dark 100% with the real CLI and Light 200% without the CLI. Both focused reports validated. The live branch exercised Stop, Rerun, errcheck filtering, navigation and disabling during a run. Host recorded successful comparison, unavailable and unsupported outcomes in separate runs.
- Windows Host and the full matrix remain for CI. The registry expects 760 executions. Next is [L2](GOLANGCI_LINT_PLAN.md). Run full acceptance at the end of L3.

## gopls Final

**G1–G3 closed on dev.60, 2026-12-25.** The owner confirmed green acceptance after the Host fix. Keep [U42–U44](SMOKE_TEST.md#gopls-g3) and the checks for a single result per gopls test. The closing registry defines 80 integration and 44 UI cases across six profiles, plus 10 Native checks, for 754 expected executions. The final CI SHA and reports were unavailable for independent verification.

This documentation-only closure is the base for the cumulative [golangci-lint patches](GOLANGCI_LINT_PLAN.md). W3 and W4 remain accepted. Release approval is separate.

## gopls G3

**dev.60, 2026-12-25.** [Settings → Go → gopls and Go Project Structure → gopls](../README.md#work-with-go) edit typed settings using the installed server catalog. [G3 audit](API_AUDIT.md#gopls-g3) describes the supported options, shared draft, portable JSON, effective configuration and protected fields.

- Linux amd64, IC-263.7307.200.5, Java 25. The first compile caught an unsupported reset confirmation overload. Changed to the SDK's project overload. Built the plugin and unfiltered companion. Go product checks and cliGoGoplsSchemaChecks passed with the local gopls v0.25.0 fixture. Passed Native testGlobalSettingsDraftDoesNotPublish and testAdaptiveNativeFieldLayout, 12 BuildTests and 96 ReportTests.
- The focused companion passed U01, U02, U03, U20, U21, U32, U34, U36, U42, U43 and [U44](SMOKE_TEST.md#gopls-g3) in Dark 100% and Light 200%. U32 initially failed report validation because the fixture expected seven application tabs. Updated it to require the new gopls tab, added a rejection test and revalidated both original reports. U44 observed assign and unreachable in one native session and only unreachable in the next after changing the project draft.
- Rebuilt both companions after extending U44. Repeated U01 and U44 in both profiles. The semantic token override survived export, reset and import. A mixed import with a protected vulnerability setting left the draft untouched.
- Build run 139845980783 on b2e0aef passed plugin checks. Both Host jobs rejected three duplicate gopls results. Split CLI and pure execution. The combined Linux Gradle log now has one CLI result and three pure results. Go product checks and all 25 CI unit tests passed. Both original Host logs failed validation as expected and passed replay with only the gopls output replaced. Local Gradle completed without live Delve. With live Delve, the sandbox denied process launch.
- The owner confirmed the [full candidate checks](SMOKE_TEST.md#full-candidate-checks) after the fix. See [gopls Final](#gopls-final).

## gopls G2

**dev.59, 2026-12-25.** [Go Project Structure → Analyzers](../README.md#work-with-go) edits project exceptions in the existing Environment draft. Both tables filter by source and state and show the winning setting. [G2 audit](API_AUDIT.md#gopls-g2) covers Staticcheck precedence and observed diagnostic levels.

- Linux amd64, IC-263.7307.200.5, Java 25. Built the plugin ZIP and unfiltered acceptance companion. Go product checks and cliGoGoplsSchemaChecks passed with gopls v0.25.0. Passed 12 BuildTests, 95 ReportTests, Native testGlobalSettingsDraftDoesNotPublish and testAdaptiveNativeFieldLayout.
- Focused U01, U02, U03, U20, U36, U42 and [U43](SMOKE_TEST.md#gopls-g2) passed on Dark 100% and Light 200%. Both reports passed validation for the selected cases. U43 observed SA4000 Warning after saving the project exception with Staticcheck disabled and verified cancellation and restoration.
- Early screenshots could capture the previous table selection. The companion now paints the dialog before capture. At Light 200% the description was below the viewport in a fixed-size window. Dedicated analyzer captures scale the dialog and check that the SA4000 row and warning are visible. U02 and U03 still exercise small windows.
- Windows Host and the full 748-execution matrix remain for CI. Finish typed settings and full acceptance in G3 before [golangci-lint](GOLANGCI_LINT_PLAN.md).

## gopls G1

**dev.58, 2026-12-25.** [Settings → Go → Analyzers](../README.md#work-with-go) reads the installed gopls schema lazily. Search names or descriptions, inspect the server default and edit application overrides in one table. Advanced JSON remains available. The [dev.57 audit](API_AUDIT.md#gopls-settings-audit) and [G1 changes](API_AUDIT.md#gopls-g1) distinguish warning severity from analyzer selection.

- Linux amd64, IC-263.7307.200.5, Java 25. Built the plugin ZIP and the acceptance companion. Passed Go product checks, cliGoGoplsSchemaChecks with the local gopls v0.25.0 fixture (43 options, 248 analyzers, eight hints and eight lenses), 12 BuildTests and 94 ReportTests. Native testGlobalSettingsDraftDoesNotPublish passed, including one-step JSON Undo and lazy initialization.
- The first Light 200% U03 run exposed a collapsed table at 690 × 520 and 540 × 420. The tab now scrolls and reserves a minimum of four table rows. The simultaneous Dark run ended before completing the selected cases. Keep [U42 and the existing settings regressions](SMOKE_TEST.md#gopls-g1).
- U03 passed after the layout change. A later Light 200% U32 run timed out with Welcome selected after main.go opened. The companion now reselects the fixture if needed and checks its document immediately before invoking the registered Configure gopls action. A failed dialog opener propagates its exception.
- Final focused companion runs on Dark 100% and Light 200% passed U01, U03, U32, U34 and U42 with matching report evidence. The unfiltered companion was built separately.
- G2 covers project-level analyzer controls, filters and Staticcheck. G3 covers the rest of the typed settings and full acceptance. The current registry expects 742 executions including Native. Full matrix and Windows results are pending CI. The optional [golangci-lint integration](GOLANGCI_LINT_PLAN.md) follows G3.

## Opt Final

**Opt O1–O3 closed on dev.57, 2026-12-25.** The owner confirmed green acceptance and requested closure. [Escape analysis](../README.md#inspect-escape-analysis), [inlining](../README.md#inspect-inlining) and [assembly](../README.md#inspect-compiler-assembly) are complete. Retain the Host comparisons with the compiler and objdump, I79 and I80, and the I51/I52 and I76–I78 regressions.

The closing registry defines 80 integration and 41 UI cases per profile, plus 10 Native cases. The expected total is 736. The final CI SHA, run IDs and collected reports were not supplied for independent reconciliation. The local results and failed probes below document development only. Release approval is separate.

The closure patch changes documentation only. The [golangci-lint L1–L3 plan](GOLANGCI_LINT_PLAN.md) follows gopls settings. L1 uses an optional locally discovered tool with a separate opt-in. The [gopls settings audit](API_AUDIT.md#gopls-settings-audit) identified missing analyzer controls in that build. No linter integration ships in dev.57.

## 2026-12-24 · dev.57 · Opt O3

[Assembly](../README.md#inspect-compiler-assembly) completed the development scope of [O1–O3](OPT_PLAN.md). [API checks and limits](API_AUDIT.md#opt-o3) and [new scenarios](SMOKE_TEST.md#opt-o3). The following results predate [Opt Final](#opt-final).

- Linux amd64, OpenIDE IC-263.7307.200.5, Java 25, Gradle 9.7.0 and Go 1.27.5. The Go ZIP and regular acceptance companion built, product checks compiled and the Go distribution check passed. ZIP SHA-256 `c3e69bb757b4c8b9c36e4c6fb60500562c8c1351c567b3fe2dcc22dd7511db52`.
- GoOptimizationChecks and cliGoOptimizationChecks passed. The fixture matched the compiler's CALL offset to the difference between the objdump call PC and symbol start. An inlined addition was attributed to its original body inside the caller. Checks covered the original Escape and Inlining paths, an added package member, changed source and flags, a 35,000-row index, missing locations, Windows drive syntax, limits and cancellation. All 123 Python acceptance tests and 20 test_build tests passed.
- The initial I80 probe read an empty symbol model while finding the mode selector after Stop. Guarded the lookup and made model access tolerate an empty list. The first successful screenshots revealed that the package caption still showed -m=2 in Assembly. It now shows -S.
- The focused companion selected only I01, I02, I79 and I80. All four passed on the final ZIP in Linux Dark 100% and Light 200% with no evidence validation errors. The test package showed CALL main.Force at 0x0017. All nine offsets for line 12 matched the control listing in both profiles.
- No full Host, Native or six-profile matrix was run locally. Windows, actual project close and trust revocation during assembly, and full regression acceptance remain unverified. W3 and W4 are unchanged.

## 2026-12-24 · dev.56 · Opt O2

[Inlining](../README.md#inspect-inlining) and Escape use one compiler capture. [Format and navigation limits](API_AUDIT.md#opt-o2) and [regressions](SMOKE_TEST.md#opt-o2). Next is [O3 and full acceptance](OPT_PLAN.md). Trace Final remains the cumulative patch base.

- Linux amd64, OpenIDE IC-263.7307.200.5, Java 25 and Go 1.27.5. The first Kotlin compile exposed recursive type inference for the shared grid. Giving it the explicit JBTable return type resolved it. The Go ZIP built and passed distribution checks. SHA-256 `df2ed958f3318dee6a0a9d37a7f89e9b3ad01bdf16674ad0dce0678b504e8ec7`. Product checks compiled and all 20 test_build unit tests passed.
- GoOptimizationChecks and cliGoOptimizationChecks passed. Compared named declarations and every reported inlined call in the fixture against independent -m=2 output. Covered unused, noinline, over-budget, nested, method, generic and imported calls, an ambiguous symbol, CRLF, Unicode and replacing an input. Kept escape analysis and cancellation checks.
- A temporary Linux Dark 100% probe first queried the table before it became visible. After correcting that wait, it checked name and file filters, empty results, the visible call count, exact call and declaration offsets, switching views, edit invalidation and Rerun. It occupied the I78 slot only in the disposable companion. The standard validator correctly reported missing Trace evidence for that slot. No I78 regression or full GUI pass is claimed. The environment also blocked the separate JCEF helper's socket. The optimization view uses Swing.
- The permanent case registry is unchanged. Full Host, Native and GUI acceptance remain with CI. W3 and W4 remain accepted.

## 2026-12-24 · dev.55 · Opt O1

[Escape analysis](../README.md#inspect-escape-analysis) builds a single package on request and shows compiler decisions and flow locations in Go Optimizations. [Adapter boundaries](API_AUDIT.md#opt-o1) and [regression checks](SMOKE_TEST.md#opt-o1). O2 and O3 remain open. The [full matrix](OPT_PLAN.md) is planned once at the end of O3.

- Linux amd64, OpenIDE IC-263.7307.200.5, Java 25, Gradle 9.7.0 and Go 1.27.5. Both plugin builds and distribution checks passed with the two accepted Kotlin warnings. The Go ZIP SHA-256 is `5244dd8627dd3497a5580e85522220c65e1501b821f2d75b76a5331bc9cf4e20`. Both context menu registrations and the tool window were present in the packaged descriptor.
- GoOptimizationChecks matched escape, move, leak and non-escape positions and messages against independent -m=2 output. A warm rebuild and concurrent main and library builds passed. The program marker was absent. Checks covered changed input, excluded and test-only sources, empty results, compilation errors, invalid headers, truncated logs, size and count limits. A blocking substitute launcher verified cancellation, timeout and staging removal.
- A separate two-module go.work probe with GOFLAGS build tags accepted two Go sources, excluded a third and invalidated the result after the workspace changed. Both linux/amd64 and windows/amd64 targets passed on the Linux host. The Windows host and actual Windows path handling still require CI.
- The independent Linux Gradle check passed with the Delve fixture. The full Host checker requires live Delve evidence. This environment rejected a standalone debug launch with fork/exec operation not permitted. The 24 CI tests and 122 acceptance harness tests passed.
- The first offline Native task lacked test JARs. After dependency resolution, both the initial test run and the offline rerun with the compact toolbar passed all 10 Native tests. The regular acceptance companion built and the modal, focus and geometry self-checks passed.
- Initial focused runs passed behavioral checks but a Light 200% screenshot showed that the control rows left too little room for the tables. The new single toolbar switches between Rerun and Stop. A temporary companion build timed out on a shared Gradle journal lock. The retry used a separate cache.
- With the final Go ZIP and a disposable filtered companion, I01, I02, I07 and I76–I78 passed in Linux Dark 100% and Light 200%. A temporary I78 extension invoked the registered action on a CRLF source containing Cyrillic and a supplementary character. It checked the exact variable and related return offsets, compiler output, search, Stop, Rerun and stale navigation after an edit. Both table viewports had 92 pixels for 40-pixel rows at 200% and 200 pixels for 21-pixel rows at 100%.
- Menu clicks, the save prompt, closing a project and revoking trust during an optimization build remain unverified in the IDE. The permanent case registry is unchanged. These were targeted checks only.

## Trace Final

**Closed for development on dev.54, 2026-12-24, by owner decision.** The owner reported green checks after the Host corrections and requested closure of [T1–T3](TRACE_PLAN.md). Keep [I77 and I78](SMOKE_TEST.md#go-trace-t3), the independent CLI comparisons, I51, I52 and I76 in regression testing.

The registry at closure defines 78 integration and 41 UI cases per profile, plus 10 Native cases. The expected total is 724 across six GUI profiles and Native. The final SHA, run IDs and complete same-revision reports were unavailable for independent reconciliation. The earlier failed run and local results below are retained for diagnosis. Release approval is separate.

Next is [Opt O1–O3](OPT_PLAN.md). Only the [CLI probes](API_AUDIT.md#opt) have run. The closure and planning patch changes documentation only.

## 2026-12-24 · dev.54 · Trace Host checks

Build run 51527470044 on f0ae8f3 packaged both plugins. Both independent Host jobs failed in cliGoTraceChecks. This correction changes only fixtures and documentation. The dev.54 product ZIP and decoder limits are unchanged.

- Ubuntu failed on the concurrent benchmark with a decoder limit. The CI log did not contain the recording. On two Linux CPUs, Go 1.27.5 produced 50,023,572 bytes of parsed output from a 415,347-byte benchmark trace. Repeated runtime.Gosched calls inside runtime.GC from testing.(*B).runN dominated the stacks. The packaged decoder rejected a second 40,136,813-byte output with TraceLimit.
- Only the disposable Host and I77/I78 Go tests set runtime.GOMAXPROCS(1) before tracing. The test and benchmark still launch concurrently in separate processes. Across 50 two-CPU benchmark runs the largest fixed trace was 8,664 bytes. The packaged decoder read 253 events in the sampled result.
- Windows passed a directory containing Ω to the restart JVM as a command argument. The child received '?' and rejected the path. It now resolves its working directory and checks for Ω before reading the trace and four profile origins.
- A local Gradle run then passed, but the Host validator found duplicate timeline evidence. Both cliGoTraceChecks and GoProductChecks ran the pure suite. Only GoProductChecks runs it now. The CLI task runs SDK checks and the validator still requires each marker exactly once.
- Local Linux Gradle Host passed with the Delve fixture. All four Trace markers occurred once. The full Host validator still requires live Delve, unavailable here. The constrained two-CPU CLI run, regular companion build, 24 CI tests and seven selected Dark 100% scenarios including I70 and I76–I78 passed. The report validator accepted the selected cases. The owner subsequently reported green checks on the corrected revision.
- The owner accepted W3 and W4 as platform constraints. Neither blocks release.

## 2026-12-24 · dev.54 · Go Trace T3

[Whole-trace profiles](../README.md#profile-a-trace) and [trace history](../README.md#manage-traces) are implemented. These local results precede the Host corrections and [Trace Final](#trace-final).

- Linux amd64 used IC-263.7307.200.5, Java 25, Gradle 9.7.0 and Go 1.27.5. Product checks and both distribution checks passed. Only W3 and W4 remain in the product build. The packaged Go ZIP SHA-256 is `5e7702245a745fdd0da9b4694fdb8fa4df4623a8bd704ce3a8f6fafcd7d4a467`.
- GoTraceChecks verified counts and nanosecond totals for net, sync, syscall and sched against independent SDK exports and pprof raw output, including an empty net profile. A fresh JVM recovered one trace and all four profile origins. Limits, concurrent saves, damaged entries, cancellation, private input cleanup, separate stderr and cross-kind rejection passed. The Python acceptance and CI suites passed 122 and 24 tests respectively.
- The unfiltered acceptance companion built. After the first geometry invocation lacked a display, modal, focus and geometry checks passed under Xvfb. Native passed 10/10 with no skips. The independent Linux Gradle check passed with the Delve fixture.
- The first focused run used a project beneath an unrelated parent Git directory. Go reported VCS status exit 128 in I76 and the application launch in I77 also failed. Relocating the isolated fixture to /tmp gave 10/10 on Dark 100% without changing Go flags. I78 also passed in the first run.
- With the final ZIP and a case filter in a separate companion, 12/12 selected scenarios passed on Linux Light 200% and 12/12 on Dark 100%. The report validator accepted both sets of I77 and I78 evidence. On Light, the channel wait at calc_test.go line 9 lasted 15,539,968 ns and the whole trace contained 35,884,736 ns of synchronization delay. The Dark values were 15,183,552 and 31,500,992 ns. I41 and U28 observed the recording listeners on trust revocation and project close. I70 and I76 passed on both.
- The regular companion passed I51 and I52 on both profiles. Each case used three fresh OpenIDE JVMs for the seed, restored tabs and empty editor sessions. The validator accepted all four cold reports. These 28 local GUI executions cover two profiles and a subset of the registry.
- This local run did not cover Windows or the full same-SHA matrix. Live Delve rejected launch in GoLiveChecks.controls. A standalone Delve 1.27.2 launch of a disposable binary failed with fork/exec operation not permitted. Keep the existing CI requirement. The Save chooser, deletion confirmation and cancellation during an in-flight SDK call on project close or trust loss still require interactive verification.

## 2026-12-24 · dev.53 · Go Trace T2

[Go Trace](../README.md#explore-a-trace) opens a timeline with processor and goroutine states, runtime ranges, tasks and regions. The [adapter and view](API_AUDIT.md#go-trace-t2) retain both stack types and use the Go Profiles source checks.

- The plugin build and both distribution checks passed with W3 and W4. All 20 build-checker tests passed. The product checks passed again after the test adjustment.
- Go 1.27.5 CLI checks matched the target ID, channel wait, wake time and named region to independently read SDK output. They also checked GC, STW and task intervals. Synthetic checks covered unknown boundaries, nested regions, missing stacks, 100,000 state changes and cancellation.
- A separate 98,340-event trace produced 66 rows. A standalone JVM indexed the initial version in 201 ms. A headless Swing probe painted 80 clipped views and matched the selected middle half to the nanosecond. These are local observations, with no cross-host performance guarantee.
- The temporary IDE scenario initially used testing.T.Context in a Go 1.23 fixture. After using context.Background, nine cases passed on each of Linux Dark 100% and Light 200% (18/18). They checked zoom, switching to Summary, a named region, rapid filters, a channel wait, opening calc_test.go at line 9 and refusing navigation after a file timestamp change. Native passed 10/10 and the unfiltered companion and geometry checks passed.
- The Linux pprof regression reproduced a goroutine sample with no stack. Its weight contributed to the CLI total without a corresponding function row in pprof -top. The test now compares a named leaf, checks the stackless weight separately and checks the total. The saved failing profile passed with the corrected assertions. No pprof cost calculation changed.
- Six additional real pprof runs passed, including a new stackless sample. The independent Linux Gradle check passed with the Go 1.27.5 toolchain and the Delve fixture, without live Delve. Windows and full same-revision acceptance remain for [T3](TRACE_PLAN.md). The temporary scenario does not change the acceptance registry.

## 2026-12-23 · dev.52 · Go Trace T1

[Trace Go](../README.md#trace-go-execution) records one Go Test package or selected files, a benchmark or an opt-in application. The [adapter](API_AUDIT.md#go-trace-t1) supports original-byte export and event summaries. The [next stage](TRACE_PLAN.md) adds timeline and navigation.

- Both plugin distributions passed the build checker with only W3 and W4. All 20 build-checker tests passed. The independent Linux checks with Go 1.27.5 passed without live Delve. GoTraceChecks ran two captures concurrently and checked failing tests, application arguments, import, export, conflicts and cancellation. The Host validator now requires the trace task and its success marker.
- On two local recordings, all event counts by kind agreed with the SDK, 209 and 422 events respectively. Separate probes exercised incompatible output, a long line, excess stdout and stderr, event overflow and a 30-second timeout with child cleanup. No partial event list was accepted.
- A temporary focused companion ran nine cases per profile on Linux Dark 100% and Light 200% (18/18). It exercised native test, benchmark, failed test with exit 1, Go Build, import, event tables and Stop with child exit, staging removal and no extra tab. I70 and I76 passed. The first runner rejected the extra case ID. Both profiles passed after adding it to the temporary registry. Production acceptance counts stay unchanged until T3.
- The unfiltered companion built, geometry and focus checks passed and Native passed 10/10. Windows, the full matrix and manual checks including the Save dialog, project close and trust revocation remain for [T3](SMOKE_TEST.md#go-trace-t1).

## pprof Final

**Closed on dev.51, 2026-12-23.** The owner confirmed a green matrix after the cold startup fix. This closes [P1–P3](HANDOFF.md#go-profiling) for development. The registry at closure defines 10 Native tests and 117 GUI cases per profile across six profiles, or 712 expected executions. The final SHA, run IDs and complete CI reports were unavailable for independent reconciliation.

Keep the [manual checks](SMOKE_TEST.md#go-profiling-p3) and release approval separate. W3 and W4 remain deferred.

## 2026-12-23 · dev.51 · Cold startup fix

The dev.50 Light 100% report on b725653 recorded 116/117 passes. I76 passed. I51 timed out during seed while SDK startup waited for GoLibrarySynchronizer and its worker constructor waited for a model read. The owner reported the other five GUI profiles green. The [fix](API_AUDIT.md#dev51-cold-start) removes the constructor read and retains the existing runner timeouts and phase checks.

- The new bounded first-access check in the heavy native fixture failed on dev.50 with TimeoutException. The identical test passed on dev.51, with all 10 Native cases passing.
- Local Linux amd64 used IC-263.7307.200.5, JDK 25 and Go 1.27.5. Product checks, both distribution checks, the companion build and geometry checks passed. W3 and W4 remain deferred.
- The packaged plugin passed I51 and I52 on Light 100% and Dark 200% with the regular companion. All 12 JVM launches passed cold validation, including the I51 persisted coverage checks. A filtered companion also passed I01, I02, I07, I70, I76, U01, U05 and U25 on both profiles.
- Keep the [startup regression](SMOKE_TEST.md#dev51-startup-regression) in future acceptance runs.

## 2026-12-23 · dev.50 · Go Profiling P3

[Profile management](ARCHITECTURE.md#go-profile-management) adds opt-in Go Build capture through an application-provided output flag, project-local pprof history, signed cost comparisons, export and deletion. The application must write its own binary profile. See the [API audit](API_AUDIT.md#go-profiling-p3) and [checks](SMOKE_TEST.md#go-profiling-p3).

- Local Linux amd64 used OpenIDE IC-263.7307.200.5, JDK 25 and Go 1.27.5. Two independent product builds produced identical Go ZIPs. Both plugin descriptors passed validation. Kotlin emitted only the two deferred W3/W4 diagnostics.
- The independent Linux checks without live Delve passed, including real pprof inputs, a concurrent store test, disk reload, a damaged archive, limits, no-overwrite export and checked metric comparison. The acceptance and CI Python suites passed 121 and 24 tests respectively.
- The full companion and its geometry checks compiled and passed their local self-checks. Native initially lacked eight cached runtime dependencies. Gradle resolved them on the connected run, and the final offline Native run passed 10/10 with no skips. The repository's native XML reader confirmed all ten cases.
- An overloaded trial with four IDEs plus Gradle timed out in Dark 100% I01 while dispatching theme setup on the EDT. Its Light 200% counterpart passed. Two redundant launches from the independent build were stopped. The same ZIP was tested again with at most two IDEs at a time and unchanged timeouts.
- The filtered companion passed 48/48 on the packaged dev.50 plugin. I01, I02, I07, I70, I76, U01, U05 and U25 passed on Dark and Light at 100%, 150% and 200%. Each I76 recorded a native application capture, the expected cumulative delta of −1, byte-identical export and an intact original after deleting the history copy. The history export and delete checks exercised the storage API. The chooser and confirmation dialog require separate checks.
- The dev.50 acceptance failure and its dev.51 fix are recorded above. The expanded I76 keeps the registry at 712 executions. Check the manual items for P1–P3, including IDE restart, file chooser, delete confirmation and comparison metric changes.

## 2026-12-23 · dev.49 · Go Profiling P2

[Visualization](ARCHITECTURE.md#go-profiling) adds Hot Spots, Call Tree, Flame Graph and metric selection. Navigation checks known source paths and the current document. Imported profiles cannot prove that the local file matches the recorded revision. See the [API audit](API_AUDIT.md#go-profiling-p2) and [checks](SMOKE_TEST.md#go-profiling-p2).

- Local Linux amd64 used OpenIDE IC-263.7307.200.5, JDK 25 and Go 1.27.5. All 36 clean product tasks, both ZIP checks, the acceptance companion, geometry checks, 121 acceptance-tool and 24 CI-tool tests passed. The two W3/W4 lifecycle warnings remain.
- Linux checks without live Delve passed, including real CPU, memory, block, mutex and goroutine profiles. The CLI comparison with go tool pprof checks direct and recursive costs.
- A first Light 200% run exposed a clipped data area even though I76 passed. The revised layout shares one toolbar and I76 now checks the actual viewports. On the final packaged plugin a filtered companion passed 8/8 each on Dark 100% and Light 200% (I01, I02, I07, I70, I76, U01, U05, U25). The screenshots show data in all three views. Both reports record recursive flat 0, cumulative 1, four recursive frames, exact navigation to line 22, process exit and staging cleanup. Interactive sorting, zoom and stale source behavior still need the manual checks listed above.
- The extended I76 keeps the total at 712 executions. Windows and live Delve remain for Host CI.

## 2026-12-23 · dev.48 · Go Profiling P1

[Core and execution](ARCHITECTURE.md#go-profiling) adds binary pprof import, a Go Test profiling executor, native test events and session tabs with raw sample totals and Save pprof. See the [API audit](API_AUDIT.md#go-profiling-p1), [checks](SMOKE_TEST.md#go-profiling-p1) and [three-stage plan](HANDOFF.md).

- Local Linux amd64, OpenIDE IC-263.7307.200.5, JDK 25 and Go 1.27.5. All 36 product tasks, both ZIP checks, the acceptance companion, geometry checks, 121 acceptance-tool and 24 CI-tool tests passed. The two W3/W4 lifecycle warnings remain.
- The packaged Go plugin passed eight selected cases each on Dark 100% and 200% using a filtered companion. I01, I02, I07, I70, I76, U01, U05 and U25 passed. I76 recorded the actual CPU and memory tabs, imported a block profile via the background importer and stopped a running test. Both runs passed the trace checks including child exit, staging removal and no extra tab. The file chooser and Save dialog still need operator checks.
- Linux CLI checks passed for CPU, memory, block, mutex and goroutine data. The separate Linux Host run with real Delve failed at GoLiveChecks.controls. A standalone Delve 1.27.2 launch of a disposable binary returned fork/exec operation not permitted in this environment. Host CI remains required. Windows and the full matrix were not run locally.
- The current registry expects 712 executions. Schedule the full same-revision acceptance after P3.

## 2026-12-23 · dev.47 · Coverage Final closed

The owner confirmed a green full acceptance run and closed [Coverage C1–C5](COVERAGE_PLAN.md#final) on dev.47, including R30 and W1–W2. The earlier dev.46 Dark 200% failure remains recorded below. W3 and W4 stay deferred.

The registry defines 10 Native cases and six Linux GUI profiles with 75 Integration and 41 UI cases each. That gives 126 unique cases and 706 expected executions. The final SHA, run IDs and report archives were unavailable for independent reconciliation. Keep [manual observation limits](SMOKE_TEST.md#go-coverage-c5) and release approval separate.

### W1–W2 and local verification

This candidate includes R30. The wizard uses the same native publication call with no visibility suppression. Fresh imports rebuild the caller's task and append one Go initializer. See [SDK evidence](API_AUDIT.md#w1w2--wizard-and-import--2026-12-23) and [checks](SMOKE_TEST.md#w1w2-wizard-and-import).

Local clean Build completed all 36 tasks on IC-263.7307.200.5. Both ZIP descriptors passed validation. Kotlin reported only the two known lifecycle diagnostics in GoLifecycleCoordinator. W3 and W4 remain deferred. The compiler allowlist and CI workflow are unchanged.

Local Linux checks used the packaged dev.47 plugin. A temporary filtered companion passed 13/13 cases on Dark 100% (I01–I03, U01, U09, U11–U14, U26–U28 and U31). Two fresh launches with go.mod and go.work as the respective command-line arguments each passed I01–I03. I02 checked a single native module and all 12 task combinations on each launch. The regular companion passed I51 and I52 on Dark 200% across six fresh JVMs. The 120 acceptance and 24 CI Python tests also passed.

## 2026-12-23 · dev.46 · R30 cold start · included in dev.47

The owner reported five passing GUI profiles on Coverage Final.1. On `3de7cf96a6d052ca607cf9e4d3db57c941793653` Dark 200% passed 115/116, including I51, I70–I75 and U39–U41. Only I52 failed. The restored tabs, both contexts, single initialized gopls and clean exit matched. The Go-only module predicate was true at initial readiness and false in the final observation. The report did not capture the module list or the saved registration. Three local Dark 200% baseline runs passed, so the cause of the original model change remains unconfirmed.

R30 fixes the observation order in the test companion and retains model evidence before the temporary project is removed. No product, SDK, CI warning policy or registry changes. [Cold validation](SMOKE_TEST.md#r30-cold-start) still requires a real Go module after synchronization. The owner confirmed the subsequent full run on dev.47.

Local checks on the pinned SDK include one successful I51 run and two successful I52 runs at Dark 200% with the final companion, 120 acceptance-tool tests, 24 CI-tool tests and the Swing geometry checks. A separate disposable negative control cleared the module registration between seed and tabs while preserving the original .iml and caches. The IDE first exposed the Go module from cache, then exposed zero modules after JPS. I52 rejected the fixture and the storage trace showed the missing registration.

## 2026-12-23 · dev.46 · Coverage Final.1 · Dark 100% rerun pending

The owner reported a successful Build. After aligning the Python CLI limit with the workflow's 2100 seconds, Dark 100% on `fe7d3c63d2d7218b40f92acfc3875a2f3b98857c` ran all 116 cases. Summary and JUnit agree on 73/75 Integration and 39/41 UI, 112 passed, four failed, zero skipped and zero infrastructure errors reported. Both cold cases passed. The supplied ZIP has 147 unreadable screenshot entries. The four failures' screenshots, case records, execution traces and log were readable. This is a partial run only. No same-revision Native report supplied.

- I72 recorded 2/5 statements and exit 0. The IDE omitted both sources and no report became visible. The test trace located zero declarations in the rapidly recreated package. The old setup could accept a previous package observation. Give each case a distinct directory, resolve the three files through VFS and check the matching package graph, content index and byte identity before launch. Await removal after each case. Require the first visible suite to show 2/5. The suspected synchronization race still requires an IDE rerun.
- I74 observed an explicit Stop with exit 137 (SIGKILL), cancellation markers and no complete coverage. Both IDE and report validator now check explicit cancellation and the allowed runner/signal codes 1, 137 and 143 only for Stop. The live-child, staging removal and unchanged-history checks remain mandatory. The old failure occurred before cleanup assertions ran.
- U25 still expected the pre-C2 two-target editor. Require Package, Directory and Files, verify the registered Coverage runner for Files and rejection by Debug. Retain the existing Delve checks.
- U41 queried an absolute location before the native chooser loaded. Resolve the real visible field and populated tree independently of the initial text. Require the exact selected path and reachable OK button for both text and counter-directory imports.

Only the acceptance companion, validation tooling, tests and docs change. All 40 local Gradle tasks passed on the pinned SDK, including the separate companion build. Both plugin ZIPs match the dev.46 baseline byte for byte. CI tooling passed 24 tests and acceptance tooling passed 118 tests. The recorded I74 traces pass the revised trace contract. Real Go 1.27.5 CLI checks verified the eight isolated package names, 40% individual and 60% combined profiles, HTML output and raw counter conversion. Rerun Native and Dark 100% before the six-profile gate. Final still requires 706 executions on one revision.

## 2026-12-22 · dev.46 · Go Coverage C5 candidate

C5 prepares [joint Final acceptance](SMOKE_TEST.md#go-coverage-c5). I70–I75 and U39–U41 require separate raw coverage observations and real native execution or UI evidence; two additional Native methods cover suite registration/serialization and portable/private configuration. Cold single-module coverage history is checked in three independent JVMs. Registry: 126 unique scenarios, 75 Integration + 41 UI per profile, 6 × 116 GUI + 10 Native = **706**; the 650 D5 baseline executions are retained.

- Local build on IC-263.7307.200.5, Java 25 and Gradle 9.7.0 completed all 40 tasks, including Go SDK projection, both ZIPs and the separate companion. Distribution validation accepts only the four known Kotlin warnings; Go ZIP SHA-256 `f925102bc5f2559aed86c2820672e8e5bf2f787c74a639857185356968d31ce3`. Registration, archive contents, licenses and test isolation verified; Remote Tools byte-identical.
- Standalone Linux amd64 Host checks with Go 1.27.5 and a local Delve fixture: all eight Gradle tasks passed. Real test and application coverage in set/count/atomic, CLI rereads, HTML, replace and workspace vendor, atomic race test/build, 100,000 repeated records, 500,001-record rejection, count overflow and cancellation passed. Independent CLI fixture confirms 2/5 Test, 3/5 Build, 5/5 full, 0/5 zero, failed test 2/5 and benchmark/corpus 2/5. Compare no longer sums hit counters just to establish compatibility; verified distinct valid high-count profiles compare without overflow, while overflowing merges remain rejected.
- The owner confirmed the D5 real Delve matrix green on 21 December; no new real Delve run here. The standalone Host log is not the full CI Host gate: with the Delve fixture it lacks live Delve markers required by the CI validator. Windows Host is unexecuted locally; CI requires an installed C compiler for race. No CI workflow dispatch, Native test execution or GUI execution at C5.
- CI tooling passed 24 unit tests and acceptance tooling passed 116 unit tests (including negative evidence validation). Native source compilation against the pinned SDK succeeded. The acceptance companion compiles, but its runtime dialogs, marker behavior, cross-JVM restore and parallel/Stop assertions remain unobserved until Final. The automatic I70–I75/U39–U41 scenarios do not prove every physical Coverage launch entry point, marker click/popover detail, colors, navigation/toolbar option, every scope/policy combination, trust/project close or abnormal exit, and large-project responsiveness; follow the remaining operator observations in the [checklist](SMOKE_TEST.md#go-coverage-c5).
- Next: run Build and both Host, Native, and all six GUI profiles on one revision and reconcile all 706 raw execution records. Use the existing collector. No release or merge approval implied.

## 2026-12-22 · dev.45 · Go Coverage C4 candidate

[Reports and management](COVERAGE_PLAN.md#c4--reports--management) adds native history, suite selection, policy handling, mode and scope settings, filters, import, export and run comparison. See [SDK evidence](API_AUDIT.md#dev45--coverage-c4--2026-12-22) and the [Final checklist](SMOKE_TEST.md#go-coverage-c4). Continue with C5 acceptance preparation.

- Built both distributions and the separate acceptance companion with IC-263.7307.200.5, Java 25 and Gradle 9.7.0. All 39 local tasks executed. Distribution checks accepted four known Kotlin warnings. Verified the Go archive, settings search index, report actions, test isolation and JGraphX license. Go ZIP SHA-256 `ef7007ea447f4d9a8fd8a0dab6814c757cc08277ba59601d06e10293b50d18f3`. Remote Tools is unchanged.
- Linux amd64 standalone checks passed with Go 1.27.5 and a Delve fixture, eight tasks executed. Set, count and atomic test and application profiles matched the 2/4 reference. Go read original and combined profiles with cover -func and generated HTML. Checked raw textfmt conversion, multi-module archive restore, source changes, unverified imports, filters, thresholds, comparison, new misses and file ownership. Named-file selection now includes command-line-arguments after reproducing an empty profile with a module-only pattern.
- Isolated JVM probes verified the empty and populated suite factories, default provider, native XML attributes, registration cleanup safety and coverage color keys. CI tooling passed 24 tests and acceptance tooling passed 114. No live Delve rerun, Windows host, CI dispatch, Native or GUI acceptance. Keep the owner-confirmed D5 matrix baseline and run joint acceptance only after C5.
- Reopening restores the history via workspace metadata. Select saved reports explicitly. The dedicated Go deletion command confirms before deleting the IDE copy. An imported file records source digests at import and remains unverified. It supports individual display and original export. Combining, HTML and comparison require complete verified runs with unchanged project sources. Restore after an actual IDE restart, selection policies and live toolbar behavior still require Final evidence.

## 2026-12-22 · dev.44 · Go Coverage C3 candidate

[Visualization](COVERAGE_PLAN.md#c3--visualization) connects a Go coverage execution to the editor, Project View and the platform Coverage window. [SDK evidence](API_AUDIT.md#dev44--coverage-c3--2026-12-22) and [Final checklist](SMOKE_TEST.md#go-coverage-c3). Proceed to [C4](COVERAGE_PLAN.md#c4--reports--management) with suite management first.

- IC-263.7307.200.5, Java 25 and Gradle 9.7.0. All 39 local tasks executed. Both plugin distributions and the separate acceptance companion built. Distribution validation passed with four known Kotlin warnings. The Go ZIP includes the engine, runner, visualization classes and JGraphX license. It contains no copy of the coverage agent. SHA-256 `70c124d2409e79201098d86b0078c206fbd707e37acc1d2f74468efb01b6d8c4`. Remote Tools is unchanged.
- Linux amd64 standalone check passed with Go 1.27.5 and the Delve fixture. All three Go coverage modes still matched the 2/4 reference. Pure checks cover half-open ranges, function totals, repeated names in different modules, navigation within a line and wraparound across files, stale files, test files and zero denominators. The SDK test verified one-based ProjectData and zero-based editor indices. An isolated JVM probe loaded the engine, runner and empty suite factory and matched the native scheme keys for all three states.
- CI tooling passed 24 tests and acceptance tooling passed 114. No live Delve rerun, Windows host, CI dispatch, Native or GUI acceptance. The owner requested joint acceptance after C5. This build has no live evidence for UI interactions, selection, scheme transitions or tab cleanup.
- The latest requested execution controls display. Only verified project content appears. Incompatible multi-part results stay separate in the console. Function and method rows depend on the running gopls session and a shared 1.5 s symbol request budget. The line projection is bounded to two million line slots. Session profiles are temporary. Saved history, import and report management belong to C4.

## 2026-12-22 · dev.43 · Go Coverage C2 candidate

Run with Coverage now uses the existing executor for Go Test and runnable Go Build. The console reports weighted statement totals. Each process owns its result. [Execution and SDK notes](API_AUDIT.md#dev43--coverage-c2--2026-12-22) and [Final checklist](SMOKE_TEST.md#go-coverage-c2). Next is [C3 visualization](COVERAGE_PLAN.md#c3--visualization), including the platform data extensions and suite projection. C4 covers saved reports.

- IC-263.7307.200.5, Java 25 and Gradle 9.7.0. All 38 local tasks executed, including product checks, both plugin builds and the separate acceptance companion build. Distribution validation passed with the four known Kotlin warnings. Verified the Go ZIP descriptor, execution classes, exclusion of test code and JGraphX license. Go ZIP SHA-256 `d9ed1a9ee9e7ecb417136bbbc4aae0a75a2eb5b0094d46f324169a52f5169bd4`. Remote Tools is byte-identical to the previous distribution.
- Standalone Linux amd64 check passed with Go 1.27.5 and the Delve fixture. Go CLI checks covered named test files, a subtest, benchmark, corpus, failing test, two workspace members, cleanup and filtered application coverage with stdin and exit 7. Both sources still gave 2/4 for set, count and atomic. Separate -race and GOFLAGS -coverpkg examples passed. The pinned GeneralCommandLine and GoNativeInvocationPlan produced matching Go Test and Go Build profiles in a disposable probe. The probe disabled VCS stamping after git status failed in the scratch directory. Product flags are unchanged.
- CI tooling passed 24 tests and acceptance tooling passed 114. No live Delve rerun, Windows host, CI dispatch, Native or GUI acceptance in C2. The joint Final remains after C5. The current checks do not establish live IDE behavior.
- Files includes active Go and cgo sources and only selected test files. Package is appropriate when tests require additional package inputs. Fuzz replays named corpus cases without mutation. Coverage uses private temporary output. Interrupted runs may have no profile.

## 2026-12-22 · Coverage acceptance schedule

The owner confirmed the full Delve D5 matrix passed on 21 December. D5 is complete. Retain the 650 executions as the regression baseline. Keep targeted checks during development and automatic Build and Host on push and PR. The owner requested one joint acceptance after C5, with Build, both Host jobs, Native and all six Integration/UI profiles on one revision.

## 2026-12-22 · dev.42 · Go Coverage C1 candidate

Based on `22c96ac1128ccc5920a520eafd9ed6d367250e87`. [Exact SDK audit](API_AUDIT.md#dev42--coverage-c1--2026-12-22), [profile model and storage design](ARCHITECTURE.md#go-coverage), [C1 checks](SMOKE_TEST.md#go-coverage-c1). No change to IDE Run, Test or Debug behavior. No report history or IDE coverage UI yet.

- Local IC-263.7307.200.5 build executed 35 tasks. Both checks, plugin ZIPs and distribution validation passed with the four known Kotlin warnings. The Go ZIP includes the JGraphX license and C1 classes. SHA-256 `52f76f1e56a8f5abe03f14ea90834de445c45ca0a836e92aaf236f2e43093610`.
- Linux amd64, Go 1.27.5, Java 25 and Gradle 9.7.0. Standalone check passed without the live Delve flag. Both Go Test and Go Build produced matching blocks for set, count and atomic. CLI totals matched 2/3 and 0/1, combined 2/4 (50.0%). The first check expected the opening brace at the start of the first block. The actual Go positions start at the if keyword and include the inner closing brace in the next block. The corrected test checks all three source slices and counts. Module, workspace, replacement, vendor, build tag and ambiguous source tests passed. CI tooling passed 24 tests and acceptance tooling passed 114.
- Keep main instrumented for the Go Build fixture. Restricting instrumentation to the other two packages in the initial isolated experiment left the raw directory empty. The passing fixture filters the two packages during covdata conversion. Check arbitrary user coverpkg combinations separately in C2.
- A separate Delve 1.27.2 check passed adapter loss and stopped at a rejected live launch. Direct dlv exec reported operation not permitted. This local environment restriction concerns the C1 rerun only. No C1 CI dispatch, Native or GUI run. Verify both Host jobs on the final Coverage revision.

## 2026-12-21 · Coverage planned after Delve D5

The owner reported successful Build, partial acceptance and the full D5 matrix after the host fixture fixes. The final SHA and collected report were not supplied for independent reconciliation. Preserve the 650-execution baseline.

The [Coverage plan](COVERAGE_PLAN.md) supersedes the preliminary C0–C7 outline. Implementation has not started. Next is C1, covering the exact SDK audit and shared core for test and application profiles.

## 2026-12-21 · dev.41 · D5 candidate

The owner reported successful D4 acceptance after the fix for constant folding on top of `34ab218`. Its CI artifacts and resulting commit ID were not supplied. The local base is the archived `a385935` with D4 and the host fix reapplied. Only the version, engineering checks and documentation changed in D5.

- [D5 evidence](SMOKE_TEST.md#d5-automated-checks) includes I64–I69, U03, I63 and platform-specific host checks. The first CI target is Build on both hosts plus Native 8 and Dark 100% 107. Final requires 650 executions on one revision.
- A clean build executed 38 tasks including the acceptance companion. Both plugin distributions passed validation with four known SDK warnings. Local `go-tools-0.2.0-dev.41.zip` SHA-256 `97269de75a08ecd0667af73032b2cae87541285ddab26cc24b3c0507b097b5b4`.
- Local IC-263.7307.200.5, Java 25, Go 1.27.5 and Delve 1.27.2 on Linux amd64. Native passed 8/8 with no skipped cases after selecting the native dependency cache. The acceptance validators passed 114 tests and CI tooling passed 24. Host checks passed without the live flag. The IDE fixture programs were also compiled separately. Benchmark, both corpus selectors, stdin and cursor marker outputs matched. The Stop fixture supplied the expected PID and marker and remained running with stdin open.
- The isolated QEMU core passed the expanded checkGoCore through the Kotlin client, including six goroutines, compound locals, expressions, three memory pages, disassembly, two headless connections, nested mappings and detach. The private dump was deleted. A real DAP adapter death was detected. A direct debugger launch failed with operation not permitted. The mandatory live D5 job therefore remains unverified here, including the new Delve CLI dump capture path. The Windows fixture cross-compiled only.
- No D5 CI or GUI result yet. The wider [runtime checklist](SMOKE_TEST.md#d5-runtime-checks) still includes physical watch and tooltip interactions, the actual forwarded tunnel, project closure and trust changes. Neither the partial nor full matrix was dispatched.

## 2026-12-21 · dev.40 · D4 candidate

Based on `a385935`. [Debugger controls](../README.md#debugger-controls), [attach and source paths](../README.md#attach-and-source-paths), input and lifecycle handling. D5 retains [runtime acceptance](SMOKE_TEST.md#d5-runtime-checks) and the Final gate remains 614 executions on one revision.

- Linux amd64, IC-263.7307.200.5, Java 25. Both plugin checks, production ZIPs and the acceptance companion passed the separate build rerun with 38 tasks executed. Distribution validation passed with the four known SDK warnings. Native passed 8/8, with both JUnit suites reconciled and zero skipped cases. The acceptance tooling passed 113 tests and the CI tooling passed 23.
- Go 1.27.5 host checks passed without the live Delve environment variable, including real single-seed replay. Loopback tests covered disconnect without termination, an unresponsive request, loss of connection and input bounds. The first CLI run failed because Git could not identify the scratch parent during VCS stamping. An isolated Git root for temporary fixtures fixed the environment.
- Delve 1.27.2 passed checkGoCore on a disposable QEMU Linux core with six goroutines. A separate probe using the Kotlin client attached twice to the same local multi-client headless Delve on the core. Each time it stopped, resolved main.hold through nested source mappings and received a disconnect acknowledgement. An independent noDebug launch verified stdin before and after startup, Unicode output and EOF. The private dump was removed.
- **Live launch blocked.** The real host main check stopped at a rejected launch. Direct dlv exec reported operation not permitted. The live main/test gate, interactive debugging, live PID and forwarded targets, Windows and IDE UI acceptance remain open. A prior packaging attempt was interrupted under memory pressure. A combined build packaged the plugins and companion but the separate Swing geometry self-test failed to start without an X11 display. Local Xvfb could not create its lock and sockets. No CI dispatch or matrix run.

Local `go-tools-0.2.0-dev.40.zip` SHA-256 `9ac2cb36d8e010a875e98644ab59c1adf4b7d39d954fcb7426505ec7f4a5e208`.

## 2026-12-21 · dev.39 · D3 candidate

[Registers, paged read-only memory, disassembly](../README.md#registers-memory-and-disassembly) and [local core inspection](../README.md#inspect-a-core-dump). I63 now checks register/PC agreement, memory contents and immutable rows before the D2 assignment. The matrix remains 63 Integration + 38 UI on six Linux profiles and 8 Native once, **614 executions**. [Runtime acceptance](SMOKE_TEST.md#delve-acceptance) stays with D5.

- IC-263.7307.200.5 on Linux amd64, Java 25. Both plugins, distribution validation and the acceptance companion passed with 38 tasks executed and the four known Kotlin warnings. Native passed 8/8. Swing geometry, 113 acceptance tooling tests and 23 CI tooling tests passed.
- Host checks used Go 1.27.5. The separate checkGoCore task used Delve 1.27.2 and a private Linux amd64 core generated under QEMU. Six goroutines, the main.hold frame, registers, machine bytes at the PC and the 17-byte sample were verified through the Kotlin DAP client. A separate adapter probe read a string and a 513-byte slice across two page boundaries and navigated both ways in disassembly. No dumps ship with the plugin.
- No CI dispatch, live main/test debugging, Windows check or GUI acceptance run for D3. Native registration and core protocol results do not establish GUI behavior. The local environment denied live debugger launch on the earlier baseline.

Local `go-tools-0.2.0-dev.39.zip` SHA-256 `c0531be6c6d47c26142f07792311755ddfd2bf263e992b0705a07bc90e6ea186`.

## 2026-12-21 · dev.38 · D2 candidate

Function and instruction breakpoints, independent exception filters, session data breakpoints and Set Value. See [usage](../README.md#advanced-breakpoints-and-set-value) and [D5 checks](SMOKE_TEST.md#delve-acceptance). The current gate requires 63 integration and 38 UI cases on each of six Linux profiles and 8 Native cases once, **614 executions**. CI and live D2 acceptance are deferred to D5. No D2 runtime result is inherited from dev.37.

Local Linux amd64 verification on IC-263.7307.200.5 and Java 25 passed both plugin checks, distribution validation, acceptance companion packaging, Swing geometry checks, Native 8/8, 112 acceptance tooling tests and 23 CI tooling tests. The loopback DAP fixture checked assignment and watchpoint requests. Live target behavior, including I63, remains unverified for D2. An intermediate build compiled a changed test against the earlier watchpoint signature. The final rerun executed all 38 tasks and retained the four known Kotlin warnings.

Local `go-tools-0.2.0-dev.38.zip` SHA-256 `1eea78f2741f4c5fc602c9e25cd200fa1a49480c04f1a8602f05dfbf3093c126`.

## 2026-12-21 · dev.37 · Dark 100% rerun on `01c41ff777cffa47237314d196fe4cce0f7b3d16`

Build 50780505369 passed, including real Delve main and test on Ubuntu and Windows. Native passed 8/8. Linux Dark 100% passed 100/100, including I50 and U02. I61 and I62 reported five and six stacks, x=41 then 42 and exit 0. The supplied archive covers a single profile. The earlier failed run and local limitations are retained below.

## 2026-12-21 · Dark 100% on `4339eeb` · rerun required

The supplied Integration/UI summary reports **98/100**, two failures, zero skipped and zero infrastructure errors. I61 and I62 both stopped at line 5 with x=41, stepped to line 6 with x=42, wrote 42 and exited with code 0. They reported five and six stacks respectively. The I61 breakpoint image still showed the previous editor. The supplied ZIP has 187 unreadable screenshot entries. JSON records and logs were readable. This is partial Linux evidence only.

- I50 rejected the ambiguous build with exit 1 and no execution marker. The recorded console was empty. The late listener could miss a fast failure. Capture output before startNotify and retain all original marker checks.
- U02 showed stale observations despite a resolved toolchain. Package loading for debugtest was still visible during the modal dialog. Wait for automatic synchronization after deleting each debug package and require a current idle graph before opening Settings.
- The correction affects only the acceptance companion and documentation. Repeat the same partial profile before the full matrix. Build and Native results for this revision were not included.

## 2026-12-21 · dev.37 · Delve candidate, acceptance open

Go Tools `0.2.0-dev.37` starts from `7adb79e`. Target OpenIDE `IC-263.7307.200.5`, Java 25. [Debug instructions](../README.md#debug-go-with-delve) · [Acceptance procedure](SMOKE_TEST.md#delve-acceptance).

| Check | Local Linux amd64 result |
|---|---|
| Product and packaging | Both plugin checks and ZIP builds passed on the pinned SDK. The acceptance companion built separately. Distribution checks passed with the four known Kotlin diagnostics. |
| Native | 8/8 passed. The report reconciled both JUnit suites with no skipped cases or infrastructure errors. Includes Debug runner selection and breakpoint registration. |
| Host and tooling | Go 1.27.5 CLI checks, DAP framing, loopback protocol and argument selection passed independently of real launch. 112 acceptance tooling tests and 23 CI tooling tests passed. The CI fixture installed Delve 1.27.2 and verified its version. |
| Real DAP | **Blocked at launch.** Delve started and answered initialize, then rejected launch. Direct `dlv exec` on a minimal Go program also failed with `fork/exec … operation not permitted`. No live breakpoint, stepping, attach or exit result is claimed. The host gate still requires real main and test runs. |
| Remaining checks | Windows host and the six graphical profiles have not run here. I61/I62, U25, I44/I50 and the manual attach checks remain open. No R29 pass counts carry over. |

Local distribution `go-tools-0.2.0-dev.37.zip` · SHA-256 `187494e6e4e5f9e6766dc078a9192bd2d36e914673fe5a6d052b12d629974056`.

Full acceptance requires Build with both host jobs and **608 executions** on one revision. Six Linux profiles each run 62 integration and 38 UI scenarios, plus 8 Native checks once. The tooling tests above are separate.

Debug covers runnable builds, one test or benchmark package, binaries, PID attach and a trusted loopback connection to headless Delve. Remote transport and tunnel setup remain external. Single-client disconnect can terminate a server-launched process. Debug supports Go line breakpoints with conditions and non-suspending logpoints. Function, data and instruction breakpoints, registers, disassembly, core dumps, interactive stdin, recursive or sharded tests and fuzz debugging remain outside this candidate.

## Historical baseline · R29

**2026-12-18 · R29 closed · Final.6.1 passed 595/595**

Go Tools `0.2.0-dev.36.2.4` targets OpenIDE `IC-263.7307.200.5` on Java 25. Final.6.1 changes only CI and documentation. The U10 companion inspects the preview in one Swing dispatch. The Linux GUI build can recover from one Maven Central rate limit before IDE startup. See [procedure](SMOKE_TEST.md).

## Accepted revision

`2755517f8389174aa0656b0f2d67f146125f4f45` · [R29 decisions](R29_CORRECTION_PLAN.md). All three workflows used this commit. Replaying `tools/acceptance/final_r28.py` against the extracted evidence reproduced the supplied summary exactly. No results were carried over.

| Workflow | Evidence |
|---|---|
| [Build 50316712398](https://github.com/LampaTorsherov/openide-tools/actions/runs/50316712398) | Plugin build and both host jobs (Ubuntu, Windows) passed. Four [known diagnostics](API.md) in the plugin build. |
| [Native 50316723555](https://github.com/LampaTorsherov/openide-tools/actions/runs/50316723555) | 7/7 |
| [Integration/UI 50316729977](https://github.com/LampaTorsherov/openide-tools/actions/runs/50316729977) | Linux amd64, Dark and Light at 100%, 150% and 200%. Each ran 60/60 integration and 38/38 UI cases. The matrix gate passed with 588 passes, zero failures and zero missing cases. |

The registry covers 105 distinct scenarios. The six GUI profiles and Native account for 595 executions. No GUI job needed the Maven Central retry. Recovery from HTTP 429 remains covered by isolated tests.

**Distribution** · `go-tools-0.2.0-dev.36.2.4.zip` from Build 50316712398. SHA-256 `199732653e0ac8bfc972309eb4681732175f7f8959179f898eadf461cc9580f0`. Verified the descriptor, action classes, absence of engineering and acceptance classes, JGraphX 4.2.2 and its bundled license against source. Comparing uncompressed JAR entries with Final.6 found only a manifest change.

### Review findings

- U10 recorded one press, release and action for each of eight clicks per profile. All six workspace traces preserved the original state on cancel, restored it on undo, reapplied the replacement on redo and returned to the original state on removal.
- Sampled the [visual checklist](SMOKE_TEST.md#visual-review) across all six profiles from 4,524 screenshots. Reviewed I04 startup, I44/I50 gutter markers and menus, SM results, I58 usages, both I39 graphs, Project Structure, Settings, package and SDK selection, Run configurations and U10 diffs. The Directory label fits both 150% themes. No blocking overlap was observed in the sample.
- All 12 I39 searches started below 1.0x, restored 1.0x and selected a fully visible dependency at v1.0.0 for modules or v1.2.0 for workspaces. In I58 the native usage view distinguished same-line offsets, excluded and restored a result and found the new reference on rerun.
- Scanned six main and 36 cold-start `idea.log` files. No ERROR or SEVERE records, invalid roots, auto-dispose warnings, missing content IDs, project-parent warnings or resolution timing messages. The previous JreHiDpiUtil and malformed LSP response events did not recur. All six I04 traces had one gopls client.
- gopls reported missing metadata during I24 (29 matching lines), I27 (61), I54 (46) and U23 (26). These fixtures change manifest compatibility, workspace membership or resolution state. No matches occurred in I44. Workspace loading messages were confined to I23 and I29 during module transitions. The scenarios passed. Counts include repeated log and exception lines. Keep these diagnostics visible.

## Earlier evidence · Final.6

`47f57cebebea34701b637541c8e5812f2d8b85ec` · **incomplete**. Independent reconciliation matched the collected summary. The final gate credited 0/595 because the matrix was incomplete.

| Run | Evidence |
|---|---|
| Build 50303893003 | Build, Ubuntu and Windows passed. Four expected warnings. Checked the Go Tools ZIP, plugin descriptor, packaged classes, JGraphX 4.2.2 and matching license text. |
| Native 50303904326 | 7/7 |
| Integration/UI 50303910475 | 489 passed, 1 failed, 98 not run. Dark 100% and all Light profiles passed 98/98 each. |
| Dark 150% | 97/98. U10 recorded one press, release and action on Remove selected. The desktop capture shows the deletion preview. The companion timed out in `edt` inside `awaitWorkspacePreview` before confirming removal. |
| Dark 200% | Maven Central returned HTTP 429 for the JGraphX POM on the compile classpath. The IDE never started. |

Sampled I44/I50 gutter states and menus, I39 diagrams and U02/U03/U04/U05/U08/U15/U36 forms in the five started profiles. Directory fits in both 150% themes. All ten I39 search traces show 1.0x and the expected dependency (module v1.0.0, workspace v1.2.0).

Review two SEVERE events on the next run. Dark 150% logged JreHiDpiUtil during platform startup. Light 100% logged a truncated LSP response immediately after gopls shutdown began in I31. I31 passed. Missing package metadata occurred in I24, I27, I39, I54 and U23, with none in I44. No logging filters added.

## Earlier evidence · Final.5.1

`7005c8845bcf9ae29215366f01094f3fabb50f82` (Final.5.1)

| Run | Evidence |
|---|---|
| Build 50298494057 | Both distribution checks passed. Ubuntu and Windows host jobs passed with zero Kotlin warnings. The plugin build retained the four [pinned warnings](API.md). |
| Native 50298496580 | 7/7. Raw JUnit and runner evidence agreed with the summary. |
| Integration/UI 50298502286 | Linux amd64, Islands Dark 100%, 60/60 integration and 38/38 UI. No missing cases or infrastructure errors. All 98 records passed independent aggregation. |
| Full GUI matrix | Skipped in this partial run. The other five profiles need evidence on the final revision. |

I04 finished before the delayed Pro offer appeared. The bootstrap declined the offer. Its Swing checks and the companion geometry tests passed. This run did not reproduce the original overlap. I58 passed with no SEVERE records in idea.log. Missing gopls metadata appeared in I24, I27, I54 and U23 during manifest, workspace and notification scenarios. No such entry occurred in I44.

The supplied Dark 100% report contains 654 screenshots. Sample review covered the I04 editor, I44/I50 Run menus and result icons, both I39 graph searches and the U05 test configuration. The Directory label fits at 100%. The final review above covers fractional scaling.

## Coverage limits and release scope

R29 closes the agreed corrective scope. The original 92-row R28 traceability plan and release approval have separate criteria.

- Scoped test results have detached persistence checks. A full IDE restart, changes to other package inputs and the exact gopls initialization race have limited coverage.
- Native settings pages have rendering evidence. Automatic formatting and import optimization on save, alternate usage groupings, every Project View action and arbitrary third-party file types have incomplete runtime coverage.
- The module diagram has versioned requirement edges, bounded layout and search. Exact visual equivalence with GoLand and live theme switching remain unverified.
- Linux GUI coverage does not establish Windows or macOS GUI behavior. Delve UI, coverage, profiling, trace, lint and Remote Tools remain separate work.

[Previous checkpoints and evidence](history/STATUS-through-R29-Final-5-1.md) include the original R28 baseline and earlier partial runs. Their results do not count towards Final.6.1.
