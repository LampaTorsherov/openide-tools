#!/usr/bin/env python3
"""Run the exact packaged Go Tools in a disposable, graphical Linux IDE.

No network service or arbitrary remote command endpoint. Only the companion's
fixed scenarios are executed. This is intentionally independent of Starter's
published product-specific artifacts, which may not exist for OpenIDE.
"""
import argparse
import json
import os
from pathlib import Path, PurePosixPath
import platform
import shutil
import signal
import stat
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[2]
BUILD = '263.7307.200.5'
PLUGIN = 'io.github.lampatorsherov.go.tools'
COMPANION = PLUGIN + '.acceptance'
# Startup is distinct from the full integration suite's execution budget.
STARTUP_TIMEOUT = 180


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
    info = json.loads((sdk / 'product-info.json').read_text(encoding='utf-8'))
    if (info.get('productCode'), info.get('buildNumber')) != ('IC', BUILD):
        raise ValueError('Wrong OpenIDE SDK')
    aliases = {'x86_64': {'x86_64', 'amd64'}, 'aarch64': {'aarch64', 'arm64'}}
    arch = aliases.get(platform.machine().lower(), {platform.machine().lower()})
    matches = [entry for entry in info.get('launch', [])
               if entry.get('os', '').lower() == 'linux' and entry.get('arch', '').lower() in arch]
    if len(matches) != 1:
        raise ValueError(f'Expected one Linux launcher for {arch}; got {len(matches)}')
    launcher = matches[0]

    def inside(name):
        path = (sdk / launcher[name]).resolve(strict=True)
        if not path.is_relative_to(sdk.resolve()):
            raise ValueError(f'Launcher path outside SDK: {name}')
        return path

    return inside('launcherPath'), inside('vmOptionsFilePath'), inside('javaExecutablePath')


def make_fixture(root):
    project = root / 'project'
    project.mkdir()
    (root / 'fixture.marker').write_text('Go Tools acceptance fixture, disposable\n')
    # No external dependencies, no vendor/remote services or credentials.
    (project / 'go.mod').write_text('module example.invalid/acceptance\n\ngo 1.23.0\n')
    (project / 'main.go').write_text('''package main

import (
    "fmt"
    "os"
)

func value() int { return 42 }
func main() {
    if len(os.Args) > 1 && os.Args[1] == "require-prepared" {
        marker, err := os.ReadFile("prepare-marker.txt")
        if err != nil || string(marker) != "GO_ACCEPTANCE_PREPARED" { panic("Before Launch did not run") }
    }
    if err := os.WriteFile("run-marker.txt", []byte("GO_ACCEPTANCE_RUN"), 0600); err != nil { panic(err) }
    fmt.Println(value())
}
''')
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
''')
    (project / 'prepare').mkdir()
    (project / 'prepare/main.go').write_text('''package main

import "os"

func main() {
    if err := os.WriteFile("prepare-marker.txt", []byte("GO_ACCEPTANCE_PREPARED"), 0600); err != nil { panic(err) }
}
''')
    return project


def prepare(root, sdk, plugin, companion, suite, scale, theme="dark"):
    launcher, vendor_vm, java = select_launcher(sdk)
    for name in ('config', 'system', 'plugins', 'logs', 'report', 'home', 'tmp', 'cache', 'go-path'):
        (root / name).mkdir()
    (root / 'xdg-runtime').mkdir(mode=0o700)
    project = make_fixture(root)
    install_plugin(plugin, root / 'plugins', PLUGIN)
    install_plugin(companion, root / 'plugins', COMPANION)
    paths = {f'idea.{name}.path': str(root / directory) for name, directory in
             [('config', 'config'), ('system', 'system'), ('plugins', 'plugins'), ('log', 'logs')]}
    # Explicit fixture trust only; do not set idea.trust.all.projects.
    options = root / 'config' / 'options'
    options.mkdir()
    app = ET.Element('application')
    component = ET.SubElement(app, 'component', name='Trusted.Paths')
    option = ET.SubElement(component, 'option', name='TRUSTED_PROJECT_PATHS')
    ET.SubElement(ET.SubElement(option, 'map'), 'entry', key=str(project), value='true')
    component = ET.SubElement(app, 'component', name='Trusted.Paths.Settings')
    option = ET.SubElement(component, 'option', name='TRUSTED_PATHS')
    ET.SubElement(ET.SubElement(option, 'list'), 'option', value=str(project))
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
    # A launcher may read idea.properties or a product-specific VM options
    # variable. Give both the identical values. Preserve the vendor's JVM flags.
    properties = root / 'idea.properties'
    properties.write_text('\n'.join(f'{k}={v.replace(chr(92), chr(92)*2)}' for k, v in props.items()) + '\n')
    vm_options = root / 'acceptance.vmoptions'
    vendor_lines = vendor_vm.read_text(encoding='utf-8').splitlines()
    vendor_lines = [line for line in vendor_lines if not line.startswith(('-Xmx', '-Xms'))
                    and not any(line.startswith(f'-D{k}=') for k in props)]
    vm_options.write_text('\n'.join(vendor_lines + ['-Xms256m', '-Xmx3g'] + [f'-D{k}={v}' for k, v in props.items()]) + '\n')
    # Restrict inherited environment: no GITHUB_TOKEN, proxy passwords, or
    # arbitrary Go settings. Only CI's display, locale and tool PATH are needed.
    env = {k: os.environ[k] for k in ('PATH', 'DISPLAY', 'XAUTHORITY', 'LANG', 'LC_ALL', 'LC_CTYPE', 'JAVA_HOME') if k in os.environ}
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
               GOPATH=str(root / 'go-path'), GOCACHE=str(root / 'cache'), GOMODCACHE=str(root / 'go-path/pkg/mod'))
    if not env.get('DISPLAY'):
        raise ValueError('DISPLAY is not set; launch under xvfb-run')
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
    env['JAVA_TOOL_OPTIONS'] += ' ' + quote('-javaagent:' + str(agent))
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


def failure_evidence(root, process):
    report = root / 'report'
    (report / 'screenshots').mkdir(exist_ok=True)
    # This capture still works if no Swing event can be processed.
    try:
        subprocess.run(['import', '-window', 'root', str(report / 'screenshots/runner-failure.png')],
                       timeout=10, check=False, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except (OSError, subprocess.TimeoutExpired):
        pass
    # Only inspect JVMs belonging to the dedicated session. No environment dump.
    if process is not None:
        try:
            ps = subprocess.run(['ps', '-eo', 'pid,pgid,comm'], text=True, capture_output=True, timeout=5, check=True)
            for line in ps.stdout.splitlines()[1:]:
                pid, pgid, comm = line.split(maxsplit=2)
                if pgid == str(process.pid) and comm in ('java', 'idea', 'openide', 'openIDE'):
                    with (report / f'threads-{pid}.txt').open('w') as stream:
                        subprocess.run(['jcmd', pid, 'Thread.print'], stdout=stream, stderr=subprocess.STDOUT, timeout=15, check=False)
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


def run(args):
    destination = args.report.resolve()
    destination.mkdir(parents=True, exist_ok=True)
    base = Path(os.environ.get('RUNNER_TEMP', tempfile.gettempdir())).resolve()
    root = Path(tempfile.mkdtemp(prefix='go-acceptance-', dir=base)).resolve()
    process = None
    message = None
    scenario_failures = []
    started = time.monotonic()
    startup_seen = False
    try:
        launcher, env, project = prepare(root, args.sdk.resolve(), args.plugin.resolve(), args.companion.resolve(), args.suite, args.scale, getattr(args, 'theme', 'dark'))
        if getattr(args, 'agreement_agent', None) is not None:
            configure_agreement_agent(env, args.agreement_agent, args.agreement_build)
        with (root / 'report/launcher.log').open('wb') as log:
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
                    elif result['failed']:
                        scenario_failures = result['failed']
                    break
                if process.poll() is not None and not group_alive(process.pid):
                    message = f'IDE exited before test completion (launcher exit {process.returncode})'
                    break
                time.sleep(1)
            else:
                message = ('IDE acceptance timeout: a scenario or modal dialog did not finish' if startup_seen
                           else 'IDE startup timeout: project activity never started')
        if message or scenario_failures:
            failure_evidence(root, process)
    except Exception as error:
        message = f'{type(error).__name__}: {error}'
        if (root / 'report').is_dir():
            failure_evidence(root, process)
    finally:
        if process is not None:
            terminate_group(process)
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
            'seconds': round(time.monotonic() - started, 2), 'startupSeen': startup_seen, 'error': message,
            'scenarioFailures': scenario_failures}, indent=2))
        # Never recursively remove anything outside the directory created here.
        shutil.rmtree(root, ignore_errors=True)
    print(message or ('IDE scenarios failed: ' + ', '.join(scenario_failures) if scenario_failures
                      else 'IDE scenarios completed; report validation follows'))
    return 1 if message or scenario_failures else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sdk', type=Path, required=True)
    parser.add_argument('--plugin', type=Path, required=True)
    parser.add_argument('--companion', type=Path, required=True)
    parser.add_argument('--suite', choices=('all', 'integration', 'ui'), default='all')
    parser.add_argument('--scale', choices=('1.0', '1.5', '2.0'), default='1.0')
    parser.add_argument('--theme', choices=('dark', 'light'), default='dark')
    parser.add_argument('--report', type=Path, required=True)
    parser.add_argument('--timeout', type=int, default=1200)
    parser.add_argument('--agreement-agent', type=Path, help='CI-only first-run dialog observer JAR')
    parser.add_argument('--agreement-build', default='', help='Explicit authorization for the observed agreement, pinned to the SDK build')
    args = parser.parse_args()
    if not 60 <= args.timeout <= 1800:
        parser.error('timeout must be between 60 and 1800 seconds')
    if platform.system() != 'Linux':
        parser.error('the graphical launcher is currently supported on Linux/Xvfb only')
    return run(args)


if __name__ == '__main__':
    raise SystemExit(main())
