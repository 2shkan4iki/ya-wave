import Foundation
import SwiftUI
import Shared

/// Isolated high-frequency observer for playback position and sleep timer countdown.
/// Only progress bars, scrubbers, synced lyrics, and sleep timer labels observe this object
/// so per-tick updates never trigger re-renders of the root TabView or navigation stacks.
@MainActor
final class PlaybackProgressObserver: ObservableObject {
    @Published private(set) var positionSec: Float = 0
    @Published private(set) var durationSec: Float = 0
    @Published private(set) var progress: Float = 0
    @Published private(set) var sleepTimerRemainingSec: Int? = nil
    @Published private(set) var sleepTimerEndOfTrack: Bool = false

    func update(from player: PlayerUiState) {
        let nextPos = player.positionSec
        let nextDur = player.durationSec
        let nextProgress = player.progress
        let nextRemaining = player.sleepTimerRemainingSec?.intValue
        let nextEndOfTrack = player.sleepTimerEndOfTrack

        if abs(positionSec - nextPos) >= 0.01 {
            positionSec = nextPos
        }
        if abs(durationSec - nextDur) >= 0.01 {
            durationSec = nextDur
        }
        if abs(progress - nextProgress) >= 0.0005 {
            progress = nextProgress
        }
        if sleepTimerRemainingSec != nextRemaining {
            sleepTimerRemainingSec = nextRemaining
        }
        if sleepTimerEndOfTrack != nextEndOfTrack {
            sleepTimerEndOfTrack = nextEndOfTrack
        }
    }

    func reset() {
        positionSec = 0
        durationSec = 0
        progress = 0
        sleepTimerRemainingSec = nil
        sleepTimerEndOfTrack = false
    }

    #if DEBUG
    static func preview(
        positionSec: Float = 68,
        durationSec: Float = 214,
        sleepTimerRemainingSec: Int? = nil,
        sleepTimerEndOfTrack: Bool = false
    ) -> PlaybackProgressObserver {
        let observer = PlaybackProgressObserver()
        observer.positionSec = positionSec
        observer.durationSec = durationSec
        observer.progress = durationSec > 0 ? min(max(positionSec / durationSec, 0), 1) : 0
        observer.sleepTimerRemainingSec = sleepTimerRemainingSec
        observer.sleepTimerEndOfTrack = sleepTimerEndOfTrack
        return observer
    }
    #endif
}

/// Isolated appearance observer so `iOSApp` / root container only re-evaluates
/// when accent color or color scheme actually changes.
@MainActor
final class AppAppearanceObserver: ObservableObject {
    @Published private(set) var accentColor: Color
    @Published private(set) var preferredColorScheme: ColorScheme?

    private var lastAccentKey: String = ""

    init(accentColor: Color = .yaWaveDefaultAccent, preferredColorScheme: ColorScheme? = .dark) {
        self.accentColor = accentColor
        self.preferredColorScheme = preferredColorScheme
    }

    func update(from uiState: AppUiState?, initialSettings: PersistedSettings?) {
        let nextKey: String
        let nextColor: Color
        if let uiState,
           let rgb = AccentColorMath.shared.resolveEffectiveAccentRgb(
               trackColorAccent: uiState.trackColorAccent,
               accentColorHex: uiState.accentColorHex,
               trackColor: uiState.player.currentTrack?.color
           ) {
            nextKey = "\(rgb.r),\(rgb.g),\(rgb.b)"
            nextColor = Color(rgb: rgb)
        } else {
            nextKey = "default"
            nextColor = .yaWaveDefaultAccent
        }

        if nextKey != lastAccentKey {
            lastAccentKey = nextKey
            accentColor = nextColor
        }

        let nextScheme: ColorScheme?
        if let mode = uiState?.themeMode {
            nextScheme = YaWaveColors.preferredColorScheme(for: mode)
        } else if let mode = initialSettings?.parsedThemeMode() {
            nextScheme = YaWaveColors.preferredColorScheme(for: mode)
        } else {
            nextScheme = .dark
        }

        if preferredColorScheme != nextScheme {
            preferredColorScheme = nextScheme
        }
    }
}

/// Isolated auth/session-readiness observer so `ContentView` never re-evaluates on `uiState` updates.
@MainActor
final class AppAuthObserver: ObservableObject {
    @Published private(set) var authState: AuthUiState
    @Published private(set) var isStoreReady: Bool

    init(authState: AuthUiState, isStoreReady: Bool) {
        self.authState = authState
        self.isStoreReady = isStoreReady
    }

    func update(authState: AuthUiState) {
        if let lhs = self.authState as? NSObject, lhs.isEqual(authState) {
            return
        }
        self.authState = authState
    }

    func update(isStoreReady: Bool) {
        if self.isStoreReady != isStoreReady {
            self.isStoreReady = isStoreReady
        }
    }
}

struct ExternalRouteEvent: Equatable {
    let id = UUID()
    let route: AppRoute
    let direction: NavDirection

    static func == (lhs: ExternalRouteEvent, rhs: ExternalRouteEvent) -> Bool {
        lhs.id == rhs.id
    }
}

/// Per-tab navigation path controller so popping or pushing inside one tab
/// never invalidates `MainTabShellView` or rebuilds `TabView`.
@MainActor
final class TabPathController: ObservableObject {
    @Published var path = NavigationPath()

    private var lastSyncedCount: Int = 0
    private var suppressNextBackSync: Bool = false
    private var zoomSources: [AppDestination: String] = [:]

    func push(_ destination: AppDestination, zoomSourceID: String? = nil) {
        if let zoomSourceID, !zoomSourceID.isEmpty {
            zoomSources[destination] = zoomSourceID
        } else {
            zoomSources.removeValue(forKey: destination)
        }
        path.append(destination)
        lastSyncedCount = path.count
    }

    func zoomSource(for destination: AppDestination) -> String {
        zoomSources[destination] ?? ""
    }

    func popToRoot() {
        guard !path.isEmpty else { return }
        suppressNextBackSync = true
        path = NavigationPath()
        lastSyncedCount = 0
        zoomSources.removeAll()
    }

    /// Returns how many user-initiated back pops occurred (0 for programmatic `popToRoot()`).
    func consumeUserPopCount(newCount: Int) -> Int {
        if suppressNextBackSync {
            suppressNextBackSync = false
            lastSyncedCount = newCount
            return 0
        }
        let popCount = newCount < lastSyncedCount ? (lastSyncedCount - newCount) : 0
        lastSyncedCount = newCount
        return popCount
    }
}

/// Isolated TabView shell observer so `TabView` never re-renders on tab switches, loading states,
/// track changes, likes, or search typing.
@MainActor
final class AppShellObserver: ObservableObject {
    @Published private(set) var visiblePrimaryTabs: [AppTab] = [.wave, .trends, .concerts, .collection]
    @Published private(set) var hasCurrentTrack: Bool = false
    @Published private(set) var lang: String = "ru"
    @Published private(set) var externalRouteEvent: ExternalRouteEvent? = nil

    private let pathControllers: [AppTab: TabPathController] = Dictionary(
        uniqueKeysWithValues: AppTab.allCases.map { ($0, TabPathController()) }
    )
    private var cachedGridCards: [String: [Card]] = [:]
    private var pendingZoomSourceID: String? = nil

    var strings: AppStrings {
        AppStringsKt.stringsForLang(lang: lang)
    }

    func setPendingZoomSource(_ id: String?) {
        pendingZoomSourceID = id
    }

    func consumePendingZoomSource() -> String? {
        defer { pendingZoomSourceID = nil }
        return pendingZoomSourceID
    }

    func pathController(for tab: AppTab) -> TabPathController {
        pathControllers[tab] ?? TabPathController()
    }

    func cacheGridCards(_ cards: [Card], title: String, target: String) {
        cachedGridCards["\(title)|\(target)"] = cards
    }

    func gridCards(title: String, target: String) -> [Card] {
        cachedGridCards["\(title)|\(target)"] ?? []
    }

    func update(visiblePrimaryTabs: [AppTab], hasCurrentTrack: Bool, lang: String) {
        if self.visiblePrimaryTabs != visiblePrimaryTabs {
            self.visiblePrimaryTabs = visiblePrimaryTabs
        }
        if self.hasCurrentTrack != hasCurrentTrack {
            self.hasCurrentTrack = hasCurrentTrack
        }
        if self.lang != lang {
            self.lang = lang
        }
    }

    func emitExternalRoute(_ route: AppRoute, direction: NavDirection) {
        externalRouteEvent = ExternalRouteEvent(route: route, direction: direction)
    }

    func reset() {
        hasCurrentTrack = false
        externalRouteEvent = nil
        cachedGridCards.removeAll()
        for controller in pathControllers.values {
            controller.popToRoot()
        }
    }
}

/// Root SwiftUI session ViewModel owning [IosAppContainer] and bridging KMP StateFlows
/// into structural UI state ([uiState]) and isolated high-frequency progress ([playbackProgress]).
@MainActor
final class AppSessionViewModel: ObservableObject {
    let container: IosAppContainer?
    let playbackProgress = PlaybackProgressObserver()
    let appearance = AppAppearanceObserver()
    let auth: AppAuthObserver
    let shell = AppShellObserver()

    @Published private(set) var authState: AuthUiState
    @Published private(set) var appStore: AppStore?
    @Published private(set) var uiState: AppUiState?
    @Published var isPlayerPresented: Bool = false
    @Published var playerZoomSourceID: String = "mini-player"

    private let initialSettings: PersistedSettings?
    private var lastStructuralState: AppUiState?
    private var lastSyncedRouteToken: String?
    private var lastUserTabSelection: AppTab?
    private var authTask: Task<Void, Never>?
    private var storeTask: Task<Void, Never>?
    private var stateTask: Task<Void, Never>?

    init() {
        let container = IosAppContainer()
        let initialSettings = container.loadInitialSettings()
        let initialAuth = container.authState.value
        let initialStore = container.appStore.value

        self.container = container
        self.initialSettings = initialSettings
        self.authState = initialAuth
        self.appStore = initialStore
        self.auth = AppAuthObserver(authState: initialAuth, isStoreReady: false)

        self.appearance.update(from: nil, initialSettings: initialSettings)
        self.shell.update(
            visiblePrimaryTabs: [.wave, .trends, .concerts, .collection],
            hasCurrentTrack: false,
            lang: initialSettings.lang
        )

        startObserving(container: container)
    }

    #if DEBUG
    private init(
        previewAuthState: AuthUiState,
        previewStore: AppStore?,
        previewUiState: AppUiState?
    ) {
        self.container = nil
        self.initialSettings = nil
        self.authState = previewAuthState
        self.appStore = previewStore
        self.auth = AppAuthObserver(
            authState: previewAuthState,
            isStoreReady: previewStore != nil && previewUiState != nil
        )
        if let previewUiState {
            self.playbackProgress.update(from: previewUiState.player)
            let structural = previewUiState.withoutPlaybackTickFields()
            self.lastStructuralState = structural
            self.lastSyncedRouteToken = Self.routeToken(for: structural.route)
            self.uiState = structural
            self.appearance.update(from: structural, initialSettings: nil)
            self.shell.update(
                visiblePrimaryTabs: AppTab.visiblePrimaryTabs(for: structural),
                hasCurrentTrack: structural.player.currentTrack != nil,
                lang: structural.lang
            )
        } else {
            self.uiState = nil
            self.appearance.update(from: nil, initialSettings: nil)
        }
    }

    static func preview(
        isPlaying: Bool = true,
        withTrack: Bool = true,
        withLyrics: Bool = true,
        positionSec: Float = 68,
        lang: String = "ru"
    ) -> AppSessionViewModel {
        let state = IosPreviewFixtures.shared.sampleUiState(
            isPlaying: isPlaying,
            withTrack: withTrack,
            withLyrics: withLyrics,
            positionSec: positionSec,
            lang: lang
        )
        let store = IosPreviewFixtures.shared.createPreviewStore(initialState: state)
        return AppSessionViewModel(
            previewAuthState: IosPreviewFixtures.shared.sampleAuthenticated(),
            previewStore: store,
            previewUiState: state
        )
    }

    static func previewLoggedOut(
        isLoading: Bool = false,
        withDeviceCode: Bool = false,
        error: String? = nil
    ) -> AppSessionViewModel {
        AppSessionViewModel(
            previewAuthState: IosPreviewFixtures.shared.sampleLoggedOut(
                isLoading: isLoading,
                withDeviceCode: withDeviceCode,
                error: error
            ),
            previewStore: nil,
            previewUiState: nil
        )
    }
    #endif

    deinit {
        authTask?.cancel()
        storeTask?.cancel()
        stateTask?.cancel()
    }

    var strings: AppStrings {
        let lang = uiState?.lang ?? initialSettings?.lang ?? "ru"
        if let container {
            return container.strings(lang: lang)
        }
        return AppStringsKt.stringsForLang(lang: lang)
    }

    var accentColor: Color {
        YaWaveColors.accentColor(for: uiState)
    }

    var preferredColorScheme: ColorScheme? {
        if let mode = uiState?.themeMode {
            return YaWaveColors.preferredColorScheme(for: mode)
        }
        if let mode = initialSettings?.parsedThemeMode() {
            return YaWaveColors.preferredColorScheme(for: mode)
        }
        return .dark
    }

    var hasCurrentTrack: Bool {
        uiState?.player.currentTrack != nil
    }

    func handleUserTabSelection(_ tab: AppTab) {
        guard let store = appStore else { return }
        if AppTab.from(route: store.state.value.route) != tab {
            lastUserTabSelection = tab
            store.navigate(route: tab.appRoute)
        }
    }

    func openFullscreenPlayer(sourceID: String = "mini-player") {
        guard hasCurrentTrack else { return }
        playerZoomSourceID = sourceID
        isPlayerPresented = true
        appStore?.setFullscreen(open: true)
    }

    func closeFullscreenPlayer() {
        isPlayerPresented = false
        appStore?.setFullscreen(open: false)
    }

    func logout() {
        isPlayerPresented = false
        container?.logout()
    }

    private func startObserving(container: IosAppContainer) {
        authTask = Task { [weak self, container] in
            for await nextAuth in container.authState {
                guard !Task.isCancelled, let self else { break }
                self.authState = nextAuth
                self.auth.update(authState: nextAuth)
            }
        }

        storeTask = Task { [weak self, container] in
            for await nextStore in container.appStore {
                guard !Task.isCancelled, let self else { break }
                self.attachStore(nextStore)
            }
        }
    }

    private func attachStore(_ store: AppStore?) {
        stateTask?.cancel()
        stateTask = nil
        appStore = store

        guard let store else {
            lastStructuralState = nil
            lastSyncedRouteToken = nil
            lastUserTabSelection = nil
            uiState = nil
            isPlayerPresented = false
            playbackProgress.reset()
            shell.reset()
            auth.update(isStoreReady: false)
            appearance.update(from: nil, initialSettings: initialSettings)
            return
        }

        applyAppUiState(store.state.value)
        auth.update(isStoreReady: true)

        stateTask = Task { [weak self, store] in
            for await nextState in store.state {
                guard !Task.isCancelled, let self else { break }
                self.applyAppUiState(nextState)
            }
        }
    }

    private func applyAppUiState(_ nextState: AppUiState) {
        playbackProgress.update(from: nextState.player)

        let nextStructural = nextState.withoutPlaybackTickFields()
        if let previous = lastStructuralState, previous.isEqual(nextStructural) {
            return
        }

        lastStructuralState = nextStructural
        uiState = nextStructural

        appearance.update(from: nextStructural, initialSettings: initialSettings)
        shell.update(
            visiblePrimaryTabs: AppTab.visiblePrimaryTabs(for: nextStructural),
            hasCurrentTrack: nextStructural.player.currentTrack != nil,
            lang: nextStructural.lang
        )

        let nextToken = Self.routeToken(for: nextStructural.route)
        if nextToken != lastSyncedRouteToken {
            let isInitialRoute = (lastSyncedRouteToken == nil)
            lastSyncedRouteToken = nextToken

            if let userTab = lastUserTabSelection, AppTab.from(route: nextStructural.route) == userTab {
                lastUserTabSelection = nil
            } else if !isInitialRoute {
                lastUserTabSelection = nil
                shell.emitExternalRoute(nextStructural.route, direction: nextStructural.navDirection)
            }
        }

        let shouldPresent = nextStructural.player.fullscreenOpen && nextStructural.player.currentTrack != nil
        if shouldPresent != isPlayerPresented {
            isPlayerPresented = shouldPresent
        }
    }

    static func routeToken(for route: AppRoute) -> String {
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
}
