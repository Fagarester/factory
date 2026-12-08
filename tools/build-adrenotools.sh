#!/bin/sh
# Builds libadrenotools (third_party/libadrenotools, BSD-2-Clause: a custom Vulkan driver such as Turnip loaded in
# place of the system's on Adreno) for libfnsdl (static: work/adrenotools-build/libadrenotools.a and
# lib/linkernsbypass/liblinkernsbypass.a) and its hook libraries, which must sit in the app's nativeLibraryDir
# (copied to jniLibs by build-apk.sh): libmain_hook.so, libhook_impl.so, libfile_redirect_hook.so, libgsl_alloc_hook.so.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
NDK=${NDK:-/root/android/sdk/ndk/29.0.14206865}
API=${API:-29}
SRC="$ROOT/third_party/libadrenotools"
BUILD="$ROOT/work/adrenotools-build"
cmake -S "$SRC" -B "$BUILD" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-$API -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" >/dev/null
cmake --build "$BUILD" -j4 >/dev/null
mkdir -p "$ROOT/out"
for h in main_hook hook_impl file_redirect_hook gsl_alloc_hook; do cp "$BUILD/src/hook/lib$h.so" "$ROOT/out/"; done
echo "built $BUILD/libadrenotools.a and the hooks in out/"
