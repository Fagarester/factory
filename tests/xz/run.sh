#!/bin/sh
# Host test of the native .xz decoder: HOST=1 tools/build-xz.sh first. Optional: a real .tar.xz to check against xz -dc.
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
J=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-arm64}/bin
T=${TMPDIR:-/tmp}/fnxz-test
rm -rf "$T" && mkdir -p "$T/src/com/factorynative"
cp "$ROOT/android/app/src/main/java/com/factorynative/NativeXz.java" "$ROOT/tests/xz/XzTest.java" "$T/src/com/factorynative/"
# Tr (the app's texts) as is: the test reads the Russian source texts
printf 'package com.factorynative;\nfinal class Tr { static String t(String s) { return s; } }\n' > "$T/src/com/factorynative/Tr.java"
"$J/javac" -nowarn -encoding UTF-8 -d "$T/cls" "$T"/src/com/factorynative/*.java
exec "$J/java" -Dfile.encoding=UTF-8 -Djava.library.path="$ROOT/work/xz-host" -cp "$T/cls" com.factorynative.XzTest "$@"
