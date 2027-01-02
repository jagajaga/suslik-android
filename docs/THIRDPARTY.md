# Third-party components and resources

What the Suslik app is built from. Native libraries are git submodules (`.gitmodules`), Java and Kotlin
libraries are Gradle dependencies (`gradle/libs.versions.toml`, `app/build.gradle.kts`); each keeps its own
licence. Suslik itself is a modified [Telegram X](https://github.com/TGX-Android/Telegram-X) (GPL-3.0-or-later,
see `NOTICE`).

## Kept from Telegram X

* [TDLib](https://github.com/tdlib/td): only its generated object model, `tdlib/src/main/java/org/drinkless/tdlib/TdApi.java` (`tdlib/README.md`). There is no native TDLib and no Telegram connection: the `sus` engine answers the same API
* [LevelDB](https://github.com/google/leveldb) (through [TGX-Android/leveldb](https://github.com/TGX-Android/leveldb)): local data and settings
* `vkryl/*` ([X-Core](https://github.com/TGX-Android/X-Core), [X-Android](https://github.com/TGX-Android/X-Android), [tdlib-utils](https://github.com/TGX-Android/tdlib-utils), [X-Annotation](https://github.com/TGX-Android/X-Annotation)) and [jni-utils](https://github.com/TGX-Android/jni-utils): Telegram X's own support libraries

* [rlottie](https://github.com/TGX-Android/rlottie): fork of the [Samsung library](https://github.com/Samsung/rlottie), animated stickers and emoji, with [pixman](https://gitlab.freedesktop.org/pixman/pixman)
* [lz4](https://github.com/lz4/lz4): cached frames of animations
* [WebP](https://github.com/webmproject/libwebp): WebP images

* [AndroidX Media](https://github.com/androidx/media) (ExoPlayer, Transformer): audio and video playback, video compression
* [libvpx](https://chromium.googlesource.com/webm/libvpx): VP9 decoding
* [flac](https://xiph.org/flac): FLAC decoding
* [FFmpeg](https://ffmpeg.org): GIF playback and the FFmpeg ExoPlayer extension
* [libyuv](https://chromium.googlesource.com/libyuv/libyuv): pixel format conversion
* [opus](https://gitlab.xiph.org/xiph/opus), [opusfile](https://gitlab.xiph.org/xiph/opusfile), [ogg](https://gitlab.xiph.org/xiph/ogg): voice notes

* [AndroidX](https://developer.android.com/jetpack/androidx): basic Android components, CameraX, WorkManager, WebKit, Biometric
* [Google Play services](https://developers.google.com/android/guides/releases) (base only) and [Firebase Messaging](https://firebase.google.com/support/release-notes/android): Google push (no Analytics)
* [OkHttp](https://github.com/square/okhttp): HTTP and WebSocket (also the `sus` engine and `meetingsync/core`)
* [Transcoder](https://github.com/natario1/Transcoder): video compression on old Android versions
* [ReLinker](https://github.com/KeepSafe/ReLinker): loading native libraries on old Android versions
* [Konfetti](https://github.com/DanielMartinus/Konfetti): confetti animation
* [sunrisesunsetlib-java](https://github.com/mikereedell/sunrisesunsetlib-java): automatic night mode
* [subsampling-scale-image-view](https://github.com/davemorrissey/subsampling-scale-image-view): large images
* [mp4parser](https://github.com/sannies/mp4parser): MP4 metadata

* [Google Sans](https://fonts.google.com/specimen/Google+Sans): the app's typeface, `app/src/main/assets/fonts/GoogleSans-*.ttf` (static cuts of the variable font), under the [SIL Open Font License 1.1](https://openfontlicense.org)
* [Material Symbols Rounded](https://github.com/google/material-design-icons): the symbols of rows, cards and avatars, `app/src/main/assets/fonts/Symbols-*.ttf` (a subset, filled and outlined), under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)
* [Google's Material Icons](https://fonts.google.com/icons): most of the icons
* [Material Design Icons](https://pictogrammers.com/library/mdi/): various icons by [Austin Andrews](https://twitter.com/Templarian), [Yasmina Lembachar](https://twitter.com/belledeboheme), [Haley Halcyon](https://twitter.com/itsspelledhaley), [Michael Richins](https://twitter.com/MrGrigri)

* [Diff-Match-Patch](https://github.com/google/diff-match-patch): [source code](/app/src/main/java/org/thunderdog/challegram/core/DiffMatchPatch.java)
* [RTL View Pager](https://github.com/diego-gomez-olvera/RtlViewPager): [source code](/app/src/main/java/org/thunderdog/challegram/widget/rtl/RtlViewPager.java)
* [svg-android](https://github.com/japgolly/svg-android): [source code](/app/src/main/java/org/thunderdog/challegram/loader/svg)

## Added by Suslik

* [MapLibre Native](https://github.com/maplibre/maplibre-native): the meetings map
* [Lucide](https://lucide.dev): the icons a bot can name in a drawn answer (`sus/src/main/resources/lucide.json`; [ISC and, for those from Feather, MIT](/sus/src/main/resources/lucide-LICENSE))
* [Material Symbols Rounded](https://fonts.google.com/icons): the same icons in the app's own set (`app/src/main/assets/fonts/Symbols-Views-*.ttf`, which Lucide name is which: `ui/ViewSymbols.kt`; Apache 2.0)
* [AndroidX Credentials](https://developer.android.com/jetpack/androidx/releases/credentials): passkeys through Credential Manager
* `meetingsync/core`: meetings server client, folder watcher and resumable uploader, from the meeting-sync project (`meetingsync/README.md`)

Removed with Telegram's features: libtgvoip and tgcalls (calls), Play Core (store updates), Google Maps and
location, the YouTube player, ZXing.
