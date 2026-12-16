"""Independent contracts for actual configured/effective toolchain observations."""
import json
from h_fixtures import same

TOOLCHAIN = 'I53-configured-effective-toolchain'
WORKSPACE = 'I54-active-workspace-outside-use'
SLOW = 'I55-slow-proxy-cancellation'
WORKSPACE_PHASES = ('outside','included','removed','off','active-again','cleanup')
HANDLER = 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'
PHASES = (
    ('inherit', 'inherit', 'local', 'configuredHome', 'go1.26.0', False),
    ('local', 'local', 'local', 'configuredHome', 'go1.26.0', True),
    ('auto-cache', 'auto', 'auto', 'cachedHome', 'go1.27.5', True),
    ('version-cache', 'go1.27.5', 'go1.27.5', 'cachedHome', 'go1.27.5', False),
    ('path', 'path', 'path', 'installedHome', 'go1.27.5', True),
    ('version-path', 'go1.27.5+path', 'go1.27.5+path', 'installedHome', 'go1.27.5', False),
    ('auto-path', 'auto', 'auto', 'installedHome', 'go1.27.5', False),
    ('manifest-restored', 'auto', 'auto', 'configuredHome', 'go1.26.0', False),
)
SCREENSHOTS = {TOOLCHAIN: tuple(p[0] for p in PHASES) + tuple(
    suffix for phase, _, _, _, _, run in PHASES if run
    for suffix in (phase + '-navigation', phase + '-run-completed')) + ('completed',),
    WORKSPACE: WORKSPACE_PHASES + ('outside-run-completed','included-run-completed','off-run-completed','completed'),
    SLOW: ('held','cancelled','explicit','completed')}


def norm(value):
    if not isinstance(value, str) or not value:
        return ''
    return value.replace('\\', '/').rstrip('/')


def toolchain_fixture():
    proof = dict(configuredHome='/fixture/secondary', installedHome='/fixture/primary',
                 cachedHome='/fixture/gopath/pkg/mod/golang.org/toolchain@v0.0.1-go1.27.5.linux-amd64',
                 settingsRestored=True, registryRestored=True, manifestRestored=True, fixtureRemoved=True)
    proof['phases'] = []
    proof['executions'] = []
    for phase, policy, observed, key, version, run in PHASES:
        home = proof[key]
        row = dict(phase=phase, policy=policy, observedPolicy=observed, configuredLauncher=proof['configuredHome']+'/bin/go',
                   configuredHome=proof['configuredHome'], configuredVersion='go1.26.0', effectiveHome=home, effectiveVersion=version,
                   standardRoots=[home+'/src'], proxy='off', sumdb='sum.golang.org http://127.0.0.1:1', status='RESOLVED',
                   projection='CURRENT', cacheSelected=key=='cachedHome', aliasSelected=key=='installedHome', modules=1,
                   navigation=dict(phase=phase, target=home+'/src/fmt/print.go', caret=101, declaration=100,
                                   librarySource=True, projectContent=False) if run else None)
        proof['phases'].append(row)
        if run:
            proof['executions'].append(dict(phase=phase, exit=0, marker='R28_TOOLCHAIN_'+version))
    return proof


def valid_toolchain(data):
    if not isinstance(data, dict): return False
    expected = toolchain_fixture()
    homes = {k:norm(data.get(k)) for k in ('configuredHome','installedHome','cachedHome')}
    if not all(homes.values()) or len(set(homes.values())) != 3: return False
    if '/pkg/mod/golang.org/toolchain@v0.0.1-go1.27.5.' not in homes['cachedHome']: return False
    if not all(data.get(k) is True for k in ('settingsRestored','registryRestored','manifestRestored','fixtureRemoved')): return False
    rows = data.get('phases')
    if not isinstance(rows,list) or len(rows)!=len(PHASES): return False
    for row, want, (phase, _, _, key, _, run) in zip(rows, expected['phases'], PHASES):
        if not isinstance(row,dict): return False
        home = homes[key]
        launcher = norm(row.get('configuredLauncher'))
        if launcher not in (homes['configuredHome']+'/bin/go', homes['configuredHome']+'/bin/go.exe'): return False
        if norm(row.get('configuredHome')) != homes['configuredHome'] or norm(row.get('effectiveHome')) != home: return False
        roots = row.get('standardRoots')
        if not isinstance(roots,list) or [norm(p) for p in roots] != [home+'/src']: return False
        if type(row.get('modules')) is not int or row['modules'] < 1: return False
        if run:
            nav = row.get('navigation')
            if not isinstance(nav,dict) or norm(nav.get('target')) != home+'/src/fmt/print.go': return False
            a,b = nav.get('caret'),nav.get('declaration')
            if type(a) is not int or type(b) is not int or b<0 or not b<=a<b+len('Println'): return False
            if not same({**nav,'target':want['navigation']['target'],'caret':101,'declaration':100},want['navigation']): return False
        elif row.get('navigation') is not None: return False
        fixed = {**row, 'configuredLauncher':want['configuredLauncher'], 'configuredHome':want['configuredHome'],
                 'effectiveHome':want['effectiveHome'], 'standardRoots':want['standardRoots'], 'modules':1,'navigation':want['navigation']}
        if not same(fixed,want): return False
    return same(data.get('executions'),expected['executions'])


def execution_traces(data,run_id):
    result = {f"{row['phase']}-observed.json": dict(runId=run_id,observation=row) for row in data['phases']}
    for row in data['executions']:
        result[f"{row['phase']}-run.json"] = dict(runId=run_id,kind='BUILD',exitCode=0,buildOnly=False,
            beforeLaunchRequested=False,handler=HANDLER,consolePrefix=row['marker'])
    return result


def workspace_fixture():
    rows = []
    for phase in WORKSPACE_PHASES:
        failed = phase in ('outside','removed','active-again')
        active = phase not in ('off','cleanup')
        included = phase == 'included'
        cleanup = phase == 'cleanup'
        contexts = (['.'] if cleanup else ['go.work'] if included else ['go.work','r28-outside-use'] if active
                    else ['.','r28-active-member','r28-outside-use'])
        members = (['.','r28-active-member','r28-outside-use'] if included else ['.','r28-active-member'] if active else [])
        rows.append(dict(phase=phase,contexts=contexts,status='PARTIAL' if failed else 'RESOLVED',workspaceMembers=members,
            outsideStatus='FAILED' if failed else 'ABSENT' if cleanup else 'RESOLVED', outsideInWorkspace=included,
            outsideDiagnostic=failed, owner='ABSENT' if cleanup else 'r28-outside-use',projection='CURRENT',primaryResolved=True))
    executions = [dict(phase=p,exit=0,marker='R28_WORKSPACE_'+marker) for p,marker in
                  (('outside','active-member'),('included','outside-use'),('off','outside-use'))]
    return dict(phases=rows,executions=executions,settingsRestored=True,fixtureRemoved=True)


def slow_fixture():
    return dict(heldRequests=1,cancelledRequests=2,explicitRequests=4,earlyNavigation=True,clientsBeforeDemand=0,
                earlyCaret=102,earlyDeclaration=100,explicitExits=[1],socketClosedWithoutReply=True,stableCancelledSeconds=3,
                transitions=['RESOLVED','RESOLVING','RESOLVED','RESOLVING','PARTIAL','STALE','RESOLVING','RESOLVED'],
                explicitCause='HTTP',explicitHttp=503,settingsRestored=True,recovered='RESOLVED',serverStopped=True,fixtureRemoved=True)


def fixture(case=TOOLCHAIN):
    return {TOOLCHAIN:toolchain_fixture,WORKSPACE:workspace_fixture,SLOW:slow_fixture}[case]()


def valid_evidence(case,data=None):
    # Keep the original toolchain-only helper call valid for focused tests.
    if data is None: data,case=case,TOOLCHAIN
    if not isinstance(data,dict): return False
    if case == TOOLCHAIN: return valid_toolchain(data)
    observed = {k:v for k,v in data.items() if k!='runId'}
    want=fixture(case)
    if case == WORKSPACE:
        rows=observed.get('phases')
        if not isinstance(rows,list) or len(rows)!=len(WORKSPACE_PHASES):return False
        normalized=[]
        for row,expected in zip(rows,want['phases']):
            if not isinstance(row,dict): return False
            if expected['outsideDiagnostic']:
                if row.get('outsideStatus') not in ('FAILED','STALE'):return False
                row={**row,'outsideStatus':'FAILED'}
            normalized.append(row)
        observed['phases']=normalized
    elif case == SLOW:
        a,b,c=(observed.get(k) for k in ('heldRequests','cancelledRequests','explicitRequests'))
        if not all(type(n) is int for n in (a,b,c)) or not 1<=a<=b<c:return False
        caret,decl=observed.get('earlyCaret'),observed.get('earlyDeclaration')
        if type(caret) is not int or type(decl) is not int or not 0<=decl<=caret<decl+len('value'):return False
        exits=observed.get('explicitExits')
        if not isinstance(exits,list) or not exits or not all(type(x) is int and x!=0 for x in exits):return False
        transitions=observed.get('transitions')
        if not isinstance(transitions,list) or not transitions or not all(x in ('NOT_RESOLVED','RESOLVING','RESOLVED','STALE','PARTIAL','FAILED') for x in transitions):return False
        if transitions[0]!='RESOLVED' or transitions[-1]!='RESOLVED' or 'PARTIAL' not in transitions or transitions.count('RESOLVING')<2:return False
        observed.update({k:want[k] for k in ('heldRequests','cancelledRequests','explicitRequests','earlyCaret','earlyDeclaration','explicitExits','transitions')})
    else: return False
    return same(observed,want)


def traces(data,run_id,case=TOOLCHAIN):
    if case != SLOW: return execution_traces(data,run_id)
    return {'held-observed.json':dict(runId=run_id,clientsBeforeDemand=0,requestsBeforeDemand=data['heldRequests'],replySent=False,pending=True,caret=data['earlyCaret'],declaration=data['earlyDeclaration']),
            'cancelled-observed.json':dict(runId=run_id,requests=data['cancelledRequests'],status='RESOLVED',retainedPrevious=True,socketClosedWithoutReply=True,replySent=False,pending=False,packagesCurrent=False,transitionsBefore=4,transitionsAfter=4),
            'explicit-observed.json':dict(runId=run_id,requests=data['explicitRequests'],cause='HTTP',http=503,exits=data['explicitExits'],status='PARTIAL',primary='RESOLVED')}


def valid_traces(data,directory,run_id,case=TOOLCHAIN):
    if not valid_evidence(case,data):return False
    try:
        for suffix,want in traces(data,run_id,case).items():
            row=json.loads((directory / f'{case}-{suffix}').read_text(encoding='utf-8'))
            if not isinstance(row,dict):return False
            if case==SLOW and suffix=='cancelled-observed.json':
                before,after=row.get('transitionsBefore'),row.get('transitionsAfter')
                if type(before) is not int or before<1 or before!=after or type(after) is not int:return False
                if row.get('status')!='RESOLVED':return False
                row={**row,'transitionsBefore':4,'transitionsAfter':4}
            if suffix.endswith('-observed.json'):
                if not same(row,want):return False
            elif not all(same(row.get(k),v) for k,v in want.items() if k!='consolePrefix'):
                return False
            elif not isinstance(row.get('consolePrefix'),str) or want['consolePrefix'] not in row['consolePrefix']:
                return False
        return True
    except (OSError,ValueError,TypeError,KeyError):
        return False
