import SwiftUI
import Shared

struct ListPageView: View {
    let target: String
    let fallbackTitle: String
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @State private var showDeleteConfirm: Bool = false

    private var page: ListPageUiState {
        uiState.listPage
    }

    private var accent: Color {
        YaWaveColors.accentColor(for: uiState)
    }

    private var effectiveTarget: String {
        page.target.isEmpty ? target : page.target
    }

    private var resolvedTitle: String {
        if !page.title.isEmpty { return page.title }
        if !fallbackTitle.isEmpty { return fallbackTitle }
        return isLikes ? strings.likesTitle : strings.trackListFallback
    }

    private var isAlbum: Bool {
        page.album != nil
    }

    private var isArtistTracks: Bool {
        effectiveTarget.hasPrefix("artist-tracks:")
    }

    private var isArtistFamiliar: Bool {
        effectiveTarget.hasPrefix("artist-familiar:")
    }

    private var isArtistList: Bool {
        isArtistTracks || isArtistFamiliar
    }

    private var isDislikes: Bool {
        effectiveTarget == "dislikes"
    }

    private var isLikes: Bool {
        TargetHelpersKt.isLikesTarget(target: effectiveTarget, playlistKind: page.playlist?.kind)
    }

    private var isOwnLikes: Bool {
        if effectiveTarget == "likes" { return true }
        guard isLikes else { return false }
        let ownerUid: String?
        if let plUid = page.playlist?.uid, !plUid.isEmpty {
            ownerUid = plUid
        } else if effectiveTarget.hasPrefix("playlist:") {
            let first = effectiveTarget
                .replacingOccurrences(of: "playlist:", with: "")
                .split(separator: ":")
                .first
                .map(String.init)
            ownerUid = (first?.isEmpty == false) ? first : nil
        } else {
            ownerUid = nil
        }
        guard let ownerUid, !uiState.uid.isEmpty else { return true }
        return ownerUid == uiState.uid
    }

    private var isEditableOwnPlaylist: Bool {
        guard let pl = page.playlist else { return false }
        return page.isOwnPlaylist && pl.kind != "3"
    }

    private var filteredTracks: [Track] {
        let q = page.filterQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if q.isEmpty { return page.tracks }
        return page.tracks.filter { $0.matches(queryLower: q) }
    }

    private var pinTarget: String {
        if effectiveTarget == "likes" && !uiState.uid.isEmpty {
            return ApiTarget.shared.playlist(uid: uiState.uid, kind: "3")
        }
        if isArtistTracks {
            let artistId = String(effectiveTarget.dropFirst("artist-tracks:".count))
            if !artistId.isEmpty { return ApiTarget.shared.artist(id: artistId) }
        }
        if isArtistFamiliar {
            let artistId = String(effectiveTarget.dropFirst("artist-familiar:".count))
            if !artistId.isEmpty { return ApiTarget.shared.artist(id: artistId) }
        }
        return effectiveTarget
    }

    private var isPinned: Bool {
        uiState.pins.contains { $0.target == pinTarget }
    }

    private var canLikeEntity: Bool {
        if isAlbum { return true }
        if let pl = page.playlist, !isOwnLikes && !page.isOwnPlaylist {
            return !pl.uid.isEmpty && !pl.kind.isEmpty
        }
        return false
    }

    private var isEntityLiked: Bool {
        if let album = page.album {
            return uiState.likedAlbumIds.contains(album.id)
        }
        if let pl = page.playlist {
            let key = ApiTarget.shared.playlist(uid: pl.uid, kind: pl.kind)
            return uiState.likedPlaylistKeys.contains(key)
        }
        return false
    }

    private var shareURL: URL? {
        if isOwnLikes {
            let owner = page.playlist?.login.isEmpty == false
                ? page.playlist!.login
                : (uiState.accountLogin.isEmpty ? uiState.uid : uiState.accountLogin)
            guard !owner.isEmpty else { return nil }
            return URL(string: ApiLinks.shared.playlistLink(owner: owner, kind: "3"))
        }
        if let album = page.album, !album.id.isEmpty {
            return URL(string: ApiLinks.shared.albumLink(albumId: album.id))
        }
        if let pl = page.playlist, !pl.kind.isEmpty {
            let owner = pl.login.isEmpty ? pl.uid : pl.login
            guard !owner.isEmpty else { return nil }
            return URL(string: ApiLinks.shared.playlistLink(owner: owner, kind: pl.kind))
        }
        return nil
    }

    private var sourceHeader: String {
        if isArtistFamiliar { return strings.familiarToYou }
        if isArtistTracks { return strings.popularTracks }
        if isAlbum { return strings.album }
        return strings.playlist
    }

    private var heroCovers: [String] {
        if isLikes {
            if let cover = page.covers.first(where: { !$0.isEmpty }) ?? uiState.resolvedLikesCover {
                return [cover]
            }
            return []
        }
        return page.covers
    }

    private var heroTint: Color {
        if isLikes {
            return Color(red: 0.62, green: 0.14, blue: 0.22)
        }
        if let rgb = page.playlist?.color {
            return Color(rgb: rgb)
        }
        return Color.accentColor
    }

    private var ownTargetPlaylists: [Playlist] {
        let currentPl = page.playlist
        return uiState.userPlaylists.filter { pl in
            pl.uid == uiState.uid &&
                pl.kind != "3" &&
                !(currentPl != nil && pl.uid == currentPl!.uid && pl.kind == currentPl!.kind)
        }
    }

    private var hasMultipleDiscs: Bool {
        guard isAlbum else { return false }
        let discs = Set(filteredTracks.compactMap { $0.disk?.int32Value })
        return discs.count > 1
    }

    var body: some View {
        List {
            heroHeader
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
                .listRowInsets(EdgeInsets())

            if page.tracks.count > 5 || !page.filterQuery.isEmpty {
                filterBar
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                    .listRowInsets(EdgeInsets(top: 14, leading: 16, bottom: 6, trailing: 16))
            }

            contentBody

            Color.clear
                .frame(height: 16)
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
                .listRowInsets(EdgeInsets())
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .navigationTitle(resolvedTitle)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                overflowMenu
            }
        }
        .alert(strings.deletePlaylist, isPresented: $showDeleteConfirm) {
            Button(strings.cancel, role: .cancel) {}
            Button(strings.delete, role: .destructive) {
                if let pl = page.playlist {
                    store.deleteUserPlaylist(uid: pl.uid, kind: pl.kind)
                }
            }
        } message: {
            Text(resolvedTitle)
        }
    }

    // MARK: - Hero Header

    private var heroHeader: some View {
        VStack(spacing: 14) {
            CollageCoverView(
                covers: heroCovers,
                size: 196,
                cornerRadius: 20,
                isLikes: isLikes
            )
            .shadow(color: .black.opacity(0.28), radius: 18, x: 0, y: 10)

            VStack(spacing: 5) {
                HStack(spacing: 6) {
                    Text(resolvedTitle)
                        .font(.title2.weight(.bold))
                        .multilineTextAlignment(.center)
                        .lineLimit(2)

                    if page.album?.about?.explicit == true {
                        Text("E")
                            .font(.system(size: 10, weight: .bold))
                            .padding(.horizontal, 5)
                            .padding(.vertical, 2)
                            .background(Color.secondary.opacity(0.22), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                            .foregroundStyle(.secondary)
                    }
                }

                let heroDesc = (page.playlist?.description_.isEmpty == false ? page.playlist?.description_ : nil)
                    ?? (page.album?.about?.description_.isEmpty == false ? page.album?.about?.description_ : nil)
                let resolvedSubtitle: String? = {
                    if let pl = page.playlist, !pl.description_.isEmpty, page.subtitle == pl.description_ {
                        return pl.owner.isEmpty ? nil : pl.owner
                    }
                    return page.subtitle.isEmpty ? nil : page.subtitle
                }()

                if let subtitle = resolvedSubtitle {
                    Text(subtitle)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                } else if !page.tracks.isEmpty {
                    Text(Fmt.shared.tracksWord(n: Int64(page.tracks.count)))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }

                if let desc = heroDesc, desc != resolvedSubtitle {
                    Text(desc)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .lineLimit(3)
                        .padding(.top, 2)
                }

                if let modified = page.playlist?.modified, !modified.isEmpty {
                    let label = Fmt.shared.playlistModifiedLabel(iso: modified)
                    if !label.isEmpty {
                        Text(label)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .padding(.horizontal, 20)

            actionBar
                .padding(.top, 4)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 16)
        .padding(.bottom, 18)
        .background {
            LinearGradient(
                colors: [
                    heroTint.opacity(0.32),
                    heroTint.opacity(0.08),
                    Color.clear,
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        }
    }

    private var actionBar: some View {
        AdaptiveGlassContainer(spacing: 10) {
            HStack(spacing: 10) {
                Button {
                    playTracks(shuffled: false)
                } label: {
                    Label(strings.play, systemImage: "play.fill")
                        .font(.subheadline.weight(.semibold))
                        .singleLineButtonLabel()
                        .foregroundStyle(YaWaveColors.contrastingForeground(for: accent))
                        .frame(maxWidth: .infinity, minHeight: 22)
                        .padding(.vertical, 10)
                }
                .adaptiveGlassButtonStyle(prominent: true)
                .disabled(filteredTracks.isEmpty)

                Button {
                    playTracks(shuffled: true)
                } label: {
                    Label(strings.shuffle, systemImage: "shuffle")
                        .font(.subheadline.weight(.semibold))
                        .singleLineButtonLabel()
                        .frame(maxWidth: .infinity, minHeight: 22)
                        .padding(.vertical, 10)
                }
                .adaptiveGlassButtonStyle(prominent: false)
                .disabled(filteredTracks.isEmpty)

                if canLikeEntity {
                    Button {
                        toggleEntityLike()
                    } label: {
                        Image(systemName: isEntityLiked ? "heart.fill" : "heart")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(isEntityLiked ? Color.accentColor : Color.primary)
                            .frame(maxWidth: .infinity, minHeight: 22)
                            .padding(.vertical, 10)
                    }
                    .adaptiveGlassButtonStyle(prominent: false)
                    .accessibilityLabel(isEntityLiked ? strings.removeFromCollection : strings.like)
                }

                if isEditableOwnPlaylist, let pl = page.playlist {
                    Button {
                        store.openModal(modal: ActiveModalEditPlaylist(playlist: pl))
                    } label: {
                        Image(systemName: "pencil")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .frame(maxWidth: .infinity, minHeight: 22)
                            .padding(.vertical, 10)
                    }
                    .adaptiveGlassButtonStyle(prominent: false)
                    .accessibilityLabel(strings.editPlaylist)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    // MARK: - Overflow Menu

    private var overflowMenu: some View {
        Menu {
            if !isDislikes && !isArtistList {
                Button {
                    startEntityWave()
                } label: {
                    Label(
                        isAlbum ? strings.myWaveByAlbum : (isLikes ? strings.myWave : strings.myWaveByPlaylist),
                        systemImage: "waveform.path.ecg"
                    )
                }
            }

            if !isDislikes {
                Button {
                    store.togglePin(target: pinTarget)
                } label: {
                    Label(isPinned ? strings.unpin : strings.pin, systemImage: isPinned ? "pin.slash" : "pin")
                }
            }

            if canLikeEntity {
                Button {
                    toggleEntityLike()
                } label: {
                    Label(
                        isEntityLiked ? strings.removeFromCollection : strings.addToCollection,
                        systemImage: isEntityLiked ? "heart.slash" : "heart"
                    )
                }
            }

            if isAlbum || (page.playlist != nil && !isOwnLikes) {
                Button {
                    playTrailer()
                } label: {
                    Label(strings.trailer, systemImage: "film")
                }
            }

            if !page.tracks.isEmpty {
                Menu {
                    Button {
                        store.openModal(modal: ActiveModalCreatePlaylist.shared)
                    } label: {
                        Label(strings.newPlaylist, systemImage: "plus")
                    }
                    ForEach(ownTargetPlaylists, id: \.kind) { targetPl in
                        Button(targetPl.title) {
                            store.addTracksToPlaylist(tracks: page.tracks, playlist: targetPl)
                        }
                    }
                } label: {
                    Label(strings.addToPlaylist, systemImage: "text.badge.plus")
                }
            }

            if let shareURL {
                Divider()
                ShareLink(item: shareURL) {
                    Label(strings.share, systemImage: "square.and.arrow.up")
                }
            }

            if isEditableOwnPlaylist, let pl = page.playlist {
                Divider()
                Button {
                    store.openModal(modal: ActiveModalEditPlaylist(playlist: pl))
                } label: {
                    Label(strings.editPlaylist, systemImage: "pencil")
                }

                Button(role: .destructive) {
                    showDeleteConfirm = true
                } label: {
                    Label(strings.deletePlaylist, systemImage: "trash")
                }
            }
        } label: {
            Image(systemName: "ellipsis.circle")
        }
        .accessibilityLabel(strings.more)
    }

    // MARK: - Inline Filter Bar

    private var filterBar: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .font(.subheadline)
                .foregroundStyle(.secondary)

            TextField(
                strings.searchTrackPlaceholder,
                text: Binding(
                    get: { page.filterQuery },
                    set: { store.updateListFilter(query: $0) }
                )
            )
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .font(.subheadline)

            if !page.filterQuery.isEmpty {
                Button {
                    store.updateListFilter(query: "")
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
        .adaptiveGlass(in: Capsule())
    }

    // MARK: - Track List Body

    @ViewBuilder
    private var contentBody: some View {
        if page.loading && page.tracks.isEmpty {
            VStack(spacing: 12) {
                ProgressView()
                    .controlSize(.large)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 56)
            .listRowBackground(Color.clear)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets())
        } else if let error = page.error, !error.isEmpty, page.tracks.isEmpty {
            VStack(spacing: 12) {
                Image(systemName: "exclamationmark.triangle")
                    .font(.largeTitle)
                    .foregroundStyle(.secondary)
                Text(error)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button {
                    store.openTarget(target: effectiveTarget, title: resolvedTitle)
                } label: {
                    Text(strings.retry)
                        .singleLineButtonLabel()
                        .foregroundStyle(YaWaveColors.contrastingForeground(for: accent))
                }
                .adaptiveGlassButtonStyle(prominent: true)
            }
            .frame(maxWidth: .infinity)
            .padding(32)
            .listRowBackground(Color.clear)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets())
        } else if filteredTracks.isEmpty {
            VStack(spacing: 8) {
                Image(systemName: "music.note.list")
                    .font(.largeTitle)
                    .foregroundStyle(.secondary)
                Text(page.filterQuery.isEmpty ? strings.emptyHere : strings.searchNothingFound)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 56)
            .listRowBackground(Color.clear)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets())
        } else {
            let tracks = filteredTracks
            ForEach(Array(tracks.enumerated()), id: \.offset) { idx, track in
                if hasMultipleDiscs {
                    let currentDisk = track.disk?.int32Value ?? 1
                    let prevDisk = idx > 0 ? (tracks[idx - 1].disk?.int32Value ?? 1) : -1
                    if idx == 0 || currentDisk != prevDisk {
                        Text(strings.diskHeader(disk: currentDisk))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .listRowBackground(Color.clear)
                            .listRowSeparator(.hidden)
                            .listRowInsets(EdgeInsets(top: idx == 0 ? 12 : 18, leading: 16, bottom: 4, trailing: 16))
                    }
                }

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
                            tracks: tracks,
                            startIndex: Int32(idx),
                            sourceTitle: resolvedTitle,
                            sourceHeader: sourceHeader,
                            sourceTarget: effectiveTarget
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
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
                .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
            }
        }
    }

    // MARK: - Actions

    private func playTracks(shuffled: Bool) {
        let tracks = filteredTracks
        guard !tracks.isEmpty else { return }
        if shuffled {
            if !uiState.player.shuffle {
                store.toggleShuffle()
            }
            let randomIdx = Int32.random(in: 0..<Int32(tracks.count))
            store.playQueue(
                tracks: tracks,
                startIndex: randomIdx,
                sourceTitle: resolvedTitle,
                sourceHeader: sourceHeader,
                sourceTarget: effectiveTarget
            )
        } else {
            store.playQueue(
                tracks: tracks,
                startIndex: 0,
                sourceTitle: resolvedTitle,
                sourceHeader: sourceHeader,
                sourceTarget: effectiveTarget
            )
        }
    }

    private func toggleEntityLike() {
        if let album = page.album {
            store.toggleLikeAlbum(album: album)
        } else if let pl = page.playlist {
            store.toggleLikePlaylist(playlist: pl)
        }
    }

    private func startEntityWave() {
        let seed: String
        let header: String
        if isLikes {
            seed = "user:onyourwave"
            header = strings.myWave
        } else if let album = page.album {
            seed = "album:\(album.id)"
            header = strings.myWaveByAlbum
        } else if let pl = page.playlist {
            seed = pl.seed()
            header = strings.myWaveByPlaylist
        } else {
            seed = ApiTarget.shared.playlistWaveSeed(target: effectiveTarget)
            header = strings.myWaveByPlaylist
        }
        store.playWave(
            seedOverride: [seed],
            titleOverride: resolvedTitle,
            headerOverride: header
        )
        store.navigate(route: AppRouteWave.shared)
    }

    private func playTrailer() {
        if let album = page.album {
            store.playTrailer(path: "albums/\(album.id)", fallbackTitle: resolvedTitle)
        } else if let pl = page.playlist, !pl.uid.isEmpty, !pl.kind.isEmpty {
            store.playTrailer(path: "users/\(pl.uid)/playlists/\(pl.kind)", fallbackTitle: resolvedTitle)
        } else {
            store.showToast(message: strings.trailerUnavailable)
        }
    }
}

#if DEBUG
private struct ListPagePreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                ListPageView(
                    target: uiState.listPage.target,
                    fallbackTitle: uiState.listPage.title,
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

#Preview("List Page (Playlist)") {
    ListPagePreviewHost()
}
#endif
