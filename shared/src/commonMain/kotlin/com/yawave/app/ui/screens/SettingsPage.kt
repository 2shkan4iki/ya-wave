package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import com.yawave.app.ui.i18n.LocalStrings
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.yawave.app.ui.components.YaDivider
import com.yawave.app.ui.components.YaSpinner
import com.yawave.app.ui.components.YaSwitch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.yawave.app.audio.AudioEq
import com.yawave.app.audio.AudioEqSettings
import com.yawave.app.network.ApiTarget
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaIconButton
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.components.YandexIdIcons
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppRoute
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.HotkeyAction
import com.yawave.app.ui.state.HotkeyKeyCatalog
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun SettingsPage(
    state: AppUiState,
    store: AppStore,
    narrow: Boolean,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography

    val qualityLabel = when (state.audioQuality) {
        0 -> strings.qualitySuperb
        1 -> strings.qualityOptimal
        else -> strings.qualityEconomy
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 40.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!narrow && state.canBack) {
                YaCircleButton(
                    icon = YaIconId.ArrowLeftSmall,
                    onClick = store::back,
                    size = 32.dp,
                    iconSize = 16.dp,
                    contentDescription = strings.back,
                )
            }
            Text(
                text = strings.settings,
                fontFamily = typo.headlineFontFamily,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeHeadlineXl,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(if (narrow) 28.dp else 56.dp))

        Column(
            modifier = Modifier
                .widthIn(max = 482.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(36.dp),
        ) {
            SettingItemRow(
                title = strings.settingsClearCache,
                onClick = store::clearCache,
            )

            SettingItemRow(
                title = strings.hotkeys,
                onClick = { store.openModal(ActiveModal.Shortcuts) },
            )

            SettingSectionGroup(title = strings.settingsSidebarSections) {
                SettingItemRow(
                    title = strings.navTrends,
                    toggle = true,
                    checked = !state.hideNavTrends,
                    onClick = { store.setHideNavTrends(!state.hideNavTrends) },
                )
                SettingItemRow(
                    title = strings.navConcerts,
                    toggle = true,
                    checked = !state.hideNavConcerts,
                    onClick = { store.setHideNavConcerts(!state.hideNavConcerts) },
                )
                SettingItemRow(
                    title = strings.navNonMusic,
                    toggle = true,
                    checked = !state.hideNavNonMusic,
                    onClick = { store.setHideNavNonMusic(!state.hideNavNonMusic) },
                )
            }

            SettingItemRow(
                title = strings.equalizer,
                description = if (state.eq.enabled) strings.enabledLabel else strings.disabledLabel,
                onClick = { store.openModal(ActiveModal.SoundSettings) },
            )

            SettingItemRow(
                title = strings.audioQuality,
                description = qualityLabel,
                onClick = { store.openModal(ActiveModal.SoundSettings) },
            )

            SettingChipRow(
                title = strings.settingsInterfaceLanguage,
                options = listOf("Русский", "English"),
                selectedIndex = if (state.lang == "en") 1 else 0,
                onSelect = { idx -> store.requestLangChange(if (idx == 1) "en" else "ru") },
            )

            SettingItemRow(
                title = strings.settingsWaveMotion,
                description = strings.settingsWaveMotionDesc,
                toggle = true,
                checked = state.waveMotion,
                onClick = { store.setWaveMotion(!state.waveMotion) },
            )

            SettingItemRow(
                title = strings.settingsLogVolume,
                description = strings.settingsLogVolumeDesc,
                toggle = true,
                checked = state.logVolume,
                onClick = { store.setLogVolume(!state.logVolume) },
            )

            SettingItemRow(
                title = strings.settingsNormalizeVolume,
                description = strings.settingsNormalizeVolumeDesc,
                toggle = true,
                checked = state.normalizeVolume,
                onClick = { store.setNormalizeVolume(!state.normalizeVolume) },
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingItemRow(
                    title = strings.settingsCrossfade,
                    description = strings.settingsCrossfadeDesc,
                    toggle = true,
                    checked = state.crossfade,
                    onClick = { store.setCrossfade(!state.crossfade) },
                )
                if (state.crossfade) {
                    CrossfadeSecondsSlider(
                        value = state.crossfadeSecs,
                        onValueChange = store::setCrossfadeSecs,
                    )
                }
            }

            SettingItemRow(
                title = strings.settingsAddToEnd,
                toggle = true,
                checked = state.addToEnd,
                onClick = { store.setAddToEnd(!state.addToEnd) },
            )

            SettingItemRow(
                title = strings.settingsAllowExplicit,
                description = strings.settingsAllowExplicitDesc,
                toggle = true,
                checked = state.allowExplicit,
                onClick = { store.setAllowExplicit(!state.allowExplicit) },
            )

            SettingItemRow(
                title = strings.settingsLessAi,
                description = strings.settingsLessAiDesc,
                toggle = true,
                checked = state.lessAi,
                onClick = { store.setLessAi(!state.lessAi) },
            )

            SettingItemRow(
                title = strings.settingsAutostart,
                description = strings.settingsAutostartDesc,
                toggle = true,
                checked = state.autostart,
                onClick = { store.setAutostart(!state.autostart) },
            )

            SettingItemRow(
                title = strings.logout,
                description = state.accountLogin.ifEmpty { state.accountName },
                onClick = onLogout,
            )

            SettingItemRow(
                title = strings.aboutApp,
                description = strings.aboutClientBanner,
                onClick = { store.openModal(ActiveModal.About) },
            )
        }
    }
}

@Composable
private fun SettingSectionGroup(
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = YaWaveTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = title,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
        )
        content()
    }
}

@Composable
private fun SettingItemRow(
    title: String,
    description: String = "",
    toggle: Boolean = false,
    checked: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = if (hovered && !toggle) colors.controlsColorPrimaryTextHovered else colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            if (description.isNotEmpty()) {
                Text(
                    text = description,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (toggle) {
            YaSwitch(
                checked = checked,
                onCheckedChange = { onClick() },
            )
        } else {
            YaIcon(
                icon = YaIconId.ArrowRight,
                size = 24.dp,
                tint = if (hovered) colors.controlsColorPrimaryTextEnabledVariant else colors.controlsColorPrimaryTextEnabled,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingChipRow(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = YaWaveTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()

                val bg = when {
                    selected -> colors.controlsColorPrimaryDefaultEnabled
                    hovered -> colors.controlsColorSecondaryDefaultHovered
                    else -> colors.controlsColorSecondaryDefaultEnabled
                }
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(bg)
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onSelect(idx) },
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (selected) colors.controlsColorPrimaryOnDefaultEnabled else colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CrossfadeSecondsSlider(
    value: Int,
    onValueChange: (Int) -> Unit,
    minValue: Int = 1,
    maxValue: Int = 10,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val density = LocalDensity.current
    val thumbSizeDp = 16.dp
    val thumbPx = with(density) { thumbSizeDp.toPx() }
    val clamped = value.coerceIn(minValue, maxValue)
    val fraction = if (maxValue > minValue) {
        (clamped - minValue).toFloat() / (maxValue - minValue).toFloat()
    } else {
        0f
    }
    val currentValue by rememberUpdatedState(clamped)
    val currentOnChange by rememberUpdatedState(onValueChange)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .height(24.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val trackWidthPx = with(density) { maxWidth.toPx() }
            val usablePx = (trackWidthPx - thumbPx).coerceAtLeast(1f)
            val currentUsablePx by rememberUpdatedState(usablePx)

            fun pickFromX(xPx: Float) {
                val frac = ((xPx - thumbPx / 2f) / currentUsablePx).coerceIn(0f, 1f)
                val picked = (minValue + frac * (maxValue - minValue)).roundToInt().coerceIn(minValue, maxValue)
                if (picked != currentValue) {
                    currentOnChange(picked)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerHoverIcon(PointerIcon.Hand)
                    .pointerInput(minValue, maxValue) {
                        detectTapGestures { offset -> pickFromX(offset.x) }
                    }
                    .pointerInput(minValue, maxValue) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset -> pickFromX(offset.x) },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                pickFromX(change.position.x)
                            },
                        )
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = thumbSizeDp / 2)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.controlsColorPrimaryDefaultDisabled),
                )
                val fillDp = with(density) { (usablePx * fraction).toDp() }
                val thumbX = (usablePx * fraction).roundToInt()
                Box(
                    modifier = Modifier
                        .padding(start = thumbSizeDp / 2)
                        .width(fillDp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.controlsColorPrimaryDefaultEnabled),
                )
                Box(
                    modifier = Modifier
                        .offset { IntOffset(thumbX, 0) }
                        .size(thumbSizeDp)
                        .clip(CircleShape)
                        .background(colors.backgroundColorSecondaryEnabledBlur)
                        .border(1.5.dp, colors.controlsColorPrimaryDefaultEnabled, CircleShape),
                )
            }
        }
        Text(
            text = strings.secondsShort(clamped),
            modifier = Modifier.width(48.dp),
            textAlign = TextAlign.End,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
