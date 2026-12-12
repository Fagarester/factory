#pragma once
// GPU memory the game asks for (FN_GL_MEM=1): fngl_mem.c.

int fngl_mem_on(void);
/** The game's function name: a counting wrapper around next (the function it would get), or next itself. */
void *fngl_mem_wrap(const char *name, void *next, void *(*driver)(const char *));
/** Once a frame: the report every 10 s when the total changed. */
void fngl_mem_frame(void);
/** A texture's (texture != 0) or renderbuffer's format and size, "?" when not counted. */
void fngl_mem_describe(int texture, unsigned name, char *out, unsigned long n);
