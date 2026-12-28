// Vulkan device, memory, frames and transfers for the Vulkan renderer (see vk_internal.h).
#include "vk_internal.h"
#include "vk_debug.h"
#include "../tex/astc.h"
#include "../tex/direct.h"

#include <pthread.h>
#include <stdarg.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

uint64_t vk_now_ns(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return (uint64_t)t.tv_sec * 1000000000ull + (uint64_t)t.tv_nsec;
}

fnvk_device vk;
int vk_core_native;
uint64_t vk_frame_serial = 1, vk_cmd_epoch;
void (*vk_end_pass_hook)(void);
void (*vk_release_hook)(int all);
static int release_all;  // vk_finish: the memory of the frame just made too

static int has_ext(VkExtensionProperties *e, uint32_t n, const char *name) {
  for (uint32_t i = 0; i < n; i++)
    if (!strcmp(e[i].extensionName, name)) return 1;
  return 0;
}

static uint32_t mem_type(uint32_t bits, VkMemoryPropertyFlags want) {
  for (uint32_t i = 0; i < vk.mem.memoryTypeCount; i++)
    if ((bits & (1u << i)) && (vk.mem.memoryTypes[i].propertyFlags & want) == want) return i;
  return UINT32_MAX;
}

// ---------------------------------------------------------------- frames
typedef struct {
  void (*fn)(void *);
  void *arg;
} deferred;

typedef struct {
  VkCommandPool pool;
  VkCommandBuffer *cbs;  // in the order they are submitted; used: begun in this frame
  uint64_t *epochs;      // vk_cmd_epoch of each
  unsigned ncbs, used;
  VkCommandBuffer *seq;  // as they are submitted: each as it was begun, some once more (vk_cmd_again)
  unsigned nseq, capseq;
  unsigned main;         // the one vk_cmd gives; main - 1 is its early one after a split
  int early, split;
  VkFence fence;
  int recording, submitted;
  vk_slice *retired;
  size_t nretired, capretired;
  deferred *defs;
  size_t ndefs, capdefs;
  uint64_t staged;
  VkDescriptorPool *dpools;  // without push descriptors: sets for this frame, reset when it is recorded again
  unsigned ndpools, curdpool;
} frame;

static frame frames[FNVK_FRAMES];
static unsigned cur;
int vk_cmd_twice;  // command buffers begun now may be submitted more than once

static int seq_add(frame *f, VkCommandBuffer c) {
  if (f->nseq == f->capseq) {
    unsigned cap = f->capseq ? f->capseq * 2 : 32;
    VkCommandBuffer *s = realloc(f->seq, cap * sizeof *s);
    if (!s) return 0;
    f->seq = s;
    f->capseq = cap;
  }
  f->seq[f->nseq++] = c;
  return 1;
}

// GPU time per command buffer ("vkgpu"): a timestamp at its start and end, read once its fence has signalled
static VkQueryPool timestamps;
static int stamped[FNVK_FRAMES];
static double ts_period;  // ns per timestamp tick
static uint64_t ts_mask;

static void timestamps_init(void) {
  if (!FNLOG_ON(FNLOG_VKGPU)) return;
  uint32_t nq = 0;
  vkGetPhysicalDeviceQueueFamilyProperties(vk.pd, &nq, NULL);
  VkQueueFamilyProperties *qf = calloc(nq ? nq : 1, sizeof *qf);
  if (!qf) return;
  vkGetPhysicalDeviceQueueFamilyProperties(vk.pd, &nq, qf);
  uint32_t bits = vk.qfam < nq ? qf[vk.qfam].timestampValidBits : 0;
  free(qf);
  if (!bits || vk.props.limits.timestampPeriod <= 0) {
    FNLOG(FNLOG_VKGPU, "no timestamps on the graphics queue: no GPU times");
    return;
  }
  VkQueryPoolCreateInfo ci = {VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, NULL, 0, VK_QUERY_TYPE_TIMESTAMP,
                              2 * FNVK_FRAMES, 0};
  if (vkCreateQueryPool(vk.dev, &ci, NULL, &timestamps) != VK_SUCCESS) {
    timestamps = VK_NULL_HANDLE;
    return;
  }
  ts_period = vk.props.limits.timestampPeriod;
  ts_mask = bits >= 64 ? ~0ull : (1ull << bits) - 1;
  FNLOG(FNLOG_VKGPU, "GPU timestamps: %u bits, %.2f ns per tick", bits, ts_period);
}

static void timestamps_read(unsigned slot) {
  if (!timestamps || !stamped[slot]) return;
  stamped[slot] = 0;
  uint64_t t[2];
  if (vkGetQueryPoolResults(vk.dev, timestamps, slot * 2, 2, sizeof t, t, 8, VK_QUERY_RESULT_64_BIT) != VK_SUCCESS)
    return;
  uint64_t d = (t[1] - t[0]) & ts_mask;
  vks.gpu_ns += (uint64_t)(d * ts_period);
  vks.gpu_cmds++;
}

static void slice_free(vk_slice s);

static void vk_trim(void);
static void frame_release(frame *f) {
  static unsigned n;
  if (vk_release_hook) vk_release_hook(release_all);
  for (size_t i = 0; i < f->nretired; i++) slice_free(f->retired[i]);
  f->nretired = 0;
  if (++n % 64 == 0) vk_trim();
  for (size_t i = 0; i < f->ndefs; i++) f->defs[i].fn(f->defs[i].arg);
  f->ndefs = 0;
  f->staged = 0;
}

int vk_lost;

void vk_set_lost(const char *where, VkResult r) {
  if (vk_lost) return;
  vk_lost = 1;
  fnvk_log("the GPU is lost: %s: %s (frame %llu); no more drawing", where, vk_result_name(r),
           (unsigned long long)vk_frame_serial);
  const char *d = getenv("FN_PROF_DIR");
  if (!d) return;
  char path[512];
  snprintf(path, sizeof path, "%s/vk-lost.txt", d);
  FILE *f = fopen(path, "w");
  if (!f) return;
  fprintf(f, "%s: %s\n", where, vk_result_name(r));
  fclose(f);
}

void (*vk_fence_hook)(VkFence);
static void frame_wait(frame *f) {
  if (!f->submitted) return;
  uint64_t t0 = vk_now_ns();
  VkResult wr = VK_TIMEOUT;
  for (int i = 0; i < 6 && wr == VK_TIMEOUT && !vk_lost; i++) {
    wr = vkWaitForFences(vk.dev, 1, &f->fence, VK_TRUE, 5000000000ull);
    if (wr == VK_TIMEOUT) fnvk_log("the GPU works on frame %llu for over %d s", (unsigned long long)vk_frame_serial, 5 * (i + 1));
  }
  vks.fence_wait_ns += vk_now_ns() - t0;
  if (wr) {
    vk_set_lost("vkWaitForFences", wr);
    return;  // what the frame used is kept: the GPU may still be on it
  }
  if (vk_fence_hook) vk_fence_hook(f->fence);
  VKCHECK(vkResetFences(vk.dev, 1, &f->fence));
  f->submitted = 0;
  timestamps_read((unsigned)(f - frames));
  frame_release(f);
}

// The frame's next command buffer, begun; 0 on failure.
static int cb_next(frame *f) {
  if (f->used == f->ncbs) {
    VkCommandBuffer *c = realloc(f->cbs, (f->ncbs + 1) * sizeof *c);
    if (c) f->cbs = c;
    uint64_t *e = realloc(f->epochs, (f->ncbs + 1) * sizeof *e);
    if (e) f->epochs = e;
    if (!c || !e) return 0;
    VkCommandBufferAllocateInfo ai = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, NULL, f->pool,
                                      VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1};
    if (vkAllocateCommandBuffers(vk.dev, &ai, &f->cbs[f->ncbs])) return 0;
    f->ncbs++;
  }
  VkCommandBufferBeginInfo bi = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, NULL,
                                 vk_cmd_twice ? VK_COMMAND_BUFFER_USAGE_SIMULTANEOUS_USE_BIT : VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT, NULL};
  VkResult r = vkBeginCommandBuffer(f->cbs[f->used], &bi);
  if (r) {
    fnvk_log("vkBeginCommandBuffer: %s", vk_result_name(r));
    if (f->used) return 0;  // the first is needed whatever happens
  }
  static uint64_t epochs;
  if (!seq_add(f, f->cbs[f->used])) return 0;
  f->epochs[f->used++] = ++epochs;
  return 1;
}

int vk_cmd_split(void) {
  vk_cmd();
  frame *f = &frames[cur];
  unsigned n = f->used;
  if (!cb_next(f)) return 0;
  if (!cb_next(f)) {  // the early one alone is the current one then
    f->main = n;
    f->split = 0;
    vk_cmd_epoch = f->epochs[n];
    return 0;
  }
  f->main = n + 1;
  f->split = 1;
  vk_cmd_epoch = f->epochs[f->main];
  return 1;
}

int vk_cmd_cut(void) {
  vk_cmd();
  frame *f = &frames[cur];
  if (f->early || !cb_next(f)) return -1;
  f->main = f->used - 1;
  f->split = 0;
  vk_cmd_epoch = f->epochs[f->main];
  return (int)f->nseq - 1;
}

int vk_cmd_again(int from, int to) {
  frame *f = &frames[cur];
  if (!f->recording || f->early || from < 0 || to > (int)f->nseq || to <= from) return 0;
  unsigned had = f->nseq;
  for (int i = from; i < to; i++)
    if (!seq_add(f, f->seq[i])) return f->nseq = had, 0;
  if (vk_cmd_cut() >= 0) return 1;
  f->nseq = had;
  return 0;
}

void vk_cmd_early(int on) {
  frame *f = &frames[cur];
  if (!f->recording || !f->split) return;
  f->early = on;
  vk_cmd_epoch = f->epochs[f->main - (on ? 1 : 0)];
}

void (*vk_cmd_hook)(void);
VkCommandBuffer vk_cmd(void) {
  if (vk_cmd_hook) vk_cmd_hook();
  frame *f = &frames[cur];
  if (!f->recording) {
    VKCHECK(vkResetCommandPool(vk.dev, f->pool, 0));
    for (unsigned i = 0; i < f->ndpools; i++) VKCHECK(vkResetDescriptorPool(vk.dev, f->dpools[i], 0));
    f->curdpool = 0;
    f->used = f->main = f->nseq = 0;
    f->early = f->split = 0;
    cb_next(f);
    f->recording = 1;
    vk_cmd_epoch = f->epochs[0];
    if (timestamps) {
      vkCmdResetQueryPool(f->cbs[0], timestamps, cur * 2, 2);
      vkCmdWriteTimestamp(f->cbs[0], VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, timestamps, cur * 2);
    }
  }
  return f->cbs[f->main - (f->early ? 1 : 0)];
}

static VkSemaphore sub_wait[4], sub_signal[4];  // each generated frame has a window image of its own
static VkPipelineStageFlags sub_stage[4];
static uint32_t sub_nwait, sub_nsignal;

void (*vk_queue_hook)(int all);
void (*vk_later_hook)(void);

typedef struct {  // the submit that is put off (vk_end_frame_later)
  frame *f;
  VkSemaphore wait[4], signal[4];
  VkPipelineStageFlags stage[4];
  uint32_t nwait, nsignal;
  uint32_t hooked;  // the part that comes after vk_between_hook, 0: none
  uint64_t nth;     // of all with one
  int turn;         // 0, 1 by frames with one: two of all that the one still in hand may use
  int sent;         // the first parts are with the GPU already (vk_submit_early); 2: before the last part of the frame before
  uint32_t first;   // the parts sent first of all
  uint32_t of[4], from[7], nparts;  // which part each waiting is for; the command buffer each begins with
} put_off;
static put_off later, taken;
int vk_hook_turn;
static uint32_t sub_of[4], sub_from[7] = {0}, sub_nparts, sub_hooked, sub_first;  // the first part is always there

// What is recorded from here on may wait for an image of the window, what is before need not: the GPU goes on with the world
// while the screen still has the image (it stood idle a quarter of the time, so its clock stayed low, 2026-12-26). Right after
// vk_cmd_cut or vk_cmd_again.
void vk_submit_part(void) {
  frame *f = &frames[cur];
  if (!f->recording || f->early || sub_nparts == 6 || !f->nseq) return;
  sub_from[++sub_nparts] = f->nseq - 1;
}

int vk_submit_first(int at) {
  frame *f = &frames[cur];
  int me = (int)f->nseq - 3;
  if (!f->recording || f->early || at < 0 || at > me || sub_nparts > 4) return 0;
  VkCommandBuffer c[2] = {f->seq[me], f->seq[me + 1]};
  memmove(f->seq + at + 2, f->seq + at, (size_t)(me - at) * sizeof *f->seq);
  f->seq[at] = c[0], f->seq[at + 1] = c[1];
  uint32_t k = 1;  // the part that begins after it
  for (uint32_t i = 1; i <= sub_nparts; i++) {
    if (sub_from[i] >= (uint32_t)at) sub_from[i] += 2;
    if (sub_from[i] <= (uint32_t)at + 1) k = i + 1;
  }
  memmove(sub_from + k + 1, sub_from + k, (sub_nparts + 1 - k) * sizeof *sub_from);
  sub_from[k] = (uint32_t)at + 1;
  sub_nparts++;
  for (uint32_t i = 0; i < sub_nwait; i++)
    if (sub_of[i] + 1 >= k) sub_of[i]++;  // the window's images are asked for after the world
  sub_first = k;
  return 1;
}

void (*vk_between_hook)(int turn);
void vk_submit_after_hook(void) {
  uint32_t n = sub_nparts;
  vk_submit_part();
  if (sub_nparts > n) sub_hooked = sub_nparts;
}

pthread_mutex_t vk_queue_m = PTHREAD_MUTEX_INITIALIZER;  // the queue: frames are sent by one thread, shown by another (vk_window.c)

// A frame with a hook goes in three: the world and what the NPU is to see; the game's windows; after the hook the frame between.
// The next frame's world may go before that last one (vk_submit_early): the GPU has work while the NPU has the frame, else both took
// turns and 60 at 4K were 52 (0.531). The last one draws where the next world stands already, so the next frame puts its world back
// first, from its copy: the command buffer its second part begins with, left out when nothing came between.
static VkFence half[2];
// The numbers of the newest frames with a hook whose first part, whose last part is sent; under vk_queue_m. (One flag for all did not
// do: with each frame begun before the one before was ended every second world was not put back, 0.532.)
static uint64_t firsts, lasts;

static int half_sent(const put_off *o, const VkSubmitInfo *si, int early) {
  VkFenceCreateInfo fi = {VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
  VkFence *h = &half[o->turn];
  if (!*h) {
    VkResult made = vkCreateFence(vk.dev, &fi, NULL, h);
    if (made) return vk_set_lost("the fence before the NPU", made), 0;
  }
  pthread_mutex_lock(&vk_queue_m);
  if (early && firsts + 1 != o->nth) return pthread_mutex_unlock(&vk_queue_m), 0;  // the one before is not even begun: in its turn
  int over = lasts < firsts;
  VkResult r = vkQueueSubmit(vk.queue, o->first, si, *h);
  if (!r) firsts = o->nth;
  pthread_mutex_unlock(&vk_queue_m);
  if (r) vk_set_lost("the submit before the NPU", r);
  return r ? 0 : 1 + over;
}

static void submit_go(put_off *o, int early) {
  frame *f = o->f;
  VkSubmitInfo si[7];
  VkSemaphore wait[7][4];
  VkPipelineStageFlags stage[7][4];
  uint32_t n = o->nparts + 1;
  for (uint32_t k = 0; k < n; k++) {
    uint32_t end = k + 1 < n ? o->from[k + 1] : f->nseq, w = 0;
    si[k] = (VkSubmitInfo){VK_STRUCTURE_TYPE_SUBMIT_INFO};
    si[k].commandBufferCount = end - o->from[k];
    si[k].pCommandBuffers = f->seq + o->from[k];
    for (uint32_t i = 0; i < o->nwait; i++)
      if (o->of[i] == k) wait[k][w] = o->wait[i], stage[k][w++] = o->stage[i];
    si[k].waitSemaphoreCount = w;
    si[k].pWaitSemaphores = wait[k];
    si[k].pWaitDstStageMask = stage[k];
  }
  si[n - 1].signalSemaphoreCount = o->nsignal;
  si[n - 1].pSignalSemaphores = o->signal;
  uint32_t first = 0;
  if (o->hooked && o->first && vk_between_hook && !vk_lost) {
    if (!o->sent) o->sent = half_sent(o, si, early);
    if (early || !o->sent) return;
    uint32_t k = o->first;
    if (o->sent == 1) si[k].pCommandBuffers++, si[k].commandBufferCount--;
    pthread_mutex_lock(&vk_queue_m);
    VkResult hr = vkQueueSubmit(vk.queue, o->hooked - k, si + k, VK_NULL_HANDLE);
    pthread_mutex_unlock(&vk_queue_m);
    first = o->hooked;
    if (!hr) hr = vkWaitForFences(vk.dev, 1, &half[o->turn], VK_TRUE, 5000000000ull);
    if (hr) return vk_set_lost("the submit before the NPU", hr);
    vkResetFences(vk.dev, 1, &half[o->turn]);
    vk_between_hook(o->turn);
  }
  if (early) return;
  if (vk_lost) return;  // never submitted: its memory goes with the next wait for it
  pthread_mutex_lock(&vk_queue_m);
  VkResult sr = vkQueueSubmit(vk.queue, n - first, si + first, f->fence);
  if (sr && sr != VK_ERROR_DEVICE_LOST) {  // no memory: once more when the GPU has done all it was given
    fnvk_log("vkQueueSubmit: %s (frame %llu), again", vk_result_name(sr), (unsigned long long)vk_frame_serial);
    vkQueueWaitIdle(vk.queue);
    sr = vkQueueSubmit(vk.queue, n - first, si + first, f->fence);
  }
  if (o->hooked) lasts = o->nth;
  pthread_mutex_unlock(&vk_queue_m);
  vks.submits++;
  if (sr) {
    vk_set_lost("vkQueueSubmit", sr);
    return;  // its fence never signals: not waited for
  }
  f->submitted = 1;
}

// All of the frame is recorded; what its submit takes is put by
static void submit_ready(int all) {
  if (vk_queue_hook) vk_queue_hook(all);  // the last one put off is out
  frame *f = &frames[cur];
  if (vk_end_pass_hook) vk_end_pass_hook();
  vk_cmd();  // an empty frame still gets a submit, so its fence and retirements work the same way
  if (timestamps) {
    vkCmdWriteTimestamp(f->cbs[f->main], VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, timestamps, cur * 2 + 1);
    stamped[cur] = 1;
  }
  for (unsigned i = 0; i < f->used; i++) VKCHECK(vkEndCommandBuffer(f->cbs[i]));
  f->recording = 0;
  later.f = f;
  later.nwait = sub_nwait, later.nsignal = sub_nsignal;
  memcpy(later.wait, sub_wait, sizeof later.wait);
  memcpy(later.signal, sub_signal, sizeof later.signal);
  memcpy(later.stage, sub_stage, sizeof later.stage);
  memcpy(later.of, sub_of, sizeof later.of);
  memcpy(later.from, sub_from, sizeof later.from);
  later.nparts = sub_nparts;
  later.hooked = sub_hooked, later.first = sub_first, later.turn = vk_hook_turn, later.sent = 0;
  static uint64_t nth;
  if (sub_hooked) vk_hook_turn ^= 1, later.nth = ++nth;
  sub_hooked = sub_first = 0;
  sub_nwait = sub_nsignal = sub_nparts = 0;
}

static void submit_current(void) {
  submit_ready(1);
  frame *f = later.f;
  submit_go(&later, 0);
  if (vk_lost && !f->submitted) frame_release(f);
}

void vk_submit_now(void) { submit_go(&later, 0); }
void vk_submit_early(void) { submit_go(&later, 1); }
// Put aside for a third thread: the next frame may be put off meanwhile. One at a time
void vk_submit_take(void) { taken = later; }
void vk_submit_taken(void) { submit_go(&taken, 0); }
VkFence vk_taken_fence(void) { return taken.f && taken.f->submitted ? taken.f->fence : VK_NULL_HANDLE; }
VkFence vk_sent_fence(void) { return later.f && later.f->submitted ? later.f->fence : VK_NULL_HANDLE; }

// As vk_end_frame, but the submit is another thread's (vk_submit_now), which vk_later_hook wakes; vk_queue_hook waits for it
void vk_end_frame_later(void) {
  submit_ready(0);
  vk_later_hook();
  vk_frame_serial++;
  cur = (cur + 1) % FNVK_FRAMES;
  frame_wait(&frames[cur]);
}

void vk_submit_wait(VkSemaphore wait, VkPipelineStageFlags stage) {
  if (sub_nwait == 4) return;
  sub_wait[sub_nwait] = wait;
  sub_of[sub_nwait] = sub_nparts;
  sub_stage[sub_nwait++] = stage;
}

void vk_submit_signal(VkSemaphore signal) {
  if (sub_nsignal < 4) sub_signal[sub_nsignal++] = signal;
}

unsigned vk_frame_slot(void) { return cur; }

int vk_last_done(void) {
  frame *f = &frames[(cur + FNVK_FRAMES - 1) % FNVK_FRAMES];
  return !f->submitted || vkGetFenceStatus(vk.dev, f->fence) == VK_SUCCESS;
}

void vk_end_frame(void) {
  submit_current();
  vk_frame_serial++;
  cur = (cur + 1) % FNVK_FRAMES;
  frame_wait(&frames[cur]);
}

void vk_finish(void) {
  uint64_t t0 = vk_now_ns();
  submit_current();
  vk_frame_serial++;
  release_all = 1;
  for (unsigned i = 0; i < FNVK_FRAMES; i++) frame_wait(&frames[(cur + 1 + i) % FNVK_FRAMES]);
  release_all = 0;
  vks.finishes++;
  vks.finish_ns += vk_now_ns() - t0;
}

uint64_t vk_staged_bytes(void) { return frames[cur].staged; }

VkDescriptorSet vk_alloc_set(VkDescriptorSetLayout dsl) {
  vk_cmd();  // the frame is recording: its pools were reset
  frame *f = &frames[cur];
  for (;;) {
    if (f->curdpool == f->ndpools) {
      VkDescriptorPoolSize sizes[] = {{VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 4096},
                                      {VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 8192},
                                      {VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER, 1024}};
      VkDescriptorPoolCreateInfo pci = {VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, NULL, 0, 2048,
                                        sizeof sizes / sizeof *sizes, sizes};
      VkDescriptorPool pool;
      if (vkCreateDescriptorPool(vk.dev, &pci, NULL, &pool) != VK_SUCCESS) {
        fnvk_log("vkCreateDescriptorPool failed");
        return VK_NULL_HANDLE;
      }
      VkDescriptorPool *grown = realloc(f->dpools, (f->ndpools + 1) * sizeof *f->dpools);
      if (!grown) {
        vkDestroyDescriptorPool(vk.dev, pool, NULL);
        return VK_NULL_HANDLE;
      }
      f->dpools = grown;
      f->dpools[f->ndpools++] = pool;
      FNLOG(FNLOG_VKMEM, "frame slot %u: descriptor pool %u made (2048 sets)", cur, f->ndpools);
    }
    VkDescriptorSetAllocateInfo ai = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, NULL, f->dpools[f->curdpool],
                                      1, &dsl};
    VkDescriptorSet set;
    VkResult r = vkAllocateDescriptorSets(vk.dev, &ai, &set);
    if (r == VK_SUCCESS) {
      vks.descriptor_sets++;
      return set;
    }
    if (r != VK_ERROR_OUT_OF_POOL_MEMORY && r != VK_ERROR_FRAGMENTED_POOL) {
      fnvk_log("vkAllocateDescriptorSets: %s", vk_result_name(r));
      return VK_NULL_HANDLE;
    }
    f->curdpool++;  // full: the next pool
  }
}

void vk_defer(void (*fn)(void *), void *arg) {
  frame *f = &frames[cur];
  if (f->ndefs == f->capdefs) {
    f->capdefs = f->capdefs ? f->capdefs * 2 : 64;
    f->defs = realloc(f->defs, f->capdefs * sizeof *f->defs);
  }
  f->defs[f->ndefs++] = (deferred){fn, arg};
}

// ---------------------------------------------------------------- host-visible slices
// Size classes 256 B .. 256 MB (powers of two). A chunk is one VkBuffer of max(4 MB, class) bytes on
// persistently mapped coherent memory, cut into equal slots with a free list. Chunks with no slot in use go back to
// the driver (vk_trim; a spare kept for small slices): the game's atlases pass through staging slices at load, and a pool
// kept at that peak held 1.2 GB of nothing on the Mali megabase — the game's heap went to swap (12 FPS, 2026-12-12).
#define NCLASS 21
#define CHUNK_MIN (4u << 20)

typedef struct {
  VkBuffer buf;  // VK_NULL_HANDLE: given back (vk_trim)
  VkDeviceMemory mem;
  uint8_t *ptr;
  VkDeviceSize size;
  uint32_t used;  // slots handed out
} chunk;

typedef struct {
  chunk *chunks;
  uint32_t nchunks;
  uint64_t *free;  // (chunk << 32) | slot
  size_t nfree, capfree;
} sclass;

static sclass classes[NCLASS];
static uint32_t host_type = UINT32_MAX;  // of the first chunk: one the driver takes for these buffers
static uint64_t host_bytes;

static VkDeviceSize class_size(uint32_t c) { return (VkDeviceSize)256 << c; }
static uint64_t image_bytes;

void vk_mem_stats(uint64_t *host, uint64_t *host_free, uint64_t *images) {
  uint64_t fr = 0;
  for (uint32_t c = 0; c < NCLASS; c++) fr += (uint64_t)classes[c].nfree * class_size(c);
  *host = host_bytes;
  *host_free = fr;
  *images = image_bytes;
}

static void push_free(sclass *sc, uint64_t v) {
  if (sc->nfree == sc->capfree) {
    sc->capfree = sc->capfree ? sc->capfree * 2 : 256;
    sc->free = realloc(sc->free, sc->capfree * sizeof *sc->free);
  }
  sc->free[sc->nfree++] = v;
}

static int add_chunk(uint32_t c) {
  sclass *sc = &classes[c];
  VkDeviceSize cs = class_size(c), size = cs > CHUNK_MIN ? cs : CHUNK_MIN;
  chunk ch = {0};
  VkBufferCreateInfo bi = {VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
  bi.size = size;
  bi.usage = VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT | VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT | VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT |
             VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_SRC_BIT |
             VK_BUFFER_USAGE_TRANSFER_DST_BIT;
  if (vkCreateBuffer(vk.dev, &bi, NULL, &ch.buf) != VK_SUCCESS) return 0;
  VkMemoryRequirements mr;
  vkGetBufferMemoryRequirements(vk.dev, ch.buf, &mr);
  if (host_type == UINT32_MAX) {
    const VkMemoryPropertyFlags host = VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
    host_type = mem_type(mr.memoryTypeBits, host | VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (host_type == UINT32_MAX) host_type = mem_type(mr.memoryTypeBits, host);
    fnvk_log("host memory type %u (allowed 0x%x)", host_type, mr.memoryTypeBits);
  }
  VkMemoryAllocateInfo ai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, mr.size, host_type};
  if (vkAllocateMemory(vk.dev, &ai, NULL, &ch.mem) != VK_SUCCESS) {
    vkDestroyBuffer(vk.dev, ch.buf, NULL);
    fnvk_log("out of host-visible memory (%llu MB in use)", (unsigned long long)(host_bytes >> 20));
    return 0;
  }
  uint32_t at = 0;  // the place of one given back (vk_trim), else a new one
  while (at < sc->nchunks && sc->chunks[at].buf != VK_NULL_HANDLE) at++;
  if (at == sc->nchunks) {
    chunk *grown = realloc(sc->chunks, (sc->nchunks + 1) * sizeof *sc->chunks);
    if (!grown) {
      vkFreeMemory(vk.dev, ch.mem, NULL);
      vkDestroyBuffer(vk.dev, ch.buf, NULL);
      return 0;
    }
    sc->chunks = grown;
    sc->nchunks++;
  }
  VKCHECK(vkBindBufferMemory(vk.dev, ch.buf, ch.mem, 0));
  VKCHECK(vkMapMemory(vk.dev, ch.mem, 0, VK_WHOLE_SIZE, 0, (void **)&ch.ptr));
  ch.size = size;
  host_bytes += size;
  vks.host_chunks++;
  FNLOG(FNLOG_VKMEM, "host chunk %llu MB for slices of %llu bytes (pool %llu MB)", (unsigned long long)(size >> 20),
        (unsigned long long)cs, (unsigned long long)(host_bytes >> 20));
  sc->chunks[at] = ch;
  uint32_t slots = (uint32_t)(size / cs);
  for (uint32_t s = slots; s-- > 0;) push_free(sc, ((uint64_t)at << 32) | s);
  return 1;
}

vk_slice vk_alloc(VkDeviceSize size) {
  vk_slice s = {0};
  s.cls = 0xffff;
  uint32_t c = 0;
  while (c < NCLASS && class_size(c) < size) c++;
  if (c == NCLASS) {
    fnvk_log("allocation of %llu bytes is too big", (unsigned long long)size);
    return s;
  }
  sclass *sc = &classes[c];
  if (!sc->nfree && !add_chunk(c)) return s;
  uint64_t v = sc->free[--sc->nfree];
  chunk *ch = &sc->chunks[v >> 32];
  ch->used++;
  s.buf = ch->buf;
  s.off = (v & 0xffffffffu) * class_size(c);
  s.size = size;
  s.ptr = ch->ptr + s.off;
  s.cls = c;
  s.chunk = (uint32_t)(v >> 32);
  return s;
}

static void slice_free(vk_slice s) {
  if (s.cls == 0xffff) return;
  classes[s.cls].chunks[s.chunk].used--;
  push_free(&classes[s.cls], ((uint64_t)s.chunk << 32) | (s.off / class_size(s.cls)));
}

/** Chunks with no slot in use back to the driver; one empty one kept in each class of slices under 1 MB (vertices,
 * uniforms: reused at once). The big ones are the atlases' staging at load. */
static void vk_trim(void) {
  static unsigned calls;
  if (FNLOG_ON(FNLOG_VKMEM) && ++calls % 16 == 0)  // the pool by class: chunks, empty ones, free MB
    for (uint32_t c = 0; c < NCLASS; c++) {
      sclass *sc = &classes[c];
      uint32_t live = 0, empty = 0;
      for (uint32_t i = 0; i < sc->nchunks; i++)
        if (sc->chunks[i].buf != VK_NULL_HANDLE) live++, empty += !sc->chunks[i].used;
      if (live)
        fnlog_write(FNLOG_VKMEM, "  slices of %llu bytes: %u chunks (%u empty), %.1f MB free", (unsigned long long)class_size(c),
                    live, empty, sc->nfree * (double)class_size(c) / 1048576.0);
    }
  for (uint32_t c = 0; c < NCLASS; c++) {
    sclass *sc = &classes[c];
    uint32_t spare = UINT32_MAX, dropped = 0;
    for (uint32_t i = 0; i < sc->nchunks; i++) {
      chunk *ch = &sc->chunks[i];
      if (ch->buf == VK_NULL_HANDLE || ch->used) continue;
      if (spare == UINT32_MAX && class_size(c) < (1u << 20)) {  // a spare for the small slices of every frame
        spare = i;
        continue;
      }
      vkDestroyBuffer(vk.dev, ch->buf, NULL);
      vkFreeMemory(vk.dev, ch->mem, NULL);  // unmaps it too
      host_bytes -= ch->size;
      ch->buf = VK_NULL_HANDLE;
      ch->ptr = NULL;
      dropped++;
    }
    if (!dropped) continue;
    size_t k = 0;  // its slots out of the free list
    for (size_t i = 0; i < sc->nfree; i++)
      if (sc->chunks[sc->free[i] >> 32].buf != VK_NULL_HANDLE) sc->free[k++] = sc->free[i];
    sc->nfree = k;
    FNLOG(FNLOG_VKMEM, "%u empty chunks of slices of %llu bytes given back (pool %llu MB)", dropped,
          (unsigned long long)class_size(c), (unsigned long long)(host_bytes >> 20));
  }
}

void vk_retire(vk_slice s) {
  if (s.cls == 0xffff) return;
  frame *f = &frames[cur];
  if (f->nretired == f->capretired) {
    f->capretired = f->capretired ? f->capretired * 2 : 256;
    f->retired = realloc(f->retired, f->capretired * sizeof *f->retired);
  }
  f->retired[f->nretired++] = s;
}

// ---------------------------------------------------------------- init
static int core_init(void);
int vk_core_init(void) {
  if (vk.dev) return 1;
  return core_init();
}

// ---- the Vulkan library: the system's libvulkan, or a custom driver (Turnip, a newer Adreno driver) loaded in its
// place by libadrenotools (third_party/libadrenotools) — the app's choice: FN_VK_DRIVER_DIR (a folder in the app's own
// storage, ending in /), FN_VK_DRIVER_NAME (the driver's .so there), FN_VK_HOOKS (the app's nativeLibraryDir, where
// libadrenotools' hook libraries are). A custom driver that does not load: the system's (logged).
#include <dlfcn.h>
#include "adrenotools/driver.h"
#include "android_linker_ns.h"

const char *vk_driver_in_use = "system";
char vk_fail_reason[200];  // why Vulkan did not start (vk-status.txt for the app)
int vk_custom_failed;      // a custom driver was asked for and did not load: the system's instead

static int loader_init(void) {
  static int done;  // 1 loaded, -1 no Vulkan library
  if (done) return done > 0;
  const char *dir = getenv("FN_VK_DRIVER_DIR"), *name = getenv("FN_VK_DRIVER_NAME"), *hooks = getenv("FN_VK_HOOKS");
  void *lib = NULL;
  if (dir && name && hooks && *dir && *name && *hooks) {
    linkernsbypass_init();  // the linker's internals, only now (third_party: no longer at load)
    lib = adrenotools_open_libvulkan(RTLD_NOW | RTLD_LOCAL, ADRENOTOOLS_DRIVER_CUSTOM, NULL, hooks, dir, name, NULL, NULL);
    fnvk_log("custom Vulkan driver %s%s: %s", dir, name, lib ? "loaded" : "failed, the system's instead");
    if (lib) vk_driver_in_use = name;
    else vk_custom_failed = 1;
  }
  if (!lib) lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
  PFN_vkGetInstanceProcAddr gipa = lib ? (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr") : NULL;
  if (!gipa) {
    snprintf(vk_fail_reason, sizeof vk_fail_reason, "no Vulkan library");
    fnvk_log("no Vulkan library (%s)", dlerror());
    done = -1;
    return 0;
  }
  volkInitializeCustom(gipa);
  done = 1;
  return 1;
}

static int core_init(void) {
  if (!loader_init()) return 0;
  VkApplicationInfo app = {VK_STRUCTURE_TYPE_APPLICATION_INFO, NULL, "FNative", 1, "fnvk", 1, VK_API_VERSION_1_1};
  VkInstanceCreateInfo ici = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
  ici.pApplicationInfo = &app;
  vk_debug_report_instance();
  uint32_t nie = 0;
  vkEnumerateInstanceExtensionProperties(NULL, &nie, NULL);
  VkExtensionProperties *ie = calloc(nie ? nie : 1, sizeof *ie);
  if (ie) vkEnumerateInstanceExtensionProperties(NULL, &nie, ie);
  else nie = 0;
  const char *iext[4], *layers[1];
  uint32_t niext = 0, nlayers = 0;
  if (has_ext(ie, nie, VK_KHR_SURFACE_EXTENSION_NAME) && has_ext(ie, nie, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME)) {
    iext[niext++] = VK_KHR_SURFACE_EXTENSION_NAME;
    iext[niext++] = VK_KHR_ANDROID_SURFACE_EXTENSION_NAME;
    vk.has_surface = 1;
  }
  free(ie);
  int messages = vk_debug_instance_setup(layers, &nlayers, iext, &niext);
  ici.enabledExtensionCount = niext;
  ici.ppEnabledExtensionNames = iext;
  ici.enabledLayerCount = nlayers;
  ici.ppEnabledLayerNames = layers;
  VkResult ir = vkCreateInstance(&ici, NULL, &vk.inst);
  if (ir != VK_SUCCESS && nlayers) {  // the layer did not load: once more without it
    fnvk_log("vkCreateInstance with the validation layer: %s; again without it", vk_result_name(ir));
    ici.enabledLayerCount = 0;
    ir = vkCreateInstance(&ici, NULL, &vk.inst);
  }
  if (ir != VK_SUCCESS) {
    snprintf(vk_fail_reason, sizeof vk_fail_reason, "vkCreateInstance: %s", vk_result_name(ir));
    fnvk_log("vkCreateInstance: %s", vk_result_name(ir));
    return 0;
  }
  volkLoadInstance(vk.inst);  // the instance's functions (surface, physical device…)
  if (messages) vk_debug_messenger(vk.inst);
  uint32_t n = 1;
  VkResult er = vkEnumeratePhysicalDevices(vk.inst, &n, &vk.pd);
  if (er < 0 || !n) {
    snprintf(vk_fail_reason, sizeof vk_fail_reason, "no Vulkan device (%d)", er);
    fnvk_log("no Vulkan device (vkEnumeratePhysicalDevices %d, %u devices)", er, n);
    // proot on the phone: a program under /root sees no device, the same program under /tmp does (2026-11-20)
    vkDestroyInstance(vk.inst, NULL);
    vk.inst = VK_NULL_HANDLE;
    return 0;
  }
  vkGetPhysicalDeviceProperties(vk.pd, &vk.props);
  vkGetPhysicalDeviceMemoryProperties(vk.pd, &vk.mem);
  vk_debug_report_device(vk.inst, vk.pd);
  uint32_t nq = 0;
  vkGetPhysicalDeviceQueueFamilyProperties(vk.pd, &nq, NULL);
  VkQueueFamilyProperties *qf = calloc(nq ? nq : 1, sizeof *qf);
  if (!qf) return 0;
  vkGetPhysicalDeviceQueueFamilyProperties(vk.pd, &nq, qf);
  vk.qfam = UINT32_MAX;
  for (uint32_t i = 0; i < nq; i++)
    if (qf[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) { vk.qfam = i; break; }
  free(qf);
  if (vk.qfam == UINT32_MAX) {
    fnvk_log("no graphics queue");
    return 0;
  }
  uint32_t ne = 0;
  vkEnumerateDeviceExtensionProperties(vk.pd, NULL, &ne, NULL);
  VkExtensionProperties *ext = calloc(ne ? ne : 1, sizeof *ext);
  if (!ext) return 0;
  vkEnumerateDeviceExtensionProperties(vk.pd, NULL, &ne, ext);
  // push descriptors are optional (Mali drivers lack them: lab10, MT6886): sets from per-frame pools instead
  const char *need[] = {VK_KHR_DYNAMIC_RENDERING_EXTENSION_NAME, VK_KHR_DEPTH_STENCIL_RESOLVE_EXTENSION_NAME,
                        VK_KHR_CREATE_RENDERPASS_2_EXTENSION_NAME};
  unsigned nneed = vk_core_native ? 0 : sizeof need / sizeof *need;  // nvk: render passes of Vulkan 1.1
  int missing = 0;
  for (unsigned i = 0; i < nneed; i++)
    if (!has_ext(ext, ne, need[i])) {
      fnvk_log("device lacks %s", need[i]);
      missing++;
    }
  if (missing) {
    free(ext);
    return 0;
  }
  const char *dext[10];
  unsigned ndext = nneed;
  memcpy(dext, need, nneed * sizeof *need);
  int has_push = has_ext(ext, ne, VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME) && !getenv("FNVK_NO_PUSH");
  if (has_push) dext[ndext++] = VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME;  // FNVK_NO_PUSH: test the Mali path
  else fnvk_log("no push descriptors: descriptor sets from per-frame pools");
  if (vk.has_surface && has_ext(ext, ne, VK_KHR_SWAPCHAIN_EXTENSION_NAME)) {
    dext[ndext++] = VK_KHR_SWAPCHAIN_EXTENSION_NAME;
    vk.has_swapchain = 1;
    if (has_ext(ext, ne, VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME)) {
      dext[ndext++] = VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME;
      vk.has_timing = 1;
    }
  }
  static const char *const shared[] = {VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME};
  vk.has_shared = vk_core_native && has_ext(ext, ne, shared[0]) && has_ext(ext, ne, shared[1]);
  if (vk.has_shared) dext[ndext++] = shared[0], dext[ndext++] = shared[1];
  free(ext);
  VkPhysicalDeviceFeatures have;
  vkGetPhysicalDeviceFeatures(vk.pd, &have);
  vk.has_bc = have.textureCompressionBC && !getenv("FNVK_FORCE_ETC2");  // FNVK_FORCE_ETC2: test the Mali path
  if (!vk.has_bc && !have.textureCompressionETC2) {
    fnvk_log("neither BC nor ETC2 textures in Vulkan");
    return 0;
  }
  tex_astc_init();  // FN_ASTC first: with ASTC atlases the game's compressor keeps its pixels, ETC2 inside it stays off
  if (!vk.has_bc && !tex_direct_enable()) fnvk_log("no BC textures in Vulkan: converted to ETC2/EAC");
  VkPhysicalDeviceFeatures feat = {0};
  feat.textureCompressionETC2 = have.textureCompressionETC2;
  feat.textureCompressionBC = have.textureCompressionBC;
  feat.textureCompressionASTC_LDR = have.textureCompressionASTC_LDR;
  vk.has_astc = have.textureCompressionASTC_LDR;
  feat.samplerAnisotropy = have.samplerAnisotropy;
  feat.independentBlend = have.independentBlend;
  VkPhysicalDeviceDynamicRenderingFeaturesKHR dr = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES_KHR};
  dr.dynamicRendering = VK_TRUE;
  float prio = 1;
  VkDeviceQueueCreateInfo qci = {VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, NULL, 0, vk.qfam, 1, &prio};
  VkDeviceCreateInfo dci = {VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, vk_core_native ? NULL : &dr};
  dci.queueCreateInfoCount = 1;
  dci.pQueueCreateInfos = &qci;
  dci.enabledExtensionCount = ndext;
  dci.ppEnabledExtensionNames = dext;
  dci.pEnabledFeatures = &feat;
  VkResult dr_ = vkCreateDevice(vk.pd, &dci, NULL, &vk.dev);
  if (dr_ != VK_SUCCESS) {
    snprintf(vk_fail_reason, sizeof vk_fail_reason, "vkCreateDevice: %s", vk_result_name(dr_));
    fnvk_log("vkCreateDevice: %s", vk_result_name(dr_));
    return 0;
  }
  volkLoadDevice(vk.dev);  // the device's functions straight from the driver
  vkGetDeviceQueue(vk.dev, vk.qfam, 0, &vk.queue);
  vk.push_descriptors =
      has_push ? (PFN_vkCmdPushDescriptorSetKHR)vkGetDeviceProcAddr(vk.dev, "vkCmdPushDescriptorSetKHR") : NULL;
  if (!vk_core_native)
    vk.begin_rendering = (PFN_vkCmdBeginRenderingKHR)vkGetDeviceProcAddr(vk.dev, "vkCmdBeginRenderingKHR");
  if (!vk_core_native)
    vk.end_rendering = (PFN_vkCmdEndRenderingKHR)vkGetDeviceProcAddr(vk.dev, "vkCmdEndRenderingKHR");
  VkFormatProperties fp;
  vkGetPhysicalDeviceFormatProperties(vk.pd, VK_FORMAT_D24_UNORM_S8_UINT, &fp);
  vk.depth_stencil_format = (fp.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT)
                                ? VK_FORMAT_D24_UNORM_S8_UINT
                                : VK_FORMAT_D32_SFLOAT_S8_UINT;
  for (unsigned i = 0; i < FNVK_FRAMES; i++) {
    VkCommandPoolCreateInfo pci = {VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, NULL,
                                   VK_COMMAND_POOL_CREATE_TRANSIENT_BIT, vk.qfam};
    VKCHECK(vkCreateCommandPool(vk.dev, &pci, NULL, &frames[i].pool));
    VkFenceCreateInfo fci = {VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
    VKCHECK(vkCreateFence(vk.dev, &fci, NULL, &frames[i].fence));
  }
  timestamps_init();
  fnvk_log("device: %s, Vulkan %u.%u.%u, driver 0x%x, depth/stencil format %d, push descriptors "
           "%s, BC %s", vk.props.deviceName, VK_VERSION_MAJOR(vk.props.apiVersion), VK_VERSION_MINOR(vk.props.apiVersion),
           VK_VERSION_PATCH(vk.props.apiVersion), vk.props.driverVersion, vk.depth_stencil_format,
           has_push ? "yes" : "no", vk.has_bc ? "yes" : "no (ETC2/EAC)");
  return 1;
}

// ---------------------------------------------------------------- images
static vk_image **dirty;
static size_t ndirty, capdirty;

uint32_t vk_format_block(VkFormat f, uint32_t *bw) {
  *bw = 1;
  switch (f) {
    case VK_FORMAT_R8_UNORM: case VK_FORMAT_R8_UINT: return 1;
    case VK_FORMAT_R8G8_UNORM: case VK_FORMAT_R16_UINT: case VK_FORMAT_R5G6B5_UNORM_PACK16: case VK_FORMAT_D16_UNORM: return 2;
    case VK_FORMAT_R8G8B8A8_UNORM: case VK_FORMAT_B8G8R8A8_UNORM: case VK_FORMAT_R32_UINT: case VK_FORMAT_R32_SFLOAT:
    case VK_FORMAT_R8G8B8A8_UINT: case VK_FORMAT_D24_UNORM_S8_UINT: case VK_FORMAT_R16G16_UINT: return 4;
    case VK_FORMAT_R16G16B16A16_UINT: case VK_FORMAT_R32G32_UINT: case VK_FORMAT_D32_SFLOAT_S8_UINT: return 8;
    case VK_FORMAT_R32G32B32A32_UINT: case VK_FORMAT_R32G32B32A32_SFLOAT: return 16;
    case VK_FORMAT_BC1_RGB_UNORM_BLOCK: case VK_FORMAT_BC1_RGBA_UNORM_BLOCK: case VK_FORMAT_BC4_UNORM_BLOCK: *bw = 4; return 8;
    case VK_FORMAT_BC2_UNORM_BLOCK: case VK_FORMAT_BC3_UNORM_BLOCK: case VK_FORMAT_BC5_UNORM_BLOCK:
    case VK_FORMAT_BC7_UNORM_BLOCK: *bw = 4; return 16;
    case VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK: case VK_FORMAT_EAC_R11_UNORM_BLOCK: *bw = 4; return 8;
    case VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK: case VK_FORMAT_EAC_R11G11_UNORM_BLOCK: *bw = 4; return 16;
    default: return 4;
  }
}

static int is_depth(VkFormat f) {
  return f == VK_FORMAT_D16_UNORM || f == VK_FORMAT_D24_UNORM_S8_UINT || f == VK_FORMAT_D32_SFLOAT_S8_UINT;
}

static void image_known(vk_image *img);
vk_image *vk_image_create(VkFormat fmt, VkImageViewType type, uint32_t w, uint32_t h, uint32_t d, uint32_t layers,
                          uint32_t levels) {
  vk_image *img = calloc(1, sizeof *img);
  img->format = fmt;
  img->w = w;
  img->h = h;
  img->d = d ? d : 1;
  img->layers = layers ? layers : 1;
  img->levels = levels ? levels : 1;
  img->view_type = type;
  img->layout = VK_IMAGE_LAYOUT_UNDEFINED;
  img->aspect = !is_depth(fmt) ? VK_IMAGE_ASPECT_COLOR_BIT
                : fmt == VK_FORMAT_D16_UNORM ? VK_IMAGE_ASPECT_DEPTH_BIT
                                             : VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT;
  VkFormatProperties fp;
  vkGetPhysicalDeviceFormatProperties(vk.pd, fmt, &fp);
  VkImageCreateInfo ci = {VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
  ci.imageType = type == VK_IMAGE_VIEW_TYPE_3D ? VK_IMAGE_TYPE_3D : VK_IMAGE_TYPE_2D;
  ci.format = fmt;
  ci.extent = (VkExtent3D){w, h, img->d};
  ci.mipLevels = img->levels;
  ci.arrayLayers = img->layers;
  ci.samples = VK_SAMPLE_COUNT_1_BIT;
  ci.tiling = VK_IMAGE_TILING_OPTIMAL;
  ci.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
  // (a 3D texture is never drawn into: a 2D view of one needs a flag of its own)
  if (type != VK_IMAGE_VIEW_TYPE_3D && (fp.optimalTilingFeatures & VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT))
    ci.usage |= VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
  if (fp.optimalTilingFeatures & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT)
    ci.usage |= VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
  ci.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
  VkResult cr = vkCreateImage(vk.dev, &ci, NULL, &img->image);
  if (cr != VK_SUCCESS) {
    fnvk_log("vkCreateImage %ux%ux%u fmt %d levels %u layers %u: %s", w, h, img->d, fmt, img->levels, img->layers,
             vk_result_name(cr));
    free(img);
    return NULL;
  }
  VkMemoryRequirements mr;
  vkGetImageMemoryRequirements(vk.dev, img->image, &mr);
  uint32_t mtype = mem_type(mr.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
  if (mtype == UINT32_MAX) mtype = mem_type(mr.memoryTypeBits, 0);
  VkMemoryAllocateInfo ai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, mr.size, mtype};
  if (mtype == UINT32_MAX || vkAllocateMemory(vk.dev, &ai, NULL, &img->memory) != VK_SUCCESS) {
    fnvk_log("out of device memory for a %ux%u image", w, h);
    vkDestroyImage(vk.dev, img->image, NULL);
    free(img);
    return NULL;
  }
  img->bytes = mr.size;
  image_bytes += mr.size;
  vks.images_made++;
  if (mr.size >= (1u << 20))
    FNLOG(FNLOG_VKMEM, "image %ux%ux%u fmt %d, %u levels, %u layers: %.1f MB (images %llu MB)", w, h, img->d, fmt,
          img->levels, img->layers, mr.size / 1048576.0, (unsigned long long)(image_bytes >> 20));
  VKCHECK(vkBindImageMemory(vk.dev, img->image, img->memory, 0));
  VkImageViewCreateInfo vi = {VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
  vi.image = img->image;
  vi.viewType = type;
  vi.format = fmt;
  vi.subresourceRange = (VkImageSubresourceRange){img->aspect & ~VK_IMAGE_ASPECT_STENCIL_BIT, 0, img->levels, 0,
                                                  img->layers};
  VkImageViewUsageCreateInfo usage = {VK_STRUCTURE_TYPE_IMAGE_VIEW_USAGE_CREATE_INFO, NULL, VK_IMAGE_USAGE_SAMPLED_BIT};
  vi.pNext = &usage;
  VKCHECK(vkCreateImageView(vk.dev, &vi, NULL, &img->view));
  if (ci.usage & (VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT)) {
    vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
    vi.subresourceRange = (VkImageSubresourceRange){img->aspect, 0, 1, 0, 1};
    usage.usage = ci.usage & (VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT);
    VKCHECK(vkCreateImageView(vk.dev, &vi, NULL, &img->attach_view));
  }
  image_known(img);
  return img;
}

// All images there are, for vk_images_mark
static vk_image **all_images;
static size_t nall, capall;

static void image_known(vk_image *img) {
  if (nall == capall) {
    size_t cap = capall ? capall * 2 : 256;
    vk_image **a = realloc(all_images, cap * sizeof *a);
    if (!a) return;
    all_images = a;
    capall = cap;
  }
  img->place = nall;
  all_images[nall++] = img;
}

static uint32_t mark[2];
void vk_images_mark(int k) {
  mark[k]++;
  for (size_t i = 0; i < nall; i++) all_images[i]->then[k] = all_images[i]->layout, all_images[i]->marked[k] = mark[k];
}

void vk_images_keep(int k) {
  for (size_t i = 0; i < nall; i++) all_images[i]->after[k] = all_images[i]->layout, all_images[i]->ended[k] = mark[k];
}

// Into the current command buffer: `from`, a copy of `to` made right before vk_images_mark(k), goes into it once more. It will run
// where vk_images_mark was, how `to` was left there does not matter; what is known of the two stays as it is
void vk_image_restore(vk_image *from, vk_image *to, int k) {
  VkImageMemoryBarrier b[2];
  for (int i = 0; i < 2; i++) {
    vk_image *m = i ? to : from;
    b[i] = (VkImageMemoryBarrier){VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, NULL, VK_ACCESS_MEMORY_WRITE_BIT, i ? VK_ACCESS_TRANSFER_WRITE_BIT : VK_ACCESS_TRANSFER_READ_BIT,
        i ? VK_IMAGE_LAYOUT_UNDEFINED : m->layout, i ? VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL : VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
        VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED, m->image, {m->aspect, 0, 1, 0, 1}};
  }
  VkCommandBuffer c = vk_cmd();
  vkCmdPipelineBarrier(c, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, NULL, 0, NULL, 2, b);
  VkImageCopy r = {{from->aspect, 0, 0, 1}, {0, 0, 0}, {to->aspect, 0, 0, 1}, {0, 0, 0}, {to->w, to->h, 1}};
  vkCmdCopyImage(c, from->image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to->image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &r);
  for (int i = 0; i < 2; i++) {
    b[i].srcAccessMask = i ? VK_ACCESS_TRANSFER_WRITE_BIT : 0, b[i].dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
    b[i].oldLayout = b[i].newLayout;
    b[i].newLayout = i ? (to->marked[k] == mark[k] && to->then[k] != VK_IMAGE_LAYOUT_UNDEFINED ? to->then[k] : to->layout) : from->layout;
  }
  vkCmdPipelineBarrier(c, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL, 2, b);
}

void vk_images_back(int k) {
  for (size_t i = 0; i < nall; i++) {
    vk_image *img = all_images[i];
    if (img->marked[k] == mark[k] && img->then[k] != VK_IMAGE_LAYOUT_UNDEFINED && img->then[k] != img->layout) vk_image_layout(img, img->then[k]);
    img->up_level = -1;
  }
}

void vk_images_after(int k) {
  for (size_t i = 0; i < nall; i++)
    if (all_images[i]->ended[k] == mark[k]) all_images[i]->layout = all_images[i]->after[k];
}

static void image_free(void *p) {
  vk_image *img = p;
  if (img->place < nall && all_images[img->place] == img) {
    all_images[img->place] = all_images[--nall];
    all_images[img->place]->place = img->place;
  }
  vkDestroyImageView(vk.dev, img->view, NULL);
  if (img->attach_view) vkDestroyImageView(vk.dev, img->attach_view, NULL);
  vkDestroyImage(vk.dev, img->image, NULL);
  vkFreeMemory(vk.dev, img->memory, NULL);
  image_bytes -= img->bytes;
  vks.images_freed++;
  free(img);
}

void vk_image_destroy(vk_image *img) {
  if (!img) return;
  for (size_t i = 0; i < ndirty; i++)
    if (dirty[i] == img) dirty[i--] = dirty[--ndirty];
  vk_defer(image_free, img);
}

static void layout_masks(VkImageLayout l, int src, VkPipelineStageFlags *stage, VkAccessFlags *access) {
  switch (l) {
    case VK_IMAGE_LAYOUT_UNDEFINED:
      *stage = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
      *access = 0;
      break;
    case VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL:
      *stage = VK_PIPELINE_STAGE_TRANSFER_BIT;
      *access = VK_ACCESS_TRANSFER_WRITE_BIT;
      break;
    case VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL:
      *stage = VK_PIPELINE_STAGE_TRANSFER_BIT;
      *access = src ? 0 : VK_ACCESS_TRANSFER_READ_BIT;
      break;
    case VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL:
      *stage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
      *access = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | (src ? 0 : VK_ACCESS_COLOR_ATTACHMENT_READ_BIT);
      break;
    case VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL:
      *stage = VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT;
      *access = VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT | (src ? 0 : VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT);
      break;
    default:  // SHADER_READ_ONLY_OPTIMAL
      *stage = VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
      *access = src ? 0 : VK_ACCESS_SHADER_READ_BIT;
      break;
  }
}

void vk_image_layout(vk_image *img, VkImageLayout layout) {
  VkImageMemoryBarrier b = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
  VkPipelineStageFlags ss, ds;
  layout_masks(img->layout, 1, &ss, &b.srcAccessMask);
  layout_masks(layout, 0, &ds, &b.dstAccessMask);
  // a swapchain image just acquired: after the submit's wait for it (vk_submit_wait's stages)
  if (img->swapchain && img->layout == VK_IMAGE_LAYOUT_UNDEFINED)
    ss = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT;
  b.oldLayout = img->layout;
  b.newLayout = layout;
  b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
  b.image = img->image;
  b.subresourceRange = (VkImageSubresourceRange){img->aspect, 0, img->levels, 0, img->layers};
  vkCmdPipelineBarrier(vk_cmd(), ss, ds, 0, 0, NULL, 0, NULL, 1, &b);
  img->layout = layout;
  img->up_level = -1;
}

void vk_materialize(vk_image *img) {
  if (!img || !img->pending) return;
  if (vk_end_pass_hook) vk_end_pass_hook();
  vk_image_layout(img, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
  VkImageSubresourceRange r = {img->pending, 0, img->levels, 0, img->layers};
  if (img->pending & VK_IMAGE_ASPECT_COLOR_BIT)
    vkCmdClearColorImage(vk_cmd(), img->image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &img->clear.color, 1, &r);
  else
    vkCmdClearDepthStencilImage(vk_cmd(), img->image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &img->clear.depthStencil,
                                1, &r);
  img->pending = 0;
  vk_mark_dirty(img);
}

void vk_mark_dirty(vk_image *img) {
  if (img->dirty || img->swapchain) return;
  img->dirty = 1;
  if (ndirty == capdirty) {
    capdirty = capdirty ? capdirty * 2 : 64;
    dirty = realloc(dirty, capdirty * sizeof *dirty);
  }
  dirty[ndirty++] = img;
}

void vk_flush_dirty(vk_image *except[], int n) {
  for (size_t i = 0; i < ndirty; i++) {
    vk_image *img = dirty[i];
    int skip = 0;
    for (int k = 0; k < n; k++) skip |= except[k] == img;
    if (skip) continue;
    if (img->layout != VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
      vk_image_layout(img, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    img->dirty = 0;
    dirty[i--] = dirty[--ndirty];
  }
}

// ---------------------------------------------------------------- transfers
static void upload_barrier(vk_image *img, int level, const int32_t a[3], const int32_t b[3]) {
  int over = 1;
  for (int i = 0; i < 3; i++) over &= a[i] < img->up1[i] && img->up0[i] < b[i];
  if (img->layout != VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL || img->up_level != level || over) {
    vk_image_layout(img, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
    img->up_level = level;
    memcpy(img->up0, a, sizeof img->up0);
    memcpy(img->up1, b, sizeof img->up1);
    return;
  }
  for (int i = 0; i < 3; i++) {
    if (a[i] < img->up0[i]) img->up0[i] = a[i];
    if (b[i] > img->up1[i]) img->up1[i] = b[i];
  }
}

void vk_upload(vk_image *img, uint32_t level, int32_t x, int32_t y, int32_t z, uint32_t w, uint32_t h, uint32_t d,
               const void *data, size_t size, uint32_t row_len, uint32_t image_height) {
  if (vk_end_pass_hook) vk_end_pass_hook();
  if (vk_staged_bytes() > (256u << 20)) vk_finish();  // big loads: do not pile up staging memory
  vk_materialize(img);
  vk_slice s = vk_alloc(size);
  if (!s.ptr) return;
  memcpy(s.ptr, data, size);
  frames[cur].staged += size;
  vks.uploads++;
  vks.upload_bytes += size;
  upload_barrier(img, (int)level, (int32_t[3]){x, y, z}, (int32_t[3]){x + (int32_t)w, y + (int32_t)h, z + (int32_t)d});
  VkBufferImageCopy r = {0};
  r.bufferOffset = s.off;
  r.bufferRowLength = row_len;
  r.bufferImageHeight = image_height;
  int array = img->view_type == VK_IMAGE_VIEW_TYPE_2D_ARRAY;
  r.imageSubresource = (VkImageSubresourceLayers){img->aspect & ~VK_IMAGE_ASPECT_STENCIL_BIT, level,
                                                  array ? (uint32_t)z : 0, array ? d : 1};
  r.imageOffset = (VkOffset3D){x, y, array ? 0 : z};
  r.imageExtent = (VkExtent3D){w, h, array ? 1 : d};
  vkCmdCopyBufferToImage(vk_cmd(), s.buf, img->image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &r);
  vk_retire(s);
  vk_mark_dirty(img);
}

void vk_download(vk_image *img, uint32_t level, int32_t x, int32_t y, uint32_t layer, uint32_t w, uint32_t h,
                 void *out, size_t size) {
  if (vk_end_pass_hook) vk_end_pass_hook();
  vk_materialize(img);
  img->keep_depth = 1;  // read back: depth/stencil content matters
  vk_slice s = vk_alloc(size);
  if (!s.ptr) return;
  if (img->layout != VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL) vk_image_layout(img, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
  VkBufferImageCopy r = {0};
  r.bufferOffset = s.off;
  r.imageSubresource = (VkImageSubresourceLayers){img->aspect & ~VK_IMAGE_ASPECT_STENCIL_BIT, level, layer, 1};
  r.imageOffset = (VkOffset3D){x, y, 0};
  r.imageExtent = (VkExtent3D){w, h, 1};
  vkCmdCopyImageToBuffer(vk_cmd(), img->image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, s.buf, 1, &r);
  VkMemoryBarrier mb = {VK_STRUCTURE_TYPE_MEMORY_BARRIER, NULL, VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_HOST_READ_BIT};
  vkCmdPipelineBarrier(vk_cmd(), VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &mb, 0, NULL, 0,
                       NULL);
  vk_mark_dirty(img);
  vk_finish();
  memcpy(out, s.ptr, size);
  slice_free(s);
  vks.downloads++;
  vks.download_bytes += size;
  FNLOG(FNLOG_VKTEX, "readback %ux%u level %u layer %u fmt %d: %zu bytes (a full GPU wait)", w, h, level, layer,
        img->format, size);
}
