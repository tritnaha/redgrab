#!/usr/bin/env bash
# Runs the on-device tests (app/src/androidTest) on the emulator from the APKs the build job made.
#
# Installed with -g so every permission is granted: without it the first start leaves Android's
# "allow notifications?" dialog on top of the app, and each test waits minutes for a screen that
# never shows (that is what made this step run into its time limit before).
set -uo pipefail
PKG=app.redgrab
APP=app/build/outputs/apk/debug/app-debug.apk
TESTS=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

adb uninstall "$PKG" > /dev/null 2>&1 || true
adb uninstall "$PKG.test" > /dev/null 2>&1 || true
adb install -g "$APP" > /dev/null
adb install -g "$TESTS" > /dev/null
# A freshly booted emulator is still busy for a while: a test process started into that can be killed,
# and the system can put "... isn't responding" dialogs over the app. Wait for the home screen, keep
# such dialogs away, and start from a clear screen.
adb shell settings put global hide_error_dialogs 1 > /dev/null 2>&1 || true
adb shell wm dismiss-keyguard > /dev/null 2>&1 || true
for i in $(seq 1 30); do
  adb shell dumpsys activity activities 2> /dev/null | grep -qE "(mResumedActivity|topResumedActivity|ResumedActivity).*(auncher|home)" && break
  sleep 3
done
adb shell input keyevent KEYCODE_HOME > /dev/null 2>&1 || true
sleep 10
echo "In front before the tests: $(adb shell dumpsys activity activities 2> /dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity' | tr -d '\r')"

# Only some tests, by their names in ScreenshotsTest with commas between (the workflow's "only"): names and nothing else go on to the device.
case "${ONLY_TEST:-}" in *[!A-Za-z0-9,]*) echo "::error::Not a test's name"; exit 1 ;; esac
ONLY_CLASS=$(echo "${ONLY_TEST:-}" | tr ',' '\n' | sed -n 's/^\(..*\)$/app.redgrab.ScreenshotsTest#\1/p' | paste -sd, -)

# All of them: this emulator takes its half (the workflow's "part", 0 or 1).
HALF=""
if [ -z "$ONLY_CLASS" ]; then case "${PART:-}" in 0|1) HALF="-e numShards 2 -e shardIndex $PART" ;; esac; fi

# The picture check's own file, where the job has fetched it (release.yml): handed to the tests that run the real one, which skip themselves without.
LOOK=""
if [ -s look/look-picture-2.onnx ]; then
  adb push look/look-picture-2.onnx /data/local/tmp/look-picture-2.onnx > /dev/null && LOOK="-e lookPicture /data/local/tmp/look-picture-2.onnx"
fi
echo "The picture check's file: ${LOOK:-not here, its tests are skipped}"

run() {
  # Room for everything the run writes: with the standard size the first tests' notes were gone by the end (2026-12).
  adb logcat -G 16M > /dev/null 2>&1 || true
  adb logcat -c
  adb logcat -b crash -c > /dev/null 2>&1 || true
  # LIVE_RENEWAL=1: the one look at the real site (RenewalLookTest) runs too; it notes counts and nothing else.
  adb shell am instrument -w ${LIVE_RENEWAL:+-e liveRenewal 1} ${ONLY_CLASS:+-e class "$ONLY_CLASS"} $HALF $LOOK "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee instrument.log
  # What the tests noted on the way (sizes and counts, such as the previews made from real 4chan files).
  adb logcat -d -s RedGrabTest:I 2> /dev/null | grep "RedGrabTest" | sed 's/^.*RedGrabTest: /Noted: /' | tail -80 || true
  grep -q "^OK (" instrument.log
}
why() {
  echo "--- crashes"
  adb logcat -d -b crash | tail -80
  echo "--- the system on this app"
  adb logcat -d | grep -E "AndroidRuntime|TestRunner|ActivityManager.*($PKG|Process .* has died|Killing)|lowmemorykiller|am_crash|$PKG.*(died|crash)" | tail -60
}

# The pictures the tests took (the README's screenshots), fetched whether the tests passed or not.
shots() {
  rm -rf shots && mkdir -p shots
  adb exec-out run-as "$PKG" sh -c "cd /sdcard/Android/data/$PKG/files 2>/dev/null && tar cf - shots" 2> /dev/null | tar xf - 2> /dev/null || true
  if [ -z "$(ls shots 2> /dev/null)" ]; then adb root > /dev/null 2>&1; sleep 3; adb pull "/sdcard/Android/data/$PKG/files/shots" . > /dev/null 2>&1 || true; fi
  echo "Screenshots fetched: $(ls shots 2> /dev/null | tr '\n' ' ')"
}

if run; then shots; exit 0; fi
why
# The process going away before a single test ran is the emulator, not the tests: once more.
if grep -q "Process crashed" instrument.log && ! grep -q "^Tests run\|^Time:" instrument.log; then
  echo "The test process ended before any test ran; trying once more."
  sleep 20
  if run; then shots; exit 0; fi
  why
fi
shots
echo "::error::On-device tests failed"
exit 1
