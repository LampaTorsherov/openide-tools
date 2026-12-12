# dev.36.2 — E / Research Probe 1

Base: `bb27acfee70a6ca0b2e1622a7634b3cd93fca76d`, dev.36.1.1. Target OpenIDE IC-263.7307.200.5, Java 25. This branch is disposable, not a product update. Do not merge it into dev. No SDK/tool downloads initiated by probe; no changes to product resolver/semantic strategy.

## 0. Install and launch (Windows CMD)

Extract `go-tools-dev36.2-probe.1-patch.zip` into `%USERPROFILE%\Downloads\go-tools-dev36.2-probe.1` (create the directory if needed). In the clean repository:

```bat
git status --short
git rev-parse --short HEAD
git switch -c research/dev36.2-probe.1 bb27acf
git apply --check "%USERPROFILE%\Downloads\go-tools-dev36.2-probe.1\go-tools-dev36.2-probe.1.patch" && ^
git apply "%USERPROFILE%\Downloads\go-tools-dev36.2-probe.1\go-tools-dev36.2-probe.1.patch" && ^
git add -A && ^
git commit -m "Go Tools dev.36.2 research probe.1" && ^
git push -u origin research/dev36.2-probe.1
```

Install CI artifact `go-tools` through IDE. Stop if CI fails; send build log. Do not change the existing production/acceptance directories. Remove the probe after experiments; reinstall dev.36.1.1. Normal application SDK settings may need restoring after deliberate E06/E07 edits.

Always exit **all** IDE instances before changing process environment. Otherwise launcher may reuse old JVM. Use a new CMD (do not use global `setx` or `go env -w`):

```bat
set "PROBE=%USERPROFILE%\Downloads\go-tools-dev36.2-probe.1"
set "GO_TOOLS_PROBE_ROOT=%PROBE%"
set "IDE=C:\Program Files\OpenIDE\OpenIDE\bin\openide64.exe"
cd /d "%PROBE%\go-probe-fixture"
call env.cmd
set "GOTELEMETRY=off"
go version
```

Use installed Go 1.27.5 and installed gopls v0.25.0 (if different, report versions). Fixture proxy is local file-only. These shell settings are for experiments, not production network defaults. Trace is opt-in and limited to projects under root whose first directory is `go-probe-*`, `dbg`, or `go-dev36-acceptance`. No trace for unrelated projects. No arbitrary source/env/URI dump. Native IDE/gopls logs outside probe can include other data: use only the disposable fixture, review before sharing.

Two added actions can be found with Find Action (Ctrl+Shift+A on usual Windows keymap): `Research Probe: Capture Editor and Context`, `Research Probe: Native API Experiments`. They should be visible in enabled fixtures only.

Save evidence **after each batch, before opening another IDE instance or log rotation**. Example:

```bat
findstr /C:"GO-PROBE" "%LOCALAPPDATA%\OpenIDE\OpenIDE2026.3\log\idea.log" > "%PROBE%\E01-probe.log"
```

Change output name for each experiment. If actual log path differs, use Help → Show Log in Explorer. Preserve relevant native lifecycle lines or fixture-only idea.log when needed. Report actual observed results, including failure, not expected outcomes. Sequence IDs are per JVM; timestamp and monotonic time are useful for correlation. `configObserved` counts observed configuration writes, not full semantic revision. `publishedGeneration` is publication ticket; `descriptor` and `attempt` are not OS PIDs. Path aliases are per process and native lexical identity, not proof of same physical file.

## 1. E01 + E07 (first batch; start here)

```bat
start "" "%IDE%" "%PROBE%\go-probe-dbg"
```

Trust the disposable project if prompted, configure Go SDK 1.27.5 if needed. Open main.go. After LSP initializes, place caret inside `Limit` in `fmt.Println(Limit, Message)`, run Capture. Repeat at `Message`. Exit all IDE instances with main.go open and relaunch same command. Watch actual font/style change and run Capture once after stable, once after using native LSP Restart if possible; report whether flicker occurred. Change editor scheme to another installed scheme and capture, then restore original. If testing semantic tokens on/off through existing settings, restore original state. Capture on selected `.go` and `go.mod` for file-type evidence. Save E01/E07 logs separately if convenient; note manual captures in report. No need to catch every visual transition by hand: passive markup listener logs additions/removals/changes within cap. It observes known keyed ranges, not all rendering layers; manual capture supplements it.

## 2. E02 — independent modules

Close IDE, then:

```bat
cd /d "%PROBE%\go-probe-fixture"
call env.cmd
set "GOTELEMETRY=off"
go -C project\a mod vendor
go -C project\b mod vendor
start "" "%IDE%" "%CD%\project"
```

The clean fixture has no go.work. Open both main.go files; Ctrl+B on dep.Version should reach distinct vendor directories. Capture at each constant. Exit/reopen with tabs restored; save E02a log. Repeat with all Go tabs closed (save E02b). Then open main.go and capture again. Report actual start count, if visible; logs will establish reason. The fixture has a and b with different dep versions, shared local replacement, outside module, local file proxy. Original acceptance fixture is not modified.

## 3. E05 — no-change and airgap vendor recovery

Use independent modules before E03. Trigger Refresh Go External Libraries twice, wait for each operation to finish, capture. Save log. Exit IDE, set GOPROXY=off and empty cache, open project:

```bat
set "GOPROXY=off"
set "GOMODCACHE=%CD%\empty-cache-%RANDOM%"
mkdir "%GOMODCACHE%"
start "" "%IDE%" "%CD%\project"
```

Confirm both module vendors work. Rename `project\a\vendor` to `.vendor-disabled` (use Explorer or CMD) while IDE is open. Wait for observed completion, check A error and B unaffected; restore name and check semantic recovery without manual Refresh/Restart. Capture at A constant; save E05 log. If a folder already exists, do not overwrite or delete it; use a different backup name. Exit IDE and `call env.cmd` to restore fixture proxy/cache before continuing.

## 4. E03 — active workspace with external member

From fixture root with no go.work (if already exists, inspect rather than re-init):

```bat
call env.cmd
go -C project work init ./a ./b ../outside
copy /y workspace-main.txt project\a\main.go
go -C project work vendor
go -C project env GOWORK
go -C outside env GOWORK
start "" "%IDE%" "%CD%\project"
```

All commands must succeed except outside GOWORK may be empty (record actual value, not force it). Ctrl+B from `outside.Value` in A main.go to outside.go. Capture in A and outside. Close all internal Go editor tabs, leaving only outside.go. Try native LSP Restart if available; capture and note whether LSP returns, whether hover/definition work. If the restart control is unavailable, record that instead. Save E03 log and relevant native gopls view lines (`root_dir`, `query=`, `packages=`) or fixture-only idea.log. Do not introduce global GOWORK. The point is to observe routing, not to fix it during the experiment.

## 5. E04 — separate gopls replay (no IDE required)

Exit IDE; same fixture with active go.work and alternate A main.go. `call env.cmd`; use installed gopls path, adjust if not at default below:

```bat
go run "%PROBE%\gopls-replay.go" -fixture "%CD%" -gopls "%USERPROFILE%\go\bin\gopls.exe" > "%PROBE%\E04-replay.log" 2>&1
```

Three independent `gopls serve` sessions test member folders with project cwd, member folders with neutral cwd, and one workspace folder with project cwd. Explicit JSON-RPC requests on synthetic sources only. A 60-second deadline per session is a failure bound, not polling. No installation or changes to IDE. Records view roots, package-load data when emitted, hover/symbol result and external definition match. Missing log events, timeout or protocol errors are inconclusive; successful hover alone does not disprove a bad view. The isolated Windows drive-relative path observation at caller cwd is supporting evidence, not proof of gopls behavior. Send replay log. Do not run on a work repository.

## 6. E06 — toolchain transitions

Use disposable dbg. Select installed 1.26.12 only if already present. With GOTOOLCHAIN=local in launch CMD, temporarily edit go.mod to `go 1.27.5`, capture after error; lower to a compatible version (e.g. original 1.23.0), capture after recovery. Restore configured SDK and go.mod. Optional auto effective toolchain transition only when already cached locally and known to be available: do not download another SDK for this probe. If absent, report skipped. Save E06 log. Existing accepted D02 screenshot remains evidence for version mismatch, not for new lifecycle hypothesis.

## 7. E08 — native experiments

Use dbg fixture; open project tree and expand a node. Find Action → `Research Probe: Native API Experiments`.

- In dummy Configurable blank the text and Apply: validation should reject. Enter `applied`, Apply; enter another value, Cancel. This is in-memory only, not product configuration. Run again and Cancel without Apply. Report buttons, focus and actual behavior.
- Remaining experiments run after closing dummy dialog: detached SDK copy (never registered), native root model disposal without commit, argv parsing, isolated clone/serialization of disposable RunConfiguration (dummy local storage removed in finally), native env component, one fragmented editor control, Path/URI roundtrip, ProjectView.refresh, dummy notification and popup. Observe whether expanded nodes remain. Popup: type `b`, select `b/main.go`, Enter; click Expire dummy notification if displayed. Report if any step aborts. This does not test native SDK Apply, actual future commit coordinator, actual icon-provider priority, macro expansion, or hidden-pane refresh comprehensively.
- In native Run Configurations create Go Build named exactly `Research Probe`, target `.`, program arguments `wait`, ordinary run mode. Add Before launch task `Research Probe: record before-run callback` if offered; it performs no Go command. Run and Stop while program waits. Record actual behavior and remove scratch configuration afterwards. This only tests current process lifecycle and inert native task, not future multi-phase build/execute cancellation.
- If convenient, use existing disposable mixed project under `go-probe-*` for action/keymap observation only; do not modify real Java SDKs. Send E08 log and screenshot if dialog/popup behavior differs.

## 8. E09 — current wizard

Use native New Project → Go, create fresh project named `go-probe-wizard` under `%PROBE%`, use local Go and sample. Do not overwrite any existing files. Capture after opening main.go. Repeat native wizard cancellation with another fresh name, report whether any files were created. Save E09 log. Probe traces existing wizard/builder/startup sequence; it does not implement the three new W15 project types or future configuration-ready barrier.

## Research limits and exit gate

P01–P06 passive plus explicit caret capture; P07 isolated API tests; E04 external replay. No new product feature, no fake resolver events, no polling. Trace cap 12,000 events/JVM, per-markup-model cap 350 events and per-process path alias cap 1024. If capped or probe throws, report actual logs, not pass. Diagnostic overhead may alter startup timing; use event ordering, not speed benchmarks.

The stage is not complete until actual CI and runtime results have been analyzed. Local checks cover patch replay, pure sync checks and Go helper build/vet only. OpenIDE Java 25 API compilation, Windows runtime, actual gopls replay, final painted font, broad SDK isolation/commit, macro expansion, multi-phase cancellation and full cross-platform runtime remain unverified. Only probe what is necessary for design; residual implementation-specific checks belong to W acceptance, not falsely marked passed here.
