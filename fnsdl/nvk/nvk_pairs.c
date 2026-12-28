// The sprites of two frames in a row, paired: nearest first, the camera's own movement taken off. A sprite is known by its
// rectangle in the atlas; an animated one shows another rectangle in each frame, so a near one of another picture may be it
// too, at a price. What stays without a pair stands still in the world. Measured: docs/learning/graphics.md, 2026-12-25.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include "nvk_pairs.h"

#include <math.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

uint64_t fg_hash(uint64_t h, const void *data, size_t n) {
  const uint8_t *p = data;
  for (; n >= 8; n -= 8, p += 8) {
    uint64_t v;
    memcpy(&v, p, 8);
    h = (h ^ v) * 0x9e3779b97f4a7c15ull;
    h ^= h >> 29;
  }
  uint64_t v = 0;
  memcpy(&v, p, n);
  h = (h ^ v ^ n) * 0x9e3779b97f4a7c15ull;
  return h ^ h >> 32;
}

fg_quad *fg_quad_add(fg_quads *l) {
  if (l->n == l->cap) {
    uint32_t cap = l->cap ? l->cap * 2 : 4096;
    fg_quad *q = realloc(l->q, cap * sizeof *q);
    if (!q) return NULL;
    l->q = q;
    l->cap = cap;
  }
  return &l->q[l->n++];
}

int fg_quads_room(fg_quads *l, uint32_t n) {
  if (n <= l->cap) return 1;
  uint32_t cap = n + n / 2;
  fg_quad *q = realloc(l->q, cap * sizeof *q);
  if (!q) return 0;
  l->q = q;
  l->cap = cap;
  return 1;
}

// ---------------------------------------------------------------- helpers
#define HELPERS 3
static struct {
  pthread_mutex_t m;
  pthread_cond_t go, done;
  void (*fn)(void *, uint32_t);
  void *ctx;
  uint32_t n;
  atomic_uint next;
  unsigned round, busy;
  int made, alone;
} pool = {.m = PTHREAD_MUTEX_INITIALIZER, .go = PTHREAD_COND_INITIALIZER, .done = PTHREAD_COND_INITIALIZER};

static void pool_work(void) {
  for (uint32_t i; (i = atomic_fetch_add(&pool.next, 1)) < pool.n;) pool.fn(pool.ctx, i);
}

static void *helper(void *arg) {
  (void)arg;
  unsigned seen_round = 0;
  pthread_mutex_lock(&pool.m);
  for (;;) {
    while (pool.round == seen_round) pthread_cond_wait(&pool.go, &pool.m);
    seen_round = pool.round;
    pthread_mutex_unlock(&pool.m);
    pool_work();
    pthread_mutex_lock(&pool.m);
    if (--pool.busy == 0) pthread_cond_signal(&pool.done);
  }
  return NULL;
}

void fg_hands(int many) { pool.alone = !many; }

void fg_parallel(void (*fn)(void *ctx, uint32_t i), void *ctx, uint32_t n) {
  if (!pool.made && !pool.alone) {
    pool.made = 1;
    for (int i = 0; i < HELPERS; i++) {
      pthread_t t;
      if (pthread_create(&t, NULL, helper, NULL)) break;
      pthread_setname_np(t, "fnative-between");
      pthread_detach(t);
      pool.made++;
    }
  }
  if (n < 2 || pool.made <= 1 || pool.alone) {
    for (uint32_t i = 0; i < n; i++) fn(ctx, i);
    return;
  }
  pthread_mutex_lock(&pool.m);
  pool.fn = fn, pool.ctx = ctx, pool.n = n;
  atomic_store(&pool.next, 0);
  pool.busy = (unsigned)pool.made - 1;
  pool.round++;
  pthread_cond_broadcast(&pool.go);
  pthread_mutex_unlock(&pool.m);
  pool_work();
  pthread_mutex_lock(&pool.m);
  while (pool.busy) pthread_cond_wait(&pool.done, &pool.m);
  pthread_mutex_unlock(&pool.m);
}

void fg_quad_done(fg_quad *q) {
  float ax = q->p[1][0] - q->p[0][0], ay = q->p[1][1] - q->p[0][1], bx = q->p[2][0] - q->p[0][0], by = q->p[2][1] - q->p[0][1];
  q->cx = (q->p[0][0] + q->p[1][0] + q->p[2][0] + q->p[3][0]) * 0.25f;
  q->cy = (q->p[0][1] + q->p[1][1] + q->p[2][1] + q->p[3][1]) * 0.25f;
  q->area = fabsf(ax * by - ay * bx);
  q->size = sqrtf(q->area);
}

// ---------------------------------------------------------------- keys that are there once
typedef struct {
  uint64_t key;
  int32_t at;
  uint32_t count;
} slot;

typedef struct {
  slot *s;
  uint32_t mask;
} table;

static float table_over;  // only those with a greater area
static int table_make(table *t, const fg_quads *l) {
  uint32_t n = 1024;
  while (n < l->n * 2) n *= 2;
  if (!t->s || t->mask + 1 != n) {
    free(t->s);
    t->s = malloc(n * sizeof *t->s);
    if (!t->s) return 0;
    t->mask = n - 1;
  }
  memset(t->s, 0, n * sizeof *t->s);
  for (uint32_t i = 0; i < l->n; i++) {
    if (l->q[i].area <= table_over) continue;
    uint32_t h = (uint32_t)l->q[i].key & t->mask;
    while (t->s[h].count && t->s[h].key != l->q[i].key) h = (h + 1) & t->mask;
    t->s[h].key = l->q[i].key;
    t->s[h].at = (int32_t)i;
    t->s[h].count++;
  }
  return 1;
}

static int32_t once(const table *t, uint64_t key) {
  for (uint32_t h = (uint32_t)key & t->mask; t->s[h].count; h = (h + 1) & t->mask)
    if (t->s[h].key == key) return t->s[h].count == 1 ? t->s[h].at : -1;
  return -1;
}

static table t_last, t_now;
typedef struct {
  const fg_quads *l[2];
  int ok[2];
} two;
static void make_one(void *ctx, uint32_t i) {
  two *w = ctx;
  w->ok[i] = table_make(i ? &t_now : &t_last, w->l[i]);
}
static int tables(const fg_quads *last, const fg_quads *now, float over) {
  table_over = over;
  two w = {{last, now}, {0, 0}};
  fg_parallel(make_one, &w, 2);
  return w.ok[0] && w.ok[1];
}

static int by_float(const void *a, const void *b) {
  float x = *(const float *)a, y = *(const float *)b;
  return x < y ? -1 : x > y;
}

int fg_find_camera(const fg_quads *last, const fg_quads *now, fg_camera *cam) {
  if (last->n < 8 || now->n < 8 || !tables(last, now, -1)) return 0;
  uint32_t cap = now->n, n = 0;
  float *r = malloc(cap * 3 * sizeof *r), *dx = r + cap, *dy = dx + cap;
  if (!r) return 0;
  // the zoom: how the same pictures grew
  for (uint32_t i = 0; i < now->n; i++) {
    int32_t a = once(&t_now, now->q[i].key) == (int32_t)i ? once(&t_last, now->q[i].key) : -1;
    if (a >= 0 && last->q[a].size > 1) r[n++] = now->q[i].size / last->q[a].size;
  }
  int ok = n >= 8;
  if (ok) {
    qsort(r, n, sizeof *r, by_float);
    float s = r[n / 2];
    if (fabsf(s - 1) < 0.0005f) s = 1;
    ok = s > 0.8f && s < 1.25f;  // else a jump, not a zoom
    // the shift most of them share: votes in whole pixels, then the mean around the winner
    n = 0;
    for (uint32_t i = 0; i < now->n; i++) {
      int32_t a = once(&t_now, now->q[i].key) == (int32_t)i ? once(&t_last, now->q[i].key) : -1;
      if (a < 0) continue;
      dx[n] = now->q[i].cx - s * last->q[a].cx;
      dy[n++] = now->q[i].cy - s * last->q[a].cy;
    }
    enum { CELLS = 4096 };
    static uint16_t votes[CELLS];
    memset(votes, 0, sizeof votes);
    uint32_t best = 0, at = 0;
    for (uint32_t i = 0; i < n; i++) {
      uint32_t h = (uint32_t)((uint32_t)(int)lrintf(dx[i]) * 73856093u ^ (uint32_t)(int)lrintf(dy[i]) * 19349663u) % CELLS;
      if (++votes[h] > best) best = votes[h], at = i;
    }
    float mx = lrintf(dx[at]), my = lrintf(dy[at]), sx = 0, sy = 0;
    uint32_t near = 0;
    for (uint32_t i = 0; i < n; i++)
      if (fabsf(dx[i] - mx) < 1 && fabsf(dy[i] - my) < 1) sx += dx[i], sy += dy[i], near++;
    ok = ok && near >= 6 && near * 5 >= n;
    if (ok) {
      cam->s = s;
      cam->tx = sx / near;
      cam->ty = sy / near;
      cam->hx = cam->hy = 0;
      if (s == 1) {  // the game moves its view by whole pixels
        cam->tx = lrintf(cam->tx);
        cam->ty = lrintf(cam->ty);
        cam->hx = floorf(cam->tx / 2);
        cam->hy = floorf(cam->ty / 2);
      }
    }
  }
  free(r);
  return ok;
}

// ---------------------------------------------------------------- pairs
typedef struct {
  int32_t last, now;
  uint16_t cost;  // in 1/8 pixel
  uint8_t same;
} candidate;

typedef struct {  // one of the last frame, what the search needs of it
  float x, y;
  uint32_t kind, key, i, tint;
  float size;
  float ax, ay;  // where the corner of its atlas would be: the same for all pieces of one picture
} near_one;

// Where the corner of the atlas would be if all of it were drawn as this piece; 0: it cannot be told
static int origin(const fg_quad *q, float *x, float *y) {
  float du = q->uv[3][0] - q->uv[0][0], dv = q->uv[3][1] - q->uv[0][1];
  if (fabsf(du) < 1e-5f || fabsf(dv) < 1e-5f) return 0;
  *x = q->p[0][0] - q->uv[0][0] * (q->p[3][0] - q->p[0][0]) / du;
  *y = q->p[0][1] - q->uv[0][1] * (q->p[3][1] - q->p[0][1]) / dv;
  return 1;
}

#define TOP 6
#define COST_MAX 1024
#ifndef NEXT_REACH
#define NEXT_REACH 0.15f  // of the usual reach
#endif
#define CROWD 3000  // that many without a pair at once: a battle
#define LOOKS 300000  // neighbours looked at in a frame, at most: what is left then stands still in the world

// The game cuts sprites at the edge of a window that covers them: of a tank on its way under the menu another piece is drawn in
// each frame. Two pieces of one picture: the same scale, their parts of it meet; where the whole of it would be tells the way.
// 0: they are not
static int cut_of_one(const fg_quad *o, const fg_quad *q, float s, float way[2]) {
  if (o->tint != q->tint) return 0;
  for (int k = 0; k < 2; k++) {
    float du = q->uv[3][k] - q->uv[0][k], dp = q->p[3][k] - q->p[0][k], eu = o->uv[3][k] - o->uv[0][k], ep = o->p[3][k] - o->p[0][k];
    if (fabsf(du) < 1e-5f || fabsf(eu) < 1e-5f || fabsf(dp) < 2 || fabsf(ep) < 2) return 0;
    float a = dp / du, b = ep / eu * s;
    if (fabsf(a / b - 1) > 0.01f) return 0;
    float lo = fmaxf(fminf(q->uv[0][k], q->uv[3][k]), fminf(o->uv[0][k], o->uv[3][k])), hi = fminf(fmaxf(q->uv[0][k], q->uv[3][k]), fmaxf(o->uv[0][k], o->uv[3][k]));
    if (hi - lo < fminf(fabsf(du), fabsf(eu)) * 0.02f) return 0;  // side by side at most: another picture
    way[k] = q->p[0][k] - q->uv[0][k] * a - s * (o->p[0][k] - o->uv[0][k] * ep / eu);
  }
  return 1;
}

#define CHUNK 256  // sprites one helper takes at a time
typedef struct {
  const fg_quads *last, *now;
  const fg_camera *cam;
  const int32_t *match;
  const uint8_t *used;
  int32_t *cut;     // of which in the last frame each is another piece, -1: of none
  const near_one *g;
  const uint32_t *start;
  candidate *c;     // CHUNK * TOP for each chunk
  uint32_t *many;   // how many of them
  float x0, y0, cell, reach;
  int nx, ny;
  uint32_t ng, left, budget;
} search_job;

// Who in the last frame each of these may have been
static void search(void *ctx, uint32_t chunk) {
  const search_job *j = ctx;
  const fg_quads *last = j->last, *now = j->now;
  const fg_camera *cam = j->cam;
  const uint8_t *used = j->used;
  const near_one *g = j->g;
  const uint32_t *start = j->start;
  float x0 = j->x0, y0 = j->y0, cell = j->cell, reach = j->reach;
  int nx = j->nx, ny = j->ny;
  uint32_t ng = j->ng, left = j->left, looks = 0, nc = 0;
  candidate *c = j->c + (size_t)chunk * CHUNK * TOP;
  for (uint32_t i = chunk * CHUNK, e = i + CHUNK < now->n ? i + CHUNK : now->n; i < e; i++) {
    if (j->match[i] >= 0) continue;
    const fg_quad *q = &now->q[i];
    if (left > CROWD && q->size < 12) continue;  // sparks and splinters by the thousand: they fly at the game's own rate
    j->cut[i] = -1;
    float ax, ay;
    if (q->size >= 12 && origin(q, &ax, &ay)) {
      float best = reach * reach;
      int cx0 = (int)floorf((q->cx - reach - x0) / cell) + 1, cx1 = (int)floorf((q->cx + reach - x0) / cell) + 1;
      int cy0 = (int)floorf((q->cy - reach - y0) / cell) + 1, cy1 = (int)floorf((q->cy + reach - y0) / cell) + 1;
      if (cx0 < 0) cx0 = 0;
      if (cy0 < 0) cy0 = 0;
      if (cx1 > nx - 1) cx1 = nx - 1;
      if (cy1 > ny - 1) cy1 = ny - 1;
      uint32_t kind = (uint32_t)(q->kind ^ q->kind >> 32), seen_ = 0;
      for (int ry = cy0; ry <= cy1 && cx0 <= cx1 && seen_ < 400; ry++) {
        uint32_t end = (uint32_t)(ry * nx + cx1 + 1), to = end < (uint32_t)(nx * ny) ? start[end + 1] : ng;
        for (uint32_t k = start[ry * nx + cx0 + 1]; k < to && seen_ < 400; k++, seen_++) {
          float way[2];
          if (fabsf(g[k].ax - ax) > reach || fabsf(g[k].ay - ay) > reach || g[k].kind != kind || g[k].tint != q->tint || g[k].size < 6 || !cut_of_one(&last->q[g[k].i], q, cam->s, way)) continue;
          float x = way[0] - cam->tx, y = way[1] - cam->ty, d = x * x + y * y;
          if (d < best) best = d, j->cut[i] = (int32_t)g[k].i;
        }
      }
      if (j->cut[i] >= 0) continue;
    }
    candidate top[TOP];
    int nt = 0;
    uint32_t kind = (uint32_t)(q->kind ^ q->kind >> 32), key = (uint32_t)(q->key ^ q->key >> 32);
#define TAKE(at_, cost_, eq_)                                                                          \
  do {                                                                                                 \
    uint32_t u = (uint32_t)((cost_) * 8);                                                              \
    candidate one = {(int32_t)(at_), (int32_t)i, (uint16_t)(u < COST_MAX ? u : COST_MAX - 1), (uint8_t)(eq_)}; \
    int at = nt;                                                                                       \
    while (at > 0 && top[at - 1].cost > one.cost) at--;                                                \
    if (at < TOP) {                                                                                    \
      if (nt < TOP) nt++;                                                                              \
      memmove(&top[at + 1], &top[at], (size_t)(nt - 1 - at) * sizeof *top);                            \
      top[at] = one;                                                                                   \
    }                                                                                                  \
  } while (0)
    int32_t far = q->area > 900 && once(&t_now, q->key) == (int32_t)i ? once(&t_last, q->key) : -1;
    if (far >= 0 && !used[far] && last->q[far].kind == q->kind) {  // there once: it may go a long way
      const fg_quad *o = &last->q[far];
      float d = hypotf(cam->s * o->cx + cam->tx + o->vx - q->cx, cam->s * o->cy + cam->ty + o->vy - q->cy);
      if (d < 200) TAKE(far, d, 1);
    }
    // a small one (sparks, splinters: ten thousand of them in a battle) is looked for near by only
    float mine = q->size * 1.5f < 6 ? 6 : q->size * 1.5f > reach ? reach : q->size * 1.5f;
    int gx0 = (int)floorf((q->cx - mine - x0) / cell) + 1, gx1 = (int)floorf((q->cx + mine - x0) / cell) + 1;
    int gy0 = (int)floorf((q->cy - mine - y0) / cell) + 1, gy1 = (int)floorf((q->cy + mine - y0) / cell) + 1;
    if (gx0 < 0) gx0 = 0;
    if (gy0 < 0) gy0 = 0;
    if (gx1 > nx - 1) gx1 = nx - 1;
    if (gy1 > ny - 1) gy1 = ny - 1;
    float limit = mine;
    for (int ry = gy0; ry <= gy1 && gx0 <= gx1 && looks < j->budget; ry++) {
      uint32_t from = start[ry * nx + gx0 + 1], end = (uint32_t)(ry * nx + gx1 + 1);  // the cell after the last
      uint32_t to = end < (uint32_t)(nx * ny) ? start[end + 1] : ng;
      looks += to - from;
      for (uint32_t k = from; k < to; k++) {
        const near_one *o = &g[k];
        float x = o->x - q->cx, y = o->y - q->cy, dd = x * x + y * y;
        if (dd >= limit * limit || o->kind != kind || used[o->i]) continue;
        float d = sqrtf(dd), cost = d;
        int eq = o->key == key;
        if (!eq) {
          float ra = o->size > 0.1f && q->size > 0.1f ? fabsf(q->size / o->size - 1) : 9;
          if (ra > 0.45f) continue;
          uint32_t order = i > o->i ? i - o->i : o->i - i;
          cost += mine * 0.18f + ra * 20 + (o->tint != q->tint ? 6 : 0) + (float)(order < 1000 ? order : 1000) * 0.01f;
        }
        TAKE(o->i, cost, eq);
        if (nt == TOP && top[TOP - 1].cost / 8.0f < limit) limit = top[TOP - 1].cost / 8.0f + 0.13f;  // farther ones cannot be better
      }
    }
    memcpy(c + nc, top, (size_t)nt * sizeof *top);
    nc += (uint32_t)nt;
  }
  j->many[chunk] = nc;
}

// The bars over things: alike pieces side by side, one after another. A thing that goes as far as one piece is wide would have each
// taken for the next one (a spidertron's bar lost its first, 0.509). Whole bars are paired, by the way of all their pieces.
typedef struct {
  uint32_t from, n;
  float x, y;
} bar;
#define BARS 512
static uint32_t bars_of(const fg_quads *l, bar *b) {
  uint32_t n = 0;
  for (uint32_t i = 0; i < l->n && n < BARS; i++) {
    const fg_quad *q = &l->q[i];
    if (!q->bar) continue;
    uint32_t e = i + 1;
    while (e < l->n && l->q[e].bar && fabsf(l->q[e].cy - q->cy) < 0.6f && fabsf(l->q[e].size - q->size) < 0.3f &&
           fabsf(l->q[e].cx - l->q[e - 1].cx) < q->size * 1.6f && l->q[e].cx > l->q[e - 1].cx) e++;
    b[n++] = (bar){i, e - i, (q->cx + l->q[e - 1].cx) * 0.5f, q->cy};
    i = e - 1;
  }
  return n;
}
static void pair_bars(const fg_quads *last, fg_quads *now, const fg_camera *cam, int32_t *match, uint8_t *same, uint8_t *used) {
  static bar a[BARS], b[BARS];
  uint32_t nb = bars_of(now, b), na = nb ? bars_of(last, a) : 0;
  for (uint32_t i = 0; i < nb; i++) {
    int best = -1;
    float least = 100 * 100;
    for (uint32_t k = 0; k < na; k++) {
      if (a[k].n != b[i].n) continue;
      // it goes with the world or with the screen (its thing is followed)
      float x = b[i].x - a[k].x, y = b[i].y - a[k].y, wx = b[i].x - (cam->s * a[k].x + cam->tx), wy = b[i].y - (cam->s * a[k].y + cam->ty);
      float d = fminf(x * x + y * y, wx * wx + wy * wy);
      if (d < least) least = d, best = (int)k;
    }
    if (best < 0) continue;
    for (uint32_t z = 0; z < b[i].n; z++) {
      fg_quad *q = &now->q[b[i].from + z];
      const fg_quad *o = &last->q[a[best].from + z];
      match[b[i].from + z] = (int32_t)(a[best].from + z);
      same[b[i].from + z] = 1;
      used[a[best].from + z] = 1;
      q->vx = q->cx - (cam->s * o->cx + cam->tx), q->vy = q->cy - (cam->s * o->cy + cam->ty);
    }
    a[best].n = 0;
  }
}

void fg_pair(const fg_quads *last, fg_quads *now, const fg_camera *cam, int32_t *match, uint8_t *same) {
  memset(match, 0xff, now->n * sizeof *match);
  memset(same, 0, now->n);
  if (!last->n || !now->n) return;
  int32_t *next = malloc(last->n * sizeof *next);
  uint8_t *used = calloc(last->n, 1);
  uint32_t *rest = malloc(now->n * sizeof *rest), nrest = 0;
  if (!next || !used || !rest) {
    free(next), free(used), free(rest);
    return;
  }
  // Most of it stands still in the world and is drawn in the same order each time: the same picture just where the camera
  // leaves it, and the next one after the one before. No table is asked for those.
#define STILL_HERE(o, q) \
  (!used[(o) - last->q] && (o)->key == (q)->key && fabsf(cam->s * (o)->cx + cam->tx - (q)->cx) <= 0.3f && fabsf(cam->s * (o)->cy + cam->ty - (q)->cy) <= 0.3f)
  pair_bars(last, now, cam, match, same, used);
  float sum = 0;  // of their sizes
  uint32_t at = 0;
  for (uint32_t i = 0; i < now->n; i++) {
    const fg_quad *q = &now->q[i];
    sum += q->size < 64 ? q->size : 64;
    if (match[i] >= 0) continue;
    uint32_t e = at + 6 < last->n ? at + 6 : last->n;
    for (uint32_t a = at; a < e; a++)
      if (STILL_HERE(&last->q[a], q)) {
        match[i] = (int32_t)a;
        same[i] = 2;
        used[a] = 1;
        at = a + 1;
        break;
      }
    if (match[i] < 0) rest[nrest++] = i;
  }
  // how far a thing may go: about its own size, by the usual size on the screen (it follows the zoom)
  float mean = sum / (float)now->n;
  float reach = mean < 12 ? 12 : mean > 40 ? 40 : mean, cell = reach / 2;
  // the others of them, wherever they are in the list
  enum { STILL = 1 << 15 };
  static int32_t still[STILL];
#define PLACE(key, x, y) \
  ((uint32_t)(((key) ^ (uint64_t)((uint32_t)(int)floorf((x) + 0.37f) * 73856093u ^ (uint32_t)(int)floorf((y) + 0.37f) * 19349663u)) * 0x9e3779b97f4a7c15ull >> 40) & (STILL - 1))
  if (nrest) {
    memset(still, 0xff, sizeof still);
    for (uint32_t i = last->n; i-- > 0;) {
      if (used[i]) continue;
      uint32_t h = PLACE(last->q[i].key, cam->s * last->q[i].cx + cam->tx, cam->s * last->q[i].cy + cam->ty);
      next[i] = still[h];
      still[h] = (int32_t)i;
    }
    uint32_t n = 0;
    int big = 0;
    for (uint32_t k = 0; k < nrest; k++) {
      uint32_t i = rest[k];
      const fg_quad *q = &now->q[i];
      for (int32_t a = still[PLACE(q->key, q->cx, q->cy)]; a >= 0; a = next[a]) {
        if (!STILL_HERE(&last->q[a], q)) continue;
        match[i] = a;
        same[i] = 2;
        used[a] = 1;
        break;
      }
      if (match[i] < 0) rest[n++] = i, big |= q->area > 900;
    }
    nrest = n;
    if (big && !tables(last, now, 900)) nrest = 0;
  }
  candidate *c = malloc((size_t)now->n * TOP * sizeof *c), *sorted = malloc((size_t)now->n * TOP * sizeof *c);
  int32_t *cut = malloc(now->n * sizeof *cut);
  if (cut) memset(cut, 0xff, now->n * sizeof *cut);
  if (nrest && c && sorted && cut) {
    // the rest of the last frame where it would be by now, going on as it did, cell by cell in one row in memory
    float x0 = 1e9f, y0 = 1e9f, x1 = -1e9f, y1 = -1e9f;
    uint32_t left = 0;
    for (uint32_t i = 0; i < now->n; i++) {
      if (match[i] >= 0) continue;
      const fg_quad *q = &now->q[i];
      if (q->cx < x0) x0 = q->cx;
      if (q->cx > x1) x1 = q->cx;
      if (q->cy < y0) y0 = q->cy;
      if (q->cy > y1) y1 = q->cy;
      left++;
    }
    int nx = left ? (int)((x1 - x0) / cell) + 3 : 0, ny = left ? (int)((y1 - y0) / cell) + 3 : 0;
    if (nx > 2048) nx = 2048;
    if (ny > 2048) ny = 2048;
    near_one *g = left ? malloc((last->n + 1) * sizeof *g) : NULL, *tmp = left ? malloc((last->n + 1) * sizeof *g) : NULL;
    uint32_t *start = left ? calloc((size_t)nx * (size_t)ny + 2, sizeof *start) : NULL, *cells = left ? malloc((last->n + 1) * sizeof *cells) : NULL;
    size_t nc = 0;
    if (g && tmp && start && cells) {
      uint32_t ng = 0;
      for (uint32_t i = 0; i < last->n; i++) {
        const fg_quad *o = &last->q[i];
        if (used[i] || (left > CROWD && o->size * cam->s < 8)) continue;
        float x = cam->s * o->cx + cam->tx + o->vx, y = cam->s * o->cy + cam->ty + o->vy;
        int gx = (int)floorf((x - x0) / cell) + 1, gy = (int)floorf((y - y0) / cell) + 1;
        if (gx < 0 || gy < 0 || gx >= nx || gy >= ny) continue;
        float ax = 1e9f, ay = 1e9f;
        if (o->size >= 6 && origin(o, &ax, &ay)) ax = cam->s * ax + cam->tx, ay = cam->s * ay + cam->ty;
        tmp[ng] = (near_one){x, y, (uint32_t)(o->kind ^ o->kind >> 32), (uint32_t)(o->key ^ o->key >> 32), i, o->tint, o->size * cam->s, ax, ay};
        cells[ng] = (uint32_t)(gy * nx + gx);
        start[cells[ng++] + 1]++;
      }
      for (int i = 0; i < nx * ny; i++) start[i + 1] += start[i];
      for (uint32_t i = ng; i-- > 0;) g[--start[cells[i] + 1]] = tmp[i];  // start[k + 1]: now where cell k begins
      for (uint32_t i = 1; i < now->n; i++) {
        if (match[i] >= 0) continue;
        const fg_quad *q = &now->q[i];
        // The game draws a crowd (smoke, fire) in the same order each time: after the one before, the next one, if it fits
        if (match[i - 1] >= 0) {
          int found = 0;
          for (uint32_t a = (uint32_t)match[i - 1] + 1, e = a + 4 < last->n ? a + 4 : last->n; a < e && !found; a++) {
            const fg_quad *o = &last->q[a];
            if (used[a] || o->kind != q->kind) continue;
            float x = cam->s * o->cx + cam->tx + o->vx - q->cx, y = cam->s * o->cy + cam->ty + o->vy - q->cy, r = reach * NEXT_REACH;
            if (x * x + y * y >= r * r || fabsf(q->size - o->size * cam->s) > 0.12f * q->size + 0.5f) continue;
            match[i] = (int32_t)a;
            same[i] = o->key == q->key;
            used[a] = 1;
            found = 1;
          }
        }
      }
      uint32_t chunks = (now->n + CHUNK - 1) / CHUNK, *many = calloc(chunks, sizeof *many);
      if (many) {
        search_job j = {last, now, cam, match, used, cut, g, start, c, many, x0, y0, cell, reach, nx, ny, ng, left, LOOKS / chunks * 4 + 2000};
        fg_parallel(search, &j, chunks);
        for (uint32_t k = 0; k < chunks; k++) memmove(c + nc, c + (size_t)k * CHUNK * TOP, many[k] * sizeof *c), nc += many[k];
      }
      free(many);
    }
    free(g);
    free(tmp);
    free(start);
    free(cells);
    // the cheapest first (counting sort)
    static uint32_t count[COST_MAX + 1];
    memset(count, 0, sizeof count);
    for (size_t i = 0; i < nc; i++) count[c[i].cost + 1]++;
    for (int i = 0; i < COST_MAX; i++) count[i + 1] += count[i];
    for (size_t i = 0; i < nc; i++) sorted[count[c[i].cost]++] = c[i];
    for (size_t i = 0; i < nc; i++) {
      candidate *x = &sorted[i];
      if (match[x->now] >= 0 || used[x->last]) continue;
      match[x->now] = x->last;
      same[x->now] = x->same;
      used[x->last] = 1;
    }
  }
  for (uint32_t z = 0; z < nrest; z++) {
    uint32_t i = rest[z];
    fg_quad *q = &now->q[i];
    float way[2];
    if (match[i] < 0 && cut && cut[i] >= 0 && cut_of_one(&last->q[cut[i]], q, cam->s, way)) {  // two may be of one
      match[i] = cut[i];
      q->vx = way[0] - cam->tx, q->vy = way[1] - cam->ty;
      cut[i] = -2;  // known exactly
      continue;
    }
    if (match[i] < 0) continue;
    const fg_quad *o = &last->q[match[i]];
    q->vx = q->cx - (cam->s * o->cx + cam->tx);
    q->vy = q->cy - (cam->s * o->cy + cam->ty);
    // each phase of an animation is cut to its own size: its centre jumps about, the thing itself goes evenly
    if (same[i]) continue;
    q->age = o->age < 7 ? o->age + 1 : 7;
    float w = o->age ? 1.0f / (float)q->age : o->vx != 0 || o->vy != 0 ? 0.5f : 1;
    q->vx = o->vx + (q->vx - o->vx) * w;
    q->vy = o->vy + (q->vy - o->vy) * w;
  }
  // The parts of one thing are drawn one after another (a tank: its tracks, its body, its colour): one whose picture changed
  // goes with the one it lies on whose way is known
  if (cut)
    for (uint32_t z = 0; z < nrest; z++) {
      uint32_t i = rest[z];
      fg_quad *q = &now->q[i];
      if (same[i] || cut[i] == -2 || q->size < 20) continue;
      for (int k = 1; k <= 6; k++) {  // the next, the one before, ...
        int64_t j = (int64_t)i + (k & 1 ? (k + 1) / 2 : -k / 2);
        if (j < 0 || j >= now->n || !(same[j] || cut[j] == -2)) continue;
        const fg_quad *o = &now->q[j];
        float r = 0.45f * (q->size > o->size ? q->size : o->size);
        if (o->size < q->size * 0.4f || fabsf(o->vx) + fabsf(o->vy) < 1 || fabsf(o->cx - q->cx) > r || fabsf(o->cy - q->cy) > r) continue;
        if (fabsf(o->vx - q->vx) > q->size * 0.5f || fabsf(o->vy - q->vy) > q->size * 0.5f) continue;
        q->vx = o->vx, q->vy = o->vy;
        break;
      }
    }
  free(next);
  free(c);
  free(sorted);
  free(used);
  free(cut);
  // pictures met for the first time, for fg_phase
  for (uint32_t z = 0; z < nrest; z++) fg_learn(&now->q[rest[z]], 1);
  free(rest);
}

void fg_middle(const fg_quads *last, const fg_quads *now, const fg_camera *cam, const int32_t *match, const uint8_t *same,
               uint32_t i, float out[4][2]) {
  const fg_quad *q = &now->q[i];
  float fx = cam->s == 1 ? cam->hx - cam->tx * 0.5f : 0, fy = cam->s == 1 ? cam->hy - cam->ty * 0.5f : 0;
  // What stands still is drawn just where it stands: moved by a part of a pixel its fine lines are sharp in one frame and
  // soft in the next (the pumpjacks flickered, 0.496: the centre of their picture goes about with its phases)
  float still = match[i] >= 0 && same[i] ? 0.3f : 1.0f;  // same 2: known to
  if (cam->s == 1 && match[i] >= 0 && fabsf(q->vx) < still && fabsf(q->vy) < still) {
    for (int k = 0; k < 4; k++) out[k][0] = q->p[k][0] - cam->tx + cam->hx, out[k][1] = q->p[k][1] - cam->ty + cam->hy;
    return;
  }
  if (match[i] >= 0 && same[i]) {
    const fg_quad *o = &last->q[match[i]];
    for (int k = 0; k < 4; k++) {
      out[k][0] = (o->p[k][0] + q->p[k][0]) * 0.5f + fx;
      out[k][1] = (o->p[k][1] + q->p[k][1]) * 0.5f + fy;
    }
    return;
  }
  // another picture, or none before: this frame's shape, on its way (or standing in the world)
  float ox = (q->cx - q->vx - cam->tx) / cam->s, oy = (q->cy - q->vy - cam->ty) / cam->s;
  float mx = (ox + q->cx) * 0.5f + fx, my = (oy + q->cy) * 0.5f + fy, g = match[i] >= 0 ? 1 : (1 + 1 / cam->s) * 0.5f;
  for (int k = 0; k < 4; k++) {
    out[k][0] = mx + (q->p[k][0] - q->cx) * g;
    out[k][1] = my + (q->p[k][1] - q->cy) * g;
  }
}

// ---------------------------------------------------------------- phases of an animation
// The rectangles of the atlases that were drawn once, exactly: a table of 64-bit names. (Bits by a hash took one in a hundred
// for seen that never was: belts lost pieces for a frame, 0.496.)
#define SEEN (1u << 18)
static uint64_t seen[SEEN];
static uint32_t nseen;

static uint64_t rect(uint64_t kind, const float uv[4][2]) {
  int32_t r[4] = {(int32_t)lrintf(uv[0][0] * 65536), (int32_t)lrintf(uv[0][1] * 65536), (int32_t)lrintf(uv[3][0] * 65536),
                  (int32_t)lrintf(uv[3][1] * 65536)};
  return fg_hash(kind, r, sizeof r) | 1;  // 0: a free place
}

static int look(uint64_t name, int add) {
  for (uint32_t h = (uint32_t)(name >> 20) & (SEEN - 1), n = 0; n < 64; n++, h = (h + 1) & (SEEN - 1)) {
    uint64_t at = __atomic_load_n(&seen[h], __ATOMIC_RELAXED);
    if (at == name) return 1;
    if (at) continue;
    if (!add) return 0;
    if (__atomic_compare_exchange_n(&seen[h], &at, name, 0, __ATOMIC_RELAXED, __ATOMIC_RELAXED)) return __atomic_fetch_add(&nseen, 1, __ATOMIC_RELAXED), 1;
    if (at == name) return 1;
  }
  return 0;
}

void fg_learn(const fg_quad *q, uint32_t n) {
  if (__atomic_load_n(&nseen, __ATOMIC_RELAXED) > SEEN / 4 * 3) return;  // full (hours of play in all worlds): it knows enough
  for (uint32_t i = 0; i < n; i++) look(rect(q[i].kind, q[i].uv), 1);
}

int fg_phase(const fg_quad *last, const fg_quad *now, float uv[4][2]) {
  float w = now->uv[3][0] - now->uv[0][0], h = now->uv[3][1] - now->uv[0][1];
  if (w == 0 || h == 0 || fabsf(last->uv[3][0] - last->uv[0][0] - w) > 1e-5f || fabsf(last->uv[3][1] - last->uv[0][1] - h) > 1e-5f) return 0;
  // a few phases on in the same row: a wider step is the end of the sheet to its beginning, half way is quite another pose
  float dx = now->uv[0][0] - last->uv[0][0], dy = now->uv[0][1] - last->uv[0][1];
  if (fabsf(dy) > 1e-6f || fabsf(dx) > 5.2f * fabsf(w)) return 0;
  for (int c = 0; c < 4; c++)
    for (int k = 0; k < 2; k++) uv[c][k] = (last->uv[c][k] + now->uv[c][k]) * 0.5f;
  return look(rect(now->kind, uv), 0);
}
