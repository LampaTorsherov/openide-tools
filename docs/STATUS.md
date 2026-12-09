# Status

2026-12-09 — P0 binary inventory completed; P1 initial sources prepared, NOT compiled or packaged.

| Item | State | Evidence |
|---|---|---|
| Exact target | Known | IC-263.7307.200.5, a827d8b3eb8f5, JBR 25 |
| Binary inventory | Completed | 1517 JARs, 0 scan errors |
| Native LSP | Present | public module, integrationProvider EP, CodeLens customization |
| EEL / IJent | Present | APIs, NIO, TCP classes; independent provider not verified |
| SSH / split | Unproven | internal modules and incomplete agent/bootstrap evidence |
| SDK URL | Identified | official archive and SHA-256 sidecar; bytes not downloaded |
| Source revision | Not retrieved | exact OpenIDE source unavailable |
| P1 | Sources prepared | independent Gradle modules and native diagnostic actions |
| CI | Workflow authored, not run | sandbox has JDK 21, no Gradle/SDK; DNS failure |
| P2/P3 | Pending | actual LSP/SSH runtime feasibility not yet tested |

Next: push repository on experimental branch, inspect first CI run, fix failures, install the resulting plugin ZIPs. Record first successful SDK digest and pin it for subsequent builds. No functional features or runtime support claimed yet.
