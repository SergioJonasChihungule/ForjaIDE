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
# muda uma linha: compila só esse ficheiro e dá exatamente o mesmo que compilar tudo de novo
D=$P/app/src/main/java/com/exemplo/completa/MainActivity.kt; cp "$D" "$A/antes.kt"; sed -i 's/decodeFromString<Marca>(s).nome/&.trim()/' "$D"; grep -q 'nome.trim()' "$D"
t forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W" "$A/linha.apk" testar | tee "$A/log"; grep -q " 1 de [0-9]* ficheiros" "$A/log"
forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W-limpo" "$A/limpo.apk" testar > "$A/log"; diff -r "$W/classes" "$W-limpo/classes"
# um erro aparece na mesma, e desfazê-lo volta ao que estava
sed -i 's/nome.trim()/nomeQueNaoExiste/' "$D"; forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W" "$A/linha.apk" testar | tee "$A/log" && exit 1; grep -q "MainActivity.kt:.*nomeQueNaoExiste" "$A/log"
cp "$A/antes.kt" "$D"; forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W" "$A/testes.apk" testar | tee "$A/log"; grep -q " 1 de [0-9]* ficheiros" "$A/log"; rm "$A/linha.apk" "$A/limpo.apk"
# dos dois testes unitários, um falha de propósito
forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W" "$A/nada" testes | tee "$A/log" && exit 1
grep -q "^@T.ok.com.exemplo.completa.LerTest.leONome" "$A/log"; grep -q "^@T.falhou.com.exemplo.completa.LerTest.falhaDeProposito" "$A/log"
t forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W-r" "$A/publicar.apk" publicar
t forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W-b" "$A/app.aab" aab
# outra variante: identificador, nome, manifesto e código próprios
t forja pt.forja.builder.MainKt "$P" "$OUT/kit" "$W-e" "$A/ensaio.apk" testar "" gratisEnsaio
AAPT=$OUT/kit/bin/aapt2; [ -x "$AAPT" ] || AAPT=$(ls "$ANDROID_HOME"/build-tools/*/aapt2 | tail -1)
"$AAPT" dump badging "$A/ensaio.apk" > "$A/log"; head -3 "$A/log"
grep -q "name='com.exemplo.completa.ensaio'.*versionName='1.0-ensaio'" "$A/log"; grep -q "application-label:'Completa em ensaio'" "$A/log"; grep -q "android.permission.VIBRATE" "$A/log"
"$AAPT" dump badging "$A/publicar.apk" | tee "$A/log" | head -1; grep -q "name='com.exemplo.completa' " "$A/log"; if grep -q VIBRATE "$A/log"; then exit 1; fi
# uma biblioteca que não vem com a Forja, escrita à mão no Gradle: é descarregada sem mais nada
Q=$OUT/samples/vazio; G=$Q/app/build.gradle.kts
sed -i 's/^dependencies {/&\n    implementation("com.android.tools.build:apksig:8.7.2")/' "$G"; grep -q apksig "$G"
echo 'package com.exemplo.vazio
fun assinador(f: java.io.File) = com.android.apksig.ApkVerifier.Builder(f).build()' > "$(dirname "$(find "$Q/app/src/main" -name MainActivity.kt)")/Assinador.kt"
forja pt.forja.builder.SampleKt "$OUT/samples" "$OUT/kit" "$OUT/cache" vazio
t forja pt.forja.builder.MainKt "$Q" "$OUT/kit" "$W-v" "$A/apksig.apk" testar
# a própria Forja, com o core, o JGit e o apksig. O que o Gradle geraria entra por uma pasta à parte, como no telemóvel (Tools.self)
mkdir -p "$OUT/propria/assets/motor" "$OUT/propria/lib/arm64-v8a"; echo nativo > "$OUT/propria/lib/arm64-v8a/libforjapty.so"
for m in core builder; do cp $m/build/libs/$m.jar "$OUT/propria/assets/motor/forja-$m.jar"; done
F=$OUT/samples/forja; rm -rf "$F"; mkdir -p "$F"; git archive HEAD | tar -x -C "$F"
forja pt.forja.builder.SampleKt "$OUT/samples" "$OUT/kit" "$OUT/cache" forja
t forja pt.forja.builder.MainKt "$F" "$OUT/kit" "$W-f" "$OUT/forja-na-forja.apk" testar "" "" "$OUT/propria"
sed -i 's/super.onResume()/&; android.util.Log.d("App", "Resumed")/' "$F/app/src/main/java/pt/forja/ide/MainActivity.kt"
t forja pt.forja.builder.MainKt "$F" "$OUT/kit" "$W-f" "$OUT/forja-na-forja.apk" testar "" "" "$OUT/propria" | tee "$A/log"; grep -q " 1 de [0-9]* ficheiros" "$A/log"
unzip -l "$OUT/forja-na-forja.apk" > "$A/log"; grep -q "assets/motor/forja-core.jar" "$A/log"; grep -q "lib/arm64-v8a/libforjapty.so" "$A/log"
# o motor também é feito do código do projeto: uma mudança no builder aparece nele, e os índices do instalado continuam lá
sed -i 's/Sem as regras do Compose:/Sem as regras do Compose (prova):/' "$F/builder/src/main/kotlin/pt/forja/builder/Engine.kt"
t forja pt.forja.builder.MainKt "$F" "$OUT/kit" "$W-f" "$OUT/forja-na-forja.apk" testar "" "" "$OUT/propria" | tee "$A/log"; grep -q "builder: 1 de" "$A/log"
rm -rf "$OUT/motor-novo"; unzip -q "$OUT/forja-na-forja.apk" 'assets/motor/*' -d "$OUT/motor-novo"; N=$OUT/motor-novo/assets/motor
unzip -p "$N/forja-builder.jar" pt/forja/builder/Engine.class | grep -qa "Compose (prova)"; unzip -l "$N/forja-builder.jar" > "$A/log"; grep -q "docs/androidx.compose.material3$" "$A/log"; grep -q "nomes/android.util$" "$A/log"
# e funciona: compila uma app e analisa código
K=$(ls "$OUT"/kit/tools/*.jar | grep -v "/core.jar\|/builder.jar" | tr '\n' ':')
java -Xmx1500m -Xss4m -cp "$N/forja-core.jar:$N/forja-builder.jar:$K" pt.forja.builder.MainKt "$OUT/samples/lista" "$OUT/kit" "$W-n" "$A/motor-novo.apk" testar
java -Xmx1500m -Xss4m -cp "$N/forja-core.jar:$N/forja-builder.jar:$K" pt.forja.builder.SelfTest "$OUT/kit" "$OUT/samples/lista" | tail -25 | tee "$A/log"; grep -q "MOTOR OK" "$A/log"
ls -l "$A"
# um .aab que o bundletool aceita é um .aab que a Play Store aceita
curl -fsSLo "$OUT/bundletool.jar" https://github.com/google/bundletool/releases/download/1.17.2/bundletool-all-1.17.2.jar
java -jar "$OUT/bundletool.jar" validate --bundle="$A/app.aab" | head -20
java -jar "$OUT/bundletool.jar" build-apks --bundle="$A/app.aab" --output="$OUT/u.apks" --mode=universal --overwrite --ks=app/debug.keystore --ks-pass=pass:android --ks-key-alias=androiddebugkey --key-pass=pass:android
unzip -p "$OUT/u.apks" universal.apk > "$A/da-loja.apk"
