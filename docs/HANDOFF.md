# Current handoff — Go Tools

2026-12-16. R28 graphical matrix passed at `52bc406b8df68635f312b8c6c803fdd0cfeea8a1`; full evidence limits in [STATUS](STATUS.md). The next work is the two-step [R29 final corrective plan](R29_CORRECTION_PLAN.md). Read this plan and [AGENTS](../AGENTS.md) first, then requirements, architecture and the relevant API/acceptance contracts. Do not restart the old research or acceptance campaign. R29.1a acceptance is reported green; R29.1b implements a native Before Launch lifecycle and targeted UI consolidation. See the checkpoints in R29 and STATUS.

- Target exact OpenIDE IC-263.7307.200.5 / Java 25; `dev` is default branch. Go Tools and Remote Tools are separate plugins; Remote Tools work is deferred.
- Backward compatibility is **not considered** until owner explicitly says «да, учитывай бэк компат». Delete obsolete identifiers/formats/API instead of keeping migration scaffolding. Keep current functional, platform and security contracts.
- R29.1b.2 at `4844798`: Build/host PASS, Dark 100% all 98/98, Light 200% UI 37/38; T11 and U28 verified, W07/W08 absent. Verify R29.1b.3 on Light 200% UI (U33 native prompt ownership hypothesis), finish open runtime W12/W09/T05/W11/T07 and UI obligations in R29, then current-feature parity. Do not start debugger, golangci-lint or remote development as part of R29.
- Build is automatic; manual Native and graphical partial/full runs. Use existing acceptance, raw evidence and small regression changes; no new infrastructure project. [SMOKE_TEST](SMOKE_TEST.md) gives commands.
- Deliver verified patches based on actual source, short Termux commands (`~/home/Download`), and distinguish source audit, compilation, packaging, native and GUI evidence. Do not claim release or merge without approval.

The original research brief and prior handoff checkpoints are preserved in [history](history/README.md), not current instructions. Requirements override historical design proposals.
