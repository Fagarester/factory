// fn_catf: snprintf at buf + k that never runs past the buffer. `k += snprintf(buf + k, size - k, ...)` goes past
// size once a piece is cut (snprintf returns the length it wanted), and the next call then gets size - k wrapped
// around to a huge size: a write out of the buffer (long lists of Vulkan extensions, formats, threads).
#pragma once
#include <stdarg.h>
#include <stddef.h>
#include <stdio.h>

__attribute__((format(printf, 4, 5))) static inline size_t fn_catf(char *buf, size_t size, size_t k, const char *fmt,
                                                                    ...) {
  if (!size || k >= size - 1) return size ? size - 1 : 0;  // full: the rest is dropped
  va_list ap;
  va_start(ap, fmt);
  int n = vsnprintf(buf + k, size - k, fmt, ap);
  va_end(ap);
  if (n < 0) return k;
  return k + (size_t)n < size - 1 ? k + (size_t)n : size - 1;
}
