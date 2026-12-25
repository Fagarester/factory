#!/bin/sh
# The Steam part on a PC: run.sh (the saves' sync against a made-up cloud, the update), run.sh net (the download too, from Steam
# itself without an account: a small free depot). The libraries come from Gradle's cache (build the app once first).
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
J="$ROOT/android/app/src/main/java/com/factorynative"
G=/root/.gradle/caches/modules-2/files-2.1
O=$(mktemp -d)
CP=$(find $G/in.dragonbra $G/org.jetbrains.kotlin/kotlin-stdlib/2.2.21 $G/org.jetbrains.kotlinx $G/io.ktor $G/com.squareup.okio $G/com.google.protobuf \
  $G/org.bouncycastle/bcprov-jdk18on $G/org.tukaani $G/org.apache.commons $G/org.slf4j -name '*.jar' ! -name '*-sources.jar' | tr '\n' ':')
CP="$CP$(ls "$ROOT"/work/steam-probe/lib/okhttp*.jar "$ROOT"/work/steam-probe/lib/json.jar "$ROOT"/work/steam-probe/lib/zstd.jar | tr '\n' ':')"
B=/usr/lib/jvm/java-17-openjdk-arm64/bin
$B/javac -encoding UTF-8 -nowarn -cp "$CP" -d "$O" "$J/SteamLink.java" "$J/SteamDepot.java" "$J/SteamPieces.java" "$J/SteamFetch.java" "$J/NativeXz.java" "$J/SteamSaves.java" "$J/SteamCloudFiles.java" "$J/SteamUpdate.java" "$J/SteamAchievements.java" "$J/SteamQueue.java" "$J/GameFile.java" "$ROOT"/tests/steam/*.java
$B/java -Djava.library.path="$ROOT/work/xz-host" -cp "$O:$CP" com.factorynative.SavesTest
$B/java -Djava.library.path="$ROOT/work/xz-host" -cp "$O:$CP" com.factorynative.UpdateTest
$B/java -Djava.library.path="$ROOT/work/xz-host" -cp "$O:$CP" com.factorynative.AchievementsTest
$B/java -cp "$O:$CP" com.factorynative.FetchTest
[ "$1" != net ] || $B/java -Djava.library.path="$ROOT/work/xz-host" -cp "$O:$CP" com.factorynative.DepotTest "$O/depot" 1007 1006
