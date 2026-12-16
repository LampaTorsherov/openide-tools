# OpenIDE Tools

Two independently installable plugins for open-source OpenIDE. **Go Tools** provides a native GoLand-like editor, project and execution experience using the platform's LSP client, gopls and the Go toolchain. **Remote Tools** is a separate early-stage SSH/WSL project; real remote development is not implemented yet.

## Current development state

Go Tools `0.2.0-dev.36.2.4`, target OpenIDE 2026.3 `IC-263.7307.200.5`, Java 25. The R28 graphical acceptance matrix passed **6/6 profiles, 588/588 scenarios** at `52bc406`. The owner reported a green Build. The separately downloaded final Native report is not available in the evidence supplied for this checkpoint. This is a development baseline, not a released product or full GoLand parity claim.

The next and final corrective cycle before new features is [R29](docs/R29_CORRECTION_PLAN.md): production cleanup, platform hygiene, native UI/UX consolidation, then remaining execution/editor/module parity gaps. See [current status](docs/STATUS.md) for precise evidence and limitations.

## Installation and use

Use the successful CI `go-tools` artifact for the exact target OpenIDE build; extract the inner plugin ZIP and install via Settings → Plugins → Install Plugin from Disk. The repository/source ZIP is not an installable plugin. Go Tools does not require Remote Tools. The `remote-tools` artifact is independent and experimental.

Install Go and gopls in the target environment, or select their existing executables in Settings → Go. Optional Delve discovery/configuration is available; GUI debugging is not implemented. Missing Delve does not prevent editing/build/test. No automatic plugin-managed installation or independent public service requests. The configured Go toolchain retains its normal network, proxy and environment behavior.

Go Tools supports a dedicated Go project/module/workspace model, SDK and dependency roots, native project creation, go.mod/go.work editing, gopls-backed completion/navigation/diagnostics/formatting, Code Vision, and native Build/Run/Test/Go Tool configurations. Automatic event-driven dependency synchronization in trusted projects follows the configured Go environment; explicit maintenance actions remain user-controlled. See [requirements](docs/REQUIREMENTS.md) and [architecture](docs/ARCHITECTURE.md) for scope and exclusions.

## Development

- [AGENTS.md](AGENTS.md) — binding development rules and patch delivery.
- [R29 corrective plan](docs/R29_CORRECTION_PLAN.md) — current work; R29.1b lifecycle verified, R29.1b.1 UI corrections pending.
- [Status](docs/STATUS.md) and [handoff](docs/HANDOFF.md) — current baseline and next work.
- [Smoke and CI instructions](docs/SMOKE_TEST.md) and [acceptance runner](tools/acceptance/README.md) — manual/partial/full acceptance.
- [API contracts](docs/API.md), [API audit](docs/API_AUDIT.md), [changelog](CHANGELOG.md) and [history](docs/history/README.md) — implementation and evidence history.

Build/host checks run on push/PR. Native and graphical acceptance are manually dispatched on `dev`. No backward-compatibility obligation until the owner explicitly reinstates it. No release or merge without owner approval.
