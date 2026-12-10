# Architecture

Exact target OpenIDE 263.7307.200.5, Kotlin/JVM 25, Gradle monorepo. Plugin IDs `io.github.lampatorsherov.openide.tools.go` and `.remote`; independent install and versions. Accepted engineering baseline: Go 0.1.0-dev.6 (scoped runtime evidence), Remote 0.1.0-dev.2 (not installed for engineering acceptance). P2a dev.4 formatting and semantic acceptance confirmed by user.

## Go Tools

- Native IntelliJ UI, project/SDK and language integration; one native LSP client for gopls, sole language semantic source. Delve DAP and Go toolchain supply debug/build/test/profile information. No go-codelens-ls, additional type checker, custom semantic index or custom analysis. Code Vision/gutter must reuse references/implementation from that session; lazy, cancellation and revision-aware. LSP4IJ is not an editor dependency; DAP frontend reuse remains an independent option.
- Project Model & Lifecycle: recognize Go project early, use a dedicated Go-only project/module/SDK model; do not support mixed Go/JVM models, do not interfere with unrelated JVM projects. SDK and module setup before unnecessary JVM work where supported; no global plugin disable. Actual isolation requires proof of platform hooks. Generic no-JDK metadata fixture is diagnostic only.
- Toolchain and config: discover installed tools in target environment with manual override, no auto-install, explicit commands only. Project environment inherited/overridden explicitly, no imposed network restrictions; disable internet-dependent background features or expose opt-in, no silent network activity by our plugin. Go settings, Editor settings and native actions share config state.
- Execution: native Run Manager, Test Runner, XDebugger, console and coverage. Path/URI/process context is environment aware, not tied to local Windows. No monolithic abstraction until remote gate establishes API. Existing dev.4 LSP remains local-only, starts in trusted projects using explicit local executable.

Engineering probe: application-scoped temporary Settings page passes a limited gopls configuration at initialization/through workspace configuration, still needs restart; manual gopls path remains. Existing formatter override retained; forced GOTOOLCHAIN override removed. On-demand LSP query against existing client; manual native popup proves relation UI path. LocalToolProbe executes only its own generated fixtures and a small diagnostic DAP sequence on loopback; not the final execution or debug frontend. Native Run Probe runs only `go version`. No new routine indexing/background tasks. Actual Code Vision provider, test tree and XDebugger integration still pending; The engineering CI produced an exact API audit; routine CI no longer runs it.

## Remote Tools

Investigate EEL descriptor/provider and NIO/VFS native project integration first, use available agent only if independently usable/licensed. SSH and WSL different connection strategies; prefer native split mode if fully available. Current probe inspects existing local or WSL project environment on explicit user action; no new SSH provider/agent deployment implementation. Actual SSH root, file updates, execution, terminal/Git and reconnect must be separately demonstrated. No mirror fallback without user decision.

## Delivery

CI uses exact vendor SDK and sidecar checksum; pin independently observed digest when possible. Compile/package both plugins. The retained `tools/audit-sdk.py` is available for targeted, manual SDK investigations only; routine CI does not run it or upload its output. Native runtime smoke, protocol proof, static signatures and source checks separate. No claim beyond evidence. No merge or release publication without user approval.

## Final engineering gate (dev.6)

Go-first feature development, Remote deferred. The working native gopls settings, full-document formatting, inlays and semantic highlighting are retained. Native inheritance-marker and semantic-token color customization signatures are in the exact SDK audit; actual automatic Code Vision and markers remain implementation work. Native Run Probe and Delve DAP prove separate layers, not a production runner/test tree/debugger. Dedicated project opening must initialize its model before Java-specific setup; existing Java-backed project conversion requires explicit consent and must preserve user files. Do not promise complete elimination of global JVM work without fresh startup evidence. No further standalone user probe rounds required; verify implementation through feature acceptance and CI.


## Go 0.2.0-dev.1 implementation slice

The first product candidate introduces the local Go-only model, settings/tool discovery, LSP editor adapters and native execution/test adapter. Existing LSP integration is retained; no new semantic engine, index, polling or second server. Fresh project model owns module/SDK roots without Java SDK; global platform Java jobs are not intercepted. Existing project migration and remote environment abstraction are deferred. User-specified environment and Go commands are preserved. UI and execution are separate from discovery; explicit Detect checks versions off the UI thread. Code Vision work is capped and uses the platform's pass rather than a scheduler. `GoIndent` is deliberately conservative; it does not attempt full parsing/formatting and declines inside raw strings/block comments, large prefixes and multi-caret use. Test events use tool output, not source inference. Native debugger and profiling/coverage UI remain separate pending implementation.

Dev.6 UX correction: preserve native LSP and Go project opener; root settings and compact forms share existing state. Supplemental relation gutter reuses the bounded Code Vision documentSymbol/implementation pass and publishes editor-local markup on EDT, without a new server/index. Native forward interface marker retained. Go Build action uses a transient native run configuration (build-only), without modifying saved configurations. Go test event adapter uses active parent identities from Go JSON names, not separate source analysis.

## dev.10 correction: editor and execution lifecycle

Separate native usage and implementation Code Vision providers consume cached editor-scoped results. Event-driven pooled computation uses one worker per editor and a global concurrency bound, shares the relation results with gutter, and never waits on the EDT or in a native highlighting read action. No per-keystroke literal markup. Candidate editor-local color scheme normalization runs at editor creation; semantic built-ins are classified by gopls tokens. Run configuration options match LocatableConfigurationBase. Preserve the platform's LSP initialization capabilities.
