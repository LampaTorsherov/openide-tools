"""L19-05/06. Bind actual SDK transitions and offline sibling runs to their IDE run."""
import json
from pathlib import PurePosixPath, PureWindowsPath

from h_fixtures import MODULES, same

SDK = 'I24-incompatible-manifest-recovery'
SDK_STEPS = ('equivalent-down', 'equivalent-back', 'incompatible-down', 'incompatible-back')
MODULE_STEPS = ('off', 'on', 'broken', 'repaired', 'off-again')
CHANGES = {'go', 'launcher', 'environment', 'settings', 'workspace', 'routing', 'contexts', 'manifests'}
DECLARATION = len('package main\nimport "fmt"\nfunc ')
UNAVAILABLE = 'L19-06 NOT_RUN: Go 1.27.5 → 1.26.12 → 1.27.5 requires the exact Go 1.26.12 SDK'


def load(path):
    return json.loads(path.read_text(encoding='utf-8'))


def transition(row, previous, sdk):
    old, new = row.get('previousPid'), row.get('pid')
    if (any(type(v) is not int or v <= 0 for v in (old, new)) or old == new or
            previous is not None and previous != old or row.get('previousAlive') is not False or
            row.get('alive') is not True or row.get('reconciled') is not True or row.get('projection') != 'CURRENT'):
        return False
    changes, events = row.get('changes'), row.get('events')
    if not isinstance(changes, list) or not changes or not isinstance(events, list):
        return False
    if any(not isinstance(diff, list) or not diff or not all(isinstance(k, str) and k in CHANGES for k in diff)
           or len(set(diff)) != len(diff) for diff in changes):
        return False
    if (events.count('added') != len(changes) or events.count('removed') != len(changes)
            or len(events) != 2 * len(changes)):
        return False
    if not sdk:
        return all('contexts' in diff or 'routing' in diff or 'workspace' in diff for diff in changes)
    if sum('go' in diff for diff in changes) != 1:
        return False
    if row['phase'].startswith('equivalent'):
        return len(changes) == 1
    return all('go' in diff or 'contexts' in diff for diff in changes)


def sdk_step(row, homes):
    down = row['phase'].endswith('-down')
    home = row.get('home')
    if not isinstance(home, str) or not (PurePosixPath(home).is_absolute() or PureWindowsPath(home).is_absolute()):
        return False
    path = PureWindowsPath(home) if PureWindowsPath(home).is_absolute() else PurePosixPath(home)
    if homes.setdefault(down, path) != path or homes.get(not down) == path:
        return False
    if row.get('version') != ('go1.26.12' if down else 'go1.27.5'):
        return False
    failed = row['phase'] == 'incompatible-down'
    if row.get('navigation') is not (not failed) or row.get('equivalent') is not (not failed):
        return False
    if failed:
        codes = row.get('exitCodes')
        return (row.get('status') in ('FAILED', 'STALE', 'PARTIAL') and row.get('cause') == 'TOOLCHAIN'
                and row.get('required') == '1.27.0' and isinstance(codes, list) and bool(codes)
                and all(type(code) is int and code != 0 for code in codes))
    return (row.get('status') == 'RESOLVED' and row.get('cause') == row.get('required') == ''
            and row.get('exitCodes') == [])


def module_step(directory, run_id, row):
    phase = row['phase']
    failed = phase == 'broken'
    kind, marker = (('VENDOR_INCONSISTENT', 'inconsistent vendoring') if failed else
                    ('LOCAL', 'B34_LOCAL_A') if phase in ('off', 'off-again') else ('VENDOR', 'B34_VENDOR_A'))
    caret = row.get('caret')
    if (row.get('status') != ('PARTIAL' if failed else 'RESOLVED') or row.get('source') != kind
            or row.get('b') != 'RESOLVED' or row.get('sameEditor') is not True or row.get('proxy') != 'off'
            or row.get('version') != 'go1.27.5' or type(caret) is not int
            or not DECLARATION <= caret < DECLARATION + len('siblingValue')
            or row.get('a') not in (('STALE', 'PARTIAL', 'FAILED') if failed else ('RESOLVED',))):
        return False
    for side, expected in (('a', marker), ('b', 'B34_HEALTHY_B')):
        trace = load(directory / f'{MODULES}-b34-{phase}-{side}.json')
        code = row.get('exit' + side.upper())
        if (type(code) is not int or (code != 0) != (failed and side == 'a')
                or not isinstance(trace, dict) or trace.get('runId') != run_id or not same(trace.get('exitCode'), code)
                or trace.get('handler') != 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'
                or trace.get('kind') != 'BUILD' or trace.get('buildOnly') is not False
                or trace.get('beforeLaunchRequested') is not False):
            return False
        text = trace.get('consolePrefix')
        if not isinstance(text, str) or expected not in text or any(
                other in text for other in ('B34_LOCAL_A', 'B34_VENDOR_A', 'B34_HEALTHY_B', 'inconsistent vendoring') if other != expected):
            return False
    return True


def outcome(case, directory, run_id):
    """A missing SDK is explicit. Missing traces or a substituted release are failures."""
    try:
        proof = load(directory / f'{case}-b34.json')
        if case == SDK and same(proof, dict(runId=run_id, status='NOT_RUN', missing='go1.26.12')):
            return 'NOT_RUN'
        if (not isinstance(proof, dict) or proof.get('runId') != run_id or proof.get('status') != 'PASS'
                or proof.get('restored') is not True):
            return 'FAIL'
        sdk = case == SDK
        steps = SDK_STEPS if sdk else MODULE_STEPS
        rows = proof.get('phases')
        if not isinstance(rows, list) or len(rows) != len(steps):
            return 'FAIL'
        previous, homes = None, {}
        for phase, row in zip(steps, rows):
            if (not isinstance(row, dict) or row.get('phase') != phase
                    or not same(load(directory / f'{case}-b34-{phase}.json'), dict(runId=run_id, observation=row))):
                return 'FAIL'
            # The manifest change between the two independent SDK cycles may replace gopls.
            if phase == 'incompatible-down':
                previous = None
            if not transition(row, previous, sdk):
                return 'FAIL'
            if not (sdk_step(row, homes) if sdk else module_step(directory, run_id, row)):
                return 'FAIL'
            previous = row['pid']
        return 'PASS'
    except (OSError, ValueError, TypeError, KeyError):
        return 'FAIL'
