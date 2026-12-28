// What libfnsdl uses of the loader (libfnative.so in the app, the fnative executable in proot): looked up once, at
// SDL_DYNAPI_entry. Any entry may be NULL (an older loader, or a test without the app).
#pragma once
#include <stddef.h>
#include <stdint.h>

typedef struct {
  // values the app sets (loader/stats.c)
  int (*fps_limit)(void);
  int (*app_background)(void);
  int (*background_run)(void);
  int (*frame_gen)(void);
  int (*effects_still)(void);
  int (*frame_gen_kind)(void);
  float (*surface_over)(void);
  void (*stat_generated)(void);
  void (*stat_shown)(void);
  float (*game_volume)(void);
  int (*sound_bits)(void);  // loader/sound.c
  int (*sound_samples)(void ***list);
  void (*sound_samples_done)(void);
  int (*sound_file)(const char *name, char *out, size_t n);
  int (*graphics_seq)(void);
  float (*graphics_scale)(void);
  int (*graphics_gsr)(void);
  // reports to the app
  void (*stat_frame)(double ms);
  void (*text_input)(int active);
  uint64_t (*game_ticks)(void);
  int (*tick_times)(uint64_t *out, int max);  // the last ticks' start times, newest first (loader/tick.c)
  void (*game_poll)(void);  // the loader's work on the game's main thread
  // the game's code (loader/hook.c)
  void *(*game_symbol)(const char *name);
  size_t (*game_symbol_size)(const char *name);
  int (*game_symbols)(const char *prefix, void (*fn)(const char *, void *, size_t, void *), void *ctx);
  int (*game_redirect)(const char *name, void *to, void **orig);
  int (*game_redirect_at)(void *fn, void *to, void **orig);
  int (*game_poke)(void *at, void *value);
  int (*game_patch)(void *at, uint32_t expect, uint32_t insn);  // one instruction, if it is `expect`
  int (*game_describe)(const void *pc, char *out, size_t n);  // "symbol+offset" of a game address
} fnsdl_app;

extern fnsdl_app app;
void app_init(void);  // fills `app` (more than once: no effect)
