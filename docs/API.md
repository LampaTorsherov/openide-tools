# API contract and references

## dev.36.2.4 candidate

The Go opener receives `ProjectOpenOptions` and derives its task from the original platform options. The Go Command task publishes detached XMLB state and returns a promise for configuration. Native file navigation runs outside the creation write command. Code Vision returns a ready state from the existing editor cache. See API_AUDIT for the pinned compatibility boundaries and unverified signatures.

Exact binary inventory confirms class and descriptor presence, not signatures or runtime behavior.

| Area | Target API | Status |
|---|---|---|
| LSP | `com.intellij.platform.lsp.integrationProvider`, `LspIntegrationProvider`, `ProjectWideLspClientDescriptor` | present; native first |
| CodeLens | `LspCodeLensCustomizer`, `LspCommandsCustomizer`, `LspCustomization` | present; click and capability isolation unverified |
| DAP | XDebugger, LSP4IJ DAP candidate | separate decision |
| Environment | `EelApi`, `EelMachineResolver`, `EelEnvironmentInitializer` | classes and EPs present; resolver experimental |
| Remote | `IjentDeployer`, `IjentConnectionStrategy`, `IjentSessionProvider`, `IjentNioFileSystemProvider` | present; public access, agent and provider unproven |
| WSL | `com.intellij.platform.ide.impl.wsl` | bundled alias; real runtime unverified |

P1 directly referenced only `LspIntegrationProvider` and `EelApi`. Optional class visibility probe uses the plugin classloader without initialization; visibility does not prove that the API is supported or functional. No internal module dependency is declared. Both probes returned visible on 2026-12-10. Native project, run, test, debug and language APIs remain to be verified.

Upstream SDK: https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html

P2a uses `LspIntegrationProvider.fileOpened`, `LspClientStarter.ensureClientStarted`, `ProjectWideLspClientDescriptor.isSupportedFile`, `getLanguageId` and `createCommandLine`, plus the `com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(Project)` guard. Exact target signatures are compile-gated. No custom transport or second LSP client yet. See https://plugins.jetbrains.com/docs/intellij/trusted-projects.html .

P2a fix: the legacy `com.intellij.ide.impl.TrustedProjects` import fails to compile on the exact OpenIDE SDK. Current upstream Terminal and External System sources use `com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(Project)`. Target compile/runtime still pending; the trust check remains mandatory.

P2a formatting candidate: `LspClientDescriptor.lspCustomization` → `LspCustomization.formattingCustomizer` → `LspFormattingSupport.shouldFormatThisFileExclusivelyByServer(VirtualFile, Boolean, Boolean)`. Upstream API dump confirms JVM signature; exact SDK compilation is pending. Scope is the same local `.go` predicate as the gopls descriptor. See [SDK customization](https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html) and [upstream API dump](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/api-dump.txt).

## Engineering probe (candidate; target compile/runtime pending)

- Native LSP: `LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)`, `LspClient.initializeResult`, `getDocumentIdentifier`, `sendRequestSync(timeoutMs, sender)`. Same-session references/implementations/document symbols/inlay hints/code actions/formatting, read-only. `createInitializationOptions` and `getWorkspaceConfiguration(ConfigurationItem)` for small probe settings; report callback count separately. See [SDK](https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html), [LspClient API](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/src/api/LspClient.kt), [upstream API dump](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/api-dump.txt) and [gopls settings](https://go.dev/gopls/settings). Upstream master is not proof of target ABI.
- Native project SDK/module snapshots use ProjectRootManager, ModuleManager, ModuleType, ModuleRootManager under read action. No model changes or global SDK enumeration. Generic fixture is a separate startup comparison, not suppression implementation.
- Native Settings via `applicationConfigurable`; native RunConfiguration via `configurationType`, ConfigurationFactory, RunConfigurationBase, CommandLineState, ProcessHandlerFactory. [SDK run tutorial](https://plugins.jetbrains.com/docs/intellij/run-configurations-tutorial.html). Relation probe uses JBPopupFactory and OpenFileDescriptor; no persistent Code Vision provider yet.
- Delve protocol proof uses a disposable debug binary and DAP on loopback only, not XDebugger. [Delve DAP server](https://github.com/go-delve/delve/blob/master/service/dap/server.go). Test events are parsed from go test -json, not a native test tree yet.
- Existing environment proof uses `Project.getEelDescriptor`, `toEelApi`, `asEelPath`, `EelApi.exec.spawnProcess`. [EEL SDK overview](https://blog.jetbrains.com/platform/2026/06/the-dev-containers-story-introducing-eelapi-for-plugin-authors/). Existing local/WSL only; no SSH provider registration. Class signatures and extension declarations from exact SDK captured by `tools/audit-sdk.py` in CI. Reflection in diagnostic class visibility reports only, not production access workaround.

## Accepted dev.6 engineering baseline

Native initialization/configuration, format, inlay and token UX accepted; manual relations and Go Run probe accepted. Exact target semantic-token mapping and inheritance-marker signatures exist. Diagnostic special-highlight hooks are upstream candidates pending exact compile check. ProjectOpenProcessor is visible; full JVM startup prevention not established. DAP fixture passed but XDebugger frontend and test UI are not accepted. Range/on-type formatting not advertised; use only lightweight editor indentation for Enter. See final API_AUDIT entry.


## Go 0.2.0-dev.1 contracts (candidate)

`GoToolchain` caches bounded local executable discovery from explicit paths, PATH, environment/GOENV and known directories; clears on explicit rescan/settings apply. Version subprocesses run only on the explicit Detect action. `ProbeSettings` retains old property keys for upgrades; global typed options plus global/project JSON deep merge. Project JSON overrides global; user environment is respected. A manually selected go executable is placed first on the spawned process PATH unless the user overrides PATH explicitly. No global env writes.

`GoProjectOpenProcessor` uses exact-build opening callbacks and `GoSdkType`/`GoModuleType` for fresh go.mod/go.work roots; no automatic mutation of existing `.idea`. `GoCodeVision` uses only the existing client and document symbols/references, with bounded viewport work; native inheritance markers use Go symbol categories. `GoExecutionConfiguration` invokes executable argument lists, no shell; Go Test maps JSON records through `GoTestEvents`/`GoTestProcess` to the SM runner. Debug executor not registered. All of these newly integrated platform contracts remain compile/runtime candidates until CI and acceptance.

Dev.6 candidate: `GoForm` shared compact layout and system executable picker; `GoColors` plugin-local style keys; `GoBuildAction` creates transient Go Build configuration using RunManager/ProgramRunnerUtil. `GoCodeVision` shares its request deadline and permit with supplemental relation queries, renders editor-local gutter markers and anchors result popups to click position. `GoTestEvents` tracks active nodes per package/full test name and supplies nearest actual parent ID and relative display name. No standalone background task or duplicate LSP process.

Go 0.2.0-dev.7: `ProjectJdkTable.getInstance(Project)` and `ProjectRootManager.projectSdk` for selected Go SDK; `ModifiableRootModel.inheritSdk()` for dedicated Go modules. `ProjectActivity` (`com.intellij.postStartupActivity`) reconciles the already loaded dedicated Go model once; settings apply uses the same write-action attachment. The target audit confirms ProjectJdkTable and ProjectActivity signatures; inheritance access is based on upstream root model API, target compilation pending.

## dev.10 regression integration

The new native Code Vision provider IDs are `openide.go.usages` (retained) and `openide.go.implementations`; both use standard Code Vision group settings. Shared lifecycle uses the platform CodeVisionHost invalidation mechanism. The locatable run factory now supplies LocatableRunConfigurationOptions. These additions need exact SDK compilation and product acceptance.

Go 0.2.0-dev.15 candidate: `SdkModificator.addRoot`, `OrderRootType.SOURCES/CLASSES`, `LocalFileSystem.refreshAndFindFileByNioFile`, native module-level `LibraryTable`/`ModifiableRootModel` for cached dependency roots. `LspClientDescriptor` routing roots include SDK and dependency source roots; `createInitializeParams()` restores project-only `workspaceFolders`, `rootUri` and `rootPath`. `findLocalFileByPath` delegates to platform before Windows drive fallback. `LanguageFileType`, `ParserDefinition`, `LexerBase`, `SyntaxHighlighterFactory`, `ColorSettingsPage` and `ProjectViewNestingRulesProvider` for lexical manifests and native suffix nesting; no independent Go semantics. Native Reader Mode settings and navigation remain platform-owned. Exact SDK compile/runtime pending.


Go 0.2.0-dev.16 candidate: project light service `GoLibrarySynchronizer`, `VirtualFileManager.VFS_CHANGES`/`BulkFileListener`, existing disposable `Alarm`, `Task.Backgroundable` and generation-checked native library updates. `LspDiagnosticsSupport.createAnnotation` optional coordinate-only trace delegates to platform; `LspCustomization` default Code Lens/commands support reused by gopls module settings. No new LSP transport, semantic engine or navigation handler. See API_AUDIT and STATUS for verification boundaries.


Go 0.2.0-dev.18 navigation candidate: `GotoDeclarationAction` subclass registered for the existing action ID, Go-only self-definition branching via same-session `definition` and `references`, native chooser/OpenFileDescriptor and HintManager; existing Ctrl-hover display adapter adds `hover` and a non-focusable JBPopup. Exact SDK and keymap/runtime gates remain.


Go 0.2.0-dev.19 candidate: upstream 263 `LspCommandsSupport.executeCommand(LspClient, VirtualFile, Command)` attaches completion to the existing LSP command future; `LspOptimizeImportsSupport.shouldOptimizeImportsInThisFileExclusivelyByServer` preserves server capability check. Active `Keymap.getShortcuts` supplies modifier+single-click navigation gestures. Existing documentSymbol protocol provides exact function/method selection for fallback, and native padded `JBLabel` renders escaped compact signatures. SDK compile and runtime integration remain unverified.
