#!/usr/bin/env bash
set -euo pipefail

# This produces standalone executables that Android extracts with the JNI libraries.
ndk=$1
output=$(realpath -m "$2")
source_dir=$(mktemp -d)
trap 'rm -rf "$source_dir"' EXIT
revision=f46e514491172d15bd74b4abb1814cd2f05a763e
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"

git -C "$source_dir" init --quiet
git -C "$source_dir" fetch --quiet --depth=1 https://github.com/FFmpeg/FFmpeg.git "$revision"
git -C "$source_dir" checkout --quiet --detach FETCH_HEAD
test "$(git -C "$source_dir" rev-parse HEAD)" = "$revision"
cd "$source_dir"

./configure \
  --target-os=android --arch=aarch64 --enable-cross-compile \
  --cc="$toolchain/aarch64-linux-android24-clang" \
  --cxx="$toolchain/aarch64-linux-android24-clang++" \
  --ar="$toolchain/llvm-ar" --nm="$toolchain/llvm-nm" \
  --ranlib="$toolchain/llvm-ranlib" --strip="$toolchain/llvm-strip" \
  --extra-ldflags="-pie -Wl,-z,max-page-size=16384" \
  --disable-autodetect --disable-network --disable-everything \
  --disable-doc --disable-debug --disable-ffplay --disable-avdevice --enable-small \
  --enable-protocol=file --enable-demuxer=mov,matroska,srt,ass,webvtt \
  --enable-muxer=matroska,srt,ass,image2 --enable-encoder=srt,mjpeg --enable-filter=scale \
  --enable-parser=h264,hevc,av1,vp8,vp9,aac,aac_latm,ac3,dca,flac,mpegaudio,mpeg4video,opus,vorbis \
  --enable-decoder=h264,hevc,av1,vp8,vp9,aac,aac_latm,ac3,eac3,dca,flac,mp3,opus,vorbis,alac,mpeg4,mov_text,subrip,ass,webvtt,dvbsub,dvdsub,pgssub \
  --enable-bsf=aac_adtstoasc,extract_extradata,h264_mp4toannexb,hevc_mp4toannexb
! grep -q "^#define CONFIG_GPL 1" config.h
! grep -q "^#define CONFIG_NONFREE 1" config.h
! grep -q "^#define CONFIG_VERSION3 1" config.h
make -j"$(nproc)" ffmpeg ffprobe
install -D -m 0755 ffmpeg "$output/libcn_ffmpeg.so"
install -D -m 0755 ffprobe "$output/libcn_ffprobe.so"
for tool in "$output/libcn_ffmpeg.so" "$output/libcn_ffprobe.so"; do
  "$toolchain/llvm-strip" --strip-unneeded "$tool"
  header=$("$toolchain/llvm-readelf" -h -l "$tool")
  grep -q "AArch64" <<< "$header"
  grep -q "/system/bin/linker64" <<< "$header"
done
