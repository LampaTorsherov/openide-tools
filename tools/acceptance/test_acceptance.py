import hashlib
import json
from pathlib import Path
import platform
import os
import stat
from argparse import Namespace
from unittest.mock import patch, Mock
import tempfile
import unittest
import zipfile
from io import BytesIO
import xml.etree.ElementTree as ET

import report
import isolation
import run_ide
import matrix
import final_r28
import editor_fixtures as ef
import save_fixtures as saves
import navigation_fixtures as nav
import refactoring_fixtures as b7
import project_fixtures as pf
import run_fixtures as rf
import focus_fixtures as ff
import native_sdk
import native_ci
import r28_coverage as rc
import r28_fixtures as rff
import f2_fixtures as f2
import h_fixtures as hf
import batch_fixtures as batch
import trust_fixtures as trust
import h13_fixtures as h13
import h14_fixtures as h14
import h15_fixtures as h15
import h16_fixtures as h16
import delve_fixtures as delve
import coverage_fixtures as cov
import trace_fixtures as tf
import opt_fixtures as opt
import cold_starts as cold


class ReportTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        (self.root / 'cases').mkdir()

    def tearDown(self):
        self.temp.cleanup()

    def write(self, name, obj):
        (self.root / name).write_text(json.dumps(obj))

    @staticmethod
    def formatting_proof(with_formatting, grouped):
        typed = ef.FORMAT_BEFORE.replace('42', '142')
        formatted = ef.FORMAT_AFTER.replace('42', '142')
        undone = ef.FORMAT_BEFORE if grouped else typed
        restored = formatted if with_formatting else typed
        fresh = ef.FORMAT_AFTER if with_formatting else ef.FORMAT_BEFORE
        def state(phase, text, available):
            return dict(phase=phase, text=text, selected=True, focused=True, redoAvailable=available)
        return dict(runId='fixture-run', action='ReformatCode', before=ef.FORMAT_BEFORE,
                    after=ef.FORMAT_AFTER, undo=ef.FORMAT_BEFORE, redo=fresh,
                    redoBehavior='WITH_FORMATTING' if with_formatting else 'WITHOUT_FORMATTING',
                    freshBeforeRedo=state('beforeRedo', ef.FORMAT_BEFORE, with_formatting),
                    freshAfterRedo=state('afterRedo', fresh, False),
                    controlBeforeRedo=state('controlBeforeRedo', undone, grouped or with_formatting),
                    controlAfterRedo=state('controlAfterRedo', restored, False),
                    controls=dict(controlTyped=typed, controlTypedUndo=ef.FORMAT_BEFORE,
                                  controlTypedRedo=typed, controlFormat=formatted,
                                  controlFormatUndo=undone, controlFormatRedo=restored, controlFinal=formatted))

    @staticmethod
    def trust_trace(phase):
        data = dict(runId='fixture-run', trust=[False, True])
        if phase == 'active':
            return dict(data, clients=1, events=['removed:old', 'added:current'],
                        oldCurrent=False, rejected=True, navigated=True)
        data.update(pid=1234, alive=False)
        if phase == 'startup':
            return dict(data, registeredBefore=True, clients=1,
                        events=['removed:stopped', 'added:pending', 'removed:pending', 'added:current'])
        data.update(completions=1)
        if phase == 'before':
            return dict(data, scheduled=1, blocked=1, started=0, toolDescriptors=1,
                        toolHandler=batch.HANDLER, toolTerminated=True, toolExit=1, toolMarker='', parentMarker=False)
        sha = 'a'*64 if phase in ('build', 'test') else ''
        control = phase == 'other'
        if control:
            data['trust'] = []
        return dict(data, phase=phase, before=sha, after=sha, staging=0,
                    marker=control, exit=0 if control else 1, stoppingOnReturn=not control)

    def test_clear_keeps_hint_control_settings_until_restoration(self):
        phases = {row['phase']: row for row in ef.categories_expected()}
        self.assertEqual(['parameterNames'], phases['control']['enabled'])
        self.assertEqual(['parameterNames'], phases['cleared']['enabled'])
        self.assertTrue(phases['control']['rendered'])
        self.assertEqual([], phases['cleared']['rendered'])
        self.assertEqual([], phases['cleared']['protocol'])

    def test_rapid_trust_evidence(self):
        for phase, invalid in {
            'active': dict(oldCurrent=True, rejected=False, navigated=False, clients=2, events=['added:current', 'removed:old']),
            'startup': dict(registeredBefore=False, clients=True, alive=True, events=['added:current']),
            'build': dict(after='b'*64, staging=1, completions=True, exit=0, marker=True),
            'test': dict(marker=True, pid=True, exit=False),
            'tool': dict(completions=2, alive=True, trust=[True, False]),
            'before': dict(toolExit=0, started=1, blocked=0, parentMarker=True, toolMarker='started'),
            'other': dict(exit=1, marker=False, stoppingOnReturn=True)
        }.items():
            row = self.trust_trace(phase)
            self.assertTrue(trust.valid(phase, row, 'fixture-run'))
            for key, value in dict(invalid, runId='old').items():
                with self.subTest(phase=phase, key=key):
                    self.assertFalse(trust.valid(phase, {**row, key: value}, 'fixture-run'))
        unregistered = dict(self.trust_trace('startup'), registeredBefore=False, events=['removed:stopped', 'added:current'])
        self.assertTrue(trust.valid('startup', unregistered, 'fixture-run'))

    def test_before_launch_marker_fails_despite_killed_tool_and_blocked_parent(self):
        row = dict(self.trust_trace('before'), toolExit=137, stoppingOnReturn=True)
        self.assertTrue(trust.valid('before', row, 'fixture-run'))
        self.assertFalse(trust.valid('before', dict(row, toolMarker='started'), 'fixture-run'))

    def test_rapid_trust_missing_proof_fails_linux_report(self):
        self.fill_ide('all')
        self.assertFalse(report.read_ide(self.root, 'all')[1])
        path = self.root / 'execution-traces' / f'{batch.COMPILE}-b11-test.json'
        self.write(path, dict(report.json_file(path), exitCode=0))
        self.assertTrue(any('execution disagrees' in e for e in report.read_ide(self.root, 'all')[1]))
        for case, phases in trust.PHASES.items():
            (self.root / 'execution-traces' / trust.trace_name(case, phases[0])).unlink()
        errors = report.read_ide(self.root, 'all')[1]
        for case in trust.PHASES:
            self.assertTrue(any(case in error and '-b11-' in error for error in errors), case)

    @staticmethod
    def startup_trace(phase):
        if phase == 'running':
            return dict(runId='fixture-run', held=True, released=1, completions=1, exit=0,
                        prepared=True, handler=batch.HANDLER)
        return dict(runId='fixture-run', outcome='not-started' if phase == 'native' else phase,
                    allowParent=False, released=1, reusable=False, prepared=0, closed=phase == 'close',
                    starts=0, refusals=int(phase == 'native'), checks=2 if phase == 'missing' else 1, guardMillis=0)

    def test_before_launch_startup_evidence(self):
        for phase, changes in {
            'running': dict(held=False, completions=2, exit=False, prepared=False, handler='foreign'),
            'missing': dict(checks=1, reusable=True, allowParent=True, prepared=1),
            'refused': dict(checks=True, starts=1, outcome='missing'),
            'throw': dict(allowParent=True, reusable=True, checks=0),
            'close': dict(closed=False, allowParent=True, released=0),
            'native': dict(refusals=0, starts=1, checks=True, outcome='missing')
        }.items():
            row = self.startup_trace(phase)
            self.assertTrue(report.valid_before_start(phase, row, 'fixture-run'))
            for key, value in dict(changes, runId='old', released=True).items():
                with self.subTest(phase=phase, key=key):
                    self.assertFalse(report.valid_before_start(phase, {**row, key: value}, 'fixture-run'))
        for outcome in ('exception', 'no-event-by-guard'):
            row = dict(self.startup_trace('native'), refusals=0, outcome=outcome, checks=100,
                       guardMillis=10001 if outcome == 'no-event-by-guard' else 0)
            self.assertFalse(report.valid_before_start('native', dict(row, guardMillis=9999), 'fixture-run'))
            self.assertTrue(report.valid_before_start('native', row, 'fixture-run'))

    def test_before_launch_missing_traces_fail_linux_report(self):
        self.fill_ide('all')
        self.assertFalse(report.read_ide(self.root, 'all')[1])
        for case, phases in report.BEFORE_START.items():
            for phase in phases:
                (self.root / 'execution-traces' / f'{case}-b14-{phase}.json').unlink()
        errors = report.read_ide(self.root, 'all')[1]
        for case, phases in report.BEFORE_START.items():
            for phase in phases:
                self.assertTrue(any(f'{case}-b14-{phase}.json' in error for error in errors))

    def isolation_fixture(self, case):
        (self.root / "execution-traces").mkdir(exist_ok=True)
        rows = []
        sdk = case == isolation.SDK
        for i, phase in enumerate(isolation.SDK_STEPS if sdk else isolation.MODULE_STEPS):
            row = dict(phase=phase, previousPid=900 + i, pid=901 + i, alive=True, previousAlive=False,
                       events=['removed', 'added'], changes=[['go', 'contexts'] if sdk else ['contexts']],
                       status='RESOLVED', projection='CURRENT', reconciled=True)
            if sdk:
                failed = phase == 'incompatible-down'
                version = 'go1.26.12' if phase.endswith('-down') else 'go1.27.5'
                row.update(version=version, home='/opt/' + version, navigation=not failed, equivalent=not failed,
                           required='1.27.0' if failed else '', exitCodes=[1] if failed else [],
                           status='FAILED' if failed else 'RESOLVED', cause='TOOLCHAIN' if failed else '')
            else:
                broken = phase == 'broken'
                local = phase in ('off', 'off-again')
                row.update(a='STALE' if broken else 'RESOLVED', b='RESOLVED', version='go1.27.5', proxy='off',
                           source='VENDOR_INCONSISTENT' if broken else 'LOCAL' if local else 'VENDOR',
                           status='PARTIAL' if broken else 'RESOLVED', caret=isolation.DECLARATION, sameEditor=True,
                           exitA=1 if broken else 0, exitB=0)
                token = 'inconsistent vendoring' if broken else 'B34_LOCAL_A' if local else 'B34_VENDOR_A'
                for side, text in (('a', token), ('b', 'B34_HEALTHY_B')):
                    self.write(f'execution-traces/{case}-b34-{phase}-{side}.json',
                        dict(runId='fixture-run', kind='BUILD', buildOnly=False, beforeLaunchRequested=False,
                             handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution',
                             exitCode=row['exit' + side.upper()], consolePrefix=text))
            self.write(f'execution-traces/{case}-b34-{phase}.json', dict(runId='fixture-run', observation=row))
            rows.append(row)
        proof = dict(runId='fixture-run', status='PASS', phases=rows, restored=True)
        self.write(f'execution-traces/{case}-b34.json', proof)
        return proof

    def test_b34_acquire_exact_home(self):
        home = self.root.resolve()
        for version in ('go1.26.0', 'go1.26.12'):
            with patch('sys.argv', ['native_ci.py', 'exact', '--report', str(home)]), \
                    patch.object(native_ci, 'go_output', side_effect=[str(home), version]) as go, \
                    patch.object(native_ci, 'append_env') as export:
                if version == 'go1.26.12':
                    native_ci.main()
                    export.assert_called_once_with('GITHUB_ENV', 'GO_ACCEPTANCE_EXACT_HOME=' + str(home))
                else:
                    with self.assertRaisesRegex(ValueError, 'L19-06'):
                        native_ci.main()
                    export.assert_not_called()
                executable = home / 'bin' / ('go.exe' if os.name == 'nt' else 'go')
                go.assert_called_with('env', 'GOVERSION', executable=str(executable))

    def test_b34_exact_missing_does_not_promote_secondary(self):
        self.fill_ide('integration')
        self.write(f'execution-traces/{isolation.SDK}-b34.json', dict(runId='fixture-run', status='NOT_RUN', missing='go1.26.12'))
        summary = self.evaluate('integration')
        self.assertFalse(summary['success'])
        row = next(r for r in summary['cases'] if r['id'] == isolation.SDK)
        self.assertEqual('NOT_RUN', row['status'])
        self.assertIn('1.26.12', row['error'])

    def test_b34_transitions(self):
        directory = self.root / 'execution-traces'
        for case in (isolation.SDK, hf.MODULES):
            self.isolation_fixture(case)
            self.assertEqual('PASS', isolation.outcome(case, directory, 'fixture-run'))
            self.assertEqual('FAIL', isolation.outcome(case, directory, 'other-run'))
        for case, index, changes in (
                (isolation.SDK, 0, dict(version='go1.26.0')), (isolation.SDK, 0, dict(changes=[['contexts']])),
                (isolation.SDK, 0, dict(events=['removed', 'added'] * 2, changes=[['go'], ['contexts']])),
                (isolation.SDK, 1, dict(previousPid=789)), (isolation.SDK, 1, dict(home='/opt/go1.26.12')),
                (isolation.SDK, 2, dict(exitCodes=[False])), (isolation.SDK, 2, dict(required='1.99rc2')),
                (isolation.SDK, 3, dict(equivalent=False)), (hf.MODULES, 1, dict(source='LOCAL')),
                (hf.MODULES, 1, dict(events=[], changes=[], previousAlive=True)),
                (hf.MODULES, 1, dict(events=[])),
                (hf.MODULES, 2, dict(b='FAILED')), (hf.MODULES, 2, dict(caret=0)),
                (hf.MODULES, 2, dict(sameEditor=False)), (hf.MODULES, 2, dict(exitB=1)),
                (hf.MODULES, 2, dict(previousAlive=True)), (hf.MODULES, 3, dict(pid=903)),
                (hf.MODULES, 4, dict(proxy='direct'))):
            with self.subTest(case=case, index=index, changes=changes):
                proof = self.isolation_fixture(case)
                row = proof['phases'][index]
                row.update(changes)
                self.write(f'execution-traces/{case}-b34.json', proof)
                self.write(f"execution-traces/{case}-b34-{row['phase']}.json", dict(runId='fixture-run', observation=row))
                self.assertEqual('FAIL', isolation.outcome(case, directory, 'fixture-run'))
        self.isolation_fixture(hf.MODULES)
        (directory / f'{hf.MODULES}-b34-broken-b.json').unlink()
        self.assertEqual('FAIL', isolation.outcome(hf.MODULES, directory, 'fixture-run'))

    def fill_ide(self, suite='integration'):
        if suite in ('integration', 'all'):
            for case in (isolation.SDK, hf.MODULES):
                self.isolation_fixture(case)
        for id in report.expected_cases(suite, include_cold=False):
            self.write(f'cases/{id}.json', {'runId': 'fixture-run', 'id': id, 'status': 'PASS', 'seconds': 1})
        self.write('runner.json', {'runId': 'fixture-run', 'suite': suite, 'startupSeen': True, 'error': None, 'theme': 'dark', 'scale': '1.0', 'platform': 'Linux', 'arch': 'x86_64'})
        self.write('started.json', {'runId': 'fixture-run', 'suite': suite, 'phase': 'project-activity'})
        self.write('finished.json', {'runId': 'fixture-run', 'suite': suite, 'failed': []})
        self.write('ide-environment.json', {'runId': 'fixture-run', 'build': run_ide.BUILD, 'themeId': 'fixture-dark',
            'themeRequested': 'dark', 'themeDark': True, 'uiScaleRequested': '1.0', 'actualUiScale': 1.0, 'fixture': ef.FIXTURE_ID, 'os': 'Linux', 'arch': 'amd64'})
        if suite in ('ui', 'all'):
            (self.root / 'geometry').mkdir(exist_ok=True)
            (self.root / 'screenshots').mkdir(exist_ok=True)
            for id, count in report.MINIMUM_GEOMETRY.items():
                if id == report.WIZARD:
                    continue
                for i in range(count):
                    self.write(f'geometry/{id}-{i}.json', {'fixture': True})
                    (self.root / f'screenshots/{id}-{i}.png').write_bytes(b'test-only')
        (self.root / 'execution-traces').mkdir(exist_ok=True)
        (self.root / 'screenshots').mkdir(exist_ok=True)
        if report.WIZARD in report.expected_cases(suite):
            self.wizard_pages()
        for case, phases in report.BEFORE_START.items():
            if case in report.expected_cases(suite):
                for phase in phases:
                    self.write(f'execution-traces/{case}-b14-{phase}.json', self.startup_trace(phase))
        for case, phases in trust.PHASES.items():
            if case in report.expected_cases(suite):
                for phase in phases:
                    row = self.trust_trace(phase)
                    self.write('execution-traces/' + trust.trace_name(case, phase), row)
                    if phase in ('build', 'test', 'tool', 'other'):
                        self.write(f'execution-traces/{case}-b11-{phase}.json', dict(runId='fixture-run',
                                   kind='TOOL' if phase == 'other' else phase.upper(), handler=batch.HANDLER,
                                   exitCode=row['exit'], buildOnly=False, beforeLaunchRequested=False,
                                   executionMarkerPresent=False, preparationMarkerPresent=phase == 'other'))
        for id, paths in report.REQUIRED_EVIDENCE.items():
            if id in report.expected_cases(suite):
                for path in paths:
                    if path.endswith('navigation.json'):
                        self.write(path, {'runId': 'fixture-run', 'declarationOffset': 10, 'actualOffset': 12})
                    elif id == report.COMPACT_PROJECT and path.endswith('.json'):
                        page = Path(path).stem.rsplit('-', 1)[-1]
                        key, value = ('GOOS', 'allowed') if page == 'Build' else ('GOPATH', 'masked')
                        self.write(path, dict(runId='fixture-run', page=page, key=key, value=value,
                                              fullContext=True, inputMatched=True, readable=True))
                    elif id == report.COMPACT_SETTINGS and path.endswith('.json'):
                        self.write(path, dict(runId='fixture-run', visits=['Tools', 'Editor', 'Analyzers'],
                                              singleRow=True, ordered=True, selectedVisible=True))
                    elif path == ef.EDIT_TRACE:
                        hashes = {key: hashlib.sha256(b'test-only').hexdigest() for key in ef.EDIT_SHOTS}
                        self.write(path, dict(runId='fixture-run', shots=hashes, **ef.editing_expected()))
                    elif path == ef.HINT_TRACE:
                        hashes = {k: hashlib.sha256(b'test-only').hexdigest() for k in ef.HINT_SHOTS}
                        self.write(path, dict(runId='fixture-run', source=ef.HINT_SOURCE, phases=ef.categories_expected(),
                                              shots=hashes, restored=True, sameClientAcrossSchemes=True))
                    elif path == report.SOURCE_ACTIONS:
                        self.write(path, dict(runId='fixture-run', source='main.go', test='context_test.go', exits=[0], line='4'))
                    elif path == b7.TRACE:
                        offer = dict(route='RESOLVE', resolved='DIRECT', title='Move parameter right', command='')
                        rows = [dict(query=q, offers=[offer] if q['id'] in ('right', 'quote') else [], invalid=[])
                                for q in b7.positions()]
                        self.write(path, dict(runId='fixture-run', actions=rows, preview=hashlib.sha256(b'test-only').hexdigest(),
                                              action='OpenIDETools.GoPreviewRefactoring', files=b7.expected(),
                                              renames={'symbol': dict(result='EDIT', source=True, caller=True, resources=[],
                                                                      documents=2, unversioned=0),
                                                       'package': dict(result='NO_RESULT')},
                                              menus=[dict(id=i, state='NOT_OBSERVED', rows=0, matches=[]) for i in b7.MENUS],
                                              canceled=True, undo=True, sameClient=True, goTest=True, staleRejected=True))
                    elif path == nav.CONTEXT:
                        hashes = {k: hashlib.sha256(b'test-only').hexdigest() for k in nav.CONTEXT_SHOTS}
                        self.write(path, dict(runId='fixture-run', steps=nav.context_expected(), shots=hashes, restored=True))
                    elif path == nav.HIERARCHY:
                        hashes = {key: hashlib.sha256(b'test-only').hexdigest() for key in nav.HIERARCHY_SHOTS}
                        self.write(path, dict(runId='fixture-run', protocol=nav.hierarchy_expected(), shots=hashes,
                                              revisions=[0, 2, 4], canceled=True, restored=True, sameClient=True))
                    elif path == nav.TRACE:
                        hashes = {key: hashlib.sha256(b'test-only').hexdigest() for key in nav.SHOTS}
                        self.write(path, dict(runId='fixture-run', steps=nav.expected(), shots=hashes,
                                              switchedRequestCanceled=True, sameClient=True, closed=True))
                    elif path == saves.TRACE:
                        self.write(path, self.save_proof())
                    elif path == saves.REPO:
                        self.write(path, dict(runId='fixture-run', files=saves.EXPECTED, refs=[], remotes=[], index=saves.BASE))
                    elif path.endswith('-editor.json'):
                        if id == 'I11-editor-completion':
                            proof = dict(action='CodeCompletion', items=['R28Alpha', 'R28Alpine'], before=ef.COMPLETION_BEFORE, after=ef.COMPLETION_AFTER)
                        elif id == 'I12-editor-formatting':
                            proof = self.formatting_proof(True, False)
                        elif id in ('I13-editor-imports', 'I14-editor-auto-imports'):
                            automatic = id == 'I14-editor-auto-imports'
                            before, after = ef.import_expected(automatic)
                            proof = dict(action='automatic-unused-imports' if automatic else 'OptimizeImports', before=before, after=after[0], undo=before)
                        elif id == 'I15-editor-relations':
                            proof = dict(observations=ef.relation_expected())
                        elif id == 'I16-editor-semantic-colors':
                            proof = dict(scheme='test-scheme', observations=[dict(row, fontType=0, foreground=-12345, schemeForeground=-12345) for row in ef.color_expected()])
                        elif id == 'I17-editor-hover':
                            start = ef.EDITOR_FIXTURES['r28_hover.go'].rindex('r28HoverTarget')
                            proof = dict(start=start, end=start + len('r28HoverTarget'), keys=[17],
                                         signature='func r28HoverTarget() int', usageLensesBeforeHover=['1 usage', '2 usages'],
                                         remainingHyperlinks=0, remainingDefinitions=0)
                        elif id == 'I18-editor-import-completion':
                            proof = dict(action='CodeCompletion', items=['StatusTeapot', 'StatusTemporaryRedirect'],
                                         before=ef.IMPORT_COMPLETION_BEFORE, after=ef.IMPORT_COMPLETION_AFTER[0])
                        elif id == 'I19-editor-inlay-lifecycle':
                            proof = dict(phases=ef.hint_expected())
                        elif id == 'I20-editor-relation-navigation':
                            proof = dict(observations=[dict(kind=kind, sourceOffset=source, rows=len(starts),
                                                             actualOffset=starts[0], file='r28_relations.go')
                                                       for kind, source, starts, _ in ef.navigation_expected()])
                        else:
                            self.fail(f'Unknown editor evidence {id}')
                        self.write(path, dict(proof, runId='fixture-run'))
                    elif path.endswith('-project.json'):
                        if id == pf.WORKSPACE:
                            uses = ['.', '../r28-c-member', './member']
                            proof = dict(uses=uses, phases=pf.workspace_phases(uses),
                                         previewClicks={phase: dict(button='Cancel' if phase == 'cancel' else 'OK',
                                                                    aimed=True, pressed=1, released=1)
                                                        for phase in ('cancel', 'replace', 'remove')})
                        elif id == pf.MULTI_APPLY:
                            proof = pf.multi_apply_fixture()
                        elif id == pf.INVALID:
                            tree = pf.expected_tree()
                            plans = {}
                            for name, (focus, line, message) in pf.REJECTIONS.items():
                                layout = dict(focus=focus, line=line, description=message, dialog=[800, 657],
                                    bounds=[250, 320, 490, 45], visibleBounds=[250, 320, 490, 45],
                                    git=[250, 100, 170, 24], lastLineBottom=40, gitHit=True, targetHit=True, focusable=True)
                                self.write(f'geometry/{id}-{name}.json', dict(runId='fixture-run', case=name, layout=layout))
                                correction = {'sample': 'space', 'destination': 'tab-and-rename'}.get(focus, 'backspace')
                                plans[name] = dict(message=message, tree=tree, projects=1, sdks=0, layout=layout,
                                                   correction=correction, cleared=True)
                            proof = dict(baselineTree=tree, afterCancel=tree, baselineProjects=1, baselineSdks=0, plans=plans)
                        else:
                            kind = pf.CREATION_CASES[id]
                            name, files, members, resolution = pf.creation_expected(id)
                            directory = '/tmp/acceptance/' + pf.creation_parent(id) + '/' + name
                            proof = dict(kind=kind, projectName=name, directory=directory, files=files,
                                         filesAfterClose=files, resolution=resolution, moduleType='OPENIDE_GO_MODULE', moduleCount=1,
                                         contentRoots=[directory], sdkInherited=True, sdkType='OpenIDE Go SDK',
                                         sdkHome='/usr/local/go', expectedSdkHome='/usr/local/go', sdkVersion='go1.27.5',
                                         autoSync=True, selection='', membersBefore=members, membersAfter=members,
                                         baselineOpenProjects=1, openProjectsAfterClose=1,
                                         baselineRegisteredSdks=0, registeredSdksAfterClose=0)
                            if id == 'U14-wizard-create-empty':
                                proof['emptyStructure'] = pf.empty_structure_fixture()
                            if id == pf.GIT_EMPTY:
                                proof['git'] = dict(head='ref: refs/heads/main', objects=True, config=True, openTabs=[], clients=0)
                            if id == pf.CONFIGURED:
                                proof['selection'] = '/usr/local/go/bin/go'
                                proof['configured'] = pf.configured_fixture(directory, '/usr/local/go')
                                proof['reopen'] = pf.reopen_fixture()
                        self.write(path, dict(proof, runId='fixture-run'))
                    elif id in rf.SUFFIX and path.endswith('-' + rf.SUFFIX[id] + '.json'):
                        proof = self.run_fixture_evidence(id)
                        self.write(path, dict(proof, runId='fixture-run'))
                        if id == rf.SDK:
                            self.write(f'execution-traces/{id}-b12.json', dict(runId='fixture-run', phases=proof['recovery']))
                    elif path.endswith('-keyboard.json'):
                        proof = self.focus_fixture_evidence(id)
                        self.write(path, dict(proof, runId='fixture-run'))
                        for group, row in proof['groups'].items():
                            if isinstance(row, dict):
                                for delegate in row['browseShortcuts']:
                                    (self.root / 'screenshots' / f"{id}-{group.replace(' ', '-')}-browse-{delegate['fieldIndex']}.png").write_bytes(b'test-only')
                    elif path.endswith('-r28-f.json'):
                        if id == 'I21-unchanged-refresh':
                            proof = dict(phases=rff.refresh_fixture())
                        elif id == 'I22-runtime-arguments-exit':
                            proof = rff.runtime_fixture('/tmp/fixture/r28 runtime Ω')
                        elif id == 'I23-empty-module-transition':
                            proof = dict(phases=rff.module_fixture())
                        elif id == 'I24-incompatible-manifest-recovery':
                            proof = rff.incompatible_fixture()
                        else:
                            self.fail(f'Unknown F evidence {id}')
                        self.write(path, dict(proof, runId='fixture-run'))
                    elif path.endswith('-r28-f2.json'):
                        self.write(path, dict(f2.fixture(id), runId='fixture-run'))
                    elif path.endswith('-r28-h.json'):
                        proof = hf.fixture(id)
                        self.write(path, dict(proof, runId='fixture-run'))
                        if id == hf.LIFECYCLE:
                            self.write(f'execution-traces/{id}-startup-file.json', dict(runId='fixture-run',
                                phaseBeforeCreation=[], file='/tmp/project/r29_restart_test.go'))
                        if id == hf.WORK:
                            self.write(f'execution-traces/{id}-projection.json', dict(runId='fixture-run', measurements=proof['measurements']))
                            for row in proof['inputs']:
                                self.write(f"execution-traces/{id}-{row['phase']}-observed.json", dict(runId='fixture-run', observation=row))
                            self.write(f'execution-traces/{id}-probe.json', dict(runId='fixture-run', exitCode=0, kind='TOOL',
                                beforeLaunchRequested=False, handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution',
                                consolePrefix='go version go1.26.1 linux/amd64'))
                        if id in (hf.PROXY, hf.MVS):
                            for row in proof['phases']:
                                self.write(f"execution-traces/{id}-{row['phase']}-observed.json", dict(runId='fixture-run', observation=row))
                            if id == hf.PROXY:
                                self.write(f'execution-traces/{id}-readonly-miss.json', dict(runId='fixture-run', observation=proof['offlineMiss']))
                                self.write(f'execution-traces/{id}-inconsistent-vendor-observed.json', dict(runId='fixture-run', observation=proof['vendorFailure']))
                                self.write(f'execution-traces/{id}-inconsistent-vendor.json', dict(runId='fixture-run', exitCode=1, kind='BUILD', buildOnly=False,
                                    beforeLaunchRequested=False, executionMarkerPresent=False,
                                    handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution', consolePrefix='go: inconsistent vendoring'))
                            if id == hf.MVS:
                                self.write(f'execution-traces/{id}-module-actions.json', hf.maintenance_fixture('fixture-run'))
                                self.write(f'execution-traces/{id}-stop-download.json', dict(runId='fixture-run', exitCode=143,
                                    handler=hf.NATIVE, kind='TOOL', beforeLaunchRequested=False))
                                for row in proof['navigations']:
                                    self.write(f"execution-traces/{id}-{row['phase']}-navigation.json", dict(runId='fixture-run', observation=row))
                            for row in proof['executions']:
                                self.write(f"execution-traces/{id}-{row['phase']}.json", dict(runId='fixture-run', exitCode=0, kind='BUILD', buildOnly=False,
                                    beforeLaunchRequested=False, executionMarkerPresent=False,
                                    handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution', consolePrefix=row['marker']))
                        for phase in hf.RUN_PHASES.get(id, ()):
                            self.write(f'execution-traces/{id}-{phase}.json', hf.execution_fixture(id, phase, proof))
                        if id == hf.OVERRIDES:
                            for phase in ('secondary', 'goflags-conflict', 'rejections'):
                                self.write(f'execution-traces/{id}-{phase}-isolation.json', dict(runId='fixture-run', configurationSame=True,
                                    graphSame=True, snapshotIdentitySame=False, clientSame=True, events=[]))
                    elif id == report.LINT_SAVE and path.endswith('-save.json'):
                        self.write(path, dict(runId='fixture-run', disabled=True, live='skipped-unavailable', restored=True))
                    elif id == report.LINT_SETTINGS and path.endswith('-lint.json'):
                        self.write(path, dict(runId='fixture-run', missingDisabled=True, cancelPreserved=True,
                                              reopened='NONE', restored=True, live='skipped-unavailable'))
                    elif id == report.GOPLS_SETTINGS and path.endswith('-options.json'):
                        source = ef.FORMAT_BEFORE + '\nfunc G3Before(x, y int) int {\n\tx, y = x, x + 1\n\treturn y\n\treturn 3\n}\n'
                        diag = dict(catalog=['assign', 'On', 'Go Analysis'], project=['On', 'On', 'Project'],
                                    severity='Warning', action='Remove self-assignment', draftCanceled=True,
                                    caret=source.index('x, y ='), before=source, cancel=source, undo=source,
                                    applied=source.replace('x, y = x, x + 1', 'y = x + 1'),
                                    disabled=source.replace('G3Before', 'G3After'), problemCounts=[1, 1, 0, 1])
                        for label in ('rule', 'problem', 'fix', 'applied', 'undo'):
                            diag[label + 'Shot'] = hashlib.sha256(b'test-only').hexdigest()
                        self.write(path, dict(runId='fixture-run', cancelPreserved=True, restored=True, diagnostic=diag,
                            edits=['diagnosticsTrigger=Save', 'diagnosticsDelay=250ms', 'analysisProgressReporting=Off',
                                   'annotations.escape=Off', 'usePlaceholders=On'],
                            before=dict(assign='Warning', unreachable='Warning'), after=dict(unreachable='Warning')))
                    elif id == report.PROJECT_ANALYZERS and path.endswith('-layers.json'):
                        self.write(path, dict(runId='fixture-run', severity='Warning', cancelPreserved=True, restored=True,
                            catalog=['assign', 'On', 'Go Analysis'],
                            families={'Go Analysis': 46, 'Modernize': 30, 'gopls': 17, 'Staticcheck': 155},
                            rows=['S1002/On/On/Application', 'assign/Inherit/On/Server', 'S1002/Inherit/On/Application',
                                  'SA4000/Inherit/Off/Application · Staticcheck', 'SA4000/Inherit/On/Project · Staticcheck',
                                  'S1002/Inherit/On/Application', 'S1002/Off/Off/Project', 'SA4000/On/On/Project',
                                  'SA4000/On/On/Project', 'SA4000/Inherit/Off/Application · Staticcheck']))
                    elif id == report.ANALYZERS and path.endswith('-analyzers.json'):
                        self.write(path, dict(runId='fixture-run', count=248, filtered=5,
                            catalog=['assign', 'On', 'Go Analysis'], applied=True,
                                              compact={'rule': 'assign', 'override': 'Off', 'effective': 'Off', 'from': 'Application',
                                                       'filtersReached': 4, 'summaryVisible': True, 'overrideVisible': True,
                                                       'staticcheckEnabled': [False, True]},
                                              states=['Off', 'On', 'Inherit', 'On', 'Off', 'On'], cancelPreserved=True, restored=True))
                    elif id in opt.SHOTS and path.endswith('-opt.json'):
                        self.write(path, self.opt_fixture(id))
                    elif id in tf.SHOTS and path.endswith('-trace.json'):
                        self.write(path, self.trace_fixture(id))
                    elif path.endswith('-pprof.json'):
                        self.write(path, dict(runId='fixture-run', metrics=report.PROFILE_METRICS, childExited=True,
                                              views=dict(costs=[0, 1], recursiveFrames=4, expectedLine=24, actualLine=24,
                                                         keyboard=dict(recursiveFrames=4, metric=1, zoomContained=True,
                                                                       tabExit=True, source='Enter')),
                                              management=dict(delta=[1, 0, -1], sourcePreserved=True, exportMatches=True,
                                                              privateOutput=True, remaining=4),
                                              stagingRemoved=True, tabCountAfterStop=3))
                        self.write(f'execution-traces/{id}-application.json', dict(runId='fixture-run', kind='BUILD', buildOnly=False,
                            exitCode=0, handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution',
                            consolePrefix='APPLICATION_PPROF_OK Go profiling: Application,'))
                        self.write(f'execution-traces/{id}-stop.json', dict(runId='fixture-run', kind='TEST', exitCode=1,
                            handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution', consolePrefix='Go test execution stopped by user'))
                        for kind, label in [('CPU', 'CPU'), ('MEMORY', 'Memory and allocations')]:
                            self.write(f'execution-traces/{id}-{kind}.json', dict(runId='fixture-run', kind='TEST', exitCode=0,
                                handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution', consolePrefix=f'Go profiling: {label},'))
                    elif path.endswith('-coverage.json'):
                        self.write(path, dict(cov.fixture(id), runId='fixture-run'))
                        for label,kind,exit_code in cov.RUNS.get(id, ()):
                            self.write(f'execution-traces/{id}-{label}.json', cov.trace_fixture(kind,exit_code,'fixture-run',label))
                    elif path.endswith('-delve.json'):
                        self.write(path, dict(delve.fixture(id), runId='fixture-run'))
                    elif path.endswith('-h16.json'):
                        self.write(path, dict(h16.fixture(id), runId='fixture-run'))
                    elif path.endswith('-h15.json'):
                        self.write(path, dict(h15.fixture(id), runId='fixture-run'))
                        for suffix, trace in h15.traces(id, 'fixture-run').items():
                            self.write(f'execution-traces/{id}-{suffix}', trace)
                    elif path.endswith('-h14.json'):
                        proof = dict(h14.fixture(id), runId='fixture-run')
                        self.write(path, proof)
                        for suffix, trace in h14.traces(proof, 'fixture-run', id).items():
                            self.write(f'execution-traces/{id}-{suffix}', trace)
                    elif path.endswith('-h13.json'):
                        proof = dict(h13.fixture(id), runId='fixture-run')
                        self.write(path, proof)
                        for suffix, trace in h13.trace_fixtures(id, proof, 'fixture-run').items():
                            self.write(f'execution-traces/{id}-{suffix}', trace)
                    elif path.endswith('-batch.json'):
                        proof = dict(batch.fixture(id), runId='fixture-run')
                        self.write(path, proof)
                        for phase in batch.trace_phases(id):
                            self.write(f'execution-traces/{id}-{phase}.json', batch.execution_fixture(id, phase, proof, 'fixture-run'))
                        if id == batch.ORDER:
                            for row in proof['phases']:
                                self.write(f"execution-traces/{id}-{row['phase']}-order.json", batch.order_trace(row, 'fixture-run'))
                        if id == batch.PIDS:
                            for phase,key in (('initial','oldPid'),('restarted','newPid')):
                                self.write(f'execution-traces/{id}-{phase}-processes.json', dict(runId='fixture-run', idePid=10,
                                    servePids=[dict(pid=proof[key], descendant=True, parent=10)]))
                        if id == batch.ALIASES:
                            for row in proof['phases']:
                                self.write(f"execution-traces/{id}-{row['phase']}-observed.json", dict(runId='fixture-run', observation=row))
                    elif path.endswith('fixture.json'):
                        self.write(path, {'runId': 'fixture-run', 'modules': ['example.invalid/acceptance', 'example.invalid/member'], 'registeredSdk': 'fixture', 'vendorTransition': True, 'cancel': True, 'conflict': True, 'addAndRemoveUse': True})
                    else:
                        (self.root / path).write_bytes(b'test-only')
        if 'U08-populated-project' in report.expected_cases(suite):
            for phase, button in (('cancel', 'Cancel'), ('conflict', 'OK'), ('add', 'OK'), ('remove', 'OK')):
                self.write(f'execution-traces/U08-populated-project-{phase}-preview-click.json',
                           dict(runId='fixture-run', phase=phase, button=button, aimed=True, point=[12, 34],
                                pressed=1, released=1, actions=1, observation="AWT_PRE_DISPATCH",
                                events=["press", "release", "action"]))
        if pf.WORKSPACE in report.expected_cases(suite):
            for (phase, role), button in pf.WORKSPACE_CLICKS.items():
                self.write(f'execution-traces/{pf.WORKSPACE}-{phase}-{role}-click.json',
                           dict(runId='fixture-run', phase=phase, button=button, aimed=True, point=[12, 34],
                                pressed=1, released=1, actions=1, observation="AWT_PRE_DISPATCH",
                                events=["press", "release", "action"]))
        if rf.SDK in report.expected_cases(suite):
            for i, sdk_index in enumerate(rf.SDK_CLICK_SEQUENCE, 1):
                self.write(f'execution-traces/{rf.SDK}-row-{i}-click.json',
                           dict(runId='fixture-run', attempt=i, sdkIndex=sdk_index, aimedRow=sdk_index,
                                pressedRows=[sdk_index], releasedRows=[sdk_index],
                                selectedRows=[sdk_index], currentRow=sdk_index))
        for id in report.MINIMUM_GEOMETRY:
            if id in report.expected_cases(suite):
                self.write(f'execution-traces/{id}-fixture-reachability.json', {'runId': 'fixture-run', 'targets': 1, 'reached': 1})

        if suite in ('integration','all'):
            self.fill_cold()

    def fill_cold(self):
        for i,(case,topology) in enumerate(cold.TOPOLOGIES.items()):
            base = f'cold-starts/{case}'
            (self.root/base).mkdir(parents=True,exist_ok=True)
            rid = 'go-cold-fixture-' + topology
            pids = [100+i*100+j*10 for j in range(3)]
            self.write(base+'/case.json',dict(runId='fixture-run', id=case, fixtureId=rid,status='PASS',error=None,seconds=3,idePids=pids))
            for phase,pid in zip(cold.PHASES,pids):
                path=base+'/'+phase
                (self.root/path).mkdir(exist_ok=True)
                serve=[] if phase=='empty' else [pid+1]
                self.write(path+'/cold-observation.json',cold.fixture_phase(rid,topology,phase,pid,serve))
                identity = dict(runId=rid, topology=topology, phase=phase)
                modules = [dict(name='go-tools', type='OPENIDE_GO_MODULE')]
                self.write(path+'/cold-model.json', dict(identity, beforeJps=modules, afterJps=modules))
                saved = dict(registry='ok', iml='ok', moduleCount=1, registered=True, moduleType='OPENIDE_GO_MODULE')
                self.write(path+'/cold-storage.json', dict(identity, beforeOpen=saved if phase != 'seed' else {},
                                                           afterExit=saved))
                self.write(path+'/cold-runner.json',dict(runId=rid,phase=phase,topology=topology,theme='dark',scale='1.0',
                    error=None,normalExit=True,exitCode=0,serveAfterExit=[],ideAliveAfterExit=False))
                self.write(path+'/ide-environment.json',dict(runId=rid,build=run_ide.BUILD,os='Linux',java='25.0.1',
                    themeRequested='dark',themeDark=True,uiScaleRequested='1.0',actualUiScale=1.0))
                (self.root/path/'cold-serve.log').write_text(''.join(f'{n}\n' for n in serve))
                shot=self.root/path/'screenshots'/f'cold-{topology}-{phase}-observed.png'
                shot.parent.mkdir(exist_ok=True); shot.write_bytes(b'test-only')

    def lint_live(self, root, run='fixture-run', problems=True, full=True):
        def shot(name):
            path = root / 'screenshots' / name
            path.write_bytes(name.encode())
            return hashlib.sha256(path.read_bytes()).hexdigest()
        common = dict(runId=run, version='2.18.1', outputOverrides=6, restored=True)
        source = report.LINT_SOURCE
        save = dict(**common, disabled=True, live='diagnostic-only', arguments=['run', '--config=<path>',
                    '--output.json.path=<path>', '--path-mode=abs', '--fix=false', '.'], runs=1, dirtySkipped=True,
                    manualPriority=True, pendingCanceled=True, stop='Canceled', originalFlags=[False, True],
                    formatFlags=[True, False], restoredFlags=[False, True], beforeFormat=source.replace(' = ', '=  '),
                    checked=source, saved=source, caret=source.index('teh'), expected=[3, 4], observed=[3, 4],
                    results=shot(f'{report.LINT_SAVE}-results-observed.png'))
        if full:
            save.update(live=report.LINT_FULL, rechecked=2, cancel=source, applied=source.replace('teh', 'the'),
                        undo=source, preview=shot(f'{report.LINT_SAVE}-preview-observed.png'))
        settings = dict(**common, missingDisabled=True, cancelPreserved=True, reopened='NONE',
                        live='errcheck-editor-reopen-stale-clean', problems=problems,
                        defaults=['--enable-only=errcheck', '--concurrency=2'], filePriority=True, ruleCount=126,
                        selection=shot(f'{report.LINT_SETTINGS}-selection-observed.png'),
                        workspace=shot(f'{report.LINT_SETTINGS}-workspace-observed.png'))
        shot(f'{report.LINT_SETTINGS}-results.png')
        self.write(root / 'execution-traces' / f'{report.LINT_SAVE}-save.json', save)
        self.write(root / 'execution-traces' / f'{report.LINT_SETTINGS}-lint.json', settings)
        return save, settings

    def test_lint_save_evidence(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.LINT_SAVE}-save.json'
        skipped = report.json_file(path)
        self.assertFalse(report.valid_lint_save(dict(skipped, runs=1), self.root))
        self.assertTrue(report.valid_lint_save(dict(skipped, live='skipped-unsupported'), self.root))
        self.assertEqual('NOT_RUN', self.evaluate('ui')['coverage'][report.LINT_FEATURE]['status'])
        self.lint_live(self.root, full=False)
        self.assertEqual('PARTIAL', self.evaluate('ui')['coverage'][report.LINT_FEATURE]['status'])
        live, _ = self.lint_live(self.root)
        self.assertEqual('PASS', self.evaluate('ui')['coverage'][report.LINT_FEATURE]['status'])
        for undo in (live['beforeFormat'], live['saved']):
            with self.subTest(undo=undo):
                self.assertTrue(report.valid_lint_save(dict(live, undo=undo), self.root))
        for bad in (dict(runs=True), dict(observed=[2, 5]), dict(arguments=['run', '--fix']), dict(version='/tmp'),
                    dict(manualPriority=False), dict(pendingCanceled=False), dict(rechecked=3), dict(results=live['preview']),
                    dict(dirtySkipped=1), dict(stop='running'), dict(caret=0), dict(checked=live['beforeFormat']),
                    dict(saved=''), dict(beforeFormat=live['saved']), dict(originalFlags=[True, False]),
                    dict(undo=live['applied']), dict(undo=live['beforeFormat'].replace('teh', 'the')),
                    dict(undo=live['beforeFormat'].replace('1', '2')), dict(cancel=live['applied']), dict(undo=''),
                    dict(applied=live['saved']), dict(outputOverrides=True)):
            self.assertFalse(report.valid_lint_save(dict(live, **bad), self.root))
        for key in ('preview', 'results'):
            (self.root / 'screenshots' / f'{report.LINT_SAVE}-{key}-observed.png').unlink()
            self.assertFalse(report.valid_lint_save(live, self.root))
            self.lint_live(self.root)

    def test_lint_settings_report(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.LINT_SETTINGS}-lint.json'
        proof = report.json_file(path)
        self.assertTrue(report.valid_lint_settings(proof))
        self.assertTrue(report.valid_lint_settings(dict(proof, live='skipped-unsupported')))
        for bad in (dict(missingDisabled=False), dict(live='pass'), dict(restored=1), dict(reopened='FILE')):
            self.assertFalse(report.valid_lint_settings(dict(proof, **bad)))
        _, live = self.lint_live(self.root)
        self.assertFalse(report.valid_lint_settings(live, True))
        for bad in (dict(defaults=[]), dict(defaults=['--enable-only=errcheck', '--fix']),
                    dict(filePriority=1), dict(ruleCount=True), dict(ruleCount=1025), dict(selection='x')):
            self.assertFalse(report.valid_lint_settings(dict(live, **bad)))
        for view in ('results', 'workspace-observed', 'selection-observed'):
            (self.root / 'screenshots' / f'{report.LINT_SETTINGS}-{view}.png').unlink()
            self.assertTrue(any(report.LINT_SETTINGS in err for err in report.read_ide(self.root, 'ui')[1]))
            self.lint_live(self.root)
        self.assertFalse(report.read_ide(self.root, 'ui')[1])

    def lint_extra(self, candidate, runner, run):
        import shutil
        other = self.root / 'without-problems'
        other.mkdir()
        for folder in ('screenshots', 'execution-traces', 'cases'):
            (other / folder).mkdir()
        for path in (self.root / 'screenshots').glob('U4[56]-*.png'):
            shutil.copy(path, other / 'screenshots' / path.name)
        self.write(other / 'go-candidate.json', candidate)
        for name in ['runner', 'started', 'finished', 'ide-environment', 'cases/U01-environment',
                     'cases/' + report.LINT_SETTINGS, 'cases/' + report.LINT_SAVE]:
            data = report.json_file(self.root / (name + '.json'))
            self.write(other / (name + '.json'), dict(data, runId=run, suite='ui'))
        self.write(other / 'runner.json', dict(runner, runId=run, suite='ui', withoutProblems=True))
        self.lint_live(other, run, False)
        return other

    def test_lint_pair_revalidates_separate_install_and_raw_evidence(self):
        self.fill_ide('ui')
        self.lint_live(self.root)
        candidate = dict(commit='a' * 40, runId='23', artifactId=42, pluginSha256='b' * 64)
        self.write('go-candidate.json', candidate)
        runner = dict(report.json_file(self.root / 'runner.json'), lintRelease='2.18.1', withoutProblems=False)
        self.write('runner.json', runner)
        self.assertFalse(self.evaluate('ui')['success'])
        other = self.lint_extra(candidate, runner, 'second')
        result = self.evaluate('ui')
        self.assertTrue(result['success'], result['infrastructureErrors'])
        path = other / 'execution-traces' / f'{report.LINT_SETTINGS}-lint.json'
        proof = report.json_file(path)
        self.write(path, dict(proof, ruleCount=proof['ruleCount'] + 1))
        self.assertFalse(self.evaluate('ui')['success'])
        for args in [('second', True, True), ('second', False, False), ('fixture-run', False, True)]:
            self.lint_live(other, *args)
            self.assertFalse(self.evaluate('ui')['success'])
        self.lint_live(other, 'second', False)
        self.write(other / 'go-candidate.json', dict(candidate, artifactId=99))
        self.assertFalse(self.evaluate('ui')['success'])
        self.write(other / 'go-candidate.json', candidate)
        self.write('runner.json', dict(runner, lintRelease='2.9.0'))
        self.assertFalse(self.evaluate('ui')['success'])

    def test_gopls_settings_report(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.GOPLS_SETTINGS}-options.json'
        proof = report.json_file(path)
        self.assertTrue(report.valid_gopls_settings(proof))
        for bad in (dict(before={}), dict(after={}), dict(after=proof['before']), dict(after=dict(unreachable='Error')),
                    dict(edits=proof['edits'][1:]), dict(restored=1), dict(cancelPreserved=False), dict(raw='unexpected')):
            self.assertFalse(report.valid_gopls_settings(dict(proof, **bad)))
        self.write(path, dict(proof, after=proof['before']))
        self.assertTrue(any(report.GOPLS_SETTINGS in err for err in report.read_ide(self.root, 'ui')[1]))

    def test_editing_rejects_missing_or_stale_controls(self):
        self.fill_ide('integration')
        proof = report.json_file(self.root / ef.EDIT_TRACE)

        def valid(**changes):
            return ef.valid_editing(dict(proof, **changes), self.root, 'fixture-run')

        self.assertTrue(valid())
        self.assertTrue(valid(line='\t//return 63', wrapped='\t/* return 63 */'))
        self.assertFalse(valid(wrapped='/*return 63*/'))
        self.assertFalse(valid(pairs=['()', '(']))
        self.assertFalse(valid(expansions=dict(goif='goif', goerr='goerr')))
        off, on = proof['postfix']
        for samples in ([], [on, off], [dict(off, items=[]), on], [off, dict(on, items=off['items'])],
                        [dict(off, enabled=0), on], [dict(off, items=on['items']), on]):
            self.assertFalse(valid(postfix=samples))
        for key in ef.editing_expected():
            self.assertFalse(valid(**{key: None}))
        for key, value in [('scratchRouted', True), ('scratchRemoved', False), ('settingsRestored', 1),
                           ('raw', 'var s = `a{\n\tb`'), ('line', '// return 63'), ('block', 'func b63() {}'),
                           ('insertion', 'return values.len()'), ('selection', 'return values'), ('runId', 'old')]:
            self.assertFalse(valid(**{key: value}))
        self.assertFalse(report.read_ide(self.root, 'integration')[1])
        (self.root / ef.edit_shot('scope')).write_bytes(b'other')
        self.assertTrue(any(ef.EDIT_CASE in error for error in report.read_ide(self.root, 'integration')[1]))

    def test_source_actions_require_only_confirmed_directive(self):
        self.fill_ide('integration')
        proof = report.json_file(self.root / report.SOURCE_ACTIONS)
        self.assertFalse(report.read_ide(self.root, 'integration')[1])
        for change in (dict(runId='old'), dict(exits=[]), dict(exits=[0, 0]), dict(exits=[False]),
                       dict(line='5'), dict(test='main.go')):
            self.write(report.SOURCE_ACTIONS, dict(proof, **change))
            self.assertTrue(any(h13.CONTEXT in e for e in report.read_ide(self.root, 'integration')[1]))

    def test_refactoring_package_move_evidence(self):
        self.fill_ide('integration')
        proof = report.json_file(self.root / b7.TRACE)

        def accepted(operations, **overrides):
            package = dict(result='EDIT', source=True, caller=True, resources=operations, documents=3, unversioned=0)
            package.update(overrides)
            evidence = dict(proof, renames={**proof['renames'], 'package': package})
            return b7.valid(evidence, self.root, 'fixture-run')

        observed = ['rename', 'rename', 'delete']
        for ops in (['rename'], ['rename', 'rename'], observed):
            self.assertTrue(accepted(ops), ops)
        for ops in ([], ['delete'], ['rename', 'delete'], ['rename', 'delete', 'rename'],
                    ['rename', 'rename', 'create'], ['rename'] * 3, observed + ['delete']):
            self.assertFalse(accepted(ops), ops)
        for change in (dict(source=False), dict(caller=False), dict(documents=2), dict(documents=4),
                       dict(unversioned=1), dict(unversioned=False), dict(extra=True)):
            self.assertFalse(accepted(observed, **change), change)

    def test_refactoring_contract(self):
        self.fill_ide('integration')
        proof = report.json_file(self.root / b7.TRACE)
        def valid(**kwargs):
            return b7.valid(dict(proof, **kwargs), self.root, 'fixture-run')
        self.assertTrue(valid())
        for key in ('undo', 'canceled', 'goTest', 'sameClient', 'staleRejected'):
            self.assertFalse(valid(**{key: 1}))
        self.assertFalse(valid(runId='old'))
        self.assertFalse(valid(menus=[]))
        self.assertFalse(valid(renames={**proof['renames'], 'symbol': dict(result='NO_RESULT')}))
        self.assertFalse(valid(renames={**proof['renames'], 'package': proof['renames']['symbol']}))
        self.assertFalse(valid(files={b7.CODE: b7.expected()[b7.CODE]}))
        self.assertFalse(valid(files={**b7.expected(), b7.USE: b7.FILES[b7.USE]}))
        self.assertFalse(valid(files={**b7.expected(), b7.USE: b7.expected()[b7.USE] + '// later\n'}))
        self.assertFalse(valid(staleRejected=False))
        rows = proof['actions']
        self.assertFalse(valid(actions=rows[::-1]))
        index = list(b7.CASES).index('right')
        row = rows[index]
        for change in [dict(invalid=['bad']), dict(offers=[]), dict(offers=[dict(row['offers'][0], resolved='FAILED')]),
                       dict(offers=[dict(row['offers'][0], command='gopls.change_signature')])]:
            self.assertFalse(valid(actions=rows[:index] + [dict(row, **change)] + rows[index+1:]))
        (self.root / b7.SHOT).write_bytes(b'other')
        self.assertTrue(any(nav.CASE in e for e in report.read_ide(self.root, 'integration')[1]))

    def test_context_rejects_wrong_environment_files_or_declaration(self):
        self.fill_ide('integration')
        proof = report.json_file(self.root / nav.CONTEXT)
        rows = proof['steps']
        self.assertTrue(nav.valid_context(proof, self.root, 'fixture-run'))
        self.assertFalse(nav.valid_context(proof, self.root, 'other'))
        self.assertEqual(5, len({r['target'] for r in rows}))
        extra = dict(rows[0], openSources=['main.go', 'use.go'])
        self.assertFalse(nav.valid_context(dict(proof, steps=[extra, *rows[1:]]), self.root, 'fixture-run'))
        for row in rows:
            text = nav.FILES[nav.CONTEXT_DIR + row['target']]
            self.assertTrue(text.startswith('B64Pick()', row['offset']))
            for key in row:
                bad = [dict(item, **{key: None}) if item is row else item for item in rows]
                self.assertFalse(nav.valid_context(dict(proof, steps=bad), self.root, 'fixture-run'))
        for key in ('diagnostic', 'files', 'target', 'offset', 'flags'):
            bad = [rows[0], dict(rows[1], **{key: rows[0][key]}), *rows[2:]]
            self.assertFalse(nav.valid_context(dict(proof, steps=bad), self.root, 'fixture-run'))
        self.assertFalse(report.read_ide(self.root, 'integration')[1])
        (self.root / nav.context_shot('cgo')).write_bytes(b'other')
        self.assertTrue(any(nav.CASE in e for e in report.read_ide(self.root, 'integration')[1]))

    def test_categories_reject_missing_label_position_stale_or_duplicate(self):
        self.fill_ide('integration')
        proof = report.json_file(self.root / ef.HINT_TRACE)
        phases = proof['phases']
        self.assertTrue(ef.valid_categories(proof, self.root, 'fixture-run'))
        self.assertEqual([8, 8, 8, 1, 0], [len(p['rendered']) for p in phases])
        self.assertEqual(8, len(set(phases[0]['rendered'])))
        for index, phase in enumerate(phases):
            for key in phase:
                bad = list(phases)
                bad[index] = dict(phase, **{key: None})
                self.assertFalse(ef.valid_categories(dict(proof, phases=bad), self.root, 'fixture-run'))
        first = phases[0]
        for field in ('label', 'offset'):
            for i in range(8):
                hints = list(first['protocol'])
                hints[i] = dict(hints[i], **{field: 'wrong'})
                bad = [dict(first, protocol=hints), *phases[1:]]
                self.assertFalse(ef.valid_categories(dict(proof, phases=bad), self.root, 'fixture-run'))
        for offsets in ([0], first['rendered'] * 2):
            bad = [*phases[:-1], dict(phases[-1], rendered=offsets)]
            self.assertFalse(ef.valid_categories(dict(proof, phases=bad), self.root, 'fixture-run'))
        self.assertFalse(report.read_ide(self.root, 'integration')[1])
        (self.root / ef.hint_shot('scheme')).unlink()
        self.assertTrue(any(ef.HINT_CASE in e for e in report.read_ide(self.root, 'integration')[1]))

    def test_hierarchy_evidence_requires_exact_edges_and_revision(self):
        self.fill_ide('integration')
        proof = report.json_file(self.root / nav.HIERARCHY)

        def valid(**changes):
            return nav.valid_hierarchy(dict(proof, **changes), self.root, 'fixture-run')

        self.assertTrue(valid())
        graph = proof['protocol']
        for key in graph:
            self.assertFalse(valid(protocol=dict(graph, **{key: None})))
        for key, value in [('callers', graph['callees']), ('callees', graph['callers']),
                           ('expanded', graph['expanded'][1:]),
                           ('leaf', graph['callees']), ('subtypes', graph['supertypes']),
                           ('callees', [dict(graph['callees'][0], site=0)]),
                           ('root', dict(graph['root'], file=nav.API)), ('revised', graph['callees'])]:
            self.assertFalse(valid(protocol=dict(graph, **{key: value})))
        for rev in ([0, 0, 1], [1, 2, 1], [False, 1, 2], [1, 2], None):
            self.assertFalse(valid(revisions=rev))
        for key in ('canceled', 'restored', 'sameClient'):
            self.assertFalse(valid(**{key: 1}))
        self.assertFalse(valid(runId='old'))
        self.assertFalse(valid(shots={}))
        self.assertFalse(report.read_ide(self.root, 'integration')[1])
        (self.root / nav.hierarchy_shot('expanded')).write_bytes(b'replaced')
        self.assertTrue(any(nav.CASE in error for error in report.read_ide(self.root, 'integration')[1]))

    def test_navigation_project_and_offsets(self):
        nav.prepare(self.root)
        nav.verify(self.root)
        rows = nav.expected()
        calls = [r for r in rows if r['kind'] in ('first', 'second')]
        self.assertEqual(2, len(calls))
        self.assertLess(calls[0]['offset'], calls[1]['offset'])
        for call in calls:
            prefix = nav.FILES[nav.MAIN].encode('utf-16-le')[:2 * call['offset']].decode('utf-16-le')
            self.assertEqual('B61Once()', nav.FILES[nav.MAIN][len(prefix):][:9])
            self.assertIn('🚀', prefix.splitlines()[-1])
        self.assertEqual(nav.DEP, next(r['target'] for r in rows if r['kind'] == 'dependency'))
        (self.root / nav.API).write_text('package api\n')
        with self.assertRaises(ValueError):
            nav.verify(self.root)

    def test_navigation_project_rejects_stale_or_ambiguous_evidence(self):
        self.fill_ide('integration')
        proof = report.json_file(self.root / nav.TRACE)
        self.assertTrue(nav.valid(proof, self.root, 'fixture-run'))
        for key in ('switchedRequestCanceled', 'sameClient', 'closed'):
            self.assertFalse(nav.valid(dict(proof, **{key: 1}), self.root, 'fixture-run'))
        for row in proof['steps']:
            for key, value in [('origin', 'foreign.go'), ('target', 'foreign.go'), ('start', row['start'] + 1),
                               ('offset', row['offset'] + 1), ('rows', False)]:
                bad = [dict(item, **{key: value}) if item is row else item for item in proof['steps']]
                self.assertFalse(nav.valid(dict(proof, steps=bad), self.root, 'fixture-run'))
        for bad in (dict(runId='stale'), dict(steps=proof['steps'][:-1]), dict(shots={}), dict(extra=True)):
            self.assertFalse(nav.valid(dict(proof, **bad), self.root, 'fixture-run'))
        self.assertFalse(report.read_ide(self.root, 'integration')[1])
        (self.root / nav.shot('second')).write_bytes(b'replaced')
        self.assertTrue(any(nav.CASE in e for e in report.read_ide(self.root, 'integration')[1]))

    def test_assign_warning_proof(self):
        self.fill_ide('ui')
        case = report.GOPLS_SETTINGS
        path = self.root / 'execution-traces' / f'{case}-options.json'
        proof = report.json_file(path)
        diag = proof['diagnostic']
        self.assertFalse(report.read_ide(self.root, 'ui')[1])
        for bad in (dict(catalog=['assign', 'On', 'golangci-lint']), dict(project=['On', 'On', 'Server']),
                    dict(severity='Hint'), dict(caret=0), dict(action='Apply all'), dict(draftCanceled=1),
                    dict(before=''), dict(cancel=diag['applied']), dict(applied=diag['applied'].replace(' + 1', '')),
                    dict(undo=diag['applied']), dict(disabled=diag['before']), dict(problemCounts=[1, 1, 0, 0]),
                    dict(problemCounts=[True, 1, 0, 1]), dict(fixShot=''), dict(extra=True)):
            with self.subTest(bad=bad):
                self.assertFalse(report.valid_gopls_settings(dict(proof, diagnostic=dict(diag, **bad))))
        for label in ('rule', 'problem', 'fix', 'applied', 'undo'):
            shot = self.root / 'screenshots' / f'{case}-{label}-observed.png'
            shot.write_bytes(b'replaced')
            self.assertTrue(any(case in err for err in report.read_ide(self.root, 'ui')[1]))
            shot.write_bytes(b'test-only')
        shot.unlink()
        self.assertTrue(any(case in err for err in report.read_ide(self.root, 'ui')[1]))
        shot.write_bytes(b'test-only')
        self.write(path, dict(proof, runId='foreign'))
        self.assertTrue(any(case in err for err in report.read_ide(self.root, 'ui')[1]))

    def test_project_analyzer_report(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.PROJECT_ANALYZERS}-layers.json'
        proof = report.json_file(path)
        self.assertTrue(report.valid_analyzer_layers(proof))
        for bad in (dict(catalog=['assign', 'On', 'golangci-lint']), dict(families={}), dict(families=dict(proof['families'], gopls=True)),
                    dict(families=dict(proof['families'], Staticcheck=4096)), dict(severity='Error'),
                    dict(rows=proof['rows'][:-1]), dict(restored=False), dict(cancelPreserved=1), dict(extra=1)):
            self.assertFalse(report.valid_analyzer_layers(dict(proof, **bad)))
        self.write(path, dict(proof, severity='Hint'))
        self.assertTrue(any(report.PROJECT_ANALYZERS in err for err in report.read_ide(self.root, 'ui')[1]))

    def test_compact_settings_report(self):
        self.fill_ide('ui')
        for case, suffix, bad in (
                (report.COMPACT_PROJECT, 'compact-Build', dict(fullContext=False)),
                (report.COMPACT_PROJECT, 'compact-Environment', dict(value='allowed')),
                (report.COMPACT_PROJECT, 'compact-Environment', dict(inputMatched=1)),
                (report.COMPACT_SETTINGS, 'compact', dict(ordered=False)),
                (report.COMPACT_SETTINGS, 'compact', dict(visits=['Tools', 'Analyzers', 'Editor'])),
                ('U23-resolution-notifications', 'r28-f2', dict(selectedReasonVisible=False))):
            path = self.root / 'execution-traces' / f'{case}-{suffix}.json'
            proof = report.json_file(path)
            self.write(path, dict(proof, **bad))
            self.assertTrue(any(case in err for err in report.read_ide(self.root, 'ui')[1]))
            self.write(path, proof)
        self.assertFalse(report.read_ide(self.root, 'ui')[1])

    def test_analyzer_report(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.ANALYZERS}-analyzers.json'
        proof = report.json_file(path)
        self.assertTrue(report.valid_analyzers(proof))
        for bad in (dict(staticcheckEnabled=[True, True]), dict(staticcheckEnabled=[False, False]),
                    dict(filtersReached=3), dict(summaryVisible=False), dict(overrideVisible=False),
                    dict(effective='On'), {'from': 'Server'}):
            self.assertFalse(report.valid_analyzers(dict(proof, compact=dict(proof['compact'], **bad))))
        for bad in (dict(catalog=['assign', 'Off', 'Go Analysis']), dict(filtered=True), dict(count=5), dict(states=[]), dict(applied=False),
                    dict(restored=False), dict(cancelPreserved=1), dict(extra='unexpected')):
            self.assertFalse(report.valid_analyzers(dict(proof, **bad)))
        self.write(path, dict(proof, runId='foreign'))
        self.assertTrue(any(report.ANALYZERS in err for err in report.read_ide(self.root, 'ui')[1]))

    def opt_fixture(self, case):
        import hashlib
        shots = {label: hashlib.sha256(b'test-only').hexdigest() for label in opt.SHOTS[case]}
        record = dict(runId='fixture-run', command=opt.command(case), shots=shots, positions=opt.POSITIONS[case])
        if case == opt.DECISIONS:
            return dict(record, locations=opt.LOCATIONS, cliCalls=2, rerun=True)
        offsets = ['0x0017', '0x001c']
        return dict(record, call=['main.Use', offsets[0], 'CALL', 'main.Force(SB)', 'calc.go:12'],
                    cliOffset=offsets[0], cliOffsets=offsets, offsets=offsets, stopped=True, inlineBodyLine=7)

    def test_opt_evidence_and_identity(self):
        self.fill_ide('integration')
        traces = self.root / 'execution-traces'
        for case in opt.SHOTS:
            data = report.json_file(traces / f'{case}-opt.json')
            self.assertTrue(opt.valid_evidence(case, data, traces, 'fixture-run'))
            bad = [dict(runId='foreign'), dict(shots={}), dict(command=['build', '-gcflags=all=-S']),
                   dict(positions={}), dict(environment={})]
            if case == opt.DECISIONS:
                bad.extend([dict(locations=[]), dict(cliCalls=True), dict(rerun=False)])
            else:
                bad.extend([dict(stopped=False), dict(offsets=['0x0000']), dict(cliOffset='0x0001'),
                            dict(call=[]), dict(cliOffsets=[]), dict(inlineBodyLine=12)])
            for change in bad:
                self.assertFalse(opt.valid_evidence(case, dict(data, **change), traces, 'fixture-run'))
            png = self.root / 'screenshots' / f'{case}-{opt.SHOTS[case][0]}-observed.png'
            png.write_bytes(b'changed')
            self.assertFalse(opt.valid_evidence(case, data, traces, 'fixture-run'))

    def trace_fixture(self, case):
        import hashlib
        shots = {label: hashlib.sha256(b'test-only').hexdigest() for label in tf.SHOTS[case]}
        proof = dict(runId='fixture-run', shots=shots)
        if case == tf.CAPTURE:
            runs = {}
            for label in (*tf.SHOTS[case], 'stop'):
                flags = ['-record=<private>', 'one value'] if label == 'application' else [tf.COMMANDS[label], '-test.trace=<private>']
                if label == 'stop':
                    proof['stopCommand'] = flags
                else:
                    runs[label] = dict(events=dict(Sync=2, StateTransition=29), command=flags)
                self.write(f'execution-traces/{case}-{label}.json', dict(runId='fixture-run', buildOnly=False,
                    kind='BUILD' if label == 'application' else 'TEST', exitCode=int(label in ('failure', 'stop')),
                    handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution',
                    consolePrefix='Go test execution stopped by user' if label == 'stop' else 'See Go Trace.'))
            return dict(proof, runs=runs, tabs=4, copies=4, childExited=True, stagingRemoved=True)
        profiles = {}
        identity = 'ca421836-9543-429d-8a8e-4e8febf82d13'
        for kind in tf.KINDS:
            n = int(kind != 'net')
            totals = [['contentions', n, 'count'], ['delay', n * 350, 'nanoseconds']]
            profiles[kind] = dict(command=['tool', 'trace', '-pprof=' + kind, 'control.trace'],
                                  totals=totals, cli=totals, traceId=identity, samples=n)
        return dict(proof, command=tf.RECORD, traceId=identity, profiles=profiles, duration=100, line=9, stale=True,
                    keyboard=dict(lanes=[0, 1, 0], tabExit=True, empty=True, source='Enter', range=[50, 200, 150], zoomed=True),
                    region='blocked', wait='Waiting · chan receive', reopened=True, incompatible=True,
                    exportMatches=True, deletedCopy=True)

    def test_trace_run_binding_and_observations(self):
        self.fill_ide('integration')
        traces = self.root / 'execution-traces'
        for case in tf.SHOTS:
            data = report.json_file(traces / f'{case}-trace.json')
            def valid(**updates):
                return tf.valid_evidence(case, dict(data, **updates), traces, 'fixture-run')
            self.assertTrue(valid())
            self.assertFalse(valid(runId='foreign'))
            self.assertFalse(valid(shots={}))
            if case == tf.CAPTURE:
                for wrong in (dict(stagingRemoved=False), dict(childExited=False), dict(tabs=5), dict(copies=True),
                              dict(stopCommand=['-password=value']), dict(runs={})):
                    self.assertFalse(valid(**wrong))
                for label in (*tf.SHOTS[case], 'stop'):
                    path = traces / f'{case}-{label}.json'
                    row = report.json_file(path)
                    for wrong in (dict(runId='old'), dict(exitCode=False), dict(consolePrefix='')):
                        self.write(path, dict(row, **wrong))
                        self.assertFalse(valid())
                    self.write(path, row)
                for wrong in (dict(events={}), dict(events=dict(Sync=2, StateTransition=True)), dict(command=[])):
                    self.assertFalse(valid(runs=dict(data['runs'], test=dict(data['runs']['test'], **wrong))))
            else:
                for bad in (dict(lanes=[0, 0, 0]), dict(lanes=[0, True, 0]), dict(range=[50, 200, 10]),
                            dict(range=[10, 10, 0]), dict(range=[0, 1, True]), dict(zoomed=False),
                            dict(tabExit=False), dict(empty=False), dict(source='button')):
                    self.assertFalse(valid(keyboard=dict(data['keyboard'], **bad)))
                for wrong in (dict(profiles={}), dict(duration=True), dict(line=10), dict(stale=False), dict(wait=''),
                              dict(incompatible=False), dict(exportMatches=False), dict(deletedCopy=False), dict(reopened=False)):
                    self.assertFalse(valid(**wrong))
                for kind, row in data['profiles'].items():
                    for wrong in (dict(traceId='bad'), dict(samples=True), dict(command=[]), dict(cli=[]), dict(totals=[])):
                        self.assertFalse(valid(profiles=dict(data['profiles'], **{kind: dict(row, **wrong)})))
            shot = self.root / 'screenshots' / f'{case}-{tf.SHOTS[case][0]}-observed.png'
            shot.write_bytes(b'changed')
            self.assertFalse(valid())
            shot.unlink()
            self.assertFalse(valid())

    def test_profile_requires_observed_metrics_and_both_executions(self):
        self.fill_ide('integration')
        traces = self.root / 'execution-traces'
        data = report.json_file(traces / f'{report.PROFILE}-pprof.json')
        self.assertTrue(report.valid_profile_evidence(data, traces, 'fixture-run'))
        for wrong in (dict(metrics={}), dict(childExited=False), dict(stagingRemoved=False), dict(tabCountAfterStop=4)):
            self.assertFalse(report.valid_profile_evidence(dict(data, **wrong), traces, 'fixture-run'))
        for bad in (dict(recursiveFrames=3), dict(metric=True), dict(zoomContained=False), dict(tabExit=False), dict(source='button')):
            changed = dict(data, views=dict(data['views'], keyboard=dict(data['views']['keyboard'], **bad)))
            self.assertFalse(report.valid_profile_evidence(changed, traces, 'fixture-run'))
        for wrong in (dict(costs=[0, 4]), dict(costs=[False, True]), dict(recursiveFrames=1), dict(actualLine=25)):
            changed = dict(data, views=dict(data['views'], **wrong))
            self.assertFalse(report.valid_profile_evidence(changed, traces, 'fixture-run'))
        for wrong in (dict(delta=[1, 0, 1]), dict(delta=[True, False, -1]), dict(privateOutput=False),
                      dict(exportMatches=False), dict(sourcePreserved=False), dict(remaining=5)):
            self.assertFalse(report.valid_profile_evidence(dict(data, management=dict(data['management'], **wrong)), traces, 'fixture-run'))
        for kind in ('CPU', 'MEMORY', 'application'):
            path = traces / f'{report.PROFILE}-{kind}.json'
            trace = report.json_file(path)
            self.write(path, dict(trace, exitCode=False))
            self.assertFalse(report.valid_profile_evidence(data, traces, 'fixture-run'))
            self.write(path, trace)

    def test_coverage_contracts_require_observed_runs(self):
        for case in cov.SCREENSHOTS:
            proof = cov.fixture(case)
            self.assertTrue(cov.valid_evidence(case, proof), case)
            for other in cov.SCREENSHOTS:
                if case != other:
                    self.assertFalse(cov.valid_evidence(case, cov.fixture(other)), (case, other))
        proof = cov.fixture(cov.TEST)
        proof['runs'][0]['referenceCovered'] = 1
        self.assertFalse(cov.valid_evidence(cov.TEST, proof))
        proof = cov.fixture(cov.HISTORY)
        proof['deletedCopy'] = False
        self.assertFalse(cov.valid_evidence(cov.HISTORY, proof))
        self.fill_ide('integration')
        case = cov.TEST
        path = self.root / f'execution-traces/{case}-SET.json'
        data = report.json_file(path)
        self.assertTrue(cov.valid_traces(case, path.parent, 'fixture-run'))
        self.write(path, dict(data, coverage=False))
        self.assertFalse(cov.valid_traces(case, path.parent, 'fixture-run'))
        self.write(path, dict(data, exitCode=True))
        self.assertFalse(cov.valid_traces(case, path.parent, 'fixture-run'))
        path.unlink()
        self.assertFalse(cov.valid_traces(case, path.parent, 'fixture-run'))

    def test_coverage_stop_requires_cancellation_and_clean_exit_evidence(self):
        self.fill_ide('integration')
        case = cov.FAILURE
        traces = self.root / 'execution-traces'
        path = traces / f'{case}-stop.json'
        trace = report.json_file(path)
        def valid():
            return cov.valid_traces(case, traces, 'fixture-run')
        for code in (1, 137, 143):
            self.write(path, dict(trace, exitCode=code))
            self.assertTrue(valid(), code)
        for code in (0, 2, 139, -1, True, 137.0, '137', None):
            self.write(path, dict(trace, exitCode=code))
            self.assertFalse(valid(), code)
        for marker in ('Go test execution stopped by user', 'Go execution canceled',
                       'Go Coverage: no complete result for this run.'):
            self.write(path, dict(trace, consolePrefix=trace['consolePrefix'].replace(marker, '')))
            self.assertFalse(valid(), marker)
        self.write(path, trace)
        for label in ('compile', 'conflict', 'failed'):
            other = traces / f'{case}-{label}.json'
            original = report.json_file(other)
            self.write(other, dict(original, exitCode=137))
            self.assertFalse(valid(), label)
            self.write(other, original)
        for field in ('childExited', 'stagingRemoved', 'stopEntered', 'unchangedHistory'):
            self.assertFalse(cov.valid_evidence(case, dict(cov.fixture(case), **{field: False})))

    def test_cold_module_storage_reads_only_fixture_metadata(self):
        idea = self.root / '.idea'
        idea.mkdir()
        def storage():
            return cold.module_storage(self.root)
        self.assertEqual('missing', storage()['iml'])
        entry = '<module filepath="$PROJECT_DIR$/.idea/go-tools.iml" />'
        registry = '<project><component name="ProjectModuleManager"><modules>{}</modules></component></project>'
        xml = idea / 'modules.xml'
        iml = idea / 'go-tools.iml'
        xml.write_text(registry.format(entry))
        iml.write_text('<module type="OPENIDE_GO_MODULE"/>')
        self.assertEqual(dict(registry='ok', iml='ok', moduleCount=1, registered=True,
                              moduleType='OPENIDE_GO_MODULE'), storage())
        xml.write_text(registry.format(entry + entry))
        self.assertFalse(storage()['registered'])
        xml.write_text(registry.format(entry.replace('go-tools', 'other')))
        self.assertFalse(storage()['registered'])
        iml.write_text('<module type="JAVA_MODULE"/>')
        self.assertEqual('JAVA_MODULE', storage()['moduleType'])
        iml.write_text('<module')
        self.assertEqual('unreadable', storage()['iml'])

    def test_cold_model_rejects_lost_module_despite_healthy_gopls(self):
        self.fill_cold()
        for case in cold.TOPOLOGIES:
            path = self.root / 'cold-starts' / case
            def validate():
                return cold.validate_case(path, case, 'fixture-run', 'dark', '1.0')
            tabs = path / 'tabs'
            model = report.json_file(tabs / 'cold-model.json')
            # The cache is diagnostic. Only the synchronized model is authoritative.
            self.write(tabs / 'cold-model.json', dict(model, beforeJps=[]))
            self.assertEqual('PASS', validate()['status'])
            for change in (dict(afterJps=[]), dict(afterJps=[dict(name='go-tools', type='JAVA_MODULE')]),
                           dict(afterJps=model['afterJps'] * 2), dict(phase='seed'), dict(runId='other')):
                self.write(tabs / 'cold-model.json', dict(model, **change))
                with self.assertRaises(ValueError):
                    validate()
            self.write(tabs / 'cold-model.json', model)
            obs = report.json_file(tabs / 'cold-observation.json')
            self.write(tabs / 'cold-observation.json', dict(obs, dedicated=False))
            with self.assertRaisesRegex(ValueError, 'tabs: .*dedicated'):
                validate()
            self.write(tabs / 'cold-observation.json', obs)
            for phase, stage in [('seed', 'afterExit'), ('tabs', 'beforeOpen'), ('empty', 'afterExit')]:
                file = path / phase / 'cold-storage.json'
                proof = report.json_file(file)
                for change in (dict(registered=False), dict(moduleType='JAVA_MODULE'),
                               dict(iml='missing'), dict(moduleCount=True)):
                    self.write(file, dict(proof, **{stage: dict(proof[stage], **change)}))
                    with self.assertRaisesRegex(ValueError, phase + ': .*' + stage):
                        validate()
                self.write(file, proof)

    def test_cold_coverage_history_identity_required(self):
        self.fill_cold()
        case = 'I51-cold-single-module'
        path = self.root / 'cold-starts' / case
        file = path / 'tabs/cold-observation.json'
        proof = report.json_file(file)
        copy = dict(proof['coverage'], sha='b'*64)
        self.write(file, dict(proof, coverage=copy))
        with self.assertRaisesRegex(ValueError, 'Coverage history changed'):
            cold.validate_case(path,case,'fixture-run','dark','1.0')
        self.write(file, dict(proof, coverage=dict(proof['coverage'], shown=False)))
        with self.assertRaises(ValueError):
            cold.validate_case(path,case,'fixture-run','dark','1.0')

    def test_delve_contracts(self):
        for case in delve.CASES:
            proof = delve.fixture(case)
            self.assertTrue(delve.valid_evidence(case, proof))
            for invalid in [dict(lines=[5, 5]), dict(values=['41', '41']), dict(exitCode=False),
                            dict(file='wrong.go'), dict(stacks=0), dict(marker='')]:
                self.assertFalse(delve.valid_evidence(case, dict(proof, **invalid)))

        self.assertFalse(delve.valid_evidence(delve.ASSIGN, delve.fixture('I61-delve-main')))
        self.assertFalse(delve.valid_evidence(delve.ASSIGN, dict(delve.fixture(delve.ASSIGN), lines=[5, 6])))

    def test_d5_evidence_cannot_be_replayed(self):
        for case in delve.D5:
            for other in delve.CASES:
                if case != other:
                    self.assertFalse(delve.valid_evidence(case, delve.fixture(other)))
        for key in ('childExited', 'stagingRemoved', 'exitCode'):
            proof = delve.fixture(delve.STOP)
            proof[key] = 0 if key == 'exitCode' else False
            self.assertFalse(delve.valid_evidence(delve.STOP, proof))

    def test_delve_inspection_contract(self):
        for key in ('pcMatchesRegister', 'memoryHex', 'readOnly', 'inlinePointer', 'hoverRange'):
            proof = delve.fixture(delve.ASSIGN)
            del proof[key]
            self.assertFalse(delve.valid_evidence(delve.ASSIGN, proof))
            proof[key] = False
            self.assertFalse(delve.valid_evidence(delve.ASSIGN, proof))
        self.assertIn(f'screenshots/{delve.ASSIGN}-disassembly.png', report.REQUIRED_EVIDENCE[delve.ASSIGN])

    def test_h16_evidence_contracts(self):
        for case in h16.SCREENSHOTS:
            self.assertTrue(h16.valid_evidence(case, h16.fixture(case)), case)
        for case, mutate in (
                (h16.USAGES, lambda p: p['rows'][1].update(caret=p['rows'][0]['caret'])),
                (h16.USAGES, lambda p: p['rows'][1].update(selected=0)),
                (h16.USAGES, lambda p: p['rows'][0].update(labels=['same', 'same'])),
                (h16.SCHEME, lambda p: p['phases'][1].update(font=0)),
                (h16.SCHEME, lambda p: p['phases'][2].update(rgb=-456)),
                (h16.SDK, lambda p: p.update(treePath=['Project', 'src', 'print.go'])),
                (h16.SDK, lambda p: p.update(projectContent=True)),
                (h16.SDK, lambda p: p.update(lexerScopes=['source.go'])),
                (h16.SDK, lambda p: p.update(unchanged=False)),
                (h16.THEME, lambda p: p['phases'][1].update(dark=False)),
                (h16.THEME, lambda p: p['phases'][2].update(id='wrong')),
                (h16.THEME, lambda p: p['phases'][1].update(editorBackground=p['phases'][0]['editorBackground'])),
                (h16.THEME, lambda p: p['phases'][0].update(iconInk=0))):
            proof = h16.fixture(case)
            mutate(proof)
            self.assertFalse(h16.valid_evidence(case, proof), case)

    def test_h15_evidence_contracts(self):
        for case in h15.SCREENSHOTS:
            self.assertTrue(h15.valid_evidence(case,h15.fixture(case)),case)
        for case,mutate in ((h15.FLAGS,lambda p:p['intents']['LSP'].append('-cover')),
                            (h15.CANCEL,lambda p:p.update(childDead=False)),
                            (h15.SDK,lambda p:p['phases'][1].update(registeredBeforeApply=True)),
                            (h15.ENV,lambda p:p['maskedRows'][0].__setitem__(2,'secret')),
                            (h15.TASK,lambda p:p.update(managerRestored=False))):
            proof=h15.fixture(case); mutate(proof)
            self.assertFalse(h15.valid_evidence(case,proof),case)

    def test_h15_raw_traces(self):
        directory=self.root/'execution-traces'; directory.mkdir(exist_ok=True)
        for case in h15.SCREENSHOTS:
            for suffix,row in h15.traces(case,'fixture-run').items():
                self.write(f'execution-traces/{case}-{suffix}',row)
            self.assertTrue(h15.valid_traces(case,directory,'fixture-run'),case)
            if case!=h15.ENV:
                suffix=next(iter(h15.traces(case,'fixture-run')))
                path=directory/f'{case}-{suffix}'
                row=json.loads(path.read_text()); row['runId']='stale'; path.write_text(json.dumps(row))
                self.assertFalse(h15.valid_traces(case,directory,'fixture-run'),case)

    def test_h15_sdk_chooser_readiness(self):
        directory=self.root/'execution-traces'; directory.mkdir(exist_ok=True)
        case=h15.SDK
        baseline=h15.traces(case,'fixture-run')
        for suffix,row in baseline.items():
            self.write(f'execution-traces/{case}-{suffix}',row)
        self.assertTrue(h15.valid_traces(case,directory,'fixture-run'))
        for phase in ('draft-cancel','draft-apply'):
            suffix=phase+'-readiness.json'
            path=directory/f'{case}-{suffix}'
            row=baseline[suffix]
            for change in (dict(nioPath=None,vfsPath='/fixture/sdk'),
                           dict(nioPath='/fixture/sdk',vfsPath=None)):
                path.write_text(json.dumps(dict(row,**change)))
                self.assertTrue(h15.valid_traces(case,directory,'fixture-run'))
            for change in (dict(nioPath=None,vfsPath=None),dict(nioPath='/wrong'),
                           dict(vfsPath='/wrong'),dict(location='/wrong'),dict(selectedHome='/wrong'),
                           dict(selectionCount=2),dict(okEnabled=False),dict(okReachable=False),
                           dict(ready=False),dict(runId='stale')):
                path.write_text(json.dumps(dict(row,**change)))
                self.assertFalse(h15.valid_traces(case,directory,'fixture-run'),change)
            path.unlink()
            self.assertFalse(h15.valid_traces(case,directory,'fixture-run'))
            path.write_text(json.dumps(row))

    def test_h14_toolchain_contract(self):
        self.assertTrue(h14.valid_evidence(h14.fixture()))
        for mutate in (lambda p:p['phases'][2].update(effectiveHome=p['configuredHome']),
                       lambda p:p['phases'][2].update(cacheSelected=False),
                       lambda p:p['phases'][2]['navigation'].update(target=p['configuredHome']+'/src/fmt/print.go'),
                       lambda p:p['phases'][5].update(observedPolicy='auto'),
                       lambda p:p.update(registryRestored=False),
                       lambda p:p['executions'].pop()):
            proof=h14.fixture(); mutate(proof)
            self.assertFalse(h14.valid_evidence(proof))
        self.fill_ide('integration')
        directory=self.root/'execution-traces'
        self.assertTrue(h14.valid_traces(h14.fixture(),directory,'fixture-run'))
        path=directory/f'{h14.TOOLCHAIN}-auto-cache-run.json'
        data=json.loads(path.read_text());data['consolePrefix']='R28_TOOLCHAIN_go1.26.0';path.write_text(json.dumps(data))
        self.assertFalse(h14.valid_traces(h14.fixture(),directory,'fixture-run'))

    def test_h14_workspace_and_slow_proxy_contracts(self):
        for case in (h14.WORKSPACE,h14.SLOW):
            self.assertTrue(h14.valid_evidence(case,h14.fixture(case)))
        for case,mutate in ((h14.WORKSPACE,lambda p:p['phases'][0].update(outsideInWorkspace=True)),
                           (h14.WORKSPACE,lambda p:p['phases'][2].update(p['phases'][1],phase='removed')),
                           (h14.WORKSPACE,lambda p:p['phases'][2].update(outsideDiagnostic=False)),
                           (h14.WORKSPACE,lambda p:p['phases'][3].update(outsideDiagnostic=True)),
                           (h14.SLOW,lambda p:p.update(socketClosedWithoutReply=False)),
                           (h14.SLOW,lambda p:p.update(earlyCaret=400)),
                           (h14.SLOW,lambda p:p.update(explicitExits=[0])),
                           (h14.SLOW,lambda p:p.update(serverStopped=False))):
            proof=h14.fixture(case);mutate(proof)
            self.assertFalse(h14.valid_evidence(case,proof))
        self.fill_ide('integration')
        directory=self.root/'execution-traces'
        for case in (h14.WORKSPACE,h14.SLOW):
            self.assertTrue(h14.valid_traces(h14.fixture(case),directory,'fixture-run',case))
        path=directory/f'{h14.SLOW}-cancelled-observed.json'
        proof=json.loads(path.read_text());proof['transitionsAfter']+=1;path.write_text(json.dumps(proof))
        self.assertFalse(h14.valid_traces(h14.fixture(h14.SLOW),directory,'fixture-run',h14.SLOW))

    @unittest.skipUnless(platform.system()=='Linux','POSIX cold fixture wrapper')
    def test_cold_wrapper_counts_only_actual_serve_exec(self):
        import subprocess
        executable=self.root/'actual'
        executable.write_text('#!/bin/sh\nprintf "%s\\n" "$1"\n')
        executable.chmod(0o700)
        log=self.root/'serve.log'; log.write_text('')
        wrapper=self.root/'cold-bin'/'gopls'
        cold.serve_wrapper(wrapper,executable,log)
        subprocess.run([str(wrapper),'version'],capture_output=True,check=True)
        self.assertEqual([],cold.pids(log))
        process=subprocess.Popen([str(wrapper),'serve','private-canary'],stdout=subprocess.PIPE)
        output,_=process.communicate(timeout=10)
        self.assertEqual(0,process.returncode)
        self.assertEqual(b'serve\n',output)
        self.assertEqual([process.pid],cold.pids(log))
        self.assertNotIn('private-canary',log.read_text())

    def test_cold_contract_requires_real_separate_phase_evidence(self):
        self.fill_cold()
        for case in cold.TOPOLOGIES:
            path=self.root/'cold-starts'/case
            self.assertEqual('PASS',cold.validate_case(path,case,'fixture-run','dark','1.0')['status'])
        case=next(iter(cold.TOPOLOGIES)); path=self.root/'cold-starts'/case
        for name,change in (('tabs/cold-observation.json',{'idePid':100}),
                            ('tabs/cold-runner.json',{'exitCode':1}),
                            ('tabs/cold-runner.json',{'serveAfterExit':[111]}),
                            ('tabs/cold-observation.json',{'tabs':[]}),
                            ('tabs/cold-observation.json',{'tabs':['main.go','unexpected.txt']}),
                            ('empty/cold-observation.json',{'tabs':['main.go']}),
                            ('empty/cold-observation.json',{'clients':1}),
                            ('tabs/ide-environment.json',{'uiScaleRequested':'2.0'})):
            file=path/name; original=file.read_text();data=json.loads(original);data.update(change);file.write_text(json.dumps(data))
            with self.assertRaises(ValueError):cold.validate_case(path,case,'fixture-run','dark','1.0')
            file.write_text(original)
        log=path/'tabs/cold-serve.log';log.write_text('111\n112\n')
        with self.assertRaises(ValueError):cold.validate_case(path,case,'fixture-run','dark','1.0')

    def test_h13_evidence_fail_closed(self):
        for case in h13.SCREENSHOTS:
            self.assertTrue(h13.valid_evidence(case, h13.fixture(case)), case)
        for case, mutate in (
                (h13.STD, lambda p: p.update(target='src/fmt/not-actual.go')),
                (h13.STD, lambda p: p.update(caret=p['declaration']+7)),
                (h13.TRANSPORT, lambda p: p['phases'][1].update(tlsConnections=0)),
                (h13.TRANSPORT, lambda p: p['phases'][2].update(exits=[0])),
                (h13.CONTEXT, lambda p: p['phases'][3].update(exit=0)),
                (h13.CONTEXT, lambda p: p['phases'][4].update(cwd='project')),
                (h13.CONFIGURE, lambda p: p.update(events=['removed','added'])),
                (h13.CONFIGURE, lambda p: p['sections'].remove('gopls')),
                (h13.MANIFEST, lambda p: p['phases'][0].update(exists=True)),
                (h13.MANIFEST, lambda p: p['phases'][1].update(selected='elsewhere/go.mod')),
                (h13.MANIFEST, lambda p: p['paths'].update(copyEmpty=False)),
                (h13.MANIFEST, lambda p: p['paths'].update(chosen=p['paths']['chosen'].replace('case', 'Case'))),
                (h13.MANIFEST, lambda p: p['cancelledWithoutLaunch'].pop()),
                (h13.ADVANCED, lambda p: p['rejected'].pop())):
            proof=h13.fixture(case); mutate(proof)
            self.assertFalse(h13.valid_evidence(case,proof),case)

    def test_h13_manifest_isolation_preserves_populated_or_absent_workspace(self):
        for has_workspace in (True, False):
            proof = h13.fixture(h13.MANIFEST)
            if not has_workspace:
                proof['rootManifestsBefore']['go.work'] = 'absent'
                proof['rootManifestsAfter']['go.work'] = 'absent'
            self.assertTrue(h13.valid_evidence(h13.MANIFEST, proof))
            directory = self.root / 'execution-traces'
            directory.mkdir(exist_ok=True)
            for suffix, trace in h13.trace_fixtures(h13.MANIFEST, proof, 'fixture-run').items():
                (directory / f'{h13.MANIFEST}-{suffix}').write_text(json.dumps(trace))
            self.assertTrue(h13.valid_traces(h13.MANIFEST, proof, directory, 'fixture-run'))
            path = directory / f'{h13.MANIFEST}-baseline.json'
            trace = json.loads(path.read_text())
            trace['rootManifests']['go.work'] = 'c'*64
            path.write_text(json.dumps(trace))
            self.assertFalse(h13.valid_traces(h13.MANIFEST, proof, directory, 'fixture-run'))
            for field, value in (('effectiveGowork', 'auto'), ('dependencyMode', 'AUTO'),
                                 ('settingsRestored', False), ('graphRestored', False), ('fixtureRemoved', False)):
                self.assertFalse(h13.valid_evidence(h13.MANIFEST, dict(proof, **{field:value})), field)
            changed = dict(proof, rootManifestsAfter=dict(proof['rootManifestsAfter']))
            changed['rootManifestsAfter']['go.work'] = 'c'*64
            self.assertFalse(h13.valid_evidence(h13.MANIFEST, changed))
            incomplete = dict(proof, rootManifestsBefore={'go.mod':'a'*64}, rootManifestsAfter={'go.mod':'a'*64})
            self.assertFalse(h13.valid_evidence(h13.MANIFEST, incomplete))

    def test_h13_trace_binding_and_missing_events(self):
        self.fill_ide('all')
        directory=self.root/'execution-traces'
        for case in (h13.TRANSPORT,h13.CONTEXT,h13.MANIFEST):
            proof=h13.fixture(case)
            self.assertTrue(h13.valid_traces(case,proof,directory,'fixture-run'),case)
            suffix=next(iter(h13.trace_fixtures(case,proof,'fixture-run')))
            path=directory/f'{case}-{suffix}'
            original=path.read_text(); row=json.loads(original)
            row['runId']='different-run'; path.write_text(json.dumps(row))
            self.assertFalse(h13.valid_traces(case,proof,directory,'fixture-run'),case)
            path.unlink()
            self.assertFalse(h13.valid_traces(case,proof,directory,'fixture-run'),case)
            path.write_text(original)

    def test_h13_git_without_sample_requires_no_source_demand(self):
        self.fill_ide('ui')
        path=self.root/'execution-traces'/f'{pf.GIT_EMPTY}-project.json'
        data=json.loads(path.read_text())
        self.assertTrue(pf.valid_project_evidence(pf.GIT_EMPTY,data))
        for key,bad in (('clients',1),('openTabs',['main.go']),('objects',False),('head','detached')):
            broken=dict(data,git=dict(data['git'],**{key:bad}))
            self.assertFalse(pf.valid_project_evidence(pf.GIT_EMPTY,broken),key)

    def test_batch_pid_census_rejects_missing_or_wrong_process(self):
        self.fill_ide('integration')
        path = f'execution-traces/{batch.PIDS}-restarted-processes.json'
        trace = json.loads((self.root / path).read_text())
        for changed in (dict(trace,runId='other-run'), dict(trace,servePids=[]),
                        dict(trace,servePids=[dict(trace['servePids'][0],pid=999999)])):
            self.write(path,changed)
            self.assertFalse(self.evaluate('integration')['success'])
        (self.root / path).unlink()
        self.assertFalse(self.evaluate('integration')['success'])
        self.write(path,trace)
        self.assertTrue(self.evaluate('integration')['success'])

    def test_override_isolation_requires_semantic_graph_and_no_client_events(self):
        self.fill_ide('integration')
        path = f'execution-traces/{hf.OVERRIDES}-secondary-isolation.json'
        trace = json.loads((self.root / path).read_text())
        for changed in (dict(trace,graphSame=False),dict(trace,events=['removed','added']),dict(trace,runId='other-run')):
            self.write(path,changed)
            self.assertFalse(self.evaluate('integration')['success'])
        self.write(path,trace)
        self.assertTrue(self.evaluate('integration')['success'])

    def test_batch_evidence_fail_closed(self):
        for case in batch.SCREENSHOTS:
            self.assertTrue(batch.valid_evidence(case, batch.fixture(case)), case)
            proof = batch.fixture(case)
            proof.pop(next(iter(proof)))
            self.assertFalse(batch.valid_evidence(case, proof), case)
        for case, corrupt in (
                (batch.COMPILE, lambda p: p['phases'][2].update(gateAlive=True)),
                (batch.COMPILE, lambda p: p['phases'][2].update(originalSha='0'*64)),
                (batch.TRUST, lambda p: p['blocked'].update(clients=1)),
                (batch.ROOTS, lambda p: p['phases'][2].update(excluded=False)),
                (batch.HTTP, lambda p: p['phases'][1].update(sameNotice=False)),
                (batch.HTTP, lambda p: p['phases'][0].update(notice='Go resolution partial: HTTP 401 R28_HTTP_BODY_DO_NOT_PUBLISH_92')),
                (batch.TREE, lambda p: p['phases'][1].update(passed=True)),
                (batch.PIDS, lambda p: p.update(newPid=p['oldPid'])),
                (batch.DRAFT, lambda p: p.update(sameGraph=False)),
                (batch.ALIASES, lambda p: p['phases'][0].update(libraryCount=2)),
                (batch.ORDER, lambda p: p['phases'][0].update(order=['B','A']))):
            proof = batch.fixture(case)
            corrupt(proof)
            self.assertFalse(batch.valid_evidence(case, proof), case)

    def test_before_launch_order_requires_fresh_marker_and_parent_execution(self):
        self.fill_ide('integration')
        path = f'execution-traces/{batch.ORDER}-reversed-order.json'
        original = json.loads((self.root / path).read_text())
        for changed in (dict(original, runId='other-run'), dict(original, actual=['A','B']),
                        dict(original, actual=['B','disabled','A']), dict(original, taskEnabled=[True,True,True]),
                        dict(original, parentMarker=''), dict(original, exit=1)):
            self.write(path, changed)
            self.assertFalse(self.evaluate('integration')['success'])
        (self.root / path).unlink()
        self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, original)
        self.assertTrue(self.evaluate('integration')['success'])

    def test_batch_execution_trace_wrong_run_and_exit(self):
        directory = self.root / 'execution-traces'
        directory.mkdir()
        for case in (batch.COMPILE, batch.TREE):
            proof = batch.fixture(case)
            for phase in batch.trace_phases(case):
                self.write(f'execution-traces/{case}-{phase}.json', batch.execution_fixture(case, phase, proof, 'fixture-run'))
            self.assertTrue(batch.valid_execution_traces(case, proof, directory, 'fixture-run'))
            phase = batch.trace_phases(case)[-1]
            self.write(f'execution-traces/{case}-{phase}.json', dict(batch.execution_fixture(case, phase, proof, 'fixture-run'), runId='other-run'))
            self.assertFalse(batch.valid_execution_traces(case, proof, directory, 'fixture-run'))

    @staticmethod
    def focus_fixture_evidence(case):
        groups = {name: dict(targets=['Field:A', 'Button:B', 'Combo:C'], nonFocusable=[], anchor=0,
                             semanticTargetCount=4 if case == 'U22-run-keyboard' else 3,
                             browseShortcuts=[dict(button='Browse… (Shift+Enter)', fieldIndex=0, shortcut='Shift+Enter',
                                                   opened=True, cancelled=True, unchanged=True)] if case == 'U22-run-keyboard' else [],
                             forward=[0, 1, 2], backward=[0, 2, 1], visual=dict(
                                 contrast=[dict(type='GoComment', foreground=-16777216, background=-1, ratio=21.0)],
                                 alignment=[dict(labels=2, spread=0, tolerance=2)], density=[dict(rows=3, gaps=[6, 6], expectedGap=6)], skippedContrast=0, violations=[]))
                  for name in ff.GROUPS[case]}
        if case == 'U20-project-keyboard':
            groups['navigation'] = [0, 8, 0]
        return dict(groups=groups)

    def test_r28_e_focus_contract_rejects_skipped_target_reverse_and_missing_page(self):
        case = 'U20-project-keyboard'
        self.fill_ide('ui')
        path = self.root / f'execution-traces/{case}-keyboard.json'
        original = json.loads(path.read_text())
        for mutate in (lambda d: d['groups']['Project'].update(forward=[0, 1]),
                       lambda d: d['groups']['Project'].update(backward=[0, 1, 2]),
                       lambda d: d['groups'].pop('Environment'),
                       lambda d: d['groups'].update(navigation=[0, 0, 0])):
            data = json.loads(json.dumps(original)); mutate(data); path.write_text(json.dumps(data))
            self.assertFalse(self.evaluate('ui')['success'])
        path.write_text(json.dumps(original)); self.assertTrue(self.evaluate('ui')['success'])

    def test_r28_e_visual_contract_recalculates_contrast_and_alignment(self):
        case = 'U21-global-keyboard'
        self.fill_ide('ui')
        path = self.root / f'execution-traces/{case}-keyboard.json'
        original = json.loads(path.read_text())
        for mutate in (lambda v: v['contrast'][0].update(foreground=-1),
                       lambda v: v['contrast'][0].update(ratio=100),
                       lambda v: v['alignment'][0].update(spread=10),
                       lambda v: v['density'][0].update(gaps=[6, 30]),
                       lambda v: v.update(contrast=[])):
            data = json.loads(json.dumps(original)); mutate(data['groups']['Editor']['visual']); path.write_text(json.dumps(data))
            self.assertFalse(self.evaluate('ui')['success'])
        path.write_text(json.dumps(original)); self.assertTrue(self.evaluate('ui')['success'])

    def test_r28_e_os_arch_and_native_prerequisite_gate(self):
        self.fill_ide('ui')
        runner = json.loads((self.root / 'runner.json').read_text())
        env = json.loads((self.root / 'ide-environment.json').read_text())
        self.write('runner.json', dict(runner, platform='Windows'))
        self.assertFalse(self.evaluate('ui')['success'])
        self.write('ide-environment.json', dict(env, os='Windows 11', arch='aarch64'))
        self.assertFalse(self.evaluate('ui')['success'])
        self.write('ide-environment.json', dict(env, os='Windows 11'))
        self.assertFalse(self.evaluate('ui')['success'])
        self.write('native-sdk.json', dict(platform='Windows', arch='AMD64', archiveSha256='a'*64))
        (self.root / 'desktop-prerequisite.png').write_bytes(b'test-only')
        (self.root / 'desktop-prerequisite.log').write_text('Native desktop prerequisite PASS')
        self.assertTrue(self.evaluate('ui')['success'])

    def test_r28_g_browse_delegates_require_real_shortcut_evidence(self):
        case = 'U22-run-keyboard'
        self.fill_ide('ui')
        path = self.root / f'execution-traces/{case}-keyboard.json'
        original = json.loads(path.read_text())
        for mutate in (lambda row: row.update(browseShortcuts=[]),
                       lambda row: row['browseShortcuts'][0].update(opened=False),
                       lambda row: row['browseShortcuts'][0].update(unchanged=False),
                       lambda row: row['browseShortcuts'][0].update(fieldIndex=99)):
            data = json.loads(json.dumps(original)); mutate(data['groups']['BUILD']); path.write_text(json.dumps(data))
            self.assertFalse(self.evaluate('ui')['success'])
        path.write_text(json.dumps(original)); self.assertTrue(self.evaluate('ui')['success'])

    def test_r28_e_requires_keyboard_screenshots(self):
        self.fill_ide('ui')
        (self.root / 'screenshots/U22-run-keyboard-BUILD-backward.png').unlink()
        self.assertFalse(self.evaluate('ui')['success'])

    def test_r28_e_requires_browse_screenshot(self):
        self.fill_ide('ui')
        (self.root / 'screenshots/U22-run-keyboard-BUILD-browse-0.png').unlink()
        self.assertFalse(self.evaluate('ui')['success'])

    @staticmethod
    def run_fixture_evidence(case):
        import uuid
        homes = ['/ci/go/1.27.5', '/ci/go/1.26.0']
        launchers = [home + '/bin/go' for home in homes]
        if case == rf.SDK:
            return dict(homes=homes, launchers=launchers, versions=rf.VERSIONS,
                        phases=[dict(phase=phase, selection=launchers[index], nativeHome=homes[index],
                                     nativeVersion=rf.VERSIONS[index], effectiveHome=homes[index],
                                     effectiveVersion=rf.VERSIONS[index], clients=1, modules=1)
                                for phase, index in (('primary', 0), ('secondary', 1), ('restored-primary', 0))],
                        recovery=[dict(phase=phase, automatic=auto, restoring=restore, failure=failure,
                                       calls=['write', 'libraries'] if native else ['write'], nativeAfterFailure=native,
                                       waiting=False, pending=False, lateCalls=0, waitingForNext=not restore,
                                       warningExpired=True, recoveredHome=homes[0], clients=1)
                                  for phase, auto, restore, failure, native in (
                                      ('write', True, False, 'WRITE', 0), ('libraries', True, False, 'LIBRARIES', 1),
                                      ('manual', False, False, 'LIBRARIES', 1), ('retrust', True, True, 'WRITE', 0))],
                        guards=dict.fromkeys(rf.GUARDS, True), removedFilesPreserved=True, registryRestored=True)
        sdk, delve = launchers[0], '/tmp/acceptance/r28-missing-dlv'
        local_id, revision = str(uuid.uuid4()), str(uuid.uuid4())
        if case in rf.KINDS:
            kind = rf.KINDS[case]
            before = rf.run_state(kind, sdk, delve, local_id, revision)
            after = rf.run_state(kind, sdk, delve, local_id, str(uuid.uuid4()), cleared=True)
            observations = {name: dict(before=value, restored=value, hidden=True, hiddenAgain=True)
                            for name, value in rf.draft_values(kind, before).items()}
            observations.update(reopenedHidden=dict.fromkeys(rf.options(kind), True),
                                afterApplyShown=rf.draft_values(kind, after), requiredVisible=True)
            return dict(kind=kind, options=rf.options(kind), observations=observations,
                        before=before, after=after, afterCancel=after, fixtureRemoved=True)
        if case == rf.BINDINGS:
            original = rf.run_state('BUILD', sdk, delve, local_id, revision)
            copied = rf.run_state('BUILD', sdk, delve, str(uuid.uuid4()), str(uuid.uuid4()), share=True)
            def xml(state):
                item = ET.Element('configuration', goLocalId=state['id'], goLocalRevision=state['revision'],
                                  goLocalRequired='true', goShareIntent=str(state['share']).lower())
                if state['share']:
                    item.attrib.update(goTarget=state['target'], goDirectory='', goFlags=state['flags'], goArguments='',
                                       goRuntimeDirectory=state['runtimeDirectory'], goOutput=state['output'], goPattern='', goFuzzTime='')
                return ET.tostring(item, encoding='unicode')
            return dict(original=original, copy=copied, restored=copied, stale=dict(bindingIssue=True, compile=[], runtime=[], sdk='', delve=''),
                        privateXml=xml(original), sharedXml=xml(copied), copyDeleted=True, copyStorageRemoved=True,
                        originalAfterDelete=original, managerRestored=True,
                        editorSwitch=dict(copies=1, sharing=True, bindingPresent=True, checkbox=True,
                                          sourceDetached=True, copyAttached=True, differentEditor=True, originalUnchanged=True))
        raise ValueError(f'Unknown D fixture {case}')

    def evaluate(self, suite):
        records, errors = report.read_native(self.root) if suite == 'native' else report.read_ide(self.root, suite)
        summary = report.write_report(self.root, suite, records, errors, 'fixture')
        self.assertTrue((self.root / 'junit.xml').exists())
        self.assertTrue((self.root / 'report.html').exists())
        return summary

    def test_r28_h_proxy_vendor_requires_source_execution_and_offline_miss(self):
        self.fill_ide('integration')
        self.assertTrue(self.evaluate('integration')['success'])
        case = hf.PROXY
        path = f'execution-traces/{case}-r28-h.json'
        for mutate in (
                lambda d: d['phases'][0].update(archivePresent=False),
                lambda d: d['phases'][2].update(source='CACHE'),
                lambda d: d['phases'][7].update(vendorPresent=True),
                lambda d: d['offlineMiss'].update(consumerStatus='RESOLVED'),
                lambda d: d['offlineMiss'].update(cause='UNKNOWN'),
                lambda d: d['offlineMiss'].update(exitCodes=[True]),
                lambda d: d['coldCache'].update(archivePresent=True),
                lambda d: d['executions'][2].update(marker='R28_PROXY_CACHE'),
                lambda d: d.update(projectRestored=False)):
            proof = dict(hf.proxy_fixture(), runId='fixture-run')
            mutate(proof); self.write(path, proof)
            self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, dict(hf.proxy_fixture(), runId='fixture-run'))
        path = f'execution-traces/{case}-auto-restored.json'
        trace = json.loads((self.root / path).read_text(encoding='utf-8'))
        self.write(path, dict(trace, consolePrefix='R28_PROXY_CACHE'))
        self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, trace)
        (self.root / f'execution-traces/{case}-readonly-miss.json').unlink()
        self.assertFalse(self.evaluate('integration')['success'])

    def test_r28_h_vendor_inconsistency_requires_failure_no_mutation_and_recreation(self):
        self.fill_ide('integration')
        self.assertTrue(self.evaluate('integration')['success'])
        case = hf.PROXY
        path = f'execution-traces/{case}-r28-h.json'
        for mutate in (
                lambda d: d['vendorFailure'].update(subtype='VENDOR_METADATA'),
                lambda d: d['vendorFailure'].update(consumerStatus='RESOLVED'),
                lambda d: d['vendorFailure'].update(cachePresent=False),
                lambda d: d['vendorFailure'].update(runExit=0),
                lambda d: d['vendorFailure'].update(runtimeMarker=True),
                lambda d: d['vendorFailure'].update(filesUnchanged=False),
                lambda d: d['phases'][-2].update(vendorPresent=True),
                lambda d: d['executions'].pop()):
            proof = dict(hf.proxy_fixture(), runId='fixture-run')
            mutate(proof); self.write(path, proof)
            self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, dict(hf.proxy_fixture(), runId='fixture-run'))
        path = f'execution-traces/{case}-inconsistent-vendor.json'
        trace = json.loads((self.root / path).read_text(encoding='utf-8'))
        for mutation in (dict(exitCode=0), dict(consolePrefix='go: unrelated failure'), dict(consolePrefix='go: inconsistent vendoring R28_PROXY_CACHE'), dict(executionMarkerPresent=True)):
            self.write(path, dict(trace, **mutation))
            self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, trace)
        (self.root / f'execution-traces/{case}-inconsistent-vendor-observed.json').unlink()
        self.assertFalse(self.evaluate('integration')['success'])

    def test_r28_h_mvs_requires_selected_and_replacement_versions_and_real_runs(self):
        self.fill_ide('integration')
        self.assertTrue(self.evaluate('integration')['success'])
        case = hf.MVS
        path = f'execution-traces/{case}-r28-h.json'
        for mutate in (
                lambda d: d['phases'][0]['bindings'][0].update(selected='v1.1.0'),
                lambda d: d['phases'][2]['bindings'][1].update(selected='v1.2.0'),
                lambda d: d['phases'][2]['bindings'][0].update(replacement=''),
                lambda d: d['phases'][2]['bindings'][0].update(physicalVersion='v1.1.0'),
                lambda d: d['phases'][1].update(contexts=3),
                lambda d: d['executions'][4].update(marker='R28_MVS_1'),
                lambda d: d.update(projectRestored=False)):
            proof = dict(hf.mvs_fixture(), runId='fixture-run')
            mutate(proof); self.write(path, proof)
            self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, dict(hf.mvs_fixture(), runId='fixture-run'))
        path = f'execution-traces/{case}-replacement-a.json'
        trace = json.loads((self.root / path).read_text(encoding='utf-8'))
        self.write(path, dict(trace, consolePrefix='R28_MVS_2 R28_MVS_1'))
        self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, trace)
        (self.root / f'execution-traces/{case}-workspace-observed.json').unlink()
        self.assertFalse(self.evaluate('integration')['success'])

    def test_i39_maintenance_and_stop(self):
        self.fill_ide('integration')
        directory = self.root / 'execution-traces'
        case = hf.MVS
        path = f'execution-traces/{case}-module-actions.json'
        self.assertTrue(hf.valid_maintenance(directory, 'fixture-run'))
        for mutate in (
                lambda d: d.update(runId='other'), lambda d: d.update(selectedVersion='v1.1.0'),
                lambda d: d.update(mvs='v1.0.0'), lambda d: d['requirements'].reverse(),
                lambda d: d['actions'][0].update(confirmed=False),
                lambda d: d['actions'][1].update(exit=False),
                lambda d: d['actions'][2].update(roots=['other']),
                lambda d: d['actions'][-1].update(manifest='other/go.work'),
                lambda d: d['actions'].pop(), lambda d: d['stopped'].update(disconnected=False),
                lambda d: d['stopped'].update(after=1), lambda d: d['stopped'].update(exit=0),
                lambda d: d['stopped'].update(projection='STALE')):
            data = hf.maintenance_fixture('fixture-run')
            mutate(data)
            self.write(path, data)
            self.assertFalse(hf.valid_maintenance(directory, 'fixture-run'))
        self.write(path, hf.maintenance_fixture('fixture-run'))
        (directory / f'{case}-stop-download.json').unlink()
        self.assertFalse(self.evaluate('integration')['success'])

    def test_i39_requires_zoom_and_search_captures_for_both_manifests(self):
        self.fill_ide('integration')
        for action in ('GoModGraph', 'GoWorkGraph'):
            for stage in ('zoom-out', 'before-search', 'search'):
                shot = self.root / 'screenshots' / f'{hf.MVS}-{action}-{stage}.png'
                original = shot.read_bytes()
                shot.unlink()
                self.assertFalse(self.evaluate('integration')['success'], shot.name)
                shot.write_bytes(original)
        self.assertTrue(self.evaluate('integration')['success'])

    def test_r28_h_workspace_vendor_requires_separate_physical_sources_and_retained_members(self):
        self.fill_ide('integration')
        self.assertTrue(self.evaluate('integration')['success'])
        case = hf.MVS
        path = f'execution-traces/{case}-r28-h.json'
        for mutate in (
                lambda d: d['phases'][5]['bindings'][1].update(source='CACHE'),
                lambda d: d['phases'][6].update(memberVendorsPreserved=False),
                lambda d: d['phases'][7].update(completeBuildList=True),
                lambda d: d['phases'][7].update(contexts=3),
                lambda d: d['phases'][8].update(workspaceVendorPresent=True),
                lambda d: d['phases'][9]['bindings'][0].update(rootMatches=False),
                lambda d: d['phases'][10].update(vendorScope='WORKSPACE'),
                lambda d: d['executions'][14].update(marker='R28_MEMBER_A')):
            proof = dict(hf.mvs_fixture(), runId='fixture-run')
            mutate(proof); self.write(path, proof)
            self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, dict(hf.mvs_fixture(), runId='fixture-run'))
        path = f'execution-traces/{case}-workspace-vendor-a.json'
        trace = json.loads((self.root / path).read_text(encoding='utf-8'))
        self.write(path, dict(trace, consolePrefix='R28_WORK_VENDOR R28_MEMBER_A'))
        self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, trace)
        (self.root / f'execution-traces/{case}-workspace-vendor-restored-observed.json').unlink()
        self.assertFalse(self.evaluate('integration')['success'])

    def test_r28_h_mvs_navigation_requires_actual_physical_source_and_caret(self):
        self.fill_ide('integration')
        self.assertTrue(self.evaluate('integration')['success'])
        case = hf.MVS
        path = f'execution-traces/{case}-r28-h.json'
        for mutate in (
                lambda d: d['navigations'][0].update(target=d['navigations'][-1]['target']),
                lambda d: d['navigations'][-1].update(target=d['navigations'][0]['target']),
                lambda d: d['navigations'][2].update(caret=0),
                lambda d: d['navigations'][4].update(action='OpenFileDescriptor'),
                lambda d: d['navigations'][5].update(marker='R28_MEMBER_B'),
                lambda d: d['navigations'].pop()):
            proof = dict(hf.mvs_fixture(), runId='fixture-run')
            mutate(proof); self.write(path, proof)
            self.assertFalse(self.evaluate('integration')['success'])
        self.write(path, dict(hf.mvs_fixture(), runId='fixture-run'))
        trace = self.root / f'execution-traces/{case}-independent-vendor-a-navigation.json'
        original = json.loads(trace.read_text(encoding='utf-8'))
        self.write(str(trace.relative_to(self.root)), dict(original, runId='other-run'))
        self.assertFalse(self.evaluate('integration')['success'])
        trace.unlink()
        self.assertFalse(self.evaluate('integration')['success'])

    def test_workspace_projection_measurements(self):
        proof = hf.fixture(hf.WORK)
        proof['measurements'][-1].update(afterEdtNs=200, afterWriteNs=150)
        self.assertTrue(hf.valid_evidence(hf.WORK, proof, 'Linux'))  # Timing is evidence, not a speed gate.
        for changes in (dict(comparisons=1), dict(moduleReads=2001000), dict(equal=False),
                        dict(bindings=1999), dict(beforeEdtNs=True), dict(workerNs=0), dict(afterWriteNs=31)):
            with self.subTest(changes=changes):
                proof = hf.fixture(hf.WORK)
                proof['measurements'][-1].update(changes)
                self.assertFalse(hf.valid_evidence(hf.WORK, proof, 'Linux'))
        proof = hf.fixture(hf.WORK)
        proof['measurements'].pop()
        self.assertFalse(hf.valid_evidence(hf.WORK, proof, 'Linux'))

    def test_external_workspace_inputs(self):
        proof = hf.fixture(hf.WORK)
        proof['inputs'][3].update(before=28, after=34)
        self.assertTrue(hf.valid_evidence(hf.WORK, proof, 'Linux'))
        for index, changes in ((0, dict(after=1)), (1, dict(current=True)), (3, dict(after=30)),
                               (4, dict(events=[])), (5, dict(before=True)), (6, dict(sameStamp=False)),
                               (6, dict(pending=True)), (8, dict(events=['after/VFileContentChangeEvent/go.work'])),
                               (9, dict(packages=['example.invalid/b32-a=a']))):
            with self.subTest(index=index, changes=changes):
                proof = hf.fixture(hf.WORK)
                proof['inputs'][index].update(changes)
                self.assertFalse(hf.valid_evidence(hf.WORK, proof, 'Linux'))
        self.fill_ide('integration')
        directory = self.root / 'execution-traces'
        for suffix in ('activation-observed', 'probe', 'projection'):
            trace = directory / f'{hf.WORK}-{suffix}.json'
            original = trace.read_bytes()
            trace.write_text('{"runId":"other-run"}', encoding='utf-8')
            self.assertFalse(self.evaluate('integration')['success'])
            trace.write_bytes(original)

    def test_r28_h_integration_contract_rejects_missing_or_wrong_phase(self):
        self.fill_ide('integration')
        self.assertTrue(self.evaluate('integration')['success'])
        for case, mutation in (
                (hf.ROOT, lambda d: d['phases'][1].update(rootOwned=True)),
                (hf.ROOT, lambda d: d['builds'][1].update(exit=False)),
                (hf.MODULES, lambda d: d['phases'][1]['contexts'].update({'r28-independent-b': 'RESOLVED'})),
                (hf.MODULES, lambda d: d['phases'][1].update(toolchainFailure=False)),
                (hf.BUILD, lambda d: d['phases'][3].update(magic='7f454c46')),
                (hf.BUILD, lambda d: d['phases'][4].update(exit=0)),
                (hf.TEST, lambda d: d['phases'][0].update(nestedFinished=False)),
                (hf.TEST, lambda d: d['phases'][0].update(size=True)),
                (hf.TEST, lambda d: d['phases'].pop()),
                (hf.WORK, lambda d: d['phases'][4].update(workspace=True)),
                (hf.WORK, lambda d: d['phases'][4].update(lookupTracked=False)),
                (hf.WORK, lambda d: d['phases'][0].update(lookupTracked=True)),
                (hf.WORK, lambda d: d['phases'][1].update(members=['project'])),
                (hf.WORK, lambda d: d.update(runId='other-run'))):
            with self.subTest(case=case):
                path = f'execution-traces/{case}-r28-h.json'
                data = dict(hf.fixture(case), runId='fixture-run')
                mutation(data); self.write(path, data)
                self.assertFalse(self.evaluate('integration')['success'])
                self.write(path, dict(hf.fixture(case), runId='fixture-run'))
        proof = dict(hf.fixture(hf.MODULES), runId='fixture-run')
        proof['phases'][1]['contexts']['r28-independent-b'] = 'FAILED'
        self.write(f'execution-traces/{hf.MODULES}-r28-h.json', proof)
        self.assertTrue(self.evaluate('integration')['success'])

    def test_h4_native_execution_contracts_reject_wrong_scope_override_stop_and_trace(self):
        self.fill_ide('integration')
        self.assertTrue(self.evaluate('integration')['success'])
        for case, mutate in (
                (hf.RECURSIVE, lambda d: d['phases'][0].update(childMarker='R28_ADJACENT_73')),
                (hf.RECURSIVE, lambda d: d['phases'][2].update(childFinished=False)),
                (hf.OVERRIDES, lambda d: d['phases'][0].update(version='go1.27.5')),
                (hf.OVERRIDES, lambda d: d['phases'][0].update(policy='local')),
                (hf.OVERRIDES, lambda d: d['phases'][0]['args'].__setitem__(1, 'say hi')),
                (hf.OVERRIDES, lambda d: d['phases'][0].update(parent='parent-runtime')),
                (hf.OVERRIDES, lambda d: d['phases'][1].update(childMarker=True)),
                (hf.OVERRIDES, lambda d: d['rejected'].pop('test-files')),
                (hf.STOP, lambda d: d.update(pid=True)),
                (hf.STOP, lambda d: d.update(exit=0)),
                (hf.STOP, lambda d: d.update(aliveAfterStop=True)),
                (hf.STOP, lambda d: d.update(stagingAfterStop=True)),
                (hf.BEFORE_FAILURE, lambda d: d.update(blocked=0)),
                (hf.BEFORE_FAILURE, lambda d: d.update(started=1)),
                (hf.BEFORE_FAILURE, lambda d: d.update(toolExit=0)),
                (hf.BEFORE_FAILURE, lambda d: d.update(toolMarker='')),
                (hf.BEFORE_FAILURE, lambda d: d.update(parentMarker=True))):
            with self.subTest(case=case, mutate=mutate):
                path = f'execution-traces/{case}-r28-h.json'
                proof = dict(hf.fixture(case), runId='fixture-run')
                mutate(proof); self.write(path, proof)
                self.assertFalse(self.evaluate('integration')['success'])
                self.write(path, dict(hf.fixture(case), runId='fixture-run'))
        for case, phase in ((hf.RECURSIVE, 'child-package'), (hf.OVERRIDES, 'secondary'), (hf.STOP, 'stop')):
            path = f'execution-traces/{case}-{phase}.json'
            trace = hf.execution_fixture(case, phase, hf.fixture(case))
            for mutation in (dict(runId='foreign-run'), dict(consolePrefix=''), dict(exitCode=True), dict(handler='fake')):
                self.write(path, dict(trace, **mutation))
                self.assertFalse(self.evaluate('integration')['success'])
            (self.root / path).unlink()
            self.assertFalse(self.evaluate('integration')['success'])
            self.write(path, trace)
        self.assertTrue(self.evaluate('integration')['success'])

    def test_r28_h_empty_creation_contract(self):
        self.fill_ide('ui')
        for case in ('U14-wizard-create-empty', 'U26-wizard-module-no-sample', 'U27-wizard-empty-workspace'):
            path = f'execution-traces/{case}-project.json'
            proof = json.loads((self.root / path).read_text())
            for mutation in (lambda d: d['files'].update({'unexpected.go': 'package main'}),
                             lambda d: d['resolution'].update(diagnostics=1),
                             lambda d: d.pop('resolution')):
                modified = json.loads(json.dumps(proof)); mutation(modified); self.write(path, modified)
                self.assertFalse(self.evaluate('ui')['success'])
            self.write(path, proof)
        self.assertTrue(self.evaluate('ui')['success'])

    def test_b9_matrix_matches_original_links_and_current_registry(self):
        # Check references only. Product verdicts still require the real reports.
        text = (rc.SOURCE.parent / 'B9_MATRIX.md').read_text(encoding='utf-8')
        gui = report.expected_cases('all')
        native = report.expected_cases('native')
        aliases = {name: f'N{idx:02}' for idx, name in enumerate(native, 1)}
        for name, short in aliases.items():
            self.assertIn(f'{short} `{name}`', text)
        known = {case[:3] for case in gui}
        self.assertEqual(len(known), len(gui))
        known.update(aliases.values())
        original = rc.load_plan(gui)['cases']
        later = [f'F{i:02}' for i in range(1, 18)]
        later += [f'{group}{i}' for group in 'DC' for i in range(1, 6)]
        later += ['R30'] + [f'{group}{i}' for group in 'PTOGL' for i in range(1, 4)]
        table = text.split('## Сверка 135 позиций\n', 1)[1].split('\n## ', 1)[0]
        rows = [[c.strip() for c in line.strip('|').split('|')]
                for line in table.splitlines() if line.startswith('|')][2:]
        self.assertEqual([r['id'] for r in original] + later, [row[0] for row in rows])
        product = rc.SOURCE.parents[1] / 'plugins/go/src/productChecks/kotlin'
        checks = {p.stem[2:-6] for p in product.rglob('Go*Checks.kt')}
        checks.update({'Build', 'Desktop', 'Replay', '—'})
        seen = set()
        for cells in rows:
            self.assertEqual(9, len(cells), cells)
            self.assertTrue(all(cells), cells[0])
            self.assertFalse(set(cells[4].split(', ')) - checks, cells[0])
            links = set(cells[3].split()) - {'→', '—'}
            self.assertFalse(links - known, cells[0])
            seen.update(links)
        self.assertEqual(known, seen)
        missing = set()
        for source, cells in zip(original, rows):
            self.assertEqual(source['mode'], cells[1])
            direct = [case[:3] for case in source['ideCases']]
            direct.extend(aliases[s] for s in source['otherChecks'] if s in aliases)
            self.assertEqual(' '.join(direct) or '—', cells[3].partition(' → ')[0], source['id'])
            if not direct:
                missing.add(source['id'])
        self.assertEqual({'P16-13', 'D25-03', 'D26-03', 'CP01-T', 'CP02-T', 'CP03-T',
                          'CP07-T', 'I21-01', 'I21-02', 'I21-03'}, missing)

    def test_r28_original_plan_is_exact_and_partial_pass_never_upgrades_original(self):
        self.fill_ide('all')
        outcome = self.evaluate('all')
        self.assertTrue(outcome['success'])
        trace = outcome['r28']
        self.assertEqual(92, trace['total'])
        self.assertEqual(0, trace['originalPass'])
        self.assertFalse(trace['releaseAccepted'])
        self.assertEqual({'COMPLETE_DESIGN': 3, 'PARTIAL': 89, 'NOT_COVERED': 0}, trace['counts'])
        rows = {r['id']: r for r in trace['cases']}
        self.assertEqual('PASS', rows['L19-04']['linkedIDEResults']['I21-unchanged-refresh'])
        self.assertEqual('NOT_RUN', rows['L19-04']['originalAcceptance'])
        self.assertEqual('NOT_RUN', rows['D26-03']['linkedOtherResults']['GoVisualChecks'])
        self.assertEqual('NOT_RUN', rows['C18-10b']['originalAcceptance'])
        self.assertEqual('NOT_RUN', rows['I21-04']['originalAcceptance'])
        self.assertEqual('NOT_RUN', rows['P15-08']['linkedOtherResults']['testMixedProjectGuardLeavesNativeModuleModel'])
        self.assertEqual('V', rows['I21-04']['mode'])

    def test_r28_plan_rejects_missing_changed_duplicate_and_unknown_cases(self):
        original = json.loads(rc.PLAN.read_text(encoding='utf-8'))
        for mutate in (lambda d: d['cases'].pop(),
                       lambda d: d['cases'][0].update(id='G02'),
                       lambda d: d['cases'][0].update(mode='I'),
                       lambda d: d['cases'][0].update(expected='fake requirement'),
                       lambda d: d['cases'][0].update(ideCases=['I99-fake'])):
            data = json.loads(json.dumps(original)); mutate(data)
            self.write('bad-plan.json', data)
            with self.assertRaises(ValueError):
                rc.load_plan(report.expected_cases('all'), plan=self.root / 'bad-plan.json')

    def test_r28_f2_hammer_and_compiler_preservation_contract(self):
        self.fill_ide('all')
        for case, variants in (
                ('I25-toolbar-build', [('toolbarActions', ['OpenIDETools.GoBuild', 'CompileDirty']), ('processes', True),
                                       ('exitCodes', [False]), ('buildOnly', False), ('runMarkerPresent', True), ('originalUnchanged', False)]),
                ('I26-failed-build-old-artifact', [('afterSha256', 'b'*64), ('beforeSha256', 'not-a-digest'),
                                                  ('exit', 0), ('compilerError', 'preflight error'), ('runMarkerPresent', True)])):
            path = f'execution-traces/{case}-r28-f2.json'
            for key, wrong in variants:
                proof = f2.fixture(case); proof[key] = wrong
                self.write(path, dict(proof, runId='fixture-run'))
                self.assertFalse(self.evaluate('all')['success'], (case, key))
            self.write(path, dict(f2.fixture(case), runId='fixture-run'))
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_f2_external_editor_and_notifications_require_real_transition(self):
        self.fill_ide('all')
        for case, variants in (
                ('I27-external-editor-workspace-change', [('newClient', False), ('outsideProject', False), ('openFiles', ['source.go', 'main.go']),
                                                          ('membersAfter', 2), ('caret', 0), ('restart', None), ('restart', dict(f2.restart_fixture(f2.DECLARATION, widget=True), added=2)),
                                                          ('restart', f2.restart_fixture(f2.DECLARATION)),
                                                          ('restart', dict(f2.restart_fixture(f2.DECLARATION, widget=True), outsideContent=False))]),
                ('U23-resolution-notifications', [('distinctManualWarning', False), ('recoveryExpired', False),
                    ('warningReason', f2.NOTIFICATION_REASON.replace('beta1', '')),
                    ('detailReason', f2.NOTIFICATION_REASON.replace('1.27.5', '1.27')),
                    ('detailReason', None),
                    ('actions', [dict(f2.NOTIFICATION_ACTIONS[0]), dict(f2.NOTIFICATION_ACTIONS[1], page='Environment')]),
                    ('actions', [dict(f2.NOTIFICATION_ACTIONS[0], sameSnapshot=False), f2.NOTIFICATION_ACTIONS[1]])])):
            path = f'execution-traces/{case}-r28-f2.json'
            for key, wrong in variants:
                proof = f2.fixture(case); proof[key] = wrong
                self.write(path, dict(proof, runId='fixture-run'))
                self.assertFalse(self.evaluate('all')['success'], (case, key))
            self.write(path, dict(f2.fixture(case), runId='fixture-run'))
        self.assertTrue(self.evaluate('all')['success'])

    def test_populated_project_requires_each_native_preview_click(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces/U08-populated-project-add-preview-click.json'
        original = json.loads(path.read_text())
        self.assertTrue(self.evaluate('ui')['success'])
        for update in (dict(pressed=0), dict(released=2), dict(actions=0), dict(actions=True),
                       dict(phase='remove'), dict(button='Cancel'), dict(runId='another-run'),
                       dict(aimed=False), dict(point=[]), dict(observation='COMPONENT_LISTENER'),
                       dict(events=['press', 'action', 'release']), dict(events=['press', 'action'])):
            path.write_text(json.dumps(dict(original, **update)))
            self.assertFalse(self.evaluate('ui')['success'], update)
        path.unlink()
        self.assertFalse(self.evaluate('ui')['success'])
        path.write_text(json.dumps(original))
        extra = path.with_name('U08-populated-project-extra-preview-click.json')
        extra.write_text(json.dumps(original))
        self.assertFalse(self.evaluate('ui')['success'])
        extra.unlink()
        self.assertTrue(self.evaluate('ui')['success'])

    def test_r28_external_sdk_and_editor_contract(self):
        self.fill_ide('all')
        case = 'I27-external-editor-workspace-change'
        path = f'execution-traces/{case}-r28-f2.json'
        for mutate in (
                lambda d: d.pop('sdkChanges'),
                lambda d: d['sdkChanges'].reverse(),
                lambda d: d['sdkChanges'][0].update(version='go1.27.5'),
                lambda d: d['sdkChanges'][0].update(root=d['primaryRoot']),
                lambda d: d['sdkChanges'][1].update(root='/opt/not-primary'),
                lambda d: d['sdkChanges'][0].update(events=['removed', 'added', 'removed', 'added']),
                lambda d: d['sdkChanges'][1].update(openFiles=['source.go', 'main.go']),
                lambda d: d['sdkChanges'][0].update(differentClient=False),
                lambda d: d['sdkChanges'][0].update(caret=0),
                lambda d: d['sdkChanges'][0].update(current=False),
                lambda d: d['sdkChanges'][1].update(reconciled=False),
                lambda d: d['hover'].update(usageLensesBeforeHover=['0 usages', '0 usages']),
                lambda d: d['hover'].update(signature='func other() int'),
                lambda d: d['hover'].update(remainingDefinitions=1),
                lambda d: d['completion'].update(items=['R28Alpha']),
                lambda d: d['completion'].update(after=f2.EXTERNAL_COMPLETION_BEFORE),
                lambda d: d['finalState'].update(outsideContent=False)):
            data = f2.fixture(case)
            mutate(data)
            self.write(path, dict(data, runId='fixture-run'))
            self.assertFalse(self.evaluate('all')['success'])
        self.write(path, dict(f2.fixture(case), runId='fixture-run'))
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_f2_icons_and_unsupported_capabilities(self):
        self.fill_ide('ui')
        case = 'U24-native-icon-sheet'; path = f'execution-traces/{case}-r28-f2.json'
        for mutate in (lambda d: d['icons'].pop(), lambda d: d['icons'][0].update(ink=0),
                       lambda d: d['icons'][0].update(ink=257), lambda d: d['fileIcons'].update({'go.work': 'goModule'}),
                       lambda d: d.update(visualApproval=True)):
            proof = f2.fixture(case); mutate(proof); self.write(path, dict(proof, runId='fixture-run'))
            self.assertFalse(self.evaluate('ui')['success'])
        self.write(path, dict(f2.fixture(case), runId='fixture-run'))
        case = 'U25-run-capability-boundary'; path = f'execution-traces/{case}-r28-f2.json'
        for key, wrong in [('targets', ['PACKAGE', 'DIRECTORY']), ('targets', ['PACKAGE', 'DIRECTORY', 'FILES', 'BINARY']),
                           ('fileCoverage', False), ('fileDebug', False), ('rejectsMixedFiles', False), ('unsupportedControls', ['PTY']),
                           ('delveVisible', False), ('debugRunner', False), ('rejectsFuzzPattern', False), ('debugCorpus', False), ('rejectsDirectory', False), ('originalUnchanged', False)]:
            proof = f2.fixture(case); proof[key] = wrong; self.write(path, dict(proof, runId='fixture-run'))
            self.assertFalse(self.evaluate('ui')['success'])
        self.write(path, dict(f2.fixture(case), runId='fixture-run'))
        self.assertTrue(self.evaluate('ui')['success'])

    def test_r28_f2_missing_screenshot_and_wrong_run_identity(self):
        self.fill_ide('all')
        path = self.root / 'screenshots/U24-native-icon-sheet-icons.png'
        path.unlink()
        self.assertFalse(self.evaluate('all')['success'])
        path.write_bytes(b'test-only')
        case = 'U23-resolution-notifications'
        self.write(f'execution-traces/{case}-r28-f2.json', dict(f2.fixture(case), runId='other-run'))
        self.assertFalse(self.evaluate('all')['success'])

    def test_r28_f_rejects_root_event_client_change_missing_transition(self):
        self.fill_ide('all')
        path = 'execution-traces/I21-unchanged-refresh-r28-f.json'
        for key, wrong in [('rootEvents', 1), ('sameClient', False), ('nativeEvents', ['removed', 'added']), ('transitions', ['RESOLVED'])]:
            phases = rff.refresh_fixture(); phases[1][key] = wrong
            self.write(path, dict(runId='fixture-run', phases=phases))
            self.assertFalse(self.evaluate('all')['success'])

    def test_r28_h_lifecycle_requires_native_events_and_navigation(self):
        self.fill_ide('all')
        case = hf.LIFECYCLE
        path = f'execution-traces/{case}-r28-h.json'
        startup = f'execution-traces/{case}-startup-file.json'
        phase = ['Running:initialized=true']
        self.write(path, dict(hf.fixture(case), runId='fixture-run', phaseBeforeCreation=phase))
        self.assertFalse(self.evaluate('all')['success'])
        self.write(startup, dict(runId='fixture-run', phaseBeforeCreation=phase, file=r'C:\tmp\project\r29_restart_test.go'))
        self.assertTrue(self.evaluate('all')['success'])
        self.write(startup, dict(runId='fixture-run', phaseBeforeCreation=[], file='/tmp/project/r29_restart_test.go'))
        for mutate in (lambda d: d.pop('startupMarker'),
                       lambda d: d.update(startupMarker=False),
                       lambda d: d.pop('phaseBeforeCreation'),
                       lambda d: d.update(phaseBeforeCreation=['invalid']),
                       lambda d: d.update(phaseBeforeCreation=''),
                       lambda d: d['burst'].update(requests=1),
                       lambda d: d['burst'].update(nativeEvents=['removed', 'added']),
                       lambda d: d['burst'].update(rootEvents=1),
                       lambda d: d['burst'].update(transitions=['RESOLVED']),
                       lambda d: d['restart'].update(added=0),
                       lambda d: d['restart'].update(route='widget:RestartLspClientAction'),
                       lambda d: d['restart'].update(outsideContent=True),
                       lambda d: d['restart'].update(removed=2),
                       lambda d: d['restart'].update(sameOpenFiles=False),
                       lambda d: d['restart'].update(caret=0),
                       lambda d: d['restart'].update(reconciled=False)):
            proof = hf.fixture(case)
            mutate(proof)
            self.write(path, dict(proof, runId='fixture-run'))
            self.assertFalse(self.evaluate('all')['success'])
        self.write(path, dict(hf.fixture(case), runId='fixture-run'))
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_f_rejects_wrong_child_exit_args_environment(self):
        self.fill_ide('all')
        path = 'execution-traces/I22-runtime-arguments-exit-r28-f.json'
        for key, wrong in [('exit', 0), ('args', ['two words', 'semi;colon', 'Ω']),
                           ('dropPresent', True), ('parentDrop', ''), ('emptyPresent', False),
                           ('cwd', '/tmp/other'), ('sameClient', False), ('stdout', False)]:
            proof = rff.runtime_fixture('/tmp/fixture/r28 runtime Ω'); proof[key] = wrong
            self.write(path, dict(runId='fixture-run', **proof))
            self.assertFalse(self.evaluate('all')['success'])

    def test_r28_f_rejects_stale_nested_module_and_unproven_recovery(self):
        self.fill_ide('all')
        path = 'execution-traces/I23-empty-module-transition-r28-f.json'
        phases = rff.module_fixture(); phases[2]['packages'] = ['example.invalid/r28-empty']
        self.write(path, dict(runId='fixture-run', phases=phases))
        self.assertFalse(self.evaluate('all')['success'])
        self.write(path, dict(runId='fixture-run', phases=rff.module_fixture()))
        path = 'execution-traces/I24-incompatible-manifest-recovery-r28-f.json'
        for key, wrong in [('required', '1.99'), ('required', '1.99rc1'), ('running', '1.27'),
                           ('description', rff.INCOMPATIBLE_REASON.replace('rc2', '')), ('exitCodes', [0]), ('local', False)]:
            proof = rff.incompatible_fixture(); proof['failure'][key] = wrong
            self.write(path, dict(runId='fixture-run', **proof))
            self.assertFalse(self.evaluate('all')['success'])

    def test_complete_real_record_set_passes(self):
        self.fill_ide('all')
        result = self.evaluate('all')
        self.assertTrue(result['success'])
        self.assertEqual(len(report.expected_cases('all')), result['pass'])

    def test_missing_result_does_not_pass(self):
        self.fill_ide()
        (self.root / 'cases/I04-gopls.json').unlink()
        result = self.evaluate('integration')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['notRun'])
        self.assertIn('I04-gopls', (self.root / 'junit.xml').read_text())

    def test_missing_startup_records_do_not_pass(self):
        result = self.evaluate('ui')
        self.assertFalse(result['success'])
        self.assertEqual(len(report.expected_cases('ui')), result['notRun'])
        self.assertTrue(result['infrastructureErrors'])

    def test_complete_records_without_startup_marker_do_not_pass(self):
        self.fill_ide()
        (self.root / 'started.json').unlink()
        self.assertFalse(self.evaluate('integration')['success'])
        self.write('started.json', {'runId': 'stale', 'suite': 'integration', 'phase': 'project-activity'})
        self.assertFalse(self.evaluate('integration')['success'])
        self.write('started.json', {'runId': 'fixture-run', 'suite': 'integration', 'phase': 'project-activity'})
        self.write('runner.json', {'runId': 'fixture-run', 'suite': 'integration', 'startupSeen': False, 'error': None})
        self.assertFalse(self.evaluate('integration')['success'])

    def test_failed_case_and_inconsistent_completion(self):
        self.fill_ide()
        self.write('cases/I05-build.json', {'runId': 'fixture-run', 'id': 'I05-build', 'status': 'FAIL', 'seconds': 1, 'error': '<unsafe>'})
        result = self.evaluate('integration')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['fail'])
        self.assertTrue(result['infrastructureErrors'])
        self.assertIn('&lt;unsafe&gt;', (self.root / 'report.html').read_text())

    def test_completed_failed_case_is_not_an_infrastructure_error(self):
        self.fill_ide()
        failed = 'I09-before-launch'
        self.write(f'cases/{failed}.json', {'runId': 'fixture-run', 'id': failed, 'status': 'FAIL', 'seconds': 1, 'error': 'assertion'})
        self.write('finished.json', {'runId': 'fixture-run', 'suite': 'integration', 'failed': [failed]})
        runner = {'runId': 'fixture-run', 'suite': 'integration', 'startupSeen': True,
                  'error': None, 'scenarioFailures': [failed], 'theme': 'dark', 'scale': '1.0', 'platform': 'Linux', 'arch': 'x86_64'}
        self.write('runner.json', runner)
        result = self.evaluate('integration')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['fail'])
        self.assertEqual([], result['infrastructureErrors'])
        self.write('runner.json', dict(runner, scenarioFailures=[]))
        self.assertTrue(self.evaluate('integration')['infrastructureErrors'])

    def test_unexpected_and_corrupt_cases_do_not_pass(self):
        self.fill_ide()
        self.write('cases/unexpected.json', {'id': 'unexpected', 'status': 'PASS', 'seconds': 0})
        (self.root / 'cases/I05-build.json').write_text('{')
        self.assertFalse(self.evaluate('integration')['success'])

    def test_runner_error_even_if_all_case_records_pass(self):
        self.fill_ide()
        self.write('runner.json', {'runId': 'fixture-run', 'suite': 'integration', 'error': 'launcher failed'})
        self.assertFalse(self.evaluate('integration')['success'])

    def test_ide_error_attributed_to_go_fails_even_with_green_cases(self):
        self.fill_ide('integration')
        logs = self.root / 'logs'
        logs.mkdir(exist_ok=True)
        prefix = '2026-12-18 11:09:03,865 [ 382222] SEVERE - #c.i.u.m.i.MessageBusImpl - '
        (logs / 'idea.log').write_text(prefix + 'Plugin to blame: Other Plugin version: 1\n' +
                                       prefix + 'Must be not computed before that call\n' +
                                       'Plugin to blame: Go Tools version: 1\n')
        self.assertTrue(self.evaluate('integration')['success'])
        (logs / 'idea.log.1').write_text(prefix + 'Plugin to blame: Go Tools CI Acceptance (test only) version: 1\n')
        (logs / 'idea.log').write_text(prefix.replace('SEVERE', 'ERROR') + 'Plugin to blame: Go Tools version: 1\n')
        summary = self.evaluate('integration')
        self.assertFalse(summary['success'])
        self.assertEqual(0, summary['fail'])
        self.assertEqual(2, len(summary['infrastructureErrors']))

        rendered = report.infrastructure_summary(summary['infrastructureErrors'])
        self.assertIn('idea.log:1: IDE attributed an error to Go Tools', rendered)
        self.assertIn('idea.log.1:1:', rendered)
        self.assertEqual('', report.infrastructure_summary([]))
        self.assertIn('&lt;input&gt;', report.infrastructure_summary(['<input>']))

    def test_secondary_failure_identifies_the_case(self):
        self.fill_ide('ui')
        self.lint_live(self.root)
        candidate = dict(commit='a' * 40, runId='23', artifactId=42, pluginSha256='b' * 64)
        self.write('go-candidate.json', candidate)
        runner = dict(report.json_file(self.root / 'runner.json'), lintRelease='2.18.1', withoutProblems=False)
        self.write('runner.json', runner)
        other = self.lint_extra(candidate, runner, 'second')
        path = other / 'cases' / (report.LINT_SAVE + '.json')
        self.write(path, dict(report.json_file(path), status='FAIL', error='missing click'))
        result = self.evaluate('ui')
        self.assertFalse(result['success'])
        self.assertTrue(any(report.LINT_SAVE + ' FAIL' in message for message in result['infrastructureErrors']))

    def test_stale_case_and_missing_ui_evidence_do_not_pass(self):
        self.fill_ide('all')
        self.write('cases/I05-build.json', {'runId': 'stale', 'id': 'I05-build', 'status': 'PASS', 'seconds': 1})
        (self.root / 'screenshots/U02-project-structure-0.png').unlink()
        outcome = self.evaluate('all')
        self.assertFalse(outcome['success'])
        self.assertEqual(1, outcome['notRun'])
        self.assertTrue(any('incomplete geometry' in error for error in outcome['infrastructureErrors']))

    def wizard_pages(self, scale='1.0'):
        def row(x, y, w, h, text=''):
            return dict(bounds=[x, y, w, h], visibleBounds=[x, y, w, h], preferred=[w, h], hit=True, text=text)

        case = report.WIZARD
        for phase in report.WIZARD_PAGES:
            kind = {'workspace': 'WORKSPACE', 'empty': 'EMPTY'}.get(phase, 'MODULE')
            controls = dict(kind=row(310, 90, 300, 24), git=row(310, 50, 200, 24),
                            selector=row(310, 200, 300, 24), add=row(310, 230, 100, 24, 'Add SDK…'),
                            detect=row(420, 230, 100, 24, 'Detect…'), policy=row(310, 260, 300, 24),
                            help=row(310, 290, 300, 60))
            if kind == 'MODULE':
                controls['sample'] = row(310, 150, 210, 24)
            self.write(f'geometry/{case}-{phase}.json', dict(runId='fixture-run', phase=phase, kind=kind, controls=controls,
                width=int(800*float(scale)+0.5), height=int(657*float(scale)+0.5), locationLength=0 if phase == 'initial' else 130,
                explicitSdk=phase != 'initial', git=phase == 'module', sample=phase in ('initial', 'module'),
                needsWrap=True, wrapped=True, lastLineBottom=55, violations=[], rightClipBefore=0, scrollX=0))
        self.write(f'geometry/{case}-advanced-main-top.json', dict(violations=[], nodes=[dict(id='c0')]))
        self.write(f'execution-traces/{case}-advanced-main-reachability.json', dict(runId='fixture-run', targets=3, reached=3))

    def test_wizard_native_horizontal_scroll(self):
        self.fill_ide('ui')
        self.wizard_pages('1.5')
        folder = self.root / 'geometry'
        path = folder / f'{report.WIZARD}-empty.json'
        page = json.loads(path.read_text())
        page.update(rightClipBefore=18, scrollX=18)
        path.write_text(json.dumps(page))
        self.assertTrue(report.valid_wizard_pages(folder, 'fixture-run', '1.5'))
        for clip, delta in [(18, 17), (0, 18), (-1, 0), (18, None), (True, 1)]:
            path.write_text(json.dumps(dict(page, rightClipBefore=clip, scrollX=delta)))
            self.assertFalse(report.valid_wizard_pages(folder, 'fixture-run', '1.5'))
        page['controls']['kind']['visibleBounds'][2] -= 1
        path.write_text(json.dumps(page))
        self.assertFalse(report.valid_wizard_pages(folder, 'fixture-run', '1.5'))

    def test_wizard_requires_unclipped_initial_and_compact_pages(self):
        self.fill_ide('ui')
        folder = self.root / 'geometry'
        def valid():
            return report.valid_wizard_pages(folder, 'fixture-run', '1.0')
        self.assertTrue(valid())
        for phase, change in (
                ('initial', lambda p: p.update(runId='stale')),
                ('initial', lambda p: p.update(rightClipBefore=18, scrollX=18)),
                ('initial', lambda p: p['controls']['add'].update(visibleBounds=[310, 230, 8, 24])),
                ('module', lambda p: p['controls']['detect'].update(hit=False)),
                ('module', lambda p: p['controls']['add'].update(preferred=[110, 24])),
                ('module', lambda p: p.update(git=False)), ('module-no-sample', lambda p: p.update(sample=True)),
                ('workspace', lambda p: p.update(width=1000)), ('workspace', lambda p: p.update(locationLength=8)),
                ('workspace', lambda p: p['controls'].pop('selector')),
                ('workspace', lambda p: p.update(explicitSdk=False)),
                ('workspace', lambda p: p.update(wrapped=False)), ('empty', lambda p: p.update(lastLineBottom=61)),
                ('empty', lambda p: p['controls']['detect'].update(bounds=[770, 230, 100, 24], visibleBounds=[770, 230, 100, 24])),
                ('empty', lambda p: p['controls']['detect'].update(bounds=[320, 230, 100, 24], visibleBounds=[320, 230, 100, 24])),
                ('advanced-main-top', lambda p: p.update(nodes=[]))):
            path = f'geometry/{report.WIZARD}-{phase}.json'
            original = (self.root / path).read_text()
            data = json.loads(original)
            change(data)
            self.write(path, data)
            self.assertFalse(valid(), phase)
            (self.root / path).write_text(original)
        (folder / f'{report.WIZARD}-initial.json').unlink()
        self.assertFalse(self.evaluate('ui')['success'])

    def test_new_feature_and_theme_gates(self):
        self.fill_ide('all')
        result = self.evaluate('all')
        self.assertTrue(result['success'])
        self.assertEqual('PASS', result['coverage']['editor-definition-navigation']['status'])
        self.assertEqual('PASS', result['coverage']['editor-completion-cross-file-members']['status'])
        self.assertEqual('NOT_COVERED', result['coverage']['editor-completion-other-auto-import-variants']['status'])
        data = json.loads((self.root / 'ide-environment.json').read_text())
        self.write('ide-environment.json', dict(data, themeDark=False))
        result = self.evaluate('all')
        self.assertFalse(result['success'])
        self.assertEqual('NOT_RUN', result['coverage']['editor-definition-navigation']['status'])
        self.write('ide-environment.json', data)
        (self.root / 'screenshots/U09-new-project-wizard-workspace.png').unlink()
        self.assertFalse(self.evaluate('all')['success'])

    def test_unreachable_control_fails_report(self):
        self.fill_ide('all')
        self.write('execution-traces/U02-project-structure-fixture-reachability.json', {'runId': 'fixture-run', 'targets': 3, 'reached': 2})
        outcome = self.evaluate('all')
        self.assertFalse(outcome['success'])
        self.assertTrue(any('incomplete reachability evidence' in error for error in outcome['infrastructureErrors']))

    def test_wrong_scenario_proof_and_actual_scale_fail(self):
        self.fill_ide('all')
        self.write('execution-traces/I10-editor-navigation-navigation.json', {'runId': 'fixture-run', 'declarationOffset': 10, 'actualOffset': 20})
        data = json.loads((self.root / 'ide-environment.json').read_text())
        self.write('ide-environment.json', dict(data, actualUiScale=1.5))
        outcome = self.evaluate('all')
        self.assertFalse(outcome['success'])
        self.assertTrue(any('invalid scenario evidence' in error for error in outcome['infrastructureErrors']))
        self.assertTrue(any('scale metadata' in error for error in outcome['infrastructureErrors']))

    @staticmethod
    def save_proof():
        def snapshot(name, text, n):
            return dict(name=name, document=text, disk=text, stamp=12 + n, writes=n, changes=n)
        steps = []
        for i, (action, flags, files) in enumerate(saves.STEPS):
            after = [snapshot(name, expected, i + 1) for name, _, expected in files]
            steps.append(dict(action=action, flags=flags[:], before=[src for _, src, _ in files],
                              initialWrites=[i] * len(files), after=after, repeat=[row.copy() for row in after]))
        return dict(runId='fixture-run', initialFlags=[False, True], restoredFlags=[False, True],
                    restored=True, disabled=[False, False], undo=saves.INPUT, steps=steps,
                    saveUndo=dict(confirmed=False, mode=saves.STANDARD, messageChanges=1, modeChanges=0,
                                  redoBefore=False, redoAfter=False),
                    standard=dict(gofumpt=False, local=saves.PREFIX, range=False, onType=False),
                    strict=dict(gofumpt=True, local='', range=False, onType=False),
                    project=dict(action='ReformatCode', before=[saves.MODE, saves.NESTED_INPUT],
                                 prepared=[snapshot('mode.go', saves.MODE, 5), snapshot('lib/value.go', saves.NESTED_INPUT, 1)],
                                 after=[snapshot('mode.go', saves.STANDARD, 6), snapshot('lib/value.go', saves.NESTED, 2)]),
                    commitFormat=dict(action='Vcs.RunCommitChecks', flags=[True, False], included='message.go', outcome='formatted',
                                      messagePresent=True, before=snapshot('message.go', saves.FORMAT_INPUT, 4),
                                      after=snapshot('message.go', saves.ORGANIZED, 5)),
                    commitImports=dict(action='Vcs.RunCommitChecks', flags=[False, True], included='message.go',
                                       messagePresent=True, before=snapshot('message.go', saves.IMPORT_INPUT, 6),
                                       after=snapshot('message.go', saves.ORGANIZED, 7)))

    def test_save_undo_accepts_both_import_and_spacing_outcomes(self):
        for source in (saves.IMPORT_INPUT, saves.ORGANIZED):
            for spacing in ('return ', 'return   ', 'return    '):
                row = self.save_proof()
                row['undo'] = source.replace('return ', spacing)
                self.assertTrue(saves.valid(row))
        row = dict(self.save_proof(), undo=saves.ORGANIZED)
        row['saveUndo'].update(messageChanges=0)
        self.assertFalse(saves.valid(row))
        for change in (dict(redoAfter=True), dict(mode=saves.MODE, modeChanges=1)):
            self.assertTrue(saves.valid(dict(row, saveUndo=dict(row['saveUndo'], **change))))
        for change in (dict(redoBefore=True, redoAfter=True), dict(messageChanges=True),
                       dict(mode=saves.MODE), dict(mode='wrong', modeChanges=1)):
            self.assertFalse(saves.valid(dict(row, saveUndo=dict(row['saveUndo'], **change))))

    def test_save_undo_confirmation_with_unchanged_files(self):
        self.fill_ide('integration')
        row = dict(self.save_proof(), undo=saves.ORGANIZED)
        row['saveUndo'].update(confirmed=True, messageChanges=0)
        self.write(saves.TRACE, row)
        path = f'execution-traces/{saves.CASE}-undo-confirmation-click.json'
        click = dict(runId='fixture-run', phase='undo', button='OK', aimed=True, observation='AWT_PRE_DISPATCH',
                     events=['press', 'release', 'action'], pressed=1, released=1, actions=1)
        self.assertFalse(saves.valid(row, self.root))
        for bad in (dict(button='Cancel'), dict(runId='old'), dict(phase='redo'), dict(aimed=False),
                    dict(events=['press']), dict(actions=0), dict(pressed=True), dict(released=2)):
            self.write(path, dict(click, **bad))
            self.assertFalse(saves.valid(row, self.root))
        self.write(path, click)
        self.assertTrue(self.evaluate('integration')['success'])
        self.write(saves.TRACE, dict(row, undo=saves.ORGANIZED.replace('lib.N', 'lib.Other')))
        self.assertFalse(self.evaluate('integration')['success'])

    def test_native_save_contract(self):
        self.assertTrue(saves.valid(self.save_proof()))
        for path, value in [
                (('steps', 0, 'flags', 1), True), (('steps', 1, 'action'), 'SaveDocument'),
                (('steps', 1, 'initialWrites', 0), -1), (('steps', 1, 'after', 0, 'disk'), saves.INPUT),
                (('steps', 1, 'repeat', 0, 'stamp'), 99), (('steps', 1, 'repeat', 1, 'writes'), 3),
                (('steps', 3, 'after', 0, 'document'), saves.STANDARD), (('standard', 'local'), ''),
                (('strict', 'range'), 1), (('strict', 'onType'), None), (('strict', 'gofumpt'), False),
                (('restoredFlags', 0), True), (('disabled', 1), True), (('undo',), saves.ORGANIZED.replace('peer.N', 'peer.Other')),
                (('project', 'prepared'), []), (('project', 'prepared', 1, 'disk'), saves.NESTED),
                (('project', 'prepared', 0, 'document'), saves.STANDARD), (('project', 'prepared', 0, 'writes'), 4),
                (('project', 'after', 1, 'writes'), 1), (('project', 'after', 0, 'changes'), 5),
                (('project', 'after', 1, 'disk'), 'wrong'), (('commitFormat', 'flags', 0), False),
                (('commitFormat', 'included'), 'mode.go'), (('commitFormat', 'messagePresent'), False),
                (('commitFormat', 'action'), 'SaveAll'), (('commitFormat', 'after', 'document'), saves.RAW)]:
            with self.subTest(path=path):
                proof = part = self.save_proof()
                for key in path[:-1]:
                    part = part[key]
                part[path[-1]] = value
                self.assertFalse(saves.valid(proof))
        for index, counter in [(0, 2), (1, 4)]:
            proof = self.save_proof()
            step = proof['steps'][index]
            for phase in ('after', 'repeat'):
                step[phase][0]['writes'] = counter
            self.assertFalse(saves.valid(proof))
        self.fill_ide('integration')
        self.assertTrue(self.evaluate('integration')['success'])
        for name, key, value in [(saves.TRACE, 'runId', 'old'), (saves.TRACE, 'steps', []),
                                 (saves.REPO, 'remotes', ['origin']), (saves.REPO, 'refs', ['HEAD'])]:
            original = json.loads((self.root / name).read_text())
            self.write(name, {**original, key: value})
            self.assertFalse(self.evaluate('integration')['success'])
            self.write(name, original)

    def test_commit_checks_require_isolated_edits(self):
        for stage in ('commitFormat', 'commitImports'):
            for flags in ([True, True], [False, False]):
                proof = self.save_proof()
                proof[stage]['flags'] = flags
                self.assertFalse(saves.valid(proof))
            for key in ('writes', 'changes'):
                proof = self.save_proof()
                proof[stage]['after'][key] = proof[stage]['before'][key]
                self.assertFalse(saves.valid(proof))
            proof = self.save_proof()
            proof[stage]['after'] = proof[stage]['before'].copy()
            self.assertFalse(saves.valid(proof))
            proof = self.save_proof()
            proof.pop(stage)
            self.assertFalse(saves.valid(proof))
        for key in ('writes', 'changes', 'stamp'):
            proof = self.save_proof()
            proof['commitImports']['before'][key] = proof['commitFormat']['after'][key]
            self.assertFalse(saves.valid(proof))
        for stage in ('commitFormat', 'commitImports'):
            proof = self.save_proof()
            proof[stage]['before'].update(disk=saves.RAW, document=saves.RAW)
            self.assertFalse(saves.valid(proof))
        proof = self.save_proof()
        proof['commitFormat']['after'].update(document=saves.FORMAT_INPUT, disk=saves.FORMAT_INPUT)
        self.assertFalse(saves.valid(proof))

    def test_i13_native_commit_may_leave_formatting_unchanged(self):
        self.fill_ide('integration')
        proof = self.save_proof()
        fmt, imports = proof['commitFormat'], proof['commitImports']
        fmt.update(outcome='unchanged', after=fmt['before'].copy())
        imports['before'].update(document=saves.RAW, disk=saves.RAW)
        imports['after'].update(document=saves.FORMAT_INPUT, disk=saves.FORMAT_INPUT)
        self.write(saves.TRACE, proof)
        repo = report.json_file(self.root / saves.REPO)
        repo['files']['message.go'] = saves.FORMAT_INPUT
        self.write(saves.REPO, repo)
        path = self.root / 'logs/idea.log'
        path.parent.mkdir(exist_ok=True)
        marker = 'INFO - STDOUT - GO ACCEPTANCE I13 fixture-run commitFormat '
        check = 'FINE - #c.i.v.c.AbstractCommitWorkflow - Running commit check: '
        begin = marker + 'begin\n'
        handler = check + 'com.intellij.openapi.vcs.checkin.ReformatBeforeCheckinHandler@151f6a3\n'
        later = check + 'git4idea.checkin.GitUserNameCheckinHandler@3c961dbb\n'
        end = marker + 'unchanged\n'
        good = begin + handler + later + end
        self.assertFalse(saves.valid(proof))
        for bad in ('', begin + later + end, begin + handler + end, handler + begin + later + end,
                    begin + later + handler + end, begin + handler + end + later, good + good,
                    good.replace('fixture-run', 'stale'), begin + handler + ' ERROR - failed\n' + later + end):
            path.write_text(bad)
            self.assertFalse(saves.valid(proof, self.root))
        self.assertFalse(self.evaluate('integration')['success'])
        path.write_text(good)
        self.assertTrue(saves.valid(proof, self.root))
        self.assertTrue(self.evaluate('integration')['success'])
        for key in ('changes', 'writes', 'stamp', 'document', 'disk'):
            bad = dict(fmt['after'])
            bad[key] = bad[key] + 1 if type(bad[key]) is int else saves.ORGANIZED
            self.assertFalse(saves.valid(dict(proof, commitFormat=dict(fmt, after=bad)), self.root))
        for key, value in [('flags', [True, True]), ('outcome', 'formatted'), ('included', 'mode.go'),
                           ('action', 'SaveDocument'), ('messagePresent', False)]:
            self.assertFalse(saves.valid(dict(proof, commitFormat=dict(fmt, **{key: value})), self.root))
        for key in ('changes', 'writes'):
            bad = dict(imports['after'], **{key: imports['before'][key]})
            self.assertFalse(saves.valid(dict(proof, commitImports=dict(imports, after=bad)), self.root))
        for content in (saves.RAW, saves.ORGANIZED, saves.FORMAT_INPUT.replace('lib.N', 'peer.N')):
            bad = dict(imports['after'], document=content, disk=content)
            self.assertFalse(saves.valid(dict(proof, commitImports=dict(imports, after=bad)), self.root))
        repo['files']['message.go'] = saves.ORGANIZED
        self.write(saves.REPO, repo)
        self.assertFalse(self.evaluate('integration')['success'])

    def test_i13_git_preserves_native_return_spacing_only(self):
        repo = saves.prepare(self.root)
        for name, text in saves.EXPECTED.items():
            (repo / name).write_bytes(text.encode())
        message = repo / 'message.go'
        message.write_bytes(saves.FORMAT_INPUT.encode())
        self.assertEqual(saves.repository(self.root)['files']['message.go'], saves.FORMAT_INPUT)
        for bad in (saves.RAW, saves.FORMAT_INPUT.replace('return   ', 'return  ')):
            message.write_bytes(bad.encode())
            with self.assertRaises(ValueError):
                saves.repository(self.root)

    def test_i13_failure_logs_only_known_stage_from_current_run(self):
        path = self.root / 'report/execution-traces/I13-editor-imports-save-progress.json'
        path.parent.mkdir(parents=True)
        cases = self.root / 'report/cases'
        cases.mkdir()
        (cases / (saves.CASE + '.json')).write_text(json.dumps(dict(
            runId=self.root.name, id=saves.CASE, status='FAIL', seconds=65, error='private')))
        for stage in ('commitFormat', 'commitImports'):
            data = dict(runId=self.root.name, commitStage=stage, **{stage: dict(before='private')})
            path.write_text(json.dumps(data))
            with patch('builtins.print') as output:
                monitor = run_ide.ProgressMonitor(self.root, 'integration', 0)
                monitor.poll(1)
                monitor.poll(2)
                self.assertEqual(2, output.call_count)
                output.assert_called_with(f'GO ACCEPTANCE I13 {stage} (dispatch or result)', flush=True)
            for invalid in (dict(data, runId='old'), dict(data, commitStage='private'), None):
                path.write_text(json.dumps(invalid))
                with patch('builtins.print') as output:
                    run_ide.describe_commit_failure(self.root)
                    output.assert_not_called()

    def test_native_save_local_identity(self):
        home = self.root / 'isolated-home'
        home.mkdir()
        config = home / '.gitconfig'
        original = b'[user]\n    name = Outside fixture\n    email = outside@example.invalid\n'
        config.write_bytes(original)
        with patch.dict(os.environ, {'HOME': str(home), 'USERPROFILE': str(home)}):
            repo = saves.prepare(self.root)
            self.assertEqual(config.read_bytes(), original)
            self.assertIn('Go Tools I13 <i13@example.invalid>', saves.git(repo, 'var', 'GIT_AUTHOR_IDENT'))
            self.assertEqual(saves.git(repo, 'for-each-ref'), '')
            self.assertEqual(saves.git(repo, 'remote'), '')
            for key, value in saves.GIT_IDENTITY.items():
                saves.git(repo, 'config', '--local', '--unset', key)
                with self.assertRaises(ValueError):
                    saves.verify(repo)
                saves.git(repo, 'config', '--local', key, value)
                saves.git(repo, 'config', '--local', '--add', key, 'extra')
                with self.assertRaises(ValueError):
                    saves.verify(repo)
                saves.git(repo, 'config', '--local', '--replace-all', key, value)
            saves.verify(repo)

    def test_native_save_disposable_git(self):
        repo = saves.prepare(self.root)
        for name, text in saves.EXPECTED.items():
            (repo / name).write_bytes(text.encode())
        self.assertEqual(saves.repository(self.root)['files'], saves.EXPECTED)
        (repo / 'mode.go').write_bytes(saves.STRICT.encode())
        with self.assertRaises(ValueError):
            saves.repository(self.root)
        saves.git(repo, 'add', 'mode.go')
        with self.assertRaises(ValueError):
            saves.verify(repo)
        (repo / 'mode.go').write_bytes(saves.BASE['mode.go'].encode())
        saves.git(repo, 'add', 'mode.go')
        saves.verify(repo)
        saves.git(repo, 'symbolic-ref', 'HEAD', 'refs/heads/unexpected')
        with self.assertRaises(ValueError):
            saves.verify(repo)
        saves.git(repo, 'symbolic-ref', 'HEAD', 'refs/heads/save-probe')
        saves.git(repo, 'remote', 'add', 'origin', '.')
        with self.assertRaises(ValueError):
            saves.verify(repo)

    def test_editor_evidence_rejects_missing_stale_and_wrong_results(self):
        self.fill_ide('all')
        for case, key, wrong in (
                ('I11-editor-completion', 'items', ['R28Alpha']),
                ('I12-editor-formatting', 'after', ef.FORMAT_BEFORE),
                ('I13-editor-imports', 'undo', 'wrong source'),
                ('I14-editor-auto-imports', 'runId', 'stale'),
                ('I15-editor-relations', 'observations', []),
                ('I16-editor-semantic-colors', 'observations', []),
                ('I17-editor-hover', 'remainingHyperlinks', 1),
                ('I17-editor-hover', 'usageLensesBeforeHover', ['1 usage']),
                ('I17-editor-hover', 'usageLensesBeforeHover', None),
                ('I17-editor-hover', 'usageLensesBeforeHover', ['1 usage', '0 usages']),
                ('I18-editor-import-completion', 'after', ef.IMPORT_COMPLETION_BEFORE),
                ('I19-editor-inlay-lifecycle', 'phases', ef.hint_expected()[:-1]),
                ('I20-editor-relation-navigation', 'observations', [])):
            with self.subTest(case=case):
                path = f'execution-traces/{case}-editor.json'
                data = json.loads((self.root / path).read_text())
                self.write(path, dict(data, **{key: wrong}))
                result = self.evaluate('all')
                self.assertFalse(result['success'])
                self.assertTrue(any(f'{case}: invalid scenario evidence' in error for error in result['infrastructureErrors']))
                self.write(path, data)
        (self.root / 'screenshots/I11-editor-completion-lookup.png').unlink()
        self.assertFalse(self.evaluate('all')['success'])

    def test_formatting_accepts_both_redo_modes_with_exact_user_history(self):
        self.fill_ide('all')
        path = 'execution-traces/I12-editor-formatting-editor.json'
        for with_formatting in (False, True):
            for grouped in (False, True):
                with self.subTest(with_formatting=with_formatting, grouped=grouped):
                    proof = self.formatting_proof(with_formatting, grouped)
                    self.write(path, proof)
                    outcome = self.evaluate('all')
                    self.assertTrue(outcome['success'])
                    coverage = outcome['coverage']['editor-whole-file-format-undo-redo']
                    self.assertEqual('PASS', coverage['status'])
                    self.assertEqual(proof['redoBehavior'], coverage['redoBehavior'])
        proof = self.formatting_proof(False, True)
        for group, key, wrong in ((None, 'redoBehavior', 'WITH_FORMATTING'),
                                  (None, 'redo', 'unexpected'), (None, 'controls', None),
                                  ('freshAfterRedo', 'focused', False),
                                  ('controlBeforeRedo', 'redoAvailable', False),
                                  ('controlAfterRedo', 'text', 'unexpected'),
                                  ('controls', 'controlTypedRedo', ef.FORMAT_BEFORE),
                                  ('controls', 'controlFormatRedo', ef.FORMAT_BEFORE),
                                  ('controls', 'controlFinal', ef.FORMAT_BEFORE)):
            with self.subTest(group=group, key=key):
                changed = json.loads(json.dumps(proof))
                target = changed if group is None else changed[group]
                target[key] = wrong
                self.write(path, changed)
                self.assertFalse(self.evaluate('all')['success'])

    def test_r28_b_semantic_italic_and_wrong_color_rejected(self):
        self.fill_ide('all')
        path = 'execution-traces/I16-editor-semantic-colors-editor.json'
        data = json.loads((self.root / path).read_text())
        for field, wrong in [('fontType', 2), ('foreground', -1), ('start', 0), ('source', 'scheme-only')]:
            with self.subTest(field=field):
                damaged = dict(data, observations=[dict(data['observations'][0], **{field: wrong}), *data['observations'][1:]])
                self.write(path, damaged)
                self.assertFalse(self.evaluate('all')['success'])
        self.write(path, data)
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_b_stale_inlay_and_wrong_jump_rejected(self):
        self.fill_ide('all')
        path = 'execution-traces/I19-editor-inlay-lifecycle-editor.json'
        data = json.loads((self.root / path).read_text())
        damaged = json.loads(json.dumps(data))
        damaged['phases'][2]['offsets'] = [17]
        self.write(path, damaged)
        self.assertFalse(self.evaluate('all')['success'])
        self.write(path, data)
        path = 'execution-traces/I20-editor-relation-navigation-editor.json'
        data = json.loads((self.root / path).read_text())
        rows = data['observations']
        self.assertEqual([(r['kind'], r['rows']) for r in rows], [('forward', 1), ('reverse', 1), ('usages', 2)])
        for index, row in enumerate(rows):
            for change in (dict(actualOffset=row['sourceOffset']), dict(rows=0)):
                broken = rows.copy()
                broken[index] = dict(row, **change)
                self.assertFalse(ef.valid_navigation_evidence(dict(data, observations=broken)))
        damaged = dict(data, observations=rows[:-1])
        self.write(path, damaged)
        self.assertFalse(self.evaluate('all')['success'])
        self.write(path, data)
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_b_missing_dismissal_screenshot_rejected(self):
        self.fill_ide('all')
        (self.root / 'screenshots/I17-editor-hover-dismissed.png').unlink()
        self.assertFalse(self.evaluate('all')['success'])

    def test_r28_c_workspace_requires_native_undo_and_dependency_transition(self):
        self.fill_ide('all')
        path = f'execution-traces/{pf.WORKSPACE}-project.json'
        data = json.loads((self.root / path).read_text())
        data['phases']['undo'] = data['phases']['replace']
        self.write(path, data)
        self.assertFalse(self.evaluate('all')['success'])
        data['phases'] = pf.workspace_phases(data['uses'])
        data['phases']['redo']['dependencyRoot'] = 'r28-c-original'
        self.write(path, data)
        self.assertFalse(self.evaluate('all')['success'])
        data['phases'] = pf.workspace_phases(data['uses'])
        self.write(path, data)
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_c_workspace_requires_each_physical_preview_click(self):
        self.fill_ide('all')
        path = f'execution-traces/{pf.WORKSPACE}-project.json'
        original = json.loads((self.root / path).read_text())
        for mutate in (
            lambda clicks: clicks.pop('cancel'),
            lambda clicks: clicks['replace'].update(pressed=0),
            lambda clicks: clicks['remove'].update(released=2),
            lambda clicks: clicks['replace'].update(aimed=False),
            lambda clicks: clicks['cancel'].update(button='OK'),
            lambda clicks: clicks['remove'].update(pressed=True),
        ):
            data = json.loads(json.dumps(original))
            mutate(data['previewClicks'])
            self.write(path, data)
            self.assertFalse(self.evaluate('all')['success'])
        self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_workspace_replacement_requires_entry_form_and_preview_events(self):
        self.fill_ide('all')
        for (phase, role), button in pf.WORKSPACE_CLICKS.items():
            path = f'execution-traces/{pf.WORKSPACE}-{phase}-{role}-click.json'
            original = json.loads((self.root / path).read_text())
            for update in (dict(actions=0), dict(released=0), dict(observation='COMPONENT_LISTENER'),
                           dict(events=['press', 'action']), dict(events=['press', 'action', 'release'])):
                self.write(path, dict(original, **update))
                self.assertFalse(self.evaluate('all')['success'])
            self.write(path, dict(original, runId='other-run'))
            self.assertFalse(self.evaluate('all')['success'])
            (self.root / path).unlink()
            self.assertFalse(self.evaluate('all')['success'])
            self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_c_rejected_wizard_must_preserve_files_projects_and_sdks(self):
        self.fill_ide('all')
        path = f'execution-traces/{pf.INVALID}-project.json'
        original = json.loads((self.root / path).read_text())
        for mutate in (
            lambda data: data['plans'].pop('relative-member'),
            lambda data: data['plans']['collision']['tree'].pop('collision/go.mod'),
            lambda data: data['plans']['invalid-module'].update(projects=2),
            lambda data: data['plans']['sample-collision'].update(sdks=1),
            lambda data: data['plans']['duplicate-member'].update(message='unrelated validation'),
        ):
            data = json.loads(json.dumps(original))
            mutate(data)
            self.write(path, data)
            self.assertFalse(self.evaluate('all')['success'])
        self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_u11_focus_visibility_and_correction(self):
        self.fill_ide('ui')
        case = pf.INVALID
        path = f'execution-traces/{case}-project.json'
        original = json.loads((self.root / path).read_text())
        self.assertTrue(pf.valid_project_evidence(case, original))
        for name, changes in (
                ('invalid-module', dict(focus='kind')), ('invalid-directive', dict(description='')),
                ('duplicate-member', dict(line=2)), ('relative-member', dict(line=True)),
                ('lower-directive', dict(focus='members')), ('collision', dict(focusable=False)),
                ('missing-member', dict(lastLineBottom=46)), ('collision', dict(gitHit=False)),
                ('sample-collision', dict(targetHit=False)), ('duplicate-member', dict(git=[250, 314, 170, 24])),
                ('missing-member', dict(visibleBounds=[250, 320, 490, 22]))):
            proof = json.loads(json.dumps(original))
            proof['plans'][name]['layout'].update(changes)
            self.assertFalse(pf.valid_project_evidence(case, proof), name)
        for change in (dict(cleared=False), dict(correction='backspace')):
            proof = json.loads(json.dumps(original))
            proof['plans']['sample-collision'].update(change)
            self.assertFalse(pf.valid_project_evidence(case, proof))
        trace = f'geometry/{case}-collision.json'
        data = json.loads((self.root / trace).read_text())
        self.write(trace, dict(data, runId='other-run'))
        self.assertFalse(self.evaluate('ui')['success'])
        self.write(trace, data)
        self.assertTrue(self.evaluate('ui')['success'])
        (self.root / f'screenshots/{case}-duplicate-member-corrected.png').unlink()
        self.assertFalse(self.evaluate('ui')['success'])

    def test_r28_c_successful_wizard_requires_native_project_and_exact_files(self):
        self.fill_ide('all')
        case = 'U13-wizard-create-workspace'
        path = f'execution-traces/{case}-project.json'
        original = json.loads((self.root / path).read_text())
        for change in (dict(contentRoots=['/wrong/root']), dict(sdkInherited=False),
                       dict(sdkHome='/wrong/sdk'), dict(moduleType='JAVA_MODULE'),
                       dict(filesAfterClose={}), dict(membersAfter={}), dict(openProjectsAfterClose=2),
                       dict(registeredSdksAfterClose=1)):
            self.write(path, dict(original, **change))
            self.assertFalse(self.evaluate('all')['success'])
        self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_h3_configured_wizard_requires_git_and_real_resolution_evidence(self):
        self.fill_ide('all')
        path = f'execution-traces/{pf.CONFIGURED}-project.json'
        original = json.loads((self.root / path).read_text())
        self.assertTrue(self.evaluate('all')['success'])
        for change in (dict(gitHead=''), dict(gitObjects=False), dict(observedProxy='off'),
                       dict(launcher='/wrong/go'), dict(toolchain='auto'), dict(localMode='AUTO'),
                       dict(sharedMode='MOD'), dict(packageFlags=['-mod=readonly']),
                       dict(effectiveRoot='/wrong/sdk'), dict(graph='STALE'), dict(projection='STALE'),
                       dict(package='wrong'), dict(clientCount=True), dict(serverName='other'),
                       dict(sampleFile='/wrong/main.go')):
            self.write(path, dict(original, configured=dict(original['configured'], **change)))
            self.assertFalse(self.evaluate('all')['success'], change)
        self.write(path, dict(original, selection=''))
        self.assertFalse(self.evaluate('all')['success'])
        # Removing the Unicode/space Location must not silently satisfy U28.
        plain = original['directory'].replace('/Git Ω/', '/')
        self.write(path, dict(original, directory=plain, contentRoots=[plain],
                              configured=pf.configured_fixture(plain, original['sdkHome'])))
        self.assertFalse(self.evaluate('all')['success'])
        self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_h3_multi_page_apply_requires_real_graph_and_cancel_evidence(self):
        self.fill_ide('all')
        path = f'execution-traces/{pf.MULTI_APPLY}-project.json'
        original = json.loads((self.root / path).read_text())
        self.assertTrue(self.evaluate('all')['success'])
        for phase, change in (('buildOnly', dict(sameGraph=False)), ('buildOnly', dict(sameClient=False)),
                              ('buildOnly', dict(rootEvents=True)), ('buildOnly', dict(transitions=['RESOLVED'])),
                              ('combined', dict(transitions=['RESOLVED'])), ('combined', dict(effectiveFlags=['-mod=readonly'])),
                              ('combined', dict(graph='STALE')), ('afterCancel', dict(flags=[])),
                              ('restored', dict(modeInherited=False))):
            self.write(path, dict(original, **{phase: dict(original[phase], **change)}))
            self.assertFalse(self.evaluate('all')['success'], (phase, change))
        self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_c_requires_created_project_and_preview_screenshots(self):
        self.fill_ide('all')
        (self.root / f'screenshots/{pf.WORKSPACE}-redo.png').unlink()
        (self.root / 'screenshots/U14-wizard-create-empty-created.png').unlink()
        self.assertFalse(self.evaluate('all')['success'])

    def test_u15_sdk_attachment_failures_and_recovery(self):
        original = self.run_fixture_evidence(rf.SDK)
        self.assertTrue(rf.valid_sdk_evidence(original))
        for rows in (None, [], original['recovery'][1:], original['recovery'][::-1]):
            self.assertFalse(rf.valid_sdk_evidence(dict(original, recovery=rows)))
        for index, mutations in enumerate((
                dict(failure='LIBRARIES', calls=['write', 'libraries'], nativeAfterFailure=False, waiting=True),
                dict(pending=True, nativeAfterFailure=0, lateCalls=1, waitingForNext=False, warningExpired=False),
                dict(automatic=True, recoveredHome=original['homes'][1], clients=True),
                dict(restoring=False, waiting=True, lateCalls=False, clients=2))):
            for key, value in mutations.items():
                data = self.run_fixture_evidence(rf.SDK)
                data['recovery'][index][key] = value
                self.assertFalse(rf.valid_sdk_evidence(data), (index, key))

    def test_u15_sdk_recovery_trace_must_match_run_and_results(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{rf.SDK}-b12.json'
        original = report.json_file(path)
        self.assertFalse(report.read_ide(self.root, 'ui')[1])
        for update in (dict(runId='other'), dict(phases=original['phases'][:-1])):
            self.write(path, dict(original, **update))
            self.assertTrue(any(rf.SDK in e for e in report.read_ide(self.root, 'ui')[1]))
        path.unlink()
        self.assertTrue(any(rf.SDK in e for e in report.read_ide(self.root, 'ui')[1]))

    def test_r28_d_requires_distinct_real_sdk_projection_and_guards(self):
        self.fill_ide('all')
        path = f'execution-traces/{rf.SDK}-sdk.json'
        original = json.loads((self.root / path).read_text())
        for mutate in (
                lambda d: d['homes'].__setitem__(1, d['homes'][0]),
                lambda d: d['phases'][1].update(effectiveHome=d['homes'][0]),
                lambda d: d['phases'][1].update(nativeVersion=rf.VERSIONS[0]),
                lambda d: d['phases'][1].update(clients=0),
                lambda d: d['guards'].update(stillReferencedPrimary=False),
                lambda d: d['recovery'][2].update(waitingForNext=False),
                lambda d: d.update(removedFilesPreserved=False),
                lambda d: d.update(registryRestored=False)):
            data = json.loads(json.dumps(original)); mutate(data)
            self.write(path, data)
            self.assertFalse(self.evaluate('all')['success'])
        self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_d_requires_exact_physical_selection_sequence(self):
        self.fill_ide('ui')
        path = f'execution-traces/{rf.SDK}-row-3-click.json'
        original = json.loads((self.root / path).read_text())
        for mutate in (lambda d: d.update(releasedRows=[0]),
                       lambda d: d.update(pressedRows=[]),
                       lambda d: d.update(selectedRows=[0]),
                       lambda d: d.update(sdkIndex=0),
                       lambda d: d.update(runId='other-run')):
            data = dict(original); mutate(data)
            self.write(path, data)
            self.assertFalse(self.evaluate('ui')['success'])
        (self.root / path).unlink()
        self.assertFalse(self.evaluate('ui')['success'])
        self.write(path, original)
        self.assertTrue(self.evaluate('ui')['success'])
        extra = f'execution-traces/{rf.SDK}-row-10-click.json'
        self.write(extra, original)
        self.assertFalse(self.evaluate('ui')['success'])

    def test_r28_d_all_kind_options_need_real_draft_reset_and_cancel(self):
        self.fill_ide('all')
        for case in rf.KINDS:
            path = f'execution-traces/{case}-run.json'
            original = json.loads((self.root / path).read_text())
            for mutate in (
                    lambda d: d['options'].pop(),
                    lambda d: d['observations']['SDK and toolchain overrides'].update(hidden=False),
                    lambda d: d['observations']['Environment variables'].update(restored=[]),
                    lambda d: d['after'].update(compile=rf.COMPILE),
                    lambda d: d['afterCancel'].update(policy='local'),
                    lambda d: d['observations']['afterApplyShown'].update({'Debugger / Delve': d['before']['delve']}),
                    lambda d: d['observations'].update(requiredVisible=False),
                    lambda d: d.update(fixtureRemoved=False)):
                with self.subTest(case=case):
                    data = json.loads(json.dumps(original)); mutate(data)
                    self.write(path, data)
                    self.assertFalse(self.evaluate('all')['success'])
            self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_d_copy_rejects_leaks_collisions_stale_revisions_and_bad_delete(self):
        self.fill_ide('all')
        path = f'execution-traces/{rf.BINDINGS}-binding.json'
        original = json.loads((self.root / path).read_text())
        for mutate in (
                lambda d: d['copy'].update(id=d['original']['id']),
                lambda d: d['restored'].update(compile=[]),
                lambda d: d['stale'].update(bindingIssue=False),
                lambda d: d.update(sharedXml=d['sharedXml'].replace(' />', ' leak="r28-compile-canary" />')),
                lambda d: d.update(privateXml=d['privateXml'].replace(' />', ' goTarget="." />')),
                lambda d: d.update(copyStorageRemoved=False),
                lambda d: d['originalAfterDelete'].update(sdk=''),
                lambda d: d.update(managerRestored=False),
                lambda d: d.pop('editorSwitch'),
                lambda d: d['editorSwitch'].update(sourceDetached=False),
                lambda d: d['editorSwitch'].update(copyAttached=False),
                lambda d: d['editorSwitch'].update(differentEditor=False),
                lambda d: d['editorSwitch'].update(sharing=False),
                lambda d: d['editorSwitch'].update(originalUnchanged=False),
                lambda d: d['editorSwitch'].update(copies=True)):
            data = json.loads(json.dumps(original)); mutate(data)
            self.write(path, data)
            self.assertFalse(self.evaluate('all')['success'])
        self.write(path, original)
        self.assertTrue(self.evaluate('all')['success'])

    def test_r28_d_missing_option_screenshot_and_sdk_reachability_fail(self):
        self.fill_ide('all')
        (self.root / 'screenshots/U16-run-build-options-modify-options.png').unlink()
        (self.root / f'execution-traces/{rf.SDK}-fixture-reachability.json').unlink()
        result = self.evaluate('all')
        self.assertFalse(result['success'])
        self.assertTrue(any('U16-run-build-options: missing required evidence' in error for error in result['infrastructureErrors']))
        self.assertTrue(any(f'{rf.SDK}: missing reachability evidence' in error for error in result['infrastructureErrors']))

    def fill_matrix(self):
        root = self.root
        from test_build import plugin
        revision = 'a' * 40
        self.candidate = dict(commit=revision, runId='1', artifactId=55, pluginSha256=hashlib.sha256(plugin()).hexdigest())
        for theme, scale in matrix.PROFILES:
            lane = root / f'{theme}-{scale}'
            try:
                self.root = lane
                (lane / 'cases').mkdir(parents=True)
                self.fill_ide('all')
                self.wizard_pages(scale)
                self.write('go-candidate.json', self.candidate)
                runner = dict(report.json_file(lane / 'runner.json'), lintRelease='2.18.1', withoutProblems=False)
                self.write('runner.json', runner)
                self.lint_live(lane)
                self.lint_extra(self.candidate, runner, f'extra-{theme}-{scale}')
                for case in cold.TOPOLOGIES:
                    self.write(f'cold-starts/{case}/go-candidate.json', self.candidate)
                for path in lane.rglob('*.json'):
                    data = json.loads(path.read_text())
                    if data.get('runId') == 'fixture-run':
                        data['runId'] = f'fixture-{theme}-{scale}'
                    if path.name in ('runner.json','cold-runner.json'):
                        data.update(theme=theme, scale=scale)
                    elif path.name == 'ide-environment.json':
                        data.update(themeRequested=theme, themeDark=theme == 'dark', themeId='fixture-' + theme,
                                    uiScaleRequested=scale, actualUiScale=float(scale))
                    path.write_text(json.dumps(data))
                records, errors = report.read_ide(lane, 'all')
                self.assertFalse(errors)
                report.write_report(lane, 'all', records, errors, revision)
            finally:
                self.root = root
        return revision

    def test_profile_requires_the_selected_build_for_each_install(self):
        candidate = dict(commit='a' * 40, runId='1', artifactId=55, pluginSha256='b' * 64)
        self.write('go-candidate.json', candidate)
        report.check_installations(self.root, candidate, False, 'dark 2.0')
        for key, value in [('artifactId', 9), ('runId', '2'), ('commit', 'c'*40), ('pluginSha256', 'd'*64)]:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, 'dark 2.0 GUI'):
                report.check_installations(self.root, dict(candidate, **{key: value}), False, 'dark 2.0')
        with self.assertRaisesRegex(ValueError, 'dark 2.0 I51'):
            report.check_installations(self.root, candidate, True, 'dark 2.0')

    def test_complete_matrix_validates_raw_evidence(self):
        revision = self.fill_matrix()
        result = matrix.aggregate(self.root, revision, candidate=self.candidate)
        self.assertTrue(result['success'])
        self.assertEqual(6 * len(report.expected_cases('all')), result['pass'])
        self.assertFalse(result['r28ReleaseAccepted'])
        self.assertEqual(0, result['r28OriginalPass'])
        self.assertEqual(92, sum(result['r28PlanCounts'].values()))
        (self.root / 'dark-2.0' / 'screenshots/I11-editor-completion-lookup.png').unlink()
        result = matrix.aggregate(self.root, revision, candidate=self.candidate)
        self.assertFalse(result['success'])
        self.assertTrue(result['infrastructureErrors'])

    def test_h17_final_gate_same_revision_and_raw_evidence(self):
        import shutil
        revision = self.fill_matrix()
        root = self.root

        def run(workflow, number, names):
            directory = root / workflow / f'run-{number}'
            directory.mkdir(parents=True)
            self.write(directory / 'run.json', dict(databaseId=number, headSha=revision,
                status='completed', conclusion='success', jobs=[dict(name=name, status='completed',
                conclusion='success') for name in sorted(names)]))
            return directory

        from test_build import plugin
        build = run('build', 1, {'build', 'go-host-checks (ubuntu-24.04)', 'go-host-checks (windows-2025)'})
        for module in ('go', 'remote'):
            folder = build / f'{module}-tools'
            folder.mkdir()
            (folder / 'distribution.zip').write_bytes(plugin(module))
        for name in ('plugin-build-reports/build-gradle.log',
                     'host-reports-ubuntu-24.04-go1.27.5/host-gradle.log',
                     'host-reports-windows-2025-go1.27.5/host-gradle.log'):
            path = build / name
            path.parent.mkdir()
            path.write_text('fixture build log')
        self.write(build / 'plugin-build-reports/go-candidate.json', self.candidate)
        self.write(build / 'go-tools/go-source.json', self.candidate)
        platform = run('go-platform', 4, {'verify'}) / 'go-platform'
        platform.mkdir()
        from test_go_platform import info
        from go_contract import candidate_version
        self.write(platform / 'probe.json', dict(revision=revision, staticPassed=True,
                   inputs=dict(build=dict(self.candidate, available=True))))
        targets = {}
        for role, meta in [('openide', info('IC', 'OpenIDE', '263.7307.200.5')), ('idea', info())]:
            (platform / role).mkdir()
            self.write(platform / role / 'product-info.json', meta)
            target = 'IC-' + meta['buildNumber']
            targets[role] = dict(final_r28.platform_check.inspect(role, meta), pluginSha256=self.candidate['pluginSha256'],
                                 stage='compatible', verifierStatus='PASS', verdict='Compatible')
            raw = platform / 'verification' / role / target / 'plugins' / run_ide.PLUGIN / candidate_version()
            raw.mkdir(parents=True)
            (raw / 'verification-verdict.txt').write_text('Compatible')
        verifiers = platform / 'verification/summary.json'
        self.write(verifiers, dict(targets=targets, version=candidate_version(), sha256=self.candidate['pluginSha256'], staticPassed=True))
        native = run('native-tests', 2, {'native'}) / 'go-native-report'
        (native / 'native-xml').mkdir(parents=True)
        suite = ET.Element('testsuite')
        for id in report.NATIVE_CASES:
            classname = 'fixture.GoMixedNativeAuditTest' if id == 'testMixedProjectGuardLeavesNativeModuleModel' else 'fixture.GoNativeAuditTest'
            ET.SubElement(suite, 'testcase', name=id, classname=classname, time='0.1')
        ET.ElementTree(suite).write(native / 'native-xml/TEST-fixture.xml')
        self.write(native / 'native-runner.json', {'exitCode': 0})
        records, errors = report.read_native(native)
        report.write_report(native, 'native', records, errors, revision)
        gui = run('integration-tests', 3, final_r28.PROFILE_JOBS | {final_r28.MATRIX_JOB})
        for theme, scale in matrix.PROFILES:
            shutil.move(root / f'{theme}-{scale}', gui / f'go-integration-report-all-scale-{scale}-{theme}')
        result = matrix.aggregate(gui, revision, candidate=self.candidate, jobs_result='success')
        self.assertTrue(result['success'])
        self.assertFalse(matrix.aggregate(gui, revision, candidate=self.candidate, jobs_result='failure')['success'])
        (gui / 'go-matrix-report').mkdir()
        summary = gui / 'go-matrix-report/matrix-summary.json'
        self.write(summary, result)
        with patch.object(final_r28, 'check_log') as checked:
            final = final_r28.reconcile(root, revision)
            self.assertTrue(final['success'], final['errors'])
            self.assertEqual(766, final['validatedPass'])
            self.assertEqual(3, checked.call_count)
            self.assertEqual([call.kwargs for call in checked.call_args_list[1:]],
                             [dict(windows=False, require_lint=True), dict(windows=True, require_lint=True)])
            self.assertEqual(final['candidate'], self.candidate)
            other = plugin() + b'other packaging of the same version'
            other_hash = hashlib.sha256(other).hexdigest()
            lane = gui / 'go-integration-report-all-scale-1.5-light'
            evidence = lane / 'cold-starts/I52-cold-independent-modules/go-candidate.json'
            self.write(evidence, dict(self.candidate, pluginSha256=other_hash))
            rejected = final_r28.reconcile(root, revision)
            self.assertEqual(0, rejected['validatedPass'])
            self.assertIn('light 1.5 I52-cold-independent-modules: Build pluginSha256 mismatch', ' '.join(rejected['errors']))
            self.write(evidence, self.candidate)
            product = build / 'go-tools/distribution.zip'
            product.write_bytes(other)
            self.assertIn('differs from Build', ' '.join(final_r28.reconcile(root, revision)['errors']))
            product.write_bytes(plugin())
            original = report.json_file(verifiers)
            wrong = report.json_file(verifiers)
            wrong['targets']['idea']['pluginSha256'] = other_hash
            self.write(verifiers, wrong)
            self.assertIn('idea: incorrect ZIP', ' '.join(final_r28.reconcile(root, revision)['errors']))
            self.write(verifiers, original)
            inventory = platform / 'idea/product-info.json'
            raw_info = report.json_file(inventory)
            for key, missing in [('modules', 'com.intellij.modules.coverage'),
                                 ('bundledPlugins', 'com.intellij.java'),
                                 ('bundledPlugins', 'org.jetbrains.plugins.textmate')]:
                changed = report.json_file(inventory)
                changed[key].remove(missing)
                self.write(inventory, changed)
                with self.subTest(missing=missing), self.assertRaisesRegex(ValueError, missing):
                    final_r28.platform_evidence(platform, self.candidate, candidate_version())
                self.write(inventory, raw_info)
            for field, value in [('loadPrerequisites', 'FAIL'), ('runtime', 'PASS'),
                                 ('featurePrerequisites', {}), ('verifierStatus', 'NOT_RUN')]:
                wrong = report.json_file(verifiers)
                wrong['targets']['openide'][field] = value
                self.write(verifiers, wrong)
                with self.subTest(field=field), self.assertRaisesRegex(ValueError, 'openide'):
                    final_r28.platform_evidence(platform, self.candidate, candidate_version())
                self.write(verifiers, original)
            for module in ('go', 'remote'):
                path = build / f'{module}-tools/distribution.zip'
                path.unlink()
                missing = final_r28.reconcile(root, revision)
                self.assertFalse(missing['success'])
                self.assertTrue(any(f'{module}-tools' in error for error in missing['errors']))
                path.write_bytes(plugin(module))
            self.assertFalse(final['r28ReleaseAccepted'])
            self.assertEqual(0, final['r28OriginalPass'])
            self.assertEqual(92, len(final['r28']['cases']))
            self.assertTrue(any('PASS' in row['linkedOtherResults'].values() for row in final['r28']['cases']))
            self.assertTrue(all(len(row['profileResults']) == 6 for row in final['r28']['cases']))
            self.write(summary, dict(result, **{'pass': 589}))
            self.assertFalse(final_r28.reconcile(root, revision)['success'])
            self.write(summary, result)
            metadata = report.json_file(gui / 'run.json')
            self.write(gui / 'run.json', dict(metadata, headSha='b' * 40))
            self.assertFalse(final_r28.reconcile(root, revision)['success'])
            self.write(gui / 'run.json', metadata)
            ET.SubElement(suite[0], 'skipped')
            ET.ElementTree(suite).write(native / 'native-xml/TEST-fixture.xml')
            self.assertFalse(final_r28.reconcile(root, revision)['success'])
            ET.SubElement(suite[1], 'failure')
            ET.ElementTree(suite).write(native / 'native-xml/TEST-fixture.xml')
            self.assertFalse(final_r28.reconcile(root, revision)['success'])

    def test_h17_matrix_rejects_tampered_feature_summary(self):
        revision = self.fill_matrix()
        path = self.root / 'light-1.5/summary.json'
        data = report.json_file(path)
        data['coverage']['live-native-theme-switch']['status'] = 'FAIL'
        self.write(path, data)
        result = matrix.aggregate(self.root, revision, candidate=self.candidate)
        self.assertFalse(result['success'])
        self.assertTrue(any('summary disagrees' in error for error in result['infrastructureErrors']))

    def test_matrix_rejects_mixed_native_os(self):
        revision = self.fill_matrix()
        result = matrix.aggregate(self.root, revision, 'Windows', candidate=self.candidate)
        self.assertFalse(result['success'])
        self.assertTrue(any('wrong native OS' in error for error in result['infrastructureErrors']))

    def test_matrix_missing_duplicate_mixed_revision(self):
        import shutil
        revision = self.fill_matrix()
        lane = self.root / 'light-2.0'
        shutil.rmtree(lane)
        result = matrix.aggregate(self.root, revision, candidate=self.candidate)
        self.assertFalse(result['success'])
        self.assertEqual('NOT_RUN', result['status'])
        shutil.copytree(self.root / 'dark-2.0', lane)
        result = matrix.aggregate(self.root, revision, candidate=self.candidate)
        self.assertTrue(any('duplicate profile' in error for error in result['infrastructureErrors']))
        path = lane / 'summary.json'
        summary = json.loads(path.read_text())
        path.write_text(json.dumps(dict(summary, revision='b' * 40)))
        result = matrix.aggregate(self.root, revision, candidate=self.candidate)
        self.assertFalse(result['success'])
        self.assertTrue(any('wrong revision' in error for error in result['infrastructureErrors']))

    def test_native_complete_and_skipped(self):
        directory = self.root / 'native-xml'
        directory.mkdir()
        suite = ET.Element('testsuite')
        for id in report.NATIVE_CASES:
            classname = 'fixture.GoMixedNativeAuditTest' if id == 'testMixedProjectGuardLeavesNativeModuleModel' else 'fixture.GoNativeAuditTest'
            ET.SubElement(suite, 'testcase', name=id, classname=classname, time='0.1')
        ET.ElementTree(suite).write(directory / 'TEST-fixture.xml')
        self.write('native-runner.json', {'exitCode': 0})
        self.assertTrue(self.evaluate('native')['success'])
        ET.SubElement(suite[0], 'skipped')
        ET.ElementTree(suite).write(directory / 'TEST-fixture.xml')
        result = self.evaluate('native')
        self.assertFalse(result['success'])
        self.assertEqual(1, result['notRun'])

    def test_native_no_results_not_pass(self):
        self.write('native-runner.json', {'exitCode': 0})
        self.assertFalse(self.evaluate('native')['success'])


class LauncherTests(unittest.TestCase):
    def test_lint_ci_isolates_the_additional_launch(self):
        for suite in ('all', 'integration', 'ui'):
            argv = ['run_ide.py', '--lint-ci', '--sdk', 'sdk', '--plugin', 'product', '--companion', 'companion',
                    '--report', 'report', '--suite', suite]
            with patch('sys.argv', argv), patch('platform.system', return_value='Linux'), \
                    patch.object(run_ide, 'run', side_effect=[0, 1]) as run:
                self.assertEqual(int(suite != 'integration'), run_ide.main())
                self.assertEqual(1 if suite == 'integration' else 2, run.call_count)
                if suite != 'integration':
                    extra = run.call_args.args[0]
                    self.assertTrue(extra.without_problems)
                    self.assertEqual('ui', extra.suite)
                    self.assertEqual(Path('report/without-problems'), extra.report)

    def test_linux_workflow_timeout_is_accepted_by_runner(self):
        workflow = Path(__file__).resolve().parents[2] / '.github/workflows/integration-tests.yml'
        args = workflow.read_text(encoding='utf-8').split()
        timeout = args[args.index('--timeout') + 1]
        argv = ['run_ide.py', '--sdk', 'sdk', '--plugin', 'product', '--companion', 'companion',
                '--report', 'report', '--timeout', timeout]
        with patch('sys.argv', argv), patch('platform.system', return_value='Linux'), patch.object(run_ide, 'run') as run:
            run_ide.main()
            self.assertEqual(run.call_args.args[0].timeout, int(timeout))

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)

    def tearDown(self):
        self.temp.cleanup()

    def fake_plugin(self, id, archive, folder='test', extra=None):
        jar = BytesIO()
        with zipfile.ZipFile(jar, 'w') as stream:
            stream.writestr('META-INF/plugin.xml', f'<idea-plugin><id>{id}</id></idea-plugin>')
        with zipfile.ZipFile(archive, 'w') as stream:
            stream.writestr(f'{folder}/lib/test.jar', jar.getvalue())
            if extra:
                stream.writestr(extra, 'bad')

    def test_descriptor_and_archive_validation(self):
        archive = self.root / 'plugin.zip'
        self.fake_plugin(run_ide.PLUGIN, archive)
        target = self.root / 'plugins'
        target.mkdir()
        folder = run_ide.install_plugin(archive, target, run_ide.PLUGIN)
        self.assertTrue((folder / 'lib/test.jar').is_file())
        with self.assertRaises(ValueError):
            run_ide.install_plugin(archive, target, run_ide.PLUGIN)

    def test_zip_traversal_and_wrong_id(self):
        archive = self.root / 'plugin.zip'
        self.fake_plugin(run_ide.PLUGIN, archive, extra='../outside')
        with self.assertRaises(ValueError):
            run_ide.install_plugin(archive, self.root / 'plugins', run_ide.PLUGIN)
        self.assertFalse((self.root / 'outside').exists())
        self.fake_plugin(run_ide.COMPANION, archive)
        with self.assertRaises(ValueError):
            run_ide.install_plugin(archive, self.root / 'plugins', run_ide.PLUGIN)

    def test_launcher_exact_build_and_architecture(self):
        sdk = self.root / 'sdk'
        (sdk / 'bin').mkdir(parents=True)
        (sdk / 'jbr/bin').mkdir(parents=True)
        for p in ('bin/idea.sh', 'bin/idea.vmoptions', 'jbr/bin/java'):
            (sdk / p).touch()
        info = {'productCode': 'IC', 'buildNumber': run_ide.BUILD,
                'launch': [{'os': 'Linux', 'arch': platform.machine(), 'launcherPath': 'bin/idea.sh',
                            'vmOptionsFilePath': 'bin/idea.vmoptions', 'javaExecutablePath': 'jbr/bin/java'}]}
        (sdk / 'product-info.json').write_text(json.dumps(info))
        self.assertEqual(sdk / 'bin/idea.sh', run_ide.select_launcher(sdk)[0])
        info['buildNumber'] = 'wrong'
        (sdk / 'product-info.json').write_text(json.dumps(info))
        with self.assertRaises(ValueError):
            run_ide.select_launcher(sdk)

    def test_native_launcher_metadata_windows_and_mac(self):
        for system, os_name, root_path, files in (
                ('Windows', 'Windows', 'win', ('bin/idea64.exe', 'bin/idea64.exe.vmoptions', 'jbr/bin/java.exe')),
                ('Darwin', 'mac', 'Mac.app/Contents/Resources', ('../MacOS/idea', '../bin/idea.vmoptions', '../jbr/Contents/Home/bin/java'))):
            metadata = self.root / root_path
            metadata.mkdir(parents=True)
            for path in files:
                file = (metadata / path).resolve(); file.parent.mkdir(parents=True, exist_ok=True); file.touch()
            info = {'productCode': 'IC', 'buildNumber': run_ide.BUILD,
                    'launch': [{'os': os_name, 'arch': 'aarch64' if system == 'Darwin' else 'amd64',
                                'launcherPath': files[0], 'vmOptionsFilePath': files[1], 'javaExecutablePath': files[2]}]}
            (metadata / 'product-info.json').write_text(json.dumps(info))
            sdk = self.root / ('Mac.app' if system == 'Darwin' else 'win')
            with patch.object(run_ide.platform, 'system', return_value=system), patch.object(run_ide.platform, 'machine', return_value='arm64' if system == 'Darwin' else 'AMD64'):
                self.assertEqual((metadata / files[0]).resolve(), run_ide.select_launcher(sdk)[0])
                info['launch'][0]['launcherPath'] = str(self.root / 'outside.exe')
                (self.root / 'outside.exe').touch()
                (metadata / 'product-info.json').write_text(json.dumps(info))
                with self.assertRaises(ValueError):
                    run_ide.select_launcher(sdk)

    def test_native_windows_archive_path_traversal(self):
        archive = self.root / 'sdk.zip'
        dest = self.root / 'sdk'; dest.mkdir()
        with zipfile.ZipFile(archive, 'w') as stream:
            stream.writestr('../outside.exe', 'bad')
        with self.assertRaises(ValueError):
            native_sdk.extract_windows(archive, dest)
        self.assertFalse((self.root / 'outside.exe').exists())
        with zipfile.ZipFile(archive, 'w') as stream:
            stream.writestr('sdk/product-info.json', '{}')
        self.assertEqual(dest / 'sdk', native_sdk.extract_windows(archive, dest))

    def test_native_sdk_cache_requires_exact_digest(self):
        import hashlib
        archive = self.root / 'cached-native-sdk.zip'
        sha = hashlib.sha256(b'archive').hexdigest()
        self.assertFalse(native_sdk.matches_digest(archive, sha))
        archive.write_bytes(b'archive')
        self.assertTrue(native_sdk.matches_digest(archive, sha.upper()))
        archive.write_bytes(b'corrupt')
        self.assertFalse(native_sdk.matches_digest(archive, sha))

    def test_native_sdk_requires_https_and_checksum(self):
        for url, sha in (('http://example.invalid/sdk.zip', 'a'*64), ('https://example.invalid/sdk.zip', 'wrong')):
            with self.assertRaises(ValueError):
                native_sdk.download(url, sha, self.root / 'download.zip')

    def test_changed_zip_rejected_before_installation(self):
        product = self.root / 'product.zip'
        self.fake_plugin(run_ide.PLUGIN, product, folder='product')
        expected = hashlib.sha256(product.read_bytes()).hexdigest()
        product.write_bytes(product.read_bytes() + b'new bytes')
        with patch.dict(os.environ, GITHUB_SHA='a'*40, BUILD_RUN_ID='123', BUILD_ARTIFACT_ID='42', PLUGIN_SHA256=expected):
            with self.assertRaisesRegex(ValueError, 'pluginSha256 mismatch'):
                run_ide.go_candidate.installation(product, self.root)
        self.assertEqual(report.json_file(self.root / 'go-candidate.json')['pluginSha256'],
                         hashlib.sha256(product.read_bytes()).hexdigest())

    def test_noninteractive_properties_are_isolated(self):
        sdk = self.root / 'sdk'
        sdk.mkdir()
        vendor_vm = sdk / 'vendor.vmoptions'
        vendor_vm.write_text('-Xmx2048m\n-Djb.consents.confirmation.enabled=true\n')
        profile = self.root / 'profile'
        profile.mkdir()
        product = self.root / 'product.zip'
        companion = self.root / 'companion.zip'
        self.fake_plugin(run_ide.PLUGIN, product, folder='product')
        self.fake_plugin(run_ide.COMPANION, companion, folder='companion')
        with patch.object(run_ide, 'select_launcher', return_value=(sdk / 'launcher', vendor_vm, sdk / 'jbr/bin/java')), \
                patch.dict(os.environ, {'DISPLAY': ':99', 'GITHUB_TOKEN': 'not-for-IDE', 'GO_ACCEPTANCE_SECONDARY_HOME': '/ci/go/1.26.0',
                                      'GO_ACCEPTANCE_EXACT_HOME': '/ci/go/1.26.12'}):
            os.environ.update(GITHUB_SHA='a'*40, BUILD_RUN_ID='123', BUILD_ARTIFACT_ID='42',
                              PLUGIN_SHA256=hashlib.sha256(product.read_bytes()).hexdigest())
            _, env, project = run_ide.prepare(profile, sdk, product, companion, 'all', '1.0', profile)
            self.assertEqual(report.json_file(profile / 'go-candidate.json'), run_ide.go_candidate.requested())
        self.assertIn('idea.log.debug.categories=#com.intellij.codeInsight.actions.ReformatCodeProcessor,',
                      (profile / 'idea.properties').read_text())
        policy = 'jb.consents.confirmation.enabled=false'
        self.assertIn(policy, (profile / 'idea.properties').read_text())
        self.assertIn('-D' + policy, (profile / 'acceptance.vmoptions').read_text().splitlines())
        self.assertIn('"-D' + policy + '"', env['JAVA_TOOL_OPTIONS'])
        self.assertNotIn('-Djb.consents.confirmation.enabled=true', (profile / 'acceptance.vmoptions').read_text())
        self.assertNotIn('jb.privacy.policy.text=', env['JAVA_TOOL_OPTIONS'])
        self.assertNotIn('jb.privacy.policy.text=', (profile / 'idea.properties').read_text())
        self.assertEqual('-Xmx2048m\n-Djb.consents.confirmation.enabled=true\n', vendor_vm.read_text())
        self.assertEqual(str(profile / 'xdg-runtime'), env['XDG_RUNTIME_DIR'])
        self.assertEqual(str(profile / 'go-env'), env['GOENV'])
        self.assertEqual(0o700, stat.S_IMODE((profile / 'xdg-runtime').stat().st_mode))
        self.assertNotIn('GITHUB_TOKEN', env)
        self.assertEqual('/ci/go/1.26.0', env['GO_ACCEPTANCE_SECONDARY_HOME'])
        self.assertEqual('/ci/go/1.26.12', env['GO_ACCEPTANCE_EXACT_HOME'])
        self.assertNotIn('idea.trust.all.projects', env['JAVA_TOOL_OPTIONS'])
        self.assertEqual(profile / 'project', project)
        import xml.etree.ElementTree as ET
        trust = ET.parse(profile / 'config/options/trusted-paths.xml')
        expected = {str(project), str(profile / 'r28-external-demand'), str(profile / 'r28-external-extra'), str(profile / 'save-probe'),
                    str(profile / 'navigation-probe')}
        self.assertEqual(expected, {e.attrib['key'] for e in trust.findall('.//map/entry')})
        self.assertEqual(expected, {e.attrib['value'] for e in trust.findall('.//list/option')})

    def test_agreement_agent_is_explicit_and_build_pinned(self):
        agent = self.root / 'agent with spaces.jar'
        with zipfile.ZipFile(agent, 'w') as stream:
            stream.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\nPremain-Class: GoAcceptanceAgreement\r\n\r\n')
        for approval in ('', run_ide.BUILD):
            env = {'JAVA_TOOL_OPTIONS': '"-Dexisting=1"'}
            run_ide.configure_agreement_agent(env, agent, approval)
            self.assertIn(f'"-javaagent:{agent}"', env['JAVA_TOOL_OPTIONS'])
            self.assertIn(f'"-Dgo.acceptance.agreement.build={approval}"', env['JAVA_TOOL_OPTIONS'])
        with self.assertRaises(ValueError):
            run_ide.configure_agreement_agent({'JAVA_TOOL_OPTIONS': ''}, agent, 'true')
        with zipfile.ZipFile(agent, 'w') as stream:
            stream.writestr('META-INF/MANIFEST.MF', 'Premain-Class: Other\n')
        with self.assertRaises(ValueError):
            run_ide.configure_agreement_agent({'JAVA_TOOL_OPTIONS': ''}, agent, run_ide.BUILD)

    def test_agreement_blocker_is_not_startup_success(self):
        destination = self.root / 'results'
        args = Namespace(report=destination, sdk=self.root, plugin=self.root, companion=self.root,
                         suite='all', scale='1.0', timeout=1500)
        def prepare(root, *unused):
            (root / 'report').mkdir()
            (root / 'report/agreement-blocked.txt').write_text('Explicit authorization required')
            return root / 'launcher', {}, root / 'project'
        process = Mock(pid=1234)
        with patch.dict(os.environ, {'RUNNER_TEMP': str(self.root)}), \
                patch.object(run_ide, 'prepare', side_effect=prepare), \
                patch.object(run_ide.subprocess, 'Popen', return_value=process), \
                patch.object(run_ide, 'failure_evidence') as evidence, \
                patch.object(run_ide, 'terminate_group') as terminate:
            self.assertEqual(1, run_ide.run(args))
        data = json.loads((destination / 'runner.json').read_text())
        self.assertFalse(data['startupSeen'])
        self.assertEqual('Explicit authorization required', data['error'])
        evidence.assert_called_once()
        terminate.assert_called_once_with(process)

    def test_startup_marker_validates_run_and_phase(self):
        (self.root / 'report').mkdir()
        self.assertFalse(run_ide.startup_received(self.root, 'all'))
        marker = self.root / 'report/started.json'
        for data in ({'runId': 'stale', 'suite': 'all', 'phase': 'project-activity'},
                     {'runId': self.root.name, 'suite': 'ui', 'phase': 'project-activity'},
                     {'runId': self.root.name, 'suite': 'all', 'phase': 'wrong'}):
            marker.write_text(json.dumps(data))
            with self.assertRaises(ValueError):
                run_ide.startup_received(self.root, 'all')
        marker.write_text(json.dumps({'runId': self.root.name, 'suite': 'all', 'phase': 'project-activity'}))
        self.assertTrue(run_ide.startup_received(self.root, 'all'))

    def test_startup_timeout_is_distinct_from_suite_timeout(self):
        destination = self.root / 'results'
        args = Namespace(report=destination, sdk=self.root, plugin=self.root, companion=self.root,
                         suite='all', scale='1.0', timeout=1500)
        def prepare(root, *unused):
            (root / 'report').mkdir()
            return root / 'launcher', {}, root / 'project'
        process = Mock(pid=1234)
        with patch.dict(os.environ, {'RUNNER_TEMP': str(self.root)}), \
                patch.object(run_ide, 'prepare', side_effect=prepare), \
                patch.object(run_ide.subprocess, 'Popen', return_value=process), \
                patch.object(run_ide, 'failure_evidence') as evidence, \
                patch.object(run_ide, 'terminate_group') as terminate, \
                patch.object(run_ide.time, 'monotonic', side_effect=[0, 1, 182, 182, 183]):
            self.assertEqual(1, run_ide.run(args))
        data = json.loads((destination / 'runner.json').read_text())
        self.assertFalse(data['startupSeen'])
        self.assertIn('IDE startup timeout', data['error'])
        self.assertLess(data['seconds'], args.timeout)
        evidence.assert_called_once()
        terminate.assert_called_once_with(process)

    def test_runner_reports_completed_scenario_failure_separately(self):
        destination = self.root / 'results'
        args = Namespace(report=destination, sdk=self.root, plugin=self.root, companion=self.root,
                         suite='integration', scale='1.0', timeout=1500)
        def prepare(root, *unused):
            (root / 'report').mkdir()
            (root / 'report/started.json').write_text(json.dumps({'runId': root.name, 'suite': args.suite, 'phase': 'project-activity'}))
            (root / 'report/finished.json').write_text(json.dumps({'runId': root.name, 'suite': args.suite, 'failed': ['I09-before-launch']}))
            return root / 'launcher', {}, root / 'project'
        process = Mock(pid=1234)
        with patch.dict(os.environ, {'RUNNER_TEMP': str(self.root)}), \
                patch.object(run_ide, 'prepare', side_effect=prepare), \
                patch.object(run_ide.subprocess, 'Popen', return_value=process), \
                patch.object(run_ide, 'failure_evidence') as evidence, \
                patch.object(run_ide, 'terminate_group') as terminate:
            self.assertEqual(1, run_ide.run(args))
        data = json.loads((destination / 'runner.json').read_text())
        self.assertTrue(data['startupSeen'])
        self.assertIsNone(data['error'])
        self.assertEqual(['I09-before-launch'], data['scenarioFailures'])
        evidence.assert_called_once()
        terminate.assert_called_once_with(process)

    def test_progress_monitor_checks_real_checkpoint_and_idle_limits(self):
        report_dir = self.root / 'report'
        report_dir.mkdir()
        marker = report_dir / 'progress.json'
        case = 'I12-editor-formatting'
        data = dict(runId=self.root.name, suite='integration', id=case,
                    sequence=1, phase='wait', label='native formatting')
        marker.write_text(json.dumps(data))
        monitor = run_ide.ProgressMonitor(self.root, 'integration', 0)
        self.assertIsNone(monitor.poll(0))
        self.assertIsNone(monitor.poll(89))
        self.assertEqual('diagnostic', monitor.poll(90))
        self.assertIsNone(monitor.poll(91))
        self.assertEqual('timeout', monitor.poll(240))
        self.assertIn(case, monitor.description())
        marker.write_text(json.dumps(dict(data, sequence=2, phase='ready')))
        self.assertIsNone(monitor.poll(241))
        self.assertIsNone(monitor.poll(330))
        self.assertEqual('diagnostic', monitor.poll(331))
        marker.write_text(json.dumps(data))
        with self.assertRaises(ValueError):
            monitor.poll(332)

    def test_progress_marker_disappears_during_read_without_resetting_watchdog(self):
        report_dir = self.root / 'report'
        (report_dir / 'cases').mkdir(parents=True)
        marker = report_dir / 'progress.json'
        case = 'I12-editor-formatting'
        data = dict(runId=self.root.name, suite='integration', id=case,
                    sequence=1, phase='wait', label='formatting')
        monitor = run_ide.ProgressMonitor(self.root, 'integration', 0)
        self.assertIsNone(monitor.poll(0))  # Not published yet.
        marker.write_text(json.dumps(data))
        self.assertIsNone(monitor.poll(1))
        original_read = Path.read_text

        def missing_progress(path, *args, **kwargs):
            if path == marker:
                raise FileNotFoundError(path)
            return original_read(path, *args, **kwargs)

        # Simulate the old is_file/read_text race with a path which still
        # exists when inspected but cannot be opened during replacement.
        with patch.object(Path, 'read_text', missing_progress):
            self.assertEqual('diagnostic', monitor.poll(91))
            self.assertEqual('timeout', monitor.poll(241))
        self.assertEqual(1, monitor.sequence)
        self.assertEqual(1, monitor.last)
        self.assertEqual(case, monitor.active)
        marker.write_text(json.dumps(dict(data, sequence=2, phase='ready')))
        self.assertIsNone(monitor.poll(242))
        self.assertEqual(2, monitor.sequence)
        self.assertEqual(242, monitor.last)
        record = report_dir / 'cases' / f'{case}.json'
        record.write_text(json.dumps(dict(runId=self.root.name, id=case, status='PASS', seconds=1)))
        with patch.object(Path, 'read_text', missing_progress):
            self.assertIsNone(monitor.poll(243))
            self.assertIn(case, monitor.completed)
            self.assertEqual(243, monitor.last)
            self.assertEqual('timeout', monitor.poll(483))

    def test_progress_monitor_does_not_ignore_malformed_or_unreadable_marker(self):
        report_dir = self.root / 'report'
        report_dir.mkdir()
        marker = report_dir / 'progress.json'
        monitor = run_ide.ProgressMonitor(self.root, 'integration', 0)
        marker.write_text('{')
        with self.assertRaises(json.JSONDecodeError):
            monitor.poll(1)
        with patch.object(Path, 'read_text', side_effect=PermissionError('unreadable')):
            with self.assertRaises(PermissionError):
                monitor.poll(2)
        self.assertEqual(0, monitor.last)
        self.assertEqual(0, monitor.sequence)

    def test_progress_monitor_rejects_foreign_run_and_case(self):
        report_dir = self.root / 'report'
        report_dir.mkdir()
        marker = report_dir / 'progress.json'
        data = dict(runId=self.root.name, suite='integration', id='I12-editor-formatting',
                    sequence=1, phase='wait', label='formatting')
        for invalid in (dict(data, runId='previous-run'), dict(data, suite='ui'),
                        dict(data, id='U22-run-keyboard'), dict(data, sequence=True), dict(data, phase='heartbeat')):
            marker.write_text(json.dumps(invalid))
            monitor = run_ide.ProgressMonitor(self.root, 'integration', 0)
            with self.assertRaises(ValueError):
                monitor.poll(0)

    def test_progress_timeout_preserves_actual_failures_and_early_dump(self):
        destination = self.root / 'results'
        args = Namespace(report=destination, sdk=self.root, plugin=self.root, companion=self.root,
                         suite='integration', scale='1.0', timeout=1500)
        def prepare(root, *unused):
            report_dir = root / 'report'
            (report_dir / 'cases').mkdir(parents=True)
            (report_dir / 'started.json').write_text(json.dumps(dict(runId=root.name, suite='integration', phase='project-activity')))
            (report_dir / 'progress.json').write_text(json.dumps(dict(runId=root.name, suite='integration',
                id='I13-editor-imports', sequence=3, phase='wait', label='reconciled gopls')))
            (report_dir / 'cases/I12-editor-formatting.json').write_text(json.dumps(dict(runId=root.name,
                id='I12-editor-formatting', status='FAIL', seconds=1, error='fixture failure')))
            return root / 'launcher', {}, root / 'project'
        clock = [0]
        process = Mock(pid=1234)
        process.poll.return_value = None
        def sleep(seconds):
            clock[0] += 30
        with patch.dict(os.environ, {'RUNNER_TEMP': str(self.root)}), \
                patch.object(run_ide, 'prepare', side_effect=prepare), \
                patch.object(run_ide.subprocess, 'Popen', return_value=process), \
                patch.object(run_ide, 'failure_evidence') as evidence, \
                patch.object(run_ide, 'terminate_group') as terminate, \
                patch.object(run_ide.time, 'monotonic', side_effect=lambda: clock[0]), \
                patch.object(run_ide.time, 'sleep', side_effect=sleep):
            self.assertEqual(1, run_ide.run(args))
        data = json.loads((destination / 'runner.json').read_text())
        self.assertIn('IDE progress timeout', data['error'])
        self.assertIn('I13-editor-imports', data['error'])
        self.assertEqual(['I12-editor-formatting'], data['scenarioFailures'])
        self.assertEqual(240, data['seconds'])
        self.assertEqual(2, evidence.call_count)
        self.assertTrue(evidence.call_args_list[0].kwargs['tag'].startswith('idle-'))
        self.assertNotIn('tag', evidence.call_args_list[1].kwargs)
        terminate.assert_called_once_with(process)

    def test_harness_error_is_not_a_phantom_case_failure(self):
        destination = self.root / 'results'
        args = Namespace(report=destination, sdk=self.root, plugin=self.root, companion=self.root,
                         suite='integration', scale='1.0', timeout=1500)
        def prepare(root, *unused):
            report_dir = root / 'report'
            report_dir.mkdir()
            (report_dir / 'started.json').write_text(json.dumps(dict(runId=root.name, suite='integration', phase='project-activity')))
            (report_dir / 'finished.json').write_text(json.dumps(dict(runId=root.name, suite='integration', failed=['I12-editor-formatting'])))
            (report_dir / 'harness-error.json').write_text(json.dumps(dict(message='shared editor session unavailable')))
            return root / 'launcher', {}, root / 'project'
        process = Mock(pid=1234)
        with patch.dict(os.environ, {'RUNNER_TEMP': str(self.root)}), \
                patch.object(run_ide, 'prepare', side_effect=prepare), \
                patch.object(run_ide.subprocess, 'Popen', return_value=process), \
                patch.object(run_ide, 'failure_evidence'), \
                patch.object(run_ide, 'terminate_group'):
            self.assertEqual(1, run_ide.run(args))
        data = json.loads((destination / 'runner.json').read_text())
        self.assertIn('IDE harness exception', data['error'])
        self.assertEqual(['I12-editor-formatting'], data['scenarioFailures'])

    def test_fixture_is_fresh_and_has_no_go_dependencies(self):
        project = run_ide.make_fixture(self.root)
        self.assertFalse((project / '.idea').exists())
        self.assertIn('module example.invalid/acceptance', (project / 'go.mod').read_text())
        self.assertNotIn('require', (project / 'go.mod').read_text())
        self.assertTrue((self.root / 'fixture.marker').exists())
        self.assertEqual(ef.FORMAT_BEFORE, (project / 'r28_format.go').read_text())
        self.assertNotEqual(ef.FORMAT_BEFORE, ef.FORMAT_AFTER)


if __name__ == '__main__':
    unittest.main()
