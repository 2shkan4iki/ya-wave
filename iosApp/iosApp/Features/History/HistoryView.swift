import SwiftUI
import Shared

struct HistoryView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    private var hist: HistoryUiState {
        uiState.history
    }

    private var selectedDayIndex: Int {
        guard !hist.days.isEmpty else { return 0 }
        return min(max(Int(hist.selectedDayIndex), 0), hist.days.count - 1)
    }

    var body: some View {
        Group {
            if hist.loading && hist.days.isEmpty {
                ProgressView()
                    .controlSize(.large)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if hist.days.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "clock.arrow.circlepath")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(hist.error ?? strings.historyEmpty)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .padding(32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                let day = hist.days[selectedDayIndex]
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 20) {
                        if hist.days.count > 1 {
                            dayTabsBar
                        }

                        ForEach(Array(day.groups.enumerated()), id: \.offset) { _, group in
                            historyGroupSection(group)
                        }
                    }
                    .padding(.vertical, 12)
                }
            }
        }
        .navigationTitle(strings.listeningHistory)
        .navigationBarTitleDisplayMode(.large)
    }

    private var dayTabsBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(Array(hist.days.enumerated()), id: \.offset) { idx, day in
                    let isSelected = idx == selectedDayIndex
                    Button {
                        store.selectHistoryDay(index: Int32(idx))
                    } label: {
                        Text(day.date)
                            .font(.subheadline.weight(isSelected ? .semibold : .regular))
                            .foregroundStyle(isSelected ? .white : .primary)
                            .singleLineButtonLabel()
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .adaptiveGlass(
                                in: Capsule(),
                                interactive: true,
                                tint: isSelected ? Color.accentColor : nil
                            )
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private func historyGroupSection(_ group: HistoryGroup) -> some View {
        let groupTitle = group.title.isEmpty ? strings.listeningSessionFallback : group.title
        return VStack(alignment: .leading, spacing: 8) {
            groupHeader(group: group, title: groupTitle)
                .padding(.horizontal, 16)

            VStack(spacing: 0) {
                ForEach(Array(group.tracks.enumerated()), id: \.offset) { tIdx, track in
                    TrackRowView(
                        track: track,
                        isCurrent: uiState.player.currentTrack?.id == track.id,
                        isPlaying: uiState.player.isPlaying,
                        isLiked: uiState.likedTrackIds.contains(track.id),
                        isDisliked: uiState.dislikedTrackIds.contains(track.id),
                        isAiFlagged: uiState.sloplessAiTrackIds.contains(track.id),
                        strings: strings,
                        onTap: {
                            store.playOrToggleQueueTrack(
                                tracks: group.tracks,
                                startIndex: Int32(tIdx),
                                sourceTitle: groupTitle,
                                sourceHeader: group.subtitle,
                                sourceTarget: group.target
                            )
                        },
                        onToggleLike: { store.toggleLike(track: track) },
                        onToggleDislike: { store.toggleDislike(track: track) },
                        onPlayNext: { store.playNextInQueue(track: track) },
                        onAddToQueue: { store.appendToQueue(track: track) },
                        onStartTrackWave: { store.startTrackWave(track: track) },
                        onOpenAlbum: track.albumId.map { albumId in
                            { store.openTarget(target: ApiTarget.shared.album(id: albumId), title: track.albumTitle) }
                        },
                        onOpenArtist: { artist in
                            store.openTarget(target: ApiTarget.shared.artist(id: artist.id), title: artist.name)
                        },
                        onTrackInfo: { store.openTrackInfoPanel(track: track) }
                    )
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)

                    if tIdx < group.tracks.count - 1 {
                        Divider()
                            .padding(.leading, 76)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func groupHeader(group: HistoryGroup, title: String) -> some View {
        let content = HStack(spacing: 10) {
            if let cover = group.cover, !cover.isEmpty {
                CoverArtView(
                    uri: cover,
                    size: 36,
                    cornerRadius: 8,
                    isCircle: group.kind == .artist
                )
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.headline)
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if !group.subtitle.isEmpty {
                    Text(group.subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer()

            if !group.target.isEmpty {
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
        }

        if !group.target.isEmpty {
            Button {
                store.openTarget(target: group.target, title: group.title)
            } label: {
                content
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        } else {
            content
        }
    }
}

#if DEBUG
private struct HistoryPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                HistoryView(uiState: uiState, store: store, strings: session.strings)
            }
        }
        .tint(session.accentColor)
        .preferredColorScheme(.dark)
    }
}

#Preview("History") {
    HistoryPreviewHost()
}
#endif
