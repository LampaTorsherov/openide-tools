"""Check actual compiler output and packaged plugin descriptors, without starting an IDE."""
import argparse
import sys
from collections import Counter
import io
from pathlib import Path
import re
import xml.etree.ElementTree as ET
import zipfile

import go_contract

ROOT = Path(__file__).resolve().parents[2]
PLUGIN_IDS = {'go': go_contract.GO_ID, 'remote': 'io.github.lampatorsherov.openide.tools.remote'}
TASKS = {
    'plugins': ('go-tools:compileKotlin', 'go-tools:compileAcceptanceChecksKotlin',
                'go-tools:compileProductChecksKotlin', 'go-tools:goProductChecks', 'go-tools:goGraphReference',
                'remote-tools:compileKotlin', 'go-tools:buildPlugin', 'remote-tools:buildPlugin'),
    'host': ('compileKotlin', 'run', 'cliGoFoundationChecks', 'cliGoNewProjectChecks', 'cliGoWorkspaceChecks', 'cliGoCoverageChecks', 'cliGoPprofChecks', 'cliGoTraceChecks', 'cliGoOptimizationChecks', 'cliGoGoplsSchemaChecks', 'cliGoLintChecks'),
}
# Accepted only on IC-263.7307.200.5. Keep warnings visible. See docs/API_AUDIT.md.
BOUNDARIES = {
    ('GoLifecycleCoordinator.kt', 'visibility'): 2,
    ('GoNewProjectWizard.kt', 'visibility'): 1,
    ('GoProjectModel.kt', 'open-project-copy'): 1,
}


GO_SOURCE = re.compile(r'(?:^|/)plugins/go/src/main/kotlin/io/github/lampatorsherov/openide/tools/go/'
                       r'([^/]+\.kt)(?::| line )(\d+)')
OPEN_COPY = re.compile(r"'fun copy\(forceOpenInNewFrame: Boolean.*\): OpenProjectTask' is deprecated\.")


def compiler_warnings(lines):
    """Gradle --warning-mode=all can render a Kotlin diagnostic as a Problems block."""
    for index, line in enumerate(lines):
        if line.startswith('w:'):
            match = re.match(r'w: (.+\.kt:\d+):\d+ (.*)', line)
            if not match:
                raise ValueError(f'Unmapped Kotlin warning on line {index + 1}')
            yield 'plain', index + 1, *match.groups()
        elif line.startswith('Problem found:') and '(id: kotlin:compiler:warning:' in line:
            parts = []
            for item in lines[index + 1:index + 17]:
                if item.startswith('Location:'):
                    yield 'problem', index + 1, item.removeprefix('Location:').strip(), ' '.join(parts)
                    break
                if item.startswith(('Problem found:', '> Task ', 'w:')):
                    raise ValueError(f'Missing Kotlin warning location on line {index + 1}')
                if item and item != 'Kotlin compiler warning':
                    parts.append(item)
            else:
                raise ValueError(f'Missing Kotlin warning location on line {index + 1}')


def check_log(kind, content, *, windows=False, lint_version=None, require_lint=False):
    lines = [line.strip() for line in content.splitlines()]
    if not any(line.startswith('BUILD SUCCESSFUL') for line in lines) or any('BUILD FAILED' in s for s in lines):
        raise ValueError('Missing successful Gradle result')
    for task in TASKS[kind]:
        token = '> Task :' + task
        if token not in lines or any(s.startswith(token + ' ') for s in lines):
            raise ValueError('Missing, failed or skipped Gradle task: ' + task)
    if kind == 'host' and 'Go Delve native executable fixtures PASS (not real dlv)' not in lines:
        raise ValueError('Native Delve fixture did not run')
    # D4 includes a stalled and a lost loopback connection.
    required = ['B5.4 lint selection, CPU limits and file priority PASS',
                'Go lint structured replacement guards and 10000 issues PASS',
                'Go lint byte offsets, ranges and source identity PASS',
                'Go lint report integrity, limits and cancellation PASS',
                'Go gopls schema and analyzer drafts PASS',
                'Go gopls analyzer inheritance, sources and state filters PASS',
                'Go gopls typed options, policy and JSON exchange PASS',
                'Go pprof binary profiles and flags PASS',
                'Go optimization flags and source mapping PASS',
                'Go optimization inlining identity and call count PASS',
                'Go optimization assembly indexing, positions and limits PASS',
                'Go trace timeline bounds, filtering, selection index and cancellation PASS',
                'Go coverage profile and source checks PASS',
                'Go coverage visualization, functions, statement totals and block navigation PASS',
                'Go coverage history, filters, settings, export and comparison PASS',
                'Go coverage bounded profiles and cancellation PASS',
                'Go DAP attach, cancellation, console and editor checks PASS',
                'Go DAP registers, memory, disassembly and core guards PASS',
                'Go DAP advanced breakpoints and assignment PASS', 'Go DAP framing and debug selection PASS', 'R28 D26-03 diagnostic grouping and deterministic ordering PASS',
                'B3.3 first-match workspace projection 100 500 2000 PASS',
                'B4.1 wizard SDK controls narrow wide narrow PASS',
                'B4.3 selected observation values, masking and reasons PASS',
                'B4.4 flame occurrence and zoom bounds PASS',
                'B4.4 trace lane, range and dense event selection PASS',
                'B4.2 wizard field errors and destination recheck PASS',
                'B3.5 native paths, providers and environment PASS',
                'B3.2 external editable directories and bounded active workspace probes PASS',
                'B3.1 complete Go versions and workspace diagnostic grouping PASS']
    if kind == 'plugins':
        required.append('Go coverage SDK ProjectData and gutter line mapping PASS')
    if kind == 'host':
        host = 'WINDOWS' if windows else 'UNIX'
        capabilities = [line for line in lines if line.startswith('B3.5 host=')]
        if len(capabilities) != 1 or not re.fullmatch(
                f'B3.5 host={host} caseSensitive=(true|false) symlink=(true|false) UNC=lexical', capabilities[0]):
            raise ValueError('Missing, duplicate or mismatched B3.5 filesystem capabilities')
        native, foreign = ('windows', 'linux') if windows else ('linux', 'windows')
        cross = [line for line in lines if line.startswith('B3.5 native=')]
        if len(cross) != 1 or not re.fullmatch(f'B3.5 native={native}/[a-z0-9_]+ build-only={foreign}/amd64 PASS', cross[0]):
            raise ValueError('Wrong or missing B3.5 cross-build evidence')
        required.append('Real Go build + owned executable, separate cwd, quoted/empty argv, env, exit status PASS')
        required.append('Real Go build-only cross target library artifact PASS')
        required.append('Go Foundation real local SDK and explicit tool validation PASS')
        required.append('Go lint disabled and unavailable PASS')
        comparison = ('Go lint real CLI comparison and file preservation PASS',
                      'Go lint real CLI comparison SKIP (golangci-lint unavailable)',
                      'Go lint real CLI comparison SKIP (unsupported CLI capabilities)')
        if sum(lines.count(marker) for marker in comparison) != 1:
            raise ValueError('Missing or duplicate optional golangci-lint comparison outcome')
        live = lines.count(comparison[0])
        probes = [line for line in lines if line.startswith('B5.2 lint=')]
        if len(probes) != live or lines.count('B5.2 local replace and independent JSON PASS') != live:
            raise ValueError('Missing or inconsistent live lint evidence')
        controls = [line for line in lines if line.startswith('B5.4 controls ')]
        if len(controls) != live:
            raise ValueError('Missing or inconsistent B5.4 control evidence')
        if live:
            match = re.fullmatch(r'B5\.4 controls rules=([1-9]\d{0,3}) only=govet CPUs=2 fileWins=true '
                                 r'diff=(true|false) stdin=(true|false)', controls[0])
            skipped = controls[0] == 'B5.4 controls SKIP (unsupported CLI capabilities)'
            if skipped and (require_lint or lint_version is not None):
                raise ValueError('Missing live B5.4 controls for provisioned CLI')
            if not skipped and (not match or not 2 <= int(match[1]) <= 1024):
                raise ValueError('Invalid B5.4 CLI controls')
        if require_lint and not live:
            raise ValueError('Missing live lint run for release verification')
        if lint_version is not None and (not live or not re.fullmatch(r'\d+\.\d+\.\d+', lint_version)):
            raise ValueError('Host CI requires the provisioned golangci-lint release')
        if live:
            probe = re.fullmatch(r'B5\.2 lint=(unknown|\d+\.\d+(?:\.\d+)?) config-json=true run-json=true '
                                 r'abs=true no-fix=true outputOverrides=[1-9]\d*', probes[0])
            if not probe or (require_lint and probe[1] == 'unknown') or (lint_version is not None and probe[1] != lint_version):
                raise ValueError('Unexpected golangci-lint version or capabilities')
        workspace = 'Go lint workspace, module CLI equivalence, test package, partial failure and scoped replacement PASS'
        if lines.count(workspace) != lines.count(comparison[0]):
            raise ValueError('Missing or inconsistent golangci-lint workspace comparison')
        fixes = ('Go lint offline local dependency, real suggestion and clean recheck PASS',
                 'Go lint offline local dependency PASS, structured suggestion SKIP (diagnostic only)')
        if sum(lines.count(key) for key in fixes) != lines.count(comparison[0]):
            raise ValueError('Missing or inconsistent golangci-lint suggestion outcome')
        required.append('Go gopls CLI schema, defaults, invalidation and cancellation PASS')
        required.append('Go optimization CLI escape, flow, isolation, limits and cancellation PASS')
        required.append('Go optimization CLI inlining decisions, calls, context and navigation PASS')
        required.append('Go optimization assembly CLI listing, objdump, inlining and stale inputs PASS')
        required.append('Go trace timeline SDK wait, wake, GC, STW and region PASS')
        required.append('Go trace net, sync, syscall, sched CLI totals, comparison, restart and history PASS')
        required.append('Go trace test/files, benchmark, failure, application, import/export, cancellation and diagnostics passed')
        required.append('Go pprof real CPU, memory, block, mutex and goroutine profiles PASS')
        required += ['Go coverage execution: selected files, subtest, benchmark, corpus, failure, coverpkg, stdin and exit PASS']
        required.append('Go coverage original and combined profiles, Go CLI and HTML PASS')
        required.append('B8 Go parallel builds and stale output isolation PASS')
        required.append('B8 Go selected files, missing helper, package, coverage, debug binary and generate PASS')
        required.append('Go coverage real race test and build atomic PASS')
        required += ['Go coverage test and build CLI checks PASS', 'Go coverage replace and workspace vendor checks PASS']
        required += ['Real Go debug corpus replay PASS', 'Go real Delve DAP main PASS', 'Go real Delve DAP test PASS']
        linux_marker = 'Go real Delve Linux watchpoint and core PASS'
        windows_marker = 'Go real Delve Windows watchpoint exclusion PASS'
        required.append(windows_marker if windows else linux_marker)
        if (linux_marker if windows else windows_marker) in lines:
            raise ValueError('Delve host evidence belongs to a different platform')
        required.append('Go real Delve pprof label PASS')
        required += ['Go real Delve frames, steps and logpoint PASS',
                     'Go real Delve instruction and platform watchpoint PASS',
                     'Go real Delve panic and fatal filters PASS',
                     'Go real Delve PID detach PASS',
                     'Go real Delve headless reconnect and paths PASS',
                     'Go real Delve adapter loss PASS',
                     'Go real Delve pause and stop PASS']
        required += [f'R28 CP03-T {case} PASS' for case in
                     ('default', 'empty', 'config-override', 'explicit-absolute', 'explicit-relative', 'off', 'authoritative GOENV')]
        required.append('B3.1 real Go toolchain diagnostics and recovery PASS')
        required.append('R28 I32 real Go ancestor workspace lookup identity PASS')
    for marker in required:
        if lines.count(marker) != 1:
            raise ValueError('Missing or duplicate R28 evidence: ' + marker)
    by_format = {'plain': Counter(), 'problem': Counter()}
    for style, number, location, message in compiler_warnings(lines):
        match = GO_SOURCE.search(location.replace(chr(92), '/'))
        if kind != 'plugins' or not match:
            site = location.replace(chr(92), '/').rsplit('/', 1)[-1]
            raise ValueError(f'Unexpected Kotlin warning on line {number} ({site}): {message}')
        name, row = match.groups()
        if message.startswith("Suppression of error 'INVISIBLE_REFERENCE'"):
            category = 'visibility'
        elif OPEN_COPY.match(message):
            category = 'open-project-copy'
        else:
            raise ValueError(f'Unexpected Kotlin warning in {name} on line {number}')
        by_format[style][name, category, row] += 1
    # The same site can appear in both formats. Keep duplicates within each format.
    observed = Counter()
    for (name, category, _), count in (by_format['plain'] | by_format['problem']).items():
        observed[name, category] += count
        if observed[name, category] > BOUNDARIES.get((name, category), 0):
            raise ValueError(f'New {category} warning in {name}')
    return observed


MODULE_ROOT = 'io/github/lampatorsherov/openide/tools/'
JGRAPHX = 'jgraphx-4.2.2.jar'
GRAPH_CLASSES = {'com/mxgraph/' + name + '.class' for name in (
    'layout/hierarchical/mxHierarchicalLayout', 'model/mxCell', 'swing/mxGraphComponent', 'view/mxGraph')}
GO_ENGINEERING = {'GoBuildUiProbe', 'GoPlatformProbe', 'GoEngineeringProbe', 'GoRelationsProbe',
                  'GoRunProbe', 'GoRunProbeType', 'LocalToolProbe'}
REMOTE_ACTIONS = {'OpenIDETools.Remote' + name: MODULE_ROOT.replace('/', '.') + 'remote.Remote' + name
                  for name in ('PlatformProbe', 'EngineeringProbe')}


def compare_outputs(classes_dir, packaged, libraries, required):
    # Bytecode can be instrumented by the platform plugin. Compare JVM entry names,
    # including Kotlin file facades and nested classes, without rewriting either set.
    compiled = {}
    for folder in classes_dir.glob('*/*'):
        if folder.is_dir():
            compiled.setdefault(folder.name, set()).update(
                path.relative_to(folder).as_posix() for path in folder.rglob('*.class'))
    for name in ('main', *required):
        if not compiled.get(name):
            raise ValueError(f'Missing compiled classes: {classes_dir}/*/{name}')
    main = compiled.pop('main')
    for source, entries in compiled.items():
        leaked = entries & (packaged | libraries)
        if leaked:
            raise ValueError(f'{source} classes in distribution: {sorted(leaked)[:10]}')
    if main != packaged:
        raise ValueError(f'Production class mismatch: missing={sorted(main - packaged)[:10]}, '
                         f'unexpected={sorted(packaged - main)[:10]}')
    others = ', '.join(f'{key} ({len(value)})' for key, value in sorted(compiled.items()))
    print(f'Checked {len(main)} production classes' + (' against ' + others if others else ''))


def check_notices(jar, module):
    files = {'META-INF/LICENSE.md': ROOT / 'LICENSE.md'}
    if module == 'go':
        for name in ('META-INF/licenses/jgraphx.txt', 'icons/NOTICE.txt'):
            files[name] = ROOT / 'plugins/go/src/main/resources' / name
    for name, source in files.items():
        original = source.read_bytes()
        if name == 'META-INF/LICENSE.md' and b'Roman Bakaldin' not in original:
            raise ValueError('Missing Roman Bakaldin attribution in checkout license')
        if not original or name not in jar.namelist() or jar.read(name) != original:
            raise ValueError(f'{module}: missing or changed {name} in plugin descriptor JAR')


def forbidden_class(entry):
    name = entry.rsplit('/', 1)[-1].removesuffix('.class').split('$', 1)[0].removesuffix('Kt')
    return (name in GO_ENGINEERING or name in {'GoMixedNativeAuditTest', 'GoCoverageProjectionTest'}
            or name.startswith(('GoAcceptance', 'GoNativeAudit')) or name.endswith(('Checks', 'Fixture', 'Fixtures')))


def check_go(plugin, classes):
    namespace = MODULE_ROOT + 'go/'
    for tag, name in [('programRunner', 'GoDebugRunner'), *[('xdebugger.breakpointType', f'Go{kind}BreakpointType')
                      for kind in ('Line', 'Function', 'Instruction', 'Panic', 'Throw')]]:
        registered = [item.get('implementation') for group in plugin.findall('extensions')
                      if group.get('defaultExtensionNs') == 'com.intellij' for item in group.findall(tag)]
        if registered.count(namespace.replace('/', '.') + name) != 1 or namespace + name + '.class' not in classes:
            raise ValueError('Missing or duplicate Go Debug registration: ' + name)
    for item in plugin.iter():
        if item.tag in ('action', 'group'):
            action = item.get('id', '').rsplit('.', 1)[-1]
            if action in GO_ENGINEERING or 'Engineering Diagnostics' in item.get('text', ''):
                raise ValueError('Engineering menu or action in production Go Tools')


def check_plugin(folder, expected, *, build_dir=None):
    archives = list(folder.glob('*.zip'))
    if len(archives) != 1:
        raise ValueError(f'Expected one distribution in {folder}, got {len(archives)}')
    return check_archive(archives[0], expected, build_dir=build_dir)


def members(package):
    files = [item.filename for item in package.infolist() if not item.is_dir()]
    if len(files) != len(set(files)):
        raise ValueError('Duplicate archive member')
    if any('\\' in name or set(name.split('/')) & {'', '.', '..'} for name in files):
        raise ValueError('Invalid archive member path')
    if package.testzip() is not None:
        raise ValueError('Corrupt archive member')
    return files


def check_archive(archive, expected, *, build_dir=None):
    try:
        with zipfile.ZipFile(archive) as package:
            return inspect_package(package, expected, build_dir)
    except (zipfile.BadZipFile, ET.ParseError, LookupError) as error:
        raise ValueError(f'Invalid distribution for {expected}: {error}') from error


def inspect_package(package, expected, build_dir):
    module = next((key for key, value in PLUGIN_IDS.items() if value == expected), None)
    owner = plugin = graph = None
    classes = set()
    libraries = set()
    for path in members(package):
        if module == 'go' and path.rsplit('/', 1)[-1] in go_contract.OPTIONAL.values():
            raise ValueError('Loose Go Tools conditional descriptor: ' + path)
        if path.endswith(('.class', '.zip')) or path.endswith('/META-INF/plugin.xml'):
            raise ValueError('Loose class, descriptor or nested ZIP: ' + path)
        if not path.endswith('.jar'):
            continue
        if path.endswith('/go-acceptance.jar'):
            raise ValueError('Acceptance companion in distribution: ' + path)
        if not re.fullmatch(r'[^/]+/lib/(?:modules/)?[^/]+\.jar', path):
            raise ValueError('Unexpected JAR path: ' + path)
        with zipfile.ZipFile(io.BytesIO(package.read(path))) as jar:
            names = members(jar)
            entries = {name for name in names if name.endswith('.class')}
            owned = {name for name in entries if MODULE_ROOT in name}
            if any(name.endswith(('.jar', '.zip')) for name in names):
                raise ValueError('Nested archive in ' + path)
            if 'META-INF/plugin.xml' in names:
                if owner is not None or path.count('/') != 2:
                    raise ValueError('Duplicate or misplaced plugin descriptor: ' + path)
                plugin = ET.fromstring(jar.read('META-INF/plugin.xml'))
                if plugin.findtext('id') != expected:
                    raise ValueError('Wrong plugin descriptor: ' + path)
                owner = path
                classes = entries
                if module:
                    check_notices(jar, module)
                    if any(not name.startswith(MODULE_ROOT + module + '/') for name in owned):
                        raise ValueError('Foreign project class in ' + path)
                    forbidden = sorted(name for name in entries if forbidden_class(name))
                    if forbidden:
                        raise ValueError('Engineering/test classes in ' + path + ': ' + ', '.join(forbidden[:10]))
                    if module == 'go':
                        check_go(plugin, classes)
                        go_contract.check_jar(plugin, jar, classes)
            else:
                if module == 'go' and any('META-INF/' + f in names for f in go_contract.OPTIONAL.values()):
                    raise ValueError('Conditional descriptor outside Go Tools JAR: ' + path)
                if owned:
                    raise ValueError('Project classes outside plugin descriptor JAR: ' + path)
                libraries.update(entries)
            if module == 'go' and (path.rsplit('/', 1)[-1].lower().startswith('jgraphx') or entries & GRAPH_CLASSES):
                if graph or not path.endswith('/' + JGRAPHX) or not GRAPH_CLASSES <= entries:
                    raise ValueError('Invalid or duplicate JGraphX dependency: ' + path)
                graph = path
    if owner is None:
        raise ValueError('Missing plugin descriptor: ' + expected)
    actions = [item for item in plugin.iter('action') if item.get('class')]
    if not actions or any(item.get('class').replace('.', '/') + '.class' not in classes for item in actions):
        raise ValueError('Missing action implementation: ' + expected)
    if module == 'go':
        if graph != owner.rsplit('/', 1)[0] + '/' + JGRAPHX:
            raise ValueError('Missing ' + JGRAPHX)
        if build_dir is not None:
            reference = build_dir / 'packaging-reference' / JGRAPHX
            if not reference.is_file() or package.read(graph) != reference.read_bytes():
                raise ValueError('JGraphX does not match the resolved compile dependency')
    elif module == 'remote':
        if (len(actions) != len(REMOTE_ACTIONS) or {a.get('id'): a.get('class') for a in actions} != REMOTE_ACTIONS
                or 'com.intellij.modules.platform' not in {d.text for d in plugin.findall('depends')}):
            raise ValueError('Wrong Remote Tools platform dependency or diagnostic actions')
    if build_dir is not None:
        compare_outputs(build_dir / 'classes', classes, libraries, ('productChecks',) if module == 'go' else ())
    return plugin


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('kind', choices=TASKS)
    parser.add_argument('log', type=Path)
    parser.add_argument('--lint-version')
    args = parser.parse_args()
    warnings = check_log(args.kind, args.log.read_text(encoding='utf-8-sig', errors='replace'), windows=sys.platform == 'win32',
                         lint_version=args.lint_version)
    print('Kotlin warnings at pinned API boundaries:', sum(warnings.values()))
    if args.kind == 'plugins':
        for module, plugin_id in PLUGIN_IDS.items():
            build = ROOT / 'plugins' / module / 'build'
            check_plugin(build / 'distributions', plugin_id, build_dir=build)
            print('Checked distribution:', plugin_id)
