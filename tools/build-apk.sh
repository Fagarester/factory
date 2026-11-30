#!/bin/sh
# Builds the native libraries and the APK: out/FNative-<versionName>.apk
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
"$ROOT/tools/build-loader.sh"
"$ROOT/tools/build-fnsdl.sh"
"$ROOT/tools/build-xz.sh"
"$ROOT/tools/build-opus.sh"
"$ROOT/tools/build-texcompress.sh"
"$ROOT/tools/build-lua.sh"
ninja -C "$ROOT/work/sdl3-build" >/dev/null
VAL=$("$ROOT/tools/get-vk-validation.sh")  # the Vulkan validation layer (test screen, off unless chosen)
J="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
rm -rf "$J" && mkdir -p "$J"
cp "$VAL" "$J/"
cp "$ROOT/out/libfnative.so" "$ROOT/out/libfnsdl.so" "$ROOT/out/libfnxz.so" "$ROOT/out/libfnopus.so" "$ROOT/out/libtexcompress.so" "$ROOT/out/libfnlua.so" "$ROOT/work/sdl3-build/libSDL3.so" "$J/"
cd "$ROOT/android"
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 ANDROID_HOME=/root/android/sdk
./gradlew --no-daemon --offline -Pandroid.aapt2FromMavenOverride=/root/builds/aapt2-qemu/aapt2 :app:assembleDebug
V=$(sed -n "s/.*versionName '\(.*\)'.*/\1/p" app/build.gradle)
cp app/build/outputs/apk/debug/app-debug.apk "$ROOT/out/FNative-$V.apk"
echo "APK: $ROOT/out/FNative-$V.apk"
