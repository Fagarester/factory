#!/bin/sh
# Builds the native libraries and the APK: out/FNative-<versionName>.apk
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
"$ROOT/tools/build-loader.sh"
[ -f "$ROOT/out/libmain_hook.so" ] || "$ROOT/tools/build-adrenotools.sh"  # a custom Vulkan driver on Adreno
"$ROOT/tools/build-fnsdl.sh"
"$ROOT/tools/build-xz.sh"
"$ROOT/tools/build-opus.sh"
"$ROOT/tools/build-texcompress.sh"
"$ROOT/tools/build-sndcompress.sh"
"$ROOT/tools/build-lua.sh"
ninja -C "$ROOT/work/sdl3-build" >/dev/null
VAL=$("$ROOT/tools/get-vk-validation.sh")  # the Vulkan validation layer (test screen, off unless chosen)
J="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
rm -rf "$J" && mkdir -p "$J"
cp "$VAL" "$J/"
cp "$ROOT/out/libmain_hook.so" "$ROOT/out/libhook_impl.so" "$ROOT/out/libfile_redirect_hook.so" "$ROOT/out/libgsl_alloc_hook.so" "$J/"  # libadrenotools' hooks
cp "$ROOT/out/libfnative.so" "$ROOT/out/libfnsdl.so" "$ROOT/out/libfnxz.so" "$ROOT/out/libfnopus.so" "$ROOT/out/libtexcompress.so" "$ROOT/out/libsndcompress.so" "$ROOT/out/libfnlua.so" "$ROOT/work/sdl3-build/libSDL3.so" "$J/"
# the NPU's library and the network of the frame generator (third_party/qnn is Qualcomm's own, not in the repository)
# NPU=68 (69, 73, 75, 79, 81): only that version's, a third less to download; NPU=none: without; else all of them
Q="$ROOT/third_party/qnn/lib"
if [ -d "$Q" ] && [ "$NPU" != none ]; then
  if [ -n "$NPU" ]; then cp "$Q/libQnnHtp.so" "$Q/libQnnHtpV${NPU}Skel.so" "$Q/libQnnHtpV${NPU}Stub.so" "$Q/libfnnet${NPU}m"*.so "$J/"
  else cp "$Q/"*.so "$J/"; fi
fi
L="$ROOT/android/app/src/main/assets/qualcomm"  # its licence and notices go where its library goes
rm -rf "$L"
if [ -f "$J/libQnnHtp.so" ]; then mkdir -p "$L" && cp "$ROOT/third_party/qnn/LICENSE.pdf" "$ROOT/third_party/qnn/NOTICE.txt" "$L/"; fi
cd "$ROOT/android"
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 ANDROID_HOME=/root/android/sdk
./gradlew --no-daemon --offline -Pandroid.aapt2FromMavenOverride=/root/builds/aapt2-qemu/aapt2 :app:assembleDebug
V=$(sed -n "s/.*versionName '\(.*\)'.*/\1/p" app/build.gradle)
[ -n "$NPU" ] && [ "$NPU" != none ] && V="$V-V$NPU"
cp app/build/outputs/apk/debug/app-debug.apk "$ROOT/out/FNative-$V.apk"
echo "APK: $ROOT/out/FNative-$V.apk"
