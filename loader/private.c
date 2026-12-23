// The game's player-data.json holds the player's key to factorio.com. The game folder is on the shared storage, open to
// every app with access to all files, so the file lives in the app's own storage instead: the game's file calls for
// <write data>/player-data* (a temporary one too) go to FN_PRIVATE_DIR. The app moves a file
// that is already there (FactorioLogin.takeIn). Without the two variables nothing changes.
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include "fn.h"

static const char *game_dir, *own_dir;
static size_t game_len;

void fn_private_init(void) {
  const char *g = getenv("FN_WRITE_DIR"), *o = getenv("FN_PRIVATE_DIR");
  if (!g || !*g || !o || !*o || access(o, W_OK)) return;
  game_dir = strdup(g);
  own_dir = strdup(o);
  game_len = strlen(game_dir);
  while (game_len > 1 && game_dir[game_len - 1] == '/') game_len--;
  fn_log("player data: in the app's own storage");
}

// Where a file of the game is: `buf` for the player's data, else `p` itself.
const char *fn_private_path(const char *p, char *buf) {
  if (!own_dir || !p || strncmp(p, game_dir, game_len) || p[game_len] != '/') return p;
  const char *name = p + game_len;
  while (*name == '/') name++;
  if (strncmp(name, "player-data", 11) || strchr(name, '/')) return p;
  if (snprintf(buf, PATH_MAX, "%s/%s", own_dir, name) >= PATH_MAX) return p;
  return buf;
}

#define OWN(p) char b_##p[PATH_MAX]; p = fn_private_path(p, b_##p)

int fn_p_openat(int dir, const char *p, int flags, ...) {
  int mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap;
    va_start(ap, flags);
    mode = va_arg(ap, int);
    va_end(ap);
  }
  OWN(p);
  return openat(dir, p, flags, mode);
}
int fn_p_stat(const char *p, struct stat *st) { OWN(p); return stat(p, st); }
int fn_p_lstat(const char *p, struct stat *st) { OWN(p); return lstat(p, st); }
int fn_p_access(const char *p, int mode) { OWN(p); return access(p, mode); }
int fn_p_rename(const char *p, const char *to) { OWN(p); OWN(to); return rename(p, to); }
int fn_p_remove(const char *p) { OWN(p); return remove(p); }
int fn_p_unlink(const char *p) { OWN(p); return unlink(p); }
int fn_p_truncate(const char *p, off_t n) { OWN(p); return truncate(p, n); }
int fn_p_chmod(const char *p, mode_t m) { OWN(p); return chmod(p, m); }
int fn_p_fchmodat(int dir, const char *p, mode_t m, int flags) { OWN(p); return fchmodat(dir, p, m, flags); }
int fn_p_chown(const char *p, uid_t u, gid_t g) { OWN(p); return chown(p, u, g); }
int fn_p_utimensat(int dir, const char *p, const struct timespec t[2], int flags) { OWN(p); return utimensat(dir, p, t, flags); }
