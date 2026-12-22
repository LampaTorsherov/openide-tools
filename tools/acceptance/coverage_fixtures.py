"""Independent acceptance contracts for C5; fixture() is used only by tooling unit tests."""
import json
import re
from h_fixtures import same

TEST = 'I70-coverage-test-modes'
BUILD = 'I71-coverage-build-modes'
HISTORY = 'I72-coverage-history-reports'
EDITOR = 'I73-coverage-editor'
FAILURE = 'I74-coverage-failure-stop'
PARALLEL = 'I75-coverage-parallel-special'
SETTINGS = 'U39-coverage-settings'
CHOOSER = 'U40-coverage-chooser'
IMPORT = 'U41-coverage-import-delete'
MODES = ('SET', 'COUNT', 'ATOMIC')
SCREENSHOTS = {
    TEST: ('observed', *[m+'-completed' for m in MODES]),
    BUILD: ('observed', *[m+'-completed' for m in MODES]),
    HISTORY: ('observed', 'first-completed', 'second-completed'),
    EDITOR: ('observed', 'markers', 'editor-completed'),
    FAILURE: ('observed', 'initial-completed', 'zero-completed', 'failed-completed',
              'conflict-completed', 'compile-completed', 'stop-completed'),
    PARALLEL: ('observed', 'benchmark-completed', 'corpus-completed', 'slow-completed', 'newest-completed'),
    SETTINGS: ('observed', 'cancel', 'apply', 'registered'),
    CHOOSER: ('observed', 'selected', 'combined'),
    IMPORT: ('observed', 'U41-coverage-import-delete-coverage.out-chooser', 'raw-chooser', 'delete-no', 'delete-yes'),
}
RUNS = {
    TEST: [(m, 'TEST', 0) for m in MODES],
    BUILD: [(m, 'BUILD', 0) for m in MODES],
    HISTORY: [('first', 'TEST', 0), ('second', 'TEST', 0)],
    EDITOR: [('editor', 'TEST', 0)],
    FAILURE: [(label, 'TEST', exit) for label, exit in (
        ('initial', 0), ('zero', 0), ('failed', 1), ('conflict', 1), ('compile', 1), ('stop', 137))],
    PARALLEL: [(label, 'TEST', 0) for label in ('benchmark','corpus','slow','newest')],
    CHOOSER: [('chooser-first', 'TEST', 0), ('chooser-second', 'TEST', 0)],
}
SHA = re.compile(r'[0-9a-f]{64}')


def fixture(case):
    if case in (TEST, BUILD):
        covered, kind = (2,'TEST') if case == TEST else (3,'BUILD')
        return dict(kind=kind, ignored=3, runs=[
            dict(mode=m, covered=covered, total=5, referenceCovered=covered, referenceTotal=5,
                 blocks=5, sha=str(i)*64) for i,m in enumerate(MODES,1)])
    return {
        HISTORY: dict(individual=[2,2], combined=3,total=5,points=0.0,newMisses=1,originalSha='a'*64,
                      mergedSha='b'*64,htmlBytes=1200,registered=2,removedPreserved=True,deletedCopy=True),
        EDITOR: dict(lines=[1,2],statuses=[1,0],fileStats='50.0% (2/4)',viewVisible=True,staleHidden=True,savedProfiles=1),
        FAILURE: dict(full=5,zero=0,total=5,partialExit=1,completeParts=0,unchangedHistory=True,stopEntered=True,childExited=True,stagingRemoved=True),
        PARALLEL: dict(benchmark=2,corpus=2,older=2,latest=5,total=5,distinct=4,activeLatest=True),
        SETTINGS: dict(policy='COUNT|CUSTOM|./...',high=90,low=40,registered=True),
        CHOOSER: dict(rows=2,selected=2,combined=3,total=5,hidden=True,retained=2),
        IMPORT: dict(text=2,raw=3,total=5,retainedTextSha='c'*64,rawFiles=2,deletedCopy=True,registered=1),
    }[case]


def valid_evidence(case, data):
    if case not in SCREENSHOTS or not isinstance(data, dict):
        return False
    observed = {k:v for k,v in data.items() if k != 'runId'}
    want = fixture(case)
    try:
        if case in (TEST, BUILD):
            rows = observed['runs']
            if not isinstance(rows,list) or len(rows) != len(MODES):
                return False
            hashes = []
            for actual, expected in zip(rows,want['runs']):
                if not SHA.fullmatch(actual['sha']) or type(actual['blocks']) is not int or actual['blocks'] != 5:
                    return False
                hashes.append(actual['sha'])
                expected['sha'] = actual['sha']
            if len(set(hashes)) != 3:
                return False
        elif case == HISTORY:
            for field in ('originalSha','mergedSha'):
                if not SHA.fullmatch(observed[field]):
                    return False
                want[field] = observed[field]
            if observed['originalSha'] == observed['mergedSha'] or type(observed['htmlBytes']) is not int or observed['htmlBytes'] <= 0:
                return False
            want['htmlBytes'] = observed['htmlBytes']
        elif case == IMPORT:
            if not SHA.fullmatch(observed['retainedTextSha']) or type(observed['rawFiles']) is not int or observed['rawFiles'] < 2:
                return False
            want['retainedTextSha'] = observed['retainedTextSha']
            want['rawFiles'] = observed['rawFiles']
        return same(observed,want)
    except (KeyError, TypeError, ValueError):
        return False


STOP_EXITS = (1, 137, 143)
STOP_MESSAGES = ('Go test execution stopped by user', 'Go execution canceled',
                 'Go Coverage: no complete result for this run.')


def trace_fixture(kind, exit_code, run_id, label):
    return dict(runId=run_id, kind=kind, exitCode=exit_code, coverage=True,
                buildOnly=False, handler='io.github.lampatorsherov.openide.tools.go.GoNativeExecution',
                consolePrefix='\n'.join(STOP_MESSAGES) if label == 'stop' else 'Go Coverage: fixture')


def valid_traces(case, directory, run_id):
    try:
        for label, kind, exit_code in RUNS.get(case, ()):
            data = json.loads((directory / f'{case}-{label}.json').read_text(encoding='utf-8'))
            if not isinstance(data, dict) or not isinstance(data.get('consolePrefix'), str):
                return False
            if case == FAILURE and label == 'stop':
                actual_exit = data.get('exitCode')
                if type(actual_exit) is not int or actual_exit not in STOP_EXITS:
                    return False
                if any(marker not in data['consolePrefix'] for marker in STOP_MESSAGES):
                    return False
                exit_code = actual_exit
            expected = trace_fixture(kind, exit_code, run_id, label)
            if any(not same(data.get(key), value) for key,value in expected.items() if key != 'consolePrefix'):
                return False
            if exit_code == 0 and 'Go Coverage:' not in data.get('consolePrefix',''):
                return False
        return True
    except (OSError,ValueError,TypeError):
        return False
