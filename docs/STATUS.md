# Status

2026-12-10 — user confirmed P2a formatting fix works; earlier 9/10 semantic checks passed in own project. Pure Go startup still discovers/indexes JVMs. GoLand-like scope v2 approved with offline-friendly (not network isolation), autodiscovery/manual path overrides, no extra background load. go-codelens-ls dropped.

| Item | Status | Evidence / limitation |
|---|---|---|
| Target | Known | IC-263.7307.200.5, a827d8b3eb8f5, JBR 25 |
| Binary inventory | Completed | 1517 JARs; no reported scan errors |
| P1 | Scoped PASS | CI run 48326475169 reported green; both plugin actions installed and returned visible APIs |
| P2a | Reported PASS 10/10 | dev.3 semantic checks, dev.4 formatting confirmed; no clean-profile test recorded |
| JVM lifecycle | OPEN | User reports JDK search and indexing. No project-specific veto proved |
| Engineering Go dev.5 | Source candidate | settings, same-session LSP queries, manual relation popup, tool/fixture/DAP diagnostic and native RunConfiguration; exact compile and real runtime pending |
| Engineering Remote dev.2 | Source candidate | existing local/WSL EEL environment probe and signatures; real SSH integration not implemented |
| SDK audit | Authored | CI artifact before compilation; exact target API output pending |
| Native Code Vision provider, native Test Runner, XDebugger bridge | OPEN | Direct protocol and API probes do not prove these UI integrations |
| Full remote provider | OPEN | No authoritative SSH project root or agent/transport proven |
| Exact OpenIDE source revision | Not retrieved | Public repository unreachable from maintainer environment |
| Current repository | Not fetched | Patch checked against retained dev.4 source archive, not live dev branch. Unapplied prior documentation-only patch intentionally superseded |

Prior CI failure: run 48490943302, commit 74b6813cf64ab5958780b149a7983f4faa5139c7; obsolete TrustedProjects package/method fixed in dev.3. Formatting failure showed import optimization but unchanged code; native exclusive formatting selection fix accepted in dev.4. No need to reapply previous patches.

Next: one engineering-probe run and SDK audit artifact; decide which features are directly supported vs need adapter vs blocked. Then implement large feature release in maintainable increments with CI, not as a claim of untested full parity. Remote gate before asserting remote support.

## Engineering runtime acceptance — 2026-12-10

Supersedes dev.5 candidate statuses above. Go runtime evidence received, Remote deferred. Native gopls semantics/relations and navigation, native Run Configuration, Go tool discovery, build/test and Delve DAP are scoped PASS. Automatic Code Vision, Test Runner and XDebugger frontend still to implement. Strict formatting/inlay hints failed with all three probe options false at initialization; semantic tokens inconclusive. dev.6 source correction makes defaults enabled unless explicitly disabled, reports session vs saved options; no proof of server acceptance yet. JavaSDK/JAVA_MODULE still attached, absence of visible indexing in this run is not proof of isolation. Exact SDK audit received; see API_AUDIT.md for concrete gates. Proceed with Go-first feature release, no separate Remote test requested; retain diagnostics under demand, not background polling. No large release claimed built or accepted. Baseline retained dev.5 archive, live dev branch could not be fetched (DNS).
