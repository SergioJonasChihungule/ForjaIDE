#!/bin/sh
# As build-tools do SDK só existem para PC e, com o aapt2 à parte, o plugin do Android não corre nenhuma: só quer vê-las lá.
# Uso: build-tools.sh pasta core-lambda-stubs.jar. É o mesmo que faz GradleTool.kt: mudou aqui, muda lá.
mkdir -p "$1/lib" "$1/lib64" "$1/lld-bin" "$1/renderscript/include" "$1/renderscript/clang-include"
for f in aapt aapt2 aidl d8 dexdump zipalign split-select bcc_compat llvm-rs-cc lld lld-bin/lld aarch64-linux-android-ld arm-linux-androideabi-ld i686-linux-android-ld mipsel-linux-android-ld x86_64-linux-android-ld lib/d8.jar lib/apksigner.jar lib64/libLLVM_android.so; do : > "$1/$f"; done
cp "$2" "$1/core-lambda-stubs.jar"
printf 'Pkg.UserSrc=false\nPkg.Revision=34.0.0\n' > "$1/source.properties"
