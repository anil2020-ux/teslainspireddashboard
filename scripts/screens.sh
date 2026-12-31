#!/bin/bash
mkdir -p shots
./gradlew testDebugUnitTest > shots/tests.txt 2>&1; echo "TESTS EXIT $?" >> shots/tests.txt
adb shell wm size 720x1360
adb shell wm density 160
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell settings put secure immersive_mode_confirmations confirmed
adb logcat -c
adb emu geo fix -97.7431 30.2672 150 9 0
adb shell am start -W -n com.driveos/.MainActivity
( for i in $(seq 0 90); do adb emu geo fix -97.7431 30.2672 150 9 0 >/dev/null; sleep 1; done ) &
sleep 40
shot() { adb exec-out screencap -p > "shots/$1.png"; }
tap() { adb shell input tap "$1" "$2"; sleep 3; }
tapText() { read X Y < <(adb exec-out uiautomator dump /dev/tty 2>/dev/null | python3 -c "
import re,sys
m=re.search(r'(?:text|content-desc)=\"$1\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read()); print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print(0,0)"); echo "$1 at $X $Y" >> shots/taps.txt; tap $X $Y; }
shot choice
tapText "Anil.s phone"; shot after-choice
read W H < <(python3 -c "import struct;d=open('shots/choice.png','rb').read(24);print(*struct.unpack('>II',d[16:24]))")
dt() { tap $(python3 -c "k=min($W/1280,$H/720);print(int(($1)*k), int($H-($2)*k))"); }
tap 727 604; shot settings; tapText "Map"; shot set-map
tapText "Tablet"; shot set-map-tablet
adb install -r -g phone/build/outputs/apk/debug/phone-debug.apk
adb shell am start -W -n com.driveos.phone/.PhoneActivity; sleep 3; shot phone
tapText "Start"; tapText "START"; sleep 4; shot phone-on
adb shell dumpsys activity services com.driveos.phone | grep -iE "ServiceRecord|isForeground|types" > shots/service.txt
tapText "Stop"; tapText "STOP"; sleep 2; shot phone-off
adb logcat -d -t 600 AndroidRuntime:E '*:S' > shots/log.txt
true
