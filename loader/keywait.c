// Whether the game waits for a key (Settings → Controls: a binding being assigned, "Ожидание"): the app shows a
// keyboard that presses keys then. ControlSettingsGui keeps the button being assigned at +imm (InControlSettingsGui::
// isListeningToEvent: "ldr x8, [x0, #0x10]; ldr x8, [x8, #imm]", 2.1.25: +0x2ab8; not null: waiting). The window is
// known from its own calls (addCategory while it is made, refreshCategories, stopAssigningControl) until its
// destructor; the field is read in fn_game_poll, in the game's thread like those, so never in a window gone.
#include "fn.h"

#include <stdint.h>

#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)

static unsigned assigning_off;  // 0: not known
static uint64_t gui;            // the controls window, 0 none (the game's thread only)
static volatile int waiting;
static volatile int stop_asked;  // the app's keyboard put away: the game stops waiting (its own stopAssigningControl)
static void (*stop_assigning)(uint64_t gui);

static void gui_seen(uint64_t self) {
  gui = UNTAG(self);
}

static void gui_gone(uint64_t self) {
  if (gui == UNTAG(self)) gui = 0;
  waiting = 0;
}

void fn_keywait_init(fn_image *img) {
  const uint32_t *f = (const uint32_t *)fn_find_symbol(img, "_ZNK20InControlSettingsGui18isListeningToEventEv");
  // ldr x8, [x0, #0x10]; ldr x8, [x8, #imm]
  if (!f || f[0] != 0xf9400808u || (f[1] & 0xffc003ffu) != 0xf9400108u) {
    fn_log("key wait: not known in this game version");
    return;
  }
  assigning_off = ((f[1] >> 10) & 0xfff) * 8;
  stop_assigning = (void (*)(uint64_t))fn_find_symbol(img, "_ZN18ControlSettingsGui20stopAssigningControlEv");
  if (fn_hook_call(img, "_ZN18ControlSettingsGui11addCategoryEONSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEEN12ControlInput8CategoryE",
                   (void (*)(void))gui_seen) != 0 ||
      fn_hook_call(img, "_ZN18ControlSettingsGui17refreshCategoriesEv", (void (*)(void))gui_seen) != 0 ||
      fn_hook_call(img, "_ZN18ControlSettingsGui20stopAssigningControlEv", (void (*)(void))gui_seen) != 0 ||
      fn_hook_call(img, "_ZN18ControlSettingsGuiD2Ev", (void (*)(void))gui_gone) != 0) {
    assigning_off = 0;
    fn_log("key wait: hooks failed");
    return;
  }
  fn_log("key wait: the button being assigned at +0x%x", assigning_off);
}

// From fn_game_poll (the game's thread, every event poll).
void fn_keywait_poll(void) {
  if (!assigning_off) return;
  uint64_t g = gui;
  waiting = g && *(volatile uint64_t *)(uintptr_t)(g + assigning_off) != 0;
  if (stop_asked) {
    stop_asked = 0;
    if (waiting && stop_assigning) {
      stop_assigning(g);  // as the game ends a wait itself: the button shows its keys again
      waiting = 0;
    }
  }
}

#ifdef __ANDROID__
#include <jni.h>
// GameActivity.nativeStopKeyWait(): the app's keyboard was put away (✕, beside it, Back): no key is assigned.
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeStopKeyWait(JNIEnv *env, jclass cls) {
  (void)env;
  (void)cls;
  stop_asked = 1;
}

// GameActivity.nativeKeyWanted(): 1 the game waits for a key, 0 not, -1 not known.
__attribute__((visibility("default"))) jint Java_com_factorynative_GameActivity_nativeKeyWanted(JNIEnv *env, jclass cls) {
  (void)env;
  (void)cls;
  return assigning_off ? waiting : -1;
}
#endif
