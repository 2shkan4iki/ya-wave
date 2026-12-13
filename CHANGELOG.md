# Changelog

All notable changes to **YaWave** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0-beta.2.1]

### Mobile Fixes (Android & iOS)

- **Android Startup Crash Fix**: Fixed an immediate `UninitializedPropertyAccessException` (`lateinit property assetStore has not been initialized`) on Android startup by initializing all `AndroidProcessRuntime` properties before launching immediate `Dispatchers.Main.immediate` collectors.
- **iOS Audio Playback Fixes**:
  - Fixed a regression where `play()` left `AVPlayer` paused after pause, audio session interruptions, track completion, or Repeat One by resetting `playbackStartedGen` and tracking initial cue-in application separately.
  - Replaced private `AVURLAssetHTTPHeaderFieldsKey` with public `AVURLAssetHTTPUserAgentKey`, added `HttpTimeout` and streaming `prepareGet` format probing, stopped forcing `audio/flac` MIME overrides onto `flac-mp4` containers, and switched remote fallback caching to bounded disk streaming while allowing FLAC errors to fall back cleanly to MP3.
  - Hardened `MTAudioProcessingTap` (`item.audioMix`) teardown, wrapped CoreAudio C callbacks in `runCatching`, and added automatic tap-free retry if an audio mix fails.
  - Prevented `DownloadLiveActivityManager` from deactivating the shared `AVAudioSession` when keep-alive was never active, stopped keep-alive on foreground return, and added `AVAudioSessionCategoryPlayback` fallback in `configureAudioSession()`.

### Windows Integration

- **Windows SMTC (`SystemMediaTransportControls`)**: Added native Windows media session integration with track metadata, offline-safe cover art thumbnails, playback controls, **real-time timeline position & seek** (`UpdateTimelineProperties` / `PlaybackPositionChangeRequested`, enabling synchronized lyrics in Wallpaper Engine and third-party media widgets), and **Shuffle / AutoRepeatMode** sync.
- **Native Aero Snap & Snap Layouts**: Added Win32 window chrome subclassing (`WM_NCCALCSIZE`, multi-monitor DPI-aware `WM_GETMINMAXINFO`, `WM_NCHITTEST` on frame and Skiko canvas) so dragging the custom title bar snaps to screen edges, opens the Windows 11 Snap Layouts bar, restores smoothly from maximized state, and renders native DWM shadows and rounded corners.
- **Taskbar Thumbnail Toolbar, Jump List & AppUserModelID**:
  - Added `ITaskbarList3` preview buttons (`Previous`, `Play/Pause`, `Next`), dynamic track tooltips, and offline download progress on the taskbar icon.
  - Added `ICustomDestinationList` Jump List quick tasks (`My Wave`, `Liked Tracks`, `Play / Pause`, `Next Track`) with `WM_COPYDATA` single-instance forwarding so actions route to the running window instead of opening duplicates.
  - Unified process and Inno Setup shortcut `AppUserModelID` (`YaWave.Desktop`) for consistent Windows media flyout, taskbar grouping, and Jump List identity.

### Linux Integration

- **Upgraded MPRIS2**: Added `CanSeek`, `SetPosition`, `Seek`, `Seeked` signal emission, `Shuffle`, `LoopStatus`, `Volume` (via `Properties.Set`), `Raise` / `Quit`, Flatpak-aware `DesktopEntry`, and local `file://` cached artwork (`mpris:artUrl`).
- **Desktop Notifications, Dock Progress & Suspend Inhibit**: Added D-Bus track-change notifications (`org.freedesktop.Notifications` with notification replacement, cached cover art, and Pause/Next actions when unfocused), dock download progress (`com.canonical.Unity.LauncherEntry`), and suspend inhibition (`org.freedesktop.ScreenSaver`) during active offline downloads.
- **Single-Instance IPC, Desktop Actions & PipeWire Identity**: Added Unix-socket single-instance command forwarding, `.desktop` quick actions (`My Wave`, `Liked Tracks`, `Play / Pause`, `Next Track`) and `yandexmusic://` handler across AppImage/Arch/Flatpak packages, and `PULSE_PROP_*` metadata so YaWave shows its name and icon in PulseAudio/PipeWire mixers.

### Build, Packaging & CI

- **Linux Packaging**: Updated Flatpak runtime/SDK from EOL `24.08` to `26.08` and added validated AppStream metadata (`io.github.kajitsy.YaWave.appdata.xml`) to AppImage builds.
- **Desktop ProGuard**: Eliminated all 92 duplicate resource/class warnings and the unknown Android-only `coil3.target.GenericViewTarget` note while keeping `joinOutputJars` enabled, and added JNA `Callback`/`Structure` keep rules.
- **Compiler & CI Cleanup**: Upgraded GitHub Actions workflow actions to Node.js 24 versions, set a stable iOS `Shared.framework` bundle ID (`com.yawave.app.shared`), fixed 3 Clang Objective-C warnings in `YWAnimatedArtworkManager.m`, and removed unused `Unit` expressions in `OfflineMusicStore.android.kt` and `LinuxTrayConnectionTest.kt`.

## [1.0.0-beta.2]

### DJ Studio & Playback

- **DJ v2 Engine**: Introduced the new DJ v2 crossover engine with dedicated **DJ Studio** settings, **Auto** and **Manual** modes, full-track dual-analysis planning (JVM, Android, iOS), non-end/non-start cue points, tempo/pitch sync, and live transition curve preview.
- **Dual-Track Mix Map, Transition Markers & Mix Animation**:
  - Added a dual-track mix map showing outgoing/incoming waveforms, cue windows, BPM, gain trim, and vocal-clash score, colored dynamically using each track's artwork palette.
  - Aligned Auto DJ mix-out and mix-in scope windows (`Full Track`, `Club Set`, `Highlights / Party`, `Custom Window`) between `AutoDjPlanner` and the DJ Studio sliders, and filtered structural cues to the configured window.
  - Added a transition-start marker on playback progress bars (desktop bar, mini player, fullscreen player, mobile fullscreen player, and My Wave capsule).
  - Added a toggleable dual-color mix transition animation (in both Appearance and DJ Studio settings) that blends outgoing and incoming track colors across player bars and fullscreen players during transitions.
- **Smooth Transition Audio Fixes**:
  - Eliminated transition crackling/distortion on Desktop (`MpvAudioPlayer` now updates persistent labeled `lavfi` filters via `af-command` instead of rebuilding the filter graph mid-fade, prefers `pipewire,pulse,alsa` on Linux, and caps dual-deck headroom; `FfmpegAudioPlayer` preserves unaligned PCM frame bytes with a carry buffer, synchronizes stream handoff, and increases the audio line buffer).
  - Reduced Android DJ transition jitter/clicks by caching and throttling `Equalizer` IPC and `playbackParams` updates, awaiting `OnSeekCompleteListener` on cue-in, and scaling dual-player headroom.
  - Smoothed iOS DJ transition exit with a wet/dry DSP ramp, awaited `seekToTime` completion on cue-in, deferred full-track analysis during active crossfades, and capped dual-player headroom.
- **Gapless Preload & Track Switching**: Added next-track preloading with previous-track RAM eviction, direct `AVPlayer` promotion on iOS, clean outgoing crossfade stop on switch/seek/pause, and stutter-free switching to locally downloaded files.

### Offline Mode, Downloads & Uncensored Tracks

- **Offline Wave & Automatic Reserves**: Added offline My Wave playback powered by the TinyML interpreter, automatic bounded reserves for Wave and Liked tracks, automatic downloading of fully listened tracks, unlimited storage quota option, offline reaction reconciliation, and account-isolated offline storage.
- **Durable Background Downloads**: Added native background download scheduling (Android WorkManager & iOS `BGProcessingTask`), persistent album/track download queues across relaunches, 2 concurrent non-lossless downloads, resumable `Range` transfers with CDN mirror failover, download progress/completion notifications, and an iOS Dynamic Island / Live Activity download widget.
- **Uncensored & Local Replacement Fixes**:
  - OS background reserve workers now respect the `uncensoredTracks` setting without mutating global state.
  - Downloading tracks with local audio replacements saves the local replacement directly instead of falling back to Yandex streams, and local replacements are no longer shadowed in offline mode.
  - Toggling **Uncensored tracks** now takes effect for already-downloaded tracks while online while still keeping offline playback working when disconnected.
  - Allowed adding deleted and `FckCensorData` tracks to Likes and Playlists, and derived missing track colors from artwork.

### Desktop (Linux & Windows)

- **System Tray & Background Mode**: Closing the window now hides YaWave in the system tray by default and keeps music playing (with play/pause/stop, track switching, like/dislike, show window, and exit controls, including localized D-Bus tray menus and Waybar support on Linux). Closing exits the app if **Keep running in the background** is off or the tray is unavailable.
- **Windows Integration**: Integrated themed window controls directly into the app title area, bundled a checksum-verified FFmpeg decoder for audio/video clips and normalization, and added YaWave name and icon in the Windows Volume Mixer.
- **Linux Packaging**: Added Flatpak bundle packaging alongside AppImage, Arch `.pkg.tar.zst`, AUR `ya-wave-bin`, `.deb`, and `.rpm` distributions.

### Mobile, UI & Performance

- **Android & iOS Polish**: Added Android audio focus & notification ducking, fixed Wave context pill close button hit target, fixed mobile scroll-to-top, resolved iOS widget/XPC main-thread work, and kept desktop bottom player buttons visible on narrow windows.
- **Lyrics & Wave**: Retained plain LRCLIB lyrics and preferred higher-quality matches, respected offline mode in LRCLIB requests, made the Wave bottom bar transparent, and fixed Wave beat-pulse updates and video decoder release while minimized.
- **Memory & Startup Performance**: Shared a single `HttpClient`, bounded image/state/network caches, offloaded download I/O off the main thread, stopped idle animations and disabled beat analysis when unused, tuned JVM G1GC flags, and shrunk desktop/Android release artifacts.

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
