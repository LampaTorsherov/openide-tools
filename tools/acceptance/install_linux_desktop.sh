#!/usr/bin/env bash
# CI fixture only. Do not query unrelated repositories from the hosted image.
set -euo pipefail
mode=all
case "${1:-}" in
    --download-only|--install-only) mode=$1; shift ;;
esac
source_list=${1:-/etc/apt/sources.list.d/ubuntu.sources}
if [[ ! -s "$source_list" ]]; then
    echo "Required Ubuntu APT source list is missing or empty: $source_list" >&2
    exit 1
fi
apt_options=(-o Acquire::Retries=3 -o "Dir::Etc::sourcelist=$source_list" -o Dir::Etc::sourceparts=-)
# Cache only package archives. Always refresh signed package metadata and
# let APT select and verify the current versions and dependencies.
if [[ -n "${APT_ARCHIVE_CACHE:-}" ]]; then
    mkdir -p "$APT_ARCHIVE_CACHE"
    apt_options+=(-o "Dir::Cache::archives=$APT_ARCHIVE_CACHE" -o APT::Keep-Downloaded-Packages=true)
fi
packages=(xvfb xauth openbox imagemagick fonts-dejavu-core)
if [[ "$mode" != --install-only ]]; then
    sudo apt-get "${apt_options[@]}" -o APT::Update::Error-Mode=any update -qq
fi
case "$mode" in
    --download-only)
        sudo apt-get "${apt_options[@]}" install --download-only -y --no-install-recommends "${packages[@]}"
        ;;
    --install-only)
        sudo apt-get "${apt_options[@]}" install --no-download -y --no-install-recommends "${packages[@]}"
        ;;
    all)
        sudo apt-get "${apt_options[@]}" install -y --no-install-recommends "${packages[@]}"
        ;;
esac
