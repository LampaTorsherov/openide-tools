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
import zipfile

from check_build import ROOT, TASKS, PLUGIN_IDS, check_log, check_plugin


class BuildTests(unittest.TestCase):
    @staticmethod
    def output(kind='plugins'):
        output = ''.join(f'> Task :{task}\n' for task in TASKS[kind])
        output += 'Go lint structured replacement guards and 10000 issues PASS\n'
        output += 'Go lint byte offsets, ranges and source identity PASS\n'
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
        if kind == 'plugins':
            output += 'Go coverage SDK ProjectData and gutter line mapping PASS\n'
        if kind == 'host':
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
            output += 'Go coverage real race test and build atomic PASS\n'
            output += 'Go coverage test and build CLI checks PASS\nGo coverage replace and workspace vendor checks PASS\n'
            output += 'Go real Delve Linux watchpoint and core PASS\n'
            output += 'Go real Delve frames, steps and logpoint PASS\n'
            output += 'Go real Delve instruction and platform watchpoint PASS\n'
            output += 'Go real Delve panic and fatal filters PASS\n'
            output += 'Go real Delve PID detach PASS\n'
            output += 'Go real Delve headless reconnect and paths PASS\n'
            output += 'Go real Delve adapter loss PASS\nGo real Delve pause and stop PASS\n'
            output += 'Real Go debug corpus replay PASS\nGo real Delve DAP main PASS\nGo real Delve DAP test PASS\n'
            output += ''.join(f'R28 CP03-T {case} PASS\n' for case in
                              ('default', 'empty', 'config-override', 'explicit-absolute', 'explicit-relative', 'off', 'authoritative GOENV'))
            output += 'R28 I32 real Go ancestor workspace lookup identity PASS\n'
        return output + 'BUILD SUCCESSFUL in 1s\n'

    prefix = 'w: file:///work/plugins/go/src/main/kotlin/io/github/lampatorsherov/openide/tools/go/'
    visibility = prefix + "GoLifecycleCoordinator.kt:20:30 Suppression of error 'INVISIBLE_REFERENCE' is unsafe\n"

    def test_lint_comparison_has_one_outcome(self):
        log = self.output('host') + 'Go Delve native executable fixtures PASS (not real dlv)\n'
        skip = 'Go lint real CLI comparison SKIP (golangci-lint unavailable)'
        live = 'Go lint real CLI comparison and file preservation PASS'
        workspace = 'Go lint workspace, module CLI equivalence, test package, partial failure and scoped replacement PASS'
        reference = log.replace(skip, workspace + '\n' + live)
        with self.assertRaises(ValueError):
            check_log('host', reference)
        for result in ('Go lint offline local dependency, real suggestion and clean recheck PASS',
                       'Go lint offline local dependency PASS, structured suggestion SKIP (diagnostic only)'):
            self.assertFalse(check_log('host', reference + result + '\n'))
            with self.assertRaises(ValueError):
                check_log('host', log + result + '\n')
        for inconsistent in (log.replace(skip, live), log + workspace + '\n'):
            with self.assertRaises(ValueError):
                check_log('host', inconsistent)
        self.assertFalse(check_log('host', log.replace('golangci-lint unavailable', 'unsupported CLI capabilities')))
        for bad in (log + live + '\n', log.replace(skip, ''), log.replace('Go lint disabled and unavailable PASS', '')):
            with self.assertRaises(ValueError):
                check_log('host', bad)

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

    def test_delve_evidence_is_platform_specific(self):
        linux = self.output('host') + 'Go Delve native executable fixtures PASS (not real dlv)\n'
        windows = linux.replace('Linux watchpoint and core', 'Windows watchpoint exclusion')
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


    def test_go_distribution_excludes_engineering_and_tests(self):
        with tempfile.TemporaryDirectory() as out:
            folder = Path(out)
            namespace = 'io/github/lampatorsherov/openide/tools/go/'
            def write(extra=None, menu=False, debugger=True):
                data = io.BytesIO()
                group = '<group text="Go Tools Engineering Diagnostics"/>' if menu else ''
                with zipfile.ZipFile(data, 'w') as jar:
                    extensions = ''
                    for tag, name in [('programRunner', 'GoDebugRunner'), *[('xdebugger.breakpointType', f'Go{kind}BreakpointType') for kind in ('Line', 'Function', 'Instruction', 'Panic', 'Throw')]]:
                        extensions += f'<{tag} implementation="{namespace.replace("/", ".")}{name}"/>'
                        if debugger:
                            jar.writestr(namespace + name + '.class', b'fake')
                    jar.writestr('META-INF/plugin.xml', f'<idea-plugin><id>{PLUGIN_IDS["go"]}</id>'
                                 f'<depends>com.intellij.modules.xdebugger</depends><extensions>{extensions}</extensions>'
                                 f'<actions><action class="d.A"/>{group}</actions></idea-plugin>')
                    jar.writestr('d/A.class', b'fake')
                    jar.writestr(namespace + 'GoSettings.class', b'fake')
                    if extra:
                        jar.writestr(namespace + extra, b'fake')
                with zipfile.ZipFile(folder / 'plugin.zip', 'w') as z:
                    z.writestr('go/lib/go.jar', data.getvalue())
            write()
            check_plugin(folder, PLUGIN_IDS['go'])
            for name in ('GoBuildUiProbeKt.class', 'LocalToolProbe$Client.class', 'GoRunProbeType.class',
                         'GoAcceptanceStartup.class', 'GoNativeAuditTest.class', 'GoLibraryManifestChecks.class'):
                with self.subTest(name=name):
                    write(name)
                    with self.assertRaisesRegex(ValueError, 'Engineering/test classes'):
                        check_plugin(folder, PLUGIN_IDS['go'])
            write(debugger=False)
            with self.assertRaisesRegex(ValueError, 'Go Debug registration'):
                check_plugin(folder, PLUGIN_IDS['go'])
            write(menu=True)
            with self.assertRaisesRegex(ValueError, 'Engineering menu'):
                check_plugin(folder, PLUGIN_IDS['go'])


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
