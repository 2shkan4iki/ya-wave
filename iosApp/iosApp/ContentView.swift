import SwiftUI
import Shared

enum AppTab: Hashable {
    case wave
    case trends
    case concerts
    case nonMusic
    case collection
    case search

    func title(strings: AppStrings) -> String {
        switch self {
        case .wave: return strings.navWaveShort
        case .trends: return strings.navTrendsShort
        case .concerts: return strings.navConcerts
        case .nonMusic: return strings.navNonMusicShort
        case .collection: return strings.navCollection
        case .search: return strings.navSearch
        }
    }

    var systemImage: String {
        switch self {
        case .wave: return "waveform"
        case .trends: return "flame"
        case .concerts: return "ticket"
        case .nonMusic: return "mic"
        case .collection: return "music.note.list"
        case .search: return "magnifyingglass"
        }
    }

    var appRoute: AppRoute {
        switch self {
        case .wave: return AppRouteWave.shared
        case .trends: return AppRouteTrends.shared
        case .concerts: return AppRouteConcerts.shared
        case .nonMusic: return AppRouteNonMusic.shared
        case .collection: return AppRouteCollection.shared
        case .search: return AppRouteSearch.shared
        }
    }

    static func from(route: AppRoute) -> AppTab? {
        switch onEnum(of: route) {
        case .wave: return .wave
        case .trends: return .trends
        case .concerts: return .concerts
        case .nonMusic: return .nonMusic
        case .collection: return .collection
        case .search: return .search
        default: return nil
        }
    }

    /// Computes primary tabs (excluding `.search`) strictly capped at 4 items so iOS never
    /// synthesizes a system "More" tab when paired with `Tab(..., role: .search)`.
    static func visiblePrimaryTabs(for state: AppUiState) -> [AppTab] {
        var optionalTabs: [AppTab] = []
        if !state.hideNavTrends { optionalTabs.append(.trends) }
        if !state.hideNavConcerts { optionalTabs.append(.concerts) }
        if !state.hideNavNonMusic { optionalTabs.append(.nonMusic) }

        var tabs: [AppTab] = [.wave]
        tabs.append(contentsOf: optionalTabs.prefix(2))
        tabs.append(.collection)
        return tabs
    }
}

enum AppDestination: Hashable {
    case listPage(target: String, title: String)
    case artist(id: String)
    case artists
    case collectionSection(block: String, title: String)
    case grid(title: String, target: String)
    case chart
    case history
    case settings
    case settingsDetail(section: SettingsSection)
    case landing(skeletonId: String, title: String)
}

struct ContentView: View {
    @EnvironmentObject private var session: AppSessionViewModel

    var body: some View {
        switch onEnum(of: session.authState) {
        case .checkingSession:
            SplashView(accentColor: session.accentColor)
        case .loggedOut(let loggedOut):
            LoginView(
                loggedOut: loggedOut,
                strings: session.strings,
                accentColor: session.accentColor,
                onStartDeviceFlow: { session.container?.authController.startDeviceFlow() },
                onCancelDeviceFlow: { session.container?.authController.cancelDeviceFlow() },
                onOpenVerificationPage: { url in session.container?.authController.openVerificationPage(url: url) }
            )
        case .authenticated:
            if let uiState = session.uiState, let store = session.appStore {
                MainTabShellView(uiState: uiState, store: store)
            } else {
                SplashView(accentColor: session.accentColor)
            }
        }
    }
}

// MARK: - Root TabView Shell (iOS 26.1+ Liquid Glass & iOS 16–18 Fallback)

private struct MainTabShellView: View {
    @EnvironmentObject private var session: AppSessionViewModel

    let uiState: AppUiState
    let store: AppStore

    @State private var selectedTab: AppTab = .wave
    @State private var navPaths: [AppTab: NavigationPath] = [:]

    private var primaryTabs: [AppTab] {
        AppTab.visiblePrimaryTabs(for: uiState)
    }

    private var hasTrack: Bool {
        uiState.player.currentTrack != nil
    }

    private var routeChangeToken: String {
        Self.routeToken(for: uiState.route)
    }

    private static func routeToken(for route: AppRoute) -> String {
        switch onEnum(of: route) {
        case .wave: return "wave"
        case .search: return "search"
        case .trends: return "trends"
        case .concerts: return "concerts"
        case .nonMusic: return "nonMusic"
        case .collection: return "collection"
        case .collectionSection(let r): return "collectionSection:\(r.block):\(r.title)"
        case .listPage(let r): return "listPage:\(r.target):\(r.title)"
        case .artist(let r): return "artist:\(r.id)"
        case .artists: return "artists"
        case .settings: return "settings"
        case .settingsDetail(let r): return "settingsDetail:\(r.section)"
        case .grid(let r): return "grid:\(r.title):\(r.target)"
        case .chart: return "chart"
        case .history: return "history"
        case .landing(let r): return "landing:\(r.skeletonId):\(r.title)"
        }
    }

    var body: some View {
        ZStack(alignment: .top) {
            tabShell

            if let toast = uiState.toast, !toast.isEmpty {
                toastBanner(toast)
                    .padding(.top, 10)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .zIndex(10)
            }
        }
        .sheet(isPresented: $session.isPlayerPresented) {
            FullscreenPlayerSheet()
                .environmentObject(session)
        }
        .onChange(of: selectedTab) { newTab in
            if AppTab.from(route: store.state.value.route) != newTab {
                store.navigate(route: newTab.appRoute)
            }
        }
        .onChange(of: primaryTabs) { tabs in
            if selectedTab != .search && !tabs.contains(selectedTab) {
                selectedTab = .wave
            }
        }
        .onChange(of: routeChangeToken) { _ in
            syncFromKotlinRoute(uiState.route, direction: uiState.navDirection)
        }
    }

    @ViewBuilder
    private var tabShell: some View {
        if #available(iOS 26.1, *) {
            liquidGlassTabView
        } else {
            legacyTabView
        }
    }

    @available(iOS 26.1, *)
    private var liquidGlassTabView: some View {
        let strings = session.strings
        let visiblePrimary = primaryTabs
        return TabView(selection: $selectedTab) {
            Tab(AppTab.wave.title(strings: strings), systemImage: AppTab.wave.systemImage, value: AppTab.wave) {
                tabNavigationStack(for: .wave)
            }

            if visiblePrimary.contains(.trends) {
                Tab(AppTab.trends.title(strings: strings), systemImage: AppTab.trends.systemImage, value: AppTab.trends) {
                    tabNavigationStack(for: .trends)
                }
            }

            if visiblePrimary.contains(.concerts) {
                Tab(AppTab.concerts.title(strings: strings), systemImage: AppTab.concerts.systemImage, value: AppTab.concerts) {
                    tabNavigationStack(for: .concerts)
                }
            }

            if visiblePrimary.contains(.nonMusic) {
                Tab(AppTab.nonMusic.title(strings: strings), systemImage: AppTab.nonMusic.systemImage, value: AppTab.nonMusic) {
                    tabNavigationStack(for: .nonMusic)
                }
            }

            Tab(AppTab.collection.title(strings: strings), systemImage: AppTab.collection.systemImage, value: AppTab.collection) {
                tabNavigationStack(for: .collection)
            }

            Tab(strings.navSearch, systemImage: AppTab.search.systemImage, value: AppTab.search, role: .search) {
                tabNavigationStack(for: .search)
            }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        .tabViewBottomAccessory(isEnabled: hasTrack) {
            if let track = uiState.player.currentTrack {
                MiniPlayerAccessoryView(
                    track: track,
                    isPlaying: uiState.player.isPlaying,
                    progress: session.playbackProgress,
                    onTap: { session.openFullscreenPlayer() },
                    onTogglePlayPause: { store.togglePlayPause() },
                    onNext: { store.nextTrack() }
                )
            }
        }
    }

    private var legacyTabView: some View {
        let strings = session.strings
        let visiblePrimary = primaryTabs
        return TabView(selection: $selectedTab) {
            tabNavigationStack(for: .wave)
                .tabItem {
                    Label(AppTab.wave.title(strings: strings), systemImage: AppTab.wave.systemImage)
                }
                .tag(AppTab.wave)

            if visiblePrimary.contains(.trends) {
                tabNavigationStack(for: .trends)
                    .tabItem {
                        Label(AppTab.trends.title(strings: strings), systemImage: AppTab.trends.systemImage)
                    }
                    .tag(AppTab.trends)
            }

            if visiblePrimary.contains(.concerts) {
                tabNavigationStack(for: .concerts)
                    .tabItem {
                        Label(AppTab.concerts.title(strings: strings), systemImage: AppTab.concerts.systemImage)
                    }
                    .tag(AppTab.concerts)
            }

            if visiblePrimary.contains(.nonMusic) {
                tabNavigationStack(for: .nonMusic)
                    .tabItem {
                        Label(AppTab.nonMusic.title(strings: strings), systemImage: AppTab.nonMusic.systemImage)
                    }
                    .tag(AppTab.nonMusic)
            }

            tabNavigationStack(for: .collection)
                .tabItem {
                    Label(AppTab.collection.title(strings: strings), systemImage: AppTab.collection.systemImage)
                }
                .tag(AppTab.collection)

            tabNavigationStack(for: .search)
                .tabItem {
                    Label(strings.navSearch, systemImage: AppTab.search.systemImage)
                }
                .tag(AppTab.search)
        }
        .overlay(alignment: .bottom) {
            if let track = uiState.player.currentTrack {
                MiniPlayerView(
                    track: track,
                    isPlaying: uiState.player.isPlaying,
                    progress: session.playbackProgress,
                    onTap: { session.openFullscreenPlayer() },
                    onTogglePlayPause: { store.togglePlayPause() },
                    onNext: { store.nextTrack() }
                )
                .padding(.horizontal, MiniPlayerMetrics.floatingHorizontalPadding)
                .padding(.bottom, MiniPlayerMetrics.floatingBottomPadding)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
    }

    private func tabNavigationStack(for tab: AppTab) -> some View {
        let pathBinding = Binding<NavigationPath>(
            get: { navPaths[tab] ?? NavigationPath() },
            set: { newPath in
                let oldCount = navPaths[tab]?.count ?? 0
                navPaths[tab] = newPath
                if newPath.count < oldCount {
                    let popCount = oldCount - newPath.count
                    for _ in 0..<popCount {
                        store.back()
                    }
                }
            }
        )

        return NavigationStack(path: pathBinding) {
            tabRootView(for: tab)
                .miniPlayerSafeAreaPadding(isVisible: hasTrack)
                .navigationDestination(for: AppDestination.self) { destination in
                    destinationView(for: destination)
                        .miniPlayerSafeAreaPadding(isVisible: hasTrack)
                }
        }
    }

    @ViewBuilder
    private func tabRootView(for tab: AppTab) -> some View {
        switch tab {
        case .wave:
            WaveTabStarterView(uiState: uiState, store: store, strings: session.strings)
        case .trends:
            LandingTabStarterView(
                title: session.strings.navTrends,
                skeletonId: "main",
                uiState: uiState,
                store: store,
                strings: session.strings
            )
        case .concerts:
            LandingTabStarterView(
                title: session.strings.navConcerts,
                skeletonId: "concerts",
                uiState: uiState,
                store: store,
                strings: session.strings
            )
        case .nonMusic:
            LandingTabStarterView(
                title: session.strings.navNonMusic,
                skeletonId: "non_music",
                uiState: uiState,
                store: store,
                strings: session.strings
            )
        case .collection:
            CollectionTabStarterView(uiState: uiState, store: store, strings: session.strings)
        case .search:
            SearchTabStarterView(uiState: uiState, store: store, strings: session.strings)
        }
    }

    @ViewBuilder
    private func destinationView(for destination: AppDestination) -> some View {
        let strings = session.strings
        switch destination {
        case .listPage(_, let title):
            RoutePlaceholderView(title: title.isEmpty ? strings.trackListFallback : title, subtitle: uiState.listPage.subtitle)
        case .artist:
            RoutePlaceholderView(title: uiState.artistPage.data?.name ?? strings.artist, subtitle: "")
        case .artists:
            RoutePlaceholderView(title: strings.favoriteArtists, subtitle: "")
        case .collectionSection(_, let title):
            RoutePlaceholderView(title: title, subtitle: "")
        case .grid(let title, _):
            RoutePlaceholderView(title: title, subtitle: "")
        case .chart:
            RoutePlaceholderView(title: strings.chart, subtitle: "")
        case .history:
            RoutePlaceholderView(title: strings.listeningHistory, subtitle: "")
        case .settings:
            RoutePlaceholderView(title: strings.settings, subtitle: "")
        case .settingsDetail(let section):
            RoutePlaceholderView(title: "\(section)", subtitle: strings.settings)
        case .landing(_, let title):
            RoutePlaceholderView(title: title.isEmpty ? strings.navSectionFallback : title, subtitle: "")
        }
    }

    private func syncFromKotlinRoute(_ route: AppRoute, direction: NavDirection) {
        // Ignore stale async emissions when Kotlin has already moved to a newer route
        // (e.g. rapid tab switching).
        guard Self.routeToken(for: route) == Self.routeToken(for: store.state.value.route) else {
            return
        }

        let isBack = direction == .back
        switch onEnum(of: route) {
        case .wave:
            selectRootTab(.wave, popToRoot: !isBack)
        case .trends:
            if primaryTabs.contains(.trends) { selectRootTab(.trends, popToRoot: !isBack) }
        case .concerts:
            if primaryTabs.contains(.concerts) { selectRootTab(.concerts, popToRoot: !isBack) }
        case .nonMusic:
            if primaryTabs.contains(.nonMusic) { selectRootTab(.nonMusic, popToRoot: !isBack) }
        case .collection:
            selectRootTab(.collection, popToRoot: !isBack)
        case .search:
            selectRootTab(.search, popToRoot: !isBack)
        case .listPage(let r):
            if !isBack { pushDestination(.listPage(target: r.target, title: r.title)) }
        case .artist(let r):
            if !isBack { pushDestination(.artist(id: r.id)) }
        case .artists:
            if !isBack { pushDestination(.artists) }
        case .collectionSection(let r):
            if !isBack { pushDestination(.collectionSection(block: r.block, title: r.title)) }
        case .grid(let r):
            if !isBack { pushDestination(.grid(title: r.title, target: r.target)) }
        case .chart:
            if !isBack { pushDestination(.chart) }
        case .history:
            if !isBack { pushDestination(.history) }
        case .settings:
            if !isBack { pushDestination(.settings) }
        case .settingsDetail(let r):
            if !isBack { pushDestination(.settingsDetail(section: r.section)) }
        case .landing(let r):
            if !isBack { pushDestination(.landing(skeletonId: r.skeletonId, title: r.title)) }
        }
    }

    private func selectRootTab(_ tab: AppTab, popToRoot: Bool) {
        if selectedTab != tab {
            selectedTab = tab
        }
        if popToRoot, let path = navPaths[tab], !path.isEmpty {
            navPaths[tab] = NavigationPath()
        }
    }

    private func pushDestination(_ destination: AppDestination) {
        var path = navPaths[selectedTab] ?? NavigationPath()
        path.append(destination)
        navPaths[selectedTab] = path
    }

    private func toastBanner(_ message: String) -> some View {
        Text(message)
            .font(.subheadline.weight(.medium))
            .foregroundStyle(.primary)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .adaptiveGlass(in: Capsule())
    }
}

// MARK: - Stage 4 Starter Tab Views (to be expanded in Stages 5 & 6)

private struct WaveTabStarterView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    var body: some View {
        let palette = YaWaveColors.auraPalette(for: uiState.activeWaveColor)
        ScrollView {
            VStack(spacing: 24) {
                ZStack {
                    Circle()
                        .fill(
                            RadialGradient(
                                colors: [
                                    palette[0].opacity(0.65),
                                    palette[min(1, palette.count - 1)].opacity(0.28),
                                    .clear,
                                ],
                                center: .center,
                                startRadius: 16,
                                endRadius: 130
                            )
                        )
                        .frame(width: 250, height: 250)

                    Button {
                        if uiState.player.isWaveQueue && uiState.player.currentTrack != nil {
                            store.togglePlayPause()
                        } else {
                            store.playWave(seedOverride: nil, titleOverride: nil, headerOverride: nil)
                        }
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: (uiState.player.isWaveQueue && uiState.player.isPlaying) ? "pause.fill" : "play.fill")
                                .font(.title2.weight(.bold))
                            Text(uiState.wave.selectedItem?.name.isEmpty == false ? uiState.wave.selectedItem!.name : strings.myWave)
                                .font(.title3.weight(.bold))
                        }
                        .padding(.horizontal, 24)
                        .padding(.vertical, 16)
                        .adaptiveGlass(in: Capsule(), interactive: true, tint: palette[0])
                    }
                    .buttonStyle(.plain)
                }
                .padding(.top, 20)

                if !uiState.wave.wheel.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 12) {
                            ForEach(Array(uiState.wave.wheel.enumerated()), id: \.offset) { idx, item in
                                let selected = Int(uiState.wave.selectedWheelIndex) == idx
                                Button {
                                    store.selectWheelItem(index: Int32(idx))
                                } label: {
                                    Text(item.name)
                                        .font(.subheadline.weight(selected ? .semibold : .regular))
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 8)
                                        .adaptiveGlass(
                                            in: Capsule(),
                                            interactive: true,
                                            tint: selected ? Color.accentColor : nil
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 20)
                    }
                }
            }
            .padding(.bottom, 24)
        }
        .navigationTitle(strings.navWave)
    }
}

private struct LandingTabStarterView: View {
    let title: String
    let skeletonId: String
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    var body: some View {
        let landing = uiState.landings[skeletonId]
        ScrollView {
            VStack(spacing: 16) {
                if landing?.loading == true {
                    ProgressView()
                        .padding(.top, 48)
                } else if let error = landing?.error, !error.isEmpty {
                    Text(error)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .padding()
                } else {
                    Text(landing?.skeleton?.title.isEmpty == false ? landing!.skeleton!.title : title)
                        .font(.headline)
                        .foregroundStyle(.secondary)
                        .padding(.top, 48)
                }
            }
            .frame(maxWidth: .infinity)
        }
        .navigationTitle(title)
        .onAppear {
            if uiState.landings[skeletonId] == nil {
                store.loadLanding(skeletonId: skeletonId)
            }
        }
    }
}

private struct CollectionTabStarterView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    var body: some View {
        List {
            Section {
                Button {
                    store.playTarget(target: "likes", title: strings.likesTitle)
                } label: {
                    HStack(spacing: 12) {
                        CoverArtView(
                            uri: uiState.resolvedLikesCover,
                            size: 52,
                            cornerRadius: 10,
                            isLikes: true
                        )
                        VStack(alignment: .leading, spacing: 2) {
                            Text(strings.likesTitle)
                                .font(.headline)
                            if let count = uiState.collection.data?.likesCount, count > 0 {
                                Text(Fmt.shared.tracksWord(n: count))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .buttonStyle(.plain)
            }

            if !uiState.userPlaylists.isEmpty {
                Section(strings.myPlaylists) {
                    ForEach(Array(uiState.userPlaylists.enumerated()), id: \.offset) { _, playlist in
                        Button {
                            store.openTarget(
                                target: ApiTarget.shared.playlist(uid: playlist.uid, kind: playlist.kind),
                                title: playlist.title
                            )
                        } label: {
                            HStack(spacing: 12) {
                                CollageCoverView(covers: playlist.covers, size: 46, cornerRadius: 8)
                                Text(playlist.title)
                                    .foregroundStyle(.primary)
                            }
                        }
                    }
                }
            }
        }
        .navigationTitle(strings.navCollection)
        .onAppear {
            if uiState.collection.data == nil && !uiState.collection.loading {
                store.loadCollection()
            }
        }
    }
}

private struct SearchTabStarterView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @State private var searchText: String = ""

    var body: some View {
        let tracks = uiState.search.result?.tracks ?? []

        List {
            if !tracks.isEmpty {
                Section(strings.tracks) {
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
                    }
                }
            }
        }
        .overlay {
            Group {
                if uiState.search.loading {
                    ProgressView()
                } else if tracks.isEmpty {
                    VStack(spacing: 12) {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 40, weight: .regular))
                            .foregroundStyle(.tertiary)
                        Text(strings.searchPlaceholder)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    .padding(.horizontal, 32)
                }
            }
            .allowsHitTesting(false)
        }
        .searchable(text: $searchText, prompt: strings.searchPlaceholder)
        .navigationTitle(strings.navSearch)
        .onAppear {
            if searchText != uiState.search.query {
                searchText = uiState.search.query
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
}

private struct RoutePlaceholderView: View {
    let title: String
    let subtitle: String

    var body: some View {
        VStack(spacing: 10) {
            Text(title)
                .font(.title3.weight(.semibold))
            if !subtitle.isEmpty {
                Text(subtitle)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .navigationTitle(title)
    }
}

#if DEBUG
#Preview("Main Shell (Authenticated)") {
    let session = AppSessionViewModel.preview()
    return ContentView()
        .environmentObject(session)
        .tint(session.accentColor)
        .preferredColorScheme(session.preferredColorScheme)
}

#Preview("Auth Flow (Logged Out)") {
    let session = AppSessionViewModel.previewLoggedOut()
    return ContentView()
        .environmentObject(session)
        .tint(session.accentColor)
        .preferredColorScheme(session.preferredColorScheme)
}
#endif
