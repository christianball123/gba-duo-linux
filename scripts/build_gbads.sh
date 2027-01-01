#!/usr/bin/env bash
# Builds GBA DS (ci/gbads.txt) as the shared library GBADuo loads for games without a companion pack, into <out>/libgbads.so.
#   scripts/build_gbads.sh <out dir>
# Its own libretro core build, with native/gbads/core_extra.inc added to src/libretro.c.
set -euo pipefail
OUT=${1:?out dir}
HERE=$(cd "$(dirname "$0")/.." && pwd)
SRC=${GBADS_DIR:-$HERE/work/gba-ds}
mkdir -p "$OUT"; OUT=$(cd "$OUT" && pwd)
repo=$(sed -n 's/^repo=//p' "$HERE/ci/gbads.txt"); commit=$(sed -n 's/^commit=//p' "$HERE/ci/gbads.txt")
if [ "$(git -C "$SRC" rev-parse HEAD 2>/dev/null)" != "$commit" ]; then
    rm -rf "$SRC"; mkdir -p "$SRC"
    git -C "$SRC" init -q
    git -C "$SRC" fetch -q --depth 1 "$repo" "$commit"
    git -C "$SRC" checkout -q FETCH_HEAD
fi
stamp=$(cat "$HERE/ci/gbads.txt" "$HERE/native/gbads/core_extra.inc" | sha256sum | cut -c1-64)
if [ -f "$OUT/libgbads.so" ] && [ "$(cat "$OUT/libgbads.stamp" 2>/dev/null)" = "$stamp" ]; then echo "libgbads.so is up to date"; exit 0; fi
# mGBA's headers go first: GBA DS's own GBA_H (a picture height) is also the include guard of mGBA's gba.h
extra=$HERE/native/gbads/core_extra.inc
{ grep '^#include' "$extra"; git -C "$SRC" show HEAD:src/libretro.c; grep -v '^#include' "$extra"; } > "$SRC/src/libretro.c"
make -C "$SRC" -f Makefile.libretro -j"$(nproc)"
git -C "$SRC" checkout -q -- src/libretro.c
cp "$SRC/gba_ds_libretro.so" "$OUT/libgbads.so"
strip --strip-unneeded "$OUT/libgbads.so"
echo "$stamp" > "$OUT/libgbads.stamp"
ls -la "$OUT/libgbads.so"
