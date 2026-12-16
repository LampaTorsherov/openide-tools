"""Independent evidence contracts for Project & Execution acceptance."""
import json
import uuid
from h_fixtures import same
from h14_fixtures import norm, HANDLER

FLAGS = 'I56-native-goenv-build-test-flags'
CANCEL = 'I57-before-launch-cancel'
SDK = 'U35-sdk-disk-chooser'
ENV = 'U36-project-semantic-and-local-environment'
TASK = 'U37-before-launch-task-editor'
FLAG_PHASES = [('goenv','TOOL','-ldflags=-X=main.r28Value=fromgoenv'),
               ('run-env','TOOL','-ldflags=-X=main.r28Value=fromrunenv'),
               ('build','BUILD','R28_FLAGS_VALUE=fromproject'),
               ('test','TEST','R28_FLAGS_COVERAGE=set'),
               ('goenv-restored','TOOL','-ldflags=-X=main.r28Value=fromgoenv')]
BUILD_FLAGS = ['-ldflags=-X=main.r28Value=fromproject','-cover']
KEYS = ['R28_H15_PRIVATE','GO_R28_EMPTY','GO_R28_DROP']
SCREENSHOTS = {
    FLAGS: tuple(p[0]+'-completed' for p in FLAG_PHASES)+('completed',),
    CANCEL: ('running','completed'),
    SDK: ('chooser-cancel','draft-cancel-chooser','draft-cancel-staged','draft-apply-chooser','draft-apply-staged','reopened','completed'),
    ENV: ('draft','masked','cancel','completed'),
    TASK: ('apply','cancel','execute-completed','completed'),
}

def intents(package):
    return dict(ENV=[],WORK_EDIT=[],MODULE_LIST=[f for f in package if f.startswith(('-mod=','-modfile='))],
                PACKAGE_LIST=package,LSP=package,BUILD=package+BUILD_FLAGS,RUN=package+BUILD_FLAGS,TEST=package+BUILD_FLAGS,TOOL=[])

def sdk_phases(n):
    return [dict(phase=p,rowsBefore=n,rowsAfter=n+int(pending),pending=pending,registeredBeforeApply=False,coreUnchanged=True)
            for p,pending in [('chooser-cancel',False),('draft-cancel',True),('draft-apply',True)]]

def fixture(case):
    if case == FLAGS:
        return dict(phases=[dict(phase=p,exit=0,marker=m) for p,_,m in FLAG_PHASES],intents=intents(['-mod=readonly']),settingsRestored=True,fixtureRemoved=True,graph='RESOLVED')
    if case == CANCEL:
        return dict(fixtureRemoved=True,toolRemoved=True,childDead=True,parentMarkerAbsent=True)
    if case == SDK:
        return dict(phases=sdk_phases(1),registryRestored=True,coreRestored=True,sdkPreserved=True)
    if case == ENV:
        return dict(advanced='{"analyses":{"unusedparams":true}}',effectiveAnalysis=True,ownedVulncheck='Off',localKeys=KEYS,set=True,empty=True,unset=True,
                    sharedUnchanged=True,globalUnchanged=True,maskedRows=[['/fixture',k,'Unknown','local project'+(' (unset)' if k==KEYS[2] else '')] for k in KEYS],cancelPreserved=True,restored=True)
    if case == TASK:
        return dict(managerRestored=True,markerRemoved=True)
    raise ValueError(case)

def valid_evidence(case, data):
    if not isinstance(data,dict): return False
    data={k:v for k,v in data.items() if k!='runId'}
    want=fixture(case)
    if case == FLAGS:
        flags=data.get('intents')
        if not isinstance(flags,dict): return False
        package=flags.get('PACKAGE_LIST')
        if not isinstance(package,list) or not all(isinstance(f,str) for f in package) or any(f in BUILD_FLAGS for f in package): return False
        want['intents']=intents(package)
    elif case == SDK:
        phases=data.get('phases')
        if not isinstance(phases,list) or not phases or not isinstance(phases[0],dict): return False
        n=phases[0].get('rowsBefore')
        if type(n) is not int or n<0: return False
        want['phases']=sdk_phases(n)
    elif case == ENV:
        rows=data.get('maskedRows')
        if not isinstance(rows,list) or not rows: return False
        if not all(isinstance(r,list) and len(r)==4 and all(isinstance(v,str) for v in r) and r[0] and r[1] in KEYS and r[2] in ('Unknown','Observed (masked)') and r[3]=='local project'+(' (unset)' if r[1]==KEYS[2] else '') for r in rows): return False
        if {r[1] for r in rows}!=set(KEYS): return False
        want['maskedRows']=rows
    return same(data,want)

def task_phases(id):
    return [dict(phase=p,result=ok,selected=id,inherit=True,ranDuringEdit=False) for p,ok in [('apply',True),('cancel',False)]]

def traces(case,run_id):
    def execution(kind,marker,before=False):
        return dict(runId=run_id,kind=kind,exitCode=0,buildOnly=False,handler=HANDLER,beforeLaunchRequested=before,
                    preparationMarkerPresent=before,executionMarkerPresent=before,consolePrefix=marker)
    if case==FLAGS: return {p+'.json':execution(k,m) for p,k,m in FLAG_PHASES}
    if case==CANCEL:
        return {'cancel-observed.json':dict(runId=run_id,scheduled=1,blocked=1,started=0,toolDescriptors=1,toolExit=130,toolHandler=HANDLER,toolTerminated=True,toolMarker='1234',parentMarker=False,childPid=1234,childAliveBeforeCancel=True,childAliveAfterCancel=False,cancelledThrough='native-progress-Cancel')}
    if case==SDK:
        return {'registered.json':dict(runId=run_id,home='/fixture/sdk',expectedHome='/fixture/sdk',version='go1.26.0',newCount=1,existingPreserved=True,coreUnchanged=True),
                **{p+'-readiness.json':dict(runId=run_id,phase=p,expectedHome='/fixture/sdk',location='/fixture/sdk',selectionCount=1,
                    nodeType='fixture.NioFileNode',nioPath='/fixture/sdk',vfsPath=None,selectedHome='/fixture/sdk',okEnabled=True,okReachable=True,ready=True)
                   for p in ('draft-cancel','draft-apply')}}
    if case==TASK:
        return {'task-observed.json':dict(runId=run_id,toolId='00000000-0000-4000-8000-000000000001',alternateId='00000000-0000-4000-8000-000000000002',phases=task_phases('00000000-0000-4000-8000-000000000001'),roundTripId='00000000-0000-4000-8000-000000000001',roundTripInherit=True,marker='GO_ACCEPTANCE_PREPARED'),
                'execute.json':execution('BUILD','',True)}
    return {}

def valid_traces(case, directory, run_id):
    try:
        def read(suffix):
            value=json.loads((directory/f'{case}-{suffix}').read_text(encoding='utf-8'))
            if not isinstance(value,dict) or value.get('runId')!=run_id: raise ValueError('stale or invalid trace')
            return value
        def execution(suffix,kind,marker,before=False):
            row=read(suffix)
            return (row.get('kind')==kind and same(row.get('exitCode'),0) and row.get('buildOnly') is False
                    and row.get('handler')==HANDLER and row.get('beforeLaunchRequested') is before
                    and isinstance(row.get('consolePrefix'),str) and marker in row['consolePrefix']
                    and (not before or (row.get('preparationMarkerPresent') is True and row.get('executionMarkerPresent') is True)))
        if case==FLAGS:
            return (all(execution(p+'.json',k,m) for p,k,m in FLAG_PHASES)
                    and 'R28_FLAGS_VALUE=fromrunenv' not in read('build.json')['consolePrefix'])
        if case==CANCEL:
            row=read('cancel-observed.json'); pid=row.get('childPid'); code=row.get('toolExit')
            if type(pid) is not int or pid<=0 or type(code) is not int or code==0 or row.get('toolMarker')!=str(pid): return False
            return same(dict(row,childPid=1234,toolExit=130,toolMarker='1234'),traces(case,run_id)['cancel-observed.json'])
        if case==SDK:
            row=read('registered.json'); home=norm(row.get('home'))
            if not home or home!=norm(row.get('expectedHome')) or not (home.startswith('/') or (len(home)>2 and home[1:3]==':/')): return False
            if not same(dict(row,home='/fixture/sdk',expectedHome='/fixture/sdk'),traces(case,run_id)['registered.json']): return False
            for phase in ('draft-cancel','draft-apply'):
                proof=read(phase+'-readiness.json')
                if proof.get('phase')!=phase or not same(proof.get('selectionCount'),1): return False
                if not isinstance(proof.get('nodeType'),str) or not proof['nodeType']: return False
                if any(norm(proof.get(k))!=home for k in ('expectedHome','location','selectedHome')): return False
                decoded=[norm(proof[k]) for k in ('nioPath','vfsPath') if proof.get(k) is not None]
                if not decoded or any(p!=home for p in decoded): return False
                if any(proof.get(k) is not True for k in ('okEnabled','okReachable','ready')): return False
            return True
        if case==TASK:
            row=read('task-observed.json'); id=row.get('toolId'); alt=row.get('alternateId')
            if not isinstance(id,str) or not isinstance(alt,str) or alt==id or str(uuid.UUID(id))!=id or str(uuid.UUID(alt))!=alt: return False
            expected=dict(runId=run_id,toolId=id,alternateId=alt,phases=task_phases(id),roundTripId=id,roundTripInherit=True,marker='GO_ACCEPTANCE_PREPARED')
            return same(row,expected) and execution('execute.json','BUILD','',True)
        return case==ENV
    except (OSError,ValueError,TypeError,KeyError):
        return False
