#!/bin/bash
# Run in an empty build directory containing src/ from the codec source bundle.
set -eu
base=$PWD
scripts=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}
bin=$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin
abi=${1:-arm64-v8a}
case "$abi" in
arm64-v8a) arch=aarch64; triple=aarch64-linux-android; host=aarch64-linux-android ;;
armeabi-v7a) arch=arm; triple=armv7a-linux-androideabi; host=arm-linux-androideabi ;;
x86_64) arch=x86_64; triple=x86_64-linux-android; host=x86_64-linux-android ;;
*) exit 2 ;;
esac
jobs=${JOBS:-6}
export PATH="$bin:$base/host/bin:$PATH"
if [ ! -x "$base/host/bin/pkgconf" ]; then
    mkdir -p pkg
    tar -xf src/pkgconf.tar.xz -C pkg --strip-components 1
    (cd pkg; ./configure --prefix="$base/host" --disable-shared; make -j4; make install)
fi
mkdir -p "$abi"
cd "$abi"
prefix="$PWD/installed"
export PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig"
export CC="$bin/${triple}28-clang" CXX="$bin/${triple}28-clang++"
export AR=llvm-ar RANLIB=llvm-ranlib NM=llvm-nm STRIP=llvm-strip
export CFLAGS="-O2 -fPIC -Wno-error=implicit-function-declaration -Wno-error=incompatible-pointer-types"
export LDFLAGS="-Wl,-z,max-page-size=16384"
build_lib() (
    name=$1
    if [ -e "$name/.done" ]; then exit 0; fi
    mkdir -p "$name"; cd "$name"
    tar -xf "$base/src/$name.tar.gz" --strip-components 1
    case "$name" in
    x264) ./configure --host="$host" --prefix="$prefix" --enable-static --enable-pic --disable-cli --disable-opencl --disable-asm --bit-depth=8 --chroma-format=420 ;;
    lame) ./configure --host="$host" --prefix="$prefix" --disable-shared --enable-static --disable-frontend --disable-decoder --disable-gtktest --disable-asm ;;
    opus) ./configure --host="$host" --prefix="$prefix" --disable-shared --enable-static --disable-doc --disable-extra-programs --disable-asm ;;
    libvpx) export LD="$CC" AS="$CC"; ./configure --target=generic-gnu --prefix="$prefix" --disable-examples --disable-tools --disable-docs --disable-unit-tests --disable-vp9-highbitdepth --enable-pic --disable-vp8-decoder --disable-vp9-decoder ;;
    webp) ./configure --host="$host" --prefix="$prefix" --disable-shared --enable-static --disable-sdl --disable-png --disable-jpeg --disable-tiff --disable-gif --disable-wic --disable-libwebpdemux ;;
    esac
    make -j"$jobs"
    make install
    touch .done
)
if [ "${2:-all}" != ffmpeg ]; then
    pids=""
    for lib in x264 lame opus libvpx webp; do
        build_lib "$lib" > "$lib.log" 2>&1 & pids="$pids $!"
    done
    failed=0
    for p in $pids; do wait "$p" || failed=1; done
    [ "$failed" = 0 ] || exit 1
fi
[ "${2:-all}" != deps ] || exit 0
if [ ! -f "$prefix/lib/libx265.a" ]; then
    (cd "$base"; bash "$scripts/x265.sh" "$abi")
fi
sed -i '' 's/^Libs.private:.*/Libs.private: -lc++_static -lc++abi -lm -ldl -l:libunwind.a/' "$prefix/lib/pkgconfig/x265.pc"
if [ ! -f "$prefix/lib/libaom.a" ]; then
    (cd "$base"; bash "$scripts/aom.sh" "$abi")
fi
if [ ! -f "$prefix/lib/libdav1d.a" ]; then
    mkdir -p dav1d; tar -xf "$base/src/dav1d.tar.xz" -C dav1d --strip-components 1
    cat > android.ini <<EOF
[binaries]
c = '$CC'
ar = '$bin/llvm-ar'
strip = '$bin/llvm-strip'
[host_machine]
system = 'android'
cpu_family = '$arch'
cpu = '$arch'
endian = 'little'
[properties]
needs_exe_wrapper = true
EOF
    meson setup dav1d-build dav1d --cross-file android.ini --default-library static --prefix "$prefix" --libdir lib --buildtype release -Db_staticpic=true -Denable_tests=false -Denable_tools=false -Denable_docs=false -Denable_asm=false
    meson compile -C dav1d-build -j "$jobs"
    meson install -C dav1d-build
fi
mkdir -p ffmpeg; cd ffmpeg
tar -xf "$base/src/ffmpeg.tar.xz" --strip-components 1
./configure --enable-cross-compile --target-os=android --arch="$arch" --cc="$CC" --cxx="$CXX" \
  --ar="$AR" --ranlib="$RANLIB" --nm="$NM" --strip="$STRIP" --pkg-config="$base/host/bin/pkgconf" --pkg-config-flags=--static \
  --extra-cflags="-I$prefix/include -fPIC" --extra-ldflags="-L$prefix/lib -Wl,-z,max-page-size=16384 -pie" \
  --enable-static --disable-shared --enable-pic --disable-debug --disable-doc --disable-ffplay --disable-avdevice \
  --disable-autodetect --disable-network --disable-protocols --enable-protocol=file,pipe --disable-x86asm \
  --disable-demuxer=concat,hls,dash,tty,image2_alias_pix,image2_brender_pix,libmodplug,avisynth,vapoursynth,sbg \
  --enable-zlib --enable-gpl --enable-libx264 --enable-libaom --disable-decoder=libaom_av1 --enable-libdav1d --enable-libx265 --enable-libmp3lame --enable-libopus --enable-libvpx --enable-libwebp \
  --disable-filters --enable-filter=palettegen,paletteuse,showwavespic,scale,format,aformat,aresample,resample,anull,null,trim,atrim,transpose,hflip,vflip,crop,rotate,fps,pad,setsar,volume,pan,aresample,buffer,buffersink,abuffer,abuffersink,amix,split,asplit,setpts,asetpts,thumbnail,apad \
  --disable-encoders --enable-encoder=libaom_av1,libx265,libx264,libmp3lame,libopus,libvpx_vp8,libvpx_vp9,aac,flac,alac,ac3,eac3,wmav2,wmav1,vorbis,pcm_s16le,pcm_s16be,pcm_s24le,pcm_f32le,mp2,adpcm_ima_wav,mpeg4,mpeg1video,mpeg2video,flv,wmv2,gif,apng,png,bmp,tiff,mjpeg,libwebp,libwebp_anim,rawvideo,wrapped_avframe,subrip,webvtt,ass,text,ssa,targa,ppm,qoi,pam,pcx,exr,prores_ks
make -j"$jobs" ffmpeg ffprobe
mkdir -p "$base/out/$abi"
for cmd in ffmpeg ffprobe; do
    "$STRIP" -o "$base/out/$abi/lib$cmd.so" "$cmd"
done
(cd "$base"; bash "$scripts/animation.sh" "$abi")
