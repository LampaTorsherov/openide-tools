# API contract and references

No target-build API contract has been confirmed yet. The following are research candidates, not existing integrations. See API_AUDIT.md for links and evidence.

| Area | Candidate | Required check |
|---|---|---|
| SDK | IntelliJ Platform Gradle Plugin `local(...)` | compile/package both plugins against exact OpenIDE SDK |
| Language | FileType, Language, PSI / bundled Go | detect existing ownership and avoid collisions |
| LSP | LSP4IJ LanguageServerFactory / LSPCommandAction, or native LSP | two servers, capabilities, edits, native navigation |
| DAP | LSP4IJ DAP integration, XDebugger | Delve breakpoints and real debug session |
| Run/Test | ConfigurationType, RunConfiguration, process handler, test framework | native execution, argv and lifecycle |
| Environment | Eel descriptors, EelApi.exec, NIO/EelFiles | target project and path routing, not local fallbacks |
| Remote | Eel provider, IJent, NIO/VFS or split frontend/backend | open and save a remote project, external changes, actual remote execution |

Before coding, inspect signatures, plugin/module IDs, EP declarations, annotations and implementation in the pinned source or actual distribution. Document the specific source reference and test result here. Experimental/internal APIs must be isolated and version-gated if used. Do not depend on inaccessible commercial modules.
