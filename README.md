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
./gradlew :desktopApp:packageDeb      # Debian/Ubuntu
./gradlew :desktopApp:packageRpm      # Fedora/openSUSE
./gradlew :desktopApp:packageDmg      # macOS
./packaging/linux/build-appimage.sh   # AppImage
./packaging/linux/build-arch-pkg.sh   # Arch Linux
```

The Windows installer is built with Inno Setup from `packaging/windows/yawave.iss`.

## Disclaimer

This project is not affiliated with or endorsed by Yandex. Use at your own risk and in accordance with the service's terms.

## License

[MIT](LICENSE)
