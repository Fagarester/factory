// loader/private.c on this machine: tests/private/run.sh
#include <assert.h>
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include "../../loader/fn.h"



static int n;
static void to(const char *p, const char *want) {
  char b[PATH_MAX];
  const char *r = fn_private_path(p, b);
  if (strcmp(r, want)) printf("FAILED %s -> %s, not %s\n", p, r, want), exit(1);
  n++;
}

int main(void) {
  char d[] = "/tmp/fn-private-XXXXXX";
  assert(mkdtemp(d) && !chdir(d) && !mkdir("game", 0700) && !mkdir("own", 0700));
  to("game/player-data.json", "game/player-data.json");  // before the start: as it is
  setenv("FN_WRITE_DIR", "game/", 1), setenv("FN_PRIVATE_DIR", "own", 1);
  fn_private_init();
  to("game/player-data.json", "own/player-data.json"), to("game//player-data.json", "own/player-data.json");
  to("game/player-data.json.tmp", "own/player-data.json.tmp"), to("game/player-data.tmp.json", "own/player-data.tmp.json");
  to("game/saves/player-data.zip", "game/saves/player-data.zip"), to("game/mods/player-data.json", "game/mods/player-data.json");
  to("game/config.ini", "game/config.ini"), to("game2/player-data.json", "game2/player-data.json"), to("game/player-data/x", "game/player-data/x");
  int f = fn_p_openat(AT_FDCWD, "game/player-data.tmp", O_CREAT | O_WRONLY, 0600);
  assert(f >= 0 && write(f, "key", 3) == 3 && !close(f));
  struct stat st;
  assert(!fn_p_rename("game/player-data.tmp", "game/player-data.json") && !fn_p_stat("game/player-data.json", &st) && st.st_size == 3);
  assert(access("game/player-data.json", F_OK) && !access("own/player-data.json", F_OK) && !fn_p_access("game/player-data.json", R_OK));
  assert(!fn_p_remove("game/player-data.json") && access("own/player-data.json", F_OK));
  assert(!rmdir("game") && !rmdir("own") && !rmdir(d));  // nothing else was made
  printf("ALL OK (%d paths, write, rename, remove)\n", n);
}
