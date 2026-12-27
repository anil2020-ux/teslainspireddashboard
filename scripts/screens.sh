#!/bin/bash
# Opens every DriveOS screen on the emulator and takes a picture of each.
mkdir -p shots
adb shell wm size 720x1280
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
tap 58 680; shot trips
tap 142 680; shot map
tap 226 680; adb shell input tap 1064 180; adb shell input tap 956 270; sleep 1; shot phone
tap 394 680; shot projection
tap 478 680; shot bluetooth
tap 562 680; shot apps
tap 200 28; shot weather
tap 646 680; shot settings-alerts
tap 130 200; shot settings-map
tap 130 254; shot settings-display
tap 130 308; shot settings-vehicle
tap 130 362; shot settings-compat
adb logcat -d -t 400 AndroidRuntime:E Mbgl:W '*:S' > shots/log.txt
adb shell pidof com.driveos >> shots/log.txt || echo "APP NOT RUNNING" >> shots/log.txt
true
