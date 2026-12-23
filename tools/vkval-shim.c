// Vulkan validation on the proot stand (tools/proot-run.sh with VKVAL=1). Android's loader looks for layers only in
// an app's library folder, so this library stands in for libvulkan.so and puts the Khronos layer between the game and
// the real one: it hands the layer the chain the loader would (vk_layer.h).
#define VK_USE_PLATFORM_ANDROID_KHR
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "vulkan/vulkan.h"
#include "vulkan/vk_layer.h"
#define API __attribute__((visibility("default")))

static PFN_vkGetInstanceProcAddr real_gipa, layer_gipa;
static PFN_vkGetDeviceProcAddr real_gdpa, layer_gdpa;
static VkInstance instance;

static void init(void) {
  if (real_gipa) return;
  void *r = dlopen("/system/lib64/libvulkan.so", RTLD_NOW | RTLD_LOCAL);
  void *l = dlopen(getenv("VKVAL_LAYER"), RTLD_NOW | RTLD_LOCAL);
  if (!r || !l) {
    fprintf(stderr, "vkval-shim: %s\n", dlerror());
    abort();
  }
  real_gipa = (PFN_vkGetInstanceProcAddr)dlsym(r, "vkGetInstanceProcAddr");
  real_gdpa = (PFN_vkGetDeviceProcAddr)dlsym(r, "vkGetDeviceProcAddr");
  layer_gipa = (PFN_vkGetInstanceProcAddr)dlsym(l, "vkGetInstanceProcAddr");
  layer_gdpa = (PFN_vkGetDeviceProcAddr)dlsym(l, "vkGetDeviceProcAddr");
}

static VKAPI_ATTR VkResult VKAPI_CALL create_instance(const VkInstanceCreateInfo *ci, const VkAllocationCallbacks *a,
                                                      VkInstance *out) {
  VkLayerInstanceLink link = {NULL, real_gipa, NULL};
  VkBool32 on = getenv("VKVAL_NOSYNC") == NULL;  // synchronization validation too
  uint32_t many = 2000;  // of one kind (10 by default: known messages would hide new ones)
  VkLayerSettingEXT set[] = {
      {"VK_LAYER_KHRONOS_validation", "validate_sync", VK_LAYER_SETTING_TYPE_BOOL32_EXT, 1, &on},
      {"VK_LAYER_KHRONOS_validation", "duplicate_message_limit", VK_LAYER_SETTING_TYPE_UINT32_EXT, 1, &many}};
  VkLayerSettingsCreateInfoEXT sets = {VK_STRUCTURE_TYPE_LAYER_SETTINGS_CREATE_INFO_EXT, ci->pNext, 2, set};
  VkLayerInstanceCreateInfo li = {VK_STRUCTURE_TYPE_LOADER_INSTANCE_CREATE_INFO, &sets, VK_LAYER_LINK_INFO};
  li.u.pLayerInfo = &link;
  VkInstanceCreateInfo c = *ci;
  c.pNext = &li;
  VkResult r = ((PFN_vkCreateInstance)layer_gipa(NULL, "vkCreateInstance"))(&c, a, out);
  fprintf(stderr, "vkval-shim: vkCreateInstance through the layer: %d\n", r);
  if (r == VK_SUCCESS) instance = *out;
  return r;
}

static VKAPI_ATTR VkResult VKAPI_CALL create_device(VkPhysicalDevice pd, const VkDeviceCreateInfo *ci,
                                                    const VkAllocationCallbacks *a, VkDevice *out) {
  VkLayerDeviceLink link = {NULL, real_gipa, real_gdpa};
  VkLayerDeviceCreateInfo li = {VK_STRUCTURE_TYPE_LOADER_DEVICE_CREATE_INFO, ci->pNext, VK_LAYER_LINK_INFO};
  li.u.pLayerInfo = &link;
  VkDeviceCreateInfo c = *ci;
  c.pNext = &li;
  VkResult r = ((PFN_vkCreateDevice)layer_gipa(instance, "vkCreateDevice"))(pd, &c, a, out);
  fprintf(stderr, "vkval-shim: vkCreateDevice through the layer: %d\n", r);
  return r;
}

API VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetDeviceProcAddr(VkDevice d, const char *n) { return layer_gdpa(d, n); }

API VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance i, const char *n) {
  init();
  if (!strcmp(n, "vkGetInstanceProcAddr")) return (PFN_vkVoidFunction)vkGetInstanceProcAddr;
  if (!strcmp(n, "vkGetDeviceProcAddr")) return (PFN_vkVoidFunction)vkGetDeviceProcAddr;
  if (!strcmp(n, "vkCreateInstance")) return (PFN_vkVoidFunction)create_instance;
  if (!strcmp(n, "vkCreateDevice")) return (PFN_vkVoidFunction)create_device;
  if (!i) return real_gipa(NULL, n);  // what is asked before the instance: from the real loader
  return layer_gipa(i, n);
}
