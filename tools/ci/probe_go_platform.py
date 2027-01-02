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


def idea_asset(row, release=None):
    version = os.environ['IDEA_VERSION']
    if not re.fullmatch(r'2026\.3(?:\.[0-9]+)*', version):
        raise ValueError('Expected a numbered 2026.3 OSS release')
    row.update(repository=COMMUNITY, tag='idea/' + version)
    if release is None:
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
    if not re.fullmatch('sha256:[0-9a-f]{64}', asset.get('digest') or ''):
        raise ValueError('Missing GitHub SHA-256')
    row.update(expectedSha256=asset['digest'][7:],
               source=f"https://api.github.com/repos/{COMMUNITY}/releases/assets/{row['assetId']}")
    return asset


def idea_key(row):
    return f"{row['tag'].removeprefix('idea/')}-{row['assetId']}-{row['expectedSha256']}"


def prepare_idea():
    # Keep release metadata outside the cache. Only the selected tarball is reusable.
    row = {}
    asset = idea_asset(row)
    release = dict(tag_name=row['tag'], draft=False, prerelease=False,
                   assets=[{k: asset[k] for k in ('id', 'name', 'digest')}])
    with Path(os.environ['GITHUB_OUTPUT']).open('a', encoding='utf-8') as stream:
        print('key=' + idea_key(row), file=stream)
        print('release=' + json.dumps(release, separators=(',', ':')), file=stream)


def idea_archive(work, row):
    cached = os.environ.get('IDEA_CACHE_KEY')
    release = json.loads(os.environ['IDEA_RELEASE']) if cached else None
    asset = idea_asset(row, release)
    if cached and cached != idea_key(row):
        raise ValueError('IDEA cache key differs from the selected release')
    archive = work / 'idea.tar.gz'
    row['cache'] = 'disabled'
    if cached:
        archive = Path(os.environ['RUNNER_TEMP']) / 'idea-oss-downloads' / 'idea.tar.gz'
        archive.parent.mkdir(exist_ok=True)
        row['cache'] = 'miss'
        if archive.is_file() and not archive.is_symlink():
            actual = digest(archive)
            if actual == row['expectedSha256']:
                row.update(cache='hit', sha256=actual)
                return archive
            row['cache'] = 'rejected'
            print('Invalid IDEA OSS cache digest, fetching the release asset', flush=True)

    # gh can leave a partial file after a connection reset. Never resume it or
    # retry a digest mismatch. Publish only verified bytes on the same filesystem.
    endpoint = f"repos/{COMMUNITY}/releases/assets/{row['assetId']}"
    for attempt in (1, 2):
        row['downloadAttempts'] = attempt
        partial = work / 'idea.tar.gz.part'
        try:
            download_asset(endpoint, asset, partial, row)
            partial.replace(archive)
            return archive
        except subprocess.CalledProcessError:
            if attempt == 2:
                raise
            print('IDEA OSS transfer failed, retrying once from byte zero', flush=True)
        finally:
            partial.unlink(missing_ok=True)


def idea_home(work, row):
    archive = idea_archive(work, row)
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


def stage_idea(output):
    # This directory and its metadata are private to the job, outside the cache.
    work = Path(os.environ['RUNNER_TEMP']) / 'idea-oss-work'
    work.mkdir()
    row = {}
    try:
        home = inventory('idea', idea_home(work, row), output, row)
        row['home'] = str(home.relative_to(work))
    finally:
        (work / 'input.json').write_text(json.dumps(row), encoding='utf-8')
        print('IDEA OSS', json.dumps(row), flush=True)


def idea_input(work, output, row):
    if not os.environ.get('IDEA_CACHE_KEY'):
        return inventory('idea', idea_home(work, row), output, row)
    stage = Path(os.environ['RUNNER_TEMP']) / 'idea-oss-work'
    row.update(json.loads((stage / 'input.json').read_text(encoding='utf-8')))
    relative = row.pop('home', None)
    if not relative or os.environ.get('IDEA_STAGED') != 'success':
        raise ValueError('IDEA OSS acquisition failed, see idea-fetch.log')
    home = stage / relative
    if not home.resolve().is_relative_to((stage / 'oss').resolve()) or idea_key(row) != os.environ['IDEA_CACHE_KEY']:
        raise ValueError('Wrong IDEA OSS installation or cache key')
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
    idea = acquire('idea', lambda row: idea_input(work, output, row))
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
    if sys.argv[1:] == ['--prepare-idea']:
        prepare_idea()
        sys.exit(0)
    if sys.argv[1:] == ['--fetch-idea']:
        stage_idea(Path('build/go-platform'))
        sys.exit(0)
    with tempfile.TemporaryDirectory(dir=os.environ['RUNNER_TEMP']) as temp:
        sys.exit(0 if probe(Path(temp).resolve(), Path('build/go-platform')) else 1)
