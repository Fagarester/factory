// The light kinds of frame generation: the frame between is put together from the game's finished pictures of the world (after the
// light pass, before the windows), nothing of the world is drawn again. Part of nvk_draw.c, included by nvk_fg.h.
//
// Kind 1: the world moved back to half way of the camera's step; what moves in it stays as in the game's frame. Kind 2: each sprite
// that goes its own way is drawn, by its own shape, into a small map: "from here it is that far to where it is in the game's
// frame", with its number. Two more maps say whose number is seen where in the game's frame and in the one before: a point is
// taken from the frame that shows this very sprite (or the bare world) there. Nothing is guessed: the camera and the ways are
// known (nvk_pairs.c). What stands and is drawn over a moving one is in the maps too, with no number.
typedef struct {
  float pos[2], way[2], uv[2], order[2];
} warp_vertex;
#define WARP_ATLASES 64
static uint32_t warp_atlas[WARP_ATLASES];  // the textures of this frame's sprites, by the game's thread; a sprite has its place here
static uint32_t warp_natlas;

static uint8_t warp_atlas_of(const nvk_pso *p, const uint32_t *tex) {
  for (int b = 0; b < p->nbind; b++) {
    if (p->slot[b] < 0 || !tex[b] || p->prog->sp.res[p->slot[b]].kind != FNVK_RES_SAMPLER) continue;
    if (p->nattr < 2 || p->attr[1].format != VK_FORMAT_R32G32_SFLOAT) break;
    for (uint32_t i = warp_natlas; i-- > 0;)
      if (warp_atlas[i] == tex[b]) return (uint8_t)i;
    if (warp_natlas == WARP_ATLASES) break;
    warp_atlas[warp_natlas] = tex[b];
    return (uint8_t)warp_natlas++;
  }
  return 255;  // its shape is not known: the whole rectangle
}

typedef struct {
  float now[4], last[4];  // a place in the frame between -> in the game's, in the one before: x * [0,1] + [2,3], in pixels
  float size[2];
  float which, map, off, part;  // off, part: of a sprite's way, for a frame a quarter from one of the two; the mask's channel; 1: there is a map
} warp_pc;

static const char warp_vs[] =
    "#version 450\n"
    "void main() { gl_Position = vec4(float((gl_VertexIndex << 1) & 2) * 2.0 - 1.0, float(gl_VertexIndex & 2) * 2.0 - 1.0, 0.0, 1.0); }\n";
static const char warp_fs[] =
    "#version 450\n"
    "layout(push_constant) uniform PC { vec4 now, last; vec2 size; float which, map, off, part; } pc;\n"
    "layout(set=0, binding=0) uniform sampler2D nowTex;\n"
    "layout(set=0, binding=1) uniform sampler2D lastTex;\n"
    "layout(set=0, binding=2) uniform sampler2D wayTex;\n"  // xy: where the thing seen here is in the game's frame, pixels; z: its number, 0: the world
    "layout(set=0, binding=3) uniform sampler2D onNow;\n"   // the number seen in the game's frame, in the one before
    "layout(set=0, binding=4) uniform sampler2D onLast;\n"
    "layout(location=0) out vec4 o;\n"
    "bool inside(vec2 p) { return all(greaterThanEqual(p, vec2(0.0))) && all(lessThan(p, pc.size)); }\n"
    // nothing that moves is seen there, nor just beside: the maps have half of the lines
    "bool bare(sampler2D on, vec2 p) {\n"
    "  return inside(p) && textureLod(on, (p + vec2(1.0, 1.0)) / pc.size, 0.0).r + textureLod(on, (p + vec2(-1.0, 1.0)) / pc.size, 0.0).r +\n"
    "         textureLod(on, (p + vec2(1.0, -1.0)) / pc.size, 0.0).r + textureLod(on, (p + vec2(-1.0, -1.0)) / pc.size, 0.0).r < 0.5;\n"
    "}\n"
    "void main() {\n"
    "  vec2 x = gl_FragCoord.xy, n = x * pc.now.xy + pc.now.zw, l = x * pc.last.xy + pc.last.zw;\n"
    "  if (pc.map > 0.5) {\n"
    "    vec3 w = textureLod(wayTex, x / pc.size, 0.0).xyz;\n"
    "    if (w.z > 0.5) {\n"
    "      n = x + w.xy, l = x - w.xy;\n"
    "      if (inside(l) && (!inside(n) || (textureLod(onNow, n / pc.size, 0.0).r != w.z && textureLod(onLast, l / pc.size, 0.0).r == w.z))) o = textureLod(lastTex, l / pc.size, 0.0);\n"
    "      else o = textureLod(nowTex, n / pc.size, 0.0);\n"
    "      return;\n"
    "    }\n"
    "    if (bare(onNow, n)) { o = textureLod(nowTex, n / pc.size, 0.0); return; }\n"
    "    if (bare(onLast, l)) { o = textureLod(lastTex, l / pc.size, 0.0); return; }\n"
    // Hidden in both (over a health bar whose thing is followed by the camera): the nearest of the world that is seen, along the step
    "    vec2 d = n - l;\n"
    "    d = dot(d, d) > 4.0 ? d * 0.5 : vec2(0.0, 4.0);\n"
    "    for (int k = 1; k < 5; k++) {\n"
    "      vec2 e = d * float(k);\n"
    "      if (bare(onNow, n + e)) { o = textureLod(nowTex, (n + e) / pc.size, 0.0); return; }\n"
    "      if (bare(onNow, n - e)) { o = textureLod(nowTex, (n - e) / pc.size, 0.0); return; }\n"
    "    }\n"
    "  }\n"
    "  o = inside(n) || !inside(l) ? textureLod(nowTex, n / pc.size, 0.0) : textureLod(lastTex, l / pc.size, 0.0);\n"
    "}\n";
// A sprite's four corners half way and how far each is from its place in the game's frame. which 0: half way, 1, 2: where it is in
// the game's frame, in the one before
static const char way_vs[] =
    "#version 450\n"
    "layout(push_constant) uniform PC { vec4 now, last; vec2 size; float which, map, off, part; } pc;\n"
    "layout(location=0) in vec2 pos;\n"
    "layout(location=1) in vec2 way;\n"
    "layout(location=2) in vec2 uv;\n"
    "layout(location=3) in vec2 order;\n"  // its place among all drawn, 0 ... 1; its number
    "layout(location=0) out vec4 v;\n"
    "layout(location=1) out vec2 at;\n"
    "void main() {\n"
    "  vec2 w = way * pc.part, m = pos + way * pc.off, p = pc.which < 0.5 ? m : pc.which < 1.5 ? m + w : m - w;\n"
    "  v = pc.which < 0.5 ? vec4(w, order.y, 0.0) : vec4(order.y, 0.0, 0.0, 0.0);\n"
    "  at = uv;\n"
    "  gl_Position = vec4(p / pc.size * 2.0 - 1.0, order.x, 1.0);\n"
    "}\n";
static const char way_fs[] =
    "#version 450\n"
    "layout(set=0, binding=0) uniform sampler2D atlas;\n"
    "layout(location=0) in vec4 v;\n"
    "layout(location=1) in vec2 at;\n"
    "layout(location=0) out vec4 o;\n"
    "void main() { if (at.x >= 0.0 && texture(atlas, at).a < 0.4) discard; o = v; }\n";

static struct {
  int state;  // 1: made, -1: cannot be
  VkDescriptorSetLayout dsl;
  VkPipelineLayout layout;
  VkPipeline warp, way, mask;
  VkSampler linear, nearest, trilinear;
  VkFormat format;  // of the picture drawn into
  vk_image *ways, *on_now, *on_last, *depth;
} warp;
#define WARP_PART 2  // the map has a half of the picture's lines

static VkPipeline warp_pipeline(const char *vs, const char *fs, VkFormat format, int quads) {
  fnvk_spirv sp;
  if (!fnvk_compile_raw(vs, fs, &sp)) {
    nvk_log("frame generation: a shader failed: %s", sp.log);
    fnvk_free_spirv(&sp);
    return VK_NULL_HANDLE;
  }
  VkShaderModule mod[2];
  for (int i = 0; i < 2; i++) {
    VkShaderModuleCreateInfo mi = {VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, NULL, 0, sp.words[i] * 4, sp.code[i]};
    VKCHECK(vkCreateShaderModule(vk.dev, &mi, NULL, &mod[i]));
  }
  fnvk_free_spirv(&sp);
  VkPipelineShaderStageCreateInfo st[2] = {
      {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_VERTEX_BIT, mod[0], "main", NULL},
      {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, NULL, 0, VK_SHADER_STAGE_FRAGMENT_BIT, mod[1], "main", NULL}};
  VkVertexInputBindingDescription vb = {0, sizeof(warp_vertex), VK_VERTEX_INPUT_RATE_VERTEX};
  VkVertexInputAttributeDescription va[4] = {{0, 0, VK_FORMAT_R32G32_SFLOAT, 0}, {1, 0, VK_FORMAT_R32G32_SFLOAT, 8}, {2, 0, VK_FORMAT_R32G32_SFLOAT, 16}, {3, 0, VK_FORMAT_R32G32_SFLOAT, 24}};
  VkPipelineVertexInputStateCreateInfo vi = {VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
  if (quads) vi.vertexBindingDescriptionCount = 1, vi.pVertexBindingDescriptions = &vb, vi.vertexAttributeDescriptionCount = 4, vi.pVertexAttributeDescriptions = va;
  VkPipelineInputAssemblyStateCreateInfo ia = {VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO, NULL, 0, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST, VK_FALSE};
  VkPipelineViewportStateCreateInfo vp = {VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, NULL, 0, 1, NULL, 1, NULL};
  VkPipelineRasterizationStateCreateInfo rs = {VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
  rs.lineWidth = 1.0f;
  VkPipelineMultisampleStateCreateInfo ms = {VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
  ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
  VkPipelineColorBlendAttachmentState cba = {0};
  cba.colorWriteMask = 0xf;
  VkPipelineDepthStencilStateCreateInfo ds = {VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO};
  ds.depthTestEnable = ds.depthWriteEnable = VK_TRUE;
  ds.depthCompareOp = VK_COMPARE_OP_GREATER_OR_EQUAL;  // the one drawn later is above
  VkPipelineColorBlendStateCreateInfo cb = {VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
  cb.attachmentCount = 1;
  cb.pAttachments = &cba;
  VkDynamicState dyn[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
  VkPipelineDynamicStateCreateInfo dy = {VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO, NULL, 0, 2, dyn};
  VkGraphicsPipelineCreateInfo ci = {VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
  ci.stageCount = 2;
  ci.pStages = st;
  ci.pVertexInputState = &vi;
  ci.pInputAssemblyState = &ia;
  ci.pViewportState = &vp;
  ci.pRasterizationState = &rs;
  ci.pMultisampleState = &ms;
  ci.pColorBlendState = &cb;
  if (quads) ci.pDepthStencilState = &ds;
  ci.pDynamicState = &dy;
  ci.layout = warp.layout;
  ci.renderPass = compat_pass(format, 0, 1, quads ? VK_FORMAT_D16_UNORM : 0);
  VkPipeline p = VK_NULL_HANDLE;
  if (vkCreateGraphicsPipelines(vk.dev, pcache, 1, &ci, NULL, &p)) p = VK_NULL_HANDLE;
  for (int i = 0; i < 2; i++) vkDestroyShaderModule(vk.dev, mod[i], NULL);
  return p;
}

static int warp_made(VkFormat format) {
  if (warp.state && warp.format == format) return warp.state > 0;
  if (!warp.layout) {
    VkDescriptorSetLayoutBinding b[6];
    for (uint32_t i = 0; i < 6; i++) b[i] = (VkDescriptorSetLayoutBinding){i, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_FRAGMENT_BIT, NULL};
    VkDescriptorSetLayoutCreateInfo di = {VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, NULL, vk.push_descriptors ? VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR : 0, 6, b};
    VKCHECK(vkCreateDescriptorSetLayout(vk.dev, &di, NULL, &warp.dsl));
    VkPushConstantRange pr = {VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(warp_pc)};
    VkPipelineLayoutCreateInfo li = {VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, NULL, 0, 1, &warp.dsl, 1, &pr};
    VKCHECK(vkCreatePipelineLayout(vk.dev, &li, NULL, &warp.layout));
    VkSamplerCreateInfo si = {VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    si.addressModeU = si.addressModeV = si.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    VKCHECK(vkCreateSampler(vk.dev, &si, NULL, &warp.nearest));
    si.magFilter = si.minFilter = VK_FILTER_LINEAR;
    VKCHECK(vkCreateSampler(vk.dev, &si, NULL, &warp.linear));
    si.maxLod = 1000;
    VKCHECK(vkCreateSampler(vk.dev, &si, NULL, &warp.trilinear));
    warp.way = warp_pipeline(way_vs, way_fs, VK_FORMAT_R16G16B16A16_SFLOAT, 1);
    warp.mask = warp_pipeline(way_vs, way_fs, VK_FORMAT_R16_SFLOAT, 1);
  }
  warp.warp = warp_pipeline(warp_vs, warp_fs, format, 0);  // the format changes with the game's settings only, the old one stays
  warp.format = format;
  warp.state = warp.warp && warp.way && warp.mask ? 1 : -1;
  return warp.state > 0;
}

static void warp_pass(vk_image *to, vk_image *depth) {  // with a depth: both cleared
  vk_image_layout(to, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
  rp_key k;
  memset(&k, 0, sizeof k);
  k.color[0] = to->format;
  k.ncolor = 1;
  k.load[0] = depth ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_DONT_CARE;
  if (depth) vk_image_layout(depth, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL), k.depth = depth->format, k.load[2] = VK_ATTACHMENT_LOAD_OP_CLEAR;
  VkImageView views[2] = {to->attach_view, depth ? depth->attach_view : VK_NULL_HANDLE};
  VkClearValue clear[2] = {0};
  VkRenderPassBeginInfo bi = {VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
  bi.renderPass = render_pass(&k);
  bi.framebuffer = framebuffer(bi.renderPass, views, depth ? 2 : 1, to->w, to->h, 0);
  bi.renderArea.extent = (VkExtent2D){to->w, to->h};
  bi.clearValueCount = depth ? 2 : 1;
  bi.pClearValues = clear;
  vk_mark_dirty(to);
  to->pending = 0;
  VkCommandBuffer c = vk_cmd();
  vkCmdBeginRenderPass(c, &bi, VK_SUBPASS_CONTENTS_INLINE);
  VkViewport v = {0, 0, (float)to->w, (float)to->h, 0, 1};
  VkRect2D sr = {{0, 0}, {to->w, to->h}};
  vkCmdSetViewport(c, 0, 1, &v);
  vkCmdSetScissor(c, 0, 1, &sr);
}

static void warp_bind(VkCommandBuffer c, const VkDescriptorImageInfo *ii, uint32_t n) {
  VkWriteDescriptorSet w[6];
  VkDescriptorSet set = vk.push_descriptors ? VK_NULL_HANDLE : vk_alloc_set(warp.dsl);
  for (uint32_t i = 0; i < n; i++) w[i] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, NULL, set, i, 0, 1, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, &ii[i], NULL, NULL};
  if (vk.push_descriptors) vk.push_descriptors(c, VK_PIPELINE_BIND_POINT_GRAPHICS, warp.layout, 0, n, w);
  else vkUpdateDescriptorSets(vk.dev, n, w, 0, NULL), vkCmdBindDescriptorSets(c, VK_PIPELINE_BIND_POINT_GRAPHICS, warp.layout, 0, 1, &set, 0, NULL);
}

// What the reader writes for one frame: a draw for each atlas and one for what has none, then the corners, four a sprite
#define WARP_HEAD ((WARP_ATLASES + 1) * sizeof(VkDrawIndexedIndirectCommand))
#define WARP_ROOM(sprites) (WARP_HEAD + (size_t)(sprites) * 4 * sizeof(warp_vertex))

static int warp_maps(uint32_t w, uint32_t h) {
  w = (w + WARP_PART - 1) / WARP_PART, h = (h + WARP_PART - 1) / WARP_PART;
  if (warp.ways && warp.ways->w == w && warp.ways->h == h) return 1;
  if (warp.ways) vk_image_destroy(warp.ways), vk_image_destroy(warp.on_now), vk_image_destroy(warp.on_last), vk_image_destroy(warp.depth);
  warp.ways = vk_image_create(VK_FORMAT_R16G16B16A16_SFLOAT, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1);
  warp.on_now = vk_image_create(VK_FORMAT_R16_SFLOAT, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1);
  warp.on_last = vk_image_create(VK_FORMAT_R16_SFLOAT, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1);
  warp.depth = vk_image_create(VK_FORMAT_D16_UNORM, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1);
  if (warp.ways && warp.on_now && warp.on_last && warp.depth) return 1;
  warp.state = -1;
  return 0;
}

// The windows of the game (menu, map, inventory, bars) are drawn once a frame of its own. The frames between take them from its
// finished picture: what is not there as the world has it is a window, it is shown as it is; the rest is the world of the frame
// between. Drawn anew for each picture they were half of all the GPU did in a menu at 4K (0.534).
// Only darker, all colours alike and evenly (the main menu's edges): the world of the frame between, as dark.
static const char face_fs[] =
    "#version 450\n"
    "layout(push_constant) uniform PC { ivec2 off, size, other; vec2 cam, grid; float scale, part; } pc;\n"
    "layout(set=0, binding=4) uniform sampler2D ways;\n"    // of the network, by its picture (nvk_npu.h)
    "layout(set=0, binding=0) uniform sampler2D first;\n"  // the world of the frame between, or a picture it is moved out of,
    "layout(set=0, binding=3) uniform sampler2D second;\n"  // and where that has nothing this one (moved by other)
    "layout(set=0, binding=1) uniform sampler2D was;\n"    // of the game's own frame
    "layout(set=0, binding=2) uniform sampler2D whole;\n"  // that with its windows
    "layout(set=0, binding=5) uniform sampler2D where;\n"
    "layout(location=0) out vec4 o;\n"
    "bool inside(ivec2 p) { return all(greaterThanEqual(p, ivec2(0))) && all(lessThan(p, pc.size)); }\n"
    "vec2 wayAt(vec2 m) { highp vec4 w = textureLod(ways, m / pc.scale / pc.grid, 0.0); return w.w < 0.5 ? vec2(0.0) : w.xy; }\n"
    // How far what is seen here is on in the picture after this frame. m: this point in the frame half way; pc.part 0.5: that is the
    // one after, -0.5: the one before. bare: it has just gone from here, the other picture shows what stands behind
    "vec2 goes(vec2 m, out bool bare) {\n"
    "  bare = false;\n"
    "  if (pc.part == 0.0) return vec2(0.0);\n"
    "  vec2 s = -pc.cam;\n"  // first of all whom the camera follows
    "  if (dot(s, s) > 1.0 && distance(wayAt(m + s * pc.part), s) < 1.0) return s * 0.5;\n"
    "  vec2 a = wayAt(m), b = wayAt(m + a * pc.part);\n"
    "  if (dot(b, b) > 0.25) return b * 0.5;\n"
    "  bare = dot(a, a) > 0.25;\n"
    "  return vec2(0.0);\n"
    "}\n"
    "vec3 world(ivec2 p) {\n"
    "  ivec2 a = p + pc.off, b = p + pc.other;\n"
    "  if (pc.part > 1.0) {\n"  // ways: who stands on the screen (face_stay_fs)
    "    vec2 size = vec2(pc.size);\n"
    "    if (textureLod(ways, (vec2(p) + 0.5) / size, 0.0).r > 0.5) return texelFetch(first, p, 0).rgb;\n"
    "    if (inside(a) && inside(b) && textureLod(ways, (vec2(a) + 0.5) / size, 0.0).r > 0.5 && textureLod(ways, (vec2(b) + 0.5) / size, 0.0).r <= 0.5)\n"
    "      return texelFetch(second, b, 0).rgb;\n"
    "    return inside(a) || !inside(b) ? texelFetch(first, clamp(a, ivec2(0), pc.size - 1), 0).rgb : texelFetch(second, b, 0).rgb;\n"
    "  }\n"
    "  bool bare;\n"
    "  vec2 g = goes(vec2(pc.part > 0.0 ? a : b) + 0.5, bare);\n"
    "  if (bare && pc.part > 0.0 && inside(b)) return texelFetch(second, b, 0).rgb;\n"
    "  a += ivec2(round(g));\n"
    "  return inside(a) || !inside(b) ? texelFetch(first, clamp(a, ivec2(0), pc.size - 1), 0).rgb : texelFetch(second, b, 0).rgb;\n"
    "}\n"
    "void main() {\n"
    "  ivec2 p = ivec2(gl_FragCoord.xy), most = textureSize(was, 0) - 1;\n"
    "  if (texelFetch(where, p >> 3, 0).r == 0.0) { o = vec4(world(p), 1.0); return; }\n"
    "  vec3 w = texelFetch(was, p, 0).rgb, f = texelFetch(whole, p, 0).rgb, d = abs(f - w);\n"
    "  o = vec4(f, 1.0);\n"
    "  if (max(d.r, max(d.g, d.b)) < 0.003) { o.rgb = world(p); return; }\n"
    "  const ivec2 by[4] = ivec2[4](ivec2(2, 1), ivec2(-1, 2), ivec2(-2, -1), ivec2(1, -2));\n"
    "  vec3 a[4], b[4];\n"
    "  float x = dot(f, vec3(1.0)), y = dot(w, vec3(1.0));\n"
    "  if (x >= y) return;\n"
    "  for (int i = 0; i < 4; i++) {\n"
    "    ivec2 q = clamp(p + by[i], ivec2(0), most);\n"
    "    a[i] = texelFetch(whole, q, 0).rgb, b[i] = texelFetch(was, q, 0).rgb, x += dot(a[i], vec3(1.0)), y += dot(b[i], vec3(1.0));\n"
    "  }\n"
    "  float k = x / y, off = 0.0;\n"
    "  d = abs(f - w * k), off = max(d.r, max(d.g, d.b));\n"
    "  for (int i = 0; i < 4; i++) d = abs(a[i] - b[i] * k), off = max(off, max(d.r, max(d.g, d.b)));\n"
    "  if (off < 0.014) o.rgb = world(p) * k;\n"
    "}\n";
// Once for each of the game's frames: does a square of 8x8 points hold anything but the bare world? The frames between need not look
// for windows elsewhere, that was the half of what they read
static const char face_where_fs[] =
    "#version 450\n"
    "layout(set=0, binding=1) uniform sampler2D was;\n"
    "layout(set=0, binding=2) uniform sampler2D whole;\n"
    "layout(location=0) out vec4 o;\n"
    "void main() {\n"
    "  vec2 size = vec2(textureSize(was, 0)), p = floor(gl_FragCoord.xy) * 8.0;\n"
    "  float d = 0.0;\n"
    "  for (int y = -1; y < 5; y++)\n"  // a point more on each side: the screen's points are means
    "    for (int x = -1; x < 5; x++) {\n"
    "      vec2 q = (p + vec2(x, y) * 2.0 + 1.0) / size;\n"  // between four points
    "      vec3 e = abs(textureLod(whole, q, 0.0).rgb - textureLod(was, q, 0.0).rgb);\n"
    "      d = max(d, max(e.r, max(e.g, e.b)));\n"
    "    }\n"
    "  o = vec4(d > 0.0008 ? 1.0 : 0.0);\n"
    "}\n";
// The light kind moves all with the land. Whom the camera follows does not move with it: that stands on the screen, the spidertron's
// head jumped to and fro. Without a network it is told from the two pictures: the same at the same place of the screen, and not the
// same at the same place of the land
static const char face_stay_fs[] =
    "#version 450\n"
    "layout(push_constant) uniform PC { ivec2 off, size, other; vec2 cam, grid; float scale, part; } pc;\n"
    "layout(set=0, binding=0) uniform sampler2D now;\n"
    "layout(set=0, binding=1) uniform sampler2D last;\n"
    "layout(location=0) out vec4 o;\n"
    "layout(set=0, binding=2) uniform sampler2D before;\n"  // the answer of the frame before: who stood there stands there still, most often
    "float apart(vec2 a, vec2 b) { vec3 d = abs(textureLod(now, a / vec2(pc.size), 0.0).rgb - textureLod(last, b / vec2(pc.size), 0.0).rgb); return max(d.r, max(d.g, d.b)); }\n"
    "void main() {\n"
    "  vec2 p = floor(gl_FragCoord.xy) * pc.scale + pc.scale * 0.5, size = vec2(pc.size);\n"
    "  const vec2 at[5] = vec2[5](vec2(0.0), vec2(1.0, 0.5), vec2(-0.5, 1.0), vec2(-1.0, -0.5), vec2(0.5, -1.0));\n"
    "  const vec2 sway[5] = vec2[5](vec2(0.0), vec2(0.0, 1.5), vec2(0.0, -1.5), vec2(1.5, 0.0), vec2(-1.5, 0.0));\n"  // it bobs a little as it runs
    "  float land = 0.0, stood = 0.0, screen = 9.0;\n"
    "  for (int i = 0; i < 5; i++) {\n"
    "    land += apart(p + at[i] * pc.scale + vec2(pc.off), p + at[i] * pc.scale + vec2(pc.other));\n"
    "    stood += textureLod(before, (p + at[i] * pc.scale * 3.0) / size, 0.0).r * 0.2;\n"
    "  }\n"
    "  for (int k = 0; k < 5; k++) {\n"
    "    float d = 0.0;\n"
    "    for (int i = 0; i < 5; i++) d += apart(p + at[i] * pc.scale, p + at[i] * pc.scale + sway[k]);\n"
    "    screen = min(screen, d + (k > 0 ? 0.02 : 0.0));\n"
    "  }\n"
    "  bool stands = land > 0.07 ? screen < land * (0.4 + 0.5 * stood) : stood > 0.5 && screen < land + 0.05;\n"  // a plain face: as it was
    "  o = vec4(stands ? 1.0 : 0.0);\n"
    "}\n";
static struct {
  VkPipeline pipe, where_pipe, stay_pipe;
  vk_image *stay, *stood;  // of this frame, of the one before
  VkFormat format;
  vk_image *where;
  vk_image *whole;  // the game's finished picture, kept
  vk_image *to;     // where it stands: the window is drawn from it. NULL: the windows are drawn again for each
  int direct;       // the window is larger than the screen: a frame between is put together as it is made smaller (vk_window.c)
} face;

#include "nvk_npu.h"

// world: of the frame between; or, with a camera, the picture after it, before: the one before it: moved by the camera alone, as
// warp_draw does it, but in one go with the windows
static int face_look(vk_image *was) {  // face.where, from face.whole
  if (!face.where_pipe) face.where_pipe = warp_pipeline(warp_vs, face_where_fs, VK_FORMAT_R8G8B8A8_UNORM, 0);
  if (!face.where_pipe) return 0;
  uint32_t w = (was->w + 7) / 8, h = (was->h + 7) / 8;
  if (face.where && (face.where->w != w || face.where->h != h)) vk_image_destroy(face.where), face.where = NULL;
  if (!face.where && !(face.where = vk_image_create(VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1))) return 0;
  vk_image *from[6] = {was, was, face.whole, was, was, was};
  VkDescriptorImageInfo ii[6];
  for (int i = 0; i < 6; i++) {
    vk_image_layout(from[i], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    ii[i] = (VkDescriptorImageInfo){warp.linear, from[i]->view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
  }
  warp_pass(face.where, NULL);
  VkCommandBuffer c = vk_cmd();
  vkCmdBindPipeline(c, VK_PIPELINE_BIND_POINT_GRAPHICS, face.where_pipe);
  warp_bind(c, ii, 6);
  vkCmdDraw(c, 3, 1, 0, 0);
  vkCmdEndRenderPass(c);
  vk_image_layout(face.where, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
  return 1;
}

static int face_stays(vk_image *now, vk_image *last, const fg_camera *cam) {  // face.stay
  if (!face.stay_pipe) face.stay_pipe = warp_pipeline(warp_vs, face_stay_fs, VK_FORMAT_R8G8B8A8_UNORM, 0);
  if (!face.stay_pipe) return 0;
  uint32_t part = now->w > 3000 ? 4 : 2, w = (now->w + part - 1) / part, h = (now->h + part - 1) / part;
  vk_image *was = face.stay;
  face.stay = face.stood, face.stood = was;
  for (int i = 0; i < 2; i++) {
    vk_image **m = i ? &face.stood : &face.stay;
    if (*m && ((*m)->w != w || (*m)->h != h)) vk_image_destroy(*m), *m = NULL;
    if (*m) continue;
    if (!(*m = vk_image_create(VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_VIEW_TYPE_2D, w, h, 1, 1, 1))) return 0;
    (*m)->pending = VK_IMAGE_ASPECT_COLOR_BIT;  // nobody
    memset(&(*m)->clear, 0, sizeof (*m)->clear);
  }
  vk_materialize(face.stood);
  vk_image *from[6] = {now, last, face.stood, now, now, now};
  VkDescriptorImageInfo ii[6];
  for (int i = 0; i < 6; i++) {
    vk_image_layout(from[i], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    ii[i] = (VkDescriptorImageInfo){warp.linear, from[i]->view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
  }
  warp_pass(face.stay, NULL);
  VkCommandBuffer c = vk_cmd();
  vkCmdBindPipeline(c, VK_PIPELINE_BIND_POINT_GRAPHICS, face.stay_pipe);
  warp_bind(c, ii, 6);
  int32_t pc[16] = {(int32_t)(cam->tx - cam->hx), (int32_t)(cam->ty - cam->hy), (int32_t)now->w, (int32_t)now->h, -(int32_t)cam->hx, -(int32_t)cam->hy};
  float scale = (float)part;
  memcpy(pc + 10, &scale, 4);
  vkCmdPushConstants(c, warp.layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof pc, pc);
  vkCmdDraw(c, 3, 1, 0, 0);
  vkCmdEndRenderPass(c);
  vk_image_layout(face.stay, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
  return 1;
}

// 2: the window has it already
static int face_put(vk_image *world, vk_image *before, const fg_camera *cam, vk_image *was, int which) {
  // the network's frame is there: a quarter beside it takes its ways along (moved by the camera alone the spidertron's head jumped to
  // and fro, that stands on the screen, 0.536)
  float how[6] = {0};
  if (which && npu_way(how)) how[5] = which < 0 ? 0.5f : -0.5f;
  vk_image *ways = how[5] != 0 ? npu.way : was;
  int stay = !which && before && cam && (fabsf(cam->tx) > 1 || fabsf(cam->ty) > 1) && face_stays(world, before, cam);
  if (stay) how[5] = 2, ways = face.stay;
  if (face.direct) {
    fnvk_face f = {{world, before ? before : world, was, face.whole, ways, was, face.where}, {0}, {0}, 0};
    memcpy(f.how, how, sizeof f.how);
    if (stay) f.net = 2;
    if (cam) f.off[0] = (int)(cam->tx - cam->hx), f.off[1] = (int)(cam->ty - cam->hy), f.off[2] = -(int)cam->hx, f.off[3] = -(int)cam->hy;
    vk_submit_part();
    return fnvk_window_face(&f) ? 2 : 0;
  }
  if (face.format != face.to->format) face.pipe = warp_pipeline(warp_vs, face_fs, face.to->format, 0), face.format = face.to->format;
  if (!face.pipe) return 0;
  vk_image *from[6] = {world, was, face.whole, before ? before : world, ways, face.where};
  VkDescriptorImageInfo ii[6];
  for (int i = 0; i < 6; i++) {
    vk_image_layout(from[i], VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    ii[i] = (VkDescriptorImageInfo){i == 4 ? warp.linear : warp.nearest, from[i]->view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
  }
  face.to->layout = VK_IMAGE_LAYOUT_UNDEFINED;  // the next frame's world may stand there by now (nvk_npu.h)
  warp_pass(face.to, NULL);
  VkCommandBuffer c = vk_cmd();
  vkCmdBindPipeline(c, VK_PIPELINE_BIND_POINT_GRAPHICS, face.pipe);
  warp_bind(c, ii, 6);
  int32_t pc[16] = {0, 0, (int32_t)was->w, (int32_t)was->h};
  if (cam) pc[0] = (int32_t)(cam->tx - cam->hx), pc[1] = (int32_t)(cam->ty - cam->hy), pc[4] = -(int32_t)cam->hx, pc[5] = -(int32_t)cam->hy;
  memcpy(pc + 6, how, sizeof how);
  vkCmdPushConstants(c, warp.layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof pc, pc);
  vkCmdDraw(c, 3, 1, 0, 0);
  vkCmdEndRenderPass(c);
  vk_image_layout(face.to, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
  return 1;
}

// The frame between into `to`, from the game's two pictures. ways: what warp_ways writes (another thread, before the frame is sent);
// buf NULL: only the camera. quads: the index buffer of quads, the game's. quarter: -1, 1: `last` or `now` is the frame half way and
// this one is between that and the other, the ways are still those of the whole
static int warp_draw(vk_image *to, vk_image *now, vk_image *last, const fg_camera *cam, vk_slice ways, VkBuffer quads, VkDeviceSize quads_off, float quarter) {
  if (!warp_made(to->format) || !warp_maps(to->w, to->h)) return 0;
  float m = (1 + cam->s) / 2;
  warp_pc pc = {.size = {(float)to->w, (float)to->h}, .map = ways.buf && quads ? 1 : 0, .off = quarter / 2, .part = quarter != 0 ? 0.5f : 1};
  // last -> between: x * m + h; last -> now: x * s + t
  float hx = cam->s == 1 ? cam->hx : cam->tx / 2, hy = cam->s == 1 ? cam->hy : cam->ty / 2;
  pc.last[0] = pc.last[1] = 1 / m, pc.last[2] = -hx / m, pc.last[3] = -hy / m;
  pc.now[0] = pc.now[1] = cam->s / m, pc.now[2] = cam->tx - hx * cam->s / m, pc.now[3] = cam->ty - hy * cam->s / m;
  if (fg.npu && quarter == 0) {
    int by_net = npu_frame(to, now, last, &pc);
    if (by_net) return by_net;
  }
  const VkShaderStageFlags both = VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;
  const VkImageLayout read = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
  vk_image *maps[3] = {warp.ways, warp.on_now, warp.on_last};
  VkCommandBuffer c;
  if (pc.map > 0) {
    vk_image *atlas[WARP_ATLASES + 1];
    for (uint32_t i = 0; i <= warp_natlas; i++) {
      nvk_tex *t = i < warp_natlas ? nvk_tex_get(warp_atlas[i]) : NULL;
      atlas[i] = i == warp_natlas ? dummy[0] : t && t->img && t->img->layout == read && !t->img->pending ? t->img : NULL;
    }
    VkDeviceSize at = ways.off + WARP_HEAD;
    for (int pass = 0; pass < 3; pass++) {
      warp_pass(maps[pass], warp.depth);
      c = vk_cmd();
      vkCmdBindPipeline(c, VK_PIPELINE_BIND_POINT_GRAPHICS, pass ? warp.mask : warp.way);
      vkCmdBindVertexBuffers(c, 0, 1, &ways.buf, &at);
      vkCmdBindIndexBuffer(c, quads, quads_off, VK_INDEX_TYPE_UINT32);
      pc.which = (float)pass;
      vkCmdPushConstants(c, warp.layout, both, 0, sizeof pc, &pc);
      for (uint32_t i = 0; i <= warp_natlas; i++) {
        if (!atlas[i]) continue;
        warp_bind(c, &(VkDescriptorImageInfo){warp.trilinear, atlas[i]->view, read}, 1);
        vkCmdDrawIndexedIndirect(c, ways.buf, ways.off + (i == warp_natlas ? WARP_ATLASES : i) * sizeof(VkDrawIndexedIndirectCommand), 1, 0);
      }
      vkCmdEndRenderPass(c);
    }
  }
  vk_image *from[5] = {now, last, maps[0], maps[1], maps[2]};
  VkDescriptorImageInfo ii[5];
  for (uint32_t i = 0; i < 5; i++) {
    vk_image_layout(from[i], read);
    ii[i] = (VkDescriptorImageInfo){i < 2 && (cam->s != 1 || pc.map > 0) ? warp.linear : warp.nearest, from[i]->view, read};
  }
  warp_pass(to, NULL);
  c = vk_cmd();
  vkCmdBindPipeline(c, VK_PIPELINE_BIND_POINT_GRAPHICS, warp.warp);
  warp_bind(c, ii, 5);
  vkCmdPushConstants(c, warp.layout, both, 0, sizeof pc, &pc);
  vkCmdDraw(c, 3, 1, 0, 0);
  vkCmdEndRenderPass(c);
  return 1;
}

// By the reader: the sprites that go their own way and those above them that do not, as warp_draw wants them. at: of each sprite,
// its atlas; 254: not in the scene itself (shadows, lights)
static void warp_ways(const fg_quads *last, const fg_quads *now, const fg_camera *cam, const int32_t *match, const uint8_t *same,
                      const uint8_t *at, uint32_t quads, uint8_t *to, size_t room) {
  enum { CELL = 64, SIDE = 128 };
  static uint8_t cell[SIDE][SIDE];
  static uint8_t *take;  // 1: goes its own way, 2: over one that does
  static uint32_t cap;
  VkDrawIndexedIndirectCommand cmd[WARP_ATLASES + 1] = {0};
  if (now->n > cap) {
    free(take);
    cap = now->n * 2;
    if (!(take = malloc(cap))) cap = 0;
  }
  if (!take || !now->n) return (void)memcpy(to, cmd, sizeof cmd);
  memset(cell, 0, sizeof cell);
  float bx = cam->s == 1 ? cam->tx - cam->hx : cam->tx / 2, by = cam->s == 1 ? cam->ty - cam->hy : cam->ty / 2;
  uint32_t most = (uint32_t)((room - WARP_HEAD) / (4 * sizeof(warp_vertex))), n = 0;
  if (most > quads) most = quads;
  for (uint32_t i = 0; i < now->n; i++) {  // in the order they are drawn: what stands below is not asked for
    const fg_quad *q = &now->q[i];
    take[i] = 0;
    if (at[i] == 254 || n >= most) continue;
    float r = q->size * 0.75f;
    int moves = match[i] >= 0 && same[i] != 2 && (fabsf(q->vx) >= 0.3f || fabsf(q->vy) >= 0.3f);
    float x0 = q->cx - r, y0 = q->cy - r, x1 = q->cx + r, y1 = q->cy + r;
    if (moves) {  // from where it was to where it is
      float ox = -q->vx - bx * 2, oy = -q->vy - by * 2;
      if (ox < 0) x0 += ox; else x1 += ox;
      if (oy < 0) y0 += oy; else y1 += oy;
    }
    int cx0 = x0 < 0 ? 0 : (int)x0 / CELL, cy0 = y0 < 0 ? 0 : (int)y0 / CELL, cx1 = x1 < 0 ? -1 : (int)x1 / CELL, cy1 = y1 < 0 ? -1 : (int)y1 / CELL;
    if (cx1 >= SIDE) cx1 = SIDE - 1;
    if (cy1 >= SIDE) cy1 = SIDE - 1;
    for (int y = cy0; y <= cy1 && take[i] == 0; y++)
      for (int x = cx0; x <= cx1; x++)
        if (moves) memset(&cell[y][x], 1, 1);
        else if (cell[y][x]) {
          take[i] = 2;
          break;
        }
    if (moves) take[i] = 1;
    if (take[i]) n++, cmd[at[i] < WARP_ATLASES ? at[i] : WARP_ATLASES].indexCount += 6;
  }
  uint32_t first = 0, put[WARP_ATLASES + 1];
  for (int a = 0; a <= WARP_ATLASES; a++) {
    cmd[a].instanceCount = 1;
    cmd[a].firstIndex = first * 6;
    put[a] = first;
    first += cmd[a].indexCount / 6;
  }
  warp_vertex *v = (warp_vertex *)(void *)(to + WARP_HEAD);
  for (uint32_t i = 0, left = n; left; i++) {
    if (!take[i]) continue;
    left--;
    const fg_quad *q = &now->q[i];
    warp_vertex one[4];
    float c[4][2];
    fg_middle(last, now, cam, match, same, i, c);
    float order = (float)(i + 1) / (float)(now->n + 1), number = take[i] == 1 ? (float)(1 + i % 2039) : 0;  // exact in 16 bits
    for (int k = 0; k < 4; k++)
      one[k] = (warp_vertex){{c[k][0], c[k][1]}, {q->p[k][0] - c[k][0], q->p[k][1] - c[k][1]}, {at[i] < WARP_ATLASES ? q->uv[k][0] : -1, q->uv[k][1]}, {order, number}};
    memcpy(&v[4 * put[at[i] < WARP_ATLASES ? at[i] : WARP_ATLASES]++], one, sizeof one);
  }
  memcpy(to, cmd, sizeof cmd);
}
