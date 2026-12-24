// The player's quick bar, read from the game's memory (for the app's quick bar side panel).
// QuickBar* comes from the QuickBarGui constructor (x1 = QuickBar&, the local player's bar); item IDs map to
// prototypes through PrototypeList<ItemPrototype>::indexToPrototype. Layouts found in 2.1.19
// (QuickBar::at, QuickBarSlot::setID; checked in 2.1.24 on a save): pages = vector<vector<QuickBarSlot>> at
// QuickBar+0x10 (10 x 10), slot = 0x90 bytes, item ID u16 at +0x08 (quality u8 at +0x0a), type u8 at +0x88
// (1 = item, 0 = empty). Found in 2.1.25 (QuickBarItemSlot::getID / getElem): type 4 also an item ID at +0x08; type 2
// a pointer at +0x18 to an item (a blueprint, a book, a planner in the inventory) whose prototype ID is a u16 at
// +0x28; type 3 a record of the blueprint library (shown as a blueprint).
// The counts: the game's QuickBarItemSlot (a slot of its bar) keeps its place (QuickBarSlotLocation: page in the low
// byte, slot in the high) and sets its count with setCount(double) ("str d0, [x0, #imm]"); a hook keeps the count of
// each place (0: none in the inventory, the game draws it grey). The offsets come from the game's instructions.
#include "fn.h"

#include <stdio.h>
#include <string.h>
#ifdef __ANDROID__
#include <jni.h>
#endif

int fn_in_game(void);
static volatile uint64_t qb_ptr;     // QuickBar*
static uintptr_t index_to_proto;     // &std::vector<ItemPrototype*>
static unsigned count_off, place_off;  // QuickBarItemSlot: its count (double), its place (u16); 0: not found
static volatile float qb_count[10][10];  // per page and slot: the count the game last set, -1 unknown
// A blueprint's (book's) own icons, up to 4 SignalIDs per page and slot (0xffffffff: none), read in the game's thread
// when it sets the slot's count. A SignalID: u16 prototype ID, u8 type (0 item, 1 fluid, 2 virtual, 3 entity,
// 4 recipe, 5 space location, 6 quality, 7 asteroid chunk); the vector<SignalID> (8 bytes each) begins the icons.
static volatile uint32_t qb_icon[10][10][4];
static uintptr_t vt_bp_item, vt_bp_book, vt_rec_bp, vt_rec_book;
static unsigned off_item_icons, off_book_icons, off_rec_icons, off_recbook_icons;
typedef uint64_t (*proto_of_fn)(uint32_t signal);
static proto_of_fn proto_of;  // SignalIDBase::getPrototypeSafe() const: a prototype, or null

// Android heap pointers carry a tag in the top byte (0xb4…): compare and check without it.
#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)

static int readable_string(uintptr_t at, char *out, size_t cap) {
  const char *p = *(const char **)at;
  uint64_t len = *(const uint64_t *)(at + 8);
  if (!p || len == 0 || len >= cap || UNTAG(p) >= 0x0000800000000000ull || UNTAG(p) < 0x10000) return 0;
  for (uint64_t i = 0; i < len; i++) {
    char c = p[i];
    if (c < 0x20 || c > 0x7e) return 0;
  }
  memcpy(out, p, len);
  out[len] = 0;
  return 1;
}

static int plausible_ptr(uint64_t v) {
  v = UNTAG(v);
  return v >= 0x10000 && !(v & 7) && v < 0x0000800000000000ull;
}

static void gamestate_init(fn_image *img);

static uintptr_t slot_at(unsigned page, unsigned index);
static void read_icons(uint64_t self, unsigned page, unsigned index);

// QuickBarItemSlot::setCount(double): x0 the slot, d0 its count (the stub keeps both).
static void count_set(uint64_t self, double count) {
  uint16_t place = *(uint16_t *)(uintptr_t)(UNTAG(self) + place_off);
  unsigned page = place & 0xff, slot = place >> 8;
  if (page < 10 && slot < 10) {
    qb_count[page][slot] = (float)count;
    read_icons(self, page, slot);
  }
}

// "add x0, x0, #imm; ret": imm, or 0
static unsigned add_imm(uintptr_t fn) {
  if (!fn) return 0;
  uint32_t a = ((const uint32_t *)fn)[0], r = ((const uint32_t *)fn)[1];
  if ((a & 0xffc003ffu) != 0x91000000u || r != 0xd65f03c0u) return 0;
  return (a >> 10) & 0xfff;
}

static void icons_init(fn_image *img) {
  for (int p = 0; p < 10; p++)
    for (int i = 0; i < 10; i++)
      for (int k = 0; k < 4; k++) qb_icon[p][i][k] = 0xffffffffu;
  off_item_icons = add_imm(fn_find_symbol(img, "_ZNK13BlueprintItem15getPreviewIconsEv"));
  off_book_icons = add_imm(fn_find_symbol(img, "_ZNK13BlueprintBook15getPreviewIconsEv"));
  off_rec_icons = add_imm(fn_find_symbol(img, "_ZNK21SingleBlueprintRecord21getPreviewIconsDirectEv"));
  off_recbook_icons = add_imm(fn_find_symbol(img, "_ZNK19BlueprintBookRecord21getPreviewIconsDirectEv"));
  uintptr_t v;
  if ((v = fn_find_symbol(img, "_ZTV13BlueprintItem"))) vt_bp_item = v + 16;
  if ((v = fn_find_symbol(img, "_ZTV13BlueprintBook"))) vt_bp_book = v + 16;
  if ((v = fn_find_symbol(img, "_ZTV21SingleBlueprintRecord"))) vt_rec_bp = v + 16;
  if ((v = fn_find_symbol(img, "_ZTV19BlueprintBookRecord"))) vt_rec_book = v + 16;
  proto_of = (proto_of_fn)fn_find_symbol(img, "_ZNK12SignalIDBase16getPrototypeSafeEv");
  fn_log("quickbar: blueprint icons at 0x%x 0x%x, records 0x%x 0x%x", off_item_icons, off_book_icons, off_rec_icons,
         off_recbook_icons);
}

// The vector<SignalID> at icons: up to 4 into out (0xffffffff: none)
static void copy_icons(uintptr_t icons, uint32_t out[4]) {
  for (int k = 0; k < 4; k++) out[k] = 0xffffffffu;
  uint64_t b = *(uint64_t *)icons, e = *(uint64_t *)(icons + 8);
  if (!plausible_ptr(b) || UNTAG(e) < UNTAG(b) || UNTAG(e) - UNTAG(b) > 64) return;
  int n = (int)((UNTAG(e) - UNTAG(b)) / 8);
  for (int k = 0; k < n && k < 4; k++) {
    uint32_t sig = *(uint32_t *)(uintptr_t)(UNTAG(b) + k * 8);
    if (((sig >> 16) & 0xff) <= 7) out[k] = sig;
  }
}

// In the game's thread (count_set): a blueprint's or book's icons, in the inventory (type 2) or the library (type 3).
// The library's records: a map at gui+0x20 → +0x5c0 keyed by the slot's u16 +0x50 and u32 +0x54 (as
// QuickBarItemSlot::refreshCount looks them up, 2.1.25); every pointer checked, every class checked by its vtable.
static void read_icons(uint64_t self, unsigned page, unsigned index) {
  uint32_t out[4] = {0xffffffffu, 0xffffffffu, 0xffffffffu, 0xffffffffu};
  uintptr_t slot = slot_at(page, index);
  if (slot) {
    unsigned type = *(uint8_t *)(slot + 0x88);
    if (type == 2) {
      uint64_t item = *(uint64_t *)(slot + 0x18);
      if (plausible_ptr(item)) {
        uintptr_t it = (uintptr_t)UNTAG(item), vp = (uintptr_t)UNTAG(*(uint64_t *)it);
        if (vp == vt_bp_item && off_item_icons) copy_icons(it + off_item_icons, out);
        else if (vp == vt_bp_book && off_book_icons) copy_icons(it + off_book_icons, out);
      }
    } else if (type == 3) {
      uint64_t gui = *(uint64_t *)(uintptr_t)(UNTAG(self) + 0x440);
      uint64_t owner = plausible_ptr(gui) ? *(uint64_t *)(uintptr_t)(UNTAG(gui) + 0x20) : 0;
      if (plausible_ptr(owner)) {
        uint16_t ka = *(uint16_t *)(slot + 0x50);
        uint32_t kb = *(uint32_t *)(slot + 0x54);
        uintptr_t header = (uintptr_t)UNTAG(owner) + 0x5c0, found = 0;
        uint64_t node = *(uint64_t *)(header + 8);
        for (int depth = 0; depth < 64 && plausible_ptr(node); depth++) {  // std::map: left +0x10, right +0x18
          uintptr_t n = (uintptr_t)UNTAG(node);
          uint16_t na = *(uint16_t *)(n + 0x20);
          uint32_t nb = *(uint32_t *)(n + 0x24);
          if (na == ka && nb == kb) {
            found = n;
            break;
          }
          int less = na != ka ? na < ka : nb < kb;
          node = *(uint64_t *)(n + (less ? 0x18 : 0x10));
        }
        uint64_t rec = found ? *(uint64_t *)(found + 0x28) : 0;
        if (plausible_ptr(rec)) {
          uintptr_t r = (uintptr_t)UNTAG(rec), vp = (uintptr_t)UNTAG(*(uint64_t *)r);
          if (vp == vt_rec_bp && off_rec_icons) copy_icons(r + off_rec_icons, out);
          else if (vp == vt_rec_book && off_recbook_icons) copy_icons(r + off_recbook_icons, out);
        }
      }
    }
  }
  for (int k = 0; k < 4; k++) qb_icon[page][index][k] = out[k];
}

static void counts_init(fn_image *img) {
  for (int p = 0; p < 10; p++)
    for (int i = 0; i < 10; i++) qb_count[p][i] = -1;
  uintptr_t set = fn_find_symbol(img, "_ZN16QuickBarItemSlot8setCountEd");
  uintptr_t elem = fn_find_symbol(img, "_ZNK16QuickBarItemSlot7getElemEv");
  if (!set || !elem) {
    fn_log("quickbar: no slot counts in this game version");
    return;
  }
  uint32_t st = *(const uint32_t *)set;  // str d0, [x0, #imm]
  if ((st & 0xffc003ffu) == 0xfd000000u) count_off = ((st >> 10) & 0xfff) * 8;
  for (int i = 0; i < 8 && !place_off; i++) {  // ldrh w1, [x0, #imm]
    uint32_t ins = ((const uint32_t *)elem)[i];
    if ((ins & 0xffc003ffu) == 0x79400001u) place_off = ((ins >> 10) & 0xfff) * 2;
  }
  icons_init(img);
  if (!count_off || !place_off || fn_hook_call(img, "_ZN16QuickBarItemSlot8setCountEd", (void (*)(void))count_set) != 0) {
    count_off = place_off = 0;
    fn_log("quickbar: unknown slot code, no counts");
    return;
  }
  fn_log("quickbar: slot count at 0x%x, place at 0x%x", count_off, place_off);
}

void fn_quickbar_init(fn_image *img) {
  gamestate_init(img);
  index_to_proto = fn_find_symbol(img, "_ZN13PrototypeListI13ItemPrototypeE16indexToPrototypeE");
  if (fn_hook_store(img, "_ZN11QuickBarGuiC2ER8QuickBar10GuiContext", 1, &qb_ptr) != 0)
    fn_log("quickbar: QuickBarGui constructor not found");
  counts_init(img);
}

// The pages the two visible rows show (QuickBar+0x28: vector<u8>, one page per row), else 0 and 1.
static void rows_shown(uintptr_t qb, int pages, int rowpage[2]) {
  rowpage[0] = 0;
  rowpage[1] = 1;
  uint64_t rb = *(uint64_t *)(qb + 0x28), re = *(uint64_t *)(qb + 0x30);
  if (plausible_ptr(rb) && UNTAG(re) >= UNTAG(rb) + 2 && UNTAG(re) - UNTAG(rb) <= 16) {
    const uint8_t *rows = (const uint8_t *)(uintptr_t)rb;
    if (rows[0] < pages) rowpage[0] = rows[0];
    if (rows[1] < pages) rowpage[1] = rows[1];
  }
}

// The game's slot at page / index (QuickBar pages: vector<vector<QuickBarSlot>>), or 0.
static uintptr_t slot_at(unsigned page, unsigned index) {
  uintptr_t qb = (uintptr_t)qb_ptr;
  if (!qb) return 0;
  uint64_t pb = *(uint64_t *)(qb + 0x10), pe = *(uint64_t *)(qb + 0x18);
  if (!plausible_ptr(pb) || !plausible_ptr(pe) || UNTAG(pe) <= UNTAG(pb) || (UNTAG(pe) - UNTAG(pb)) % 24) return 0;
  if (page >= (UNTAG(pe) - UNTAG(pb)) / 24) return 0;
  uintptr_t pg = (uintptr_t)UNTAG(pb) + page * 24;
  uint64_t sb = *(uint64_t *)pg, se = *(uint64_t *)(pg + 8);
  if (!plausible_ptr(sb) || UNTAG(se) < UNTAG(sb) || index >= (UNTAG(se) - UNTAG(sb)) / 0x90) return 0;
  return (uintptr_t)UNTAG(sb) + index * 0x90;
}

// A SignalID's icon name for the app: "<type>/<prototype name>" (item, fluid, virtual, …), "" when not known.
static void signal_name(uint32_t sig, char *out, size_t cap) {
  static const char *const types[8] = {"item", "fluid", "virtual", "entity", "recipe", "space-location", "quality", "asteroid-chunk"};
  out[0] = 0;
  unsigned type = (sig >> 16) & 0xff;
  if (sig == 0xffffffffu || type > 7 || !proto_of) return;
  uint64_t proto = proto_of(sig);
  char name[64];
  if (!plausible_ptr(proto) || !readable_string((uintptr_t)UNTAG(proto) + 8, name, sizeof name)) return;
  snprintf(out, cap, "%s/%s", types[type], name);
}

// The blueprints' icons of the two visible rows: 4 per slot ("" none), as the game's bar last had them.
int fn_quickbar_icons(char out[80][80]) {
  for (int i = 0; i < 80; i++) out[i][0] = 0;
  uintptr_t qb = (uintptr_t)qb_ptr;
  if (!qb || !count_off) return 0;
  uint64_t pb = *(uint64_t *)(qb + 0x10), pe = *(uint64_t *)(qb + 0x18);
  if (!plausible_ptr(pb) || !plausible_ptr(pe) || UNTAG(pe) <= UNTAG(pb) || (UNTAG(pe) - UNTAG(pb)) % 24) return 0;
  int rowpage[2];
  rows_shown(qb, (int)((UNTAG(pe) - UNTAG(pb)) / 24), rowpage);
  for (int r = 0; r < 2; r++)
    for (int i = 0; i < 10; i++)
      for (int k = 0; k < 4; k++)
        if (rowpage[r] < 10) signal_name(qb_icon[rowpage[r]][i][k], out[(r * 10 + i) * 4 + k], 80);
  return 1;
}

// The counts of the two visible rows' slots (-1: not known), as the game's bar shows them. 0 when no bar yet.
int fn_quickbar_counts(float out[20]) {
  uintptr_t qb = (uintptr_t)qb_ptr;
  for (int i = 0; i < 20; i++) out[i] = -1;
  if (!qb || !count_off) return 0;
  uint64_t pb = *(uint64_t *)(qb + 0x10), pe = *(uint64_t *)(qb + 0x18);
  if (!plausible_ptr(pb) || !plausible_ptr(pe) || UNTAG(pe) <= UNTAG(pb) || (UNTAG(pe) - UNTAG(pb)) % 24) return 0;
  int rowpage[2];
  rows_shown(qb, (int)((UNTAG(pe) - UNTAG(pb)) / 24), rowpage);
  for (int r = 0; r < 2; r++)
    for (int i = 0; i < 10; i++)
      if (rowpage[r] < 10) out[r * 10 + i] = qb_count[rowpage[r]][i];
  return 1;
}

// The item names of the two visible quick bar rows (20 slots, NULL = empty) into names[] (each up to 63 chars).
// Row r shows page rows[r] (QuickBar+0x28: vector<u8>, one page per row; checked only as far as page 0 / 1 in
// row 1 / 2 on a save). Returns 0 when the bar is not known (no game yet).
int fn_quickbar_names(char names[20][64]) {
  uintptr_t qb = (uintptr_t)qb_ptr;
  if (!qb || !index_to_proto) return 0;
  uint64_t pb = *(uint64_t *)(qb + 0x10), pe = *(uint64_t *)(qb + 0x18);
  if (!plausible_ptr(pb) || !plausible_ptr(pe) || UNTAG(pe) <= UNTAG(pb) || (UNTAG(pe) - UNTAG(pb)) % 24) return 0;
  int pages = (int)((UNTAG(pe) - UNTAG(pb)) / 24);
  int rowpage[2];
  rows_shown(qb, pages, rowpage);
  uint64_t vb = *(uint64_t *)index_to_proto, ve = *(uint64_t *)(index_to_proto + 8);
  size_t nproto = plausible_ptr(vb) && UNTAG(ve) >= UNTAG(vb) ? (UNTAG(ve) - UNTAG(vb)) / 8 : 0;
  for (int r = 0; r < 2; r++) {
    uintptr_t page = pb + (uintptr_t)rowpage[r] * 24;
    uint64_t sb = *(uint64_t *)page, se = *(uint64_t *)(page + 8);
    int n = plausible_ptr(sb) && UNTAG(se) >= UNTAG(sb) ? (int)((UNTAG(se) - UNTAG(sb)) / 0x90) : 0;
    for (int i = 0; i < 10; i++) {
      char *out = names[r * 10 + i];
      out[0] = 0;
      if (i >= n) continue;
      uintptr_t slot = sb + i * 0x90;
      unsigned type = *(uint8_t *)(slot + 0x88), id = *(uint16_t *)(slot + 0x08);
      if (type == 3) {  // a record of the blueprint library: its own icons are not read, a blueprint's instead
        strcpy(out, "blueprint");
        continue;
      }
      if (type == 2) {  // an item in the inventory (blueprint, book, planner): its prototype
        uint64_t item = *(uint64_t *)(slot + 0x18);
        id = plausible_ptr(item) ? *(uint16_t *)(uintptr_t)(UNTAG(item) + 0x28) : 0xffff;
      } else if (type != 1 && type != 4) continue;
      if (id == 0xffff || id >= nproto) continue;
      uintptr_t proto = *(uintptr_t *)(vb + id * 8);
      if (plausible_ptr(proto)) readable_string(proto + 8, out, 64);  // PrototypeBase::name
    }
  }
  return 1;
}

#ifdef __ANDROID__
// GameActivity.nativeQuickBarIcons(): 80 names (4 per visible slot: "type/name", "" none), or null without a bar.
__attribute__((visibility("default"))) jobjectArray Java_com_factorynative_GameActivity_nativeQuickBarIcons(JNIEnv *env,
                                                                                                         jclass cls) {
  (void)cls;
  static char names[80][80];
  if (!fn_quickbar_icons(names)) return NULL;
  jclass str = (*env)->FindClass(env, "java/lang/String");
  jobjectArray out = (*env)->NewObjectArray(env, 80, str, NULL);
  for (int i = 0; i < 80; i++) {
    jstring s = (*env)->NewStringUTF(env, names[i]);
    (*env)->SetObjectArrayElement(env, out, i, s);
    (*env)->DeleteLocalRef(env, s);
  }
  return out;
}

// GameActivity.nativeQuickBarCounts(float[20]): the visible slots' counts (-1 unknown).
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeQuickBarCounts(JNIEnv *env, jclass cls,
                                                                                                   jfloatArray out) {
  (void)cls;
  float v[20];
  fn_quickbar_counts(v);
  if ((*env)->GetArrayLength(env, out) >= 20) (*env)->SetFloatArrayRegion(env, out, 0, 20, v);
}

// GameActivity.nativeQuickBar(): 20 item names of the visible rows ("" = empty slot), or null without a game.
__attribute__((visibility("default"))) jobjectArray Java_com_factorynative_GameActivity_nativeQuickBar(JNIEnv *env,
                                                                                                    jclass cls) {
  (void)cls;
  char names[20][64];
  if (!fn_quickbar_names(names)) return NULL;
  jclass str = (*env)->FindClass(env, "java/lang/String");
  jobjectArray out = (*env)->NewObjectArray(env, 20, str, NULL);
  for (int i = 0; i < 20; i++) {
    jstring s = (*env)->NewStringUTF(env, names[i]);
    (*env)->SetObjectArrayElement(env, out, i, s);
    (*env)->DeleteLocalRef(env, s);
  }
  return out;
}
#endif

// ---- in a game or in the menus: the app shows its keys only in a game. GameView(Game&, Player*,
// NamedBool<IsSImulationTag> (w3), …) makes the view of a game, also of the menu's background simulation (flag
// set); ~GameView (D2; D0 calls it) ends it. Found in 2.1.24.
// A new view is seen by the count of constructor calls: until 0.151 by its address, and a game's view made at the
// freed address of the menu's simulation view (the allocator gives the same block back) was not seen — the keys
// stayed hidden in a game (about 1 start in 10, controls.log 2026-11-25: no "world" line in that start).
static volatile uint64_t view_made, view_sim, view_gone, view_count;
static uint64_t game_view, seen_count;
static int view_hooked;
static volatile uint64_t world_from;  // the tick count when the world now shown came

static void gamestate_init(fn_image *img) {
  static const int regs[2] = {0, 3};
  volatile uint64_t *const dsts[2] = {&view_made, &view_sim};
  view_hooked =
      fn_hook_record(img, "_ZN8GameViewC2ER4GameP6Player9NamedBoolI15IsSImulationTagEP18EngineFramebuffersS4_I17MuteWindSoundsTagE",
                     2, regs, dsts, &view_count) == 0 &&
      fn_hook_store(img, "_ZN8GameViewD2Ev", 0, &view_gone) == 0;
  if (!view_hooked) fn_log("game state: GameView not found, the keys always show");
}

// 1 in a game, 0 in the menus, -1 unknown (this game version has no such functions).
int fn_in_game(void) {
  if (!view_hooked) return -1;
  uint64_t count = __atomic_load_n(&view_count, __ATOMIC_ACQUIRE);  // the stores of that call come before it
  if (count != seen_count) {
    seen_count = count;
    if (!(view_sim & 0xff)) {
      game_view = view_made;
      world_from = fn_tick_count;
      view_gone = 0;  // a view at the same address as an older, gone one
    }
  }
  if (game_view && view_gone == game_view) game_view = 0;
  return game_view != 0;
}

// Game ticks since the save was loaded (or the game begun)
uint64_t fn_world_ticks(void) {
  fn_in_game();
  return fn_tick_count - world_from;
}

#ifdef __ANDROID__
__attribute__((visibility("default"))) jint Java_com_factorynative_GameActivity_nativeInGame(JNIEnv *env, jclass cls) {
  (void)env;
  (void)cls;
  return fn_in_game();
}
#endif
