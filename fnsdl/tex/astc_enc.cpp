// ASTC encoding of one image (tex/astc.c): ARM's astcenc 5.7.1 (work/astcenc, Apache 2.0; tools/build-astcenc.sh).
// One single-threaded context per calling thread and block size: the workers of tex/astc.c encode different sprites
// at the same time.
#include "astc_enc.h"

#include <vector>

#include "astcenc.h"

namespace {
struct ctx_entry {
  int bx, by, srgb, preset;
  astcenc_context *ctx;
};
thread_local std::vector<ctx_entry> contexts;

float preset_of(int p) { return p >= 2 ? ASTCENC_PRE_MEDIUM : p == 1 ? ASTCENC_PRE_FAST : ASTCENC_PRE_FASTEST; }

astcenc_context *context_for(int bx, int by, int srgb, int preset) {
  for (auto &c : contexts)
    if (c.bx == bx && c.by == by && c.srgb == srgb && c.preset == preset) return c.ctx;
  astcenc_config cfg;
  if (astcenc_config_init(srgb ? ASTCENC_PRF_LDR_SRGB : ASTCENC_PRF_LDR, (unsigned)bx, (unsigned)by, 1,
                          preset_of(preset), 0, &cfg) != ASTCENC_SUCCESS)
    return nullptr;
  if (preset < 0) {
    // The lean search: the first block found is taken (tune_db_limit 0), one partition, few block modes. On a game
    // sprite (8x8, this phone): 12.3 Mpx/s a core at 24.6 dB against "fastest" 0.5 Mpx/s at 28.0 dB; every other
    // knob alone left it at 0.5-0.8 Mpx/s (2026-12-12, /root/work-astc bench).
    cfg.tune_partition_count_limit = 1;
    cfg.tune_block_mode_limit = 10;
    cfg.tune_refinement_limit = 1;
    cfg.tune_candidate_limit = 1;
    cfg.tune_2plane_early_out_limit_correlation = 0.0f;
    cfg.tune_db_limit = 0.0f;
    // -2: the same, but searching on until 30 dB. For the game's YCoCg-DXT atlases ("high-quality" texture
    // compression): luma in alpha, chroma scaled by blue; the first block found left colored speckles there (24.8 dB,
    // 6.7 % of pixels off by > 40/255 in the shader's RGB), this one 29.8 dB, 1.4 % at a third of the speed.
    if (preset == -2) cfg.tune_db_limit = 30.0f;
  }
  astcenc_context *ctx = nullptr;
  if (astcenc_context_alloc(&cfg, 1, &ctx, nullptr) != ASTCENC_SUCCESS) return nullptr;
  contexts.push_back({bx, by, srgb, preset, ctx});
  return ctx;
}
}  // namespace

extern "C" int fn_astc_encode(const uint8_t *rgba, int w, int h, int bx, int by, int srgb, int preset, uint8_t *out,
                              size_t out_size) {
  astcenc_context *ctx = context_for(bx, by, srgb, preset);
  if (!ctx) return 0;
  void *slice = const_cast<uint8_t *>(rgba);
  astcenc_image img{(unsigned)w, (unsigned)h, 1, ASTCENC_TYPE_U8, &slice};
  const astcenc_swizzle sw{ASTCENC_SWZ_R, ASTCENC_SWZ_G, ASTCENC_SWZ_B, ASTCENC_SWZ_A};
  astcenc_error e = astcenc_compress_image(ctx, &img, &sw, out, out_size, 0);
  astcenc_compress_reset(ctx);
  return e == ASTCENC_SUCCESS;
}

extern "C" int fn_astc_decode(const uint8_t *blocks, size_t size, int w, int h, int bx, int by, int srgb,
                              uint8_t *rgba) {
  astcenc_context *ctx = context_for(bx, by, srgb, 0);
  if (!ctx) return 0;
  void *slice = rgba;
  astcenc_image img{(unsigned)w, (unsigned)h, 1, ASTCENC_TYPE_U8, &slice};
  const astcenc_swizzle sw{ASTCENC_SWZ_R, ASTCENC_SWZ_G, ASTCENC_SWZ_B, ASTCENC_SWZ_A};
  astcenc_error e = astcenc_decompress_image(ctx, blocks, size, &img, &sw, 0);
  astcenc_decompress_reset(ctx);
  return e == ASTCENC_SUCCESS;
}

extern "C" void fn_astc_release(void) {
  for (auto &c : contexts) astcenc_context_free(c.ctx);
  contexts.clear();
  contexts.shrink_to_fit();
}
