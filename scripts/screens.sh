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
dt 58 40; rt 260 145; adb shell input text "Zilker"; adb shell input keyevent 66; sleep 6; shot search
adb shell input keyevent 111; sleep 1; rt 226 205; sleep 12; shot route
dt 142 40; shot trips
dt 310 40; shot phone
dt 394 40; shot music2
dt 562 40; shot bluetooth
rt 130 110; sleep 6; shot wifi
dt 730 40; shot settings-alerts
lt 132 253; shot settings-display
adb logcat -d -t 400 AndroidRuntime:E Mbgl:W System.err:W '*:S' > shots/log.txt
adb shell pidof com.driveos >> shots/log.txt || echo "APP NOT RUNNING" >> shots/log.txt
true
