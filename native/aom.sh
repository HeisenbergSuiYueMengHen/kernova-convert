#!/bin/bash
set -eu
base=$PWD
abi=$1
ndk=${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}
mkdir -p "$abi/aom"
tar -xf src/aom.tar.gz -C "$abi/aom" --strip-components 1
cd "$abi/aom"
cmake -S . -B buildndk -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=OFF -DCONFIG_PIC=1 -DCONFIG_AV1_DECODER=0 -DAOM_TARGET_CPU=generic \
    -DENABLE_DOCS=OFF -DENABLE_TESTS=OFF -DENABLE_TOOLS=OFF -DENABLE_EXAMPLES=OFF \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_INSTALL_PREFIX="$base/$abi/installed"
cmake --build buildndk -j${JOBS:-5}
cmake --install buildndk
