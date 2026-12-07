// A crash report of our own: the game's crash handler (CrashHandler.cpp) starts its symbolized stack trace and the
// process dies before it is written (factorio-current.log ends at "Generating symbolized stacktrace"). The game's
// handler for SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT comes through the shim's sigaction: ours goes in its place,
// writes crash.txt (beside the loader's log, the work folder) — the signal, the thread, the registers and the
// frame-pointer chain as game offsets with the game's symbol (a library's: its name) — and then calls the game's. Only async-signal-safe
// calls (open, write, no allocation).
#define _GNU_SOURCE
#include "fn.h"

#include <dlfcn.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <sys/syscall.h>
#include <ucontext.h>
#include <unistd.h>

static char path[512];
static void *game_handler[32];  // the game's sa_sigaction per signal (0: none)

static void on_crash(int sig, siginfo_t *si, void *uc_);

// The report's file; ours is the handler until the game sets its own (then ours goes first, fn_crash_wrap).
void fn_crash_path(const char *p) {
  snprintf(path, sizeof path, "%s", p);
  static const int sigs[] = {SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT};
  for (int i = 0; i < 5; i++) {
    struct sigaction a;
    memset(&a, 0, sizeof a);
    a.sa_sigaction = on_crash;
    a.sa_flags = SA_SIGINFO;
    sigaction(sigs[i], &a, NULL);
  }
}

static int fd = -1;
static char buf[256];
static int used;

static void flush(void) {
  if (used > 0 && fd >= 0) (void)!write(fd, buf, used);
  used = 0;
}

static void put(const char *s) {
  while (*s) {
    if (used == sizeof buf) flush();
    buf[used++] = *s++;
  }
}

static void hex(uint64_t v) {
  char t[19] = "0x";
  int n = 2;
  for (int sh = 60; sh >= 0; sh -= 4) {
    int d = (v >> sh) & 15;
    if (d || n > 2 || sh == 0) t[n++] = "0123456789abcdef"[d];
  }
  t[n] = 0;
  put(t);
}

static void dec(long v) {
  char t[24];
  int n = 23;
  t[n] = 0;
  int neg = v < 0;
  unsigned long u = neg ? -(unsigned long)v : (unsigned long)v;
  do t[--n] = '0' + u % 10; while (u /= 10);
  if (neg) t[--n] = '-';
  put(t + n);
}

// An address: in the game, "game+0xOFF symbol+0xN"; else as is.
static void where(uint64_t a) {
  hex(a);
  uintptr_t base = (uintptr_t)fn_img.base;
  if (base && a >= base && a < base + fn_img.span) {
    put(" game+");
    hex(a - base);
    const Elf64_Sym *s = fn_symbol_at(&fn_img, a);
    if (s && fn_img.strtab) {
      put(" ");
      put(fn_img.strtab + s->st_name);
      put("+");
      hex(a - base - s->st_value);
    }
  } else {
    Dl_info d;  // a library's (the GPU driver, SDL, the app's): its name and the offset in it
    if (a && dladdr((void *)(uintptr_t)a, &d) && d.dli_fname) {
      put(" ");
      put(d.dli_fname);
      put("+");
      hex(a - (uintptr_t)d.dli_fbase);
      if (d.dli_sname) {
        put(" ");
        put(d.dli_sname);
      }
    }
  }
  put("\n");
}

static void on_crash(int sig, siginfo_t *si, void *uc_) {
  void *next = sig > 0 && sig < 32 ? game_handler[sig] : NULL;
  if (path[0]) fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
  if (fd >= 0) {
    ucontext_t *uc = uc_;
    mcontext_t *m = &uc->uc_mcontext;
    put("FNative crash: signal ");
    dec(sig);
    put(", code ");
    dec(si ? si->si_code : 0);
    put(", address ");
    hex(si ? (uint64_t)(uintptr_t)si->si_addr : 0);
    put("\nthread ");
    dec((long)syscall(SYS_gettid));
    char comm[32] = {0}, p[64];
    snprintf(p, sizeof p, "/proc/self/task/%ld/comm", (long)syscall(SYS_gettid));
    int c = open(p, O_RDONLY | O_CLOEXEC);
    if (c >= 0) {
      long n = read(c, comm, sizeof comm - 1);
      close(c);
      if (n > 0 && comm[n - 1] == '\n') comm[n - 1] = 0;
      put(" ");
      put(comm);
    }
    put(", game at ");
    hex((uint64_t)(uintptr_t)fn_img.base);
    put("\npc ");
    where(m->pc);
    put("lr ");
    where(m->regs[30]);
    for (int i = 0; i < 30; i++) {
      put("x");
      dec(i);
      put(i < 10 ? "  " : " ");
      hex(m->regs[i]);
      put(i % 4 == 3 ? "\n" : "  ");
    }
    put("\nsp ");
    hex(m->sp);
    put("\nframes:\n");
    // the frame records (x29: the caller's x29, then the return address), up the stack only
    uint64_t fp = m->regs[29], lo = m->sp;
    for (int i = 0; i < 48 && fp && !(fp & 15) && fp >= lo && fp - lo < (8u << 20); i++) {
      uint64_t up = ((uint64_t *)(uintptr_t)fp)[0], ret = ((uint64_t *)(uintptr_t)fp)[1];
      put("  ");
      where(ret);
      if (up <= fp) break;
      lo = fp;
      fp = up;
    }
    flush();
    close(fd);
    fd = -1;
  }
  if (next) {
    ((void (*)(int, siginfo_t *, void *))next)(sig, si, uc_);
  } else {
    signal(sig, SIG_DFL);
    raise(sig);
  }
}

// From the shim's sigaction: the handler to install for the game's one (h), keeping the game's for after the report.
void *fn_crash_wrap(int sig, void *h) {
  if (!path[0] || sig <= 0 || sig >= 32) return h;
  if (sig != SIGSEGV && sig != SIGBUS && sig != SIGILL && sig != SIGFPE && sig != SIGABRT) return h;
  if (h == (void *)SIG_DFL || h == (void *)SIG_IGN) {
    game_handler[sig] = NULL;
    return h;
  }
  game_handler[sig] = h;
  return (void *)on_crash;
}

// The game's handler in place of ours (its sigaction's old value).
void *fn_crash_unwrap(int sig, void *h) {
  if (h == (void *)on_crash && sig > 0 && sig < 32) return game_handler[sig];
  return h;
}
