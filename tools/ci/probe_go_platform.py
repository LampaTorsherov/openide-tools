"""Manual GitHub Actions acquisition and evidence for the offline Go Tools check."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
from types import SimpleNamespace
import zipfile

from go_candidate import build_zip, download_asset, github
from check_go_platform import TARGETS, check_home, digest, run

COMMUNITY = 'JetBrains/intellij-community'
VERIFIER = '1.411'
VERIFIER_URL = ('https://packages.jetbrains.team/maven/p/intellij-plugin-verifier/intellij-plugin-verifier/'
                f'org/jetbrains/intellij/plugins/verifier-cli/{VERIFIER}/verifier-cli-{VERIFIER}-all.jar')
OPENIDE_BUILD = TARGETS['openide'][2]
OPENIDE_ARCHIVE = f'openIDE-{OPENIDE_BUILD}.tar.gz'


def idea_home(work, row):
    version = os.environ['IDEA_VERSION']
    if not re.fullmatch(r'2026\.3(?:\.[0-9]+)*', version):
        raise ValueError('Expected a numbered 2026.3 OSS release')
    row.update(repository=COMMUNITY, tag='idea/' + version)
    release = github(f'repos/{COMMUNITY}/releases/tags/idea%2F{version}')
    if release['tag_name'] != row['tag'] or release['draft'] or release['prerelease']:
        raise ValueError('Expected the requested published stable IDEA release')
    candidates = [a for a in release['assets'] if a['name'].lower().endswith('.tar.gz')
                  and not re.search('arm|aarch|no-jbr|sources', a['name'], re.I)]
    if len(candidates) != 1:
        row['assets'] = [a['name'] for a in release['assets']]
        raise ValueError('Expected a unique Linux x64 OSS tar.gz')
    asset = candidates[0]
    row.update(assetId=int(asset['id']), archive=asset['name'])
    archive = work / 'idea.tar.gz'
    download_asset(f"repos/{COMMUNITY}/releases/assets/{row['assetId']}", asset, archive, row)
    root = work / 'oss'
    root.mkdir()
    with tarfile.open(archive, 'r:gz') as package:
        package.extractall(root, filter='data')
    homes = [p for p in [root, *root.iterdir()] if (p / 'product-info.json').is_file()]
    if len(homes) != 1:
        raise ValueError('Expected one Linux OSS installation in the archive')
    return homes[0]


def openide_home(row):
    row.update(source=f'https://download.openide.ru/{OPENIDE_BUILD}/{OPENIDE_ARCHIVE}', archive=OPENIDE_ARCHIVE)
    if os.environ.get('OPENIDE_ACQUIRED') != 'success':
        raise ValueError('Pinned SDK acquisition failed, see openide-fetch.log')
    # The existing composite action verifies the vendor sidecar and repository pin.
    row['sha256'] = digest(Path(os.environ['RUNNER_TEMP']) / 'openide-downloads' / OPENIDE_ARCHIVE)
    return Path(os.environ['OPENIDE_HOME'])


def inventory(role, home, output, row):
    folder = output / role
    folder.mkdir()
    for name in ('product-info.json', 'build.txt'):
        path = home / name
        if path.is_file() and path.resolve() == path:
            shutil.copyfile(path, folder / name)
    info = json.loads((folder / 'product-info.json').read_text(encoding='utf-8'))
    row.update(name=info['name'], code=info['productCode'], build=info['buildNumber'])
    row['target'] = check_home(role, home, info)
    row['descriptorsSha256'] = digest(home / 'modules/module-descriptors.jar')
    return home


def java25(output, row):
    result = subprocess.check_output(['java', '-version'], stderr=subprocess.STDOUT, text=True, timeout=30)
    (output / 'java-version.txt').write_text(result, encoding='utf-8')
    row['version'] = result.splitlines()[0]
    if not re.search(r'version "25[."]', row['version']):
        raise ValueError('Java 25 required')
    return True


def verifier(work, row):
    row.update(source=VERIFIER_URL, version=VERIFIER)
    jar = work / f'verifier-cli-{VERIFIER}-all.jar'
    subprocess.run(['curl', '--fail', '--silent', '--show-error', '--location', '--proto', '=https',
                    '--proto-redir', '=https', '--connect-timeout', '20', '--max-time', '240',
                    '--output', str(jar), VERIFIER_URL], check=True, timeout=250)
    row['sha256'] = digest(jar)
    with zipfile.ZipFile(jar) as package:
        if b'Main-Class:' not in package.read('META-INF/MANIFEST.MF') or package.testzip():
            raise ValueError('Invalid Plugin Verifier CLI JAR')
    return jar


def probe(work, output):
    output.mkdir(parents=True, exist_ok=True)
    record = dict(revision=os.environ['GITHUB_SHA'], staticPassed=False, inputs={})
    report = output / 'probe.json'
    if report.exists():
        raise FileExistsError(report)

    def save():
        report.write_text(json.dumps(record, indent=2) + '\n', encoding='utf-8')

    def acquire(key, load):
        row = record['inputs'][key] = dict(available=False)
        save()
        try:
            value = load(row)
            row['available'] = True
            return value
        except (OSError, ValueError, KeyError, TypeError, IndexError, tarfile.TarError,
                zipfile.BadZipFile, subprocess.SubprocessError) as error:
            row['error'] = str(error)
            return None
        finally:
            save()
            print(key, json.dumps(row), flush=True)

    runtime = acquire('java', lambda row: java25(output, row))
    openide = acquire('openide', lambda row: inventory('openide', openide_home(row), output, row))
    plugin = acquire('build', lambda row: build_zip(work, row))
    idea = acquire('idea', lambda row: inventory('idea', idea_home(work, row), output, row))
    os.environ.pop('GH_TOKEN', None)
    cli = acquire('verifier', lambda row: verifier(work, row))
    if runtime and plugin and cli:
        inputs = record['inputs']
        if digest(plugin) != inputs['build']['pluginSha256'] or digest(cli) != inputs['verifier']['sha256']:
            record['error'] = 'Verification inputs differ from the acquired files'
        else:
            record['staticPassed'] = run(SimpleNamespace(plugin=plugin, verifier=cli, openide=openide,
                                                         idea=idea, reports=output / 'verification'))
        save()
    return record['staticPassed']


if __name__ == '__main__':
    with tempfile.TemporaryDirectory(dir=os.environ['RUNNER_TEMP']) as temp:
        sys.exit(0 if probe(Path(temp).resolve(), Path('build/go-platform')) else 1)
