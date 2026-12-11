# OpenIDE Go / Remote SSH — P0 research

2026-12-09. Preliminary public-source audit; target build identified; binary distribution not yet inspected. No plugin implementation, compilation or IDE smoke test performed.

## Platform

The newest visible tag on the public [OpenIDE tag listing](https://gitflic.ru/project/openide/openide/tag) is `openide/262.9437.185.4`, [commit 77b50643b6a9c5933d95edf6fc4ebdf413282714](https://gitflic.ru/project/openide/openide/commit/77b50643b6a9c5933d95edf6fc4ebdf413282714), based on IntelliJ IDEA 2026.2.1. This is not a claim about the user's installed version or the latest distributed build. The [repository README](https://gitflic.ru/project/openide/openide) currently specifies JBR 25 for building its default source branch. Plugin bytecode/toolchain must be chosen against actual distribution. Local SDK dependency is supported by [IntelliJ Platform Gradle Plugin](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html) via `local(path)` and `localPlugin(path)`; custom OpenIDE product compatibility still needs a build test.

## API matrix

All target availability cells are UNKNOWN until inspection of the exact distribution. Upstream links to `main`/`master` are discovery references, not pinned build dependencies.

| Capability | Candidate API / source | Target availability | Limit / probe |
|---|---|---|---|
| Native LSP | [LspIntegrationProvider](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/src/api/LspIntegrationProvider.kt), [LspServerManager](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/src/api/LspServerManager.kt), [open-source announcement](https://blog.jetbrains.com/platform/2026/06/open-sourcing-the-lsp-client-api-in-intellij-idea-2026-2/) | Unknown | Inspect module and EP; start gopls; compare feature coverage with LSP4IJ. SDK docs still contain commercial-only wording. |
| LSP4IJ | [Developer guide](https://github.com/redhat-developer/lsp4ij/blob/main/docs/DeveloperGuide.md); `com.redhat.devtools.lsp4ij.server`, `languageMapping`, `LanguageServerFactory`, `LanguageClientImpl` | Marketplace candidate 0.21.0.3; exact ZIP unverified | Two servers for .go; inspect language mapping and capabilities; disable duplicate providers. |
| CodeLens commands | Same guide, `LSPCommandAction`, `editor.action.showReferences` | Unknown | Inspect actual server command IDs and args; verify native popup / direct navigation and dirty buffer handling. |
| DAP | [DAP developer guide](https://github.com/redhat-developer/lsp4ij/blob/main/docs/dap/DeveloperGuide.md); `debugAdapterServer`, `DebugAdapterDescriptorFactory`, `DebugAdapterDescriptor`, `DAPRunConfigurationBase` | Unknown | Experimental upstream API; verify actual version, Delve launch/attach, breakpoint and native configuration. |
| Native execution | `ConfigurationType`, `RunConfiguration`, `GeneralCommandLine`, `ProcessHandler`, XDebugger and test runner (candidate IntelliJ contracts) | Unknown | Compile minimal action/RunConfiguration; actual Go execution model not chosen. |
| Environment | [EelApi guide](https://blog.jetbrains.com/platform/2026/06/the-dev-containers-story-introducing-eelapi-for-plugin-authors/); `Project.getEelDescriptor()`, `toEelApi()`, `EelPath`, `EelApi.exec` | Unknown | Experimental; inspect provider registration, filesystem routing, process lifecycle. Local API existence is not SSH support. |
| Remote split | [Split mode](https://plugins.jetbrains.com/docs/intellij/split-mode-and-remote-development.html) | Unknown | Verify actual backend/frontend bootstrap, transport, open licensing and distribution. |
| Remote native project | [EEL/SSH discussion](https://platform.jetbrains.com/t/native-mode-for-wsl-is-now-the-recommended-approach-what-does-it-mean-for-plugin-developers/5024) | Unknown | SSH experiments confirmed upstream, not public support guarantee. Inspect NIO/VFS integration, registration and project opening; prove file save, external change, process and indexing. |
| Go language model | [OpenIDE Go docs](https://docs.openide.ru/languages/go/) | Unknown | Determine bundled FileType, Language, PSI, conflicts with Go plugin; do not rely on Pro. |

## Dependencies

- [LSP4IJ Marketplace](https://marketplace.openide.ru/plugin/lsp4ij/336/): newer page lists 0.21.0.3 (2026-11-10), EPL-2.0, ID `com.redhat.devtools.lsp4ij`. An older cached page listed 0.19.4.6. Verify ZIP metadata and upstream revision before pinning.
- [go-codelens-for-zed](https://github.com/Johnny0x38E/go-codelens-for-zed): MIT, auxiliary Go language server. README confirms separate role from gopls. Server directory retrieval failed during this audit; exact command contract and commit remain unverified. No Zed adapter reuse planned.
- [gopls](https://go.dev/gopls/) and [Delve](https://github.com/go-delve/delve): required tool candidates; versions and actual license notices to be inspected before distribution.
- OpenIDE, bundled and third-party licenses require final review against actual artifact. No closed product component is approved as a dependency.

## Next probes

1. P1: two independent installable ZIPs, each with a native action; build against exact local OpenIDE SDK, clean profile installation and CI compilation.
2. P2: one fixture Go project, gopls completion/diagnostics/definition, supplementary CodeLens and navigation; check collisions and unsaved edits. Compare native LSP versus LSP4IJ before committing.
3. P3: inventory split backend and EEL provider availability. For the feasible path, open an actual remote directory, edit/save a file, detect external change, run an argv-safe Linux process. Verify project integration and latency. If blocked, record why; do not silently substitute a mirror.

## Remaining blocking input

Installation directory or exact distribution download, binary inventory, bundled Go and LSP4IJ status. Help → About received. Target Go tool versions can follow at P2/P5. Source audit is incomplete; public references do not establish binary compatibility. Current local sandbox has JDK 21 and git, no Gradle executable or target SDK identified. No version, plugin IDs, repo structure or implementation language approved.

## Target baseline (2026-12-09)

User-supplied About: OpenIDE 2026.3 open-source, IC-263.7307.200.5, source revision a827d8b3eb8f5, built 2026-12-03, Axiom OpenJDK 25.0.4.1+1-b635.79 amd64, Windows, Kotlin component 263.7307.200.5-IJ. LSP4IJ is not among the listed non-bundled plugins. This does not establish bundled module availability.

- [Public tags](https://gitflic.ru/project/openide/openide/tag) still show 262.9437.185.4 as newest visible release tag. Direct commit URL for the supplied short revision could not be retrieved; exact source correspondence remains unresolved.
- [SDK build ranges](https://plugins.jetbrains.com/docs/intellij/build-number-ranges.html): branch 263, Java 25. [Gradle plugin docs](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html) require Gradle >=9.0 for current 2.x; [configuration docs](https://plugins.jetbrains.com/docs/intellij/configuring-gradle.html?from=IJPluginTemplate) list 2.20.1. Candidate only, not validated with OpenIDE.
- [Marketplace](https://marketplace.openide.ru/plugin/lsp4ij/336/) explicitly lists 0.21.0.3 for OpenIDE 2026.3, ID com.redhat.devtools.lsp4ij, EPL-2.0. Exact build runtime smoke pending.
- P0 binary inventory script openide-inventory.ps1: read-only JAR/class/descriptor inventory; no network or project/config reads. Static inspection only; no PowerShell runtime in current sandbox, script not executed here. Presence of class/EP does not establish accessibility or runtime functionality.
- Proposed first plugin builds: exact local SDK, Java 25, Gradle Kotlin DSL, Kotlin as candidate implementation language, since-build 263.7307.200.5 / until-build 263.* (only exact target planned for verification). No product IDs or repository structure assigned.

## Follow-up decisions and observations (2026-12-09)

Kotlin, Java 25, monorepo and independent plugin artifacts selected as implementation direction by maintainer. SSH is priority, WSL second. The official [Remote Targets documentation](https://docs.openide.ru/tools/remote-targets/) describes Eel-backed WSL projects, Pro-only and SSH/Docker planned. This is evidence for architectural direction, not for availability of an independent provider in the open build. Upstream [Eel agent guide](https://github.com/JetBrains/intellij-community/blob/master/platform/eel/docs/agents/README.md) recommends NIO paths, environment-specific execution/OS detection and project descriptors; it locates IJent instructions in the Ultimate checkout. Check actual distribution and license before reuse. Upstream guide calls Eel a name, not an acronym.

[Official download](https://openide.ru/download/) lists exact open build 263.7307.200.5 (release 2026-12-07); [archive page](https://openide.ru/download/other/) observed 263.7307.200.4. Do not substitute archive .4 for exact .5 or download Pro. Exact archive URL/checksum and SDK not acquired.

[lathe-tools](https://github.com/LampaTorsherov/lathe-tools): inspected main README, AGENTS, REQUIREMENTS, ARCHITECTURE, API, API_AUDIT, STATUS, SMOKE_TEST and CHANGELOG pages. Branch and workflow directory listings unavailable. Follow document roles and verification workflow, not platform-specific implementations or historical overrides.

This follow-up supersedes earlier unselected implementation language and repo structure. Gradle/compiler versions and plugin IDs remain unpinned. No builds or tests executed.

## Target binary inventory — 2026-12-09

Source: user's `openide-inventory.json` (not redistributed), build IC-263.7307.200.5, 1517 JARs scanned, zero scan errors.

- `lib/intellij.platform.lsp.jar`: LspIntegrationProvider, LspClientDescriptor, ProjectWideLspClientDescriptor, LspClientManager, LspCodeLensCustomizer, LspCommandsCustomizer.
- `META-INF/IdeaPlugin.xml` in `lib/intellij.idea.community.customization.jar`: `intellij.platform.lsp` embedded public module; `com.intellij.platform.lsp.integrationProvider` and legacy `serverSupportProvider` declarations.
- `lib/util-8.jar`: EelApi, EelMachineResolver. `META-INF/Core.analyzer.xml` in core JAR declares `com.intellij.eelEnvironmentInitializer` and `com.intellij.eelAlternativeRootProvider`. Embedded `intellij.platform.eel.impl` (internal) declares `com.intellij.eelMachineResolver`.
- `lib/intellij.platform.ijent.jar`: IjentApi, IjentDeployer, IjentConnectionStrategy, IjentSessionProvider, IjentChildPtyProcessAdapter, IjentTunnelsApi.
- `lib/intellij.platform.ijent.community.impl.jar`: IjentNioFileSystemProvider, IjentNioWatchService. Module internal.
- `lib/intellij.platform.eel.tcp.jar`: TcpEelMachine, TcpEelEnvironmentInitializer, TcpEelMrfsBackend, SshEelConsts. Module internal; not proof of SSH provider.
- `lib/intellij.libraries.sshj.jar` present; no claim it is publicly exposed. Split-related JARs are not evidence of full usable remote host. TextMate Go syntax is present, dedicated bundled Go plugin not found in bundled plugin list.

Decision: native LSP first; LSP4IJ remains fallback and DAP candidate. EEL/IJent first for remote feasibility. Exact API annotations/signatures and backend still unverified.

Official exact SDK listing: https://openide.ru/download/other/ — build 263.7307.200.5. Linux archive: https://download.openide.ru/263.7307.200.5/openIDE-263.7307.200.5.tar.gz ; checksum same URL + `.sha256`. Direct archive and checksum fetch inaccessible from this environment; CI obtains vendor sidecar and verifies bytes, digest not yet independently pinned. Gradle 9.7.0, Kotlin 2.4.20 and IntelliJ Platform Gradle Plugin 2.20.1 selected pending actual compile. See https://plugins.jetbrains.com/docs/intellij/configuring-gradle.html and https://plugins.jetbrains.com/docs/intellij/using-kotlin.html.

## 2026-12-10 — P1 runtime evidence and P2a

Both P1 actions loaded on IC-263.7307.200.5; all displayed class visibility checks passed. This does not initialize LSP or IJent. User screenshots and reported CI run 48326475169 are the evidence. Native LSP setup follows the documented client-named API: https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html . Upstream API dump lists getLanguageId: https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/api-dump.txt . Exact target compile and runtime are still required; no go-codelens protocol or SSH functionality inferred.

## 2026-12-10 — P2a compile failure and trust API correction

CI run https://github.com/LampaTorsherov/openide-tools/actions/runs/48490943302, checkout `74b6813cf64ab5958780b149a7983f4faa5139c7` (`dev`), failed `:go-tools:compileKotlin` on exactly two unresolved references to `TrustedProjects` in `GoLspIntegration.kt` (lines 4 and 34). Exact SDK acquisition and Gradle configuration reached compilation. The retained P2a archive is the patch baseline; live repository contents were not fetched.

The SDK documentation describes the older trust API, but current upstream implementations use `com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)`:

- https://github.com/JetBrains/intellij-community/blob/master/plugins/terminal/src/org/jetbrains/plugins/terminal/TerminalProjectOptionsProvider.kt
- https://github.com/JetBrains/intellij-community/blob/master/platform/external-system-impl/src/com/intellij/openapi/externalSystem/util/ExternalSystemUtil.java
- https://android.googlesource.com/platform/tools/adt/idea/+/153c1c6d2c8b64364a5ff97e28e817d7228338bf — IC-263 trust check evidence.

Correct import and call, keep the fail-closed eligibility check, and bump Go to dev.3. No reflection, fallback to trusting all projects, or changes to Remote Tools, toolchain or LSP transport. Exact OpenIDE compilation and runtime are still required; upstream evidence is not proof of target ABI compatibility. The original binary inventory did not enumerate this trust class.

## P2a formatting failure and candidate fix (2026-12-10)

User screenshots demonstrate that Reformat Code optimizes imports but leaves `func formatProbe( )int{` and the irregular body intact. This is not merely a tab width issue. No protocol trace was supplied, so whether a formatting request was emitted or returned edits is unknown.

- [IDE documentation](https://www.jetbrains.com/help/idea/language-servers.html): LSP formatting normally yields to other formatters.
- [JetBrains support response](https://intellij-support.jetbrains.com/hc/en-us/community/posts/16860738678162-Creating-a-pluging-to-integrate-my-LSP-with-CLion-Formatting-issues): recommends overriding the exclusive-formatting policy for a similar symptom.
- [Upstream API dump](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/api-dump.txt): `LspFormattingSupport` implements `LspFormattingCustomizer` and exposes `shouldFormatThisFileExclusivelyByServer(VirtualFile,Z,Z):Z`. `LspCustomization` exposes `getFormattingCustomizer`. Parameter names and exact target signature were not retrieved.

Decision: explicitly claim formatting of supported local Go files through the native gopls descriptor, leaving all other customizations at defaults. No shell formatter, extra keybinding, or changes to import optimization. Range formatting is not asserted. If the retest fails, inspect the formatting request/capability and response using local, redacted diagnostic evidence before adding another provider. Exact target compile and smoke pending.

## 2026-12-10 — approved scope and consolidated engineering probe

P2a dev.4 full-file formatting accepted by user; existing native LSP remains basis. gopls supports references and bidirectional implementation search, so separate go-codelens-ls is no longer desired. [gopls feature index](https://go.dev/gopls/features/) and [settings](https://go.dev/gopls/settings) describe semantic tokens, hints, formatting and settings; versions vary. Use single session for all Go semantic data; do not add own analyzer or hidden scans. [LspClient source](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/src/api/LspClient.kt) and [API dump](https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/api-dump.txt) expose the direct request API and configuration hooks; exact 263 compile still pending. Native inheritance-marker/Code Vision provider implementation needs exact signatures and UI proof; manual relation popup is a narrower proof.

JVM startup: user observes JDK discovery and indexing in a pure Go project. [ProjectOpenProcessor discussion](https://platform.jetbrains.com/t/how-is-projectopenprocessor-supposed-to-be-used/4442) illustrates Java startup activity incorrectly assuming non-Java imports. Test auto vs explicit generic no-SDK model on fresh disposable roots; neither suppresses platform code explicitly. Exact SDK audit captures focused signatures, registration fragments and lifecycle bytecode of platform classes. Avoid unsupported reflection mutation or global plugin disable. No proof of isolation yet.

Run: [official tutorial](https://plugins.jetbrains.com/docs/intellij/run-configurations-tutorial.html) establishes native configuration registration/CommandLineState; actual native Run Probe candidate tests only go version. Delve DAP diagnostic tests actual protocol against known disposable binary; native XDebugger bridge and SM Test Runner integration remain separate. [Delve server source](https://github.com/go-delve/delve/blob/master/service/dap/server.go).

Remote: [EEL overview](https://blog.jetbrains.com/platform/2026/06/the-dev-containers-story-introducing-eelapi-for-plugin-authors/) documents project descriptor, target path mapping and process execution, marks API experimental. Probe uses existing local/WSL environment only, explicitly confirms action; no newly registered remote descriptor or SSH transport. Do not infer native SSH success from visible classes or local EEL. Audit artifact precedes compile so failure still leaves precise target API evidence.

Network decision: honor user environment. Remove forced GOTOOLCHAIN override inherited from P2a. Probe settings disable upgrade/vulnerability code lenses and external doc links, without firewall-like restrictions or silent install. Tool probe executes version checks and dependency-free fixture only when invoked. Full version-aware gopls settings and auto-discovery-driven launch are later product features.

## Engineering Go dev.5 — observed runtime and exact SDK audit (2026-12-10)

Evidence: user report `openide-go-engineering-13944107961128459351.txt`, `sdk-api-audit.zip` (`signatures.txt`, `registrations.txt`, `lifecycle-bytecode.txt`), and user manual results. Do not commit the raw installation inventory or report. Target IC-263.7307.200.5; Windows amd64; Go 1.27.3, gopls 0.24.0, Delve 1.27.2.

- One Running gopls client, five references (fixture currentFile count was 0, not validated; URI normalization and exact expected locations still need checking), two implementation targets and one reverse relation each for value/pointer concrete types. Document symbols: 8. Manual relation popup and navigation passed. Proceed with native Code Vision/gutter backed by the existing LSP client; actual automatic markers and refresh/caching remain to implement.
- Native Run Probe passed. Go and Delve detected; build, argv, test and subtest passed. Real DAP breakpoint, stopped event, variables (`x=41`), step-over and disconnect passed. This proves protocol, not XDebugger UI; XDebugProcess, XDebuggerManager, XLineBreakpointType and SMTestRunnerConnectionUtil visible. `IDebugProtocolServer` is in the SDK debug library but ClassNotFoundException from the plugin loader. Do not depend implicitly on bundled LSP4J debug; use explicit permitted DAP dependency or a bounded DAP transport, no second debugger engine.
- The descriptor snapshot has `gofumpt=false`, `semanticTokens=false`, both hints false. One configuration request. User saw no strict formatting or hints, numeric literals italic, token test inconclusive. The settings path was not exercised with enabled values; cause of false values unknown. No response for hints and zero formatting edits do not prove server or UI lack these features. SDK lists LspInlayHintSupport.shouldAskServerForInlayHints(VirtualFile) and LspSemanticTokensSupport.shouldAskServerForSemanticTokens(PsiFile); use native hooks. dev.6 enables engineering defaults if unset, preserves explicitly false flags, loads UI values explicitly, reports saved vs initialized settings. Not proof of applied server configuration. No color scheme overrides until Go-specific syntax and semantic mapping are available. See https://go.dev/gopls/settings and https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html.
- gopls advertises full document formatting, but not range/on-type formatting. Do not expose unsupported semantic operations as if supported. Advertised commands include `gopls.change_signature`, `gopls.modify_tags`, `gopls.add_test` and experimental interactive command resolution. Investigate actual parameter schemas/client capabilities before promising complete GoLand equivalents. Server capabilities are not runtime acceptance.
- Project snapshot remains JAVA_MODULE and JavaSDK despite user seeing no indexing in this run. Exact SDK: `SetupJavaProjectFromSourcesActivity.execute` checks process-wide `idea.java.project.setup.disabled` and `PlatformProjectOpenProcessor.Companion.isOpenedByPlatformProcessor(project)`; `ExistingJdkConfigurationActivity.execute` checks global registry `jdk.configure.existing`, returns if project SDK exists, otherwise calls JavaHomeFinder; `SdkPreIndexingRequiredForSmartModeActivity.runActivity` cancels current pre-indexation, rather than starting it. No project-local veto for all JVM startup tasks proven. Correct `ProjectOpenProcessor` FQN is `com.intellij.projectImport.ProjectOpenProcessor`, not `com.intellij.ide.impl.ProjectOpenProcessor`. SDK has projectOpenProcessor, moduleType and sdkType registrations, OpenProjectTask lifecycle callbacks. Prefer explicit Go opener / module / SDK initialized before startup. Do not globally disable Java, mutate registry/system properties silently or remove registered extensions. Global Java SDK work may still occur; full isolation conditional. Need fresh pure-Go and mixed-project runtime acceptance. No generic-project result received.
- Remote Tools not installed for this round; all SSH/WSL implementation and runtime validation deferred at user request. Keep plugin independently installable, preserve environment-aware design. No remote feature claimed.

## Final dev.6 results and implementation gates

Evidence: final user checklist and report `openide-go-engineering-11565655326832307482.txt`; exact SDK signatures and lifecycle bytecode from previous CI `sdk-api-audit`. Do not commit raw reports.

- Settings fix accepted by user: gofumpt and both inlay categories work, semantic coloring visually accepted. Saved/initial values match; 3 inlays returned. Keep native formatting/inlay/token hooks. Numeric literals italic: exact SDK exposes `LspSemanticTokensSupport.getTextAttributesKey(String,List<String>)`; map Go numeric tokens to a Go-specific/theme-aware number attribute. Exact cause of italic style not yet diagnosed. Enter issue: gopls advertises neither on-type nor range formatting. Add lightweight editor indentation with tests for nested blocks, comments, raw strings, multi-caret and Undo; no formatter or semantic parser.
- Diagnostics: user sees intentional compile error in Problems but only grey in code. Hypothesis: unnecessary tag overrides visual severity. Upstream `LspDiagnosticsSupport.getHighlightSeverity` and `getSpecialHighlightType` are candidate hooks, exact target override signature still to verify. Preserve actual server severity and diagnostic fixes. Do not infer server payload or root cause without evidence. See https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/api-dump.txt .
- Relations repeat: 5 total references, currentFile=0 still not explained, forward 2 and reverse 1+1. Normalize URI identities and validate exact locations/counts before exposing automatic counts. Native `LspInheritanceMarkersSupport.shouldAskServerForMarkers`, `isMethodLikeSymbol`, `isClassLikeSymbol` present in target audit; not proof of correct Go direction or marker behavior. Use existing gopls only, avoid duplicates and unbounded per-declaration requests.
- Project: both opening variants fail JDK activity check; user observed JDK 21 auto-discovery/index under Analyzing Project. JavaSDK/JAVA_MODULE still attached. `com.intellij.projectImport.ProjectOpenProcessor` visible; old FQN for ExistingJdkConfigurationActivity not visible from plugin loader; do not confuse visibility with absence. Exact audit proves existing Java setup has process-wide controls and project SDK presence checks. Dedicated opener and SDK/module initialization are selected; complete prevention of global application-wide JDK jobs remains unknown. No mixed model; no mutation of global flags/extensions. Upstream references: https://github.com/JetBrains/intellij-community/blob/master/platform/platform-impl/src/com/intellij/platform/PlatformProjectOpenProcessor.kt and https://platform.jetbrains.com/t/how-is-projectopenprocessor-supposed-to-be-used/4442 . Internal opening contracts require exact compile and lifecycle acceptance.
- Build/test and DAP repeat success. LSP4J debug protocol interface still invisible from Go plugin classloader; choose explicit dependency or bounded protocol adapter, no independent debugger engine. XDebugger and SM runner UI not yet accepted. DAP advertises logpoints, conditional/hit/function breakpoints, set variable, disassembly, memory read/write, instruction breakpoints; only observed operations are accepted.
- gopls advertises `gopls.change_signature`, `gopls.modify_tags`, `gopls.add_test` and interactive resolve. Advertised commands alone do not prove full supported transforms or UI. Do not use range/on-type format commands not advertised.
- Remote deferred; no SSH or WSL feature claimed.


## Go 0.2.0-dev.1 integration candidate

Exact dev.6 SDK audit validates the existence and JVM signatures of SDK/module/opener classes, native Code Vision provider and clickable entry, LspInheritanceMarkersSupport, LspSemanticTokensSupport, LspClient direct requests and manager restart, SM runner console/properties. Upstream SDK docs cover custom SDK/module registration and Run Configuration. Opening task internals and diagnostic customizer source/API dump are target-specific risks, not proven compilation. New code uses `OpenProjectTask` callbacks and platform module model, not reflection mutation/global Java registry switches. `LspDiagnosticsSupport.getSpecialHighlightType`/`getHighlightSeverity` candidate overrides keep Error visible; upstream API dump, exact compile and real severity test pending. See https://github.com/JetBrains/intellij-community/blob/master/platform/lsp/api-dump.txt and https://platform.jetbrains.com/t/how-can-i-use-openprojecttask/3888 . No API claims for new debugger/coverage features. `goProductChecks` is a CI gate for indentation and test event adapter; exact platform compilation/installation remains a separate gate.

### dev.1 compiler feedback / dev.2 fixes

- The exact SDK audit identifies `SMTestRunnerConnectionUtil` and `SMTRunnerConsoleProperties` in `plugins/platform-testRunner-plugin/lib/modules/intellij.platform.smRunner.jar`, and its plugin descriptor identifies `com.intellij.platform.testRunner`. Use an explicit bundled plugin dependency and matching runtime dependency, not copied JARs. See https://plugins.jetbrains.com/docs/intellij/api-changes-list-2026.html (2026.2/2026.3 module separation).
- CI reports `HighlightSeverity?` from the default diagnostics support and nullable `Sdk?` for `ModuleType.isValidSdk`. Preserve null defaults and error override. `ProjectOpenProcessor.isStrongProjectInfoHolder` is a Kotlin property (JVM getter in the audit); `ModuleManager.getModifiableModel()` is an explicit method. The exact `PlatformProjectOpenProcessor` bytecode calls `com.intellij.ide.impl.ProjectUtilKt.toOpenProjectTask`; add its extension import.
- Expanded CI signature collection for these APIs. Build and runtime remain pending; no claim that lifecycle or native SM runner passed.

Dev.6 candidate: retained SDK audit confirms ClickableTextCodeVisionEntry callback supplies MouseEvent and Editor, and LSP semantic token and inheritance customizers. Root configurable placement, RelativePoint popup, editor markup gutter, ColorSettingsPage and ProgramRunnerUtil execution are documented platform API paths; the exact SDK compilation and runtime appearance of new uses are not verified locally. SDK audit remains disabled in routine CI. gopls predeclared constants use variable with readonly/defaultLibrary (upstream semtok.go); no text-name semantic inference.

## dev.10 API follow-up

Candidate APIs CodeVisionHost.invalidateProvider/LensInvalidateSignal and EditorEx.createBoundColorSchemeDelegate/setColorsScheme are documented in upstream IntelliJ sources/YouTrack; exact SDK compatibility is not established by this source-only review. Do not mark runtime success before CI and acceptance. Restore default LSP capability negotiation rather than forcing hierarchical symbols.


### dev.12 editor stability and comment adapter

`openide-inventory.json` identifies the `com.intellij.multiLangCommenter` EP and the bundled TextMate implementation. Historical open IntelliJ `MultipleLangCommentProvider` and `IndentedCommenter` contracts document the file-specific provider and forcing indentation; the exact SDK method signatures are not included in the old audit, so compile verification is required. The Run-menu `editRunConfigurations` anchor is observed in target XDebugger registrations; MainToolbarCenter is an upstream action group and not confirmed visible in this product. `Document.createRangeMarker`, `MarkupModel.addRangeHighlighter` and exact-range anchors are used to keep display state distinct from fresh LSP query state. Existing native LSP hints are not replaced.


### dev.13 Build placement

The installed SDK inventory contains BuildMenu customization and XDebugger contributions to RunMenu; it does not establish the active header action hierarchy. Upstream JetBrains guidance demonstrates MainToolbarRight with a relative SearchEverywhere anchor (https://platform.jetbrains.com/t/registering-action-in-new-ui-main-toolbar/1310). Previous first-anchor MainToolbarRight, RunToolbarMainActionGroup and MainToolbarCenter attempts failed user acceptance. This candidate uses the demonstrated relative anchor and a plain RunMenu append; it also handles absent event project only for toolbar/main menu and only if a single project is open. Missing context is a hypothesis, not a measured cause. Manual Build UI Diagnostics inspects known ActionManager groups and existing visible ActionToolbar components without mutating UI, running Go or scanning SDK JARs. Optional toolbar accessors are discovered only in this explicit diagnostic. Actual OpenIDE action hierarchy, customization effects and compilation remain to verify; no global action override or toolbar settings mutation.


### dev.14 navigation toolbar evidence

Exact runtime report `openide-go-build-ui-58320957776964539.txt` lists place `NavBarToolbar` and registered `ToolbarRunGroup` with `RunConfiguration`. The place is not itself an action group ID. Historical upstream LangActions.xml nests ToolbarRunGroup inside NavBarToolBar (https://android.googlesource.com/platform/tools/idea/+/refs/heads/snapshot-master/platform/platform-resources/src/idea/LangActions.xml); Android Studio also uses ToolbarRunGroup before RunConfiguration (https://android.googlesource.com/platform/tools/adt/idea/+/f36c1dca7b8d3553652c0f4ba434a2f67bc71282/android/src/META-INF/androidstudio.xml). The exact target group membership is supported by the report; its parent relationship is inferred from upstream, not established by the exact target report. No new API dependency. No custom toolbar schema mutation.

### dev.15 library/editor source audit

Upstream branch `idea/263.7307.200` (not a substitute for vendor ABI): [SdkModificator](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/projectModel-api/src/com/intellij/openapi/projectRoots/SdkModificator.java) confirms URL overload resolves an existing VFS file; refresh outside write lock. [LspClientDescriptor](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp/src/api/LspClientDescriptor.kt) exposes roots, `createInitializeParams` and protected `findLocalFileByPath`; [ProjectWideLspClientDescriptor](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp/src/api/ProjectWideLspClientDescriptor.kt) uses project base directories. Provider docs only guarantee project-content inputs; library routing behavior must be tested. [FileNestingBuilder](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lang-impl/src/com/intellij/ide/projectView/impl/FileNestingBuilder.java) permits empty basename and matches suffixes (thus may also pair other names with these suffixes). [ParserDefinition](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/core-api/src/com/intellij/lang/ParserDefinition.java) supplies default whitespace and spacing hooks. [gopls semantic tokens](https://go.dev/gopls/features/passive#semantic-tokens) are the semantic authority. No proprietary GoLand APIs. Actual OpenIDE compilation and plugin verification remain CI gates.


### dev.16 parity implementation references

Upstream branch `idea/263.7307.200`, not proof of vendor binary ABI: [VirtualFileManager](https://raw.githubusercontent.com/JetBrains/intellij-community/idea/263.7307.200/platform/core-api/src/com/intellij/openapi/vfs/VirtualFileManager.java) declares VFS_CHANGES direct-child message bus delivery; project-owned service subscribes with a disposable connection. `Alarm` is already used by the accepted Go editor decoration state. [LspCustomization](https://raw.githubusercontent.com/JetBrains/intellij-community/idea/263.7307.200/platform/lsp/src/api/customization/LspCustomization.kt) defaults to native code lenses, commands, definition and references. [LspCodeLensCustomizer](https://raw.githubusercontent.com/JetBrains/intellij-community/idea/263.7307.200/platform/lsp/src/api/customization/LspCodeLensCustomizer.kt) delegates native lens clicks to command support; [gopls code lenses](https://go.dev/gopls/codelenses) documents the explicit commands enabled by settings. [LspGoToDefinitionCustomizer](https://raw.githubusercontent.com/JetBrains/intellij-community/idea/263.7307.200/platform/lsp/src/api/customization/LspGoToDefinitionCustomizer.kt) exposes no handler override, so G04 remains open. [LspDiagnosticsCustomizer](https://raw.githubusercontent.com/JetBrains/intellij-community/idea/263.7307.200/platform/lsp/src/api/customization/LspDiagnosticsCustomizer.kt) documents `createAnnotation(holder, diagnostic, textRange, quickFixes)`; trace delegates without altering the range. [LspClientDescriptor](https://raw.githubusercontent.com/JetBrains/intellij-community/idea/263.7307.200/platform/lsp/src/api/LspClientDescriptor.kt) has immutable routing roots; changed roots continue using existing restart mechanism. Exact SDK compile and runtime behavior are not verified here.


### dev.17 upstream API review

Comparable upstream branch `idea/263.7307.200`, not verified vendor ABI: [native executable picker](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/platform-api/src/com/intellij/openapi/ui/TextFieldWithBrowseButton.java), [LspIntegrationProvider](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp/src/api/LspIntegrationProvider.kt), [LspClientWidgetItem](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp/src/api/lsWidget/LspClientWidgetItem.kt), [EditorMouseEvent](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/editor-ui-api/src/com/intellij/openapi/editor/event/EditorMouseEvent.java) confirm relevant contracts. Native [LSP extension registration](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp-impl/resources/intellij.platform.lsp.impl.xml) uses implicit reference providers; implementation source was not retrieved. No native navigation replacement claimed. Use existing same-session requests and standard editor hyperlink markup as a scoped visual fallback, not an independent navigation engine. Exact SDK compile and runtime are required. The native widget version is server metadata; formatting it does not change effective Go selection.


### dev.18 navigation API review

Comparable branch `idea/263.7307.200`: [GotoDeclarationAction](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lang-impl/src/com/intellij/codeInsight/navigation/actions/GotoDeclarationAction.kt) is open and handles mouse shortcuts at `ActionPlaces.MOUSE_SHORTCUT`; subclass preserves inherited platform action paths. [ComponentPopupBuilder](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/platform-api/src/com/intellij/openapi/ui/popup/ComponentPopupBuilder.java) exposes focusable/request-focus/outside-click settings. [OverridingAction](https://github.com/JetBrains/intellij-community/blob/master/platform/editor-ui-api/src/com/intellij/openapi/actionSystem/OverridingAction.java) documents action registration override mechanism; exact vendor action registration and actual Ctrl+Click dispatch remain unverified. Existing LSP request and native chooser contracts are reused. [gopls hover documentation](https://go.dev/gopls/features/passive#hover) describes hover content; no server-wide hover setting is altered. No claim of full native usage search UI or exact binary ABI.


### dev.20 editor parity API audit

Target upstream `idea/263.7307.200`: `LspDiagnosticsSupport.createAnnotation` and `getMessage` expose the diagnostic, `LspClient.getDocumentVersion` permits matching a versioned edit, `LspIntentionAction(client, action).isAvailable()` / `invoke(VirtualFile)` provide native quick-fix execution. Use `textDocument/codeAction` with quickfix context; gopls compiler `UnusedImport` and targeted `Delete import` action, not whole-file organizeImports. EditorFactory document multicaster, VFS bulk events, ProjectFileIndex, CommandProcessor, UndoManager and LookupManager serve lifecycle/eligibility guards. Pure state and batch tests are not proof of exact SDK integration. No new public service or semantic backend.


### dev.24 editor refresh / project creation

Target upstream `idea/263.7307.200`: `DeclarativeInlayHintsPassFactory.scheduleRecompute(Editor, Project)` resets that editor's pass stamp and requests daemon recomputation (candidate mitigation for native LSP hints, not a proven runtime fix). `ModuleBuilder.modifySettingsStep(SettingsStep)` provides the validation/update callback; `SettingsStep` exposes native settings fields and `ModuleNameLocationSettings`. Generic `NewModule` action override uses `OverridingAction` and `ActionManagerImpl.getBaseAction`, isolated in optional Java-plugin descriptor. These contracts were source-checked; exact OpenIDE binary compatibility and native wizard wiring need CI/runtime validation.


### dev.25 modern wizard and LSP cache recovery

Target upstream `idea/263.7307.200`: `LanguageGeneratorNewProjectWizard` in platform/platform-impl, `NewProjectWizardBaseData`, `UIWizardUtil.setupProjectFromBuilder` (internal/obsolete bridge used by the target Java wizard), and `LspClient.invalidateServerResults` (internal/experimental, session-wide cache invalidation). The SDK docs explicitly distinguish the legacy multi-page ModuleBuilder wizard from the language wizard. Exact OpenIDE compilation/runtime still needs CI/acceptance.


### Dev.29 — runtime evidence and exact branch inlay contract

- Runtime Build UI report names native `CompileDirty` and Go build as distinct visible actions. Existing `OverridingAction` guard path, already accepted for project structure, is reused in optional Java descriptor.
- Target branch [`LspInlayHintCustomizer.kt`](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp/src/api/customization/LspInlayHintCustomizer.kt) exposes `shouldDisplayInlayHint(VirtualFile, InlayHint)`; [`PresentationRenderer.kt`](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lang-impl/src/com/intellij/codeInsight/hints/presentation/PresentationRenderer.kt) delegates `toString` to the underlying presentation, not an LSP ownership ID. Therefore correlate only unique prior server position/label evidence; an unmatched shared renderer is left alone. [`LspClient.kt`](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/lsp/src/api/LspClient.kt) explicitly documents `sendRequestSync` returning null for successful null, error and timeout. Wrap the protocol future to distinguish successful empty from transport failure in the recovery query. Exact target compile and runtime pending.

### Dev.30 — event-driven cleanup

Target upstream `idea/263.7307.200`: [CaretModel](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/editor-ui-api/src/com/intellij/openapi/editor/CaretModel.java) and [SelectionModel](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/editor-ui-api/src/com/intellij/openapi/editor/SelectionModel.java) expose disposable-bound listener registration. [Lookup](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/analysis-api/src/com/intellij/codeInsight/lookup/Lookup.java) exposes add/removeLookupListener; [LookupListener](https://github.com/JetBrains/intellij-community/blob/idea/263.7307.200/platform/analysis-api/src/com/intellij/codeInsight/lookup/LookupListener.java) exposes itemSelected/lookupCanceled. Use direct scoped listeners rather than deprecated LookupManager property listeners or timers. Existing LspClient future transformation also distinguishes successful empty results from transport failure for Code Vision. Exact SDK ABI/build and runtime still require CI/acceptance.


### dev.32 — URI contract

- [Target LspClientDescriptor](https://raw.githubusercontent.com/JetBrains/intellij-community/idea/263.7307.200/platform/lsp/src/api/LspClientDescriptor.kt): `getFileUri(VirtualFile)` is open; platform escapes the drive colon and lowercases the letter. `findFileByUri` resolves via `findLocalFileByPath`. [gopls protocol URI](https://github.com/golang/tools/blob/master/gopls/internal/protocol/uri.go): `ParseDocumentURI` uppercases drive and re-encodes using net/url. Local drive URI spelling is canonicalized at descriptor boundary, preserving platform fallback for other URI shapes. gopls source reviewed is upstream master, not the exact installed executable. Exact OpenIDE ABI and runtime remain pending.


### dev.33 — RPC evidence and existing API

The two supplied gopls v0.24.0 RPC sessions contain successful `result:null` for all seven code actions carrying `UnusedImport` diagnostics, including native triggerKind 2. A separate `UnusedVar` action returns valid documentChanges. `source.organizeImports` is already advertised and uses the existing codeAction API; upstream v0.24.0 codeaction.go generates it with DocumentChangeEdit, independently of quick-fix diagnostic text matching. No new IntelliJ API dependency. The existing native LspInlayHintSupport remains; its display hook and recovery service are removed. A null result is allowed by the LSP contract; actual platform applier behavior requires runtime validation. Exact SDK CI pending.
