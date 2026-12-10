#!/usr/bin/env bash
set -euo pipefail

ndk=$1
output=$2
sources=$(realpath "$(dirname "$0")")
headers=$(mktemp -d)
trap 'rm -r "$headers"' EXIT

# Public API headers from the libass fork pinned by Nuvio's libass project.
revision=6dc26f5d55be50c23ad2fac714b3cff865a1e922
for header in ass.h ass_types.h; do
    curl -fsSL --retry 3 "https://raw.githubusercontent.com/Laskco/mpvNova-libass/$revision/libass/$header" -o "$headers/$header"
done
"$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android24-clang" \
    -std=c11 -Wall -Wextra -Werror -O2 -fPIC -shared -I "$headers" \
    -Wl,-z,max-page-size=16384 -o "$output/libcn_ass_style.so" "$sources/ass_style.c" -ldl
