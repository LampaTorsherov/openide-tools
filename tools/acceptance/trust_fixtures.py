"""Evidence from real Linux IDE runs, in addition to the original case contracts."""
from batch_fixtures import COMPILE, TRUST, HANDLER, digest, nonzero, positive
from h15_fixtures import CANCEL
from h_fixtures import same
from project_fixtures import CONFIGURED

PHASES = {COMPILE: ('build', 'test', 'tool'), TRUST: ('active', 'startup'),
          CANCEL: ('before',), CONFIGURED: ('other',)}


def trace_name(case, phase):
    suffix = '' if case == TRUST else '-observed'
    return f'{case}-b11-{phase}{suffix}.json'


def valid(phase, data, run_id):
    if not isinstance(data, dict) or data.get('runId') != run_id:
        return False
    if not same(data.get('trust'), [] if phase == 'other' else [False, True]):
        return False
    if phase == 'active':
        return (same(data.get('clients'), 1) and data.get('events') == ['removed:old', 'added:current']
                and data.get('oldCurrent') is False and data.get('rejected') is True and data.get('navigated') is True)
    if not positive(data.get('pid')) or data.get('alive') is not False:
        return False
    if phase == 'startup':
        registered = data.get('registeredBefore')
        pending = ['added:pending', 'removed:pending'] if registered else []
        return (type(registered) is bool and same(data.get('clients'), 1)
                and data.get('events') == ['removed:stopped', *pending, 'added:current'])
    if not same(data.get('completions'), 1):
        return False
    if phase == 'before':
        return (same([data.get(k) for k in ('scheduled', 'blocked', 'started', 'toolDescriptors')], [1, 1, 0, 1])
                and data.get('toolHandler') == HANDLER and data.get('toolTerminated') is True
                and nonzero(data.get('toolExit')) and data.get('toolMarker') == '' and data.get('parentMarker') is False)
    control = phase == 'other'
    before = data.get('before')
    return (phase in ('build', 'test', 'tool', 'other') and data.get('phase') == phase
            and type(data.get('stoppingOnReturn')) is bool
            and (same(data.get('exit'), 0) and not data['stoppingOnReturn'] if control else nonzero(data.get('exit')))
            and data.get('marker') is control and same(data.get('staging'), 0)
            and (digest(before) if phase in ('build', 'test') else before == '') and data.get('after') == before)


def execution_matches(phase, data, trace):
    kind = {'build': 'BUILD', 'test': 'TEST', 'tool': 'TOOL', 'other': 'TOOL'}[phase]
    return (trace.get('runId') == data['runId'] and trace.get('kind') == kind
            and trace.get('handler') == HANDLER and same(trace.get('exitCode'), data['exit'])
            and trace.get('buildOnly') is False and trace.get('beforeLaunchRequested') is False
            and trace.get('executionMarkerPresent') is False
            and (kind != 'TOOL' or trace.get('preparationMarkerPresent') is data['marker']))
