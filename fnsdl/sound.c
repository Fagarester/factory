// The game's short sounds in less memory. The game has SDL_mixer (built into it) decode them whole when it loads them
// (SampleSDL::load), as 32-bit floats. They come from lossy Ogg files: 16 bits hold them as well as a CD; 8 bits are
// half of that, with a hiss in the quiet parts. The player chooses (fn_sound_bits: 32, 16, 8).
//
// SDL_mixer's DecodeWholeFile makes an audio stream from the sound's format to the same one, lets the decoder fill it,
// asks how much there is, takes that much memory and has it filled; the sound's format says from then on what lies
// there. These three calls are answered here when they come from that function: the decoded floats are looked at, made
// smaller and the format changed with them. A sound louder than whole numbers reach (121 of 1852) stays floats: the
// game plays it quieter, as it is, and nothing is cut off. Played, SDL makes floats of it again, as of any sound of
// another kind. Sounds decoded while they play are not touched.
//
// Changed while the game runs: a thread of low priority has the mixer load each sound's file again (the game itself
// has let go of it), the main thread puts the new one in the old one's place, and the old one goes a while later:
// whatever still plays it holds it (MIX_Audio counts its users).
#include <math.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <unistd.h>

#include "fnsdl.h"

static uintptr_t decode_whole, decode_whole_end;
static atomic_llong floats_bytes, kept_bytes;  // for the log

// the sound this thread is decoding
static __thread struct {
  SDL_AudioStream *stream;
  SDL_AudioSpec *spec;  // MIX_Audio's own
  void *data;           // what it is kept as, when ready
  int bytes;
} now;

static int bits(void) { return app.sound_bits ? app.sound_bits() : 16; }
static int from_decode(void *at) { return (uintptr_t)at >= decode_whole && (uintptr_t)at < decode_whole_end; }

static void forget(void) {
  free(now.data);
  memset(&now, 0, sizeof now);
}

typedef int16_t __attribute__((may_alias)) sample16;
typedef int8_t __attribute__((may_alias)) sample8;

// The decoded floats as 16 or 8 bits, rounded, when none is beyond 1; the bytes they take then.
static int shrink(float *f, int bytes, SDL_AudioSpec *spec) {
  if (bits() == 32) return bytes;
  size_t n = (size_t)bytes / sizeof(float);
  float top = 0;
  for (size_t i = 0; i < n; i++) top = fmaxf(top, fabsf(f[i]));
  if (!(top <= 1.0f)) return bytes;
  if (bits() == 8) {
    sample8 *s = (sample8 *)f;  // over themselves
    for (size_t i = 0; i < n; i++) {
      float v = f[i];
      s[i] = (int8_t)lrintf(v * 127.0f);
    }
    spec->format = SDL_AUDIO_S8;
    return (int)n;
  }
  sample16 *s = (sample16 *)f;
  for (size_t i = 0; i < n; i++) {
    float v = f[i];
    s[i] = (int16_t)lrintf(v * 32767.0f);
  }
  spec->format = SDL_AUDIO_S16;
  return (int)(n * sizeof(int16_t));
}

SDL_AudioStream *SDLCALL fn_CreateAudioStream(const SDL_AudioSpec *src, const SDL_AudioSpec *dst) {
  SDL_AudioStream *st = real.SDL_CreateAudioStream(src, dst);
  if (from_decode(__builtin_return_address(0))) {
    forget();
    if (st && src && src == dst && src->format == SDL_AUDIO_F32) {
      now.stream = st;
      now.spec = (SDL_AudioSpec *)src;
    }
  }
  return st;
}

int SDLCALL fn_GetAudioStreamAvailable(SDL_AudioStream *stream) {
  int n = real.SDL_GetAudioStreamAvailable(stream);
  if (!from_decode(__builtin_return_address(0)) || stream != now.stream || n <= 0) return n;
  void *all = malloc((size_t)n);
  if (!all) {
    forget();
    return n;
  }
  int got = real.SDL_GetAudioStreamData(stream, all, n);
  now.data = all;
  now.bytes = got == n ? shrink(all, n, now.spec) : got;
  long long was = atomic_fetch_add(&floats_bytes, n), kept = atomic_fetch_add(&kept_bytes, now.bytes) + now.bytes;
  if (was >> 26 != (was + n) >> 26)  // each 64 MB
    FNLOG(FNLOG_AUDIO, "short sounds: %.0f MB of floats kept in %.0f MB", (double)(was + n) / 1e6, (double)kept / 1e6);
  return now.bytes;
}

int SDLCALL fn_GetAudioStreamData(SDL_AudioStream *stream, void *buf, int len) {
  if (!from_decode(__builtin_return_address(0)) || stream != now.stream || !now.data) return real.SDL_GetAudioStreamData(stream, buf, len);
  int n = len < now.bytes ? len : now.bytes;
  if (n > 0) memcpy(buf, now.data, (size_t)n);
  forget();
  return n;
}

// ---- a change while the game runs

typedef struct MIX_Audio MIX_Audio;
static MIX_Audio *(*mix_load)(SDL_PropertiesID);
static void (*mix_destroy)(MIX_Audio *);

// SampleSDL (2.1.19 - 2.1.28): the file's name at +40, the loaded sound at +80; MIX_Audio: its format at +8
#define SAMPLE_NAME(self) (*(const char **)((char *)(self) + 40))
#define SAMPLE_AUDIO(self) ((MIX_Audio **)((char *)(self) + 80))
#define AUDIO_FORMAT(audio) (*(SDL_AudioFormat *)((char *)(audio) + 8))

typedef struct swap {
  struct swap *next;
  void *sample;
  MIX_Audio *old, *fresh;
  int bits;
  double since;
  char name[];
} swap;

static pthread_mutex_t swaps_lock = PTHREAD_MUTEX_INITIALIZER;
static swap *ready;    // loaded, for the main thread to put in
static swap *leaving;  // the main thread's own: replaced ones
static atomic_int working, waiting;

static MIX_Audio *load_file(const char *path) {
  SDL_IOStream *io = real.SDL_IOFromFile(path, "rb");
  if (!io) return NULL;
  SDL_PropertiesID p = real.SDL_CreateProperties();
  real.SDL_SetPointerProperty(p, "SDL_mixer.audio.load.iostream", io);
  real.SDL_SetBooleanProperty(p, "SDL_mixer.audio.load.predecode", true);
  real.SDL_SetBooleanProperty(p, "SDL_mixer.audio.load.closeio", true);
  MIX_Audio *a = mix_load(p);
  real.SDL_DestroyProperties(p);
  return a;
}

static SDL_AudioFormat format_of(int b) { return b == 32 ? SDL_AUDIO_F32 : b == 8 ? SDL_AUDIO_S8 : SDL_AUDIO_S16; }

// The sounds kept in another way than wanted, as a list of what to load.
static swap *to_change(int want) {
  swap *list = NULL;
  void **s;
  int n = app.sound_samples(&s);
  for (int i = 0; i < n; i++) {
    MIX_Audio *a = *SAMPLE_AUDIO(s[i]);
    const char *name = SAMPLE_NAME(s[i]);
    if (!a || !name || AUDIO_FORMAT(a) == format_of(want)) continue;
    size_t len = strlen(name) + 1;
    swap *w = calloc(1, sizeof *w + len);
    if (!w) break;
    w->sample = s[i];
    w->old = a;
    w->bits = want;
    memcpy(w->name, name, len);
    w->next = list;
    list = w;
  }
  app.sound_samples_done();
  return list;
}

static void *change(void *unused) {
  setpriority(PRIO_PROCESS, (id_t)gettid(), 10);  // the game first
  int want = bits();
  for (;;) {
    int loaded = 0, kept = 0;
    for (swap *w = to_change(want), *next; w; w = next) {
      next = w->next;
      char path[1024];
      while (atomic_load(&waiting) > 32 && bits() == want) usleep(5000);  // no heap of two of everything
      if (bits() == want && app.sound_file(w->name, path, sizeof path)) w->fresh = load_file(path);
      if (!w->fresh) {
        free(w);
        kept++;
        continue;
      }
      loaded++;
      atomic_fetch_add(&waiting, 1);
      pthread_mutex_lock(&swaps_lock);
      w->next = ready;
      ready = w;
      pthread_mutex_unlock(&swaps_lock);
    }
    FNLOG(FNLOG_AUDIO, "short sounds to %d bits: %d loaded again, %d left", want, loaded, kept);
    if (bits() == want) break;
    want = bits();  // changed again meanwhile
  }
  atomic_store(&working, 0);
  return unused;
}

// On the game's main thread, each time it asks for events.
void sound_live(void) {
  static int last;
  if (!mix_load) return;
  int want = bits();
  if (!last) last = want;
  if (want != last && !atomic_exchange(&working, 1)) {
    last = want;
    pthread_t t;
    if (pthread_create(&t, NULL, change, NULL)) atomic_store(&working, 0);
    else pthread_detach(t);
  }
  if (!atomic_load(&waiting) && !leaving) return;
  double t = fnsdl_now();
  pthread_mutex_lock(&swaps_lock);
  swap *w = ready;
  ready = NULL;
  pthread_mutex_unlock(&swaps_lock);
  while (w) {
    swap *next = w->next;
    void **s;
    int n = app.sound_samples(&s), i = 0;
    while (i < n && s[i] != w->sample) i++;
    if (i < n && w->bits == want && *SAMPLE_AUDIO(w->sample) == w->old)
      __atomic_store_n(SAMPLE_AUDIO(w->sample), w->fresh, __ATOMIC_RELEASE);
    else w->old = w->fresh;  // the sound is gone, or the choice is another by now
    app.sound_samples_done();
    atomic_fetch_sub(&waiting, 1);
    w->since = t;
    w->next = leaving;
    leaving = w;
    w = next;
  }
  for (swap **p = &leaving; *p;) {  // a thread that has just read the old one has long taken it by then
    w = *p;
    if (t - w->since < 3) {
      p = &w->next;
      continue;
    }
    *p = w->next;
    mix_destroy(w->old);
    free(w);
  }
}

// Whether the three functions go into the game's table: its code is as it is known.
int sound_known(void) {
  size_t size = app.game_symbol && app.game_symbol_size ? app.game_symbol_size("DecodeWholeFile") : 0;
  decode_whole = size ? (uintptr_t)app.game_symbol("DecodeWholeFile") : 0;
  decode_whole_end = decode_whole + size;
  if (!decode_whole && app.game_symbol && app.game_symbol("main")) FNLOG(FNLOG_AUDIO, "DecodeWholeFile not found: short sounds stay floats");
  if (decode_whole && app.sound_samples && app.sound_samples_done && app.sound_file) {
    mix_destroy = (void (*)(MIX_Audio *))app.game_symbol("MIX_DestroyAudio");
    if (mix_destroy) mix_load = (MIX_Audio * (*)(SDL_PropertiesID)) app.game_symbol("MIX_LoadAudioWithProperties");
  }
  return decode_whole != 0;
}
