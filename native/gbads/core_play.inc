/* ---- GBADuo for Linux: the parts of playing that GBA DS keeps in its app (src/game.c) and its libretro core lacks: the
 * games over both screens, turning the second screen's pages, the other button layouts, and the games played by turning or
 * tilting the device. Added to src/libretro.c after core_extra.inc; the forward declarations are in scripts/build_gbads.sh. */
#include "toggle.h"
#include "twins.h"
#include <math.h>

/* ---- The two-screen views */

/* The game's own half of the frame: a view's while one is up (the module sends only the other half itself). A rewound frame is
 * the game's alone, which the view doesn't follow. */
static const uint32_t* core_game_picture(void) {
	if (!core_full_frame()) return emu_fb(&emu);
	if (hud.gameShown) return hud.gameShown;
	if (tallLive) return cfg.swap ? tallBot : tallTop;
	return hud.gameTall ? hud.gameTall : emu_fb(&emu);
}

/* whether the game is on the lower screen: Pac-Mania's maze goes above it (profile gameBelow) */
static bool core_game_below(void) {
	const MapProfile* p = cfg.map && sec.mc ? mapcap_profile(sec.mc) : NULL;
	return cfg.swap != (p && p->gameBelow);
}

static bool play_has_view(const MapProfile* p) {
	return p && (p->tall.on[0].addr || p->climb.on[0].addr || p->above.on[0].addr || p->gbTwin.on[0].addr);
}

/* ---- The other button layouts (game.c: ctl_*, build_keys; fps_controls.inc) */
enum { CTL_GBA = LAYOUT_GBA, CTL_FOUR = LAYOUT_OTHER, CTL_AUTO = LAYOUT_AUTO };
enum { SNES_NOT, SNES_PLAY, SNES_MENUS };
enum { B_A, B_B, B_X, B_Y, B_L, B_R, B_L2, B_R2, B_UP, B_DOWN, B_LEFT, B_RIGHT, B_START, B_SELECT, B_COUNT };
enum { FB_RIGHT, FB_BOTTOM, FB_TOP, FB_LEFT, FB_L, FB_R, FB_UP, FB_DOWN, FB_DLEFT, FB_DRIGHT, FB_START, FB_SELECT, FB_COUNT };
static const MapProfile *playProf, *ctlProf; /* the running game's profile; the same if it has a layout of its own */
static char playCode[5];
static int ctlMode, snesHere;
static bool ctlPlaying;
static int ctlStreak;
static GbaduoPad pad;
static bool padNow[B_COUNT];

static uint32_t fb_key(int i) {
	static const uint32_t own[FB_COUNT] = { K_A, K_B, 0, 0, K_L, K_R, K_UP, K_DOWN, K_LEFT, K_RIGHT, K_START, K_SELECT };
	return own[i];
}
static uint32_t fb_keys_in(const bool* now, bool faces) {
	if (faces) return (now[B_A] ? K_A : 0) | (now[B_B] ? K_B : 0);
	return (now[B_L] ? K_L : 0) | (now[B_R] ? K_R : 0) | (now[B_UP] ? K_UP : 0) | (now[B_DOWN] ? K_DOWN : 0) | (now[B_LEFT] ? K_LEFT : 0) | (now[B_RIGHT] ? K_RIGHT : 0);
}
static bool ui_two_sticks(void) { return true; }
static void ui_left_stick(float* x, float* y) { *x = pad.lx, *y = pad.ly; }
static void ui_right_stick(float* x, float* y) { *x = pad.rx, *y = pad.ry; }
static const bool suppress[B_COUNT];
static const struct { bool abSwap; } padCfg;
#define cfg (&padCfg)
#define debug sec.debug
#include "fps_controls.inc"
#undef cfg
#undef debug

/* (game.c ctl_playing_now) the game's own HUD is up: the player controls the character */
static bool ctl_playing_now(void) {
	const typeof(ctlProf->controls)* c = &ctlProf->controls;
	if (c->playing[0].addr) return memprobes_match(c->playing, 2, &emu);
	if ((emu_read16(&emu, 0x04000000) & 7) != c->mode) return false;
	int want = 0, found = 0;
	while (want < 4 && (c->hud[want].x || c->hud[want].y)) ++want;
	for (int i = 0; i < 128 && found != (1 << want) - 1; ++i) {
		uint16_t a0 = emu_read16(&emu, 0x07000000 + i * 8);
		if ((a0 & 0x0300) == 0x0200) continue;
		int y = a0 & 0xFF, x = emu_read16(&emu, 0x07000002 + i * 8) & 0x1FF;
		for (int k = 0; k < want; ++k)
			if (x == c->hud[k].x && y == c->hud[k].y) found |= 1 << k;
	}
	return want && found == (1 << want) - 1;
}

/* A new game, or another one of a compilation: its profile */
static void play_profile(void) {
	const char* code = sec.subCode[0] ? sec.subCode : emu.gameCode;
	if (!strncmp(code, playCode, 4) && playCode[0]) return;
	snprintf(playCode, sizeof(playCode), "%.4s", code);
	playProf = profile_find(code);
	ctlProf = playProf && (playProf->controls.fourFace || playProf->controls.snes.bottom || playProf->controls.fps) ? playProf : NULL;
	ctlPlaying = false, ctlStreak = 0, snesHere = SNES_NOT;
	fps_reset();
}

/* after the last frame: where in the game the layouts apply */
static void play_look(void) {
	if (!ctlProf) return;
	const typeof(ctlProf->controls.snes)* sn = &ctlProf->controls.snes;
	if (sn->bottom) snesHere = memprobes_match(sn->when, 3, &emu) ? SNES_PLAY : sn->menus[0].addr && memprobes_match(sn->menus, 3, &emu) ? SNES_MENUS : SNES_NOT;
	fps_look();
	if (!ctlProf->controls.fourFace) return;
	ctlStreak = ctl_playing_now() != ctlPlaying ? ctlStreak + 1 : 0;
	if (ctlStreak >= 3) ctlPlaying = !ctlPlaying, ctlStreak = 0; /* (not on one odd frame) */
}

/* The GBA's keys from the buttons by place; keys: GBADuo's own, whose START, SELECT and directions stay (the left stick is a
 * d-pad in them) */
static uint32_t play_layout(uint32_t keys) {
	const uint32_t rest = keys & (K_START | K_SELECT | K_UP | K_DOWN | K_LEFT | K_RIGHT);
	const bool four = ctlProf && (ctlMode == CTL_FOUR || (ctlMode == CTL_AUTO && ctlPlaying));
	if (!four) return keys;
	const bool* now = padNow;
	if (ctlProf->controls.fps) return fps_held_keys(now, true, -1, -1);
	const typeof(ctlProf->controls.snes)* sn = &ctlProf->controls.snes;
	if (!sn->bottom) return rest | (now[B_X] ? K_A : 0) | (now[B_B] ? K_B : 0) | (now[B_Y] ? K_L : 0) | (now[B_A] ? K_R : 0);
	if (sn->startSelect) {
		/* (A Link to the Past: a button keeps the layout it was pressed in until it's let go) */
		static int8_t at[FB_COUNT];
		static const int phys[FB_COUNT] = { B_A, B_B, B_X, B_Y, B_L, B_R, -1, -1, -1, -1, B_START, B_SELECT };
		const uint32_t gives[FB_COUNT] = { sn->right, sn->bottom, sn->top, sn->left, K_L, K_R, 0, 0, 0, 0, sn->start, sn->select };
		uint32_t out = keys & (K_UP | K_DOWN | K_LEFT | K_RIGHT);
		for (int i = 0; i < FB_COUNT; ++i) {
			if (phys[i] < 0) continue;
			if (!now[phys[i]]) { at[i] = 0; continue; }
			if (!at[i]) at[i] = (int8_t) (snesHere + 1);
			int in = at[i] - 1;
			out |= in == SNES_NOT ? fb_key(i) : in == SNES_MENUS && i == FB_RIGHT ? sn->menuRight : gives[i];
		}
		return out;
	}
	if (snesHere != SNES_PLAY) return keys; /* (the GBA's outside a level) */
	uint32_t out = rest | (now[B_A] ? sn->right : 0) | (now[B_B] ? sn->bottom : 0) | (now[B_X] ? sn->top : 0) | (now[B_Y] ? sn->left : 0);
	if (now[B_L] || now[B_R]) {
		/* both shoulders are the GBA's L, which pans the camera: each its own way */
		out |= K_L;
		if (sn->pan && memprobes_match(sn->when, 3, &emu)) emu_write8(&emu, sn->pan, now[B_L] ? 2 : 1);
	}
	return out;
}

/* ---- The second screen's touches, and the games played by turning or tilting the device (ww_twisted.inc, gb_tilt.inc) */
static struct {
	uint32_t touches, turns;
	bool down, moved;
	uint64_t since;
	float dir;
	bool dirKnown;
	float dial, given, resid;    /* WarioWare: Twisted!: the dial, and the angle the game has been given (degrees) */
	float bias;
	bool biasKnown;
	int still;
	float shoulder;              /* Yoshi Topsy-Turvy: L and R's turn, -1 to 1 */
	int flick;
	bool flickWas;
	bool restKnown, leanKnown;
	float restX, restY, rest;
	int up;
	float angle;                 /* the second screen's logo, turned this far */
} play;

static void play_reset(void) {
	memset(&play, 0, sizeof(play));
	play.touches = pad.touches, play.turns = pad.turns;
	playCode[0] = 0, playProf = ctlProf = NULL;
}

static float play_clamp(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

/* WarioWare: Twisted! (WWT-5, WWT-6): the cartridge reads a turning speed. The device's own, plus the dial's: a finger drawn
 * round the second screen's middle turns it, a tap there puts it upright, and the game follows no faster than it can read. */
static void play_dial(bool tap) {
	float rate = 0;
	if (play.down) {
		float dx = pad.x - 120, dy = pad.y - 80;
		if (hypotf(dx, dy) >= 8) {
			float dir = atan2f(dy, dx) * (float) (180 / M_PI);
			if (play.dirKnown) play.dial += remainderf(dir - play.dir, 360);
			play.dir = dir, play.dirKnown = true;
		} else play.dirKnown = false;
	} else play.dirKnown = false;
	if (tap && hypotf(pad.x0 - 120, pad.y0 - 80) < 34) play.dial = 0;
	if (fabsf(play.dial) > 360) play.dial -= copysignf(360, play.dial);
	float step = play_clamp(remainderf(play.dial - play.given, 360), -200 / 59.7275f, 200 / 59.7275f);
	play.given = remainderf(play.given + step, 360);
	rate = step * 59.7275f;
	if (pad.hasGyro) {
		float raw = pad.gyro;
		if (!play.biasKnown) play.bias = raw, play.biasKnown = true;
		if (fabsf(raw - play.bias) < 2) {
			if (++play.still > 60) play.bias += (raw - play.bias) * 0.01f; /* (held still: the resting error is followed) */
		} else play.still = 0;
		if (fabsf(raw - play.bias) >= 0.7f) rate += raw - play.bias;
	}
	float want = rate * 4.577f + play.resid;
	int c = (int) lrintf(play_clamp(want, -1000, 1000));
	play.resid = fabsf(want) > 1000 ? 0 : want - (float) c;
	emu_set_gyro(&emu, (int32_t) ((int64_t) c * (1 << 21)));
	play.angle = play.dial;
}

/* Yoshi Topsy-Turvy (YTT-3): the cartridge reads where down is. L and R turn the device, both together flick it; added to the
 * device's own lean from how it was held as the game started, and to the dial on the second screen. */
static void play_gba_tilt(uint32_t keys) {
	bool l = keys & K_L, r = keys & K_R;
	float want = l == r ? 0 : r ? 1 : -1;
	play.shoulder = play.shoulder < want ? fminf(play.shoulder + 0.1f, want) : fmaxf(play.shoulder - 0.1f, want);
	float lean = 0;
	if (pad.hasLean) {
		if (!play.leanKnown) play.rest = pad.lean, play.leanKnown = true;
		lean = remainderf(pad.lean - play.rest, 360);
	}
	float drag = play.down && play.moved ? (pad.x - pad.x0) / 32 * 35 : 0;
	play.angle = play_clamp(play.shoulder * 35 + lean + drag, -90, 90);
	if (l && r && !play.flickWas) play.flick = 4;
	play.flickWas = l && r;
	float rad = play.angle * (float) (M_PI / 180);
	int x = (int) lrintf(110 * sinf(rad)), y = (int) lrintf(110 * cosf(rad));
	if (play.flick > 0) y = -110, --play.flick;
	emu_set_tilt(&emu, x, y);
}

/* A Game Boy tilt cartridge (GB-17: Kirby Tilt 'n' Tumble): the left stick or a drag on the second screen tilts it, R or a tap
 * there flicks it (Kirby's jump). */
static void play_gb_tilt(uint32_t keys, bool tap) {
	float sx = pad.lx, sy = pad.ly;
	if (!play.restKnown) {
		play.restKnown = true;
		play.restX = fabsf(sx) <= 0.35f ? sx : 0, play.restY = fabsf(sy) <= 0.35f ? sy : 0;
	}
	sx -= play.restX, sy -= play.restY;
	float x = fabsf(sx) <= 0.15f ? 0 : copysignf((fabsf(sx) - 0.15f) / 0.85f, sx), y = fabsf(sy) <= 0.15f ? 0 : -copysignf((fabsf(sy) - 0.15f) / 0.85f, sy);
	if (play.down && play.moved) x += (pad.x - pad.x0) / 32, y -= (pad.y - pad.y0) / 32;
	int tx = (int) lrintf(play_clamp(x, -1, 1) * 64), ty = (int) lrintf(play_clamp(y, -1, 1) * 64);
	bool r = keys & K_R;
	if ((r && !play.flickWas) || tap) play.flick = 4;
	play.flickWas = r;
	if (play.flick > 0) ty = -0x70, --play.flick;
	else if (ty < play.up - 8) ty = play.up - 8; /* (falls slowly: a stick let go is no jump) */
	play.up = ty;
	emu_set_tilt(&emu, tx, ty);
	play.angle = 35.0f * (float) tx / 64;
}

/* The next frame's keys: GBADuo's own in, the game's out. Called before each retro_run, rewound frames' too. */
RETRO_API uint32_t retro_gbaduo_keys(uint32_t keys, const GbaduoPad* p) {
	if (!loaded) return keys;
	pad = *p;
	if (!looping) play_reset();
	play_profile();
	play_look();
	static const struct { uint32_t bit; int b; } places[] = { { PAD_RIGHT, B_A }, { PAD_BOTTOM, B_B }, { PAD_TOP, B_X }, { PAD_LEFT, B_Y }, { PAD_L1, B_L },
		{ PAD_R1, B_R }, { PAD_DUP, B_UP }, { PAD_DDOWN, B_DOWN }, { PAD_DLEFT, B_LEFT }, { PAD_DRIGHT, B_RIGHT } };
	for (size_t i = 0; i < sizeof(places) / sizeof(places[0]); ++i) padNow[places[i].b] = pad.buttons & places[i].bit;
	padNow[B_START] = keys & K_START, padNow[B_SELECT] = keys & K_SELECT;
	keys = play_layout(keys);

	bool tap = false;
	if (pad.touches != play.touches) play.touches = pad.touches, play.down = true, play.moved = play.dirKnown = false, play.since = sec.frame;
	if (play.down) {
		if (hypotf(pad.x - pad.x0, pad.y - pad.y0) >= 4) play.moved = true;
		if (!pad.down) tap = !play.moved && sec.frame - play.since <= 30, play.down = false;
	}
	const bool gbTilt = emu_gb_tilt(&emu), gbaTilt = playProf && playProf->tiltDial && !gbTilt, dial = playProf && playProf->gyroDial;
	if (gbTilt) {
		/* (the stick tilts: it presses nothing) */
		keys = (keys & ~(uint32_t) (K_UP | K_DOWN | K_LEFT | K_RIGHT)) | (fb_keys_in(padNow, false) & (K_UP | K_DOWN | K_LEFT | K_RIGHT));
		play_gb_tilt(keys, tap);
	} else if (gbaTilt) play_gba_tilt(keys);
	else if (dial) play_dial(tap);
	if (pad.turns != play.turns || (tap && !gbTilt && !gbaTilt && !dial)) play.turns = pad.turns, toggle_press();

	/* (profile swallow: keys held back while it matches, because what they'd open is on the second screen) */
	if (cfg.map && playProf && (keys & playProf->swallow.keys) && memprobes_match(playProf->swallow.when, 4, &emu)) keys &= ~(uint32_t) playProf->swallow.keys;
	return keys & 0x3FF;
}

/* ---- Settings and what the game has (pad.h) */
RETRO_API void retro_gbaduo_set(int what, int value) {
	if (what < 0 || what >= SET_COUNT || gbaduoSet[what] == value) return;
	gbaduoSet[what] = value;
	if (what == SET_LAYOUT) ctlMode = value, fps_reset();
	if (what == SET_GBP) emu_gbp = value;
	if (!loaded) return;
	if (what == SET_PAGES) cfg.autoRotate = value;
	if (what == SET_CPU) cfg.cpuBoost = value, second_cpu_speed_apply();
	if (what == SET_STRETCH && play_has_view(playProf)) gbaduo_reopen();
}

RETRO_API uint32_t retro_gbaduo_info(float* angle) {
	*angle = 0;
	if (!loaded) return 0;
	play_profile();
	const MapProfile* p = playProf;
	uint32_t has = 0;
	if (play_has_view(p)) has |= HAS_STRETCH;
	if (p && p->cpuSpeed) has |= HAS_CPU;
	if (emu_has_solar(&emu)) has |= HAS_SUN;
	if (ctlProf) {
		has |= ctlProf->controls.fps ? HAS_STICKS : ctlProf->controls.snes.bottom ? HAS_SNES : HAS_FOUR;
		if (ctlProf->controls.fourFace && (ctlProf->controls.hud[0].x || ctlProf->controls.hud[0].y || ctlProf->controls.playing[0].addr)) has |= HAS_AUTO;
	}
	if (p && p->gyroDial) has |= HAS_DIAL;
	if (emu_gb_tilt(&emu) || (p && p->tiltDial)) has |= HAS_TILT;
	if (tallLive || hud.gameTall) has |= NOW_STRETCHED;
	if (toggle_ready()) has |= NOW_PAGES;
	if ((has & (HAS_DIAL | HAS_TILT)) && shownKind == SHOWN_LOGO) *angle = play.angle;
	return has;
}
