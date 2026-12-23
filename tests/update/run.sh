#!/bin/bash
# loader/update.c with the real thing: factorio.com's free server build, without the expansion's data, updated by its own
# --apply-update, against the whole one updated the same way. About 110 MB from factorio.com, kept in $W.
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd); W=${W:-/tmp/fn-update-test}; A=2.1.27 B=2.1.28; P=core_expansion-linux_headless-arm64-$A-$B-update.zip
mkdir -p "$W"; cd "$W"
[ -s hl.tar.xz ] || curl -fsSL -o hl.tar.xz "https://www.factorio.com/get-download/$A/headless/linux-arm64"
[ -s "$P" ] || curl -fsSL -o "$P" "$(curl -fsS "https://updater.factorio.com/get-download-link?package=core-linux_headless-arm64&from=$A&to=$B" | tr -d '[]"')"
rm -rf whole base; mkdir whole base
for d in whole base; do tar -xJf hl.tar.xz -C $d; cp "$P" $d/; done
rm -r base/factorio/data/{space-age,quality,elevated-rails}
for d in whole base; do "$ROOT/out/fnative" "$PWD/$d/factorio/bin/arm64/factorio" --apply-update "$PWD/$d/$P" > $d/log 2>&1 || { tail -5 $d/log; exit 1; }; done
grep -q "\"$B\"" base/factorio/data/base/info.json || { echo "not updated"; tail -5 base/log; exit 1; }
cmp "$P" "whole/$P"
cmp whole/factorio/bin/arm64/factorio base/factorio/bin/arm64/factorio
[ "$(diff -rq whole/factorio/data base/factorio/data | grep -vcE ': (space-age|quality|elevated-rails)$')" = 0 ]
echo "ALL OK ($A -> $B without the expansion's data, the same as the whole one)"
