#!/bin/bash
set -eu
scripts=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}
bin=$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin
abi=$1
case "$abi" in
arm64-v8a) triple=aarch64-linux-android ;;
armeabi-v7a) triple=armv7a-linux-androideabi ;;
x86_64) triple=x86_64-linux-android ;;
*) exit 2 ;;
esac
mkdir -p "out/$abi"
"$bin/${triple}28-clang" -O2 -fPIE -pie -Wl,-z,max-page-size=16384 -s \
    -I"$abi/webp" -I"$abi/webp/src" "$scripts/animation.c" "$abi/webp/src/demux/"*.c \
    "$abi/installed/lib/libwebp.a" -lz -lm -o "out/$abi/libanimation.so"
