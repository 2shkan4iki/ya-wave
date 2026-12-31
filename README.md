<p align="center">
  <img src="assets/branding/yawave-social-preview.png" alt="YaWave" width="100%">
</p>

# YaWave

**English** | [Русский](README.ru.md) | [Telegram](https://t.me/YaWaveApp)

An unofficial cross-platform Yandex Music client built with Kotlin Multiplatform and Compose Multiplatform. One shared codebase for Android, iOS and desktop (Linux, Windows, macOS).

## Features

- Sign-in, home, search, charts, collection, history, "My Wave" with video clips
- Artist, album and playlist pages, "My Artists", dislikes
- Fullscreen Player V2 (FluidGlass stage, adaptive lyrics, selectable cover transitions, 3D drag-to-spin switching) and classic V1
- Cross-platform native C++20 dual-deck audio engine (Oboe / AVAudioEngine / miniaudio + FFmpeg) with EBU R128 loudness normalization, equalizer, DJ crossover, and bass visualizer
- On-device AI (ONNX Runtime): real-time Karaoke vocal separation (Spleeter), DJ beat/key analysis (Beat This! + S-KEY), and lyrics sync (TinyASR), with a Light mode toggle and dedicated AI models storage category
- Cloud Sync (Ynison v2) with multi-device playback handover and remote control
- Rooms: LAN/offline synchronized listening rooms and remote SyncRelay
- Offline mode: download tracks and play without a network
- Progressive edge blur, seasonal themes, app icon variants, Android home screen widgets, and local notifications
- Localized UI (EN/RU), onboarding, built-in update check and download

### Desktop window and system tray

On Windows, the minimize, maximize, restore and close buttons are built into YaWave’s interface. Drag the top of the window to move it. Double-click to maximize or restore it.

By default, closing the window hides YaWave in the system tray and keeps music playing. Click the tray icon to show the window. The tray menu lets you play, pause, stop, skip to the previous or next track, like or dislike the current track, show the window or **Exit** YaWave.

To quit when you close the window, turn off **Settings → System → Keep running in the background**. Closing the window also quits YaWave if the system tray is unavailable.

On Linux with Hyprland and Waybar, add `"tray"` to Waybar’s `modules-right` list and reload the panel. The icon appears automatically even if Waybar starts after YaWave. If the tray disappears while YaWave is hidden, the window reopens.

## Tech stack

- Kotlin 2.4, Compose Multiplatform 1.13
- Ktor (HTTP, WebSocket, and CIO server), kotlinx.serialization, kotlinx.coroutines
- C++20 native dual-deck audio engine (`native-audio-core`) with FFmpeg 7.1.1, Oboe (Android), AVAudioEngine (iOS), and miniaudio (Desktop)
- ONNX Runtime 1.32 for on-device AI (Karaoke, DJ analysis, lyrics sync)
- Coil 3 for images
- Gradle (Kotlin DSL), AGP 9

## Project structure

| Path | Purpose |
| --- | --- |
| `shared/` | Shared code: network, audio, AI, sync, auth, UI, updates |
| `native-audio-core/` | Shared C++20 FFmpeg dual-deck audio engine and analyzer |
| `native-audio/` | Android JNI/Oboe bridge |
| `native-audio-desktop/` | Desktop JNI/miniaudio bridge |
| `androidApp/` | Android app (minSdk 26) and home screen widgets |
| `iosApp/` | iOS app (Xcode) and native audio/ONNX bridges |
| `desktopApp/` | Desktop app (JVM) |
| `packaging/` | AppImage, Arch package, Flatpak, and Windows installer (Inno Setup) builds |
| `assets/branding/` | Logos and banners |
| `tools/` | Theme, icon, and palette generation scripts |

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

# Linux AppImage, Arch Linux, and Flatpak packages
./gradlew :desktopApp:createReleaseDistributable
DIST_DIR="desktopApp/build/compose/binaries/main-release/app/YaWave"
VERSION="$(sed -n 's/^app\.version=//p' gradle.properties)"
./packaging/linux/build-appimage.sh "$DIST_DIR" "$VERSION" dist/linux
./packaging/linux/build-arch-pkg.sh "$DIST_DIR" "$VERSION" dist/linux
./packaging/linux/build-flatpak.sh "$DIST_DIR" "$VERSION" dist/linux
```

Release packages remove unused JVM code. On Linux, install `binutils` to also strip unused native symbols. Outputs are under `desktopApp/build/compose/binaries/main-release/`.

On Windows x64, run `gradlew.bat :desktopApp:createReleaseDistributable` and compile `packaging/windows/yawave.iss` with Inno Setup. Gradle verifies and bundles FFmpeg for playback and video clips. Users can play music without installing mpv or FFmpeg separately. While playing, YaWave appears in the Windows volume mixer.

## Community

News, updates and discussion: [Telegram](https://t.me/YaWaveApp).

## Disclaimer

This project is not affiliated with or endorsed by Yandex. Use at your own risk and in accordance with the service's terms.

## License

YaWave is licensed under [MIT](LICENSE). The Windows installer includes a separate FFmpeg executable under [GPLv3](packaging/windows/ffmpeg/COPYING.GPLv3). See the [FFmpeg notice](packaging/windows/ffmpeg/NOTICE.txt) for build and source details.
