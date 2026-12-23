// The game's own update (factorio.com's build) when the expansion's data is not there: the program is one for all, some
// have only the base game's data. The update package lists the expansion's files too, and the game stops: "Error opening
// update package: File .../data/elevated-rails/info.json not found". Before the game opens a package its entries of the
// parts that are not installed are taken out of the package's info.json; all the rest is updated and checked as ever.
//
// Only the description in the package changes, in its place: the new one is padded to the old one's length, so it
// takes no more room packed (a gap in a zip is fine). A package with nothing to take out is not touched.
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <zlib.h>

#include "fn.h"

static const char *const parts[] = {"elevated-rails", "quality", "space-age"};
static char *data_dir;  // <game>/data

void fn_update_init(const char *program) {  // <game>/bin/arm64/factorio
  free(data_dir);
  data_dir = NULL;
  size_t n = strlen(program);
  for (int up = 0; up < 3; up++) {
    while (n && program[n - 1] != '/') n--;
    if (!n) return;
    n--;
  }
  data_dir = malloc(n + 8);
  if (data_dir) sprintf(data_dir, "%.*s/data", (int)n, program);
}

static int missing(const char *part) {
  char p[4096];
  return snprintf(p, sizeof p, "%s/%s/info.json", data_dir, part) < (int)sizeof p && access(p, F_OK);
}

// The entries {"file": "__PATH__read-data__/<part>/...", ...} of missing parts out of the "files" list; how many.
int fn_update_trim(char *json, const char *const *gone, int n) {
  char *list = strstr(json, "\"files\"");
  if (!list || !(list = strchr(list, '['))) return 0;
  int out = 0, kept = 0;
  char *w = ++list, *r = list;
  for (;;) {
    char *open = r + strcspn(r, "{]");
    if (*open != '{') {
      memmove(w, open, strlen(open) + 1);
      return out;
    }
    char *end = open + 1;  // an entry is flat; a brace in a string does not end it
    for (int quoted = 0; *end && (quoted || *end != '}'); end++) {
      if (*end == '\\' && end[1]) end++;
      else if (*end == '"') quoted = !quoted;
    }
    if (*end != '}') return -1;
    int drop = 0;
    for (int i = 0; i < n && !drop; i++) {
      char key[64];
      snprintf(key, sizeof key, "\"__PATH__read-data__/%s/", gone[i]);
      char *at = strstr(open, key);
      drop = at && at < end;
    }
    if (drop) out++;
    else {
      if (kept++) *w++ = ',';
      size_t len = (size_t)(end + 1 - open);
      memmove(w, open, len);
      w += len;
    }
    r = end + 1;
  }
}

static uint32_t u32(const uint8_t *p) { return p[0] | p[1] << 8 | p[2] << 16 | (uint32_t)p[3] << 24; }
static uint32_t u16(const uint8_t *p) { return p[0] | p[1] << 8; }
static void put32(uint8_t *p, uint32_t v) { p[0] = v, p[1] = v >> 8, p[2] = v >> 16, p[3] = v >> 24; }

static int at(FILE *f, long o, void *b, size_t n) { return !fseek(f, o, SEEK_SET) && fread(b, 1, n, f) == n; }
static int to(FILE *f, long o, const void *b, size_t n) { return !fseek(f, o, SEEK_SET) && fwrite(b, 1, n, f) == n; }

#define MOST (64u << 20)

static int raw(int pack, uint8_t *in, size_t n, uint8_t *out, size_t room, size_t *made) {
  z_stream z = {0};
  if (pack ? deflateInit2(&z, 9, Z_DEFLATED, -15, 9, Z_DEFAULT_STRATEGY) : inflateInit2(&z, -15)) return -1;
  z.next_in = in, z.avail_in = (uInt)n, z.next_out = out, z.avail_out = (uInt)room;
  int e = pack ? deflate(&z, Z_FINISH) : inflate(&z, Z_FINISH);
  *made = z.total_out;
  pack ? deflateEnd(&z) : inflateEnd(&z);
  return e == Z_STREAM_END ? 0 : -1;
}

// The package's info.json (<folder>/info.json), rewritten in its place. The entries taken out, or -1.
static int trim(FILE *f, const char *const *gone, int n) {
  uint8_t tail[65557], h[46], l[30];
  if (fseek(f, 0, SEEK_END)) return -1;
  long size = ftell(f), from = size > (long)sizeof tail ? size - (long)sizeof tail : 0;
  size_t have = (size_t)(size - from);
  if (have < 22 || !at(f, from, tail, have)) return -1;
  long e = (long)have - 22;
  while (e >= 0 && u32(tail + e) != 0x06054b50) e--;
  if (e < 0) return -1;
  unsigned count = u16(tail + e + 10);
  long c = u32(tail + e + 16);  // the list of files; a zip64 one (0xffffffff) does not read
  char name[512];
  for (unsigned i = 0; i < count; i++) {
    if (!at(f, c, h, sizeof h) || u32(h) != 0x02014b50) return -1;
    unsigned len = u16(h + 28);
    if (len < sizeof name) {
      if (!at(f, c + 46, name, len)) return -1;
      name[len] = 0;
      char *slash = strchr(name, '/');
      if (slash && !strcmp(slash, "/info.json")) break;
    }
    c += 46 + len + u16(h + 30) + u16(h + 32);
    if (i + 1 == count) return -1;
  }
  uint32_t packed = u32(h + 20), plain = u32(h + 24);
  long o = u32(h + 42);
  if (u16(h + 10) != 8 || !plain || plain > MOST || packed > MOST || !at(f, o, l, sizeof l) || u32(l) != 0x04034b50) return -1;
  long body = o + 30 + u16(l + 26) + u16(l + 28);
  uint8_t *in = malloc(packed), *text = malloc(plain + 1);
  int out = -1;
  size_t made = 0;
  if (in && text && at(f, body, in, packed) && !raw(0, in, packed, text, plain, &made) && made == plain && crc32(0, text, plain) == u32(h + 16)) {
    text[plain] = 0;
    out = strlen((char *)text) == plain ? fn_update_trim((char *)text, gone, n) : -1;
    if (out > 0) {
      size_t left = strlen((char *)text);
      memset(text + left, '\n', plain - left);
      if (raw(1, text, plain, in, packed, &made)) out = -1;
      else {
        uint32_t crc = (uint32_t)crc32(0, text, plain);
        put32(h + 16, crc), put32(h + 20, (uint32_t)made);
        if (!(u16(l + 6) & 8)) put32(l + 14, crc), put32(l + 18, (uint32_t)made);  // else they are zeros here
        // the headers last: cut short, the package fails its own check and the game loads it again
        if (!to(f, body, in, made) || !to(f, o, l, sizeof l) || !to(f, c, h, sizeof h) || fflush(f)) out = -1;
      }
    }
  }
  free(in);
  free(text);
  return out;
}

void fn_update_open(const char *path) {
  size_t n = path ? strlen(path) : 0;
  if (!data_dir || n < 11 || strcmp(path + n - 11, "-update.zip")) return;
  const char *gone[3];
  int k = 0;
  for (size_t i = 0; i < sizeof parts / sizeof parts[0]; i++)
    if (missing(parts[i])) gone[k++] = parts[i];
  if (!k) return;
  FILE *f = fopen(path, "r+b");
  if (!f) return;
  int out = trim(f, gone, k);
  fclose(f);
  if (out) fn_log("update: %s, %d entries of parts not installed %s", path + (strrchr(path, '/') ? strrchr(path, '/') + 1 - path : 0), out < 0 ? 0 : out, out < 0 ? "- not read" : "taken out");
}
