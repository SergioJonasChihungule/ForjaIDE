#!/bin/bash
# Corre no emulador: instala as ferramentas pela rede e depois compila e abre apps sem ela
set -x
mkdir -p shots
if [ -f forja-x86_64/anterior.apk ]; then adb install forja-x86_64/anterior.apk && adb shell run-as pt.forja.ide mkdir -p files/projetos/Antigo || exit 1; fi
adb install -r -t forja-x86_64/debug/*.apk && adb install -t forja-x86_64/androidTest/debug/*.apk || exit 1
adb shell run-as pt.forja.ide ls files/projetos
# uma janela "não responde" do próprio emulador tapava a app
adb shell settings put global hide_error_dialogs 1
# sem isto, a pergunta do Android 13 aparecia por cima da primeira compilação
adb shell pm grant pt.forja.ide android.permission.POST_NOTIFICATIONS
# os testes procuram os textos em português, e o emulador está em inglês
adb shell cmd locale set-app-locales pt.forja.ide --locales pt-PT
adb logcat -c
adb shell am instrument -w -e class pt.forja.ide.OfflineTest pt.forja.ide.test/androidx.test.runner.AndroidJUnitRunner | tee test.txt
adb logcat -d | grep -E "FORJA|AndroidRuntime" | tail -80
adb pull /sdcard/Android/data/pt.forja.ide/files shots
for par in "vazio=Olá, Android!" "lista=Tarefas" "navegacao=Bem-vindo" "entrar=Inicia sessão" "painel=Resumo" "definicoes=Tema escuro" "conversa=No telemóvel? A sério?" "loja=Croissant" "perfil=Inês Martins" \
  "simples=Olá, Kotlin!" "xml=Conta e gorjeta" "notas=Ainda não há notas" "formulario=Aceito as condições" "calculadora=÷" "jogo=Toca para começar"; do
  t=${par%%=*}
  adb install shots/files/$t.apk || exit 1
  adb shell am start -W -n com.exemplo.$t/.MainActivity; sleep 6
  adb exec-out screencap -p > shots/app-$t.png
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb exec-out cat /sdcard/ui.xml | grep -q "${par#*=}" && echo "NO ECRÃ: ${par#*=}" || { echo "Não apareceu: ${par#*=}"; exit 1; }
  adb shell pidof com.exemplo.$t || { adb logcat -d | grep -A30 "FATAL" | tail -60; exit 1; }
done
# Room, Hilt e serialização têm de funcionar na app de testes, na que passou pelo R8 e na que vem do .aab
for t in testes publicar da-loja; do
  adb install completa/$t.apk || exit 1
  adb logcat -c; adb shell am start -W -n com.exemplo.completa/.MainActivity; sleep 8
  adb exec-out screencap -p > shots/app-completa-$t.png
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb exec-out cat /sdcard/ui.xml | grep -q "Notas: 3 Forja" && echo "NO ECRÃ ($t): Notas: 3 Forja" || { echo "A app completa falhou ($t)"; adb logcat -d | grep -A40 "FATAL" | tail -60; exit 1; }
  adb uninstall com.exemplo.completa
done
# a versão de testes tem outra assinatura
adb uninstall com.exemplo.minhaapp
adb install shots/files/publicado.apk || exit 1
adb shell am start -W -n com.exemplo.minhaapp/.MainActivity; sleep 6; adb exec-out screencap -p > shots/app-publicado.png
adb shell pidof com.exemplo.minhaapp || { adb logcat -d | grep -A30 "FATAL" | tail -60; exit 1; }
adb shell run-as com.exemplo.minhaapp id 2>&1 | grep -q "not debuggable" || { echo "O APK publicado continua em modo de testes"; exit 1; }
jarsigner -verify shots/files/publicado.aab | grep -q "jar verified" || { echo "O .aab não está assinado"; exit 1; }
rm -f shots/files/*.apk shots/files/*.aab
# têm de ter corrido todos os testes que existem no ficheiro
grep -q "^OK ($(grep -c "@Test" app/src/androidTest/java/pt/forja/ide/OfflineTest.kt) tests)" test.txt
