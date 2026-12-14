#!/usr/bin/env python3
"""Fail-closed, portable report from native JUnit or actual IDE case records."""
import argparse
import html
import json
import math
from pathlib import Path
import xml.etree.ElementTree as ET

HERE = Path(__file__).resolve().parent
NATIVE_CASES = ['testDocumentLexicalInvalidation', 'testAdaptiveNativeFieldLayout',
                'testLiveDefaultRunTemplateApplyAndDetachedRoundTrip',
                'testBeforeLaunchStateRoundTrip', 'testGlobalSettingsDraftDoesNotPublish',
                'testEnvironmentDraftOperationPreservesValue']


# Feature coverage is intentionally narrower than product capability or the 92-case R28 plan.
# A feature outside this registry has no PASS inferred from a related scenario.
FEATURE_CASES = {
    'workspace-resolution-and-native-projection': ['I03-workspace'],
    'gopls-initialize': ['I04-gopls'],
    'native-build-run-test-tool-before-launch': ['I05-build', 'I06-run', 'I07-test', 'I08-tool', 'I09-before-launch'],
    'editor-definition-navigation': ['I10-editor-navigation'],
    'project-modal-observations': ['U02-project-structure'],
    'global-settings-search': ['U03-global-settings'],
    'native-run-manager-default-expanded': ['U04-run-build', 'U05-run-test', 'U06-run-tool'],
    'run-package-picker-refresh': ['U04-run-build'],
    'settings-apply-cancel': ['U07-settings-apply-cancel'],
    'populated-sdk-workspace-vendor': ['U08-populated-project'],
    'workspace-use-cancel-conflict-remove': ['U08-populated-project'],
    'wizard-modes-advanced-cancel': ['U09-new-project-wizard'],
}
UNCOVERED_FEATURES = [
    'all-92-R28-cases', 'editor-completion', 'editor-code-vision-and-gutters',
    'editor-format-organize-imports-undo', 'editor-semantic-colors-and-hover',
    'workspace-native-undo-and-replace', 'wizard-successful-create-and-negative-plan',
    'two-distinct-SDKs-and-reference-protected-removal', 'native-modify-options-toggle-matrix',
    'windows-macos-graphical-acceptance', 'all-theme-scale-combinations-same-revision',
]
MINIMUM_GEOMETRY = {'U02-project-structure': 28, 'U03-global-settings': 4,
                    'U04-run-build': 4, 'U05-run-test': 4, 'U06-run-tool': 4,
                    'U07-settings-apply-cancel': 1, 'U08-populated-project': 4,
                    'U09-new-project-wizard': 1}
REQUIRED_EVIDENCE = {
    'I10-editor-navigation': ['execution-traces/I10-editor-navigation-navigation.json',
                              'screenshots/I10-editor-navigation-declaration.png'],
    'U08-populated-project': ['execution-traces/U08-populated-project-fixture.json',
                               'screenshots/U08-populated-project-preview-cancel.png'],
    'U09-new-project-wizard': ['screenshots/U09-new-project-wizard-module.png',
                                'screenshots/U09-new-project-wizard-workspace.png'],
}


def feature_coverage(records, evidence_errors=()):
    statuses = {r['id']: r['status'] for r in records}
    coverage = {}
    for feature, ids in FEATURE_CASES.items():
        relevant = [statuses.get(id, 'NOT_RUN') for id in ids]
        state = ('FAIL' if 'FAIL' in relevant else 'NOT_RUN' if any(s != 'PASS' for s in relevant)
                 else 'PASS' if not evidence_errors else 'NOT_RUN')
        coverage[feature] = {'status': state, 'cases': ids}
    coverage.update({feature: {'status': 'NOT_COVERED', 'cases': []} for feature in UNCOVERED_FEATURES})
    return coverage


def expected_cases(suite):
    if suite == 'native':
        return NATIVE_CASES.copy()
    data = json.loads((HERE / 'cases.json').read_text())
    return data['integration'] + data['ui'] if suite == 'all' else data[suite]


def json_file(path):
    data = json.loads(path.read_text(encoding='utf-8'))
    if not isinstance(data, dict):
        raise ValueError(f'{path.name}: expected JSON object')
    return data


def result(id, status, seconds=0, error=None):
    elapsed = float(seconds)
    if not math.isfinite(elapsed) or elapsed < 0:
        raise ValueError(f'{id}: invalid duration')
    return {'id': id, 'status': status, 'seconds': elapsed, 'error': error}


def read_ide(report, suite):
    expected = expected_cases(suite)
    records, errors = {}, []
    try:
        run_id = json_file(report / 'runner.json').get('runId')
        if not isinstance(run_id, str) or not run_id:
            raise ValueError('missing run ID')
    except (OSError, ValueError) as error:
        run_id = None
        errors.append(f'runner identity: {error}')
    for path in sorted((report / 'cases').glob('*.json')):
        try:
            data = json_file(path)
            id = data['id']
            if not run_id or data.get('runId') != run_id:
                raise ValueError('case belongs to a different IDE run')
            if id not in expected or id != path.stem or id in records:
                raise ValueError(f'unexpected or duplicate case: {id}')
            status = data['status']
            if status not in ('PASS', 'FAIL') or status == 'PASS' and data.get('error'):
                raise ValueError(f'{id}: inconsistent result')
            records[id] = result(id, status, data['seconds'], data.get('error'))
        except (OSError, ValueError, KeyError, TypeError) as error:
            errors.append(f'{path.name}: {error}')
    for filename in ('runner.json', 'started.json', 'finished.json'):
        try:
            data = json_file(report / filename)
            if data.get('suite') != suite or not run_id or data.get('runId') != run_id:
                raise ValueError('suite or run ID mismatch')
            if filename == 'runner.json':
                if data.get('error'):
                    errors.append(str(data['error']))
                if data.get('startupSeen') is not True:
                    errors.append('Runner did not observe IDE startup')
                # A completed failing case is not also a runner failure. Verify
                # the runner's failure list independently instead of trusting it.
                if 'scenarioFailures' in data:
                    failed = data['scenarioFailures']
                    if (not isinstance(failed, list) or not all(isinstance(x, str) for x in failed)
                            or len(failed) != len(set(failed))
                            or set(failed) != {k for k, r in records.items() if r['status'] == 'FAIL'}):
                        errors.append('Runner scenario failures do not match failed cases')
            if filename == 'started.json' and data.get('phase') != 'project-activity':
                raise ValueError('invalid startup phase')
            if filename == 'finished.json':
                failed = data.get('failed')
                if not isinstance(failed, list) or set(failed) != {k for k, r in records.items() if r['status'] == 'FAIL'}:
                    errors.append('Completion marker does not match failed cases')
        except (OSError, ValueError, TypeError) as error:
            errors.append(f'{filename}: {error}')
    if (report / 'harness-error.json').exists():
        errors.append('IDE harness exception; see harness-error.json')
    if (report / 'ide-environment.json').is_file():
        try:
            metadata = json_file(report / 'ide-environment.json')
            if metadata.get('build') != '263.7307.200.5' or metadata.get('runId') != run_id:
                errors.append('IDE build or run ID mismatch in metadata')
            runner = json_file(report / 'runner.json')
            requested = runner.get('theme')
            if requested not in ('dark', 'light') or metadata.get('themeRequested') != requested or metadata.get('themeDark') is not (requested == 'dark') or not metadata.get('themeId'):
                errors.append('Requested native IDE theme was not verified')
            scale = runner.get('scale')
            actual = metadata.get('actualUiScale')
            if scale not in ('1.0', '1.5', '2.0') or metadata.get('uiScaleRequested') != scale or not isinstance(actual, (int, float)) or isinstance(actual, bool) or not math.isfinite(actual) or actual <= 0 or abs(actual - float(scale)) > 0.02:
                errors.append('Requested/actual IDE scale metadata missing or invalid')
            if metadata.get('fixture') != 'single-module-then-populated-v1':
                errors.append('Wrong or missing acceptance fixture identity')
        except (OSError, ValueError) as error:
            errors.append(f'IDE environment: {error}')
    else:
        errors.append('IDE environment verification missing')
    # The geometry cases must have evidence for every primary size/page. The
    # return to the original width is a distinct step, not an overwritten PNG.
    for id, minimum in MINIMUM_GEOMETRY.items():
        if records.get(id, {}).get('status') != 'PASS':
            continue
        geometry = [p for p in (report / 'geometry').glob(id + '-*.json') if p.stat().st_size]
        screenshots = [p for p in (report / 'screenshots').glob(id + '-*.png') if p.stat().st_size]
        if len(geometry) < minimum or len(screenshots) < minimum:
            errors.append(f'{id}: incomplete geometry/screenshots ({len(geometry)}/{len(screenshots)}, minimum {minimum})')
    for id, paths in REQUIRED_EVIDENCE.items():
        if records.get(id, {}).get('status') != 'PASS':
            continue
        for path in paths:
            evidence = report / path
            if not evidence.is_file() or not evidence.stat().st_size:
                errors.append(f'{id}: missing required evidence {path}')
                continue
            if evidence.suffix != '.json':
                continue
            try:
                data = json_file(evidence)
                valid = data.get('runId') == run_id
                if id == 'I10-editor-navigation':
                    offset, actual = data.get('declarationOffset'), data.get('actualOffset')
                    valid = valid and type(offset) is int and offset >= 0 and type(actual) is int and offset <= actual < offset + 5
                elif id == 'U08-populated-project':
                    valid = valid and data.get('modules') == ['example.invalid/acceptance', 'example.invalid/member'] and bool(data.get('registeredSdk')) and all(data.get(key) is True for key in ('vendorTransition', 'cancel', 'conflict', 'addAndRemoveUse'))
                if not valid:
                    errors.append(f'{id}: invalid scenario evidence {path}')
            except (OSError, ValueError, TypeError) as error:
                errors.append(f'{id}: {path}: {error}')
    # Reachability traces are emitted for each capture group (top/bottom + anchors).
    # A reported PASS cannot omit a reachability trace or hide a missing target.
    for id in ('U02-project-structure', 'U03-global-settings', 'U04-run-build', 'U05-run-test', 'U06-run-tool', 'U08-populated-project', 'U09-new-project-wizard'):
        if records.get(id, {}).get('status') != 'PASS':
            continue
        paths = list((report / 'execution-traces').glob(id + '-*-reachability.json'))
        if not paths:
            errors.append(f'{id}: missing reachability evidence')
        total_targets = 0
        for path in paths:
            try:
                data = json_file(path)
                if data.get('runId') != run_id or type(data.get('targets')) is not int or data['targets'] < 0 or type(data.get('reached')) is not int or data['reached'] != data['targets']:
                    errors.append(f'{id}: incomplete reachability evidence {path.name}')
                else:
                    total_targets += data['targets']
            except (OSError, ValueError, TypeError) as error:
                errors.append(f'{path.name}: {error}')
        if paths and total_targets == 0:
            errors.append(f'{id}: no active product controls measured')
    return [records.get(id, result(id, 'NOT_RUN', error='No completed case record')) for id in expected], errors


def read_native(report):
    expected = expected_cases('native')
    records, errors = {}, []
    for file in sorted((report / 'native-xml').rglob('TEST-*.xml')):
        try:
            tree = ET.parse(file)
            for case in tree.iter('testcase'):
                if not case.get('classname', '').endswith('.GoNativeAuditTest'):
                    continue
                id = case.get('name')
                if id not in expected or id in records:
                    errors.append(f'Unexpected or duplicate native test: {id}')
                    continue
                failure = case.find('failure')
                if failure is None:
                    failure = case.find('error')
                status = 'FAIL' if failure is not None else 'NOT_RUN' if case.find('skipped') is not None else 'PASS'
                records[id] = result(id, status, case.get('time', '0'),
                                     (failure.text or failure.get('message')) if failure is not None else None)
        except (ET.ParseError, OSError, ValueError, TypeError) as error:
            errors.append(f'{file.name}: {error}')
    try:
        gradle = json_file(report / 'native-runner.json')
        if gradle.get('exitCode') != 0:
            errors.append(f'Native Gradle task failed or did not run (exit {gradle.get("exitCode")})')
    except (OSError, ValueError) as error:
        errors.append(f'native-runner.json: {error}')
    return [records.get(id, result(id, 'NOT_RUN', error='No native JUnit result')) for id in expected], errors


def write_report(report, suite, records, errors, revision=None):
    summary = {'suite': suite, 'revision': revision, 'pass': sum(r['status'] == 'PASS' for r in records),
               'fail': sum(r['status'] == 'FAIL' for r in records),
               'notRun': sum(r['status'] == 'NOT_RUN' for r in records),
               'infrastructureErrors': errors, 'cases': records}
    success = not errors and bool(records) and all(r['status'] == 'PASS' for r in records)
    summary['success'] = success
    if suite != 'native':
        summary['coverage'] = feature_coverage(records, errors)
        try:
            summary['environment'] = json_file(report / 'ide-environment.json')
        except (OSError, ValueError):
            summary['environment'] = None
    (report / 'summary.json').write_text(json.dumps(summary, indent=2, ensure_ascii=False))
    # Missing/skipped cases are failures for the CI gate, while the actual
    # NOT_RUN status remains visible in JSON/HTML. No vacuous green suite.
    cases = records + ([result('infrastructure', 'FAIL', error='\n'.join(errors))] if errors else [])
    xml = ET.Element('testsuite', name=f'GoAcceptance.{suite}', tests=str(len(cases)),
                     failures=str(sum(r['status'] != 'PASS' for r in cases)),
                     time=str(sum(r['seconds'] for r in cases)))
    for r in cases:
        element = ET.SubElement(xml, 'testcase', classname=f'GoAcceptance.{suite}', name=r['id'], time=str(r['seconds']))
        if r['status'] != 'PASS':
            ET.SubElement(element, 'failure', message=r['status']).text = r['error'] or r['status']
    ET.ElementTree(xml).write(report / 'junit.xml', encoding='utf-8', xml_declaration=True)
    rows = ''.join(f'<tr><td>{html.escape(r["id"])}</td><td class="{r["status"]}">{r["status"]}</td>'
                   f'<td>{r["seconds"]:.2f}</td><td><pre>{html.escape(str(r["error"] or ""))}</pre></td></tr>' for r in records)
    coverage_rows = ''.join(f'<tr><td>{html.escape(name)}</td><td class="{item["status"]}">{item["status"]}</td><td>{html.escape(", ".join(item["cases"]))}</td></tr>'
                            for name, item in summary.get('coverage', {}).items())
    coverage_html = ('<h2>Feature coverage (this run only)</h2><table><thead><tr><th>Feature</th><th>Status</th><th>Cases</th></tr></thead><tbody>'
                     + coverage_rows + '</tbody></table>') if coverage_rows else ''
    files = ''.join(f'<li><a href="{html.escape(f.relative_to(report).as_posix(), quote=True)}">{html.escape(f.relative_to(report).as_posix())}</a></li>'
                    for f in sorted(report.rglob('*')) if f.is_file() and f.name not in ('report.html',) and not f.is_symlink())
    (report / 'report.html').write_text('''<!doctype html><meta charset="utf-8"><title>Go Tools acceptance</title>
<style>body{font:15px system-ui;max-width:1100px;margin:32px auto;padding:0 12px;color:#20242a}table{border-collapse:collapse;width:100%}
th,td{border-bottom:1px solid #ccc;padding:8px;text-align:left;vertical-align:top}pre{white-space:pre-wrap;overflow-wrap:anywhere;margin:0;font:12px monospace}
.PASS{color:#17643a}.FAIL{color:#aa2020}.NOT_RUN{color:#946300}a{color:#1b58a4}</style>'''
        + f'<h1>Go Tools acceptance · {html.escape(suite)}</h1><p>Revision: {html.escape(revision or "unknown")}</p>'
        + f'<h2>{"PASS" if success else "FAILED / INCOMPLETE"}</h2><p>{summary["pass"]} passed · {summary["fail"]} failed · {summary["notRun"]} not run</p>'
        + '<h3>Infrastructure</h3><pre>' + html.escape('\n'.join(errors) or 'No reported infrastructure error') + '</pre>'
        + '<table><thead><tr><th>Case</th><th>Status</th><th>Seconds</th><th>Diagnostics</th></tr></thead><tbody>' + rows
        + '</tbody></table>' + coverage_html + '<h2>Evidence files</h2><ul>' + files + '</ul>', encoding='utf-8')
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--suite', choices=('native', 'integration', 'ui', 'all'), required=True)
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--revision')
    parser.add_argument('--github-summary', type=Path)
    args = parser.parse_args()
    args.report.mkdir(parents=True, exist_ok=True)
    records, errors = read_native(args.report) if args.suite == 'native' else read_ide(args.report, args.suite)
    summary = write_report(args.report, args.suite, records, errors, args.revision)
    message = f'Acceptance {args.suite}: {summary["pass"]} PASS, {summary["fail"]} FAIL, {summary["notRun"]} NOT_RUN, {len(errors)} infrastructure errors'
    print(message)
    if args.github_summary:
        with args.github_summary.open('a') as stream:
            stream.write(f'### {message}\n\n| Case | Result |\n|---|---|\n' + ''.join(f'| {r["id"]} | {r["status"]} |\n' for r in records))
    return 0 if summary['success'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
