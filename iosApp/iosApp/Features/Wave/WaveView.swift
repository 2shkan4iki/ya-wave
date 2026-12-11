import AVFoundation
import SwiftUI
import Shared

struct WaveView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings
    let onOpenPlayer: () -> Void

    @State private var isTuneSheetPresented: Bool = false
    @State private var resolvedVideoClipURL: URL?
    @State private var wheelBurstTick: Int = 0
    @Environment(\.colorScheme) private var colorScheme

    private var selectedItem: WheelItem? {
        uiState.wave.selectedItem
    }

    private var isWavePlaying: Bool {
        uiState.player.isWaveQueue && uiState.player.isPlaying
    }

    private var currentWaveTrack: Track? {
        uiState.player.currentTrack
    }

    private var prevCandidate: Track? {
        store.prevTrackCandidate()
    }

    private var nextCandidate: Track? {
        store.nextTrackCandidate()
    }

    private var activeTitle: String {
        let raw = selectedItem?.name ?? ""
        if raw.isEmpty {
            return strings.myWave
        }
        return AppStringsKt.localizeWaveText(text: raw, lang: uiState.lang)
    }

    private var activeSubtitle: String {
        let raw = selectedItem?.description_ ?? ""
        guard !raw.isEmpty else { return "" }
        return AppStringsKt.localizeWaveText(text: raw, lang: uiState.lang)
    }

    private var palette: [Color] {
        YaWaveColors.auraPalette(for: uiState.activeWaveColor)
    }

    private var primaryWaveColor: Color {
        palette.first ?? YaWaveColors.accentColor(for: uiState)
    }

    private var isUsingDuoStation: Bool {
        guard let item = selectedItem else { return false }
        return item.covers.count >= 2 || item.seeds.contains { $0.contains("multivibe") }
    }

    var body: some View {
        ZStack {
            waveBackdrop
                .ignoresSafeArea()

            ScrollView(showsIndicators: false) {
                VStack(spacing: 20) {
                    Spacer(minLength: 10)

                    waveHeroSection

                    if !uiState.wave.wheel.isEmpty {
                        MobileHorizontalWaveArcWheel(
                            items: uiState.wave.wheel,
                            selectedIndex: Int(uiState.wave.selectedWheelIndex),
                            isPlaying: isWavePlaying,
                            lang: uiState.lang,
                            burstTick: wheelBurstTick,
                            cutoutColor: .black,
                            onSelect: { index, shouldPlay in
                                wheelBurstTick += 1
                                store.selectWheelItem(index: Int32(index))
                                if shouldPlay {
                                    let item = uiState.wave.wheel[index]
                                    store.playWave(
                                        seedOverride: item.seeds.isEmpty ? nil : item.seeds,
                                        titleOverride: item.name.isEmpty ? nil : item.name,
                                        headerOverride: strings.myWave
                                    )
                                }
                            }
                        )
                    }

                    if let error = uiState.wave.error, !error.isEmpty {
                        errorBanner(error)
                            .padding(.horizontal, 20)
                    }

                    Spacer(minLength: 28)
                }
                .frame(maxWidth: .infinity)
            }
            .refreshable {
                store.loadWave()
            }
        }
        .navigationTitle(strings.navWave)
        .navigationBarTitleDisplayMode(.inline)
        .photosTopBarBlur(extraHeight: 54, blurRadius: 18)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    store.loadWaveSettings()
                    isTuneSheetPresented = true
                } label: {
                    Image(systemName: "slider.horizontal.3")
                        .frame(width: 36, height: 36)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(strings.tuneWave)
            }
        }
        .sheet(isPresented: $isTuneSheetPresented) {
            WaveTuneSheetView(
                uiState: uiState,
                store: store,
                strings: strings
            )
        }
        .onAppear {
            if uiState.wave.wheel.isEmpty && !uiState.wave.loading {
                store.loadWave()
            }
        }
        .task(id: "\(uiState.waveVideoClips)-\(uiState.player.currentTrack?.id ?? "")") {
            guard uiState.waveVideoClips, let track = uiState.player.currentTrack else {
                resolvedVideoClipURL = nil
                return
            }
            let fetched = try? await store.resolveWaveClipUrl(track: track)
            if !Task.isCancelled {
                if let fetched, !fetched.isEmpty, let url = URL(string: fetched) {
                    resolvedVideoClipURL = url
                } else {
                    resolvedVideoClipURL = nil
                }
            }
        }
    }

    // MARK: - Wave Backdrop (Video Clip / Procedural Wave / Aura)

    @ViewBuilder
    private var waveBackdrop: some View {
        ZStack {
            Color(.systemBackground)

            if uiState.waveTrackCover, let cover = currentWaveTrack?.cover, !cover.isEmpty {
                GeometryReader { geo in
                    let side = max(geo.size.width, geo.size.height, 1)
                    Color.clear
                        .overlay {
                            CoverArtView(uri: cover, size: side, cornerRadius: 0)
                                .scaleEffect(1.28)
                                .blur(radius: 56)
                                .opacity(0.32)
                        }
                        .clipped()
                }
            }

            if uiState.waveAnimationStyle == .original {
                OriginalVibeView(
                    activeColor: uiState.activeWaveColor,
                    isPlaying: uiState.player.isPlaying,
                    motionEnabled: uiState.waveMotion,
                    beatReactive: uiState.waveAuraPulse,
                    likeTriggerCount: uiState.likedTrackIds.count,
                    centerYFraction: 0.38,
                    opacity: 0.92
                )
            } else {
                WaveAuraBackgroundView(
                    palette: palette,
                    trackCoverUri: nil,
                    isPlaying: uiState.player.isPlaying,
                    motionEnabled: uiState.waveMotion,
                    auraPulseEnabled: uiState.waveAuraPulse,
                    pulseSharpness: Double(uiState.playerPulseSharpness) / 100.0
                )
            }

            if uiState.waveVideoClips, let videoURL = resolvedVideoClipURL {
                LoopingWaveVideoView(url: videoURL)
                    .opacity(0.72)
                    .overlay(
                        LinearGradient(
                            colors: [
                                Color.black.opacity(colorScheme == .dark ? 0.36 : 0.28),
                                Color.black.opacity(0.18),
                                Color.black.opacity(colorScheme == .dark ? 0.56 : 0.44),
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .transition(.opacity)
            }
        }
    }

    // MARK: - Hero Stage & Under-Wave Player (Items 9, 10, 11, 24)

    private var waveHeroSection: some View {
        let track = currentWaveTrack
        let canSwipePrev = prevCandidate != nil
        let canSwipeNext = nextCandidate != nil || (uiState.player.isWaveQueue && track != nil)

        return VStack(spacing: 16) {
            // Header & Station Title
            VStack(spacing: 4) {
                HStack(spacing: 6) {
                    if isUsingDuoStation, let item = selectedItem, !item.covers.isEmpty {
                        DuoAvatarsView(
                            covers: item.covers,
                            size: 26,
                            cutoutColor: .black
                        )
                    } else {
                        Image(systemName: "waveform")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(primaryWaveColor)
                    }
                    Text(strings.myWave)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .singleLineButtonLabel()
                }

                Text(activeTitle)
                    .font(.system(size: 32, weight: .bold))
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
                    .padding(.horizontal, 24)

                if !activeSubtitle.isEmpty {
                    Text(activeSubtitle)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                        .padding(.horizontal, 28)
                }
            }

            // Centerpiece (Cover when playing in wave OR Big Yandex Yellow Play button when paused)
            // + Under-Wave Track Pill inside horizontal swipe deck [prev, current, next]
            if let track {
                TrackSwipeDeck(
                    trackKey: track.id,
                    canSwipePrevious: canSwipePrev,
                    canSwipeNext: canSwipeNext,
                    spacing: 24,
                    onPrevious: { store.skipToPrevTrack() },
                    onNext: { store.nextTrack() }
                ) { relativeOffset in
                    switch relativeOffset {
                    case -1:
                        if let prev = prevCandidate {
                            waveStageSlide(track: prev, isActiveCard: false)
                        } else {
                            Color.clear
                        }
                    case 1:
                        if let next = nextCandidate {
                            waveStageSlide(track: next, isActiveCard: false)
                        } else if uiState.player.isWaveQueue {
                            waveNextPlaceholderSlide
                        } else {
                            Color.clear
                        }
                    default:
                        waveStageSlide(track: track, isActiveCard: true)
                    }
                }
                .frame(height: 294)
            } else {
                waveIdleCenterStage
                    .frame(height: 256)
            }

            waveTunePill
        }
    }

    private var waveTunePill: some View {
        let badgeCount = uiState.wave.selectedSettings.count
        return Button {
            if uiState.wave.settingGroups.isEmpty {
                store.loadWaveSettings()
            }
            isTuneSheetPresented = true
        } label: {
            Group {
                if badgeCount > 0 {
                    HStack(spacing: 6) {
                        Image(systemName: "sparkles")
                            .font(.system(size: 14, weight: .semibold))
                        Text(strings.tuneWaveWithCount(count: Int32(badgeCount)))
                            .font(.caption.weight(.semibold))
                            .singleLineButtonLabel()
                    }
                    .foregroundStyle(.primary.opacity(0.86))
                    .padding(.horizontal, 14)
                    .frame(height: 36)
                    .adaptiveGlass(in: Capsule(), interactive: true)
                } else {
                    Image(systemName: "sparkles")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(.primary.opacity(0.68))
                        .frame(width: 38, height: 38)
                        .adaptiveGlass(in: Circle(), interactive: true)
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(strings.tuneWave)
    }

    private var waveNextPlaceholderSlide: some View {
        VStack(spacing: 20) {
            ZStack {
                if uiState.waveAnimationStyle != .original {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    primaryWaveColor.opacity(0.45),
                                    (palette.count > 1 ? palette[1] : primaryWaveColor).opacity(0.18),
                                    .clear,
                                ],
                                center: .center,
                                startRadius: 28,
                                endRadius: 150
                            )
                        )
                        .frame(width: 260, height: 260)
                        .blur(radius: 14)
                }

                if !uiState.waveTrackCover {
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .fill(Color.primary.opacity(0.10))
                        .frame(width: 172, height: 172)
                        .overlay {
                            Image(systemName: "waveform")
                                .font(.system(size: 40, weight: .semibold))
                                .foregroundStyle(.secondary)
                        }
                }
            }
            .frame(height: 192)

            HStack(spacing: 8) {
                Image(systemName: "sparkles")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                Text(strings.next)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .padding(.horizontal, 18)
            .frame(height: 46)
            .adaptiveGlass(in: Capsule(), interactive: false)
            .padding(.horizontal, 20)
        }
    }

    @ViewBuilder
    private func waveStageSlide(track: Track, isActiveCard: Bool) -> some View {
        let shouldShowStageCover = !uiState.waveTrackCover
        let showCoverStage = (isWavePlaying || !isActiveCard) && shouldShowStageCover
        let showPlayButton = !isWavePlaying && isActiveCard
        let isLiked = uiState.likedTrackIds.contains(track.id)

        VStack(spacing: 20) {
            ZStack {
                if uiState.waveAnimationStyle != .original {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    primaryWaveColor.opacity(0.62),
                                    (palette.count > 1 ? palette[1] : primaryWaveColor).opacity(0.28),
                                    .clear,
                                ],
                                center: .center,
                                startRadius: 28,
                                endRadius: 158
                            )
                        )
                        .frame(width: 286, height: 286)
                        .blur(radius: 14)
                } else {
                    Color.clear.frame(width: 210, height: 210)
                }

                if showCoverStage {
                    Button {
                        if isActiveCard {
                            onOpenPlayer()
                        }
                    } label: {
                        CoverArtView(uri: track.cover, size: 172, cornerRadius: 24)
                            .shadow(color: .black.opacity(0.32), radius: 20, x: 0, y: 10)
                            .contentShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .transition(.scale(scale: 0.86).combined(with: .opacity))
                } else if showPlayButton {
                    yellowWavePlayButton
                        .transition(.scale(scale: 0.90).combined(with: .opacity))
                }
            }
            .frame(height: 192)
            .animation(.spring(response: 0.34, dampingFraction: 0.84), value: showCoverStage)

            underWavePlayerControls(
                track: track,
                isLiked: isLiked,
                isPlayingCard: isActiveCard && isWavePlaying,
                isActiveCard: isActiveCard
            )
            .padding(.horizontal, 20)
        }
    }

    private var waveIdleCenterStage: some View {
        VStack(spacing: 18) {
            ZStack {
                if uiState.waveAnimationStyle != .original {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    primaryWaveColor.opacity(0.60),
                                    (palette.count > 1 ? palette[1] : primaryWaveColor).opacity(0.26),
                                    .clear,
                                ],
                                center: .center,
                                startRadius: 24,
                                endRadius: 154
                            )
                        )
                        .frame(width: 280, height: 280)
                        .blur(radius: 14)
                }

                yellowWavePlayButton
            }
        }
    }

    private var yellowWavePlayButton: some View {
        Button {
            if uiState.player.isWaveQueue && uiState.player.currentTrack != nil {
                store.togglePlayPause()
            } else {
                store.playWave(seedOverride: nil, titleOverride: nil, headerOverride: nil)
            }
        } label: {
            ZStack {
                Circle()
                    .fill(Color(red: 1.0, green: 0.84, blue: 0.08))
                    .frame(width: 84, height: 84)
                    .shadow(color: Color(red: 1.0, green: 0.84, blue: 0.08).opacity(0.36), radius: 18, x: 0, y: 6)

                if uiState.wave.loading {
                    ProgressView()
                        .tint(.black)
                        .scaleEffect(1.15)
                } else {
                    Image(systemName: isWavePlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 30, weight: .bold))
                        .foregroundStyle(.black)
                        .offset(x: isWavePlaying ? 0 : 2)
                }
            }
            .frame(width: 84, height: 84)
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(isWavePlaying ? strings.pause : strings.play)
    }

    @ViewBuilder
    private func underWavePlayerControls(
        track: Track,
        isLiked: Bool,
        isPlayingCard: Bool,
        isActiveCard: Bool
    ) -> some View {
        let progress: CGFloat = {
            guard isActiveCard, uiState.player.durationSec > 0 else { return 0 }
            return CGFloat(min(1, max(0, uiState.player.positionSec / uiState.player.durationSec)))
        }()

        if isPlayingCard {
            // Screenshot 2: [Pause Circle] [Title Pill w/ progress fill] [Heart Circle]
            HStack(spacing: 10) {
                Button {
                    store.togglePlayPause()
                } label: {
                    Image(systemName: "pause.fill")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(.primary)
                        .frame(width: 46, height: 46)
                        .adaptiveGlass(in: Circle(), interactive: true)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(strings.pause)

                Button {
                    onOpenPlayer()
                } label: {
                    ZStack(alignment: .leading) {
                        GeometryReader { geo in
                            Capsule()
                                .fill(Color.primary.opacity(0.14))
                                .frame(width: max(0, geo.size.width * progress), height: geo.size.height)
                        }

                        VStack(spacing: 1) {
                            Text(track.title)
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                            if !track.artists.isEmpty {
                                Text(track.artists)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.horizontal, 16)
                    }
                    .frame(height: 46)
                    .clipShape(Capsule())
                    .adaptiveGlass(in: Capsule(), interactive: true)
                }
                .buttonStyle(.plain)

                Button {
                    store.toggleLike(track: track)
                } label: {
                    Image(systemName: isLiked ? "heart.fill" : "heart")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(isLiked ? Color.pink : .primary)
                        .frame(width: 46, height: 46)
                        .adaptiveGlass(in: Circle(), interactive: true)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(strings.like)
            }
        } else {
            // Screenshot 1 (paused or preview card): single capsule "Artists — Title" w/ progress fill + sibling trailing heart
            HStack(spacing: 6) {
                Button {
                    if isActiveCard {
                        onOpenPlayer()
                    }
                } label: {
                    Text(track.artists.isEmpty ? track.title : "\(track.artists) — \(track.title)")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.leading, 18)
                        .padding(.vertical, 12)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                Button {
                    if isActiveCard {
                        store.toggleLike(track: track)
                    }
                } label: {
                    Image(systemName: isLiked ? "heart.fill" : "heart")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(isLiked ? Color.pink : .secondary)
                        .frame(width: 34, height: 34)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .padding(.trailing, 8)
                .accessibilityLabel(strings.like)
            }
            .frame(height: 46)
            .background(alignment: .leading) {
                GeometryReader { geo in
                    Capsule()
                        .fill(Color.primary.opacity(0.12))
                        .frame(width: max(0, geo.size.width * progress), height: geo.size.height)
                }
            }
            .clipShape(Capsule())
            .adaptiveGlass(in: Capsule(), interactive: true)
            .frame(maxWidth: 360)
        }
    }

    // MARK: - Error Banner

    private func errorBanner(_ message: String) -> some View {
        VStack(spacing: 10) {
            Text(message)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            Button {
                store.loadWave()
            } label: {
                Text(strings.retry)
                    .singleLineButtonLabel()
                    .frame(minWidth: 110, minHeight: 36)
                    .contentShape(Capsule())
            }
            .adaptiveGlassButtonStyle(prominent: true)
        }
        .padding(16)
        .frame(maxWidth: .infinity)
        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

// MARK: - Mobile Horizontal Wave Arc Carousel (Item 15 & Item 24)

private struct MobileHorizontalWaveArcWheel: View {
    let items: [WheelItem]
    let selectedIndex: Int
    let isPlaying: Bool
    let lang: String
    let burstTick: Int
    let cutoutColor: Color
    let onSelect: (_ index: Int, _ shouldPlay: Bool) -> Void

    @State private var scrollOffset: CGFloat = 0
    @State private var dragStartOffset: CGFloat? = nil
    @State private var burstScale: CGFloat = 0.72
    @State private var burstOpacity: Double = 0
    @State private var burstColor: Color = .accentColor
    @State private var burstOrbIndex: Int? = nil
    @State private var burstOrbScale: CGFloat = 1.0

    private let orbSize: CGFloat = 68
    private let glowSize: CGFloat = 92

    private func cyclicIndex(_ ordinal: Int, _ count: Int) -> Int {
        guard count > 0 else { return 0 }
        return ((ordinal % count) + count) % count
    }

    private func shortestTargetOffset(from current: CGFloat, to targetIndex: Int, count: Int) -> CGFloat {
        guard count > 0 else { return 0 }
        let base = Int(current.rounded())
        let currentIdx = cyclicIndex(base, count)
        var delta = targetIndex - currentIdx
        let half = count / 2
        if delta > half { delta -= count }
        if delta < -half { delta += count }
        return CGFloat(base + delta)
    }

    var body: some View {
        let count = items.count
        let clampedSelected = count > 0 ? cyclicIndex(selectedIndex, count) : 0

        GeometryReader { geo in
            let areaW = max(geo.size.width, 1)
            let perView = min(5, max(3, Int(areaW / 118.0)))
            let slideW = areaW / CGFloat(perView)
            let firstOrdinal = Int(floor(scrollOffset)) - (perView / 2) - 2
            let slotCount = perView + 5

            ZStack {
                // Radial apply burst ring when selecting/applying a wave
                Circle()
                    .fill(
                        RadialGradient(
                            colors: [
                                burstColor.opacity(0.45),
                                burstColor.opacity(0.14),
                                .clear,
                            ],
                            center: .center,
                            startRadius: 12,
                            endRadius: 84
                        )
                    )
                    .frame(width: 140, height: 140)
                    .scaleEffect(burstScale)
                    .opacity(burstOpacity)
                    .allowsHitTesting(false)

                Circle()
                    .stroke(burstColor.opacity(0.55), lineWidth: 2.5)
                    .frame(width: 84, height: 84)
                    .scaleEffect(burstScale)
                    .opacity(burstOpacity)
                    .allowsHitTesting(false)

                if count > 0 {
                    ForEach(0..<slotCount, id: \.self) { k in
                        let ordinal = firstOrdinal + k
                        let idx = cyclicIndex(ordinal, count)
                        let item = items[idx]
                        let p = CGFloat(ordinal) - scrollOffset
                        let absP = abs(p)
                        let xc = areaW / 2.0 + p * slideW
                        let edgeBand = areaW * 0.12
                        let edgeAlpha: CGFloat = {
                            if xc < edgeBand { return max(0, xc / max(edgeBand, 1)) }
                            if xc > areaW - edgeBand { return max(0, (areaW - xc) / max(edgeBand, 1)) }
                            return 1
                        }()
                        let t = min(absP / 2.2, 2.0)
                        let arcAngle = t <= 1.0 ? .pi - t * (.pi / 2.0) : (.pi / 2.0) - (t - 1.0) * (.pi / 2.0)
                        let arcY = 4.0 + 30.0 * (1.0 + cos(arcAngle))
                        let scale = max(0.68, 1.0 - absP * 0.14)
                        let distFade: CGFloat = 1.0 - min(absP / 2.8, 0.85)
                        let rawAlpha: CGFloat = edgeAlpha * distFade
                        let itemAlpha = Double(max(0.0, min(1.0, rawAlpha)))
                        let isSelected = idx == clampedSelected
                        let isBurstingOrb = burstOrbIndex == idx
                        let localizedName = AppStringsKt.localizeWaveText(text: item.name, lang: lang)
                        let accent = item.color.map(Color.init(rgb:)) ?? .accentColor

                        if itemAlpha > 0.02 {
                            Button {
                                triggerBurst(for: idx, color: accent)
                                withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
                                    scrollOffset = CGFloat(ordinal)
                                }
                                onSelect(idx, true)
                            } label: {
                                VStack(spacing: 4) {
                                    ZStack {
                                        Circle()
                                            .fill(
                                                RadialGradient(
                                                    colors: [
                                                        accent.opacity(isBurstingOrb ? 0.85 : (isSelected ? 0.58 : 0.34)),
                                                        accent.opacity(isBurstingOrb ? 0.42 : (isSelected ? 0.22 : 0.10)),
                                                        .clear,
                                                    ],
                                                    center: .center,
                                                    startRadius: 8,
                                                    endRadius: glowSize * 0.5
                                                )
                                            )
                                            .frame(width: glowSize, height: glowSize)

                                        if item.covers.count >= 2 || (item.round && item.seeds.contains { $0.contains("multivibe") }) {
                                            DuoAvatarsView(
                                                covers: item.covers,
                                                size: orbSize,
                                                cutoutColor: cutoutColor
                                            )
                                        } else if let cover = item.cover ?? item.covers.first, !cover.isEmpty {
                                            CoverArtView(uri: cover, size: orbSize, isCircle: item.round)
                                        } else {
                                            ZStack {
                                                Circle()
                                                    .fill(
                                                        LinearGradient(
                                                            colors: [accent, accent.opacity(0.6)],
                                                            startPoint: .topLeading,
                                                            endPoint: .bottomTrailing
                                                        )
                                                    )
                                                Image(systemName: isSelected && isPlaying ? "waveform" : "sparkles")
                                                    .font(.system(size: 24, weight: .semibold))
                                                    .foregroundStyle(.white)
                                            }
                                            .frame(width: orbSize, height: orbSize)
                                        }
                                    }
                                    .scaleEffect(isBurstingOrb ? burstOrbScale : 1.0)
                                    .overlay {
                                        if isSelected {
                                            Circle()
                                                .strokeBorder(Color.white.opacity(0.85), lineWidth: 2)
                                                .frame(width: orbSize + 4, height: orbSize + 4)
                                        }
                                    }

                                    Text(localizedName.isEmpty ? "Волна" : localizedName)
                                        .font(.caption.weight(isSelected ? .bold : .medium))
                                        .foregroundStyle(isSelected ? .primary : .secondary)
                                        .multilineTextAlignment(.center)
                                        .lineLimit(2)
                                        .frame(width: 96)
                                }
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .scaleEffect(scale)
                            .opacity(itemAlpha)
                            .offset(x: p * slideW, y: arcY)
                            .zIndex(isSelected ? 10 : Double(5.0 - absP))
                        }
                    }
                }
            }
            .frame(width: areaW, height: 156)
            .clipped()
            .contentShape(Rectangle())
            .simultaneousGesture(
                DragGesture(minimumDistance: 10)
                    .onChanged { value in
                        let dx = value.translation.width
                        let dy = value.translation.height
                        if dragStartOffset == nil {
                            guard abs(dx) > abs(dy) * 1.1 else { return }
                            dragStartOffset = scrollOffset
                        }
                        if let start = dragStartOffset {
                            scrollOffset = start - dx / max(slideW, 48)
                        }
                    }
                    .onEnded { value in
                        guard let start = dragStartOffset else { return }
                        dragStartOffset = nil
                        let projected = start - value.predictedEndTranslation.width / max(slideW, 48)
                        let snapped = projected.rounded()
                        withAnimation(.spring(response: 0.34, dampingFraction: 0.85)) {
                            scrollOffset = snapped
                        }
                        if count > 0 {
                            let target = cyclicIndex(Int(snapped), count)
                            if target != clampedSelected {
                                onSelect(target, false)
                            }
                        }
                    }
            )
            .onAppear {
                scrollOffset = CGFloat(clampedSelected)
            }
            .onChange(of: selectedIndex) { newIdx in
                guard dragStartOffset == nil, count > 0 else { return }
                let targetIdx = cyclicIndex(newIdx, count)
                if cyclicIndex(Int(scrollOffset.rounded()), count) != targetIdx {
                    let dest = shortestTargetOffset(from: scrollOffset, to: targetIdx, count: count)
                    withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                        scrollOffset = dest
                    }
                }
            }
            .onChange(of: burstTick) { _ in
                if count > 0 {
                    let accent = items[clampedSelected].color.map(Color.init(rgb:)) ?? .accentColor
                    triggerBurst(for: clampedSelected, color: accent)
                }
            }
        }
        .frame(height: 156)
    }

    private func triggerBurst(for index: Int, color: Color) {
        burstColor = color
        burstOrbIndex = index
        burstScale = 0.68
        burstOpacity = 0.85
        burstOrbScale = 1.14

        withAnimation(.easeOut(duration: 0.46)) {
            burstScale = 2.05
            burstOpacity = 0
        }
        withAnimation(.spring(response: 0.32, dampingFraction: 0.65)) {
            burstOrbScale = 1.0
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.48) {
            if burstOrbIndex == index {
                burstOrbIndex = nil
            }
        }
    }
}

// MARK: - Looping Video Clip Backdrop (Item 13)

private struct LoopingWaveVideoView: UIViewRepresentable {
    let url: URL

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> PlayerLayerView {
        let view = PlayerLayerView()
        let item = AVPlayerItem(url: url)
        let queuePlayer = AVQueuePlayer()
        queuePlayer.isMuted = true
        queuePlayer.actionAtItemEnd = .none
        let looper = AVPlayerLooper(player: queuePlayer, templateItem: item)
        view.playerLayer.player = queuePlayer
        view.playerLayer.videoGravity = .resizeAspectFill
        context.coordinator.player = queuePlayer
        context.coordinator.looper = looper
        context.coordinator.currentURL = url
        queuePlayer.play()
        return view
    }

    func updateUIView(_ uiView: PlayerLayerView, context: Context) {
        guard context.coordinator.currentURL != url else { return }
        context.coordinator.currentURL = url
        context.coordinator.looper?.disableLooping()
        context.coordinator.player?.removeAllItems()
        let item = AVPlayerItem(url: url)
        if let player = context.coordinator.player {
            context.coordinator.looper = AVPlayerLooper(player: player, templateItem: item)
            player.play()
        }
    }

    static func dismantleUIView(_ uiView: PlayerLayerView, coordinator: Coordinator) {
        coordinator.player?.pause()
        coordinator.looper?.disableLooping()
        coordinator.looper = nil
        coordinator.player = nil
    }

    final class Coordinator {
        var player: AVQueuePlayer?
        var looper: AVPlayerLooper?
        var currentURL: URL?
    }

    final class PlayerLayerView: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }
}

// MARK: - Procedural Aura Background

private struct WaveAuraBackgroundView: View {
    let palette: [Color]
    let trackCoverUri: String?
    let isPlaying: Bool
    let motionEnabled: Bool
    let auraPulseEnabled: Bool
    let pulseSharpness: Double

    private var primary: Color {
        palette.first ?? Color.purple
    }

    private var secondary: Color {
        palette.count > 1 ? palette[1] : primary.opacity(0.75)
    }

    private var tertiary: Color {
        palette.count > 2 ? palette[2] : secondary.opacity(0.65)
    }

    private var shouldAnimate: Bool {
        motionEnabled || (auraPulseEnabled && isPlaying)
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !shouldAnimate)) { timeline in
            let t = timeline.date.timeIntervalSinceReferenceDate
            let clampedSharpness = max(0.0, min(1.0, pulseSharpness))
            let rawEnergy: Double = (auraPulseEnabled && isPlaying)
                ? max(0.0, min(1.0, Double(BassMeterBus.shared.currentTargetEnergy())))
                : 0.0
            // Higher pulseSharpness sharpens beat transients and boosts peak scale/luminance
            let exponent = 1.55 - clampedSharpness * 0.85
            let shapedEnergy = pow(rawEnergy, exponent)
            let beatScale = 1.0 + shapedEnergy * (0.05 + clampedSharpness * 0.16)
            let beatOpacityBoost = shapedEnergy * (0.10 + clampedSharpness * 0.18)

            let driftSpeed = isPlaying ? 0.55 : 0.28
            let phase1 = motionEnabled ? sin(t * driftSpeed) : 0.0
            let phase2 = motionEnabled ? cos(t * driftSpeed * 0.78 + 1.2) : 0.0
            let phase3 = motionEnabled ? sin(t * driftSpeed * 0.62 + 2.4) : 0.0

            GeometryReader { geo in
                let w = geo.size.width
                let h = geo.size.height

                ZStack {
                    Color(.systemBackground)

                    if let cover = trackCoverUri, !cover.isEmpty {
                        let side = max(w, h, 1)
                        Color.clear
                            .overlay {
                                CoverArtView(uri: cover, size: side, cornerRadius: 0)
                                    .scaleEffect(1.25)
                                    .blur(radius: 56)
                                    .opacity(0.32)
                            }
                            .clipped()
                    }

                    Circle()
                        .fill(primary.opacity(min(0.88, (isPlaying ? 0.56 : 0.40) + beatOpacityBoost)))
                        .frame(width: w * 1.15, height: w * 1.15)
                        .blur(radius: 72)
                        .scaleEffect(beatScale)
                        .offset(
                            x: w * (-0.03 + 0.13 * phase1),
                            y: h * (-0.17 + 0.05 * phase2)
                        )

                    Circle()
                        .fill(secondary.opacity(min(0.76, (isPlaying ? 0.44 : 0.30) + beatOpacityBoost * 0.7)))
                        .frame(width: w * 1.0, height: w * 1.0)
                        .blur(radius: 84)
                        .scaleEffect(1.0 + (beatScale - 1.0) * 0.65)
                        .offset(
                            x: w * (0.06 + 0.18 * phase2),
                            y: h * (0.15 + 0.07 * phase3)
                        )

                    Circle()
                        .fill(tertiary.opacity(min(0.55, 0.28 + beatOpacityBoost * 0.45)))
                        .frame(width: w * 0.85, height: w * 0.85)
                        .blur(radius: 76)
                        .offset(
                            x: w * (-0.05 + 0.13 * phase3),
                            y: h * (0.21 + 0.07 * phase1)
                        )

                    LinearGradient(
                        colors: [
                            Color(.systemBackground).opacity(0.06),
                            Color(.systemBackground).opacity(0.68),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
            }
        }
    }
}

// MARK: - Wave Settings Sheet (Tune Wave)

struct WaveTuneSheetView: View {
    @Environment(\.dismiss) private var dismiss

    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    var body: some View {
        NavigationStack {
            Group {
                if uiState.wave.settingsLoading && uiState.wave.settingGroups.isEmpty {
                    ProgressView()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let error = uiState.wave.settingsError, uiState.wave.settingGroups.isEmpty {
                    VStack(spacing: 12) {
                        Text(error)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        Button {
                            store.loadWaveSettings()
                        } label: {
                            Text(strings.retry)
                                .singleLineButtonLabel()
                                .frame(minWidth: 110, minHeight: 36)
                                .contentShape(Capsule())
                        }
                        .adaptiveGlassButtonStyle(prominent: true)
                    }
                    .padding(24)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 22) {
                            ForEach(Array(uiState.wave.settingGroups.enumerated()), id: \.offset) { gIdx, group in
                                VStack(alignment: .leading, spacing: 10) {
                                    Text(AppStringsKt.localizeWaveText(text: group.name, lang: uiState.lang))
                                        .font(.headline)
                                        .padding(.horizontal, 20)

                                    ScrollView(.horizontal, showsIndicators: false) {
                                        HStack(spacing: 8) {
                                            ForEach(Array(group.options.enumerated()), id: \.offset) { oIdx, option in
                                                let isSelected = isOptionSelected(group: group, option: option)
                                                Button {
                                                    store.selectWaveSettingOption(
                                                        groupIndex: Int32(gIdx),
                                                        optionIndex: Int32(oIdx)
                                                    )
                                                } label: {
                                                    Text(AppStringsKt.localizeWaveText(text: option.name, lang: uiState.lang))
                                                        .font(.subheadline.weight(isSelected ? .semibold : .regular))
                                                        .foregroundStyle(isSelected ? .white : .primary)
                                                        .singleLineButtonLabel()
                                                        .padding(.horizontal, 14)
                                                        .padding(.vertical, 9)
                                                        .adaptiveGlass(
                                                            in: Capsule(),
                                                            interactive: true,
                                                            tint: isSelected ? Color.accentColor : nil
                                                        )
                                                }
                                                .buttonStyle(.plain)
                                            }
                                        }
                                        .padding(.horizontal, 20)
                                    }
                                }
                            }
                        }
                        .padding(.vertical, 16)
                    }
                }
            }
            .navigationTitle(strings.waveSettingsTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if !uiState.wave.selectedSettings.isEmpty {
                        Button {
                            store.clearWaveSettings()
                        } label: {
                            Text(strings.reset)
                                .singleLineButtonLabel()
                        }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        store.playWave(seedOverride: nil, titleOverride: nil, headerOverride: nil)
                        dismiss()
                    } label: {
                        Text(strings.apply)
                            .fontWeight(.semibold)
                            .singleLineButtonLabel()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func isOptionSelected(group: WaveSettingGroup, option: WaveSettingOption) -> Bool {
        if option.any {
            let groupSeeds = Set(group.options.compactMap { $0.seed.isEmpty ? nil : $0.seed })
            return uiState.wave.selectedSettings.isDisjoint(with: groupSeeds)
        }
        return uiState.wave.selectedSettings.contains(option.seed)
    }
}
