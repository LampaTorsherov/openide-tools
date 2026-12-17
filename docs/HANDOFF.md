# Current handoff — Go Tools

2026-12-17. R28 graphical matrix passed at `52bc406b8df68635f312b8c6c803fdd0cfeea8a1`; full evidence limits in [STATUS](STATUS.md). The next work is the two-step [R29 final corrective plan](R29_CORRECTION_PLAN.md). Read this plan and [AGENTS](../AGENTS.md) first, then requirements, architecture and the relevant API/acceptance contracts. Do not restart the old research or acceptance campaign. R29.1a acceptance is reported green; R29.1b implements a native Before Launch lifecycle and targeted UI consolidation. See the checkpoints in R29 and STATUS.

- Target exact OpenIDE IC-263.7307.200.5 / Java 25; `dev` is default branch. Go Tools and Remote Tools are separate plugins; Remote Tools work is deferred.
- Backward compatibility is **not considered** until owner explicitly says «да, учитывай бэк компат». Delete obsolete identifiers/formats/API instead of keeping migration scaffolding. Keep current functional, platform and security contracts.
- R29.1c.1 `29cb897`: Build/host PASS, Native 7/7, Light 100% UI 38/38; previous `99655ac` other profiles passed, same production. W11 fixed, W12/T07/U12 remain explicit evidence limits. Owner proceeds to R29.2.
- R29.2a.1 `3ee7865`: Build/host PASS, Native 7/7, Integration 60/60, UI Dark 100% 38/38.
- R29.2b.1 `b9875f8`: Build/host, Native 7/7, Integration 60/60, Dark 100% UI 38/38 PASS. R29.2b.2 removes redundant test source CodeLens queries and checks I44 declaration anchors; CI_PENDING. R29.2b.3 removes ancestor flat watches and arbitrary workspace-parent recursive watches; exact-path probes and LSP module scope CI_PENDING. Upstream fsnotifier defect remains documented in API_AUDIT. Actual gutter clicks, navigation and rerun toolbar need runtime validation. F07/F08 and E/F remain open. No debugger, golangci-lint or remote work.
- Build is automatic; manual Native and graphical partial/full runs. Use existing acceptance, raw evidence and small regression changes; no new infrastructure project. [SMOKE_TEST](SMOKE_TEST.md) gives commands.
- Deliver verified patches based on actual source, short Termux commands (`~/home/Download`), and distinguish source audit, compilation, packaging, native and GUI evidence. Do not claim release or merge without approval.

The original research brief and prior handoff checkpoints are preserved in [history](history/README.md), not current instructions. Requirements override historical design proposals.
