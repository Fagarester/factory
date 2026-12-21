#pragma once
#include <stddef.h>
#include <stdint.h>
// ASTC 8x8 sprite atlases (in progress): tex/astc.c.

/** At GL start: FN_ASTC=8x8 / 8x8a (or FN_ASTC_ALIGN=8 alone) makes the game's atlas packer use 8-pixel cells. */
void tex_astc_init(void);
/** The packer's cell in pixels now (4: the game's own). */
int tex_astc_align(void);
/** FN_ASTC=8x8 / 8x8a and the game as known: its atlases are held as ASTC 8x8. */
int tex_astc_active(void);
/** The game's GL function name: our adapter around next (the function it would get), or next itself. */
void *tex_astc_wrap(const char *name, void *next, void *(*driver)(const char *));
/** Once a frame: a line in the tex log when all writes are done. */
void tex_astc_report(void);
// a BC block the game wrote (dst) and the 4x4 RGBA pixels it was made of
typedef struct {
  const uint8_t *dst;
  uint8_t px[64];
} tex_src_block;
// The blocks of one compression of the game (tex/direct.c), bytes 8 (BC1) or 16 (BC3) a block: kept until those BC
// bytes are uploaded into an ASTC atlas, which is then encoded from these pixels.
void tex_astc_source_add(const tex_src_block *b, size_t n, int bytes);
// CPU time of the game's compressions with their pixels kept (tex/direct.c), ns
extern unsigned long long tex_src_compress_ns;

// ---- the Vulkan renderer (nvk_res.c): ASTC atlases there, the blocks put by nvk
// put(name, level, x, y, w, h, blocks, size): ASTC 8x8 blocks of that region (partial blocks only at the level's edge);
// get(name, level, blocks, size): a whole level read back (the diagnosis), 1 = done
void tex_astc_vk_init(void (*put)(unsigned, int, int, int, int, int, const uint8_t *, size_t),
                      int (*get)(unsigned, int, uint8_t *, size_t));
// 1: the BC1 / BC3 texture being made is an atlas to hold as ASTC (Atlas::createBitmap up the call chain)
int tex_astc_vk_atlas(int bc3);
void tex_astc_vk_new(unsigned name, int bc3, int w, int h);
// the game's BC blocks of a region (tightly packed); 1 = taken (encoded on the workers, put later)
int tex_astc_vk_write(unsigned name, int level, int x, int y, int w, int h, const uint8_t *data, size_t size);
// every pending write put (before a draw, a readback)
void tex_astc_finish(void);
void tex_astc_vk_forget(unsigned name);
size_t tex_astc_vk_level_blocks(int w, int h);
// the game's atlas cache: a level's ASTC blocks as the header + blocks in place of its BC bytes (size); 0 = too small
int tex_astc_vk_cache(unsigned name, int w, int h, uint8_t *blocks, uint8_t *out, size_t size);
// FN_ASTC_DIAG: a line into astc-diag.txt (the launcher's diagnostic run)
void tex_astc_diag_note(const char *fmt, ...);
