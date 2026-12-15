"""Independent, fail-closed proof contracts for R28-F2.

Fixture values below are used only by the Python contract self-tests. IDE proof
must come from the actual registered actions, native model and painted icons.
"""
import re

SCREENSHOTS = {
    'I25-toolbar-build': ('toolbar', 'completed'),
    'I26-failed-build-old-artifact': ('seed-completed', 'completed'),
    'I27-external-editor-workspace-change': ('automatic', 'completed'),
    'U23-resolution-notifications': ('details', 'settings', 'recovered'),
    'U24-native-icon-sheet': ('icons',),
    'U25-run-capability-boundary': ('test-options',),
}
ICON_NAMES = ('goFile', 'goTestFile', 'goModule', 'goSum', 'goWorkspace', 'goWorkspaceSum',
              'goProject', 'goSdk', 'goDependency', 'goVendor', 'goLocalReplace', 'goBuild', 'goTest', 'goTool')
FILE_ICONS = dict(zip(('source.go', 'source_test.go', 'go.mod', 'go.sum', 'go.work', 'go.work.sum'), ICON_NAMES[:6]))
FILE_ICONS['unrelated.txt'] = 'none'
EXTERNAL_SOURCE = 'package demand\n\nfunc r28ExternalTarget() int { return 7 }\nfunc use() int { return r28ExternalTarget() }\n'
DECLARATION = EXTERNAL_SOURCE.index('r28ExternalTarget')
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
                    restart=restart_fixture(DECLARATION, widget=True))
    if case == 'U23-resolution-notifications':
        return dict(actions=[dict(row) for row in NOTIFICATION_ACTIONS], firstExpired=True,
                    distinctManualWarning=True, recoveryExpired=True, recovered=True)
    if case == 'U24-native-icon-sheet':
        return dict(icons=[dict(name=name, width=16, height=16, ink=100) for name in ICON_NAMES],
                    fileIcons=dict(FILE_ICONS), visualApproval=False)
    if case == 'U25-run-capability-boundary':
        return dict(targets=['PACKAGE', 'DIRECTORY'], modes=['TEST', 'BENCHMARK', 'FUZZ'],
                    unsupportedControls=[], delveVisible=True, debugRunner=False, originalUnchanged=True)
    raise ValueError(f'Unknown F2 case {case}')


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
        del expected['caret']; del expected['restart']
        return (valid_restart(data.get('restart'), DECLARATION, len('r28ExternalTarget'), widget=True) and matches(data, expected) and type(data.get('caret')) is int
                and DECLARATION <= data['caret'] < DECLARATION + len('r28ExternalTarget'))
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
