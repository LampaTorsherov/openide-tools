# Smoke tests

All checks pending unless STATUS says otherwise. Test only against delivered artifacts; no user-side build required. Report PASS/FAIL and the visible message or screenshot; maintainer diagnoses failures. Never include credentials or production source/logs.

## P1 — installation

- [ ] Clean OpenIDE 2026.3 open-source profile: install each ZIP separately from disk, restart and find its native test action.
- [ ] Both installed together, no Pro dependency, no startup failures, works offline; remove either plugin and check independence.

## P2 — Go vertical slice

- [ ] Fixture module opens; configured local gopls and go-codelens launch offline. Completion, diagnostics, definition, usages and interface navigation work, without duplicate indicators.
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
2. Open `examples/p2-go` as a trusted local project. Ensure a working Go SDK and gopls already exist locally (no plugin build required). In Tools → Go Tools: Configure gopls enter the absolute executable path, then restart OpenIDE. Empty disables on restart. P2a inherits the toolchain environment except `GOTOOLCHAIN=local`, preventing toolchain auto-switching. Fixture has no external dependencies. No plugin-managed download.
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
