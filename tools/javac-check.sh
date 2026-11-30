#!/bin/sh
# Quick Java compile check of the app (no APK): javac against android.jar and the R classes of the last Gradle build.
# Run tools/build-apk.sh (or Gradle's compileDebugJavaWithJavac) once first. Output: javac's messages; exit code javac's.
ROOT=$(cd "$(dirname "$0")/.." && pwd)
A="$ROOT/android/app"
G=/root/.gradle/caches/modules-2/files-2.1
CP="/root/android/sdk/platforms/android-36/android.jar:$A/build/intermediates/compile_r_class_jar/debug/generateDebugRFile/R.jar"
CP="$CP:$(ls $G/org.tukaani/xz/1.7/*/xz-1.7.jar):$(ls $G/com.google.zxing/core/3.5.3/*/core-3.5.3.jar)"
OUT=${JAVAC_OUT:-/tmp/fnr/javac}
rm -rf "$OUT" && mkdir -p "$OUT"
find "$A/src/main/java" "$A/build/generated/source/buildConfig/debug" -name '*.java' > "$OUT.list"
/usr/lib/jvm/java-17-openjdk-arm64/bin/javac -nowarn -Xmaxerrs 500 -encoding UTF-8 -source 17 -target 17 -cp "$CP" \
  -d "$OUT" @"$OUT.list"
