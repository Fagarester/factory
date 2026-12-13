#!/bin/sh
# Host test of the profile controls' files (.fnp): the bundled profile (assets pads/profiles) and the test profile with
# a drawer, an own menu, a radial menu and a wheel (tests/pads/data).
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
J=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-arm64}/bin
# org.json for the host (work/test-libs: Maven Central, sha1 8566b2b0…; the Gradle cache may drop it)
JSON=$(ls "$ROOT"/work/test-libs/json-20180813.jar /root/.gradle/caches/modules-2/files-2.1/org.json/json/20180813/*/json-20180813.jar 2>/dev/null | head -1)
SDK=/root/android/sdk/platforms/android-36/android.jar
T=${TMPDIR:-/tmp}/fnpad-test
rm -rf "$T" && mkdir -p "$T/src/com/factorynative"
S="$ROOT/android/app/src/main/java/com/factorynative"
cp "$S/PadProfile.java" "$S/PadBinding.java" "$S/PadFormat.java" "$S/FactorioPad.java" "$ROOT/tests/pads/PadTest.java" "$T/src/com/factorynative/"
# Dirs only gives the folder (not used here)
printf 'package com.factorynative;\nfinal class Dirs { static java.io.File work(String n) { return new java.io.File(n); } }\n' > "$T/src/com/factorynative/Dirs.java"
printf 'package com.factorynative;\nfinal class Tr { static String t(String s) { return s; } }\n' > "$T/src/com/factorynative/Tr.java"
"$J/javac" -nowarn -encoding UTF-8 -cp "$JSON:$SDK" -d "$T/cls" "$T"/src/com/factorynative/*.java
# org.json before android.jar: the SDK's org.json is stubs
exec "$J/java" -cp "$T/cls:$JSON:$SDK" com.factorynative.PadTest "$ROOT/android/app/src/main/assets/pads/profiles" "$ROOT/tests/pads/data"
