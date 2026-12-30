"""Independent R28-D expectations for real SDK and native RunManager evidence.

All values are disposable fixture canaries, never arbitrary local store dumps.
"""
import re
import xml.etree.ElementTree as ET

SDK = 'U15-sdk-registry-switch'
BINDINGS = 'U19-run-local-bindings'
KINDS = {
    'U16-run-build-options': 'BUILD',
    'U17-run-test-options': 'TEST',
    'U18-run-tool-options': 'TOOL',
}
SCREENSHOTS = {
    SDK: ('select-primary', 'primary', 'cancel-switch', 'select-secondary', 'secondary',
          'return-primary', 'restored-primary', 'cancel-removal', 'remove-secondary'),
    **{case: ('modify-options', 'removed', 'reopened', 'before-cancel') for case in KINDS},
    BINDINGS: ('sharing-draft', 'copy', 'after-delete'),
}
SUFFIX = {SDK: 'sdk', BINDINGS: 'binding', **{case: 'run' for case in KINDS}}
VERSIONS = ['go1.27.5', 'go1.26.0']
# Physical selections in U15; draftSecondary checks retention after Use selected.
SDK_CLICK_SEQUENCE = (0, 0, 1, 0, 1, 1, 0, 1, 1)
GUARDS = ('activePrimary', 'draftSecondary', 'stillReferencedPrimary', 'switchCancelled',
          'activeSecondary', 'removalCancelled')
COMPILE = [['GO_R28_COMPILE', 'r28-compile-canary'], ['GO_R28_UNSET', None]]
RUNTIME = [['GO_R28_RUNTIME', 'r28-runtime-canary']]


def _absolute(value):
    return isinstance(value, str) and (value.startswith('/') or re.match(r'^[A-Za-z]:[\\/]', value) is not None)


def _path(value):
    return value.replace('\\', '/').rstrip('/') if isinstance(value, str) else ''


def _uuid(value):
    return isinstance(value, str) and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', value) is not None


def _count(value, minimum=1):
    return type(value) is int and value >= minimum


def options(kind):
    result = []
    if kind != 'TOOL':
        result.append('Build options')
    if kind == 'BUILD':
        result.append('Runtime directory and environment')
    return result + ['SDK and toolchain overrides', 'Environment variables', 'Debugger / Delve']


def run_state(kind, sdk, delve, local_id, revision, *, cleared=False, share=False):
    return dict(target='version' if kind == 'TOOL' else '.',
                flags='' if cleared or kind == 'TOOL' else '-v',
                output='' if cleared or kind == 'TOOL' else 'r28-output-' + kind.lower(),
                outputKind='FILE', runtimeDirectory='.' if not cleared and kind == 'BUILD' else '',
                sdk='' if cleared else sdk, policy='' if cleared else 'local',
                compile=[] if cleared else COMPILE,
                runtime=RUNTIME if not cleared and kind == 'BUILD' else [],
                delve='' if cleared else delve, share=share, id=local_id, revision=revision)


def draft_values(kind, state):
    all_values = {
        'Build options': [state['flags'], state['output'], state['outputKind']],
        'Runtime directory and environment': [state['runtimeDirectory'], state['runtime']],
        'SDK and toolchain overrides': [state['sdk'], state['policy']],
        'Environment variables': state['compile'],
        'Debugger / Delve': state['delve'],
    }
    return {option: all_values[option] for option in options(kind)}


def _valid_initial(kind, state, *, share=False):
    if not isinstance(state, dict):
        return False
    sdk, delve = state.get('sdk'), state.get('delve')
    local_id, revision = state.get('id'), state.get('revision')
    return (_absolute(sdk) and _path(sdk).endswith(('/bin/go', '/bin/go.exe'))
            and _absolute(delve) and _path(delve).endswith('/r28-missing-dlv')
            and _uuid(local_id) and _uuid(revision) and state.get('share') is share
            and state == run_state(kind, sdk, delve, local_id, revision, share=share))


def valid_sdk_click(data, run_id, attempt, sdk_index):
    row = data.get('aimedRow')
    return (data.get('runId') == run_id and type(data.get('attempt')) is int
            and data['attempt'] == attempt and type(data.get('sdkIndex')) is int
            and data['sdkIndex'] == sdk_index and type(row) is int and row >= 0
            and data.get('pressedRows') == [row] and data.get('releasedRows') == [row]
            and data.get('selectedRows') == [row] and data.get('currentRow') == row)


def valid_sdk_recovery(rows, primary):
    phases = ('write', 'libraries', 'manual', 'retrust')
    if not isinstance(rows, list) or len(rows) != len(phases):
        return False
    for row, phase in zip(rows, phases):
        write = phase in ('write', 'retrust')
        if not (isinstance(row, dict) and row.get('phase') == phase
                and row.get('automatic') is (phase != 'manual')
                and row.get('restoring') is (phase == 'retrust')
                and row.get('failure') == ('WRITE' if write else 'LIBRARIES')
                and row.get('calls') == (['write'] if write else ['write', 'libraries'])
                and type(row.get('nativeAfterFailure')) is int and row['nativeAfterFailure'] == (0 if write else 1)
                and row.get('waiting') is False and row.get('pending') is False
                and type(row.get('lateCalls')) is int and row['lateCalls'] == 0
                and row.get('waitingForNext') is (phase != 'retrust')
                and row.get('warningExpired') is True
                and _path(row.get('recoveredHome')) == _path(primary)
                and type(row.get('clients')) is int and row['clients'] == 1):
            return False
    return True


def valid_sdk_evidence(data):
    homes, launchers, phases = data.get('homes'), data.get('launchers'), data.get('phases')
    if (not isinstance(homes, list) or len(homes) != 2 or not all(_absolute(home) for home in homes)
            or _path(homes[0]) == _path(homes[1]) or data.get('versions') != VERSIONS
            or not isinstance(launchers, list) or len(launchers) != 2
            or not isinstance(phases, list) or len(phases) != 3):
        return False
    if any(not _absolute(launcher) or _path(launcher) not in (_path(home) + '/bin/go', _path(home) + '/bin/go.exe')
           for home, launcher in zip(homes, launchers)):
        return False
    for phase, name, index in zip(phases, ('primary', 'secondary', 'restored-primary'), (0, 1, 0)):
        if (not isinstance(phase, dict) or phase.get('phase') != name
                or _path(phase.get('selection')) != _path(launchers[index])
                or _path(phase.get('nativeHome')) != _path(homes[index])
                or _path(phase.get('effectiveHome')) != _path(homes[index])
                or phase.get('nativeVersion') != VERSIONS[index] or phase.get('effectiveVersion') != VERSIONS[index]
                or type(phase.get('clients')) is not int or phase['clients'] != 1 or not _count(phase.get('modules'))):
            return False
    if not valid_sdk_recovery(data.get('recovery'), homes[0]):
        return False
    guards = data.get('guards')
    return (isinstance(guards, dict) and set(guards) == set(GUARDS) and all(guards[key] is True for key in GUARDS)
            and data.get('removedFilesPreserved') is True and data.get('registryRestored') is True)


def valid_options_evidence(case, data):
    kind = KINDS[case]
    before, after = data.get('before'), data.get('after')
    if (data.get('kind') != kind or data.get('options') != options(kind) or not _valid_initial(kind, before)
            or not isinstance(after, dict) or not _uuid(after.get('revision')) or before['revision'] == after['revision']
            or after != run_state(kind, before['sdk'], before['delve'], before['id'], after['revision'], cleared=True)
            or data.get('afterCancel') != after or data.get('fixtureRemoved') is not True):
        return False
    observations = data.get('observations')
    if not isinstance(observations, dict) or set(observations) != set(options(kind)) | {'reopenedHidden', 'afterApplyShown', 'requiredVisible'}:
        return False
    expected = draft_values(kind, before)
    for option in options(kind):
        row = observations[option]
        if (not isinstance(row, dict) or row.get('before') != expected[option] or row.get('restored') != expected[option]
                or row.get('hidden') is not True or row.get('hiddenAgain') is not True):
            return False
    reopened = observations['reopenedHidden']
    return (isinstance(reopened, dict) and set(reopened) == set(options(kind)) and all(value is True for value in reopened.values())
            and observations['afterApplyShown'] == draft_values(kind, after)
            and observations['requiredVisible'] is True)


def valid_binding_evidence(data):
    original, copied = data.get('original'), data.get('copy')
    switch = data.get('editorSwitch')
    if (not isinstance(switch, dict) or type(switch.get('copies')) is not int or switch['copies'] != 1
            or not all(switch.get(key) is True for key in ('sharing', 'bindingPresent', 'checkbox',
                'sourceDetached', 'copyAttached', 'differentEditor', 'originalUnchanged'))):
        return False
    if (not _valid_initial('BUILD', original) or not _valid_initial('BUILD', copied, share=True)
            or copied['id'] == original['id'] or copied['revision'] == original['revision']
            or copied != run_state('BUILD', original['sdk'], original['delve'], copied['id'], copied['revision'], share=True)
            or data.get('restored') != copied or data.get('originalAfterDelete') != original
            or data.get('stale') != dict(bindingIssue=True, compile=[], runtime=[], sdk='', delve='')
            or not all(data.get(key) is True for key in ('copyDeleted', 'copyStorageRemoved', 'managerRestored'))):
        return False
    for name, state, shared in (('privateXml', original, False), ('sharedXml', copied, True)):
        xml = data.get(name)
        if not isinstance(xml, str) or any(canary in xml for canary in (state['sdk'], state['delve'],
                'r28-compile-canary', 'r28-runtime-canary', 'GO_R28_COMPILE', 'GO_R28_RUNTIME', 'GO_R28_UNSET')):
            return False
        try:
            element = ET.fromstring(xml)
        except ET.ParseError:
            return False
        if (element.tag != 'configuration' or element.get('goLocalId') != state['id']
                or element.get('goLocalRevision') != state['revision'] or element.get('goLocalRequired') != 'true'
                or element.get('goShareIntent') != str(shared).lower()):
            return False
        intent = {'goTarget': state['target'], 'goDirectory': '', 'goFlags': state['flags'], 'goArguments': '',
                  'goRuntimeDirectory': state['runtimeDirectory'], 'goOutput': state['output'], 'goPattern': '', 'goFuzzTime': ''}
        if shared:
            if any(element.get(key) != value for key, value in intent.items()):
                return False
        elif any(key in element.attrib for key in intent):
            return False
    return True


def valid_run_evidence(case, data):
    if case == SDK:
        return valid_sdk_evidence(data)
    if case in KINDS:
        return valid_options_evidence(case, data)
    if case == BINDINGS:
        return valid_binding_evidence(data)
    return False
