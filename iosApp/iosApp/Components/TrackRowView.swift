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

    var body: some View {
        rowContentButton
            .swipeActions(edge: .leading, allowsFullSwipe: true) {
                Button(action: onPlayNext) {
                    Image(systemName: "text.insert")
                }
                .tint(.indigo)
                .accessibilityLabel(strings.playNext)

                Button(action: onAddToQueue) {
                    Image(systemName: "text.append")
                }
                .tint(.blue)
                .accessibilityLabel(strings.addToQueueEnd)
            }
            .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                Button(action: onToggleLike) {
                    Image(systemName: isLiked ? "heart.slash.fill" : "heart.fill")
                }
                .tint(.pink)
                .accessibilityLabel(isLiked ? strings.unlike : strings.like)

                Button(action: onStartTrackWave) {
                    Image(systemName: "waveform")
                }
                .tint(.orange)
                .accessibilityLabel(strings.myWaveByTrack)
            }
    }

    private var rowContentButton: some View {
        Button(action: onTap) {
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
