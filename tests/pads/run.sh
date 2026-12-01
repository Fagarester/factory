#!/bin/sh
# Host test of the profile controls' files: PadProfile and PadBinding against the bundled profile (assets pads/profiles)
# and Factory's profile with a drawer and an own menu (tests/pads/data).
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
J=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-arm64}/bin
JSON=$(ls /root/.gradle/caches/modules-2/files-2.1/org.json/json/20180813/*/json-20180813.jar)
SDK=/root/android/sdk/platforms/android-36/android.jar
T=${TMPDIR:-/tmp}/fnpad-test
rm -rf "$T" && mkdir -p "$T/src/com/factorynative"
S="$ROOT/android/app/src/main/java/com/factorynative"
cp "$S/PadProfile.java" "$S/PadBinding.java" "$S/PadFormat.java" "$ROOT/tests/pads/PadTest.java" "$ROOT/tests/pads/ToFnp.java" "$T/src/com/factorynative/"
# Dirs only gives the folder (not used here)
printf 'package com.factorynative;\nfinal class Dirs { static java.io.File work(String n) { return new java.io.File(n); } }\n' > "$T/src/com/factorynative/Dirs.java"
"$J/javac" -nowarn -encoding UTF-8 -cp "$JSON:$SDK" -d "$T/cls" "$T"/src/com/factorynative/*.java
# org.json before android.jar: the SDK's org.json is stubs
if [ "$1" = "--to-fnp" ]; then exec "$J/java" -cp "$T/cls:$JSON:$SDK" com.factorynative.ToFnp "$2" "$3"; fi
exec "$J/java" -cp "$T/cls:$JSON:$SDK" com.factorynative.PadTest "$ROOT/android/app/src/main/assets/pads/profiles" "$ROOT/tests/pads/data"
