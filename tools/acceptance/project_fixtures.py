"""Independent expected outcomes for R28-C project-model evidence."""
import base64
import re
from urllib.parse import quote, unquote, urlsplit

WORKSPACE = 'U10-workspace-replace-undo'
WORKSPACE_CLICKS = {
    ('cancel', 'entry'): 'Add replace…', ('cancel', 'form'): 'OK', ('cancel', 'preview'): 'Cancel',
    ('replace', 'entry'): 'Add replace…', ('replace', 'form'): 'OK', ('replace', 'preview'): 'OK',
    ('remove', 'entry'): 'Remove selected', ('remove', 'preview'): 'OK',
}
INVALID = 'U11-wizard-invalid-plans'
CONFIGURED = 'U28-wizard-configured-git-module'
GIT_EMPTY = 'U31-wizard-git-no-sample'
MULTI_APPLY = 'U29-project-multi-page-apply'
CREATION_CASES = {
    'U12-wizard-create-module': 'MODULE',
    'U13-wizard-create-workspace': 'WORKSPACE',
    'U14-wizard-create-empty': 'EMPTY',
    'U26-wizard-module-no-sample': 'MODULE',
    'U27-wizard-empty-workspace': 'WORKSPACE',
    CONFIGURED: 'MODULE',
    GIT_EMPTY: 'MODULE',
}
REJECTIONS = {
    'invalid-module': ('module', 0, 'Invalid Go module path.'),
    'invalid-directive': ('directive', 0, 'Invalid Go directive.'),
    'relative-member': ('members', 1, 'Line 1. Workspace member must be an absolute local path.'),
    'missing-member': ('members', 1, 'Line 1. Every workspace member must be an existing Go module directory.'),
    'duplicate-member': ('members', 3, 'Line 3. Duplicate workspace member.'),
    'lower-directive': ('directive', 0, "Workspace Go directive is lower than a member's required Go 1.23.0."),
    'collision': ('destination', 0, 'Existing Go manifest. Open this project or choose another name or location.'),
    'sample-collision': ('sample', 0, 'A planned file already exists (main.go). Clear Add sample main.go or choose another location.'),
}
PROTECTED_FILES = {
    'collision/go.mod': 'module example.invalid/r28-protected\n\ngo 1.23.0\n',
    'sample-collision/main.go': 'package main\n// existing user file\n',
    'member/go.mod': 'module example.invalid/r28-wizard-member\n\ngo 1.23.0\n',
    'member/member.go': 'package member\nfunc Value() int { return 7 }\n',
}
PROJECT_FILES = {
    'MODULE': {'go.mod': 'module example.invalid/r28-created\n\ngo 1.23.0\n',
               'main.go': 'package main\n\nimport "fmt"\n\nfunc main() {\n\tfmt.Println("Hello, Go!")\n}\n'},
    'WORKSPACE': {'go.work': 'go 1.23.0\n\nuse (\n\t"../member"\n)\n'},
    'EMPTY': {},
}
SCREENSHOTS = {
    WORKSPACE: ('cancel-preview', 'replace-preview', 'undo', 'redo', 'remove-preview'),
    INVALID: tuple(REJECTIONS) + tuple(f'{name}-corrected' for name in REJECTIONS),
    MULTI_APPLY: ('build-only', 'combined', 'cancel', 'restored'),
    **{case: ('plan', 'created') for case in CREATION_CASES},
    CONFIGURED: ('plan', 'created', 'reopened-tabs', 'reopened-empty'),
    'U14-wizard-create-empty': ('plan', 'created') + tuple('structure-'+page for page in ('Project','Modules','Workspace','Dependencies','Build','Environment','Analyzers','gopls','SDKs')),
}


def creation_expected(case):
    kind = CREATION_CASES[case]
    name = 'create-' + kind.lower()
    files = dict(PROJECT_FILES[kind])
    members = {'member': PROTECTED_FILES['member/go.mod']} if kind == 'WORKSPACE' else {}
    resolution = None
    if case == CONFIGURED:
        name += '-configured'
    elif case in ('U26-wizard-module-no-sample', GIT_EMPTY):
        name += '-git-no-sample' if case == GIT_EMPTY else '-no-sample'
        files.pop('main.go')
    elif case == 'U27-wizard-empty-workspace':
        name += '-empty'
        files = {'go.work': 'go 1.23.0\n'}
        members = {}
    if case in ('U14-wizard-create-empty', 'U26-wizard-module-no-sample', 'U27-wizard-empty-workspace', GIT_EMPTY):
        resolution = dict(status='RESOLVED', projection='CURRENT', packages=[], diagnostics=0,
                          members=int(kind == 'MODULE'), activeWorkspace=kind == 'WORKSPACE')
    return name, files, members, resolution


def creation_parent(case):
    return 'r28-wizard/Git Ω' if case == CONFIGURED else 'r28-wizard'


def expected_tree():
    return {**{name: 'directory' for name in ('collision', 'sample-collision', 'member')},
            **{name: base64.b64encode(text.encode()).decode() for name, text in PROTECTED_FILES.items()}}


def workspace_phases(uses):
    initial = 'go 1.23.0\n\nuse (\n' + ''.join('\t' + path + '\n' for path in uses) + ')\n'
    added = initial + '\nreplace example.invalid/r28-replacement => ../r28-c-alternate\n'
    return {phase: dict(text=added if replaced else initial,
                        dependencyRoot='r28-c-alternate' if replaced else 'r28-c-original',
                        source='LOCAL', replacementCount=int(replaced))
            for phase, replaced in (('before', False), ('cancel', False), ('replace', True),
                                    ('undo', False), ('redo', True), ('remove', False))}


def _int(value, minimum=0):
    return type(value) is int and value >= minimum


def _path(value):
    return value.replace('\\', '/').rstrip('/') if isinstance(value, str) else ''


def _absolute(value):
    return value.startswith('/') or re.match(r'^[A-Za-z]:/', value) is not None


def configured_fixture(directory, sdk):
    return dict(gitHead='ref: refs/heads/main', gitObjects=True,
                proxy='file://' + quote(directory.rsplit('/', 1)[0]) + '/offline-proxy/',
                observedProxy='file://' + quote(directory.rsplit('/', 1)[0]) + '/offline-proxy/',
                launcher=sdk + '/bin/go', toolchain='local', effectiveRoot=sdk,
                localMode='MOD', sharedMode='READONLY', packageFlags=['-mod=mod'],
                graph='RESOLVED', projection='CURRENT', package='example.invalid/r28-created',
                clientCount=1, serverName='gopls', sampleFile=directory + '/main.go')


def reopen_fixture():
    return dict(tabs=['main.go'], noTabs=[], noDemandClients=0, firstDisposed=True, secondDisposed=True, persistedRun=True, graph='RESOLVED', persistedTaskWithTabs=True, persistedTaskWithoutTabs=True)


def empty_structure_fixture():
    return dict(pages=['Project','Modules','Workspace','Dependencies','Build','Environment','Analyzers','gopls','SDKs'], action='OpenIDETools.GoProjectStructure', settingsUnchanged=True, diagnostics=0, status='RESOLVED')

def valid_reopen(row):
    expected = reopen_fixture()
    return isinstance(row, dict) and set(row) == set(expected) and all(type(row[k]) is type(v) and row[k] == v for k,v in expected.items())


def valid_configured(row, directory, sdk, selection):
    if not isinstance(row, dict):
        return False
    proxy = row.get('proxy')
    if not isinstance(proxy, str) or proxy != row.get('observedProxy'):
        return False
    try:
        uri = urlsplit(proxy)
    except ValueError:
        return False
    path = unquote(uri.path)
    if re.match(r'^/[A-Za-z]:/', path):
        path = path[1:]
    launcher = sdk + ('/bin/go.exe' if re.match(r'^[A-Za-z]:/', sdk) else '/bin/go')
    flags = row.get('packageFlags')
    return (uri.scheme == 'file' and not uri.netloc and not uri.query and not uri.fragment
            and _path(path) == directory.rsplit('/', 1)[0] + '/offline-proxy'
            and _path(selection) == _path(row.get('launcher')) == launcher
            and _path(row.get('effectiveRoot')) == sdk
            and isinstance(row.get('gitHead'), str) and re.fullmatch(r'ref: refs/heads/[^\s]+', row['gitHead']) is not None
            and row.get('gitObjects') is True
            and row.get('toolchain') == 'local' and row.get('localMode') == 'MOD' and row.get('sharedMode') == 'READONLY'
            and isinstance(flags, list) and all(isinstance(flag, str) for flag in flags)
            and [flag for flag in flags if flag.startswith('-mod=')] == ['-mod=mod']
            and row.get('graph') == 'RESOLVED' and row.get('projection') == 'CURRENT'
            and row.get('package') == 'example.invalid/r28-created'
            and type(row.get('clientCount')) is int and row['clientCount'] == 1 and row.get('serverName') == 'gopls'
            and _path(row.get('sampleFile')) == directory + '/main.go')


def multi_apply_fixture():
    return dict(buildOnly=dict(flags=['-ldflags=-s', '-v'], sameGraph=True, sameClient=True, rootEvents=0, transitions=[]),
                combined=dict(flags=['-ldflags=-w'], mode='MOD', transitions=['STALE', 'RESOLVING', 'RESOLVED'],
                              projection='CURRENT', graph='RESOLVED', effectiveFlags=['-mod=mod']),
                afterCancel=dict(flags=['-ldflags=-w'], mode='MOD'),
                restored=dict(flagsInherited=True, modeInherited=True, graph='RESOLVED', projection='CURRENT'))


def valid_multi_apply(data):
    before, combined, cancel, restored = (data.get(key) for key in ('buildOnly', 'combined', 'afterCancel', 'restored'))
    if not all(isinstance(row, dict) for row in (before, combined, cancel, restored)):
        return False
    transitions, flags = combined.get('transitions'), combined.get('effectiveFlags')
    return (before.get('flags') == ['-ldflags=-s', '-v'] and before.get('sameGraph') is True
            and before.get('sameClient') is True and type(before.get('rootEvents')) is int and before['rootEvents'] == 0
            and before.get('transitions') == []
            and combined.get('flags') == ['-ldflags=-w'] and combined.get('mode') == 'MOD'
            and combined.get('graph') == 'RESOLVED' and combined.get('projection') == 'CURRENT'
            and isinstance(transitions, list) and all(t in ('STALE', 'RESOLVING', 'RESOLVED') for t in transitions)
            and 'RESOLVING' in transitions and transitions[-1] == 'RESOLVED'
            and isinstance(flags, list) and all(isinstance(f, str) for f in flags)
            and [f for f in flags if f.startswith('-mod=')] == ['-mod=mod']
            and cancel == dict(flags=['-ldflags=-w'], mode='MOD')
            and restored.get('flagsInherited') is True and restored.get('modeInherited') is True
            and restored.get('graph') == 'RESOLVED' and restored.get('projection') == 'CURRENT')


def valid_rejection(row, expected):
    focus, line, message = expected
    correction = {'sample': 'space', 'destination': 'tab-and-rename'}.get(focus, 'backspace')
    if (not isinstance(row, dict) or row.get('message') != message or row.get('correction') != correction
            or row.get('cleared') is not True):
        return False
    layout = row.get('layout')
    if (not isinstance(layout, dict) or layout.get('focus') != focus or layout.get('description') != message
            or not _int(layout.get('line')) or layout['line'] != line
            or any(layout.get(k) is not True for k in ('gitHit', 'targetHit', 'focusable'))):
        return False
    for key in ('dialog', 'bounds', 'visibleBounds', 'git'):
        values = layout.get(key)
        if not isinstance(values, list) or len(values) != (2 if key == 'dialog' else 4) or not all(_int(v) for v in values):
            return False
    width, height = layout['dialog']
    x, y, w, h = layout['bounds']
    a, b, c, d = layout['git']
    return (layout['visibleBounds'] == layout['bounds'] and min(w, h, c, d) > 0
            and max(x + w, a + c) <= width and max(y + h, b + d) <= height
            and (x + w <= a or a + c <= x or y + h <= b or b + d <= y)
            and _int(layout.get('lastLineBottom'), 1) and layout['lastLineBottom'] <= h)


def valid_project_evidence(case, data):
    if case == MULTI_APPLY:
        return valid_multi_apply(data)
    if case == WORKSPACE:
        uses = data.get('uses')
        if uses not in (['.', '../r28-c-member'], ['.', '../r28-c-member', './member']):
            return False
        phases = data.get('phases')
        expected = workspace_phases(uses)
        clicks = data.get('previewClicks')
        return (isinstance(phases, dict) and phases == expected
                and all(_int(row.get('replacementCount')) for row in phases.values())
                and isinstance(clicks, dict) and set(clicks) == {'cancel', 'replace', 'remove'}
                and all(isinstance(row, dict) and row.get('button') == ('Cancel' if phase == 'cancel' else 'OK')
                        and row.get('aimed') is True
                        and all(type(row.get(key)) is int and row[key] == 1 for key in ('pressed', 'released'))
                        for phase, row in clicks.items()))
    if case == INVALID:
        tree = expected_tree()
        projects, sdks = data.get('baselineProjects'), data.get('baselineSdks')
        plans = data.get('plans')
        if (data.get('baselineTree') != tree or data.get('afterCancel') != tree
                or not _int(projects, 1) or not _int(sdks)
                or not isinstance(plans, dict) or set(plans) != set(REJECTIONS)):
            return False
        for name, expected in REJECTIONS.items():
            row = plans[name]
            if (not valid_rejection(row, expected)
                    or row.get('tree') != tree or not _int(row.get('projects'), 1) or row['projects'] != projects
                    or not _int(row.get('sdks')) or row['sdks'] != sdks):
                return False
        return True
    if case in CREATION_CASES:
        if case == GIT_EMPTY:
            git = data.get('git')
            if (not isinstance(git,dict) or not isinstance(git.get('head'),str) or not re.fullmatch(r'ref: refs/heads/[^\s]+',git['head'])
                    or git.get('objects') is not True or git.get('config') is not True or type(git.get('clients')) is not int or git['clients'] != 0
                    or not isinstance(git.get('openTabs'),list) or not all(isinstance(t,str) and not t.endswith('.go') for t in git['openTabs'])):
                return False
        if case == 'U14-wizard-create-empty':
            row=data.get('emptyStructure'); expected=empty_structure_fixture()
            if not isinstance(row,dict) or set(row)!=set(expected) or not all(type(row[k]) is type(v) and row[k]==v for k,v in expected.items()): return False
        kind = CREATION_CASES[case]
        name, files, members, resolution = creation_expected(case)
        directory = _path(data.get('directory'))
        sdk = _path(data.get('sdkHome'))
        roots = data.get('contentRoots')
        observed = data.get('resolution')
        if resolution is not None and (not isinstance(observed, dict) or any(type(observed.get(k)) is not type(v) or observed[k] != v for k, v in resolution.items())):
            return False
        return (data.get('kind') == kind and data.get('projectName') == name
                and _absolute(directory) and directory.endswith('/' + creation_parent(case) + '/' + name)
                and data.get('files') == data.get('filesAfterClose') == files
                and data.get('moduleType') == 'OPENIDE_GO_MODULE' and type(data.get('moduleCount')) is int and data['moduleCount'] == 1
                and isinstance(roots, list) and all(isinstance(p, str) for p in roots) and directory in map(_path, roots)
                and data.get('sdkInherited') is True and data.get('sdkType') == 'OpenIDE Go SDK'
                and _absolute(sdk) and sdk == _path(data.get('expectedSdkHome'))
                and isinstance(data.get('sdkVersion'), str) and re.fullmatch(r'go1\.\d+(?:\.\d+)?(?:(?:beta|rc)\d+)?', data['sdkVersion']) is not None
                and data.get('autoSync') is True
                and (valid_configured(data.get('configured'), directory, sdk, data.get('selection')) and valid_reopen(data.get('reopen')) if case == CONFIGURED
                     else data.get('selection') == '' and data.get('configured') is None)
                and data.get('membersBefore') == data.get('membersAfter') == members
                and _int(data.get('baselineOpenProjects'), 1) and _int(data.get('openProjectsAfterClose'), 1)
                and data['baselineOpenProjects'] == data['openProjectsAfterClose']
                and _int(data.get('baselineRegisteredSdks')) and _int(data.get('registeredSdksAfterClose'))
                and data['baselineRegisteredSdks'] == data['registeredSdksAfterClose'])
    return False
