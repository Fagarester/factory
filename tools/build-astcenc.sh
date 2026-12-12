#!/bin/sh
# Builds work/astcenc/libastcenc.a: ARM's ASTC encoder 5.7.1 (Apache 2.0) for the "texture compression" setting
# (fnsdl/tex/astc_enc.cpp). Source: work/astc-encoder-5.7.1, git clone --depth 1 --branch 5.7.1
# https://github.com/ARM-software/astc-encoder (commit 0affb51aaf0e0de3a8b038fa32487d59754a1eed).
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
NDK=${NDK:-/root/android/sdk/ndk/29.0.14206865}
API=${API:-29}
CXX="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android$API-clang++"
AR="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar"
S="$ROOT/work/astc-encoder-5.7.1/Source"
O="$ROOT/work/astcenc"
[ -f "$S/astcenc.h" ] || { echo "no $S: clone astc-encoder 5.7.1 there (see above)"; exit 1; }
mkdir -p "$O/obj" "$O/neon"
# The NDK's clang here is a wrapper around the system LLVM 21 with the NDK's resource headers: its arm_neon.h does not
# match the compiler's builtins ("incompatible constant for this __builtin_neon function"). The system clang's own
# arm_*.h go first (only those: the whole resource dir breaks libc++'s <stddef.h>).
cp "$(clang -print-resource-dir)"/include/arm_*.h "$O/neon/"
OBJS=
for f in "$S"/astcenc_*.cpp; do
  o="$O/obj/$(basename "$f" .cpp).o"
  "$CXX" -I"$O/neon" -c -O3 -fPIC -fvisibility=hidden -std=c++17 -DASTCENC_NEON=1 -DASTCENC_SSE=0 -DASTCENC_AVX=0 \
    -DASTCENC_POPCNT=0 -DASTCENC_F16C=0 -DASTCENC_SVE=0 -o "$o" "$f" &
  OBJS="$OBJS $o"
done
wait
rm -f "$O/libastcenc.a"
"$AR" rcs "$O/libastcenc.a" $OBJS
cp "$S/astcenc.h" "$O/astcenc.h"
echo "built $O/libastcenc.a"
