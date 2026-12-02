#!/usr/bin/env bash
# Build the renderer for one APK ABI. Sources are release archives, never vendored binaries.
set -euo pipefail
ndk=$(realpath "${1:?Android NDK r28c path}")
work=$(realpath -m "${2:?Build directory with src and release archives}")
abi=${3:-arm64-v8a}
here=$(cd "$(dirname "$0")" && pwd)
jobs=${JOBS:-4}

case "$abi" in
    arm64-v8a) target=aarch64-linux-android; clang_target=$target ;;
    armeabi-v7a) target=arm-linux-androideabi; clang_target=armv7a-linux-androideabi ;;
    x86) target=i686-linux-android; clang_target=$target ;;
    x86_64) target=x86_64-linux-android; clang_target=$target ;;
    *) printf 'Unsupported ABI: %s\n' "$abi" >&2; exit 1 ;;
esac

(cd "$work" && sha256sum -c "$here/sources.sha256")
src="$work/src"
mkdir -p "$src"
for archive in libass freetype harfbuzz fribidi; do tar -xJf "$work/$archive.tar.xz" -C "$src"; done
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
root="$work/build-$abi"
prefix="$root/install"
mkdir -p "$prefix" "$root/fribidi" "$root/ass" "$root/dist"

common=(-G Ninja -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake"
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON
    -DCMAKE_INSTALL_PREFIX="$prefix" -DBUILD_SHARED_LIBS=OFF)
cmake -S "$src/freetype-2.14.1" -B "$root/freetype" "${common[@]}" \
    -DFT_DISABLE_ZLIB=ON -DFT_DISABLE_BZIP2=ON -DFT_DISABLE_PNG=ON \
    -DFT_DISABLE_HARFBUZZ=ON -DFT_DISABLE_BROTLI=ON
cmake --build "$root/freetype" --target install -j "$jobs"
cmake -S "$src/harfbuzz-11.5.1" -B "$root/harfbuzz" "${common[@]}" \
    -DCMAKE_PREFIX_PATH="$prefix" -DFREETYPE_LIBRARY="$prefix/lib/libfreetype.a" -DFREETYPE_INCLUDE_DIRS="$prefix/include/freetype2" -DFREETYPE_INCLUDE_DIR_ft2build="$prefix/include/freetype2" -DFREETYPE_INCLUDE_DIR_freetype2="$prefix/include/freetype2" -DHB_HAVE_FREETYPE=ON -DHB_BUILD_SUBSET=OFF
cmake --build "$root/harfbuzz" --target install -j "$jobs"

export CC="$bin/${clang_target}26-clang" CXX="$bin/${clang_target}26-clang++"
export AR="$bin/llvm-ar" RANLIB="$bin/llvm-ranlib" STRIP="$bin/llvm-strip"
export CFLAGS='-O2 -fPIC'
# Link FriBidi dynamically. The shared object remains independently replaceable.
(
    cd "$root/fribidi"
    "$src/fribidi-1.0.16/configure" --host="$target" --prefix="$prefix" \
        --enable-shared --disable-static --disable-docs --disable-deprecated
    sed -i "s/-version-info \$(LT_VERSION_INFO)/-avoid-version/" lib/Makefile
    make -C lib -j "$jobs"
    make -C lib install
)
export FREETYPE_CFLAGS="-I$prefix/include/freetype2" FREETYPE_LIBS="$prefix/lib/libfreetype.a"
export FRIBIDI_CFLAGS="-I$prefix/include/fribidi" FRIBIDI_LIBS="$prefix/lib/libfribidi.so"
export HARFBUZZ_CFLAGS="-I$prefix/include/harfbuzz" HARFBUZZ_LIBS="$prefix/lib/libharfbuzz.a"
(
    cd "$root/ass"
    "$src/libass-0.17.5/configure" --host="$target" --prefix="$prefix" \
        --disable-shared --enable-static --disable-fontconfig --disable-directwrite \
        --disable-coretext --disable-require-system-font-provider --disable-asm --disable-libunibreak
    make -j "$jobs"
    make install
)
"$CXX" -std=c++17 -O2 -fPIC -shared -static-libstdc++ -I"$prefix/include" \
    -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL -Wl,--no-undefined \
    -Wl,-soname,libmorphe_nekocap_ass.so "$here/renderer.cpp" \
    "$prefix/lib/libass.a" "$prefix/lib/libharfbuzz.a" "$prefix/lib/libfreetype.a" \
    "$prefix/lib/libfribidi.so" -ljnigraphics -o "$root/dist/libmorphe_nekocap_ass.so"
# Use the linker's SONAME as the APK filename. Android packages names ending in .so.
cp -L "$prefix/lib/libfribidi.so" "$root/dist/libfribidi.so"
"$STRIP" --strip-unneeded "$root"/dist/*.so
"$bin/llvm-readelf" -d -l "$root"/dist/*.so
