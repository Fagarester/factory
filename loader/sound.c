// Short sounds kept compressed ("Тесты" → "Звуки сжатыми в памяти", FN_SOUND_COMPRESSED=1, an experiment). The game
// loads each short sound (SampleSDL::load) through SDL_mixer's MIX_LoadAudioWithProperties with
// "SDL_mixer.audio.load.predecode" true: decoded whole at load, the PCM 10-30 times the .ogg (2.1.25 with Space Age:
// ~0.7 GB of RAM for the sounds, 2026-12-17). Here that true becomes false: the Ogg data stays as it is and SDL_mixer
// decodes it while the sound plays (more CPU in the audio thread). The spot is found by its instructions:
// adrp x1 / add x1 to the property's name, then mov w2, #1 before the call; another game version is left as is.
#include <stdlib.h>
#include <string.h>

#include "fn.h"

#define MOV_W2_1 0x52800022u
#define MOV_W2_0 0x2a1f03e2u  // mov w2, wzr

// the address an adrp (at pc) / add pair puts into its register, 0 when [a] [b] are not such a pair for x1
static uintptr_t adrp_add_x1(uintptr_t pc, uint32_t a, uint32_t b) {
  if ((a & 0x9f00001fu) != 0x90000001u || (b & 0xffc003ffu) != 0x91000021u) return 0;
  int64_t imm = ((int64_t)((a >> 5) & 0x7ffff) << 2) | ((a >> 29) & 3);
  if (imm & (1 << 20)) imm -= 1 << 21;
  return (pc & ~(uintptr_t)0xfff) + (uintptr_t)(imm << 12) + ((b >> 10) & 0xfff);
}

void fn_sound_init(fn_image *img) {
  const char *e = getenv("FN_SOUND_COMPRESSED");
  if (!e || atoi(e) != 1) return;
  const Elf64_Sym *s = fn_find_sym(img, "_ZN9SampleSDL4loadEv");
  if (!s || !s->st_size) {
    fn_log("sound: SampleSDL::load not found — short sounds stay decoded");
    return;
  }
  uint32_t *w = (uint32_t *)((uintptr_t)img->base + s->st_value);
  size_t n = s->st_size / 4;
  uintptr_t lo = (uintptr_t)img->base, hi = lo + img->span;
  for (size_t i = 0; i + 1 < n; i++) {
    uintptr_t str = adrp_add_x1((uintptr_t)&w[i], w[i], w[i + 1]);
    if (!str || str < lo || str >= hi || strcmp((const char *)str, "SDL_mixer.audio.load.predecode")) continue;
    for (size_t k = i + 2; k < i + 6 && k < n; k++)
      if (w[k] == MOV_W2_1) {
        w[k] = MOV_W2_0;
        fn_log("sound: short sounds kept compressed (SampleSDL::load+0x%zx: predecode false)", k * 4);
        return;
      }
  }
  fn_log("sound: no predecode setting found in SampleSDL::load — short sounds stay decoded");
}
