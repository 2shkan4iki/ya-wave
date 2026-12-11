import SwiftUI
import Shared

struct TrackRowView: View {
    let track: Track
    let isCurrent: Bool
    let isPlaying: Bool
    let isLiked: Bool
    let isDisliked: Bool
    let isAiFlagged: Bool
    let strings: AppStrings
    let onTap: () -> Void
    let onToggleLike: () -> Void
    let onToggleDislike: () -> Void
    let onPlayNext: () -> Void
    let onAddToQueue: () -> Void
    let onStartTrackWave: () -> Void
    let onOpenAlbum: (() -> Void)?
    let onOpenArtist: ((Named) -> Void)?
    let onTrackInfo: () -> Void

    @State private var swipeOffset: CGFloat = 0
    @State private var isSwipingHorizontally: Bool = false

    private let actionRevealWidth: CGFloat = 112

    var body: some View {
        ZStack {
            // Revealed background actions for right & left swipes (Item 19)
            HStack(spacing: 0) {
                if swipeOffset > 4 {
                    HStack(spacing: 6) {
                        swipeActionButton(
                            icon: "text.insert",
                            tint: Color.indigo,
                            label: strings.playNext
                        ) {
                            closeSwipeAndRun(onPlayNext)
                        }
                        swipeActionButton(
                            icon: "text.append",
                            tint: Color.blue,
                            label: strings.addToQueueEnd
                        ) {
                            closeSwipeAndRun(onAddToQueue)
                        }
                    }
                    .padding(.leading, 4)
                    .transition(.opacity)
                }

                Spacer(minLength: 0)

                if swipeOffset < -4 {
                    HStack(spacing: 6) {
                        swipeActionButton(
                            icon: isLiked ? "heart.slash.fill" : "heart.fill",
                            tint: Color.pink,
                            label: isLiked ? strings.unlike : strings.like
                        ) {
                            closeSwipeAndRun(onToggleLike)
                        }
                        swipeActionButton(
                            icon: "waveform",
                            tint: Color.orange,
                            label: strings.myWaveByTrack
                        ) {
                            closeSwipeAndRun(onStartTrackWave)
                        }
                    }
                    .padding(.trailing, 4)
                    .transition(.opacity)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            rowContentButton
                .background {
                    if abs(swipeOffset) > 1 {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(.ultraThinMaterial)
                    }
                }
                .offset(x: swipeOffset)
                .highPriorityGesture(
                    DragGesture(minimumDistance: 14, coordinateSpace: .local)
                        .onChanged { value in
                            let dx = value.translation.width
                            let dy = value.translation.height
                            if !isSwipingHorizontally {
                                guard abs(dx) > abs(dy) * 1.35 && abs(dx) > 12 else { return }
                                isSwipingHorizontally = true
                            }
                            let clamped = min(max(dx, -(actionRevealWidth + 32)), actionRevealWidth + 32)
                            swipeOffset = clamped
                        }
                        .onEnded { value in
                            guard isSwipingHorizontally else { return }
                            isSwipingHorizontally = false
                            let dx = value.translation.width
                            let predicted = value.predictedEndTranslation.width
                            withAnimation(.spring(response: 0.26, dampingFraction: 0.84)) {
                                if dx > actionRevealWidth * 0.95 || predicted > 180 {
                                    // Full quick-swipe right: trigger Play Next and spring closed
                                    swipeOffset = 0
                                    onPlayNext()
                                } else if dx > 42 {
                                    swipeOffset = actionRevealWidth
                                } else if dx < -(actionRevealWidth * 0.95) || predicted < -180 {
                                    // Full quick-swipe left: trigger Like and spring closed
                                    swipeOffset = 0
                                    onToggleLike()
                                } else if dx < -42 {
                                    swipeOffset = -actionRevealWidth
                                } else {
                                    swipeOffset = 0
                                }
                            }
                        }
                )
        }
        .clipped()
    }

    private func closeSwipeAndRun(_ action: @escaping () -> Void) {
        withAnimation(.spring(response: 0.24, dampingFraction: 0.86)) {
            swipeOffset = 0
        }
        action()
    }

    private func swipeActionButton(
        icon: String,
        tint: Color,
        label: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 48, height: 48)
                .background(tint, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }

    private var rowContentButton: some View {
        Button {
            if abs(swipeOffset) > 4 {
                withAnimation(.spring(response: 0.24, dampingFraction: 0.86)) {
                    swipeOffset = 0
                }
            } else {
                onTap()
            }
        } label: {
            HStack(spacing: 12) {
                ZStack {
                    CoverArtView(uri: track.cover, size: 48, cornerRadius: 8)
                    if isCurrent {
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(.black.opacity(0.45))
                        Image(systemName: isPlaying ? "waveform" : "pause.fill")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                }
                .frame(width: 48, height: 48)

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 5) {
                        Text(track.title)
                            .font(.body.weight(isCurrent ? .semibold : .regular))
                            .foregroundStyle(isCurrent ? Color.accentColor : Color.primary)
                            .lineLimit(1)

                        if !track.version.isEmpty {
                            Text(track.version)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }

                        if track.explicit {
                            Text("E")
                                .font(.system(size: 9, weight: .bold))
                                .padding(.horizontal, 4)
                                .padding(.vertical, 1)
                                .background(Color.secondary.opacity(0.22), in: RoundedRectangle(cornerRadius: 3, style: .continuous))
                                .foregroundStyle(.secondary)
                        }

                        if isAiFlagged {
                            Text("AI")
                                .font(.system(size: 9, weight: .bold))
                                .padding(.horizontal, 4)
                                .padding(.vertical, 1)
                                .background(Color.orange.opacity(0.24), in: RoundedRectangle(cornerRadius: 3, style: .continuous))
                                .foregroundStyle(.orange)
                        }
                    }

                    Text(track.artists)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Spacer(minLength: 8)

                Button(action: onToggleLike) {
                    Image(systemName: isLiked ? "heart.fill" : "heart")
                        .font(.system(size: 16, weight: .medium))
                        .foregroundStyle(isLiked ? Color.accentColor : Color.secondary)
                        .frame(width: 36, height: 36)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if track.durationMs > 0 {
                    Text(Fmt.shared.mmSs(ms: track.durationMs))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .frame(minWidth: 36, alignment: .trailing)
                }
            }
            .padding(.vertical, 2)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button(action: onPlayNext) {
                Label(strings.playNext, systemImage: "text.insert")
            }
            Button(action: onAddToQueue) {
                Label(strings.addToQueueEnd, systemImage: "text.append")
            }
            Button(action: onStartTrackWave) {
                Label(strings.myWaveByTrack, systemImage: "waveform.path.ecg")
            }

            Divider()

            Button(action: onToggleLike) {
                Label(isLiked ? strings.unlike : strings.like, systemImage: isLiked ? "heart.slash" : "heart")
            }
            Button(action: onToggleDislike) {
                Label(isDisliked ? strings.removeFromDisliked : strings.dislike, systemImage: "hand.thumbsdown")
            }

            Divider()

            if let onOpenAlbum, let albumId = track.albumId, !albumId.isEmpty {
                Button(action: onOpenAlbum) {
                    Label(strings.goToAlbum, systemImage: "square.stack")
                }
            }

            if let onOpenArtist, let firstArtist = track.allArtists().first {
                Button {
                    onOpenArtist(firstArtist)
                } label: {
                    Label(strings.goToArtist, systemImage: "person.wave.2")
                }
            }

            Button(action: onTrackInfo) {
                Label(strings.aboutTrack, systemImage: "info.circle")
            }

            if let shareURL = URL(string: ApiLinks.shared.trackLink(track: track)) {
                ShareLink(item: shareURL) {
                    Label(strings.share, systemImage: "square.and.arrow.up")
                }
            }
        }
    }
}

#if DEBUG
#Preview("Track Rows") {
    let tracks = IosPreviewFixtures.shared.sampleTracks()
    let strings = IosPreviewFixtures.shared.strings(lang: "ru")
    return List {
        ForEach(Array(tracks.enumerated()), id: \.offset) { idx, track in
            TrackRowView(
                track: track,
                isCurrent: idx == 1,
                isPlaying: idx == 1,
                isLiked: idx == 2,
                isDisliked: false,
                isAiFlagged: idx == 3,
                strings: strings,
                onTap: {},
                onToggleLike: {},
                onToggleDislike: {},
                onPlayNext: {},
                onAddToQueue: {},
                onStartTrackWave: {},
                onOpenAlbum: {},
                onOpenArtist: { _ in },
                onTrackInfo: {}
            )
        }
    }
    .listStyle(.plain)
    .tint(.yaWaveDefaultAccent)
    .preferredColorScheme(.dark)
}
#endif
