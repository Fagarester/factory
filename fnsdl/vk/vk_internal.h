// Shared parts of the Vulkan renderer (FN_RENDERER=vulkan): device and memory (vk_core.c), the GL API the
// game's renderer, replaced by fnsdl/nvk (window: vk_window.c).
//
// Images keep GL's row order (row 0 = GL's bottom row): GL and Vulkan both put framebuffer y = 0 and
// texture t = 0 at the first row in memory, so nothing is flipped except the final present.
#pragma once
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#define VK_USE_PLATFORM_ANDROID_KHR 1
// every Vulkan function through volk's pointers: from the system's libvulkan or a custom driver's (vk_core.c
// loader_init, libadrenotools), never linked
#include "../../third_party/volk/volk.h"

#define FNVK_FRAMES 3  // command buffers in flight

#include "../../common/fnlog.h"
#define fnvk_log(...) FNLOG(FNLOG_VK, __VA_ARGS__)
const char *vk_result_name(VkResult r);
#define VKCHECK(x)                                                                                              \
  do {                                                                                                          \
    VkResult r_ = (x);                                                                                          \
    if (r_ != VK_SUCCESS) fnvk_log("%s failed: %s (%s:%d)", #x, vk_result_name(r_), __FILE__, __LINE__);         \
  } while (0)

typedef struct {
  VkInstance inst;
  VkPhysicalDevice pd;
  VkDevice dev;
  VkQueue queue;
  uint32_t qfam;
  VkPhysicalDeviceProperties props;
  VkPhysicalDeviceMemoryProperties mem;
  PFN_vkCmdPushDescriptorSetKHR push_descriptors;  // NULL: no VK_KHR_push_descriptor (vk_alloc_set)
  PFN_vkCmdBeginRenderingKHR begin_rendering;
  PFN_vkCmdEndRenderingKHR end_rendering;
  VkFormat depth_stencil_format;  // for GL_DEPTH24_STENCIL8
  int has_surface, has_swapchain, has_timing;  // has_timing: VK_GOOGLE_display_timing
  int has_bc;  // BC textures in Vulkan; else BC uploads are converted to ETC2/EAC
  int has_shared;  // memory of an AHardwareBuffer (nvk/nvk_npu.h)
  int has_astc;  // ASTC LDR textures (the sprite atlases as ASTC 8x8 with FN_ASTC, nvk_res.c)
} fnvk_device;
extern fnvk_device vk;

int vk_core_init(void);
uint64_t vk_now_ns(void);  // CLOCK_MONOTONIC
extern int vk_core_native;  // FN_RENDERER=nvk (fnsdl/nvk): Vulkan 1.1 core without dynamic rendering
int nvk_activate(void);     // nvk: checks the game and replaces its renderer; 0 = not usable
void nvk_swap(void);

// ---- host-visible memory slices (vertex/index/uniform/texel buffers, staging). 256-byte aligned.
typedef struct {
  VkBuffer buf;
  VkDeviceSize off, size;
  uint8_t *ptr;
  uint32_t cls, chunk;  // cls 0xffff = empty slice
} vk_slice;
vk_slice vk_alloc(VkDeviceSize size);
void vk_retire(vk_slice s);  // given back when the GPU is done with the current frame
void vk_mem_stats(uint64_t *host, uint64_t *host_free, uint64_t *images);  // bytes: staging/buffer pool, its free part, images

// Callbacks run when the current frame's GPU work has finished (destroying views, images...).
void vk_defer(void (*fn)(void *), void *arg);

// ---- device-local images
typedef struct vk_image {
  VkImage image;
  VkDeviceMemory memory;
  VkDeviceSize bytes;  // of [memory] (vk_mem_stats)
  VkImageView view;        // all levels/layers, sampled
  VkImageView attach_view; // level 0, layer 0 (attachments)
  VkFormat format;
  VkImageAspectFlags aspect;
  uint32_t w, h, d, layers, levels;
  VkImageViewType view_type;
  VkImageLayout layout;
  int dirty;  // last written (attachment or transfer): needs a barrier before sampling
  int swapchain;  // a swapchain image: never sampled, not owned
  // Deferred clear: a GL clear before any draw waits here and becomes the next pass's load op CLEAR; any other
  // use first does it as a transfer clear (vk_materialize).
  VkImageAspectFlags pending;
  VkClearValue clear;
  int keep_depth;  // depth/stencil content was loaded by a pass once: always stored
  // Uploads since the last barrier into TRANSFER_DST: the box around them (one level). One that overlaps it needs a
  // barrier of its own, else the order of the two writes is open.
  int up_level;  // -1: anything may have been written
  int32_t up0[3], up1[3];
  size_t place;               // in the list of all
  VkImageLayout then[2], after[2];  // vk_images_mark, vk_images_back
  uint32_t marked[2], ended[2];
  uint64_t sampled;  // the last pass that sampled it (nvk_draw.c pass numbers)
} vk_image;
vk_image *vk_image_create(VkFormat fmt, VkImageViewType type, uint32_t w, uint32_t h, uint32_t d, uint32_t layers,
                          uint32_t levels);
void vk_image_destroy(vk_image *img);  // deferred to the end of the frame
// Layout change with a full barrier (outside rendering).
void vk_image_layout(vk_image *img, VkImageLayout layout);
void vk_mark_dirty(vk_image *img);
void vk_materialize(vk_image *img);  // does a deferred clear now (outside passes)
void vk_flush_dirty(vk_image *except[], int n);  // all written images -> SHADER_READ_ONLY

// ---- commands
// vk_frame_serial: number of the frame being recorded (grows at every submit). vk_cmd_epoch: grows with every
// new command buffer (bound state must be set again).
extern uint64_t vk_frame_serial, vk_cmd_epoch;
VkCommandBuffer vk_cmd(void);   // current frame's command buffer (recording)
extern void (*vk_cmd_hook)(void);  // while another thread writes into it: vk_cmd() calls this first
// Two new command buffers after the current one, submitted in this order: an early one and the current one from now
// on. vk_cmd_early(1) records into the early one until vk_cmd_early(0): work that must run before what the current
// one holds already (nvk_draw.c: small passes put before the big one they would interrupt). 0: no memory, no split.
int vk_cmd_split(void);
void vk_cmd_early(int on);
// A piece of the frame may be done twice (nvk_fg.h: the scene once more with other vertices): while vk_cmd_twice is set the
// buffers begun may be; vk_cmd_cut goes on in a new one, its place (or -1); vk_cmd_again(from, to) puts those once more at the
// end and goes on after them. The images must be as they were at the first time: vk_images_mark before it, vk_images_keep
// right after it; vk_images_back before the second time, vk_images_after it.
extern int vk_cmd_twice;
int vk_cmd_cut(void);
int vk_cmd_again(int from, int to);
void vk_images_mark(int k);  // k: of which of two pieces
void vk_images_keep(int k);  // how the first left them
void vk_images_back(int k);
void vk_images_after(int k);
void vk_end_frame_later(void);
void vk_submit_now(void);
void vk_submit_take(void);
void vk_submit_taken(void);
VkFence vk_taken_fence(void);
extern void (*vk_queue_hook)(int all);  // before anything is done with the queue or the swapchain; 0: what was put off need only be taken
extern void (*vk_later_hook)(void);
extern void (*vk_fence_hook)(VkFence);  // it has signalled and is used anew: nobody may wait for it any more
extern pthread_mutex_t vk_queue_m;
void vk_submit_part(void);  // the frame from here on is sent as a part of its own, only it waits for the window's images asked for after this
// Of the two command buffers before the current one the first goes to that place of the frame, and all up to it is sent first; the
// second comes right after, it is left out unless the frame before drew in between (vk_image_restore). 0: no room for it
int vk_submit_first(int at);
// The same as vk_submit_part, but this part is sent only when the GPU has done what vk_submit_first sent and vk_between_hook has returned, on the thread that sends
// the frame (nvk/nvk_npu.h: the NPU works between the two). One a frame.
void vk_submit_after_hook(void);
extern void (*vk_between_hook)(int turn);  // turn: 0, 1 by frames, the next one's may be with the GPU already
extern int vk_hook_turn;                    // of the frame being recorded
void vk_submit_early(void);                 // of the frame put off: what vk_submit_first asked for
void vk_image_restore(vk_image *from, vk_image *to, int k);
VkFence vk_sent_fence(void);  // of the frame sent last
int vk_last_done(void);        // the GPU has finished the frame before this one
void vk_end_frame(void);        // submit; waits for the frame FNVK_FRAMES back
// Semaphores for the next submit only (presenting), two of each at most: wait before `stage`, signal when done.
void vk_submit_wait(VkSemaphore wait, VkPipelineStageFlags stage);
void vk_submit_signal(VkSemaphore signal);
unsigned vk_frame_slot(void);   // 0..FNVK_FRAMES-1, the frame being recorded
void vk_finish(void);           // submit and wait for the GPU (readbacks, glFinish)
// The device is lost, or the GPU gave no answer for 30 s: nothing is submitted or presented any more, no wait hangs, the
// game itself goes on. Told to the app once: <FN_PROF_DIR>/vk-lost.txt.
extern int vk_lost;
void vk_set_lost(const char *where, VkResult r);
uint64_t vk_staged_bytes(void); // staging used in this frame
// A descriptor set valid for the frame being recorded (devices without push descriptors).
VkDescriptorSet vk_alloc_set(VkDescriptorSetLayout dsl);

// The renderer ends a pass before any transfer command (nvk registers it).
extern void (*vk_end_pass_hook)(void);
// Before memory that a finished frame gave back is used anew (nvk_fg.h: another thread may still read)
extern void (*vk_release_hook)(int all);

// Buffer -> image upload of one region (rows of row_len texels / block rows for compressed formats).
void vk_upload(vk_image *img, uint32_t level, int32_t x, int32_t y, int32_t z, uint32_t w, uint32_t h, uint32_t d,
               const void *data, size_t size, uint32_t row_len, uint32_t image_height);
// Image -> host copy of one level region; waits for the GPU.
void vk_download(vk_image *img, uint32_t level, int32_t x, int32_t y, uint32_t layer, uint32_t w, uint32_t h,
                 void *out, size_t size);

// Format helpers
uint32_t vk_format_block(VkFormat f, uint32_t *block_w);  // bytes per texel or per 4x4 block

typedef struct {  // a frame between that the window is put together from (vk_window.c, up_face_fs)
  vk_image *img[7];  // the picture after it, before it; the game's world, its finished picture; the network's ways, what it adds; where windows are
  int off[4];        // from a point of this frame to the first two
  float how[6];      // the camera's half step, the network's picture, points for one of its, -0.5, 0, 0.5: when
  int net;           // 1: the first two are the game's own pictures, moved by the network; 2: img[4] tells who stands on the screen
} fnvk_face;
