// Memory the game's sounds hold for nothing. Each short sound has an object that reads its file
// (SDLIOStreamToPackagePathAdapter), and in it lie two 64 KB buffers for reading from the disk while playing. The short
// ones are read whole and never use them, but the constructor writes zeros over both, so they are real memory: 131 KB
// for each of 1627 sounds, 214 MB of the base game (2.1.28); some 4500 sounds with Space Age.
//
// That one memset gives the pages back to the system instead: they read as zeros just the same, and a buffer that is
// used after all gets its memory when it is written to.
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

#include "fn.h"

static void *zero_pages(void *p, int c, size_t n) {
  uintptr_t page = (uintptr_t)sysconf(_SC_PAGESIZE);
  uintptr_t at = (uintptr_t)p, end = at + n, lo = (at + page - 1) & ~(page - 1), hi = end & ~(page - 1);
  // the game's heap: private anonymous memory, zeros after this
  if (c || lo >= hi || madvise((void *)lo, hi - lo, MADV_DONTNEED)) return memset(p, c, n);
  memset(p, 0, lo - at);
  memset((void *)hi, 0, end - hi);
  return p;
}

// ---- the precision the decoded sounds are kept in (gear menu "Производительность"; libfnsdl's sound.c does it), and the
// sounds loaded so far, for a change while the game runs: SampleSDL objects, noted at load() and let go at unload(),
// which their destructor calls.
static atomic_int sound_bits;
__attribute__((visibility("default"))) int fn_sound_bits(void) {
  if (!atomic_load(&sound_bits)) {
    const char *e = getenv("FN_SOUND_BITS");
    int b = e ? atoi(e) : 16, none = 0;
    atomic_compare_exchange_strong(&sound_bits, &none, b == 8 || b == 32 ? b : 16);
  }
  return atomic_load(&sound_bits);
}
__attribute__((visibility("default"))) void fn_sound_choose(int bits) { atomic_store(&sound_bits, bits == 8 || bits == 32 ? bits : 16); }
#ifdef __ANDROID__
#include <jni.h>
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSetSoundBits(JNIEnv *env, jclass cls, jint bits) {
  (void)env;
  (void)cls;
  fn_sound_choose(bits);
}
#endif

static pthread_mutex_t samples_lock = PTHREAD_MUTEX_INITIALIZER;
static void **samples;
static int samples_n, samples_room;

static void sample_gone(void *self) {
  pthread_mutex_lock(&samples_lock);
  for (int i = 0; i < samples_n; i++)
    if (samples[i] == self) {
      samples[i] = samples[--samples_n];
      break;
    }
  pthread_mutex_unlock(&samples_lock);
}

static void sample_loads(void *self) {
  sample_gone(self);  // loaded again: once in the list
  pthread_mutex_lock(&samples_lock);
  if (samples_n == samples_room) {
    int room = samples_room ? samples_room * 2 : 1024;
    void **more = realloc(samples, (size_t)room * sizeof *more);
    if (more) samples = more, samples_room = room;
  }
  if (samples_n < samples_room) samples[samples_n++] = self;
  pthread_mutex_unlock(&samples_lock);
}

// The loaded sounds, held still until fn_sound_samples_done(): none is destroyed meanwhile.
__attribute__((visibility("default"))) int fn_sound_samples(void ***list) {
  pthread_mutex_lock(&samples_lock);
  *list = samples;
  return samples_n;
}
__attribute__((visibility("default"))) void fn_sound_samples_done(void) { pthread_mutex_unlock(&samples_lock); }

// The file of a sound the game calls "__base__/sound/x.ogg", in its data folder; 0: not there (a mod's, in a zip).
__attribute__((visibility("default"))) int fn_sound_file(const char *name, char *out, size_t n) {
  const char *end = !strncmp(name, "__", 2) ? strstr(name + 2, "__/") : NULL;
  if (!end || strstr(name, "..")) return 0;
  int dir = (int)strlen(fn_img.path);
  for (int up = 0; up < 3; up++)  // <game>/bin/arm64/factorio
    while (dir > 0 && fn_img.path[--dir] != '/') {}
  int len = snprintf(out, n, "%.*s/data/%.*s/%s", dir, fn_img.path, (int)(end - name - 2), name + 2, end + 3);
  return len > 0 && (size_t)len < n && !access(out, R_OK);
}

void fn_sound_init(fn_image *img) {
  if (fn_hook_call(img, "_ZN9SampleSDL6unloadEv", (void (*)(void))sample_gone) ||
      fn_hook_call(img, "_ZN9SampleSDL4loadEv", (void (*)(void))sample_loads))
    fn_log("sound: the loaded sounds are not known, their precision changes at the next start");
  const char *e = getenv("FN_SOUND_LEAN");
  if (e && !strcmp(e, "0")) return;
  const Elf64_Sym *s = fn_find_sym(img, "_ZN31SDLIOStreamToPackagePathAdapterC2ERK11PackagePath9NamedBoolI17StreamFromDiskTagE");
  uint32_t *w = s ? (uint32_t *)((uintptr_t)img->base + s->st_value) : NULL, *hit = NULL;
  int found = 0;
  // mov w1, wzr; movk w2, #high, lsl #16 (64 KB or more); bl memset
  for (size_t i = 0; w && i + 3 <= s->st_size / 4; i++)
    if (w[i] == 0x2a1f03e1u && (w[i + 1] & 0xffe0001fu) == 0x72a00002u && w[i + 1] != 0x72a00002u && w[i + 2] >> 26 == 0x25) {
      hit = &w[i + 2];
      found++;
    }
  if (found != 1) {
    fn_log("sound: %d places of the buffers' zeros, 1 expected — left as is", found);
    return;
  }
  if (fn_hook_bl(img, hit, (void *)zero_pages)) fn_log("sound: no room for the buffers' hook");
  else fn_log("sound: unused file buffers take no memory");
}
