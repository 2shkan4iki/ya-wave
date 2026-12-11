import SwiftUI
import Shared

fileprivate enum PlayerPanelTab: CaseIterable, Identifiable {
    case artwork
    case lyrics
    case queue
    case similar
    case equalizer

    var id: Self { self }

    var icon: String {
        switch self {
        case .artwork: return "music.note"
        case .lyrics: return "quote.bubble"
        case .queue: return "list.bullet"
        case .similar: return "sparkles"
        case .equalizer: return "slider.vertical.3"
        }
    }
}

struct FullscreenPlayerSheet: View {
    @EnvironmentObject private var session: AppSessionViewModel
    @Environment(\.dismiss) private var dismiss

    @State private var selectedPanel: PlayerPanelTab
    @State private var prevSkipTrigger: Int = 0
    @State private var nextSkipTrigger: Int = 0

    init() {
        _selectedPanel = State(initialValue: .artwork)
    }

    fileprivate init(initialPanel: PlayerPanelTab) {
        _selectedPanel = State(initialValue: initialPanel)
    }

    var body: some View {
        Group {
            if let uiState = session.uiState,
               let store = session.appStore,
               let track = uiState.player.currentTrack {
                playerContent(uiState: uiState, store: store, track: track)
            } else {
                VStack(spacing: 12) {
                    Image(systemName: "music.note")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(session.strings.nothingPlaying)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .presentationDragIndicator(.visible)
        .onDisappear {
            session.closeFullscreenPlayer()
        }
    }

    @ViewBuilder
    private func playerContent(uiState: AppUiState, store: AppStore, track: Track) -> some View {
        let player = uiState.player
        let strings = session.strings
        let accent = YaWaveColors.accentColor(for: uiState)

        ZStack {
            playerBackground(uiState: uiState, track: track)
                .ignoresSafeArea()

            GeometryReader { geo in
                let isCompact = geo.size.height < 720
                let artworkSize = min(
                    max(geo.size.width - 72, 160),
                    max(geo.size.height * (isCompact ? 0.30 : 0.35), 160),
                    300
                )

                VStack(spacing: isCompact ? 12 : 16) {
                    topBar(player: player, strings: strings, store: store)

                    Group {
                        switch selectedPanel {
                        case .artwork:
                            artworkPanel(
                                uiState: uiState,
                                store: store,
                                track: track,
                                artworkSize: artworkSize
                            )
                        case .lyrics:
                            SyncedLyricsPanel(
                                lyrics: player.lyrics,
                                isLoading: player.lyricsLoading,
                                strings: strings,
                                progress: session.playbackProgress,
                                onSeek: { sec in store.seekToPosition(sec: sec) }
                            )
                        case .queue:
                            queuePanel(uiState: uiState, store: store)
                        case .similar:
                            similarPanel(uiState: uiState, store: store)
                        case .equalizer:
                            equalizerPanel(uiState: uiState, store: store, strings: strings)
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                    PlayerScrubberView(
                        progress: session.playbackProgress,
                        onSeek: { sec in store.seekToPosition(sec: sec) }
                    )
                    .padding(.horizontal, 24)

                    transportControls(player: player, store: store, accent: accent)

                    panelSwitcher(strings: strings, accent: accent)
                        .padding(.bottom, 8)
                }
                .padding(.top, 16)
                .frame(width: geo.size.width, height: geo.size.height)
                .clipped()
            }
        }
        .preferredColorScheme(.dark)
    }

    // MARK: - Background

    @ViewBuilder
    private func playerBackground(uiState: AppUiState, track: Track) -> some View {
        let palette = YaWaveColors.auraPalette(for: track.color)
        let primary = palette.first ?? Color.accentColor
        let secondary = palette.count > 1 ? palette[1] : primary

        ZStack {
            Color(red: 0.06, green: 0.06, blue: 0.09)

            if uiState.playerBlurredBg {
                GeometryReader { bgGeo in
                    let scale = max(bgGeo.size.width, bgGeo.size.height, 1) / 180.0 * 1.35
                    Color.clear
                        .overlay {
                            CoverArtView(uri: track.cover, size: 180, cornerRadius: 0)
                                .scaledToFill()
                                .scaleEffect(scale)
                                .frame(width: bgGeo.size.width, height: bgGeo.size.height)
                                .blur(radius: 64)
                                .opacity(0.45)
                        }
                        .clipped()
                }

                LinearGradient(
                    colors: [
                        primary.opacity(0.42),
                        secondary.opacity(0.24),
                        Color.black.opacity(0.78),
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            } else {
                LinearGradient(
                    colors: [
                        primary.opacity(0.20),
                        Color.black.opacity(0.88),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            }
        }
    }

    // MARK: - Top Bar

    private func topBar(player: PlayerUiState, strings: AppStrings, store: AppStore) -> some View {
        HStack(spacing: 12) {
            Button {
                dismiss()
            } label: {
                Image(systemName: "chevron.down")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 36, height: 36)
                    .adaptiveGlass(in: Circle(), interactive: true)
            }
            .buttonStyle(.plain)

            VStack(spacing: 2) {
                if !player.sourceHeader.isEmpty {
                    Text(player.sourceHeader.uppercased())
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.65))
                        .lineLimit(1)
                }
                Text(player.sourceTitle.isEmpty ? strings.nowPlaying : player.sourceTitle)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)

            SleepTimerMenuButton(
                progress: session.playbackProgress,
                strings: strings,
                onStartMinutes: { minutes in
                    store.startSleepTimer(minutes: Int32(minutes), endOfTrack: false)
                },
                onStartEndOfTrack: {
                    store.startSleepTimer(minutes: 0, endOfTrack: true)
                },
                onCancel: {
                    store.cancelSleepTimer()
                }
            )
        }
        .padding(.horizontal, 20)
    }

    // MARK: - Artwork Panel

    private func artworkPanel(
        uiState: AppUiState,
        store: AppStore,
        track: Track,
        artworkSize: CGFloat
    ) -> some View {
        let prevCandidate = store.prevTrackCandidate()
        let nextCandidate = store.nextTrackCandidate()
        let canSwipePrev = prevCandidate != nil
        let canSwipeNext = nextCandidate != nil || uiState.player.isWaveQueue

        return TrackSwipeDeck(
            trackKey: track.id,
            canSwipePrevious: canSwipePrev,
            canSwipeNext: canSwipeNext,
            spacing: 24,
            onPrevious: {
                prevSkipTrigger += 1
                store.prevTrack()
            },
            onNext: {
                nextSkipTrigger += 1
                store.nextTrack()
            }
        ) { relativeOffset in
            switch relativeOffset {
            case -1:
                if let prevCandidate {
                    artworkSlide(
                        uiState: uiState,
                        store: store,
                        track: prevCandidate,
                        artworkSize: artworkSize,
                        isActiveCard: false
                    )
                } else {
                    Color.clear
                }
            case 1:
                if let nextCandidate {
                    artworkSlide(
                        uiState: uiState,
                        store: store,
                        track: nextCandidate,
                        artworkSize: artworkSize,
                        isActiveCard: false
                    )
                } else {
                    nextWaveArtworkPlaceholder(artworkSize: artworkSize)
                }
            default:
                artworkSlide(
                    uiState: uiState,
                    store: store,
                    track: track,
                    artworkSize: artworkSize,
                    isActiveCard: true
                )
            }
        }
    }

    private func artworkSlide(
        uiState: AppUiState,
        store: AppStore,
        track: Track,
        artworkSize: CGFloat,
        isActiveCard: Bool
    ) -> some View {
        let isLiked = uiState.likedTrackIds.contains(track.id)
        let isDisliked = uiState.dislikedTrackIds.contains(track.id)

        return VStack(spacing: 18) {
            Spacer(minLength: 4)

            PlayerArtworkView(
                coverUri: track.cover,
                size: artworkSize,
                isPlaying: isActiveCard && uiState.player.isPlaying,
                beatPulseEnabled: isActiveCard && uiState.playerBeatPulse
            )

            Spacer(minLength: 4)

            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Button {
                        guard isActiveCard else { return }
                        dismiss()
                        store.onTrackTitleClick(track: track)
                    } label: {
                        Text(track.title)
                            .font(.title3.weight(.bold))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                            .truncationMode(.tail)
                            .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)

                    Text(track.artists)
                        .font(.body)
                        .foregroundStyle(.white.opacity(0.75))
                        .lineLimit(1)
                        .truncationMode(.tail)
                        .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
                }
                .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
                .layoutPriority(1)

                AdaptiveGlassContainer(spacing: 8) {
                    HStack(spacing: 8) {
                        Button {
                            guard isActiveCard else { return }
                            store.toggleDislike(track: track)
                        } label: {
                            Image(systemName: isDisliked ? "hand.thumbsdown.fill" : "hand.thumbsdown")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(isDisliked ? Color.orange : .white.opacity(0.85))
                                .frame(width: 36, height: 36)
                                .adaptiveGlass(in: Circle(), interactive: true)
                        }
                        .buttonStyle(.plain)

                        Button {
                            guard isActiveCard else { return }
                            store.toggleLike(track: track)
                        } label: {
                            Image(systemName: isLiked ? "heart.fill" : "heart")
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundStyle(isLiked ? Color.accentColor : .white)
                                .frame(width: 36, height: 36)
                                .adaptiveGlass(in: Circle(), interactive: true)
                        }
                        .buttonStyle(.plain)

                        if let shareURL = URL(string: ApiLinks.shared.trackLink(track: track)) {
                            ShareLink(item: shareURL) {
                                Image(systemName: "square.and.arrow.up")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(.white)
                                    .frame(width: 36, height: 36)
                                    .adaptiveGlass(in: Circle(), interactive: true)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .fixedSize()
                .allowsHitTesting(isActiveCard)
            }
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 24)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func nextWaveArtworkPlaceholder(artworkSize: CGFloat) -> some View {
        VStack(spacing: 18) {
            Spacer(minLength: 4)

            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .fill(Color.white.opacity(0.08))
                .frame(width: artworkSize, height: artworkSize)
                .overlay {
                    Image(systemName: "waveform")
                        .font(.system(size: 44, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.55))
                }

            Spacer(minLength: 4)

            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(session.strings.myWave)
                        .font(.title3.weight(.bold))
                        .foregroundStyle(.white.opacity(0.85))
                        .lineLimit(1)
                    Text(session.strings.next)
                        .font(.body)
                        .foregroundStyle(.white.opacity(0.55))
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 24)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Queue Panel

    private func queuePanel(uiState: AppUiState, store: AppStore) -> some View {
        let queue = uiState.player.queue
        let currentIndex = Int(uiState.player.index)

        return ScrollViewReader { proxy in
            List {
                ForEach(Array(queue.enumerated()), id: \.offset) { idx, item in
                    let isCurrent = idx == currentIndex
                    let isLiked = uiState.likedTrackIds.contains(item.id)
                    Button {
                        store.selectQueueIndex(index: Int32(idx))
                    } label: {
                        HStack(spacing: 12) {
                            CoverArtView(uri: item.cover, size: 44, cornerRadius: 8)

                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.title)
                                    .font(.subheadline.weight(isCurrent ? .bold : .medium))
                                    .foregroundStyle(isCurrent ? Color.accentColor : .white)
                                    .lineLimit(1)

                                Text(item.artists)
                                    .font(.caption)
                                    .foregroundStyle(.white.opacity(0.68))
                                    .lineLimit(1)
                            }

                            Spacer()

                            if isCurrent {
                                Image(systemName: uiState.player.isPlaying ? "waveform" : "pause.fill")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(Color.accentColor)
                            }
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(
                            isCurrent ? Color.white.opacity(0.12) : Color.clear,
                            in: RoundedRectangle(cornerRadius: 12, style: .continuous)
                        )
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .id(idx)
                    .swipeActions(edge: .leading, allowsFullSwipe: true) {
                        Button {
                            store.playNextInQueue(track: item)
                        } label: {
                            Image(systemName: "text.insert")
                        }
                        .tint(.indigo)
                        .accessibilityLabel(session.strings.playNext)

                        Button {
                            store.appendToQueue(track: item)
                        } label: {
                            Image(systemName: "text.append")
                        }
                        .tint(.blue)
                        .accessibilityLabel(session.strings.addToQueueEnd)
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button {
                            store.toggleLike(track: item)
                        } label: {
                            Image(systemName: isLiked ? "heart.slash.fill" : "heart.fill")
                        }
                        .tint(.pink)
                        .accessibilityLabel(isLiked ? session.strings.unlike : session.strings.like)

                        Button {
                            store.startTrackWave(track: item)
                        } label: {
                            Image(systemName: "waveform")
                        }
                        .tint(.orange)
                        .accessibilityLabel(session.strings.myWaveByTrack)
                    }
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                    .listRowInsets(EdgeInsets(top: 3, leading: 16, bottom: 3, trailing: 16))
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .onAppear {
                if currentIndex >= 0 && currentIndex < queue.count {
                    proxy.scrollTo(currentIndex, anchor: .center)
                }
            }
        }
    }

    // MARK: - Similar Panel

    private func similarPanel(uiState: AppUiState, store: AppStore) -> some View {
        let similar = uiState.player.similarTracks
        let strings = session.strings

        return Group {
            if similar.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "sparkles")
                        .font(.largeTitle)
                        .foregroundStyle(.white.opacity(0.5))
                    Text(strings.emptyHere)
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.7))
                }
            } else {
                List {
                    ForEach(Array(similar.enumerated()), id: \.offset) { idx, track in
                        TrackRowView(
                            track: track,
                            isCurrent: uiState.player.currentTrack?.id == track.id,
                            isPlaying: uiState.player.isPlaying,
                            isLiked: uiState.likedTrackIds.contains(track.id),
                            isDisliked: uiState.dislikedTrackIds.contains(track.id),
                            isAiFlagged: uiState.sloplessAiTrackIds.contains(track.id),
                            strings: strings,
                            onTap: {
                                store.playQueue(
                                    tracks: similar,
                                    startIndex: Int32(idx),
                                    sourceTitle: strings.similarTracks,
                                    sourceHeader: strings.similarTracks,
                                    sourceTarget: ""
                                )
                            },
                            onToggleLike: { store.toggleLike(track: track) },
                            onToggleDislike: { store.toggleDislike(track: track) },
                            onPlayNext: { store.playNextInQueue(track: track) },
                            onAddToQueue: { store.appendToQueue(track: track) },
                            onStartTrackWave: { store.startTrackWave(track: track) },
                            onOpenAlbum: track.albumId.map { albumId in
                                {
                                    dismiss()
                                    store.openTarget(target: ApiTarget.shared.album(id: albumId), title: track.albumTitle)
                                }
                            },
                            onOpenArtist: { artist in
                                dismiss()
                                store.openTarget(target: ApiTarget.shared.artist(id: artist.id), title: artist.name)
                            },
                            onTrackInfo: { store.openTrackInfoPanel(track: track) }
                        )
                        .listRowBackground(Color.clear)
                        .listRowSeparator(.hidden)
                        .listRowInsets(EdgeInsets(top: 5, leading: 20, bottom: 5, trailing: 20))
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
            }
        }
    }

    // MARK: - Equalizer Panel

    private func equalizerPanel(uiState: AppUiState, store: AppStore, strings: AppStrings) -> some View {
        let eq = uiState.eq
        let labels = AudioEq.shared.FREQ_LABELS
        let presets = AudioEq.shared.PRESETS

        return ScrollView {
            VStack(spacing: 16) {
                HStack {
                    Toggle(strings.equalizer, isOn: Binding(
                        get: { eq.enabled },
                        set: { store.setEqEnabled(enabled: $0) }
                    ))
                    .tint(Color.accentColor)
                    .foregroundStyle(.white)
                }
                .padding(.horizontal, 20)

                HStack {
                    Menu {
                        ForEach(Array(presets.enumerated()), id: \.offset) { idx, _ in
                            Button(strings.eqPresetName(index: Int32(idx))) {
                                store.selectEqPreset(presetIndex: Int32(idx))
                            }
                        }
                    } label: {
                        HStack {
                            Text(strings.eqPresetName(index: eq.presetIndex))
                                .font(.subheadline.weight(.semibold))
                                .singleLineButtonLabel()
                            Image(systemName: "chevron.up.chevron.down")
                                .font(.caption)
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .adaptiveGlass(in: Capsule(), interactive: true)
                    }

                    Spacer()

                    Button {
                        store.resetEq()
                    } label: {
                        Text(strings.reset)
                            .singleLineButtonLabel()
                    }
                    .font(.subheadline.weight(.medium))
                    .adaptiveGlassButtonStyle(prominent: false)
                }
                .padding(.horizontal, 20)

                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(strings.eqPreamp)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.white.opacity(0.8))
                        Spacer()
                        Text(String(format: "%.2fx", eq.preamp))
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.white.opacity(0.7))
                    }
                    Slider(
                        value: Binding(
                            get: { Double(eq.preamp) },
                            set: { store.setEqPreamp(preamp: Float($0)) }
                        ),
                        in: Double(AudioEq.shared.MIN_PREAMP)...Double(AudioEq.shared.MAX_PREAMP)
                    )
                    .tint(Color.accentColor)
                }
                .padding(.horizontal, 20)

                VStack(spacing: 8) {
                    ForEach(0..<min(labels.count, eq.gains.count), id: \.self) { idx in
                        let gain = eq.gains[idx].floatValue
                        HStack(spacing: 10) {
                            Text(labels[idx])
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.white.opacity(0.75))
                                .frame(width: 34, alignment: .leading)

                            Slider(
                                value: Binding(
                                    get: { Double(gain) },
                                    set: { store.setEqBandGain(bandIndex: Int32(idx), gainDb: Float($0)) }
                                ),
                                in: Double(AudioEq.shared.MIN_GAIN_DB)...Double(AudioEq.shared.MAX_GAIN_DB)
                            )
                            .tint(Color.accentColor)

                            Text(String(format: "%+.1f", gain))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.white.opacity(0.75))
                                .frame(width: 38, alignment: .trailing)
                        }
                    }
                }
                .padding(.horizontal, 20)
                .disabled(!eq.enabled)
                .opacity(eq.enabled ? 1.0 : 0.45)
            }
            .padding(.vertical, 8)
        }
    }

    // MARK: - Transport Controls

    private func transportControls(player: PlayerUiState, store: AppStore, accent: Color) -> some View {
        AdaptiveGlassContainer(spacing: 18) {
            HStack(spacing: 18) {
                Button {
                    store.toggleShuffle()
                } label: {
                    Image(systemName: "shuffle")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(player.shuffle ? Color.accentColor : .white.opacity(player.isWaveQueue ? 0.3 : 0.8))
                        .frame(width: 42, height: 42)
                        .adaptiveGlass(in: Circle(), interactive: true)
                }
                .buttonStyle(.plain)
                .disabled(player.isWaveQueue)

                Button {
                    prevSkipTrigger += 1
                    store.prevTrack()
                } label: {
                    AnimatedSkipIcon(
                        direction: .previous,
                        trigger: prevSkipTrigger,
                        size: 22,
                        tint: .white
                    )
                    .frame(width: 50, height: 50)
                    .adaptiveGlass(in: Circle(), interactive: true)
                }
                .buttonStyle(.plain)

                Button {
                    store.togglePlayPause()
                } label: {
                    Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                        .symbolRenderingMode(.monochrome)
                        .font(.system(size: 28, weight: .bold))
                        .foregroundStyle(YaWaveColors.contrastingForeground(for: accent))
                        .frame(width: 68, height: 68)
                        .adaptiveGlass(in: Circle(), interactive: true, tint: accent.opacity(0.65))
                }
                .buttonStyle(.plain)

                Button {
                    nextSkipTrigger += 1
                    store.nextTrack()
                } label: {
                    AnimatedSkipIcon(
                        direction: .next,
                        trigger: nextSkipTrigger,
                        size: 22,
                        tint: .white
                    )
                    .frame(width: 50, height: 50)
                    .adaptiveGlass(in: Circle(), interactive: true)
                }
                .buttonStyle(.plain)

                Button {
                    store.cycleRepeat()
                } label: {
                    Image(systemName: player.repeatMode == .one ? "repeat.1" : "repeat")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(player.repeatMode == .off ? .white.opacity(0.8) : Color.accentColor)
                        .frame(width: 42, height: 42)
                        .adaptiveGlass(in: Circle(), interactive: true)
                }
                .buttonStyle(.plain)
            }
        }
    }

    // MARK: - Panel Switcher

    private func panelSwitcher(strings: AppStrings, accent: Color) -> some View {
        AdaptiveGlassContainer(spacing: 10) {
            HStack(spacing: 10) {
                ForEach(PlayerPanelTab.allCases) { tab in
                    let isSelected = selectedPanel == tab
                    Button {
                        withAnimation(.easeInOut(duration: 0.22)) {
                            selectedPanel = tab
                        }
                    } label: {
                        Image(systemName: tab.icon)
                            .symbolRenderingMode(.monochrome)
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(isSelected ? YaWaveColors.contrastingForeground(for: accent) : Color.white.opacity(0.78))
                            .frame(width: 46, height: 38)
                            .adaptiveGlass(
                                in: Capsule(),
                                interactive: true,
                                tint: isSelected ? accent.opacity(0.45) : nil
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(panelTitle(tab, strings: strings))
                }
            }
        }
    }

    private func panelTitle(_ tab: PlayerPanelTab, strings: AppStrings) -> String {
        switch tab {
        case .artwork: return strings.nowPlaying
        case .lyrics: return strings.lyrics
        case .queue: return strings.queue
        case .similar: return strings.similarTracks
        case .equalizer: return strings.equalizer
        }
    }
}

// MARK: - Isolated High-Frequency Subviews

private struct PlayerScrubberView: View {
    @ObservedObject var progress: PlaybackProgressObserver
    let onSeek: (Float) -> Void

    @State private var dragSec: Float? = nil

    private var duration: Float {
        max(progress.durationSec, 1)
    }

    private var displayPosition: Float {
        dragSec ?? progress.positionSec
    }

    var body: some View {
        VStack(spacing: 6) {
            Slider(
                value: Binding(
                    get: { Double(min(displayPosition, duration)) },
                    set: { newVal in
                        dragSec = Float(newVal)
                    }
                ),
                in: 0...Double(duration),
                onEditingChanged: { editing in
                    if !editing {
                        if let target = dragSec {
                            onSeek(target)
                        }
                        dragSec = nil
                    }
                }
            )
            .tint(.white)

            HStack {
                Text(Fmt.shared.mmss(secs: displayPosition))
                Spacer()
                Text("-\(Fmt.shared.mmss(secs: max(0, progress.durationSec - displayPosition)))")
            }
            .font(.caption.monospacedDigit())
            .foregroundStyle(.white.opacity(0.72))
        }
    }
}

private struct SleepTimerMenuButton: View {
    @ObservedObject var progress: PlaybackProgressObserver
    let strings: AppStrings
    let onStartMinutes: (Int) -> Void
    let onStartEndOfTrack: () -> Void
    let onCancel: () -> Void

    private var minuteUnit: String {
        strings.langCode.lowercased() == "en" ? "min" : "мин"
    }

    var body: some View {
        Menu {
            ForEach([5, 15, 30, 45, 60], id: \.self) { minutes in
                Button("\(minutes) \(minuteUnit)") {
                    onStartMinutes(minutes)
                }
            }
            Button(strings.sleepTimerEndOfTrack) {
                onStartEndOfTrack()
            }
            if progress.sleepTimerEndOfTrack || progress.sleepTimerRemainingSec != nil {
                Divider()
                Button(strings.sleepTimerStop, role: .destructive) {
                    onCancel()
                }
            }
        } label: {
            SleepTimerBadgeView(progress: progress)
        }
    }
}

private struct SleepTimerBadgeView: View {
    @ObservedObject var progress: PlaybackProgressObserver

    var body: some View {
        Group {
            if let sec = progress.sleepTimerRemainingSec {
                Text(Fmt.shared.mmss(secs: Float(sec)))
                    .font(.caption2.weight(.semibold).monospacedDigit())
                    .foregroundStyle(Color.accentColor)
                    .padding(.horizontal, 10)
                    .frame(height: 36)
                    .adaptiveGlass(in: Capsule(), interactive: true)
            } else {
                Image(systemName: progress.sleepTimerEndOfTrack ? "moon.zzz.fill" : "moon.zzz")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(progress.sleepTimerEndOfTrack ? Color.accentColor : .white)
                    .frame(width: 36, height: 36)
                    .adaptiveGlass(in: Circle(), interactive: true)
            }
        }
    }
}

private struct BeatPulseScaleWrapper<Content: View>: View {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { _ in
            let raw = CGFloat(BassMeterBus.shared.currentTargetEnergy())
            let eased = 1.0 - (1.0 - raw) * (1.0 - raw)
            let scale = 1.0 + eased * 0.045
            content
                .scaleEffect(scale)
        }
    }
}

private struct PlayerArtworkView: View {
    let coverUri: String?
    let size: CGFloat
    let isPlaying: Bool
    let beatPulseEnabled: Bool

    var body: some View {
        let artwork = CoverArtView(uri: coverUri, size: size, cornerRadius: 22)
            .shadow(color: .black.opacity(0.45), radius: 24, x: 0, y: 12)

        if beatPulseEnabled && isPlaying {
            BeatPulseScaleWrapper {
                artwork
            }
        } else {
            artwork
                .scaleEffect(isPlaying ? 1.0 : 0.90)
                .animation(.spring(response: 0.42, dampingFraction: 0.78), value: isPlaying)
        }
    }
}

private struct SyncedLyricsPanel: View {
    let lyrics: Lyrics?
    let isLoading: Bool
    let strings: AppStrings
    @ObservedObject var progress: PlaybackProgressObserver
    let onSeek: (Float) -> Void

    private var activeSyncedIndex: Int? {
        guard let synced = lyrics?.synced, !synced.isEmpty else { return nil }
        let pos = progress.positionSec
        var best: Int?
        for (idx, line) in synced.enumerated() {
            if line.from <= pos + 0.15 {
                best = idx
            } else {
                break
            }
        }
        return best
    }

    var body: some View {
        if isLoading {
            ProgressView()
                .tint(.white)
        } else if let lyrics, !lyrics.synced.isEmpty {
            let activeIdx = activeSyncedIndex
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 14) {
                        ForEach(Array(lyrics.synced.enumerated()), id: \.offset) { idx, line in
                            let isActive = idx == activeIdx
                            let distance = activeIdx.map { abs(idx - $0) } ?? 1
                            let lineOpacity: Double = isActive ? 1.0 : (distance == 1 ? 0.48 : 0.28)
                            let blurRadius: CGFloat = (activeIdx != nil && !isActive) ? min(CGFloat(distance) * 0.6, 1.8) : 0
                            Button {
                                onSeek(line.from)
                            } label: {
                                Text(line.text.isEmpty ? "•••" : line.text)
                                    .font(.system(size: 22, weight: .bold, design: .rounded))
                                    .foregroundStyle(.white.opacity(lineOpacity))
                                    .multilineTextAlignment(.leading)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .scaleEffect(isActive ? 1.0 : 0.88, anchor: .leading)
                                    .blur(radius: blurRadius)
                                    .contentShape(Rectangle())
                                    .animation(.spring(response: 0.42, dampingFraction: 0.82), value: activeIdx)
                            }
                            .buttonStyle(.plain)
                            .id(idx)
                        }

                        if !lyrics.writers.isEmpty {
                            Text(strings.lyricsWriters(writers: lyrics.writers))
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.45))
                                .padding(.top, 12)
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 16)
                }
                .onChange(of: activeIdx) { newIdx in
                    guard let newIdx else { return }
                    withAnimation(.easeInOut(duration: 0.3)) {
                        proxy.scrollTo(newIdx, anchor: .center)
                    }
                }
            }
        } else if let lyrics, !lyrics.text.isEmpty {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 10) {
                    ForEach(Array(lyrics.text.enumerated()), id: \.offset) { _, line in
                        Text(line.isEmpty ? " " : line)
                            .font(.body)
                            .foregroundStyle(.white.opacity(0.88))
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    if !lyrics.writers.isEmpty {
                        Text(strings.lyricsWriters(writers: lyrics.writers))
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.45))
                            .padding(.top, 12)
                    }
                }
                .padding(.horizontal, 24)
                .padding(.vertical, 16)
            }
        } else {
            VStack(spacing: 10) {
                Image(systemName: "quote.bubble")
                    .font(.largeTitle)
                    .foregroundStyle(.white.opacity(0.45))
                Text(strings.noLyricsYet)
                    .font(.subheadline)
                    .foregroundStyle(.white.opacity(0.7))
            }
        }
    }
}

#if DEBUG
private struct FullscreenPlayerPreviewHost: View {
    @StateObject private var session: AppSessionViewModel
    let initialPanel: PlayerPanelTab

    init(positionSec: Float, initialPanel: PlayerPanelTab) {
        _session = StateObject(
            wrappedValue: AppSessionViewModel.preview(
                isPlaying: true,
                withTrack: true,
                withLyrics: true,
                positionSec: positionSec
            )
        )
        self.initialPanel = initialPanel
    }

    var body: some View {
        FullscreenPlayerSheet(initialPanel: initialPanel)
            .environmentObject(session)
            .tint(session.accentColor)
    }
}

#Preview("Fullscreen Player — Artwork") {
    FullscreenPlayerPreviewHost(positionSec: 68, initialPanel: .artwork)
}

#Preview("Fullscreen Player — Synced Lyrics") {
    FullscreenPlayerPreviewHost(positionSec: 72, initialPanel: .lyrics)
}
#endif
