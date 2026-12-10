# OpenIDE Tools

Two independently installable plugins for open-source OpenIDE: Go Tools and Remote Tools. Go Tools targets a GoLand-like native editor, project and execution experience using gopls, the Go toolchain and Delve. Remote Tools targets real Linux projects through SSH and, subsequently, WSL.

**Status: Go 0.2.0-dev.14 is the user-accepted baseline; 0.2.0-dev.15 is a library/editor source candidate, pending exact-build CI and runtime acceptance.** Target: OpenIDE 2026.3, IC-263.7307.200.5, Windows amd64; Linux amd64 remote. Offline-friendly behavior is mandatory; user toolchain network configuration is preserved.

Read [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [API audit](docs/API_AUDIT.md), [status](docs/STATUS.md) and [acceptance](docs/SMOKE_TEST.md). Development instructions: [AGENTS.md](AGENTS.md).

The maintainer provides CI-built ZIPs and verified patches. The user installs and checks behavior; no Gradle or plugin-development toolchain required for normal use. After a successful GitHub Actions build, download the `go-tools` / `remote-tools` artifacts, extract the inner plugin ZIP, and install it from disk. See smoke tests.

For the P2a local gopls probe, see [smoke tests](docs/SMOKE_TEST.md#p2a--local-gopls) and the [fixture](examples/p2-go/README.md).

## Go 0.2.0-dev.1 — first feature candidate

The Go plugin now has a dedicated local Go SDK/module/opener, root Go settings (manual or detected tools, hints, gopls JSON), same-session relation markers and viewport-limited usage Code Vision, editor fixes, Go Build/Test/Tool configurations and a go test JSON adapter for the native test runner. Fresh module/workspace roots are the first project-model acceptance target; existing `.idea` projects are not silently migrated. Native debugger, complete project/SDK migration, profiling/coverage UI and remaining GoLand parity are still open. No automatic installation, enforced network isolation or mixed JVM model. Remote Tools is unchanged and not part of this acceptance.

See [product acceptance](docs/SMOKE_TEST.md#go-020-dev1-feature-candidate), [status](docs/STATUS.md) and [approved requirements](docs/REQUIREMENTS.md). CI remains the build authority; do not install the source archive as a plugin.

## Go 0.2.0-dev.15 — libraries and manifests

GOROOT sources are SDK roots. Use **Tools > Refresh Go External Libraries** to resolve downloaded dependencies using the configured Go toolchain; this explicit command may contact the configured proxy. Native Project View file nesting pairs `go.mod`/`go.sum` and `go.work`/`go.work.sum`. Configure colors under Editor > Color Scheme > Go and Go Modules and Workspaces. Reader Mode, library highlighting and Ctrl-hover/navigation must pass the targeted runtime checks before release. Delve and GUI debugger changes are excluded.
