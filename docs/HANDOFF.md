# Go Tools handoff

R29.Final.6.1 needs a new full run. Final.6 (`47f57ce`) failed U10 on Dark 150% and hit Maven Central HTTP 429 before Dark 200% started. See [status](STATUS.md) for what it covered and [history](history/HANDOFF-through-R29-Final-5-1.md) for earlier investigations.

1. Use [the final procedure](SMOKE_TEST.md) on the candidate pushed to `dev`. Collect Build, Native and one full matrix on its exact SHA. A partial run has a skipped six-profile job.
2. Reconcile the raw evidence using `tools/acceptance/final_r28.py`. Preserve failing logs and screenshots. Investigate affected cases before changing code or repeating jobs.
3. Inspect the distribution and the six sets of screenshots and logs listed in the [R29 checklist](R29_CORRECTION_PLAN.md). Record the final SHA, run IDs, counts, review findings and remaining limitations in STATUS and CHANGELOG. Leave R29 open if a blocking item remains.
4. Release, merge and the choice of the next feature belong to the owner.

Keep the exact OpenIDE target, project trust, Go CLI and single gopls session boundaries. Follow [AGENTS.md](../AGENTS.md) and [requirements](REQUIREMENTS.md). Backward compatibility remains out of scope until the owner explicitly reinstates it.
