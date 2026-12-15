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
