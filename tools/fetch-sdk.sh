#!/usr/bin/env bash
set -euo pipefail
build=263.7307.200.5
archive="openIDE-$build.tar.gz"
url="https://download.openide.ru/$build/$archive"
work=$(mktemp -d "${RUNNER_TEMP:-/tmp}/openide-sdk.XXXXXX")
curl --fail --location --retry 3 --output "$work/$archive.sha256" "$url.sha256"
curl --fail --location --retry 3 --output "$work/$archive" "$url"
python3 - "$work/$archive.sha256" "$work/$archive" <<'PYTHON'
import hashlib, pathlib, re, sys
sidecar, archive = map(pathlib.Path, sys.argv[1:])
match = re.search(r'(?i)\b[0-9a-f]{64}\b', sidecar.read_text())
if not match:
    raise SystemExit('Invalid vendor SHA-256 sidecar')
with archive.open('rb') as stream:
    actual = hashlib.file_digest(stream, 'sha256').hexdigest()
if actual != match.group().lower():
    raise SystemExit('OpenIDE archive SHA-256 mismatch')
print('OpenIDE SDK SHA-256:', actual)
PYTHON
mkdir "$work/sdk"
tar -xzf "$work/$archive" -C "$work/sdk"
sdk=$(python3 - "$work/sdk" "$build" <<'PYTHON'
import json, pathlib, sys
root = pathlib.Path(sys.argv[1]); build = sys.argv[2]
for p in root.glob('*/product-info.json'):
    info = json.loads(p.read_text())
    if info.get('buildNumber') == build and info.get('productCode') == 'IC':
        print(p.parent); break
else:
    p = root / 'product-info.json'
    if p.is_file():
        info = json.loads(p.read_text())
        if info.get('buildNumber') == build and info.get('productCode') == 'IC':
            print(root); sys.exit(0)
    raise SystemExit('Exact OpenIDE SDK not found')
PYTHON
)
echo "OPENIDE_HOME=$sdk" >> "${GITHUB_ENV:?Run this script in GitHub Actions}"
