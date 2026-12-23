// What the ASTC atlases' three files share: astc.c (the atlases), astc_mips.c (their mipmaps kept on disk), astc_diag.c
// (the diagnosis of the game's atlas cache).
#pragma once
#include <GLES3/gl32.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stddef.h>
#include <stdint.h>

// ---- astc.c
#define MAX_OWNED 256
typedef struct {
  GLuint name;
  GLenum bc;      // the game's format
  int w, h;       // level 0
  int pending;    // writes not uploaded yet
  int seq;        // the how-many-th atlas of the run (the diagnosis matches atlases of two starts by it)
  uint64_t hash;  // of its level 0 blocks as in the game's cache, 0: not known (the mipmaps' cache)
  uint8_t *edge[16][2];  // a level's last block row [0] / column [1] when partial (edge_upload), GL thread
} astc_atlas;
extern astc_atlas astc_own[MAX_OWNED];
extern int astc_nown;
extern pthread_mutex_t astc_lock;  // of the atlases and the writes' queue
extern atomic_int astc_pending;    // writes queued or encoded, not uploaded
// the Vulkan renderer's (else NULL): blocks into a level; a level read back
extern void (*astc_vk_put)(unsigned name, int level, int x, int y, int w, int h, const uint8_t *blocks, size_t size);
extern int (*astc_vk_get)(unsigned name, int level, uint8_t *blocks, size_t size);
astc_atlas *astc_find(GLuint name);
double astc_now(void);
GLuint astc_bind(GLuint tex);  // OpenGL ES: into GL_TEXTURE_2D; what was bound
void astc_drain(GLuint wait_tex);
void astc_put_level(astc_atlas *o, GLint level, int lw, int lh, const uint8_t *blocks);
GLenum astc_gl_read_level(astc_atlas *o, int level, int lw, int lh, uint8_t *blocks, int piece, int finish);

// ---- astc_mips.c
void astc_mips_init(void);
void astc_mips_keep(astc_atlas *o, int level, int x, int y, int w, int h, const uint8_t *blocks, size_t size);
void astc_mips_report(double t);

// ---- astc_diag.c (FN_ASTC_DIAG; without it these do nothing)
extern int astc_diag_fd;  // -1: off
extern unsigned long astc_diag_alt_ok[3];  // other ways of reading that were right
void astc_diag_init(void);
void astc_spool_put(unsigned tex, int level, int lw, int lh, int x, int y, int w, int h, const uint8_t *blocks,
                    int rb);
long astc_spool_check(unsigned tex, int level, int lw, int lh, uint8_t *blocks, const char *how, int fix);
void astc_spool_forget(unsigned tex);
void astc_diag_count(long bad, long blocks);
void astc_diag_idle(double t, unsigned long writes, unsigned long saved, unsigned long cached);
