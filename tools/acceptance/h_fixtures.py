"""Independent evidence contracts for R28-H, not original-case acceptance."""
import re
import json
from f2_fixtures import restart_fixture, valid_restart
from pathlib import PurePosixPath, PureWindowsPath

ROOT = 'I28-root-manifest-recovery'
MODULES = 'I29-independent-module-isolation'
BUILD = 'I30-build-targets'
TEST = 'I31-test-modes'
WORK = 'I32-above-root-workspace'
RECURSIVE = 'I33-recursive-test-targets'
OVERRIDES = 'I34-run-overrides-and-conflicts'
STOP = 'I35-native-runtime-stop'
BEFORE_FAILURE = 'I36-before-launch-failure-gates-parent'
LIFECYCLE = 'I37-native-lifecycle-restart'
PROXY = 'I38-local-proxy-vendor-modes'
MVS = 'I39-workspace-mvs-replacement'
MVS_PHASES = ('independent', 'workspace', 'replacement', 'drop-replacement', 'independent-restored',
              'independent-vendor', 'workspace-ignores-member-vendors', 'workspace-vendor',
              'workspace-vendor-removed', 'workspace-vendor-restored', 'independent-vendors-restored')
MVS_NAV_PHASES = ('workspace', 'independent-vendor', 'workspace-ignores-member-vendors', 'workspace-vendor', 'independent-vendors-restored')
MVS_DECLARATION = len('package dep\nfunc ')
MVS_MARKERS = ('R28_MVS_0', 'R28_MVS_1', 'R28_MVS_2', 'R28_MEMBER_A', 'R28_MEMBER_B', 'R28_WORK_VENDOR')
PROXY_RUNS = ('proxy-mod', 'offline-readonly', 'vendor-empty-cache', 'auto-recovered', 'mod-bypass', 'auto-renamed', 'auto-restored', 'auto-metadata-repaired', 'auto-deleted', 'auto-recreated')
MAIN_DECLARATION = len('package main\n\nimport (\n    "encoding/json"\n    "fmt"\n    "os"\n)\n\nfunc ')
RECURSIVE_PHASES = ('root-package', 'child-package', 'recursive-directory', 'child-directory')
RUN_PHASES = {RECURSIVE: RECURSIVE_PHASES, OVERRIDES: ('secondary', 'goflags-conflict'), STOP: ('stop',)}
REJECTIONS = {
    'empty-target': 'Enter a Go target',
    'owned-output': 'conflicts with an execution-owned option',
    'resolution-flags': 'Set resolution flags',
    'test-files': 'Select only _test.go files',
    'owned-test-mode': 'conflicts with an execution-owned option',
}
SCREENSHOTS = {
    ROOT: ('root-completed', 'subdir-completed', 'completed'),
    MODULES: ('primary-completed', 'completed'),
    BUILD: ('file-completed', 'library-completed', 'multiple-completed', 'cross-completed', 'cross-rejected-completed', 'completed'),
    TEST: ('pattern-completed', 'benchmark-completed', 'fuzz-completed', 'completed'),
    WORK: ('completed',),
    RECURSIVE: tuple(p + '-completed' for p in RECURSIVE_PHASES) + ('completed',),
    OVERRIDES: ('secondary-completed', 'goflags-conflict-completed', 'completed'),
    STOP: ('running', 'stop-completed', 'completed'),
    BEFORE_FAILURE: ('completed',),
    LIFECYCLE: ('startup-test-gutter', 'completed'),
    PROXY: tuple(p + '-completed' for p in PROXY_RUNS) + ('inconsistent-vendor-completed', 'completed'),
    MVS: ('selected-version-a-navigation', 'stop-download-completed', 'GoDependencyVersions-version',
          'Download-Go-Dependencies-confirm', 'Verify-Go-Dependencies-confirm', 'Tidy-Go-Module-confirm',
          'Vendor-Go-Module-confirm', 'Sync-Go-Workspace-confirm', 'Vendor-Go-Workspace-confirm') +
         tuple(f'{p}-{c}-completed' for p in MVS_PHASES for c in ('a', 'b')) +
         tuple(f'{p}-{c}-navigation' for p in MVS_NAV_PHASES for c in ('a', 'b')) +
         tuple(f'{action}-{view}' for action in ('GoModGraph', 'GoWorkGraph')
               for view in ('diagram', 'direct', 'zoom-out', 'fit', 'before-search', 'search')) + ('completed',),
}


def same(value, expected):
    """Strict recursive comparison (True is not an exit code)."""
    if type(value) is not type(expected):
        return False
    if isinstance(expected, dict):
        return set(value) == set(expected) and all(same(value[k], v) for k, v in expected.items())
    if isinstance(expected, list):
        return len(value) == len(expected) and all(same(a, b) for a, b in zip(value, expected))
    return value == expected


def root_phases():
    return [dict(phase=phase, rootOwned=present, packages=['example.invalid/acceptance', 'example.invalid/acceptance/prepare'] if present else [],
                 status='RESOLVED', projection='CURRENT', current=True, manifestPresent=present)
            for phase, present in (('before', True), ('removed', False), ('restored', True))]


def module_phases():
    a, b, moved = 'r28-independent-a', 'r28-independent-b', 'r28-independent-moved'
    phases = []
    for phase, one, two, failed in (('added', a, b, False), ('failed', a, b, True), ('recovered', a, b, False),
                                    ('moved', moved, b, False), ('cleanup', None, None, False)):
        owners = {v: v for v in (one, two) if v is not None}
        contexts = {'project': 'RESOLVED', **{v: 'RESOLVED' for v in owners}}
        if failed:
            contexts[b] = 'STALE'
        phases.append(dict(phase=phase, status='PARTIAL' if failed else 'RESOLVED', contexts=contexts,
                           primaryPackage=True, workspaces=0, toolchainFailure=failed, owners=owners))
    return phases


def work_phases():
    return [dict(phase=phase, workspace=active, members=['project', 'r28-external-demand'] if active else ['project'],
                 effective=effective, manifestPresent=present, projection='CURRENT', externalPackage=active, lookupTracked=effective != 'off')
            for phase, active, present, effective in (('off', False, True, 'off'), ('auto', True, True, 'ANCESTOR'),
                ('explicit', True, True, 'ANCESTOR'), ('auto-again', True, True, 'ANCESTOR'), ('deleted', False, False, ''),
                ('restored', True, True, 'ANCESTOR'), ('off-again', False, True, 'off'), ('cleanup', False, False, 'off'))]


def projection_measurements():
    # Sample durations are for validator fixtures only. Live runs supply all timings.
    return [dict(members=n, comparisons=n * (n + 1) // 2, moduleReads=n, bindings=n, equal=True,
                 beforeEdtNs=100, beforeWriteNs=90, workerNs=50, afterEdtNs=30, afterWriteNs=20)
            for n in (100, 500, 2000)]


def work_inputs():
    member = 'r28-external-demand'
    other = 'r28-b32-other'
    prefix = 'example.invalid/r28-ancestor-member'
    def packages(child=None):
        result = [f'{prefix}={member}']
        if child:
            result.append(f'{prefix}/{child}={member}/{child}')
        return sorted(result)
    def pair(kind, old, new):
        return [f'before/VFile{kind}Event/{old}', f'after/VFile{kind}Event/{new}']
    pkg, renamed = f'{member}/pkg', f'{member}/renamed'
    outside, moved = f'{other}/renamed', f'{member}/nested/renamed'
    rows = []
    for phase, events, expected in (
            ('neighbor', pair('PropertyChange', f'{other}/old', f'{other}/new'), packages('pkg')),
            ('rename', pair('PropertyChange', pkg, renamed), packages('pkg')),
            ('rename-refresh', [], packages('renamed')),
            ('move-out', pair('Move', renamed, outside), packages()),
            ('move-in', pair('Move', outside, moved), packages('nested/renamed')),
            ('delete', pair('Delete', moved, moved), packages()),
            ('activation', [], ['example.invalid/b32-a=a']),
            ('activation-refresh', [], ['example.invalid/b32-b=b']),
            ('execution', [], ['example.invalid/b32-a=a']),
            ('manual', [], ['example.invalid/b32-b=b'])):
        stale = phase in ('rename', 'activation')
        before = 10 * len(rows)
        refresh = phase in ('rename-refresh', 'activation-refresh', 'manual')
        rows.append(dict(phase=phase, before=before, after=before + int(not refresh and phase != 'neighbor'),
                         automatic=not stale and not refresh, current=not stale, pending=False,
                         status='STALE' if stale else 'RESOLVED', projection='STALE' if stale else 'CURRENT',
                         packages=expected, events=events, sameStamp=phase in ('activation', 'execution', 'manual')))
    return rows


def proxy_fixture():
    phases = []
    for phase, mode, proxy, cache, source, present in (
            ('proxy-mod', 'MOD', 'FILE', 'cache', 'CACHE', False),
            ('offline-readonly', 'READONLY', 'off', 'cache', 'CACHE', False),
            ('vendor-empty-cache', 'VENDOR', 'off', 'offline-cache', 'VENDOR', True),
            ('auto-vendor', 'AUTO', 'off', 'offline-cache', 'VENDOR', True),
            ('auto-recovered', 'AUTO', 'off', 'offline-cache', 'VENDOR', True),
            ('mod-bypass', 'MOD', 'off', 'cache', 'CACHE', True),
            ('auto-existing', 'AUTO', 'off', 'cache', 'VENDOR', True),
            ('auto-renamed', 'AUTO', 'off', 'cache', 'CACHE', False),
            ('auto-restored', 'AUTO', 'off', 'cache', 'VENDOR', True),
            ('auto-metadata-repaired', 'AUTO', 'off', 'cache', 'VENDOR', True),
            ('auto-deleted', 'AUTO', 'off', 'cache', 'CACHE', False),
            ('auto-recreated', 'AUTO', 'off', 'cache', 'VENDOR', True)):
        phases.append(dict(phase=phase, mode=mode, proxy=proxy, cache=cache, source=source,
                           archivePresent=cache == 'cache', version='v1.0.0', rootMatches=True,
                           vendorActive=source == 'VENDOR', vendorPresent=present, status='RESOLVED', projection='CURRENT'))
    return dict(phases=phases, executions=[dict(phase=row['phase'], exit=0, marker='R28_PROXY_' + row['source'])
                 for row in phases if row['phase'] in PROXY_RUNS],
                offlineMiss=dict(status='PARTIAL', primaryStatus='RESOLVED', consumerStatus='FAILED',
                                 vendorPresent=True, archivePresent=False, cause='PROXY_OFF', exitCodes=[1]),
                vendorFailure=dict(status='PARTIAL', primaryStatus='RESOLVED', consumerStatus='FAILED', cause='VENDOR',
                                   subtype='VENDOR_INCONSISTENT', exitCodes=[1], cachePresent=True, vendorPresent=True,
                                   metadataUnchanged=True, sourceUnchanged=True, runExit=1, runtimeMarker=False, filesUnchanged=True),
                coldCache=dict(archivePresent=False, modulePresent=False), projectRestored=True, consumerRemoved=True)


MODULE = 'example.invalid/r28-mvs-dep'
NATIVE = 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'


def maintenance_fixture(run_id):
    def command(action, profile, code=0, marker=False):
        return dict(id=action, profile=profile, exit=code, handler=NATIVE, consoleMarker=marker,
                    manifest='go.work' if action.startswith('GoWork') else 'r28-mvs-a/go.mod', confirmed=True)

    def diagram(action, members):
        return dict(id=action, view='diagram', roots=['example.invalid/r28-mvs-' + x for x in members],
                    nodes=4, edges=3, observedEdge=True)

    return dict(runId=run_id, actions=[
        command('GoModDownload', 'Download Go Dependencies'),
        command('GoModVerify', 'Verify Go Dependencies', marker=True),
        diagram('GoModGraph', 'a'), command('GoModTidy', 'Tidy Go Module'),
        command('GoDependencyVersions', f'Go Get: {MODULE}@v1.2.0'),
        command('GoModVendor', 'Vendor Go Module'),
        command('GoModVendor', 'Vendor Go Module', 1, True),
        command('GoWorkSync', 'Sync Go Workspace'), diagram('GoWorkGraph', 'ab'),
        command('GoWorkVendor', 'Vendor Go Workspace')],
        selectedVersion='v1.2.0', dependencyManifestOpened=True, workspaceSynced=True, primaryUnchanged=True,
        requirements=[MODULE+'@v1.0.0', MODULE+'@v1.1.0'], mvs='v1.1.0',
        stopped=dict(request='example.invalid/b35-stop@v1.0.0', exit=143, before=1, after=2,
                     disconnected=True, resolved='RESOLVED', projection='CURRENT'))


def valid_maintenance(directory, run_id):
    data = json.loads((directory / f'{MVS}-module-actions.json').read_text(encoding='utf-8'))
    trace = json.loads((directory / f'{MVS}-stop-download.json').read_text(encoding='utf-8'))
    expected = maintenance_fixture(run_id)
    if not isinstance(data, dict) or not isinstance(trace, dict) or not isinstance(data.get('stopped'), dict):
        return False
    stop = data['stopped']
    if (any(type(stop.get(k)) is not int for k in ('exit', 'before', 'after'))
            or stop['exit'] == 0 or not 0 <= stop['before'] < stop['after']
            or trace.get('runId') != run_id or trace.get('kind') != 'TOOL' or trace.get('handler') != NATIVE
            or not same(trace.get('exitCode'), stop['exit']) or trace.get('beforeLaunchRequested') is not False):
        return False
    expected['stopped'].update({k: stop[k] for k in ('exit', 'before', 'after')})
    if not isinstance(data.get('actions'), list):
        return False
    for row, want in zip(data['actions'], expected['actions']):
        if 'roots' in want:
            if (not isinstance(row, dict) or not isinstance(row.get('roots'), list)
                    or not all(isinstance(x, str) for x in row['roots']) or sorted(row['roots']) != want['roots']
                    or any(type(row.get(k)) is not int or row[k] < 1 for k in ('nodes', 'edges'))
                    or row['nodes'] <= len(row['roots'])):
                return False
            want.update({k: row[k] for k in ('roots', 'nodes', 'edges')})
    return same(data, expected)


def mvs_fixture():
    versions = ('v1.0.0', 'v1.1.0', 'v1.2.0')
    phases, executions, navigations = [], [], []
    for phase, active, indexes, scope, retained in zip(
            MVS_PHASES, (False, True, True, True, False, False, True, True, True, True, False),
            ((0, 1), (1, 1), (2, 2), (1, 1), (0, 1), (0, 1), (1, 1), (1, 1), (1, 1), (1, 1), (0, 1)),
            ('NONE', 'NONE', 'NONE', 'NONE', 'NONE', 'MEMBER', 'NONE', 'WORKSPACE', 'NONE', 'WORKSPACE', 'MEMBER'),
            (False,) * 5 + (True,) * 6):
        bindings = []
        for consumer, index in zip(('a', 'b'), indexes):
            bindings.append(dict(consumer='r28-mvs-' + consumer, selected=versions[1 if phase == 'replacement' else index],
                                 replacement=versions[2] if phase == 'replacement' else '', physicalVersion=versions[index],
                                 source='CACHE' if scope == 'NONE' else 'VENDOR', rootMatches=True))
            marker = (f'R28_MEMBER_{consumer.upper()}' if scope == 'MEMBER' else 'R28_WORK_VENDOR'
                      if scope == 'WORKSPACE' else f'R28_MVS_{index}')
            executions.append(dict(phase=f'{phase}-{consumer}', exit=0, marker=marker))
            if phase in MVS_NAV_PHASES:
                module = 'example.invalid/r28-mvs-dep'
                directory = f'project/r28-mvs-{consumer}'
                target = (f'{directory}/vendor/{module}/dep.go' if scope == 'MEMBER' else
                          f'project/vendor/{module}/dep.go' if scope == 'WORKSPACE' else
                          f'r28-mvs-fixture/cache/{module}@{versions[index]}/dep.go')
                navigations.append(dict(phase=f'{phase}-{consumer}', action='GotoDeclaration',
                    consumer=directory + '/main.go', target=target, caret=MVS_DECLARATION,
                    declaration=MVS_DECLARATION, marker=marker,
                    libraryLabel=f"{module}@{versions[index]}" + (" [vendor: workspace]" if scope == "WORKSPACE" else " [vendor]" if scope == "MEMBER" else "")))
        phases.append(dict(phase=phase, workspace=active, contexts=1 if active else 3,
                           status='RESOLVED', projection='CURRENT', bindings=bindings, vendorScope=scope,
                           completeBuildList=scope == 'NONE', memberVendorsPreserved=retained,
                           workspaceVendorPresent=scope == 'WORKSPACE'))
    navigations.append(dict(phase='selected-version-a', action='GotoDeclaration',
        consumer='project/r28-mvs-a/main.go', target=f'r28-mvs-fixture/cache/{MODULE}@v1.2.0/dep.go',
        caret=MVS_DECLARATION, declaration=MVS_DECLARATION, marker='R28_MVS_2', libraryLabel=MODULE+'@v1.2.0'))
    return dict(phases=phases, executions=executions, navigations=navigations, projectRestored=True, fixturesRemoved=True)


def fixture(case, host='Linux'):
    if case == MVS:
        return mvs_fixture()
    if case == PROXY:
        return proxy_fixture()
    if case == LIFECYCLE:
        return dict(burst=dict(requests=8, transitions=['RESOLVING', 'RESOLVED'], sameClient=True,
                    nativeEvents=[], rootEvents=0, current=True), restart=restart_fixture(MAIN_DECLARATION),
                    startupMarker=True, phaseBeforeCreation=[])
    if case == ROOT:
        return dict(phases=root_phases(), builds=[dict(phase=p, exit=0, size=12345, runtimeMarker=False) for p in ('root', 'subdir')], restoredBytes=True)
    if case == MODULES:
        return dict(phases=module_phases(), primaryBuild=dict(exit=0, size=12345, runtimeMarker=False, graph='PARTIAL'))
    if case == WORK:
        return dict(phases=work_phases(), inputs=work_inputs(), measurements=projection_measurements(), projectRestored=True)
    if case == RECURSIVE:
        return dict(phases=[dict(phase=phase, exit=0, rootMarker='GO_ACCEPTANCE_TEST' if root else '',
            childMarker='R28_ADJACENT_73' if child else '', rootFinished=root, childFinished=child, failureEvent=False)
            for phase, root, child in zip(RECURSIVE_PHASES, (True, False, True, False), (False, True, True, True))])
    if case == OVERRIDES:
        project = 'C:/fixture/project' if host == 'Windows' else '/tmp/fixture/project'
        return dict(phases=[dict(phase='secondary', exit=0, version='go1.26.0', value='run-override', parent='prefix-parent-runtime',
            policy='go1.26.0', cwd=project + '/r28-run-overrides', project=project,
            args=[project, 'say "hi"', r'literal\backslash'], stdout=True, unchanged=True),
            dict(phase='goflags-conflict', exit=1, diagnostic=True, childMarker=False, forbiddenOutput=False, unchanged=True)],
            rejected=dict(REJECTIONS))
    if case == STOP:
        program = 'C:/tmp/openide-go-123/program.exe' if host == 'Windows' else '/tmp/openide-go-123/program'
        return dict(exit=143, pid=12345, aliveBeforeStop=True, aliveAfterStop=False, executable=program, executableAfterStop=False, stagingAfterStop=False)
    if case == BEFORE_FAILURE:
        return dict(scheduled=1, blocked=1, started=0, toolDescriptors=1, toolExit=1,
            toolHandler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution', toolTerminated=True,
            toolMarker='R28_BEFORE_FAILED_23', parentMarker=False)
    native_magic = {'Linux': '7f454c46', 'Windows': '4d5a9000', 'Darwin': 'cffaedfe'}[host]
    if case == BUILD:
        target = 'windows' if host == 'Linux' else 'linux'
        return dict(targetOS=target, projectUnchanged=True, phases=[
            dict(phase='file', exit=0, size=12345, magic=native_magic, runtimeMarker=False),
            dict(phase='library', exit=0, size=0, magic='', runtimeMarker=False),
            dict(phase='multiple', exit=0, size=0, magic='', runtimeMarker=False),
            dict(phase='cross', exit=0, size=12345, magic='4d5a9000' if target == 'windows' else '7f454c46', runtimeMarker=False),
            dict(phase='cross-rejected', exit=1, diagnostic=True, runtimeMarker=False)])
    if case == TEST:
        return dict(phases=[dict(phase='pattern', exit=0, marker='GO_ACCEPTANCE_TEST', size=12345, magic=native_magic,
                   parentEvent=True, nestedEvent=True, nestedFinished=True, failureEvent=False),
                dict(phase='benchmark', exit=0, marker='R28_BENCH', measurement=True, regularTestEvent=False, failureEvent=False),
                dict(phase='fuzz', exit=0, marker='R28_FUZZ', fuzzOutput=True, failureEvent=False)])
    raise ValueError(f'Unknown H case {case}')


def valid_evidence(case, data, host):
    if not isinstance(data, dict) or case not in SCREENSHOTS or host not in ('Linux', 'Windows', 'Darwin'):
        return False
    expected = fixture(case, host)
    actual = {k: v for k, v in data.items() if k != 'runId'}
    if case == WORK:
        measurements = actual.get('measurements')
        if not isinstance(measurements, list) or len(measurements) != len(expected['measurements']):
            return False
        normalized = []
        times = ('beforeEdtNs', 'beforeWriteNs', 'workerNs', 'afterEdtNs', 'afterWriteNs')
        for row, reference in zip(measurements, expected['measurements']):
            if not isinstance(row, dict) or any(type(row.get(k)) is not int or row[k] <= 0 for k in times):
                return False
            if any(row[p + 'WriteNs'] > row[p + 'EdtNs'] for p in ('before', 'after')):
                return False
            normalized.append(dict(row, **{k: reference[k] for k in times}))
        actual['measurements'] = normalized
        rows = actual.get('inputs')
        if not isinstance(rows, list) or len(rows) != len(expected['inputs']):
            return False
        normalized = []
        previous = 0
        for row, reference in zip(rows, expected['inputs']):
            if not isinstance(row, dict):
                return False
            before, after = row.get('before'), row.get('after')
            if type(before) is not int or type(after) is not int or not previous <= before <= after:
                return False
            if (after > before) != (reference['after'] > reference['before']):
                return False
            previous = after
            normalized.append(dict(row, before=reference['before'], after=reference['after']))
        actual['inputs'] = normalized
    if case == MVS:
        rows = actual.get('navigations')
        if not isinstance(rows, list) or len(rows) != len(expected['navigations']):
            return False
        normalized = []
        for row in rows:
            if not isinstance(row, dict) or type(row.get('caret')) is not int or not MVS_DECLARATION <= row['caret'] < MVS_DECLARATION + len('Value'):
                return False
            normalized.append(dict(row, caret=MVS_DECLARATION))
        actual['navigations'] = normalized
    if case == PROXY:
        miss = actual.get('offlineMiss')
        if not isinstance(miss, dict) or miss.get('consumerStatus') not in ('FAILED', 'PARTIAL', 'STALE'):
            return False
        codes = miss.get('exitCodes')
        if not isinstance(codes, list) or not codes or any(type(c) is not int or c == 0 for c in codes):
            return False
        actual['offlineMiss'] = dict(miss, consumerStatus='FAILED', exitCodes=[1])
        failure = actual.get('vendorFailure')
        if not isinstance(failure, dict) or failure.get('consumerStatus') not in ('FAILED', 'PARTIAL', 'STALE'):
            return False
        codes = failure.get('exitCodes')
        exit = failure.get('runExit')
        if (not isinstance(codes, list) or not codes or any(type(c) is not int or c == 0 for c in codes)
                or type(exit) is not int or exit == 0):
            return False
        actual['vendorFailure'] = dict(failure, consumerStatus='FAILED', exitCodes=[1], runExit=1)
        return same(actual, expected)
    if case == LIFECYCLE:
        burst = actual.get('burst')
        if set(actual) != set(expected) or not isinstance(burst, dict) or actual['startupMarker'] is not True:
            return False
        # The old client can already be detached before a replacement is registered.
        phases = actual['phaseBeforeCreation']
        if not isinstance(phases, list) or not all(
                isinstance(p, str) and re.fullmatch(r'[^:\s]+:initialized=(?:true|false)', p) for p in phases):
            return False
        transitions = burst.get('transitions')
        if (not isinstance(transitions, list) or not transitions or not all(isinstance(t, str) for t in transitions)
                or 'RESOLVING' not in transitions or transitions[-1] != 'RESOLVED'):
            return False
        return (same(dict(burst, transitions=expected['burst']['transitions']), expected['burst'])
                and valid_restart(actual.get('restart'), MAIN_DECLARATION, len('value')))
    if case == OVERRIDES:
        phases = actual.get('phases')
        if not isinstance(phases, list) or len(phases) != 2 or not isinstance(phases[0], dict):
            return False
        first = phases[0]
        project, cwd, args = first.get('project'), first.get('cwd'), first.get('args')
        path = PureWindowsPath if host == 'Windows' else PurePosixPath
        if (not isinstance(project, str) or not path(project).is_absolute() or path(project).name != 'project'
                or not isinstance(cwd, str) or path(cwd) != path(project) / 'r28-run-overrides'
                or not isinstance(args, list) or len(args) != 3 or not isinstance(args[0], str) or path(args[0]) != path(project)):
            return False
        first = dict(first, project=expected['phases'][0]['project'], cwd=expected['phases'][0]['cwd'],
                     args=[expected['phases'][0]['project'], *args[1:]])
        actual['phases'] = [first, phases[1]]
        rejected = actual.get('rejected')
        if (not isinstance(rejected, dict) or set(rejected) != set(REJECTIONS) or any(
                not isinstance(rejected[k], str) or expected_fragment not in rejected[k] for k, expected_fragment in REJECTIONS.items())):
            return False
        actual['rejected'] = dict(REJECTIONS)
    if case == STOP:
        path = PureWindowsPath if host == 'Windows' else PurePosixPath
        exit, pid, executable = actual.get('exit'), actual.get('pid'), actual.get('executable')
        if (type(exit) is not int or exit == 0 or type(pid) is not int or pid <= 0 or not isinstance(executable, str)
                or not path(executable).is_absolute() or not path(executable).parent.name.startswith('openide-go-')
                or path(executable).name != ('program.exe' if host == 'Windows' else 'program')):
            return False
        actual.update(exit=expected['exit'], pid=expected['pid'], executable=expected['executable'])
    # These are genuine observed lengths, not pinned binary sizes. Preserve
    # strict numeric typing and the independently expected native file format.
    def normalize(row, reference):
        if not isinstance(row, dict):
            return row
        row = dict(row)
        if reference.get('size') == 12345:
            n = row.get('size')
            if type(n) is int and n > 64:
                row['size'] = 12345
        if reference.get('magic'):
            want, magic = reference['magic'], row.get('magic')
            if isinstance(magic, str) and re.fullmatch('[0-9a-f]{8}', magic):
                if (want.startswith('4d5a') and magic.startswith('4d5a') or
                    want == 'cffaedfe' and magic in ('cffaedfe', 'feedfacf', 'cafebabe') or magic == want):
                    row['magic'] = want
        return row
    if case == ROOT:
        builds = actual.get('builds')
        if not isinstance(builds, list) or len(builds) != 2:
            return False
        actual['builds'] = [normalize(a, b) for a, b in zip(builds, expected['builds'])]
    if case == MODULES:
        phases = actual.get('phases')
        if not isinstance(phases, list) or len(phases) != 5:
            return False
        # FAILED and retained STALE are both unavailable; a current RESOLVED
        # sibling is not accepted. The typed toolchain diagnostic is mandatory.
        failed = phases[1]
        if not isinstance(failed, dict) or not isinstance(failed.get('contexts'), dict):
            return False
        if failed['contexts'].get('r28-independent-b') == 'FAILED':
            actual['phases'] = list(phases)
            actual['phases'][1] = dict(failed, contexts=dict(failed['contexts'], **{'r28-independent-b': 'STALE'}))
        actual['primaryBuild'] = normalize(actual.get('primaryBuild'), expected['primaryBuild'])
    if case in (BUILD, TEST):
        phases = actual.get('phases')
        if not isinstance(phases, list) or len(phases) != len(expected['phases']):
            return False
        actual['phases'] = [normalize(a, b) for a, b in zip(phases, expected['phases'])]
    return same(actual, expected)


def valid_execution_traces(case, proof, directory, run_id):
    """Cross-check aggregate assertions with the actual per-execution console/exit traces."""
    if case == LIFECYCLE:
        try:
            trace = json.loads((directory / f'{case}-startup-file.json').read_text(encoding='utf-8'))
            return (isinstance(trace, dict) and trace.get('runId') == run_id
                    and same(trace.get('phaseBeforeCreation'), proof['phaseBeforeCreation'])
                    and isinstance(trace.get('file'), str)
                    and PureWindowsPath(trace['file']).parts[-2:] == ('project', 'r29_restart_test.go'))
        except (OSError, ValueError, TypeError, KeyError):
            return False
    if case == WORK:
        try:
            stats = json.loads((directory / f'{case}-projection.json').read_text(encoding='utf-8'))
            if not same(stats, dict(runId=run_id, measurements=proof['measurements'])):
                return False
            for row in proof['inputs']:
                trace = json.loads((directory / f"{case}-{row['phase']}-observed.json").read_text(encoding='utf-8'))
                if not same(trace, dict(runId=run_id, observation=row)):
                    return False
            trace = json.loads((directory / f'{case}-probe.json').read_text(encoding='utf-8'))
            return (isinstance(trace, dict) and trace.get('runId') == run_id and same(trace.get('exitCode'), 0)
                    and trace.get('kind') == 'TOOL' and trace.get('beforeLaunchRequested') is False
                    and trace.get('handler') == 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'
                    and isinstance(trace.get('consolePrefix'), str) and 'go version go' in trace['consolePrefix'])
        except (OSError, ValueError, TypeError, KeyError):
            return False
    if case in (PROXY, MVS):
        # Check the independent observation files and actual native handler/console.
        try:
            for row in proof['phases']:
                trace = json.loads((directory / f"{case}-{row['phase']}-observed.json").read_text(encoding='utf-8'))
                if not same(trace, dict(runId=run_id, observation=row)):
                    return False
            if case == PROXY:
                trace = json.loads((directory / f'{case}-readonly-miss.json').read_text(encoding='utf-8'))
                if not same(trace, dict(runId=run_id, observation=proof['offlineMiss'])):
                    return False
                failure = proof['vendorFailure']
                trace = json.loads((directory / f'{case}-inconsistent-vendor-observed.json').read_text(encoding='utf-8'))
                if not same(trace, dict(runId=run_id, observation=failure)):
                    return False
                trace = json.loads((directory / f'{case}-inconsistent-vendor.json').read_text(encoding='utf-8'))
                if (not isinstance(trace, dict) or trace.get('runId') != run_id or type(trace.get('exitCode')) is not int
                        or trace['exitCode'] != failure['runExit'] or trace.get('kind') != 'BUILD' or trace.get('buildOnly') is not False
                        or trace.get('beforeLaunchRequested') is not False or trace.get('executionMarkerPresent') is not False
                        or trace.get('handler') != 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'
                        or not isinstance(trace.get('consolePrefix'), str) or 'inconsistent vendoring' not in trace['consolePrefix']
                        or any(marker in trace['consolePrefix'] for marker in ('R28_PROXY_CACHE', 'R28_PROXY_VENDOR'))):
                    return False
            if case == MVS:
                if not valid_maintenance(directory, run_id):
                    return False
                for row in proof['navigations']:
                    trace = json.loads((directory / f"{case}-{row['phase']}-navigation.json").read_text(encoding='utf-8'))
                    if not same(trace, dict(runId=run_id, observation=row)):
                        return False
            for row in proof['executions']:
                trace = json.loads((directory / f"{case}-{row['phase']}.json").read_text(encoding='utf-8'))
                if (not isinstance(trace, dict) or trace.get('runId') != run_id or type(trace.get('exitCode')) is not int
                        or trace['exitCode'] != 0 or trace.get('kind') != 'BUILD' or trace.get('buildOnly') is not False
                        or trace.get('beforeLaunchRequested') is not False or trace.get('executionMarkerPresent') is not False
                        or trace.get('handler') != 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'
                        or not isinstance(trace.get('consolePrefix'), str) or row['marker'] not in trace['consolePrefix']):
                    return False
                if case == MVS and any(m in trace['consolePrefix'] for m in MVS_MARKERS if m != row['marker']):
                    return False
        except (OSError, ValueError, TypeError, KeyError):
            return False
        return True
    if case not in RUN_PHASES:
        return True
    if case == OVERRIDES:
        for phase in ('secondary', 'goflags-conflict', 'rejections'):
            try:
                isolation = json.loads((directory / f'{case}-{phase}-isolation.json').read_text(encoding='utf-8'))
                if (isolation.get('runId') != run_id or any(isolation.get(key) is not True for key in ('configurationSame', 'graphSame', 'clientSame'))
                    or type(isolation.get('snapshotIdentitySame')) is not bool or not same(isolation.get('events'), [])):
                    return False
            except (OSError, ValueError, TypeError, AttributeError):
                return False
    for i, phase in enumerate(RUN_PHASES[case]):
        observed = proof if case == STOP else proof['phases'][i]
        try:
            trace = json.loads((directory / f'{case}-{phase}.json').read_text(encoding='utf-8'))
        except (OSError, ValueError):
            return False
        if (not isinstance(trace, dict) or trace.get('runId') != run_id or type(trace.get('exitCode')) is not int
                or trace['exitCode'] != observed['exit'] or trace.get('kind') != ('TEST' if case == RECURSIVE else 'BUILD')
                or trace.get('buildOnly') is not False or trace.get('beforeLaunchRequested') is not False
                or trace.get('handler') != 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'
                or not isinstance(trace.get('consolePrefix'), str)):
            return False
        console = trace['consolePrefix']
        if case == RECURSIVE:
            if (trace.get('executionMarkerPresent') is not observed['rootFinished']
                    or ("testFinished name='TestAcceptance'" in console) != observed['rootFinished']
                    or ("testFinished name='TestR28Adjacent'" in console) != observed['childFinished']
                    or '##teamcity[testFailed' in console):
                return False
        elif case == OVERRIDES:
            if (trace.get('executionMarkerPresent') is not False
                    or ('R28_OVERRIDE_CHILD' in console) != (phase == 'secondary')
                    or ('conflicts with an execution-owned option' in console) != (phase == 'goflags-conflict')):
                return False
        elif (trace.get('executionMarkerPresent') is not False or 'R28_STOP_CHILD_STARTED' not in console
                or 'Could not completely remove the IDE-owned Go temporary artifact.' in console):
            return False
    return True


def execution_fixture(case, phase, proof, run_id='fixture-run'):
    """Synthetic inputs for validator tests only; never used to publish real reports."""
    row = proof if case == STOP else proof['phases'][RUN_PHASES[case].index(phase)]
    console, marker = '', False
    if case == RECURSIVE:
        marker = row['rootFinished']
        if marker:
            console += "##teamcity[testFinished name='TestAcceptance']\n"
        if row['childFinished']:
            console += "##teamcity[testFinished name='TestR28Adjacent']\n"
    elif case == OVERRIDES:
        console = 'R28_OVERRIDE_CHILD' if phase == 'secondary' else 'A Go flag conflicts with an execution-owned option'
    else:
        console = 'R28_STOP_CHILD_STARTED'
    return dict(runId=run_id, exitCode=row['exit'], kind='TEST' if case == RECURSIVE else 'BUILD', buildOnly=False,
                beforeLaunchRequested=False, handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution',
                executionMarkerPresent=marker, consolePrefix=console)
