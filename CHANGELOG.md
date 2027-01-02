# Changelog

All notable changes to **YaWave** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0-beta.4.4]

### Performance

- **Mobile UI smoothness & 90/120 Hz Android refresh rate**: Unlocked highest supported display refresh rate on Android (`MainActivity`), reduced `progressiveEdgeBlur` GPU cost on Android and iOS (single blur pass, edge-only `saveLayer` bands, removed duplicate swipe-back blur), switched static mobile player/Wave backdrops from live full-screen `.blur()` to pre-blurred/downscaled bitmaps, disabled desktop-only hover animations in `TrackRow` on touch devices, and eliminated unnecessary recompositions in `MobileTopBar` and `ListPage`.
- **Track download optimization & API rate-limit efficiency**: Offloaded offline queue/collection disk I/O to background dispatchers with debounced queue persistence and catalog refreshes, cached artwork existence checks, eliminated double staging-file copies and duplicate lyrics writes, stopped CDN audio transfers from consuming Yandex API tokens, routed download-time lyrics/artist fetches through download pacing classes with in-flight deduplication and cover/artist caching, and cancelled sibling workers on rate-limit/captcha errors.

### Features

- **Perf overlay telemetry (CPU, GPU, RAM & frame time)**: Added real-time CPU %, GPU usage/memory, RAM usage, and worst frame time (`ms`) across Android, iOS, and Desktop to `DevPerfOverlayPill`.

### Bug Fixes

- **iOS background downloading**: Replaced in-process Ktor downloads and the conflicting silent `AVAudioPlayer` workaround with out-of-process `URLSessionConfiguration.background` transfers, `AppDelegate` `handleEventsForBackgroundURLSession` support, and working `BGProcessingTask` manual queue resumption.
- **New Year theme icon reset & iOS seasonal expiry**: Disabling the New Year theme (or DevTools override) now resets the Winter icon to Default and hides it in the picker; on iOS, `PlatformAppIcon` reliably reconciles and resets `AppIconWinter` after the seasonal window ends (Jan 15) with retries on active/foreground transitions.

### Maintenance

- Updated copyright year in `LICENSE` to `2026-2027`.

## [1.0.0-beta.4.3]

### Performance

- **Higher Yandex API rate limits**: Increased request burst, refill rate, per-class pacing speed, and concurrent request limits in `ApiProtectionGuard` for all account tiers (`Plus`, `Free`, and `Unknown`).

## [1.0.0-beta.4.2]

### Bug Fixes

- **Ad stream substitution detection**: Prioritize `/get-file-info` over legacy `download-info`, reject preview/mismatched-ID streams, and guard offline cache against poisoned short ad files.
- **Rapid track skipping & audio desync**: Immediately pause outgoing audio on non-crossfade track switches without preload hits, debounce rapid skips/metadata fetches, and rollback cancelled rate-limit slots in `ApiProtectionGuard`.
- **Wave queue stability**: Clear pending wave auto-advance on manual navigation and skip transient single-track failures in online My Vibe before degrading to offline wave.

## [1.0.0-beta.4.1]

### Bug Fixes

- **Android ONNX Runtime Release Crash**: Kept `ai.onnxruntime.**` classes and members in Android R8/ProGuard rules (`androidApp/proguard-rules.pro`), fixing a `SIGABRT` JNI crash (`java_class == null` in `GetMethodID` / `convertToTensorInfo`) when running on-device AI models in minified release builds.

## [1.0.0-beta.4]

### On-Device AI, Karaoke & Lyrics Sync

- **Unified ONNX Runtime Engine & Model Manager**: Added a cross-platform on-device ONNX Runtime (`1.32.0`) session engine and AI model manager with ProGuard rules for Desktop, `sqlite3` / `CoreML` linking and nested `onnxruntime.xcframework` extraction on iOS, and a dedicated **AI** settings section.
- **Real-Time Karaoke (Spleeter ONNX)**: Added on-device Spleeter vocal separation and real-time Karaoke stem mixing inside the native audio engine across Android, Desktop, and iOS, with a global, persistent Karaoke toggle.
- **AI DJ Analysis (Beat This! + S-KEY)**: Added on-device Beat This! and S-KEY ONNX track analysis with Camelot Wheel support integrated into `AutoDjPlanner` and `TrackAudioProfile`.
- **On-Device AI Lyrics Sync (TinyASR)**: Added cross-platform TinyASR lyrics alignment with continuous TDT decode, adaptive `blankBias` multi-pass decode for loud mixes, continuous LRC line-span matching (eliminating inter-line pauses), and foreground-only auto-sync.
- **Player AI Menu, Light Mode & Storage**: Consolidated player AI controls into a single `PlayerAiMenu` button styled with the native popover theme (no button backdrop) mirroring all AI toggles including per-line translation; added a Light mode toggle to disable AI features; added **AI models** as a separate category in Storage settings. (Offline ONNX lyrics translation was prototyped during beta.4 and removed.)
- **AI Memory & Stability**: Prevented iOS Jetsam OOM, ONNX/TinyASR crashes, and thread races via `AiInferenceCoordinator`; prevented 1–3 GB Linux native RSS spikes by disabling the ONNX memory arena, tuning glibc malloc, and calling `malloc_trim` across native and Linux packaging scripts; avoided premature Coil `SingletonImageLoader.get` calls on Android/iOS memory warnings.

### Rooms & Remote SyncRelay

- **Remote SyncRelay**: Added a remote `SyncRelay` client with WebSocket transports, a built-in API key, and DevTools override support.
- **Rooms Naming & Lyrics Sync**: Renamed "Offline room" to **Rooms** across localized strings; fixed track lyrics reloading across `SyncRoom` and `CloudSync`, and paused Ynison while hosting a room.

### Fullscreen Player V2 & Cover Transitions

- **Modular Fullscreen Player V2**: Added a new modular Fullscreen Player V2 across Desktop and Mobile (with a V1/V2 menu switcher, a V1 try-new-player promo, and V2 controls integrated into regular Settings):
  - **FluidGlass Stage & Adaptive Lyrics**: Features a FluidGlass stage with decoupled blurred artwork backdrop, frosted video clip rendering, contrast scrims, luminance-adaptive dimmed lyrics backdrop (detecting bright peaks and high-contrast covers), and centered `2+1+2` transport controls.
  - **Unified Bottom Dock & Customization**: Added a scalable desktop bottom dock (default `125%` scale with configurable player size slider and `880dp` max width), bottom-dock progressive blur toggle, button backdrop hide toggle, HUD auto-hide toggle, overlay queue drawer, mobile `SoundSettings` sheet, and persistent lyrics visibility across drawer and track changes.
  - **V2 Cover Transition Styles**: Added selectable cover transitions across Desktop and Mobile — **DepthDissolve** (luminance-shader depth dissolve), **CinemaWipe**, **CoverFlow** (with multi-track scrubbing, mouse wheel scroll, side-cover switching, world-slot keys, and Coil prefetch), and **3D Spin** (gated behind DevTools; forced single-turn 3D spin on mini-players and classic V1).
  - **Interactive 3D Drag & Track Swiping**: Added interactive 3D cover drag-to-spin track switching across PlayerBar, V1, and V2 with damped vsync tracking, velocity-preserving springs, live mix synchronization, fast independent track title/artist transitions, and mobile lyrics title-row track swiping.
- **Player V1 & Lyrics Polish**: Added desktop fullscreen volume control with a top-left hover popup, V1 cinematic blur and swipe transitions, LRCLIB fallback for placeholder lyrics, disabled empty lyrics button, auto-hiding empty lyrics, full-width word-safe lyrics, fixed cover switching and transitions in V2 Cinematic split-lyrics mode, and fixed post-transition cover flashes and active lyrics glow halo clipping.

### Progressive Edge Blur, Wave & UI Redesign

- **Progressive Edge Blur & Edge-to-Edge Layout**: Added progressive edge blur bars and sheets, floating screen-centered headers, top-overscroll clamping, and edge-to-edge scrolling across Desktop and Mobile screens; applied progressive edge blur to mobile swipe-back previews and eliminated swipe-back blur/icon redraw flicker.
- **Redesigned Mobile MiniPlayer**: Reworked `MiniPlayer` into an elevated frosted glass dock with an integrated remote-device banner, inset progress pill, and lively 3D cover spin on track switches.
- **My Wave Redesign & Swipe Engine**: Redesigned the mobile Wave wheel orb backdrop, dome styling, and card layout to match the official app; added full-color artist cutouts (up to 3 silhouettes), full-interface track swiping with smooth pause damping, smooth clip-to-cover transitions, and beat pulse support with media.
- **UI Unification & General Fixes**: Unified Ynison sheets, modals, progress bars, tabs, filters, buttons, and theme tokens; aligned Cloud Sync, Rooms, and DJ settings with app design; grouped root and section Settings layouts logically; refined copy, typography, spacing, AI settings, `PlayerAiMenu`, lyrics sync pills, and Search spacing; eliminated main-thread hangs when opening Search from Wave; added compact gray track version prefixes on narrow widths, mirrored left-aligned submenu popup animations, hid Superb quality for non-Plus accounts, blocked fullscreen pointer pass-through to navigation bars, and restored full playlist queue expansion after app restart.

### Video Clips & Artwork Quality

- **1080p Video Clips & Stream Scoring**: Upgraded fullscreen video clip decoding to 1080p with `FilterQuality.High` and window-adaptive decode sizing, fixed VH 1080p stream scoring, moved desktop clips to the background with smooth crossfades, and eliminated cover flashes when switching between tracks with clips.
- **Sharp Artwork & Real Skia Mipmaps**: Enabled real Skia mipmaps (`strict=false`) with mipmapped `FilterQuality.Medium`, restored `1000×1000` fullscreen cover resolution inside bounded 3-entry caches, and restored sharp list/avatar decode resolution and high-quality `LikesCover`.

### Notifications, Cloud Sync & DevTools

- **Cross-Platform Local Notifications**: Added a **Notifications** settings section with sideloading-safe local alerts across iOS, Android, and Desktop, including per-category seeding, 6-hour mobile defaults, a mobile permission grant row, and a track-switch notification toggle.
- **Simultaneous Multi-Device Playback & Hardware Volume**: Added simultaneous multi-device playback (preventing audio leaks and resetting cleanly on takeover), preserved manual mix/crossfade when Cloud Sync is enabled, redesigned the devices icon, and added a hardware media volume bridge.
- **Persistent DevTools**: Added a 10-tap DevTools unlock with flags persisted across restarts (including a transient Plus toggle and 3D spin option) and drag callbacks on `SettingsSlider`.

### Native Audio Engine, Memory & Performance

- **Major Memory & Off-Heap Leak Fixes**:
  - Fixed a 4 GB off-heap Skia memory leak in video clips, capped FFmpeg/decode buffers, and bounded fullscreen cover caches.
  - Capped Skia and JVM caches, fixed native shader and Skia blur handle leaks, and shared the OkHttp connection pool.
  - Reduced native audio RAM usage and fixed C++, Kotlin, Android, and iOS memory leaks; streamed Android track analysis through the C++ core and pooled `DjDspProcessor` (~3 MB RAM saved).
- **Audio Engine Hardening**: Hardened the C++ resampler, fade ramps, HTTP cancellation/deduplication, DSP, and JNI; fixed `NativeAudioPlayer` races, optimized WSOLA, reused JNI poll buffers, cancelled active or preloading crossfade transitions cleanly on pause, and eliminated Android track transition delay and crackling.
- **UI & Core Throughput**: Deferred edge blur, eliminated animated blur and player recomposition storms, split `LocalTrackMenuCallbacks`, isolated `WavePage` clip layers, added `Lazy` content types, externalized offline lyrics sidecars, throttled offline I/O, offloaded offline removals and widget I/O, preserved coroutine cancellation, fixed sync and queue-expansion races, and added fast paths for preloads and local audio replacements.

### Platform Integration, Build & CI

- **Android, iOS & Desktop Platform Fixes**: Removed duplicate Android `MediaSession`, implemented native audio replacement file pickers on Android and iOS, fixed an iOS keyboard crash, synced keyboard appearance with the app theme, restored winter clear/tinted icons and monochrome Android icon, hardened iOS `BGTask` and audio mutexes, and deduplicated JVM/Android/Skiko helpers while tightening ProGuard rules.
- **CI & iOS Build Pipeline**: Fixed iOS `AssetCache` (`timeIntervalSince1970`) and reverted Coil to `3.6.3` for Kotlin 2.4 KLIB ABI compatibility (excluded from the Skiko compatibility check); skipped Android NDK/CMake setup on desktop/iOS CI jobs and shared the resolved NDK version with `androidApp` so native `.so` stripping uses the preinstalled NDK; cleaned up compiler, Gradle, Xcode, and GitHub Actions warnings; increased the `build-ios` timeout to 90 min (75 min build step) with Kotlin/Native (`~/.konan`) caching and release binary cache flags.

## [1.0.0-beta.3]

### Cloud Sync & Multi-Device Playback (Ynison v2)

- **Real-Time Ynison v2 Sync**: Replaced one-shot shadow reads with a persistent **Ynison v2 WebSocket** session (`Redirector` → `ynison_state.v2.YnisonStateService/PutYnisonState`) synchronizing current track, playback position, play/pause, repeat, shuffle, playback speed, volume, and 150-track windowed queues across Android, Desktop, and iOS.
- **Device Picker, Remote Control & Handover**: Added a cross-platform device picker (`YnisonDevicesSheet` popover on Desktop and bottom sheet on Mobile) and remote-device banners in `PlayerBar`, `MiniPlayer`, `FullscreenPlayer`, and `MobileFullscreenPlayer`. YaWave now appears as a playable device in official Yandex Music apps, supports transferring playback between devices, controlling remote playback and volume, and switching to **Independent Mode (`Private Group`)** or setting a custom device name in Settings.
- **My Wave Session Continuity**: Preserves `wave_queue` / `wave_entity` (`session_id`, seeds, `live_playable_index`, and next recommended track) during handover and extends handed-over sessions seamlessly via `/rotor/session/{id}/tracks`.
- **Listening History & Podcast Progress Sync**: Added `POST /plays` listening telemetry and `POST /streams/progress/save-current` progress syncing for tracks with `rememberPosition`, backed by a retry/dedup delivery outbox, smart passive background disconnect, Safe Mode throttling, and LAN `SyncRoom` coexistence guards.

### Account Protection, Auth & Safe Mode

- **ApiProtectionGuard & Safe Mode**: Added adaptive rate-limit, captcha, and Wave shadowban protection with `AccountProtectionBanner`, Safe Mode UI, opt-in background pacing, session schema v2 (preserving sessions across HTTP 403/429 responses), Plus-gated automatic offline reserves, and a 2-download concurrency cap for non-Plus accounts; removed `PlusUnlocker`.
- **Authentication & Request Signing**: Added `user_code` prefill in device authorization URLs, Desktop login QR code, randomized per-install `device_id`, unified `X-Yandex-Music-Client` headers, and HMAC signing keys matched to the selected client header.

### Unified Native Audio Engine (Cross-Platform)

- **Shared C++20 FFmpeg Dual-Deck Engine**: Replaced legacy platform players with a unified, real-time dual-deck audio engine (`native-audio-core`) powered by reproducible LGPL audio-only **FFmpeg 7.1.1**:
  - **Android**: Migrated from `MediaPlayer` to **Oboe + FFmpeg** with 16KB ELF page alignment and hidden static FFmpeg symbols for `arm64-v8a`.
  - **iOS**: Migrated from `AVPlayer` to **AVAudioEngine + FFmpeg** with automatic Xcode FFmpeg build/cache, HTTP Range streaming, route-change restart handling, and media-services reset recovery.
  - **Desktop (Linux / Windows / macOS)**: Added a **miniaudio + JNI** native audio backend with an in-process 8 kHz mono FFmpeg analyzer, bundled across desktop distributables.
- **EBU R128 Volume Normalization**: Implemented cross-platform EBU R128 loudness normalization and removed the legacy logarithmic volume curve.
- **Playback & Transition Reliability**: Fixed crossfade/preload races, track-switch stutter, WSOLA EOF handling, HE-AAC analysis, silent FFmpeg stderr logging by default (`YAWAVE_FFMPEG_LOG_LEVEL` override), and clean telemetry resets on engine release.

### Offline Rooms & Proximity Sync

- **LAN / Offline Sync Rooms (`yawave-sync`)**: Added synchronized multi-device listening rooms powered by a local Ktor CIO host server (with `Range` audio/cover streaming), protocol version negotiation (`1.0`), monotonic clock drift sync using varispeed (eliminating WSOLA distortion), and dual-deck A/B synchronous crossfade and DJ transitions.
- **Discovery & Joining**: Added mDNS (`JmDNS`), QR code joining, BLE proximity beacon advertising/RSSI detection with a join bottom sheet, Android hotspot fallback, direct LAN join error handling (default port `41731`), and `ACCESS_LOCAL_NETWORK` / BLE / hotspot permission handling on Android and iOS.
- **Room Controls & Compatibility**: Added queue state sync, online/offline track resolution, Wave late-join attach, guest action permissions with host approval dialogs, share-to-room flow, local DJ settings sync, instant off-main-thread room teardown, background room survival with WebSocket reconnect, and Windows Inno Setup optional firewall rule support.

### Player, Wave & Visual Polish

- **Fullscreen 3:4 Dissolving Artwork Player**: Redesigned the fullscreen player with a dissolving 3:4 cover backdrop, progressive blur, luminance-adaptive top bar contrast, smooth backdrop crossfades, and a fullscreen image viewer for album covers, artist photos (with swipe/keyboard gallery browsing), and avatars.
- **Beat-Reactive Fullscreen Wave Aura**: Replaced stroke-based aura lines with a volumetric beat-reactive GPU Wave shader featuring Gaussian clouds, area-faithful cover colors, and seamless blending behind the hero cover.
- **Liquid Mix Transitions**: Reworked dual-track mix transitions into a clean liquid color sweep across player bars and fullscreen players, and fixed manual-skip transitions to start from the live skip position.
- **iOS Hardware Wave Video Clips**: Implemented hardware-accelerated muted Wave video clips on iOS via `AVQueuePlayer` + `AVPlayerLooper`, plus persistent lock-screen animated artwork and cover disk caching.
- **Wave UX & Controls**: Fixed live pill progress, stage height stability, seek capsule expansion, dynamic wheel refreshes, accent-tinted preset icons, and added a configurable **Wave FPS** setting.

### Themes, Icons & Customization

- **Seasonal New Year / Winter Theme**: Added a winter palette (active Dec 25 – Jan 15), shared `WinterSnowOverlay` with pause guards, winter Wave tinting, and winter app icon styling across shell, players, menus, onboarding, and splash screens.
- **Multiplatform App Icon Switcher**: Generated rounded icons in 8 color variants across platforms with an in-app appearance picker and icon-matched splash screen backdrop, aura, and wave colors.
- **Reorganized Settings & Dedicated Storage Screen**: Moved Storage and Error Logs into a new **System** section, added a segmented Storage usage breakdown screen with granular cache cleaners (preserving offline reactions), and added a **Light mode** with automatic desktop Game Mode detection.
- **Slopless & Discovery**: Added proactive AI-track detection with `AiBadge` indicators across player surfaces, a setting to hide AI tracks/artists from lists, and a GitHub submit-track button.

### Platform Integration (Android, iOS & Desktop)

- **Android Home Screen Widgets**: Added `4×2`, `4×1`, and `2×2` home screen widgets and deduplicated widget updates.
- **Desktop System Tray & Navigation**: Added a native Windows tray icon with mouse-wheel volume scroll, live volume label updates & scroll direction tuning on Linux D-Bus tray, `_JAVA_AWT_WM_NONREPARENTING` fix for tiling WMs, mouse side-button navigation fixes on X11/XWayland and Windows, and album card hover overlay actions.
- **Offline & Library Improvements**: Added full offline artist downloading, a parallel downloads slider, always-hidden ads, full-queue expansion from preview lists, scoped scroll restoration with pinned list headers, and removed the iOS `DownloadWidgetExtension` / ActivityKit Live Activity.
- **Windows UI Fix**: Removed the dark titlebar strip inside the desktop content frame.

### Performance & Reliability

- **Startup & Splash**: Preloaded `AppStore` and bootstrap data during splash, removed white flash/post-splash black screen, eliminated splash micro-stutter, and prompted the 451 bypass only on actual HTTP 451 responses.
- **UI & Rendering**: Eliminated high-frequency player recompositions, paused covered bars/idle animations/video clips offscreen and in background, downscaled GPU aura shaders, cached progressive blur, deferred `TrackRow` animations to `graphicsLayer`, added `LazyColumn` keys/content types, and flattened `HistoryPage`.
- **I/O, State & Power**: Split high-frequency playback/download flows, streamed offline downloads, added streaming network sink APIs, offloaded disk/JSON/playback I/O off the main thread, eliminated idle native audio thread wakeups and iOS 20s HEAD polling, gated background `BassTap`, and trimmed Android wake locks.
- **Architecture & Cleanup**: Introduced shared `skikoMain` and `jvmAndAndroidMain` KMP source sets, hoisted `OfflineMusicStore` business logic into `commonMain`, deduplicated shaders, sliders, download buttons, card grids, and Win32 interop, and removed legacy desktop audio fallbacks, dead Kotlin DSP, and obsolete player prototypes.
- **Build & CI**: Added FFmpeg prebuilt caching, 16KB ELF alignment checks, C++ ASan/UBSan tests in CI, ProGuard/R8 fixes for Ktor/JmDNS/enums, and made unsigned iOS IPA builds optional in GitHub Releases.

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

- **Linux Packaging**: Updated Flatpak runtime/SDK from EOL `24.08` to `26.08` and added validated AppStream metadata (`ya-wave.appdata.xml`) to AppImage builds.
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
