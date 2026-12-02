#!/usr/bin/env bash
# Assemble the Gradle resource directory after build.sh has run for each ABI.
set -euo pipefail
ndk=$(realpath "${1:?Android NDK r28c path}")
work=$(realpath "${2:?Build directory}")
out=$(realpath -m "${3:?Gradle resource directory}")/nekocap-ass
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$out/licenses"
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    mkdir -p "$out/lib/$abi"
    install -m 644 "$work/build-$abi/dist/"*.so "$out/lib/$abi/"
done
src="$work/src"
install -m 644 "$src/libass-0.17.5/COPYING" "$out/licenses/libass.txt"
install -m 644 "$src/fribidi-1.0.16/COPYING" "$out/licenses/fribidi.txt"
install -m 644 "$src/harfbuzz-11.5.1/COPYING" "$out/licenses/harfbuzz.txt"
install -m 644 "$src/freetype-2.14.1/docs/FTL.TXT" "$out/licenses/freetype.txt"
install -m 644 "$ndk/NOTICE" "$out/licenses/android-ndk.txt"
install -m 644 "$here/sources.sha256" "$out/licenses/sources.sha256"
base=https://raw.githubusercontent.com/google/fonts/f4f3b47f2c7e88edeb26d0127d314f75be2b1bb3/ofl/playfairdisplay
curl --fail --location --max-time 30 "$base/PlayfairDisplay%5Bwght%5D.ttf" -o "$out/playfair-display.ttf"
curl --fail --location --max-time 30 "$base/OFL.txt" -o "$out/licenses/playfair-display.txt"
(cd "$out" && sha256sum -c <<'HASHES'
c40f2293766a503bc70cce9e512ef844a4ccb7cbcde792fe2ea31d191917d8d6  playfair-display.ttf
566be814f8e96e93dfa16101331557eb6b5467e9e03f627c0910fe93ca12300e  licenses/playfair-display.txt
HASHES
)
