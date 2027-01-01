# GBADuo for Linux (aarch64)

A Linux port of [GBADuo](https://github.com/khumam/gba-duo) (currently **v1.0.8**; new Android releases are built automatically, see *Updates*), a Game Boy Advance emulator built on mGBA with "companion"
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
| L2 / R2 | Change filter (all, favourites, with pack, …) | Hold L2 to rewind, hold R2 to fast-forward (Settings → Controls → Hotkeys) |
| R3 / Select | Mark favourite | GBA Select |
| Start | Settings | GBA Start |
| **Select + Start** together (or Guide, Esc, F1) | — | In-game menu; press again to close it |

- **In-game menu:** resume, bottom screen on/off, companion focus (work the bottom screen with the controller), save and load state, fast-forward and rewind speed, the game's RetroAchievements,
  shader, tilt-shift, integer scaling, aspect ratio, colour correction, wide view and ambient light (when the game's pack has them),
  Settings (over the paused game), and quit game. The game is paused while the menu is open.
- **Select + Start:** pressed together, neither press reaches the game. Pressed alone, Select and Start reach the game about
  0.1 s later than other buttons, which is how the app tells a single press from the pair.
- **Rewind** goes back up to about 15 seconds while its key is held (off in hardcore mode). With no key bound to it, no history is kept.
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

### Games without a pack: GBA DS

For a game without a companion pack, the bottom screen comes from [GBA DS](https://github.com/kyannon/gba-ds) by kyannon when GBA DS
knows the game (its [list](https://github.com/kyannon/gba-ds/blob/main/wiki/Compatible-games.md) has about 200). It is the game's own map
or status page, kept up to date, or the score and lives moved off the game's picture. An installed pack for the game always comes first.

- **How it works:** GBA DS's engine runs the game in place of GBADuo's own, because it needs hidden copies of the game to open the map
  in. Battery saves, save states, rewind, fast-forward, cheats, shaders and softcore achievements stay GBADuo's, and states made with one
  engine load in the other.
- **Turning it off:** Settings → Companion → GBA DS second screens, or **X** on a game for that game alone. Hiding the bottom screen
  in the in-game menu puts a moved HUD back in the game's picture.
- **Games over both screens:** pinball tables, DK: King of Swing, Mario Power Tennis, Doom and others get a view that goes on from the
  top screen to the bottom one. GBA DS runs one or two more copies of the game for it, so if such a game is slow, turn **Game over both
  screens** off in the in-game menu. **Same size on both screens** shrinks the top half so that the two join at one scale.
- **Pages:** where a game has several, a tap on the bottom screen, a press on the right stick or the in-game menu turns to the next one.
  Settings → Companion → Pages turn by themselves switches the automatic turning.
- **Tilting games:** WarioWare: Twisted! is played by turning the dial on the bottom screen, Yoshi Topsy-Turvy with L and R, the left
  stick or a drag, and Kirby Tilt 'n' Tumble with the left stick or a drag (R or a tap flicks). The device's own motion sensor is used
  too if SDL finds one.
- **Other controls:** for the games GBA DS has them for, **Buttons** in the in-game menu changes to the console version's layout
  (four buttons or SNES) or to two sticks in shooters. The menu also has **Sunlight** (Boktai) and **Faster CPU** for games that ask for
  them, and Settings has cartridge rumble and the Game Boy Player's.
- **Not covered:** GBA DS's own picture options (bezels, palettes, shaders, custom logos) and its screen swap. Hardcore mode always uses
  GBADuo's own engine, as RetroAchievements has not approved GBA DS for it.

## Settings

- **Games:** ROM folders; scraping (artwork folder, SteamGridDB key, scrape all).
- **Saves:** save folder (existing saves move with it); auto save and load state.
- **Controls:** button mapping, hotkeys, swap A/B.
- **Picture:** shader (built-in ones, plus the libretro slang shader library downloaded on demand), colour correction, aspect ratio,
  tilt-shift, integer scaling.
- **Companion:** companion mode, GBA DS second screens, whether packs may write to game memory, bottom-screen status.
- **RetroAchievements:** sign in, hardcore mode. Hardcore mode also turns off packs that write to the game.
- **Language:** System, English or Español, for upstream's screens and for companion pack texts. A few labels that exist only in the
  Linux port are still in English.
- **Updates:** check now, and whether to check when GBADuo starts.

Per game, through **X** in the library: companion pack, GBA DS second screen, shader and colour, cover, achievements (as last played), cheats (from the libretro
cheat database), IPS/UPS/BPS patches, and save import (`.sav`, `.srm`, `.sa1`, `.dsv`).

## Updates

- **In the app:** when the library opens, GBADuo asks this repository's releases for a newer version and offers it (Update now, Later,
  Skip this version). It never updates without asking. The update downloads next to the AppImage, its SHA-256 is checked, the running
  version is kept as `GBADuo-aarch64.AppImage.old`, and GBADuo restarts into the new one. It only works when GBADuo runs from its
  AppImage file, in a folder you can write to, and when this repository's releases can be read without signing in (a public repository).
- **Following the Android app:** every 6 hours the `release` workflow looks for a newer GBADuo release (a new `vX.Y.Z` tag on
  khumam/gba-duo). If there is one, it builds the port with it and smoke-tests it. If that passes, it pins the version in
  `ci/upstream.txt` and publishes a release, which the app then offers. If the new version doesn't build (usually because upstream
  added Android-only code that the port has to replace), nothing is published, the last release stays, and the workflow opens an
  issue in this repository with the build log, and tries again once a day. A download problem before the build opens no issue.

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
- **GBA DS:** its libretro core, built from the commit in `ci/gbads.txt` with a few functions added (`native/gbads/core_extra.inc` and `core_play.inc`), is a
  library of its own, `libgbads.so`. `native/gbads/bridge.c` is its frontend and stands in front of the engine's JNI functions.
- **App code:** upstream's Kotlin (library, packs, companion runtime, cheats, achievements, scraping, saves) is compiled unchanged for the
  desktop JVM. Small stand-ins replace the Android APIs it uses.
- **Screens:** the Android screens are rewritten for a gamepad (`app/src/main/kotlin/com/khumam/gbaduo/linux`), using SDL3 and OpenGL ES
  through LWJGL. Compose UI is drawn offscreen, and upstream's companion pages use the same Compose renderer.

**Build** (arm64 or x86_64 Linux; needs a JDK 17+, cmake, ninja, a C/C++ compiler, GLES/EGL headers, squashfs-tools, patchelf):

```
scripts/build.sh 1.0.7.0 out                                   # out/GBADuo-<arch>.AppImage
xvfb-run -a scripts/smoke.sh out/GBADuo-*.AppImage /tmp/smoke  # optional check
```

The `release` workflow builds and smoke-tests it on GitHub's arm64 runner for every push, and publishes a release from `main`.

## Known limits

- GBA DS second screens, games over both screens and the extra controls have been tested with test ROMs on a PC, not yet with
  commercial games or on a Thor.
- If the bottom screen stays black, look at Settings → Companion → Bottom screen and the helper log.
- Android's system file picker and share sheet have no equivalent here; the built-in file browser takes their place.
- mGBA 0.10.5 fails two edge cases in jsmolka's arm and thumb test ROMs (tests 235 and 230). These come from upstream mGBA, not
  from the port, and games are not affected.

GBADuo is by khumam and GBA DS by kyannon, both licensed under the GPL-3.0, as is this port; mGBA is MPL-2.0.
