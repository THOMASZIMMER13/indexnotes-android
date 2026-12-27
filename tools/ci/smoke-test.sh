#!/bin/bash
# Installs the APK of a folder on the running emulator and opens it: it must still be there
# after a few seconds, without a crash. Usage: smoke-test.sh <folder of the APK> <application id>
set -eu
adb install -r "$1"/*.apk
adb logcat -c
adb shell am start -W -n "$2/fr.tzimmer.indexnotes.MainActivity"
sleep 8
log=$(adb logcat -d)
if grep -qE "FATAL EXCEPTION|AndroidRuntime: Process: $2" <<< "$log"; then
  echo "$2 crashed at start"
  grep -A 30 "FATAL EXCEPTION" <<< "$log" || true
  exit 1
fi
adb shell pidof "$2" || { echo "$2 is not running"; exit 1; }
echo "$2 started fine"
