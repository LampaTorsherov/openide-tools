## R28-H.17.1 — high-DPI focus reveal and manual acceptance (CI_PENDING)

H.17 at `49b7be35fd4a962bd1dd94d6c2d977920cb4eb17`: owner reports all four 100/150% profiles green. The available 200% raw artifacts show Dark 97/98, Light 96/98; both U15 failures record a different SDK row at release than press with a stationary pointer (outer viewport moved 48/52 px). Light U36 timed out before masked observations with the focused Details control fully outside the visible region and the settings page still shown. The U36 common-cause hypothesis is not proven. The owner-reported total is 585/588 graphical outcomes, not accepted H.17; native/build for this checkpoint are not independently certified here.

Production: replace delayed, unconditional focus-owner scrolling with synchronous non-temporary AWT traversal-focus handling, nearest form ownership, and inner-to-outer reveal of the selected list row/table cell/text caret or normal control. Mouse/programmatic focus no longer moves a pointer target; explicit invalid-draft navigation uses the same bounded reveal intentionally. Existing Details page action and viewport reset remain unchanged. No special DPI branch, retries, timeout increases, or relaxed U15/U36 assertions. U36 now verifies one real press/release/action and toggle state on each Details transition and retains secret-free diagnostics even on failure. Standalone Swing Robot fixture covers a stationary SDK row, a partially clipped Details button, forward/reverse keyboard navigation and nested viewports. Local JDK 21/Kotlin 1.9/Xvfb fixture and 106 Python contract tests passed; exact OpenIDE/Java 25 linkage and actual U15/U36 remain CI_PENDING.

CI: Build and host checks still run on push/PR; Native and graphical acceptance now require manual dispatch (experimental Windows desktop remains manual). The graphical workflow defaults to `profile=partial`, with `suite=all|integration|ui`, `scale=1.0|1.5|2.0|all`, `theme=dark|light|both`; it selects the Cartesian product. `profile=matrix` ignores these three inputs and runs all 98 cases at all six profiles, with the original evidence gate; partial mode never emits the final gate even if it happens to select six profiles. Max parallelism 2 and fail-fast false retained. No previous results transferred to the new SHA. Full acceptance still requires Build, manual Native and explicit matrix at the same revision. 105 unique scenarios / 595 full executions and original 92 requirements unchanged.

## R28-H.17 — final executable matrix (CI_PENDING)

Accepted H.16 at `c63e006ffb8d320ff38bb840af7fd766ee855fba`: Build 49842333268 (both host checks PASS), Native 49842333340 (7/7), Integration/UI 49842333339 (60/60 + 38/38). Revalidated the actual H.16 raw reports and build logs; 105/105, Linux Dark 100%. H.16 evidence is historical and cannot certify H.17.

Acceptance infrastructure only: the existing integration workflow now runs all six Linux profiles on qualifying pushes (Dark/Light × 1.0/1.5/2.0; max-parallel 2, fail-fast disabled). Each profile retains fresh IDE and cold-start JVMs, exact SDK/toolchain, native theme and measured UI scale gates, and all existing case/geometry/trace contracts. Native and Build (including independent Linux/Windows hosts) remain separate workflows. The matrix job downloads the six distinct raw report artifacts from the same workflow run and independently validates their revision, unique run IDs, profile, platform/architecture, case records, feature/plan summaries and actual observations; missing, duplicate, inconsistent or failed profiles and unsuccessful job aggregates block PASS. Retain reports on failure and allow same-run failed-job reruns to overwrite the corresponding artifact names. Manual dispatch `profile=single` preserves targeted diagnostics; `profile=matrix` always runs the entire all suite. The matrix is 588 GUI outcomes (360 Integration + 228 UI) plus seven Native, 595 executions total, 105 distinct executable cases. No product changes or weakened assertions.

`final_r28.py` reconciles the three downloaded workflow runs of the exact full SHA, validates the Build/host Gradle logs and native JUnit evidence, recomputes the GUI matrix and requires equality with its CI summary. It emits `r28-final-summary.json` and fails closed on incomplete or inconsistent evidence. The CI matrix alone does not certify the other two workflows. The final gate retains separate evidence for each profile and links actual native method results to original plan rows; unverified other check names remain NOT_RUN. The original plan remains verbatim (89 PARTIAL, 3 COMPLETE_DESIGN, 0 NOT_COVERED; 0 original PASS). Passing the executable gate is not approval of the original 92 requirements or release approval. No visual/user acceptance inferred, no macOS/Windows GUI acceptance, no claim of exhaustive behavior; see individual assessments in `r28_plan.json` and H.14–H.16 residuals. The five additional profiles have not been accepted on this candidate; exact target execution is CI_PENDING.

## R28-H.16 — Editor & Visual (CI_PENDING)

Accepted H.15.4 at `efa11fc6e6dafea68396397049b7a1a982927139`: Build 49792947533 (Linux/Windows hosts), Native 49792947727 (7/7), Integration/UI 49792947619 (57/57 + 37/37). Total 101/101, Linux Dark 100% GUI, no failed or NOT_RUN cases. This is a new acceptance candidate against that tree, not final R28 approval.

- I58: invoke the installed native usages lens, inspect both actual chooser row renderers, select each row separately via Enter, and require the exact distinct caret offsets on the same line. No pixel-level lens click or filter/request-count claim.
- I59: clone the global native editor scheme, configure a distinct foreground and explicit italic for Go constants, observe installed semantic markup and scheme attributes on the same open editor, restore the original scheme and verify the baseline.
- I60: native GotoDeclaration to effective GOROOT `src/fmt/print.go`, observe the actual editor lexer and library-source classification, select the file in the native Project view under External Libraries, and verify SDK file bytes/permissions unchanged. No claim of attempted write or complete SDK read-only policy testing.
- U38: native Light/Dark switching in one IDE JVM with an existing Go editor, UI/editor background and Go icon rendering observations, screenshots and restoration of the original theme/scheme. Icon nonempty rendering is not a subjective contrast or clipping approval.

105 unique executable cases (7 Native + 60 Integration + 38 UI); full Linux matrix 595 executions. All previous cases retained; original 92 requirements/source hash unchanged. Independent scenario contracts, required same-run traces and 12 screenshots; negative fixtures reject mismatched positions, lost custom style/restoration, non-library target and invalid theme evidence. Local Python harness/desktop suite: 104/104. Exact OpenIDE 263.7307.200.5/Java 25 compilation and GUI runtime are CI_PENDING (local JDK 21, no exact SDK). No product changes. Remaining: actual cross-file same-basename collisions, chooser filtering/request-count and stale popup, imported/read-only semantic variants and restart combinations, full external source chooser labels, selected-row contrast and all visual/user approvals, as well as previous H.14/H.15 residuals. The final six-profile matrix and R28 assessment remain H.17; no original requirement promoted to COMPLETE.

## R28-H.15.4 — dual native chooser path models (CI_PENDING)

Observed H.15.3 at `f3eb8d6ce69b8efbdfb79385928e97539f971747`: Build 49784390304 (both hosts PASS), Native 49784390237 (7/7), Integration/UI 49784390090 (57/57 + 36/37). Total 100/101; no NOT_RUN or infrastructure errors. I57 passed with child PID 31474 alive before native Cancel, dead afterward, exit 137, one blocked and zero started parents, and fixture/tool removed. Both cold cases passed. U35 timed out awaiting exact tree selection and reachable OK; the desktop capture shows the requested `/opt/hostedtoolcache/go/1.26.0/x64` selected and OK visually enabled. The exact failed predicate was not recorded. Upstream idea/263.7307.200 `LocalFileChooserFactory` supports VFS and Universal NIO choosers; `FileSystemTreeImpl.getVirtualFile(TreePath)` cannot decode a `NioFileNode`, while `NioFileSystemTree.getNioPath(TreePath)` is the corresponding public JVM static helper (internal platform API). This makes a mismatched model the leading hypothesis, not a proven runtime class identification.

Decode the single real selected tree node through both path models; require the exact expected local directory, matching location field, enabled and reachable OK. Capture the node class, both decoder paths, selection count and each readiness predicate before cleanup, on both successful and timed-out waits. Independently validate the two same-run readiness records against the actual registered SDK, including negative cases for stale/missing evidence, wrong paths, multiple selection, and disabled/obstructed OK. Keep physical OK clicks, staged Cancel/Apply, registry identity and cleanup checks unchanged. No production changes, timeout increases, or coverage reductions. Target OpenIDE compilation and runtime remain CI_PENDING; original 92 requirements and matrix (101 unique, 571 executions) unchanged.

## R28-H.15.3 — lightweight progress and asynchronous chooser selection (CI_PENDING)

Observed H.15.2 at `832be9daa75b5e98768efdf3f3115c3eb61575bd`: Build 49780676439 (both host checks PASS), Native 49780676482 (7/7), Integration/UI 49780676427 (56/57 + 36/37). Total 99/101, no NOT_RUN or infrastructure errors. I52 PASS; I57 and U35 FAIL.

I57 discovery trace proves the existing IdeFrameImpl contained two matching title labels, two matching accessible titles and one Cancel. The progress UI is a lightweight overlay, not a newly created AWT Window. Discover a new Cancel by component identity with its nearest titled ancestor (or a new exact-title dialog); require a unique match, click the actual hit target including an intentional glass-pane child, and wait for the progress component and button to disappear. All real process and parent-gating checks remain. U35 failed with Button not available: OK after an earlier enabled observation; its pre-click screenshot still shows the old project tree selection while the location field contains the requested SDK. Await the actual selected VirtualFile path and enabled, reachable OK, not text alone. The acceptance-only FileSystemTreeImpl.getVirtualFile(TreePath) helper is public in upstream idea/263.7307.200; exact OpenIDE linkage remains CI_PENDING. No production changes, timeout increases or coverage reductions. Original plan and matrix (101 unique, 571 executions) unchanged.

## R28-H.15.2 — native progress discovery and physical cold editors (CI_PENDING)

Observed H.15.1 at `f37933ad97523979a63d72ced13700f71efd322d`: Build 49755569264 (Linux/Windows hosts PASS), Native 49755569173 (7/7), Integration/UI 49755569017 (55/57 + 37/37). Total 99/101, no NOT_RUN or infrastructure errors. I56, U35–U37 and extended U14/U28 PASS. I57 reached the real live child barrier but timed out discovering the progress dialog; the active-failure screenshot shows the native progress window and Cancel. I52 tabs failed mapping WelcomeScreenFileSystem LightVirtualFile to NIO even after the H.14.1 advisory flag check; I51 passed. Neither failed case is accepted.

H.15.2 restricts cold physical editor observations to the actual registered LocalFileSystem, preserving the exact physical tab set and separate rejection of virtual editors by Go LSP. I57 discovers a unique new visible native progress Window by exact title, visible label or accessible name and a unique enabled Cancel button, rather than assuming ordinary modal Dialog metadata. The existing physical hit-target click, child/handler termination, parent scheduling and blocked/no-start checks, and cleanup remain mandatory. If progress discovery fails, a window-structure diagnostic is captured before recovery. The screenshot establishes the progress UI exists, not which AWT metadata was missing; the new discovery path requires CI confirmation. No production changes, timeout increases, or coverage reductions. Target OpenIDE/Java 25 runtime pending; original requirements and matrix (101 unique, 571 executions) unchanged.

## R28-H.15.1 — Before Launch promise contract (CI_PENDING)

Observed H.15 at `7e18c26cc53169f68262c56567c145d4daab6fd9`: Build 49750026847 (Linux/Windows host checks PASS), Native 49750027095 (7/7 PASS), Integration/UI 49750026846 (94 NOT_RUN). `compileAcceptanceChecksKotlin` failed at `GoAcceptanceStartup.kt:8048`: `Promise<Boolean>` does not expose `isDone`. This is a harness compilation failure; missing runner/start/finish/environment evidence follows from the IDE not starting. No H.15 integration/UI cases are accepted by this run.

U37 now waits for the actual dialog to close (15s bound), then obtains the provider's Boolean result via the existing `blockingGet(10, TimeUnit.SECONDS)` on the acceptance worker, not EDT. Both Apply and Cancel results, immutable task binding, absence of execution during editing, serialized round-trip and subsequent native execution remain required. No production changes, new API dependencies, timeout increases, or coverage changes. Target compilation and runtime remain CI_PENDING; all H.15 and earlier residual obligations are unchanged.

## R28-H.15 — Project & Execution (CI_PENDING)

Accepted H.14.1 at `148c6faa4f829084bba4ac1a41462d8d2ba1316f`: Build 49738281038, Native 49738280939 (7/7), Integration/UI 49738281062 (55/55 + 34/34). Total 96/96 on Linux Dark 100%. H.15 is a consolidated acceptance candidate against that tree; no product edits.

- I56: isolated GOENV fixture, native Go Tool `env GOFLAGS`, per-run override, actual build-and-run linker result, native Go Test coverage marker, flag-intent separation and restored project state.
- I57: native Before Launch progress Cancel while actual Go child is alive; nonzero tool exit, child termination, one scheduled/blocked parent and zero parent starts, no parent output marker; cleanup. I36 failing-tool contract remains intact.
- U35: native SDK directory chooser Cancel, staged add then outer Cancel, staged add and Apply, reopen registry, preserve existing SDKs/files and restore fixture registry.
- U36: real project Environment and advanced JSON Apply/Cancel, local set/empty/unset, actual invocation and semantic merge, shared-state exclusion of synthetic canary, masked/unknown effective environment with provenance.
- U37: actual BeforeRunTaskProvider editor Apply/Cancel, task state round-trip and native parent execution. U14 opens all seven registered Project Structure pages in the empty wizard project; U28 verifies actual saved task association and local Go Tool binding on both project reopens.

101 unique executable cases (7 Native + 57 Integration + 37 UI); full Linux matrix 571 executions. Raw execution contracts and required screenshots are independently validated. Original 92 requirements and source hash unchanged. Target OpenIDE 263.7307.200.5/Java 25 compilation and GUI runtime are CI_PENDING. Local Go 1.23.2 confirms GOENV/GOFLAGS precedence and linker/coverage fixture behavior; it is not acceptance of native IDE execution. The full final matrix remains deferred to H.17. Remaining: other-language/mixed and Java SDK coexistence, native chooser aliases and invalid-location variants, full typed target controls and conflict matrix, root transaction failure injection, native RunManager Add/Reorder interaction (U37 opens the actual provider dialog directly), run-task persistence in a fresh JVM (U28 reopens within the existing JVM), full VCS/log/security and native OS audit, and file-target test capability boundary. H.14 residuals are not removed. No original requirement is promoted to COMPLETE merely by adding a candidate scenario.

## R28-H.14.1 — native non-file editor isolation (CI_PENDING)

Observed H.14 at `438eea3dc46a9863d668122458b12993375201bd`: Build 49692276220 (both hosts), Native 49692276189 (7/7), Integration/UI 49692276183 (54/55 + 34/34). Total 95/96, no NOT_RUN or infrastructure errors. I52, I53, I54 and I55 pass on Linux Dark 100%; I51 seed succeeds, restored-tabs phase fails before the editor-set observation, and empty phase is not reached. The actual exception at `GoAcceptanceStartup.kt:265` is `UnsupportedOperationException` converting the OpenIDE Welcome editor (`LightVirtualFile`, `WelcomeScreenFileSystem`) to NIO Path; the runner terminates this failed JVM. This is a demonstrated harness error, not evidence that Go editor restoration or LSP failed.

H.14.1 uses `isInLocalFileSystem` before NIO conversion; the exact set of all physical tabs remains required, including unexpected non-Go files. During descriptor verification, all physical tabs must be supported and every non-local editor must be rejected. Close physical editors in the tabs phase without manipulating native Welcome state; the following JVM must still have no physical editor tabs and zero gopls starts. No product edits, retries, timeout changes or bypass of native editor restoration. Independent validator still requires the exact physical tab set and process/disposal evidence; negative tests explicitly reject missing, extra and unexpectedly restored physical tabs. Local Python tests: 100/100. Target compilation and runtime CI_PENDING for H.14.1; H.14 residual requirements and the original 92-case plan remain unchanged. The full matrix remains 541 executions.

## R28-H.14 — Runtime & Workspace (OBSERVED 95/96)

Accepted H.13.1 at `3e2e517ac8a253ba3338440e27ca7fce0a602ebb`: Build 49686985838 (Linux/Windows), Native 49686985891 (7/7), Integration/UI 49686985976 (50/50 + 34/34). Total 91/91; U33 4.98s and restored settings/graph/manifest fingerprints, no infrastructure errors. H.14 is a single consolidated candidate against that accepted tree.

- I51/I52: actual separate JVM seed, restored-editor and no-tab launch for single and nested independent modules, same persisted profile/project per topology, exact native contexts/folders/editor state, one serve exec on restored demand and none without demand, three-second stable observation, native project disposal before ordinary IDE exit. Test-only gopls wrapper execs the pinned binary and logs PIDs only. Independent runner requires clean exit, distinct JVM/serve PIDs, raw native observation, matching profile and screenshot for each phase. Linux graphical matrix; optional native Windows reports explicitly do not establish cold-JVM coverage.
- I53: fixed configured native Go 1.26.0 SDK, actual effective 1.26.0 and 1.27.5; inherit/local/auto/path, explicit version and +path, Go-managed cached toolchain and real installed PATH alias, manifest-only return to local. Exact effective standard-library roots, native GotoDeclaration to physical `fmt.Println` and runtime.Version from actual native Run (local/cache/PATH), registry/settings/manifest restored. CI alone prepares the authenticated official Go-managed toolchain cache; preflight verifies offline use with GOPROXY=off and same checksum identity plus loopback-only fallback. The disposable IDE gets its own cache copy. Product performs no download of its own; no public network is configured in the actual IDE fixture. The exact cache preflight, target SDK compile and native execution still need CI evidence.
- I54: actual active go.work excluding a nested independent module, typed WORKSPACE_MEMBER failure with resolved workspace, include/remove/re-enable and GOWORK=off, actual native runs in healthy/included/independent contexts, restored baseline. No fake workspace membership.
- I55: real held loopback HTTP request before source demand (previous fixture client stopped, no editor tabs), useful native declaration navigation while resolver pending, disabling auto-sync closes actual socket without a response, retained previous graph marked package-stale and no late publication across a bounded interval, explicit Refresh observes actual HTTP 503 with nonzero query exit, restore settings and remove consumer, server, socket and worker cleanup. This is cancellation, not a naturally elapsed network timeout or DNS failure.

No production edits, no weakened existing case contracts. 96 unique cases (7 Native + 55 Integration + 34 UI); Linux full matrix 541 executions including Native, with six additional actual JVM launches inside each graphical profile. The 92 original requirements and plan source hash remain unchanged; H.14 new links are candidate evidence, not release acceptance. Local Python harness/desktop suite: 100/100; local Go 1.23.2 confirms actual outside-use failure/include recovery and symlink GOROOT. Exact OpenIDE 263.7307.200.5/Java 25 build and runtime CI_PENDING. Remaining H.14 limitations: natural DNS/transport timeout, complete environment precedence and security/resource audit, native UNC/mount and macOS matrix, exact 1.26.12 SDK, cold startup in unresolved/failed graph beyond I55 in a running JVM, and full cross-platform path/URI variants. Existing accepted cases cover adjacent subsets; none of these residuals is silently marked PASS. The H.17 final full matrix is deferred.

## R28-H.13.1 — isolate native manifest actions from the populated UI workspace (OBSERVED 91/91)

Observed H.13 at `e11700f458e7f3028a4c900ebc42d20943f57201`: Build 49678423466 (both hosts), Native 49678423603 (7/7), Integration/UI 49678423520 (50/50 + 33/34). Total 90/91, no NOT_RUN or infrastructure errors. I48–I50, U31, U32 and U34 pass. U33 failed in 0.081s at `GoAcceptanceStartup.kt:6952`, before creating directories or invoking an action; the screenshot shows the ordinary editor, no manifest dialog. The compound precondition requires root go.work to be absent, although U08 publishes and intentionally retains its populated workspace and U10 restores the previous manifest. The failure record did not separately log the three path predicates; the retained workspace is the source-supported fixture conflict, not a demonstrated product action defect.

U33 now captures the existing root manifest identities (SHA-256 or absence), native module objects, context membership and saved project draft. A temporary project-local `GOWORK=off` and `READONLY` dependency mode allow a new independent module without membership changes or the workspace vendor tree. Require actual resolved independent contexts and observed GOWORK, retain all six real prompt clicks, Cancel/creation, selection callback, duplicate-disabled and exact manifest assertions. Check original root go.mod/go.sum/go.work/go.work.sum throughout, remove only owned fixture directories, restore the exact draft and context membership, require reconciled gopls, and publish final proof only after cleanup. Independent report checks reject changed/missing manifest fingerprints, foreign/missing baseline traces, incorrect isolation mode and missing restoration. No production changes, no retry/timeout increase to mask the failure, no new scenario count. Workspace action creation is tested under independent mode, not active workspace membership or physical Project View selection.

Local Go 1.23.2 CLI fixture with a populated workspace/vendor and local replacement confirmed readonly independent root/member/new empty module queries and unchanged root manifest/vendor hashes. Python acceptance/desktop tests: 96/96. Exact Java 25/OpenIDE compile and graphical execution are CI_PENDING; the original 92-case plan and hash are unchanged (89 PARTIAL, 3 COMPLETE_DESIGN). 91 unique cases; 511 final Linux matrix executions. No original release PASS inferred.

## R28-H.13 — consolidated cross-domain acceptance (OBSERVED 90/91)

Accepted H.12.3 at `0920bf8a74ae9e9a25e09d77378d26f3cde3a4cf`: Build 49673966537 (Windows/Linux), Native 49673966261 (7/7), Integration/UI 49673966388 (47/47 + 30/30); 84/84, no infrastructure errors. All H.12.1 product fixes and physical modal event observations pass on this profile.

- I48: actual registered declaration navigation from the root module into `fmt.Println` in the observed effective SDK source root, exact opened file/offset and native library-source membership. Not a configured-vs-effective SDK mismatch test.
- I49: independent local module proxy fixtures with intentionally wrong go.sum, untrusted self-signed TLS (correct IP SAN) and a closed loopback port. Require scoped real Go query causes/exits, unaffected primary context, preserved manifests, no loaded dependency root on failure, actual failed native Run for checksum, and successful cache recovery/native Run. Separate same-run observations. No public network, host trust-store modification, or disabled certificate validation. Scratch caches are isolated by the runner. Local Go 1.23.2 CLI confirmed all five query/run outcomes; OpenIDE runtime pending.
- I50: native Run for unique default module, independent explicit module, absolute outside directory, rejection of ambiguous package base, explicit workspace external member and relative directory. Require actual working directory marker, console, real handler/exit, negative absence of runtime markers and cleanup.
- U31: create Git module without sample through native Wizard; exact manifests, repository HEAD/config/objects, resolved empty model and no source tabs/client demand.
- U32: registered Configure gopls action opens native global Go Settings with expected sections; Cancel preserves settings and client identity/event history.
- U33: registered module/workspace manifest actions with actual PSI directories and harness-supplied IdeView (not physical Project View selection). Real prompts, six pre-dispatch press/release/action traces, Cancel, exact published manifests, duplicate action disabled, selection callback and original native module model unchanged.
- U34: real configurable rejects all twelve owned top-level gopls JSON keys without persisted mutation; valid draft cancelled, not applied. Programmatic draft input and apply boundary, not a physical keyboard sequence.

91 unique cases (7 Native + 50 Integration + 34 UI); final Linux theme/DPI matrix 511 executions including Native. Full matrix deferred. No production edits or relaxation of prior scenarios. Original 92-case plan and source hash unchanged; 89 PARTIAL, 3 COMPLETE_DESIGN, no original release PASS inferred. Cold start in a separate JVM, remaining chooser/visual variants, configured vs effective SDK and other open requirements remain. Exact target SDK compilation and native runtime CI_PENDING.

## R28-H.12.3 — observe physical modal button events before delegate dispatch (CI_PENDING)

Observed `29b527f5bb04b9ca3e97200a91addeedab143320`: Build 49664663000 (both hosts), Native 49664663415 (7/7), Integration/UI 49664663288 (47/47 + 29/30). 83/84; all cases ran, no infrastructure errors. I47 passed both real A/B and B/A order traces with the disabled task omitted and the parent exit 0. All H.12.1 product fixes remain accepted on the base profile.

U10 failed at the first Add replace entry with `pressed=1`, `released=0`, `actions=1`. This is not evidence of a missing physical release: a Swing button delegate can fire the action synchronously from mouseReleased and enter a nested modal event loop before a later component MouseListener receives the same event. A real Robot/Swing regression on JDK 21 under Xvfb reproduced the old listener's missing release while the modal remained open, then its delivery after closure. The shared EDT-confined observer registers an AWT event listener before dispatch to the exact target button and an ActionListener; records press, release, action in that order; removes both listeners in finally. The actual modal fixture also checks that a click on another button is not counted. Integrate the regression into the existing goAcceptanceGeometryChecks task. No production changes, repeat clicks, sleep-based mitigation or timeout changes. U08/U10 still require one physical click per action, all native form/preview transitions and independent manifest/graph/Undo/Redo evidence. The report now requires the pre-dispatch observation source and exact event order in addition to the counts. The local Swing reproduction supports the failure mechanism; the exact OpenIDE runtime path requires CI confirmation.

84 unique scenarios, 469 final Linux matrix executions. Original 92-case plan unchanged (89 PARTIAL, 3 COMPLETE_DESIGN); remaining domains still open. Full matrix deferred; exact SDK compilation and native runtime CI_PENDING.

## R28-H.11 — inconsistent vendor metadata and fresh recreation (CI_PENDING)

Accepted H.10 at `f1aac5ccc12d44cdedfd5d0218da790efdb49990`: Build 49645980916 (both hosts), Native 49645980931 (7/7), Integration/UI 49645980859 (39/39 + 29/29). I39 23.249s; all eight declaration observations match expected physical source, canary and caret. Total 75/75, zero infrastructure errors.

Extend I38 after the accepted rename/restore phases: leave usable module cache populated and vendor active under AUTO, with GOPROXY=off, then make the existing modules.txt inconsistent. Wait for a newly published partial graph, resolved primary context, non-resolved consumer and its scoped VENDOR/VENDOR_INCONSISTENT diagnosis with nonzero real Go query exits. Invoke actual native Run once, require nonzero exit, inconsistent-vendoring console, no runtime marker and neither source canary, and preserve the invalid metadata, vendor source, go.mod and go.sum bytes/text. Repair metadata via VFS, physically delete vendor, then publish a fresh Go-generated vendor tree from outside project roots; verify three further resolved graph phases and real Run source canaries. No fallback to cache while inconsistent vendor remains, manual resolver request, retries or production changes. Independent validator requires same-run failure and execution traces and the three successful phase/run traces in addition to previous I38 evidence. Local Go 1.23.2 fixture reproduced query/Run rejection and verified all three recovery/source-selection phases; 86 Python acceptance/desktop tests passed. Exact SDK compilation and native execution CI_PENDING. 75 unique cases, full matrix 415. Original G07 now COMPLETE_DESIGN based on H.9/H.10; this is not original release acceptance (89 PARTIAL, 3 COMPLETE_DESIGN). G06 still partial pending physical navigation/D01a/D05 evidence audit; Reader Mode, cold starts, trust/disposal and other original gaps remain.

## R28-H.10 — native dependency source navigation (ACCEPTED at f1aac5c)

Accepted H.9 at `2c06624bba91e28b05aed8e2ba8ad95c123d7171`: Build 49642712717 (both hosts), Native 49642712736 (7/7), Integration/UI 49642712755 (39/39 + 29/29). I39 21.731s, all eleven graph phases and twenty-two native run observations accepted. Total 75/75, no infrastructure errors.

H.10 extends I39 with eight actual registered `GotoDeclaration` actions (two consumers in each of independent vendor, workspace ignoring member vendor, active workspace vendor, and restored independent vendor). Open only the consumer; wait for reconciled client and selected focused editor, invoke the registered action once, require the dependency editor opened by navigation, exact physical file, declaration caret and expected source bytes. Record same-run per-action traces and screenshots, capture failures before closing fixture editors, and close newly opened tabs before filesystem changes. Validator checks exact consumer and target paths, declaration range and per-action evidence. This is native action-level navigation, not a physical shortcut, Reader Mode, or native library label check. Existing eleven phases and twenty-two executions remain mandatory. No production changes. 85 Python acceptance/desktop tests passed; exact SDK compilation and IDE execution observed PASS at f1aac5c. 75 unique cases, full matrix 415.

## R28-H.9 — independent vendor vs workspace vendor (ACCEPTED at 2c06624)

Accepted H.8 at `7267ba0f4709aaa0ed392e4d2a640fe6d040731b`: Build 49638926021 (both hosts), Native 49638925983 (7/7), Integration/UI 49638925939 (39/39 + 29/29). I39 12.264s, all five graph observations and ten native executions match selected and replacement versions; restored project, zero failures or infrastructure errors.

Extend I39 with six additional graph phases and twelve native runs. Prepare two real independent module vendor trees and one real workspace vendor tree with the Go CLI and offline cache, outside the project; publish and move them through real filesystem changes and the existing VFS refresh (no explicit resolver request). Each source copy has a distinct executable canary. Require exact selected version, physical dependency/package directory and vendor metadata entry, one active workspace context versus three independent contexts, vendor-incomplete versus complete module build list, and unchanged bytes of both member vendor manifests and source files throughout workspace activation, removal/restoration, and return to independent modules. All eleven phase observations and twenty-two native run traces are mandatory and run-bound. Cleanup restores project state. The original five phases remain mandatory. No production changes. Local Go 1.23.2 verified all six additional phases and twelve actual runs; 84 Python acceptance/desktop tests passed. Exact SDK compilation and automatic IDE reconciliation observed PASS at 2c06624. Scope does not close independent vendor labels/Reader Mode/Ctrl+B, inconsistent metadata or full original R28 acceptance. Unique case count remains 75, full Linux matrix 415.

## R28-H.8 — workspace MVS and versioned replacement (ACCEPTED at 7267ba0)

Accepted H.7 at `f224c76ff86800b72e3234233adf20cf3c9dc700`: Build 49634489161, Native 49634488670 (7/7), Integration/UI 49634489120 (38/38 + 29/29). I38 16.733s, nine graph phases, seven native executions with matching source canaries, typed PROXY_OFF/nonzero exit with retained primary context, restoration and no infrastructure errors.

I39 adds a three-version checksummed local proxy and two independent modules with differing requirements. Observe independent versions, workspace MVS, a version-specific same-path replacement (retain original v1.1.0 identity, physical v1.2.0), replacement removal and workspace removal. Verify actual context keys/members, complete build list, selected version, replacement metadata, physical package and dependency roots, current native projection, ten native Run results with distinct version canaries, and restored settings/fixture removal. Independent validator requires five same-run graph observations and ten native execution traces; no explicit refresh request or retries. Local Go 1.23.2 fixture and 83 Python contract/desktop tests passed. Exact OpenIDE/Go target compilation and runtime are CI_PENDING. Scope does not close cache alias deduplication, UI binding details or the entire G05 requirement. 39 Integration + 29 UI + 7 Native = 75; full matrix 415. Original plan remains open.

## R28-H.7 local proxy / vendor mode acceptance (ACCEPTED at f224c76)

Run the default CI first: 74 outcomes. I38 must prove cold module archive absence and actual file-proxy acquisition, offline readonly reuse, vendor without cached modules, automatic vendor selection, readonly offline miss with typed PROXY_OFF/nonzero exit while primary context survives, recovery, explicit mod bypass, and automatic source changes after moving/restoring vendor. Compare each actual package directory, graph source and runtime canary. Require the nine same-run phase observations, offline miss, seven native process traces and cleanup evidence. On failure inspect the active phase and before-cleanup trace/screenshot. No retries or forced graph refresh. H.6.1 accepted on 017e8e6; Deluxe deferred.

## R28-H.6.1 — U08 workspace preview input (ACCEPTED at 017e8e6)

Observed `2b562bd31a9caabe29544322fa8e0e25c8eb6e1d`: Build 49611877353 (both hosts), Native 49611877217 (7/7), Integration/UI 49611877476 (37/37 + 28/29). Extended I27 passed in 17.915s. U08 failed waiting for the added workspace module; the desktop failure screenshot still shows the native Edit Go Workspace preview with the correct added use entry. Publication was not demonstrated. U08 retained the old generic click path, unlike U10. Reuse the already accepted U10 stable active-modal preview input for all four U08 confirmations (cancel, optimistic conflict, add, remove), require independent same-run press/release/ActionEvent evidence, and assert preview closure before waiting for add/remove graph publication. Keep the existing manifest, conflict and graph assertions, no click retries, synthetic actions or production changes. The exact cause of the missed confirmation is not proven retrospectively. 73 unique cases; target CI pending.

## R28-H.3 configured wizard and Settings Apply (CI_PENDING)

U28: create `create-module Git Ω` using the native New Project wizard; enable Git, set explicit installed SDK/local toolchain, local Mod/shared Readonly, and a disposable file GOPROXY via Advanced settings. Require exact Go files, native Git HEAD/config/objects, saved configuration, actual resolved package and observed effective Go environment, current initialized gopls with the sample open, and restoration of the original project and registry. The exact first process start count, disk chooser and full reopen are not covered. Standard Dark 100% first; 68 unique cases, full matrix after expansion.
U29 verifies native build-only Apply with unchanged graph/client and zero root events, combined Build/Dependencies Apply and actual resolution, reopened values, uncommitted Cancel and native OK restoration. It does not measure process counts or cover all seven pages.


## R28-H.2.1 ancestor workspace restoration (CI_PENDING)

Default CI, 66 outcomes. Require I32 to transition off -> auto -> explicit -> auto -> deleted -> restored -> off -> cleanup by the existing disk/VFS fixture and settings actions. After delete the graph must be module-only while the exact absent ancestor go.work remains tracked; no manual resolver refresh, synthetic file event, retries or changed deadlines. Require the actual external package after restore, no active ancestor identity in off, all previous assertions and same-run phase proofs. Host CLI fixture must emit `R28 I32 real Go ancestor workspace lookup identity PASS`. If I32 fails inspect its per-phase observations and failure state before fixture cleanup (disk, VFS, graph, candidate, pending). Do not declare the original 92-case plan closed.

## R28-H.2 expansion (CI_PENDING)

Run the ordinary push CI first: expect 7 Native, 32 Integration, 27 UI. Inspect the new I28–I32/U26–U27 phase traces and U14 empty graph assertions. Require actual target SDK/Go 1.27.5, exact manifest restoration, correct independent context status, native process exits/artifact headers, real pattern/benchmark/fuzz output, and exact wizard files. Do not retry failed gestures or skip failed case evidence. Final six-profile matrix is deferred until the remaining original requirements are implemented.

## R28-G accepted baseline / CP03-T follow-up

3a051d6: Build and Windows/Linux host checks, Native 7/7 and six Linux 52/52 IDE profiles passed on the same revision. No duplicate graphical OS matrix required by owner. For the next candidate, run ordinary push CI first: both host lanes must emit the D26-03 marker and all six CP03-T variant markers plus the final authoritative GOENV marker, using actual Go 1.27.5. Build must emit D26-03 and continue to validate product checks and both packages. Verify the default native and IDE lanes; expand the residual R28 scenarios before final same-revision six-profile acceptance. No claim of full 92-case coverage yet.

## R28-G fourteenth correction (CI_PENDING)

U15: after physically selecting the secondary SDK and invoking Use selected, assert that the same SDK remains selected and Remove is disabled without another click. All nine other physical row selections must still prove the exact press and release row; the report must reject missing, extra and incorrect traces. Inspect per-event coordinates, list origin and viewport offsets on any discrepancy. Verify all existing switch, cancellation, reference protection, real SDK resolution and removal proofs. The six profiles of 8f2fe4c had one U15 failure on Light/200%; do not carry forward previous revision PASS as same-revision acceptance. Verify compiler output: only the four documented production warnings should remain, and the companion XML checks must continue to validate serialization and local-binding canaries.

## R28-G thirteenth correction (CI_PENDING)

The companion publishes JSON with an atomic same-directory move. The runner must survive a missing progress snapshot without changing the last checkpoint or the 90s/240s idle deadlines, continue observing completed cases, and reject malformed or unreadable records. Run all 52 IDE scenarios again; U10 was not reached in d7451c1, so require its existing preview-click evidence. Complete all six profiles on the same revision only after the default lane passes. No changes to product behavior or dependency cache.

## R28-G twelfth correction (CI_PENDING)

U10 must await an active native diff preview with a stable unobstructed button before exactly one physical click per cancel/replace/remove. Both press and release must reach that button. Inspect per-phase preview-click diagnostics even on failure; action count is diagnostic, not a substitute for the original manifest/resolver, cancel, Undo/Redo and removal checks. Require all three click proofs in the final report. Re-run default lane, then complete the six-profile matrix on the same revision. Cache hits were observed on c0f7d95; no further cache changes.

## Windows Go tool-cache isolation (CI_PENDING)

On Windows, verify both custom Go SDK cache steps are skipped, setup-go v6 succeeds with the exact requested version, and independent Go host checks actually execute. On Linux, retain exact SDK cache hits and version checks. Do not restore or delete Windows runner-managed tool-cache paths. The old custom Windows cache entry is unused and can expire normally.

## R28-G eleventh correction (CI_PENDING)

U15 must reveal the exact SDK row in all ancestor viewports before the single physical click; observe no programmatic row selection and verify actual press/release, selected row, switch and removal contracts. Regress nested clipped rows (first and later rows) with the geometry self-check. Warm the dependency caches with the default lane, then complete the six-profile matrix on the same revision.

## R28-G CI cache verification (CI_PENDING)

After G.10 plus the cache follow-up, run the default lane once to populate caches, then dispatch other same-revision profiles. Confirm SDK acquisition reports `OpenIDE SDK archive cache hit (SHA-256 verified)` on a warm Linux runner with the pinned SHA-256, fresh extracted IDE and no vendor curl requests. Verify setup-go uses restored exact SDKs, gopls logs `gopls fixture cache hit` and retains version reports, and APT retains normal signed package resolution. Build, Native and Integration/UI must still actually run. Cache misses/evictions may download again; a cold parallel run is not evidence that caching failed. Check `gh cache list --ref refs/heads/dev --limit 100` and logs. Experimental Windows desktop cache is verified only by an actual Windows desktop run.

## R28-G tenth correction (CI_PENDING)

I17 must wait for actual visible `1 usage` / `0 usages` Code Vision entries in `r28_hover.go` before its sole modifier-held move, then require unchanged hit target and both installed hyperlink and definition, followed by dismissal. The independent evidence includes `usageLensesBeforeHover`. The separate decoration readiness budget matches I15; the hover budget stays 30s. Re-run Dark/150% and the infrastructure-blocked Dark/200% plus the default profile, then complete the six-profile matrix on this revision. SDK download failures are NOT_RUN, never scenario PASS or product FAIL.

## R28-G ninth correction (CI_PENDING)

I17 is the only failing scenario across the six profiles at 24d85e2. Re-run the failing profiles first; check `I17-editor-hover-input-diagnostic.json` for actual editor mouse offset/modifiers, focus/viewport events and independent underline/definition observations. `I17-editor-hover-while-active-failure.png` is captured before modifier release and fixture cleanup. One modifier-held target move, no retry after dispatch; both underline and definition and their dismissal remain mandatory. Final full matrix must be collected on the resulting revision.

## R28-G eighth correction (CI_PENDING)

Dark/100% first. U15 requires one actual press/release on the intended SDK row and its selected identity before existing Use/Remove checks. Inspect `U15-sdk-registry-switch-row-*-click.json` for click routing and selection events; no retry or programmatic selection fallback. I12 passed WITHOUT_FORMATTING at ea26d70; keep both valid Redo modes and all other gates. Other profiles and original 92-case closure remain separate.

## R28-G seventh correction (CI_PENDING)

Dark/100% first. I12 must verify exact format and Undo, dispatch real standalone Redo and record exact input or formatted output. In both modes require real typing/Undo/Redo, post-typing formatting, Undo (grouped or separate), Redo restoring exact typed text with or without formatting, and final exact formatted bytes. Both modes are PASS; summary.json/report.html record WITH_FORMATTING or WITHOUT_FORMATTING. No build/stack-specific exception. I25 and all other gates unchanged. After a successful lane, test the other five same-revision profiles; original R28 acceptance remains separate.

## R28-G sixth correction (CI_PENDING)

Dark/100% first. I12 fresh history Redo remains mandatory; inspect failure-only diagnostic for `controlGroupedUndo` and `controlGroupedRedo` (or typing-only Redo plus repeat format), and ordinary typing Undo/Redo. I25 wait for native selection rendering and stable pointer target, require a single physical press on the actual hammer and existing successful detached build evidence; retain `click-diagnostic.json` for press/started/exits. No retry of a dispatched click. U19 must continue passing. No broader profile or original-plan approval inferred.

## R28-G fifth correction (CI_PENDING)

Run all 52 IDE scenarios and seven Native cases in Linux Dark/100% first. U19 must wait for actual replacement of the original editor, toggle the copied editor's sharing checkbox, capture `sharing-draft`, then prove one stored copy with sharing/binding and unchanged original before closing. Existing detached round-trip, stale revision, deletion and privacy assertions remain mandatory. I12 must still restore exact formatted bytes with the first real Redo; on failure retain `fresh-redo-failure` screenshot and inspect `editor-formatting-undo-diagnostic.json` for writer/command state and failure-only real typing/format controls. Diagnostic controls do not rescue a failed fresh-history case. Only after a green lane, run the remaining same-revision profiles; no automatic original-plan or visual approval.

## R28-G third correction (CI_PENDING)

Run Dark/100% with 52 IDE scenarios and seven Native cases. I12 uses initially unformatted saved fixture source with no existing Undo/Redo history; verify exact format, Undo and Redo via active keymap. Editor fixture boundaries log explicit stale-package refresh (if needed); failed shared readiness aborts rather than cascading. I21/I23/I24 retain their operation-specific readiness/automatic resolution assertions. CI stdout prints current case/completed records; idle checkpoints trigger diagnostics at 90s and lane stop at 240s. Keep both interim and final dumps, runner log and case JSON on failure. Do not equate NOT_RUN with a failed feature. APT setup uses only standard signed Ubuntu sources. All actual target checks for this correction remain pending.

## R28-F2 — targeted missing scenarios (CI_PENDING)

52 IDE scenarios per profile, 312 in the six-profile Linux matrix; seven Native methods. Require I25 actual hammer action with detached build-only profile, I26 real compiler failure and unchanged old artifact, I27 external editor demand and workspace membership/session transition, U23 native notification navigation and expiration/recovery, U24 actual icon resources and file selection, U25 native Test capability boundary. Native mixed-project check preserves existing module model/SDK. No automatic visual approval. All 92 original IDs now link to checks, but this is not complete R28 coverage.

## R28-F — original-plan reconciliation and new checks (CI_PENDING)

46 IDE cases per profile. I21 requires two observed RESOLVING-to-current refreshes, same reconciled client and zero native root events. I22 requires real native Run exit 7 and exact child argv/cwd/env/stdout without changing project or editor session. I23 requires six actual VFS-driven nested-module transitions with primary package retained. I24 requires structured incompatible-toolchain failure from Go and recovery after restoring manifest. D26-03 product check separates diagnostic keys and checks deterministic order. Do not equate any synthetic contract test or linked IDE PASS to original R28 acceptance. `r28_plan.json` retains all 92 original cases and their gaps. F reconciliation complete; closure remains open.

## R28 keyboard and native desktop acceptance expansion E (CI_PENDING)

Run all 42 scenarios on Linux Dark/1.0 first. U20–U22 require actual focus cycles in both directions, complete selected enabled/focusable target coverage, visible hit points, reverse order, unchanged saved settings and concrete contrast/alignment/spacing evidence. Native desktop lane is opt-in and must pass the real desktop prerequisite and pinned native SDK validation before running the same scenarios. Do not mark the Windows/macOS or exhaustive keyboard requirements accepted merely because the workflow or Python contracts exist. See `tools/acceptance/README.md` for dispatch and report aggregation. All prior smoke assertions retained.

## R28 SDK and RunManager acceptance expansion D (CI_PENDING)

39 IDE cases per lane; 234 outcomes across six lanes. U15 requires distinct installed Go 1.27.5 and 1.26.0, native project and inherited module SDK, matching effective resolver toolchain and reconciled gopls after primary/secondary/primary switches, guards for active and draft SDK references, Cancel and unused registration removal without deleting binaries. U16–U18 require all Go-owned Modify options toggles (5 Build, 4 Test, 3 Tool): hide, restore draft, hide, Apply, reopen, show cleared defaults and Cancel; saved and local store data must remain unchanged before Apply, and required controls remain visible. U19 requires native Copy and sharing Apply, distinct local IDs/revisions, no local values in portable XML, matched/stale detached readExternal and deletion isolation. All operation-specific evidence, screenshots and existing geometry gates remain mandatory. Native and Integration/UI executed only by CI. SDK chooser, full restart persistence, GUI deletion, log fragments and additional variants remain uncovered.

## R28 project-model acceptance expansion C (CI_PENDING)

Run the existing workflow; 34 cases per lane after A+B+C. U10 must perform Cancel/Add replacement, editor Undo/Redo, Remove through the real UI, proving exact saved go.work and resolved LOCAL dependency directory after every phase. U11 must reject all eight specified invalid plans through native Create and preserve every fixture file, directory, project and SDK registration, then Cancel. U12–U14 must create Module, Workspace and Empty projects through native Create, verify actual module type, content root, inherited Go SDK and exact files, then close only the new fixture and preserve the original project and SDK registry. Required screenshots and operation-specific JSON are validated. A failed isolation barrier prevents later scenarios from running. Full same-revision matrix is now 204 outcomes. Earlier A+B notes describe the earlier candidate, not the current fixture or counts.

## R28 editor acceptance expansions A+B (CI_PENDING)

Run the existing Integration/UI workflow on the pinned build. I11 must show and accept the native cross-file member lookup; I12 must reformat the whole fixture and restore exact input/output with Undo/Redo; I13 and I14 must remove only the unused import and preserve the body edit on the first Undo; I15 must observe actual native inlay counts and both type-relation gutter directions at their declarations. I16 requires actual installed constant/variable markup and lexer attributes for number/true/false with no default italic style; I17 requires real modifier-hover hyperlink/signature and dismissal; I18 requires the chosen unimported standard-library member and exact import insertion; I19 requires native inline offsets in all four edit phases (4 → 2 → 0 → 4); I20 requires installed handler activation, native chooser cardinality, keyboard selection and the actual destination in the expected file/range. The latter is not a physical lens/gutter click hit-test. The companion restores initially valid offline fixture content, closes the editor, cancels newly owned popups and resets auto-import opt-in. Screenshots and operation-specific JSON are mandatory. All previous cases and geometry gates remain mandatory. After the first lane succeeds, use `tools/acceptance/matrix.py` on extracted same-revision six-lane reports (29 cases per lane). Do not count Python or Go CLI fixture checks as IDE acceptance. See the uncovered feature registry for remaining variants and the wider R28 plan.

# Smoke tests

## FA checkpoint 5 CI correction 11 — compact navigation

- Retain the native Project Structure list and all seven pages. At wide widths use the original vertically scrollable sidebar; when its width would leave less than 180 scaled logical pixels for the page, use a single horizontally scrollable list above the full-width page. Repeated shrink/expand must preserve selection and draft, all cells must be fully reachable, and the settings viewport must retain positive height.
- Keep U02's real pointer selection and the 900×640 → 690×520 → 540×420 → 900×640 sequence. In compact mode additionally assert that every visible page GoForm fits its actual viewport, including Details. Do not mask overflow by altering form minima, window minima, geometry thresholds or disabling scroll checks. Verify all six same-revision theme/scale profiles. Native/IDE execution is delegated to CI.

## FA checkpoint 5 CI correction 9 — modal case isolation

- U06: real focused Space press/release, verify actual button press (or opened modal) before release, modal Cancel/OK, same-count change event and unchanged saved draft before Apply. No fallback click or direct action if keyboard activation fails. Capture failures before disposing the owner; disarm an abandoned press before focus loss.
- Standalone Swing regression must reproduce the old armed-press action on focusLost and prove disarmed recovery does not invoke it; newly shown/recycled child dialogs are closed without disposing a pre-existing owner. Canceled queued modal invocation must not open late; completed invocation remains completed.
- All native modal launch tasks must complete or be canceled before the next case, and recovery must restore non-modal dispatch within the existing dispatcher budget. Failed recovery records the failing case and a harness exception; later cases remain NOT_RUN instead of running with stale modality. U08 keeps synchronous fixture VFS lookup/refresh within the bounded dispatcher and retains all content/conflict assertions. CI runs all actual Native and IDE scenarios.

## FA checkpoint 5 CI correction 8 — I04/I10 session readiness

- I04 must observe exactly one running initialized client and capture its initialization metadata in the same EDT operation. I10 follows the real mutating Tool and Before Launch cases; wait for current resolved observations, current projection, no pending resolver refresh or lifecycle reconciliation and a single initialized running session, using the existing 150s initialization budget. If the diagnostic request's session/snapshot/vision epoch changes before dispatch, discard that preflight and observe readiness again. The registered GotoDeclaration action itself is invoked exactly once, with the original 30s destination assertion. Record preflight attempts and whether the action was dispatched; do not restart gopls or trigger a refresh from the test. The deterministic lifecycle policy check must reject readiness during replacement, stop and pending native start, then accept the reconciled client. Native and Integration/UI verification remain delegated to CI.

## FA checkpoint 5 CI correction 7 — fragment viewport reflow

- Standalone geometry self-check: width-aware child inside a non-Scrollable cached parent; 686→536→898 viewport widths, actual child bounds, width-dependent heights and listener removal. The unbound negative control reproduces the stale 686-wide parent at extent 536.
- Retain U04/U05/U06 native RunManager profiles and 900×640→690×520→540×420→900×640 stress fixture, geometry and reachability assertions. Do not mask overflow with horizontal scrolling or a larger minimum dialog size. Exact-target Native and IDE checks delegated to CI.

## FA checkpoint 5 — stage V and FA-0 gates

- Geometry: actual Swing hit point, scroll reveal, top/bottom/semantic anchors and run-bound reachability traces; require at least one measured control per applicable case. Negative fixtures include occluded action, oversized +/- and stretched Edit, fixed form and disabled scroll. Focus association/keyboard Environment opening retained; exhaustive traversal/alignment/density remains open.
- Registered settings wait for the actual loading overlay to disappear before hit tests. U02 waits for current graph/packages/projection and matching modal module/toolchain rows. Separate delayed-source negative fixture distinguishes filtering retained stale rows from fresh publication.
- U04–U06 exercise default/expanded RunManager; expanded profile must save target via native Apply and discard a subsequent draft via native Close/Cancel (the native action changes label after Apply). Existing Before Launch execution assertion retained.
- I10 opens a real source editor and invokes the registered declaration action with its platform DataContext; checks same-file declaration caret, saves trace and screenshot.
- U08 creates offline member, external local dependency and go.work, builds workspace vendor, verifies removal/restoration, real observation rows and registered SDK draft. Verifies diff Cancel, exact optimistic publication conflict, externally changed bytes not overwritten, refreshed VFS/observation generation and actual add/remove use. Unexpected rejection before preview is a failure with dialog details. U09 checks actual wizard modes, advanced invalid JSON rejected and cancellation.
- Report validates expected evidence, run identity, theme and actual scale; absent features are NOT_COVERED. Full same-revision six-lane matrix, editor feature suite, native workspace Undo/replace, actual wizard creation/invalid plan, reference-protected multi-SDK removal and complete Modify options remain outstanding.

Do not run Native or actual IDE integration/UI locally for this checkpoint; owner will provide GitHub Actions reports. Python runner/report contracts passed 24/24; target gates remain NOT_RUN.

## FA checkpoint 4 — stage IV gates

- Independent observation/search policy checks: 1/100/101/250/1079 rows, distinct keys, full/raw-path filtering, sort direction, cancellation and global Settings search routing.
- U02: compact Project Structure pages, contextual details, actual resolved rows, separate populated table fixture, filtering, retained selection and exact raw path clipboard copy. No-workspace fixture asserts unavailable mutation and reason.
- U03: six global sections, direct configurable and registered Settings entry, search routing for CGO_ENABLED. Native draft test includes invalid/owned JSON, raw whitespace preservation, local Undo and Reset without publication.
- Still required: native multi-module workspace use/drop/replace, staged diff Cancel, optimistic conflict and Undo; complete width/scale/focus gates, actual Settings indexing and editor validation delivery. Exact target NOT_RUN.

## FA checkpoint 3 — stage III gates

- Product Run UI policy: labels and serialized IDs, 323 distinct package identities including duplicate names and separate workspaces, case-insensitive filtering, owned/superseded refresh cancellation, PATH/GOROOT/explicit SDK layout and missing/version/conflict states without running a launcher.
- Native template test: Delve override survives Reset/Apply and detached round-trip; verify persisted enum identifiers. Existing six native methods retained.
- U04–U06: open actual Edit Run Configurations via platform action, default and expanded, assert primary controls in first viewport at 900×640, resolved cwd, SDK preview and geometry. Independent stress fixture covers existing widths; U04 native picker starts stale and refreshes/selects in the same modal. The global settings case no longer incorrectly requires Run cwd.
- Still required: all native optional-fragment toggle/restore cases, full Build page initial scroll/override matrix, populated SDK registry and missing SDK fixture, picker Cancel/superseded context and process-count checks, Wizard snapshots. Exact target NOT_RUN.


## FA checkpoint 2 — stage II gates

- Choice fields: visible active controls, preserved draft when switching Inherit/Value/Unset, natural-width secondary action at wide/narrow/wide sizes, Metal/Nimbus layout.
- Native adaptive layout: Edit button remains natural width, label targets actual Edit action, summary excludes values. Existing native methods retained.
- UI Go Tool editor: keyboard-open actual environment dialog, cancel without changing intent, accept same-count value edit and require native editor change event before Apply; verify final configuration. Product Edit/Choose stretch is a geometry violation.
- CI must verify actual viewport behavior, native toolbar state and appearance at working/stress widths; actual RunManager shell and populated SDK/root fixture coverage are not yet complete.


## FA checkpoint 1 — automated gates

- Native: reject invalid live template edits without changing stored intent; allow incomplete template target, not incomplete executable configuration; preserve Set/Unset/Set draft value.
- I08: actual Go Tool commands in disposable GOENV; read-only command retains observations; mutating command with auto-sync off marks stale without resolving, explicit refresh recovers, auto-sync on resolves again.
- U02: resolved real module/toolchain rows appear while Settings remains modal, including reopening. U04–U06: resolved cwd is populated. Capture nested tabs and both scroll endpoints; disabled scrollbars must not make clipped controls pass.
- Product execution checks: deterministic cancellation after first published file retains completed work and does not renew replacement consent.

All target native/integration/UI gates are NOT_RUN for this patch; use CI artifacts. Real RunManager shell and full density/focus checks remain open.


## Automated acceptance lanes (initial coverage)

Prefer `native-tests.yml` and `integration-tests.yml` for automated acceptance; send their report ZIPs, not separate manual screenshots. The first infrastructure push triggers both. The actual IDE lane uses Ubuntu/Xvfb and pinned OpenIDE, Go 1.27.5 and gopls 0.25.0. See `tools/acceptance/README.md` and `cases.json` for precise scope and required evidence. Manual acceptance remains for unautomated or subjective scenarios only. No previous test result is transferred automatically to these new cases.

## RA final source checkpoint — native gates NOT_RUN

- [ ] Run optional `./gradlew -PgoNativeChecks=true :go-tools:test --tests '*GoNativeAuditTest' --tests '*GoMixedNativeAuditTest'` with exact SDK and Java 25. Verify fixture discovery and report failures, including unavailable platform test artifacts. It does not replace restart or window/DPI acceptance.
- [ ] E01: Enter and TextMate indentation beyond 64 KiB, cold large prefix, repeated edits before/after checkpoints, undo, CRLF, raw strings, comments and quoted escapes. Measure EDT latency and memory across editors.
- [ ] R06/E02: choose identical import paths from two workspaces; change GOWORK, cwd, package directory/symlink, build tags and target text after selection. Reject mismatched picker identity before compile; manual target edit permits ordinary resolution. Verify Name and package generation under current build context and no background Go process.
- [ ] R02/R03: Before Launch can prepare a package not yet generated using inherited cwd/SDK/env; graph flags accepted only in the resolution layer. Verify native actual argv and failure handling.
- [ ] D07/D09: inject failures before/after each store write, root commit and reconciliation. Preserve later independent changes where observable, reload actual baseline, show committed vs failed work; no claim of cross-store atomicity.
- [ ] U12/R07: resize and change native LAF/font/DPI in place, reopen contextual Settings after model changes, check focus and scroll fallback. Run real Build/Test/Tool template Apply/Cancel, clone, restart, share toggle and default project isolation; inspect local and shared persistence.


## RA checkpoint 2 — native scenarios NOT_RUN

- [ ] D08: corrupt each of the three core JSON layers separately (syntax, types, unknown fields), open both Settings surfaces, copy redacted diagnostic, Cancel and compare raw storage; explicitly reset one layer, reopen and preserve other layers. Change raw storage before Apply and reject. Application corruption in Project Structure routes to global Settings.
- [ ] D09: change defaults across two projects, edit one project or open another during modal validation, reject stale plan. Inject a failure mid-write and in reconciliation of one project; observe actual values, rollback result and independent other project, reload baseline.
- [ ] W03/W04: save source package/build-tag changes with auto-sync on/off; no extra graph resolution solely for source content; picker requires explicit refresh, stale selection rejected. Verify creates/deletes and excluded/cache/vendor directories, external members, exclusion changes, Windows and Unix paths.
- [ ] R05: Stop an active parallel/subtest run, verify unfinished nodes are not false assertion failures and all suites close; completed assertion failures survive. Compare nonzero command exit, unexpected EOF, truncated JSON, and repeated run.
- [ ] U05/U09/U11/U13: clipboard exact Unicode/HTML-like paths; Set empty/Unset/absent, duplicate cases on Windows vs Unix, Cancel/Apply, owned variables, narrow window and keyboard. Hover long generic names at each monitor edge. Open Help and Build chooser in the second project window and return focus.
- [ ] A02/D05: delayed SDK, gopls/Delve check, resolver and workspace edit; cancel, revoke trust, force output limit and timeout, check zero unintended child launches and no surviving child processes. Verify actual error reason and no secret output in diagnostic.
- [ ] E02: same directory with platform/tag-specific package names, external tests, unsaved header changes and stale/no observations; user can cancel and no file is created; valid explicit package, no added Go process.
- [ ] Remaining R07, U12, E01, A03: retain audit scenarios; exact SDK native harness and full CI are not replaced by standalone checks.

## GT audit candidate (all native cases NOT_RUN)

- [ ] Delay gopls completion while typing in go.mod/go.sum; verify disk unchanged, save/Undo still available, client switch, cancellation and auto-sync off. Change a go.work replacement during selection and during editing; verify no overwrite, background I/O and trust refusal. Confirm old replacement permission is cleared for new output paths/kinds, copied configurations and legacy XML.
- [ ] Test all seven pages, application Settings, wizard/Advanced and three Run editors at 100/125/150/200%, 14/16 pt, narrow/wide and back. Verify tabs, 3 visible rows, action access, Delve picker, comments, keyboard focus, long SDK path, late Detect and invalid JSON/flags navigation. Check diagnostics first and latest-only dependency display at 100/1000/10000 entries.
- [ ] Open two settings dialogs and two Go projects with conflicting defaults; check no partial global writes. Reconnect shared SDK without deleting roots. Delete an attached manifest before Apply, reject final content root removal, and validate stale targets on manual sync. Verify excluded and deleted directory events and genuine .test targets.
- [ ] Check Build-only with inactive malformed runtime arguments, hammer multi-package build, package selection cwd, test-binary arguments, output consent, truncated/oversized test JSON, EOF, and cancellation. Verify native Run template publication/reload separately (GT-R08 implementation, native gate below).
- [ ] GT-R08: for Build, Test and Tool templates with Share off, set harmless local values, confirm Apply, then restart. Two new configurations inherit independent values/IDs; changing one cannot mutate the template or the other. Cancel and native editor snapshots must not change local storage. Inspect project/shared XML for absent local paths/env and no replacement consent. Repeat with Share on, default-project templates, a second project and a malformed/old revision; no cross-project/kind leakage. Before/after reload inspect the native template default marker and matching revision, not just ordinary RunManager events.
- [ ] GT-R05: switch PACKAGE, relative/absolute DIRECTORY and relative/mixed/absolute FILES with a missing explicit base; verify disabled base preserves its old text, actual compile cwd and relative Output location match preview, long paths copy intact, rapid edits discard stale responses. No Go process or EDT filesystem read for preview. Before Launch inheritance is resolved at execution.
- [ ] GT-U14: in every observation table select an item, change status/version/details/env origin without changing identity, reorder rows and refresh. Follow a unique dependency across the 100-row page boundary. Deleted/duplicate keys clear selection; two contexts with identical names never cross-select. Previous/Next deliberately clears selection.
- [ ] GT-U17: project Apply from a different card, global defaults and wizard Advanced: invalid resolution/build flags, inherited/local conflicts, malformed semantic JSON, invalid toolchain and typed/untyped environment inputs; correct field/edit tab and focus, safe error text, no loss of unrelated edits or partial Apply. GT-U18: ordinary/default/remote projects keep global Go settings but not project structure; local dedicated Go retains all seven pages. Mixed local Go context cannot mutate host-owned roots; tooltips explain disabled actions. Reopen Settings after context changes; stale open dialog must refuse Apply.
- [ ] Repeat checksum, quote/rune/raw string indentation, generic hover at monitor edge and supplementary Unicode; run full native R28 acceptance and CI before marking any GT item accepted.

## dev.36.2.4 — CI and API acceptance

- [ ] CI fix 1. Confirm `:go-tools:compileKotlin` passes and the only permitted deprecation is K16. Verify existing before-open checks run in order, refusal prevents Go module creation, and the original frame choice and callbacks survive a successful import.
- [ ] Six host jobs, including the native Delve fixture, and the product job pass. Inspect the actual Kotlin sites, Gradle Problems and both ZIPs. On diagnostic dispatch inspect XMLB smoke, both verifier reports and the focused SDK audit. A missing or unsupported verifier result is an open gate.
- [ ] Install on clean IC-263.7307.200.5. Create Go Module, Workspace and Empty projects with Git on/off. Verify cancel and existing-file refusal. Open a directory, go.mod and go.work through File and CLI, in the same and a new window. Verify existing .idea preservation, one Go module, no JVM module, correct SDK on first demand and no pre-trust tools.
- [ ] Select Go, gopls and Delve executables with spaces and Unicode. Try a directory and an archive entry. Create Go File, Simple Application and Test. Verify one focused editor, correct selection, Undo and no late opening after close. Check both Code Vision groups, edit away a reference and verify stale results disappear.
- [ ] Add two Go Command tasks, change inheritance, disable one, reorder, clone and reopen. Check persisted fields and actual execution order. Remove the selected tool before and during editing. OK must require an explicit valid replacement. Cancel preserves the parent. Failed/canceled tools block the parent. Inspect XML for command or credential duplication.
- [ ] Exercise SDK cancellation, registration failure, removal failure, rollback and two open projects. Fail a second module commit after the first succeeds. Verify the count, baseline and safe retry. Change a root outside the dialog and verify no conflicting replay.
- [ ] Recheck L19-01–10, including cancelled launch, manual stop, only-external files and SDK switches. Confirm one diagnostic and no retry loop on adapter incompatibility. Prior editor and project acceptance remains separate.

## dev.36.2.3 corrective gate (before T04)

- [ ] Distinct SDK 1.26.12 vs 1.27.5: stage via folder chooser; Cancel leaves registry unchanged, Apply adds exactly one registration; real duplicate/alias and invalid directory rejected; Detect never registers; no unrelated Java SDK mutations.
- [ ] Create empty go.mod in Empty project: RESOLVED with main module and no packages; create first Go file, await automatic observation of package, delete last file, await empty resolved state, recreate. No manual Refresh or restart required by the user. Confirm unchanged Refresh remains no-op and ordinary source content edits do not schedule structural resolution. Actual dependency graph changes may legitimately reconcile LSP.
- [ ] Build/Environment edit and observation tabs: resize, light/dark, inspect full paths via tooltip/details, preset/custom target settings and previous Apply/Cancel semantics. Exclude chooser starts at selected content root. Go Settings first; New actions contiguous in desired order.
- [ ] Wizard: invalid module path then change to Workspace; stale validation clears, inapplicable rows hidden, no horizontal overflow; incompatible workspace Go version rejected, correct version accepted, member files unchanged. Advanced edits Cancel/OK. No directory created on Cancel or rejection.
- [ ] Numeric literals, true/false, user constants and variables upright by default in both schemes, including before semantic tokens and after restart; user explicitly selected italic remains respected. Non-Go TextMate highlighting unchanged. Inspect log for factory/link/indentation errors.
- [ ] New Go File/Test File opens without write-access editor-opening warning; package name, Undo, editor selection and Go semantic features remain correct. CI confirms remaining warnings; D10 routing hint and external-only recovery still monitored.


## dev.36.2.2 corrective gate

- [ ] File menu: Go Project Structure immediately after Settings, not below Exit; keyboard shortcut, one action, unrelated Java project unaffected.
- [ ] After CI fix 2, open Project Structure by File and Settings, visit all seven pages, open wizard Advanced and each Run editor SDK fragment in Darcula and IntelliJ Light. No editable ComboBox layout exception. Switch toolchain presets/custom and environment Inherit/Value(empty or arbitrary text)/Unset; verify reset, Apply and Cancel.
- [ ] Seven sidebar pages, normal sizing, legible paths/headers, no raw global diagnostic dump; page switching preserves edits, Cancel and Apply work. Switch light/dark and inspect DPI. Check wizard primary fields, advanced dialog cancel, SDK manager, application Go settings and native Run fragments.
- [ ] In an already resolved fixture, open main.go and let resolution settle, then cold restart with tab restored. Count real gopls starts and compare lifecycle reason/routingHint/replace difference categories. A first run without a valid hint may require correction. Two unchanged explicit Refresh operations must not restart. Modify manifest/vendor and prove hint invalidation plus actual recovery; external-only editor remains a separate W19 test.
- [ ] Enter in nested Go blocks, paired-brace split, raw strings/comments, smart Backspace; inspect idea.log for TextMate regex exception. Non-Go TextMate Enter/Backspace remains native. Recheck formatting, imports/Undo and inlay regression.


All checks pending unless STATUS says otherwise. Test only against delivered artifacts; no user-side build required. Report PASS/FAIL and the visible message or screenshot; maintainer diagnoses failures. Never include credentials or production source/logs.

## P1 — installation

- [ ] Clean OpenIDE 2026.3 open-source profile: install each ZIP separately from disk, restart and find its native test action.
- [ ] Both installed together, no Pro dependency, no startup failures, works offline; remove either plugin and check independence.

## P2 — Go vertical slice

- [ ] Fixture module opens; configured local gopls launches without a second language server. Completion, diagnostics, definition, usages and interface navigation work, without duplicate indicators.
- [ ] Change a file without saving; verify actual supported lens and semantic refresh; click count/navigation results; multi-module fixture isolation.

## P3 — Remote feasibility

- [ ] SSH Windows -> Linux without WSL, correct host-key handling, offline bootstrap. Open real remote root, no full local checkout; native Project View and editor.
- [ ] Edit/save and confirm remote content; detect externally modified file; run target Linux command with safe argv and correct cwd; record reconnect/latency limitations.
- [ ] Stop if remote root/native integration is absent; terminal-only is not PASS. WSL equivalent follows SSH feasibility.

## Subsequent acceptance

Go: toolchain settings and offline behavior, build/run (failure and whitespace/Unicode argv), native tests/subtests/rerun, real debug breakpoints/variables/steps, persistence, stop/restart and no leaked processes. Remote: FS CRUD/conflicts/permissions/symlinks, terminal resize/cwd, Git status/diff/commit, multi-host/local isolation and reconnect without data loss. Combined: all Go analysis/build/test/debug tools execute on target; correct source path mapping. Track UI responsiveness and no EDT blocking. Exact fixtures and step-by-step instructions will be added with each real probe.

## P1 probe actions (after green CI only)

Install each inner plugin ZIP from Settings → Plugins → Install Plugin from Disk; restart. Tools → Go Tools: Platform Probe and Tools → Remote Tools: Platform Probe. Expected: target build and readable class-visibility report. Go public API should link; IJent optional visibility is evidence, not an acceptance requirement. Return screenshots of both reports. Uninstall either and repeat the other. No gopls or SSH operation is expected in P1.

## P2a — local gopls

1. After green CI install the inner Go Tools dev.3 ZIP, replacing dev.1 (or dev.2 if installed); Remote Tools unchanged. Restart.
2. Open `examples/p2-go` as a trusted local project. Ensure a working Go SDK and gopls already exist locally (no plugin build required). In Tools → Go Tools: Configure gopls enter the absolute executable path, then restart OpenIDE. Empty disables on restart. Historical P2a builds forced `GOTOOLCHAIN=local`; dev.5 removes this override in accordance with the approved policy. Fixture has no external dependencies. No plugin-managed download.
3. Open `main.go`. Check the Language Services widget (gopls status) and the fixture README checks. Report completion, diagnostics and declaration navigation first; usages/implementation/hover/formatting separately.
4. Check an unsaved edit and undo. Reopen IDE, verify persistence. If startup fails, send the widget/error message or relevant redacted LSP log; do not fix or compile locally.
5. For isolation, repeat in a safe-mode project; the plugin should not launch gopls. Empty the setting and restart to disable.

No CodeLens supplement, SDK selection UI, remote support, Run/Test/Debug or full Go PSI claimed in P2a.

## P2a-fix2 — formatting (dev.4)

Install the new Go ZIP after green CI; existing gopls configuration should persist. Open a trusted local project with active gopls. Insert this valid but malformed function in an existing Go file (leave it unsaved):

```go
func formatProbe( )int{
       x:=1+2
  return x
}
```

With no selection, invoke Code → Reformat Code (Ctrl+Alt+L; whole file, not changed lines). Expect:

```go
func formatProbe() int {
	x := 1 + 2
	return x
}
```

Check actual indentation and spacing, then undo (if imports also changed, multiple undo steps may be needed). Reformat again and check completion/diagnostics/declaration navigation still work. Import optimization must remain available. No extra formatter installation. Report screenshot and whether the text changed; if not, maintainer will provide focused diagnostics.

## Engineering Probe (dev.5 Go / dev.2 Remote) — historical test

No second language server. Install both updated inner ZIPs from green CI. The historical engineering CI produced `sdk-api-audit`; routine CI no longer generates it. No local builds. `engineering-go-fixture.zip` contains two disposable projects, auto and generic. No external dependencies.

1. Settings → Go Tools Probe: enable gofumpt and Parameter and variable type hints, optionally Semantic tokens. Leave Go/Delve path fields blank if installed normally. Apply, restart. Existing gopls path from dev.4 remains; use existing Configure gopls action only if not configured. Open fresh `auto` directory as trusted project. Note if startup searches/indexes JDKs, without needing screenshots.
2. Open `probe.go`, wait until gopls running, then Tools → Go Tools: Engineering Probe. This produces `openide-go-engineering-*.txt` in temp; attach it. No production files or arbitrary project commands executed. Tool probe may take time for first Go build/cache; progress cancellable. Delve missing is SKIP, no install required. If the action is cancelled, rerun for a complete report.
3. Native UI checks: Ctrl+Alt+L in `probe.go`, `ProbeSpacing` should lose leading/trailing empty lines with gofumpt; Ctrl+Z as appropriate. Are parameter/type hints visible? On `ProbeGreeter`, Tools → Go Tools: Relations Probe; select one implementation, verify correct jump. Native gutter if any, note what appears. Run → Edit Configurations → Add → Go Probe → Run; expect go version in standard Run console. This is native run smoke, not native test/debug acceptance.
4. Open fresh `generic` as a separate project, compare visible JDK search/indexing with auto; same Go Engineering Probe report if feasible (one report per root distinguishes model). The provided generic model template is experimental; unknown module or Java activity still occurring is valid evidence, not something user should repair.
5. Tools → Remote Tools: Engineering Probe in local project; confirm read-only version command; send `openide-remote-engineering-*.txt`. Optional repeat on already available WSL project only; no WSL install or SSH target needed. Local EEL success does not prove remote SSH. EEL timeout is cooperative; no guarantee that blocking platform NIO can be interrupted.

Historical engineering acceptance collected the reports, the then-generated `sdk-api-audit` and brief observations: JDK auto/generic, gofumpt, hints, relation navigation, native Run. No need to test every approved product feature manually at this stage. All new code requires exact compilation and real IDE acceptance. Reports may contain platform class names, capability metadata and tool versions; inspect before sending. No full idea.log or source checkout needed.

## dev.6 targeted editor follow-up

No need to rerun the full engineering suite merely for these source changes. In Go Tools Probe verify gofumpt, hints and semantic tokens are selected, Apply and restart (explicit false values are preserved on upgrade). On a disposable valid Go file, reintroduce blank lines at the start/end of ProbeSpacing, Reformat Code, check blank lines removed and normal formatting still works. Check parameter and variable type inlays, with IDE-wide inlay hints enabled. If missing, saved vs session settings in report distinguish stale settings from an enabled session; server configuration acceptance and UI need separate evidence. Numeric italic styling is not diagnosed by this test. Remote deferred. CI build and runtime pending.

## Engineering gate closed; feature-release regression acceptance

No further standalone engineering-probe run requested. For the actual feature candidate, verify a fresh Go-only project with no JavaSDK/JAVA_MODULE; observe startup JDK discovery/indexing separately, reopen project, and verify unrelated Java project unaffected. Test intentional compiler error in Problems and editor (red error highlight despite unnecessary tag), real warning/hint remains at its actual severity; test numeric literal styling in default light/dark scheme; Enter indentation in nested blocks and raw strings, Undo and gofumpt. Preserve all eight successful dev.6 manual checks. Verify exact reference locations including current-file counts before claiming Code Vision. Production Run/Test/XDebugger need real application/test/stop/breakpoint UI checks, not just engineering-probe protocol results. Additional full approved feature acceptance is required before release. Remote is deferred.


## Go 0.2.0-dev.1 feature candidate

Install only the inner `go-tools` ZIP from successful CI. Keep previous working dev.6 available for rollback. No Remote Tools install. Work on a **fresh copy** of `examples/engineering-go` without `.idea`, `*.iml` or the `model-template` directory; do not remove production metadata. Open root containing `go.mod` through File > Open. Trust only the known fixture. If SDK discovery misses installed Go, set absolute Go binary path in Settings > Go, Apply, and open a fresh copy. Verify Project Structure shows Go SDK and Go module, not JavaSDK/JAVA_MODULE; separately report any startup JDK discovery/indexing. Existing projects are not automatically migrated.

1. Settings > Go: existing gopls path preserved. Clear it to test automatic discovery (if installed); Detect shows paths/versions. Set `gofumpt`, parameter/type hints, semantic highlighting, Code Vision and markers. Apply and check no full IDE restart needed; if stale report it. No network checks or auto installs. Project gopls JSON can be set to `{"buildFlags":["-tags=probe"],"env":{"GOAMD64":"v1"}}` on amd64; reset after test.
2. Open probe.go: usages near visible declarations; click usage counter and navigate. Two implementations for ProbeGreeter, value/pointer reverse markers. Check no duplicate gopls processes. Scroll/edit and check responsiveness. Code Vision may show a bounded subset, report absent markers.
3. Type `func indentationProbe() {` then Enter: one tab. Type `if true {` within block and Enter: two tabs. Undo. Check raw string/comment not modified unexpectedly. Make unused local variable; expected error underline/red, not merely grey. Numeric literals should not be italic under default color scheme. Completion and gofumpt still work.
4. Run > Edit Configurations > + > Go Build, package `.`, run; expected hello/hi. Repeat build only, verify compilation; run with cwd and explicit program arguments in another known fixture if needed. Stop/restart normal run. Config persists after restart.
5. Add Go Test, package `./...`, run; native Test Runner should show TestProbe and its slash-named subtests and pass. Intentionally fail a test on the disposable copy and rerun; check failure and output. Restore. `-bench=.`/`-race` are explicit tool flags if installed toolchain permits.
6. Add Go Tool with `mod verify`, run; output expected All modules verified for fixture. No hidden network requests. Try explicit internal proxy only if user wants it.
7. Optional manual diagnostic Tools > Go Tools Diagnostics > Go Tools: Engineering Probe for a failure; no routine probe report required. No Debug or Coverage acceptance expected in this candidate, neither is implemented. No real-project migration, full JVM isolation, full GoLand parity or remote acceptance claimed.

## Go 0.2.0-dev.6 focused regression

Use same accepted disposable project and current config. Verify Go is a top-level settings group, scrolling reaches advanced JSON, empty tool paths are filled after discovery, manual values are preserved, native executable picker and copy-only installation help work. Apply, ensure no IDE restart required. In Editor > Color Scheme > Go verify numeric/predeclared-constant keys and check 123/true/false without italics; trigger undefined identifier and unused variable, check red wavy underline. Click usages while caret is far away; popup should appear near clicked item. Check forward and reverse type and method gutter, edit/scroll and check no stale navigation or lag; supplemental markers need platform Code Vision enabled. Run Configuration fields should stay compact; existing configs still run. Test hammer/Build menu/shortcut, ensure `go build` not `go run`, console shows exit status, selected config unchanged. Test subtest tree with success/fail/skip, deep and parallel subtests and a single `t.Run("a/b", ...)` without phantom nodes. Existing working project model must still avoid observed JDK scanning. Full Build Tool Window and Rebuild not yet in scope of this patch; no additional engineering probe or remote acceptance requested.

### Go 0.2.0-dev.7 SDK follow-up

After successful CI, reopen the existing dedicated Go test project without deleting `.idea`. Run Go Engineering Probe once. Expect `Project SDK type: OpenIDE Go SDK` and `Module 1: type=OPENIDE_GO_MODULE; sdk=OpenIDE Go SDK`. Repeat on a fresh fixture if needed; no visible JDK search/indexing regression. If a valid installed Go executable is selected but SDK remains absent, report the snapshot and IDE error log; do not manually modify XML. A deliberately missing/invalid Go path must not attach an unrelated SDK. GOROOT source library presentation and debugger UI are not acceptance targets of this patch.


### Go 0.2.0-dev.8 focused acceptance

Use the existing test project and green CI plugin ZIP; do not repeat the dev.7 accepted checks except for regressions. Confirm module/workspace icons and new Go Build/Test/Tool configuration icons and suggested names (existing custom names must stay). Hover each question mark in Go settings. Disable only usages: relation markers must remain, including interface methods and concrete receivers; toggle markers independently and repeat with inlay hints disabled. On a visible file verify numeric and boolean literals in default theme without italics, including after scrolling/editing; comments/strings/error underlines and custom Go color choices should remain intact. Check Build Go Project from Run menu first, then toolbar and Ctrl+F9; command must be go build, not go run, and selection/configuration remain intact. An intentionally uncompilable test package should produce one synthetic failure node, not duplicates; restore and confirm nested tests still pass. No standalone probe, Remote, Ctrl-hover or Debug acceptance required for this patch.

## dev.10 regression acceptance

1. Add a new Go Build configuration and open its editor; Run, then Build only (menu/shortcut/toolbar). Existing configuration IDs must remain unchanged; if a profile was lost in dev.9, recreate it once, without deleting .idea.
2. In Editor > Inlay Hints > Code Vision independently enable Go usages and Go implementations; toggle gutter in Go settings. Verify each combination, including interface methods and reverse relations. Edit a declaration and scroll; no sustained request loops or typing lag.
3. Type numeric/boolean literals; check no temporary italic, and inspect built-in types. Verify error underline. Enter between paired braces in an empty function and a nested block; caret is on indented body line, closing brace on its own line.
4. Check ordinary Run and Test, nested subtests, no JVM indexing. Theme switching and exact toolbar placement remain unconfirmed until runtime.


### dev.12 targeted acceptance

Install green CI Go plugin only; keep current fixture and configuration. Ctrl+/ a nested line at one and two tabs, undo/uncomment and confirm original indentation, press Enter after the commented line, check the following statement remains in the same block. Also select multiple nested lines, comment and uncomment, verify round-trip. Keep usages, implementations, gutter and native parameter/type inlays visible, type within an unrelated function and pause: unchanged declarations should not blink, shifted anchors should follow lines, counts should refresh, no stale navigation, no typing delay. Rename/delete one declaration and verify outdated labels/markers are removed. Check separate toggles as in dev.11 if needed; note separately whether ordinary gopls parameter/type hints still blink. Check Build Go Project in Run, main toolbar and Tools fallback; Ctrl+F9/build-only must still work. Do not repeat the full checklist or engineering diagnostics.


### dev.13 targeted acceptance

Install green CI Go plugin, keep existing Go project/configuration. Check Build hammer near the main toolbar search/run controls, Build Go Project in Run menu, Tools fallback and Ctrl+F9. Confirm each invokes build-only and leaves selected configuration unchanged, ordinary Run still works. If either placement is absent, open Tools > Go Tools Diagnostics > Go Tools: Build UI Diagnostics and send the generated text report; no full engineering probe or CI SDK audit is necessary. No need to retest the accepted editor or test tree. If two projects are open, verify no fallback chooses the wrong project; a missing/ambiguous context should disable the action. Do not reset custom toolbars automatically.


### dev.14 targeted acceptance

Install green CI artifact. Check for the Build hammer immediately before the Run configuration selector in the visible navigation toolbar. Click it and verify build-only. Check Run menu (first item), Tools fallback, Ctrl+F9 and ordinary Run. If missing, rerun only Build UI Diagnostics; compare ToolbarRunGroup, NavBarToolBar, NavBarToolbar actual actions and last toolbar update. Do not reset global customization or repeat editor tests for this placement-only patch.

### dev.15 targeted acceptance

Install only the green CI Go plugin ZIP. Use a disposable dedicated Go project with a previously downloaded versioned dependency and a local `replace`; no extra engineering probe needed.

1. Reopen an existing dev.14 project. Expand External Libraries and verify the configured Go SDK exposes `src`. Navigate to `fmt.Println` and follow a symbol within the stdlib. Verify lexical and semantic colors, native Reader Mode (when enabled), and write protection; no filesystem permission changes.
2. Tools > Refresh Go External Libraries. Confirm only downloaded versioned dependencies are listed, including versioned replacements when applicable; local replacement stays editable. Repeat refresh/reopen: no duplicate roots. Change dependencies and refresh; obsolete plugin roots disappear. Offline query failure/cancel retains prior roots. No hidden Go dependency subprocess on open.
3. Open `go.mod`, `go.sum`, `go.work`, `go.work.sum`; verify directives, paths, versions, checksum, comments and punctuation have distinct configurable colors, including light/dark scheme. Project View > File Nesting enabled: sum files expand beneath their matching manifest in the same directory; an orphan sum is still visible. Check diagnostics and go.mod formatting still use gopls.
4. Check Go color page and editor categories: numeric/built-in literals, types, type parameters, constants, fields, functions, methods, locals, parameters. Toggle semantic tokens off/on; lexical syntax should remain. Check no regression in existing inlays/markers/usages.
5. Ctrl-hover, Ctrl+Click and Ctrl+B on a project symbol, stdlib symbol and external dependency symbol; check definition target, tooltip/underline, no lag, one running gopls client after refresh. Report Ctrl-hover separately from successful Ctrl+Click. Full GoLand parity is not claimed.
6. Quick regression: accepted dev.14 hammer, Build-only, Run, Test. No additional hammer inside configuration dialog. Delve and debugger UI outside this update.

### Post-dev.15 parity acceptance (targeted; run as corresponding fixes land)

See STATUS parity IDs G01–G14; not a claim that fixes are already implemented. Use an existing Go Tools project and a fresh trusted local project, two modules/SDKs where relevant, cached dependency + local replace + vendor fixture, no real corporate secrets. Untrusted project must not execute new implicit tool commands. No need to rerun all earlier probes.

- G01–G03/G14: open, save/change manifest, external branch switch, workspace/root/SDK change, dependency add/remove, local replace and vendor; no duplicate roots, no stale result from a canceled query, same model no-op, correct effective SDK in LSP/Run/refresh. For the revised policy target, confirm automatic refresh is enabled by default in trusted projects and uses configured Go environment (cached and uncached dependencies); disabling it stops automatic module queries, manual Refresh still works. No periodic retry, imposed Go network settings or independent public service requests. Check one active client and count necessary restarts separately. Reader Mode/library colors and editable local source. Preserve existing project and dedicated no-Java model.
- G04–G05: Ctrl-hover project/stdlib/dependency symbol (underline/clear on Ctrl release; normal docs setting respected), Ctrl+B and Ctrl+Click from usage and declaration (0/1/many), type and implementation navigation, manifest import/use navigation. Compare exact diagnostic text and server range vs editor underline and Problems on invalid `require`, unused local, Unicode/CRLF/tab and EOF cases. Keep valid form unmarked; preserve actual severity and quick fixes.
- G06–G10: all four metadata files and exact sibling nesting; manifest comments, block edit, folding/completion/format where available. Execute supported tidy/upgrade/vendor actions explicitly and inspect correct module, output/errors, changes and library synchronization. Vulnerability scans/actions default off in the target; no public database invocation. Test any future corporate-only opt-in using a controlled corporate endpoint with no public fallback. Check configured hints, syntax/semantic styles in two themes and existing editor after changing scheme; cross-file usages edit then click, no stale locations or flicker. Native completion/auto-import, documentation, parameter info, safe rename/quick fix, format/imports and save/commit integration as supported.
- G10 imports (reported baseline: automatic addition and manual `Ctrl+Alt+O` work; on-the-fly removal absent; save/reformat/commit untested): add a package usage through completion, remove its last use, confirm the unused-import diagnostic/quick fix and manual Optimize Imports. With on-the-fly optimization enabled, confirm automatic removal after editing settles; with it disabled, confirm no automatic removal. Test save, reformat and before-commit optimization independently where supported, manual typing/paste and aliases, blank imports and cgo `"C"`, undo, incomplete expressions, rapid delete/retype, stale asynchronous responses, and read-only library sources. No repeated edit loop, unintended import removal or regression of manual optimization.
- G11–G13: project-specific effective SDK/environment/build tags/settings, invalid tool and optional missing Delve, native Build/Run/Test target UI, context/gutter actions and configuration reuse; hammer still build-only without extra button in config dialog; build failure never runs old binary. Native tree tests for success/failure/skip, parallel/subtests, rerun selected/failed, source location, benchmarks/fuzz/examples, cancel and compile error; no duplicate failure nodes. Preserve accepted editor responsiveness and existing run configurations' behavior (pre-release schema changes must be documented if needed).

CI checks remain distinct from runtime acceptance. Mark unsupported capabilities and not-tested cases explicitly; no inferred PASS or parity percentage. Debug/Remote/Coverage/Profiling not tested in this cycle.


### dev.16 targeted acceptance

Install only the green CI Go plugin. Keep the existing project and use one disposable trusted project with cached dependencies; do not reset `.idea`.

1. Default automatic refresh off: reopen, change a manifest and verify no plugin-initiated module query; manual Tools > Refresh Go External Libraries still works. Untrusted project never starts these tasks. Enable Settings > Go > Project Go settings > Automatically refresh Go External Libraries. In a trusted project, reopen and save dependency additions/removals/versions, change go.sum externally and switch Git branches with manifest changes; after settling, verify native roots update without manual Refresh. Repeat a no-op change, verify no duplicate roots or unnecessary model commit. Rapid saved edits and a manual Refresh during auto work should converge to the latest state; failure/cancel keeps prior roots, disable auto stops pending tasks. No periodic refresh. Test only configured/approved network or already cached dependencies. Downloads with no manifest change and vendor graph are not yet guaranteed.
2. Open two trusted dedicated projects, select different installed Go executables in Project Go settings. Verify SDK names/stdlib roots, gopls functionality, `go version` via Go Tool and Build/Run use the respective selection. Change application Go path: only inheriting projects change. Reopen, verify local selection persists. Invalid selected path must not silently start gopls with a different Go. With permitted automatic toolchain resolution, run explicit Refresh and compare SDK root with `go env GOROOT`. Check no added Java SDK. Explicit conflicting PATH/GOROOT overrides remain a separate parity case.
3. Settings > Go > Go Modules > Show module maintenance actions in go.mod: verify native Code Vision lenses in go.mod (Code Vision enabled in editor settings), toggle off/on. Click Tidy in a disposable module, verify edits and errors; explicitly run check upgrades/vendor with configured Go environment. Current dev.16 exposes a govulncheck action: do not invoke it against a public database. No automatic vulnerability scans introduced; disabling the default scan action remains a target for the next implementation patch. Note which lenses actually appear; G07 is not accepted merely because settings exist.
4. G05 evidence if the underline problem persists: optional Help > Diagnostic Tools > Debug Log Settings, enable `#openide.go.diagnostics.range`, reproduce invalid inline parenthesized require, disable category. Compare emitted range and offsets with visible underline. Do not send project sources or unrelated log content. No claimed underline fix in dev.16. Ctrl-hover/declaration-to-usages and automatic unused import removal are still open, not regression checks for new behavior.
5. Quick regression: one active gopls session after sync, normal library navigation/Reader Mode, manual Optimize Imports, accepted hammer/Run/Test. A changed routing root set may restart the session; unchanged roots should not. Remote/Delve/GUI debugger untouched.

### Revised network policy acceptance (implemented in dev.17; not dev.16 defaults)

- In a fresh trusted Go project with no stored override, automatic External Libraries refresh is enabled. Resolve an uncached dependency through the configured Go proxy; verify roots converge without manual Refresh. Check saved/external changes, explicit disable (including after reopening), manual refresh while disabled, trust, cancel, no-op and failed resolution. Do not force any Go environment values or require separate cache-only/download consent. Test airgap failure retention and no polling/retry storm.
- Verify normal configured Go toolchain selection/download and gopls module requests remain possible. No independent plugin requests to public services.
- Tidy/upgrade/vendor remain explicit and usable; vulnerability lenses and automatic vulnerability analysis are off by default. Do not invoke public vulnerability databases. If corporate-only integration is later added, verify deliberate opt-in, explicit database routing and fail-closed behavior without a public fallback.


### dev.17 targeted acceptance

1. In a fresh trusted Go project, automatic refresh is selected without user action; existing explicit off remains off after reopen. Verify manual refresh still works, no changes to configured Go environment. Module actions Tidy/Upgrade/Vendor remain; no vulnerability lens with default settings. Do not execute public vulnerability scans.
2. In go.mod and go.work, Ctrl+/ toggles current line and selected lines with indentation; second invocation restores text, Undo works. No block comment syntax introduced; go.sum/go.work.sum unchanged. Go source commenting remains accepted.
3. Browse all four executable fields (Go, gopls, Delve, Project Go executable) in Settings. Choose a real executable in another directory, confirm selected absolute path is shown, Apply, reopen Settings, verify persistence. Cancel chooser leaves field unchanged. No Delve execution required.
4. Hover a project symbol, stdlib call and downloaded dependency symbol with Ctrl; also press Ctrl while cursor rests on a symbol in focused editor. Expected hyperlink style only on gopls-confirmed navigable identifiers, not whitespace or unrelated text; clear on Ctrl release, moving out, click, edit, scroll or editor close. Ctrl+Click and Ctrl+B still navigate. Quick Documentation remains native; note any unwanted popup. Custom shortcuts and declaration-to-usages not implemented by this fallback. No extra gopls session or noticeable editor stalls.
5. Change SDK in a trusted project with editor open, verify native highlighting/diagnostics recover without reopening; compare actual SDK/Go Tool version, not gopls build metadata. Widget shows a compact gopls version and opens Go settings; restart action still works. Record delayed recovery or need to reopen as failure.
6. In disposable project introduce invalid module metadata or known unavailable dependency through configured proxy; failed refresh preserves previous roots and reports safe reason and exit code. Check no raw credentials/URLs or repeating identical automatic notifications. Restore valid manifest, confirm automatic recovery. Use the existing G05 range trace if the error underline remains incorrect; no range fix claimed.
7. Quick regression: one active gopls, external libraries/Reader Mode, manual Optimize Imports, Build hammer, Run and Test. No automatic import optimization or debugger checks in this increment.


### dev.18 targeted acceptance

1. Ctrl-hover on local function, method, field, variable, stdlib call and downloaded dependency: underline as in dev.17, brief definition popup near the symbol, no full documentation replacing it. Test Ctrl pressed without moving mouse; release/move/edit/scroll/focus loss removes both. A click while the popup is visible must not be consumed by it. Normal hover and Ctrl+Q remain native.
2. From a function declaration with two calls (including one in another file), Ctrl+Click and Ctrl+B both display usage choices, excluding the declaration. Select each and verify target. One usage navigates directly, zero gives a non-modal no-usages hint; server failure must not be displayed as zero. Check methods/types/fields/local variables, shadowed names, and a caret at identifier end.
3. From an ordinary usage both gestures still jump to definition; test project, stdlib, external dependency and non-Go editor navigation. Test fast consecutive navigation, edit/close while waiting, cancel references search and check no stale popup/jump. Compare latency against dev.17; check one running gopls.
4. In a valid package unused private declarations retain gopls dimming. Introduce unused local variable (compiler error), then remove it; expect error severity preserved and private-symbol dimming recovers as previously observed. No custom analyzer is expected to dim during invalid code.
5. G05 range diagnostics and G10 automatic imports remain open, not claimed fixed. Other dev.17 checks remain individually open until reported.


### dev.19 targeted acceptance

1. In a valid disposable project, call `sync/atomic.AddInt64` twice and open its Go declaration (if bodyless in selected SDK); confirm Ctrl-hover and Ctrl+Click/Ctrl+B on declaration find supported usages, including cross-file usage. A real bodyless Go declaration with assembly implementation must not silently lose navigation; this action prioritizes usages over assembly definition when exact symbol is confirmed. From call site normal navigation must still work. Check ordinary project function with 0/1/many uses again.
2. In selected SDK `src/builtin/builtin.go`, hover `print`/`println`; if gopls returns exact hierarchical function selection, underline/brief definition should be available even without a definition target. Clicking declaration reports builtin usage search unsupported; no false zero usage Code Vision. A call in valid Go code still navigates to builtin declaration. Do not expect true builtin reference enumeration from gopls.
3. Compare compact Ctrl-hover to normal hover in both themes; padding, legibility, no raw markup or focus stealing; clear on release/move/edit/scroll. In Settings > Keymap reassign Goto Declaration or Usages to a different modifier+single click, check matching underline and navigation, then restore default. Native quick doc and accepted chooser still work.
4. In a trusted disposable module with removable downloaded dependency, save source changes, click Tidy and observe go.mod/go.sum and External Libraries without switching files or manually refreshing. Repeat Upgrade/Vendor as applicable. Auto refresh off: no automatic library query or command-triggered saving; explicit refresh still works. Check no duplicate commands, no repeated polling, failure retains roots. If delay persists use `#openide.go.libraries.sync` debug category to separate queue time, query time and model commit; no raw sensitive data in logs. Already-dirty manifests should not be force-saved by callback. No public vulnerability checks.
5. In Settings > Tools > Actions on Save enable native Optimize Imports if available for Go; remove last usage, save, verify import removal; verify manual Ctrl+Alt+O, then turn setting off and test no implicit optimize. Check blank imports/cgo, Undo and read-only sources. On-the-fly removal while typing remains open; G05 diagnostic range trace remains available. Do not infer completion of either backlog item from manual action success.


### dev.20 targeted acceptance

1. Turn native Actions on Save > Optimize imports off temporarily. In Settings > Go > Imports enable Optimize unused imports on the fly (off by default); remove the last use of a package from valid Go code, leave focus and caret in the edited body, wait for the quick fix without saving. The unused import should disappear; used, blank and cgo imports must remain. Check several unused imports, alias imports and import blocks. The action must not add imports or reorganize unrelated imports. Check normal Auto Import, Ctrl+Alt+O and native on-save optimization separately.
2. Edit incomplete code with another compiler error, edit rapidly while a request is pending, move caret to imports, use completion, switch tabs and close editor. Automatic deletion must not apply a stale edit. Undo the removal, wait, verify it is not immediately repeated; Redo should also not rearm. Verify no forced save, no writes to library/read-only files, disabled option remains off on reopening Settings, toggling does not restart gopls. Unsupported/ambiguous quick fix must fail closed; explicit optimize remains available. Report if the conservative versioned action never fires in the selected gopls version.
3. Open a file declaring a function and a second file calling it. With both visible, add/remove calls in the second file; check usage count updates in the first without editing/reopening it. Test unsaved edit and external saved edit, rename/delete, and cross-file interface implementation change. Move a target while its usage chooser is open; stale selection must not navigate. Check normal Ctrl+B/Click and gutter after results settle.
4. Open a Go file with more than 32 visible declarations (for example 40 consecutive small package variable declarations in a tall viewport). Check hints progressively reach later declarations; resize/scroll while processing, edit another file, and confirm obsolete passes are discarded. No persistent pending loops, noticeable UI stalls or extra gopls processes. Timeouts must not be shown as zero usages. Compare count/marker consistency after edits.
5. G05 not fixed: for a wrong manifest underline capture `#openide.go.diagnostics.range` trace and actual affected text/screenshot. Do not mark diagnostics fixed based on this increment. Full native Show Usages and documentation renderer remain open. Minimal regression: navigation, semantic highlighting, module Tidy/refresh, accepted native Optimize Imports on Save. No debugger testing required.


### dev.21 targeted acceptance — stale cross-file locations and New actions

1. Repeat dev.20 cross-file fixture: open main.go and worker.go, add/remove call and implementation, delete worker.go with a usage, recreate it under the same name, rename/move/copy it, delete and Undo. Keep declaring editor open; no manual reopen or gopls restart. Wait for bounded refresh; counts/markers converge, no phantom usage in deleted file, no `Go usage source unavailable` or silent chooser failure. Test deletion of just a method body/declaration while the file remains. If the server is still loading, no fabricated `0 usages`; eventually true zero on successful empty response.
2. Ctrl+B/Ctrl+Click on declaration with 0/1/many references, Code Vision chooser and implementation gutter: valid cross-file/closed-file target opens exact current location; delete or rename a target while popup is open, then choose it. Stale jump rejected with retry message, no wrong line. Test file paths with spaces, # and non-ASCII on Windows. Ordinary definition and bodyless/builtin hover still work, custom keymap still works. Confirm no lag or flicker during normal typing or large viewport; only one gopls.
3. Project view New / Alt+Insert: Go File and Go Test File available in writable Go source directories (not GOROOT, libraries, excluded/non-Go project). Empty file uses existing package even if neighboring file closed, Simple application has main, Go Test File appends `_test.go` once. Input with/without .go works, no overwriting existing files, invalid names/Cancel create nothing, created file selected/open, Undo works. New directory fallback valid; no toolchain commands/network requests.
4. G10 accepted in dev.20: only smoke on-the-fly unused import, Undo, Ctrl+Alt+O and on-save import optimization. Build/Run/Test and library synchronization unaffected.


### dev.22 targeted hotfix acceptance

1. Install dev.22 after CI. In a writable Go package use New > Go File > Empty file, then Simple application in a suitable empty directory, then New > Go Test File. For each, confirm correct file name/content and opening, and no new IDE Internal Errors (`Unknown bundled file template`). If dev.21 already left a file behind, choose a fresh name.
2. Check Cancel, duplicate-name rejection, Undo and absence of unexpected duplicate New actions. Resume all outstanding dev.21 checks; no changes to navigation or Code Vision in this hotfix.

### Go 0.2.0-dev.23 — SDK startup hotfix

Install green CI artifact. Keep earlier dev.21/dev.22 acceptance open. Use an installed Go SDK and fresh trusted local directories; no plugin-managed install or environment overrides.

1. Open a fresh Go module with no .idea, automatic External Libraries on. Verify Go SDK (GOROOT/src) appears without reopening or pressing Refresh, including a module with no dependencies. Reopen; no duplicate SDK/root entries, no Java SDK.
2. In a dedicated empty Go project before go mod init, SDK appears with no dependency roots and no module-not-found warning. After explicit go mod init, automatic synchronization picks up the new manifest. A valid go.work with no top-level go.mod must still resolve its module graph.
3. Open a fresh module where go env succeeds but go list fails (e.g. unavailable dependency via configured proxy). SDK remains present/attaches while old dependency roots are preserved and module failure is reported. Restore valid manifest and verify convergence.
4. Disable auto refresh; local installed SDK still attaches on open, automatic module queries stop. Manual Refresh works. Safe mode must not execute automatic Go commands; trusting the project resumes automatic sync if enabled. No implicit migration of an existing generic/JVM project.
5. Change SDK while sync is running, verify late results never revert selection. Navigation into stdlib works after attachment. If missing SDK persists, note whether Tools > Refresh Go External Libraries is available and optionally provide relevant lines from `#openide.go.sdk` and `#openide.go.libraries.sync` without unrelated logs.


### Go 0.2.0-dev.24 — Import recovery and native project wizard

- Enable on-the-fly imports and disable on-save optimization for isolation. Add and delete fmt calls repeatedly, including a whole call with parameter inlays; pause, switch tabs/windows, autosave and return. Unused fmt disappears without reopening, no ghost hints remain. Existing imports, blank imports, completion, other compiler errors, Undo/Redo and manual optimization retain prior behavior. A file merely opened with unused imports is not automatically mutated until an eligible edit. No lost text or repeated server restarts.
- From Welcome / File > New > Project choose Go. Check executable picker, inherited and explicit SDK, default and custom module path, optional sample, invalid path/SDK rejection, cancellation, and existing file preservation. Newly created project has dedicated Go module, go.mod, chosen SDK in External Libraries and working gopls; sample compiles/runs when selected. With sample disabled no main.go is created.
- In a dedicated Go project, generic New > Module must not open the JVM module wizard. In a separate JVM project generic New Module and native Java functionality remain available. No nested Go module creation or full project structure policy is claimed by this increment.
- Recheck dev.22 file templates and dev.23 SDK attach when opening existing fresh directories. Existing navigation, Code Vision and Run/Test regressions remain in their prior checklists.


### Go 0.2.0-dev.25 — dev.24 regression scenarios

- Existing dedicated Go project: New → Module absent from context menu, File/New and Alt+Insert; Java/Kotlin projects retain the original actions.
- File/New Project and Welcome/New Project: Go appears once under New Project, not Generators; Name, Location, Go executable, Module path, sample checkbox and Create on one screen. Invalid SDK/path prevents creation. Create with and without sample; check go.mod, module type, SDK in External Libraries, and working gopls; cancel must not create files. No overwrites of existing source or manifest.
- With on-the-fly imports enabled and Optimize Imports on Save disabled, type `fmt.Println()` via completion, let the parameter hint appear, delete the entire call, without saving. Import must disappear and the displaced hint must be gone without reopening. Repeat with rapid typing/deletion, Backspace, selection delete, switching editor/window, Undo/Redo, aliases, used and blank imports and cgo. Repeat with auto imports disabled (hint still disappears, import remains).
- No continuous LSP restart, excessive flicker, or mutation of unrelated files. If reproduction persists, debug categories `#openide.go.imports.auto` and `#openide.go.lsp.recovery` distinguish request admission, returned action count and cache invalidation; no source text/path printed by our new logs.


### Go 0.2.0-dev.26 — Build hotfix

- CI must compile GoAutoImports and GoLspIntegration with the target SDK and pass goProductChecks. The four Diagnostic.message type errors from dev.25 must be absent.
- After a successful build, run the dev.25 regression scenarios above unchanged, including unused imports with the opt-in enabled. No separate full acceptance is required for the message adapter.


### Go 0.2.0-dev.27 — focused editor and Go-only UI regression

1. Existing dedicated Go project, no recreation: File > Project Structure and context Open Module Settings/F4 must not expose the generic JVM UI; Go settings and Go SDK selection still work. New Module stays absent. Non-Go project retains both original actions and module wizard. No global SDK table changes.
2. In a newly created Go project, exactly one hammer in the active toolbar; it builds without running. Ctrl+F9 and Build/Run/Tools menu actions still work; normal Run/Test unchanged. If duplicate persists, use existing Build UI Diagnostics, not global toolbar reset.
3. Enable Go > Imports > Optimize unused imports on the fly, temporarily disable Optimize imports on Save. In a valid Go file add fmt.Println("hello"), wait for hint and import, delete the entire call by line selection and Backspace. Expect unused import removed without save, and parameter hint gone without reopening. Repeat with CRLF/LF, alias, multi-import block, completion and Undo; used/blank/cgo imports must survive, malformed/other-error code must not be automatically altered. Add a new call after deleting the previous one: hint returns at the new valid location. Test adjacent unaffected hints.
4. If either editor failure persists, enable `#openide.go.imports.auto` and `#openide.go.lsp.recovery` in Help > Diagnostic Tools > Debug Log Settings before reproducing; collect matching lines from idea.log, not all project source. Logs distinguish hook arrival, admission, action counts/version, validated edit count and application, deleted-range renderer class and server/editor hint counts. `serverCount=-1` is ambiguous. If necessary use a disposable project for the official platform LSP trace; raw trace can contain source paths and text, so inspect/redact before sharing. Disable debug logging afterward.
5. Wizard regression only: Go remains under New Project with fields, creates go.mod and optional valid sample. The already confirmed wizard/menu fixes must not regress. Full remaining dev.21–26 acceptance remains open.

### Go 0.2.0-dev.28 — build-only hotfix

Pass exact SDK CI, then execute the dev.27 focused editor and Go-only UI regression checklist above unchanged. No separate runtime scope.


### Go 0.2.0-dev.29 — focused log-driven acceptance

1. Existing dedicated Go project and fresh Go project: one visible Go hammer. Build UI report (if needed) must show `OpenIDETools.GoBuild` and not `CompileDirty` in visible NavBarToolbar. Go hammer and Ctrl+F9 build only; native Java/Kotlin build action remains in non-Go project. Project Structure and New Module remain hidden only in dedicated Go projects.
2. Enable Go Imports on-the-fly, disable Optimize Imports on Save for isolation. Type `fmt.Println("smt")`, wait for hint and import, delete via rapid Backspace and via selecting the entire call. Both import and hint disappear without file reopening. Repeat with CRLF and LF, aliased import, spaces/Unicode in project path, multiple imports and neighboring valid hints. Keep Undo/Redo, other errors, used/blank/cgo imports and manual optimize behavior. Test inlay cleanup with automatic imports disabled too.
3. If failing, use the same two debug categories. Import trace now includes `sameUri` (decoded/physical identity) and `rawUriEqual` separately. Expected: sameUri=true, validated edit count and applied versioned edits. Inlay trace distinguishes matched/ambiguous display evidence, successful serverCount (including zero), number cleared, and failed/timeout responses. No source/URI/label text is logged by these categories. A failed request must not clear an inlay. New call restores its hint; adjacent unaffected inlays and Code Vision remain intact.
4. Exact SDK CI and the earlier regression checklists still gate final acceptance; this hotfix does not claim complete parity.

### Go 0.2.0-dev.30 — cleanup regression checks

Run dev.29 focused acceptance unchanged; dev.29 behavior was not yet confirmed when the cleanup was prepared. Additional tests:

1. With imports opt-in enabled, remove the last usage, switch tabs/window immediately before and while the action is fetched, return to editor; close completion with Escape and move caret out of the import region. Valid deferred work resumes on editor events, with no repeat request for an already validated edit. Make another edit or Undo before resuming; stale plan must not mutate source. Test multiple unused imports, aliases, used/blank/cgo imports and unrelated compiler errors. No periodic retry messages when idle, even on an unavailable action.
2. Repeat type/delete `fmt.Println("smt")` in valid code, quickly and slowly, with imports on/off, and adjacent valid hints. One coalesced recovery per current destructive edit sequence, no timed retries on failed/malformed responses; never remove a neighboring hint or one with ambiguous ownership. If recovery fails, keep diagnostic categories and report evidence rather than adding sleep/retry.
3. Cross-file Code Vision: add/remove usage and implementation; create/delete/rename/recreate files; no ghost targets or false zero. Observe automatic updates without reopening, including a successful empty result and more than 32 visible declarations. If a valid count remains absent until a further event, record as regression. No synthetic deletion notifications or second revision 1.4 s later.
4. Change project SDK while source is open; normal native semantic tokens, diagnostics, hints and our Code Vision recover without forced daemon restart or reopening. Verify clean project SDK attachment, Tidy refresh, Ctrl-hover, Run/Test and one hammer remain functional. Exact SDK build and full product checks are still required.


### Go 0.2.0-dev.32 — URI and editor regression

1. Existing project on the home Windows PC: keep on-the-fly imports enabled, on-save optimization disabled for isolation. Type `fmt.Println("smt")`, wait for hint and import, delete the call, wait for the normal diagnostic. Expect removal of import and hint, without reopen. Repeat in paths containing spaces, Cyrillic and literal `%`; include installed SDK under Program Files. Verify Ctrl+B and usages in project and SDK. One hammer must remain.
2. If either symptom persists, enable `#openide.go.imports.auto`, `#openide.go.lsp.recovery`, and `#openide.go.lsp.paths` before reproducing; collect new dev.32 lines. The path category explicitly logs local file URI and VFS path; inspect/redact before sharing. The other categories contain predicate outcomes and evidence counts, not source content. No more timed retry or broad invalidation candidates without evidence. Re-run outstanding dev.30 regressions separately.


### Go 0.2.0-dev.33 — imports and native inlay isolation

1. With automatic unused imports enabled, complete `fmt.Println("hi")`, delete the call, wait for the existing idle debounce. Expect one source.organizeImports request and versioned removal. Test single and grouped imports, multiple diagnosed removals, alias/blank imports, comments, incomplete code, caret/selection and Undo/Redo. Unsupported or broader edits must be left for manual Optimize Imports; Ctrl+Alt+O remains independent. Missing native unused-import Quick Fix is upstream, not acceptance for the automatic feature.
2. With the ordinary gopls executable, type and delete `fmt.Println("hi")` and separately remove one hint while an unrelated type hint remains. No recovery timer or renderer manipulation is present. If a ghost remains, record native language-services RPC. Optional standalone diagnostic probe (not distributed as a production plugin) converts only successful null responses to textDocument/inlayHint into []; repeat the identical scenario and compare. Record whether direct/normalized behavior differs; do not mark fixed without actual IDE evidence.
3. Re-run dev.30 regressions (deleted-file usage, SDK switch) and dev.31 single-hammer check. No changes to Remote.

### Go 0.2.0-dev.34 — ordinary gopls inlay acceptance

1. Select the real gopls.exe, NOT the diagnostic probe, restart the LSP/IDE. With `func foo(a, b int) {}` and a call `foo(1, 2)`, wait for both parameter hints, then delete the call entirely; both hints must disappear after the normal native refresh. Repeat with one and multiple hints, typing/backspace, line selection deletion, Undo/Redo, replacing with a type hint, and a neighboring unrelated retained hint. No extra requests or recovery service.
2. Repeat `fmt.Println("hi")` creation/deletion with auto imports enabled; imports still remove after the normal debounce and no new latency changes are introduced. Confirm ordinary gopls initialization, completion, navigation, diagnostics and Optimize Imports continue to function. RPC logger can still show raw null (normalization occurs after parsing). Check CI compile/product checks and outstanding dev.30 regressions separately.

### Go Tools 0.2.0-dev.35 — consistency and identity

After green exact-SDK CI, uninstall the old OpenIDE Go Tools plugin, install the new Go Tools ZIP, restart as prompted. Only one Go plugin should be installed. Verify project settings, Go SDK selection, GOROOT, gopls path, and one Build hammer. No storage migration is promised.

1. Open a declaration with usages in a second file. Add/delete an unsaved usage; save, rename/move/delete the usage file, recreate it. Repeat for interface implementations and rename an open Go source to a non-Go extension and back. Counts and gutter must not retain an invalid hit once the native refresh completes; an unknown count can disappear during recomputation, a successful empty references result is zero. No reopen, no periodic background requests; use viewport scrolling and >32 visible declarations to check bounded continuation. Confirm the UI remains responsive while typing; flicker or persistent absence of correct counts is a regression.
2. Open a usages chooser, then change/delete/move a target or change the source before choosing an item. A stale snapshot must not jump to the wrong location. Ctrl+B/Ctrl+Click to ordinary references must still delegate to the native action when the source/session is current. Check SDK sources and file paths with spaces, Cyrillic and `%`.
3. Switch between two installed Go SDKs while editors are open. Check the selected GOROOT, External Libraries, normal native diagnostics, inlays and completion; Code Vision/gutter must recover after server initialization without reopening or a second forced restart.
4. Check diagnostics in ordinary Go source and go.mod/go.work: ASCII, a supplementary Unicode character before the diagnostic, CRLF on disk, empty last line and EOF. If a range is wrong, enable `#openide.go.diagnostics.range` in Debug Log Settings and reproduce. The trace compares protocol positions with editor offsets without source text, paths or diagnostic messages. A zero-width EOF diagnostic may deliberately be expanded by the platform; do not conclude that every mismatch is a defect. No unverified range correction is shipped.
5. Regression only: reproduce dev.33 automatic import removal, Undo/Redo (current grouping is intentional), manual Optimize Imports and dev.34 ordinary-gopls inlay removal. No behavior changes expected. See existing detailed acceptance above only if a regression is found.

### dev.36.1 project core acceptance

1. Reopen an existing Go module, refresh, confirm SDK sources and dependencies, completion and build. Switch configured SDK from 1.27.5 to 1.26.12 while `go.mod` requires 1.27.5, with inherited auto toolchain: configured selection must remain 1.26.12, effective sources may be 1.27.5. Lower the manifest and refresh; effective sources should revert. With local policy, incompatibility must produce a diagnostic.
2. Open two independent modules with different required versions of the same dependency. Confirm both contexts, roots and actual navigation; break one manifest and verify the other remains operational. Open from a module subdirectory.
3. Create a workspace with internal and external modules, add/remove members, toggle GOWORK, and check navigation and editable external files. Test local and versioned replace. Verify watches are removed on detach/close.
4. Exercise module and workspace vendor with local dependencies and an empty cache; switch -mod mode and test inconsistent metadata. Confirm no implicit fallback into cache and no duplicate source roots.
5. Test user proxy settings, disconnected proxy, authentication, TLS and strict toolchain errors. Cancel a long refresh; change manifests during resolution and verify old results do not publish. Confirm no raw credentials in diagnostic log.
6. Repeat dev.35 editor/Code Vision/inlay/import Undo, build/test and Java/mixed project smoke cases. Confirm unchanged branding and UI. Final new UI and SDK selectors belong to dev.36.2.

The `GoWorkspaceChecks` entry point also accepts an installed Go executable as its sole argument to run isolated local fixtures (Go 1.23+). These do not contact the network. The final native IDE acceptance is separate.


### dev.36.1.1 targeted Windows acceptance

Use the existing go-dev36-acceptance fixture. Start with two independent modules and a valid local proxy. For each of module and workspace mode, create vendor from CMD while the IDE is open, confirm automatic source switch, vendor entries with `[vendor]` labels and no stale cache entry. Disable and restore vendor by renaming the root to `.vendor-disabled` and back, without manual refresh/restart. Verify Ctrl+B from an application file, not a previously open library tab. Multiple copies of the same version in independent vendor roots must remain distinguishable; workspace vendor should show a single selected copy. Confirm file navigation and no duplicate generated module library entries or excessive native scans.

In the isolated airgap CMD with GOPROXY=off and empty cache, disable A's vendor. B must keep working, A's warning must identify the working context and real cause. Restore vendor, verify no missing-import diagnostic and no manual LSP restart. Repeat manual Refresh twice with unchanged graph; no restart should be requested. Switch strict local SDK 1.26.12 against go.mod requiring 1.27.5: notification should include both versions when reported by Go; lowering the manifest restores work. Test proxy authentication/TLS/timeout with controlled endpoints, and ensure credentials never appear in notifications/logs. Unknown stderr remains withheld rather than leaking it.

For slow synchronization inspect `Go resolution timing` and `Go resolution published` in idea.log. Timings cover discovery, resolution, command counts/time by safe category, VFS root preparation, publication; they do not measure subsequent native indexing/gopls warmup. No fixed latency claim. Repeat W14 editor/import/Undo/inlay/Code Vision and run/test smoke. D04/D07/R18 deferred UI research. Exact CI build and runtime required before declaring the patch accepted.


## dev.36.2 Foundation checkpoint checks

`GoFoundationChecks` is included in `goProductChecks`. Its pure fixtures cover PATH/GOROOT-only discovery, host path/URI examples, GOENV location, environment layering and validation, command-specific flags, change classification, projection bindings and safe typed process diagnostics. The optional single argument is the absolute path of an already-installed local Go binary; validates it with a deliberately unavailable inherited toolchain policy, without download. Host-specific filesystem branches must run on the actual host; simulated GOENV/key cases are not Windows/macOS runtime evidence. Keep the existing product suites and real Go workspace fixtures in the final acceptance run. This checkpoint does not request another IDE probe or declare any of the 92 integrated cases passed.

### dev.36.2 Lifecycle candidate (not executed)

Use approved acceptance L19-01–10, not the standalone policy checks as substitutes. In particular capture safe native start/stop counts for first local demand, unchanged refresh, explicit SDK switch and real graph/vendor recovery; exercise outside-only open editor on native manual restart and automatic replacement, mixed/out-of-use workspaces, loss/recovery, rapid edits/cancel, trust/dispose during in-flight native submission, label-only vs physical projection changes, auto-off with pending manual refresh. Exact target compilation precedes runtime acceptance. No additional probe artifact is required merely to run the pure policy tests.

### dev.36.2 Project UX candidate (not executed in IDE)

`GoNewProjectChecks` covers write-free module/workspace/empty plans, explicit directive, invalid paths, existing-file collision, duplicate workspace members and registration descriptors. Optional absolute installed Go executable checks the generated workspace with real Go; no network needed. Execute approved P15/P16 acceptance separately: all wizard modes, initial configured launch and Cancel, native paths and manifest collisions, seven-page draft/Apply/Cancel, SDK registry guarded deletion/rollback, effective toolchain and environment ownership, native root operations, workspace edits, mixed/native Java actions. Root and workspace edits are still incomplete; do not mark scenarios passed from unit checks. Full target build and all native acceptance remain NOT_RUN.


### dev.36.2 Execution candidate (not executed in IDE)

`GoExecutionChecks` runs pure target, flag/GOFLAGS, env, cancellation-gate, output-lease and XML registration checks. Set `GO_EXECUTION_CHECK_GO` to the absolute installed Go launcher for optional isolated real CLI fixtures (Go build + binary exit 7/independent cwd/empty argv/env, JSON test/bench/fuzz, retained binary, cross-target library, failed compile). Fixture environment only disables network/toolchain fallback; product execution preserves user policy. The fixture does not test native handler, parser or SM. `GoProductChecks` adds benchmark-without-terminal-event adapter regression. Execute C18-01–14 in exact IDE; emphasize native Stop during preflight/build/between/run, actual old binary/collision/rerun/temp cleanup, Go Tool flags + native task success/failure/cancel/output, copy/edit/template/share/import/delete with canary, native mixed tasks, and correct SM results. Unsupported output directory/custom test cwd/gocheck/stdin redirect/PTY are not claimed. No acceptance status changed from standalone or CLI checks.


### Visual Integration source checkpoint checks (not the 92-scenario acceptance)

`GoVisualChecks` is included in `goProductChecks`. Standalone run covers role mapping and XML resource registration, Default/Darcula plain semantic attributes, collection disambiguation, escaped Unicode/control/bidi and POSIX backslash, Windows drive/share URI syntax, vendor-copy and alias identity, physical/presentation diff, safe typed multi-cause extraction, structural grouping and budgets, expected vendor fallback and owned-notification policy. All 28 approved icons were compared byte-for-byte; CairoSVG generated transparent pixel-distinct 16/20/24/32px samples for each. Existing available standalone regression suite rerun from current sources. Actual native chooser, theme/scheme changes (including user italic override), association precedence, libraries redraw without roots/index/LSP events and notification lifecycle are NOT_RUN. Full GoWorkspaceChecks/SM and target compile remain NOT_RUN; no native pass inferred from pure tests. Prior release obligations retained.

## dev.36.2 integration candidate

Run the unchanged exact-target build/check workflow and the independent three-host Go checks before installing the CI-built Go ZIP. The approved 92-case handoff matrix is the acceptance authority; source/CLI results do not mark any case PASS. In addition to I–V cases, verify optional Delve in Settings, wizard, Project Structure and all three run types; invalid/missing dlv must not affect Run/LSP; installation help copies commands only, no Debug runner. Verify native root draft Cancel/Apply, removal without file deletion, workspace use/replace edits and concurrent saved/unsaved changes, identity v2 reset and no values copied into a checkout; build output directory multiple binaries, collisions, retained tests, cancellation and no overwrite. Exact native lifecycle, RunManager/Before launch, visual and Windows runtime remain mandatory.


### dev.36.2 implementation follow-up: additional regression focus

Use the existing approved 92-case matrix (no extra probe build). In its SDK cases include invalid first PATH launcher followed by valid one, explicitly selected invalid launcher without fallback, conflicting GOROOT, native GUI parent environment and parent references. In Project UX verify inherited application defaults, no-op Apply, canceled/failed staged roots, pre-Create validation and no unwanted LSP restart. In lifecycle cases exercise external-only editors in two independent projects and restoration of vendor by genuine directory events. In execution cases cover native path/package selection, Before launch output/Stop, RunManager delete/reload/copy/templates without loss of newer local values, native macros and actual output artifact behavior. In dependencies verify access to entries past 512 and masked provenance. Standalone checks are not a substitute for these cases; all integrated statuses remain NOT_RUN.

## dev.36.2.1 corrective acceptance gates (before full W21)

Run exact SDK CI and independent host checks first. These cases supplement, not replace or mark PASS, the approved 92-case matrix. Use disposable fixtures, not production projects.

1. F01: open a fresh imported Go project with PATH SDK not registered; verify no new SDK table record, Go source/Run/LSP still work after trust. Reject trust and confirm no Go tool start; invalid/missing SDK does not block project open. SDK + chooses directory; Cancel leaves registry unchanged, Apply creates exactly one registration; aliases/invalid SDK/replaced launcher/conflicting GOROOT and invalid gopls/policy are rejected. Reopen using equivalent native paths, a copied project and a distinct project, verify local canaries. No Java SDK mutation.
2. F02: existing ordinary project with nested Go module, no root go.mod; Go editor works and Java model stays intact. Cold startup with restored tabs vs without, manual Refresh twice, explicit SDK switch; capture actual native LSP starts and reasons. A complete identical initial observation must not itself cause a restart; real workspace/SDK/graph changes may. Repeat vendor disable/restore in isolated airgap and external-only editor automatic/manual restart. No stale descriptor or dropped demand.
3. F03: workspace member go 1.27.5, wizard go 1.27.4 or 1.27 must fail before creating files; matching version succeeds; existing go.mod unchanged, Cancel creates nothing. Test pre-1.21 and prerelease ordering in standalone checks.
4. F04: selected Build with explicit directory output, flags and Before launch; hammer must copy compile intent and tasks, not launch app or change saved config. Multiple modules without selected Build: choose correct context or cancel. Repeat file/directory output with replacement disabled/enabled, build error, cancel, externally changed file, unrelated directory file and existing link. Old file survives compile failure and no stale binary runs. Stop during preflight, compile, compile→run boundary and runtime; Before launch success/failure/Stop, verify no orphan process or unintended storage change. Provider lacking atomic replace must preserve old file and report failure.
5. F05: trigger invalid SDK/gopls or conflicting GOROOT, correct the settings; existing LSP warning expires, duplicate warning does not accumulate, correct settings action opens. Recheck resolver notifications independently.
6. F06: all 92 approved cases, especially D01b vendor recovery, D07 theme/constant style, navigation, hints null/empty, import Undo, Code Vision, reader mode, no Remote changes. Log actual results, not inferred PASS from standalone checks.

## TA follow-up (combined native smoke, after CI)

Use one integrated Go project/session rather than requiring a manual test per card: build and repeat a confirmed output, inspect a versioned-to-wildcard workspace preview and cancel it, Apply valid settings, edit a package header and check freshness, Refresh, resize Project Structure/Run and switch tabs. Prefer automated regression checks for file identity, process ownership, Unicode, and width measurement. The unresolved template lifecycle and modal focus/ownership are native-specific; run the existing opt-in native suite first and only request a targeted acceptance case if automation cannot settle them. Never report these as passed before execution.

### R28-H.4 execution evidence (CI_PENDING)

Run the default Linux integration/UI CI plus Native and Build/host lanes. Require I33–I36 PASS with the run-bound execution evidence; do not infer compile-phase cancellation, output collision, SM tree or all original Run requirements from these cases. No additional graphical OS matrix. Full six-profile Linux UI matrix follows completion of the original requirements.

### R28-H.5 lifecycle evidence (CI_PENDING)

Run the default Build/Native/Integration workflows. I21 requires zero actual native client events; I27 requires automatic and explicit external-only restart navigation; I37 requires an eight-request burst with unchanged client, zero client/root events, then one native restart with exactly one registration/removal, unchanged tabs and navigation. Do not equate registrations to PIDs or claim physical status-widget coverage. Full Linux six-profile matrix follows remaining original requirements.

### R28-H.5.1

I27 uses the native current-file widget Restart action with an external-only editor, not the provider-wide restart scan. I37 retains provider-wide restart for project content. Require one removed/added client, same open tabs, initialized/reconciled session and declaration navigation. No physical widget click claimed; CI_PENDING.

### R28-H.5.2 — public widget action factory (CI_PENDING)

At `cf7d1dd9719e0edf8db479f58e369a2f3b27afb5` Build 49536210420 (both hosts) and Native 49536210291 (7/7) passed. Integration 49536210261 failed in `compileAcceptanceChecksKotlin`: `LspClientWidgetItem.createWidgetInlineActions()` is protected; all 66 IDE cases NOT_RUN. No runtime evidence for H.5.1. Use the public `LanguageServiceWidgetItem.createWidgetAction()` on the actual Go provider item, extracting New UI presentation inline actions (`ActionUtil.INLINE_ACTIONS`) or Classic UI group children, as implemented in the [pinned comparable upstream](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lang-api/src/com/intellij/platform/lang/lsWidget/LanguageServiceWidgetItem.kt). Require exactly one native Restart action, not Stop or provider-wide restart. The H.5.1 evidence contract is unchanged. No visibility suppression, reflection, or production changes. Exact vendor ABI and runtime remain CI_PENDING; 73 unique cases / 403 full matrix.
