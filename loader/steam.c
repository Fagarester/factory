// The game from Steam (the one from factorio.com has none of this): it asks Steam's own library, which has nothing to
// talk to here. It is answered "Steam does not run" and goes on, as with a Steam client that is off. The names are in
// shim.c's table. Its notice about that at every start (MainLoop::run, "could-not-init-steam") is taken out: the app
// does Steam's part itself (the saves, the versions, the sign-in to factorio.com).
#include "fn.h"

#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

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

// SteamContextInterface::writeCloudFile(std::string const& name, std::string const& text, bool): the game from Steam writes its
// achievements.dat and player-data.json (what the player has set) through Steam alone; without Steam the function does nothing,
// and the game began anew at every start. Written here into its folder. player-data.json it reads from there itself when there is
// no cloud; the achievements it asks of the cloud only (cloudFileExists, readCloudFile): answered from the folder too.
typedef struct {
  const char *text;
  size_t size;
} game_string;  // std::string's first two fields

static int path_of(const game_string *name, char path[PATH_MAX]) {
  const char *dir = getenv("FN_WRITE_DIR");
  if (!dir || !*dir || !name->size || name->text[0] == '.' || strpbrk(name->text, "/\\")) return 0;
  return snprintf(path, PATH_MAX, "%s/%s", dir, name->text) < PATH_MAX;
}

static int achievements(const game_string *name, char path[PATH_MAX]) {
  return !strncmp(name->text, "achievements", 12) && path_of(name, path);
}

static uint64_t file_exists(void *self, const game_string *name) {
  (void)self;
  char path[PATH_MAX];
  struct stat st;
  return achievements(name, path) && !stat(path, &st) && S_ISREG(st.st_mode) && st.st_size > 0;
}

// A std::string with its text on the heap, whatever its length: it does not point into itself then. The game frees it.
typedef struct {
  char *text;
  size_t size, room, unused;
} new_string;
static void *(*game_new)(size_t);

static new_string read_file(void *self, const game_string *name) {
  (void)self;
  char path[PATH_MAX];
  struct stat st;
  new_string s = {NULL, 0, 31, 0};
  FILE *f = achievements(name, path) ? fopen(path, "rb") : NULL;
  if (f && !fstat(fileno(f), &st) && st.st_size > 31 && st.st_size < 64 << 20) s.room = (size_t)st.st_size;
  s.text = game_new(s.room + 1);
  if (f) {
    s.size = fread(s.text, 1, s.room, f);
    fclose(f);
  }
  s.text[s.size] = 0;
  fn_log("Steam's files: %s read, %zu bytes", name->text, s.size);
  return s;
}

static uint64_t write_file(void *self, const game_string *name, const game_string *text, int log) {
  (void)self, (void)log;
  char path[PATH_MAX], part[PATH_MAX], own[PATH_MAX], own_part[PATH_MAX];
  if (!path_of(name, path) || snprintf(part, sizeof part, "%s.fnative", path) >= (int)sizeof part) return 0;
  const char *to = fn_private_path(path, own), *from = fn_private_path(part, own_part);  // the sign-in: not in the shared folder
  FILE *f = fopen(from, "wb");
  if (!f) {
    fn_log("Steam's files: %s cannot be written: %s", name->text, strerror(errno));
    return 0;
  }
  int ok = fwrite(text->text, 1, text->size, f) == text->size && !fflush(f) && !fsync(fileno(f));
  ok = !fclose(f) && ok && !rename(from, to);
  if (!ok) unlink(from);
  fn_log("Steam's files: %s %s, %zu bytes", name->text, ok ? "kept here" : "not written", text->size);
  if (!strcmp(name->text, "achievements.dat")) fn_achieve_flush();  // the counters with it
  return (uint64_t)ok;
}

static void files_init(fn_image *img) {
#define STR "NSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEE"
  static const struct {
    const char *name;
    void *to;
  } f[] = {{"_ZNK21SteamContextInterface14writeCloudFileERK" STR "S7_b", (void *)write_file},
           {"_ZNK21SteamContextInterface13readCloudFileERK" STR, (void *)read_file},
           {"_ZNK21SteamContextInterface15cloudFileExistsERK" STR, (void *)file_exists}};
  game_new = (void *(*)(size_t))fn_find_symbol(img, "_Znwm");
  int ok = game_new != NULL;
  for (int i = 0; i < 3; i++) ok = ok && fn_achieve_alone(img, f[i].name);
  for (int i = 0; ok && i < 3; i++) ok = !fn_game_redirect(f[i].name, f[i].to, NULL);
  fn_log("Steam's files: %s", ok ? "kept in the game's folder" : "NOT kept in this game version");
}

// ldr x8, [x0]; ldr x8, [x8, #136] (#128 in 2.1.19); blr x8; tbnz w0, #0, on — "Steam is there: no notice"; then the
// notice: Logging::log(file, line, 7, ...). Made to go on always.
void fn_steam_patch(fn_image *img) {
  if (!fn_find_symbol(img, "_ZN12SteamContext22getAuthTicketForWebApiEv")) return;  // the game from factorio.com
  files_init(img);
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
