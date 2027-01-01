#!/usr/bin/env bash
# Assembles GBADuo for Linux into an AppImage from parts built beforehand (scripts/build.sh runs it all):
#   build/native/libgbaduo.so   (scripts/build_native.sh)    app/build/install/app/lib/*.jar   (gradlew :app:installDist -Ptarget=...)
#   build/native/libgbads.so    (scripts/build_gbads.sh)
#   build/bottom/gbaduo-bottom  (scripts/build_bottom.sh)    a JDK with jlink (17 or newer) on PATH
# Usage: build_appimage.sh <version> <out.AppImage>      ARCH=aarch64 (default: this machine's)
set -euo pipefail
VER=${1:?version}; OUT=${2:?output}
HERE=$(cd "$(dirname "$0")/.." && pwd)
ARCH=${ARCH:-$(uname -m)}
B=$HERE/build
A=$B/AppDir
LIBS=$HERE/app/build/install/app/lib
rm -rf "$A"; mkdir -p "$A/usr/bin" "$A/usr/lib" "$A/usr/share/gbaduo/lib" "$A/usr/share/applications" "$A/usr/share/icons/hicolor/192x192/apps"

# the app's classes and libraries, without the native jars (their libraries go to usr/lib, found through org.lwjgl.librarypath)
for j in "$LIBS"/*.jar; do
    case "$(basename "$j")" in
        lwjgl-*-natives-*.jar) (cd "$A/usr/lib" && unzip -q -j -o "$j" '*.so') ;;
        *) cp "$j" "$A/usr/share/gbaduo/lib/" ;;
    esac
done
ls "$A/usr/lib"/libSDL3.so "$A/usr/lib"/liblwjgl.so "$A/usr/lib"/liblwjgl_opengles.so >/dev/null
# One SDL3 for the app and the bottom-screen helper (which asks for its soname)
mv "$A/usr/lib/libSDL3.so" "$A/usr/lib/libSDL3.so.0"; ln -s libSDL3.so.0 "$A/usr/lib/libSDL3.so"
cp "$B/native/libgbaduo.so" "$B/native/libgbads.so" "$A/usr/lib/"
cp "$B/bottom/gbaduo-bottom" "$A/usr/bin/"
strip --strip-unneeded "$A/usr/lib/libgbaduo.so" "$A/usr/bin/gbaduo-bottom"
patchelf --set-rpath '$ORIGIN/../lib' "$A/usr/bin/gbaduo-bottom"

# a small Java runtime: what the jars use (jdeps), plus TLS ciphers and zip file systems
jlink --add-modules java.base,java.desktop,java.instrument,java.logging,jdk.unsupported,jdk.crypto.ec,jdk.zipfs,java.net.http \
    --strip-debug --no-man-pages --no-header-files --compress=zip-6 --output "$A/usr/lib/jre" 2>/dev/null \
  || jlink --add-modules java.base,java.desktop,java.instrument,java.logging,jdk.unsupported,jdk.crypto.ec,jdk.zipfs,java.net.http \
    --strip-debug --no-man-pages --no-header-files --compress=2 --output "$A/usr/lib/jre"

echo "$VER" > "$A/usr/share/gbaduo/VERSION"
cp "$HERE/work/upstream/LICENSE" "$A/usr/share/gbaduo/LICENSE" 2>/dev/null || true
cp "$HERE/work/gba-ds/LICENSE" "$A/usr/share/gbaduo/LICENSE.gba-ds"
cp "$HERE/README.md" "$A/usr/share/gbaduo/"
cp "$HERE/work/upstream/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" "$A/usr/share/icons/hicolor/192x192/apps/gbaduo.png"
cp "$HERE/work/upstream/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" "$A/gbaduo.png"; ln -sf gbaduo.png "$A/.DirIcon"
cp "$HERE/appimage/gbaduo.desktop" "$A/gbaduo.desktop"; cp "$HERE/appimage/gbaduo.desktop" "$A/usr/share/applications/"
cp "$HERE/appimage/AppRun" "$A/AppRun"; chmod 755 "$A/AppRun"
ln -s ../../AppRun "$A/usr/bin/gbaduo"

# the AppImage: the type 2 runtime followed by the AppDir as a zstd squashfs
RUNTIME=${RUNTIME:-$HERE/work/runtime-$ARCH}
[ -f "$RUNTIME" ] || curl -fsSL --retry 4 -o "$RUNTIME" "https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-$ARCH"
SQ=$B/AppDir.squashfs; rm -f "$SQ"
mksquashfs "$A" "$SQ" -root-owned -noappend -comp zstd -Xcompression-level 15 -b 1M -quiet
cat "$RUNTIME" "$SQ" > "$OUT"; chmod 755 "$OUT"; rm -f "$SQ"
ls -la "$OUT"; sha256sum "$OUT"
