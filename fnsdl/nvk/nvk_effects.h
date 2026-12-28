// Smoke, fire, explosions, sparks and debris by the names of their files. In a battle they are most of what is drawn and most of the
// generator's work, and nobody follows a single puff: in the frame between they stay as in the game's own, moved with the world.
// Part of nvk_draw.c, included by nvk_fg.h.
//
// The game keeps where each file went in the atlases (its atlas window names the file under the mouse) and has a function that
// walks all of them: AtlasSystem::forEachSpriteRegistration. The layout is read from its code or checked; not as known: no effects.
#define FX_WALK "_ZNK11AtlasSystem25forEachSpriteRegistrationERKSt8functionIFvRK11VideoBitmapRK18SpriteRegistrationEE"
#define FX_HOVER "_ZNK16AtlasImageBitmap20getHoveredSourceFileB5cxx11Ev"
#define FX_CALLER "_ZN17AtlasImageTooltip13updateContentEv"  // calls the walk
#define FX_CELL 4  // pixels of an atlas

typedef struct {
  uint32_t w, h;  // cells
  uint8_t *bits;
  float tw, th;   // the atlas in cells
} fx_atlas;
static fx_atlas *fx_of;  // by the texture's name
static uint32_t fx_n, fx_files;
static struct {  // the pieces of the health bars, for the pairs
  uint32_t tex;
  float u0, v0, u1, v1;
} fx_pip[32];
static uint32_t fx_npips;
static const char *fx_last;  // a file has many pictures, one after another

static int fx_level;  // 1: these; 2: the blood and the guts of a battle too (up to 30000 at once over a nest that is overrun)
static int fx_is(const char *path) {
  static const char *const yes[] = {"smoke", "/fire-flame", "explosion/", "/sparks", "spark-particle", "pole-sparks", "/fog", "dust",
                                    "explosion-particle", "metal-particle", "stone-particle", "glass-particle", "mechanical-components-particle",
                                    "cable-and-electronics-particle", "wooden-particle", "rail-tie-particle", "branch-particle", "leaf-particle",
                                    "vegetation-particle", NULL};
  // what is shot, and icons and the like that only bear the name
  static const char *const no[] = {"gunshot", "projectile", "/icons/", "/technology/", "/item", "/gui/", "/decorative/", "/achievement/", NULL};
  for (int i = 0; no[i]; i++)
    if (strstr(path, no[i])) return 0;
  for (int i = 0; yes[i]; i++)
    if (strstr(path, yes[i])) return 1;
  return fx_level > 1 && (strstr(path, "blood-particle") || strstr(path, "guts-entrails-particle"));
}

static void fx_one(const void *any, const uint8_t *bitmap, const uint8_t *reg) {  // as the function of a std::function
  (void)any;
  const char *const *name = *(const char *const *const *)(reg + 32);
  if (!bitmap || !name || !*name) return;
  static int is;  // 1: an effect, 2: a piece of a bar
  if (*name != fx_last) fx_last = *name, is = strstr(fx_last, "/health-bar") ? 2 : fx_level > 0 && fx_is(fx_last);
  if (!is) return;
  if (F32(bitmap, BM_KIND) == 2) bitmap = FP(bitmap, BM_NAME);
  uint32_t tex = bitmap ? F32(bitmap, BM_NAME) : 0;
  nvk_tex *t = tex ? nvk_tex_get(tex) : NULL;
  if (!t || !t->img || tex > 1u << 20) return;
  if (is == 2) {
    float W = (float)t->img->w, H = (float)t->img->h, x = (float)*(const int32_t *)(reg + 24), y = (float)*(const int32_t *)(reg + 28);
    if (fx_npips < sizeof fx_pip / sizeof *fx_pip) {
      fx_pip[fx_npips].tex = tex, fx_pip[fx_npips].u0 = x / W, fx_pip[fx_npips].v0 = y / H;
      fx_pip[fx_npips].u1 = (x + *(const uint16_t *)(reg + 64)) / W, fx_pip[fx_npips++].v1 = (y + *(const uint16_t *)(reg + 66)) / H;
    }
    return;
  }
  if (tex >= fx_n) {
    fx_atlas *a = realloc(fx_of, (tex + 64) * sizeof *a);
    if (!a) return;
    memset(a + fx_n, 0, (tex + 64 - fx_n) * sizeof *a);
    fx_of = a, fx_n = tex + 64;
  }
  fx_atlas *a = &fx_of[tex];
  if (!a->bits) {
    a->w = (t->img->w + FX_CELL - 1) / FX_CELL, a->h = (t->img->h + FX_CELL - 1) / FX_CELL;
    a->tw = (float)t->img->w / FX_CELL, a->th = (float)t->img->h / FX_CELL;
    if (!(a->bits = calloc((size_t)a->w * a->h / 8 + 1, 1))) return;
  }
  int32_t x = *(const int32_t *)(reg + 24), y = *(const int32_t *)(reg + 28);
  uint32_t w = *(const uint16_t *)(reg + 64), h = *(const uint16_t *)(reg + 66);
  if (x < 0 || y < 0) return;
  for (uint32_t cy = (uint32_t)y / FX_CELL; cy * FX_CELL < (uint32_t)y + h && cy < a->h; cy++)
    for (uint32_t cx = (uint32_t)x / FX_CELL; cx * FX_CELL < (uint32_t)x + w && cx < a->w; cx++) a->bits[(cy * a->w + cx) / 8] |= (uint8_t)(1 << (cy * a->w + cx) % 8);
  fx_files++;
}

// The walk, and where the game's global keeps the atlases; 0: not as known
static int fx_find(void (**walk)(const void *, const void *), uint32_t *at) {
  const uint32_t *f = nvk_sym(FX_WALK), *h = nvk_sym(FX_HOVER), *c = nvk_sym(FX_CALLER);
  if (!f || !h || !c || !nvk_sym("global")) return 0;
  // of a registration: x, y (+24, +28), the file's name (+32), w, h (+64, +66)
  static const uint32_t need[] = {0xb9401800, 0xb9401c00, 0xf9401000, 0x79408000, 0x79408400};
  size_t n = nvk_sym_size(FX_HOVER) / 4;
  for (size_t i = 0; i < sizeof need / sizeof *need; i++) {
    size_t k = 0;
    while (k < n && (h[k] & 0xfffffc00u) != need[i]) k++;
    if (k == n) return 0;
  }
  n = nvk_sym_size(FX_CALLER) / 4;
  for (size_t k = 9; k < n; k++) {
    if (c[k] >> 26 != 0x25) continue;  // bl
    int32_t off = (int32_t)(c[k] << 6) >> 6;
    if (c + k + off != f) continue;
    for (size_t b = k - 1; b >= k - 8; b--)
      if ((c[b] & 0xffc0001fu) == 0xf9400000u) {  // ldr x0, [global, #at]
        *at = (c[b] >> 10 & 0xfff) * 8;
        *walk = (void (*)(const void *, const void *))(uintptr_t)f;
        return 1;
      }
  }
  return 0;
}

// While a frame of the world is finished, so the atlases are whole; again when the game has made them anew
static void fx_read(void) {
  static int known;  // -1: it cannot be
  static void (*walk)(const void *, const void *);
  static uint32_t at;
  static void *seen[4];
  static int level = -1;
  if (known < 0) return;
  if (!known) {
    known = fx_find(&walk, &at) ? 1 : -1;
    if (known < 0) return fg_note("the effects are not known in this game: they are done as all the rest");
  }
  uint8_t *global = *(uint8_t **)nvk_sym("global"), *all = global ? *(uint8_t **)(global + at) : NULL;
  if (!all) return;
  void **from = *(void ***)(all + 64), **to = *(void ***)(all + 72);
  void *now[4] = {all, from, to, from != to ? *from : NULL};
  if (from == to || (level == fx_level && !memcmp(seen, now, sizeof now))) return;
  memcpy(seen, now, sizeof now);
  level = fx_level;
  fg_reader_wait();  // it looks into them
  for (uint32_t i = 0; i < fx_n; i++) free(fx_of[i].bits);
  if (fx_n) memset(fx_of, 0, fx_n * sizeof *fx_of);
  fx_files = fx_npips = 0;
  fx_last = NULL;
  double t = ms_now();
  const void *fn[4] = {NULL, NULL, (const void *)(uintptr_t)fx_one, (const void *)(uintptr_t)fx_one};  // a std::function
  walk(all, fn);
  fg_note("%u pictures of effects, found in %.0f ms", fx_files, ms_now() - t);
}

static inline const fx_atlas *fx_atlas_of(const nvk_pso *p, const uint32_t *tex) {
  for (int b = 0; b < p->nbind; b++)
    if (p->slot[b] >= 0 && tex[b] && tex[b] < fx_n && fx_of[tex[b]].bits) return &fx_of[tex[b]];
  return NULL;
}

static inline int fx_is_pip(float u, float v) {  // of a texture that has them
  for (uint32_t i = 0; i < fx_npips; i++)
    if (u > fx_pip[i].u0 && u < fx_pip[i].u1 && v > fx_pip[i].v0 && v < fx_pip[i].v1) return 1;
  return 0;
}

static inline int fx_at(const fx_atlas *a, float u, float v) {
  int x = (int)(u * a->tw), y = (int)(v * a->th);
  if (x < 0 || y < 0 || (uint32_t)x >= a->w || (uint32_t)y >= a->h) return 0;
  uint32_t i = (uint32_t)y * a->w + (uint32_t)x;
  return a->bits[i / 8] >> i % 8 & 1;
}
