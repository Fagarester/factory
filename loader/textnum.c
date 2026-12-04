// Whether the game's text input is a number field (the app's number pad instead of a keyboard there).
// agui::TextField::setNumeric(bool, bool, bool) keeps the field's "numbers only" in a byte ("strb w1, [x0, #imm]",
// 2.1.25: +0xa64); agui::TextField::queryTextInputInfo() reads it when the game takes text input in the field, and
// calls agui::TextBox::queryTextInputInfo() (every text box: the chat, the search) on the same widget. A hook at the
// start of each: the text box asked last is the input now, a number field if the text field asked with it is it and
// has the byte set. The offset comes from the game's own instruction; another version without it: never a number.
#include "fn.h"

#include <stdint.h>

#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)

static unsigned numeric_off;  // 0: not found
static volatile uint64_t field, field_numeric, box;

static void field_asked(uint64_t self) {
  field = self;
  field_numeric = self ? *(volatile uint8_t *)(uintptr_t)(UNTAG(self) + numeric_off) & 1 : 0;
}

static void box_asked(uint64_t self) {
  box = self;
}

void fn_textnum_init(fn_image *img) {
  const uint32_t *set = (const uint32_t *)fn_find_symbol(img, "_ZN4agui9TextField10setNumericEbbb");
  if (!set) return;
  for (int i = 0; i < 4 && !numeric_off; i++)  // strb w1, [x0, #imm]
    if ((set[i] & 0xffc003ffu) == 0x39000001u) numeric_off = (set[i] >> 10) & 0xfff;
  if (!numeric_off || fn_hook_call(img, "_ZN4agui9TextField18queryTextInputInfoEv", (void (*)(void))field_asked) != 0 ||
      fn_hook_call(img, "_ZN4agui7TextBox18queryTextInputInfoEv", (void (*)(void))box_asked) != 0) {
    numeric_off = 0;
    fn_log("text input: number fields not known in this game version");
    return;
  }
  fn_log("text input: a field's \"numbers only\" at 0x%x", numeric_off);
}

// 1: the text input now is a number field, 0: text, -1: not known (this game version).
int fn_text_numeric(void) {
  if (!numeric_off) return -1;
  uint64_t b = box, f = field;
  return b && b == f && field_numeric;
}

#ifdef __ANDROID__
#include <jni.h>
__attribute__((visibility("default"))) jint Java_com_factorynative_GameActivity_nativeTextNumeric(JNIEnv *env, jclass cls) {
  (void)env;
  (void)cls;
  return fn_text_numeric();
}
#endif
