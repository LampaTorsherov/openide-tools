#!/usr/bin/env python3
"""Run the exact packaged Go Tools in a disposable, graphical IDE (Linux default, Windows/macOS opt-in).

No network service or arbitrary remote command endpoint. Only the companion's
fixed scenarios are executed. This is intentionally independent of Starter's
published product-specific artifacts, which may not exist for OpenIDE.
"""
import argparse
import copy
import json
import os
from pathlib import Path, PurePosixPath
import platform
import shutil
import signal
import stat
import sys
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
import zipfile

from editor_fixtures import EDITOR_FIXTURES
import save_fixtures as saves
import navigation_fixtures as nav
from native_desktop import capture_command, launch_windows

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'tools/ci'))
import go_candidate

BUILD = '263.7307.200.5'
PLUGIN = 'io.github.lampatorsherov.go.tools'
COMPANION = PLUGIN + '.acceptance'
# Startup is distinct from the full integration suite's execution budget.
STARTUP_TIMEOUT = 180
# Longest individual companion await is 180s. Allow dispatcher/cleanup overhead,
# but do not spend the entire global budget on one blocked operation.
PROGRESS_DIAGNOSTIC_AFTER = 90
PROGRESS_TIMEOUT = 240


def install_plugin(archive, destination, expected_id):
    """Reject unsafe paths/links, validate the actual installed descriptor."""
    with zipfile.ZipFile(archive) as source:
        entries = source.infolist()
        for entry in entries:
            name = PurePosixPath(entry.filename)
            if (not name.parts or name.is_absolute() or '..' in name.parts
                    or '\\' in entry.filename or ':' in entry.filename
                    or stat.S_ISLNK(entry.external_attr >> 16)):
                raise ValueError(f'Unsafe plugin ZIP member: {entry.filename}')
        roots = {PurePosixPath(e.filename).parts[0] for e in entries}
        if len(roots) != 1:
            raise ValueError('Expected exactly one top-level plugin directory')
        folder = destination / next(iter(roots))
        if folder.exists():
            raise ValueError(f'Plugin directory already exists: {folder}')
        source.extractall(destination)
    descriptors = []
    for jar in sorted((folder / 'lib').rglob('*.jar')):
        with zipfile.ZipFile(jar) as source:
            if 'META-INF/plugin.xml' in source.namelist():
                descriptors.append(ET.fromstring(source.read('META-INF/plugin.xml')).findtext('id'))
    if descriptors.count(expected_id) != 1:
        raise ValueError(f'Expected exactly one descriptor for {expected_id}; got {descriptors}')
    if expected_id == PLUGIN and COMPANION in descriptors:
        raise ValueError('CI companion leaked into the product distribution')
    return folder


def select_launcher(sdk):
    system = platform.system()
    # On macOS product-info.json lives in the application bundle's Resources.
    # Resolve relative launcher paths from that directory, but constrain them
    # to the complete Contents directory, not just Resources.
    sdk = sdk.resolve()
    if system == 'Darwin' and (sdk / 'Contents/Resources/product-info.json').is_file():
        sdk = sdk / 'Contents'
    metadata = sdk / 'product-info.json'
    if system == 'Darwin' and not metadata.is_file():
        metadata = sdk / 'Resources/product-info.json'
    info = json.loads(metadata.read_text(encoding='utf-8'))
    if (info.get('productCode'), info.get('buildNumber')) != ('IC', BUILD):
        raise ValueError('Wrong OpenIDE SDK')
    aliases = {name: group for group in ({'x86_64', 'amd64'}, {'aarch64', 'arm64'}) for name in group}
    arch = aliases.get(platform.machine().lower(), {platform.machine().lower()})
    vendor_os = {'Linux': {'linux'}, 'Windows': {'windows'}, 'Darwin': {'mac', 'macos'}}[system]
    matches = [entry for entry in info.get('launch', [])
               if entry.get('os', '').lower() in vendor_os and entry.get('arch', '').lower() in arch]
    if len(matches) != 1:
        raise ValueError(f'Expected one {system} launcher for {arch}; got {len(matches)}')
    launcher = matches[0]

    def inside(name):
        path = (metadata.parent / launcher[name]).resolve(strict=True)
        if not path.is_relative_to(sdk.resolve()):
            raise ValueError(f'Launcher path outside SDK: {name}')
        return path

    return inside('launcherPath'), inside('vmOptionsFilePath'), inside('javaExecutablePath')


def make_fixture(root):
    project = root / 'project'
    project.mkdir()
    (root / 'fixture.marker').write_text('Go Tools acceptance fixture, disposable\n', encoding='utf-8', newline='\n')
    # No external dependencies, no vendor/remote services or credentials.
    (project / 'go.mod').write_text('module example.invalid/acceptance\n\ngo 1.23.0\n', encoding='utf-8', newline='\n')
    (project / 'main.go').write_text('''package main

import (
    "encoding/json"
    "fmt"
    "os"
)

func value() int { return 42 }
func main() {
    if len(os.Args) > 1 && os.Args[1] == "--r28-exit" {
        cwd, err := os.Getwd()
        if err != nil { panic(err) }
        emptyValue, emptyPresent := os.LookupEnv("GO_R28_EMPTY")
        _, dropPresent := os.LookupEnv("GO_R28_DROP")
        proof, err := json.Marshal(map[string]any{"cwd": cwd, "args": os.Args[2:], "value": os.Getenv("GO_R28_RUNTIME"), "emptyPresent": emptyPresent, "emptyValue": emptyValue, "dropPresent": dropPresent})
        if err != nil { panic(err) }
        if err := os.WriteFile("runtime-proof.json", proof, 0600); err != nil { panic(err) }
        fmt.Println("R28_RUNTIME_STDOUT")
        os.Exit(7)
    }
    if len(os.Args) > 1 && os.Args[1] == "require-prepared" {
        marker, err := os.ReadFile("prepare-marker.txt")
        if err != nil || string(marker) != "GO_ACCEPTANCE_PREPARED" { panic("Before Launch did not run") }
    }
    if err := os.WriteFile("run-marker.txt", []byte("GO_ACCEPTANCE_RUN"), 0600); err != nil { panic(err) }
    fmt.Println(value())
}
''', encoding='utf-8', newline='\n')
    (project / 'main_test.go').write_text('''package main

import (
    "os"
    "testing"
)

func TestAcceptance(t *testing.T) {
    if value() != 42 { t.Fatal("incorrect result") }
    t.Run("nested", func(t *testing.T) {
        if err := os.WriteFile("test-marker.txt", []byte("GO_ACCEPTANCE_TEST"), 0600); err != nil { t.Fatal(err) }
    })
}
''', encoding='utf-8', newline='\n')
    (project / 'prepare').mkdir()
    (project / 'prepare/main.go').write_text('''package main

import "os"

func main() {
    if err := os.WriteFile("prepare-marker.txt", []byte("GO_ACCEPTANCE_PREPARED"), 0600); err != nil { panic(err) }
}
''', encoding='utf-8', newline='\n')
    # Keep all R28 inputs valid and in the original package until edited by the companion.
    for name, text in EDITOR_FIXTURES.items():
        (project / name).write_text(text, encoding='utf-8', newline='\n')
    return project


def prepare(root, sdk, plugin, companion, suite, scale, evidence, theme="dark", with_toolchain_fixture=True, without_problems=False):
    launcher, vendor_vm, java = select_launcher(sdk)
    for name in ('config', 'system', 'plugins', 'logs', 'report', 'home', 'tmp', 'cache', 'go-path'):
        (root / name).mkdir()
    (root / 'xdg-runtime').mkdir(mode=0o700)
    project = make_fixture(root)
    if platform.system() == "Linux":
        shutil.copyfile(Path(__file__).with_name("trust_gate.py"), root / "trust_gate.py")
    install_plugin(go_candidate.installation(plugin, evidence), root / 'plugins', PLUGIN)
    install_plugin(companion, root / 'plugins', COMPANION)
    paths = {f'idea.{name}.path': str(root / directory) for name, directory in
             [('config', 'config'), ('system', 'system'), ('plugins', 'plugins'), ('log', 'logs')]}
    # Explicit fixture trust only; do not set idea.trust.all.projects.
    options = root / 'config' / 'options'
    options.mkdir()
    app = ET.Element('application')
    component = ET.SubElement(app, 'component', name='Trusted.Paths')
    option = ET.SubElement(component, 'option', name='TRUSTED_PROJECT_PATHS')
    trusted = (project, root / 'r28-external-demand', root / 'r28-external-extra')
    if suite in ('integration', 'all') and with_toolchain_fixture:
        trusted += (saves.prepare(root), nav.prepare(root))
    entries = ET.SubElement(option, 'map')
    for path in trusted:
        ET.SubElement(entries, 'entry', key=str(path), value='true')
    component = ET.SubElement(app, 'component', name='Trusted.Paths.Settings')
    option = ET.SubElement(component, 'option', name='TRUSTED_PATHS')
    entries = ET.SubElement(option, 'list')
    for path in trusted:
        ET.SubElement(entries, 'option', value=str(path))
    ET.ElementTree(app).write(options / 'trusted-paths.xml', encoding='utf-8')
    # Suppress first-run prompts only in the throw-away profile. Explicit trust
    # of the fixture is checked independently in the companion.
    props = {**paths, 'go.acceptance.root': str(root), 'go.acceptance.suite': suite, 'go.acceptance.theme': theme,
             'idea.initially.ask.config': 'false', 'ide.show.tips.on.startup.default.value': 'false',
             # Do not replace the real agreement text. The optional bootstrap
             # agent handles the pinned OpenIDE dialog after explicit authorization.
             'jb.consents.confirmation.enabled': 'false', 'user.language': 'en', 'user.country': 'US',
             'user.home': str(root / 'home'), 'java.io.tmpdir': str(root / 'tmp'),
             'idea.auto.reload.plugins': 'false', 'ide.ui.scale': scale}
    if suite in ('integration', 'all') and with_toolchain_fixture:
        # Keep raw LSP traffic out of the report. Trace native formatting and VCS checks only.
        props['idea.log.debug.categories'] = ('#com.intellij.codeInsight.actions.ReformatCodeProcessor,'
                                              '#com.intellij.platform.lsp.impl.features.formatter,'
                                              '#com.intellij.openapi.vcs.checkin,#com.intellij.vcs.commit')
    if without_problems:
        (root / 'config/disabled_plugins.txt').write_text('com.intellij.problemsView\n', encoding='utf-8')
        props['go.acceptance.lint.withoutProblems'] = 'true'
    # A launcher may read idea.properties or a product-specific VM options
    # variable. Give both the identical values. Preserve the vendor's JVM flags.
    if platform.system() == 'Windows':
        # Use forward slashes in JVM properties; Windows Go and native paths
        # in the environment retain their native spelling.
        props = {k: v.replace('\\', '/') for k, v in props.items()}
    properties = root / 'idea.properties'
    properties.write_text('\n'.join(f'{k}={v.replace(chr(92), chr(92)*2)}' for k, v in props.items()) + '\n')
    vm_options = root / 'acceptance.vmoptions'
    vendor_lines = vendor_vm.read_text(encoding='utf-8').splitlines()
    vendor_lines = [line for line in vendor_lines if not line.startswith(('-Xmx', '-Xms'))
                    and not any(line.startswith(f'-D{k}=') for k in props)]
    vm_options.write_text('\n'.join(vendor_lines + ['-Xms256m', '-Xmx3g'] + [f'-D{k}={v}' for k, v in props.items()]) + '\n')
    # Restrict inherited environment: no GITHUB_TOKEN, proxy passwords, or
    # arbitrary Go settings. Only CI's display, locale and tool PATH are needed.
    env = {k: os.environ[k] for k in ('PATH', 'DISPLAY', 'XAUTHORITY', 'LANG', 'LC_ALL', 'LC_CTYPE', 'JAVA_HOME',
                                                'GO_ACCEPTANCE_SECONDARY_HOME', 'GO_ACCEPTANCE_EXACT_HOME', 'SystemRoot', 'WINDIR', 'ComSpec', 'PATHEXT', 'SystemDrive') if k in os.environ}
    # JAVA_TOOL_OPTIONS is recognized by a JVM created via the native JNI
    # launcher as well. This is a second, sandbox-only isolation fence if a
    # vendor-specific launcher ignores IDEA_PROPERTIES / IDEA_VM_OPTIONS.
    java_options = ' '.join('"-D' + k + '=' + v.replace('\\', '\\\\').replace('"', '\\"') + '"' for k, v in props.items())
    env.update(JAVA_TOOL_OPTIONS=java_options, HOME=str(root / 'home'), XDG_CONFIG_HOME=str(root / 'home/config'),
               XDG_CACHE_HOME=str(root / 'home/cache'), XDG_DATA_HOME=str(root / 'home/data'),
               XDG_RUNTIME_DIR=str(root / 'xdg-runtime'),
               TMPDIR=str(root / 'tmp'), IDEA_PROPERTIES=str(properties), OPENIDE_PROPERTIES=str(properties),
               IDEA_VM_OPTIONS=str(vm_options), OPENIDE_VM_OPTIONS=str(vm_options),
               IDEA_JDK=str(java.parent.parent), OPENIDE_JDK=str(java.parent.parent),
               GOPROXY='off', GOSUMDB='off', GOTOOLCHAIN='local', GOENV=str(root / 'go-env'), GOWORK='off', GOFLAGS='',
               GO_R28_DROP='parent-drop', GO_R28_EMPTY='parent-empty', GO_R28_RUNTIME='parent-runtime',
               GOPATH=str(root / 'go-path'), GOCACHE=str(root / 'cache'), GOMODCACHE=str(root / 'go-path/pkg/mod'))
    # The Go-managed cache is a CI input, not a plugin download. Work only
    # on a disposable copy, including the authenticated sumdb cache/state.
    fixture = os.environ.get('GO_ACCEPTANCE_TOOLCHAIN_FIXTURE')
    if fixture and with_toolchain_fixture and suite in ('integration', 'all'):
        source = Path(fixture).resolve(strict=True) / 'gopath'
        target = root / 'toolchain-fixture/gopath'
        shutil.copytree(source, target)
        # The source module cache is read-only. Make the private copy removable
        # (also on Windows), preserving executable bits and original contents.
        for path in [target, *target.rglob('*')]:
            if not path.is_symlink():
                path.chmod(path.stat().st_mode | stat.S_IWUSR)
        env['GO_ACCEPTANCE_TOOLCHAIN_FIXTURE'] = str(target.parent)
    if platform.system() == 'Linux' and not env.get('DISPLAY'):
        raise ValueError('DISPLAY is not set; launch under xvfb-run')
    if platform.system() == 'Windows':
        env.update(USERPROFILE=str(root / 'home'), APPDATA=str(root / 'home/appdata'),
                   LOCALAPPDATA=str(root / 'home/localappdata'), TEMP=str(root / 'tmp'), TMP=str(root / 'tmp'))
        for name in ('appdata', 'localappdata'):
            (root / 'home' / name).mkdir()
    return launcher, env, project


def configure_agreement_agent(env, agent, approval):
    """Use a test-only JVM agent once; never inject it into the vendor SDK."""
    if approval not in ('', BUILD):
        raise ValueError(f'Agreement authorization must be empty or the exact SDK build {BUILD}')
    agent = agent.resolve(strict=True)
    if not agent.is_file():
        raise ValueError('Missing agreement bootstrap agent JAR')
    with zipfile.ZipFile(agent) as archive:
        manifest = archive.read('META-INF/MANIFEST.MF').decode('utf-8')
        if 'Premain-Class: GoAcceptanceAgreement' not in manifest.splitlines():
            raise ValueError('Wrong agreement bootstrap agent')
    def quote(option):
        return '"' + option.replace('\\', '\\\\').replace('"', '\\"') + '"'
    env['JAVA_TOOL_OPTIONS'] += ' ' + quote('-javaagent:' + (agent.as_posix() if platform.system() == 'Windows' else str(agent)))
    env['JAVA_TOOL_OPTIONS'] += ' ' + quote('-Dgo.acceptance.agreement.build=' + approval)


def group_alive(pid):
    try:
        os.killpg(pid, 0)
        return True
    except ProcessLookupError:
        return False


def terminate_group(process):
    # Launch owns a dedicated POSIX session/process group, even after its
    # leader exits. Never kill unrelated IDEs or host processes by name.
    for sig, timeout in ((signal.SIGTERM, 15), (signal.SIGKILL, 5)):
        try:
            os.killpg(process.pid, sig)
        except ProcessLookupError:
            break
        try:
            process.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            continue
        # A terminated leader does not imply the group is empty.
        try:
            os.killpg(process.pid, 0)
        except ProcessLookupError:
            break
        if sig == signal.SIGTERM:
            time.sleep(1)
    try:
        process.wait(timeout=5)
    except subprocess.TimeoutExpired:
        pass


def failure_evidence(root, process, job=None, tag=None):
    report = root / 'report'
    (report / 'screenshots').mkdir(exist_ok=True)
    # This capture still works if no Swing event can be processed.
    try:
        path = report / 'screenshots' / (f'runner-{tag}.png' if tag else 'runner-failure.png')
        subprocess.run(capture_command(platform.system(), path), env={**os.environ, 'GO_ACCEPTANCE_CAPTURE': str(path)},
                       timeout=10, check=False, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except (OSError, subprocess.TimeoutExpired):
        pass
    # Only inspect JVMs belonging to the dedicated session. No environment dump.
    if process is not None:
        try:
            if job is not None:
                pids = job.pids()
            else:
                ps = subprocess.run(['ps', '-eo', 'pid,pgid,comm'], text=True, capture_output=True, timeout=5, check=True)
                pids = []
                for line in ps.stdout.splitlines()[1:]:
                    pid, pgid, comm = line.split(maxsplit=2)
                    if pgid == str(process.pid) and Path(comm).name.lower() in ('java', 'idea', 'openide'):
                        pids.append(pid)
            for pid in pids:
                with (report / (f'threads-{pid}-{tag}.txt' if tag else f'threads-{pid}.txt')).open('w') as stream:
                    subprocess.run(['jcmd', str(pid), 'Thread.print'], stdout=stream, stderr=subprocess.STDOUT, timeout=15, check=False)
        except (OSError, ValueError, subprocess.SubprocessError):
            pass


def startup_received(root, suite):
    marker = root / 'report/started.json'
    if not marker.is_file():
        return False
    data = json.loads(marker.read_text(encoding='utf-8'))
    if data != {'runId': root.name, 'suite': suite, 'phase': 'project-activity'}:
        raise ValueError('Malformed or stale IDE startup marker')
    return True


def describe_commit_failure(root):
    # The IDE publishes this diagnostic before the case record. Never copy raw
    # exception messages, document text or user-controlled strings into Actions.
    path = root / 'report' / saves.TRACE.replace('-save.json', '-save-progress.json')
    try:
        data = json.loads(path.read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return
    if not isinstance(data, dict) or data.get('runId') != root.name:
        return
    stage = data.get('commitStage')
    if stage not in ('commitFormat', 'commitImports'):
        return
    step = data.get(stage)
    result = 'preparation'
    if isinstance(step, dict):
        result = 'post-check' if 'after' in step else 'dispatch or result'
    print(f'GO ACCEPTANCE I13 {stage} ({result})', flush=True)


class ProgressMonitor:
    """Only a new validated companion checkpoint resets the idle budget.

    No heartbeat from the polling loop: an EDT or condition wait which is stuck
    must remain visible. Intermediate evidence is retained separately from the
    final failure dump. Existing per-wait and suite deadlines are unchanged.
    """
    def __init__(self, root, suite, now):
        self.root = root
        self.suite = suite
        registry = json.loads((Path(__file__).with_name('cases.json')).read_text())
        self.expected = set(registry['integration'] + registry['ui'] if suite == 'all' else registry[suite])
        self.sequence = 0
        self.last = now
        self.active = None
        self.label = 'awaiting first case'
        self.phase = None
        self.dumped = False
        self.completed = set()

    def poll(self, now):
        marker = self.root / 'report/progress.json'
        # Open directly: a separate existence check races publication of the
        # next checkpoint. Absence is not progress and never resets the budget.
        try:
            raw = marker.read_text(encoding='utf-8')
        except FileNotFoundError:
            pass
        else:
            value = json.loads(raw)
            seq = value.get('sequence')
            case = value.get('id')
            phase = value.get('phase')
            label = value.get('label')
            if (value.get('runId') != self.root.name or value.get('suite') != self.suite
                    or type(seq) is not int or seq <= 0 or seq < self.sequence or case not in self.expected
                    or phase not in ('start', 'wait', 'ready', 'complete') or not isinstance(label, str)):
                raise ValueError('Malformed or stale IDE progress marker')
            if seq > self.sequence:
                if case != self.active:
                    print(f'GO ACCEPTANCE ACTIVE {case}', flush=True)
                self.sequence, self.active, self.phase, self.label = seq, case, phase, label
                self.last, self.dumped = now, False
        # A marker may advance before the next one-second poll. Read all completed
        # records as well, so even sub-second cases appear in the live CI log.
        for path in sorted((self.root / 'report/cases').glob('*.json')):
            if path.stem in self.completed:
                continue
            value = json.loads(path.read_text(encoding='utf-8'))
            if (value.get('runId') != self.root.name or value.get('id') != path.stem
                    or path.stem not in self.expected or value.get('status') not in ('PASS', 'FAIL')):
                raise ValueError('Malformed or stale IDE case record during progress monitoring')
            self.completed.add(path.stem)
            print(f"GO ACCEPTANCE {value['status']} {path.stem} ({value.get('seconds')}s)", flush=True)
            if path.stem == saves.CASE and value['status'] == 'FAIL':
                describe_commit_failure(self.root)
            self.last, self.dumped = now, False
        elapsed = now - self.last
        if elapsed >= PROGRESS_TIMEOUT:
            return 'timeout'
        if elapsed >= PROGRESS_DIAGNOSTIC_AFTER and not self.dumped:
            self.dumped = True
            return 'diagnostic'
        return None

    def description(self):
        return f'{self.active or "startup"}: {self.phase or ""} {self.label}'


def recorded_failures(root, suite):
    """An interrupted suite has no finished marker; retain actual FAIL records.
    Report validation still rejects absent, foreign or malformed case records.
    """
    registry = json.loads(Path(__file__).with_name('cases.json').read_text())
    expected = set(registry['integration'] + registry['ui'] if suite == 'all' else registry[suite])
    failed = []
    for path in sorted((root / 'report/cases').glob('*.json')):
        try:
            value = json.loads(path.read_text(encoding='utf-8'))
            if (value.get('runId') == root.name and value.get('id') == path.stem
                    and path.stem in expected and value.get('status') == 'FAIL'):
                failed.append(path.stem)
        except (OSError, ValueError, TypeError, AttributeError):
            pass  # Independent report validation handles malformed records.
    return failed


def run(args):
    destination = args.report.resolve()
    destination.mkdir(parents=True, exist_ok=True)
    base = Path(os.environ.get('RUNNER_TEMP', tempfile.gettempdir())).resolve()
    root = Path(tempfile.mkdtemp(prefix='go-acceptance-', dir=base)).resolve()
    process = None
    job = None
    message = None
    scenario_failures = []
    started = time.monotonic()
    startup_seen = False
    monitor = None
    completed = False
    try:
        launcher, env, project = prepare(root, args.sdk.resolve(), args.plugin.resolve(), args.companion.resolve(),
                                         args.suite, args.scale, destination, getattr(args, 'theme', 'dark'),
                                         True, getattr(args, 'without_problems', False))
        if getattr(args, 'agreement_agent', None) is not None:
            configure_agreement_agent(env, args.agreement_agent, args.agreement_build)
        with (root / 'report/launcher.log').open('wb') as log:
            if platform.system() == 'Windows':
                process, job = launch_windows(launcher, project, root, env, log)
            else:
                process = subprocess.Popen([str(launcher), str(project)], cwd=root, env=env,
                                           stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
            launched = time.monotonic()
            deadline = started + args.timeout
            startup_deadline = min(deadline, launched + STARTUP_TIMEOUT)
            while time.monotonic() < deadline:
                if not startup_seen:
                    blocked = root / 'report/agreement-blocked.txt'
                    if blocked.is_file():
                        message = blocked.read_text(encoding='utf-8').strip()
                        break
                    startup_seen = startup_received(root, args.suite)
                    if not startup_seen and time.monotonic() >= startup_deadline:
                        message = 'IDE startup timeout: project activity never started; see screenshot and thread dump'
                        break
                if (root / 'report/finished.json').is_file():
                    result = json.loads((root / 'report/finished.json').read_text())
                    if (result.get('runId') != root.name or result.get('suite') != args.suite
                            or not isinstance(result.get('failed'), list)
                            or not all(isinstance(item, str) for item in result['failed'])):
                        message = 'Malformed completion record'
                    else:
                        scenario_failures = result['failed']
                        completed = True
                        if (root / 'report/harness-error.json').is_file():
                            message = 'IDE harness exception; see harness-error.json'
                    if startup_seen:
                        if monitor is None:
                            monitor = ProgressMonitor(root, args.suite, time.monotonic())
                        monitor.poll(time.monotonic())
                    break
                if startup_seen:
                    now = time.monotonic()
                    if monitor is None:
                        monitor = ProgressMonitor(root, args.suite, now)
                    progress = monitor.poll(now)
                    if progress == 'timeout':
                        message = f'IDE progress timeout ({PROGRESS_TIMEOUT}s without a checkpoint): {monitor.description()}'
                        print(message, flush=True)
                        break
                    if progress == 'diagnostic':
                        print(f'GO ACCEPTANCE NO PROGRESS ({PROGRESS_DIAGNOSTIC_AFTER}s): {monitor.description()}', flush=True)
                        failure_evidence(root, process, job, tag=f'idle-{monitor.sequence}-{len(monitor.completed)}')
                if process.poll() is not None and not (job.pids() if job is not None else group_alive(process.pid)):
                    message = f'IDE exited before test completion (launcher exit {process.returncode})'
                    break
                time.sleep(1)
            else:
                message = ('IDE acceptance timeout: a scenario or modal dialog did not finish' if startup_seen
                           else 'IDE startup timeout: project activity never started')
        if completed and (root / 'report' / nav.TRACE).is_file():
            nav.verify(root)
        if completed and (root / 'report' / saves.TRACE).is_file():
            proof = saves.repository(root)
            (root / 'report' / saves.REPO).write_text(json.dumps(proof, indent=2), encoding='utf-8')
        if message or scenario_failures:
            failure_evidence(root, process, job) if job is not None else failure_evidence(root, process)
    except Exception as error:
        message = f'{type(error).__name__}: {error}'
        if (root / 'report').is_dir():
            failure_evidence(root, process, job) if job is not None else failure_evidence(root, process)
    finally:
        cleanup_failed = False
        if process is not None:
            try:
                if job is not None:
                    job.terminate(process)
                else:
                    terminate_group(process)
            except (OSError, RuntimeError, subprocess.SubprocessError) as error:
                cleanup_failed = True
                message = f'{message + "; " if message else ""}IDE process cleanup: {error}'
        if not completed:
            scenario_failures = recorded_failures(root, args.suite)
        if (root / 'report').is_dir():
            shutil.copytree(root / 'report', destination, dirs_exist_ok=True)
        if (root / 'logs').is_dir():
            # Logs only; never upload IDE settings, caches, or credentials.
            logs = destination / 'logs'
            logs.mkdir(exist_ok=True)
            for f in (root / 'logs').rglob('*'):
                if f.is_file() and not f.is_symlink() and ('.log' in f.name or f.suffix in ('.txt', '.hprof')):
                    # Dumps can be huge and include memory; keep text logs only.
                    if f.suffix == '.hprof':
                        continue
                    target = logs / f.relative_to(root / 'logs')
                    target.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copy2(f, target)
        (destination / 'runner.json').write_text(json.dumps({'runId': root.name, 'suite': args.suite, 'scale': args.scale, 'theme': getattr(args, 'theme', 'dark'),
            'platform': platform.system(), 'arch': platform.machine(), 'seconds': round(time.monotonic() - started, 2), 'startupSeen': startup_seen, 'error': message,
            'scenarioFailures': scenario_failures,
            **({'lintRelease': os.environ.get('GO_LINT_RELEASE'), 'withoutProblems': getattr(args, 'without_problems', False)}
               if getattr(args, 'lint_ci', False) and args.suite in ('ui', 'all') else {})}, indent=2))
        # Never recursively remove anything outside the directory created here.
        if not cleanup_failed:
            shutil.rmtree(root, ignore_errors=True)
    print(message or ('IDE scenarios failed: ' + ', '.join(scenario_failures) if scenario_failures
                      else 'IDE scenarios completed; report validation follows'))
    return 1 if message or scenario_failures else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lint-ci', action='store_true')
    parser.add_argument('--sdk', type=Path, required=True)
    parser.add_argument('--plugin', type=Path, required=True)
    parser.add_argument('--companion', type=Path, required=True)
    parser.add_argument('--suite', choices=('all', 'integration', 'ui'), default='all')
    parser.add_argument('--scale', choices=('1.0', '1.5', '2.0'), default='1.0')
    parser.add_argument('--theme', choices=('dark', 'light'), default='dark')
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--timeout', type=int, default=1200)
    parser.add_argument('--agreement-agent', type=Path, help='CI-only first-run dialog observer JAR')
    parser.add_argument('--native-desktop', action='store_true', help='Explicitly opt into the experimental Windows/macOS desktop runner')
    parser.add_argument('--agreement-build', default='', help='Explicit authorization for the observed agreement, pinned to the SDK build')
    args = parser.parse_args()
    if not 60 <= args.timeout <= 2100:
        parser.error('timeout must be between 60 and 2100 seconds')
    if platform.system() not in ('Linux', 'Windows', 'Darwin') or (platform.system() != 'Linux' and not args.native_desktop):
        parser.error('Windows/macOS require explicit --native-desktop and a real interactive desktop')
    status = run(args)
    if args.lint_ci and args.suite in ('all', 'ui'):
        extra = copy.copy(args)
        extra.without_problems = True
        extra.report = args.report / 'without-problems'
        extra.suite = 'ui'
        extra.timeout = min(args.timeout, 900)
        status = max(status, run(extra))
    return status


if __name__ == '__main__':
    raise SystemExit(main())
