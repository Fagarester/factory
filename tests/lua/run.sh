#!/bin/sh
# Host test of the own controls' Lua: tools/build-lua.sh with HOST=1 first.
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
J=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-arm64}/bin
T=${TMPDIR:-/tmp}/fnlua-test
rm -rf "$T" && mkdir -p "$T/src/com/factorynative"
cp "$ROOT/android/app/src/main/java/com/factorynative/Lua.java" "$ROOT/tests/lua/LuaTest.java" "$T/src/com/factorynative/"
"$J/javac" -encoding UTF-8 -d "$T/cls" "$T"/src/com/factorynative/*.java
exec "$J/java" -Dfile.encoding=UTF-8 -Djava.library.path="$ROOT/work/lua-host" -cp "$T/cls" com.factorynative.LuaTest
