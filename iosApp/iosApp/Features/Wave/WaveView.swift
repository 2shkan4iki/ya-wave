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
        palette.first ?? YaWaveColors.accentColor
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
                            cutoutColor: Color(uiColor: .systemBackground),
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
            if let direct = track.waveVideoClipUrl, !direct.isEmpty, let url = URL(string: direct) {
                resolvedVideoClipURL = url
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
                            cutoutColor: Color(uiColor: .systemBackground)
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
                    onNext: { store.next() }
                ) { relativeOffset in
                    let displayTrack: Track = {
                        switch relativeOffset {
                        case -1: return prevCandidate ?? track
                        case 1: return nextCandidate ?? track
                        default: return track
                        }
                    }()
                    let isActiveCard = relativeOffset == 0
                    waveStageSlide(track: displayTrack, isActiveCard: isActiveCard)
                }
                .frame(height: 294)
            } else {
                waveIdleCenterStage
                    .frame(height: 256)
            }
        }
    }

    @ViewBuilder
    private func waveStageSlide(track: Track, isActiveCard: Bool) -> some View {
        let showCoverStage = isWavePlaying || !isActiveCard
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
                } else {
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
                    store.toggleLike(trackId: track.id)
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
            // Screenshot 1 (paused or preview card): single capsule "Artists — Title" w/ progress fill + trailing heart
            HStack(spacing: 10) {
                Button {
                    if isActiveCard {
                        onOpenPlayer()
                    }
                } label: {
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(track.artists.isEmpty ? track.title : "\(track.artists) — \(track.title)")
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        Button {
                            if isActiveCard {
                                store.toggleLike(trackId: track.id)
                            }
                        } label: {
                            Image(systemName: isLiked ? "heart.fill" : "heart")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(isLiked ? Color.pink : .secondary)
                                .frame(width: 34, height: 34)
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(strings.like)
                    }
                    .padding(.leading, 18)
                    .padding(.trailing, 8)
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
                }
                .buttonStyle(.plain)
            }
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
    let lang: AppLang
    let burstTick: Int
    let cutoutColor: Color
    let onSelect: (_ index: Int, _ shouldPlay: Bool) -> Void

    @State private var dragDeltaItems: CGFloat = 0
    @State private var burstScale: CGFloat = 0.7
    @State private var burstOpacity: Double = 0

    private let itemSpacing: CGFloat = 78

    private func cyclicDelta(_ index: Int, _ center: CGFloat, _ count: Int) -> CGFloat {
        guard count > 0 else { return 0 }
        var d = CGFloat(index) - center
        let half = CGFloat(count) / 2.0
        while d > half { d -= CGFloat(count) }
        while d < -half { d += CGFloat(count) }
        return d
    }

    var body: some View {
        let count = items.count
        let clampedSelected = count > 0 ? ((selectedIndex % count) + count) % count : 0
        let virtualCenter = CGFloat(clampedSelected) - dragDeltaItems

        VStack(spacing: 10) {
            ZStack {
                // Soft burst pulse when switching station
                Circle()
                    .stroke(Color.primary.opacity(0.24), lineWidth: 2.5)
                    .frame(width: 78, height: 78)
                    .scaleEffect(burstScale)
                    .opacity(burstOpacity)
                    .allowsHitTesting(false)

                ForEach(Array(items.enumerated()), id: \.offset) { idx, item in
                    let delta = cyclicDelta(idx, virtualCenter, count)
                    let absDelta = abs(delta)
                    if absDelta <= 2.9 {
                        let scale = max(0.64, 1.0 - absDelta * 0.17)
                        let arcY = pow(absDelta, 1.8) * 12.0
                        let alpha = max(0.0, 1.0 - absDelta * 0.30)
                        let isCenter = idx == clampedSelected && abs(dragDeltaItems) < 0.25
                        let localizedName = AppStringsKt.localizeWaveText(text: item.name, lang: lang)
                        let accent = YaWaveColors.color(item.color) ?? YaWaveColors.accentColor
                        let circleSize: CGFloat = 62

                        Button {
                            onSelect(idx, true)
                        } label: {
                            VStack(spacing: 6) {
                                ZStack {
                                    Circle()
                                        .fill(
                                            RadialGradient(
                                                colors: [accent.opacity(isCenter ? 0.50 : 0.22), .clear],
                                                center: .center,
                                                startRadius: 8,
                                                endRadius: 42
                                            )
                                        )
                                        .frame(width: 76, height: 76)

                                    if item.covers.count >= 2 || (item.round && item.seeds.contains { $0.contains("multivibe") }) {
                                        DuoAvatarsView(
                                            covers: item.covers,
                                            size: circleSize,
                                            cutoutColor: cutoutColor
                                        )
                                    } else if let cover = item.cover ?? item.covers.first, !cover.isEmpty {
                                        CoverArtView(uri: cover, size: circleSize, isCircle: true)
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
                                            Image(systemName: isCenter && isPlaying ? "waveform" : "sparkles")
                                                .font(.system(size: 22, weight: .semibold))
                                                .foregroundStyle(.white)
                                        }
                                        .frame(width: circleSize, height: circleSize)
                                    }
                                }
                                .overlay {
                                    if isCenter {
                                        Circle()
                                            .strokeBorder(Color.white.opacity(0.85), lineWidth: 2)
                                            .frame(width: circleSize + 4, height: circleSize + 4)
                                    }
                                }

                                Text(localizedName.isEmpty ? "Волна" : localizedName)
                                    .font(.caption.weight(isCenter ? .semibold : .regular))
                                    .foregroundStyle(isCenter ? .primary : .secondary)
                                    .lineLimit(1)
                                    .frame(width: 82)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .scaleEffect(scale)
                        .opacity(alpha)
                        .offset(x: delta * itemSpacing, y: arcY)
                        .zIndex(isCenter ? 10 : Double(5.0 - absDelta))
                    }
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: 128)
            .clipped()
            .contentShape(Rectangle())
            .highPriorityGesture(
                DragGesture(minimumDistance: 10)
                    .onChanged { value in
                        let dx = value.translation.width
                        let dy = value.translation.height
                        guard abs(dx) > abs(dy) || dragDeltaItems != 0 else { return }
                        dragDeltaItems = dx / itemSpacing
                    }
                    .onEnded { value in
                        let projected = value.predictedEndTranslation.width / itemSpacing
                        let step = Int((-projected).rounded())
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.84)) {
                            dragDeltaItems = 0
                        }
                        if count > 0, step != 0 {
                            let target = ((clampedSelected + step) % count + count) % count
                            onSelect(target, false)
                        }
                    }
            )
            .onChange(of: burstTick) { _ in
                burstScale = 0.72
                burstOpacity = 0.68
                withAnimation(.easeOut(duration: 0.42)) {
                    burstScale = 1.65
                    burstOpacity = 0
                }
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

    @State private var isAnimating: Bool = false

    private var primary: Color {
        palette.first ?? Color.purple
    }

    private var secondary: Color {
        palette.count > 1 ? palette[1] : primary.opacity(0.75)
    }

    private var tertiary: Color {
        palette.count > 2 ? palette[2] : secondary.opacity(0.65)
    }

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let h = geo.size.height
            let pulseGain = 0.04 + pulseSharpness * 0.08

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
                    .fill(primary.opacity(isPlaying ? 0.56 : 0.40))
                    .frame(width: w * 1.15, height: w * 1.15)
                    .blur(radius: 72)
                    .scaleEffect(isAnimating && auraPulseEnabled && isPlaying ? 1.0 + pulseGain : 0.96)
                    .offset(
                        x: isAnimating && motionEnabled ? -w * 0.16 : w * 0.10,
                        y: isAnimating && motionEnabled ? -h * 0.12 : -h * 0.22
                    )

                Circle()
                    .fill(secondary.opacity(isPlaying ? 0.44 : 0.30))
                    .frame(width: w * 1.0, height: w * 1.0)
                    .blur(radius: 84)
                    .offset(
                        x: isAnimating && motionEnabled ? w * 0.24 : -w * 0.12,
                        y: isAnimating && motionEnabled ? h * 0.08 : h * 0.22
                    )

                Circle()
                    .fill(tertiary.opacity(0.28))
                    .frame(width: w * 0.85, height: w * 0.85)
                    .blur(radius: 76)
                    .offset(
                        x: isAnimating && motionEnabled ? w * 0.08 : -w * 0.18,
                        y: isAnimating && motionEnabled ? h * 0.28 : h * 0.14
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
            .onAppear {
                updateAnimationState()
            }
            .onChange(of: motionEnabled) { _ in updateAnimationState() }
            .onChange(of: isPlaying) { _ in updateAnimationState() }
        }
    }

    private func updateAnimationState() {
        if motionEnabled {
            withAnimation(
                .easeInOut(duration: isPlaying ? 4.4 : 7.5)
                    .repeatForever(autoreverses: true)
            ) {
                isAnimating = true
            }
        } else {
            withAnimation(.easeOut(duration: 0.3)) {
                isAnimating = false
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
