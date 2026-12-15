"""Independent evidence contracts for R28-H.2, not original-case acceptance."""
import re

ROOT = 'I28-root-manifest-recovery'
MODULES = 'I29-independent-module-isolation'
BUILD = 'I30-build-targets'
TEST = 'I31-test-modes'
WORK = 'I32-above-root-workspace'
SCREENSHOTS = {
    ROOT: ('root-completed', 'subdir-completed', 'completed'),
    MODULES: ('primary-completed', 'completed'),
    BUILD: ('file-completed', 'library-completed', 'multiple-completed', 'cross-completed', 'cross-rejected-completed', 'completed'),
    TEST: ('pattern-completed', 'benchmark-completed', 'fuzz-completed', 'completed'),
    WORK: ('completed',),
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


def fixture(case, host='Linux'):
    if case == ROOT:
        return dict(phases=root_phases(), builds=[dict(phase=p, exit=0, size=12345, runtimeMarker=False) for p in ('root', 'subdir')], restoredBytes=True)
    if case == MODULES:
        return dict(phases=module_phases(), primaryBuild=dict(exit=0, size=12345, runtimeMarker=False, graph='PARTIAL'))
    if case == WORK:
        return dict(phases=work_phases(), projectRestored=True)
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
