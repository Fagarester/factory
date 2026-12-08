// The game's shortcut bar (alt mode, undo, copy, paste, blueprint, planners…) for the app: which shortcuts the bar
// has, and one of them used as a click on its button does (a profile's radial menu).
// ShortcutButton keeps its ShortcutBehavior at +imm and the behavior its ShortcutPrototype at +imm2
// (ShortcutButton::getBasePrototype: "ldr x8, [x0, #imm]; ...; ldr x0, [x8, #imm2]", 2.1.25: +0x2a8, +0x10);
// ShortcutButton::mouseClick uses it with the behavior's virtual at slot S ("ldr x0, [x19, #imm]; …; ldr x8, [x8, #S]",
// 2.1.25: 0x38, actuate). A button is read only in its update(), alive then, and never kept
// (kept till its destructor, freed ones were read: crashes 0.343–0.344); all of it in the game's thread (the update
// hook, fn_game_poll). Offsets from the game's instructions; another version: no shortcuts.
#include "fn.h"

#include <stdint.h>
#include <string.h>
#include <time.h>

#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)
#define MAX 48

static unsigned behavior_off, proto_off, actuate_slot;  // 0: not known
static char names[MAX][64];          // their shortcuts' names, for the app (copied in poll)
static volatile int name_count;
static volatile int states[MAX];     // per name: bit 0 a switch (toggleable), bit 1 on (toggled)
static unsigned toggleable_slot, toggled_slot;  // ShortcutBehavior's virtuals (found in its vtable); 0: not known
static char wanted[64];              // a shortcut the app asked to use
static volatile int wanted_set;
static char seen_names[MAX][64];     // this round's buttons (their update() since the last poll)
static int seen_states[MAX], seen_vis[MAX], seen_count, quiet_polls;
static uint64_t wanted_at;           // when the app asked (ms), to give up on it

static int plausible(uint64_t v) {
  v = UNTAG(v);
  return v >= 0x10000 && !(v & 7) && v < 0x0000800000000000ull;
}

// The virtual at slot of the object at obj, or NULL when its vtable or the function is not the game's (a freed object).
static void *virtual_at(uint64_t obj, unsigned slot) {
  uintptr_t base = (uintptr_t)fn_img.base;
  uint64_t vt = UNTAG(*(uint64_t *)(uintptr_t)UNTAG(obj));
  if (vt < base || vt + slot + 8 > base + fn_img.span) return NULL;
  uint64_t f = *(uint64_t *)(uintptr_t)(vt + slot);
  if (f < base + fn_img.exec_lo || f >= base + fn_img.exec_hi) return NULL;
  return (void *)(uintptr_t)f;
}

// The prototype's name (PrototypeBase::name, a std::string at +8) into out, or "".
static void proto_name(uint64_t behavior, char out[64]) {
  out[0] = 0;
  uint64_t proto = *(uint64_t *)(uintptr_t)(UNTAG(behavior) + proto_off);
  if (!plausible(proto)) return;
  const char *p = *(const char **)(uintptr_t)(UNTAG(proto) + 8);
  uint64_t len = *(const uint64_t *)(uintptr_t)(UNTAG(proto) + 16);
  if (!p || len == 0 || len >= 64 || !plausible((uint64_t)(uintptr_t)p & ~7ull)) return;
  for (uint64_t i = 0; i < len; i++)
    if (p[i] < 0x20 || p[i] > 0x7e) return;
  memcpy(out, p, len);
  out[len] = 0;
}

static uint64_t now_ms(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return (uint64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

// ShortcutButton::update (the game's thread, each button while the bar is shown): the button is alive now, so its
// name and state are read here, and a shortcut the app asked for is used here (no pointer kept: a button kept till
// its destructor was used after it was freed, 0.343–0.344 — the game deletes them by more than D2 and D0).
// The widget is on the screen: its flags (agui::Widget +0x88: bit 2 on, bit 17 off, as setVisible keeps them) and
// every parent's (+0x50) say so (as sidemenu.c).
static int on_screen(uint64_t w) {
  for (int depth = 0; w && depth < 64; depth++) {
    uint32_t f = *(volatile uint32_t *)(uintptr_t)(UNTAG(w) + 0x88);
    if ((f & 0x20004u) != 4) return 0;
    w = *(uint64_t *)(uintptr_t)(UNTAG(w) + 0x50);
  }
  return 1;
}

static void button_seen(uint64_t self) {
  uint64_t beh = *(uint64_t *)(uintptr_t)(UNTAG(self) + behavior_off);
  if (!plausible(beh)) return;
  char nm[64];
  proto_name(beh, nm);
  if (!nm[0]) return;
  if (wanted_set && !strcmp(nm, wanted)) {
    wanted_set = 0;
    void (*actuate)(uint64_t) = (void (*)(uint64_t))virtual_at(beh, actuate_slot);
    if (actuate) actuate(beh);  // as a click on its button does
  }
  // the state of a button seen on the screen: the game has hidden copies too (the controller's), not always in step
  // (a click on the bar's button left a copy's switch on, 0.350)
  int vis = on_screen(self), at = -1;
  for (int k = 0; k < seen_count; k++)
    if (!strcmp(seen_names[k], nm)) at = k;
  if (at >= 0 && (seen_vis[at] || !vis)) return;
  if (at < 0 && seen_count >= MAX) return;
  int st = 0;
  if (toggleable_slot && toggled_slot) {  // a switch, and whether it is on (as the button draws it)
    int (*q)(uint64_t) = (int (*)(uint64_t))virtual_at(beh, toggleable_slot);
    if (q && (q(beh) & 1)) {
      st = 1;
      q = (int (*)(uint64_t))virtual_at(beh, toggled_slot);
      if (q && (q(beh) & 1)) st |= 2;
    }
  }
  if (at < 0) {
    at = seen_count++;
    memcpy(seen_names[at], nm, 64);
  }
  seen_states[at] = st;
  seen_vis[at] = vis;
}

void fn_shortcut_init(fn_image *img) {
  const uint32_t *g = (const uint32_t *)fn_find_symbol(img, "_ZNK14ShortcutButton16getBasePrototypeEv");
  const uint32_t *m = (const uint32_t *)fn_find_symbol(img, "_ZN14ShortcutButton10mouseClickERKN4agui10MouseEventE");
  if (!g || !m) return;
  if ((g[0] & 0xffc003ffu) == 0xf9400008u) behavior_off = ((g[0] >> 10) & 0xfff) * 8;  // ldr x8, [x0, #imm]
  for (int i = 1; i < 4 && !proto_off; i++)
    if ((g[i] & 0xffc003ffu) == 0xf9400100u) proto_off = ((g[i] >> 10) & 0xfff) * 8;  // ldr x0, [x8, #imm2]
  for (int i = 0; i < 40 && !actuate_slot; i++) {
    if ((m[i] & 0xffc003ffu) != 0xf9400260u) continue;  // ldr x0, [x19, #imm]: the behavior
    if (((m[i] >> 10) & 0xfff) * 8 != behavior_off) continue;
    for (int k = i + 1; k < i + 5; k++)
      if ((m[k] & 0xffc003ffu) == 0xf9400108u) {  // ldr x8, [x8, #S]
        actuate_slot = ((m[k] >> 10) & 0xfff) * 8;
        break;
      }
  }
  // isToggleable / isToggled: their slots, the places of the functions in ShortcutBehavior's vtable
  const uint64_t *vt = (const uint64_t *)fn_find_symbol(img, "_ZTV16ShortcutBehavior");
  uintptr_t fa = fn_find_symbol(img, "_ZNK16ShortcutBehavior12isToggleableEv"), fb = fn_find_symbol(img, "_ZNK16ShortcutBehavior9isToggledEv");
  for (int k = 2; vt && k < 120; k++) {  // past offset-to-top and the type info
    if (fa && vt[k] == fa) toggleable_slot = (k - 2) * 8;
    if (fb && vt[k] == fb) toggled_slot = (k - 2) * 8;
  }
  if (!behavior_off || !proto_off || !actuate_slot ||
      fn_hook_call(img, "_ZN14ShortcutButton6updateEv", (void (*)(void))button_seen) != 0) {
    behavior_off = 0;
    fn_log("shortcuts: not known in this game version");
    return;
  }
  fn_log("shortcuts: behavior +0x%x, prototype +0x%x, actuate slot 0x%x", behavior_off, proto_off, actuate_slot);
}

// From fn_game_poll (the game's thread): the names the buttons gave since the last poll, for the app. No update for
// a while: no bar (no names); a shortcut asked for and not on the bar for a second is forgotten.
void fn_shortcut_poll(void) {
  if (!behavior_off) return;
  if (seen_count) {
    for (int i = 0; i < seen_count; i++) {
      states[i] = seen_states[i];
      memcpy(names[i], seen_names[i], 64);
    }
    name_count = seen_count;
    seen_count = 0;
    quiet_polls = 0;
  } else if (++quiet_polls > 600) {
    name_count = 0;
  }
  if (wanted_set && now_ms() - wanted_at > 1000) wanted_set = 0;
}

#ifdef __ANDROID__
#include <jni.h>
// GameActivity.nativeShortcuts(): the names of the shortcuts on the game's bar, or null (not known / no game).
__attribute__((visibility("default"))) jobjectArray Java_com_factorynative_GameActivity_nativeShortcuts(JNIEnv *env, jclass cls) {
  (void)cls;
  int n = name_count;
  if (!behavior_off || n <= 0) return NULL;
  jclass str = (*env)->FindClass(env, "java/lang/String");
  jobjectArray out = (*env)->NewObjectArray(env, n, str, NULL);
  for (int i = 0; i < n; i++) {
    jstring s = (*env)->NewStringUTF(env, names[i]);
    (*env)->SetObjectArrayElement(env, out, i, s);
    (*env)->DeleteLocalRef(env, s);
  }
  return out;
}

// GameActivity.nativeShortcutStates(): per name of nativeShortcuts, bit 0 a switch, bit 1 on.
__attribute__((visibility("default"))) jintArray Java_com_factorynative_GameActivity_nativeShortcutStates(JNIEnv *env, jclass cls) {
  (void)cls;
  int n = name_count;
  if (!behavior_off || n <= 0) return NULL;
  jint v[MAX];
  for (int i = 0; i < n; i++) v[i] = states[i];
  jintArray out = (*env)->NewIntArray(env, n);
  (*env)->SetIntArrayRegion(env, out, 0, n, v);
  return out;
}

// GameActivity.nativeShortcut(name): use that shortcut (at the game's next event poll).
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeShortcut(JNIEnv *env, jclass cls, jstring name) {
  (void)cls;
  const char *s = (*env)->GetStringUTFChars(env, name, NULL);
  if (!s) return;
  size_t len = strlen(s);
  if (len < sizeof wanted) {
    memcpy(wanted, s, len + 1);
    wanted_at = now_ms();
    wanted_set = 1;
  }
  (*env)->ReleaseStringUTFChars(env, name, s);
}
#endif
