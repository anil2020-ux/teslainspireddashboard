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
dt 58 40; rt 260 145; adb shell input text "zilk"; sleep 4; shot suggestions
rt 226 175; sleep 12; shot route
dt 730 40; lt 132 199; shot drivers
lt 600 262; adb shell input text "Sam"; adb shell input keyevent 66; sleep 2; adb shell input keyevent 111; sleep 1; shot drivers-added
pkill -f "emu geo fix" || true; kill %1 2>/dev/null || true; wait 2>/dev/null
park() { for i in 1 2 3; do adb emu geo fix -97.7431 30.2672 150 9 0 >/dev/null; sleep 1; done; }
restart() { park; adb shell am force-stop com.driveos; adb shell am start -W -n com.driveos/.MainActivity; sleep 7; }
# Car start: Sam picks himself, then chooses the Ocean map and turns the volume up
restart; shot picker
adb shell input tap $((W*58/100)) $((H/2)); sleep 5
dt 730 40; lt 132 253; rt 101 160; rt 40 660; for i in 1 2 3; do rt 48 $((720-40)); done; dt 142 40; shot sam
# Next car start: the owner's own map and volume must come back
restart; adb shell input tap $((W*42/100)) $((H/2)); sleep 8; shot owner-again
adb logcat -d -t 400 AndroidRuntime:E Mbgl:I System.err:W '*:S' > shots/log.txt
adb shell pidof com.driveos >> shots/log.txt || echo "APP NOT RUNNING" >> shots/log.txt
true
