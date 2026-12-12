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

verify_exports() {
    local original=$1 replacement=$2 entry=$3 prefix=$4
    unzip -p "$original" "$entry" > "$work/original.so"
    "$toolchain/llvm-nm" -D --defined-only -j "$work/original.so" |
        awk -v p="$prefix" '$0 ~ p' | LC_ALL=C sort > "$work/original-exports"
    "$toolchain/llvm-nm" -D --defined-only -j "$replacement" |
        awk -v p="$prefix" '$0 ~ p' | LC_ALL=C sort > "$work/replacement-exports"
    local missing
    test -s "$work/original-exports"
    missing=$(LC_ALL=C comm -23 "$work/original-exports" "$work/replacement-exports")
    if [ -n "$missing" ]; then
        printf 'Missing exports from %s:\n%s\n' "$entry" "$missing" >&2
        return 1
    fi
}

# Verify the original JNI archive before spending time rebuilding its native library.
mpv_aar="$output/mpv-android-lib-cn.aar"
mpv_artifact=io/github/abdallahmehiz/mpv-android-lib/0.1.12/mpv-android-lib-0.1.12.aar
if ! curl -fsSL --retry 2 "https://repo.maven.apache.org/maven2/$mpv_artifact" -o "$mpv_aar"; then
    curl -fsSL --retry 2 "https://maven-central.storage-download.googleapis.com/maven2/$mpv_artifact" -o "$mpv_aar"
fi
printf '%s  %s\n' bb1a007c545cc7ac3304293ae79866b5361a48449ee7648c4030d5355869effc "$mpv_aar" | sha256sum -c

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
mkdir -p "$work/mpv-archive/jni/arm64-v8a"
cp -L prefix/arm64/lib/libmpv.so "$work/mpv-archive/jni/arm64-v8a/libmpv.so"
patchelf --set-soname libmpv.so "$work/mpv-archive/jni/arm64-v8a/libmpv.so"
"$toolchain/llvm-strip" --strip-unneeded "$work/mpv-archive/jni/arm64-v8a/libmpv.so"
verify_exports "$mpv_aar" "$work/mpv-archive/jni/arm64-v8a/libmpv.so" jni/arm64-v8a/libmpv.so '^mpv_'
(cd "$work/mpv-archive" && zip -q "$mpv_aar" jni/arm64-v8a/libmpv.so)

# Use Nuvio's JNI revision with the same checksummed 0.18.4 archive as CN.
fetch "$work/nuvio-libass" https://github.com/NuvioMedia/nuvio-libass.git 16e8ac34112eb77c8b5a0c5c76bc38955deb233c
git -C "$work/nuvio-libass" apply "$sources/nuvio-libass-markup.patch"
libass_src="$work/nuvio-libass/src/main/cpp"
cp "$sources/ass_markup.h" "$libass_src/cn_ass_markup.h"
cmake -S "$libass_src" -B "$work/libass-build" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-21 -DANDROID_STL=c++_shared
cmake --build "$work/libass-build"
libass_aar="$output/nuvio-libass-cn.aar"
cp "$repo/composeApp/libs/nuvio-libass-release.aar" "$libass_aar"
mkdir -p "$work/libass-archive/jni/arm64-v8a"
cp "$work/libass-build/libasskt.so" "$work/libass-archive/jni/arm64-v8a/libasskt.so"
"$toolchain/llvm-strip" --strip-unneeded "$work/libass-archive/jni/arm64-v8a/libasskt.so"
verify_exports "$libass_aar" "$work/libass-archive/jni/arm64-v8a/libasskt.so" jni/arm64-v8a/libasskt.so '^(Java_|ass_)'
(cd "$work/libass-archive" && zip -q "$libass_aar" jni/arm64-v8a/libasskt.so)
