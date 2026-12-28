// The end of each game frame (SDL_GL_SwapWindow): render scale pass, test screenshots, the FPS limit, the GPU
// queue limit, the CPU performance hint (ADPF), live graphics changes, frame times for the HUD and the "frame" log.
#include <EGL/egl.h>
#include <GLES3/gl32.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "fngl.h"
#include "fngl_fast.h"
#include "fngl_mem.h"
#include "tex/astc.h"
#include <zlib.h>

#include "fn_upscale.h"
#include "fngl_prof.h"
#include "fnsdl.h"
#include "vk/fnvk.h"

long frame_no;
SDL_Window *vk_win;
int vk_android;

double fnsdl_now(void) {
  struct timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return ts.tv_sec + ts.tv_nsec * 1e-9;
}

void fnsdl_sleep_until(double t) {
  double d = t - fnsdl_now();
  if (d <= 0) return;
  struct timespec ts = {(time_t)d, (long)((d - (time_t)d) * 1e9)};
  while (nanosleep(&ts, &ts) == -1 && errno == EINTR) {}
}

// ---------------------------------------------------------------- test screenshots
// FN_SHOT=/path/prefix with FN_SHOT_FRAMES=100,300 (frame numbers) or FN_SHOT_EVERY=<seconds> (proot tests)
static void write_png(const char *path, int w, int h, const unsigned char *rgba) {
  size_t raw_len = (size_t)(w * 4 + 1) * h;
  unsigned char *raw = malloc(raw_len);
  uLongf zlen = compressBound(raw_len);
  unsigned char *z = malloc(zlen);
  FILE *f = raw && z ? fopen(path, "wb") : NULL;
  if (!f) {
    free(raw);
    free(z);
    return;
  }
  for (int y = 0; y < h; y++) {  // flip: GL origin is bottom-left
    raw[(size_t)y * (w * 4 + 1)] = 0;
    memcpy(raw + (size_t)y * (w * 4 + 1) + 1, rgba + (size_t)(h - 1 - y) * w * 4, (size_t)w * 4);
  }
  compress2(z, &zlen, raw, raw_len, 6);
  static const unsigned char sig[8] = {137, 80, 78, 71, 13, 10, 26, 10};
  fwrite(sig, 1, 8, f);
  unsigned char ihdr[13] = {(unsigned char)(w >> 24), (unsigned char)(w >> 16), (unsigned char)(w >> 8), (unsigned char)w,
                            (unsigned char)(h >> 24), (unsigned char)(h >> 16), (unsigned char)(h >> 8), (unsigned char)h,
                            8, 6, 0, 0, 0};
  struct {
    const char *type;
    const unsigned char *data;
    uLong len;
  } chunks[] = {{"IHDR", ihdr, 13}, {"IDAT", z, zlen}, {"IEND", NULL, 0}};
  for (int i = 0; i < 3; i++) {
    unsigned char len[4] = {(unsigned char)(chunks[i].len >> 24), (unsigned char)(chunks[i].len >> 16),
                            (unsigned char)(chunks[i].len >> 8), (unsigned char)chunks[i].len};
    fwrite(len, 1, 4, f);
    fwrite(chunks[i].type, 1, 4, f);
    if (chunks[i].len) fwrite(chunks[i].data, 1, chunks[i].len, f);
    uLong crc = crc32(0, (const Bytef *)chunks[i].type, 4);
    if (chunks[i].len) crc = crc32(crc, chunks[i].data, chunks[i].len);
    unsigned char c[4] = {(unsigned char)(crc >> 24), (unsigned char)(crc >> 16), (unsigned char)(crc >> 8), (unsigned char)crc};
    fwrite(c, 1, 4, f);
  }
  fclose(f);
  free(raw);
  free(z);
}

static struct {
  int read;
  const char *prefix;
  char frames[260];  // ",100,300,"
  double every, next;
} shot;

static int shot_due(void) {
  if (!shot.read) {
    shot.read = 1;
    shot.prefix = getenv("FN_SHOT");
    const char *f = getenv("FN_SHOT_FRAMES"), *e = getenv("FN_SHOT_EVERY");
    if (f) snprintf(shot.frames, sizeof shot.frames, ",%s,", f);
    shot.every = e ? atof(e) : 0;
  }
  if (!shot.prefix) return 0;
  if (shot.frames[0]) {
    char key[32];
    snprintf(key, sizeof key, ",%ld,", frame_no);
    if (strstr(shot.frames, key)) return 1;
  }
  if (shot.every > 0) {
    double t = fnsdl_now();
    if (!shot.next) shot.next = t + shot.every;
    if (t >= shot.next) {
      shot.next = t + shot.every;
      return 1;
    }
  }
  return 0;
}

static void take_shot(SDL_Window *win, int vulkan) {
  int w = 0, h = 0;
  real.SDL_GetWindowSizeInPixels(win, &w, &h);
  if (w <= 0 || h <= 0) return;
  unsigned char *px = malloc((size_t)w * h * 4);
  if (!px) return;
  int ok = 1;
  if (vulkan) {
    ok = fnvk_read_window(w, h, px);
  } else {
    GLint fbo;
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &fbo);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
    glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, px);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)fbo);
  }
  if (ok) {
    char path[512];
    snprintf(path, sizeof path, "%s-%ld.png", shot.prefix, frame_no);
    write_png(path, w, h, px);
    FNLOG(FNLOG_SDL, "screenshot %s (%dx%d%s)", path, w, h, vulkan ? ", Vulkan" : "");
  }
  free(px);
}

// ---------------------------------------------------------------- GPU queue limit (OpenGL ES)
// The game streams vertices with GL_MAP_UNSYNCHRONIZED_BIT and no fences: it relies on the driver not letting the
// CPU run frames ahead (desktop behaviour). Android queues more frames, so data of frames still on the GPU got
// overwritten (wrong atlas on sprites under load). Wait for the GPU here. FN_FRAMES_IN_FLIGHT: frames the CPU may be
// ahead (default 2, 0 = off).
static void limit_frames_in_flight(void) {
  static GLsync fences[8];
  static unsigned idx;
  static int n = -1;
  if (n < 0) {
    const char *e = getenv("FN_FRAMES_IN_FLIGHT");
    n = e ? atoi(e) : 2;
    if (n > 7) n = 7;
    if (n < 0) n = 0;
    FNLOG(FNLOG_FRAME, "frames in flight: %d", n);
  }
  if (n == 0) return;
  fences[idx % 8] = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
  GLsync old = fences[(idx + 8 - n) % 8];
  if (idx >= (unsigned)n && old) {
    glClientWaitSync(old, GL_SYNC_FLUSH_COMMANDS_BIT, 1000000000ull);
    glDeleteSync(old);
    fences[(idx + 8 - n) % 8] = NULL;
  }
  idx++;
}

// ---------------------------------------------------------------- ADPF performance hint (Android 13+)
// Tells the CPU governor the frame target (60 fps) and the real work time of every frame, so CPU clocks go up when
// frames are late and down when there is headroom. FN_ADPF=0 disables, FN_ADPF_FPS sets the target. Threads: the
// render thread plus the busiest game threads, re-selected every 10 s.
// The session runs only while the game ticks: while a map loads (one thread, minutes, no ticks) the reported frame
// work is the loading screen's ~2 ms, and the governor then kept the loading thread on the small cores at low clocks
// (9300+, 2026-11-24: level.dat 66 s with the hint, 32 s without; in play the hint gave 46 FPS against 30). Started
// after 3 s of ticks, closed after 1 s without. Without the loader's tick count: after 300 frames.
static struct {
  int state;  // 0 not running, 1 running, -1 off / unavailable
  void *session;
  int64_t target;
  void *(*get_manager)(void);
  void *(*create)(void *, const int32_t *, size_t, int64_t);
  int (*report)(void *, int64_t);
  int (*set_threads)(void *, const pid_t *, size_t);
  void (*close)(void *);
} adpf;

static long thread_cpu_ticks(pid_t tid) {
  char path[64], buf[512];
  snprintf(path, sizeof path, "/proc/self/task/%d/stat", tid);
  FILE *f = fopen(path, "r");
  if (!f) return 0;
  size_t n = fread(buf, 1, sizeof buf - 1, f);
  fclose(f);
  buf[n] = 0;
  char *p = strrchr(buf, ')');
  if (!p) return 0;
  unsigned long ut = 0, st = 0;
  // fields after ")": state(3) ... utime(14) stime(15)
  if (sscanf(p + 2, "%*c %*d %*d %*d %*d %*d %*u %*u %*u %*u %*u %lu %lu", &ut, &st) != 2) return 0;
  return (long)(ut + st);
}

static int thread_named(pid_t tid, const char *name) {
  char path[64], buf[32] = {0};
  snprintf(path, sizeof path, "/proc/self/task/%d/comm", tid);
  FILE *f = fopen(path, "r");
  if (!f) return 0;
  size_t n = fread(buf, 1, sizeof buf - 1, f);
  fclose(f);
  buf[n] = 0;
  if (n && buf[n - 1] == '\n') buf[n - 1] = 0;
  return !strcmp(buf, name);
}

// Render thread first, the game's update thread ("GameUpdate") always, then the threads busiest SINCE THE LAST
// PICK (up to 8 in all). By the CPU time since the start (before 2026-12-12) the sprite loader threads, busy for
// minutes while a megabase's atlases were made, filled the list and the update thread made later was left out: its
// core stayed at 0.5-1.7 GHz (Mali phone, 9300+: 32 FPS with the hint "on"; the hint gave 46 there on 2026-11-24).
#define PICK_MAX 128
static struct {
  pid_t tid;
  long t;
} last_pick[PICK_MAX];
static size_t last_pick_n;

static size_t pick_threads(pid_t *out) {
  pid_t self = gettid(), update = 0;
  struct {
    pid_t tid;
    long dt;
  } top[7] = {{0}};
  size_t now_n = 0;
  static struct {
    pid_t tid;
    long t;
  } now[PICK_MAX];
  DIR *d = opendir("/proc/self/task");
  if (d) {
    struct dirent *e;
    while ((e = readdir(d))) {
      pid_t tid = atoi(e->d_name);
      if (tid <= 0 || tid == self) continue;
      long t = thread_cpu_ticks(tid), before = 0;
      for (size_t i = 0; i < last_pick_n; i++)
        if (last_pick[i].tid == tid) before = last_pick[i].t;
      if (now_n < PICK_MAX) {
        now[now_n].tid = tid;
        now[now_n++].t = t;
      }
      if (!update && thread_named(tid, "GameUpdate")) {
        update = tid;
        continue;
      }
      long dt = t - before;  // since the last pick (a new thread: all its time, which is recent)
      for (int i = 0; i < 7; i++)
        if (dt > top[i].dt) {
          memmove(&top[i + 1], &top[i], sizeof top[0] * (6 - i));
          top[i].tid = tid;
          top[i].dt = dt;
          break;
        }
    }
    closedir(d);
  }
  memcpy(last_pick, now, sizeof now[0] * now_n);
  last_pick_n = now_n;
  size_t n = 0;
  out[n++] = self;
  if (update) out[n++] = update;
  for (int i = 0; i < 7 && n < 8; i++)
    if (top[i].tid && top[i].dt > 0) out[n++] = top[i].tid;
  char list[160] = "";
  for (size_t i = 0; i < n; i++) snprintf(list + strlen(list), sizeof list - strlen(list), " %d", out[i]);
  FNLOG(FNLOG_FRAME, "ADPF threads:%s (update thread %s)", list, update ? "in" : "not found");
  return n;
}

// 0 no ticks for 1 s (loading, paused), 1 ticking, 2 ticking for 3 s
static int game_ticking(double now) {
  static uint64_t last_ticks;
  static double changed, since;
  if (!app.game_ticks) return frame_no >= 300 ? 2 : 0;
  uint64_t t = app.game_ticks();
  if (t != last_ticks) {
    if (!changed || now - changed > 1.0) since = now;
    last_ticks = t;
    changed = now;
  }
  if (!changed || now - changed > 1.0) return 0;
  return now - since >= 3.0 ? 2 : 1;
}

static void adpf_start(void) {
  static int loaded;
  if (!loaded) {
    loaded = 1;
    const char *e = getenv("FN_ADPF");
    if (e && !strcmp(e, "0")) {
      adpf.state = -1;
      FNLOG(FNLOG_FRAME, "ADPF off (FN_ADPF=0)");
      return;
    }
    void *lib = dlopen("libandroid.so", RTLD_NOW);
    if (lib) {
      adpf.get_manager = (void *(*)(void))dlsym(lib, "APerformanceHint_getManager");
      adpf.create = (void *(*)(void *, const int32_t *, size_t, int64_t))dlsym(lib, "APerformanceHint_createSession");
      adpf.report = (int (*)(void *, int64_t))dlsym(lib, "APerformanceHint_reportActualWorkDuration");
      adpf.set_threads = (int (*)(void *, const pid_t *, size_t))dlsym(lib, "APerformanceHint_setThreads");
      adpf.close = (void (*)(void *))dlsym(lib, "APerformanceHint_closeSession");
    }
    const char *fps = getenv("FN_ADPF_FPS");
    // the frame time itself: 15 % below it (0.423-0.434) did not show fewer missed vsyncs and cost watts (8 Elite,
    // mega base, 7.8-7.9 W against 7.0-7.6, 2026-12-17)
    adpf.target = (int64_t)(1e9 / (fps && atof(fps) > 0 ? atof(fps) : 60.0));
  }
  void *mgr = adpf.get_manager ? adpf.get_manager() : NULL;
  pid_t tids[8];
  size_t n = pick_threads(tids);
  adpf.session = mgr && adpf.create && adpf.report ? adpf.create(mgr, tids, n, adpf.target) : NULL;
  adpf.state = adpf.session ? 1 : -1;
  FNLOG(FNLOG_FRAME, "ADPF %s: target %.2f ms, %zu threads", adpf.session ? "on" : "unavailable", adpf.target / 1e6, n);
}

static void adpf_frame(double work_start, double work_end) {
  if (adpf.state < 0) return;
  int ticking = game_ticking(work_end);
  if (adpf.state == 1 && !ticking) {
    if (adpf.close) adpf.close(adpf.session);
    adpf.session = NULL;
    adpf.state = 0;
    FNLOG(FNLOG_FRAME, "ADPF paused: no game ticks (map loading or pause)");
    return;
  }
  if (adpf.state == 0) {
    if (ticking < 2) return;
    adpf_start();
    if (adpf.state != 1) return;
  }
  if (work_start > 0) adpf.report(adpf.session, (int64_t)((work_end - work_start) * 1e9));
  if (adpf.set_threads && frame_no % 600 == 0) {
    pid_t tids[8];
    size_t n = pick_threads(tids);
    adpf.set_threads(adpf.session, tids, n);
  }
}

// ---------------------------------------------------------------- FPS limit and frame statistics
// The FPS limit (gear menu -> Performance, libfnative's fn_fps_limit; FN_FPS_LIMIT=N without it): the frame waits
// before its swap. The frame's work time for the performance hint is taken before the wait.
double fnsdl_idle;  // the part of the last frame it waited here
static void limit_fps(void) {
  static int env_limit = -1;
  static double next;
  if (env_limit < 0) {
    const char *e = getenv("FN_FPS_LIMIT");
    env_limit = e ? atoi(e) : 0;
  }
  int limit = app.fps_limit ? app.fps_limit() : env_limit;
  fnsdl_idle = 0;
  if (limit <= 0) {
    next = 0;
    return;
  }
  double period = 1.0 / limit, now = fnsdl_now();
  if (next == 0) next = now;
  next += period;
  // Late already: this one goes at once and the time is counted from it, no burst after a long stop. (It slept a whole frame after
  // each late one: 30 with frame generation were 24, 2026-12-26.)
  if (next < now) next = now;
  if (next > now) fnsdl_idle = (next - now) / period;
  fnsdl_sleep_until(next);
}

// "frame" log: once a second the frames, frame times (mean, worst) and game ticks
static void frame_report(double t, double frame_ms) {
  static double start, sum, worst;
  static long frames;
  static uint64_t ticks0;
  if (!FNLOG_ON(FNLOG_FRAME)) return;
  if (!start) {
    start = t;
    ticks0 = app.game_ticks ? app.game_ticks() : 0;
    return;
  }
  frames++;
  sum += frame_ms;
  if (frame_ms > worst) worst = frame_ms;
  if (t - start < 1.0) return;
  uint64_t ticks = app.game_ticks ? app.game_ticks() : 0;
  fnlog_write(FNLOG_FRAME, "%.1f FPS, frame %.2f ms mean %.2f ms worst, %.1f UPS, ADPF %s", frames / (t - start),
              sum / frames, worst, (ticks - ticks0) / (t - start),
              adpf.state > 0 ? "on" : adpf.state < 0 ? "off" : "waiting");
  start = t;
  sum = worst = 0;
  frames = 0;
  ticks0 = ticks;
}

// ---------------------------------------------------------------- live graphics ("Графика")
// libfnative keeps the request (fn_graphics_*), applied after a swap; the game then gets window size events and makes
// its buffers again. FN_UPSCALE_TEST=frame:scale,... tests it.
static void graphics_live(SDL_Window *win, int vulkan) {
  static int last_seq;
  if (app.graphics_seq && app.graphics_scale && app.graphics_gsr && app.graphics_seq() != last_seq) {
    last_seq = app.graphics_seq();
    fn_upscale_request(app.graphics_scale(), app.graphics_gsr());
  }
  static const char *test;
  static int test_read;
  if (!test_read) test_read = 1, test = getenv("FN_UPSCALE_TEST");
  for (const char *p = test; p && *p;) {
    long f = strtol(p, (char **)&p, 10);
    float sc = *p == ':' ? strtof(p + 1, (char **)&p) : 1.0f;
    if (f == frame_no) fn_upscale_request(sc, 1);
    while (*p && *p != ',') p++;
    if (*p == ',') p++;
  }
  int w = 0, h = 0;
  if (!real.SDL_GetWindowSizeInPixels(win, &w, &h) || !(vulkan ? fn_upscale_apply_values() : fn_upscale_apply(w, h)))
    return;
  // the size the game sees changed: as a resized window (the event filter scales the sizes)
  int pw = 0, ph = 0;
  real.SDL_GetWindowSize(win, &pw, &ph);
  SDL_Event e;
  memset(&e, 0, sizeof e);
  e.type = SDL_EVENT_WINDOW_RESIZED;
  e.window.windowID = real.SDL_GetWindowID(win);
  e.window.data1 = pw;
  e.window.data2 = ph;
  real.SDL_PushEvent(&e);
  e.type = SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED;
  e.window.data1 = w;
  e.window.data2 = h;
  real.SDL_PushEvent(&e);
}

// ---------------------------------------------------------------- the swap
bool SDLCALL fn_GL_SwapWindow(SDL_Window *win) {
  static double last_swap_end;
  if (background_swap()) return true;
  bg_note_context();
  double work_end = fnsdl_now();
  int vulkan = fnvk_active();
  if (fngl_prof_enabled()) fngl_prof_frame();
  int up_w = 0, up_h = 0;
  if (!vulkan && fn_upscale_active() && real.SDL_GetWindowSizeInPixels(win, &up_w, &up_h)) {
    fn_upscale_begin(up_w, up_h);  // follows window size changes
    fn_upscale_save_state();
    fn_upscale_present(up_w, up_h);
  }
  frame_no++;
  if (shot_due()) take_shot(win ? win : vk_win, vulkan);
  limit_fps();
  if (!fnvk_active()) {  // FN_GPU_PASSES (fngl.c), FN_GL_MEM (fngl_mem.c)
    fngl_pass_frame_end();
    fngl_mem_frame();
  }
  tex_astc_report();  // ASTC atlases (GLES or nvk): the source pixels left over go, the tex log
  if (fngl_prof_enabled()) fngl_prof_swap_begin();
  bool r = true;
  if (vulkan) {
    if (vk_android)
      fnvk_set_native_window(real.SDL_GetPointerProperty(real.SDL_GetWindowProperties(win ? win : vk_win),
                                                         SDL_PROP_WINDOW_ANDROID_WINDOW_POINTER, NULL));
    fnvk_swap();
  } else {
    r = real.SDL_GL_SwapWindow(win);
  }
  if (fngl_prof_enabled()) fngl_prof_swap_end();
  if (up_w) fn_upscale_restore_state();
  if (win || vk_win) graphics_live(win ? win : vk_win, vulkan);  // live render scale (Vulkan: values only)
  if (!vulkan) fngl_fast_frame();
  if (!vulkan) limit_frames_in_flight();
  // work time of this frame: from the end of the previous swap to this one
  adpf_frame(last_swap_end, work_end);
  double end = fnsdl_now();
  if (last_swap_end > 0) {
    if (app.stat_frame) app.stat_frame((end - last_swap_end) * 1000.0);
    frame_report(end, (end - last_swap_end) * 1000.0);
  }
  last_swap_end = end;
  return r;
}
