# API contracts and references — current baseline

This is a navigation map for the pinned OpenIDE IC-263.7307.200.5 API, not an inventory of every method. Use actual repository call sites and [API_AUDIT](API_AUDIT.md) to verify signatures/visibility before making changes. Exact binary presence alone is not API or runtime proof; comparable upstream source is not exact target ABI. For older experimental contracts see [API history](history/API-through-R28.md). For what has actually passed see [STATUS](STATUS.md).

For the [JetBrains Platform audit](API_AUDIT.md#jetbrains-platform-263), check the descriptor in the shipped ZIP, product capabilities and actual API usage. Both OpenIDE and IntelliJ IDEA OSS use product code IC.

| Area | Current boundary |
|---|---|
| LSP / editor | Native `LspIntegrationProvider`, `ProjectWideLspClientDescriptor`, existing client/session for gopls. Same-session document symbols, references, implementations, hover, code actions and formatting; revision-aware async work. Retain the narrow descriptor-scoped inlay response adapter until upstream fix is verified. No LSP4IJ editor dependency or second semantic backend. |
| Project / roots | Native `ProjectOpenProcessor`/`ProjectOpenOptions`/`OpenProjectTask`, `GoSdkType`, `GoModuleType`, native SDK and library root models, [root callbacks](API_AUDIT.md#dev51-cold-start), VFS listeners and project lifecycle. Exact Go environment and Go CLI determine workspace/build list. Scope global action/extension adapters to Go. |
| Execution | `RunConfiguration`, `ConfigurationFactory`, `RunManager`, `ProgramRunner`, native console/process handlers, SM runner test event adapter. Native configuration producers share the published Run selection. `SMTestLocator` uses current source anchors. Reruns retain exact package and subtest identities. |
| golangci-lint | [L1](API_AUDIT.md#golangci-lint-l1) uses a local application Configurable, GoToolchain, bounded CLI processes, project-owned tool window content and OpenFileDescriptor. [L2](API_AUDIT.md#golangci-lint-l2) adds project module selection, editor markup and an optional Problems provider. [L3](API_AUDIT.md#golangci-lint-l3) observes completed saves, awaits native save actions and applies confirmed changes with WriteCommandAction. |
| Opt | [O1](API_AUDIT.md#opt-o1), [O2](API_AUDIT.md#opt-o2) and [O3](API_AUDIT.md#opt-o3) use GoInvocation, go list, go build, compiler logopt v0, -m=2 diagnostics and the -S listing. A disposable Go Optimizations tab owns the result and navigation. |
| Go Trace | [T3](API_AUDIT.md#go-trace-t3) adds GoTraceStore, Run → Go Trace History and four Go Profiles views of whole recordings. [T2](API_AUDIT.md#go-trace-t2) adds indexed lanes and checked frame navigation. [T1](API_AUDIT.md#go-trace-t1) uses GoTraceExecutor, GoProfileRunner, GoNativeExecution, the selected SDK and the Go Trace tool window. |
| Go profiling | [P1 execution](API_AUDIT.md#go-profiling-p1), [P2 views](API_AUDIT.md#go-profiling-p2) and [P3 management](API_AUDIT.md#go-profiling-p3). GoProfileExecutor, GoProfileRunner, Go Test and opt-in Go Build, Go Profiles tool window, binary import, history, comparison and source navigation. |
| Coverage | [SDK audit](API_AUDIT.md#dev45--coverage-c4--2026-12-22). GoCoverageRunner launches the configuration. GoCoverageEngine supplies restored and new suites, editor and CoverageViewExtension. CoverageDataManager manages the workspace registry, selection and policies. GoCoverageStore persists each result under the IDE system directory. Go CLI supplies instrumentation, textfmt and HTML. gopls supplies symbols. |
| Gutter | `GutterIconRenderer.getPopupMenuActions` delegates the menu to the platform. Workspace state stores fingerprinted results separately from SM history. |
| Module diagram | `FileEditorProvider` opens an ephemeral read-only `LightVirtualFile`. Go supplies requirements and roots. JGraphX 4.2.2 (BSD) renders them. The plugin bundles [the license](../plugins/go/src/main/resources/META-INF/licenses/jgraphx.txt). |
| gopls settings | [G1](API_AUDIT.md#gopls-g1) reads local `api-json`. [G2](API_AUDIT.md#gopls-g2) provides analyzer overrides and session-level observations. [G3](API_AUDIT.md#gopls-g3) shares one catalog between the two tables. Typed dialogs edit Configurable drafts. FileChooser and FileSaverDescriptor select local JSON files. |
| Settings / UI | Native Configurable, SettingsEditorFragment, platform choosers, toolbar/actions, Swing/JB widgets. GoForm and project/run drafts preserve real native events, Apply/Cancel and bounded focus reveal. Historical probe keys have no migration contract. |
| Environment / debug | Go CLI and optional installed Delve. `AsyncProgramRunner`, `XDebuggerManager.newSessionBuilder`, `XDebugProcess`, `XLineBreakpointType`, `XBreakpointType`, `XBreakpointProperties`, `XBreakpointHandler`, stack, value, `XValueModifier` and evaluator APIs. Snapshot sessions use XDebugProcess command and breakpoint gates. XCompositeNode paging and an XDebugSessionListener scoped to DialogWrapper serve memory and disassembly. XDebuggerEvaluator supplies hover ranges and XValue supplies inline positions. ProcessHandler exposes a stable local console input stream. DAP over loopback uses platform Gson. Headless attach requires an existing forwarded port. Remote projects remain deferred. |
| Acceptance | Native platform test framework and separate companion, friend-path access to existing internal services; no production test endpoint. Existing AWT/Swing observation and input evidence are test-side only. |

## Pinned compatibility boundaries

The dev.47 build reports two visible `INVISIBLE_REFERENCE` warnings in `GoLifecycleCoordinator`. The W1–W2 changes remove the wizard suppression and the deprecated task copy. The older upper bounds in `tools/ci/check_build.py` remain in place while W4 is deferred. See the [API audit](API_AUDIT.md#w1w2--wizard-and-import--2026-12-23) for the remaining internal SDK dependencies.

References for actual implementation investigation:

- [IntelliJ Platform SDK](https://plugins.jetbrains.com/docs/intellij/welcome.html), [LSP](https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html), [Run Configurations](https://plugins.jetbrains.com/docs/intellij/run-configurations-tutorial.html).
- [gopls](https://go.dev/gopls/) and [settings](https://go.dev/gopls/settings).
- [IntelliJ community sources](https://github.com/JetBrains/intellij-community), [OpenIDE source](https://gitflic.ru/project/openide/openide), and local SDK inventory via `tools/audit-sdk.py`.

Update this map and API audit when a platform contract changes. Record target compile/runtime evidence separately; no speculative API claims or duplicate implementation to fill gaps.
