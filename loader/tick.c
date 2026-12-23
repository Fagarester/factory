// The game tick (Scenario::update or its successor): counted for the HUD's UPS.
#include <time.h>
#include <unistd.h>

#include "fn.h"

static long long now_ns(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec * 1000000000LL + t.tv_nsec;
}

// CPU time per tick for the measurement and the lab run (launcher's engineering settings): the update thread's and
// the whole game's, summed over ticks (GameActivity.nativeTickCpu reads them at the measurement's start and end).
static volatile uint64_t acc_ticks, acc_thread_ns, acc_proc_ns;

static long long cpu_ns(clockid_t c) {
  struct timespec t;
  clock_gettime(c, &t);
  return t.tv_sec * 1000000000LL + t.tv_nsec;
}

// The last ticks' start times (CLOCK_MONOTONIC ns) for libfnsdl's frame timeline (FN_GPU_PASSES): fn_tick_times.
static volatile uint64_t tick_ring[64];
static volatile unsigned tick_ring_n;

__attribute__((visibility("default"))) int fn_tick_times(uint64_t *out, int max) {
  unsigned n = tick_ring_n;
  int k = 0;
  for (; k < max && k < 64 && (unsigned)k < n; k++) out[k] = tick_ring[(n - 1 - k) % 64];  // the newest first
  return k;
}

static void tick(void) {
  static long long last_cpu, last_proc;
  tick_ring[tick_ring_n % 64] = (uint64_t)now_ns();
  tick_ring_n++;
  static pid_t tick_tid;
  fn_tick_count++;  // the HUD's UPS
  fn_prof_tick();
  long long cpu = cpu_ns(CLOCK_THREAD_CPUTIME_ID), proc = cpu_ns(CLOCK_PROCESS_CPUTIME_ID);
  pid_t tid = gettid();
  if (tid == tick_tid && cpu >= last_cpu && proc >= last_proc && last_proc) {
    acc_thread_ns += (uint64_t)(cpu - last_cpu);
    acc_proc_ns += (uint64_t)(proc - last_proc);
    acc_ticks++;
  }
  tick_tid = tid;  // another thread's clock: no difference to take this time
  last_cpu = cpu;
  last_proc = proc;
}

// Hooks the tick; 0 when hooked.
int fn_tick_hook(fn_image *img, const char *symbol) {
  return fn_hook_call(img, symbol, tick);
}

#ifdef __ANDROID__
#include <jni.h>
// {ticks, update thread CPU ns, game CPU ns} so far
__attribute__((visibility("default"))) void Java_com_factorynative_GameActivity_nativeTickCpu(JNIEnv *env, jclass cls, jlongArray out) {
  jlong v[3] = {(jlong)acc_ticks, (jlong)acc_thread_ns, (jlong)acc_proc_ns};
  if ((*env)->GetArrayLength(env, out) >= 3) (*env)->SetLongArrayRegion(env, out, 0, 3, v);
}
#endif
