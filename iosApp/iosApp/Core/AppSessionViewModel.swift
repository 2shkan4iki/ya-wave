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

/// Root SwiftUI session ViewModel owning [IosAppContainer] and bridging KMP StateFlows
/// into structural UI state ([uiState]) and isolated high-frequency progress ([playbackProgress]).
@MainActor
final class AppSessionViewModel: ObservableObject {
    let container: IosAppContainer?
    let playbackProgress = PlaybackProgressObserver()

    @Published private(set) var authState: AuthUiState
    @Published private(set) var appStore: AppStore?
    @Published private(set) var uiState: AppUiState?
    @Published var isPlayerPresented: Bool = false

    private let initialSettings: PersistedSettings?
    private var lastStructuralState: AppUiState?
    private var authTask: Task<Void, Never>?
    private var storeTask: Task<Void, Never>?
    private var stateTask: Task<Void, Never>?

    init() {
        let container = IosAppContainer()
        self.container = container
        self.initialSettings = container.loadInitialSettings()
        self.authState = container.authState.value
        self.appStore = container.appStore.value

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
        if let previewUiState {
            self.playbackProgress.update(from: previewUiState.player)
            let structural = previewUiState.withoutPlaybackTickFields()
            self.lastStructuralState = structural
            self.uiState = structural
        } else {
            self.uiState = nil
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

    func openFullscreenPlayer() {
        guard hasCurrentTrack else { return }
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
            uiState = nil
            isPlayerPresented = false
            playbackProgress.reset()
            return
        }

        applyAppUiState(store.state.value)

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

        let shouldPresent = nextStructural.player.fullscreenOpen && nextStructural.player.currentTrack != nil
        if shouldPresent != isPlayerPresented {
            isPlayerPresented = shouldPresent
        }
    }
}
