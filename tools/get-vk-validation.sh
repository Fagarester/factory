#!/bin/sh
# Khronos Vulkan validation layer for Android (arm64), packed into the APK for the test screen's "Vulkan: слой
# проверки". Downloaded once into work/vk-validation (not in git) and checked by its SHA-256.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
V=1.4.363.1
D="$ROOT/work/vk-validation"
SO="$D/android-binaries-$V/arm64-v8a/libVkLayer_khronos_validation.so"
TAR_SHA=aa7fe1124e6f3514d3d5f355c168cf35f0ab833689e50516eb98ac60a8e1e208
SO_SHA=7d36b66e72fd11270fba96de10002256ba95c8408047a8167e636673c16760ae
if [ ! -f "$SO" ]; then
  mkdir -p "$D/dl"
  T="$D/dl/android-binaries-$V.tar.gz"
  [ -f "$T" ] || curl -sL -o "$T" "https://github.com/KhronosGroup/Vulkan-ValidationLayers/releases/download/vulkan-sdk-$V/android-binaries-$V.tar.gz"
  echo "$TAR_SHA  $T" | sha256sum -c - >/dev/null
  tar -xzf "$T" -C "$D" "android-binaries-$V/arm64-v8a/libVkLayer_khronos_validation.so"
fi
echo "$SO_SHA  $SO" | sha256sum -c - >/dev/null
echo "$SO"
