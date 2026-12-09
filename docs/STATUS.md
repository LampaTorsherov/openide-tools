# Status

2026-12-09 — P0 research. No plugin implementation, build, package, CI run or IDE smoke test yet.

| Item | State | Evidence |
|---|---|---|
| Exact target | Known | user About: IC-263.7307.200.5, a827d8b3eb8f5, open-source, JBR 25, Windows amd64 |
| Workflow and product scope | Established | user instructions and lathe-tools documentation |
| SDK public availability | Listed | official download landing page identifies exact build; archive list observed older .4 |
| Exact SDK archive/checksum | Not acquired | must resolve official exact binary before CI |
| Source revision | Not retrieved | public GitFlic tag/commit mismatch remains |
| LSP4IJ | Candidate | Marketplace lists compatibility; ZIP and API not verified |
| Native LSP, Eel, IJent, bundled Go | Unknown on target | binary inventory pending |
| CI/Gradle/JDK | Pending | working sandbox JDK 21, no Gradle, no target SDK; no build claimed |
| P1 skeleton | Not started | requires pinned build inputs |
| P2 Go / P3 Remote | Not started | early feasibility gates |

Next: acquire exact SDK and checksum, inspect binary descriptors and APIs, pin compiler and Gradle, establish CI for independent minimal ZIPs, then user installation smoke. Request installed-distribution inventory only as needed to resolve target differences; no user build or fix tasks.

Public lathe-tools main README showed older source snapshot while AGENTS contained later refinements. Direct CI directory and branch listings could not be loaded. Documentation approach is verified; exact current experimental branch and workflow YAML are not. No remote repository created, pushed, or merged.
