# Go Tools acceptance in GitHub Actions

## dev.110 B10

- Push once, then use the new successful Build for Native, Platform Check and the full matrix. Require six fresh 126-case runs plus 10 Native tests. Keep all failures for comparison with dev.109.
- Check [IDEA OSS acquisition](#b21-manual-workflow). For the first cache miss verify the save step. On a later hit verify the same digest, a new extraction and both fresh Plugin Verifier reports. A hit cannot replace either verdict.

- I29 must switch A from LOCAL to VENDOR, reject inconsistent metadata, recover and switch back. Require all ten execution traces, the same B editor, each reconciled client transition and the previous process exit.
- I54 must reject the module outside use, resolve it when included and report it outside again after removal. Keep both policy transitions, all three executions and cleanup.
- On a timeout compare the *-graph-failure.json file observations, startRevision, revision, pending, current, contexts and projection before attributing the failure. For I29 also inspect the B3.4 process and event trace. No manual sync or second write.

- I20 Light 2.0 must show the requested hierarchy title and exact rendered edge after at most one direction click. Check the original, reopened and edited call trees. The protocol result and presence of a toolbar alone are insufficient.
- I20 Dark 1.0 must reject the stale B7 preview, preserve the later caller edit, then restore both original documents and the clean caller on disk before fresh preview. If restoration fails, inspect sourceOriginal, callerOriginal, callerUnsaved and callerDiskOriginal in the B7 failure trace. Continue through Apply, one Undo, Go test and context transitions on success.

- For I13 require the exact import-only reversal in the primary project. After Save All verify both dirty files and their clean repeats before one Undo. If the IDE prompts, require the same run's OK click trace and closure. Without a prompt require a document event in either file or newly available Redo. Never repeat the shortcut.
- Accept either fixture import block with one, three or four spaces after return. Accept mode.go at its initial, entered or formatted value. Reject unrelated changes. Continue through project formatting and both Commit Checks.

- In I57 inspect physical Cancel and the rapid trust trace separately. Keep immediate link release after the two events. A nonzero tool exit, even 137, fails if the preparation or parent marker exists. Require one completion, a dead helper, one parent rejection and zero parent starts. The new stoppingOnReturn observation describes the outer handler only.
- Check I40 Build, Test and Tool, I41, I47 and U28 alongside I57. Keep explicit Stop, project isolation, Attach and the existing native process policy. Verify all six profiles on one candidate.

- Check I46 across the dependency move and verify no Go Tools error during shutdown. An attributed error must fail a profile even when all scenarios passed. GitHub Summary must identify the log and line.
- For I42 check that cleanup retires the nested module while its directory exists. For I76 and I78 check focus and all chart hit points with notifications active. For I44 require both test sources in the current package before the first launch, then exact declaration and SM navigation locations.
- For U09 at 2.0 verify that Detect is fully visible on the explicit SDK page before and after any horizontal movement. The main page must fit without initial scrolling. Test the transition between one and two action rows.

- Check I13 and U46 on both themes at 2.0, including U46 without Problems. Require each requested Actions on Save state and its persistence. Retain the independent save and commit evidence. Either native formatting outcome after Undo/Redo remains valid.
- For U09 at 1.5 and 2.0 check initial and subsequent pages, the SDK selector, both full-size actions, the last help line and the advanced dialog. Resize narrow, wide and narrow again. Verify keyboard navigation and native scrolling. For U11 require visible wrapped feedback, correct focus and recovery. No change to the validator or official scenario counts.

- In I13 distinguish selection from inclusion. When message.go is unchecked, require the focused Commit tree with that one visible row selected before one Space press. A checked file requires no keypress. Verify the actual checkbox, then the draft and both native checks. On failure inspect the message.go inclusion wait and save-action-failure image before attributing the result to an import or format handler.

- After push use `bash tools/acceptance/r29-final-6-ci.sh integration` for Dark 1.0 Integration only. Resume with `integration-wait`. Require 80/80 including I19, I20 and both cold starts. Verify the candidate digest against Build. Partial evidence never counts towards the final matrix.
- GoDecorationChecks covers a late stop after replacement, an ordinary stop before replacement, duplicate stops and separate projects. Verify that a real edit or current session stop invalidates a prior snapshot. For I20 inspect the first jump from R28Contract to R28Implementation and the return jump before checking both usage targets.

- For the full run after push use `bash tools/acceptance/r29-final-6-ci.sh run` once. Wait for all six profiles, Native and both platforms. Check I51 and I52 case records and the cold candidate identity in every profile.
- I20 requires forward, reverse and usages in order. Verify native choosers with one, one and two rows respectively, Enter and the actual target offset each time. If a step fails, inspect the matching failure PNG and JSON for dispatch, editor focus, client, revisions and popup list sizes before cleanup.
- U09 retains the unscrolled initial view. If a later page needs horizontal scrolling, compare its before-scroll image with the final capture and check rightClipBefore and scrollX. All controls must be fully visible together.

### Focused checks

- I13 starts commitFormat with correct imports and three spaces after return. Enable only Reformat code. Accept formatted with the exact corrected document and file and increased edit and write counters. Accept unchanged only when the entire snapshot including stamp and counters is identical and the run-scoped workflow log shows ReformatBeforeCheckinHandler followed by another native check.
- Change only the import block, save and run commitImports with only Optimize imports. Require a new edit and disk write, removal of os, addition of fmt, exact import groups and the return line observed in commitFormat. Both Actions on Save stay disabled.
- On failure look for GO ACCEPTANCE I13 followed by commitFormat or commitImports in the job log. Inspect the case error, save-progress.json, save-action-failure screenshot and idea.log in the report. Missing debug output cannot establish whether a provider ran.
- I20 must record only use.go in openSources for all six transitions. Require the client replacement, source set, toolchain, diagnostics, declaration and restoration checks. Inspect idea.log for failures during native document synchronization.

- In I13 verify that the disposable save-probe has its own user.name and user.email before opening the IDE. Leave global Git settings untouched. Require final disk bytes to match the observed formatting outcome and corrected imports. Keep the original index, no refs and no remotes.
- In I20 verify package rename evidence on three documents. A single directory rename or two file renames with an optional final directory deletion are supported. The Host probe validates the exact paths, operations and resulting code. Require no infrastructure errors.

In I13 and I20 check history in the secondary project. Send exactly one native Undo shortcut. If the IDE requests confirmation, require a new modal owned by that frame with the expected Undo message and OK and Cancel buttons. Require the exact refactoring reversal in I20. In I13 verify delivery independently from the post-save formatting state. Either formatting outcome remains valid.

In I20 inspect the b7-cancel, b7-stale and b7-apply click traces. Require a real press, release and action on each button, rejection after a caller edit, both files changed on fresh Apply, one Undo restoring both originals and a passing Go test on the changed copy. On failure check the B7 screenshot and JSON captured before cleanup.

- In I13 require message.go included and a nonempty message before Vcs.RunCommitChecks. Require the corrected imports and the observed body to match the file on disk. Verify the private Git index, empty refs and lack of remotes after closing the fixture.
- In I20 verify the selected hierarchy direction and B62Root to B62Target after the edit, with no B62Branch edge.
- Repeat I23 manifest removal, I39 vendor restoration and I43 automatic HTTP 503. Keep the automatic path independent of manual refresh. On timeout inspect the phase-specific graph-failure JSON before comparing the IDE logs.

- I11 requires both len! and last! in gopls and two distinct native choices. Select len! and press Enter once. Check the entire document. On failure inspect the postfix screenshot and JSON for server labels, native lookup keys and the selected row.
- I13 requires clean unformatted mode.go and lib/value.go on disk with both Actions on Save disabled. Compare prepared and final snapshots in the project trace. Require fresh edits and writes for both. On failure inspect filesAtFailure in the save progress trace.
- I20 requires B61Contract under B61Worker in the rendered supertype tree. On failure compare initialTitle, title, rows, controls and protocol in the hierarchy trace.

Check I11 gofn, goif and goerr with one Tab per expansion. If expansion fails, inspect the scratch screenshot and JSON before cleanup. I13 must verify root and nested text, save both to disk, then run commit checks without committing. In I20 require the old hierarchy component to disappear and the manager to have no open or selected content. Keep the same gopls client across cancellation and reopening.

For a separate diagnostic run after push to dev use `bash tools/acceptance/r29-final-6-ci.sh dark` once. It verifies Build and dispatches only suite all at Dark 1.0. Use `dark-wait` after dispatch to resume collection without launching a run. Check the candidate manifest and all 126 cases, including I40 output hashes, I41 client identities and PID retirement, I57 blocked parent, U45 with an existing root workspace, and U46 with and without Problems. Require zero infrastructure errors, including I19. Confirm I11 scratch isolation, I13 root and nested edits, I20 rendered edges, I44 literal names, U03 tab reachability and U09 native selector size. For the final run use `run` from the unchanged checkout. The focused archive never contributes to the six-profile gate.

Use [CI lanes](#ci-lanes) and [targeted runs](#targeted-runs) for development. Reserve [full candidate checks](#full-candidate-checks) for B10. See [current evidence](STATUS.md), [the plan](PLAN.md) and [failure diagnosis](../tools/acceptance/README.md#r28-g-lessons). Sections named after features describe regression checks, independent of their original delivery order.

## Editor and UI contracts

- I12 must keep the exact user edit through Undo and Redo. Accept either `WITH_FORMATTING` or `WITHOUT_FORMATTING`. Check ordinary typing, full-file formatting and repeating the formatter independently. No required standalone Redo entry for an undo-transparent format. U10 still requires the actual replacement on Redo.
- C18-09 uses active Go sources and explicitly selected test files in Files. Compare a selected helper test with Package. Check saved configurations, reruns and Coverage.
- Compare screenshots with geometry, active component identity and action results. Use the [U09 geometry checks](#b41-wizard-sdk-controls) for the main wizard and Advanced. Use the [U11 rejection checks](#b42-wizard-validation) for focus and correction.
- Review [compact settings and failure reasons](#b43-compact-settings), keyboard access in U20–22 and focus in I76/I78. Check Save and Save All against disk. Opening the settings page does not establish save behavior.

## B8 execution and debugging

Collect separate Linux Host, Windows Host, OpenIDE and IDEA OSS results in B10. Keep the current product ZIP and the exact build identity with each observation.

| Check | Expected observation |
|---|---|
| Host C18-09, I31, I62, I70, U25 | Compare Run, Coverage and Debug. Omit helper_test.go and require a compile failure. Add it and observe the selected subtest without its sibling file. Package sees both. Compare Coverage with the equivalent Go CLI. Debug must stop at the selected test with the correct frame. |
| I07–09, I31–37, I50, I56–57, U04–06, U16–19 | Verify targets, cwd, macros, local overrides, cross-build, concurrent runs and exit. A failed compile must leave the prior output untouched and never launch it. Check one Build action and no duplicate launches. |
| I44, single-module cold starts | Observe the actual installed test, benchmark and Example gutters, SM selection, failed reruns and package isolation. Check Files, pattern, local binding and count in both reopened JVMs. Verify optional native auto-test only if offered, first disabled and then explicitly enabled. |
| I50 | Switch source to test and back. Inspect both chooser directions in a larger package. Opening and Cancel must leave no marker. Confirm the exact directive and check one exit and one marker on line 4. Reject repeated directives, changed buffers and untrusted projects. |
| I61–69, I70–75, U37 | Check launch, step, stop, stdin, evaluation, assignment, breakpoint conditions, benchmark and corpus. Compare known inputs with Run mutation. Inspect pprof label visibility off and on with a disposable worker. |
| Delve Host | Inspect the capability flags per target. Check watches on two frames, worker label, logpoint, function, instruction, data, panic and fatal paths. Keep the Windows data breakpoint exclusion. Only attach to owned children. PID detach preserves the child. Reconnect to the local headless endpoint with mapped sources and clean up. Check a disposable Linux core and deletion. |

Do not include dumps, environment values, memory, label values or expression results in exported evidence. Record availability separately for native auto-test and structured label grouping. A displayed thread name alone cannot establish a group.

## B7 refactoring and generation

In B10 retain both Host artifacts, the I20 traces, screenshot and raw logs. Compare the same plugin ZIP separately on the two authorized products. No new scenario IDs. The registered I20 scenario still includes navigation, hierarchies and context changes.

The two [package probes](../tools/ci/b7_package.py) use a short-lived, isolated gopls stdio session on Host only. Require both package declarations, the caller and exactly the intended moves before testing the edited copy. The original module must stay unchanged. Compare diff with proposedDiff. BLOCKED_DESTINATION is a host refusal to overwrite the occupied directory. BLOCKED_DUPLICATE records a rejected generated copy with the exact duplicate declaration compiler error. Neither status demonstrates working server conflict handling. Inspect stderr, testError and error on failures. Do not promote any of these results to IDE evidence.

1. Inspect `host-b7.json` for Linux and Windows. The [Host script](../tools/ci/check_refactoring.py) uses the pinned gopls binary in a fresh disposable module per operation under RUNNER_TEMP. Compare 21 selection cases plus 11 additional cases. Check both relative file names and actual edits, including comments and imports. TESTED requires the expected change and successful go test. REJECTED requires unchanged inputs and a recognized refusal. A partial write, unrecognized error or unexpected scope fails the check. NOT_OFFERED, UNSUPPORTED and DIALOG_UNTESTED provide no positive acceptance. Inspect them independently even if the job passed.
2. I20 uses the same gopls client as navigation. Compare `I20-editor-relation-navigation-b7.json` to [the selections](../tools/acceptance/refactoring_fixtures.py). Each query has an invalid control in the leading comment. Empty offers leave the operation open. Separate direct edits, resolved data, commands and disabled or mixed forms. Inspect the exact menu labels observed at the first parameter. The Refactor quick list, Generate and Alt+Enter are sampled on this selection only. NO_SHORTCUT or NOT_OBSERVED needs manual examination. A command ID does not demonstrate execution.
3. Check the preview screenshot against both originals. Cancel, then edit the other document while the second preview is open. Apply must leave the later edit intact. The third preview must update the signature and the external call exactly once. Compare both buffers after one Undo. The companion runs go test on a copy of the edited buffers. The launcher verifies the original inputs after closing. On failure inspect the partial -b7-progress.json and first failure screenshot.
4. On each IDE complete the table below using the same disposable inputs. For each applicable row record the original and invalid selection, actual menu, offered kind, title, resolution, command, any form, preview, changed files and test exit. Check Cancel before writing, an intervening edit, a naming conflict where applicable, one Undo of the whole change and an untouched neighboring file. Require preview before destructive or cross-file edits. Stop before executing a command if its side effects cannot be safely reviewed. Distinguish omitted input, client limitation, rejected request and transport failure. Use anonymized fixture data only.

| Operation | Evidence to compare |
|---|---|
| Rename symbol and package | I20 requests edits for Combine and calc. A package needs resource rename and import changes. On Host compare Joined and maths with Occupied and taken. Verify native Rename independently, including cross-package Undo. |
| Extract and Inline | Function, receiver method, expression, call and local variable. Inspect retained comments and scope. Test extraction to a new file independently of interactive Move. |
| Parameters and rewrites | Move first right and second left, remove spare. Check caller arguments, fill struct and switch, invert if, quote, split and join. Use the broken return diagnostic for quick fixes. No full Change Signature claim. |
| Generation | Compare Double, Data.Value, a pre-existing test and TestDouble collision. Preserve existing tests. Compare a missing Read method suggested by a diagnostic with choosing an interface. Exercise search, invalid input, cancellation and server refusal only if a form is actually supported. Keep the ordinary file template separate. |
| Tags | Compare default add and remove with explicit tag and case choices. Verify unselected fields. Record form support independently. |
| Move | Compare the actual interactive action with move_decl on Host. Move Score within calc and to dest, verify Total, Twice, bonus and imports. Repeat with a pre-existing Score. Never use CLI direct writes on the project as an IDE fallback. |


## B2.4 compatibility checks

Use one [Build ZIP](#b23-one-build-zip) on its matching checkout and the [manual platform workflow](#b21-manual-workflow). The [contract](../tools/ci/go_contract.py) requires `io.github.lampatorsherov.go.tools`, the version declared in the checkout and exactly `263.7307.200.5` through `263.*`. Removing or weakening any of platform, XDebugger, Coverage, LSP or testRunner must fail even on an IDE that provides the dependency. Check the [three conditional XML files and registrations](API_AUDIT.md#b24-descriptor-and-target-checks) in the descriptor JAR.

Read each target in `verification/summary.json` separately. A package failure records `contractError` before either Verifier invocation. Preserve incomplete reports.

| Field | Required interpretation |
|---|---|
| `loadPrerequisites` | PASS means the build range and five mandatory dependencies match product metadata. FAIL skips Verifier for this target. NOT_CHECKED indicates an input problem. |
| `featurePrerequisites` | Require both `textMate` and `wizardJava` for full static readiness. Missing either allows a Verifier result but blocks the aggregate pass. |
| `optionalAbsent` | Problems View may be absent. Java and TextMate remain optional for plugin loading. |
| `verifierStatus`, `verdict` | Require PASS and a compatible raw verdict for each target. Check individual findings separately. |
| `runtime` | Always NOT_RUN in the static report. In separate authorized B10 profiles check the wizard, Java actions, Go file ownership and the lint window with Problems View disabled. |

The final collector recalculates these prerequisites from each product-info.json and checks the raw verdicts. For local regression checks run both Python suites. They use synthetic plugin archives and simulated external commands.

```bash
python3 -B -m unittest discover -s tools/ci -v &&
python3 -B -m unittest discover -s tools/acceptance -v
```

## B2.3 one Build ZIP

Choose a successful push or manual Build of the exact commit in this repository. Copy these values from **Go Tools acceptance inputs** in its job summary to every manual GUI and platform run. The same values are saved in `plugin-build-reports/go-candidate.json`.

| Dispatch field | Manifest field | Meaning |
|---|---|---|
| `build_run_id` | `runId` | Build workflow run |
| `artifact_id` | `artifactId` | Published go-tools artifact within that run |
| `plugin_sha256` | `pluginSha256` | SHA-256 of the inner installable ZIP |

The downloader checks the commit, run, artifact and GitHub archive digest before comparing the inner ZIP hash. A retry with a different ID or different bytes requires a new selection. The GUI jobs compile the companion against the same checkout and never package a product ZIP. The Windows desktop investigation uses the same inputs. Host and Native continue to check the source revision.

For a targeted Linux `all` or `integration` run, compare the main `go-candidate.json` and both `cold-starts/<case>/go-candidate.json` files to Build. Each installation is hashed before extraction. The seed and two restarts reuse that installation. UI-only needs just the main record. Check `targets.openide.pluginSha256` and `targets.idea.pluginSha256` in the platform report. Keep the original ZIP for both authorized B10 profiles and record its SHA-256 again immediately before each installation.

For a negative check use an extracted copy of the reports. Replace only the I52 hash in Light 150% with the digest of a repacked ZIP of the same version. Run the [final validator](#verify-evidence). Require a profile-specific mismatch and zero validated executions. Never alter the source evidence.

## B2.2 distribution checks

The existing Build job runs [check_build.py](../tools/ci/check_build.py) before publishing either ZIP. Inspect the task log and both `Checked distribution` lines. Require one ZIP per module and one descriptor JAR per ZIP.

- Compare every class entry in the plugin JAR with the relative JVM class paths in `build/classes/*/main`. Bytecode instrumentation may change class bytes. Reject missing or extra classes and overlap with non-main outputs anywhere in the distribution. Go Build requires productChecks. Include test and acceptanceChecks when compiled in the same workspace. The manual Native and GUI workflows stay separate.
- Check GoMixedNativeAuditTest, GoCoverageProjectionTest and nested classes, fixtures, acceptance and engineering code. Keep production Go Test classes. Remote Tools requires its own platform dependency and both registered diagnostics.
- Match `META-INF/LICENSE.md` in the descriptor JAR to the checkout for each plugin. Match `META-INF/licenses/jgraphx.txt` and `icons/NOTICE.txt` for Go. Duplicate entries and copies only in another JAR cannot satisfy these checks.
- For Go, `goGraphReference` stages the resolved compile dependency in `build/packaging-reference/`. Build compares the packaged `jgraphx-4.2.2.jar` byte for byte. Standalone ZIP checks verify the library name, integrity and four used classes. They cannot repeat compilation comparisons without the build directory.
- The [collector](../tools/acceptance/r29-final-6-ci.sh) downloads both distributions from the selected Build. The final validator checks both archives against the matching checkout. Missing or malformed distributions prevent a pass.

## JetBrains Platform check

This check is separate from the default Build workflow. Use one inner Go Tools ZIP for both products. Record its SHA-256 before installation, the Build run and artifact IDs and the actual product builds. A positive static verdict alone cannot establish runtime behavior. Never transfer disposable agreement authorization between products.

### B2.1 manual workflow

Once [go-platform.yml](../.github/workflows/go-platform.yml) is on the [default branch](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#workflow_dispatch), select **Actions → Go Tools platform check → Run workflow**. Choose a ref at the same commit as a successful push or manual Build in this repository. Enter the [three Build inputs](#b23-one-build-zip). Keep `idea_version=2026.3.2` for the first check. An alternative numbered 2026.3 release must have an official `idea/` tag. The job looks up the single unexpired `go-tools` artifact and records its ID. It never rebuilds the ZIP.

The job uses Temurin 25 on Linux, the existing verified OpenIDE archive and a freshly extracted Linux x64 distribution from JetBrains/intellij-community. Both checks use the same inner ZIP and the same Verifier CLI 1.411 in offline mode. Keep the first `go-platform-<run ID>-<attempt>` artifact even on failure.

| Evidence | What to check |
|---|---|
| `idea-fetch.log`, `probe.json` | Check inputs.idea.cache (miss, hit, rejected or disabled), asset ID, expectedSha256, sha256 and downloadAttempts when a transfer was needed. A rejected cache requires a verified download. A failed transfer can be retried once. |
| `probe.json`, `probe.log`, `openide-fetch.log`, `java-version.txt` | Match the revision, Build run and artifact IDs, both archive digests, inner ZIP digest, Java version and CLI source, version and digest. Check each input error before interpreting a missing verdict. |
| `openide/`, `idea/` | Compare original product-info.json and build.txt with each recorded name, product code and build. Both homes need a readable local modules/module-descriptors.jar. Never supply a replacement from another installation. |
| `verification/summary.json`, logs and per-target reports | Require two compatible verdicts and `staticPassed=true`. Compare sha256 with inputs.build.pluginSha256 and verifierSha256 with inputs.verifier.sha256. Missing prerequisites can prevent verification entirely. If one IDE is unavailable, retain the other IDE's result. |

An input error leaves platform support open. Review API findings separately. Continue OpenIDE development when OSS is unavailable.

### Go Tools release logging

Before v1.0.0 review production changes for messages, markers and file or console traces added solely for acceptance, including those behind flags or at other log levels. Check the plugin's own compiled classes and resources in the exact release ZIP for those markers and verify that the acceptance companion remains separate. Preserve ordinary product diagnostics at every log level, even when acceptance tests read them. Record the ZIP SHA-256 and confirm that no acceptance-only logging remains in the shipped plugin.

### Offline check and runtime acceptance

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

Read `live` in `execution-traces/U45-lint-settings-lint.json` and `execution-traces/U46-lint-save-save.json`. Only `preview-cancel-apply-recheck-undo` confirms that U46 exercised the complete fix path. Retain diagnostic-only, unavailable and unsupported outcomes separately. Do not make the CLI mandatory for normal use.

- Preserve [L1](#golangci-lint-l1), [L2](#golangci-lint-l2), U42–U45, I51/I52 and I76–I80. Host must exercise disabled and missing tools. With a compatible local CLI, also compare a module using a local replacement with network resolution disabled in the fixture. Check structured changes against an independent CLI report and verify a clean rerun. Record a distinct diagnostic-only outcome for tools without matching edits.
- Native checks reset and disabled state, no pending save while disabled, a 10,000-row table, filtering by its last file, clearing and disposal. Product checks reject malformed and ambiguous suggestions, stale lines and invalid byte offsets.
- U46 opens the settings page and checks the default and restored state. With the tool available, save with a dirty sibling, then save a burst and expect one background check. Verify that the tool window stays hidden until requested. Check the recorded CLI position and anonymized arguments. For a verified suggestion, cancel once, then confirm, observe a clean recheck and undo once. Verify manual priority, Stop and disabling with work pending. Require matching screenshot hashes for the applicable branches. Keep missing or unsupported tools explicit.
- Run [full candidate checks](#full-candidate-checks) on the same dev commit for all jobs. Distinguish live optional CLI results from explicit skips in the reports.

## golangci-lint L2

- Retain [L1](#golangci-lint-l1). In both Host jobs check UTF-8 coordinates, LF and CRLF, supplementary characters, spaces, relative paths, escapes and native path identity. With a compatible local CLI compare a test package and two nested workspace modules to separate CLI runs. Check errcheck and dupl, an empty module load failure, duplicate suppression and scoped replacement. The log validator requires workspace evidence only for a live comparison.
- U45 still runs without a linter. With a usable CLI check editor and Problems counts, reverse navigation, reopen, stale state and a clean rerun. Confirm the native gopls diagnostic survives disabling lint. Select three go.work members in the dialog. Two must produce distinct findings and the empty one must fail separately. Filter the results, navigate over a tab, Cyrillic and a supplementary character in CRLF text, then edit one module and verify the other remains published. Require both results and workspace screenshots.
- On a manual check, edit a resolved config, go.mod and go.work, switch SDK and close Results during collection. Confirm stale markers disappear without a new process. Check a module with Problems disabled.

## golangci-lint L1

- Run product checks and both Host jobs. Require exactly one pure lint result from the shared suite and one disabled and unavailable result from cliGoLintChecks. The CLI comparison uses GO_CHECK_GOLANGCI_LINT or an executable on PATH. Distinguish unavailable and unsupported CLI skips from a successful comparison. Local checks use the installed CLI. GitHub jobs provision the current release for B5.2.
- Compare the plugin result to a separate CLI run in a disposable module. Check Auto in nested directories and the home directory, explicit and ignored configs, malformed config, clean and failing packages, //nolint, tags, tests, go.work, executable replacement, limits and cancellation. Verify the source, config and existing text and JSON files remain unchanged with fixes configured.
- Native checks that an unverified path disables opt-in and Reset discards the draft. U45 opens the registered page, checks a missing executable, Cancel, config mode changes, Apply and reopen. When available, verify the executable, change its path, check it again, opt in, run, stop, rerun, filter an errcheck finding, navigate and disable. Require the live result screenshot only for this branch. A skipped comparison is recorded separately.
- Recalculate totals after each registry change.

## gopls G3

- Require the typed settings, policy and JSON exchange marker in both Host and product checks. Exercise booleans, enums, durations, integer limits, ordered lists, token maps, per-key inheritance, protected options, duplicate keys and file size and overwrite rejection. Use the installed gopls in Host checks.
- Validate the combined Host log from `gradle -p tools/go-checks --rerun-tasks check` with `python tools/ci/check_build.py host host-gradle.log` using the [Build workflow](../.github/workflows/build.yml) fixtures. Expect three gopls results from `:run` and one from `:cliGoGoplsSchemaChecks`. Reject missing and duplicate results.
- U44 opens the gopls page and edits diagnostic trigger and delay, analysis progress and an annotation. Add a semantic token override. Check that export excludes the environment. Reset, reject a mixed import containing a vulnerability setting without partial writes, reimport the exported settings and cancel a completion change. Merge project JSON and verify the effective draft retains unrelated options and disabled vulnerability actions.
- Require assign and unreachable warnings in the initial session. After saving the project override, require a new configured descriptor reporting unreachable without assign. Confirm restoration of the application and project settings. Validate the run-bound trace and three screenshots. Use synthetic fixtures only.
- Keep U02, U03, U14, U20, U21, U29, U32, U34, U36, U42 and U43. Project Structure has nine pages. The main Go settings page has eight tabs. Check compact navigation, the last SDKs page, Advanced ownership and cancellation. Run the [full collector](#full-candidate-checks) on one candidate SHA.

## gopls G2

- Require the analyzer inheritance, sources and state filters marker in Go product checks. Retain the Host schema checks and both Native layout and settings tests.
- U43 filters all four families in the CI fixture and checks Enabled, Disabled and Overridden. Save Staticcheck Off with S1002 On globally. Verify inheritance, switch the project group, save project S1002 Off and SA4000 On, then check the merged configuration and unchanged application settings.
- Trigger SA4000 on an integer self-comparison in the editor. Reopen the project table, require the observed Warning and remove the override. Cancel and verify both layers. Restore the fixture. Require the three dialog screenshots and the run-bound layers trace with source counts, row transitions, severity and restoration.
- Check that Analyzers, gopls and SDKs can each be reached after resizing. Use the current page list in [G3](#gopls-g3).

## gopls G1

- On both Hosts run cliGoGoplsSchemaChecks with GO_CHECK_GOPLS pointing to the existing CI gopls fixture. Compare analyzer names and defaults against the independently emitted analyses enum keys. Check executable replacement, cancellation, missing binary, malformed metadata, new analyzer IDs and JSON round trips. GoProductChecks includes the pure tests.
- U42 opens Settings → Go → Analyzers with the real local gopls. Require the catalog and filtered override screenshots, a smaller nonempty filtered set and the observed Off → On → Inherit → On → Reset → Off sequence. Save, reopen, change to On, cancel and confirm restoration of the fixture. The validator checks the run ID, counts, states and publication results.
- Retain U03, U21, U32, U34 and U36. Verify in Native that an undisplayed settings panel does not load the catalog and that Undo restores the previous JSON in one operation. Check a missing executable, invalid Advanced draft, changed path, Refresh and disposal during a probe. No raw JSON, user paths or tool logs in analyzer evidence.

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
- Restart the project, reopen Run → Go Profile History, export to a new file and check overwrite refusal. Confirm and cancel deletion separately. Check incompatible comparisons, changed metric, concurrent runs, stopped apps, an app that ignores the flag, limits and a read-only history location. Retain the P1 and P2 checks.

## Go profiling P2

- GoPprofChecks exercises recursion, inline order, signed samples, empty and missing frames, overflow, depth, cancellation, source resolution and zoom geometry. Compare real function totals against go tool pprof and check all metric totals across CPU, memory, block and mutex samples.
- I76 also imports a real goroutine snapshot with four recursive frames. Require Hot Spots flat 0 and cumulative 1 for takeSnapshot, four distinct tree levels with cost 1, visible flame bars and navigation to the exact TestProfileStack source line. Check the viewport includes the selected table row and recursive tree frame and has room for two flame levels. Retain the hot, tree, flame and source screenshots. Close this temporary result before the Stop check.
- Inspect sorting, metric switches, keyboard navigation, zoom and reset, zero samples, stale and unsaved sources, missing SDK files, theme changes and closing a tab during computation.

## Go profiling P1

- Build checks raw and gzip inputs, packed and unpacked records, malformed references, overflow, cancellation and flag conflicts. The Host task cliGoPprofChecks creates four profiles and a goroutine snapshot using Go. Check the sample types with go tool pprof, preserve the pre-existing binary and remove staging.
- I76 runs CPU on BenchmarkChoose, memory on TestFirst and imports a block profile produced by the CLI. Require two successful native execution traces, three observed metric tables and matching screenshots. Stop TestWait and verify the child exits, private staging disappears and no fourth tab opens.
- In the full run inspect Modify options, the selected type after reopening the configuration, Run menu import and Save pprof. Compare saved bytes after import. Exercise Files, empty samples, malformed input, conflicting GOFLAGS, rejection of multiple packages, concurrent runs, trust revocation and project close.

## B6.4 project context

- On both Host lanes inspect cliGoWorkspaceChecks. Require a GOPATH project below src, a sibling outside the graph, test files and the b64 tag transition. Record the native cgo build separately. A host reporting CGO_ENABLED other than 1 supplies no positive compiler evidence.
- I19 retains the original parameter lifecycle and signature checks. Require eight label and position matches, the same eight in the alternate and restored schemes, one parameter hint after disabling seven categories and zero after removing the last call. Review the three scheme captures for readability.
- In I20 the common call remains in use.go. Require normal.go, bytag.go, byos_windows.go, byarch_386.go, native.go and normal.go in order. The middle three incompatible results must produce string, bool and int64 diagnostics at the call. Require their removal in the valid cases. Each switch must reconcile a new client. Each navigation must retain that client and land on the selected declaration. Check the effective SDK root, version and policy throughout.
- Keep [both B6.4 traces](../tools/acceptance/README.md#b64-project-context) alongside the prior I19 and I20 evidence. Recheck I45, I48, I59 and I60 on the same candidate.

## B6.3 editing and templates

1. Run Host and Native. Require the three bundled resources, the Go-only context and the rendered Go Empty, Go Test and Go Application texts in testDocumentLexicalInvalidation. Check that a test filename gets exactly one suffix.
2. Keep the I11 cross-file field lookup. Also require Go Scratch File to create a new editor outside project content, expand gofn, goif and goerr, traverse the function variable, keep the same client, reject scratch routing and remove the test scratch.
3. Verify indented line comment and removal, a block comment, paired parentheses, brackets and braces, the caret between split braces and a raw string split without added indentation. In I58 verify that an explicit JSON association for a .go file excludes Go comments and editing rules.
4. Verify a fold spanning b63Probe and selection expansion to values followed by shrink. On the scope screenshot check that breadcrumbs identify b63Probe and the function header remains pinned above its scrolled body. Record a missing or unreadable indicator as an open finding even if the automated observations pass.
5. With experimentalPostfixCompletions off, require B63Control and no postfix labels. With it on, require B63Control, last! and len!. Accept len! in the lookup and verify the entire resulting document and restoration of project settings. Retain the [I11 evidence](../tools/acceptance/README.md#b63-editing-and-templates).

## B6.2 native hierarchies

Run partial Integration with I20 on the same candidate as B6.1. Keep the B6.1 observations. Require all six hierarchy requests on the same client, exact declaration and call-site offsets, and the following visible results.

1. Invoke Call Hierarchy at B62Root. Check B62Caller above it in the call graph and B62Branch as its sole static callee. Close the view during expansion and check that the caret stays put.
2. Reopen and expand B62Branch on demand. Require B62Leaf and bounded depth. The protocol must include the self-call and an empty outgoing list for B62Leaf. A folded cycle is acceptable in the tree.
3. Invoke Type Hierarchy at B61Contract and B61Worker. Check the subtype and supertype directions across the two packages.
4. Change only the callee in B62Root. Reopen the view and require B62Target without the stale B62Branch edge. Check a new preparation, increasing revisions and exact source restoration.

Keep the [hierarchy evidence](../tools/acceptance/README.md#b62-native-hierarchies). A successful protocol probe alone cannot pass I20. Do not infer dynamic dispatch targets from this graph.

## B6.1 native navigation

Run partial Integration from the same Build ZIP. Keep the original I20 Code Vision and gutter observations. The additional project contains main, api and a sibling module resolved by a local replace directive.

1. From current in main.go use Go to Type Declaration and require B61Contract in api/contract.go. Open File Structure and enter B61Structure. In Search Everywhere’s Symbols tab find B61LookupBeacon, cancel once and then navigate to it.
2. Follow B61Value into the dependency’s value.go. Use installed gutter actions from B61Contract to B61Worker and back. Verify one choice per direction.
3. On B61Once open the two usages, dismiss with Escape and then choose both rows separately. The two calls in main.go have distinct UTF-16 columns after a supplementary character. Check exact positions and unchanged documents.
4. Switch files while declaration navigation is pending. Require cancellation, the intended destination and no revived request on return. Inspect [I20 evidence](../tools/acceptance/README.md#b61-native-navigation) and check that the project closes cleanly.

Keep I10, I15, I17, I27, I48 and I58. In both I17 and I27, the first declaration must show one usage and the second must show two before hover. Host distinguishes unanswered, empty and incomplete lists.

## B5.4 lint controls

1. On Linux and Windows Host, inspect the detected capabilities. With No config, select only govet and limit concurrency to 2. The errcheck finding must be absent. Auto and Explicit file must restore it and omit both flags. Compare source and configuration bytes. When supported, require an actual diff from fmt on the disposable source.
2. In Native, check the disabled and empty state, filtering, editing a saved selection, invalid CPU values and Reset. In Settings → Go → golangci-lint verify an installed executable, enable the tool and use Load linters. Confirm that the form remains available without a tool.
3. In both U45 profiles, choose No config, filter for errcheck, select it and enter 2 CPUs. Explicit file must disable these controls. Switch back, apply, reopen and cancel clearing the values. Check the arguments, findings and Results caption. Under Auto, require different rules from two configured modules despite the stored selection.
4. Keep U46 and I12–I14 with U03 in the partial run. Verify the saved document, single native formatter and Undo. No editor file may be passed to fmt. Inspect the [report](../tools/acceptance/README.md#b54-lint-controls).

## B5.3 editor diagnostics

Use the standard Linux partial UI profile with Problems enabled and the candidate from Build. Inspect U42–U44 together. Keep golangci-lint disabled.

1. Verify `assign` in Go Analysis, default On, in all three cases. U42 checks the application override cycle. U43 checks Inherit, effective On from Server. U44 must show the project override On, effective On from Project and an observed Warning. Cancel a draft change to Off and check the saved project settings.
2. In U44 select the self-assignment in Problems. F4 must move from the start of `r28_format.go` to the first `x` in `x, y = x, x + 1`. Dismiss Alt+Enter with Escape. Check the document modification stamp, text and both warnings.
3. Reopen Alt+Enter and choose `Remove self-assignment`. Require exactly `y = x + 1`. Only the self-assignment warning may disappear. Check that the unreachable return still appears in Problems and editor markup. Use native Undo once and verify the original text and both warnings in the same session.
4. Apply the project override disabling `assign`. Check the replacement descriptor and the updated file with the unreachable warning alone. Verify application and project restoration and fixture cleanup. Inspect the [trace and screenshots](../tools/acceptance/README.md#b53-editor-diagnostics).

## B5.2 live lint

Run Build, both Host lanes and a Linux UI profile from the same candidate at the planned CI checkpoint. The Host logs must include the actual lint release and capability counts, B5.2 local replace and independent JSON PASS, workspace equivalence and one structured suggestion outcome. A missing or incompatible executable cannot satisfy the live Host gate.

Inspect [U45 and U46](#golangci-lint-l3) in the main profile and again in without-problems. Require distinct run IDs, matching candidate and CLI evidence, editor navigation, a stale row with both source and fix actions disabled, a clean rerun and cleanup. The first run must publish to Problems. The second must have no lint Problems service.

U46 checks a dirty sibling before saving a burst. Reformat code is on and Optimize imports is off. Require a single check of the formatted source and a jump to misspell at line 3, column 4. Cancel must preserve file and document stamps. Apply replaces only teh with the, produces one clean recheck and permits one Undo. That Undo must restore the spelling and exactly match either the saved source or the original input before formatting. Both outcomes pass. Never force a formatting outcome or change native command grouping. Manual Rerun must supersede pending work. Stop and disabling the feature must clear pending work. Require restoration of lint and native save settings.

Local skips record NOT_RUN for the fix cycle. A diagnostic without a safe replacement records PARTIAL. The dedicated CI comparison remains incomplete unless both profiles exercise preview-cancel-apply-recheck-undo. Do not add the three repeated cases to the registry totals.

## B5.1 native save

Use the packaged candidate and companion on the pinned IDE. Inspect Integration I12–I14 and UI U03. Keep the accepted I12 Redo outcomes and the original I13 import-only Undo. The additional I13 exercise uses a temporary Go 1.23 module and an unborn Git branch with no remote.

| Reformat | Optimize imports | Action | Required observation |
|---|---|---|---|
| Off | Off | Save | Keep the irregular spacing, missing fmt and unused os exactly as entered. |
| On | On | Save All | Save both dirty files. Add fmt, remove os, place the local lib import after peer in its own group and preserve 0755 under gofmt. Verify one native Undo with or without retained formatting. |
| Off | On | Save | With an empty local prefix, lib and peer share a group. |
| On | Off | Save | Under gofumpt require 0o755 and canonical spacing. |

After each action require a clean document and byte-identical UTF-8 file. Repeat the same save and reject any changed text, document stamp, edit count or content write count. Check the two server capability flags in each configuration. Do not infer range or on-type behavior from whole-file results.

Disable both options before the directory and VCS stages. Require a single root Reformat Code action to change mode.go and lib/value.go. Verify the saved input of each native Commit Checks step above before dispatch. Require the corrected file on disk without a commit, push or lint hook. Verify restoration of the initial options. Treat an unavailable native path as an unresolved result. Keep the progress trace and screenshot for diagnosis.

## B4.4 chart keyboard navigation

Require `B4.4 flame occurrence and zoom bounds PASS` and `B4.4 trace lane, range and dense event selection PASS` once in Build and each Host log. Run Integration I76–I78 on the candidate ZIP. Keep U20–U22 in the B4 UI pass.

| Key | Flame Graph | Trace |
|---|---|---|
| Left / Right | Previous or next occurrence at the same depth inside the zoomed subtree | Previous or next event in SDK order, including events sharing a pixel |
| Up / Down | First child / caller | Previous / next lane at the retained time |
| Shift+Left / Shift+Right | Standard platform behavior | Measure the span from the anchor through the current event. A plain arrow clears the range. |
| + or = / − / 0 | Zoom to selection / parent / reset | Zoom to range or in / out / fit |
| Enter | Open the selected call site when known | Open the selected stack frame when available |
| Tab / Shift+Tab | Leave the chart | Leave the chart |

- I76 follows a path from Call Tree in Flame Graph. Check the zoom boundary, four distinct recursive frames, weight 1, focus, Tab and Enter on TestProfileStack. Compare the Hot Spots action with the same line.
- I77 retains recording, failure and Stop checks. I78 checks lane changes, a filter with no results, selection of the blocked region, its exact bounds and duration, zoom, Enter on line 9 and rejection of a newer file. Retain the CLI totals for all four whole-trace profiles.
- Inspect the focus outline and selected item after scrolling. Compare small and large views. Check single and double clicks on flame bars, drag selection, zoom buttons and the stack chooser. Check empty metrics and a dense trace. Wait for covering notifications to clear before judging screenshots. Keep notifications enabled.

## B4.3 compact settings

Require `B4.3 selected observation values, masking and reasons PASS` once in Build and each Host log. Use the same ZIP in Dark 100% and Light 200%. Review the 540 × 420 captures alongside 690 × 520 and 900 × 640 where available.

| Case | Required observation |
|---|---|
| U02 | Select GOOS in Build and GOPATH in Environment. Read the full context and input source in the selected entry. Check the allowed GOOS token and masked GOPATH. Use Tab to reach the details and scroll long text. |
| U03 | Visit Tools → Editor → Analyzers with a single ordered row of tabs. The selected tab stays visible. Inspect the Staticcheck label after the catalog loads in U02 and U03. |
| U23 | Show details opens Dependencies. Read the complete reason at the start of the selected diagnostic. Check it against the warning and verify that navigation preserves the snapshot. |
| U42 | Staticcheck stays disabled during loading. With the pinned schema loaded, reach search, source, state and group. Check the selected assign rule, Off override, Off effective state, application origin and family at compact width. Verify edits, Reset and Cancel. |
| U43 | Match the selected rule summary with the resolved layer and group. Recheck individual rule precedence and the observed SA4000 severity. |

Compare the seven historical label advisories against loaded captures. An unsupported schema must leave Staticcheck disabled. Retain U20–U22 keyboard coverage and reserve the full matrix for B10.

## B4.2 wizard validation

Require `B4.2 wizard field errors and destination recheck PASS` once in Build and once in each Host log. Run U11 with the same ZIP in Dark 100% and Light 200%. Inspect both screenshots for each case. Read the keyboard owner before any corrective action.

| Rejected plan | Focus and correction |
|---|---|
| invalid-module | Clear Module path to use the project name. |
| invalid-directive | Clear Go directive to use the SDK default. |
| relative-member, missing-member | Remove the selected first workspace line. |
| duplicate-member | Delete the selected third line. Keep the first member and the intervening blank line. |
| lower-directive | Clear Go directive. Keep the existing workspace member. |
| collision | Read the shared Name and Location conflict, leave it with Tab and change Name. |
| sample-collision | Press Space on Add sample main.go to preserve the existing file. |

Require the complete inline message and matching accessible description. Check the last line, visible bounds, Git and target hit tests. After correction the message and its description must clear and Create must be enabled. Do not submit the corrected draft in U11. Check the destination tree, SDK registry, open projects and settings before correction, after correction and after Cancel. Compare successful creation with U12–U14 and U26–U28.

## B4.1 wizard SDK controls

Run Build and both Host jobs. Require one B4.1 wizard SDK controls marker per log. Use partial UI Dark 100% first and Light 200% second with the same ZIP. Keep the full six-profile review for B10.

Compare each U09 screenshot with its matching geometry file. Inspect the first view before scrolling or resizing. The remaining views use the smaller of the original dimensions and scaled 800 × 657 on each axis. The check must never enlarge the wizard to expose a command.

| U09 capture | Required observation |
|---|---|
| initial | Original Module page with sample selected and inherited SDK. Both buttons retain their native width and height. |
| module, module-no-sample | The same explicit SDK and long Unicode location survive switching Git and the sample on and off. |
| workspace, empty | The sample is hidden. Check workspace inputs in Workspace and their removal in Empty. Confirm the selected SDK remains unchanged. |
| advanced-main-top and tabs | Retain the existing Advanced geometry, hit tests, invalid JSON rejection and cancellation. The parent keeps its selection. |

Require the full selector, Add SDK… and Detect… inside the visible area with working hit targets. Inspect the final policy line and compare the two button sizes with their preferred dimensions. A clipped button fails even if a scrollbar could reach it. Where a later page needs horizontal movement to reveal Project type or the SDK selector, both SDK buttons must fit before and after the movement. Compare U11–U14, U26–U28 and U31 for actual creation and cancellation. SDK discovery and disk selection retain their own checks.

## W1–W2 wizard and import

- I02 requires exactly one native module. The SDK task checks exercise the default, new and reused frame policies with both file-open flag values and both outcomes of the first check. Require the caller's hooks in order, one initializer on success and none after a veto.
- I03 verifies workspace resolution. I51/I52 verify saved Go registration and reopening across JVMs. Check fresh folder, go.mod and go.work entry points.
- U09, U11–U14, U26–U28 and U31 cover cancellation, invalid plans, empty projects, modules, workspaces, samples, SDK and Git choices. Verify the resulting single native module, root and SDK.

## Startup and service creation

In the heavy native mixed-project fixture the project service must be absent at first. While the test holds a write action, a pooled worker must obtain GoLibrarySynchronizer within five seconds. Verify the same instance is registered and continue the existing mixed-module checks. The bounded wait releases the write action on failure. Never wait for a worker inside a production write action.

Run I51 and I52 on Light 100% and Dark 200% using the cold phases below. Retain the original timeouts and the model, editor, gopls and coverage checks.

## R30 cold start

Use the matching companion in each profile. Each case must pass `seed`, `tabs` and `empty` in three fresh JVMs. Check these files under each phase in `cold-starts/` before diagnosing a failure.

- `cold-model.json` records the native module list immediately before waiting and after synchronization. Require exactly one `go-tools` module of type `OPENIDE_GO_MODULE` after JPS, including the two-context fixture.
- `cold-storage.json` records the registry and module file state after each exit and before each reopen. A missing registration, extra entry or wrong type fails the case.
- `cold-observation.json` must retain the dedicated model, trusted project, resolved contexts and current packages. Require one gopls start for restored editors, none with empty editors and no survivor on exit. I51 must preserve the same actual coverage archive across JVMs.

The final gate uses one SHA for Build, both hosts, Native and the six GUI profiles. Keep the original failed run for comparison.

## Go Coverage C5

Check the real I72 first suite at 2/5 before combining, I74 user cancellation plus process and staging cleanup, U25 Package/Directory/Files and Coverage versus Debug eligibility, and both U41 chooser selections plus cancel/confirm deletion.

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

Inspect the raw coverage traces and screenshots alongside the totals.

The automated cases above do not replace the remaining operator observations below: physical Coverage launch entry points, marker click/popover detail, colors and both navigation actions, every toolbar/context-menu affordance, all scope and policy permutations, trust/close/abnormal exit, live large-project responsiveness and every export/error path. Include these observations during Final; do not mark them as already demonstrated by host or compilation evidence.

## Go Coverage C4

Build and Host require the history, settings, filters, export and comparison marker. Host also checks original and combined profiles through Go cover -func and -html in all three modes. The named-file regression exercises current package, module and workspace with command-line-arguments.

1. Run two compatible coverage configurations. Reopen the project and check both reports under Run → Manage Coverage Reports and Ctrl+Alt+F6. Show individually and together, then use No Coverage. Inspect all three views and saved files. Check Remove, cancel deletion, confirm deletion and verify that only the chosen IDE copy disappears.
2. Exercise Ask, Ignore (including an empty selection), Replace, Add and activation on/off. Verify mode override persistence, removing the override, private and shared configurations, -race conflicts and every package scope. Change masks, generated-file exclusion and thresholds and check that original bytes and test exits are unchanged.
3. Import coverage.out and GOCOVERDIR from Run and Coverage. Check unresolved paths, missing tools and unverified labels. Export originals after source edits, multi-part originals, a combined profile and HTML. Reread text with Go, check Unicode, CRLF and spaces, and verify that existing destinations and imported files survive.
4. Compare compatible runs in both orders. Check the percentage-point delta, new misses, navigation and no regressions. Try changed files, different modes and scopes, invalid archives, partial runs, untrusted projects, concurrent completion and cancellation. Verify explicit warnings and no false combined totals.

## Go Coverage C3

Require the visualization marker in Host and Build. The plugin build also runs goCoverageProjectionTest against the pinned SDK data classes. Compare lines 1, 2, 3 and 4 with Partial, Full, no marker and Uncovered and verify gutter keys 0, 1 and 3. Check statement totals independently of line status.

Inspect both Dark 100% and Light 200% in the joint matrix.

- Launch both Go Test and Go Build, compare CLI totals, project content, module manifest, nested package and file decorations. Use a Unicode source with CRLF, multiple blocks on one line, duplicate filenames and an uncovered package. Check absence of test-file stripes.
- Click each marker type. Inspect block detail with set and atomic profiles, the scheme color editor and Hide Coverage. Navigate two missed blocks on the same line and across files in both directions.
- Verify module, package, file and gopls function rows, sorting, speed search, flattening, hiding full coverage, single-click navigation and selecting an opened editor. Repeat without gopls and check that file totals remain usable.
- Edit, rename and delete measured files, change theme, close the tab, rerun and revoke trust. Check that obsolete results and markers disappear, unrelated files keep their own totals, and older parallel runs cannot replace a newer result.

## Go Coverage C2

During development require the execution marker in cliGoCoverageChecks. Verify selected files, a nested subtest, benchmark, corpus replay, a failed test, package selection, two modules with identical basenames, private cleanup and stdin with exit 7. Check the descriptor and command policy in both host and plugin builds.

- Check executor eligibility and the gutter, Run menu, widget, editor and Project View. Exercise Before Launch, configuration reuse, selected SDK, environment, cwd and arguments.
- Run a Go Test package, recursive multi-module Directory, one and several test files, subtests, failed and selected reruns, benchmark, corpus, race, tags and -coverpkg. Compare fresh profile statements with Go. Preserve the SM tree.
- Run main, Package and Files with Go Build. Verify input, output, nonzero exit, -coverpkg excluding main, concurrent runs and no change to configured output. Check conflicting GOFLAGS and arguments.
- Stop during compile and execution, restart, close the project and revoke trust. Verify cleanup, no stale result, partial-data diagnostics and ordinary Run, Test and Debug behavior.

## Go Coverage C1

Require the profile and source checks in both plugin and host logs. Host additionally requires cliGoCoverageChecks and the replace and workspace vendor checks. For each of set, count and atomic verify Go Test JSON and Go Build with GOCOVERDIR, covdata percent, filtered textfmt and cover -func. Packages must contribute 2/3 and 0/1, total 2/4 (50.0%). Check a single partial Unicode line in a CRLF source, a disabled build tag, duplicate basenames, paths with spaces and exact host path mapping. Preserve all D5 host checks.

## Run and debugger regressions

Check the I50 ambiguous trace for exit 1, no program marker and `no unique Go module context` in the console. Inspect the I61/I62 breakpoint and step images for the actual debug source. Require U02 to show current modules and toolchains without a manual refresh.

## CI lanes

Build must include `-PgoAcceptanceChecks=true :go-tools:compileAcceptanceChecksKotlin` in the clean Gradle run. A missing, skipped or failed compilation blocks the candidate before dispatch. This step does not launch an IDE. The GUI jobs still build the separate companion ZIP and run geometry checks. When the main IDE step is skipped, preserve the Gradle report and skip the dependent cold launches. A failed main IDE run still allows cold-start diagnosis with its runner record.

For dev.110 the Linux runner is ubuntu-24.04 and the Windows runner is windows-2025. Check both go-host-checks job names and require host-reports-ubuntu-24.04-go1.27.5 and host-reports-windows-2025-go1.27.5 from the same Build. A successful Gradle exit alone does not satisfy the log checks. Verify the shared path test and the subsequent B7 step on both hosts.

| Workflow | Trigger | Evidence |
|---|---|---|
| `build.yml` | push, PR, manual | Product/plugin ZIPs, compiler/verification reports, independent Linux/Windows host checks |
| `go-platform.yml` | manual | [Two-product static check](#b21-manual-workflow) of a successful Build ZIP |
| `native-tests.yml` | manual | `go-native-report`: native fixture JUnit and Gradle logs |
| `integration-tests.yml` | manual | `go-integration-report-<suite>-scale-<scale>-<theme>` with case results, traces, geometry, screenshots, logs and JUnit; `go-matrix-report` for full matrix |
| `native-desktop-acceptance.yml` | manual, experimental | Windows desktop observations; not required for Linux matrix or a substitute for it |

`dev` is the current default branch. The owner has authorized the exact CI OpenIDE agreement via `GO_ACCEPTANCE_AGREEMENT_BUILD=263.7307.200.5`; review and obtain explicit authorization again before changing build. No actual user profile is modified. See [runner](../tools/acceptance/README.md).

## Targeted runs

```sh
gh workflow run integration-tests.yml --ref dev -f profile=partial -f suite=all -f scale=2.0 -f theme=both \
  -f build_run_id="$BUILD_RUN_ID" -f artifact_id="$BUILD_ARTIFACT_ID" -f plugin_sha256="$PLUGIN_SHA256"
```

`suite=all|integration|ui`, `scale=1.0|1.5|2.0|all`, `theme=dark|light|both`. Partial selects the Cartesian product; defaults are all/dark/1.0. UI-only Light 200% is `-f suite=ui -f scale=2.0 -f theme=light`. There is no single-case workflow selection. A partial run never certifies the final matrix, even with six profiles.

### B3.5 paths and manifests

Use Build and both Host logs, followed by partial Linux Integration and UI on the same ZIP. Retain the run ID, screenshots and execution traces. Review I24, I27, I29, I30, I32, I38–39, I46, I53–55, U10, U15, U23 and U33. Compare graph status, Project view, library roots and the reconciled gopls session separately.

| Scope | Required observation |
|---|---|
| P16-13, D25-03, CP01–02 | Check B3.5 host, case sensitivity and symlink capability per filesystem. Check normalized aliases, distinct descriptors, Unicode, spaces, percent and hash, ZIP provider rejection, POSIX literal backslash, Windows drive and UNC authority. Only test a live UNC path when a real share is available. Keep the lexical result separate. |
| CP03–04, CP06 | Require all CP03-T cases including empty GOENV, off and authoritative lookup, installed launcher validation and native empty/unset argument evidence. Compare I22 and U15 for the project environment and manual SDK. |
| CP05, CP07 | Record actual native OS and architecture for each Host. Require native execution, cross-library output and a build-only executable for the opposite OS with the expected PE or ELF signature. Check the incompatible launch preflight in I30. |
| U33 | Check the temporary descriptor SDK, normalized alias, VFS symlink binding and empty local selection for distinct case, copy and move. Select the second case-distinct file via its escaped chooser label. Verify the actual document and column 8. Inspect both exact manifest paths and cancel Tidy and Sync. Require unchanged files, no one-shot launch and restoration of the existing workspace and settings. |
| I39 | Before Sync, A requires v1.0.0 and B requires v1.1.0. Both use v1.1.0. Inspect each confirmation, Run Go Get for v1.2.0, the resulting go.mod and the selected-version-a navigation into the v1.2.0 cache. Verify the later workspace sync, vendor roots and unchanged primary module. |
| I39 Stop | Match module-actions.json and stop-download.json for the same run. After the private proxy receives the download request, Stop must close the socket without a response. Require nonzero exit, increased package revision, resolved independent versions, current projection and reconciled editor session. |

### B3.4 module and SDK isolation

Run partial Linux Integration and UI with the same Build ZIP. Keep I27 and U15 on 1.26.0 and the original I24 release-candidate diagnostic. Review I24 and I29 `*-b34.json` alongside each run-bound phase trace, execution console and any failure trace. Compare one live gopls serve PID before and after each transition, exit of the previous process, native client events, changed descriptor categories and the reconciled graph.

| Case | Evidence |
|---|---|
| I29 | With GOPROXY and GOSUMDB off, A uses a local replacement, then vendor. Empty vendor/modules.txt and require inconsistent vendoring in both the graph and a failed A execution. Restore the metadata, then remove vendor. Require the correct A marker at every successful phase. All five B declaration jumps must retain the original editor. All five B runs must print B34_HEALTHY_B and exit zero. |
| I24, equivalent | Switch 1.27.5 → 1.26.12 → 1.27.5 under the original manifest. Compare members, main modules, dependencies, package locations, vendor and build list completeness. Require one removal and one addition per switch, changed Go launcher and successful declaration navigation. |
| I24, incompatible | Repeat with a Go 1.27.0 floor under local policy. Require a failed query with a TOOLCHAIN fact naming 1.26.12 and 1.27.0. Any additional replacement must show a changed context. Verify the graph and navigation on 1.27.5 and restore the original manifest and project settings. |

If the exact SDK cannot be acquired, the acceptance job can still collect the other results. The report marks I24 NOT_RUN with L19-06 and the missing version. The suite remains incomplete. A missing proof, wrong version or inconsistent PID trail fails validation.

### B3.3 workspace projection

Require `B3.3 first-match workspace projection 100 500 2000 PASS` once in Build and each Host log. Check duplicate and invalid module directories, equivalent lexical paths, missing modules, two contexts sharing a root, cancellation and provisional versus effective SDK roots. Each module list should be read once during preparation and stay untouched on SDK reprojection.

Use the same Build ZIP for partial Linux Integration and UI. In I32 compare `I32-above-root-workspace-projection.json` with the same run's aggregate. The 100, 500 and 2,000 rows must have 5,050, 125,250 and 2,001,000 baseline comparisons respectively. Each row must have one module read and one binding per member and equal native libraries. Renaming a still-valid root after preparation must invalidate the candidate.

Compare beforeEdtNs and afterEdtNs, their nested beforeWriteNs and afterWriteNs, and workerNs. Review outliers against the logs. Do not use a fixed speed ratio as a pass criterion. Timing starts inside the dispatched callback. The comparison uses a constructed graph and warmed local VFS directories. It includes matching and final validation, excluding installation, notifications and indexing. Check actual refresh and stale behavior in I32, physical vendor navigation and labels in I39, and SDK publication and recovery in U15.

### B3.2 external workspace inputs

Require exactly one `B3.2 external editable directories and bounded active workspace probes PASS` in Build and each Host log. Check directory moves across the editable boundary, ignored paths, restored timestamps, custom workspace names and both sides of the 1 MiB limit.

Use the same Build ZIP for partial Linux Integration, suite=all. Keep the eight existing I32 workspace and restoration observations. Compare the ten inputs in `I32-above-root-workspace-r28-h.json` with their per-phase observed files and the same run's `I32-above-root-workspace-probe.json`. Keep the failure trace if present.

| Operation | Required evidence |
|---|---|
| Neighbor rename | Paired VFS paths. Revision and package set unchanged, no refresh pending. |
| External package rename | Automatic sync off. Revision advances, old packages and projection are stale. Explicit refresh finds renamed. |
| Move out, move in, delete | Automatic sync on. Observe the old and new paths and an advancing revision for each operation. Require removal, nested/renamed and removal again without a child manifest. |
| Activation check | Rewrite use ./a to use ./b in place and restore mtime. Require equal attributes and no VFS event. The same method used on IDE activation must mark the package list for `a` stale with automatic sync off. Explicit refresh must select `b`. This does not exercise OS focus delivery. |
| Execution and manual refresh | Switch from `b` to `a` with equal attributes. Run native `go version` and verify the current packages for `a` with automatic sync on. Then switch back to `b` with automatic sync off and explicitly refresh. Verify the packages for `b` and restore the original workspace and settings. |

### B3.1 toolchain diagnostics

Require `B3.1 complete Go versions and workspace diagnostic grouping PASS` once in Build and each Host log. Check that identical facts from two workspace members keep both occurrences, reversal leaves the report unchanged and changing rc1 to rc2 produces a new warning. Include an unsupported suffix, a split version at the sample limit and a private-input canary.

Both Host jobs must also emit `B3.1 real Go toolchain diagnostics and recovery PASS` once. In the isolated fixture, GoWorkspaceChecks uses the installed Go executable with GOTOOLCHAIN=local. It checks failures for 1.99rc2, 1.99beta1 and 1.99.0 against the observed running version, then restores the compatible manifest and requires a successful module query.

Use a partial Linux `suite=all` run with [the same Build ZIP](#b23-one-build-zip). Preserve failed traces and screenshots.

| Case | Required evidence |
|---|---|
| I24 | In `I24-incompatible-manifest-recovery-r28-f.json`, compare the full reason to required 1.99rc2, running 1.27.5 and GOTOOLCHAIN=local. Require a nonzero exit and the original manifest, current projection, packages and semantic markup after restoration. |
| U23 | In `U23-resolution-notifications-r28-f2.json`, compare warningReason and detailReason. Both must show 1.99beta1, running 1.27.5 and GOTOOLCHAIN=local. Show details opens Dependencies and Go settings opens SDKs without refreshing. Explicit refresh must produce a distinct warning with the same reason. Restoring the manifest expires it. |

### B1.1 rapid trust changes

Run the manual Integration workflow on the patched revision with `profile=partial`, `suite=all`, `theme=dark`, `scale=1.0`. Include UI for U28. Retain the first report, companion build log, case JSON, screenshots, IDE log and `execution-traces/*-b11-*.json`. Build and both Host jobs remain separate. The workflow has no ID filter.

| Case | Required Linux observations |
|---|---|
| I40 | Keep compiler Stop, contention and rerun. For Run, Test and Go Tool hold successful link completion, revoke and restore trust on one EDT dispatch, then release. Require a dead helper PID, one nonzero completion, no marker, no staging residue and identical SHA-256 for each retained Run and Test output. |
| I41 | Keep the original slow restoration. On rapid restoration require removal of the original client before one replacement. A real definition held by the companion must fail navigation with the old client and work with the current client. After explicit Stop, request a new start and hold the first serve launcher before initialization. The held PID must exit. If the manager already exposed that client, require its removal before the final registration. Check the restored executable selection. |
| I57 | Keep physical Cancel. In a separate run hold the preparation link across the trust change. Require a single nonzero tool completion, a dead helper, one parent rejection and no tool or parent launch marker. |
| U28 | Close the wizard project with the original project's Go Tool held at the same boundary. The other process must survive close, write its marker and finish once with exit zero. Preserve the existing reopen checks. |

Compare phase traces with the same run's native records. A missing barrier, an undispatched trust event or a failed control needs fixture diagnosis. A stale output, accepted stale navigation or parent start after a verified transition needs product investigation. Keep existing I35, Debug, Coverage and profiling checks. No Attach target should be killed to clean up a probe.

### B1.2 SDK attachment recovery

Use Build and both Host lanes for GoLifecycleChecks. For U15 use the same partial Dark 100% run as B1.1, or `suite=ui` when validating B1.2 alone. Preserve the nine physical selection traces, both installed SDKs and the original removal checks. Match `execution-traces/U15-sdk-registry-switch-b12.json` to the same run's `-sdk.json` recovery rows.

| Phase | Expected observation |
|---|---|
| write | A controlled exception in the write action leaves the primary SDK selected in the native project model. No library or refresh call follows. |
| libraries | The secondary SDK is attached before publication fails. The failure leaves that native write intact and queues no refresh. |
| manual | Repeat the publication failure with automatic synchronization off. Verify the next SDK attachment and one reconciled client before re-enabling synchronization. |
| retrust | Wait for actual client removal, restore trust and inject a write failure before the posted recovery. The trust barrier must clear before the queued SDK reconciliation starts. |

No old callback can write, publish or release a newer attachment. Require one stage-specific warning without the fixture exception text and its expiry on recovery. Each phase must finish with inherited primary SDK, current effective toolchain, current library projection and one reconciled gopls client. The companion supplies the two exceptions. A failure in the native recovery itself requires separate investigation.

### B1.3 service process deadlines

Check `Go bounded process deadline regression PASS` and the final `Go SDK home checks PASS` in Build and Linux/Windows Host logs. The controlled clock crosses the signed nanosecond boundary. After a 50 ms wait and 4 ns of observation, only 3 ns of the original 50 ms + 7 ns may be requested.

- Accept exit 7 one nanosecond before expiry. Reject even exit 0 at expiry. A late wakeup or an unfinished process at expiry must return TIME without another wait.
- Propagate cancellation unchanged. Report OUTPUT before TIME when both apply. Do not wait with an exhausted budget or known overflow.
- Keep the real subprocess checks for stdin EOF, nonzero exit, descendant cleanup, output overflow, timeout and cancellation. These complement the clock checks. No new IDE case or suite is required.

### B1.4 Before Launch startup

Check `Go Before Launch startup decision checks PASS` in Build and both Host logs. Use the B1.1 partial Linux run with `suite=all`, Dark 100%. Inspect six same-run `execution-traces/*-b14-*.json` files. The execution subscription must be released exactly once per phase.

| Case and phase | Required observation |
|---|---|
| I09 running | A fresh child reaches the real Go linker barrier. Startup has released its subscription while the worker still waits. Release the tool and check one completion, exit zero and the preparation marker. Clear the marker before the ordinary I09 parent run. |
| I09 refused, throw | Deliver refusal followed by a start to the same listener, then test a separate synchronous runner exception. Both provider decisions block the parent and cancel the profile. |
| I09 missing | Withhold dispatch, deliver only an unrelated refusal, cancel on the second check and send a late local callback. The canceled profile cannot prepare or supply another state. |
| I09 native | Submit a deliberately pre-canceled profile through the installed runner. Record `not-started`, `exception` or `no-event-by-guard`. The last means no matching callback by the 10 s test guard after return. Preserve this observation for review even on a passing report. It cannot close A2-08. |
| U28 close | Close the wizard project while its startup waits without dispatch. Verify disposal and refusal. Preserve the independent project's running tool and the original reopen checks. |

Only the companion controls dispatch and the observation guard. The negative probes check the provider decision directly. I36 and I57 separately require a real blocked parent and no parent marker. I47 checks task ordering. Investigate a missing fresh startup event on the pinned host before introducing any startup deadline. Do not time-limit an accepted command.

## Delve acceptance

Build/host installs Delve 1.27.2 only on the CI hosts. Require the real main and test DAP checks on Linux and Windows, including actual variables, assignment from 41 to 60, a step to 61 and normal exit. The Native suite checks runner eligibility, breakpoint registration, XML property round trips, default filters and the data breakpoint and disassembly actions. GUI integration uses the same pinned adapter. A denied debugger launch fails the check. Preserve the runner and IDE logs.

For a focused run use `profile=partial`, `suite=all`, Dark 100%. Check the Debug items in I44/I50, the eligibility and unchanged configuration in U25, and both I61/I62. Each of the latter must stop on line 5 with x=41, step to line 6 with x=42, expose at least one execution stack, resume and write 42 with exit 0. I62 includes a failing unselected test. Inspect `execution-traces/I6*-delve.json` and the breakpoint, step and completed screenshots.

For I63 require a conditional stop on line 5, modification through the Locals child modifier, a step to line 6 with x=61, a function stop in main.finish on line 9, a marker containing 61 and exit 0. Check the function screenshot and trace. The previous scenarios still require 42.

On Linux amd64, inspect I63. Before assignment require a read-only RIP and a read-only Memory row for the five fixture bytes `47 6f 20 44 33`. The real Run action must open Go Disassembly with a marked instruction at RIP, nonempty machine bytes and instruction text. Check the disassembly screenshot, `pcMatchesRegister`, `memoryHex` and `readOnly`. Missing D3 evidence fails I63. The test records only synthetic bytes and a comparison result.

U25 must accept a single Fuzz seed, preserve the configuration, reject a broad fuzz regex and reject directory Debug. The host checks run the selected seed with a real Go test binary. Real Delve main requires console input after Continue to exit successfully. Preserve the existing live test, assignment and exit checks. A noDebug pipe check cannot satisfy the live gate.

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

Use the [B9 matrix](B9_MATRIX.md) as the evidence checklist. For each product record individual outcomes, missing prerequisites and artifact paths against the exact build and ZIP. Reconcile the [bytecode review](API_AUDIT.md#b9-bytecode) with the new reports. Account for all ten historically unlinked rows separately, including Windows Host. Keep historical Windows GUI observations distinct from required Linux GUI runs.

Use the extracted directory name from the collector. The release check also requires the [two-product procedure](#jetbrains-platform-check). The collector compares [one Build ZIP](#b23-one-build-zip) with all 18 Linux installation records and both Verifier targets.

Check the U10 remove entry and preview traces for a physical press, release and action. The diff must precede the manifest change. Verify Undo/Redo and the final workspace state. Inspect startup logs for JreHiDpiUtil and I31 for truncated LSP responses during shutdown.

The Linux GUI build retries once after 60 seconds only for Maven Central HTTP 429 resolving the Go plugin compile classpath. Review `gradle-429.log` if present and the final `gradle.log`. No scenario is retried.

From the exact candidate checkout, push the commit to `dev` and run the [collector](../tools/acceptance/r29-final-6-ci.sh) once. It requires Bash, git, authenticated gh, zip and Python 3.11 or newer. Set `BUILD_RUN_ID` to select a specific Build if multiple runs exist for the same commit. Use `DEST` to override the default Termux directory `~/home/Download`.

```bash
bash tools/acceptance/r29-final-6-ci.sh run
```

Build runs on push. Check that the repository default branch is dev and the new platform workflow is present there. The collector reads the platform run attempt through the GitHub API so it can select the exact artifact even if the local gh lacks that JSON field. If the attempt is unavailable, the archive retains the other results and validation fails.

The script waits for Build and verifies the published ZIP. It then starts Native, the platform check and one `integration-tests.yml` run with `profile=matrix`. The last two receive the same three inputs. The matrix runs Linux amd64 Dark/Light at 100%, 150% and 200% with at most two GUI jobs in parallel.

- Use `wait` to resume after interruption once all three manual workflows have been dispatched. It never dispatches. If interrupted before dispatch, confirm the workflow list first. Start only missing runs on the same revision.
- Use `download` for completed runs only. Both modes accept an optional commit after the mode. An incomplete archive can be useful for diagnosing failures.
- If the automatic Build is missing, dispatch `gh workflow run build.yml --ref dev` while the branch still points to the candidate.
- To dispatch manually, run Native, Go Tools platform check and Integration with `profile=matrix` on the candidate. Pass the same three inputs to the latter two. Then use `wait`.

## Verify evidence

The archive has one `<workflow>/run-<id>/` per selected workflow. Each contains `run.json`, the workflow log when available and named artifact directories. Build includes the two installable distributions under `go-tools/` and `remote-tools/`. Preserve failed archives. For an infrastructure retry prefer a rerun of the failed jobs on the same SHA.

If local reconciliation was skipped, extract the ZIP and run the existing validator from the matching checkout. Set REPORTS to the directory containing build, native-tests, go-platform and integration-tests.

```bash
REPORTS="r29-final-6-$(git rev-parse --short=7 HEAD)"
python3 -B tools/acceptance/final_r28.py --reports "$REPORTS" --revision "$(git rev-parse HEAD)" --output "$REPORTS/r29-final-summary.json"
```

For the unchanged dev.110 registry require `success=true` and `validatedPass=766`. The 136 unique scenarios include 78 regular Integration cases, two cold starts, 46 UI and 10 Native. Six GUI profiles produce 756 executions. Native runs once. When changing the registry update the validator, evidence bindings and totals together. Reject skipped gates or mixed revisions. Review U45/U46 live outcomes separately.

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
