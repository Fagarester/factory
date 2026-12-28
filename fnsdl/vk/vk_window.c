// The Vulkan window of the native renderer (fnsdl/nvk): the window framebuffer, the Android swapchain and the
// present, screenshots, and the GL queries the kept game code still makes (strings, limits, timers: values only).
// Until 0.141 this sat in vk_gl.c with the GL-on-Vulkan bridge (every GL call of the game translated); the bridge
// is gone, nvk replaces the game's renderer itself.
#include "../../common/fncat.h"
#include "fnvk.h"
#include "vk_internal.h"
#include "vk_debug.h"
#include "vk_shader.h"
#include "../app.h"
#include "../fn_upscale.h"
#include "../upscale/sgsr1.h"

#include <GLES3/gl32.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define GL_QUERY_RESULT_AVAILABLE_ 0x8867
#define GL_CONTEXT_PROFILE_MASK_ 0x9126
#define GL_MAX_TEXTURE_BUFFER_SIZE_ 0x8C2B

// ---------------------------------------------------------------- name tables
typedef struct {
  void **p;
  uint32_t n, cap;
} table;

static uint32_t tnew(table *t, void *o) {
  if (!t->n) t->n = 1;  // name 0 is "none"
  if (t->n >= t->cap) {
    t->cap = t->cap ? t->cap * 2 : 256;
    t->p = realloc(t->p, t->cap * sizeof *t->p);
  }
  t->p[t->n] = o;
  return t->n++;
}
static void *tget(table *t, uint32_t name) { return name && name < t->n ? t->p[name] : NULL; }
static void tdel(table *t, uint32_t name) {
  if (name && name < t->n) t->p[name] = NULL;
}


// ---------------------------------------------------------------- default framebuffer (the "window")
static struct {
  vk_image *color, *depth;
  vk_image *depth_turned;  // for the swapchain image turned 90/270 degrees: width and height swapped
  vk_image *fake;          // NVK_FAKE_WINDOW (offscreen tests): stands in for a swapchain image
  int fake_rot;
  uint32_t w, h;           // as the game sees it (render scale applied)
  uint32_t rw, rh;         // the real window
  vk_image *face[7];       // with it: put together from these on the way (up_face_fs)
  int face_off[4], face_mode;
  float face_how[6];
  vk_image *from;          // the whole of this frame is this picture: made smaller straight into the window (fnvk_window_from)
} win = {.fake_rot = -1};
static void (*window_size_fn)(int *, int *);
void nvk_image_gone(vk_image *img);  // nvk_draw.c: its framebuffers with the image go

// How many times the game's picture is larger than the screen ("Графика" above 100%: 1.78 at most). The images of the window are made
// as large as the screen then, and the picture is made smaller here, once an image. Left to Android it was scaled by
// SurfaceFlinger on the same GPU at each of the screen's 120 refreshes, about half of all the GPU did (2026-12-26).
static float surface_over(void) {
  static float env = -1;  // NVK_OVER: without the app, with NVK_FAKE_WINDOW
  if (env < 0) env = getenv("NVK_OVER") ? (float)atof(getenv("NVK_OVER")) : 0;
  float v = env > 0 ? env : app.surface_over ? app.surface_over() : 1;
  return v > 1.01f && v <= 4 ? v : 1;
}
static uint32_t on_screen(uint32_t v) { return (uint32_t)((float)v / surface_over() + 0.5f); }

static void window_ensure(void) {
  int w = 0, h = 0;
  if (window_size_fn) window_size_fn(&w, &h);
  if (w <= 0 || h <= 0) w = 1280, h = 720;
  int rw = w, rh = h;
  fn_upscale_size(&w, &h);  // the game renders smaller; the upscale pass scales at present
  if (win.color && win.w == (uint32_t)w && win.h == (uint32_t)h && win.rw == (uint32_t)rw && win.rh == (uint32_t)rh)
    return;
  win.rw = rw;
  win.rh = rh;
  vk_image *old[4] = {win.color, win.depth, win.depth_turned, win.fake};
  for (int i = 0; i < 4; i++)
    if (old[i]) {
      nvk_image_gone(old[i]);  // nvk's cached framebuffers with it
      vk_image_destroy(old[i]);
    }
  win.depth_turned = win.fake = NULL;
  win.color = vk_image_create(VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1);
  win.depth = vk_image_create(vk.depth_stencil_format, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1);
  win.w = w;
  win.h = h;
  fnvk_log("window framebuffer %dx%d (window %dx%d)", w, h, rw, rh);
}

// The game ends its frame with a copy of its finished picture into the window, point by point. When that is to be made smaller it can
// be left out: once this said yes, the picture is taken as it is. Anything else drawn into the window: never again.
static int from_never;
int fnvk_window_from(vk_image *img) {
  if (from_never || !img || surface_over() <= 1 || img->w != win.w || img->h != win.h || img->pending) return 0;
  win.from = img;
  return 1;
}
// Can the window be put together from a frame between, the game's world and its finished picture at once? Not when the game's picture
// is smaller than the screen: the upscaler wants the whole
static int face_failed(void);
static int face_room(void);
int fnvk_window_faces(void) {
  static int on = -1;
  if (on < 0) on = !getenv("NVK_FG_DIRECT") || atoi(getenv("NVK_FG_DIRECT"));  // 0: at full size first
  return on && !face_failed() && !(from_never && surface_over() > 1) && vk.push_descriptors && win.w == win.rw && win.h == win.rh && face_room();
}
int fnvk_window_face(const fnvk_face *f) {
  vk_image *whole = f->img[3];
  if (!fnvk_window_faces() || whole->w != win.w || whole->h != win.h || whole->pending) return 0;
  memcpy(win.face, f->img, sizeof win.face);
  memcpy(win.face_off, f->off, sizeof win.face_off);
  memcpy(win.face_how, f->how, sizeof win.face_how);
  win.face_mode = f->net;
  win.from = whole;
  return 1;
}
void fnvk_window_drawn(void) {
  win.face[0] = NULL;
  if (win.from) from_never = 1, win.from = NULL;
}

static vk_image *depth_for(int rot) {
  if (!(rot & 1)) return win.depth;
  if (!win.depth_turned)
    win.depth_turned = vk_image_create(vk.depth_stencil_format, VK_IMAGE_VIEW_TYPE_2D, win.h, win.w, 1, 1, 1);
  return win.depth_turned;
}

// NVK_FAKE_WINDOW=<0..3> (offscreen tests in proot, no swapchain): the window is drawn as into a swapchain image
// turned that many quarter turns clockwise; screenshots turn it back. Checks the flip/turn paths without a display.
static vk_image *fake_target(void) {
  if (win.fake_rot == -1) {
    const char *e = getenv("NVK_FAKE_WINDOW");
    win.fake_rot = e && *e ? atoi(e) & 3 : -2;
  }
  if (win.fake_rot < 0) return NULL;
  if (!win.fake) {
    int t = win.fake_rot & 1;
    win.fake = vk_image_create(VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_VIEW_TYPE_2D, on_screen(t ? win.rh : win.rw), on_screen(t ? win.rw : win.rh),
                               1, 1, 1);
    fnvk_log("fake window image %ux%u, turned %d", win.fake->w, win.fake->h, win.fake_rot);
  }
  return win.fake;
}
// The game draws straight into it when not scaled (else into win.color, then the upscale pass into it)
static vk_image *fake_direct(void) {
  vk_image *f = fake_target();
  return f && surface_over() <= 1 && win.w == win.rw && win.h == win.rh ? f : NULL;
}
static vk_image *sc_target(void);

static void read_rgba(vk_image *img, uint32_t level, uint32_t layer, int x, int y, int w, int h, void *out) {
  uint32_t bw, bpp = vk_format_block(img->format, &bw);
  size_t size = (size_t)w * h * bpp;
  uint8_t *tmp = malloc(size);
  if (!tmp) return;
  vk_download(img, level, x, y, layer, w, h, tmp, size);
  uint8_t *o = out;
  size_t opitch = ((size_t)w * 4 + 4 - 1) / 4 * 4;
  for (int r = 0; r < h; r++)
    for (int c = 0; c < w; c++) {
      const uint8_t *p = tmp + ((size_t)r * w + c) * bpp;
      uint8_t *q = o + r * opitch + (size_t)c * 4;
      if (img->format == VK_FORMAT_B8G8R8A8_UNORM) q[0] = p[2], q[1] = p[1], q[2] = p[0], q[3] = p[3];
      else if (bpp == 4) memcpy(q, p, 4);
      else if (bpp == 1) q[0] = p[0], q[1] = q[2] = 0, q[3] = 255;
      else if (img->format == VK_FORMAT_R8G8_UNORM) q[0] = p[0], q[1] = p[1], q[2] = 0, q[3] = 255;
      else memcpy(q, p, bpp < 4 ? bpp : 4);
    }
  free(tmp);
}

// ---------------------------------------------------------------- queries (CPU time stands in for GPU time)
static table queries;

static uint64_t now_ns(void) {
  struct timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return (uint64_t)ts.tv_sec * 1000000000ull + ts.tv_nsec;
}

static void GL_APIENTRY v_glGenQueries(GLsizei n, GLuint *out) {
  for (GLsizei i = 0; i < n; i++) out[i] = tnew(&queries, calloc(1, sizeof(uint64_t)));
}
static void GL_APIENTRY v_glDeleteQueries(GLsizei n, const GLuint *names) {
  for (GLsizei i = 0; i < n; i++) {
    free(tget(&queries, names[i]));
    tdel(&queries, names[i]);
  }
}
static void GL_APIENTRY v_glQueryCounter(GLuint id, GLenum target) {
  (void)target;
  uint64_t *q = tget(&queries, id);
  if (q) *q = now_ns();
}
static void GL_APIENTRY v_glBeginQuery(GLenum target, GLuint id) { v_glQueryCounter(id, target); }
static void GL_APIENTRY v_glEndQuery(GLenum target) { (void)target; }
static void GL_APIENTRY v_glGetQueryObjecti64v(GLuint id, GLenum pname, GLint64 *v) {
  uint64_t *q = tget(&queries, id);
  *v = pname == GL_QUERY_RESULT_AVAILABLE_ ? 1 : q ? (GLint64)*q : 0;
}

// ---------------------------------------------------------------- misc
static GLenum GL_APIENTRY v_glGetError(void) { return GL_NO_ERROR; }
static void GL_APIENTRY v_glFlush(void) {}
static void GL_APIENTRY v_glFinish(void) { vk_finish(); }
static void GL_APIENTRY v_glDebugMessageCallback(GLDEBUGPROC cb, const void *user) {
  (void)cb;
  (void)user;
}
static void GL_APIENTRY v_glDebugMessageControl(GLenum s, GLenum t, GLenum sev, GLsizei n, const GLuint *ids,
                                                GLboolean on) {
  (void)s, (void)t, (void)sev, (void)n, (void)ids, (void)on;
}

static const char *const extensions[] = {
    "GL_ARB_texture_storage", "GL_ARB_copy_image", "GL_KHR_debug", "GL_EXT_texture_compression_s3tc",
    "GL_ARB_texture_compression_rgtc", "GL_EXT_texture_filter_anisotropic", "GL_ARB_texture_filter_anisotropic"};
#define NEXT ((int)(sizeof extensions / sizeof *extensions))
static char renderer[300];

static const GLubyte *GL_APIENTRY v_glGetString(GLenum name) {
  switch (name) {
    case GL_VENDOR: return (const GLubyte *)"FNative";
    case GL_RENDERER:
      if (!renderer[0]) snprintf(renderer, sizeof renderer, "%s (Vulkan, fnvk)", vk.props.deviceName);
      return (const GLubyte *)renderer;
    case GL_VERSION: return (const GLubyte *)"4.1.0 Core Profile (FNative Vulkan)";
    case GL_SHADING_LANGUAGE_VERSION: return (const GLubyte *)"4.10";
    case GL_EXTENSIONS: return (const GLubyte *)"";
  }
  return (const GLubyte *)"";
}

static const GLubyte *GL_APIENTRY v_glGetStringi(GLenum name, GLuint i) {
  return name == GL_EXTENSIONS && (int)i < NEXT ? (const GLubyte *)extensions[i] : NULL;
}

static void GL_APIENTRY v_glGetIntegerv(GLenum pname, GLint *v) {
  const VkPhysicalDeviceLimits *l = &vk.props.limits;
  switch (pname) {
    case GL_NUM_EXTENSIONS: *v = NEXT; return;
    case GL_MAJOR_VERSION: *v = 4; return;
    case GL_MINOR_VERSION: *v = 1; return;
    case GL_CONTEXT_PROFILE_MASK_: *v = 1; return;
    case 0x821E /* CONTEXT_FLAGS */: *v = 0; return;
    case GL_MAX_TEXTURE_SIZE: *v = (GLint)l->maxImageDimension2D; return;
    case GL_MAX_ARRAY_TEXTURE_LAYERS: *v = (GLint)l->maxImageArrayLayers; return;
    case GL_MAX_3D_TEXTURE_SIZE: *v = (GLint)l->maxImageDimension3D; return;
    case GL_MAX_TEXTURE_BUFFER_SIZE_: *v = (GLint)l->maxTexelBufferElements; return;
    case GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS: case GL_MAX_TEXTURE_IMAGE_UNITS: *v = 32; return;
    case GL_MAX_UNIFORM_BLOCK_SIZE: *v = (GLint)l->maxUniformBufferRange; return;
    case GL_MAX_UNIFORM_BUFFER_BINDINGS: *v = 64; return;
    case GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT: *v = (GLint)l->minUniformBufferOffsetAlignment; return;
    case GL_MAX_VERTEX_ATTRIBS: *v = 16; return;
    case GL_MAX_DRAW_BUFFERS: case GL_MAX_COLOR_ATTACHMENTS: *v = 2; return;
    case GL_MAX_SAMPLES: *v = 1; return;
    case 0x84FF: *v = (GLint)l->maxSamplerAnisotropy; return;
  }
  FNLOG(FNLOG_VK, "glGetIntegerv 0x%x not handled: 0", pname);
  *v = 0;
}

static void GL_APIENTRY v_glGetFloatv(GLenum pname, GLfloat *v) {
  if (pname == 0x84FF) {
    *v = vk.props.limits.maxSamplerAnisotropy;
    return;
  }
  GLint i = 0;
  v_glGetIntegerv(pname, &i);
  *v = (GLfloat)i;
}

#define IMAGES 64  // of the window, at most (the driver may make more than asked for)

// ---------------------------------------------------------------- upscale pass
// The game drew into the offscreen window image (render scale < 1, FN_RENDER_SCALE / "Графика"; or no swapchain
// image could be had for the frame): one full-screen triangle draws it into the swapchain image, scaled with
// Snapdragon GSR v1 (as fn_upscale.c for OpenGL ES) or bilinear, flipped to rows top-down and turned with the
// swapchain (pre-rotation). The texture coordinates are GL's as in fn_upscale.c, so GSR samples the same.
static const char up_vs[] =
    "#version 310 es\n"
    "layout(push_constant) uniform PC { highp vec4 vp; highp int rot; } pc;\n"
    "layout(location=0) out highp vec4 in_TEXCOORD0;\n"
    "void main() {\n"
    "  vec2 p = vec2(float((gl_VertexIndex << 1) & 2), float(gl_VertexIndex & 2));\n"
    "  in_TEXCOORD0 = vec4(p.x, pc.rot > 3 ? 1.0 - p.y : p.y, 0.0, 0.0);\n"  // the game's picture has its rows the other way than its window
    "  vec2 c = vec2(p.x * 2.0 - 1.0, 1.0 - p.y * 2.0);\n"  // GL's bottom row last: rows top-down
    "  if ((pc.rot & 3) == 1) c = vec2(-c.y, c.x);\n"             // turned clockwise with the swapchain
    "  else if ((pc.rot & 3) == 2) c = -c;\n"
    "  else if ((pc.rot & 3) == 3) c = vec2(c.y, -c.x);\n"
    "  gl_Position = vec4(c, 0.0, 1.0);\n"
    "}\n";
static const char up_bilinear_fs[] =
    "#version 310 es\n"
    "precision mediump float;\n"
    "layout(set=0, binding=1) uniform mediump sampler2D ps0;\n"
    "layout(location=0) in highp vec4 in_TEXCOORD0;\n"
    "layout(location=0) out vec4 out_Target0;\n"
    "void main() { out_Target0 = vec4(textureLod(ps0, in_TEXCOORD0.xy, 0.0).rgb, 1.0); }\n";

// The picture is larger than the window: four places of each of its points, each the mean of four texels
static const char up_down_fs[] =
    "#version 310 es\n"
    "precision mediump float;\n"
    "layout(set=0, binding=1) uniform mediump sampler2D ps0;\n"
    "layout(location=0) in highp vec4 in_TEXCOORD0;\n"
    "layout(location=0) out vec4 out_Target0;\n"
    "void main() {\n"
    "  highp vec2 x = in_TEXCOORD0.xy, a = dFdx(x) * 0.25, b = dFdy(x) * 0.25;\n"
    "  vec3 c = textureLod(ps0, x + a + b, 0.0).rgb + textureLod(ps0, x + a - b, 0.0).rgb + textureLod(ps0, x - a + b, 0.0).rgb + textureLod(ps0, x - a - b, 0.0).rgb;\n"
    "  out_Target0 = vec4(c * 0.25, 1.0);\n"
    "}\n";

// A frame between with the game's windows on it (nvk/nvk_warp.h, face_fs), put together and made smaller at once: the whole at full
// size was written and read again for each, at 4K for a screen of a third of its points
// mode 1: by the network, straight from the game's two pictures and its ways (nvk/nvk_npu.h): no frame between is made at full size at
// all; part: 0 half way, -0.5, 0.5 the quarters beside. mode 0: a picture moved by the camera. 2 more: as large as the window, one
// place a point is enough
// Each mode is a program of its own, all its loops of a known length: as one for both it was half as slow again
static const char up_face_fs[] =
    "precision highp float;\n"
    "layout(push_constant) uniform Face { vec4 vp; int rot; int mode; ivec2 off, other; vec2 cam, grid; float scale, part; } pc;\n"
    "layout(set=0, binding=0) uniform mediump sampler2D first;\n"
    "layout(set=0, binding=1) uniform mediump sampler2D second;\n"
    "layout(set=0, binding=2) uniform mediump sampler2D was;\n"
    "layout(set=0, binding=3) uniform mediump sampler2D whole;\n"
    "layout(set=0, binding=4) uniform highp sampler2D ways;\n"
    "layout(set=0, binding=5) uniform mediump sampler2D adds;\n"
    "layout(set=0, binding=6) uniform mediump sampler2D where;\n"  // an eighth of the size: 0 where there is no window
    "layout(location=0) in vec4 in_TEXCOORD0;\n"
    "layout(location=0) out vec4 o;\n"
    "mediump vec3 at(mediump sampler2D s, vec2 x) { return textureLod(s, x, 0.0).rgb; }\n"
    "bool inside(vec2 x) { return all(greaterThanEqual(x, vec2(0.0))) && all(lessThan(x, vec2(1.0))); }\n"
    "mediump float most(mediump vec3 v) { return max(v.r, max(v.g, v.b)); }\n"
    "vec4 wayAt(vec2 m) { return textureLod(ways, m / pc.scale / pc.grid, 0.0); }\n"
    "vec2 only(vec4 w) { return w.w < 0.5 ? vec2(0.0) : w.xy; }\n"
    "vec2 A, B;\n"
    "#ifdef ONE\n"  // as large as the window: point for point
    "mediump vec3 mean(mediump sampler2D s, vec2 x) { return at(s, x); }\n"
    "#else\n"
    "mediump vec3 mean(mediump sampler2D s, vec2 x) { return (at(s, x + A + B) + at(s, x + A - B) + at(s, x - A + B) + at(s, x - A - B)) * 0.25; }\n"
    "#endif\n"
    "#ifdef NET\n"
    "mediump vec3 world(vec2 x) {\n"
    "  vec2 size = pc.vp.zw, land = x * size + vec2(pc.off) - pc.cam;\n"  // this point of the land in the frame half way
    "  vec2 m = land, w = -pc.cam, a = vec2(0.0);\n"
    "  bool bare = false;\n"
    "  if (pc.part != 0.0) {\n"
    // what is seen here in the quarter was or will be on by a part of its way: first of all whom the camera follows
    "    if (dot(w, w) > 1.0 && distance(only(wayAt(land - w * pc.part)), w) < 1.0) m = land - w * pc.part;\n"
    "    else {\n"
    "      a = only(wayAt(land)), w = only(wayAt(land - a * pc.part));\n"
    "      if (dot(w, w) > 0.25) m = land - w * pc.part;\n"
    "      else bare = dot(a, a) > 0.25;\n"
    "    }\n"
    "  }\n"
    "  vec4 v = wayAt(m);\n"
    "  vec2 now = vec2(pc.off) / size, last = vec2(pc.other) / size;\n"
    // it has left this point, or is not here yet: the picture that shows what stands behind
    "  if (bare) return pc.part < 0.0 ? mean(second, x + last) : mean(first, x + now);\n"
    "  if (v.w <= 0.001) return mean(first, x + now);\n"
    "  mediump vec3 c = vec3(0.0);\n"
    "  if (v.z > 0.002) c += mean(first, x + now + v.xy * (1.0 - pc.part) / size) * v.z;\n"
    "  if (v.z < 0.998) c += mean(second, x + last - v.xy * (1.0 + pc.part) / size) * (1.0 - v.z);\n"
    "  c += (textureLod(adds, m / pc.scale / pc.grid, 0.0).rgb * 255.0 - 128.0) / 510.0;\n"
    "  return v.w > 0.999 ? c : mix(mean(first, x + now), c, v.w);\n"
    "}\n"
    "#else\n"
    "mediump vec3 world(vec2 x) {\n"
    "  vec2 a = vec2(pc.off) * pc.vp.xy, b = vec2(pc.other) * pc.vp.xy;\n"
    "#ifdef STAY\n"  // ways: who stands on the screen (nvk/nvk_warp.h, face_stay_fs)
    "  if (textureLod(ways, x, 0.0).r > 0.5) return mean(first, x);\n"
    "  if (inside(x + a) && inside(x + b) && textureLod(ways, x + a, 0.0).r > 0.5 && textureLod(ways, x + b, 0.0).r <= 0.5) return mean(second, x + b);\n"
    "#else\n"
    "  if (pc.part != 0.0) {\n"  // out of the network's frame, with half of each thing's way
    "    vec2 m = x * pc.vp.zw + vec2(pc.part > 0.0 ? pc.off : pc.other), s = -pc.cam, g = vec2(0.0);\n"
    "    if (dot(s, s) > 1.0 && distance(only(wayAt(m + s * pc.part)), s) < 1.0) g = s;\n"
    "    else {\n"
    "      vec2 u = only(wayAt(m)), v = only(wayAt(m + u * pc.part));\n"
    "      if (dot(v, v) > 0.25) g = v;\n"
    "      else if (pc.part > 0.0 && dot(u, u) > 0.25 && inside(x + b)) return mean(second, x + b);\n"
    "    }\n"
    "    a += g * 0.5 * pc.vp.xy;\n"
    "  }\n"
    "#endif\n"
    "  return inside(x + a) || !inside(x + b) ? mean(first, x + a) : mean(second, x + b);\n"
    "}\n"
    "#endif\n"
    "void main() {\n"
    "  vec2 x = in_TEXCOORD0.xy;\n"
    "  A = dFdx(x) * 0.25, B = dFdy(x) * 0.25;\n"
    "  float k = 1.0;\n"
    "  bool look = textureLod(where, x, 0.0).r > 0.0;\n"
    "#ifdef ONE\n"
    "  mediump vec3 whole1 = vec3(0.0), was1 = vec3(0.0);\n"
    "  if (look) whole1 = at(whole, x), was1 = at(was, x), look = most(abs(whole1 - was1)) >= 0.003, A *= 8.0, B *= 8.0;\n"  // the four around tell a shade
    "#endif\n"
    "  if (look) {\n"
    "    mediump vec3 w0 = at(was, x + A + B), w1 = at(was, x + A - B), w2 = at(was, x - A + B), w3 = at(was, x - A - B);\n"
    "    mediump vec3 f0 = at(whole, x + A + B), f1 = at(whole, x + A - B), f2 = at(whole, x - A + B), f3 = at(whole, x - A - B);\n"
    "#ifdef ONE\n"
    "    {\n"
    "#else\n"
    "    if (max(max(most(abs(f0 - w0)), most(abs(f1 - w1))), max(most(abs(f2 - w2)), most(abs(f3 - w3)))) >= 0.003) {\n"
    "#endif\n"
    // not the bare world: a window, or only a shade over it
    "      mediump vec3 f = f0 + f1 + f2 + f3;\n"
    "      k = dot(f, vec3(1.0)) / max(dot(w0 + w1 + w2 + w3, vec3(1.0)), 0.001);\n"
    "      if (k >= 1.0 || max(max(most(abs(f0 - w0 * k)), most(abs(f1 - w1 * k))), max(most(abs(f2 - w2 * k)), most(abs(f3 - w3 * k)))) >= 0.014\n"
    "#ifdef ONE\n"
    "          || most(abs(whole1 - was1 * k)) >= 0.014\n"  // the point itself, too: a thin letter on a shade
    "#endif\n"
    "      ) {\n"
    "#ifdef ONE\n"
    "        o = vec4(whole1, 1.0);\n"
    "#else\n"
    "        o = vec4(f * 0.25, 1.0);\n"
    "#endif\n"
    "        return;\n"
    "      }\n"
    "    }\n"
    "  }\n"
    "  o = vec4(world(x) * k, 1.0);\n"
    "}\n";

static struct {
  VkFormat format;  // of the render pass and pipelines
  VkRenderPass rp;
  VkDescriptorSetLayout dsl;
  VkPipelineLayout layout;
  VkPipeline pipe[9];  // bilinear, GSR, smaller, smaller with the windows put on: moved, by the network, but whom the camera follows; those as large
  VkDescriptorSetLayout face_dsl;
  VkPipelineLayout face_layout;
  VkSampler sampler;
  VkFramebuffer fb[IMAGES];  // per swapchain image
  int failed[9];
  VkRenderPass rp_keep;  // the same, ending in COLOR_ATTACHMENT_OPTIMAL (fake window image of the tests)
  VkFramebuffer fake_fb;
  VkImageView fake_view;
} up;

static void fb_free(void *p) { vkDestroyFramebuffer(vk.dev, (VkFramebuffer)(uintptr_t)p, NULL); }

// GSR source with its uniform as a push constant (the sampler at set 0, binding 1 as written there); glslang does
// not take a precision qualifier on a constructor ("coord + highp vec2(...)"), the GLES drivers did
static char *gsr_source(void) {
  const char *a = "// #define UseUniformBlock", *b = "layout (set=0, binding = 0) uniform UniformBlock",
             *q = "+ highp vec2(";
  size_t n = strlen(sgsr1_frag) + 64;
  char *out = malloc(n), *o = out;
  for (const char *p = sgsr1_frag; *p;) {
    if (!strncmp(p, a, strlen(a))) o += sprintf(o, "#define UseUniformBlock"), p += strlen(a);
    else if (!strncmp(p, b, strlen(b))) o += sprintf(o, "layout(push_constant) uniform UniformBlock"), p += strlen(b);
    else if (!strncmp(p, q, strlen(q))) o += sprintf(o, "+ vec2("), p += strlen(q);
    else *o++ = *p++;
  }
  *o = 0;
  return out;
}

static int face_failed(void) { return up.failed[3] || up.failed[4] || up.failed[5] || up.failed[6] || up.failed[7] || up.failed[8]; }
static VkPipeline up_pipeline(int gsr) {
  if (up.pipe[gsr] || up.failed[gsr]) return up.pipe[gsr];
  char *gs = gsr == 1 ? gsr_source() : NULL;
  if (gsr > 2 && asprintf(&gs, "#version 310 es\n%s%s%s", (const char *[]){"", "#define NET\n", "#define STAY\n"}[(gsr - 3) % 3], gsr > 5 ? "#define ONE\n" : "", up_face_fs) < 0) gs = NULL;
  fnvk_spirv sp;
  int ok = fnvk_compile_raw(up_vs, gs ? gs : gsr == 2 ? up_down_fs : up_bilinear_fs, &sp);
  free(gs);
  if (!ok) {
    fnvk_log("upscale: %s shader failed: %s", gsr == 1 ? "GSR" : gsr == 2 ? "the smaller" : gsr > 2 ? "the windows'" : "bilinear", sp.log);
    up.failed[gsr] = 1;
    fnvk_free_spirv(&sp);
    return VK_NULL_HANDLE;
  }
  VkShaderModule mod[2];
  for (int i = 0; i < 2; i++) {
    VkShaderModuleCreateInfo mi = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, NULL, 0, sp.words[i] * 4, sp.code[i]};
    VKCHECK(vkCreateShaderModule(vk.dev, &mi, NULL, &mod[i]));
  }
  fnvk_free_spirv(&sp);
  VkPipelineShaderStageCreateInfo st[2] = {
      {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_VERTEX_BIT, mod[0], "main", NULL},
      {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_FRAGMENT_BIT, mod[1], "main", NULL}};
  VkPipelineVertexInputStateCreateInfo vi = {VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
  VkPipelineInputAssemblyStateCreateInfo ia = {VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO, NULL, 0,
                                               VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST, VK_FALSE};
  VkPipelineViewportStateCreateInfo vp = {VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, NULL, 0, 1, NULL, 1,
                                          NULL};
  VkPipelineRasterizationStateCreateInfo rs = {VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
  rs.polygonMode = VK_POLYGON_MODE_FILL;
  rs.cullMode = VK_CULL_MODE_NONE;
  rs.lineWidth = 1.0f;
  VkPipelineMultisampleStateCreateInfo ms = {VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
  ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
  VkPipelineColorBlendAttachmentState cba = {0};
  cba.colorWriteMask = 0xf;
  VkPipelineColorBlendStateCreateInfo cb = {VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
  cb.attachmentCount = 1;
  cb.pAttachments = &cba;
  VkDynamicState dyn[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
  VkPipelineDynamicStateCreateInfo dy = {VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO, NULL, 0, 2, dyn};
  VkGraphicsPipelineCreateInfo ci = {VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
  ci.stageCount = 2;
  ci.pStages = st;
  ci.pVertexInputState = &vi;
  ci.pInputAssemblyState = &ia;
  ci.pViewportState = &vp;
  ci.pRasterizationState = &rs;
  ci.pMultisampleState = &ms;
  ci.pColorBlendState = &cb;
  ci.pDynamicState = &dy;
  ci.layout = gsr > 2 ? up.face_layout : up.layout;
  ci.renderPass = up.rp;
  VkResult r = vkCreateGraphicsPipelines(vk.dev, VK_NULL_HANDLE, 1, &ci, NULL, &up.pipe[gsr]);
  vkDestroyShaderModule(vk.dev, mod[0], NULL);
  vkDestroyShaderModule(vk.dev, mod[1], NULL);
  if (r) {
    fnvk_log("upscale: pipeline %d", r);
    up.pipe[gsr] = VK_NULL_HANDLE;
    up.failed[gsr] = 1;
  }
  return up.pipe[gsr];
}

// Render pass, layouts and sampler for swapchain images of `format` (made again when it changes).
static int up_ensure(VkFormat format) {
  if (up.rp && up.format == format) return 1;
  if (up.rp) {
    vk_finish();
    for (int i = 0; i < 9; i++) {
      if (up.pipe[i]) vkDestroyPipeline(vk.dev, up.pipe[i], NULL);
      up.pipe[i] = VK_NULL_HANDLE;
      up.failed[i] = 0;
    }
    vkDestroyRenderPass(vk.dev, up.rp, NULL);
    vkDestroyRenderPass(vk.dev, up.rp_keep, NULL);
  }
  up.format = format;
  VkAttachmentDescription a = {0, format, VK_SAMPLE_COUNT_1_BIT, VK_ATTACHMENT_LOAD_OP_DONT_CARE,
                               VK_ATTACHMENT_STORE_OP_STORE, VK_ATTACHMENT_LOAD_OP_DONT_CARE,
                               VK_ATTACHMENT_STORE_OP_DONT_CARE, VK_IMAGE_LAYOUT_UNDEFINED,
                               VK_IMAGE_LAYOUT_PRESENT_SRC_KHR};
  VkAttachmentReference ref = {0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
  VkSubpassDescription sub = {0, VK_PIPELINE_BIND_POINT_GRAPHICS, 0, NULL, 1, &ref, NULL, NULL, 0, NULL};
  // the acquire semaphore is waited at COLOR_ATTACHMENT_OUTPUT: the layout change waits there too
  VkSubpassDependency dep = {VK_SUBPASS_EXTERNAL, 0, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
                             VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, 0, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 0};
  VkRenderPassCreateInfo rpi = {VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, NULL, 0, 1, &a, 1, &sub, 1, &dep};
  VKCHECK(vkCreateRenderPass(vk.dev, &rpi, NULL, &up.rp));
  a.initialLayout = a.finalLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
  VKCHECK(vkCreateRenderPass(vk.dev, &rpi, NULL, &up.rp_keep));
  if (!up.layout) {
    VkDescriptorSetLayoutBinding b = {1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_FRAGMENT_BIT, NULL};
    VkDescriptorSetLayoutCreateInfo di = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, NULL,
                                          vk.push_descriptors ? VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR : 0,
                                          1, &b};
    VKCHECK(vkCreateDescriptorSetLayout(vk.dev, &di, NULL, &up.dsl));
    VkPushConstantRange pr = {VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, 20};
    VkPipelineLayoutCreateInfo li = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, NULL, 0, 1, &up.dsl, 1, &pr};
    VKCHECK(vkCreatePipelineLayout(vk.dev, &li, NULL, &up.layout));
    if (vk.push_descriptors) {
      VkDescriptorSetLayoutBinding fb[7];
      for (uint32_t i = 0; i < 7; i++) fb[i] = (VkDescriptorSetLayoutBinding){i, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_FRAGMENT_BIT, NULL};
      di.bindingCount = 7, di.pBindings = fb, pr.size = 64, li.pSetLayouts = &up.face_dsl;
      VKCHECK(vkCreateDescriptorSetLayout(vk.dev, &di, NULL, &up.face_dsl));
      VKCHECK(vkCreatePipelineLayout(vk.dev, &li, NULL, &up.face_layout));
    }
    VkSamplerCreateInfo si = {VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    si.magFilter = si.minFilter = VK_FILTER_LINEAR;
    si.mipmapMode = VK_SAMPLER_MIPMAP_MODE_NEAREST;
    si.addressModeU = si.addressModeV = si.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    VKCHECK(vkCreateSampler(vk.dev, &si, NULL, &up.sampler));
  }
  return up.rp != VK_NULL_HANDLE;
}


// Records the pass: win.color scaled (and turned `rot` quarter turns clockwise) into the framebuffer.
static void up_draw(VkRenderPass rp, VkFramebuffer fb, uint32_t w, uint32_t h, int rot) {
  uint32_t to = w > h ? w : h, of = win.w > win.h ? win.w : win.h;
  VkPipeline pipe = up_pipeline(of > to ? 2 : of < to && fn_upscale_gsr() ? 1 : 0);
  int faced = win.from && win.face[0];
  if (faced && !(pipe = up_pipeline(3 + win.face_mode + (of > to ? 0 : 3)))) faced = 0, win.face[0] = NULL;  // the game's own picture once more, then the former way
  if (!pipe) pipe = up_pipeline(0);
  vk_image *src = win.from ? win.from : win.color;
  if (win.from) rot |= 4;
  win.from = NULL;
  if (faced)
    for (int i = 0; i < 7; i++) vk_image_layout(win.face[i], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
  vk_materialize(src);
  vk_image_layout(src, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
  VkCommandBuffer c = vk_cmd();
  VkRenderPassBeginInfo bi = {VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, NULL, rp, fb, {{0, 0}, {w, h}}, 0, NULL};
  vkCmdBeginRenderPass(c, &bi, VK_SUBPASS_CONTENTS_INLINE);
  if (pipe) {
    vkCmdBindPipeline(c, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe);
    VkViewport v = {0, 0, (float)w, (float)h, 0, 1};
    VkRect2D sr = {{0, 0}, {w, h}};
    vkCmdSetViewport(c, 0, 1, &v);
    vkCmdSetScissor(c, 0, 1, &sr);
    if (faced) {
      VkDescriptorImageInfo fi[7];
      VkWriteDescriptorSet fw[7];
      for (uint32_t i = 0; i < 7; i++) {
        fi[i] = (VkDescriptorImageInfo){up.sampler, win.face[i]->view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
        fw[i] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, VK_NULL_HANDLE, i, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &fi[i], NULL, NULL};
      }
      vk.push_descriptors(c, VK_PIPELINE_BIND_POINT_GRAPHICS, up.face_layout, 0, 7, fw);
      struct {
        float vp[4];
        int32_t rot, mode, off[4];
        float how[6];
      } pc = {{1.0f / win.w, 1.0f / win.h, (float)win.w, (float)win.h}, rot, win.face_mode, {win.face_off[0], win.face_off[1], win.face_off[2], win.face_off[3]}, {0}};
      memcpy(pc.how, win.face_how, sizeof pc.how);
      vkCmdPushConstants(c, up.face_layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof pc, &pc);
      vkCmdDraw(c, 3, 1, 0, 0);
      vkCmdEndRenderPass(c);
      win.face[0] = NULL;
      return;
    }
    VkDescriptorImageInfo ii = {up.sampler, src->view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    VkWriteDescriptorSet wr = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
    wr.dstBinding = 1;
    wr.descriptorCount = 1;
    wr.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    wr.pImageInfo = &ii;
    if (vk.push_descriptors) {
      vk.push_descriptors(c, VK_PIPELINE_BIND_POINT_GRAPHICS, up.layout, 0, 1, &wr);
    } else {
      wr.dstSet = vk_alloc_set(up.dsl);
      vkUpdateDescriptorSets(vk.dev, 1, &wr, 0, NULL);
      vkCmdBindDescriptorSets(c, VK_PIPELINE_BIND_POINT_GRAPHICS, up.layout, 0, 1, &wr.dstSet, 0, NULL);
    }
    struct {
      float vp[4];
      int32_t rot;
    } pc = {{1.0f / win.w, 1.0f / win.h, (float)win.w, (float)win.h}, rot};
    vkCmdPushConstants(c, up.layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, 20, &pc);
    vkCmdDraw(c, 3, 1, 0, 0);
  }
  vkCmdEndRenderPass(c);
}

// NVK_FAKE_WINDOW with render scale (offscreen tests): the upscale pass into the fake window image.
static void up_fake(void) {
  vk_image *f = fake_target();
  if (!f || fake_direct() || !win.color || !up_ensure(f->format)) return;
  if (up.fake_view != f->attach_view) {
    if (up.fake_fb) vk_defer(fb_free, (void *)(uintptr_t)up.fake_fb);
    VkFramebufferCreateInfo fi = {VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, NULL, 0, up.rp_keep, 1, &f->attach_view,
                                  f->w, f->h, 1};
    VKCHECK(vkCreateFramebuffer(vk.dev, &fi, NULL, &up.fake_fb));
    up.fake_view = f->attach_view;
  }
  vk_image_layout(f, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
  up_draw(up.rp_keep, up.fake_fb, f->w, f->h, win.fake_rot);
  f->layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
  vk_mark_dirty(f);
}

// ---------------------------------------------------------------- present (Android window)
// The window (GL framebuffer 0) is drawn straight into the acquired swapchain image: viewport, scissor and clear
// rects mirror y (fb_targets.flip), so no copy. Fallback when no image could be had this frame (window just made
// or lost): the offscreen window image, blitted flipped. The native window comes from SDL every frame; a new one
// (the app came back) means a new surface and swapchain, none means background: no present.
static struct {
  void *window;
  VkSurfaceKHR surface;
  VkSwapchainKHR chain;
  VkImage images[IMAGES];
  vk_image *wrap[IMAGES];
  VkSemaphore done[IMAGES];
  VkSemaphore acquired[4 * FNVK_FRAMES];  // the second ones: a generated frame's
  int parked[3], nparked;  // finished pictures of this frame that wait for the rest of it: the game's own, then generated ones
  int parked_place[3], place;  // which of the frame's pictures in turn they are, and the one being drawn
  uint32_t count, w, h;
  VkFormat format;
  int rot;           // images pre-rotated rot * 90 degrees clockwise (prerotate_on); 0 = the system turns them
  int transform_ok;  // SUBOPTIMAL checked: the surface transform is the one used (no new swapchain)
  int stale, failed;
  int free, no_free;  // the screen takes the newest picture there is (mailbox), any others are left out; it cannot
  int frame_idx;  // image acquired for the frame being recorded, -1 none
} sc = {.frame_idx = -1};
static int present_on;
static int screen_hz, screen_free;
static void pace_drain(void);
extern double fnsdl_idle;  // frame.c
uint64_t fnvk_shown;  // frames the screen has shown while two are made
int fnvk_two_frames;  // frame generation is on: a swapchain with one image more
#define swaplog(...) FNLOG(FNLOG_VKSWAP, __VA_ARGS__)

void fnvk_set_native_window(void *w) {
  present_on = 1;
  sc.window = w;
}

static void wrap_free(void *p) {
  vk_image *img = p;
  vkDestroyImageView(vk.dev, img->attach_view, NULL);
  free(img);
}

static void chain_destroy(void) {
  if (!sc.chain) return;
  if (vk_queue_hook) vk_queue_hook(1);
  pace_drain();
  vk_finish();
  for (uint32_t i = 0; i < sc.count; i++) {
    vkDestroySemaphore(vk.dev, sc.done[i], NULL);
    wrap_free(sc.wrap[i]);
    if (up.fb[i]) vkDestroyFramebuffer(vk.dev, up.fb[i], NULL);
    up.fb[i] = VK_NULL_HANDLE;
  }
  vkDestroySwapchainKHR(vk.dev, sc.chain, NULL);
  sc.chain = VK_NULL_HANDLE;
  sc.count = 0;
  sc.frame_idx = -1;
  sc.nparked = 0;
}

static void *surface_window;

// On by default since 0.154 (user's Adreno 830, 0.151: no SUBOPTIMAL present, watts not above OpenGL ES);
// NVK_PREROTATE=0 leaves the turn to the system.
static int prerotate_on(void) {
  static int on = -1;
  if (on < 0) {
    const char *e = getenv("NVK_PREROTATE");
    on = !e || atoi(e);
  }
  return on;
}

static void surface_update(void) {
  if (sc.window == surface_window && (sc.surface || !sc.window)) return;
  chain_destroy();
  if (sc.surface) vkDestroySurfaceKHR(vk.inst, sc.surface, NULL);
  sc.surface = VK_NULL_HANDLE;
  surface_window = sc.window;
  sc.failed = 0;
  if (!sc.window) return;
  VkAndroidSurfaceCreateInfoKHR ci = {VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR, NULL, 0, sc.window};
  VkResult r = vkCreateAndroidSurfaceKHR(vk.inst, &ci, NULL, &sc.surface);
  if (r) fnvk_log("vkCreateAndroidSurfaceKHR: %s", vk_result_name(r));
  else swaplog("surface for window %p", sc.window);
}

static int chain_create(void) {
  VkSurfaceCapabilitiesKHR caps;
  if (vkGetPhysicalDeviceSurfaceCapabilitiesKHR(vk.pd, sc.surface, &caps)) return 0;
  VkBool32 ok = 0;
  vkGetPhysicalDeviceSurfaceSupportKHR(vk.pd, vk.qfam, sc.surface, &ok);
  if (!ok) {
    fnvk_log("the queue cannot present to this window");
    return 0;
  }
  uint32_t nf = 0;
  vkGetPhysicalDeviceSurfaceFormatsKHR(vk.pd, sc.surface, &nf, NULL);
  VkSurfaceFormatKHR f[32];
  if (nf > 32) nf = 32;
  vkGetPhysicalDeviceSurfaceFormatsKHR(vk.pd, sc.surface, &nf, f);
  if (!nf) return 0;
  if (FNLOG_ON(FNLOG_VKSWAP)) {
    char line[600];
    int k = snprintf(line, sizeof line, "surface: extent %ux%u (min %ux%u, max %ux%u), images %u..%u, transform current "
                     "0x%x supported 0x%x, alpha 0x%x, usage 0x%x; formats:", caps.currentExtent.width,
                     caps.currentExtent.height, caps.minImageExtent.width, caps.minImageExtent.height,
                     caps.maxImageExtent.width, caps.maxImageExtent.height, caps.minImageCount, caps.maxImageCount,
                     caps.currentTransform, caps.supportedTransforms, caps.supportedCompositeAlpha, caps.supportedUsageFlags);
    for (uint32_t i = 0; i < nf && k < (int)sizeof line - 24; i++)
      k = fn_catf(line, sizeof line, k, " %d/%d", f[i].format, f[i].colorSpace);
    swaplog("%s", line);
    uint32_t npm = 0;
    VkPresentModeKHR pm[8];
    vkGetPhysicalDeviceSurfacePresentModesKHR(vk.pd, sc.surface, &npm, NULL);
    if (npm > 8) npm = 8;
    vkGetPhysicalDeviceSurfacePresentModesKHR(vk.pd, sc.surface, &npm, pm);
    k = snprintf(line, sizeof line, "present modes (0 immediate, 1 mailbox, 2 fifo, 3 fifo relaxed):");
    for (uint32_t i = 0; i < npm; i++) k = fn_catf(line, sizeof line, k, " %d", pm[i]);
    swaplog("%s", line);
  }
  VkSurfaceFormatKHR use = f[0];
  for (uint32_t i = 0; i < nf; i++)
    if (f[i].format == VK_FORMAT_R8G8B8A8_UNORM) use = f[i];
  VkExtent2D ext = caps.currentExtent;
  if (ext.width == 0xffffffffu) ext = (VkExtent2D){win.rw, win.rh};
  if (!ext.width || !ext.height) return 0;
  ext = (VkExtent2D){on_screen(ext.width), on_screen(ext.height)};
  // pre-rotation: the images in the panel's own orientation, turned by us (Android reports currentExtent in the
  // turned orientation: width and height swapped for 90/270)
  int rot = 0;
  VkSurfaceTransformFlagBitsKHR tr = caps.currentTransform;
  if (prerotate_on() && (caps.supportedTransforms & tr))
    rot = tr == VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR    ? 1
          : tr == VK_SURFACE_TRANSFORM_ROTATE_180_BIT_KHR ? 2
          : tr == VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR ? 3
                                                          : 0;
  if (rot & 1) ext = (VkExtent2D){ext.height, ext.width};
  // Frame generation holds two at once, and both are ready at the same moment: with one image more than usual the next frame could not
  // be sent before the screen had shown both, the GPU stood idle for that time (busy 60-80%, so its clock stayed at 389 of 1200 MHz:
  // 25 to 40 frames a second at 4785x2164, 2026-12-26). Enough for a whole frame to be drawn while the one before is shown.
  uint32_t n = caps.minImageCount + (fnvk_two_frames ? 2 + 2 * (uint32_t)fnvk_two_frames : 1), least = 3 + 2 * (uint32_t)fnvk_two_frames;
  if (fnvk_two_frames && n < least) n = least;
  sc.free = 0;
  if (fnvk_two_frames && screen_free) {
    VkPresentModeKHR m[8];
    uint32_t nm = 8;
    vkGetPhysicalDeviceSurfacePresentModesKHR(vk.pd, sc.surface, &nm, m);
    for (uint32_t i = 0; i < nm; i++) sc.free |= m[i] == VK_PRESENT_MODE_MAILBOX_KHR;
    sc.no_free = !sc.free;
    // A frame drawn, one with the GPU, one being given, and what the screen has: Android takes all it is given and gives those it did not
    // show back only a refresh or two later. Of 14 for four a frame the game waited 13-21 ms for one (52 frames of 60, 2026-12-26).
    if (sc.free) n = fnvk_two_frames > 1 ? 22 : 16;
  }
  if (caps.maxImageCount && n > caps.maxImageCount) n = caps.maxImageCount;
  if (n > IMAGES) n = IMAGES;
  VkSwapchainCreateInfoKHR ci = {VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
  ci.surface = sc.surface;
  ci.minImageCount = n;
  ci.imageFormat = use.format;
  ci.imageColorSpace = use.colorSpace;
  ci.imageExtent = ext;
  ci.imageArrayLayers = 1;
  ci.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT |
                  (caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_SRC_BIT);
  ci.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
  ci.preTransform = rot                                                                    ? tr
                    : (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
                                                                                          : caps.currentTransform;
  ci.compositeAlpha = (caps.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR)
                          ? VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
                          : VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
  ci.presentMode = sc.free ? VK_PRESENT_MODE_MAILBOX_KHR : VK_PRESENT_MODE_FIFO_KHR;
  ci.clipped = VK_TRUE;
  VkResult r = vkCreateSwapchainKHR(vk.dev, &ci, NULL, &sc.chain);
  if (r) {
    fnvk_log("vkCreateSwapchainKHR: %s", vk_result_name(r));
    sc.chain = VK_NULL_HANDLE;
    return 0;
  }
  sc.count = IMAGES;
  vkGetSwapchainImagesKHR(vk.dev, sc.chain, &sc.count, sc.images);
  VkSemaphoreCreateInfo si = {VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
  for (uint32_t i = 0; i < sc.count; i++) {
    VKCHECK(vkCreateSemaphore(vk.dev, &si, NULL, &sc.done[i]));
    vk_image *w = calloc(1, sizeof *w);
    w->image = sc.images[i];
    w->format = use.format;
    w->aspect = VK_IMAGE_ASPECT_COLOR_BIT;
    w->w = ext.width, w->h = ext.height, w->d = w->layers = w->levels = 1;
    w->view_type = VK_IMAGE_VIEW_TYPE_2D;
    w->layout = VK_IMAGE_LAYOUT_UNDEFINED;
    w->swapchain = 1;
    VkImageViewCreateInfo vi = {VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    vi.image = w->image;
    vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
    vi.format = use.format;
    vi.subresourceRange = (VkImageSubresourceRange){VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    VKCHECK(vkCreateImageView(vk.dev, &vi, NULL, &w->attach_view));
    sc.wrap[i] = w;
  }
  if (!sc.acquired[0])
    for (int i = 0; i < 4 * FNVK_FRAMES; i++) VKCHECK(vkCreateSemaphore(vk.dev, &si, NULL, &sc.acquired[i]));
  sc.w = ext.width;
  sc.h = ext.height;
  sc.format = use.format;
  sc.rot = rot;
  sc.transform_ok = 0;
  sc.stale = 0;
  fnvk_log("swapchain %ux%u, format %d, %u images (asked %u), transform current 0x%x used 0x%x (turned %d by us)",
           sc.w, sc.h, sc.format, sc.count, n, caps.currentTransform, ci.preTransform, rot);
  return 1;
}

// Between frames (no pass, nothing recorded for the window yet): window, surface and swapchain up to date.
static void chain_maintain(void) {
  if (!present_on || !vk.has_swapchain) return;
  surface_update();
  if (!sc.surface || sc.failed) return;
  if (sc.stale) chain_destroy();
  if (!sc.chain && !chain_create()) sc.failed = 1;  // tried with this window; a new window tries again
}

// The app leaves the screen: the window is given back before Android takes it. A frame already begun in one of its
// images is ended first (its swap comes with no window then).
void fnvk_drop_window(void) {
  if (!present_on) return;
  sc.window = NULL;
  if (sc.frame_idx < 0) chain_maintain();
}

static int face_room(void) { return present_on && sc.chain && !sc.stale && !sc.failed; }

static vk_image *sc_target(void) {
  if (sc.frame_idx >= 0) return sc.wrap[sc.frame_idx];
  if (vk_lost) return NULL;
  uint32_t lw = sc.rot & 1 ? sc.h : sc.w, lh = sc.rot & 1 ? sc.w : sc.h;  // as the game sees it
  if (!sc.chain || sc.stale || lw != win.w || lh != win.h || sc.format != VK_FORMAT_R8G8B8A8_UNORM) return NULL;
  VkSemaphore acq = sc.acquired[vk_frame_slot() + FNVK_FRAMES * sc.nparked];
  uint32_t idx = 0;
  uint64_t t0 = vk_now_ns();
  if (vk_queue_hook) vk_queue_hook(!sc.free);
  VkResult r = vkAcquireNextImageKHR(vk.dev, sc.chain, 1000000000ull, acq, VK_NULL_HANDLE, &idx);
  uint64_t dt = vk_now_ns() - t0;
  vks.acquire_ns += dt;
  vks.acquires++;
  swaplog("acquire (slot %u): %s, image %u, %.2f ms", vk_frame_slot(), vk_result_name(r), idx, dt / 1e6);
  if (r == VK_ERROR_OUT_OF_DATE_KHR || r == VK_ERROR_SURFACE_LOST_KHR) sc.stale = 1, vks.out_of_date++;
  if (r == VK_ERROR_DEVICE_LOST) vk_set_lost("vkAcquireNextImageKHR", r);
  if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) return NULL;
  // the next submit (end of frame, or an earlier finish) waits for the image before writing it
  vk_submit_wait(acq, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT);
  sc.frame_idx = (int)idx;
  sc.wrap[idx]->layout = VK_IMAGE_LAYOUT_UNDEFINED;  // the previous contents are not needed
  return sc.wrap[idx];
}

// at: not shown before this moment (VK_GOOGLE_display_timing, CLOCK_MONOTONIC). A time stays with the window for all that follow
// (native_window_set_buffers_timestamp), 0 leaves the last one: NO_TIME, Android's NATIVE_WINDOW_TIMESTAMP_AUTO, takes it away.
#define NO_TIME ((uint64_t)INT64_MIN)
static struct {  // the last pictures, by their numbers: when they were given and which of a frame's they are (1 the first between, 3 another, 2 the game's)
  uint32_t id;
  int which;
  uint64_t given;
} given[32];
static double between_ns;  // from the giving of a generated one to the screen
static double step_ns[4];  // how long each kind stayed, for the log
static uint32_t step_n[4];
static void queue_present(uint32_t idx, uint64_t at, int which) {
  if (vk_lost) return;  // the image was not drawn, its semaphore never signals
  VkPresentInfoKHR pi = {VK_STRUCTURE_TYPE_PRESENT_INFO_KHR, NULL, 1, &sc.done[idx], 1, &sc.chain, &idx, NULL};
  static uint32_t id;
  VkPresentTimeGOOGLE when = {++id, at};
  VkPresentTimesInfoGOOGLE times = {VK_STRUCTURE_TYPE_PRESENT_TIMES_INFO_GOOGLE, NULL, 1, &when};
  if (fnvk_two_frames && vk.has_timing) pi.pNext = &times;
  uint64_t t0 = vk_now_ns();
  given[id % 32].id = id, given[id % 32].which = which, given[id % 32].given = t0;
  pthread_mutex_lock(&vk_queue_m);
  VkResult r = vkQueuePresentKHR(vk.queue, &pi);
  pthread_mutex_unlock(&vk_queue_m);
  if (sc.free && app.stat_shown) app.stat_shown();
  uint64_t dt = vk_now_ns() - t0;
  vks.present_ns += dt;
  vks.presents++;
  if (r == VK_SUBOPTIMAL_KHR) vks.suboptimal++;
  swaplog("present image %u: %s, %.2f ms", idx, vk_result_name(r), dt / 1e6);
  // SUBOPTIMAL (the screen is rotated against the panel, images are not pre-rotated) is kept: the system
  // rotates. Recreating on it cost a full GPU stall every frame (lab7: about 29 FPS). With pre-rotation a new
  // swapchain is made once when the transform changed (the phone turned the other way round).
  if (r == VK_SUBOPTIMAL_KHR && !sc.transform_ok && prerotate_on()) {
    VkSurfaceCapabilitiesKHR caps;
    static const int rots[] = {VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR, VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR,
                               VK_SURFACE_TRANSFORM_ROTATE_180_BIT_KHR, VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR};
    if (!vkGetPhysicalDeviceSurfaceCapabilitiesKHR(vk.pd, sc.surface, &caps)) {
      if ((int)caps.currentTransform != rots[sc.rot]) {
        fnvk_log("present: SUBOPTIMAL, transform now 0x%x (images turned %d): new swapchain", caps.currentTransform,
                 sc.rot);
        sc.stale = 1;
      } else {
        fnvk_log("present: SUBOPTIMAL with the current transform 0x%x: kept", caps.currentTransform);
        sc.transform_ok = 1;
      }
    }
  }
  if (r == VK_ERROR_OUT_OF_DATE_KHR || r == VK_ERROR_SURFACE_LOST_KHR) {
    sc.stale = 1;
    vks.out_of_date++;
    fnvk_log("present: %s: a new swapchain", vk_result_name(r));
  }
  if (r == VK_ERROR_DEVICE_LOST) vk_set_lost("vkQueuePresentKHR", r);
}

// The window's picture into the swapchain image it is shown from; that image, or -1: it cannot be shown.
static int window_finish(void) {
  if (sc.frame_idx >= 0) {  // drawn straight into the swapchain image
    int idx = sc.frame_idx;
    vk_image *img = sc.wrap[idx];
    vk_materialize(img);  // cleared and never drawn
    VkImageMemoryBarrier b = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    VkPipelineStageFlags ss = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT;
    b.srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT;
    b.oldLayout = img->layout;
    b.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = img->image;
    b.subresourceRange = (VkImageSubresourceRange){VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdPipelineBarrier(vk_cmd(), ss, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0, NULL, 0, NULL, 1, &b);
    img->layout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    sc.frame_idx = -1;
    return idx;
  }
  // the offscreen window image (render scale, or no swapchain image this frame): the upscale pass draws it
  if (vk_lost || !present_on || !sc.chain || sc.stale || !win.color || !up_ensure(sc.format)) return -1;
  VkSemaphore acq = sc.acquired[vk_frame_slot() + FNVK_FRAMES * sc.nparked];
  uint32_t idx = 0;
  uint64_t t0 = vk_now_ns();
  if (vk_queue_hook) vk_queue_hook(!sc.free);
  VkResult r = vkAcquireNextImageKHR(vk.dev, sc.chain, 1000000000ull, acq, VK_NULL_HANDLE, &idx);
  uint64_t dt = vk_now_ns() - t0;
  vks.acquire_ns += dt;
  vks.acquires++;
  swaplog("acquire for the upscale pass (slot %u): %s, image %u, %.2f ms; window image %ux%u -> %ux%u turned %d",
          vk_frame_slot(), vk_result_name(r), idx, dt / 1e6, win.w, win.h, sc.w, sc.h, sc.rot);
  if (r == VK_ERROR_OUT_OF_DATE_KHR || r == VK_ERROR_SURFACE_LOST_KHR) sc.stale = 1, vks.out_of_date++;
  if (r == VK_ERROR_DEVICE_LOST) vk_set_lost("vkAcquireNextImageKHR", r);
  if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) return -1;
  if (!up.fb[idx]) {
    VkFramebufferCreateInfo fi = {VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, NULL, 0, up.rp, 1,
                                  &sc.wrap[idx]->attach_view, sc.w, sc.h, 1};
    VKCHECK(vkCreateFramebuffer(vk.dev, &fi, NULL, &up.fb[idx]));
  }
  // nothing drawn (no pipeline): the image is still presented, the acquire must be waited and released
  up_draw(up.rp, up.fb[idx], sc.w, sc.h, sc.rot);
  sc.wrap[idx]->layout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
  vk_submit_wait(acq, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT);
  return (int)idx;
}

int fnvk_can_free(void) { return !sc.no_free; }

void fnvk_frame_gen(int on, int hz, int free) {
  if (on && screen_free != free) screen_free = free, sc.stale = 1;
  screen_hz = hz;
  if (fnvk_two_frames == on) return;
  fnvk_two_frames = on;
  sc.stale = 1;  // a swapchain for it
}

int fnvk_window_shown(void) { return present_on && sc.window && !sc.failed && !vk_lost; }

static int nothing_more;
void fnvk_window_same(void) { nothing_more = sc.nparked > 0; }

// The picture drawn is finished, it is the place-th to be shown of this frame's; the next is begun
int fnvk_window_next(int place) {
  if (!fnvk_window_shown() || !sc.chain || sc.stale || sc.nparked == 3) return 0;
  if (vk_end_pass_hook) vk_end_pass_hook();
  int idx = window_finish();
  if (idx < 0) return 0;
  sc.parked_place[sc.nparked] = place;
  sc.parked[sc.nparked++] = idx;
  return 1;
}
void fnvk_window_place(int place) { sc.place = place; }  // of the last one


// How many frames the screen has really shown, from Android's own times of them
static void count_shown(void) {
  static uint64_t last;
  if (!fnvk_two_frames || !vk.has_timing || !vkGetPastPresentationTimingGOOGLE || !sc.chain) return;
  VkPastPresentationTimingGOOGLE t[16];
  uint32_t n = 16;
  VkResult r = vkGetPastPresentationTimingGOOGLE(vk.dev, sc.chain, &n, t);
  if (r != VK_SUCCESS && r != VK_INCOMPLETE) return;
  for (uint32_t i = 0; i < n; i++)
    if (t[i].actualPresentTime > last) {
      static int before;
      int g = t[i].presentID % 32, which = given[g].id == t[i].presentID ? given[g].which : 0;
      if (last && before) step_ns[before] += (double)(t[i].actualPresentTime - last), step_n[before]++;
      before = which;
      if (which == 1) {
        double d = (double)(t[i].actualPresentTime - given[g].given);
        if (d > 0 && d < 1e8) between_ns = between_ns > 0 ? between_ns + (d - between_ns) * 0.1 : d;
      }
      last = t[i].actualPresentTime;
      fnvk_shown++;
      if (!sc.free && app.stat_shown) app.stat_shown();
    }
}

typedef struct {
  int idx[4], n;  // the images to be shown, in their order
} showing;
static showing show;
int fnvk_later;  // this frame's submit and present are another thread's (nvk_fg.h)

// How long the generated and the game's stayed on the screen since the last time asked, ms; 0: not known
void fnvk_steps(double ms[2]) {
  for (int k = 1; k < 3; k++) {
    ms[k - 1] = step_n[k] ? step_ns[k] / step_n[k] / 1e6 : 0;
    step_ns[k] = 0, step_n[k] = 0;
  }
}

// When the game's own is to follow the generated one: half a frame later. Each of the pair takes the screen's next frame, that is
// even on a screen of twice the frames; 30 -> 60 at 120 Hz would show one for 8 ms and the other for 25. A time is given only when
// the game waits for its limit: SurfaceFlinger keeps its queue only for pictures without one, of two that are late it shows the
// last (0.489, 0.490: 120 made, 59 shown; 0.500 in a battle below 45 frames a second: 31 of 62).
static uint64_t follow_at(void) {
  static uint64_t last;
  static double frame_ns;
  uint64_t now = vk_now_ns();
  double d = last ? (double)(now - last) : 0;
  last = now;
  if (d > 0 && d < 1e8) frame_ns = frame_ns > 0 ? frame_ns + (d - frame_ns) * 0.1 : d;
  if (!vk.has_timing || screen_hz <= 0 || between_ns <= 0 || fnsdl_idle < 0.2 || screen_hz * frame_ns / 1e9 < 3.2) return NO_TIME;
  if (between_ns > frame_ns) return NO_TIME;  // as late as that it would meet the next pair
  return now + (uint64_t)(between_ns + frame_ns / 2 - 0.5e9 / screen_hz);
}

// More pictures than the screen can show: it takes the newest at each of its refreshes. All of a frame are ready at the same moment,
// given at once only the last would ever be seen, so a thread gives them one after another, evenly over the frame's time.
#define PACED 4
static struct {
  pthread_mutex_t m;
  pthread_cond_t go, idle;
  int made, hurry;
  VkFence waits;  // for this one just now
  uint32_t head, tail;  // batches given to it, done
  struct {
    int idx[4], n;
    VkFence fence;
    double frame;  // ns
  } b[PACED];
} pace = {.m = PTHREAD_MUTEX_INITIALIZER};

static double pace_lag;  // ms, for the log
double fnvk_lag(void) { return pace_lag; }
static void *pace_main(void *arg) {
  (void)arg;
  double due = 0;
  pthread_mutex_lock(&pace.m);
  for (;;) {
    while (pace.head == pace.tail) pthread_cond_wait(&pace.go, &pace.m);
    __typeof__(pace.b[0]) b = pace.b[pace.tail % PACED];
    pace.waits = b.fence;
    pthread_mutex_unlock(&pace.m);
    if (b.fence) vkWaitForFences(vk.dev, 1, &b.fence, VK_TRUE, 500000000ull);
    pthread_mutex_lock(&pace.m);
    pace.waits = VK_NULL_HANDLE;
    pthread_cond_broadcast(&pace.idle);
    pthread_mutex_unlock(&pace.m);
    // It must not set the pace itself: the game waits for the pictures it holds, so given in the time of a slow frame the next would be
    // as slow, for ever (stuck at 30 with the GPU a third busy, 0.516). When another waits already it hurries.
    pthread_mutex_lock(&pace.m);
    if (pace.head - pace.tail > 1) b.frame *= 0.4;
    pthread_mutex_unlock(&pace.m);
    double now = (double)vk_now_ns(), next = due + b.frame;
    // As evenly as the frames before, unless it is late. What it lies behind the GPU is made up little by little: kept, each hitch (the
    // render scale changed) added its own, the pictures were held longer and the game waited for them: 60, 48, 41, 38 (0.518).
    due = next > now && next < now + b.frame * 0.7 ? now + (next - now) * 0.85 : now;
    pace_lag += ((due - now) / 1e6 - pace_lag) * 0.1;
    for (int i = 0; i < b.n; i++) {
      double at = due + b.frame * i / b.n;
      struct timespec ts = {(time_t)(at / 1e9), (long)(at - floor(at / 1e9) * 1e9)};
      pthread_mutex_lock(&pace.m);
      while (!pace.hurry && !(pace.head - pace.tail > 1 && i < b.n - 1 && (double)vk_now_ns() + b.frame * 0.6 / b.n > at) && (double)vk_now_ns() < at) pthread_cond_timedwait(&pace.go, &pace.m, &ts);
      pthread_mutex_unlock(&pace.m);
      queue_present((uint32_t)b.idx[i], NO_TIME, i == b.n - 1 ? 2 : i ? 3 : 1);
    }
    count_shown();
    pthread_mutex_lock(&pace.m);
    pace.tail++;
    pthread_cond_broadcast(&pace.idle);
  }
  return NULL;
}

// Until no more than `left` batches wait
static void pace_wait(uint32_t left, int hurry) {
  if (pace.made <= 0) return;
  pthread_mutex_lock(&pace.m);
  while (pace.head - pace.tail > left) {
    if (hurry) pace.hurry = 1, pthread_cond_broadcast(&pace.go);
    pthread_cond_wait(&pace.idle, &pace.m);
  }
  pace.hurry = 0;
  pthread_mutex_unlock(&pace.m);
}
// A frame's fence is done and is taken back for a new one: the thread that waited for the new one instead lost half a second a
// frame, for good (2 frames a second, 0.527)
static void pace_forget(VkFence f) {
  if (pace.made <= 0) return;
  pthread_mutex_lock(&pace.m);
  for (uint32_t i = pace.tail; i != pace.head; i++)
    if (pace.b[i % PACED].fence == f) pace.b[i % PACED].fence = VK_NULL_HANDLE;
  while (pace.waits == f) pthread_cond_wait(&pace.idle, &pace.m);
  pthread_mutex_unlock(&pace.m);
}

static void pace_drain(void) { pace_wait(0, 1); }

static int pace_give(const showing *w, VkFence fence) {
  if (!pace.made) {
    pthread_condattr_t a;
    pthread_condattr_init(&a);
    pthread_condattr_setclock(&a, CLOCK_MONOTONIC);
    pthread_cond_init(&pace.go, &a);
    pthread_cond_init(&pace.idle, &a);
    vk_fence_hook = pace_forget;
    pthread_t t;
    pace.made = pthread_create(&t, NULL, pace_main, NULL) ? -1 : 1;
    if (pace.made > 0) pthread_setname_np(t, "fnative-show"), pthread_detach(t);
  }
  if (pace.made < 0) return 0;
  static uint64_t last;
  static double frame;
  uint64_t now = vk_now_ns();
  double d = last ? (double)(now - last) : 0;
  last = now;
  if (d > 0 && d < 1e8) frame = frame > 0 ? frame + (d - frame) * 0.1 : d;
  pace_wait(1, 0);  // its fence is used anew three frames later
  pthread_mutex_lock(&pace.m);
  __typeof__(pace.b[0]) *b = &pace.b[pace.head % PACED];
  memcpy(b->idx, w->idx, sizeof b->idx);
  b->n = w->n;
  b->fence = fence;
  b->frame = (frame > 0 ? frame : 16.7e6) * 0.94;  // a little quicker than the game: it must never be this that the game waits for
  pace.head++;
  pthread_cond_broadcast(&pace.go);
  pthread_mutex_unlock(&pace.m);
  return 1;
}

static void show_now(const showing *w, VkFence fence) {
  if (!w->n || (sc.free && pace_give(w, fence))) return;
  uint64_t at = w->n == 2 ? follow_at() : NO_TIME;  // four on a screen of four times the frames go evenly by themselves
  for (int i = 0; i < w->n; i++)
    queue_present((uint32_t)w->idx[i], i && i == w->n - 1 ? at : NO_TIME, w->n == 1 ? 0 : i == w->n - 1 ? 2 : i ? 3 : 1);
  count_shown();
}

// The other thread's part of the frame's end
void fnvk_frame_out(void) {
  vk_submit_now();
  show_now(&show, vk_sent_fence());
}

// The same in two: taken by the other thread, done by a third, the next frame may end meanwhile
static showing show_taken;
void fnvk_frame_take(void) {
  vk_submit_take();
  show_taken = show;
}
void fnvk_frame_taken_out(void) {
  vk_submit_taken();
  show_now(&show_taken, vk_taken_fence());
}

static void frame_end(void) {
  if (fnvk_later) vk_end_frame_later();
  else {
    vk_end_frame();
    show_now(&show, vk_sent_fence());
  }
  fnvk_later = 0;
}

// End of frame. Returns 1 when the frame was submitted (with a present).
static int present(void) {
  int idx = nothing_more ? -1 : window_finish(), at[4], n = 0;
  nothing_more = 0;
  // first of all: the other thread may not have taken the frame before yet, it was given this one's pictures (the frame between showed
  // the next one's, back and forth on the run, 0.532)
  if (vk_queue_hook) vk_queue_hook(!fnvk_later || !sc.free);
  for (int i = 0; i < sc.nparked; i++) show.idx[n] = sc.parked[i], at[n++] = sc.parked_place[i];
  sc.nparked = 0;
  if (idx >= 0) show.idx[n] = idx, at[n++] = sc.place;
  sc.place = 0;
  for (int i = 1; i < n; i++)  // by their places
    for (int k = i; k > 0 && at[k] < at[k - 1]; k--) {
      int a = at[k], b = show.idx[k];
      at[k] = at[k - 1], at[k - 1] = a, show.idx[k] = show.idx[k - 1], show.idx[k - 1] = b;
    }
  show.n = n;
  if (!n) return 0;
  for (int i = 0; i < n; i++) vk_submit_signal(sc.done[show.idx[i]]);
  frame_end();
  return 1;
}


// ---------------------------------------------------------------- public
#define F(n) {#n, (void *)v_##n}
static const struct {
  const char *name;
  void *fn;
} funcs[] = {
    F(glGenQueries), F(glDeleteQueries), F(glQueryCounter), F(glBeginQuery), F(glEndQuery),
    F(glGetQueryObjecti64v), F(glGetError), F(glFlush), F(glFinish), F(glDebugMessageCallback),
    F(glDebugMessageControl), F(glGetString), F(glGetStringi), F(glGetIntegerv), F(glGetFloatv),
};

static int active = -1;

extern const char *vk_driver_in_use;
extern char vk_fail_reason[200];
extern int vk_custom_failed;

/**
 * What runs, for the app (gear menu → Графика, "Сейчас работает"): <FN_PROF_DIR>/vk-status.txt, tab-separated:
 * "vulkan", the device, the driver file ("system" or the custom one's), the driver's own name and info, "custom-failed"
 * when a custom driver did not load; or "gles" and, when Vulkan was asked for, why it did not start.
 */
static void write_status(int asked) {
  const char *d = getenv("FN_PROF_DIR");
  if (!d) return;
  char path[512];
  snprintf(path, sizeof path, "%s/vk-status.txt", d);
  FILE *f = fopen(path, "w");
  if (!f) return;
  if (active) {
    char drv[300] = "";
    if (vkGetPhysicalDeviceProperties2 && vk.props.apiVersion >= VK_API_VERSION_1_2) {
      VkPhysicalDeviceDriverProperties dp = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES};
      VkPhysicalDeviceProperties2 p2 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &dp};
      vkGetPhysicalDeviceProperties2(vk.pd, &p2);
      snprintf(drv, sizeof drv, "%s %s", dp.driverName, dp.driverInfo);
      for (char *c = drv; *c; c++)
        if (*c == '\n' || *c == '\r' || *c == '\t') *c = ' ';  // one line (Qualcomm's info has several)
    }
    fprintf(f, "vulkan\t%s\t%s\t%s\t%s\n", vk.props.deviceName, vk_driver_in_use, drv, vk_custom_failed ? "custom-failed" : "");
  } else
    fprintf(f, "gles\t%s\n", asked ? (vk_fail_reason[0] ? vk_fail_reason : "renderer") : "");
  fclose(f);
}

// FN_RENDERER=vulkan or nvk: the native renderer (before 0.141 "vulkan" was the GL-on-Vulkan bridge)
int fnvk_active(void) {
  if (active < 0) {
    const char *r = getenv("FN_RENDERER");
    int asked = r && (!strcmp(r, "vulkan") || !strcmp(r, "nvk"));
    active = asked;
    vk_core_native = active;  // Vulkan 1.1 core, render passes
    if (active && !vk_core_init()) {
      fnvk_log("Vulkan is not usable: OpenGL ES instead");
      active = 0;
    }
    if (active && !nvk_activate()) {
      fnvk_log("native renderer not usable on this game: OpenGL ES instead");
      if (!vk_fail_reason[0]) snprintf(vk_fail_reason, sizeof vk_fail_reason, "renderer");
      active = 0;  // nothing of the game was changed
    }
    write_status(asked);
  }
  return active;
}

void fnvk_set_window_size_fn(void (*fn)(int *, int *)) { window_size_fn = fn; }

void *fnvk_get_proc(const char *name) {
  for (size_t i = 0; i < sizeof funcs / sizeof *funcs; i++)
    if (!strcmp(funcs[i].name, name)) return funcs[i].fn;
  return NULL;
}

// The native renderer draws the window into the acquired swapchain image (or the offscreen window image).
vk_image *fnvk_window_target(int *flip, int *rot, vk_image **depth, uint32_t *w, uint32_t *h) {
  window_ensure();
  vk_image *sci = sc_target();
  *rot = sci ? sc.rot : 0;
  if (!sci && (sci = fake_direct())) *rot = win.fake_rot;
  *flip = sci != NULL;
  *depth = depth_for(*rot);
  *w = win.w;
  *h = win.h;
  return sci ? sci : win.color;
}

void fnvk_window_size(uint32_t *w, uint32_t *h) { *w = win.w, *h = win.h; }

// More images are more frames that may wait for the screen, and what the player does would be seen later. When the GPU has done
// its work in time the queue is let run down again, a little each frame.
static void keep_queue_short(void) {
  if (fnvk_two_frames && !sc.free && screen_hz > 0 && between_ns > 4.3e9 / screen_hz && vk_last_done()) usleep(1500);
}

double fnvk_latency(void) { return between_ns / 1e6; }
uint32_t fnvk_images(void) { return sc.count; }

void fnvk_present_frame(void) {
  keep_queue_short();
  if (vk_end_pass_hook) vk_end_pass_hook();
  if (!sc.chain) up_fake();
  if (!present()) frame_end();
  // No image could be had for it (the app left the screen): not kept for a later frame, its pictures may be gone by then
  win.from = NULL, win.face[0] = NULL;
  vks.frames++;
  if (vk_lost) {  // nothing paces the game now
    usleep(16000);
    return;
  }
  static double test_at = -1;  // NVK_TEST_LOST=<s>: as if the device were lost at that second
  static uint64_t t0;
  if (test_at < 0) {
    const char *e = getenv("NVK_TEST_LOST");
    test_at = e ? atof(e) : 0;
    t0 = vk_now_ns();
  }
  if (test_at > 0 && vk_now_ns() - t0 > test_at * 1e9) vk_set_lost("NVK_TEST_LOST", VK_ERROR_DEVICE_LOST);
  chain_maintain();
}

void fnvk_swap(void) { nvk_swap(); }

int fnvk_read_window(int w, int h, void *rgba) {
  if (!win.color) return 0;
  if (vk_end_pass_hook) vk_end_pass_hook();
  // the fake window image (tests) has the real window size: scaled by the upscale pass (the last frame's)
  vk_image *src = sc.frame_idx >= 0 ? sc.wrap[sc.frame_idx] : win.fake ? win.fake : win.color;
  int rot = sc.frame_idx >= 0 ? sc.rot : win.fake ? win.fake_rot : 0;
  uint32_t W = src == win.fake ? win.rw : win.w, H = src == win.fake ? win.rh : win.h;
  if (!src || (uint32_t)w > W || (uint32_t)h > H) return 0;
  if (rot) {  // the turned image: whole, then each GL pixel (x, y from the bottom) from where the turn put it
    uint32_t pw = src->w, ph = src->h;
    uint32_t *all = calloc((size_t)pw * ph, 4), *o = rgba;  // zeros where a read fails
    if (!all) return 0;
    read_rgba(src, 0, 0, 0, 0, (int)pw, (int)ph, all);
    for (int y = 0; y < h; y++)
      for (int x = 0; x < w; x++) {
        uint32_t px = rot == 1 ? (uint32_t)y : rot == 2 ? W - 1 - x : H - 1 - y;
        uint32_t py = rot == 1 ? (uint32_t)x : rot == 2 ? (uint32_t)y : W - 1 - x;
        o[(size_t)y * w + x] = all[(size_t)py * pw + px];
      }
    free(all);
    return 1;
  }
  read_rgba(src, 0, 0, 0, 0, w, h, rgba);
  if (src->swapchain || src == win.fake) {  // rows top-down: to GL order
    uint8_t *p = rgba, *tmp = malloc((size_t)w * 4);
    for (int y = 0; tmp && y < h / 2; y++) {
      memcpy(tmp, p + (size_t)y * w * 4, (size_t)w * 4);
      memcpy(p + (size_t)y * w * 4, p + (size_t)(h - 1 - y) * w * 4, (size_t)w * 4);
      memcpy(p + (size_t)(h - 1 - y) * w * 4, tmp, (size_t)w * 4);
    }
    free(tmp);
  }
  return 1;
}
