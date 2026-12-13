<p align="center">
  <img src="assets/branding/yawave-social-preview.png" alt="YaWave" width="100%">
</p>

# YaWave

**English** | [Русский](README.ru.md)

An unofficial cross-platform Yandex Music client built with Kotlin Multiplatform and Compose Multiplatform. One shared codebase for Android, iOS and desktop (Linux, Windows, macOS).

## Features

- Sign-in, home, search, charts, collection, history, "My Wave"
- Artist, album and playlist pages, "My Artists", dislikes
- Player with equalizer, DJ crossover and bass visualizer
- Offline mode: download tracks and play without a network
- Localized UI, onboarding
- Built-in update check and download

## Tech stack

- Kotlin 2.4, Compose Multiplatform 1.13
- Ktor (HTTP and WebSocket), kotlinx.serialization, kotlinx.coroutines
- Coil 3 for images
- Gradle (Kotlin DSL), AGP 9

## Project structure

| Path | Purpose |
| --- | --- |
| `shared/` | Shared code: network, audio, auth, UI, updates |
| `androidApp/` | Android app (minSdk 26) |
| `iosApp/` | iOS app (Xcode) and downloads widget |
| `desktopApp/` | Desktop app (JVM) |
| `packaging/` | AppImage, Arch package and Windows installer (Inno Setup) builds |
| `assets/branding/` | Logos and banners |
| `tools/` | Theme and palette generation scripts |

## Build and run

Requires JDK 17+ (the toolchain is resolved automatically). Android needs the Android SDK; iOS needs macOS and Xcode.

```bash
# Desktop
./gradlew :desktopApp:run

# Android (debug APK)
./gradlew :androidApp:assembleDebug

# Shared module tests
./gradlew :shared:jvmTest
```

iOS: open `iosApp/iosApp.xcodeproj` in Xcode and run.

### Desktop packages

```bash
./gradlew :desktopApp:packageReleaseDeb  # Debian/Ubuntu
./gradlew :desktopApp:packageReleaseRpm  # Fedora/openSUSE
./gradlew :desktopApp:packageReleaseDmg  # macOS

# Linux AppImage and Arch Linux packages
./gradlew :desktopApp:createReleaseDistributable
DIST_DIR="desktopApp/build/compose/binaries/main-release/app/YaWave"
VERSION="$(sed -n 's/^app\.version=//p' gradle.properties)"
./packaging/linux/build-appimage.sh "$DIST_DIR" "$VERSION" dist/linux
./packaging/linux/build-arch-pkg.sh "$DIST_DIR" "$VERSION" dist/linux
```

Release packages remove unused JVM code. On Linux, install `binutils` to also strip unused native symbols. Outputs are under `desktopApp/build/compose/binaries/main-release/`.

On Windows x64, run `gradlew.bat :desktopApp:createReleaseDistributable` and compile `packaging/windows/yawave.iss` with Inno Setup. Gradle verifies and bundles FFmpeg for playback and video clips. Users can play music without installing mpv or FFmpeg separately. While playing, YaWave appears in the Windows volume mixer.

## Disclaimer

This project is not affiliated with or endorsed by Yandex. Use at your own risk and in accordance with the service's terms.

## License

YaWave is licensed under [MIT](LICENSE). The Windows installer includes a separate FFmpeg executable under [GPLv3](packaging/windows/ffmpeg/COPYING.GPLv3). See the [FFmpeg notice](packaging/windows/ffmpeg/NOTICE.txt) for build and source details.
