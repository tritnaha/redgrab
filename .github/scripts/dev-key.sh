#!/usr/bin/env bash
# Prints the key dev builds are encrypted with: 64 hex digits, worked out from the signing key file.
# Nothing new has to be kept secret for it: whoever has the signing key can make any build anyway.
# The same value is built into the dev app (DEV_KEY, see app/build.gradle.kts), so it can open its updates.
#
# Usage: dev-key.sh <keystore>
set -euo pipefail
{ printf 'redgrab dev download v1\n'; cat "$1"; } | sha256sum | cut -d' ' -f1
