#!/usr/bin/env bash
# Copies Mekha Next's database (with its WAL) off a connected device, so checks run against the real data.
# Usage: phone-db.sh <out dir> [device UDID]   then: sqlite3 "<out dir>/mekha.db" ...
set -euo pipefail
OUT=${1:?out dir}
DEVICE=${2:-$(xcrun devicectl list devices 2>/dev/null | awk '/physical/ && $0 !~ /unavailable/ { for (i = 1; i <= NF; i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) { print $i; exit } }')}
mkdir -p "$OUT"
rm -f "$OUT/mekha.db" "$OUT/mekha.db-wal" "$OUT/mekha.db-shm"
for f in mekha.db mekha.db-wal mekha.db-shm; do
  xcrun devicectl device copy from --device "$DEVICE" --domain-type appDataContainer --domain-identifier com.pos.mekha.dev \
    --source "Library/Application Support/$f" --destination "$OUT/$f" >/dev/null 2>&1 || true
done
[ -s "$OUT/mekha.db" ] || { echo "phone-db.sh: no database copied; is the phone unlocked and Mekha Next installed?" >&2; exit 1; }
echo "$OUT/mekha.db"
