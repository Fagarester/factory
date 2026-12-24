// SDL3 dynamic API entry for Factorio running on bionic.
//
// Factorio's static SDL calls SDL_DYNAPI_entry() of the library named in SDL3_DYNAMIC_API. We fill its jump table
// from the real SDL3 (Android build) and replace only the entries that decide which GL context is created and where
// GL functions come from, plus the frame (frame.c), the events (render scale, background run: background.c), text
// input, rumble and the game's audio devices. Every other SDL call goes straight to SDL3.
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "fn_upscale.h"
#include "fngl.h"
#include "fnsdl.h"
#include "vk/fnvk.h"

typedef Sint32 (*dynapi_entry_fn)(Uint32, void *, Uint32);

jump_table real;

static bool SDLCALL fn_GL_SetAttribute(SDL_GLAttr attr, int value) {
  switch (attr) {
    case SDL_GL_CONTEXT_PROFILE_MASK: value = SDL_GL_CONTEXT_PROFILE_ES; break;
    case SDL_GL_CONTEXT_MAJOR_VERSION: value = 3; break;
    case SDL_GL_CONTEXT_MINOR_VERSION: value = 2; break;
    case SDL_GL_CONTEXT_FLAGS: value &= ~SDL_GL_CONTEXT_FORWARD_COMPATIBLE_FLAG; break;
    default: break;
  }
  return real.SDL_GL_SetAttribute(attr, value);
}

static bool SDLCALL fn_GL_GetAttribute(SDL_GLAttr attr, int *value) {
  bool r = real.SDL_GL_GetAttribute(attr, value);
  if (!r || !value) return r;
  // Report the desktop context the game asked for.
  if (attr == SDL_GL_CONTEXT_PROFILE_MASK) *value = SDL_GL_CONTEXT_PROFILE_CORE;
  int vmaj, vmin;
  fngl_reported_version(&vmaj, &vmin);
  if (attr == SDL_GL_CONTEXT_MAJOR_VERSION) *value = vmaj;
  if (attr == SDL_GL_CONTEXT_MINOR_VERSION) *value = vmin;
  return r;
}

// ---- text input (the game's text fields): libfnative (the app) learns whether the game types now; the app brings
// the keyboard back only then
static void report_text(int active) {
  FNLOG(FNLOG_SDL, "text input %s", active ? "on" : "off");
  if (app.text_input) app.text_input(active);
}
// The game's rumble with keyboard and mouse: the loader lets the game vibrate without an active gamepad
// (loader/vibrate.c), so SDL_RumbleGamepad comes with none. It goes to the app's unseen gamepad "FNative Gamepad"
// (gear menu switch), whose rumble the app plays on the phone's vibrator; nothing when it is not plugged in.
static SDL_Gamepad *fnative_pad(void) {
  static SDL_Gamepad *pad;
  if (pad && real.SDL_GamepadConnected(pad)) return pad;
  if (pad) real.SDL_CloseGamepad(pad);
  pad = NULL;
  int n = 0;
  SDL_JoystickID *ids = real.SDL_GetGamepads(&n);
  for (int i = 0; ids && i < n && !pad; i++) {
    const char *name = real.SDL_GetGamepadNameForID(ids[i]);
    if (name && strstr(name, "FNative")) pad = real.SDL_OpenGamepad(ids[i]);
  }
  real.SDL_free(ids);
  return pad;
}

static bool SDLCALL fn_RumbleGamepad(SDL_Gamepad *g, Uint16 low, Uint16 high, Uint32 ms) {
  if (!g) g = fnative_pad();
  return g ? real.SDL_RumbleGamepad(g, low, high, ms) : false;
}

static bool SDLCALL fn_StartTextInput(SDL_Window *w) {
  report_text(1);
  return real.SDL_StartTextInput(w);
}
static bool SDLCALL fn_StartTextInputWithProperties(SDL_Window *w, SDL_PropertiesID props) {
  report_text(1);
  return real.SDL_StartTextInputWithProperties(w, props);
}
static bool SDLCALL fn_StopTextInput(SDL_Window *w) {
  report_text(0);
  return real.SDL_StopTextInput(w);
}

// Vulkan renderer: the window framebuffer follows the real window size. On Android (vk_android) the window has
// no OpenGL at all: fnvk presents with its own swapchain and the SDL_GL_* context functions are stand-ins.

static void vk_window_size(int *w, int *h) {
  SDL_Window *win = vk_android ? vk_win : real.SDL_GL_GetCurrentWindow();
  if (!win || !real.SDL_GetWindowSizeInPixels(win, w, h)) *w = *h = 0;
  // the real size: vk_window.c applies the render scale (the game renders smaller, the upscale pass scales)
}

static SDL_Window *SDLCALL fn_vk_CreateWindow(const char *t, int w, int h, SDL_WindowFlags f) {
  SDL_Window *win = real.SDL_CreateWindow(t, w, h, f & ~SDL_WINDOW_OPENGL);
  if (win) vk_win = win;
  return win;
}
static SDL_Window *SDLCALL fn_vk_CreateWindowWithProperties(SDL_PropertiesID p) {
  real.SDL_SetBooleanProperty(p, SDL_PROP_WINDOW_CREATE_OPENGL_BOOLEAN, false);
  Sint64 fl = real.SDL_GetNumberProperty(p, SDL_PROP_WINDOW_CREATE_FLAGS_NUMBER, 0);
  if (fl & SDL_WINDOW_OPENGL) real.SDL_SetNumberProperty(p, SDL_PROP_WINDOW_CREATE_FLAGS_NUMBER, fl & ~SDL_WINDOW_OPENGL);
  SDL_Window *win = real.SDL_CreateWindowWithProperties(p);
  if (win) vk_win = win;
  return win;
}
static SDL_GLContext SDLCALL fn_vk_GL_CreateContext(SDL_Window *w) {
  if (w) vk_win = w;
  return (SDL_GLContext)&vk_win;
}
static bool SDLCALL fn_vk_GL_MakeCurrent(SDL_Window *w, SDL_GLContext c) {
  (void)w, (void)c;
  return true;
}
static SDL_Window *SDLCALL fn_vk_GL_GetCurrentWindow(void) { return vk_win; }
static SDL_GLContext SDLCALL fn_vk_GL_GetCurrentContext(void) { return (SDL_GLContext)&vk_win; }
static bool SDLCALL fn_vk_GL_DestroyContext(SDL_GLContext c) {
  (void)c;
  return true;
}
static bool SDLCALL fn_vk_GL_SetSwapInterval(int i) {
  (void)i;
  return true;
}
static bool SDLCALL fn_vk_GL_GetSwapInterval(int *i) {
  if (i) *i = 1;
  return true;
}
static bool SDLCALL fn_vk_GL_LoadLibrary(const char *p) {
  (void)p;
  return true;
}
static void SDLCALL fn_vk_GL_UnloadLibrary(void) {}
static bool SDLCALL fn_vk_GL_ExtensionSupported(const char *e) {
  (void)e;
  return false;
}

static SDL_FunctionPointer SDLCALL fn_GL_GetProcAddress(const char *name) {
  static int vk_ready;
  if (!vk_ready && (vk_ready = 1) && fnvk_active()) fnvk_set_window_size_fn(vk_window_size);
  return (SDL_FunctionPointer)fngl_get_proc(name);
}

// ---- render scale: the game sees a smaller window (fn_upscale.c draws the
// offscreen frame into the real one at SwapWindow)
static float sc(void) { return fn_upscale_factor(); }

static bool SDLCALL fn_GetWindowSizeInPixels(SDL_Window *win, int *w, int *h) {
  bool r = real.SDL_GetWindowSizeInPixels(win, w, h);
  if (r) fn_upscale_size(w, h);
  return r;
}
static bool SDLCALL fn_GetWindowSize(SDL_Window *win, int *w, int *h) {
  bool r = real.SDL_GetWindowSize(win, w, h);
  if (r) fn_upscale_size(w, h);
  return r;
}
static void scale_event(SDL_Event *e) {
  if (!fn_upscale_active()) return;
  float k = sc();
  switch (e->type) {
    case SDL_EVENT_WINDOW_RESIZED:
    case SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED:
      fn_upscale_size(&e->window.data1, &e->window.data2);
      break;
    case SDL_EVENT_MOUSE_MOTION:
      e->motion.x *= k; e->motion.y *= k; e->motion.xrel *= k; e->motion.yrel *= k;
      break;
    case SDL_EVENT_MOUSE_BUTTON_DOWN:
    case SDL_EVENT_MOUSE_BUTTON_UP:
      e->button.x *= k; e->button.y *= k;
      break;
    case SDL_EVENT_MOUSE_WHEEL:
      e->wheel.mouse_x *= k; e->wheel.mouse_y *= k;
      break;
    default: break;
  }
}
/* FN_TEST_MINIMIZE=start:seconds (a test, proot): the game is told its window is minimized from start (seconds after
 * the first poll) for that long, then restored; frames and game ticks per second are logged every 2 s. */
static void test_minimize(void) {
  static int state = -1;
  static double t0, start, len, last;
  static long last_frames;
  static uint64_t last_ticks;
  static volatile uint64_t *counter;
  if (state == -2) return;
  if (state == -1) {
    const char *e = getenv("FN_TEST_MINIMIZE");
    if (!e || sscanf(e, "%lf:%lf", &start, &len) != 2) {
      state = -2;
      return;
    }
    const char *c = getenv("FN_TICK_COUNTER");  // the proot loader's counter (loader/main.c)
    counter = c ? (volatile uint64_t *)strtoull(c, NULL, 16) : NULL;
    t0 = last = fnsdl_now();
    state = 0;
  }
  double t = fnsdl_now() - t0;
  static int focused;
  const char *fa = getenv("FN_TEST_FOCUS_AT");  // proot's offscreen window has no focus: given at that second
  if (!focused && fa && t >= atof(fa)) {
    int n = 0;
    SDL_Window **w = real.SDL_GetWindows(&n);
    if (w && n > 0) {
      SDL_Event ev;
      memset(&ev, 0, sizeof ev);
      ev.type = SDL_EVENT_WINDOW_FOCUS_GAINED;
      ev.window.windowID = real.SDL_GetWindowID(w[0]);
      real.SDL_PushEvent(&ev);
      FNLOG(FNLOG_SDL, "test: focus given at %.0f s", t);
    }
    real.SDL_free(w);
    focused = 1;
  }
  int want = t >= start && t < start + len ? 1 : t >= start + len ? 2 : 0;
  if (want != state) {
    int n = 0;
    SDL_Window **w = real.SDL_GetWindows(&n);
    if (w && n > 0) {
      SDL_Event ev;
      memset(&ev, 0, sizeof ev);
      ev.type = want == 1 ? SDL_EVENT_WINDOW_MINIMIZED : SDL_EVENT_WINDOW_RESTORED;
      ev.window.windowID = real.SDL_GetWindowID(w[0]);
      real.SDL_PushEvent(&ev);
      if (want == 1) {  // as Android: focus goes too
        ev.type = SDL_EVENT_WINDOW_FOCUS_LOST;
        real.SDL_PushEvent(&ev);
      } else {
        ev.type = SDL_EVENT_WINDOW_FOCUS_GAINED;
        real.SDL_PushEvent(&ev);
      }
      FNLOG(FNLOG_SDL, "test: window %s at %.0f s", want == 1 ? "minimized" : "restored", t);
    }
    real.SDL_free(w);
    state = want;
  }
  if (fnsdl_now() - last >= 2 && counter) {
    double d = fnsdl_now() - last;
    uint64_t k = *counter;
    FNLOG(FNLOG_SDL, "test: %s %.1f frames/s, %.1f ticks/s", state == 1 ? "MINIMIZED" : "normal   ",
            (frame_no - last_frames) / d, (k - last_ticks) / d);
    last = fnsdl_now();
    last_frames = frame_no;
    last_ticks = k;
  }
}

// libfnative's work on the game's main thread (the input method switch, loader/inputmethod.c) and the sound volume
static void game_poll(void) {
  test_minimize();
  game_audio_live();
  sound_live();
  if (app.game_poll) app.game_poll();
}

static bool SDLCALL fn_PollEvent(SDL_Event *e) {
  game_poll();
  bool r;
  for (;;) {
    r = bg_on_pbuffer() ? bg_poll(e) : real.SDL_PollEvent(e);
    background_live();
    if (r && e && bg_hide_event(e)) continue;
    break;
  }
  if (r && e) scale_event(e);
  return r;
}
static bool SDLCALL fn_WaitEvent(SDL_Event *e) {
  bool r = real.SDL_WaitEvent(e);
  if (r && e) scale_event(e);
  return r;
}
static bool SDLCALL fn_WaitEventTimeout(SDL_Event *e, Sint32 ms) {
  game_poll();
  bool r = real.SDL_WaitEventTimeout(e, ms);
  background_live();
  if (r && e) scale_event(e);
  return r;
}
static int SDLCALL fn_PeepEvents(SDL_Event *ev, int n, SDL_EventAction action, Uint32 minType, Uint32 maxType) {
  int r = real.SDL_PeepEvents(ev, n, action, minType, maxType);
  if (ev && action != SDL_ADDEVENT)
    for (int i = 0; i < r; i++) scale_event(&ev[i]);
  return r;
}
static SDL_MouseButtonFlags SDLCALL fn_GetMouseState(float *x, float *y) {
  SDL_MouseButtonFlags r = real.SDL_GetMouseState(x, y);
  if (x) *x *= sc();
  if (y) *y *= sc();
  return r;
}
static void SDLCALL fn_WarpMouseInWindow(SDL_Window *win, float x, float y) {
  real.SDL_WarpMouseInWindow(win, x / sc(), y / sc());
}
static void upscale_begin(void) {
  SDL_Window *win = real.SDL_GL_GetCurrentWindow();
  int w = 0, h = 0;
  if (win && real.SDL_GetWindowSizeInPixels(win, &w, &h) && w > 0 && h > 0) fn_upscale_begin(w, h);
}
static SDL_GLContext SDLCALL fn_GL_CreateContext(SDL_Window *win) {
  SDL_GLContext c = real.SDL_GL_CreateContext(win);
  if (c) upscale_begin();
  return c;
}
static bool SDLCALL fn_GL_MakeCurrent(SDL_Window *win, SDL_GLContext ctx) {
  bool r = real.SDL_GL_MakeCurrent(win, ctx);
  if (r && win && ctx) upscale_begin();
  return r;
}

static void *real_get_proc(const char *name) { return (void *)real.SDL_GL_GetProcAddress(name); }

#define OVERRIDE(field, fn)                                                   \
  do {                                                                        \
    if (offsetof(jump_table, field) + sizeof(void *) <= tablesize)            \
      ((jump_table *)table)->field = fn;                                      \
  } while (0)


SDL_DECLSPEC Sint32 SDLCALL SDL_DYNAPI_entry(Uint32 apiver, void *table, Uint32 tablesize) {
  app_init();
  const char *path = getenv("FN_SDL_LIBRARY");
  if (!path) path = "libSDL3.so";
  void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
  if (!h) {
    FNLOG(FNLOG_SDL, "dlopen %s: %s", path, dlerror());
    return -1;
  }
  // Desktop builds export SDL_DYNAPI_entry; the Android build has dynapi
  // compiled out, so there the table is filled from the exported functions.
  dynapi_entry_fn entry = (dynapi_entry_fn)dlsym(h, "SDL_DYNAPI_entry");
  if (entry && !getenv("FNSDL_NO_ENTRY")) {  // FNSDL_NO_ENTRY: test the Android path
    if (entry(apiver, &real, sizeof real) < 0) return -1;
  } else {
    int missing = 0;
#define SDL_DYNAPI_PROC(rc, fn, params, args, ret) \
    if (!(real.fn = (rc(SDLCALL *) params)dlsym(h, #fn))) missing++;
#include "dynapi/SDL_dynapi_procs.h"
#undef SDL_DYNAPI_PROC
    FNLOG(FNLOG_SDL, "table filled by dlsym, %d functions not exported", missing);
  }
  if (tablesize > sizeof real) {
    FNLOG(FNLOG_SDL, "game table %u bytes > ours %zu", tablesize, sizeof real);
    return -1;
  }
  memcpy(table, &real, tablesize);
  if (!strcmp(real.SDL_GetPlatform(), "Android") || getenv("FN_TEST_BACKGROUND")) {
    setenv("SDL_ANDROID_BLOCK_ON_PAUSE", "0", 1);  // background_live waits instead (or lets the game run on)
    bg_block_set = 1;
  }
  fngl_init(real_get_proc);
  OVERRIDE(SDL_GL_SetAttribute, fn_GL_SetAttribute);
  OVERRIDE(SDL_GL_GetAttribute, fn_GL_GetAttribute);
  OVERRIDE(SDL_GL_GetProcAddress, fn_GL_GetProcAddress);
  OVERRIDE(SDL_GL_SwapWindow, fn_GL_SwapWindow);  // frame.c
  OVERRIDE(SDL_StartTextInput, fn_StartTextInput);
  OVERRIDE(SDL_StartTextInputWithProperties, fn_StartTextInputWithProperties);
  OVERRIDE(SDL_StopTextInput, fn_StopTextInput);
  OVERRIDE(SDL_RumbleGamepad, fn_RumbleGamepad);
  OVERRIDE(SDL_OpenAudioDevice, fn_OpenAudioDevice);
  OVERRIDE(SDL_OpenAudioDeviceStream, fn_OpenAudioDeviceStream);
  if (sound_known()) {  // sound.c
    OVERRIDE(SDL_CreateAudioStream, fn_CreateAudioStream);
    OVERRIDE(SDL_GetAudioStreamAvailable, fn_GetAudioStreamAvailable);
    OVERRIDE(SDL_GetAudioStreamData, fn_GetAudioStreamData);
  }
  // the event functions: scaling, the trace, and libfnative's main-thread work (game_poll)
  OVERRIDE(SDL_PollEvent, fn_PollEvent);
  OVERRIDE(SDL_WaitEvent, fn_WaitEvent);
  OVERRIDE(SDL_WaitEventTimeout, fn_WaitEventTimeout);
  OVERRIDE(SDL_PeepEvents, fn_PeepEvents);
  if (fnvk_active() && !strcmp(real.SDL_GetPlatform(), "Android")) {
    vk_android = 1;
    fnvk_set_window_size_fn(vk_window_size);
    OVERRIDE(SDL_CreateWindow, fn_vk_CreateWindow);
    OVERRIDE(SDL_CreateWindowWithProperties, fn_vk_CreateWindowWithProperties);
    OVERRIDE(SDL_GL_CreateContext, fn_vk_GL_CreateContext);
    OVERRIDE(SDL_GL_MakeCurrent, fn_vk_GL_MakeCurrent);
    OVERRIDE(SDL_GL_GetCurrentWindow, fn_vk_GL_GetCurrentWindow);
    OVERRIDE(SDL_GL_GetCurrentContext, fn_vk_GL_GetCurrentContext);
    OVERRIDE(SDL_GL_DestroyContext, fn_vk_GL_DestroyContext);
    OVERRIDE(SDL_GL_SetSwapInterval, fn_vk_GL_SetSwapInterval);
    OVERRIDE(SDL_GL_GetSwapInterval, fn_vk_GL_GetSwapInterval);
    OVERRIDE(SDL_GL_LoadLibrary, fn_vk_GL_LoadLibrary);
    OVERRIDE(SDL_GL_UnloadLibrary, fn_vk_GL_UnloadLibrary);
    OVERRIDE(SDL_GL_ExtensionSupported, fn_vk_GL_ExtensionSupported);
    FNLOG(FNLOG_SDL, "Vulkan renderer: window without OpenGL, own swapchain");
  }
  {
    // always, both renderers: the render scale can be switched on while the game runs (at 100 % these change
    // nothing). Vulkan had them only with a render scale from the start: switched on later, the game kept the full
    // window size and drew it into the smaller image — bigger, held at the bottom-left corner (2026-12-16).
    OVERRIDE(SDL_GetWindowSizeInPixels, fn_GetWindowSizeInPixels);
    OVERRIDE(SDL_GetWindowSize, fn_GetWindowSize);
    OVERRIDE(SDL_GetMouseState, fn_GetMouseState);
    OVERRIDE(SDL_WarpMouseInWindow, fn_WarpMouseInWindow);
    if (!fnvk_active()) {  // the GL upscaler
      OVERRIDE(SDL_GL_CreateContext, fn_GL_CreateContext);
      OVERRIDE(SDL_GL_MakeCurrent, fn_GL_MakeCurrent);
    }
  }
  FNLOG(FNLOG_SDL, "SDL %s jump table: game %u bytes, ours %zu bytes", path, tablesize,
          sizeof(jump_table));
  return 0;
}
