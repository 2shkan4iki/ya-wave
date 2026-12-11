import SwiftUI
import Shared

struct WaveView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings
    let onOpenPlayer: () -> Void

    @State private var isTuneSheetPresented: Bool = false

    private var selectedItem: WheelItem? {
        uiState.wave.selectedItem
    }

    private var isWavePlaying: Bool {
        uiState.player.isWaveQueue && uiState.player.isPlaying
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
        palette.first ?? Color.accentColor
    }

    var body: some View {
        ZStack {
            waveBackdrop
                .ignoresSafeArea()

            ScrollView(showsIndicators: false) {
                VStack(spacing: 26) {
                    Spacer(minLength: 18)

                    waveHeroSection

                    if uiState.player.isWaveQueue, let currentTrack = uiState.player.currentTrack {
                        currentWaveTrackCard(track: currentTrack)
                            .padding(.horizontal, 20)
                    }

                    if !uiState.wave.wheel.isEmpty {
                        stationWheelSection
                    }

                    if let error = uiState.wave.error, !error.isEmpty {
                        errorBanner(error)
                            .padding(.horizontal, 20)
                    }

                    Spacer(minLength: 24)
                }
                .frame(maxWidth: .infinity)
            }
            .refreshable {
                store.loadWave()
            }
        }
        .navigationTitle(strings.navWave)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Button {
                    store.navigate(route: AppRouteSettings.shared)
                } label: {
                    Image(systemName: "gearshape")
                }
                .accessibilityLabel(strings.settings)
            }

            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    store.loadWaveSettings()
                    isTuneSheetPresented = true
                } label: {
                    Image(systemName: "slider.horizontal.3")
                }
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
    }

    // MARK: - Wave Backdrop (Desktop Procedural Wave / Aura)

    @ViewBuilder
    private var waveBackdrop: some View {
        ZStack {
            Color(.systemBackground)

            if uiState.waveTrackCover, let cover = uiState.player.currentTrack?.cover, !cover.isEmpty {
                GeometryReader { geo in
                    let side = max(geo.size.width, geo.size.height, 1)
                    Color.clear
                        .overlay {
                            CoverArtView(uri: cover, size: side, cornerRadius: 0)
                                .scaleEffect(1.25)
                                .blur(radius: 56)
                                .opacity(0.28)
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
                    centerYFraction: 0.34,
                    opacity: 0.88
                )
            } else {
                WaveAuraBackgroundView(
                    palette: palette,
                    trackCoverUri: nil,
                    isPlaying: uiState.player.isPlaying,
                    motionEnabled: uiState.waveMotion,
                    auraPulseEnabled: uiState.waveAuraPulse
                )
            }
        }
    }

    // MARK: - Hero Stage

    private var waveHeroSection: some View {
        VStack(spacing: 18) {
            ZStack {
                if uiState.waveAnimationStyle != .original {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    primaryWaveColor.opacity(0.55),
                                    (palette.count > 1 ? palette[1] : primaryWaveColor).opacity(0.22),
                                    .clear,
                                ],
                                center: .center,
                                startRadius: 24,
                                endRadius: 130
                            )
                        )
                        .frame(width: 240, height: 240)
                        .blur(radius: 12)
                } else {
                    Color.clear
                        .frame(width: 240, height: 240)
                }

                Button {
                    if uiState.player.isWaveQueue && uiState.player.currentTrack != nil {
                        store.togglePlayPause()
                    } else {
                        store.playWave(seedOverride: nil, titleOverride: nil, headerOverride: nil)
                    }
                } label: {
                    VStack(spacing: 10) {
                        if uiState.wave.loading {
                            ProgressView()
                                .tint(.white)
                                .scaleEffect(1.2)
                                .frame(width: 56, height: 56)
                        } else {
                            Image(systemName: isWavePlaying ? "pause.fill" : "play.fill")
                                .font(.system(size: 32, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 56, height: 56)
                        }
                    }
                    .frame(width: 112, height: 112)
                    .adaptiveGlass(in: Circle(), interactive: true, tint: primaryWaveColor)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isWavePlaying ? strings.pause : strings.play)
            }

            VStack(spacing: 6) {
                Text(activeTitle)
                    .font(.title.weight(.bold))
                    .foregroundStyle(.primary)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)

                if !activeSubtitle.isEmpty {
                    Text(activeSubtitle)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                }
            }
            .padding(.horizontal, 28)

            tuneWaveButton
        }
    }

    private var tuneWaveButton: some View {
        let count = uiState.wave.selectedSettings.count
        let labelText = count > 0
            ? strings.tuneWaveWithCount(count: Int32(count))
            : strings.tuneWave

        return Button {
            store.loadWaveSettings()
            isTuneSheetPresented = true
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "sparkles")
                    .font(.subheadline.weight(.semibold))
                Text(labelText)
                    .font(.subheadline.weight(.semibold))
            }
            .foregroundStyle(count > 0 ? .white : .primary)
            .padding(.horizontal, 18)
            .padding(.vertical, 10)
            .adaptiveGlass(
                in: Capsule(),
                interactive: true,
                tint: count > 0 ? primaryWaveColor : nil
            )
        }
        .buttonStyle(.plain)
    }

    // MARK: - Active Wave Track Pill

    private func currentWaveTrackCard(track: Track) -> some View {
        let isLiked = uiState.likedTrackIds.contains(track.id)

        return HStack(spacing: 12) {
            Button(action: onOpenPlayer) {
                HStack(spacing: 12) {
                    CoverArtView(uri: track.cover, size: 46, cornerRadius: 10)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(track.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)

                        Text(track.artists)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 4)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button {
                store.toggleLike(track: track)
            } label: {
                Image(systemName: isLiked ? "heart.fill" : "heart")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(isLiked ? Color.accentColor : .secondary)
                    .frame(width: 34, height: 34)
            }
            .buttonStyle(.plain)

            Button {
                store.nextTrack()
            } label: {
                Image(systemName: "forward.fill")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(.primary)
                    .frame(width: 34, height: 34)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 20, style: .continuous), interactive: true)
    }

    // MARK: - Station Wheel Carousel

    private var stationWheelSection: some View {
        let selectedIndex = Int(uiState.wave.selectedWheelIndex)

        return ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                AdaptiveGlassContainer(spacing: 10) {
                    HStack(spacing: 10) {
                        ForEach(Array(uiState.wave.wheel.enumerated()), id: \.offset) { idx, item in
                            let isSelected = idx == selectedIndex
                            let localizedName = AppStringsKt.localizeWaveText(text: item.name, lang: uiState.lang)
                            let itemTint: Color? = isSelected
                                ? (item.color.map(Color.init(rgb:)) ?? primaryWaveColor)
                                : nil

                            Button {
                                store.selectWheelItem(index: Int32(idx))
                            } label: {
                                HStack(spacing: 8) {
                                    if let cover = item.cover, !cover.isEmpty {
                                        CoverArtView(
                                            uri: cover,
                                            size: 26,
                                            cornerRadius: 6,
                                            isCircle: item.round
                                        )
                                    } else if let itemColor = item.color {
                                        Circle()
                                            .fill(Color(rgb: itemColor))
                                            .frame(width: 10, height: 10)
                                    }

                                    Text(localizedName)
                                        .font(.subheadline.weight(isSelected ? .semibold : .medium))
                                        .foregroundStyle(isSelected ? .white : .primary)
                                        .lineLimit(1)
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                                .adaptiveGlass(
                                    in: Capsule(),
                                    interactive: true,
                                    tint: itemTint
                                )
                            }
                            .buttonStyle(.plain)
                            .id(idx)
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 4)
                }
            }
            .onChange(of: selectedIndex) { newIdx in
                withAnimation(.easeInOut(duration: 0.25)) {
                    proxy.scrollTo(newIdx, anchor: .center)
                }
            }
        }
    }

    // MARK: - Error Banner

    private func errorBanner(_ message: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundStyle(.orange)
            Text(message)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(strings.retry) {
                store.loadWave()
            }
            .font(.footnote.weight(.semibold))
        }
        .padding(14)
        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

// MARK: - Native Wave Aura Background

private struct WaveAuraBackgroundView: View {
    let palette: [Color]
    let trackCoverUri: String?
    let isPlaying: Bool
    let motionEnabled: Bool
    let auraPulseEnabled: Bool

    var body: some View {
        ZStack {
            Color(.systemBackground)

            if let trackCoverUri, !trackCoverUri.isEmpty {
                GeometryReader { geo in
                    let side = max(geo.size.width, geo.size.height, 1)
                    CoverArtView(uri: trackCoverUri, size: side, cornerRadius: 0)
                        .scaleEffect(1.25)
                        .blur(radius: 56)
                        .opacity(0.28)
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                }
            }

            TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !motionEnabled)) { timeline in
                let t = motionEnabled ? timeline.date.timeIntervalSinceReferenceDate : 0
                let beat: CGFloat = (isPlaying && auraPulseEnabled)
                    ? CGFloat(BassMeterBus.shared.currentTargetEnergy())
                    : 0
                let speed = isPlaying ? 0.55 : 0.22
                let phase = t * speed

                auraCanvas(phase: phase, beat: beat)
            }
        }
    }

    @ViewBuilder
    private func auraCanvas(phase: Double, beat: CGFloat) -> some View {
        let c0 = palette.first ?? Color.accentColor
        let c1 = palette.count > 1 ? palette[1] : c0
        let c2 = palette.count > 2 ? palette[2] : c1

        Canvas { context, size in
            let w = size.width
            let h = size.height
            let minDim = min(w, h)
            let pulseScale = 1.0 + beat * 0.14

            let blobs: [(CGPoint, CGFloat, Color, Double)] = [
                (
                    CGPoint(
                        x: w * (0.5 + 0.18 * sin(phase * 0.9)),
                        y: h * (0.34 + 0.08 * cos(phase * 0.7))
                    ),
                    minDim * 0.62 * pulseScale,
                    c0,
                    0.42
                ),
                (
                    CGPoint(
                        x: w * (0.28 + 0.20 * cos(phase * 0.65 + 1.4)),
                        y: h * (0.48 + 0.12 * sin(phase * 0.8 + 0.9))
                    ),
                    minDim * 0.52 * pulseScale,
                    c1,
                    0.34
                ),
                (
                    CGPoint(
                        x: w * (0.72 + 0.18 * sin(phase * 0.75 + 2.6)),
                        y: h * (0.44 + 0.10 * cos(phase * 0.6 + 2.1))
                    ),
                    minDim * 0.48 * pulseScale,
                    c2,
                    0.30
                ),
            ]

            for (center, radius, color, opacity) in blobs {
                let rect = CGRect(
                    x: center.x - radius,
                    y: center.y - radius,
                    width: radius * 2,
                    height: radius * 2
                )
                let gradient = Gradient(colors: [
                    color.opacity(opacity),
                    color.opacity(opacity * 0.35),
                    .clear,
                ])
                context.fill(
                    Path(ellipseIn: rect),
                    with: .radialGradient(
                        gradient,
                        center: center,
                        startRadius: 8,
                        endRadius: radius
                    )
                )
            }
        }
        .blur(radius: 28)
    }
}

// MARK: - Wave Tune Sheet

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
                        Button(strings.retry) {
                            store.loadWaveSettings()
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
                        Button(strings.reset) {
                            store.clearWaveSettings()
                        }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.apply) {
                        store.playWave(seedOverride: nil, titleOverride: nil, headerOverride: nil)
                        dismiss()
                    }
                    .fontWeight(.semibold)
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

#if DEBUG
private struct WavePreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)
    let showTuneSheet: Bool

    var body: some View {
        Group {
            if let uiState = session.uiState, let store = session.appStore {
                if showTuneSheet {
                    WaveTuneSheetView(uiState: uiState, store: store, strings: session.strings)
                } else {
                    NavigationStack {
                        WaveView(
                            uiState: uiState,
                            store: store,
                            strings: session.strings,
                            onOpenPlayer: {}
                        )
                    }
                }
            }
        }
        .tint(session.accentColor)
        .preferredColorScheme(.dark)
    }
}

#Preview("Wave Screen") {
    WavePreviewHost(showTuneSheet: false)
}

#Preview("Wave Tune Sheet") {
    WavePreviewHost(showTuneSheet: true)
}
#endif
