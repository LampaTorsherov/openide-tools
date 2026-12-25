# Go Tools handoff

**[Coverage Final](COVERAGE_PLAN.md#final) closed on dev.47.** The owner confirmed full acceptance, including R30 and W1–W2. See [evidence limits](STATUS.md). The owner accepted W3 and W4 for OpenIDE and the planned IntelliJ IDEA Community light port. Both are off the remediation list.

## Go Trace · dev.54

**[Trace T1–T3 closed on dev.54](STATUS.md#trace-final).** The [three stages](TRACE_PLAN.md) cover capture and import, timeline and source navigation, then whole-trace profiles and history. Retain the Host fixtures and [I77/I78](SMOKE_TEST.md#go-trace-t3). Keep I51, I52 and I76 as regressions.

## Go profiling

**[pprof P1–P3 closed on dev.51](STATUS.md#pprof-final).** The owner confirmed the green matrix after the I51 fix. Keep I51, I52 and I76 in the regression suite.

| Stage | Scope |
|---|---|
| P1 · Core and execution | Implemented in dev.48. Parse and import binary pprof, profile tests and benchmarks through Go Test, show sample totals and save original bytes. See [status](STATUS.md) and [checks](SMOKE_TEST.md#go-profiling-p1). |
| P2 · Visualization | Implemented in dev.49. Hot Spots, Call Tree, Flame Graph, metric selection and guarded source navigation. Keep [I76 and the CLI comparisons](SMOKE_TEST.md#go-profiling-p2) in regression testing. |
| P3 · Management and stabilization | Implemented in dev.50. Project history, compatible metric comparison, original export and deletion, opt-in application output flag and [stabilization checks](SMOKE_TEST.md#go-profiling-p3). |

## Opt · dev.57

**[Opt O1–O3 closed on dev.57](STATUS.md#opt-final).** The owner confirmed green acceptance. Retain [I79 and I80](SMOKE_TEST.md#opt-o3), both Host comparisons and the existing regressions.

## gopls G3 · dev.60

**[G1–G3 closed on dev.60](STATUS.md#gopls-final).** The owner confirmed green acceptance after the Host fix. Retain U42–U44, the existing settings checks and the combined Host log validation. Preserve the repository license in both plugin distributions.

## golangci-lint L3 · dev.63

[The L1–L3 candidate](STATUS.md#golangci-lint-l3) is ready for [full candidate checks](SMOKE_TEST.md#full-candidate-checks). Apply either L2 to L3 or G3 Final to L3. Keep the tool optional and unpinned. Collect Build, both Host jobs, Native and all six Linux profiles on the same dev SHA. Expect 766 validated executions. Check which of the optional CLI comparisons actually ran. Close the integration only after green acceptance. Preserve W3 and W4.

Reconcile the original R28 requirements and remaining editor and settings gaps before a Go release. Remote Tools follows the Go feature release, with SSH first and WSL later.

## Earlier milestones

R29 closed on `2755517f8389174aa0656b0f2d67f146125f4f45` with 595/595 verified executions. The [status](STATUS.md) records the artifact hash, workflow IDs, runtime findings and coverage limits. The [R29 checklist](R29_CORRECTION_PLAN.md) records the decisions. Earlier failures remain in the status and [history](history/HANDOFF-through-R29-Final-5-1.md).

The dev.37 baseline passed Dark 100% and Native on `01c41ff`. D2 adds advanced breakpoints and assignment in dev.38. D3 adds register, memory, disassembly and core inspection in dev.39. D4 adds editor and console integration, session controls, attach and corpus replay in dev.40. The owner reported D4 passing after the mutation fixture correction. D5 extends the host checks and the IDE suite in dev.41. The owner reported Build, partial acceptance and the full D5 matrix green after the host fixture fixes. Preserve the [D5 checks](SMOKE_TEST.md) as the Coverage regression baseline. Keep dumps private. Preserve failures and distinguish debugger permissions from adapter errors. The owner decides release and merge. The original R28 requirements audit remains separate.

Keep the exact OpenIDE target, project trust, Go CLI and single gopls session boundaries. Follow [AGENTS.md](../AGENTS.md) and [requirements](REQUIREMENTS.md). Backward compatibility remains out of scope until the owner explicitly reinstates it.
