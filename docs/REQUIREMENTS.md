# Requirements

Target: open-source OpenIDE 2026.3 IC-263.7307.200.5, source revision a827d8b3eb8f5, Java 25; Windows amd64 client, Linux amd64 SSH target. WSL is a second remote environment. Two independently installable plugins. Native JetBrains-like UX; no required commercial plugin, fork, online runtime or WSL dependency for SSH. See [source handoff](HANDOFF.md) for the original detailed scope; this file includes subsequent decisions and takes precedence.

## Go Tools

- `.go`, go.mod, go.sum, go.work; module/workspace and SDK resolution, multi-module/main, tests, vendor, build tags, cgo and dependency source navigation.
- gopls: semantic analysis, diagnostics, completion, imports, formatting, documentation, hints, definitions, references, implementations, symbols, structure, rename and code actions; native UI and safe WorkspaceEdit/undo, including dirty buffers.
- go-codelens: usages and interface/implementation relations, navigation on click, no duplicate/conflicting gopls features; revision-aware cancellation and caching. Test pointer/value method sets, generics, aliases, promoted methods, workspaces and dirty buffers. No independent type checker.
- Project-specific Go SDK, gopls, lens server and dlv resolution with explicit overrides; honor Go environment and offline policies. No automatic latest queries/downloads or TLS bypass.
- Native RunConfiguration, gutter, build/run/test/benchmark, before-launch build and typed argv/env/cwd. Stop/restart, process lifecycle, error hyperlinks, `go test -json` native test tree and targeted rerun. Do not run stale binaries after failed builds.
- Delve DAP with native debug UX: launch/attach, breakpoints, variables, stack, threads/goroutines where supported, step/evaluate/stop, test debugging. Coverage/profiling/fuzz follow core acceptance.
- Local Go works without Remote Tools. Remote Go uses tools, paths and execution on target environment, not local copies or a global debug file.

## Remote Tools

- SSH first, WSL separately; native open/recent projects, saved connection metadata, target folder chooser. No local full checkout requirement; remote source is authoritative. Not just SFTP, terminal, deployment or remote run.
- System OpenSSH/config, key/agent/password where supported, ports and ProxyJump after core. Strict host-key verification; no plaintext credentials, secrets in logs or external ports by default.
- Native Project View, FS CRUD, moves, rename, external changes, search, undo, symlinks, Unicode, case sensitivity, permissions, dirty-buffer conflicts and atomic/revision-safe writes.
- Remote process, terminal/PTy, Git, port forwarding where required by LSP/DAP, correct argv/env/cwd, cancellation, reconnect, isolation of multiple projects/hosts, no silent replay or lost dirty buffers.
- User-consented agent install if needed, unprivileged, pinned/checksummed offline delivery, version handshake, no mandatory network or elevated permissions. Prefer existing platform machinery to a custom agent.
- Works without Go Tools. WSL support does not depend on Pro Remote Targets. SSH must work on Windows machines without WSL.

## Acceptance boundary

User performs installation and real-IDE behavior checks. Maintainer owns builds, fixes, CI and regression tests. Native remote integration feasibility is a gate: if split mode and Eel/NIO-backed projects cannot be realized without inaccessible APIs, stop and document alternatives; do not silently downgrade to a mirror. See SMOKE_TEST.
