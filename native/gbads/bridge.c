/* GBADuo for Linux: GBA DS (github.com/kyannon/gba-ds, GPL-3.0) running the game instead of GBADuo's own core, for games that
 * have no companion pack but do have a GBA DS second screen.
 *
 * GBADuo's core is loaded either way and keeps the game's file, its checksum and the achievements. With GBA DS "armed"
 * (GbaDs.arm) before NativeCore.load, libgbads.so, a libretro core, plays: this file is its frontend. The picture goes into
 * GBADuo's video buffer, the sound is resampled to the rate AudioOut asks for, work RAM is copied into GBADuo's core after
 * every frame (achievements read it there), the battery save is kept in the same game.sav, and save states are mGBA's in both.
 *
 * core.c is compiled with its JNI entry points renamed (gbads/rename.h) so that the ones here stand in front of them.
 * Everything but second() runs on the emulation thread. */
#define _GNU_SOURCE
#include <jni.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <math.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <android/log.h>
#include <mgba/core/core.h>
#include <mgba/internal/gb/gb.h>
#include <mgba/internal/gba/gba.h>
#include "libretro.h"
#include "pad.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "GbaDs", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "GbaDs", __VA_ARGS__)

#define FN(name) Java_com_khumam_gbaduo_emu_NativeCore_##name
#define UP(name) gbaduo_up_##name
#define DS(name) Java_com_khumam_gbaduo_linux_GbaDs_##name

extern struct mCore* gbaduo_active_core(void);
jint UP(load)(JNIEnv*, jobject, jbyteArray, jstring);
void UP(unload)(JNIEnv*, jobject);
void UP(runFrame)(JNIEnv*, jobject, jint, jboolean);
jint UP(audio)(JNIEnv*, jobject, jshortArray);
void UP(setAudioRate)(JNIEnv*, jobject, jdouble);
jbyteArray UP(serializeState)(JNIEnv*, jobject);
jboolean UP(loadState)(JNIEnv*, jobject, jstring);
void UP(setRewind)(JNIEnv*, jobject, jint);
void UP(rewindPush)(JNIEnv*, jobject);
jboolean UP(rewindStep)(JNIEnv*, jobject);
jboolean UP(addCheatSet)(JNIEnv*, jobject, jobjectArray);
void UP(blockCheats)(JNIEnv*, jobject);
jint UP(setWide)(JNIEnv*, jobject, jint, jint);
jobject FN(videoBuffer)(JNIEnv*, jobject);
jint FN(videoWidth)(JNIEnv*, jobject);
jint FN(videoHeight)(JNIEnv*, jobject);

/* GBA DS's frame: two 480 x 320 screens, the game's above, two pixels to one of the game's. */
#define HALF_W 480
#define HALF_H 320
#define FRAME_W 240
#define FRAME_H 160

static struct {
    void* dl;
    bool tried;
    void (*set_environment)(retro_environment_t);
    void (*set_video_refresh)(retro_video_refresh_t);
    void (*set_audio_sample)(retro_audio_sample_t);
    void (*set_audio_sample_batch)(retro_audio_sample_batch_t);
    void (*set_input_poll)(retro_input_poll_t);
    void (*set_input_state)(retro_input_state_t);
    void (*init)(void);
    bool (*load_game)(const struct retro_game_info*);
    void (*unload_game)(void);
    void (*run)(void);
    void (*get_system_av_info)(struct retro_system_av_info*);
    void* (*get_memory_data)(unsigned);
    size_t (*get_memory_size)(unsigned);
    size_t (*rewind_state)(uint8_t*, size_t);
    bool (*unserialize)(const void*, size_t);
    void (*cheat_reset)(void);
    bool (*supported)(const uint8_t*, size_t, uint32_t);
    const void* (*ram)(int, size_t*, int*);
    uint8_t* (*state)(size_t*);
    bool (*cheat)(const char* const*, int);
    void (*second)(bool);
    uint32_t (*keys)(uint32_t, const GbaduoPad*);
    void (*set)(int, int);
    uint32_t (*info)(float*);
} ds;

static pthread_mutex_t coreLock = PTHREAD_MUTEX_INITIALIZER;   /* opening the library, and supported() against a load */

static char* armedRom;     /* GbaDs.arm: the next load is GBA DS's */
static char* saveDir;      /* where it keeps its logos */
static volatile bool secondOn = true;

static volatile bool playing;       /* GBA DS runs the game */
static uint32_t keysNow;
static uint32_t* picture;  /* GBADuo's video buffer, of the game's own size */
static int pictureW, pictureH;
static int savestateContext = RETRO_SAVESTATE_CONTEXT_NORMAL;

/* the second screen as last sent, for the main thread */
static pthread_mutex_t secondLock = PTHREAD_MUTEX_INITIALIZER;
static uint32_t secondPx[HALF_W * HALF_H];
static jlong secondSeq;

static float secondAngle;          /* ...turned this far (degrees): the logo of a game that is tilted */

/* the controls beyond keysNow, and the settings, from the main thread; what the game has (HAS_*), for it */
static pthread_mutex_t padLock = PTHREAD_MUTEX_INITIALIZER;
static GbaduoPad padNow;
static int settings[SET_COUNT] = { [SET_STRETCH] = 1, [SET_PAGES] = 1 };
static char sunNow[4] = "6";
static bool optionsChanged;
static volatile uint32_t infoNow;
static volatile uint16_t rumbleNow;

/* the battery save */
static char* savePath;
static uint8_t* saveSeen;
static size_t saveSeenN;
static int saveCheck;

/* sound: what the core made (stereo), and where the resampler is in it */
#define SOUND_FRAMES 16384
static int16_t sound[SOUND_FRAMES * 2];
static int soundN;
static double soundPos, rateIn = 32768, rateOut = 32768;

/* rewind: the last state and, back from it, the differences to the ones before */
typedef struct { uint8_t* d; size_t n; } Diff;
static Diff* rewindDiffs;
static int rewindMax, rewindN, rewindHead;
static uint8_t *rewindLast, *rewindNew, *rewindPack;
static size_t rewindSize;
static bool rewindHave, rewound;

static void ds_log(enum retro_log_level level, const char* fmt, ...) {
    char msg[1024];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(msg, sizeof(msg), fmt, ap);
    va_end(ap);
    size_t n = strlen(msg);
    if (n && msg[n - 1] == '\n') msg[n - 1] = 0;
    if (level >= RETRO_LOG_WARN) LOGE("%s", msg);
    else if (level == RETRO_LOG_INFO) LOGI("%s", msg);
}

static bool ds_rumble(unsigned port, enum retro_rumble_effect effect, uint16_t strength) {
    if (!port && effect == RETRO_RUMBLE_STRONG) rumbleNow = strength;
    return true;
}

static bool ds_environment(unsigned cmd, void* data) {
    switch (cmd) {
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: ((struct retro_log_callback*) data)->log = ds_log; return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: return *(const enum retro_pixel_format*) data == RETRO_PIXEL_FORMAT_XRGB8888;
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: *(const char**) data = saveDir; return saveDir != NULL;
    case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *(unsigned*) data = 2; return true;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2: return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE: {
        struct retro_variable* v = data;
        v->value = NULL;
        if (!strcmp(v->key, "gbads_views")) v->value = "disabled";
        else if (!strcmp(v->key, "gbads_rumble")) v->value = "enabled";
        else if (!strcmp(v->key, "gbads_solar_level")) v->value = sunNow;
        return v->value != NULL;   /* (the others: their defaults) */
    }
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *(bool*) data = optionsChanged; optionsChanged = false; return true;
    case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE: ((struct retro_rumble_interface*) data)->set_rumble_state = ds_rumble; return true;
    case RETRO_ENVIRONMENT_GET_SAVESTATE_CONTEXT: *(int*) data = savestateContext; return true;
    case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: rateIn = ((const struct retro_system_av_info*) data)->timing.sample_rate; return true;
    case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS: return true;
    /* rewinding: the game's frames alone, the second screen waits where it was */
    case RETRO_ENVIRONMENT_GET_EXECUTION_PHASE: *(enum retro_execution_phase*) data = rewound ? RETRO_EXECUTION_PHASE_REPLAY : RETRO_EXECUTION_PHASE_RETAINED; return true;
    default: return false;
    }
}

/* XRGB to R, G, B, A bytes */
static inline uint32_t rgba(uint32_t p) { return (p >> 16 & 0xFF) | (p & 0xFF00) | (p & 0xFF) << 16 | 0xFF000000u; }

static void ds_video(const void* data, unsigned w, unsigned h, size_t pitch) {
    if (!data || w != HALF_W || h != HALF_H * 2) return;
    const uint8_t* rows = data;
    int x0 = (FRAME_W - pictureW) / 2, y0 = (FRAME_H - pictureH) / 2;   /* a Game Boy's picture sits in the middle of a GBA's */
    for (int y = 0; y < pictureH; ++y) {
        const uint32_t* s = (const uint32_t*) (rows + (size_t) (y0 + y) * 2 * pitch) + x0 * 2;
        uint32_t* d = picture + (size_t) y * pictureW;
        for (int x = 0; x < pictureW; ++x) d[x] = rgba(s[x * 2]);
    }
    pthread_mutex_lock(&secondLock);
    uint32_t changed = 0;
    for (int y = 0; y < HALF_H; ++y) {
        const uint32_t* s = (const uint32_t*) (rows + (size_t) (HALF_H + y) * pitch);
        uint32_t* d = secondPx + (size_t) y * HALF_W;
        for (int x = 0; x < HALF_W; ++x) {
            uint32_t p = rgba(s[x]);
            changed |= p ^ d[x];
            d[x] = p;
        }
    }
    if (changed || !secondSeq) ++secondSeq;
    pthread_mutex_unlock(&secondLock);
}

static size_t ds_audio_batch(const int16_t* data, size_t frames) {
    int room = SOUND_FRAMES - soundN, n = frames < (size_t) room ? (int) frames : room;
    memcpy(sound + soundN * 2, data, (size_t) n * 4);
    soundN += n;
    return frames;
}
static void ds_audio_sample(int16_t l, int16_t r) { int16_t s[2] = { l, r }; ds_audio_batch(s, 1); }
static void ds_poll(void) {}
static int16_t ds_input(unsigned port, unsigned device, unsigned index, unsigned id) {
    static const int8_t bit[] = {   /* RetroPad button -> the GBA's key bit */
        [RETRO_DEVICE_ID_JOYPAD_A] = 0, [RETRO_DEVICE_ID_JOYPAD_B] = 1, [RETRO_DEVICE_ID_JOYPAD_SELECT] = 2, [RETRO_DEVICE_ID_JOYPAD_START] = 3,
        [RETRO_DEVICE_ID_JOYPAD_RIGHT] = 4, [RETRO_DEVICE_ID_JOYPAD_LEFT] = 5, [RETRO_DEVICE_ID_JOYPAD_UP] = 6, [RETRO_DEVICE_ID_JOYPAD_DOWN] = 7,
        [RETRO_DEVICE_ID_JOYPAD_R] = 8, [RETRO_DEVICE_ID_JOYPAD_L] = 9, [RETRO_DEVICE_ID_JOYPAD_X] = -1, [RETRO_DEVICE_ID_JOYPAD_Y] = -1,
    };
    if (port || device != RETRO_DEVICE_JOYPAD || index || id >= sizeof(bit) || bit[id] < 0) return 0;
    return keysNow >> bit[id] & 1;
}

/* libgbads.so, next to this library. Under coreLock. */
static bool ds_library(void) {
    if (ds.tried) return ds.dl != NULL;
    ds.tried = true;
    Dl_info me;
    char path[4096];
    if (!dladdr((void*) ds_library, &me) || !me.dli_fname) return false;
    const char* slash = strrchr(me.dli_fname, '/');
    snprintf(path, sizeof(path), "%.*slibgbads.so", slash ? (int) (slash + 1 - me.dli_fname) : 0, me.dli_fname);
    void* dl = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!dl) { LOGI("no GBA DS second screens: %s", dlerror()); return false; }
#define SYM(field, name) if (!(*(void**) &ds.field = dlsym(dl, name))) { LOGE("libgbads.so has no %s", name); dlclose(dl); return false; }
    SYM(set_environment, "retro_set_environment") SYM(set_video_refresh, "retro_set_video_refresh")
    SYM(set_audio_sample, "retro_set_audio_sample") SYM(set_audio_sample_batch, "retro_set_audio_sample_batch")
    SYM(set_input_poll, "retro_set_input_poll") SYM(set_input_state, "retro_set_input_state")
    SYM(init, "retro_init") SYM(load_game, "retro_load_game") SYM(unload_game, "retro_unload_game") SYM(run, "retro_run")
    SYM(get_system_av_info, "retro_get_system_av_info") SYM(get_memory_data, "retro_get_memory_data") SYM(get_memory_size, "retro_get_memory_size")
    SYM(rewind_state, "retro_gbaduo_rewind") SYM(unserialize, "retro_unserialize")
    SYM(cheat_reset, "retro_cheat_reset") SYM(supported, "retro_gbaduo_supported") SYM(ram, "retro_gbaduo_ram")
    SYM(state, "retro_gbaduo_state") SYM(cheat, "retro_gbaduo_cheat") SYM(second, "retro_gbaduo_second")
    SYM(keys, "retro_gbaduo_keys") SYM(set, "retro_gbaduo_set") SYM(info, "retro_gbaduo_info")
#undef SYM
    ds.set_environment(ds_environment);
    ds.set_video_refresh(ds_video);
    ds.set_audio_sample(ds_audio_sample);
    ds.set_audio_sample_batch(ds_audio_batch);
    ds.set_input_poll(ds_poll);
    ds.set_input_state(ds_input);
    ds.init();
    ds.dl = dl;
    return true;
}

/* ---- the battery save: the same game.sav, in place (GBADuo's core has the file mapped) ---- */

static uint8_t* read_file(const char* path, size_t* n) {
    FILE* f = fopen(path, "rb");
    uint8_t* b = NULL;
    *n = 0;
    if (!f) return NULL;
    if (!fseek(f, 0, SEEK_END)) {
        long size = ftell(f);
        rewind(f);
        if (size > 0 && (b = malloc((size_t) size)) && fread(b, 1, (size_t) size, f) == (size_t) size) *n = (size_t) size;
        else free(b), b = NULL;
    }
    fclose(f);
    return b;
}

static void save_take(void) {
    size_t n, room = 0x20000;   /* (the core's buffer, until it knows the game's save type) */
    uint8_t* b = read_file(savePath, &n);
    uint8_t* ram = ds.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (b && ram) memcpy(ram, b, n < room ? n : room);
    free(b);
}

static void save_keep(void) {
    /* Until the type is known the size is the whole buffer's: nothing of the game's has been written yet. */
    size_t n = ds.get_memory_size(RETRO_MEMORY_SAVE_RAM), clock = ds.get_memory_size(RETRO_MEMORY_RTC);
    const uint8_t* ram = ds.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!ram || !n) return;
    if (saveSeenN != n + clock) {
        /* first look, or the type became known: what is on disk is what was seen */
        size_t have;
        uint8_t* disk = read_file(savePath, &have);
        uint8_t* b = malloc(n + clock);
        if (!b) { free(disk); return; }
        memset(b, 0xFF, n + clock);
        if (disk) memcpy(b, disk, have < n + clock ? have : n + clock);
        free(disk), free(saveSeen);
        saveSeen = b, saveSeenN = n + clock;
    }
    if (!memcmp(saveSeen, ram, n)) return;   /* (the clock alone moves every second: kept with the next save) */
    int fd = open(savePath, O_RDWR | O_CREAT, 0644);
    if (fd < 0) { LOGE("can't write %s", savePath); return; }
    size_t at = 0;
    while (at < n + clock) {
        ssize_t w = pwrite(fd, ram + at, n + clock - at, (off_t) at);
        if (w <= 0) break;
        at += (size_t) w;
    }
    fsync(fd);
    close(fd);
    if (at == n + clock) memcpy(saveSeen, ram, n + clock);
    else LOGE("game.sav was not written whole");   /* tried again at the next look */
}

/* ---- achievements: the game's RAM into GBADuo's core, where they read it ---- */

static void mirror_ram(void) {
    struct mCore* core = gbaduo_active_core();
    size_t n0, n1;
    int bank;
    const void *a = ds.ram(0, &n0, &bank), *b = ds.ram(1, &n1, &bank);
    if (!core || !a || !b) return;
    if (core->platform(core) == mPLATFORM_GBA) {
        struct GBA* gba = core->board;
        if (n0 == SIZE_WORKING_RAM) memcpy(gba->memory.wram, a, n0);
        if (n1 == SIZE_WORKING_IRAM) memcpy(gba->memory.iwram, b, n1);
    } else {
        struct GB* gb = core->board;
        if (n0 == GB_SIZE_WORKING_RAM) memcpy(gb->memory.wram, a, n0);
        if (n1 == sizeof(gb->memory.hram)) memcpy(gb->memory.hram, b, n1);
        if (gb->memory.wramCurrentBank != bank) GBMemorySwitchWramBank(&gb->memory, bank);
    }
}

/* ---- rewind ---- */

static void rewind_free(void) {
    for (int i = 0; i < rewindMax; ++i) free(rewindDiffs[i].d);
    free(rewindDiffs), free(rewindLast), free(rewindNew), free(rewindPack);
    rewindDiffs = NULL, rewindLast = rewindNew = rewindPack = NULL;
    rewindMax = rewindN = rewindHead = 0, rewindHave = rewound = false;
}

/* a ^ b as runs: u32 equal words, u32 changed words, the changed words' xor (8 bytes a word) */
static size_t diff_pack(const uint8_t* a, const uint8_t* b, size_t size, uint8_t* out) {
    size_t words = size / 8, i = 0, n = 0;
    while (i < words) {
        size_t same = i;
        uint64_t x, y;
        for (; i < words; ++i) { memcpy(&x, a + i * 8, 8); memcpy(&y, b + i * 8, 8); if (x != y) break; }
        if (i == words) break;
        uint32_t head[2] = { (uint32_t) (i - same), 0 };
        size_t at = n;
        n += sizeof(head);
        for (; i < words; ++i) {
            memcpy(&x, a + i * 8, 8); memcpy(&y, b + i * 8, 8);
            if (x == y) break;
            x ^= y;
            memcpy(out + n, &x, 8);
            n += 8, ++head[1];
        }
        memcpy(out + at, head, sizeof(head));
    }
    return n;
}
static void diff_apply(uint8_t* a, const Diff* d) {
    size_t i = 0;
    for (size_t n = 0; n < d->n;) {
        uint32_t head[2];
        memcpy(head, d->d + n, sizeof(head));
        n += sizeof(head), i += head[0];
        for (uint32_t k = 0; k < head[1]; ++k, ++i, n += 8) {
            uint64_t x, y;
            memcpy(&x, a + i * 8, 8); memcpy(&y, d->d + n, 8);
            x ^= y;
            memcpy(a + i * 8, &x, 8);
        }
    }
}

/* ---- NativeCore, in front of core.c's ---- */

JNIEXPORT jint JNICALL FN(load)(JNIEnv* env, jobject thiz, jbyteArray rom, jstring path) {
    jint result = UP(load)(env, thiz, rom, path);
    char* romPath = armedRom;
    armedRom = NULL;
    if (result != 1 || !romPath) { free(romPath); return result; }
    pthread_mutex_lock(&coreLock);
    bool ok = ds_library();
    if (ok) {
        const char* p = (*env)->GetStringUTFChars(env, path, NULL);
        savePath = strdup(p);
        (*env)->ReleaseStringUTFChars(env, path, p);
        jobject buffer = FN(videoBuffer)(env, thiz);
        picture = (*env)->GetDirectBufferAddress(env, buffer);
        pictureW = FN(videoWidth)(env, thiz), pictureH = FN(videoHeight)(env, thiz);
        struct retro_game_info game = { .path = romPath };
        savestateContext = RETRO_SAVESTATE_CONTEXT_NORMAL;
        infoNow = 0, rumbleNow = 0, secondAngle = 0;
        for (int i = 0; i < SET_COUNT; ++i) ds.set(i, settings[i]);
        ok = picture && pictureW <= FRAME_W && pictureH <= FRAME_H && ds.load_game(&game);
        if (ok) {
            struct retro_system_av_info av;
            ds.get_system_av_info(&av);
            rateIn = av.timing.sample_rate, soundN = 0, soundPos = 0, saveCheck = 0;
            pthread_mutex_lock(&secondLock);
            memset(secondPx, 0, sizeof(secondPx));
            pthread_mutex_unlock(&secondLock);
            save_take();
            playing = true;
            LOGI("GBA DS runs the game");
        } else {
            LOGE("GBA DS couldn't open the game: GBADuo's own core runs it");
            free(savePath), savePath = NULL;
        }
    }
    pthread_mutex_unlock(&coreLock);
    free(romPath);
    return result;
}

JNIEXPORT void JNICALL FN(unload)(JNIEnv* env, jobject thiz) {
    if (playing) {
        pthread_mutex_lock(&coreLock);
        save_keep();
        size_t n = ds.get_memory_size(RETRO_MEMORY_SAVE_RAM), clockN = ds.get_memory_size(RETRO_MEMORY_RTC);
        uint8_t* clock = clockN ? malloc(clockN) : NULL;
        if (clock) memcpy(clock, ds.get_memory_data(RETRO_MEMORY_RTC), clockN);
        ds.unload_game();
        playing = false;
        rewind_free();
        picture = NULL;
        pthread_mutex_unlock(&coreLock);
        UP(unload)(env, thiz);
        /* A Game Boy cartridge's clock sits after its save, and GBADuo's idle core has just written its own there. */
        int fd = clock ? open(savePath, O_WRONLY) : -1;
        if (fd >= 0) {
            if (pwrite(fd, clock, clockN, (off_t) n) != (ssize_t) clockN) LOGE("the cartridge's clock was not saved");
            close(fd);
        }
        free(clock), free(savePath), free(saveSeen);
        savePath = NULL, saveSeen = NULL, saveSeenN = 0;
        return;
    }
    UP(unload)(env, thiz);
}

JNIEXPORT void JNICALL FN(runFrame)(JNIEnv* env, jobject thiz, jint keys, jboolean confirm) {
    if (!playing) { UP(runFrame)(env, thiz, keys, confirm); return; }
    if (soundN > SOUND_FRAMES / 2) soundN = 0, soundPos = 0;   /* (nobody is listening) */
    GbaduoPad pad;
    int set[SET_COUNT];
    pthread_mutex_lock(&padLock);
    pad = padNow;
    memcpy(set, settings, sizeof(set));
    pthread_mutex_unlock(&padLock);
    for (int i = 0; i < SET_COUNT; ++i) ds.set(i, set[i]);
    ds.second(secondOn);
    keysNow = ds.keys((uint32_t) keys, &pad);
    ds.run();
    float angle;
    infoNow = ds.info(&angle);
    if (fabsf(angle - secondAngle) > 0.2f || (!angle && secondAngle)) {
        pthread_mutex_lock(&secondLock);
        secondAngle = angle, ++secondSeq;
        pthread_mutex_unlock(&secondLock);
    }
    mirror_ram();
    if (++saveCheck >= 30) saveCheck = 0, save_keep();
}

JNIEXPORT void JNICALL FN(setAudioRate)(JNIEnv* env, jobject thiz, jdouble rate) {
    if (rate >= 8000.0 && rate <= 192000.0) rateOut = rate;
    UP(setAudioRate)(env, thiz, rate);
}

/* The core's samples at the speaker's rate: a cubic through the four around each. */
JNIEXPORT jint JNICALL FN(audio)(JNIEnv* env, jobject thiz, jshortArray out) {
    static int16_t made[4096 * 2];
    if (!playing) return UP(audio)(env, thiz, out);
    int room = (*env)->GetArrayLength(env, out) / 2, n = 0;
    if (room > 4096) room = 4096;
    double step = rateIn / rateOut;
    while (n < room && (int) soundPos + 3 < soundN) {
        int i = (int) soundPos;
        float t = (float) (soundPos - i);
        for (int c = 0; c < 2; ++c) {
            float a = sound[i * 2 + c], b = sound[i * 2 + 2 + c], d = sound[i * 2 + 4 + c], e = sound[i * 2 + 6 + c];
            float v = b + 0.5f * t * (d - a + t * (2 * a - 5 * b + 4 * d - e + t * (3 * (b - d) + e - a)));
            made[n * 2 + c] = (int16_t) (v > 32767 ? 32767 : v < -32768 ? -32768 : lrintf(v));
        }
        ++n;
        soundPos += step;
    }
    int used = (int) soundPos < soundN ? (int) soundPos : soundN;
    memmove(sound, sound + used * 2, (size_t) (soundN - used) * 4);
    soundN -= used, soundPos -= used;
    if (n) (*env)->SetShortArrayRegion(env, out, 0, n * 2, made);
    return n;
}

JNIEXPORT jbyteArray JNICALL FN(serializeState)(JNIEnv* env, jobject thiz) {
    if (!playing) return UP(serializeState)(env, thiz);
    size_t n;
    uint8_t* st = ds.state(&n);
    jbyteArray result = st && n && n < 0x7FFFFFFF ? (*env)->NewByteArray(env, (jsize) n) : NULL;
    if (result) (*env)->SetByteArrayRegion(env, result, 0, (jsize) n, (const jbyte*) st);
    free(st);
    return result;
}

/* A GBA state from GBA DS's newer mGBA for GBADuo's, which refuses it by its number alone: the layout is the same but for a few
 * bytes that were unused (numbers 8 to 11). Returns a file of its own (a memfd) to load, or -1: not one of those. */
static int older_state(const char* path) {
    extern const uint32_t GBASavestateMagic, GBASavestateVersion;
    size_t n;
    uint8_t* st = read_file(path, &n);
    uint32_t number = 0;
    int fd = -1;
    if (st && n > 0x400) memcpy(&number, st, 4);
    if (number > GBASavestateMagic + GBASavestateVersion && number <= GBASavestateMagic + 0xB && (fd = memfd_create("state", 0)) >= 0) {
        number = GBASavestateMagic + GBASavestateVersion;
        memcpy(st, &number, 4);
        st[0x291] = st[0x293] = 0;   /* (the cartridge pins' new fields, the high bytes of the old ones) */
        for (size_t at = 0; at < n && fd >= 0;) {
            ssize_t w = write(fd, st + at, n - at);
            if (w <= 0) close(fd), fd = -1;
            else at += (size_t) w;
        }
    }
    free(st);
    return fd;
}

JNIEXPORT jboolean JNICALL FN(loadState)(JNIEnv* env, jobject thiz, jstring path) {
    const char* p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!playing) {
        int fd = older_state(p);
        (*env)->ReleaseStringUTFChars(env, path, p);
        if (fd < 0) return UP(loadState)(env, thiz, path);
        char name[64];
        snprintf(name, sizeof(name), "/proc/self/fd/%d", fd);
        jstring converted = (*env)->NewStringUTF(env, name);
        jboolean ok = UP(loadState)(env, thiz, converted);
        (*env)->DeleteLocalRef(env, converted);
        close(fd);
        return ok;
    }
    size_t n;
    uint8_t* st = read_file(p, &n);
    (*env)->ReleaseStringUTFChars(env, path, p);
    savestateContext = RETRO_SAVESTATE_CONTEXT_NORMAL;
    bool ok = st && ds.unserialize(st, n);
    free(st);
    rewound = false;
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL FN(setRewind)(JNIEnv* env, jobject thiz, jint frames) {
    if (!playing) { UP(setRewind)(env, thiz, frames); return; }
    rewind_free();
    if (frames <= 0) return;
    rewindSize = (ds.rewind_state(NULL, 0) + 7) & ~(size_t) 7;
    rewindDiffs = calloc((size_t) frames, sizeof(Diff));
    rewindLast = calloc(1, rewindSize), rewindNew = calloc(1, rewindSize);
    rewindPack = malloc(rewindSize * 2 + 16);   /* (every other word changed: 16 bytes for 16) */
    rewindMax = frames;
    if (!rewindDiffs || !rewindLast || !rewindNew || !rewindPack) rewindMax = rewindDiffs ? rewindMax : 0, rewind_free();
}

JNIEXPORT void JNICALL FN(rewindPush)(JNIEnv* env, jobject thiz) {
    if (!playing) { UP(rewindPush)(env, thiz); return; }
    if (!rewindMax || !ds.rewind_state(rewindNew, rewindSize)) return;
    if (rewound) {
        /* Rewinding has ended here: loaded once more as a player's load, so the second screen is made again for this moment. */
        rewound = false;
        ds.unserialize(rewindNew, rewindSize);
    }
    if (rewindHave) {
        size_t n = diff_pack(rewindNew, rewindLast, rewindSize, rewindPack);
        Diff* d = &rewindDiffs[rewindHead];
        uint8_t* b = malloc(n ? n : 1);
        if (!b) return;
        memcpy(b, rewindPack, n);
        free(d->d);
        d->d = b, d->n = n;
        rewindHead = (rewindHead + 1) % rewindMax;
        if (rewindN < rewindMax) ++rewindN;
    }
    uint8_t* t = rewindLast;
    rewindLast = rewindNew, rewindNew = t;
    rewindHave = true;
}

JNIEXPORT jboolean JNICALL FN(rewindStep)(JNIEnv* env, jobject thiz) {
    if (!playing) return UP(rewindStep)(env, thiz);
    if (!rewindMax || !rewindN) return JNI_FALSE;
    rewindHead = (rewindHead + rewindMax - 1) % rewindMax, --rewindN;
    diff_apply(rewindLast, &rewindDiffs[rewindHead]);
    savestateContext = RETRO_SAVESTATE_CONTEXT_RUNAHEAD_SAME_INSTANCE;
    bool ok = ds.unserialize(rewindLast, rewindSize);
    savestateContext = RETRO_SAVESTATE_CONTEXT_NORMAL;
    rewound = true;
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL FN(addCheatSet)(JNIEnv* env, jobject thiz, jobjectArray lines) {
    jboolean ok = UP(addCheatSet)(env, thiz, lines);   /* (GBADuo's checks: blocked, too long, unreadable) */
    if (!playing || !ok) return ok;
    jsize n = (*env)->GetArrayLength(env, lines);
    const char** text = calloc((size_t) n, sizeof(*text));
    if (!text) return JNI_FALSE;
    bool all = true;
    for (jsize i = 0; i < n; ++i) {
        jstring line = (*env)->GetObjectArrayElement(env, lines, i);
        const char* t = line ? (*env)->GetStringUTFChars(env, line, NULL) : NULL;
        text[i] = t ? strdup(t) : NULL;
        if (t) (*env)->ReleaseStringUTFChars(env, line, t);
        if (line) (*env)->DeleteLocalRef(env, line);
        all = all && text[i];
    }
    all = all && ds.cheat(text, n);
    for (jsize i = 0; i < n; ++i) free((void*) text[i]);
    free(text);
    return all ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL FN(blockCheats)(JNIEnv* env, jobject thiz) {
    UP(blockCheats)(env, thiz);
    if (playing) ds.cheat_reset();
}

/* Wide view is a pack's: the picture keeps its size. */
JNIEXPORT jint JNICALL FN(setWide)(JNIEnv* env, jobject thiz, jint w, jint h) {
    return playing ? pictureW : UP(setWide)(env, thiz, w, h);
}

/* ---- GbaDs.kt ---- */

JNIEXPORT jboolean JNICALL DS(available)(JNIEnv* env, jobject thiz) {
    pthread_mutex_lock(&coreLock);
    bool ok = ds_library();
    pthread_mutex_unlock(&coreLock);
    return ok ? JNI_TRUE : JNI_FALSE;
}

/* Whether GBA DS has a second screen for the game: the start of its ROM, and the whole ROM's CRC32. */
JNIEXPORT jboolean JNICALL DS(supported)(JNIEnv* env, jobject thiz, jbyteArray rom, jlong crc) {
    uint8_t head[0x200];
    jsize n = (*env)->GetArrayLength(env, rom);
    if (n > (jsize) sizeof(head)) n = sizeof(head);
    (*env)->GetByteArrayRegion(env, rom, 0, n, (jbyte*) head);
    pthread_mutex_lock(&coreLock);
    bool ok = ds_library() && ds.supported(head, (size_t) n, (uint32_t) crc);
    pthread_mutex_unlock(&coreLock);
    return ok ? JNI_TRUE : JNI_FALSE;
}

/* Whether GBA DS runs the loaded game (it may have failed to open it). */
JNIEXPORT jboolean JNICALL DS(playing)(JNIEnv* env, jobject thiz) { return playing ? JNI_TRUE : JNI_FALSE; }

/* The next NativeCore.load is played by GBA DS, from [rom] (it opens its hidden copies from that file); null: not. */
JNIEXPORT void JNICALL DS(arm)(JNIEnv* env, jobject thiz, jstring rom, jstring dir) {
    free(armedRom), armedRom = NULL;
    if (!rom) return;
    const char* r = (*env)->GetStringUTFChars(env, rom, NULL);
    const char* d = (*env)->GetStringUTFChars(env, dir, NULL);
    if (!saveDir) saveDir = strdup(d);   /* (one per app; the core may hold on to it) */
    armedRom = strdup(r);
    (*env)->ReleaseStringUTFChars(env, rom, r);
    (*env)->ReleaseStringUTFChars(env, dir, d);
}

/* Without a second screen the game keeps its whole picture: nothing is moved off it. Taken up at the next frame. */
JNIEXPORT void JNICALL DS(setSecond)(JNIEnv* env, jobject thiz, jboolean on) {
    secondOn = on == JNI_TRUE;
}

/* Where each of [n] output pixels of an image [from] wide, drawn [size] wide at [at], comes from: the left source pixel (-1:
 * outside) and how much of the next one is in it (0..256). Whole source pixels stay sharp; only edges are blended. */
static void axis(int* src, int* mix, int n, int at, int size, int from) {
    double k = (double) size / from;
    for (int i = 0; i < n; ++i) {
        if (i < at || i >= at + size) { src[i] = -1, mix[i] = 0; continue; }
        double left = (i - at) / k, right = (i - at + 1) / k;
        int a = (int) (left + 1e-9), b = (int) (right - 1e-9);
        if (a >= from) a = from - 1;
        if (b >= from) b = from - 1;
        src[i] = a;
        mix[i] = b > a ? (int) ((right - b) / (right - left) * 256 + 0.5) : 0;
    }
}

static inline uint32_t blend(uint32_t a, uint32_t b, int m) {
    uint32_t rb = ((a & 0xFF00FF) * (256 - m) + (b & 0xFF00FF) * m) >> 8 & 0xFF00FF;
    uint32_t g = ((a & 0xFF00) * (256 - m) + (b & 0xFF00) * m) >> 8 & 0xFF00;
    return rb | g | 0xFF000000u;
}

/* The part of GBA DS's second half that is shown, in its pixels: all of it, or a Game Boy's own picture when the game goes over
 * both screens, so that it is as large as the other half and joins it. */
static int cropX, cropY, cropW = HALF_W, cropH = HALF_H;
/* ...and where the last picture was put on the screen. */
static int putX, putY, putW, putH;

/* The picture turned [angle] degrees clockwise about its middle, what comes in from outside in its corner's colour. */
static void turned(uint32_t* px, float angle) {
    static uint32_t from[HALF_W * HALF_H];
    memcpy(from, px, sizeof(from));
    const float c = cosf(angle * (float) (M_PI / 180)), s = sinf(angle * (float) (M_PI / 180));
    for (int y = 0; y < HALF_H; ++y)
        for (int x = 0; x < HALF_W; ++x) {
            float dx = x + 0.5f - HALF_W / 2, dy = y + 0.5f - HALF_H / 2;
            float u = c * dx + s * dy + HALF_W / 2, v = -s * dx + c * dy + HALF_H / 2;
            px[y * HALF_W + x] = u < 0 || v < 0 || u >= HALF_W || v >= HALF_H ? from[0] : from[(int) v * HALF_W + (int) u];
        }
}

/* The second screen into [out], [w] x [h] RGBA: as large as fits, in the middle, black around it; at the top, against the
 * other screen, while the game goes over both. Returns the picture's number, and draws nothing when that is still [seen].
 * Main thread. */
JNIEXPORT jlong JNICALL DS(second)(JNIEnv* env, jobject thiz, jobject out, jint w, jint h, jlong seen) {
    static uint32_t px[HALF_W * HALF_H];
    static int mapW, mapH, mapN, mapTop, *sx, *mx, *sy, *my;
    uint32_t* d = (*env)->GetDirectBufferAddress(env, out);
    if (!d || w < 1 || h < 1 || (*env)->GetDirectBufferCapacity(env, out) < (jlong) w * h * 4) return seen;
    pthread_mutex_lock(&secondLock);
    jlong seq = secondSeq;
    float angle = secondAngle;
    if (seq != seen) memcpy(px, secondPx, sizeof(px));
    pthread_mutex_unlock(&secondLock);
    if (seq == seen) return seen;
    if (angle) turned(px, angle);
    const bool stretched = infoNow & NOW_STRETCHED;
    cropX = cropY = 0, cropW = HALF_W, cropH = HALF_H;
    if (stretched && pictureW && pictureW < FRAME_W) cropW = pictureW * 2, cropH = pictureH * 2, cropX = (HALF_W - cropW) / 2, cropY = (HALF_H - cropH) / 2;
    if (mapW != w || mapH != h || mapN != cropW || mapTop != stretched) {
        free(sx), free(mx), free(sy), free(my);
        sx = malloc(sizeof(int) * w), mx = malloc(sizeof(int) * w), sy = malloc(sizeof(int) * h), my = malloc(sizeof(int) * h);
        if (!sx || !mx || !sy || !my) { mapW = 0; return seen; }
        putW = w, putH = (int) ((int64_t) w * cropH / cropW);
        if (putH > h) putH = h, putW = (int) ((int64_t) h * cropW / cropH);
        putX = (w - putW) / 2, putY = stretched ? 0 : (h - putH) / 2;
        axis(sx, mx, w, putX, putW, cropW);
        axis(sy, my, h, putY, putH, cropH);
        mapW = w, mapH = h, mapN = cropW, mapTop = stretched;
    }
    const uint32_t* src = px + (size_t) cropY * HALF_W + cropX;
    for (int y = 0; y < h; ++y) {
        uint32_t* row = d + (size_t) y * w;
        if (sy[y] < 0) { for (int x = 0; x < w; ++x) row[x] = 0xFF000000u; continue; }
        if (y && sy[y] == sy[y - 1] && !my[y] && !my[y - 1]) { memcpy(row, row - w, (size_t) w * 4); continue; }
        const uint32_t *a = src + (size_t) sy[y] * HALF_W, *b = my[y] ? a + HALF_W : a;
        for (int x = 0; x < w; ++x) {
            int s = sx[x];
            if (s < 0) { row[x] = 0xFF000000u; continue; }
            uint32_t p = mx[x] ? blend(a[s], a[s + 1], mx[x]) : a[s];
            if (my[y]) p = blend(p, mx[x] ? blend(b[s], b[s + 1], mx[x]) : b[s], my[y]);
            row[x] = p;
        }
    }
    return seq;
}

/* A finger on the second screen (main thread): [type] 1 down, 2 moved, 0 up, at [x], [y] of the picture second() drew last. */
JNIEXPORT void JNICALL DS(touch)(JNIEnv* env, jobject thiz, jint type, jfloat x, jfloat y) {
    if (!putW || !putH) return;
    x = ((x - putX) * cropW / putW + cropX) / 2, y = ((y - putY) * cropH / putH + cropY) / 2;
    pthread_mutex_lock(&padLock);
    if (type == 1) ++padNow.touches, padNow.down = true, padNow.x0 = x, padNow.y0 = y;
    if (type == 1 || padNow.down) padNow.x = x, padNow.y = y;
    if (!type) padNow.down = false;
    pthread_mutex_unlock(&padLock);
}

/* The controller beside the GBA's buttons: PAD_* by place, the sticks; the motion sensors (degrees a second, degrees; NaN: none). */
JNIEXPORT void JNICALL DS(pad)(JNIEnv* env, jobject thiz, jint buttons, jfloat lx, jfloat ly, jfloat rx, jfloat ry, jfloat gyro, jfloat lean) {
    pthread_mutex_lock(&padLock);
    padNow.buttons = (uint32_t) buttons;
    padNow.lx = lx, padNow.ly = ly, padNow.rx = rx, padNow.ry = ry;
    padNow.hasGyro = !isnan(gyro), padNow.hasLean = !isnan(lean);
    padNow.gyro = padNow.hasGyro ? gyro : 0, padNow.lean = padNow.hasLean ? lean : 0;
    pthread_mutex_unlock(&padLock);
}

/* The second screen's next page, if it has one to turn to. */
JNIEXPORT void JNICALL DS(turnPage)(JNIEnv* env, jobject thiz) {
    pthread_mutex_lock(&padLock);
    ++padNow.turns;
    pthread_mutex_unlock(&padLock);
}

/* SET_* (pad.h); kept for the games after this one too. */
JNIEXPORT void JNICALL DS(set)(JNIEnv* env, jobject thiz, jint what, jint value) {
    if (what < 0 || what >= SET_COUNT) return;
    pthread_mutex_lock(&padLock);
    settings[what] = value;
    pthread_mutex_unlock(&padLock);
}

/* The sunlight the cartridge's sensor sees, 0 to 10. */
JNIEXPORT void JNICALL DS(setSun)(JNIEnv* env, jobject thiz, jint level) {
    snprintf(sunNow, sizeof(sunNow), "%d", level < 0 ? 0 : level > 10 ? 10 : level);
    optionsChanged = true;
}

/* HAS_* and NOW_* (pad.h), as of the last frame. */
JNIEXPORT jint JNICALL DS(info)(JNIEnv* env, jobject thiz) { return playing ? (jint) infoNow : 0; }

/* How hard the cartridge's motor runs, 0 to 65535. */
JNIEXPORT jint JNICALL DS(rumble)(JNIEnv* env, jobject thiz) { return playing ? rumbleNow : 0; }
