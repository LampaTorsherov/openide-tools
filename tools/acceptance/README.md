# Go Tools automated acceptance

Current scope: R28 graphical matrix passed at `52bc406`; see [STATUS](../../docs/STATUS.md) for evidence boundaries. R29 uses the existing runner for regression, not another acceptance-development project. [Current commands](../../docs/SMOKE_TEST.md); [historical implementation and R28-G lessons](../../docs/history/ACCEPTANCE-through-R28.md).

## Architecture and evidence

- Build/host checks remain automatic, Native and graphical acceptance manual (`dev` default branch). Native `goNativeChecks` requires the exact SDK/framework; no substitute SDK. GUI `goAcceptanceChecks` builds a separate companion plugin with friend paths to Go Tools. The companion is not included in production. No GoLand install/license or production control endpoint. Do not add product test hooks solely for assertions when native observable state is sufficient.
- Linux Xvfb/Openbox, isolated config/system/home/project/plugins/logs, CI-installed pinned Go/gopls, real native IDE actions, physical UI input, recorded theme/graphics scale, bounded deadlines, unique run IDs, process cleanup. Explicit owner authorization for exact-build disposable EULA handling; no SDK or user profile modification.
- `cases.json` is the executable registry. R28 baseline: 60 Integration + 38 UI + 7 Native, 105 unique cases. Full GUI matrix: 6 × 98 = 588, plus 7 Native = 595. `r28_plan.json` and `r28_coverage.py` map original 92 requirements; `docs/R28_ACCEPTANCE_PLAN.md` is hash-pinned and must remain unchanged. Current source-level coverage is 89 PARTIAL, 3 COMPLETE_DESIGN, 0 NOT_COVERED, not original acceptance.
- `run_ide.py` collects isolated raw observations; `report.py` validates case results; `matrix.py` reconciles profiles; `native_ci.py` validates native results; `final_r28.py` reconciles all three same-SHA workflows. Missing/duplicate/stale/failed/skipped/inconsistent cases, invalid screenshot/trace/geometry evidence and infrastructure errors block PASS. Full matrix only; partial never passes the final gate.
- Runtime-only narrow platform fixture exceptions must stay documented (exact call/message/build); no generic logging suppression or timeout increases to hide defects. Keep the existing R28-G lessons, pointer hit/physical event evidence, focus/reveal and cold-start contracts. Do not weaken assertions when UI is redesigned; update the native target and meaningful contract instead.

## Running

See [SMOKE_TEST](../../docs/SMOKE_TEST.md) for `gh workflow run`, download and final validation. `profile=partial` allows selected suite, scale and theme combinations; `profile=matrix` runs all 6. The existing runner remains the source of truth for actual arguments and case registry. Local Python validator tests:

```sh
python3 -B -m unittest discover -s tools/acceptance -p 'test_*.py' -v
```

Passing Python tests does not establish exact SDK compilation or actual GUI behavior. On a failure inspect the raw report/log before rerunning; preserve screenshots and trace evidence. For an infrastructure retry prefer the same failed-job run. New product changes need focused regression tests only, and one final full matrix at the end of R29. The owner need not manually repeat automated cases.
