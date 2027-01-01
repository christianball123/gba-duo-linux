#!/usr/bin/env bash
# Builds GBA DS (ci/gbads.txt) as the shared library GBADuo loads for games without a companion pack, into <out>/libgbads.so.
#   scripts/build_gbads.sh <out dir>
# Its own libretro core build, with native/gbads/core_extra.inc and core_play.inc added to src/libretro.c.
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
N=$HERE/native/gbads
stamp=$(cat "$HERE/ci/gbads.txt" "$N/pad.h" "$N/core_extra.inc" "$N/core_play.inc" "$0" | sha256sum | cut -c1-64)
if [ -f "$OUT/libgbads.so" ] && [ "$(cat "$OUT/libgbads.stamp" 2>/dev/null)" = "$stamp" ]; then echo "libgbads.so is up to date"; exit 0; fi
# mGBA's headers go first: GBA DS's own GBA_H (a picture height) is also the include guard of mGBA's gba.h
core=$(mktemp)
git -C "$SRC" show HEAD:src/libretro.c > "$core"
# The core draws the game's half from the emulator alone and keeps the views over both screens off: three places changed.
change() {   # change <text> <new text>: every one of them, and at least one
    grep -qF -- "$1" "$core" || { echo "build_gbads.sh: src/libretro.c no longer has: $1" >&2; exit 1; }
    OLD=$1 NEW=$2 perl -0pi -e 's/\Q$ENV{OLD}\E/$ENV{NEW}/g' "$core"
}
change 'hud.gameShown ? hud.gameShown : hud.gameTall ? hud.gameTall : emu_fb(&emu)' 'core_game_picture()'
change 'dst + (cfg.swap ? ' 'dst + (core_game_below() ? '
change '.autoRotate = true }' '.autoRotate = gbaduoSet[SET_PAGES], .tallLive = gbaduoSet[SET_STRETCH], .toggle = true, .cpuBoost = gbaduoSet[SET_CPU] }'
{
    cat "$N/pad.h"; grep '^#include' "$N/core_extra.inc"
    echo 'static int gbaduoSet[SET_COUNT] = { [SET_STRETCH] = 1, [SET_PAGES] = 1 };'
    echo 'static const uint32_t* core_game_picture(void);'
    echo 'static bool core_game_below(void);'
    cat "$core"; grep -v '^#include' "$N/core_extra.inc"; cat "$N/core_play.inc"
} > "$SRC/src/libretro.c"
rm -f "$core"
make -C "$SRC" -f Makefile.libretro -j"$(nproc)"
git -C "$SRC" checkout -q -- src/libretro.c
cp "$SRC/gba_ds_libretro.so" "$OUT/libgbads.so"
strip --strip-unneeded "$OUT/libgbads.so"
echo "$stamp" > "$OUT/libgbads.stamp"
ls -la "$OUT/libgbads.so"
