#!/bin/bash
# Start de app op een emulator en faalt bij een crash of een app die niets verwerkt.
P=be.tomtech.remassist
adb install -r -g app/build/outputs/apk/debug/app-debug.apk || exit 1
adb shell "run-as $P sh -c 'mkdir -p shared_prefs; echo \"<map><boolean name=\\\"ok\\\" value=\\\"true\\\" /></map>\" > shared_prefs/remassist.xml'"
adb logcat -c
adb shell am start -W -n $P/.MainActivity
sleep 40
adb exec-out screencap -p > scherm.png
adb shell input keyevent KEYCODE_HOME; sleep 4 # sluit het ritbestand netjes af
adb logcat -d > logcat.txt
CSV=$(adb shell "cat /sdcard/Android/data/$P/files/ritten/*.csv")
echo "$CSV" | head -3; echo "$CSV" | tail -3
N=$(echo "$CSV" | grep -c ';')
echo "Verwerkte beelden: $((N - 1))"
echo SCHERM-BEGIN; python3 -c "
import subprocess,sys
subprocess.run([sys.executable,'-m','pip','install','-q','--break-system-packages','pillow'],check=True)
from PIL import Image
import io,base64
i=Image.open('scherm.png').convert('RGB'); i.thumbnail((900,900)); b=io.BytesIO(); i.save(b,'JPEG',quality=70); print(base64.encodebytes(b.getvalue()).decode())"
echo SCHERM-EINDE
grep -E "AndroidRuntime|RemAssist" logcat.txt | head -60
if grep -qE "FATAL EXCEPTION|E RemAssist" logcat.txt; then echo "FOUT in logcat"; exit 1; fi
if [ "$N" -lt 20 ]; then echo "FOUT: te weinig beelden verwerkt"; exit 1; fi
