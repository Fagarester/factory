#!/bin/sh
# The player's data in the app's own storage (loader/private.c), on this machine
set -e
D=$(cd "$(dirname "$0")" && pwd); O=${TMPDIR:-/tmp}/fn-private-test
gcc -Wall -D_GNU_SOURCE -o "$O" "$D/test.c" "$D/../../loader/private.c" "$D/../../common/fnlog.c"
"$O"
