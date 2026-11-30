// See fnlog.h. Each library (libfnative, libfnsdl) has its own copy of this unit and reads FN_LOG itself.
#include "fnlog.h"

#include <stdarg.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

uint32_t fnlog_mask;

static const char *const names[FNLOG_COUNT] = {FNLOG_NAMES};
static atomic_ullong written;
static double t0;

static double now_s(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec + t.tv_nsec * 1e-9;
}

void fnlog_init(void) {
  const char *v = getenv("FN_LOG");
  uint32_t m = 0;
  for (const char *p = v; p && *p;) {
    size_t n = strcspn(p, ", ");
    if (n == 3 && !strncmp(p, "all", 3)) m = (1u << FNLOG_COUNT) - 1;
    for (int c = 0; c < FNLOG_COUNT; c++)
      if (strlen(names[c]) == n && !strncmp(p, names[c], n)) m |= 1u << c;
    p += n;
    p += strspn(p, ", ");
  }
  if (!t0) {  // one time scale for both libraries: the first to start notes it in the environment
    const char *e = getenv("FN_LOG_T0");
    t0 = e ? atof(e) : 0;
    if (t0 <= 0) {
      char buf[32];
      t0 = now_s();
      snprintf(buf, sizeof buf, "%.6f", t0);
      setenv("FN_LOG_T0", buf, 1);
    }
  }
  fnlog_mask = m;
}

// A constructor reads it as soon as a library is loaded; libfnative calls fnlog_init again after its settings.
__attribute__((constructor)) static void fnlog_ctor(void) { fnlog_init(); }

void fnlog_write(int cat, const char *fmt, ...) {
  char line[1024];
  int k = snprintf(line, sizeof line, "%9.3f [%s] ", now_s() - t0, cat >= 0 && cat < FNLOG_COUNT ? names[cat] : "?");
  va_list ap;
  va_start(ap, fmt);
  int n = vsnprintf(line + k, sizeof line - k - 1, fmt, ap);
  va_end(ap);
  k = n < 0 ? k : k + n > (int)sizeof line - 2 ? (int)sizeof line - 2 : k + n;
  line[k++] = '\n';
  unsigned long long before = atomic_fetch_add(&written, (unsigned long long)k);
  if (before >= FNLOG_MAX_BYTES) return;
  if (before + k > FNLOG_MAX_BYTES) {
    fputs("[log] the log reached its size limit: nothing more is written\n", stderr);
    fnlog_mask = 0;
    return;
  }
  fwrite(line, 1, (size_t)k, stderr);  // one write per line: lines of threads do not mix
}
