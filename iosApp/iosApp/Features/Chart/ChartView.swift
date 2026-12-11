import SwiftUI
import Shared

struct ChartView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    private var chart: ChartUiState {
        uiState.chart
    }

    private var allTracks: [Track] {
        chart.tracks.map(\.track)
    }

    var body: some View {
        Group {
            if chart.loading && chart.tracks.isEmpty {
                ProgressView()
                    .controlSize(.large)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let error = chart.error, !error.isEmpty, chart.tracks.isEmpty {
                VStack(spacing: 12) {
                    Image(systemName: "chart.bar.xaxis")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(error)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    Button {
                        store.navigate(route: AppRouteChart.shared)
                    } label: {
                        Text(strings.retry)
                            .singleLineButtonLabel()
                    }
                    .adaptiveGlassButtonStyle(prominent: true)
                }
                .padding(32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if chart.tracks.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "chart.bar")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(strings.chartEmpty)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .padding(32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        actionHeader
                            .padding(.horizontal, 16)
                            .padding(.top, 8)
                            .padding(.bottom, 14)

                        let tracks = allTracks
                        ForEach(Array(chart.tracks.enumerated()), id: \.offset) { idx, item in
                            HStack(spacing: 10) {
                                VStack(spacing: 2) {
                                    Text("\(item.position)")
                                        .font(.subheadline.weight(.bold).monospacedDigit())
                                        .foregroundStyle(item.position <= 3 ? Color.accentColor : Color.secondary)

                                    trendBadge(item.progress)
                                }
                                .frame(width: 28)

                                TrackRowView(
                                    track: item.track,
                                    isCurrent: uiState.player.currentTrack?.id == item.track.id,
                                    isPlaying: uiState.player.isPlaying,
                                    isLiked: uiState.likedTrackIds.contains(item.track.id),
                                    isDisliked: uiState.dislikedTrackIds.contains(item.track.id),
                                    isAiFlagged: uiState.sloplessAiTrackIds.contains(item.track.id),
                                    strings: strings,
                                    onTap: {
                                        store.playOrToggleQueueTrack(
                                            tracks: tracks,
                                            startIndex: Int32(idx),
                                            sourceTitle: strings.chart,
                                            sourceHeader: strings.chart,
                                            sourceTarget: "chart"
                                        )
                                    },
                                    onToggleLike: { store.toggleLike(track: item.track) },
                                    onToggleDislike: { store.toggleDislike(track: item.track) },
                                    onPlayNext: { store.playNextInQueue(track: item.track) },
                                    onAddToQueue: { store.appendToQueue(track: item.track) },
                                    onStartTrackWave: { store.startTrackWave(track: item.track) },
                                    onOpenAlbum: item.track.albumId.map { albumId in
                                        { store.openTarget(target: ApiTarget.shared.album(id: albumId), title: item.track.albumTitle) }
                                    },
                                    onOpenArtist: { artist in
                                        store.openTarget(target: ApiTarget.shared.artist(id: artist.id), title: artist.name)
                                    },
                                    onTrackInfo: { store.openTrackInfoPanel(track: item.track) }
                                )
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 6)

                            if idx < chart.tracks.count - 1 {
                                Divider()
                                    .padding(.leading, 102)
                            }
                        }
                    }
                    .padding(.bottom, 20)
                }
            }
        }
        .navigationTitle(strings.chart)
        .navigationBarTitleDisplayMode(.large)
    }

    private var actionHeader: some View {
        AdaptiveGlassContainer(spacing: 10) {
            HStack(spacing: 10) {
                Button {
                    let tracks = allTracks
                    guard !tracks.isEmpty else { return }
                    store.playQueue(
                        tracks: tracks,
                        startIndex: 0,
                        sourceTitle: strings.chart,
                        sourceHeader: strings.chart,
                        sourceTarget: "chart"
                    )
                } label: {
                    Label(strings.listen, systemImage: "play.fill")
                        .font(.subheadline.weight(.semibold))
                        .singleLineButtonLabel()
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .adaptiveGlassButtonStyle(prominent: true)
                .disabled(allTracks.isEmpty)

                Button {
                    let tracks = allTracks
                    guard !tracks.isEmpty else { return }
                    if !uiState.player.shuffle {
                        store.toggleShuffle()
                    }
                    let randomIdx = Int32.random(in: 0..<Int32(tracks.count))
                    store.playQueue(
                        tracks: tracks,
                        startIndex: randomIdx,
                        sourceTitle: strings.chart,
                        sourceHeader: strings.chart,
                        sourceTarget: "chart"
                    )
                } label: {
                    Label(strings.shuffle, systemImage: "shuffle")
                        .font(.subheadline.weight(.semibold))
                        .singleLineButtonLabel()
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .adaptiveGlassButtonStyle(prominent: false)
                .disabled(allTracks.isEmpty)
            }
        }
    }

    @ViewBuilder
    private func trendBadge(_ progress: String) -> some View {
        switch progress {
        case "up":
            Image(systemName: "arrowtriangle.up.fill")
                .font(.system(size: 8))
                .foregroundStyle(.green)
        case "down":
            Image(systemName: "arrowtriangle.down.fill")
                .font(.system(size: 8))
                .foregroundStyle(.red)
        case "new":
            Text("NEW")
                .font(.system(size: 7, weight: .bold))
                .foregroundStyle(Color.accentColor)
        default:
            Image(systemName: "minus")
                .font(.system(size: 8))
                .foregroundStyle(.secondary.opacity(0.6))
        }
    }
}

#if DEBUG
private struct ChartPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                ChartView(uiState: uiState, store: store, strings: session.strings)
            }
        }
        .tint(session.accentColor)
        .preferredColorScheme(.dark)
    }
}

#Preview("Chart") {
    ChartPreviewHost()
}
#endif
