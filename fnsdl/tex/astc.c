// ASTC 8x8 sprite atlases (FN_ASTC=8x8 / 8x8a), in progress.
//
// 1. The grid. The game packs every atlas in cells of whole BC blocks (AtlasBuilder::tryToPrepare, a shelf packer): a
//    sprite's cell is its size plus its border on both sides, rounded up to the atlas's step; the step is 4
//    (compressed atlases, mipmapped ones), 8 (one kind of atlas the game already steps by 8), or 1 (uncompressed).
//    ASTC 8x8 needs cells on an 8-pixel grid: the two "4"s of that choice become 8 (checked instruction by
//    instruction; the same code and offsets in 2.1.19 and 2.1.25). On the 2m_final test every one of the 79 366
//    sprite writes then starts on the grid (23 % before), +1.7 % atlas area, the same picture (proot, 2026-12-12).
// 2. The atlases. A texture the game creates for an atlas (Atlas::createBitmap up the call chain) in BC1 or BC3 is
//    stored as ASTC 8x8 (2 bits a pixel: BC3 is 8, BC1 4). The game's writes of BC blocks into it are encoded on
//    worker threads (astcenc) from the source pixels the game compressed (tex/direct.c keeps them: 136591 of 136591
//    writes on 2m_final; the BC is decoded only where none were kept), then uploaded on the GL thread: when the game binds such a
//    texture with work pending, the work is finished first. "8x8a": only BC3 (sprites with alpha), BC1 (ground,
//    opaque) stays.
// Everything else passes through unchanged.
#include "astc.h"

#include <GLES3/gl32.h>
#include <errno.h>
#include <fcntl.h>
#include <math.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "../../common/fnlog.h"
#include "../app.h"
#include "../fngl.h"
#include "astc_enc.h"
#include "direct.h"
#include "etc2.h"

#define TRY_TO_PREPARE "_ZN12AtlasBuilder12tryToPrepareER5Atlasmmi"
#define CREATE_BITMAP "_ZN5Atlas12createBitmapEv"
#define ASTC_8X8 0x93B7  // GL_COMPRESSED_RGBA_ASTC_8x8_KHR
#define BC1_RGB 0x83F0
#define BC1_RGBA 0x83F1
#define BC3 0x83F3

static int align = 4;
static int mode;  // 0 off, 1 BC1 and BC3, 2 BC3 only
static int src_on;  // the game's compressions keep their source pixels (tex/direct.c)
// The Vulkan renderer (nvk) puts the blocks itself: the GL calls of this file are not made then
static void (*vk_put)(unsigned name, int level, int x, int y, int w, int h, const uint8_t *blocks, size_t size);
static int (*vk_get)(unsigned name, int level, uint8_t *blocks, size_t size);  // the diagnosis: a level read back
static int preset = -1;  // astcenc search (astc_enc.cpp): -1 the leanest (12 Mpx/s a core), 0 fastest (0.5)

int tex_astc_align(void) { return align; }
int tex_astc_active(void) { return mode > 0; }

// ---------------------------------------------------------------- 1. the packer's step
// The step choice in tryToPrepare (offsets in the function):
//   +0x5ec  mov w13, #4      mipmapped atlases
//   +0x640  ldrb w9, [x24, #0xa]; and w10, w9, #0xfe; cmp w10, #8; b.ne; mov w13, #8
//   +0x668  mov w9, #4; csinc w13, w9, wzr, eq    compressed atlases (else 1)
static const struct { uint32_t off, insn; } shape[] = {
  {0x5ec, 0x5280008du},  // mov w13, #4
  {0x640, 0x39402b09u},  // ldrb w9, [x24, #0xa]
  {0x644, 0x121f192au},  // and w10, w9, #0xfe
  {0x648, 0x7100215fu},  // cmp w10, #8
  {0x650, 0x5280010du},  // mov w13, #8
  {0x668, 0x52800089u},  // mov w9, #4
  {0x66c, 0x1a9f052du},  // csinc w13, w9, wzr, eq
};

static int patch_packer(int step) {
  uint8_t *f = app.game_symbol ? app.game_symbol(TRY_TO_PREPARE) : NULL;
  if (!f || !app.game_patch) {
    FNLOG(FNLOG_TEX, "astc: no AtlasBuilder::tryToPrepare (or the loader cannot patch)");
    return 0;
  }
  for (size_t i = 0; i < sizeof shape / sizeof shape[0]; i++)
    if (*(uint32_t *)(f + shape[i].off) != shape[i].insn) {
      FNLOG(FNLOG_TEX, "astc: tryToPrepare+0x%x is %08x, not %08x: the packer is not as known", shape[i].off,
            *(uint32_t *)(f + shape[i].off), shape[i].insn);
      return 0;
    }
  uint32_t imm = (uint32_t)step << 5;  // movz's imm16 field
  int r = app.game_patch(f + 0x5ec, 0x5280008du, 0x5280000du | imm);
  r |= app.game_patch(f + 0x668, 0x52800089u, 0x52800009u | imm);
  if (r) {
    FNLOG(FNLOG_TEX, "astc: patching the packer failed (%d)", r);
    abort();  // half patched: the atlases would mix steps
  }
  FNLOG(FNLOG_TEX, "astc: the atlas packer steps by %d pixels", step);
  return 1;
}

static uintptr_t create_a, create_e;  // Atlas::createBitmap
static void diag_init(void);

void tex_astc_init(void) {
  static int done;
  if (done++) return;
  app_init();
  const char *e = getenv("FN_ASTC_ALIGN"), *m = getenv("FN_ASTC");
  int step = e ? atoi(e) : 0;
  int want = m && !strcmp(m, "8x8") ? 1 : m && !strcmp(m, "8x8a") ? 2 : 0;
  if (want) step = 8;
  if (step == 8 && patch_packer(step)) align = step;
  if (want && align == 8 && app.game_symbol && app.game_symbol_size) {
    create_a = (uintptr_t)app.game_symbol(CREATE_BITMAP);
    create_e = create_a + app.game_symbol_size(CREATE_BITMAP);
    if (create_a && create_e > create_a) mode = want;
  }
  const char *p = getenv("FN_ASTC_PRESET");
  if (p) preset = atoi(p);
  if (want && !mode) FNLOG(FNLOG_TEX, "astc: off (the game is not as known)");
  if (mode) FNLOG(FNLOG_TEX, "astc: atlases in ASTC 8x8 (%s)", mode == 1 ? "BC1 and BC3" : "BC3 only");
  if (mode) src_on = tex_direct_astc_source();  // encoded from the game's source pixels where they are kept
  if (mode) diag_init();
}

// ---------------------------------------------------------------- 2. the atlases
static void *(*driver)(const char *);
static void (*r_glGetIntegerv)(GLenum, GLint *);
static void (*r_glBindTexture)(GLenum, GLuint);
static void (*r_glCompressedTexSubImage2D)(GLenum, GLint, GLint, GLint, GLsizei, GLsizei, GLenum, GLsizei, const void *);
static void (*r_glCompressedTexImage2D)(GLenum, GLint, GLenum, GLsizei, GLsizei, GLint, GLsizei, const void *);
static void (*r_glBindBuffer)(GLenum, GLuint);
static void *(*r_glMapBufferRange)(GLenum, GLintptr, GLsizeiptr, GLbitfield);
static GLboolean (*r_glUnmapBuffer)(GLenum);
static GLenum (*r_glGetError)(void);
// the next ones in the chain (the game's calls go on to them)
static void (*n_glTexImage2D)(GLenum, GLint, GLint, GLsizei, GLsizei, GLint, GLenum, GLenum, const void *);
static void (*n_glTexStorage2D)(GLenum, GLsizei, GLenum, GLsizei, GLsizei);
static void (*n_glCompressedTexImage2D)(GLenum, GLint, GLenum, GLsizei, GLsizei, GLint, GLsizei, const void *);
static void (*n_glCompressedTexSubImage2D)(GLenum, GLint, GLint, GLint, GLsizei, GLsizei, GLenum, GLsizei, const void *);
static void (*n_glBindTexture)(GLenum, GLuint);
static void (*n_glDeleteTextures)(GLsizei, const GLuint *);
static void (*n_glDrawArrays)(GLenum, GLint, GLsizei);
static void (*n_glDrawArraysInstanced)(GLenum, GLint, GLsizei, GLsizei);
static void (*n_glDrawElements)(GLenum, GLsizei, GLenum, const void *);
static void (*n_glDrawElementsInstanced)(GLenum, GLsizei, GLenum, const void *, GLsizei);
static void (*n_glDrawElementsBaseVertex)(GLenum, GLsizei, GLenum, const void *, GLint);
static void (*n_glDrawElementsInstancedBaseVertex)(GLenum, GLsizei, GLenum, const void *, GLsizei, GLint);
static void (*n_glDrawRangeElements)(GLenum, GLuint, GLuint, GLsizei, GLenum, const void *);
static void (*n_glGetTexLevelParameteriv)(GLenum, GLint, GLenum, GLint *);
static void (*n_glGetCompressedTexImage)(GLenum, GLint, void *);
static void (*n_glCopyImageSubData)(GLuint, GLenum, GLint, GLint, GLint, GLint, GLuint, GLenum, GLint, GLint, GLint,
                                    GLint, GLsizei, GLsizei, GLsizei);

// the atlases held as ASTC: few (30 on 2m_final), looked up by name
#define MAX_OWNED 256
typedef struct {
  GLuint name;
  GLenum bc;      // the game's format
  int w, h;       // level 0
  int pending;    // writes not uploaded yet
  int seq;        // the how-many-th atlas of the run (the diagnosis matches atlases of two starts by it)
  uint8_t *edge[16][2];  // a level's last block row [0] / column [1] when partial (edge_upload), GL thread
} owned;
static owned own[MAX_OWNED];
static int nown, own_seq;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t work_cv = PTHREAD_COND_INITIALIZER, done_cv = PTHREAD_COND_INITIALIZER,
                      room_cv = PTHREAD_COND_INITIALIZER;
static atomic_int pending_all;  // writes queued or encoded, not uploaded

// every other texture made in a BC format (the game's GPU compression test among them): copies into them are skipped
// in ASTC mode, as on Mali: the test fails and the game compresses on the CPU, through uploads we see
static GLuint *bc_names;
static int n_bc, cap_bc;
static void bc_add(GLuint name) {  // under lock
  for (int i = 0; i < n_bc; i++)
    if (bc_names[i] == name) return;
  if (n_bc == cap_bc) {
    GLuint *g = realloc(bc_names, (cap_bc ? cap_bc * 2 : 64) * sizeof *g);
    if (!g) return;
    bc_names = g;
    cap_bc = cap_bc ? cap_bc * 2 : 64;
  }
  bc_names[n_bc++] = name;
}
static int bc_has(GLuint name) {  // under lock
  for (int i = 0; i < n_bc; i++)
    if (bc_names[i] == name) return 1;
  return 0;
}
static int is_bc(GLenum f) { return (f >= 0x83F0 && f <= 0x83F3) || (f >= 0x8C4C && f <= 0x8C4F) || (f >= 0x8DBB && f <= 0x8DBE); }

static owned *find(GLuint name) {  // under lock
  for (int i = 0; i < nown; i++)
    if (own[i].name == name) return &own[i];
  return NULL;
}

typedef struct job {
  struct job *next;
  GLuint tex;
  GLenum target, bc;
  int level, x, y, w, h;  // the game's region (BC blocks: w, h multiples of 4 or the level's edge)
  int ow, oh;             // the ASTC region uploaded (whole 8x8 blocks, or to the level's edge)
  uint8_t *src;           // the game's BC blocks
  uint8_t *px;            // or the pixels they were made of (tex_astc_source_add): 64 bytes a 4x4 block, in order
  size_t src_size;
  uint8_t *out;           // ASTC blocks
  size_t out_size;
  int ok;
} job;
static job *todo_head, *todo_tail, *done_head;
static size_t queued_bytes;
#define QUEUE_LIMIT (96u << 20)  // BC bytes waiting: the game waits beyond this

// stats
static unsigned long st_writes, st_unaligned, st_pixels, st_failed, st_glerr, st_cached, st_saved;
static double st_encode_s;
static int64_t st_bc_bytes, st_astc_bytes;

static double now_s(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec + t.tv_nsec * 1e-9;
}

// BC blocks (bw x bh) -> RGBA pixels of a W x H image (W, H >= bw*4, bh*4), the rest copied from the last column / row
static void decode(GLenum bc, const uint8_t *src, int bw, int bh, uint8_t *rgba, int W, int H) {
  int sbb = bc == BC3 ? 16 : 8;
  GLenum f = bc == BC1_RGB ? BC1_RGB : bc;
  uint8_t px[64];
  for (int by = 0; by < bh; by++)
    for (int bx = 0; bx < bw; bx++) {
      etc2DecodeBCBlock(f, src + ((size_t)by * bw + bx) * sbb, px);
      for (int r = 0; r < 4; r++) memcpy(rgba + ((size_t)(by * 4 + r) * W + bx * 4) * 4, px + r * 16, 16);
    }
  int w = bw * 4, h = bh * 4;
  for (int y = 0; y < h; y++)
    for (int x = w; x < W; x++) memcpy(rgba + ((size_t)y * W + x) * 4, rgba + ((size_t)y * W + w - 1) * 4, 4);
  for (int y = h; y < H; y++) memcpy(rgba + (size_t)y * W * 4, rgba + (size_t)(h - 1) * W * 4, (size_t)W * 4);
}

// ---- the source pixels of the game's BC blocks (tex/direct.c)
// One compression of the game: its BC bytes (as a 64-bit hash and a size) and the pixels of each block in the order
// of the bytes. Taken by the upload of the same bytes; kept at most SRC_LIMIT bytes of pixels, the oldest go first
// (an upload that finds none decodes the BC blocks, as without this).
typedef struct src_rec {
  struct src_rec *next, *older, *newer;
  uint64_t hash;
  size_t size, px_bytes;
  double made;
  uint8_t *px;
} src_rec;
#define SRC_BUCKETS 65536
#define SRC_LIMIT ((size_t)1536 << 20)
static src_rec *src_table[SRC_BUCKETS], *src_oldest, *src_newest;
static size_t src_bytes, src_peak;
static unsigned long st_src_add, st_src_hit, st_src_miss, st_src_drop, st_lvl_src[8], st_lvl_bc[8];
static pthread_mutex_t src_lock = PTHREAD_MUTEX_INITIALIZER;

static uint64_t hash_bytes(const uint8_t *p, size_t n) {  // FNV-1a over 8-byte words
  uint64_t h = 1469598103934665603ull;
  size_t i = 0;
  for (; i + 8 <= n; i += 8) {
    uint64_t w;
    memcpy(&w, p + i, 8);
    h = (h ^ w) * 1099511628211ull;
  }
  for (; i < n; i++) h = (h ^ p[i]) * 1099511628211ull;
  return h ^ n;
}

static void src_unlink(src_rec *r) {  // under src_lock
  src_rec **b = &src_table[r->hash % SRC_BUCKETS];
  while (*b != r) b = &(*b)->next;
  *b = r->next;
  if (r->older) r->older->newer = r->newer;
  else src_oldest = r->newer;
  if (r->newer) r->newer->older = r->older;
  else src_newest = r->older;
  src_bytes -= r->px_bytes;
}

void tex_astc_source_add(const tex_src_block *b, size_t n, int bytes) {
  // the blocks in the order of their bytes; the call's bytes must be one run without gaps
  const uint8_t *lo = b[0].dst, *hi = b[0].dst;
  for (size_t i = 1; i < n; i++) {
    if (b[i].dst < lo) lo = b[i].dst;
    if (b[i].dst > hi) hi = b[i].dst;
  }
  size_t size = (size_t)(hi - lo) + (size_t)bytes;
  if (size != n * (size_t)bytes) return;
  src_rec *r = malloc(sizeof *r);
  uint8_t *px = malloc(n * 64);
  if (!r || !px) {
    free(r);
    free(px);
    return;
  }
  for (size_t i = 0; i < n; i++) memcpy(px + (size_t)(b[i].dst - lo) / (size_t)bytes * 64, b[i].px, 64);
  r->hash = hash_bytes(lo, size);
  r->size = size;
  r->px_bytes = n * 64;
  r->made = now_s();
  r->px = px;
  pthread_mutex_lock(&src_lock);
  src_rec **bk = &src_table[r->hash % SRC_BUCKETS];
  r->next = *bk;
  *bk = r;
  r->older = src_newest;
  r->newer = NULL;
  if (src_newest) src_newest->newer = r;
  else src_oldest = r;
  src_newest = r;
  src_bytes += n * 64;
  if (src_bytes > src_peak) src_peak = src_bytes;
  st_src_add++;
  src_rec *drop = NULL;
  while (src_bytes > SRC_LIMIT && src_oldest) {
    src_rec *o = src_oldest;
    src_unlink(o);
    o->next = drop;
    drop = o;
    st_src_drop++;
  }
  pthread_mutex_unlock(&src_lock);
  while (drop) {
    src_rec *o = drop;
    drop = o->next;
    free(o->px);
    free(o);
  }
}

// Compressions not uploaded within 30 s are not for an atlas (after loading, 393 of them held 664 MB): dropped.
static void src_expire(void) {
  double t = now_s();
  src_rec *drop = NULL;
  pthread_mutex_lock(&src_lock);
  while (src_oldest && t - src_oldest->made > 30) {
    src_rec *o = src_oldest;
    src_unlink(o);
    o->next = drop;
    drop = o;
    st_src_drop++;
  }
  pthread_mutex_unlock(&src_lock);
  while (drop) {
    src_rec *o = drop;
    drop = o->next;
    free(o->px);
    free(o);
  }
}

// the pixels of these uploaded BC bytes, if the game's compression of them was kept (taken out of the store)
static uint8_t *src_take(const uint8_t *data, size_t size) {
  if (!src_on) return NULL;
  uint64_t h = hash_bytes(data, size);
  uint8_t *px = NULL;
  pthread_mutex_lock(&src_lock);
  for (src_rec *r = src_table[h % SRC_BUCKETS]; r; r = r->next)
    if (r->hash == h && r->size == size) {
      src_unlink(r);
      px = r->px;
      free(r);
      break;
    }
  if (px) st_src_hit++;
  else st_src_miss++;
  pthread_mutex_unlock(&src_lock);
  return px;
}

// The game's YCoCg-DXT (BitmapFormat::CustomBC3_YCoCg_A, "high-quality" texture compression; shaders *-ycocg):
// BC3 with Co, Cg in red and green, a chroma scale in blue (the same in both color endpoints of a block: one scale per
// 4x4 block) and luma in alpha. Told from plain BC3 by that: in 98 % of the blocks with two colors both endpoints have
// the same blue, and it is a scale the game writes (5 bits: 0, 1 or 3 for x1, x2, x4; plain sprites have all 32
// values). 357 of 400 BC3 writes in that mode; none in "low-quality".
static int is_ycocg(const uint8_t *bc3, size_t blocks) {
  size_t two = 0, same = 0;
  for (size_t b = 0; b < blocks; b++) {
    const uint8_t *c = bc3 + b * 16 + 8;
    uint16_t c0 = (uint16_t)(c[0] | c[1] << 8), c1 = (uint16_t)(c[2] | c[3] << 8);
    if (c0 == c1) continue;
    two++;
    int blue = c0 & 31;
    if (blue == (c1 & 31) && (blue == 0 || blue == 1 || blue == 3)) same++;
  }
  return two > 16 && same * 100 >= two * 98;
}

// YCoCg pixels: one chroma scale for each 8x8 ASTC block (the game's is per 4x4: four of them in one ASTC block),
// the smallest that holds the block's chroma; Co, Cg scaled again. The shader's colors stay (to 8 bits).
static void ycocg_even(uint8_t *rgba, int W, int H) {
  for (int by = 0; by < H; by += 8)
    for (int bx = 0; bx < W; bx += 8) {
      float m = 0;
      for (int y = by; y < by + 8; y++)
        for (int x = bx; x < bx + 8; x++) {
          const uint8_t *p = rgba + ((size_t)y * W + x) * 4;
          float s = 1.f / (31.875f * (p[2] / 255.f) + 1.f);
          float a = fabsf((p[0] / 255.f - 0.50196f) * s), b = fabsf((p[1] / 255.f - 0.50196f) * s);
          if (a > m) m = a;
          if (b > m) m = b;
        }
      float sp = m / 0.49f;
      if (sp < 1.f / 32.875f) sp = 1.f / 32.875f;
      if (sp > 1) sp = 1;
      int z = (int)floorf((1.f / sp - 1.f) / 31.875f * 255.f);
      z = z < 0 ? 0 : z > 255 ? 255 : z;
      sp = 1.f / (31.875f * z / 255.f + 1.f);
      for (int y = by; y < by + 8; y++)
        for (int x = bx; x < bx + 8; x++) {
          uint8_t *p = rgba + ((size_t)y * W + x) * 4;
          float s = 1.f / (31.875f * (p[2] / 255.f) + 1.f);
          for (int c = 0; c < 2; c++) {
            int q = (int)lrintf(((p[c] / 255.f - 0.50196f) * s / sp + 0.50196f) * 255.f);
            p[c] = (uint8_t)(q < 0 ? 0 : q > 255 ? 255 : q);
          }
          p[2] = (uint8_t)z;
        }
    }
}

// the source pixels of bw x bh blocks (64 bytes each, in order) -> RGBA rows of W x H, padded as decode does
static void pixels(const uint8_t *px, int bw, int bh, uint8_t *rgba, int W, int H) {
  for (int by = 0; by < bh; by++)
    for (int bx = 0; bx < bw; bx++) {
      const uint8_t *b = px + ((size_t)by * bw + bx) * 64;
      for (int r = 0; r < 4; r++) memcpy(rgba + ((size_t)(by * 4 + r) * W + bx * 4) * 4, b + r * 16, 16);
    }
  int w = bw * 4, h = bh * 4;
  for (int y = 0; y < h; y++)
    for (int x = w; x < W; x++) memcpy(rgba + ((size_t)y * W + x) * 4, rgba + ((size_t)y * W + w - 1) * 4, 4);
  for (int y = h; y < H; y++) memcpy(rgba + (size_t)y * W * 4, rgba + (size_t)(h - 1) * W * 4, (size_t)W * 4);
}

static void *worker(void *arg) {
  (void)arg;
  size_t cap = 0;
  uint8_t *rgba = NULL;
  int released = 1;
  for (;;) {
    pthread_mutex_lock(&lock);
    while (!todo_head) {
      // Idle 2 s (the game has loaded): the image buffer and the encoder contexts go back to the system. Kept, they
      // were ~0.5 GB of the process (7 threads; a whole mip level is 64-256 MB of RGBA).
      struct timespec until;
      clock_gettime(CLOCK_REALTIME, &until);
      until.tv_sec += 2;
      if (pthread_cond_timedwait(&work_cv, &lock, &until) == ETIMEDOUT && !todo_head && (rgba || !released)) {
        pthread_mutex_unlock(&lock);
        free(rgba);
        rgba = NULL;
        cap = 0;
        fn_astc_release();
        released = 1;
        pthread_mutex_lock(&lock);
      }
    }
    released = 0;
    job *j = todo_head;
    todo_head = j->next;
    if (!todo_head) todo_tail = NULL;
    pthread_mutex_unlock(&lock);
    double t0 = now_s();
    int bw = (j->w + 3) / 4, bh = (j->h + 3) / 4, W = (j->ow + 7) / 8 * 8, H = (j->oh + 7) / 8 * 8;
    if (W < bw * 4) W = (bw * 4 + 7) / 8 * 8;
    if (H < bh * 4) H = (bh * 4 + 7) / 8 * 8;
    size_t need = (size_t)W * H * 4;
    if (need > cap) {
      free(rgba);
      rgba = malloc(need);
      cap = rgba ? need : 0;
    }
    j->out_size = (size_t)(W / 8) * (H / 8) * 16;
    j->out = rgba ? malloc(j->out_size) : NULL;
    if (j->out) {
      if (j->px) pixels(j->px, bw, bh, rgba, W, H);  // the game's source pixels
      else decode(j->bc, j->src, bw, bh, rgba, W, H);
      int yc = !j->px && j->bc == BC3 && preset == -1 && is_ycocg(j->src, (size_t)bw * bh);
      if (yc) ycocg_even(rgba, W, H);
      // Sprites with alpha (BC3: dust, smoke, the player color masks) searched on to 30 dB: the first block found
      // left blocky dust and flickering masks (alpha 35.8 dB, 0.34 % of texels off by > 32; to 30 dB 38.1 dB, 0.20 %;
      // 2026-12-15). astcenc's "fastest" (39.8 dB) took 2 Mpx/s a core on the whole atlases: a first start of 25 min.
      int p = (yc || j->bc == BC3) && preset == -1 ? -2 : preset;
      j->ok = fn_astc_encode(rgba, W, H, 8, 8, 0, p, j->out, j->out_size);
    }
    double dt = now_s() - t0;
    pthread_mutex_lock(&lock);
    st_encode_s += dt;
    queued_bytes -= j->src_size;
    free(j->src);
    free(j->px);
    j->src = NULL;
    j->px = NULL;
    j->next = done_head;
    done_head = j;
    pthread_cond_broadcast(&done_cv);
    pthread_cond_broadcast(&room_cv);
    pthread_mutex_unlock(&lock);
  }
  return NULL;
}

static void start_workers(void) {
  static int started;
  if (started) return;
  started = 1;
  long n = sysconf(_SC_NPROCESSORS_ONLN) - 1;
  if (n < 1) n = 1;
  if (n > 8) n = 8;
  for (long i = 0; i < n; i++) {
    pthread_t t;
    pthread_create(&t, NULL, worker, NULL);
    pthread_setname_np(t, "fn-astc");
    pthread_detach(t);
  }
  FNLOG(FNLOG_TEX, "astc: %ld encoding threads", n);
}

static GLenum binding_of(GLenum target) { return target == GL_TEXTURE_2D ? GL_TEXTURE_BINDING_2D : 0; }

// Adreno takes a partial block (a level not a multiple of 8) only in an upload that reaches the level's bottom-right
// corner (x + w = width and y + h = height; tests on Adreno 830: 16x4 at the bottom edge is GL_INVALID_OPERATION,
// the same row to the right edge is not). So a level's partial last block row and column are kept here as they were
// written, and a write into them goes as a strip from it to the corner. Blocks not written yet: transparent.
static const uint8_t VOID_BLOCK[16] = {0xFC, 0xFD, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF};  // void extent, (0,0,0,0)

static uint8_t *edge_get(owned *o, int level, int col, int blocks) {
  if (level < 0 || level >= 16) return NULL;
  uint8_t **e = &o->edge[level][col];
  if (!*e && (*e = malloc((size_t)blocks * 16)))
    for (int i = 0; i < blocks; i++) memcpy(*e + i * 16, VOID_BLOCK, 16);
  return *e;
}

static void edge_free(owned *o) {
  for (int l = 0; l < 16; l++)
    for (int c = 0; c < 2; c++) free(o->edge[l][c]), o->edge[l][c] = NULL;
}

// ---------------------------------------------------------------- diagnosis of the atlas cache (FN_ASTC_DIAG=<dir>)
// A broken picture after a start from the cache on Adreno 610 (2026-12-17; right without the cache): the blocks read
// back from the GPU for the cache are suspected. With FN_ASTC_DIAG every ASTC block that goes to the GPU is also
// written into <dir>/astc-spool.bin (the truth); the cache readback is compared with it block by block (and, on
// OpenGL ES, two other ways of reading are tried), differing blocks are logged into <dir>/astc-diag.txt and replaced by
// the truth in what the game caches. "idle" lines mark the atlas work done (the launcher's diagnostic run waits for them).
// Start 2 (FN_ASTC_DIAG_SPOOL=2, from the cache) keeps its own truth in astc-spool2.bin and has start 1's (the spool
// and astc-spool.idx, written at each "idle" of start 1). At each "idle" every level of every atlas is read back from
// the GPU (all levels, the mips too) and compared with both: a broken picture after a start from the cache on Mali and
// Adreno 610 while the cache itself is right (2026-12-20).
typedef struct {
  unsigned tex;
  int level, bw, bh;
  off_t off;
  uint8_t *bits;  // blocks written
} spool_lvl;
static int diag_fd = -1;
static FILE *diag_f;
static spool_lvl *spool;
static int nspool, cspool;
static off_t spool_end;
static pthread_mutex_t spool_lock = PTHREAD_MUTEX_INITIALIZER;
static unsigned long dg_levels, dg_bad_levels, dg_blocks, dg_bad_blocks, dg_alt_ok[3];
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
static double now_s(void);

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

static void diag_init(void) {
  const char *d = getenv("FN_ASTC_DIAG");
  if (!d || !*d) return;
  snprintf(diag_dir, sizeof diag_dir, "%s", d);
  diag_t0 = now_s();
  char path[1024];
  const char *sp = getenv("FN_ASTC_DIAG_SPOOL");  // 0: no truth kept; 2: start 2 (start 1's truth kept aside)
  diag_run = sp && atoi(sp) == 2 ? 2 : 1;
  snprintf(path, sizeof path, "%s/%s", d, diag_run == 2 ? "astc-spool2.bin" : "astc-spool.bin");
  if (!sp || atoi(sp)) diag_fd = open(path, O_RDWR | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
  snprintf(path, sizeof path, "%s/astc-diag.txt", d);
  diag_f = fopen(path, "a");
  if (diag_f) setvbuf(diag_f, NULL, _IOLBF, 0);
  if (diag_f) fprintf(diag_f, "start: %d, spool %s\n", diag_run, diag_fd >= 0 ? "on" : sp && !atoi(sp) ? "off" : "FAILED");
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
static void spool_put(unsigned tex, int level, int lw, int lh, int x, int y, int w, int h, const uint8_t *blocks,
                      int rb) {
  if (diag_fd < 0) return;
  pthread_mutex_lock(&spool_lock);
  spool_lvl *l = spool_get(tex, level, lw, lh);
  if (l && l->bits) {
    int bx = x / 8, by = y / 8, cw = (w + 7) / 8, ch = (h + 7) / 8;
    if (bx + cw > l->bw) cw = l->bw - bx;
    if (by + ch > l->bh) ch = l->bh - by;
    for (int r = 0; r < ch; r++) {
      if (pwrite(diag_fd, blocks + (size_t)r * rb * 16, (size_t)cw * 16, l->off + ((off_t)(by + r) * l->bw + bx) * 16) < 0)
        break;
      for (int c = 0; c < cw; c++) {
        size_t i = (size_t)(by + r) * l->bw + bx + c;
        l->bits[i / 8] |= (uint8_t)(1 << (i % 8));
      }
    }
  }
  pthread_mutex_unlock(&spool_lock);
}

static void spool_forget(unsigned tex) {
  if (diag_fd < 0) return;
  pthread_mutex_lock(&spool_lock);
  for (int i = 0; i < nspool; i++)
    if (spool[i].tex == tex) spool[i].tex = 0;
  pthread_mutex_unlock(&spool_lock);
}

// GPU blocks of a level (bw x bh) against the truth: 0 equal, else the differing written blocks (logged under `how`);
// fix: those are replaced by the truth. -1: no truth for it.
static long truth_check(int fd, off_t off, const uint8_t *bits, unsigned tex, int level, int lw, int lh,
                        uint8_t *blocks, const char *how, int fix);

static long spool_check(unsigned tex, int level, int lw, int lh, uint8_t *blocks, const char *how, int fix) {
  if (diag_fd < 0) return -1;
  pthread_mutex_lock(&spool_lock);
  spool_lvl *l = spool_find(tex, level);
  int bw = (lw + 7) / 8, bh = (lh + 7) / 8;
  if (!l || l->bw != bw || l->bh != bh || !l->bits) {
    pthread_mutex_unlock(&spool_lock);
    if (diag_f) fprintf(diag_f, "%s: atlas %u level %d %dx%d: no truth\n", how, tex, level, lw, lh);
    return -1;
  }
  long bad = truth_check(diag_fd, l->off, l->bits, tex, level, lw, lh, blocks, how, fix);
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

static void diag_count(long bad, long blocks) {
  if (bad < 0) return;
  dg_levels++;
  dg_blocks += (unsigned long)blocks;
  if (bad) dg_bad_levels++, dg_bad_blocks += (unsigned long)bad;
}

// Blocks (x, y)..(x + w, y + h) of a level, bw blocks a row: the edge copies of the level take the ones on its
// partial last row / column.
static void edge_note(owned *o, int level, int lw, int lh, int x, int y, int w, int h, const uint8_t *blocks, int bw) {
  int nbx = (lw + 7) / 8, nby = (lh + 7) / 8, bx = x / 8, by = y / 8, cw = (w + 7) / 8, ch = (h + 7) / 8;
  if (lh % 8 && y + h == lh) {
    uint8_t *row = edge_get(o, level, 0, nbx);
    if (row) memcpy(row + bx * 16, blocks + (size_t)(ch - 1) * bw * 16, (size_t)cw * 16);
  }
  if (lw % 8 && x + w == lw) {
    uint8_t *col = edge_get(o, level, 1, nby);
    if (col)
      for (int r = 0; r < ch; r++) memcpy(col + (by + r) * 16, blocks + ((size_t)r * bw + cw - 1) * 16, 16);
  }
}

static GLenum edge_upload(owned *o, job *j) {
  int lw = o->w >> j->level, lh = o->h >> j->level;
  if (lw < 1) lw = 1;
  if (lh < 1) lh = 1;
  int bw = (j->ow + 7) / 8;
  spool_put(o->name, j->level, lw, lh, j->x, j->y, j->ow, j->oh, j->out, bw);
  edge_note(o, j->level, lw, lh, j->x, j->y, j->ow, j->oh, j->out, bw);
  int pw = j->ow % 8 != 0, ph = j->oh % 8 != 0;  // partial blocks: only at the level's edge (queue_write)
  if ((!pw && !ph) || (j->x + j->ow == lw && j->y + j->oh == lh)) {
    r_glCompressedTexSubImage2D(GL_TEXTURE_2D, j->level, j->x, j->y, j->ow, j->oh, ASTC_8X8, (GLsizei)j->out_size,
                                j->out);
    return r_glGetError();
  }
  GLenum err = 0, e;
  int mw = pw ? j->ow & ~7 : j->ow, mh = ph ? j->oh & ~7 : j->oh;  // whole blocks
  if (mw > 0 && mh > 0) {
    uint8_t *m = j->out;
    if (mw != j->ow) {  // rows of fewer blocks
      m = malloc((size_t)(mw / 8) * (mh / 8) * 16);
      if (m)
        for (int r = 0; r < mh / 8; r++) memcpy(m + (size_t)r * (mw / 8) * 16, j->out + (size_t)r * bw * 16, (size_t)mw / 8 * 16);
    }
    if (m) {
      r_glCompressedTexSubImage2D(GL_TEXTURE_2D, j->level, j->x, j->y, mw, mh, ASTC_8X8, (mw / 8) * (mh / 8) * 16, m);
      if ((e = r_glGetError())) err = e;
      if (m != j->out) free(m);
    }
  }
  uint8_t *row = ph ? o->edge[j->level][0] : NULL, *col = pw ? o->edge[j->level][1] : NULL;
  if (row) {  // the partial row from x to the corner
    int x = j->x, y = j->y + mh;
    r_glCompressedTexSubImage2D(GL_TEXTURE_2D, j->level, x, y, lw - x, lh - y, ASTC_8X8, (lw - x + 7) / 8 * 16,
                                row + x / 8 * 16);
    if ((e = r_glGetError())) err = e;
  }
  if (col) {  // the partial column from y to the corner
    int x = j->x + mw, y = j->y;
    r_glCompressedTexSubImage2D(GL_TEXTURE_2D, j->level, x, y, lw - x, lh - y, ASTC_8X8, (lh - y + 7) / 8 * 16,
                                col + y / 8 * 16);
    if ((e = r_glGetError())) err = e;
  }
  return err;
}

// Uploads the finished writes (GL thread). wait_tex: also waits for that texture's (UINT32_MAX: everything).
static void drain(GLuint wait_tex) {
  for (;;) {
    pthread_mutex_lock(&lock);
    job *list = done_head;
    done_head = NULL;
    int must_wait = 0;
    if (!list && wait_tex) {
      if (wait_tex == UINT32_MAX) must_wait = atomic_load(&pending_all) > 0;
      else {
        owned *o = find(wait_tex);
        must_wait = o && o->pending > 0;
      }
      if (must_wait) pthread_cond_wait(&done_cv, &lock);
    }
    pthread_mutex_unlock(&lock);
    if (!list) {
      if (!must_wait) return;
      continue;
    }
    if (vk_put) {  // nvk: its own upload of the blocks
      for (job *j = list, *next; j; j = next) {
        next = j->next;
        pthread_mutex_lock(&lock);
        owned *o = find(j->tex);
        if (o) o->pending--;
        pthread_mutex_unlock(&lock);
        if (o && j->ok) {
          if (diag_fd >= 0) {
            int lw = o->w >> j->level, lh = o->h >> j->level;
            spool_put(j->tex, j->level, lw < 1 ? 1 : lw, lh < 1 ? 1 : lh, j->x, j->y, j->ow, j->oh, j->out,
                      (j->ow + 7) / 8);
          }
          vk_put(j->tex, j->level, j->x, j->y, j->ow, j->oh, j->out, j->out_size);
          st_astc_bytes += (int64_t)j->out_size;
        } else if (o) {
          st_failed++;
        }
        free(j->out);
        free(j);
        atomic_fetch_sub(&pending_all, 1);
      }
      continue;
    }
    GLint bound = 0, pbo = 0;
    r_glGetIntegerv(GL_TEXTURE_BINDING_2D, &bound);
    r_glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &pbo);
    if (pbo) r_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
    GLuint cur = (GLuint)bound;
    for (job *j = list, *next; j; j = next) {
      next = j->next;
      pthread_mutex_lock(&lock);
      owned *o = find(j->tex);
      if (o) o->pending--;
      pthread_mutex_unlock(&lock);
      if (o && j->ok) {
        if (cur != j->tex) r_glBindTexture(GL_TEXTURE_2D, cur = j->tex);
        GLenum err = edge_upload(o, j);
        if (err && st_glerr++ < 10)
          FNLOG(FNLOG_TEX, "astc: upload into atlas %u level %d (%d,%d) %dx%d of %dx%d: GL error 0x%x", j->tex, j->level,
                j->x, j->y, j->ow, j->oh, o->w >> j->level, o->h >> j->level, err);
        st_astc_bytes += (int64_t)j->out_size;
      } else if (o) {
        st_failed++;
      }
      free(j->out);
      free(j);
      atomic_fetch_sub(&pending_all, 1);
    }
    if (cur != (GLuint)bound) r_glBindTexture(GL_TEXTURE_2D, (GLuint)bound);
    if (pbo) r_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, (GLuint)pbo);
    fngl_bind_cache_reset();  // our own binds: the binding filter forgets (fngl.c)
  }
}

// the texture being created is an atlas: Atlas::createBitmap up the call chain
static int from_atlas(void) {
  void **fp = __builtin_frame_address(0);
  for (int i = 0; i < 12 && fp; i++) {
    uintptr_t ra = (uintptr_t)fp[1];
    if (ra > create_a && ra <= create_e) return 1;
    void **next = fp[0];
    if (next <= fp) break;
    fp = next;
  }
  return 0;
}

static int wanted(GLenum bc) { return bc == BC3 || (mode == 1 && (bc == BC1_RGB || bc == BC1_RGBA)); }

static GLuint bound_tex(GLenum target) {
  GLint t = 0;
  GLenum b = binding_of(target);
  if (b) r_glGetIntegerv(b, &t);
  return (GLuint)t;
}

// 16 bytes: an ASTC void-extent block of transparent black (what the atlas holds before the game's writes)
static const uint8_t void_block[16] = {0xFC, 0xFD, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0, 0, 0, 0, 0, 0};

static void alloc_astc(GLenum target, GLint level, GLsizei w, GLsizei h) {
  size_t n = (size_t)((w + 7) / 8) * ((h + 7) / 8) * 16;
  uint8_t *z = malloc(n ? n : 16);
  if (!z) return;
  for (size_t i = 0; i < n; i += 16) memcpy(z + i, void_block, 16);
  GLint pbo = 0;
  r_glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &pbo);
  if (pbo) r_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
  r_glCompressedTexImage2D(target, level, ASTC_8X8, w, h, 0, (GLsizei)n, z);
  if (pbo) r_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, (GLuint)pbo);
  free(z);
}

// a new atlas level: ASTC if it is one of ours; returns 1 when done here
static int take_level(GLenum target, GLint level, GLenum bc, GLsizei w, GLsizei h) {
  if (target != GL_TEXTURE_2D) return 0;
  GLuint name = bound_tex(target);
  pthread_mutex_lock(&lock);
  owned *o = find(name);
  if (!o && level == 0 && wanted(bc) && from_atlas() && nown < MAX_OWNED) {
    o = &own[nown++];
    *o = (owned){name, bc, w, h, 0, ++own_seq};
  } else if (o && level == 0) {
    edge_free(o);  // the texture made again: its old edges go
  }
  if (!o && is_bc(bc)) bc_add(name);
  pthread_mutex_unlock(&lock);
  if (!o) return 0;
  start_workers();
  alloc_astc(target, level, w, h);
  return 1;
}

static void a_glTexImage2D(GLenum target, GLint level, GLint ifmt, GLsizei w, GLsizei h, GLint border, GLenum f,
                           GLenum type, const void *data) {
  if (!data && take_level(target, level, (GLenum)ifmt, w, h)) return;
  if (data && is_bc((GLenum)ifmt)) {
    GLuint name = bound_tex(target);
    pthread_mutex_lock(&lock);
    bc_add(name);
    pthread_mutex_unlock(&lock);
  }
  n_glTexImage2D(target, level, ifmt, w, h, border, f, type, data);
}

static void a_glTexStorage2D(GLenum target, GLsizei levels, GLenum fmt, GLsizei w, GLsizei h) {
  GLuint name = bound_tex(target);
  int mine = 0;
  if (target == GL_TEXTURE_2D && wanted(fmt) && from_atlas()) {
    pthread_mutex_lock(&lock);
    if (!find(name) && nown < MAX_OWNED) {
      own[nown++] = (owned){name, fmt, w, h, 0, ++own_seq};
      mine = 1;
    }
    pthread_mutex_unlock(&lock);
  }
  if (!mine) {
    if (is_bc(fmt)) {
      pthread_mutex_lock(&lock);
      bc_add(name);
      pthread_mutex_unlock(&lock);
    }
    n_glTexStorage2D(target, levels, fmt, w, h);
    return;
  }
  start_workers();
  void (*storage)(GLenum, GLsizei, GLenum, GLsizei, GLsizei) = driver("glTexStorage2D");
  storage(target, levels, ASTC_8X8, w, h);
}

// The game's bytes (may be in an unpack buffer): a malloc'ed copy.
static uint8_t *copy_data(const void *data, size_t size) {
  uint8_t *c = malloc(size ? size : 1);
  if (!c) return NULL;
  if (vk_put) {
    memcpy(c, data, size);
    return c;
  }
  GLint pbo = 0;
  r_glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &pbo);
  if (!pbo) {
    memcpy(c, data, size);
    return c;
  }
  void *p = r_glMapBufferRange(GL_PIXEL_UNPACK_BUFFER, (GLintptr)data, (GLsizeiptr)size, GL_MAP_READ_BIT);
  if (!p) {
    free(c);
    return NULL;
  }
  memcpy(c, p, size);
  r_glUnmapBuffer(GL_PIXEL_UNPACK_BUFFER);
  return c;
}

// The game's atlas cache (atlas-cache.dat) with ASTC atlases: a level read back is given to the game as a header and
// the level's ASTC blocks in place of its BC bytes (fewer: BC1 holds 4 bits a pixel, ASTC 8x8 2); the game writes them
// back on its next start and they go to the texture as they are. Changing the mode drops the cache (the launcher).
static const char MAGIC[8] = {'F', 'N', 'A', 'S', 'T', 'C', '8', 1};
typedef struct {
  char magic[8];
  uint32_t w, h, size;  // the level, its ASTC bytes after this header
} cache_head;

// A level as it was cached (the header): uploaded at once. Returns 1 when it was one.
static int cached_level(owned *o, GLint level, const uint8_t *data, size_t size) {
  if (size < sizeof(cache_head) || memcmp(data, MAGIC, 8)) return 0;
  cache_head hd;
  memcpy(&hd, data, sizeof hd);
  int lw = o->w >> level, lh = o->h >> level;
  if (lw < 1) lw = 1;
  if (lh < 1) lh = 1;
  if ((int)hd.w != lw || (int)hd.h != lh || hd.size != (uint32_t)((lw + 7) / 8) * ((lh + 7) / 8) * 16 ||
      sizeof hd + hd.size > size) {
    FNLOG(FNLOG_TEX, "astc: a cached level of atlas %u does not fit (%ux%u, %u bytes)", o->name, hd.w, hd.h, hd.size);
    return 1;  // not BC either: dropped
  }
  drain(o->name);
  const uint8_t *blocks = data + sizeof hd;
  int bw = (lw + 7) / 8;
  spool_put(o->name, level, lw, lh, 0, 0, lw, lh, blocks, bw);
  // In pieces of 64 x 64 blocks (512 px), as the first start writes it (0.442: suspected for the wrong picture from the
  // cache on Adreno 610; the cause was the BC4 / BC5 masks cached as zeros, fngl_tex_eac_to_bc). Partial edge blocks go
  // last, in strips that reach the level's corner (Adreno 830's rule, edge_upload).
  int fw = lw / 8, fh = lh / 8;
  uint8_t *piece = malloc((size_t)64 * 64 * 16 > (size_t)(bw + (lh + 7) / 8) * 16 ? (size_t)64 * 64 * 16
                                                                                  : (size_t)(bw + (lh + 7) / 8) * 16);
  if (!piece) return 1;
  GLint pbo = 0;
  if (!vk_put) {
    r_glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &pbo);
    if (pbo) r_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
  }
  for (int by = 0; by < fh; by += 64)
    for (int bx = 0; bx < fw; bx += 64) {
      int cw = bx + 64 > fw ? fw - bx : 64, ch = by + 64 > fh ? fh - by : 64;
      for (int r = 0; r < ch; r++) memcpy(piece + (size_t)r * cw * 16, blocks + ((size_t)(by + r) * bw + bx) * 16, (size_t)cw * 16);
      if (vk_put) vk_put(o->name, level, bx * 8, by * 8, cw * 8, ch * 8, piece, (size_t)cw * ch * 16);
      else r_glCompressedTexSubImage2D(GL_TEXTURE_2D, level, bx * 8, by * 8, cw * 8, ch * 8, ASTC_8X8, cw * ch * 16, piece);
    }
  int bh = (lh + 7) / 8;
  if (fh < bh) {  // the partial last row, from x 0 to the corner
    const uint8_t *row = blocks + (size_t)fh * bw * 16;
    if (vk_put) vk_put(o->name, level, 0, fh * 8, lw, lh - fh * 8, row, (size_t)bw * 16);
    else r_glCompressedTexSubImage2D(GL_TEXTURE_2D, level, 0, fh * 8, lw, lh - fh * 8, ASTC_8X8, bw * 16, row);
  }
  if (fw < bw) {  // the partial last column, from y 0 to the corner
    for (int y = 0; y < bh; y++) memcpy(piece + (size_t)y * 16, blocks + ((size_t)y * bw + fw) * 16, 16);
    if (vk_put) vk_put(o->name, level, fw * 8, 0, lw - fw * 8, lh, piece, (size_t)bh * 16);
    else r_glCompressedTexSubImage2D(GL_TEXTURE_2D, level, fw * 8, 0, lw - fw * 8, lh, ASTC_8X8, bh * 16, piece);
  }
  free(piece);
  if (!vk_put) {
    edge_note(o, level, lw, lh, 0, 0, lw, lh, blocks, bw);  // later writes into its edge keep it
    if (pbo) r_glBindBuffer(GL_PIXEL_UNPACK_BUFFER, (GLuint)pbo);
  }
  st_cached++;
  return 1;
}

// A write of BC blocks into one of ours (o): queued. Returns 1 when handled here.
static int queue_write(owned *o, GLenum target, GLint level, GLint x, GLint y, GLsizei w, GLsizei h, GLenum fmt,
                       GLsizei size, const void *data) {
  int lw = o->w >> level, lh = o->h >> level;
  if (lw < 1) lw = 1;
  if (lh < 1) lh = 1;
  st_writes++;
  if (x % 8 || y % 8) {  // not seen on the test; the blocks it shares with a neighbour would lose that one's pixels
    if (st_unaligned++ < 10)
      FNLOG(FNLOG_TEX, "astc: write off the 8-pixel grid into atlas %u level %d: (%d,%d) %dx%d", o->name, level, x, y,
            w, h);
    x &= ~7;
    y &= ~7;
  }
  job *j = calloc(1, sizeof *j);
  if (!j) return 1;
  j->src = data ? copy_data(data, (size_t)size) : NULL;
  if (!j->src) {
    free(j);
    return 1;
  }
  if (x == 0 && y == 0 && cached_level(o, level, j->src, (size_t)size)) {  // from the game's atlas cache
    free(j->src);
    free(j);
    return 1;
  }
  int ow = (w + 7) / 8 * 8, oh = (h + 7) / 8 * 8;
  if (x + ow > lw) ow = lw - x;  // to the level's edge: allowed for a partial block
  if (y + oh > lh) oh = lh - y;
  uint8_t *src = j->src, *px = src_take(src, (size_t)size);
  if (level < 8) (px ? st_lvl_src : st_lvl_bc)[level]++;
  *j = (job){NULL, o->name, target, fmt == BC1_RGBA ? BC1_RGBA : fmt, level, x, y, w, h, ow, oh, src, px,
             (size_t)size, NULL, 0, 0};
  st_pixels += (unsigned long)w * h;
  st_bc_bytes += size;
  pthread_mutex_lock(&lock);
  o->pending++;
  atomic_fetch_add(&pending_all, 1);
  while (queued_bytes > QUEUE_LIMIT) {  // the encoders are behind: upload what is done, wait for room
    pthread_mutex_unlock(&lock);
    drain(0);
    pthread_mutex_lock(&lock);
    if (queued_bytes > QUEUE_LIMIT) pthread_cond_wait(&room_cv, &lock);
  }
  queued_bytes += j->src_size;
  if (todo_tail) todo_tail->next = j;
  else todo_head = j;
  todo_tail = j;
  pthread_cond_signal(&work_cv);
  pthread_mutex_unlock(&lock);
  return 1;
}

static owned *owned_bound(GLenum target) {
  if (!atomic_load(&pending_all) && !nown) return NULL;
  GLuint name = bound_tex(target);
  pthread_mutex_lock(&lock);
  owned *o = find(name);
  pthread_mutex_unlock(&lock);
  return o;
}

static void a_glCompressedTexSubImage2D(GLenum target, GLint level, GLint x, GLint y, GLsizei w, GLsizei h, GLenum fmt,
                                        GLsizei size, const void *data) {
  owned *o = target == GL_TEXTURE_2D ? owned_bound(target) : NULL;
  if (o && (fmt == BC3 || fmt == BC1_RGB || fmt == BC1_RGBA)) {
    queue_write(o, target, level, x, y, w, h, fmt, size, data);
    if (atomic_load(&pending_all)) drain(0);
    return;
  }
  if (o) FNLOG(FNLOG_TEX, "astc: write of format 0x%x into atlas %u skipped", fmt, o->name);
  else n_glCompressedTexSubImage2D(target, level, x, y, w, h, fmt, size, data);
}

static void a_glCompressedTexImage2D(GLenum target, GLint level, GLenum fmt, GLsizei w, GLsizei h, GLint border,
                                     GLsizei size, const void *data) {
  if (target == GL_TEXTURE_2D && (fmt == BC3 || fmt == BC1_RGB || fmt == BC1_RGBA)) {
    if (take_level(target, level, fmt, w, h)) {  // ours: allocated as ASTC; its data written as a whole-level write
      if (data) {
        owned *o = owned_bound(target);
        if (o) queue_write(o, target, level, 0, 0, w, h, fmt, size, data);
      }
      return;
    }
  }
  if (is_bc(fmt) && target == GL_TEXTURE_2D) {
    GLuint name = bound_tex(target);
    pthread_mutex_lock(&lock);
    bc_add(name);
    pthread_mutex_unlock(&lock);
  }
  n_glCompressedTexImage2D(target, level, fmt, w, h, border, size, data);
}

// The finished writes go up at every bind, without waiting: the game binds an atlas for each sprite it uploads, and
// waiting there for that atlas' earlier writes made the encoding one sprite after another (one core of 8 busy while
// loading). Before a draw everything pending is finished: a draw may sample any atlas (reads of an atlas wait in
// a_glGetCompressedTexImage; copies from one are not done).
static void a_glBindTexture(GLenum target, GLuint name) {
  if (atomic_load(&pending_all)) drain(0);
  n_glBindTexture(target, name);
}

static void before_draw(void) {
  if (atomic_load(&pending_all)) drain(UINT32_MAX);
}
static void a_glDrawArrays(GLenum m, GLint f, GLsizei c) { before_draw(); n_glDrawArrays(m, f, c); }
static void a_glDrawArraysInstanced(GLenum m, GLint f, GLsizei c, GLsizei i) { before_draw(); n_glDrawArraysInstanced(m, f, c, i); }
static void a_glDrawElements(GLenum m, GLsizei c, GLenum t, const void *o) { before_draw(); n_glDrawElements(m, c, t, o); }
static void a_glDrawElementsInstanced(GLenum m, GLsizei c, GLenum t, const void *o, GLsizei i) {
  before_draw();
  n_glDrawElementsInstanced(m, c, t, o, i);
}
static void a_glDrawElementsBaseVertex(GLenum m, GLsizei c, GLenum t, const void *o, GLint b) {
  before_draw();
  n_glDrawElementsBaseVertex(m, c, t, o, b);
}
static void a_glDrawElementsInstancedBaseVertex(GLenum m, GLsizei c, GLenum t, const void *o, GLsizei i, GLint b) {
  before_draw();
  n_glDrawElementsInstancedBaseVertex(m, c, t, o, i, b);
}
static void a_glDrawRangeElements(GLenum m, GLuint s, GLuint e, GLsizei c, GLenum t, const void *o) {
  before_draw();
  n_glDrawRangeElements(m, s, e, c, t, o);
}

static void a_glDeleteTextures(GLsizei n, const GLuint *names) {
  if (nown || n_bc) {
    drain(UINT32_MAX);  // rare (atlases live as long as the game): no write may land on a reused name
    pthread_mutex_lock(&lock);
    for (GLsizei i = 0; i < n; i++)
      for (int k = 0; k < nown; k++)
        if (own[k].name == names[i]) edge_free(&own[k]), own[k--] = own[--nown];
    for (GLsizei i = 0; i < n; i++) spool_forget(names[i]);
    for (GLsizei i = 0; i < n; i++)
      for (int k = 0; k < n_bc; k++)
        if (bc_names[k] == names[i]) bc_names[k--] = bc_names[--n_bc];
    pthread_mutex_unlock(&lock);
  }
  n_glDeleteTextures(n, names);
}

// The game asks what its texture is: as the BC texture it created.
static void a_glGetTexLevelParameteriv(GLenum target, GLint level, GLenum pname, GLint *v) {
  owned *o = (pname == GL_TEXTURE_INTERNAL_FORMAT || pname == 0x86A0 || pname == GL_TEXTURE_COMPRESSED) && nown
                 ? owned_bound(target) : NULL;
  if (!o) {
    n_glGetTexLevelParameteriv(target, level, pname, v);
    return;
  }
  int w = o->w >> level, h = o->h >> level;
  if (w < 1) w = 1;
  if (h < 1) h = 1;
  *v = pname == GL_TEXTURE_INTERNAL_FORMAT ? (GLint)o->bc : pname == GL_TEXTURE_COMPRESSED ? 1
     : ((w + 3) / 4) * ((h + 3) / 4) * (o->bc == BC3 ? 16 : 8);
}

// Reading an atlas level back (the game's atlas cache): the header and its ASTC blocks, through a copy of the blocks
// into an RGBA32UI texture (one texel a block) read by glReadPixels, in pieces of 64 x 64 blocks (one copy of a whole
// atlas loses blocks on Adreno 830, fngl.c).
// The blocks of an atlas level (bw x bh) read back as described above; piece: blocks a copy, finish: glFinish first
// (the diagnosis tries these). Returns the GL error (0 fine).
static GLenum gl_read_level(owned *o, int level, int lw, int lh, uint8_t *blocks, int piece, int finish) {
  void (*gen)(GLsizei, GLuint *) = driver("glGenTextures");
  void (*del)(GLsizei, const GLuint *) = driver("glDeleteTextures");
  void (*storage)(GLenum, GLsizei, GLenum, GLsizei, GLsizei) = driver("glTexStorage2D");
  void (*copy)(GLuint, GLenum, GLint, GLint, GLint, GLint, GLuint, GLenum, GLint, GLint, GLint, GLint, GLsizei,
               GLsizei, GLsizei) = driver("glCopyImageSubData");
  void (*genfb)(GLsizei, GLuint *) = driver("glGenFramebuffers");
  void (*delfb)(GLsizei, const GLuint *) = driver("glDeleteFramebuffers");
  void (*bindfb)(GLenum, GLuint) = driver("glBindFramebuffer");
  void (*attach)(GLenum, GLenum, GLenum, GLuint, GLint) = driver("glFramebufferTexture2D");
  void (*read)(GLint, GLint, GLsizei, GLsizei, GLenum, GLenum, void *) = driver("glReadPixels");
  void (*store)(GLenum, GLint) = driver("glPixelStorei");
  void (*fin)(void) = driver("glFinish");
  int bw = (lw + 7) / 8, bh = (lh + 7) / 8;
  GLint bound = 0, rfb = 0, pack = 0, align = 4;
  r_glGetIntegerv(GL_TEXTURE_BINDING_2D, &bound);
  r_glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &rfb);
  r_glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &pack);
  r_glGetIntegerv(GL_PACK_ALIGNMENT, &align);
  if (finish && fin) fin();
  GLuint tmp = 0, fb = 0;
  gen(1, &tmp);
  r_glBindTexture(GL_TEXTURE_2D, tmp);
  storage(GL_TEXTURE_2D, 1, GL_RGBA32UI, bw, bh);
  // whole blocks only: a copy that ends in partial ones (a level not a multiple of 8) gave wrong blocks in the last
  // piece's rows on Adreno 830 (20-30 thousand of a million in each such atlas: blocky dust, flickering masks after a
  // start from the cache, 2026-12-15); the partial last row / column come from the edge copies (edge_note)
  int fw = lw / 8, fh = lh / 8;
  for (int by = 0; by < fh; by += piece)
    for (int bx = 0; bx < fw; bx += piece) {
      int cw = bx + piece > fw ? fw - bx : piece, ch = by + piece > fh ? fh - by : piece;
      copy(o->name, GL_TEXTURE_2D, level, bx * 8, by * 8, 0, tmp, GL_TEXTURE_2D, 0, bx, by, 0, cw * 8, ch * 8, 1);
    }
  if (finish && fin) fin();
  genfb(1, &fb);
  bindfb(GL_READ_FRAMEBUFFER, fb);
  attach(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tmp, 0);
  if (pack) r_glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
  store(GL_PACK_ALIGNMENT, 4);
  read(0, 0, bw, bh, GL_RGBA_INTEGER, GL_UNSIGNED_INT, blocks);
  if (fh < bh) {  // the partial last row (with the corner block)
    const uint8_t *row = level < 16 ? o->edge[level][0] : NULL;
    for (int x = 0; x < bw; x++) memcpy(blocks + ((size_t)fh * bw + x) * 16, row ? row + x * 16 : VOID_BLOCK, 16);
  }
  if (fw < bw) {  // the partial last column
    const uint8_t *col = level < 16 ? o->edge[level][1] : NULL;
    for (int y = 0; y < bh; y++) memcpy(blocks + ((size_t)y * bw + fw) * 16, col ? col + y * 16 : VOID_BLOCK, 16);
  }
  store(GL_PACK_ALIGNMENT, align);
  if (pack) r_glBindBuffer(GL_PIXEL_PACK_BUFFER, (GLuint)pack);
  bindfb(GL_READ_FRAMEBUFFER, (GLuint)rfb);
  delfb(1, &fb);
  r_glBindTexture(GL_TEXTURE_2D, (GLuint)bound);
  del(1, &tmp);
  fngl_bind_cache_reset();
  return r_glGetError();
}

// Reading an atlas level back (the game's atlas cache): the header and its ASTC blocks, through a copy of the blocks
// into an RGBA32UI texture (one texel a block) read by glReadPixels, in pieces of 64 x 64 blocks (one copy of a whole
// atlas loses blocks on Adreno 830, fngl.c).
static void a_glGetCompressedTexImage(GLenum target, GLint level, void *img) {
  owned *o = nown ? owned_bound(target) : NULL;
  if (!o) {
    n_glGetCompressedTexImage(target, level, img);
    return;
  }
  drain(o->name);
  int lw = o->w >> level, lh = o->h >> level;
  if (lw < 1) lw = 1;
  if (lh < 1) lh = 1;
  size_t bc = (size_t)((lw + 3) / 4) * ((lh + 3) / 4) * (o->bc == BC3 ? 16 : 8);
  int bw = (lw + 7) / 8, bh = (lh + 7) / 8;
  size_t n = (size_t)bw * bh * 16;
  uint8_t *out = calloc(1, bc);
  if (!out) return;
  if (sizeof(cache_head) + n <= bc) {
    cache_head hd;
    memcpy(hd.magic, MAGIC, 8);
    hd.w = (uint32_t)lw;
    hd.h = (uint32_t)lh;
    hd.size = (uint32_t)n;
    memcpy(out, &hd, sizeof hd);
    uint8_t *blocks = out + sizeof hd;
    GLenum err = gl_read_level(o, level, lw, lh, blocks, 64, 0);
    if (diag_fd >= 0 && !err) {  // the diagnosis: the read against the truth, two other reads, then the truth cached
      long bad = spool_check(o->name, level, lw, lh, blocks, "GL read (64-block pieces)", 0);
      diag_count(bad, (long)bw * bh);
      uint8_t *alt = bad > 0 ? malloc(n) : NULL;
      static const struct { int piece, finish; const char *how; } tries[] = {
          {64, 1, "GL read with glFinish"}, {16, 1, "GL read, 16-block pieces, glFinish"}, {1024, 1, "GL read, one copy, glFinish"}};
      for (int k = 0; alt && k < 3; k++)
        if (!gl_read_level(o, level, lw, lh, alt, tries[k].piece, tries[k].finish) &&
            spool_check(o->name, level, lw, lh, alt, tries[k].how, 0) == 0)
          dg_alt_ok[k]++;
      free(alt);
      if (bad > 0) spool_check(o->name, level, lw, lh, blocks, "cached as (the truth)", 1);
    }
    if (err) {
      FNLOG(FNLOG_TEX, "astc: reading atlas %u level %d back: GL error 0x%x (zeros to the game)", o->name, level, err);
      memset(out, 0, bc);
    } else {
      st_saved++;
    }
  } else {
    static int told;
    if (!told++) FNLOG(FNLOG_TEX, "astc: atlas %u level %d (%dx%d) too small to cache as ASTC: zeros", o->name, level,
                       lw, lh);
  }
  GLint pack = 0;
  r_glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &pack);
  if (pack) {
    void (*sub)(GLenum, GLintptr, GLsizeiptr, const void *) = driver("glBufferSubData");
    sub(GL_PIXEL_PACK_BUFFER, (GLintptr)img, (GLsizeiptr)bc, out);
  } else {
    memcpy(img, out, bc);
  }
  free(out);
}

static void a_glCopyImageSubData(GLuint s, GLenum st, GLint sl, GLint sx, GLint sy, GLint sz, GLuint d, GLenum dt,
                                 GLint dl, GLint dx, GLint dy, GLint dz, GLsizei w, GLsizei h, GLsizei dd) {
  if (nown || n_bc) {
    pthread_mutex_lock(&lock);
    int mine = (st != GL_RENDERBUFFER && find(s)) || (dt != GL_RENDERBUFFER && (find(d) || bc_has(d)));
    pthread_mutex_unlock(&lock);
    if (mine) {
      static int told;
      if (told++ < 5) {
        char bt[1024];
        tex_direct_backtrace(bt, sizeof bt);
        FNLOG(FNLOG_TEX, "astc: a copy from / into an ASTC atlas or into a BC texture (%u level %d (%d,%d) -> %u level %d "
              "(%d,%d), %dx%d) skipped; from%s", s, sl, sx, sy, d, dl, dx, dy, w, h, bt);
      }
      return;
    }
  }
  n_glCopyImageSubData(s, st, sl, sx, sy, sz, d, dt, dl, dx, dy, dz, w, h, dd);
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
    pthread_mutex_lock(&lock);
    owned *o = find(l->tex);
    prev_lvl e = {o ? o->seq : 0, o ? o->w : 0, o ? o->h : 0, l->level, l->bw, l->bh, (int64_t)l->off, NULL};
    pthread_mutex_unlock(&lock);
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
  if (!vk_put) drain(UINT32_MAX);
  for (int k = 0; k < nown; k++) {
    owned *o = &own[k];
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
      int ok = vk_put ? (vk_get && vk_get(o->name, level, blocks, n)) : !gl_read_level(o, level, lw, lh, blocks, 64, 1);
      if (!ok) {
        none++;
        if (diag_f) fprintf(diag_f, "GPU now: atlas %u level %d %dx%d: no readback\n", o->name, level, lw, lh);
      } else {
        char how[64];
        if (mine) {
          snprintf(how, sizeof how, "GPU now vs start %d's uploads", diag_run);
          long b = spool_check(o->name, level, lw, lh, blocks, how, 0);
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
            "vs start 1's: %lu levels, %lu wrong (%lu blocks); %lu not read\n", diag_run, now_s() - diag_t0, nown, lv, bad_lv, bad, plv,
            pbad_lv, pbad, none);
}

void tex_astc_report(void) {
  if (!mode || !st_writes) return;
  static double expired;
  if (src_on && now_s() - expired > 5) {  // every frame end: the source pixels left over
    expired = now_s();
    src_expire();
  }
  static unsigned long told;
  static double last;
  double t = now_s();
  if (diag_f) {  // the diagnosis: one "idle" line after 8 s without atlas work (the launcher waits for it)
    static unsigned long idle_w = ~0ul, idle_c = ~0ul;
    static double quiet;
    if (atomic_load(&pending_all) || st_writes != idle_w || st_cached != idle_c) {
      if (st_writes != idle_w || st_cached != idle_c) quiet = t;
      idle_w = st_writes, idle_c = st_cached;
    } else if (quiet > 0 && t - quiet > 8) {
      quiet = 0;
      if (diag_fd >= 0) {
        verify_all();
        if (diag_run == 1) spool_index();
      }
      fprintf(diag_f, "idle: %lu writes, %lu levels saved, %lu loaded from the cache; checked %lu levels (%lu blocks): "
              "%lu levels with %lu wrong blocks; other reads right: glFinish %lu, 16-pieces %lu, one copy %lu\n",
              st_writes, st_saved, st_cached, dg_levels, dg_blocks, dg_bad_levels, dg_bad_blocks, dg_alt_ok[0],
              dg_alt_ok[1], dg_alt_ok[2]);
    }
  }
  if (told == st_writes && !atomic_load(&pending_all)) return;
  if (t - last < 5) return;
  last = t;
  told = st_writes;
  FNLOG(FNLOG_TEX, "astc: %d atlases, %lu writes (%lu off the grid, %lu failed, %d pending), %.0f Mpx, encoding %.1f s "
        "of CPU; BC %.1f MB -> ASTC %.1f MB; atlas cache: %lu levels saved, %lu loaded", nown, st_writes, st_unaligned,
        st_failed, atomic_load(&pending_all), st_pixels / 1e6, st_encode_s, st_bc_bytes / 1048576.0,
        st_astc_bytes / 1048576.0, st_saved, st_cached);
  if (src_on)
    FNLOG(FNLOG_TEX, "astc: source pixels: %lu compressions kept, %lu uploads from them, %lu from BC, %lu dropped; "
          "%.0f MB kept now, %.0f MB at most", st_src_add, st_src_hit, st_src_miss, st_src_drop, src_bytes / 1048576.0,
          src_peak / 1048576.0);
  if (src_on)
    FNLOG(FNLOG_TEX, "astc: the game's compressions %.1f s of CPU; writes by level (source/BC): %lu/%lu %lu/%lu %lu/%lu "
          "%lu/%lu %lu/%lu", tex_src_compress_ns / 1e9, st_lvl_src[0], st_lvl_bc[0], st_lvl_src[1], st_lvl_bc[1],
          st_lvl_src[2], st_lvl_bc[2], st_lvl_src[3], st_lvl_bc[3], st_lvl_src[4], st_lvl_bc[4]);
}

void *tex_astc_wrap(const char *name, void *next, void *(*drv)(const char *)) {
  if (!mode || !next) return next;
  if (!driver) {
    driver = drv;
    r_glGetIntegerv = drv("glGetIntegerv");
    r_glBindTexture = drv("glBindTexture");
    r_glCompressedTexSubImage2D = drv("glCompressedTexSubImage2D");
    r_glCompressedTexImage2D = drv("glCompressedTexImage2D");
    r_glBindBuffer = drv("glBindBuffer");
    r_glMapBufferRange = drv("glMapBufferRange");
    r_glUnmapBuffer = drv("glUnmapBuffer");
    r_glGetError = drv("glGetError");
  }
#define W(fn) if (!strcmp(name, #fn)) { n_##fn = next; return (void *)a_##fn; }
  W(glTexImage2D) W(glTexStorage2D) W(glCompressedTexImage2D) W(glCompressedTexSubImage2D) W(glBindTexture)
  W(glDeleteTextures) W(glGetTexLevelParameteriv) W(glGetCompressedTexImage) W(glCopyImageSubData)
  W(glDrawArrays) W(glDrawArraysInstanced) W(glDrawElements) W(glDrawElementsInstanced) W(glDrawElementsBaseVertex)
  W(glDrawElementsInstancedBaseVertex) W(glDrawRangeElements)
#undef W
  return next;
}

// ---------------------------------------------------------------- the Vulkan renderer (nvk, nvk_res.c)
void tex_astc_vk_init(void (*put)(unsigned, int, int, int, int, int, const uint8_t *, size_t),
                      int (*get)(unsigned, int, uint8_t *, size_t)) {
  tex_astc_init();
  if (mode) vk_put = put, vk_get = get;
}

int tex_astc_vk_atlas(int bc3) {
  return mode && vk_put && wanted(bc3 ? BC3 : BC1_RGBA) && from_atlas();
}

void tex_astc_vk_new(unsigned name, int bc3, int w, int h) {
  pthread_mutex_lock(&lock);
  if (!find(name) && nown < MAX_OWNED) own[nown++] = (owned){name, bc3 ? BC3 : BC1_RGBA, w, h, 0, ++own_seq};
  pthread_mutex_unlock(&lock);
  start_workers();
}

int tex_astc_vk_write(unsigned name, int level, int x, int y, int w, int h, const uint8_t *data, size_t size) {
  pthread_mutex_lock(&lock);
  owned *o = find(name);
  GLenum f = o ? o->bc : 0;
  pthread_mutex_unlock(&lock);
  if (!o) return 0;
  queue_write(o, GL_TEXTURE_2D, level, x, y, w, h, f, (GLsizei)size, data);
  if (atomic_load(&pending_all)) drain(0);
  return 1;
}

void tex_astc_finish(void) {
  if (atomic_load(&pending_all)) drain(UINT32_MAX);
}

void tex_astc_vk_forget(unsigned name) {
  drain(UINT32_MAX);
  spool_forget(name);
  pthread_mutex_lock(&lock);
  for (int k = 0; k < nown; k++)
    if (own[k].name == name) edge_free(&own[k]), own[k--] = own[--nown];
  pthread_mutex_unlock(&lock);
}

size_t tex_astc_vk_level_blocks(int w, int h) { return (size_t)((w + 7) / 8) * ((h + 7) / 8) * 16; }

int tex_astc_vk_cache(unsigned name, int w, int h, uint8_t *blocks, uint8_t *out, size_t size) {
  size_t n = tex_astc_vk_level_blocks(w, h);
  if (sizeof(cache_head) + n > size) return 0;
  if (diag_fd >= 0) {  // the diagnosis (above): the download against the truth, the truth cached
    long bad = spool_check(name, 0, w, h, blocks, "Vulkan download", 1);
    diag_count(bad, (long)((w + 7) / 8) * ((h + 7) / 8));
  }
  cache_head hd;
  memcpy(hd.magic, MAGIC, 8);
  hd.w = (uint32_t)w;
  hd.h = (uint32_t)h;
  hd.size = (uint32_t)n;
  memset(out, 0, size);
  memcpy(out, &hd, sizeof hd);
  memcpy(out + sizeof hd, blocks, n);
  st_saved++;
  return 1;
}
