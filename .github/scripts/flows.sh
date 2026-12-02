#!/usr/bin/env bash
# Drives the app by touch on the emulator with Maestro (https://maestro.dev), from the flows in .maestro/.
#
#   flows.sh <ui> release <apk> <package>   the file that is published, started from nothing
#   flows.sh <ui> library                   the debug build with the tests' sample library put in place first
#                                           (ScreenshotsTest.seedForFlows): grid, clip view, editor, crop
#
# <ui> is the set of flows: "app" for the app, "dev" for the dev build (their tabs differ).
#
# It reports, and can't hold a build up. Nothing Maestro records of the screen (pictures, what was on it) is
# printed or kept: only which flows passed and which step one stopped at. Its usage reports are switched off.
set -uo pipefail
MAESTRO_VERSION=2.12.1
ui=${1:?which flows: app or dev}
mode=${2:?release or library}
flows=".maestro/$ui/$mode"
if [ ! -d "$flows" ]; then echo "No flows in $flows"; exit 0; fi

export MAESTRO_CLI_NO_ANALYTICS=1
export MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true

# The CLI is taken from its release, by version, and checked against the checksum kept in this repository.
home="$HOME/.maestro-cli/$MAESTRO_VERSION"
if [ ! -x "$home/maestro/bin/maestro" ]; then
  mkdir -p "$home"
  if ! curl -fsSL --retry 3 -o "$home/maestro.zip" "https://github.com/mobile-dev-inc/maestro/releases/download/cli-$MAESTRO_VERSION/maestro.zip"; then
    echo "::warning::Maestro $MAESTRO_VERSION could not be downloaded: the flows were not run."; exit 0
  fi
  sum=$(sha256sum "$home/maestro.zip" | cut -d' ' -f1)
  want=$(grep -v '^#' .github/maestro.sha256 2> /dev/null | awk -v v="$MAESTRO_VERSION" '$2 == v { print $1 }' | head -1)
  if [ -n "$want" ] && [ "$want" != "$sum" ]; then
    echo "::error::Maestro $MAESTRO_VERSION isn't the file it was: its checksum is $sum, .github/maestro.sha256 says $want. The flows were not run."
    rm -rf "$home"; exit 1
  fi
  [ -n "$want" ] || echo "::warning::No checksum is kept for Maestro $MAESTRO_VERSION. To pin it, add this line to .github/maestro.sha256: $sum  $MAESTRO_VERSION"
  unzip -q "$home/maestro.zip" -d "$home" || { echo "::warning::The Maestro archive could not be unpacked: the flows were not run."; exit 0; }
fi
maestro="$home/maestro/bin/maestro"

adb shell settings put global hide_error_dialogs 1 > /dev/null 2>&1 || true
adb shell input keyevent KEYCODE_HOME > /dev/null 2>&1 || true

args=()
if [ "$mode" = release ]; then
  apk=${3:?the APK}; pkg=${4:?its package}
  # A first install, not an update of a copy an earlier step left: after an update the app shows what is new before
  # anything else. Granted everything, as the other emulator steps do: Android's own "allow notifications?" isn't part of the app.
  adb uninstall "$pkg" > /dev/null 2>&1 || true
  adb install -g "$apk" > /dev/null || { echo "::error::The APK could not be installed for the flows"; exit 1; }
  args=(-e "APP_ID=$pkg")
else
  pkg=app.redgrab
  adb uninstall "$pkg" > /dev/null 2>&1 || true
  adb uninstall "$pkg.test" > /dev/null 2>&1 || true
  adb install -g app/build/outputs/apk/debug/app-debug.apk > /dev/null || { echo "::error::The debug build could not be installed for the flows"; exit 1; }
  adb install -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk > /dev/null || { echo "::error::The tests could not be installed for the flows"; exit 1; }
  # The sample library, put in place and kept: what the flows find when they start the app.
  if ! adb shell am instrument -w -e flows 1 -e class app.redgrab.ScreenshotsTest#seedForFlows "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee seed.log | grep -q "^OK (1 test)"; then
    grep -E "Error|Exception|FAILURES|Process crashed" seed.log | head -10
    echo "::error::The sample library could not be put in place: the flows were not run"; exit 1
  fi
fi

report="flows-$ui-$mode.xml"
rm -f "$report"
# The run's own words (which flow, which step) are shown. Its folder of pictures and screen contents is thrown away.
out=$(mktemp -d)
timeout 20m "$maestro" test "${args[@]}" --format junit --output "$report" --debug-output "$out" "$flows" 2>&1 | grep -v -E "^\s*$" | cut -c1-300 | tail -80
code=${PIPESTATUS[0]}
# Errors of Maestro itself (not of a step) are in its own log.
find "$out" -name "maestro.log" 2> /dev/null | head -1 | xargs -r grep -h -E "\[ *ERROR\]" 2> /dev/null | grep -v -i "hierarchy" | cut -c1-300 | head -8 | sed 's/^/Maestro: /'
rm -rf "$out"
# Why a flow stopped, in Maestro's words (the step and what it looked for).
if [ -f "$report" ]; then
  tr '\n' ' ' < "$report" | grep -o -E '<testcase [^>]*>[^<]*<(failure|error)[^>]*>[^<]*' | sed -E 's/<testcase [^>]* name="([^"]*)"[^>]*>[^<]*<(failure|error)[^>]*>/\1: /' | cut -c1-400 | sed 's/^/Stopped: /'
fi
total=$(grep -o "<testcase " "$report" 2> /dev/null | wc -l)
failed=$(grep -c -E "<failure|<error" "$report" 2> /dev/null || true)
echo "Flows ($ui, $mode): $((total - failed)) of $total passed"
if [ "$code" != 0 ] || [ "$total" = 0 ] || [ "$failed" != 0 ]; then echo "::error::Flows failed ($ui, $mode)"; exit 1; fi
