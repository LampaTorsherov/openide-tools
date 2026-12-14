"""Traceability of the original approved 92-case plan, not a release PASS gate.

The approved plan is retained verbatim. Existing IDE lanes do not prove separate
A/C/V evidence; a passing linked scenario is not an original R28 acceptance.
"""
import hashlib
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
PLAN = HERE / 'r28_plan.json'
SOURCE = HERE.parents[1] / 'docs/R28_ACCEPTANCE_PLAN.md'
# SHA of the original approved archive member, independent of the mapping.
SOURCE_SHA256 = 'eafde7e5e80e933b4b5048ef6034645bd2b4139fb063842c52d2eacf47b0d440'


def source_rows(text):
    rows = []
    for line in text.splitlines():
        if not line.startswith('| ') or line.startswith('| ID |'):
            continue
        label, mode, scenario, expected = (part.strip() for part in line.strip('|').split('|'))
        rows.append(dict(id=label.split(' / ')[0], label=label, mode=mode, scenario=scenario, expected=expected))
    return rows


def load_plan(registered_cases, source=SOURCE, plan=PLAN):
    raw = source.read_bytes().replace(b'\r\n', b'\n')
    digest = hashlib.sha256(raw).hexdigest()
    data = json.loads(plan.read_text(encoding='utf-8'))
    if digest != SOURCE_SHA256 or data.get('sourceSha256') != digest or data.get('source') != 'docs/R28_ACCEPTANCE_PLAN.md':
        raise ValueError('R28 original approved plan hash mismatch')
    original = source_rows(raw.decode('utf-8'))
    rows = data.get('cases')
    if not isinstance(rows, list) or len(rows) != 92 or len(original) != 92:
        raise ValueError('Expected exactly 92 original R28 cases')
    if len({item['id'] for item in original}) != 92:
        raise ValueError('Duplicate original R28 IDs')
    for expected, row in zip(original, rows):
        if not isinstance(row, dict) or any(row.get(k) != v for k, v in expected.items()):
            raise ValueError('R28 mapping changed approved ID/mode/scenario/expected result')
        ide = row.get('ideCases')
        other = row.get('otherChecks')
        state = row.get('coverage')
        if (not isinstance(ide, list) or not all(isinstance(i, str) and i in registered_cases for i in ide)
                or len(ide) != len(set(ide)) or not isinstance(other, list)
                or not all(isinstance(i, str) and bool(i.strip()) for i in other)
                or len(other) != len(set(other)) or state not in ('PARTIAL', 'NOT_COVERED', 'COMPLETE_DESIGN')
                or (state == 'NOT_COVERED') != (not ide and not other)
                or not isinstance(row.get('assessment'), str) or not row['assessment'].strip()):
            raise ValueError(f"Invalid R28 mapping: {expected['id']}")
    return data


def coverage(records, registered_cases, errors=()):
    plan = load_plan(registered_cases)
    statuses = {r['id']: r['status'] for r in records}
    rows = []
    counts = dict(PARTIAL=0, NOT_COVERED=0, COMPLETE_DESIGN=0)
    for item in plan['cases']:
        counts[item['coverage']] += 1
        links = {case: statuses.get(case, 'NOT_RUN') for case in item['ideCases']}
        # Do not transfer a PASS from a run whose evidence did not validate.
        if errors:
            links = {case: 'NOT_RUN' if status == 'PASS' else status for case, status in links.items()}
        # Only native checks actually present in this report may have a result.
        other = {case: (statuses.get(case, 'NOT_RUN') if not errors or statuses.get(case) != 'PASS' else 'NOT_RUN')
                 for case in item['otherChecks']}
        rows.append(dict(item, linkedIDEResults=links, linkedOtherResults=other,
                         originalAcceptance='NOT_COVERED' if item['coverage'] == 'NOT_COVERED' else 'NOT_RUN'))
    return dict(source=plan['source'], sourceSha256=plan['sourceSha256'], counts=counts, total=len(rows),
                originalPass=0, releaseAccepted=False, cases=rows)
