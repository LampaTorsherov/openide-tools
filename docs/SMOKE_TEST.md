# Smoke tests

All checks pending unless STATUS says otherwise. Test only against delivered artifacts; no user-side build required. Report PASS/FAIL and the visible message or screenshot; maintainer diagnoses failures. Never include credentials or production source/logs.

## P1 — installation

- [ ] Clean OpenIDE 2026.3 open-source profile: install each ZIP separately from disk, restart and find its native test action.
- [ ] Both installed together, no Pro dependency, no startup failures, works offline; remove either plugin and check independence.

## P2 — Go vertical slice

- [ ] Fixture module opens; configured local gopls launches without a second language server. Completion, diagnostics, definition, usages and interface navigation work, without duplicate indicators.
- [ ] Change a file without saving; verify actual supported lens and semantic refresh; click count/navigation results; multi-module fixture isolation.

## P3 — Remote feasibility

- [ ] SSH Windows -> Linux without WSL, correct host-key handling, offline bootstrap. Open real remote root, no full local checkout; native Project View and editor.
- [ ] Edit/save and confirm remote content; detect externally modified file; run target Linux command with safe argv and correct cwd; record reconnect/latency limitations.
- [ ] Stop if remote root/native integration is absent; terminal-only is not PASS. WSL equivalent follows SSH feasibility.

## Subsequent acceptance

Go: toolchain settings and offline behavior, build/run (failure and whitespace/Unicode argv), native tests/subtests/rerun, real debug breakpoints/variables/steps, persistence, stop/restart and no leaked processes. Remote: FS CRUD/conflicts/permissions/symlinks, terminal resize/cwd, Git status/diff/commit, multi-host/local isolation and reconnect without data loss. Combined: all Go analysis/build/test/debug tools execute on target; correct source path mapping. Track UI responsiveness and no EDT blocking. Exact fixtures and step-by-step instructions will be added with each real probe.

## P1 probe actions (after green CI only)

Install each inner plugin ZIP from Settings → Plugins → Install Plugin from Disk; restart. Tools → Go Tools: Platform Probe and Tools → Remote Tools: Platform Probe. Expected: target build and readable class-visibility report. Go public API should link; IJent optional visibility is evidence, not an acceptance requirement. Return screenshots of both reports. Uninstall either and repeat the other. No gopls or SSH operation is expected in P1.

## P2a — local gopls

1. After green CI install the inner Go Tools dev.3 ZIP, replacing dev.1 (or dev.2 if installed); Remote Tools unchanged. Restart.
2. Open `examples/p2-go` as a trusted local project. Ensure a working Go SDK and gopls already exist locally (no plugin build required). In Tools → Go Tools: Configure gopls enter the absolute executable path, then restart OpenIDE. Empty disables on restart. Historical P2a builds forced `GOTOOLCHAIN=local`; dev.5 removes this override in accordance with the approved policy. Fixture has no external dependencies. No plugin-managed download.
3. Open `main.go`. Check the Language Services widget (gopls status) and the fixture README checks. Report completion, diagnostics and declaration navigation first; usages/implementation/hover/formatting separately.
4. Check an unsaved edit and undo. Reopen IDE, verify persistence. If startup fails, send the widget/error message or relevant redacted LSP log; do not fix or compile locally.
5. For isolation, repeat in a safe-mode project; the plugin should not launch gopls. Empty the setting and restart to disable.

No CodeLens supplement, SDK selection UI, remote support, Run/Test/Debug or full Go PSI claimed in P2a.

## P2a-fix2 — formatting (dev.4)

Install the new Go ZIP after green CI; existing gopls configuration should persist. Open a trusted local project with active gopls. Insert this valid but malformed function in an existing Go file (leave it unsaved):

```go
func formatProbe( )int{
       x:=1+2
  return x
}
```

With no selection, invoke Code → Reformat Code (Ctrl+Alt+L; whole file, not changed lines). Expect:

```go
func formatProbe() int {
	x := 1 + 2
	return x
}
```

Check actual indentation and spacing, then undo (if imports also changed, multiple undo steps may be needed). Reformat again and check completion/diagnostics/declaration navigation still work. Import optimization must remain available. No extra formatter installation. Report screenshot and whether the text changed; if not, maintainer will provide focused diagnostics.

## Engineering Probe (dev.5 Go / dev.2 Remote) — current test

No second language server. Install both updated inner ZIPs from green CI. Obtain `sdk-api-audit` artifact even if compilation fails and send it to maintainer; no local builds. `engineering-go-fixture.zip` contains two disposable projects, auto and generic. No external dependencies.

1. Settings → Go Tools Probe: enable gofumpt and Parameter and variable type hints, optionally Semantic tokens. Leave Go/Delve path fields blank if installed normally. Apply, restart. Existing gopls path from dev.4 remains; use existing Configure gopls action only if not configured. Open fresh `auto` directory as trusted project. Note if startup searches/indexes JDKs, without needing screenshots.
2. Open `probe.go`, wait until gopls running, then Tools → Go Tools: Engineering Probe. This produces `openide-go-engineering-*.txt` in temp; attach it. No production files or arbitrary project commands executed. Tool probe may take time for first Go build/cache; progress cancellable. Delve missing is SKIP, no install required. If the action is cancelled, rerun for a complete report.
3. Native UI checks: Ctrl+Alt+L in `probe.go`, `ProbeSpacing` should lose leading/trailing empty lines with gofumpt; Ctrl+Z as appropriate. Are parameter/type hints visible? On `ProbeGreeter`, Tools → Go Tools: Relations Probe; select one implementation, verify correct jump. Native gutter if any, note what appears. Run → Edit Configurations → Add → Go Probe → Run; expect go version in standard Run console. This is native run smoke, not native test/debug acceptance.
4. Open fresh `generic` as a separate project, compare visible JDK search/indexing with auto; same Go Engineering Probe report if feasible (one report per root distinguishes model). The provided generic model template is experimental; unknown module or Java activity still occurring is valid evidence, not something user should repair.
5. Tools → Remote Tools: Engineering Probe in local project; confirm read-only version command; send `openide-remote-engineering-*.txt`. Optional repeat on already available WSL project only; no WSL install or SSH target needed. Local EEL success does not prove remote SSH. EEL timeout is cooperative; no guarantee that blocking platform NIO can be interrupted.

Return the reports, `sdk-api-audit` and brief observations: JDK auto/generic, gofumpt, hints, relation navigation, native Run. No need to test every approved product feature manually at this stage. All new code requires exact compilation and real IDE acceptance. Reports may contain platform class names, capability metadata and tool versions; inspect before sending. No full idea.log or source checkout needed.

## dev.6 targeted editor follow-up

No need to rerun the full engineering suite merely for these source changes. In Go Tools Probe verify gofumpt, hints and semantic tokens are selected, Apply and restart (explicit false values are preserved on upgrade). On a disposable valid Go file, reintroduce blank lines at the start/end of ProbeSpacing, Reformat Code, check blank lines removed and normal formatting still works. Check parameter and variable type inlays, with IDE-wide inlay hints enabled. If missing, saved vs session settings in report distinguish stale settings from an enabled session; server configuration acceptance and UI need separate evidence. Numeric italic styling is not diagnosed by this test. Remote deferred. CI build and runtime pending.

## Engineering gate closed; feature-release regression acceptance

No further standalone engineering-probe run requested. For the actual feature candidate, verify a fresh Go-only project with no JavaSDK/JAVA_MODULE; observe startup JDK discovery/indexing separately, reopen project, and verify unrelated Java project unaffected. Test intentional compiler error in Problems and editor (red error highlight despite unnecessary tag), real warning/hint remains at its actual severity; test numeric literal styling in default light/dark scheme; Enter indentation in nested blocks and raw strings, Undo and gofumpt. Preserve all eight successful dev.6 manual checks. Verify exact reference locations including current-file counts before claiming Code Vision. Production Run/Test/XDebugger need real application/test/stop/breakpoint UI checks, not just engineering-probe protocol results. Additional full approved feature acceptance is required before release. Remote is deferred.
