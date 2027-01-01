#!/bin/bash
# Corre no emulador: testes dentro da app e abertura das apps geradas, sem rede
set -x
mkdir -p shots
adb shell svc wifi disable; adb shell svc data disable
if [ -f forja-x86_64/anterior.apk ]; then adb install forja-x86_64/anterior.apk && adb shell run-as pt.forja.ide mkdir -p files/projetos/Antigo || exit 1; fi
adb install -r -t forja-x86_64/debug/*.apk && adb install -t forja-x86_64/androidTest/debug/*.apk || exit 1
adb shell run-as pt.forja.ide ls files/projetos
adb logcat -c
adb shell am instrument -w pt.forja.ide.test/androidx.test.runner.AndroidJUnitRunner | tee test.txt
adb logcat -d | grep -E "FORJA|AndroidRuntime" | tail -80
adb pull /sdcard/Android/data/pt.forja.ide/files shots
for par in "vazio=Olá, Android!" "lista=Tarefas" "navegacao=Bem-vindo"; do
  t=${par%%=*}
  adb install shots/files/$t.apk || exit 1
  adb shell am start -W -n com.exemplo.$t/.MainActivity; sleep 6
  adb exec-out screencap -p > shots/app-$t.png
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb exec-out cat /sdcard/ui.xml | grep -q "${par#*=}" && echo "NO ECRÃ: ${par#*=}" || { echo "Não apareceu: ${par#*=}"; exit 1; }
  adb shell pidof com.exemplo.$t || { adb logcat -d | grep -A30 "FATAL" | tail -60; exit 1; }
done
rm -f shots/files/*.apk
grep -q "^OK (3 tests)" test.txt
