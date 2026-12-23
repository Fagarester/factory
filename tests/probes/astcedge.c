// Build: $NDK/toolchains/llvm/prebuilt/*/bin/aarch64-linux-android29-clang tests/probes/astcedge.c -lEGL -lGLESv3; run in proot (real GPU).
// ASTC 8x8 glCompressedTexSubImage2D at the bottom/right edge of a texture whose size is not a multiple of 8
#include <EGL/egl.h>
#include <GLES3/gl32.h>
#include <stdio.h>
#include <string.h>
#define ASTC8 0x93B7
static unsigned char buf[2048 * 2048 * 16];
static void t(const char *what, int alloc, int W, int H, int x, int y, int w, int h, int size) {
  GLuint tex; glGenTextures(1, &tex); glBindTexture(GL_TEXTURE_2D, tex);
  if (alloc == 0) glTexStorage2D(GL_TEXTURE_2D, 1, ASTC8, W, H);
  else glCompressedTexImage2D(GL_TEXTURE_2D, 0, ASTC8, W, H, 0, ((W + 7) / 8) * ((H + 7) / 8) * 16, buf);
  GLenum e0 = glGetError();
  glCompressedTexSubImage2D(GL_TEXTURE_2D, 0, x, y, w, h, ASTC8, size, buf);
  GLenum e = glGetError();
  printf("%-34s %s %dx%d at (%d,%d) %dx%d size %d: alloc 0x%x, sub 0x%x\n", what, alloc ? "TexImage " : "TexStorage", W, H, x, y, w, h, size, e0, e);
  glDeleteTextures(1, &tex);
}
int main(void) {
  EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY); eglInitialize(d, 0, 0);
  EGLint ca[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_NONE}, n; EGLConfig c;
  eglChooseConfig(d, ca, &c, 1, &n); EGLint sa[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
  EGLSurface s = eglCreatePbufferSurface(d, c, sa); eglBindAPI(EGL_OPENGL_ES_API);
  EGLint xa[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 2, EGL_NONE};
  EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa); fprintf(stderr,"d=%p n=%d s=%p x=%p\n",d,n,s,x); if(!eglMakeCurrent(d, s, s, x)) return 2;
  printf("%s\n", glGetString(GL_RENDERER));
  setvbuf(stdout, 0, _IONBF, 0);
  for (int a = 0; a < 2; a++) {
    t("inside, aligned", a, 64, 60, 0, 0, 16, 16, 64);
    t("bottom edge, h 4 (exact)", a, 64, 60, 0, 56, 16, 4, 32);
    t("bottom edge, h rounded up to 8", a, 64, 60, 0, 56, 16, 8, 32);
    t("bottom edge, full width", a, 64, 60, 0, 56, 64, 4, 128);
    t("whole level", a, 64, 60, 0, 0, 64, 60, 8 * 8 * 16);
    t("right edge, w 4", a, 60, 64, 56, 0, 4, 16, 32);
    t("right edge, full height", a, 60, 64, 56, 0, 4, 64, 128);
    t("corner, full height col", a, 60, 60, 56, 0, 4, 60, 128);
    t("corner, full width row", a, 60, 60, 0, 56, 60, 4, 128);
    t("bottom row from x 8 to end", a, 64, 60, 8, 56, 56, 4, 112);
    t("big: bottom edge 16x12 at 16344", a, 16384, 16356, 400, 16344, 16, 12, 2 * 2 * 16);
  }
  return 0;
}
