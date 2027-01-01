#!/bin/bash
# Bibliotecas + compilação de prova dos três modelos no PC
set -e
cd "$(dirname "$0")/.."
OUT=$PWD/toolchain/out
gradle :builder:exportTools :builder:sample --console=plain -q
export DEPS_OUT=$OUT/deps.txt
gradle -p "$OUT/samples/navegacao" -I "$PWD/toolchain/deps.gradle.kts" :app:exportDeps --console=plain -q
python3 toolchain/make.py common
for t in vazio lista navegacao; do
  java -Xmx1200m -cp "$OUT/kit/tools/*" pt.forja.builder.MainKt "$OUT/samples/$t" "$OUT/kit" "$OUT/work" "$OUT/apks/$t.apk"
  B=$(ls -d "$ANDROID_HOME"/build-tools/35* | tail -1)
  "$B/zipalign" -c 4 "$OUT/apks/$t.apk" && "$B/apksigner" verify "$OUT/apks/$t.apk" && ls -l "$OUT/apks/$t.apk"
done
