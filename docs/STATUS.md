# Status

2026-12-10 — P1 scoped acceptance passed. P2a dev.3 semantic integration exercised in real OpenIDE; formatting failed. Targeted native formatter selection fix prepared (Go dev.4).

| Item | State | Evidence |
|---|---|---|
| Exact target | Known | IC-263.7307.200.5, a827d8b3eb8f5, JBR 25 |
| Binary inventory | Completed | 1517 JARs, 0 scan errors |
| Native LSP | Visible | User Go probe screenshot: native LSP, CodeLens, command customization visible |
| EEL / IJent | Visible | User Remote probe screenshot: EEL, resolver, IJent API, deployer and NIO visible |
| SSH / split | Unproven | No remote session started |
| P1 compilation / packaging | Reported successful | CI run 48326475169; user reported green; both installed ZIPs loaded |
| P1 runtime | Passed scoped probe | Both actions opened on exact target; separate-install/clean-profile checks not reported |
| SDK URL | Identified | Exact distribution; digest still to pin |
| Source revision | Not retrieved | Exact OpenIDE source unavailable |
| P2a | Partial runtime pass | dev.3 installed and exercised in user project; formatting FAIL (imports optimized, code unchanged); dev.4 candidate fix pending CI and retest |
| P2b | Pending | go-codelens integration, click and capability isolation |
| P3 | Pending | Actual remote environment and file/process probe |

P1 evidence: https://github.com/LampaTorsherov/openide-tools/actions/runs/48326475169 ; user screenshots dated 2026-12-10. Current remote repository and CI logs could not be fetched in the maintainer environment. P2a patch baseline is the retained P1 source archive; check applies on the real working tree before committing.

Next: build dev.4, retest full-file formatting and semantic regression; then P2b. No SSH runtime claims.

P2a failed CI evidence: user-provided log archive `logs_131084772889.zip`, run 48490943302, checked-out commit `74b6813cf64ab5958780b149a7983f4faa5139c7`. The fix is based on the retained P2a source archive and current upstream API usage. Local target compilation remains unavailable.

Formatting evidence: user before/after screenshots dated 2026-12-10. Valid `formatProbe` remains unchanged after Reformat Code while imports are optimized. Exact formatting request trace unavailable; formatter selection is a hypothesis, not a confirmed root cause. Patch baseline: retained dev.3 archive; remote dev branch could not be fetched.
