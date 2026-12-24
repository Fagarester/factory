// The game's sound and running in the background.
//
// Sound: the game's sound quieter while the walkie-talkie talks (NetChat: libfnative's fn_game_volume, 1 = as set in
// the game). The game's playback devices are noted when opened; their SDL gain follows the target in small steps on
// each event poll (~0.25 s from 1 to 0.3 at 60 FPS). The walkie-talkie plays on its own AudioTrack: not affected.
//
// Background ("Производительность" -> "Работать в фоне"; libfnative's fn_app_background / fn_background_run, set by
// GameActivity on pause/resume). SDL is told not to block on pause (SDL_ANDROID_BLOCK_ON_PAUSE=0 in SDL_DYNAPI_entry,
// both renderers); we do it ourselves when the setting is off — the main thread waits as SDL did. With it on, the
// game goes on: SDL lets the GL context go (its window surface is gone), so the context is made current again on a
// small pbuffer (or none), the game keeps drawing there and SwapWindow only paces it to 30 FPS. The game's sound is
// paused in the background either way; SDL's own resume makes the window surface current again.
// Vulkan has no context to lose: the swapchain and its surface go before Android takes the window, the frames are drawn
// into the renderer's own window image and not presented; the new window gets a new swapchain. Whether SDL is paused is
// told by its events.
#include <EGL/egl.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "fnsdl.h"
#include "vk/fnvk.h"

#define sdllog(...) FNLOG(FNLOG_SDL, __VA_ARGS__)

// ---------------------------------------------------------------- the game's audio devices
#define GAME_AUDIO_MAX 8
static SDL_AudioDeviceID game_audio[GAME_AUDIO_MAX];
static int game_audio_n;
static float game_gain = 1.0f;

static void note_game_audio(SDL_AudioDeviceID requested, SDL_AudioDeviceID id) {
  if (!id || requested == SDL_AUDIO_DEVICE_DEFAULT_RECORDING) return;
  for (int i = 0; i < game_audio_n; i++)
    if (game_audio[i] == id) return;
  if (game_audio_n < GAME_AUDIO_MAX) game_audio[game_audio_n++] = id;
  else game_audio[GAME_AUDIO_MAX - 1] = id;
  FNLOG(FNLOG_AUDIO, "game audio device %u", (unsigned)id);
  if (game_gain < 0.999f) real.SDL_SetAudioDeviceGain(id, game_gain);
}

SDL_AudioDeviceID SDLCALL fn_OpenAudioDevice(SDL_AudioDeviceID devid, const SDL_AudioSpec *spec) {
  SDL_AudioDeviceID id = real.SDL_OpenAudioDevice(devid, spec);
  if (spec)
    FNLOG(FNLOG_AUDIO, "open device %u: format 0x%x, %d channels, %d Hz -> %u", (unsigned)devid, spec->format,
          spec->channels, spec->freq, (unsigned)id);
  note_game_audio(devid, id);
  return id;
}

SDL_AudioStream *SDLCALL fn_OpenAudioDeviceStream(SDL_AudioDeviceID devid, const SDL_AudioSpec *spec,
                                                  SDL_AudioStreamCallback cb, void *ud) {
  SDL_AudioStream *st = real.SDL_OpenAudioDeviceStream(devid, spec, cb, ud);
  FNLOG(FNLOG_AUDIO, "open stream on device %u: %s", (unsigned)devid, st ? "ok" : real.SDL_GetError());
  if (st) note_game_audio(devid, real.SDL_GetAudioStreamDevice(st));
  return st;
}

void game_audio_live(void) {
  if (!app.game_volume || !game_audio_n) return;
  float t = app.game_volume(), g = game_gain;
  if (t == g) return;
  g = t > g ? (g + 0.05f > t ? t : g + 0.05f) : (g - 0.05f < t ? t : g - 0.05f);
  game_gain = g;
  int ok = 0;
  for (int i = 0; i < game_audio_n; i++) ok += real.SDL_SetAudioDeviceGain(game_audio[i], g);
  if (g == t) FNLOG(FNLOG_AUDIO, "game audio gain %.2f on %d of %d devices", g, ok, game_audio_n);
}

// ---------------------------------------------------------------- background run
int bg_block_set;
static int bg_audio_paused, bg_gl;
static int bg_vk, sdl_paused;  // Vulkan: running on without the window; between SDL's pause and its resume
static EGLDisplay bg_dpy = EGL_NO_DISPLAY;
static EGLContext bg_ctx = EGL_NO_CONTEXT;
static EGLSurface bg_surf = EGL_NO_SURFACE;
static struct {
  EGLContext (*GetCurrentContext)(void);
  EGLDisplay (*GetCurrentDisplay)(void);
  EGLSurface (*GetCurrentSurface)(EGLint);
  EGLBoolean (*MakeCurrent)(EGLDisplay, EGLSurface, EGLSurface, EGLContext);
  EGLBoolean (*QueryContext)(EGLDisplay, EGLContext, EGLint, EGLint *);
  EGLBoolean (*ChooseConfig)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *);
  EGLSurface (*CreatePbufferSurface)(EGLDisplay, EGLConfig, const EGLint *);
} egl;

// SDL's pause and resume as it does them (Vulkan)
static bool SDLCALL watch(void *user, SDL_Event *e) {
  if (e->type == SDL_EVENT_DID_ENTER_BACKGROUND) sdl_paused = 1;
  if (e->type == SDL_EVENT_DID_ENTER_FOREGROUND) sdl_paused = 0;
  return true;
}

// everything the background run needs: the app's state and EGL (looked up once)
static int bg_ready(void) {
  static int tried, ok;
  if (tried) return ok;
  tried = 1;
  if (fnvk_active()) {
    ok = app.app_background && app.background_run;
    if (ok) real.SDL_AddEventWatch(watch, NULL);
    return ok;
  }
  void *e = dlopen("libEGL.so", RTLD_NOW);
  if (e) {
    egl.GetCurrentContext = (EGLContext (*)(void))dlsym(e, "eglGetCurrentContext");
    egl.GetCurrentDisplay = (EGLDisplay (*)(void))dlsym(e, "eglGetCurrentDisplay");
    egl.GetCurrentSurface = (EGLSurface (*)(EGLint))dlsym(e, "eglGetCurrentSurface");
    egl.MakeCurrent = (EGLBoolean (*)(EGLDisplay, EGLSurface, EGLSurface, EGLContext))dlsym(e, "eglMakeCurrent");
    egl.QueryContext = (EGLBoolean (*)(EGLDisplay, EGLContext, EGLint, EGLint *))dlsym(e, "eglQueryContext");
    egl.ChooseConfig = (EGLBoolean (*)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *))dlsym(e, "eglChooseConfig");
    egl.CreatePbufferSurface = (EGLSurface (*)(EGLDisplay, EGLConfig, const EGLint *))dlsym(e, "eglCreatePbufferSurface");
  }
  ok = app.app_background && app.background_run && egl.GetCurrentContext && egl.GetCurrentDisplay &&
       egl.GetCurrentSurface && egl.MakeCurrent && egl.QueryContext && egl.ChooseConfig && egl.CreatePbufferSurface;
  return ok;
}

static int active(void) { return bg_block_set && bg_ready(); }

/* The game's context, noted at each swap while the window shows: made current again in the background. */
void bg_note_context(void) {
  if (!active() || bg_gl || fnvk_active()) return;
  EGLContext c = egl.GetCurrentContext();
  if (c != EGL_NO_CONTEXT) {
    bg_ctx = c;
    bg_dpy = egl.GetCurrentDisplay();
  }
}

static void bg_pause_audio(int pause) {
  if (pause == bg_audio_paused) return;
  bg_audio_paused = pause;
  for (int i = 0; i < game_audio_n; i++) {
    if (pause) real.SDL_PauseAudioDevice(game_audio[i]);
    else real.SDL_ResumeAudioDevice(game_audio[i]);
  }
  FNLOG(FNLOG_AUDIO, "game audio %s (background)", pause ? "paused" : "resumed");
}

/* SDL gave the context up (its pause) and has not taken it back (its resume needs the window surface and focus,
 * which come after the activity's onResume). */
static int context_gone(void) {
  if (fnvk_active()) return sdl_paused;
  return bg_ctx != EGL_NO_CONTEXT && egl.GetCurrentContext() == EGL_NO_CONTEXT;
}

static void keep_running(void) {
  if (fnvk_active()) {
    if (bg_vk || (!sdl_paused && !app.app_background())) return;
    bg_vk = 1;
    fnvk_drop_window();
    sdllog("background: running, Vulkan without a window");
    return;
  }
  if (!context_gone()) return;  // SDL holds it (the window) or it is on the pbuffer already
  if (bg_surf == EGL_NO_SURFACE) {
    EGLint id = 0, n = 0;
    EGLConfig cfg;
    egl.QueryContext(bg_dpy, bg_ctx, EGL_CONFIG_ID, &id);
    EGLint want[] = {EGL_CONFIG_ID, id, EGL_NONE}, size[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
    if (egl.ChooseConfig(bg_dpy, want, &cfg, 1, &n) && n == 1) bg_surf = egl.CreatePbufferSurface(bg_dpy, cfg, size);
  }
  // no pbuffer for the window's config: no surface at all (EGL_KHR_surfaceless_context); framebuffer 0 then draws nothing
  if (egl.MakeCurrent(bg_dpy, bg_surf, bg_surf, bg_ctx)) {
    bg_gl = 1;
    sdllog("background: running, context on %s", bg_surf != EGL_NO_SURFACE ? "a pbuffer" : "no surface");
  } else {
    sdllog("background: the context cannot be made current");
  }
}

/* FN_TEST_BACKGROUND=start:seconds[:0] (a test, proot): the app is in the background from start for that long, with the
 * setting on (:0 off), and SDL tells its pause and resume; frames and ticks per second are logged every 2 s. */
static double test_from, test_to;
static int test_run = 1;
static double test_time(void) {
  static double t0;
  if (!t0) t0 = fnsdl_now();
  return fnsdl_now() - t0;
}
static int test_background(void) { return test_time() >= test_from && test_time() < test_to; }
static int test_background_run(void) { return test_run; }
static void test_live(void) {
  static int state = -1, told;
  static double last;
  static long frames;
  static uint64_t ticks;
  if (state == -2) return;
  if (state == -1) {
    const char *e = getenv("FN_TEST_BACKGROUND");
    double len = 0;
    if (!e || sscanf(e, "%lf:%lf:%d", &test_from, &len, &test_run) < 2) {
      state = -2;
      return;
    }
    state = 0;
    test_to = test_from + len;
    app.app_background = test_background;
    app.background_run = test_background_run;
  }
  frames++;
  if (told != test_background()) {
    told = !told;
    SDL_Event e = {.type = told ? SDL_EVENT_DID_ENTER_BACKGROUND : SDL_EVENT_DID_ENTER_FOREGROUND};
    real.SDL_PushEvent(&e);
  }
  double t = test_time();
  uint64_t k = app.game_ticks ? app.game_ticks() : 0;
  if (t - last < 2) return;
  if (last) sdllog("test: %s %.1f polls/s, %.1f ticks/s", told ? "BACKGROUND" : "window    ", frames / (t - last), (double)(k - ticks) / (t - last));
  last = t, frames = 0, ticks = k;
}

void background_live(void) {
  test_live();
  if (!active()) return;
  int bg = app.app_background();
  bg_pause_audio(bg);
  if (app.background_run()) {
    // whenever SDL has let the context go (its pause), it goes on the pbuffer — also when the app is already back
    // but SDL's resume has not come yet (quick back-and-forth: SDL needs the surface and focus first)
    keep_running();
    return;
  }
  if (!bg && !context_gone()) return;
  // as SDL's own pause: the main thread waits until the app is back AND SDL has the context again (SDL_PumpEvents
  // waits up to 100 ms for Android's lifecycle events, so SDL's pause and resume run from here)
  sdllog("background: paused");
  if (fnvk_active()) fnvk_drop_window();
  while ((app.app_background() || context_gone()) && !app.background_run() && !real.SDL_HasEvent(SDL_EVENT_QUIT)) {
    real.SDL_PumpEvents();
    test_live();
    real.SDL_Delay(5);  // SDL itself may not be paused yet: its pump does not wait then
  }
  sdllog("background: back");
  bg_pause_audio(app.app_background());
  if (app.background_run() && app.app_background()) keep_running();  // the setting was switched on meanwhile
}

/* The game's context is on our pbuffer now (not the window's surface); Vulkan: it draws without the window. */
int bg_on_pbuffer(void) {
  if (bg_vk) {
    if (sdl_paused || app.app_background()) return 1;
    bg_vk = 0;  // the next swap takes the window SDL has now
    sdllog("background: window back");
    return 0;
  }
  if (!bg_gl) return 0;
  if (egl.GetCurrentContext() == bg_ctx && egl.GetCurrentSurface(EGL_DRAW) == bg_surf) return 1;
  bg_gl = 0;  // SDL's resume made the window surface current again (or let the context go: made current again)
  sdllog("background: window back");
  return 0;
}

/* SwapWindow in the background: nothing to show; the frame is paced to 30 FPS. Factorio does only 1-2 ticks a frame
 * (0.177 at ~5 FPS: 4.8 ticks/s); at 30 FPS it keeps 60 UPS (the FPS limit of "Производительность", measured). */
int background_swap(void) {
  if (active() && app.background_run()) keep_running();  // SDL's pause came in a call other than ours
  if (!bg_on_pbuffer()) return 0;
  if (bg_vk) {  // the frame has to end all the same
    fnvk_set_native_window(NULL);
    fnvk_swap();
  }
  static double next;
  double now = fnsdl_now();
  if (next < now - 1.0 / 30) next = now;
  next += 1.0 / 30;
  fnsdl_sleep_until(next);
  return 1;
}

/* Running on in the background: SDL_PollEvent would wait up to 100 ms for Android's lifecycle each call while SDL
 * is paused (the game polls every frame: the main loop crawled — 0.177 log: 4.8 game ticks/s). The queue is read
 * without waiting; Android's events are pumped every 2 s in the background (a swipe away = SDL's quit; 100 ms each) and
 * every 200 ms once the app is back (SDL's resume comes then). */
bool bg_poll(SDL_Event *e) {
  static double last_pump;
  double t = fnsdl_now();
  if (t - last_pump >= (app.app_background() ? 2.0 : 0.2)) {
    last_pump = t;
    real.SDL_PumpEvents();
  }
  SDL_Event tmp;
  return real.SDL_PeepEvents(e ? e : &tmp, 1, e ? SDL_GETEVENT : SDL_PEEKEVENT, SDL_EVENT_FIRST, SDL_EVENT_LAST) > 0;
}

/* Running on in the background, the game is not told it is minimized or in the background (it might hold back).
 * FN_BG_MINIMIZE=1 (env.txt, an experiment): the game is told it is minimized — it then draws nothing itself (proot: 0
 * frames/s on a map, 60 in the menu). */
int bg_hide_event(const SDL_Event *e) {
  if (!active() || !app.background_run() || !app.app_background()) return 0;
  static int minimize = -1;
  if (minimize < 0) {
    const char *m = getenv("FN_BG_MINIMIZE");
    minimize = m && *m == '1';
  }
  if (minimize && (e->type == SDL_EVENT_WINDOW_MINIMIZED || e->type == SDL_EVENT_WINDOW_HIDDEN)) return 0;
  switch (e->type) {
    case SDL_EVENT_WINDOW_MINIMIZED:
    case SDL_EVENT_WINDOW_HIDDEN:
    case SDL_EVENT_WINDOW_OCCLUDED:
    case SDL_EVENT_WINDOW_FOCUS_LOST:
    case SDL_EVENT_WILL_ENTER_BACKGROUND:
    case SDL_EVENT_DID_ENTER_BACKGROUND:
      return 1;
    default:
      return 0;
  }
}
