// The game from Steam (the one from factorio.com has none of this): it asks Steam's own library, which has nothing to
// talk to here. It is answered "Steam does not run" and goes on, as with a Steam client that is off. The names are in
// shim.c's table. Its notice about that at every start (MainLoop::run, "could-not-init-steam") is taken out: the app
// does Steam's part itself (the saves, the versions, the sign-in to factorio.com).
#include "fn.h"

#include <string.h>

uint64_t fn_steam_none(void) { return 0; }
int fn_steam_init_api(const char *versions, char *err) {
  (void)versions;
  if (err) strcpy(err, "no Steam client here");  // SteamErrMsg: 1024 bytes
  return 2;  // k_ESteamAPIInitResult_NoSteamClient
}
void *fn_steam_context(void **data) {  // {initializer, counter, the interface: none}
  void *a = fn_achieve_context();
  return a ? a : data + 2;
}

// ldr x8, [x0]; ldr x8, [x8, #136] (#128 in 2.1.19); blr x8; tbnz w0, #0, on — "Steam is there: no notice"; then the
// notice: Logging::log(file, line, 7, ...). Made to go on always.
void fn_steam_patch(fn_image *img) {
  if (!fn_find_symbol(img, "_ZN12SteamContext22getAuthTicketForWebApiEv")) return;  // the game from factorio.com
  const Elf64_Sym *s = fn_find_sym(img, "_ZN8MainLoop3runERKN10Filesystem4PathES3_bbSt8functionIFvvEES3_NS_9HeavyModeE");
  uint32_t *w = s ? (uint32_t *)((uintptr_t)img->base + s->st_value) : NULL, *hit = NULL;
  int found = 0;
  for (size_t i = 0; w && i + 10 <= s->st_size / 4; i++)
    if (w[i] == 0xf9400008u && (w[i + 1] & 0xffc003ffu) == 0xf9400108u && w[i + 2] == 0xd63f0100u && (w[i + 3] & 0xfff8001fu) == 0x37000000u &&
        (w[i + 8] & 0xffe0001fu) == 0x52800001u && w[i + 9] == 0x528000e2u) {
      hit = &w[i + 3];
      found++;
    }
  if (found != 1) {
    fn_log("Steam: %d places of the notice, 1 expected — it stays", found);
    return;
  }
  *hit = 0x14000000u | ((*hit >> 5) & 0x3fffu);  // tbnz's distance (forward) as a plain branch's
  fn_log("Steam: the game goes without it");
}
