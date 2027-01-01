# Agent instructions — OpenIDE Tools

Read `docs/HANDOFF.md`, `docs/PLAN.md`, `docs/STATUS.md`, `docs/R29_CORRECTION_PLAN.md`, `docs/REQUIREMENTS.md`, `docs/ARCHITECTURE.md`, `docs/API.md` and the relevant `docs/API_AUDIT.md` entries before editing. Use `docs/SMOKE_TEST.md` and `tools/acceptance/README.md` for current acceptance, and the R28-G lessons in the runner guide when changing CI. The R29 plan records completed corrective work on `2755517`. Historical logs are evidence, not current instructions. Requirements override historical design proposals. Keep documentation and CHANGELOG current with code; do not create redundant process documents.

## Native platform behavior

For every Go Tools integration, respect JetBrains behavior as observed and allow a future platform fix. Do not patch around a native quirk or force either outcome. Document the evidence and the exact permitted variants. Verify that the requested native path ran, preserve user edits and keep plugin failures, skipped actions and unrelated changes detectable.

## Native Undo and Redo

Accept both JetBrains outcomes for formatting throughout Go Tools, including lint fixes after Actions on Save. Formatting may disappear or survive Undo/Redo. Check the user edit independently. Never change command grouping, replay formatting, or fail acceptance solely to enforce either formatting outcome. Keep unrelated source changes detectable.

## Constraints

- Target the exact open-source OpenIDE build IC-263.7307.200.5 / a827d8b3eb8f5, Java 25. Kotlin, Gradle Kotlin DSL, pinned toolchain, two independent plugin ZIPs in one repository. Do not claim another build works until verified. No closed GoLand/Pro dependency or license bypass. Verify dependency licenses before distribution.
- SSH on Windows amd64 to Linux amd64 first; WSL is a separate subsequent environment, never an SSH prerequisite. Offline-capable operation, no telemetry, mandatory plugin-managed internet downloads, root, insecure host-key bypass or credential logging. Never publish actual infrastructure details or secrets.
- Use native IntelliJ editor, project, navigation, Run/Test/Debug, terminal and VCS contracts; no input simulation or duplicate task manager. Prefer Eel and NIO where supported; isolate unstable platform dependencies. No EDT I/O or unsafe implicit execution on project opening. Respect project trust and lifecycle/cancellation.
- gopls is the sole semantic authority; do not use go-codelens-ls or independent semantic analysis. Use its existing session for Code Vision/gutter. Delve DAP for debug. Respect user environment; no imposed network sandbox or forced Go environment values. Bounded automatic tool discovery with manual override; missing tools may only be installed on explicit user action. Normal Go toolchain/gopls network operations under the configured environment are allowed, including automatic module and toolchain resolution/download. Event-driven dependency synchronization is default-on in trusted projects with an off switch; no separate cache-only mode. No independent public service requests, public vulnerability database integration, telemetry, polling, clipboard monitoring or duplicate indexing. Vulnerability actions/scans default off; any supported corporate-database integration requires explicit configuration and opt-in, no public fallback. Tidy/upgrades/vendor changes require user action. No invented API or substitute that is presented as full IDE functionality. A local mirror is not an accepted remote implementation.
- The user is not responsible for code, build or bug fixes. Provide packaged artifacts and short runtime acceptance instructions. No manual compilation requested for routine testing. Preserve failed CI logs and distinguish source audit, compile, unit tests, packaging and real IDE acceptance.

- Go-only project model; CGO/C/C++ at the Go toolchain boundary, no mixed Go/JVM model. Remote work deferred until Go feature release. Do not require more standalone user engineering probes; feature acceptance and CI remain mandatory.

- No speculative timed retries, duplicate refresh timers, synthetic server file events or blanket invalidation to mask editor defects. Coalesce real events with one debounce; preserve cancellation, bounded RPC deadlines and finite work batches. Prefer a verified root-cause correction; document and independently remove temporary workarounds. An unaccepted narrow compatibility adapter must not be reported as a fixed upstream defect.

- Full graphical acceptance: Linux Dark/Light × 100/150/200%; no duplicated OS UI matrices. Retain independent Linux/Windows host lanes. Build/host on push/PR; Native and GUI manual only, partial or full matrix. Default branch `dev`. During B1–B9 use existing targeted regression checks and reserve the full matrix for B10; no separate acceptance-framework development cycle.

- **No backward compatibility until the owner explicitly says «да, учитывай бэк компат».** Do not retain obsolete keys, IDs, formats, internal APIs, alias or migration scaffolding solely for legacy compatibility. This does not relax the exact SDK, supported environments, safety, or accepted functional behavior.

- W3 and W4 in GoLifecycleCoordinator.kt are accepted API constraints for the OpenIDE target and the additional IntelliJ IDEA OSS 263 target. Keep the two existing warning checks. They do not block release. Review new warnings independently.

## Workflow

1. Read current repository revision and evidence; reproduce failures with exact build and minimal fixture. Investigate upstream source before adding an API dependency.
2. Implement a focused change on an experimental branch, with regression tests. Run formatter, compilation, tests, packaging and checks where available; use CI for real target SDK builds.
3. Update STATUS, API/AUDIT as relevant, SMOKE_TEST and CHANGELOG. Do not fabricate verification. Report blockers plainly.
4. Deliver binary ZIPs for runtime acceptance and complete sources or a binary-safe git patch. Check `git apply --check` against the actual baseline and replay before delivery. No patch against invented source. Use a plain `Скачать PATCH` download label; Termux apply commands in one `&&` chain, downloads at `~/home/Download`.
5. User decides product UX and release/merge. Never publish or merge main without explicit approval. Do not preserve legacy state or APIs for backward compatibility unless explicitly reinstated as above. No unrelated refactors.

Reference process: https://github.com/LampaTorsherov/lathe-tools/blob/main/AGENTS.md . Adapt the workflow, not the Lathe implementation.

- Do not register automatic filesystem-volume or arbitrary ancestor watch roots, scan a volume root recursively with Go, or turn an external manifest parent into an LSP workspace folder. External potential manifest/recovery paths use bounded event-driven exact-path probes; no polling or additional watcher.
