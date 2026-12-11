import SwiftUI
import Shared

enum AppTab: Hashable, CaseIterable {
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

    @MainActor
    func toAppRoute(shell: AppShellObserver) -> AppRoute {
        switch self {
        case .listPage(let target, let title):
            return AppRouteListPage(target: target, title: title)
        case .artist(let id):
            return AppRouteArtist(id: id)
        case .artists:
            return AppRouteArtists.shared
        case .collectionSection(let block, let title):
            return AppRouteCollectionSection(block: block, title: title)
        case .grid(let title, let target):
            return AppRouteGrid(title: title, cards: shell.gridCards(title: title, target: target), target: target)
        case .chart:
            return AppRouteChart.shared
        case .history:
            return AppRouteHistory.shared
        case .settings:
            return AppRouteSettings.shared
        case .settingsDetail(let section):
            return AppRouteSettingsDetail(section: section)
        case .landing(let skeletonId, let title):
            return AppRouteLanding(skeletonId: skeletonId, title: title)
        }
    }
}

/// Mirrors per-tab pushed `AppDestination` items alongside type-erased `NavigationPath`
/// so intermediate back pops sync `AppStore` to the tab's actual top destination without
/// popping global `AppRouter` history across tabs.
@MainActor
private final class TabDestinationTracker {
    private var stacks: [AppTab: [AppDestination]] = [:]

    func push(_ destination: AppDestination, in tab: AppTab) {
        stacks[tab, default: []].append(destination)
    }

    func clear(tab: AppTab) {
        stacks[tab] = []
    }

    func popToCount(_ newCount: Int, in tab: AppTab) -> AppDestination? {
        var stack = stacks[tab] ?? []
        if stack.count > newCount {
            stack.removeLast(stack.count - newCount)
        }
        stacks[tab] = stack
        return stack.last
    }
}

struct ContentView: View {
    let session: AppSessionViewModel
    @ObservedObject var auth: AppAuthObserver

    var body: some View {
        switch onEnum(of: auth.authState) {
        case .checkingSession:
            SplashView(accentColor: session.appearance.accentColor)
        case .loggedOut(let loggedOut):
            LoginView(
                loggedOut: loggedOut,
                strings: session.shell.strings,
                accentColor: session.appearance.accentColor,
                onStartDeviceFlow: { session.container?.authController.startDeviceFlow() },
                onCancelDeviceFlow: { session.container?.authController.cancelDeviceFlow() },
                onOpenVerificationPage: { url in session.container?.authController.openVerificationPage(url: url) }
            )
        case .authenticated:
            if auth.isStoreReady {
                MainTabShellView(session: session, shell: session.shell)
            } else {
                SplashView(accentColor: session.appearance.accentColor)
            }
        }
    }
}

// MARK: - Root TabView Shell (iOS 26.1+ Liquid Glass & iOS 16–18 Fallback)

private struct MainTabShellView: View {
    let session: AppSessionViewModel
    @ObservedObject var shell: AppShellObserver
    @ObservedObject var wavePathController: TabPathController

    @State private var selectedTab: AppTab = .wave
    @State private var destinationTracker = TabDestinationTracker()
    @Namespace private var zoomNamespace
    @Namespace private var playerZoomNS

    init(session: AppSessionViewModel, shell: AppShellObserver) {
        self.session = session
        self.shell = shell
        self._wavePathController = ObservedObject(wrappedValue: shell.pathController(for: .wave))
    }

    private var shouldShowMiniPlayer: Bool {
        shell.hasCurrentTrack && !(selectedTab == .wave && wavePathController.path.isEmpty)
    }

    var body: some View {
        ZStack(alignment: .top) {
            tabShell

            ToastOverlayHost(session: session)
                .zIndex(10)
        }
        .environment(\.zoomNamespace, zoomNamespace)
        .environment(\.playerZoomNamespace, playerZoomNS)
        .environment(\.prepareZoomSource) { sourceID in
            shell.setPendingZoomSource(sourceID)
        }
        .background {
            PlayerSheetHost(session: session, playerZoomNS: playerZoomNS)
            ModalHostView(session: session)
        }
        .onChange(of: selectedTab) { newTab in
            session.handleUserTabSelection(newTab)
        }
        .onChange(of: shell.visiblePrimaryTabs) { tabs in
            if selectedTab != .search && !tabs.contains(selectedTab) {
                selectedTab = .wave
            }
        }
        .onChange(of: shell.externalRouteEvent) { event in
            guard let event else { return }
            syncFromKotlinRoute(event.route, direction: event.direction)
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
        let strings = shell.strings
        let visiblePrimary = shell.visiblePrimaryTabs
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

            Tab(value: AppTab.search, role: .search) {
                SearchTabNavigationHost(
                    pathController: shell.pathController(for: .search),
                    destinationTracker: destinationTracker,
                    session: session,
                    hasTrack: shell.hasCurrentTrack,
                    prompt: strings.searchPlaceholder
                )
            }
        }
        .tabBarMinimizeBehavior(.onScrollDown)
        .tabViewBottomAccessory(isEnabled: shouldShowMiniPlayer) {
            MiniPlayerAccessoryHost(session: session)
        }
    }

    private var legacyTabView: some View {
        let strings = shell.strings
        let visiblePrimary = shell.visiblePrimaryTabs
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

            SearchTabNavigationHost(
                pathController: shell.pathController(for: .search),
                destinationTracker: destinationTracker,
                session: session,
                hasTrack: shell.hasCurrentTrack,
                prompt: strings.searchPlaceholder
            )
            .tabItem {
                Label(strings.navSearch, systemImage: AppTab.search.systemImage)
            }
            .tag(AppTab.search)
        }
        .overlay(alignment: .bottom) {
            if shouldShowMiniPlayer {
                FloatingMiniPlayerHost(session: session)
            }
        }
    }

    private func tabNavigationStack(for tab: AppTab) -> some View {
        TabNavigationHost(
            tab: tab,
            pathController: shell.pathController(for: tab),
            destinationTracker: destinationTracker,
            session: session,
            hasTrack: shell.hasCurrentTrack,
            isWaveScreenActive: tab == .wave ? (selectedTab == .wave && wavePathController.path.isEmpty) : false
        )
    }

    private func syncFromKotlinRoute(_ route: AppRoute, direction: NavDirection) {
        if let currentRoute = session.appStore?.state.value.route,
           AppSessionViewModel.routeToken(for: route) != AppSessionViewModel.routeToken(for: currentRoute) {
            return
        }

        let isBack = direction == .back
        let primaryTabs = shell.visiblePrimaryTabs
        switch onEnum(of: route) {
        case .wave:
            if !isBack || selectedTab == .wave {
                selectRootTab(.wave, popToRoot: !isBack)
            }
        case .trends:
            if primaryTabs.contains(.trends), !isBack || selectedTab == .trends {
                selectRootTab(.trends, popToRoot: !isBack)
            }
        case .concerts:
            if primaryTabs.contains(.concerts), !isBack || selectedTab == .concerts {
                selectRootTab(.concerts, popToRoot: !isBack)
            }
        case .nonMusic:
            if primaryTabs.contains(.nonMusic), !isBack || selectedTab == .nonMusic {
                selectRootTab(.nonMusic, popToRoot: !isBack)
            }
        case .collection:
            if !isBack || selectedTab == .collection {
                selectRootTab(.collection, popToRoot: !isBack)
            }
        case .search:
            if !isBack || selectedTab == .search {
                selectRootTab(.search, popToRoot: !isBack)
            }
        case .listPage(let r):
            if !isBack { pushDestination(.listPage(target: r.target, title: r.title)) }
        case .artist(let r):
            if !isBack { pushDestination(.artist(id: r.id)) }
        case .artists:
            if !isBack { pushDestination(.artists) }
        case .collectionSection(let r):
            if !isBack { pushDestination(.collectionSection(block: r.block, title: r.title)) }
        case .grid(let r):
            shell.cacheGridCards(r.cards, title: r.title, target: r.target)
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
        if popToRoot {
            destinationTracker.clear(tab: tab)
            shell.pathController(for: tab).popToRoot()
        }
    }

    private func pushDestination(_ destination: AppDestination) {
        let zoomSource = shell.consumePendingZoomSource()
        destinationTracker.push(destination, in: selectedTab)
        shell.pathController(for: selectedTab).push(destination, zoomSourceID: zoomSource)
    }
}

// MARK: - Per-Tab Isolated NavigationStacks

private struct TabNavigationHost: View {
    let tab: AppTab
    @ObservedObject var pathController: TabPathController
    let destinationTracker: TabDestinationTracker
    let session: AppSessionViewModel
    let hasTrack: Bool
    let isWaveScreenActive: Bool
    @Environment(\.zoomNamespace) private var zoomNamespace

    var body: some View {
        NavigationStack(path: $pathController.path) {
            TabRootHostView(tab: tab, session: session, isWaveScreenActive: isWaveScreenActive)
                .miniPlayerSafeAreaPadding(isVisible: tab == .wave ? false : hasTrack)
                .navigationDestination(for: AppDestination.self) { destination in
                    let baseView = DestinationHostView(destination: destination, session: session)
                        .miniPlayerSafeAreaPadding(isVisible: hasTrack)
                if let zoomNamespace {
                    baseView.navigationZoomTransition(
                        sourceID: pathController.zoomSource(for: destination),
                        in: zoomNamespace
                    )
                } else {
                    baseView
                }
            }
        }
        .onChange(of: pathController.path.count) { newCount in
            let popCount = pathController.consumeUserPopCount(newCount: newCount)
            let topDestination = destinationTracker.popToCount(newCount, in: tab)
            guard popCount > 0 else { return }
            if newCount == 0 {
                session.appStore?.syncToTabRoot(route: tab.appRoute)
            } else if let topDestination {
                session.appStore?.syncRoute(route: topDestination.toAppRoute(shell: session.shell))
            } else {
                session.appStore?.syncToTabRoot(route: tab.appRoute)
            }
        }
    }
}

/// Dedicated Search tab NavigationStack with `.searchable` unconditionally attached
/// directly to `NavigationStack` as required by iOS 26 `Tab(..., role: .search)`.
private struct SearchTabNavigationHost: View {
    @ObservedObject var pathController: TabPathController
    let destinationTracker: TabDestinationTracker
    let session: AppSessionViewModel
    let hasTrack: Bool
    let prompt: String

    @State private var searchText: String = ""
    @Environment(\.zoomNamespace) private var zoomNamespace

    var body: some View {
        NavigationStack(path: $pathController.path) {
            SearchTabRootHostView(session: session, searchText: $searchText)
                .miniPlayerSafeAreaPadding(isVisible: hasTrack)
                .navigationDestination(for: AppDestination.self) { destination in
                    let baseView = DestinationHostView(destination: destination, session: session)
                        .miniPlayerSafeAreaPadding(isVisible: hasTrack)
                    if let zoomNamespace {
                        baseView.navigationZoomTransition(
                            sourceID: pathController.zoomSource(for: destination),
                            in: zoomNamespace
                        )
                    } else {
                        baseView
                    }
                }
        }
        .searchable(text: $searchText, prompt: prompt)
        .onChange(of: pathController.path.count) { newCount in
            let popCount = pathController.consumeUserPopCount(newCount: newCount)
            let topDestination = destinationTracker.popToCount(newCount, in: .search)
            guard popCount > 0 else { return }
            if newCount == 0 {
                session.appStore?.syncToTabRoot(route: AppRouteSearch.shared)
            } else if let topDestination {
                session.appStore?.syncRoute(route: topDestination.toAppRoute(shell: session.shell))
            } else {
                session.appStore?.syncToTabRoot(route: AppRouteSearch.shared)
            }
        }
    }
}

private struct SearchTabRootHostView: View {
    @ObservedObject var session: AppSessionViewModel
    @Binding var searchText: String

    var body: some View {
        if let uiState = session.uiState, let store = session.appStore {
            SearchView(
                uiState: uiState,
                store: store,
                strings: session.strings,
                searchText: $searchText
            )
        }
    }
}

// MARK: - Isolated Session Hosts (observe `AppSessionViewModel` inside leaves, never at TabView root)

private struct PlayerSheetHost: View {
    @ObservedObject var session: AppSessionViewModel
    let playerZoomNS: Namespace.ID

    var body: some View {
        Color.clear
            .sheet(isPresented: $session.isPlayerPresented) {
                if #available(iOS 18.0, *) {
                    FullscreenPlayerSheet()
                        .environmentObject(session)
                        .navigationTransition(.zoom(sourceID: session.playerZoomSourceID, in: playerZoomNS))
                } else {
                    FullscreenPlayerSheet()
                        .environmentObject(session)
                }
            }
    }
}

private struct ToastOverlayHost: View {
    @ObservedObject var session: AppSessionViewModel

    var body: some View {
        if let toast = session.uiState?.toast, !toast.isEmpty {
            Text(toast)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .adaptiveGlass(in: Capsule())
                .padding(.top, 10)
                .transition(.move(edge: .top).combined(with: .opacity))
        }
    }
}

@available(iOS 26.1, *)
private struct MiniPlayerAccessoryHost: View {
    @ObservedObject var session: AppSessionViewModel

    var body: some View {
        if let uiState = session.uiState,
           let store = session.appStore,
           let track = uiState.player.currentTrack {
            MiniPlayerAccessoryView(
                track: track,
                isPlaying: uiState.player.isPlaying,
                progress: session.playbackProgress,
                onTap: { session.openFullscreenPlayer(sourceID: "mini-player") },
                onTogglePlayPause: { store.togglePlayPause() },
                onNext: { store.nextTrack() }
            )
        }
    }
}

private struct FloatingMiniPlayerHost: View {
    @ObservedObject var session: AppSessionViewModel

    var body: some View {
        if let uiState = session.uiState,
           let store = session.appStore,
           let track = uiState.player.currentTrack {
            MiniPlayerView(
                track: track,
                isPlaying: uiState.player.isPlaying,
                progress: session.playbackProgress,
                onTap: { session.openFullscreenPlayer(sourceID: "mini-player") },
                onTogglePlayPause: { store.togglePlayPause() },
                onNext: { store.nextTrack() }
            )
            .padding(.horizontal, MiniPlayerMetrics.floatingHorizontalPadding)
            .padding(.bottom, MiniPlayerMetrics.floatingBottomPadding)
            .transition(.move(edge: .bottom).combined(with: .opacity))
        }
    }
}

private struct TabRootHostView: View {
    let tab: AppTab
    @ObservedObject var session: AppSessionViewModel
    let isWaveScreenActive: Bool

    var body: some View {
        if let uiState = session.uiState, let store = session.appStore {
            let strings = session.strings
            switch tab {
            case .wave:
                WaveView(
                    uiState: uiState,
                    store: store,
                    strings: strings,
                    isPlayerPresented: session.isPlayerPresented || !isWaveScreenActive,
                    onOpenPlayer: { session.openFullscreenPlayer() }
                )
            case .trends:
                LandingView(
                    title: strings.navTrends,
                    skeletonId: "main",
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .concerts:
                LandingView(
                    title: strings.navConcerts,
                    skeletonId: "concerts",
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .nonMusic:
                LandingView(
                    title: strings.navNonMusic,
                    skeletonId: "non_music",
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .collection:
                CollectionView(uiState: uiState, store: store, strings: strings)
            case .search:
                EmptyView()
            }
        }
    }
}

private struct DestinationHostView: View {
    let destination: AppDestination
    @ObservedObject var session: AppSessionViewModel

    var body: some View {
        if let uiState = session.uiState, let store = session.appStore {
            let strings = session.strings
            switch destination {
            case .listPage(let target, let title):
                ListPageView(
                    target: target,
                    fallbackTitle: title,
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .artist(let id):
                ArtistView(
                    artistId: id,
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .artists:
                MyArtistsView(
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .collectionSection(_, let title):
                CollectionSectionView(
                    fallbackTitle: title,
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .grid(let title, let target):
                let routeCards: [Card] = {
                    if case .grid(let r) = onEnum(of: uiState.route), r.title == title, r.target == target, !r.cards.isEmpty {
                        return r.cards
                    }
                    return session.shell.gridCards(title: title, target: target)
                }()
                GridView(
                    title: title,
                    cards: routeCards,
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .chart:
                ChartView(
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .history:
                HistoryView(
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .settings:
                SettingsView(
                    uiState: uiState,
                    store: store,
                    strings: strings,
                    onLogout: { session.logout() }
                )
            case .settingsDetail(let section):
                SettingsDetailView(
                    section: section,
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            case .landing(let skeletonId, let title):
                LandingView(
                    title: title.isEmpty ? strings.navSectionFallback : title,
                    skeletonId: skeletonId,
                    uiState: uiState,
                    store: store,
                    strings: strings
                )
            }
        }
    }
}

#if DEBUG
private struct ContentPreviewHost: View {
    @StateObject private var session: AppSessionViewModel

    init(loggedOut: Bool) {
        _session = StateObject(
            wrappedValue: loggedOut
                ? AppSessionViewModel.previewLoggedOut()
                : AppSessionViewModel.preview()
        )
    }

    var body: some View {
        ContentView(session: session, auth: session.auth)
            .environmentObject(session)
            .tint(session.accentColor)
            .preferredColorScheme(session.preferredColorScheme)
    }
}

#Preview("Main Shell (Authenticated)") {
    ContentPreviewHost(loggedOut: false)
}

#Preview("Auth Flow (Logged Out)") {
    ContentPreviewHost(loggedOut: true)
}
#endif
