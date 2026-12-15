"""Independent expected outcomes for R28-C project-model evidence."""
import base64
import re

WORKSPACE = 'U10-workspace-replace-undo'
INVALID = 'U11-wizard-invalid-plans'
CREATION_CASES = {
    'U12-wizard-create-module': 'MODULE',
    'U13-wizard-create-workspace': 'WORKSPACE',
    'U14-wizard-create-empty': 'EMPTY',
    'U26-wizard-module-no-sample': 'MODULE',
    'U27-wizard-empty-workspace': 'WORKSPACE',
}
REJECTIONS = {
    'invalid-module': 'Invalid Go module path.',
    'invalid-directive': 'Invalid Go directive.',
    'relative-member': 'Workspace member must be an absolute local path.',
    'missing-member': 'Every workspace member must be an existing Go module directory',
    'duplicate-member': 'Duplicate workspace member',
    'lower-directive': "Workspace Go directive is lower than a member's required Go 1.23.0",
    'collision': 'Existing Go manifest; open this project instead of reinitializing it',
    'sample-collision': 'A planned file already exists',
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
    INVALID: tuple(REJECTIONS),
    **{case: ('plan', 'created') for case in CREATION_CASES},
}


def creation_expected(case):
    kind = CREATION_CASES[case]
    name = 'create-' + kind.lower()
    files = dict(PROJECT_FILES[kind])
    members = {'member': PROTECTED_FILES['member/go.mod']} if kind == 'WORKSPACE' else {}
    resolution = None
    if case == 'U26-wizard-module-no-sample':
        name += '-no-sample'
        files.pop('main.go')
    elif case == 'U27-wizard-empty-workspace':
        name += '-empty'
        files = {'go.work': 'go 1.23.0\n'}
        members = {}
    if case in ('U14-wizard-create-empty', 'U26-wizard-module-no-sample', 'U27-wizard-empty-workspace'):
        resolution = dict(status='RESOLVED', projection='CURRENT', packages=[], diagnostics=0,
                          members=int(kind == 'MODULE'), activeWorkspace=kind == 'WORKSPACE')
    return name, files, members, resolution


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


def valid_project_evidence(case, data):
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
        for name, message in REJECTIONS.items():
            row = plans[name]
            if (not isinstance(row, dict) or not isinstance(row.get('message'), str) or message not in row['message']
                    or row.get('tree') != tree or not _int(row.get('projects'), 1) or row['projects'] != projects
                    or not _int(row.get('sdks')) or row['sdks'] != sdks):
                return False
        return True
    if case in CREATION_CASES:
        kind = CREATION_CASES[case]
        name, files, members, resolution = creation_expected(case)
        directory = _path(data.get('directory'))
        sdk = _path(data.get('sdkHome'))
        roots = data.get('contentRoots')
        observed = data.get('resolution')
        if resolution is not None and (not isinstance(observed, dict) or any(type(observed.get(k)) is not type(v) or observed[k] != v for k, v in resolution.items())):
            return False
        return (data.get('kind') == kind and data.get('projectName') == name
                and _absolute(directory) and directory.endswith('/r28-wizard/' + name)
                and data.get('files') == data.get('filesAfterClose') == files
                and data.get('moduleType') == 'OPENIDE_GO_MODULE' and type(data.get('moduleCount')) is int and data['moduleCount'] == 1
                and isinstance(roots, list) and all(isinstance(p, str) for p in roots) and directory in map(_path, roots)
                and data.get('sdkInherited') is True and data.get('sdkType') == 'OpenIDE Go SDK'
                and _absolute(sdk) and sdk == _path(data.get('expectedSdkHome'))
                and isinstance(data.get('sdkVersion'), str) and re.fullmatch(r'go1\.\d+(?:\.\d+)?(?:(?:beta|rc)\d+)?', data['sdkVersion']) is not None
                and data.get('autoSync') is True and data.get('selection') == ''
                and data.get('membersBefore') == data.get('membersAfter') == members
                and _int(data.get('baselineOpenProjects'), 1) and _int(data.get('openProjectsAfterClose'), 1)
                and data['baselineOpenProjects'] == data['openProjectsAfterClose']
                and _int(data.get('baselineRegisteredSdks')) and _int(data.get('registeredSdksAfterClose'))
                and data['baselineRegisteredSdks'] == data['registeredSdksAfterClose'])
    return False
