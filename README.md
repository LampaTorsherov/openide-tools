# OpenIDE Tools

Two independently installable plugins for open-source OpenIDE: Go Tools and Remote Tools. Go Tools targets a GoLand-like native editor, project and execution experience using gopls, go-codelens and Delve. Remote Tools targets real Linux projects through SSH and, subsequently, WSL.

**Status: P1 installation/class-visibility probes passed; P2a native gopls integration works on the user’s real project except formatting; dev.4 targets that defect (CI/runtime pending).** Target: OpenIDE 2026.3, IC-263.7307.200.5, Windows amd64; Linux amd64 remote. Offline runtime is mandatory.

Read [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [API audit](docs/API_AUDIT.md), [status](docs/STATUS.md) and [acceptance](docs/SMOKE_TEST.md). Development instructions: [AGENTS.md](AGENTS.md).

The maintainer provides CI-built ZIPs and verified patches. The user installs and checks behavior; no Gradle or plugin-development toolchain required for normal use. After a successful GitHub Actions build, download the `go-tools` / `remote-tools` artifacts, extract the inner plugin ZIP, and install it from disk. See smoke tests.

For the P2a local gopls probe, see [smoke tests](docs/SMOKE_TEST.md#p2a--local-gopls) and the [fixture](examples/p2-go/README.md).
