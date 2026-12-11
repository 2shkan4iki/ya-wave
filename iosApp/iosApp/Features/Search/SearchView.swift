import SwiftUI
import Shared

struct SearchView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings
    @Binding var searchText: String

    @State private var landingMode: Int = 0 // 0 = Popular, 1 = History

    private var trimmedQuery: String {
        searchText.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var selectedResultTab: Int {
        Int(uiState.search.selectedTab)
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                if trimmedQuery.isEmpty {
                    searchLandingContent
                } else {
                    searchResultsContent
                }
            }
            .padding(.vertical, 12)
        }
        .navigationTitle(strings.navSearch)
        .onAppear {
            if searchText != uiState.search.query {
                searchText = uiState.search.query
            }
            if uiState.search.landing == nil {
                store.loadSearchLanding()
            }
            if uiState.search.historyTracks.isEmpty && uiState.search.historyCards.isEmpty && !uiState.search.historyLoading {
                store.loadSearchHistory()
            }
        }
        .onChange(of: searchText) { newQuery in
            if newQuery != store.state.value.search.query {
                store.updateSearchQuery(query: newQuery)
            }
        }
        .onChange(of: uiState.search.query) { kotlinQuery in
            if kotlinQuery == store.state.value.search.query && kotlinQuery != searchText {
                searchText = kotlinQuery
            }
        }
    }

    // MARK: - Search Landing & History

    @ViewBuilder
    private var searchLandingContent: some View {
        Picker("", selection: $landingMode) {
            Text(strings.searchTabPopular).tag(0)
            Text(strings.searchTabHistory).tag(1)
        }
        .pickerStyle(.segmented)
        .padding(.horizontal, 16)

        if landingMode == 1 {
            searchHistorySection
        } else {
            popularLandingSection
        }
    }

    @ViewBuilder
    private var popularLandingSection: some View {
        let landing = uiState.search.landing

        if let suggestions = landing?.suggestions, !suggestions.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(suggestions.enumerated()), id: \.offset) { _, suggestion in
                        Button {
                            searchText = suggestion
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "magnifyingglass")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                Text(suggestion)
                                    .font(.subheadline)
                                    .foregroundStyle(.primary)
                                    .singleLineButtonLabel()
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .adaptiveGlass(in: Capsule(), interactive: true)
                            .contentShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }

        if let chart = landing?.chart, !chart.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(strings.chart)
                        .font(.title3.weight(.bold))
                    Spacer()
                    Button {
                        store.navigate(route: AppRouteChart.shared)
                    } label: {
                        HStack(spacing: 3) {
                            Text(strings.more)
                                .font(.subheadline.weight(.medium))
                                .singleLineButtonLabel()
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                        }
                        .foregroundStyle(Color.accentColor)
                        .padding(.vertical, 6)
                        .padding(.leading, 8)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)

                let chartTracks = chart.map(\.track)
                VStack(spacing: 6) {
                    ForEach(Array(chart.prefix(5).enumerated()), id: \.offset) { idx, item in
                        HStack(spacing: 10) {
                            Text("\(item.position)")
                                .font(.subheadline.weight(.bold).monospacedDigit())
                                .foregroundStyle(.secondary)
                                .frame(width: 24, alignment: .trailing)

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
                                        tracks: chartTracks,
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
                    }
                }
            }
        }

        if let mixes = landing?.mixes, !mixes.isEmpty {
            cardsShelf(title: strings.searchCollections, cards: mixes)
        }

        if let newPlaylists = landing?.newPlaylists, !newPlaylists.isEmpty {
            cardsShelf(title: strings.searchNewPlaylists, cards: newPlaylists)
        }

        if let missed = landing?.missed, !missed.isEmpty {
            cardsShelf(title: strings.navTrends, cards: missed)
        }

        if landing == nil {
            ProgressView()
                .frame(maxWidth: .infinity)
                .padding(.top, 48)
        }
    }

    @ViewBuilder
    private var searchHistorySection: some View {
        let historyTracks = uiState.search.historyTracks
        let historyCards = uiState.search.historyCards.isEmpty
            ? (uiState.search.landing?.history ?? [])
            : uiState.search.historyCards

        if uiState.search.historyLoading && historyTracks.isEmpty && historyCards.isEmpty {
            ProgressView()
                .frame(maxWidth: .infinity)
                .padding(.top, 48)
        } else if historyTracks.isEmpty && historyCards.isEmpty {
            VStack(spacing: 10) {
                Image(systemName: "clock")
                    .font(.largeTitle)
                    .foregroundStyle(.tertiary)
                Text(strings.searchHistoryEmpty)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.top, 56)
        } else {
            if !historyCards.isEmpty {
                cardsShelf(title: strings.searchRecentlySearched, cards: historyCards)
            }

            if !historyTracks.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    Text(strings.tracks)
                        .font(.title3.weight(.bold))
                        .padding(.horizontal, 16)

                    VStack(spacing: 6) {
                        ForEach(Array(historyTracks.enumerated()), id: \.offset) { idx, track in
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
                                        tracks: historyTracks,
                                        startIndex: Int32(idx),
                                        sourceTitle: strings.searchHistoryTitle,
                                        sourceHeader: strings.navSearch,
                                        sourceTarget: "search"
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
                        }
                    }
                }
            }
        }
    }

    // MARK: - Search Results

    @ViewBuilder
    private var searchResultsContent: some View {
        if !uiState.search.suggestions.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(uiState.search.suggestions.enumerated()), id: \.offset) { _, suggestion in
                        Button {
                            searchText = suggestion
                        } label: {
                            Text(suggestion)
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.primary)
                                .singleLineButtonLabel()
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .adaptiveGlass(in: Capsule(), interactive: true)
                                .contentShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }

        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                resultTabChip(index: 0, title: strings.filterAll)
                resultTabChip(index: 1, title: strings.tracks)
                resultTabChip(index: 2, title: strings.albums)
                resultTabChip(index: 3, title: strings.artists)
                resultTabChip(index: 4, title: strings.playlists)
            }
            .padding(.horizontal, 16)
        }

        if uiState.search.loading && uiState.search.result == nil {
            ProgressView()
                .frame(maxWidth: .infinity)
                .padding(.top, 56)
        } else if let error = uiState.search.error, !error.isEmpty {
            VStack(spacing: 10) {
                Text(error)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button {
                    store.updateSearchQuery(query: searchText)
                } label: {
                    Text(strings.retry)
                        .singleLineButtonLabel()
                }
                .adaptiveGlassButtonStyle(prominent: true)
            }
            .frame(maxWidth: .infinity)
            .padding(.top, 48)
        } else if let result = uiState.search.result {
            let hasAny = !result.tracks.isEmpty
                || !result.artists.isEmpty
                || !result.albums.isEmpty
                || !result.playlists.isEmpty

            if !hasAny {
                VStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .font(.largeTitle)
                        .foregroundStyle(.tertiary)
                    Text(strings.searchNothingFound)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.top, 56)
            } else {
                switch selectedResultTab {
                case 1:
                    tracksResultSection(tracks: result.tracks, showHeader: false)
                case 2:
                    albumsGridSection(albums: result.albums)
                case 3:
                    artistsListSection(artists: result.artists)
                case 4:
                    playlistsGridSection(playlists: result.playlists)
                default:
                    if !result.artists.isEmpty {
                        artistsShelfSection(artists: result.artists)
                    }
                    if !result.tracks.isEmpty {
                        tracksResultSection(tracks: Array(result.tracks.prefix(8)), showHeader: true)
                    }
                    if !result.albums.isEmpty {
                        albumsShelfSection(albums: result.albums)
                    }
                    if !result.playlists.isEmpty {
                        playlistsShelfSection(playlists: result.playlists)
                    }
                }
            }
        }
    }

    private func resultTabChip(index: Int, title: String) -> some View {
        let isSelected = selectedResultTab == index
        return Button {
            store.selectSearchTab(index: Int32(index))
        } label: {
            Text(title)
                .font(.subheadline.weight(isSelected ? .semibold : .medium))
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

    // MARK: - Result Sections

    private func tracksResultSection(tracks: [Track], showHeader: Bool) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if showHeader {
                Text(strings.tracks)
                    .font(.title3.weight(.bold))
                    .padding(.horizontal, 16)
            }

            VStack(spacing: 6) {
                ForEach(Array(tracks.enumerated()), id: \.offset) { idx, track in
                    TrackRowView(
                        track: track,
                        isCurrent: uiState.player.currentTrack?.id == track.id,
                        isPlaying: uiState.player.isPlaying,
                        isLiked: uiState.likedTrackIds.contains(track.id),
                        isDisliked: uiState.dislikedTrackIds.contains(track.id),
                        isAiFlagged: uiState.sloplessAiTrackIds.contains(track.id),
                        strings: strings,
                        onTap: {
                            store.recordSearchClick(
                                blockType: "track",
                                rawId: track.id,
                                clickType: "play",
                                blockPosition: 0,
                                position: Int32(idx),
                                track: track,
                                card: nil
                            )
                            store.playOrToggleQueueTrack(
                                tracks: tracks,
                                startIndex: Int32(idx),
                                sourceTitle: strings.searchTitle(query: uiState.search.query),
                                sourceHeader: strings.navSearch,
                                sourceTarget: "search"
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
                }
            }
        }
    }

    private func artistsShelfSection(artists: [Artist]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(strings.artists)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(Array(artists.enumerated()), id: \.offset) { idx, artist in
                        MediaCardView(artist: artist, width: 112) {
                            store.recordSearchClick(
                                blockType: "artist",
                                rawId: artist.id,
                                clickType: "navigate",
                                blockPosition: 0,
                                position: Int32(idx),
                                track: nil,
                                card: nil
                            )
                            store.openTarget(target: ApiTarget.shared.artist(id: artist.id), title: artist.name)
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func artistsListSection(artists: [Artist]) -> some View {
        VStack(spacing: 10) {
            ForEach(Array(artists.enumerated()), id: \.offset) { idx, artist in
                Button {
                    store.recordSearchClick(
                        blockType: "artist",
                        rawId: artist.id,
                        clickType: "navigate",
                        blockPosition: 0,
                        position: Int32(idx),
                        track: nil,
                        card: nil
                    )
                    store.openTarget(target: ApiTarget.shared.artist(id: artist.id), title: artist.name)
                } label: {
                    HStack(spacing: 12) {
                        CoverArtView(uri: artist.cover, size: 52, isCircle: true, placeholderIcon: "person.fill")
                        Text(artist.name)
                            .font(.body.weight(.medium))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .padding(.horizontal, 16)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func albumsShelfSection(albums: [Album]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(strings.albums)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(Array(albums.enumerated()), id: \.offset) { idx, album in
                        MediaCardView(album: album, width: 148) {
                            store.recordSearchClick(
                                blockType: "album",
                                rawId: album.id,
                                clickType: "navigate",
                                blockPosition: 0,
                                position: Int32(idx),
                                track: nil,
                                card: nil
                            )
                            store.openTarget(target: ApiTarget.shared.album(id: album.id), title: album.title)
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func albumsGridSection(albums: [Album]) -> some View {
        let columns = [
            GridItem(.flexible(), spacing: 14),
            GridItem(.flexible(), spacing: 14),
        ]

        return LazyVGrid(columns: columns, spacing: 16) {
            ForEach(Array(albums.enumerated()), id: \.offset) { idx, album in
                MediaCardView(album: album, width: 164) {
                    store.recordSearchClick(
                        blockType: "album",
                        rawId: album.id,
                        clickType: "navigate",
                        blockPosition: 0,
                        position: Int32(idx),
                        track: nil,
                        card: nil
                    )
                    store.openTarget(target: ApiTarget.shared.album(id: album.id), title: album.title)
                }
            }
        }
        .padding(.horizontal, 16)
    }

    private func playlistsShelfSection(playlists: [Playlist]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(strings.playlists)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(Array(playlists.enumerated()), id: \.offset) { idx, playlist in
                        MediaCardView(playlist: playlist, width: 148) {
                            store.recordSearchClick(
                                blockType: "playlist",
                                rawId: "\(playlist.uid):\(playlist.kind)",
                                clickType: "navigate",
                                blockPosition: 0,
                                position: Int32(idx),
                                track: nil,
                                card: nil
                            )
                            store.openTarget(
                                target: ApiTarget.shared.playlist(uid: playlist.uid, kind: playlist.kind),
                                title: playlist.title
                            )
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func playlistsGridSection(playlists: [Playlist]) -> some View {
        let columns = [
            GridItem(.flexible(), spacing: 14),
            GridItem(.flexible(), spacing: 14),
        ]

        return LazyVGrid(columns: columns, spacing: 16) {
            ForEach(Array(playlists.enumerated()), id: \.offset) { idx, playlist in
                MediaCardView(playlist: playlist, width: 164) {
                    store.recordSearchClick(
                        blockType: "playlist",
                        rawId: "\(playlist.uid):\(playlist.kind)",
                        clickType: "navigate",
                        blockPosition: 0,
                        position: Int32(idx),
                        track: nil,
                        card: nil
                    )
                    store.openTarget(
                        target: ApiTarget.shared.playlist(uid: playlist.uid, kind: playlist.kind),
                        title: playlist.title
                    )
                }
            }
        }
        .padding(.horizontal, 16)
    }

    private func cardsShelf(title: String, cards: [Card]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(Array(cards.enumerated()), id: \.offset) { _, card in
                        MediaCardView(card: card, width: 148) {
                            if !card.target.isEmpty {
                                store.openTarget(target: card.target, title: card.title)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

#if DEBUG
private struct SearchPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview()
    @State private var searchText: String = ""

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                SearchView(
                    uiState: uiState,
                    store: store,
                    strings: session.strings,
                    searchText: $searchText
                )
            }
        }
        .searchable(text: $searchText, prompt: session.strings.searchPlaceholder)
        .tint(session.accentColor)
        .preferredColorScheme(.dark)
    }
}

#Preview("Search — Landing") {
    SearchPreviewHost()
}
#endif
