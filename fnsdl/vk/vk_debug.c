// Vulkan diagnostics: VkResult names, the device report (log category "vkdev"), the validation layer and the
// driver's debug messages (category "vkval"), and the counters of the per-second reports (vk_stats).
#include "../../common/fncat.h"
#include "vk_debug.h"

#include <stdlib.h>
#include <string.h>

vk_stats vks;

const char *vk_result_name(VkResult r) {
  switch (r) {
#define R(x) \
  case x: return #x;
    R(VK_SUCCESS) R(VK_NOT_READY) R(VK_TIMEOUT) R(VK_EVENT_SET) R(VK_EVENT_RESET) R(VK_INCOMPLETE)
    R(VK_ERROR_OUT_OF_HOST_MEMORY) R(VK_ERROR_OUT_OF_DEVICE_MEMORY) R(VK_ERROR_INITIALIZATION_FAILED)
    R(VK_ERROR_DEVICE_LOST) R(VK_ERROR_MEMORY_MAP_FAILED) R(VK_ERROR_LAYER_NOT_PRESENT)
    R(VK_ERROR_EXTENSION_NOT_PRESENT) R(VK_ERROR_FEATURE_NOT_PRESENT) R(VK_ERROR_INCOMPATIBLE_DRIVER)
    R(VK_ERROR_TOO_MANY_OBJECTS) R(VK_ERROR_FORMAT_NOT_SUPPORTED) R(VK_ERROR_FRAGMENTED_POOL)
    R(VK_ERROR_OUT_OF_POOL_MEMORY) R(VK_ERROR_SURFACE_LOST_KHR) R(VK_ERROR_NATIVE_WINDOW_IN_USE_KHR)
    R(VK_SUBOPTIMAL_KHR) R(VK_ERROR_OUT_OF_DATE_KHR) R(VK_ERROR_VALIDATION_FAILED_EXT)
#undef R
    default: return "VkResult ?";
  }
}

// ---------------------------------------------------------------- the device report ("vkdev")
#define dev(...) FNLOG(FNLOG_VKDEV, __VA_ARGS__)

static const char *device_type(VkPhysicalDeviceType t) {
  switch (t) {
    case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: return "integrated GPU";
    case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: return "discrete GPU";
    case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: return "virtual GPU";
    case VK_PHYSICAL_DEVICE_TYPE_CPU: return "CPU";
    default: return "other";
  }
}

// Driver versions: Qualcomm and ARM pack them as 10.22.12 bits like Vulkan versions; others differ.
static void driver_version(uint32_t vendor, uint32_t v, char *out, size_t n) {
  if (vendor == 0x10de)  // NVIDIA
    snprintf(out, n, "%u.%u.%u.%u", v >> 22, (v >> 14) & 0xff, (v >> 6) & 0xff, v & 0x3f);
  else
    snprintf(out, n, "%u.%u.%u (0x%x)", VK_VERSION_MAJOR(v), VK_VERSION_MINOR(v), VK_VERSION_PATCH(v), v);
}

static void list_extensions(const char *what, const VkExtensionProperties *e, uint32_t n) {
  char line[900];
  int k = snprintf(line, sizeof line, "%s extensions (%u):", what, n);
  for (uint32_t i = 0; i < n; i++) {
    if (k > (int)sizeof line - 80) {
      dev("%s", line);
      k = snprintf(line, sizeof line, "  ");
    }
    k = fn_catf(line, sizeof line, k, " %s(%u)", e[i].extensionName, e[i].specVersion);
  }
  dev("%s", line);
}

static void report_formats(VkPhysicalDevice pd) {
  static const struct {
    VkFormat f;
    const char *name;
  } fm[] = {
      {VK_FORMAT_R8G8B8A8_UNORM, "RGBA8"},       {VK_FORMAT_B8G8R8A8_UNORM, "BGRA8"},
      {VK_FORMAT_R5G6B5_UNORM_PACK16, "RGB565"}, {VK_FORMAT_R8_UNORM, "R8"},
      {VK_FORMAT_R8G8_UNORM, "RG8"},             {VK_FORMAT_R16G16B16A16_UINT, "RGBA16UI"},
      {VK_FORMAT_R32G32B32A32_UINT, "RGBA32UI"}, {VK_FORMAT_R32G32_UINT, "RG32UI"},
      {VK_FORMAT_R16_UINT, "R16UI"},             {VK_FORMAT_D16_UNORM, "D16"},
      {VK_FORMAT_D24_UNORM_S8_UINT, "D24S8"},    {VK_FORMAT_D32_SFLOAT_S8_UINT, "D32S8"},
      {VK_FORMAT_BC1_RGB_UNORM_BLOCK, "BC1"},    {VK_FORMAT_BC3_UNORM_BLOCK, "BC3"},
      {VK_FORMAT_BC4_UNORM_BLOCK, "BC4"},        {VK_FORMAT_BC5_UNORM_BLOCK, "BC5"},
      {VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK, "ETC2 RGB"}, {VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK, "ETC2 RGBA"},
      {VK_FORMAT_EAC_R11_UNORM_BLOCK, "EAC R11"},      {VK_FORMAT_EAC_R11G11_UNORM_BLOCK, "EAC RG11"},
      {VK_FORMAT_ASTC_4x4_UNORM_BLOCK, "ASTC 4x4"},
  };
  dev("formats (optimal tiling: s sampled, l linear filter, c colour attachment, b blend, d depth/stencil, "
      "t transfer; buffer: u uniform texel buffer, v vertex):");
  for (size_t i = 0; i < sizeof fm / sizeof *fm; i++) {
    VkFormatProperties p;
    vkGetPhysicalDeviceFormatProperties(pd, fm[i].f, &p);
    VkFormatFeatureFlags o = p.optimalTilingFeatures, b = p.bufferFeatures;
    dev("  %-10s %s%s%s%s%s%s | %s%s", fm[i].name, o & VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT ? "s" : "-",
        o & VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT ? "l" : "-",
        o & VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT ? "c" : "-", o & VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT ? "b" : "-",
        o & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT ? "d" : "-",
        o & (VK_FORMAT_FEATURE_TRANSFER_SRC_BIT | VK_FORMAT_FEATURE_TRANSFER_DST_BIT) ? "t" : "-",
        b & VK_FORMAT_FEATURE_UNIFORM_TEXEL_BUFFER_BIT ? "u" : "-", b & VK_FORMAT_FEATURE_VERTEX_BUFFER_BIT ? "v" : "-");
  }
}

void vk_debug_report_instance(void) {
  if (!FNLOG_ON(FNLOG_VKDEV)) return;
  uint32_t api = VK_API_VERSION_1_0;
  PFN_vkEnumerateInstanceVersion ev = (PFN_vkEnumerateInstanceVersion)vkGetInstanceProcAddr(NULL, "vkEnumerateInstanceVersion");
  if (ev) ev(&api);
  dev("Vulkan loader: instance version %u.%u.%u", VK_VERSION_MAJOR(api), VK_VERSION_MINOR(api), VK_VERSION_PATCH(api));
  uint32_t n = 0;
  vkEnumerateInstanceLayerProperties(&n, NULL);
  VkLayerProperties *l = calloc(n ? n : 1, sizeof *l);
  if (l && vkEnumerateInstanceLayerProperties(&n, l) >= 0) {
    dev("instance layers: %u", n);
    for (uint32_t i = 0; i < n; i++)
      dev("  %s (spec %u.%u.%u, build %u): %s", l[i].layerName, VK_VERSION_MAJOR(l[i].specVersion),
          VK_VERSION_MINOR(l[i].specVersion), VK_VERSION_PATCH(l[i].specVersion), l[i].implementationVersion,
          l[i].description);
  }
  free(l);
  n = 0;
  vkEnumerateInstanceExtensionProperties(NULL, &n, NULL);
  VkExtensionProperties *e = calloc(n ? n : 1, sizeof *e);
  if (e && vkEnumerateInstanceExtensionProperties(NULL, &n, e) >= 0) list_extensions("instance", e, n);
  free(e);
}

void vk_debug_report_device(VkInstance inst, VkPhysicalDevice pd) {
  if (!FNLOG_ON(FNLOG_VKDEV)) return;
  uint32_t nd = 0;
  vkEnumeratePhysicalDevices(inst, &nd, NULL);
  VkPhysicalDeviceProperties p;
  vkGetPhysicalDeviceProperties(pd, &p);
  char dv[64];
  driver_version(p.vendorID, p.driverVersion, dv, sizeof dv);
  dev("device (1 of %u): %s, %s, vendor 0x%04x device 0x%x, Vulkan %u.%u.%u, driver %s", nd, p.deviceName,
      device_type(p.deviceType), p.vendorID, p.deviceID, VK_VERSION_MAJOR(p.apiVersion), VK_VERSION_MINOR(p.apiVersion),
      VK_VERSION_PATCH(p.apiVersion), dv);
  uint32_t ne = 0;
  vkEnumerateDeviceExtensionProperties(pd, NULL, &ne, NULL);
  VkExtensionProperties *e = calloc(ne ? ne : 1, sizeof *e);
  int has_driver_props = 0;
  if (e && vkEnumerateDeviceExtensionProperties(pd, NULL, &ne, e) >= 0) {
    list_extensions("device", e, ne);
    for (uint32_t i = 0; i < ne; i++) has_driver_props |= !strcmp(e[i].extensionName, "VK_KHR_driver_properties");
  }
  free(e);
  if (has_driver_props && p.apiVersion >= VK_API_VERSION_1_1) {
    VkPhysicalDeviceDriverPropertiesKHR drv = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES_KHR};
    VkPhysicalDeviceProperties2 p2 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &drv};
    vkGetPhysicalDeviceProperties2(pd, &p2);
    dev("driver: %s, %s, conformance %u.%u.%u.%u", drv.driverName, drv.driverInfo, drv.conformanceVersion.major,
        drv.conformanceVersion.minor, drv.conformanceVersion.subminor, drv.conformanceVersion.patch);
  }
  VkPhysicalDeviceFeatures f;
  vkGetPhysicalDeviceFeatures(pd, &f);
  dev("features: BC %u, ETC2 %u, ASTC LDR %u, anisotropy %u, independent blend %u, geometry shader %u, "
      "wide lines %u, depth clamp %u, sampler mirror clamp: core 1.2, shader int64 %u, fill mode non-solid %u",
      f.textureCompressionBC, f.textureCompressionETC2, f.textureCompressionASTC_LDR, f.samplerAnisotropy,
      f.independentBlend, f.geometryShader, f.wideLines, f.depthClamp, f.shaderInt64, f.fillModeNonSolid);
  const VkPhysicalDeviceLimits *L = &p.limits;
  dev("limits: image 2D %u, 3D %u, layers %u, texel buffer %u elements, uniform range %u, storage range %u, "
      "push constants %u, bound sets %u", L->maxImageDimension2D, L->maxImageDimension3D, L->maxImageArrayLayers,
      L->maxTexelBufferElements, L->maxUniformBufferRange, L->maxStorageBufferRange, L->maxPushConstantsSize,
      L->maxBoundDescriptorSets);
  dev("limits: per stage samplers %u, uniform buffers %u, sampled images %u, resources %u; per set samplers %u, "
      "uniform buffers %u, sampled images %u", L->maxPerStageDescriptorSamplers, L->maxPerStageDescriptorUniformBuffers,
      L->maxPerStageDescriptorSampledImages, L->maxPerStageResources, L->maxDescriptorSetSamplers,
      L->maxDescriptorSetUniformBuffers, L->maxDescriptorSetSampledImages);
  dev("limits: vertex attributes %u, bindings %u, stride %u; framebuffer %ux%u, colour attachments %u; anisotropy "
      "%.0f, LOD bias %.1f; alignments: uniform offset %llu, texel offset %llu, copy offset %llu, row pitch %llu, "
      "atom %llu; timestamps: period %.2f ns, on graphics/compute %u", L->maxVertexInputAttributes,
      L->maxVertexInputBindings, L->maxVertexInputBindingStride, L->maxFramebufferWidth, L->maxFramebufferHeight,
      L->maxColorAttachments, L->maxSamplerAnisotropy, L->maxSamplerLodBias,
      (unsigned long long)L->minUniformBufferOffsetAlignment, (unsigned long long)L->minTexelBufferOffsetAlignment,
      (unsigned long long)L->optimalBufferCopyOffsetAlignment, (unsigned long long)L->optimalBufferCopyRowPitchAlignment,
      (unsigned long long)L->nonCoherentAtomSize, L->timestampPeriod, L->timestampComputeAndGraphics);
  VkPhysicalDeviceMemoryProperties m;
  vkGetPhysicalDeviceMemoryProperties(pd, &m);
  for (uint32_t i = 0; i < m.memoryHeapCount; i++)
    dev("memory heap %u: %llu MB%s", i, (unsigned long long)(m.memoryHeaps[i].size >> 20),
        m.memoryHeaps[i].flags & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT ? ", device local" : "");
  for (uint32_t i = 0; i < m.memoryTypeCount; i++) {
    VkMemoryPropertyFlags fl = m.memoryTypes[i].propertyFlags;
    dev("memory type %u (heap %u):%s%s%s%s%s", i, m.memoryTypes[i].heapIndex,
        fl & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT ? " device-local" : "",
        fl & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT ? " host-visible" : "",
        fl & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT ? " coherent" : "",
        fl & VK_MEMORY_PROPERTY_HOST_CACHED_BIT ? " cached" : "",
        fl & VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT ? " lazy" : "");
  }
  uint32_t nq = 0;
  vkGetPhysicalDeviceQueueFamilyProperties(pd, &nq, NULL);
  VkQueueFamilyProperties *q = calloc(nq ? nq : 1, sizeof *q);
  if (q) {
    vkGetPhysicalDeviceQueueFamilyProperties(pd, &nq, q);
    for (uint32_t i = 0; i < nq; i++)
      dev("queue family %u: %u queues,%s%s%s timestamp bits %u", i, q[i].queueCount,
          q[i].queueFlags & VK_QUEUE_GRAPHICS_BIT ? " graphics" : "", q[i].queueFlags & VK_QUEUE_COMPUTE_BIT ? " compute" : "",
          q[i].queueFlags & VK_QUEUE_TRANSFER_BIT ? " transfer" : "", q[i].timestampValidBits);
  }
  free(q);
  report_formats(pd);
}

// ---------------------------------------------------------------- validation layer and driver messages ("vkval")
#define VALIDATION_LAYER "VK_LAYER_KHRONOS_validation"
static VkDebugUtilsMessengerEXT messenger;
static unsigned messages;

static int has_layer(const char *name) {
  uint32_t n = 0;
  vkEnumerateInstanceLayerProperties(&n, NULL);
  VkLayerProperties *l = calloc(n ? n : 1, sizeof *l);
  int found = 0;
  if (l && vkEnumerateInstanceLayerProperties(&n, l) >= 0)
    for (uint32_t i = 0; i < n; i++) found |= !strcmp(l[i].layerName, name);
  free(l);
  return found;
}

static int has_instance_ext(const char *layer, const char *name) {
  uint32_t n = 0;
  if (vkEnumerateInstanceExtensionProperties(layer, &n, NULL) < 0) return 0;
  VkExtensionProperties *e = calloc(n ? n : 1, sizeof *e);
  int found = 0;
  if (e && vkEnumerateInstanceExtensionProperties(layer, &n, e) >= 0)
    for (uint32_t i = 0; i < n; i++) found |= !strcmp(e[i].extensionName, name);
  free(e);
  return found;
}

int vk_debug_instance_setup(const char **layers, uint32_t *nlayers, const char **exts, uint32_t *nexts) {
  if (!FNLOG_ON(FNLOG_VKVAL)) return 0;
  int layer = has_layer(VALIDATION_LAYER);
  if (layer) layers[(*nlayers)++] = VALIDATION_LAYER;
  int utils = has_instance_ext(NULL, VK_EXT_DEBUG_UTILS_EXTENSION_NAME) ||
              (layer && has_instance_ext(VALIDATION_LAYER, VK_EXT_DEBUG_UTILS_EXTENSION_NAME));
  if (utils) exts[(*nexts)++] = VK_EXT_DEBUG_UTILS_EXTENSION_NAME;
  FNLOG(FNLOG_VKVAL, "validation layer %s; %s", layer ? "on (" VALIDATION_LAYER ")" : "not found (it is packed in the APK)",
        utils ? "messages through VK_EXT_debug_utils" : "no VK_EXT_debug_utils: no messages");
  return utils;
}

static VKAPI_ATTR VkBool32 VKAPI_CALL on_message(VkDebugUtilsMessageSeverityFlagBitsEXT sev,
                                                 VkDebugUtilsMessageTypeFlagsEXT type,
                                                 const VkDebugUtilsMessengerCallbackDataEXT *d, void *user) {
  (void)user;
  if (++messages > 20000) return VK_FALSE;  // the layer repeats itself; the log has a size limit too
  const char *s = sev & VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT     ? "ERROR"
                  : sev & VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT ? "warning"
                  : sev & VK_DEBUG_UTILS_MESSAGE_SEVERITY_INFO_BIT_EXT    ? "info"
                                                                          : "verbose";
  const char *t = type & VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT    ? "validation"
                  : type & VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT ? "performance"
                                                                           : "general";
  FNLOG(FNLOG_VKVAL, "%s %s [%s] frame %llu: %s", s, t, d->pMessageIdName ? d->pMessageIdName : "-",
        (unsigned long long)vks.frames, d->pMessage ? d->pMessage : "");
  if (sev & VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT) vks.val_errors++;
  return VK_FALSE;
}

void vk_debug_messenger(VkInstance inst) {
  PFN_vkCreateDebugUtilsMessengerEXT create =
      (PFN_vkCreateDebugUtilsMessengerEXT)vkGetInstanceProcAddr(inst, "vkCreateDebugUtilsMessengerEXT");
  if (!create) return;
  VkDebugUtilsMessengerCreateInfoEXT ci = {VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT};
  ci.messageSeverity = VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT | VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT |
                       VK_DEBUG_UTILS_MESSAGE_SEVERITY_INFO_BIT_EXT;
  ci.messageType = VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT | VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT |
                   VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT;
  ci.pfnUserCallback = on_message;
  VkResult r = create(inst, &ci, NULL, &messenger);
  FNLOG(FNLOG_VKVAL, "debug messenger: %s", vk_result_name(r));
}
