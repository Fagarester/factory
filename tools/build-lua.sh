#!/bin/sh
# Builds out/libfnlua.so: Lua 5.4.9 (MIT, built in statically) + the JNI bridge of the own controls (fnlua/lua_jni.c).
# The source is downloaded once into work/ and checked by its SHA-256 (www.lua.org/ftp).
# HOST=1: a glibc build for the host tests instead (work/lua-host/libfnlua.so).
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
NDK=${NDK:-/root/android/sdk/ndk/29.0.14206865}
API=${API:-29}
V=5.4.9
SHA=2335b6c582a52654f94612bf10d2f4672805d05329aa6568b1d8cd9e5c6fb8e6
SRC="$ROOT/work/lua-$V/src"
if [ ! -d "$SRC" ]; then
  mkdir -p "$ROOT/work"
  T="$ROOT/work/lua-$V.tar.gz"
  [ -f "$T" ] || curl -fL -o "$T" "https://www.lua.org/ftp/lua-$V.tar.gz"
  echo "$SHA  $T" | sha256sum -c -
  tar -xzf "$T" -C "$ROOT/work"
fi
# the library without the stand-alone interpreter and compiler; no io / os / package (the bridge does not open them)
LIB=$(ls "$SRC"/*.c | grep -v -e '/lua\.c$' -e '/luac\.c$')
if [ -n "$HOST" ]; then
  OUT="$ROOT/work/lua-host"
  mkdir -p "$OUT"
  JH=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-arm64}
  cc -O2 -Wall -shared -fPIC -DLUA_USE_LINUX -I"$SRC" -I"$JH/include" -I"$JH/include/linux" \
    -o "$OUT/libfnlua.so" "$ROOT/fnlua/lua_jni.c" $LIB -lm
  echo "built $OUT/libfnlua.so"
  exit 0
fi
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android$API-clang"
mkdir -p "$ROOT/out"
$CC -O2 -Wall -shared -fPIC -DLUA_USE_LINUX -Wl,-z,max-page-size=16384 -s -I"$SRC" \
  -o "$ROOT/out/libfnlua.so" "$ROOT/fnlua/lua_jni.c" $LIB -lm
echo "built $ROOT/out/libfnlua.so"
