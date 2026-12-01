#!/usr/bin/env bash
# Opens a published dev build (see dev-encrypt.sh for the format) back into its APK, with the key in DEV_KEY.
# Used by the dev build's update test, which installs the build before the newest one.
#
# Usage: DEV_KEY=... dev-decrypt.sh <in.apk.enc> <out.apk>
set -euo pipefail
in="$1"; out="$2"
[ "$(head -c 4 "$in")" = "RGD1" ] || { echo "Not a dev build's file" >&2; exit 1; }
iv=$(head -c 20 "$in" | tail -c 16 | perl -e 'local $/; print unpack("H*", <STDIN>)')
tail -c +21 "$in" | openssl enc -d -aes-256-cbc -K "$DEV_KEY" -iv "$iv" > "$out"
unzip -tq "$out" > /dev/null || { echo "What came out is not an APK" >&2; exit 1; }
