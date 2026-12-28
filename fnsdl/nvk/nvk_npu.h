// Frames between two by a small neural network on the phone's NPU (npu/npu.c), from the two finished pictures of the world alone:
// nothing is asked of the sprites. Of the game only the camera's step is taken. The GPU makes both pictures smaller, each brought
// half way by the camera, and once more as they are on the screen, smaller still: there the player stands, or what they ride. The
// network lays pieces of the one over the other at 245 shifts, finds from how badly each fits what went
// where, says for each point its way, from which picture to take it and what to add; the GPU puts the frame together at full size.
// (The laying was the GPU's at first: three times the work of the whole light kind. The NPU does it in a millisecond.) The frame is sent in two parts, the NPU works between them on the thread that sends it.
// Part of nvk_draw.c, included by nvk_warp.h.
#include "../npu/npu.h"

typedef struct {
  float now[4], last[4];  // as warp_pc
  float size[2], grid[2];  // the frame, the network's picture
  float scale, which;      // points of the frame for one of the network's
  float way[2], num[2];    // scale and zero of the rough ways, of the six numbers a point
  float gain[6], cam[2];   // cam: the camera's half step in points of the network's picture
} npu_pc;

#define NPU_PC                                                                                                              \
  "#version 450\n"                                                                                                          \
  "layout(push_constant) uniform PC { vec4 now, last; vec2 size, grid; float scale, which; vec2 way, num; float gain[6]; float camx, camy; } pc;\n"
#define NPU_FULL                                                                                                            \
  "layout(set=0, binding=0) uniform sampler2D nowTex;\n"                                                                    \
  "layout(set=0, binding=1) uniform sampler2D lastTex;\n"                                                                   \
  "vec3 at(sampler2D s, vec2 p) { return textureLod(s, clamp(p, vec2(0.5), pc.size - 0.5) / pc.size, 0.0).rgb; }\n"         \
  "vec2 nowAt(vec2 x) { return x * pc.now.xy + pc.now.zw; }\n"                                                              \
  "vec2 lastAt(vec2 x) { return x * pc.last.xy + pc.last.zw; }\n"

// Two points at a time: twelve bytes. x between four points when there are two for one: their mean
static const char npu_pics_cs[] =
    NPU_PC NPU_FULL
    "layout(local_size_x=8, local_size_y=8) in;\n"
    "layout(set=0, binding=5, std430) writeonly buffer To { uint v[]; } to;\n"
    "void main() {\n"
    "  uvec2 g = gl_GlobalInvocationID.xy * uvec2(2u, 1u);\n"
    "  if (g.x >= uint(pc.grid.x) || g.y >= uint(pc.grid.y)) return;\n"
    "  vec2 x = (vec2(g) + 0.5) * pc.scale, y = x + vec2(pc.scale, 0.0);\n"
    "  vec3 a = at(nowTex, nowAt(x)), b = at(lastTex, lastAt(x)), c = at(nowTex, nowAt(y)), d = at(lastTex, lastAt(y));\n"
    "  uint i = (g.y * uint(pc.grid.x) + g.x) / 2u * 3u;\n"
    "  to.v[i] = packUnorm4x8(vec4(a, b.r)), to.v[i + 1u] = packUnorm4x8(vec4(b.gb, c.rg)), to.v[i + 2u] = packUnorm4x8(vec4(c.b, d));\n"
    "}\n";
// Both as on the screen, at half the size of the others. Between four points: their mean, or of four such at a large scale
static const char npu_screen_cs[] =
    NPU_PC NPU_FULL
    "layout(local_size_x=8, local_size_y=8) in;\n"
    "layout(set=0, binding=8, std430) writeonly buffer To { uint v[]; } to;\n"
    "vec3 mean(sampler2D s, vec2 x) { float d = pc.scale * 0.5; return (at(s, x + vec2(-d, -d)) + at(s, x + vec2(d, -d)) + at(s, x + vec2(-d, d)) + at(s, x + vec2(d, d))) * 0.25; }\n"
    "void main() {\n"
    "  uvec2 g = gl_GlobalInvocationID.xy * uvec2(2u, 1u), n = uvec2(pc.grid) / 2u;\n"
    "  if (g.x >= n.x || g.y >= n.y) return;\n"
    "  vec2 x = (vec2(g) + 0.5) * pc.scale * 2.0, y = x + vec2(pc.scale * 2.0, 0.0);\n"
    "  vec3 a = mean(nowTex, x), b = mean(lastTex, x), c = mean(nowTex, y), d = mean(lastTex, y);\n"
    "  uint i = (g.y * n.x + g.x) / 2u * 3u;\n"
    "  to.v[i] = packUnorm4x8(vec4(a, b.r)), to.v[i + 1u] = packUnorm4x8(vec4(b.gb, c.rg)), to.v[i + 2u] = packUnorm4x8(vec4(c.b, d));\n"
    "}\n";
// The network's bytes into two pictures, so that the sampler does the rest. which 0: the way in points of the frame, the share of the
// new picture, how much the network is asked for at all; 1: what is added. Where both pictures are the same and it found no way
// either, what stands is taken as it is: its small errors made waves on sand (0.529). Asked here and not for each point of a 4K
// frame, that took a tenth of all the GPU did; and not where something goes: dark armour is the same by chance here and there, the
// spidertron's head got specks (0.530).
static const char npu_unpack_fs[] =
    NPU_PC
    "layout(set=0, binding=5, std430) readonly buffer Pics { uint v[]; } pics;\n"
    "layout(set=0, binding=6, std430) readonly buffer Way { uint v[]; } way;\n"
    "layout(set=0, binding=7, std430) readonly buffer Num { uint v[]; } nums;\n"
    "layout(location=0) out vec4 o;\n"
    "float num(uint i) { return (float((nums.v[i >> 2] >> ((i & 3u) * 8u)) & 255u) - pc.num.y) * pc.num.x; }\n"
    "float part(uint i) { return float((way.v[i >> 2] >> ((i & 3u) * 8u)) & 255u); }\n"
    "vec2 rough(ivec2 c) {\n"
    "  c = clamp(c, ivec2(0), ivec2(pc.grid) / 8 - 1);\n"
    "  uint i = uint(c.y * (int(pc.grid.x) / 8) + c.x) * 3u;\n"
    "  vec3 w = (vec3(part(i), part(i + 1u), part(i + 2u)) - pc.way.y) * pc.way.x;\n"
    "  return w.xy - w.z / 12.0 * vec2(pc.camx, pc.camy);\n"  // the third: how much of it was found on the screen, in twelfths
    "}\n"
    "float apart(ivec2 p) {\n"
    "  p = clamp(p, ivec2(0), ivec2(pc.grid) - 1);\n"
    "  uint i = uint(p.y * int(pc.grid.x) + p.x) * 6u;\n"
    "  uint a = pics.v[i >> 2], b = pics.v[(i >> 2) + 1u];\n"  // six bytes from a whole word or from its middle
    "  vec4 u = unpackUnorm4x8(a), v = unpackUnorm4x8(b);\n"
    "  vec3 n = (i & 2u) == 0u ? u.xyz : vec3(u.zw, v.x), l = (i & 2u) == 0u ? vec3(u.w, v.xy) : v.yzw;\n"
    "  return dot(abs(n - l), vec3(1.0 / 3.0));\n"
    "}\n"
    "void main() {\n"
    "  uvec2 g = uvec2(gl_FragCoord.xy);\n"
    "  uint i = (g.y * uint(pc.grid.x) + g.x) * 6u;\n"
    "  if (pc.which < 0.5) {\n"
    "    vec2 c = gl_FragCoord.xy / 8.0 - 0.5, f = fract(c);\n"
    "    ivec2 p = ivec2(floor(c));\n"
    "    vec2 r = mix(mix(rough(p), rough(p + ivec2(1, 0)), f.x), mix(rough(p + ivec2(0, 1)), rough(p + ivec2(1, 1)), f.x), f.y);\n"
    "    vec2 fine = vec2(num(i) / pc.gain[0], num(i + 1u) / pc.gain[1]) * 8.0;\n"
    "    ivec2 at = ivec2(g);\n"
    "    float q = (apart(at) + apart(at + ivec2(1, 1)) + apart(at + ivec2(1, -1)) + apart(at + ivec2(-1, 1)) + apart(at - ivec2(1, 1))) * 0.2;\n"
    "    q = max(clamp((q - 0.02) / 0.04, 0.0, 1.0), clamp(length(r + fine) - 0.75, 0.0, 1.0));\n"
    // Whom the camera follows stands on the screen: hardly off that it is taken as exactly so, as it is in the new picture. Off by
    // a bit of a point, another each frame, the spidertron's head trembled (0.531)
    "    vec2 v = r + fine, cam = vec2(pc.camx, pc.camy);\n"
    "    float share = 1.0 / (1.0 + exp(-num(i + 2u) / pc.gain[2])), t = smoothstep(0.7, 1.5, length(v + cam));\n"
    "    if (dot(cam, cam) > 1.0) v = mix(-cam, v, t), share = mix(1.0, share, t);\n"
    "    o = vec4(v * pc.scale, share, q);\n"
    "  } else o = vec4(tanh(vec3(num(i + 3u) / pc.gain[3], num(i + 4u) / pc.gain[4], num(i + 5u) / pc.gain[5])) * 0.5 + 0.5, 1.0);\n"
    "}\n";
static const char npu_join_fs[] =
    NPU_PC NPU_FULL
    "layout(set=0, binding=2) uniform sampler2D wayTex;\n"
    "layout(set=0, binding=3) uniform sampler2D addTex;\n"
    "layout(location=0) out vec4 o;\n"
    "void main() {\n"
    "  vec2 x = gl_FragCoord.xy, g = x / pc.scale / pc.grid, n = nowAt(x);\n"
    "  vec4 w = textureLod(wayTex, g, 0.0);\n"
    "  o = vec4(0.0, 0.0, 0.0, 1.0);\n"
    "  if (w.w < 0.999) o.rgb = at(nowTex, n);\n"
    "  if (w.w > 0.001) o.rgb = mix(o.rgb, mix(at(lastTex, lastAt(x) - w.xy), at(nowTex, n + w.xy), w.z) + (textureLod(addTex, g, 0.0).rgb * 255.0 - 128.0) / 510.0, w.w);\n"
    "}\n";

static struct {
  int state;  // 1: made, -1: cannot be
  const npu_net *net;
  VkDescriptorSetLayout dsl;
  VkPipelineLayout layout;
  VkPipeline pics, screen, unpack[2], join;
  VkFormat format;
  VkBuffer mem[2][4];  // twice, vk_hook_turn: the first it takes, the two it gives, the second it takes
  vk_image *way, *add;
  double ms, worst;
  unsigned n;
} npu;

static VkBuffer npu_buffer(AHardwareBuffer *b, VkDeviceSize size) {
  VkAndroidHardwareBufferPropertiesANDROID p = {VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID};
  if (vkGetAndroidHardwareBufferPropertiesANDROID(vk.dev, b, &p) || !p.memoryTypeBits) return VK_NULL_HANDLE;
  VkExternalMemoryBufferCreateInfo ei = {VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO, NULL, VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID};
  VkBufferCreateInfo ci = {VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, &ei, 0, size, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, VK_SHARING_MODE_EXCLUSIVE, 0, NULL};
  VkBuffer r;
  if (vkCreateBuffer(vk.dev, &ci, NULL, &r)) return VK_NULL_HANDLE;
  VkImportAndroidHardwareBufferInfoANDROID ii = {VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID, NULL, b};
  VkMemoryDedicatedAllocateInfo di = {VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO, &ii, VK_NULL_HANDLE, r};
  VkMemoryAllocateInfo ai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, &di, p.allocationSize, (uint32_t)__builtin_ctz(p.memoryTypeBits)};
  VkDeviceMemory m;
  if (vkAllocateMemory(vk.dev, &ai, NULL, &m)) return vkDestroyBuffer(vk.dev, r, NULL), VK_NULL_HANDLE;
  if (vkBindBufferMemory(vk.dev, r, m, 0)) return VK_NULL_HANDLE;
  return r;
}

static VkPipeline npu_draw(const char *fs, VkFormat format) {
  VkPipelineLayout keep = warp.layout;
  warp.layout = npu.layout;
  VkPipeline p = warp_pipeline(warp_vs, fs, format, 0);
  warp.layout = keep;
  return p;
}

static VkPipeline npu_compute(const char *cs) {
  fnvk_spirv sp;
  VkPipeline p = VK_NULL_HANDLE;
  if (!fnvk_compile_compute(cs, &sp)) nvk_log("frame generation: a shader failed: %s", sp.log);
  else {
    VkShaderModule mod;
    VkShaderModuleCreateInfo mi = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, NULL, 0, sp.words[0] * 4, sp.code[0]};
    VKCHECK(vkCreateShaderModule(vk.dev, &mi, NULL, &mod));
    VkComputePipelineCreateInfo ci = {VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};
    ci.stage = (VkPipelineShaderStageCreateInfo){VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_COMPUTE_BIT, mod, "main", NULL};
    ci.layout = npu.layout;
    if (vkCreateComputePipelines(vk.dev, pcache, 1, &ci, NULL, &p)) p = VK_NULL_HANDLE;
    vkDestroyShaderModule(vk.dev, mod, NULL);
  }
  fnvk_free_spirv(&sp);
  return p;
}

// The NPU's turn: the GPU has written the pictures, what reads the answer is not sent yet
static void npu_between(int turn) {
  double ms;
  if (!npu_run(turn, &ms)) return;  // this frame takes the shares of the one before, the next are made without it
  npu.ms += ms;
  if (ms > npu.worst) npu.worst = ms;
  npu.n++;
}

static int npu_made(VkFormat format) {
  if (npu.state < 0 || (npu.state && npu.format == format)) return npu.state > 0;
  if (!npu.layout) {
    npu.state = -1;
    const npu_net *n = npu.net;
    if (!vk.has_shared || !vk.push_descriptors) return fg_note("the NPU: this GPU shares no memory with it"), 0;
    if (n->nin != 2 || n->nout != 2 || n->in[0].c != 6 || n->in[1].c != 6 || n->out[0].c != 3 || n->out[1].c != 6) return fg_note("the NPU: another network"), 0;
    VkDescriptorSetLayoutBinding b[9];
    for (uint32_t i = 0; i < 9; i++)
      b[i] = (VkDescriptorSetLayoutBinding){i, i > 4 ? VK_DESCRIPTOR_TYPE_STORAGE_BUFFER : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_FRAGMENT_BIT | VK_SHADER_STAGE_COMPUTE_BIT, NULL};
    VkDescriptorSetLayoutCreateInfo di = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, NULL, VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR, 9, b};
    VKCHECK(vkCreateDescriptorSetLayout(vk.dev, &di, NULL, &npu.dsl));
    VkPushConstantRange pr = {VK_SHADER_STAGE_FRAGMENT_BIT | VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(npu_pc)};
    VkPipelineLayoutCreateInfo li = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, NULL, 0, 1, &npu.dsl, 1, &pr};
    VKCHECK(vkCreatePipelineLayout(vk.dev, &li, NULL, &npu.layout));
    int ok = 1;
    for (int i = 0; i < 4; i++) {
      const npu_part *p = i == 3 ? &n->in[1] : i ? &n->out[i - 1] : &n->in[0];
      for (int t = 0; t < 2; t++) ok &= !!(npu.mem[t][i] = npu_buffer(p->mem[t], (VkDeviceSize)(p->w * p->h * p->c)));
    }
    uint32_t w = (uint32_t)n->in[0].w, h = (uint32_t)n->in[0].h;
    ok &= !!(npu.way = vk_image_create(VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1));
    ok &= !!(npu.add = vk_image_create(VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1));
    npu.pics = npu_compute(npu_pics_cs), npu.screen = npu_compute(npu_screen_cs);
    npu.unpack[0] = npu_draw(npu_unpack_fs, VK_FORMAT_R16G16B16A16_SFLOAT), npu.unpack[1] = npu_draw(npu_unpack_fs, VK_FORMAT_R8G8B8A8_UNORM);
    if (!ok || !npu.pics || !npu.screen || !npu.unpack[0] || !npu.unpack[1]) return fg_note("the NPU: the GPU's part of it cannot be made"), 0;
    vk_between_hook = npu_between;
  }
  npu.join = npu_draw(npu_join_fs, format);
  npu.format = format;
  npu.state = npu.join ? 1 : -1;
  return npu.state > 0;
}

// What the pipeline reads: pictures from binding 0 on (NULL: none there), the buffers from..to of npu.mem at their bindings 5 ... 8
static void npu_bind(VkCommandBuffer c, VkPipelineBindPoint at, VkPipeline p, const npu_pc *pc, vk_image *const *img, uint32_t n, int from, int to) {
  VkWriteDescriptorSet w[9];
  VkDescriptorBufferInfo bi[4];
  VkDescriptorImageInfo ii[5];
  uint32_t k = 0;
  for (uint32_t i = 0; i < n; i++) {
    if (!img[i]) continue;
    ii[i] = (VkDescriptorImageInfo){warp.linear, img[i]->view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
    w[k++] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, VK_NULL_HANDLE, i, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &ii[i], NULL, NULL};
  }
  for (int i = from; i < to; i++) {
    bi[i] = (VkDescriptorBufferInfo){npu.mem[vk_hook_turn][i], 0, VK_WHOLE_SIZE};
    w[k++] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, VK_NULL_HANDLE, 5 + (uint32_t)i, 0, 1, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, NULL, &bi[i], NULL};
  }
  vkCmdBindPipeline(c, at, p);
  vk.push_descriptors(c, at, npu.layout, 0, k, w);
  vkCmdPushConstants(c, npu.layout, VK_SHADER_STAGE_FRAGMENT_BIT | VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof *pc, pc);
}

static void npu_pass(vk_image *to, VkPipeline p, const npu_pc *pc, vk_image *const *img, uint32_t n, int from, int until) {
  for (uint32_t i = 0; i < n; i++)
    if (img[i]) vk_image_layout(img[i], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
  warp_pass(to, NULL);
  VkCommandBuffer c = vk_cmd();
  npu_bind(c, VK_PIPELINE_BIND_POINT_GRAPHICS, p, pc, img, n, from, until);
  vkCmdDraw(c, 3, 1, 0, 0);
  vkCmdEndRenderPass(c);
}

// Of the frame just made: the camera's half step in points of the frame, the network's picture, points of the frame for one of its.
// 0: this one was not made by it
static uint64_t npu_last;
static float npu_how[5];
static int npu_way(float how[5]) {
  if (npu_last != vk_frame_serial) return 0;
  memcpy(how, npu_how, sizeof npu_how);
  return 1;
}

// The window from the game's two pictures by the ways of the network, at once with the game's windows; when: 0 half way, -1, 1 the
// quarters. to_now, to_last: from a point of that frame. 2: it is so
static int npu_face(vk_image *now, vk_image *last, const float to_now[2], const float to_last[2], int when) {
  fnvk_face f = {{now, last, now, face.whole, npu.way, npu.add, face.where}, {(int)to_now[0], (int)to_now[1], (int)to_last[0], (int)to_last[1]}, {0}, 1};
  memcpy(f.how, npu_how, sizeof npu_how);
  f.how[5] = (float)when * 0.5f;
  vk_submit_part();
  return fnvk_window_face(&f) ? 2 : 0;
}

// The frame between by the network, into `to`. 0: not by it, nothing is drawn
static int npu_frame(vk_image *to, vk_image *now, vk_image *last, const warp_pc *w) {
  npu.net = npu_get();
  if (!npu.net || !npu_made(to->format) || fg.piece0 < 0 || vk_cmd_cut() < 0) return 0;
  const npu_net *n = npu.net;
  float gw = (float)n->in[0].w, gh = (float)n->in[0].h, sx = (float)to->w / gw, sy = (float)to->h / gh;
  npu_pc p = {.size = {(float)to->w, (float)to->h}, .grid = {gw, gh}, .scale = sx > sy ? sx : sy, .way = {n->out[0].scale, (float)n->out[0].zero}, .num = {n->out[1].scale, (float)n->out[1].zero}};
  memcpy(p.now, w->now, sizeof p.now), memcpy(p.last, w->last, sizeof p.last), memcpy(p.gain, n->gain, sizeof p.gain);
  if (p.scale < 1) p.scale = 1;
  p.cam[0] = p.now[2] / p.scale, p.cam[1] = p.now[3] / p.scale;
  fg_all_done(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
  vk_image_layout(now, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL), vk_image_layout(last, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
  VkCommandBuffer c = vk_cmd();
  npu_bind(c, VK_PIPELINE_BIND_POINT_COMPUTE, npu.pics, &p, (vk_image *const[2]){now, last}, 2, 0, 1);
  vkCmdDispatch(c, ((uint32_t)gw / 2 + 7) / 8, ((uint32_t)gh + 7) / 8, 1);
  npu_bind(c, VK_PIPELINE_BIND_POINT_COMPUTE, npu.screen, &p, (vk_image *const[2]){now, last}, 2, 3, 4);
  vkCmdDispatch(c, ((uint32_t)gw / 4 + 7) / 8, ((uint32_t)gh / 2 + 7) / 8, 1);
  VkMemoryBarrier b = {VK_STRUCTURE_TYPE_MEMORY_BARRIER, NULL, VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_HOST_READ_BIT};
  vkCmdPipelineBarrier(c, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &b, 0, NULL, 0, NULL);
  if (vk_cmd_cut() < 0) return 0;
  // The world once more into where it was drawn: the frame between of the frame before may have been drawn there since (vk_core.c)
  if (!face.direct || w->now[0] != 1) vk_image_restore(now, fg_lit(), 0);  // else nothing is drawn there
  if (vk_cmd_cut() < 0) return 0;
  // Before the game's own windows: the GPU draws those while the NPU works. Idle in that time it looked two thirds busy, its clock
  // stayed the lowest and the frames came too late (60 -> 48, 2026-12-27).
  if (!vk_submit_first(fg.piece0)) return 0;
  fg.piece0 += 2, fg.piece1 += 2;
  vk_submit_after_hook();
  npu_pass(npu.way, npu.unpack[0], &p, NULL, 0, 0, 3);
  p.which = 1;
  npu_pass(npu.add, npu.unpack[1], &p, NULL, 0, 1, 3);
  npu_last = vk_frame_serial;
  npu_how[0] = p.now[2], npu_how[1] = p.now[3], npu_how[2] = gw, npu_how[3] = gh, npu_how[4] = p.scale;
  // Straight into the window: at two frames only. With the quarters they are quicker out of this one made whole (8.4 to 11.2 million
  // clocks for one frame between, 25 to 17.5 for three)
  if (face.direct && fg.npu == 1 && w->now[0] == 1 && w->last[0] == 1) return npu_face(now, last, &w->now[2], &w->last[2], 0);
  to->layout = VK_IMAGE_LAYOUT_UNDEFINED;  // the next frame's world may stand there by now
  npu_pass(to, npu.join, &p, (vk_image *const[4]){now, last, npu.way, npu.add}, 4, 0, 0);
  return 1;
}
