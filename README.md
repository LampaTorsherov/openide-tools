# OpenIDE Tools

Two independently installable plugins for open-source OpenIDE: Go Tools and Remote Tools. Go Tools targets a GoLand-like native editor, project and execution experience using gopls, the Go toolchain and Delve. Remote Tools targets real Linux projects through SSH and, subsequently, WSL.

**Status: Go Tools 0.2.0-dev.35 is the editor/navigation consistency candidate. User confirms that dev.34 was built and tested with the null-to-empty inlay adapter working; dev.33 automatic import removal and its current Undo behavior are accepted. Dev.35 renames the plugin to Go Tools (ID `io.github.lampatorsherov.go.tools`), invalidates stale relation snapshots, guards asynchronous navigation and adds opt-in diagnostic range comparison. Exact SDK CI and runtime acceptance for dev.35 are pending. Full minor release acceptance is not established.** Target: OpenIDE 2026.3, IC-263.7307.200.5, Windows amd64; Linux amd64 remote. Offline-friendly behavior is mandatory; user toolchain network configuration is preserved.

Read [requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [API audit](docs/API_AUDIT.md), [status](docs/STATUS.md) and [acceptance](docs/SMOKE_TEST.md). Development instructions: [AGENTS.md](AGENTS.md).

The maintainer provides CI-built ZIPs and verified patches. The user installs and checks behavior; no Gradle or plugin-development toolchain required for normal use. After a successful GitHub Actions build, download the `go-tools` / `remote-tools` artifacts, extract the inner plugin ZIP, and install it from disk. See smoke tests.

For the P2a local gopls probe, see [smoke tests](docs/SMOKE_TEST.md#p2a--local-gopls) and the [fixture](examples/p2-go/README.md).

## Go Tools 0.2.0-dev.35 — consistency and identity

Uninstall the old Go plugin before installing the new CI-built ZIP: the plugin ID changed, so the IDE treats them as different plugins. Do not install both. No migration or backward compatibility is required in this development phase. Internal SDK/module type, settings keys, Kotlin package and action IDs are intentionally unchanged; Remote Tools is unchanged. For diagnostic offset evidence and regression scenarios see [SMOKE_TEST](docs/SMOKE_TEST.md#go-tools-020-dev35--consistency-and-identity).

## Go 0.2.0-dev.1 — first feature candidate

The Go plugin now has a dedicated local Go SDK/module/opener, root Go settings (manual or detected tools, hints, gopls JSON), same-session relation markers and viewport-limited usage Code Vision, editor fixes, Go Build/Test/Tool configurations and a go test JSON adapter for the native test runner. Fresh module/workspace roots are the first project-model acceptance target; existing `.idea` projects are not silently migrated. Native debugger, complete project/SDK migration, profiling/coverage UI and remaining GoLand parity are still open. No automatic installation, enforced network isolation or mixed JVM model. Remote Tools is unchanged and not part of this acceptance.

See [product acceptance](docs/SMOKE_TEST.md#go-020-dev1-feature-candidate), [status](docs/STATUS.md) and [approved requirements](docs/REQUIREMENTS.md). CI remains the build authority; do not install the source archive as a plugin.

## Go 0.2.0-dev.15 — libraries and manifests

GOROOT sources are SDK roots. Use **Tools > Refresh Go External Libraries** to resolve downloaded dependencies using the configured Go toolchain; this explicit command may contact the configured proxy. Native Project View file nesting pairs `go.mod`/`go.sum` and `go.work`/`go.work.sum`. Configure colors under Editor > Color Scheme > Go and Go Modules and Workspaces. User feedback confirms the general dependency workflow and visible manifest highlighting; Ctrl-hover and diagnostic ranges remain open. See the [parity audit](docs/STATUS.md#go-020-dev15-acceptance-and-goland-20263-parity-audit) and targeted acceptance in SMOKE_TEST. Delve and GUI debugger changes are excluded.


## Go 0.2.0-dev.16 — project synchronization and SDK selection

Settings > Go > Project Go settings: choose a project-specific Go executable (empty inherits the application default) and explicitly enable **Automatically refresh Go External Libraries**. Automatic queries may use the configured proxy, VCS or toolchain downloads; disabled by default in the current dev.16 code. The revised approved policy permits normal Go toolchain network activity and requires default-on synchronization in a subsequent code patch, without a separate cache-only mode. Opening a trusted dedicated local project, saved/external manifest changes and settings changes trigger coalesced refresh when enabled. The explicit Tools refresh remains available. Settings > Go > Go Modules enables server-provided module maintenance Code Lenses; executing them requires a click, automatic vulnerability analysis remains off. Current dev.16 also exposes an explicit govulncheck lens by default; do not invoke it against a public database. The revised policy requires disabling vulnerability actions by default and allowing only explicitly configured corporate-database integration, with no public fallback. These default changes are pending implementation. Actual display and execution require CI/runtime acceptance. See STATUS for partial G01/G03/G07 and open parity items.


## Go 0.2.0-dev.17 — acceptance fixes

Default-on automatic dependency synchronization in trusted dedicated Go projects follows the configured Go environment; the machine-local off switch and manual Refresh remain. Tidy, Upgrade and Vendor are explicit actions; both vulnerability Code Lenses and automatic vulnerability analysis default off. No corporate vulnerability integration is implemented. Use native executable pickers and Ctrl+/ in go.mod/go.work. The Language Services widget shows a compact gopls version, not its Go build-info JSON. A Go-only Ctrl-hover display fallback confirms definitions through the existing gopls session before drawing the IDE hyperlink style; the platform still owns click navigation. Declaration-to-usages, custom keymaps, diagnostic range fixes and automatic import optimization remain open. See STATUS and SMOKE_TEST for limitations and acceptance.


## Go 0.2.0-dev.18 — declaration navigation

Ctrl-hover retains its server-confirmed underline and adds a brief, non-focusable definition popup from gopls hover content. The existing GotoDeclaration action is extended for Go source declarations: Ctrl+B or Ctrl+Click searches usages if gopls confirms that the symbol definition is at the current identifier; normal references fall back to platform navigation. Zero results show a hint, one navigates directly, multiple use the existing native chooser. No new shortcuts or semantic engine. Exact SDK compile and runtime acceptance are pending; full Show Usages tool integration, diagnostics range and automatic imports remain open.


## Go 0.2.0-dev.19 — navigation edge cases and dependency action refresh

For declarations without a self-definition response, Go navigation can use the exact function/method identifier selection returned by gopls document symbols. Built-in universe usages are not supported by gopls: the SDK `builtin.go` documentation file no longer shows misleading zero usage counts. Compact hover uses a native padded label and the active navigation mouse keymap; full documentation and native Show Usages parity remain open. Explicit module maintenance commands now schedule the existing library synchronizer on successful response, in addition to normal VFS events; clean open go.mod/go.sum documents affected by a go.mod action are saved before the query. Existing automatic refresh and Go network policy are unchanged. Native Optimize Imports uses gopls for Go source when supported, including platform save/commit triggers if enabled. On-the-fly imports and diagnostic range fixes remain open. See STATUS and SMOKE_TEST for verification limits.


## Go 0.2.0-dev.22 — template registration hotfix

Register all three bundled internal Go templates in plugin.xml; native file creation behavior is unchanged. CI and runtime acceptance pending.

## Go 0.2.0-dev.21 — cross-file navigation and New actions

- Validate all returned usage/implementation targets before publishing counts; shared safe navigation for direct jumps, Code Vision, and gutter; bounded retry of incomplete server snapshots. Handle structural VFS events and one coalesced trailing reconciliation after edits. Retain the single gopls session.
- Native **New → Go File** (Empty file / Simple application) and **New → Go Test File** with package hint and `_test.go` suffix. No implicit Go commands or downloads.
- Candidate pending CI and in-IDE acceptance; no changes to Run/Test/Build, debugger or Remote Tools.

## Go 0.2.0-dev.20 — editor parity

Settings > Go > Imports (section) offers opt-in **Optimize unused imports on the fly**. After editing valid surrounding code, compiler-confirmed unused imports can be removed via the versioned gopls Delete import quick fix, without saving or running full organize imports. Explicit optimization and Actions on Save remain independent. Code Vision now invalidates across relevant project file edits and continues through bounded batches beyond the previous 32-declaration ceiling. Stale navigation results are rejected. Diagnostic range and full native Show Usages parity remain open. See STATUS and SMOKE_TEST for limitations; exact SDK CI and runtime acceptance are pending.

## Go 0.2.0-dev.23 — SDK startup hotfix

The SDK is reconciled independently of module graph resolution. A valid effective GOROOT can be attached even when module listing fails, and a dedicated Go project without go.mod/go.work has an empty dependency graph instead of a failed module query. Native SDK source roots are validated as actual VFS files; startup uses the existing SDK generation guards and a one-time event-driven recovery if the dedicated module model appears late. Automatic queries remain conditional on project trust and the existing auto-refresh switch. No conversion of generic/JVM projects. See STATUS and SMOKE_TEST for acceptance and diagnostic limits.

## Go 0.2.0-dev.24 — Import recovery and native project creation

File > New > Project > Go uses the existing module builder with a Go executable, module path (defaults to project name), and optional sample application. The wizard validates an installed SDK, initializes a manifest for a new root, and assigns the project SDK. Generic New Module is hidden in dedicated Go projects when the Java plugin is installed; other project types retain their normal actions. Automatic import removal remains opt-in and versioned, with bounded retries across transient failures. A targeted native inlay refresh is requested after deleting a range containing inline hints. Exact IDE build and runtime acceptance pending.
