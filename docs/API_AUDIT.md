# API audit and implementation evidence

## B10 dev.110 IDEA OSS archive cache

The manual Platform Check resolves the stable JetBrains/intellij-community release and the unique Linux x64 distribution before restoring the archive. Runner OS, architecture, numbered release, asset ID and GitHub SHA-256 identify the key. The release metadata is passed separately from the cached file. A hit is hashed again. On a miss or mismatched bytes the job fetches the selected asset into a temporary file and publishes it locally only after a digest match. A nonzero gh transfer exit allows one new download. A digest error fails acquisition.

Each job uses a new extraction and validates the product, branch, build file and descriptors before cache publication. Only dev or the default branch may save. The cache excludes installations, reports, plugins, profile state and command output. The unchanged offline checks consume the candidate from this Build. The plugin API and runtime are unchanged.

## B10 dev.109 I29 and I54 fixture refresh

The existing acceptance helper calls VfsUtil.markDirtyAndRefresh synchronously outside the EDT after real disk mutations. For the offline sibling test use the disposable project directory for module creation and removal, then the directory of A for vendor changes. For go.work use its parent in the disposable project. This removes reliance on the timing of the file watcher's dirty notification. Only the normal VFS listener can initiate automatic resolution for these file changes. The companion never requests a sync or restarts gopls.

The existing 180 s graph wait records packageRevision before the mutation for the B3.4 transitions and go.work rewrites. A failure snapshot includes file presence, lengths and context status. The shared B3.4 wait also captures graph failures for I24. The production watch scope, client lifecycle and pass criteria are unchanged.

## B10 dev.108 I20 navigation and refactoring

The hierarchy toolbar may change across EDT turns. In the existing bounded root wait, inspect the selected tree and title and obtain the single visible, enabled direction button. Invoke ActionButton.click on that instance once if needed. Observe the title and the displayed parent and child separately.

After stale preview rejection the companion restores the temporary caller once and invokes FileDocumentManager.saveDocument once. Check both document texts on the EDT and observe isDocumentUnsaved. Read the actual caller on the test worker. Continue only on a clean document and exact disk match. No refresh, rewrite or second action. No change to production code or Undo.

## B10 dev.107 Save All history

The acceptance companion dispatches the selected editor's native Undo shortcut once. In the disposable Save All project a matching modal, observed OK action and dialog closure establish confirmation even when the documents stay unchanged. Without a dialog use document events from either file or a transition to available Redo on the selected TextEditor via the existing UndoManager API. Never invoke Redo to probe history. The primary Optimize Imports Undo and I20 refactoring still require their exact reversals. Production code and command grouping are unchanged.

## B10 dev.106 native cancellation

GoNativeExecution already registers its project listener before publishing start. A Go Tool can cross the link boundary inside an existing CLI invocation. On trust loss the handler closes its phase gate and calls the existing ProcessHandler.destroyProcess API on that active child during cancellation. No process wait, external PID lookup or additional kill implementation is used by the plugin. The native handler controls termination. Other execution kinds retain their worker dispatch. A child created concurrently still checks eligibility after startNotify.

The test companion reads isProcessTerminating and isProcessTerminated on the outer preparation handler after both trust events. This observation does not establish when the OS delivered a signal. Actual markers, exit, launcher liveness, completion count and parent events remain authoritative.

## B10 dev.105

The native indexer builds SyntheticLibraryDescriptor from a library string even during shutdown. GoSyntheticLibrary formats its stored dependency path. Its constructor, identity, equality, live root checks and publication are unchanged. No VFS access is required for the string. I46 compares a retained description across a real directory move.

The SDK action group uses the width of the lines already measured by GoActionPanel. This avoids an extra horizontal gap when Swing FlowLayout places the second button. No changes to native controls, notifications, action dispatch, test execution or gopls lifecycle APIs. The I42 and I44 preparation checks run in the test companion only.

## B10 dev.104 wizard and save settings

GoWizardCell uses the enclosing Swing viewport extent and its own position in view coordinates. It measures child height at the fitted width. Horizontal scrolling does not change this width. The native wizard owns the dialog, Name, Location, Git and scrollbars. An explicit validation failure reveals the actual error bounds.

The test companion measures a freshly prepared JTable cell at its current size and converts the checkbox target to table coordinates. It verifies the visible row and column before sending one physical click. No model writes or extra clicks. Verify renderer and editor alignment on the target IDE.

## B10 dev.103 companion

I13 resolves the rendered filename on each observation. If the file needs inclusion, the companion selects a single row in the native Commit tree and checks focus, visibility, selection and editing state before one Space keypress. The shortcut is a runtime assumption on IC-263.7307.200.5. The visible checkbox must be checked before entering the message and again before Vcs.RunCommitChecks. No direct renderer mutation, inclusion model writes, Commit or Push actions are used.

## B10 dev.96 companion

Resolve FileEditorManager and UndoManager from the editor project. Physical Undo lets the companion observe a modal confirmation through Swing before waiting for a nonmodal dispatch. Require the fixture window in the owner chain and match the operation before clicking. Reuse the existing button input observer for the B7 picker and review. No production API, import policy, history grouping or refactoring logic changed.

## B10 dev.94 companion

I13 locates the file in the JTree renderer and verifies the inclusion checkbox and the visible EditorTextField before invoking Vcs.RunCommitChecks. I20 uses ActionButton.click on the displayed hierarchy toolbar and verifies the selected content title and rendered tree. I23, I39 and I43 use VfsUtil.markDirtyAndRefresh synchronously outside the EDT on a directory inside the disposable project. The existing VFS listener must trigger automatic Go resolution. No production API or watch scope changed. Runtime verification on the pinned SDK is pending.

## B10 dev.93 companion

I11 reads LookupElement.allLookupStrings, lookupString and the rendered LookupElementPresentation.itemText on the EDT. Match exact protocol labels or a unique edit payload from that response. Require two distinct rows and verify selection before Enter. I13 uses native SaveAll with Actions on Save disabled to establish the same bytes in documents and files before the directory action. I20 observes ContentManager.selectedContent.displayName and the visible root before switching directions. Only the rendered parent and child establish the edge. Production code is unchanged. Check the companion on the pinned SDK in CI.

## B10 dev.92 runtime checks

GoLiveTemplateContext uses PsiFile.originalFile to identify the native source and read its document at the template start offset. The scratch stays outside project routing. The companion observes the modal dialog on Swing and reads immutable snapshots on direct completion. It rechecks both documents through the application dispatcher after the modal closes. Keep the native ContentManager removal in the same EDT turn as expansion. Require an empty manager, no selection, a detached view and the same client. Runtime confirmation on the pinned SDK is pending.

## B10 dev.91 runtime checks

Use the existing scratch mapping service for the new file and preserve explicit language overrides. Verify the TextMate template context and absence of scratch routing on IC-263.7307.200.5. In the directory Reformat Code dialog require the recursive option and the enabled Run action. On compact Settings confirm an enabled, visible and hittable ShowHiddenTabsButton before treating zero-sized Swing scroll delegates as inactive. Keep the actual tab order and selection checks. U46 uses the unchanged native undo stack and compares the resulting document with both exact source snapshots.

## B10 dev.90 runtime checks

The existing application trust listener stops owned handlers and invalidates the native descriptor on revocation. Keep the two accepted native registration adapter warnings unchanged. Check late native removal and start acknowledgement on the pinned SDK. Verify literal action text through Presentation.setText with mnemonic parsing disabled, ScratchRootType with the registered TextMate language, and directory ReformatCode through CommonDataKeys.PSI_ELEMENT. The hierarchy companion uses Swing accessibility and validates rendered parent and child nodes. Verification on both IDE distributions remains open.

## JetBrains Platform 263

**2026-12-25 · dev.63.** OpenIDE remains the build and acceptance baseline. IntelliJ IDEA OSS is the only additional target. No OpenIDE-exclusive binary symbol was identified in the checked set. Keep one ZIP and [verify it on both products](SMOKE_TEST.md#jetbrains-platform-check).

### B2.4 descriptor and target checks

The [release contract](../tools/ci/go_contract.py) checks the ID, exact range and dependencies independently of the shipped descriptor. Only the expected version comes from the matching [Gradle project](../plugins/go/build.gradle.kts). The checker expects one literal project version. Update the reader if the version source changes.

| Optional dependency | Required content in the descriptor JAR | Static interpretation |
|---|---|---|
| com.intellij.java | [Wizard and five action overrides](../plugins/go/src/main/resources/META-INF/go-java-actions.xml) using GoNewProjectWizard and GoNewModuleGuard | Java must be bundled for the wizard prerequisite. Exercise its actual visibility and action behavior in B10. |
| org.jetbrains.plugins.textmate | [GoTextMateLiteralHighlighter](../plugins/go/src/main/resources/META-INF/go-textmate.xml) for textmate with first priority | Check presence independently of the five load requirements. Verify actual file ownership in the editor. |
| com.intellij.problemsView | [Project service](../plugins/go/src/main/resources/META-INF/go-lint-problems.xml) binding GoLintProblemSink to GoLintProblems | Absence is allowed. Exercise the separate lint UI with the plugin disabled. |

The class check requires nonempty entries for referenced Go classes. Linkage and visibility still need Verifier and runtime evidence. Product metadata describes bundled components and cannot establish which plugins a specific profile enabled.

### B2.3 artifact identity

The [Build workflow](../.github/workflows/build.yml) records the upload action’s artifact ID alongside the run ID, revision and inner ZIP hash. The [shared downloader](../tools/ci/go_candidate.py) checks the successful same-repository Build, matches the artifact ID within that run, checks the GitHub digest of the outer archive and independently hashes its single inner ZIP. The [launcher](../tools/acceptance/run_ide.py) hashes the same byte buffer it extracts. The [two Verifier invocations](../tools/ci/check_go_platform.py) record separate observations. This changes the CI evidence contract only. Runtime parity remains a separate B10 check.

### B2.2 packaged dependencies

The Go build declares JGraphX 4.2.2. The diagram uses mxGraph, mxGraphComponent, mxCell and mxHierarchicalLayout. The Build check compares the separate library JAR with the compile classpath copy in an isolated build directory. The descriptor JAR must contain the [JGraphX license](../plugins/go/src/main/resources/META-INF/licenses/jgraphx.txt) and [artwork attribution](../plugins/go/src/main/resources/icons/NOTICE.txt). Both plugins must carry the [repository license](../LICENSE.md) in their own descriptor JAR. These are byte comparisons against the checkout. No runtime IDE API or plugin dependency changed.

### B2.1 distribution sources

Use the pinned [OpenIDE acquisition](../.github/actions/openide-sdk/action.yml) and the [JetBrains OSS distribution channel](https://support.jetbrains.com/hc/en-us/articles/40249774852882-Can-I-still-build-IntelliJ-IDEA-from-source-and-where-can-I-download-the-OSS-build). The initial [idea/2026.3.2 tag](https://github.com/JetBrains/intellij-community/releases/tag/idea%2F2026.3.2) selects a release. Read the actual platform number from its archive. The Linux asset and the Build artifact must each match the SHA-256 in their GitHub metadata. The inner ZIP has its own hash.

The [manual job](SMOKE_TEST.md#b21-manual-workflow) downloads the [Verifier CLI](https://github.com/JetBrains/intellij-plugin-verifier) all-in-one JAR from the JetBrains repository at version 1.411. It records the observed JAR hash. No independent JAR digest has been pinned. The job checks the CLI and plugin bytes before each invocation and after the pair. Each product must supply its own metadata. No IDE starts and the job makes no runtime compatibility claim.

### Evidence for one ZIP

Local Linux x86_64 `go-tools-0.2.0-dev.63.zip` SHA-256 `6b4207a254e90e38d75461c69ed58039e3ae480b59e79cf9a14ee5574865b951`. The [OpenIDE CI results](STATUS.md#evidence-by-revision) cover a separate run. The exact CI artifact hash remains unconfirmed. No JetBrains IDE was launched for this audit.

| Host | Evidence | Conclusion |
|---|---|---|
| OpenIDE IC-263.7307.200.5 | Pinned build. Plugin Verifier 1.411 reported Compatible. | Retain the OpenIDE acceptance baseline. |
| [IntelliJ IDEA OSS](https://archlinux.org/packages/extra/x86_64/intellij-idea-oss/) IC-263.8311.190 | All five required dependencies, all 34 main descriptor extension points and all 1,354 checked member signatures found. | Candidate for the unchanged ZIP. Verifier and runtime pending. |

The Arch `intellij-idea-oss` package was 2026.3.1-1. Verified SHA-256 against the repository index. Its missing `modules/module-descriptors.jar` prevents verification with Plugin Verifier 1.411. Use a complete [upstream OSS build](https://github.com/JetBrains/intellij-community#readme) with its own metadata. A verdict for unified IDEA (IU) cannot establish OSS compatibility.

For the diagnostic inventory, extract the main Go Tools JAR. JDK 25 `jdeps --multi-release 25 -verbose:class -filter:none` identified 614 distinct external classes under com.intellij, org.jetbrains, org.eclipse, com.google and org.jdom. Compare class entries against the host JARs. Read constant-pool member references in the same namespaces with the JDK Class-File API. Match owner, kind, name and JVM descriptor, following parents and interfaces for inherited members. Check XML extension points in the product and plugin descriptors. The inventory includes bundled plugins irrespective of classloader visibility. It cannot prove accessibility, runtime linkage, reflective calls or UI behavior.

### Dependency boundaries

- **Build.** [Gradle](../plugins/go/build.gradle.kts) requires the local IC-263.7307.200.5 SDK. Keep that pin. The packaged descriptor permits `263.7307.200.5` through `263.*`. All 1,059 classes in the main JAR use class version 69 (Java 25). Review actual build numbers, including the final component, before changing the floor. OpenIDE strings in package names, SDK identifiers, actions and DAP client ID do not select a host.
- **Required capabilities.** The [descriptor](../plugins/go/src/main/resources/META-INF/plugin.xml) requires platform, XDebugger, LSP, Coverage and `com.intellij.platform.testRunner`. Both targets ship native LSP and Test Runner. The upstream [common module set](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/build-scripts/src/org/jetbrains/intellij/build/productLayout/CommunityModuleSets.kt) includes LSP. Its [client manager](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp-impl/src/impl/LspClientManagerImpl.kt) contains the W3/W4 methods. Keep both accepted checks and the single gopls session.
- **Coverage.** The [IDEA OSS product](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/build/src/org/jetbrains/intellij/build/IdeaCommunityProperties.kt) includes the coverage module and agent. Both targets provide the required module. Retain the native runner, engine, editor and reports.
- **Optional descriptors.** Java, TextMate and Problems View are optional at load time and bundled on both inspected builds. Verify that the Java descriptor registers the Go project wizard and action guards without disturbing ordinary Java projects. Check .go ownership because `isGoTextMateSource` requires the TextMate file type.
- **API stability.** [Plugin Verifier](https://plugins.jetbrains.com/docs/intellij/verifying-plugin-compatibility.html) 1.411 checked OpenIDE. Review the IDEA OSS results separately once available. It flagged 45 internal and 78 experimental usages, 18 deprecated usages, two scheduled-for-removal usages of CodeVisionProvider.computeForEditor and three override-only calls in GoNewModuleGuard and GoDeclarationOrUsages. Review the latter calls and Code Vision first. Keep warnings visible and distinguish compiler diagnostics from Verifier counts. Follow the [product dependency rules](https://plugins.jetbrains.com/docs/intellij/plugin-compatibility.html) and repeat checks per candidate.

## B3.5 Paths and manifests

The native confirmation reuses DialogWrapper and a read-only JBTextField. The field displays escaped native text. The command receives the original Path and repeats the active GOMOD or GOWORK preflight. The version chooser retains its separate Run Go Get action. No additional platform dependency is needed.

The [U33 and I39 checks](SMOKE_TEST.md#b35-paths-and-manifests) use the production VFS descriptor key, PropertiesComponent, target resolver, popup renderer, selection callback, ExecutionListener and ProcessHandler. U33 supplies two known file URIs to the active client resolver. This exercises chooser dispatch, independently of gopls discovery. I39 exercises actual GotoDeclaration. Its Stop case uses the native Go Tool profile with a run-local loopback proxy and the same GoNativeExecution completion path as maintenance. The UI observations are pending.

## B3.4 Module and SDK isolation

The acceptance companion reuses the project LSP manager listener, lifecycle reconciliation check, native RunManager execution and declaration action. It compares actual descriptor categories across removals and additions, retaining no environment values. These deltas explain which session inputs changed. They do not establish the internal scheduling order. The I45 census checks the configured gopls executable and serve argument. Samples at settled boundaries identify the old and new processes. Transient process launches between samples remain outside the census.

The [B3.4 cases](SMOKE_TEST.md#b34-module-and-sdk-isolation) use the existing VFS and settings paths. There is no new production API, explicit restart or direct library refresh. The original 92-case mapping stays pinned.

## B3.3 Workspace projection

The original projection searched mainModules from the beginning for each member, both during discovery and in the EDT write. Native Path equality and putIfAbsent now retain the first match in each context. Relative or invalid reported directories are skipped. Lookup is lexical and never resolves symlinks or changes case by hand. The existing physical grouping, vendor exception, label ordering and alias bindings remain in effect.

GoLibraryProjection uses the existing ReadAction, WriteAction, VFS and AdditionalLibraryRootsListener contracts. The worker resolves files and compares libraries under read access. The EDT verifies the ticket, trust, configuration, content and exclusion roots, SDK and refresh policy. The write verifies ownership and rejects a superseded list, invalid root or changed URL. The old list includes removed roots for the physical notification. A native failure remains distinct from a failed Go query. Provisional SDK publication and stale VFS rematching can still prepare a native set on EDT before the write, without scanning mainModules again.

The [I32 comparison](SMOKE_TEST.md#b33-workspace-projection) uses real temporary directories with a constructed graph. It stops before installation. Actual notification and navigation behavior require the existing live workspace cases.

## B3.2 External workspace inputs

The existing BulkFileListener handles the old path before a move or rename and the resulting path afterwards. A directory below an external member formerly missed the content-root predicate unless the batch contained another relevant event. Directory checks now use the editable source roots, with the existing independent exclusions, vendor policy and exact replacement recovery paths. The package revision is a generation counter. Multiple callbacks can advance it for one operation.

Only the worker probes file contents. Go selects the workspace identity, including a custom GOWORK path. A regular file up to 1 MiB gets a SHA-256 stamp. The stream reads at most the limit plus one byte to guard against growth. Oversize, denied or inconsistent reads retain metadata, so an equal-attribute edit may escape detection there. Potential ancestor files and sums never get content probes. Compare the initial metadata separately from the selected file sample taken before go work edit. This avoids treating first selection itself as a concurrent edit. The existing scheduler, eligibility checks and publication guard remain in effect.

[I32](SMOKE_TEST.md#b32-external-workspace-inputs) uses [VirtualFile](https://github.com/JetBrains/intellij-community/blob/master/platform/core-api/src/com/intellij/openapi/vfs/VirtualFile.java) rename, move and delete under a write action. Upstream source inspection establishes the call contract only. The target IDE still needs to supply the actual events. No new production platform dependency.

## B3.1 Go toolchain diagnostics

The [Go command](https://go.dev/src/cmd/go/internal/gover/toolchain.go) reports the required and running versions and may include a toolchain explanation. A [workspace member warning](https://go.dev/src/cmd/go/internal/modload/init.go) can state a different version in go.work. That version must not populate the running field. Keep the [Go version forms](https://go.dev/doc/toolchain) separate from the project wizard’s policy for creating new modules.

The extractor accepts stable major.minor and major.minor.patch forms and numbered rc and beta suffixes on major.minor. It caps each number at six digits and requires a token boundary. An incomplete stderr sample drops the last unterminated line from version matching. Other bounded diagnostic categories still use the sample. The notification key uses structured facts and ordered occurrences. The [B3.1 checks](SMOKE_TEST.md#b31-toolchain-diagnostics) cover changes in both version fields and the local flag.

## Bounded service processes

The dev.64 success branch of `Process.waitFor` returned an exit code without checking elapsed time. Even with 3 ns left it requested another 50 ms. The [B1.3 checks](SMOKE_TEST.md#b13-service-process-deadlines) cover this case. The strict [acceptance boundary](ARCHITECTURE.md#service-process-deadlines) follows the existing lint and gopls schema deadlines.

The eight callers cover local launcher validation, Delve version probing, gopls schema discovery, library queries, staged workspace edits, optimization analysis, trace inspection and lint. All reject a limited result. The Delve probe runs separately from the DAP session. No new IDE API is involved.

## LSP lifecycle and editor

- On IC-263.7307.200.5, `GoLifecycleCoordinator.nativeStamp` calls `LspClientManagerImpl.startRequestStamp()` and `nativeStart` uses `ensureStarted` with that stamp. Its returned Job reports completion even when no new client appears. The owner accepts both W3/W4 warnings. Keep the checks visible, including when reviewing IDEA OSS. The [Build checker](../tools/ci/check_build.py) contains per-file bounds.
- A client-added event alone cannot prove cancellation or deduplication. B1 checks rapid trust changes and stale completion. Record actual removal before attributing a stop to the plugin or host.
- The descriptor-scoped inlay adapter treats successful empty replies separately from failed requests. Preserve cancellation of the upstream future. Compare I19 removal and restoration against a clean native client before removing this adapter. [Platform source](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp-impl/src/impl/connector/Lsp4jServerWrapperCreator.kt) marks this boundary internal.
- Keep document identity consistent through URI conversion on both hosts. Check definition, usages and multiple matches on one line. Use the same LSP client for Code Vision, gutter and navigation. Review actual compiled instructions for override-only calls and Code Vision bridges before changing registration.
- External workspaces use module folders and exact-path probes at existing lifecycle boundaries. Keep comparisons of graph, package and presentation state separate. A content change can preserve ordinary file attributes. B3.2 covers that case without broadening watcher scope.
- IDE capabilities and server capabilities are separate. For a transformation, record the advertised action, whether resolution or a dialog is required and the resulting edits. A command name alone does not establish interactive client support.

## B10 dev.88 bytecode

The [exact dev.88 artifact](STATUS.md) passed both static checks. Each target reported 2 scheduled removals, 18 deprecated, 80 experimental, 45 internal and 3 OverrideOnly usages. Both reports attribute the scheduled removals to the override and invocation of CodeVisionProvider.computeForEditor. The JAR still has the erased bridge calling the typed bridge at offset 6 and the typed bridge calling the interface at offset 3. Both OverrideOnly reports identify GoNewModuleGuard.update (82), GoNewModuleGuard.actionPerformed (48) and GoDeclarationOrUsages.native (2). The accepted LSP calls remain at offsets 25 and 99. Keep the warnings visible. Repeat static and runtime checks for the next ZIP.

## B9 bytecode

**30 December 2026 · dev.85 review.** The [regression matrix](B9_MATRIX.md) separates historical observations from the candidate in B10. The available dev.63 plugin ZIP passed its archive integrity check and matches the SHA-256 above and the archived summary in `GoTools-dev.63-JB-Audit.zip` (audit SHA-256 `7fa967a4bfe26ac4ef05d2deae21bba1a575c997b7b7a966da5d241265690b57`). The OpenIDE summary counts 45 internal, 78 experimental, 18 deprecated, 2 scheduled for removal and 3 OverrideOnly findings. It lacks individual finding records. The following offsets and constant pool references were read from the main **dev.63** JAR. They locate calls for review, without assigning individual Verifier finding IDs.

| Caller | Bytecode offset and target | Interpretation |
|---|---|---|
| GoCodeVision.computeForEditor(Editor, Object) | 3 checkcast GoCodeVision$View, 6 invokevirtual #190 computeForEditor(Editor, View) | 0x1041 public bridge synthetic. This is the erased entry. |
| GoCodeVision.computeForEditor(Editor, View) | 3 invokespecial #148 CodeVisionProvider.computeForEditor(Editor, Object) | 0x0041 public bridge. Only this step calls the interface directly. |
| GoNewModuleGuard.update | 82 invokevirtual #76 AnAction.update | Forwarding to the original platform action outside a dedicated Go project. |
| GoNewModuleGuard.actionPerformed | 48 invokevirtual #88 AnAction.actionPerformed | Same dispatch boundary. Check both presentation and execution. |
| GoDeclarationOrUsages.native | 2 invokespecial #15 GotoDeclarationAction.actionPerformed | Superclass fallback for native navigation. Test Java, untrusted projects and Go fallback. |
| GoLifecycleCoordinator.nativeStamp | 25 invokevirtual #851 LspClientManagerImpl.startRequestStamp$intellij_platform_lsp_impl | Accepted W3/W4 pair, first call. |
| GoLifecycleCoordinator.nativeStart | 99 invokevirtual #865 LspClientManagerImpl.ensureStarted$intellij_platform_lsp_impl | Second call. Keep the two compiler warning checks unchanged. |

Only GoCodeVision.class in the main JAR contains the exact case-sensitive string `computeForEditor`. GoImplementationsVision inherits this chain. The source implements computeCodeVision and precomputeOnUiThread. Count the two bridges as one forwarding path and distinguish shouldRecomputeForEditor. The three action calls are consistent with the OverrideOnly count. Confirm the mapping against detailed reports on each target before changing delegation. The W3/W4 visibility diagnostics are separate compiler checks.

Compared with 931cc98, the dev.84 source still has the same two action delegate files. The descriptor retains five required dependencies, three optional descriptors, five Java action overrides and three run configuration types. Check the added liveTemplateContext and defaultLiveTemplates registrations and the GoPreviewRefactoring, GoNewScratch, GoSwitchTestSource and GoGenerateDirective actions in both hosts. Historical extension and signature counts cannot validate those additions.

For B10, save both detailed Verifier reports and inspect the main JAR extracted from the identified Build ZIP. With JDK 25 and `jar_path` set to that JAR, run in a fresh evidence directory.

```bash
for cls in GoCodeVision GoImplementationsVision GoNewModuleGuard GoDeclarationOrUsages GoLifecycleCoordinator
do
  javap -p -v -c -classpath "$jar_path" "io.github.lampatorsherov.openide.tools.go.$cls" > "$cls.javap" || exit 1
done
```

Match each finding to its caller, method descriptor, instruction and owner, including generated methods and any additional classes named by the report. Offsets may change. Record host build, ZIP hash and corresponding runtime result. Check action availability and delegation in both Java and Go, Code Vision refresh after edits, one gopls session and clean shutdown.

## B8 execution and debugging

- The [Go command](https://pkg.go.dev/cmd/go) treats named files as one synthetic package. Keep the observed directory for execution and the real package for SM identity. The debugger validates the expanded argument vector before compiling. Selected tests must remain an exact match.
- [gopls command types](https://pkg.go.dev/golang.org/x/tools/gopls/internal/protocol/command#PackagesArgs) and the [server implementation](https://go.googlesource.com/tools/+/master/gopls/internal/server/command.go) define the optional packages query. Request NeedTests (1) for one file on the current client and match TestFile.URI, TestCase.Loc, name and document symbol. A missing extension leaves typed test and benchmark lenses intact. Check actual responses on the pinned gopls.
- [Go generate](https://go.dev/src/cmd/go/internal/generate/generate.go) filters whole trimmed lines before alias processing. Pass an anchored escaped pattern and a single file to the one-shot native tool profile. Reject ambiguous selections and earlier alias declarations. Recheck saved UTF-8 content and trust on the worker.
- The [Delve DAP arguments](https://github.com/go-delve/delve/blob/master/service/dap/types.go) support showPprofLabels. Preserve thread IDs and display the returned names. The [DAP Thread type](https://microsoft.github.io/debug-adapter-protocol/specification#Types_Thread) does not assign structured label semantics to name. No client-side grouping by string parsing.
- Recheck the editor popup chooser, file navigation, native RunManager persistence and XDebugger UI on each 263 product. No new IDE dependency or auto-run service. SDK compilation and runtime results pending.

## B7 refactoring and generation

**dev.88 Host evidence.** The [server rename handler](https://go.googlesource.com/tools/+/master/gopls/internal/server/rename.go) returns a workspace edit. The [Go rename implementation](https://go.googlesource.com/tools/+/master/gopls/internal/golang/rename.go) can move a directory or individual files. Inspect the actual response on the pinned fixture. Apply only validated text and resource changes in a separate test module. The CLI write path produced a partial rename on e228900. This changes no IDE API, client or fallback.

Review [GoRefactoring.kt](../plugins/go/src/main/kotlin/io/github/lampatorsherov/openide/tools/go/GoRefactoring.kt) against the exact SDK in Build and both Verifier runs. These are source references. They establish neither target runtime behavior nor the installed server's answers.

- [Client capabilities](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/src/api/LspClientCapabilities.kt) and [TextDocumentService](https://github.com/eclipse-lsp4j/lsp4j/blob/main/org.eclipse.lsp4j/src/main/java/org/eclipse/lsp4j/services/TextDocumentService.java) distinguish action data, edit resolution and Rename. The plugin leaves initialization unchanged. A successful null code-action list becomes empty. A failed list request fails the observation. A null Rename result remains inconclusive.
- [gopls producers](https://go.googlesource.com/tools/+/master/gopls/internal/golang/codeaction.go) and [transformations](https://go.dev/gopls/features/transformation) distinguish immediate edits, deferred fixes and commands. The new action accepts direct or resolved edits only. An edit combined with a command, a disabled action, annotations, unversioned or repeated targets, resource changes and snippets fail closed. The limit is 32 open writable project Go files, 64 edits per file, 1,000,000 UTF-16 units per input, 65,536 per replacement, 256,000 total inserted per file and 2,000,000 for the combined before and after text. Each document version must match. [WriteCommandAction](https://github.com/JetBrains/intellij-community/blob/master/platform/core-api/src/com/intellij/openapi/command/WriteCommandAction.java) groups changes. VFS and document stamps cover observable changes. No disk lock against concurrent external programs.
- [Interactive forms](https://go.googlesource.com/tools/+/master/gopls/internal/protocol/form.go) require command/resolve, form fields and answers, then execution. Standard codeAction/resolve cannot stand in for that handshake. The current descriptor has no verified route for these forms or for preflighting a command's later workspace/applyEdit callback. Do not advertise unsupported fields. Existing native handlers remain intact. Test generation, extracting a new file and tag commands therefore require independent native evidence. New → Go Test File is a template.
- The [move_decl CLI](https://go.googlesource.com/tools/+/master/gopls/internal/cmd/move_decl.go) writes immediately. Use it only inside a fresh Host fixture. Its result cannot establish native support for refactor.move.moveDeclaration. Compare that kind independently with refactor.extract.toNewFile. [B7 checks](SMOKE_TEST.md#b7-refactoring-and-generation) record the boundaries.

## Live lint evidence

B5.2 uses the upstream stable release metadata and the [GitHub release asset digest](https://docs.github.com/en/rest/releases/assets). The runner accepts one matching Linux or Windows amd64 archive, checks size and SHA-256, then reads only the expected executable. The tag supplies the expected release number for this job. The product still probes config path and run options directly. Version parsing stops before the Go build metadata.

Host compares the raw local replacement diagnostic to the plugin result before comparing structured edits. The GUI records the count of output overrides from the verified CLI, the checked source from the published batch and the observed navigation offset. The optional com.intellij.problemsView dependency supplies GoLintProblemSink. A separate disposable profile disables that plugin and requires an absent sink while retaining native gopls, editor and tool window checks. Runtime verification remains pending.

## B6.4 project context

The [Go command](https://pkg.go.dev/cmd/go) supplies the effective environment and package files. With GO111MODULE=off and a content root strictly below a GOPATH src entry, use the existing bounded package query. Require a matched directory under the project, reject standard packages, dependency-only entries and synthetic test identities. Keep GoFiles, CgoFiles, TestGoFiles and XTestGoFiles. No module build list or vendor/modules.txt is required in this mode. The Host fixture checks a path list, an excluded root, a sibling and a real package with a test and a tagged file.

In the disposable navigation project the companion uses FileEditorManager.openFiles and closeFile to leave one Go source open before B6.4. It refuses to close an unsaved Go document. Each phase records the Go tabs at the settings change. This observation covers the editor manager only. The platform owns its internal LSP document set.

I20 compares the project snapshot with an independent go list of GoFiles and IgnoredGoFiles. Its cgo condition exercises build selection. The separate Host fixture compiles a package importing C when the selected toolchain enables cgo. The compiler remains responsible for C code.

For [gopls inlay hints](https://go.dev/gopls/inlayHints), I19 reads both forms of the LSP label, trims edge padding and compares exact UTF-16 anchors with the IDE inline model. It excludes Code Vision. The scheme check observes an editor color change and the same client across the round trip. Review the screenshots for paint and readability. Successful empty replies retain the existing inlay normalization. A timeout fails the probe.

## B6.3 editing and templates

The [Live Templates SDK guide](https://plugins.jetbrains.com/docs/intellij/providing-live-templates.html) defines liveTemplateContext with a contextId and defaultLiveTemplates with a resource path. GoLiveTemplateContext checks the real editor document and the existing bounded lexical prefix. Whitespace may precede the abbreviation. A missing document or unknown lexical state suppresses expansion. The scratch action delegates naming, creation and mapping to ScratchRootType with create_new_always. Verify scratch APIs and TextMate mapping on both target SDKs.

The [platform LSP support list](https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html) assigns breadcrumbs and sticky lines to documentSymbol and also covers folding and selection. I11 checks the returned function range, a real expanded fold and native selection actions. Visual confirmation of the two rendered scope indicators remains separate.

The [gopls postfix rules](https://go.googlesource.com/tools.git/%2B/master/gopls/internal/golang/completion/postfix_snippets.go) produce exclamation-mark labels and edits that remove the receiver. Verify these against the installed server. I11 samples both option states on a named slice with an ordinary method as a control, then accepts len! through the native lookup.

## B6.2 native hierarchies

The [platform LSP feature list](https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html) includes both hierarchies from 2025.3.1. The [Hierarchy window](https://www.jetbrains.com/help/idea/viewing-structure-and-hierarchy-of-the-source-code.html) owns the direction controls and trees. Check the registered actions and visible rows on the exact OpenIDE target. Keep runtime support unconfirmed until I20 passes.

The companion calls prepareCallHierarchy, callHierarchyIncomingCalls, callHierarchyOutgoingCalls, prepareTypeHierarchy, typeHierarchySubtypes and typeHierarchySupertypes through the active client's TextDocumentService. Each worker request has a five-second deadline. The list response helper already used for inlays preserves upstream cancellation and maps a successful null to an empty result before the deadline wrapper. The production interceptor still handles inlays only.

Follow [gopls navigation semantics](https://go.dev/gopls/features/navigation). Treat call edges as static. Match the item's declaration separately from the caller's fromRanges. The fixture uses named types and a single implementation in another package. The view-close check observes disposal and editor state. It cannot establish wire-level cancellation.

## B6.1 native navigation

The [platform LSP feature list](https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html) covers type definition, document symbols and workspace symbols. The companion looks up GotoTypeDeclaration, FileStructurePopup and GotoSymbol and uses their active keyboard shortcuts. The expected entry points are the native editor, the structure tree and the Symbols tab in Search Everywhere. Confirm action availability, focus, rendered rows and actual selection offsets on IC-263.7307.200.5. A server response alone cannot pass these observations.

GoEditorDemandListener handles FileEditorManagerListener.selectionChanged to invalidate the previous text editor’s request and target ticket. Losing focus to a chooser is distinct from changing file editors. GoVisionQueries preserves null through the bounded request and target resolution path. A completed empty references list can yield a zero count. Null and incomplete targets yield no count. No symbol index, extra LSP client or global action override is added.

## B5.4 lint controls

The upstream [configuration reference](https://github.com/golangci/golangci-lint/blob/main/.golangci.reference.yml) shows the array of names from `help linters --json`. This catalog describes the installed binary. The [configured list](https://golangci-lint.run/docs/configuration/cli/#linters) depends on the working directory and configuration. An application page has no single project directory. Resolve configuration again for each target. A configured file suppresses both IDE defaults, including when it omits a field. A failed lookup stops that check.

Inspect [run flags](https://golangci-lint.run/docs/configuration/cli/#run) on the verified executable. An explicit selection uses `--enable-only` and a positive CPU limit uses `--concurrency`. The latter controls parallelism within one run. The plugin still serializes module checks. Optional flags do not become baseline requirements. Accept unique bounded rule identifiers and validate settings again before launch. Keep `--fix=false` and all output safeguards.

[fmt](https://golangci-lint.run/docs/configuration/cli/#fmt) advertises diff and stdin modes. Check the actual help and exercise diff on a disposable Host input when advertised. No verified IC-263 integration transfers native formatting, save, Undo and commit handling to this executable. Keep the existing gopls owner and the separate confirmed single-edit path.

## golangci-lint L3

- Inspected FileDocumentManagerImpl on IC-263.7307.200.5. It publishes completed writes through FileDocumentManagerListenerBackgroundable.afterDocumentSaved. Use its project topic for saved local Go sources. The project service owns a coroutine with a 350 ms debounce and at most 64 distinct package directories. Await ActionsOnSaveManager.awaitPendingActions before collecting the package. This experimental SDK method is isolated in GoLintSave.kt and needs review on a platform change.
- A manual run removes covered pending requests and supersedes the old generation. Background checks share one project lock through process cleanup. The next batch runs after the active task, with the latest saved file per directory. Skip dirty inputs. Never prompt for a save during an automatic check. Stop, settings changes, tab disposal and trust loss cancel pending work. No idle timer or separate file watcher.
- The local Linux CLI fixture reported version 2.16.0. Its misspell diagnostic on a CRLF file containing Cyrillic and a supplementary code point had Offset 24, Column 11 and one SuggestedFixes.TextEdits element with Pos 24, exclusive End 27 and Base64 NewText. Its gofmt replacement spanned lines. The plugin accepts only a single unambiguous replacement anchored at the verified issue position within one matching SourceLines entry. Check UTF-8 byte boundaries, canonical Base64, valid text and size bounds. Keep malformed, conflicting, multiline and unsupported fixes diagnostic-only. No version pin or message parsing.
- Check stamps, disk content, writable file identity, document generation and saved text before preview and again after confirmation. Apply a single WriteCommandAction, save through FileDocumentManager and request a fresh package result through the same queue. The CLI always gets --fix=false. The command changes no config and performs no batch edits.
- [U46](SMOKE_TEST.md#golangci-lint-l3) records only an allowlisted argument subset with paths replaced, a numeric version or unknown, expected and observed CLI positions, outcomes, run ID and screenshot digests. The disposable fixture supplies all source text. No raw JSON, executable paths or environment are copied into the trace.

## golangci-lint L2

- The module action uses current GoProjectSnapshot members and ProjectFileIndex content. For an active go.work the chooser lists local project members. Collapse repeated roots. Recheck GOMOD, GOWORK and module identity before each explicit run. Execute one `run ./...` per module in sequence with the [L1](#golangci-lint-l1) options. A package still uses `.`. The source lookup skips links, nested modules and directories excluded by the Go wildcard. Never open a file solely on the strength of a report path.
- The real CLI emitted one-based UTF-8 byte columns, a zero-based byte Offset for errcheck and Column 0 with inclusive LineRange for dupl. Convert to zero-based UTF-16 offsets in LF-normalized text. Verify byte boundaries and the document snapshot. Leave unknown paths, redirects, unsupported text and invalid coordinates in the report. Keep the original CLI coordinates in Source.
- Inspected IC-263.7307.200.5. The optional com.intellij.problemsView descriptor registers a project service using FileProblem, ProblemsProvider and ProblemsCollector from the SDK's problemView.shared module. The SDK jar is compile-only. Keep the core free of these classes. Publish differences with problemAppeared and problemDisappeared. Each editor owns only the range handles added for this result view. EditorFactoryListener restores marks on reopen. Closing the tab, disabling or revoking trust clears them. No LSP restart or daemon sweep.
- Document events and VFS changes invalidate affected results. Compare file identity, size and modification time across collection. Recheck external inputs on IDE activation. Reject late jobs by generation. Save pending inputs only with approval. Keep at most 64 scopes, 10,000 findings and 32 Mi UTF-16 code units of source snapshots across the view. Oldest scopes expire first. Per target cap the lookup at 50,000 entries and 16,384 Go files. Source mapping is limited to 4 MiB and 100,000 lines per file and 16 MiB per target.

## golangci-lint L1

- Go Tools reads the local [CLI](https://golangci-lint.run/docs/configuration/cli/) help and version on explicit request. The Linux fixture reported 2.16.0 built with Go 1.27.4. Go Tools never installs or pins the linter. B5.2 provisions it only in disposable CI jobs. The application stores the choice locally with roaming disabled. An explicit path never falls back to Auto. The check binds the selected path, file identity, size and modification time. Each invocation verifies the choice and capabilities again.
- Run from the selected package directory. Use the SDK environment and PATH from GoToolchain.invocation. Query go env for GOMOD, GOWORK and GOVERSION and compare to a current project context when available. Pass project tags and module mode via dedicated flags. The installed CLI combined config and command-line tags in the fixture. Unsupported resolution overrides fail this check. Build-only flags are excluded.
- Require config path --json and the run flags checked by lintOutputs. The [config search](https://golangci-lint.run/docs/configuration/file/) runs in the same directory as run . and reports an empty path when no config is found. Pass the resolved file explicitly or pass --no-config. Do not fall back when loading fails. No remote schema validation. The Linux probe showed that overriding just the JSON destination still overwrites an existing text report. Clear all advertised non-JSON format paths, override the JSON path, disable fixes, force absolute paths and clear the prefix. A config enabling gofmt, issues.fix, text and JSON outputs preserved all fixture files.
- A private report is bounded to 8 MiB, 10,000 issues and 8,192 characters per message. Drain stdout and stderr separately with a 512 KiB limit each. Use goWaitBounded and goStopBoundedProcess. The run deadline is two minutes. Require exit 0 with an empty Issues array or the requested exit 47 with findings. Reject incomplete or ambiguous JSON. Keep raw output, user code and environment out of logs.
- On IC-263.7307.200.5, RunContentManager accepts RunContentDescriptor and WolfTheProblemSolver exposes file-level external problem methods. L1 keeps one result set in a closeable ToolWindow content, as in Go Optimizations. GoRecordingTask owns cancellation and trust checks. The settings callback uses the initiating ModalityState. The action and ToolWindowFactory both implement DumbAware. The exact SDK wraps a non-aware window in DumbService.wrapGently and hides its content during indexing. The lint controls need no indexes. L2 covers editor and Problems integration. Navigation checks a bounded package source, the editor snapshot and the UTF-8 byte position before calling OpenFileDescriptor.

## B5.3 editor diagnostics

The [upstream assign change](https://go.googlesource.com/tools/+/49368ab3d9463c5a8faf0d8f4e119f484afc24d8%5E!/) supplies the expected fix title and a partial assignment edit. Verify the pinned gopls v0.25.0 response in OpenIDE. The scenario depends on the English [Problems file view](https://www.jetbrains.com/help/idea/problems-tool-window.html) and [intention menu](https://www.jetbrains.com/help/idea/resolving-problems.html). The window ID, renderer text, shortcuts, focus transfer and offsets still require target validation.

The companion uses ToolWindowManager, Swing renderers, Robot and the active keymap for Undo. It reads DocumentMarkupModel alongside the selected Problems content. The descriptor retains severities observed during the session, so absence requires fresh UI evidence. The test requires the same descriptor through Undo and a replacement with `analyses.assign=false` after applying the project override. No production listener, diagnostic provider or code action is added.

## gopls G3

- Go Tools uses the selected server's option hierarchy, type, enum choices, map keys, defaults, documentation and deprecation messages. The Linux v0.25.0 fixture supplies 43 options, expanded to 60 rows. This count is descriptive. Named analyzer rules stay in Analyzers. `staticcheckProvided` is internal. `memoryMode` is obsolete in this fixture. Deprecated options are read-only. Tool-owned environment and build flags, link policy, file watching and vulnerability controls are protected. Safe lens overrides merge with the existing Go Tools defaults.
- Use the existing Configurable and DialogWrapper contracts on IC-263.7307.200.5. FileChooser and FileChooserFactory select a file on user action. ProgressManager runs bounded file reads and create-new writes outside the EDT. The dialog previews the imported text and merges only after validation. Reject duplicate keys, invalid input types, unknown import options and protected keys. Advanced accepts unlisted semantic keys for manually configured servers. Its validation uses the selected catalog when available and core type and policy checks otherwise.
- Two local LSP probes with Edit, 100ms delay, progress disabled and escape annotations off confirmed that disabling assign preserves unreachable. [U44](SMOKE_TEST.md#gopls-g3) checks the same diagnostic transition across native gopls sessions. The descriptor still supplies the merged settings at initialization and in workspace/configuration. Environment remains on the invocation. Existing lifecycle reconciliation handles changes.

## Compact settings

JTabbedPane.SCROLL_TAB_LAYOUT keeps the existing eight components and their Configurable draft in one row. GoObservationTable builds details from displayed cells and full context labels. The warning entry point requests a single selection after the first publication. No tool run or new subscription is needed to read the reason.

GoGoplsAnalyzers uses the existing resolved row for both the wrapped selection text and JTable accessible description. Keyboard traversal uses the existing focus reveal listener while the panel is attached. Loading still disables the group. [U02, U03 and U42](SMOKE_TEST.md#b43-compact-settings) inspect the Staticcheck label and its linked control after loading the pinned local schema. Other servers may omit the boolean option.

## gopls G2

- Go Tools groups analyzers by the documentation URL in local `api-json`. The v0.25.0 fixture supplied 46 Go Analysis, 155 Staticcheck, 30 Modernize and 17 gopls entries. Unrecognized or missing URLs map to Other. No URL is fetched. The group selector requires a boolean `staticcheck` option.
- Five direct LSP probes with the same fixture checked omission, false, true, false with S1002 enabled, and true with SA4000 disabled. Omission retains the server subset. Individual analyses take precedence over the group. The settings merge resolves each key across scopes first, so an application rule also wins over a project group setting. A project rule can override that application rule.
- The existing `GoLspDescriptor` diagnostics customizer observes the source and severity passed to `createAnnotation`. Keep up to 4096 short source identifiers with sets of distinct severity values in the descriptor. Retain no messages or file references for this feature. The table shows observations for matching analyzer IDs in the active session on page load or Refresh. They describe past reports, not the current count or a configurable severity. [U43](SMOKE_TEST.md#gopls-g2) observes an actual SA4000 Warning in OpenIDE.

## gopls G1

- Go Tools uses the existing GoToolchain resolver and the executable's local `api-json` command. The reader accepts user option descriptions, enum choices and keys, analyzer defaults and documentation, hints and lenses. Unknown fields are ignored. Unsupported structure, ambiguous keys, non-boolean analyzer defaults and invalid UTF-8 fail without publishing a partial catalog. No fixed analyzer IDs, release check or external catalog fetch in production.
- Run in the executable directory with the inherited tool environment. Use the existing bounded process cleanup, a six-second process deadline, 4 MiB stdout limit and a bounded stream join. Discard stderr. Cache only in one settings view, comparing selected path, resolved path, file key, size and modification time. Recheck after reading. Refresh forces a new probe, including for an explicitly selected unsaved path.
- Reuse the JBTable and DefaultCellEditor pattern from GoEnvironmentEditor. A filtered row carries its analyzer name. Display server metadata as plain text. The application override uses an absent key, true or false. Preserve unlisted rules and other JSON values. Group replacement into one Undo operation. Reuse the existing configuration merge, validation and LSP lifecycle.

## gopls catalog sample

Local Linux probe, 2026-12-25, Go 1.27.5 and gopls v0.25.0. The installed `gopls api-json` listed 43 user options and 248 distinct analyzers, 161 with Default true and 87 with Default false. These are sample metadata, not a fixed list or a count of warning messages. In two direct LSP sessions with `func f(x int) int { x = x; return x; return 3 }`, enabling assign and unreachable produced two warnings and an unusedfunc information diagnostic. With assign disabled, the other two diagnostics remained. This checks server behavior only. No IDE acceptance was run for this documentation change.

## Opt O3

- Go 1.27.5. Pass `-gcflags=<import path>=-S` to a separate private package build. Keep the project's optimization settings. Re-resolve the environment and package on both sides of the build. Compare the SDK invocation, target, toolchain version, GOFLAGS, source set and the [O1 input snapshot](#opt-o1). The same transitive dependency and native input limitations apply. No plugin-managed network access.
- Read stderr within the existing 8 MiB limit. Bound each line to 128 KiB and the listing to 100,000 rows. Index STEXT rows by symbol and verified file and line. Check the decimal and hexadecimal offsets agree. Keep pseudo-ops, data symbol headers and relocation records separate. Omit hex dumps. A drive colon and parentheses in a path are independent of the final line separator.
- Go's compiler listing gives line positions. Navigation uses the start of the verified line. An inlined instruction can point to its original body inside a caller. Multiple rows can share an offset or a line. No instruction is synthesized for a missing CALL. The Host fixture compares a real call with -S and normalizes objdump addresses relative to the symbol's first instruction. The product never invokes objdump.
- IC-263.7307.200.5. Reuse the existing tool window, editor selection, document and navigation contracts. A virtual table reads the visible cells of a completed result. Indexing and filtering run off the event thread. No new platform dependency or background project scan.

## Opt O2

- Go 1.27.5, cmd/compile/internal/inline/inl.go and cmd/compile/internal/logopt/log_opts.go. The JSON v0 canInlineFunction and cannotInlineFunction records omit the symbol. Pair one record with one -m=2 declaration at the same package file, line and byte column using decision kind and cost or reason. Preserve unmatched structured decisions without assigning an invented name. A cannotInlineCall record may have an empty explanation.
- Count each explicit `inlining call to` at a selected Go source once. Ignore synthetic positions outside those files. Preserve occurrences at equal outer coordinates and distinguish a score from a cost. Only leading inlineLoc positions describe the containing diagnostic in outer-to-inner order. Subsequent chains after escflow belong to individual escape steps. Same-site reports are displayed in compiler order without assigning a caller.
- Compiler output can print the same v.Twice for two imported packages and a local value method, even with separate import aliases. The existing go list query now requests Imports. Require a unique local eligible position and exact compiler spelling for a declaration jump. Suppress potentially qualified names when imports are present. Retain the full receiver and type arguments. All jumps use the [O1 source checks](#opt-o1).
- No new IDE API or dependency. Both views share [O1 limits](#opt-o1), cancellation and cleanup. Related positions are stored by outer site. Text-only decisions use the same message cap as JSON.

## Opt O1

- Target IC-263.7307.200.5. The action uses the existing EditorPopupMenu and ProjectViewPopupMenu contexts, ProjectFileIndex, FileDocumentManager and ToolWindowFactory. Each tab uses the recording task lifecycle, the coverage source stamp and OpenFileDescriptor. Document and VFS listeners are scoped to that tab. No additional language server or dependency.
- Go 1.27.5. The package-specific compiler argument combines -m=2 and -json=0 with a fresh file URI. In cmd/compile/internal/logopt/log_opts.go the compiler writes versioned JSON lines and related positions. The adapter checks version, compiler, package and platform. The main package uses the header name main even when its import path differs. Normalize the Windows file://C:/ form from logopt.uriIfy only at this boundary. Paths must still match selected package inputs.
- JSON escape and leak records own the explanation. Text contributes moved-to-heap and does-not-escape rows. One row represents one decision. Ignore unrelated optimization codes. Missing JSON is flagged explicitly. Malformed or incompatible logs fail analysis. No partial table is published on overflow or cancellation.
- Per command, allow 60 seconds of process execution, 1 MiB stdout and 8 MiB stderr. Cap structured logs at 16 MiB, 256 files, 128 KiB per diagnostic line, 30,000 records including supplemental text rows and 60,000 related locations. The local preview is limited to 65,536 characters. The source set has at most 256 Go files, 4 MiB per file and 16 MiB across sources and configuration snapshots.
- Scope is the selected package's Go inputs and known environment and module files. Source checks do not prove the identity of transitive dependencies or native CGO inputs. Go may perform its usual configured module and toolchain resolution. No server, persistent analysis history, auto-build or user executable launch.

## Compiler output samples

Linux amd64, Go 1.27.5. The following examples explain the compiler output used by O1–O3.

- Inspected cmd/compile/internal/logopt/log_opts.go and the selected SDK help. Built a disposable library in a Unicode directory with a space. One package-scoped -gcflags argument combined -m=2 and -json=0,<private file URI>. The version 0 header identified package, source, OS, architecture and compiler. The escape record included related flow locations. A parameter leak and a heap move conveyed different information.
- The sample JSON reported canInlineFunction and cannotInlineFunction. Only the text output identified the actual inlined call to Twice on line 8. Keep declaration and call-site evidence separate.
- A variable following a comment containing Ж🚀 started at one-based byte column 34 in both outputs. Its zero-based UTF-16 column was 30. Verify compiler positions against file contents before translating to editor offsets.
- After moving the first JSON directory aside, repeating the build with the same destination replayed the same text without recreating that directory. Two distinct destinations produced both JSON files. Use fresh private destinations and verify actual output.
- A separate package-scoped -S build emitted STEXT symbols, offsets, source positions and directives. go tool objdump on the package archive showed an instruction attributed to the inlined body on line 3 and a relocation to Keep at the caller on line 8. Validate each format independently. See the Host and IDE checks for independent evidence.

## Native save and commit checks

Source audit for B5.1. GoLspDescriptor enables LspFormattingSupport and LspOptimizeImportsSupport. GoSettings supplies gofumpt and local. I12 and the first part of I13 call individual editor actions. U03 observes the registered settings page. None of these observations alone verifies the saved bytes.

The companion uses the [ActionManager dispatch contract](https://github.com/JetBrains/intellij-community/blob/master/platform/editor-ui-api/src/com/intellij/openapi/actionSystem/ActionManager.java) for SaveDocument, SaveAll, Undo, ChangesView.ShowCommitOptions and Vcs.RunCommitChecks. It uses the existing ActionsOnSaveManager queue barrier and records document changes and VFS content writes. ReformatCode receives the disposable project root. [Commit options](https://www.jetbrains.com/help/idea/commit-and-push-changes.html) must be present in the actual IDE. The public references do not certify the pinned build. A missing control, rejected action or absent edit fails I13. No Commit or Push action is dispatched.

Dev.102 keeps the existing LspServerListener callbacks. GoVisionRevision stores one project-local identity token for the last initialized descriptor. Initialization and the matching stop serialize their revision changes. A delayed stop for a different token cannot clear the new editor results. No client, descriptor or process is retained by the token. No LSP manager call, polling or new SDK API is needed. The native stop request, document and VFS changes, SDK settings, target identity checks and trust revocation remain independent.

In dev.101 the acceptance companion checks GoLifecycleCoordinator.isReconciled on EDT at dispatch. Navigation still uses installed gutter actions and the visible Code Vision entry. U09 uses the wizard’s existing Swing horizontal scrollbar and measures JViewport displacement on EDT. The initial view stays untouched. No new platform or production API is required.

The dev.100 companion dispatches Vcs.RunCommitChecks first with Reformat code alone. On IC-263.7307.200.5 the native handler ran and the workflow advanced without a document edit. For this outcome the companion reads only new log bytes off the EDT, up to 1 MiB, and checks for the handler followed by another workflow check. The report independently checks the run-scoped interval in idea.log. Missing or changed log signatures leave an unchanged result unverified. A future exact reformat with actual edits and writes requires no log signature. The second invocation enables only Optimize imports. No new platform API is used.

The initialized client supplies the range and on-type capability observations. The test sends no synthetic formatting requests. These flags alone do not establish selection or typing behavior. Verify the registered actions, rendered controls, provider dispatch, Undo boundary and completed writes on IC-263.7307.200.5.

## Chart keyboard access

Hot Spots and Call Tree already bind Enter to the active profile selection. The original Flame Graph binding could open the current frame but mouse hit testing was the only way to change it. Trace Summary counts events by kind. The timeline had Left and Right on the selected lane, and the frame selector and source button lived in the footer. The scroll pane can move a viewport without selecting a frame or changing a lane.

B4.4 uses Swing WHEN_FOCUSED, InputMap and ActionMap on the chart panels. Local arrows select data while the panel owns focus. The charts retain standard traversal keys, existing toolbar actions and pointer handlers. Source lookup still passes through navigateGoProfileSource and its trust, generation, file and revision checks. No global shortcut or new platform dependency is required. See [I76–I78](SMOKE_TEST.md#b44-chart-keyboard-navigation).

## Go Trace T3

- Go 1.27.5. The pprof branch in cmd/trace/main.go uses the goroutine profiles in cmd/trace/pprof.go. With no region or goroutine request the CLI operates on the full trace. The adapter passes exactly one of `-pprof=net`, `-pprof=sync`, `-pprof=syscall`, `-pprof=sched`. The time selection has no role in this command.
- The SDK gets a private copy. T1's 30-second execution and 64 KiB stderr limits also apply here. A separate pipe reads up to 32 MiB of binary stdout plus an overflow byte. A nonzero exit, timeout or overflow rejects the output. GoPprof retains its 64 MiB decoded limit. GoTraceChecks compares sample counts and both totals with a separate SDK export read by `go tool pprof -raw`.
- IC-263.7307.200.5. The Go Trace History Run action reuses the P3 tool-window, confirmation and file-saver APIs. Background tasks share the native execution listeners for project closing and trust revocation and detach on completion. Trace profiles extend the archive header with a source UUID, kind and timestamp covered by the digest. Ordinary profile payloads and export bytes stay unchanged. No SDK or runtime dependency was added.

## Go Trace T2

- Go 1.27.5. Compared internal/trace/resources.go and Event.String and Event.Range in internal/trace/event.go against real parsed output. Use the transition resource GoID or ProcID for a lane. The header G may be the goroutine waking the target. Range scope distinguishes global GC, processor sweeps and goroutine assists. RangeActive can repeat across sync boundaries. Region nesting is per goroutine. Task pairing uses the task ID across goroutines.
- OpenIDE IC-263.7307.200.5. GoTraceBrowser uses a content disposer, showing changes, pooled work and EDT publication. GoTraceChart uses a JBScrollPane with row and column headers and clips painting to visible rows and time. The frame selector reuses the Go Profiles source checks and OpenFileDescriptor. The first Sync wall clock, if present, supplies a conservative file modification cutoff. It cannot prove the binary and current sources match.

## Go Trace T1

- OpenIDE IC-263.7307.200.5. A second Executor ID routes through GoProfileRunner and the same CommandLineState, SM process adapter and lifecycle gate. The tool window uses ContentFactory and JBTable. Import uses a cancellable background task. Save uses the single-extension FileSaverDescriptor and CREATE_NEW.
- Go 1.27.5. Checked cmd/trace/main.go, internal/trace/event.go and actual `go tool trace -d=parsed` output. This SDK emits a Go 1.26 binary header. The adapter checks ordered M/P/G, kind, nanosecond Time, sequential Sync boundaries and known event shapes. It keeps original detail text, decodes Go quoted fields and separates Stack from TransitionStack. Each frame has a function and PC line followed by file and line number. The last colon separates the line number on Windows.
- Limits per operation are 16 MiB input, 32 MiB parsed output, 64 KiB per line, 64 KiB stderr, 200,000 events, 300,000 frames and 30 seconds for the SDK. Bounded streaming limits retained IDE data. The SDK runs as a separate process without an OS memory quota. Unrecognized formats, missing final Sync, overflow and SDK failure discard all events. Diagnostics distinguish only failures detectable from the header, stream and SDK status. A successful decode cannot prove that the recording covered the entire application lifetime.

## Cold start

OpenIDE IC-263.7307.200.5. The Light 100% I51 seed dump on b725653 shows the EDT waiting in getService from refreshGoSdk. The first client on a pooled thread was blocked in ReadAction.computeBlocking during GoLibrarySynchronizer construction. All eight freeze samples show the same initialization path.

The pinned ModuleRootListener interface has beforeRootsChange and rootsChanged callbacks under write access. Reuse its existing connection. Before the first mutation, read the old content and exclusion sets if a VFS callback has not already captured them. Compare against fresh sets after the mutation. An SDK or library notification with identical roots does not invalidate the observation. No service lookup was moved into the acceptance runner.

## Go profiling P3

- IC-263.7307.200.5. Reuses the existing runner, RunMenu, ToolWindow and ContentFactory registration, JBTable, Task.Backgroundable, file saver and confirmation APIs. History uses the same PathManager.getSystemDir and project locationHash boundary as Coverage. No new SDK dependency or bundled third-party library.
- Go 1.27.5. The flag package accepts a flag and value in one argument. Only the profiled program defines its output flag. The I76 fixture uses flag.String and runtime/pprof.Lookup("goroutine").WriteTo with debug level zero. The test binary flags remain exclusive to Go Test.
- Comparison reuses P2 per-function totals and checks signed subtraction. The table is a local view of two parsed inputs. It does not synthesize a pprof file or treat unrelated local address IDs as symbols.

## Go profiling P2

- Pinned OpenIDE IC-263.7307.200.5. GoProfileBrowser uses the existing tool window content, JComboBox, CardLayout, JBTable, Tree and a scrollable Swing flame graph. The content disposer invalidates pending work. A metric change supersedes the older computation. GoProfileBrowser reads the current Go model on a worker and opens a verified line through OpenFileDescriptor.
- Go 1.27.5. The toolchain's vendored pprof driver uses function granularity by default. In internal/graph/graph.go, newGraph walks locations and inline frames in reverse order and tracks nodes already seen within one sample. P2 checks the function totals against go tool pprof -top on a real goroutine profile. Unsymbolized locations are kept separate by location ID and address. The plugin does not fetch symbols or execute imported binaries.

## Go profiling P1

IC-263.7307.200.5 includes the Run and Debug executors and the coverage executor. P1 uses the platform executor and programRunner extension points with a Go-specific ID. GoProfileRunner calls executeState from AsyncProgramRunner. GoExecutionConfiguration retains the existing CommandLineState, SM test console and Before Launch lifecycle. A removable SettingsEditorFragment selects the sampling mode. The configuration stores goProfileKind alongside goTestMode.

The Go Profiles toolWindow uses ToolWindowFactory, ContentFactory and a JBTable. The Run menu import uses FileChooserDescriptor. Disk reads, decoding and Save operations run via Task.Backgroundable. Go output is read by the process worker. Each tab owns the original data. No external viewer, web server, proprietary profiler plugin or extra runtime dependency is required.

The pinned Go 1.27.5 toolchain exposes cpuprofile, memprofile, blockprofile and mutexprofile in go help testflag. It rejects cpuprofile across multiple packages. An explicit -o routes the retained test binary to private storage. The Go source at src/cmd/vendor/github.com/google/pprof/profile/encode.go supplies the wire field numbers. Goroutine snapshots use binary import because go test has no goroutine profile output flag.

## Wizard and import

- B4.2. An always-enabled wizard cell owns the apply validator and its input reset. ValidationInfo receives the target from the typed failure. The inline message wraps at the allocated width. Swing focus is requested only while the same failure remains current. The plugin uses Name and Location property changes to clear feedback without traversing native wizard internals. [U11](SMOKE_TEST.md#b42-wizard-validation) observes the keyboard owner and checks the full message and Git hit target on the pinned IDE.

- B4.1. GoValueAction supplies an inline preferred width. GoForm already asks for a height at a specific width, while the main New Project grid first asks Swing for a preferred size. GoWizardCell adapts this request only on the main page. The existing choice controls and their callbacks stay in place. [U09](SMOKE_TEST.md#b41-wizard-sdk-controls) checks the visible rectangle, the native button metrics, Swing hit testing and the final text line via modelToView2D. No additional platform API is required.

- K11. `setupProjectFromBuilder` compiles on IC-263.7307.200.5 without either visibility suppression. It still carries Internal and Obsolete API annotations. Keep the wizard-owned model and post-commit machinery. The plugin performs no second commit.
- K16. The pinned SDK offers only the unseeded `OpenProjectTask { … }` builder. `goImportTask` copies caller options explicitly, including the frame, existing projects, location, chooser, callback, implementation options and file-open flag. Preserve the full before-init and before-open lists. Append the Go initializer once so the first rejected check stops the chain.
- On this SDK `ProjectManagerImpl` invokes the single effective `preparedToOpen` callback exposed by the task, which the builder accepts. The obsolete VFS refresh bit is unused and fixed by the native builder. Some transferred fields are platform-internal. Recheck fields, hook composition and builder overloads on SDK upgrades.
- The 12 I02 checks exercise the SDK callback chain with the imported fixture project and module. Real wizard publication, reopen and cancellation remain separate GUI checks.

## Cold project model synchronization

On IC-263.7307.200.5 the cached workspace may satisfy the Go model predicate before the deferred JPS import. The Dark 200% I52 log shows the IDE applying JPS storage after gopls initialization. The pinned `WorkspaceModelInternal.awaitSynchronizationWithJpsModel()` waits for the global model and the project loading notification. The SDK can release its waiter after one minute. The companion bounds the call at 55 seconds on its pooled worker outside read actions and the EDT.

This internal SDK dependency is confined to the acceptance plugin. Recheck the method and timeout on SDK upgrade. The launcher independently reads the fixed fixture files after JVM exit and before the next launch. It retains only normalized module evidence. No reimport, editor replay, project repair or extra server request is made.

## Coverage C5

- Acceptance companion uses registered Coverage executor through ProgramRunnerUtil, CoverageDataManager suite registration/selection/unregister, CoverageOptionsProvider, native SwitchCoverage chooser, FileChooser and Messages. It inspects actual CoverageLineMarkerRenderer instances and CoverageViewManager, not a second renderer. GoReportJob is internal for the friend companion to execute the same report operations; no added production test-only endpoints.
- Native checks compile against the pinned SDK and exercise engine/runner, DefaultCoverageFileProvider, CoverageDataManager and RunManager configuration persistence. Cold evidence uses the existing independent JVM sequence with the same project/system/workspace files. Existing Go and Delve API boundaries are unchanged.
- Compare validates revisions, modes, ranges and statement weights independently of hit-counter addition, preserving checked arithmetic for merge. No new platform runtime dependencies.
- SDK compilation and live Native/GUI execution are separate gates. See [C5 checklist](SMOKE_TEST.md#go-coverage-c5).

## Coverage C4

Checked the IC-263.7307.200.5 coverage descriptor, bytecode and matching upstream [suite manager](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/CoverageDataSuitesManager.kt), [native chooser](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/actions/CoverageSuiteChooserDialog.java), [options](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/CoverageOptionsProvider.java) and [suite serialization](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/BaseCoverageSuite.java).

- The platform registers SwitchCoverage in CoverageMenu. The chooser calls ExternalReportImportManager.openSuites, grouping selected suites by engine and calling chooseSuitesBundle. No second shortcut or selection UI. BaseCoverageSuite writes the provider path relative to the system directory. Workspace state restores the runner, creates an empty suite, assigns its project and reads the provider, title and timestamp. Use the public manager for registration and the five-argument engine factory.
- Registration can call deleteCachedCoverageData even for the incoming suite. Native Delete also unregisters after that callback returns and does not ask for system files. Disable it for Go, make the cache callback inert and confirm the dedicated disk action before touching the one owned file. Native Remove calls unregisterCoverageSuite. Closing a tab clears the active projection only.
- coverageGathered delegates ask, replace and add to the platform when an active bundle exists. Check IGNORE_SUITE before dispatch because the platform otherwise opens the first suite unconditionally. CoverageViewManager handles activation. Use the pinned internal options service only for the ignore check. Go imports use the dedicated action so arbitrary files cannot enter the native loader without validation.
- The Coverage view parses numeric columns for its own sorting and metrics. Keep level labels in row presentations. Check Show Selected, persistence, toolbar, settings, prompts and refresh behavior in the target IDE.

## Coverage C3

Used the same IC-263.7307.200.5 archive as C1. Checked the descriptor, bytecode and upstream [CoverageDataManagerImpl](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/CoverageDataManagerImpl.java), [CoverageView](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/view/CoverageView.java), [CoverageListNode](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/view/CoverageListNode.java) and [line marker renderer](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/CoverageLineMarkerRenderer.java). The platform coverage module declares intellij.platform.coverage.agent as a dependency. The first compilation required adding that bundled module explicitly for ProjectData and LineData. It provides data classes only in this integration. Go performs instrumentation.

- Both coverageEngine and coverageRunner are registered. CoverageEnabledConfiguration supplies a session path override. CoverageDataManager.chooseSuitesBundle verifies the provider, replaces the active bundle of this engine and calls renewCoverageData. The annotator signals coverageDataCalculated to open the view and triggerPresentationUpdate to update editors and Project View.
- The platform requests editor annotators from its background executor. The Go adapter installs markers on EDT in batches, with disposal and source checks. ProjectData uses one-based lines. CoverageLineMarkerRenderer expects zero-based keys and provides scheme colors and the clickable native hint. Its standard arrows visit changes of line status. Separate Go actions navigate exact missed blocks.
- CoverageView owns sorting, speed search, filters and source synchronization. It constructs extensions repeatedly, so the immutable model belongs to the suite. Group values expose PSI package directories through PsiDirectoryContainer for the platform selection visitor. Closing the tab calls closeSuitesBundle. A scheme change can synchronously close and reselect the same bundle. Defer cleanup until that selection settles.
- The integration uses version-sensitive platform coverage APIs on this exact SDK. Recheck theme changes and classloader linkage on each target.

## Coverage C2

Reused the [C1 target](#coverage-c1). Checked the CoverageExecutor ID in the pinned JAR and compared the platform [execution helper](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/execution/src/com/intellij/execution/runners/DefaultProgramRunner.kt). The descriptor depends on com.intellij.modules.coverage and Gradle includes intellij.platform.coverage. GoCoverageRunner registers as a programRunner for the built-in executor. AsyncProgramRunner delegates the run lifecycle to ExecutionManager. executeState saves documents and shows the normal ExecutionResult. Go Tool and build-only profiles remain ineligible.

GoCoverageRunner owns execution. GoCoverageEngine handles applicability and suite creation. GoCoverageDataRunner loads the ProjectData projection. Keep console totals tied to each process and verify suite restoration independently.

Go 1.27.5 rejected -fuzz with -coverprofile. Coverage replays exact seed or saved corpus inputs through -run. For a build whose -coverpkg excludes main, keep main instrumented for registration and filter the converted output by import paths expanded with go list in the same context. The CLI fixture includes a named-file main, two packages, stdin, an argument and exit 7.

## Coverage C1

Verified the CI-pinned Linux archive (SHA-256 `a0beb170d708a5e1ac0d534fd8fb4596bc2ce9c51ad6599b864ddeb60bafc2df`). IC-263.7307.200.5, product revision `a827d8b3eb8f5`. Inspected product-info.json, intellij.platform.coverage.xml, JVM signatures and bytecode in lib/intellij.platform.coverage.jar. Compared [CoverageEngine source](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/plugins/coverage-common/src/com/intellij/coverage/CoverageEngine.java). The target binary and descriptor govern.

- The product module `intellij.platform.coverage` provides `com.intellij.modules.coverage`. Java 25 compiled a disposable probe and enumerated declared methods on CoverageEngine, CoverageRunner, CoverageExecutor, CoverageSuite, CoverageDataManager, CoverageViewExtension and ProjectData with lib and lib/modules plus platform-testRunner-plugin/lib and its modules. Without Test Runner, resolving AbstractTestProxy failed. No Java Coverage, GoLand or Pro plugin jars were on the successful classpath. The platform coverage agent module supplies the ProjectData types. No Java agent instrumentation is needed for Go.
- The platform registers CoverageExecutor (ID `Coverage`), dynamic com.intellij.coverageEngine and com.intellij.coverageRunner EPs, CoverageOptionsConfigurable and the Coverage menu. The Go integration uses the bundled module and descriptor alias. Preserve Go Test and runnable Go Build eligibility and createEmptyCoverageSuite for restoration. Do not register another executor.
- CoverageEnabledConfiguration uses PathManager.getSystemPath()/coverage and exposes setCoverageFilePathOverride. Use distinct owned paths per run. CoverageDataSuitesManager persists suite metadata in $WORKSPACE_FILE$. CoverageDataManager exposes addCoverageSuite, addExternalCoverageSuite, coverageGathered, chooseSuitesBundle, closeSuitesBundle and separate unregisterCoverageSuite / removeCoverageSuite. Keep raw counters and source identities independently of the display projection.
- The module registers CoverageDataAnnotationsManager's editor listener, CoverageProjectViewDirectoryNodeDecorator and CoverageToolWindowFactory. Preserve Go statement denominators and partial lines. Do not rely on internal renderer overrides. Check actual classloader linkage, actions and rendering on each target with the [Coverage checks](SMOKE_TEST.md#go-coverage-c5).

## Delve D5

The acceptance companion uses the existing XDebugger evaluator, inline callback, Run to Cursor and ProcessHandler contracts on IC-263.7307.200.5. Production API usage is unchanged. Host tests use the production GoDap client with Delve 1.27.2. The adapter checks one-based paths and positions during initialization. Diagnostic markers are platform-specific. Runtime confidence depends on the [host and GUI results](STATUS.md).

## Delve D4

Reviewed [XDebuggerEvaluator](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/evaluation/XDebuggerEvaluator.java) and [XValue](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/frame/XValue.java). On IC-263.7307.200.5, XValueNodeImpl consults computeInlineDebuggerData and ConsoleViewRunningState captures processInput at attachment. Keep the stream stable during compilation. Use no internal console API.

Checked Delve 1.27.2 [server](https://github.com/go-delve/delve/blob/v1.27.2/service/dap/server.go), [command startup](https://github.com/go-delve/delve/blob/v1.27.2/cmd/dlv/cmds/commands.go), [native redirection](https://github.com/go-delve/delve/blob/v1.27.2/pkg/proc/native/proc.go) and [path matching](https://github.com/go-delve/delve/blob/v1.27.2/pkg/locspec/locations.go). The local DAP server starts in foreground mode. Remote output redirection keeps inherited input. A remote attach halts the existing target for configuration. Stop on entry may report thread 1 before a Go stack exists. Explicit stackTrace levels override stackTraceDepth, so the client caps paging too. A multi-client disconnect without termination leaves the target state unchanged. A single-client server may kill its own launch.

## Delve D3

Checked IC-263.7307.200.5 signatures and upstream [XDebugProcess](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/XDebugProcess.java), [XDebugSessionImpl](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-impl/src/com/intellij/xdebugger/impl/XDebugSessionImpl.kt) and [XCompositeNode](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/frame/XCompositeNode.java). The session consults checkCanPerformCommands before clearing the pause. checkCanInitBreakpoints gates registration. The process also guards its own requests. tooManyChildren accepts -1 for an unknown count and a continuation.

Reviewed Delve 1.27.2 [DAP implementation](https://github.com/go-delve/delve/blob/v1.27.2/service/dap/server.go) and [configuration](https://github.com/go-delve/delve/blob/v1.27.2/service/dap/types.go). showRegisters is common to launch and attach. readMemory resolves adapter-issued references and clips at their bounds. disassemble uses instruction offsets, pads beyond valid code and omits repeated source locations. Core launch takes program, coreFilePath and stopOnEntry. The entry event can report goroutine 1 regardless of selection. Evaluate recognizes call and dlv prefixes even in watch context. Block both on snapshots.

## Delve D2

Checked the exact SDK signatures and corresponding upstream [breakpoint type](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/breakpoints/XBreakpointType.java), [manager](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-impl/src/com/intellij/xdebugger/impl/breakpoints/XBreakpointManagerImpl.java) and [modifier](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/frame/XValueModifier.java). Default breakpoints start disabled in the creator. Explicitly enable both exception defaults. Non-line points use updateBreakpointPresentation. Set Value returns immediately and sends the child name with its parent reference on the session worker.

Reviewed Delve [DAP 1.27.2](https://github.com/go-delve/delve/blob/v1.27.2/service/dap/server.go) and [breakpoints](https://github.com/go-delve/delve/blob/v1.27.2/pkg/proc/breakpoints.go). Match the advertised filter IDs, including `runtime-fatal-throw`. Data and exception updates need a stopped target. Data IDs are opaque and nonpersistent. Changing access for an existing ID requires removing it before adding it. Instruction references are base-0 signed 64-bit addresses. SetVariable echoes the input, so re-read the values in XDebugger. The test companion implements the deprecated abstract one-argument tooManyChildren callback required by the pinned XCompositeNode interface.

## SDK attachment

At `931cc98`, a throw from the project SDK write or `configuredSdkChanged` skips `sdkAttached` and the following refresh. A terminal resolver callback only clears RESOLVE. It cannot release ATTACH. This follows from the plugin code. The frequency and origin of native failures are unknown.

B1.2 uses the existing EDT, WriteAction, project notifications and library synchronizer. A ticket is consumed once. Reentrant SDK changes supersede an older callback even inside a write. The trust wait returns to ATTACH if a new selection supersedes its pending graph. A skipped or rejected refresh cannot create a new wait. Cancellation propagates. The warning uses a fixed stage description and expires on success, trust cleanup or disposal.

[U15](SMOKE_TEST.md#b12-sdk-attachment-recovery) supplies a failure at the write or publication boundary through the same commit sequence. Only the companion supplies the faults. Native SDKs and the following successful refresh use the real project. This cannot establish that OpenIDE itself throws either exception.

## Rapid trust changes

Source observations at `931cc98`. The [B1.1 probes](SMOKE_TEST.md#b11-rapid-trust-changes) use existing companion access. Host behavior is pending.

- `GoLifecycleCoordinator.onProjectUntrusted` queues a TRUST request. A subsequent trusted event may set the restore barrier before the same queued `drain` evaluates eligibility. The ineligible path invalidates the state, cancels the start job and calls `stopClients`. A generation check also discards stale descriptor computations. Neither that check nor a new SDK resolution establishes that the old native client disappeared.
- `GoNativeExecution.allowed` reads current trust and the phase gate. Stop permanently closes that gate. Build checks again before `GoBuildArtifact.publishAll` and before launch. A running Go Test or Go Tool can advance inside the same CLI process. The Before Launch provider checks completion, exit and current trust after its child exits. I40 and I57 observe whether the host stops each child across the transition.
- Debug subscribes through `GoDebugProcess.startLifecycle`. Coverage, profiling and tracing use the recording listener. Keep their existing cleanup, Stop and Attach semantics. The ordinary execution probes do not establish debugger or capture behavior.

## Before Launch confirmation

At dev.65 the refusal callback counted down a latch and the start callback wrote an independent handler reference. A refusal followed by a start before the worker read that reference could produce success. The candidate serializes first completion and uses the latch to publish that decision. It scopes the existing execution topic connection to a disposable for the startup phase. It retains exact environment identity and the existing 100 ms cancellation checks.

The [event order inspection](#execution-event-order) concerns a successful descriptor. It gives no guarantee of a refusal callback on every runner return. The [B1.4 probes](SMOKE_TEST.md#b14-before-launch-startup) separate the default runner with a pre-canceled profile, a held fresh tool, and deliberately controlled delivery. A canceled profile can return null from `getState` before the runner attempts to create a descriptor. Silence there does not establish lost delivery for a fresh child. Neither the isolated Java model nor direct listener calls establish an OpenIDE defect.

## Execution event order

Inspected ExecutionManagerImpl bytecode on IC-263.7307.200.5. For a fresh handler, the three-argument ExecutionListener.processStarting precedes ProcessHandler.startNotify and processStarted follows it. Already-started descriptors skip the first callback. The companion subscribes once at the earliest available callback, retaining processStarted for test actions. No product API change.

See [API](API.md) for current contracts and [STATUS](STATUS.md) for run evidence.

## Delve session protocol

- Inspected IC-263.7307.200.5 product layout and classes. `intellij.platform.debugger` is a product module containing DefaultDebugExecutor and XDebugger. Explicit Gradle `bundledModule` and the `com.intellij.modules.xdebugger` alias in the product and companion descriptors provide the boundary. The alias is declared in `intellij.platform.debugger.impl.xml`. No dependency on a GoLand plugin or on the inaccessible LSP4J debug classes from the early probe.
- Reviewed the comparable [session builder](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/XDebugSessionBuilder.kt), [process](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/XDebugProcess.java), [breakpoint type](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-api/src/com/intellij/xdebugger/breakpoints/XBreakpointType.java) and [session implementation](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/xdebugger-impl/src/com/intellij/xdebugger/impl/XDebugSessionImpl.kt). The runner returns the builder result descriptor. The session clears the selected frame before dispatching a step, so the listener records the selected goroutine in beforeSessionResume.
- Reviewed the pinned Delve [server](https://github.com/go-delve/delve/blob/v1.27.2/service/dap/server.go) and [configuration](https://github.com/go-delve/delve/blob/v1.27.2/service/dap/types.go). Delve emits initialized before the launch/attach reply. The client waits for both, sets source breakpoints and then sends configurationDone. It requests remote output for exec, uses client-to-server substitutePath and requests terminateDebuggee=false on detach. The headless server controls single-client shutdown. Conditional and non-suspending log breakpoints require the corresponding capabilities.
- Verification status is recorded in [STATUS](STATUS.md). Host protocol and registration tests do not establish graphical behavior.
