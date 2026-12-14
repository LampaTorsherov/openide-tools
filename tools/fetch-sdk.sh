#!/usr/bin/env bash
set -euo pipefail
build=263.7307.200.5
archive="openIDE-$build.tar.gz"
url="https://download.openide.ru/$build/$archive"
work=$(mktemp -d "${RUNNER_TEMP:-/tmp}/openide-sdk.XXXXXX")
# Bound time to connect separately from a slow-but-progressing SDK download.
# Keep the job's outer wall-clock limit, since --retry-max-time is checked
# only between attempts. curl truncates its own output file before retrying.
fetch() {
    local file=$1 remote=$2 budget=$3
    curl --silent --show-error --fail --location --proto '=https' --proto-redir '=https' \
        --connect-timeout 20 --max-time "$budget" --retry 3 --retry-connrefused \
        --retry-max-time "$budget" --speed-limit 1024 --speed-time 45 \
        --write-out 'HTTP %{response_code}, %{size_download} bytes in %{time_total}s\n' \
        --output "$work/$file" "$remote"
}
verify() {
python3 - "$1/$archive.sha256" "$1/$archive" <<'PYTHON'
import hashlib, os, pathlib, re, sys
sidecar, archive = map(pathlib.Path, sys.argv[1:])
digests = re.findall(r'(?i)\b[0-9a-f]{64}\b', sidecar.read_text())
if len(digests) != 1:
    raise SystemExit('Invalid vendor SHA-256 sidecar')
with archive.open('rb') as stream:
    actual = hashlib.file_digest(stream, 'sha256').hexdigest()
if actual != digests[0].lower():
    raise SystemExit('OpenIDE archive SHA-256 mismatch')
expected = os.environ.get('OPENIDE_EXPECTED_SHA256')
if expected and actual != expected.lower():
    raise SystemExit('OpenIDE archive does not match the pinned CI SHA-256')
print('OpenIDE SDK SHA-256:', actual)
PYTHON
}
# Only archive bytes are shared, never an extracted IDE or its mutable state.
cache=${OPENIDE_DOWNLOAD_CACHE:-}
source=$work
if [[ -n "$cache" && -f "$cache/$archive" && -f "$cache/$archive.sha256" ]] && verify "$cache"; then
    echo 'OpenIDE SDK archive cache hit (SHA-256 verified)'
    source=$cache
else
    echo 'OpenIDE SDK archive cache miss or invalid; downloading from vendor'
    fetch "$archive.sha256" "$url.sha256" 60
    fetch "$archive" "$url" 600
    verify "$work"
fi
mkdir "$work/sdk"
tar -xzf "$source/$archive" -C "$work/sdk"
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
if [[ -n "$cache" && "$source" == "$work" ]]; then
    # Publish only after checksum, extraction and exact product validation.
    mkdir -p "$cache"
    mv -f "$work/$archive" "$cache/$archive"
    mv -f "$work/$archive.sha256" "$cache/$archive.sha256"
fi
echo "OPENIDE_HOME=$sdk" >> "${GITHUB_ENV:?Run this script in GitHub Actions}"
