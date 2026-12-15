"""Independent contracts for the R28-H.12 batch. No original-plan PASS inference."""
import json
import re
from f2_fixtures import restart_fixture, valid_restart
from h_fixtures import same, MAIN_DECLARATION

COMPILE = 'I40-compile-cancel-output-ownership'
TRUST = 'I41-native-trust-lifecycle'
ROOTS = 'I42-native-content-root-transitions'
HTTP = 'I43-local-http-diagnostics'
TREE = 'I44-native-test-result-tree'
PIDS = 'I45-native-lsp-process-identity'
DRAFT = 'U30-settings-concurrent-draft'
ALIASES = 'I46-local-replacement-aliases'
ORDER = 'I47-before-launch-order'
ALIAS_RUNS = ('aliased-a','aliased-b','restored-a','restored-b')
SCREENSHOTS = {
    COMPILE: ('helper-completed', 'seed-completed', 'blocked', 'overlap-completed', 'separate-completed', 'cancel-completed', 'rerun-completed', 'completed'),
    TRUST: ('untrusted', 'completed'), ROOTS: ('completed',), HTTP: ('warning', 'completed'),
    TREE: ('pass-tree', 'fail-tree', 'pass-completed', 'fail-completed', 'completed'),
    PIDS: ('completed',), DRAFT: ('conflict', 'completed'),
    ALIASES: tuple(p+'-completed' for p in ALIAS_RUNS)+('completed',), ORDER: ('forward-completed','reversed-completed','completed'),
}
COMPILE_PHASES = ('overlap', 'separate', 'cancel', 'rerun')
COMPILE_TRACES = ('helper', 'seed', 'overlap', 'separate', 'cancel', 'rerun')
ROOT_PHASES = ('discovered', 'attached', 'excluded', 'included', 'detached')
HTTP_PHASES = ('automatic-401', 'automatic-repeat', 'automatic-503', 'manual-503')
HANDLER = 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'


def root_phases():
    rows = []
    for i, (phase, attached, excluded) in enumerate(zip(ROOT_PHASES, (False, True, True, True, False), (False, False, True, False, False))):
        rows.append(dict(phase=phase, contexts=sorted(['project'] + (['r28-attached-root'] if attached else []) +
                    ([] if excluded else ['r28-excluded-root'])), content=sorted(['project'] + (['r28-attached-root'] if attached else [])),
                    excluded=excluded, events=i, projection='CURRENT'))
    return rows


def fixture(case):
    if case == COMPILE:
        return dict(seedSha='a'*64, phases=[dict(phase='overlap', exit=1, originalSha='a'*64, stagingCount=1),
            dict(phase='separate', exit=0, sha='b'*64, gateAlive=True, stagingCount=1),
            dict(phase='cancel', exit=1, pid=123, gateAlive=False, originalSha='a'*64, stagingCount=0, runtimeMarker=False),
            dict(phase='rerun', exit=0, sha='a'*64, stagingCount=0)])
    if case == TRUST:
        return dict(blocked=dict(trusted=False, refreshAllowed=False, pending=False, clients=0, events=['removed'], transitions=[], editorRetained=True),
                    restored=dict(trusted=True, refreshAllowed=True, clients=1, events=['removed','added'], status='RESOLVED', projection='CURRENT', editorRetained=True))
    if case == ROOTS:
        return dict(phases=root_phases(), filesPreserved=True)
    if case == HTTP:
        return dict(phases=[dict(phase=phase, http=code, cause='ACCESS' if code == 401 else 'HTTP', requests=i+1,
                    contexts=['r28-http-a','r28-http-b'], occurrences=[[dict(operation='PACKAGE_LIST',exit=1)], [dict(operation='MODULE_LIST',exit=1)]],
                    mainStatus='RESOLVED', status='PARTIAL', notice=f'Go resolution partial: HTTP {code}', sameNotice=i==1)
                    for i,(phase,code) in enumerate(zip(HTTP_PHASES,(401,401,503,503)))], expired=[True]*3, recovered='RESOLVED', remainingWarnings=0)
    if case == TREE:
        return dict(phases=[dict(phase=phase, exit=exit, console='com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView',
                    package='example.invalid/acceptance', test=test, subtest=sub, passed=exit==0, defect=exit!=0, packagePassed=exit==0, testPassed=exit==0, children=[1,1,0])
                    for phase,exit,test,sub in (('pass',0,'TestAcceptance','nested'),('fail',1,'TestR28TreeFailure','failure'))])
    if case == PIDS:
        return dict(oldPid=123, refreshPids=[123,123], newPid=456, oldAlive=False, newAlive=True, processCount=1,
                    nativeEvents=['removed','added'], restart=restart_fixture(MAIN_DECLARATION))
    if case == ALIASES:
        names=['r28-alias-a','r28-alias-b']
        return dict(phases=[dict(phase=phase,status='PARTIAL' if missing else 'RESOLVED',primary='RESOLVED',
                         libraryCount=0 if missing else 1,bindings=[] if missing else names,
                         contextStates=['FAILED','FAILED'] if missing else ['RESOLVED','RESOLVED'])
                         for phase,missing in (('aliased',False),('missing',True),('restored',False))],
                    executions=[dict(phase=phase,exit=0,marker='R28_LOCAL_FIRST' if phase.startswith('aliased') else 'R28_LOCAL_CHANGED') for phase in ALIAS_RUNS],samePhysical=True)
    if case == ORDER:
        return dict(phases=[dict(phase=phase,exit=0,order=order,enabled=2,disabled=1,parentMarker='GO_ACCEPTANCE_RUN')
                    for phase,order in (('forward',['A','B']),('reversed',['B','A']))])
    if case == DRAFT:
        return dict(rejection='Project configuration changed; reload before applying.', reopenedFlags='-v', autoSync=True, sameGraph=True, sameClient=True, reopenedModified=False)
    raise ValueError(case)


def nonzero(x):
    return type(x) is int and x != 0


def positive(x):
    return type(x) is int and x > 0


def digest(x):
    return isinstance(x,str) and re.fullmatch(r'[0-9a-f]{64}',x) is not None


def valid_evidence(case, proof):
    if case not in SCREENSHOTS or not isinstance(proof,dict):
        return False
    try:
        a = {k:v for k,v in proof.items() if k != 'runId'}
        e = fixture(case)
        if case == COMPILE:
            if not digest(a['seedSha']) or len(a['phases']) != 4:
                return False
            o,s,c,r = a['phases']
            if not (nonzero(o['exit']) and nonzero(c['exit']) and positive(c['pid']) and digest(s['sha']) and digest(r['sha']) and o['originalSha'] == c['originalSha'] == a['seedSha']):
                return False
            a = dict(a, seedSha=e['seedSha'], phases=[dict(o, exit=1, originalSha=e['seedSha']), dict(s, sha='b'*64),
                 dict(c, exit=1, pid=123, originalSha=e['seedSha']), dict(r, sha='a'*64)])
        elif case == ROOTS:
            rows=a['phases']
            if len(rows)!=5 or any(type(r['events']) is not int or r['events']<0 for r in rows) or any(x['events']>=y['events'] for x,y in zip(rows,rows[1:])):
                return False
            a=dict(a,phases=[dict(r,events=i) for i,r in enumerate(rows)])
        elif case == HTTP:
            rows=a['phases']
            if len(rows)!=4 or any(not positive(r['requests']) for r in rows) or any(x['requests']>=y['requests'] for x,y in zip(rows,rows[1:])):
                return False
            for row in rows:
                if (not isinstance(row['notice'],str) or not row['notice'].startswith('Go resolution partial:') or f"HTTP {row['http']}" not in row['notice']
                    or 'R28_HTTP_BODY_DO_NOT_PUBLISH_92' in row['notice'] or len(row['occurrences'])!=2
                    or any(not isinstance(group,list) or not group or any(not nonzero(item['exit']) or item['operation'] not in ('ENV','WORK_EDIT','MODULE_LIST','PACKAGE_LIST','LIST','OTHER') for item in group) for group in row['occurrences'])):
                    return False
            a=dict(a,phases=[dict(r,requests=i+1,notice=e['phases'][i]['notice'],occurrences=e['phases'][i]['occurrences']) for i,r in enumerate(rows)])
        elif case == TREE:
            if any(not isinstance(r['console'],str) or 'SMTRunnerConsoleView' not in r['console'] for r in a['phases']):
                return False
            a=dict(a,phases=[dict(r,console=e['phases'][0]['console']) for r in a['phases']])
        elif case == ALIASES:
            if len(a['phases'])!=3:
                return False
            missing=a['phases'][1]
            if (not isinstance(missing['contextStates'],list) or len(missing['contextStates'])!=2 or
                any(v not in ('FAILED','STALE','PARTIAL') for v in missing['contextStates']) or
                type(missing['libraryCount']) is not int or missing['libraryCount'] not in (0,1) or
                not isinstance(missing['bindings'],list) or len(set(missing['bindings']))!=len(missing['bindings']) or
                any(x not in ('r28-alias-a','r28-alias-b') for x in missing['bindings']) or
                (missing['libraryCount']==0)!=(missing['bindings']==[])):
                return False
            a=dict(a,phases=[a['phases'][0],dict(missing,contextStates=['FAILED','FAILED'],libraryCount=0,bindings=[]),a['phases'][2]])
        elif case == PIDS:
            old,new=a['oldPid'],a['newPid']
            if not (positive(old) and positive(new) and old!=new and same(a['refreshPids'],[old,old]) and valid_restart(a['restart'],MAIN_DECLARATION,len('value'))):
                return False
            a=dict(a,oldPid=123,newPid=456,refreshPids=[123,123],restart=e['restart'])
        return same(a,e)
    except (TypeError, KeyError, ValueError, IndexError, AttributeError):
        return False


def execution_fixture(case, phase, proof, run_id):
    if case==COMPILE:
        exit=next((x['exit'] for x in proof['phases'] if x['phase']==phase),0)
        return dict(runId=run_id, kind='BUILD', buildOnly=phase!='cancel', exitCode=exit, handler=HANDLER,
                    executionMarkerPresent=False, beforeLaunchRequested=False,
                    consolePrefix='Another Go execution owns an overlapping output path' if phase=='overlap' else '')
    if case==TREE:
        return dict(runId=run_id,kind='TEST',buildOnly=False,exitCode=0 if phase=='pass' else 1,handler=HANDLER,
                    beforeLaunchRequested=False,executionMarkerPresent=phase=='pass',consolePrefix='')
    if case==ALIASES:
        row=next(x for x in proof['executions'] if x['phase']==phase)
        return dict(runId=run_id,kind='BUILD',buildOnly=False,exitCode=0,handler=HANDLER,beforeLaunchRequested=False,executionMarkerPresent=False,consolePrefix=row['marker'])
    if case==ORDER:
        return dict(runId=run_id,kind='BUILD',buildOnly=False,exitCode=0,handler=HANDLER,beforeLaunchRequested=True,executionMarkerPresent=True,consolePrefix='')
    raise ValueError(case)


def trace_phases(case):
    return COMPILE_TRACES if case==COMPILE else ('pass','fail') if case==TREE else ALIAS_RUNS if case==ALIASES else ('forward','reversed') if case==ORDER else ()


def order_trace(row, run_id):
    return dict(runId=run_id, actual=row['order'], expected=row['order'], taskEnabled=[True,False,True],
                exit=row['exit'], parentMarker=row['parentMarker'])


def valid_execution_traces(case, proof, directory, run_id):
    try:
        for phase in trace_phases(case):
            trace=json.loads((directory / f'{case}-{phase}.json').read_text(encoding='utf-8'))
            expected=execution_fixture(case,phase,proof,run_id)
            if any(not same(trace.get(k),v) for k,v in expected.items() if k!='consolePrefix'):
                return False
            if not isinstance(trace.get('consolePrefix'),str) or expected['consolePrefix'] not in trace['consolePrefix']:
                return False
        if case==ORDER:
            for row in proof['phases']:
                trace=json.loads((directory / f"{case}-{row['phase']}-order.json").read_text(encoding='utf-8'))
                if not same(trace, order_trace(row, run_id)):
                    return False
        if case==PIDS:
            for phase, key in (('initial', 'oldPid'), ('restarted', 'newPid')):
                trace=json.loads((directory / f'{case}-{phase}-processes.json').read_text(encoding='utf-8'))
                rows=trace.get('servePids')
                if trace.get('runId')!=run_id or not positive(trace.get('idePid')) or not isinstance(rows,list) or len(rows)!=1:
                    return False
                row=rows[0]
                if not same(row.get('pid'),proof[key]) or type(row.get('descendant')) is not bool or type(row.get('parent')) is not int:
                    return False
        if case==ALIASES:
            for row in proof['phases']:
                trace=json.loads((directory / f"{case}-{row['phase']}-observed.json").read_text(encoding='utf-8'))
                if not same(trace,dict(runId=run_id,observation=row)):
                    return False
        return True
    except (OSError,ValueError,TypeError,KeyError,AttributeError):
        return False
