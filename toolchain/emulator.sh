#!/bin/bash
# Corre no emulador: testes dentro da app e abertura das apps geradas, sem rede
set -x
mkdir -p shots
adb shell svc wifi disable; adb shell svc data disable
adb install -t forja-x86_64/debug/*.apk && adb install -t forja-x86_64/androidTest/debug/*.apk || exit 1
adb logcat -c
adb shell am instrument -w pt.forja.ide.test/androidx.test.runner.AndroidJUnitRunner | tee test.txt
adb logcat -d | grep -E "FORJA|AndroidRuntime" | tail -80
adb pull /sdcard/Android/data/pt.forja.ide/files shots
for t in vazio lista navegacao; do
  adb install shots/files/$t.apk || exit 1
  adb shell am start -W -n com.exemplo.$t/.MainActivity; sleep 6
  adb exec-out screencap -p > shots/app-$t.png
  adb shell pidof com.exemplo.$t || { adb logcat -d | grep -A30 "FATAL" | tail -60; exit 1; }
done
rm -f shots/files/*.apk
grep -q "^OK (3 tests)" test.txt
