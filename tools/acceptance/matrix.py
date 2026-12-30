#!/usr/bin/env python3
"""Aggregate six actual same-revision all-suite reports, without reusing old PASS.

Input is the extracted directory of downloaded GitHub Actions artifacts. This
validator does not run the IDE, and never modifies individual report files.
"""
import argparse
import json
from pathlib import Path
import re

import report
import go_candidate
import r28_coverage

PROFILES = [(theme, scale) for scale in ('1.0', '1.5', '2.0') for theme in ('dark', 'light')]


def aggregate(root, revision, system="Linux", jobs_result=None, *, candidate):
    candidate = go_candidate.validate(candidate, revision)
    if not re.fullmatch(r'[0-9a-f]{40}', revision):
        raise ValueError('Expected full 40-character git revision')
    if system not in ('Linux', 'Windows', 'Darwin'):
        raise ValueError('Unknown native matrix platform')
    errors = []
    if jobs_result is not None and jobs_result != 'success':
        errors.append(f'Profile jobs did not all succeed: {jobs_result}')
    profiles = {}
    seen_runs = set()
    architecture = None
    expected = report.expected_cases('all', include_cold=(system == 'Linux'))
    for path in sorted(root.rglob('summary.json')):
        try:
            summary = report.json_file(path)
            if summary.get('revision') != revision or summary.get('suite') != 'all':
                raise ValueError('wrong revision or suite')
            env = report.json_file(path.parent / 'ide-environment.json')
            runner = report.json_file(path.parent / 'runner.json')
            if runner.get('platform') != system:
                raise ValueError('wrong native OS for this matrix')
            arch = {'amd64': 'amd64', 'x86_64': 'amd64', 'arm64': 'aarch64', 'aarch64': 'aarch64'}.get(str(env.get('arch')).lower())
            if not arch or architecture is not None and arch != architecture:
                raise ValueError('wrong or mixed native architecture')
            profile = (env.get('themeRequested'), env.get('uiScaleRequested'))
            if profile not in PROFILES:
                raise ValueError('unexpected theme/scale')
            if profile in profiles:
                raise ValueError(f'duplicate profile {profile}')
            run_id = env.get('runId')
            if not isinstance(run_id, str) or not run_id or run_id in seen_runs:
                raise ValueError('missing or duplicate run ID')
            report.check_installations(path.parent, candidate, system == 'Linux', f'{profile[0]} {profile[1]}')
            records, lane_errors = report.read_ide(path.parent, 'all')
            if system == 'Linux':
                lint_id = next((r.get('withoutProblems') for r in records if r['id'] == report.LINT_SAVE), None)
                if not lint_id or lint_id in seen_runs:
                    raise ValueError('Missing or reused B5.2 Problems-disabled evidence')
                seen_runs.add(lint_id)
            counts = {key: sum(item['status'] == status for item in records)
                      for key, status in (('pass', 'PASS'), ('fail', 'FAIL'), ('notRun', 'NOT_RUN'))}
            success = not lane_errors and bool(records) and counts['pass'] == len(expected)
            features = report.feature_coverage(records, lane_errors)
            if features['editor-whole-file-format-undo-redo']['status'] == 'PASS':
                proof = report.json_file(path.parent / 'execution-traces/I12-editor-formatting-editor.json')
                features['editor-whole-file-format-undo-redo']['redoBehavior'] = proof['redoBehavior']
            if (summary.get('coverage') != features or summary.get('environment') != env or summary.get('cases') != records
                    or summary.get('infrastructureErrors') != lane_errors
                    or summary.get('r28') != r28_coverage.coverage(records, report.expected_cases('all'), lane_errors)
                    or summary.get('success') is not success
                    or any(summary.get(key) != value for key, value in counts.items())):
                raise ValueError('summary disagrees with raw report evidence')
            profiles[profile] = dict(theme=profile[0], scale=profile[1], runId=run_id,
                                     status='PASS' if success else 'FAIL', **counts,
                                     cases={item['id']: item['status'] for item in records},
                                     infrastructureErrors=lane_errors,
                                     report=path.relative_to(root).as_posix())
            seen_runs.add(run_id)
            architecture = arch
        except (OSError, ValueError, TypeError, KeyError) as error:
            errors.append(f'{path.relative_to(root)}: {error}')
    lanes = []
    for theme, scale in PROFILES:
        lanes.append(profiles.get((theme, scale), dict(theme=theme, scale=scale, status='NOT_RUN',
                                                       **{'pass': 0, 'fail': 0, 'notRun': len(expected)},
                                                       cases={case: 'NOT_RUN' for case in expected},
                                                       infrastructureErrors=[])))
    success = not errors and all(lane['status'] == 'PASS' for lane in lanes)
    totals = {key: sum(lane[key] for lane in lanes) for key in ('pass', 'fail', 'notRun')}
    r28 = r28_coverage.coverage([], report.expected_cases('all'))
    # Per-original-ID evidence from each profile, not a promotion to acceptance.
    for item in r28['cases']:
        item['profileResults'] = {
            f"{lane['theme']}-{lane['scale']}": {
                case: ('NOT_RUN' if lane['infrastructureErrors'] and lane['cases'].get(case) == 'PASS'
                       else lane['cases'].get(case, 'NOT_RUN')) for case in item['ideCases']}
            for lane in lanes}

    return dict(candidate=candidate, r28PlanCounts=r28['counts'], r28OriginalPass=0, r28ReleaseAccepted=False, r28=r28,
                revision=revision, suite='all', platform=system, architecture=architecture, expectedProfiles=len(PROFILES), casesPerProfile=len(expected),
                success=success, status='PASS' if success else 'FAIL' if errors or any(lane['status'] == 'FAIL' for lane in lanes) else 'NOT_RUN',
                profiles=lanes, infrastructureErrors=errors, **totals)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reports', required=True, type=Path, help='Extracted parent directory of six report artifacts')
    parser.add_argument('--platform', choices=('Linux', 'Windows', 'Darwin'), default='Linux', help='Do not mix reports from different OSes')
    parser.add_argument('--revision', required=True, help='Full git commit SHA shared by every run')
    parser.add_argument('--output', type=Path, help='Matrix summary JSON (default: matrix-summary.json in reports)')
    parser.add_argument('--jobs-result', choices=('success', 'failure', 'cancelled', 'skipped'), help='GitHub profile job aggregate status')
    parser.add_argument('--candidate', type=Path, help='Build go-candidate.json (default: workflow inputs)')
    parser.add_argument('--github-summary', type=Path)
    args = parser.parse_args()
    if not args.reports.is_dir():
        parser.error('Reports directory does not exist')
    try:
        candidate = report.json_file(args.candidate) if args.candidate else go_candidate.requested()
        result = aggregate(args.reports, args.revision, args.platform, args.jobs_result, candidate=candidate)
    except (ValueError, KeyError, OSError) as error:
        parser.error(str(error))
    output = args.output or args.reports / 'matrix-summary.json'
    output.write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    for lane in result['profiles']:
        print(f"{lane['theme']} {lane['scale']}: {lane['status']} ({lane['pass']}/{result['casesPerProfile']})")
        for error in lane['infrastructureErrors']:
            print(f'  {error}')
    for error in result['infrastructureErrors']:
        print(error)
    print(f"Matrix: {result['status']} — {result['pass']} PASS, {result['fail']} FAIL, {result['notRun']} NOT_RUN")
    if args.github_summary:
        with args.github_summary.open('a', encoding='utf-8') as stream:
            stream.write(f"## R28 {result['platform']} GUI matrix: {result['status']}\n\n")
            stream.write('| Theme | Scale | Status | PASS | FAIL | NOT_RUN |\n|---|---|---|---:|---:|---:|\n')
            for lane in result['profiles']:
                stream.write(f"| {lane['theme']} | {lane['scale']} | {lane['status']} | {lane['pass']} | {lane['fail']} | {lane['notRun']} |\n")
            stream.write(f"\nTotal: {result['pass']}/{result['expectedProfiles'] * result['casesPerProfile']} GUI outcomes. Native and host/build checks are separate. Original R28 release acceptance remains open.\n")
    return 0 if result['success'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
