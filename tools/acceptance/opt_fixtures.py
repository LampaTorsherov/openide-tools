"""Go compiler observations on the isolated calc.go fixture only."""
import hashlib
import re

DECISIONS = 'I79-go-optimizations'
ASSEMBLY = 'I80-go-assembly'
SHOTS = {DECISIONS: ('escape', 'inlining'), ASSEMBLY: ('assembly', 'line')}
POSITIONS = {DECISIONS: {'escape': 126, 'return': 139, 'call': 360, 'declaration': 233},
             ASSEMBLY: {'instruction': 364}}
LOCATIONS = ['calc.go:4:31', 'calc.go:4:44', 'calc.go:11:26', 'calc.go:7:6']


def command(case):
    flag = '-S' if case == ASSEMBLY else '-m=2'
    package = 'example.invalid/acceptance/coveragefixture' + case[:3].lower()
    return ['build', f'-gcflags={package}={flag}', '-o', 'control.bin', '.']


def valid_evidence(case, data, traces, run_id):
    if case not in SHOTS or not run_id or not isinstance(data, dict) or data.get('runId') != run_id:
        return False
    try:
        extra = {'locations', 'cliCalls', 'rerun'} if case == DECISIONS else {
            'call', 'cliOffset', 'offsets', 'cliOffsets', 'stopped', 'inlineBodyLine'}
        if set(data) != {'command', 'runId', 'positions', 'shots'} | extra or data['command'] != command(case):
            return False
        if data['positions'] != POSITIONS[case] or any(type(n) is not int for n in data['positions'].values()):
            return False
        if set(data['shots']) != set(SHOTS[case]):
            return False
        for label in SHOTS[case]:
            png = traces.parent / 'screenshots' / f'{case}-{label}-observed.png'
            with png.open('rb') as stream:
                if hashlib.file_digest(stream, 'sha256').hexdigest() != data['shots'][label]:
                    return False
        if case == DECISIONS:
            return (data['locations'] == LOCATIONS and type(data['cliCalls']) is int
                    and data['cliCalls'] == 2 and data['rerun'] is True)
        offsets = data['offsets']
        if (not isinstance(offsets, list) or not 2 <= len(offsets) <= 256 or offsets != data['cliOffsets']
                or not all(re.fullmatch(r'0x[0-9a-f]{4,16}', s) for s in offsets)):
            return False
        return (data['call'] == ['main.Use', data['cliOffset'], 'CALL', 'main.Force(SB)', 'calc.go:12']
                and data['cliOffset'] in offsets and len(set(offsets)) > 1
                and offsets == sorted(offsets, key=lambda x: int(x, 16))
                and data['stopped'] is True and type(data['inlineBodyLine']) is int and data['inlineBodyLine'] == 7)
    except (OSError, KeyError, TypeError, ValueError, AttributeError):
        return False
