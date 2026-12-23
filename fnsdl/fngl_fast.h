#pragma once
// Calls that change nothing are not passed on, and depth/stencil that no pass tests is not attached (fngl_fast.c).
void *fngl_fast_wrap(const char *name, void *next, void *(*driver)(const char *));
void fngl_fast_reset(void);  // our own binds or a new context: what is bound is not known any more
void fngl_fast_frame(void);  // after a swap, the game's context current
