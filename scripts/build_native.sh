#!/bin/sh
# Builds libgbaduo.so (upstream's JNI library: mGBA, Lua, rcheevos, the slang shader chain) for this machine into $1.
set -eu
HERE=$(cd "$(dirname "$0")/.." && pwd)
OUT=${1:-$HERE/build/native}
cmake -S "$HERE/native" -B "$OUT" -G Ninja -DCMAKE_BUILD_TYPE=Release -DUPSTREAM_DIR="${UPSTREAM_DIR:-$HERE/work/upstream}" >/dev/null
cmake --build "$OUT" -j"$(nproc)"
ls -la "$OUT/libgbaduo.so"
