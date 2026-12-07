// The game's buttons by the minimap (SideMenu: production statistics, technology, factoriopedia, trains…) for the
// app: their tooltips (the app knows each from the game's locale, gui-side-menu.<name>) and a click on one, as a
// mouse click on it does. The buttons are IconButtons (vtable checked) whose tooltip is set by
// agui::Widget::setToolTip(string&&) — kept from then until agui::Widget's destructor, so never a button gone. A
// click: agui::Widget::dispatchClick with a left click (it and agui::Button::mouseClick read only the event's button,
// +0xc: 1 left, 2 right). All of it in the game's thread (the hooks, fn_game_poll).
#include "fn.h"

#include <stdint.h>
#include <string.h>

#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)
#define MAX 256

static uintptr_t vt_icon[3];  // IconButton's, TipIconButton's, IconButtonWithNumber's vptrs
static void (*dispatch_click)(uint64_t widget, const void *event);
static uint64_t widgets[MAX];      // IconButtons with a tooltip, alive (the game's thread)
static char tips[MAX][128];        // their tooltips (UTF-8, cut at 127 bytes)
static char wanted[128];           // a tooltip the app asked to click
static volatile int wanted_set;
static int ready;

// Keeps widget w with the tooltip in str (a std::string); icon: it is surely an icon button (its constructor).
static void keep(uint64_t self, uint64_t str, int icon) {
  uint64_t w = UNTAG(self);
  if (!w || !str) return;
  int known = icon;
  for (int i = 0; i < MAX && !known; i++)
    if (widgets[i] == w) known = 1;
  if (!known) {
    uint64_t vp = UNTAG(*(uint64_t *)(uintptr_t)w);
    for (int k = 0; k < 3; k++)
      if (vt_icon[k] && vp == vt_icon[k]) known = 1;
  }
  if (!known) return;
  const char *p = *(const char **)(uintptr_t)UNTAG(str);
  uint64_t len = *(const uint64_t *)(uintptr_t)(UNTAG(str) + 8);
  if (!p || len == 0) return;
  if (len > 127) {
    len = 127;
    while (len > 0 && ((uint8_t)p[len] & 0xc0) == 0x80) len--;  // not inside a UTF-8 letter
  }
  int at = -1;
  for (int i = 0; i < MAX; i++) {
    if (widgets[i] == w) {
      at = i;
      break;
    }
    if (!widgets[i] && at < 0) at = i;
  }
  if (at < 0) return;
  memcpy(tips[at], p, len);
  tips[at][len] = 0;
  widgets[at] = w;
}

// agui::Widget::setToolTip(…) (every overload: the text in x1)
static void tooltip_set(uint64_t self, uint64_t str) {
  keep(self, str, 0);
}

// IconButton's constructors with a tooltip: x2 (Sprite const&, string&&, …) or x4 (Sprite, Sprite, style, string const&)
static void made_x2(uint64_t self, uint64_t sprite, uint64_t str) {
  (void)sprite;
  keep(self, str, 1);
}

static void made_x4(uint64_t self, uint64_t s1, uint64_t s2, uint64_t style, uint64_t str) {
  (void)s1;
  (void)s2;
  (void)style;
  keep(self, str, 1);
}

static void widget_gone(uint64_t self) {
  uint64_t w = UNTAG(self);
  for (int i = 0; i < MAX; i++)
    if (widgets[i] == w) {
      widgets[i] = 0;
      tips[i][0] = 0;
    }
}

void fn_sidemenu_init(fn_image *img) {
  static const char *const vts[3] = {"_ZTV10IconButton", "_ZTV13TipIconButton", "_ZTV20IconButtonWithNumber"};
  for (int k = 0; k < 3; k++) {
    uintptr_t vt = fn_find_symbol(img, vts[k]);
    vt_icon[k] = vt ? vt + 16 : 0;
  }
  dispatch_click = (void (*)(uint64_t, const void *))fn_find_symbol(img, "_ZN4agui6Widget13dispatchClickERKNS_10MouseEventE");
  if (!vt_icon[0] || !dispatch_click) return;
  static const char *const tips_set[] = {
      "_ZN4agui6Widget10setToolTipEONSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEE",
      "_ZN4agui6Widget10setToolTipERKNSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEE",
      "_ZN4agui6Widget10setToolTipERKNSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEES8_",
      "_ZN4agui6Widget22setToolTipWithInfoIconEONSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEE",
      "_ZN4agui6Widget22setToolTipWithInfoIconERKNSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEE"};
  static const char *const made2[] = {
      "_ZN10IconButtonC2ERK6SpriteONSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEEPKN4agui11ButtonStyleEPNSA_17GenericTargetableESt8functionIFvRKNSA_10MouseEventEEE",
      "_ZN10IconButtonC2ERK6SpriteONSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEEPKN4agui11ButtonStyleEPNSA_17GenericTargetableESt8functionIFvvEE",
      "_ZN10IconButtonC2ERK6SpriteONSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEEPN4agui17GenericTargetableESt8functionIFvvEE"};
  int hooked = 0;
  for (size_t k = 0; k < sizeof tips_set / sizeof *tips_set; k++)
    hooked += fn_hook_call(img, tips_set[k], (void (*)(void))tooltip_set) == 0;
  for (size_t k = 0; k < sizeof made2 / sizeof *made2; k++)
    hooked += fn_hook_call(img, made2[k], (void (*)(void))made_x2) == 0;
  hooked += fn_hook_call(img, "_ZN10IconButtonC2ERK6SpriteS2_PKN4agui11ButtonStyleERKNSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEE",
                         (void (*)(void))made_x4) == 0;
  if (!hooked || fn_hook_call(img, "_ZN4agui6WidgetD2Ev", (void (*)(void))widget_gone) != 0) {
    fn_log("side menu: not known in this game version");
    return;
  }
  ready = 1;
  fn_log("side menu: ready");
}

// From fn_game_poll (the game's thread): a button the app asked for is clicked.
void fn_sidemenu_poll(void) {
  if (!ready || !wanted_set) return;
  wanted_set = 0;
  // every button with that tooltip (the side menu's, and the hidden copies of the game's controller quick panel):
  // dispatchClick itself lets through only the ones that take clicks now (its first checks)
  uint64_t hit[MAX];
  int n = 0;
  for (int i = 0; i < MAX; i++)
    if (widgets[i] && !strcmp(tips[i], wanted)) hit[n++] = widgets[i];
  for (int k = 0; k < n; k++) {
    int alive = 0;  // a click before may have rebuilt the GUI: only a button still kept (not destroyed since)
    for (int i = 0; i < MAX && !alive; i++)
      if (widgets[i] == hit[k]) alive = 1;
    if (!alive) continue;
    uint8_t event[64];  // an agui::MouseEvent: only its button is read (+0xc, 1 = left)
    memset(event, 0, sizeof event);
    event[0xc] = 1;
    dispatch_click(hit[k], event);
  }
}

#ifdef __ANDROID__
#include <jni.h>
// GameActivity.nativeSideButtons(): the tooltips of the game's icon buttons alive (the app picks the side menu's).
__attribute__((visibility("default"))) jobjectArray Java_com_factorynative_GameActivity_nativeSideButtons(JNIEnv *env, jclass cls) {
  (void)cls;
  if (!ready) return NULL;
  char copy[MAX][128];
  int n = 0;
  for (int i = 0; i < MAX; i++)
    if (widgets[i] && tips[i][0]) {
      memcpy(copy[n], tips[i], 128);
      copy[n][127] = 0;
      n++;
    }
  jclass str = (*env)->FindClass(env, "java/lang/String");
  jobjectArray out = (*env)->NewObjectArray(env, n, str, NULL);
  for (int i = 0; i < n; i++) {
    jstring s = (*env)->NewStringUTF(env, copy[i]);
    if (!s) {
      (*env)->ExceptionClear(env);  // a tooltip cut inside a UTF-8 letter
      continue;
    }
    (*env)->SetObjectArrayElement(env, out, i, s);
    (*env)->DeleteLocalRef(env, s);
  }
  return out;
}

// GameActivity.nativeSideButton(tooltip): that button clicked (at the game's next event poll).
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSideButton(JNIEnv *env, jclass cls, jstring tip) {
  (void)cls;
  const char *s = (*env)->GetStringUTFChars(env, tip, NULL);
  if (!s) return;
  size_t len = strlen(s);
  if (len < sizeof wanted) {
    memcpy(wanted, s, len + 1);
    wanted_set = 1;
  }
  (*env)->ReleaseStringUTFChars(env, tip, s);
}
#endif
