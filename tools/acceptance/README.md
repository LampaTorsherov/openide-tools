## CI runner policy (R28-G)

Push Build now has two independent host lanes (Linux and Windows, Go 1.27.5) and the existing exact OpenIDE Linux build. The old Go 1.23.2 host matrix and all macOS runner scheduling are disabled to reduce CI cost and avoid runner starvation. This is a reduced verification scope, not a change to minimum supported Go versions or portable product code. Native platform checks and the complete Linux Integration/UI suite remain unchanged, including the second real Go SDK 1.26.0 used by SDK switching. Experimental Windows desktop acceptance is manual only. Missing/cancelled jobs are not PASS; retain available reports and per-job logs independently.

## R28-G runner progress and editor-fixture isolation

Each companion case start/completion and bounded wait start/success publishes a same-run progress checkpoint; the runner prints the active case and completed records to CI stdout. No polling heartbeat resets the idle budget. After 90s without a new checkpoint capture a separate `runner-idle-*.png` and `threads-*-idle-*.txt`; after 240s stop the lane and retain final evidence. Existing individual waits and the overall budget are unchanged. Interrupted cases stay NOT_RUN; completed FAILs are retained and harness errors are separate. A failed shared editor readiness barrier aborts dependent cases. Only disposable editor-fixture setup/teardown may request an explicit refresh when source saves stale otherwise-resolved package observations; actual automatic refresh/unchanged refresh assertions still use strict readiness without intervention. I12 starts from unformatted on-disk input, not a synthetic write command that could be grouped with formatting Undo. Exact formatted/Undo/Redo text remains mandatory; formatting after prior user edits is a separate outstanding variant.

## Linux desktop prerequisite

The Ubuntu/Xvfb lane installs its desktop packages using only the hosted runner's `/etc/apt/sources.list.d/ubuntu.sources` for both APT operations. Unrelated image repositories are not needed. Global APT configuration and signature verification are unchanged; missing/empty sources or failed updates stop the lane. `desktop-install.log` is retained in the report. An installation failure is infrastructure failure, not an IDE result. The offline `test_linux_desktop.py` contracts do not run real APT.

## R28-F2 — targeted missing requirements (CI_PENDING)

Current registry: 52 IDE scenarios (27 Integration, 25 UI), seven Native methods, 312 outcomes for the Linux six-profile matrix. Fixture identity `single-module-editor-project-sdk-run-focus-v9`. I25–I27 check the actual toolbar Build, old executable preservation after a real compiler failure, and external-only workspace editor demand with changed membership. U23–U25 verify resolver notification handlers and recovery, actual icon gallery/file selection, and native Test/Debug capability boundaries. `f2_fixtures.py` validates concrete evidence and same-run screenshots. Mixed-project guard and optional Java descriptor assertions add native/product-check coverage. The exact two disposable external module directories are explicitly trusted in addition to the base fixture; GOWORK is overridden only for the external-demand scenario and restored.

The original plan now has 91 PARTIAL and one COMPLETE_DESIGN, no NOT_COVERED rows. Direct links are not full coverage or release acceptance. Native notification actions are not physical balloon clicks, the icon gallery is not automatic visual approval, and the mixed-project and unsupported-capability assertions are not exhaustive. Run the default Linux Dark/1.0 lane first (G). Target compilation and all real IDE scenarios remain CI_PENDING.

## R28-F — original plan vs implemented acceptance (CI_PENDING)

Current registry: 46 IDE scenarios (24 Integration + 22 UI), six Native tests; six-profile Linux matrix = 276 outcomes. Original approved 92-case plan is in `docs/R28_ACCEPTANCE_PLAN.md`, with exact row mapping in `r28_plan.json`. `r28_coverage.py` verifies its canonical-LF source hash, IDs, modes and mapping references. 84 PARTIAL, seven NOT_COVERED, one COMPLETE_DESIGN. Individual summary `r28` includes links and original acceptance states separately; matrix validates this field against raw evidence and never claims original release acceptance. A green lane/matrix is not the complete R28 plan. I21–I24 require operation-specific JSON and screenshots, with negative contracts in `test_acceptance.py`. Residual gaps remain explicit. Do not use prior baseline results for this revision.

## R28 keyboard, visual and native desktop expansion E (CI_PENDING)

Current registry: 42 IDE cases (20 Integration + 22 UI), six Native tests. Linux six-profile matrix = 252 results. U20–U22 test real Home/End and Tab/Shift+Tab cycles on the selected Project, global and RunManager forms at 900x640. Record nonfocusable controls separately; do not infer exhaustive accessibility. Require actual focus owner, complete target coverage, visible hit targets, reversed order, preserved settings, screenshots, solid text contrast ≥ 4.5, side-by-side label alignment and six-scaled-pixel form row spacing. Existing geometry gates retained; no pixel goldens. Stage F must still map the full 92-case plan.

### Experimental native desktop lane (Windows only)

The ordinary `integration-tests.yml` push lane remains Ubuntu/Xvfb. `native-desktop-acceptance.yml` is manual only, runs the same companion on `windows-2025`, and requires the **official archive URL and SHA-256 for the exact build and runner architecture** (Windows x64 ZIP). No guessed vendor file names, unpinned fallback, system-wide installation, WSL or headless substitutes. The packaging job builds portable product/companion ZIPs using the pinned Linux SDK. The native job verifies the downloaded archive, actual product-info build/OS/arch, distinct Go SDKs, and real mouse, Tab, reverse Tab and screenshot permissions before running the same suite. Exact native SDK availability and hosted interactive desktop permissions remain unverified; failure to acquire or operate the native desktop is an infrastructure failure, not PASS or proof of a product defect. The Windows Job Object also requires real runner validation. Do not launch the native matrix until the Linux candidate is stabilized. macOS CI is intentionally disabled; existing portable launcher code is retained, but macOS results must not be inferred from other hosts.

Dispatch after the required archive details are available:

```sh
gh workflow run native-desktop-acceptance.yml --ref dev \
  -f sdk_url="$OFFICIAL_SDK_URL" -f sdk_sha256="$OFFICIAL_SDK_SHA256" \
  -f suite=all -f scale=1.0 -f theme=dark
```

Download `go-native-desktop-report-*`, not the short-lived internal package artifact. Native reports require actual OS/arch and desktop-prerequisite evidence. Aggregate separately, for example `python3 tools/acceptance/matrix.py --reports /path/to/acceptance --revision "$(git rev-parse HEAD)" --platform Windows` (default `Linux`). Never combine different OSes or architectures into one six-profile PASS. All target runs are CI_PENDING/NOT_RUN.

## R28 SDK and RunManager acceptance expansion D (CI_PENDING)

Current registry: **39 IDE cases** (20 Integration, 19 UI), six Native tests; six-profile matrix = 234 outcomes. Fixture `single-module-editor-project-sdk-run-v5`. CI provisions both Go 1.27.5 and 1.26.0; the launcher passes the secondary absolute home through its explicit allowlist. U15 exercises native SDK switching and guarded removal with current native and resolver/LSP state, U16–U18 exercise 12 Go-specific Modify options instances through the native menu, U19 checks native copy/sharing and local XML/binding isolation. `run_fixtures.py` validates synthetic evidence independently, including local canary privacy, and report gates require screenshots. 38 local Python contract tests pass. No target execution locally. SDK registration is fixture setup, deletion is native model API, detached XML round trip is not a full restart. Remaining scenarios are listed in the coverage registry; earlier checkpoints below retain historical counts.

## R28 project-model acceptance expansion C (CI_PENDING)

Current registry: **34 IDE cases** (20 Integration, 14 UI), six Native tests; six-profile matrix = 204 outcomes. Fixture identity `single-module-editor-then-project-model-v4`. U10 adds real native workspace replacement Cancel/add, editor Undo/Redo and selected remove with exact manifest and resolver dependency-root assertions. U11 exercises eight real invalid wizard creation plans with exact rejection text and unchanged file tree / project and SDK registrations. U12–U14 exercise actual Module, Workspace and Empty creation, checking published files, dedicated native Go module, root, inherited SDK and closed-project isolation. Only the test companion is changed; no direct builder call, no simulated Undo, no injected resolution. The `project_fixtures.py` validator independently checks the exact evidence and required screenshots. 34 local Python contract tests and independent offline Go CLI fixture checks pass; all actual IDE cases are CI_PENDING.

Use the same `matrix.py` command below after CI stabilizes. Earlier A+B entries are historical checkpoints. Versioned replace, use Undo, explicit SDK/advanced creation and reopen, native root attachment/exclusion and trust transitions remain open, as do the other R28 variants.

## R28 editor acceptance expansions A+B (CI_PENDING)

The preceding FA baseline `55b3784708170838fdc50158bf30f06e3768fe64` passed all six 19-case lanes. The new registry contains **29 IDE cases** (20 Integration, 9 UI), plus the existing six Native tests. I11–I20 use actual registered editor actions/lookup/installed decorations after the original execution tests. Exact source transformations, first Undo, Redo for formatting, visible lookup contents, actual markup attributes, visible hover signature and dismissal, native inlay positions and installed relation handler/chooser navigation are required. The fixture ID is `single-module-editor-then-populated-v3`; earlier fixture reports cannot establish PASS. On failure original source, user opt-in setting and editor-owned popups are restored before continuing; a failed isolation barrier aborts remaining cases. No product test hooks or extra LSP process.

After a successful Dark/1.0 run, dispatch the other five profiles on the same revision. To validate a downloaded, extracted six-lane directory against the current source registry (including raw evidence, not just the prior summary):

```sh
python3 tools/acceptance/matrix.py --reports /path/to/acceptance --revision "$(git rev-parse HEAD)"
```

This produces `matrix-summary.json` and a nonzero exit on missing, invalid, mixed-revision or duplicate reports, or failing lanes. Expected full matrix: 174 scenario outcomes. Single-lane reports cannot themselves certify a complete matrix. The existing per-case and geometry gates remain in force. The runner/report tests use synthetic contract fixtures only (30 local PASS); actual IDE cases are CI_PENDING.

B covers default semantic/lexical styles, modifier-hover display and release, one stdlib auto-import completion, native parameter hint offsets/removal/restoration and installed relation handler navigation through the actual chooser. It does not cover custom schemes or all hover/completion/inlay variants, physical Code Vision/gutter hit testing, method relations and toggles, range/save/project formatting, or automatic import negative controls. The wider R28 plan (workspace Undo/replace, successful/invalid-plan wizard, distinct SDKs, optional fragments, Windows/macOS graphics and other uncovered cases) is not accepted by these additions. Historical notes below describe their original checkpoints.

## FA checkpoint 5 — stage V and FA-0 evidence (target NOT_RUN)

Registry: six Native methods and 19 IDE cases (10 Integration + 9 UI). New required cases I10 (real editor declaration navigation), U08 (offline populated multimodule/workspace/vendor, actual registered SDK and draft, workspace add/remove + diff Cancel/conflict), U09 (native New Project wizard modes, advanced validation and Cancel). Original single-module tests run before the populated fixture. No observation rows are injected in U08. U02 adds a delayed-source negative control to the independent table fixture. Expanded RunManager shell tests perform real Apply and Cancel; captured form controls must have an actual reachable Swing hit point. Negative geometry tests detect known regressions; no blanket pixel matching or automatic visual PASS.

Push still runs `all`, dark, 1.0 on Ubuntu. Manual dispatch selects `suite`, `scale` (1.0/1.5/2.0), `theme` (dark/light); each run is independent, not automatic six-way fan-out. Compare only reports from the same commit/build. Artifact name now `go-integration-report-<suite>-scale-<scale>-<theme>`. `summary.json` records revision, native IDE build/LAF/theme, requested and measured UI scale, fixture ID and coverage per feature. Report rejects missing/invalid scenario proof, mismatched run IDs, missing reachability evidence, wrong native theme or measured scale differing from request by over 0.02. Features lacking a scenario remain NOT_COVERED and do not alone fail CI. A mapped feature is not accepted on an infrastructure failure; no previous PASS is reused.

Not covered: full editor interactions (completion, markers, Code Vision, formatting/imports/Undo, semantic rendering, hover), actual wizard creation and invalid creation plan, workspace native Undo/replace, full distinct SDK/reference-protection and optional fragment toggle matrix, exhaustive keyboard/focus/alignment/density, Windows/macOS graphical suite and all six theme/scale combinations of one commit. Full R28 remains open. Native and Integration/UI are deliberately not run locally; owner provides CI artifacts. Independent Python contracts: 24 tests.

## FA checkpoint 3 — stage III assertions (target NOT_RUN)

## FA checkpoint 4 — stage IV assertions (target NOT_RUN)

U02 captures the contextual Project Structure pages, verifies actual resolved rows, and uses a separate populated observation fixture to check filtering, retained selection and original raw path clipboard copy. Its no-workspace case checks disabled mutation and an inline explanation. U03 exercises the six-section global draft and registered Settings entry, including CGO_ENABLED search routing. Native draft assertions include raw JSON, invalid/owned keys, Undo and Reset. Six Native and sixteen Integration/UI case IDs retained. Actual native search indexing, modal workspace use/drop/replace, conflict/Cancel/Undo and complete geometry evidence remain outstanding.

U04–U06 additionally open the real RunManager dialog through `editRunConfigurations` for default and expanded fixtures, check current resolved cwd and SDK preview, and capture first viewport and scroll endpoints. Primary target and Run/Test mode must be reachable in the first viewport. U04 invalidates package observations, opens Choose, filters and explicitly Refreshes, then selects the result in that same modal. Native template test verifies Delve and enum XML round-trip. Independent editor stress fixtures and scenario registry (six Native, sixteen IDE) retained. No target execution is claimed. Optional fragment toggling and full picker cancellation/process counts, SDK fixture, Build scroll/focus matrix and Wizard remain open.

## FA checkpoint 2 — stage II assertions (target NOT_RUN)

Product Edit/Choose stretch is a hard geometry violation within GoForm, with a negative self-check. Existing native adaptive test verifies actual environment Edit label target, natural width and count-only summary. The existing Go Tool UI scenario opens the production modal via keyboard, checks Cancel and same-count accepted edit, requires a native editor change notification and verifies Apply. Scenario IDs and native method registry unchanged. Real RunManager shell, complete per-control hit testing and populated SDK/root fixtures remain open. Independent Swing checks do not substitute for target native execution.

## FA checkpoint 1 — additional assertions (target NOT_RUN)

Native registry adds the environment draft operation test (six methods total); live template validation also checks rejected edits and preserved intent. I08 uses isolated `GOENV` inside the disposable profile for mutation/refresh assertions. U02 requires actual module and toolchain table rows in the modal owner, including a second opening; Run editors require populated effective cwd. UI captures visit nested tabs and scroll endpoints; geometry detects disabled/unreachable scroll paths and records control-width advisories. Size advisories are not yet density gates. Per-control focus/hit testing and the actual RunManager outer shell remain uncovered. Existing 16 integration/UI scenario IDs are unchanged. Historical reports are not acceptance of these new assertions.

# Go Tools automated acceptance

The existing build and cross-platform Go checks remain the fast lane. The two new workflows are independent of it and do not install GoLand or require a GoLand license.

| Workflow | Trigger | Evidence |
|---|---|---|
| `native-tests.yml` | Relevant plugin/build/test changes, manual dispatch | `go-native-report`: Gradle logs, actual JUnit XML, HTML/JSON summary |
| `integration-tests.yml` | Acceptance infrastructure changes (including the first dev push), manual dispatch | `go-integration-report-<suite>-scale-<scale>-<theme>`: logs, actual case results, screenshots, geometry, HTML/JSON/JUnit |

Manual dispatch is available after the workflow exists on the default branch. The first push that adds these files triggers both lanes without needing to merge to the default branch. The long lane defaults to `all`, dark, scale `1.0`. After default-branch publication, `integration` and `ui` can be run separately at requested scales 1.0, 1.5, 2.0 with light or dark theme. Screenshots record actual geometry/graphics transforms, not just the requested scale.

## Implementation

`goNativeChecks` uses the pinned local SDK plus the optional platform test framework. If its artifacts are unavailable, the lane fails explicitly; no different SDK is substituted.

`goAcceptanceChecks` builds a separate companion plugin depending on Go Tools. It runs only in the disposable acceptance fixture and is never included in the product distribution. No network control endpoint, new product test API, GoLand baseline or Starter/Driver dependency. This avoids assuming that JetBrains' separately published UI testing artifacts match the OpenIDE fork. It still needs an exact-SDK compile and a successful launch to verify compatibility. Linux uses an isolated Xvfb screen, Openbox and the vendor's launcher. The pinned Go/gopls installation belongs to CI only. No plugin downloader or new production network activity.

The Python runner validates archives and the pinned product info, creates an isolated project, config, system, plugins, logs and home, grants trust to the disposable fixture only, and tears down its process group. Only test evidence is collected, not the sandbox itself. Test results are bound to a fresh run ID. Missing, skipped, duplicate, malformed or stale cases, absent screenshot/geometry evidence and unsuccessful termination fail the report. The host can collect diagnostics even when startup or Gradle fails. See `cases.json` for the expected case IDs.

## Initial scope

Integration: environment, fresh Go project import/effective SDK, module resolution and native projection, real gopls connection with an opened editor, native Build (no run), Run, Test, Go Tool, and Before Launch preparation. The fixture is a single module, with no external module downloads.

UI: seven actual Project Structure pages, global Go configurable in a native configurable dialog, Build/Test/Tool editors in harness-owned modal shells, wide/narrow/restore geometry checks, actual project settings Apply/Cancel and draft Reset. Geometry assertions detect inaccessible active controls and simple overlaps; reachable scrolling is permitted. Screenshots and component hierarchies supplement assertions; no pixel-perfect baseline is imposed. The geometry validator itself has a real Swing/Xvfb fixture check.

Native: document invalidation, adaptive field geometry, live/detached Run template persistence, Before Launch serialization/clone and global settings draft isolation.

Not yet covered end-to-end: project wizard and full Settings/RunManager outer shells, multimodule workspace edits/vendor transitions, trust transitions, multiple SDK switching, gopls lifecycle races, full editor feature matrix, full SM test tree, theme changes and Windows/macOS UI. Existing R28 and GT/RA/TA cases remain open until individually mapped to executable scenarios and passed; this bootstrap does not declare them accepted.

## Triage

Send the two ZIP artifacts from the first run (native and integration/UI). A failing report is useful; do not rerun repeatedly before inspecting the cause. The workflow logs are supplementary when a runner fails before artifact creation. Each report includes revision, case IDs, statuses and diagnostic files. Infrastructure failures are not product PASS. Re-run the specific suite after fixes, then extend the scenario registry in subsequent patches. Keep explicit timeouts and deterministic state assertions; do not add manual acceptance requirements per internal fix.

## First-run compatibility (OpenIDE 263.7307.200.5)

The first integration run reached the IDE but was blocked for 25 minutes by its end-user agreement dialog (`Agreements.showEndUserAndDataSharingAgreements` in the thread dump). In the disposable profile only, the runner now uses the noninteractive `jb.privacy.policy.text=<!--999.999-->` test fixture used by [JetBrains UI Robot](https://github.com/JetBrains/intellij-ui-test-robot/blob/master/ide-launcher/src/main/kotlin/com/intellij/remoterobot/launcher/IdeLauncher.kt), with consents disabled as before. No user's profile, preferences or vendor archive are modified. A private `XDG_RUNTIME_DIR` is provided. If the companion's project activity does not publish a run-bound startup marker within 180 seconds, the runner fails and retains the screenshot/thread dump instead of waiting for the entire suite timeout. The full scenario budget is unchanged after startup. The report requires the startup marker as well as actual case results.

The first native run also exposed a missing SDK localization key (`group.Console.TableResult.ColumnsList.Popup.text`, `messages.DataGridBundle`). `CustomActionsSchema` initialization logs this through `ColumnsListCustomizableGroupProvider.registerGroups`; the fixture's strict logger turns the original lookup into a fatal exception. A scoped native-only `LoggedErrorProcessor` permits exactly that initial lookup error (message AND call site), emits an explicit compatibility diagnostic, delegates every other error to the default processor and restores it when the test ends. This is not a blanket exception allowlist or a modification of SDK files; remove the compatibility shim when the resource is fixed upstream. The document invalidation test now uses `WriteCommandAction`, as required by the actual document mutator. Neither workaround changes product code or reduces assertions. All five native and sixteen IDE cases still require successful execution. Exact-SDK compilation and execution of this follow-up must be confirmed by CI.

The follow-up native build (`fb8eed9`) reached test compilation but rejected the first shim because `UsefulTestCase.runBare()` is final. The shim now opens in `setUp()` before the platform fixture and closes after `tearDown()` (or immediately on setup failure). The original narrow match and all assertions remain unchanged. The five scenarios were NOT_RUN in that build; exact-SDK execution remains to be verified.


### OpenIDE agreement bootstrap follow-up (`fb8eed9` integration)

The second integration run compiled the product and companion successfully, but the vendor launcher still displayed the Russian OpenIDE agreement after both JetBrains UI Robot properties had reached the JVM. The thread dump again shows `AgreementUiBuilder.build` / `Agreements.showEndUserAndDataSharingAgreements`; all 16 cases are NOT_RUN. The new startup deadline worked (181 seconds rather than the previous 25 minutes). Do not increase it to work around this dialog.

The free OpenIDE distribution is AGPL-licensed (the observed dialog identifies AGPL v3.0 and links to the [license](https://www.gnu.org/licenses/agpl-3.0.en.html)). A repository owner who has reviewed and agrees to the actual OpenIDE agreement may explicitly authorize its confirmation for this exact CI distribution. In repository **Settings → Secrets and variables → Actions → Variables**, set the repository variable `GO_ACCEPTANCE_AGREEMENT_BUILD` to `263.7307.200.5`. This is not a secret. The value is intentionally build-specific; review the agreement again before changing it for a new build. Without that authorization, the runner fails on the recognized dialog without accepting it. No unrelated agreement or personal profile is involved.

The workflow builds a separate, standard Java `premain` agent, not a plugin or an SDK modification. It waits until the real agreement builder is loaded (no eager AWT initialization), requires the disposable fixture, and matches the observed modal window title, exact visible confirmation checkbox and Continue button, AGPL version and license URL. It rechecks the same components/body before acting, and clicks the IDE's own controls only on explicit authorization. It does not write fabricated acceptance preferences, intercept licensing API calls, skip generic dialogs or accept an unrecognized form. The former synthetic `jb.privacy.policy.text` override is removed; optional telemetry confirmation remains disabled in the disposable profile. The observed agreement content and action/blocker are included in diagnostics. An action is not proof of startup: the real companion startup marker and all 16 case records are still mandatory. The three-minute deadline remains unchanged.

The agent and synthetic dialog fixtures are built and tested separately under Xvfb (known, unrelated, altered form, and full `premain` runs with authorization allowed/denied). Only agent classes go into the temporary agent JAR, which is not packaged into Go Tools, the companion plugin, or the SDK. No production code, platform tests, or regular build workflow changes. Actual OpenIDE launch and compatibility of the JVM agent with the pinned native launcher remain to be confirmed in CI.

### First completed IDE suite (`04de272c`)

Native platform: 5/5 PASS (previous report). Integration/UI: 12 PASS, 4 FAIL, 0 NOT_RUN on the exact build. The agreement agent successfully advanced the known EULA. The companion actually imported the project, resolved native libraries, initialized one real gopls client, and executed Build-only, Run, Test and Tool. All seven Project Structure pages, the global configurable and the Tool editor passed their existing checks. The 100 ordinary geometry records contain no reported violations; some Run screenshots were obscured, so this is not visual acceptance.

* I09 timed out waiting for the parent process to terminate. Screenshots show a separate modal OpenIDE Pro offer, and the U04/U05 exception stacks show the EDT nested inside `UpgradeToProDialog`. The offer can block modality-sensitive Before Launch work; this is a strong explanation, not proof that the provider is bug-free. The bootstrap now watches beyond EULA confirmation and declines exactly the observed offer (heading, trial/key/Not now buttons) once via its own Not now control. Unrecognized or repeated dialogs are not closed generically. No trial, paid feature, key, license change or licensing implementation patch. Synthetic Swing fixtures and real Java premain exercise both the EULA and the delayed offer.
* U04/U05 used `-trimpath`, a resolution-layer flag explicitly forbidden in per-run overrides. The fixture now uses valid `-v` and asserts the editor round-trip. No production validation relaxed.
* U07 timed out on disabled Apply. The checkbox was changed but the report does not establish whether the popup, synthetic `doClick` input or a genuine settings notification defect prevented the native Apply action from enabling. Use actual AWT pointer events for the checkbox, Apply and Cancel, and independently assert draft modification, nonpublication before Apply and persistence afterwards. Record checkbox/draft/saved/button states. Do not force-enable Apply or invoke the configurable's `apply()` as a shortcut.
* Separate desktop and dialog failure images; wait for unrelated modal windows to disappear before geometry screenshots and native clicks. Record Before Launch task registration and preparation/execution markers. Completed scenario failures remain a failing exit but are no longer duplicated as infrastructure errors; the runner's failure list must match case records.

This is a test-only fix, not a product bug closure. The production plugin, native suite and fast build are unchanged. The actual promotion component match, I09 and U07 hypotheses, and the complete 16-case result must be confirmed by the next exact-SDK run.
