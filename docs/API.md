# API contract and references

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
