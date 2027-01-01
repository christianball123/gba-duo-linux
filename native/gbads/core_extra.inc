
/* ---- GBADuo for Linux: added to src/libretro.c by scripts/build_gbads.sh. What GBADuo needs of the running game and
 * libretro has no call for: which games have a second screen, the game's memory (for achievements, which GBADuo's own
 * library reads), a state at its exact size, and cheats line by line. Names start with retro_ so that src/libretro.T
 * exports them. native/gbads/bridge.c is the only caller. */
#include <mgba/core/cheats.h>
#include <mgba/core/core.h>
#include <mgba/internal/gb/gb.h>
#include <mgba/internal/gba/gba.h>

/* Whether this core puts something other than the logo on the second screen for the game (as second_logo_only_game with the
 * two-screen views off, which needs an open game). head (n bytes): the ROM's start, for the code GBA DS names the game by.
 * crc: the whole file's CRC32. Not while a game is open. */
RETRO_API bool retro_gbaduo_supported(const uint8_t* head, size_t n, uint32_t crc) {
	char c[5] = "";
	if (loaded) return false;
	if (!emu_rom_code(head, n, c) || strlen(c) < 4) {
		const char* known = profile_codeless(crc);
		if (!known) return false;
		snprintf(c, sizeof(c), "%s", known);
	}
	profile_set_rom(c, crc);
	const MapProfile* p = profile_find(c);
	bool ok = p && (!p->logoOnly || p->snap.showMin || p->hud.on[0].addr || p->gyroDial);
	profile_set_rom(NULL, 0);
	return ok;
}

/* The game's work RAM (which 0: EWRAM, or a Game Boy's WRAM; 1: IWRAM, or a Game Boy's HRAM); NULL without a game. *bank:
 * the Game Boy Color's WRAM bank at 0xD000. */
RETRO_API const void* retro_gbaduo_ram(int which, size_t* size, int* bank) {
	*size = 0, *bank = 1;
	if (!loaded) return NULL;
	if (emu_is_gb(&emu)) {
		struct GB* gb = emu.core->board;
		*bank = gb->memory.wramCurrentBank;
		if (which) return *size = sizeof(gb->memory.hram), gb->memory.hram;
		return *size = GB_SIZE_WORKING_RAM, gb->memory.wram;
	}
	struct GBA* gba = emu.core->board;
	if (which) return *size = GBA_SIZE_IWRAM, gba->memory.iwram;
	return *size = GBA_SIZE_EWRAM, gba->memory.wram;
}

/* A player's state (the second screen's block in it) in mGBA's format, without padding; malloc'd, NULL on failure. */
RETRO_API uint8_t* retro_gbaduo_state(size_t* size) {
	void* own = NULL;
	size_t n = 0;
	*size = 0;
	if (!loaded) return NULL;
	core_attach_save();
	const void* block = core_block(&own, &n);
	uint8_t* st = emu_state_save_mem(&emu, block, n, size);
	free(own);
	return st;
}

/* The game's state alone, for rewinding: into buf (len bytes, zeros after it). buf NULL: the bytes it can need. */
RETRO_API size_t retro_gbaduo_rewind(uint8_t* buf, size_t len) {
	size_t n = 0;
	if (!loaded) return 0;
	core_attach_save();
	if (!buf) return emu_state_max_size(&emu, 0);
	uint8_t* st = emu_state_save_mem_no_metadata(&emu, NULL, 0, &n);
	if (!st || n > len) return free(st), 0;
	memcpy(buf, st, n);
	memset(buf + n, 0, len - n);
	free(st);
	return n;
}

/* Between frames: the second screen on or off. Off, the game is set up as on a one-screen device, so nothing is moved off its
 * picture (the core's own option for it leaves a moved HUD off both screens). */
RETRO_API void retro_gbaduo_second(bool on) {
	if (!loaded || cfg.map == on) return;
	char code[5];
	snprintf(code, sizeof(code), "%.4s", sec.subCode[0] ? sec.subCode : emu.gameCode);
	cfg.map = on;
	second_switch(romPath, code, on ? 2 : 1);
	core_idle_picture();
}

/* One cheat, all its lines or none, read as GBADuo reads them. */
RETRO_API bool retro_gbaduo_cheat(const char* const* lines, int n) {
	struct mCheatDevice* device = loaded ? emu.core->cheatDevice(emu.core) : NULL;
	struct mCheatSet* set = device ? device->createSet(device, NULL) : NULL;
	if (!set) return false;
	for (int i = 0; i < n; ++i)
		if (!mCheatAddLine(set, lines[i], 0)) return mCheatSetDeinit(set), false;
	mCheatAddSet(device, set);
	return true;
}
