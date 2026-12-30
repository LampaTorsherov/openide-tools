"""Independent, fail-closed proof contracts for R28-F2.

Fixture values below are used only by the Python contract self-tests. IDE proof
must come from the actual registered actions, native model and painted icons.
"""
import re
from pathlib import PurePosixPath, PureWindowsPath
from editor_fixtures import valid_field_completion, valid_modifier_hover

SCREENSHOTS = {
    'I25-toolbar-build': ('toolbar', 'completed'),
    'I26-failed-build-old-artifact': ('seed-completed', 'completed'),
    'I27-external-editor-workspace-change': ('automatic', 'sdk-secondary', 'sdk-restored', 'external-hover',
                                             'external-dismissed', 'external-lookup', 'external-inserted', 'completed'),
    'U23-resolution-notifications': ('details', 'settings', 'recovered'),
    'U24-native-icon-sheet': ('icons',),
    'U25-run-capability-boundary': ('test-options',),
}
ICON_NAMES = ('goFile', 'goTestFile', 'goModule', 'goSum', 'goWorkspace', 'goWorkspaceSum',
              'goProject', 'goSdk', 'goDependency', 'goVendor', 'goLocalReplace', 'goBuild', 'goTest', 'goTool')
FILE_ICONS = dict(zip(('source.go', 'source_test.go', 'go.mod', 'go.sum', 'go.work', 'go.work.sum'), ICON_NAMES[:6]))
FILE_ICONS['unrelated.txt'] = 'none'
EXTERNAL_SOURCE = ('package demand\n\nfunc r28ExternalTarget() int { return 7 }\nfunc use() int { return r28ExternalTarget() }\n'
                   'func r28ExternalCompletionProbe() int { return 0 }\nvar _ = [...]func() int{use, use}\n')
DECLARATION = EXTERNAL_SOURCE.index('r28ExternalTarget')
EXTERNAL_CALL = EXTERNAL_SOURCE.rindex('r28ExternalTarget')
EXTERNAL_COMPLETION_BEFORE = EXTERNAL_SOURCE.replace('return 0', 'return externalValue().R28Al')
EXTERNAL_COMPLETION_AFTER = EXTERNAL_COMPLETION_BEFORE.replace('R28Al', 'R28Alpha')
EXTERNAL_FINAL = dict(openFiles=['source.go'], outsideContent=True, reconciled=True)
NOTIFICATION_REASON = 'toolchain version or availability (requires Go 1.99beta1, running Go 1.27.5, GOTOOLCHAIN=local)'
NOTIFICATION_ACTIONS = [{'action': 'Show details', 'page': 'Dependencies', 'sameSnapshot': True},
                        {'action': 'Go settings', 'page': 'SDKs', 'sameSnapshot': True}]


def fixture(case):
    if case == 'I25-toolbar-build':
        return dict(toolbarActions=['OpenIDETools.GoBuild'], exitCodes=[0], processes=1, detached=True,
                    buildOnly=True, runtimeArguments='', runtimeDirectory='', targetPreserved=True,
                    outputBytes=12345, runMarkerPresent=False, originalUnchanged=True)
    if case == 'I26-failed-build-old-artifact':
        return dict(exit=1, beforeSha256='a'*64, afterSha256='a'*64, compilerError='undefined: r28UndefinedCompileSymbol',
                    runMarkerPresent=False, replacementApproved=True)
    if case == 'I27-external-editor-workspace-change':
        return dict(openFiles=['source.go'], outsideProject=True, membersBefore=2, membersAfter=3,
                    newClient=True, caret=DECLARATION, declaration=DECLARATION, current=True,
                    restart=restart_fixture(DECLARATION, widget=True), primaryRoot='/opt/go1.27.5',
                    sdkChanges=[external_sdk_fixture('secondary', '/opt/go1.26.0', 'go1.26.0'),
                                external_sdk_fixture('restored', '/opt/go1.27.5', 'go1.27.5')],
                    hover=dict(start=EXTERNAL_CALL, end=EXTERNAL_CALL + len('r28ExternalTarget'),
                               keys=[17], signature='func r28ExternalTarget() int', usageLensesBeforeHover=['1 usage', '2 usages'],
                               remainingHyperlinks=0, remainingDefinitions=0),
                    completion=dict(action='CodeCompletion', items=['R28Alpha', 'R28Alpine'],
                                    before=EXTERNAL_COMPLETION_BEFORE, after=EXTERNAL_COMPLETION_AFTER), finalState=dict(EXTERNAL_FINAL))
    if case == 'U23-resolution-notifications':
        return dict(actions=[dict(row) for row in NOTIFICATION_ACTIONS], firstExpired=True,
                    selectedReasonVisible=True, warningReason=NOTIFICATION_REASON, detailReason=NOTIFICATION_REASON,
                    distinctManualWarning=True, recoveryExpired=True, recovered=True)
    if case == 'U24-native-icon-sheet':
        return dict(icons=[dict(name=name, width=16, height=16, ink=100) for name in ICON_NAMES],
                    fileIcons=dict(FILE_ICONS), visualApproval=False)
    if case == 'U25-run-capability-boundary':
        return dict(targets=['PACKAGE', 'DIRECTORY', 'FILES'], fileCoverage=True, fileDebug=True, rejectsMixedFiles=True,
                    modes=['TEST', 'BENCHMARK', 'FUZZ'],
                    unsupportedControls=[], delveVisible=True, debugRunner=True, rejectsFuzzPattern=True, debugCorpus=True, rejectsDirectory=True, originalUnchanged=True)
    raise ValueError(f'Unknown F2 case {case}')


def external_sdk_fixture(phase, root, version):
    return dict(phase=phase, root=root, version=version, events=['removed', 'added'], openFiles=['source.go'],
                outsideContent=True, caret=DECLARATION, initialized=True, reconciled=True, current=True, differentClient=True)


def valid_external_sdk_changes(data):
    def absolute(value):
        return isinstance(value, str) and (PurePosixPath(value).is_absolute() or PureWindowsPath(value).is_absolute())
    primary, phases = data.get('primaryRoot'), data.get('sdkChanges')
    if not absolute(primary) or not isinstance(phases, list) or len(phases) != 2 or not all(isinstance(p, dict) for p in phases):
        return False
    secondary = phases[0].get('root')
    if not absolute(secondary) or primary == secondary:
        return False
    for actual, expected in zip(phases, (external_sdk_fixture('secondary', secondary, 'go1.26.0'),
                                         external_sdk_fixture('restored', primary, 'go1.27.5'))):
        events, caret = actual.get('events'), actual.get('caret')
        if (not isinstance(events, list) or len(events) != 2 or not all(isinstance(e, str) for e in events)
                or sorted(events) != ['added', 'removed'] or type(caret) is not int
                or not DECLARATION <= caret < DECLARATION + len('r28ExternalTarget')):
            return False
        if set(actual) != set(expected) or not matches(dict(actual, events=expected['events'], caret=DECLARATION), expected):
            return False
    return True


def restart_fixture(declaration, widget=False):
    return dict(route="widget:RestartLspClientAction" if widget else "provider:stopAndRestartClientsIfNeeded",
                outsideContent=widget, added=1, removed=1, differentClient=True, initialized=True, reconciled=True,
                sameOpenFiles=True, caret=declaration, declaration=declaration)


def valid_restart(data, declaration, length, widget=False):
    expected = restart_fixture(declaration, widget=widget)
    del expected['caret']
    return (matches(data, expected) and set(data) == set(expected) | {'caret'}
            and type(data.get('caret')) is int and declaration <= data['caret'] < declaration + length)


def matches(data, expected):
    return isinstance(data, dict) and all(type(data.get(k)) is type(v) and data[k] == v for k, v in expected.items())


def valid_evidence(case, data):
    if case not in SCREENSHOTS or not isinstance(data, dict):
        return False
    expected = fixture(case)
    if case == 'I25-toolbar-build':
        del expected['outputBytes']
        return (matches(data, expected) and type(data.get('outputBytes')) is int and data['outputBytes'] > 0
                and all(type(code) is int for code in data['exitCodes']))
    if case == 'I26-failed-build-old-artifact':
        del expected['beforeSha256']; del expected['afterSha256']
        digest = data.get('beforeSha256')
        return (matches(data, expected) and isinstance(digest, str) and re.fullmatch('[0-9a-f]{64}', digest) is not None
                and data.get('afterSha256') == digest)
    if case == 'I27-external-editor-workspace-change':
        for key in ('caret', 'restart', 'primaryRoot', 'sdkChanges', 'hover', 'completion', 'finalState'):
            del expected[key]
        final = data.get('finalState')
        return (valid_restart(data.get('restart'), DECLARATION, len('r28ExternalTarget'), widget=True) and matches(data, expected)
                and type(data.get('caret')) is int and DECLARATION <= data['caret'] < DECLARATION + len('r28ExternalTarget')
                and valid_external_sdk_changes(data) and valid_modifier_hover(data.get('hover'), EXTERNAL_SOURCE, 'r28ExternalTarget')
                and valid_field_completion(data.get('completion'), EXTERNAL_COMPLETION_BEFORE, EXTERNAL_COMPLETION_AFTER)
                and matches(final, EXTERNAL_FINAL))
    if case == 'U23-resolution-notifications':
        del expected['actions']
        actions = data.get('actions')
        return (matches(data, expected) and isinstance(actions, list) and len(actions) == 2
                and all(matches(actual, required) for actual, required in zip(actions, NOTIFICATION_ACTIONS)))
    if case == 'U24-native-icon-sheet':
        del expected['icons']
        icons = data.get('icons')
        if not matches(data, expected) or not isinstance(icons, list) or len(icons) != len(ICON_NAMES):
            return False
        for item, name in zip(icons, ICON_NAMES):
            if not isinstance(item, dict) or item.get('name') != name:
                return False
            w, h, ink = (item.get(k) for k in ('width', 'height', 'ink'))
            if not all(type(v) is int for v in (w, h, ink)) or not (1 <= w <= 128 and 1 <= h <= 128 and 0 < ink <= w*h):
                return False
        return True
    return matches(data, expected)
