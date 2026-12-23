# Go Tools handoff

**[Coverage Final](COVERAGE_PLAN.md#final) closed on dev.47.** The owner confirmed full acceptance, including R30 and W1–W2. See [evidence limits](STATUS.md). Keep W3 and W4 deferred.

## Proposed next work · Go profiling

Start with a local Go Test benchmark. The first useful result is a CPU profile with a ranked function list and navigation to a source line. Keep the existing test tree and the user's files intact.

| Stage | Deliverable and check |
|---|---|
| P1 · Import | Audit the pinned OpenIDE APIs and Go profile formats. Open a local CPU profile, verify flat and cumulative costs against go tool pprof and handle missing source, malformed input and size limits. |
| P2 · Collect | Profile one test package or benchmark from its existing configuration. Isolate the binary and outputs per run. Check cancellation, concurrent runs, user flags, trust and cleanup. Explain unsupported multi-package selection before launching. |
| P3 · Views | Add allocation and live heap samples, block and mutex contention, imported goroutine profiles, call tree and flame graph. Check units, both themes, navigation and stale sources. |
| P4 · Sessions | Reopen, compare compatible samples, export and delete results. Support application profiles from existing explicit capture mechanisms. Never rewrite application code or enable a listener automatically. |
| P5 · Acceptance | Add checks throughout P1–P4. Exercise large files, failure paths and existing Run, Test, Debug and Coverage workflows. Run Build, both hosts, Native and the expanded six-profile matrix together at the end. |

**CLI feasibility only.** A Linux amd64 Go 1.27.5 fixture produced CPU, memory, block, mutex and trace files with go test -json. An explicit -o kept the binary outside the package and preserved an existing fixture.test. go tool pprof read the four profiles, showed the benchmark line and distinguished alloc_space from inuse_space. The same toolchain rejected -cpuprofile across two packages. go tool trace -pprof=sched also produced a readable profile. IDE integration remains proposed.

Follow with Go Trace and compiler diagnostics (escape, inlining and assembly), then assess golangci-lint separately. Reconcile the original R28 requirements and remaining editor and settings gaps before a Go release. Remote Tools follows the Go feature release, with SSH first and WSL later.

## Earlier milestones

R29 closed on `2755517f8389174aa0656b0f2d67f146125f4f45` with 595/595 verified executions. The [status](STATUS.md) records the artifact hash, workflow IDs, runtime findings and coverage limits. The [R29 checklist](R29_CORRECTION_PLAN.md) records the decisions. Earlier failures remain in the status and [history](history/HANDOFF-through-R29-Final-5-1.md).

The dev.37 baseline passed Dark 100% and Native on `01c41ff`. D2 adds advanced breakpoints and assignment in dev.38. D3 adds register, memory, disassembly and core inspection in dev.39. D4 adds editor and console integration, session controls, attach and corpus replay in dev.40. The owner reported D4 passing after the mutation fixture correction. D5 extends the host checks and the IDE suite in dev.41. The owner reported Build, partial acceptance and the full D5 matrix green after the host fixture fixes. Preserve the [D5 checks](SMOKE_TEST.md) as the Coverage regression baseline. Keep dumps private. Preserve failures and distinguish debugger permissions from adapter errors. The owner decides release and merge. The original R28 requirements audit remains separate.

Keep the exact OpenIDE target, project trust, Go CLI and single gopls session boundaries. Follow [AGENTS.md](../AGENTS.md) and [requirements](REQUIREMENTS.md). Backward compatibility remains out of scope until the owner explicitly reinstates it.
