// Entry point for SDLActivity: SDL_main(argc, argv) in libfnative.so.
// argv[1] = game binary, argv[2] = log file, then "--fn-env KEY=VALUE" pairs (the launcher's settings), then the
// game's own arguments.
#include <android/log.h>
#include <dlfcn.h>
#include <libgen.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "fn.h"

// env.txt next to the log: KEY=VALUE lines for test switches ('#' starts a comment).
static void read_env_file(const char *log) {
  char envpath[PATH_MAX], logdir[PATH_MAX];
  snprintf(logdir, sizeof logdir, "%s", log);
  snprintf(envpath, sizeof envpath, "%s/env.txt", dirname(logdir));
  FILE *f = fopen(envpath, "r");
  if (!f) return;
  char line[1024];
  while (fgets(line, sizeof line, f)) {
    line[strcspn(line, "\r\n")] = 0;
    char *eq = strchr(line, '=');
    if (line[0] == '#' || !eq) continue;
    *eq = 0;
    setenv(line, eq + 1, 1);
  }
  fclose(f);
}

// The log file only when a log category is on (the test screen); else stderr and the game's stdout go nowhere: the
// game prints its whole log to stdout too, a write per line on /sdcard.
static void open_log(const char *log) {
  if (fnlog_mask) {
    if (freopen(log, "w", stderr)) setvbuf(stderr, NULL, _IOLBF, 0);
  } else {
    unlink(log);  // an old log would look like this run's
    if (freopen("/dev/null", "w", stderr)) setvbuf(stderr, NULL, _IOFBF, 0);
  }
  if (FNLOG_ON(FNLOG_GAME)) dup2(fileno(stderr), 1);
  else {
    FILE *null = fopen("/dev/null", "w");
    if (null) {
      dup2(fileno(null), 1);
      fclose(null);
    }
  }
}

// FN_ANGLE=1: the system ANGLE (GLES over Vulkan) instead of the GPU's GLES driver, if the app may load it.
static void use_angle(void) {
  const char *angle = getenv("FN_ANGLE");
  if (!angle || strcmp(angle, "1")) return;
  static const char egl_path[] = "/system/lib64/libEGL_angle.so", gles_path[] = "/system/lib64/libGLESv2_angle.so";
  void *e = dlopen(egl_path, RTLD_NOW | RTLD_LOCAL), *g = e ? dlopen(gles_path, RTLD_NOW | RTLD_LOCAL) : NULL;
  if (e && g) {
    setenv("SDL_EGL_LIBRARY", egl_path, 1);
    setenv("SDL_OPENGL_LIBRARY", gles_path, 1);
    setenv("FN_GLES_LIBRARY", gles_path, 1);
    fn_log("ANGLE: using %s", gles_path);
  } else {
    fn_log("ANGLE: not available (%s), using the GPU's GLES driver", dlerror());
  }
}

__attribute__((visibility("default"))) int SDL_main(int argc, char **argv) {
  if (argc < 3) {
    __android_log_print(ANDROID_LOG_ERROR, "fnative", "SDL_main: need <game> <log> [args]");
    return 2;
  }
  read_env_file(argv[2]);
  // the launcher's settings after env.txt: a setting of the app wins over the text file
  int first = 3;
  while (first + 1 < argc && !strcmp(argv[first], "--fn-env")) {
    char *kv = argv[first + 1], *eq = strchr(kv, '=');
    if (eq) {
      *eq = 0;
      setenv(kv, eq + 1, 1);
      *eq = '=';
    }
    first += 2;
  }
  fnlog_init();
  open_log(argv[2]);
  {
    char crash[PATH_MAX], logdir[PATH_MAX];
    snprintf(logdir, sizeof logdir, "%s", argv[2]);
    snprintf(crash, sizeof crash, "%s/crash.txt", dirname(logdir));
    fn_crash_path(crash);
  }
  if (FNLOG_ON(FNLOG_CORE))
    for (int i = 3; i < first; i += 2) fn_log("setting: %s", argv[i + 1]);

  // libfnsdl.so sits next to this library
  Dl_info info;
  char dir[PATH_MAX], path[PATH_MAX];
  dladdr((void *)SDL_main, &info);
  snprintf(dir, sizeof dir, "%s", info.dli_fname);
  snprintf(path, sizeof path, "%s/libfnsdl.so", dirname(dir));
  setenv("SDL3_DYNAMIC_API", path, 1);
  setenv("FN_SDL_LIBRARY", "libSDL3.so", 1);
  use_angle();

  const char *game = argv[1];
  argv[first - 1] = argv[1];  // game argv: [game, args...]
  int r = fn_run(game, argc - (first - 1), argv + (first - 1));
  // The game process (":game") ends with the game: the image cannot be loaded twice.
  // _exit, not exit: exit ran the game's destructors and unloaded the GPU driver while Android's UI thread
  // (hwui) still drew our overlay through it -> SIGSEGV in eglQuerySurface, then the game's crash handler wrote
  // to its closed log and locked a destroyed mutex: the process hung (9300+, Mali, 0.179). The game has saved
  // everything before "Goodbye".
  fn_log("game ended (%d): leaving the process", r);
  fflush(NULL);
  _exit(r);
}
