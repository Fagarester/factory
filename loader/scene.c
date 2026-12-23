// The game's small scenes (the main menu's background, the tips, Factoriopedia: SimulationWidget) under the FPS
// limit. A loaded game catches up the ticks a slow frame missed (MainLoop::gameUpdateLoop); a scene makes one tick a
// frame (SimulationWidget::logic), so it went slower with the limit: 20 FPS, 20 UPS. The widget has its own count of
// ticks to make before the frame's one (its fast start); the missed ticks go there, as many as the limit itself
// costs: a phone slow without the limit gets no more work. The count's offset is read from the game's instructions
// (2.1.28: +972), another game version keeps its way.
#include <time.h>

#include "fn.h"

int fn_fps_limit(void);  // stats.c

static unsigned count_off;

static double now_s(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return (double)t.tv_sec + t.tv_nsec / 1e9;
}

static void scene_logic(uint8_t *widget) {
  static struct { uint8_t *widget; double last, due; } seen[4], *s;  // the game's own thread for scenes only
  static unsigned next;
  int limit = fn_fps_limit();
  if (limit <= 0 || limit >= 60) return;
  double now = now_s();
  s = NULL;
  for (int i = 0; i < 4; i++) if (seen[i].widget == widget) s = &seen[i];
  if (!s) s = &seen[next++ % 4], s->widget = widget, s->last = 0;
  double gap = now - s->last;
  s->last = now;
  if (gap > 0.5) {  // new, or not shown for a while
    s->due = 0;
    return;
  }
  s->due += gap * 60 - 1;  // the frame's own tick is made anyway
  double most = 60.0 / limit;
  if (s->due < 0) s->due = 0;
  if (s->due > most) s->due = most;
  uint32_t n = (uint32_t)(s->due + 0.001), *count = (uint32_t *)(widget + count_off);
  if (!n || *count) return;  // *count: the scene's fast start, or it is not running
  *count = n;
  s->due -= n;
}

void fn_scene_init(fn_image *img) {
  const char *name = "_ZN16SimulationWidget5logicEd";
  const Elf64_Sym *sym = fn_find_sym(img, name);
  if (!sym) return;
  const uint32_t *w = (const uint32_t *)((uintptr_t)img->base + sym->st_value);
  size_t n = sym->st_size / 4;
  unsigned off = 0, cleared = 0;
  for (size_t i = 0; i < n && i < 12 && !off; i++)  // ldr wN, [x0, #off]; the widget is still in x0
    if ((w[i] & 0xffc003e0u) == 0xb9400000u) off = ((w[i] >> 10) & 0xfff) * 4;
  for (size_t i = 0; i < n && i < 40 && off; i++)  // str wzr, [xN, #off]: a count used up
    if ((w[i] & 0xffc0001fu) == 0xb900001fu && ((w[i] >> 10) & 0xfff) * 4 == off) cleared++;
  if (cleared != 1) {
    fn_log("scenes: the count of ticks not found — one tick a frame");
    return;
  }
  count_off = off;
  if (!fn_hook_call(img, name, (void (*)(void))scene_logic)) fn_log("scenes: missed ticks made up (count at +%u)", off);
}
