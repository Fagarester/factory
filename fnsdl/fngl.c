// GL layer: answers glad's function lookups for GraphicsInterfaceOpenGL.
//
// Rule: a GL name present in GLES 3.2 resolves to the driver function itself
// (no wrapper, no per-call cost). Only functions whose desktop semantics
// differ get an adapter here. Names with no GLES equivalent get a stub that
// logs its first call (log category "gl" or "vk"), so missing pieces show up at run time.
#include "../common/fncat.h"
#include "fngl.h"
#include "fngl_mem.h"
#include "tex/astc.h"
#include "fnsdl.h"
#include "app.h"
#include "fngl_tex.h"
#include "tex/direct.h"
#include "fngl_prof.h"
#include "vk/fnvk.h"
#include "fn_upscale.h"
#include "../common/fnlog.h"

#include <GLES3/gl32.h>
#include <dlfcn.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define GL_NUM_EXTENSIONS_ 0x821D
#define GL_CONTEXT_PROFILE_MASK_ 0x9126
#define GL_CONTEXT_CORE_PROFILE_BIT_ 0x1

static void *gles;
static void *(*egl_proc)(const char *);
#define fnlog(...) FNLOG(FNLOG_GL, __VA_ARGS__)
#define gltrace(...) FNLOG(FNLOG_GLTRACE, __VA_ARGS__)

static void *driver(const char *name) {
  void *p = gles ? dlsym(gles, name) : NULL;
  if (!p && egl_proc) p = egl_proc(name);
  return p;
}

// ---------------------------------------------------------------- real entry points
static const GLubyte *(*r_glGetString)(GLenum);
static void (*r_glGetIntegerv)(GLenum, GLint *);
static void (*r_glShaderSource)(GLuint, GLsizei, const GLchar *const *, const GLint *);
static void (*r_glClearDepthf)(GLfloat);
static void (*r_glDepthRangef)(GLfloat, GLfloat);
static void (*r_glDrawBuffers)(GLsizei, const GLenum *);
static void (*r_glPolygonModeNV)(GLenum, GLenum);

// ---------------------------------------------------------------- extensions
// Desktop extension names reported to the game. Each one is reported only
// when the GLES driver has the matching feature (NULL = core in GLES 3.2).
static const struct { const char *desktop, *gles; int opt_in; } ext_map[] = {
  {"GL_ARB_texture_storage", NULL},
  {"GL_ARB_copy_image", NULL},
  {"GL_KHR_debug", NULL},
  {"GL_EXT_texture_compression_s3tc", "@s3tc"},  // native or converted (fngl_tex.c)
  {"GL_ARB_texture_compression_bptc", "GL_EXT_texture_compression_bptc"},
  {"GL_ARB_texture_compression_rgtc", "@rgtc"},
  // Opt-in (FNGL_ENABLE_EXTENSIONS): turned off while missing geometry was hunted (2026-11-16); that was not its
  // fault (LEARNING.md), but nobody measured it on since.
  {"GL_ARB_buffer_storage", "GL_EXT_buffer_storage", 1},
  {"GL_EXT_texture_filter_anisotropic", "GL_EXT_texture_filter_anisotropic"},
  {"GL_ARB_texture_filter_anisotropic", "GL_EXT_texture_filter_anisotropic"},
};
static const char *extensions[sizeof ext_map / sizeof ext_map[0] + 1];
static int num_extensions;

static int driver_has(const char *name) {
  const GLubyte *(*gsi)(GLenum, GLuint) = (const GLubyte *(*)(GLenum, GLuint))driver("glGetStringi");
  GLint n = 0;
  r_glGetIntegerv(GL_NUM_EXTENSIONS, &n);
  for (GLint i = 0; i < n; i++)
    if (!strcmp((const char *)gsi(GL_EXTENSIONS, (GLuint)i), name)) return 1;
  return 0;
}

static void build_extensions(void) {
  fngl_tex_init(driver_has, driver);
  const char *off = getenv("FNGL_DISABLE_EXTENSIONS");  // comma separated desktop names
  const char *on = getenv("FNGL_ENABLE_EXTENSIONS");    // opt-in ones, comma separated
  for (size_t i = 0; i < sizeof ext_map / sizeof ext_map[0]; i++) {
    if (off && strstr(off, ext_map[i].desktop)) continue;
    if (ext_map[i].opt_in && !(on && strstr(on, ext_map[i].desktop))) continue;
    const char *g = ext_map[i].gles;
    if (g && !strcmp(g, "@s3tc")) { if (!fngl_tex_family(FNGL_TEX_S3TC)) continue; }
    else if (g && !strcmp(g, "@rgtc")) { if (!fngl_tex_family(FNGL_TEX_RGTC)) continue; }
    else if (g && !driver_has(g)) continue;
    extensions[num_extensions++] = ext_map[i].desktop;
  }
  fnlog("reporting %d extensions", num_extensions);
  for (int i = 0; i < num_extensions; i++) fnlog("  %s", extensions[i]);
}

// ---------------------------------------------------------------- adapters
static char version_string[256];

// The desktop GL version the game is told: 4.1 (the 2.1.23 demo refuses 3.3: "requires OpenGL version 4.1").
// The game's glad loads only up to 3.3 functions. Checked in proot: demo 2.1.23 menu, full 2.1.19 menu and
// 2m_final map. FNGL_GL_VERSION=3.3 gives the old answer.
void fngl_reported_version(int *major, int *minor) {
  static int maj = -1, min = -1;
  if (maj < 0) {
    const char *e = getenv("FNGL_GL_VERSION");
    maj = 4;
    min = 1;
    if (e && sscanf(e, "%d.%d", &maj, &min) != 2) maj = 4, min = 1;
  }
  *major = maj;
  *minor = min;
}

static char glsl_version[16];

static const GLubyte *a_glGetString(GLenum name) {
  switch (name) {
    case GL_VERSION: return (const GLubyte *)version_string;
    case GL_SHADING_LANGUAGE_VERSION: return (const GLubyte *)glsl_version;
    case GL_EXTENSIONS: return (const GLubyte *)"";
  }
  return r_glGetString(name);
}

static const GLubyte *a_glGetStringi(GLenum name, GLuint i) {
  if (name == GL_EXTENSIONS && (int)i < num_extensions) return (const GLubyte *)extensions[i];
  return NULL;
}

static void a_glGetIntegerv(GLenum pname, GLint *v) {
  switch (pname) {
    case GL_NUM_EXTENSIONS_: *v = num_extensions; return;
    case GL_MAJOR_VERSION: { int a, b; fngl_reported_version(&a, &b); *v = a; return; }
    case GL_MINOR_VERSION: { int a, b; fngl_reported_version(&a, &b); *v = b; return; }
    case GL_CONTEXT_PROFILE_MASK_: *v = GL_CONTEXT_CORE_PROFILE_BIT_; return;
    case 0x821E /* GL_CONTEXT_FLAGS */: *v = 0; return;
  }
  r_glGetIntegerv(pname, v);
  if ((pname == GL_DRAW_FRAMEBUFFER_BINDING || pname == GL_READ_FRAMEBUFFER_BINDING) && fn_upscale_fbo() &&
      (GLuint)*v == fn_upscale_fbo())
    *v = 0;  // the offscreen frame stands in for the window
}

// GLSL 330 (SPIRV-Cross output) -> ESSL 3.20: new #version line and default
// precisions; the rest of the source stays as is.
static const char es_header[] =
    "#version 320 es\n"
    "precision highp float;\n"
    "precision highp int;\n"
    "precision highp sampler2D;\n"
    "precision highp sampler3D;\n"
    "precision highp sampler2DArray;\n"
    "precision highp samplerBuffer;\n"
    "precision highp samplerCube;\n"
    "precision highp sampler2DShadow;\n"
    "precision highp sampler2DArrayShadow;\n"
    "precision highp isampler2D;\n"
    "precision highp usampler2D;\n"
    "precision highp isampler2DArray;\n"
    "precision highp usampler2DArray;\n"
    "precision highp isamplerBuffer;\n"
    "precision highp usamplerBuffer;\n"
    "precision highp sampler2DMS;\n";

static void a_glShaderSource(GLuint sh, GLsizei count, const GLchar *const *str, const GLint *len) {
  size_t total = 0;
  for (GLsizei i = 0; i < count; i++) total += len && len[i] >= 0 ? (size_t)len[i] : strlen(str[i]);
  char *src = malloc(total + 1);
  size_t o = 0;
  for (GLsizei i = 0; i < count; i++) {
    size_t l = len && len[i] >= 0 ? (size_t)len[i] : strlen(str[i]);
    memcpy(src + o, str[i], l);
    o += l;
  }
  src[o] = 0;
  const char *body = src;
  char *v = strstr(src, "#version");
  if (v) {
    char *eol = strchr(v, '\n');
    body = eol ? eol + 1 : v + strlen(v);
    // Anything before #version (comments) is dropped: ESSL needs it first.
  }
  size_t hl = sizeof es_header - 1, bl = strlen(body);
  char *out = malloc(hl + bl + 16);
  memcpy(out, es_header, hl);
  memcpy(out + hl, "#line 2\n", 8);
  memcpy(out + hl + 8, body, bl + 1);
  const GLchar *p = out;
  r_glShaderSource(sh, 1, &p, NULL);
  gltrace("shader %u:\n%s", sh, out);
  free(out);
  free(src);
}

static void a_glClearDepth(double d) { r_glClearDepthf((GLfloat)d); }
static void a_glDepthRange(double n, double f) { r_glDepthRangef((GLfloat)n, (GLfloat)f); }
// GL_BACK means the window; with a render scale the window is the offscreen frame.
static GLenum back_to_attachment(GLenum b, GLenum binding) {
  GLint cur = 0;
  if (b != GL_BACK || !fn_upscale_fbo()) return b;
  r_glGetIntegerv(binding, &cur);
  return (GLuint)cur == fn_upscale_fbo() ? GL_COLOR_ATTACHMENT0 : b;
}
static void a_glDrawBuffer(GLenum b) {
  b = back_to_attachment(b, GL_DRAW_FRAMEBUFFER_BINDING);
  r_glDrawBuffers(1, &b);
}
static void a_glDrawBuffers(GLsizei n, const GLenum *bufs) {
  if (n == 1) { a_glDrawBuffer(bufs[0]); return; }
  r_glDrawBuffers(n, bufs);
}
static void (*r_glReadBuffer)(GLenum);
static void a_glReadBuffer(GLenum b) { r_glReadBuffer(back_to_attachment(b, GL_READ_FRAMEBUFFER_BINDING)); }
static void (*r_glInvalidateFramebuffer)(GLenum, GLsizei, const GLenum *);
// how each pass treats what its framebuffer held (Mali, a tiler: neither cleared nor invalidated = the whole
// framebuffer read back from memory into the tiles first): PF_* bits
enum { PF_COLOR = 1, PF_DEPTH = 2, PF_STENCIL = 4, PF_SCISSORED = 8, PF_INVALIDATED = 16, PF_DEPTH_TEST = 32,
       PF_STENCIL_TEST = 64, PF_DRAWN = 128, PF_N = 8 };
static void pass_note(unsigned bits);  // FN_GPU_PASSES
static void a_glInvalidateFramebuffer(GLenum target, GLsizei n, const GLenum *att) {
  if (target != GL_READ_FRAMEBUFFER) pass_note(PF_INVALIDATED);
  GLint cur = 0;
  r_glGetIntegerv(target == GL_READ_FRAMEBUFFER ? GL_READ_FRAMEBUFFER_BINDING : GL_DRAW_FRAMEBUFFER_BINDING, &cur);
  if (!fn_upscale_fbo() || (GLuint)cur != fn_upscale_fbo() || n > 8) { r_glInvalidateFramebuffer(target, n, att); return; }
  GLenum a[8];
  for (GLsizei i = 0; i < n; i++)
    a[i] = att[i] == GL_COLOR ? GL_COLOR_ATTACHMENT0 : att[i] == GL_DEPTH ? GL_DEPTH_ATTACHMENT
         : att[i] == GL_STENCIL ? GL_STENCIL_ATTACHMENT : att[i];
  r_glInvalidateFramebuffer(target, n, a);
}
static void a_glBindFragDataLocation(GLuint p, GLuint c, const GLchar *n) { (void)p; (void)c; (void)n; }
static void a_glPolygonMode(GLenum face, GLenum mode) {
  if (r_glPolygonModeNV) r_glPolygonModeNV(face, mode);
}

// Sampler parameters that GLES does not have.
static void (*r_glSamplerParameteri)(GLuint, GLenum, GLint);
static void (*r_glSamplerParameterf)(GLuint, GLenum, GLfloat);
static int sampler_param_ok(GLenum p) {
  if (p == 0x8501 /* GL_TEXTURE_LOD_BIAS */) return 0;
  return 1;
}
static void a_glSamplerParameteri(GLuint s, GLenum p, GLint v) {
  gltrace("glSamplerParameteri 0x%x 0x%x", p, v);
  if (sampler_param_ok(p)) r_glSamplerParameteri(s, p, v);
}
static void a_glSamplerParameterf(GLuint s, GLenum p, GLfloat v) {
  gltrace("glSamplerParameterf 0x%x %f", p, v);
  if (sampler_param_ok(p)) r_glSamplerParameterf(s, p, v);
}

// glGetTexImage: attach the bound texture level to a temporary framebuffer
// and read it with glReadPixels (works into a pixel pack buffer too).
static GLuint readback_fbo;
static int bytes_per_pixel(GLenum format, GLenum type) {
  int c = 4;
  switch (format) {
    case GL_RED: case GL_RED_INTEGER: case GL_DEPTH_COMPONENT: c = 1; break;
    case GL_RG: case GL_RG_INTEGER: c = 2; break;
    case GL_RGB: case GL_RGB_INTEGER: c = 3; break;
  }
  switch (type) {
    case GL_UNSIGNED_BYTE: case GL_BYTE: return c;
    case GL_UNSIGNED_SHORT: case GL_SHORT: case GL_HALF_FLOAT: return c * 2;
    case GL_UNSIGNED_INT: case GL_INT: case GL_FLOAT: return c * 4;
  }
  return 4;  // packed 32-bit types
}
// Readback of textures that cannot be framebuffer attachments (compressed):
// draw the level into an RGBA8 target with a sampling shader.
static GLuint blit_prog, blit_vao, blit_tex, blit_fbo;
static GLint blit_level_loc;
static void (*r_glUseProgram)(GLuint);
static GLuint compile(GLenum type, const char *src) {
  GLuint sh = glCreateShader(type);
  r_glShaderSource(sh, 1, &src, NULL);
  glCompileShader(sh);
  return sh;
}
static int draw_readback(GLuint tex, GLint level, GLint w, GLint h, GLenum format, GLenum type, void *pixels) {
  if (format != GL_RGBA || type != GL_UNSIGNED_BYTE) return 0;
  if (!blit_prog) {
    GLuint vs = compile(GL_VERTEX_SHADER,
        "#version 300 es\nout vec2 uv;\nvoid main(){vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));"
        "uv=p;gl_Position=vec4(p*2.0-1.0,0.0,1.0);}\n");
    GLuint fs = compile(GL_FRAGMENT_SHADER,
        "#version 300 es\nprecision highp float;\nuniform sampler2D t;uniform float lv;in vec2 uv;out vec4 c;"
        "void main(){c=textureLod(t,uv,lv);}\n");
    blit_prog = glCreateProgram();
    glAttachShader(blit_prog, vs);
    glAttachShader(blit_prog, fs);
    glLinkProgram(blit_prog);
    blit_level_loc = glGetUniformLocation(blit_prog, "lv");
    glGenVertexArrays(1, &blit_vao);
    glGenFramebuffers(1, &blit_fbo);
  }
  GLint prog, vao, active, unit_tex, unit_smp, draw_fbo, read_fbo, vp[4], pack_buf, unpack_buf;
  r_glGetIntegerv(GL_CURRENT_PROGRAM, &prog);
  r_glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &vao);
  r_glGetIntegerv(GL_ACTIVE_TEXTURE, &active);
  r_glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &draw_fbo);
  r_glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &read_fbo);
  r_glGetIntegerv(GL_VIEWPORT, vp);
  r_glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &unpack_buf);
  r_glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &pack_buf);
  GLboolean blend = glIsEnabled(GL_BLEND), depth = glIsEnabled(GL_DEPTH_TEST), scissor = glIsEnabled(GL_SCISSOR_TEST),
            cull = glIsEnabled(GL_CULL_FACE), stencil = glIsEnabled(GL_STENCIL_TEST), mask[4];
  glGetBooleanv(GL_COLOR_WRITEMASK, mask);
  glActiveTexture(GL_TEXTURE0);
  r_glGetIntegerv(GL_TEXTURE_BINDING_2D, &unit_tex);
  r_glGetIntegerv(GL_SAMPLER_BINDING, &unit_smp);

  if (!blit_tex) glGenTextures(1, &blit_tex);
  glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
  glBindTexture(GL_TEXTURE_2D, blit_tex);
  glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
  glBindFramebuffer(GL_FRAMEBUFFER, blit_fbo);
  glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, blit_tex, 0);
  glBindTexture(GL_TEXTURE_2D, tex);
  glBindSampler(0, 0);
  glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST); glDisable(GL_SCISSOR_TEST);
  glDisable(GL_CULL_FACE); glDisable(GL_STENCIL_TEST);
  glColorMask(1, 1, 1, 1);
  glViewport(0, 0, w, h);
  r_glUseProgram(blit_prog);
  glUniform1f(blit_level_loc, (float)level);
  glBindVertexArray(blit_vao);
  glDrawArrays(GL_TRIANGLES, 0, 3);
  glBindBuffer(GL_PIXEL_PACK_BUFFER, (GLuint)pack_buf);
  glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, pixels);

  glBindBuffer(GL_PIXEL_UNPACK_BUFFER, (GLuint)unpack_buf);
  glBindTexture(GL_TEXTURE_2D, (GLuint)unit_tex);
  glBindSampler(0, (GLuint)unit_smp);
  glActiveTexture((GLenum)active);
  fngl_bind_cache_reset();  // our own binds: the filter forgets (fngl.c)
  glBindVertexArray((GLuint)vao);
  r_glUseProgram((GLuint)prog);
  glBindFramebuffer(GL_DRAW_FRAMEBUFFER, (GLuint)draw_fbo);
  glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)read_fbo);
  glViewport(vp[0], vp[1], vp[2], vp[3]);
  glColorMask(mask[0], mask[1], mask[2], mask[3]);
  if (blend) glEnable(GL_BLEND);
  if (depth) glEnable(GL_DEPTH_TEST);
  if (scissor) glEnable(GL_SCISSOR_TEST);
  if (cull) glEnable(GL_CULL_FACE);
  if (stencil) glEnable(GL_STENCIL_TEST);
  return 1;
}

static void a_glGetTexImage(GLenum target, GLint level, GLenum format, GLenum type, void *pixels) {
  GLenum binding = target == GL_TEXTURE_2D_ARRAY ? GL_TEXTURE_BINDING_2D_ARRAY
                 : target == GL_TEXTURE_3D ? GL_TEXTURE_BINDING_3D : GL_TEXTURE_BINDING_2D;
  GLint tex = 0, w = 0, h = 0, d = 1, old_fbo = 0, pack_align = 4;
  r_glGetIntegerv(binding, &tex);
  glGetTexLevelParameteriv(target, level, GL_TEXTURE_WIDTH, &w);
  glGetTexLevelParameteriv(target, level, GL_TEXTURE_HEIGHT, &h);
  if (target != GL_TEXTURE_2D) glGetTexLevelParameteriv(target, level, GL_TEXTURE_DEPTH, &d);
  r_glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &old_fbo);
  r_glGetIntegerv(GL_PACK_ALIGNMENT, &pack_align);
  if (!readback_fbo) glGenFramebuffers(1, &readback_fbo);
  glBindFramebuffer(GL_READ_FRAMEBUFFER, readback_fbo);
  size_t row = (size_t)w * bytes_per_pixel(format, type);
  row = (row + pack_align - 1) / pack_align * pack_align;
  for (GLint layer = 0; layer < d; layer++) {
    if (target == GL_TEXTURE_2D)
      glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, level);
    else
      glFramebufferTextureLayer(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, tex, level, layer);
    GLenum st = glCheckFramebufferStatus(GL_READ_FRAMEBUFFER);
    if (st != GL_FRAMEBUFFER_COMPLETE && target == GL_TEXTURE_2D &&
        draw_readback((GLuint)tex, level, w, h, format, type, pixels)) {
      gltrace("glGetTexImage via draw (texture not attachable)");
      break;
    }
    if (st != GL_FRAMEBUFFER_COMPLETE) {
      fnlog("glGetTexImage: framebuffer incomplete 0x%x (target 0x%x format 0x%x type 0x%x)", st, target, format, type);
      break;
    }
    glReadPixels(0, 0, w, h, format, type, (char *)pixels + (size_t)layer * row * h);
  }
  glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
  glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)old_fbo);
  gltrace("glGetTexImage target 0x%x level %d %dx%dx%d format 0x%x type 0x%x", target, level, w, h, d, format, type);
}

// ---- compressed textures: size query and readback
static int block_bytes(GLint ifmt) {
  switch (ifmt) {
    case 0x83F0: case 0x83F1: case 0x8C4C: case 0x8C4D:  // BC1
    case 0x8DBB: case 0x8DBC:                            // RGTC1 (BC4)
    case 0x9270: case 0x9271: case 0x9274: case 0x9275: case 0x9276: case 0x9277:  // EAC R11, ETC2 RGB
      return 8;
    case 0x83F2: case 0x83F3: case 0x8C4E: case 0x8C4F:  // BC2, BC3
    case 0x8DBD: case 0x8DBE:                            // RGTC2 (BC5)
    case 0x8E8C: case 0x8E8D: case 0x8E8E: case 0x8E8F:  // BPTC (BC7, BC6H)
    case 0x9272: case 0x9273: case 0x9278: case 0x9279:  // EAC RG11, ETC2 RGBA
      return 16;
  }
  return 0;
}

static void (*r_glGetTexLevelParameteriv)(GLenum, GLint, GLenum, GLint *);
static int compressed_level_size(GLenum target, GLint level) {
  GLint w = 0, h = 0, d = 1, f = 0;
  r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_WIDTH, &w);
  r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_HEIGHT, &h);
  if (target != GL_TEXTURE_2D) r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_DEPTH, &d);
  r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_INTERNAL_FORMAT, &f);
  int bb = block_bytes(f);
  return bb ? ((w + 3) / 4) * ((h + 3) / 4) * d * bb : 0;
}

static void a_glGetTexLevelParameteriv(GLenum target, GLint level, GLenum pname, GLint *v) {
  GLenum bc = (pname == 0x86A0 || pname == GL_TEXTURE_INTERNAL_FORMAT || pname == GL_TEXTURE_COMPRESSED)
                  ? fngl_tex_emulated(target) : 0;
  if (bc) {  // converted texture: answer as the BC texture the game created
    GLint w = 0, h = 0, d = 1;
    r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_WIDTH, &w);
    r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_HEIGHT, &h);
    if (target != GL_TEXTURE_2D) r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_DEPTH, &d);
    *v = pname == 0x86A0 ? fngl_tex_level_size(bc, w, h, d) : pname == GL_TEXTURE_COMPRESSED ? 1 : (GLint)bc;
    return;
  }
  if (pname == 0x86A0 /* GL_TEXTURE_COMPRESSED_IMAGE_SIZE */) { *v = compressed_level_size(target, level); return; }
  r_glGetTexLevelParameteriv(target, level, pname, v);
}

static void a_glGetCompressedTexImage(GLenum target, GLint level, void *img) {
  GLenum bc = fngl_tex_emulated(target);
  // converted: the BC bytes no longer exist, zeros (the GPU compression self-test then fails). The game's own
  // ETC2 blocks (tex/direct.c) are read back below as they are (its sprite atlas cache); BC4 / BC5 held as EAC are
  // read back and made BC again (fngl_tex.c: the shadow and mask atlases in the game's atlas cache).
  GLenum back = bc == 0x8DBB || bc == 0x8DBD ? bc : 0;
  if (bc && !fngl_tex_direct(target) && !back) {
    GLint w = 0, h = 0, d = 1, pack = 0;
    r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_WIDTH, &w);
    r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_HEIGHT, &h);
    if (target != GL_TEXTURE_2D) r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_DEPTH, &d);
    size_t n = (size_t)fngl_tex_level_size(bc, w, h, d);
    r_glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &pack);
    void *z = calloc(1, n ? n : 1);
    if (pack) glBufferSubData(GL_PIXEL_PACK_BUFFER, (GLintptr)img, (GLsizeiptr)n, z);
    else memcpy(img, z, n);
    free(z);
    return;
  }
  if (target != GL_TEXTURE_2D) { fnlog("glGetCompressedTexImage: target 0x%x not supported", target); return; }
  GLint tex = 0, w = 0, h = 0, f = 0, old_fbo = 0, pack_buf = 0;
  r_glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex);
  r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_WIDTH, &w);
  r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_HEIGHT, &h);
  r_glGetTexLevelParameteriv(target, level, GL_TEXTURE_INTERNAL_FORMAT, &f);
  int bb = block_bytes(f);
  if (!bb) { fnlog("glGetCompressedTexImage: unknown format 0x%x", f); return; }
  GLint bw = (w + 3) / 4, bh = (h + 3) / 4;
  // Same block size uncompressed format: one texel = one block.
  GLuint tmp;
  glGenTextures(1, &tmp);
  glBindTexture(GL_TEXTURE_2D, tmp);
  glTexStorage2D(GL_TEXTURE_2D, 1, bb == 8 ? GL_RG32UI : GL_RGBA32UI, bw, bh);
  glBindTexture(GL_TEXTURE_2D, (GLuint)tex);
  fngl_bind_cache_reset();  // our own binds: the filter forgets (fngl.c)
  // In pieces of 64 x 64 blocks: one glCopyImageSubData of a whole atlas (8192 x 8184) loses blocks on Adreno 830
  // after a few dozen block rows — the game's sprite atlas cache was written with parts of the atlases shifted
  // (sprites jumping a few pixels, 2026-11-19; tests/bcreadback.c). Partial edge blocks (a level not a multiple
  // of 4) go in calls of their own; the driver still does not copy those (1-3 edge texels of small mip levels).
  {
    const int tile = 64;
    int fw = w / 4, fh = h / 4;  // whole blocks
    for (int by = 0; by < fh; by += tile)
      for (int bx = 0; bx < fw; bx += tile) {
        int cw = bx + tile > fw ? fw - bx : tile, ch = by + tile > fh ? fh - by : tile;
        glCopyImageSubData((GLuint)tex, GL_TEXTURE_2D, level, bx * 4, by * 4, 0, tmp, GL_TEXTURE_2D, 0, bx, by, 0, cw * 4,
                           ch * 4, 1);
      }
    if (w % 4)
      for (int by = 0; by < fh; by += tile) {
        int ch = by + tile > fh ? fh - by : tile;
        glCopyImageSubData((GLuint)tex, GL_TEXTURE_2D, level, fw * 4, by * 4, 0, tmp, GL_TEXTURE_2D, 0, fw, by, 0, w % 4,
                           ch * 4, 1);
      }
    if (h % 4)
      for (int bx = 0; bx < fw; bx += tile) {
        int cw = bx + tile > fw ? fw - bx : tile;
        glCopyImageSubData((GLuint)tex, GL_TEXTURE_2D, level, bx * 4, fh * 4, 0, tmp, GL_TEXTURE_2D, 0, bx, fh, 0, cw * 4,
                           h % 4, 1);
      }
    if (w % 4 && h % 4)
      glCopyImageSubData((GLuint)tex, GL_TEXTURE_2D, level, fw * 4, fh * 4, 0, tmp, GL_TEXTURE_2D, 0, fw, fh, 0, w % 4,
                         h % 4, 1);
  }
  r_glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &old_fbo);
  r_glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &pack_buf);
  if (!readback_fbo) glGenFramebuffers(1, &readback_fbo);
  glBindFramebuffer(GL_READ_FRAMEBUFFER, readback_fbo);
  glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tmp, 0);
  uint32_t *px = malloc((size_t)bw * bh * 16);
  glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
  GLint align;
  r_glGetIntegerv(GL_PACK_ALIGNMENT, &align);
  glPixelStorei(GL_PACK_ALIGNMENT, 4);
  glReadPixels(0, 0, bw, bh, GL_RGBA_INTEGER, GL_UNSIGNED_INT, px);
  glPixelStorei(GL_PACK_ALIGNMENT, align);
  size_t n = (size_t)bw * bh, size = n * bb;
  if (bb == 8)
    for (size_t i = 0; i < n; i++) { px[i * 2] = px[i * 4]; px[i * 2 + 1] = px[i * 4 + 1]; }
  if (back && !fngl_tex_direct(target)) fngl_tex_eac_to_bc(back, px, n);
  if (pack_buf) {
    glBindBuffer(GL_PIXEL_PACK_BUFFER, (GLuint)pack_buf);
    glBufferSubData(GL_PIXEL_PACK_BUFFER, (GLintptr)img, (GLsizeiptr)size, px);
  } else {
    memcpy(img, px, size);
  }
  free(px);
  glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
  glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)old_fbo);
  glDeleteTextures(1, &tmp);
  gltrace("glGetCompressedTexImage %dx%d format 0x%x -> %zu bytes", w, h, f, size);
}

// ---- tracing of texture writes, buffers and draws (log category "gltrace": wrappers installed only then)
static void (*r_glCopyImageSubData)(GLuint, GLenum, GLint, GLint, GLint, GLint, GLuint, GLenum, GLint, GLint, GLint, GLint, GLsizei, GLsizei, GLsizei);
static void (*r_glCompressedTexSubImage2D)(GLenum, GLint, GLint, GLint, GLsizei, GLsizei, GLenum, GLsizei, const void *);
static void (*r_glCompressedTexSubImage3D)(GLenum, GLint, GLint, GLint, GLint, GLsizei, GLsizei, GLsizei, GLenum, GLsizei, const void *);
static int trace;  // the "gltrace" category was on when the game asked for its functions
#define TRACE(...) gltrace(__VA_ARGS__)
static void t_glCopyImageSubData(GLuint s, GLenum st, GLint sl, GLint sx, GLint sy, GLint sz, GLuint d, GLenum dt, GLint dl,
                                 GLint dx, GLint dy, GLint dz, GLsizei w, GLsizei h, GLsizei dd) {
  TRACE("glCopyImageSubData src %u t0x%x l%d (%d,%d,%d) -> dst %u t0x%x l%d (%d,%d,%d) %dx%dx%d", s, st, sl, sx, sy, sz,
        d, dt, dl, dx, dy, dz, w, h, dd);
  r_glCopyImageSubData(s, st, sl, sx, sy, sz, d, dt, dl, dx, dy, dz, w, h, dd);
}
static void t_glCompressedTexSubImage2D(GLenum t, GLint l, GLint x, GLint y, GLsizei w, GLsizei h, GLenum f, GLsizei n, const void *p) {
  TRACE("glCompressedTexSubImage2D t0x%x l%d (%d,%d) %dx%d f0x%x size %d", t, l, x, y, w, h, f, n);
  r_glCompressedTexSubImage2D(t, l, x, y, w, h, f, n, p);
}
static void t_glCompressedTexSubImage3D(GLenum t, GLint l, GLint x, GLint y, GLint z, GLsizei w, GLsizei h, GLsizei d, GLenum f,
                                        GLsizei n, const void *p) {
  TRACE("glCompressedTexSubImage3D t0x%x l%d (%d,%d,%d) %dx%dx%d f0x%x size %d", t, l, x, y, z, w, h, d, f, n);
  r_glCompressedTexSubImage3D(t, l, x, y, z, w, h, d, f, n, p);
}

static void (*r_glReadPixels)(GLint, GLint, GLsizei, GLsizei, GLenum, GLenum, void *);
static void t_glReadPixels(GLint x, GLint y, GLsizei w, GLsizei h, GLenum f, GLenum t, void *p) {
  GLint fbo = 0, pbo = 0, rb = 0;
  if (trace) {
    r_glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &fbo);
    r_glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &pbo);
    r_glGetIntegerv(GL_READ_BUFFER, &rb);
  }
  r_glReadPixels(x, y, w, h, f, t, p);
  if (trace) {
    GLenum e = glGetError();
    TRACE("glReadPixels (%d,%d) %dx%d f0x%x t0x%x fbo %d readbuf 0x%x pbo %d -> err 0x%x", x, y, w, h, f, t, fbo, rb, pbo, e);
  }
}

// ---- buffer usage statistics ("gltrace"): printed every 2000 calls of glMapBufferRange
static void *(*r_glMapBufferRange)(GLenum, GLintptr, GLsizeiptr, GLbitfield);
static GLsync (*r_glFenceSync)(GLenum, GLbitfield);
static GLenum (*r_glClientWaitSync)(GLsync, GLbitfield, GLuint64);
static void (*r_glWaitSync)(GLsync, GLbitfield, GLuint64);
static int sync_maps;
static long st_map, st_fence, st_cwait, st_wait, st_access[64];
static void (*r_glBufferData)(GLenum, GLsizeiptr, const void *, GLenum);
static void (*r_glBindBuffer)(GLenum, GLuint);
static void (*r_glBindBufferRange)(GLenum, GLuint, GLuint, GLintptr, GLsizeiptr);
static GLuint bound_buf[16];
static int tidx(GLenum t) {
  switch (t) { case GL_ARRAY_BUFFER: return 0; case GL_ELEMENT_ARRAY_BUFFER: return 1; case GL_UNIFORM_BUFFER: return 2;
    case GL_TEXTURE_BUFFER: return 3; case GL_PIXEL_UNPACK_BUFFER: return 4; case GL_PIXEL_PACK_BUFFER: return 5; case GL_COPY_WRITE_BUFFER: return 6; }
  return 7;
}
static void t_glBindBuffer(GLenum t, GLuint b) { bound_buf[tidx(t)] = b; r_glBindBuffer(t, b); }
static void t_glBufferData(GLenum t, GLsizeiptr sz, const void *d, GLenum u) {
  if (sz >= 65536) { gltrace("glBufferData t0x%x buf %u size %ld data %p usage 0x%x", t, bound_buf[tidx(t)], (long)sz, d, u); }
  r_glBufferData(t, sz, d, u);
}
static void t_glBindBufferRange(GLenum t, GLuint i, GLuint b, GLintptr o, GLsizeiptr sz) {
  if ((st_map % 5000) < 3) { gltrace("glBindBufferRange t0x%x idx %u buf %u off %ld size %ld", t, i, b, (long)o, (long)sz); }
  r_glBindBufferRange(t, i, b, o, sz);
}
static void *t_glMapBufferRange(GLenum t, GLintptr o, GLsizeiptr l, GLbitfield a) {
  if (!trace) goto map;
  st_map++;
  if ((st_map % 5000) < 6) { gltrace("map t0x%x buf %u off %ld len %ld acc 0x%x", t, bound_buf[tidx(t)], (long)o, (long)l, a); }
  st_access[a & 63]++;
  if (st_map % 2000 == 0) {
    gltrace("buffers: map %ld fence %ld clientwait %ld wait %ld", st_map, st_fence, st_cwait, st_wait);
    for (int i = 0; i < 64; i++) if (st_access[i]) gltrace("  access 0x%x: %ld", i, st_access[i]);
  }
map:
  if (sync_maps == 1) a &= ~GL_MAP_UNSYNCHRONIZED_BIT;
  // Mode 2 (default): a write map at offset 0 starts a new pass over a stream
  // buffer the game has just orphaned with glBufferData(NULL). Adreno does not
  // give new storage there for unsynchronized maps, so ask for it explicitly.
  if (sync_maps == 2 && o == 0 && (a & GL_MAP_UNSYNCHRONIZED_BIT) && (a & GL_MAP_WRITE_BIT))
    a = (a & ~GL_MAP_UNSYNCHRONIZED_BIT) | GL_MAP_INVALIDATE_BUFFER_BIT;
  return r_glMapBufferRange(t, o, l, a);
}
static GLsync t_glFenceSync(GLenum c, GLbitfield f) { st_fence++; return r_glFenceSync(c, f); }
static GLenum t_glClientWaitSync(GLsync s, GLbitfield f, GLuint64 t) { st_cwait++; return r_glClientWaitSync(s, f, t); }
static void t_glWaitSync(GLsync s, GLbitfield f, GLuint64 t) { st_wait++; r_glWaitSync(s, f, t); }

// ---- draw call statistics ("gltrace")
static void (*r_glDrawElementsBaseVertex)(GLenum, GLsizei, GLenum, const void *, GLint);
static void (*r_glDrawElements)(GLenum, GLsizei, GLenum, const void *);
static void (*r_glDrawElementsInstancedBaseVertex)(GLenum, GLsizei, GLenum, const void *, GLsizei, GLint);
static void (*r_glDrawArrays)(GLenum, GLint, GLsizei);
static void (*r_glDrawArraysInstanced)(GLenum, GLint, GLsizei, GLsizei);
static long dr_n[5], dr_maxcount[5], dr_maxbase[5], dr_type[5], dr_maxoff[5];
static void dr_note(int k, GLsizei count, GLenum type, const void *off, GLint base) {
  dr_n[k]++;
  if (count > dr_maxcount[k]) dr_maxcount[k] = count;
  if (base > dr_maxbase[k]) dr_maxbase[k] = base;
  if ((long)(intptr_t)off > dr_maxoff[k]) dr_maxoff[k] = (long)(intptr_t)off;
  dr_type[k] |= type == GL_UNSIGNED_SHORT ? 1 : type == GL_UNSIGNED_INT ? 2 : type == GL_UNSIGNED_BYTE ? 4 : 0;
  long total = dr_n[0] + dr_n[1] + dr_n[2] + dr_n[3] + dr_n[4];
  if (total % 50000 == 0) {
    static const char *nm[] = {"DrawElementsBaseVertex", "DrawElements", "DrawElementsInstancedBaseVertex", "DrawArrays", "DrawArraysInstanced"};
    for (int i = 0; i < 5; i++)
      if (dr_n[i]) gltrace("draw %s: n %ld maxcount %ld maxbase %ld maxoffset %ld types %ld", nm[i], dr_n[i], dr_maxcount[i], dr_maxbase[i], dr_maxoff[i], dr_type[i]);
  }
}
static void t_glDrawElementsBaseVertex(GLenum m, GLsizei c, GLenum t, const void *o, GLint b) { dr_note(0, c, t, o, b); r_glDrawElementsBaseVertex(m, c, t, o, b); }
static void t_glDrawElements(GLenum m, GLsizei c, GLenum t, const void *o) { dr_note(1, c, t, o, 0); r_glDrawElements(m, c, t, o); }
static void t_glDrawElementsInstancedBaseVertex(GLenum m, GLsizei c, GLenum t, const void *o, GLsizei i, GLint b) { dr_note(2, c, t, o, b); r_glDrawElementsInstancedBaseVertex(m, c, t, o, i, b); }
static void t_glDrawArrays(GLenum m, GLint f, GLsizei c) { dr_note(3, c, 0, (void *)(intptr_t)f, 0); r_glDrawArrays(m, f, c); }
static void t_glDrawArraysInstanced(GLenum m, GLint f, GLsizei c, GLsizei i) { dr_note(4, c, 0, (void *)(intptr_t)f, 0); r_glDrawArraysInstanced(m, f, c, i); }

// Render scale adapters (no change while the scale is 100 %).
static const struct { const char *name; void *fn; } scale_adapters[] = {
  {"glBindFramebuffer", (void *)fn_upscale_bind},
  {"glDrawBuffers", (void *)a_glDrawBuffers},
  {"glReadBuffer", (void *)a_glReadBuffer},
  {"glInvalidateFramebuffer", (void *)a_glInvalidateFramebuffer},
};

static const struct { const char *name; void *fn; } adapters[] = {
  {"glGetTexLevelParameteriv", (void *)a_glGetTexLevelParameteriv},
  {"glGetCompressedTexImage", (void *)a_glGetCompressedTexImage},
  {"glGetTexImage", (void *)a_glGetTexImage},
  {"glSamplerParameteri", (void *)a_glSamplerParameteri},
  {"glSamplerParameterf", (void *)a_glSamplerParameterf},
  {"glGetString", (void *)a_glGetString},
  {"glGetStringi", (void *)a_glGetStringi},
  {"glGetIntegerv", (void *)a_glGetIntegerv},
  {"glShaderSource", (void *)a_glShaderSource},
  {"glClearDepth", (void *)a_glClearDepth},
  {"glDepthRange", (void *)a_glDepthRange},
  {"glDrawBuffer", (void *)a_glDrawBuffer},
  {"glBindFragDataLocation", (void *)a_glBindFragDataLocation},
  {"glPolygonMode", (void *)a_glPolygonMode},
};

// ---------------------------------------------------------------- missing-function stubs
#define MAX_STUBS 1024
static const char *stub_names[MAX_STUBS];
static char stub_called[MAX_STUBS];
static int nstubs;

static uint64_t stub_hit(int i) {
  if (!stub_called[i]) {
    stub_called[i] = 1;
    int cat = fnvk_active() ? FNLOG_VK : FNLOG_GL;
    if (FNLOG_ON(cat)) {
      char bt[512];
      tex_direct_backtrace(bt, sizeof bt);
      fnlog_write(cat, "MISSING GL function called: %s (logged once; later calls are silent); callers:%s", stub_names[i], bt);
    }
  }
  return 0;
}

#include "fngl_stubs.h"
#define NSTUB_FUNCS ((int)(sizeof stubs / sizeof stubs[0]))

static void *make_stub(const char *name) {
  for (int i = 0; i < nstubs; i++)
    if (!strcmp(stub_names[i], name)) return (void *)stubs[i];
  if (nstubs >= NSTUB_FUNCS) return NULL;
  stub_names[nstubs] = strdup(name);
  return (void *)stubs[nstubs++];
}

// ---------------------------------------------------------------- public

void fngl_init(void *(*egl_get_proc)(const char *)) {
  egl_proc = egl_get_proc;
  const char *lib = getenv("FN_GLES_LIBRARY");  // e.g. ANGLE
  gles = lib ? dlopen(lib, RTLD_NOW | RTLD_LOCAL) : NULL;
  if (!gles) gles = dlopen("libGLESv3.so", RTLD_NOW | RTLD_LOCAL);
  if (!gles) gles = dlopen("libGLESv2.so", RTLD_NOW | RTLD_LOCAL);
  trace = FNLOG_ON(FNLOG_GLTRACE);
  fn_upscale_init();
  fn_upscale_set_bind((void (*)(GLenum, GLuint))driver("glBindFramebuffer"));
  // FNGL_SYNC_MAPS: 0 = as the game asks, 1 = all maps synchronized, 2 = invalidate on restart (default)
  const char *sm = getenv("FNGL_SYNC_MAPS");
  sync_maps = sm ? atoi(sm) : 2;
}

// Driver messages (log category "gldebug"): all but notifications, up to 5000.
static void GL_APIENTRY debug_cb(GLenum src, GLenum type, GLuint id, GLenum sev, GLsizei len, const GLchar *msg,
                                 const void *user) {
  static int count;
  (void)len; (void)user;
  if (sev == GL_DEBUG_SEVERITY_NOTIFICATION) return;
  if (count++ < 5000)
    FNLOG(FNLOG_GLDEBUG, "%s source 0x%x type 0x%x id %u: %s",
          sev == GL_DEBUG_SEVERITY_HIGH ? "HIGH" : sev == GL_DEBUG_SEVERITY_MEDIUM ? "medium" : "low", src, type, id, msg);
}

static int resolved_real;
static void resolve_real(void) {
  if (resolved_real) return;
  resolved_real = 1;
  r_glGetString = driver("glGetString");
  r_glGetIntegerv = driver("glGetIntegerv");
  r_glShaderSource = driver("glShaderSource");
  r_glClearDepthf = driver("glClearDepthf");
  r_glDepthRangef = driver("glDepthRangef");
  r_glDrawBuffers = driver("glDrawBuffers");
  r_glPolygonModeNV = driver("glPolygonModeNV");
  r_glReadBuffer = driver("glReadBuffer");
  r_glInvalidateFramebuffer = driver("glInvalidateFramebuffer");
  r_glSamplerParameteri = driver("glSamplerParameteri");
  r_glUseProgram = driver("glUseProgram");
  r_glGetTexLevelParameteriv = driver("glGetTexLevelParameteriv");
  r_glSamplerParameterf = driver("glSamplerParameterf");
  const char *gv = (const char *)r_glGetString(GL_VERSION);
  int vmaj, vmin;
  fngl_reported_version(&vmaj, &vmin);
  snprintf(version_string, sizeof version_string, "%d.%d.0 Core Profile (%s)", vmaj, vmin, gv ? gv : "GLES");
  snprintf(glsl_version, sizeof glsl_version, "%d.%d0", vmaj, vmin);
  fnlog("driver: %s / %s", r_glGetString(GL_RENDERER), gv ? gv : "?");
  build_extensions();
  if (FNLOG_ON(FNLOG_GLDEBUG)) {
    glEnable(GL_DEBUG_OUTPUT);
    glEnable(GL_DEBUG_OUTPUT_SYNCHRONOUS);
    glDebugMessageCallback(debug_cb, NULL);
  }
}


// ---- GPU time per render pass (FN_GPU_PASSES=1, a measurement): a GL_TIMESTAMP query at each bind of a draw
// framebuffer (the game's, through the upscaler's glBindFramebuffer) and at the frame's end; read 6 frames later; every
// 300 frames the "frame" log gets the mean GPU ms of each pass (its place in the frame, its framebuffer) and of the
// whole frame. To see where a tile GPU (Mali) spends the frame: passes, their switches (tile loads / stores).
#define GP_FRAMES 8
#define GP_MAX 64
static int gp_on = -1;
static void (*gp_gen)(GLsizei, GLuint *), (*gp_counter)(GLuint, GLenum), (*gp_get_u64)(GLuint, GLenum, GLuint64 *);
static void (*gp_get_iv)(GLuint, GLenum, GLint *);
static GLuint gp_q[GP_FRAMES][GP_MAX + 1];
static GLuint gp_fbo[GP_FRAMES][GP_MAX];
static unsigned gp_flags[GP_FRAMES][GP_MAX];
static GLboolean (*r_glIsEnabled)(GLenum);
static int gp_fl_cnt[GP_MAX][PF_N];  // frames with each PF_ bit, per pass
static double gp_cpu[GP_FRAMES][GP_MAX + 1], gp_start[GP_FRAMES];  // CPU time of each bind / the frame's end; its start
static double gp_off;  // CPU seconds minus GPU seconds (synced every 60 frames)
static double tl_cpu[GP_MAX], tl_gs[GP_MAX], tl_ge[GP_MAX], tl_frame, tl_ticks, tl_tick_first, tl_tick_frames;
static double tl_end_gpu;
static int gp_n[GP_FRAMES], gp_cur, gp_frames;
static double gp_sum[GP_MAX], gp_frame_sum;
static GLuint gp_name[GP_MAX];
static int gp_cnt[GP_MAX], gp_samples;

static int gp_enabled(void) {
  if (gp_on < 0) {
    const char *e = getenv("FN_GPU_PASSES");
    gp_on = e && !strcmp(e, "1");
    if (gp_on) {
      gp_gen = driver("glGenQueries");
      gp_counter = driver("glQueryCounterEXT");
      if (!gp_counter) gp_counter = driver("glQueryCounter");
      gp_get_u64 = driver("glGetQueryObjectui64vEXT");
      gp_get_iv = driver("glGetQueryObjectivEXT");
      r_glIsEnabled = driver("glIsEnabled");
      if (!gp_gen || !gp_counter || !gp_get_u64 || !gp_get_iv) {
        FNLOG(FNLOG_FRAME, "GPU passes: no timer queries");
        gp_on = 0;
      } else
        for (int f = 0; f < GP_FRAMES; f++) gp_gen(GP_MAX + 1, gp_q[f]);
    }
  }
  return gp_on;
}

/** Once per framebuffer: what is attached (textures described by FN_GL_MEM when on). */
static void describe_fbo(unsigned fbo) {
  static unsigned seen[32];
  static int n;
  for (int i = 0; i < n; i++)
    if (seen[i] == fbo) return;
  if (n == 32) return;
  seen[n++] = fbo;
  static const GLenum att[] = {GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1, GL_DEPTH_ATTACHMENT, GL_STENCIL_ATTACHMENT};
  static const char *const an[] = {"colour0", "colour1", "depth", "stencil"};
  char line[512];
  int k = snprintf(line, sizeof line, "framebuffer %u:", fbo);
  void (*get)(GLenum, GLenum, GLenum, GLint *) = driver("glGetFramebufferAttachmentParameteriv");
  for (int i = 0; i < 4 && fbo && get; i++) {
    GLint type = 0, name = 0;
    get(GL_DRAW_FRAMEBUFFER, att[i], GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE, &type);
    if (!type) continue;
    get(GL_DRAW_FRAMEBUFFER, att[i], GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME, &name);
    char d[96];
    fngl_mem_describe(type == GL_TEXTURE, (unsigned)name, d, sizeof d);
    k = fn_catf(line, sizeof line, k, " %s %s %d (%s)", an[i], type == GL_TEXTURE ? "texture" : "renderbuffer", name, d);
  }
  FNLOG(FNLOG_FRAME, "%s", line);
}

static void (*r_glEnable)(GLenum);
static void g_glEnable(GLenum cap) {
  if (cap == GL_DEPTH_TEST) pass_note(PF_DEPTH_TEST);
  else if (cap == GL_STENCIL_TEST) pass_note(PF_STENCIL_TEST);
  r_glEnable(cap);
}
static void (*p_glDrawElements)(GLenum, GLsizei, GLenum, const void *);
static void (*p_glDrawElementsBaseVertex)(GLenum, GLsizei, GLenum, const void *, GLint);
static void (*p_glDrawElementsInstancedBaseVertex)(GLenum, GLsizei, GLenum, const void *, GLsizei, GLint);
static void (*p_glDrawArrays)(GLenum, GLint, GLsizei);
static void (*p_glDrawArraysInstanced)(GLenum, GLint, GLsizei, GLsizei);
static void p2_glDrawElements(GLenum m, GLsizei c, GLenum t, const void *o) { pass_note(PF_DRAWN); p_glDrawElements(m, c, t, o); }
static void p2_glDrawElementsBaseVertex(GLenum m, GLsizei c, GLenum t, const void *o, GLint b) { pass_note(PF_DRAWN); p_glDrawElementsBaseVertex(m, c, t, o, b); }
static void p2_glDrawElementsInstancedBaseVertex(GLenum m, GLsizei c, GLenum t, const void *o, GLsizei i, GLint b) { pass_note(PF_DRAWN); p_glDrawElementsInstancedBaseVertex(m, c, t, o, i, b); }
static void p2_glDrawArrays(GLenum m, GLint f, GLsizei c) { pass_note(PF_DRAWN); p_glDrawArrays(m, f, c); }
static void p2_glDrawArraysInstanced(GLenum m, GLint f, GLsizei c, GLsizei i) { pass_note(PF_DRAWN); p_glDrawArraysInstanced(m, f, c, i); }

/** FN_GPU_PASSES: the wrappers that see what each pass does (clears, depth / stencil tests, draws), or NULL. */
static void *pass_proc(const char *name, void *next) {
  if (!next) return NULL;
  if (!strcmp(name, "glEnable")) { r_glEnable = next; return (void *)g_glEnable; }
#define P(n) if (!strcmp(name, #n)) { p_##n = next; return (void *)p2_##n; }
  P(glDrawElements) P(glDrawElementsBaseVertex) P(glDrawElementsInstancedBaseVertex) P(glDrawArrays) P(glDrawArraysInstanced)
#undef P
  return NULL;
}

/** A draw framebuffer is bound (the end of the last pass, the start of the next). */
void fngl_pass_mark(unsigned target, unsigned fbo) {
  if (target == GL_READ_FRAMEBUFFER || !gp_enabled()) return;
  int f = gp_cur, n = gp_n[f];
  if (n >= GP_MAX) return;
  gp_counter(gp_q[f][n], 0x8E28);  // GL_TIMESTAMP_EXT
  gp_fbo[f][n] = fbo;
  gp_flags[f][n] = (r_glIsEnabled(GL_DEPTH_TEST) ? PF_DEPTH_TEST : 0) | (r_glIsEnabled(GL_STENCIL_TEST) ? PF_STENCIL_TEST : 0);
  gp_cpu[f][n] = fnsdl_now();
  gp_n[f] = n + 1;
}

/** What the current pass did with its framebuffer's contents (PF_ bits). */
static void pass_note(unsigned bits) {
  if (gp_on != 1 || !gp_n[gp_cur]) return;
  gp_flags[gp_cur][gp_n[gp_cur] - 1] |= bits;
}

static void (*r_glClear)(GLbitfield);
static void g_glClear(GLbitfield m) {
  int sc = r_glIsEnabled(GL_SCISSOR_TEST);
  pass_note((m & GL_COLOR_BUFFER_BIT ? PF_COLOR : 0) | (m & GL_DEPTH_BUFFER_BIT ? PF_DEPTH : 0) |
            (m & GL_STENCIL_BUFFER_BIT ? PF_STENCIL : 0) | (sc ? PF_SCISSORED : 0));
  if (sc) {  // a scissored clear: is the box smaller than the viewport (a part cleared only)?
    static int told;
    GLint box[4], vp[4], fbo = 0;
    r_glGetIntegerv(GL_SCISSOR_BOX, box);
    r_glGetIntegerv(GL_VIEWPORT, vp);
    r_glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &fbo);
    int part = box[0] > vp[0] || box[1] > vp[1] || box[0] + box[2] < vp[0] + vp[2] || box[1] + box[3] < vp[1] + vp[3];
    if (part && told++ < 20)
      FNLOG(FNLOG_FRAME, "GPU passes: a clear (0x%x) of fbo %d limited by the scissor: box %d,%d %dx%d, viewport %d,%d %dx%d",
            m, fbo, box[0], box[1], box[2], box[3], vp[0], vp[1], vp[2], vp[3]);
  }
  r_glClear(m);
}

/** After the real bind: the framebuffer's attachments once (in the 600th frame and later, when they exist). */
void fngl_pass_bound(unsigned target, unsigned fbo) {
  if (target != GL_READ_FRAMEBUFFER && gp_on == 1 && gp_frames > 600) describe_fbo(fbo);
}

/** The frame ends (before the swap): its last timestamp; results of a frame 6 back added up. */
void fngl_pass_frame_end(void) {
  if (!gp_enabled()) return;
  int f = gp_cur;
  double now = fnsdl_now();
  gp_counter(gp_q[f][gp_n[f]], 0x8E28);
  gp_cpu[f][gp_n[f]] = now;
  if (gp_frames % 60 == 0) {  // the GPU's clock against ours
    GLint64 g = 0;
    glGetInteger64v(0x8E28, &g);
    gp_off = fnsdl_now() - (double)g / 1e9;
  }
  gp_cur = (gp_cur + 1) % GP_FRAMES;
  gp_start[gp_cur] = now;  // the next frame starts at this one's end
  int old = (gp_cur + 1) % GP_FRAMES;  // written 6 frames ago
  int n = gp_n[old];
  if (gp_frames >= GP_FRAMES && n > 0) {
    GLint ok = 0;
    gp_get_iv(gp_q[old][n], 0x8867 /* GL_QUERY_RESULT_AVAILABLE */, &ok);
    if (ok) {
      GLuint64 t[GP_MAX + 1];
      for (int i = 0; i <= n; i++) gp_get_u64(gp_q[old][i], 0x8866 /* GL_QUERY_RESULT */, &t[i]);
      double f0 = gp_start[old];
      for (int i = 0; i < n; i++) {
        gp_sum[i] += (double)(t[i + 1] - t[i]) / 1e6;
        gp_name[i] = gp_fbo[old][i];
        gp_cnt[i]++;
        for (int b = 0; b < PF_N; b++) gp_fl_cnt[i][b] += !!(gp_flags[old][i] & (1u << b));
        // the timeline: ms from the frame's start (the previous frame's end on the CPU)
        tl_cpu[i] += (gp_cpu[old][i] - f0) * 1e3;
        tl_gs[i] += ((double)t[i] / 1e9 + gp_off - f0) * 1e3;
        tl_ge[i] += ((double)t[i + 1] / 1e9 + gp_off - f0) * 1e3;
      }
      tl_end_gpu += ((double)t[n] / 1e9 + gp_off - f0) * 1e3;
      tl_frame += (gp_cpu[old][n] - f0) * 1e3;
      if (app.tick_times) {  // the game's ticks started in this frame
        uint64_t tk[64];
        int k = app.tick_times(tk, 64), in = 0;
        double first = 1e9;
        for (int j = 0; j < k; j++) {
          double ts = (double)tk[j] / 1e9;
          if (ts >= f0 && ts < gp_cpu[old][n]) {
            in++;
            if ((ts - f0) * 1e3 < first) first = (ts - f0) * 1e3;
          }
        }
        tl_ticks += in;
        if (in) {
          tl_tick_first += first;
          tl_tick_frames++;
        }
      }
      gp_frame_sum += (double)(t[n] - t[0]) / 1e6;
      gp_samples++;
    }
  }
  gp_n[old] = 0;
  gp_frames++;
#define PCT(b) (gp_fl_cnt[i][b] * 100 / gp_cnt[i])
  if (gp_samples >= 300) {
    FNLOG(FNLOG_FRAME, "GPU passes, %d frames: first bind to frame end %.2f ms GPU", gp_samples, gp_frame_sum / gp_samples);
    for (int i = 0; i < GP_MAX && gp_cnt[i]; i++)
      FNLOG(FNLOG_FRAME, "  pass %2d fbo %u: %.3f ms (%d frames); %% of frames: drawn %d; clear of colour %d, depth %d, "
            "stencil %d, scissored %d; invalidated %d; depth test %d, stencil test %d", i, gp_name[i],
            gp_sum[i] / gp_cnt[i], gp_cnt[i], PCT(7), PCT(0), PCT(1), PCT(2), PCT(3), PCT(4), PCT(5), PCT(6));
    // where each side is in a frame (mean ms from its start): the CPU's binds, the GPU's passes, the game's ticks
    FNLOG(FNLOG_FRAME, "timeline, ms from the frame's start: frame ends (CPU swap) %.1f, GPU done %.1f; ticks %.2f a frame, "
          "the first at %.1f", tl_frame / gp_samples, tl_end_gpu / gp_samples, tl_ticks / gp_samples,
          tl_tick_frames ? tl_tick_first / tl_tick_frames : -1.0);
    for (int i = 0; i < GP_MAX && gp_cnt[i]; i++)
      if (i < 2 || gp_sum[i] / gp_cnt[i] > 0.3)
        FNLOG(FNLOG_FRAME, "  pass %2d fbo %u: CPU bound it at %.1f; GPU %.1f to %.1f", i, gp_name[i], tl_cpu[i] / gp_cnt[i],
              tl_gs[i] / gp_cnt[i], tl_ge[i] / gp_cnt[i]);
    memset(tl_cpu, 0, sizeof tl_cpu);
    memset(tl_gs, 0, sizeof tl_gs);
    memset(tl_ge, 0, sizeof tl_ge);
    tl_frame = tl_end_gpu = tl_ticks = tl_tick_first = tl_tick_frames = 0;
    memset(gp_sum, 0, sizeof gp_sum);
    memset(gp_cnt, 0, sizeof gp_cnt);
    memset(gp_fl_cnt, 0, sizeof gp_fl_cnt);
    gp_frame_sum = 0;
    gp_samples = 0;
  }
#undef PCT
}

// ---- texture and sampler bindings: a binding the same as the one in place is not passed on. The game binds each
// unit's texture and sampler again before every draw: on a megabase 7.8k glBindSampler, 15.6k glActiveTexture and
// 7.8k glBindTexture a frame, ~2.4 ms of the render thread in the Mali driver (glprof, 2026-12-09). Per thread (a GL
// context's bindings are its own); forgotten on a delete (GL reuses names) and after our own binds
// (fngl_bind_cache_reset: blits, readbacks, the upscaler).
#define BC_UNITS 32
static __thread GLenum bc_active;
static __thread unsigned char bc_active_known, bc_tex_known[BC_UNITS][3], bc_smp_known[BC_UNITS];
static __thread GLuint bc_tex[BC_UNITS][3], bc_smp[BC_UNITS];
static void (*d_glActiveTexture)(GLenum), (*d_glBindTexture)(GLenum, GLuint), (*d_glBindSampler)(GLuint, GLuint);
static void (*n_glDeleteTextures)(GLsizei, const GLuint *), (*n_glDeleteSamplers)(GLsizei, const GLuint *);
static _Atomic long bc_seen[3], bc_skipped[3];  // active, texture, sampler: calls / skipped (logged with glprof)

static void bc_count(int k, int skip) {
  long n = ++bc_seen[k];
  if (skip) bc_skipped[k]++;
  if (k == 0 && n % 2000000 == 0)
    FNLOG(FNLOG_GLPROF, "binding filter: active %ld/%ld, texture %ld/%ld, sampler %ld/%ld skipped", (long)bc_skipped[0],
          (long)bc_seen[0], (long)bc_skipped[1], (long)bc_seen[1], (long)bc_skipped[2], (long)bc_seen[2]);
}

void fngl_bind_cache_reset(void) {
  bc_active_known = 0;
  memset(bc_tex_known, 0, sizeof bc_tex_known);
  memset(bc_smp_known, 0, sizeof bc_smp_known);
}

static int bc_slot(GLenum target) {
  return target == GL_TEXTURE_2D ? 0 : target == GL_TEXTURE_2D_ARRAY ? 1 : target == GL_TEXTURE_3D ? 2 : -1;
}

static void c_glActiveTexture(GLenum unit) {
  bc_count(0, bc_active_known && unit == bc_active);
  if (bc_active_known && unit == bc_active) return;
  bc_active = unit;
  bc_active_known = 1;
  d_glActiveTexture(unit);
}

static void c_glBindTexture(GLenum target, GLuint name) {
  unsigned u = bc_active - GL_TEXTURE0;
  int k = bc_slot(target);
  if (bc_active_known && k >= 0 && u < BC_UNITS) {
    bc_count(1, bc_tex_known[u][k] && bc_tex[u][k] == name);
    if (bc_tex_known[u][k] && bc_tex[u][k] == name) return;
    bc_tex[u][k] = name;
    bc_tex_known[u][k] = 1;
  }
  d_glBindTexture(target, name);
}

static void c_glBindSampler(GLuint unit, GLuint name) {
  if (unit < BC_UNITS) {
    bc_count(2, bc_smp_known[unit] && bc_smp[unit] == name);
    if (bc_smp_known[unit] && bc_smp[unit] == name) return;
    bc_smp[unit] = name;
    bc_smp_known[unit] = 1;
  }
  d_glBindSampler(unit, name);
}

static void c_glDeleteTextures(GLsizei n, const GLuint *names) {
  for (GLsizei i = 0; i < n; i++)
    for (int u = 0; u < BC_UNITS; u++)
      for (int k = 0; k < 3; k++)
        if (bc_tex[u][k] == names[i]) bc_tex_known[u][k] = 0;
  n_glDeleteTextures(n, names);
}

static void c_glDeleteSamplers(GLsizei n, const GLuint *names) {
  for (GLsizei i = 0; i < n; i++)
    for (int u = 0; u < BC_UNITS; u++)
      if (bc_smp[u] == names[i]) bc_smp_known[u] = 0;
  n_glDeleteSamplers(n, names);
}

/** The binding filter's functions (FN_GL_BIND_CACHE=1, an experiment), or NULL: all passed on. */
static void *bind_cache_proc(const char *name) {
  static int on = -1;
  if (on < 0) {
    const char *e = getenv("FN_GL_BIND_CACHE");
    on = e && !strcmp(e, "1");  // off by default: on Mali it skipped only a third of the binds, no gain (2026-12-09)
  }
  if (!on) return NULL;
  if (!strcmp(name, "glActiveTexture")) { d_glActiveTexture = driver(name); return (void *)c_glActiveTexture; }
  if (!strcmp(name, "glBindTexture")) { d_glBindTexture = driver(name); return (void *)c_glBindTexture; }
  if (!strcmp(name, "glBindSampler")) { d_glBindSampler = driver(name); return (void *)c_glBindSampler; }
  if (!strcmp(name, "glDeleteTextures")) {  // the texture adapter (fngl_tex.c) next when it has one
    void *next = fngl_tex_adapter(name);
    n_glDeleteTextures = next ? next : driver(name);
    return (void *)c_glDeleteTextures;
  }
  if (!strcmp(name, "glDeleteSamplers")) { n_glDeleteSamplers = driver(name); return (void *)c_glDeleteSamplers; }
  return NULL;
}

static void *get_proc_plain(const char *name);

// The GPU memory count (FN_GL_MEM=1, fngl_mem.c) wraps what the game would get.
static void *get_proc(const char *name) {
  void *p = get_proc_plain(name);
  const char *e = getenv("FN_GPU_PASSES");
  void *w = e && !strcmp(e, "1") ? pass_proc(name, p) : NULL;
  p = tex_astc_wrap(name, w ? w : p, driver);  // FN_ASTC: the atlases as ASTC 8x8 (tex/astc.c)
  return fngl_mem_wrap(name, p, driver);
}

static void *get_proc_plain(const char *name) {
  resolve_real();
  const char *passes = getenv("FN_GPU_PASSES");
  if (!strcmp(name, "glClear") && passes && !strcmp(passes, "1")) {
    r_glClear = driver(name);
    r_glIsEnabled = driver("glIsEnabled");
    return (void *)g_glClear;  // FN_GPU_PASSES: which passes clear (pass_note)
  }
  if ((trace || sync_maps) && !strcmp(name, "glMapBufferRange")) {
    r_glMapBufferRange = driver(name);
    return (void *)t_glMapBufferRange;
  }
  if (trace) {
#define TR(n) if (!strcmp(name, #n)) { r_##n = driver(name); return (void *)t_##n; }
    TR(glDrawElementsBaseVertex) TR(glDrawElements) TR(glDrawElementsInstancedBaseVertex) TR(glDrawArrays) TR(glDrawArraysInstanced)
#undef TR
    if (!strcmp(name, "glBufferData")) { r_glBufferData = driver(name); return (void *)t_glBufferData; }
    if (!strcmp(name, "glBindBuffer")) { r_glBindBuffer = driver(name); return (void *)t_glBindBuffer; }
    if (!strcmp(name, "glBindBufferRange")) { r_glBindBufferRange = driver(name); return (void *)t_glBindBufferRange; }
    if (!strcmp(name, "glFenceSync")) { r_glFenceSync = driver(name); return (void *)t_glFenceSync; }
    if (!strcmp(name, "glClientWaitSync")) { r_glClientWaitSync = driver(name); return (void *)t_glClientWaitSync; }
    if (!strcmp(name, "glWaitSync")) { r_glWaitSync = driver(name); return (void *)t_glWaitSync; }
    if (!strcmp(name, "glReadPixels")) { r_glReadPixels = driver(name); return (void *)t_glReadPixels; }
    if (!strcmp(name, "glCopyImageSubData")) { r_glCopyImageSubData = driver(name); return (void *)t_glCopyImageSubData; }
    if (!strcmp(name, "glCompressedTexSubImage2D")) { r_glCompressedTexSubImage2D = driver(name); return (void *)t_glCompressedTexSubImage2D; }
    if (!strcmp(name, "glCompressedTexSubImage3D")) { r_glCompressedTexSubImage3D = driver(name); return (void *)t_glCompressedTexSubImage3D; }
  }
  for (size_t i = 0; i < sizeof adapters / sizeof adapters[0]; i++)
    if (!strcmp(adapters[i].name, name)) return adapters[i].fn;
  void *bc = bind_cache_proc(name);
  if (bc) return bc;
  for (size_t i = 0; i < sizeof scale_adapters / sizeof scale_adapters[0]; i++)  // always: live render scale
      if (!strcmp(scale_adapters[i].name, name)) return scale_adapters[i].fn;
  void *p = fngl_tex_adapter(name);
  if (p) return p;
  if (!strcmp(name, "glCopyImageSubData") && (p = fngl_tex_copy_adapter(driver(name)))) return p;
  // The name as it is, then the extension variants. eglGetProcAddress costs ~0.5-0.9 ms per miss on Adreno: ~100
  // desktop-only names with 4 lookups each took 0.43 s of every start. KHR never matched (KHR_debug is core in GLES
  // 3.2): only EXT and OES are asked (glMapBufferOES, glQueryCounterEXT, glMultiDrawArraysEXT...). The plain name
  // still goes to EGL too: Adreno answers some desktop names there (glPointSize, glLogicOp).
  p = driver(name);
  if (p) return p;
  static const char *const suffixes[] = {"EXT", "OES"};
  for (size_t i = 0; i < 2; i++) {
    char alt[128];
    snprintf(alt, sizeof alt, "%s%s", name, suffixes[i]);
    if ((p = driver(alt))) {
      fnlog("%s from %s", name, alt);
      return p;
    }
  }
  fnlog("no GLES function for %s", name);
  return make_stub(name);
}

void *fngl_get_proc(const char *name) {
  void *p;
  if (fnvk_active() && !strncmp(name, "gl", 2)) {  // Vulkan renderer: no GL call goes to the GLES driver
    p = nvk_get_proc(name);  // nvk: only the few calls kept game code makes
    if (!p) {
      FNLOG(FNLOG_VK, "no Vulkan implementation of %s", name);
      p = make_stub(name);
    }
  } else if (fnvk_active())
    p = driver(name);  // EGL names for SDL; no GLES context to ask
  else
    p = get_proc(name);
  return fngl_prof_enabled() ? fngl_prof_wrap(name, p) : p;
}
