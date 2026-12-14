// ASTC on the game's YCoCg-DXT atlases (2026-12-14): BC3 writes dumped from a harness run (files w<n>_<bw>x<bh>_L<level>.bc3),
// error in the shader's RGB as is vs scale evened. Build with the NDK against fnsdl/tex/{etc2.c,astc_enc.cpp} + libastcenc.a.
// yc <dump files...>: YCoCg-DXT detection and ASTC 8x8 error in the shader's RGB, as is vs scale evened per 8x8 block
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "../../factorio-native/fnsdl/tex/astc_enc.h"
#include "../../factorio-native/fnsdl/tex/etc2.h"
static void rgb(const uint8_t *p, float *o) {
  float Y = p[3] / 255.f, s = 1.f / (31.875f * (p[2] / 255.f) + 1.f), Co = (p[0] / 255.f - 0.50196f) * s, Cg = (p[1] / 255.f - 0.50196f) * s;
  o[0] = Y + Co - Cg; o[1] = Y + Cg; o[2] = Y - Co - Cg;
}
static void even(uint8_t *img, int W, int H) {
  for (int by = 0; by < H; by += 8)
    for (int bx = 0; bx < W; bx += 8) {
      float m = 0;
      for (int y = by; y < by + 8; y++)
        for (int x = bx; x < bx + 8; x++) {
          uint8_t *p = img + ((size_t)y * W + x) * 4;
          float s = 1.f / (31.875f * (p[2] / 255.f) + 1.f), a = fabsf((p[0] / 255.f - 0.50196f) * s), b = fabsf((p[1] / 255.f - 0.50196f) * s);
          if (a > m) m = a; if (b > m) m = b;
        }
      float sp = m / 0.49f; if (sp < 1.f / 32.875f) sp = 1.f / 32.875f; if (sp > 1) sp = 1;
      int z8 = (int)floorf((1.f / sp - 1.f) / 31.875f * 255.f); if (z8 < 0) z8 = 0; if (z8 > 255) z8 = 255;
      sp = 1.f / (31.875f * z8 / 255.f + 1.f);
      for (int y = by; y < by + 8; y++)
        for (int x = bx; x < bx + 8; x++) {
          uint8_t *p = img + ((size_t)y * W + x) * 4;
          float s = 1.f / (31.875f * (p[2] / 255.f) + 1.f);
          for (int c = 0; c < 2; c++) {
            float C = (p[c] / 255.f - 0.50196f) * s, v = C / sp + 0.50196f;
            int q = (int)lrintf(v * 255.f); p[c] = q < 0 ? 0 : q > 255 ? 255 : q;
          }
          p[2] = (uint8_t)z8;
        }
    }
}
static void score(const uint8_t *ref, const uint8_t *img, int W, int H, double *mse, long *spk) {
  double e = 0; long k = 0; size_t n = (size_t)W * H;
  for (size_t i = 0; i < n; i++) {
    float a[3], b[3]; rgb(ref + i * 4, a); rgb(img + i * 4, b); float mx = 0;
    for (int c = 0; c < 3; c++) { float d = a[c] - b[c]; e += d * d; if (fabsf(d) > mx) mx = fabsf(d); }
    if (mx > 40 / 255.f) k++;
  }
  *mse = e / (n * 3); *spk = k;
}
static int g_pre = -1; static double g_t;
#include <time.h>
static double nw(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec+t.tv_nsec*1e-9;}
static void astc(uint8_t *img, int W, int H, uint8_t *out) {
  size_t n = (size_t)(W / 8) * (H / 8) * 16; uint8_t *b = malloc(n);
  double t0 = nw(); fn_astc_encode(img, W, H, 8, 8, 0, g_pre, b, n); g_t += nw() - t0; fn_astc_decode(b, n, W, H, 8, 8, 0, out); free(b);
}
int main(int c, char **v) {
  g_pre = atoi(getenv("PRE") ? getenv("PRE") : "-1");
  double pe = 0; long pn = 0, pk = 0;
  double s1 = 0, s2 = 0; long k1 = 0, k2 = 0, px = 0; int ny = 0, nn = 0;
  for (int i = 1; i < c; i++) {
    int bw, bh, L; const char *nm = strrchr(v[i], '/') + 1;
    if (sscanf(nm, "w%*d_%dx%d_L%d", &bw, &bh, &L) != 3) continue;
    FILE *f = fopen(v[i], "rb"); size_t nb = (size_t)bw * bh; uint8_t *bc = malloc(nb * 16); fread(bc, 16, nb, f); fclose(f);
    long nonflat = 0, eqb = 0;
    for (size_t b = 0; b < nb; b++) {
      uint16_t c0 = bc[b * 16 + 8] | bc[b * 16 + 9] << 8, c1 = bc[b * 16 + 10] | bc[b * 16 + 11] << 8;
      if (c0 == c1) continue; nonflat++; if ((c0 & 31) == (c1 & 31)) eqb++;
    }
    int yc = nonflat > 16 && eqb * 100 >= nonflat * 98;
    if (!yc) {  // plain RGBA: the error in RGB directly (alpha > 0 only)
      nn++;
      int W = (bw * 4 + 7) / 8 * 8, H = (bh * 4 + 7) / 8 * 8; size_t np = (size_t)W * H;
      uint8_t *ref = calloc(np, 4), *o = malloc(np * 4), *a = malloc(np * 4), q[64];
      for (int by = 0; by < bh; by++) for (int bx = 0; bx < bw; bx++) {
        etc2DecodeBCBlock(0x83F3, bc + ((size_t)by * bw + bx) * 16, q);
        for (int r = 0; r < 4; r++) memcpy(ref + ((size_t)(by * 4 + r) * W + bx * 4) * 4, q + r * 16, 16);
      }
      memcpy(a, ref, np * 4); astc(a, W, H, o);
      for (size_t p = 0; p < np; p++) { if (!ref[p * 4 + 3]) continue; float mx = 0; for (int c2 = 0; c2 < 3; c2++) { float d = (ref[p*4+c2] - o[p*4+c2]) / 255.f; pe += d * d; if (fabsf(d) > mx) mx = fabsf(d); } pn++; if (mx > 40 / 255.f) pk++; }
      free(ref); free(o); free(a); free(bc); continue;
    }
    ny++;
    int W = (bw * 4 + 7) / 8 * 8, H = (bh * 4 + 7) / 8 * 8; size_t np = (size_t)W * H;
    uint8_t *ref = calloc(np, 4), *a = malloc(np * 4), *o = malloc(np * 4), px64[64];
    for (int by = 0; by < bh; by++) for (int bx = 0; bx < bw; bx++) {
      etc2DecodeBCBlock(0x83F3, bc + ((size_t)by * bw + bx) * 16, px64);
      for (int r = 0; r < 4; r++) memcpy(ref + ((size_t)(by * 4 + r) * W + bx * 4) * 4, px64 + r * 16, 16);
    }
    double m; long k;
    memcpy(a, ref, np * 4); astc(a, W, H, o); score(ref, o, W, H, &m, &k); s1 += m * np; k1 += k;
    memcpy(a, ref, np * 4); even(a, W, H); astc(a, W, H, o); score(ref, o, W, H, &m, &k); s2 += m * np; k2 += k;
    px += np; free(bc); free(ref); free(a); free(o);
  }
  printf("YCoCg writes %d, other BC3 %d\n", ny, nn);
  if (pn) printf("plain BC3 sprites: PSNR %.2f dB, speckles %.3f%%\n", 10 * log10(1 / (pe / (pn * 3))), 100.0 * pk / pn);
  if (px) printf("as is:  PSNR %.2f dB, speckles %.3f%%\nevened: PSNR %.2f dB, speckles %.3f%%\n", 10 * log10(1 / (s1 / px)), 100.0 * k1 / px, 10 * log10(1 / (s2 / px)), 100.0 * k2 / px);
  printf("encode %.1f s, %.2f Mpx/s (preset %d)\n", g_t, (double)px * 2 / g_t / 1e6, g_pre);
}
