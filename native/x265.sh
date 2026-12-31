#!/bin/bash
set -eu
base=$PWD
abi=$1
ndk=${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}
mkdir -p "$abi/x265"
tar -xf src/x265.tar.gz -C "$abi/x265" --strip-components 1
cd "$abi/x265"
sed -i '' 's/ OLD)/ NEW)/g' source/CMakeLists.txt
cmake -S source -B buildndk -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release -DENABLE_SHARED=OFF \
  -DENABLE_CLI=OFF -DENABLE_ASSEMBLY=OFF -DENABLE_PIC=ON -DENABLE_LIBNUMA=OFF -DENABLE_LIBVMAF=OFF \
  -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_CXX_FLAGS="-Wno-error -Wno-deprecated-declarations" \
  -DCMAKE_INSTALL_PREFIX="$base/$abi/installed"
cmake --build buildndk -j6
cmake --install buildndk
