# Go Tools automated acceptance

The existing build and cross-platform Go checks remain the fast lane. The two new workflows are independent of it and do not install GoLand or require a GoLand license.

| Workflow | Trigger | Evidence |
|---|---|---|
| `native-tests.yml` | Relevant plugin/build/test changes, manual dispatch | `go-native-report`: Gradle logs, actual JUnit XML, HTML/JSON summary |
| `integration-tests.yml` | Acceptance infrastructure changes (including the first dev push), manual dispatch | `go-integration-report-<suite>-scale-<scale>`: logs, actual case results, screenshots, geometry, HTML/JSON/JUnit |

Manual dispatch is available after the workflow exists on the default branch. The first push that adds these files triggers both lanes without needing to merge to the default branch. The long lane defaults to `all`, scale `1.0`. After default-branch publication, `integration` and `ui` can be run separately at requested scales 1.0, 1.5, 2.0. Screenshots record actual geometry/graphics transforms, not just the requested scale.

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
