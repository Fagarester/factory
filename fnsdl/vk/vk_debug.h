// Vulkan diagnostics (vk_debug.c) and the counters of the per-second reports.
#pragma once
#include "vk_internal.h"

// Counters since the start; the reports (nvk_draw.c, log categories "vkframe", "vkgpu", "vkmem") take differences.
typedef struct {
  uint64_t frames;                        // presented (or ended) frames
  uint64_t submits, finishes;             // queue submits; of them, waits for the whole GPU (readbacks, glFinish)
  uint64_t fence_wait_ns, finish_ns;      // CPU time waiting for frame fences / in vk_finish
  uint64_t gpu_ns, gpu_cmds;              // GPU time of command buffers with timestamps ("vkgpu")
  uint64_t upload_bytes, uploads, downloads, download_bytes;
  uint64_t acquire_ns, present_ns, acquires, presents, suboptimal, out_of_date;
  uint64_t descriptor_writes, descriptor_sets, pipeline_binds;
  uint64_t host_chunks, images_made, images_freed;
  uint64_t val_errors;                    // validation errors ("vkval")
} vk_stats;
extern vk_stats vks;

void vk_debug_report_instance(void);
void vk_debug_report_device(VkInstance inst, VkPhysicalDevice pd);
// "vkval" on: adds the validation layer (when present) and VK_EXT_debug_utils; 1 = make a messenger after
// vkCreateInstance (vk_debug_messenger).
int vk_debug_instance_setup(const char **layers, uint32_t *nlayers, const char **exts, uint32_t *nexts);
void vk_debug_messenger(VkInstance inst);
