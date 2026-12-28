#!/bin/sh
# The files of a release: one APK for each version of the NPU, FNative-<versionName>-V79.apk, and one for all other phones,
# FNative-<versionName>.apk (android/.../Updates.java, pick). Into out/release, with their SHA-256.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
R="$ROOT/out/release"
rm -rf "$R" && mkdir -p "$R"
V=$(sed -n "s/.*versionName '\(.*\)'.*/\1/p" "$ROOT/android/app/build.gradle")
for n in 68 69 73 75 79 81 none; do
  rm -f "$ROOT/android/app/build/outputs/apk/debug/app-debug.apk"  # packed anew: no holes of the one before
  NPU=$n "$ROOT/tools/build-apk.sh"
  if [ $n = none ]; then cp "$ROOT/out/FNative-$V.apk" "$R/"; else cp "$ROOT/out/FNative-$V-V$n.apk" "$R/"; fi
done
cd "$R" && sha256sum *.apk > SHA256SUMS.txt && cat SHA256SUMS.txt
