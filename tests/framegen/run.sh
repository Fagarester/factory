#!/bin/sh
# Frame generation without the game: run.sh [recordings of NVK_SPRITE_DUMP=file,tick,frames]
set -e
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
O=$(mktemp -d)
gcc -O1 -g -Wall -Wextra -fsanitize=undefined -fno-sanitize-recover=all -o "$O/pairs" "$ROOT/tests/framegen/pairs.c" "$ROOT/fnsdl/nvk/nvk_pairs.c" -lm -lpthread
"$O/pairs" "$@"
rm -r "$O"
