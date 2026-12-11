import SwiftUI
import Shared

struct CollectionView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @State private var isCreatePlaylistPresented: Bool = false
    @State private var newPlaylistTitle: String = ""

    private var data: UserCollection? {
        uiState.collection.data
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 24) {
                likesHeroCard
                    .padding(.horizontal, 16)

                quickLinksGrid
                    .padding(.horizontal, 16)

                if !uiState.pins.isEmpty {
                    pinsSection
                }

                if let rooms = data?.vibeRooms, !rooms.isEmpty {
                    vibeRoomsSection(rooms: rooms)
                }

                if let topArtists = data?.topArtists, !topArtists.isEmpty {
                    topArtistsSection(topArtists: topArtists)
                }

                playlistsSection

                albumsSection

                if let error = uiState.collection.error, !error.isEmpty, data == nil {
                    errorBanner(error)
                        .padding(.horizontal, 16)
                }
            }
            .padding(.vertical, 12)
        }
        .navigationTitle(strings.navCollection)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button {
                    newPlaylistTitle = ""
                    isCreatePlaylistPresented = true
                } label: {
                    Image(systemName: "plus")
                }
                .accessibilityLabel(strings.newPlaylist)

                Button {
                    store.navigate(route: AppRouteSettings.shared)
                } label: {
                    Image(systemName: "gearshape")
                }
                .accessibilityLabel(strings.settings)
            }
        }
        .alert(strings.createPlaylist, isPresented: $isCreatePlaylistPresented) {
            TextField(strings.playlistTitlePlaceholder, text: $newPlaylistTitle)
            Button(strings.cancel, role: .cancel) {}
            Button(strings.create) {
                let trimmed = newPlaylistTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                if !trimmed.isEmpty {
                    store.createNewPlaylist(title: trimmed)
                }
            }
        }
        .refreshable {
            store.loadCollection()
        }
        .onAppear {
            if uiState.collection.data == nil && !uiState.collection.loading {
                store.loadCollection()
            }
        }
    }

    // MARK: - Hero Likes Card

    private var likesHeroCard: some View {
        let likesCount = data?.likesCount ?? Int64(uiState.likedTrackIds.count)

        return HStack(spacing: 14) {
            Button {
                store.openTarget(target: "likes", title: strings.likesTitle)
            } label: {
                HStack(spacing: 14) {
                    CoverArtView(
                        uri: uiState.resolvedLikesCover,
                        size: 64,
                        cornerRadius: 14,
                        isLikes: true
                    )

                    VStack(alignment: .leading, spacing: 4) {
                        Text(strings.likesTitle)
                            .font(.title3.weight(.bold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)

                        if likesCount > 0 {
                            Text(Fmt.shared.tracksWord(n: likesCount))
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }

                    Spacer(minLength: 4)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button {
                store.playTarget(target: "likes", title: strings.likesTitle)
            } label: {
                Image(systemName: "play.fill")
                    .font(.system(size: 18, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .adaptiveGlass(in: Circle(), interactive: true, tint: Color.accentColor)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(strings.play)
        }
        .padding(14)
        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 20, style: .continuous), interactive: true)
    }

    // MARK: - Quick Links (2x2 Grid)

    private var quickLinksGrid: some View {
        let columns = [
            GridItem(.flexible(), spacing: 10),
            GridItem(.flexible(), spacing: 10),
        ]

        return LazyVGrid(columns: columns, spacing: 10) {
            quickLinkTile(
                title: strings.favoriteArtists,
                icon: "person.2.fill",
                tint: .purple
            ) {
                store.navigate(route: AppRouteArtists.shared)
            }

            quickLinkTile(
                title: strings.historyShort,
                icon: "clock.arrow.circlepath",
                tint: .blue
            ) {
                store.navigate(route: AppRouteHistory.shared)
            }

            quickLinkTile(
                title: strings.chart,
                icon: "chart.bar.fill",
                tint: .pink
            ) {
                store.navigate(route: AppRouteChart.shared)
            }

            quickLinkTile(
                title: strings.settings,
                icon: "gearshape.fill",
                tint: .gray
            ) {
                store.navigate(route: AppRouteSettings.shared)
            }
        }
    }

    private func quickLinkTile(
        title: String,
        icon: String,
        tint: Color,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: icon)
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(tint)
                    .frame(width: 32, height: 32)
                    .background(tint.opacity(0.16), in: RoundedRectangle(cornerRadius: 8, style: .continuous))

                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous), interactive: true)
        }
        .buttonStyle(.plain)
    }

    // MARK: - Pinned Items

    private var pinsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(strings.pin)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(Array(uiState.pins.enumerated()), id: \.offset) { _, pin in
                        Button {
                            store.openPin(pin: pin)
                        } label: {
                            HStack(spacing: 10) {
                                CoverArtView(
                                    uri: pin.cover,
                                    size: 38,
                                    cornerRadius: 8,
                                    isCircle: pin.round,
                                    isLikes: TargetHelpersKt.isLikesTarget(target: pin.target, playlistKind: nil)
                                )
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(pin.title)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    if !pin.subtitle.isEmpty {
                                        Text(pin.subtitle)
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                }
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .adaptiveGlass(in: Capsule(), interactive: true)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    // MARK: - Vibe Rooms

    private func vibeRoomsSection(rooms: [VibeRoom]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(strings.myWaveForTwo)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(Array(rooms.enumerated()), id: \.offset) { _, room in
                        Button {
                            store.openVibeRoom(room: room)
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: "person.2.wave.2.fill")
                                    .font(.headline)
                                    .foregroundStyle(Color.accentColor)
                                Text(room.name.isEmpty ? strings.myWaveForTwo : room.name)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 12)
                            .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous), interactive: true)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    // MARK: - Top Artists

    private func topArtistsSection(topArtists: [TopArtist]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(strings.yourMonthTop)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: 14) {
                    ForEach(Array(topArtists.enumerated()), id: \.offset) { _, item in
                        Button {
                            store.openTarget(
                                target: ApiTarget.shared.artist(id: item.artist.id),
                                title: item.artist.name
                            )
                        } label: {
                            VStack(spacing: 6) {
                                ZStack(alignment: .bottomTrailing) {
                                    CoverArtView(
                                        uri: item.artist.cover,
                                        size: 96,
                                        isCircle: true,
                                        placeholderIcon: "person.fill"
                                    )
                                    Text("#\(item.position)")
                                        .font(.caption2.weight(.bold).monospacedDigit())
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Color.accentColor, in: Capsule())
                                }

                                Text(item.artist.name)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                    .frame(width: 96)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    // MARK: - Playlists Section

    private var playlistsSection: some View {
        let tabs = data?.playlistTabs ?? []
        let selectedIdx = tabs.isEmpty ? 0 : min(max(Int(uiState.collection.selectedPlaylistTab), 0), tabs.count - 1)
        let playlists: [Playlist] = if !tabs.isEmpty {
            (tabs[selectedIdx].second as? [Playlist]) ?? []
        } else {
            uiState.userPlaylists
        }

        return Group {
            if !playlists.isEmpty || !tabs.isEmpty {
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        Text(strings.myPlaylists)
                            .font(.title3.weight(.bold))
                        Spacer()
                        Button {
                            newPlaylistTitle = ""
                            isCreatePlaylistPresented = true
                        } label: {
                            Label(strings.newPlaylist, systemImage: "plus")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(Color.accentColor)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 16)

                    if tabs.count > 1 {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(Array(tabs.enumerated()), id: \.offset) { idx, pair in
                                    let tabTitle = (pair.first as? String) ?? ""
                                    let isSelected = idx == selectedIdx
                                    Button {
                                        store.selectCollectionPlaylistTab(index: Int32(idx))
                                    } label: {
                                        Text(tabTitle)
                                            .font(.caption.weight(isSelected ? .semibold : .medium))
                                            .foregroundStyle(isSelected ? .white : .primary)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 7)
                                            .adaptiveGlass(
                                                in: Capsule(),
                                                interactive: true,
                                                tint: isSelected ? Color.accentColor : nil
                                            )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }

                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 14) {
                            ForEach(Array(playlists.enumerated()), id: \.offset) { _, playlist in
                                MediaCardView(playlist: playlist, width: 148) {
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
        }
    }

    // MARK: - Albums Section

    private var albumsSection: some View {
        let tabs = data?.albumTabs ?? []
        let selectedIdx = tabs.isEmpty ? 0 : min(max(Int(uiState.collection.selectedAlbumTab), 0), tabs.count - 1)
        let albums: [Album] = tabs.isEmpty ? [] : ((tabs[selectedIdx].second as? [Album]) ?? [])

        return Group {
            if !albums.isEmpty {
                VStack(alignment: .leading, spacing: 12) {
                    Text(strings.favoriteAlbums)
                        .font(.title3.weight(.bold))
                        .padding(.horizontal, 16)

                    if tabs.count > 1 {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(Array(tabs.enumerated()), id: \.offset) { idx, pair in
                                    let tabTitle = (pair.first as? String) ?? ""
                                    let isSelected = idx == selectedIdx
                                    Button {
                                        store.selectCollectionAlbumTab(index: Int32(idx))
                                    } label: {
                                        Text(tabTitle)
                                            .font(.caption.weight(isSelected ? .semibold : .medium))
                                            .foregroundStyle(isSelected ? .white : .primary)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 7)
                                            .adaptiveGlass(
                                                in: Capsule(),
                                                interactive: true,
                                                tint: isSelected ? Color.accentColor : nil
                                            )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 16)
                        }
                    }

                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 14) {
                            ForEach(Array(albums.enumerated()), id: \.offset) { _, album in
                                MediaCardView(album: album, width: 148) {
                                    store.openTarget(
                                        target: ApiTarget.shared.album(id: album.id),
                                        title: album.title
                                    )
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }
            }
        }
    }

    // MARK: - Error

    private func errorBanner(_ message: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundStyle(.orange)
            Text(message)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(strings.retry) {
                store.loadCollection()
            }
            .font(.footnote.weight(.semibold))
        }
        .padding(14)
        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

#if DEBUG
private struct CollectionPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview()

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                CollectionView(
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

#Preview("Collection Screen") {
    CollectionPreviewHost()
}
#endif
