#!/bin/bash
PKG=com.wellsey.burrow
OUT=out
mkdir -p $OUT
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS

dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml $OUT/ui.xml >/dev/null 2>&1; }
center() { # attribute regex -> "x y"
  dump
  grep -o "$1[^>]*bounds=\"[^\"]*\"" $OUT/ui.xml | head -1 | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]"/\1 \2 \3 \4/' \
    | awk '{ printf "%d %d", ($1+$3)/2, ($2+$4)/2 }'
}
dismiss_anr() { dump; if grep -q "isn't responding" $OUT/ui.xml; then p=$(center 'text="Wait"'); [ -n "$p" ] && adb shell input tap $p; sleep 1; fi; }
tap() { dismiss_anr; p=$(center "$1"); if [ -n "$p" ]; then adb shell input tap $p; else echo "NOT FOUND: $1"; fi; sleep 1.5; }
hold() { p=$(center "$1"); if [ -n "$p" ]; then adb shell input swipe $p $p 900; else echo "NOT FOUND: $1"; fi; sleep 1.5; }
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; }
type() { adb shell input text "$1"; sleep 0.5; }
size() { adb shell "find /sdcard/Download -name big.bin -exec stat -c %s {} \;" 2>/dev/null | tr -d '\r' | head -1; }

adb logcat -c; adb logcat -b crash -c
adb shell am start -W -n $PKG/.MainActivity >/dev/null
sleep 4; dismiss_anr; shot 1-home

tap 'text="Add a network server (Unraid, NAS, PC)"'
tap 'text="Address"';  type 10.0.2.2
tap 'text="Username"'; type wellsey
tap 'text="Password"'; type secret
shot 2-dialog 1
tap 'text="Connect"'
sleep 4; shot 3-shares
tap 'text="media"'
sleep 3; shot 4-folder
hold 'text="big.bin"'
tap 'content-desc="Download to phone"'
sleep 3; shot 5-downloading
echo "size after start: $(size)"

# Leave the app, then swipe it out of Recents
adb shell input keyevent KEYCODE_HOME; sleep 2
adb shell input keyevent KEYCODE_APP_SWITCH; sleep 2; shot 6-recents 0
adb shell input swipe 540 1300 540 150 250; sleep 2
adb shell input keyevent KEYCODE_HOME; sleep 1
echo "after swipe-away: process $(adb shell pidof $PKG | tr -d '\r'), size $(size)"
adb shell cmd statusbar expand-notifications; shot 7-notification 2
adb shell cmd statusbar collapse

# Watch it finish (up to 6 minutes)
for i in $(seq 1 72); do
  s=$(size); pid=$(adb shell pidof $PKG | tr -d '\r')
  echo "t+$((i*5))s size=$s pid=$pid"
  [ "$s" = "1073741824" ] && break
  sleep 5
done
sleep 3
adb shell cmd statusbar expand-notifications; shot 8-finished 2
adb shell dumpsys notification --noredact | grep -A3 "pkg=$PKG" | head -30
adb logcat -d -b crash > $OUT/crash.txt
if [ -s $OUT/crash.txt ]; then echo "=== CRASH ==="; cat $OUT/crash.txt; else echo "No crashes"; fi
[ "$(size)" = "1073741824" ] && echo "RESULT: download finished in the background" || echo "RESULT: download did NOT finish"
exit 0
