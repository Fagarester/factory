// Whether the game's text input is a number field (the app's number pad instead of a keyboard there).
// Factorio 2.x number inputs (NumberInputGui: the request counts, limits, sliders' fields; DoubleNumberInputGui too)
// are plain agui::TextFields (expressions allowed: "2*50", "1k"), so the game starts their text input as text. Each
// NumberInputGui has its field inside it ("add x0, x0, #imm" before agui::TextBox::TextBox in its main constructor,
// 2.1.25: +0x18): kept in a list from its constructor to its destructor. The field with the focus comes from
// agui::TextBox::focusGained / focusLost. A number field: the focused one is in the list. (A TextField set numeric
// is started by the game as a number input itself: SDL gives it as TYPE_CLASS_NUMBER.) All in the game's thread;
// another game version without these: never a number.
#include "fn.h"

#include <stdint.h>

#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)
#define CTOR "_ZN14NumberInputGuiC2ESt8functionIFSt10unique_ptrIN4agui6SliderESt14default_deleteIS3_EEvEES0_IFvPS_dEES0_IFddEEN22NumberInputGuiSettings14NumberSettingsENSE_15DisplaySettingsE9NamedBoolI31ExternalSliderMoveProcessingTagE"

static unsigned field_off;  // the NumberInputGui's field inside it; 0: not found
static volatile uint64_t numbers[256];  // the number fields alive (0: a free place)
static volatile uint64_t focused;  // the text box with the focus, 0 none
static int ready;

static void number_made(uint64_t self) {
  uint64_t f = UNTAG(self) + field_off;
  for (int i = 0; i < 256; i++)
    if (!numbers[i]) {
      numbers[i] = f;
      return;
    }
}

static void number_gone(uint64_t self) {
  uint64_t f = UNTAG(self) + field_off;
  for (int i = 0; i < 256; i++)
    if (numbers[i] == f) numbers[i] = 0;
  if (focused == f) focused = 0;
}

static void focus_gained(uint64_t self) {
  focused = UNTAG(self);
}

static void focus_lost(uint64_t self) {
  if (focused == UNTAG(self)) focused = 0;
}

void fn_textnum_init(fn_image *img) {
  const uint32_t *c = (const uint32_t *)fn_find_symbol(img, CTOR);
  uintptr_t box = fn_find_symbol(img, "_ZN4agui7TextBoxC2EPKNS_12TextBoxStyleE");
  if (!c || !box) {
    fn_log("text input: number fields not known in this game version");
    return;
  }
  // the first "bl agui::TextBox::TextBox" and the "add x0, x0, #imm" right before it
  for (int i = 1; i < 64 && !field_off; i++) {
    uint32_t ins = c[i];
    if ((ins & 0xfc000000u) != 0x94000000u) continue;  // bl
    int32_t imm = (int32_t)(ins << 6) >> 6;
    if ((uintptr_t)&c[i] + (intptr_t)imm * 4 != box) continue;
    for (int k = i - 1; k >= i - 3 && k >= 0; k--)
      if ((c[k] & 0xffc003ffu) == 0x91000000u) {  // add x0, x0, #imm
        field_off = (c[k] >> 10) & 0xfff;
        break;
      }
    break;
  }
  if (!field_off || fn_hook_call(img, CTOR, (void (*)(void))number_made) != 0 ||
      fn_hook_call(img, "_ZN14NumberInputGuiD2Ev", (void (*)(void))number_gone) != 0 ||
      fn_hook_call(img, "_ZN4agui7TextBox11focusGainedE9NamedBoolINS_11TabbedInTagEE", (void (*)(void))focus_gained) != 0 ||
      fn_hook_call(img, "_ZN4agui7TextBox9focusLostEv", (void (*)(void))focus_lost) != 0) {
    fn_log("text input: number fields not known in this game version");
    return;
  }
  ready = 1;
  fn_log("text input: a number input's field at +0x%x", field_off);
}

// 1: the text input now is a number field, 0: not, -1: not known (this game version).
int fn_text_numeric(void) {
  if (!ready) return -1;
  uint64_t f = focused;
  if (!f) return 0;
  for (int i = 0; i < 256; i++)
    if (numbers[i] == f) return 1;
  return 0;
}

#ifdef __ANDROID__
#include <jni.h>
__attribute__((visibility("default"))) jint Java_com_factorynative_GameActivity_nativeTextNumeric(JNIEnv *env, jclass cls) {
  (void)env;
  (void)cls;
  return fn_text_numeric();
}
#endif
