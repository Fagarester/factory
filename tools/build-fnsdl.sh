#!/bin/sh
# Builds out/libfnsdl.so: SDL3 dynamic API entry + GL layer + Vulkan renderers (fnsdl/vk GL-on-Vulkan, fnsdl/nvk
# native; glslang from the NDK).
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
NDK=${NDK:-/root/android/sdk/ndk/29.0.14206865}
API=${API:-29}
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android$API-clang"
SDL="$ROOT/third_party/SDL3"
G="$NDK/sources/third_party/shaderc/third_party/glslang"
AT="$ROOT/third_party/libadrenotools"  # a custom Vulkan driver (Turnip) on Adreno: tools/build-adrenotools.sh
[ -f "$ROOT/work/adrenotools-build/libadrenotools.a" ] || "$ROOT/tools/build-adrenotools.sh"
O="$ROOT/work/obj"
mkdir -p "$ROOT/out" "$O"
[ -f "$ROOT/fnsdl/fngl_stubs.h" ] || "$ROOT/tools/gen-fngl-stubs.sh"
[ -f "$ROOT/work/glslang/libglslang.a" ] || "$ROOT/tools/build-glslang.sh"
OBJS=
for f in fnsdl.c frame.c background.c sound.c app.c ../common/fnlog.c fngl.c fngl_fast.c fngl_mem.c fngl_tex.c tex/etc2.c tex/direct.c tex/astc.c tex/astc_mips.c tex/astc_diag.c fn_upscale.c \
    fngl_prof.c fngl_prof.S vk/vk_core.c vk/vk_debug.c vk/vk_window.c nvk/nvk_main.c nvk/nvk_res.c nvk/nvk_draw.c nvk/nvk_pairs.c \
    nvk/nvk_gl.c nvk/nvk_thunk.S npu/npu.c ../third_party/volk/volk.c; do
  o="$O/$(echo "$f" | tr / _ | tr -d .).o"
  $CC -c -O2 -g -Wall -Wextra -Wno-unused-parameter -Wno-missing-field-initializers -fPIC -fvisibility=hidden -DVK_USE_PLATFORM_ANDROID_KHR -I"$SDL/include" -I"$SDL/src" -I"$AT/include" -I"$AT/lib/linkernsbypass" -I"$ROOT/third_party/qnn/include/QNN" -o "$o" "$ROOT/fnsdl/$f" &
  OBJS="$OBJS $o"
done
[ -f "$ROOT/work/astcenc/libastcenc.a" ] || "$ROOT/tools/build-astcenc.sh"
"${CC}++" -c -O2 -g -Wall -Wextra -fPIC -fvisibility=hidden -std=c++17 -I"$ROOT/work/astcenc" \
  -o "$O/astc_enc.o" "$ROOT/fnsdl/tex/astc_enc.cpp" &
"${CC}++" -c -O2 -g -Wall -Wextra -Wno-unused-parameter -Wno-missing-field-initializers -fPIC -fvisibility=hidden -std=c++17 -I"$G" -I"$ROOT/work/glslang/include" \
  -o "$O/vk_shader.o" "$ROOT/fnsdl/vk/vk_shader.cpp" &
wait
# --exclude-libs: nothing of the static libraries is exported (linkernsbypass's android_get_exported_namespace
# shadowed libdl's for the system libEGL -> crash in proot)
"${CC}++" -shared -Wl,-z,max-page-size=16384 -Wl,--no-undefined -Wl,--exclude-libs,ALL -o "$ROOT/out/libfnsdl.so" $OBJS "$O/vk_shader.o" "$O/astc_enc.o" \
  "$ROOT/work/glslang/libglslang.a" "$ROOT/work/astcenc/libastcenc.a" "$ROOT/work/adrenotools-build/libadrenotools.a" \
  "$ROOT/work/adrenotools-build/lib/linkernsbypass/liblinkernsbypass.a" -static-libstdc++ -ldl -lGLESv3 -lz -lnativewindow
echo "built $ROOT/out/libfnsdl.so"
