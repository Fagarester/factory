// GPU memory the game asks for, counted by its own GL calls (FN_GL_MEM=1 in env.txt; off: no wrapper at all).
//
// Every texture, renderbuffer and buffer the game creates is kept with its format, size and bytes (the format the
// game asked for: a BC texture stored as ETC2 of the same block size counts the same). Every 10 s, when the total
// changed, the [frame] log gets the totals and the biggest groups (format, size, levels). For finding what the
// driver's "GL mtrack" holds (3.8 GB on Mali, 2026-12-12; MIUI shows its "GpuMemory leak" window above 1.5 GB).
#include "fngl_mem.h"

#include <GLES3/gl32.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../common/fnlog.h"
#include "fnsdl.h"
#include "tex/direct.h"

enum { K_TEX, K_RB, K_BUF, K_N };
static const char *const kind_name[K_N] = {"texture", "renderbuffer", "buffer"};

typedef struct {
  unsigned fmt;
  int w, h, d, levels;  // levels: highest level given + 1
  int64_t lv[16];       // bytes of each level (a cube map: all six faces)
} obj;

static obj *objs[K_N];
static unsigned cap[K_N];
static int64_t total[K_N], reported_total = -1;
static double last_report;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static int on = -1;

static void (*r_glGetIntegerv)(GLenum, GLint *);
static void (*n_glTexStorage2D)(GLenum, GLsizei, GLenum, GLsizei, GLsizei);
static void (*n_glTexStorage3D)(GLenum, GLsizei, GLenum, GLsizei, GLsizei, GLsizei);
static void (*n_glTexImage2D)(GLenum, GLint, GLint, GLsizei, GLsizei, GLint, GLenum, GLenum, const void *);
static void (*n_glTexImage3D)(GLenum, GLint, GLint, GLsizei, GLsizei, GLsizei, GLint, GLenum, GLenum, const void *);
static void (*n_glCompressedTexImage2D)(GLenum, GLint, GLenum, GLsizei, GLsizei, GLint, GLsizei, const void *);
static void (*n_glCompressedTexSubImage2D)(GLenum, GLint, GLint, GLint, GLsizei, GLsizei, GLenum, GLsizei, const void *);
static void (*n_glCompressedTexImage3D)(GLenum, GLint, GLenum, GLsizei, GLsizei, GLsizei, GLint, GLsizei, const void *);
static void (*n_glGenerateMipmap)(GLenum);
static void (*n_glDeleteTextures)(GLsizei, const GLuint *);
static void (*n_glRenderbufferStorage)(GLenum, GLenum, GLsizei, GLsizei);
static void (*n_glRenderbufferStorageMultisample)(GLenum, GLsizei, GLenum, GLsizei, GLsizei);
static void (*n_glDeleteRenderbuffers)(GLsizei, const GLuint *);
static void (*n_glBufferData)(GLenum, GLsizeiptr, const void *, GLenum);
static void (*n_glBufferStorage)(GLenum, GLsizeiptr, const void *, GLbitfield);
static void (*n_glDeleteBuffers)(GLsizei, const GLuint *);

int fngl_mem_on(void) {
  if (on < 0) {
    const char *e = getenv("FN_GL_MEM");
    on = e && !strcmp(e, "1");
  }
  return on;
}

// ---------------------------------------------------------------- sizes
static int block_bytes(unsigned f) {  // 4x4 block formats, else 0
  switch (f) {
    case 0x83F0: case 0x83F1: case 0x8C4C: case 0x8C4D:  // BC1
    case 0x8DBB: case 0x8DBC:                            // BC4
    case 0x9270: case 0x9271: case 0x9274: case 0x9275: case 0x9276: case 0x9277:  // EAC R11, ETC2 RGB8 (+A1)
      return 8;
    case 0x83F2: case 0x83F3: case 0x8C4E: case 0x8C4F:  // BC2, BC3
    case 0x8DBD: case 0x8DBE:                            // BC5
    case 0x9272: case 0x9273: case 0x9278: case 0x9279:  // EAC RG11, ETC2 RGBA8
    case 0x93B0: case 0x93D0:                            // ASTC 4x4
      return 16;
  }
  return 0;
}

static int pixel_bytes(unsigned f) {
  switch (f) {
    case GL_R8: case GL_R8UI: case GL_R8I: case GL_STENCIL_INDEX8: case GL_RED: case GL_ALPHA: case GL_LUMINANCE:
      return 1;
    case GL_RG8: case GL_R16F: case GL_R16UI: case GL_R16I: case 0x822A /* R16 */: case GL_RGBA4: case GL_RGB565:
    case GL_RGB5_A1: case GL_DEPTH_COMPONENT16: case GL_RG: case GL_LUMINANCE_ALPHA:
      return 2;
    case GL_RGBA8: case GL_RGB8: case GL_SRGB8_ALPHA8: case GL_SRGB8: case GL_RG16F: case GL_R32F: case GL_R32UI:
    case GL_R32I: case GL_RG16UI: case GL_RG16I: case 0x822C /* RG16 */: case GL_R11F_G11F_B10F: case GL_RGB10_A2:
    case GL_RGBA8UI: case GL_RGBA8I: case GL_RGB9_E5: case GL_DEPTH_COMPONENT24: case GL_DEPTH_COMPONENT32F:
    case GL_DEPTH24_STENCIL8: case GL_RGBA: case GL_RGB: case GL_DEPTH_COMPONENT: case GL_DEPTH_STENCIL:
    case GL_RGBA8_SNORM: case GL_RGB8_SNORM:
      return 4;
    case GL_RGBA16F: case GL_RGB16F: case GL_RG32F: case GL_RG32UI: case GL_RG32I: case GL_RGBA16UI: case GL_RGBA16I:
    case 0x805B /* RGBA16 */: case GL_DEPTH32F_STENCIL8:
      return 8;
    case GL_RGBA32F: case GL_RGB32F: case GL_RGBA32UI: case GL_RGBA32I:
      return 16;
  }
  static unsigned told[16];
  for (int i = 0; i < 16; i++) {
    if (told[i] == f) break;
    if (!told[i]) {
      told[i] = f;
      FNLOG(FNLOG_FRAME, "GPU memory: format 0x%x unknown, counted as 4 bytes a pixel", f);
      break;
    }
  }
  return 4;
}

static int64_t level_bytes(unsigned f, int w, int h, int d) {
  if (w < 1) w = 1;
  if (h < 1) h = 1;
  if (d < 1) d = 1;
  int bb = block_bytes(f);
  return bb ? (int64_t)((w + 3) / 4) * ((h + 3) / 4) * d * bb : (int64_t)w * h * d * pixel_bytes(f);
}

// ---------------------------------------------------------------- objects
static obj *get(int k, unsigned name) {
  if (!name) return NULL;
  if (name >= cap[k]) {
    unsigned n = cap[k] ? cap[k] : 1024;
    while (n <= name) n *= 2;
    obj *o = realloc(objs[k], n * sizeof *o);
    if (!o) return NULL;
    memset(o + cap[k], 0, (n - cap[k]) * sizeof *o);
    objs[k] = o;
    cap[k] = n;
  }
  return &objs[k][name];
}

static int64_t obj_bytes(const obj *o) {
  int64_t b = 0;
  for (int i = 0; i < o->levels && i < 16; i++) b += o->lv[i];
  return b;
}

static void drop(int k, unsigned name) {
  obj *o = name < cap[k] ? &objs[k][name] : NULL;
  if (!o) return;
  total[k] -= obj_bytes(o);
  memset(o, 0, sizeof *o);
}

static GLuint bound(GLenum binding) {
  GLint v = 0;
  r_glGetIntegerv(binding, &v);
  return (GLuint)v;
}

static GLenum tex_binding(GLenum target) {
  if (target >= GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL_TEXTURE_CUBE_MAP_NEGATIVE_Z) return GL_TEXTURE_BINDING_CUBE_MAP;
  switch (target) {
    case GL_TEXTURE_2D_ARRAY: return GL_TEXTURE_BINDING_2D_ARRAY;
    case GL_TEXTURE_3D: return GL_TEXTURE_BINDING_3D;
    case GL_TEXTURE_CUBE_MAP: return GL_TEXTURE_BINDING_CUBE_MAP;
    case GL_TEXTURE_2D_MULTISAMPLE: return GL_TEXTURE_BINDING_2D_MULTISAMPLE;
  }
  return GL_TEXTURE_BINDING_2D;
}

static GLenum buf_binding(GLenum target) {
  switch (target) {
    case GL_ARRAY_BUFFER: return GL_ARRAY_BUFFER_BINDING;
    case GL_ELEMENT_ARRAY_BUFFER: return GL_ELEMENT_ARRAY_BUFFER_BINDING;
    case GL_PIXEL_PACK_BUFFER: return GL_PIXEL_PACK_BUFFER_BINDING;
    case GL_PIXEL_UNPACK_BUFFER: return GL_PIXEL_UNPACK_BUFFER_BINDING;
    case GL_UNIFORM_BUFFER: return GL_UNIFORM_BUFFER_BINDING;
    case GL_SHADER_STORAGE_BUFFER: return GL_SHADER_STORAGE_BUFFER_BINDING;
    case GL_TRANSFORM_FEEDBACK_BUFFER: return GL_TRANSFORM_FEEDBACK_BUFFER_BINDING;
    case GL_DRAW_INDIRECT_BUFFER: return GL_DRAW_INDIRECT_BUFFER_BINDING;
    case GL_DISPATCH_INDIRECT_BUFFER: return GL_DISPATCH_INDIRECT_BUFFER_BINDING;
    case GL_TEXTURE_BUFFER: return GL_TEXTURE_BUFFER_BINDING;
  }
  return target;  // GL_COPY_READ_BUFFER / GL_COPY_WRITE_BUFFER are their own bindings
}

/** Who creates big textures (4 MB and up) of a new uncompressed kind (format and size): the game's functions, first 24 kinds. */
static void tell_creator(unsigned f, int w, int h) {
  static struct { unsigned f; int w, h; } seen[24];
  static int n;
  if (block_bytes(f) || n == 24 || level_bytes(f, w, h, 1) < (4 << 20)) return;  // 4 MB and up
  for (int i = 0; i < n; i++)
    if (seen[i].f == f && seen[i].w == w && seen[i].h == h) return;
  seen[n].f = f, seen[n].w = w, seen[n].h = h, n++;
  char bt[1024];
  tex_direct_backtrace(bt, sizeof bt);
  FNLOG(FNLOG_FRAME, "GPU memory: first texture 0x%x %dx%d from%s", f, w, h, bt);
}

/** A texture's levels [level, level + levels) specified (storage: all at once); w, h, d: its level 0. */
static void tex_levels(GLenum target, int level, int levels, unsigned f, int w, int h, int d) {
  if (level == 0) tell_creator(f, w, h);
  pthread_mutex_lock(&lock);
  int cube = target == GL_TEXTURE_CUBE_MAP || (target >= GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL_TEXTURE_CUBE_MAP_NEGATIVE_Z);
  obj *o = get(K_TEX, bound(tex_binding(target)));
  if (o) {
    if (levels > 1 || level == 0) {  // new storage, or level 0 again
      if (levels > 1) {
        total[K_TEX] -= obj_bytes(o);
        memset(o->lv, 0, sizeof o->lv);
        o->levels = 0;
      }
      o->fmt = f;
      o->w = w, o->h = h, o->d = d;
    }
    for (int i = 0; i < levels && level + i < 16; i++) {
      int l = level + i, lw = w >> l, lh = h >> l, ld = target == GL_TEXTURE_3D ? d >> l : d;  // w, h, d: level 0
      int64_t b = level_bytes(f, lw, lh, ld) * (cube ? 6 : 1);
      if (cube && target != GL_TEXTURE_CUBE_MAP && target != GL_TEXTURE_CUBE_MAP_POSITIVE_X) b = o->lv[l];  // counted
      total[K_TEX] += b - o->lv[l];
      o->lv[l] = b;
      if (l + 1 > o->levels) o->levels = l + 1;
    }
  }
  pthread_mutex_unlock(&lock);
}

// ---------------------------------------------------------------- wrappers
static void m_glTexStorage2D(GLenum t, GLsizei lv, GLenum f, GLsizei w, GLsizei h) {
  n_glTexStorage2D(t, lv, f, w, h);
  tex_levels(t, 0, lv, f, w, h, 1);
}
static void m_glTexStorage3D(GLenum t, GLsizei lv, GLenum f, GLsizei w, GLsizei h, GLsizei d) {
  n_glTexStorage3D(t, lv, f, w, h, d);
  tex_levels(t, 0, lv, f, w, h, d);
}
static void m_glTexImage2D(GLenum t, GLint l, GLint f, GLsizei w, GLsizei h, GLint b, GLenum pf, GLenum ty, const void *p) {
  n_glTexImage2D(t, l, f, w, h, b, pf, ty, p);
  tex_levels(t, l, 1, (unsigned)f, w << l, h << l, 1);
}
static void m_glTexImage3D(GLenum t, GLint l, GLint f, GLsizei w, GLsizei h, GLsizei d, GLint b, GLenum pf, GLenum ty,
                           const void *p) {
  n_glTexImage3D(t, l, f, w, h, d, b, pf, ty, p);
  tex_levels(t, l, 1, (unsigned)f, w << l, h << l, t == GL_TEXTURE_3D ? d << l : d);
}
static void m_glCompressedTexImage2D(GLenum t, GLint l, GLenum f, GLsizei w, GLsizei h, GLint b, GLsizei n, const void *p) {
  n_glCompressedTexImage2D(t, l, f, w, h, b, n, p);
  tex_levels(t, l, 1, f, w << l, h << l, 1);
}
static void m_glCompressedTexImage3D(GLenum t, GLint l, GLenum f, GLsizei w, GLsizei h, GLsizei d, GLint b, GLsizei n,
                                     const void *p) {
  n_glCompressedTexImage3D(t, l, f, w, h, d, b, n, p);
  tex_levels(t, l, 1, f, w << l, h << l, t == GL_TEXTURE_3D ? d << l : d);
}
// writes into big textures (atlases, 4096 and wider): how many start on an 8-pixel grid and cover whole 8x8 blocks
static unsigned long sub_all, sub_x8, sub_wh8;
static void m_glCompressedTexSubImage2D(GLenum t, GLint l, GLint x, GLint y, GLsizei w, GLsizei h, GLenum f, GLsizei n,
                                        const void *p) {
  n_glCompressedTexSubImage2D(t, l, x, y, w, h, f, n, p);
  pthread_mutex_lock(&lock);
  obj *o = get(K_TEX, bound(tex_binding(t)));
  if (o && o->w >= 4096 && l == 0) {
    sub_all++;
    if (x % 8 == 0 && y % 8 == 0) {
      sub_x8++;
      sub_wh8 += (w % 8 == 0 || x + w == o->w) && (h % 8 == 0 || y + h == o->h);
    }
  }
  pthread_mutex_unlock(&lock);
}
static void m_glGenerateMipmap(GLenum t) {  // a texture of glTexImage levels gets the whole chain
  n_glGenerateMipmap(t);
  pthread_mutex_lock(&lock);
  obj *o = get(K_TEX, bound(tex_binding(t)));
  int w = o ? o->w : 0, h = o ? o->h : 0, d = o ? o->d : 0;
  unsigned f = o ? o->fmt : 0;
  pthread_mutex_unlock(&lock);
  if (!f) return;
  int n = 1;
  while (n < 16 && ((w >> n) || (h >> n))) n++;
  if (n > 1) tex_levels(t, 1, n - 1, f, w, h, d);
}
static void m_glDeleteTextures(GLsizei n, const GLuint *names) {
  pthread_mutex_lock(&lock);
  for (GLsizei i = 0; i < n; i++) drop(K_TEX, names[i]);
  pthread_mutex_unlock(&lock);
  n_glDeleteTextures(n, names);
}

static void rb_storage(GLsizei samples, GLenum f, GLsizei w, GLsizei h) {
  pthread_mutex_lock(&lock);
  obj *o = get(K_RB, bound(GL_RENDERBUFFER_BINDING));
  if (o) {
    int64_t b = level_bytes(f, w, h, 1) * (samples > 1 ? samples : 1);
    total[K_RB] += b - o->lv[0];
    o->lv[0] = b;
    o->levels = 1;
    o->fmt = f, o->w = w, o->h = h, o->d = samples > 1 ? samples : 1;
  }
  pthread_mutex_unlock(&lock);
}
static void m_glRenderbufferStorage(GLenum t, GLenum f, GLsizei w, GLsizei h) {
  n_glRenderbufferStorage(t, f, w, h);
  rb_storage(1, f, w, h);
}
static void m_glRenderbufferStorageMultisample(GLenum t, GLsizei s, GLenum f, GLsizei w, GLsizei h) {
  n_glRenderbufferStorageMultisample(t, s, f, w, h);
  rb_storage(s, f, w, h);
}
static void m_glDeleteRenderbuffers(GLsizei n, const GLuint *names) {
  pthread_mutex_lock(&lock);
  for (GLsizei i = 0; i < n; i++) drop(K_RB, names[i]);
  pthread_mutex_unlock(&lock);
  n_glDeleteRenderbuffers(n, names);
}

static void buf_data(GLenum t, GLsizeiptr size, GLenum usage) {
  pthread_mutex_lock(&lock);
  obj *o = get(K_BUF, bound(buf_binding(t)));
  if (o) {
    total[K_BUF] += (int64_t)size - o->lv[0];
    o->lv[0] = size;
    o->levels = 1;
    o->fmt = t, o->w = (int)usage, o->h = 0, o->d = 0;  // buffers: target and usage
  }
  pthread_mutex_unlock(&lock);
}
static void m_glBufferData(GLenum t, GLsizeiptr s, const void *p, GLenum u) {
  n_glBufferData(t, s, p, u);
  buf_data(t, s, u);
}
static void m_glBufferStorage(GLenum t, GLsizeiptr s, const void *p, GLbitfield fl) {
  n_glBufferStorage(t, s, p, fl);
  buf_data(t, s, fl);
}
static void m_glDeleteBuffers(GLsizei n, const GLuint *names) {
  pthread_mutex_lock(&lock);
  for (GLsizei i = 0; i < n; i++) drop(K_BUF, names[i]);
  pthread_mutex_unlock(&lock);
  n_glDeleteBuffers(n, names);
}

void *fngl_mem_wrap(const char *name, void *next, void *(*driver)(const char *)) {
  if (!next || !fngl_mem_on()) return next;
  if (!r_glGetIntegerv) r_glGetIntegerv = driver("glGetIntegerv");
#define W(fn) if (!strcmp(name, #fn)) { n_##fn = next; return (void *)m_##fn; }
  W(glTexStorage2D) W(glTexStorage3D) W(glTexImage2D) W(glTexImage3D) W(glCompressedTexImage2D)
  W(glCompressedTexImage3D) W(glCompressedTexSubImage2D) W(glGenerateMipmap) W(glDeleteTextures) W(glRenderbufferStorage)
  W(glRenderbufferStorageMultisample) W(glDeleteRenderbuffers) W(glBufferData) W(glBufferStorage) W(glDeleteBuffers)
#undef W
  return next;
}

// ---------------------------------------------------------------- report
typedef struct {
  int k;
  unsigned fmt;
  int w, h, d, levels, count;
  int64_t bytes;
} group;

static int by_bytes(const void *a, const void *b) {
  int64_t x = ((const group *)a)->bytes, y = ((const group *)b)->bytes;
  return x < y ? 1 : x > y ? -1 : 0;
}

void fngl_mem_frame(void) {
  if (on != 1) return;
  double now = fnsdl_now();
  if (now - last_report < 10) return;
  pthread_mutex_lock(&lock);
  int64_t all = total[K_TEX] + total[K_RB] + total[K_BUF];
  if (all == reported_total) {
    pthread_mutex_unlock(&lock);
    return;
  }
  last_report = now;
  reported_total = all;
  enum { MAXG = 512 };
  static group g[MAXG];
  int ng = 0, objects[K_N] = {0};
  for (int k = 0; k < K_N; k++)
    for (unsigned i = 0; i < cap[k]; i++) {
      obj *o = &objs[k][i];
      int64_t b = obj_bytes(o);
      if (!b) continue;
      objects[k]++;
      int levels = o->levels, w = o->w, h = o->h;
      int j = 0;
      while (j < ng && !(g[j].k == k && g[j].fmt == o->fmt && g[j].w == w && g[j].h == h && g[j].d == o->d &&
                         g[j].levels == levels && (k != K_BUF || g[j].bytes / g[j].count == b)))
        j++;
      if (j == ng) {
        if (ng == MAXG) continue;
        g[ng++] = (group){k, o->fmt, w, h, o->d, levels, 0, 0};
      }
      g[j].count++;
      g[j].bytes += b;
    }
  pthread_mutex_unlock(&lock);
  qsort(g, ng, sizeof *g, by_bytes);
  FNLOG(FNLOG_FRAME, "GPU memory asked by the game: %.1f MB (textures %.1f MB in %d, renderbuffers %.1f MB in %d, "
        "buffers %.1f MB in %d); biggest groups:", all / 1048576.0, total[K_TEX] / 1048576.0, objects[K_TEX],
        total[K_RB] / 1048576.0, objects[K_RB], total[K_BUF] / 1048576.0, objects[K_BUF]);
  if (sub_all)
    FNLOG(FNLOG_FRAME, "  atlas writes (level 0): %lu, on the 8-pixel grid %lu (%.1f %%), of whole 8x8 blocks %lu (%.1f %%)",
          sub_all, sub_x8, 100.0 * sub_x8 / sub_all, sub_wh8, 100.0 * sub_wh8 / sub_all);
  for (int j = 0; j < ng && j < 30; j++) {
    if (g[j].k == K_BUF)
      FNLOG(FNLOG_FRAME, "  %8.1f MB  %3d x buffer target 0x%x usage 0x%x, %.2f MB each", g[j].bytes / 1048576.0,
            g[j].count, g[j].fmt, (unsigned)g[j].w, g[j].bytes / 1048576.0 / g[j].count);
    else
      FNLOG(FNLOG_FRAME, "  %8.1f MB  %3d x %s 0x%x %dx%dx%d, %d levels", g[j].bytes / 1048576.0, g[j].count,
            kind_name[g[j].k], g[j].fmt, g[j].w, g[j].h, g[j].d, g[j].levels);
  }
}

void fngl_mem_describe(int texture, unsigned name, char *out, unsigned long n) {
  int k = texture ? K_TEX : K_RB;
  pthread_mutex_lock(&lock);
  obj *o = on == 1 && name < cap[k] ? &objs[k][name] : NULL;
  if (o && o->fmt) snprintf(out, n, "0x%x %dx%d", o->fmt, o->w, o->h);
  else snprintf(out, n, "?");
  pthread_mutex_unlock(&lock);
}
