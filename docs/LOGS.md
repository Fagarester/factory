# Logs (журналы)

All logs are off by default: nothing is written and nothing is slowed down. The test screen (hold the app icon →
"Тесты" → "Журналы") switches them on; every later start of the game uses the choice. Files go to the app's folder,
`Download/FactorioNative` (`BuildConfig.WORK_DIR`).

## Native logs: `fnative.log`

The loader and libfnsdl read `FN_LOG=<names>` (comma separated, `all` for every one); the launcher builds it from
the check boxes. A category that is off costs one test of a global bit (`common/fnlog.h`). Lines:
`<seconds since start> [category] text`. The file stops at 256 MB per library.

| Name | What it writes |
|---|---|
| core | loader: loading, hooks, settings of the start |
| game | the game's own stdout (many lines; `factorio-current.log` is written by the game anyway) |
| sdl | window, text input, background run, screenshots |
| audio | the game's audio devices, volume while the walkie-talkie talks |
| frame | once a second: FPS, mean and worst frame time, UPS, ADPF state |
| tex | texture formats, ETC2 inside the game, atlas cache |
| upscale | render scale and upscaler, live changes |
| gl | OpenGL ES: driver, extensions reported, missing functions (first call, with callers) |
| gldebug | OpenGL ES driver messages (KHR_debug), all but notifications |
| gltrace | buffers, copies, readbacks, draw statistics (heavy) |
| glprof | time in the GL driver per function, every 300 frames (wraps every GL call: slower) |
| vk | Vulkan start, failed VkResults by name, fallback to OpenGL ES, missing GL functions |
| vkdev | loader version, layers, instance and device extensions, driver, features, limits, memory heaps and types, queue families, format support |
| vkval | `VK_LAYER_KHRONOS_validation` (packed in the APK) and driver messages through `VK_EXT_debug_utils` (slower) |
| vkswap | surface capabilities, formats, present modes, swapchain, every acquire and present with its time |
| vkframe | once a second: draws, passes (loaded / cleared, why they ended), pipeline binds, descriptor writes, submits, uploads, GPU waits, fence waits, readbacks, acquire / present time, skipped draws |
| vkgpu | GPU time per frame from timestamp queries, GPU busy % |
| vkmem | host buffer chunks, images over 1 MB, descriptor pools; totals every 5 s |
| vkpipe | render passes, programs (compiled or from the SPIR-V cache, ms), pipelines (ms), pipeline cache |
| vktex | textures made and freed, samplers, mip generation, readbacks |
| vktrace | one whole frame every 10 s (passes, clears, draws with their textures) and texture uploads (heavy); `NVK_TRACE_AT=<s>`: one frame at that second instead |

## CPU profiler (loader/prof.c)

| Check box | File |
|---|---|
| Потоки | `threads.log`: CPU of each thread and core clocks every second |
| Где тратится ЦП | `prof.log`: SIGPROF samples by function every 5 s, slow game ticks; after 3 s without a game tick (a pause or a freeze) the stacks of all threads, sleeping ones too (SIGURG: SDL's threads block SIGPROF); `FN_PROF_STACKS_AT=<s>` dumps once at that second (a test) |
| Система | `sys.log`: memory, swap, pressure, temperatures, battery, GPU clock and load |

## App logs (AppLog)

| Check box | File |
|---|---|
| Жизнь приложения | `app.log`: game screen start / pause / resume, controls, input devices, keyboard, restarts |
| Причины выходов | `exits.log`: how earlier processes ended (Android 11+), ANRs with thread dumps |
| Сторож зависаний | `anr.log`: the UI thread's stack when it is stuck for 2 s |
| Журнал Android | `logcat.txt`: this app's logcat lines (GPU driver, ART, SDL), two files of 8 MB at most |

## ASTC atlas cache diagnosis

`FN_ASTC_DIAG=<dir>` (libfnsdl tex/astc.c; a diagnostic build with `AstcDiag.ON` sets it itself): every ASTC block
given to the GPU is also kept in `<dir>/astc-spool.bin`; the atlas cache readback is checked against it block by
block (OpenGL ES: three other reads tried), differing blocks are logged in `<dir>/astc-diag.txt` and the right ones
cached. At each "idle" line (atlas work done) every level of every atlas, the mips too, is read back from the GPU
and compared with this start's uploads; the first start also writes `astc-spool.idx`. `FN_ASTC_DIAG_SPOOL=2` (the
start from the cache): its own spool in `astc-spool2.bin`, and the GPU levels compared with the first start's too
(atlases matched by creation order). `FN_ASTC_DIAG_SPOOL=0`: no spool, only the "idle" lines.

## proot

`FN_LOG=... tools/proot-run.sh <seconds> [game args]` writes the same lines to stderr.
`VKVAL=1 FN_LOG=vkval` adds the Khronos validation layer there, synchronization too (tools/vkval-shim.c).

Test switches of the Vulkan renderer: `NVK_HOIST=0` (no pass put before the scene's), `NVK_TEST_LOST=<s>` (the GPU as if
lost at that second), `NVK_TRACE_AT=<s>` (one frame's passes, with the reason a pass was not put before). A lost GPU
leaves `<FN_PROF_DIR>/vk-lost.txt`. `FN_ASTC_MIPS=0`: no mipmap cache (atlas-mips.dat).
OpenGL ES: `FN_GL_FAST=0` (nothing left out, depth attached; a mask of parts, fngl_fast.c), `FN_GL_AB=<mask>` (these parts on
and off in turn; category "frame" gets the cost of both).
