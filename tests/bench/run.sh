#!/bin/sh
# The first start's GPU test scene as pictures: run.sh <out folder> [second...]  (GAME: the game's folder, SIZE: "w h")
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:?out folder}
shift
J="$ROOT/android/app/src/main/java/com/factorynative"
mkdir -p "$OUT/classes"
javac -encoding UTF-8 -nowarn -d "$OUT/classes" "$J"/Bench[!mPS]*.java "$J/BenchScene.java" "$ROOT/tests/bench/BenchPreview.java"
[ $# -gt 0 ] || set -- 2 12 25 34 41 47
java -Djava.awt.headless=true -Xmx5g -cp "$OUT/classes" com.factorynative.BenchPreview \
  "${GAME:-/root/factorio-test/game}/data/base/graphics" "$OUT/scene-" ${SIZE:-2400 1080} "$@"
