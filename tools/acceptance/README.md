# Go Tools automated acceptance

The Delve candidate reuses the [same-revision collector](r29-final-6-ci.sh) and existing validation scripts. See [current status](../../docs/STATUS.md), [commands](../../docs/SMOKE_TEST.md) and [historical R28-G lessons](../../docs/history/ACCEPTANCE-through-R28.md).

## Architecture and evidence

- Build/host checks remain automatic, Native and graphical acceptance manual (`dev` default branch). Native `goNativeChecks` requires the exact SDK/framework; no substitute SDK. GUI `goAcceptanceChecks` builds a separate companion plugin with friend paths to Go Tools. The companion is not included in production. No GoLand install/license or production control endpoint. Do not add product test hooks solely for assertions when native observable state is sufficient.
- Linux Xvfb/Openbox, isolated config/system/home/project/plugins/logs, CI-installed pinned Go/gopls and Delve 1.27.2 for integration, real native IDE actions, physical UI input, recorded theme/graphics scale, bounded deadlines, unique run IDs, process cleanup. Explicit owner authorization for exact-build disposable EULA handling; no SDK or user profile modification.
- `cases.json` is the executable registry. Current registry includes 69 Integration + 38 UI + 8 Native, 115 unique cases. Six profiles × 107 = 642 GUI executions, plus 8 Native = 650. I64–I69 distinguish a single benchmark invocation, a named seed, a saved input, Unicode with EOF, Run to Cursor and Stop with child and staging cleanup. See [Delve evidence](../../docs/SMOKE_TEST.md#delve-acceptance). I63 requires a read-only RIP matching the selected disassembly row, the disassembly screenshot, read-only memory bytes for the synthetic string `Go D3`, assignment through XValueModifier, the observed result 61 and the additional function stop on line 9. I61/I62 require debugger screenshots and a matching native stop, step, evaluation and exit trace. U25 checks Debug eligibility including exact Fuzz seed replay and rejection of broad fuzz patterns and directory Debug. I44/I50 retain physical Run clicks and require the matching Debug menu item. `r28_plan.json` and `r28_coverage.py` map original 92 requirements; `docs/R28_ACCEPTANCE_PLAN.md` is hash-pinned and must remain unchanged. Current source-level coverage is 89 PARTIAL, 3 COMPLETE_DESIGN, 0 NOT_COVERED, not original acceptance.
- `run_ide.py` collects isolated raw observations; `report.py` validates case results; `matrix.py` reconciles profiles; `native_ci.py` validates native results; `final_r28.py` reconciles all three same-SHA workflows. Missing/duplicate/stale/failed/skipped/inconsistent cases, invalid screenshot/trace/geometry evidence and infrastructure errors block PASS. Full matrix only; partial never passes the final gate.
- Runtime-only narrow platform fixture exceptions must stay documented (exact call/message/build); no generic logging suppression or timeout increases to hide defects. Keep the existing R28-G lessons, pointer hit/physical event evidence, focus/reveal and cold-start contracts. Do not weaken assertions when UI is redesigned; update the native target and meaningful contract instead.

## Running

See [SMOKE_TEST](../../docs/SMOKE_TEST.md) for `gh workflow run`, download and final validation. `profile=partial` allows selected suite, scale and theme combinations; `profile=matrix` runs all 6. The existing runner remains the source of truth for actual arguments and case registry. Local Python validator tests:

```sh
python3 -B -m unittest discover -s tools/acceptance -p 'test_*.py' -v
```

Passing Python tests does not establish exact SDK compilation or actual GUI behavior. On a failure inspect the raw report/log before rerunning; preserve screenshots and trace evidence. For an infrastructure retry prefer the same failed-job run. New product changes need focused regression tests only, and one final full matrix on the candidate. The owner need not manually repeat automated cases.
