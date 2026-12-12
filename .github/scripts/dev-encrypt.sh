#!/usr/bin/env bash
# Encrypts a dev build for publishing on the public repository, in the format the dev app opens
# (app/src/main/java/app/redgrab/DevFile.kt): "RGD1", 16 random bytes, then the APK under AES-256-CBC.
# The key is taken from DEV_KEY (64 hex digits, from dev-key.sh). The result is checked by opening it again.
#
# Usage: DEV_KEY=... dev-encrypt.sh <in.apk> <out.apk.enc>
set -euo pipefail
in="$1"; out="$2"
case "${DEV_KEY:-}" in *[!0-9a-f]*|"") echo "DEV_KEY isn't 64 hex digits" >&2; exit 1;; esac
[ ${#DEV_KEY} -eq 64 ] || { echo "DEV_KEY isn't 64 hex digits" >&2; exit 1; }
iv=$(openssl rand -hex 16)
mkdir -p "$(dirname "$out")"
{ printf 'RGD1'; perl -e 'print pack("H*", $ARGV[0])' "$iv"; openssl enc -aes-256-cbc -K "$DEV_KEY" -iv "$iv" -in "$in"; } > "$out"
# Back again, and the same as what went in; and not something an installer would take.
tail -c +21 "$out" | openssl enc -d -aes-256-cbc -K "$DEV_KEY" -iv "$iv" | cmp -s - "$in" || { echo "The encrypted file doesn't open back into the APK" >&2; exit 1; }
[ "$(head -c 4 "$out")" = "RGD1" ] || { echo "The encrypted file has the wrong start" >&2; exit 1; }
echo "Encrypted: $(basename "$out"), $(stat -c %s "$out") bytes"
