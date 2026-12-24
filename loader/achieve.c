// Achievements for Steam: what the game itself would tell a running Steam. Without Steam the game holds an empty
// SteamContextInterface, whose unlockAchievement(name) does nothing; it is called all the same when an achievement is gained.
// Hooked there; whether it counts is asked of the game's own SteamContext::unlockAchievement (no mods and so on), run
// with a stand-in for Steam's interface that only takes the name down. The app sends it (SteamAwards), if it is to.
// Off (the default) nothing is asked and nothing kept. A save that is loaded may give all it has reached long ago at once: what
// comes in the first five minutes of the game's time is marked ("*name"), the app asks before it sends those.
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "fn.h"

static atomic_int on;
static void (*real_unlock)(void *self, const char *name);
static _Thread_local const char *asking;
static _Thread_local int agreed;

#define KEEP 128  // more than there are
#define EARLY (5 * 60 * 60)  // ticks
static char kept[KEEP][64];
static atomic_uint head, tail;  // one thread writes, one reads

// Every method of the interface: the one that is given the name is SetAchievement, whatever its place in this version
static uint64_t method(void *self, const char *name) {
  (void)self;
  if (name && name == asking) agreed = 1;
  return 1;
}
static void *methods[96];
static void *stand_in = methods;       // an object: its table of methods
static void *interface_ = &stand_in;   // where the game reads the object's address

// SteamInternal_ContextInit while the game is asked; NULL else (steam.c answers)
void *fn_achieve_context(void) { return asking ? &interface_ : NULL; }

static void gained(void *self, const char *name) {
  (void)self;
  if (!atomic_load(&on) || !name || !*name || strlen(name) >= sizeof kept[0] - 1) return;
  static uint8_t ready[4096];  // SteamContext with "its stats are there": the one flag it reads of itself
  if (!ready[0]) memset(ready, 1, sizeof ready);
  asking = name;
  agreed = 0;
  real_unlock(ready, name);
  asking = NULL;
  int early = fn_world_ticks() < EARLY;
  fn_log("achievement %s%s: %s", name, early ? " (after loading)" : "", agreed ? "counts for Steam" : "does not count for Steam (mods)");
  unsigned h = atomic_load(&head);
  if (!agreed || h - atomic_load(&tail) >= KEEP) return;
  snprintf(kept[h % KEEP], sizeof kept[0], "%s%s", early ? "*" : "", name);
  atomic_store(&head, h + 1);
}

// The next achievement gained, into name (64 bytes); 0: none
__attribute__((visibility("default"))) int fn_achieve_take(char *name) {
  unsigned t = atomic_load(&tail);
  if (t == atomic_load(&head)) return 0;
  strcpy(name, kept[t % KEEP]);
  atomic_store(&tail, t + 1);
  return 1;
}

__attribute__((visibility("default"))) void fn_achieve_set(int v) { atomic_store(&on, v ? 1 : 0); }

void fn_achieve_init(fn_image *img) {
  const char *none = "_ZN21SteamContextInterface17unlockAchievementEPKc";
  uintptr_t at = fn_find_symbol(img, none), real = fn_find_symbol(img, "_ZN12SteamContext17unlockAchievementEPKc");
  if (!at || !real) return;  // the game from factorio.com
  for (size_t i = 0; i < img->nsyms; i++) {  // an empty function may be shared with others
    const Elf64_Sym *s = &img->symtab[i];
    if (s->st_value && ELF64_ST_TYPE(s->st_info) == STT_FUNC && (uintptr_t)img->base + s->st_value == at && strcmp(img->strtab + s->st_name, none)) {
      fn_log("achievements: not for this game version");
      return;
    }
  }
  const char *e = getenv("FN_ACHIEVEMENTS");  // the tests in proot
  if (e) fn_achieve_set(atoi(e));
  for (size_t i = 0; i < sizeof methods / sizeof methods[0]; i++) methods[i] = (void *)method;
  real_unlock = (void (*)(void *, const char *))real;
  if (!fn_hook_call(img, none, (void (*)(void))gained)) fn_log("achievements: ready, %s", atomic_load(&on) ? "on" : "off");
}

#ifdef __ANDROID__
#include <jni.h>
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeAchievements(JNIEnv *env, jclass cls, jboolean v) {
  (void)env, (void)cls;
  fn_achieve_set(v);
}
__attribute__((visibility("default"))) jstring Java_com_factorynative_GameActivity_nativeAchievement(JNIEnv *env, jclass cls) {
  (void)cls;
  char name[64];
  return fn_achieve_take(name) ? (*env)->NewStringUTF(env, name) : NULL;
}
#endif
