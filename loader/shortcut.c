// The game's shortcut bar (alt mode, undo, copy, paste, blueprint, planners…) for the app: which shortcuts the bar
// has, and one of them used as a click on its button does (a profile's radial menu).
// ShortcutButton keeps its ShortcutBehavior at +imm and the behavior its ShortcutPrototype at +imm2
// (ShortcutButton::getBasePrototype: "ldr x8, [x0, #imm]; ...; ldr x0, [x8, #imm2]", 2.1.25: +0x2a8, +0x10);
// ShortcutButton::mouseClick uses it with the behavior's virtual at slot S ("ldr x0, [x19, #imm]; …; ldr x8, [x8, #S]",
// 2.1.25: 0x38, actuate). The buttons are known from their update() until their destructor (D2 and D0: the game's
// delete has D2 inside D0, not called — missed, a freed button's behavior crashed 0.343); all of it in the game's
// thread (the update hook, fn_game_poll). Offsets from the game's instructions; another version: no shortcuts.
#include "fn.h"

#include <stdint.h>
#include <string.h>

#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)
#define MAX 48

static unsigned behavior_off, proto_off, actuate_slot;  // 0: not known
static uint64_t buttons[MAX];        // the bar's buttons alive (the game's thread only)
static char names[MAX][64];          // their shortcuts' names, for the app (copied in poll)
static volatile int name_count;
static volatile int states[MAX];     // per name: bit 0 a switch (toggleable), bit 1 on (toggled)
static unsigned toggleable_slot, toggled_slot;  // ShortcutBehavior's virtuals (found in its vtable); 0: not known
static char wanted[64];              // a shortcut the app asked to use
static volatile int wanted_set;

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

static void button_seen(uint64_t self) {
  uint64_t b = UNTAG(self);
  int free = -1;
  for (int i = 0; i < MAX; i++) {
    if (buttons[i] == b) return;
    if (!buttons[i] && free < 0) free = i;
  }
  if (free >= 0) buttons[free] = b;
}

static void button_gone(uint64_t self) {
  uint64_t b = UNTAG(self);
  for (int i = 0; i < MAX; i++)
    if (buttons[i] == b) buttons[i] = 0;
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
      fn_hook_call(img, "_ZN14ShortcutButton6updateEv", (void (*)(void))button_seen) != 0 ||
      fn_hook_call(img, "_ZN14ShortcutButtonD2Ev", (void (*)(void))button_gone) != 0 ||
      fn_hook_call(img, "_ZN14ShortcutButtonD0Ev", (void (*)(void))button_gone) != 0) {
    behavior_off = 0;
    fn_log("shortcuts: not known in this game version");
    return;
  }
  fn_log("shortcuts: behavior +0x%x, prototype +0x%x, actuate slot 0x%x", behavior_off, proto_off, actuate_slot);
}

// From fn_game_poll (the game's thread): the names for the app; a shortcut asked for is used.
void fn_shortcut_poll(void) {
  if (!behavior_off) return;
  int n = 0;
  int use = wanted_set;
  for (int i = 0; i < MAX; i++) {
    if (!buttons[i]) continue;
    uint64_t beh = *(uint64_t *)(uintptr_t)(buttons[i] + behavior_off);
    if (!plausible(beh)) continue;
    char nm[64];
    proto_name(beh, nm);
    if (!nm[0]) continue;
    int dup = 0;
    for (int k = 0; k < n; k++)
      if (!strcmp(names[k], nm)) dup = 1;
    if (!dup && n < MAX) {
      int st = 0;
      if (toggleable_slot && toggled_slot) {  // a switch, and whether it is on (as the button draws it)
        int (*q)(uint64_t) = (int (*)(uint64_t))virtual_at(beh, toggleable_slot);
        if (q && (q(beh) & 1)) {
          st = 1;
          q = (int (*)(uint64_t))virtual_at(beh, toggled_slot);
          if (q && (q(beh) & 1)) st |= 2;
        }
      }
      states[n] = st;
      memcpy(names[n++], nm, 64);
    }
    if (use && !strcmp(nm, wanted)) {
      use = 0;
      wanted_set = 0;
      void (*actuate)(uint64_t) = (void (*)(uint64_t))virtual_at(beh, actuate_slot);
      if (actuate) actuate(beh);  // as a click on its button does
    }
  }
  if (use) wanted_set = 0;  // not on the bar now
  name_count = n;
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
    wanted_set = 1;
  }
  (*env)->ReleaseStringUTFChars(env, name, s);
}
#endif
