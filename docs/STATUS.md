# Go Tools status

**2026-12-18 · R29.Final.6.1 · CI pending**

Go Tools `0.2.0-dev.36.2.4` targets OpenIDE `IC-263.7307.200.5` on Java 25. Final.6.1 changes only CI and documentation. The U10 companion inspects the preview in one Swing dispatch. The Linux GUI build can recover from one Maven Central rate limit before IDE startup. See [procedure](SMOKE_TEST.md).

## Final.6 evidence

`47f57cebebea34701b637541c8e5812f2d8b85ec` · **incomplete**. Independent reconciliation matched the collected summary. The final gate credited 0/595 because the matrix was incomplete.

| Run | Evidence |
|---|---|
| Build 50303893003 | Build, Ubuntu and Windows passed. Four expected warnings. Checked the Go Tools ZIP, plugin descriptor, packaged classes, JGraphX 4.2.2 and matching license text. |
| Native 50303904326 | 7/7 |
| Integration/UI 50303910475 | 489 passed, 1 failed, 98 not run. Dark 100% and all Light profiles passed 98/98 each. |
| Dark 150% | 97/98. U10 recorded one press, release and action on Remove selected. The desktop capture shows the deletion preview. The companion timed out in `edt` inside `awaitWorkspacePreview` before confirming removal. |
| Dark 200% | Maven Central returned HTTP 429 for the JGraphX POM on the compile classpath. The IDE never started. |

Sampled I44/I50 gutter states and menus, I39 diagrams and U02/U03/U04/U05/U08/U15/U36 forms in the five started profiles. Directory fits in both 150% themes. All ten I39 search traces show 1.0x and the expected dependency (module v1.0.0, workspace v1.2.0).

Review two SEVERE events on the next run. Dark 150% logged JreHiDpiUtil during platform startup. Light 100% logged a truncated LSP response immediately after gopls shutdown began in I31. I31 passed. Missing package metadata occurred in I24, I27, I39, I54 and U23, with none in I44. No logging filters added.

## Previous targeted run

`7005c8845bcf9ae29215366f01094f3fabb50f82` (Final.5.1)

| Run | Evidence |
|---|---|
| Build 50298494057 | Both distribution checks passed. Ubuntu and Windows host jobs passed with zero Kotlin warnings. The plugin build retained the four [pinned warnings](API.md). |
| Native 50298496580 | 7/7. Raw JUnit and runner evidence agreed with the summary. |
| Integration/UI 50298502286 | Linux amd64, Islands Dark 100%, 60/60 integration and 38/38 UI. No missing cases or infrastructure errors. All 98 records passed independent aggregation. |
| Full GUI matrix | Skipped in this partial run. The other five profiles need evidence on the final revision. |

I04 finished before the delayed Pro offer appeared. The bootstrap declined the offer. Its Swing checks and the companion geometry tests passed. This run did not reproduce the original overlap. I58 passed with no SEVERE records in idea.log. Missing gopls metadata appeared in I24, I27, I54 and U23 during manifest, workspace and notification scenarios. No such entry occurred in I44.

The supplied Dark 100% report contains 654 screenshots. Sample review covered the I04 editor, I44/I50 Run menus and result icons, both I39 graph searches and the U05 test configuration. The Directory label fits at 100%. Recheck fractional scaling in the final matrix.

## Remaining verification

Follow the [final procedure](SMOKE_TEST.md) on one full revision. The registry has 105 distinct scenarios and requires 595 executions. Confirm the raw reports, distribution contents, runtime logs and [visual checklist](R29_CORRECTION_PLAN.md) before closing R29. The original 92-row R28 traceability plan and release approval have separate criteria.

- Scoped test results have detached persistence checks. A full IDE restart, changes to other package inputs and the exact gopls initialization race have limited coverage.
- Native settings pages have rendering evidence. Automatic formatting and import optimization on save, alternate usage groupings, every Project View action and arbitrary third-party file types have incomplete runtime coverage.
- The module diagram has versioned requirement edges, bounded layout and search. Exact visual equivalence with GoLand and live theme switching remain unverified.
- Linux GUI coverage does not establish Windows or macOS GUI behavior. Delve UI, coverage, profiling, trace, lint and Remote Tools remain separate work.

[Previous checkpoints and evidence](history/STATUS-through-R29-Final-5-1.md) include the original R28 baseline and earlier partial runs. Their results do not count towards Final.6.1.
