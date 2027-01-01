#!/usr/bin/env bash
# Builds GBADuo for Linux from the pinned upstream release (ci/upstream.txt) into <out>/GBADuo-<arch>.AppImage.
#   scripts/build.sh <version> <out dir>
# Needs: git, cmake, ninja, a C/C++ compiler, a JDK 17+ (jlink), mksquashfs, patchelf, unzip, curl.
set -euo pipefail
VER=${1:?version}; OUT=${2:?out dir}
HERE=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "$OUT"; OUT=$(cd "$OUT" && pwd)
case "$(uname -m)" in aarch64|arm64) ARCH=aarch64; TARGET=linux-arm64; JARDIR=linux/arm64 ;; x86_64) ARCH=x86_64; TARGET=linux-x64; JARDIR=linux/x64 ;; *) echo "unsupported $(uname -m)"; exit 1 ;; esac

say() { printf '\n== %s\n' "$*"; }
say "upstream GBADuo"; "$HERE/scripts/fetch_upstream.sh"
say "libgbaduo"; "$HERE/scripts/build_native.sh" "$HERE/build/native"
say "libgbads (GBA DS's second screens)"; "$HERE/scripts/build_gbads.sh" "$HERE/build/native"
say "app ($TARGET)"; (cd "$HERE" && ./gradlew --no-daemon -q -Ptarget="$TARGET" :app:installDist)
say "gbaduo-bottom"
SDLDIR=$HERE/build/sdl3; rm -rf "$SDLDIR"; mkdir -p "$SDLDIR"
(cd "$SDLDIR" && unzip -q -j -o "$HERE"/app/build/install/app/lib/lwjgl-sdl-*-natives-*.jar "$JARDIR/org/lwjgl/sdl/libSDL3.so")
"$HERE/scripts/build_bottom.sh" "$SDLDIR" "$HERE/build/bottom"
say "AppImage"; ARCH=$ARCH "$HERE/scripts/build_appimage.sh" "$VER" "$OUT/GBADuo-$ARCH.AppImage"
(cd "$OUT" && sha256sum "GBADuo-$ARCH.AppImage" > "GBADuo-$ARCH.AppImage.sha256")
