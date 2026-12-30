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
