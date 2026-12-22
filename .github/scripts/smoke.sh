#!/bin/bash
# Installs the debug app on an emulator, walks through first run, and fails on any crash.
set -u
P=com.michael.roam.debug
out=smoke; mkdir -p $out
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb emu geo fix -77.9 34.05 || true
# The emulator's own home screen sometimes freezes, and its dialog then covers the app. ROAM freezing is looked for below.
adb shell settings put global hide_error_dialogs 1
adb logcat -c
n=0
shot() { n=$((n+1)); adb exec-out screencap -p > "$out/$(printf %02d $n)-$1.png"; }
# Taps the first thing on screen whose text or description matches.
tap() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb pull -q /sdcard/ui.xml $out/ui.xml > /dev/null 2>&1
  xy=$(python3 - "$1" $out/ui.xml <<'PY'
import re,sys
want=re.compile(sys.argv[1],re.I)
for m in re.finditer(r'<node [^>]*>',open(sys.argv[2],encoding='utf-8').read()):
    n=m.group(0); g=lambda k:(re.search(k+'="([^"]*)"',n) or [0,''])[1]
    if want.search(g('text')) or want.search(g('content-desc')):
        a=list(map(int,re.findall(r'\d+',g('bounds')))); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
PY
)
  if [ -z "$xy" ]; then echo "not on screen: $1" | tee -a $out/steps.txt; return 1; fi
  adb shell input tap $xy; echo "tapped: $1" | tee -a $out/steps.txt; sleep 2
}
adb shell am start -W -n $P/com.michael.roam.MainActivity; sleep 8; shot first-open
source .github/scripts/steps.sh
adb shell am force-stop $P; adb shell am start -W -n $P/com.michael.roam.MainActivity; sleep 8; shot reopened
adb logcat -d > $out/logcat.txt
if grep -q "FATAL EXCEPTION" $out/logcat.txt; then grep -A 25 "FATAL EXCEPTION" $out/logcat.txt | head -80 | tee $out/crash.txt; exit 1; fi
if grep -q "ANR in $P" $out/logcat.txt; then grep -A 12 "ANR in $P" $out/logcat.txt | head -40 | tee $out/crash.txt; exit 1; fi
# No crash means nothing if the walk never got anywhere.
for step in 'Set up later' '^Chat$' '^SOS$' '^Practice mode' '^Light up their phone$' '^Leave practice$'; do
  grep -qxF "tapped: $step" $out/steps.txt || { echo "never got to: $step" | tee -a $out/crash.txt; missed=1; }
done
[ -z "${missed:-}" ] || exit 1
adb shell pidof $P > /dev/null || { echo "app isn't running" | tee $out/crash.txt; exit 1; }
echo "no crashes" | tee -a $out/steps.txt
