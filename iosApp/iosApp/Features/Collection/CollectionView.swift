import SwiftUI
import UIKit
import Shared

struct CollectionView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @State private var isCreatePlaylistPresented: Bool = false
    @State private var newPlaylistTitle: String = ""
    @Environment(\.prepareZoomSource) private var prepareZoomSource

    private var data: UserCollection? {
        uiState.collection.data
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 24) {
                likesSection

                quickLinksGrid
                    .padding(.horizontal, 16)

                if !uiState.pins.isEmpty {
                    pinsSection
                }

                if let rooms = data?.vibeRooms, !rooms.isEmpty {
                    vibeRoomsSection(rooms: rooms)
                }

                let topArtists = data?.topArtists ?? []
                if !topArtists.isEmpty || !uiState.likedArtistIds.isEmpty {
                    topArtistsSection(topArtists: topArtists)
                }

                playlistsSection

                albumsSection

                dislikesSection

                if let error = uiState.collection.error, !error.isEmpty, data == nil {
                    errorBanner(error)
                        .padding(.horizontal, 16)
                }
            }
            .padding(.vertical, 12)
        }
        .navigationTitle(strings.navCollection)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    store.navigate(route: AppRouteSettings.shared)
                } label: {
                    profileAvatarView(size: 30)
                        .frame(width: 32, height: 32)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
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

    // MARK: - User Avatar (Top Bar)

    @ViewBuilder
    private func profileAvatarView(size: CGFloat) -> some View {
        if let avatarUrl = uiState.avatarUrl, !avatarUrl.isEmpty {
            CoverArtView(
                uri: avatarUrl,
                size: size,
                isCircle: true,
                placeholderIcon: "person.fill"
            )
            .clipShape(Circle())
        } else {
            let displayName = (uiState.accountName.isEmpty ? uiState.accountLogin : uiState.accountName)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            ZStack {
                Circle()
                    .fill(Color.accentColor.opacity(0.22))
                if let initial = displayName.first {
                    Text(String(initial).uppercased())
                        .font(.system(size: size * 0.44, weight: .bold))
                        .foregroundStyle(Color.accentColor)
                } else {
                    Image(systemName: "person.fill")
                        .font(.system(size: size * 0.48, weight: .semibold))
                        .foregroundStyle(Color.accentColor)
                }
            }
            .frame(width: size, height: size)
            .clipShape(Circle())
        }
    }

    // MARK: - Likes Section (Matches Kotlin CollectionPage + MobileTrackColumnsGrid)

    private var likesSection: some View {
        let likesCount = data?.likesCount ?? Int64(uiState.likedTrackIds.count)
        let likesPreview = Array((data?.likesPreview ?? []).prefix(12))
        let rowsPerColumn = 3
        let maxColumns = 4
        let columns: [[Track]] = stride(from: 0, to: min(likesPreview.count, rowsPerColumn * maxColumns), by: rowsPerColumn).map { start in
            Array(likesPreview[start..<min(start + rowsPerColumn, likesPreview.count)])
        }
        let screenWidth = UIScreen.main.bounds.width
        let columnWidth: CGFloat = columns.count > 1
            ? min(max(screenWidth - 48, 240), 360)
            : max(screenWidth - 32, 200)
        let zoomID = "collection-likes"

        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                Button {
                    prepareZoomSource?(zoomID)
                    store.openTarget(target: "likes", title: strings.likesTitle)
                } label: {
                    HStack(spacing: 12) {
                        CoverArtView(
                            uri: uiState.resolvedLikesCover,
                            size: 54,
                            cornerRadius: 10,
                            isLikes: true
                        )

                        VStack(alignment: .leading, spacing: 3) {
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

                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .matchedZoomSource(id: zoomID)

                Button {
                    store.playTarget(target: "likes", title: strings.likesTitle)
                } label: {
                    Image(systemName: "play.fill")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .adaptiveGlass(in: Circle(), interactive: true, tint: Color.accentColor)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(strings.play)
            }
            .padding(.horizontal, 16)

            if !columns.isEmpty {
                likesPreviewCarousel(
                    columns: columns,
                    allPreviewTracks: likesPreview,
                    rowsPerColumn: rowsPerColumn,
                    columnWidth: columnWidth
                )
            }
        }
    }

    @ViewBuilder
    private func likesPreviewCarousel(
        columns: [[Track]],
        allPreviewTracks: [Track],
        rowsPerColumn: Int,
        columnWidth: CGFloat
    ) -> some View {
        let content = LazyHStack(alignment: .top, spacing: 12) {
            ForEach(Array(columns.enumerated()), id: \.offset) { colIdx, colTracks in
                VStack(spacing: 4) {
                    ForEach(Array(colTracks.enumerated()), id: \.offset) { rowIdx, track in
                        compactLikedTrackRow(
                            track: track,
                            index: colIdx * rowsPerColumn + rowIdx,
                            allTracks: allPreviewTracks
                        )
                    }
                }
                .frame(width: columnWidth)
            }
        }
        .padding(.horizontal, 16)

        if #available(iOS 17.0, *) {
            ScrollView(.horizontal, showsIndicators: false) {
                content
                    .scrollTargetLayout()
            }
            .scrollTargetBehavior(.viewAligned)
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                content
            }
        }
    }

    private func compactLikedTrackRow(track: Track, index: Int, allTracks: [Track]) -> some View {
        let isCurrent = uiState.player.currentTrack?.id == track.id
        let isPlaying = uiState.player.isPlaying
        let isLiked = uiState.likedTrackIds.contains(track.id)
        let isDisliked = uiState.dislikedTrackIds.contains(track.id)
        let isAiFlagged = uiState.sloplessAiTrackIds.contains(track.id)

        return HStack(spacing: 10) {
            Button {
                store.playOrToggleQueueTrack(
                    tracks: allTracks,
                    startIndex: Int32(index),
                    sourceTitle: strings.likesTitle,
                    sourceHeader: strings.likesTitle,
                    sourceTarget: "likes"
                )
            } label: {
                HStack(spacing: 10) {
                    ZStack {
                        CoverArtView(uri: track.cover, size: 44, cornerRadius: 8)
                        if isCurrent {
                            RoundedRectangle(cornerRadius: 8, style: .continuous)
                                .fill(.black.opacity(0.45))
                            Image(systemName: isPlaying ? "waveform" : "pause.fill")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                    }
                    .frame(width: 44, height: 44)

                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 4) {
                            Text(track.title)
                                .font(.subheadline.weight(isCurrent ? .semibold : .medium))
                                .foregroundStyle(isCurrent ? Color.accentColor : Color.primary)
                                .lineLimit(1)

                            if track.explicit {
                                Text("E")
                                    .font(.system(size: 8, weight: .bold))
                                    .padding(.horizontal, 3)
                                    .padding(.vertical, 1)
                                    .background(Color.secondary.opacity(0.22), in: RoundedRectangle(cornerRadius: 3, style: .continuous))
                                    .foregroundStyle(.secondary)
                            }

                            if isAiFlagged {
                                Text("AI")
                                    .font(.system(size: 8, weight: .bold))
                                    .padding(.horizontal, 3)
                                    .padding(.vertical, 1)
                                    .background(Color.orange.opacity(0.24), in: RoundedRectangle(cornerRadius: 3, style: .continuous))
                                    .foregroundStyle(.orange)
                            }
                        }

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
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(isLiked ? Color.accentColor : Color.secondary)
                    .frame(width: 32, height: 32)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.vertical, 3)
        .contextMenu {
            Button {
                store.playNextInQueue(track: track)
            } label: {
                Label(strings.playNext, systemImage: "text.insert")
            }
            Button {
                store.appendToQueue(track: track)
            } label: {
                Label(strings.addToQueueEnd, systemImage: "text.append")
            }
            Button {
                store.startTrackWave(track: track)
            } label: {
                Label(strings.myWaveByTrack, systemImage: "waveform.path.ecg")
            }

            Divider()

            Button {
                store.toggleLike(track: track)
            } label: {
                Label(isLiked ? strings.unlike : strings.like, systemImage: isLiked ? "heart.slash" : "heart")
            }
            Button {
                store.toggleDislike(track: track)
            } label: {
                Label(isDisliked ? strings.removeFromDisliked : strings.dislike, systemImage: "hand.thumbsdown")
            }

            Divider()

            if let albumId = track.albumId, !albumId.isEmpty {
                Button {
                    store.openTarget(target: ApiTarget.shared.album(id: albumId), title: track.albumTitle)
                } label: {
                    Label(strings.goToAlbum, systemImage: "square.stack")
                }
            }

            if let firstArtist = track.allArtists().first {
                Button {
                    store.openTarget(target: ApiTarget.shared.artist(id: firstArtist.id), title: firstArtist.name)
                } label: {
                    Label(strings.goToArtist, systemImage: "person.wave.2")
                }
            }

            Button {
                store.openTrackInfoPanel(track: track)
            } label: {
                Label(strings.aboutTrack, systemImage: "info.circle")
            }

            if let shareURL = URL(string: ApiLinks.shared.trackLink(track: track)) {
                ShareLink(item: shareURL) {
                    Label(strings.share, systemImage: "square.and.arrow.up")
                }
            }
        }
    }

    // MARK: - Quick Links (History & Chart)

    private var quickLinksGrid: some View {
        let columns = [
            GridItem(.flexible(), spacing: 10),
            GridItem(.flexible(), spacing: 10),
        ]

        return LazyVGrid(columns: columns, spacing: 10) {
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
            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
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
                    ForEach(Array(uiState.pins.enumerated()), id: \.offset) { idx, pin in
                        let zoomID = "collection-pin-\(idx)-\(pin.target)"
                        Button {
                            prepareZoomSource?(zoomID)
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
                            .adaptiveGlass(in: Capsule())
                            .contentShape(Capsule())
                        }
                        .buttonStyle(.plain)
                        .matchedZoomSource(id: zoomID)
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
                        let avatars = room.avatars.compactMap { $0 as? String }.filter { !$0.isEmpty }
                        Button {
                            store.openVibeRoom(room: room)
                        } label: {
                            HStack(spacing: 10) {
                                if avatars.count >= 2 {
                                    DuoAvatarsView(covers: avatars, size: 38)
                                } else {
                                    Image(systemName: "person.2.wave.2.fill")
                                        .font(.headline)
                                        .foregroundStyle(Color.accentColor)
                                }
                                Text(room.name.isEmpty ? strings.myWaveForTwo : room.name)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                            .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    // MARK: - Top Artists & Favorite Artists

    private var showRemainingTitle: String {
        uiState.lang.lowercased() == "en" ? "Show all" : "Показать остальных"
    }

    private func openMyArtists() {
        store.openTarget(target: "artists", title: strings.favoriteArtists)
    }

    private func topArtistsSection(topArtists: [TopArtist]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Button {
                openMyArtists()
            } label: {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(topArtists.isEmpty ? strings.favoriteArtists : strings.yourMonthTop)
                            .font(.title3.weight(.bold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)

                        if !topArtists.isEmpty {
                            Text(strings.favoriteArtists)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }

                    Spacer(minLength: 4)

                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 16)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if !topArtists.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: 14) {
                        ForEach(Array(topArtists.enumerated()), id: \.offset) { _, item in
                            let zoomID = "collection-top-artist-\(item.artist.id)"
                            Button {
                                prepareZoomSource?(zoomID)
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
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .matchedZoomSource(id: zoomID)
                        }

                        Button {
                            openMyArtists()
                        } label: {
                            VStack(spacing: 6) {
                                ZStack {
                                    Circle()
                                        .fill(Color.secondary.opacity(0.14))
                                    Image(systemName: "arrow.right")
                                        .font(.system(size: 22, weight: .semibold))
                                        .foregroundStyle(.primary)
                                }
                                .frame(width: 96, height: 96)
                                .adaptiveGlass(in: Circle())

                                Text(showRemainingTitle)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.center)
                                    .frame(width: 96)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 16)
                }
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
                    HStack(spacing: 8) {
                        Button {
                            store.openCollectionSection(
                                block: "playlists-liked-and-playlists-created",
                                title: strings.myPlaylists
                            )
                        } label: {
                            HStack(spacing: 6) {
                                Text(strings.myPlaylists)
                                    .font(.title3.weight(.bold))
                                    .foregroundStyle(.primary)
                                Image(systemName: "chevron.right")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)

                        Spacer()

                        Button {
                            newPlaylistTitle = ""
                            isCreatePlaylistPresented = true
                        } label: {
                            Label(strings.newPlaylist, systemImage: "plus")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(Color.accentColor)
                                .singleLineButtonLabel()
                                .padding(.vertical, 6)
                                .padding(.leading, 8)
                                .contentShape(Rectangle())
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
                                        withAnimation(.easeInOut(duration: 0.2)) {
                                            store.selectCollectionPlaylistTab(index: Int32(idx))
                                        }
                                    } label: {
                                        Text(tabTitle)
                                            .font(.caption.weight(isSelected ? .semibold : .medium))
                                            .foregroundStyle(isSelected ? .white : .primary)
                                            .singleLineButtonLabel()
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 7)
                                            .adaptiveGlass(
                                                in: Capsule(),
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

                            showRemainingCard(width: 148) {
                                store.openCollectionSection(
                                    block: "playlists-liked-and-playlists-created",
                                    title: strings.myPlaylists
                                )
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
                    Button {
                        store.openCollectionSection(
                            block: "albums-liked-and-albums-presaved",
                            title: strings.favoriteAlbums
                        )
                    } label: {
                        HStack(spacing: 6) {
                            Text(strings.favoriteAlbums)
                                .font(.title3.weight(.bold))
                                .foregroundStyle(.primary)
                            Spacer(minLength: 4)
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 16)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    if tabs.count > 1 {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(Array(tabs.enumerated()), id: \.offset) { idx, pair in
                                    let tabTitle = (pair.first as? String) ?? ""
                                    let isSelected = idx == selectedIdx
                                    Button {
                                        withAnimation(.easeInOut(duration: 0.2)) {
                                            store.selectCollectionAlbumTab(index: Int32(idx))
                                        }
                                    } label: {
                                        Text(tabTitle)
                                            .font(.caption.weight(isSelected ? .semibold : .medium))
                                            .foregroundStyle(isSelected ? .white : .primary)
                                            .singleLineButtonLabel()
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 7)
                                            .adaptiveGlass(
                                                in: Capsule(),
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

                            showRemainingCard(width: 148) {
                                store.openCollectionSection(
                                    block: "albums-liked-and-albums-presaved",
                                    title: strings.favoriteAlbums
                                )
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }
            }
        }
    }

    private func showRemainingCard(width: CGFloat, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .center, spacing: 8) {
                ZStack {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(Color.secondary.opacity(0.14))
                    Image(systemName: "arrow.right")
                        .font(.system(size: 24, weight: .semibold))
                        .foregroundStyle(.primary)
                }
                .frame(width: width, height: width)
                .adaptiveGlass(in: RoundedRectangle(cornerRadius: 14, style: .continuous))

                Text(showRemainingTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .frame(width: width, alignment: .center)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    // MARK: - Dislikes Link

    private var dislikesSection: some View {
        let trackCount = uiState.dislikedTrackIds.count
        let artistCount = uiState.dislikedArtistIds.count

        return NavigationLink {
            DislikesView(uiState: uiState, store: store, strings: strings)
        } label: {
            HStack(spacing: 12) {
                ZStack {
                    LinearGradient(
                        colors: [
                            Color.secondary.opacity(0.32),
                            Color.secondary.opacity(0.16),
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    Image(systemName: "hand.thumbsdown.fill")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(.primary)
                }
                .frame(width: 54, height: 54)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                VStack(alignment: .leading, spacing: 3) {
                    Text(strings.dislikesTitle)
                        .font(.title3.weight(.bold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    if trackCount > 0 || artistCount > 0 {
                        Text("\(strings.tracks): \(trackCount) · \(strings.artists): \(artistCount)")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: 4)

                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 16)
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
            Button {
                store.loadCollection()
            } label: {
                Text(strings.retry)
                    .font(.footnote.weight(.semibold))
                    .singleLineButtonLabel()
                    .padding(.vertical, 4)
                    .padding(.horizontal, 6)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .foregroundStyle(Color.accentColor)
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
