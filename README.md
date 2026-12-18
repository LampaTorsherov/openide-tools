# OpenIDE Tools

Go Tools adds Go project support, editing, builds and tests to open-source OpenIDE. Remote Tools is a separate experimental plugin. Go Tools works independently.

**Development build** `0.2.0-dev.36.2.4` targets OpenIDE 2026.3 `IC-263.7307.200.5` and Java 25. [R29.Final.6.1](docs/STATUS.md) passed 595/595 checks on `2755517`. R29 is closed. Release approval is separate.

## Install

1. Download the `go-tools` artifact from a successful Build for your revision. Extract the plugin ZIP from the artifact.
2. In the pinned IDE, choose **Settings → Plugins → Install Plugin from Disk** and select that inner ZIP. Restart when prompted.
3. Install Go and gopls locally. Check the detected executables in **Settings → Go** or set their paths there. Optional Delve discovery does not provide a graphical debugger.

## Work with Go

- Open a Go project and inspect its SDK, modules, workspace, dependencies and build environment in **Go Project Structure**. Automatic dependency synchronization follows changes in trusted projects and can be disabled. Go uses its configured proxy, checksum, VCS and toolchain policies.
- Use the existing gopls session for completion, diagnostics, references, documentation, parameter hints and formatting. Go hint categories are in Go settings. Code Vision and Actions on Save use the platform settings.
- Use the gutter beside a runnable main, test or benchmark. The Run menu creates or reuses a matching configuration. The test tree supports declaration navigation, selected subtests and failed-test reruns. Test settings include a function chooser for observed packages, patterns, count and timeout.
- Open the **Go Modules** context menu on an applicable manifest for explicit maintenance or dependency version changes. Review the selected context before modifying dependencies.
- For `go.mod`, choose **Diagrams → Show Diagram** (default Ctrl+Alt+Shift+U). For `go.work`, choose **Diagrams → Show Workspace Diagram**. Search, zoom, fit, show direct requirements or refresh the diagram. Nodes retain distinct versions. Double-click navigation requires a current matching observation. In workspace mode a member diagram can show the active workspace.

The current scope excludes GUI debugging, coverage, profiling, Go Trace, golangci-lint integration and remote development. See [requirements](docs/REQUIREMENTS.md) and [architecture](docs/ARCHITECTURE.md).

## Development

- [Build and acceptance](docs/SMOKE_TEST.md) and [runner](tools/acceptance/README.md)
- [Status](docs/STATUS.md), [R29 checklist](docs/R29_CORRECTION_PLAN.md) and [handoff](docs/HANDOFF.md)
- [API contracts](docs/API.md), [audit](docs/API_AUDIT.md), [changelog](CHANGELOG.md) and [history](docs/history/README.md)
- [Repository rules](AGENTS.md)

Build and host checks run on push and PR. Native and GUI workflows are manual. Release and merge require owner approval.
