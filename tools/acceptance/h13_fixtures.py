"""Independent, run-bound contracts for H.13; no original-plan PASS inference."""
import json
import re
from h_fixtures import same

STD = 'I48-effective-stdlib-navigation'
TRANSPORT = 'I49-transport-checksum-diagnostics'
CONTEXT = 'I50-native-run-context-selection'
CONFIGURE = 'U32-configure-gopls-action'
MANIFEST = 'U33-native-manifest-actions'
ADVANCED = 'U34-advanced-owned-settings'
SECTIONS = ['Tools', 'Build', 'Environment', 'Editor', 'Inlay hints', 'Analyzers', 'gopls', 'Advanced']
KEYS = ['env', 'buildFlags', 'PATH', 'path', 'hints', 'semanticTokens', 'gofumpt', 'local', 'codelenses', 'vulncheck', 'linksInHover', 'importShortcut']
HANDLER = 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'
TRANSPORT_PHASES = [('checksum', 'CHECKSUM', ''), ('tls', 'TLS', 'UNKNOWN_CA'), ('refused', 'CONNECTIVITY', 'REFUSED')]
RUNS = [('unique-root', 'PACKAGE', 'GO_ACCEPTANCE_RUN', 'project'),
        ('independent-explicit', 'PACKAGE', 'R28_CONTEXT_nested', 'project/r28-run-context'),
        ('outside-absolute', 'DIRECTORY', 'R28_CONTEXT_outside', 'r28-run-context-outside'),
        ('ambiguous', 'PACKAGE', '', ''),
        ('workspace-outside', 'PACKAGE', 'R28_CONTEXT_outside', 'r28-run-context-outside'),
        ('workspace-relative', 'DIRECTORY', 'R28_CONTEXT_nested', 'project/r28-run-context')]
ROOT_MANIFESTS = ('go.mod', 'go.sum', 'go.work', 'go.work.sum')
CLICKS = {'cancel-module-0': 'OK', 'cancel-module-1': 'Cancel', 'create-module-0': 'OK', 'create-module-1': 'OK',
          'cancel-workspace-0': 'Cancel', 'create-workspace-0': 'OK'}
SCREENSHOTS = {
    STD: ('completed',), TRANSPORT: ('checksum', 'tls', 'refused', 'checksum-run-completed', 'recovered-run-completed', 'completed'),
    CONTEXT: tuple(p[0]+'-completed' for p in RUNS)+('completed',), CONFIGURE: ('settings',),
    MANIFEST: ('path-chooser', 'Tidy-Go-Module-cancel', 'Sync-Go-Workspace-cancel', 'cancel-module', 'create-module', 'cancel-workspace', 'create-workspace', 'completed'),
    ADVANCED: ('rejected', 'valid-draft', 'completed'),
}


def fixture(case):
    if case == STD:
        return dict(action='GotoDeclaration', target='src/fmt/print.go', version='go1.27.5', caret=100, declaration=100,
                    librarySource=True, projectContent=False)
    if case == TRANSPORT:
        return dict(phases=[dict(phase=p, cause=c, subtype=s, exits=[1], consumer='FAILED', primary='RESOLVED',
                                 status='PARTIAL', tlsConnections=0 if p=='checksum' else 2, manifestsPreserved=True)
                            for p,c,s in TRANSPORT_PHASES], recovered='RESOLVED', remainingDiagnostics=0)
    if case == CONTEXT:
        return dict(phases=[dict(phase=p, kind=k, exit=0 if marker else 1, marker=marker, cwd=cwd) for p,k,marker,cwd in RUNS])
    if case == CONFIGURE:
        return dict(action='OpenIDETools.ConfigureGopls', sections=SECTIONS.copy(), toolUnchanged=True,
                    projectUnchanged=True, clientUnchanged=True, events=[])
    if case == MANIFEST:
        root = {'go.mod': 'a'*64, 'go.sum': 'absent', 'go.work': 'b'*64, 'go.work.sum': 'absent'}
        return dict(phases=[dict(phase='cancel-module', exists=False, selected=''),
                            dict(phase='create-module', text='module example.invalid/r28-created-action\n\ngo 1.23.0\n',
                                 selected='r28 Модуль #1/go.mod', duplicateEnabled=False, resolved='RESOLVED'),
                            dict(phase='cancel-workspace', exists=False, selected=''),
                            dict(phase='create-workspace', text='go 1.23.0\n', selected='r28 Работа #2/go.work', duplicateEnabled=False)],
                    paths=dict(aliasStable=True, copyEmpty=True, moveEmpty=True, caseDistinct=True,
                               symlinkBoundByVfs=True, foreignRejected=True, safeRows=2, chosen='case #1/цель\u202e.go', caret=8),
                    cancelledWithoutLaunch=['GoModTidy', 'GoWorkSync'],
                    rootPreserved=True, nativeModulesPreserved=True, rootManifestsBefore=root.copy(),
                    rootManifestsAfter=root.copy(), effectiveGowork="off", dependencyMode="READONLY",
                    settingsRestored=True, graphRestored=True, fixtureRemoved=True)
    if case == ADVANCED:
        return dict(rejected=[dict(key=k, message='Use the corresponding Go controls for owned gopls settings', persistedUnchanged=True)
                              for k in KEYS], cancelPreserved=True)
    raise ValueError(case)


def valid_evidence(case, data):
    if not isinstance(data, dict): return False
    observed = {k:v for k,v in data.items() if k != 'runId'}
    expected = fixture(case)
    if case == STD:
        a, b = observed.get('caret'), observed.get('declaration')
        if type(a) is not int or type(b) is not int or b < 0 or not b <= a < b+len('Println'): return False
        observed.update(caret=100, declaration=100)
    elif case in (TRANSPORT, CONTEXT):
        rows = observed.get('phases')
        if not isinstance(rows, list) or len(rows) != len(expected['phases']): return False
        normalized = []
        previous_connections = 0
        for row, want in zip(rows, expected['phases']):
            if not isinstance(row, dict): return False
            r = dict(row)
            if case == TRANSPORT:
                exits, connections = r.get('exits'), r.get('tlsConnections')
                if not isinstance(exits, list) or not exits or not all(type(x) is int and x != 0 for x in exits): return False
                if r.get('consumer') not in ('FAILED','PARTIAL','STALE'): return False
                if type(connections) is not int or connections < previous_connections: return False
                if want['phase']=='checksum' and connections != 0 or want['phase']=='tls' and connections <= 0: return False
                previous_connections = connections
                r.update(exits=[1], consumer='FAILED', tlsConnections=want['tlsConnections'])
            else:
                code = r.get('exit')
                if type(code) is not int or ((code == 0) != bool(want['marker'])): return False
                r['exit'] = want['exit']
            normalized.append(r)
        observed['phases'] = normalized
    elif case == MANIFEST:
        before, after = observed.get('rootManifestsBefore'), observed.get('rootManifestsAfter')
        if not isinstance(before, dict) or set(before) != set(ROOT_MANIFESTS) or not same(before, after): return False
        if before['go.mod'] == 'absent' or not all(isinstance(v, str) and (v == 'absent' or re.fullmatch(r'[0-9a-f]{64}', v)) for v in before.values()): return False
        observed.update(rootManifestsBefore=expected['rootManifestsBefore'], rootManifestsAfter=expected['rootManifestsAfter'])
    elif case == ADVANCED:
        rows = observed.get('rejected')
        if not isinstance(rows,list) or len(rows)!=len(KEYS): return False
        normalized=[]
        for row,want in zip(rows,expected['rejected']):
            if not isinstance(row,dict) or not isinstance(row.get('message'),str) or 'owned gopls settings' not in row['message']: return False
            normalized.append(dict(row,message=want['message']))
        observed['rejected']=normalized
    return same(observed, expected)


def trace_fixtures(case, proof, run_id):
    result = {}
    def execution(phase, code, marker, root_marker=False):
        result[f'{phase}.json'] = dict(runId=run_id, kind='BUILD', buildOnly=False, handler=HANDLER,
                                        exitCode=code, beforeLaunchRequested=False, executionMarkerPresent=root_marker,
                                        consolePrefix=marker)
    if case == TRANSPORT:
        execution('checksum-run',1,'checksum mismatch'); execution('recovered-run',0,'R28_PROXY_CACHE')
        for row in proof['phases']:
            result[row['phase']+'-observed.json']=dict(runId=run_id,observation=row)
    if case == CONTEXT:
        for row in proof['phases']:
            execution(row['phase'],row['exit'],row['marker'] or 'no unique Go module context',row['phase']=='unique-root')
    if case == MANIFEST:
        result['baseline.json'] = dict(runId=run_id, rootManifests=proof['rootManifestsBefore'])
        for phase,button in CLICKS.items():
            result[f'{phase}-preview-click.json'] = dict(runId=run_id, phase=phase, button=button, aimed=True, point=[12,34],
                observation='AWT_PRE_DISPATCH', events=['press','release','action'], pressed=1,released=1,actions=1)
    return result


def valid_traces(case, proof, directory, run_id):
    expected = trace_fixtures(case, proof, run_id)
    if case == MANIFEST and {p.name for p in directory.glob(case+'-*-click.json')} != {case+'-'+p for p in expected if p.endswith('-click.json')}: return False
    for suffix,want in expected.items():
        try: row=json.loads((directory / f'{case}-{suffix}').read_text(encoding='utf-8'))
        except (OSError,ValueError): return False
        if not isinstance(row,dict): return False
        if suffix.endswith('-observed.json') or suffix == 'baseline.json':
            if not same(row,want): return False
        elif case == MANIFEST:
            point=row.get('point')
            if not isinstance(point,list) or len(point)!=2 or not all(type(x) is int for x in point): return False
            if not all(same(row.get(k),v) for k,v in want.items() if k!='point'): return False
        else:
            code,console=row.get('exitCode'),row.get('consolePrefix')
            if type(code) is not int or (code==0)!=(want['exitCode']==0) or not isinstance(console,str): return False
            if suffix!='unique-root.json' and want['consolePrefix'] not in console: return False
            if want['exitCode']!=0 and ('R28_CONTEXT_' in console or 'R28_PROXY_CACHE' in console): return False
            if not all(same(row.get(k),v) for k,v in want.items() if k not in ('exitCode','consolePrefix')): return False
            if case==CONTEXT and code!=want['exitCode']: return False
    return True
