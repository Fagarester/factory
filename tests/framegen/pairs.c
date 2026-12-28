// The pairs of sprites on recorded frames (NVK_SPRITE_DUMP): frames 1 and 3 give the middle, frame 2 is the truth.
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "../../fnsdl/nvk/nvk_pairs.h"
typedef struct { char magic[8]; uint32_t kind, count, first, instances, fbo, stride, nattr, w, h, blend, tex, vbytes, ibytes, ubytes, sc[4]; char vs[40], fs[40]; } head;
static double ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }
int main(int argc, char **argv) {
  {  // pairs with a camera known from elsewhere: nothing was looked up before (0.494 fell here), an empty side, all alike
    fg_quads x = {0}, y = {0};
    for (int i = 0; i < 40; i++)
      for (int k = 0; k < 2; k++) {
        fg_quad *q = fg_quad_add(k ? &y : &x);
        memset(q, 0, sizeof *q);
        for (int c = 0; c < 4; c++) q->p[c][0] = (float)(i * 50 + (c / 2) * 40 - k * 6), q->p[c][1] = (float)(100 + c % 2 * 40);
        q->key = i < 20 ? (uint64_t)i + 1 : 99, q->kind = 1;
        fg_quad_done(q);
      }
    fg_camera c = {1, -6, 0, -3, 0};
    int32_t m[40];
    uint8_t s[40];
    fg_pair(&x, &y, &c, m, s);
    for (int i = 0; i < 40; i++)
      if (m[i] != i || !s[i]) return printf("pair %d: %d\n", i, m[i]), 1;
    float p[4][2];
    fg_middle(&x, &y, &c, m, s, 5, p);
    if (fabsf(p[0][0] - 247) > 0.01f) return printf("middle %f\n", p[0][0]), 1;
    x.n = 0;
    fg_pair(&x, &y, &c, m, s);
    if (m[0] != -1) return printf("paired with nothing\n"), 1;
    printf("made-up sprites: ok\n");
  }
  for (int a = 1; a < argc; a++) {
    FILE *f = fopen(argv[a], "rb");
    if (!f) return 1;
    static fg_quads fr[64];
    memset(fr, 0, sizeof fr);
    int n = 0, light = 0;
    head h;
    while (n < 64 && fread(&h, sizeof h, 1, f) == 1) {
      if (!memcmp(h.magic, "FRAM", 4)) { n++; light = 0; continue; }
      uint8_t *b = malloc(h.ubytes + h.vbytes + h.ibytes + 1), *v = b + h.ubytes;
      if (fread(b, 1, h.ubytes + h.vbytes + h.ibytes, f) != h.ubytes + h.vbytes + h.ibytes) return 1;
      if (strstr(h.fs, "/game")) light = 1;
      if (!light && h.fbo == 3 && strstr(h.vs, "/sprite.vert") && h.stride == 24 && h.blend)
        for (uint32_t i = 0; i + 4 <= h.vbytes / 24; i += 4) {
          fg_quad *q = fg_quad_add(&fr[n]);
          q->kind = fg_hash(h.tex, h.fs, sizeof h.fs);
          q->key = q->kind;
          memset(q->uv, 0, sizeof q->uv), q->tint = q->age = q->bar = 0, q->vx = q->vy = 0;
          for (int k = 0; k < 4; k++) memcpy(q->p[k], v + (i + k) * 24, 8), q->key = fg_hash(q->key, v + (i + k) * 24 + 8, 8);
          fg_quad_done(q);
        }
      free(b);
    }
    fclose(f);
    for (int i = 0; i + 2 < n; i += 2) {
      fg_camera c, c1;
      double t0 = ms();
      if (!fg_find_camera(&fr[i], &fr[i + 1], &c1) || !fg_find_camera(&fr[i], &fr[i + 2], &c)) { printf("no camera\n"); continue; }
      int32_t *m = malloc(fr[i + 2].n * 4);
      uint8_t *s = malloc(fr[i + 2].n);
      double t1 = ms();
      fg_pair(&fr[i], &fr[i + 2], &c, m, s);
      double t2 = ms();
      int near = 0, seen = 0, pairs = 0, eq = 0, mid = fabsf(c1.tx * 2 - c.tx) < 2 && fabsf(c1.ty * 2 - c.ty) < 2;
      for (uint32_t j = 0; j < fr[i + 2].n; j++) {
        const fg_quad *q = &fr[i + 2].q[j];
        if (q->cx < 0 || q->cy < 0 || q->cx > 1216 || q->cy > 512) continue;
        float p[4][2], best = 1e9f;
        fg_middle(&fr[i], &fr[i + 2], &c, m, s, j, p);
        seen++, pairs += m[j] >= 0, eq += s[j] != 0;
        for (uint32_t k = 0; k < fr[i + 1].n; k++) {
          const fg_quad *r = &fr[i + 1].q[k];
          if (r->kind != q->kind) continue;
          float e = 0;
          for (int z = 0; z < 4; z++) e = fmaxf(e, fmaxf(fabsf(r->p[z][0] - p[z][0] - c1.tx + c.hx), fabsf(r->p[z][1] - p[z][1] - c1.ty + c.hy)));
          if (e < best) best = e;
        }
        near += best <= 1.5f;
      }
      printf("%s camera %.0f %.0f zoom %.3f: %d sprites, %.1f%% paired (%.1f%% the same picture), the middle within 1.5 px %.1f%%%s; camera %.2f ms, pairs %.2f ms\n",
             strrchr(argv[a], '/') + 1, c.tx, c.ty, c.s, seen, 100. * pairs / seen, 100. * eq / seen, 100. * near / seen, mid ? "" : " (not halfway)", t1 - t0, t2 - t1);
      free(m), free(s);
    }
  }
}
