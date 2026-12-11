# Android ASS compatibility build

`build-ass-compatible-android.sh` prepares two ARM64 AARs for the CN Android release workflow. It replaces the renderer libraries inside the existing archives; Java/Kotlin APIs, other ABIs, and the original player assets stay in those archives. The workflow supplies their directory through `-PcnPlayerAarDir`.

- `mpv-android-lib` 0.1.12 comes from [Maven Central](https://central.sonatype.com/artifact/io.github.abdallahmehiz/mpv-android-lib/0.1.12). Its Android build recipes come from [abdallahmehiz/mpv-android](https://github.com/abdallahmehiz/mpv-android/tree/96c3507c5fc8eedbf5fff458101cad794392eca7) (wrapper: MIT). The script builds [mpv](https://github.com/mpv-player/mpv/tree/76a5eba991733f41310912c79c60f6c565a77cc9) with the original FFmpeg revision and the GPL configuration. The respective upstream source trees contain their license notices. `mpv-ass-markup.patch` is the source change in CN.
- The ExoPlayer path retains Nuvio's existing AAR and builds `libasskt.so` from [NuvioMedia/nuvio-libass](https://github.com/NuvioMedia/nuvio-libass/tree/3eee31d1afa379099c073ca4158a99b560a44eda) with [mpvNova-libass 0.18.4](https://github.com/Laskco/mpvNova-libass/tree/9c936772ffdaabdd9dc271ef8fc800e5b025a71b), the revision found in CN's original renderer. The build uses Nuvio's dependency recipes and preserves the threaded renderer. See the upstream [attribution](https://github.com/NuvioMedia/nuvio-libass/blob/3eee31d1afa379099c073ca4158a99b560a44eda/ATTRIBUTION.md) and the fork's `COPYING`. `nuvio-libass-markup.patch` is the source change in CN.

Both changes apply `ass_markup.h` to the text of newly parsed ASS events. The original file or container is never rewritten. Local Gradle builds that omit `cnPlayerAarDir` use the upstream renderer archives.

Run the shared sanitizer test on a host with libass development headers:

```sh
cc -std=c11 -Wall -Wextra -Werror $(pkg-config --cflags libass) \
  native/cn-player/ass_markup_test.c -o /tmp/cn-ass-markup-test
/tmp/cn-ass-markup-test
```
