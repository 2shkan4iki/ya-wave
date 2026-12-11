import SwiftUI
import Shared

struct ArtistView: View {
    let artistId: String
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @Environment(\.prepareZoomSource) private var prepareZoomSource

    private var page: ArtistPageUiState {
        uiState.artistPage
    }

    private var artist: ArtistFull? {
        page.data
    }

    private var accent: Color {
        YaWaveColors.accentColor(for: uiState)
    }

    var body: some View {
        Group {
            if page.loading && artist == nil {
                ProgressView()
                    .controlSize(.large)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let artist {
                artistContent(artist)
            } else {
                VStack(spacing: 12) {
                    Image(systemName: "person.crop.circle.badge.exclamationmark")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(page.error ?? strings.artistLoadFailed)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    Button {
                        store.navigate(route: AppRouteArtist(id: artistId))
                    } label: {
                        Text(strings.retry)
                            .singleLineButtonLabel()
                            .foregroundStyle(YaWaveColors.contrastingForeground(for: accent))
                    }
                    .adaptiveGlassButtonStyle(prominent: true)
                }
                .padding(32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .navigationTitle(artist?.name ?? strings.artist)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let artist {
                ToolbarItem(placement: .topBarTrailing) {
                    artistOverflowMenu(artist)
                }
            }
        }
    }

    // MARK: - Main Content

    private func artistContent(_ artist: ArtistFull) -> some View {
        let isLiked = uiState.likedArtistIds.contains(artist.id)
        let tintColor = artist.color.map { Color(rgb: $0) } ?? Color.accentColor

        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 26) {
                heroHeader(artist: artist, isLiked: isLiked, tint: tintColor)

                if let release = artist.latestRelease {
                    newReleaseSection(release)
                }

                if !artist.popular.isEmpty {
                    popularTracksSection(artist)
                }

                if artist.familiarTracks > 0 || artist.familiarAlbums > 0 {
                    familiarSection(artist)
                }

                if !artist.studio.isEmpty {
                    cardsShelf(
                        title: strings.albums,
                        cards: artist.studio,
                        onMore: {
                            store.openGrid(
                                title: strings.artistAlbumsTitle(name: artist.name),
                                cards: artist.studio,
                                target: ""
                            )
                        }
                    )
                }

                if !artist.albums.isEmpty {
                    cardsShelf(
                        title: strings.popularReleases,
                        cards: artist.albums,
                        onMore: {
                            store.openGrid(
                                title: strings.artistReleasesTitle(name: artist.name),
                                cards: artist.albums,
                                target: ""
                            )
                        }
                    )
                }

                if !artist.compilations.isEmpty {
                    cardsShelf(title: strings.compilations, cards: artist.compilations, onMore: nil)
                }

                if !artist.playlists.isEmpty {
                    cardsShelf(title: strings.playlists, cards: artist.playlists, onMore: nil)
                }

                if !artist.similar.isEmpty {
                    cardsShelf(title: strings.similarArtists, cards: artist.similar, isCircle: true, onMore: nil)
                }
            }
            .padding(.bottom, 24)
        }
    }

    // MARK: - Hero Header

    private func heroHeader(artist: ArtistFull, isLiked: Bool, tint: Color) -> some View {
        VStack(spacing: 14) {
            CoverArtView(
                uri: artist.cover,
                size: 168,
                isCircle: true,
                placeholderIcon: "person.fill"
            )
            .shadow(color: tint.opacity(0.32), radius: 20, x: 0, y: 10)

            VStack(spacing: 6) {
                Text(artist.name)
                    .font(.title.weight(.bold))
                    .multilineTextAlignment(.center)
                    .lineLimit(2)

                if let listeners = artist.listeners?.int64Value, listeners > 0 {
                    Label(Fmt.shared.listenersWord(n: listeners), systemImage: "person.2.fill")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
            .padding(.horizontal, 20)

            AdaptiveGlassContainer(spacing: 10) {
                HStack(spacing: 10) {
                    Button {
                        if !artist.popular.isEmpty {
                            store.playQueue(
                                tracks: artist.popular,
                                startIndex: 0,
                                sourceTitle: artist.name,
                                sourceHeader: strings.artist,
                                sourceTarget: ApiTarget.shared.artist(id: artist.id)
                            )
                        }
                    } label: {
                        Label(strings.listen, systemImage: "play.fill")
                            .font(.subheadline.weight(.semibold))
                            .singleLineButtonLabel()
                            .foregroundStyle(YaWaveColors.contrastingForeground(for: accent))
                            .frame(maxWidth: .infinity, minHeight: 22)
                            .padding(.vertical, 10)
                    }
                    .adaptiveGlassButtonStyle(prominent: true)
                    .disabled(artist.popular.isEmpty)

                    Button {
                        store.playWave(
                            seedOverride: ["artist:\(artist.id)"],
                            titleOverride: artist.name,
                            headerOverride: strings.myWaveByArtist
                        )
                        store.navigate(route: AppRouteWave.shared)
                    } label: {
                        Label(strings.navWaveShort, systemImage: "waveform")
                            .font(.subheadline.weight(.semibold))
                            .singleLineButtonLabel()
                            .frame(maxWidth: .infinity, minHeight: 22)
                            .padding(.vertical, 10)
                    }
                    .adaptiveGlassButtonStyle(prominent: false)

                    Button {
                        store.toggleLikeArtist(artistId: artist.id, artistName: artist.name)
                    } label: {
                        Image(systemName: isLiked ? "heart.fill" : "heart")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(isLiked ? Color.accentColor : Color.primary)
                            .frame(maxWidth: .infinity, minHeight: 22)
                            .padding(.vertical, 10)
                    }
                    .adaptiveGlassButtonStyle(prominent: false)
                    .accessibilityLabel(isLiked ? strings.removeFromCollection : strings.like)
                }
                .padding(.horizontal, 16)
            }
            .padding(.top, 2)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 16)
        .padding(.bottom, 18)
        .background {
            LinearGradient(
                colors: [
                    tint.opacity(0.32),
                    tint.opacity(0.08),
                    Color.clear,
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        }
    }

    // MARK: - Overflow Menu

    private func artistOverflowMenu(_ artist: ArtistFull) -> some View {
        let isDisliked = uiState.dislikedArtistIds.contains(artist.id)
        let target = ApiTarget.shared.artist(id: artist.id)
        let isPinned = uiState.pins.contains { $0.target == target }

        return Menu {
            Button {
                store.playWave(
                    seedOverride: ["artist:\(artist.id)"],
                    titleOverride: artist.name,
                    headerOverride: strings.myWaveByArtist
                )
                store.navigate(route: AppRouteWave.shared)
            } label: {
                Label(strings.myWaveByArtist, systemImage: "waveform.path.ecg")
            }

            Button {
                store.playTrailer(path: "artists/\(artist.id)", fallbackTitle: artist.name)
            } label: {
                Label(strings.trailer, systemImage: "film")
            }

            Button {
                store.togglePin(target: target)
            } label: {
                Label(isPinned ? strings.unpin : strings.pin, systemImage: isPinned ? "pin.slash" : "pin")
            }

            Button {
                store.toggleDislikeArtist(artistId: artist.id, artistName: artist.name)
            } label: {
                Label(
                    isDisliked ? strings.removeFromDisliked : strings.dislike,
                    systemImage: isDisliked ? "hand.thumbsdown.fill" : "hand.thumbsdown"
                )
            }

            if let shareURL = URL(string: ApiLinks.shared.artistLink(artistId: artist.id)) {
                Divider()
                ShareLink(item: shareURL) {
                    Label(strings.share, systemImage: "square.and.arrow.up")
                }
            }
        } label: {
            Image(systemName: "ellipsis.circle")
        }
        .accessibilityLabel(strings.more)
    }

    // MARK: - New Release

    private func newReleaseSection(_ release: Card) -> some View {
        let zoomID = "artist-release-\(artistId)-\(release.target)"
        return VStack(alignment: .leading, spacing: 10) {
            Text(strings.newRelease)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            Button {
                prepareZoomSource?(zoomID)
                store.openTarget(target: release.target, title: release.title)
            } label: {
                HStack(spacing: 14) {
                    CoverArtView(uri: release.covers.first, size: 68, cornerRadius: 12)

                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(release.title)
                                .font(.headline)
                                .foregroundStyle(.primary)
                                .lineLimit(1)

                            if release.explicit {
                                Text("E")
                                    .font(.system(size: 9, weight: .bold))
                                    .padding(.horizontal, 4)
                                    .padding(.vertical, 1)
                                    .background(Color.secondary.opacity(0.22), in: RoundedRectangle(cornerRadius: 3, style: .continuous))
                                    .foregroundStyle(.secondary)
                            }
                        }

                        let meta = [release.subtitle, release.year]
                            .filter { !$0.isEmpty }
                            .joined(separator: " · ")
                        if !meta.isEmpty {
                            Text(meta)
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
                .padding(12)
                .adaptiveGlass(in: RoundedRectangle(cornerRadius: 18, style: .continuous), interactive: true)
                .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            }
            .buttonStyle(.plain)
            .matchedZoomSource(id: zoomID)
            .padding(.horizontal, 16)
        }
    }

    // MARK: - Popular Tracks

    private func popularTracksSection(_ artist: ArtistFull) -> some View {
        let visibleTracks = Array(artist.popular.prefix(5))
        return VStack(alignment: .leading, spacing: 10) {
            sectionHeader(title: strings.popularTracks) {
                store.openTarget(target: "artist-tracks:\(artist.id)", title: artist.name)
            }

            VStack(spacing: 0) {
                ForEach(Array(visibleTracks.enumerated()), id: \.offset) { idx, track in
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
                                tracks: artist.popular,
                                startIndex: Int32(idx),
                                sourceTitle: artist.name,
                                sourceHeader: strings.popularTracks,
                                sourceTarget: ApiTarget.shared.artist(id: artist.id)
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
                        onOpenArtist: { named in
                            store.openTarget(target: ApiTarget.shared.artist(id: named.id), title: named.name)
                        },
                        onTrackInfo: { store.openTrackInfoPanel(track: track) }
                    )
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)

                    if idx < visibleTracks.count - 1 {
                        Divider()
                            .padding(.leading, 76)
                    }
                }
            }
        }
    }

    // MARK: - Familiar To You

    private func familiarSection(_ artist: ArtistFull) -> some View {
        var parts: [String] = []
        if artist.familiarTracks > 0 { parts.append(Fmt.shared.tracksWord(n: artist.familiarTracks)) }
        if artist.familiarAlbums > 0 { parts.append(Fmt.shared.albumsWord(n: artist.familiarAlbums)) }
        let subtitle = parts.joined(separator: " · ")
        let target = "artist-familiar:\(artist.id)"
        let title = "\(artist.name) — \(strings.familiarToYou)"
        let zoomID = "artist-familiar-\(artist.id)"

        return Button {
            prepareZoomSource?(zoomID)
            store.openTarget(target: target, title: title)
        } label: {
            HStack(spacing: 14) {
                CoverArtView(uri: nil, size: 52, cornerRadius: 12, isLikes: true)

                VStack(alignment: .leading, spacing: 3) {
                    Text(strings.familiarToYou)
                        .font(.headline)
                        .foregroundStyle(.primary)
                    if !subtitle.isEmpty {
                        Text(subtitle)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                }

                Spacer()

                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .padding(12)
            .adaptiveGlass(in: RoundedRectangle(cornerRadius: 18, style: .continuous), interactive: true)
            .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
        .buttonStyle(.plain)
        .matchedZoomSource(id: zoomID)
        .padding(.horizontal, 16)
    }

    // MARK: - Horizontal Cards Shelf

    private func cardsShelf(
        title: String,
        cards: [Card],
        isCircle: Bool = false,
        onMore: (() -> Void)?
    ) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            sectionHeader(title: title, onMore: onMore)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(Array(cards.enumerated()), id: \.offset) { _, card in
                        MediaCardView(
                            title: card.title,
                            subtitle: card.year.isEmpty ? card.subtitle : card.year,
                            covers: card.covers,
                            isCircle: isCircle || card.round,
                            isLikes: TargetHelpersKt.isLikesTarget(target: card.target, playlistKind: nil),
                            explicit: card.explicit,
                            width: (isCircle || card.round) ? 124 : 152
                        ) {
                            store.openTarget(target: card.target, title: card.title)
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func sectionHeader(title: String, onMore: (() -> Void)?) -> some View {
        HStack {
            Text(title)
                .font(.title3.weight(.bold))
            Spacer()
            if let onMore {
                Button(action: onMore) {
                    HStack(spacing: 4) {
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
        }
        .padding(.horizontal, 16)
    }
}

#if DEBUG
private struct ArtistPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                ArtistView(
                    artistId: uiState.artistPage.id,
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

#Preview("Artist Page") {
    ArtistPreviewHost()
}
#endif
