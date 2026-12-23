#!/bin/sh
# Builds work/sdl3-build/libSDL3.so (the app's): third_party/SDL3 with patches/sdl3-*.patch, for Android 10 (android-29).
# A clean folder each time: CMake keeps what it once found out (a level, a missing NEON) in its cache.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
NDK=${NDK:-/root/android/sdk/ndk/29.0.14206865}
SRC="$ROOT/third_party/SDL3"
B="$ROOT/work/sdl3-build"
rm -rf "$B" && mkdir -p "$B/neon"  # built in its place: CMake writes the path down
# The NDK here is a wrapper around the system's clang: its own arm_neon.h does not match the compiler, CMake's check then
# turned NEON off without a word (all sound was mixed one number at a time until 0.466). The system clang's go first.
cp "$(clang -print-resource-dir)"/include/arm_*.h "$B/neon/"
cmake -G Ninja -S "$SRC" -B "$B" -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DCMAKE_BUILD_TYPE=Release \
  -DSDL_SHARED=ON -DSDL_STATIC=OFF -DSDL_TESTS=OFF -DSDL_TEST_LIBRARY=OFF -DSDL_OFFSCREEN=ON -DSDL_REVISION= \
  -DCMAKE_C_FLAGS="-I$B/neon" -DCMAKE_CXX_FLAGS="-I$B/neon" > "$B/cmake.log"
grep -q "SDL_DISABLE_NEON" "$B"/include-config-*/build_config/SDL_build_config.h &&
  ! grep -q "#undef SDL_DISABLE_NEON" "$B"/include-config-*/build_config/SDL_build_config.h && { echo "SDL without NEON: see $B"; exit 1; }
cmake --build "$B" --target SDL3-shared -j6 > "$B/build.log" || { tail -30 "$B/build.log"; exit 1; }
echo "built $B/libSDL3.so"
