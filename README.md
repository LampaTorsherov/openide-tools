# OpenIDE Tools

Two independently installable plugins for open-source OpenIDE: Go Tools and Remote Tools. Go Tools targets a GoLand-like native editor, project and execution experience using gopls, the Go toolchain and Delve. Remote Tools targets real Linux projects through SSH and, subsequently, WSL.

**Status: P1 and P2a (including dev.4 formatting) accepted on the user’s real project; engineering probe candidates await CI and runtime acceptance.** Target: OpenIDE 2026.3, IC-263.7307.200.5, Windows amd64; Linux amd64 remote. Offline-friendly behavior is mandatory; user toolchain network configuration is preserved.

Read [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [API audit](docs/API_AUDIT.md), [status](docs/STATUS.md) and [acceptance](docs/SMOKE_TEST.md). Development instructions: [AGENTS.md](AGENTS.md).

The maintainer provides CI-built ZIPs and verified patches. The user installs and checks behavior; no Gradle or plugin-development toolchain required for normal use. After a successful GitHub Actions build, download the `go-tools` / `remote-tools` artifacts, extract the inner plugin ZIP, and install it from disk. See smoke tests.

For the P2a local gopls probe, see [smoke tests](docs/SMOKE_TEST.md#p2a--local-gopls) and the [fixture](examples/p2-go/README.md).

## Current engineering probe

Go dev.4 native gopls and formatting accepted by user; the dev.5 / Remote dev.2 candidate adds on-demand diagnostics and native UI/protocol probes. See [current smoke test](docs/SMOKE_TEST.md#engineering-probe-dev5-go--dev2-remote--current-test), [approved requirements](docs/REQUIREMENTS.md) and [status](docs/STATUS.md). GoLand-like scope uses gopls alone for language semantics, Go SDK and Delve. No go-codelens-ls, forced network isolation or automatic tool installs. SSH provider not yet implemented.
