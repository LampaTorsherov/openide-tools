from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import check_refactoring as b
from check_refactoring import f


class RefactoringTests(unittest.TestCase):
    def test_same_ranges_for_cli_and_ide(self):
        for query in f.positions():
            key = query['id']
            with self.subTest(key):
                args = b.arguments(key, f.SOURCE)
                start, end = (int(i) for i in args[-1].split(':#')[-1].split('-#'))
                self.assertEqual(f.SOURCE.encode()[start:end].decode(), f.CASES[key][1])
                self.assertEqual(args[1], '-kind=' + query['kind'])
                for offset, field in ((start, 'start'), (end, 'end')):
                    line, col = query[field]
                    prefix = ''.join(f.SOURCE.splitlines(True)[:line]) + f.SOURCE.splitlines()[line][:col]
                    self.assertEqual(len(prefix.encode()), offset)

    def test_rejects_partial_extra_or_duplicate_changes(self):
        before = b.inputs('right')
        after = {**before, **f.expected()}
        self.assertTrue(b.verify('right', before, after))
        for bad in ({f.USE: before[f.USE]}, {'extra.go': ''},
                    {f.CODE: after[f.CODE] * 2}, {f.USE: after[f.USE].replace('calc.', '')}):
            self.assertFalse(b.verify('right', before, {**after, **bad}))
        self.assertFalse(b.verify('newFile', before, {**before, 'calc/double.go': 'func Double('}))

    def test_conflict_requires_no_partial_write(self):
        for changed in (True, False):
            def run(args, cwd, **kwargs):
                if changed:
                    (cwd / f.USE).write_bytes(b'corrupt')
                return subprocess.CompletedProcess(args, 1, b'', b'name conflict')
            with tempfile.TemporaryDirectory() as temp, patch.object(subprocess, 'run', run):
                result = b.probe(Path(temp), 'conflict', 'go', 'gopls')
                self.assertEqual(result['status'], 'FAILED' if changed else 'REJECTED')

    def test_actions_never_infer_success_from_listing(self):
        for key in ('move', 'interface'):
            with tempfile.TemporaryDirectory() as temp, patch.object(subprocess, 'run') as run:
                run.return_value = subprocess.CompletedProcess([], 0, b'command', b'')
                result = b.probe(Path(temp), key, 'go', 'gopls')
                self.assertEqual(result['status'], 'DIALOG_UNTESTED')
                self.assertNotIn('-exec', run.call_args.args[0])

    def test_changed_package_must_pass(self):
        for code in (1, 0):
            def run(args, cwd, **kwargs):
                if args[0] == 'gopls':
                    for name, text in f.expected().items():
                        (cwd / name).write_bytes(text.encode())
                    return subprocess.CompletedProcess(args, 0)
                self.assertEqual(args, ['go', 'test', '-count=1', './...'])
                return subprocess.CompletedProcess(args, code)
            with tempfile.TemporaryDirectory() as temp, patch.object(subprocess, 'run', run):
                result = b.probe(Path(temp), 'right', 'go', 'gopls')
                self.assertEqual(result['status'], 'FAILED' if code else 'TESTED')

    def test_move_requires_receiver_closure_and_import(self):
        before = b.inputs('moveOther')
        after = {**before, f.CODE: f.SOURCE, 'dest/dest.go': before['dest/dest.go'] + before[f.CODE][len(f.SOURCE):],
                 f.USE: before[f.USE].replace('calc.Score', 'dest.Score').replace(
                     'package caller', 'package caller\nimport "example.invalid/b61/dest"')}
        self.assertTrue(b.verify('moveOther', before, after))
        for missing in ('bonus = 2', '(s Score) Twice()', '(s Score) Total()'):
            self.assertFalse(b.verify('moveOther', before, {**after, 'dest/dest.go': after['dest/dest.go'].replace(missing, '')}))
        self.assertFalse(b.verify('moveOther', before, {**after, f.USE: before[f.USE]}))
        self.assertEqual(b.arguments('moveOther', f.SOURCE)[0], 'move_decl')
        self.assertIn('-kind=refactor.extract.toNewFile', b.arguments('newFile', f.SOURCE))

    def test_windows_absolute_paths_preserve_byte_positions(self):
        from pathlib import PureWindowsPath
        root = PureWindowsPath(r'D:\a\_temp\b7 проба')
        args = b.arguments('right', f.SOURCE, root)
        self.assertEqual(args[-1].split(':#')[0], str(root / f.CODE))
        self.assertEqual(args[-1].split(':#')[1], b.arguments('right', f.SOURCE)[-1].split(':#')[1])
        self.assertEqual(b.arguments('moveSame', f.SOURCE, root)[-1], str(root / 'calc/keep.go'))

    def test_cli_failure_retains_bounded_stderr(self):
        with tempfile.TemporaryDirectory() as temp, patch.object(subprocess, 'run') as run:
            root = Path(temp).resolve()
            run.return_value = subprocess.CompletedProcess([], 2, b'', (str(root) + '/calc ' + 'x' * 4000).encode())
            result = b.probe(root, 'function', 'go', 'gopls')
            self.assertEqual(result['status'], 'FAILED')
            self.assertTrue(result['stderr'].startswith('<fixture>/calc'))
            self.assertEqual(len(result['stderr']), 2000)
            self.assertEqual(result['diff'], {})

    def test_duplicate_test_is_only_blocked_on_specific_compiler_failure(self):
        for diagnostic, status in [(b'TestDouble redeclared in this block', 'BLOCKED_DUPLICATE'),
                                   (b'cannot import module', 'FAILED'), (b'', 'FAILED')]:
            def run(args, cwd, **kwargs):
                if args[0] == 'gopls':
                    path = cwd / f.TEST
                    path.write_bytes(path.read_bytes() + b'\nfunc TestDouble(t *testing.T) { Double(1) }\n')
                    return subprocess.CompletedProcess(args, 0, b'', b'')
                return subprocess.CompletedProcess(args, int(bool(diagnostic)), b'', diagnostic)
            with tempfile.TemporaryDirectory() as temp, patch.object(subprocess, 'run', run):
                root = Path(temp)
                result = b.probe(root, 'testConflict', 'go', 'gopls')
                self.assertEqual(result['status'], status)
                self.assertEqual(b.snapshot(root), b.inputs('testConflict'))
                self.assertEqual(set(result['proposedDiff']), {f.TEST})
                self.assertEqual(result['diff'], {})

    @staticmethod
    def rename(root, target='maths', per_file=False):
        changes = []
        for name in (f.CODE, 'calc/keep.go', f.USE):
            edits = []
            for n, line in enumerate(f.FILES[name].splitlines()):
                for match in b.re.finditer('calc', line):
                    edits.append(dict(newText=target, range=dict(start=dict(line=n, character=match.start()),
                                                               end=dict(line=n, character=match.end()))))
            changes.append(dict(textDocument=dict(uri=(root / name).as_uri()), edits=edits))
        for name in (['calc.go', 'keep.go'] if per_file else ['']):
            changes.append(dict(kind='rename', oldUri=(root / 'calc' / name).as_uri(),
                                newUri=(root / target / name).as_uri()))
        if per_file:
            changes.append(dict(kind='delete', uri=(root / 'calc').as_uri()))
        return {'result': {'documentChanges': changes}}

    def test_package_rename_requires_every_edit_and_go_test(self):
        for per_file, code in [(True, 0), (False, 0), (False, 1)]:
            with tempfile.TemporaryDirectory() as temp, patch.object(b.b7_package, 'request') as rpc:
                root = Path(temp).resolve()
                rpc.return_value = self.rename(root, per_file=per_file)
                def run(args, cwd, **kwargs):
                    self.assertEqual(args, ['go', 'test', '-count=1', './...'])
                    self.assertNotEqual(root, cwd)
                    self.assertTrue(b.verify('package', b.inputs('package'), b.snapshot(cwd)))
                    return subprocess.CompletedProcess(args, code, b'', b'')
                with patch.object(subprocess, 'run', run):
                    result = b.probe(root, 'package', 'go', 'gopls')
                self.assertEqual(result['status'], 'FAILED' if code else 'TESTED')
                self.assertEqual(b.snapshot(root), b.inputs('package'))

    def test_package_rejects_unexpected_scope_and_partial_edits(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp).resolve()
            for case in ['caller', 'missing', 'outside', 'overwrite', 'extra']:
                edit = self.rename(root)['result']
                changes = edit['documentChanges']
                if case == 'caller':
                    changes[2]['edits'].pop()
                elif case == 'missing':
                    changes.pop()
                elif case == 'outside':
                    changes[-1]['newUri'] = (root.parent / 'maths').as_uri()
                elif case == 'overwrite':
                    changes[-1]['options'] = {'overwrite': True}
                else:
                    changes.append(dict(kind='delete', uri=(root / 'go.mod').as_uri()))
                with self.subTest(case=case), self.assertRaises(ValueError):
                    b.b7_package.rename_plan(root, b.inputs('package'), edit, 'maths')

    def test_package_conflict_separates_server_and_host(self):
        with tempfile.TemporaryDirectory() as temp, patch.object(b.b7_package, 'request') as rpc:
            root = Path(temp).resolve()
            for reply, status in [
                    (self.rename(root, 'taken'), 'BLOCKED_DESTINATION'),
                    (dict(error=dict(message='invalid package identifier: "taken" is not empty')), 'REJECTED'),
                    (dict(error=dict(message='missing toolchain')), 'FAILED')]:
                rpc.return_value = reply
                result = b.probe(root, 'packageConflict', 'go', 'gopls')
                self.assertEqual(result['status'], status)
                self.assertEqual(b.snapshot(root), b.inputs('packageConflict'))
