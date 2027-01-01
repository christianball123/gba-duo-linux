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
# GBA DS for a game without a pack: its own Game Boy Color test ROM, whose map (a blue and white chessboard, opened in a hidden copy
# of the game) must be on the bottom screen.
GBADS=$(cd "$(dirname "$0")/.." && pwd)/work/gba-ds
mkdir -p "$W/gbads"; python3 "$GBADS/tools/make_gb_test_rom.py" "$W/gbads" >/dev/null
export GBADUO_SCRIPT="8:shot=$W/shots/gbads-game.png 14:quit" GBADUO_BOTTOM_LOG=$W/bottom2.log
timeout 120 "$APP" --appimage-extract-and-run --windowed --size 640x480 "$W/gbads/gbads-test-map.gbc" > "$W/app2.log" 2>&1 & pid=$!
for _ in $(seq 120); do [ -f "$W/shots/gbads-game.png" ] && break; sleep 0.5; done
python3 - "$W/shots" <<'EOF'
import os, sys
from PIL import ImageGrab
im = ImageGrab.grab(xdisplay=os.environ["DISPLAY"]).convert("RGB")
im.save(f"{sys.argv[1]}/gbads-screen.png")
blue = sum(n for n, c in im.getcolors(1 << 24) if c == (0, 0, 255)) / (im.width * im.height)
print(f"GBA DS: the map covers {blue * 2:.0%} of the display")
open(f"{sys.argv[1]}/gbads-blue.txt", "w").write(str(blue))
EOF
rc=0; wait $pid || rc=$?
cat "$W/app2.log"
[ "$rc" = 0 ] || { echo "FAIL: app exited with $rc in the GBA DS test"; exit 1; }
grep -q "GBA DS runs the game" "$W/app2.log" || { echo "FAIL: GBA DS did not run the game"; exit 1; }
awk '{exit !($1 > 0.03)}' "$W/shots/gbads-blue.txt" || { echo "FAIL: GBA DS's map is not on the bottom screen"; exit 1; }
# A game over both screens: GBA DS's Game Boy test ROM with two rooms, the other one from a copy of the game.
export GBADUO_SCRIPT="10:shot=$W/shots/gbads-both.png 11:quit" GBADUO_BOTTOM_LOG=$W/bottom3.log
rc=0; timeout 120 "$APP" --appimage-extract-and-run --windowed --size 640x480 "$W/gbads/gbads-test-rooms.gb" > "$W/app3.log" 2>&1 || rc=$?
cat "$W/app3.log"
[ "$rc" = 0 ] || { echo "FAIL: app exited with $rc in the two-screen test"; exit 1; }
grep -q "the other screen from the copy" "$W/app3.log" || { echo "FAIL: the game did not come up over both screens"; exit 1; }
echo "smoke test passed"
