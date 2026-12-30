"""B7 Host only. Run the installed gopls CLI in fresh disposable modules, never inside an IDE."""
import difflib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'acceptance'))
import refactoring_fixtures as f

MOVES = ('moveSame', 'moveOther', 'moveConflict')
EXTRA = (*MOVES, 'existingTest', 'testConflict', 'methods', 'return', 'symbol', 'conflict', 'package', 'packageConflict')
REQUIRED = {'symbol', 'conflict', 'right', 'left', 'remove', 'quote'}


def inputs(key):
    files = {**f.FILES, 'go.mod': 'module example.invalid/b61\n\ngo 1.23.0\n'}
    if key in ('existingTest', 'testConflict'):
        name = 'TestDouble' if key == 'testConflict' else 'TestKeep'
        files[f.TEST] = f'package calc\n\nimport "testing"\n\nfunc {name}(t *testing.T) {{ t.Log("keep") }}\n'
    if key == 'methods':
        files[f.CODE] += '\ntype Reader interface { Read() int }\nvar _ Reader = Data{}\n'
    if key == 'return':
        files[f.CODE] += '\nfunc Broken() (int, error) { return 7 }\n'
    if key in MOVES:
        files[f.CODE] += """
// Score moves with its receiver methods.
type Score int
const bonus = 2
func (s Score) Total() int { return int(s) + bonus }
func (s Score) Twice() int { return 2 * s.Total() }
"""
        files[f.USE] += '\nfunc Score() int { return calc.Score(5).Twice() }\n'
        files['dest/dest.go'] = 'package dest\n\nconst Marker = 99\n'
        if key == 'moveConflict':
            files['dest/dest.go'] += 'type Score string\n'
    if key == 'packageConflict':
        files['taken/taken.go'] = 'package taken\n\nconst Keep = 9\n'
    return files


def arguments(key, source):
    if key in MOVES:
        return ['move_decl', 'example.invalid/b61/calc.Score',
                'calc/keep.go' if key == 'moveSame' else 'dest/dest.go']
    def point(start, end=None):
        def byte(i):
            return str(len(source[:i].encode()))
        return f.CODE + ':#' + byte(start) + (('-#' + byte(end)) if end is not None else '')
    if key in ('symbol', 'conflict', 'package', 'packageConflict'):
        target = dict(symbol='Joined', conflict='Occupied', package='maths', packageConflict='taken')[key]
        at = source.index('calc' if key.startswith('package') else 'Combine(first')
        return ['rename', '-w', point(at), target]
    if key in ('methods', 'return'):
        start = source.rindex('Data{}' if key == 'methods' else 'return 7')
        return ['codeaction', '-kind=quickfix', '-exec', '-write', point(start)]
    if key in ('existingTest', 'testConflict'):
        key = 'addTest'
    return ['codeaction', '-kind=' + f.CASES[key][0], '-exec', '-write', point(*f.span(key))]


def snapshot(root):
    return {p.relative_to(root).as_posix(): p.read_bytes().decode() for p in root.rglob('*') if p.is_file()}


def verify(key, before, after):
    changed = {p for p in before.keys() | after.keys() if before.get(p) != after.get(p)}
    if key in MOVES:
        dest = 'calc/keep.go' if key == 'moveSame' else 'dest/dest.go'
        if not (changed == ({f.CODE, dest} if key == 'moveSame' else {f.CODE, dest, f.USE}) and
                'type Score int' not in after[f.CODE] and 'type Score int' in after.get(dest, '') and
                '// Score moves with its receiver methods.' in after[dest]):
            return False
        if key == 'moveSame':
            return 'const Occupied = 17' in after[dest]
        return (all(x in after[dest] and x not in after[f.CODE] for x in
                    ('(s Score) Total()', '(s Score) Twice()', 'bonus = 2')) and
                'dest.Score(5).Twice()' in after[f.USE] and '"example.invalid/b61/dest"' in after[f.USE])
    if key == 'package':
        expected = {'calc/calc.go', 'calc/keep.go', 'maths/calc.go', 'maths/keep.go', f.USE}
        return (changed == expected and 'package maths' in after.get('maths/calc.go', '')
                and '"example.invalid/b61/maths"' in after[f.USE] and 'maths.Combine' in after[f.USE])
    if key in ('addTest', 'methodTest', 'existingTest', 'testConflict'):
        test = after.get(f.TEST, '')
        return (changed == {f.TEST} and 'func Test' in test and 'testing' in test and
                ('.Value(' if key == 'methodTest' else 'Double(') in test and
                (f.TEST not in before or test.count('t.Log("keep")') == 1))
    if key == 'newFile':
        new = list(after.keys() - before.keys())
        return (len(new) == 1 and changed == {f.CODE, *new} and new[0].startswith('calc/') and
                new[0].endswith('.go') and 'func Double(' in after[new[0]] and 'func Double(' not in after[f.CODE])
    if key in ('right', 'left', 'remove', 'symbol'):
        if changed != {f.CODE, f.USE}:
            return False
        if key == 'symbol':
            return all(after[p] == before[p].replace('Combine', 'Joined') for p in changed)
        if key == 'remove':
            return 'spare' not in after[f.CODE] and 'calc.Unused(5)' in after[f.USE]
        return all(after[p] == text for p, text in f.expected().items())
    if changed != {f.CODE} or not all(comment in after[f.CODE] for comment in
                                    ('// Keep this comment.', '// Combine keeps both arguments.')):
        return False
    text = after[f.CODE]
    return {
        'function': text.count('func ') > before[f.CODE].count('func '),
        'method': len(re.findall(r'func \(\w+ Data\)', text)) >= 2,
        'variable': text.count(':=') > before[f.CODE].count(':='),
        'inlineVariable': 'item :=' not in text,
        'inlineCall': 'Double(n)' not in text,
        'struct': 'SomeValue:' in text and 'Label:' in text,
        'switch': 'case Hot:' in text,
        'invert': 'm != Hot' in text,
        'quote': '`warm`' in text,
        'split': '[]int{1, 2, 3}' not in text,
        'join': '[]int{4, 5}' in text,
        'addTags': 'json:"some_value"' in text,
        'removeTags': 'json:"label"' not in text,
        'return': 'return 7, nil' in text,
        'methods': bool(re.search(r'func \([^)]*Data\) Read\(', text)),
    }.get(key, False)


def probe(root, key, go, gopls):
    before = inputs(key)
    for name, text in before.items():
        path = root / name
        path.parent.mkdir(exist_ok=True, parents=True)
        path.write_bytes(text.encode())
    args = arguments(key, before[f.CODE])
    # Never synthesize form replies. Only inventory operations requiring the non-standard dialog.
    if key in ('interface', 'move'):
        args = [a for a in args if a not in ('-exec', '-write')]
    result = subprocess.run([gopls, *args], cwd=root, stdin=subprocess.DEVNULL, capture_output=True, timeout=60)
    after = snapshot(root)
    evidence = dict(exit=result.returncode, diff={name: list(difflib.unified_diff(
        before.get(name, '').splitlines(True), after.get(name, '').splitlines(True), n=2))
        for name in sorted(before.keys() | after.keys()) if before.get(name) != after.get(name)})
    if key in ('interface', 'move'):
        if result.returncode or before != after:
            return dict(evidence, status='FAILED')
        return dict(evidence, status='DIALOG_UNTESTED' if result.stdout.strip() else 'NOT_OFFERED')
    if result.returncode and before == after:
        if key in MOVES and re.search(rb'unknown (?:command|subcommand)|not a .*command', result.stderr, re.I):
            return dict(evidence, status='UNSUPPORTED')
        if key in ('conflict', 'moveConflict') and re.search(rb'conflict|already declared|would change|already (?:has|exists|defined)', result.stderr, re.I):
            return dict(evidence, status='REJECTED')
        if b'no matching code action' in result.stderr:
            return dict(evidence, status='NOT_OFFERED')
        if key in ('testConflict', 'packageConflict', 'package') and re.search(
                rb'already exists|conflict|not supported|unsupported|already declared', result.stderr, re.I):
            return dict(evidence, status='REJECTED' if key.endswith('Conflict') else 'UNSUPPORTED')
        return dict(evidence, status='FAILED')
    if result.returncode or key in ('conflict', 'packageConflict', 'moveConflict') or not verify(key, before, after):
        return dict(evidence, status='FAILED')
    test = subprocess.run([go, 'test', '-count=1', './...'], cwd=root, stdin=subprocess.DEVNULL,
                          capture_output=True, timeout=120)
    return dict(evidence, status='FAILED' if test.returncode else 'TESTED', goTest=test.returncode)


def main():
    go, gopls = os.environ['GO_CHECK_EXECUTABLE'], os.environ['GO_CHECK_GOPLS']
    report = {}
    failed = False
    for key in (*f.CASES, *EXTRA):
        with tempfile.TemporaryDirectory(prefix='b7-') as name:
            try:
                report[key] = probe(Path(name), key, go, gopls)
            except (OSError, subprocess.TimeoutExpired, UnicodeError) as error:
                report[key] = dict(status='FAILED', error=type(error).__name__)
        status = report[key]['status']
        failed |= status == 'FAILED' or (key in REQUIRED and status not in ('TESTED', 'REJECTED'))
        print('B7', key, status, flush=True)
        Path('host-b7.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
    return int(failed)


if __name__ == '__main__':
    sys.exit(main())
