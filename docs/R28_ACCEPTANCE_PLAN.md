# dev.36.2 — Acceptance matrix (R28)

Статус: план проверок, не отчёт о прохождении. База `bb27acf`, product version 0.2.0-dev.36.2 после реализации. Target OpenIDE IC-263.7307.200.5, Java 25. `dev36.2-requirements.md` редакция 1.1 утверждена 12.12.2026; оригинальные W01–W14 из `dev36-requirements.md` остаются обязательными. Ни одна строка ниже не считается пройденной по результатам probe.1.

## Правила

A = automated product checks (pure Kotlin/fixture Go, native test harness when available); I = actual target IDE; C = CI/package; V = visual acceptance user. A+I означает обе формы evidence, не выбор одной из них. Conditional = только соответствующая optional feature при её включении; непроверенная функция не отображается рабочей. Все остальные обязательны; недоступная среда → явно NOT_RUN/BLOCKED, не PASS. Протокол результата: case ID, host/arch, actual Go/gopls/platform/version, PASS/FAIL/NOT_RUN/BLOCKED/N/A (для conditional), artifact or log/screenshot/test result, limitation. Не требовать отдельного отчёта от пользователя на каждый unit test: CI logs + targeted runtime checklist, assistant анализирует evidence. Повторять затронутые cases при исправлении. No arbitrary timing assertion; count actual process starts/restarts, not descriptor requests. No raw secrets in logs; test canary values only. Fixtures disposable; never corporate project.

## Core regression (W01–W14)

| ID | Mode | Scenario | Expected |
|---|---|---|---|
| G01 / W01 | A+I | single module, root/subdir, empty, stdlib/local deps, change/delete/restore go.mod | correct context/roots, editor/navigation/build/test, no hidden reinit, recovery |
| G02 / W02 | A+I | adjacent + nested independent modules, differing deps, add/move/remove, one fails | independent contexts, closest owner, other unaffected, no fake workspace |
| G03 / W03 | A+I | go.work use/replace, above root, member outside use, off/auto/explicit, delete/restore | actual Go build list, no forced shared context, automatic update |
| G04 / W04 | A+I | external member with relative/absolute paths, external edits/remove/readd/unavailable | routing/hover/definition/completion and supported references, native protection, release watcher, no arbitrary parent roots |
| G05 / W05 | A+I | versions, versioned/local replacements, cache aliases, workspace MVS | chosen source and context, physical dedup only, original/replacement/coverage accurate |
| G06 / W06 | A+I | module vendor auto/vendor/readonly/mod; add/new/rename/delete/restore, inconsistent metadata | actual Go selection, D01a, D05, no fallback network or auto mutation, Ctrl+B to correct source |
| G07 / W07 | A+I | workspace vendor creation/activation/deactivation, independent vendor still on disk | correct active source, no conflation, automatic VFS, one workspace list |
| G08 / W08 | A+I | local replace outside root, different aliases to same dir, change/remove/recover | source identity, editable as allowed by platform; no new module cache scan |
| G09 / W09 | A+I | sync VFS/module/root/config changes, manual refresh, rapid edits/cancel/dispose/trust | bounded single-flight/latest, no stale publication, no leaked listeners, no polling |
| G10 / W10 | A+I | local configured SDK switch, native registry, invalid path | no stale SDK selection, correct GOROOT; W16 draft semantics |
| G11 / W11 | A+I | configured != effective cached toolchain, changed manifest | correct observed toolchain, no automatic registry pollution, navigation to effective stdlib |
| G12 / W12 | A+I | inherit/local/auto/path + explicit versions/suffix where Go supports, incompatible manifest | actual Go precedence, no hidden downloads; cached local fixtures, report unavailable cases |
| G13 / W13 | A+I | local file proxy, off/empty cache vs vendor, proxy/auth/TLS/DNS/checksum/timeout fixtures | network neutrality, per-context failure, safe concrete diagnosis, no TLS bypass or global config mutation |
| G14 / W14 | A+I | completion autoimport, unused import cleanup + accepted Undo, hover, declaration/usages/impl, Code Vision, inlays null/empty, formatting, native markers, build/run/test, reopen | accepted functionality intact, no duplicate markers/actions, no regression introduced by presentation/refactor |

## W15 — Project creation

| ID | Mode | Scenario | Expected |
|---|---|---|---|
| P15-01 | I | File New → Project, Go entry, name/location/git/local SDK; other languages | one Go entry, native controls, no unwanted Java SDK/module |
| P15-02 | A+I | Module w/ and w/o sample/Git, explicit valid version/module path | correct manifest, selected intent persisted, no hidden bootstrap |
| P15-03 | A+I | Workspace empty and with explicit existing members | go.work only, no fictitious root module; empty is valid, correct use paths |
| P15-04 | A+I | Empty Go Project | no manifests, functional Go project UI, no false failed dependencies |
| P15-05 | A+I | wizard custom env/proxy/policy/dependency mode + SDK; open sample immediately | committed config visible in first resolver/LSP invocation, no interim default launch, no network readiness barrier |
| P15-06 | A+I | invalid/relative/literal %PROBE% location, whitespace/Unicode paths, invalid version/path, existing manifests, Cancel | reject before mutation; no new SDK/path/files on cancel; preserve existing; partial failure accurately reported |
| P15-07 | A+I | New Go Module / Go Workspace File selected dir, explicit add use, conflict/cancel | no Java module/reinit/overwrite; only explicit membership, update native model |
| P15-08 | I | mixed/Java/dedicated and optional Java descriptor availability | no hijack native wizard, dependency constraints reported, correct entry |

## W16 — Configuration and project structure

| ID | Mode | Scenario | Expected |
|---|---|---|---|
| P16-01 | I | File/context/shortcut, seven pages, Java/mixed/non-Go/native Project Structure | correct Go window, no double dispatch, standard Java remains |
| P16-02 | A+I | edit all pages, Apply, edit again then Cancel, OK/reopen, validation | one draft/baseline, only applied values retained, invalid rejected before writes, no leaked probes |
| P16-03 | A+I | simultaneous observed snapshot, external settings change, disposed window | observation no dirty; no stale overwrite; subscriptions disposed; no separate resolver |
| P16-04 | A+I | PATH/env autodetect, registered SDK, native + disk chooser for outside-PATH SDK, add/remove/edit draft, Cancel/Apply, existing Java SDK, referenced Go SDK | only allowed candidate sources; discovery does not register; registry unchanged on cancel, only intended Go entries mutate, no file deletion or effective auto-registration |
| P16-05 | A+I | content/excluded roots apply/cancel, failure injection across native/config commit | native roots consistent, explicit scope semantics, restore where possible or truthful partial apply/reconcile |
| P16-06 | A+I | Modules failed/discovered/attached, workspace raw use (`..\\outside`), replacements add/drop, manifest changes | show original+resolved separately, explicit commands only, no duplicates in XML, correct drop spelling |
| P16-07 | A+I | Dependencies state empty/resolved/partial/stale/failure, mode and auto-sync, manual Refresh | truthful list/coverage and bindings, safe diagnostics, no hidden network, correct refresh scope |
| P16-08 | A+I | project/shared/local/default/per-run priority; inherit, unset, empty; GOENV/GOFLAGS, toolchain/path conflicts | consistent invocation, effective/provenance truthful, validation, no guessed Go defaults |
| P16-09 | A+I | Build controls GOOS/GOARCH, target knobs, CGO tri-state, CC/CXX/tags/GOEXPERIMENT, flags | valid typed inputs, command-specific propagation; build-only not in list/env/manifest/gopls |
| P16-10 | A+I | env arbitrary keys, local paths and canary credentials, shared config/VCS/logs | no accidental share/leak; native key comparison, explicit portable sharing and warnings, masked display |
| P16-11 | A+I | Settings logical sections, semantic JSON duplicate env/buildFlags/PATH/hints etc, Configure gopls action | single owner, conflict diagnostics/effective UI; no duplicate project core settings, no auto install |
| P16-12 | A+I | single Apply multiple fields incl SDK and build-only/UI-only/auto | one classified change plan, no needless sync/restart (W19); no-op save no impact |

| P16-13 | A+I | same project via equivalent native paths, distinct projects/providers, case/symlink identity, move/copy and explicit tool path | stable intended local identity, no duplicate keys or cross-project leakage; move/copy behavior documented; no mandatory old-key migration; actual tool validation |

## W17 — Visual / presentation / diagnostics

| ID | Mode | Scenario | Expected |
|---|---|---|---|
| P17-01 | A+I+V | approved 28 SVG, six file types, SDK/project/vendor/cache/local/workspace/build/test/tool | actual icon precedence, distinguishable 16px, correct resource/license; no unrelated association override |
| P17-02 | I+V | Classic Light/Dark, New UI, 100/125/150/200% when available, selected rows, theme switch | native scale/no clipping, no theme enforcement; high contrast capability, user approval |
| P17-03 | A+I+V | constants and vars declaration/reference/imported readonly, numeric/predeclared, reopen/restored tabs/LSP restart, scheme switch | default plain constants/vars, no conflicting markup styles, existing editor follows scheme; explicit user italic works; no global side effects |
| P17-04 | I | R27 inventory sweep: wizard/settings/templates/tree/tabs/SDK/library/Run/toolbars/gutter/Code Vision/inlay/color/help/widget/notifications | native controls, clear names, one hammer, no normal UX probe/legacy branding; accepted editor semantics |
| D25-01 | A+I | usages/implementations/interface gutter same basename and same line/col | distinct relative labels, correct selection/filter/target, no new semantic requests |
| D25-02 | A+I | same file multiple locations, stale session/stamp while popup open | distinct positions; reject stale, direct jump unchanged |
| D25-03 | A+I | native path collisions, Unicode, spaces, POSIX literal backslash, Windows drives/UNC, case, controls/bidi/provider | deterministic safe unique labels and preserved native identities |
| D25-04 | A+I | outside, local replace, cache, GOROOT | proper source anchor/full details, no false owner |
| D25-05 | A+I | independent vendor duplicate labels vs workspace vendor | separate physical copies, compact qualifiers, correct Ctrl+B/Reader Mode |
| D25-06 | A+I | same physical cache/local replace through aliases or contexts | one eligible node, all bindings in details, no duplicate indexing |
| D25-07 | A+I | provisional/actual SDK, same version different roots, stale/partial | truthful status/source, no fake roots |
| D25-08 | A+I | label/order/icon only, physical roots change, graph-only change, unchanged | UI-only refresh retains expansion when supported, no root event/index/restart; real diff correct |
| D26-01 | A+I | mismatch Go versions, GOPROXY=off, TLS/HTTP/auth/checksum/vendor | safe concrete cause/action, D02 intact, actual failed commands |
| D26-02 | A+I | same cause multiple ops vs independent contexts/members | group by cause+context, retain operations and exit codes |
| D26-03 | A | different versions/statuses/TLS subtypes, unknown ops | no false grouping, deterministic order |
| D26-04 | A+I | userinfo/query/token/HTML/control/truncated/multi-cause/invalid subject | no raw secret, bounds and omission counts, safe fallback, no false complete diagnosis |
| D26-05 | A+I | repeated auto fail, changed cause, manual same refresh, auto/partial recovery | native notification dedup/replace/expire correctly, details remain current |
| D26-06 | A+I | stale/cancelled/untrusted/disposed generation, stale action click | no stale publication/mutation, current scope validated |
| D26-07 | A+I | normal vendor fallback, empty workspace, explicit success, partial failure | no false error/success |
| D26-08 | I | native notification settings/dismiss/Show details/open settings | respect native lifecycle; no extra Go invocation; correct page/scope |

## W18 — Run Configurations

| ID | Mode | Scenario | Expected |
|---|---|---|---|
| C18-01 | A+I | 3 types, templates, typed Package/Directory/Files/patterns, invalid target | local validation, native form, correct target semantics, no new Go Run type |
| C18-02 | A+I | independent, workspace, outside, ambiguous context | correct context/cwd, no arbitrary first or synthetic workspace |
| C18-03 | A+I | library/non-main and multiple-package build-only, cross-build | native compilation, no attempt to run non-executable, no architecture whitelist |
| C18-04 | A+I | main exits 7, compile vs runtime cwd, args/env | exact child exit 7 and expected stdout/cwd, actual build then execute |
| C18-05 | A+I | failure with existing old binary, cancel during compile, stop between phases, during run | no stale launch, one native lifecycle, termination and no leaked child |
| C18-06 | A+I | explicit output, -o conflict, parallel same/different outputs, rerun/temp cleanup | unique safe temp, persistent output preserved, collision policy, no deleting user files |
| C18-07 | A+I | paths/quotes/backslashes/empty argument/Unicode/semicolon, native macros and parent-env references where supported | exact argv, no shell injection, correct macro expansion or explicit validation |
| C18-08 | A+I | env inherit/unset/empty, SDK/policy/flags per-run overrides, conflict | invocation correct, no mutation/restart of editor project |
| C18-09 | A+I | package + recursive directory test, test file uses adjacent source, pattern/subtest, bench/fuzz | native JSON/SM, real whole-package semantics, no false automatic file filtering, explicit fallback if unavailable |
| C18-10a | A+I | retained single-package test artifact | Go-supported output with actual tests, no lost JSON |
| C18-10b | A+I conditional | custom test cwd / gocheck / stdin / PTY / additional capability options | real semantics incl effective toolchain, cancellation/JSON/exit; unsupported combos not offered as functional |
| C18-11 | A+I | Go Tool explicit mutating & nonmutating command, task add/persist/execute/success/fail/cancel | native Before launch task visible/works, failure/cancel gates run, no hidden command on edit; sync on actual changes |
| C18-12 | A+I | clone vs editor snapshot, duplicate/delete/template/Cancel, share/import and canary env | pure serialize, correct logical local IDs, no leak/cross-edit/delete of original, native storage lifecycle |
| C18-13 | I | one hammer, selected Build forced transient compile, single context fallback and ambiguous project | no mutation/duplicate, clear selection or error, no implicit aggregate |
| C18-14 | I | mixed/Java/native tasks, unsupported capability | native other types unchanged, no inert controls; no Debug/Delve claims |

## W19 — Lifecycle and context routing

| ID | Mode | Scenario | Expected |
|---|---|---|---|
| L19-01 | A+I | cold single-module restored editor vs no tabs; stable local model | actual start once where no real context change, no provisional_sdk restart solely for metadata; trace reasons if genuine correction |
| L19-02 | A+I | cold multi-module restored editors/no tabs | correct independent contexts, no duplicate process/avoidable starts, count requests separately |
| L19-03 | A+I | slow/failing local proxy, empty/failed resolver, auto-sync off, open editor immediately | early useful LSP demand not blocked on network, bounded cancellation, reconcile only actual changed context |
| L19-04 | A+I | two unchanged Refresh | zero restart, no root/index event, same client, snapshot generation irrelevant |
| L19-05 | A+I | vendor off/on airgap independent A/B | actual transitions auto detected; A failure then recovery, B stays usable, required reconciliation per actual state; no manual restart |
| L19-06 | A+I | configured SDK 1.27.5→1.26.12→1.27.5, compatible graph; incompatible manifest then recover | one coordinated SDK transition when semantic state equivalent; necessary real graph change may restart with evidence; diagnostics/recovery |
| L19-07 | A+I | workspace incl outside, one folder for go.work, independent roots outside use, go.work above project/multiple active contexts | actual initialize folders absolute/no duplicate member views, no drive-relative C:. query for tested fixture, no global GOWORK |
| L19-08 | I | only external file open, manual restart and automatic SDK/workspace change | server demand restored via real native mechanism, hover/definition/completion/references/code vision as supported, no fake editor events |
| L19-09 | A+I | presentation-only/graph-only/physical roots/semantic settings/build-only differences | independent diff; actual index event only physical changes; graph-only reconciles if significant; UI/build-only zero LSP restart |
| L19-10 | A+I | rapid requests, pending start, superseded generation, trust/close, explicit native restart | no stale callbacks or orphan client, no unconditional retries, cancellation/disposal correct |

## W20 — Cross-platform

| ID | Mode | Scenario | Expected |
|---|---|---|---|
| CP01-T | A+I | native host-accessible UNC/mount, local path, unbound remote URI | accept supported host path, real capability failure explicit, no authority coercion/trust bypass; UNC actual runtime only if available |
| CP02-T | A+I | native URI roundtrip incl Windows drive case, UNC authority, POSIX backslash, symlink/identity, spaces/Unicode | correct provider/FS identity, no global case fold or stripping paths |
| CP03-T | A | host GOENV explicit/off/default, macOS config root and Windows/Linux variants | correct bounded pre-discovery, authoritative Go env after launcher, no custom precedence |
| CP04-T | A+I | actual native launcher/SDK validation, PATH and SDK-identifying Go env, empty PATH, unrelated install/cache directories, explicit + disk selection, suffix/permission/architecture/GUI parent env | only PATH/env candidates detected; no broad/default-location scans, no GOENV/cache discovery, no auto-download; manually added SDK works; invalid explicit selection diagnosed, no assumed install location/CPU |
| CP05-T | A+I | host vs cross-target build, actual runnable/native incompatible binary | no arbitrary build restriction, run eligibility based on actual capability/clear failure |
| CP06-T | A+I | Windows case-insensitive env keys vs POSIX, empty/unset/invalid, GOFLAGS/GOENV/proxy | consistent consumer env, no silent network changes or shell dependency |
| CP07-T | C | available Windows/Linux/macOS runners; available ARM/other architecture runners | record actual platform, compile/pure/CLI/runtime evidence separately; no false all-host PASS |

## W21 — Release gates

| ID | Mode | Scenario | Expected |
|---|---|---|---|
| I21-01 | A+C | existing goProductChecks + added checks, build exact SDK/Java, XML/resources, package artifact | clean actual CI and regression suite; skipped tests named/reason |
| I21-02 | C | patch replay from exact base, git diff --check, tree match, ZIP integrity/version | clean independent replay; no research branch merge or probe instrumentation shipped |
| I21-03 | I | integrated target OpenIDE runtime on Windows, complete mandatory UI/core cases | actual user acceptance evidence; failures fixed then retest |
| I21-04 | V | approved icon sheet actual render and Classic default styles | user confirms real appearance, explicit historical palette approximation if any |
| I21-05 | A+C+I | leak/resource/network/remote boundaries, docs and scope review | no hidden download, no secret logs, no new debugger/remote/contextual/runner scope, all limitations recorded |

## Execution plan / division of work

Assistant: implement, automated checks, exact patch/zip and CI diagnosis, prepare disposable fixtures and concise runtime instructions, analyze logs, maintain existing documentation. User: push patch via CI, install artifact, perform target runtime checks and approve visual result; not asked to reverse engineer platform. Reuse probe fixtures where safe without shipping probe code. Runtime sequence after implementation: (1) core & lifecycle G/L including airgap; (2) wizard and seven pages P15/P16 including cancel; (3) run configurations C18; (4) visual/presentation/diagnostic P17/D25/D26; (5) final smoke and re-open. If integration build too large, internal checkpoints may be compiled/tested without marking separate feature release accepted. No mandatory extra probe. Preserve prior accepted D06 intermittent completion as regression observation; no speculative fix.

Coverage status at F: Windows target runtime evidence exists only for baseline/probe, not new implementation; Linux CLI C experiments Go 1.23.2; macOS/other arches not runtime verified. Current target SDK build and full product CI not run in F (no product changes). Cross-platform test availability must be recorded in final acceptance. Elevation requires separate agreement and is not approved scope. Conditional unsupported options, actual historical palette gaps, and unresolved API alternatives must be explicit, not disguised as PASS. All mandatory IDs must pass or have an explicit user-approved deviation before release acceptance.
