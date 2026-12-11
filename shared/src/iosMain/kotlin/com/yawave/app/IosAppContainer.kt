package com.yawave.app

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.createAudioPlayer
import com.yawave.app.auth.AuthController
import com.yawave.app.auth.AuthUiState
import com.yawave.app.auth.TokenStorage
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.ui.i18n.AppStrings
import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.shell.IosMediaSessionController
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Swift-friendly iOS application container owning the shared KMP services,
 * authentication lifecycle, [AppStore] instance, and native iOS media session.
 */
class IosAppContainer {
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val api: YaMusicApi = YaMusicApi()
    val audioPlayer: AudioPlayer = createAudioPlayer()
    val tokenStorage: TokenStorage = createTokenStorage()
    val settingsStorage: AppSettingsStorage = createAppSettingsStorage()
    val authController: AuthController = AuthController(
        api = api,
        storage = tokenStorage,
        platformName = getPlatform().name,
        scope = scope,
    )

    val authState: StateFlow<AuthUiState> = authController.state
    val audioState: StateFlow<AudioPlaybackState> = audioPlayer.state

    private val _appStore = MutableStateFlow<AppStore?>(null)
    val appStore: StateFlow<AppStore?> = _appStore.asStateFlow()

    private var activeUid: Long? = null
    private var activeAccountStatus: AccountStatusResult? = null
    private var storeScope: CoroutineScope? = null
    private var mediaSessionController: IosMediaSessionController? = null
    private var authObserveJob: Job? = null
    private var disposed = false

    init {
        authObserveJob = scope.launch {
            authController.state.collect { state ->
                when (state) {
                    is AuthUiState.Authenticated -> {
                        val uid = state.accountStatus.account?.uid
                        if (_appStore.value == null || activeUid != uid) {
                            activeUid = uid
                            activeAccountStatus = state.accountStatus
                            createAndStartStore(state.accountStatus)
                        }
                    }
                    AuthUiState.CheckingSession,
                    is AuthUiState.LoggedOut -> {
                        activeUid = null
                        activeAccountStatus = null
                        teardownStore()
                    }
                }
            }
        }
    }

    fun loadInitialSettings(): PersistedSettings = settingsStorage.load().normalized()

    fun strings(lang: String): AppStrings = stringsForLang(lang)

    fun logout() {
        if (disposed) return
        authController.logout()
    }

    fun reloadApp() {
        if (disposed) return
        val account = activeAccountStatus ?: return
        createAndStartStore(account)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        authObserveJob?.cancel()
        authObserveJob = null
        teardownStore()
        audioPlayer.release()
        api.close()
        scope.cancel()
    }

    private fun createAndStartStore(accountStatus: AccountStatusResult) {
        if (disposed) return
        teardownStore()
        val childScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Main.immediate)
        storeScope = childScope
        val store = AppStore(
            api = api,
            scope = childScope,
            initialAccount = accountStatus,
            audioPlayer = audioPlayer,
            settingsStorage = settingsStorage,
            onReloadApp = ::reloadApp,
        )
        _appStore.value = store
        val mediaController = IosMediaSessionController(store)
        mediaSessionController = mediaController
        mediaController.start()
        store.bootstrap()
    }

    private fun teardownStore() {
        mediaSessionController?.dispose()
        mediaSessionController = null
        _appStore.value?.release()
        _appStore.value = null
        storeScope?.cancel()
        storeScope = null
    }
}
