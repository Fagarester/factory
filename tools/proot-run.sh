#!/bin/sh
# Offscreen game run in proot (GLES or nvk): proot-run.sh <seconds> [game args...]
# The loader and its libraries run from copies under the Termux cache: in proot a program under /root sees no Vulkan
# device (docs/learning/build.md, graphics.md). Environment: FN_RENDERER (gles|nvk, default gles), FN_OFFSCREEN_SIZE (default 1600x720),
# FNR_DIR (test folder: config.ini, write data; default /tmp/fnr), GAME (factorio binary), and any FN_* switch.
T=${1:?seconds}
shift
ROOT=$(cd "$(dirname "$0")/.." && pwd)
D=${FNR_DIR:-/tmp/fnr}
B=/data/data/com.termux/cache/fn-run
GAME=${GAME:-/root/factorio-test/game/bin/arm64/factorio}
mkdir -p "$B" "$D/write"
# a new file each time: writing over a library that another run has mapped kills that run (SIGBUS)
cp --remove-destination "$ROOT/out/fnative" "$ROOT/out/libfnsdl.so" "$ROOT/work/sdl3-host/libSDL3.so.0" "$B/"
[ -f "$D/config.ini" ] || printf '; version=13\n[path]\nread-data=%s\nwrite-data=%s\n\n[graphics]\ncache-sprite-atlas=false\n' \
  "$(dirname "$(dirname "$(dirname "$GAME")")")/data" "$D/write" > "$D/config.ini"
export SDL3_DYNAMIC_API=$B/libfnsdl.so FN_SDL_LIBRARY=$B/libSDL3.so.0
export SDL_VIDEO_DRIVER=offscreen SDL_EGL_LIBRARY=libEGL.so SDL_OPENGL_LIBRARY=libGLESv2.so
export FN_OFFSCREEN_SIZE=${FN_OFFSCREEN_SIZE:-1600x720} FN_RENDERER=${FN_RENDERER:-gles}
if [ -n "$VKVAL" ]; then  # VKVAL=1 FN_LOG=vkval: the Khronos validation layer, synchronization too (tools/vkval-shim.c)
  V="$B/vkval"; mkdir -p "$V"
  export VKVAL_LAYER=$V/libVkLayer_khronos_validation.so
  [ -f "$VKVAL_LAYER" ] || cp "$(sh "$ROOT/tools/get-vk-validation.sh")" "$VKVAL_LAYER"
  "${NDK:-/root/android/sdk/ndk/29.0.14206865}/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang" \
    -O2 -Wall -shared -fPIC -fvisibility=hidden -Wl,-soname,libvkval-shim.so -I"$ROOT/third_party/SDL3/src/video/khronos" \
    -o "$V/libvulkan.so" "$ROOT/tools/vkval-shim.c" -ldl
  export LD_LIBRARY_PATH=$V${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}
fi
exec timeout -s INT "$T" "$B/fnative" "$GAME" -c "$D/config.ini" --disable-audio "$@"
