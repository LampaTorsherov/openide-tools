> Historical snapshot through R29.Final.5.1. See [current status](../STATUS.md) and [current plan](../R29_CORRECTION_PLAN.md).

# Current smoke and acceptance procedure

Target OpenIDE IC-263.7307.200.5 / Java 25. The current baseline and evidence are in [STATUS](../STATUS.md); the R29 changes and acceptance criteria are in [R29](../R29_CORRECTION_PLAN.md). Old per-candidate recipes are historical: [history](README.md).

## CI lanes

| Workflow | Trigger | Evidence |
|---|---|---|
| `build.yml` | push, PR, manual | Product/plugin ZIPs, compiler/verification reports, independent Linux/Windows host checks |
| `native-tests.yml` | manual | `go-native-report`: native fixture JUnit and Gradle logs |
| `integration-tests.yml` | manual | `go-integration-report-<suite>-scale-<scale>-<theme>` with case results, traces, geometry, screenshots, logs and JUnit; `go-matrix-report` for full matrix |
| `native-desktop-acceptance.yml` | manual, experimental | Windows desktop observations; not required for Linux matrix or a substitute for it |

`dev` is the current default branch. The owner has authorized the exact CI OpenIDE agreement via `GO_ACCEPTANCE_AGREEMENT_BUILD=263.7307.200.5`; review and obtain explicit authorization again before changing build. No actual user profile is modified. See [runner](../../tools/acceptance/README.md).

## Targeted runs

```sh
gh workflow run integration-tests.yml --ref dev -f profile=partial -f suite=all -f scale=2.0 -f theme=both
```

`suite=all|integration|ui`, `scale=1.0|1.5|2.0|all`, `theme=dark|light|both`. Partial selects the Cartesian product; defaults are all/dark/1.0. UI-only Light 200% is `-f suite=ui -f scale=2.0 -f theme=light`. There is no single-case workflow selection. A partial run never certifies the final matrix, even with six profiles.

R29.1: Build/host, Native and affected integration after cleanup/lifecycle; UI at 100% and 200% both themes after UI work. R29.2: focused execution/editor/module integration and UI, then one full final matrix. Pick the narrowest existing relevant lane, do not develop additional infrastructure just to filter tests.

## Final acceptance

```sh
gh workflow run native-tests.yml --ref dev &&
gh workflow run integration-tests.yml --ref dev -f profile=matrix
```

Build normally ran on push; if missing, dispatch `gh workflow run build.yml --ref dev`. All three must match the exact same full SHA. Full mode ignores partial inputs: Dark/Light × 100/150/200%, 98 GUI cases per profile at R28 baseline (60 Integration, 38 UI), 588 GUI + seven Native = 595 executions, 105 unique cases. Use actual registry counts after R29 changes. Max two GUI jobs in parallel, fail-fast disabled. Each profile is independently validated; missing/failed/NOT_RUN cases are not PASS. A green matrix is not complete original-plan or release acceptance.

## Download and verify

On completion, from the checkout of the exact candidate (including failed runs):

```bash
(
set -e
REPO=LampaTorsherov/openide-tools
SHA=$(git rev-parse HEAD)
NAME="r29-${SHA:0:7}"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
for WF in build native-tests integration-tests; do
    RUN=$(gh run list -R "$REPO" --workflow "$WF.yml" --commit "$SHA" --limit 1 --json databaseId --jq '.[0].databaseId')
    test -n "$RUN"
    DIR="$WORK/$NAME/$WF/run-$RUN"
    mkdir -p "$DIR"
    gh run view "$RUN" -R "$REPO" --json databaseId,headSha,status,conclusion,jobs,url,event,displayTitle > "$DIR/run.json"
    gh run view "$RUN" -R "$REPO" --log > "$DIR/workflow.log"
    gh run download "$RUN" -R "$REPO" -p '*report*' -D "$DIR" || true
done
python3 -B tools/acceptance/final_r28.py --reports "$WORK/$NAME" --revision "$SHA" || true
cd "$WORK"
zip -qr "$HOME/home/Download/$NAME.zip" "$NAME"
echo "DONE: $HOME/home/Download/$NAME.zip"
)
```

Select the actual full-matrix run if a later partial run exists for the same SHA; the example chooses the latest matching workflow. A partial-only triage needs only that workflow's report and log. The `|| true` is for packaging failure evidence, not accepting failed validation. Offline `final_r28.py` reconciles Build/Native/matrix raw evidence; the CI matrix summary alone does not certify the other lanes. For GUI triage, `matrix.py --reports <integration-run-directory> --revision <full-sha>` validates the six profiles. Prefer same-run failed-job reruns for infrastructure failures; new SHA means new final evidence.

## Product smoke and UI review

Install the CI-built inner Go Tools ZIP into the pinned IDE. There is no migration obligation before the owner explicitly reinstates backward compatibility; use a fresh disposable profile when validating new storage/IDs. Do not install the companion into the user's IDE.

Use screenshots/geometry and real scenarios for normal controls, narrow/wide and DPI/theme differences, Apply/Cancel, keyboard traversal and physical click behavior. A short owner check is useful only for genuinely subjective UI or unsupported automation. Do not ask the owner to repeat the automated suite by hand. Preserve actual assertions and native event delivery when changing layout; don't fix acceptance by programmatic bypass or weakening checks. For current regression targets see the R29 plan and `tools/acceptance/cases.json`.

R29.Final.1 targeted gate: Build/host, Native and partial `suite=all`, `scale=1.0`, `theme=dark`. Inspect existing I44 and I50 success screenshots `I44-test-neutral-gutter`, `I44-test-neutral-popup`, `I44-test-pass-gutter`, `I44-test-fail-gutter`, `I44-benchmark-gutter`, `I44-benchmark-popup`, `I50-main-gutter`, `I50-main-popup` (PNG); actual native process exit/selection and repeated configuration identity in I44 traces. On missing main marker inspect `I50-main-gutter-failure.json` and `I50-main-before-cleanup.png`. No claim of success until generated and inspected. Keep final six-profile visual gate separate.

R29.Final.3: same targeted gate. I44 first executes the existing test through the physical gutter, then creates the external fixture in the initialized session. On missing marker inspect `*-readiness-failure.json` and `*-readiness-failure.png` before cleanup, with `idea.log` (especially gopls metadata). The diagnostic RPCs do not retry the assertion. Startup-time file creation is not certified by this check.

R29.Final.2: same targeted gate as Final.1. On I44/I50 popup failure inspect `*-click-failure.json` and `*-click-failure.png` (actual pressed/released components, hit renderer, target, focus, menu items), as well as previous LSP/graph diagnostics. The physical click is never repeated; actual process and configuration assertions remain mandatory.

R29.Final.4.6: I39 opens real module and active workspace diagram tabs. Inspect `I39-*-GoModGraph-diagram.png`, `I39-*-GoWorkGraph-diagram.png` and `-direct` screenshots; check compact nodes, visible arrows, toolbar controls, Light/Dark and HiDPI. No Run tab is expected for graph actions. For explicit manual comparison use go.mod context menu Diagrams → Show Diagram (Ctrl+Alt+Shift+U), search/zoom/fit/direct toggle/refresh, double-click currently observed module sources. Large graph limit is explicit; no truncated graph.

For Final.4.7 inspect I39 screenshots ending in `GoModGraph-diagram.png` and `GoWorkGraph-diagram.png`, then `-direct.png` and `-fit.png` for both. The small fixture must show every node label, a visible edge and usable hit targets. Inspect U03 `-native-code-vision.png` and `-native-actions-on-save.png` and I37 `-startup-test-gutter.png` on Dark 100% and Light 150%/200%.

R29.Final.4.8 adds I39 zoom and search checks for both go.mod and go.work. In the small fixture, initial, direct and fitted views must show every node with at least ten contrasting interior text rows and at least 90% graph zoom. Check the recorded labelRows and scale for each capture. After Zoom Out, Find Next should select the exact version at 1:1 in the visible area. Inspect the two `-search.png` screenshots. For large graphs, check that the first view contains a main module and Fit Content still offers an overview.

Final.4.9 requires the I39 module and workspace screenshots ending in `-zoom-out.png`, `-before-search.png` and `-search.png`. Both intermediate zooms must keep the graph inside the viewport. The search must restore 1.0x, select the exact dependency version and show its full bounds. Check the matching JSON traces for translation, visible area, selected node, bounds and text rows. A failed stage saves evidence before editor cleanup.

Final.4.10 repeats Build/host, Native and all cases on Dark 100%, Light 150% and Light 200%. Check I44 pass/fail execution JSON for `testSourceDiscoveryMillis` and `testDeclarationCounts`. Both runs must locate the parent declaration of the nested test in the correct file at the exact line and column. Keep the physical gutter, selection, result icon and rerun checks. On failure compare the execution screenshot and trace with the same interval of idea.log. Retain the I39 module and workspace search checks.

Final.5 repeats Build, both host checks, Native and all scenarios on Dark 100%, Light 150% and Light 200%. Check I58 foreign file type restoration and the absence of Go-attributed IDE errors in each log. Inspect U05-run-test-native-expanded-main-top.png for the full Directory label at 150% and check U04 target reachability. I44 also exercises missing-source invalidation with an unrelated package and sibling control on a detached state copy. Retain the prior graph and physical gutter checks. A passing partial run leaves the full matrix open.

Final.5.1 targets Build/host, Native and Dark 100% all. Check agreement-checks.log, the geometry self-check, I04-gopls.json and I04-gopls-editor.png. When an offer overlaps the case boundary, require the bootstrap decline log and companion closure log. An absent offer needs no decline. An unknown, duplicate or unclosed offer must still fail. Retain the full matrix for Final.6.
