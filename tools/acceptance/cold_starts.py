#!/usr/bin/env python3
"""Separate JVM lifecycle probes, with a persistent disposable project/profile.

Linux graphical acceptance only (the approved release matrix). The shell
wrapper counts every gopls serve exec without touching the LSP byte stream.
No wrapper, cold property or fixture is included in the product ZIP.
"""
import argparse
import json
import math
import os
from pathlib import Path
import platform
import re
import shlex
import shutil
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET

import run_ide
from h_fixtures import same

TOPOLOGIES = {'I51-cold-single-module': 'single', 'I52-cold-independent-modules': 'multi'}
PHASES = ('seed', 'tabs', 'empty')
PHASE_TIMEOUT = 420


def expected_paths(topology):
    return (['.'], ['main.go']) if topology == 'single' else (['.', 'cold-member'], ['cold-member/main.go', 'main.go'])


def serve_wrapper(path, executable, log):
    """Fixed real executable and private log, never echo argv or env."""
    path.parent.mkdir()
    path.write_text('#!/bin/sh\n'
                    'if [ "$1" = serve ]; then\n'
                    f'  printf "%s\\n" "$$" >> {shlex.quote(str(log))} || exit 125\n'
                    'fi\n'
                    f'exec {shlex.quote(str(executable))} "$@"\n', encoding='utf-8')
    path.chmod(0o700)


def json_object(path):
    data = json.loads(path.read_text(encoding='utf-8'))
    if not isinstance(data, dict):
        raise ValueError(f'{path}: expected object')
    return data


def pids(path):
    values = [int(line) for line in path.read_text(encoding='utf-8').splitlines()]
    if any(n <= 1 for n in values) or len(values) != len(set(values)):
        raise ValueError('invalid or duplicate serve PID')
    return values


def pid_alive(pid):
    # Linux only. A zombie is still unreaped ownership, not a clean exit.
    return Path('/proc', str(pid)).exists()


def fixture_phase(run_id, topology, phase, ide_pid, serve):
    """Expected shape for unit-test fixtures, never called by the launcher."""
    contexts, tabs = expected_paths(topology)
    demand = phase != 'empty'
    proof = dict(runId=run_id, topology=topology, phase=phase, idePid=ide_pid,
                tabs=tabs if demand else [], contexts=contexts, folders=contexts if demand else [],
                clients=int(demand), initialized=demand, serveStarts=serve, serveLive=serve[-1:] if demand else [],
                status='RESOLVED', projection='CURRENT', packagesCurrent=True, dedicated=True, trusted=True,
                routingHintPresent=True, stableSeconds=3, projectDisposed=True, serveAfterClose=[], seconds=1.0)
    if topology == 'single':
        proof['coverage'] = dict(name='Acceptance cold-coverage', file='12345678-0000-0000-0000-123456789abc.gocover',
                                 sha='a'*64, covered=1, total=2, shown=phase == 'tabs')
    return proof


def module_storage(project):
    """Observe only the two fixed fixture files. Never follow paths from XML."""
    idea = project / '.idea'
    def read(name):
        path = idea / name
        if idea.is_symlink() or path.is_symlink():
            return None, 'symlink'
        try:
            return ET.parse(path).getroot(), 'ok'
        except FileNotFoundError:
            return None, 'missing'
        except (ET.ParseError, OSError, ValueError):
            return None, 'unreadable'

    registry, xml = read('modules.xml')
    module, iml = read('go-tools.iml')
    entries = [] if registry is None else registry.findall("./component[@name='ProjectModuleManager']/modules/module")
    expected = '$PROJECT_DIR$/.idea/go-tools.iml'
    return dict(registry=xml, iml=iml, moduleCount=len(entries),
                registered=len(entries) == 1 and entries[0].get('filepath') == expected,
                moduleType=module.get('type') if module is not None and module.tag == 'module' else None)


def validate_model(directory, topology, phase, fixture_id):
    model = json_object(directory / 'cold-model.json')
    # Both Go contexts in I52 belong to one native IDE module.
    before = model.get('beforeJps')
    if (model.get('runId') != fixture_id or model.get('phase') != phase or model.get('topology') != topology
            or not isinstance(before, list) or not all(isinstance(row, dict) and
                isinstance(row.get('name'), str) and isinstance(row.get('type'), str) for row in before)):
        raise ValueError(f'{phase}: missing or mismatched cold model evidence')
    if not same(model.get('afterJps'), [dict(name='go-tools', type='OPENIDE_GO_MODULE')]):
        raise ValueError(f'{phase}: wrong module after JPS synchronization: {model.get("afterJps")!r}')
    saved = json_object(directory / 'cold-storage.json')
    if saved.get('runId') != fixture_id or saved.get('phase') != phase or saved.get('topology') != topology:
        raise ValueError(f'{phase}: mismatched persisted model evidence')
    expected = dict(registry='ok', iml='ok', moduleCount=1, registered=True, moduleType='OPENIDE_GO_MODULE')
    for stage in ('beforeOpen', 'afterExit'):
        if stage == 'beforeOpen' and phase == 'seed':
            continue
        if not same(saved.get(stage), expected):
            raise ValueError(f'{phase}: invalid saved Go module {stage}: {saved.get(stage)!r}')


def validate_phase(directory, topology, phase, fixture_id):
    observed = json_object(directory / 'cold-observation.json')
    runner = json_object(directory / 'cold-runner.json')
    env = json_object(directory / 'ide-environment.json')
    launches = pids(directory / 'cold-serve.log')
    ide_pid = observed.get('idePid')
    if type(ide_pid) is not int or ide_pid <= 1 or ide_pid in launches:
        raise ValueError('invalid cold IDE PID')
    if (phase == 'tabs' and len(launches) != 1 or phase == 'empty' and launches or
            phase == 'seed' and not launches):
        raise ValueError(f'{phase}: incorrect number of gopls starts: {launches}')
    expected = fixture_phase(fixture_id, topology, phase, ide_pid, launches)
    # Only the seed is permitted to have multiple launches. Its final live
    # process must be one of the recorded launches (not an unrelated PID).
    live = observed.get('serveLive')
    if phase == 'seed':
        if not isinstance(live, list) or len(live) != 1 or live[0] not in launches:
            raise ValueError('missing final seed process')
        expected['serveLive'] = live
    if type(observed.get('routingHintPresent')) is not bool:
        raise ValueError('missing routing hint observation')
    expected['routingHintPresent'] = observed['routingHintPresent']  # diagnostic, not a required implementation strategy
    seconds = observed.get('seconds')
    if type(seconds) not in (int, float) or not math.isfinite(seconds) or seconds <= 0:
        raise ValueError('invalid phase duration')
    expected['seconds'] = seconds
    if topology == 'single':
        cov = observed.get('coverage')
        if not isinstance(cov, dict) or set(cov) != {'name','file','sha','covered','total','shown'} or (
                cov['name'] != 'Acceptance cold-coverage' or
                not isinstance(cov['file'], str) or not re.fullmatch(r'[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\.gocover', cov['file']) or
                not isinstance(cov['sha'], str) or not re.fullmatch(r'[0-9a-f]{64}', cov['sha']) or
                type(cov['covered']) is not int or type(cov['total']) is not int or
                not 0 < cov['covered'] <= cov['total'] or cov['shown'] is not (phase == 'tabs')):
            raise ValueError(f'{phase}: invalid persisted coverage observation')
        expected['coverage'] = cov
    if not same(observed, expected):
        fields = sorted(k for k in set(expected) | set(observed)
                        if k not in observed or k not in expected or not same(observed[k], expected[k]))
        raise ValueError(f'{phase}: invalid native cold observation ({", ".join(fields)})')
    validate_model(directory, topology, phase, fixture_id)
    if (runner.get('runId') != fixture_id or runner.get('phase') != phase or runner.get('topology') != topology
            or runner.get('error') is not None or runner.get('normalExit') is not True
            or runner.get('exitCode') != 0 or runner.get('serveAfterExit') != []
            or runner.get('ideAliveAfterExit') is not False):
        raise ValueError(f'{phase}: no verified clean JVM/process exit')
    if (env.get('runId') != fixture_id or env.get('build') != run_ide.BUILD
            or not str(env.get('os', '')).startswith('Linux') or not str(env.get('java', '')).startswith('25')
            or env.get('themeRequested') != runner.get('theme') or env.get('themeDark') is not (runner.get('theme') == 'dark')
            or env.get('uiScaleRequested') != runner.get('scale') or not isinstance(env.get('actualUiScale'), (int, float))
            or not math.isfinite(env['actualUiScale']) or abs(env['actualUiScale'] - float(runner['scale'])) > .02):
        raise ValueError(f'{phase}: wrong cold IDE environment')
    shot = directory / 'screenshots' / f'cold-{topology}-{phase}-observed.png'
    if not shot.is_file() or not shot.stat().st_size or (directory / 'cold-error.json').exists():
        raise ValueError(f'{phase}: missing screenshot or native error')
    return observed


def validate_case(directory, case, main_run_id, theme, scale):
    topology = TOPOLOGIES[case]
    record = json_object(directory / 'case.json')
    fixture_id = record.get('fixtureId')
    if (record.get('id') != case or record.get('runId') != main_run_id
            or not isinstance(fixture_id, str) or not fixture_id.startswith('go-cold-')
            or record.get('status') not in ('PASS', 'FAIL')):
        raise ValueError('invalid cold case identity')
    seconds = record.get('seconds')
    if type(seconds) not in (int,float) or not math.isfinite(seconds) or seconds <= 0:
        raise ValueError('invalid cold case duration')
    if record['status'] == 'FAIL':
        if not isinstance(record.get('error'), str) or not record['error']:
            raise ValueError('missing cold failure cause')
        return record
    if record.get('error') is not None:
        raise ValueError('PASS with cold error')
    observed = [validate_phase(directory / phase, topology, phase, fixture_id) for phase in PHASES]
    for phase in PHASES:
        r = json_object(directory / phase / 'cold-runner.json')
        if r.get('theme') != theme or r.get('scale') != scale:
            raise ValueError('cold phase belongs to a different profile')
    if topology == 'single':
        histories = [{k:v for k,v in p['coverage'].items() if k != 'shown'} for p in observed]
        if histories[1:] != histories[:1] * 2:
            raise ValueError('Coverage history changed across JVM restarts')
    ide_pids = [p['idePid'] for p in observed]
    serve_pids = [n for p in observed for n in p['serveStarts']]
    if len(set(ide_pids + serve_pids)) != len(ide_pids + serve_pids):
        raise ValueError('cold phases reused a JVM or serve process')
    if record.get('idePids') != ide_pids:
        raise ValueError('cold phase PID evidence mismatch')
    return record


def launch_phase(root, launcher, env, project, dest, topology, phase, theme, scale):
    report = root / 'report'
    log_path = root / 'cold-serve.log'
    log_path.write_text('', encoding='utf-8')
    env = dict(env)
    env['JAVA_TOOL_OPTIONS'] += f' -Dgo.acceptance.cold.phase={phase} -Dgo.acceptance.cold.topology={topology}'
    process = None
    message = None
    normal_exit = False
    storage = dict(runId=root.name, phase=phase, topology=topology, beforeOpen=module_storage(project))
    try:
        with (report / 'launcher.log').open('wb') as log:
            process = subprocess.Popen([str(launcher), str(project)], cwd=root, env=env,
                                       stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
            deadline = time.monotonic() + PHASE_TIMEOUT
            while time.monotonic() < deadline:
                for name in ('cold-error.json', 'harness-error.json', 'agreement-blocked.txt'):
                    if (report / name).is_file():
                        raise RuntimeError(f'{phase}: {name}')
                if process.poll() is not None and not run_ide.group_alive(process.pid):
                    if process.returncode != 0 or not (report / 'cold-observation.json').is_file():
                        raise RuntimeError(f'{phase}: IDE exited without a successful observation ({process.returncode})')
                    normal_exit = True
                    break
                time.sleep(.5)
            else:
                raise TimeoutError(f'{phase}: cold IDE observation or shutdown timed out')
    except Exception as error:
        message = f'{type(error).__name__}: {error}'
        run_ide.failure_evidence(root, process)
    finally:
        if process is not None and not normal_exit:
            run_ide.terminate_group(process)
            if run_ide.group_alive(process.pid):
                message = (message or '') + '; owned process group did not terminate'
        try:
            launches = pids(log_path)
        except (OSError,ValueError) as error:
            launches = []
            message = (message or '') + f'; malformed serve log: {error}'
        observation = report / 'cold-observation.json'
        try:
            ide_pid = json_object(observation).get('idePid') if observation.is_file() else None
        except (OSError,ValueError) as error:
            ide_pid = None
            message = (message or '') + f'; malformed observation: {error}'
        (report / 'cold-runner.json').write_text(json.dumps(dict(runId=root.name, phase=phase, topology=topology,
            theme=theme, scale=scale, normalExit=normal_exit, exitCode=process.returncode if process else None,
            serveAfterExit=[pid for pid in launches if pid_alive(pid)],
            ideAliveAfterExit=pid_alive(ide_pid) if type(ide_pid) is int else None, error=message), indent=2))
        storage['afterExit'] = module_storage(project)
        (report / 'cold-storage.json').write_text(json.dumps(storage, indent=2), encoding='utf-8')
        shutil.copy2(log_path, report / log_path.name)
        # Preserve text logs per JVM. Do not copy config, caches or heap dumps.
        for path in (root / 'logs').rglob('*'):
            if path.is_file() and not path.is_symlink() and ('.log' in path.name or path.suffix == '.txt'):
                target = report / 'logs' / path.relative_to(root / 'logs')
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(path, target)
        shutil.move(str(report), dest)
        report.mkdir()
        # Fresh logs on the next launch, same actual config/system/project.
        shutil.rmtree(root / 'logs'); (root / 'logs').mkdir()
    if message:
        raise RuntimeError(message)
    return validate_phase(dest, topology, phase, root.name)


def run_case(args, destination, case, main):
    topology = TOPOLOGIES[case]
    root = Path(tempfile.mkdtemp(prefix='go-cold-', dir=os.environ.get('RUNNER_TEMP'))).resolve()
    start = time.monotonic()
    destination.mkdir(parents=True)
    observations = []
    error = None
    try:
        launcher, env, project = run_ide.prepare(root, args.sdk.resolve(), args.plugin.resolve(), args.companion.resolve(),
                                                 'integration', args.scale, destination, args.theme, with_toolchain_fixture=False)
        if args.agreement_agent:
            run_ide.configure_agreement_agent(env, args.agreement_agent, args.agreement_build)
        actual = shutil.which('gopls', path=env['PATH'])
        if actual is None:
            raise ValueError('Missing actual pinned gopls')
        wrapper = root / 'cold-bin/gopls'
        serve_wrapper(wrapper, Path(actual).resolve(strict=True), root / 'cold-serve.log')
        env['PATH'] = str(wrapper.parent) + os.pathsep + env['PATH']
        if topology == 'multi':
            member = project / 'cold-member'; member.mkdir()
            (member / 'go.mod').write_text('module example.invalid/cold-member\n\ngo 1.23.0\n', encoding='utf-8')
            (member / 'main.go').write_text('package main\nfunc value() int { return 73 }\nfunc main(){ println(value()) }\n', encoding='utf-8')
        for phase in PHASES:
            print(f'GO ACCEPTANCE COLD {topology} {phase}', flush=True)
            observations.append(launch_phase(root, launcher, env, project, destination / phase, topology, phase, args.theme, args.scale))
    except Exception as exc:
        error = f'{type(exc).__name__}: {exc}'
    finally:
        # Owned temporary directory only. Each phase has already exited or
        # received process-group cleanup before another one is attempted.
        record = dict(id=case, runId=main['runId'], fixtureId=root.name,
                      status='FAIL' if error else 'PASS', error=error,
                      seconds=round(time.monotonic() - start, 3), idePids=[row['idePid'] for row in observations])
        (destination / 'case.json').write_text(json.dumps(record, indent=2), encoding='utf-8')
        shutil.rmtree(root, ignore_errors=True)
    if not error:
        try:
            validate_case(destination, case, main['runId'], args.theme, args.scale)
        except (ValueError, OSError, TypeError, KeyError) as exc:
            error = str(exc)
            record.update(status='FAIL', error=error)
            (destination / 'case.json').write_text(json.dumps(record, indent=2), encoding='utf-8')
    print(f'{case}: {error or "PASS"}', flush=True)
    return bool(error)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('sdk', 'plugin', 'companion', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--scale', choices=('1.0', '1.5', '2.0'), required=True)
    parser.add_argument('--theme', choices=('dark', 'light'), required=True)
    parser.add_argument('--agreement-agent', type=Path)
    parser.add_argument('--agreement-build', default='')
    args = parser.parse_args()
    if platform.system() != 'Linux':
        parser.error('Cold starts are part of the Linux graphical matrix')
    main_record = json_object(args.report / 'runner.json')
    if (main_record.get('suite') not in ('all', 'integration') or main_record.get('platform') != 'Linux'
            or main_record.get('theme') != args.theme or main_record.get('scale') != args.scale):
        parser.error('Main report/profile mismatch')
    failed = [run_case(args, args.report / 'cold-starts' / case, case, main_record) for case in TOPOLOGIES]
    return int(any(failed))


if __name__ == '__main__':
    raise SystemExit(main())
