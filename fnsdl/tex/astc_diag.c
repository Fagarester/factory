// Diagnosis of the atlas cache (FN_ASTC_DIAG=<dir>)
//
// A broken picture after a start from the cache on Adreno 610 (2026-12-17; right without the cache): the blocks read
// back from the GPU for the cache are suspected. With FN_ASTC_DIAG every ASTC block that goes to the GPU is also
// written into <dir>/astc-spool.bin (the truth); the cache readback is compared with it block by block (and, on
// OpenGL ES, two other ways of reading are tried), differing blocks are logged into <dir>/astc-diag.txt and replaced by
// the truth in what the game caches. "idle" lines mark the atlas work done (the launcher's diagnostic run waits for them).
// Start 2 (FN_ASTC_DIAG_SPOOL=2, from the cache) keeps its own truth in astc-spool2.bin and has start 1's (the spool
// and astc-spool.idx, written at each "idle" of start 1). At each "idle" every level of every atlas is read back from
// the GPU (all levels, the mips too) and compared with both: a broken picture after a start from the cache on Mali and
// Adreno 610 while the cache itself is right (2026-12-20).
#include "astc.h"
#include "astc_internal.h"

#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "../../common/fnlog.h"

typedef struct {
  unsigned tex;
  int level, bw, bh;
  off_t off;
  uint8_t *bits;  // blocks written
} spool_lvl;
int astc_diag_fd = -1;
static FILE *diag_f;
static spool_lvl *spool;
static int nspool, cspool;
static off_t spool_end;
static pthread_mutex_t spool_lock = PTHREAD_MUTEX_INITIALIZER;
static unsigned long dg_levels, dg_bad_levels, dg_blocks, dg_bad_blocks;
unsigned long astc_diag_alt_ok[3];
static int diag_run;  // 1: start 1 (builds the cache), 2: start 2 (from the cache)
static char diag_dir[512];
typedef struct {
  int seq, w, h, level, bw, bh;  // the atlas (its sequence number and level 0), the level
  int64_t off;
  uint8_t *bits;
} prev_lvl;
static prev_lvl *prev;  // start 1's truth (start 2)
static int nprev, prev_fd = -1;
static double diag_t0;

static void prev_load(void) {
  char path[1024];
  snprintf(path, sizeof path, "%s/astc-spool.bin", diag_dir);
  prev_fd = open(path, O_RDONLY | O_CLOEXEC);
  snprintf(path, sizeof path, "%s/astc-spool.idx", diag_dir);
  FILE *f = fopen(path, "rb");
  int n = 0;
  if (f && fread(&n, sizeof n, 1, f) == 1 && n > 0 && n < 100000 && (prev = calloc((size_t)n, sizeof *prev)))
    for (; nprev < n; nprev++) {
      prev_lvl *l = &prev[nprev];
      if (fread(l, offsetof(prev_lvl, bits), 1, f) != 1 || l->bw <= 0 || l->bh <= 0) break;
      size_t nb = ((size_t)l->bw * l->bh + 7) / 8;
      if (!(l->bits = malloc(nb)) || fread(l->bits, nb, 1, f) != 1) break;
    }
  if (f) fclose(f);
  if (diag_f) fprintf(diag_f, "start 1's truth: %d levels%s\n", nprev, prev_fd < 0 ? ", no spool" : "");
}

void astc_diag_init(void) {
  const char *d = getenv("FN_ASTC_DIAG");
  if (!d || !*d) return;
  snprintf(diag_dir, sizeof diag_dir, "%s", d);
  diag_t0 = astc_now();
  char path[1024];
  const char *sp = getenv("FN_ASTC_DIAG_SPOOL");  // 0: no truth kept; 2: start 2 (start 1's truth kept aside)
  diag_run = sp && atoi(sp) == 2 ? 2 : 1;
  snprintf(path, sizeof path, "%s/%s", d, diag_run == 2 ? "astc-spool2.bin" : "astc-spool.bin");
  if (!sp || atoi(sp)) astc_diag_fd = open(path, O_RDWR | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
  snprintf(path, sizeof path, "%s/astc-diag.txt", d);
  diag_f = fopen(path, "a");
  if (diag_f) setvbuf(diag_f, NULL, _IOLBF, 0);
  if (diag_f) fprintf(diag_f, "start: %d, spool %s\n", diag_run, astc_diag_fd >= 0 ? "on" : sp && !atoi(sp) ? "off" : "FAILED");
  if (diag_run == 2) prev_load();
}

void tex_astc_diag_note(const char *fmt, ...) {
  if (!diag_f) return;
  va_list ap;
  va_start(ap, fmt);
  vfprintf(diag_f, fmt, ap);
  va_end(ap);
  fputc('\n', diag_f);
}

static spool_lvl *spool_find(unsigned tex, int level) {
  for (int i = 0; i < nspool; i++)
    if (spool[i].tex == tex && spool[i].level == level) return &spool[i];
  return NULL;
}

static spool_lvl *spool_get(unsigned tex, int level, int lw, int lh) {
  int bw = (lw + 7) / 8, bh = (lh + 7) / 8;
  spool_lvl *l = spool_find(tex, level);
  if (l && l->bw == bw && l->bh == bh) return l;
  if (l) l->tex = 0;  // another size under the name: a new one
  if (nspool == cspool) {
    spool_lvl *n = realloc(spool, (size_t)(cspool ? cspool * 2 : 64) * sizeof *n);
    if (!n) return NULL;
    spool = n, cspool = cspool ? cspool * 2 : 64;
  }
  l = &spool[nspool++];
  *l = (spool_lvl){tex, level, bw, bh, spool_end, calloc(((size_t)bw * bh + 7) / 8, 1)};
  spool_end += (off_t)bw * bh * 16;
  return l;
}

// blocks (x, y)..(x + w, y + h) of a level, rb blocks a row in `blocks`
void astc_spool_put(unsigned tex, int level, int lw, int lh, int x, int y, int w, int h, const uint8_t *blocks,
                      int rb) {
  if (astc_diag_fd < 0) return;
  pthread_mutex_lock(&spool_lock);
  spool_lvl *l = spool_get(tex, level, lw, lh);
  if (l && l->bits) {
    int bx = x / 8, by = y / 8, cw = (w + 7) / 8, ch = (h + 7) / 8;
    if (bx + cw > l->bw) cw = l->bw - bx;
    if (by + ch > l->bh) ch = l->bh - by;
    for (int r = 0; r < ch; r++) {
      if (pwrite(astc_diag_fd, blocks + (size_t)r * rb * 16, (size_t)cw * 16, l->off + ((off_t)(by + r) * l->bw + bx) * 16) < 0)
        break;
      for (int c = 0; c < cw; c++) {
        size_t i = (size_t)(by + r) * l->bw + bx + c;
        l->bits[i / 8] |= (uint8_t)(1 << (i % 8));
      }
    }
  }
  pthread_mutex_unlock(&spool_lock);
}

void astc_spool_forget(unsigned tex) {
  if (astc_diag_fd < 0) return;
  pthread_mutex_lock(&spool_lock);
  for (int i = 0; i < nspool; i++)
    if (spool[i].tex == tex) spool[i].tex = 0;
  pthread_mutex_unlock(&spool_lock);
}

// GPU blocks of a level (bw x bh) against the truth: 0 equal, else the differing written blocks (logged under `how`);
// fix: those are replaced by the truth. -1: no truth for it.
static long truth_check(int fd, off_t off, const uint8_t *bits, unsigned tex, int level, int lw, int lh,
                        uint8_t *blocks, const char *how, int fix);

long astc_spool_check(unsigned tex, int level, int lw, int lh, uint8_t *blocks, const char *how, int fix) {
  if (astc_diag_fd < 0) return -1;
  pthread_mutex_lock(&spool_lock);
  spool_lvl *l = spool_find(tex, level);
  int bw = (lw + 7) / 8, bh = (lh + 7) / 8;
  if (!l || l->bw != bw || l->bh != bh || !l->bits) {
    pthread_mutex_unlock(&spool_lock);
    if (diag_f) fprintf(diag_f, "%s: atlas %u level %d %dx%d: no truth\n", how, tex, level, lw, lh);
    return -1;
  }
  long bad = truth_check(astc_diag_fd, l->off, l->bits, tex, level, lw, lh, blocks, how, fix);
  pthread_mutex_unlock(&spool_lock);
  return bad;
}

// blocks against the truth at off in fd, the written ones in bits (bw x bh of the level)
static long truth_check(int fd, off_t off, const uint8_t *bits, unsigned tex, int level, int lw, int lh,
                        uint8_t *blocks, const char *how, int fix) {
  int bw = (lw + 7) / 8, bh = (lh + 7) / 8;
  size_t n = (size_t)bw * bh * 16;
  uint8_t *t = malloc(n);
  ssize_t got = t ? pread(fd, t, n, off) : -1;  // short at the spool's end: its last blocks never written
  if (got >= 0) memset(t + got, 0, n - (size_t)got);
  if (got < 0) {
    free(t);
    if (diag_f) fprintf(diag_f, "%s: atlas %u level %d %dx%d: the truth unreadable\n", how, tex, level, lw, lh);
    return -1;
  }
  long bad = 0, written = 0, zero = 0;
  int x0 = bw, x1 = -1, y0 = bh, y1 = -1, fx = -1, fy = -1;
  long by_tile[4] = {0};  // where in a 64 x 64 piece: inner, last column, last row, corner
  for (int y = 0; y < bh; y++)
    for (int x = 0; x < bw; x++) {
      size_t i = (size_t)y * bw + x;
      if (!(bits[i / 8] & (1 << (i % 8)))) continue;
      written++;
      if (!memcmp(blocks + i * 16, t + i * 16, 16)) continue;
      static const uint8_t z[16];
      if (!memcmp(blocks + i * 16, z, 16)) zero++;
      if (!bad) fx = x, fy = y;
      bad++;
      if (x < x0) x0 = x;
      if (x > x1) x1 = x;
      if (y < y0) y0 = y;
      if (y > y1) y1 = y;
      by_tile[(x % 64 == 63) | (y % 64 == 63) << 1]++;
      if (fix) memcpy(blocks + i * 16, t + i * 16, 16);
    }
  free(t);
  if (diag_f && bad)
    fprintf(diag_f, "%s: atlas %u level %d %dx%d: %ld of %ld written blocks differ (%ld zero); blocks x %d-%d y %d-%d of "
            "%dx%d, first (%d,%d); in 64-pieces: inner %ld, last col %ld, last row %ld, corner %ld\n", how, tex, level,
            lw, lh, bad, written, zero, x0, x1, y0, y1, bw, bh, fx, fy, by_tile[0], by_tile[1], by_tile[2], by_tile[3]);
  else if (diag_f)
    fprintf(diag_f, "%s: atlas %u level %d %dx%d: all %ld written blocks right\n", how, tex, level, lw, lh, written);
  return bad;
}

void astc_diag_count(long bad, long blocks) {
  if (bad < 0) return;
  dg_levels++;
  dg_blocks += (unsigned long)blocks;
  if (bad) dg_bad_levels++, dg_bad_blocks += (unsigned long)bad;
}


// Start 1: the index of its truth (astc-spool.idx) for start 2; atlases by their sequence number (names may differ).
static void spool_index(void) {
  char path[1024], tmp[1040];
  snprintf(path, sizeof path, "%s/astc-spool.idx", diag_dir);
  snprintf(tmp, sizeof tmp, "%s.tmp", path);
  FILE *f = fopen(tmp, "wb");
  if (!f) return;
  pthread_mutex_lock(&spool_lock);
  int n = 0;
  fwrite(&n, sizeof n, 1, f);
  for (int i = 0; i < nspool; i++) {
    spool_lvl *l = &spool[i];
    if (!l->tex || !l->bits) continue;
    pthread_mutex_lock(&astc_lock);
    astc_atlas *o = astc_find(l->tex);
    prev_lvl e = {o ? o->seq : 0, o ? o->w : 0, o ? o->h : 0, l->level, l->bw, l->bh, (int64_t)l->off, NULL};
    pthread_mutex_unlock(&astc_lock);
    if (!o) continue;
    fwrite(&e, offsetof(prev_lvl, bits), 1, f);
    fwrite(l->bits, ((size_t)l->bw * l->bh + 7) / 8, 1, f);
    n++;
  }
  pthread_mutex_unlock(&spool_lock);
  fseek(f, 0, SEEK_SET);
  fwrite(&n, sizeof n, 1, f);
  if (fclose(f) == 0) rename(tmp, path);
}

// Every level of every atlas read back from the GPU against this start's uploads and (start 2) start 1's (GL thread).
static void verify_all(void) {
  unsigned long lv = 0, bad_lv = 0, bad = 0, plv = 0, pbad_lv = 0, pbad = 0, none = 0;
  if (!astc_vk_put) astc_drain(UINT32_MAX);
  for (int k = 0; k < astc_nown; k++) {
    astc_atlas *o = &astc_own[k];
    for (int level = 0; level < 16; level++) {
      int lw = o->w >> level, lh = o->h >> level;
      if (lw < 1 && lh < 1) break;
      if (lw < 1) lw = 1;
      if (lh < 1) lh = 1;
      int bw = (lw + 7) / 8, bh = (lh + 7) / 8;
      pthread_mutex_lock(&spool_lock);
      spool_lvl *l = spool_find(o->name, level);
      int mine = l && l->bw == bw && l->bh == bh && l->bits;
      pthread_mutex_unlock(&spool_lock);
      prev_lvl *p = NULL;
      for (int i = 0; i < nprev; i++)
        if (prev[i].seq == o->seq && prev[i].w == o->w && prev[i].h == o->h && prev[i].level == level &&
            prev[i].bw == bw && prev[i].bh == bh)
          p = &prev[i];
      if (!mine && !p) continue;
      size_t n = (size_t)bw * bh * 16;
      uint8_t *blocks = malloc(n);
      if (!blocks) continue;
      int ok = astc_vk_put ? (astc_vk_get && astc_vk_get(o->name, level, blocks, n)) : !astc_gl_read_level(o, level, lw, lh, blocks, 64, 1);
      if (!ok) {
        none++;
        if (diag_f) fprintf(diag_f, "GPU now: atlas %u level %d %dx%d: no readback\n", o->name, level, lw, lh);
      } else {
        char how[64];
        if (mine) {
          snprintf(how, sizeof how, "GPU now vs start %d's uploads", diag_run);
          long b = astc_spool_check(o->name, level, lw, lh, blocks, how, 0);
          if (b >= 0) lv++, bad += (unsigned long)b, bad_lv += b > 0;
        }
        if (p && prev_fd >= 0) {
          snprintf(how, sizeof how, "GPU now vs start 1's uploads (atlas #%d)", o->seq);
          long b = truth_check(prev_fd, (off_t)p->off, p->bits, o->name, level, lw, lh, blocks, how, 0);
          if (b >= 0) plv++, pbad += (unsigned long)b, pbad_lv += b > 0;
        }
      }
      free(blocks);
    }
  }
  if (diag_f)
    fprintf(diag_f, "verify: start %d at %.0f s, %d atlases; GPU vs this start's uploads: %lu levels, %lu wrong (%lu blocks); "
            "vs start 1's: %lu levels, %lu wrong (%lu blocks); %lu not read\n", diag_run, astc_now() - diag_t0, astc_nown, lv, bad_lv, bad, plv,
            pbad_lv, pbad, none);
}

/** Every frame end: one "idle" line after 8 s without atlas work (the launcher waits for it). */
void astc_diag_idle(double t, unsigned long writes, unsigned long saved, unsigned long cached) {
  if (!diag_f) return;
  static unsigned long idle_w = ~0ul, idle_c = ~0ul;
  static double quiet;
  if (atomic_load(&astc_pending) || writes != idle_w || cached != idle_c) {
    if (writes != idle_w || cached != idle_c) quiet = t;
    idle_w = writes, idle_c = cached;
  } else if (quiet > 0 && t - quiet > 8) {
    quiet = 0;
    if (astc_diag_fd >= 0) {
      verify_all();
      if (diag_run == 1) spool_index();
    }
    fprintf(diag_f, "idle: %lu writes, %lu levels saved, %lu loaded from the cache; checked %lu levels (%lu blocks): "
            "%lu levels with %lu wrong blocks; other reads right: glFinish %lu, 16-pieces %lu, one copy %lu\n",
            writes, saved, cached, dg_levels, dg_blocks, dg_bad_levels, dg_bad_blocks, astc_diag_alt_ok[0],
            astc_diag_alt_ok[1], astc_diag_alt_ok[2]);
  }
}
