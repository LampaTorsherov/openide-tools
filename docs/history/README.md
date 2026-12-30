# Historical records

The last complete snapshot before the documentation cleanup is [931cc98](https://github.com/LampaTorsherov/openide-tools/tree/931cc98a9d1f4618a6791d10a2f8e0ccba31e8a5). Use the [handoff](../HANDOFF.md), [status](../STATUS.md), [plan](../PLAN.md) and [acceptance procedure](../SMOKE_TEST.md) for current decisions.

| Historical question | File at 931cc98 |
|---|---|
| Original R28 and R29 failure logs, intermediate handoffs and earlier API proposals | [docs/history](https://github.com/LampaTorsherov/openide-tools/tree/931cc98a9d1f4618a6791d10a2f8e0ccba31e8a5/docs/history) |
| Stage-by-stage evidence, failed candidates and earlier Verifier notes | [STATUS](https://github.com/LampaTorsherov/openide-tools/blob/931cc98a9d1f4618a6791d10a2f8e0ccba31e8a5/docs/STATUS.md) and [API_AUDIT](https://github.com/LampaTorsherov/openide-tools/blob/931cc98a9d1f4618a6791d10a2f8e0ccba31e8a5/docs/API_AUDIT.md) |
| Completed implementation plans | [docs](https://github.com/LampaTorsherov/openide-tools/tree/931cc98a9d1f4618a6791d10a2f8e0ccba31e8a5/docs) · COVERAGE_PLAN, TRACE_PLAN, OPT_PLAN, GOLANGCI_LINT_PLAN |
| Original change entries including incomplete attempts | [CHANGELOG](https://github.com/LampaTorsherov/openide-tools/blob/931cc98a9d1f4618a6791d10a2f8e0ccba31e8a5/CHANGELOG.md) |

With the commit available locally, inspect a previous file without switching branches.

```sh
git ls-tree -r --name-only 931cc98 -- docs
git show 931cc98:docs/STATUS.md
git show 931cc98:docs/history/ACCEPTANCE-through-R28.md
```

The [R28 source](../R28_ACCEPTANCE_PLAN.md) stays at its original path because the runner verifies its digest. Current [runner guidance](../../tools/acceptance/README.md) retains the R28-G lessons. The [R29 receipt](../R29_CORRECTION_PLAN.md) identifies the accepted build independently of the current candidate.
