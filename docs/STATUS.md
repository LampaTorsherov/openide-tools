# Go Tools status

**2 January 2027 · dev.110 · CI verification pending.** The dev.109 summary for `9d737618a17b3a36155a6a78d49043682feda19d` identifies Build 53273070890, artifact 18456455156 and plugin SHA-256 `81cc17ac9efc6394c9c7b245d3b5bce9af3d0ca86d5a8628d8e31d0e4d551a4f`. Build and both Host jobs passed. Native 53273566646 passed 10/10. GUI 53273573189 passed 756/756 across the six profiles without skips or infrastructure errors, including I13, I20, I29 and I54. The fixture refresh does not establish natural watcher delivery without explicit VFS refresh.

Platform Check 53273570052 verified OpenIDE as compatible with API findings. A connection reset interrupted the IDEA OSS 2026.3.2 release asset transfer. IDEA verification did not start. The combined gate remained failed. Dev.110 adds an archive cache and requires a fresh Build, both Host jobs, Native, Platform Check and the six GUI profiles. No earlier result counts toward this revision.

**2 January 2027 · dev.109 · previous run.** The dev.108 Dark 2.0 brief identifies commit 957183b2b0e08ecbafac4def508fae320acaa001, Build 53232150964, artifact 18439400320 and SHA-256 `27bf82babbe1b92863820738af11c36078a87e0b38c804193fecad94c48a93f3`. 124/126 passed with no skips or infrastructure errors. I13, I20 and I57 passed.

I29 completed the local replacement phase with the expected A and B console markers and a reconciled replacement client. After the vendor directory moved into A, the 180 s wait expired. The same gopls process (16837) was alive, no client events were recorded and the graph reported RESOLVED without diagnostic causes. I54 verified outside and included states, ran both targets, then timed out after removing the outside module from go.work. Cleanup restored the primary context.

Neither report records whether the VFS observed the failing change or how far resolution progressed. Dev.109 uses the same explicit fixture refresh as I23 and I39 and records the graph and input state on failure. The underlying cause and pinned IDE result remain unconfirmed.

**2 January 2027 · dev.108 · previous correction.** The dev.107 Dark 1.0 and Light 2.0 briefs identify commit 3f88a8a4c0567e759aeb4acc18bceb4fc03a20c4, Build 53185694956, artifact 18419179674 and SHA-256 `711c576f8674ef13eeaa54b840ea4f5313647927b89c6b1d1b73cf10e20cb51b`. Both passed 125/126 with no skips or infrastructure errors. I13 and I57 passed in both. Only I20 failed.

Light 2.0 reached the Callee direction but the second lookup returned null at line 3322. The failure snapshot showed Callers with B62Root and B62Caller and an enabled Callee Methods Hierarchy button. Dev.108 removes the gap between lookup and dispatch. The selected title and exact rendered edge remain mandatory.

Dark 1.0 passed hierarchy and the stale rejection check. After restoring the caller and requesting Save, the combined document and disk assertion failed at line 3738. The trace lacks the texts and save state. Delayed disk visibility is possible and unproven. Dev.108 checks both editors immediately, observes a clean caller and matching disk contents before fresh preview, and records the separate comparisons on failure. Both failures precede refactoring Undo.

**1 January 2027 · dev.107 · previous correction.** The dev.106 Light 2.0 brief identifies commit 02eafdbab5768059cd2d9349ac046ee9f9630727, Build 53152824821, artifact 18406248763 and SHA-256 `66d66dc71e63eb3ba2887019dfdcb240f39afb27be2d3a14e842cbcdfe10ce95`. 125 of 126 passed including I20 and I57. No skips or infrastructure errors. The owner reports five other green profiles.

I13 removed os and restored it exactly on Undo in the primary editor. In the separate Save All project both files matched the expected output on disk and in memory. Repeat save preserved both snapshots. The run recorded one OK action on the native Undo confirmation. At failure message.go still had seven edits and three writes, mode.go two edits and two writes. The companion timed out requiring message.go to change and the validator also excluded the unchanged output. The trace cannot identify which history entry the IDE consumed. Dev.107 accepts both formatting outcomes with evidence of a native action. The remaining project and Commit Checks steps still need a live run.

**1 January 2027 · dev.106 · previous correction.** The dev.105 Dark 2.0 brief identifies commit 1653096284a86c73553c08b5f65f8fa122c1848d, Build 53140954203, artifact 18402496228 and SHA-256 `88edee5e8c0b22eeb3c12ce0bb5814d0a68b5fa8ccdb1644b15e6cefedbb9f1e`. 125 of 126 passed with zero infrastructure errors. I40, I41, I44, I76, I78, U09 and U28 passed.

I57 physical Cancel passed. On the separate rapid trust transition the held launcher exited, the tool completed once with code 137 and the parent was rejected once with zero starts. The preparation executable still wrote its marker. The trace establishes the side effect but lacks a timestamp for the native Stop request. A controlled Linux helper reproduced the marker with late termination and the same final code. Dev.106 removes the plugin dispatch gap. Actual native process termination remains asynchronous and needs verification on the pinned IDE.

**1 January 2027 · dev.105 · previous correction.** Four dev.104 reports for b006e9de8b7d8ea0aa974844997ebe2c22830286 identify Build 53129448229 and artifact 18396959291. Dark 1.0 passed 126/126. During shutdown the indexer called GoSyntheticLibrary.toString and the generated VirtualFile string read a closed VFS (idea.log:16266). The IDE attributed the error to Go Tools. The log check stays mandatory.

Both 2.0 profiles passed the initial wizard page. U09 failed after SDK selection when the selector grew to 334 pixels with 325 visible. Detect extended three pixels past the viewport. Dark 2.0 passed 125/126. Light 2.0 passed 123/126 with I76 and I78 timing out at chart capture. Both screenshots show a gopls notification for r28-excluded-root, the temporary I42 module. The exact timing of the failed view load remains unverified.

Light 1.5 passed 125/126. I44 ran TestAcceptance successfully but had zero declaration anchors after 0 ms. The report does not distinguish an unavailable client from another early exit. Check the actual package and client before launch. Keep the discovery budget and source assertions. I13, I20, U11 and U46 passed in all four reports.

**1 January 2027 · dev.104 · previous correction.** Four available dev.102 profiles identify the same f6d2f0e Build 53103603636 and artifact 18385969883. Local validation reproduced their original summaries. Dark 1.0 passed 125/126 with the I13 Commit setup failure below. Light 1.5 passed 125/126 with U09 failing. Both 2.0 profiles passed 122/126. I20 passed in all four.

At 2.0 I13 and U46 timed out toggling Reformat code. The old click was 12 pixels from the cell edge, while the checkbox began 16 pixels in. U46 repeated in the run without Problems, accounting for the B5.2 infrastructure error. U09 recorded a 325-pixel visible SDK area for a 604 or 632 pixel field. The Detect button extended three pixels past the viewport. U11 rejected an error control wider than its viewport even though the first message was readable. Check all six profiles on the new build before drawing release conclusions.

**1 January 2027 · dev.103 · included in dev.104.** The dev.102 Dark 1.0 report for `f6d2f0e2aaa220af504caa11b7c2710037c23869` identifies Build 53103603636, artifact 18385969883 and SHA-256 `1967459e6afa01765d2724c1667ba1030ee7e3e68e9cf9989c4d3dd71187d65c`. Regeneration reproduced summary.json byte for byte. 125 of 126 passed, including I20, U09 and both cold runs. No skips or infrastructure errors.

I13 reached the first Commit Checks preparation after the editor, save and project steps. The save-action-failure image shows a draft and a highlighted message.go row with a clear checkbox. The test timed out before dispatch. The report cannot distinguish a missed checkbox click from a subsequent tree refresh. Neither commit action was evaluated. The companion now verifies file inclusion separately from draft text and keeps both action and disk checks unchanged.

**1 January 2027 · dev.102 · previous correction.** The Dark 1.0 Integration report for dev.101 `298046f2f974e79c63d2487e36dea68d263ed30e` identifies Build 53097656274, artifact 18384308591 and SHA-256 `eb28ef24efd3fbe0bb8f8a5eb21d8ada1c4ad4b7cce90d261c18f48c431d165a`. Local regeneration matched summary.json byte for byte. 79 of 80 passed, including I13, I19 and both cold runs. No skips or infrastructure errors.

I20 showed the right implementation at r28_relations.go:9:6. The chooser closed and the caret stayed on line 6. The revision advanced from 104 to 105 with the same current client. The previous process exited 746 ms into I20. Its stop callback could invalidate the new chooser. The trace does not identify the writer of revision 105. Dev.102 guards this specific event order. Verify with the unchanged I20 interaction and check for other causes if it recurs.

**1 January 2027 · dev.101 · previous correction.** GitHub marked [integration run 194](https://github.com/LampaTorsherov/openide-tools/actions/runs/53094506299) cancelled on dev.100 `385f86c08ee2293d86aa028c249b658efaf8efc9`. Both Dark reports identify Build 53091418214, artifact 18381444718 and SHA-256 `276ca704c992649af4ee1c48105b9f0271e233a2e76f1051f02979f2ef1e1966`. Local regeneration with the matching validator reproduced both summaries byte for byte. Each had 123 passes, one failure, two missing results (I51 and I52) and incomplete cold candidate evidence. I13 passed twice with the verified unchanged native format outcome and corrected imports.

At 1.0 I20 timed out waiting for the two-row usages chooser. The post-cleanup screenshot cannot establish whether the entry was stale. At 1.5 I20 passed. U09 failed only at 1.5 on Empty. The right edge of Project type was outside the viewport by 18 pixels, the SDK selector, policy and help by 13. Both buttons fit. Check all six profiles on one candidate, including the cold runs. No change to production navigation, wizard layout, imports or history.

**1 January 2027 · dev.100 · previous correction.** On dev.99 `e6eeb169ebb3758b89f0c926b8ef9cacc89b699b`, [Build 53049553839](https://github.com/LampaTorsherov/openide-tools/actions/runs/53049553839) and both Host jobs passed. The submitted plugin ZIP matches artifact 18363528912 and [Dark 1.0 run 53050394141](https://github.com/LampaTorsherov/openide-tools/actions/runs/53050394141) at SHA-256 `2b197bcfcda98542d3f4a5cf674e64a488f4564301abf996116373856e36916d`. Regenerating summary.json reproduced 79/80 integration and 46/46 UI with zero skips and zero infrastructure errors, byte for byte.

Only I13 failed. With Reformat code enabled alone, idea.log recorded ReformatBeforeCheckinHandler at 22:51:25.626 and the next Git check at 22:51:25.647. The saved document and file kept the three spaces after return. Counts stayed at 19 edits and 8 writes. The log establishes native workflow execution. It does not show whether gopls received a formatting request. The old assertion timed out before commitImports, so dev.99 remains incomplete.

Dev.100 accepts either an exact reformat or a verified unchanged snapshot during this native step. The separate optimization must still remove os, add fmt, group imports and save the observed body intact. Confirm both stages and final Git checks in the next Dark 1.0 run. Combined Commit Checks and multi-editor restart remain separate observations.

**1 January 2027 · dev.99 · previous correction.** On dev.98 `4be83a59ea935b7da46e074864c8857d9a65b469`, [Build 53044937985](https://github.com/LampaTorsherov/openide-tools/actions/runs/53044937985) and both Host jobs passed. The submitted plugin ZIP matches artifact 18362367449 and [Dark 1.0 run 53045759562](https://github.com/LampaTorsherov/openide-tools/actions/runs/53045759562) at SHA-256 `dc6ea062a4a8cdefb1fc617dd7128aa14e0f0b4c4036857105c337982b3cf63c`. Local regeneration reproduced summary.json byte for byte. Integration passed 79/80 and UI passed 46/46 with no skips or infrastructure errors. I20 passed all six single-editor transitions.

Only I13 failed. Optimize imports changed the document counter from 19 to 23 and the disk write counter from 8 to 9. The next check started with both flags enabled and the same snapshot. Neither counter advanced. The document and disk retained three spaces after return. The log does not establish whether the formatting provider ran. Dev.99 starts with the exact failing bytes, enables Reformat code alone, then uses a separate import edit and Optimize imports alone. Both must produce the exact same corrected file previously observed on Save All. The combined Commit Checks path and multi-editor restart remain unverified.

**1 January 2027 · dev.98 · previous correction.** On dev.97 `e593e13a869ba0650a8410c30d58294d3d49687a`, [Build 53032082471](https://github.com/LampaTorsherov/openide-tools/actions/runs/53032082471) and both Host jobs passed. The submitted plugin ZIP matches artifact 18357381803 and [Dark 1.0 run 53032943867](https://github.com/LampaTorsherov/openide-tools/actions/runs/53032943867) at SHA-256 `74a86b27355099ada7a9ba5ea130ddd5c9e892d4f8935c9ed0bcd6eac80d8045`. Local regeneration reproduced summary.json byte for byte. Integration passed 78/80 and UI passed 46/46 with no skips or infrastructure errors.

I13 passed explicit imports, Undo, Actions on Save and directory formatting. The commit probe selected message.go with both options and a draft message. The imports changed as expected. The document and disk retained three spaces after return. The log does not establish why. Dev.98 first checks Optimize imports alone and then enables both options on that same saved result. This isolates the required body edit. It leaves simultaneous correction from raw input in a single Commit Checks invocation unverified.

I20 B7 evidence passed. On the first B6.4 transition the platform logged ConcurrentModificationException in LspDocumentSyncManager.forEachOpenedFile during client startup, then terminated gopls. Dev.98 reduces the open Go files to use.go before the settings change. This tests single-editor transitions. Multi-editor restart remains an open platform risk. Confirm both probes on the pinned build before the full matrix.

**31 December 2026 · dev.97 · previous correction.** On dev.96 `a254674f2959403fa1031a335793dc4326d041d0`, [Build 53014694455](https://github.com/LampaTorsherov/openide-tools/actions/runs/53014694455) and both Host jobs passed. The submitted plugin ZIP matches artifact 18350426640 and [Dark 1.0 run 53015530763](https://github.com/LampaTorsherov/openide-tools/actions/runs/53015530763) at SHA-256 `b18b40efd46201531c31ad11c178bd1f7a5970dac77c7a2371abad0bb2326380`. Local regeneration reproduced summary.json byte for byte. Integration reported 79/80 and UI 46/46, with no missing scenarios and one I20 evidence error.

I13 completed the import and Undo checks, all four save configurations and directory reformatting. The Commit Checks failure screenshot shows Git User Name Is Not Defined. The saved imports were correct but the return statement still contained extra spaces. The dev.97 fixture configures and verifies a local name and email. Confirm completion and exact disk contents on the next run.

I20 passed in the IDE. Its package rename response contained two renames and a delete. The dev.96 validator expected a single directory rename. Both Host probes reported TESTED with go test exit 0. With the dev.97 validator the unchanged report has the same 125 passing cases, I13 failed and zero infrastructure errors. This recheck is evidence for dev.96 only.

**31 December 2026 · dev.96 · previous correction.** On dev.95 `107a1e9fb38195eb3652e03c3373ccb47b210d12`, [Build 53010000752](https://github.com/LampaTorsherov/openide-tools/actions/runs/53010000752) and both Host jobs passed. The submitted plugin ZIP matches artifact 18348092690 and [Dark 1.0 run 53010689932](https://github.com/LampaTorsherov/openide-tools/actions/runs/53010689932) at SHA-256 `c8f7a123001406c8fbcb8a5588b7bcd0c0b9874820811df30346ab68c2a9f9bc`. Regeneration reproduced summary.json byte for byte. Integration passed 78/80 and UI passed 46/46, with no missing scenarios or infrastructure errors.

I13 completed explicit Optimize Imports, its Undo and both initial save steps. The save-probe screenshot shows the native Undo confirmation while synchronous action dispatch was waiting. Commit checks had not run. I14 and I18 passed. I20 completed hierarchy checks and canceled the first B7 preview. It timed out waiting for the second review before the stale edit. The screenshot was taken after cleanup, so the exact cause of the second timeout remains open. I23, I39 and I43 passed.

**31 December 2026 · dev.95 · previous correction.** [Build 53008614998](https://github.com/LampaTorsherov/openide-tools/actions/runs/53008614998) on dev.94 `fc1cb42cedab2f0d5c5b96c497c9c4c931351313` passed both Host jobs. The build job failed in `:go-tools:compileAcceptanceChecksKotlin` at GoAcceptanceStartup.kt 3148, column 49, with unresolved reference `title`. The edit removed the local definitions of both `title` and `selected` in I20. Neither a verified plugin ZIP nor a Dark run was produced.

The dev.95 Kotlin change restores those two lines from dev.93 in the same scope. The previous five runtime failures remain open until the focused profile runs again.

**31 December 2026 · dev.94 · previous correction.** On dev.93 `614273320fd8a32e641f7f8bb1a6918e47dd8de8` [Build 53001489743](https://github.com/LampaTorsherov/openide-tools/actions/runs/53001489743) and both Host jobs passed. The submitted plugin ZIP matches artifact 18344966923 and [Dark 1.0 run 53002446534](https://github.com/LampaTorsherov/openide-tools/actions/runs/53002446534) at SHA-256 `42b8e6cb5a7ce1f58068eec12b6dd45f9b41d4d57e37664e9a5f8b4eeb5757b2`. Local regeneration reproduced summary.json byte for byte. Integration passed 75/80 and UI passed 46/46 with no missing scenarios or infrastructure errors.

I11 passed. I13 verified edits and disk writes to both files. The Commit window then required a file and message. I20 passed the type directions, then displayed Callers of B62Root after the callee edit. I23 timed out removing go.mod, I39 restoring the workspace vendor directory and I43 changing the local HTTP response to 503. Each followed a disk mutation. The report does not establish whether the VFS event was missed or a later resolution condition failed. Repeat the focused run before the full matrix.

**31 December 2026 · dev.93 · previous correction.** On dev.92 `b78c6ee4dacb0575125996e43c88f98969dc619a`, [Build 52991590329](https://github.com/LampaTorsherov/openide-tools/actions/runs/52991590329) and both Host jobs passed. The submitted plugin ZIP matches artifact 18340813154 and [Dark 1.0 run 52992323199](https://github.com/LampaTorsherov/openide-tools/actions/runs/52992323199) at SHA-256 `94b65aa56f7f268619b816dbec7677a4629a147278f251b5c30ffcf6271dcc7f`. Local report regeneration reproduced 123/126, including 46/46 UI, with no missing scenarios or infrastructure errors.

The three failures moved to later steps. I11 passed scratch templates and timed out waiting for native postfix choices. The report lacks the live rows and server labels at timeout. I13 closed the directory dialog and displayed formatted mode.go. The joint assertion timed out without a snapshot of lib/value.go. I20 completed call hierarchies and subtypes. The failure screenshot shows Subtypes of B61Worker when the test expected the edge to B61Contract in Supertypes. Verify all three against the next candidate before running the full matrix.

**31 December 2026 · dev.92 · previous correction.** [Build 52985109859](https://github.com/LampaTorsherov/openide-tools/actions/runs/52985109859) and both Host jobs passed for dev.91 `f5390bb3748a167aec7f2269dcac7f4e0abfb7b5`. Artifact 18338402459 matches the submitted plugin ZIP and the [Dark 1.0 report](https://github.com/LampaTorsherov/openide-tools/actions/runs/52985945811) at SHA-256 `290ec1d2802a6206e4d79141d5b2057736a073b2ed6e3025268f970c2a76a74c`. Local report regeneration reproduced 123 passes, 3 failures, zero missing scenarios and zero infrastructure errors. All UI cases passed. U46 restored the pre-format spelling and whitespace in both JVMs.

I11 created and focused the scratch, then timed out on gofn. The exact editor state at timeout was lost during cleanup. I13 blocked in an application EDT read while the directory Reformat Code dialog was open. I20 displayed caller and callee edges but failed on the immediate return value of removeContent. Verify all three on the [new candidate](SMOKE_TEST.md#dev92-dark-10). Full acceptance and release are still open.

**31 December 2026 · dev.91 · previous correction.** The dev.90 report for `d5ba3f90ee97ef350366ebf56e835854dd8aa803` on [Build 52957060306](https://github.com/LampaTorsherov/openide-tools/actions/runs/52957060306) identifies artifact 18326566742, SHA-256 `61c4346c7afc6c779f67eb6b1507c4947aed299fbcb587de1aefceb307cc457e`. Dark 1.0 recorded 114 passes and 12 failures. I40 preserved both output hashes, I41 replaced active and pending gopls clients, and I57 blocked the parent. I44, U09 and U45 passed.

I11 created a scratch but failed the editor context check. I13 left Reformat Code open while attempting to restore Settings. I14 through I20 and I24 then timed out waiting for focus. Their downstream behavior is unverified. U03 failed the single-row contract. In both U46 runs one Undo restored the exact pre-format input. This is valid. The old assertion stopped both runs before the final checks. Rerun [Dark 1.0](SMOKE_TEST.md#dev91-dark-10) to collect complete evidence. Release and full acceptance remain open.

**31 December 2026 · dev.90 · previous correction.** The dev.89 Dark 1.0 report on `6e8f7bea26eba2c4993f7f9f7318c6f64a62d895` identifies [Build 52950410937](https://github.com/LampaTorsherov/openide-tools/actions/runs/52950410937), artifact 18323442826, SHA-256 `54f33e6d370f8e4c2b4005ae21b71ce9246c983830ad8b2b4350b27f88d89c1c`. Of 126 regular cases, 115 passed and 11 failed. I40 recorded markers and changed output after rapid trust loss. I41 retained active and starting sessions. I57 passed Cancel but lost the preparation console in the trust probe. I11, I13, I20, I44, U03, U09, U45 and U46 also failed. I19 evidence validation and the separate no-Problems run (U46) failed. Dark 1.5 was reported failed without a second archive. Do not infer other profile outcomes.

Local checks cover 86 CI tests, 162 acceptance harness tests and replay of the archived I19 evidence with a negative control. All Kotlin changes, including the new Host checks, require Build. Run [Dark 1.0](SMOKE_TEST.md#dev90-dark-10) first. Full acceptance and release remain open.

**31 December 2026 · dev.89 · prior GUI compilation change.** The candidate fixes an out-of-scope reference in the test companion and adds [compilation to Build](SMOKE_TEST.md#ci-lanes). No plugin behavior changed. Run all workflows on the new SHA.

**dev.88 results · 8424ab91f4fd2a430669be5737e6eabf3ff59f18.** Reconciliation of the archived reports reproduced the original summary. The Go Tools ZIP from [Build 52945931337](https://github.com/LampaTorsherov/openide-tools/actions/runs/52945931337), artifact 18322417140, has SHA-256 `b8aef6f7fe7d2b851d8410fe00bd0e412ab47027d6468a199400c90305bed172`.

| Evidence | Verified scope |
|---|---|
| Build and both Host jobs | Passed. On each Host B7 had 23 TESTED, 3 REJECTED, 5 NOT_OFFERED and 1 BLOCKED_DUPLICATE. Package rename passed go test. Move, inline variable, split, join and interface were unavailable. The duplicate TestDouble was blocked in a staged copy. |
| [Native 52946679651](https://github.com/LampaTorsherov/openide-tools/actions/runs/52946679651) | 10/10 passed with raw JUnit checked. |
| [Platform 52946685570](https://github.com/LampaTorsherov/openide-tools/actions/runs/52946685570) | [Compatible with warnings](API_AUDIT.md#b10-dev88-bytecode) on OpenIDE IC-263.7307.200.5 and IDEA OSS IC-263.9005.84 for that ZIP. Both runtime fields are NOT_RUN. |
| [GUI 52946691843](https://github.com/LampaTorsherov/openide-tools/actions/runs/52946691843) | All six Gradle reports show UNRESOLVED_REFERENCE for labels in GoAcceptanceStartup.kt at 1991. The IDE step was skipped in every profile. No GUI or cold-start evidence. The combined gate reports 0/766 until all required inputs pass. |

**31 December 2026 · dev.88 · prior Host correction.** [Build 52943499333](https://github.com/LampaTorsherov/openide-tools/actions/runs/52943499333) on e228900 passed the build job and both Gradle Host logs. B7 failed afterwards. Linux recorded 22 TESTED, 5 NOT_OFFERED, 2 REJECTED and 3 FAILED. The generated TestDouble was duplicated, package rename moved files with stale declarations, and the occupied destination returned exit 2 without changes. All 32 Windows calls exited 2 without changes. The original probe discarded stderr, so Windows causality is open. The archived ZIP matched the manifest but the failed workflow could not authorize further runs. No Native, platform or GUI results. Repeat on the new SHA using [B7 evidence](SMOKE_TEST.md#b7-refactoring-and-generation).

**31 December 2026 · dev.87 · prior correction.** In [Build 52840924989](https://github.com/LampaTorsherov/openide-tools/actions/runs/52840924989) on 77f7d22, plugin and Linux Host Gradle tasks succeeded. Both log checks rejected REDUNDANT_CALL_OF_CONVERSION_METHOD in GoFoundationChecks.kt line 45. No Windows log was present in the supplied archive. The Build stopped before publishing the candidate. The new source passes the existing String directly and keeps the warning policy. Repeat Build, both Host jobs and the [full checks](SMOKE_TEST.md#full-candidate-checks) on the new SHA.

**30 December 2026 · dev.86 · first B10 candidate.** The candidate includes the earlier documentation changes and B1–B9. The collector uses the workflow run API for the platform attempt.

**dev.85.** [B9](B9_MATRIX.md) maps 92 R28 rows and 43 reconstructed later items to separate product evidence. The original named A1 list remains unavailable. The [bytecode review](API_AUDIT.md#b9-bytecode) covers the archived dev.63 JAR. Local tests validate references and registry coverage. Both candidate verdicts and runtime results remain open for B10.

**dev.84.** [B8](SMOKE_TEST.md#b8-execution-and-debugging) enables named test files in Debug, navigation between tests and sources, server-identified examples, explicit generation and optional goroutine labels. Local Python tests check the Host marker requirements and IDE evidence validation. Compilation, Go CLI, gopls, Delve, Linux and Windows Host, both products and Verifier await B10. Automatic reruns and structured label grouping have no confirmed product support.

[B7](SMOKE_TEST.md#b7-refactoring-and-generation) adds a text preview and Host and I20 checks. Local Python tests exercise fixture coordinates, scope, failure cases and evidence validation. Kotlin compilation, the installed gopls, real Go builds and tests, both IDEs, Undo, packaging and Verifier are pending. Command-only actions and resource changes are outside the new preview. Non-standard dialogs have no confirmed integration.

[B6.4](SMOKE_TEST.md#b64-project-context) adds explicit GOPATH package resolution and context checks. Local Python tests cover evidence validation. A Java 21 check matched eight fixture positions and six navigation pairs. Kotlin compilation, real Go package selection, cgo compilation and OpenIDE observations await CI.

[B6.3](SMOKE_TEST.md#b63-editing-and-templates) adds Go scratch creation, scoped Live Templates and comment handling. Local tests cover report validation. A separate Java 21 check parsed the XML and verified literal substitutions for all six templates. SDK compilation, file template rendering, editor actions, server completions and visual review of the scope capture await CI.

[B6.2](SMOKE_TEST.md#b62-native-hierarchies) extends I20 with call and type hierarchies. Local tests cover fixture and report validation. Kotlin compilation, native action availability, gopls replies and tree behavior on the target build await CI.

[B6.1](SMOKE_TEST.md#b61-native-navigation) updates navigation cancellation and Code Vision handling of missing responses. I20 adds a two-package project with a local dependency. Local tests check fixture isolation, UTF-16 offsets and report rejection. Build, Host and the pinned OpenIDE integration run remain pending.

[B5.4](SMOKE_TEST.md#b54-lint-controls) adds optional linter selection and concurrency defaults for unconfigured targets. Local Python tests exercise evidence validation. A Java 21 check covered the extracted flag and rule patterns and a standard Swing checkbox commit. Build, real CLI comparisons on both Host systems, Native and OpenIDE checks are pending. The formatter remains gopls.

[B5.3](SMOKE_TEST.md#b53-editor-diagnostics) connects U42–U44 through the gopls `assign` warning. Local tests cover report validation, including rejected edits, inconsistent rule metadata and changed screenshots. Kotlin compilation, packaging and the actual Problems, intentions and Undo sequence await GitHub CI on the pinned OpenIDE.

[B5.2](SMOKE_TEST.md#b52-live-lint) prepares live CLI comparison on both Host systems and two U45/U46 runs on Linux. Local tests cover archive validation, branch classification and independent report checks. The actual release download, CLI behavior, plugin compilation and both IDE profiles await GitHub CI.

[B5.1](SMOKE_TEST.md#b51-native-save) extends I13 with an isolated module, real save actions, Undo, project formatting and pre-commit checks. Local Python tests cover report rejection and disposable Git state. Compilation, packaging and native behavior remain pending on the pinned SDK. Run Build, both Host lanes, I12–I14 and U03 at the planned CI checkpoint.

[B4.4](SMOKE_TEST.md#b44-chart-keyboard-navigation) adds keyboard selection, range measurement and focus indicators to the profile and trace views. A standalone Java 21 Swing check resolved and dispatched 28 focused key bindings and checked that forward and reverse Tab traversal stayed assigned to Swing. This covers key mapping only. UX-05 awaits the real tool windows, source navigation and pointer regression checks. Kotlin compilation, packaging and GitHub CI remain pending.

[B4.3](SMOKE_TEST.md#b43-compact-settings) adds selected observation details, diagnostic navigation, single-row settings tabs and an analyzer summary. A standalone Java 21 Swing check reproduced two tab rows at 540 px and passed 45 selections with scrolling across three widths and three font sizes. This covers Swing layout only. UX-03, UX-04 and the seven historical Staticcheck advisories await OpenIDE evidence with the schema loaded. Kotlin compilation, packaging and GitHub CI remain pending.

[B4.2](SMOKE_TEST.md#b42-wizard-validation) carries the failed field and member index through preflight and adds correction checks for all eight U11 cases. A standalone Java 21 Swing check covered 72 text layouts and deletion of the repeated line after a blank line. Python tests cover the report rules. UX-02 awaits actual focus, keyboard, layout and publication checks in OpenIDE. Kotlin compilation, packaging and GitHub CI remain pending.

[B4.1](SMOKE_TEST.md#b41-wizard-sdk-controls) changes the main wizard layout and adds U09 geometry checks. A standalone headless Java 21 Swing model reproduced a 381 px inline request in a 320 px column. The compact request was 220 px. Thirty layout states passed with Metal and simulated font and spacing changes. These observations cover the sizing model only. UX-01 awaits the pinned IDE, including the 800 × 657 window. Kotlin compilation, packaging and GitHub CI remain pending.

[B3.5](SMOKE_TEST.md#b35-paths-and-manifests) adds manifest confirmations, native descriptor checks and run-bound evidence for U33 and I39. A standalone Java 21 Linux NIO probe checked copy, move, case, symlink, ZIP provider and five file URI round trips. The Python report tests use fixtures. Kotlin compilation, actual Go, both Host lanes and live IDE acceptance remain pending. No live UNC share was exercised.

[B3.4](SMOKE_TEST.md#b34-module-and-sdk-isolation) adds offline sibling and exact SDK transition checks to the acceptance companion and report validator. Both L19-05 and L19-06 remain open. There has been no CI acquisition of Go 1.26.12 or live SDK, process or navigation observation for this change. A missing exact SDK leaves the run incomplete. The independent Go 1.26.0 checks remain scheduled.

[B3.3](SMOKE_TEST.md#b33-workspace-projection) moves workspace matching and native update preparation out of the write action. A2-06 awaits Kotlin compilation, both Host runs and OpenIDE measurements. GitHub CI remains deferred.

An isolated Java 21 harness compared the dev.68 scan on a headless Swing EDT with an index built on a worker. Both selected the same modules. These are medians of seven runs after two warmups. The new EDT operation in this harness was only a reference handoff (0.16–0.20 µs). No VFS, native library mutation, indexing, painting or Go execution was involved. The numbers do not predict IDE frame times.

| Members | Old comparisons | Index inserts + lookups | Old scan on EDT, ms | New matching on worker, ms |
|---:|---:|---:|---:|---:|
| 100 | 5,050 | 100 + 100 | 3.688 | 0.180 |
| 500 | 125,250 | 500 + 500 | 37.651 | 0.497 |
| 2,000 | 2,001,000 | 2,000 + 2,000 | 574.306 | 1.579 |

[B3.2](SMOKE_TEST.md#b32-external-workspace-inputs) extends directory invalidation to editable external roots and checks the contents of active external workspace files up to 1 MiB each. A local JVM file experiment reproduced identical attribute tuples for different workspace contents and exercised paths missed by the old directory predicate. Actual VFS event sequences, SDK compilation and graph recovery await Build, Host and I32. GitHub CI remains deferred.

[B3.1](SMOKE_TEST.md#b31-toolchain-diagnostics) fixes the diagnostic parser. On dev.66 the JVM expression returned 1.27 for 1.27rc1, 1.27rc2 and 1.27beta1 and lost the running version and local flag. A local JVM harness exercised the updated expression on 2,976 inputs. The Python checks cover evidence validation. Kotlin compilation, both real Go Host runs and actual IDE observations remain pending.

[B2.4](SMOKE_TEST.md#b24-compatibility-checks) adds independent checks of the Go Tools ZIP and both product inventories. The previous checker accepted six altered fixtures. Missing Coverage, a lower build floor, a stale version, malformed wizard XML, absent TextMate XML and a missing Java guard class now fail separately. The clean control passed. A3-05 awaits real distributions and Verifier reports. GitHub CI remains deferred.

[B2.3](SMOKE_TEST.md#b23-one-build-zip) connects GUI, cold starts and both Verifier targets to one published ZIP. A local fixture changed the bytes without changing the version or revision. Reconciliation identified Light 150% I52 and withheld all 766 results. GitHub CI is deferred. A3-01 awaits real artifacts and reports.

[B2.2](SMOKE_TEST.md#b22-distribution-checks) adds packaging checks for both plugins. Before the change, synthetic archives containing either GoMixedNativeAuditTest or GoCoverageProjectionTest, nested variants, or an absent or changed license passed the checker. The new checks rejected those fixtures and accepted both clean controls. No leak in a shipped distribution was established. A3-03 and A3-04 await real Build outputs.

[B2.1](SMOKE_TEST.md#b21-manual-workflow) adds a manual platform workflow. A3-02 is open pending a real run.

[B1.4](SMOKE_TEST.md#b14-before-launch-startup) keeps a startup refusal final. An isolated Java model reproduced the old order-dependent result and verified a single winner in 10,000 competing decisions. Kotlin compilation, Host checks and the actual I09/U28 traces are pending. A2-08 is open. There is no evidence yet that OpenIDE loses the callback for a fresh child, so startup remains cancellable without a new deadline.

[B1.3](SMOKE_TEST.md#b13-service-process-deadlines) addresses A2-07. Previously a successful timed wait bypassed the deadline check. Service commands now accept an exit code only before expiry. The controlled clock checks and existing child process checks still need Build and both Host lanes.

[B1.2](PLAN.md) contains a candidate correction for A2-01. On dev.63 an exception before the success callback bypasses completion of the SDK attachment. The new code ends only the matching attachment and reports the failing step. No spontaneous SDK or platform failure has been observed on the target IDE.

The local Python checks exercise the report contracts and the Linux trust helper. Build, both Host lanes and [U15](SMOKE_TEST.md#b12-sdk-attachment-recovery) on the pinned OpenIDE remain pending. Keep the controlled failures separate from real platform errors. The [B1.1 checks](SMOKE_TEST.md#b11-rapid-trust-changes) still need their first IDE report for A2-02 and A2-03. The registry and release policy are unchanged.

## Evidence by revision

| Revision | Evidence | Limit |
|---|---|---|
| `36884abe37768f8d7c7948b68200815f5a06f9ec` | GUI summary with 756 passes across six Linux profiles. Native JUnit and Gradle results with 10 passes. Successful Build and Linux/Windows Host logs attributed to this revision by the owner. | The 766 executions are the sum of those reports. A fresh replay of the full three-workflow validator and the installed ZIP digest were unavailable. |
| `931cc98a9d1f4618a6791d10a2f8e0ccba31e8a5` | Source audit base. The Go plugin, acceptance tools and workflow trees match the tested revision. Documentation and CI helper changes include the two-product checker. | No new runtime result for this SHA follows from matching sources. |
| Local dev.63 archive | [Platform inventory](API_AUDIT.md#jetbrains-platform-263) and OpenIDE Verifier 1.411 verdict Compatible. | The archive has its own digest. Both products must receive the same candidate bytes and independent runtime checks. |

The dev.63 registry contains 78 ordinary integration cases, two cold starts and 46 UI cases per profile. Dark and Light each run at 100%, 150% and 200%. The 10 Native cases run once. Build and Host are separate. Linux and Windows Host checks cover tool and OS behavior. Windows desktop acceptance is an optional investigation.

### Dark 100% evidence

`go-acceptance-tktv1y59` is part of the six-profile summary. The 124 ordinary case files and two cold starts match the 126 JUnit and summary results. Linux amd64, Islands Dark, OpenIDE 263.7307.200.5, JDK 25.0.4.1, Go 1.27.5, gopls v0.25.0. Archive SHA-256 for `go-integration-report-all-scale-1.0-dark.zip` is `dbfe69d8c5c79814d9032f6b91434f5b77264b3c993d5ab93898152d3efd127f`.

- U45 and U46 both recorded `skipped-unavailable`. Both Host jobs also skipped the optional real CLI comparison. Missing-tool behavior passed. B5.2 needs separate evidence for a real fix, recheck and Undo. The other five GUI summaries do not identify those branches.
- I12 recorded `WITHOUT_FORMATTING`. Both IDE Redo outcomes are accepted when the input is preserved. The existing test also checks ordinary typing and repeat formatting.
- A visual sample of 819 PNGs and review of 305 geometry reports found issues outside the automatic geometry checks. No violations were reported. All seven advisories concerned the Staticcheck label while its target was hidden or disabled. Confirm the loaded state before changing it.
- At 800 × 657 the initial wizard clips Add SDK and hides Detect beyond the viewport. All eight U11 error states highlight Project type. B4 also covers small tables, tab order and keyboard access to charts. Evidence for this profile does not establish appearance on the other five.

## Open findings

| Review | Observation | Work |
|---|---|---|
| A1 | B3.1 preserves version suffixes in diagnostic keys. Verify distinct warnings and recovery in CI. Preserve Files vs Package. | B3.1, B8 |
| A2 | Rapid trust changes, SDK attachment failures, external member events and Before Launch require targeted host observations. Isolated checks showed a same-stamp external manifest change, repeated path scans and a soft process deadline on dev.63. | B1, B3 |
| A3 | Earlier per-job rebuilds left installed ZIP identity unproven. Platform and distribution checks await real reports. Conditional registrations and same-ZIP acceptance need confirmation in the actual IDEs. | B2, B9, B10 |
| GoLand comparison | Check existing native actions and server capabilities before implementing navigation, transformations, test or debugger extensions. | B5–B8 |

The [original R28 plan](R28_ACCEPTANCE_PLAN.md) remains hash-pinned. The [mapping](../tools/acceptance/r28_plan.json) has 89 PARTIAL and 3 COMPLETE_DESIGN rows. The reviewed GUI and Native results have direct links to 82 of 92 rows. A link establishes traceability only. B9 identifies the other ten and requires separate evidence for both products.

## Platform readiness

Local B2.1 tests used synthetic distributions, nested plugin ZIPs and simulated GitHub and Verifier responses. They checked that a missing OSS descriptor archive preserves the OpenIDE verdict and prevents aggregate success. The selected OSS release, Java 25 and the CLI have yet to be exercised together in GitHub Actions. Runtime parity remains separate.

OpenIDE IC-263.7307.200.5 remains the pinned SDK. The Arch IntelliJ IDEA OSS IC-263.8311.190 inventory found all checked dependencies and symbols. Missing `modules/module-descriptors.jar` prevented a complete Verifier result. The combined check returned `staticPassed=false`. A complete IDEA OSS 263 distribution with its own metadata and an isolated authorized runtime check remain necessary. The [current procedure](SMOKE_TEST.md) separates this work from OpenIDE acceptance.

## Regression baseline

| Delivered scope | Keep in acceptance |
|---|---|
| [R29](R29_CORRECTION_PLAN.md) | Project model, editor, forms, native actions, module graph and test tree |
| Delve D1–D5 · dev.41 | I61–69, U25, native registration and both Host jobs |
| Coverage C1–C5, R30, W1–W2 · dev.47 | I70–75, U39–41, wizard and restart evidence |
| pprof P1–P3 · dev.51 | I51, I52, I76 and independent tool comparisons |
| Trace T1–T3 · dev.54 | I77–78 and four whole-trace profiles |
| Opt O1–O3 · dev.57 | I79–80, escape analysis, inlining and assembly |
| gopls G1–G3 · dev.60 | U42–44, typed settings, overrides and observed severity |
| golangci-lint L1–L3 · dev.63 | U45–46 and explicit branch reporting |

[Change history](../CHANGELOG.md) records delivered changes. [Earlier snapshots](history/README.md) remain retrievable by commit.
