// Factorio native loader: shared declarations.
#pragma once
#include <elf.h>
#include <stddef.h>
#include <stdint.h>

// Bionic TLS slot that holds the per-thread "fake thread pointer" of the
// loaded glibc image. Slot 2 is TLS_SLOT_APP (free for apps on arm64).
#define FN_TLS_SLOT 2

typedef struct fn_image {
  char path[4096];
  uint8_t *file;        // whole file mapped read-only (symbols, sections)
  size_t file_size;
  uint8_t *base;        // load bias
  size_t span;          // reserved bytes for the image
  uint8_t *tramp;       // trampoline area right after the image
  size_t tramp_size, tramp_used;
  const Elf64_Phdr *phdr;  // inside the mapped image
  int phnum;
  Elf64_Dyn *dyn;
  uintptr_t exec_lo, exec_hi;     // executable segment (vaddr)
  uintptr_t eh_frame_hdr;         // vaddr of PT_GNU_EH_FRAME
  uintptr_t tls_vaddr;
  size_t tls_filesz, tls_memsz, tls_align;
  // Sorted function symbols from .symtab (for dladdr and lookups).
  const Elf64_Sym **funcs;
  size_t nfuncs;
  const char *strtab;
  const Elf64_Sym *symtab;
  size_t nsyms;
  int tls_sites;
} fn_image;

extern fn_image fn_img;

// Loader log lines: the "core" category of FN_LOG (common/fnlog.h); off, a call costs one bit test.
#include "../common/fnlog.h"
#define fn_log(...) FNLOG(FNLOG_CORE, __VA_ARGS__)
__attribute__((noreturn)) void fn_die(const char *fmt, ...) __attribute__((format(printf, 1, 2)));

// elf.c
int fn_load(fn_image *img, const char *path);
uintptr_t fn_find_symbol(const fn_image *img, const char *name);
const Elf64_Sym *fn_find_sym(const fn_image *img, const char *name);
const Elf64_Sym *fn_symbol_at(const fn_image *img, uintptr_t addr);
void fn_run_init(fn_image *img, int argc, char **argv, char **envp);

// hook.c: changes to the game's code (see there). 0 when done.
int fn_insn_pc_relative(uint32_t w);
int fn_hook_call(fn_image *img, const char *symbol, void (*cb)(void));      // cb() at the function's start
int fn_hook_bl(fn_image *img, uint32_t *site, void *to);  // one bl of the game (while it is loaded) calls [to] instead
int fn_hook_counter(fn_image *img, const char *symbol, volatile uint64_t *counter);
int fn_hook_store(fn_image *img, const char *symbol, int reg, volatile uint64_t *dst);  // keeps argument x<reg>
// keeps n argument registers (x0..x15) in dsts[i] at each call, then counts the call in *counter (if not NULL,
// a release store: the kept values are seen first)
int fn_hook_record(fn_image *img, const char *symbol, int n, const int *regs, volatile uint64_t *const *dsts,
                   volatile uint64_t *counter);
void fn_hooks_seal(void);  // fn_load is done: later patches keep the pages executable while writing

// stats.c, tick.c
extern volatile uint64_t fn_tick_count;
int fn_tick_hook(fn_image *img, const char *symbol);  // UPS counter
void fn_scene_init(fn_image *img);  // scene.c: the menu's scenes under the FPS limit
void fn_stats_read(float *fps, float *ups, float *frames, int n);
// netping.c: the game's sendto, watched for the HUD's multiplayer ping
#include <sys/socket.h>
ssize_t fn_net_sendto(int fd, const void *buf, size_t n, int flags, const struct sockaddr *to, socklen_t len);
// restart.c: the game restarting itself (after its updater, mod changes) through the activity; its update notice
void fn_restart_init(void);
int fn_game_execv(const char *path, char *const argv[]);
void fn_restart_hooks(fn_image *img);
void *fn_game_lookup(const char *name);
// quickbar.c: the player's quick bar, read from the game's memory
void fn_quickbar_init(fn_image *img);
void fn_vehicle_init(fn_image *img);
void fn_textnum_init(fn_image *img);
void fn_keywait_init(fn_image *img);
void fn_keywait_poll(void);
void fn_shortcut_init(fn_image *img);
void fn_shortcut_poll(void);
void fn_sidemenu_init(fn_image *img);
void fn_sidemenu_poll(void);
void fn_vehicle_state(float out[3]);
void fn_vibrate_init(fn_image *img);
void fn_inputmethod_init(fn_image *img);
void fn_alloc_init(void);
void *fn_alloc_lookup(const char *name);

// run.c
int fn_run(const char *game, int argc, char **argv);

// tls.c
void fn_tls_setup(const fn_image *img);
void *fn_tls_current(void);
int fn_tls_patch(fn_image *img, uint8_t *text, uintptr_t lo, uintptr_t hi);

// sound.c: the short sounds' unused buffers
void fn_sound_init(fn_image *img);

// private.c: the player's data (the key to factorio.com) in the app's own storage
#include <sys/stat.h>
void fn_private_init(void);
const char *fn_private_path(const char *p, char *buf);  // buf: PATH_MAX
int fn_p_openat(int dir, const char *p, int flags, ...);
int fn_p_stat(const char *p, struct stat *st);
int fn_p_lstat(const char *p, struct stat *st);
int fn_p_access(const char *p, int mode);
int fn_p_rename(const char *p, const char *to);
int fn_p_remove(const char *p);
int fn_p_unlink(const char *p);
int fn_p_truncate(const char *p, off_t n);
int fn_p_chmod(const char *p, mode_t m);
int fn_p_fchmodat(int dir, const char *p, mode_t m, int flags);
int fn_p_chown(const char *p, uid_t u, gid_t g);
int fn_p_utimensat(int dir, const char *p, const struct timespec t[2], int flags);

// update.c: the game's own update without the expansion's data
void fn_update_init(const char *program);
void fn_update_open(const char *path);  // before the game opens a file to read
int fn_update_trim(char *json, const char *const *gone, int n);

// achieve.c: the achievements the game would tell Steam
void fn_achieve_init(fn_image *img);
void *fn_achieve_context(void);
int fn_achieve_flush(void);
void fn_achieve_leave(void);  // Android
uintptr_t fn_achieve_alone(fn_image *img, const char *name);
int fn_game_redirect(const char *name, void *to, void **orig);  // hook.c
uint64_t fn_world_ticks(void);  // quickbar.c

// steam.c: the game from Steam, without Steam
uint64_t fn_steam_none(void);
int fn_steam_init_api(const char *versions, char *err);
void *fn_steam_context(void **data);
void fn_steam_patch(fn_image *img);

// shim.c
void *fn_shim_lookup(const char *name);
void *fn_bionic_lookup(const char *name);
void fn_shim_init(const fn_image *img);

// prof.c: CPU diagnostics (FN_PROF_*), and the game tick for its slow-tick log
void fn_prof_start(void);
void fn_prof_tick(void);
