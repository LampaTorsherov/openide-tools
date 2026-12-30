"""Go Trace evidence from the disposable project. Never copy binary recordings into reports."""
import hashlib
import json
import re

CAPTURE = 'I77-go-trace'
ANALYSIS = 'I78-trace-analysis'
KINDS = ('net', 'sync', 'syscall', 'sched')
SHOTS = {CAPTURE: ('test', 'benchmark', 'failure', 'application'),
         ANALYSIS: ('lanes', 'empty', 'region', 'range', 'source', 'stale', 'history', *KINDS)}
COMMANDS = {
    'test': '-test.run=^TestFirst$', 'benchmark': '-test.bench=^BenchmarkChoose$',
    'failure': '-test.run=^TestBroken$', 'stop': '-test.run=^TestWait$',
}
RECORD = ['test', '-run=^TestTrace$', '-trace=control.trace', '-o', 'control.test', '.']


def valid_evidence(case, data, traces, run_id):
    if case not in SHOTS or not run_id or not isinstance(data, dict) or data.get('runId') != run_id:
        return False
    try:
        if set(data['shots']) != set(SHOTS[case]):
            return False
        for label in SHOTS[case]:
            png = traces.parent / 'screenshots' / f'{case}-{label}-observed.png'
            with png.open('rb') as stream:
                if hashlib.file_digest(stream, 'sha256').hexdigest() != data['shots'][label]:
                    return False
        if case == ANALYSIS:
            return valid_analysis(data)
        if (set(data['runs']) != set(SHOTS[case]) or data['childExited'] is not True or
                data['stagingRemoved'] is not True or any(type(data[k]) is not int or data[k] != 4 for k in ('tabs', 'copies'))):
            return False
        for label in (*SHOTS[case], 'stop'):
            native = json.loads((traces / f'{case}-{label}.json').read_text(encoding='utf-8'))
            app = label == 'application'
            stop = label == 'stop'
            if (native['runId'] != run_id or native['handler'] != 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'
                    or native['kind'] != ('BUILD' if app else 'TEST') or native['buildOnly'] is not False
                    or type(native['exitCode']) is not int
                    or (native['exitCode'] == 0 if stop else native['exitCode'] != int(label == 'failure'))
                    or native['consolePrefix'] != ('Go test execution stopped by user' if stop else 'See Go Trace.')):
                return False
            command = data['stopCommand'] if stop else data['runs'][label]['command']
            if app:
                if command != ['-record=<private>', 'one value']:
                    return False
            elif not isinstance(command, list) or sorted(command) != sorted([COMMANDS[label], '-test.trace=<private>']):
                return False
            if not stop:
                events = data['runs'][label]['events']
                if (not all(type(n) is int and n > 0 for n in events.values()) or events['Sync'] < 2
                        or events['StateTransition'] < 1 or sum(events.values()) > 200000):
                    return False
        return True
    except (OSError, KeyError, TypeError, ValueError, AttributeError, IndexError):
        return False


def valid_analysis(data):
    keys = data.get('keyboard')
    if (not isinstance(keys, dict) or keys.get('source') != 'Enter' or keys.get('lanes') != [0, 1, 0]
            or any(type(i) is not int for i in keys['lanes'])
            or not all(keys.get(flag) is True for flag in ('tabExit', 'empty', 'zoomed'))):
        return False
    interval = keys.get('range')
    if (not isinstance(interval, list) or len(interval) != 3 or not all(type(t) is int for t in interval)
            or interval[0] < 0 or interval[2] <= 0 or interval[1] - interval[0] != interval[2]):
        return False
    if (data['command'] != RECORD or not re.fullmatch(r'[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}', data['traceId'])
            or data['region'] != 'blocked' or data['wait'] != 'Waiting · chan receive'
            or type(data['line']) is not int or data['line'] != 9 or type(data['duration']) is not int or data['duration'] <= 0
            or not all(data[key] is True for key in ('incompatible', 'reopened', 'exportMatches', 'deletedCopy', 'stale'))
            or set(data['profiles']) != set(KINDS)):
        return False
    for kind in KINDS:
        row = data['profiles'][kind]
        if (row['command'] != ['tool', 'trace', '-pprof=' + kind, 'control.trace'] or row['traceId'] != data['traceId']
                or type(row['samples']) is not int or row['samples'] < 0 or row['totals'] != row['cli']):
            return False
        for metrics in (row['totals'], row['cli']):
            count, delay = metrics[0][1], metrics[1][1]
            if (metrics != [['contentions', count, 'count'], ['delay', delay, 'nanoseconds']]
                    or type(count) is not int or type(delay) is not int or count < row['samples'] or delay < 0
                    or (row['samples'] == 0 and (count or delay)) or (kind == 'net' and row['samples'])
                    or (kind == 'sync' and (not row['samples'] or delay < data['duration']))):
                return False
    return True
