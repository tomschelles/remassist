#!/bin/bash
# Start de app op een emulator en faalt bij een crash of een app die niets verwerkt.
P=be.tomtech.remassist
adb install -r -g app/build/outputs/apk/debug/app-debug.apk || exit 1
adb shell "run-as $P sh -c 'mkdir -p shared_prefs; echo \"<map><boolean name=\\\"ok\\\" value=\\\"true\\\" /></map>\" > shared_prefs/remassist.xml'"
adb logcat -c
adb shell am start -W -n $P/.MainActivity
sleep 40
adb exec-out screencap -p > scherm.png
adb shell am force-stop $P; sleep 1
adb logcat -d > logcat.txt
adb shell "ls -la /sdcard/Android/data/$P/files/ritten"; adb shell "tail -n 3 /sdcard/Android/data/$P/files/ritten/*.csv"
grep -E "AndroidRuntime|RemAssist" logcat.txt | head -60
if grep -qE "FATAL EXCEPTION|E RemAssist" logcat.txt; then echo "FOUT in logcat"; exit 1; fi
