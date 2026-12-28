// Frame and game-tick statistics for the HUD, and the values the app sets for libfnsdl (limits, background, volume,
// live graphics). Ticks: tick.c counts the game's tick function; frames: libfnsdl reports every SwapWindow through
// fn_stat_frame().
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "fn.h"

volatile uint64_t fn_tick_count;

#define FRAMES 256
static float frame_ms[FRAMES];
static double frame_time[FRAMES];
static _Atomic unsigned frame_pos;  // also the total number of frames

static double now_s(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec + t.tv_nsec * 1e-9;
}

// The game's text input (libfnsdl reports SDL_StartTextInput* / SDL_StopTextInput): 1 while the game types.
static volatile int text_wanted;
__attribute__((visibility("default"))) void fn_text_input(int active) { text_wanted = active; }

// Game ticks so far (libfnsdl's performance hint runs only while the game ticks: not while a map loads).
__attribute__((visibility("default"))) uint64_t fn_game_ticks(void) { return fn_tick_count; }

__attribute__((visibility("default"))) void fn_stat_frame(double ms) {
  unsigned i = atomic_fetch_add(&frame_pos, 1) % FRAMES;
  frame_ms[i] = (float)ms;
  frame_time[i] = now_s();
}

// FPS over the last second, UPS over the last call interval (call twice a second).
void fn_stats_read(float *fps, float *ups, float *frames, int n) {
  double t = now_s();
  unsigned pos = atomic_load(&frame_pos);
  int count = 0;
  for (unsigned k = 1; k <= FRAMES && k <= pos; k++) {
    unsigned i = (pos - k) % FRAMES;
    if (t - frame_time[i] > 1.0) break;
    count++;
  }
  *fps = (float)count;
  static double last_t;
  static uint64_t last_ticks;
  uint64_t ticks = fn_tick_count;
  *ups = last_t > 0 && t > last_t ? (float)((ticks - last_ticks) / (t - last_t)) : 0;
  last_t = t;
  last_ticks = ticks;
  for (int k = 0; k < n; k++) frames[n - 1 - k] = k < (int)pos ? frame_ms[(pos - 1 - k) % FRAMES] : 0;
}

#ifdef __ANDROID__
#include <jni.h>
// GameActivity.nativeStats(float[] out): out[0] = FPS, out[1] = UPS,
// out[2..] = frame times in ms, oldest first.
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeStats(JNIEnv *env, jclass cls,
                                                                                          jfloatArray out) {
  (void)cls;
  jsize n = (*env)->GetArrayLength(env, out);
  if (n < 2) return;
  float buf[2 + FRAMES];
  if (n > 2 + FRAMES) n = 2 + FRAMES;
  fn_stats_read(&buf[0], &buf[1], buf + 2, n - 2);
  (*env)->SetFloatArrayRegion(env, out, 0, n, buf);
}
#endif

#ifdef __ANDROID__
// GameActivity.nativeFrames(float[] out): frame times only (for the graph,
// called often; does not touch the UPS window of nativeStats).
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeFrames(JNIEnv *env, jclass cls,
                                                                                           jfloatArray out) {
  (void)cls;
  jsize n = (*env)->GetArrayLength(env, out);
  if (n > FRAMES) n = FRAMES;
  float buf[FRAMES];
  unsigned pos = atomic_load(&frame_pos);
  for (int k = 0; k < n; k++) buf[n - 1 - k] = k < (int)pos ? frame_ms[(pos - 1 - k) % FRAMES] : 0;
  (*env)->SetFloatArrayRegion(env, out, 0, n, buf);
}
#endif

#ifdef __ANDROID__
// GameActivity.nativeCounters(long[] out): out[0] = game ticks, out[1] = frames
// (totals since start; the benchmark takes its own differences).
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeCounters(JNIEnv *env, jclass cls,
                                                                                             jlongArray out) {
  (void)cls;
  jlong v[2] = {(jlong)fn_tick_count, (jlong)atomic_load(&frame_pos)};
  (*env)->SetLongArrayRegion(env, out, 0, 2, v);
}
#endif

#ifdef __ANDROID__
// GameActivity.nativeTextWanted(): whether the game's text input is on (a field has the focus).
__attribute__((visibility("default"))) jint Java_com_factorynative_GameActivity_nativeTextWanted(JNIEnv *env, jclass cls) {
  (void)env;
  (void)cls;
  return text_wanted;
}
#endif

// The FPS limit (gear menu -> Performance; changed while the game runs): libfnsdl waits before each swap so at most
// this many frames a second are drawn; 0 none. Measured in FNative Lab: FPS 30 on a megabase, about a fifth less power
// for the same UPS.
static volatile int fps_limit;
__attribute__((visibility("default"))) int fn_fps_limit(void) {
  static int env = -1;  // FN_FPS_LIMIT=N: the tests in proot
  if (env < 0) {
    const char *e = getenv("FN_FPS_LIMIT");
    env = e ? atoi(e) : 0;
  }
  return fps_limit ? fps_limit : env;
}
#ifdef __ANDROID__
#include <jni.h>
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetFpsLimit(JNIEnv *env, jclass cls, jint n) {
  (void)env;
  (void)cls;
  fps_limit = n > 0 && n < 1000 ? n : 0;
}
#endif

// Frame generation (gear menu -> Performance, live; fnsdl/nvk/nvk_fg.h) and how many frames it has made since the start
static volatile int frame_gen;  // 0 off, else the screen's frames a second
static volatile int effects_still = 1;  // 1: smoke, fire, explosions stay as they are in the frames between; 2: blood and guts too
static atomic_uint generated, shown;
__attribute__((visibility("default"))) int fn_effects_still(void) { return effects_still; }
static volatile int frame_gen_kind;  // 0: the world is drawn anew, 1: its picture moved with the camera, 2: and with what moves in it, 3: 0 and two of 2, 4: 1 and a network on the NPU that finds what moves, 5: 4 and two of 1
__attribute__((visibility("default"))) int fn_frame_gen_kind(void) { return frame_gen_kind; }
__attribute__((visibility("default"))) int fn_frame_gen(void) {
  static int env = -1;  // FN_FRAMEGEN=1: without the app
  if (env < 0) {
    const char *e = getenv("FN_FRAMEGEN");
    env = e ? atoi(e) : 0;
  }
  return frame_gen ? frame_gen : env;
}
__attribute__((visibility("default"))) void fn_stat_generated(void) { atomic_fetch_add(&generated, 1); }
// one frame the screen has really shown, while there is frame generation
__attribute__((visibility("default"))) void fn_stat_shown(void) { atomic_fetch_add(&shown, 1); }
#ifdef __ANDROID__
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetFrameGen(JNIEnv *env, jclass cls, jint hz) {
  (void)env;
  (void)cls;
  frame_gen = hz;
}
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetFrameGenKind(JNIEnv *env, jclass cls, jint kind) {
  (void)env;
  (void)cls;
  frame_gen_kind = kind;
}
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetEffectsStill(JNIEnv *env, jclass cls, jint on) {
  (void)env;
  (void)cls;
  effects_still = on;
}
__attribute__((visibility("default"))) jint Java_com_factorynative_GameActivity_nativeGenerated(JNIEnv *env, jclass cls) {
  (void)env;
  (void)cls;
  return (jint)atomic_load(&generated);
}
__attribute__((visibility("default"))) jint Java_com_factorynative_GameActivity_nativeShown(JNIEnv *env, jclass cls) {
  (void)env;
  (void)cls;
  return (jint)atomic_load(&shown);
}
#endif

// The app in the background (GameActivity pause/resume) and whether the game runs on there ("Работать в фоне"):
// libfnsdl waits in the event poll as SDL did, or keeps the game going (background_live in fnsdl.c).
static volatile int app_background, background_run;
__attribute__((visibility("default"))) int fn_app_background(void) { return app_background; }
__attribute__((visibility("default"))) int fn_background_run(void) { return background_run; }
#ifdef __ANDROID__
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetBackground(JNIEnv *env, jclass cls, jboolean bg,
                                                                                                   jboolean run) {
  (void)env;
  (void)cls;
  background_run = run ? 1 : 0;
  app_background = bg ? 1 : 0;
}
#endif

// The game's sound volume (1 = as the game sets it): NetChat lowers it while the walkie-talkie talks; libfnsdl
// moves the game's audio devices to it step by step (game_audio_live in fnsdl.c).
static volatile float game_volume = 1.0f;
__attribute__((visibility("default"))) float fn_game_volume(void) {
  static int env_read;
  if (!env_read) {  // FN_GAME_VOLUME=0.3: a test without the app (proot)
    env_read = 1;
    const char *e = getenv("FN_GAME_VOLUME");
    if (e) game_volume = (float)atof(e);
  }
  return game_volume;
}
#ifdef __ANDROID__
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetGameVolume(JNIEnv *env, jclass cls, jfloat v) {
  (void)env;
  (void)cls;
  game_volume = v < 0 ? 0 : v > 1 ? 1 : v;
}
#endif

// Live graphics (gear menu "Графика"): render scale (1 = off) and upscaler; libfnsdl applies a new request after a
// swap (graphics_live in fnsdl.c).
static volatile int graphics_seq, graphics_gsr = 1;
static volatile float graphics_scale = 1.0f;
static volatile float surface_over = 1.0f;  // the surface is so many times larger than what is seen of it on the screen
__attribute__((visibility("default"))) float fn_surface_over(void) { return surface_over; }
__attribute__((visibility("default"))) int fn_graphics_seq(void) { return graphics_seq; }
__attribute__((visibility("default"))) float fn_graphics_scale(void) { return graphics_scale; }
__attribute__((visibility("default"))) int fn_graphics_gsr(void) { return graphics_gsr; }
#ifdef __ANDROID__
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetSurfaceOver(JNIEnv *env, jclass cls, jfloat over) {
  (void)env;
  (void)cls;
  surface_over = over;
}
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetRenderScale(JNIEnv *env, jclass cls, jfloat scale,
                                                                                                    jboolean gsr) {
  (void)env;
  (void)cls;
  graphics_scale = scale;
  graphics_gsr = gsr ? 1 : 0;
  graphics_seq++;
}
#endif
