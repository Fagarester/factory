// The local player's vehicle (the app's driving keys of the standard controls, an experiment): what the player rides
// (car or tank, train, spidertron) and where it faces.
//
// WalkingStateLogic::getVehicleOrPlayerWalkingStatus(GameAdapter const&, WalkingState::Type) runs for the local
// player's input (PlayerInputSource::updateWalkingStatus) in the game's thread. It asks the adapter (x1) one virtual
// question (vtable slot A) and only then for its vehicle (slot V: GameAdapter::getVehicle() const). A hook at its
// start does the same, in the same thread, before the game does: the vehicle, its class by its vtable, its
// orientation (Vehicle::getOrientation() const: a u32 field, a fraction of a turn, 0 = north, clockwise).
// The slots and the field's offset are read from the game's own instructions at start (2.1.19: A 0x68, V 0x3a0,
// orientation at 0xe0; 2.1.25: 0x68, 0x3a0, 0xe8), so another version works or the feature stays off.
#include "fn.h"

#include <string.h>
#include <time.h>
#ifdef __ANDROID__
#include <jni.h>
#endif

#define UNTAG(v) ((uint64_t)(v) & 0x00ffffffffffffffull)

enum { KIND_NONE, KIND_CAR, KIND_TRAIN, KIND_SPIDER };

static unsigned slot_ask, slot_vehicle, orient_off;  // bytes
static uintptr_t vt_car, vt_spider, vt_train[6];
static volatile int veh_kind;
static volatile uint32_t veh_orient;
static volatile int64_t veh_seen_ms;  // when the game last asked (0: never)
static int hooked;

static int64_t now_ms(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return (int64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

// LDR Xt, [Xn, #imm] (unsigned offset): its byte offset, or -1. Rt / Rn as given (-1: any).
static int ldr64_imm(uint32_t ins, int rt, int rn) {
  if ((ins & 0xffc00000u) != 0xf9400000u) return -1;
  if (rt >= 0 && (int)(ins & 31) != rt) return -1;
  if (rn >= 0 && (int)((ins >> 5) & 31) != rn) return -1;
  return (int)((ins >> 10) & 0xfff) * 8;
}

static int ldr32_imm(uint32_t ins, int rt, int rn) {
  if ((ins & 0xffc00000u) != 0xb9400000u) return -1;
  if ((int)(ins & 31) != rt || (int)((ins >> 5) & 31) != rn) return -1;
  return (int)((ins >> 10) & 0xfff) * 4;
}

static uintptr_t vtable(fn_image *img, const char *name) {
  uintptr_t v = fn_find_symbol(img, name);
  return v ? v + 16 : 0;  // the object's vptr: past offset-to-top and the type info
}

typedef uint64_t (*virt_fn)(uint64_t self);

static int kind_of(uint64_t veh) {
  if (!veh) return KIND_NONE;
  uintptr_t vp = (uintptr_t)UNTAG(*(uint64_t *)(uintptr_t)UNTAG(veh));
  if (vp == vt_car) return KIND_CAR;
  if (vp == vt_spider) return KIND_SPIDER;
  for (int i = 0; i < 6; i++)
    if (vt_train[i] && vp == vt_train[i]) return KIND_TRAIN;
  return KIND_NONE;  // another class: no driving keys
}

// At the start of getVehicleOrPlayerWalkingStatus: x0 the result's place, x1 the adapter (the stub keeps them).
static void asked(uint64_t x0, uint64_t adapter) {
  (void)x0;
  if (!adapter) return;
  uint64_t vt = *(uint64_t *)(uintptr_t)UNTAG(adapter);
  int kind = KIND_NONE;
  uint32_t orient = 0;
  if (((virt_fn) * (uint64_t *)(uintptr_t)(UNTAG(vt) + slot_ask))(adapter) & 1) {
    uint64_t veh = ((virt_fn) * (uint64_t *)(uintptr_t)(UNTAG(vt) + slot_vehicle))(adapter);
    kind = kind_of(veh);
    if (kind != KIND_NONE) orient = *(volatile uint32_t *)(uintptr_t)(UNTAG(veh) + orient_off);
  }
  static int logged_kind = -1;
  static uint32_t logged_orient;
  if (kind != logged_kind || (uint32_t)(orient - logged_orient + 0x02000000u) > 0x04000000u) {  // a change, or ~2.8°
    fn_log("vehicle: kind %d, orientation %.1f", kind, (double)orient / 4294967296.0 * 360.0);
    logged_kind = kind;
    logged_orient = orient;
  }
  veh_orient = orient;
  veh_kind = kind;
  __atomic_store_n(&veh_seen_ms, now_ms(), __ATOMIC_RELEASE);
}

void fn_vehicle_init(fn_image *img) {
  static const char walk[] = "_ZN17WalkingStateLogic31getVehicleOrPlayerWalkingStatusERK11GameAdapterN12WalkingState4TypeE";
  uintptr_t w = fn_find_symbol(img, walk), o = fn_find_symbol(img, "_ZNK7Vehicle14getOrientationEv");
  if (!w || !o) {
    fn_log("vehicle: functions not found, no driving keys");
    return;
  }
  // the two vtable slots: the first two "ldr x8, [x8, #imm]" (each right after "ldr x8, [x<adapter>]")
  const uint32_t *code = (const uint32_t *)w;
  int found = 0;
  for (int i = 0; i < 40 && found < 2; i++) {
    int off = ldr64_imm(code[i], 8, 8);
    if (off < 0) continue;
    if (found == 0) slot_ask = (unsigned)off;
    else slot_vehicle = (unsigned)off;
    found++;
  }
  // Vehicle::getOrientation: "ldr w0, [x0, #imm]; ret"
  int off = ldr32_imm(((const uint32_t *)o)[0], 0, 0);
  if (found < 2 || off < 0 || ((const uint32_t *)o)[1] != 0xd65f03c0u) {
    fn_log("vehicle: unknown code in this game version, no driving keys");
    return;
  }
  orient_off = (unsigned)off;
  vt_car = vtable(img, "_ZTV3Car");
  vt_spider = vtable(img, "_ZTV13SpiderVehicle");
  static const char *const trains[6] = {"_ZTV10Locomotive", "_ZTV10CargoWagon", "_ZTV10FluidWagon",
                                        "_ZTV14ArtilleryWagon", "_ZTV18InfinityCargoWagon", "_ZTV12RollingStock"};
  for (int i = 0; i < 6; i++) vt_train[i] = vtable(img, trains[i]);
  if (fn_hook_call(img, walk, (void (*)(void))asked) != 0) {
    fn_log("vehicle: hook failed");
    return;
  }
  hooked = 1;
  fn_log("vehicle: slots 0x%x 0x%x, orientation at 0x%x", slot_ask, slot_vehicle, orient_off);
}

// {kind (0 none, 1 car/tank, 2 train, 3 spidertron), orientation in degrees (0 north, clockwise), ms since the game
// last asked (-1: never / not hooked)}
void fn_vehicle_state(float out[3]) {
  int64_t seen = __atomic_load_n(&veh_seen_ms, __ATOMIC_ACQUIRE);
  out[0] = (float)veh_kind;
  out[1] = (float)((double)veh_orient / 4294967296.0 * 360.0);
  out[2] = hooked && seen ? (float)(now_ms() - seen) : -1.f;
}

#ifdef __ANDROID__
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeVehicle(JNIEnv *env, jclass cls,
                                                                                            jfloatArray out) {
  (void)cls;
  float v[3];
  fn_vehicle_state(v);
  if ((*env)->GetArrayLength(env, out) >= 3) (*env)->SetFloatArrayRegion(env, out, 0, 3, v);
}
#endif
