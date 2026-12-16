# GBADuo for Linux (aarch64)

A Linux port of [GBADuo](https://github.com/khumam/gba-duo) **v1.0.6**, a Game Boy Advance emulator built on mGBA with "companion"
pages on a second screen (maps, checklists, live party and item views read from the running game). It is made for the **AYN Thor on
ArmadaOS** and packaged as one AppImage: the game plays on the top screen, and its companion pack shows on the bottom screen with touch.

Bring your own ROMs. No ROMs or BIOS files are included or downloaded.

## Install on ArmadaOS

1. Download `GBADuo-aarch64.AppImage` from this repository's releases. Copy it to the Thor, for example to
   `/var/home/armada/AppImages/`. Make it executable with `chmod +x`, or in Dolphin with Properties → Permissions.
2. Start it. The library is empty the first time: press **A** to pick your ROM folder. The browser shows your home folder, `~/ROMs`,
   `Downloads` and SD cards and USB sticks under `/run/media`. Press **Y** to jump between them.
3. Covers come from your artwork folder or from SteamGridDB (Settings → Scraping; SteamGridDB needs a free API key).

### Game Mode (Steam)

Add the AppImage to Steam as a non-Steam game from Desktop Mode. That shortcut opens the library.

To make a shortcut that starts one game directly, add the AppImage again and set its launch options to:

```
--launch "/var/home/armada/ROMs/gba/Pokemon - Emerald Version.gba"
```

With `--launch`, leaving the game also closes the app, so Steam goes straight back to its library.

## Controls

| | Library | In a game |
|---|---|---|
| A | Play | GBA A |
| B | Quit the app (press twice) | GBA B |
| X | Game options (pack, shader, covers, cheats, patches, saves) | — |
| Y | Companion pack for the game | — |
| L2 / R2 | Change filter (all, favourites, with pack, …) | Hotkeys (Settings → Controls) |
| R3 / Select | Mark favourite | GBA Select |
| Start | Settings | GBA Start |
| **Guide**, or hold **Select + Start** (0.6 s) | — | Quick menu |

- **Quick menu:** resume, save and load state, fast-forward speed, shader, tilt-shift, integer scaling, aspect ratio, colour correction,
  and quit. The game is paused while the menu is open.
- **Remapping:** Settings → Controls changes the GBA buttons and hotkeys. Swap A/B is for pads whose labels are the other way round.
- **Keyboard:** arrows, X/Z = A/B, S/A = X/Y, Q/W = L/R, Enter = Start, Backspace = Select, Esc or F1 = quick menu.

## Bottom screen

When a game has a companion pack installed, the pack's pages run on the Thor's bottom screen while you play, and you can tap them.
Get packs with **Y** in the library: install from the online catalog, or import a pack `.zip`.

- **Game Mode:** the page opens through ArmadaOS's `armada-run-bottom`, so it shows on the bottom screen above ArmadaLive.
- **Desktop Mode:** it opens full screen on the second display.
- **Turning it off:** Settings → Companion sets the companion mode. Settings → Companion → Bottom screen shows what the link is doing.

The bottom page is drawn by the app into shared memory. A small helper, `gbaduo-bottom`, puts it on the panel and sends touches back.
The helper (`bottom/`) comes from Peanuts Native for Linux and speaks the same protocol. Its log is at `/tmp/gbaduo-bottom-<uid>.log`.

## Settings

- **Games:** ROM folders; scraping (artwork folder, SteamGridDB key, scrape all).
- **Saves:** save folder (existing saves move with it); auto save and load state.
- **Controls:** button mapping, hotkeys, swap A/B.
- **Picture:** shader (built-in ones, plus the libretro slang shader library downloaded on demand), colour correction, aspect ratio,
  tilt-shift, integer scaling.
- **Companion:** companion mode, whether packs may write to game memory, bottom-screen status.
- **RetroAchievements:** sign in, hardcore mode.

Per game, through **X** in the library: companion pack, shader and colour, cover, cheats (from the libretro cheat database), IPS/UPS/BPS
patches, and save import (`.sav`, `.srm`, `.sa1`, `.dsv`).

## Files

- **App data:** `~/.local/share/gbaduo`, or `$GBADUO_HOME` if set. This holds settings, the library, packs, covers, states, and saves
  unless you pick a save folder.
- **Command line:** `GBADuo-aarch64.AppImage [--windowed] [--size WxH] [--launch <rom>]`.
- **Environment variables:**
  - `GBADUO_SWAP_AB=1` swaps A/B.
  - `GBADUO_COMPANION=off` turns the bottom screen off.
  - `GBADUO_BOTTOM_DENSITY=<n>` scales the bottom page.
  - `GBADUO_BOTTOM_DIRECT=1` opens the helper without `armada-run-bottom`.

## How the port works

- **Engine:** the emulator is upstream's own native library (mGBA 0.10.5, Lua, rcheevos, the slang shader chain), built for Linux from
  the pinned release in `ci/upstream.txt`.
- **App code:** upstream's Kotlin (library, packs, companion runtime, cheats, achievements, scraping, saves) is compiled unchanged for the
  desktop JVM. Small stand-ins replace the Android APIs it uses.
- **Screens:** the Android screens are rewritten for a gamepad (`app/src/main/kotlin/com/khumam/gbaduo/linux`), using SDL3 and OpenGL ES
  through LWJGL. Compose UI is drawn offscreen, and upstream's companion pages use the same Compose renderer.

**Build** (arm64 or x86_64 Linux; needs a JDK 17+, cmake, ninja, a C/C++ compiler, GLES/EGL headers, squashfs-tools, patchelf):

```
scripts/build.sh 1.0.6.0 out                                   # out/GBADuo-<arch>.AppImage
xvfb-run -a scripts/smoke.sh out/GBADuo-*.AppImage /tmp/smoke  # optional check
```

The `release` workflow builds and smoke-tests it on GitHub's arm64 runner for every push, and publishes a release from `main`.

## Known limits

- Touch on the bottom screen and the `armada-run-bottom` path have only been tested by reading the code, not on a Thor. If the bottom
  screen stays black, look at Settings → Companion → Bottom screen and the helper log.
- Android's system file picker and share sheet have no equivalent here; the built-in file browser takes their place.
- mGBA 0.10.5 fails two edge cases in jsmolka's arm and thumb test ROMs (tests 235 and 230). These come from upstream mGBA, not
  from the port, and games are not affected.

GBADuo is by khumam and licensed under the GPL-3.0, as is this port; mGBA is MPL-2.0.
