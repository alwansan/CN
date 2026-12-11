# Android ASS compatibility build

`build-ass-compatible-android.sh` prepares two ARM64 AARs for the CN Android release workflow. It replaces the renderer libraries inside the existing archives; Java/Kotlin APIs, other ABIs, and the original player assets stay in those archives. The workflow supplies their directory through `-PcnPlayerAarDir`.

- `mpv-android-lib` 0.1.12 comes from [Maven Central](https://central.sonatype.com/artifact/io.github.abdallahmehiz/mpv-android-lib/0.1.12). Its Android build recipes come from [abdallahmehiz/mpv-android](https://github.com/abdallahmehiz/mpv-android/tree/96c3507c5fc8eedbf5fff458101cad794392eca7) (wrapper: MIT). The script builds [mpv](https://github.com/mpv-player/mpv/tree/76a5eba991733f41310912c79c60f6c565a77cc9) with the original FFmpeg revision and the GPL configuration. The respective upstream source trees contain their license notices. `mpv-ass-markup.patch` is the source change in CN.
- The ExoPlayer path retains Nuvio's existing AAR and builds `libasskt.so` from [NuvioMedia/nuvio-libass](https://github.com/NuvioMedia/nuvio-libass/tree/16e8ac34112eb77c8b5a0c5c76bc38955deb233c) against its [checksummed edde746/libass 0.18.4 archive](https://github.com/edde746/libass/releases/tag/0.18.4). The archive reports the same renderer revision (`9c936772`) as the original and retains Nuvio's threaded rendering and fast blur settings. See the upstream [attribution](https://github.com/NuvioMedia/nuvio-libass/blob/16e8ac34112eb77c8b5a0c5c76bc38955deb233c/ATTRIBUTION.md). `nuvio-libass-markup.patch` is the source change in CN.

Both changes apply `ass_markup.h` to the text of newly parsed ASS events. The original file or container is never rewritten. Local Gradle builds that omit `cnPlayerAarDir` use the upstream renderer archives.

Run the shared sanitizer test on a host with libass development headers:

```sh
cc -std=c11 -Wall -Wextra -Werror $(pkg-config --cflags libass) \
  native/cn-player/ass_markup_test.c -o /tmp/cn-ass-markup-test
/tmp/cn-ass-markup-test
```
