#!/bin/bash
# Compila no PC a app de prova (Room, Hilt, serialização, módulos) de todas as formas. Corre depois de libs.sh.
set -e -o pipefail
cd "$(dirname "$0")/.."
OUT=$PWD/toolchain/out; P=$OUT/samples/completa; W=$OUT/work-completa; A=$OUT/completa
mkdir -p "$A"
forja() { java -Xmx${M:-1500}m -Xss4m -XX:+UseSerialGC -cp "$OUT/kit/tools/*" "$@"; }
t() { local s=$(date +%s); "$@"; echo "TEMPO $(( $(date +%s) - s )) s: ${*: -1}"; }
t forja pt.forja.builder.SampleKt "$OUT/samples" "$OUT/kit" "$OUT/cache"
t forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W" "$A/testes.apk" testar
# a segunda vez reaproveita tudo
forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W" "$A/testes.apk" testar | tee "$A/log"; ! grep "^@@" "$A/log"
# dos dois testes unitários, um falha de propósito
forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W" "$A/nada" testes | tee "$A/log" && exit 1
grep -q "^@T.ok.com.exemplo.completa.LerTest.leONome" "$A/log"; grep -q "^@T.falhou.com.exemplo.completa.LerTest.falhaDeProposito" "$A/log"
t forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W-r" "$A/publicar.apk" publicar
t forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W-b" "$A/app.aab" aab
ls -l "$A"
# um .aab que o bundletool aceita é um .aab que a Play Store aceita
curl -fsSLo "$OUT/bundletool.jar" https://github.com/google/bundletool/releases/download/1.17.2/bundletool-all-1.17.2.jar
java -jar "$OUT/bundletool.jar" validate --bundle="$A/app.aab" | head -20
java -jar "$OUT/bundletool.jar" build-apks --bundle="$A/app.aab" --output="$OUT/u.apks" --mode=universal --overwrite --ks=app/debug.keystore --ks-pass=pass:android --ks-key-alias=androiddebugkey --key-pass=pass:android
unzip -p "$OUT/u.apks" universal.apk > "$A/da-loja.apk"
