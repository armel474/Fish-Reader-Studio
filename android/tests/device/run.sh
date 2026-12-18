#!/usr/bin/env bash
set -euo pipefail
cd "$DEVICE_TEST_DIR"
logs(){ adb logcat -d -s VesprDevice:I VesprFixture:I AndroidRuntime:E; }
trap 'logs; adb shell dumpsys window windows | grep -E "mCurrentFocus|mFrame=" | tail -20 || true' EXIT
await_log(){
  for i in $(seq 1 35); do
    if logs | grep -q "$1"; then return; fi
    sleep 0.5
  done
  echo "Missing $1"; exit 1
}
pkg=app.fishreadv2.devicecheck
adb shell wm size 720x1560
adb shell wm density 320
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb install app/build/outputs/apk/debug/app-debug.apk
adb install article.apk
adb shell appops set "$pkg" SYSTEM_ALERT_WINDOW allow
adb shell settings put secure enabled_accessibility_services "$pkg/app.fishreadv2.FishAccessibilityService"
adb shell settings put secure accessibility_enabled 1
adb shell am start -W -n "$pkg/app.fishreadv2.MainActivity"
sleep 2
adb shell am start -W -n org.vespr.fixture/.Article
sleep 2
adb logcat -c
adb shell input tap 661 528
await_log 'SCAN '
sleep 1
adb shell input tap 145 585
await_log 'audio true'
sleep 1
check_step(){
  logs
  adb logcat -c
  adb shell input tap 653 "$1"
  await_log "$2"
  await_log 'settled playing=true'
  if logs | grep -Eq 'UI 1|audio false|FATAL EXCEPTION'; then exit 1; fi
}
check_step 1245 STATIONARY
check_step 1335 JOIN
check_step 1245 BACK
await_log 'located '
echo 'Android overlay and real accessibility scroll passed with simulated speech'
