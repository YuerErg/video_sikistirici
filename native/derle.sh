#!/usr/bin/env bash
# FFmpeg + x265'i resmî kaynaklarından Android için tek dosyalık program olarak derler.
# Kullanım: native/derle.sh arm64-v8a|x86_64
# Çıktı: app/src/main/jniLibs/<abi>/libffmpeg.so  (adı ".so", çünkü Android yalnızca
# böyle adlandırılan dosyaları çalıştırılabilir klasöre çıkarır; aslında bir programdır.)
set -euo pipefail
ABI=$1
X265_TAG=4.4
X265_COMMIT=8a37c0476b0399002f45c371bfafaea1c3176838
FFMPEG_TAG=n9.0.3
API=26

KOK=$(cd "$(dirname "$0")/.." && pwd)
IS=${IS:-/tmp/native-$ABI}
OUT=$KOK/app/src/main/jniLibs/$ABI
NDK=${ANDROID_NDK_LATEST_HOME:-$ANDROID_NDK_HOME}
TC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
case $ABI in
  arm64-v8a) ARCH=aarch64; X265_ARCH=(-DCROSS_COMPILE_ARM64=1 -DENABLE_SVE=OFF -DENABLE_SVE2=OFF -DENABLE_SVE2_BITPERM=OFF) ;;
  x86_64)    ARCH=x86_64;  X265_ARCH=() ;;
  *) echo "Bilinmeyen ABI: $ABI"; exit 1 ;;
esac
CC=$TC/$ARCH-linux-android$API-clang
CXX=$CC++
echo "NDK: $(grep Revision "$NDK/source.properties")"
mkdir -p "$IS" "$OUT"; cd "$IS"

[ -d x265 ] || git -c advice.detachedHead=false clone -q --depth 1 --branch $X265_TAG https://github.com/Multicorewareinc/x265
[ "$(git -C x265 rev-parse HEAD)" = $X265_COMMIT ] || { echo "x265 kaynağı beklenen sürüm değil"; exit 1; }
[ -d ffmpeg ] || git -c advice.detachedHead=false clone -q --depth 1 --branch $FFMPEG_TAG https://github.com/FFmpeg/FFmpeg ffmpeg

x265() { # klasör, ek ayarlar
  local d=$1; shift
  cmake -S x265/source -B "$d" -G Ninja \
    -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=$ARCH \
    -DCMAKE_C_COMPILER="$CC" -DCMAKE_CXX_COMPILER="$CXX" -DCMAKE_ASM_COMPILER="$CC" \
    -DCMAKE_AR="$TC/llvm-ar" -DCMAKE_RANLIB="$TC/llvm-ranlib" \
    -DCMAKE_FIND_ROOT_PATH="$TC/../sysroot" -DCMAKE_FIND_ROOT_PATH_MODE_LIBRARY=ONLY -DCMAKE_FIND_ROOT_PATH_MODE_INCLUDE=ONLY \
    -DCMAKE_BUILD_TYPE=Release -DENABLE_SHARED=OFF -DENABLE_CLI=OFF -DENABLE_LIBNUMA=OFF -DENABLE_PIC=ON \
    "${X265_ARCH[@]}" "$@"
  cmake --build "$d"
}
# HDR videolar 10 bittir; iki derinlik tek kitaplıkta birleşir.
x265 b10 -DHIGH_BIT_DEPTH=ON -DEXPORT_C_API=OFF
x265 b8 -DEXTRA_LIB=x265_main10 -DLINKED_10BIT=ON
P=$IS/kur; mkdir -p "$P/lib/pkgconfig" "$P/include"
cp b8/libx265.a "$P/lib/libx265_main.a"; cp b10/libx265.a "$P/lib/libx265_main10.a"
rm -f "$P/lib/libx265.a"
(cd "$P/lib" && printf 'CREATE libx265.a\nADDLIB libx265_main.a\nADDLIB libx265_main10.a\nSAVE\nEND\n' | "$TC/llvm-ar" -M)
cp x265/source/x265.h b8/x265_config.h "$P/include/"
cat > "$P/lib/pkgconfig/x265.pc" <<PC
Name: x265
Description: x265
Version: $X265_TAG
Libs: -L$P/lib -lx265 -lc++_static -lc++abi -lm -ldl
Cflags: -I$P/include
PC

mkdir -p fb && cd fb
PKG_CONFIG_LIBDIR=$P/lib/pkgconfig ../ffmpeg/configure \
  --target-os=android --arch=$ARCH --enable-cross-compile --cc="$CC" --cxx="$CXX" \
  --ar="$TC/llvm-ar" --ranlib="$TC/llvm-ranlib" --nm="$TC/llvm-nm" --strip="$TC/llvm-strip" \
  --pkg-config=pkg-config --enable-gpl --enable-libx265 \
  --disable-autodetect --enable-zlib --disable-doc --disable-debug --disable-programs --enable-ffmpeg \
  --disable-network --disable-avdevice --disable-encoders --enable-encoder=libx265,aac,wrapped_avframe \
  --disable-muxers --enable-muxer=mp4,null --disable-protocols --enable-protocol=file,pipe \
  --extra-ldflags="-static -Wl,-z,max-page-size=16384" \
  || { tail -40 ffbuild/config.log; exit 1; }
make -j"$(nproc)" ffmpeg
"$TC/llvm-strip" -s -o "$OUT/libffmpeg.so" ffmpeg
ls -l "$OUT/libffmpeg.so"; file "$OUT/libffmpeg.so"
