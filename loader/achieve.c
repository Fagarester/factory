// Achievements for Steam: what the game itself would tell a running Steam. Without Steam the game holds an empty
// SteamContextInterface, whose unlockAchievement(name) does nothing; it is called all the same when an achievement is gained.
// Hooked there; whether it counts is asked of the game's own SteamContext::unlockAchievement (no mods and so on), run
// with a stand-in for Steam's interface that only takes the name down. The app sends it (SteamAwards), if it is to.
//
// The way back, as with a running Steam: the game asks for what the account has reached and how far its counters are, once, at
// the first turn of its main loop (SteamContext::processCallbacks), and takes it into its own achievements.dat: a new
// installation does not begin from nothing. The empty context's processCallbacks is called at the same place; there the game's own
// two functions are run on what the app has got from Steam (fn_steam_account). A counter only ever goes up (updateStatIfHigher).
// Its counters for Steam (setStat) are written for the app (steam-counters.txt in its own storage): with the achievements.dat, that
// is at every save and at the end, and when the app asks. What the app has not sent yet is read again at the next start.
//
// Sending off: nothing of achievements given is kept. A save that is loaded may give all it has reached long ago at once: what
// comes in the first five minutes of the game's time is marked ("*name"), the app asks before it sends those.
#include <limits.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "fn.h"

static atomic_int on;
static void (*real_unlock)(void *self, const char *name);
static void (*real_stat)(void *self, const char *name, int value);
static void (*take_reached)(void *self);
static void (*take_counters)(void *valid);
static _Thread_local const char *asking;
static _Thread_local int agreed;
static _Thread_local int giving;  // the game asks for the counters

#define NAMES 256
typedef struct {
  char name[64];
  int value;
} entry;
static entry *account;  // what Steam has: "name" reached, "=name" a counter and its value
static int account_n, taken;
static atomic_int account_ready;

static entry *find(entry *list, int n, const char *name) {
  for (int i = 0; i < n; i++)
    if (!strcmp(list[i].name, name)) return &list[i];
  return NULL;
}

#define KEEP 128  // more than there are
static uint64_t early_ticks = 5 * 60 * 60;
static char kept[KEEP][64];
static atomic_uint head, tail;  // one thread writes, one reads

// Every method of the interface: the one that is given the name is SetAchievement, whatever its place in this version
// While the game takes the counters it is GetStat(name, &value).
static uint64_t method(void *self, const char *name, int *value) {
  (void)self;
  if (giving) {
    char key[66];
    if (!name || snprintf(key, sizeof key, "=%s", name) >= (int)sizeof key) return 0;
    entry *e = find(account, account_n, key);
    if (e && value) *value = e->value;
    return e != NULL;
  }
  if (name && name == asking) agreed = 1;
  return 1;
}
static void *methods[96];
static void *stand_in = methods;       // an object: its table of methods
static void *interface_ = &stand_in;   // where the game reads the object's address

// SteamInternal_ContextInit while the game is asked; NULL else (steam.c answers)
void *fn_achieve_context(void) { return asking || giving ? &interface_ : NULL; }

// SteamContext with "its stats are there": the one flag it reads of itself
static uint8_t *ready(void) {
  static uint8_t object[4096];
  if (!object[0]) memset(object, 1, sizeof object);
  return object;
}

static void gained_when(const char *name, int early) {
  if (!atomic_load(&on) || !name || !*name || strlen(name) >= sizeof kept[0] - 1) return;
  if (atomic_load(&account_ready) && find(account, account_n, name)) return;  // Steam has it
  asking = name;
  agreed = 0;
  real_unlock(ready(), name);
  asking = NULL;
  fn_log("achievement %s%s: %s", name, early ? " (after loading)" : "", agreed ? "counts for Steam" : "does not count for Steam (mods)");
  unsigned h = atomic_load(&head);
  if (!agreed || h - atomic_load(&tail) >= KEEP) return;
  snprintf(kept[h % KEEP], sizeof kept[0], "%s%s", early ? "*" : "", name);
  atomic_store(&head, h + 1);
}

static void gained(void *self, const char *name) {
  (void)self;
  gained_when(name, fn_world_ticks() < early_ticks);
}

// ---- the game's counters for Steam
static entry counters[NAMES];
static atomic_int counters_n, changed;

static void counter(void *self, const char *name, int value) {
  (void)self;
  if (!atomic_load(&on) || !name || !*name || strlen(name) >= sizeof counters[0].name || value <= 0) return;
  int n = atomic_load(&counters_n);
  entry *e = find(counters, n, name);
  if (e && value <= e->value) return;
  asking = name;  // whether it counts (mods) is asked each time: the game may load its mods anew
  agreed = 0;
  real_stat(ready(), name, value);
  asking = NULL;
  if (!agreed) return;
  if (e) {
    __atomic_store_n(&e->value, value, __ATOMIC_RELAXED);
    atomic_store(&changed, 1);
  } else if (n < NAMES) {
    strcpy(counters[n].name, name);
    counters[n].value = value;
    atomic_store(&counters_n, n + 1);
    atomic_store(&changed, 1);
    fn_log("achievements: the game's counter %s, %d", name, value);
  }
}

static int counters_file(char path[PATH_MAX]) {
  const char *own = getenv("FN_PRIVATE_DIR");
  return own && *own && snprintf(path, PATH_MAX, "%s/steam-counters.txt", own) < PATH_MAX;
}

// The counters written down, when any has changed since; 1: there is something new for the app
__attribute__((visibility("default"))) int fn_achieve_flush(void) {
  static pthread_mutex_t one = PTHREAD_MUTEX_INITIALIZER;
  char path[PATH_MAX], part[PATH_MAX];
  if (!atomic_load(&on) || !counters_file(path) || snprintf(part, sizeof part, "%s.new", path) >= (int)sizeof part) return 0;
  pthread_mutex_lock(&one);
  int ok = 0;
  if (atomic_exchange(&changed, 0)) {
    FILE *f = fopen(part, "w");
    int n = atomic_load(&counters_n);
    for (int i = 0; f && i < n; i++) fprintf(f, "%s=%d\n", counters[i].name, __atomic_load_n(&counters[i].value, __ATOMIC_RELAXED));
    ok = f && !ferror(f);
    if (f && fclose(f)) ok = 0;
    ok = ok && !rename(part, path);
    if (!ok) atomic_store(&changed, 1);
  }
  pthread_mutex_unlock(&one);
  return ok;
}

// What was not sent the last time, before the game counts on
static void counters_again(void) {
  char path[PATH_MAX], line[96];
  FILE *f = counters_file(path) ? fopen(path, "r") : NULL;
  int n = 0;
  while (f && n < NAMES && fgets(line, sizeof line, f)) {
    char *eq = strrchr(line, '=');
    if (!eq || eq == line || eq - line >= (int)sizeof counters[0].name || atoi(eq + 1) <= 0) continue;
    *eq = 0;
    strcpy(counters[n].name, line);
    counters[n++].value = atoi(eq + 1);
  }
  if (f) fclose(f);
  atomic_store(&counters_n, n);
}

// ---- what the account has, into the game
static uint64_t yes(void) { return 1; }
static uint64_t none(void) { return 0; }
static uint64_t is_reached(void *self, const char *name) { return name && find(account, account_n, name) != NULL; }
static void only_here(void *self, const char *name) { gained_when(name, 1); }  // reached here before: asked for
static void *table[96];  // the empty context's own, the three questions answered
static void *context = table;

static void turn(void) {
  if (taken || !atomic_load(&account_ready)) return;
  taken = 1;
  take_reached(&context);
  giving = 1;
  take_counters(ready() + 1);  // "valid" by its lowest bit, or by what is there
  giving = 0;
  int reached = 0;
  for (int i = 0; i < account_n; i++) reached += account[i].name[0] != '=';
  fn_log("achievements: %d reached and %d counters of the account given to the game", reached, account_n - reached);
}

// Names reached ("name") and counters ("=name" with a value); once, before the game's main loop turns
__attribute__((visibility("default"))) void fn_steam_account(int n, const char *const *names, const int *values) {
  if (atomic_load(&account_ready) || n <= 0) return;
  entry *a = calloc((size_t)n, sizeof *a);
  if (!a) return;
  for (int i = 0; i < n; i++) snprintf(a[i].name, sizeof a[i].name, "%s", names[i]), a[i].value = values[i];
  account = a;
  account_n = n;
  atomic_store(&account_ready, 1);
}

// The next achievement gained, into name (64 bytes); 0: none
__attribute__((visibility("default"))) int fn_achieve_take(char *name) {
  unsigned t = atomic_load(&tail);
  if (t == atomic_load(&head)) return 0;
  strcpy(name, kept[t % KEEP]);
  atomic_store(&tail, t + 1);
  return 1;
}

static void counters_again(void);
__attribute__((visibility("default"))) void fn_achieve_set(int v) {
  static int read;
  if (v && !read) read = 1, counters_again();
  atomic_store(&on, v ? 1 : 0);
}

// A function of the empty context by its name, unless it shares its place with another one (they do nothing, all alike)
uintptr_t fn_achieve_alone(fn_image *img, const char *name) {
  uintptr_t at = fn_find_symbol(img, name);
  for (size_t i = 0; at && i < img->nsyms; i++) {
    const Elf64_Sym *s = &img->symtab[i];
    if (s->st_value && ELF64_ST_TYPE(s->st_info) == STT_FUNC && (uintptr_t)img->base + s->st_value == at && strcmp(img->strtab + s->st_name, name)) {
      fn_log("achievements: %s shares its place, left alone", name);
      return 0;
    }
  }
  return at;
}

// FN_STEAM_ACCOUNT="name,name,=counter:value,..." (proot)
static void test_account(void) {
  const char *e = getenv("FN_STEAM_ACCOUNT");
  if (!e) return;
  static char text[4096];
  static const char *names[NAMES];
  static int values[NAMES];
  int n = 0;
  snprintf(text, sizeof text, "%s", e);
  for (char *t = strtok(text, ","); t && n < NAMES; t = strtok(NULL, ",")) {
    char *c = strchr(t, ':');
    if (c) *c = 0;
    names[n] = t, values[n++] = c ? atoi(c + 1) : 1;
  }
  fn_steam_account(n, names, values);
}

void fn_achieve_init(fn_image *img) {
  uintptr_t at = fn_achieve_alone(img, "_ZN21SteamContextInterface17unlockAchievementEPKc"), real = fn_find_symbol(img, "_ZN12SteamContext17unlockAchievementEPKc");
  if (!at || !real) return;  // the game from factorio.com
  const char *e = getenv("FN_ACHIEVEMENTS");  // the tests in proot
  if (e) fn_achieve_set(atoi(e));
  if ((e = getenv("FN_ACHIEVE_EARLY"))) early_ticks = strtoull(e, NULL, 10);
  for (size_t i = 0; i < sizeof methods / sizeof methods[0]; i++) methods[i] = (void *)method;
  real_unlock = (void (*)(void *, const char *))real;
  if (!fn_hook_call(img, "_ZN21SteamContextInterface17unlockAchievementEPKc", (void (*)(void))gained)) fn_log("achievements: ready, %s", atomic_load(&on) ? "on" : "off");

  real_stat = (void (*)(void *, const char *, int))fn_find_symbol(img, "_ZN12SteamContext7setStatEPKci");
  if (real_stat && fn_achieve_alone(img, "_ZN21SteamContextInterface7setStatEPKci")) fn_hook_call(img, "_ZN21SteamContextInterface7setStatEPKci", (void (*)(void))counter);

  take_reached = (void (*)(void *))fn_find_symbol(img, "_ZN21SteamContextInterface56unlockAchievementsThatAreOnSteamButArentActivatedLocallyEv");
  take_counters = (void (*)(void *))fn_find_symbol(img, "_ZN12SteamContext31updateAchievementStatsFromSteamEv");
  const char *of = "_ZTV21SteamContextInterface";
  const Elf64_Sym *v = fn_find_sym(img, of);
  uintptr_t valid = fn_find_symbol(img, "_ZN21SteamContextInterface12isStatsValidEv"), has = fn_find_symbol(img, "_ZNK21SteamContextInterface24isSteamAchievementGainedEPKc");
  int answered = 0;
  if (take_reached && take_counters && v && valid && has && fn_achieve_alone(img, "_ZN21SteamContextInterface16processCallbacksEv")) {
    uintptr_t *slots = (uintptr_t *)((uintptr_t)img->base + v->st_value) + 2;
    size_t n = v->st_size / 8 > 2 ? v->st_size / 8 - 2 : 0;
    for (size_t i = 0; i < sizeof table / sizeof table[0]; i++) {
      uintptr_t p = i < n ? slots[i] : 0;
      table[i] = p == valid ? (void *)yes : p == has ? (void *)is_reached : p == at ? (void *)only_here : (void *)none;
      answered += p == valid || p == has || p == at;
    }
  }
  if (answered != 3) fn_log("achievements: the account's are not taken in this game version");
  else fn_hook_call(img, "_ZN21SteamContextInterface16processCallbacksEv", turn);
  test_account();
}

#ifdef __ANDROID__
#include <jni.h>
static JavaVM *vm;
static jclass activity;

// The game has ended, the process goes at once: the app hands what is left to its service (GameActivity.leaving)
void fn_achieve_leave(void) {
  JNIEnv *env;
  fn_achieve_flush();
  if (!activity || !atomic_load(&on) || (*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6)) return;
  if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
  jmethodID m = (*env)->GetStaticMethodID(env, activity, "leaving", "()V");
  if (m) (*env)->CallStaticVoidMethod(env, activity, m);
  if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeAchievements(JNIEnv *env, jclass cls, jboolean v) {
  if (!activity && !(*env)->GetJavaVM(env, &vm)) activity = (*env)->NewGlobalRef(env, cls);
  fn_achieve_set(v);
}
// {"name", "=counter", ...} and their values, from Steam
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSteamAccount(JNIEnv *env, jclass cls, jobjectArray names, jintArray values) {
  (void)cls;
  jsize n = (*env)->GetArrayLength(env, names);
  if (n <= 0 || n > 4 * NAMES || (*env)->GetArrayLength(env, values) != n) return;
  const char **c = calloc((size_t)n, sizeof *c);
  jint *v = (*env)->GetIntArrayElements(env, values, NULL);
  int ok = c && v;
  for (jsize i = 0; ok && i < n; i++) {
    jstring s = (*env)->GetObjectArrayElement(env, names, i);
    const char *u = s ? (*env)->GetStringUTFChars(env, s, NULL) : NULL;
    c[i] = u ? strdup(u) : NULL;
    if (u) (*env)->ReleaseStringUTFChars(env, s, u);
    if (s) (*env)->DeleteLocalRef(env, s);
    ok = c[i] != NULL;
  }
  if (ok) fn_steam_account(n, c, (const int *)v);
  for (jsize i = 0; c && i < n; i++) free((void *)c[i]);
  free(c);
  if (v) (*env)->ReleaseIntArrayElements(env, values, v, JNI_ABORT);
}
__attribute__((visibility("default"))) jboolean Java_com_factorynative_GameActivity_nativeSteamCounters(JNIEnv *env, jclass cls) {
  (void)env, (void)cls;
  return fn_achieve_flush();
}
__attribute__((visibility("default"))) jstring Java_com_factorynative_GameActivity_nativeAchievement(JNIEnv *env, jclass cls) {
  (void)cls;
  char name[64];
  return fn_achieve_take(name) ? (*env)->NewStringUTF(env, name) : NULL;
}
#endif
