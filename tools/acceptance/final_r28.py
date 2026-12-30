#!/usr/bin/env python3
"""Reconcile the four extracted same-revision CI runs; not release approval."""
import argparse
from copy import deepcopy
import json
from pathlib import Path
import re
import sys

import matrix
import report
import r28_coverage

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'ci'))
import go_candidate
import check_go_platform as platform_check
from check_build import PLUGIN_IDS, check_log, check_plugin

BUILD_JOBS = {'build', 'go-host-checks (ubuntu-latest)', 'go-host-checks (windows-latest)'}
PROFILE_JOBS = {f'acceptance ({theme}, {scale})' for theme, scale in matrix.PROFILES}
MATRIX_JOB = 'R28 six-profile evidence gate'


def read_run(root, workflow, revision, expected):
    paths = list((root / workflow).glob('run-*/run.json'))
    if len(paths) != 1:
        raise ValueError(f'{workflow}: expected exactly one run.json, got {len(paths)}')
    path = paths[0]
    data = report.json_file(path)
    if data.get('headSha') != revision or data.get('status') != 'completed':
        raise ValueError(f'{workflow}: wrong revision or unfinished workflow')
    run_id = data.get('databaseId')
    if type(run_id) is not int or run_id <= 0 or path.parent.name != f'run-{run_id}':
        raise ValueError(f'{workflow}: invalid run identity')
    jobs = data.get('jobs')
    if not isinstance(jobs, list) or not all(isinstance(j, dict) for j in jobs):
        raise ValueError(f'{workflow}: missing jobs')
    names = [j.get('name') for j in jobs]
    if len(names) != len(expected) or set(names) != expected:
        raise ValueError(f'{workflow}: missing, duplicate or unexpected jobs: {names}')
    if any(j.get('status') != 'completed' for j in jobs):
        raise ValueError(f'{workflow}: unfinished job')
    statuses = {j['name']: j.get('conclusion') for j in jobs}
    if data.get('conclusion') != 'success' or any(s != 'success' for s in statuses.values()):
        raise ValueError(f'{workflow}: workflow/job did not pass: {statuses}')
    return path.parent, run_id


def native_evidence(directory, revision):
    raw, errors = report.read_native(directory)
    counts = {key: sum(r['status'] == status for r in raw)
              for key, status in (('pass', 'PASS'), ('fail', 'FAIL'), ('notRun', 'NOT_RUN'))}
    success = not errors and counts['pass'] == len(report.expected_cases('native'))
    expected = dict(suite='native', revision=revision, cases=raw, infrastructureErrors=errors,
                    success=success, r28=r28_coverage.coverage(raw, report.expected_cases('all'), errors), **counts)
    if report.json_file(directory / 'summary.json') != expected:
        raise ValueError('Native summary disagrees with raw JUnit/runner evidence')
    if not success:
        raise ValueError(f'Native raw evidence did not pass: {counts}, {errors}')
    return expected


def platform_evidence(folder, candidate, version):
    probe = report.json_file(folder / 'probe.json')
    source = probe['inputs']['build']
    go_candidate.compare(source, candidate)
    summary = report.json_file(folder / 'verification/summary.json')
    if (probe.get('revision') != candidate['commit'] or probe.get('staticPassed') is not True
            or source.get('available') is not True or summary.get('staticPassed') is not True
            or summary.get('sha256') != candidate['pluginSha256'] or summary.get('version') != version
            or not re.fullmatch(r'[0-9][A-Za-z0-9.+_-]*', version)
            or set(summary['targets']) != set(platform_check.TARGETS)):
        raise ValueError('Inconsistent platform probe or Verifier input')
    for role in platform_check.TARGETS:
        row = summary['targets'][role]
        info = report.json_file(folder / role / 'product-info.json')
        expected = platform_check.inspect(role, info)
        target = expected['target']
        if expected['errors']:
            raise ValueError(f"{role}: " + ', '.join(expected['errors']))
        for key, value in expected.items():
            if row.get(key) != value:
                raise ValueError(f'{role}: {key} disagrees with the product inventory or static check scope')
        if (row.get('verifierStatus') != 'PASS'
                or row.get('pluginSha256') != candidate['pluginSha256'] or row.get('stage') != 'compatible'
                or row.get('verdict') != platform_check.verdict(
                    folder / 'verification' / role, target, version)):
            raise ValueError(f'{role}: incorrect ZIP, IDE or Verifier verdict')
    return summary


def reconcile(root, revision):
    if not re.fullmatch(r'[0-9a-f]{40}', revision):
        raise ValueError('Expected full 40-character git revision')
    errors = []
    runs = {}
    native = None
    gui = None
    build = 'NOT_RUN'
    candidate = platform = version = None
    try:
        directory, runs['build'] = read_run(root, 'build', revision, BUILD_JOBS)
        for kind, name in [('plugins', 'plugin-build-reports/build-gradle.log'),
                           ('host', 'host-reports-ubuntu-latest-go1.27.5/host-gradle.log'),
                           ('host', 'host-reports-windows-latest-go1.27.5/host-gradle.log')]:
            check_log(kind, (directory / name).read_text(encoding='utf-8-sig'), windows='windows-latest' in name,
                      require_lint=kind == 'host')
        descriptor = check_plugin(directory / 'go-tools', PLUGIN_IDS['go'])
        version = descriptor.findtext('version', '')
        manifest = report.json_file(directory / 'plugin-build-reports/go-candidate.json')
        selected = go_candidate.validate(manifest, revision, runs['build'])
        source = report.json_file(directory / 'go-tools/go-source.json')
        go_candidate.compare(source, selected)
        plugin, = (directory / 'go-tools').glob('*.zip')
        if platform_check.digest(plugin) != selected['pluginSha256']:
            raise ValueError('go-tools: downloaded ZIP differs from Build pluginSha256')
        candidate = selected
        check_plugin(directory / 'remote-tools', PLUGIN_IDS['remote'])
        build = 'PASS'
    except (OSError, ValueError, TypeError, KeyError) as error:
        errors.append(f'Build/host: {error}')
    try:
        directory, runs['go-platform'] = read_run(root, 'go-platform', revision, {'verify'})
        if candidate is None:
            raise ValueError('Missing verified Build ZIP')
        platform = platform_evidence(directory / 'go-platform', candidate, version)
    except (OSError, ValueError, TypeError, KeyError, AttributeError) as error:
        errors.append(f'Platform: {error}')
    try:
        directory, runs['native-tests'] = read_run(root, 'native-tests', revision, {'native'})
        native = native_evidence(directory / 'go-native-report', revision)
    except (OSError, ValueError, TypeError, KeyError) as error:
        errors.append(f'Native: {error}')
    try:
        directory, runs['integration-tests'] = read_run(root, 'integration-tests', revision, PROFILE_JOBS | {MATRIX_JOB})
        names = {f'go-integration-report-all-scale-{scale}-{theme}' for theme, scale in matrix.PROFILES}
        actual = {p.name for p in directory.glob('go-integration-report-*') if p.is_dir()}
        if actual != names:
            raise ValueError(f'Unexpected profile artifact set: {sorted(actual)}')
        if candidate is None:
            raise ValueError('Missing verified Build ZIP')
        gui = matrix.aggregate(directory, revision, jobs_result='success', candidate=candidate)
        errors.extend('Integration/UI: ' + error for error in gui['infrastructureErrors'])
        if not gui['success'] or gui['architecture'] != 'amd64':
            raise ValueError('GUI matrix did not pass on Linux amd64')
        if report.json_file(directory / 'go-matrix-report/matrix-summary.json') != gui:
            raise ValueError('CI matrix summary disagrees with independent aggregation')
    except (OSError, ValueError, TypeError, KeyError) as error:
        errors.append(f'Integration/UI: {error}')
    if len(set(runs.values())) != len(runs):
        errors.append('Duplicate GitHub workflow run IDs')
    # Only independently validated actual native methods get linked results.
    # General product/host check names remain traceability, not guessed PASS.
    r28 = deepcopy(gui["r28"]) if gui is not None and not errors else r28_coverage.coverage([], report.expected_cases('all'))
    if not errors:
        native_status = {r['id']: r['status'] for r in native['cases']}
        for row in r28['cases']:
            row['linkedOtherResults'] = {case: native_status.get(case, 'NOT_RUN') for case in row['otherChecks']}
    expected = len(report.expected_cases('native')) + len(matrix.PROFILES) * len(report.expected_cases('all'))
    return dict(revision=revision, success=not errors, status='PASS' if not errors else 'FAIL',
                runs=runs, candidate=candidate, platform=platform, buildAndHost=build, native=native, gui=gui, expectedExecutions=expected,
                validatedPass=expected if not errors else 0, r28=r28, r28OriginalPass=0,
                r28ReleaseAccepted=False, errors=errors)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reports', type=Path, required=True, help='Extracted r29-final-6-<sha> directory')
    parser.add_argument('--revision', required=True)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    if not args.reports.is_dir():
        parser.error('Reports directory does not exist')
    try:
        result = reconcile(args.reports, args.revision)
    except ValueError as error:
        parser.error(str(error))
    output = args.output or args.reports / 'r28-final-summary.json'
    output.write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print(f"R28 executable gate: {result['status']} — {result['validatedPass']}/{result['expectedExecutions']} validated")
    for error in result['errors']:
        print(error)
    print('Original 92-case plan and release approval remain open.')
    return 0 if result['success'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
