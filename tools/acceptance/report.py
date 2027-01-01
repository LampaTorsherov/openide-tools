#!/usr/bin/env python3
"""Fail-closed, portable report from native JUnit or actual IDE case records."""
import argparse
import hashlib
import html
import json
import math
import os
import re
from pathlib import Path
import xml.etree.ElementTree as ET

import editor_fixtures as editing
from editor_fixtures import FIXTURE_ID, FORMAT_BEFORE, valid_editor_evidence
from project_fixtures import CONFIGURED, INVALID as WIZARD_INVALID, SCREENSHOTS as PROJECT_SCREENSHOTS, WORKSPACE, WORKSPACE_CLICKS, valid_project_evidence
from run_fixtures import SDK, SCREENSHOTS as RUN_SCREENSHOTS, SUFFIX as RUN_SUFFIX, valid_run_evidence, SDK_CLICK_SEQUENCE, valid_sdk_click

from focus_fixtures import SCREENSHOTS as FOCUS_SCREENSHOTS, valid_focus_evidence
from r28_fixtures import SCREENSHOTS as F_SCREENSHOTS, valid_evidence as valid_f_evidence
from f2_fixtures import SCREENSHOTS as F2_SCREENSHOTS, valid_evidence as valid_f2_evidence
import r28_coverage
import batch_fixtures as batch
import save_fixtures as saves
import navigation_fixtures as nav
import refactoring_fixtures as b7
import isolation
import trust_fixtures as trust
import h13_fixtures as h13
import h14_fixtures as h14
import h15_fixtures as h15
import h16_fixtures as h16
import delve_fixtures as delve
import coverage_fixtures as cov
import trace_fixtures as trace
import opt_fixtures as opt
import cold_starts as cold
import go_candidate
from h_fixtures import same, SCREENSHOTS as H_SCREENSHOTS, valid_evidence as valid_h_evidence, valid_execution_traces as valid_h_execution_traces

HERE = Path(__file__).resolve().parent
NATIVE_CASES = ['testGoDebugRegistration', 'testDocumentLexicalInvalidation', 'testAdaptiveNativeFieldLayout',
                'testLiveDefaultRunTemplateApplyAndDetachedRoundTrip',
                'testBeforeLaunchStateRoundTrip', 'testGlobalSettingsDraftDoesNotPublish',
                'testEnvironmentDraftOperationPreservesValue', 'testMixedProjectGuardLeavesNativeModuleModel',
                'testGoCoverageSuiteRoundTrip', 'testGoCoverageConfigurationRoundTrip']


# Feature coverage is intentionally narrower than product capability or the 92-case R28 plan.
# A feature outside this registry has no PASS inferred from a related scenario.
ANALYZERS = 'U42-gopls-analyzers'
PROJECT_ANALYZERS = 'U43-project-analyzers'
GOPLS_SETTINGS = 'U44-gopls-settings'
ASSIGN_CATALOG = ['assign', 'On', 'Go Analysis']
ASSIGN_INPUT = FORMAT_BEFORE + '\nfunc G3Before(x, y int) int {\n\tx, y = x, x + 1\n\treturn y\n\treturn 3\n}\n'
ASSIGN_SHOTS = ('rule', 'problem', 'fix', 'applied', 'undo')
LINT_SETTINGS = 'U45-lint-settings'
LINT_SAVE = 'U46-lint-save'
PROFILE = 'I76-go-profiling'
PROFILE_METRICS = {'CPU': ['samples', 'cpu'],
                   'MEMORY': ['alloc_objects', 'alloc_space', 'inuse_objects', 'inuse_space'],
                   'import': ['contentions', 'delay']}
FEATURE_CASES = {
    'gopls-problems-quick-fix-cancel-and-undo': [ANALYZERS, PROJECT_ANALYZERS, GOPLS_SETTINGS],
    'lint-save-coalescing-preview-undo-and-recheck': [LINT_SAVE],
    'lint-optional-tool-settings-and-missing-executable': [LINT_SETTINGS],
    'lint-selection-concurrency-and-file-priority': [LINT_SETTINGS],
    'gopls-typed-options-exchange-and-live-warnings': [GOPLS_SETTINGS],
    'gopls-project-staticcheck-and-analyzer-precedence': [PROJECT_ANALYZERS],
    'gopls-analyzer-table-draft-and-apply': [ANALYZERS],
    'go-opt-escape-inlining-navigation-and-rerun': [opt.DECISIONS],
    'go-opt-assembly-stop-cli-and-source-roundtrip': [opt.ASSEMBLY],
    'go-trace-test-benchmark-failure-application-stop': [trace.CAPTURE],
    'go-trace-import-timeline-source-and-history': [trace.ANALYSIS],
    'go-trace-derived-profiles-and-cli-parity': [trace.ANALYSIS],
    'go-profile-benchmark-test-and-block-import': [PROFILE],
    'go-profile-recursion-views-and-source-line': [PROFILE],
    'go-profile-application-history-and-comparison': [PROFILE],
    'go-coverage-test-and-build-cli-parity': [cov.TEST, cov.BUILD],
    'go-coverage-report-history-and-cli-export': [cov.HISTORY],
    'go-coverage-actual-editor-markers-and-stale-invalidation': [cov.EDITOR],
    'go-coverage-failure-stop-parallel-special': [cov.FAILURE, cov.PARALLEL],
    'go-coverage-native-settings-and-chooser': [cov.SETTINGS, cov.CHOOSER],
    'go-coverage-native-import-and-confirmed-delete': [cov.IMPORT],
    'go-coverage-history-across-jvm-restarts': ['I51-cold-single-module'],
    'delve-native-launch-step-evaluate': list(delve.CASES),
    "native-same-line-usage-selection": [h16.USAGES],
    "live-custom-semantic-color-scheme": [h16.SCHEME],
    "native-sdk-editor-external-libraries": [h16.SDK],
    "live-native-theme-switch": [h16.THEME],
    'native-goenv-build-test-flags': [h15.FLAGS],
    'before-launch-native-cancellation': [h15.CANCEL],
    'native-sdk-disk-chooser': [h15.SDK],
    'project-semantic-local-environment': [h15.ENV],
    'before-launch-task-editor': [h15.TASK],
    'configured-effective-real-toolchain': [h14.TOOLCHAIN],
    'active-workspace-outside-use': [h14.WORKSPACE],
    'slow-proxy-native-demand-and-cancellation': [h14.SLOW],
    "cold-single-module-restored-and-empty": ["I51-cold-single-module"],
    "cold-independent-modules-restored-and-empty": ["I52-cold-independent-modules"],
    'native-navigation-effective-stdlib': [h13.STD],
    'actual-checksum-tls-refused-diagnostics': [h13.TRANSPORT],
    'native-run-context-selection-ambiguity': [h13.CONTEXT],
    'native-configure-gopls-action': [h13.CONFIGURE],
    'native-new-manifest-actions': [h13.MANIFEST],
    'owned-advanced-gopls-settings-rejection': [h13.ADVANCED],
    'wizard-git-module-without-sample': ['U31-wizard-git-no-sample'],
    'native-compiler-stop-concurrent-output-ownership': [batch.COMPILE],
    'native-trust-revocation-restoration': [batch.TRUST],
    'native-content-root-attach-exclude-detach': [batch.ROOTS],
    'actual-local-http-diagnostic-contexts-notice-dedup-recovery': [batch.HTTP],
    'native-sm-runner-passing-and-failing-subtest-tree': [batch.TREE],
    'native-gopls-process-identity-refresh-restart': [batch.PIDS],
    'native-settings-stale-draft-rejection-and-reopen': [batch.DRAFT],
    'real-local-replacement-alias-dedup-and-recovery': [batch.ALIASES],
    'actual-before-launch-order-and-disabled-task': [batch.ORDER],
    'workspace-resolution-and-native-projection': ['I03-workspace'],
    'gopls-initialize': ['I04-gopls'],
    'native-build-run-test-tool-before-launch': ['I05-build', 'I06-run', 'I07-test', 'I08-tool', 'I09-before-launch'],
    'two-completed-unchanged-refreshes-same-client-and-no-root-events': ['I21-unchanged-refresh'],
    'native-runtime-exit-7-argv-cwd-and-environment-overrides': ['I22-runtime-arguments-exit'],
    'automatic-empty-nested-module-and-package-transitions': ['I23-empty-module-transition'],
    'incompatible-local-toolchain-diagnostic-and-manifest-recovery': ['I24-incompatible-manifest-recovery'],
    'visible-single-hammer-transient-selected-build': ['I25-toolbar-build'],
    'failed-native-compile-preserves-real-old-artifact': ['I26-failed-build-old-artifact'],
    'external-only-editor-automatic-workspace-session-reconciliation': ['I27-external-editor-workspace-change'],
    'external-only-editor-sdk-switch-and-restoration-native-navigation-hover-completion': ['I27-external-editor-workspace-change'],
    'native-resolution-notification-action-routing-dismissal-and-recovery': ['U23-resolution-notifications'],
    'actual-icon-loader-rendering-and-file-provider-mapping': ['U24-native-icon-sheet'],
    'native-test-editor-debug-capability-boundary': ['U25-run-capability-boundary'],
    'root-manifest-deletion-recovery-and-root-subdir-build': ['I28-root-manifest-recovery'],
    'independent-module-failure-move-and-primary-build': ['I29-independent-module-isolation'],
    'native-file-library-multiple-and-foreign-build': ['I30-build-targets'],
    'native-test-pattern-benchmark-fuzz-retained-output': ['I31-test-modes'],
    'above-root-workspace-off-auto-explicit-recovery': ['I32-above-root-workspace'],
    'native-package-and-recursive-directory-test-scope-adjacent-source': ['I33-recursive-test-targets'],
    'native-secondary-sdk-policy-linker-arguments-parent-env-and-conflict-rejection': ['I34-run-overrides-and-conflicts'],
    'native-run-stop-child-exit-and-owned-staging-cleanup': ['I35-native-runtime-stop'],
    'native-failed-before-launch-tool-prevents-parent-start': ['I36-before-launch-failure-gates-parent'],
    'local-file-proxy-cold-cache-offline-vendor-and-mode-transitions': ['I38-local-proxy-vendor-modes'],
    'inconsistent-vendor-failure-no-fallback-repair-delete-recreate': ['I38-local-proxy-vendor-modes'],
    'native-navigation-to-selected-physical-dependency': ['I39-workspace-mvs-replacement'],
    'independent-versions-workspace-mvs-and-versioned-replacement': ['I39-workspace-mvs-replacement'],
    'independent-vendor-trees-vs-workspace-vendor-activation-and-restoration': ['I39-workspace-mvs-replacement'],
    'native-client-registration-burst-and-explicit-restart': ['I37-native-lifecycle-restart'],
    'native-multi-page-apply-cancel-restore-build-only-session-preservation': ['U29-project-multi-page-apply'],
    'wizard-configured-git-module-unicode-path-resolved-client': ['U28-wizard-configured-git-module'],
    'wizard-no-sample-and-empty-workspace': ['U26-wizard-module-no-sample', 'U27-wizard-empty-workspace'],
    'go-context-file-selection-diagnostics-and-navigation': [nav.CASE],
    'go-eight-native-hint-categories': [editing.HINT_CASE],
    'go-static-call-and-type-hierarchies': [nav.CASE],
    'go-native-type-structure-symbol-and-cross-package-navigation': [nav.CASE],
    'editor-definition-navigation': ['I10-editor-navigation'],
    'go-lexical-editing-scratch-and-postfix': [editing.EDIT_CASE],
    'editor-completion-cross-file-members': ['I11-editor-completion'],
    'editor-whole-file-format-undo-redo': ['I12-editor-formatting'],
    'editor-explicit-organize-imports-undo': ['I13-editor-imports'],
    'editor-auto-unused-imports-first-undo': ['I14-editor-auto-imports'],
    'editor-native-code-vision-and-gutter-counts': ['I15-editor-relations'],
    'editor-installed-default-semantic-and-lexical-colors': ['I16-editor-semantic-colors'],
    'editor-modifier-hover-definition-dismissal': ['I17-editor-hover'],
    'editor-completion-stdlib-auto-import': ['I18-editor-import-completion'],
    'editor-native-parameter-inlay-removal-and-restoration': ['I19-editor-inlay-lifecycle'],
    'editor-installed-relation-handler-and-chooser-navigation': ['I20-editor-relation-navigation'],
    'project-modal-observations': ['U02-project-structure'],
    'global-settings-search': ['U03-global-settings'],
    'native-run-manager-default-expanded': ['U04-run-build', 'U05-run-test', 'U06-run-tool'],
    'run-package-picker-refresh': ['U04-run-build'],
    'settings-apply-cancel': ['U07-settings-apply-cancel'],
    'populated-sdk-workspace-vendor': ['U08-populated-project'],
    'workspace-use-cancel-conflict-remove': ['U08-populated-project'],
    'wizard-modes-advanced-cancel': ['U09-new-project-wizard'],
    'workspace-local-replacement-cancel-native-undo-redo-remove': ['U10-workspace-replace-undo'],
    'wizard-invalid-plan-no-publication': ['U11-wizard-invalid-plans'],
    'wizard-create-native-module-workspace-empty': ['U12-wizard-create-module', 'U13-wizard-create-workspace', 'U14-wizard-create-empty'],
    'two-real-SDKs-native-switch-and-reference-protected-removal': ['U15-sdk-registry-switch'],
    'Go-specific-native-modify-options-toggle-apply-reopen-cancel': ['U16-run-build-options', 'U17-run-test-options', 'U18-run-tool-options'],
    'native-run-copy-detached-binding-serialization-and-model-delete': ['U19-run-local-bindings'],
    'keyboard-tab-and-reverse-focus-selected-project-global-run-forms': list(FOCUS_SCREENSHOTS),
    'solid-text-contrast-side-by-side-label-alignment-and-form-row-spacing': list(FOCUS_SCREENSHOTS),
}
UNCOVERED_FEATURES = [
    'go-coverage-exhaustive-toolbar-navigation-tooltip-and-scope-variants',
    'all-92-R28-cases', 'editor-completion-other-auto-import-variants',
    'editor-code-vision-gutter-hit-testing-method-relations-and-toggles',
    'editor-format-on-save-range-and-project', 'editor-auto-import-negative-controls',
    'editor-custom-color-scheme-and-hover-variants', 'editor-inlay-labels-and-other-hint-kinds',
    'workspace-versioned-replacement-and-use-undo', 'wizard-explicit-SDK-and-advanced-create-reopen',
    'native-content-root-attach-exclude-and-trust-transitions',
    'sdk-native-add-chooser-alias-invalid-and-multiple-project-references',
    'sdk-strict-incompatible-directive-recovery-and-toolchain-auto',
    'run-full-IDE-restart-template-reload-rename-collision-and-output-consent',
    'native-platform-log-options-and-other-run-target-test-mode-variants',
    'exhaustive-keyboard-navigation-and-nonfocusable-control-access',
    'visual-density-other-layouts-custom-painted-contrast-and-pixel-review',
    'all-theme-scale-combinations-same-revision',
]
WIZARD = 'U09-new-project-wizard'
WIZARD_PAGES = ('initial', 'module', 'module-no-sample', 'workspace', 'empty')
MINIMUM_GEOMETRY = {'U02-project-structure': 36, 'U03-global-settings': 4,
                    'U04-run-build': 4, 'U05-run-test': 4, 'U06-run-tool': 4,
                    'U07-settings-apply-cancel': 1, 'U08-populated-project': 4,
                    WIZARD: len(WIZARD_PAGES) + 1, 'U15-sdk-registry-switch': 6,
                    'U16-run-build-options': 2, 'U17-run-test-options': 2, 'U18-run-tool-options': 2}
COMPACT_PROJECT = 'U02-project-structure'
COMPACT_SETTINGS = 'U03-global-settings'
REQUIRED_EVIDENCE = {
    COMPACT_PROJECT: [f'{folder}/{COMPACT_PROJECT}-compact-{page}.{ext}' for page in ('Build', 'Environment')
                      for folder, ext in (('execution-traces', 'json'), ('screenshots', 'png'))],
    COMPACT_SETTINGS: [f'execution-traces/{COMPACT_SETTINGS}-compact.json',
                       *(f'screenshots/{COMPACT_SETTINGS}-compact-{tab}.png' for tab in ('Tools', 'Editor', 'Analyzers'))],
    LINT_SAVE: [f'execution-traces/{LINT_SAVE}-save.json', f'screenshots/{LINT_SAVE}-save.png'],
    LINT_SETTINGS: [f'execution-traces/{LINT_SETTINGS}-lint.json',
                    *(f'screenshots/{LINT_SETTINGS}-{label}.png' for label in ('missing', 'options'))],
    GOPLS_SETTINGS: [f'execution-traces/{GOPLS_SETTINGS}-options.json',
                     *(f'screenshots/{GOPLS_SETTINGS}-{label}-observed.png' for label in ASSIGN_SHOTS),
                     *(f'screenshots/{GOPLS_SETTINGS}-{label}.png' for label in ('application', 'project', 'effective'))],
    PROJECT_ANALYZERS: [f'execution-traces/{PROJECT_ANALYZERS}-layers.json',
                        *(f'screenshots/{PROJECT_ANALYZERS}-{label}.png' for label in ('global', 'project', 'severity'))],
    ANALYZERS: [f'execution-traces/{ANALYZERS}-analyzers.json', f'screenshots/{ANALYZERS}-catalog.png',
                f'screenshots/{ANALYZERS}-override.png', f'screenshots/{ANALYZERS}-compact.png'],
    **{case: [f'execution-traces/{case}-opt.json',
              *(f'screenshots/{case}-{label}-observed.png' for label in shots)] for case, shots in opt.SHOTS.items()},
    **{case: [f'execution-traces/{case}-trace.json',
              *(f'screenshots/{case}-{label}-observed.png' for label in shots)] for case, shots in trace.SHOTS.items()},
    PROFILE: [f'execution-traces/{PROFILE}-pprof.json',
              *(f'screenshots/{PROFILE}-{label}-observed.png' for label in (*PROFILE_METRICS, 'hot', 'tree', 'flame', 'source', 'history', 'comparison'))],
    'I10-editor-navigation': ['execution-traces/I10-editor-navigation-navigation.json',
                              'screenshots/I10-editor-navigation-declaration.png'],
    'U08-populated-project': ['execution-traces/U08-populated-project-fixture.json',
                               'screenshots/U08-populated-project-preview-cancel.png'],
    WIZARD: [f'screenshots/{WIZARD}-{phase}.png' for phase in (*WIZARD_PAGES, 'advanced-main-top')],
}
EDITOR_SCREENSHOTS = {
    'I11-editor-completion': ('lookup', 'inserted'),
    'I12-editor-formatting': ('before', 'after'),
    'I13-editor-imports': ('optimized', 'undo'),
    'I14-editor-auto-imports': ('optimized', 'undo'),
    'I15-editor-relations': ('1', '2', '3'),
    'I16-editor-semantic-colors': ('colors',),
    'I17-editor-hover': ('hover', 'dismissed'),
    'I18-editor-import-completion': ('lookup', 'inserted'),
    'I19-editor-inlay-lifecycle': ('initial', 'one-removed', 'all-removed', 'restored'),
    'I20-editor-relation-navigation': tuple(f'{kind}-{phase}' for kind in ('usages', 'forward', 'reverse')
                                             for phase in ('chooser', 'target')),
}
REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-editor.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in EDITOR_SCREENSHOTS.items()})
REQUIRED_EVIDENCE[editing.EDIT_CASE].extend((editing.EDIT_TRACE, *(editing.edit_shot(key) for key in editing.EDIT_SHOTS)))
REQUIRED_EVIDENCE[editing.HINT_CASE].extend((editing.HINT_TRACE, *(editing.hint_shot(k) for k in editing.HINT_SHOTS)))
REQUIRED_EVIDENCE[nav.CASE].extend((b7.TRACE, b7.SHOT))
REQUIRED_EVIDENCE[nav.CASE].extend((nav.CONTEXT, *(nav.context_shot(k) for k in nav.CONTEXT_SHOTS)))
REQUIRED_EVIDENCE[nav.CASE].extend((nav.HIERARCHY, *(nav.hierarchy_shot(key) for key in nav.HIERARCHY_SHOTS)))
REQUIRED_EVIDENCE[nav.CASE].extend((nav.TRACE, *(nav.shot(key) for key in nav.SHOTS)))
REQUIRED_EVIDENCE[saves.CASE].extend((saves.TRACE, saves.REPO))


REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-project.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in PROJECT_SCREENSHOTS.items()})

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-{RUN_SUFFIX[case]}.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in RUN_SCREENSHOTS.items()})


REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-keyboard.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in FOCUS_SCREENSHOTS.items()})

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-r28-f.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in F_SCREENSHOTS.items()})

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-r28-f2.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in F2_SCREENSHOTS.items()})

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-r28-h.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in H_SCREENSHOTS.items()})

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-batch.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in batch.SCREENSHOTS.items()})

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-h13.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in h13.SCREENSHOTS.items()})
SOURCE_ACTIONS = f'execution-traces/{h13.CONTEXT}-b8.json'
REQUIRED_EVIDENCE[h13.CONTEXT].extend((SOURCE_ACTIONS,
    *(f'screenshots/{h13.CONTEXT}-Run-Go-Generate-Directive-{choice}.png' for choice in ('confirm', 'cancel'))))

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-h14.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in h14.SCREENSHOTS.items()})

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-h15.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in h15.SCREENSHOTS.items()})

REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-delve.json',
                                 f'screenshots/{case}-breakpoint.png', f'screenshots/{case}-step.png',
                                 f'screenshots/{case}-completed.png'] for case in delve.CASES})
REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-coverage.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in cov.SCREENSHOTS.items()})
REQUIRED_EVIDENCE[delve.STOP].append(f'screenshots/{delve.STOP}-running.png')
for phase in ('function', 'disassembly'):
    REQUIRED_EVIDENCE[delve.ASSIGN].append(f'screenshots/{delve.ASSIGN}-{phase}.png')
REQUIRED_EVIDENCE.update({case: [f'execution-traces/{case}-h16.json',
    *(f'screenshots/{case}-{suffix}.png' for suffix in screenshots)]
    for case, screenshots in h16.SCREENSHOTS.items()})

def feature_coverage(records, evidence_errors=()):
    statuses = {r['id']: r['status'] for r in records}
    coverage = {}
    for feature, ids in FEATURE_CASES.items():
        relevant = [statuses.get(id, 'NOT_RUN') for id in ids]
        state = ('FAIL' if 'FAIL' in relevant else 'NOT_RUN' if any(s != 'PASS' for s in relevant)
                 else 'PASS' if not evidence_errors else 'NOT_RUN')
        coverage[feature] = {'status': state, 'cases': ids}
    lint = next((r for r in records if r['id'] == LINT_SAVE), {})
    if coverage[LINT_FEATURE]['status'] == 'PASS' or lint.get('live') == 'diagnostic-only':
        live = lint.get('live')
        coverage[LINT_FEATURE].update(live=live, status='PASS' if live == LINT_FULL else
                                      'PARTIAL' if live == 'diagnostic-only' else 'NOT_RUN')
    coverage.update({feature: {'status': 'NOT_COVERED', 'cases': []} for feature in UNCOVERED_FEATURES})
    return coverage


def expected_cases(suite, include_cold=True):
    if suite == 'native':
        return NATIVE_CASES.copy()
    data = json.loads((HERE / 'cases.json').read_text())
    main = data['integration'] + data['ui'] if suite == 'all' else data[suite]
    return main + (list(cold.TOPOLOGIES) if include_cold and suite in ('integration', 'all') else [])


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


# Message-bus listeners can fail without throwing into the scenario. Restrict
# attribution to the IDE's own plugin diagnostic, never arbitrary stack frames.
_GO_SEVERE = re.compile(
    r'^\d{4}-\d{2}-\d{2} .*?\s(?:SEVERE|ERROR) - [^\r\n]*? - Plugin to blame: '
    r'(Go Tools(?: CI Acceptance \(test only\))?) version:'
)


def go_plugin_errors(report):
    errors = []
    for path in sorted((report / 'logs').glob('idea.log*')):
        if path.name != 'idea.log' and not re.fullmatch(r'idea\.log\.\d+', path.name):
            continue
        try:
            with path.open(encoding='utf-8', errors='replace') as stream:
                for line_no, line in enumerate(stream, 1):
                    match = _GO_SEVERE.match(line)
                    if match:
                        errors.append(f'{path.name}:{line_no}: IDE attributed an error to {match[1]}')
        except OSError as error:
            errors.append(f'{path.name}: {error}')
    return errors


def valid_wizard_pages(directory, run_id, scale):
    """Require full simultaneous visibility after any native horizontal scroll on later pages."""
    def vector(value, count):
        return isinstance(value, list) and len(value) == count and all(type(x) is int for x in value)

    def overlaps(a, b):
        x, y, w, h = a
        u, v, p, q = b
        return x < u+p and u < x+w and y < v+q and v < y+h

    if scale not in ('1.0', '1.5', '2.0'):
        return False
    compact = None
    for phase in WIZARD_PAGES:
        page = json_file(directory / f'{WIZARD}-{phase}.json')
        w, h = page.get('width'), page.get('height')
        kind = {'workspace': 'WORKSPACE', 'empty': 'EMPTY'}.get(phase, 'MODULE')
        if (page.get('runId') != run_id or page.get('phase') != phase or page.get('kind') != kind
                or type(w) is not int or type(h) is not int or min(w, h) <= 0 or page.get('violations') != []
                or page.get('explicitSdk') is not (phase != 'initial') or type(page.get('git')) is not bool
                or page.get('sample') is not (phase in ('initial', 'module')) or type(page.get('locationLength')) is not int):
            return False
        clip, delta = page.get('rightClipBefore'), page.get('scrollX')
        if (type(clip) is not int or type(delta) is not int or not 0 <= clip <= delta
                or (clip == 0) != (delta == 0) or (phase == 'initial' and delta)):
            return False
        if phase == 'initial':
            compact = (min(w, int(800*float(scale)+0.5)), min(h, int(657*float(scale)+0.5)))
        elif (w, h) != compact or page['locationLength'] < 100 or page['git'] != (phase == 'module'):
            return False
        controls = page.get('controls')
        roles = {'kind', 'git', 'selector', 'add', 'detect', 'policy', 'help'}
        if kind == 'MODULE':
            roles.add('sample')
        if not isinstance(controls, dict) or set(controls) != roles:
            return False
        seen = []
        for role, row in controls.items():
            if (not isinstance(row, dict) or row.get('hit') is not True or not vector(row.get('bounds'), 4)
                    or not vector(row.get('visibleBounds'), 4) or row['bounds'] != row['visibleBounds']
                    or not vector(row.get('preferred'), 2)):
                return False
            x, y, width, height = row['bounds']
            if (min(x, y) < 0 or min(width, height) <= 0 or x+width > w or y+height > h
                    or any(overlaps(row['bounds'], other) for other in seen)):
                return False
            seen.append(row['bounds'])
            if role in ('add', 'detect'):
                if (row.get('text') != ('Add SDK…' if role == 'add' else 'Detect…')
                        or not 0 < row['preferred'][0] <= width or not 0 < row['preferred'][1] <= height):
                    return False
            if role == 'selector' and not 0 < row['preferred'][0] <= width:
                return False
        bottom = page.get('lastLineBottom')
        if (type(bottom) is not int or not 0 < bottom <= controls['help']['bounds'][3]
                or type(page.get('needsWrap')) is not bool or type(page.get('wrapped')) is not bool
                or page['needsWrap'] and not page['wrapped']):
            return False
    advanced = json_file(directory / f'{WIZARD}-advanced-main-top.json')
    reached = json_file(directory.parent / 'execution-traces' / f'{WIZARD}-advanced-main-reachability.json')
    return (advanced.get('violations') == [] and isinstance(advanced.get('nodes'), list) and bool(advanced['nodes'])
            and reached.get('runId') == run_id and type(reached.get('targets')) is int and reached['targets'] > 0
            and type(reached.get('reached')) is int and reached['reached'] == reached['targets'])


def valid_profile_evidence(data, traces, run_id):
    if (data.get('metrics') != PROFILE_METRICS or data.get('childExited') is not True or
            data.get('stagingRemoved') is not True or data.get('tabCountAfterStop') != 3):
        return False
    views = data.get('views')
    if (not isinstance(views, dict) or views.get('costs') != [0, 1] or
            not all(type(cost) is int for cost in views['costs']) or
            type(views.get('recursiveFrames')) is not int or views['recursiveFrames'] != 4 or
            type(views.get('expectedLine')) is not int or views['expectedLine'] < 1 or
            type(views.get('actualLine')) is not int or views['actualLine'] != views['expectedLine'] or
            not same(views.get('keyboard'), dict(recursiveFrames=4, metric=1, zoomContained=True, tabExit=True, source='Enter'))):
        return False
    management = data.get('management')
    if (not isinstance(management, dict) or management.get('delta') != [1, 0, -1] or
            not all(type(cost) is int for cost in management['delta']) or
            management.get('sourcePreserved') is not True or management.get('exportMatches') is not True or
            management.get('remaining') != 4 or management.get('privateOutput') is not True):
        return False
    application = json_file(traces / f'{PROFILE}-application.json')
    if (application.get('runId') != run_id or application.get('kind') != 'BUILD' or
            application.get('buildOnly') is not False or type(application.get('exitCode')) is not int or
            application['exitCode'] != 0 or 'APPLICATION_PPROF_OK' not in application.get('consolePrefix', '') or
            'Go profiling: Application,' not in application.get('consolePrefix', '') or
            application.get('handler') != 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution'):
        return False
    stop = json_file(traces / f'{PROFILE}-stop.json')
    if (stop.get('runId') != run_id or stop.get('kind') != 'TEST' or
            stop.get('handler') != 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution' or
            type(stop.get('exitCode')) is not int or stop['exitCode'] == 0 or
            'Go test execution stopped by user' not in stop.get('consolePrefix', '') or
            'See Go Profiles.' in stop['consolePrefix']):
        return False
    for kind, label in [('CPU', 'CPU'), ('MEMORY', 'Memory and allocations')]:
        trace = json_file(traces / f'{PROFILE}-{kind}.json')
        if (trace.get('runId') != run_id or trace.get('kind') != 'TEST' or
                type(trace.get('exitCode')) is not int or trace['exitCode'] != 0 or
                trace.get('handler') != 'io.github.lampatorsherov.openide.tools.go.GoNativeExecution' or
                f'Go profiling: {label},' not in trace.get('consolePrefix', '')):
            return False
    return True


def valid_analyzers(data):
    return (set(data) == {'runId', 'catalog', 'count', 'filtered', 'states', 'applied', 'cancelPreserved', 'restored', 'compact'}
            and same(data.get('catalog'), ASSIGN_CATALOG)
            and same(data.get('compact'), dict(rule='assign', override='Off', effective='Off', **{'from': 'Application'},
                                               filtersReached=4, summaryVisible=True, overrideVisible=True, staticcheckEnabled=[False, True]))
            and type(data.get('count')) is int and type(data.get('filtered')) is int
            and 0 < data['filtered'] < data['count'] <= 4096
            and data['states'] == ['Off', 'On', 'Inherit', 'On', 'Off', 'On']
            and all(data[key] is True for key in ('applied', 'cancelPreserved', 'restored')))


LINT_SOURCE = 'package autosave\n\n// teh spelling\nconst spelling = 1\n'
LINT_BEFORE_FORMAT = LINT_SOURCE.replace(' = ', '=  ')
LINT_FULL = 'preview-cancel-apply-recheck-undo'
LINT_FEATURE = 'lint-save-coalescing-preview-undo-and-recheck'


def valid_lint_probe(data):
    return (isinstance(data.get('version'), str) and re.fullmatch(r'unknown|\d+\.\d+(?:\.\d+)?', data['version'])
            and type(data.get('outputOverrides')) is int and data['outputOverrides'] > 0)


def valid_lint_save(data, root):
    fields = {'runId', 'disabled', 'live', 'restored'}
    if data.get('disabled') is not True or data.get('restored') is not True:
        return False
    mode = data.get('live')
    if mode in ('skipped-unavailable', 'skipped-unsupported'):
        return set(data) == fields
    if mode not in ('diagnostic-only', LINT_FULL):
        return False
    fields |= {'arguments', 'version', 'runs', 'expected', 'observed', 'dirtySkipped', 'manualPriority', 'pendingCanceled',
               'results', 'caret', 'stop', 'beforeFormat', 'saved', 'checked', 'outputOverrides',
               'originalFlags', 'formatFlags', 'restoredFlags'}
    shots = ['results']
    if mode == LINT_FULL:
        fields |= {'preview', 'rechecked', 'cancel', 'applied', 'undo'}
        shots.append('preview')
        if (type(data.get('rechecked')) is not int or data['rechecked'] != 2
                or data.get('cancel') != LINT_SOURCE
                or data.get('undo') not in (LINT_BEFORE_FORMAT, LINT_SOURCE)
                or data.get('applied') != LINT_SOURCE.replace('teh', 'the')):
            return False
    if (set(data) != fields or data['arguments'] != ['run', '--config=<path>', '--output.json.path=<path>',
                                                     '--path-mode=abs', '--fix=false', '.']
            or not valid_lint_probe(data) or data['stop'] != 'Canceled'
            or not saves.flags(data['originalFlags']) or not same(data['originalFlags'], data['restoredFlags'])
            or not same(data['formatFlags'], [True, False])
            or data['beforeFormat'] != LINT_BEFORE_FORMAT
            or data['saved'] != LINT_SOURCE or data['checked'] != LINT_SOURCE
            or type(data['caret']) is not int or data['caret'] != LINT_SOURCE.index('teh')
            or type(data['runs']) is not int or data['runs'] != 1
            or data['manualPriority'] is not True or data['dirtySkipped'] is not True or data['pendingCanceled'] is not True):
        return False
    for key in ('expected', 'observed'):
        if not same(data[key], [3, 4]):
            return False
    for label in shots:
        shot = root / 'screenshots' / f'{LINT_SAVE}-{label}-observed.png'
        if not shot.is_file() or not shot.stat().st_size or hashlib.sha256(shot.read_bytes()).hexdigest() != data[label]:
            return False
    return True


def valid_lint_settings(data, without_problems=False):
    fields = {'runId', 'missingDisabled', 'cancelPreserved', 'reopened', 'restored', 'live'}
    if (data.get('missingDisabled') is not True or data.get('cancelPreserved') is not True
            or data.get('restored') is not True or data.get('reopened') != 'NONE'):
        return False
    if data.get('live') in ('skipped-unavailable', 'skipped-unsupported'):
        return set(data) == fields
    return (set(data) == fields | {'version', 'outputOverrides', 'problems', 'workspace', 'selection',
                                   'ruleCount', 'defaults', 'filePriority'}
            and type(data['ruleCount']) is int and 2 <= data['ruleCount'] <= 1024
            and same(data['defaults'], ['--enable-only=errcheck', '--concurrency=2'])
            and data['filePriority'] is True and isinstance(data['selection'], str)
            and re.fullmatch('[0-9a-f]{64}', data['selection']) is not None
            and data['live'] == 'errcheck-editor-reopen-stale-clean' and valid_lint_probe(data)
            and data['problems'] is (not without_problems) and isinstance(data['workspace'], str)
            and re.fullmatch('[0-9a-f]{64}', data['workspace']) is not None)


def check_lint_pair(directory, runner, records):
    release = runner['lintRelease']
    if not isinstance(release, str) or not re.fullmatch(r'\d+\.\d+\.\d+', release):
        raise ValueError('Missing provisioned CLI release')
    other = directory / 'without-problems'
    second = json_file(other / 'runner.json')
    if (runner.get('withoutProblems') is not False or runner['runId'] == second['runId']
            or second.get('withoutProblems') is not True
            or any(second[k] != runner[k] for k in ('platform', 'arch', 'scale', 'theme', 'lintRelease'))):
        raise ValueError('Expected a distinct Problems-disabled profile on the same host')
    go_candidate.compare(json_file(other / 'go-candidate.json'), json_file(directory / 'go-candidate.json'))
    extra, errors = read_ide(other, 'ui', without_problems=True)
    failed = [f"{item['id']} {item['status']}" for item in extra if item['status'] != 'PASS']
    if errors or failed:
        raise ValueError('Problems-disabled run failed or incomplete: ' + ', '.join(failed + errors))
    counts = set()
    catalogs = set()
    for items in (records, {r['id']: r for r in extra}):
        if any(items[case].get('version') != release for case in (LINT_SETTINGS, LINT_SAVE)):
            raise ValueError('U45 and U46 must use the provisioned CLI')
        catalogs.add(items[LINT_SETTINGS].get('ruleCount'))
        counts.update(items[case]['outputOverrides'] for case in (LINT_SETTINGS, LINT_SAVE))
        if items[LINT_SAVE]['live'] != LINT_FULL:
            raise ValueError('PARTIAL: diagnostic-only, no verified fix cycle')
    if len(counts) != 1 or len(catalogs) != 1 or None in catalogs:
        raise ValueError('Different CLI capabilities across the lint checks')
    records[LINT_SAVE]['withoutProblems'] = second['runId']


def valid_assignment(proof):
    if not isinstance(proof, dict):
        return False
    shots = {label + 'Shot' for label in ASSIGN_SHOTS}
    expected = dict(catalog=ASSIGN_CATALOG, project=['On', 'On', 'Project'], severity='Warning',
                    draftCanceled=True, caret=ASSIGN_INPUT.index('x, y ='), action='Remove self-assignment',
                    problemCounts=[1, 1, 0, 1], before=ASSIGN_INPUT, cancel=ASSIGN_INPUT, undo=ASSIGN_INPUT,
                    applied=ASSIGN_INPUT.replace('x, y = x, x + 1', 'y = x + 1'),
                    disabled=ASSIGN_INPUT.replace('G3Before', 'G3After'))
    return (same({k: v for k, v in proof.items() if k not in shots}, expected)
            and all(isinstance(proof.get(k), str) and re.fullmatch('[0-9a-f]{64}', proof[k]) for k in shots))


def valid_gopls_settings(data):
    return (set(data) == {'runId', 'edits', 'before', 'after', 'diagnostic', 'cancelPreserved', 'restored'}
            and valid_assignment(data['diagnostic'])
            and data['edits'] == ['diagnosticsTrigger=Save', 'diagnosticsDelay=250ms', 'analysisProgressReporting=Off',
                                  'annotations.escape=Off', 'usePlaceholders=On']
            and data['before'] == {'assign': 'Warning', 'unreachable': 'Warning'}
            and data['after'] == {'unreachable': 'Warning'}
            and data['cancelPreserved'] is True and data['restored'] is True)


def valid_analyzer_layers(data):
    families = data.get('families')
    return (set(data) == {'runId', 'catalog', 'families', 'rows', 'severity', 'cancelPreserved', 'restored'}
            and same(data.get('catalog'), ASSIGN_CATALOG)
            and isinstance(families, dict) and set(families) == {'Go Analysis', 'Modernize', 'gopls', 'Staticcheck'}
            and all(type(n) is int and n > 0 for n in families.values()) and sum(families.values()) <= 4096
            and data['rows'] == ['S1002/On/On/Application', 'assign/Inherit/On/Server', 'S1002/Inherit/On/Application',
                                 'SA4000/Inherit/Off/Application · Staticcheck', 'SA4000/Inherit/On/Project · Staticcheck',
                                 'S1002/Inherit/On/Application', 'S1002/Off/Off/Project', 'SA4000/On/On/Project',
                                 'SA4000/On/On/Project', 'SA4000/Inherit/Off/Application · Staticcheck']
            and data['severity'] == 'Warning' and data['cancelPreserved'] is True and data['restored'] is True)


BEFORE_START = {'I09-before-launch': ('running', 'refused', 'throw', 'missing', 'native'), CONFIGURED: ('close',)}


def valid_before_start(phase, data, run_id):
    if phase == 'running':
        return same(data, dict(runId=run_id, held=True, released=1, completions=1,
                               exit=0, prepared=True, handler=batch.HANDLER))
    outcome, checks = data.get('outcome'), data.get('checks')
    if phase == 'native':
        # A pre-canceled profile has no state. Record the runner's response
        # separately from the controlled race and from an ordinary fresh launch.
        if outcome not in ('not-started', 'exception', 'no-event-by-guard') or not batch.positive(checks):
            return False
    elif phase not in ('refused', 'throw', 'missing', 'close') or outcome != phase or checks != (2 if phase == 'missing' else 1):
        return False
    guard = data.get('guardMillis')
    if type(guard) is not int or (guard < 10_000 if outcome == 'no-event-by-guard' else guard != 0):
        return False
    return type(checks) is int and same(data, dict(runId=run_id, outcome=outcome, allowParent=False,
        released=1, reusable=False, prepared=0, closed=phase == 'close', starts=0,
        refusals=int(outcome == 'not-started'), checks=checks, guardMillis=guard))


def check_installations(directory, candidate, include_cold, profile):
    installs = {'GUI': directory}
    if include_cold:
        installs.update({case: directory / 'cold-starts' / case for case in cold.TOPOLOGIES})
    for label, folder in installs.items():
        try:
            go_candidate.compare(json_file(folder / 'go-candidate.json'), candidate)
        except (ValueError, OSError) as error:
            raise ValueError(f'{profile} {label}: {error}') from error


def read_ide(report, suite, *, without_problems=False):
    expected = ['U01-environment', LINT_SETTINGS, LINT_SAVE] if without_problems else expected_cases(suite, include_cold=False)
    records, errors = {}, go_plugin_errors(report)
    system = None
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
            system, os_name = runner.get('platform'), metadata.get('os')
            os_prefix = {'Linux': 'Linux', 'Windows': 'Windows', 'Darwin': 'Mac OS X'}.get(system)
            if not os_prefix or not isinstance(os_name, str) or not os_name.startswith(os_prefix):
                errors.append('Requested/actual native OS mismatch')
            def arch(value):
                return {'x86_64': 'amd64', 'amd64': 'amd64', 'arm64': 'aarch64', 'aarch64': 'aarch64'}.get(str(value).lower())
            if not arch(runner.get('arch')) or arch(runner.get('arch')) != arch(metadata.get('arch')):
                errors.append('Requested/actual native architecture mismatch')
            if system in ('Windows', 'Darwin'):
                try:
                    sdk = json_file(report / 'native-sdk.json')
                    if (sdk.get('platform') != system or arch(sdk.get('arch')) != arch(metadata.get('arch'))
                            or not isinstance(sdk.get('archiveSha256'), str) or not re.fullmatch(r'[0-9a-f]{64}', sdk['archiveSha256'])
                            or not (report / 'desktop-prerequisite.png').is_file()
                            or 'Native desktop prerequisite PASS' not in (report / 'desktop-prerequisite.log').read_text(encoding='utf-8')):
                        raise ValueError('Missing or inconsistent native desktop prerequisite')
                except (OSError, ValueError, TypeError) as error:
                    errors.append(f'Native desktop prerequisite: {error}')
            requested = runner.get('theme')
            if requested not in ('dark', 'light') or metadata.get('themeRequested') != requested or metadata.get('themeDark') is not (requested == 'dark') or not metadata.get('themeId'):
                errors.append('Requested native IDE theme was not verified')
            scale = runner.get('scale')
            actual = metadata.get('actualUiScale')
            if scale not in ('1.0', '1.5', '2.0') or metadata.get('uiScaleRequested') != scale or not isinstance(actual, (int, float)) or isinstance(actual, bool) or not math.isfinite(actual) or actual <= 0 or abs(actual - float(scale)) > 0.02:
                errors.append('Requested/actual IDE scale metadata missing or invalid')
            if metadata.get('fixture') != FIXTURE_ID:
                errors.append('Wrong or missing acceptance fixture identity')
        except (OSError, ValueError) as error:
            errors.append(f'IDE environment: {error}')
    else:
        errors.append('IDE environment verification missing')
    if records.get(WIZARD, {}).get('status') == 'PASS':
        try:
            if not valid_wizard_pages(report / 'geometry', run_id, json_file(report / 'runner.json').get('scale')):
                errors.append(f'{WIZARD}: invalid initial or compact page geometry')
        except (OSError, ValueError) as error:
            errors.append(f'{WIZARD}: {error}')
    # The geometry cases must have evidence for every primary size/page. The
    # return to the original width is a distinct step, not an overwritten PNG.
    for id, minimum in MINIMUM_GEOMETRY.items():
        if records.get(id, {}).get('status') != 'PASS':
            continue
        geometry = [p for p in (report / 'geometry').glob(id + '-*.json') if p.stat().st_size]
        screenshots = [p for p in (report / 'screenshots').glob(id + '-*.png') if p.stat().st_size]
        if id in (COMPACT_PROJECT, COMPACT_SETTINGS):
            # Supplemental selection screenshots cannot replace a primary layout capture.
            stems = {p.stem for p in geometry}
            screenshots = [p for p in screenshots if p.stem in stems]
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
                elif id == COMPACT_PROJECT:
                    page = evidence.stem.rsplit('-', 1)[-1]
                    key, value = ('GOOS', 'allowed') if page == 'Build' else ('GOPATH', 'masked')
                    valid = same(data, dict(runId=run_id, page=page, key=key, value=value,
                                            fullContext=True, inputMatched=True, readable=True))
                elif id == COMPACT_SETTINGS:
                    valid = same(data, dict(runId=run_id, visits=['Tools', 'Editor', 'Analyzers'],
                                            singleRow=True, ordered=True, selectedVisible=True))
                elif path == editing.EDIT_TRACE:
                    valid = valid and editing.valid_editing(data, report, run_id)
                elif path == editing.HINT_TRACE:
                    valid = valid and editing.valid_categories(data, report, run_id)
                elif path == SOURCE_ACTIONS:
                    valid = same(data, dict(runId=run_id, source='main.go', test='context_test.go', exits=[0], line='4'))
                elif path == b7.TRACE:
                    valid = valid and b7.valid(data, report, run_id)
                elif path == nav.CONTEXT:
                    valid = valid and nav.valid_context(data, report, run_id)
                elif path == nav.HIERARCHY:
                    valid = valid and nav.valid_hierarchy(data, report, run_id)
                elif path == nav.TRACE:
                    valid = valid and nav.valid(data, report, run_id)
                elif path == saves.TRACE:
                    valid = valid and saves.valid(data, report)
                elif path == saves.REPO:
                    files = saves.expected_files(json_file(report / saves.TRACE))
                    valid = same(data, dict(runId=run_id, files=files, refs=[], remotes=[], index=saves.BASE))
                elif id in EDITOR_SCREENSHOTS:
                    valid = valid and valid_editor_evidence(id, data)
                elif id in PROJECT_SCREENSHOTS:
                    valid = valid and valid_project_evidence(id, data)
                    if valid and id == WIZARD_INVALID:
                        for name, row in data['plans'].items():
                            observation = json_file(report / 'geometry' / f'{id}-{name}.json')
                            if not same(observation, dict(runId=run_id, case=name, layout=row['layout'])):
                                valid = False
                                break
                elif id in RUN_SCREENSHOTS:
                    valid = valid and valid_run_evidence(id, data)
                    if valid and id == SDK:
                        recovery = json_file(evidence.with_name(f'{id}-b12.json'))
                        valid = recovery.get('runId') == run_id and same(recovery.get('phases'), data['recovery'])
                elif id in FOCUS_SCREENSHOTS:
                    valid = valid and valid_focus_evidence(id, data)
                    if valid:
                        for group, row in data['groups'].items():
                            if isinstance(row, dict):
                                for delegate in row['browseShortcuts']:
                                    shot = evidence.parent.parent / 'screenshots' / f"{id}-{group.replace(' ', '-')}-browse-{delegate['fieldIndex']}.png"
                                    if not shot.is_file() or not shot.stat().st_size:
                                        valid = False
                elif id in F_SCREENSHOTS:
                    valid = valid and valid_f_evidence(id, data)
                elif id in F2_SCREENSHOTS:
                    valid = valid and valid_f2_evidence(id, data)
                elif id in H_SCREENSHOTS:
                    valid = valid and valid_h_evidence(id, data, system) and valid_h_execution_traces(id, data, evidence.parent, run_id)
                elif id in batch.SCREENSHOTS:
                    valid = valid and batch.valid_evidence(id, data) and batch.valid_execution_traces(id, data, evidence.parent, run_id)
                elif id in (LINT_SAVE, LINT_SETTINGS):
                    valid = valid and (valid_lint_save(data, report) if id == LINT_SAVE else
                                       valid_lint_settings(data, without_problems))
                    if valid and id == LINT_SETTINGS and 'workspace' in data:
                        results = report / 'screenshots' / f'{id}-results.png'
                        valid = results.is_file() and results.stat().st_size > 0
                        for key in ('workspace', 'selection'):
                            shot = report / 'screenshots' / f'{id}-{key}-observed.png'
                            valid = (valid and shot.is_file() and shot.stat().st_size > 0
                                     and hashlib.sha256(shot.read_bytes()).hexdigest() == data[key])
                    if valid:
                        records[id].update({k: data[k] for k in ('live', 'version', 'outputOverrides', 'problems',
                                                                   'ruleCount', 'defaults', 'filePriority') if k in data})
                elif id == GOPLS_SETTINGS:
                    valid = valid and valid_gopls_settings(data)
                    if valid:
                        for label in ASSIGN_SHOTS:
                            shot = report / 'screenshots' / f'{id}-{label}-observed.png'
                            if not shot.is_file() or hashlib.sha256(shot.read_bytes()).hexdigest() != data['diagnostic'][label + 'Shot']:
                                valid = False
                                break
                elif id == PROJECT_ANALYZERS:
                    valid = valid and valid_analyzer_layers(data)
                elif id == ANALYZERS:
                    valid = valid and valid_analyzers(data)
                elif id in h13.SCREENSHOTS:
                    valid = valid and h13.valid_evidence(id, data) and h13.valid_traces(id, data, evidence.parent, run_id)
                elif id in h14.SCREENSHOTS:
                    valid = valid and h14.valid_evidence(id, data) and h14.valid_traces(data, evidence.parent, run_id, id)
                elif id in opt.SHOTS:
                    valid = valid and opt.valid_evidence(id, data, evidence.parent, run_id)
                elif id in trace.SHOTS:
                    valid = valid and trace.valid_evidence(id, data, evidence.parent, run_id)
                elif id == PROFILE:
                    valid = valid and valid_profile_evidence(data, evidence.parent, run_id)
                elif id in cov.SCREENSHOTS:
                    valid = valid and cov.valid_evidence(id, data) and cov.valid_traces(id, evidence.parent, run_id)
                elif id in delve.CASES:
                    valid = valid and delve.valid_evidence(id, data)
                elif id in h16.SCREENSHOTS:
                    valid = valid and h16.valid_evidence(id, data)
                elif id in h15.SCREENSHOTS:
                    valid = valid and h15.valid_evidence(id, data) and h15.valid_traces(id, evidence.parent, run_id)
                elif id == 'U08-populated-project':
                    valid = valid and data.get('modules') == ['example.invalid/acceptance', 'example.invalid/member'] and bool(data.get('registeredSdk')) and all(data.get(key) is True for key in ('vendorTransition', 'cancel', 'conflict', 'addAndRemoveUse'))
                if not valid:
                    errors.append(f'{id}: invalid scenario evidence {path}')
            except (OSError, ValueError, TypeError) as error:
                errors.append(f'{id}: {path}: {error}')
    if system == 'Linux':
        for case, phases in BEFORE_START.items():
            if records.get(case, {}).get('status') != 'PASS':
                continue
            for phase in phases:
                path = report / 'execution-traces' / f'{case}-b14-{phase}.json'
                try:
                    if not valid_before_start(phase, json_file(path), run_id):
                        errors.append(f'{case}: invalid startup evidence {path.name}')
                except (OSError, ValueError, TypeError) as error:
                    errors.append(f'{case}: {path.name}: {error}')
        for case, phases in trust.PHASES.items():
            if records.get(case, {}).get('status') != 'PASS':
                continue
            for phase in phases:
                path = report / 'execution-traces' / trust.trace_name(case, phase)
                try:
                    observation = json_file(path)
                    if not trust.valid(phase, observation, run_id):
                        errors.append(f'{case}: invalid trust evidence {path.name}')
                    elif phase in ('build', 'test', 'tool', 'other'):
                        execution = json_file(path.with_name(f'{case}-b11-{phase}.json'))
                        if not trust.execution_matches(phase, observation, execution):
                            errors.append(f'{case}: execution disagrees with {path.name}')
                except (OSError, ValueError, TypeError) as error:
                    errors.append(f'{case}: {path.name}: {error}')
    # Every workspace confirmation/entry action must reach the native button.
    # U10 additionally exercises the Settings entry and replacement form; a
    # successful graph alone cannot establish that the real click was delivered.
    click_contracts = {
        'U08-populated-project': {(phase, 'preview'): button for phase, button in
                                 (('cancel', 'Cancel'), ('conflict', 'OK'), ('add', 'OK'), ('remove', 'OK'))},
        WORKSPACE: WORKSPACE_CLICKS,
    }
    for case, contract in click_contracts.items():
        if records.get(case, {}).get('status') != 'PASS':
            continue
        paths = {p.name: p for p in (report / 'execution-traces').glob(case + '-*-click.json')}
        expected_clicks = {f'{case}-{phase}-{role}-click.json': (phase, button)
                           for (phase, role), button in contract.items()}
        if set(paths) != set(expected_clicks):
            errors.append(f'{case}: missing or extra workspace click traces')
        for name, (phase, button) in expected_clicks.items():
            if name not in paths:
                continue
            try:
                data = json_file(paths[name])
                point = data.get('point')
                if not (data.get('runId') == run_id and data.get('phase') == phase
                        and data.get('button') == button and data.get('aimed') is True
                        and data.get('observation') == 'AWT_PRE_DISPATCH'
                        and data.get('events') == ['press', 'release', 'action']
                        and isinstance(point, list) and len(point) == 2 and all(type(v) is int for v in point)
                        and all(type(data.get(k)) is int and data[k] == 1 for k in ('pressed', 'released', 'actions'))):
                    errors.append(f'{case}: invalid workspace click evidence {name}')
            except (OSError, ValueError, TypeError) as error:
                errors.append(f'{case}: {name}: {error}')
    # All actual U15 selections must have independent physical press/release
    # evidence. The draftSecondary guard deliberately observes retention, not a
    # second click of an already selected SDK.
    sdk_case = 'U15-sdk-registry-switch'
    if records.get(sdk_case, {}).get('status') == 'PASS':
        paths = {p.name: p for p in (report / 'execution-traces').glob(sdk_case + '-row-*-click.json')}
        expected_clicks = {f'{sdk_case}-row-{i}-click.json': (i, sdk_index)
                           for i, sdk_index in enumerate(SDK_CLICK_SEQUENCE, 1)}
        if set(paths) != set(expected_clicks):
            errors.append(f'{sdk_case}: missing or extra physical selection traces')
        for name, (attempt, sdk_index) in expected_clicks.items():
            if name not in paths:
                continue
            try:
                data = json_file(paths[name])
                if not valid_sdk_click(data, run_id, attempt, sdk_index):
                    errors.append(f'{sdk_case}: invalid physical selection evidence {name}')
            except (OSError, ValueError, TypeError) as error:
                errors.append(f'{sdk_case}: {name}: {error}')
    # Reachability traces are emitted for each capture group (top/bottom + anchors).
    # A reported PASS cannot omit a reachability trace or hide a missing target.
    for id in ('U02-project-structure', 'U03-global-settings', 'U04-run-build', 'U05-run-test', 'U06-run-tool', 'U08-populated-project', 'U09-new-project-wizard',
               'U15-sdk-registry-switch', 'U16-run-build-options', 'U17-run-test-options', 'U18-run-tool-options'):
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
    # Cold cases belong to separate JVMs and have their own completion and
    # process evidence. Never fold their results into the primary JVM's marker.
    if system == 'Linux' and suite in ('integration', 'all'):
        expected = expected_cases(suite)
        runner = json_file(report / 'runner.json')
        fixture_ids = set()
        for id in cold.TOPOLOGIES:
            directory = report / 'cold-starts' / id
            if not (directory / 'case.json').is_file():
                continue  # explicit NOT_RUN below
            try:
                case = cold.validate_case(directory, id, run_id, runner.get('theme'), runner.get('scale'))
                if case['fixtureId'] in fixture_ids:
                    raise ValueError('reused cold fixture')
                fixture_ids.add(case['fixtureId'])
                records[id] = result(id, case['status'], case['seconds'], case['error'])
            except (OSError, ValueError, KeyError, TypeError) as error:
                errors.append(f'{id}: {error}')
    elif suite in ('integration', 'all') and system not in ('Windows', 'Darwin'):
        # Missing/malformed native environment is not permission to omit cases.
        expected = expected_cases(suite)
    if suite in ('ui', 'all') and not without_problems and run_id:
        try:
            runner = json_file(report / 'runner.json')
            if 'lintRelease' in runner:
                check_lint_pair(report, runner, records)
        except (KeyError, OSError, TypeError, ValueError) as error:
            errors.append(f'B5.2: {error}')
    for case in (isolation.MODULES, isolation.SDK):
        if records.get(case, {}).get('status') == 'PASS':
            outcome = isolation.outcome(case, report / 'execution-traces', run_id)
            if outcome != 'PASS':
                message = isolation.UNAVAILABLE if outcome == 'NOT_RUN' else 'B3.4 missing or inconsistent transition evidence'
                records[case] = result(case, outcome, records[case]['seconds'], message)
    return [records.get(id, result(id, 'NOT_RUN', error='No completed case record')) for id in expected], errors


def read_native(report):
    expected = expected_cases('native')
    records, errors = {}, []
    for file in sorted((report / 'native-xml').rglob('TEST-*.xml')):
        try:
            tree = ET.parse(file)
            for case in tree.iter('testcase'):
                classname = case.get('classname', '').rsplit('.', 1)[-1]
                if classname not in {'GoNativeAuditTest', 'GoMixedNativeAuditTest'}:
                    continue
                id = case.get('name')
                mixed = id == 'testMixedProjectGuardLeavesNativeModuleModel'
                if id not in expected or id in records or mixed != (classname == 'GoMixedNativeAuditTest'):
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
    summary['r28'] = r28_coverage.coverage(records, expected_cases('all'), errors)
    if suite != 'native':
        summary['coverage'] = feature_coverage(records, errors)
        # Both native Redo modes are PASS; record the observed mode separately.
        if summary['coverage']['editor-whole-file-format-undo-redo']['status'] == 'PASS':
            proof = json_file(report / 'execution-traces/I12-editor-formatting-editor.json')
            summary['coverage']['editor-whole-file-format-undo-redo']['redoBehavior'] = proof['redoBehavior']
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
    def diagnostics(record):
        details = [str(record.get('error') or '')]
        if 'live' in record:
            details.append(f"{record['live']} · {record.get('version', '—')}")
        if 'withoutProblems' in record:
            details.append("Verified again without Problems View")
        return html.escape('\n'.join(filter(None, details)))

    rows = ''.join(f'<tr><td>{html.escape(r["id"])}</td><td class="{r["status"]}">{r["status"]}</td>'
                   f'<td>{r["seconds"]:.2f}</td><td><pre>{diagnostics(r)}</pre></td></tr>' for r in records)
    coverage_rows = ''.join(f'<tr><td>{html.escape(name)}</td><td class="{item["status"]}">{item["status"]}</td><td>{html.escape(", ".join(item["cases"]) + (" · " + item["redoBehavior"] if "redoBehavior" in item else ""))}</td></tr>'
                            for name, item in summary.get('coverage', {}).items())
    coverage_html = ('<h2>Feature coverage (this run only)</h2><table><thead><tr><th>Feature</th><th>Status</th><th>Cases</th></tr></thead><tbody>'
                     + coverage_rows + '</tbody></table>') if coverage_rows else ''
    r28_rows = ''.join(f'<tr><td>{html.escape(item["id"])}</td><td>{html.escape(item["mode"])}</td>'
                       f'<td>{html.escape(item["coverage"])}</td><td>{html.escape(item["originalAcceptance"])}</td>'
                       f'<td>{html.escape(", ".join(case + ": " + status for case, status in item["linkedIDEResults"].items()))}</td>'
                       f'<td>{html.escape(", ".join(case + ": " + status for case, status in item["linkedOtherResults"].items()))}</td>'
                       f'<td>{html.escape(item["assessment"])}</td></tr>' for item in summary['r28']['cases'])
    r28_html = ('<h2>Original 92-case R28 plan — traceability only</h2><p>No original release PASS inferred from linked scenarios.</p>'
                '<table><thead><tr><th>ID</th><th>Mode</th><th>Coverage design</th><th>Original acceptance</th>'
                '<th>Linked IDE checks</th><th>Other checks</th><th>Assessment / gaps</th></tr></thead><tbody>'
                + r28_rows + '</tbody></table>')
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
        + '</tbody></table>' + coverage_html + r28_html + '<h2>Evidence files</h2><ul>' + files + '</ul>', encoding='utf-8')
    return summary


def infrastructure_summary(errors):
    if not errors:
        return ''
    details = '\n'.join(str(error) for error in errors)
    return '### Infrastructure\n\n<pre>' + html.escape(details[:8192]) + '</pre>\n\n'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--suite', choices=('native', 'integration', 'ui', 'all'), required=True)
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--revision')
    parser.add_argument('--github-summary', type=Path)
    parser.add_argument('--lint-ci', action='store_true')
    args = parser.parse_args()
    args.report.mkdir(parents=True, exist_ok=True)
    records, errors = read_native(args.report) if args.suite == 'native' else read_ide(args.report, args.suite)
    if args.suite != 'native':
        try:
            runner = json_file(args.report / 'runner.json')
            if args.lint_ci and args.suite in ('ui', 'all') and (
                    not runner.get('lintRelease') or runner['lintRelease'] != os.environ.get('GO_LINT_RELEASE')):
                errors.append('B5.2: missing or mismatched provisioned release')
            candidate = go_candidate.validate(go_candidate.requested(), args.revision or '')
            check_installations(args.report, candidate, args.suite != 'ui' and runner['platform'] == 'Linux',
                                f"{runner['theme']} {runner['scale']}")
        except (KeyError, ValueError, OSError) as error:
            errors.append(f'Go Tools installation: {error}')
    summary = write_report(args.report, args.suite, records, errors, args.revision)
    message = f'Acceptance {args.suite}: {summary["pass"]} PASS, {summary["fail"]} FAIL, {summary["notRun"]} NOT_RUN, {len(errors)} infrastructure errors'
    print(message)
    if args.github_summary:
        with args.github_summary.open('a') as stream:
            if args.suite in ('ui', 'all'):
                for record in records:
                    if record['id'] == LINT_SETTINGS and record.get('filePriority') is True:
                        stream.write(f"B5.4 · {record['ruleCount']} linters · {' '.join(record['defaults'])} · file priority verified\n\n")
                    if record['id'] in (LINT_SAVE, LINT_SETTINGS):
                        stream.write(f"{record['id']} · {record.get('version', '—')} · {record.get('live', 'NOT_RUN')}\n\n")
            if any(r['error'] == isolation.UNAVAILABLE for r in records):
                stream.write(isolation.UNAVAILABLE + '\n\n')
            stream.write(infrastructure_summary(errors))
            stream.write(f'### {message}\n\n| Case | Result |\n|---|---|\n' + ''.join(f'| {r["id"]} | {r["status"]} |\n' for r in records))
    return 0 if summary['success'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
