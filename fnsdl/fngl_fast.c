// OpenGL ES: the work a frame can do without. The game sets the same state again at every draw and every pipeline
// change (Gleba, 2026-12-22, a frame: glUniform1i 998 repeats of 1044, glUniformBlockBinding 635 of 666,
// glBindBufferBase 628 of 666, textures with their samplers ~1000 of 1921); the driver pays for each. Here a value that
// is in place already is not set again. Parts (FN_GL_FAST, a mask; default all):
//   1  uniforms: sampler units, uniform blocks and their buffers
//   2  textures: GraphicsInterfaceOpenGL::bindTexture of the same texture and sampler (four GL calls), same sampler
//   4  depth/stencil attachments off until the first depth or stencil test (never seen in Factorio 2.1): a tile GPU
//      need not store and load them at every change of the framebuffer
//   8  glBindFramebuffer straight to the driver while there is no render scale
// FN_GL_AB=<mask>: these parts on and off in turn, the log category "frame" gets the CPU and GPU time of both.
#include "fngl_fast.h"

#include <GLES3/gl32.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "../common/fnlog.h"
#include "app.h"
#include "fn_upscale.h"

enum { UNIFORMS = 1, TEXTURES = 2, DEPTH = 4, DIRECT = 8, ALL = 15 };
static int parts = -1, on;  // what is wrapped; what is in force now (FN_GL_AB)
static int ab;
static long skipped;  // calls not passed on (FN_GL_AB tells)
static void *(*fast_driver)(const char *);

static void setup(void) {
  if (parts >= 0) return;
  const char *e = getenv("FN_GL_FAST"), *t = getenv("FN_GL_AB");
  parts = e ? atoi(e) & ALL : ALL;
  ab = t ? atoi(t) & parts : 0;
  on = parts;
}

// ---------------------------------------------------------------- uniforms
#define PROGRAMS 4096
#define LOCS 64
#define BLOCKS 16
#define UBO_SLOTS 32
typedef struct {
  uint64_t loc_known;
  uint32_t block_known;
  GLint loc[LOCS];
  GLuint block[BLOCKS];
} program;
static program *programs[PROGRAMS];
static GLuint cur_program;
static GLuint ubo[UBO_SLOTS];
static uint32_t ubo_known;

static void (*n_glUseProgram)(GLuint);
static void (*n_glUniform1i)(GLint, GLint);
static void (*n_glUniformBlockBinding)(GLuint, GLuint, GLuint);
static void (*n_glBindBufferBase)(GLenum, GLuint, GLuint);
static void (*n_glLinkProgram)(GLuint);
static void (*n_glDeleteProgram)(GLuint);
static void (*n_glDeleteBuffers)(GLsizei, const GLuint *);

static program *prog(GLuint p) {
  if (!p || p >= PROGRAMS) return NULL;
  if (!programs[p]) programs[p] = calloc(1, sizeof **programs);
  return programs[p];
}
static void forget_program(GLuint p) {
  if (p < PROGRAMS && programs[p]) memset(programs[p], 0, sizeof **programs);
}
static void f_glUseProgram(GLuint p) {
  cur_program = p;
  n_glUseProgram(p);
}
static void f_glUniform1i(GLint l, GLint v) {
  program *p = l >= 0 && l < LOCS ? prog(cur_program) : NULL;
  if (p) {
    if ((on & UNIFORMS) && (p->loc_known >> l & 1) && p->loc[l] == v && ++skipped) return;
    p->loc_known |= 1ull << l;
    p->loc[l] = v;
  }
  n_glUniform1i(l, v);
}
static void f_glUniformBlockBinding(GLuint name, GLuint block, GLuint slot) {
  program *p = block < BLOCKS ? prog(name) : NULL;
  if (p) {
    if ((on & UNIFORMS) && (p->block_known >> block & 1) && p->block[block] == slot && ++skipped) return;
    p->block_known |= 1u << block;
    p->block[block] = slot;
  }
  n_glUniformBlockBinding(name, block, slot);
}
static void f_glBindBufferBase(GLenum t, GLuint slot, GLuint b) {
  if (t == GL_UNIFORM_BUFFER && slot < UBO_SLOTS) {  // (the general binding it also sets: the game binds before use)
    if ((on & UNIFORMS) && (ubo_known >> slot & 1) && ubo[slot] == b && ++skipped) return;
    ubo_known |= 1u << slot;
    ubo[slot] = b;
  }
  n_glBindBufferBase(t, slot, b);
}
static void f_glLinkProgram(GLuint p) {
  forget_program(p);
  n_glLinkProgram(p);
}
static void f_glDeleteProgram(GLuint p) {
  forget_program(p);
  n_glDeleteProgram(p);
}

// ---------------------------------------------------------------- textures and samplers
#define UNITS 32
static GLuint tex2d[UNITS], smp[UNITS];
static uint32_t tex_known, smp_known;
static void (*n_glBindSampler)(GLuint, GLuint);
static void (*n_glDeleteSamplers)(GLsizei, const GLuint *);
static void (*n_glDeleteTextures)(GLsizei, const GLuint *);

static void f_glBindSampler(GLuint unit, GLuint s) {
  if (unit < UNITS) {
    if ((on & TEXTURES) && (smp_known >> unit & 1) && smp[unit] == s && ++skipped) return;
    smp_known |= 1u << unit;
    smp[unit] = s;
  }
  n_glBindSampler(unit, s);
}
static void f_glDeleteSamplers(GLsizei n, const GLuint *names) {
  smp_known = 0;
  n_glDeleteSamplers(n, names);
}
static void f_glDeleteTextures(GLsizei n, const GLuint *names) {
  tex_known = 0;
  n_glDeleteTextures(n, names);
}

// GraphicsInterfaceOpenGL::bindTexture(slot, pipeline, bitmap, sampler): active unit, texture, sampler, active unit back
#define BIND_TEXTURE "_ZN23GraphicsInterfaceOpenGL11bindTextureEjRK19PipelineStateObjectPK11VideoBitmapPK12SamplerState"
#define FIELD(p, off, type) (*(type *)((char *)(p) + (off)))
static void (*o_bindTexture)(void *, uint32_t, void *, void *, void *);
static void f_bindTexture(void *g, uint32_t slot, void *pso, void *bm, void *sampler) {
  void *b = bm;
  if (b && FIELD(b, 52, int32_t) == 2) b = FIELD(b, 56, void *);
  else if (b && FIELD(b, 52, int32_t) == 1) b = NULL, bm = NULL, tex_known = 0;  // the game stops with a message
  int unit = FIELD(pso, 144, int8_t *)[slot];
  if (unit < 0 || unit >= UNITS || unit == FIELD(g, 1228, int32_t) - 1) {  // the unit the game's other binds use
    o_bindTexture(g, slot, pso, bm, sampler);
    return;
  }
  GLuint t = b ? FIELD(b, 56, GLuint) : 0, s = sampler ? FIELD(sampler, 12, GLuint) : 0;
  if ((on & TEXTURES) && (tex_known >> unit & 1) && tex2d[unit] == t && (smp_known >> unit & 1) && smp[unit] == s) {
    skipped += 4;
    return;
  }
  tex_known |= 1u << unit;
  tex2d[unit] = t;
  o_bindTexture(g, slot, pso, bm, sampler);
}

/** Replaces bindTexture when its code reads the fields known here (the same words, whatever the addresses). */
static void hook_bind_texture(void) {
  static const uint32_t words[] = {
      0xb9403468,  // ldr w8, [x3, #52]
      0xf9401c63,  // ldr x3, [x3, #56]
      0xb9403874,  // ldr w20, [x3, #56]
      0xb9400c95,  // ldr w21, [x4, #12]
      0xf9404848,  // ldr x8, [x2, #144]
      0x38e14916,  // ldrsb w22, [x8, w1, uxtw]
      0xb944ce68,  // ldr w8, [x19, #1228]
  };
  const uint32_t *f = app.game_symbol ? app.game_symbol(BIND_TEXTURE) : NULL;
  size_t n = f && app.game_symbol_size ? app.game_symbol_size(BIND_TEXTURE) / 4 : 0;
  size_t found = 0;
  for (size_t w = 0; w < sizeof words / sizeof *words; w++)
    for (size_t k = 0; k < n; k++)
      if (f[k] == words[w]) {
        found++;
        break;
      }
  int ok = n == 52 && found == sizeof words / sizeof *words && app.game_redirect &&
           !app.game_redirect(BIND_TEXTURE, (void *)f_bindTexture, (void **)&o_bindTexture);
  FNLOG(FNLOG_GL, "bindTexture: %s", ok ? "repeats filtered" : "the game's own (its code differs)");
}

static void f_glDeleteBuffers(GLsizei n, const GLuint *names) {
  ubo_known = 0;
  n_glDeleteBuffers(n, names);
}

// ---------------------------------------------------------------- depth and stencil
#define DEPTH_FBOS 64
static struct { GLuint fbo, tex; GLenum att, target; GLint level; } dfbo[DEPTH_FBOS];
static int ndfbo, tested, detached;  // tested: a depth or stencil test was on once: attached from then on
static void (*n_glFramebufferTexture2D)(GLenum, GLenum, GLenum, GLuint, GLint);
static void (*n_glDeleteFramebuffers)(GLsizei, const GLuint *);
static void (*n_glEnable)(GLenum);
static void (*r_glBindFramebuffer)(GLenum, GLuint);
static void (*r_glGetIntegerv)(GLenum, GLint *);

/** Every known depth/stencil texture attached (cleared as the game's clear does) or taken off. */
static void attach_all(int attach) {
  if (attach != detached) return;
  detached = !attach;
  GLint draw = 0;
  r_glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &draw);
  GLboolean sc = glIsEnabled(GL_SCISSOR_TEST), dm = GL_TRUE;
  GLint sm = 0;
  glGetBooleanv(GL_DEPTH_WRITEMASK, &dm);
  glGetIntegerv(GL_STENCIL_WRITEMASK, &sm);
  if (attach) {
    glDisable(GL_SCISSOR_TEST);
    glDepthMask(GL_TRUE);
    glStencilMask(0xff);
  }
  for (int i = 0; i < ndfbo; i++) {
    r_glBindFramebuffer(GL_DRAW_FRAMEBUFFER, dfbo[i].fbo);
    n_glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, dfbo[i].att, dfbo[i].target, attach ? dfbo[i].tex : 0, dfbo[i].level);
    if (attach) glClear(GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
  }
  if (attach) {
    if (sc) glEnable(GL_SCISSOR_TEST);
    glDepthMask(dm);
    glStencilMask((GLuint)sm);
  }
  r_glBindFramebuffer(GL_DRAW_FRAMEBUFFER, (GLuint)draw);
}
static void f_glEnable(GLenum cap) {
  if ((cap == GL_DEPTH_TEST || cap == GL_STENCIL_TEST) && !tested) {
    tested = 1;
    FNLOG(FNLOG_GL, "a %s test: depth/stencil attached again (%d framebuffers)", cap == GL_DEPTH_TEST ? "depth" : "stencil",
          ndfbo);
    attach_all(1);
  }
  n_glEnable(cap);
}
static void f_glFramebufferTexture2D(GLenum t, GLenum att, GLenum target, GLuint tex, GLint level) {
  if (t != GL_READ_FRAMEBUFFER && tex && !tested &&
      (att == GL_DEPTH_STENCIL_ATTACHMENT || att == GL_DEPTH_ATTACHMENT || att == GL_STENCIL_ATTACHMENT)) {
    GLint fbo = 0;
    r_glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &fbo);
    for (int i = 0; i < ndfbo; i++)  // the same framebuffer again (another size): in the place of the old one
      if (dfbo[i].fbo == (GLuint)fbo && dfbo[i].att == att) dfbo[i--] = dfbo[--ndfbo];
    if (ndfbo < DEPTH_FBOS) {
      dfbo[ndfbo].fbo = (GLuint)fbo, dfbo[ndfbo].tex = tex, dfbo[ndfbo].att = att;
      dfbo[ndfbo].target = target, dfbo[ndfbo++].level = level;
      if (detached || (on & DEPTH)) {
        if (!detached) attach_all(0);
        return;
      }
    }
  }
  n_glFramebufferTexture2D(t, att, target, tex, level);
}
static void f_glDeleteFramebuffers(GLsizei n, const GLuint *names) {
  for (GLsizei k = 0; k < n; k++)
    for (int i = 0; i < ndfbo; i++)
      if (names[k] && dfbo[i].fbo == names[k]) dfbo[i--] = dfbo[--ndfbo];
  n_glDeleteFramebuffers(n, names);
}

// ---------------------------------------------------------------- entry points
void fngl_fast_reset(void) {
  tex_known = smp_known = ubo_known = 0;
}

void *fngl_fast_wrap(const char *name, void *next, void *(*driver)(const char *)) {
  setup();
  fast_driver = driver;
  if (!next || !parts) return next;
#define W(part, fn) if ((parts & (part)) && !strcmp(name, #fn)) { n_##fn = next; return (void *)f_##fn; }
  W(UNIFORMS, glUseProgram) W(UNIFORMS, glUniform1i) W(UNIFORMS, glUniformBlockBinding) W(UNIFORMS, glBindBufferBase)
  W(UNIFORMS, glLinkProgram) W(UNIFORMS, glDeleteProgram) W(UNIFORMS, glDeleteBuffers)
  if ((parts & TEXTURES) && !strcmp(name, "glBindSampler")) hook_bind_texture();
  W(TEXTURES, glBindSampler) W(TEXTURES, glDeleteSamplers) W(TEXTURES, glDeleteTextures)
  if ((parts & DEPTH) && !r_glBindFramebuffer) {
    r_glBindFramebuffer = driver("glBindFramebuffer");
    r_glGetIntegerv = driver("glGetIntegerv");
  }
  W(DEPTH, glFramebufferTexture2D) W(DEPTH, glDeleteFramebuffers) W(DEPTH, glEnable)
#undef W
  return next;
}

static double thread_ms(void) {
  struct timespec t;
  clock_gettime(CLOCK_THREAD_CPUTIME_ID, &t);
  return t.tv_sec * 1e3 + t.tv_nsec / 1e6;
}
// The core's clock now in cycles a microsecond: a chain of 60000 additions, one a cycle. A frame is counted in cycles
// (its CPU time x the clock): the clock falls when there is less to do, and the time alone stays the same.
static double clock_mhz(void) {
  double t = thread_ms();
  uint64_t n = 60000 / 8;
  __asm__ volatile("1: add x9, x9, #1\n add x9, x9, #3\n add x9, x9, #1\n add x9, x9, #3\n add x9, x9, #1\n"
                   "add x9, x9, #3\n add x9, x9, #1\n add x9, x9, #3\n subs %0, %0, #1\n b.ne 1b" : "+r"(n) : : "x9", "cc");
  t = thread_ms() - t;
  return t > 0 ? 60.0 / t : 0;
}
static int by_value(const void *a, const void *b) {
  double x = *(const double *)a, y = *(const double *)b;
  return x < y ? -1 : x > y;
}
static double median(double *v, int n) {
  if (!n) return 0;
  qsort(v, (size_t)n, sizeof *v, by_value);
  return v[n / 2];
}

/** At 100 % the game binds framebuffers in the driver itself; a render scale puts ours in between (fn_upscale_bind). */
static void direct_framebuffers(void) {
  static void **p, *real;
  if (!real) {
    real = fast_driver("glBindFramebuffer");
    p = app.game_symbol ? app.game_symbol("glad_glBindFramebuffer") : NULL;
    if (!p) FNLOG(FNLOG_GL, "no glad_glBindFramebuffer in the game: through fn_upscale_bind");
  }
  void *want = fn_upscale_active() || fn_upscale_fbo() ? (void *)fn_upscale_bind : real;
  if (p && *p != want && (*p == real || *p == (void *)fn_upscale_bind)) {  // else a measurement's wrapper: left
    *p = want;
    FNLOG(FNLOG_GL, "glBindFramebuffer: %s", want == real ? "the driver's own" : "through the render scale");
  }
}

/** The GPU's work now: its busy share of the last second x its clock (Adreno's kgsl), 0 where it is not readable. */
static double gpu_mhz(void) {
  double busy = 0, all = 0, mhz = 0;
  FILE *f = fopen("/sys/class/kgsl/kgsl-3d0/gpubusy", "r");
  if (f) {
    if (fscanf(f, "%lf %lf", &busy, &all) != 2) all = 0;
    fclose(f);
  }
  f = fopen("/sys/class/kgsl/kgsl-3d0/clock_mhz", "r");
  if (f) {
    if (fscanf(f, "%lf", &mhz) != 1) mhz = 0;
    fclose(f);
  }
  return all > 0 ? busy / all * mhz : 0;
}

// FN_GL_AB: 240 frames with the parts, 240 without (the first 100 of each not counted), a line every 6 turns: medians.
void fngl_fast_frame(void) {
  if (fast_driver && (parts & DIRECT)) direct_framebuffers();
  if (!ab) return;
  enum { KEEP = 2000 };
  static double cpu0, mhz0, cpu[2][KEEP], gpu[2][KEEP];
  static int nc[2], ng[2], f, turn;
  int state = !!(on & ab);
  double ms = thread_ms() - cpu0, mhz = clock_mhz();
  if (f > 100 && nc[state] < KEEP) cpu[state][nc[state]++] = ms * (mhz0 + mhz) / 2e3;  // Mcycles
  if (f > 100 && f % 20 == 0 && ng[state] < KEEP) gpu[state][ng[state]++] = gpu_mhz();
  if (++f >= 240) {
    f = 0;
    on = state ? parts & ~ab : parts;
    if ((ab & DEPTH) && !tested) attach_all(state);
    if (++turn % 6 == 0 && nc[0] && nc[1]) {
      FNLOG(FNLOG_FRAME, "FN_GL_AB %d: render thread Mcycles a frame %.3f without, %.3f with; GPU load x MHz %.1f, %.1f (%d "
            "frames each); %ld calls left out, %d framebuffers with depth", ab, median(cpu[0], nc[0]), median(cpu[1], nc[1]),
            median(gpu[0], ng[0]), median(gpu[1], ng[1]), nc[1], skipped, ndfbo);
      memset(nc, 0, sizeof nc), memset(ng, 0, sizeof ng);
      skipped = 0;
    }
  }
  mhz0 = mhz;
  cpu0 = thread_ms();
}
