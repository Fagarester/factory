#pragma once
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
