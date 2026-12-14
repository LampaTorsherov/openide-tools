#!/usr/bin/env bash
# CI fixture only. Do not query unrelated repositories from the hosted image.
set -euo pipefail
source_list=${1:-/etc/apt/sources.list.d/ubuntu.sources}
if [[ ! -s "$source_list" ]]; then
    echo "Required Ubuntu APT source list is missing or empty: $source_list" >&2
    exit 1
fi
apt_options=(-o Acquire::Retries=3 -o "Dir::Etc::sourcelist=$source_list" -o Dir::Etc::sourceparts=-)
sudo apt-get "${apt_options[@]}" -o APT::Update::Error-Mode=any update -qq
sudo apt-get "${apt_options[@]}" install -y --no-install-recommends xvfb xauth openbox imagemagick fonts-dejavu-core
