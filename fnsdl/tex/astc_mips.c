// The atlases' mipmaps kept on disk
//
// The game's atlas cache holds level 0 only: at every start it draws the mipmaps on the GPU, reads them back,
// compresses them on the CPU, and we encode them again (Dimensity 9300+: 20 s after the atlases were loaded, 22 s of
// CPU in the encoder alone). atlas-mips.dat beside the game's cache keeps the encoded levels, found by the hash of
// the atlas's level 0 blocks; an atlas with all its levels there gets them, and the game's loop skips it (the hook
// on its test "levels < 2" in AtlasBuilder::finishLoadingSprites). The file is made when the game made the levels
// itself: written aside while they come, put in place when the atlases are quiet. FN_ASTC_MIPS=0: off.
#include "astc.h"
#include "astc_internal.h"

#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "../../common/fnlog.h"
#include "../app.h"

static const char MIPS_MAGIC[8] = {'F', 'N', 'M', 'I', 'P', 'S', '1', 0};
typedef struct {
  uint64_t hash;
  uint32_t w, h, level, size;  // the atlas's level 0 size, the level, its bytes after this header
} mip_head;
typedef struct {
  mip_head h;
  off_t off;
  int hit;
} mip_rec;
static char mips_path[1024], mips_tmp[1040];
static int mips_fd = -1;
static mip_rec *mips;
static int nmips;
static FILE *mips_out;  // the new file while levels come in
static int mips_new, mips_bad, mips_done;
static unsigned long st_mips_hit, st_mips_atlases;
static double st_mips_s, mips_last;

static mip_rec *mip_find(const astc_atlas *o, int level) {
  for (int i = 0; i < nmips; i++)
    if (mips[i].h.hash == o->hash && (int)mips[i].h.level == level && (int)mips[i].h.w == o->w && (int)mips[i].h.h == o->h)
      return &mips[i];
  return NULL;
}

// The game's loop comes to an atlas (its VideoBitmap): 1 when its mipmaps are in place and the game need not make them.
__attribute__((used)) static int mips_ready(const uint8_t *bm) {
  int levels = bm[0x29];
  uint32_t w, h, name;
  memcpy(&w, bm + 0x18, 4);
  memcpy(&h, bm + 0x1c, 4);
  memcpy(&name, bm + 0x38, 4);
  if (levels < 2 || levels > 16 || !nmips) return 0;
  pthread_mutex_lock(&astc_lock);
  astc_atlas *o = astc_find(name);
  pthread_mutex_unlock(&astc_lock);
  if (!o || !o->hash || o->w != (int)w || o->h != (int)h) return 0;
  double t0 = astc_now();
  size_t most = 0;
  for (int l = 1; l < levels; l++) {
    mip_rec *r = mip_find(o, l);
    if (!r) return 0;
    if (r->h.size > most) most = r->h.size;
  }
  uint8_t *b = malloc(most);
  int ok = b != NULL;
  GLuint bound = 0;
  if (ok && !astc_vk_put) bound = astc_bind(o->name);
  for (int l = 1; ok && l < levels; l++) {
    mip_rec *r = mip_find(o, l);
    int lw = o->w >> l, lh = o->h >> l;
    ok = pread(mips_fd, b, r->h.size, r->off) == (ssize_t)r->h.size;
    if (!ok) break;  // the game makes them then, over what is there
    astc_put_level(o, l, lw < 1 ? 1 : lw, lh < 1 ? 1 : lh, b);
    r->hit = 1;
    st_mips_hit++;
  }
  if (b && !astc_vk_put) astc_bind(bound);
  free(b);
  st_mips_atlases += ok;
  st_mips_s += astc_now() - t0;
  return ok;
}

// In place of "ldrb w8, [x20, #41]" (the levels of the loop's atlas): the same, or 0 when the mipmaps are ready.
__attribute__((used)) static void *mips_back;
void mips_stub(void);
__asm__(".text\n.p2align 2\n.type mips_stub,%function\nmips_stub:\n"
        "  stp x29, x30, [sp, #-160]!\n  mov x29, sp\n"
        "  stp x0, x1, [sp, #16]\n  stp x2, x3, [sp, #32]\n  stp x4, x5, [sp, #48]\n  stp x6, x7, [sp, #64]\n"
        "  stp x9, x10, [sp, #80]\n  stp x11, x12, [sp, #96]\n  stp x13, x14, [sp, #112]\n  str x15, [sp, #128]\n"
        "  mov x0, x20\n  bl mips_ready\n  cmp w0, #0\n  ldrb w8, [x20, #41]\n  csel w8, w8, wzr, eq\n"
        "  ldp x0, x1, [sp, #16]\n  ldp x2, x3, [sp, #32]\n  ldp x4, x5, [sp, #48]\n  ldp x6, x7, [sp, #64]\n"
        "  ldp x9, x10, [sp, #80]\n  ldp x11, x12, [sp, #96]\n  ldp x13, x14, [sp, #112]\n  ldr x15, [sp, #128]\n"
        "  ldp x29, x30, [sp], #160\n"
        "  adrp x16, mips_back\n  ldr x16, [x16, :lo12:mips_back]\n  br x16\n.size mips_stub, .-mips_stub\n");

static int mips_hook(void) {
  static const char fn[] = "_ZN12AtlasBuilder20finishLoadingSpritesEb";
  uint32_t *f = app.game_symbol ? app.game_symbol(fn) : NULL;
  size_t n = f && app.game_symbol_size ? app.game_symbol_size(fn) / 4 : 0;
  uint32_t *at = NULL;
  int found = 0;
  for (size_t i = 0; i + 2 < n; i++)  // ldrb w8, [x20, #41]; cmp w8, #2; b.lo
    if (f[i] == 0x3940a688u && f[i + 1] == 0x7100091fu && (f[i + 2] & 0xff00001fu) == 0x54000003u) at = f + i, found++;
  if (found != 1 || !app.game_redirect_at) return 0;
  mips_back = at + 1;
  return app.game_redirect_at(at, (void *)mips_stub, NULL) == 0;
}

void astc_mips_init(void) {
  const char *c = getenv("FN_ATLAS_CACHE"), *e = getenv("FN_ASTC_MIPS");
  if (!c || !*c || (e && !atoi(e))) return;
  const char *sl = strrchr(c, '/');
  snprintf(mips_path, sizeof mips_path, "%.*satlas-mips.dat", (int)(sl ? sl + 1 - c : 0), c);
  snprintf(mips_tmp, sizeof mips_tmp, "%s.tmp", mips_path);
  remove(mips_tmp);
  if (!mips_hook()) {
    mips_path[0] = 0;
    FNLOG(FNLOG_TEX, "astc: mipmaps not kept (the game's loop is not as known)");
    return;
  }
  char m[8];
  mips_fd = open(mips_path, O_RDONLY | O_CLOEXEC);
  off_t end = mips_fd >= 0 ? lseek(mips_fd, 0, SEEK_END) : 0;
  if (end > 8 && pread(mips_fd, m, 8, 0) == 8 && !memcmp(m, MIPS_MAGIC, 8))
    for (off_t at = 8;;) {
      mip_head h;
      if (pread(mips_fd, &h, sizeof h, at) != sizeof h || !h.level || h.level > 15 || h.w > 32768 || h.h > 32768) break;
      uint32_t lw = h.w >> h.level, lh = h.h >> h.level;
      if (h.size != ((lw ? lw : 1) + 7) / 8 * (((lh ? lh : 1) + 7) / 8) * 16) break;
      at += (off_t)sizeof h;
      if (at + (off_t)h.size > end) break;
      mip_rec *r = realloc(mips, (size_t)(nmips + 1) * sizeof *r);
      if (!r) break;
      mips = r;
      mips[nmips++] = (mip_rec){h, at, 0};
      at += h.size;
    }
  FNLOG(FNLOG_TEX, "astc: %d mipmap levels in %s", nmips, mips_path);
}

// A level the game made and we encoded: into the new file (GL thread).
void astc_mips_keep(astc_atlas *o, int level, int x, int y, int w, int h, const uint8_t *blocks, size_t size) {
  int lw = o->w >> level, lh = o->h >> level;
  if (!level || !mips_path[0] || !o->hash || mips_bad || mips_done || x || y || w != (lw < 1 ? 1 : lw) || h != (lh < 1 ? 1 : lh)) return;
  if (!mips_out) {
    if (!(mips_out = fopen(mips_tmp, "wb"))) {
      mips_bad = 1;
      return;
    }
    if (fwrite(MIPS_MAGIC, 8, 1, mips_out) != 1) mips_bad = 1;
  }
  mip_head hd = {o->hash, (uint32_t)o->w, (uint32_t)o->h, (uint32_t)level, (uint32_t)size};
  if (fwrite(&hd, sizeof hd, 1, mips_out) != 1 || fwrite(blocks, size, 1, mips_out) != 1) mips_bad = 1;  // no room
  mips_new++;
  mips_last = astc_now();
}

// The new file complete: with the levels of the old one that were used in this start; in place of it.
static void *mips_finish(void *arg) {
  FILE *f = arg;
  uint8_t *b = NULL;
  for (int i = 0; i < nmips && !mips_bad; i++) {
    if (!mips[i].hit) continue;
    uint8_t *g = realloc(b, mips[i].h.size);
    if (!g) mips_bad = 1;
    else b = g;
    if (mips_bad || pread(mips_fd, b, mips[i].h.size, mips[i].off) != (ssize_t)mips[i].h.size ||
        fwrite(&mips[i].h, sizeof mips[i].h, 1, f) != 1 || fwrite(b, mips[i].h.size, 1, f) != 1)
      mips_bad = 1;
  }
  free(b);
  if (fclose(f)) mips_bad = 1;
  int ok = !mips_bad && rename(mips_tmp, mips_path) == 0;
  if (!ok) remove(mips_tmp);
  FNLOG(FNLOG_TEX, "astc: %d new mipmap levels %s", mips_new, ok ? "kept for the next start" : "not kept (disk)");
  return NULL;
}

void astc_mips_report(double t) {
  static int told;
  if (st_mips_atlases && !told++)
    FNLOG(FNLOG_TEX, "astc: the mipmaps of %lu atlases from the disk (%lu levels, %.0f ms)", st_mips_atlases, st_mips_hit, st_mips_s * 1e3);
  if (!mips_out || t - mips_last < 5 || atomic_load(&astc_pending)) return;
  FILE *f = mips_out;
  mips_out = NULL;
  mips_done = 1;
  pthread_t th;
  if (pthread_create(&th, NULL, mips_finish, f)) mips_finish(f);
  else pthread_detach(th);
}
