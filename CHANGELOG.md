# Changelog

All notable changes to **YaWave** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Windows

- The native title bar follows the app theme. Windows 11 also uses the app's caption colors and accent border.
- Windows x64 builds include FFmpeg for audio and video clips. Offline playback and normalization work with the bundled decoder.
- The Windows volume mixer shows the YaWave name and icon during playback.

## [1.0.0-beta.1]

First public beta release of **YaWave** — an unofficial cross-platform Yandex Music client built with Kotlin Multiplatform and Compose Multiplatform.

### Highlights

- **Cross-platform support**: Android, iOS, Linux (AppImage, Arch `.pkg.tar.zst`, `.deb`, `.rpm`), Windows (Inno Setup `.exe`), and macOS (`.dmg`).
- **My Wave & Discovery**: Full "My Wave" experience with mood/genre/character/language tuning, beat-synced canvas visualizer, Trends, Charts, Concerts, Books & Podcasts, and Search.
- **Library & Catalog**: Collection, Liked tracks, Playlists, Albums, Artist pages, "My Artists", Listening History, Dislikes, and pinned items.
- **Audio & Playback**:
  - Multi-band equalizer, loudness normalization, logarithmic volume curve, and audio quality selection.
  - Smooth track crossfade and DJ crossover mode with beat-matching.
  - Fullscreen player with synchronized lyrics (Yandex Music + LRCLIB fallback), queue management, and Ynison sync.
  - System media controls and global hotkeys on desktop.
- **Offline Mode**:
  - Download tracks, albums, playlists, and artist artwork for offline playback.
  - Dedicated Offline hub with filtering, sorting, local search, and automatic offline fallback when there is no network.
- **Customization & Extras**:
  - Light, Dark, and System themes with customizable accent colors.
  - **Slopless** AI-track detection & blocking, **Censorship** controls, ad/promo hiding, and customizable navigation sections.
  - First-run onboarding wizard with animated step transitions.
  - Full Russian and English interface localization.
- **Built-in Updates**:
  - Automatic startup update check with floating notification banner, SHA-256 verification, and in-app download/install support.

### Known Beta Limitations

- This is the first public beta; some edge cases in offline sync, background audio on mobile, or platform packaging may still occur. Feedback and bug reports are welcome in [Issues](https://github.com/2shkan4iki/ya-wave/issues).
