#!/bin/sh
# Builds out/libsndcompress.so: the game sound shrinker (Ogg Vorbis encoded again, ×2 / ×5, fntex/sndcompress.c) for
# "Сжатие звука игры", with libvorbis 1.3.7 + libogg 1.3.5 (BSD-3, compiled in). The sources are downloaded once into
# work/ and checked by their SHA-256.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
NDK=${NDK:-/root/android/sdk/ndk/29.0.14206865}
API=${API:-29}
fetch() {  # fetch <dir under xiph releases> <name> <sha256>
  if [ ! -d "$ROOT/work/$2" ]; then
    mkdir -p "$ROOT/work"
    T="$ROOT/work/$2.tar.gz"
    [ -f "$T" ] || curl -fL -o "$T" "https://downloads.xiph.org/releases/$1/$2.tar.gz"
    echo "$3  $T" | sha256sum -c -
    tar -xzf "$T" -C "$ROOT/work"
  fi
}
fetch ogg libogg-1.3.5 0eb4b4b9420a0f51db142ba3f9c64b333f826532dc0f48c6410ae51f4799b664
fetch vorbis libvorbis-1.3.7 0e982409a9c3fc82ee06e08205b1355e5c6aa4c36bca58146ef399621b0ce5ab
OGG="$ROOT/work/libogg-1.3.5" VB="$ROOT/work/libvorbis-1.3.7"
GEN="$ROOT/work/sndcompress-gen/ogg"
mkdir -p "$GEN"
sed 's/@INCLUDE_INTTYPES_H@/1/;s/@INCLUDE_STDINT_H@/1/;s/@INCLUDE_SYS_TYPES_H@/1/;s/@SIZE16@/int16_t/;s/@USIZE16@/uint16_t/
s/@SIZE32@/int32_t/;s/@USIZE32@/uint32_t/;s/@SIZE64@/int64_t/;s/@USIZE64@/uint64_t/' \
  "$OGG/include/ogg/config_types.h.in" > "$GEN/config_types.h"
LIB=$(ls "$VB"/lib/*.c | grep -vE '/(barkmel|psytune|tone)\.c$')
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android$API-clang"
mkdir -p "$ROOT/out"
$CC -O2 -w -shared -fPIC -s -Wl,-z,max-page-size=16384 -I"$ROOT/work/sndcompress-gen" -I"$OGG/include" \
  -I"$VB/include" -I"$VB/lib" -o "$ROOT/out/libsndcompress.so" "$ROOT/fntex/sndcompress.c" \
  "$ROOT/fntex/sndcompress_jni.c" "$OGG/src/framing.c" "$OGG/src/bitwise.c" $LIB -lm
echo "built $ROOT/out/libsndcompress.so"
