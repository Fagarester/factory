// See app.h.
#include "app.h"

#include <dlfcn.h>

fnsdl_app app;

// libfnative.so in the app; in proot the fnative executable exports the same names (dlopen of the library by name
// finds nothing there: the global scope is asked then).
static void *find(void *lib, const char *name) {
  void *p = lib ? dlsym(lib, name) : NULL;
  return p ? p : dlsym(RTLD_DEFAULT, name);
}

void app_init(void) {
  static int done;
  if (done) return;
  done = 1;
  void *h = dlopen("libfnative.so", RTLD_NOW | RTLD_NOLOAD);
#define GET(field, name) app.field = (__typeof__(app.field))find(h, name)
  GET(fps_limit, "fn_fps_limit");
  GET(app_background, "fn_app_background");
  GET(background_run, "fn_background_run");
  GET(frame_gen, "fn_frame_gen");
  GET(effects_still, "fn_effects_still");
  GET(frame_gen_kind, "fn_frame_gen_kind");
  GET(surface_over, "fn_surface_over");
  GET(stat_generated, "fn_stat_generated");
  GET(stat_shown, "fn_stat_shown");
  GET(game_volume, "fn_game_volume");
  GET(sound_bits, "fn_sound_bits");
  GET(sound_samples, "fn_sound_samples");
  GET(sound_samples_done, "fn_sound_samples_done");
  GET(sound_file, "fn_sound_file");
  GET(graphics_seq, "fn_graphics_seq");
  GET(graphics_scale, "fn_graphics_scale");
  GET(graphics_gsr, "fn_graphics_gsr");
  GET(stat_frame, "fn_stat_frame");
  GET(text_input, "fn_text_input");
  GET(game_ticks, "fn_game_ticks");
  GET(tick_times, "fn_tick_times");
  GET(game_poll, "fn_game_poll");
  GET(game_symbol, "fn_game_symbol");
  GET(game_symbol_size, "fn_game_symbol_size");
  GET(game_symbols, "fn_game_symbols");
  GET(game_redirect, "fn_game_redirect");
  GET(game_redirect_at, "fn_game_redirect_at");
  GET(game_poke, "fn_game_poke");
  GET(game_patch, "fn_game_patch");
  GET(game_describe, "fn_game_describe");
#undef GET
}
