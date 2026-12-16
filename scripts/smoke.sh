#!/usr/bin/env bash
# Smoke-tests a built AppImage under a virtual X server (run inside xvfb-run):
#   scripts/smoke.sh <GBADuo-*.AppImage> <work dir>
# Runs jsmolka's gba-tests memory ROM with the bottom-screen helper in a window on the same display, then checks that
# the game drew, that the quick menu opened over it, that the helper started and that the app quit cleanly.
# Needs: git, python3 with PIL.
set -euo pipefail
APP=$(readlink -f "${1:?AppImage}"); W=${2:?work dir}
rm -rf "$W"; mkdir -p "$W/home" "$W/xdg" "$W/shots"; chmod 700 "$W/xdg"; W=$(cd "$W" && pwd)
git clone -q --depth 1 https://github.com/jsmolka/gba-tests.git "$W/gba-tests"
ROM=$W/gba-tests/memory/memory.gba

export GBADUO_HOME=$W/home XDG_RUNTIME_DIR=$W/xdg HOME=$W/home
export GBADUO_BOTTOM_DIRECT=1 GBADUO_BOTTOM_DISPLAY=0 GBADUO_BOTTOM_WINDOWED=1 GBADUO_BOTTOM_LOG=$W/bottom.log
export GBADUO_SCRIPT="6:shot=$W/shots/game.png 6.5:BACK 8:shot=$W/shots/menu.png 9:quit"
rc=0; timeout 120 "$APP" --appimage-extract-and-run --windowed --size 1280x720 "$ROM" > "$W/app.log" 2>&1 || rc=$?
cat "$W/app.log"
[ "$rc" = 0 ] || { echo "FAIL: app exited with $rc"; exit 1; }

python3 - "$W/shots" <<'EOF'
import sys
from PIL import Image
d = sys.argv[1]
game = Image.open(f"{d}/game.png").convert("RGB")
colours = game.getcolors(1 << 20) or []
if len(colours) < 2: sys.exit("FAIL: the game screen is one flat colour")
menu = Image.open(f"{d}/menu.png").convert("RGB")
w, h = menu.size
if menu.getpixel((w // 2, h // 2)) != (30, 26, 43): sys.exit(f"FAIL: no quick menu at the centre: {menu.getpixel((w // 2, h // 2))}")
print(f"game: {len(colours)} colours; quick menu shown")
EOF
grep -q "bottom screen window started" "$W/app.log" || { echo "FAIL: the bottom-screen helper did not start"; exit 1; }
if ls /dev/shm 2>/dev/null | grep -q '^gbaduo-bottom'; then echo "FAIL: shared memory left behind"; exit 1; fi
echo "smoke test passed"
