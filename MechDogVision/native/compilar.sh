#!/bin/bash
# Compila libmechdogia.so (arm64) con el NDK de WSL y la deja junto a libLiteRt.so en jniLibs.
set -e
N=/mnt/c/Users/eliot/MechDog_IA/MechDogVision/native
J=/mnt/c/Users/eliot/MechDog_IA/MechDogVision/app/src/main/jniLibs/arm64-v8a
CC=~/ndk/android-ndk-r29/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang
mkdir -p $J
$CC -O2 -fPIC -shared -Wall $N/mechdogia.c -o $J/libmechdogia.so -L$J -lLiteRt -llog -Wl,-z,max-page-size=16384
echo COMPILADO; ls -la $J
