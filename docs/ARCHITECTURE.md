# Architecture

Exact target OpenIDE 263.7307.200.5, Kotlin/JVM 25, Gradle monorepo. Plugin IDs `io.github.lampatorsherov.openide.tools.go` and `.remote`; independent install and versions. Engineering probe candidates: Go 0.1.0-dev.5, Remote 0.1.0-dev.2. P2a dev.4 formatting and semantic acceptance confirmed by user. No exact SDK compile of new candidate yet.

## Go Tools

- Native IntelliJ UI, project/SDK and language integration; one native LSP client for gopls, sole language semantic source. Delve DAP and Go toolchain supply debug/build/test/profile information. No go-codelens-ls, additional type checker, custom semantic index or custom analysis. Code Vision/gutter must reuse references/implementation from that session; lazy, cancellation and revision-aware. LSP4IJ is not an editor dependency; DAP frontend reuse remains an independent option.
- Project Model & Lifecycle: recognize project early, specialize pure Go, preserve mixed/JVM projects. SDK and module setup before unnecessary JVM work where supported; no global plugin disable. Actual isolation requires proof of platform hooks. Generic no-JDK metadata fixture is diagnostic only.
- Toolchain and config: discover installed tools in target environment with manual override, no auto-install, explicit commands only. Project environment inherited/overridden explicitly, no imposed network restrictions; disable internet-dependent background features or expose opt-in, no silent network activity by our plugin. Go settings, Editor settings and native actions share config state.
- Execution: native Run Manager, Test Runner, XDebugger, console and coverage. Path/URI/process context is environment aware, not tied to local Windows. No monolithic abstraction until remote gate establishes API. Existing dev.4 LSP remains local-only, starts in trusted projects using explicit local executable.

Engineering probe: application-scoped temporary Settings page passes a limited gopls configuration at initialization/through workspace configuration, still needs restart; manual gopls path remains. Existing formatter override retained; forced GOTOOLCHAIN override removed. On-demand LSP query against existing client; manual native popup proves relation UI path. LocalToolProbe executes only its own generated fixtures and a small diagnostic DAP sequence on loopback; not the final execution or debug frontend. Native Run Probe runs only `go version`. No new routine indexing/background tasks. Actual Code Vision provider, test tree and XDebugger integration still pending; CI produces exact API audit.

## Remote Tools

Investigate EEL descriptor/provider and NIO/VFS native project integration first, use available agent only if independently usable/licensed. SSH and WSL different connection strategies; prefer native split mode if fully available. Current probe inspects existing local or WSL project environment on explicit user action; no new SSH provider/agent deployment implementation. Actual SSH root, file updates, execution, terminal/Git and reconnect must be separately demonstrated. No mirror fallback without user decision.

## Delivery

CI uses exact vendor SDK and sidecar checksum; pin independently observed digest when possible. Compile/package both plugins, audit SDK before build and upload signatures and registrations even if later compile fails. Native runtime smoke, protocol proof, static signatures and source checks separate. No claim beyond evidence. No merge or release publication without user approval.
