# Current smoke and acceptance procedure

## Dark 100% regression after 4339eeb

Run the partial all suite on Dark 1.0. D5 requires 107/107 and 8/8 Native on the same revision. Check the I50 ambiguous trace for exit 1, no program marker and `no unique Go module context` in the console. Inspect the I61/I62 breakpoint and step images for the actual debug source. Require U02 to show current modules and toolchains without a manual refresh.

Target OpenIDE IC-263.7307.200.5 / Java 25. The current baseline and evidence are in [STATUS](STATUS.md); the R29 changes and acceptance criteria are in [R29](R29_CORRECTION_PLAN.md). Old per-candidate recipes are historical: [history](history/README.md).

## CI lanes

| Workflow | Trigger | Evidence |
|---|---|---|
| `build.yml` | push, PR, manual | Product/plugin ZIPs, compiler/verification reports, independent Linux/Windows host checks |
| `native-tests.yml` | manual | `go-native-report`: native fixture JUnit and Gradle logs |
| `integration-tests.yml` | manual | `go-integration-report-<suite>-scale-<scale>-<theme>` with case results, traces, geometry, screenshots, logs and JUnit; `go-matrix-report` for full matrix |
| `native-desktop-acceptance.yml` | manual, experimental | Windows desktop observations; not required for Linux matrix or a substitute for it |

`dev` is the current default branch. The owner has authorized the exact CI OpenIDE agreement via `GO_ACCEPTANCE_AGREEMENT_BUILD=263.7307.200.5`; review and obtain explicit authorization again before changing build. No actual user profile is modified. See [runner](../tools/acceptance/README.md).

## Targeted runs

```sh
gh workflow run integration-tests.yml --ref dev -f profile=partial -f suite=all -f scale=2.0 -f theme=both
```

`suite=all|integration|ui`, `scale=1.0|1.5|2.0|all`, `theme=dark|light|both`. Partial selects the Cartesian product; defaults are all/dark/1.0. UI-only Light 200% is `-f suite=ui -f scale=2.0 -f theme=light`. There is no single-case workflow selection. A partial run never certifies the final matrix, even with six profiles.

## Delve acceptance

Build/host installs Delve 1.27.2 only on the CI hosts. Require the real main and test DAP checks on Linux and Windows, including actual variables, assignment from 41 to 60, a step to 61 and normal exit. The Native suite checks runner eligibility, breakpoint registration, XML property round trips, default filters and the data breakpoint and disassembly actions. GUI integration uses the same pinned adapter. A denied debugger launch fails the check. Preserve the runner and IDE logs.

For a focused run use `profile=partial`, `suite=all`, Dark 100%. Check the Debug items in I44/I50, the eligibility and unchanged configuration in U25, and both I61/I62. Each of the latter must stop on line 5 with x=41, step to line 6 with x=42, expose at least one execution stack, resume and write 42 with exit 0. I62 includes a failing unselected test. Inspect `execution-traces/I6*-delve.json` and the breakpoint, step and completed screenshots.

D2 adds I63. Require a conditional stop on line 5, modification through the Locals child modifier, a step to line 6 with x=61, a function stop in main.finish on line 9, a marker containing 61 and exit 0. Check the function screenshot and trace. The previous scenarios still require 42.

D3 extends I63 on Linux amd64. Before assignment require a read-only RIP and a read-only Memory row for the five fixture bytes `47 6f 20 44 33`. The real Run action must open Go Disassembly with a marked instruction at RIP, nonempty machine bytes and instruction text. Check the disassembly screenshot, `pcMatchesRegister`, `memoryHex` and `readOnly`. Missing D3 evidence fails I63. The test records only synthetic bytes and a comparison result.

D4 keeps the same case count. U25 must accept a single Fuzz seed, preserve the configuration, reject a broad fuzz regex and reject directory Debug. The host checks run the selected seed with a real Go test binary. Real Delve main requires console input after Continue to exit successfully. Preserve the existing live test, assignment and exit checks. A noDebug pipe check cannot satisfy the live gate.

### D5 automated checks

The two Build host jobs run the fixture in `tools/go-checks/testdata/live`. Check step into/out and caller and worker stacks, conditional function and instruction breakpoints, a live logpoint, filter toggles for panic and fatal errors, detach from a self-owned process, pause, stop and adapter loss. A local headless multi-client server must preserve a paused target across a disconnect and return the mapped source on both connections. Linux uses a parent adapter for PID attach without changing the system tracing policy. Require watchpoint hits, mute, restore and removal on Linux amd64. On Windows require absence of the capability. The collector rejects host evidence from the other OS.

On Linux, the host suite asks Delve to capture a private core of the disposable target with a clean environment. Require frame and child expansion, watch expressions, three memory pages, disassembly, register visibility and two mapped connections. Clean up after failure as well as success. Never upload the dump.

U03 checks invalid numeric limits and draft reset. I63 now also requires inline pointer placement and hover range selection with a negative string control. Use the following additional evidence in the partial run.

| Case | Required observation |
|---|---|
| I64 | BenchmarkDebug runs once. The unrelated failing test stays excluded. |
| I65 / I66 | The selected seed or saved corpus entry records its exact test name. Unexpected inputs fail. |
| I67 | UTF-8 input sent on start and at the second stop, followed by EOF, matches the file written by the program. |
| I68 | Run to Cursor skips line 6 and stops at line 7 with 44. |
| I69 | Stop while waiting for input. Require the running screenshot, exit 1, child death and removal of the owned directory. |

Each case requires two native evaluations, source positions, stack count, program output marker, exit status, screenshots and a run-bound trace. The fixture uses the IDE process input stream. It does not exercise physical console typing. The local headless test does not exercise external port forwarding.

### Disposable core fixture

The opt-in `checkGoCore` task uses an existing local dump. It is separate from the mandatory live launch checks. On an isolated Linux amd64 host with Go, Delve, Gradle and qemu-x86_64 installed, run the following from the repository root. The fixture intentionally aborts inside QEMU. Use a private temporary directory with local crash handling. Never upload dumps or run this against user data.

```bash
(
  set -eu
  umask 077
  dir=$(mktemp -d)
  trap 'rm -rf -- "$dir"' EXIT
  go build -buildvcs=false -gcflags='all=-N -l' -o "$dir/app" tools/go-checks/testdata/core.go
  qemu=$(command -v qemu-x86_64)
  (cd "$dir" && ulimit -c 262144 && env -i GOTRACEBACK=crash GOMAXPROCS=2 "$qemu" ./app) || test "$?" -eq 134
  set -- "$dir"/qemu*.core
  test "$#" -eq 1 && test -s "$1" || exit 1
  gradle -p tools/go-checks checkGoCore "-Pdlv=$(command -v dlv)" "-PcoreBinary=$dir/app" "-PcoreFile=$1"
)
```

Require a stop, a valid goroutine, a main.hold frame, register values, instruction bytes at the PC and the expected 17 bytes. The dump stays outside the repository.

### D5 runtime checks

Use this broader checklist for remaining end-to-end validation, including the external tunnel, project closure and trust changes. A host protocol result alone cannot establish GUI behavior.

Use a disposable project.

- Set and reset the debugger controls. Verify invalid numeric limits block Apply. Check Stop on entry with and without Go frames, stack limits, long strings, globals, register visibility and system goroutines. Change settings while paused and verify that the active session keeps its original options.
- In a local main reading two lines, send Unicode before launch and after a stop. Check output, EOF and cancellation with blocked input. Confirm there is no Debug stdin for PID, forwarded or core targets.
- Expand Locals and compare inline values on the paused line with Evaluate and hover for an identifier and a selector. Check strings, comments, shadowing, editing, Set Value, switching frames and resume. Check that hovering over a call does not execute it.
- Debug one Fuzz seed and a saved failure by name. Check that unrelated tests and mutation workers never start. Run must still fuzz. Debug a benchmark separately.
- Test manual and selected PID, an exited process, a reused PID when a start time is available, unavailable port, a forwarded multi-client server, a detached paused target and a reconnect by user action. Verify breakpoints and frame paths with nested rules. Reject shadowed mappings, incomplete pairs and missing local roots.
- Close the project or withdraw trust during build, startup and a pause. Stop during a stalled request, kill the adapter and drop a forwarded connection. Confirm private output cleanup, a single termination, no automatic reconnect and no leaked targets or credentials.

- Open a matching binary and core through the target dialog. Inspect a frame with mapped source. Check that Resume, Step, Run to Cursor, Set Value, data breakpoints and call/dlv evaluation cannot change the snapshot. Stop and reopen. Check same-file, missing, unreadable and incompatible inputs.
- Inspect a long byte slice across a 256-byte boundary and an empty or unavailable value. Try disassembly paging, Current PC and an invalid address. Verify actions disappear without the capability or a suspended frame. Resume or stop while an inspection is queued and check for stale UI.

- Add and remove function and instruction points. Check a false condition, a valid hit and an invalid address. Disable the last breakpoint of each kind and confirm the set clears.
- On Linux amd64 watch writes to an addressable integer. Verify a hit, mute and restore while paused, remove the point, then verify the next write continues. Check rejection of an unsupported target and absence of the action on Windows Delve without data support.
- Run a disposable target with an unrecovered panic and one with a runtime fatal throw. Toggle each filter independently before launch and while paused. Check the exception stop and exit behavior separately.
- Verify a rejected assignment leaves the session usable, a valid nested-field edit updates Variables and Watches, and an obsolete node cannot modify a later suspension.

Other runtime checks in a disposable project:

1. Set a missing run-local Delve path. Confirm Debug reports the failure and Run still executes. Clear the override, set a conditional breakpoint, mute and restore it, expand locals, evaluate a watch and stop during execution. Check that the adapter and private binary disappear.
2. Launch a debug binary with arguments and a separate working directory. Attach to a disposable local Go process and confirm Stop detaches. Check a multi-client headless server through a trusted forwarded port with different source roots. Verify source navigation and the remote process state after disconnect.

## Full candidate checks

[Final.6.1 passed on `2755517`](STATUS.md). The commands below are for a new candidate or an independent review of its evidence. Use the actual extracted directory name. The standalone Final.6.1 collector produced `r29-final-6-1-2755517`, while the repository collector uses the `r29-final-6-` prefix.

Check the U10 remove entry and preview traces for a physical press, release and action. The diff must precede the manifest change. Verify Undo/Redo and the final workspace state. Inspect startup logs for JreHiDpiUtil and I31 for truncated LSP responses during shutdown.

The Linux GUI build retries once after 60 seconds only for Maven Central HTTP 429 resolving the Go plugin compile classpath. Review `gradle-429.log` if present and the final `gradle.log`. No scenario is retried.

From the exact candidate checkout, push the commit to `dev` and run the [collector](../tools/acceptance/r29-final-6-ci.sh) once. It requires Bash, git, authenticated gh and zip. Python 3 enables local reconciliation. Use `DEST` to override the default Termux directory `~/home/Download`.

```bash
bash tools/acceptance/r29-final-6-ci.sh run
```

Build runs on push. The script starts Native and one `integration-tests.yml` run with `profile=matrix`. It waits for the full six-profile job and collects the Build, Native and GUI runs matching the commit. The matrix runs Linux amd64 Dark/Light at 100%, 150% and 200% with at most two GUI jobs in parallel.

- Use `wait` to resume after interruption without dispatching anything.
- Use `download` for completed runs only. Both modes accept an optional commit after the mode. An incomplete archive can be useful for diagnosing failures.
- If the automatic Build is missing, dispatch `gh workflow run build.yml --ref dev` while the branch still points to the candidate.
- To dispatch manually, use `gh workflow run native-tests.yml --ref dev` and `gh workflow run integration-tests.yml --ref dev -f profile=matrix`, then use `wait`.

## Verify evidence

The archive has one `<workflow>/run-<id>/` per selected workflow. Each contains `run.json`, the workflow log when available and named artifact directories. Build includes the installable distribution under `go-tools/`. Preserve failed archives. For an infrastructure retry prefer a rerun of the failed jobs on the same SHA.

If local reconciliation was skipped, extract the ZIP and run the existing validator from the matching checkout. Set REPORTS to the directory containing build, native-tests and integration-tests.

```bash
REPORTS="r29-final-6-$(git rev-parse --short=7 HEAD)"
python3 -B tools/acceptance/final_r28.py --reports "$REPORTS" --revision "$(git rev-parse HEAD)" --output "$REPORTS/r29-final-summary.json"
```

Require `success=true` and `validatedPass=650`. The current registry has 115 unique scenarios. Each profile runs 69 integration and 38 UI cases. Six profiles produce 642 executions, plus 8 Native. The validator checks workflow identity, build logs, raw JUnit, case evidence and matrix totals. A skipped gate or mixed SHA cannot pass.

## Visual review

For each profile open `integration-tests/run-<id>/go-integration-report-all-scale-<scale>-<theme>/screenshots/`. Compare controls, focus, clipping, popup placement and selection. Check the matching `execution-traces/`, `geometry/` and `logs/idea.log` in the same artifact.

| Area | Screenshot names or patterns |
|---|---|
| Debug | `I63-delve-assignment-{breakpoint,disassembly,step,function,completed}.png`, `I61-delve-main-{breakpoint,step,completed}.png`, `I62-delve-test-{breakpoint,step,completed}.png`, `U25-run-capability-boundary-test-options.png` |
| Main Run | `I50-native-run-context-selection-main-gutter.png`, `I50-native-run-context-selection-main-popup.png` |
| Tests | `I44-native-test-result-tree-test-{neutral,pass,fail}-gutter.png`, `I44-native-test-result-tree-test-neutral-popup.png`, `I44-native-test-result-tree-{pass,fail}-tree.png` |
| Benchmark | `I44-native-test-result-tree-benchmark-{gutter,popup}.png` |
| Graph | `I39-workspace-mvs-replacement-{GoModGraph,GoWorkGraph}-{diagram,direct,fit,zoom-out,before-search,search}.png` |
| Forms | `U02-project-structure-registered-*`, `U03-global-settings-*`, `U04-run-build-native-*`, `U05-run-test-native-expanded-main-top.png`, `U08-populated-project-*`, `U15-*`, `U36-*` |

Check I04 bootstrap and modal cleanup, I44 declaration discovery and I58 write access. Verify that Find Next restores 1.0x and selects the dependency at v1.0.0 for the module and v1.2.0 for the workspace fixture. Compare with the [R29 results](R29_CORRECTION_PLAN.md) before recording the outcome. Install only the production Go Tools ZIP in a disposable profile for any additional smoke check.
