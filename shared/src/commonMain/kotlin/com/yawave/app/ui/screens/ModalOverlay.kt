package com.yawave.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import coil3.compose.AsyncImage
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.AppBuildInfo
import com.yawave.app.network.ApiLinks
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.model.Track
import com.yawave.app.sync.protocol.OfflineRoomTransportMode
import com.yawave.app.sync.protocol.effectiveOfflineRoomTransport
import com.yawave.app.sync.ui.OfflineRoomJoinOverlayContent
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.AppUpdateSection
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.MobileTrackMenuSheetContent
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaDivider
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaMobileBottomSheetOverlay
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.components.YandexIdIcons
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.i18n.localizeWaveText
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileTopBarController
import com.yawave.app.ui.shell.LocalWindowControlsHeight
import com.yawave.app.ui.shell.rememberPlatformShare
import com.yawave.app.ui.shell.shareOrCopyLink
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.HotkeyAction
import com.yawave.app.ui.state.HotkeyKeyCatalog
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModalOverlay(
    modal: ActiveModal,
    state: AppUiState,
    store: AppStore,
    onLogout: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null
    if (modal is ActiveModal.TrackMenu && isMobile) {
        MobileTrackMenuModalSheet(
            track = modal.track,
            expanded = state.activeModal is ActiveModal.TrackMenu,
            state = state,
            store = store,
        )
        return
    }
    if (modal is ActiveModal.TrackShareMenu) {
        MobileTrackShareModalSheet(
            track = modal.track,
            expanded = state.activeModal is ActiveModal.TrackShareMenu,
            state = state,
            store = store,
        )
        return
    }
    if (modal is ActiveModal.OfflineRoomJoin && isMobile) {
        MobileOfflineRoomJoinModalSheet(
            expanded = state.activeModal is ActiveModal.OfflineRoomJoin,
            store = store,
        )
        return
    }
    if (modal is ActiveModal.SoundSettings && isMobile) {
        YaMobileBottomSheetOverlay(
            expanded = state.activeModal is ActiveModal.SoundSettings,
            onDismissRequest = store::closeModal,
            backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
            maxHeightFraction = 0.90f,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .padding(bottom = 16.dp),
            ) {
                SoundSettingsModalContent(
                    state = state,
                    store = store,
                    showCloseButton = false,
                )
            }
        }
        return
    }
    if (modal is ActiveModal.ImageViewer) {
        ImageViewerLightbox(
            modal = modal,
            onDismiss = store::closeModal,
        )
        return
    }
    val density = LocalDensity.current
    val isShowing = state.activeModal != null
    val enterOffsetPx = with(density) { 14.dp.toPx() }
    val exitOffsetPx = with(density) { 8.dp.toPx() }
    val cardScale = remember { Animatable(0.93f) }
    val cardOffsetY = remember { Animatable(enterOffsetPx) }

    LaunchedEffect(isShowing) {
        if (isShowing) {
            launch {
                cardScale.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                )
            }
            launch {
                cardOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                )
            }
        } else {
            launch {
                cardScale.animateTo(
                    targetValue = 0.96f,
                    animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
                )
            }
            launch {
                cardOffsetY.animateTo(
                    targetValue = exitOffsetPx,
                    animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
                )
            }
        }
    }

    val isFullscreenSound = modal is ActiveModal.SoundSettings && state.player.fullscreenOpen

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                when {
                    modal is ActiveModal.SoundSettings && !state.player.fullscreenOpen -> Color.Transparent
                    isFullscreenSound -> Color.Black.copy(alpha = 0.42f)
                    else -> colors.backgroundColorPrimaryEnabledOverlay
                },
            )
            .safeDrawingPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = store::closeModal,
            ),
        contentAlignment = when (modal) {
            is ActiveModal.AccountMenu -> Alignment.BottomStart
            is ActiveModal.SoundSettings -> if (state.player.fullscreenOpen) Alignment.BottomCenter else Alignment.BottomEnd
            else -> Alignment.Center
        },
    ) {
        Box(
            modifier = Modifier
                .padding(
                    start = 24.dp,
                    top = maxOf(24.dp, LocalWindowControlsHeight.current),
                    end = 24.dp,
                    bottom = if (modal is ActiveModal.SoundSettings) {
                        if (state.player.fullscreenOpen) 118.dp else 104.dp
                    } else {
                        24.dp
                    },
                )
                .widthIn(
                    max = when (modal) {
                        is ActiveModal.AccountMenu -> 320.dp
                        is ActiveModal.ConfirmLanguageChange -> 420.dp
                        is ActiveModal.SoundSettings -> 460.dp
                        is ActiveModal.Shortcuts, is ActiveModal.About -> 430.dp
                        else -> 520.dp
                    },
                )
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = cardScale.value
                    scaleY = cardScale.value
                    translationY = cardOffsetY.value
                }
                .clip(RoundedCornerShape(16.dp))
                .background(colors.backgroundColorPrimaryEnabledPopover)
                .border(1.dp, colors.outlineColorPrimaryDisabled, RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
        ) {
            when (modal) {
                ActiveModal.AccountMenu -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val accountTitle = state.accountName.ifEmpty { state.accountLogin.ifEmpty { strings.navProfile } }
                            CoverImage(
                                url = state.avatarUrl,
                                size = 44.dp,
                                round = true,
                                requestPx = 100,
                                modifier = if (!state.avatarUrl.isNullOrBlank()) {
                                    Modifier
                                        .clip(CircleShape)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            store.openImageViewer(state.avatarUrl, accountTitle, round = true)
                                        }
                                } else {
                                    Modifier
                                },
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = state.accountName.ifEmpty { strings.navProfile },
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = typo.fontSizeLabelL,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = state.accountLogin,
                                    color = colors.controlsColorPrimaryTextEnabled,
                                    fontSize = typo.fontSizeLabelXs,
                                )
                            }
                        }
                        YaDivider(color = colors.outlineColorPrimaryDisabled)
                        VectorMenuItemRow(strings.listeningHistory, YandexIdIcons.HistoryClock) {
                            store.navigate(AppRoute.History)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    val nextMode = when (state.themeMode) {
                                        com.yawave.app.ui.state.ThemeMode.System -> com.yawave.app.ui.state.ThemeMode.Light
                                        com.yawave.app.ui.state.ThemeMode.Light -> com.yawave.app.ui.state.ThemeMode.Dark
                                        com.yawave.app.ui.state.ThemeMode.Dark -> com.yawave.app.ui.state.ThemeMode.System
                                    }
                                    store.setThemeMode(nextMode)
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val themeIcon = when (state.themeMode) {
                                com.yawave.app.ui.state.ThemeMode.System -> YandexIdIcons.System
                                com.yawave.app.ui.state.ThemeMode.Light -> YandexIdIcons.Sun
                                com.yawave.app.ui.state.ThemeMode.Dark -> YandexIdIcons.Moon
                            }

                            val themeLabel = when (state.themeMode) {
                                com.yawave.app.ui.state.ThemeMode.System -> strings.themeWithMode(com.yawave.app.ui.state.ThemeMode.System)
                                com.yawave.app.ui.state.ThemeMode.Light -> strings.themeWithMode(com.yawave.app.ui.state.ThemeMode.Light)
                                com.yawave.app.ui.state.ThemeMode.Dark -> strings.themeWithMode(com.yawave.app.ui.state.ThemeMode.Dark)
                            }
                            Icon(
                                imageVector = themeIcon,
                                contentDescription = null,
                                tint = colors.controlsColorPrimaryTextEnabled,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = themeLabel,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeLabelM,
                            )
                        }
                        VectorMenuItemRow(strings.settings, YandexIdIcons.SettingsGear) {
                            store.navigate(AppRoute.Settings)
                        }
                        VectorMenuItemRow(strings.hotkeys, YandexIdIcons.Keyboard) {
                            store.openModal(ActiveModal.Shortcuts)
                        }
                        YaDivider(color = colors.outlineColorPrimaryDisabled)
                        VectorMenuItemRow(strings.logout, YandexIdIcons.Logout) {
                            store.closeModal()
                            onLogout()
                        }
                    }
                }

                is ActiveModal.TrackMenu -> {
                    val t = modal.track
                    val liked = t.id in state.likedTrackIds
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CoverImage(url = t.cover, size = 44.dp, cornerRadius = 8.dp, requestPx = 100)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t.title, color = colors.controlsColorPrimaryTextEnabledVariant, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(t.artists, color = colors.controlsColorPrimaryTextEnabled, fontSize = typo.fontSizeLabelXs, maxLines = 1)
                            }
                        }
                        YaDivider(color = colors.outlineColorPrimaryDisabled)
                        MenuItemRow(if (liked) strings.unlike else strings.likesTitle, if (liked) YaIconId.LikedSmall else YaIconId.LikeSmall) {
                            store.toggleLike(t)
                            store.closeModal()
                        }
                        MenuItemRow(strings.playNext, YaIconId.PlayNext) {
                            store.playNextInQueue(t)
                            store.closeModal()
                        }
                        MenuItemRow(strings.addToQueueEnd, YaIconId.PlayLast) {
                            store.appendToQueue(t)
                            store.closeModal()
                        }
                        val firstArtist = t.artistList.firstOrNull()?.id?.takeIf { it.isNotEmpty() }
                        if (firstArtist != null) {
                            MenuItemRow(strings.goToArtist, YaIconId.Artist) {
                                store.navigate(AppRoute.Artist(firstArtist))
                            }
                        }
                        MenuItemRow(strings.aboutTrack, YaIconId.Info) {
                            store.closeModal()
                            store.openTrackInfoPanel(t)
                        }
                        val isDownloaded = t.id in state.downloadedTrackIds
                        val isDownloading = t.id in state.downloadingTrackIds
                        MenuItemRow(
                            label = when {
                                isDownloading -> strings.offlineDownloading
                                isDownloaded -> strings.offlineRemoveTrack
                                else -> strings.offlineDownloadTrack
                            },
                            icon = if (isDownloaded) YaIconId.BucketSmall else YaIconId.DownloadSmall,
                        ) {
                            store.closeModal()
                            if (isDownloaded) {
                                store.removeDownloadedTrack(t.id)
                            } else if (!isDownloading) {
                                store.downloadTrack(t)
                            }
                        }
                    }
                }

                is ActiveModal.TrackAbout -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = strings.aboutTrack,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineXs,
                                fontWeight = FontWeight.Bold,
                            )
                            YaCircleButton(
                                icon = YaIconId.CloseSmall,
                                size = 32.dp,
                                iconSize = 16.dp,
                                contentDescription = strings.close,
                                onClick = store::closeModal,
                            )
                        }
                        Text(modal.track.title, color = colors.controlsColorPrimaryTextEnabledVariant, fontWeight = FontWeight.SemiBold)
                        Text(modal.track.artists, color = colors.controlsColorPrimaryTextEnabled, fontSize = typo.fontSizeLabelS)
                        if (modal.loading) {
                            YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                        } else {
                            if (!modal.info?.shortDescription.isNullOrBlank()) {
                                Text(modal.info.shortDescription, color = colors.controlsColorPrimaryTextEnabledVariant, fontSize = typo.fontSizeLabelM)
                            }
                            modal.credits.forEach { (role, name) ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(role, color = colors.controlsColorPrimaryTextEnabled, fontSize = typo.fontSizeLabelS)
                                    Text(name, color = colors.controlsColorPrimaryTextEnabledVariant, fontSize = typo.fontSizeLabelS)
                                }
                            }
                        }
                    }
                }

                ActiveModal.WaveTune -> {
                    LaunchedEffect(state.isSyncRoomGuest) {
                        if (state.isSyncRoomGuest) store.closeModal()
                    }
                    val waveTuneEnabled = !state.isSyncRoomGuest
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = strings.waveSettingsTitle,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineS,
                                fontWeight = FontWeight.Bold,
                            )
                            YaCircleButton(
                                icon = YaIconId.CloseSmall,
                                size = 32.dp,
                                iconSize = 16.dp,
                                contentDescription = strings.close,
                                onClick = store::closeModal,
                            )
                        }
                        if (state.wave.settingGroups.isEmpty()) {
                            Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
                                YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                            }
                        } else {
                            state.wave.settingGroups.forEach { group ->
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(localizeWaveText(group.name, strings.langCode), color = colors.controlsColorPrimaryTextEnabled, fontSize = typo.fontSizeLabelS, fontWeight = FontWeight.SemiBold)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        group.options.forEach { opt ->
                                            val active = opt.seed in state.wave.selectedSettings
                                            val chipInteraction = remember { MutableInteractionSource() }
                                            val chipHovered by chipInteraction.collectIsHoveredAsState()
                                            val chipBg = when {
                                                active && chipHovered && waveTuneEnabled -> colors.controlsColorPrimaryDefaultHovered
                                                active -> colors.controlsColorPrimaryDefaultEnabled
                                                chipHovered && waveTuneEnabled -> colors.controlsColorSecondaryDefaultHovered
                                                else -> colors.controlsColorSecondaryDefaultEnabled
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(100.dp))
                                                    .background(chipBg)
                                                    .hoverable(chipInteraction, enabled = waveTuneEnabled)
                                                    .then(if (waveTuneEnabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                                                    .clickable(
                                                        enabled = waveTuneEnabled,
                                                        interactionSource = chipInteraction,
                                                        indication = null,
                                                    ) { store.toggleWaveSetting(opt.seed) }
                                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                            ) {
                                                Text(
                                                    text = localizeWaveText(opt.name, strings.langCode),
                                                    color = if (active) colors.controlsColorPrimaryOnDefaultEnabled else colors.controlsColorPrimaryTextEnabledVariant,
                                                    fontSize = typo.fontSizeLabelS,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            YaPillButton(
                                text = strings.apply,
                                primary = true,
                                enabled = waveTuneEnabled,
                                onClick = {
                                    if (waveTuneEnabled) {
                                        store.closeModal()
                                        store.playWave()
                                    }
                                },
                            )
                            YaPillButton(
                                text = strings.reset,
                                enabled = waveTuneEnabled,
                                onClick = {
                                    if (waveTuneEnabled) {
                                        store.clearWaveSettings()
                                    }
                                },
                            )
                        }
                    }
                }

                ActiveModal.SoundSettings -> {
                    SoundSettingsModalContent(
                        state = state,
                        store = store,
                        showCloseButton = true,
                    )
                }

                ActiveModal.Shortcuts -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = strings.hotkeys,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineXs,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                YaPillButton(
                                    text = strings.reset,
                                    onClick = store::resetHotkeys,
                                    height = 32.dp,
                                    horizontalPadding = 12.dp,
                                )
                                YaCircleButton(
                                    icon = YaIconId.CloseSmall,
                                    onClick = store::closeModal,
                                    size = 32.dp,
                                    iconSize = 18.dp,
                                    contentDescription = strings.close,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        HotkeyAction.entries.forEach { action ->
                            val slots = state.hotkeys[action] ?: action.defaultKeys.map { it }
                            ShortcutRow(
                                keys = slots.map { HotkeyKeyCatalog.labelForName(it) },
                                desc = strings.hotkeyLabel(action),
                                waitingSlot = if (state.capturingHotkey?.first == action) {
                                    state.capturingHotkey.second
                                } else {
                                    null
                                },
                                onSlotClick = { slot -> store.startHotkeyCapture(action, slot) },
                            )
                        }
                    }
                }

                ActiveModal.About -> {
                    val uriHandler = LocalUriHandler.current
                    val langParam = if (state.lang == "en") "en" else "ru"
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = strings.aboutApp,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineXs,
                                fontWeight = FontWeight.Bold,
                            )
                            YaCircleButton(
                                icon = YaIconId.CloseSmall,
                                onClick = store::closeModal,
                                size = 32.dp,
                                iconSize = 18.dp,
                                contentDescription = strings.close,
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            fun openExternalUrl(url: String) {
                                try {
                                    uriHandler.openUri(url)
                                } catch (_: Throwable) {
                                }
                            }
                            AboutLinkRow(
                                text = strings.aboutCopyrightHolders,
                                onClick = { openExternalUrl("https://yandex.ru/support/music/performers-and-copyright-holders.html?lang=$langParam") },
                            )
                            AboutLinkRow(
                                text = strings.aboutUserAgreement,
                                onClick = { openExternalUrl("https://yandex.ru/legal/music_mobile_agreement?lang=$langParam") },
                            )
                            AboutLinkRow(
                                text = strings.aboutRecommendationRules,
                                onClick = { openExternalUrl("https://music.yandex.ru/legal/recommendations/ru/#music") },
                            )
                            AboutLinkRow(
                                text = strings.aboutHelp,
                                onClick = { openExternalUrl("https://yandex.ru/support/music/index.html?lang=$langParam") },
                            )
                        }
                        YaDivider(color = colors.outlineColorPrimaryDisabled)
                        Text(
                            text = strings.aboutDisclaimer,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = typo.fontSizeLabelXs,
                            fontWeight = FontWeight.Medium,
                        )
                        YaDivider(color = colors.outlineColorPrimaryDisabled)
                        AppUpdateSection(client = store.api.client)
                        YaDivider(color = colors.outlineColorPrimaryDisabled)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "YaWave",
                                    color = colors.controlsColorPrimaryTextEnabledVariant,
                                    fontSize = typo.fontSizeLabelM,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "v${AppBuildInfo.VERSION_NAME}",
                                    color = colors.controlsColorPrimaryTextEnabled,
                                    fontSize = typo.fontSizeLabelS,
                                )
                            }
                            Text(
                                text = strings.unofficialClient,
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = typo.fontSizeLabelXs,
                            )
                        }
                    }
                }

                ActiveModal.CreatePlaylist -> {
                    var title by remember { mutableStateOf("") }
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            text = strings.newPlaylist,
                            fontFamily = typo.headlineFontFamily,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeHeadlineXs,
                            fontWeight = FontWeight.Bold,
                        )
                        YaTextField(
                            value = title,
                            onValueChange = { title = it },
                            placeholder = strings.playlistTitlePlaceholder,
                            leadingIcon = null,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            YaPillButton(text = strings.cancel, onClick = store::closeModal)
                            YaPillButton(
                                text = strings.create,
                                primary = true,
                                enabled = title.isNotBlank(),
                                onClick = { store.createNewPlaylist(title) },
                            )
                        }
                    }
                }

                is ActiveModal.EditPlaylist -> {
                    var title by remember(modal.playlist.kind) { mutableStateOf(modal.playlist.title) }
                    var desc by remember(modal.playlist.kind) { mutableStateOf(modal.playlist.description) }
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = strings.editPlaylist,
                            fontFamily = typo.headlineFontFamily,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeHeadlineXs,
                            fontWeight = FontWeight.Bold,
                        )
                        YaTextField(value = title, onValueChange = { title = it }, placeholder = strings.playlistTitleLabel, leadingIcon = null)
                        YaTextField(value = desc, onValueChange = { desc = it }, placeholder = strings.playlistDescriptionLabel, leadingIcon = null)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            YaPillButton(
                                text = strings.delete,
                                destructive = true,
                                onClick = { store.deleteUserPlaylist(modal.playlist.uid, modal.playlist.kind) },
                            )
                            Spacer(Modifier.weight(1f))
                            YaPillButton(text = strings.cancel, onClick = store::closeModal)
                            YaPillButton(
                                text = strings.save,
                                primary = true,
                                enabled = title.isNotBlank(),
                                onClick = { store.editPlaylist(modal.playlist.uid, modal.playlist.kind, title, desc) },
                            )
                        }
                    }
                }
                is ActiveModal.ConfirmLanguageChange -> {
                    val targetLangLabel = if (modal.targetLang.equals("en", ignoreCase = true)) {
                        strings.languageEnglish
                    } else {
                        strings.languageRussian
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = strings.languageChangeTitle,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = typo.fontSizeHeadlineXs,
                                fontWeight = FontWeight.Bold,
                            )
                            YaCircleButton(
                                icon = YaIconId.CloseSmall,
                                size = 32.dp,
                                iconSize = 16.dp,
                                contentDescription = strings.close,
                                onClick = store::closeModal,
                            )
                        }

                        Text(
                            text = strings.languageChangeMessage(targetLangLabel),
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = typo.fontSizeLabelM,
                            lineHeight = typo.fontLineHeightLabelM,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        ) {
                            YaPillButton(
                                text = strings.cancel,
                                primary = false,
                                onClick = store::closeModal,
                            )
                            YaPillButton(
                                text = strings.confirm,
                                primary = true,
                                onClick = { store.confirmLangChange(modal.targetLang) },
                            )
                        }
                    }
                }
                is ActiveModal.TrackShareMenu -> Unit
                is ActiveModal.ImageViewer -> Unit
                ActiveModal.OfflineRoomJoin -> {
                    val dismissJoin = {
                        if (store.state.value.activeModal is ActiveModal.OfflineRoomJoin) {
                            store.closeModal()
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 580.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = strings.offlineRoomJoinOverlayTitle,
                                fontFamily = typo.headlineFontFamily,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            YaCircleButton(
                                icon = YaIconId.CloseSmall,
                                onClick = dismissJoin,
                                size = 32.dp,
                                iconSize = 16.dp,
                                contentDescription = strings.close,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            OfflineRoomJoinOverlayContent(
                                store = store,
                                onDismiss = dismissJoin,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VectorMenuItemRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) colors.surfaceColorPrimaryEnabledList else Color.Transparent)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.controlsColorPrimaryTextEnabled,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = YaWaveTheme.typography.fontSizeLabelM,
        )
    }
}

@Composable
private fun SoundSettingsModalContent(
    state: AppUiState,
    store: AppStore,
    showCloseButton: Boolean,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings.soundSettings,
                fontFamily = typo.headlineFontFamily,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeHeadlineS,
                fontWeight = FontWeight.Bold,
            )
            if (showCloseButton) {
                YaCircleButton(
                    icon = YaIconId.CloseSmall,
                    size = 32.dp,
                    iconSize = 16.dp,
                    contentDescription = strings.close,
                    onClick = store::closeModal,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        if (state.hasPlus) {
            QualityOptionRow(
                title = strings.qualitySuperb,
                subtitle = strings.qualitySuperbDesc,
                selected = state.audioQuality == 0,
                onClick = { store.setQuality(0) },
            )
        }
        QualityOptionRow(
            title = strings.qualityOptimal,
            subtitle = strings.qualityOptimalDesc,
            selected = state.audioQuality == 1,
            onClick = { store.setQuality(1) },
        )
        QualityOptionRow(
            title = strings.qualityEconomy,
            subtitle = strings.qualityEconomyDesc,
            selected = state.audioQuality == 2,
            onClick = { store.setQuality(2) },
        )
        Spacer(Modifier.height(4.dp))
        EqualizerControls(eq = state.eq, store = store)
    }
}

@Composable
private fun MobileTrackMenuModalSheet(
    track: Track,
    expanded: Boolean,
    state: AppUiState,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val platformShare = rememberPlatformShare()
    val menuCallbacks = LocalTrackMenuCallbacks.current
    val ownPlaylists = menuCallbacks?.ownPlaylists ?: remember(state.userPlaylists, state.collection.data, state.uid) {
        (state.userPlaylists + state.collection.data?.playlistTabs.orEmpty().flatMap { it.second })
            .filter { it.uid == state.uid && it.kind != "3" }
            .distinctBy { it.kind }
    }
    val liked = track.id in (menuCallbacks?.likedTrackIds ?: state.likedTrackIds)
    val disliked = track.id in (menuCallbacks?.dislikedTrackIds ?: state.dislikedTrackIds)
    val isCurrent = (menuCallbacks?.currentTrackId ?: state.player.currentTrack?.id) == track.id
    val dismissTrackMenu = {
        if (store.state.value.activeModal is ActiveModal.TrackMenu) {
            store.closeModal()
        }
    }

    YaMobileBottomSheetOverlay(
        expanded = expanded,
        onDismissRequest = dismissTrackMenu,
        backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
        maxHeightFraction = 0.90f,
    ) {
        MobileTrackMenuSheetContent(
            track = track,
            expanded = expanded,
            liked = liked,
            disliked = disliked,
            isCurrent = isCurrent,
            ownPlaylists = ownPlaylists,
            onDismiss = dismissTrackMenu,
            onToggleLike = { (menuCallbacks?.onToggleLike ?: store::toggleLike)(track) },
            onToggleDislike = { (menuCallbacks?.onToggleDislike ?: store::toggleDislike)(track) },
            onStartWave = { (menuCallbacks?.onStartTrackWave ?: store::startTrackWave)(track) },
            onPlayNext = { (menuCallbacks?.onPlayNext ?: store::playNextInQueue)(track) },
            onAppendToQueue = { (menuCallbacks?.onAppendToQueue ?: store::appendToQueue)(track) },
            onOpenQueue = if (isCurrent) {
                { menuCallbacks?.onOpenQueue?.invoke() ?: store.toggleSidePanel(PlayerSidePanel.Queue) }
            } else {
                null
            },
            onOpenLyrics = if (isCurrent) {
                { menuCallbacks?.onOpenLyrics?.invoke() ?: store.toggleSidePanel(PlayerSidePanel.Lyrics) }
            } else {
                null
            },
            onAddToPlaylist = { pl -> (menuCallbacks?.onAddToPlaylist ?: store::addTrackToPlaylist)(track, pl) },
            onCreatePlaylist = { menuCallbacks?.onCreatePlaylist?.invoke() ?: store.openModal(ActiveModal.CreatePlaylist) },
            onShare = {
                val shareAction = menuCallbacks?.onShareTrack
                if (shareAction != null) {
                    shareAction(track)
                } else {
                    val link = ApiLinks.trackLink(track)
                    shareOrCopyLink(
                        url = link,
                        title = track.title,
                        useSystemShare = com.yawave.app.getPlatform().isMobile,
                        platformShare = platformShare,
                        copyToClipboard = { clipboard.setText(AnnotatedString(it)) },
                        showCopiedToast = { store.showToast(strings.linkCopied) },
                    )
                }
            },
            onOpenAlbum = if (!track.albumId.isNullOrBlank()) {
                {
                    val target = ApiTarget.album(track.albumId)
                    if (menuCallbacks != null) {
                        menuCallbacks.onOpenAlbum(target, track.albumTitle)
                    } else {
                        store.openTarget(target, track.albumTitle)
                    }
                }
            } else {
                null
            },
            onOpenArtist = { artistId ->
                if (menuCallbacks != null) {
                    menuCallbacks.onOpenArtist(artistId)
                } else {
                    store.navigate(AppRoute.Artist(artistId))
                }
            },
            onOpenTrackAbout = { (menuCallbacks?.onOpenTrackAbout ?: store::openTrackInfoPanel)(track) },
            isDownloaded = track.id in (menuCallbacks?.downloadedTrackIds ?: state.downloadedTrackIds),
            isDownloading = track.id in (menuCallbacks?.downloadingTrackIds ?: state.downloadingTrackIds),
            onDownloadTrack = { (menuCallbacks?.onDownloadTrack ?: store::downloadTrack)(track) },
            onRemoveDownloadedTrack = {
                if (menuCallbacks != null) {
                    menuCallbacks.onRemoveDownloadedTrack(track)
                } else {
                    store.removeDownloadedTrack(track.id)
                }
            },
            onReplaceTrackAudio = { (menuCallbacks?.onReplaceTrackAudio ?: store::replaceTrackAudio)(track) },
            onRemoveLocalAudio = { (menuCallbacks?.onRemoveLocalAudio ?: store::removeLocalTrackAudio)(track) },
        )
    }
}

@Composable
internal fun MobileOfflineRoomJoinModalSheet(
    expanded: Boolean,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val dismissJoin = {
        if (store.state.value.activeModal is ActiveModal.OfflineRoomJoin) {
            store.closeModal()
        }
    }

    YaMobileBottomSheetOverlay(
        expanded = expanded,
        onDismissRequest = dismissJoin,
        backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
        maxHeightFraction = 0.85f,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.offlineRoomJoinOverlayTitle,
                    fontFamily = typo.headlineFontFamily,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                YaCircleButton(
                    icon = YaIconId.CloseSmall,
                    onClick = dismissJoin,
                    size = 32.dp,
                    iconSize = 16.dp,
                    contentDescription = strings.close,
                )
            }
            YaDivider(color = colors.outlineColorPrimaryDisabled)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                OfflineRoomJoinOverlayContent(
                    store = store,
                    onDismiss = dismissJoin,
                )
            }
        }
    }
}

@Composable
internal fun MobileTrackShareModalSheet(
    track: Track,
    expanded: Boolean,
    state: AppUiState,
    store: AppStore,
    isMobilePlatform: Boolean = remember { com.yawave.app.getPlatform().isMobile },
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val platformShare = rememberPlatformShare()
    val dismissShareMenu = {
        if (store.state.value.activeModal is ActiveModal.TrackShareMenu) {
            store.closeModal()
        }
    }
    val artistText = track.artists.ifBlank { track.artistList.joinToString(", ") { it.name } }
    val effectiveTransport = effectiveOfflineRoomTransport(
        mode = state.offlineRoomTransportMode,
        isMobile = isMobilePlatform,
    )
    val offlineRoomSubtitle = when (effectiveTransport) {
        OfflineRoomTransportMode.BLE -> strings.shareOfflineRoomSubtitleBle
        OfflineRoomTransportMode.REMOTE -> strings.shareOfflineRoomSubtitleRemote
        OfflineRoomTransportMode.WIFI -> strings.shareOfflineRoomSubtitleWifi
    }

    YaMobileBottomSheetOverlay(
        expanded = expanded,
        onDismissRequest = dismissShareMenu,
        backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
        maxHeightFraction = 0.72f,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(
                    url = track.cover,
                    size = 52.dp,
                    cornerRadius = 10.dp,
                    requestPx = 180,
                )
                Spacer(Modifier.width(14.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = track.title,
                        fontFamily = typo.headlineFontFamily,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (artistText.isNotBlank()) {
                        Text(
                            text = artistText,
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            YaDivider(color = colors.outlineColorPrimaryDisabled)

            TrackShareOptionRow(
                icon = YaIconId.Users,
                title = strings.shareOfflineRoomTitle,
                subtitle = offlineRoomSubtitle,
                accented = true,
                onClick = { store.startOfflineRoomFromShare(track) },
            )

            TrackShareOptionRow(
                icon = YaIconId.Share,
                title = strings.shareLinkOptionTitle,
                subtitle = strings.shareLinkOptionSubtitle,
                accented = false,
                onClick = {
                    dismissShareMenu()
                    shareOrCopyLink(
                        url = ApiLinks.trackLink(track),
                        title = track.title,
                        useSystemShare = isMobilePlatform,
                        platformShare = platformShare,
                        copyToClipboard = { clipboard.setText(AnnotatedString(it)) },
                        showCopiedToast = { store.showToast(strings.linkCopied) },
                    )
                },
            )
        }
    }
}

@Composable
private fun TrackShareOptionRow(
    icon: YaIconId,
    title: String,
    subtitle: String,
    accented: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val badgeBg = colors.controlsColorSecondaryDefaultEnabled
    val iconTint = if (accented) {
        colors.controlsColorPrimaryDefaultEnabled
    } else {
        colors.controlsColorPrimaryTextEnabledVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.controlsColorSecondaryCardEnabled)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            YaIcon(
                icon = icon,
                size = 20.dp,
                tint = iconTint,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        YaIcon(
            icon = YaIconId.ArrowRightSmall,
            size = 16.dp,
            tint = colors.controlsColorPrimaryTextEnabled,
        )
    }
}

@Composable
private fun MenuItemRow(
    label: String,
    icon: YaIconId,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) colors.surfaceColorPrimaryEnabledList else Color.Transparent)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YaIcon(icon = icon, size = 18.dp, tint = colors.controlsColorPrimaryTextEnabled)
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = YaWaveTheme.typography.fontSizeLabelM,
        )
    }
}

@Composable
private fun AboutLinkRow(
    text: String,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Text(
        text = text,
        color = if (hovered) colors.controlsColorPrimaryTextHovered else colors.controlsColorPrimaryTextEnabledVariant,
        fontSize = typo.fontSizeLabelL,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
    )
}

@Composable
private fun ShortcutRow(
    keys: List<String>,
    desc: String,
    waitingSlot: Int? = null,
    onSlotClick: (Int) -> Unit = {},
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().height(24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = desc,
            modifier = Modifier.weight(1f).padding(end = 16.dp),
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            keys.forEachIndexed { idx, key ->
                if (idx > 0) {
                    Text(
                        text = strings.orWord,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = 13.sp,
                    )
                }
                val waiting = waitingSlot == idx
                val interaction = remember(idx) { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()

                val bgColor = when {
                    waiting || hovered -> colors.controlsColorSecondaryDefaultHovered
                    else -> colors.controlsColorSecondaryDefaultEnabled
                }
                val borderColor = when {
                    waiting -> colors.controlsColorPrimaryDefaultEnabled
                    hovered -> colors.controlsColorPrimaryTextEnabledVariant
                    else -> colors.outlineColorPrimaryDisabled
                }
                Box(
                    modifier = Modifier
                        .height(24.dp)
                        .widthIn(min = 32.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(bgColor)
                        .border(1.dp, borderColor, RoundedCornerShape(4.dp))
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSlotClick(idx) },
                        )
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (waiting) "…" else key,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

private fun resolveViewerImageUrl(raw: String): String {
    val trimmed = raw.trim()
    // Yandex ID avatars only support named presets; islands-200 is the max documented size (200x200).
    if (trimmed.contains("/get-yapic/") && !trimmed.contains("%%")) {
        return trimmed.replace(Regex("/islands-[^/?#]+"), "/islands-200")
    }
    return resolveCoverUrl(trimmed, requestPx = 1000) ?: trimmed
}

@Composable
private fun ImageViewerLightbox(
    modal: ActiveModal.ImageViewer,
    onDismiss: () -> Unit,
) {
    val resolvedUrls = remember(modal.urls) { modal.urls.map(::resolveViewerImageUrl) }
    if (resolvedUrls.isEmpty()) return

    val isMulti = resolvedUrls.size > 1
    val safeInitialIndex = modal.initialIndex.coerceIn(0, resolvedUrls.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitialIndex, pageCount = { resolvedUrls.size })
    val coroutineScope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }

    val enterAlpha = remember { Animatable(0f) }
    val enterScale = remember { Animatable(0.90f) }
    var zoom by remember(modal.urls, modal.initialIndex) { mutableStateOf(1f) }
    var pan by remember(modal.urls, modal.initialIndex) { mutableStateOf(Offset.Zero) }
    var imageSize by remember(modal.urls, modal.initialIndex) { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(modal.urls, modal.initialIndex) {
        launch {
            enterAlpha.animateTo(1f, animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing))
        }
        launch {
            enterScale.animateTo(1f, animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing))
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(pagerState.currentPage) {
        zoom = 1f
        pan = Offset.Zero
        imageSize = IntSize.Zero
    }

    val handleDoubleTap = {
        if (zoom > 1.05f) {
            zoom = 1f
            pan = Offset.Zero
        } else {
            zoom = 2.2f
            pan = Offset.Zero
        }
    }

    val handleTransform: (Offset, Float) -> Unit = { panChange, zoomChange ->
        val nextZoom = (zoom * zoomChange).coerceIn(1f, 3.5f)
        if (nextZoom <= 1.01f) {
            zoom = 1f
            pan = Offset.Zero
        } else {
            val maxX = (imageSize.width * (nextZoom - 1f)) / 2f
            val maxY = (imageSize.height * (nextZoom - 1f)) / 2f
            zoom = nextZoom
            pan = Offset(
                x = (pan.x + panChange.x).coerceIn(-maxX, maxX),
                y = (pan.y + panChange.y).coerceIn(-maxY, maxY),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = enterAlpha.value }
            .background(Color.Black.copy(alpha = 0.88f))
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (!isMulti || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || event.isShiftPressed) {
                    return@onPreviewKeyEvent false
                }
                when (event.key) {
                    Key.DirectionLeft -> {
                        if (pagerState.currentPage > 0) {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                            }
                        }
                        true
                    }
                    Key.DirectionRight -> {
                        if (pagerState.currentPage < resolvedUrls.lastIndex) {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (zoom <= 1.01f) {
                    onDismiss()
                }
            },
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(vertical = 48.dp),
            contentAlignment = Alignment.Center,
        ) {
            val hasTitle = !modal.title.isNullOrBlank()
            val footerReserved = (if (hasTitle) 52.dp else 0.dp) + (if (isMulti) 48.dp else 0.dp)
            val maxImageW = minOf((maxWidth - 48.dp).coerceAtLeast(120.dp), 680.dp)
            val maxImageH = (maxHeight - footerReserved).coerceAtLeast(120.dp)

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (isMulti) {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = zoom <= 1.01f,
                        modifier = Modifier.fillMaxWidth(),
                    ) { pageIndex ->
                        val isActivePage = pageIndex == pagerState.currentPage
                        val imageSizing = if (modal.round && pageIndex == 0) {
                            Modifier.size(minOf(maxImageW, maxImageH, 360.dp))
                        } else {
                            Modifier.sizeIn(maxWidth = maxImageW, maxHeight = maxImageH)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            ImageViewerImage(
                                url = resolvedUrls[pageIndex],
                                contentDescription = modal.title,
                                imageSizing = imageSizing,
                                enterScale = enterScale.value,
                                zoom = if (isActivePage) zoom else 1f,
                                pan = if (isActivePage) pan else Offset.Zero,
                                isActivePage = isActivePage,
                                isMulti = true,
                                isZoomed = zoom > 1.01f,
                                onSizeChanged = { if (isActivePage) imageSize = it },
                                onDoubleTap = handleDoubleTap,
                                onTransform = handleTransform,
                            )
                        }
                    }
                } else {
                    val imageSizing = if (modal.round) {
                        Modifier.size(minOf(maxImageW, maxImageH, 360.dp))
                    } else {
                        Modifier.sizeIn(maxWidth = maxImageW, maxHeight = maxImageH)
                    }
                    ImageViewerImage(
                        url = resolvedUrls[0],
                        contentDescription = modal.title,
                        imageSizing = imageSizing,
                        enterScale = enterScale.value,
                        zoom = zoom,
                        pan = pan,
                        isActivePage = true,
                        isMulti = false,
                        isZoomed = zoom > 1.01f,
                        onSizeChanged = { imageSize = it },
                        onDoubleTap = handleDoubleTap,
                        onTransform = handleTransform,
                    )
                }

                if (hasTitle) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = modal.title.orEmpty(),
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = 24.dp)
                            .widthIn(max = maxImageW),
                    )
                }

                if (isMulti) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${pagerState.currentPage + 1} / ${resolvedUrls.size}",
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (resolvedUrls.size <= 12) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                repeat(resolvedUrls.size) { index ->
                                    val selected = index == pagerState.currentPage
                                    Box(
                                        modifier = Modifier
                                            .size(if (selected) 7.dp else 6.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (selected) Color.White
                                                else Color.White.copy(alpha = 0.35f),
                                            )
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable {
                                                coroutineScope.launch {
                                                    pagerState.animateScrollToPage(index)
                                                }
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isMulti) {
            if (pagerState.currentPage > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .safeDrawingPadding()
                        .padding(start = 16.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.ArrowLeft,
                        size = 20.dp,
                        tint = Color.White,
                    )
                }
            }
            if (pagerState.currentPage < resolvedUrls.lastIndex) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .safeDrawingPadding()
                        .padding(end = 16.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.ArrowRight,
                        size = 20.dp,
                        tint = Color.White,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .safeDrawingPadding()
                .padding(
                    top = maxOf(16.dp, LocalWindowControlsHeight.current + 8.dp),
                    end = 16.dp,
                )
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            YaIcon(
                icon = YaIconId.CloseSmall,
                size = 20.dp,
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun ImageViewerImage(
    url: String,
    contentDescription: String?,
    imageSizing: Modifier,
    enterScale: Float,
    zoom: Float,
    pan: Offset,
    isActivePage: Boolean,
    isMulti: Boolean,
    isZoomed: Boolean,
    onSizeChanged: (IntSize) -> Unit,
    onDoubleTap: () -> Unit,
    onTransform: (panChange: Offset, zoomChange: Float) -> Unit,
) {
    val currentIsZoomed by rememberUpdatedState(isZoomed)
    val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
    val currentOnTransform by rememberUpdatedState(onTransform)

    AsyncImage(
        model = url,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        filterQuality = FilterQuality.High,
        modifier = imageSizing
            .onSizeChanged(onSizeChanged)
            .graphicsLayer {
                val combinedScale = enterScale * zoom
                scaleX = combinedScale
                scaleY = combinedScale
                translationX = pan.x
                translationY = pan.y
            }
            .clip(RoundedCornerShape(16.dp))
            .pointerInput(url, isActivePage) {
                detectTapGestures(
                    onTap = {},
                    onDoubleTap = {
                        if (isActivePage) currentOnDoubleTap()
                    },
                )
            }
            .pointerInput(url, isActivePage, isMulti) {
                if (!isActivePage) return@pointerInput
                if (!isMulti) {
                    detectTransformGestures { _, panChange, zoomChange, _ ->
                        currentOnTransform(panChange, zoomChange)
                    }
                } else {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.size >= 2 || currentIsZoomed) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (zoomChange != 1f || panChange != Offset.Zero) {
                                    currentOnTransform(panChange, zoomChange)
                                }
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
            },
    )
}
