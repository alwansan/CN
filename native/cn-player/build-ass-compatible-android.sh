#!/usr/bin/env bash
set -euo pipefail

ndk=$(realpath "$1")
output=$2
sources=$(realpath "$(dirname "$0")")
repo=$(realpath "$sources/../..")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$output"
output=$(realpath "$output")
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"

fetch() {
    git init -q "$1"
    git -C "$1" fetch --depth=1 --no-tags "$2" "$3"
    git -C "$1" checkout -q --detach FETCH_HEAD
}

# Sources and dependency versions matching mpv-android-lib 0.1.12 (Maven Central).
fetch "$work/mpv-android" https://github.com/abdallahmehiz/mpv-android.git 96c3507c5fc8eedbf5fff458101cad794392eca7
cd "$work/mpv-android/buildscripts"
mkdir -p sdk deps
ln -s "$ndk" sdk/android-ndk-r29
fetch deps/mpv https://github.com/mpv-player/mpv.git 76a5eba991733f41310912c79c60f6c565a77cc9
fetch deps/ffmpeg https://github.com/FFmpeg/FFmpeg.git a7522f3fefa719be687f4627631ac6e5e481ef4c
fetch deps/dav1d https://github.com/videolan/dav1d.git b546257f770768b2c88258c533da38b91a06f737
fetch deps/libass https://github.com/libass/libass.git bbb3c7f1570a4a021e52683f3fbdf74fe492ae84
fetch deps/libplacebo https://github.com/haasn/libplacebo.git b2ea27dceb6418aabfe9121174c6dbb232942998
git -C deps/libplacebo submodule update --init --recursive --depth=1
git clone --depth=1 --recurse-submodules --shallow-submodules --branch VER-2-14-1 \
    https://github.com/freetype/freetype.git deps/freetype2
IN_CI=1 ./include/download-deps.sh
git -C deps/mpv apply "$sources/mpv-ass-markup.patch"
cp "$sources/ass_markup.h" deps/mpv/sub/cn_ass_markup.h
./buildall.sh --arch arm64 mpv

# Keep the existing JNI bindings and dependency binaries. The replacement links
# against the same FFmpeg revision (and shared-library version) as the original.
mpv_aar="$output/mpv-android-lib-cn.aar"
curl -fsSL --retry 3 \
    https://repo.maven.apache.org/maven2/io/github/abdallahmehiz/mpv-android-lib/0.1.12/mpv-android-lib-0.1.12.aar \
    -o "$mpv_aar"
mkdir -p "$work/mpv-archive/jni/arm64-v8a"
cp -L prefix/arm64/lib/libmpv.so "$work/mpv-archive/jni/arm64-v8a/libmpv.so"
patchelf --set-soname libmpv.so "$work/mpv-archive/jni/arm64-v8a/libmpv.so"
"$toolchain/llvm-strip" --strip-unneeded "$work/mpv-archive/jni/arm64-v8a/libmpv.so"
(cd "$work/mpv-archive" && zip -q "$mpv_aar" jni/arm64-v8a/libmpv.so)

# Retain the fork revision and threaded renderer present in CN's Nuvio AAR.
fetch "$work/nuvio-libass" https://github.com/NuvioMedia/nuvio-libass.git 3eee31d1afa379099c073ca4158a99b560a44eda
fetch "$work/nuvio-libass/libass" https://github.com/Laskco/mpvNova-libass.git 9c936772ffdaabdd9dc271ef8fc800e5b025a71b
git -C "$work/nuvio-libass" apply "$sources/nuvio-libass-markup.patch"
libass_src="$work/nuvio-libass/src/main/cpp"
cp "$sources/ass_markup.h" "$libass_src/cn_ass_markup.h"
libass_version=0.18.4-laskco-9c93677
ANDROID_NDK_HOME="$ndk" ANDROID_ABIS=arm64-v8a DIST_DIR="$work/libass-dist" \
    bash "$work/nuvio-libass/scripts/libass/build-android.sh"
unzip -q "$work/libass-dist/libass-android-$libass_version.zip" -d "$work/libass-cache"
sed -i "s/set(LIBASS_VERSION \"[^\"]*\")/set(LIBASS_VERSION \"$libass_version\")/" "$libass_src/CMakeLists.txt"
cmake -S "$libass_src" -B "$work/libass-build" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_shared \
    -DLIBASS_CACHE_DIR="$work/libass-cache"
cmake --build "$work/libass-build"
libass_aar="$output/nuvio-libass-cn.aar"
cp "$repo/composeApp/libs/nuvio-libass-release.aar" "$libass_aar"
mkdir -p "$work/libass-archive/jni/arm64-v8a"
cp "$work/libass-build/libasskt.so" "$work/libass-archive/jni/arm64-v8a/libasskt.so"
"$toolchain/llvm-strip" --strip-unneeded "$work/libass-archive/jni/arm64-v8a/libasskt.so"
symbols=$("$toolchain/llvm-nm" -D --defined-only "$work/libass-archive/jni/arm64-v8a/libasskt.so")
grep -q ' T ass_set_threads$' <<< "$symbols"
(cd "$work/libass-archive" && zip -q "$libass_aar" jni/arm64-v8a/libasskt.so)
