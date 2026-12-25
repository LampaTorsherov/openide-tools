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
import run_ide
import matrix
import final_r28
import editor_fixtures as ef
import project_fixtures as pf
import run_fixtures as rf
import focus_fixtures as ff
import native_sdk
import r28_coverage as rc
import r28_fixtures as rff
import f2_fixtures as f2
import h_fixtures as hf
import batch_fixtures as batch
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

    def fill_ide(self, suite='integration'):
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
                for i in range(count):
                    self.write(f'geometry/{id}-{i}.json', {'fixture': True})
                    (self.root / f'screenshots/{id}-{i}.png').write_bytes(b'test-only')
        (self.root / 'execution-traces').mkdir(exist_ok=True)
        (self.root / 'screenshots').mkdir(exist_ok=True)
        for id, paths in report.REQUIRED_EVIDENCE.items():
            if id in report.expected_cases(suite):
                for path in paths:
                    if path.endswith('navigation.json'):
                        self.write(path, {'runId': 'fixture-run', 'declarationOffset': 10, 'actualOffset': 12})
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
                                         signature='func r28HoverTarget() int', usageLensesBeforeHover=['1 usage', '0 usages'],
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
                            proof = dict(baselineTree=tree, afterCancel=tree, baselineProjects=1, baselineSdks=0,
                                         plans={name: dict(message=message, tree=tree, projects=1, sdks=0)
                                                for name, message in pf.REJECTIONS.items()})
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
                        self.write(path, dict(self.run_fixture_evidence(id), runId='fixture-run'))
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
                        self.write(path, dict(runId='fixture-run', cancelPreserved=True, restored=True,
                            edits=['diagnosticsTrigger=Save', 'diagnosticsDelay=250ms', 'analysisProgressReporting=Off',
                                   'annotations.escape=Off', 'usePlaceholders=On'],
                            before=dict(assign='Warning', unreachable='Warning'), after=dict(unreachable='Warning')))
                    elif id == report.PROJECT_ANALYZERS and path.endswith('-layers.json'):
                        self.write(path, dict(runId='fixture-run', severity='Warning', cancelPreserved=True, restored=True,
                            families={'Go Analysis': 46, 'Modernize': 30, 'gopls': 17, 'Staticcheck': 155},
                            rows=['S1002/On/On/Application', 'S1002/Inherit/On/Application',
                                  'SA4000/Inherit/Off/Application · Staticcheck', 'SA4000/Inherit/On/Project · Staticcheck',
                                  'S1002/Inherit/On/Application', 'S1002/Off/Off/Project', 'SA4000/On/On/Project',
                                  'SA4000/On/On/Project', 'SA4000/Inherit/Off/Application · Staticcheck']))
                    elif id == report.ANALYZERS and path.endswith('-analyzers.json'):
                        self.write(path, dict(runId='fixture-run', count=248, filtered=5, applied=True,
                                              states=['Off', 'On', 'Inherit', 'On', 'Off', 'On'], cancelPreserved=True, restored=True))
                    elif id in opt.SHOTS and path.endswith('-opt.json'):
                        self.write(path, self.opt_fixture(id))
                    elif id in tf.SHOTS and path.endswith('-trace.json'):
                        self.write(path, self.trace_fixture(id))
                    elif path.endswith('-pprof.json'):
                        self.write(path, dict(runId='fixture-run', metrics=report.PROFILE_METRICS, childExited=True,
                                              views=dict(costs=[0, 1], recursiveFrames=4, expectedLine=24, actualLine=24),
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

    def test_lint_save_evidence(self):
        import hashlib
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.LINT_SAVE}-save.json'
        skipped = report.json_file(path)
        self.assertTrue(report.valid_lint_save(skipped, self.root))
        self.assertFalse(report.valid_lint_save(dict(skipped, runs=1), self.root))
        live = dict(skipped, live='diagnostic-only', arguments=['run', '--config=<path>', '--output.json.path=<path>',
                    '--path-mode=abs', '--fix=false', '.'], version='2.0', runs=1, dirtySkipped=True, manualPriority=True, pendingCanceled=True,
                    expected=[2, 4], observed=[2, 4])
        for key in ('results', 'preview'):
            if key == 'preview':
                live.update(live='preview-cancel-apply-recheck-undo', rechecked=2)
            live[key] = hashlib.sha256(key.encode()).hexdigest()
            self.assertFalse(report.valid_lint_save(live, self.root))
            (self.root / 'screenshots' / f'{report.LINT_SAVE}-{key}-observed.png').write_bytes(key.encode())
            self.write(path, live)
            self.assertFalse(report.read_ide(self.root, 'ui')[1])
        for bad in (dict(runs=True), dict(observed=[2, 5]), dict(arguments=['run', '--fix']), dict(version='/tmp'),
                    dict(manualPriority=False), dict(pendingCanceled=False), dict(rechecked=3), dict(results=live['preview']), dict(dirtySkipped=1)):
            self.assertFalse(report.valid_lint_save(dict(live, **bad), self.root))

    def test_lint_settings_report(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.LINT_SETTINGS}-lint.json'
        proof = report.json_file(path)
        self.assertTrue(report.valid_lint_settings(proof))
        self.assertTrue(report.valid_lint_settings(dict(proof, live='skipped-unsupported')))
        for bad in (dict(missingDisabled=False), dict(live='pass'), dict(restored=1), dict(reopened='FILE')):
            self.assertFalse(report.valid_lint_settings(dict(proof, **bad)))
        self.write(path, dict(proof, live='errcheck-editor-problems-reopen-stale-clean'))
        for view in ('results', 'workspace'):
            self.assertTrue(any(report.LINT_SETTINGS in err for err in report.read_ide(self.root, 'ui')[1]))
            (self.root / 'screenshots' / f'{report.LINT_SETTINGS}-{view}.png').write_bytes(b'fixture')
        self.assertFalse(report.read_ide(self.root, 'ui')[1])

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

    def test_project_analyzer_report(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.PROJECT_ANALYZERS}-layers.json'
        proof = report.json_file(path)
        self.assertTrue(report.valid_analyzer_layers(proof))
        for bad in (dict(families={}), dict(families=dict(proof['families'], gopls=True)),
                    dict(families=dict(proof['families'], Staticcheck=4096)), dict(severity='Error'),
                    dict(rows=proof['rows'][:-1]), dict(restored=False), dict(cancelPreserved=1), dict(extra=1)):
            self.assertFalse(report.valid_analyzer_layers(dict(proof, **bad)))
        self.write(path, dict(proof, severity='Hint'))
        self.assertTrue(any(report.PROJECT_ANALYZERS in err for err in report.read_ide(self.root, 'ui')[1]))

    def test_analyzer_report(self):
        self.fill_ide('ui')
        path = self.root / 'execution-traces' / f'{report.ANALYZERS}-analyzers.json'
        proof = report.json_file(path)
        self.assertTrue(report.valid_analyzers(proof))
        for bad in (dict(filtered=True), dict(count=5), dict(states=[]), dict(applied=False),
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
                lambda d: d['navigations'][0].update(target=d['navigations'][1]['target']),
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
                           ('fileCoverage', False), ('rejectsFileDebug', False), ('unsupportedControls', ['PTY']),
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
        for key, wrong in [('required', '1.27.5'), ('exitCodes', [0]), ('local', False)]:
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

    def test_stale_case_and_missing_ui_evidence_do_not_pass(self):
        self.fill_ide('all')
        self.write('cases/I05-build.json', {'runId': 'stale', 'id': 'I05-build', 'status': 'PASS', 'seconds': 1})
        (self.root / 'screenshots/U02-project-structure-0.png').unlink()
        outcome = self.evaluate('all')
        self.assertFalse(outcome['success'])
        self.assertEqual(1, outcome['notRun'])
        self.assertTrue(any('incomplete geometry' in error for error in outcome['infrastructureErrors']))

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
        damaged = json.loads(json.dumps(data))
        damaged['observations'][1]['actualOffset'] = damaged['observations'][1]['sourceOffset']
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
        revision = 'a' * 40
        for theme, scale in matrix.PROFILES:
            lane = root / f'{theme}-{scale}'
            try:
                self.root = lane
                (lane / 'cases').mkdir(parents=True)
                self.fill_ide('all')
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

    def test_complete_matrix_validates_raw_evidence(self):
        revision = self.fill_matrix()
        result = matrix.aggregate(self.root, revision)
        self.assertTrue(result['success'])
        self.assertEqual(6 * len(report.expected_cases('all')), result['pass'])
        self.assertFalse(result['r28ReleaseAccepted'])
        self.assertEqual(0, result['r28OriginalPass'])
        self.assertEqual(92, sum(result['r28PlanCounts'].values()))
        (self.root / 'dark-2.0' / 'screenshots/I11-editor-completion-lookup.png').unlink()
        result = matrix.aggregate(self.root, revision)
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

        build = run('build', 1, final_r28.BUILD_JOBS)
        for name in ('plugin-build-reports/build-gradle.log',
                     'host-reports-ubuntu-latest-go1.27.5/host-gradle.log',
                     'host-reports-windows-latest-go1.27.5/host-gradle.log'):
            path = build / name
            path.parent.mkdir()
            path.write_text('fixture build log')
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
        result = matrix.aggregate(gui, revision, jobs_result='success')
        self.assertTrue(result['success'])
        self.assertFalse(matrix.aggregate(gui, revision, jobs_result='failure')['success'])
        (gui / 'go-matrix-report').mkdir()
        summary = gui / 'go-matrix-report/matrix-summary.json'
        self.write(summary, result)
        with patch.object(final_r28, 'check_log') as checked:
            final = final_r28.reconcile(root, revision)
            self.assertTrue(final['success'], final['errors'])
            self.assertEqual(766, final['validatedPass'])
            self.assertEqual(3, checked.call_count)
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
        result = matrix.aggregate(self.root, revision)
        self.assertFalse(result['success'])
        self.assertTrue(any('summary disagrees' in error for error in result['infrastructureErrors']))

    def test_matrix_rejects_mixed_native_os(self):
        revision = self.fill_matrix()
        result = matrix.aggregate(self.root, revision, 'Windows')
        self.assertFalse(result['success'])
        self.assertTrue(any('wrong native OS' in error for error in result['infrastructureErrors']))

    def test_matrix_missing_duplicate_mixed_revision(self):
        import shutil
        revision = self.fill_matrix()
        lane = self.root / 'light-2.0'
        shutil.rmtree(lane)
        result = matrix.aggregate(self.root, revision)
        self.assertFalse(result['success'])
        self.assertEqual('NOT_RUN', result['status'])
        shutil.copytree(self.root / 'dark-2.0', lane)
        result = matrix.aggregate(self.root, revision)
        self.assertTrue(any('duplicate profile' in error for error in result['infrastructureErrors']))
        path = lane / 'summary.json'
        summary = json.loads(path.read_text())
        path.write_text(json.dumps(dict(summary, revision='b' * 40)))
        result = matrix.aggregate(self.root, revision)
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
                patch.dict(os.environ, {'DISPLAY': ':99', 'GITHUB_TOKEN': 'not-for-IDE', 'GO_ACCEPTANCE_SECONDARY_HOME': '/ci/go/1.26.0'}):
            _, env, project = run_ide.prepare(profile, sdk, product, companion, 'all', '1.0')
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
        self.assertNotIn('idea.trust.all.projects', env['JAVA_TOOL_OPTIONS'])
        self.assertEqual(profile / 'project', project)
        import xml.etree.ElementTree as ET
        trust = ET.parse(profile / 'config/options/trusted-paths.xml')
        expected = {str(project), str(profile / 'r28-external-demand'), str(profile / 'r28-external-extra')}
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
