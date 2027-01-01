/* GBADuo for Linux: what the bridge (bridge.c) and the functions added to GBA DS's core (core_extra.inc, core_play.inc) tell
 * each other. Included by the one, and put at the top of GBA DS's src/libretro.c by scripts/build_gbads.sh. */
#ifndef GBADUO_PAD_H
#define GBADUO_PAD_H
#include <stdbool.h>
#include <stdint.h>

/* The controller's buttons by place, whatever is printed on them (an Xbox pad's A is the bottom one). */
enum {
	PAD_BOTTOM = 1 << 0, PAD_RIGHT = 1 << 1, PAD_LEFT = 1 << 2, PAD_TOP = 1 << 3, PAD_L1 = 1 << 4, PAD_R1 = 1 << 5,
	PAD_DUP = 1 << 6, PAD_DDOWN = 1 << 7, PAD_DLEFT = 1 << 8, PAD_DRIGHT = 1 << 9, /* the d-pad itself, not the stick */
};

/* The controls beyond a GBA's buttons, as they are at the start of a frame. */
typedef struct {
	uint32_t buttons;              /* PAD_* */
	float lx, ly, rx, ry;          /* the sticks, -1 to 1, down and right positive */
	bool hasGyro, hasLean;
	float gyro;                    /* the device's turning about its screen's axis, degrees a second, clockwise positive */
	float lean;                    /* ...and how far it is turned that way, in degrees */
	/* a finger on the second screen, in the game's pixels (240 x 160) of its picture */
	uint32_t touches;              /* counted up by each new touch (where: x0, y0) */
	bool down;
	float x0, y0, x, y;
	uint32_t turns;                /* counted up by each press of the button that turns the page */
} GbaduoPad;

/* retro_gbaduo_set */
enum {
	SET_STRETCH,  /* a game that has one: its view over both screens (1, as GBA DS) */
	SET_PAGES,    /* the second screen's pages also turn by themselves (1) */
	SET_CPU,      /* the faster CPU, in games GBA DS has one for (0) */
	SET_LAYOUT,   /* the buttons: LAYOUT_* (0) */
	SET_GBP,      /* the next game finds a Game Boy Player (0) */
	SET_COUNT
};
enum { LAYOUT_GBA, LAYOUT_OTHER, LAYOUT_AUTO };

/* retro_gbaduo_info: what the running game has */
enum {
	HAS_STRETCH = 1 << 0,    /* a view over both screens */
	HAS_CPU = 1 << 1,
	HAS_SUN = 1 << 2,        /* a sun sensor */
	HAS_FOUR = 1 << 3,       /* LAYOUT_OTHER is: four face buttons */
	HAS_SNES = 1 << 4,       /* ...a SNES's */
	HAS_STICKS = 1 << 5,     /* ...two sticks */
	HAS_AUTO = 1 << 6,       /* LAYOUT_AUTO: the other layout while playing, the GBA's in menus */
	HAS_DIAL = 1 << 7,       /* played by turning the device (WarioWare: Twisted!) */
	HAS_TILT = 1 << 8,       /* played by tilting it */
	NOW_STRETCHED = 1 << 16, /* the view is up */
	NOW_PAGES = 1 << 17,     /* there is a page to turn to */
};
#endif
