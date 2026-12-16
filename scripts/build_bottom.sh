#!/usr/bin/env bash
# Builds gbaduo-bottom: the window on the AYN Thor's bottom screen that shows the companion while a game runs.
# It is this repo's peanuts-bottom (runtime/src/peanuts_bottom.c, same shared-memory protocol, pnl_bottom.h), built
# against the SDL3 that LWJGL ships, so the AppImage carries one libSDL3.so.0 for both the app and the helper.
#
#   scripts/build_bottom.sh <libSDL3.so dir> <out dir>
set -euo pipefail
HERE=$(cd "$(dirname "$0")/.." && pwd)
REPO=$(cd "$HERE/.." && pwd)
LIBDIR=${1:?directory holding libSDL3.so (from the lwjgl-sdl natives jar)}
OUT=${2:?output directory}
WORK=${WORK:-$HERE/work}
SDL_VER=3.2.26
CC=${CC:-cc}

mkdir -p "$WORK" "$OUT"
if [ ! -f "$WORK/sdl3-headers/include/SDL3/SDL.h" ]; then
    tarball="$WORK/SDL3-$SDL_VER.tar.gz"
    [ -f "$tarball" ] || curl -fsSL --retry 4 -o "$tarball" "https://github.com/libsdl-org/SDL/releases/download/release-$SDL_VER/SDL3-$SDL_VER.tar.gz"
    rm -rf "$WORK/sdl3-headers" && mkdir -p "$WORK/sdl3-headers"
    tar xzf "$tarball" -C "$WORK/sdl3-headers" --strip-components=1 "SDL3-$SDL_VER/include"
fi

SDL_LIB=$(ls "$LIBDIR"/libSDL3.so* | head -n1)
"$CC" -O2 -g -Wall -D_GNU_SOURCE \
    -I"$WORK/sdl3-headers/include" -I"$REPO/runtime/src" \
    -o "$OUT/gbaduo-bottom" "$REPO/runtime/src/peanuts_bottom.c" \
    "$SDL_LIB" -ldl -lm \
    -Wl,-z,noexecstack -Wl,--build-id -Wl,-rpath,'$ORIGIN/../lib'
echo "built $OUT/gbaduo-bottom (needs $(readelf -d "$OUT/gbaduo-bottom" | grep -o 'libSDL3[^]]*'))"
