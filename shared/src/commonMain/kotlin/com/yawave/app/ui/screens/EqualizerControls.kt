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
internal fun QualityOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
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
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeLabelS,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = typo.fontSizeLabelXs,
                fontWeight = FontWeight.Medium,
            )
        }
        if (selected) {
            Spacer(Modifier.width(12.dp))
            YaIcon(
                icon = YaIconId.Check,
                size = 20.dp,
                tint = colors.controlsColorPrimaryTextEnabledVariant,
            )
        }
    }
}

@Composable
private fun EqVerticalSlider(
    value: Float,
    minValue: Float = AudioEq.MIN_GAIN_DB,
    maxValue: Float = AudioEq.MAX_GAIN_DB,
    resetValue: Float = 0f,
    enabled: Boolean = true,
    previewValue: Float? = null,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val density = LocalDensity.current
    val sliderHeightDp = 144.dp
    val thumbSizeDp = 16.dp
    val thumbPx = with(density) { thumbSizeDp.toPx() }
    val heightPx = with(density) { sliderHeightDp.toPx() }
    val currentOnChange by rememberUpdatedState(onValueChange)

    val displayedValue = previewValue ?: value
    val fraction = ((displayedValue - minValue) / (maxValue - minValue)).coerceIn(0f, 1f)
    val thumbTopPx = ((1f - fraction) * (heightPx - thumbPx)).roundToInt()

    val baseFraction = ((value - minValue) / (maxValue - minValue)).coerceIn(0f, 1f)
    val baseCenterPx = ((1f - baseFraction) * (heightPx - thumbPx) + thumbPx / 2f).roundToInt()
    val previewCenterPx = (thumbTopPx + thumbPx / 2f).roundToInt()
    val hasPreviewDelta = previewValue != null && kotlin.math.abs(previewValue - value) > 0.05f

    fun updateFromY(yPx: Float) {
        val frac = (1f - ((yPx - thumbPx / 2f) / (heightPx - thumbPx)).coerceIn(0f, 1f))
        currentOnChange(minValue + frac * (maxValue - minValue))
    }

    Box(
        modifier = modifier
            .width(24.dp)
            .height(sliderHeightDp)
            .pointerInput(enabled, minValue, maxValue, resetValue) {
                if (!enabled) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.buttons.isSecondaryPressed) {
                            currentOnChange(resetValue)
                        }
                    }
                }
            }
            .pointerInput(enabled, minValue, maxValue, resetValue) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onDoubleTap = { currentOnChange(resetValue) },
                    onTap = { offset -> updateFromY(offset.y) },
                )
            }
            .pointerInput(enabled, minValue, maxValue) {
                if (!enabled) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = { offset -> updateFromY(offset.y) },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        updateFromY(change.position.y)
                    },
                )
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        // 1dp vertical center track
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(colors.controlsColorPrimaryDefaultDisabled),
        )
        // Center 0dB tick mark (8dp x 1dp)
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(8.dp)
                .height(1.dp)
                .background(colors.controlsColorPrimaryDefaultDisabled),
        )
        // Delta highlight bar when hovering a preset that changes this band
        if (hasPreviewDelta) {
            val topPx = minOf(baseCenterPx, previewCenterPx)
            val deltaPx = kotlin.math.abs(previewCenterPx - baseCenterPx).coerceAtLeast(2)
            Box(
                modifier = Modifier
                    .offset { IntOffset(0, topPx) }
                    .width(3.dp)
                    .height(with(density) { deltaPx.toDp() })
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.65f)),
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(0, (baseCenterPx - 3).coerceAtLeast(0)) }
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(colors.controlsColorPrimaryTextEnabled.copy(alpha = 0.55f)),
            )
        }
        // 16dp circular thumb
        Box(
            modifier = Modifier
                .offset { IntOffset(0, thumbTopPx) }
                .size(thumbSizeDp)
                .clip(CircleShape)
                .background(
                    if (hasPreviewDelta) colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.25f)
                    else colors.backgroundColorSecondaryEnabledBlur,
                )
                .border(
                    width = if (hasPreviewDelta) 2.dp else 1.5.dp,
                    color = if (enabled) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorSecondaryOutlineEnabledStroke,
                    shape = CircleShape,
                ),
        )
    }
}

@Composable
internal fun EqualizerControls(
    eq: AudioEqSettings,
    store: AppStore,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    var presetsOpen by remember { mutableStateOf(false) }
    var hoveredPresetIndex by remember { mutableStateOf<Int?>(null) }
    androidx.compose.runtime.LaunchedEffect(presetsOpen) {
        if (!presetsOpen) hoveredPresetIndex = null
    }
    val previewPreset = hoveredPresetIndex
        ?.takeIf { it > 0 }
        ?.let { AudioEq.PRESETS.getOrNull(it) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = strings.equalizer,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = typo.fontSizeLabelL,
                fontWeight = FontWeight.Medium,
            )
            YaSwitch(
                checked = eq.enabled,
                onCheckedChange = {
                    presetsOpen = false
                    store.setEqEnabled(it)
                },
            )
        }

        AnimatedVisibility(
            visible = eq.enabled,
            enter = expandVertically(animationSpec = tween(200)) + fadeIn(animationSpec = tween(200)),
            exit = shrinkVertically(animationSpec = tween(200)) + fadeOut(animationSpec = tween(200)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // Vertical sliders row matching yamusic-rs SoundSettings
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Preamp column + dB scale labels
                    Row(verticalAlignment = Alignment.Top) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            EqVerticalSlider(
                                value = eq.preamp,
                                minValue = AudioEq.MIN_PREAMP,
                                maxValue = AudioEq.MAX_PREAMP,
                                resetValue = 1.0f,
                                enabled = eq.enabled,
                                onValueChange = store::setEqPreamp,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = strings.eqPreamp,
                                color = colors.controlsColorPrimaryTextEnabled,
                                fontSize = typo.fontSizeLabelXs,
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Column(
                            modifier = Modifier.height(144.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("12dB", color = colors.controlsColorPrimaryTextEnabled, fontSize = typo.fontSizeLabelXs)
                            Text("0dB", color = colors.controlsColorPrimaryTextEnabled, fontSize = typo.fontSizeLabelXs)
                            Text("-12dB", color = colors.controlsColorPrimaryTextEnabled, fontSize = typo.fontSizeLabelXs)
                        }
                    }

                    // 10 frequency bands
                    AudioEq.FREQ_LABELS.forEachIndexed { idx, label ->
                        val gain = eq.gains.getOrElse(idx) { 0f }
                        val previewGain = previewPreset?.gains?.getOrElse(idx) { gain }
                        val isChanged = previewGain != null && kotlin.math.abs(previewGain - gain) > 0.05f
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            EqVerticalSlider(
                                value = gain,
                                minValue = AudioEq.MIN_GAIN_DB,
                                maxValue = AudioEq.MAX_GAIN_DB,
                                resetValue = 0f,
                                enabled = eq.enabled,
                                previewValue = previewGain,
                                onValueChange = { store.setEqBandGain(idx, it) },
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = label,
                                color = if (isChanged) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorPrimaryTextEnabled,
                                fontSize = typo.fontSizeLabelXs,
                                fontWeight = if (isChanged) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }

                // Preset dropdown button (48dp pill) + expandable preset list
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val presetInteraction = remember { MutableInteractionSource() }
                    val presetHovered by presetInteraction.collectIsHoveredAsState()
                    val currentPresetName = AudioEq.PRESETS.getOrNull(eq.presetIndex)?.name ?: AudioEq.PRESETS[0].name

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .border(
                                width = 1.dp,
                                color = if (presetHovered) colors.controlsColorSecondaryOutlineHoveredStroke else colors.controlsColorSecondaryOutlineEnabledStroke,
                                shape = RoundedCornerShape(24.dp),
                            )
                            .hoverable(presetInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { presetsOpen = !presetsOpen }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = currentPresetName,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeLabelM,
                            fontWeight = FontWeight.Medium,
                        )
                        YaIcon(
                            icon = YaIconId.ArrowDown,
                            size = 20.dp,
                            tint = colors.controlsColorPrimaryTextEnabledVariant,
                        )
                    }

                    if (presetsOpen) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(colors.backgroundColorPrimaryEnabledPopover)
                                .border(1.dp, colors.outlineColorPrimaryDisabled, RoundedCornerShape(16.dp))
                                .verticalScroll(rememberScrollState())
                                .padding(8.dp),
                        ) {
                            AudioEq.PRESETS.forEachIndexed { idx, preset ->
                                val active = idx == eq.presetIndex
                                val rowInteraction = remember { MutableInteractionSource() }
                                val rowHovered by rowInteraction.collectIsHoveredAsState()
                                androidx.compose.runtime.LaunchedEffect(rowHovered) {
                                    if (rowHovered) {
                                        hoveredPresetIndex = idx
                                    } else if (hoveredPresetIndex == idx) {
                                        hoveredPresetIndex = null
                                    }
                                }

                                val rowBg = when {
                                    active -> colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.16f)
                                    rowHovered -> colors.surfaceColorPrimaryEnabledList
                                    else -> Color.Transparent
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(rowBg)
                                        .hoverable(rowInteraction)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            hoveredPresetIndex = null
                                            presetsOpen = false
                                            store.selectEqPreset(idx)
                                        }
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = strings.eqPresetName(idx),
                                        color = if (active) colors.controlsColorPrimaryDefaultEnabled else colors.controlsColorPrimaryTextEnabledVariant,
                                        fontSize = typo.fontSizeLabelS,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    if (active) {
                                        YaIcon(
                                            icon = YaIconId.Check,
                                            size = 16.dp,
                                            tint = colors.controlsColorPrimaryDefaultEnabled,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
