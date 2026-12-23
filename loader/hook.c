// Changes to the game's code: hooks at a function's start and whole-function redirects.
//
// Every kind works the same way: the function's first instruction becomes "b trampoline"; the trampoline (in the
// area right after the image, fn_image.tramp) does its work, runs the moved first instruction and branches back to
// the function's second one. A first instruction that depends on its own address (adr, b, cbz, ldr literal...) cannot
// be moved: such a function is not hooked (redirects still work, without a callable original).
//
// During loading the image and the trampolines are writable. Afterwards (libfnsdl's redirects, while game threads
// already run) the pages are made writable AND stay executable for the write: a moment of "not executable" crashed
// any thread running code on the same page.
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

#include "fn.h"

extern void fn_call_stub(void);  // callhook.S

static int sealed;  // fn_load is done: code pages are read-only

int fn_insn_pc_relative(uint32_t w) {
  return (w & 0x1f000000) == 0x10000000 ||  // adr / adrp
         (w & 0x7c000000) == 0x14000000 ||  // b / bl
         (w & 0x7e000000) == 0x34000000 ||  // cbz / cbnz
         (w & 0x7e000000) == 0x36000000 ||  // tbz / tbnz
         (w & 0xff000010) == 0x54000000 ||  // b.cond
         (w & 0x3b000000) == 0x18000000;    // ldr literal
}

// ---- instruction encodings
static uint32_t enc_b(const void *from, const void *to) {
  intptr_t d = (intptr_t)to - (intptr_t)from;
  if (d >= (1 << 27) || d < -(1 << 27)) fn_die("branch out of range %p -> %p", from, to);
  return 0x14000000u | ((uint32_t)(d >> 2) & 0x03ffffffu);
}
static uint32_t enc_ldr_lit(int rt, const void *from, const void *lit) {  // ldr xRT, lit
  intptr_t d = ((intptr_t)lit - (intptr_t)from) >> 2;
  return 0x58000000u | (((uint32_t)d & 0x7ffffu) << 5) | (uint32_t)rt;
}
static uint32_t enc_str(int rt, int rn) { return 0xf9000000u | ((uint32_t)rn << 5) | (uint32_t)rt; }  // str xRT, [xRN]
#define INSN_LDR_X17_X16 0xf9400211u   // ldr x17, [x16]
#define INSN_ADD_X17_1 0x91000631u     // add x17, x17, #1
#define INSN_STLR_X17_X16 0xc89ffe11u  // stlr x17, [x16]: the stores before it are seen first
#define INSN_ADR_X16(words) (0x10000000u | ((uint32_t)(words) << 5) | 16u)
#define INSN_BR_X16 0xd61f0200u
#define INSN_BR_X17 0xd61f0220u

static void set_prot(void *p, size_t n, int prot) {
  uintptr_t page = (uintptr_t)sysconf(_SC_PAGESIZE);
  uintptr_t a = (uintptr_t)p & ~(page - 1), e = ((uintptr_t)p + n + page - 1) & ~(page - 1);
  if (mprotect((void *)a, e - a, prot)) fn_die("mprotect %p: patching the game's code failed", p);
}

// Room for a trampoline of `bytes` (8-aligned, for its literals); NULL when the area is full.
static uint32_t *tramp_alloc(fn_image *img, size_t bytes) {
  size_t at = (img->tramp_used + 7) & ~(size_t)7;
  if (at + bytes > img->tramp_size) return NULL;
  img->tramp_used = at + bytes;
  uint32_t *t = (uint32_t *)(img->tramp + at);
  if (sealed) set_prot(t, bytes, PROT_READ | PROT_WRITE | PROT_EXEC);
  return t;
}

static void tramp_done(uint32_t *t, size_t bytes) {
  __builtin___clear_cache((char *)t, (char *)t + bytes);
  if (sealed) set_prot(t, bytes, PROT_READ | PROT_EXEC);
}

// The function at `site` branches to `t` from now on.
static void patch_entry(uint32_t *site, const uint32_t *t) {
  if (sealed) set_prot(site, 4, PROT_READ | PROT_WRITE | PROT_EXEC);
  __atomic_store_n(site, enc_b(site, t), __ATOMIC_RELEASE);
  __builtin___clear_cache((char *)site, (char *)(site + 1));
  if (sealed) set_prot(site, 4, PROT_READ | PROT_EXEC);
}

void fn_hooks_seal(void) { sealed = 1; }

// A hookable function's first instruction, or NULL (no symbol, or its first instruction cannot be moved).
static uint32_t *hook_site(fn_image *img, const char *symbol) {
  uint32_t *site = (uint32_t *)fn_find_symbol(img, symbol);
  if (!site) return NULL;
  if (fn_insn_pc_relative(*site)) {
    fn_log("hook %s: first instruction is pc-relative, skipped", symbol);
    return NULL;
  }
  return site;
}

int fn_hook_record(fn_image *img, const char *symbol, int n, const int *regs, volatile uint64_t *const *dsts,
                   volatile uint64_t *counter) {
  if (n < 0 || n > 4) return -1;
  for (int i = 0; i < n; i++)
    if (regs[i] < 0 || regs[i] > 15) return -1;  // x16 / x17 are the trampoline's own
  uint32_t *site = hook_site(img, symbol);
  if (!site) return -1;
  int words = 2 * n + (counter ? 4 : 0) + 2;  // the stores, the count, the moved instruction and the way back
  int lits = n + (counter ? 1 : 0);
  size_t bytes = (((size_t)words * 4 + 7) & ~(size_t)7) + (size_t)lits * 8;
  uint32_t *t = tramp_alloc(img, bytes);
  if (!t) return -1;
  uint64_t *lit = (uint64_t *)((uint8_t *)t + (((size_t)words * 4 + 7) & ~(size_t)7));
  int k = 0;
  for (int i = 0; i < n; i++) {
    lit[i] = (uint64_t)(uintptr_t)dsts[i];
    t[k] = enc_ldr_lit(16, &t[k], &lit[i]);
    k++;
    t[k++] = enc_str(regs[i], 16);
  }
  if (counter) {
    lit[n] = (uint64_t)(uintptr_t)counter;
    t[k] = enc_ldr_lit(16, &t[k], &lit[n]);
    k++;
    t[k++] = INSN_LDR_X17_X16;
    t[k++] = INSN_ADD_X17_1;
    t[k++] = INSN_STLR_X17_X16;
  }
  t[k++] = *site;
  t[k] = enc_b(&t[k], site + 1);
  tramp_done(t, bytes);
  patch_entry(site, t);
  fn_log("hook %s: %d register%s kept%s", symbol, n, n == 1 ? "" : "s", counter ? ", calls counted" : "");
  return 0;
}

int fn_hook_counter(fn_image *img, const char *symbol, volatile uint64_t *counter) {
  return fn_hook_record(img, symbol, 0, NULL, NULL, counter);
}

int fn_hook_store(fn_image *img, const char *symbol, int reg, volatile uint64_t *dst) {
  volatile uint64_t *d[1] = {dst};
  return fn_hook_record(img, symbol, 1, &reg, d, NULL);
}

int fn_hook_call(fn_image *img, const char *symbol, void (*cb)(void)) {
  uint32_t *site = hook_site(img, symbol);
  if (!site) return -1;
  // t[0..3]: x16 = the data's address, x17 = the stub, br x17; t[4..5]: the moved instruction, the way back;
  // t[6..11]: data {cb, continuation, stub}. (An ldr literal of the data instead of adr gave SIGBUS.)
  uint32_t *t = tramp_alloc(img, 48);
  if (!t) return -1;
  uint64_t *lit = (uint64_t *)&t[6];
  t[0] = INSN_ADR_X16(6);
  t[1] = enc_ldr_lit(17, &t[1], &lit[2]);
  t[2] = INSN_BR_X17;
  t[3] = 0xd503201fu;  // nop
  t[4] = *site;
  t[5] = enc_b(&t[5], site + 1);
  lit[0] = (uint64_t)(uintptr_t)cb;
  lit[1] = (uint64_t)(uintptr_t)&t[4];
  lit[2] = (uint64_t)(uintptr_t)fn_call_stub;
  tramp_done(t, 48);
  patch_entry(site, t);
  fn_log("hook %s: calls into the loader", symbol);
  return 0;
}

// One call instruction (bl) of the game goes to `to` instead.
int fn_hook_bl(fn_image *img, uint32_t *site, void *to) {
  uint32_t *t = tramp_alloc(img, 16);
  if (!t) return -1;
  t[0] = enc_ldr_lit(16, &t[0], &t[2]);
  t[1] = INSN_BR_X16;
  *(uint64_t *)&t[2] = (uint64_t)(uintptr_t)to;
  tramp_done(t, 16);
  __atomic_store_n(site, enc_b(site, t) | 0x80000000u, __ATOMIC_RELEASE);  // bl
  __builtin___clear_cache((char *)site, (char *)(site + 1));
  return 0;
}

// ---- for libfnsdl (dlsym): the game's symbols and redirects of whole functions (nvk, ETC2 inside the game)

// Address of a game symbol (mangled name), NULL when the game has none.
__attribute__((visibility("default"))) void *fn_game_symbol(const char *name) {
  return (void *)fn_find_symbol(&fn_img, name);
}

// Size in bytes of a game symbol (st_size), 0 when unknown.
__attribute__((visibility("default"))) size_t fn_game_symbol_size(const char *name) {
  const Elf64_Sym *s = fn_find_sym(&fn_img, name);
  return s ? s->st_size : 0;
}

// Calls fn(name, address, size, ctx) for every defined game symbol whose name starts with `prefix` (local symbols
// too: lambdas, static functions). Returns the number of calls.
__attribute__((visibility("default"))) int fn_game_symbols(const char *prefix,
                                                           void (*fn)(const char *, void *, size_t, void *), void *ctx) {
  size_t n = strlen(prefix);
  int count = 0;
  for (size_t i = 0; i < fn_img.nsyms; i++) {
    const Elf64_Sym *s = &fn_img.symtab[i];
    const char *name = fn_img.strtab + s->st_name;
    if (s->st_value && !strncmp(name, prefix, n)) {
      fn(name, fn_img.base + s->st_value, s->st_size, ctx);
      count++;
    }
  }
  return count;
}

// The game function at `fn` jumps to `to` from now on. Returns 0 on success; *orig (if not NULL) gets a callable
// copy of the old function (its first instruction moved), or NULL when that instruction cannot be moved.
__attribute__((visibility("default"))) int fn_game_redirect_at(void *fn, void *to, void **orig) {
  fn_image *img = &fn_img;
  if (orig) *orig = NULL;
  if ((uint8_t *)fn < img->base || (uint8_t *)fn >= img->base + img->span) return -1;
  uint32_t *site = fn;
  // t[0..3]: ldr x16, lit; br x16; lit = to. t[4..5]: the old function: its first instruction, b fn+4.
  uint32_t *t = tramp_alloc(img, 24);
  if (!t) return -2;
  t[0] = enc_ldr_lit(16, &t[0], &t[2]);
  t[1] = INSN_BR_X16;
  *(uint64_t *)&t[2] = (uint64_t)(uintptr_t)to;
  t[4] = *site;
  t[5] = enc_b(&t[5], site + 1);
  tramp_done(t, 24);
  patch_entry(site, t);
  if (orig && !fn_insn_pc_relative(t[4])) *orig = &t[4];
  return 0;
}

__attribute__((visibility("default"))) int fn_game_redirect(const char *name, void *to, void **orig) {
  void *fn = fn_game_symbol(name);
  if (!fn) {
    fn_log("redirect: no %s in the game", name);
    if (orig) *orig = NULL;
    return -1;
  }
  return fn_game_redirect_at(fn, to, orig);
}

// Replaces one instruction of the game at `at` with `insn` if it is `expect` (else nothing). Returns 0 when replaced.
__attribute__((visibility("default"))) int fn_game_patch(void *at, uint32_t expect, uint32_t insn) {
  fn_image *img = &fn_img;
  uint32_t *site = at;
  if ((uint8_t *)at < img->base || (uint8_t *)at + 4 > img->base + img->span || ((uintptr_t)at & 3)) return -1;
  if (*site != expect) return -2;
  if (sealed) set_prot(site, 4, PROT_READ | PROT_WRITE | PROT_EXEC);
  __atomic_store_n(site, insn, __ATOMIC_RELEASE);
  __builtin___clear_cache((char *)site, (char *)(site + 1));
  if (sealed) set_prot(site, 4, PROT_READ | PROT_EXEC);
  return 0;
}

// Writes a pointer into the game's read-only data (a vtable slot).
__attribute__((visibility("default"))) int fn_game_poke(void *at, void *value) {
  uintptr_t page = (uintptr_t)sysconf(_SC_PAGESIZE);
  void *a = (void *)((uintptr_t)at & ~(page - 1));
  size_t n = (((uintptr_t)at + 8 + page - 1) & ~(page - 1)) - (uintptr_t)a;
  if (mprotect(a, n, PROT_READ | PROT_WRITE)) return -1;
  __atomic_store_n((void **)at, value, __ATOMIC_RELEASE);
  return mprotect(a, n, PROT_READ);
}

// "symbol+0x1c" for an address inside the game (diagnostics: libfnsdl's call chains), else 0.
__attribute__((visibility("default"))) int fn_game_describe(const void *pc, char *out, size_t n) {
  const Elf64_Sym *s = fn_symbol_at(&fn_img, (uintptr_t)pc);
  if (!s) return 0;
  snprintf(out, n, "%s+0x%lx", fn_img.strtab + s->st_name,
           (unsigned long)((uintptr_t)pc - (uintptr_t)fn_img.base - s->st_value));
  return 1;
}
