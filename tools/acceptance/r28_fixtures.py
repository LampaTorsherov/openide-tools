"""Independent evidence checks for R28-F's new actual IDE scenarios."""

SCREENSHOTS = {
    'I21-unchanged-refresh': ('completed',),
    'I22-runtime-arguments-exit': ('completed',),
    'I23-empty-module-transition': ('completed',),
    'I24-incompatible-manifest-recovery': ('failed-resolution', 'completed'),
}


def refresh_fixture():
    return [dict(refresh=i, transitions=['RESOLVING', 'RESOLVED'], sameClient=True,
                 nativeEvents=[], rootEvents=0, current=True, projection='CURRENT') for i in (1, 2)]


def runtime_fixture(cwd):
    return dict(exit=7, cwd=cwd, expectedCwd=cwd, args=['two words', '', 'semi;colon', 'Ω'],
                parentDrop='parent-drop', parentEmpty='parent-empty', parentValue='parent-runtime',
                value='runtime-canary', emptyPresent=True, emptyValue='', dropPresent=False,
                stdout=True, sameClient=True, projectUnchanged=True)


def module_fixture():
    return [dict(phase=name, present=present, packages=packages, primaryPresent=True,
                 projection='CURRENT', status='RESOLVED') for name, present, packages in (
        ('empty', True, []), ('first-file', True, ['example.invalid/r28-empty']),
        ('last-file-removed', True, []), ('manifest-removed', False, []),
        ('manifest-restored', True, []), ('cleanup', False, []))]


INCOMPATIBLE_REASON = 'toolchain version or availability (requires Go 1.99rc2, running Go 1.27.5, GOTOOLCHAIN=local)'


def incompatible_fixture():
    return dict(failure=dict(status='FAILED', cause='TOOLCHAIN', required='1.99rc2', description=INCOMPATIBLE_REASON,
                             running='1.27.5', local=True, exitCodes=[1]),
                restored=True, status='RESOLVED', projection='CURRENT', current=True)


def valid_evidence(case, data):
    if case == 'I21-unchanged-refresh':
        phases = data.get('phases')
        if not isinstance(phases, list) or len(phases) != 2:
            return False
        for i, phase in enumerate(phases, 1):
            if not isinstance(phase, dict):
                return False
            transitions = phase.get('transitions')
            if (type(phase.get('refresh')) is not int or phase['refresh'] != i
                    or type(phase.get('rootEvents')) is not int or phase['rootEvents'] != 0
                    or phase.get('nativeEvents') != []
                    or phase.get('sameClient') is not True or phase.get('current') is not True
                    or phase.get('projection') != 'CURRENT' or not isinstance(transitions, list)
                    or 'RESOLVING' not in transitions or not transitions or transitions[-1] != 'RESOLVED'):
                return False
        return True
    if case == 'I22-runtime-arguments-exit':
        cwd = data.get('expectedCwd')
        if not isinstance(cwd, str) or not cwd.replace('\\', '/').endswith('/r28 runtime Ω'):
            return False
        expected = runtime_fixture(cwd)
        return all(type(data.get(k)) is type(v) and data[k] == v for k, v in expected.items())
    if case == 'I23-empty-module-transition':
        phases = data.get('phases')
        if not isinstance(phases, list) or len(phases) != len(module_fixture()):
            return False
        return all(isinstance(actual, dict) and all(type(actual.get(k)) is type(v) and actual[k] == v
                    for k, v in expected.items()) for actual, expected in zip(phases, module_fixture()))
    if case == 'I24-incompatible-manifest-recovery':
        failure = data.get('failure')
        if not isinstance(failure, dict):
            return False
        codes = failure.get('exitCodes')
        return (failure.get('status') in ('FAILED', 'PARTIAL', 'STALE') and failure.get('cause') == 'TOOLCHAIN'
                and failure.get('description') == INCOMPATIBLE_REASON
                and failure.get('required') == '1.99rc2' and failure.get('running') == '1.27.5'
                and failure.get('local') is True and isinstance(codes, list) and bool(codes)
                and all(type(code) is int for code in codes) and any(code != 0 for code in codes)
                and data.get('restored') is True and data.get('status') == 'RESOLVED'
                and data.get('projection') == 'CURRENT' and data.get('current') is True)
    return False
