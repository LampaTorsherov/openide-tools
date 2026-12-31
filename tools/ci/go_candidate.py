"""Select one published Go Tools artifact and identify the exact inner plugin ZIP."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

from check_go_platform import digest


def validate(data, revision, run_id=None):
    if not isinstance(data, dict) or not re.fullmatch('[a-f0-9]{40}', revision) or data.get('commit') != revision:
        raise ValueError('Wrong Build commit')
    if (not isinstance(data.get('runId'), str) or not re.fullmatch('[1-9][0-9]*', data['runId'])
            or run_id is not None and data['runId'] != str(run_id)):
        raise ValueError('Wrong Build runId')
    if type(data.get('artifactId')) is not int or data['artifactId'] <= 0:
        raise ValueError('Wrong Build artifactId')
    if not isinstance(data.get('pluginSha256'), str) or not re.fullmatch('[a-f0-9]{64}', data['pluginSha256']):
        raise ValueError('Invalid inner ZIP pluginSha256')
    return {key: data[key] for key in ('commit', 'runId', 'artifactId', 'pluginSha256')}


def requested():
    raw = os.environ['BUILD_ARTIFACT_ID']
    if not re.fullmatch('[1-9][0-9]*', raw):
        raise ValueError('Expected a numeric Build artifact ID')
    sha = os.environ['GITHUB_SHA']
    return validate(dict(commit=sha, runId=os.environ['BUILD_RUN_ID'], artifactId=int(raw),
                         pluginSha256=os.environ['PLUGIN_SHA256']), sha)


def compare(observed, expected):
    actual = validate(observed, expected['commit'])
    for key, value in actual.items():
        if value != expected[key]:
            raise ValueError(f"Build {key} mismatch: {value} != {expected[key]}")


def write(path, data):
    with path.open('x', encoding='utf-8') as stream:
        print(json.dumps(data, indent=2), file=stream)


def installation(plugin, directory):
    # Extract from the same snapshot that was hashed. Keep the observation even on mismatch.
    expected = requested()
    data = plugin.read_bytes()
    observed = dict(expected, pluginSha256=hashlib.sha256(data).hexdigest())
    write(directory / 'go-candidate.json', observed)
    compare(observed, expected)
    return io.BytesIO(data)


def publish(folder):
    plugin, = folder.glob('*.zip')
    sha = os.environ['GITHUB_SHA']
    candidate = validate(dict(commit=sha, runId=os.environ['GITHUB_RUN_ID'],
                              artifactId=int(os.environ['BUILD_ARTIFACT_ID']), pluginSha256=digest(plugin)), sha)
    write(Path('go-candidate.json'), candidate)
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as stream:
        print('### Go Tools acceptance inputs', file=stream)
        for name, key in [('build_run_id', 'runId'), ('artifact_id', 'artifactId'), ('plugin_sha256', 'pluginSha256')]:
            print(f"- `{name}` = `{candidate[key]}`", file=stream)


def github(path, output=None):
    # GitHub handles authenticated artifact redirects. Do not pass credentials to Java.
    command = ['gh', 'api', path]
    if output is None:
        return json.loads(subprocess.check_output(command, timeout=60))
    if '/releases/assets/' in path:
        command.extend(['-H', 'Accept: application/octet-stream'])
    with output.open('xb') as stream:
        subprocess.run(command, stdout=stream, check=True, timeout=900)


def download_asset(endpoint, item, path, row):
    expected = item.get('digest') or ''
    if not re.fullmatch('sha256:[0-9a-f]{64}', expected):
        raise ValueError('Missing GitHub SHA-256')
    row.update(source='https://api.github.com/' + endpoint, expectedSha256=expected[7:])
    github(endpoint, path)
    row['sha256'] = digest(path)
    if row['sha256'] != row['expectedSha256']:
        raise ValueError('Downloaded archive differs from GitHub digest')


def build_zip(work, row, selection=None):
    repo, sha, run_id = os.environ['GITHUB_REPOSITORY'], os.environ['GITHUB_SHA'], os.environ['BUILD_RUN_ID']
    if not re.fullmatch('[1-9][0-9]*', run_id):
        raise ValueError('Expected a numeric Build run ID')
    expected = requested() if selection is None else validate(selection, sha, run_id)
    row.update(repository=repo, runId=run_id, commit=sha)
    base = f'repos/{repo}/actions'
    url = f'{base}/runs/{run_id}'
    build = github(url)
    if (build['id'] != int(run_id) or build['path'] != '.github/workflows/build.yml'
            or build['head_sha'] != sha or build['head_repository']['full_name'] != repo
            or build['event'] not in ('push', 'workflow_dispatch')):
        raise ValueError('Expected same-repository Build for the dispatched SHA')
    if build['status'] != 'completed' or build['conclusion'] != 'success':
        raise ValueError(f"Build workflow {run_id} is {build['status']}/{build['conclusion']}. "
                         "The build job and both Host jobs must pass before ZIP verification.")
    matches = github(url + '/artifacts?name=go-tools')
    if matches['total_count'] != 1 or len(matches['artifacts']) != 1:
        raise ValueError('Expected exactly one go-tools artifact')
    artifact = matches['artifacts'][0]
    if artifact['expired'] is not False or artifact['name'] != 'go-tools':
        raise ValueError('Expired or wrong Build artifact')
    row['artifactId'] = int(artifact['id'])
    if row['artifactId'] != expected['artifactId']:
        raise ValueError('Wrong Build artifactId')
    archive = work / 'artifact.zip'
    download_asset(f"{base}/artifacts/{row['artifactId']}/zip", artifact, archive, row)
    plugin = work / 'go-tools.zip'
    with zipfile.ZipFile(archive) as outer:
        files = [item for item in outer.infolist() if not item.is_dir()]
        if len(files) != 1 or not re.fullmatch(r'[\w.+-]+\.zip', files[0].filename):
            raise ValueError('Expected one inner plugin ZIP at the artifact root')
        row['pluginFile'] = files[0].filename
        with outer.open(files[0]) as source, plugin.open('xb') as dest:
            shutil.copyfileobj(source, dest)
    row['pluginSha256'] = digest(plugin)
    compare(row, expected)
    return plugin


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['publish', 'fetch', 'collect'])
    parser.add_argument('folder', type=Path)
    args = parser.parse_args()
    folder = args.folder
    if args.mode == 'publish':
        publish(folder)
        return
    row = {}
    selection = None
    if args.mode == 'collect':
        manifest = folder.parent / 'plugin-build-reports/go-candidate.json'
        selection = validate(json.loads(manifest.read_text(encoding='utf-8')), os.environ['GITHUB_SHA'],
                             os.environ['BUILD_RUN_ID'])
    folder.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=folder) as temp:
        plugin = build_zip(Path(temp), row, selection)
        plugin.rename(folder / plugin.name)
    write(folder / 'go-source.json', row)
    print(row['artifactId'], row['pluginSha256'])


if __name__ == '__main__':
    main()
