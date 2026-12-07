// The game's buttons by the minimap (SideMenu: production statistics, technology, factoriopedia, trains…) for the
// app: their tooltips (the app knows each from the game's locale, gui-side-menu.<name>) and where one is on the
// screen, for the app to click there as a finger does. The buttons are IconButtons (vtable checked) whose tooltip is set by
// agui::Widget::setToolTip(string&&) — kept from then until agui::Widget's destructor, so never a button gone. A
// click: agui::Widget::dispatchClick with a left click (it and agui::Button::mouseClick read only the event's button,
// +0xc: 1 left, 2 right). All of it in the game's thread (the hooks, fn_game_poll).
#include "fn.h"

#include <stdint.h>
#include <string.h>

#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)
#define MAX 256

static uintptr_t vt_icon[3];  // IconButton's, TipIconButton's, IconButtonWithNumber's vptrs
static uint64_t widgets[MAX];      // IconButtons with a tooltip, alive (the game's thread)
static char tips[MAX][128];        // their tooltips (UTF-8, cut at 127 bytes)
static char wanted[128];           // a tooltip the app asked to click
static volatile int wanted_set;
static int ready;
typedef struct {
  uint64_t at, size;  // x | y << 32, width | height << 32 (agui::Rectangle in x0, x1)
} rect_t;
static rect_t (*absolute_rect)(uint64_t widget);
static volatile int click_x, click_y, click_ready;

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
  absolute_rect = (rect_t (*)(uint64_t))fn_find_symbol(img, "_ZNK4agui6Widget20getAbsoluteRectangleEv");
  if (!vt_icon[0] || !absolute_rect) return;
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

// A widget is seen: its flags (+0x88, as agui::Widget::setVisible reads them: bit 2 on, bit 17 off) and every
// parent's (+0x50) say so.
static int seen(uint64_t w) {
  for (int depth = 0; w && depth < 64; depth++) {
    uint32_t f = *(volatile uint32_t *)(uintptr_t)(UNTAG(w) + 0x88);
    if ((f & 0x20004u) != 4) return 0;
    w = *(uint64_t *)(uintptr_t)(UNTAG(w) + 0x50);
  }
  return 1;
}


// From fn_game_poll (the game's thread): where the button the app asked for is — the one seen of those with that
// tooltip (the side menu's; not the hidden copies of the controller quick panel). The app clicks there as a finger
// does (agui's own dispatch of a made-up click did not open anything, 0.333–0.334).
void fn_sidemenu_poll(void) {
  if (!ready || !wanted_set) return;
  wanted_set = 0;
  for (int i = 0; i < MAX; i++) {
    if (!widgets[i] || strcmp(tips[i], wanted) || !seen(widgets[i])) continue;
    rect_t r = absolute_rect(widgets[i]);
    int x = (int)(uint32_t)r.at, y = (int)(uint32_t)(r.at >> 32), w = (int)(uint32_t)r.size, h = (int)(uint32_t)(r.size >> 32);
    if (w <= 0 || h <= 0 || x < 0 || y < 0) continue;
    click_x = x + w / 2;
    click_y = y + h / 2;
    click_ready = 1;
    return;
  }
  click_ready = -1;  // not seen now: no click (it would land in the world)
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

// GameActivity.nativeSideClickPoint(int[2]): 1 the point to click (game pixels) is in out, -1 the button is not seen,
// 0 not answered yet. Read once.
__attribute__((visibility("default"))) jint Java_com_factorynative_GameActivity_nativeSideClickPoint(JNIEnv *env, jclass cls, jintArray out) {
  (void)cls;
  int r = click_ready;
  if (r == 1 && (*env)->GetArrayLength(env, out) >= 2) {
    jint v[2] = {click_x, click_y};
    (*env)->SetIntArrayRegion(env, out, 0, 2, v);
  }
  click_ready = 0;
  return r;
}

// GameActivity.nativeSideButton(tooltip): where that button is, asked (answered at the game's next event poll).
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeSideButton(JNIEnv *env, jclass cls, jstring tip) {
  (void)cls;
  const char *s = (*env)->GetStringUTFChars(env, tip, NULL);
  if (!s) return;
  size_t len = strlen(s);
  if (len < sizeof wanted) {
    memcpy(wanted, s, len + 1);
    click_ready = 0;
    wanted_set = 1;
  }
  (*env)->ReleaseStringUTFChars(env, tip, s);
}
#endif
