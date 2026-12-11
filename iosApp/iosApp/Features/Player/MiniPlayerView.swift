import SwiftUI
import Shared

/// Isolated progress bar observing only [PlaybackProgressObserver] so position ticks
/// never re-render the surrounding mini-player or TabView.
struct MiniPlayerProgressLine: View {
    @ObservedObject var progress: PlaybackProgressObserver
    var height: CGFloat = 2

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule()
                    .fill(Color.primary.opacity(0.10))
                Capsule()
                    .fill(Color.accentColor)
                    .frame(width: max(0, geo.size.width * CGFloat(progress.progress)))
            }
        }
        .frame(height: height)
        .allowsHitTesting(false)
    }
}

/// Floating mini-player used on iOS 16–18 (and iOS 26.0 fallback).
struct MiniPlayerView: View {
    @EnvironmentObject private var session: AppSessionViewModel

    let track: Track
    let isPlaying: Bool
    let progress: PlaybackProgressObserver
    let onTap: () -> Void
    let onTogglePlayPause: () -> Void
    let onNext: () -> Void

    @State private var nextSkipTrigger: Int = 0

    private var prevCandidate: Track? {
        session.appStore?.prevTrackCandidate()
    }

    private var nextCandidate: Track? {
        session.appStore?.nextTrackCandidate()
    }

    private var canSwipePrev: Bool {
        prevCandidate != nil
    }

    private var canSwipeNext: Bool {
        nextCandidate != nil || (session.uiState?.player.isWaveQueue == true)
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            HStack(spacing: 12) {
                TrackSwipeDeck(
                    trackKey: track.id,
                    canSwipePrevious: canSwipePrev,
                    canSwipeNext: canSwipeNext,
                    spacing: 12,
                    onPrevious: {
                        session.appStore?.skipToPrevTrack()
                    },
                    onNext: {
                        nextSkipTrigger += 1
                        onNext()
                    }
                ) { relativeOffset in
                    switch relativeOffset {
                    case -1:
                        if let prevCandidate {
                            miniTrackInfoRow(for: prevCandidate, isInteractive: false)
                        } else {
                            Color.clear
                        }
                    case 1:
                        if let nextCandidate {
                            miniTrackInfoRow(for: nextCandidate, isInteractive: false)
                        } else {
                            miniNextPlaceholderRow()
                        }
                    default:
                        miniTrackInfoRow(for: track, isInteractive: true)
                    }
                }
                .frame(height: 46)

                HStack(spacing: 4) {
                    Button(action: onTogglePlayPause) {
                        Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(.primary)
                            .frame(width: 36, height: 36)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Button {
                        nextSkipTrigger += 1
                        onNext()
                    } label: {
                        AnimatedSkipIcon(
                            direction: .next,
                            trigger: nextSkipTrigger,
                            size: 16,
                            tint: .primary
                        )
                        .frame(width: 34, height: 36)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
            .frame(height: MiniPlayerMetrics.floatingHeight)

            MiniPlayerProgressLine(progress: progress, height: 2.5)
                .padding(.horizontal, 14)
                .padding(.bottom, 2)
        }
        .adaptiveGlass(
            in: RoundedRectangle(cornerRadius: 18, style: .continuous),
            interactive: true
        )
    }

    @ViewBuilder
    private func miniTrackInfoRow(for item: Track, isInteractive: Bool) -> some View {
        let row = HStack(spacing: 11) {
            CoverArtView(uri: item.cover, size: 44, cornerRadius: 10)

            VStack(alignment: .leading, spacing: 2) {
                Text(item.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                Text(item.artists)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 4)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .contentShape(Rectangle())

        if isInteractive {
            Button(action: onTap) {
                row
            }
            .buttonStyle(.plain)
        } else {
            row
        }
    }

    private func miniNextPlaceholderRow() -> some View {
        HStack(spacing: 11) {
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(Color.primary.opacity(0.10))
                .frame(width: 44, height: 44)
                .overlay {
                    Image(systemName: "waveform")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.secondary)
                }

            VStack(alignment: .leading, spacing: 2) {
                Text(session.strings.myWave)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                Text(session.strings.next)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 4)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}

/// Liquid Glass bottom accessory mini-player for iOS 26.1+ `TabView.tabViewBottomAccessory`.
@available(iOS 26.1, *)
struct MiniPlayerAccessoryView: View {
    @Environment(\.tabViewBottomAccessoryPlacement) private var placement
    @EnvironmentObject private var session: AppSessionViewModel

    let track: Track
    let isPlaying: Bool
    let progress: PlaybackProgressObserver
    let onTap: () -> Void
    let onTogglePlayPause: () -> Void
    let onNext: () -> Void

    @State private var nextSkipTrigger: Int = 0

    private var isInline: Bool {
        placement == .inline
    }

    private var prevCandidate: Track? {
        session.appStore?.prevTrackCandidate()
    }

    private var nextCandidate: Track? {
        session.appStore?.nextTrackCandidate()
    }

    private var canSwipePrev: Bool {
        prevCandidate != nil
    }

    private var canSwipeNext: Bool {
        nextCandidate != nil || (session.uiState?.player.isWaveQueue == true)
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            HStack(spacing: isInline ? 8 : 12) {
                TrackSwipeDeck(
                    trackKey: track.id,
                    canSwipePrevious: canSwipePrev,
                    canSwipeNext: canSwipeNext,
                    spacing: 10,
                    onPrevious: {
                        session.appStore?.skipToPrevTrack()
                    },
                    onNext: {
                        nextSkipTrigger += 1
                        onNext()
                    }
                ) { relativeOffset in
                    switch relativeOffset {
                    case -1:
                        if let prevCandidate {
                            accessoryTrackRow(for: prevCandidate, isInteractive: false)
                        } else {
                            Color.clear
                        }
                    case 1:
                        if let nextCandidate {
                            accessoryTrackRow(for: nextCandidate, isInteractive: false)
                        } else {
                            accessoryNextPlaceholderRow()
                        }
                    default:
                        accessoryTrackRow(for: track, isInteractive: true)
                    }
                }
                .frame(height: isInline ? 32 : 40)

                Button(action: onTogglePlayPause) {
                    Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: isInline ? 15 : 17, weight: .semibold))
                        .foregroundStyle(.primary)
                        .frame(width: 32, height: 32)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if !isInline {
                    Button {
                        nextSkipTrigger += 1
                        onNext()
                    } label: {
                        AnimatedSkipIcon(
                            direction: .next,
                            trigger: nextSkipTrigger,
                            size: 15,
                            tint: .primary
                        )
                        .frame(width: 30, height: 32)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, isInline ? 10 : 14)
            .padding(.vertical, 6)

            if !isInline {
                MiniPlayerProgressLine(progress: progress, height: 2)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 1)
            }
        }
    }

    @ViewBuilder
    private func accessoryTrackRow(for item: Track, isInteractive: Bool) -> some View {
        let row = HStack(spacing: isInline ? 8 : 10) {
            CoverArtView(
                uri: item.cover,
                size: isInline ? 30 : 38,
                cornerRadius: isInline ? 7 : 9
            )

            VStack(alignment: .leading, spacing: 1) {
                Text(item.title)
                    .font(isInline ? .caption.weight(.semibold) : .subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if !isInline && !item.artists.isEmpty {
                    Text(item.artists)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 4)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .contentShape(Rectangle())

        if isInteractive {
            Button(action: onTap) {
                row
            }
            .buttonStyle(.plain)
        } else {
            row
        }
    }

    private func accessoryNextPlaceholderRow() -> some View {
        HStack(spacing: isInline ? 8 : 10) {
            RoundedRectangle(cornerRadius: isInline ? 7 : 9, style: .continuous)
                .fill(Color.primary.opacity(0.10))
                .frame(width: isInline ? 30 : 38, height: isInline ? 30 : 38)
                .overlay {
                    Image(systemName: "waveform")
                        .font(.system(size: isInline ? 12 : 14, weight: .semibold))
                        .foregroundStyle(.secondary)
                }

            VStack(alignment: .leading, spacing: 1) {
                Text(session.strings.myWave)
                    .font(isInline ? .caption.weight(.semibold) : .subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if !isInline {
                    Text(session.strings.next)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 4)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}

#if DEBUG
#Preview("Floating MiniPlayer (iOS 16–18)") {
    let track = IosPreviewFixtures.shared.sampleTracks()[0]
    let progress = PlaybackProgressObserver.preview(positionSec: 68, durationSec: 214)
    return ZStack(alignment: .bottom) {
        LinearGradient(
            colors: [
                Color(red: 0.24, green: 0.16, blue: 0.44),
                Color(.systemBackground),
            ],
            startPoint: .top,
            endPoint: .bottom
        )
        .ignoresSafeArea()

        MiniPlayerView(
            track: track,
            isPlaying: true,
            progress: progress,
            onTap: {},
            onTogglePlayPause: {},
            onNext: {}
        )
        .padding(.horizontal, MiniPlayerMetrics.floatingHorizontalPadding)
        .padding(.bottom, 24)
    }
    .environmentObject(AppSessionViewModel.preview(isPlaying: true, withTrack: true))
    .tint(.yaWaveDefaultAccent)
    .preferredColorScheme(.dark)
}

#Preview("Liquid Glass Accessory (iOS 26.1+)") {
    let track = IosPreviewFixtures.shared.sampleTracks()[0]
    let progress = PlaybackProgressObserver.preview(positionSec: 68, durationSec: 214)
    return Group {
        if #available(iOS 26.1, *) {
            TabView {
                Tab("Волна", systemImage: "waveform") {
                    LinearGradient(
                        colors: [
                            Color(red: 0.30, green: 0.18, blue: 0.56),
                            Color(.systemBackground),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .ignoresSafeArea()
                }
                Tab("Коллекция", systemImage: "music.note.list") {
                    Color(.systemBackground).ignoresSafeArea()
                }
            }
            .tabViewBottomAccessory(isEnabled: true) {
                MiniPlayerAccessoryView(
                    track: track,
                    isPlaying: true,
                    progress: progress,
                    onTap: {},
                    onTogglePlayPause: {},
                    onNext: {}
                )
            }
        } else {
            VStack(spacing: 12) {
                Text("Requires iOS 26.1+ Simulator")
                    .font(.headline)
                    .foregroundStyle(.secondary)
                MiniPlayerView(
                    track: track,
                    isPlaying: true,
                    progress: progress,
                    onTap: {},
                    onTogglePlayPause: {},
                    onNext: {}
                )
                .padding(.horizontal, MiniPlayerMetrics.floatingHorizontalPadding)
            }
        }
    }
    .environmentObject(AppSessionViewModel.preview(isPlaying: true, withTrack: true))
    .tint(.yaWaveDefaultAccent)
    .preferredColorScheme(.dark)
}
#endif
