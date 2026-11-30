// Logging of the loader (libfnative) and libfnsdl: categories switched on at run time.
//
// FN_LOG=<names> (comma separated, "all" for every one) picks the categories; the launcher's test screen sets it
// from its check boxes. A category that is off costs one test of a global bit: the arguments are not evaluated.
// Lines go to stderr (fnative.log in the app), "<seconds since start> [category] text"; the file stops at
// FNLOG_MAX_BYTES so a long trace cannot fill the phone.
#pragma once
#include <stdint.h>

enum {
  FNLOG_CORE,     // loader: loading, hooks, settings
  FNLOG_GAME,     // the game's own stdout/stderr into the log
  FNLOG_SDL,      // window, events, text input, background run
  FNLOG_AUDIO,    // the game's audio devices and gain
  FNLOG_FRAME,    // once a second: frames, frame times, ADPF
  FNLOG_GL,       // OpenGL ES: context, extensions, adapters, errors
  FNLOG_GLDEBUG,  // OpenGL ES driver messages (KHR_debug)
  FNLOG_GLTRACE,  // every intercepted GL call (heavy)
  FNLOG_GLPROF,   // calls and driver time of every GL function, every 300 frames (wraps every GL call)
  FNLOG_TEX,      // texture formats, ETC2, atlas cache
  FNLOG_UPSCALE,  // render scale and upscaling
  FNLOG_VK,       // Vulkan: start, failed VkResults, fallback to OpenGL ES
  FNLOG_VKDEV,    // Vulkan device: properties, extensions, features, limits, memory, formats
  FNLOG_VKVAL,    // validation layer and driver messages (VK_EXT_debug_utils)
  FNLOG_VKSWAP,   // surface, swapchain, every acquire and present
  FNLOG_VKFRAME,  // once a second: passes, draws, descriptors, uploads, waits
  FNLOG_VKGPU,    // GPU time per frame (timestamp queries)
  FNLOG_VKMEM,    // memory: host chunks, images, descriptor pools
  FNLOG_VKPIPE,   // pipelines and shaders: compiles, cache
  FNLOG_VKTEX,    // textures: creation, formats, uploads, readbacks
  FNLOG_VKTRACE,  // every replaced game call in nvk (heavy)
  FNLOG_COUNT
};

#define FNLOG_NAMES                                                                                    \
  "core", "game", "sdl", "audio", "frame", "gl", "gldebug", "gltrace", "glprof", "tex", "upscale", "vk", "vkdev", \
      "vkval", "vkswap", "vkframe", "vkgpu", "vkmem", "vkpipe", "vktex", "vktrace"

#define FNLOG_MAX_BYTES (256ull << 20)

extern uint32_t fnlog_mask;

// Reads FN_LOG; called again it reads it again (the loader sets the environment after it is loaded).
void fnlog_init(void);
void fnlog_write(int cat, const char *fmt, ...) __attribute__((format(printf, 2, 3)));

#define FNLOG_ON(cat) __builtin_expect((fnlog_mask >> (cat)) & 1u, 0)
#define FNLOG(cat, ...)                                  \
  do {                                                   \
    if (FNLOG_ON(cat)) fnlog_write((cat), __VA_ARGS__);  \
  } while (0)
