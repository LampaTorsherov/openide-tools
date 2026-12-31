"""Small deterministic CI regressions. No external tools, IDE downloads or network."""
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile

from go_contract import candidate_version
from check_build import ROOT, TASKS, PLUGIN_IDS, check_log, check_plugin


class BuildTests(unittest.TestCase):
    @staticmethod
    def output(kind='plugins'):
        output = ''.join(f'> Task :{task}\n' for task in TASKS[kind])
        output += 'Go lint structured replacement guards and 10000 issues PASS\n'
        output += 'Go lint byte offsets, ranges and source identity PASS\n'
        output += 'B5.4 lint selection, CPU limits and file priority PASS\n'
        output += 'Go lint report integrity, limits and cancellation PASS\n'
        output += 'Go gopls typed options, policy and JSON exchange PASS\n'
        output += 'Go gopls analyzer inheritance, sources and state filters PASS\n'
        output += 'Go gopls schema and analyzer drafts PASS\n'
        output += 'Go pprof binary profiles and flags PASS\n'
        output += 'Go optimization flags and source mapping PASS\n'
        output += 'Go optimization inlining identity and call count PASS\n'
        output += 'Go optimization assembly indexing, positions and limits PASS\n'
        output += 'Go trace timeline bounds, filtering, selection index and cancellation PASS\n'
        output += 'Go coverage profile and source checks PASS\n'
        output += 'Go coverage visualization, functions, statement totals and block navigation PASS\n'
        output += 'Go coverage history, filters, settings, export and comparison PASS\n'
        output += 'Go coverage bounded profiles and cancellation PASS\n'
        output += 'Go DAP registers, memory, disassembly and core guards PASS\n'
        output += 'Go DAP attach, cancellation, console and editor checks PASS\n'
        output += 'Go DAP advanced breakpoints and assignment PASS\n'
        output += 'Go DAP framing and debug selection PASS\n'
        output += 'R28 D26-03 diagnostic grouping and deterministic ordering PASS\n'
        output += 'B3.3 first-match workspace projection 100 500 2000 PASS\n'
        output += 'B4.1 wizard SDK controls narrow wide narrow PASS\n'
        output += 'B4.3 selected observation values, masking and reasons PASS\n'
        output += 'B4.4 flame occurrence and zoom bounds PASS\n'
        output += 'B4.4 trace lane, range and dense event selection PASS\n'
        output += 'B4.2 wizard field errors and destination recheck PASS\n'
        output += 'B3.5 native paths, providers and environment PASS\n'
        output += 'B3.2 external editable directories and bounded active workspace probes PASS\n'
        output += 'B3.1 complete Go versions and workspace diagnostic grouping PASS\n'
        if kind == 'plugins':
            output += 'Go coverage SDK ProjectData and gutter line mapping PASS\n'
        if kind == 'host':
            output += 'B3.5 host=UNIX caseSensitive=true symlink=true UNC=lexical\n'
            output += 'B3.5 native=linux/amd64 build-only=windows/amd64 PASS\n'
            output += 'Real Go build + owned executable, separate cwd, quoted/empty argv, env, exit status PASS\n'
            output += 'Real Go build-only cross target library artifact PASS\n'
            output += 'Go Foundation real local SDK and explicit tool validation PASS\n'
            output += 'Go lint disabled and unavailable PASS\n'
            output += 'Go lint real CLI comparison SKIP (golangci-lint unavailable)\n'
            output += 'Go gopls CLI schema, defaults, invalidation and cancellation PASS\n'
            output += 'Go optimization CLI escape, flow, isolation, limits and cancellation PASS\n'
            output += 'Go optimization CLI inlining decisions, calls, context and navigation PASS\n'
            output += 'Go optimization assembly CLI listing, objdump, inlining and stale inputs PASS\n'
            output += 'Go trace timeline SDK wait, wake, GC, STW and region PASS\n'
            output += 'Go trace net, sync, syscall, sched CLI totals, comparison, restart and history PASS\n'
            output += 'Go trace test/files, benchmark, failure, application, import/export, cancellation and diagnostics passed\n'
            output += 'Go pprof real CPU, memory, block, mutex and goroutine profiles PASS\n'
            output += 'Go coverage execution: selected files, subtest, benchmark, corpus, failure, coverpkg, stdin and exit PASS\n'
            output += 'Go coverage original and combined profiles, Go CLI and HTML PASS\n'
            output += 'B8 Go parallel builds and stale output isolation PASS\n'
            output += 'B8 Go selected files, missing helper, package, coverage, debug binary and generate PASS\n'
            output += 'Go coverage real race test and build atomic PASS\n'
            output += 'Go coverage test and build CLI checks PASS\nGo coverage replace and workspace vendor checks PASS\n'
            output += 'Go real Delve Linux watchpoint and core PASS\n'
            output += 'Go real Delve pprof label PASS\n'
            output += 'Go real Delve frames, steps and logpoint PASS\n'
            output += 'Go real Delve instruction and platform watchpoint PASS\n'
            output += 'Go real Delve panic and fatal filters PASS\n'
            output += 'Go real Delve PID detach PASS\n'
            output += 'Go real Delve headless reconnect and paths PASS\n'
            output += 'Go real Delve adapter loss PASS\nGo real Delve pause and stop PASS\n'
            output += 'Real Go debug corpus replay PASS\nGo real Delve DAP main PASS\nGo real Delve DAP test PASS\n'
            output += ''.join(f'R28 CP03-T {case} PASS\n' for case in
                              ('default', 'empty', 'config-override', 'explicit-absolute', 'explicit-relative', 'off', 'authoritative GOENV'))
            output += 'B3.1 real Go toolchain diagnostics and recovery PASS\n'
            output += 'R28 I32 real Go ancestor workspace lookup identity PASS\n'
        return output + 'BUILD SUCCESSFUL in 1s\n'

    prefix = 'w: file:///work/plugins/go/src/main/kotlin/io/github/lampatorsherov/openide/tools/go/'
    visibility = prefix + "GoLifecycleCoordinator.kt:20:30 Suppression of error 'INVISIBLE_REFERENCE' is unsafe\n"

    def test_lint_comparison_has_one_outcome(self):
        log = self.output('host') + 'Go Delve native executable fixtures PASS (not real dlv)\n'
        skip = 'Go lint real CLI comparison SKIP (golangci-lint unavailable)'
        live = 'Go lint real CLI comparison and file preservation PASS'
        workspace = 'Go lint workspace, module CLI equivalence, test package, partial failure and scoped replacement PASS'
        metadata = 'B5.2 lint=2.12.1 config-json=true run-json=true abs=true no-fix=true outputOverrides=7'
        controls = 'B5.4 controls rules=150 only=govet CPUs=2 fileWins=true diff=true stdin=true'
        reference = log.replace(skip, '\n'.join((metadata, controls, 'B5.2 local replace and independent JSON PASS', workspace, live)))
        with self.assertRaises(ValueError):
            check_log('host', log, lint_version='2.12.1')
        with self.assertRaises(ValueError):
            check_log('host', log, require_lint=True)
        with self.assertRaises(ValueError):
            check_log('host', reference)
        for result in ('Go lint offline local dependency, real suggestion and clean recheck PASS',
                       'Go lint offline local dependency PASS, structured suggestion SKIP (diagnostic only)'):
            valid = reference + result + '\n'
            self.assertFalse(check_log('host', valid, lint_version='2.12.1'))
            unsupported = valid.replace(controls, 'B5.4 controls SKIP (unsupported CLI capabilities)')
            self.assertFalse(check_log('host', unsupported))
            for invalid in (unsupported, valid.replace(controls, ''), valid + controls + '\n',
                            valid.replace('fileWins=true', 'fileWins=false'), valid.replace('CPUs=2', 'CPUs=0'),
                            valid.replace('rules=150', 'rules=1025'), valid.replace('2.12.1', '2.12.2'), valid.replace('no-fix=true', 'no-fix=false'),
                            valid.replace('B5.2 local replace and independent JSON PASS', ''), valid + metadata + '\n'):
                with self.assertRaises(ValueError):
                    check_log('host', invalid, lint_version='2.12.1')
            with self.assertRaises(ValueError):
                check_log('host', log + result + '\n')
        for inconsistent in (log.replace(skip, live), log + workspace + '\n'):
            with self.assertRaises(ValueError):
                check_log('host', inconsistent)
        self.assertFalse(check_log('host', log.replace('golangci-lint unavailable', 'unsupported CLI capabilities')))
        for bad in (log + live + '\n', log.replace(skip, ''), log.replace('Go lint disabled and unavailable PASS', '')):
            with self.assertRaises(ValueError):
                check_log('host', bad)

    def test_workspace_projection_evidence(self):
        marker = 'B3.3 first-match workspace projection 100 500 2000 PASS\n'
        for kind in ('plugins', 'host'):
            log = self.output(kind)
            if kind == 'host':
                log += 'Go Delve native executable fixtures PASS (not real dlv)\n'
            for invalid in (log.replace(marker, ''), log + marker):
                with self.subTest(kind=kind), self.assertRaisesRegex(ValueError, 'B3.3'):
                    check_log(kind, invalid)

    def test_native_path_and_wizard_evidence(self):
        for marker in ('B3.5 native paths, providers and environment PASS\n',
                       'B4.1 wizard SDK controls narrow wide narrow PASS\n',
                       'B4.3 selected observation values, masking and reasons PASS\n',
                       'B4.4 flame occurrence and zoom bounds PASS\n',
                       'B4.4 trace lane, range and dense event selection PASS\n',
                       'B4.2 wizard field errors and destination recheck PASS\n'):
            for kind in ('plugins', 'host'):
                log = self.output(kind)
                if kind == 'host':
                    log += 'Go Delve native executable fixtures PASS (not real dlv)\n'
                for invalid in (log.replace(marker, ''), log + marker):
                    with self.subTest(kind=kind, marker=marker), self.assertRaisesRegex(ValueError, marker[:4]):
                        check_log(kind, invalid)

    def test_external_workspace_probe_evidence(self):
        marker = 'B3.2 external editable directories and bounded active workspace probes PASS\n'
        for kind in ('plugins', 'host'):
            log = self.output(kind)
            if kind == 'host':
                log += 'Go Delve native executable fixtures PASS (not real dlv)\n'
            for invalid in (log.replace(marker, ''), log + marker):
                with self.subTest(kind=kind), self.assertRaisesRegex(ValueError, 'B3.2'):
                    check_log(kind, invalid)

    def test_complete_version_diagnostic_evidence(self):
        for kind in ('plugins', 'host'):
            log = self.output(kind)
            markers = ['B3.1 complete Go versions and workspace diagnostic grouping PASS\n']
            if kind == 'host':
                log += 'Go Delve native executable fixtures PASS (not real dlv)\n'
                markers.append('B3.1 real Go toolchain diagnostics and recovery PASS\n')
            for marker in markers:
                for invalid in (log.replace(marker, ''), log + marker):
                    with self.subTest(kind=kind, marker=marker), self.assertRaisesRegex(ValueError, 'B3.1'):
                        check_log(kind, invalid)

    def test_gopls_evidence_exactly_once(self):
        for kind in ('plugins', 'host'):
            log = self.output(kind)
            if kind == 'host':
                log += 'Go Delve native executable fixtures PASS (not real dlv)\n'
            self.assertFalse(check_log(kind, log))
            markers = [line for line in log.splitlines() if line.startswith('Go gopls ')]
            self.assertEqual(len(markers), 4 if kind == 'host' else 3)
            for marker in markers:
                for invalid in (log.replace(marker + '\n', ''), log + marker + '\n'):
                    with self.subTest(kind=kind, marker=marker):
                        with self.assertRaises(ValueError) as error:
                            check_log(kind, invalid)
                        self.assertIn(marker, str(error.exception))

    def test_build_requires_companion_compilation_before_dispatch(self):
        task = '> Task :go-tools:compileAcceptanceChecksKotlin'
        log = self.output('plugins')
        self.assertIn(task + '\n', log)
        for replacement in ('', task + ' SKIPPED', task + ' NO-SOURCE', task + ' FAILED'):
            with self.subTest(replacement=replacement), self.assertRaisesRegex(ValueError, 'compileAcceptanceChecksKotlin'):
                check_log('plugins', log.replace(task, replacement))
        self.assertNotIn(task, self.output('host'))

    def test_allowed_sites(self):
        wizard = self.visibility.replace('GoLifecycleCoordinator.kt', 'GoNewProjectWizard.kt')
        self.assertEqual(sum(check_log('plugins', self.output() + self.visibility * 2 + wizard).values()), 3)
        self.assertFalse(check_log('plugins', self.output()))

    def test_unexpected_warnings(self):
        for line in (self.visibility * 3, self.visibility.replace('Coordinator', 'Other'),
                     self.prefix + 'GoProjectModel.kt:1:2 other deprecated call', 'w: unmapped'):
            with self.subTest(line=line), self.assertRaises(ValueError):
                check_log('plugins', self.output() + line)

    copy_message = "'fun copy(forceOpenInNewFrame: Boolean = ..., createModule: Boolean = ...): OpenProjectTask' is deprecated."
    copy_site = prefix + 'GoProjectModel.kt:325:25 ' + copy_message + '\n'

    def test_only_one_specific_legacy_copy(self):
        warnings = check_log('plugins', self.output() + self.copy_site)
        self.assertEqual(warnings[('GoProjectModel.kt', 'open-project-copy')], 1)
        for line in (self.copy_site * 2, self.copy_site.replace('GoProjectModel', 'GoNewProjectWizard'),
                     self.copy_site.replace('OpenProjectTask', 'OtherTask'), self.copy_site.replace('copy(', 'clone(')):
            with self.subTest(line=line), self.assertRaises(ValueError):
                check_log('plugins', self.output() + line)

    def test_gradle_problem_blocks_and_duplicate_format(self):
        problem = ("Problem found: Kotlin compiler: DEPRECATION (id: kotlin:compiler:warning:DEPRECATION)\n"
                   "  Kotlin compiler warning\n"
                   f"    {self.copy_message}\n"
                   f"    Location: {self.prefix.removeprefix('w: ')}GoProjectModel.kt line 325\n")
        for rendered in (problem, problem + self.copy_site):
            self.assertEqual(sum(check_log('plugins', self.output() + rendered).values()), 1)
        for rendered in (problem + problem, problem.replace('copy(', 'somethingElse('),
                         problem.split('Location:')[0], problem.replace('GoProjectModel', 'GoOther')):
            with self.subTest(rendered=rendered), self.assertRaises(ValueError):
                check_log('plugins', self.output() + rendered)

    def test_product_check_conversion_warning_fails_both_lanes_with_source(self):
        warning = ("Problem found: Kotlin compiler: REDUNDANT_CALL_OF_CONVERSION_METHOD "
                   "(id: kotlin:compiler:warning:REDUNDANT_CALL_OF_CONVERSION_METHOD)\n"
                   "  Kotlin compiler warning\n"
                   "    Redundant call of conversion method.\n"
                   "    Location: /work/plugins/go/src/productChecks/kotlin/io/github/lampatorsherov/"
                   "openide/tools/go/GoFoundationChecks.kt line 45\n")
        for kind in ('plugins', 'host'):
            log = self.output(kind)
            if kind == 'host':
                log += 'Go Delve native executable fixtures PASS (not real dlv)\n'
            with self.subTest(kind=kind):
                self.assertFalse(check_log(kind, log))
                with self.assertRaisesRegex(ValueError, r'GoFoundationChecks\.kt line 45.*Redundant call'):
                    check_log(kind, log + warning)

    def test_compiler_failure_is_not_an_allowed_warning(self):
        log = (self.output().replace('BUILD SUCCESSFUL in 1s', '') +
               'Problem found: Kotlin compiler: ARGUMENT_TYPE_MISMATCH (id: kotlin:compiler:error:ARGUMENT_TYPE_MISMATCH)\n'
               "    Argument type mismatch: actual type is 'OpenProjectTask', but 'Boolean' was expected.\n"
               '> Task :go-tools:compileKotlin FAILED\nBUILD FAILED in 1m 19s\n')
        with self.assertRaises(ValueError):
            check_log('plugins', log)

    def test_incomplete(self):
        for suffix in (' FROM-CACHE', ' UP-TO-DATE', ' SKIPPED', ' FAILED', ' NO-SOURCE'):
            with self.subTest(suffix=suffix), self.assertRaises(ValueError):
                check_log('plugins', self.output().replace(':go-tools:compileKotlin', ':go-tools:compileKotlin' + suffix))
        with self.assertRaises(ValueError):
            check_log('plugins', self.output().replace('BUILD SUCCESSFUL', 'BUILD FAILED'))

    def test_host_requires_native_fixture(self):
        with self.assertRaises(ValueError):
            check_log('host', self.output('host'))
        success = self.output('host') + 'Go Delve native executable fixtures PASS (not real dlv)\n'
        self.assertFalse(check_log('host', success))
        with self.assertRaises(ValueError):
            check_log('host', success + self.visibility)

    def test_path_capabilities_and_explicit_launcher_are_host_bound(self):
        log = self.output('host') + 'Go Delve native executable fixtures PASS (not real dlv)\n'
        for invalid in (log.replace('host=UNIX', 'host=WINDOWS'), log.replace('caseSensitive=true ', ''),
                        log.replace('build-only=windows', 'build-only=linux'), log.replace('native=linux', 'native=windows'),
                        log.replace('UNC=lexical', 'UNC=live'), log.replace('real local SDK', 'mock SDK'),
                        log + 'B3.5 host=UNIX caseSensitive=true symlink=true UNC=lexical\n'):
            with self.assertRaises(ValueError):
                check_log('host', invalid)

    def test_delve_evidence_is_platform_specific(self):
        linux = self.output('host') + 'Go Delve native executable fixtures PASS (not real dlv)\n'
        windows = linux.replace('Linux watchpoint and core', 'Windows watchpoint exclusion').replace(
            'host=UNIX caseSensitive=true symlink=true', 'host=WINDOWS caseSensitive=false symlink=false').replace(
            'native=linux/amd64 build-only=windows', 'native=windows/amd64 build-only=linux')
        self.assertFalse(check_log('host', windows, windows=True))
        for log, platform in ((linux, True), (windows, False),
                              (windows + 'Go real Delve Linux watchpoint and core PASS\n', True)):
            with self.assertRaises(ValueError):
                check_log('host', log, windows=platform)

    def test_original_r28_evidence_cannot_be_missing_or_duplicated(self):
        for kind in ('plugins', 'host'):
            log = self.output(kind)
            if kind == 'host':
                log += 'Go Delve native executable fixtures PASS (not real dlv)\n'
            for marker in (line for line in log.splitlines() if line.startswith(('R28 ', 'Real Go debug corpus', 'Go real Delve', 'Go DAP', 'Go coverage', 'Go trace', 'Go optimization'))):
                for invalid in (log.replace(marker + '\n', ''), log + marker + '\n'):
                    with self.subTest(kind=kind, marker=marker), self.assertRaises(ValueError):
                        check_log(kind, invalid)

    def test_plugin_archive(self):
        with tempfile.TemporaryDirectory() as out:
            folder = Path(out)
            archive = folder / 'plugin.zip'
            def write(with_class):
                data = io.BytesIO()
                with zipfile.ZipFile(data, 'w') as jar:
                    jar.writestr('META-INF/plugin.xml', '<idea-plugin><id>demo</id><actions><action class="d.A"/></actions></idea-plugin>')
                    if with_class:
                        jar.writestr('d/A.class', b'fake')
                with zipfile.ZipFile(archive, 'w') as z:
                    z.writestr('demo/lib/demo.jar', data.getvalue())
            write(False)
            with self.assertRaises(ValueError):
                check_plugin(folder, 'demo')
            write(True)
            check_plugin(folder, 'demo')
            with self.assertRaises(ValueError):
                check_plugin(folder, 'other')
            (folder / 'extra.zip').write_bytes(archive.read_bytes())
            with self.assertRaises(ValueError):
                check_plugin(folder, 'demo')


def archive(entries):
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, 'w') as package:
        for path, data in entries.items():
            package.writestr(zipfile.ZipInfo(path), data)
    return stream.getvalue()


GO_NS = 'io/github/lampatorsherov/openide/tools/go/'
GRAPH = {'com/mxgraph/' + name + '.class': b'fixture' for name in (
    'layout/hierarchical/mxHierarchicalLayout', 'model/mxCell', 'swing/mxGraphComponent', 'view/mxGraph')}


def production_entries(module):
    resources = ROOT / 'plugins' / module / 'src/main/resources'
    descriptor = ET.parse(resources / 'META-INF/plugin.xml').getroot()
    ET.SubElement(descriptor, 'version').text = candidate_version() if module == 'go' else '1.0'
    ET.SubElement(descriptor, 'idea-version', {'since-build': '263.7307.200.5', 'until-build': '263.*'})
    entries = {'META-INF/plugin.xml': ET.tostring(descriptor), 'META-INF/LICENSE.md': (ROOT / 'LICENSE.md').read_bytes()}
    for action in descriptor.iter('action'):
        if action.get('class'):
            entries[action.get('class').replace('.', '/') + '.class'] = b'fixture'
    if module == 'go':
        for name in ('META-INF/licenses/jgraphx.txt', 'icons/NOTICE.txt'):
            entries[name] = (resources / name).read_bytes()
        for xml in (resources / 'META-INF').glob('go-*.xml'):
            entries['META-INF/' + xml.name] = xml.read_bytes()
        for path, data in list(entries.items()):
            if path.endswith('.xml'):
                for node in ET.fromstring(data).iter():
                    for value in node.attrib.values():
                        if value.startswith('io.github.'):
                            entries[value.replace('.', '/') + '.class'] = b'fixture'
        for name in ('GoTestEventsKt', 'GoTestType$Factory'):
            entries[GO_NS + name + '.class'] = b'fixture'
    return entries


def distribution(module, entries):
    files = {f'{module}/lib/{module}.jar': archive(entries)}
    if module == 'go':
        files['go/lib/jgraphx-4.2.2.jar'] = archive(GRAPH)
    return files


def plugin(module='go'):
    return archive(distribution(module, production_entries(module)))


class PackagingTests(unittest.TestCase):
    def setUp(self):
        temp = self.enterContext(tempfile.TemporaryDirectory())
        self.folder = Path(temp)
        self.classes = self.folder / 'classes'
        self.reference = self.folder / 'packaging-reference/jgraphx-4.2.2.jar'
        self.reference.parent.mkdir()
        self.reference.write_bytes(archive(GRAPH))
        self.zip = self.folder / 'distribution.zip'

    def check(self, module, files, **kwargs):
        self.zip.write_bytes(archive(files))
        return check_plugin(self.folder, PLUGIN_IDS[module], **kwargs)

    def compile(self, source, names):
        for name in names:
            file = self.classes / 'kotlin' / source / name
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_bytes(b'before instrumentation')

    def test_both_clean_archives_and_real_go_test_names(self):
        for module in ('go', 'remote'):
            with self.subTest(module=module):
                entries = production_entries(module)
                result = self.check(module, distribution(module, entries))
                self.assertEqual(result.findtext('id'), PLUGIN_IDS[module])

    def test_independent_candidate_identity_and_bounds(self):
        for old, new in [(PLUGIN_IDS['go'], 'wrong.id'), (candidate_version(), '0.0.0'),
                         ('263.7307.200.5', '263.1'), ('263.7307.200.5', '263.7307.200.6'),
                         ('263.*', '264.*'), ('</id>', '</id><id>also.wrong</id>'),
                         ('</version>', '</version><version>0</version>')]:
            entries = production_entries('go')
            path = 'META-INF/plugin.xml'
            entries[path] = entries[path].replace(old.encode(), new.encode())
            with self.subTest(new=new), self.assertRaises(ValueError):
                self.check('go', distribution('go', entries))

    def test_all_five_dependencies_must_remain_mandatory(self):
        for name in ('com.intellij.modules.platform', 'com.intellij.modules.xdebugger',
                     'com.intellij.modules.coverage', 'com.intellij.modules.lsp', 'com.intellij.platform.testRunner'):
            original = f'<depends>{name}</depends>'.encode()
            for change in (b'', original * 2, f'<depends optional="true">{name}</depends>'.encode()):
                entries = production_entries('go')
                path = 'META-INF/plugin.xml'
                entries[path] = entries[path].replace(original, change)
                with self.subTest(name=name, change=change), self.assertRaisesRegex(ValueError, name):
                    self.check('go', distribution('go', entries))

    def test_conditional_descriptors_are_bound_to_the_right_plugin_and_jar(self):
        for filename in ('go-java-actions.xml', 'go-textmate.xml', 'go-lint-problems.xml'):
            path = 'META-INF/' + filename
            for change in ('missing', 'broken', 'required', 'wrong-path', 'shadow'):
                entries = production_entries('go')
                original = entries[path]
                if change == 'missing':
                    del entries[path]
                elif change == 'broken':
                    entries[path] = b'<idea-plugin>'
                elif change in ('required', 'wrong-path'):
                    binding = f'optional="true" config-file="{filename}"'.encode()
                    replacement = b'' if change == 'required' else b'optional="true" config-file="other.xml"'
                    entries['META-INF/plugin.xml'] = entries['META-INF/plugin.xml'].replace(binding, replacement)
                files = distribution('go', entries)
                if change == 'shadow':
                    files['go/lib/other.jar'] = archive({path: original})
                with self.subTest(file=filename, change=change), self.assertRaises(ValueError):
                    self.check('go', files)

    def test_conditional_extensions_actions_and_implementation_classes(self):
        for name in ('GoNewProjectWizard', 'GoNewModuleGuard', 'GoTextMateLiteralHighlighter',
                     'GoLintProblemSink', 'GoLintProblems', 'GoCoverageEngine', 'GoLspIntegrationProvider'):
            entries = production_entries('go')
            del entries[GO_NS + name + '.class']
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, name):
                self.check('go', distribution('go', entries))
        for file, old, new in [
                ('go-java-actions', 'newProjectWizard.languageGenerator', 'differentGenerator'),
                ('go-java-actions', 'overrides="true"', 'overrides="false"'),
                ('go-java-actions', 'id="CompileDirty"', 'id="NewModule"'),
                ('go-textmate', 'language="textmate"', 'language="go"'),
                ('go-textmate', 'defaultExtensionNs="com.intellij"', 'defaultExtensionNs="other"'),
                ('go-lint-problems', 'GoLintProblemSink', 'GoLintProblems'),
                ('plugin', 'coverageEngine', 'noCoverage'),
                ('plugin', '</actions>', '<action id="NewModule"/></actions>')]:
            path = f'META-INF/{file}.xml'
            entries = production_entries('go')
            entries[path] = entries[path].replace(old.encode(), new.encode())
            with self.subTest(file=file, old=old), self.assertRaises(ValueError):
                self.check('go', distribution('go', entries))

    def test_compilation_membership_uses_complete_jvm_names(self):
        entries = production_entries('go')
        self.compile('main', [n for n in entries if n.endswith('.class')])
        def validate():
            self.check('go', distribution('go', entries), build_dir=self.folder)
        with self.assertRaisesRegex(ValueError, 'Missing compiled classes.*productChecks'):
            validate()
        for source in ('productChecks', 'test', 'acceptanceChecks'):
            name = GO_NS + source.capitalize() + 'Helper$1.class'
            self.compile(source, [name])
            with self.subTest(source=source), self.assertRaisesRegex(ValueError, source + ' classes'):
                entries[name] = b'leak'
                validate()
            del entries[name]
        validate()
        entries[GO_NS + 'UnknownKt.class'] = b'extra'
        with self.assertRaisesRegex(ValueError, 'unexpected=.*UnknownKt'):
            validate()
        del entries[GO_NS + 'UnknownKt.class'], entries[GO_NS + 'GoTestType$Factory.class']
        with self.assertRaisesRegex(ValueError, 'missing=.*GoTestType'):
            validate()

    def test_remote_has_its_own_compilation_and_actions(self):
        remote = production_entries('remote')
        self.compile('main', [n for n in remote if n.endswith('.class')])
        self.check('remote', distribution('remote', remote), build_dir=self.folder)
        remote['META-INF/plugin.xml'] = remote['META-INF/plugin.xml'].replace(b'OpenIDETools.RemotePlatformProbe', b'wrong')
        with self.assertRaisesRegex(ValueError, 'Wrong Remote'):
            self.check('remote', distribution('remote', remote))

    def test_go_distribution_excludes_engineering_and_tests(self):
        for name in ('GoMixedNativeAuditTest', 'GoCoverageProjectionTest', 'GoBuildUiProbeKt',
                     'LocalToolProbe', 'GoRunProbeType', 'GoAcceptanceStartup', 'GoNativeAuditTest',
                     'GoLibraryManifestChecks', 'GoResolverFixture'):
            for suffix in ('.class', '$Nested$1.class'):
                entries = production_entries('go')
                entries[GO_NS + name + suffix] = b'leak'
                with self.subTest(name=name, suffix=suffix), self.assertRaisesRegex(ValueError, 'Engineering/test classes'):
                    self.check('go', distribution('go', entries))

    def test_engineering_registrations_and_debug_regression(self):
        for extra in (b'<group text="Go Tools Engineering Diagnostics"/>',
                      b'<action id="OpenIDETools.GoPlatformProbe"/>'):
            entries = production_entries('go')
            entries['META-INF/plugin.xml'] = entries['META-INF/plugin.xml'].replace(b'</actions>', extra + b'</actions>')
            with self.assertRaisesRegex(ValueError, 'Engineering menu'):
                self.check('go', distribution('go', entries))
        entries = production_entries('go')
        del entries[GO_NS + 'GoDebugRunner.class']
        with self.assertRaisesRegex(ValueError, 'Go Debug registration'):
            self.check('go', distribution('go', entries))

    def test_separate_compilation_cannot_hide_in_library(self):
        entries = production_entries('go')
        self.compile('main', [n for n in entries if n.endswith('.class')])
        helper = 'separate/Helper$1.class'
        self.compile('productChecks', [helper])
        files = distribution('go', entries)
        files['go/lib/second.jar'] = archive({helper: b'not a product class'})
        with self.assertRaisesRegex(ValueError, 'productChecks classes'):
            self.check('go', files, build_dir=self.folder)

    def test_no_leak_via_secondary_jar_companion_or_nested_archive(self):
        for path, data in (
            ('go/lib/extra.jar', archive({GO_NS + 'GoMixedNativeAuditTest$1.class': b'leak'})),
            ('go/lib/modules/extra.jar', archive({GO_NS + 'GoCoverageProjectionTest.class': b'leak'})),
            ('go/lib/go-acceptance.jar', archive({'META-INF/plugin.xml':
                (ROOT / 'plugins/go/src/acceptanceChecks/resources/META-INF/plugin.xml').read_bytes()})),
            ('go/lib/extra.jar', archive({'hidden.jar': archive({'Fixture.class': b'leak'})})),
            ('go/go-acceptance.zip', archive({'extra': b'leak'}))):
            with self.subTest(path=path), self.assertRaises(ValueError):
                self.check('go', {**distribution('go', production_entries('go')), path: data})

    def test_notices_are_exact_and_in_descriptor_jar(self):
        for module, name in (('remote', 'META-INF/LICENSE.md'), ('go', 'META-INF/LICENSE.md'),
                             ('go', 'META-INF/licenses/jgraphx.txt'), ('go', 'icons/NOTICE.txt')):
            for replacement in (None, b'changed'):
                entries = production_entries(module)
                correct = entries.pop(name)
                if replacement is not None:
                    entries[name] = replacement
                files = distribution(module, entries)
                files[f'{module}/lib/other.jar'] = archive({name: correct})
                with self.subTest(module=module, name=name, replacement=replacement), self.assertRaisesRegex(ValueError, name):
                    self.check(module, files)

    def test_duplicate_notice_cannot_override_earlier_entry(self):
        jar = io.BytesIO(archive(production_entries('go')))
        with self.assertWarns(UserWarning), zipfile.ZipFile(jar, 'a') as duplicate:
            duplicate.writestr('META-INF/LICENSE.md', b'replaced')
        with self.assertRaisesRegex(ValueError, 'Duplicate archive member'):
            self.check('go', {'go/lib/go.jar': jar.getvalue(), 'go/lib/jgraphx-4.2.2.jar': archive(GRAPH)})

    def test_graph_bytes_must_match_gradle_even_with_all_classes(self):
        entries = production_entries('go')
        files = distribution('go', entries)
        files['go/lib/jgraphx-4.2.2.jar'] = archive({**GRAPH, 'changed': b'other bytes'})
        with self.assertRaisesRegex(ValueError, 'resolved compile dependency'):
            self.check('go', files, build_dir=self.folder)
        self.reference.unlink()
        with self.assertRaisesRegex(ValueError, 'resolved compile dependency'):
            self.check('go', distribution('go', entries), build_dir=self.folder)

    def test_jgraphx_required_in_separate_pinned_jar(self):
        path = 'go/lib/jgraphx-4.2.2.jar'
        for replacement in ({}, {path: archive({'empty': b'fake'})},
                            {'go/lib/jgraphx-4.2.1.jar': archive(GRAPH)},
                            {path: archive(GRAPH), 'go/lib/other.jar': archive(GRAPH)}):
            files = distribution('go', production_entries('go'))
            del files[path]
            with self.assertRaisesRegex(ValueError, '[jJ][gG]raph'):
                self.check('go', {**files, **replacement})


class GoToolCachePolicyTests(unittest.TestCase):
    def test_only_linux_manages_external_go_tool_cache(self):
        action = (ROOT / '.github/actions/go-sdk/action.yml').read_text()
        restore = action.split('- uses: actions/cache/restore@v5', 1)[1].split('- uses:', 1)[0]
        setup = action.split('- uses: actions/setup-go@v6', 1)[1].split('- uses:', 1)[0]
        save = action.split('- uses: actions/cache/save@v5', 1)[1]
        self.assertIn("if: runner.os == 'Linux'\n", restore)
        self.assertIn("if: runner.os == 'Linux' && steps.sdk.outputs.cache-hit != 'true'", save)
        self.assertNotIn('if:', setup)
        self.assertIn('go-version: ${{ inputs.version }}', setup)
        self.assertIn('GOTOOLCHAIN: local', setup)
        self.assertIn('test "$(go env GOVERSION)" = "go$EXPECTED_GO_VERSION"', setup)


class AcquisitionTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory(prefix='openide acquisition ')
        self.addCleanup(directory.cleanup)
        self.work = Path(directory.name)
        self.environment = self.work / 'env'
        # Validate curl budgets and copy a fixture. No network request even on a failed assertion.
        curl = self.work / 'curl'
        curl.write_text("""#!/usr/bin/env python3
from pathlib import Path
import os, shutil, sys
args = sys.argv[1:]
def option(key):
    return args[args.index(key)+1]
sidecar = args[-1].endswith('.sha256')
assert '--fail' in args and '--show-error' in args and '--location' in args
assert option('--proto-redir') == '=https' and args[-1].startswith('https://download.openide.ru/')
assert option('--connect-timeout') == '20' and option('--retry') == '3'
assert option('--max-time') == option('--retry-max-time') == ('60' if sidecar else '600')
if os.getenv('NO_NETWORK') == 'yes':
    sys.exit(99)
if os.getenv('SIMULATE_TIMEOUT') == 'yes' and not sidecar:
    sys.exit(28)
shutil.copyfile(Path(os.environ['RUNNER_TEMP']) / ('hash' if sidecar else 'archive'), option('--output'))
""")
        curl.chmod(0o755)

    def acquire(self, *, code='IC', build='263.7307.200.5', digest=None, timeout=False, cache=False, no_network=False, pinned=None):
        data = json.dumps({'productCode': code, 'buildNumber': build}).encode()
        archive = self.work / 'archive'
        with tarfile.open(archive, 'w:gz') as tar:
            info = tarfile.TarInfo('openIDE/product-info.json')
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))
        actual = hashlib.sha256(archive.read_bytes()).hexdigest()
        (self.work / 'hash').write_text((actual if digest is None else digest) + '  openIDE-263.7307.200.5.tar.gz\n')
        return subprocess.run(['bash', str(ROOT / 'tools/fetch-sdk.sh')], cwd=self.work, text=True, capture_output=True,
                              env={**os.environ, 'RUNNER_TEMP': str(self.work), 'GITHUB_ENV': str(self.environment),
                                   'SIMULATE_TIMEOUT': 'yes' if timeout else 'no',
                                   'NO_NETWORK': 'yes' if no_network else 'no',
                                   'OPENIDE_DOWNLOAD_CACHE': str(self.work / 'cache') if cache else '',
                                   'OPENIDE_EXPECTED_SHA256': pinned or '',
                                   'PATH': str(self.work) + os.pathsep + os.environ['PATH']}, timeout=15)

    def test_verified_sdk(self):
        result = self.acquire()
        self.assertEqual(result.returncode, 0, result.stderr)
        key, home = self.environment.read_text().strip().split('=', 1)
        self.assertEqual(key, 'OPENIDE_HOME')
        self.assertTrue((Path(home) / 'product-info.json').is_file())

    def test_wrong_inputs_never_publish(self):
        for change in (dict(code='IU'), dict(build='263.other'), dict(digest='0' * 64),
                       dict(digest='invalid'), dict(digest='0' * 64 + ' ' + '1' * 64)):
            with self.subTest(change=change):
                self.assertNotEqual(self.acquire(**change).returncode, 0)
                self.assertFalse(self.environment.exists())

    def test_timeout_preserves_failure(self):
        self.assertEqual(self.acquire(timeout=True).returncode, 28)
        self.assertFalse(self.environment.exists())

    def test_cache_hit_needs_no_vendor_and_extracts_fresh_sdk(self):
        first = self.acquire(cache=True)
        self.assertEqual(first.returncode, 0, first.stderr)
        home1 = self.environment.read_text().strip().split('=', 1)[1]
        self.environment.unlink()
        second = self.acquire(cache=True, no_network=True)
        self.assertEqual(second.returncode, 0, second.stderr)
        self.assertIn('cache hit', second.stdout)
        home2 = self.environment.read_text().strip().split('=', 1)[1]
        self.assertNotEqual(home1, home2)
        self.assertTrue((Path(home2) / 'product-info.json').is_file())

    def test_corrupt_archive_falls_back_to_vendor(self):
        self.assertEqual(self.acquire(cache=True).returncode, 0)
        cached = self.work / 'cache' / 'openIDE-263.7307.200.5.tar.gz'
        cached.write_bytes(b'corrupt')
        self.environment.unlink()
        result = self.acquire(cache=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('cache miss or invalid', result.stdout)
        self.assertEqual(self.acquire(cache=True, no_network=True).returncode, 0)

    def test_wrong_pinned_digest_never_publishes_cache(self):
        result = self.acquire(cache=True, pinned='0' * 64)
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(self.environment.exists())
        self.assertFalse((self.work / 'cache').exists())

    def test_wrong_product_never_publishes_cache(self):
        result = self.acquire(cache=True, code='IU')
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(self.environment.exists())
        self.assertFalse((self.work / 'cache').exists())

    def test_cache_hit_with_wrong_pin_fails_closed_when_vendor_unavailable(self):
        self.assertEqual(self.acquire(cache=True).returncode, 0)
        self.environment.unlink()
        result = self.acquire(cache=True, pinned='0' * 64, no_network=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(self.environment.exists())
