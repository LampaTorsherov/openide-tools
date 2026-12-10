# Status

2026-12-10 — P1 acceptance passed for installed plugins and visible API checks. P2a CI failed; targeted trust API fix prepared (Go dev.3).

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
| P2a | CI failed; fix prepared | Run 48490943302, commit 74b6813: unresolved legacy TrustedProjects import/call; corrected API in dev.3; CI/runtime pending |
| P2b | Pending | go-codelens integration, click and capability isolation |
| P3 | Pending | Actual remote environment and file/process probe |

P1 evidence: https://github.com/LampaTorsherov/openide-tools/actions/runs/48326475169 ; user screenshots dated 2026-12-10. Current remote repository and CI logs could not be fetched in the maintainer environment. P2a patch baseline is the retained P1 source archive; check applies on the real working tree before committing.

Next: build corrected P2a (Go Tools dev.3), install after green CI and run the local fixture. No claims of functional semantic LSP or SSH yet.

P2a failed CI evidence: user-provided log archive `logs_131084772889.zip`, run 48490943302, checked-out commit `74b6813cf64ab5958780b149a7983f4faa5139c7`. The fix is based on the retained P2a source archive and current upstream API usage. Local target compilation remains unavailable.
