"""A stopped session, two native evaluator results and a matching process exit."""
from h_fixtures import same

ASSIGN = 'I63-delve-assignment'
CASES = {'I61-delve-main': ('BUILD', 'main.go'), 'I62-delve-test': ('TEST', 'debug_test.go'), ASSIGN: ('BUILD', 'main.go')}


STOP = 'I69-delve-stop'
D5 = {
    STOP: 'stop42',
    'I64-delve-benchmark': 'BenchmarkDebug42',
    'I65-delve-seed': 'FuzzDebug/seed#042',
    'I66-delve-corpus': 'FuzzDebug/saved42',
    'I67-delve-stdin': 'до\nпосле\n42',
    'I68-delve-cursor': 'cursor44',
}
CASES.update({case: ('TEST', 'debug_test.go') if case.startswith(('I64', 'I65', 'I66')) else ('BUILD', 'main.go')
              for case in D5})


def fixture(case):
    kind, file = CASES[case]
    if case == ASSIGN:
        return dict(kind=kind, file=file, lines=[5, 6, 9], values=['41', '61'], stacks=2, marker='61', exitCode=0,
                    pcMatchesRegister=True, memoryHex='47 6f 20 44 33', readOnly=True, inlinePointer=True, hoverRange=True)
    if case == STOP:
        return dict(kind=kind, file=file, lines=[5, 6], values=['41', '42'], stacks=2, marker=D5[case],
                    exitCode=1, childExited=True, stagingRemoved=True)
    cursor = case == 'I68-delve-cursor'
    return dict(kind=kind, file=file, lines=[5, 7 if cursor else 6], values=['41', '44' if cursor else '42'],
                stacks=2, marker=D5.get(case, '42'), exitCode=0)


def valid_evidence(case, data):
    if case not in CASES or not isinstance(data, dict):
        return False
    expected = fixture(case)
    count = data.get('stacks')
    if type(count) is not int or count < 1:
        return False
    expected['stacks'] = count
    return same({k: v for k, v in data.items() if k != 'runId'}, expected)
