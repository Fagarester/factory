// ASTC encoding (astc_enc.cpp): RGBA8 rows of w pixels -> blocks of bx x by, 16 bytes each, on the calling thread.
#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif
// 1 on success; out holds ceil(w/bx) * ceil(h/by) * 16 bytes. preset: -1 lean (12 Mpx/s a core), -2 lean to 30 dB, 0 fastest, 1 fast, 2 medium.
int fn_astc_encode(const uint8_t *rgba, int w, int h, int bx, int by, int srgb, int preset, uint8_t *out,
                   size_t out_size);
// Frees the calling thread's encoder contexts (they come back on its next encode).
void fn_astc_release(void);
// blocks -> RGBA8 (checks)
int fn_astc_decode(const uint8_t *blocks, size_t size, int w, int h, int bx, int by, int srgb, uint8_t *rgba);
#ifdef __cplusplus
}
#endif
