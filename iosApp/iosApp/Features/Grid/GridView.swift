import SwiftUI
import Shared

struct GridView: View {
    let title: String
    let cards: [Card]
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    private let columns = [
        GridItem(.adaptive(minimum: 152, maximum: 200), spacing: 14, alignment: .top),
    ]

    var body: some View {
        Group {
            if cards.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "square.grid.2x2")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(strings.emptyHere)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .padding(32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVGrid(columns: columns, spacing: 18) {
                        ForEach(Array(cards.enumerated()), id: \.offset) { _, card in
                            cardCell(card)
                        }
                    }
                    .padding(16)
                }
            }
        }
        .navigationTitle(title.isEmpty ? strings.navSectionFallback : title)
        .navigationBarTitleDisplayMode(.large)
    }

    private func cardCell(_ card: Card) -> some View {
        let isLikes = TargetHelpersKt.isLikesTarget(target: card.target, playlistKind: nil)
        let isPlaylist = card.target.hasPrefix("playlist:") || isLikes
        let isAlbum = card.target.hasPrefix("album:")
        let isArtist = card.target.hasPrefix("artist:")
        let isPinned = uiState.pins.contains { $0.target == card.target }
        let covers: [String] = if isLikes {
            [card.covers.first(where: { !$0.isEmpty }) ?? uiState.resolvedLikesCover].compactMap { $0 }
        } else {
            card.covers
        }

        return MediaCardView(
            title: card.title,
            subtitle: card.subtitle.isEmpty ? card.year : card.subtitle,
            covers: covers,
            isCircle: card.round,
            isLikes: isLikes,
            explicit: card.explicit,
            width: 162
        ) {
            store.openTarget(target: card.target, title: card.title)
        }
        .contextMenu {
            if isPlaylist || isAlbum {
                Button {
                    store.playTarget(target: card.target, title: card.title)
                } label: {
                    Label(strings.play, systemImage: "play.fill")
                }
            } else if isArtist {
                Button {
                    let artistId = String(card.target.dropFirst("artist:".count))
                    store.playArtist(artistId: artistId, artistName: card.title)
                } label: {
                    Label(strings.play, systemImage: "play.fill")
                }
            }

            if isPlaylist {
                Button {
                    store.startPlaylistWave(target: card.target, title: card.title)
                } label: {
                    Label(strings.myWaveByPlaylist, systemImage: "waveform.path.ecg")
                }
            }

            if isPlaylist || isAlbum || isArtist {
                Button {
                    store.togglePin(target: card.target)
                } label: {
                    Label(isPinned ? strings.unpin : strings.pin, systemImage: isPinned ? "pin.slash" : "pin")
                }
            }

            Button {
                store.openTarget(target: card.target, title: card.title)
            } label: {
                Label(strings.open, systemImage: "arrow.up.right.square")
            }
        }
    }
}

#if DEBUG
private struct GridPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                GridView(
                    title: "Альбомы",
                    cards: IosPreviewFixtures.shared.sampleCards(),
                    uiState: uiState,
                    store: store,
                    strings: session.strings
                )
            }
        }
        .tint(session.accentColor)
        .preferredColorScheme(.dark)
    }
}

#Preview("Grid") {
    GridPreviewHost()
}
#endif
