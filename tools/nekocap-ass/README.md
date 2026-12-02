# Experimental NekoCap libass build

Use Android NDK r28c on Linux x86_64, CMake, Ninja, make, pkg-config, curl and xz. The Android minimum ABI API for the native libraries is 26. The Watch overlay requires Android 10 and YouTube 21.15 or later.

Put the following exact release archives in a separate build directory. The build script verifies `sources.sha256`.

| Local file | Source |
|---|---|
| libass.tar.xz | [libass 0.17.5](https://github.com/libass/libass/releases/download/0.17.5/libass-0.17.5.tar.xz) |
| freetype.tar.xz | [FreeType 2.14.1](https://download.savannah.gnu.org/releases/freetype/freetype-2.14.1.tar.xz) |
| harfbuzz.tar.xz | [HarfBuzz 11.5.1](https://github.com/harfbuzz/harfbuzz/releases/download/11.5.1/harfbuzz-11.5.1.tar.xz) |
| fribidi.tar.xz | [FriBidi 1.0.16](https://github.com/fribidi/fribidi/releases/download/v1.0.16/fribidi-1.0.16.tar.xz) |

```sh
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    tools/nekocap-ass/build.sh "$NDK_DIR" "$BUILD_DIR" "$abi"
done
tools/nekocap-ass/stage.sh "$NDK_DIR" "$BUILD_DIR" "$BUILD_DIR/bundle"
./gradlew :patches:buildAndroid -PnekocapAssResources="$BUILD_DIR/bundle"
```

The MPP holds ELF files for each ABI. The Captions patch copies available libraries for ABIs present in the target APK, plus the font and notices. Verify the final APK entries and 16 KiB ELF load alignment. An MPP built without the optional artifacts retains plain captions and reports that raw formats are unavailable.

libass is ISC, HarfBuzz uses a permissive license, and the FreeType build uses the FreeType License. FriBidi is LGPL and is linked as a replaceable, separate shared library. The Android C++ runtime is linked with the NDK notice. Playfair Display is SIL OFL. Keep all notices and exact source and build inputs with any later distribution, including any changes to FriBidi and the ability to replace that library. Obtain service access and content distribution permission separately.

The renderer handles embedded ASS fonts, bundles Playfair Display for the acceptance track, and otherwise uses an Android font fallback. Other custom NekoCap fonts are outside this build. Frame geometry and time come from the watch player's independent session. A worker renders one frame at a time to bounded bitmaps. The raw path accepts only public ASS/SSA from the known NekoCap Parse file origin. The compressed body, decoded script, event count, frame extent and composition work have explicit limits.
