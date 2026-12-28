// Long rows of draws that differ by their pictures only (smoke, fire, a battle: 6000 in a frame) are put into the command buffer
// by a thread of their own: the driver's part of them, about 1 us each, was half of the game's thread's frame there. Part of
// nvk_draw.c, included there once.
//
// The game's thread decides all as before and writes down what is left to call. Whoever needs the command buffer after that asks
// vk_cmd(), which waits for the thread first: the buffer (and its pool) is only ever used by one of them. A short row stays here:
// waking a thread costs more than it saves.
#include <pthread.h>
#include <stdatomic.h>

#define TAPE_WORDS (1u << 16)
#define TAPE_ROW 96     // draws in a row before it begins
#define TAPE_BATCH 512  // words given at a time

static struct {
  uint64_t w[TAPE_WORDS];
  uint32_t head, given;  // the game's thread's
  int row, made;         // made: -1 none can be, or not wanted
  VkCommandBuffer cb;    // what the row is written for
  VkPipelineLayout layout;
  pthread_mutex_t m;
  pthread_cond_t go, all;
  _Alignas(64) atomic_uint posted;
  _Alignas(64) atomic_uint done;
  atomic_int asleep, waiting;
} tape = {.m = PTHREAD_MUTEX_INITIALIZER, .go = PTHREAD_COND_INITIALIZER, .all = PTHREAD_COND_INITIALIZER};

enum { TAPE_DRAW, TAPE_BUFFER, TAPE_VERTICES, TAPE_INDICES };

static inline void tape_rest(void) {
#ifdef __aarch64__
  __asm__ volatile("isb");
#endif
}

static uint32_t tape_play(uint32_t at, uint32_t end) {
  static VkCommandBuffer cb;
  static VkPipelineLayout layout;
#define NEXT tape.w[at++ % TAPE_WORDS]
  while (at != end) {
    uint64_t h = NEXT;
    switch (h & 15) {
      case TAPE_BUFFER:
        cb = (VkCommandBuffer)(uintptr_t)NEXT;
        layout = (VkPipelineLayout)NEXT;
        break;
      case TAPE_VERTICES: {
        VkBuffer b = (VkBuffer)NEXT;
        VkDeviceSize off = NEXT;
        vkCmdBindVertexBuffers(cb, 0, 1, &b, &off);
        break;
      }
      case TAPE_INDICES: {
        VkBuffer b = (VkBuffer)NEXT;
        vkCmdBindIndexBuffer(cb, b, NEXT, VK_INDEX_TYPE_UINT32);
        break;
      }
      default: {
        VkWriteDescriptorSet w[MAXB];
        VkDescriptorImageInfo img[MAXB];
        uint32_t n = h >> 4 & 0xff, count = (uint32_t)(h >> 32), first = (uint32_t)NEXT;
        for (uint32_t i = 0; i < n; i++) {
          uint64_t s = NEXT, v = NEXT, r = NEXT;
          img[i] = (VkDescriptorImageInfo){(VkSampler)s, (VkImageView)v, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
          w[i] = (VkWriteDescriptorSet){VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
          w[i].dstBinding = (uint32_t)r;
          w[i].descriptorCount = 1;
          w[i].descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
          w[i].pImageInfo = &img[i];
        }
        if (n) vk.push_descriptors(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, layout, 0, n, w);
        vkCmdDrawIndexed(cb, count, 1, first, 0, 0);
      }
    }
  }
#undef NEXT
  return at;
}

static void *tape_main(void *arg) {
  (void)arg;
  uint32_t at = atomic_load(&tape.done);
  for (int idle = 0;;) {
    uint32_t end = atomic_load(&tape.posted);
    if (at != end) {
      at = tape_play(at, end);
      atomic_store(&tape.done, at);
      if (atomic_load(&tape.waiting)) {
        pthread_mutex_lock(&tape.m);
        pthread_cond_signal(&tape.all);
        pthread_mutex_unlock(&tape.m);
      }
      idle = 0;
    } else if (++idle < 2000) {
      tape_rest();
    } else {  // the row is over
      pthread_mutex_lock(&tape.m);
      atomic_store(&tape.asleep, 1);
      while (atomic_load(&tape.posted) == at) pthread_cond_wait(&tape.go, &tape.m);
      atomic_store(&tape.asleep, 0);
      pthread_mutex_unlock(&tape.m);
      idle = 0;
    }
  }
  return NULL;
}

static void tape_post(void) {
  tape.given = tape.head;
  atomic_store(&tape.posted, tape.head);
  if (!atomic_load(&tape.asleep)) return;
  pthread_mutex_lock(&tape.m);
  pthread_cond_signal(&tape.go);
  pthread_mutex_unlock(&tape.m);
}

// Until no more than `left` words are to be done
static void tape_wait(uint32_t left) {
  for (int i = 0; i < 2000; i++) {
    if (tape.head - atomic_load(&tape.done) <= left) return;
    tape_rest();
  }
  pthread_mutex_lock(&tape.m);
  atomic_store(&tape.waiting, 1);
  while (tape.head - atomic_load(&tape.done) > left) pthread_cond_wait(&tape.all, &tape.m);
  atomic_store(&tape.waiting, 0);
  pthread_mutex_unlock(&tape.m);
}

// vk_cmd_hook, while something is written down: the command buffer is wanted here
static void tape_finish(void) {
  vk_cmd_hook = NULL;
  tape_post();
  tape_wait(0);
  tape.row = 0;
}

// The next draw of a row may be written down
static int tape_on(void) {
  if (tape.row < TAPE_ROW) return tape.row++, 0;
  if (!tape.made) {
    const char *e = getenv("NVK_TAPE");  // 0: all by the game's thread
    pthread_t t;
    tape.made = (e && !atoi(e)) || pthread_create(&t, NULL, tape_main, NULL) ? -1 : 1;
    if (tape.made > 0) pthread_setname_np(t, "fnative-draws"), pthread_detach(t);
  }
  return tape.made > 0;
}

static inline void tape_put(uint64_t v) { tape.w[tape.head++ % TAPE_WORDS] = v; }

// Room for one draw with all that may come before it; written for this command buffer
static void tape_begin(VkCommandBuffer cb, VkPipelineLayout layout) {
  if (tape.head - tape.given >= TAPE_BATCH) tape_post();
  if (tape.head - atomic_load_explicit(&tape.done, memory_order_acquire) > TAPE_WORDS - 256) tape_post(), tape_wait(TAPE_WORDS / 2);
  if (vk_cmd_hook && tape.cb == cb && tape.layout == layout) return;
  tape.cb = cb, tape.layout = layout;
  tape_put(TAPE_BUFFER);
  tape_put((uint64_t)(uintptr_t)cb);
  tape_put((uint64_t)layout);
  vk_cmd_hook = tape_finish;
}
