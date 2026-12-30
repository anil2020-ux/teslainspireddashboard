#!/bin/bash
# Opens every DriveOS screen on the emulator and takes a picture of each.
mkdir -p shots
adb shell wm size 720x1360
adb shell wm density 160
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell cmd notification allow_listener com.driveos/com.driveos.service.MediaListener
adb logcat -c
adb emu geo fix -97.7431 30.2672 150 9 20
adb shell am start -W -n com.driveos/.MainActivity
( for i in $(seq 0 240); do adb emu geo fix -97.7431 "$(awk "BEGIN{print 30.2672+$i*0.00016}")" 150 9 35 >/dev/null; sleep 1; done ) &
sleep 45
shot() { adb exec-out screencap -p > "shots/$1.png"; }
tap() { adb shell input tap "$1" "$2"; sleep 3; }
shot music
# The system bar area shrinks the window, so work out the scale from the real picture height
read W H < <(python3 -c "import struct;d=open('shots/music.png','rb').read(24);print(*struct.unpack('>II',d[16:24]))")
dt() { tap $(python3 -c "k=min($W/1280,$H/720);print(int(($1)*k), int($H-($2)*k))"); }        # x from left, y from bottom
rt() { tap $(python3 -c "k=min($W/1280,$H/720);print(int($W-($1)*k), int(($2)*k))"); }        # x from right, y from top
lt() { tap $(python3 -c "k=min($W/1280,$H/720);print(int(($1)*k), int(($2)*k))"); }
lt 520 330; shot tapped
tapText() { read X Y < <(adb exec-out uiautomator dump /dev/tty 2>/dev/null | python3 -c "
import re,sys
m=re.search(r'text=\"$1\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read()); print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print(0,0)"); echo "$1 at $X $Y" >> shots/taps.txt; tap $X $Y; }
tapDesc() { read X Y < <(adb exec-out uiautomator dump /dev/tty 2>/dev/null | python3 -c "
import re,sys
m=re.search(r'content-desc=\"$1\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read()); print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print(0,0)"); echo "$1 at $X $Y" >> shots/taps.txt; tap $X $Y; }
rt 55 103; shot music-full; tapText "Lyrics"; shot music-plain; rt 63 111
# Settings only opens when parked
kill %1 2>/dev/null || true; pkill -f "emu geo fix" || true
( for i in $(seq 0 200); do adb emu geo fix -97.7431 30.2900 150 9 0 >/dev/null; sleep 1; done ) &
PARKED=$!
sleep 8
dt 730 40; shot set-alerts
for t in "Map" "Car marker" "Display" "API keys" "Compatibility" "About" "Drivers"; do tapText "$t"; shot "set-$(echo $t | tr ' ' '-')"; done
tapText "API keys"; tapText "Add key"; sleep 1; adb shell input text not-a-real-key; sleep 2; shot set-key-typing; tapText "Save"; shot set-key-saved; tapText "Remove"; tapText "Tap again to remove"
tapText "Vehicle"; shot vehicle
tapText "Edit gas"; shot fuel
tapText "Full"; tapText "Save"; shot gas-saved
adb shell dumpsys battery set level 76; read X Y < <(adb exec-out uiautomator dump /dev/tty 2>/dev/null | python3 -c "
import re,sys
b=re.findall(r'class=\"android.widget.EditText\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read())
m=b[3] if len(b)>3 else (0,0,0,0); print((int(m[0])+int(m[2]))//2,(int(m[1])+int(m[3]))//2)"); echo "odometer box at $X $Y" >> shots/taps.txt; adb shell input tap $X $Y; sleep 3; sleep 2; adb shell input text 118110; sleep 3; shot odo-typing; adb shell input keyevent 66; sleep 3; shot odo-typed
dt 227 40; sleep 3; shot gas-card
kill $PARKED 2>/dev/null || true
pkill -f "emu geo fix" || true; kill %1 2>/dev/null || true
LAT=$(awk "BEGIN{print 30.2672+0.012}")
( for i in $(seq 0 40); do adb emu geo fix -97.7431 $LAT 150 9 0 >/dev/null; sleep 1; done ) &
PARK=$!
sleep 6
tapDesc "Show the map"; sleep 2; shot map-only; tapDesc "Driver.{1,6}s view"; sleep 8; shot driver-parked
# Live share: make a link, show its code, and let the relay hear from the car
tapDesc "Share my drive"; sleep 1; shot share-empty; tapText "Who is it for."; adb shell input text Sam; tapText "Create link"
adb shell input keyevent 4; sleep 7; shot share-link; tapText "Show code"; sleep 2; shot share-code; tapText "Done"; tapDesc "Map only"
# Down Congress Avenue, to see the driver view on a real street
pkill -f "emu geo fix" || true
( for i in $(seq 0 60); do adb emu geo fix $(awk "BEGIN{printf \"%.6f %.6f\", -97.7445+$i*0.000052, 30.2640+$i*0.000144}") 150 9 30 >/dev/null; sleep 1; done ) &
CRUISE=$!
for i in 1 2 3; do sleep 9; shot "drive-$i"; done
kill $CRUISE 2>/dev/null || true
# Stop again, as typing is only offered when parked
pkill -f "emu geo fix" || true
( for i in $(seq 0 90); do adb emu geo fix -97.7431 $LAT 150 9 0 >/dev/null; sleep 1; done ) &
PARK=$!
sleep 6
dt 58 40; shot search
tapText "More"; shot search-more; tapText "Back to recent"
tapText "Address, store or city"; adb shell input text "7201%sFM%s725%sMcQueeney%sTX%s78123"; sleep 8; shot address
adb shell input keyevent 4; dt 58 40; dt 58 40
tapText "Address, store or city"; adb shell input text "zilk"; sleep 5; shot suggestions
rt 226 175; sleep 12; shot choose
dt 280 125; sleep 3; shot route-parked
kill $PARK 2>/dev/null || true
( for i in $(seq 0 120); do adb emu geo fix -97.7431 "$(awk "BEGIN{print 30.2792+$i*0.00016}")" 150 9 35 >/dev/null; sleep 1; done ) &
sleep 8; shot route
for i in 1 2 3 4; do sleep 9; shot "guide-$i"; done
dt 730 40; sleep 2; tapText "Map"; tapText "Day"; tapText "Done"; sleep 6; shot guide-day-1; sleep 7; shot guide-day-2
dt 730 40; sleep 2; tapText "Map"; tapText "Auto"; tapText "Done"; sleep 2
dt 394 40; shot route-music
dt 58 40; shot nearby-recent
tapText "More"; tapText "Coffee"; sleep 6; shot nearby-coffee
dt 58 40; dt 58 40; shot nearby-again
tapText "Clear history"; shot nearby-cleared
dt 227 40; sleep 3; tapText "[+] Stop"; sleep 2; shot stop-menu
tapText "Address or place"; sleep 3; shot stop-search
tapText "More"; tapText "Coffee"; sleep 8; tapText "Coffee Techs"; sleep 14; shot stop-added
tapText "Edit stop"; sleep 2; shot stop-edit
dt 730 40; lt 132 469; shot about
# Updater: install an old test build that looks for updates on this machine, and update it for real
pkill -f "emu geo fix" || true; kill %1 2>/dev/null || true; wait 2>/dev/null
mkdir -p serve && cp app/build/outputs/apk/debug/app-debug.apk serve/DriveOS.apk && cp app/src/main/assets/whatsnew.json serve/
python3 -m http.server 8000 --directory serve >/dev/null 2>&1 </dev/null &
SERVER=$!
adb uninstall com.driveos; adb install -g old.apk; adb shell appops set com.driveos REQUEST_INSTALL_PACKAGES allow
for i in 1 2 3; do adb emu geo fix -97.7431 30.2672 150 9 0 >/dev/null; sleep 1; done
adb shell dumpsys package com.driveos | grep versionName > shots/versions.txt
adb shell am start -W -n com.driveos/.MainActivity; sleep 12; shot update
read X Y < <(adb exec-out uiautomator dump /dev/tty 2>/dev/null | python3 -c "
import re,sys
m=re.search(r'text=\"Update now\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read()); print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print(0,0)")
echo "update button at $X $Y" >> shots/versions.txt
adb shell input tap $X $Y; sleep 10; shot update-install
for i in $(seq 1 25); do
read X Y < <(adb exec-out uiautomator dump /dev/tty 2>/dev/null | python3 -c "
import re,sys
m=re.search(r'text=\"(?:UPDATE|Update|INSTALL|Install)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read()); print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print(0,0)")
[ "$X" != 0 ] && break; sleep 4; done; shot update-confirm
echo "android button at $X $Y" >> shots/versions.txt
adb shell input tap $X $Y; sleep 20
adb shell dumpsys package com.driveos | grep versionName >> shots/versions.txt
kill $SERVER
dt 730 40; sleep 2; tapText "Map"; tapText "Night"; tapText "Done"; sleep 6; shot driver-night
dt 730 40; sleep 2; tapText "Map"; tapText "Auto"; tapText "Done"; sleep 2
# Screen follows car power (only does something where that setting is on). Last, as a device admin can't be uninstalled.
for i in $(seq 1 8); do adb emu geo fix -97.7431 30.2672 150 9 0 >/dev/null; sleep 1; done
adb shell am start -W -n com.driveos/.MainActivity >/dev/null; sleep 6
dt 730 40; sleep 2; tapText "Display"; shot display; tapText "Finish setup"; sleep 2; shot admin-prompt; adb shell input keyevent 4; sleep 2
adb shell dpm set-active-admin com.driveos/.service.PowerAdmin > shots/power.txt 2>&1
awake() { echo "$1: $(adb shell dumpsys power | grep -m1 mWakefulness= | tr -d ' \r')" >> shots/power.txt; }
# A parked GPS that drifts at walking pace must not keep the screen on
( for i in $(seq 0 25); do adb emu geo fix -97.7431 30.2672 150 9 4 >/dev/null; sleep 1; done ) &
DRIFT=$!
sleep 3
adb logcat -c
adb shell dumpsys battery unplug; sleep 16; awake unplugged
adb shell dumpsys battery | grep -E "powered|status" >> shots/power.txt
adb logcat -d | grep -iE "lockNow|Going to sleep|Waking up|PowerManagerService|com.driveos" | tail -40 >> shots/power.txt
kill $DRIFT 2>/dev/null || true
adb shell dumpsys battery set ac 1; sleep 4; awake plugged
adb shell wm dismiss-keyguard; sleep 4; shot power-back
adb shell dumpsys battery reset
adb logcat -d -t 400 AndroidRuntime:E Mbgl:I System.err:W '*:S' > shots/log.txt
adb shell pidof com.driveos >> shots/log.txt || echo "APP NOT RUNNING" >> shots/log.txt
true
