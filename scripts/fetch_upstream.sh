#!/bin/sh
# Fetches the pinned GBADuo release (ci/upstream.txt) with its mGBA submodule into $1 (default: work/upstream).
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
dest=${1:-$here/work/upstream}
repo=$(sed -n 's/^repo=//p' "$here/ci/upstream.txt")
commit=$(sed -n 's/^commit=//p' "$here/ci/upstream.txt")
if [ -d "$dest/.git" ] && [ "$(git -C "$dest" rev-parse HEAD)" = "$commit" ] && [ -f "$dest/engine/mgba/CMakeLists.txt" ]; then
    echo "upstream already at $commit"; exit 0
fi
rm -rf "$dest"; mkdir -p "$dest"
git -C "$dest" init -q
git -C "$dest" fetch -q --depth 1 "$repo" "$commit"
git -C "$dest" checkout -q FETCH_HEAD
git -C "$dest" submodule update --init --depth 1 engine/mgba
echo "upstream at $commit"
