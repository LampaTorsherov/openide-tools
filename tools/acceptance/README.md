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
