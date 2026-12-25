"""Check actual compiler output and packaged plugin descriptors, without starting an IDE."""
import argparse
import sys
from collections import Counter
import io
from pathlib import Path
import re
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[2]
PLUGIN_IDS = {'go': 'io.github.lampatorsherov.go.tools', 'remote': 'io.github.lampatorsherov.openide.tools.remote'}
TASKS = {
    'plugins': ('go-tools:compileKotlin', 'go-tools:compileProductChecksKotlin', 'go-tools:goProductChecks',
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


def check_log(kind, content, *, windows=False):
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
    required = ['Go lint structured replacement guards and 10000 issues PASS',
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
                'Go DAP advanced breakpoints and assignment PASS', 'Go DAP framing and debug selection PASS', 'R28 D26-03 diagnostic grouping and deterministic ordering PASS']
    if kind == 'plugins':
        required.append('Go coverage SDK ProjectData and gutter line mapping PASS')
    if kind == 'host':
        required.append('Go lint disabled and unavailable PASS')
        comparison = ('Go lint real CLI comparison and file preservation PASS',
                      'Go lint real CLI comparison SKIP (golangci-lint unavailable)',
                      'Go lint real CLI comparison SKIP (unsupported CLI capabilities)')
        if sum(lines.count(marker) for marker in comparison) != 1:
            raise ValueError('Missing or duplicate optional golangci-lint comparison outcome')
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
        required.append('Go coverage real race test and build atomic PASS')
        required += ['Go coverage test and build CLI checks PASS', 'Go coverage replace and workspace vendor checks PASS']
        required += ['Real Go debug corpus replay PASS', 'Go real Delve DAP main PASS', 'Go real Delve DAP test PASS']
        linux_marker = 'Go real Delve Linux watchpoint and core PASS'
        windows_marker = 'Go real Delve Windows watchpoint exclusion PASS'
        required.append(windows_marker if windows else linux_marker)
        if (linux_marker if windows else windows_marker) in lines:
            raise ValueError('Delve host evidence belongs to a different platform')
        required += ['Go real Delve frames, steps and logpoint PASS',
                     'Go real Delve instruction and platform watchpoint PASS',
                     'Go real Delve panic and fatal filters PASS',
                     'Go real Delve PID detach PASS',
                     'Go real Delve headless reconnect and paths PASS',
                     'Go real Delve adapter loss PASS',
                     'Go real Delve pause and stop PASS']
        required += [f'R28 CP03-T {case} PASS' for case in
                     ('default', 'empty', 'config-override', 'explicit-absolute', 'explicit-relative', 'off', 'authoritative GOENV')]
        required.append('R28 I32 real Go ancestor workspace lookup identity PASS')
    for marker in required:
        if lines.count(marker) != 1:
            raise ValueError('Missing or duplicate R28 evidence: ' + marker)
    by_format = {'plain': Counter(), 'problem': Counter()}
    for style, number, location, message in compiler_warnings(lines):
        match = GO_SOURCE.search(location.replace(chr(92), '/'))
        if kind != 'plugins' or not match:
            raise ValueError(f'Unexpected Kotlin warning on line {number}')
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


def check_plugin(folder, expected):
    archives = list(folder.glob('*.zip'))
    if len(archives) != 1:
        raise ValueError(f'Expected one distribution in {folder}, got {len(archives)}')
    return check_archive(archives[0], expected)


def check_archive(archive, expected):
    descriptors = []
    classes = set()
    with zipfile.ZipFile(archive) as package:
        if package.testzip() is not None:
            raise ValueError('Corrupt distribution for ' + expected)
        for entry in package.namelist():
            if not re.fullmatch(r'[^/]+/lib/[^/]+\.jar', entry):
                continue
            with zipfile.ZipFile(io.BytesIO(package.read(entry))) as jar:
                classes.update(n for n in jar.namelist() if n.endswith('.class'))
                if 'META-INF/plugin.xml' in jar.namelist():
                    descriptors.append(ET.fromstring(jar.read('META-INF/plugin.xml')))
    if len(descriptors) != 1 or descriptors[0].findtext('id') != expected:
        raise ValueError('Missing, duplicate or wrong plugin descriptor: ' + expected)
    actions = [item.get('class') for item in descriptors[0].iter('action') if item.get('class')]
    if not actions or any(name.replace('.', '/') + '.class' not in classes for name in actions):
        raise ValueError('Missing action implementation: ' + expected)


    if expected == PLUGIN_IDS['go']:
        namespace = 'io/github/lampatorsherov/openide/tools/go/'
        plugin = descriptors[0]
        if 'com.intellij.modules.xdebugger' not in {item.text for item in plugin.findall('depends')}:
            raise ValueError('Missing XDebugger dependency')
        for tag, name in [('programRunner', 'GoDebugRunner'), *[('xdebugger.breakpointType', f'Go{kind}BreakpointType') for kind in ('Line', 'Function', 'Instruction', 'Panic', 'Throw')]]:
            registered = [item.get('implementation') for item in plugin.findall('extensions/' + tag)]
            if registered.count(namespace.replace('/', '.') + name) != 1 or namespace + name + '.class' not in classes:
                raise ValueError('Missing or duplicate Go Debug registration: ' + name)
        engineering = {'GoBuildUiProbe', 'GoPlatformProbe', 'GoEngineeringProbe', 'GoRelationsProbe',
                       'GoRunProbe', 'GoRunProbeType', 'LocalToolProbe'}
        forbidden = []
        for entry in classes:
            if not entry.startswith(namespace):
                continue
            name = entry.rsplit('/', 1)[-1].removesuffix('.class').split('$', 1)[0].removesuffix('Kt')
            if name in engineering or name.startswith(('GoAcceptance', 'GoNativeAudit')) or name.endswith('Checks'):
                forbidden.append(entry)
        if forbidden:
            raise ValueError('Engineering/test classes in production Go Tools: ' + ', '.join(sorted(forbidden)))
        if any('Engineering Diagnostics' in (item.get('text') or '') for item in descriptors[0].iter('group')):
            raise ValueError('Engineering menu in production Go Tools')
    return descriptors[0]


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('kind', choices=TASKS)
    parser.add_argument('log', type=Path)
    args = parser.parse_args()
    warnings = check_log(args.kind, args.log.read_text(encoding='utf-8-sig', errors='replace'), windows=sys.platform == 'win32')
    print('Kotlin warnings at pinned API boundaries:', sum(warnings.values()))
    if args.kind == 'plugins':
        for module, plugin_id in PLUGIN_IDS.items():
            check_plugin(ROOT / 'plugins' / module / 'build' / 'distributions', plugin_id)
            print('Checked distribution:', plugin_id)
