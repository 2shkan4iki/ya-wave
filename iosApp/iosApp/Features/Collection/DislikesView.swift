import SwiftUI
import Shared

struct DislikesView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @State private var selectedTab: Int = 0 // 0 = Tracks, 1 = Artists
    @State private var tracks: [Track] = []
    @State private var artists: [Artist] = []
    @State private var isLoadingTracks: Bool = false
    @State private var isLoadingArtists: Bool = false
    @State private var tracksError: String? = nil
    @State private var artistsError: String? = nil
    @State private var hasLoadedTracks: Bool = false
    @State private var hasLoadedArtists: Bool = false

    private var visibleTracks: [Track] {
        tracks.filter { uiState.dislikedTrackIds.contains($0.id) }
    }

    private var visibleArtists: [Artist] {
        artists.filter { uiState.dislikedArtistIds.contains($0.id) }
    }

    var body: some View {
        VStack(spacing: 0) {
            Picker("", selection: $selectedTab) {
                Text(strings.tracks).tag(0)
                Text(strings.artists).tag(1)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 10)

            if selectedTab == 0 {
                tracksTabBody
            } else {
                artistsTabBody
            }
        }
        .navigationTitle(strings.dislikesTitle)
        .navigationBarTitleDisplayMode(.large)
        .task {
            await loadAll(force: false)
        }
    }

    // MARK: - Tracks Tab

    @ViewBuilder
    private var tracksTabBody: some View {
        if isLoadingTracks && visibleTracks.isEmpty {
            ProgressView()
                .controlSize(.large)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let error = tracksError, visibleTracks.isEmpty {
            errorState(error) {
                Task { await loadTracks(force: true) }
            }
        } else if visibleTracks.isEmpty {
            emptyState(icon: "hand.thumbsdown")
        } else {
            let currentTracks = visibleTracks
            List {
                ForEach(Array(currentTracks.enumerated()), id: \.element.id) { idx, track in
                    HStack(spacing: 8) {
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
                                    tracks: currentTracks,
                                    startIndex: Int32(idx),
                                    sourceTitle: strings.dislikesTitle,
                                    sourceHeader: strings.dislikesTitle,
                                    sourceTarget: "dislikes"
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

                        Button {
                            store.toggleDislike(track: track)
                        } label: {
                            Image(systemName: "hand.thumbsdown.fill")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(.secondary)
                                .frame(width: 32, height: 32)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(strings.removeFromDisliked)
                    }
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                    .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .refreshable {
                await loadTracks(force: true)
            }
        }
    }

    // MARK: - Artists Tab

    @ViewBuilder
    private var artistsTabBody: some View {
        if isLoadingArtists && visibleArtists.isEmpty {
            ProgressView()
                .controlSize(.large)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let error = artistsError, visibleArtists.isEmpty {
            errorState(error) {
                Task { await loadArtists(force: true) }
            }
        } else if visibleArtists.isEmpty {
            emptyState(icon: "person.crop.circle.badge.xmark")
        } else {
            List {
                ForEach(visibleArtists, id: \.id) { artist in
                    HStack(spacing: 12) {
                        Button {
                            store.openTarget(
                                target: ApiTarget.shared.artist(id: artist.id),
                                title: artist.name
                            )
                        } label: {
                            HStack(spacing: 12) {
                                CoverArtView(
                                    uri: artist.cover,
                                    size: 50,
                                    isCircle: true,
                                    placeholderIcon: "person.fill"
                                )

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(artist.name)
                                        .font(.body.weight(.medium))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)

                                    if !artist.genres.isEmpty {
                                        Text(artist.genres.prefix(3).joined(separator: " · "))
                                            .font(.caption)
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
                            store.toggleDislikeArtist(artistId: artist.id, artistName: artist.name)
                        } label: {
                            Image(systemName: "hand.thumbsdown.fill")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(.secondary)
                                .frame(width: 34, height: 34)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(strings.removeFromDisliked)
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button {
                            store.toggleDislikeArtist(artistId: artist.id, artistName: artist.name)
                        } label: {
                            Label(strings.removeFromDisliked, systemImage: "hand.thumbsdown.slash")
                        }
                        .tint(.orange)
                    }
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                    .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .refreshable {
                await loadArtists(force: true)
            }
        }
    }

    // MARK: - Empty & Error States

    private func emptyState(icon: String) -> some View {
        VStack(spacing: 10) {
            Image(systemName: icon)
                .font(.largeTitle)
                .foregroundStyle(.secondary)
            Text(strings.emptyHere)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func errorState(_ message: String, onRetry: @escaping () -> Void) -> some View {
        VStack(spacing: 12) {
            Image(systemName: "exclamationmark.triangle")
                .font(.largeTitle)
                .foregroundStyle(.secondary)
            Text(message)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Button(action: onRetry) {
                Text(strings.retry)
                    .singleLineButtonLabel()
            }
            .adaptiveGlassButtonStyle(prominent: true)
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Data Loading

    private func loadAll(force: Bool) async {
        async let t: Void = loadTracks(force: force)
        async let a: Void = loadArtists(force: force)
        _ = await (t, a)
    }

    private func loadTracks(force: Bool) async {
        guard force || !hasLoadedTracks else { return }
        let uid = uiState.uid
        guard !uid.isEmpty else {
            tracksError = strings.authRequired
            return
        }

        isLoadingTracks = true
        tracksError = nil
        defer { isLoadingTracks = false }

        do {
            var orderedIds: [String] = []
            if let idsRoot = try? await requestJSON(path: "/users/\(uid)/dislikes/tracks"),
               let result = (idsRoot as? [String: Any])?["result"] as? [String: Any],
               let library = result["library"] as? [String: Any],
               let rawTracks = library["tracks"] as? [[String: Any]] {
                orderedIds = rawTracks.compactMap { Self.stringValue($0["id"]) }
            }
            if orderedIds.isEmpty && !uiState.dislikedTrackIds.isEmpty {
                orderedIds = Array(uiState.dislikedTrackIds)
            }

            let targetIds = Array(orderedIds.prefix(100))
            guard !targetIds.isEmpty else {
                tracks = []
                hasLoadedTracks = true
                return
            }

            let tracksRoot = try await requestJSON(
                path: "/tracks",
                method: "POST",
                formParams: [("track-ids", targetIds.joined(separator: ","))]
            )
            let rawItems = ((tracksRoot as? [String: Any])?["result"] as? [[String: Any]]) ?? []
            tracks = rawItems.compactMap(Self.parseTrack)
            hasLoadedTracks = true
        } catch {
            if tracks.isEmpty {
                tracksError = error.localizedDescription
            }
        }
    }

    private func loadArtists(force: Bool) async {
        guard force || !hasLoadedArtists else { return }
        let uid = uiState.uid
        guard !uid.isEmpty else {
            artistsError = strings.authRequired
            return
        }

        isLoadingArtists = true
        artistsError = nil
        defer { isLoadingArtists = false }

        do {
            let root = try await requestJSON(
                path: "/users/\(uid)/dislikes/artists",
                queryItems: [URLQueryItem(name: "with-timestamps", value: "false")]
            )
            let rawItems = ((root as? [String: Any])?["result"] as? [Any]) ?? []
            artists = rawItems.compactMap { item in
                guard let dict = item as? [String: Any] else { return nil }
                let artistDict = (dict["artist"] as? [String: Any]) ?? dict
                return Self.parseArtist(artistDict)
            }
            hasLoadedArtists = true
        } catch {
            if artists.isEmpty {
                artistsError = error.localizedDescription
            }
        }
    }

    private func requestJSON(
        path: String,
        method: String = "GET",
        queryItems: [URLQueryItem] = [],
        formParams: [(String, String)] = []
    ) async throws -> Any {
        let base = store.api.effectiveApiBase.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard var components = URLComponents(string: "\(base)\(path)") else {
            throw URLError(.badURL)
        }
        if !queryItems.isEmpty {
            components.queryItems = queryItems
        }
        guard let url = components.url else {
            throw URLError(.badURL)
        }

        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue(store.api.userAgent(), forHTTPHeaderField: "User-Agent")
        request.setValue(YaMusicApi.companion.ANDROID_CLIENT, forHTTPHeaderField: "X-Yandex-Music-Client")
        request.setValue(store.api.lang, forHTTPHeaderField: "Accept-Language")

        let token = store.api.token.trimmingCharacters(in: .whitespacesAndNewlines)
        if !token.isEmpty && store.api.tokenAllowed(rawUrl: url.absoluteString) {
            request.setValue("OAuth \(token)", forHTTPHeaderField: "Authorization")
        }

        if !formParams.isEmpty {
            var bodyComponents = URLComponents()
            bodyComponents.queryItems = formParams.map { URLQueryItem(name: $0.0, value: $0.1) }
            request.httpBody = bodyComponents.percentEncodedQuery?.data(using: .utf8)
            request.setValue("application/x-www-form-urlencoded; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }

        let (data, response) = try await URLSession.shared.data(for: request)
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            throw NSError(
                domain: "DislikesView",
                code: http.statusCode,
                userInfo: [NSLocalizedDescriptionKey: "HTTP \(http.statusCode)"]
            )
        }
        return try JSONSerialization.jsonObject(with: data)
    }

    // MARK: - JSON Parsers

    private static func stringValue(_ value: Any?) -> String? {
        if let str = value as? String {
            return str.isEmpty ? nil : str
        }
        if let num = value as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() { return nil }
            return num.stringValue
        }
        return nil
    }

    private static func parseArtist(_ dict: [String: Any]) -> Artist? {
        guard let id = stringValue(dict["id"]),
              let name = dict["name"] as? String else {
            return nil
        }
        let cover = ((dict["cover"] as? [String: Any])?["uri"] as? String)
            ?? (dict["ogImage"] as? String)
        let trackCount = ((dict["counts"] as? [String: Any])?["tracks"] as? NSNumber)?.int64Value ?? 0
        let genres = (dict["genres"] as? [String]) ?? []
        return Artist(
            id: id,
            name: name,
            cover: cover,
            color: nil,
            tracks: trackCount,
            genres: genres
        )
    }

    private static func parseNamed(_ dict: [String: Any]) -> Named? {
        guard let name = dict["name"] as? String else { return nil }
        let id = stringValue(dict["id"]) ?? ""
        let cover = (dict["cover"] as? [String: Any])?["uri"] as? String
        let cutout = (dict["cutoutCover"] as? [String: Any])?["uri"] as? String
        let various = (dict["various"] as? Bool) ?? false
        var decomposed: [Named] = []
        if let decArr = dict["decomposed"] as? [Any], decArr.count >= 2 {
            for idx in 0..<(decArr.count - 1) {
                if decArr[idx] is String,
                   let nextDict = decArr[idx + 1] as? [String: Any],
                   let parsed = parseNamed(nextDict) {
                    decomposed.append(parsed)
                }
            }
        }
        return Named(
            id: id,
            name: name,
            cover: cover,
            cutout: cutout,
            various: various,
            decomposed: decomposed
        )
    }

    private static func parseTrack(_ dict: [String: Any]) -> Track? {
        guard let id = stringValue(dict["id"]),
              let title = dict["title"] as? String else {
            return nil
        }
        if (dict["available"] as? Bool) == false {
            return nil
        }
        let rawArtists = (dict["artists"] as? [[String: Any]]) ?? []
        let artistList = rawArtists.compactMap(parseNamed)
        let artistsText = artistList.map(\.name).joined(separator: ", ")
        let firstAlbum = (dict["albums"] as? [[String: Any]])?.first
        let albumId = firstAlbum.flatMap { stringValue($0["id"]) }
        let albumTitle = (firstAlbum?["title"] as? String) ?? ""
        let version = (dict["version"] as? String) ?? ""
        let durationMs = (dict["durationMs"] as? NSNumber)?.int64Value ?? 0
        let cover = dict["coverUri"] as? String
        let cutout = (dict["cutoutCover"] as? [String: Any])?["uri"] as? String
        let explicit = ((dict["contentWarning"] as? String) == "explicit") || ((dict["explicit"] as? Bool) ?? false)
        let lyrics = ((dict["lyricsInfo"] as? [String: Any])?["hasAvailableSyncLyrics"] as? Bool) ?? false
        let kind = (dict["type"] as? String) ?? ""
        let rememberPosition = (dict["rememberPosition"] as? Bool) ?? false
        let backgroundVideoUri = (dict["backgroundVideoUri"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        let clipIds = (dict["clipIds"] as? [Any])?.compactMap(stringValue) ?? []

        return Track(
            playlistSlot: nil,
            id: id,
            albumId: albumId,
            title: title,
            version: version,
            artists: artistsText,
            artistList: artistList,
            durationMs: durationMs,
            cover: cover,
            cutout: cutout,
            explicit: explicit,
            lyrics: lyrics,
            best: false,
            color: nil,
            albumTitle: albumTitle,
            year: nil,
            position: nil,
            batchId: "",
            mood: nil,
            kind: kind,
            disk: nil,
            pubDate: nil,
            rememberPosition: rememberPosition,
            streamProgress: nil,
            backgroundVideoUri: backgroundVideoUri,
            clipIds: clipIds
        )
    }
}

#if DEBUG
private struct DislikesPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview()

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                DislikesView(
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

#Preview("Dislikes") {
    DislikesPreviewHost()
}
#endif
