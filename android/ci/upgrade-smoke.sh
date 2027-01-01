#!/usr/bin/env bash
# Run on a clean test device. Never uninstall or clear app data during the upgrade.
set -euo pipefail
package=com.local.douyindownloader.leaft.platform
component="$package/com.local.multiplatformdownloader.app.MainActivity"
before=$1
after=$2
expected=$3
trap 'adb logcat -b crash -d -t 100 || true' ERR

version() {
  adb shell dumpsys package "$package" | sed -nE 's/.*versionCode=([0-9]+).*/\1/p' | head -1
}

launch() {
  local result
  result=$(adb shell am start -S -W -n "$component")
  echo "$result"
  grep -q 'Status: ok' <<<"$result"
  sleep 10
  adb shell pidof "$package"
  adb shell dumpsys activity activities | grep -E 'ResumedActivity|topResumedActivity' | grep -F "$component"
}

adb logcat -b crash -c
adb install --no-streaming "$before"
test "$(version)" = 47
launch
installed=$(adb shell dumpsys package "$package" | grep 'firstInstallTime=')
adb install --no-streaming -r "$after"
test "$(version)" = "$expected"
test "$(adb shell dumpsys package "$package" | grep 'firstInstallTime=')" = "$installed"
launch
if adb logcat -b crash -d | grep -F "Process: $package,"; then
  exit 1
fi
echo "Upgrade 47 -> $expected and cold launch passed ($installed)"
