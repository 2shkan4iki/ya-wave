package com.yawave.app

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.yawave.app.audio.BassMeterBus
import com.yawave.app.audio.MediaPlaybackBridge
import com.yawave.app.network.AndroidLocalAudioPickerBridge
import com.yawave.app.network.OfflineDownloadBridge
import com.yawave.app.notifications.AndroidNotificationPermissionBridge
import com.yawave.app.sync.discovery.AndroidSyncPermissions
import com.yawave.app.sync.lifecycle.PlatformSyncSessionKeeper
import com.yawave.app.sync.lifecycle.SyncLifecycleEvent
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.state.DeepLinkBus
import com.yawave.app.ui.state.OnboardingLaunchConfig
import com.yawave.app.ui.state.ThemeMode
import com.yawave.app.ui.state.createAppSettingsStorage
import com.yawave.app.ui.theme.isNewYearSeasonNow
import com.yawave.app.update.AppUpdateManager
import com.yawave.app.widget.WidgetActionReceiver
import com.yawave.app.widget.WidgetCommandBus

class MainActivity : AppCompatActivity() {

    private var hasStoppedOnce: Boolean = false

    private val requestLocalNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            AndroidSyncPermissions.dispatchLocalNetworkResult(granted)
        }

    private val requestMultipleSyncPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            AndroidSyncPermissions.dispatchPermissionsResult(results)
        }

    private var localNetworkRequesterHandle: (() -> Unit)? = null
    private var multiplePermissionsRequesterHandle: ((Array<String>) -> Unit)? = null
    private var settingsNotificationPermissionHandle: (((Boolean) -> Unit) -> Boolean)? = null
    private var pendingSettingsNotificationCallback: ((Boolean) -> Unit)? = null
    private var localAudioPickerHost: AndroidLocalAudioPickerBridge.Host? = null
    private var myNotificationRequester: (() -> Unit)? = null

    private val openAudioDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            AndroidLocalAudioPickerBridge.dispatchAudioPickResult(uri?.toString())
        }

    private val openZipDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            AndroidLocalAudioPickerBridge.dispatchZipOpenResult(uri?.toString())
        }

    private val createZipDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            AndroidLocalAudioPickerBridge.dispatchZipSaveResult(uri?.toString())
        }

    private val requestSettingsNotificationsPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val callback = pendingSettingsNotificationCallback
            pendingSettingsNotificationCallback = null
            callback?.invoke(granted)
        }

    private val requestNotificationsPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                val appCtx = applicationContext
                OfflineDownloadBridge.latestSnapshot
                    ?.takeIf { it.isActive }
                    ?.let { OfflineDownloadService.sync(appCtx, it) }
                MediaPlaybackBridge.latestSnapshot
                    ?.takeIf { it.isPlaying }
                    ?.let { MediaPlaybackService.sync(appCtx, it) }
                PlatformSyncSessionKeeper.activeRoomTitle?.let { roomTitle ->
                    SyncForegroundService.start(appCtx, roomTitle, PlatformSyncSessionKeeper.isHostSession)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestHighestRefreshRate()
        val appCtx = applicationContext
        val requester: () -> Unit = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !notificationPermissionRequested &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionRequested = true
                runCatching {
                    requestNotificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
        myNotificationRequester = requester
        notificationPermissionRequester = requester
        val settingsNotifHandler: ((Boolean) -> Unit) -> Boolean = { callback ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                callback(true)
                true
            } else if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                callback(true)
                true
            } else {
                pendingSettingsNotificationCallback?.invoke(false)
                pendingSettingsNotificationCallback = callback
                runCatching {
                    requestSettingsNotificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    true
                }.getOrElse {
                    pendingSettingsNotificationCallback = null
                    false
                }
            }
        }
        settingsNotificationPermissionHandle = settingsNotifHandler
        AndroidNotificationPermissionBridge.register(settingsNotifHandler)
        val pickerHost = object : AndroidLocalAudioPickerBridge.Host {
            override fun launchPickAudio(): Boolean = runCatching {
                openAudioDocumentLauncher.launch(
                    arrayOf("audio/*", "application/ogg", "application/octet-stream"),
                )
                true
            }.getOrDefault(false)

            override fun launchPickZipOpen(): Boolean = runCatching {
                openZipDocumentLauncher.launch(
                    arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"),
                )
                true
            }.getOrDefault(false)

            override fun launchPickZipSave(defaultFileName: String): Boolean {
                val fileName = defaultFileName.ifBlank { "fckcensor-local.zip" }
                return runCatching {
                    createZipDocumentLauncher.launch(fileName)
                    true
                }.getOrDefault(false)
            }
        }
        localAudioPickerHost = pickerHost
        AndroidLocalAudioPickerBridge.register(pickerHost)
        MediaPlaybackBridge.registerServiceHooks(
            onUpdate = { snapshot ->
                if (snapshot?.isPlaying == true) {
                    notificationPermissionRequester?.invoke()
                }
                MediaPlaybackService.sync(appCtx, snapshot)
            },
            onStop = {
                MediaPlaybackService.stop(appCtx)
            },
        )
        OfflineDownloadBridge.registerServiceHooks(
            onUpdate = { snapshot ->
                if (snapshot?.isActive == true) {
                    notificationPermissionRequester?.invoke()
                }
                OfflineDownloadService.sync(appCtx, snapshot)
            },
            onStop = {
                OfflineDownloadService.stop(appCtx)
            },
        )
        PlatformSyncSessionKeeper.registerServiceHooks(
            onStart = { roomTitle, isHost ->
                notificationPermissionRequester?.invoke()
                SyncForegroundService.start(appCtx, roomTitle, isHost)
            },
            onStop = {
                SyncForegroundService.stop(appCtx)
            },
        )
        val localNetRequester: () -> Unit = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
                checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
            ) {
                requestLocalNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            } else {
                AndroidSyncPermissions.dispatchLocalNetworkResult(true)
            }
        }
        localNetworkRequesterHandle = localNetRequester
        AndroidSyncPermissions.registerLocalNetworkRequester(localNetRequester)
        val multiPermsRequester: (Array<String>) -> Unit = { perms ->
            requestMultipleSyncPermissions.launch(perms)
        }
        multiplePermissionsRequesterHandle = multiPermsRequester
        AndroidSyncPermissions.registerPermissionsRequester(
            requester = multiPermsRequester,
            rationaleChecker = { perm -> shouldShowRequestPermissionRationale(perm) },
        )
        val initialSettings = (application as? YaWaveApplication)?.consumeInitialSettings()
            ?: run {
                PlatformAssetStorage.init(applicationContext)
                createAppSettingsStorage().load()
            }
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val initialDark = when (initialSettings.parsedThemeMode()) {
            ThemeMode.Dark -> true
            ThemeMode.Light -> false
            ThemeMode.System -> systemDark
        }
        val initialWinter = initialSettings.devForceNewYearTheme ?: (isNewYearSeasonNow() && initialSettings.newYearThemeEnabled)
        window.decorView.setBackgroundColor(
            when {
                initialWinter && initialDark -> 0xFF050B14.toInt()
                initialWinter -> 0xFFEEF6FC.toInt()
                initialDark -> AndroidColor.BLACK
                else -> AndroidColor.WHITE
            },
        )
        enableEdgeToEdge(
            statusBarStyle = if (initialDark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            },
            navigationBarStyle = if (initialDark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            },
        )

        handleIncomingIntent(intent)

        setContent {
            App()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun requestHighestRefreshRate() {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return@runCatching
            val targetDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return@runCatching
            val currentMode = targetDisplay.mode
            val bestMode = targetDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
                ?: return@runCatching
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = bestMode.modeId
                preferredRefreshRate = bestMode.refreshRate
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            if (intent?.getBooleanExtra("force_onboarding", false) == true) {
                OnboardingLaunchConfig.forceShowOnboarding = true
            }
            if (intent?.getBooleanExtra("force_update", false) == true) {
                val customVersion = intent.getStringExtra("force_update_version")?.takeIf { it.isNotBlank() }
                if (customVersion != null) {
                    AppUpdateManager.simulateUpdateAvailable(customVersion)
                } else {
                    AppUpdateManager.simulateUpdateAvailable()
                }
            }
        }
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.dataString?.let { DeepLinkBus.emit(it) }
        }
        WidgetActionReceiver.consumePendingColdStartCommand()?.let { command ->
            WidgetCommandBus.emit(command)
        }
    }

    override fun onStart() {
        super.onStart()
        BassMeterBus.uiVisible = true
        if (hasStoppedOnce) {
            PlatformSyncSessionKeeper.dispatchLifecycleEvent(SyncLifecycleEvent.WillEnterForeground)
        }
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            hasStoppedOnce = true
            BassMeterBus.uiVisible = false
            PlatformSyncSessionKeeper.dispatchLifecycleEvent(SyncLifecycleEvent.EnteredBackground)
            PlatformAppIcon.flushPendingApply()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (notificationPermissionRequester === myNotificationRequester) {
            notificationPermissionRequester = null
        }
        myNotificationRequester = null
        settingsNotificationPermissionHandle?.let {
            AndroidNotificationPermissionBridge.unregister(it)
        }
        settingsNotificationPermissionHandle = null
        pendingSettingsNotificationCallback?.invoke(false)
        pendingSettingsNotificationCallback = null
        val cancelPending = !isChangingConfigurations
        localAudioPickerHost?.let {
            AndroidLocalAudioPickerBridge.unregister(it, cancelPending = cancelPending)
        }
        localAudioPickerHost = null
        localNetworkRequesterHandle?.let {
            AndroidSyncPermissions.unregisterLocalNetworkRequester(it, cancelPending = cancelPending)
        }
        localNetworkRequesterHandle = null
        multiplePermissionsRequesterHandle?.let {
            AndroidSyncPermissions.unregisterPermissionsRequester(it, cancelPending = cancelPending)
        }
        multiplePermissionsRequesterHandle = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var notificationPermissionRequested: Boolean = false

        @Volatile
        private var notificationPermissionRequester: (() -> Unit)? = null
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
