p='/root/factorio-native/fnsdl/vk/vk_window.c'; s=open(p).read()
a='void fnvk_present_frame(void) {\n'; assert s.count(a)==1
s=s.replace(a,r'''
#include <dlfcn.h>
static void *tw_reader; static int (*tw_latest)(void *, void **), (*tw_next)(void *, void **), (*tw_time)(void *, int64_t *); static void (*tw_del)(void *); static int tw_hz;
static void *tw_main(void *arg) {
  void *held = NULL; int64_t last = 0; uint64_t got = 0, same = 0; double t0 = (double)vk_now_ns(), step = 1e9 / tw_hz, gapmin = 1e9, gapmax = 0;
  for (uint64_t k = 1;; k++) {
    double at = t0 + step * (double)k; struct timespec ts = {(time_t)(at / 1e9), (long)(at - floor(at / 1e9) * 1e9)}; clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &ts, NULL);
    // as Android's compositor: takes all there are at each refresh, shows the newest, gives the others back two refreshes later
    static void *old[2][16]; static int nold[2]; void *im = NULL; int r = 1;
    if (sc.free && !getenv("TESTQUICK")) {
      for (int i = 0; i < nold[1]; i++) tw_del(old[1][i]);
      memcpy(old[1], old[0], sizeof old[0]), nold[1] = nold[0], nold[0] = 0;
      void *x; while (nold[0] + nold[1] < 7 && !tw_next(tw_reader, &x)) { if (im) old[0][nold[0]++] = im; im = x; r = 0; }
      if (!r) { int64_t t; tw_time(im, &t); if (last) { double g = (double)(t - last) / 1e6; if (g < gapmin) gapmin = g; if (g > gapmax) gapmax = g; } last = t; if (held) old[0][nold[0]++] = held; held = im; got++; } else same++;
      r = 1; if (im) same--; im = NULL; if (!held) same++;
      same++;
    } else r = (sc.free ? tw_latest : tw_next)(tw_reader, &im);
    if (!r && im) { int64_t t; tw_time(im, &t); if (last) { double g = (double)(t - last) / 1e6; if (g < gapmin) gapmin = g; if (g > gapmax) gapmax = g; } last = t; if (held) tw_del(held); held = im; got++; } else same++;
    if (k % (uint64_t)(tw_hz * 3) == 0) { static uint64_t p0; fnvk_log("TESTWIN %d Hz %s: new at %.0f of %d refreshes a second, repeated %.0f; given %.0f a second; between the shown %.1f to %.1f ms", tw_hz, sc.free ? "free" : "queue", got / 3.0, tw_hz, same / 3.0, (vks.presents - p0) / 3.0, gapmin, gapmax); p0 = vks.presents; got = same = 0; gapmin = 1e9, gapmax = 0; }
  }
  return arg;
}
static void testwin(void) {
  static int done; if (done++ || !getenv("TESTWIN")) return;
  void *h = dlopen("libmediandk.so", RTLD_NOW); fnvk_log("TESTWIN lib %p %s", h, h ? "" : dlerror()); if (!h) return;
  int (*mk)(int, int, int, uint64_t, int, void **) = dlsym(h, "AImageReader_newWithUsage"); int (*win_)(void *, void **) = dlsym(h, "AImageReader_getWindow");
  tw_latest = dlsym(h, "AImageReader_acquireLatestImage"); tw_next = dlsym(h, "AImageReader_acquireNextImage"); tw_del = dlsym(h, "AImage_delete"); tw_time = dlsym(h, "AImage_getTimestamp");
  void *w = NULL; int r = mk((int)win.rw, (int)win.rh, 1, 1ull << 8, 9, &tw_reader); if (!r) r = win_(tw_reader, &w); fnvk_log("TESTWIN reader %d window %p", r, w); if (!w) return;
  tw_hz = atoi(getenv("TESTWIN")); fnvk_set_native_window(w); pthread_t t; pthread_create(&t, NULL, tw_main, NULL);
}
'''+a+'  testwin();\n')
open(p,'w').write(s)
