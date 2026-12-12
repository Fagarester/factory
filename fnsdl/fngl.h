// GL function table for Factorio's glad loader: GLES 3.2 driver functions
// directly, plus small adapters where desktop GL 3.3 core differs.
#pragma once

void fngl_init(void *(*egl_get_proc)(const char *));
/* Desktop GL version reported to the game: 4.1, or FNGL_GL_VERSION ("3.3"). */
void fngl_reported_version(int *major, int *minor);
void *fngl_get_proc(const char *name);
// the texture / sampler binding filter forgets what it saw (our own code bound something: fngl.c)
void fngl_bind_cache_reset(void);
// GPU time per render pass (FN_GPU_PASSES=1): a draw framebuffer bound; the frame ends
void fngl_pass_mark(unsigned target, unsigned fbo);
void fngl_pass_frame_end(void);
void fngl_pass_bound(unsigned target, unsigned fbo);  // after the real glBindFramebuffer (FN_GPU_PASSES)
