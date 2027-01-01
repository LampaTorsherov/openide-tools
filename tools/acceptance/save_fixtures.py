"""I13 runs on an independent, disposable module with no Git remotes."""
import json
import os
import subprocess

CASE = 'I13-editor-imports'
TRACE = f'execution-traces/{CASE}-save.json'
PREFIX = 'example.invalid/saveprobe/lib'
PACKAGE = 'package saveprobe\n\n'
GIT_IDENTITY = {'user.name': 'Go Tools I13', 'user.email': 'i13@example.invalid'}
BASE = {
    'go.mod': 'module example.invalid/saveprobe\n\ngo 1.23.0\n',
    'message.go': PACKAGE + 'func message() string { return "" }\n',
    'mode.go': PACKAGE + 'const mode = 1\n',
    'lib/value.go': 'package lib\n\nconst N = 2\n',
    'peer/value.go': 'package peer\n\nconst N = 3\n',
}


def git(directory, *args):
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith('GIT_')}
    env.update(GIT_CONFIG_NOSYSTEM='1', GIT_CONFIG_GLOBAL=os.devnull, GIT_TERMINAL_PROMPT='0')
    return subprocess.run(['git', *args], cwd=directory, env=env, check=True,
                          stdout=subprocess.PIPE, timeout=15).stdout.decode("utf-8")


def prepare(root):
    directory = root / 'save-probe'
    directory.mkdir()
    for name, text in BASE.items():
        path = directory / name
        path.parent.mkdir(exist_ok=True)
        path.write_text(text, encoding='utf-8', newline='\n')
    git(directory, 'init', '-q', '--template=', '--initial-branch=save-probe')
    git(directory, 'config', '--local', 'core.autocrlf', 'false')
    # Run Commit Checks asks for an identity even though this repo never commits.
    for key, value in GIT_IDENTITY.items():
        git(directory, 'config', '--local', key, value)
    git(directory, 'add', '--', *BASE)
    verify(directory)
    return directory


def verify(directory):
    if not (directory / '.git').is_dir() or (directory / '.git').is_symlink():
        raise ValueError('Missing private Git directory')
    for key, value in GIT_IDENTITY.items():
        try:
            values = git(directory, 'config', '--local', '--get-all', key).splitlines()
        except subprocess.CalledProcessError as error:
            raise ValueError(f'Missing local save-probe {key}') from error
        if values != [value]:
            raise ValueError(f'Unexpected local save-probe {key}')
    if (git(directory, 'remote') or git(directory, 'for-each-ref')
            or git(directory, 'symbolic-ref', 'HEAD').strip() != 'refs/heads/save-probe'
            or sorted(git(directory, 'ls-files').splitlines()) != sorted(BASE)):
        raise ValueError('Unexpected Git state')
    if any(git(directory, 'show', ':' + name) != text for name, text in BASE.items()):
        raise ValueError('The IDE changed the staged fixture')


REPO = f'execution-traces/{CASE}-repository.json'
IMPORTS = f'import (\n\t"os"\n\n\t"{PREFIX}"\n\t"example.invalid/saveprobe/peer"\n)\n\n'
BODY = 'func message() string {\n\treturn fmt.Sprint(peer.N, lib.N)\n}\n'
RAW = PACKAGE + IMPORTS + BODY.replace('return ', 'return   ')
INPUT = RAW.replace('return   ', 'return    ')
ORGANIZED = (PACKAGE + f'import (\n\t"fmt"\n\n\t"example.invalid/saveprobe/peer"\n\n\t"{PREFIX}"\n)\n\n' + BODY)
FORMAT_INPUT = ORGANIZED.replace('return ', 'return   ')
IMPORT_INPUT = PACKAGE + IMPORTS + BODY
MODE = PACKAGE + 'const mode=0755\n'
STANDARD = PACKAGE + 'const mode = 0755\n'
STRICT = PACKAGE + 'const mode = 0o755\n'
NESTED = 'package lib\n\nconst N = 4\n'
NESTED_INPUT = NESTED.replace(' = ', '=  ')
EXPECTED = {**BASE, 'message.go': ORGANIZED, 'mode.go': STANDARD, 'lib/value.go': NESTED}
UNGROUPED_BODY = BODY.replace('peer.N, lib.N', 'lib.N, peer.N')
UNGROUPED = PACKAGE + IMPORTS.replace('"os"', '"fmt"') + UNGROUPED_BODY
STEPS = [
    ('SaveDocument', [False, False], [('message.go', RAW, RAW)]),
    ('SaveAll', [True, True], [('message.go', INPUT, ORGANIZED), ('mode.go', MODE, STANDARD)]),
    ('SaveDocument', [False, True], [('message.go', PACKAGE + IMPORTS + UNGROUPED_BODY, UNGROUPED)]),
    ('SaveDocument', [True, False], [('mode.go', MODE.replace('=', '  ='), STRICT)]),
]


def repository(root):
    directory = root / 'save-probe'
    verify(directory)
    files = {name: (directory / name).read_bytes().decode('utf-8') for name in BASE}
    if files not in (EXPECTED, {**EXPECTED, 'message.go': FORMAT_INPUT}):
        raise ValueError('Unexpected Go sources after closing the save project')
    return dict(runId=root.name, files=files, refs=[], remotes=[], index=BASE)


def flags(values):
    return isinstance(values, list) and len(values) == 2 and all(type(x) is bool for x in values)


def snapshot(row, name, text):
    return (isinstance(row, dict) and row.get('name') == name and row.get('disk') == row.get('document') == text
            and all(type(row.get(key)) is int and row[key] > 0 for key in ('stamp', 'writes', 'changes')))


def format_advanced(report, run_id):
    """For an unchanged file, require the pinned IDE's handler and a subsequent check within this dispatch."""
    if report is None or not isinstance(run_id, str) or not run_id:
        return False
    marker = f' - STDOUT - GO ACCEPTANCE I13 {run_id} commitFormat '
    check = 'AbstractCommitWorkflow - Running commit check: '
    handler = check + 'com.intellij.openapi.vcs.checkin.ReformatBeforeCheckinHandler@'
    phase = 0
    try:
        with (report / 'logs/idea.log').open(encoding='utf-8', errors='replace') as stream:
            for line in stream:
                if marker in line:
                    if phase == 0 and line.rstrip().endswith(marker + 'begin'):
                        phase = 1
                    elif phase == 3 and line.rstrip().endswith(marker + 'unchanged'):
                        phase = 4
                    else:
                        return False
                elif 0 < phase < 4:
                    if ' ERROR - ' in line or ' SEVERE - ' in line:
                        return False
                    if handler in line:
                        if phase != 1:
                            return False
                        phase = 2
                    elif phase == 2 and check in line:
                        phase = 3
    except OSError:
        return False
    return phase == 4


def expected_files(trace):
    fmt = trace.get('commitFormat')
    if isinstance(fmt, dict) and fmt.get('outcome') == 'unchanged':
        return {**EXPECTED, 'message.go': FORMAT_INPUT}
    return EXPECTED


def commit_step(row, toggles, source, expected):
    return (isinstance(row, dict) and row.get('action') == 'Vcs.RunCommitChecks'
            and row.get('included') == 'message.go' and row.get('messagePresent') is True
            and flags(row.get('flags')) and row['flags'] == toggles
            and snapshot(row.get('before'), 'message.go', source)
            and snapshot(row.get('after'), 'message.go', expected)
            and (row['after'] == row['before'] if source == expected else
                 all(row['after'][k] > row['before'][k] for k in ('writes', 'changes'))))


def valid_save_undo(data, report):
    # The explicit import-only Undo has its own exact source check. Here
    # either import state can coexist with any spacing entered or saved.
    text, observation = data.get('undo'), data.get('saveUndo')
    if not isinstance(observation, dict) or text not in (
            source.replace('return ', spacing)
            for source in (IMPORT_INPUT, ORGANIZED) for spacing in ('return ', 'return   ', 'return    ')):
        return False
    mode = observation.get('mode')
    if mode not in (MODE, STANDARD, BASE['mode.go']):
        return False
    if not all(type(observation.get(k)) is bool for k in ('confirmed', 'redoBefore', 'redoAfter')):
        return False
    if not all(type(observation.get(k)) is int and observation[k] >= 0 for k in ('messageChanges', 'modeChanges')):
        return False
    if (text != ORGANIZED and not observation['messageChanges']) or (mode != STANDARD and not observation['modeChanges']):
        return False
    if observation['confirmed']:
        if report is None or not data.get('runId'):
            return False
        try:
            click = json.loads((report / 'execution-traces' / f'{CASE}-undo-confirmation-click.json').read_text(encoding='utf-8'))
        except (OSError, ValueError):
            return False
        return (isinstance(click, dict) and click.get('runId') == data['runId'] and click.get('phase') == 'undo'
                and click.get('button') == 'OK' and click.get('aimed') is True
                and click.get('observation') == 'AWT_PRE_DISPATCH'
                and click.get('events') == ['press', 'release', 'action']
                and all(type(click.get(k)) is int and click[k] == 1 for k in ('pressed', 'released', 'actions')))
    return (observation['messageChanges'] > 0 or observation['modeChanges'] > 0
            or (not observation['redoBefore'] and observation['redoAfter']))


def valid(data, report=None):
    initial = data.get('initialFlags')
    if not (flags(initial) and flags(data.get('restoredFlags')) and data['restoredFlags'] == initial
            and data.get('restored') is True and flags(data.get('disabled')) and not any(data['disabled'])
            and valid_save_undo(data, report)):
        return False
    for key, strict, prefix in [('standard', False, PREFIX), ('strict', True, '')]:
        config = data.get(key)
        if not (isinstance(config, dict) and config.get('gofumpt') is strict and config.get('local') == prefix
                and all(type(config.get(cap)) is bool for cap in ('range', 'onType'))):
            return False
    steps = data.get('steps')
    if not isinstance(steps, list) or len(steps) != len(STEPS):
        return False
    last = {}
    for row, (action, toggles, files) in zip(steps, STEPS):
        if not (isinstance(row, dict) and row.get('action') == action and flags(row.get('flags'))
                and row['flags'] == toggles and row.get('before') == [src for _, src, _ in files]
                and all(isinstance(row.get(k), list) and len(row[k]) == len(files)
                        for k in ('after', 'repeat', 'initialWrites')) and row['after'] == row['repeat']):
            return False
        for (name, _, text), start, end, repeat in zip(files, row['initialWrites'], row['after'], row['repeat']):
            if not (snapshot(end, name, text) and snapshot(repeat, name, text)
                    and type(start) is int and start >= last.get(name, 0)
                    and 1 <= end['writes'] - start <= (2 if any(toggles) else 1)):
                return False
            last[name] = end['writes']
    project, fmt, imports = data.get('project'), data.get('commitFormat'), data.get('commitImports')
    if not isinstance(fmt, dict) or fmt.get('outcome') not in ('formatted', 'unchanged'):
        return False
    unchanged = fmt['outcome'] == 'unchanged'
    if unchanged and not format_advanced(report, data.get('runId')):
        return False
    result = expected_files(data)['message.go']
    return (isinstance(project, dict) and project.get('action') == 'ReformatCode'
            and project.get('before') == [MODE, NESTED_INPUT]
            and isinstance(project.get('prepared'), list) and len(project['prepared']) == 2
            and snapshot(project['prepared'][0], 'mode.go', MODE)
            and snapshot(project['prepared'][1], 'lib/value.go', NESTED_INPUT)
            and project['prepared'][0]['writes'] > last['mode.go']
            and isinstance(project.get('after'), list) and len(project['after']) == 2
            and snapshot(project['after'][0], 'mode.go', STANDARD) and snapshot(project['after'][1], 'lib/value.go', NESTED)
            and all(end[key] > start[key] for start, end in zip(project['prepared'], project['after'])
                    for key in ('changes', 'writes'))
            and commit_step(fmt, [True, False], FORMAT_INPUT, result)
            and fmt['before']['writes'] > last['message.go']
            and commit_step(imports, [False, True], RAW if unchanged else IMPORT_INPUT, result)
            and all(imports['before'][key] > fmt['after'][key] for key in ('changes', 'writes'))
            and imports['before']['stamp'] != fmt['after']['stamp'])
