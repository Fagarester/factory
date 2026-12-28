// Frame generation (FN_FRAMEGEN, the app's switch): between two frames of the game one more, drawn anew from the game's
// own draws with every sprite half way (nvk_pairs.c). Part of nvk_draw.c, included there once: it works on its state.
//
// A frame of the game (2.1): the ground (a kept picture, moved, with new strips) and the sprites into the scene, small pictures
// of their own on the way (shadows, lights, smoke), the light pass (game.frag), then the GUI over it, then the window. The draws are
// taken down with the memory they read (it stays until the GPU is done with the frame). At the swap: the finished picture is put
// by, the ground is laid from copies of both frames' ground, the draws run once more with the vertices between, the GUI as it is.
// The picture between is shown first, the game's half a frame later. What does not fit (another view, a copy in the middle of the
// scene, a readback) leaves the frame as it is.
#include <pthread.h>
#include <stdarg.h>
#include <stdatomic.h>

#include "nvk_pairs.h"

enum { FG_ARRAYS, FG_INDEXED, FG_INSTANCED, FG_CLEAR };
#define FG_UBOS 6
#define FG_MARGIN 160

typedef struct {
  uint8_t op, scene;  // scene: before the light pass, its sprites move
  bound b;
  uint32_t fbo;
  int vx, vy, vw, vh, sx, sy, sw, sh, scissor_on, mask[2];
  uint8_t nubo, ubo_at[FG_UBOS];
  vk_slice ubo[FG_UBOS];
  vk_slice vbo, ibo;
  uint32_t count, first, instances, base;
  float clear[4], depth;
  uint32_t what, stencil;
  uint32_t vlo, nverts, npieces;  // its vertices, how many pieces they were given to the reader in
  size_t at;                      // where they are (fg_verts, and the new ones)
} fg_rec;

typedef struct {
  fg_quads sprites;
  vk_image *ground[2];
  vk_image *world;       // the light kinds: the finished picture of the world
  int ok;                // whole: may be the last frame of a pair
  uint32_t w, h, scene;  // the scene's target
  int kept, at[2];       // where in the kept ground (it goes round) the screen begins; kept 0: the ground was drawn anew
  struct {
    nvk_pso *p;
    uint32_t n;
    float v[64], way[64];  // way: how each went on since the frame before (the clouds)
  } full[16];            // the numbers of the full-screen passes (clouds)
  int nfull;
  float eye[3];          // the corner of the screen on the map, the zoom, as the clouds are told; zoom 0: no clouds
} fg_frame;

static struct {
  int on;              // this frame is taken down
  int playing;
  const fg_rec *rec;   // while it plays: the uniform buffers it had
  int phase;           // 0 before the scene, 1 the ground, 2 the sprites, 3 after the light pass
  const char *broken;  // why this frame has none between
  uint64_t serial;     // vk_frame_serial at its start
  fg_rec *r;
  uint32_t n, cap;
  fg_frame f[3];
  uint32_t shown;      // the target the kept ground was last shown in: the scene
  int npu;             // kind 1 with a network that finds what moves (nvk_npu.h); 2: and two light ones beside its frame, four in all
  int kind;            // 0: the world is drawn anew; 1: its picture moved with the camera, 2: and through a map of ways (nvk_warp.h)
  uint32_t lit;        // the target of the light pass
  int four;            // kind 0 with two light ones beside it: a frame at a quarter, at three quarters
  int piecew, pieceg;  // then the scene ends before the copy of the world (piecew), the windows begin after it (pieceg)
  vk_image *between;   // the world of the frame half way
  vk_slice ways;       // its map of ways
  int cur, back;       // back: how many frames ago the last one is (1; the test 2)
  uint64_t made, asked;
  int at_swap;
  int twice, piece0, piece1;  // the scene and the windows over it are in command buffers of their own, those places: done again
  uint32_t kept[16], redrawn[16];  // targets that are kept from frame to frame; drawn whole in each
  int nkept, nredrawn;
  int started;         // the reader is at the frame between already
  fg_camera cam;
  vk_slice mid;        // its vertices
  double ms_draw;
  const char *test;    // NVK_FG_TEST=<path prefix>,<first tick>,<n>
} fg = {.back = 1};

static double ms_now(void);
static void fg_reader_begin(fg_frame *f);
static void fg_reader_give(fg_frame *f, fg_rec *r);
static int fg_start(void);
static int fg_twice_on(void);
static int fg_is_known(uint32_t fbo);
static void fg_quick_draw(fg_frame *f, const nvk_pso *p, void *vbo, void *ibo, uint32_t count, uint32_t first);
static void fg_cut(const fg_rec *r);
static void fg_world(void);
static void fg_world_four(void);
static void fg_reader_make(void);
static void fg_reader_numbers(fg_frame *f, const nvk_pso *p);
static void copy_image(vk_image *src, int sx, int sy, uint32_t sz, vk_image *dst, int dx, int dy, int dz, uint32_t w,
                       uint32_t h, int blit_filter);

// The log, and <FN_PROF_DIR>/framegen.txt of this start (the app has the log off mostly)
__attribute__((format(printf, 1, 2))) static void fg_note(const char *fmt, ...) {
  char line[400], path[512];
  va_list a;
  va_start(a, fmt);
  vsnprintf(line, sizeof line, fmt, a);
  va_end(a);
  nvk_log("frame generation: %s", line);
  const char *d = getenv("FN_PROF_DIR");
  static int lines;
  if (!d || lines > 2500) return;
  snprintf(path, sizeof path, "%s/framegen.txt", d);
  FILE *f = fopen(path, lines++ ? "a" : "w");
  if (!f) return;
  time_t now = time(NULL);
  struct tm tm;
  localtime_r(&now, &tm);
  fprintf(f, "%02d:%02d:%02d %s\n", tm.tm_hour, tm.tm_min, tm.tm_sec, line);
  fclose(f);
}

static void fg_break(const char *why) {
  if (fg.on && !fg.playing && !fg.broken) fg.broken = why;
}

static int ends_with(const char *s, const char *what) {
  const char *slash = strrchr(s, '/');
  return !strncmp(slash ? slash + 1 : s, what, strlen(what));
}

enum { FG_IS_TILES = 1, FG_IS_SPRITE = 2, FG_IS_WHOLE = 4, FG_IS_LIGHT = 8, FG_IS_CLOUDS = 16, FG_IS_PLACED = 32, FG_IS_BLUR = 64 };
static unsigned fg_kind_of(const nvk_pso *p) {
  unsigned k = (ends_with(p->vs, "tiles") ? FG_IS_TILES : 0) | (ends_with(p->vs, "sprite.vert") ? FG_IS_SPRITE : 0) |
               (ends_with(p->vs, "pass-through") ? FG_IS_WHOLE : 0) | (ends_with(p->fs, "game") ? FG_IS_LIGHT : 0) |
               (ends_with(p->fs, "clouds") ? FG_IS_CLOUDS : 0) | (ends_with(p->vs, "blur") ? FG_IS_BLUR : 0);
  // the first attribute is a place on the screen
  if (p->nattr >= 1 && p->attr[0].offset == 0 && !p->instanced && p->stride >= 8 &&
      (p->attr[0].format == VK_FORMAT_R32G32_SFLOAT || p->attr[0].format == VK_FORMAT_R32G32B32_SFLOAT) && !(k & (FG_IS_WHOLE | FG_IS_BLUR)))
    k |= FG_IS_PLACED;
  return k;
}

static fg_rec *fg_add(int op) {
  if (fg.n == fg.cap) {
    uint32_t cap = fg.cap ? fg.cap * 2 : 2048;
    fg_rec *r = realloc(fg.r, cap * sizeof *r);
    if (!r) return fg_break("no memory"), NULL;
    fg.r = r;
    fg.cap = cap;
  }
  fg_rec *r = &fg.r[fg.n++];
  r->op = (uint8_t)op;
  r->scene = fg.phase == 2;
  r->fbo = S.fbo;
  r->nverts = r->npieces = 0;
  return r;
}

// The ground is whole: a copy of it for the frames between this one and its neighbours
static void fg_ground(void) {
  fg_frame *f = &fg.f[fg.cur];
  nvk_targets t;
  nvk_targets_of(f->scene, &t);
  for (int i = 0; i < 2; i++) {
    vk_image *c = i < t.ncolor ? t.color[i] : NULL, *g = f->ground[i];
    if (g && (!c || g->w != c->w || g->h != c->h || g->format != c->format)) {
      vk_image_destroy(g);
      g = f->ground[i] = NULL;
    }
    if (!c) continue;
    if (!g) g = f->ground[i] = vk_image_create(c->format, VK_IMAGE_VIEW_TYPE_2D, c->w, c->h, 1, 1, 1);
    copy_image(c, 0, 0, 0, g, 0, 0, 0, c->w, c->h, 0);
  }
}

// The first draw of a frame shows the kept ground, a picture of the screen's size that goes round: a corner of the screen is
// at another place of it in each frame. How far that place moves is how far the camera did, to the pixel (checked on 90
// frames against the sprites, 2026-12-25). 0: it cannot be read.
static int fg_ground_at(const nvk_pso *p, void *vbo, uint32_t first, uint32_t count, uint32_t w, uint32_t h, int at[2]) {
  nvk_buf *b = vbo ? nvk_buf_get(F32(vbo, VB_NAME)) : NULL;
  uint32_t from = first / 6 * 4, n = count / 6 * 4;
  if (!b || !b->cur.ptr || !n || p->nattr < 2 || p->attr[1].format != VK_FORMAT_R32G32_SFLOAT || (size_t)(from + n) * p->stride > b->cur.size) return 0;
  for (uint32_t i = 0; i < n; i += 4) {
    float xy[2], uv[2];
    memcpy(xy, b->cur.ptr + (size_t)(from + i) * p->stride, 8);
    memcpy(uv, b->cur.ptr + (size_t)(from + i) * p->stride + p->attr[1].offset, 8);
    int o[2] = {(int)lrintf(uv[0] * (float)w - xy[0]) % (int)w, (int)lrintf(uv[1] * (float)h - xy[1]) % (int)h};
    if (o[0] < 0) o[0] += (int)w;
    if (o[1] < 0) o[1] += (int)h;
    if (i && (o[0] != at[0] || o[1] != at[1])) return 0;
    at[0] = o[0], at[1] = o[1];
  }
  return 1;
}

static int fg_camera_of_ground(const fg_frame *last, const fg_frame *now, fg_camera *cam) {
  if (!now->kept || last->at[0] < 0) return 0;  // drawn anew: where it is now has nothing to do with where it was
  int d[2], size[2] = {(int)now->w, (int)now->h};
  for (int i = 0; i < 2; i++) {
    d[i] = (last->at[i] - now->at[i]) % size[i];
    if (d[i] > size[i] / 2) d[i] -= size[i];
    if (d[i] < -size[i] / 2) d[i] += size[i];
  }
  *cam = (fg_camera){.s = 1, .tx = (float)d[0], .ty = (float)d[1], .hx = floorf((float)d[0] / 2), .hy = floorf((float)d[1] / 2)};
  return 1;
}

// The kept ground takes in what has just come into sight: the scene as it is, put into a picture of its size that is kept
static int fg_ground_kept(const fg_frame *f, const nvk_pso *p) {
  if (!S.fbo || S.fbo == f->scene || !(p->is & (FG_IS_SPRITE | FG_IS_WHOLE)) || p->blend.blendEnable || fg_is_known(S.fbo)) return 0;
  nvk_targets t;
  nvk_targets_of(S.fbo, &t);
  if (!t.ncolor || t.w != f->w || t.h != f->h) return 0;
  if (p->is & FG_IS_SPRITE) return 1;
  // Drawn anew it is put there whole, after the water and the tiles that come over it. Taken for the scene, those tiles were moved half
  // way one by one, and done twice the kept ground had the gaps between them till it was drawn anew again (black lines, to 0.542)
  nvk_targets_of(f->scene, &t);
  for (int i = 0; i < p->nbind; i++)
    if (p->slot[i] >= 0 && p->prog->sp.res[p->slot[i]].kind == FNVK_RES_SAMPLER) {
      nvk_tex *x = nvk_tex_get(B.tex[i]);
      if (x && t.ncolor && x->img == t.color[0]) return 1;
    }
  return 0;
}

// What was drawn since the ground (grass, stones, cliffs on new land) is in the kept ground now, so it is the ground too: begun
// again from here
static void fg_ground_again(void) {
  for (uint32_t i = 0; i < fg.n; i++)
    if (fg.r[i].scene) fg.r[i].scene = 0, fg.r[i].npieces = 0;
  fg.phase = 1;
  fg.nredrawn = 0;
  vk_cmd_twice = 0;
}

// Before a draw of the game
static void fg_draw(int op, void *vbo, void *ibo, uint32_t count, uint32_t first, uint32_t instances, uint32_t base) {
  nvk_pso *p = B.p;
  if (!fg.on || fg.playing || fg.broken || !p) return;
  fg_frame *f = &fg.f[fg.cur];
  if (!fg.n && !fg.phase) fg.serial = vk_frame_serial;
  if (!fg.phase) {
    uint32_t w, h;
    fnvk_window_size(&w, &h);
    nvk_targets t;
    // the kept ground comes first, or all of it anew
    if (!S.fbo || !((p->is & FG_IS_TILES) || (!p->blend.blendEnable && (p->is & FG_IS_SPRITE)))) return;
    nvk_targets_of(S.fbo, &t);
    if (!t.ncolor || t.w != w || t.h != h) return;
    // tiles of water go into a picture of their own first, of the same size: the scene is where the kept ground is shown
    if (p->is & FG_IS_SPRITE) fg.shown = S.fbo;
    else if (fg.shown && S.fbo != fg.shown) {
      nvk_targets_of(fg.shown, &t);
      if (t.ncolor && t.w == w && t.h == h) return;
      fg.shown = 0;
      nvk_targets_of(S.fbo, &t);
    }
    fg.phase = 1;
    f->scene = S.fbo;
    f->w = t.w;
    f->h = t.h;
    f->at[0] = f->at[1] = 0;  // the ground drawn anew begins at its corner
    f->kept = (p->is & FG_IS_SPRITE) && op == FG_INDEXED && fg_ground_at(p, vbo, first, count, t.w, t.h, f->at);
    // the frame after the one drawn anew has it as a copy, moved: where is not told
    if (!f->kept && ((p->is & FG_IS_SPRITE) || !fg.f[(fg.cur + 2) % 3].kept)) f->at[0] = -1;
    return;
  }
  if (fg.phase == 2 && fg_ground_kept(f, p)) fg_ground_again();
  if (fg.phase == 1) {
    if ((S.fbo == f->scene && (p->is & FG_IS_TILES)) || fg_ground_kept(f, p)) return;
    if (!fg.kind) fg_ground();
    fg.phase = 2;
    fg.twice = fg_twice_on();
    fg.piece0 = fg.piece1 = fg.piecew = fg.pieceg = -1;
    fg.nkept = fg.nredrawn = 0;
    if (fg.kind != 1) fg_reader_begin(f);
    else fg_reader_make(), f->sprites.n = f->nfull = 0, f->eye[2] = 0;  // nothing is asked of the sprites
  }
  if (fg.phase == 2 && (p->is & FG_IS_LIGHT)) {
    fg.phase = 3;
    fg.lit = S.fbo;
    fg_start();  // while the game is at its windows
    if (fg.kind) return;
  }
  if (fg.kind) {
    if (fg.phase == 2) {
      if (!(p->is & FG_IS_PLACED)) fg_reader_numbers(f, p);
      else if (fg.kind == 2 && op == FG_INDEXED) fg_quick_draw(f, p, vbo, ibo, count, first);
      return;
    }
    if (fg.piece0 < 0) fg_world();  // the first of the windows over it
    if (S.fbo && fg.piece1 < 0) return;
    if (S.fbo) return fg_break("more after the window");
    if (fg.piece1 < 0) {
      nvk_end_pass();
      vk_cmd_twice = 0;
      if ((fg.piece1 = vk_cmd_cut()) < 0) return fg_break("no command buffer");
      vk_submit_part();
      vk_images_keep(0);
    }
  }
  if (fg.four && fg.phase == 3 && !(p->is & FG_IS_LIGHT) && fg.piece0 >= 0 && fg.piecew < 0) fg_world_four();
  // Done twice as it is recorded, of a sprite draw only its vertices are asked: where they are goes to the reader and the copies.
  // (All that a draw needs is a kilobyte; for 6000 of them the game's own thread took 8 ms more.)
  if (fg.twice && fg.phase == 2 && op == FG_INDEXED && (p->is & FG_IS_PLACED) && fg.piece0 >= 0 && fg_is_known(S.fbo)) {
    fg_quick_draw(f, p, vbo, ibo, count, first);
    return;
  }
  if (fg.twice && fg.phase == 3 && S.fbo && fg.piece1 < 0 && fg.piece0 >= 0 && fg_is_known(S.fbo)) return;  // the windows: as they are
  fg_rec *r = fg_add(op);
  if (!r) return;
  r->b = B;
  r->vx = S.vx, r->vy = S.vy, r->vw = S.vw, r->vh = S.vh;
  r->sx = S.sx, r->sy = S.sy, r->sw = S.sw, r->sh = S.sh;
  r->scissor_on = S.scissor_on;
  r->mask[0] = S.mask[0], r->mask[1] = S.mask[1];
  r->nubo = 0;
  for (int i = 0; i < p->nbind; i++) {
    int k = p->slot[i];
    if (k < 0 || p->prog->sp.res[k].kind != FNVK_RES_UBO) continue;
    nvk_buf *b = nvk_buf_get(B.ubo[i]);
    if (!b || !b->cur.buf) continue;
    if (r->nubo == FG_UBOS) return fg_break("too many uniform blocks");
    r->ubo_at[r->nubo] = (uint8_t)i;
    r->ubo[r->nubo++] = b->cur;
  }
  nvk_buf *v = vbo ? nvk_buf_get(F32(vbo, VB_NAME)) : NULL, *x = ibo ? nvk_buf_get(F32(ibo, VB_NAME)) : NULL;
  memset(&r->vbo, 0, sizeof r->vbo);
  memset(&r->ibo, 0, sizeof r->ibo);
  if (v) r->vbo = v->cur;
  if (x) r->ibo = x->cur;
  r->count = count, r->first = first, r->instances = instances, r->base = base;
  if (fg.kind) return;
  if (r->scene) fg_reader_give(f, r);
  fg_cut(r);
}

static void fg_clear(uint32_t fbo, const float rgba[4], uint32_t what, float d, uint32_t s) {
  if (!fg.on || fg.playing || fg.broken) return;
  if (!fg.n && !fg.phase) fg.serial = vk_frame_serial;
  fg_rec *r = fg_add(FG_CLEAR);
  if (!r) return;
  r->fbo = fbo;
  memcpy(r->clear, rgba, sizeof r->clear);
  r->what = what;
  r->depth = d;
  r->stencil = s;
}

// ---------------------------------------------------------------- the sprites of a frame, read from its draws
// The quads' index buffers: 0 1 2, 2 1 3 and so on, one for all sprites. The range of vertices; 0: another kind of mesh
static struct {
  VkBuffer buf;
  VkDeviceSize off;
  uint32_t checked;  // that many of its indices are the usual quads
} known;
static int fg_range(const fg_rec *r, uint32_t *lo, uint32_t *n, int *quads) {
  if (r->op == FG_ARRAYS) {
    *lo = r->first;
    *n = r->count;
    *quads = 0;
    return 1;
  }
  if (r->op != FG_INDEXED || !r->ibo.ptr || !r->count) return 0;
  const uint32_t *ix = (const uint32_t *)r->ibo.ptr + r->first;
  uint32_t end = r->first + r->count;
  if (known.buf != r->ibo.buf || known.off != r->ibo.off) known.buf = r->ibo.buf, known.off = r->ibo.off, known.checked = 0;
  static const uint8_t usual[6] = {0, 1, 2, 2, 1, 3};
  const uint32_t *all = (const uint32_t *)r->ibo.ptr;
  while (known.checked < end && all[known.checked] == known.checked / 6 * 4 + usual[known.checked % 6]) known.checked++;
  if (known.checked >= end && r->first % 6 == 0 && r->count % 6 == 0) {
    *lo = r->first / 6 * 4;
    *n = r->count / 6 * 4;
    *quads = 1;
    return 1;
  }
  uint32_t a = ~0u, b = 0;
  for (uint32_t i = 0; i < r->count; i++) a = ix[i] < a ? ix[i] : a, b = ix[i] > b ? ix[i] : b;
  *lo = a;
  *n = b - a + 1;
  *quads = 0;
  if (r->count % 6 == 0 && a % 4 == 0 && *n % 4 == 0) {
    *quads = 1;
    for (uint32_t i = 0; i < r->count && *quads; i++) *quads = ix[i] / 4 == ix[i - i % 6] / 4;
  }
  return 1;
}

static int fg_positions(const nvk_pso *p) { return (p->is & FG_IS_PLACED) != 0; }

static int32_t *fg_at;     // where each quad of this frame is in its list of sprites; -1: far out of the screen, not in it
static uint32_t fg_nat, fg_at_cap;
static size_t fg_total;    // bytes of all its vertices
static uint8_t *fg_verts;  // a copy in usual memory: the mapped one is slow to read
static size_t fg_verts_cap;

static void fg_reader_wait(void);
static void fg_all_done(VkAccessFlags to, VkPipelineStageFlags at);
static vk_image *fg_lit(void);
#include "nvk_effects.h"
#include "nvk_warp.h"
static int fx_on;  // this frame's effects stay as they are
static uint32_t fx_quads;

// ---------------------------------------------------------------- the reader: a thread beside the game's
// It reads the sprites while the game still draws (each draw's vertices are whole when it is made), then finds the pairs and
// writes the vertices half way while the game's thread sends the draws once more. In a battle that was 10 ms of 25 after the
// game's own 13, one after another. The game's thread waits for it at the end of every frame.
#define PIECE 512  // quads
#define PIECES (1u << 16)
typedef struct {
  const nvk_pso *p;
  const uint8_t *from;  // the game's memory
  size_t at;            // in fg_verts, and in the new vertices
  uint32_t bytes, nquads, quad0;  // quad0: the first one's place in fg_at
  uint32_t seen, sprite0;         // of them in sight; the first one's place in the list
  uint64_t kind;
  const fx_atlas *fx;   // its atlas has effects
  uint8_t pips;         // its atlas has the pieces of the health bars
  uint8_t at_atlas;     // kind 2: warp_atlas_of; 254: not into the scene itself but the shadows or lights
  float k;              // the scene's pixels for one of its target's
} fg_piece;
typedef struct {
  VkBuffer buf;
  VkDeviceSize off;
  size_t at;
  uint32_t bytes;
} fg_place;
static fg_place *fg_places;  // of the quick draws' vertices
static uint32_t fg_nplaces, fg_places_cap;

static fg_piece fg_pieces[PIECES];
static uint32_t fg_npieces;  // the game's thread's count

static struct {
  pthread_mutex_t m;
  pthread_cond_t go, done;
  int made;            // 1: runs; -1: no thread, all is done in fg_reader_wait
  atomic_int asleep;
  _Alignas(64) atomic_uint posted;  // pieces to be read; read: those that are
  _Alignas(64) atomic_uint read;
  atomic_int job;      // the frame between is to be prepared
  atomic_int send;     // then the frame is to go to the GPU and the screen
  fg_frame *f;
  const fg_frame *last;
  fg_camera cam;
  uint8_t *to;
  size_t room;
  uint8_t *ways;
  size_t ways_room;
  uint32_t quads;      // so many are in the index buffer
  atomic_int failed;
} reader = {.m = PTHREAD_MUTEX_INITIALIZER, .go = PTHREAD_COND_INITIALIZER, .done = PTHREAD_COND_INITIALIZER};

// A piece copied, and which of its quads are in sight
static int fg_read_copy(const fg_frame *f, fg_piece *j) {
  if (j->at + j->bytes > fg_verts_cap) {
    size_t cap = (j->at + j->bytes) * 2;
    uint8_t *v = realloc(fg_verts, cap);
    if (!v) return 0;
    fg_verts = v;
    fg_verts_cap = cap;
  }
  if (j->quad0 + j->nquads > fg_at_cap) {
    uint32_t cap = (j->quad0 + j->nquads) * 2;
    int32_t *a = realloc(fg_at, cap * sizeof *a);
    if (!a) return 0;
    fg_at = a;
    fg_at_cap = cap;
  }
  uint8_t *v = fg_verts + j->at;
  uint32_t stride = j->p->stride;
  memcpy(v, j->from, j->bytes);
  j->seen = 0;
  float w = (float)f->w + FG_MARGIN, h = (float)f->h + FG_MARGIN;
  const nvk_pso *p = j->p;
  const fx_atlas *fx = j->fx && p->nattr > 1 && p->attr[1].format == VK_FORMAT_R32G32_SFLOAT ? j->fx : NULL;
  for (uint32_t q = 0; q < j->nquads; q++, v += 4 * stride) {
    if (fx) {
      float a[2], b[2];  // two corners across
      memcpy(a, v + p->attr[1].offset, 8);
      memcpy(b, v + 3 * stride + p->attr[1].offset, 8);
      if (fx_at(fx, (a[0] + b[0]) * 0.5f, (a[1] + b[1]) * 0.5f)) {  // no pair is looked for: with the world, as one out of sight
        fg_at[j->quad0 + q] = -1;
        fx_quads++;
        continue;
      }
    }
    // out of the screen, by more than what comes in between two frames: a third to two thirds of all
    float lo[2] = {1e9f, 1e9f}, hi[2] = {-1e9f, -1e9f}, xy[2];
    for (int c = 0; c < 4; c++) {
      memcpy(xy, v + (uint32_t)c * stride, 8);
      for (int d = 0; d < 2; d++) lo[d] = fminf(lo[d], xy[d] * j->k), hi[d] = fmaxf(hi[d], xy[d] * j->k);
    }
    int in = !(hi[0] < -FG_MARGIN || hi[1] < -FG_MARGIN || lo[0] > w || lo[1] > h);
    fg_at[j->quad0 + q] = in ? 0 : -1;
    j->seen += (uint32_t)in;
  }
  return 1;
}

static uint8_t *fg_at_atlas;  // of each sprite (kind 2)
static void fg_read_sprites(fg_frame *f, const fg_piece *j) {
  const nvk_pso *p = j->p;
  const uint8_t *v = fg_verts + j->at;
  size_t uv = p->nattr > 1 ? p->attr[1].offset : 0, uvn = p->nattr > 1 ? (p->nattr > 2 ? p->attr[2].offset : p->stride) - uv : 0;
  int atlas = p->nattr > 1 && p->attr[1].format == VK_FORMAT_R32G32_SFLOAT;
  uint32_t n = j->sprite0;
  for (uint32_t q = 0; q < j->nquads; q++, v += 4 * p->stride) {
    int32_t *at = &fg_at[j->quad0 + q];
    if (*at < 0) continue;
    *at = (int32_t)n;
    if (fg.kind == 2 || fg.four) fg_at_atlas[n] = j->at_atlas;  // the other kinds make no room there (after a change of kind)
    fg_quad *o = &f->sprites.q[n++];
    o->kind = o->key = j->kind;
    o->tint = o->age = 0;
    o->vx = o->vy = 0;
    if (p->nattr > 2) memcpy(&o->tint, v + p->attr[2].offset, 4);
    for (int c = 0; c < 4; c++) {
      const uint8_t *x = v + (uint32_t)c * p->stride;
      memcpy(o->p[c], x, 8);
      o->p[c][0] *= j->k;
      o->p[c][1] *= j->k;
      if (c != 2) o->key = fg_hash(o->key, x + uv, uvn);  // three corners tell the fourth
      if (atlas) memcpy(o->uv[c], x + uv, 8);
      else o->uv[c][0] = o->uv[c][1] = 0;
    }
    o->bar = j->pips && atlas && fx_is_pip((o->uv[0][0] + o->uv[3][0]) * 0.5f, (o->uv[0][1] + o->uv[3][1]) * 0.5f);
    fg_quad_done(o);
  }
}

static void fg_between_write(void);  // pairs and vertices, below

// With the NPU the sending waits for the GPU and for that: on a thread of its own, or the reader would be late for the next frame's
// sprites and the game's thread wait for it (a battle: 56 -> 32 frames a second, 2026-12-27). The game's thread waits only until the
// frame is taken: far zoomed out the sprites, the GPU and the NPU one after another are longer than a frame (60 -> 38).
static struct {
  pthread_mutex_t m;
  pthread_cond_t go, done;
  int made;
  atomic_int busy;
} sender = {.m = PTHREAD_MUTEX_INITIALIZER, .go = PTHREAD_COND_INITIALIZER, .done = PTHREAD_COND_INITIALIZER};

static void *fg_sender_main(void *arg) {
  (void)arg;
  pthread_mutex_lock(&sender.m);
  for (;;) {
    while (!atomic_load(&sender.busy)) pthread_cond_wait(&sender.go, &sender.m);
    pthread_mutex_unlock(&sender.m);
    fnvk_frame_taken_out();
    pthread_mutex_lock(&sender.m);
    atomic_store(&sender.busy, 0);
    pthread_cond_broadcast(&sender.done);
  }
  return NULL;
}

static int fg_sender_give(void) {
  if (!sender.made) {
    pthread_t t;
    sender.made = pthread_create(&t, NULL, fg_sender_main, NULL) ? -1 : 1;
    if (sender.made > 0) pthread_setname_np(t, "fnative-send"), pthread_detach(t);
  }
  if (sender.made < 0) return 0;
  if (atomic_load(&sender.busy)) vk_submit_early();  // the GPU gets this frame's world while the NPU has the one before
  pthread_mutex_lock(&sender.m);
  while (atomic_load(&sender.busy)) pthread_cond_wait(&sender.done, &sender.m);
  fnvk_frame_take();
  atomic_store(&sender.busy, 1);
  pthread_cond_signal(&sender.go);
  pthread_mutex_unlock(&sender.m);
  return 1;
}

static void fg_sender_wait(void) {
  if (!atomic_load(&sender.busy)) return;
  pthread_mutex_lock(&sender.m);
  while (atomic_load(&sender.busy)) pthread_cond_wait(&sender.done, &sender.m);
  pthread_mutex_unlock(&sender.m);
}

static int fg_reader_step(void) {  // 0: nothing to do now
  uint32_t n = atomic_load_explicit(&reader.read, memory_order_relaxed);
  if (n < atomic_load_explicit(&reader.posted, memory_order_acquire)) {
    fg_frame *f = reader.f;
    fg_piece *j = &fg_pieces[n];
    if (!atomic_load(&reader.failed)) {
      j->sprite0 = f->sprites.n;
      int ok = fg_read_copy(f, j) && fg_quads_room(&f->sprites, f->sprites.n + j->seen);
      static uint32_t cap;
      if (ok && (fg.kind == 2 || fg.four) && f->sprites.n + j->seen > cap) {
        uint8_t *a = realloc(fg_at_atlas, (f->sprites.n + j->seen) * 2);
        if (a) fg_at_atlas = a, cap = (f->sprites.n + j->seen) * 2;
        else ok = 0;
      }
      if (ok) {
        f->sprites.n += j->seen;
        fg_read_sprites(f, j);
      } else atomic_store(&reader.failed, 1);
    }
    atomic_store_explicit(&reader.read, n + 1, memory_order_release);
    return 1;
  }
  if (atomic_load(&reader.job)) {
    if (!atomic_load(&reader.failed)) fg_between_write();
    atomic_store(&reader.job, 0);
    return 1;
  }
  if (atomic_load(&reader.send)) {
    if (!fg.npu || !fg_sender_give()) fg_sender_wait(), fnvk_frame_out();
    atomic_store(&reader.send, 0);
    return 1;
  }
  return 0;
}

static int fg_reader_busy(void) { return atomic_load(&reader.read) != atomic_load(&reader.posted) || atomic_load(&reader.job) || atomic_load(&reader.send); }

static void *fg_reader_main(void *arg) {
  (void)arg;
  pthread_mutex_lock(&reader.m);
  for (;;) {
    while (!fg_reader_busy()) {
      pthread_cond_broadcast(&reader.done);
      atomic_store(&reader.asleep, 1);
      if (!fg_reader_busy()) pthread_cond_wait(&reader.go, &reader.m);
      atomic_store(&reader.asleep, 0);
    }
    pthread_mutex_unlock(&reader.m);
    while (fg_reader_step()) {}
    pthread_mutex_lock(&reader.m);
  }
  return NULL;
}

static void fg_reader_wake(void) {
  if (reader.made < 0 || !atomic_load(&reader.asleep)) return;
  pthread_mutex_lock(&reader.m);
  pthread_cond_signal(&reader.go);
  pthread_mutex_unlock(&reader.m);
}

// What the game's thread has put down goes to the reader by hundreds: 6000 draws a frame in a battle, for each a word
// to another core, often a call of the system to wake it
static void fg_reader_post(void) {
  if (atomic_load_explicit(&reader.posted, memory_order_relaxed) == fg_npieces) return;
  atomic_store(&reader.posted, fg_npieces);
  fg_reader_wake();
}

// Until it has read all it was given and written what it was asked to
static void fg_reader_wait(void) {
  if (reader.made < 0) {
    while (fg_reader_step()) {}
    return;
  }
  if (!reader.made || !fg_reader_busy()) return;
  pthread_mutex_lock(&reader.m);
  pthread_cond_signal(&reader.go);
  while (fg_reader_busy()) pthread_cond_wait(&reader.done, &reader.m);
  pthread_mutex_unlock(&reader.m);
}

// Memory of the game's is given back: not while it is read
// An older frame's is not what it reads: it is waited for at the start of each frame it reads, and its memory lives one longer
static uint64_t fg_reads;  // the frame of the pieces
static void fg_reader_wait_read(int all) {
  if (!all && vk_frame_serial <= fg_reads + 1) return;
  if (fg.on && !fg.playing && fg.kind != 1) fg_reader_post();
  if (atomic_load(&reader.read) != atomic_load(&reader.posted)) fg_reader_wait();
}

// Before the queue or the swapchain is touched: the last frame is out. This one's vertices may still be written
static void fg_reader_wait_send(int all) {
  if (atomic_load(&reader.send)) fg_reader_wait();
  if (all) fg_sender_wait();
}

static void fg_reader_send(void) {
  atomic_store(&reader.send, 1);
  fg_reader_wake();
}

static void fg_reader_make(void) {
  if (!reader.made) {
    pthread_t t;
    reader.made = pthread_create(&t, NULL, fg_reader_main, NULL) ? -1 : 1;
    if (reader.made > 0) pthread_setname_np(t, "fnative-reader"), pthread_detach(t);
    vk_release_hook = fg_reader_wait_read;
    vk_queue_hook = fg_reader_wait_send;
    vk_later_hook = fg_reader_send;
  }
}

static void fg_reader_begin(fg_frame *f) {
  fg_reader_make();
  fg_reader_wait();
  if (atomic_load(&reader.failed) && reader.f) reader.f->ok = 0;
  f->sprites.n = 0;
  f->nfull = 0;
  f->eye[2] = 0;
  fg_nat = 0;
  warp_natlas = 0;
  fg_npieces = 0;
  fg_nplaces = 0;
  fg_total = 0;
  reader.f = f;
  static int env = -1;  // NVK_FG_EFFECTS=0, 1, 2: without the app
  if (env < 0) env = getenv("NVK_FG_EFFECTS") ? atoi(getenv("NVK_FG_EFFECTS")) : -2;
  fx_on = env >= 0 ? env : app.effects_still ? app.effects_still() : 1;
  fx_level = fx_on;
  fx_quads = 0;
  fg_reads = vk_frame_serial;
  atomic_store(&reader.failed, 0);
  atomic_store(&reader.read, 0);
  atomic_store(&reader.posted, 0);
}

// Pieces of n vertices from `from` on; their place in fg_verts, or -1
static int64_t fg_give(const nvk_pso *p, const uint8_t *from, uint32_t nverts, int quads, uint64_t kind, const fx_atlas *fx, float k) {
  uint8_t pips = 0;
  for (int b = 0; fx_npips && b < p->nbind && !pips; b++) pips = p->slot[b] >= 0 && B.tex[b] == fx_pip[0].tex;
  uint8_t atlas = fg.kind != 2 && !fg.four ? 0 : S.fbo == reader.f->scene ? warp_atlas_of(p, B.tex) : 254;
  size_t at = fg_total;
  for (uint32_t v = 0; v < nverts; v += PIECE * 4) {
    if (fg_npieces == PIECES) return fg_break("too many draws"), -1;
    uint32_t n = nverts - v < PIECE * 4 ? nverts - v : PIECE * 4;
    fg_piece *j = &fg_pieces[fg_npieces++];
    j->p = p, j->from = from + (size_t)v * p->stride, j->at = fg_total, j->bytes = n * p->stride, j->quad0 = fg_nat, j->kind = kind;
    j->nquads = quads ? n / 4 : 0, j->fx = fx, j->at_atlas = atlas, j->pips = pips, j->k = k;
    fg_nat += j->nquads;
    fg_total += j->bytes;
  }
  if (fg_npieces - atomic_load_explicit(&reader.posted, memory_order_relaxed) >= 256) fg_reader_post();
  return (int64_t)at;
}

// The same pipeline, target and pictures: the same kind of sprites. Three operations a picture, it is asked for every draw
static uint64_t fg_kind(uint32_t fbo, const nvk_pso *p, const uint32_t *tex) {
  uint64_t h = ((uint64_t)(uintptr_t)p ^ ((uint64_t)fbo << 48)) * 0x9E3779B97F4A7C15ull;
  for (int b = 0; b < p->nbind; b++)
    if (p->slot[b] >= 0 && tex[b]) h = (h ^ (h >> 29) ^ tex[b]) * 0xBF58476D1CE4E5B9ull;
  return h ^ (h >> 31);
}

static float fg_scale_of(const fg_frame *f, uint32_t fbo) {  // the scene's pixels for one of the target's
  static uint32_t of;
  static uint64_t in;
  static float k;
  if (of != fbo || in != vk_frame_serial) {
    nvk_targets t;
    nvk_targets_of(fbo, &t);
    of = fbo, in = vk_frame_serial;
    k = t.w ? (float)f->w / (float)t.w : 1;
  }
  return k;
}

static void fg_quick_draw(fg_frame *f, const nvk_pso *p, void *vbo, void *ibo, uint32_t count, uint32_t first) {
  nvk_buf *v = vbo ? nvk_buf_get(F32(vbo, VB_NAME)) : NULL, *x = ibo ? nvk_buf_get(F32(ibo, VB_NAME)) : NULL;
  if (!v || !x || !v->cur.ptr || !count) return;
  uint32_t lo = first / 6 * 4, n = count / 6 * 4;
  int quads = 1;
  if (known.buf != x->cur.buf || known.off != x->cur.off || known.checked < first + count || lo * 6 != first * 4 || n * 6 != count * 4) {
    fg_rec r;
    r.op = FG_INDEXED, r.ibo = x->cur, r.first = first, r.count = count;
    if (!fg_range(&r, &lo, &n, &quads)) return;
  }
  if ((size_t)(lo + n) * p->stride > v->cur.size) return;
  int64_t at = fg_give(p, v->cur.ptr + (size_t)lo * p->stride, n, quads, fg_kind(S.fbo, p, B.tex), fx_on ? fx_atlas_of(p, B.tex) : NULL, fg_scale_of(f, S.fbo));
  if (at < 0) return;
  VkDeviceSize off = v->cur.off + (VkDeviceSize)lo * p->stride;
  fg_place *l = fg_nplaces ? &fg_places[fg_nplaces - 1] : NULL;
  if (l && l->buf == v->cur.buf && l->off + l->bytes == off && l->at + l->bytes == (size_t)at) {
    l->bytes += n * p->stride;
    return;
  }
  if (fg_nplaces == fg_places_cap) {
    uint32_t cap = fg_places_cap ? fg_places_cap * 2 : 4096;
    fg_place *q = realloc(fg_places, cap * sizeof *q);
    if (!q) return fg_break("no memory");
    fg_places = q;
    fg_places_cap = cap;
  }
  fg_places[fg_nplaces++] = (fg_place){v->cur.buf, off, (size_t)at, n * p->stride};
}

// The numbers of a full-screen pass: where the clouds are, so where the camera is
static void fg_reader_numbers(fg_frame *f, const nvk_pso *p) {
  if (!(p->is & FG_IS_CLOUDS) || f->nfull) return;
  for (int i = 0; i < p->nbind; i++) {
    int k = p->slot[i];
    if (k < 0 || p->prog->sp.res[k].kind != FNVK_RES_UBO) continue;
    nvk_buf *b = nvk_buf_get(B.ubo[i]);
    if (b && b->cur.ptr && b->cur.size >= 36) memcpy(f->eye, b->cur.ptr + 24, 12), f->nfull = 1;
    return;
  }
}

// A draw of the scene, by the game's thread: its vertices to the reader
static void fg_reader_give(fg_frame *f, fg_rec *r) {
  nvk_pso *p = r->b.p;
  if (!fg_positions(p)) {
    if (f->nfull < 16 && r->nubo && r->ubo[0].ptr && (p->is & FG_IS_WHOLE)) {
      int k = f->nfull++;
      f->full[k].p = p;
      f->full[k].n = r->ubo[0].size / 4 > 64 ? 64 : (uint32_t)(r->ubo[0].size / 4);
      memcpy(f->full[k].v, r->ubo[0].ptr, f->full[k].n * 4);
      // EffectUniforms: ..., vec2 pixelShift, vec2 mapPosition, float zoom
      if ((p->is & FG_IS_CLOUDS) && f->full[k].n > 12) memcpy(f->eye, &f->full[k].v[6], 12);
    }
    return;
  }
  int quads;
  if (!r->vbo.ptr || !fg_range(r, &r->vlo, &r->nverts, &quads) || (size_t)(r->vlo + r->nverts) * p->stride > r->vbo.size) {
    r->nverts = 0;
    return;
  }
  float k = fg_scale_of(f, r->fbo);
  int64_t at = fg_give(p, r->vbo.ptr + (size_t)r->vlo * p->stride, r->nverts, quads, fg_kind(r->fbo, p, r->b.tex), fx_on ? fx_atlas_of(p, r->b.tex) : NULL, k);
  if (at < 0) return;
  r->at = (size_t)at;
  r->npieces = 1;
}

// ---------------------------------------------------------------- the frame between
static void fg_lay(vk_image *src, vk_image *dst, float s, float x, float y) {  // src scaled by s and put at x, y
  int W = (int)dst->w, H = (int)dst->h;
  if (s == 1) {
    int dx = (int)x, dy = (int)y, sx = dx < 0 ? -dx : 0, sy = dy < 0 ? -dy : 0;
    int w = W - abs(dx), h = H - abs(dy);
    if (w > 0 && h > 0) copy_image(src, sx, sy, 0, dst, dx + sx, dy + sy, 0, (uint32_t)w, (uint32_t)h, 0);
    return;
  }
  int d[4] = {(int)ceilf(x < 0 ? 0 : x), (int)ceilf(y < 0 ? 0 : y), (int)floorf(x + s * W > W ? W : x + s * W),
              (int)floorf(y + s * H > H ? H : y + s * H)};
  int c[4];
  for (int i = 0; i < 4; i++) {
    c[i] = (int)lrintf((d[i] - (i & 1 ? y : x)) / s);
    int m = i & 1 ? H : W;
    c[i] = c[i] < 0 ? 0 : c[i] > m ? m : c[i];
  }
  if (d[2] <= d[0] || d[3] <= d[1] || c[2] <= c[0] || c[3] <= c[1]) return;
  vk_materialize(src);
  vk_materialize(dst);
  vk_image_layout(src, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
  vk_image_layout(dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
  VkImageBlit r = {{src->aspect, 0, 0, 1}, {{c[0], c[1], 0}, {c[2], c[3], 1}}, {dst->aspect, 0, 0, 1}, {{d[0], d[1], 0}, {d[2], d[3], 1}}};
  vkCmdBlitImage(vk_cmd(), src->image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dst->image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                 1, &r, VK_FILTER_LINEAR);
  vk_mark_dirty(src);
  vk_mark_dirty(dst);
}

// Half way between the two frames' numbers, where they go on smoothly (a wrapped or a switched one: this frame's)
static vk_slice fg_uniforms(const fg_frame *last, const fg_rec *r, int nth) {
  vk_slice s = r->ubo[0];
  int seen = 0;
  for (int i = 0; i < last->nfull; i++) {
    if (last->full[i].p != r->b.p || seen++ != nth) continue;
    vk_slice m = vk_alloc(s.size);
    if (!m.ptr) return s;
    memcpy(m.ptr, s.ptr, s.size);
    float *v = (float *)m.ptr;
    vk_retire(m);
    if (r->b.p->is & FG_IS_CLOUDS) {
      // Most of them are places in pictures that repeat: gone round by one is the same place. Every 256 ticks the second picture of
      // the detail becomes the first (its share, number 44, falls to 0): then as they went on the frame before.
      __typeof__(fg.f[0].full[0]) *now = i < fg.f[fg.cur].nfull ? &fg.f[fg.cur].full[i] : NULL;
      uint32_t n = last->full[i].n < s.size / 4 ? last->full[i].n : s.size / 4;
      int changed = n > 44 && v[44] < last->full[i].v[44] - 0.25f;
      for (uint32_t k = 0; k < n; k++) {
        float a = last->full[i].v[k], b = v[k], d = b - a;
        if (k == 2 || !isfinite(a) || !isfinite(b)) continue;  // debugOption: not a float
        if (k >= 14 && k < 44) d -= roundf(d);
        if (changed && k >= 24) d = k < 44 ? last->full[i].way[k] : 0;
        if (now && now->p == r->b.p) now->way[k] = d;
        v[k] = b - d / 2;
      }
      return m;
    }
    // one of them wrapped round: half of the others' way would put the shadow of a cloud elsewhere for a frame
    for (uint32_t k = 0; k < last->full[i].n && k < s.size / 4; k++) {
      float a = last->full[i].v[k], d = v[k] - a;
      if (isnormal(a) && isnormal(v[k]) && fabsf(a) > 1e-6f && fabsf(v[k]) > 1e-6f && fabsf(d) >= 0.2f && fabsf(d) >= 0.02f * fabsf(a)) return s;
    }
    for (uint32_t k = 0; k < last->full[i].n && k < s.size / 4; k++) {
      float a = last->full[i].v[k], b = v[k], d = b - a;
      if (isnormal(a) && isnormal(b) && fabsf(a) > 1e-6f && fabsf(b) > 1e-6f && (fabsf(d) < 0.2f || fabsf(d) < 0.02f * fabsf(a))) v[k] = a + d / 2;
    }
    return m;
  }
  return s;
}

static int fg_redrawn(const fg_rec *r) {  // a target drawn whole in each frame, not one that is kept (the ground's)
  for (uint32_t i = 0; i < fg.n && &fg.r[i] <= r; i++) {
    const fg_rec *q = &fg.r[i];
    if (q->fbo != r->fbo) continue;
    if (q->op == FG_CLEAR) {
      if (q->what & 1) return 1;
      continue;
    }
    return !q->b.p->blend.blendEnable && !(q->b.p->is & FG_IS_SPRITE) ? 1 : (q->b.p->is & FG_IS_WHOLE);
  }
  return 0;
}

static void clear_target(uint32_t fbo, const float rgba[4], int color0, int color1, int depth, int stencil, float dv,
                         uint32_t sv);

typedef struct {
  const fg_frame *last, *now;
  const fg_camera *cam;
  const int32_t *match;
  const uint8_t *same;
  uint8_t *to;
} fg_between;

// A piece of the vertices half way
static void fg_half_way(void *ctx, uint32_t i) {
  const fg_between *b = ctx;
  const fg_piece *j = &fg_pieces[i];
  const fg_camera *cam = b->cam;
  uint32_t stride = j->p->stride;
  const uint8_t *src = fg_verts + j->at;
  uint8_t *to = b->to + j->at, one[4 * 256];
  float k = 1 / j->k, corr_x = cam->s == 1 ? cam->hx - cam->tx * 0.5f : 0, corr_y = cam->s == 1 ? cam->hy - cam->ty * 0.5f : 0;
#define WITH_THE_WORLD(v)                                                                          \
  do {                                                                                             \
    float c_[2];                                                                                   \
    memcpy(c_, v, 8);                                                                              \
    c_[0] = (((c_[0] * j->k - cam->tx) / cam->s + c_[0] * j->k) * 0.5f + corr_x) * k;              \
    c_[1] = (((c_[1] * j->k - cam->ty) / cam->s + c_[1] * j->k) * 0.5f + corr_y) * k;              \
    memcpy(v, c_, 8);                                                                              \
  } while (0)
  if (!j->nquads || stride > 256) {  // another mesh
    for (uint32_t v = 0; v < j->bytes; v += stride) {
      memcpy(one, src + v, stride > sizeof one ? sizeof one : stride);
      WITH_THE_WORLD(one);
      memcpy(to + v, one, stride > sizeof one ? sizeof one : stride);
    }
    return;
  }
  for (uint32_t q = 0; q < j->nquads; q++, src += 4 * stride, to += 4 * stride) {
    memcpy(one, src, 4 * stride);  // put together here, written once: the GPU's memory is slow to touch
    int32_t me = fg_at[j->quad0 + q];
    if (me < 0 || b->same[me] == 2) {  // out of sight, or standing: with the world
      for (uint32_t z = 0; z < 4; z++) WITH_THE_WORLD(one + z * stride);
    } else {
      float c[4][2], uv[4][2];
      fg_middle(&b->last->sprites, &b->now->sprites, cam, b->match, b->same, (uint32_t)me, c);
      if (b->match[me] >= 0 && !b->same[me] && fg_phase(&b->last->sprites.q[b->match[me]], &b->now->sprites.q[me], uv))
        for (uint32_t z = 0; z < 4; z++) memcpy(one + z * stride + j->p->attr[1].offset, uv[z], 8);
      for (uint32_t z = 0; z < 4; z++) {
        c[z][0] *= k, c[z][1] *= k;
        memcpy(one + z * stride, c[z], 8);
      }
    }
    memcpy(to, one, 4 * stride);
  }
}

// By the reader, when all of the frame is read
static void fg_between_write(void) {
  static int32_t *match;
  static uint8_t *same;
  static uint32_t cap;
  fg_frame *now = reader.f;
  if (now->sprites.n > cap || !cap) {
    cap = now->sprites.n * 2 + 1024;
    free(match), free(same);
    match = malloc(cap * sizeof *match);
    same = malloc(cap);
    if (!match || !same) {
      cap = 0;
      atomic_store(&reader.failed, 1);
      return;
    }
  }
  uint32_t pieces = atomic_load(&reader.posted);
  fg_hands(0);  // alone: there is time till the next frame ends, and the game's own threads want the cores
  fg_pair(&reader.last->sprites, &now->sprites, &reader.cam, match, same);
  if (fg.kind == 2) return warp_ways(&reader.last->sprites, &now->sprites, &reader.cam, match, same, fg_at_atlas, reader.quads, reader.to, reader.room);
  if (fg.four) warp_ways(&reader.last->sprites, &now->sprites, &reader.cam, match, same, fg_at_atlas, reader.quads, reader.ways, reader.ways_room);
  fg_between b = {reader.last, now, &reader.cam, match, same, reader.to};
  fg_parallel(fg_half_way, &b, pieces);
}

static uint32_t fg_done_twice;  // frames made so, for the log
static int fg_twice_on(void) {
  static int on = -1;
  if (on < 0) on = !getenv("NVK_FG_TWICE") || atoi(getenv("NVK_FG_TWICE"));  // 0: each draw is sent once more instead
  return on;
}

// A target already met in this frame's scene, not a kept one
static int fg_is_known(uint32_t fbo) {
  if (!fbo) return 0;
  if (fbo == fg.f[fg.cur].scene) return 1;
  for (int k = 0; k < fg.nredrawn; k++)
    if (fg.redrawn[k] == fbo) return 1;
  return 0;
}

static int fg_is_kept(const fg_rec *r) {
  if (!r->fbo || r->fbo == fg.f[fg.cur].scene) return 0;
  for (int k = 0; k < fg.nkept; k++)
    if (fg.kept[k] == r->fbo) return 1;
  for (int k = 0; k < fg.nredrawn; k++)
    if (fg.redrawn[k] == r->fbo) return 0;
  int kept = !fg_redrawn(r);
  static int told;  // for the log: what it is
  if (kept && fg.piece0 >= 0 && told++ < 12) {
    nvk_targets t;
    nvk_targets_of(r->fbo, &t);
    fg_note("a kept picture: %ux%u, format %d, drawn with %s, %s, blend %d, in part %d", t.w, t.h, t.ncolor ? (int)t.color[0]->format : 0, r->b.p->vs, r->b.p->fs, (int)r->b.p->blend.blendEnable, fg.phase);
  }
  if (kept && fg.nkept < 16) fg.kept[fg.nkept++] = r->fbo;
  if (!kept && fg.nredrawn < 16) fg.redrawn[fg.nredrawn++] = r->fbo;
  return kept;
}

// Before each draw after the ground: the scene, the light and the windows over it into command buffers of their own. Done once
// more with other vertices they are the frame between, however many draws they hold. Not when a kept target is drawn among them.
static void fg_cut(const fg_rec *r) {
  int kept = fg_is_kept(r);
  if (!fg.twice) return;
  if (kept || (fg.piece1 >= 0 && r->fbo)) {
    if (fg.piece0 >= 0) fg.twice = 0, fg_break(kept ? "a kept picture among the sprites" : "more after the window");
  } else if (!r->fbo ? fg.piece0 >= 0 && fg.piece1 < 0 : fg.piece0 < 0) {
    nvk_end_pass();
    vk_cmd_twice = r->fbo != 0;
    int at = vk_cmd_cut();
    if (at < 0) fg.twice = 0, fg_break("no command buffer");
    else if (r->fbo) fg.piece0 = at, vk_images_mark(0);
    else fg.piece1 = at, vk_images_keep(fg.four), vk_submit_part();
  }
  if (!fg.twice) vk_cmd_twice = 0;
}

// The world is whole, with its light: a picture of it into *g. 0: none
static int fg_world_into(vk_image **g) {
  nvk_targets t;
  nvk_targets_of(fg.lit, &t);
  vk_image *c = t.ncolor ? t.color[0] : NULL;
  if (*g && (!c || (*g)->w != c->w || (*g)->h != c->h || (*g)->format != c->format)) vk_image_destroy(*g), *g = NULL;
  if (c && !*g) *g = vk_image_create(c->format, VK_IMAGE_VIEW_TYPE_2D, c->w, c->h, 1, 1, 1);
  if (!*g) return fg_break("no picture of the world"), 0;
  copy_image(c, 0, 0, 0, *g, 0, 0, 0, c->w, c->h, 0);
  return 1;
}

// Then the windows go into a command buffer of their own
static void fg_world(void) {
  nvk_end_pass();
  if (!fg_world_into(&fg.f[fg.cur].world)) return;
  vk_cmd_twice = 1;
  if ((fg.piece0 = vk_cmd_cut()) < 0) fg.piece0 = -1, vk_cmd_twice = 0, fg_break("no command buffer");
  else vk_images_mark(0);
}

// The same in the middle of a frame that is drawn twice: the scene's piece ends here, the copy is done once, the windows' begins
static void fg_world_four(void) {
  nvk_end_pass();
  vk_cmd_twice = 0;
  if ((fg.piecew = vk_cmd_cut()) < 0) return fg_break("no command buffer");
  vk_images_keep(0);
  if (!fg_world_into(&fg.f[fg.cur].world)) return;
  vk_cmd_twice = 1;
  if ((fg.pieceg = vk_cmd_cut()) < 0) return fg_break("no command buffer");
  vk_images_mark(1);
}

static void fg_all_done(VkAccessFlags to, VkPipelineStageFlags at) {
  VkMemoryBarrier b = {VK_STRUCTURE_TYPE_MEMORY_BARRIER, NULL, VK_ACCESS_MEMORY_WRITE_BIT, to};
  vkCmdPipelineBarrier(vk_cmd(), VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, at, 0, 1, &b, 0, NULL, 0, NULL);
}

// Copies between the game's own vertex and uniform memory and ours: from[at] <-> its place, runs put together
typedef struct {
  VkBuffer buf;
  VkBufferCopy c;  // src: in ours, dst: in the game's
} fg_run;
static fg_run *fg_runs;
static uint32_t fg_nruns, fg_runs_cap;

static int fg_run_add(VkBuffer buf, VkDeviceSize ours, VkDeviceSize theirs, VkDeviceSize n) {
  fg_run *l = fg_nruns ? &fg_runs[fg_nruns - 1] : NULL;
  if (l && l->buf == buf && l->c.srcOffset + l->c.size == ours && l->c.dstOffset + l->c.size == theirs) return l->c.size += n, 1;
  if (fg_nruns == fg_runs_cap) {
    uint32_t cap = fg_runs_cap ? fg_runs_cap * 2 : 1024;
    fg_run *r = realloc(fg_runs, cap * sizeof *r);
    if (!r) return 0;
    fg_runs = r;
    fg_runs_cap = cap;
  }
  fg_runs[fg_nruns++] = (fg_run){buf, {ours, theirs, n}};
  return 1;
}

static void fg_copy_runs(VkBuffer ours, VkDeviceSize shift, int back) {  // back: the game's into ours
  static VkBufferCopy c[1024];
  for (uint32_t i = 0; i < fg_nruns;) {
    VkBuffer b = fg_runs[i].buf;
    uint32_t n = 0;
    for (; i < fg_nruns && n < 1024 && fg_runs[i].buf == b; i++) {
      c[n] = fg_runs[i].c;
      c[n].srcOffset += shift;
      if (back) c[n] = (VkBufferCopy){c[n].dstOffset, c[n].srcOffset, c[n].size};
      n++;
    }
    vkCmdCopyBuffer(vk_cmd(), back ? b : ours, back ? ours : b, n, c);
  }
}

// A strip of the screen from the last frame's ground where it was half way; a corner that has none either: this frame's as it is
static void fg_strip(vk_image *now, vk_image *last, vk_image *to, const fg_camera *cam, int x, int y, int w, int h) {
  int dx = (int)cam->hx, dy = (int)cam->hy, W = (int)to->w, H = (int)to->h;
  if (w <= 0 || h <= 0) return;
  int x0 = x > dx ? x : dx, y0 = y > dy ? y : dy, x1 = x + w < W + dx ? x + w : W + dx, y1 = y + h < H + dy ? y + h : H + dy;
  if (x0 > x || y0 > y || x1 < x + w || y1 < y + h) copy_image(now, x, y, 0, to, x, y, 0, (uint32_t)w, (uint32_t)h, 0);
  if (x1 > x0 && y1 > y0) copy_image(last, x0 - dx, y0 - dy, 0, to, x0, y0, 0, (uint32_t)(x1 - x0), (uint32_t)(y1 - y0), 0);
}

static void fg_lay_ground(const nvk_targets *t, const fg_frame *last, const fg_frame *now, const fg_camera *cam) {
  float back = (1 + 1 / cam->s) / 2;
  for (int i = 0; i < t->ncolor; i++) {
    vk_image *a = last->ground[i], *b = now->ground[i], *to = t->color[i];
    if (!a || !b) continue;
    if (cam->s == 1) {
      // this frame's ground moved back, and the last one's where that has none: one or two strips at the edges
      int x = (int)(cam->hx - cam->tx), y = (int)(cam->hy - cam->ty), W = (int)to->w, H = (int)to->h;
      if (x || y) {
        int ax = abs(x) < W ? abs(x) : W, ay = abs(y) < H ? abs(y) : H;
        if (y) fg_strip(b, a, to, cam, 0, y > 0 ? 0 : H - ay, W, ay);
        if (x) fg_strip(b, a, to, cam, x > 0 ? 0 : W - ax, 0, ax, H);
      }
      fg_lay(b, to, 1, (float)x, (float)y);
    } else {
      fg_lay(b, to, 1, 0, 0);  // the corners neither of them has
      fg_lay(a, to, (1 + cam->s) / 2, cam->tx / 2, cam->ty / 2);
      fg_lay(b, to, back, -cam->tx / cam->s / 2, -cam->ty / cam->s / 2);
    }
  }
}

static vk_image *fg_lit(void) {
  nvk_targets t;
  nvk_targets_of(fg.lit, &t);
  return t.ncolor ? t.color[0] : NULL;
}

static int fg_like(vk_image **g, const vk_image *c) {  // a picture as that one, nothing in it
  if (*g && ((*g)->w != c->w || (*g)->h != c->h || (*g)->format != c->format)) vk_image_destroy(*g), *g = NULL;
  if (!*g) *g = vk_image_create(c->format, VK_IMAGE_VIEW_TYPE_2D, c->w, c->h, 1, 1, 1);
  return *g != NULL;
}

// The game's frame is finished: is its last draw the copy of one whole picture into the window? Then that is kept for the frames
// between (nvk_warp.h, face_put)
static void fg_face(const fg_frame *now) {
  static int on = -1;
  if (on < 0) on = !getenv("NVK_FG_FACE") || atoi(getenv("NVK_FG_FACE"));  // 0: the windows drawn again for each
  face.to = NULL, face.direct = 0;
  if (!on || !now->world || (!fg.kind && !fg.four)) return;
  const fg_rec *last = NULL;
  for (uint32_t i = 0; i < fg.n; i++)
    if (!fg.r[i].fbo && fg.r[i].op != FG_CLEAR) {
      if (last) return;
      last = &fg.r[i];
    }
  if (!last || !last->b.p || last->b.p->blend.blendEnable || !(last->b.p->is & FG_IS_WHOLE) || !strstr(last->b.p->fs, "simple")) return;
  const nvk_pso *p = last->b.p;
  vk_image *img = NULL;
  for (int i = 0; i < p->nbind && !img; i++)
    if (p->slot[i] >= 0 && p->prog->sp.res[p->slot[i]].kind == FNVK_RES_SAMPLER) {
      nvk_tex *t = nvk_tex_get(last->b.tex[i]);
      img = t ? t->img : NULL;
    }
  if (!img || img->pending || img->w != now->world->w || img->h != now->world->h || !warp_made(img->format) || !fg_like(&face.whole, img)) return;
  copy_image(img, 0, 0, 0, face.whole, 0, 0, 0, img->w, img->h, 0);
  if (!face_look(now->world)) return;
  face.to = img, face.direct = fnvk_window_faces();
}

// The windows over the world once more
static int fg_windows_again(void) {
  int k = fg.four;
  vk_images_back(k);
  int ok = vk_cmd_again(k ? fg.pieceg : fg.piece0, fg.piece1);
  vk_images_after(k);
  fg_all_done(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
  return ok;
}

// The scene and its windows once more, as they are recorded, with the vertices half way in the place of the game's. 0: not so
static int fg_again(const fg_frame *last, const fg_frame *now, const fg_camera *cam, const nvk_targets *t) {
  if (!fg.twice || fg.piece0 < 0 || fg.piece1 <= fg.piece0) return 0;
  // the vertices, then the numbers of the full-screen passes behind them
  fg_nruns = 0;
  VkDeviceSize end = (fg_total + 255) & ~(VkDeviceSize)255;
  for (uint32_t i = 0; i < fg.n; i++) {
    const fg_rec *r = &fg.r[i];
    if (r->op == FG_CLEAR || !r->npieces || fg_is_kept(r)) continue;
    uint32_t stride = r->b.p->stride;
    if (!fg_run_add(r->vbo.buf, r->at, r->vbo.off + (VkDeviceSize)r->vlo * stride, (VkDeviceSize)r->nverts * stride)) return 0;
  }
  for (uint32_t i = 0; i < fg_nplaces; i++)
    if (!fg_run_add(fg_places[i].buf, fg_places[i].at, fg_places[i].off, fg_places[i].bytes)) return 0;
  uint32_t nverts = fg_nruns;
  vk_slice save = vk_alloc(end + 16 * 4096);
  if (!save.ptr) return 0;
  vk_retire(save);
  struct {
    vk_slice from;
    const fg_rec *r;
  } u[16];
  int nu = 0;
  for (uint32_t i = 0; i < fg.n && nu < 16; i++) {
    const fg_rec *r = &fg.r[i];
    if (r->op == FG_CLEAR || !r->scene || !r->nubo || !(r->b.p->is & FG_IS_WHOLE) || r->ubo[0].size > 4096) continue;
    int nth = 0;
    for (uint32_t k = 0; k < i; k++) nth += fg.r[k].op != FG_CLEAR && fg.r[k].scene && fg.r[k].b.p == r->b.p;
    vk_slice m = fg_uniforms(last, r, nth);
    if (m.buf != r->ubo[0].buf || m.off != r->ubo[0].off) u[nu].from = m, u[nu++].r = r;
  }
  nvk_end_pass();
  fg_all_done(VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
  if (nverts) fg_copy_runs(save.buf, save.off, 1);
  for (int i = 0; i < nu; i++)
    vkCmdCopyBuffer(vk_cmd(), u[i].r->ubo[0].buf, save.buf, 1, &(VkBufferCopy){u[i].r->ubo[0].off, save.off + end + (VkDeviceSize)i * 4096, u[i].r->ubo[0].size});
  fg_all_done(VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
  if (nverts) fg_copy_runs(fg.mid.buf, fg.mid.off, 0);
  for (int i = 0; i < nu; i++)
    vkCmdCopyBuffer(vk_cmd(), u[i].from.buf, u[i].r->ubo[0].buf, 1, &(VkBufferCopy){u[i].from.off, u[i].r->ubo[0].off, u[i].r->ubo[0].size});
  fg_lay_ground(t, last, now, cam);
  vk_images_back(0);
  fg_all_done(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
  int ok = vk_cmd_again(fg.piece0, fg.four ? fg.piecew : fg.piece1);
  vk_images_after(0);
  if (ok && fg.four) {
    fg_all_done(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
    // 2 stays 2, the window has it: with && it was 1, and the bare world was drawn over the windows (0.539-0.541)
    ok = !fg_world_into(&fg.between) ? 0 : face.to ? face_put(fg.between, NULL, NULL, fg.f[fg.cur].world, 0) : fg_windows_again();
  }
  // the game's own numbers again: what is kept in its buffers may be drawn in the next frame too
  fg_all_done(VK_ACCESS_TRANSFER_WRITE_BIT | VK_ACCESS_TRANSFER_READ_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
  if (nverts) fg_copy_runs(save.buf, save.off, 0);
  for (int i = 0; i < nu; i++)
    vkCmdCopyBuffer(vk_cmd(), save.buf, u[i].r->ubo[0].buf, 1, &(VkBufferCopy){save.off + end + (VkDeviceSize)i * 4096, u[i].r->ubo[0].off, u[i].r->ubo[0].size});
  fg_all_done(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
  return ok;
}

// A draw that differs from the one before by its pictures only (nearly all in a crowd: the atlases in turn): those are bound, the
// rest stands. 0: the usual way.
static int fg_same_but_pictures(const fg_rec *a, const fg_rec *b) {
  if (!a || !vk.push_descriptors || a->b.p != b->b.p || a->fbo != b->fbo || a->b.ds != b->b.ds || a->b.ref != b->b.ref || a->mask[0] != b->mask[0] ||
      a->mask[1] != b->mask[1] || a->nubo != b->nubo || !S.open || S.pass_fbo != b->fbo || !dlast_valid || S.epoch != vk_cmd_epoch || !S.pipe) return 0;
  for (int i = 0; i < b->nubo; i++)
    if (a->ubo[i].buf != b->ubo[i].buf || a->ubo[i].off != b->ubo[i].off || a->ubo_at[i] != b->ubo_at[i]) return 0;
  const nvk_pso *p = b->b.p;
  const program *g = p->prog;
  VkWriteDescriptorSet w[FNVK_MAX_RES];
  VkDescriptorImageInfo img[FNVK_MAX_RES];
  uint32_t n = 0;
  for (int i = 0; i < p->nbind; i++) {
    int r = p->slot[i];
    if (r < 0) continue;
    if (a->b.texel[i] != b->b.texel[i]) return 0;
    if (a->b.tex[i] == b->b.tex[i] && a->b.samp[i] == b->b.samp[i]) continue;
    if (g->sp.res[r].kind != FNVK_RES_SAMPLER) return 0;
    nvk_tex *t = nvk_tex_get(b->b.tex[i]);
    if (!t || !t->img || t->img->layout != VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL || t->img->pending || t->img->dirty || is_target(&S.t, t->img)) return 0;
    VkSampler s = integer_format(t->img->format) ? nearest_sampler() : nvk_sampler_get(b->b.samp[i]);
    if (!s) s = nearest_sampler();
    t->img->sampled = S.pass;
    img[n] = (VkDescriptorImageInfo){s, t->img->view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    w[n] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
    w[n].dstBinding = (uint32_t)r;
    w[n].descriptorCount = 1;
    w[n].descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    w[n].pImageInfo = &img[n];
    n++;
  }
  for (uint32_t i = 0; i < n; i++) Dlast.img[w[i].dstBinding] = img[i];
  if (n) vk.push_descriptors(vk_cmd(), VK_PIPELINE_BIND_POINT_GRAPHICS, g->layout, 0, n, w);
  return 1;
}

#define FG_KEEP bound keep_b = B; __typeof__(S) keep = S
#define FG_BACK                                                                                                       \
  do {                                                                                                                \
    B = keep_b;                                                                                                       \
    S.fbo = keep.fbo;                                                                                                 \
    S.vx = keep.vx, S.vy = keep.vy, S.vw = keep.vw, S.vh = keep.vh;                                                   \
    S.sx = keep.sx, S.sy = keep.sy, S.sw = keep.sw, S.sh = keep.sh;                                                   \
    S.scissor_on = keep.scissor_on;                                                                                   \
    S.mask[0] = keep.mask[0], S.mask[1] = keep.mask[1];                                                               \
    S.dyn_dirty = 1;                                                                                                  \
  } while (0)

// The draws taken down: all, or only those into the window (again: the rest has been done as it was recorded)
static void fg_send(const fg_frame *last, const fg_frame *now, int again) {
  vk_slice mid = fg.mid;
  fg.playing = 1;
  if (again) vk_submit_part();
  VkCommandBuffer bound_in = VK_NULL_HANDLE;  // what is bound there
  VkBuffer vb = VK_NULL_HANDLE, ib = VK_NULL_HANDLE;
  VkDeviceSize vb_off = 0, ib_off = 0;
  const fg_rec *prev = NULL;  // the draw before, when all it set is still set
  for (uint32_t i = 0; i < fg.n; i++) {
    const fg_rec *r = &fg.r[i];
    if (again && r->fbo) continue;
    if (r->op == FG_CLEAR) {
      if (r->fbo != now->scene || (r->what & 12)) clear_target(r->fbo, r->clear, r->fbo != now->scene && r->what & 1,
                                                                r->fbo != now->scene && r->what & 2, r->what & 4, r->what & 8, r->depth, r->stencil);
      continue;
    }
    nvk_pso *p = r->b.p;
    vk_slice vbo = r->vbo;
    int32_t shift = 0;
    if (fg_is_kept(r)) continue;  // not drawn again
    if (r->npieces) {
      // one buffer for them all, bound once: each begins some whole vertices further on
      vbo = mid;
      vbo.off += r->at % p->stride;
      shift = (int32_t)(r->at / p->stride) - (int32_t)r->vlo;
    }
    fg_rec one;
    const fg_rec *use = r;
    if (r->scene && r->nubo && (p->is & FG_IS_WHOLE)) {
      int nth = 0;
      for (uint32_t k = 0; k < i; k++) nth += fg.r[k].op != FG_CLEAR && fg.r[k].scene && fg.r[k].b.p == p;
      one = *r;
      one.ubo[0] = fg_uniforms(last, r, nth);
      use = &one;
    }
    if (use == r && fg_same_but_pictures(prev, r)) {
      if (r->vx != S.vx || r->vy != S.vy || r->vw != S.vw || r->vh != S.vh || r->sx != S.sx || r->sy != S.sy || r->sw != S.sw || r->sh != S.sh || r->scissor_on != S.scissor_on) {
        S.vx = r->vx, S.vy = r->vy, S.vw = r->vw, S.vh = r->vh;
        S.sx = r->sx, S.sy = r->sy, S.sw = r->sw, S.sh = r->sh;
        S.scissor_on = r->scissor_on;
        S.dyn_dirty = 1;
      }
      if (S.dyn_dirty) B.ref = r->b.ref, set_dynamic();
      goto draw;
    }
    prev = NULL;
    fg.rec = use;
    B = r->b;
    if (S.fbo != r->fbo) nvk_target_bind(r->fbo);
    S.vx = r->vx, S.vy = r->vy, S.vw = r->vw, S.vh = r->vh;
    S.sx = r->sx, S.sy = r->sy, S.sw = r->sw, S.sh = r->sh;
    S.scissor_on = r->scissor_on;
    S.mask[0] = r->mask[0], S.mask[1] = r->mask[1];
    S.dyn_dirty = 1;
    if (!draw_setup()) continue;
  draw:
    prev = use == r ? r : NULL;
    if (p->nattr && !vbo.buf) continue;
    VkCommandBuffer cb = vk_cmd();
    if (cb != bound_in) bound_in = cb, vb = ib = VK_NULL_HANDLE;
    if (p->nattr && (vb != vbo.buf || vb_off != vbo.off)) {
      vkCmdBindVertexBuffers(cb, 0, 1, &vbo.buf, &vbo.off);
      vb = vbo.buf, vb_off = vbo.off;
    }
    if (r->op == FG_INDEXED) {
      if (!r->ibo.buf) continue;
      if (ib != r->ibo.buf || ib_off != r->ibo.off) {
        vkCmdBindIndexBuffer(cb, r->ibo.buf, r->ibo.off, VK_INDEX_TYPE_UINT32);
        ib = r->ibo.buf, ib_off = r->ibo.off;
      }
      vkCmdDrawIndexed(cb, r->count, 1, r->first, shift, 0);
    } else if (r->op == FG_ARRAYS) {
      vkCmdDraw(cb, r->count, 1, (uint32_t)((int32_t)r->first + shift), 0);
    } else {
      vkCmdDraw(cb, r->count, r->instances, r->first, r->base);
    }
    draws++;
    pass_draws++;
  }
  nvk_end_pass();
  V.cb = VK_NULL_HANDLE;  // it has bound its own
  fg.playing = 0;
  fg.rec = NULL;
}

static int fg_play(const fg_frame *last, const fg_frame *now, const fg_camera *cam) {
  vk_slice mid = fg.mid;  // written by the reader meanwhile
  FG_KEEP;
  nvk_targets t;
  nvk_targets_of(now->scene, &t);
  nvk_end_pass();
  fg_face(now);
  int again;
  if (fg.kind) {
    nvk_targets_of(fg.lit, &t);
    if (!t.ncolor || !last->world || !now->world || last->world->w != now->world->w || last->world->h != now->world->h) return 0;
    fg_all_done(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
    if (fg.kind == 1 && (!fg.npu || (fg.npu == 1 && !npu_get())) && face.to && cam->s == 1) {  // the light kind alike, and while there is no network
      int put = face_put(now->world, last->world, cam, now->world, 0);
      if (!put) return 0;
      if (put < 2) fg_send(last, now, 1);
      fg_done_twice++;
      FG_BACK;
      return 1;
    }
    int faced = face.to && fg_like(&fg.between, t.color[0]);
    int drawn = warp_draw(faced ? fg.between : t.color[0], now->world, last->world, cam, fg.kind == 2 ? mid : (vk_slice){0}, known.buf, known.off, 0);
    if (!drawn) return 0;
    if (drawn == 2) {  // the window has it
      fg_done_twice++;
      FG_BACK;
      return 1;
    }
    if (!faced && fg.npu == 2 && !fg_world_into(&fg.between)) return 0;
    if (!(again = faced ? face_put(fg.between, NULL, NULL, now->world, 0) : fg_windows_again())) return 0;
  } else again = fg_again(last, now, cam, &t);  // then only what goes into the window is left
  if (!again && fg_twice_on()) return 0;     // the draws were not taken down
  if (!again) fg_lay_ground(&t, last, now, cam);
  if (again < 2) fg_send(last, now, again);
  if (again) fg_done_twice++;
  FG_BACK;
  return 1;
}

// One more beside the frame half way, which is there: at a quarter (-1) or at three quarters (1), from the pictures of the world
static int fg_quarter(const fg_frame *last, const fg_frame *now, const fg_camera *cam, int which) {
  FG_KEEP;
  nvk_targets t;
  nvk_targets_of(fg.lit, &t);
  if (!t.ncolor || !last->world || !fg.between || last->world->w != fg.between->w || last->world->h != fg.between->h) return 0;
  // the camera's step from the one to the other of these two
  float m = (1 + cam->s) / 2, hx = cam->s == 1 ? cam->hx : cam->tx / 2, hy = cam->s == 1 ? cam->hy : cam->ty / 2;
  fg_camera c = which < 0 ? (fg_camera){.s = cam->s == 1 ? 1 : m, .tx = hx, .ty = hy}
                          : (fg_camera){.s = cam->s == 1 ? 1 : cam->s / m, .tx = cam->tx - hx * cam->s / m, .ty = cam->ty - hy * cam->s / m};
  if (c.s == 1) c.hx = floorf(c.tx / 2), c.hy = floorf(c.ty / 2);
  nvk_end_pass();
  fg_all_done(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
  float how[5];
  if (face.direct && fg.npu == 1 && cam->s == 1 && npu_way(how)) {  // by the network's ways from the game's own two
    float to_now[2] = {cam->tx - (which < 0 ? c.hx : hx + c.hx), cam->ty - (which < 0 ? c.hy : hy + c.hy)};
    if (!npu_face(now->world, last->world, to_now, (float[2]){to_now[0] - cam->tx, to_now[1] - cam->ty}, which)) return 0;
    FG_BACK;
    return 1;
  }
  if (face.to && !fg.four && c.s == 1) {  // by the camera alone, whole points: moved and given its windows at once
    int put = face_put(which < 0 ? fg.between : now->world, which < 0 ? last->world : fg.between, &c, now->world, which);
    if (!put) return 0;
    if (put < 2) fg_send(last, now, 1);
    FG_BACK;
    return 1;
  }
  static vk_image *beside;
  int faced = face.to && fg_like(&beside, t.color[0]);
  if (!warp_draw(faced ? beside : t.color[0], which < 0 ? fg.between : now->world, which < 0 ? last->world : fg.between, &c, fg.four ? fg.ways : (vk_slice){0}, known.buf, known.off, (float)which)) return 0;
  int put = faced ? face_put(beside, NULL, NULL, now->world, 0) : fg_windows_again();
  if (!put) return 0;
  if (put < 2) fg_send(last, now, 1);
  FG_BACK;
  return 1;
}

// ---------------------------------------------------------------- the test: the frame before this one is drawn from its neighbours
static vk_image *fg_real;
static struct {
  char path[300];
  uint32_t wh[2];
  uint8_t *px;
} fg_files[256];  // written at the end: the disk would hold the game up, the frames would not be evenly apart
static int fg_nfiles;

static void fg_raw(const char *what, long tick, vk_image *img) {
  if (fg_nfiles == 256) return;
  __typeof__(fg_files[0]) *f = &fg_files[fg_nfiles];
  if (!(f->px = malloc((size_t)img->w * img->h * 4))) return;
  fg_nfiles++;
  snprintf(f->path, sizeof f->path, "%s-%ld-%s.rgba", fg.test, tick, what);
  f->wh[0] = img->w, f->wh[1] = img->h;
  vk_download(img, 0, 0, 0, 0, img->w, img->h, f->px, (size_t)img->w * img->h * 4);
}

static void fg_write(void) {
  for (; fg_nfiles; fg_nfiles--) {
    __typeof__(fg_files[0]) *f = &fg_files[fg_nfiles - 1];
    FILE *o = fopen(f->path, "wb");
    if (o) {
      fwrite(f->wh, 4, 2, o);
      fwrite(f->px, 4, (size_t)f->wh[0] * f->wh[1], o);
      fclose(o);
    }
    free(f->px);
  }
}

// The zoom changes, or the ground is drawn anew: from where the game tells its clouds the camera is
static int fg_camera_of_clouds(const fg_frame *last, const fg_frame *now, fg_camera *cam) {
  float a = last->eye[2], b = now->eye[2];
  if (!(a > 0.01f && a < 20) || !(b > 0.01f && b < 20)) return 0;
  float s = fabsf(b / a - 1) < 0.0005f ? 1 : b / a, W = (float)now->w / 2, H = (float)now->h / 2;
  if (s < 0.8f || s > 1.25f) return 0;
  *cam = (fg_camera){.s = s, .tx = (last->eye[0] - now->eye[0]) * 32 * b, .ty = (last->eye[1] - now->eye[1]) * 32 * b};
  if (fabsf(cam->tx) > W || fabsf(cam->ty) > H) return 0;
  if (s == 1) {
    cam->tx = lrintf(cam->tx), cam->ty = lrintf(cam->ty);
    cam->hx = floorf(cam->tx / 2), cam->hy = floorf(cam->ty / 2);
  }
  return 1;
}

static uint32_t fg_exact, fg_told, fg_voted;  // cameras known from the ground, from the clouds, from the sprites

// FN_FRAMEGEN=2, without a window; NVK_FG_WAIT=<ms>: as if its next image had to be waited for that long
static int fg_no_window(void) {
  static int ms = -1;
  if (ms < 0) ms = getenv("NVK_FG_WAIT") ? atoi(getenv("NVK_FG_WAIT")) : 0;
  if (ms) nanosleep(&(struct timespec){0, ms * 1000000L}, NULL), vks.acquire_ns += (uint64_t)ms * 1000000;
  return 1;
}

static const char *const fg_none[3] = {"another view", "another view, the ground drawn anew", "the first after one without"};  // whole itself

// The frame between is begun: where the camera went, room for its vertices, the reader told. As soon as the scene is whole
// (the camera from the ground or the clouds), else at the swap (from the sprites, all must be read). 0: there will be none.
static int fg_start(void) {
  fg_frame *now = &fg.f[fg.cur], *last = &fg.f[(fg.cur + 3 - fg.back) % 3];
  if (fg.kind != 1) fg_reader_post();
  if (fg.started || fg.broken || !last->ok || last->w != now->w || last->h != now->h || last->scene != now->scene) return fg.started;
  if (fg_camera_of_ground(last, now, &fg.cam)) fg_exact++;
  else if (fg_camera_of_clouds(last, now, &fg.cam)) fg_told++;
  else if (!fg.at_swap || fg.kind == 1) return 0;
  else {
    fg_reader_wait();
    if (atomic_load(&reader.failed) || !fg_find_camera(&last->sprites, &now->sprites, &fg.cam)) return 0;
    fg_voted++;
  }
  if (fg.kind == 1) return fg.started = 1;
  if (fg.kind == 2) fg_total = WARP_ROOM(fg_nat);  // the ways (nvk_warp.h)
  fg.mid = vk_alloc(fg_total ? fg_total : 256);  // the game's last sprites are in: the light pass has begun
  if (!fg.mid.ptr) return 0;
  reader.last = last;
  reader.cam = fg.cam;
  reader.to = fg.mid.ptr;
  reader.room = fg.mid.size;
  if (fg.four) {
    fg.ways = vk_alloc(WARP_ROOM(fg_nat));
    if (!fg.ways.ptr) return vk_retire(fg.mid), 0;
    reader.ways = fg.ways.ptr;
    reader.ways_room = fg.ways.size;
  }
  reader.quads = known.checked / 6;
  atomic_store(&reader.job, 1);
  fg_reader_wake();
  return fg.started = 1;
}

// At the swap, the game's picture is finished
static void fg_swap(void) {
  static int wanted = -1, test_left;
  static long test_at;
  static char test_path[256];
  if (wanted < 0) {
    const char *e = getenv("FN_FRAMEGEN"), *t = getenv("NVK_FG_TEST");
    wanted = e ? atoi(e) : 0;
    if (t && sscanf(t, "%255[^,],%ld,%d", test_path, &test_at, &test_left) == 3) fg.test = test_path, fg.back = getenv("NVK_FG_BACK") ? 1 : 2, wanted = 1;
  }
  long tick = app.game_ticks ? (long)app.game_ticks() : 0;
  if (fg.on) {
    fg_frame *now = &fg.f[fg.cur], *last = &fg.f[(fg.cur + 3 - fg.back) % 3];
    if (fg.phase != 3) fg.shown = 0;  // another scene: out of the game into the menu, whose ground is not kept
    if (!fg.broken && fg.phase != 3) fg.broken = "no world";
    if (fg.phase == 3 && fg.kind != 1) fx_read();
    if (!fg.broken && fg.serial != vk_frame_serial) fg.broken = "a readback";
    now->ok = 0;
    double t0 = ms_now();
    fg.at_swap = 1;
    int ready = !fg.broken && fg_start();
    fg.asked++;
    vk_image *shown = NULL, *ds;
    uint32_t w, h;
    int flip, rot;
    if (fg.test) {
      shown = fnvk_window_target(&flip, &rot, &ds, &w, &h);
      if (!fg_real) fg_real = vk_image_create(shown->format, VK_IMAGE_VIEW_TYPE_2D, shown->w, shown->h, 1, 1, 1);
    }
    int saves = fg.test && tick >= test_at && test_left > 0;
    fg_camera cam = fg.cam;
    if (ready) {
        double t2 = ms_now();
        int able = !fg_twice_on() || (fg.twice && fg.piece0 >= 0 && fg.piece1 > fg.piece0 && (!fg.four || fg.pieceg > fg.piecew));
        if (!able) fg_break("it was not in one piece");
        else if (fg.test ? saves : wanted == 2 ? fg_no_window() : fnvk_window_next(4)) {
          vk_image *next = NULL;
          if (fg.test) {  // this frame's picture is the next one's truth
            next = vk_image_create(shown->format, VK_IMAGE_VIEW_TYPE_2D, shown->w, shown->h, 1, 1, 1);
            copy_image(shown, 0, 0, 0, next, 0, 0, 0, shown->w, shown->h, 0);
          }
          if (!fg_play(last, now, &cam)) {
            fnvk_window_same();
            fg_break("it cannot be done twice");
          } else {
            if (fg.test) fg_reader_wait();
            else fnvk_later = reader.made > 0;  // the vertices may still be written: the reader sends it all
            fg.made++;
            if (app.stat_generated) app.stat_generated();
            fnvk_window_place(2);
            vk_image *put[3] = {0};  // a test: read at the end, that finishes the frame
#define FG_PUT(k) \
  if (fg.test && fg.four && (put[k] = vk_image_create(shown->format, VK_IMAGE_VIEW_TYPE_2D, shown->w, shown->h, 1, 1, 1))) copy_image(shown, 0, 0, 0, put[k], 0, 0, 0, shown->w, shown->h, 0)
            FG_PUT(1);
            for (int q = -1; (fg.four || fg.npu == 2) && q < 2; q += 2) {  // in time: a quarter, the half, three quarters, the game's own
              if (!fg.test && wanted != 2 && !fnvk_window_next(q < 0 ? 2 : 1)) break;
              if (!fg_quarter(last, now, &cam, q)) {
                fnvk_window_same();
                break;
              }
              fnvk_window_place(q < 0 ? 1 : 3);
              if (app.stat_generated) app.stat_generated();
              FG_PUT(q < 0 ? 0 : 2);
            }
            for (int k = 0; k < 3; k++)
              if (put[k]) fg_raw(k == 0 ? "quarter" : k == 1 ? "half" : "three", tick, put[k]), vk_image_destroy(put[k]);
          }
          if (fg.test) {
            nvk_log("frame generation test: tick %ld, camera %.0f %.0f zoom %.4f, %u sprites", tick, cam.tx, cam.ty, cam.s, now->sprites.n);
            fg_raw("real", tick, fg_real);
            fg_raw("made", tick, shown);
            copy_image(next, 0, 0, 0, fg_real, 0, 0, 0, shown->w, shown->h, 0);
            copy_image(next, 0, 0, 0, shown, 0, 0, 0, shown->w, shown->h, 0);
            vk_image_destroy(next);
            if (!--test_left) fg_write();
            shown = NULL;
          }
        }
        fg.ms_draw += ms_now() - t2;
    } else if (!fg.broken) fg.broken = fg_none[last->ok ? now->kept ? 0 : 1 : 2];
    vk_cmd_twice = 0;
    if (fg.started && fg.kind != 1) vk_retire(fg.mid);
    if (fg.started && fg.four) vk_retire(fg.ways);
    fg.started = fg.at_swap = 0;
    now->ok = !fg.broken || fg.broken == fg_none[0] || fg.broken == fg_none[1] || fg.broken == fg_none[2];
    if (shown) copy_image(shown, 0, 0, 0, fg_real, 0, 0, 0, shown->w, shown->h, 0);
    static double told;
    static struct {
      const char *s;
      unsigned n;
    } why[8];
    for (int i = 0; fg.broken && i < 8; i++)
      if (!why[i].s || why[i].s == fg.broken) {
        why[i].s = fg.broken;
        why[i].n++;
        break;
      }
    if (t0 - told > 5000 && fg.asked) {
      char list[300] = "";
      for (int i = 0, k = 0; i < 8 && why[i].s; i++) k = fn_catf(list, sizeof list, k, "; %s %u", why[i].s, why[i].n);
      fg_note("%llu of %llu frames have one between, %u draws, %u sprites and %u of effects; %.2f ms of the game's thread, %u done twice; the camera from the ground %u, the clouds %u, the sprites %u%s",
              (unsigned long long)fg.made, (unsigned long long)fg.asked, fg.n, now->sprites.n, fx_quads, fg.ms_draw / (double)(fg.made ? fg.made : 1),
              fg_done_twice, fg_exact, fg_told, fg_voted, list);
      if (fg.npu && npu.n) fg_note("the NPU: %u frames, %.2f ms each, at worst %.2f (%s)", npu.n, npu.ms / npu.n, npu.worst, npu_why());
      else if (fg.npu) fg_note("the NPU does not work: %s", npu_get() ? "no frame yet" : npu_why());
      npu.ms = npu.worst = npu.n = 0;
      fg_exact = fg_told = fg_voted = 0;
      told = t0;
      memset(why, 0, sizeof why);
      fg.made = fg.asked = 0;
      fg.ms_draw = 0;
      fg_done_twice = 0;
    }
  }
  int on = app.frame_gen ? app.frame_gen() : wanted, hz = on;
  static int many;  // the screen takes the newest at each refresh, any others are left out
  many = 0;
  if (on > 0 && wanted != 2) {  // a screen too slow for twice the frames would hold the game to half of its own
    int limit = app.fps_limit ? app.fps_limit() : 0;
    on = hz * 10 >= (limit > 0 ? limit : 60) * 18;
    // Always so where the screen can. In a queue the game waited for the screen to take each picture: in a battle at 120 Hz it made 31
    // frames a second, given freely and evenly 57 (2026-12-26).
    if (fnvk_can_free()) many = on = 1;
    static int told_hz;
    if (!on && told_hz != hz) fg_note("the screen has %d Hz, not enough for twice %d", hz, limit > 0 ? limit : 60);
    told_hz = on ? 0 : hz;
  }
  // for the log: what is shown of it, by seconds of steady play
  static double from, prev;
  static uint64_t shown0, frames0;
  static int told_n;
  double t = ms_now();
  if (!hz) told_n = 0;
  if (!on || fg.phase != 3 || t - prev > 250 || !from) from = t, shown0 = fnvk_shown, frames0 = vks.frames;
  prev = t;
  if (on && wanted != 2 && t - from > 3000) {
    double s = (t - from) / 1000;
    double ms[2];
    fnvk_steps(ms);
    // what holds it: the GPU (a frame's fence), the screen (an image of the window) or neither, then the processor
    static uint64_t fence0, acquire0, frames1;
    static double cpu0;
    struct timespec c;
    clock_gettime(CLOCK_THREAD_CPUTIME_ID, &c);
    double cpu = (double)c.tv_sec * 1e3 + (double)c.tv_nsec / 1e6, n = (double)(vks.frames - frames1 ? vks.frames - frames1 : 1);
    unsigned long busy = 0, all = 0, mhz = 0;
    FILE *g = fopen("/sys/class/kgsl/kgsl-3d0/gpubusy", "r");
    if (g) {
      if (fscanf(g, "%lu %lu", &busy, &all) != 2) busy = all = 0;
      fclose(g);
    }
    if ((g = fopen("/sys/class/kgsl/kgsl-3d0/clock_mhz", "r"))) {
      if (fscanf(g, "%lu", &mhz) != 1) mhz = 0;
      fclose(g);
    }
    // the system's own ceiling of the clock: it goes up and down as it likes (RedMagic outside its game mode: 525 of 1200 MHz)
    unsigned long top = 0, level = 0, f = 0;
    if ((g = fopen("/sys/class/kgsl/kgsl-3d0/max_pwrlevel", "r"))) {
      FILE *l = fopen("/sys/class/kgsl/kgsl-3d0/gpu_available_frequencies", "r");
      if (fscanf(g, "%lu", &level) == 1 && l)
        for (unsigned long i = 0; i <= level && fscanf(l, "%lu", &f) == 1; i++) top = f / 1000000;
      if (l) fclose(l);
      fclose(g);
    }
    if (told_n < 400 && frames1)
      fg_note("a frame of %ux%u: the game's thread works %.1f ms, waits %.1f for the GPU, %.1f for the screen; the GPU is busy %lu%% at %lu MHz, the system allows %lu; %u images%s, a frame is seen after %.0f ms, given %.1f late", fg.f[fg.cur].w, fg.f[fg.cur].h,
              (cpu - cpu0) / n, (double)(vks.fence_wait_ns - fence0) / 1e6 / n, (double)(vks.acquire_ns - acquire0) / 1e6 / n, all ? busy * 100 / all : 0, mhz, top, fnvk_images(), many ? " given freely" : " in a queue", fnvk_latency(), fnvk_lag());
    cpu0 = cpu, fence0 = vks.fence_wait_ns, acquire0 = vks.acquire_ns, frames1 = vks.frames;
    if (told_n++ < 400) fg_note("the game %.0f frames a second, the screen shows %.0f, it has %d Hz; one between stays %.1f ms, the game's %.1f", (double)(vks.frames - frames0) / s, (double)(fnvk_shown - shown0) / s, hz, ms[0], ms[1]);
    from = t, shown0 = fnvk_shown, frames0 = vks.frames;
  }
  on = on || fg.test;
  if (wanted == 2) on = 1;  // FN_FRAMEGEN=2: in proot, without a window (what it costs)
  if (on && !fg.test && wanted != 2 && !fnvk_window_shown()) on = 0;  // in the background
  int wish = on;
  static int held;  // its pictures are there
  if (!wish && held) {
    held = 0;
    fg_reader_wait();
    for (int i = 0; i < 3; i++) {
      for (int k = 0; k < 2; k++)
        if (fg.f[i].ground[k]) vk_image_destroy(fg.f[i].ground[k]);
      if (fg.f[i].world) vk_image_destroy(fg.f[i].world);
      if (fg.between) vk_image_destroy(fg.between), fg.between = NULL;
      free(fg.f[i].sprites.q);
      memset(&fg.f[i], 0, sizeof fg.f[i]);
    }
    fg_note("off");
  } else if (wish && !held) held = 1, fg_note("on, the screen has %d Hz, Android's times of frames %s", hz, vk.has_timing ? "there" : "missing");
  fnvk_frame_gen(wish && !fg.test ? 1 + (fg.four || fg.npu == 2) : 0, hz, many);
  fg.on = on;
  static int env_kind = -1;  // NVK_FG_KIND=0, 1, 2: without the app
  if (env_kind < 0) env_kind = getenv("NVK_FG_KIND") ? atoi(getenv("NVK_FG_KIND")) : 9;
  int kind = env_kind < 6 ? env_kind : app.frame_gen_kind ? app.frame_gen_kind() : 0;
  static int told4;
  int by_npu = kind == 4 ? 1 : kind == 5 ? 2 : 0, four = kind == 3 || by_npu == 2;
  if (four) {
    int limit = app.fps_limit ? app.fps_limit() : 0;
    if (!by_npu) kind = 0;
    if (wanted != 2 && !fg.test && !fnvk_can_free() && hz * 10 < (limit > 0 ? limit : 60) * 36) {
      if (told4 != hz) fg_note("the screen has %d Hz, not enough for four times %d: twice", hz, limit > 0 ? limit : 60);
      told4 = hz;
      four = 0;
    } else told4 = 0;
  }
  if (by_npu) npu_start(), by_npu = 1 + four, four = 0, kind = 1;  // until it is ready, and if it fails: the light one
  static int awake = 1;
  if (npu_get() && awake != (by_npu && on)) npu_clock(awake = by_npu && on);
  if (by_npu != fg.npu) fg_reader_wait(), fg_sender_wait(), fg.npu = by_npu, fg_note("the NPU: %s", by_npu == 2 ? "four frames" : by_npu ? "two frames" : "not asked");
  if (kind != fg.kind || four != fg.four) {
    fg_reader_wait();
    fg.kind = kind;
    fg.four = four;
    for (int i = 0; i < 3; i++) fg.f[i].ok = 0;
    fg_note("kind %d%s", kind, four ? ", four frames" : "");
  }
  fg.cur = (fg.cur + 1) % 3;
  fg.f[fg.cur].ok = 0;
  fg.n = 0;
  fg.phase = 0;
  fg.broken = NULL;
}
