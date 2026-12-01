#!/usr/bin/env bash
# Run on an emulator before a test build is published: the side-by-side build ("RedGrab test",
# app.redgrab.test) has to install and start, twice, without crashing. A build that doesn't is not published.
#
# Usage: test-smoke.sh <test.apk>
set -euo pipefail
APK="$1"
PKG=app.redgrab.test

start() { # start <seconds to wait> <what this is>
  adb logcat -c
  # The classes keep the app's own names; only the installed package differs.
  adb shell am start -W -S -n "$PKG/app.redgrab.MainActivity" > /dev/null
  sleep "$1"
  if adb logcat -d | grep -A3 "FATAL EXCEPTION" | grep -q "Process: $PKG"; then
    adb logcat -d | grep -A40 "FATAL EXCEPTION" | head -80
    echo "::error::$2 crashed on start"
    exit 1
  fi
  if ! adb shell pidof "$PKG" > /dev/null; then
    adb logcat -d | grep -E "RedGrab|AndroidRuntime|$PKG|ActivityManager.*(died|Killing|ANR|Force stopping)|lowmemorykiller|libc.*Fatal" | tail -120
    echo "::error::$2 is not running after it was started"
    exit 1
  fi
  echo "ok: $2 starts"
}

adb uninstall "$PKG" > /dev/null 2>&1 || true
# -g: permissions granted at install, so Android's "allow notifications?" dialog doesn't sit on top.
adb install -g "$APK" > /dev/null
echo "Installed: $(adb shell dumpsys package "$PKG" | grep -m1 versionName | tr -d ' \r')"
start 25 "the test build, first start"
start 15 "the test build, second start"
